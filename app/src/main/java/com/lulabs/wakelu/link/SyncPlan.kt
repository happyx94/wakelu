package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.External
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu Link 0.3 — what the phone does with the server's mailbox (PROTOCOL v1.2 §4/§5). PURE KOTLIN: every side
 * effect goes through [PlanEnv], so the whole state machine is JVM-tested over the REAL 0.2 External + a fake store.
 *
 * Per command, in this order:
 *   1. re-delivery: ledger (commandId / requestId), then an open approval, then the change log (requestId)
 *      -> ack the EARLIER answer, change nothing (a logged NEEDS_APPROVAL with no open approval — state lost — is
 *         asked again, never applied)
 *   2. decode refusal (bad:* / expired)                  -> log a refused entry, ack rejected
 *   3. the phone's agent table (v1.3 S1/S2, AgentTable): locally removed -> forbidden:revoked; else the command runs
 *      at the stricter of the server's and the phone's level (unconfirmed agents: at most edit_own), then
 *      AgentPolicy LEVEL + quota on the current store  -> forbidden:level / forbidden:quota: log refused, ack rejected
 *   4. env.apply(change, by = "agent:<name>", approved = false): the 0.2 data layer's External.apply decides — its
 *      guard rail is THE rule (this file never second-guesses or weakens it):
 *        APPLIED        -> Undo notification, ack applied (+ the alarm as it is now)
 *        NEEDS_APPROVAL -> (External logged it, with the requestId) open approval + Allow / Deny notification,
 *                          ack needs_approval with External's reason
 *        REJECTED       -> ack rejected with External's reason (External logged it)
 *   Allow tap -> re-check the agent table + level, then env.approve(same change, External's logged NEEDS_APPROVAL
 *               entry). No such entry in the log (seq unknown) -> rejected "guard:external" without asking the data
 *               layer (fail closed; security review M3). Phase B: LinkHost.approveExternal = 0.2 D2's
 *               External.approve(seq). Alarm gone meanwhile -> rejected unknown-alarm; the data layer still asking ->
 *               rejected "guard:external" (fail closed).
 *               Deny tap -> env.deny(External.denied(the NEEDS_APPROVAL entry)) ("guard:denied"; a retry with the same
 *               requestId is then DUPLICATE), ack rejected "denied"; no logged entry -> only Link's own record.  No answer in 24 h -> rejected
 *               "approval-expired".  Link switched off -> open approvals dropped ("link-off").
 *               The owner removes an agent on this phone -> its open approvals dropped ("forbidden:revoked").
 * Every answer goes into the ledger (newest 200) so a re-delivered command is acked exactly the same way.
 */
interface PlanEnv {
    val now: Long
    val zone: ZoneId
    fun store(): StoreData
    fun log(): ChangeLog
    /** PURE dry run of External.apply (no store write, no log). Not used by the plan itself; kept for the host's UI. */
    fun evaluate(change: ExternalChange, by: String, approved: Boolean): ApplyResult
    /** Atomic External.apply + execute the Op (APPLIED only) + append result.change to the log (every status that has
     *  one: APPLIED, NEEDS_APPROVAL, REJECTED). Returns the result with the change AS LOGGED (seq assigned), or the
     *  result unchanged when nothing was logged (DUPLICATE). */
    fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult
    /** Append a Link-made log entry (refusals before External, denials, expiries). Returns it as logged. */
    fun record(change: Change): Change
    /** External.undo of log entry [seq] by [by] (approved = true), executed + logged atomically like [apply]. */
    fun undo(seq: Long, by: String): ApplyResult
    /** The owner's Allow on External's logged NEEDS_APPROVAL entry [asked] (SyncPlan never calls this without one).
     *  No default (security review M3): LinkEnv routes it to LinkHost.approveExternal, which Phase B implements on the
     *  final 0.2 External.approve(seq = asked.seq). */
    fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult
    /** The owner's Deny of [asked]: log [denied] (External.denied(asked) + Link's note). No default (M3): LinkEnv routes
     *  it to LinkHost.denyExternal (Phase B: 0.2 External.deny(seq = asked.seq)). Without a logged entry SyncPlan only
     *  [record]s its own refusal. */
    fun deny(denied: Change, asked: Change): Change
}

