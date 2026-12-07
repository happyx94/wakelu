package com.lulabs.wakelu.test.phaseb

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.AlarmPatch
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.External
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Op
import com.lulabs.wakelu.data.LinkHostCore
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkMirror
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PlanEnv
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.SyncPlan
import com.lulabs.wakelu.test.link.Exec
import com.lulabs.wakelu.test.link.F
import com.lulabs.wakelu.test.link.T
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.system.exitProcess

/*
 * Lane P (Wakelu Link 0.3 pre-integration): host end-to-end cases for phase B's LinkHostCore — the pure half of
 * com.lulabs.wakelu.data.LinkHostImpl — on the CURRENT data layer (External.approve / deny / undo-by-undoes).
 * [Host] does exactly what LinkHostImpl.write does on the phone (one step: decide on the fresh store + log, run the Op,
 * append LinkHostCore.entryOf(result, final store)); X02Repo.execOp is replaced by the harness's Exec (frozen engine).
 * [HostEnv] is LinkSync's LinkEnv mapping (PlanEnv -> LinkHost) over [Host], so SyncPlan runs against the real host core.
 * Agent names here are "qa" / "opencode" / "claude-code" (fixtures keep their own agent:aide alarm).
 */
class Host(var d: StoreData, var log: ChangeLog = ChangeLog(), var now: Long = F.NOW) {
    val zone: ZoneId = F.ZONE
    private val gen = F.Gen(70_000)
    private val exec: (StoreData, Op, Long) -> StoreData = { s, op, t -> Exec.run(s, op, t, F.ZONE) }
    var steps = 0

    private fun commit(s: LinkHostCore.Step): ApplyResult {
        steps++
        d = s.store
        val e = LinkHostCore.entryOf(s.result, s.store)
        var logged: Change? = null
        if (e != null) { log = Changes.append(log, e); logged = log.entries.last() }
        return s.result.copy(change = logged ?: s.result.change)
    }

    fun evaluate(c: ExternalChange, by: String): ApplyResult { val g = F.Gen(90_000); return LinkHostCore.evaluate(d, log, c, by, now, zone) { g.next() } }
    fun apply(c: ExternalChange, by: String): ApplyResult = commit(LinkHostCore.apply(d, log, c, by, now, zone, { gen.next() }, exec))
    fun undo(seq: Long, by: String = "user"): ApplyResult = commit(LinkHostCore.undo(d, log, seq, by, now, zone, { gen.next() }, exec))
    fun approve(c: ExternalChange, by: String, askedSeq: Long): ApplyResult =
        commit(LinkHostCore.approve(d, log, c, by, askedSeq, now, zone, { gen.next() }, exec))
    fun deny(denied: Change, askedSeq: Long): Change {
        val (e, back) = LinkHostCore.deny(log, denied, askedSeq, now)
        if (e == null) return back
        log = Changes.append(log, e); return log.entries.last()
    }
    fun append(c: Change): Change { log = Changes.append(log, c); return log.entries.last() }
}

class HostEnv(val h: Host) : PlanEnv {
    override val now: Long get() = h.now
    override val zone: ZoneId = F.ZONE
    override fun store(): StoreData = h.d
    override fun log(): ChangeLog = h.log
    override fun evaluate(change: ExternalChange, by: String, approved: Boolean): ApplyResult = h.evaluate(change, by)
    override fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult = h.apply(change, by)
    override fun record(change: Change): Change = h.append(change)
    override fun undo(seq: Long, by: String): ApplyResult = h.undo(seq, by)
    override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult = h.approve(change, by, asked.seq)
    override fun deny(denied: Change, asked: Change): Change = h.deny(denied, asked.seq)
}

object PhaseBHostCases {
    val findings = ArrayList<String>()
    private const val QA = "agent:qa"
    private const val OC = "agent:opencode"

