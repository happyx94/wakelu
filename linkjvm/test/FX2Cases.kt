package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.ComponentSwitch
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkMirror
import com.lulabs.wakelu.link.LinkNotifBudget
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStateJson
import com.lulabs.wakelu.link.LinkStatusView
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.NotifShadow
import com.lulabs.wakelu.link.PendingApproval
import com.lulabs.wakelu.link.ServerStatus
import com.lulabs.wakelu.link.SyncPlan
import java.io.File

/*
 * Lane FX2 (Phase B reliability + security + UX fixes, Nov 10 2026). Pure cases:
 *   M1  LinkNotifBudget (8 Link notifications, the oldest change makes room, one summary, nothing new at 40+), NotifShadow,
 *       Agent activity Undo / answer rows (LinkCopy.undoable, Row.undoable / waitingCommandId), PENDING_MAX 10 vs
 *       PENDING_LOAD_MAX 50
 *   N2  LinkNotifBudget.quiet     N4  ComponentSwitch     NIT-4  "truncated" kept by filterDoc + accepted by LinkMirror
 *   UX  R4-5 link_why_busy, R4-7 LinkCopy.keepTime, R4-8 link_status_access_off, the exact new / changed copy
 * plus text checks of the Android layer through the res/android-src snapshots (jvm/tools/snap_android_src.sh).
 */
object FX2Cases {
    private val B = LinkNotifBudget
    private val CHANGE = LinkNotifBudget.Kind.CHANGE
    private val REQUEST = LinkNotifBudget.Kind.REQUEST
    private val NONE = LinkNotifBudget.Summary.NONE
    private val POST = LinkNotifBudget.Summary.POST
    private val REFRESH = LinkNotifBudget.Summary.REFRESH
    private const val TC = LinkNotifBudget.TAG_CHANGE
    private const val TR = LinkNotifBudget.TAG_REQUEST
    private const val TN = LinkNotifBudget.TAG_NOTICE

    private fun a(tag: String?, id: Int, t: Long) = LinkNotifBudget.Active(tag, id, t)
    private fun k(tag: String?, id: Int) = LinkNotifBudget.Key(tag, id)
    /** 0.2 / other app notifications (alarm safety nets, the ring service, X02 prompts). */
    private fun base(n: Int) = (1..n).map { a(if (it % 2 == 0) null else "x02_other", 9000 + it, it.toLong()) }
    private fun links(l: List<LinkNotifBudget.Active>) = l.count { B.isLink(it.tag) }
    private fun summaries(l: List<LinkNotifBudget.Active>) = l.count { it.tag == TN && it.id == B.ID_SUMMARY }

    fun run(root: File) {
        T.group = "fx2"
        budget()
        guard()
        replay("small", 3, mixed = true, answer = true)
        replay("bursts", 3, mixed = false, answer = false)
        replay("near-guard", 35, mixed = true, answer = true)
        replay("near-guard-bursts", 35, mixed = false, answer = false)
        overGuard()
        shadow()
        quietAndSwitch()
        undoRows()
        limits()
        truncated()
        ux()
        strings(root)
        android(root)
    }

