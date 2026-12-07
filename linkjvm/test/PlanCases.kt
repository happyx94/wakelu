package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentPolicy
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.SyncPlan
import java.time.Instant
import java.time.ZonedDateTime

/* SyncPlan (PROTOCOL v1.2 §4/§5) over the REAL 0.2 External + the frozen engine (FakeEnv): levels first, then
 * External.apply decides; Allow = External.approve(asked.seq) (the stored request re-runs; FakeEnv goes through phase B's
 * LinkHostCore, as on the phone); Deny = External.deny(asked.seq). Fixture F.base(): U1 the user's weekday 7:00 (skips days off) · U2 aide's daily 8:30 ·
 * U3 claude-code's one-off tomorrow 6:00 · U4 the user's weekend 9:00 (off) · U5 another app's daily 5:00 · U6 Test alarm. */
object PlanCases {
    private fun today(env: FakeEnv) = Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()

    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, today(env)).items, st, env)

    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)

    private fun alarm(env: FakeEnv, uuid: String) = env.d.alarmByUuid(uuid)

    /** v1.3 (S1/S2): commands run at min(server level, the phone's own level); the test agents sending "full" here are
     *  confirmed at full on this phone (copied their setup key), so v1.2 behaviour is what these cases see. SecurityCases
     *  covers unconfirmed / removed agents. */
    val CONFIRMED = listOf(LocalAgent("aide", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY), LocalAgent("qa", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY))
    private val ON = LinkState(enabled = true, agents = CONFIRMED)

    fun run() {
        T.group = "plan"
        // ---------------------------------------------------------------- 1. never-guarded edit of the user's alarm: applied + Undo
        run {
            val env = FakeEnv(F.base())
            val c1 = F.cmd(F.cid(1), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Gym")))
            val o = feed(env, ON, c1)
            val ack = o.acks.single()
            T.eq("plan.label.ack", ack.status to ack.reason, Ack.APPLIED to "")
            T.eq("plan.label.ack-after", ack.after?.get("label") to ack.after?.get("uuid"), "Gym" to F.U1)
            T.eq("plan.label.store", alarm(env, F.U1)?.let { it.label to it.hour }, "Gym" to 7)
            // 0.2 sticky stamp (agent-ready.md §5, Check.restamp): an outside change to the user's alarm keeps updatedBy = "user";
            // who changed it lives in the change log (the "Changed by" line reads the log: LinkCopy.changedBy).
            T.eq("plan.label.updatedBy", alarm(env, F.U1)?.updatedBy, "user")
            T.eq("plan.label.changed-by-line", alarm(env, F.U1)?.let { LinkCopy.changedBy(env.log.entries, it)?.first }, "aide")
            T.eq("plan.label.createdBy-kept", alarm(env, F.U1)?.createdBy, "user")
            T.eq("plan.label.not-pre-approved", env.approvedFlags, listOf(false))
            val logged = env.log.entries.last()
            T.check("plan.label.logged", logged.status == ApplyStatus.APPLIED && logged.by == "agent:aide" && logged.requestId == "aide:r-${F.cid(1)}")
            T.check("plan.label.no-guard-note", !logged.note.contains("guard:"))
            val n = o.notices.single() as Notice.Applied
            T.check("plan.label.notice", n.change.seq == logged.seq && n.agent == "aide")
            T.check("plan.label.upload", o.upload)
            T.eq("plan.label.ledger", o.state.ledger.single().status, Ack.APPLIED)
            // 1.0 FXC (QR2 NIT-R1): a label-only edit now says the NEW label (fxc_done_label "…renamed the %2$s alarm to “%3$s”");
            // until 1.0 this pinned link_done_edit_plain, which named the alarm by its old label only
            T.eq("plan.label.copy", LinkCopy.done(n.change).let { it.key to it.extra }, LinkCopy.DONE_LABEL to LinkCopy.Extra.Label("Gym"))
            // re-delivery: same id, then the same requestId under a new id -> same answer, nothing re-applied
            val calls = env.applyCalls; val logSize = env.log.entries.size
            val o2 = feed(env, o.state, c1)
            T.check("plan.redeliver.same-id", o2.acks.single().status == Ack.APPLIED && env.applyCalls == calls && env.log.entries.size == logSize)
            val o3 = feed(env, o2.state, c1 + ("id" to F.cid(2)))
            T.check("plan.redeliver.same-rid", o3.acks.single().let { it.status == Ack.APPLIED && it.commandId == F.cid(2) } && env.applyCalls == calls)
            // the phone lost its ledger (data restore): the change log still answers, External is not asked again
            val o3b = feed(env, ON, c1 + ("id" to F.cid(3)))
            T.check("plan.redeliver.ledger-lost", o3b.acks.single().status == Ack.APPLIED && env.applyCalls == calls)
            // Undo from the notification
            val (st4, r4) = SyncPlan.undo(n.change.seq, o3.state, env)
            T.check("plan.undo.done", r4 is SyncPlan.UndoResult.Done)
            T.eq("plan.undo.restored", alarm(env, F.U1)?.label, "")
            T.eq("plan.undo.by-user", env.log.entries.last().let { it.by to it.action }, "user" to ChangeAction.UNDO)
            val (_, r5) = SyncPlan.undo(n.change.seq, st4, env)
            T.eq("plan.undo.twice", r5, SyncPlan.UndoResult.NotPossible("already-undone"))
            val userSeq = env.record(Change(seq = 0, at = env.now, by = "user", action = ChangeAction.EDIT, alarmUuid = F.U1,
                before = null, after = null, requestId = "", status = ApplyStatus.APPLIED, note = "")).seq
            T.eq("plan.undo.not-agent", SyncPlan.undo(userSeq, st4, env).second, SyncPlan.UndoResult.NotPossible("not-agent-change"))
            T.eq("plan.undo.gone", SyncPlan.undo(99_999, st4, env).second, SyncPlan.UndoResult.NotPossible("gone"))
        }
        // ---------------------------------------------------------------- 2. re-timing the user's alarm needs a tap -> Allow
        run {
            val env = FakeEnv(F.base())
            val c = F.cmd(F.cid(4), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 7L, "minute" to 15L)))
            val o = feed(env, ON, c)
            T.eq("plan.retime.ack", o.acks.single().let { it.status to it.reason }, Ack.NEEDS_APPROVAL to "guard:user-alarm")
            T.eq("plan.retime.not-applied", alarm(env, F.U1)?.let { it.hour to it.minute }, 7 to 0)
            T.eq("plan.retime.asked-once", env.approvedFlags, listOf(false))
            val p = o.state.pending.single()
            T.eq("plan.retime.pending", Triple(p.commandId, p.action, p.toHour to p.toMinute), Triple(F.cid(4), ChangeAction.EDIT, 7 to 15))
            T.eq("plan.retime.pending-reason", p.reason, "guard:user-alarm")
            T.check("plan.retime.logged", env.log.entries.last().let { it.status == ApplyStatus.NEEDS_APPROVAL && it.requestId == "aide:r-${F.cid(4)}" && it.by == "agent:aide" })
            T.check("plan.retime.notice", (o.notices.single() as Notice.Approval).alarm?.uuid == F.U1)
            val want = LinkCopy.want(p, alarm(env, F.U1))
            T.eq("plan.retime.copy", want.key to want.extra, "link_want_edit" to LinkCopy.Extra.Time(7, 15))
            T.eq("plan.retime.activity-waiting", LinkCopy.activity(env.log.entries, o.state.pending).first().statusKey, "link_st_waiting")
            val calls = env.applyCalls
            val o2 = feed(env, o.state, c)
            T.check("plan.retime.redeliver", o2.acks.single().status == Ack.NEEDS_APPROVAL && o2.state.pending.size == 1 && env.applyCalls == calls)
            val o3 = SyncPlan.decide(F.cid(4), true, o2.state, env)
            T.eq("plan.allow.ack", o3.acks.single().status, Ack.APPLIED)
            T.eq("plan.allow.applied", alarm(env, F.U1)?.let { it.hour to it.minute }, 7 to 15)
            T.eq("plan.allow.approved-flags", env.approvedFlags, listOf(false, true))
            T.check("plan.allow.guard-approved-note", env.log.entries.last().let { it.status == ApplyStatus.APPLIED && it.note.contains("guard:approved") && it.requestId == "aide:r-${F.cid(4)}" })
            T.check("plan.allow.pending-cleared", o3.state.pending.isEmpty())
            T.check("plan.allow.notices", o3.notices.first() == Notice.ApprovalGone(F.cid(4)) && o3.notices.any { it is Notice.Applied })
            T.eq("plan.allow.redeliver", feed(env, o3.state, c).acks.single().status, Ack.APPLIED)
            T.eq("plan.allow.twice", SyncPlan.decide(F.cid(4), true, o3.state, env).acks, emptyList<Ack>())
            // L6 (UX U1-20): the change that ran after the user's Allow says "You allowed it" (was "Done")
            T.eq("plan.allow.activity", LinkCopy.activity(env.log.entries, o3.state.pending).first().statusKey, "link_st_allowed")
            // the Undo of an approved change puts the user's time back
            val applied = (o3.notices.last() as Notice.Applied).change
            SyncPlan.undo(applied.seq, o3.state, env)
            T.eq("plan.allow.undo", alarm(env, F.U1)?.let { it.hour to it.minute }, 7 to 0)
        }
        // ---------------------------------------------------------------- 3. delete the user's alarm -> Allow -> Undo keeps owner
        run {
            val env = FakeEnv(F.base())
            val c = F.cmd(F.cid(5), "aide", "full", ch("type" to "delete", "uuid" to F.U1))
            val o = feed(env, ON, c)
            T.eq("plan.delete.ack", o.acks.single().let { it.status to it.reason }, Ack.NEEDS_APPROVAL to "guard:user-alarm")
            T.eq("plan.delete.copy", LinkCopy.want(o.state.pending.single(), alarm(env, F.U1)).key, "link_want_delete")
            val o2 = SyncPlan.decide(F.cid(5), true, o.state, env)
            T.check("plan.delete.allowed", o2.acks.single().status == Ack.APPLIED && alarm(env, F.U1) == null)
            val del = (o2.notices.last() as Notice.Applied).change
            SyncPlan.undo(del.seq, o2.state, env)
            T.eq("plan.delete.undo-restores-owner", alarm(env, F.U1)?.createdBy, "user")
        }
        // ---------------------------------------------------------------- 4. Deny
        run {
            val env = FakeEnv(F.base())
            val c = F.cmd(F.cid(6), "aide", "full", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false))
            val o = feed(env, ON, c)
            T.eq("plan.deny.copy", LinkCopy.want(o.state.pending.single(), alarm(env, F.U1)).key, "link_want_off")
            val o2 = SyncPlan.decide(F.cid(6), false, o.state, env)
            T.eq("plan.deny.ack", o2.acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_DENIED)
            T.check("plan.deny.still-on", alarm(env, F.U1)?.enabled == true && env.approvedFlags == listOf(false))
            T.eq("plan.deny.logged", env.log.entries.last().let { Triple(it.status, it.note, it.requestId) }, Triple(ApplyStatus.REJECTED, SyncPlan.NOTE_DENIED, "aide:r-${F.cid(6)}"))
            T.check("plan.deny.notice-gone", o2.notices == listOf(Notice.ApprovalGone(F.cid(6))) && o2.state.pending.isEmpty())
            T.eq("plan.deny.redeliver", feed(env, o2.state, c).acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_DENIED)
            T.eq("plan.deny.retry-new-id", feed(env, o2.state, c + ("id" to F.cid(7))).acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_DENIED)
            // ledger lost: the change log's guard:denied entry still answers "denied", External not asked
            val calls = env.applyCalls
            T.eq("plan.deny.ledger-lost", feed(env, ON, c + ("id" to F.cid(8))).acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_DENIED)
            T.eq("plan.deny.ledger-lost-no-apply", env.applyCalls, calls)
            // and External itself agrees: the same requestId is a duplicate of a REJECTED request
            T.eq("plan.deny.external-dup", env.evaluate(com.lulabs.wakelu.backup.ExternalChange.SetEnabled(F.U1, false, "aide:r-${F.cid(6)}"), "agent:aide", false).reason, "dup:REJECTED")
            T.eq("plan.deny.activity", LinkCopy.activity(env.log.entries, o2.state.pending).first().let { it.statusKey to it.reasonKey }, "link_st_denied" to null)
        }
        // ---------------------------------------------------------------- 5. skip + pause copy; 24 h expiry
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON, F.cmd(F.cid(9), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1)),
                F.cmd(F.cid(10), "aide", "full", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2026-11-20")))
            T.eq("plan.skip.acks", o.acks.map { it.status to it.reason }, listOf(Ack.NEEDS_APPROVAL to "guard:user-alarm", Ack.NEEDS_APPROVAL to "guard:user-alarm"))
            T.eq("plan.skip.pending", o.state.pending.size, 2)
            val mon7 = ZonedDateTime.of(2026, 11, 9, 7, 0, 0, 0, F.ZONE).toInstant().toEpochMilli()
            val skip = o.state.pending[0]
            T.eq("plan.skip.ring-at", skip.ringAt, mon7)
            T.eq("plan.skip.copy", LinkCopy.want(skip, alarm(env, F.U1)).let { it.key to it.extra }, LinkCopy.WANT_SKIP_AT to LinkCopy.Extra.When(mon7))
            T.eq("plan.pause.copy", LinkCopy.want(o.state.pending[1], alarm(env, F.U1)).let { it.key to it.extra }, "link_want_pause" to LinkCopy.Extra.Date("2026-11-20"))
            T.check("plan.skip.not-applied", alarm(env, F.U1)?.let { it.skipOccurrence == 0L && it.skipRingAt == 0L && it.pausedUntil == null } == true)
            env.now = F.NOW + 25 * F.HOUR
            val late = SyncPlan.decide(F.cid(9), true, o.state, env)
            T.eq("plan.expire.allow-late", late.acks.single().reason, SyncPlan.R_APPROVAL_EXPIRED)
            T.check("plan.expire.allow-late-not-applied", env.approvedFlags.none { it } && alarm(env, F.U1)?.skipOccurrence == 0L)
            val e = SyncPlan.expire(late.state, env)
            T.eq("plan.expire.acks", e.acks.map { it.commandId to it.reason }, listOf(F.cid(10) to SyncPlan.R_APPROVAL_EXPIRED))
            T.check("plan.expire.cleared", e.state.pending.isEmpty() && e.notices == listOf(Notice.ApprovalGone(F.cid(10))))
            T.eq("plan.expire.activity", LinkCopy.activity(env.log.entries, e.state.pending).first().statusKey, "link_st_expired")
            T.eq("plan.expire.nothing", SyncPlan.expire(e.state, env).acks.size, 0)
        }
        // ---------------------------------------------------------------- 6. other agents' / apps' alarms are guarded too
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON,
                F.cmd(F.cid(11), "aide", "full", ch("type" to "delete", "uuid" to F.U3)),            // claude-code's
                F.cmd(F.cid(12), "aide", "full", ch("type" to "delete", "uuid" to F.U5)),            // another app's
                F.cmd(F.cid(13), "qa", "full", ch("type" to "set_enabled", "uuid" to F.U2, "enabled" to false)), // aide's
                F.cmd(F.cid(14), "aide", "full", ch("type" to "delete", "uuid" to F.U2)),            // its own
                F.cmd(F.cid(15), "claude-code", "edit_own", ch("type" to "skip_next", "uuid" to F.U3)), // its own
                F.cmd(F.cid(16), "aide", "full", ch("type" to "edit", "uuid" to F.U3, "patch" to ch("label" to "Flight"))), // never guarded
                F.cmd(F.cid(17), "aide", "full", ch("type" to "edit", "uuid" to F.U5, "patch" to ch("volume" to 10L))))  // quieter
            T.eq("plan.others.acks", o.acks.map { it.status to it.reason }, listOf(
                Ack.NEEDS_APPROVAL to "guard:not-own", Ack.NEEDS_APPROVAL to "guard:not-own", Ack.NEEDS_APPROVAL to "guard:not-own",
                Ack.APPLIED to "", Ack.APPLIED to "", Ack.APPLIED to "", Ack.NEEDS_APPROVAL to "guard:not-own"))
            T.check("plan.others.kept", alarm(env, F.U3) != null && alarm(env, F.U5)?.volume == 70 && alarm(env, F.U2) == null)
            T.eq("plan.others.pending", o.state.pending.map { it.commandId }, listOf(F.cid(11), F.cid(12), F.cid(13), F.cid(17)))
            T.eq("plan.others.label-applied", alarm(env, F.U3)?.label, "Flight")
        }
        // ---------------------------------------------------------------- 7. levels + decode refusals are logged + acked
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON,
                F.cmd(F.cid(20), "claude-code", "edit_own", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "x"))),
                F.cmd(F.cid(21), "aide", "view", ch("type" to "edit", "uuid" to F.U2, "patch" to ch("label" to "x"))),
                F.cmd(F.cid(22), "aide", "admin", ch("type" to "delete", "uuid" to F.U2)),
                F.cmd("nope", "aide", "full", ch("type" to "delete", "uuid" to F.U2)),
                F.cmd(F.cid(23), "aide", "full", ch("type" to "delete", "uuid" to F.U2), createdAt = F.NOW - 20 * F.HOUR),
                F.cmd(F.cid(24), "aide", "full", ch("type" to "delete", "uuid" to F.MISSING)),
                F.cmd(F.cid(25), "aide", "full", ch("type" to "skip_next", "uuid" to F.U6)),
                F.cmd(F.cid(26), "opencode", "edit_own", ch("type" to "delete", "uuid" to F.MISSING)),
                F.cmd(F.cid(27), "opencode", "edit_own", ch("type" to "days_off_remove", "from" to "2026-12-01", "to" to "2026-12-02")))
            T.eq("plan.refuse.acks", o.acks.map { it.commandId to it.reason }, listOf(F.cid(20) to AgentPolicy.R_LEVEL, F.cid(21) to AgentPolicy.R_LEVEL,
                F.cid(22) to "bad:level", F.cid(23) to "expired", F.cid(24) to AgentPolicy.R_UNKNOWN, F.cid(25) to AgentPolicy.R_UNKNOWN,
                F.cid(26) to AgentPolicy.R_UNKNOWN, F.cid(27) to AgentPolicy.R_LEVEL))
            T.check("plan.refuse.all-rejected", o.acks.all { it.status == Ack.REJECTED })
            T.eq("plan.refuse.dropped", o.dropped, 1)
            T.eq("plan.refuse.external-only-for-level-ok", env.applyCalls, 3)
            T.check("plan.refuse.nothing-changed", env.d.alarms == F.base().alarms && env.d.daysOff == F.base().daysOff)
            T.eq("plan.refuse.logged", env.log.entries.map { it.by to LinkCopy.reasonToken(it.note) }, listOf("agent:claude-code" to AgentPolicy.R_LEVEL,
                "agent:aide" to AgentPolicy.R_LEVEL, "agent:aide" to "bad:level", "agent:aide" to "expired", "agent:aide" to AgentPolicy.R_UNKNOWN,
                "agent:aide" to AgentPolicy.R_UNKNOWN, "agent:opencode" to AgentPolicy.R_UNKNOWN, "agent:opencode" to AgentPolicy.R_LEVEL))
            T.check("plan.refuse.logged-rejected", env.log.entries.all { it.status == ApplyStatus.REJECTED })
            val act = LinkCopy.activity(env.log.entries, emptyList())
            T.eq("plan.refuse.activity", act.map { it.reasonKey }, listOf("link_why_level", "link_why_unknown", "link_why_unknown", "link_why_unknown",
                "link_why_late", "link_why_bad", "link_why_level", "link_why_level"))
            T.check("plan.refuse.activity-ask", act.all { it.statusKey == "link_st_refused" && it.msg.key.startsWith("link_ask_") })
            T.check("plan.refuse.ack-reasons-server-safe", o.acks.all { Regex("[A-Za-z0-9._:\\- ]{0,80}").matches(it.reason) })
        }
        // ---------------------------------------------------------------- 8. edit_own: add + its own alarms
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON, F.cmd(F.cid(30), "claude-code", "edit_own", ch("type" to "add", "hour" to 5L, "minute" to 15L, "label" to "Flight")))
            val ack = o.acks.single()
            T.check("plan.own.add", ack.status == Ack.APPLIED && LinkWire.isUuid(ack.alarmUuid) && ack.after?.get("createdBy") == "agent:claude-code")
            val nu = ack.alarmUuid
            T.eq("plan.own.add-store", alarm(env, nu)?.label, "Flight")
            val o2 = feed(env, o.state,
                F.cmd(F.cid(31), "claude-code", "edit_own", ch("type" to "edit", "uuid" to nu, "patch" to ch("minute" to 20L))),
                F.cmd(F.cid(32), "opencode", "edit_own", ch("type" to "delete", "uuid" to nu)),
                F.cmd(F.cid(33), "claude-code", "edit_own", ch("type" to "set_enabled", "uuid" to nu, "enabled" to false)))
            T.eq("plan.own.acks", o2.acks.map { it.status to it.reason }, listOf(Ack.APPLIED to "", Ack.REJECTED to AgentPolicy.R_LEVEL, Ack.APPLIED to ""))
            T.check("plan.own.state", alarm(env, nu)?.let { it.minute == 20 && !it.enabled } == true)
            // v1.2: a full agent deleting ANOTHER agent's alarm needs the user's tap too
            val o3 = feed(env, o2.state, F.cmd(F.cid(34), "aide", "full", ch("type" to "delete", "uuid" to nu)))
            T.check("plan.own.full-asks-for-other-agents-alarm", o3.acks.single().let { it.status == Ack.NEEDS_APPROVAL && it.reason == "guard:not-own" } && alarm(env, nu) != null)
        }
        // ---------------------------------------------------------------- 9. days off
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON, F.cmd(F.cid(40), "aide", "full", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27")))
            T.eq("plan.daysoff.ack", o.acks.single().let { it.status to it.reason }, Ack.NEEDS_APPROVAL to AgentPolicy.R_DAYS_OFF)
            T.check("plan.daysoff.not-yet", env.d.daysOff.ranges.isEmpty())
            val p = o.state.pending.single()
            T.eq("plan.daysoff.silences", p.silences, 1)
            val w = LinkCopy.want(p, null)
            T.eq("plan.daysoff.copy", Triple(w.key, w.extra, w.count), Triple("link_want_daysoff_add", LinkCopy.Extra.Range("2026-11-26", "2026-11-27"), 1))
            T.eq("plan.daysoff.silences-key", LinkCopy.silencesKey(w.count), "link_silences_one")
            T.eq("plan.daysoff.activity-range", LinkCopy.activity(env.log.entries, o.state.pending).first().msg.extra, LinkCopy.Extra.Range("2026-11-26", "2026-11-27"))
            val o2 = SyncPlan.decide(F.cid(40), true, o.state, env)
            T.eq("plan.daysoff.allow", o2.acks.single().status, Ack.APPLIED)
            T.check("plan.daysoff.stored", env.d.daysOff.ranges.any { it.start.toString() == "2026-11-26" && it.end.toString() == "2026-11-27" })
            T.eq("plan.daysoff.done-copy", LinkCopy.done((o2.notices.last() as Notice.Applied).change).let { it.key to it.extra },
                "link_done_daysoff_add" to LinkCopy.Extra.Range("2026-11-26", "2026-11-27"))
            val o3 = feed(env, o2.state, F.cmd(F.cid(41), "aide", "full", ch("type" to "days_off_remove", "from" to "2026-11-26", "to" to "2026-11-27")))
            T.check("plan.daysoff.remove-never-guarded", o3.acks.single().status == Ack.APPLIED && env.d.daysOff.ranges.isEmpty())
            // one day + two alarms silenced
            val two = F.store(F.alarm(1, 7, 0, days = Days.WEEKDAYS, skipDaysOff = true), F.alarm(7, 6, 30, days = Days.WEEKDAYS, skipDaysOff = true),
                F.alarm(8, 9, 0, days = Days.WEEKEND, skipDaysOff = true), F.alarm(9, 8, 0, days = Days.WEEKDAYS, skipDaysOff = true, enabled = false))
            val env2 = FakeEnv(two)
            val o4 = feed(env2, ON, F.cmd(F.cid(42), "aide", "full", ch("type" to "days_off_add", "from" to "2026-11-27", "to" to "2026-11-27")))
            val p4 = o4.state.pending.single()
            val w4 = LinkCopy.want(p4, null)
            T.eq("plan.daysoff.one-day", Triple(w4.key, w4.extra, w4.count), Triple(LinkCopy.WANT_ONE_DAY_OFF, LinkCopy.Extra.Range("2026-11-27", "2026-11-27"), 2))
            T.eq("plan.daysoff.silences-many", LinkCopy.silencesKey(w4.count), "link_silences_many")
            // nothing of the user's skips days off: 0.2 still asks for EVERY agent days-off add (ExternalDaysOff.kt:30, M5); Link
            // does not pre-judge it, and the ask names no silenced alarm (count 0 -> no suffix)
            val env3 = FakeEnv(F.base(u1SkipDaysOff = false))
            val o5 = feed(env3, ON, F.cmd(F.cid(43), "aide", "full", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27")))
            T.check("plan.daysoff.asks-when-nothing-silenced", o5.acks.single().let { it.status == Ack.NEEDS_APPROVAL && it.reason == "guard:days-off" } &&
                env3.d.daysOff.ranges.isEmpty()) { "${o5.acks} ${env3.d.daysOff.ranges}" }
            T.eq("plan.daysoff.nothing-silenced-no-suffix", o5.state.pending.singleOrNull()?.let { LinkCopy.silencesKey(LinkCopy.want(it, null).count) }, null)
            // edit_own may not touch days off at all
            val o6 = feed(env3, o5.state, F.cmd(F.cid(44), "claude-code", "edit_own", ch("type" to "days_off_add", "from" to "2026-12-01", "to" to "2026-12-01")))
            T.eq("plan.daysoff.edit-own", o6.acks.single().reason, AgentPolicy.R_LEVEL)
        }
        // ---------------------------------------------------------------- 10. Allow after the world changed
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON, F.cmd(F.cid(50), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
            env.d = env.d.withoutAlarms(listOf(1L))      // the user deleted it themselves meanwhile
            T.eq("plan.allow.gone", SyncPlan.decide(F.cid(50), true, o.state, env).acks.single().reason, AgentPolicy.R_UNKNOWN)
            val env2 = FakeEnv(F.base())
            val o2 = feed(env2, ON, F.cmd(F.cid(51), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
            val lowered = o2.state.copy(pending = o2.state.pending.map { it.copy(level = AgentLevel.VIEW) })
            T.eq("plan.allow.level-dropped", SyncPlan.decide(F.cid(51), true, lowered, env2).acks.single().reason, AgentPolicy.R_LEVEL)
            T.check("plan.allow.level-dropped-kept", alarm(env2, F.U1) != null && env2.approvedFlags == listOf(false))
            // the phone lost its approvals list but the log still says NEEDS_APPROVAL: asked again, never applied
            val env3 = FakeEnv(F.base())
            val c = F.cmd(F.cid(52), "aide", "full", ch("type" to "delete", "uuid" to F.U1))
            feed(env3, ON, c)
            val again = feed(env3, ON, c)
            T.check("plan.reask.after-state-loss", again.acks.single().status == Ack.NEEDS_APPROVAL && again.state.pending.size == 1 &&
                env3.approvedFlags == listOf(false) && alarm(env3, F.U1) != null)
        }
        // ---------------------------------------------------------------- 11. Link off; approvals cap; External asks anyway
        run {
            val env = FakeEnv(F.base())
            val o = feed(env, ON, F.cmd(F.cid(60), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
            val off = SyncPlan.dropAllPending(o.state, env)
            T.check("plan.off.cleared", off.state.pending.isEmpty() && off.notices == listOf(Notice.ApprovalGone(F.cid(60))))
            T.eq("plan.off.logged", env.log.entries.last().note, SyncPlan.R_LINK_OFF)
            T.eq("plan.off.activity", LinkCopy.activity(env.log.entries, emptyList()).first().reasonKey, "link_why_link_off")

            val env2 = FakeEnv(F.base())
            var st = ON
            for (i in 1..LinkState.PENDING_MAX) st = feed(env2, st, F.cmd(F.cid(100 + i), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1))).state
            T.eq("plan.cap.filled", st.pending.size, LinkState.PENDING_MAX)
            T.eq("plan.cap.is-10", LinkState.PENDING_MAX, 10)   // FX2 (M1): admission 50 -> 10 (the load limit stays 50)
            val over = feed(env2, st, F.cmd(F.cid(999), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1)))
            T.eq("plan.cap.busy", over.acks.single().let { it.status to it.reason }, Ack.REJECTED to SyncPlan.R_BUSY)
            T.eq("plan.cap.busy-logged", env2.log.entries.last().let { it.status to LinkCopy.reasonToken(it.note) }, ApplyStatus.REJECTED to SyncPlan.R_BUSY)

            val stub = object : FakeEnv(F.base()) {
                override fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult {
                    applyCalls++; approvedFlags += approved
                    return ApplyResult(ApplyStatus.NEEDS_APPROVAL, "guard:user-alarm", LinkWire.uuidOf(change))
                }
            }
            val o4 = feed(stub, ON, F.cmd(F.cid(61), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 5L))))
            T.check("plan.external-asks.request", o4.acks.single().status == Ack.NEEDS_APPROVAL && o4.state.pending.size == 1)
            val o5 = SyncPlan.decide(F.cid(61), true, o4.state, stub)
            T.eq("plan.external-asks.allow-still-asks", o5.acks.single().reason, SyncPlan.R_GUARD_EXTERNAL)
            // v1.3 (M3): with no NEEDS_APPROVAL entry in the log the host's approve is never even called
            T.check("plan.external-asks.never-applied", stub.d.alarmByUuid(F.U1)?.hour == 7 && stub.approvedFlags == listOf(false)) { "${stub.approvedFlags}" }

            // Allow / Deny go through env.approve / env.deny with External's NEEDS_APPROVAL entry (Phase B's seam for
            // 0.2 lane D2's External.approve(seq) / deny(seq))
            val seen = object : FakeEnv(F.base()) {
                val approveAsked = ArrayList<Long>(); val denyAsked = ArrayList<Long>()
                override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult { approveAsked += asked.seq; return super.approve(change, by, asked) }
                override fun deny(denied: Change, asked: Change): Change { denyAsked += asked.seq; return super.deny(denied, asked) }
            }
            val s1 = feed(seen, ON, F.cmd(F.cid(62), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 6L))))
            val askedSeq = seen.log.entries.last { it.status == ApplyStatus.NEEDS_APPROVAL && it.requestId == "aide:r-${F.cid(62)}" }.seq
            val s2 = feed(seen, s1.state, F.cmd(F.cid(63), "aide", "full", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false)))
            val askedSeq2 = seen.log.entries.last { it.status == ApplyStatus.NEEDS_APPROVAL && it.requestId == "aide:r-${F.cid(63)}" }.seq
            val s3 = SyncPlan.decide(F.cid(62), true, s2.state, seen)
            T.eq("plan.approve.seam-seq", seen.approveAsked, listOf(askedSeq))
            T.eq("plan.approve.seam-applied", s3.acks.single().status to (seen.d.alarmByUuid(F.U1)?.hour), Ack.APPLIED to 6)
            val s4 = SyncPlan.decide(F.cid(63), false, s3.state, seen)
            T.eq("plan.deny.seam-seq", seen.denyAsked, listOf(askedSeq2))
            T.check("plan.deny.seam-logged", s4.acks.single().reason == SyncPlan.R_DENIED && seen.log.entries.last().let { it.note.contains("guard:denied") && it.requestId == "aide:r-${F.cid(63)}" } && seen.d.alarmByUuid(F.U1)?.enabled == true)

            // a data layer that answers Allow with the dedupe of its own NEEDS_APPROVAL entry (D2's External.apply ignores
            // `approved`) fails closed and visibly: refused guard:external, nothing applied, approval gone
            val dupStub = object : FakeEnv(F.base()) {
                override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult =
                    ApplyResult(ApplyStatus.DUPLICATE, "dup:NEEDS_APPROVAL", LinkWire.uuidOf(change))
            }
            val d1 = feed(dupStub, ON, F.cmd(F.cid(64), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
            val d2 = SyncPlan.decide(F.cid(64), true, d1.state, dupStub)
            T.check("plan.approve.dup-needs-approval-fails-closed", d2.acks.single().let { it.status == Ack.REJECTED && it.reason == SyncPlan.R_GUARD_EXTERNAL } &&
                d2.state.pending.isEmpty() && dupStub.d.alarmByUuid(F.U1) != null && d2.notices.contains(Notice.ApprovalGone(F.cid(64)))) { "${d2.acks}" }
        }
        // ---------------------------------------------------------------- 12. property: no Allow tap -> nothing silenced
        fuzz(400)
    }

    var fuzzBatches = 0
    var fuzzCommands = 0

    /** Random batches of commands from every agent/level/type against the base store, with NO owner taps. For every
     *  alarm whose creator sent nothing in the batch (always: the user's U1/U4 and the other app's U5) nothing may make it ring
     *  less: not deleted, not switched off, not re-timed, not skipped or paused, not quieter, no vibration lost, not
     *  moved into the off group; no day off may be added while U1 skips days off; one ack per command. */
    private fun fuzz(n: Int) {
        val rnd = java.util.Random(20261108)
        val agents = listOf("aide" to "full", "main-server" to "edit_own", "claude-code" to "edit_own", "opencode" to "edit_own", "qa" to "full", "aide" to "view")
        val uuids = listOf(F.U1, F.U2, F.U3, F.U4, F.U5, F.U6, F.MISSING, F.U1.uppercase())
        var bad = 0
        var firstBad = ""
        for (b in 0 until n) {
            val env = FakeEnv(F.base())
            val before = env.d
            val cmds = ArrayList<Map<String, Any?>>()
            val senders = HashSet<String>()
            repeat(1 + rnd.nextInt(12)) { k ->
                val (ag, lvl) = agents[rnd.nextInt(agents.size)]
                val u = uuids[rnd.nextInt(uuids.size)]
                val change: Map<String, Any?> = when (rnd.nextInt(14)) {
                    0 -> ch("type" to "add", "hour" to rnd.nextInt(24).toLong(), "minute" to rnd.nextInt(60).toLong())
                    1 -> ch("type" to "edit", "uuid" to u, "patch" to ch("hour" to rnd.nextInt(24).toLong()))
                    2 -> ch("type" to "edit", "uuid" to u, "patch" to ch("volume" to rnd.nextInt(101).toLong()))
                    3 -> ch("type" to "edit", "uuid" to u, "patch" to ch("groupUuid" to if (rnd.nextBoolean()) F.G2 else F.G1))
                    4 -> ch("type" to "set_enabled", "uuid" to u, "enabled" to rnd.nextBoolean())
                    5 -> ch("type" to "skip_next", "uuid" to u)
                    6 -> ch("type" to "cancel_skip", "uuid" to u)
                    7 -> ch("type" to "pause_until", "uuid" to u, "until" to if (rnd.nextBoolean()) null else "2026-11-2${rnd.nextInt(10)}")
                    8 -> ch("type" to "delete", "uuid" to u)
                    9 -> ch("type" to "days_off_add", "from" to "2026-12-0${1 + rnd.nextInt(5)}", "to" to "2026-12-09")
                    10 -> ch("type" to "days_off_remove", "from" to "2026-12-01", "to" to "2026-12-09")
                    11 -> ch("type" to "edit", "uuid" to u, "patch" to ch("vibrate" to rnd.nextBoolean(), "label" to "L$k"))
                    12 -> ch("type" to "edit", "uuid" to u, "patch" to ch("days" to listOf("sat"), "skipDaysOff" to rnd.nextBoolean()))
                    else -> ch("type" to "edit", "uuid" to u, "patch" to ch("gradualSec" to (rnd.nextInt(5) * 30).toLong(), "sunriseMin" to 10L))
                }
                if (lvl != "view") senders += "agent:$ag"
                cmds += F.cmd(F.cid(b * 100 + k), ag, lvl, change, rid = "$ag:f$b-${rnd.nextInt(4)}")
            }
            val o = try { feed(env, ON, *cmds.toTypedArray()) } catch (t: Throwable) {
                bad++; if (firstBad.isEmpty()) firstBad = "batch $b threw $t"; continue
            }
            fuzzBatches++; fuzzCommands += cmds.size
            for (id in 1L..5L) {
                val a0 = before.alarm(id)!!
                if (a0.createdBy in senders) continue
                val a1 = env.d.alarm(id)
                val ok = a1 != null && (!a0.enabled || a1.enabled) && a1.hour == a0.hour && a1.minute == a0.minute && a1.days == a0.days &&
                    a1.date == a0.date && a1.skipOccurrence == a0.skipOccurrence && a1.skipRingAt == a0.skipRingAt && a1.pausedUntil == a0.pausedUntil &&
                    a1.volume >= a0.volume && (!a0.vibrate || a1.vibrate) && a1.gradualSec <= a0.gradualSec && a1.skipDaysOff == a0.skipDaysOff &&
                    (a1.groupId == a0.groupId || env.d.group(a1.groupId)?.enabled != false)
                if (!ok) { bad++; if (firstBad.isEmpty()) firstBad = "batch $b alarm $id: $a0 -> $a1 cmds=$cmds" }
            }
            if (env.d.daysOff.ranges.isNotEmpty()) { bad++; if (firstBad.isEmpty()) firstBad = "batch $b days off added: ${env.d.daysOff.ranges}" }
            if (o.acks.size != cmds.size || o.acks.map { it.commandId }.toSet().size != cmds.size) {
                bad++; if (firstBad.isEmpty()) firstBad = "batch $b acks ${o.acks.size} for ${cmds.size}"
            }
            if (env.approvedFlags.any { it }) { bad++; if (firstBad.isEmpty()) firstBad = "batch $b pre-approved apply" }
            val unsafe = o.acks.firstOrNull { !Regex("[A-Za-z0-9._:\\- ]{0,80}").matches(it.reason) }
            if (unsafe != null) { bad++; if (firstBad.isEmpty()) firstBad = "batch $b ack reason not server-safe: ${unsafe.reason}" }
        }
        T.check("plan.fuzz.guard-holds($n batches)", bad == 0) { firstBad }
    }

    @Suppress("unused") private fun unused(d: StoreData) = d
}
