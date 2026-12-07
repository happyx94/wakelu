package com.lulabs.wakelu.data

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.ZoneId

/*
 * 0.2 (lane A, R5b S4): the ONE app-side facade for every SEARCHING Engine call (anything that walks occurrences:
 * pendingRing, nextRing, earliest, ringsBetween, skipNext(WithState), dismissUpcoming, onRingResolved, onWakeConfirmed,
 * isFinished, dayOffSkip). Each takes the StoreData and passes off = d.daysOff — no call site can forget the days-off
 * calendar. Group and state come from [d] too. The record lists every call site (android.md "Engine facade").
 * These may throw like the Engine does; callers keep their own guards (AlarmScheduler *Safe, RepoOps fallbacks).
 * Lane E2's R5b additions (Engine.canDismissUpcoming, the HOURLY real-last-ring helper) are re-pointed here only.
 */
object X02Engine {
    fun pending(d: StoreData, a: Alarm, zone: ZoneId): Ring? =
        Engine.pendingRing(a, d.groupOf(a), d.state(a.id), zone, off = d.daysOff)

    /** [a] as a draft with its own (not stored) state [s]. */
    fun pendingDraft(d: StoreData, a: Alarm, s: AlarmState, zone: ZoneId): Ring? =
        Engine.pendingRing(a, d.groupOf(a), s, zone, off = d.daysOff)

    fun nextAfter(d: StoreData, a: Alarm, s: AlarmState, afterExclusive: Long, zone: ZoneId): Ring? =
        Engine.nextRing(a, d.groupOf(a), s, afterExclusive, zone, off = d.daysOff)

    /** Editor: a draft with an explicit group (the editor's own group choice, maybe not saved yet). */
    fun nextWith(d: StoreData, a: Alarm, g: com.lulabs.wakelu.engine.AlarmGroup?, s: AlarmState, afterExclusive: Long, zone: ZoneId): Ring? =
        Engine.nextRing(a, g, s, afterExclusive, zone, off = d.daysOff)

    fun skipPreviewWith(d: StoreData, a: Alarm, g: com.lulabs.wakelu.engine.AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId): Alarm? =
        Engine.skipNext(a, g, s, now, zone, off = d.daysOff)

    fun earliest(d: StoreData, alarms: List<Alarm>, zone: ZoneId): Ring? =
        Engine.earliest(alarms, d.groups, d.states, zone, off = d.daysOff)

    fun between(d: StoreData, a: Alarm, from: Long, to: Long, zone: ZoneId, limit: Int): List<Ring> =
        Engine.ringsBetween(a, d.groupOf(a), d.state(a.id), from, to, zone, limit, off = d.daysOff)

    fun dayOffSkip(d: StoreData, a: Alarm, s: AlarmState, now: Long, zone: ZoneId): Long? =
        Engine.dayOffSkip(a, d.groupOf(a), s, now, zone, d.daysOff)

    /** What a Skip next would store (prediction for the editor), null = nothing to skip. */
    fun skipPreview(d: StoreData, a: Alarm, now: Long, zone: ZoneId): Alarm? =
        Engine.skipNext(a, d.groupOf(a), d.state(a.id), now, zone, off = d.daysOff)

    fun skipNext(d: StoreData, a: Alarm, now: Long, zone: ZoneId): Pair<Alarm, AlarmState>? =
        Engine.skipNextWithState(a, d.groupOf(a), d.state(a.id), now, zone, off = d.daysOff)