sealed class Notice {
    /** An agent change was applied: notification with Undo (keyed by the logged change's seq). */
    data class Applied(val change: Change, val agent: String) : Notice()
    /** Ask the owner: Allow / Deny. [alarm] = the alarm it is about, as it is now (null for days off). */
    data class Approval(val pending: PendingApproval, val alarm: Alarm?) : Notice()
    /** The approval was answered or expired: cancel its notification. */
    data class ApprovalGone(val commandId: String) : Notice()
    /** An Undo was applied: cancel the change's notification. */
    data class Undone(val seq: Long) : Notice()
}

data class PlanOut(
    val state: LinkState,
    val acks: List<Ack> = emptyList(),
    val notices: List<Notice> = emptyList(),
    /** Something changed on the phone or in the approvals list: upload the state afterwards. */
    val upload: Boolean = false,
    /** Commands that could not be acked at all (bad id). */
    val dropped: Int = 0,
)

object SyncPlan {
    const val APPROVAL_TTL_MS = 24L * 60 * 60 * 1000

    /** Ack reason for the owner's Deny (PROTOCOL §4); the log entry's note is External.denied's "guard:denied". */
    const val R_DENIED = "denied"
    const val NOTE_DENIED = "guard:denied"
    const val R_APPROVAL_EXPIRED = "approval-expired"
    const val R_LINK_OFF = "link-off"
    const val R_BUSY = "busy:approvals"
    /** External asked for a tap although approved = true (must not happen): never applied. */
    const val R_GUARD_EXTERNAL = "guard:external"

    private fun today(env: PlanEnv): LocalDate = Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()

    private fun groupUuidOf(d: StoreData, a: Alarm?): String = a?.let { d.group(it.groupId)?.uuid } ?: ""

    private fun alarmAfter(env: PlanEnv, uuid: String): Map<String, Any?>? {
        if (uuid.isEmpty()) return null
        val d = env.store()
        val a = d.alarmByUuid(uuid) ?: return null
        return LinkWire.alarmJson(a, groupUuidOf(d, a))
    }

    private fun currentAlarm(env: PlanEnv, uuid: String): Alarm? = if (uuid.isEmpty()) null else env.store().alarmByUuid(uuid)

    private fun ledgerAdd(st: LinkState, e: LedgerEntry): LinkState {
        val l = st.ledger.filter { it.commandId != e.commandId } + e
        return st.copy(ledger = l.takeLast(LinkState.LEDGER_MAX))
    }

    /** "<reason>" + the days-off token when the request was about days off (so the activity line can name the dates). */
    private fun noteWith(reason: String, change: ExternalChange?): String = when (change) {
        is ExternalChange.DaysOffAdd -> reason + " " + Changes.daysOffNote("add", change.range)
        is ExternalChange.DaysOffRemove -> reason + " " + Changes.daysOffNote("remove", change.range)
        else -> reason
    }

    private fun refusal(env: PlanEnv, by: String, action: ChangeAction, uuid: String, rid: String, note: String): Change =
        env.record(Change(seq = 0, at = env.now, by = by, action = action, alarmUuid = uuid, before = currentAlarm(env, uuid),
            after = null, requestId = rid, status = ApplyStatus.REJECTED, note = note))

    /** The ack reason for an earlier log entry (its note's first reason token; Deny's "guard:denied" -> "denied"). */
    fun reasonOf(e: Change): String {
        if (e.status == ApplyStatus.APPLIED) return ""
        val first = e.note.split(' ').firstOrNull { it.isNotEmpty() && !it.startsWith("daysoff:") && !it.startsWith("undo:") } ?: ""
        return if (first == NOTE_DENIED) R_DENIED else first
    }