    // ------------------------------------------------------------------------------------------------- M1 budget
    private fun budget() {
        val p0 = B.plan(emptyList(), 0, CHANGE, 1)
        T.check("fx2.budget.empty", p0.post && p0.cancel.isEmpty() && p0.summary == NONE) { "$p0" }
        val seven = (1..7).map { a(TC, it, 100L + it) }
        val p7 = B.plan(seven, 7, CHANGE, 8)
        T.check("fx2.budget.eighth-fits", p7.post && p7.cancel.isEmpty() && p7.summary == NONE) { "$p7" }
        // exactly 8 changes: the 9th cancels the OLDEST (postTime), the summary is posted
        val eight = (1..8).map { a(TC, 100 + it, 1000L - it) }   // id 108 has the oldest postTime
        val p8 = B.plan(eight, 8, CHANGE, 200)
        T.check("fx2.budget.full-evicts-oldest-change", p8.post && p8.cancel == listOf(k(TC, 108)) && p8.summary == POST) { "$p8" }
        T.eq("fx2.budget.full-after-8", B.after(eight, p8, CHANGE, 200, 2000L).let { links(it) to summaries(it) }, 8 to 1)
        val p8r = B.plan(eight, 8, REQUEST, 300)
        T.check("fx2.budget.request-outranks-change", p8r.post && p8r.cancel == listOf(k(TC, 108)) && p8r.summary == POST) { "$p8r" }
        // all 8 are requests: neither a request nor a change is posted; the summary says so
        val reqs = (1..8).map { a(TR, 400 + it, 10L * it) }
        val pr = B.plan(reqs, 8, REQUEST, 500)
        T.check("fx2.budget.all-requests-request-not-posted", !pr.post && pr.cancel.isEmpty() && pr.summary == POST) { "$pr" }
        val pc = B.plan(reqs, 8, CHANGE, 501)
        T.check("fx2.budget.all-requests-change-not-posted", !pc.post && pc.cancel.isEmpty() && pc.summary == POST) { "$pc" }
        val withSum = reqs + a(TN, B.ID_SUMMARY, 5L)
        val prs = B.plan(withSum, withSum.size, REQUEST, 502)
        T.check("fx2.budget.summary-refreshed", !prs.post && prs.cancel.isEmpty() && prs.summary == REFRESH) { "$prs" }
        // 7 requests + 1 change: a request makes room by cancelling the one change, never a request
        val mix = (1..7).map { a(TR, 600 + it, 1L) } + a(TC, 700, 999L)
        val pm = B.plan(mix, 8, REQUEST, 601 + 10)
        T.check("fx2.budget.only-changes-cancelled", pm.post && pm.cancel == listOf(k(TC, 700))) { "$pm" }
        // replacement: the same key is up -> just post (no cancel, no summary), even over the guard
        val crowded = base(45) + a(TC, 7, 1L)
        val prep = B.plan(crowded, crowded.size, CHANGE, 7)
        T.check("fx2.budget.replacement", prep.post && prep.cancel.isEmpty() && prep.summary == NONE) { "$prep" }
        // same postTime: the lower id goes first
        val tie = (1..8).map { a(TC, 20 - it, 50L) }   // ids 19..12
        T.eq("fx2.budget.tie-lowest-id", B.plan(tie, 8, CHANGE, 99).cancel, listOf(k(TC, 12)))
        // a backlog an older build left (12 changes): trimmed to 7 + the new one
        val backlog = (1..12).map { a(TC, it, it.toLong()) }
        val pb = B.plan(backlog, 12, CHANGE, 50)
        T.check("fx2.budget.backlog-trimmed", pb.post && pb.cancel.map { it.id } == listOf(1, 2, 3, 4, 5) &&
            links(B.after(backlog, pb, CHANGE, 50, 99L)) == 8) { "$pb" }
        // the summary itself and other Link notices never count against the 8
        val notices = (1..7).map { a(TC, it, it.toLong()) } + a(TN, B.ID_SUMMARY, 1L) + a(TN, 7390, 1L)
        T.check("fx2.budget.notices-not-counted", B.plan(notices, notices.size, CHANGE, 8).let { it.post && it.cancel.isEmpty() })
    }

    // -------------------------------------------------------------------------------------- M1 package guard (40)
    private fun guard() {
        // at 40 with the summary up: evict one, post one, refresh the summary; the total stays 40
        val at40 = base(31) + (1..8).map { a(TC, it, it.toLong()) } + a(TN, B.ID_SUMMARY, 0L)
        val g1 = B.plan(at40, 40, CHANGE, 77)
        T.check("fx2.guard.refresh-at-40", g1.post && g1.cancel == listOf(k(TC, 1)) && g1.summary == REFRESH &&
            B.after(at40, g1, CHANGE, 77, 100L).size == 40) { "$g1" }
        // at 40, Link under its 8, no summary up: one-for-one, and the summary only in place of a second change
        val at40b = base(37) + (1..3).map { a(TC, it, it.toLong()) }
        val g2 = B.plan(at40b, 40, CHANGE, 78)
        T.check("fx2.guard.one-for-one", g2.post && g2.cancel.map { it.id } == listOf(1, 2) && g2.summary == POST &&
            B.after(at40b, g2, CHANGE, 78, 100L).size == 40) { "$g2" }
        // at 40 with no change to give up: nothing new at all (no post, no summary)
        val at40c = base(38) + (1..2).map { a(TR, it, it.toLong()) }
        val g3 = B.plan(at40c, 40, REQUEST, 79)
        T.check("fx2.guard.nothing-new", !g3.post && g3.cancel.isEmpty() && g3.summary == NONE) { "$g3" }
        // a package total larger than the list is honoured
        val g4 = B.plan(base(5), 41, CHANGE, 80)
        T.check("fx2.guard.package-total", !g4.post && g4.cancel.isEmpty() && g4.summary == NONE) { "$g4" }
        val g5 = B.plan(base(39), 39, CHANGE, 81)
        T.check("fx2.guard.39-fits", g5.post && g5.cancel.isEmpty() && g5.summary == NONE) { "$g5" }
        // one-off notices (replaced / started over)
        T.check("fx2.guard.mayadd", B.mayAdd(base(39), 39, TN, 7390) && !B.mayAdd(base(40), 40, TN, 7390) &&
            B.mayAdd(base(40) + a(TN, 7390, 1L), 41, TN, 7390) && !B.mayAdd(base(3), 40, TN, 7391))
    }

