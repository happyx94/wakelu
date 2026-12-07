// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/ExternalUndo.kt (sha256 5248e1c2fc045d2d), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.engine.Alarm
import java.time.ZoneId

/*
 * Wakelu 0.2 (lane D2, R5a M1–M4 + S10; changed after R5a): Undo of APPLIED log entry [seq]. The inverse is built
 * straight from the logged `before` / `after` (values that came from this phone are never re-checked against the
 * outside value rules: a content:// tone, a long label, an expired pause date all come back as they were). Only "the
 * alarm exists / the uuid is free" are checked. Dedupe = an earlier APPLIED (or pending) UNDO entry with undoes == seq;
 * no request id is involved (an outside source can never pre-occupy it). Logged as action UNDO, undoes = seq,
 * note "undo:<seq>:<ACTION>[ extra]", requestId "". By "user" never guarded; another source's undo goes through the
 * same guard rail as its own change would (approvable via External.approve).
 */
internal class UndoRun(
    val d: StoreData, val log: ChangeLog, val seq: Long, val by: String, val now: Long, val zone: ZoneId,
    val approvedGuard: Boolean, val newUuid: (() -> String)?, val resolves: Long = 0,
) {
    private val logBy = if (Rules.byOk(by)) by else Rules.sanitizeBy(by)
    private var guardNote = ""
    private lateinit var c: Change

    private fun entry(st: ApplyStatus, uuid: String, before: Alarm?, after: Alarm?, n: String, range: DayRange? = null) =
        Change(seq = 0, at = now, by = logBy, action = ChangeAction.UNDO, alarmUuid = uuid, before = before, after = after,
            status = st, note = listOf("undo:$seq:${c.action.name}", n, guardNote).filter { it.isNotEmpty() }.joinToString(" "),
            undoes = seq, resolves = resolves, range = range)

    private fun rejected(reason: String, uuid: String = c.alarmUuid, before: Alarm? = null) =
        ApplyResult(ApplyStatus.REJECTED, reason, uuid, null, entry(ApplyStatus.REJECTED, uuid, before, null, reason))

    private fun applied(op: Op, uuid: String, before: Alarm?, after: Alarm?, extra: String = "", range: DayRange? = null) =
        ApplyResult(ApplyStatus.APPLIED, "", uuid, op, entry(ApplyStatus.APPLIED, uuid, before, after, extra, range))

    private fun guard(risky: Boolean, reason: String, uuid: String, before: Alarm?, after: Alarm?, range: DayRange? = null): ApplyResult? {
        if (!risky || by == "user") return null
        if (approvedGuard) { guardNote = "guard:approved"; return null }
        return ApplyResult(ApplyStatus.NEEDS_APPROVAL, reason, uuid, null, entry(ApplyStatus.NEEDS_APPROVAL, uuid, before, after, reason, range))
    }

    private fun reason(a: Alarm) = if (a.createdBy == "user" || a.updatedBy == "user") "guard:user-alarm" else "guard:not-own"

    fun run(): ApplyResult {
        if (!Rules.byOk(by)) return ApplyResult(ApplyStatus.REJECTED, "bad:by")
        c = Changes.find(log, seq) ?: return ApplyResult(ApplyStatus.REJECTED, "unknown-change")
        if (c.status != ApplyStatus.APPLIED || c.action == ChangeAction.UNDO || c.action == ChangeAction.RESTORE ||
            c.action == ChangeAction.CANCEL_SKIP) return ApplyResult(ApplyStatus.REJECTED, "not-undoable", c.alarmUuid)
        if (resolves == 0L) {
            val prev = log.entries.lastOrNull { it.undoes == seq && it.resolves == 0L &&
                (it.status == ApplyStatus.APPLIED || (it.status == ApplyStatus.NEEDS_APPROVAL && Changes.isPending(log, it.seq))) }
                ?: log.entries.lastOrNull { it.undoes == seq && it.resolves != 0L && it.status == ApplyStatus.APPLIED }
            if (prev != null) return ApplyResult(ApplyStatus.DUPLICATE, "dup:" + prev.status.name, prev.alarmUuid)
        }
        val before = c.before
        val today = Check.today(now, zone)
        return when (c.action) {
            ChangeAction.ADD -> target { a -> guard(Check.guarded(a, by), reason(a), a.uuid, a, null) ?: applied(Op.Delete(a.id), a.uuid, a, null) }
            ChangeAction.DELETE -> if (before == null) rejected("not-undoable") else reAdd(before)
            ChangeAction.EDIT -> if (before == null) rejected("not-undoable") else target { a -> editBack(a, before) }
            // An enable / disable that changed nothing (it was already so) has nothing to undo — never flip it.
            ChangeAction.ENABLE -> if (before != null && before.enabled) rejected("not-undoable") else target { a ->
                val after = Check.stamp(a.copy(enabled = false), by, now)
                guard(a.enabled && Check.guarded(a, by), reason(a), a.uuid, a, after)
                    ?: applied(Op.SetEnabled(a.id, false), a.uuid, a, after, if (!a.enabled) "noop" else "")
            }
            ChangeAction.DISABLE -> if (before != null && !before.enabled) rejected("not-undoable") else target { a -> enable(a) }
            ChangeAction.SKIP_NEXT -> target { a ->
                // R5a M2: a skip that switched a one-off off is undone by switching it back on.
                if (before != null && before.enabled && c.after?.enabled == false && !a.enabled) enable(a)
                else applied(Op.CancelSkip(a.id), a.uuid, a, Check.stamp(a.copy(skipOccurrence = 0, skipRingAt = 0), by, now),
                    if (a.skipOccurrence == 0L && a.skipRingAt == 0L) "noop" else "")
            }
            ChangeAction.PAUSE, ChangeAction.RESUME -> target { a ->
                // R5a M4: a pause date that is not in the future any more means "not paused".
                val p = before?.pausedUntil?.takeIf { it.isAfter(today) }
                val after = Check.stamp(a.copy(pausedUntil = p), by, now)
                guard(p != null && Check.guarded(a, by), reason(a), a.uuid, a, after)
                    ?: applied(Op.Pause(a.id, p), a.uuid, a, after, if (a.pausedUntil == p) "noop" else "")
            }
            ChangeAction.DAYS_OFF -> daysOff()
            else -> rejected("not-undoable")
        }
    }

    private inline fun target(f: (Alarm) -> ApplyResult): ApplyResult {
        val a = d.alarmByUuid(c.alarmUuid) ?: return rejected("unknown-alarm")
        return f(a)
    }

    private fun enable(a: Alarm): ApplyResult {
        val stale = !a.enabled && Restore.passedOneOff(a, now, zone)
        val after = Check.stamp(a.copy(enabled = true, date = if (stale) null else a.date), by, now)
        return applied(Op.SetEnabled(a.id, true), a.uuid, a, after, if (a.enabled) "noop" else "")
    }

    /** The definition fields of [b] on the current alarm [a] (state fields — enabled, pause, skip — stay current). */
    private fun editBack(a: Alarm, b: Alarm): ApplyResult {
        val gid = if (b.groupId != 0L && d.group(b.groupId) != null) b.groupId else 0L
        var m = a.copy(hour = b.hour, minute = b.minute, days = b.days, date = b.date, label = b.label, series = b.series,
            skipDaysOff = b.skipDaysOff, sound = b.sound, volume = b.volume, vibrate = b.vibrate,
            vibrationPattern = b.vibrationPattern, snoozeMin = b.snoozeMin, snoozeMax = b.snoozeMax, gradualSec = b.gradualSec,
            wakeCheckMin = b.wakeCheckMin, sunriseMin = b.sunriseMin, groupId = gid)
        var extra = ""
        // An enabled dated one-off whose moment passed would never ring: ring at the next h:mm instead (rings more).
        if (m.enabled && Restore.passedOneOff(m, now, zone)) { m = m.copy(date = null); extra = "date-passed" }
        val after = Check.stamp(m, by, now)
        val gu = d.group(gid)?.uuid ?: ""
        val patch = Changes.patchTo(m, gu)
        return guard(Check.guarded(a, by) && Check.riskyEdit(a, m, d), reason(a), a.uuid, a, after)
            ?: applied(Op.Update(a.id, after, patch, raw = true), a.uuid, a, after, if (m == a) "noop" else extra)
    }

    /** R5a M3 + S10: `before` comes back as it was (own createdBy / createdAt / order / tone / label / vibration
     *  pattern / future pause); a uuid taken meanwhile -> a fresh one ("uuid:new"). Re-adding never makes any alarm
     *  ring less, so it is never guarded. */
    private fun reAdd(b: Alarm): ApplyResult {
        val today = Check.today(now, zone)
        val taken = Check.taken(d, b.uuid) || !Rules.uuidOk(b.uuid)
        val uuid = if (!taken) Rules.normUuid(b.uuid) else Check.freshUuid(d, newUuid, "wakelu.undo:$seq:${b.uuid}")
        val gid = if (b.groupId != 0L && d.group(b.groupId) != null) b.groupId else 0L
        var a = b.copy(id = 0, groupId = gid, uuid = uuid, isTest = false, armedAt = now, skipOccurrence = 0, skipRingAt = 0,
            pausedUntil = b.pausedUntil?.takeIf { it.isAfter(today) })
        var extra = if (taken) "uuid:new" else ""
        if (a.enabled && Restore.passedOneOff(a, now, zone)) { a = a.copy(date = null); extra = listOf(extra, "date-passed").filter { it.isNotEmpty() }.joinToString(" ") }
        a = Check.stamp(a, by, now)
        return applied(Op.Create(a, gid), uuid, null, a, extra)
    }

    private fun daysOff(): ApplyResult {
        val (kind, r) = Changes.daysOffOf(c) ?: return rejected("not-undoable", "")
        val cal = d.daysOff
        val same = { x: DayRange -> x.start == r.start && x.end == r.end }
        return if (kind == "add") {
            if (cal.ranges.none(same)) return rejected("unknown-range", "")
            applied(Op.SetDaysOff(cal.copy(ranges = cal.ranges.filterNot(same)), removed = r), "", null, null,
                Changes.daysOffNote("remove", r), r)
        } else {
            if (cal.ranges.any(same)) return applied(Op.SetDaysOff(cal, added = r), "", null, null, "noop " + Changes.daysOffNote("add", r), r)
            guard(true, "guard:days-off", "", null, null, r)
                ?: applied(Op.SetDaysOff(cal.copy(ranges = cal.ranges + r), added = r), "", null, null, Changes.daysOffNote("add", r), r)
        }
    }
}
