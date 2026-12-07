package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentTable
import com.lulabs.wakelu.link.ApprovalLine
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkCopy.Detail
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkHttp.Outcome
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStatusView
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.LocalUpload
import com.lulabs.wakelu.link.PushMode
import com.lulabs.wakelu.link.Registration
import com.lulabs.wakelu.link.ServerStatus

/* L6 (Nov 9, 2026) — PROTOCOL v1.5 phone-side fixes from emulator QA Q1 + the UX review U1:
 *  F11 / U1-3  a terminal register answer turns Link fully off and the status line keeps saying why (off twins)
 *  F12         new credentials from register = a new device (seq 0, push token again)
 *  F4          local changes upload from the process ~1.5 s later; the 7302 job is the backstop
 *  F7          the approval notification never hides a guarded field: one-tap Allow only when it shows everything
 *  U1-4/U1-20  activity rows say "You undid it" / "You allowed it"
 *  F5          the Change access dialog pre-checks the level commands run at here, and any tap confirms */
object L6Cases {
    fun run() {
        T.group = "l6"
        terminal()
        offState()
        statusView()
        registration()
        localUpload()
        notifPlan()
        activity()
        agentDialog()
    }

    // ------------------------------------------------------------------------------------------------------ F11
    private fun terminal() {
        T.check("l6.f11.device-exists", LinkHttp.registerTerminal(Outcome.DeviceExists))
        T.check("l6.f11.access", LinkHttp.registerTerminal(Outcome.AccessRefused(403)) && LinkHttp.registerTerminal(Outcome.AccessRefused(302)))
        T.check("l6.f11.auth", LinkHttp.registerTerminal(Outcome.Auth(401, "bad-principal")) && LinkHttp.registerTerminal(Outcome.Auth(403, "revoked")))
        T.check("l6.f11.client-4xx", LinkHttp.registerTerminal(Outcome.Client(400, "bad-request")) && LinkHttp.registerTerminal(Outcome.Client(422, "")) &&
            LinkHttp.registerTerminal(Outcome.Client(499, "x")))
        T.check("l6.f11.retryable-not-terminal", !LinkHttp.registerTerminal(Outcome.Net("timeout")) && !LinkHttp.registerTerminal(Outcome.Server(503)) &&
            !LinkHttp.registerTerminal(Outcome.Server(530)) && !LinkHttp.registerTerminal(Outcome.Rate("rate")))
        T.check("l6.f11.local-not-terminal", !LinkHttp.registerTerminal(Outcome.Client(0, "save-device")) && !LinkHttp.registerTerminal(Outcome.Client(200, "bad-register")))
        T.check("l6.f11.ok-replaced-not-terminal", !LinkHttp.registerTerminal(Outcome.Ok(200, "{}")) && !LinkHttp.registerTerminal(Outcome.Replaced))
        // every terminal outcome maps to a status the off screen explains
        val st = listOf(Outcome.DeviceExists, Outcome.AccessRefused(403), Outcome.Auth(401, "x"), Outcome.Client(400, "y")).map { LinkHttp.statusOf(it) }
        T.check("l6.f11.terminal-status-in-refused-off", st.all { it in LinkState.REFUSED_OFF }) { "$st" }
    }

    private fun offState() {
        val on = LinkState(enabled = true, deviceId = "0123456789abcdef", deviceSeq = 7, registered = true, lastError = "device-exists",
            status = ServerStatus.DEVICE_EXISTS)
        for (s in LinkState.REFUSED_OFF) {
            val off = LinkState.offState(on.copy(status = s, lastError = "e:" + s.name.lowercase()), keyLost = false)
            T.check("l6.f11.off-keeps-error-${s.name.lowercase()}", !off.enabled && off.status == s && off.lastError == "e:" + s.name.lowercase()) { "$off" }
        }
        for (s in listOf(ServerStatus.CONNECTED, ServerStatus.OFFLINE, ServerStatus.REPLACED, ServerStatus.RATE_LIMITED, ServerStatus.OFF)) {
            val off = LinkState.offState(on.copy(status = s, lastError = "net"), keyLost = false)
            T.check("l6.f11.off-drops-error-${s.name.lowercase()}", off.lastError.isEmpty() && off.status == s) { "$off" }
        }
        T.check("l6.f11.refused-off-set", LinkState.REFUSED_OFF == setOf(ServerStatus.DEVICE_EXISTS, ServerStatus.ACCESS_REFUSED, ServerStatus.AUTH_FAILED, ServerStatus.ERROR))
    }