    /** 60 Applied + 20 Approval in mixed order through plan + after: <= 8 Link notifications, exactly 1 summary, no
     *  request ever cancelled, and never a new notification at 40+. [mixed] = every 4th is a request; else two bursts
     *  of 10 requests. [answer] = every 7th step the owner answers the oldest open request. */
    private fun replay(name: String, baseCount: Int, mixed: Boolean, answer: Boolean) {
        val events = ArrayList<Pair<LinkNotifBudget.Kind, Int>>()
        var c = 0; var r = 0
        for (i in 0 until 80) {
            val isReq = if (mixed) i % 4 == 3 else (i in 10..19 || i in 50..59)
            events += if (isReq) REQUEST to (5000 + r++) else CHANGE to (1000 + c++)
        }
        var act: List<LinkNotifBudget.Active> = base(baseCount)
        var t = 10_000L
        var reqCancelled = 0; var overLink = 0; var overSummary = 0; var grew = 0; var notPosted = 0
        for ((i, e) in events.withIndex()) {
            t += 1000
            if (answer && i % 7 == 6) act.filter { it.tag == TR }.minByOrNull { it.postTime }?.let { gone -> act = act - gone }
            val before = act.size
            val p = B.plan(act, act.size, e.first, e.second)
            if (p.cancel.any { it.tag == TR }) reqCancelled++
            if (!p.post) notPosted++
            act = B.after(act, p, e.first, e.second, t)
            if (links(act) > B.MAX_LINK) overLink++
            if (summaries(act) > 1) overSummary++
            if (before >= B.PACKAGE_GUARD && act.size > before) grew++
            if (before < B.PACKAGE_GUARD && act.size > B.PACKAGE_GUARD) grew++
        }
        T.check("fx2.replay.$name.counts", c == 60 && r == 20) { "$c $r" }
        T.check("fx2.replay.$name.link-max-8", overLink == 0 && links(act) <= 8) { "$overLink ${links(act)}" }
        T.eq("fx2.replay.$name.one-summary", summaries(act), 1)
        T.check("fx2.replay.$name.summary-never-twice", overSummary == 0)
        T.eq("fx2.replay.$name.no-request-cancelled", reqCancelled, 0)
        T.eq("fx2.replay.$name.nothing-new-at-40", grew, 0)
        T.check("fx2.replay.$name.something-held-back", notPosted > 0)
        T.check("fx2.replay.$name.base-untouched", act.count { !B.isLink(it.tag) && it.tag != TN } == baseCount)
    }

    /** Over the guard from the start (45 app notifications): Link adds nothing, not even the summary. */
    private fun overGuard() {
        var act: List<LinkNotifBudget.Active> = base(45)
        var t = 0L
        for (i in 0 until 80) {
            t += 1000
            val kind = if (i % 4 == 3) REQUEST else CHANGE
            act = B.after(act, B.plan(act, act.size, kind, 3000 + i), kind, 3000 + i, t)
        }
        T.check("fx2.replay.over-guard.nothing-added", act.size == 45 && links(act) == 0 && summaries(act) == 0) { "${act.size}" }
    }

