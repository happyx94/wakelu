// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/ExternalRun.kt (sha256 fffb4aa4fcaf47d1), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.Engine
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/* Wakelu 0.2 (lane D; R5a fixes by lane D2): one External.apply / External.approve evaluation (see External).
 * [approvedGuard] is set ONLY by External.approve (the owner's tap on this phone, re-running the stored request of
 * NEEDS_APPROVAL entry [resolves]); nothing an outside source sends can set it. */
internal class ExternalRun(
    val d: StoreData, val log: ChangeLog, val ch: ExternalChange, val by: String, val now: Long, val zone: ZoneId,
    val approvedGuard: Boolean, val newUuid: (() -> String)?, val resolves: Long = 0,
) {
    private val rid = ch.requestId
    private val logAction = External.actionOf(ch)
    private val logBy = if (Rules.byOk(by)) by else Rules.sanitizeBy(by)
    private var guardNote = ""
    private var range: DayRange? = null

    private fun note(vararg parts: String) = parts.filter { it.isNotEmpty() }.joinToString(" ")

    private fun entry(st: ApplyStatus, uuid: String, before: Alarm?, after: Alarm?, n: String, ridOk: Boolean = true) =
        Change(seq = 0, at = now, by = logBy, action = logAction, alarmUuid = uuid, before = before, after = after,
            requestId = if (ridOk) rid else "", status = st, note = n,
            request = if (st == ApplyStatus.NEEDS_APPROVAL) ch else null, resolves = resolves, range = range)

    private fun rejected(reason: String, uuid: String = "", before: Alarm? = null, ridOk: Boolean = true) =
        ApplyResult(ApplyStatus.REJECTED, reason, uuid, null, entry(ApplyStatus.REJECTED, uuid, before, null, reason, ridOk))

    private fun applied(op: Op, uuid: String, before: Alarm?, after: Alarm?, extra: String = "") =
        ApplyResult(ApplyStatus.APPLIED, "", uuid, op, entry(ApplyStatus.APPLIED, uuid, before, after, note(extra, guardNote)))

    /** null = go ahead (not risky, or the owner approved this request); else the NEEDS_APPROVAL result. */
    private fun guard(risky: Boolean, reason: String, uuid: String, before: Alarm?, after: Alarm?): ApplyResult? {
        if (!risky) return null
        if (approvedGuard) { guardNote = "guard:approved"; return null }
        return ApplyResult(ApplyStatus.NEEDS_APPROVAL, reason, uuid, null,
            entry(ApplyStatus.NEEDS_APPROVAL, uuid, before, after, reason))
    }

    /** R5a S4: the user's once the user edited it (updatedBy == "user"), even when the source created it. */
    private fun guarded(a: Alarm) = Check.guarded(a, by)
    private fun guardReason(a: Alarm) = if (a.createdBy == "user" || a.updatedBy == "user") "guard:user-alarm" else "guard:not-own"
    private fun stamp(a: Alarm) = Check.stamp(a, by, now)

    fun run(): ApplyResult {
        if (rid.isNotEmpty() && !Rules.requestIdOk(rid)) return rejected("bad:requestId", ridOk = false)
        if (!Rules.byOk(by)) return rejected("bad:by")
        if (rid.isNotEmpty() && resolves == 0L) {
            // R5a S11: dedupe on (by, requestId) — another source's id never blocks this one; R5a M6: the seen list
            // outlives the 200 kept entries. Undo entries never take part (their key is Change.undoes).
            val prev = log.entries.lastOrNull { it.undoes == 0L && it.by == by && it.requestId == rid }
            if (prev != null) return ApplyResult(ApplyStatus.DUPLICATE, "dup:" + prev.status.name, prev.alarmUuid)
            val seen = log.seen.lastOrNull { it.by == by && it.requestId == rid }
            if (seen != null) return ApplyResult(ApplyStatus.DUPLICATE, "dup:" + seen.status.name, seen.alarmUuid)
        }
        return when (ch) {
            is ExternalChange.Add -> add(ch.spec)
            is ExternalChange.DaysOffAdd -> ExternalDaysOff.add(this, ch.range)
            is ExternalChange.DaysOffRemove -> ExternalDaysOff.remove(this, ch.range)
            is ExternalChange.Edit -> withTarget(ch.uuid) { edit(it, ch.patch) }
            is ExternalChange.SetEnabled -> withTarget(ch.uuid) { setEnabled(it, ch.enabled) }
            is ExternalChange.SkipNext -> withTarget(ch.uuid) { skipNext(it) }
            is ExternalChange.CancelSkip -> withTarget(ch.uuid) { a -> applied(Op.CancelSkip(a.id), a.uuid, a,
                stamp(a.copy(skipOccurrence = 0, skipRingAt = 0)), if (a.skipOccurrence == 0L && a.skipRingAt == 0L) "noop" else "") }
            is ExternalChange.PauseUntil -> withTarget(ch.uuid) { pause(it, ch.until) }
            is ExternalChange.Delete -> withTarget(ch.uuid) { a ->
                guard(guarded(a), guardReason(a), a.uuid, a, null) ?: applied(Op.Delete(a.id), a.uuid, a, null)
            }
        }
    }

    private inline fun withTarget(uuid: String, f: (Alarm) -> ApplyResult): ApplyResult {
        if (!Rules.uuidOk(uuid)) return rejected("bad:uuid")
        val a = d.alarmByUuid(uuid) ?: return rejected("unknown-alarm", Rules.normUuid(uuid))
        return f(a)
    }

    /** Fire-and-forget sources (other apps' SET_ALARM, deep links) get a repaired label, never a refusal (R5a M9). */
    private fun lenientLabel() = by.startsWith("app:") || by == "deeplink"

    private fun add(s0: AlarmSpec): ApplyResult {
        val s = if (lenientLabel()) s0.copy(label = Rules.repairLabel(s0.label)) else s0
        Check.spec(s, d, now, zone)?.let { return rejected(it) }
        if (by != "user") {
            // R5a S10: a uuid deleted recently can't be re-used from outside (it would block the user's Undo of the delete).
            if (s.uuid.isNotEmpty() && Check.deletedRecently(log, Rules.normUuid(s.uuid))) return rejected("bad:uuid-deleted")
            // R5a S6: at most Rules.MAX_ALARMS_PER_SOURCE live alarms per outside source.
            if (d.alarms.count { !it.isTest && it.createdBy == by } >= Rules.MAX_ALARMS_PER_SOURCE) return rejected("limit:alarms")
        }
        val st = d.settings
        val uuid = if (s.uuid.isNotEmpty()) Rules.normUuid(s.uuid) else Check.freshUuid(d, newUuid, "wakelu.external:$now:$rid:${d.nextId}")
        val g = d.groupByUuid(s.groupUuid)
        val maxOrder = d.alarms.filter { !it.isTest }.maxOfOrNull { it.order } ?: -1
        val a = Alarm(
            id = 0, hour = s.hour, minute = s.minute, days = s.days, date = s.date, enabled = s.enabled,
            label = Rules.cleanText(s.label, Rules.LABEL_MAX) ?: "", groupId = g?.id ?: 0L, armedAt = now, series = s.series,
            sound = s.sound ?: st.defaultSound,
            volume = s.volume ?: st.defaultVolume.coerceIn(0, 100),
            vibrate = s.vibrate ?: st.defaultVibrate,
            snoozeMin = s.snoozeMin ?: st.defaultSnoozeMin.coerceIn(0, 60),
            snoozeMax = s.snoozeMax ?: st.defaultSnoozeMax.takeIf { Rules.snoozeMaxOk(it) } ?: 3,
            gradualSec = s.gradualSec ?: st.defaultGradualSec.coerceIn(0, 600),
            order = maxOrder + 1, createdAt = now,
            skipDaysOff = s.skipDaysOff ?: Defaults.skipDaysOffFor(s.days, s.series),
            wakeCheckMin = s.wakeCheckMin, sunriseMin = s.sunriseMin, uuid = uuid,
            createdBy = by, updatedBy = by, updatedAt = now,
        )
        return applied(Op.Create(a, a.groupId), uuid, null, a, if (s.label != s0.label) "label:repaired" else "")
    }

    private fun edit(b: Alarm, p: AlarmPatch): ApplyResult {
        if (p == AlarmPatch()) return rejected("bad:empty-patch", b.uuid, b)
        Check.patch(p, d)?.let { return rejected(it, b.uuid, b) }
        val m = Check.merged(b, p, d)
        Check.mergedProblem(b, m, now, zone)?.let { return rejected(it, b.uuid, b) }
        val after = stamp(m)
        return guard(guarded(b) && Check.riskyEdit(b, m, d), guardReason(b), b.uuid, b, after)
            ?: applied(Op.Update(b.id, after, p), b.uuid, b, after, if (m == b) "noop" else "")
    }

    private fun setEnabled(b: Alarm, on: Boolean): ApplyResult {
        // Like AlarmRepo.setEnabled: switching ON a one-off whose date passed clears the date (next h:mm).
        val stale = on && !b.enabled && Restore.passedOneOff(b, now, zone)
        val after = stamp(b.copy(enabled = on, date = if (stale) null else b.date))
        return guard(!on && b.enabled && guarded(b), guardReason(b), b.uuid, b, after)
            ?: applied(Op.SetEnabled(b.id, on), b.uuid, b, after, if (b.enabled == on) "noop" else "")
    }

    private fun skipNext(b: Alarm): ApplyResult {
        // Days-off-aware engine calls (coordinator, 19:55Z). R5b M2 / coordinator #4 (changed after R5a): a one-off
        // (not HOURLY) = dismissUpcoming of its pending ring; HOURLY one-offs and repeating alarms = skipNextWithState
        // (a one-off HOURLY whose last ring is skipped is then switched off). When the engine refuses because another
        // skip is still active (Engine.canDismissUpcoming false, or skipNext returns the alarm unchanged while it has
        // a skip) -> REJECTED "already-skipping" (cancel that skip first).
        val g = d.groupOf(b)
        val s = d.state(b.id)
        val off = d.daysOff
        val hourly = b.series?.style == com.lulabs.wakelu.v10.old020.engine.Series.HOURLY
        val predicted: Alarm? = if (b.oneOff && !hourly) {
            val r = Engine.pendingRing(b, g, s, zone, off)
            if (r != null && !Engine.canDismissUpcoming(b, g, s, r, now, zone, off)) return rejected("already-skipping", b.uuid, b)
            r?.let { Engine.dismissUpcoming(b, g, s, it, now, zone, off).first }
        } else Engine.skipNextWithState(b, g, s, now, zone, off)?.let { (a2, s2) ->
            if (b.oneOff && a2 != b && Engine.isFinished(a2, g, s2, zone, off)) Engine.onDisabled(a2, s2).first else a2
        }
        predicted ?: return rejected("nothing-to-skip", b.uuid, b)
        if (predicted == b && (b.skipOccurrence != 0L || b.skipRingAt != 0L)) return rejected("already-skipping", b.uuid, b)
        val after = stamp(predicted)
        return guard(guarded(b), guardReason(b), b.uuid, b, after)
            ?: applied(Op.SkipNext(b.id), b.uuid, b, after, if (predicted == b) "noop" else "")
    }

    private fun pause(b: Alarm, until: java.time.LocalDate?): ApplyResult {
        if (until != null) {
            if (!Rules.yearOk(until)) return rejected("bad:until", b.uuid, b)
            if (!until.isAfter(Check.today(now, zone))) return rejected("bad:past-date", b.uuid, b)
        }
        val after = stamp(b.copy(pausedUntil = until))
        return guard(until != null && guarded(b), guardReason(b), b.uuid, b, after)
            ?: applied(Op.Pause(b.id, until), b.uuid, b, after, if (b.pausedUntil == until) "noop" else "")
    }

    // ---- shared with ExternalDaysOff
    internal fun rejectedPub(reason: String) = rejected(reason)
    internal fun guardPub(risky: Boolean, reason: String, r: DayRange): ApplyResult? { range = r; return guard(risky, reason, "", null, null) }
    internal fun appliedPub(op: Op, extra: String, r: DayRange): ApplyResult { range = r; return applied(op, "", null, null, extra) }
    internal fun spanDays(a: java.time.LocalDate, b: java.time.LocalDate) = ChronoUnit.DAYS.between(a, b) + 1
}