    private fun doc(d: StoreData) = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 300, Backup.SYNC), pretty = false)
    private fun turnOff(uuid: String, rid: String) = ExternalChange.SetEnabled(uuid, false, rid)
    private fun retime(uuid: String, h: Int, m: Int, rid: String) = ExternalChange.Edit(uuid, AlarmPatch(hour = h, minute = m), rid)

    fun run() {
        T.group = "phaseb-core"
        // L6 (v1.5 NICE): the mirror's app version tells two builds with one name apart, within the server's 32 ASCII
        T.eq("pb.l6.version-label", LinkHostCore.appVersionLabel("0.3.0", 302), "0.3.0-vc302")
        T.eq("pb.l6.version-label-preint", LinkHostCore.appVersionLabel("0.3.0-preint", 302), "0.3.0-preint-vc302")
        T.eq("pb.l6.version-label-too-long", LinkHostCore.appVersionLabel("0.3.0-a-very-long-preview-name-x", 302), "0.3.0-a-very-long-preview-name-x")
        T.eq("pb.l6.version-label-non-ascii", LinkHostCore.appVersionLabel("0.3.0-預覽", 1), "0.3.0-預覽")
        T.check("pb.l6.version-label-server-re", Regex("^[\\x20-\\x7e]{0,32}$").matches(LinkHostCore.appVersionLabel("0.3.0", 2_100_000_000)))
        // ---------------------------------------------------------------- 1. risky change on the owner's alarm -> asks
        run {
            val h = Host(F.base()); val d0 = h.d
            val r = h.apply(turnOff(F.U1, "opencode:r-1"), OC)
            T.eq("pb.ask.status", r.status, ApplyStatus.NEEDS_APPROVAL)
            T.check("pb.ask.reason-guard", r.reason.startsWith("guard:")) { r.reason }
            T.check("pb.ask.store-unchanged", h.d == d0 && doc(h.d) == doc(d0))
            T.check("pb.ask.logged-once", h.log.entries.size == 1 && h.log.entries[0].let {
                it.seq > 0 && it.status == ApplyStatus.NEEDS_APPROVAL && it.by == OC && it.requestId == "opencode:r-1" && it.request != null && it.resolves == 0L })
            T.check("pb.ask.result-change-is-logged", r.change?.seq == h.log.entries[0].seq)
            val asked = h.log.entries[0]
            // 2. Allow -> APPLIED exactly the stored request (a different change under the same rid can't sneak in)
            val ra = h.approve(ExternalChange.SetEnabled(F.U1, true, "opencode:r-1"), OC, asked.seq)
            T.eq("pb.allow.status", ra.status, ApplyStatus.APPLIED)
            T.eq("pb.allow.stored-request-ran", h.d.alarmByUuid(F.U1)?.enabled, false)
            T.check("pb.allow.logged", h.log.entries.size == 2 && h.log.entries[1].let {
                it.status == ApplyStatus.APPLIED && it.resolves == asked.seq && it.by == OC && it.requestId == "opencode:r-1" && it.action == ChangeAction.DISABLE })
            T.check("pb.allow.after-is-stored", h.log.entries[1].after == h.d.alarmByUuid(F.U1)) { "${h.log.entries[1].after}" }
            T.check("pb.allow.pending-closed", Changes.pending(h.log).isEmpty())
            // L6 (UX U1-20): the real Allow entry carries External's "guard:approved" token, so the activity says "You allowed it"
            T.check("pb.l6.allow-note-token", h.log.entries[1].note.split(' ').contains(com.lulabs.wakelu.link.LinkCopy.NOTE_APPROVED)) { h.log.entries[1].note }
            T.eq("pb.l6.allow-activity-row", com.lulabs.wakelu.link.LinkCopy.activity(h.log.entries, emptyList())
                .firstOrNull { it.seq == h.log.entries[1].seq }?.statusKey, com.lulabs.wakelu.link.LinkCopy.ST_ALLOWED)
            // 3. second Allow -> no-op (DUPLICATE, nothing logged, store unchanged)
            val d1 = h.d; val n1 = h.log.entries.size
            val rb = h.approve(turnOff(F.U1, "opencode:r-1"), OC, asked.seq)
            T.check("pb.allow.twice-dup", rb.status == ApplyStatus.DUPLICATE && rb.reason == "dup:APPLIED") { "${rb.status} ${rb.reason}" }
            T.check("pb.allow.twice-noop", h.d == d1 && h.log.entries.size == n1)
            // Deny after the Allow -> nothing appended, the decision comes back
            val back = h.deny(External.denied(asked, h.now), asked.seq)
            T.check("pb.deny-after-allow.noop", h.log.entries.size == n1 && back.seq == h.log.entries[1].seq)
        }
        // ---------------------------------------------------------------- 4. Deny -> denied entry, store unchanged
        run {
            val h = Host(F.base()); val d0 = h.d
            h.apply(ExternalChange.Delete(F.U1, "opencode:r-2"), OC)
            val asked = h.log.entries.single()
            T.eq("pb.deny.asked", asked.status, ApplyStatus.NEEDS_APPROVAL)
            val note = External.denied(asked, h.now).let { it.copy(note = it.note + " daysoff:none") }
            val e = h.deny(note, asked.seq)
            T.check("pb.deny.logged", h.log.entries.size == 2 && e.seq == h.log.entries[1].seq && e.let {
                it.status == ApplyStatus.REJECTED && it.resolves == asked.seq && it.by == OC && it.requestId == "opencode:r-2" && it.request == null })
            T.eq("pb.deny.note-kept", e.note, "guard:denied daysoff:none")
            T.check("pb.deny.store-unchanged", h.d == d0 && h.d.alarmByUuid(F.U1) != null)
            val e2 = h.deny(note, asked.seq)
            T.check("pb.deny.twice-noop", h.log.entries.size == 2 && e2.seq == e.seq)
            val ra = h.approve(ExternalChange.Delete(F.U1, "opencode:r-2"), OC, asked.seq)
            T.check("pb.allow-after-deny.dup", ra.status == ApplyStatus.DUPLICATE && ra.reason == "dup:REJECTED") { "${ra.status} ${ra.reason}" }
            T.check("pb.allow-after-deny.kept", h.d.alarmByUuid(F.U1) != null && h.log.entries.size == 2)
            // the agent re-sends the denied request -> DUPLICATE of the denial, not asked again
            val rr = h.apply(ExternalChange.Delete(F.U1, "opencode:r-2"), OC)
            T.check("pb.deny.resend-dup", rr.status == ApplyStatus.DUPLICATE && h.log.entries.size == 2) { "${rr.status} ${rr.reason}" }
        }
        // ---------------------------------------------------------------- 5. fail-closed Allow / Deny guards
        run {
            val h = Host(F.base())
            h.apply(turnOff(F.U1, "opencode:r-3"), OC)
            val asked = h.log.entries.single(); val d0 = h.d
            for ((name, seq) in listOf("zero" to 0L, "negative" to -5L, "unknown" to 9_999L)) {
                val r = h.approve(turnOff(F.U1, "opencode:r-3"), OC, seq)
                T.check("pb.guard.allow-$name", r.status == ApplyStatus.REJECTED && r.reason == LinkHostCore.GUARD_EXTERNAL && h.d == d0 && h.log.entries.size == 1) { "${r.status} ${r.reason}" }
            }
            val rOther = h.approve(turnOff(F.U1, "opencode:r-3"), "agent:claude-code", asked.seq)
            T.check("pb.guard.allow-other-agent", rOther.reason == LinkHostCore.GUARD_EXTERNAL && h.d == d0 && h.log.entries.size == 1)
            val rRid = h.approve(turnOff(F.U1, "opencode:r-other"), OC, asked.seq)
            T.check("pb.guard.allow-other-rid", rRid.reason == LinkHostCore.GUARD_EXTERNAL && h.d == d0 && h.log.entries.size == 1)
            val applied = h.apply(ExternalChange.Edit(F.U2, AlarmPatch(label = "Run"), "opencode:r-4"), OC)
            T.eq("pb.guard.own-edit-applied", applied.status, ApplyStatus.APPLIED)
            val n = h.log.entries.size; val d1 = h.d
            val rNot = h.approve(ExternalChange.Edit(F.U2, AlarmPatch(label = "Run"), "opencode:r-4"), OC, applied.change!!.seq)
            T.check("pb.guard.allow-not-pending", rNot.reason == LinkHostCore.GUARD_EXTERNAL && h.d == d1 && h.log.entries.size == n)
            val denied = External.denied(asked, h.now)
            val back0 = h.deny(denied, 0L)
            T.check("pb.guard.deny-zero", back0 === denied && h.log.entries.size == n)
            val back1 = h.deny(denied.copy(by = "agent:claude-code"), asked.seq)
            T.check("pb.guard.deny-other-agent", back1.seq == 0L && h.log.entries.size == n)
            T.check("pb.guard.still-pending", Changes.pending(h.log).map { it.seq } == listOf(asked.seq))
        }
        // ---------------------------------------------------------------- 6. evaluate: a dry run, byte-identical store
        run {
            val h = Host(F.base()); h.apply(turnOff(F.U1, "opencode:r-5"), OC)
            val doc0 = doc(h.d); val log0 = h.log
            val changes = listOf(
                turnOff(F.U4, "opencode:r-6") to OC, retime(F.U1, 6, 45, "opencode:r-7") to OC,
                ExternalChange.Edit(F.U2, AlarmPatch(label = "Swim"), "opencode:r-8") to OC,
                ExternalChange.Delete(F.MISSING, "opencode:r-9") to OC, turnOff(F.U1, "opencode:r-5") to OC)
            val evals = changes.map { (c, by) -> h.evaluate(c, by) }
            T.check("pb.evaluate.store-byte-identical", doc(h.d) == doc0)
            T.check("pb.evaluate.log-identical", h.log == log0 && h.steps == 1)
            for ((i, pair) in changes.withIndex()) {
                val (c, by) = pair
                val h2 = Host(h.d, h.log)
                val r = h2.apply(c, by)
                T.check("pb.evaluate.matches-apply-$i", evals[i].status == r.status && evals[i].reason == r.reason && evals[i].op == r.op) {
                    "eval ${evals[i].status} ${evals[i].reason} vs apply ${r.status} ${r.reason}" }
            }
        }
        // ---------------------------------------------------------------- 7. apply persists + logs in one step
        run {
            val h = Host(F.base())
            val add = ExternalChange.Add(com.lulabs.wakelu.backup.AlarmSpec(hour = 6, minute = 10, label = "Flight"), "opencode:r-10")
            val r = h.apply(add, OC)
            T.eq("pb.apply.add-applied", r.status, ApplyStatus.APPLIED)
            val a = h.d.alarmByUuid(r.alarmUuid)
            T.check("pb.apply.add-stored", a != null && a.hour == 6 && a.minute == 10 && a.createdBy == OC)
            T.check("pb.apply.one-step", h.steps == 1 && h.log.entries.size == 1 && h.log.entries[0].after == a && r.change?.seq == h.log.entries[0].seq)
            val dup = h.apply(add, OC)
            T.check("pb.apply.dup-not-logged", dup.status == ApplyStatus.DUPLICATE && h.log.entries.size == 1 && h.d.alarms.size == F.base().alarms.size + 1)
            val bad = h.apply(ExternalChange.Edit(F.MISSING, AlarmPatch(label = "x"), "opencode:r-11"), OC)
            T.check("pb.apply.rejected-logged", bad.status == ApplyStatus.REJECTED && h.log.entries.size == 2 && h.log.entries[1].status == ApplyStatus.REJECTED && h.log.entries[1].after == null)
            // DELETE: `after` is not replaced (the alarm is gone)
            val del = h.apply(ExternalChange.Delete(r.alarmUuid, "opencode:r-12"), OC)
            T.check("pb.apply.delete-own", del.status == ApplyStatus.APPLIED && h.d.alarmByUuid(r.alarmUuid) == null && h.log.entries.last().after == null) { "${del.status} ${del.reason}" }
        }
        // ---------------------------------------------------------------- 8. undo restores + logs (undoes = seq)
        run {
            // (a) the never-guarded label edit of the user's alarm; 0.2's stamp rule keeps updatedBy = "user" (R5c SHOULD-1)
            val h = Host(F.base()); val before = h.d.alarmByUuid(F.U1)!!
            val r = h.apply(ExternalChange.Edit(F.U1, AlarmPatch(label = "Gym"), "opencode:r-13"), OC)
            T.check("pb.undo.label-applied", r.status == ApplyStatus.APPLIED && h.d.alarmByUuid(F.U1)?.label == "Gym") { "${r.status} ${r.reason}" }
            T.eq("pb.stamp.owner-alarm-keeps-user", h.d.alarmByUuid(F.U1)?.updatedBy, "user")
            val seq = r.change!!.seq
            val u = h.undo(seq)
            T.eq("pb.undo.applied", u.status, ApplyStatus.APPLIED)
            val back = h.d.alarmByUuid(F.U1)!!
            T.check("pb.undo.restored", back.label == before.label && back.hour == before.hour && back.enabled == before.enabled) { "$back" }
            T.check("pb.undo.logged", h.log.entries.last().let { it.undoes == seq && it.by == "user" && it.requestId == "" && it.action == ChangeAction.UNDO && it.status == ApplyStatus.APPLIED })
            val n = h.log.entries.size
            val u2 = h.undo(seq)
            T.check("pb.undo.twice", u2.status == ApplyStatus.DUPLICATE && h.log.entries.size == n) { "${u2.status} ${u2.reason}" }
            // (b) re-timing its OWN alarm: applied, stamped with the agent, undo puts the time back
            val add = h.apply(ExternalChange.Add(com.lulabs.wakelu.backup.AlarmSpec(hour = 5, minute = 40), "opencode:r-14"), OC)
            val own = add.alarmUuid
            val rt = h.apply(retime(own, 6, 5, "opencode:r-15"), OC)
            T.check("pb.undo.own-retime-applied", rt.status == ApplyStatus.APPLIED && h.d.alarmByUuid(own)?.let { it.hour to it.minute } == (6 to 5)) { "${rt.status} ${rt.reason}" }
            T.eq("pb.stamp.own-alarm-agent", h.d.alarmByUuid(own)?.updatedBy, OC)
            T.check("pb.undo.own-retime-undone", h.undo(rt.change!!.seq).status == ApplyStatus.APPLIED && h.d.alarmByUuid(own)?.let { it.hour to it.minute } == (5 to 40))
            // (c) another agent's alarm is guarded ("guard:not-own"): asks, nothing changes
            val other = h.apply(retime(F.U2, 9, 5, "opencode:r-16"), OC)
            T.check("pb.guard.not-own-asks", other.status == ApplyStatus.NEEDS_APPROVAL && other.reason == "guard:not-own" && h.d.alarmByUuid(F.U2)?.hour == 8) { "${other.status} ${other.reason}" }
        }
        // ---------------------------------------------------------------- 8b. days off: every agent add asks (0.2 M5)
        run {
            val h = Host(F.base(u1SkipDaysOff = false))
            val range = com.lulabs.wakelu.daysoff.DayRange(F.TODAY.plusDays(18), F.TODAY.plusDays(19))
            val r = h.apply(ExternalChange.DaysOffAdd(range, "opencode:r-17"), OC)
            T.check("pb.daysoff.asks", r.status == ApplyStatus.NEEDS_APPROVAL && r.reason == "guard:days-off" && h.d.daysOff.ranges.isEmpty()) { "${r.status} ${r.reason}" }
            val ra = h.approve(ExternalChange.DaysOffAdd(range, "opencode:r-17"), OC, h.log.entries.last().seq)
            T.check("pb.daysoff.allow-applied", ra.status == ApplyStatus.APPLIED && h.d.daysOff.ranges.size == 1) { "${ra.status} ${ra.reason}" }
        }

        T.group = "phaseb-plan"
        // ---------------------------------------------------------------- 9. SyncPlan end to end over the host core
        val confirmed = LinkState(enabled = true, agents = listOf(LocalAgent("qa", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY)))
        fun feed(env: HostEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
            SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()).items, st, env)
        run {
            val env = HostEnv(Host(F.base()))
            val c = F.cmd(F.cid(901), "qa", "full", linkedMapOf("type" to "edit", "uuid" to F.U1, "patch" to linkedMapOf("hour" to 7L, "minute" to 15L)))
            val o = feed(env, confirmed, c)
            T.check("pb.plan.asks", o.acks.single().let { it.status == Ack.NEEDS_APPROVAL && it.reason == "guard:user-alarm" }) { "${o.acks}" }
            T.check("pb.plan.not-applied", env.h.d.alarmByUuid(F.U1)?.let { it.hour to it.minute } == (7 to 0))
            val asked = env.h.log.entries.last()
            T.check("pb.plan.asked-logged", asked.status == ApplyStatus.NEEDS_APPROVAL && asked.by == QA && asked.request != null)
            val o2 = SyncPlan.decide(F.cid(901), true, o.state, env)
            T.check("pb.plan.allow-applied", o2.acks.single().status == Ack.APPLIED) { "${o2.acks}" }
            T.check("pb.plan.allow-time", env.h.d.alarmByUuid(F.U1)?.let { it.hour to it.minute } == (7 to 15))
            T.check("pb.plan.allow-resolves", env.h.log.entries.last().let { it.resolves == asked.seq && it.status == ApplyStatus.APPLIED && it.by == QA })
            T.check("pb.plan.allow-cleared", o2.state.pending.isEmpty() && o2.notices.any { it is Notice.Applied })
            T.eq("pb.plan.allow-twice", SyncPlan.decide(F.cid(901), true, o2.state, env).acks, emptyList<Ack>())
            T.eq("pb.plan.redeliver", feed(env, o2.state, c).acks.single().status, Ack.APPLIED)
            val applied = (o2.notices.last { it is Notice.Applied } as Notice.Applied).change
            val (st3, ur) = SyncPlan.undo(applied.seq, o2.state, env)
            T.check("pb.plan.undo-done", ur is SyncPlan.UndoResult.Done)
            T.check("pb.plan.undo-time", env.h.d.alarmByUuid(F.U1)?.let { it.hour to it.minute } == (7 to 0))
            T.check("pb.plan.undo-logged", env.h.log.entries.last().let { it.undoes == applied.seq && it.by == "user" })
            T.eq("pb.plan.undo-twice", SyncPlan.undo(applied.seq, st3, env).second, SyncPlan.UndoResult.NotPossible("already-undone"))
            // L5 (was FINDING uploadable-undo): the owner's Undo of an agent change (0.2 External.undo: by=user,
            // requestId="", undoes=seq) is uploaded, with the wire requestId "undo:<seq>" (no new wire key).
            val up = LinkWire.uploadable(env.h.log.entries)
            val undoE = env.h.log.entries.last()
            T.check("pb.plan.undo-uploaded", up.any { it.seq == undoE.seq && it.undoes == applied.seq }) { "${up.map { "${it.seq}/${it.by}/${it.undoes}" }}" }
            val wire = LinkWire.changeJson(undoE) { "" }
            T.check("pb.plan.undo-wire-rid", wire?.get("requestId") == "undo:${applied.seq}" && wire?.containsKey("undoes") == false) { "$wire" }
            T.check("pb.plan.undo-wire-valid", wire != null && LinkMirror.change(wire) != null) { "$wire" }
            T.check("pb.plan.undo-is-undone", LinkWire.isUndone(env.h.log.entries, applied.seq))
            // L5 fix 2: the "Changed by" line over the real 0.2 host core: shown after the agent's applied edit, gone after Undo.
            val logBeforeUndo = ChangeLog(env.h.log.entries.filter { it.seq < undoE.seq })
            val afterAllow = applied.after!!
            T.check("pb.plan.changed-by-shown", LinkCopy.changedBy(logBeforeUndo.entries, afterAllow)?.first == "qa") { "${LinkCopy.changedBy(logBeforeUndo.entries, afterAllow)}" }
            T.eq("pb.plan.changed-by-undone", LinkCopy.changedBy(env.h.log.entries, env.h.d.alarmByUuid(F.U1)!!), null)
        }
        run {
            val env = HostEnv(Host(F.base()))
            val c = F.cmd(F.cid(902), "qa", "full", linkedMapOf("type" to "delete", "uuid" to F.U1))
            val o = feed(env, confirmed, c)
            T.eq("pb.plan.delete-asks", o.acks.single().status, Ack.NEEDS_APPROVAL)
            val asked = env.h.log.entries.last()
            val o2 = SyncPlan.decide(F.cid(902), false, o.state, env)
            T.check("pb.plan.deny-ack", o2.acks.single().let { it.status == Ack.REJECTED && it.reason == SyncPlan.R_DENIED }) { "${o2.acks}" }
            T.check("pb.plan.deny-kept", env.h.d.alarmByUuid(F.U1) != null)
            T.check("pb.plan.deny-logged", env.h.log.entries.last().let { it.resolves == asked.seq && it.status == ApplyStatus.REJECTED && it.note.startsWith("guard:denied") })
            T.check("pb.plan.deny-closed", Changes.pending(env.h.log).isEmpty())
            val ra = env.h.approve(ExternalChange.Delete(F.U1, asked.requestId), QA, asked.seq)
            T.check("pb.plan.allow-after-deny", ra.status == ApplyStatus.DUPLICATE && env.h.d.alarmByUuid(F.U1) != null) { "${ra.status} ${ra.reason}" }
            T.eq("pb.plan.deny-redeliver", feed(env, o2.state, c).acks.single().status, Ack.REJECTED)
        }
    }
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    try { PhaseBHostCases.run() } catch (t: Throwable) { T.check("phaseb.completed", false) { "threw ${t.stackTraceToString().take(900)}" } }
    val failed = T.failures.size
    val ok = failed == 0 && T.cases >= 50
    val sb = StringBuilder()
    sb.append("PHASEB cases=${T.cases} passed=${T.passed} failed=$failed\n")
    sb.append("GROUPS " + T.groupCounts.entries.joinToString(" ") { "${it.key}=${it.value}" } + "\n")
    sb.append("TIME %.1f s\n".format((System.nanoTime() - t0) / 1e9))
    PhaseBHostCases.findings.forEach { sb.append("FINDING ").append(it).append('\n') }
    sb.append(if (ok) "RESULT OK\n" else "RESULT FAIL\n")
    if (T.failures.isNotEmpty()) { sb.append("\n# failures\n"); T.failures.take(200).forEach { sb.append(it.take(1500)).append('\n') } }
    File(out, "phaseb-summary.txt").writeText(sb.toString())
    print(sb)
    if (!ok) exitProcess(1)
}
