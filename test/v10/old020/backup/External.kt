// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/External.kt (sha256 978d753c51e8936e), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import java.time.ZoneId

/*
 * Wakelu 0.2 (lane D; R5a fixes by lane D2 — changed after R5a): THE single entry point for every change that does
 * not come from this phone's own UI path — restore excepted (Restore.apply), it serves deep links, other apps'
 * SET_ALARM / DISMISS_ALARM, Undo, and in 0.3 every Wakelu Link agent command. PURE: never mutates its inputs, never
 * reads the clock, never throws.
 *
 * apply order: (a) request id: an id starting "undo:" or otherwise malformed -> REJECTED "bad:requestId" (logged
 *            without the id); (b) dedupe on (by, requestId) over the kept entries + ChangeLog.seen -> DUPLICATE
 *            "dup:<earlier status>" (another source's id never collides); (c) validate -> REJECTED with a precise
 *            reason (agent-ready.md §5); (d) guard rail -> NEEDS_APPROVAL (the entry stores the exact request in
 *            Change.request): when by != "user" and the alarm is not the source's own (createdBy != by, or the user has
 *            edited it: updatedBy == "user"), any change that can make it not ring / ring later / quieter, and every
 *            days-off add (matrix: agent-ready.md §5.3); (e) apply -> APPLIED with exactly one [Op] + the [Change].
 * Approval is a PHONE-UI action only: [approve] re-runs the stored request of a pending NEEDS_APPROVAL entry by seq.
 * Nothing in a request can carry an approval — Link must never forward one, and [apply]'s old `approved` flag is
 * IGNORED (kept only so callers compile; true no longer skips anything).
 * REJECTED / NEEDS_APPROVAL results also carry a Change so the activity log shows refused attempts; DUPLICATE carries
 * none. Phase B runs apply INSIDE the same RepoOps.mutate lambda that executes the Op (so `d` is the fresh store),
 * replaces change.after with the stored result, and appends the Change with Changes.append (rule S5, data.md).
 */
object External {
    fun apply(d: StoreData, log: ChangeLog, change: ExternalChange, by: String, now: Long, zone: ZoneId,
              @Suppress("UNUSED_PARAMETER") approved: Boolean = false, newUuid: (() -> String)? = null): ApplyResult =
        try { ExternalRun(d, log, change, by, now, zone, false, newUuid).run() } catch (t: Throwable) {
            ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
        }

    /**
     * The owner's "Allow" on pending NEEDS_APPROVAL entry [seq] (phone UI only). Re-runs EXACTLY its stored request
     * (same by / action / uuid / payload; an undo entry re-runs that undo) on the current store with the guard rail
     * passed for this one request; validation still applies (the alarm may be gone -> REJECTED). The result's Change
     * has resolves = seq (it closes the pending entry, whatever its status). REJECTED "unknown-change" (not in the
     * log), "not-pending" (not a NEEDS_APPROVAL entry), "no-request" (a pre-R5a entry without a stored request: its
     * Change closes it); DUPLICATE "dup:<status>" when it was already decided (double tap).
     */
    fun approve(d: StoreData, log: ChangeLog, seq: Long, now: Long, zone: ZoneId, newUuid: (() -> String)? = null): ApplyResult = try {
        val c = Changes.find(log, seq)
        val decided = Changes.decisionOf(log, seq)
        when {
            c == null -> ApplyResult(ApplyStatus.REJECTED, "unknown-change")
            c.status != ApplyStatus.NEEDS_APPROVAL || c.resolves != 0L -> ApplyResult(ApplyStatus.REJECTED, "not-pending", c.alarmUuid)
            decided != null -> ApplyResult(ApplyStatus.DUPLICATE, "dup:" + decided.status.name, c.alarmUuid)
            c.undoes != 0L -> UndoRun(d, log, c.undoes, c.by, now, zone, true, newUuid, resolves = seq).run()
            c.request == null -> ApplyResult(ApplyStatus.REJECTED, "no-request", c.alarmUuid, null,
                c.copy(seq = 0, at = now, status = ApplyStatus.REJECTED, note = "guard:no-request", request = null, resolves = seq))
            else -> ExternalRun(d, log, c.request, c.by, now, zone, true, newUuid, resolves = seq).run()
        }
    } catch (t: Throwable) {
        ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
    }