    /** Processes one GET /v1/phone/commands batch. */
    fun processCommands(items: List<CommandDecode>, st0: LinkState, env: PlanEnv): PlanOut {
        var st = st0
        val acks = ArrayList<Ack>()
        val notices = ArrayList<Notice>()
        var upload = false
        var dropped = 0
        for (item in items) {
            when (item) {
                is CommandDecode.Bad -> {
                    val id = item.id
                    if (id == null) { dropped++; continue }
                    val earlier = st.ledger.lastOrNull { it.commandId == id || (item.requestId != null && it.requestId == item.requestId) }
                    if (earlier != null) { acks.add(Ack(id, earlier.status, earlier.reason)); continue }
                    if (item.agent != null) {
                        refusal(env, "agent:${item.agent}", item.action ?: ChangeAction.EDIT, item.alarmUuid, item.requestId ?: "", item.reason)
                        upload = true
                    }
                    st = ledgerAdd(st, LedgerEntry(id, item.requestId ?: "", Ack.REJECTED, item.reason, env.now))
                    acks.add(Ack(id, Ack.REJECTED, item.reason, item.alarmUuid))
                }
                is CommandDecode.Ok -> {
                    val r = processOne(item.cmd, st, env)
                    st = r.state; acks.addAll(r.acks); notices.addAll(r.notices); upload = upload || r.upload
                }
            }
        }
        return PlanOut(st, acks, notices, upload, dropped)
    }

    private sealed class Gate {
        data class Ok(val level: AgentLevel) : Gate()
        data class No(val reason: String) : Gate()
    }

    /** v1.3 (S1/S2 + N2): the phone's agent table first (locally removed -> forbidden:revoked; effective level = the
     *  stricter of server and phone, unconfirmed agents at most edit_own), then AgentPolicy (level, quota). */
    private fun gate(change: ExternalChange, agent: String, serverLevel: AgentLevel, st: LinkState, env: PlanEnv): Gate {
        val eff = AgentTable.effective(st.agents, agent, serverLevel) ?: return Gate.No(AgentPolicy.R_REVOKED)
        val d = AgentPolicy.decide(change, agent, eff, env.store().alarms)
        return if (d is AgentPolicy.Decision.Forbidden) Gate.No(d.reason) else Gate.Ok(eff)
    }

    /** Refused on the phone before External: logged, acked rejected, no prompt. */
    private fun refused(c: LinkCommand, reason: String, st0: LinkState, env: PlanEnv): PlanOut {
        val uuid = LinkWire.uuidOf(c.change)
        refusal(env, c.by, LinkWire.actionOf(c.change), uuid, c.requestId, noteWith(reason, c.change))
        val st = ledgerAdd(st0, LedgerEntry(c.id, c.requestId, Ack.REJECTED, reason, env.now))
        return PlanOut(st, listOf(Ack(c.id, Ack.REJECTED, reason, uuid)), upload = true)
    }