    // --------------------------------------------------------------------------------------------------- shadow
    private fun shadow() {
        val sh = NotifShadow(3000L)
        sh.posted(k(TC, 1), 1000L)
        val m1 = sh.merge(emptyList(), 1500L)
        T.check("fx2.shadow.post-seen", m1.size == 1 && m1[0].tag == TC && m1[0].id == 1 && m1[0].postTime == 1000L) { "$m1" }
        sh.cancelled(k(TC, 2), 1600L)
        T.eq("fx2.shadow.cancel-hidden", sh.merge(listOf(a(TC, 2, 500L), a(TC, 1, 1000L)), 1700L).map { it.id }, listOf(1))
        T.eq("fx2.shadow.expires", sh.merge(listOf(a(TC, 2, 500L)), 10_000L).map { it.id }, listOf(2))
        // two posts a moment apart: the second sees the first even before getActiveNotifications does
        val seven = (1..7).map { a(TC, it, it.toLong()) }
        val sh2 = NotifShadow(3000L); sh2.posted(k(TC, 8), 100L)
        val v = sh2.merge(seven, 200L)
        T.eq("fx2.shadow.second-post-sees-first", B.plan(v, v.size, CHANGE, 9).cancel, listOf(k(TC, 1)))
    }

    // ------------------------------------------------------------------------------------------------- N2 / N4
    private fun quietAndSwitch() {
        T.check("fx2.n2.quiet-ringing", B.quiet(true, emptyList()))
        T.check("fx2.n2.quiet-sunrise", B.quiet(false, listOf(null, "x02_sunrise")))
        T.check("fx2.n2.quiet-still-up", B.quiet(false, listOf("x02_still_up")))
        T.check("fx2.n2.not-quiet", !B.quiet(false, listOf(null, TC, TR, TN, "x02_other")))
        T.check("fx2.n4.never-on-writes-nothing", !ComponentSwitch.needsChange(ComponentSwitch.DEFAULT, false) &&
            !ComponentSwitch.needsChange(ComponentSwitch.DISABLED, false) && !ComponentSwitch.needsChange(3, false))
        T.check("fx2.n4.off-after-on", ComponentSwitch.needsChange(ComponentSwitch.ENABLED, false) && ComponentSwitch.needsChange(-1, false))
        T.check("fx2.n4.on", ComponentSwitch.needsChange(ComponentSwitch.DEFAULT, true) && ComponentSwitch.needsChange(ComponentSwitch.DISABLED, true) &&
            ComponentSwitch.needsChange(-1, true) && !ComponentSwitch.needsChange(ComponentSwitch.ENABLED, true))
    }

    // ------------------------------------------------------------------------------- M1 Undo / answer in the app
    private fun ch(seq: Long, by: String, action: ChangeAction, status: ApplyStatus = ApplyStatus.APPLIED, rid: String = "", note: String = "") =
        Change(seq = seq, at = F.NOW + seq, by = by, action = action, alarmUuid = F.U1, requestId = rid, status = status, note = note)

    private fun undoRows() {
        val del = ch(5, "agent:aide", ChangeAction.DELETE, rid = "aide:r5")
        val unskip = ch(6, "agent:aide", ChangeAction.CANCEL_SKIP, rid = "aide:r6")
        val mine = ch(7, "user", ChangeAction.DISABLE)
        val refused = ch(8, "agent:aide", ChangeAction.DELETE, ApplyStatus.REJECTED, rid = "aide:r8", note = "forbidden:level")
        val off = ch(9, "agent:aide", ChangeAction.DISABLE, rid = "aide:r9")
        val undo9 = ch(10, "user", ChangeAction.ENABLE, rid = "undo:9")   // the owner's Undo of seq 9 (requestId undo:<seq>)
        val entries = listOf(del, unskip, mine, refused, off, undo9)
        T.check("fx2.undo.applied-agent-change", LinkCopy.undoable(del, entries, emptyList()))
        T.check("fx2.undo.already-tried", !LinkCopy.undoable(del, entries, listOf(5L)))
        T.check("fx2.undo.already-undone", LinkWire.isUndone(entries, 9) && !LinkCopy.undoable(off, entries, emptyList()))
        T.check("fx2.undo.not-unskip", LinkCopy.actionKey(unskip) == "unskip" && !LinkCopy.undoable(unskip, entries, emptyList()))
        T.check("fx2.undo.not-owner", !LinkCopy.undoable(mine, entries, emptyList()))
        T.check("fx2.undo.not-refused", !LinkCopy.undoable(refused, entries, emptyList()))
        val wait = ch(11, "agent:aide", ChangeAction.DELETE, ApplyStatus.NEEDS_APPROVAL, rid = "aide:r11", note = "guard:user-alarm")
        val p = PendingApproval(F.cid(11), "aide:r11", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + F.DAY, "{}", "guard:user-alarm")
        val rows = LinkCopy.activity(entries + wait, listOf(p))
        T.eq("fx2.rows.undoable-only-the-delete", rows.filter { it.undoable }.map { it.seq }, listOf(5L))
        T.eq("fx2.rows.waiting-command", rows.firstOrNull { it.seq == 11L }?.waitingCommandId, F.cid(11))
        T.check("fx2.rows.others-not-waiting", rows.filter { it.seq != 11L }.all { it.waitingCommandId == null })
        T.check("fx2.rows.undone-list", LinkCopy.activity(entries + wait, listOf(p), listOf(5L)).none { it.undoable })
        T.check("fx2.rows.answered-not-waiting", LinkCopy.activity(entries + wait, emptyList()).firstOrNull { it.seq == 11L }
            ?.let { it.waitingCommandId == null && !it.undoable } == true)
    }