    /** The owner's "Don't allow" on pending entry [seq]: REJECTED "guard:denied" with the entry to append (same by /
     *  action / uuid / requestId, resolves = seq; a retry with that requestId is then DUPLICATE "dup:REJECTED").
     *  change == null when there is nothing pending: "unknown-change" / "not-pending" / DUPLICATE when decided. */
    fun deny(log: ChangeLog, seq: Long, now: Long): ApplyResult = try {
        val c = Changes.find(log, seq)
        val decided = Changes.decisionOf(log, seq)
        when {
            c == null -> ApplyResult(ApplyStatus.REJECTED, "unknown-change")
            c.status != ApplyStatus.NEEDS_APPROVAL || c.resolves != 0L -> ApplyResult(ApplyStatus.REJECTED, "not-pending", c.alarmUuid)
            decided != null -> ApplyResult(ApplyStatus.DUPLICATE, "dup:" + decided.status.name, c.alarmUuid)
            else -> ApplyResult(ApplyStatus.REJECTED, "guard:denied", c.alarmUuid, null, denied(c, now))
        }
    } catch (t: Throwable) {
        ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
    }

    /** The "Don't allow" entry for [pending] (prefer [deny], which also checks it is still pending). */
    fun denied(pending: Change, now: Long): Change =
        pending.copy(seq = 0, at = now, status = ApplyStatus.REJECTED, note = "guard:denied", request = null, resolves = pending.seq)

    /**
     * Undo of APPLIED log entry [seq] (Recent changes' / the notification's Undo; by = "user"). Built from the logged
     * `before` (see UndoRun): REJECTED "unknown-change" / "not-undoable" / "unknown-alarm" / "unknown-range";
     * DUPLICATE "dup:APPLIED" for a second Undo of the same entry. [approved] is IGNORED (see [apply]).
     */
    fun undo(d: StoreData, log: ChangeLog, seq: Long, by: String, now: Long, zone: ZoneId,
             @Suppress("UNUSED_PARAMETER") approved: Boolean = false, newUuid: (() -> String)? = null): ApplyResult = try {
        UndoRun(d, log, seq, by, now, zone, false, newUuid).run()
    } catch (t: Throwable) {
        ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
    }

    /**
     * R5a S5: [op] re-applied to the FRESH store [fresh] (for a caller that could not run apply inside the mutate
     * lambda). Update with a patch -> the patch on the fresh alarm (fields it doesn't set keep their fresh values);
     * SetDaysOff with a delta -> the delta on the fresh calendar; any op on an alarm id that is gone -> null (drop
     * it). Pure, never throws (null on error).
     */
    fun rebase(op: Op, fresh: StoreData): Op? = try {
        when (op) {
            is Op.Create -> op
            is Op.Update -> {
                val a = fresh.alarm(op.alarmId)
                val p = op.patch
                when {
                    a == null -> null
                    p == null -> op
                    else -> op.copy(alarm = Check.merged(a, p, fresh, op.raw).copy(updatedBy = op.alarm.updatedBy, updatedAt = op.alarm.updatedAt))
                }
            }
            is Op.SetDaysOff -> {
                val cal = fresh.daysOff
                val add = op.added
                val rem = op.removed
                when {
                    add != null -> op.copy(calendar = if (cal.ranges.any { it.start == add.start && it.end == add.end }) cal else cal.copy(ranges = cal.ranges + add))
                    rem != null -> op.copy(calendar = cal.copy(ranges = cal.ranges.filter { !(it.start == rem.start && it.end == rem.end) }))
                    else -> op
                }
            }
            is Op.SetEnabled -> op.takeIf { fresh.alarm(op.alarmId) != null }
            is Op.SkipNext -> op.takeIf { fresh.alarm(op.alarmId) != null }
            is Op.CancelSkip -> op.takeIf { fresh.alarm(op.alarmId) != null }
            is Op.Pause -> op.takeIf { fresh.alarm(op.alarmId) != null }
            is Op.Delete -> op.takeIf { fresh.alarm(op.alarmId) != null }
        }
    } catch (t: Throwable) { null }

    fun actionOf(c: ExternalChange): ChangeAction = when (c) {
        is ExternalChange.Add -> ChangeAction.ADD
        is ExternalChange.Edit -> ChangeAction.EDIT
        is ExternalChange.SetEnabled -> if (c.enabled) ChangeAction.ENABLE else ChangeAction.DISABLE
        is ExternalChange.SkipNext -> ChangeAction.SKIP_NEXT
        is ExternalChange.CancelSkip -> ChangeAction.CANCEL_SKIP
        is ExternalChange.PauseUntil -> if (c.until == null) ChangeAction.RESUME else ChangeAction.PAUSE
        is ExternalChange.Delete -> ChangeAction.DELETE
        is ExternalChange.DaysOffAdd, is ExternalChange.DaysOffRemove -> ChangeAction.DAYS_OFF
    }
}