    private fun processOne(c: LinkCommand, st0: LinkState, env: PlanEnv): PlanOut {
        var st = st0
        val uuid = LinkWire.uuidOf(c.change)
        // 1. re-delivery
        st.ledger.lastOrNull { it.commandId == c.id || it.requestId == c.requestId }?.let { e ->
            val open = st.pending.any { it.requestId == c.requestId }
            if (e.status != Ack.NEEDS_APPROVAL || open) {
                return PlanOut(st, listOf(Ack(c.id, e.status, e.reason, uuid, if (e.status == Ack.APPLIED) alarmAfter(env, uuid) else null)),
                    if (e.status == Ack.APPLIED) lostNotice(c.requestId, c.agent, st, env) else emptyList())
            }
        }
        st.pending.firstOrNull { it.requestId == c.requestId }?.let { p ->
            return PlanOut(st, listOf(Ack(c.id, Ack.NEEDS_APPROVAL, p.reason, uuid)))
        }
        env.log().entries.lastOrNull { it.requestId == c.requestId }?.let { e ->
            if (e.status == ApplyStatus.NEEDS_APPROVAL) {
                // asked again (state lost): only if the agent table + level still allow it, at the effective level
                return when (val g = gate(c.change, c.agent, c.level, st, env)) {
                    is Gate.No -> refused(c, g.reason, st, env)
                    is Gate.Ok -> openApproval(c.copy(level = g.level), e, reasonOf(e), st, env)
                }
            }
            val status = LinkWire.ackStatusOf(e.status)
            val u = e.alarmUuid.ifEmpty { uuid }
            st = ledgerAdd(st, LedgerEntry(c.id, c.requestId, status, reasonOf(e), env.now))
            return PlanOut(st, listOf(Ack(c.id, status, reasonOf(e), u, if (status == Ack.APPLIED) alarmAfter(env, u) else null)),
                if (status == Ack.APPLIED) lostNotice(c.requestId, c.agent, st, env) else emptyList())
        }
        // 3. the phone's agent table + level + quota on the current store
        val eff = when (val g = gate(c.change, c.agent, c.level, st, env)) {
            is Gate.No -> return refused(c, g.reason, st, env)
            is Gate.Ok -> g.level
        }
        // 4. the 0.2 data layer decides (its guard rail included)
        val r = env.apply(c.change, c.by, approved = false)
        val u = r.alarmUuid.ifEmpty { r.change?.alarmUuid ?: "" }.ifEmpty { uuid }
        return when (r.status) {
            ApplyStatus.APPLIED -> appliedOut(c.id, c.requestId, c.agent, u, r, st, env)
            ApplyStatus.NEEDS_APPROVAL -> {
                val logged = r.change ?: Change(seq = 0, at = env.now, by = c.by, action = LinkWire.actionOf(c.change), alarmUuid = u,
                    before = currentAlarm(env, u), after = null, requestId = c.requestId, status = ApplyStatus.NEEDS_APPROVAL, note = r.reason)
                openApproval(c.copy(level = eff), logged, r.reason, st, env)
            }
            ApplyStatus.REJECTED -> {
                st = ledgerAdd(st, LedgerEntry(c.id, c.requestId, Ack.REJECTED, r.reason, env.now))
                PlanOut(st, listOf(Ack(c.id, Ack.REJECTED, r.reason, u)), upload = r.change != null)
            }
            ApplyStatus.DUPLICATE -> dupOut(c.id, c.requestId, u, r, st, env, c.agent)
        }
    }

    private fun dupOut(id: String, rid: String, uuid: String, r: ApplyResult, st0: LinkState, env: PlanEnv, agent: String = ""): PlanOut {
        val s = LinkWire.ackStatusOfDup(r.reason)
        val earlier = env.log().entries.lastOrNull { it.requestId == rid }
        val reason = earlier?.let { reasonOf(it) } ?: r.reason
        val st = ledgerAdd(st0, LedgerEntry(id, rid, s, reason, env.now))
        return PlanOut(st, listOf(Ack(id, s, reason, uuid, if (s == Ack.APPLIED) alarmAfter(env, uuid) else null)),
            if (s == Ack.APPLIED && agent.isNotEmpty()) lostNotice(rid, agent, st, env) else emptyList())
    }

    /**
     * v1.4 (R-N6): a re-delivered command that was APPLIED earlier, whose Undo notification was never posted (the process
     * died between the apply and LinkNotifs.show): post it now. Not for a change that is already undone (Undo list, or
     * an APPLIED Undo of it in the log — 0.2's `undoes == seq` or the older "undo:<seq>" requestId, [LinkWire.isUndone]),
     * nor one whose notification was posted ([LinkState.notified]); posting is keyed by seq, so a repeat only replaces
     * the same notification.
     */
    private fun lostNotice(rid: String, agent: String, st: LinkState, env: PlanEnv): List<Notice> {
        val log = env.log().entries
        val e = log.lastOrNull { it.requestId == rid && it.status == ApplyStatus.APPLIED && it.by == "agent:$agent" } ?: return emptyList()
        if (e.seq <= 0 || e.seq in st.notified || e.seq in st.undone) return emptyList()
        if (LinkWire.isUndone(log, e.seq)) return emptyList()
        return listOf(Notice.Applied(e, agent))
    }