    // ------------------------------------------------------------------------------------------------- U1-3 view
    private fun statusView() {
        fun off(s: ServerStatus) = LinkStatusView.of(LinkState(enabled = false, status = s, lastError = "x"))
        T.eq("l6.u13.off-device-exists", off(ServerStatus.DEVICE_EXISTS).key, "link_status_device_exists")
        T.eq("l6.u13.off-access", off(ServerStatus.ACCESS_REFUSED).key, "link_status_access_off")   // FX2 (UX R4-8): the off twin
        T.eq("l6.u13.off-auth", off(ServerStatus.AUTH_FAILED).key, "link_status_auth_off")
        T.eq("l6.u13.off-error", off(ServerStatus.ERROR).key, "link_status_error_off")
        T.eq("l6.u13.off-replaced", off(ServerStatus.REPLACED).key, "link_status_replaced")
        T.eq("l6.u13.off-plain", off(ServerStatus.OFF).key, "link_status_off")
        T.eq("l6.u13.off-after-connected", off(ServerStatus.CONNECTED).key, "link_status_off")
        T.eq("l6.u13.off-offline", off(ServerStatus.OFFLINE).key, "link_status_off")
        T.check("l6.f11.off-no-push-no-agents", ServerStatus.values().all { s -> off(s).let { !it.showPush && !it.showAgents } })
        fun on(s: ServerStatus) = LinkStatusView.of(LinkState(enabled = true, status = s, push = PushMode.AVAILABLE, pushToken = "t", pushTokenSent = true, serverPush = "fcm"))
        T.eq("l6.u13.on-error-stays", on(ServerStatus.ERROR).key, "link_status_error")
        T.eq("l6.u13.on-auth-stays", on(ServerStatus.AUTH_FAILED).key, "link_status_auth")
        T.eq("l6.u13.on-connecting", on(ServerStatus.CONNECTING).key, "link_status_connecting")
        T.eq("l6.u13.on-off-is-connecting", on(ServerStatus.OFF).key, "link_status_connecting")
        T.check("l6.u13.on-connected", on(ServerStatus.CONNECTED).key in setOf("link_status_connected", "link_status_connected_push_off"))
        T.check("l6.u13.on-shows-push-agents", ServerStatus.values().all { s -> on(s).let { it.showPush && it.showAgents } })
        val all = ServerStatus.values().flatMap { listOf(off(it).key, on(it).key) }.toSet()
        T.eq("l6.u13.keys-complete", all - LinkStatusView.KEYS.toSet(), emptySet<String>())
    }

    // ------------------------------------------------------------------------------------------------------ F12
    private fun registration() {
        val k = LinkWire.Registered("0123456789abcdef", "key-a")
        val st = LinkState(enabled = true, deviceId = "0123456789abcdef", deviceSeq = 41, registered = false, pushTokenSent = true)
        val resume = Registration.after(st, k, k)
        T.check("l6.f12.resume-keeps-seq", !resume.fresh && resume.state.deviceSeq == 41L && resume.state.registered && resume.state.deviceId == k.deviceId) { "$resume" }
        val nk = LinkWire.Registered("fedcba9876543210", "key-b")
        val fresh = Registration.after(st, k, nk)
        T.check("l6.f12.new-creds-fresh", fresh.fresh && fresh.state.deviceSeq == 0L && !fresh.state.pushTokenSent && fresh.state.deviceId == nk.deviceId) { "$fresh" }
        val sameIdNewKey = Registration.after(st, k, k.copy(deviceKey = "key-c"))
        T.check("l6.f12.new-key-same-id-fresh", sameIdNewKey.fresh && sameIdNewKey.state.deviceSeq == 0L)
        val mismatch = Registration.after(st.copy(deviceId = "1111111111111111"), k, k)
        T.check("l6.f12.state-names-other-device", mismatch.fresh && mismatch.state.deviceSeq == 0L && mismatch.state.deviceId == k.deviceId)
        val keyless = Registration.after(LinkState(enabled = true, deviceSeq = 9), null, nk)
        T.check("l6.f12.keyless-fresh", keyless.fresh && keyless.state.deviceSeq == 0L && keyless.state.registered)
        T.check("l6.f12.must-save", Registration.mustSave(null, nk) && Registration.mustSave(k, nk) && !Registration.mustSave(k, k))
    }

