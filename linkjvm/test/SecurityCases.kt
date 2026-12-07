package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentPolicy
import com.lulabs.wakelu.link.AgentTable
import com.lulabs.wakelu.link.LedgerEntry
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkHttp.Outcome
import com.lulabs.wakelu.link.LinkIds
import com.lulabs.wakelu.link.LinkIo
import com.lulabs.wakelu.link.LinkNext
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.ServerStatus
import com.lulabs.wakelu.link.SyncPlan
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/* PROTOCOL v1.3 (security review) on the phone: the phone's own agent table (S1/S2), the per-agent add quota (N2),
 * approval prompts that show every field (M1), resume-with-key registration + device-exists (M2), Allow / Deny only
 * through External's logged entry (M3), `next` = scheduled ring only (S6), upload tidy (P10), notification ids (N10),
 * capped FIS reads (N6). Real 0.2 External + frozen engine through FakeEnv, as in PlanCases. */
object SecurityCases {
    private fun today(env: FakeEnv) = Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()

    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, today(env)).items, st, env)

    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)

    private val ON = LinkState(enabled = true, agents = PlanCases.CONFIRMED)
    private val UNCONFIRMED = LinkState(enabled = true)

    private fun change(json: String): ExternalChange = (LinkWire.decodeChangeJson(json, "aide:q", F.TODAY) as LinkWire.Dec.Ok).change

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, F.ZONE).toInstant().toEpochMilli()

    fun run() {
        T.group = "security"
        agentTable()
        quota()
        planGate()
        approvals()
        register()
        next()
        upload()
        ids()
    }

    // ------------------------------------------------------------------------------------- S1/S2 the phone's table
    private fun agentTable() {
        val none = emptyList<LocalAgent>()
        T.eq("v13.table.unknown-full-capped", AgentTable.effective(none, "aide", AgentLevel.FULL), AgentLevel.EDIT_OWN)
        T.eq("v13.table.unknown-view-stays", AgentTable.effective(none, "aide", AgentLevel.VIEW), AgentLevel.VIEW)
        T.eq("v13.table.unknown-edit-own", AgentTable.effective(none, "aide", AgentLevel.EDIT_OWN), AgentLevel.EDIT_OWN)
        val conf = AgentTable.confirmOnSetupKey(none, "aide", AgentLevel.FULL, 5)
        T.eq("v13.table.confirmed-full", AgentTable.effective(conf, "aide", AgentLevel.FULL), AgentLevel.FULL)
        T.eq("v13.table.server-lower-wins", AgentTable.effective(conf, "aide", AgentLevel.VIEW), AgentLevel.VIEW)
        val lowered = AgentTable.setLevel(conf, "aide", AgentLevel.EDIT_OWN, 6)
        T.eq("v13.table.phone-lower-wins", AgentTable.effective(lowered, "aide", AgentLevel.FULL), AgentLevel.EDIT_OWN)
        T.check("v13.table.server-cannot-raise", AgentTable.effective(lowered, "aide", AgentLevel.FULL) != AgentLevel.FULL)
        val gone = AgentTable.revoke(lowered, "aide", 7)
        T.eq("v13.table.revoked-null", AgentTable.effective(gone, "aide", AgentLevel.FULL), null)
        T.check("v13.table.revoke-keeps-level", AgentTable.find(gone, "aide")?.let { it.revoked && it.level == AgentLevel.EDIT_OWN && it.confirmedAt == 7L } == true)
        T.check("v13.table.setlevel-keeps-revoke", AgentTable.setLevel(gone, "aide", AgentLevel.FULL, 8).let { AgentTable.revoked(it, "aide") && AgentTable.effective(it, "aide", AgentLevel.FULL) == null })
        T.check("v13.table.setup-key-clears-revoke", AgentTable.confirmOnSetupKey(gone, "aide", AgentLevel.VIEW, 9).let { !AgentTable.revoked(it, "aide") && AgentTable.effective(it, "aide", AgentLevel.FULL) == AgentLevel.VIEW })
        T.check("v13.table.other-agent-untouched", AgentTable.effective(gone, "qa", AgentLevel.FULL) == AgentLevel.EDIT_OWN && gone.size == 1)
        var many = none
        for (i in 0 until 70) many = AgentTable.confirmOnSetupKey(many, "a$i", AgentLevel.VIEW, i.toLong() + 1)
        T.check("v13.table.capped-64", many.size == LinkState.AGENTS_MAX && many.last().name == "a69" && AgentTable.find(many, "a0") == null) { "${many.size}" }
        T.check("v13.table.upsert-one-entry", AgentTable.setLevel(AgentTable.setLevel(conf, "aide", AgentLevel.VIEW, 2), "aide", AgentLevel.FULL, 3).size == 1)
        val info = LinkWire.AgentInfo("aide", "abc.access", AgentLevel.FULL, 0, revoked = false, setupKeyAvailable = false)
        T.eq("v13.table.row-unconfirmed", AgentTable.row(info, none), AgentTable.Row("aide", AgentLevel.EDIT_OWN, confirmed = false, removed = false))
        T.eq("v13.table.row-confirmed", AgentTable.row(info, conf), AgentTable.Row("aide", AgentLevel.FULL, confirmed = true, removed = false))
        T.eq("v13.table.row-local-revoke", AgentTable.row(info, gone).let { it.removed to it.level }, true to null)
        T.eq("v13.table.row-server-revoke", AgentTable.row(info.copy(revoked = true), conf).let { it.removed to it.level }, true to null)
    }

    // ------------------------------------------------------------------------------------- N2 per-agent add quota
    private fun quota() {
        val add = change("{\"type\":\"add\",\"hour\":5,\"minute\":0}")
        fun own(n: Int, by: String = "agent:aide", start: Long = 100) = (0 until n).map { F.alarm(start + it, 6, it % 60, by = by) }
        T.eq("v13.quota.at-10-full", AgentPolicy.decide(add, "aide", AgentLevel.FULL, own(10)), AgentPolicy.Decision.Forbidden(AgentPolicy.R_QUOTA))
        T.eq("v13.quota.at-10-edit-own", AgentPolicy.decide(add, "aide", AgentLevel.EDIT_OWN, own(10)), AgentPolicy.Decision.Forbidden(AgentPolicy.R_QUOTA))
        T.eq("v13.quota.at-9", AgentPolicy.decide(add, "aide", AgentLevel.FULL, own(9)), AgentPolicy.Decision.Pass)
        T.eq("v13.quota.test-alarm-not-counted", AgentPolicy.decide(add, "aide", AgentLevel.FULL, own(9) + F.alarm(300, 1, 0, by = "agent:aide", isTest = true)), AgentPolicy.Decision.Pass)
        T.eq("v13.quota.others-not-counted", AgentPolicy.decide(add, "aide", AgentLevel.FULL, own(9) + own(5, "agent:claude-code", 400) + own(3, "user", 500)), AgentPolicy.Decision.Pass)
        T.eq("v13.quota.view-is-level", AgentPolicy.decide(add, "aide", AgentLevel.VIEW, own(10)), AgentPolicy.Decision.Forbidden(AgentPolicy.R_LEVEL))
        T.eq("v13.quota.edit-not-limited", AgentPolicy.decide(change("{\"type\":\"edit\",\"uuid\":\"${F.u(100)}\",\"patch\":{\"label\":\"x\"}}"), "aide", AgentLevel.FULL, own(10)), AgentPolicy.Decision.Pass)
        T.eq("v13.quota.const", AgentPolicy.QUOTA, 10)
        // through the plan: aide owns U2 already; 9 adds pass, the 10th is refused, logged and acked
        val env = FakeEnv(F.base())
        val cmds = (1..10).map { F.cmd(F.cid(700 + it), "aide", "full", ch("type" to "add", "hour" to 4L, "minute" to it.toLong())) }
        val o = feed(env, ON, *cmds.toTypedArray())
        T.eq("v13.quota.plan-acks", o.acks.map { it.status }, List(9) { Ack.APPLIED } + Ack.REJECTED)
        T.eq("v13.quota.plan-reason", o.acks.last().reason, AgentPolicy.R_QUOTA)
        T.eq("v13.quota.plan-owned", AgentPolicy.ownedBy("aide", env.d.alarms), 10)
        T.eq("v13.quota.plan-logged", env.log.entries.last().let { it.status to LinkCopy.reasonToken(it.note) }, ApplyStatus.REJECTED to AgentPolicy.R_QUOTA)
        T.eq("v13.quota.copy", LinkCopy.reasonKey(ApplyStatus.REJECTED, AgentPolicy.R_QUOTA), "link_why_quota")
    }

    // ------------------------------------------------------------------------------------- S1/S2 + M3 in SyncPlan
    private class Counting(d: com.lulabs.wakelu.data.StoreData) : FakeEnv(d) {
        var approveCalls = 0; var denyCalls = 0
        override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult { approveCalls++; return super.approve(change, by, asked) }
        override fun deny(denied: Change, asked: Change): Change { denyCalls++; return super.deny(denied, asked) }
    }

    private fun planGate() {
        // locally removed agent: refused before External, logged, acked
        val env = FakeEnv(F.base())
        val removed = ON.copy(agents = AgentTable.revoke(ON.agents, "aide", F.NOW))
        val o = feed(env, removed, F.cmd(F.cid(801), "aide", "full", ch("type" to "edit", "uuid" to F.U2, "patch" to ch("label" to "x"))))
        T.eq("v13.plan.revoked-ack", o.acks.single().let { it.status to it.reason }, Ack.REJECTED to AgentPolicy.R_REVOKED)
        T.check("v13.plan.revoked-not-applied", env.applyCalls == 0 && env.d.alarmByUuid(F.U2)?.label == "")
        T.eq("v13.plan.revoked-logged", env.log.entries.last().let { it.by to LinkCopy.reasonToken(it.note) }, "agent:aide" to AgentPolicy.R_REVOKED)
        T.eq("v13.plan.revoked-copy", LinkCopy.reasonKey(ApplyStatus.REJECTED, AgentPolicy.R_REVOKED), "link_why_revoked")
        T.check("v13.plan.revoked-other-agent-ok", feed(env, removed, F.cmd(F.cid(802), "qa", "full", ch("type" to "edit", "uuid" to F.U2, "patch" to ch("label" to "y")))).acks.single().status == Ack.APPLIED)

        // an agent the owner never confirmed on this phone: "full" from the server runs as edit_own
        val env2 = FakeEnv(F.base())
        val o2 = feed(env2, UNCONFIRMED,
            F.cmd(F.cid(811), "aide", "full", ch("type" to "delete", "uuid" to F.U1)),
            F.cmd(F.cid(812), "aide", "full", ch("type" to "edit", "uuid" to F.U2, "patch" to ch("label" to "Mine"))),
            F.cmd(F.cid(813), "aide", "full", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27")),
            F.cmd(F.cid(814), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "x"))))
        T.eq("v13.plan.unconfirmed-capped", o2.acks.map { it.status to it.reason }, listOf(Ack.REJECTED to AgentPolicy.R_LEVEL, Ack.APPLIED to "",
            Ack.REJECTED to AgentPolicy.R_LEVEL, Ack.REJECTED to AgentPolicy.R_LEVEL))
        T.check("v13.plan.unconfirmed-nothing-pending", o2.state.pending.isEmpty() && env2.d.alarmByUuid(F.U1) != null)
        // confirmed at edit_own on the phone, full on the server: still edit_own
        val env3 = FakeEnv(F.base())
        val lowered = ON.copy(agents = AgentTable.setLevel(ON.agents, "aide", AgentLevel.EDIT_OWN, F.NOW))
        T.eq("v13.plan.phone-level-wins", feed(env3, lowered, F.cmd(F.cid(821), "aide", "full", ch("type" to "delete", "uuid" to F.U1))).acks.single().reason, AgentPolicy.R_LEVEL)

        // agentsChanged: removing the agent drops its open approvals (refused, logged, acked, notification gone)
        val env4 = FakeEnv(F.base())
        val p = feed(env4, ON, F.cmd(F.cid(831), "aide", "full", ch("type" to "delete", "uuid" to F.U1)),
            F.cmd(F.cid(832), "qa", "full", ch("type" to "set_enabled", "uuid" to F.U2, "enabled" to false)))
        T.eq("v13.plan.changed-setup", p.state.pending.size, 2)
        val c1 = SyncPlan.agentsChanged(AgentTable.revoke(p.state.agents, "aide", F.NOW), p.state, env4)
        T.eq("v13.plan.changed-revoke-acks", c1.acks.map { Triple(it.commandId, it.status, it.reason) }, listOf(Triple(F.cid(831), Ack.REJECTED, AgentPolicy.R_REVOKED)))
        T.eq("v13.plan.changed-revoke-kept", c1.state.pending.map { it.commandId }, listOf(F.cid(832)))
        T.check("v13.plan.changed-revoke-notice", c1.notices == listOf(Notice.ApprovalGone(F.cid(831))) && c1.upload)
        T.check("v13.plan.changed-revoke-ledger", c1.state.ledger.any { it == LedgerEntry(F.cid(831), "aide:r-${F.cid(831)}", Ack.REJECTED, AgentPolicy.R_REVOKED, env4.now) })
        T.eq("v13.plan.changed-revoke-logged", env4.log.entries.last().let { it.status to LinkCopy.reasonToken(it.note) }, ApplyStatus.REJECTED to AgentPolicy.R_REVOKED)
        T.check("v13.plan.changed-revoke-table", AgentTable.revoked(c1.state.agents, "aide"))
        // lowering qa to edit_own drops its request on aide's alarm (level no longer allows it)
        val c2 = SyncPlan.agentsChanged(AgentTable.setLevel(c1.state.agents, "qa", AgentLevel.EDIT_OWN, F.NOW), c1.state, env4)
        T.eq("v13.plan.changed-lower-acks", c2.acks.map { it.commandId to it.reason }, listOf(F.cid(832) to AgentPolicy.R_LEVEL))
        T.check("v13.plan.changed-lower-empty", c2.state.pending.isEmpty() && env4.d.alarmByUuid(F.U2)?.enabled == true)
        // an unrelated change keeps everything
        val env5 = FakeEnv(F.base())
        val p5 = feed(env5, ON, F.cmd(F.cid(841), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
        val c3 = SyncPlan.agentsChanged(AgentTable.revoke(p5.state.agents, "opencode", F.NOW), p5.state, env5)
        T.check("v13.plan.changed-unrelated", c3.acks.isEmpty() && c3.state.pending.size == 1 && c3.notices.isEmpty() && !c3.upload)

        // Allow after a removal that hasn't been processed yet: refused, never applied, approve never called
        val env6 = Counting(F.base())
        val p6 = feed(env6, ON, F.cmd(F.cid(851), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
        val raced = p6.state.copy(agents = AgentTable.revoke(p6.state.agents, "aide", F.NOW))
        val a6 = SyncPlan.decide(F.cid(851), true, raced, env6)
        T.eq("v13.plan.allow-after-revoke", a6.acks.single().let { it.status to it.reason }, Ack.REJECTED to AgentPolicy.R_REVOKED)
        T.check("v13.plan.allow-after-revoke-kept", env6.d.alarmByUuid(F.U1) != null && env6.approveCalls == 0 && a6.state.pending.isEmpty())

        // M3: Allow with no NEEDS_APPROVAL entry in the log -> guard:external, the host's approve is NOT called;
        // Deny with none -> only recorded
        class NoLog : FakeEnv(F.base()) {
            var approveCalls = 0; var denyCalls = 0
            override fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult {
                applyCalls++; approvedFlags += approved
                return ApplyResult(ApplyStatus.NEEDS_APPROVAL, "guard:user-alarm", LinkWire.uuidOf(change))
            }
            override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult { approveCalls++; return super.approve(change, by, asked) }
            override fun deny(denied: Change, asked: Change): Change { denyCalls++; return super.deny(denied, asked) }
        }
        val env7 = NoLog()
        val p7 = feed(env7, ON, F.cmd(F.cid(861), "aide", "full", ch("type" to "delete", "uuid" to F.U1)),
            F.cmd(F.cid(862), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1)))
        val a7 = SyncPlan.decide(F.cid(861), true, p7.state, env7)
        T.eq("plan.m3.allow-without-entry", a7.acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_GUARD_EXTERNAL)
        T.check("v13.m3.allow-without-entry-no-approve", env7.approveCalls == 0 && env7.approvedFlags.none { it } && env7.d.alarmByUuid(F.U1) != null)
        val logBefore = env7.log.entries.size
        val d7 = SyncPlan.decide(F.cid(862), false, a7.state, env7)
        T.eq("v13.m3.deny-without-entry", d7.acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_DENIED)
        T.check("v13.m3.deny-without-entry-recorded", env7.denyCalls == 0 && env7.log.entries.size > logBefore && env7.log.entries.last().status == ApplyStatus.REJECTED)
        // with the entry: approve / deny ARE called, once each
        val env8 = Counting(F.base())
        val p8 = feed(env8, ON, F.cmd(F.cid(871), "aide", "full", ch("type" to "delete", "uuid" to F.U1)),
            F.cmd(F.cid(872), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1)))
        val a8 = SyncPlan.decide(F.cid(871), true, p8.state, env8)
        SyncPlan.decide(F.cid(872), false, a8.state, env8)
        T.check("v13.m3.with-entry-calls-host", env8.approveCalls == 1 && env8.denyCalls == 1 && env8.d.alarmByUuid(F.U1) == null)
        // a re-asked approval (phone lost its list) runs at the effective level: revoked meanwhile -> refused
        val env9 = FakeEnv(F.base())
        val c9 = F.cmd(F.cid(881), "aide", "full", ch("type" to "delete", "uuid" to F.U1))
        feed(env9, ON, c9)
        T.eq("v13.plan.reask-revoked", feed(env9, removed, c9).acks.single().reason, AgentPolicy.R_REVOKED)
    }

    // ------------------------------------------------------------------------------------- M1 approval details
    private fun approvals() {
        val env = FakeEnv(F.base())
        val o = feed(env, ON, F.cmd(F.cid(901), "aide", "full", ch("type" to "edit", "uuid" to F.U1,
            "patch" to ch("hour" to 6L, "minute" to 45L, "volume" to 30L, "vibrate" to false, "label" to "Gym"))))
        T.eq("v13.m1.multi-asks", o.acks.single().status, Ack.NEEDS_APPROVAL)
        val p = o.state.pending.single()
        T.eq("v13.m1.multi-fields", p.lines.map { it.field }, listOf(LinkCopy.F_TIME, LinkCopy.F_VOLUME, LinkCopy.F_VIBRATE, LinkCopy.F_LABEL))
        T.eq("v13.m1.multi-time", p.lines.first(), com.lulabs.wakelu.link.ApprovalLine("time", "7:00", "6:45"))
        T.eq("v13.m1.multi-values", p.lines.drop(1).map { Triple(it.field, it.before, it.after) },
            listOf(Triple("volume", "70", "30"), Triple("vibrate", "true", "false"), Triple("label", "", "Gym")))
        T.eq("v13.m1.multi-owner", p.owner, "user")
        T.eq("v13.m1.multi-no-label-history", p.labelBy, "")
        val det = LinkCopy.details(p, F.NOW)
        T.check("v13.m1.details-owner-first", det.first() == LinkCopy.Detail.Owner("link_owner_you", "user") && det.size == 5) { "$det" }

        // relabel (never guarded) then delete: the prompt says who changed the label and lists what is deleted
        val env2 = FakeEnv(F.base())
        val r1 = feed(env2, ON, F.cmd(F.cid(911), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Nap"))))
        T.eq("v13.m1.relabel-applied", r1.acks.single().status, Ack.APPLIED)
        env2.now = F.NOW + 5 * 60_000
        val r2 = feed(env2, r1.state, F.cmd(F.cid(912), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
        val p2 = r2.state.pending.single()
        T.eq("v13.m1.delete-lines", p2.lines.map { Triple(it.field, it.before, it.after) },
            listOf(Triple("time", "7:00", null), Triple("days", (com.lulabs.wakelu.engine.Days.WEEKDAYS).toString(), null), Triple("label", "Nap", null)))
        T.eq("v13.m1.delete-owner", p2.owner, "user")
        T.eq("v13.m1.delete-label-by", p2.labelBy to p2.labelAt, "agent:aide" to F.NOW)
        val det2 = LinkCopy.details(p2, env2.now)
        T.eq("v13.m1.delete-details-label", det2.last(), LinkCopy.Detail.Label("Aide", "link_ago_min", 5L))
        T.eq("v13.m1.delete-details-size", det2.size, 5)
        // the user's own relabel is not "label changed by" news
        val env3 = FakeEnv(F.base())
        env3.record(Change(seq = 0, at = F.NOW, by = "user", action = ChangeAction.EDIT, alarmUuid = F.U1, before = env3.d.alarm(1),
            after = env3.d.alarm(1)!!.copy(label = "Mine"), requestId = "", status = ApplyStatus.APPLIED, note = ""))
        env3.d = env3.d.withAlarm(env3.d.alarm(1)!!.copy(label = "Mine"))
        val p3 = feed(env3, ON, F.cmd(F.cid(921), "aide", "full", ch("type" to "delete", "uuid" to F.U1))).state.pending.single()
        T.check("v13.m1.user-label-not-flagged", p3.labelBy.isEmpty() && p3.lines.last() == com.lulabs.wakelu.link.ApprovalLine("label", "Mine", null)) { "${p3.labelBy} ${p3.lines}" }
        // another agent's alarm: "Created by Claude Code"
        val env4 = FakeEnv(F.base())
        val p4 = feed(env4, ON, F.cmd(F.cid(931), "aide", "full", ch("type" to "delete", "uuid" to F.U3))).state.pending.single()
        T.eq("v13.m1.owner-agent", p4.owner, "agent:claude-code")
        T.eq("v13.m1.owner-agent-detail", LinkCopy.details(p4, F.NOW).first(), LinkCopy.Detail.Owner("link_owner_agent", "Claude Code"))
        T.check("v13.m1.delete-one-off-date", p4.lines.map { it.field } == listOf("time", "days", "date", "label") && p4.lines[2].before == F.TODAY.plusDays(1).toString()) { "${p4.lines}" }
        // another app's: "Created by another app"
        val p5 = feed(env4, ON, F.cmd(F.cid(932), "aide", "full", ch("type" to "delete", "uuid" to F.U5))).state.pending.last()
        T.eq("v13.m1.owner-app", LinkCopy.ownerKey(p5.owner), "link_owner_app")
        // on/off: L7 (security R2-1) — the guarded value is a line too ("Alarm: On → Off"), not only the (truncatable) title
        val env6 = FakeEnv(F.base())
        val p6 = feed(env6, ON, F.cmd(F.cid(941), "aide", "full", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false))).state.pending.single()
        T.check("l7.r21.off-enabled-line", p6.lines == listOf(com.lulabs.wakelu.link.ApprovalLine(LinkCopy.F_ENABLED, "true", "false"))) { "${p6.lines}" }
        // days off: no alarm, no owner line — L7 (R2-1): the range line ("Days off: Nov 26 – Nov 27 (silences N alarms)")
        val p7 = feed(env6, ON, F.cmd(F.cid(942), "aide", "full", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27"))).state.pending.last()
        T.check("l7.r21.daysoff-range-line", p7.lines.size == 1 && p7.lines[0].field == LinkCopy.F_DAYSOFF && p7.owner.isEmpty() &&
            LinkCopy.parseDaysOff(p7.lines[0].after)?.let { it.first == "2026-11-26" && it.second == "2026-11-27" && it.third == p7.silences } == true &&
            LinkCopy.details(p7, F.NOW) == listOf(LinkCopy.Detail.Field(p7.lines[0]))) { "${p7.lines} ${p7.silences}" }
        // pure helpers
        T.eq("v13.m1.ago", listOf(0L, 59_999L, 60_000L, 3_600_000L, 86_400_000L * 3).map { LinkCopy.agoKey(F.NOW, F.NOW - it) },
            listOf("link_ago_now" to 0L, "link_ago_now" to 0L, "link_ago_min" to 1L, "link_ago_hours" to 1L, "link_ago_days" to 3L))
        T.eq("v13.m1.owner-keys", listOf("user", "restore", "agent:aide", "app", "app:com.x", "").map { LinkCopy.ownerKey(it) },
            listOf("link_owner_you", "link_owner_you", "link_owner_agent", "link_owner_app", "link_owner_app", null))
        T.check("v13.m1.lines-capped", LinkCopy.LINES_MAX == 20 && LinkCopy.FIELDS.size == 17 && LinkCopy.FIELDS.distinct().size == 17)
        T.check("v13.m1.keys-listed", LinkCopy.FIELDS.all { LinkCopy.fieldKey(it) in LinkCopy.allKeys() } && LinkCopy.VALUE_KEYS.all { it in LinkCopy.allKeys() })
    }

    // ------------------------------------------------------------------------------------- M2 registration
    private fun register() {
        val key = "B".repeat(43)
        val mine = LinkWire.Registered("0123456789abcdef", key)
        T.eq("v13.m2.resume", LinkWire.decodeRegisterResume("{\"deviceId\":\"0123456789abcdef\",\"resumed\":true}", mine), mine)
        T.eq("v13.m2.resume-other-id", LinkWire.decodeRegisterResume("{\"deviceId\":\"fedcba9876543210\",\"resumed\":true}", mine), null)
        T.eq("v13.m2.resume-not-flagged", LinkWire.decodeRegisterResume("{\"deviceId\":\"0123456789abcdef\"}", mine), null)
        T.eq("v13.m2.fresh-key", LinkWire.decodeRegisterResume("{\"deviceId\":\"fedcba9876543210\",\"deviceKey\":\"${"C".repeat(43)}\"}", mine),
            LinkWire.Registered("fedcba9876543210", "C".repeat(43)))
        T.eq("v13.m2.bad-key-shape", LinkWire.decodeRegisterResume("{\"deviceId\":\"fedcba9876543210\",\"deviceKey\":\"short\"}", mine), null)
        T.eq("v13.m2.garbage", LinkWire.decodeRegisterResume("not json", mine), null)
        val de = LinkHttp.classify(409, "application/json", "{\"error\":\"device-exists\"}")
        T.eq("v13.m2.device-exists", de, Outcome.DeviceExists)
        T.eq("v13.m2.device-exists-status", LinkHttp.statusOf(de), ServerStatus.DEVICE_EXISTS)
        T.check("v13.m2.device-exists-no-retry", !LinkHttp.retryable(de) && !LinkHttp.deviceGone(de))
        T.eq("v13.m2.device-exists-code", LinkHttp.errorCode(de), "device-exists")
        T.check("v13.m2.gone-keeps-key", LinkHttp.deviceGone(Outcome.Auth(401, "device-key")) && LinkHttp.deviceGone(Outcome.Client(409, "offline")) && !LinkHttp.deviceGone(Outcome.Replaced))
        val s = LinkState(enabled = true, deviceId = "0123456789abcdef", deviceSeq = 42, registered = true, pushToken = "tok:en", pushTokenSent = true,
            agents = PlanCases.CONFIRMED, undone = listOf(4L), ledger = listOf(LedgerEntry(F.cid(1), "aide:y", Ack.APPLIED, "", 7)),
            unsentAcks = listOf(Ack(F.cid(3), Ack.REJECTED, "denied", F.U1)), status = ServerStatus.CONNECTED, lastSyncAt = 99)
        val off = LinkState.offState(s, keyLost = false)
        T.check("v13.m2.off-keeps", off.deviceId == "0123456789abcdef" && off.deviceSeq == 42L && off.agents == PlanCases.CONFIRMED && off.undone == listOf(4L) && off.lastSyncAt == 99L)
        T.check("v13.m2.off-drops", !off.enabled && !off.registered && off.pushToken.isEmpty() && !off.pushTokenSent && off.ledger.isEmpty() && off.unsentAcks.isEmpty() && off.pending.isEmpty())
        val lost = LinkState.offState(s, keyLost = true)
        T.check("v13.m2.off-replaced", lost.deviceId.isEmpty() && lost.deviceSeq == 0L && lost.agents == PlanCases.CONFIRMED)
        T.check("v13.m2.default-unregistered", !LinkState().registered && LinkState().agents.isEmpty())
    }

    // ------------------------------------------------------------------------------------- S6 next = scheduled ring
    private fun next() {
        val d = F.base()
        val mon5 = at(2026, 11, 9, 5, 0); val mon6 = at(2026, 11, 9, 6, 0); val mon7 = at(2026, 11, 9, 7, 0); val mon830 = at(2026, 11, 9, 8, 30)
        val tue7 = at(2026, 11, 10, 7, 0)
        val m = LinkNext.map(d, F.NOW, F.ZONE)
        T.eq("v13.next.map-exact", m.toSortedMap(), sortedMapOf(F.U1 to mon7, F.U2 to mon830, F.U3 to mon6, F.U5 to mon5))
        val u2 = d.alarm(2)!!
        val g2 = d.groupOf(u2)
        // a pending snooze (5 min from now) is what the scheduler arms, not what the alarm is set to
        val snoozed = AlarmState(alarmId = 2, watermark = F.NOW - 60_000, snoozeUntil = F.NOW + 5 * 60_000, snoozeCount = 1, snoozeOccurrence = at(2026, 11, 8, 8, 30))
        val pend = Engine.pendingRing(u2, g2, snoozed, F.ZONE, d.daysOff)
        T.eq("v13.next.snooze-not-reported", LinkNext.scheduled(u2, g2, F.NOW, F.ZONE, d.daysOff), mon830)
        T.check("v13.next.snooze-differs-from-pending", pend != null && pend.at != mon830) { "$pend" }
        val woke = AlarmState(alarmId = 2, watermark = F.NOW - 60_000, wakePromptAt = F.NOW + 60_000, wakeRingAt = F.NOW + 120_000, wakeOccurrence = at(2026, 11, 8, 8, 30))
        T.check("v13.next.wake-check-not-reported", LinkNext.scheduled(u2, g2, F.NOW, F.ZONE, d.daysOff) == mon830 &&
            Engine.pendingRing(u2, g2, woke, F.ZONE, d.daysOff)?.at != mon830) { "${Engine.pendingRing(u2, g2, woke, F.ZONE, d.daysOff)}" }
        // skip next / pause / days off are honoured
        val u1 = d.alarm(1)!!
        val skipped = Engine.skipNextWithState(u1, d.groupOf(u1), AlarmState(alarmId = 1, watermark = F.NOW - 60_000), F.NOW, F.ZONE)?.first
        T.eq("v13.next.skip", skipped?.let { LinkNext.scheduled(it, d.groupOf(it), F.NOW, F.ZONE, d.daysOff) }, tue7)
        val paused = u1.copy(pausedUntil = LocalDate.of(2026, 11, 11))
        val pr = LinkNext.scheduled(paused, null, F.NOW, F.ZONE, d.daysOff)
        T.check("v13.next.pause", pr != null && pr >= at(2026, 11, 11, 0, 0) && pr <= at(2026, 11, 12, 7, 0)) { "$pr" }
        val off = d.daysOff.copy(ranges = listOf(DayRange(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 9))))
        T.eq("v13.next.days-off", LinkNext.scheduled(u1, null, F.NOW, F.ZONE, off), tue7)
        T.eq("v13.next.days-off-not-skipping", LinkNext.scheduled(u2, g2, F.NOW, F.ZONE, off), mon830)
        T.eq("v13.next.disabled", LinkNext.scheduled(d.alarm(4)!!, null, F.NOW, F.ZONE, d.daysOff), null)
        T.eq("v13.next.group-off", LinkNext.scheduled(u1.copy(groupId = 102), d.group(102), F.NOW, F.ZONE, d.daysOff), null)
        T.eq("v13.next.test-alarm", LinkNext.scheduled(d.alarm(6)!!, null, F.NOW, F.ZONE, d.daysOff), null)
    }

    // ------------------------------------------------------------------------------------- P10 upload tidy
    private fun upload() {
        val d = F.base()
        fun c(by: String, rid: String = "") = Change(seq = 0, at = F.NOW, by = by, action = ChangeAction.EDIT, alarmUuid = F.U2, before = d.alarm(2),
            after = d.alarm(2), requestId = rid, status = ApplyStatus.APPLIED, note = "")
        var log = ChangeLog()
        for (x in listOf(c("agent:aide", "aide:r1"), c("user"), c("user", "undo:1"), c("user", "undo:2"), c("app:com.example.other"), c("restore"), c("user", "undo:x")))
            log = Changes.append(log, x)
        T.eq("v13.upload.uploadable", LinkWire.uploadable(log.entries).map { it.seq }, listOf(log.entries[0].seq, log.entries[2].seq))
        val agentA = d.alarm(2)!!; val userA = d.alarm(1)!!
        T.eq("v13.upload.alarmjson-agent", LinkWire.alarmJson(agentA, "")?.keys, LinkWire.ALARM_KEYS)
        T.eq("v13.upload.alarmjson-user", LinkWire.alarmJson(userA, "")?.keys, LinkWire.ALARM_KEYS - "updatedAt")
        T.check("v13.upload.alarm-keys-exact", LinkWire.ALARM_KEYS.size == 25 && "createdAt" !in LinkWire.ALARM_KEYS && "order" !in LinkWire.ALARM_KEYS && "group" !in LinkWire.ALARM_KEYS)
        T.eq("v13.upload.group-keys", LinkWire.GROUP_KEYS, setOf("uuid", "enabled"))
        T.check("v13.upload.sendsUpdatedAt", LinkWire.sendsUpdatedAt("agent:aide") && !LinkWire.sendsUpdatedAt("user") && !LinkWire.sendsUpdatedAt("app:x") && !LinkWire.sendsUpdatedAt(null))
        val body = LinkWire.encodeUpload("{\"format\":\"wakelu.backup\",\"version\":1,\"alarms\":[]}", 1, "UTC", emptyMap(), log.entries, emptyList()) { "" }
        T.check("v13.upload.undo-included", body.body != null && body.changesSent == 2) { "${body.changesSent} ${body.error}" }
    }

    // ------------------------------------------------------------------------------------- N10 ids, N6 capped reads
    private fun ids() {
        T.eq("v13.ids.small", listOf(0L, 1L, 5L, 999_999L).map { LinkIds.code(it) }, listOf(0, 1, 5, 999_999))
        T.check("v13.ids.no-mod-alias", (1L..2000L).all { LinkIds.code(it) != LinkIds.code(it + 1_000_000L) })
        T.check("v13.ids.distinct-100k", (0L until 100_000L).map { LinkIds.code(it) }.toSet().size == 100_000)
        T.check("v13.ids.deterministic", LinkIds.code(Long.MAX_VALUE) == LinkIds.code(Long.MAX_VALUE) && LinkIds.code(4_294_967_297L) == LinkIds.code(4_294_967_297L))
        T.check("v13.ids.above-int", LinkIds.code(Int.MAX_VALUE.toLong() + 1) != LinkIds.code(Int.MAX_VALUE.toLong()))
        val cap = LinkIo.FIS_RESPONSE_MAX
        T.eq("v13.io.fis-cap", cap, 65_536)
        T.eq("v13.io.at-cap", LinkIo.readCapped(ByteArrayInputStream(ByteArray(cap) { 'a'.code.toByte() }), cap)?.length, cap)
        T.eq("v13.io.over-cap", LinkIo.readCapped(ByteArrayInputStream(ByteArray(cap + 1) { 'a'.code.toByte() }), cap), null)
        T.eq("v13.io.utf8", LinkIo.readCapped(ByteArrayInputStream("上午 6:30 é".toByteArray(Charsets.UTF_8)), cap), "上午 6:30 é")
        T.eq("v13.io.empty", LinkIo.readCapped(ByteArrayInputStream(ByteArray(0)), cap), "")
    }
}