    /** v1.4 (R-N6): after LinkNotifs.show — the Undo notifications in [notices] are now recorded as posted. */
    fun notifiedAfter(st: LinkState, notices: List<Notice>): LinkState {
        val seqs = notices.mapNotNull { (it as? Notice.Applied)?.change?.seq?.takeIf { s -> s > 0 } }
        if (seqs.isEmpty() || st.notified.containsAll(seqs)) return st
        return st.copy(notified = (st.notified.filter { it !in seqs } + seqs.distinct()).takeLast(LinkState.NOTIFIED_MAX))
    }

    private fun appliedOut(id: String, rid: String, agent: String, uuid: String, r: ApplyResult, st0: LinkState, env: PlanEnv): PlanOut {
        val st = ledgerAdd(st0, LedgerEntry(id, rid, Ack.APPLIED, "", env.now))
        val n = r.change?.let { listOf<Notice>(Notice.Applied(it, agent)) } ?: emptyList()
        return PlanOut(st, listOf(Ack(id, Ack.APPLIED, "", uuid, alarmAfter(env, uuid))), n, upload = true)
    }

    /** External answered NEEDS_APPROVAL (and logged [logged]): open an approval + the Allow / Deny notification. */
    private fun openApproval(c: LinkCommand, logged: Change, reason0: String, st0: LinkState, env: PlanEnv): PlanOut {
        var st = st0
        val reason = reason0.ifEmpty { AgentPolicy.R_GUARD }
        val uuid = logged.alarmUuid.ifEmpty { LinkWire.uuidOf(c.change) }
        if (st.pending.size >= LinkState.PENDING_MAX) {
            env.record(External.denied(logged, env.now).copy(note = noteWith(R_BUSY, c.change)))
            st = ledgerAdd(st, LedgerEntry(c.id, c.requestId, Ack.REJECTED, R_BUSY, env.now))
            return PlanOut(st, listOf(Ack(c.id, Ack.REJECTED, R_BUSY, uuid)), upload = true)
        }
        val b = logged.before; val a = logged.after
        val timeMove = c.change is ExternalChange.Edit && b != null && a != null && (b.hour != a.hour || b.minute != a.minute)
        val silences = (c.change as? ExternalChange.DaysOffAdd)?.let { silencedBy(env.store(), it.range, env.now, env.zone) } ?: -1
        // skip_next: External's NEEDS_APPROVAL entry carries the predicted alarm; its skip marker = the ring it would skip
        val ringAt = if (c.change is ExternalChange.SkipNext && a != null) {
            listOf(a.skipRingAt, a.skipOccurrence).firstOrNull { it > env.now } ?: -1L
        } else -1L
        // v1.3 (M1): every changed field, whose alarm it is, and who last changed its label
        val d = env.store()
        val action = LinkWire.actionOf(c.change)
        val about = b ?: currentAlarm(env, uuid)
        // v1.5.1 (security R2-1): every request carries its guarded value as a line (counted as a field line): the days-off
        // range + what it silences, the ring a skip skips (only when known), then the changed alarm fields (turn off's
        // "Alarm: On → Off" and pause's "Paused until: … → <date>" included)
        val valueLines = when (val ch = c.change) {
            is ExternalChange.DaysOffAdd -> listOf(ApprovalLine(LinkCopy.F_DAYSOFF, "",
                LinkCopy.daysOffValue(ch.range.start.toString(), ch.range.end.toString(), silences)))
            is ExternalChange.DaysOffRemove -> listOf(ApprovalLine(LinkCopy.F_DAYSOFF,
                LinkCopy.daysOffValue(ch.range.start.toString(), ch.range.end.toString(), -1), null))
            is ExternalChange.SkipNext -> if (ringAt > 0) listOf(ApprovalLine(LinkCopy.F_SKIP, "", ringAt.toString())) else emptyList()
            else -> emptyList()
        }
        val lines = (valueLines + LinkCopy.approvalLines(action, about, a) { id -> d.group(id)?.name ?: "" }).take(LinkCopy.LINES_MAX)
        val owner = if (action == ChangeAction.DAYS_OFF) "" else about?.createdBy ?: ""
        val label = if (action == ChangeAction.DAYS_OFF) null else LinkCopy.labelSource(env.log().entries, uuid)
        // v1.5.1 (security R2-8): its own notification id / request code from the persisted counter
        val (code, nextCode) = LinkIds.nextApprovalCode(st)
        val p = PendingApproval(c.id, c.requestId, c.agent, c.level, action, uuid, env.now,
            env.now + APPROVAL_TTL_MS, LinkJson.write(LinkWire.encodeChange(c.change)), reason,
            toHour = if (timeMove) a!!.hour else -1, toMinute = if (timeMove) a!!.minute else -1, silences = silences, ringAt = ringAt,
            lines = lines, owner = owner, labelBy = label?.first ?: "", labelAt = label?.second ?: 0L, code = code)
        st = st.copy(pending = st.pending + p, approvalCodeNext = nextCode)
        st = ledgerAdd(st, LedgerEntry(c.id, c.requestId, Ack.NEEDS_APPROVAL, reason, env.now))
        return PlanOut(st, listOf(Ack(c.id, Ack.NEEDS_APPROVAL, reason, uuid)), listOf(Notice.Approval(p, currentAlarm(env, uuid))), upload = true)
    }