    // ------------------------------------------------------------------------------------------------------- F4
    private fun localUpload() {
        val u = LocalUpload()
        T.eq("l6.f4.off-no-timer", u.onChange(enabled = false, inSync = false), null)
        T.eq("l6.f4.debounce", u.onChange(enabled = true, inSync = false), LocalUpload.DEBOUNCE_MS)
        T.eq("l6.f4.debounce-is-1500", LocalUpload.DEBOUNCE_MS, 1_500L)
        val g = u.onFire(enabled = true)
        T.check("l6.f4.fire-covers", g != null && g > 0)
        T.check("l6.f4.cancel-when-ok-and-quiet", u.cancelBackstop(ok = true, covered = g!!))
        T.check("l6.f4.keep-when-failed", !u.cancelBackstop(ok = false, covered = g))
        u.onChange(enabled = true, inSync = false)
        T.check("l6.f4.keep-when-newer-change", !u.cancelBackstop(ok = true, covered = g))
        T.eq("l6.f4.in-sync-no-timer", u.onChange(enabled = true, inSync = true), null)
        val g2 = u.onFire(enabled = true)!!
        T.check("l6.f4.in-sync-change-counts", g2 > g + 1)
        T.eq("l6.f4.fire-after-off", u.onFire(enabled = false), null)
        T.eq("l6.f4.custom-delay", LocalUpload(debounceMs = 10).onChange(enabled = true, inSync = false), 10L)
    }