    fun dismissUpcoming(d: StoreData, a: Alarm, ring: Ring, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.dismissUpcoming(a, d.groupOf(a), d.state(a.id), ring, now, zone, off = d.daysOff)

    /** R5b M2: the already-skipped instant that makes a dismiss of [ring] refuse (named in "Already skipping 1:00 AM —
     *  cancel that skip first"), else null. Engine.dismissUpcomingBlocker (HOURLY skipRingAt) plus ruling (5) for a
     *  plain pending skipOccurrence (E2's flagged inherited 0.1 gap: dismissUpcoming would REPLACE it, so the skipped
     *  ring would ring again — a stray ring after the user turned it off). A snooze / wake-check ring is never blocked. */
    fun dismissBlocker(d: StoreData, a: Alarm, ring: Ring, now: Long): Long? {
        Engine.dismissUpcomingBlocker(a, d.state(a.id), ring, now)?.let { return it }
        if (ring.kind != RingKind.MAIN && ring.kind != RingKind.SERIES) return null
        return a.skipOccurrence.takeIf { it > now && it != ring.occurrence }
    }

    fun canDismissUpcoming(d: StoreData, a: Alarm, ring: Ring, now: Long, zone: ZoneId): Boolean =
        Engine.canDismissUpcoming(a, d.groupOf(a), d.state(a.id), ring, now, zone, off = d.daysOff) &&
            dismissBlocker(d, a, ring, now) == null

    /** R5b S2 state-aware transitions (settled watermark: a ring that was already due still rings). */
    fun cancelSkip(d: StoreData, a: Alarm, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.cancelSkip(a, d.groupOf(a), d.state(a.id), now, zone, off = d.daysOff)

    fun pause(d: StoreData, a: Alarm, until: java.time.LocalDate?, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.pause(a, d.groupOf(a), d.state(a.id), until, now, zone, off = d.daysOff)

    /** g = the OLD alarm's group (E2 API note 3). */
    fun edited(d: StoreData, old: Alarm, new: Alarm, s: AlarmState, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.onEdited(old, new, d.groupOf(old), s, now, zone, off = d.daysOff)

    /** [before] = the store as it was BEFORE the calendar change (E2 API note 2 / S2). */
    fun calendarChanged(before: StoreData, a: Alarm, s: AlarmState, now: Long, zone: ZoneId): AlarmState =
        Engine.onCalendarChanged(a, before.groupOf(a), s, now, zone, offBefore = before.daysOff)

    /** R5b M2: a one-off HOURLY "Skip next" passes over ONE ring (skipNextWithState), never dismissUpcoming. */
    fun isHourlyOneOff(a: Alarm): Boolean = a.oneOff && a.series?.style == Series.HOURLY

    fun resolved(d: StoreData, a: Alarm, s: AlarmState, ring: Ring, outcome: RingOutcome, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.onRingResolved(a, d.groupOf(a), s, ring, outcome, now, zone, d.daysOff)

    /** [forRingAt] = the wakeRingAt the prompt was shown for (R5b N2: a stale "I'm up" is ignored). */
    fun wakeConfirmed(d: StoreData, a: Alarm, s: AlarmState, now: Long, zone: ZoneId, forRingAt: Long? = null): Pair<Alarm, AlarmState> =
        Engine.onWakeConfirmed(a, s, now, zone, off = d.daysOff, forRingAt = forRingAt)

    /** 0.2 (lane L0-E, the 0.1.1 A4 gap): the alarm's group was switched back on — Engine.onGroupEnabled (= onResumed,
     *  then a one-off that already rang in this arming and has nothing left to ring is switched off). */
    fun groupEnabled(d: StoreData, a: Alarm, s: AlarmState, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> =
        Engine.onGroupEnabled(a, d.groupOf(a), s, now, zone, d.daysOff)

    fun finished(d: StoreData, a: Alarm, zone: ZoneId): Boolean =
        Engine.isFinished(a, d.groupOf(a), d.state(a.id), zone, off = d.daysOff)

    /** R5b S3: the night's real last ring of an HOURLY series (Engine.seriesRings: absolute offsets, DST-correct). */
    @Suppress("UNUSED_PARAMETER")
    fun hourlyLastRing(d: StoreData, a: Alarm, first: Ring, zone: ZoneId): Long? {
        val s = a.series ?: return null
        if (s.style != Series.HOURLY) return null
        return Engine.seriesRings(a, first.occurrence).lastOrNull()
    }
}