    /**
     * How many alarms a day off over [r] would keep from ringing (for "…wants to add a day off Nov 27 (silences 2
     * alarms)"): enabled, non-Test alarms with skipDaysOff whose days include a date in [r] (a dated one-off: its date in
     * [r]; an undated one-off: today or tomorrow in [r]). A wording aid only — the guard decision is External's.
     */
    fun silencedBy(d: StoreData, r: DayRange, now: Long, zone: ZoneId): Int {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val from = if (r.start.isBefore(today)) today else r.start
        if (r.end.isBefore(from)) return 0
        var mask = 0
        var day = from
        var n = 0
        while (!day.isAfter(r.end) && n < 7) { mask = mask or (1 shl (day.dayOfWeek.value - 1)); day = day.plusDays(1); n++ }
        fun inRange(x: LocalDate) = !x.isBefore(from) && !x.isAfter(r.end)
        return d.alarms.count { a ->
            val date = a.date
            !a.isTest && a.enabled && a.skipDaysOff && when {
                a.days != 0 -> (a.days and mask) != 0
                date != null -> inRange(date)
                else -> inRange(today) || inRange(today.plusDays(1))
            }
        }
    }

    /** The owner tapped Allow ([allow] = true) or Deny on the approval for [commandId]. Unknown id = already answered. */
    fun decide(commandId: String, allow: Boolean, st0: LinkState, env: PlanEnv): PlanOut {
        val p = st0.pending.firstOrNull { it.commandId == commandId } ?: return PlanOut(st0)
        var st = st0.copy(pending = st0.pending.filter { it.commandId != commandId })
        val gone = Notice.ApprovalGone(commandId)
        val dec = LinkWire.decodeChangeJson(p.changeJson, p.requestId, today(env))
        val change = (dec as? LinkWire.Dec.Ok)?.change
        fun reject(reason: String): PlanOut {
            refusal(env, p.by, p.action, p.alarmUuid, p.requestId, noteWith(reason, change))
            st = ledgerAdd(st, LedgerEntry(commandId, p.requestId, Ack.REJECTED, reason, env.now))
            return PlanOut(st, listOf(Ack(commandId, Ack.REJECTED, reason, p.alarmUuid)), listOf(gone), upload = true)
        }
        // External's NEEDS_APPROVAL entry for this request (its seq is what 0.2 D2's External.approve / deny take)
        val asked = env.log().entries.lastOrNull { it.requestId == p.requestId && it.by == p.by && it.status == ApplyStatus.NEEDS_APPROVAL }
        if (!allow) {
            val base = asked ?: Change(seq = 0, at = p.at, by = p.by, action = p.action, alarmUuid = p.alarmUuid, before = currentAlarm(env, p.alarmUuid),
                after = null, requestId = p.requestId, status = ApplyStatus.NEEDS_APPROVAL, note = p.reason)
            val denied = External.denied(base, env.now)
            val note = denied.copy(note = noteWith(denied.note, change))
            // M3: the data layer's deny only on its own logged entry (a seq it knows); else Link's record alone
            if (asked != null) env.deny(note, asked) else env.record(note)
            st = ledgerAdd(st, LedgerEntry(commandId, p.requestId, Ack.REJECTED, R_DENIED, env.now))
            return PlanOut(st, listOf(Ack(commandId, Ack.REJECTED, R_DENIED, p.alarmUuid)), listOf(gone), upload = true)
        }
        if (env.now > p.expiresAt) return reject(R_APPROVAL_EXPIRED)
        if (change == null) return reject((dec as LinkWire.Dec.Err).reason)
        val g = gate(change, p.agent, p.level, st0, env)
        if (g is Gate.No) return reject(g.reason)
        // M3: Allow only on External's own logged NEEDS_APPROVAL entry (askedSeq known); none -> fail closed, unasked
        if (asked == null) return reject(R_GUARD_EXTERNAL)
        val r = env.approve(change, p.by, asked)
        val u = r.alarmUuid.ifEmpty { r.change?.alarmUuid ?: "" }.ifEmpty { p.alarmUuid }
        val out = when (r.status) {
            ApplyStatus.APPLIED -> appliedOut(commandId, p.requestId, p.agent, u, r, st, env)
            ApplyStatus.REJECTED -> {
                st = ledgerAdd(st, LedgerEntry(commandId, p.requestId, Ack.REJECTED, r.reason, env.now))
                PlanOut(st, listOf(Ack(commandId, Ack.REJECTED, r.reason, u)), upload = true)
            }
            // The data layer still asks (e.g. an External that ignores `approved`, or answers the Allow with the dedupe of
            // the earlier NEEDS_APPROVAL entry): fail CLOSED and visibly — refused "guard:external", never a silent
            // re-ack of needs_approval with the request gone from the phone.
            ApplyStatus.DUPLICATE -> if (LinkWire.ackStatusOfDup(r.reason) == Ack.NEEDS_APPROVAL) return reject(R_GUARD_EXTERNAL)
                else dupOut(commandId, p.requestId, u, r, st, env, p.agent)
            ApplyStatus.NEEDS_APPROVAL -> return reject(R_GUARD_EXTERNAL)
        }
        return out.copy(notices = listOf(gone) + out.notices, upload = true)
    }