    // ------------------------------------------------------------------------------------------------------- F7
    private fun notifPlan() {
        // L7 (security R2-1 / R2-7): notifPlan now takes the request's action; one-tap Allow needs exactly ONE known
        // guarded value line, shown FIRST (before the owner line). These are L6's F7 cases on that rule.
        val owner = Detail.Owner("link_owner_you", "user")
        fun f(n: Int) = (1..n).map { Detail.Field(ApprovalLine(if (it == 1) "volume" else "f$it", "b$it", "a$it")) }
        val one = LinkCopy.notifPlan("edit_plain", listOf(owner) + f(1))
        T.check("l6.f7.one-field-allow", one.allow && one.more == 0 && one.shown == f(1) + owner) { "$one" }
        val two = LinkCopy.notifPlan("edit_plain", listOf(owner) + f(2))
        T.check("l6.f7.two-fields-no-allow", !two.allow && two.more == 0 && two.shown == f(2) + owner) { "$two" }
        val eight = LinkCopy.notifPlan("edit_plain", listOf(owner) + f(8))
        T.check("l6.f7.eight-fields-more-5", !eight.allow && eight.more == 5 && eight.shown == f(3) + owner) { "$eight" }
        val four = LinkCopy.notifPlan("edit_plain", f(4))
        T.check("l6.f7.four-no-owner-more-1", !four.allow && four.more == 1 && four.shown == f(3))
        val label = Detail.Label("QA", "link_ago_min", 5)
        val warned = LinkCopy.notifPlan("edit_plain", listOf(owner) + f(1) + label)
        T.check("l6.f7.warning-blocks-allow-not-counted", !warned.allow && warned.more == 0 && warned.shown == f(1) + label + owner) { "$warned" }
        val warned5 = LinkCopy.notifPlan("edit_plain", listOf(owner) + f(5) + label)
        T.check("l6.f7.warning-shown-never-cut", !warned5.allow && warned5.more == 2 && warned5.shown.contains(label) && warned5.shown.count { it is Detail.Field } == 3)
        val del = (1..4).map { Detail.Field(ApprovalLine("f$it", "b$it", null)) }
        val d = LinkCopy.notifPlan("delete", listOf(owner) + del)
        T.check("l6.f7.delete-review", !d.allow && d.more == 1) { "$d" }
        val delOne = LinkCopy.notifPlan("delete", listOf(owner, Detail.Field(ApprovalLine("time", "7:00", null))))
        T.check("l6.f7.value-line-no-allow", !delOne.allow)
        // L7 (R2-7): a request with NO value line no longer gets one-tap Allow (L6: title-only / days-off allowed)
        val titleOnly = LinkCopy.notifPlan("off", listOf(owner, Detail.Unavailable))
        T.check("l7.r27.title-only-review", !titleOnly.allow && titleOnly.more == 0 && titleOnly.shown == listOf(Detail.Unavailable, owner)) { "$titleOnly" }
        T.check("l7.r27.empty-review", !LinkCopy.notifPlan("daysoff_add", emptyList()).allow)
        T.eq("l6.f7.notif-fields", LinkCopy.NOTIF_FIELDS, 3)
        // the real delete lines (time, days, label) never get one-tap Allow
        val a = F.alarm(1, 7, 0)
        val real = LinkCopy.approvalLines(ChangeAction.DELETE, a, null) { "" }
        T.check("l6.f7.real-delete", real.size >= 3 && !LinkCopy.notifPlan("delete", real.map { Detail.Field(it) }).allow) { "$real" }
        val moved = LinkCopy.approvalLines(ChangeAction.EDIT, a, a.copy(hour = 8)) { "" }
        T.check("l6.f7.real-time-move-allow", moved.size == 1 && LinkCopy.notifPlan("edit", listOf(owner) + moved.map { Detail.Field(it) }).allow) { "$moved" }
    }

    // --------------------------------------------------------------------------------------------- U1-4 / U1-20
    private fun activity() {
        val a = F.alarm(1, 7, 0)
        fun e(seq: Long, by: String, action: ChangeAction, status: ApplyStatus = ApplyStatus.APPLIED, undoes: Long = 0, note: String = "") =
            Change(seq = seq, at = F.NOW + seq, by = by, action = action, alarmUuid = F.U1, after = a, before = a, status = status, undoes = undoes, note = note)
        val edit = e(1, "agent:qa", ChangeAction.EDIT)
        val undo = e(2, "user", ChangeAction.UNDO, undoes = 1)
        val allowed = e(3, "agent:qa", ChangeAction.DISABLE, note = "guard:approved")
        val allowedUndone = e(4, "agent:qa", ChangeAction.DISABLE, note = "guard:approved")
        val undo4 = e(5, "user", ChangeAction.UNDO, undoes = 4)
        val plain = e(6, "agent:qa", ChangeAction.ENABLE)
        val withRange = e(7, "agent:qa", ChangeAction.EDIT, note = "daysoff:add:2026-12-24:2026-12-26:Trip guard:approved")
        val rows = LinkCopy.activity(listOf(edit, undo, allowed, allowedUndone, undo4, plain, withRange), emptyList()).associateBy { it.seq }
        T.eq("l6.u14.undone", rows[1L]?.statusKey, "link_st_undone")
        T.eq("l6.u120.allowed", rows[3L]?.statusKey, "link_st_allowed")
        T.eq("l6.u14.undone-wins-over-allowed", rows[4L]?.statusKey, "link_st_undone")
        T.eq("l6.u14.plain-done", rows[6L]?.statusKey, "link_st_applied")
        T.eq("l6.u120.allowed-token-among-others", rows[7L]?.statusKey, "link_st_allowed")
        T.check("l6.u14.user-undo-not-a-row", rows[2L] == null && rows[5L] == null)
        val refused = LinkCopy.activity(listOf(e(8, "agent:qa", ChangeAction.EDIT, status = ApplyStatus.REJECTED, note = "guard:approved")), emptyList())
        T.check("l6.u120.refused-not-allowed", refused.single().statusKey != "link_st_allowed")
        T.check("l6.u14.keys-listed", LinkCopy.allKeys().containsAll(listOf("link_st_undone", "link_st_allowed")))
    }

