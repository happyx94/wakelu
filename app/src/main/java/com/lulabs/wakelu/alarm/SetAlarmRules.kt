package com.lulabs.wakelu.alarm

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.kit.DisplayRules
import java.time.ZoneId

/*
 * Wakelu 0.1.1 (lane A2, R1 N4): PURE rules behind another app's SET_ALARM (java.time + engine only, no android.*),
 * JVM-tested in App2Test.kt. AlarmIntentActivity + AlarmRepo.makeRing call these.
 *
 * 0.1.0 bug: a SET_ALARM identical to an existing paused or skipped alarm replied "set" but the alarm stayed paused /
 * skipped. Now "set" is true: the matched alarm is switched on, un-paused and un-skipped through the engine's
 * state-aware transitions (pause / skip clearing only move the watermark forward to now, so nothing that passed rings
 * late; a switch-on is a FRESH ARMING since 1.0 FXF F1: watermark = now, so it rings at the next h:mm after now).
 */
object SetAlarmRules {
    /**
     * The existing alarm a SET_ALARM (h:mm, [days], [label]) means, or null = make a new one. Same h:mm, days and label,
     * not a test alarm, and it must be able to ring once "set":
     *  - not in a switched-off group (switching the group on would change other alarms; a new ungrouped alarm is made);
     *  - a one-off set for a date AFTER the next h:mm isn't "the next h:mm" (a new alarm is made). A date that IS the
     *    next h:mm (later today / tomorrow) matches (R3 S2: 0.1.0 matched it; a second alarm would ring twice), and a
     *    used, past date is fine — it is cleared by [madeToRing];
     *  - not in [busy] (R3 M1/S1, see [busyOneOff]): a one-off that is ringing now or whose pending ring belongs to an
     *    occurrence that already came (snooze / series) would resolve that ring on top of the "set" and switch off.
     */
    fun match(alarms: List<Alarm>, groups: List<AlarmGroup>, hour: Int, minute: Int, days: Int, label: String,
              nowMs: Long, zone: ZoneId, busy: Set<Long> = emptySet()): Alarm? = alarms.firstOrNull { a ->
        !a.isTest && a.hour == hour && a.minute == minute && a.days == days && a.label == label &&
            a.id !in busy &&
            groups.firstOrNull { it.id == a.groupId }?.enabled != false &&
            (a.days != 0 || a.date == null || !DisplayRules.dateAhead(a.date, a.hour, a.minute, nowMs, zone) ||
                a.date == DisplayRules.dayIfSwitchedOn(a.hour, a.minute, nowMs, zone))
    }

    /** A one-off a SET_ALARM must not take over (R3 M1/S1): [ringing] now (in StoreData.active), or its [pending] ring
     *  is not its own main ring still ahead (a snooze, a series ring, or a due ring of an occurrence that already
     *  came). Making it "set" would end with that ring's resolve switching it off, so the requested ring never comes;
     *  a new alarm is made instead (the pending snooze / ring is kept). Repeating alarms are never busy (their next
     *  day's ring is unaffected by resolving today's). */
    fun busyOneOff(a: Alarm, ringing: Boolean, pending: Ring?, nowMs: Long): Boolean =
        a.days == 0 && (ringing || (pending != null && (pending.kind != RingKind.MAIN || pending.at <= nowMs)))

    /** vc8 (lane A4, R5-N3): the ids among [alarms] that are [busyOneOff], with [ringing] = ids in StoreData.active.
     *  [pending] (the alarm's pending ring) is asked for ONE-OFFS ONLY — a repeating alarm is never busy, so its
     *  schedule isn't computed (vc7 computed it for every alarm before busyOneOff's days check). */
    fun busyIds(alarms: List<Alarm>, ringing: Set<Long>, nowMs: Long, pending: (Alarm) -> Ring?): Set<Long> =
        alarms.filter { it.days == 0 && (it.id in ringing || busyOneOff(it, false, pending(it), nowMs)) }.mapTo(HashSet()) { it.id }

    /** A one-off whose set date can no longer ring (that date's h:mm is not after [nowMs]). Switching it on clears the
     *  date so it rings at the next h:mm, as the editor already does for such an alarm (EditLogic.normalizeLoaded). */
    fun staleDate(a: Alarm, nowMs: Long, zone: ZoneId): Boolean =
        a.days == 0 && a.date != null && !DisplayRules.dateAhead(a.date, a.hour, a.minute, nowMs, zone)

    /**
     * [a]/[s] after "set" from another app: switched on (Engine.onEnabled) when it is off, or when it is a one-off with
     * nothing pending ([hasPendingRing] false: finished / paused-over) — then it rings at the next h:mm, and a stale set
     * date is cleared first; a pending snooze is never dropped. Then pause cleared (Engine.pause(.., null, now)) and skip
     * cleared (Engine.cancelSkip(.., now)). An Engine failure falls back to the same field change (RepoOps' fallbacks):
     * watermark = now for the switch-on (1.0 FXF F1: a FRESH ARMING, Engine.rearmed), max(watermark, now) for pause /
     * skip clearing. The watermark never moves back EXCEPT at a fresh arming.
     */
    fun madeToRing(a0: Alarm, s0: AlarmState, hasPendingRing: Boolean, nowMs: Long, zone: ZoneId): Pair<Alarm, AlarmState> {
        var a = a0
        var s = s0
        val oneOffIdle = a.days == 0 && !hasPendingRing
        if (!a.enabled || oneOffIdle) {
            val base = if (oneOffIdle && staleDate(a, nowMs, zone)) a.copy(date = null) else a
            val p = try { Engine.onEnabled(base, s, nowMs) } catch (t: Throwable) {
                base.copy(enabled = true, armedAt = nowMs) to s.copy(watermark = nowMs, snoozeUntil = 0L,
                    snoozeCount = 0, snoozeOccurrence = 0L, seriesStopOccurrence = 0L)
            }
            a = p.first; s = p.second
        }
        if (a.pausedUntil != null) {
            val p = try { Engine.pause(a, s, null, nowMs) } catch (t: Throwable) { a.copy(pausedUntil = null) to s.copy(watermark = maxOf(s.watermark, nowMs)) }
            a = p.first; s = p.second
        }
        if (a.skipOccurrence != 0L) {
            val p = try { Engine.cancelSkip(a, s, nowMs) } catch (t: Throwable) { a.copy(skipOccurrence = 0L) to s.copy(watermark = maxOf(s.watermark, nowMs)) }
            a = p.first; s = p.second
        }
        return a to s
    }
}