    /** Rejects approvals nobody answered within 24 h. */
    fun expire(st0: LinkState, env: PlanEnv): PlanOut {
        val old = st0.pending.filter { env.now > it.expiresAt }
        if (old.isEmpty()) return PlanOut(st0)
        var st = st0.copy(pending = st0.pending - old.toSet())
        val acks = ArrayList<Ack>()
        val notices = ArrayList<Notice>()
        for (p in old) {
            val change = (LinkWire.decodeChangeJson(p.changeJson, p.requestId, today(env)) as? LinkWire.Dec.Ok)?.change
            refusal(env, p.by, p.action, p.alarmUuid, p.requestId, noteWith(R_APPROVAL_EXPIRED, change))
            st = ledgerAdd(st, LedgerEntry(p.commandId, p.requestId, Ack.REJECTED, R_APPROVAL_EXPIRED, env.now))
            acks.add(Ack(p.commandId, Ack.REJECTED, R_APPROVAL_EXPIRED, p.alarmUuid))
            notices.add(Notice.ApprovalGone(p.commandId))
        }
        return PlanOut(st, acks, notices, upload = true)
    }

    /** Link switched off: every open request is dropped and logged "link-off" (no ack: the network is already closed;
     *  the server rejects queued commands as "link-off" itself and expires open approvals after 24 h).
     *  v1.4 (R-N12): also every agent request the change log still shows as asking (NEEDS_APPROVAL as its latest entry)
     *  with no open approval — a batch whose commit was refused because Link went off mid-sync — is resolved: "link-off"
     *  (asked within the last 24 h) or "approval-expired" (older). */
    fun dropAllPending(st0: LinkState, env: PlanEnv): PlanOut {
        for (p in st0.pending) {
            val change = (LinkWire.decodeChangeJson(p.changeJson, p.requestId, today(env)) as? LinkWire.Dec.Ok)?.change
            refusal(env, p.by, p.action, p.alarmUuid, p.requestId, noteWith(R_LINK_OFF, change))
        }
        val open = st0.pending.map { it.requestId }.toSet()
        val latest = LinkedHashMap<String, Change>()
        for (e in env.log().entries) if (e.requestId.isNotEmpty()) latest[e.requestId] = e
        val orphans = latest.values.filter { it.status == ApplyStatus.NEEDS_APPROVAL && it.by.startsWith("agent:") && it.requestId !in open }
        for (e in orphans) {
            val reason = if (env.now - e.at <= APPROVAL_TTL_MS) R_LINK_OFF else R_APPROVAL_EXPIRED
            refusal(env, e.by, e.action, e.alarmUuid, e.requestId, reason + daysOffToken(e.note))
        }
        if (st0.pending.isEmpty()) return PlanOut(st0, upload = orphans.isNotEmpty())
        return PlanOut(st0.copy(pending = emptyList()), notices = st0.pending.map { Notice.ApprovalGone(it.commandId) })
    }