    // ------------------------------------------------------------------------------------ M1 pending limits
    private fun pend(n: Int) = PendingApproval(F.cid(2000 + n), "aide:p$n", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + F.DAY, "{}", "guard:user-alarm")

    private fun limits() {
        T.eq("fx2.pending.admission-10", LinkState.PENDING_MAX, 10)
        T.eq("fx2.pending.load-50", LinkState.PENDING_LOAD_MAX, 50)
        // a state saved by an earlier build with 30 open approvals loads intact (never cut to 10)
        val st = LinkState(pending = (1..30).map { pend(it) })
        val back = LinkStateJson.decode(LinkStateJson.encode(st))
        T.eq("fx2.pending.state-30-intact", back.pending.map { it.commandId }, st.pending.map { it.commandId })
        val st60 = LinkState(pending = (1..60).map { pend(it) })
        T.eq("fx2.pending.state-load-cap-50", LinkStateJson.decode(LinkStateJson.encode(st60)).pending.size, 50)
        // and the upload carries all 30 (the server's mirror takes up to 50)
        val d = F.base()
        val doc = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val u = LinkWire.encodeUpload(doc, 3, "America/Los_Angeles", emptyMap(), emptyList(), st.pending) { id -> d.group(id)?.uuid ?: "" }
        val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) }
        T.eq("fx2.pending.upload-30", (o?.get("pendingApprovals") as? List<*>)?.size, 30)
        T.eq("fx2.pending.upload-valid", o?.let { LinkMirror.validate(it) }, null)
    }

    // ------------------------------------------------------------------------------------ security NIT-4
    private fun truncated() {
        T.check("fx2.nit4.doc-key", "truncated" in LinkWire.DOC_KEYS && "truncated" in LinkMirror.DOC_OPTIONAL)
        fun docWith(v: Any?): String = LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 1, "alarms" to emptyList<Any?>(), "truncated" to v))
        val (f, stripped) = LinkWire.filterDoc(docWith(true))
        T.check("fx2.nit4.kept", f?.get("truncated") == true && "truncated" !in stripped) { "$f $stripped" }
        val (f2, s2) = LinkWire.filterDoc(docWith("yes"))
        T.check("fx2.nit4.non-boolean-stripped", f2 != null && "truncated" !in f2 && "truncated" in s2) { "$f2 $s2" }
        val (f3, s3) = LinkWire.filterDoc(docWith(false))
        T.check("fx2.nit4.false-dropped", f3 != null && "truncated" !in f3 && "truncated" in s3) { "$f3 $s3" }
        // Backup.encode writes "truncated": true when it left alarms / ranges out; a small doc carrying it (so neither
        // LinkMirror.doc's cap nor shrink sets it) reaches the upload only through filterDoc
        val d = F.base()
        val base = LinkJson.parseObject(Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false), 1 shl 20)!!
        val doc = LinkJson.write(LinkedHashMap<String, Any?>(base).also { it["truncated"] = true })
        val u = LinkWire.encodeUpload(doc, 1, "UTC", emptyMap(), emptyList(), emptyList()) { id -> d.group(id)?.uuid ?: "" }
        val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) }
        T.check("fx2.nit4.upload-truncated", (o?.get("doc") as? Map<*, *>)?.get("truncated") == true && "truncated" !in u.stripped) { "${u.stripped}" }
        val plain = LinkWire.encodeUpload(LinkJson.write(base), 1, "UTC", emptyMap(), emptyList(), emptyList()) { id -> d.group(id)?.uuid ?: "" }
        T.check("fx2.nit4.not-capped-no-flag", plain.body?.let { LinkJson.parseObject(it, 1 shl 20) }?.let { (it["doc"] as? Map<*, *>)?.containsKey("truncated") } == false)
        T.eq("fx2.nit4.upload-valid", o?.let { LinkMirror.validate(it) }, null)
    }

    // ------------------------------------------------------------------------------------ UX R4-5 / R4-7 / R4-8
    private fun ux() {
        T.eq("fx2.r45.busy-reason", LinkCopy.reasonKey(ApplyStatus.REJECTED, SyncPlan.R_BUSY), "link_why_busy")
        T.eq("fx2.r45.busy-reason-with-detail", LinkCopy.reasonKey(ApplyStatus.REJECTED, SyncPlan.R_BUSY + " skip_next"), "link_why_busy")
        T.check("fx2.r45.busy-key-listed", "link_why_busy" in LinkCopy.allKeys())
        T.eq("fx2.r45.other-unchanged", LinkCopy.reasonKey(ApplyStatus.REJECTED, "weird:thing"), "link_why_other")
        val nb = '\u00A0'
        T.eq("fx2.r47.en", LinkCopy.keepTime("today 10:38 PM", "AM", "PM"), "today 10:38${nb}PM")
        T.eq("fx2.r47.en-am", LinkCopy.keepTime("6:45 AM", "AM", "PM"), "6:45${nb}AM")
        T.eq("fx2.r47.zh", LinkCopy.keepTime("今天 下午 10:38", "上午", "下午"), "今天 下午${nb}10:38")
        T.eq("fx2.r47.zh-glued", LinkCopy.keepTime("週一下午 7:05", "上午", "下午"), "週一下午${nb}7:05")
        T.eq("fx2.r47.24h-unchanged", LinkCopy.keepTime("today 22:38", "AM", "PM"), "today 22:38")
        T.eq("fx2.r47.no-marker", LinkCopy.keepTime("Mon 10:38", null, null), "Mon 10:38")
        T.eq("fx2.r47.word-not-marker", LinkCopy.keepTime("Nov 8 AMBER", "AM", "PM"), "Nov 8 AMBER")
        fun off(s: ServerStatus) = LinkStatusView.of(LinkState(enabled = false, status = s, lastError = "x")).key
        fun on(s: ServerStatus) = LinkStatusView.of(LinkState(enabled = true, status = s)).key
        T.eq("fx2.r48.off-access", off(ServerStatus.ACCESS_REFUSED), "link_status_access_off")
        T.eq("fx2.r48.on-access-unchanged", on(ServerStatus.ACCESS_REFUSED), "link_status_access")
        T.check("fx2.r48.key-listed", "link_status_access_off" in LinkStatusView.KEYS)
    }

    // ----------------------------------------------------------------------- the exact copy FX2 added / changed
    private fun strings(root: File) {
        val en = StringsCases.parse(File(root, "res/values/strings_link.xml")).associate { it.name to it.value }
        val zh = StringsCases.parse(File(root, "res/values-zh-rTW/strings_link.xml")).associate { it.name to it.value }
        val want = listOf(
            Triple("link_more_title", "More agent activity", "更多代理程式動態"),
            Triple("link_more_text", "Some agent changes or requests aren\\'t shown here. Open Agent access to see, undo or answer them.",
                "部分代理程式變更或要求未顯示在這裡。開啟「代理程式存取」即可查看、復原或回覆。"),
            Triple("link_undo_confirm", "Undo this change?", "要復原這項變更嗎？"),
            Triple("link_why_busy", "too many requests were already waiting for your OK", "已有太多要求在等你確認"),
            Triple("link_status_access_off", "Wakelu Link didn\\'t accept this app\\'s key, so Link is off. Check for an app update, then turn it on again.",
                "晨曦 Link 不接受這個應用程式的金鑰，因此已關閉 Link。請檢查是否有應用程式更新，再重新開啟。"),
            Triple("link_agent_alarms_body", "An alarm an agent created can be changed freely by that agent until you edit it yourself. For other agents, and for that agent after you edit it, the rule above applies.",
                "代理程式建立的鬧鐘，在你親自修改之前，建立它的代理程式都可以自由變更。其他代理程式，以及你修改過之後的那個代理程式，都要遵守上面的規則。"),
            Triple("link_agent_unconfirmed", "Not confirmed on this phone yet, so it can change only its own alarms. To confirm, tap it, then Change access.",
                "尚未在這支手機上確認，因此只能變更自己建立的鬧鐘。點一下，再點「變更存取權」即可確認。"),
        )
        T.eq("fx2.str.exact", want.filter { (n, e, z) -> en[n] != e || zh[n] != z }.map { it.first }, emptyList<String>())
        // R4-14 names the menu item by its real label
        T.check("fx2.str.r414-menu-label", en["link_agent_unconfirmed"]!!.contains(en["link_agent_change_level"]!!) &&
            zh["link_agent_unconfirmed"]!!.contains("「" + zh["link_agent_change_level"]!! + "」"))
        // R4-3 names the Agent activity section by its real title
        T.check("fx2.str.r43-section", en["link_guard_body"]!!.contains(en["link_sec_activity"]!!) &&
            zh["link_guard_body"]!!.contains("「" + zh["link_sec_activity"]!! + "」"))
        // R4-4: the turn-on dialog opens with the rules (= link_guard_body) + the internet line, then the data list
        val onEn = en["link_on_msg"] ?: ""; val onZh = zh["link_on_msg"] ?: ""
        T.check("fx2.str.r44-rules-first-en", onEn.startsWith(en["link_guard_body"]!! + " Wakelu uses the internet only while Link is on.\\n\\nSo the AI agents you connect")) { onEn.take(200) }
        T.check("fx2.str.r44-rules-first-zh", onZh.startsWith(zh["link_guard_body"]!! + "只有在 Link 開啟時，晨曦時鐘才會使用網路。\\n\\n為了讓你連結的 AI 代理程式")) { onZh.take(200) }
        T.check("fx2.str.r44-said-once", Regex("unless you tap Allow").findAll(onEn).count() == 1 && Regex("only while Link is on").findAll(onEn).count() == 1 &&
            Regex("除非你點選「允許」").findAll(onZh).count() == 1 && Regex("只有在 Link 開啟時").findAll(onZh).count() == 1)
        T.check("fx2.str.r44-five-bullets", Regex("\\\\n• ").findAll(onEn).count() == 5 && Regex("\\\\n• ").findAll(onZh).count() == 5 &&
            !onEn.endsWith("\\n") && onEn.endsWith("(also sent to Google\\'s push service)"))
        // R4-17 / R4-18 (zh only)
        T.check("fx2.str.r417-no-space", zh["link_done_edit"] == "%1\$s 將「%2\$s」鬧鐘改為%3\$s" && zh["link_want_edit"] == "%1\$s 想變更「%2\$s」鬧鐘，並將它改到%3\$s")
        T.check("fx2.str.r418-custom", zh["link_shares_body"]!!.contains("自訂鈴聲只會傳送「custom」標記，不會傳送檔案") && !zh["link_shares_body"]!!.contains("標示為「自訂」"))
        T.check("fx2.str.ch-changes-desc-kept", en["link_ch_changes_desc"] == "One notification for each change an AI agent makes to your alarms, most with Undo")
        val ref = File(root, "res/referenced.txt").takeIf { it.isFile }?.readLines()?.toSet() ?: emptySet()
        T.eq("fx2.str.referenced", listOf("link_more_title", "link_more_text", "link_undo_confirm", "link_status_access_off", "link_why_busy").filter { it !in ref }, emptyList<String>())
    }

    // ------------------------------------------------------------------- Android layer (res/android-src text)
    private fun android(root: File) {
        val dir = File(root, "res/android-src")
        fun src(name: String): String = File(dir, "$name.txt").takeIf { it.isFile }?.readText() ?: ""
        val notifs = src("LinkNotifs.kt"); val sw = src("LinkSwitch.kt"); val ui = src("LinkSettingsActivity.kt"); val text = src("LinkText.kt")
        T.check("fx2.android.snapshot", notifs.contains("LinkNotifBudget") && ui.contains("askUndo") && text.contains("LinkCopy.keepTime")) { "run jvm/tools/snap_android_src.sh" }
        // M1: every link_change / link_request post goes through the budget; changes time out after 24 h
        T.check("fx2.android.m1-plan", notifs.contains("LinkNotifBudget.plan(view, view.size, kind, id)"))
        T.check("fx2.android.m1-change-post", notifs.contains("view = post(ctx, view, LinkNotifBudget.Kind.CHANGE, LinkIds.code(seq), b.build())"))
        T.check("fx2.android.m1-request-post", notifs.contains("view = post(ctx, view, LinkNotifBudget.Kind.REQUEST, rc, b.build())"))
        T.check("fx2.android.m1-no-direct-notify", !notifs.contains("notify(TAG_CHANGE") && !notifs.contains("notify(TAG_REQUEST"))
        val applied = notifs.substring(notifs.indexOf("is Notice.Applied ->").coerceAtLeast(0), notifs.indexOf("is Notice.Approval ->").coerceAtLeast(0))
        T.check("fx2.android.m1-change-timeout", applied.contains(".setTimeoutAfter(LinkNotifBudget.CHANGE_TIMEOUT_MS)"))
        T.check("fx2.android.m1-summary", notifs.contains("nm(ctx).notify(TAG_NOTICE, ID_SUMMARY, base(ctx, CH_CHANGES, ctx.getString(R.string.link_more_title), silent = true)"))
        T.check("fx2.android.m1-notices-guarded", Regex("notice\\(ctx, ID_(REPLACED|TAKEOVER)\\)").findAll(notifs).count() == 2 &&
            notifs.contains("LinkNotifBudget.mayAdd(view, view.size, TAG_NOTICE, id)"))
        // N1: channels lazily, never at every main-thread start
        T.check("fx2.android.n1-private", notifs.contains("private fun createChannels(ctx: Context): Boolean") && notifs.contains("fun ensureChannels(ctx: Context)"))
        val turnOn = sw.substring(sw.indexOf("fun turnOn(").coerceAtLeast(0), sw.indexOf("fun turnOff(").coerceAtLeast(0))
        val reconcile = sw.substring(sw.indexOf("fun reconcile(").coerceAtLeast(0))
        T.check("fx2.android.n1-switch", turnOn.contains("LinkNotifs.ensureChannels(ctx)") && reconcile.contains("LinkNotifs.ensureChannels(ctx)"))
        // N2: silent over the ring screen, Sunrise and the wake-up check
        T.check("fx2.android.n2-quiet", notifs.contains("LinkNotifBudget.quiet(ringing, view.map { it.tag })"))
        // M1 Undo / answer in Agent activity: off the main thread, toast + render on the UI thread, summary cleared
        val ask = ui.substring(ui.indexOf("private fun askUndo(").coerceAtLeast(0))
        val ex = ask.indexOf("LinkLocalExec.submit {"); val undo = ask.indexOf("LinkActions.undo(app, seq, fromApp = true)"); val post = ask.indexOf("main.post {")
        T.check("fx2.android.m1-undo-off-main", ex in 1 until undo && undo < post && ask.contains("R.string.link_undo_confirm")) { "$ex $undo $post" }
        T.check("fx2.android.m1-rows", ui.contains("LinkCopy.activity(host.changeLog(this).entries, st.pending, st.undone)") &&
            ui.contains("r.undoable -> v.onClick { askUndo(r.seq, line) }") && ui.contains("answer(p, a, LinkText.msg(this, LinkCopy.want(p, a)))"))
        T.check("fx2.android.m1-clear-summary", ui.contains("LinkLocalExec.submit { LinkNotifs.clearSummary(app) }"))
        // R4-7: every Link time goes through LinkText.timeFull / whenShort (one Fmt call each, inside the wrappers)
        T.check("fx2.android.r47-wrapped", Regex("Fmt\\.timeFull\\(").findAll(text).count() == 1 && Regex("Fmt\\.whenShort\\(").findAll(text).count() == 1 &&
            !ui.contains("Fmt.whenShort(") && !ui.contains("Fmt.timeFull("))
        T.check("fx2.android.r48-res", text.contains("\"link_status_access_off\" -> ctx.getString(R.string.link_status_access_off)") &&
            text.contains("\"link_why_busy\" -> R.string.link_why_busy"))
    }
}