    // ------------------------------------------------------------------------------------------------------- F5
    private fun agentDialog() {
        fun info(level: AgentLevel, revoked: Boolean = false) = LinkWire.AgentInfo("qa", "c1", level, F.NOW, revoked, false)
        val none = emptyList<LocalAgent>()
        // not confirmed here: commands run at most at Edit own; any tap (also the server's own level) confirms
        // L7 fix 3 (docs D2 item 2): an unconfirmed agent pre-checks the SERVER's level — what it asked for (L6: Edit own)
        T.eq("l6.f5.unconfirmed-precheck", AgentTable.dialogLevel(info(AgentLevel.FULL), none), AgentLevel.FULL)
        T.check("l6.f5.unconfirmed-any-tap", AgentLevel.values().all { AgentTable.pickChanges(info(AgentLevel.FULL), none, it) })
        T.eq("l6.f5.unconfirmed-view", AgentTable.dialogLevel(info(AgentLevel.VIEW), none), AgentLevel.VIEW)
        T.check("l6.f5.unconfirmed-view-tap", AgentTable.pickChanges(info(AgentLevel.VIEW), none, AgentLevel.VIEW))
        val unconf = listOf(LocalAgent("qa", AgentLevel.FULL, confirmedAt = 0))
        T.check("l6.f5.unconfirmed-entry-tap", AgentTable.pickChanges(info(AgentLevel.FULL), unconf, AgentLevel.FULL))
        // confirmed: the effective level is pre-checked; tapping it is a no-op only when server and phone both have it
        val conf = listOf(LocalAgent("qa", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY))
        T.eq("l6.f5.confirmed-precheck", AgentTable.dialogLevel(info(AgentLevel.FULL), conf), AgentLevel.FULL)
        T.check("l6.f5.confirmed-same-noop", !AgentTable.pickChanges(info(AgentLevel.FULL), conf, AgentLevel.FULL))
        T.check("l6.f5.confirmed-lower", AgentTable.pickChanges(info(AgentLevel.FULL), conf, AgentLevel.VIEW))
        val confLow = listOf(LocalAgent("qa", AgentLevel.EDIT_OWN, confirmedAt = F.NOW - F.DAY))
        T.eq("l6.f5.confirmed-phone-lower-precheck", AgentTable.dialogLevel(info(AgentLevel.FULL), confLow), AgentLevel.EDIT_OWN)
        T.check("l6.f5.confirmed-align-server", AgentTable.pickChanges(info(AgentLevel.FULL), confLow, AgentLevel.EDIT_OWN))
        T.eq("l6.f5.confirmed-server-lower-precheck", AgentTable.dialogLevel(info(AgentLevel.VIEW), conf), AgentLevel.VIEW)
        T.check("l6.f5.confirmed-server-lower-tap-sent", AgentTable.pickChanges(info(AgentLevel.VIEW), conf, AgentLevel.VIEW))
        val removed = listOf(LocalAgent("qa", AgentLevel.FULL, revoked = true, confirmedAt = F.NOW))
        T.eq("l6.f5.removed-precheck-server", AgentTable.dialogLevel(info(AgentLevel.EDIT_OWN), removed), AgentLevel.EDIT_OWN)
        // the setLevel the activity runs after a successful POST confirms the agent
        val after = AgentTable.setLevel(none, "qa", AgentLevel.EDIT_OWN, F.NOW)
        T.check("l6.f5.set-level-confirms", AgentTable.confirmed(after, "qa") && !AgentTable.pickChanges(info(AgentLevel.EDIT_OWN), after, AgentLevel.EDIT_OWN))
    }
}