    /** The " daysoff:…" token of a logged note, kept so the activity line can still name the dates. */
    private fun daysOffToken(note: String): String = note.split(' ').firstOrNull { it.startsWith("daysoff:") }?.let { " $it" } ?: ""

    /**
     * v1.3 (S1/S2): the owner changed the phone's agent table ([agents]: a level set or an agent removed here). Every
     * open approval its new effective level / removal no longer allows is dropped now: logged refused with the reason
     * ("forbidden:revoked", "forbidden:level"), acked rejected, its notification cancelled. The rest stay open (Allow
     * re-checks them anyway).
     */
    fun agentsChanged(agents: List<LocalAgent>, st0: LinkState, env: PlanEnv): PlanOut {
        var st = st0.copy(agents = agents)
        val acks = ArrayList<Ack>()
        val notices = ArrayList<Notice>()
        val keep = ArrayList<PendingApproval>()
        for (p in st0.pending) {
            val change = (LinkWire.decodeChangeJson(p.changeJson, p.requestId, today(env)) as? LinkWire.Dec.Ok)?.change
            val g = if (change == null) null else gate(change, p.agent, p.level, st, env)
            val reason = when {
                AgentTable.revoked(agents, p.agent) -> AgentPolicy.R_REVOKED
                g is Gate.No -> g.reason
                else -> null
            }
            if (reason == null) { keep += p; continue }
            refusal(env, p.by, p.action, p.alarmUuid, p.requestId, noteWith(reason, change))
            st = ledgerAdd(st, LedgerEntry(p.commandId, p.requestId, Ack.REJECTED, reason, env.now))
            acks += Ack(p.commandId, Ack.REJECTED, reason, p.alarmUuid)
            notices += Notice.ApprovalGone(p.commandId)
        }
        st = st.copy(pending = keep)
        return PlanOut(st, acks, notices, upload = acks.isNotEmpty())
    }

    sealed class UndoResult {
        data class Done(val result: ApplyResult) : UndoResult()
        data class NotPossible(val reason: String) : UndoResult()
    }

    /** Undo from a notification: External.undo as the owner ("user"); a second tap does nothing (here and in External,
     *  which dedupes an Undo on `undoes == seq`, so a repeat is a DUPLICATE). */
    fun undo(seq: Long, st0: LinkState, env: PlanEnv): Pair<LinkState, UndoResult> {
        if (seq in st0.undone) return st0 to UndoResult.NotPossible("already-undone")
        val c = env.log().entries.firstOrNull { it.seq == seq } ?: return st0 to UndoResult.NotPossible("gone")
        if (!c.by.startsWith("agent:") || c.status != ApplyStatus.APPLIED) return st0 to UndoResult.NotPossible("not-agent-change")
        val r = env.undo(seq, "user")
        val st = st0.copy(undone = (st0.undone + seq).takeLast(LinkState.UNDONE_MAX))
        return st to if (r.status == ApplyStatus.APPLIED) UndoResult.Done(r) else UndoResult.NotPossible(r.reason.ifEmpty { r.status.name })
    }
}
