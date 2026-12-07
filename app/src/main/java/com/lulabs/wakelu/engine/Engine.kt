package com.lulabs.wakelu.engine

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.zone.ZoneOffsetTransition

/*
 * Wakelu scheduling engine: the single source of truth for "when does each alarm ring next".
 * PURE KOTLIN (java.time only). CONTRACT FILE: the coordinator froze every public signature below; the engine lanes
 * implement the bodies and may ADD functions / trailing parameters with defaults, but must not rename/remove/change
 * the meaning of these. Every function is pure: it never reads the clock (callers pass `now`) or the default zone
 * (callers pass `zone`) or the days-off calendar (callers pass `off`).
 *
 * Lane A notes (0.1; full semantics: engine.md):
 *  - "stale skip" = skipOccurrence + series span <= t (a skip also covers its occurrence's series rings);
 *  - a pause is judged by the local date (in the zone passed in) of the occurrence instant;
 *  - anything that can re-admit already-passed candidates must also advance the watermark to now: use the
 *    state-aware overloads cancelSkip(a, s, now), pause(a, s, until, now) and pruneStale(a, s, now, zone)
 *    (or call onResumed(s, now) yourself), otherwise a passed occurrence comes back as a due (late/missed) ring.
 *
 * Lane E notes (0.2; full record: engine.md; spec: SPEC_0.2.md §8):
 *  - DAYS OFF: every function that searches occurrences takes a trailing `off: DaysOff = DaysOff.NONE`. With NONE (or
 *    an alarm whose skipDaysOff is false) everything behaves exactly as 0.1. An occurrence O is EXCLUDED (the whole
 *    occurrence, its series rings included) when O == skipOccurrence, or it is paused, or
 *    `a.skipDaysOff && off.isOff(local date of O in zone)` for a REPEATING alarm (R5b M3: a one-off never skips days
 *    off). The local date is that of the occurrence instant (its
 *    first ring), so an overnight series that runs into a holiday still rings in full, and one that starts on a day
 *    off is skipped in full. A pending snooze ring and a pending wake-up-check ring are NEVER affected by skips,
 *    pauses or days off. Whenever the calendar changes, call the state-aware [onCalendarChanged] for every alarm.
 *  - SERIES CLAMP: count = min(count, Series.MAX_SPAN_MIN / intervalMin) for both styles (REPEAT and HOURLY); series
 *    rings stay at absolute minute offsets from the occurrence (a DST change never moves, adds or drops one).
 *  - HOURLY / skipRingAt: a MAIN or SERIES ring whose instant == a.skipRingAt is passed over (the occurrence's other
 *    rings stay). Skip next and "Dismiss now" on an HOURLY alarm skip ONE ring; see [skipNext], [dismissUpcoming].
 *  - WAKE-UP CHECK: see [WAKE_WINDOW_MS], [onRingResolved], [wakePrompt], [onWakeConfirmed]. A pending check is the
 *    pair AlarmState.wakePromptAt / wakeRingAt; it is a WAKE_CHECK ring candidate (index -2) at wakeRingAt.
 *  - SUNRISE: [sunriseStart].
 *  - R5b fixes (record: engine.md "R5b fixes"): a MAIN/SERIES ring starts a fresh wake-up when it
 *    FIRES ([onRingFired]: check chain; snooze budget for MAIN + HOURLY feeds); one-offs never skip days off;
 *    [dismissUpcoming] refuses a 2nd one-ring skip ([canDismissUpcoming]); "Turn off the rest" on a WAKE_CHECK ring =
 *    Dismiss; state-aware [onCalendarChanged] / [onEdited] / [cancelSkip] / [pause] overloads never drop a
 *    due-but-unfired ring (PREFERRED for the Android layer); a pause clears a pending check; [seriesRings] (DST nights).
 *  - N3: when a new ring supersedes one that is still ringing, resolve the old ring FIRST, then [onRingFired] the new
 *    one (that order clears the check the old ring's DISMISS just started).
 *  - Zone hop (0.2.0 lane EZ, replaces the 0.2 "N6" limitation; QA E7/E8): a time-zone change is a wall-clock jump.
 *    The Android layer calls [onZoneChanged] for every alarm BEFORE its due pass: skipOccurrence / skipRingAt /
 *    seriesStopOccurrence keep pointing at the same wall-clock ring, the watermark (and a dateless one-off's armedAt)
 *    move only earlier on a forward hop, so jumped-over rings ring late or are Missed instead of moving silently.
 *    Fix lane F9 (review R5-delta3; record fix-F9.md): a pending snooze / wake-up check keeps the
 *    watermark (it rings at its own instant, never wiped by a Missed twin); an unpinned dateless one-off follows the
 *    wall clock it was armed at in BOTH directions; a wall time in a spring-forward gap of the new zone maps to the
 *    transition (the gap ring stays due), never later. Fix lane F10 (review R5-delta4; record
 *    fix-F10.md): a MISSED ring no longer clears a snooze pending at a LATER instant ([onRingResolved]).
 *    Fix lane F12 (record fix-F12.md): nor a wake-up check pending at a later instant (unless the
 *    MISSED ring is that check's own re-ring), and a MISSED ring that keeps a snooze / check leaves the kept chain's
 *    occurrence and counters alone (it never rang: no fresh wake-up).
 */
object Engine {
    const val MINUTE = 60_000L

    /** A ring that fires up to this late is "on time" (no late note). */
    const val ON_TIME_SLACK_MS = 2 * MINUTE

    /** A due ring found later than this after its instant (phone off, process frozen) is not rung: it becomes Missed. */
    const val LATE_RING_WINDOW_MS = 30 * MINUTE

    /** 0.2 wake-up check: how long the "Still up?" prompt waits for "I'm up" before the alarm rings again
     *  (wakeRingAt = wakePromptAt + WAKE_WINDOW_MS). */
    const val WAKE_WINDOW_MS = 2 * MINUTE

    /** 0.2 wake-up check: at most this many checks in a row for one wake-up (see [onRingResolved] for the count rule). */
    const val WAKE_MAX_CHECKS = 3

    enum class Due { ON_TIME, LATE, MISSED }

    /** Instant of local [date] at [hour]:[minute] in [zone]. DST gap -> the transition instant (first valid instant
     *  after the gap); DST overlap -> the earlier instant. */
    fun instantFor(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): Long = Sched.instantFor(date, hour, minute, zone)

    /** First base occurrence strictly after [afterExclusive] (ignores enabled, group, skip, pause, days off, series,
     *  snooze, wake check). null when there is none (a one-off whose occurrence is not after [afterExclusive]). */
    fun nextOccurrence(a: Alarm, afterExclusive: Long, zone: ZoneId): Long? {
        if (a.repeating) return Sched.nextRepeating(a, afterExclusive, zone, skipPaused = false)
        val o = Sched.oneOffOccurrence(a, zone)
        return if (o > afterExclusive) o else null
    }

    /** The next ring strictly after [afterExclusive], honoring enabled, group (null or enabled), skipOccurrence,
     *  pausedUntil, series (clamped), seriesStopOccurrence, a pending snooze (snoozeUntil > afterExclusive) and
     *  (0.2) days off ([off], when a.skipDaysOff), skipRingAt and a pending wake-up check (wakeRingAt >
     *  afterExclusive -> Ring(kind = WAKE_CHECK, at = wakeRingAt, occurrence = wakeOccurrence, index = -2)).
     *  Same-instant tie order: MAIN/SERIES, then SNOOZE, then WAKE_CHECK — one ring, which consumes the others when it
     *  fires ([onRingFired]). (0.2) A MAIN ring also wins over another occurrence's SERIES ring at the same instant
     *  (only on a 23-hour DST day with a 23-hour span); otherwise the earlier occurrence's ring. null = none. */
    fun nextRing(a: Alarm, g: AlarmGroup?, s: AlarmState, afterExclusive: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Ring? =
        Sched.nextRing(a, g, s, afterExclusive, zone, off)

    /** The ring to arm for this alarm: [nextRing] after the watermark. Its instant may be <= now (due / late / missed). */
    fun pendingRing(a: Alarm, g: AlarmGroup?, s: AlarmState, zone: ZoneId, off: DaysOff = DaysOff.NONE): Ring? =
        nextRing(a, g, s, s.watermark, zone, off)

    /** Rings in (fromExclusive, toInclusive], ascending, at most [limit], assuming the user does nothing (no snoozes,
     *  no new wake-up checks; an already pending snooze / check ring is listed once). */
    fun ringsBetween(
        a: Alarm, g: AlarmGroup?, s: AlarmState, fromExclusive: Long, toInclusive: Long, zone: ZoneId, limit: Int,
        off: DaysOff = DaysOff.NONE,
    ): List<Ring> {
        val out = ArrayList<Ring>()
        var st = s
        var cur = fromExclusive
        while (out.size < limit) {
            val r = Sched.nextRing(a, g, st, cur, zone, off) ?: break
            if (r.at > toInclusive) break
            out += r
            st = onRingFired(a, st, r) // consumes a pending snooze / check, pins a one-off, like the real ring would
            cur = r.at
        }
        return out
    }

    /** Earliest [pendingRing] over all alarms (ties: lower alarm id first). [states] missing an id = AlarmState(id). */
    fun earliest(
        alarms: List<Alarm>, groups: List<AlarmGroup>, states: Map<Long, AlarmState>, zone: ZoneId,
        off: DaysOff = DaysOff.NONE,
    ): Ring? {
        var best: Ring? = null
        for (a in alarms) {
            val g = if (a.groupId != 0L) groups.firstOrNull { it.id == a.groupId } else null
            val s = states[a.id] ?: AlarmState(a.id)
            val r = pendingRing(a, g, s, zone, off) ?: continue
            val b = best
            if (b == null || r.at < b.at || (r.at == b.at && r.alarmId < b.alarmId)) best = r
        }
        return best
    }

    fun classify(ring: Ring, now: Long): Due {
        val late = now - ring.at
        return when {
            late <= ON_TIME_SLACK_MS -> Due.ON_TIME
            late <= LATE_RING_WINDOW_MS -> Due.LATE
            else -> Due.MISSED
        }
    }

    // ---------------------------------------------------------------- 0.2 days off / sunrise / wake prompt (queries)

    /** 0.2 "Skips Thu · day off" note: the first base occurrence O strictly after max(now, watermark) and strictly
     *  before the next MAIN/SERIES ring after the watermark (R5b N7: a pending snooze / wake-up-check ring no longer
     *  hides the note; no limit when there is no such ring) that is excluded ONLY by the day off — i.e.
     *  a.skipDaysOff, off.isOff(local date of O), O != skipOccurrence and O not paused (a skipRingAt on O's main ring
     *  doesn't matter). null when the alarm or its group is off, the alarm doesn't skip days off, it is a ONE-OFF
     *  (R5b M3: one-offs never skip days off), or there is no such occurrence (searched up to Sched.MAX_SCAN_DAYS
     *  local dates). The row/widget shows [pendingRing] as the next ring and this date as the note. Pure; changes
     *  nothing. */
    fun dayOffSkip(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff): Long? {
        if (!a.enabled || (g != null && !g.enabled) || !a.skipDaysOff || a.oneOff || off === DaysOff.NONE) return null
        val t = maxOf(now, s.watermark)
        val limit = Sched.nextBaseRing(a, s, s.watermark, zone, off)?.at ?: Long.MAX_VALUE
        fun onlyDayOff(o: Long) = o > t && o < limit && o != a.skipOccurrence && !Sched.paused(a, o, zone) &&
            Sched.dayOff(a, o, zone, off)
        var d = Sched.localDate(t, zone).minusDays(1)
        val p = a.pausedUntil
        if (p != null && p.minusDays(1) > d) d = p.minusDays(1) // paused occurrences never count
        for (n in 0..Sched.MAX_SCAN_DAYS) {
            if (Days.has(a.days, d.dayOfWeek)) {
                val o = Sched.instantFor(d, a.hour, a.minute, zone)
                if (o >= limit) return null
                if (onlyDayOff(o)) return o
            }
            d = d.plusDays(1)
        }
        return null
    }

    /** 0.2 Sunrise: when the Sunrise screen starts for [ring] = ring.at − sunriseMin minutes, for a MAIN ring of an
     *  alarm with sunriseMin > 0; null otherwise (SERIES / SNOOZE / WAKE_CHECK rings never get a sunrise). Pure; never
     *  changes a ring. The sound still starts at ring.at. The result may be <= now (a ring armed late): the Android
     *  layer then starts the sunrise at once (or skips it when ring.at is already due). */
    fun sunriseStart(a: Alarm, ring: Ring): Long? =
        if (ring.kind == RingKind.MAIN && a.sunriseMin > 0) ring.at - a.sunriseMin * MINUTE else null

    /** 0.2 (R5b S3): every scheduled MAIN/SERIES ring instant of [occurrence], ascending: occurrence + i * interval
     *  minutes for i = 0..count (count clamped like every search). Series rings keep ABSOLUTE spacing, so on a DST
     *  night the wall-clock times shift (LA one-off 22:00 every 3 h x3: 2027-03-13 -> 22:00, 01:00 PST, 05:00, 08:00
     *  PDT; 2026-10-31 -> 22:00, 01:00 PDT, 03:00, 06:00 PST); none is lost or doubled. Rows / widgets / the editor
     *  must show `seriesRings(a, o).last()` as the night's real last ring ("until …") instead of computing it from
     *  wall-clock hours. Pure; ignores skips, stops, days off and state (it is the plan, not what will ring). */
    fun seriesRings(a: Alarm, occurrence: Long): List<Long> {
        val ser = Sched.validSeries(a) ?: return listOf(occurrence)
        return (0..ser.count).map { occurrence + it * ser.intervalMin * MINUTE }
    }

    /** 0.2 wake-up check: when to show the "Still up?" prompt = wakePromptAt, while a check is pending and could ring
     *  (wakeRingAt > watermark, alarm on, group null or on); else null. May be <= now (show it at once). The re-ring
     *  itself is the WAKE_CHECK ring [pendingRing] returns at wakeRingAt (arm it like any ring). */
    fun wakePrompt(a: Alarm, g: AlarmGroup?, s: AlarmState): Long? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        if (s.wakePromptAt == 0L || s.wakeRingAt == 0L || s.wakeRingAt <= s.watermark) return null
        return s.wakePromptAt
    }

    // ---------------------------------------------------------------- transitions (pure; return the new values)

    /** A brand-new alarm saved at [now]: armedAt = now, watermark = now (nothing before now rings). */
    fun onCreated(a: Alarm, now: Long): Pair<Alarm, AlarmState> =
        a.copy(armedAt = now) to AlarmState(alarmId = a.id, watermark = now)

    /** Switched on: enabled = true, armedAt = now, watermark = now (1.0 FXF F1: a FRESH ARMING, see [rearmed]), snooze +
     *  series-stop + (0.2) the wake-up check and its counters cleared, a stale skip (occurrence + span <= now) and (0.2)
     *  a stale skipRingAt (<= now) cleared; an active skip / skipRingAt is kept. */
    fun onEnabled(a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> {
        val skip = if (skipStale(a, now)) 0L else a.skipOccurrence
        val ringSkip = if (a.skipRingAt <= now) 0L else a.skipRingAt
        return a.copy(enabled = true, armedAt = now, skipOccurrence = skip, skipRingAt = ringSkip) to rearmed(s, now)
    }

    /** Switched off: enabled = false, pending snooze cleared, skip + (0.2) skipRingAt cleared, (0.2) a pending wake-up
     *  check cleared (cancel its prompt + re-ring in AlarmManager, remove the notification). */
    fun onDisabled(a: Alarm, s: AlarmState): Pair<Alarm, AlarmState> =
        a.copy(enabled = false, skipOccurrence = 0L, skipRingAt = 0L) to clearWake(s.copy(snoozeUntil = 0L))

    /** Edited. If any timing field changed (hour, minute, days, date, series incl. its style, enabled false->true):
     *  armedAt = now, watermark = now (1.0 FXF F1: a FRESH ARMING, see [rearmed]), skip/skipRingAt/snooze/series-stop
     *  and the wake-up check cleared. Otherwise (label, sound, volume, ...) state is kept as is. The returned alarm is
     *  [new] with those adjustments.
     *  Lane A additions: enabled true->false behaves like [onDisabled]; a change of groupId, pausedUntil or
     *  skipOccurrence only advances the watermark to now (so passed candidates never come back as due rings).
     *  Lane E (0.2) additions: a change of skipRingAt or skipDaysOff also only advances the watermark to now (turning
     *  "skip days off" off never rings today's skipped occurrence late); a change of groupId, or wakeCheckMin set to 0,
     *  clears a pending wake-up check (moving it to another group / turning the check off must not leave a stray
     *  re-ring); R5b N1: so does a newly set pausedUntil (a pause clears a pending check). CAUTION (R5b S2): this
     *  form moves the watermark to now even past a due-but-unfired ring; prefer the 7-argument overload. */
    fun onEdited(old: Alarm, new: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> =
        edited(old, new, s, now) { onResumed(it, now) }

    /** 0.2 (R5b S2, PREFERRED — the Android layer should call this one): [onEdited] that never silently drops a
     *  due-but-unfired ring. Where the 4-argument form moves the watermark to now (groupId / pausedUntil /
     *  skipOccurrence / skipRingAt / skipDaysOff changes), this one settles it instead: watermark = max(watermark,
     *  now) but never at/after the ring that was already due (<= now) under the OLD definition [old] (with the old
     *  alarm's group [g] and the calendar [off]) — that ring still rings (or is classified LATE / MISSED) if the new
     *  definition still has it; a passed ring the edit newly admits before it is never rung late. Timing edits and
     *  enabled changes behave exactly like the 4-argument form. Edge (documented): when a ring was already due, a
     *  ring the edit newly admits between that ring and now can still ring (late) after it. */
    fun onEdited(
        old: Alarm, new: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE,
    ): Pair<Alarm, AlarmState> = edited(old, new, s, now) { settled(it, pendingRing(old, g, s, zone, off), now) }

    private inline fun edited(old: Alarm, new: Alarm, s: AlarmState, now: Long, advance: (AlarmState) -> AlarmState): Pair<Alarm, AlarmState> {
        val timing = old.hour != new.hour || old.minute != new.minute || old.days != new.days ||
            old.date != new.date || old.series != new.series || (!old.enabled && new.enabled)
        if (timing) return new.copy(armedAt = now, skipOccurrence = 0L, skipRingAt = 0L) to rearmed(s, now)
        if (old.enabled && !new.enabled) return onDisabled(new, s)
        var st = s
        // R5b N1 (ruling): a pause clears a pending check, like moving the alarm to another group or turning it off.
        val paused = new.pausedUntil != null && old.pausedUntil != new.pausedUntil
        if (old.groupId != new.groupId || (old.wakeCheckMin > 0 && new.wakeCheckMin <= 0) || paused) st = clearWake(st)
        if (old.groupId != new.groupId || old.pausedUntil != new.pausedUntil || old.skipOccurrence != new.skipOccurrence ||
            old.skipRingAt != new.skipRingAt || old.skipDaysOff != new.skipDaysOff
        ) {
            st = advance(st)
        }
        return new to st
    }

    /** A group was switched on at [now] (or a paused alarm resumed): rings that fell while it was off never ring late. */
    fun onResumed(s: AlarmState, now: Long): AlarmState = s.copy(watermark = maxOf(s.watermark, now))

    /** 0.2 (lane E, superseded after R5b S2): = [onResumed] (watermark = max(watermark, now)). UNSAFE when a ring is
     *  due but not yet fired (e.g. 07:00:20, the 07:00 ring not yet delivered): that ring is dropped silently. Kept
     *  only for source compatibility; the Android layer must call the state-aware overload. */
    @Deprecated("R5b S2: drops a due-but-unfired ring; use onCalendarChanged(a, g, s, now, zone, offBefore)")
    fun onCalendarChanged(s: AlarmState, now: Long): AlarmState = onResumed(s, now)

    /** 0.2 (R5b S2): the days-off calendar changed (US-holiday switch / checklist, a vacation range, a "work this day
     *  anyway" override, a restore). Call it for EVERY alarm, then re-arm. [offBefore] = the calendar as it was
     *  BEFORE the change (take a snapshot first). watermark = max(watermark, now), but never at/after a ring that was
     *  already due (<= now) under [offBefore]: that ring is never silently dropped — after the call [pendingRing]
     *  (with the NEW calendar) still returns it (ring it / classify it), unless the new calendar now excludes it (the user
     *  just marked that day off). A passed occurrence the change newly admits (un-marking a day that already started)
     *  never rings late. Also the daily housekeeping settle (see Sched.MAX_SCAN_DAYS). Same result as the old
     *  overload whenever no ring is due. */
    fun onCalendarChanged(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, offBefore: DaysOff): AlarmState =
        settled(s, pendingRing(a, g, s, zone, offBefore), now)

    /** 0.2: the alarm's group was switched OFF: clears a pending wake-up check (cancel prompt + re-ring). A pending
     *  snooze is kept (0.1 behaviour: it is only suppressed while the group is off). Call it for every alarm of the
     *  group; switching the group back on still uses [onResumed]. */
    fun onGroupDisabled(s: AlarmState): AlarmState = clearWake(s)

    /** 0.2 (lane L0-E, the 0.1.1 lane A4 gap): the alarm's group was switched back ON at [now] — call it for every alarm
     *  of the group instead of [onResumed]. State = [onResumed] (rings that fell while it was off never ring late). Then
     *  a ONE-OFF that already rang in its current arming (PINNED: state.snoozeOccurrence != 0 — e.g. it was snoozed
     *  when the group went off and the snooze passed while it was off, or its pending wake-up check was cleared by
     *  [onGroupDisabled], or its remaining series rings passed) and has nothing left to ring after the watermark
     *  (group ignored, like [isFinished]) is switched off (enabled = false), as if its snooze had been dismissed — the
     *  end state vc8 R5-N1 gives a one-off that was RINGING when the group went off. Never switched off: a one-off with a
     *  ring still ahead (a snooze that hasn't passed, a later feed), and a one-off that never rang in this arming
     *  (unpinned: the Android layer keeps 0.1.1 R3-S3, re-arming it at the next h:mm). Repeating alarms, alarms that
     *  are off: = [onResumed]. [g] is accepted for a uniform call site (today's rule doesn't depend on it). Pure. */
    @Suppress("UNUSED_PARAMETER")
    fun onGroupEnabled(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Pair<Alarm, AlarmState> {
        val st = onResumed(s, now)
        if (!a.oneOff || !a.enabled || st.snoozeOccurrence == 0L) return a to st // L0E-MUT-GROUPON
        return switchOffIfDone(a, st, zone, st.watermark, off) to st
    }

    /** A FRESH ARMING (timing edit, switch on): the alarm rings at the first time after [now] its definition gives,
     *  exactly like a new alarm ([onCreated]): watermark = now. 1.0 FXF F1 (QE-V RC2): this used to be
     *  max(watermark, now); after a clock change had left the watermark in the future (TIME_SET forward, then back:
     *  [onClockChanged] only moves it forward) an edit to a time before that stale watermark armed nothing (editor "Alarm
     *  in 3 minutes", card ON, rearm next=none, no ring, no Missed notice). The watermark only moves forward EXCEPT here.
     *  No occurrence rings twice because of it: a timing edit changes the time, a switch-on follows a switch-off, and a
     *  ring that already fired is <= now on the corrected clock (after a backward jump a wall time that rang on the
     *  jumped clock can ring again after a fresh arming, like a new alarm saved now). */
    private fun rearmed(s: AlarmState, now: Long): AlarmState = s.copy(
        watermark = now, snoozeUntil = 0L, snoozeCount = 0,
        snoozeOccurrence = 0L, seriesStopOccurrence = 0L,
        wakePromptAt = 0L, wakeRingAt = 0L, wakeOccurrence = 0L, wakeCount = 0,
    )

    /** Pending wake-up check cleared; wakeOccurrence / wakeCount (the chain's count) kept. */
    private fun clearWake(s: AlarmState): AlarmState =
        if (s.wakePromptAt == 0L && s.wakeRingAt == 0L) s else s.copy(wakePromptAt = 0L, wakeRingAt = 0L)

    private fun skipStale(a: Alarm, t: Long): Boolean = a.skipOccurrence != 0L && a.skipOccurrence + Sched.span(a) <= t

    /** A skip that still matters after [t]: skipOccurrence not stale, or (0.2) skipRingAt > t. */
    private fun skipActive(a: Alarm, t: Long): Boolean =
        (a.skipOccurrence != 0L && !skipStale(a, t)) || (a.skipRingAt != 0L && a.skipRingAt > t)

    /** Skip next: skipOccurrence = the next base occurrence after max(now, watermark) that would otherwise ring
     *  (not paused, (0.2) not on a day off). Returns null when nothing would ring (off, group off, finished). For a
     *  one-off this is the same as switching it off; callers use [dismissUpcoming] for one-offs.
     *  Lane A: a skip that is still active (not stale) is kept: the alarm is returned unchanged (UI offers cancel).
     *  Lane E (0.2): an active skip = a not-stale skipOccurrence OR a skipRingAt > max(now, watermark). An HOURLY
     *  alarm skips ONE ring instead: skipRingAt = its next MAIN/SERIES ring after max(now, watermark) that would
     *  actually ring (exclusions, days off, series stop honored; a pending snooze / wake-up check ignored). A one-off
     *  HOURLY whose remaining rings are all skipped is then finished ([isFinished]). */
    fun skipNext(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Alarm? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        val t = maxOf(now, s.watermark)
        if (skipActive(a, t)) return a
        if (Sched.hourly(a)) {
            val r = Sched.nextBaseRing(a, s, t, zone, off) ?: return null
            return a.copy(skipRingAt = r.at)
        }
        val o = if (a.repeating) {
            Sched.nextRepeating(a, t, zone, skipPaused = true, off = off)
        } else {
            Sched.oneOffOccurrence(a, s, zone).takeIf { it > t && !Sched.paused(a, it, zone) && !Sched.dayOff(a, it, zone, off) }
        }
        return o?.let { a.copy(skipOccurrence = it) }
    }

    /** Lane A (recommended): [skipNext] plus watermark = max(watermark, now) (kept before a ring that is already due).
     *  CAUTION for the frozen [skipNext]: replacing a skip whose occurrence has passed while the watermark is still
     *  before it makes that occurrence a due (late/missed) ring again; this overload can't. null = nothing to skip.
     *  R5b M2: one-off HOURLY "Skip next" must use this (not [dismissUpcoming]); it refuses a 2nd skip while one is
     *  active (returns the alarm unchanged). If the result [isFinished] (the last feed was skipped), the Android
     *  layer switches it off with [onDisabled] — the same end state [dismissUpcoming] gives. */
    fun skipNextWithState(
        a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE,
    ): Pair<Alarm, AlarmState>? {
        val n = skipNext(a, g, s, now, zone, off) ?: return null
        return n to settled(s, pendingRing(a, g, s, zone, off), now)
    }

    /** watermark = max(watermark, now), but never at/after [due] when that ring is already due (<= now). */
    private fun settled(s: AlarmState, due: Ring?, now: Long): AlarmState {
        val to = if (due != null && due.at <= now) due.at - 1 else now
        return if (to > s.watermark) s.copy(watermark = to) else s
    }

    /** Clears skipOccurrence and (0.2) skipRingAt. */
    fun cancelSkip(a: Alarm): Alarm = a.copy(skipOccurrence = 0L, skipRingAt = 0L)

    /** Lane A (recommended): [cancelSkip] plus watermark = max(watermark, now), so an occurrence that passed while it
     *  was skipped never comes back as a due ring. */
    fun cancelSkip(a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> = cancelSkip(a) to onResumed(s, now)

    /** 0.2 (R5b S2, PREFERRED): [cancelSkip] that never silently drops a due-but-unfired ring: watermark settled like
     *  [onCalendarChanged] (never at/after the ring that was due under the skip-bearing alarm [a]). */
    fun cancelSkip(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Pair<Alarm, AlarmState> =
        cancelSkip(a) to settled(s, pendingRing(a, g, s, zone, off), now)

    /** Pause until [until] (resumes on that local date). null = resume now. */
    fun pause(a: Alarm, until: LocalDate?): Alarm = a.copy(pausedUntil = until)

    /** Lane A (recommended): [pause] plus watermark = max(watermark, now) (resuming never rings paused-over
     *  occurrences late). R5b N1 (ruling): a pause (until != null) also clears a pending wake-up check (cancel its
     *  prompt + re-ring); a resume (null) keeps one. A pending snooze is kept (0.1). */
    fun pause(a: Alarm, s: AlarmState, until: LocalDate?, now: Long): Pair<Alarm, AlarmState> =
        pause(a, until) to onResumed(if (until != null) clearWake(s) else s, now)

    /** 0.2 (R5b S2, PREFERRED): the state-aware [pause] whose watermark is settled (never at/after the ring that was
     *  already due under the un-paused alarm [a]: if the new pause still lets it ring, it rings). */
    fun pause(
        a: Alarm, g: AlarmGroup?, s: AlarmState, until: LocalDate?, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE,
    ): Pair<Alarm, AlarmState> =
        pause(a, until) to settled(if (until != null) clearWake(s) else s, pendingRing(a, g, s, zone, off), now)

    /** [ring] started ringing: watermark = ring.at; a pending snooze is consumed; (0.2) a pending wake-up check is
     *  consumed (wakePromptAt = wakeRingAt = 0; wakeOccurrence kept) — any ring of the alarm, any kind;
     *  a ring of a new occurrence resets the snooze counter (snoozeOccurrence = ring.occurrence, snoozeCount = 0).
     *  R5b M1/S1 (coordinator ruling): a MAIN or SERIES ring starts a fresh wake-up WHEN IT FIRES: wakeCount = 0 (a
     *  new check chain), and a fresh snooze budget (snoozeCount = 0) for a MAIN ring and for every SERIES ring of an
     *  HOURLY alarm (each feed). The SERIES rings of a REPEAT series ("then every N min") keep sharing their
     *  occurrence's budget exactly as in 0.1. SNOOZE / WAKE_CHECK rings continue the chain and the budget. */
    fun onRingFired(a: Alarm, s: AlarmState, ring: Ring): AlarmState =
        clearWake(wakeUpStart(a, s, ring)).copy(watermark = maxOf(s.watermark, ring.at), snoozeUntil = 0L)

    /** Whether the ringing [ring] may be snoozed (snoozeMax < 0, or snoozes used for this wake-up < snoozeMax;
     *  never when snoozeMin <= 0). Snoozes used = snoozeCount when snoozeOccurrence == ring.occurrence, else 0; and
     *  (R5b S1) 0 for a MAIN ring or an HOURLY SERIES ring that has not fired yet (watermark < ring.at), because
     *  firing it starts a fresh budget ([onRingFired]).
     *  0.2: a WAKE_CHECK ring follows the same rule: its occurrence is the occurrence it checks, so it shares (and
     *  uses) the budget of the wake-up it checks. A snoozed check ring rings again as a SNOOZE ring; dismissing that
     *  one continues the check chain (see [onRingResolved]). */
    fun canSnooze(a: Alarm, s: AlarmState, ring: Ring): Boolean {
        if (a.snoozeMin <= 0) return false
        val unfiredFresh = freshBudget(a, ring) && s.watermark < ring.at
        val used = if (s.snoozeOccurrence == ring.occurrence && !unfiredFresh) s.snoozeCount else 0
        return a.snoozeMax < 0 || used < a.snoozeMax
    }

    /** R5b S1: rings that start a fresh snooze budget: MAIN rings and HOURLY feeds (SERIES rings of an HOURLY alarm). */
    private fun freshBudget(a: Alarm, ring: Ring): Boolean =
        ring.kind == RingKind.MAIN || (ring.kind == RingKind.SERIES && Sched.hourly(a))

    /** 0.1 counter bookkeeping ([forOccurrence]) + R5b M1/S1: a MAIN / SERIES ring resets the check chain
     *  (wakeCount = 0) and, per [freshBudget], the snooze budget. Idempotent (fire, then resolve, of one ring). */
    private fun wakeUpStart(a: Alarm, s: AlarmState, ring: Ring): AlarmState {
        var st = forOccurrence(s, ring)
        if (freshBudget(a, ring) && st.snoozeCount != 0) st = st.copy(snoozeCount = 0)
        if ((ring.kind == RingKind.MAIN || ring.kind == RingKind.SERIES) && st.wakeCount != 0) st = st.copy(wakeCount = 0)
        return st
    }

    /** The user (or auto-silence, or the missed path) resolved [ring] at [now]:
     *  SNOOZE -> snoozeUntil = now + snoozeMin min, snoozeCount + 1 (falls back to DISMISS when [canSnooze] is false);
     *  DISMISS -> pending snooze cleared; DISMISS_STOP_SERIES -> also seriesStopOccurrence = ring.occurrence;
     *  MISSED -> watermark = max(watermark, ring.at); a pending snooze is cleared only when it is not after that
     *  watermark (fix lane F10, review R5-delta4 SHOULD-1: a MISSED ring — found more than 30 min late by the due
     *  pass, it never rang — no longer wipes a snooze still pending at a LATER instant: that snooze rings at its own
     *  instant, late if it is already due, or gets its own Missed notice; a MISSED SNOOZE ring itself and a ring at
     *  the snooze's own instant still consume it). Fix lane F12: the same for a pending wake-up check — a MISSED ring
     *  that is not a WAKE_CHECK ring keeps a check whose re-ring is after that watermark (it rings at its own instant,
     *  late if already due, its "Still up?" prompt posted at once when its time passed, or it gets its own Missed
     *  notice); a MISSED WAKE_CHECK ring and a ring at the check's own instant still consume it. When a MISSED ring
     *  keeps a snooze or a check, it changes nothing else (no fresh wake-up: the kept chain's occurrence and counters
     *  stay) — see [missedKeeping]. Every other outcome clears a pending check (below).
     *  Afterwards a one-off with no further ring (incl. a pending wake-up check) and no pending snooze is switched off
     *  (enabled = false).
     *  Lane A: every outcome also does watermark = max(watermark, ring.at) and the snooze-counter/pin bookkeeping of
     *  [onRingFired] (the missed path may resolve a ring that never fired; F12: not when the MISSED ring keeps a later
     *  snooze / check, [missedKeeping]); the group is ignored for "further ring".
     *  Lane E (0.2) wake-up check: every outcome first clears a pending check (like [onRingFired]; F12: except a MISSED
     *  ring that keeps a later one, above). Then, for DISMISS
     *  or DISMISS_STOP_SERIES (after the snooze fallback) of an alarm with wakeCheckMin > 0 that is not a Test alarm:
     *    used = 0 when ring is a MAIN or SERIES ring or ring.occurrence != wakeOccurrence (a fresh wake-up), else
     *    wakeCount (a SNOOZE or WAKE_CHECK ring continuing the chain of the same occurrence);
     *    used < WAKE_MAX_CHECKS -> wakePromptAt = now + wakeCheckMin min, wakeRingAt = wakePromptAt + WAKE_WINDOW_MS,
     *    wakeOccurrence = ring.occurrence, wakeCount = used + 1; otherwise no check (the cap).
     *  SNOOZE and MISSED never start a check (the check follows the final dismiss). R5b M1/S1 (ruling): every outcome
     *  first does the fresh-wake-up reset of [onRingFired] for a MAIN / SERIES ring (idempotent after onRingFired;
     *  covers a MISSED ring that never fired; F12: not a MISSED ring that keeps a later snooze / check), so a snoozed
     *  later HOURLY feed gets its own full chain and snoozes.
     *  R5b M4 (ruling): DISMISS_STOP_SERIES ("Turn off the rest") on a WAKE_CHECK ring is treated as DISMISS — a
     *  check re-ring never stops the night's remaining feeds (the ring screen hides the button there). [off] is only
     *  used for the one-off auto-off.
     *  L0-E (0.2): a ring of an earlier arming ([isStaleRing]: the alarm was re-armed — timing edit, off and on — while
     *  it rang) never pins / finishes / resets the new arming; see [staleResolved] for its rules. */
    fun onRingResolved(
        a: Alarm, g: AlarmGroup?, s: AlarmState, ring: Ring, outcome: RingOutcome, now: Long, zone: ZoneId,
        off: DaysOff = DaysOff.NONE,
    ): Pair<Alarm, AlarmState> {
        if (isStaleRing(a, s, ring)) return staleResolved(a, s, ring, outcome, now, zone, off) // L0E-MUT-STALE
        if (outcome == RingOutcome.MISSED) missedKeeping(a, s, ring, zone, off)?.let { return it } // F12
        var st = clearWake(wakeUpStart(a, s, ring)).let { it.copy(watermark = maxOf(it.watermark, ring.at)) }
        val asked = if (outcome == RingOutcome.DISMISS_STOP_SERIES && ring.kind == RingKind.WAKE_CHECK) RingOutcome.DISMISS else outcome
        val out = if (asked == RingOutcome.SNOOZE && !canSnooze(a, st, ring)) RingOutcome.DISMISS else asked
        st = when (out) {
            RingOutcome.SNOOZE -> st.copy(snoozeUntil = now + a.snoozeMin * MINUTE, snoozeCount = st.snoozeCount + 1)
            RingOutcome.DISMISS -> st.copy(snoozeUntil = 0L)
            RingOutcome.DISMISS_STOP_SERIES -> st.copy(snoozeUntil = 0L, seriesStopOccurrence = ring.occurrence)
            // nothing pending after this ring is kept here ([missedKeeping] took every such case): the F10 rule
            RingOutcome.MISSED -> if (st.snoozeUntil > st.watermark) st else st.copy(snoozeUntil = 0L) // F10 SHOULD-1
        }
        if ((out == RingOutcome.DISMISS || out == RingOutcome.DISMISS_STOP_SERIES) && a.wakeCheckMin > 0 && !a.isTest) {
            val fresh = ring.kind == RingKind.MAIN || ring.kind == RingKind.SERIES || st.wakeOccurrence != ring.occurrence
            val used = if (fresh) 0 else st.wakeCount
            if (used < WAKE_MAX_CHECKS) {
                val p = now + a.wakeCheckMin * MINUTE
                st = st.copy(wakePromptAt = p, wakeRingAt = p + WAKE_WINDOW_MS, wakeOccurrence = ring.occurrence, wakeCount = used + 1)
            }
        }
        return switchOffIfDone(a, st, zone, st.watermark, off) to st
    }

    /** Fix lane F12 (coordinator ruling; F10 probe chk LOST=144): [onRingResolved] of a MISSED [ring] (not stale) that
     *  leaves something of the alarm pending at a LATER instant than wm' = max(watermark, ring.at): a snooze
     *  (snoozeUntil > wm', F10 SHOULD-1) and/or a wake-up check (wakeRingAt > wm' and [ring] is not a WAKE_CHECK ring).
     *  The Missed ring never rang, so it neither consumes them nor starts a fresh wake-up: watermark = wm'; the kept
     *  snooze / check and the chain bookkeeping (snoozeOccurrence / snoozeCount, wakeOccurrence / wakeCount) stay
     *  exactly as they were (item 2: F10 re-pinned snoozeOccurrence to the Missed ring's occurrence and restarted the
     *  snooze budget and check count, so "Turn off the rest" on a kept snooze could stop the NEXT day's series and
     *  snoozeMax / the 3-check cap restarted). The one exception: an UNPINNED state (snoozeOccurrence == 0: nothing of
     *  this arming fired, reachable only with a check started by an L0-E stale dismiss) gets the 0.1 pin
     *  ([forOccurrence]) — a one-off's occurrence is fixed by any ring of it. Whatever is not kept is cleared as
     *  before (a snooze / check at or before wm', e.g. at the Missed ring's own instant). Then the one-off auto-off (a
     *  kept snooze / check counts as a further ring). null = nothing kept: the plain path (F10 rules). */
    private fun missedKeeping(a: Alarm, s: AlarmState, ring: Ring, zone: ZoneId, off: DaysOff): Pair<Alarm, AlarmState>? {
        val wm = maxOf(s.watermark, ring.at)
        val keepSnooze = s.snoozeUntil > wm
        val keepCheck = ring.kind != RingKind.WAKE_CHECK && s.wakeRingAt > wm
        if (!keepSnooze && !keepCheck) return null
        var st = (if (s.snoozeOccurrence == 0L) forOccurrence(s, ring) else s).copy(watermark = wm)
        if (!keepSnooze && st.snoozeUntil != 0L) st = st.copy(snoozeUntil = 0L)
        if (!keepCheck) st = clearWake(st)
        return switchOffIfDone(a, st, zone, st.watermark, off) to st
    }

    /** 0.2 (lane L0-E; the 0.1.1 leftover "a timing edit during a ring, then Dismiss, switches the alarm off"):
     *  [ring] belongs to an EARLIER arming of [a] — the alarm was re-armed (a timing edit, or switched off and on: both
     *  set armedAt = now and, since 1.0 FXF F1, watermark = now) while [ring] was ringing. Every ring computed from the
     *  current arming is later than the watermark it was computed at, which is >= armedAt, so ring.at <= armedAt marks
     *  an old ring; the watermark guard keeps the plain path for a state that was never re-armed (watermark <
     *  armedAt). The Android layer only fires rings computed from the current state, so a FIRED ring is never stale;
     *  only a ring that was already ringing when the edit was saved is. Pure. */
    fun isStaleRing(a: Alarm, s: AlarmState, ring: Ring): Boolean = ring.at <= a.armedAt && s.watermark >= a.armedAt

    /** [onRingResolved] of a stale ring ([isStaleRing]): the user's answer to a ring of the old definition never
     *  pins, finishes or resets the new arming (0.1.1 pinned snoozeOccurrence to the old occurrence here, so a one-off
     *  was switched off and its new time never rang; the fireDue supersede path did the same). Rules (SPEC_0.2 "when
     *  in doubt, the alarm rings"), judged on the NEW definition [a]:
     *   - the occurrence the answer belongs to: a one-off's current occurrence ([Sched.oneOffOccurrence]: its new
     *     time), a repeating alarm's [ring].occurrence (as in 0.1.1 — a repeating alarm was never switched off here);
     *   - DISMISS / MISSED: nothing else changes (watermark stays >= armedAt; the new time still rings);
     *   - DISMISS_STOP_SERIES: seriesStopOccurrence = ring.occurrence (only the old wake-up's rest; on a WAKE_CHECK
     *     ring it is DISMISS, R5b M4);
     *   - SNOOZE when [canSnooze] (the new settings; the re-arm restarted the budget): snoozeUntil = now + snoozeMin,
     *     snoozeOccurrence = that occurrence, snoozeCount + 1 (0 when it was another occurrence); otherwise DISMISS;
     *   - a dismiss (incl. "Turn off the rest") with the NEW wakeCheckMin > 0, not a Test alarm, starts a wake-up
     *     check for that occurrence exactly as [onRingResolved] does (the edit cancelled any check pending at the
     *     edit, SPEC §2; this dismiss came later, and a check is the safe side);
     *   - then the usual one-off auto-off (a one-off whose new definition has nothing left is switched off).
     *  A one-off's snooze / check bound to its new occurrence pins it there (the Occurrences.kt pin rule; at once for a
     *  snooze, when the check re-rings for a check): a time-zone change before the new time then keeps that instant
     *  instead of the new zone's h:mm — it still rings, once. */
    private fun staleResolved(
        a: Alarm, s: AlarmState, ring: Ring, outcome: RingOutcome, now: Long, zone: ZoneId, off: DaysOff,
    ): Pair<Alarm, AlarmState> {
        val asked = if (outcome == RingOutcome.DISMISS_STOP_SERIES && ring.kind == RingKind.WAKE_CHECK) RingOutcome.DISMISS else outcome
        val out = if (asked == RingOutcome.SNOOZE && !canSnooze(a, s, ring)) RingOutcome.DISMISS else asked
        val occ = if (a.oneOff) Sched.oneOffOccurrence(a, s, zone) else ring.occurrence
        var st = if (ring.at > s.watermark) s.copy(watermark = ring.at) else s
        when (out) {
            RingOutcome.SNOOZE -> {
                val used = if (st.snoozeOccurrence == occ) st.snoozeCount else 0
                st = st.copy(snoozeUntil = now + a.snoozeMin * MINUTE, snoozeOccurrence = occ, snoozeCount = used + 1)
            }
            RingOutcome.DISMISS_STOP_SERIES -> st = st.copy(seriesStopOccurrence = ring.occurrence)
            RingOutcome.DISMISS, RingOutcome.MISSED -> Unit
        }
        if ((out == RingOutcome.DISMISS || out == RingOutcome.DISMISS_STOP_SERIES) && a.wakeCheckMin > 0 && !a.isTest) {
            val fresh = ring.kind == RingKind.MAIN || ring.kind == RingKind.SERIES || st.wakeOccurrence != occ
            val used = if (fresh) 0 else st.wakeCount
            if (used < WAKE_MAX_CHECKS) {
                val p = now + a.wakeCheckMin * MINUTE
                st = st.copy(wakePromptAt = p, wakeRingAt = p + WAKE_WINDOW_MS, wakeOccurrence = occ, wakeCount = used + 1)
            }
        }
        return switchOffIfDone(a, st, zone, st.watermark, off) to st
    }

    /** 0.2: "I'm up" on the Still-up prompt / screen at [now]: the pending wake-up check is cleared (cancel its re-ring;
     *  wakeOccurrence / wakeCount kept), then a one-off with nothing left to ring after the watermark (group ignored)
     *  is switched off. Accepted at any time (also before the prompt shows, or when no check is pending: then only the
     *  one-off rule applies). The watermark is not moved.
     *  R5b N2: [forRingAt] = the wakeRingAt of the check the prompt / screen was shown for; when it is given and is
     *  not the CURRENT check's wakeRingAt (a stale "I'm up" from an older prompt), the confirm is ignored: the inputs
     *  are returned unchanged. null (default) = accepted as above. */
    fun onWakeConfirmed(
        a: Alarm, s: AlarmState, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE, forRingAt: Long? = null,
    ): Pair<Alarm, AlarmState> {
        if (forRingAt != null && forRingAt != s.wakeRingAt) return a to s
        val st = clearWake(s)
        return switchOffIfDone(a, st, zone, st.watermark, off) to st
    }

    /** "Dismiss now" / "Skip" on the upcoming notification, before [ring] rings: a pending snooze ring -> snooze
     *  cleared; a repeating alarm -> skipOccurrence = ring.occurrence; a one-off -> switched off.
     *  Lane A: for a repeating alarm's SERIES ring (its main ring already passed) the rest of that series is stopped
     *  (seriesStopOccurrence) so a skip of a later occurrence is not overwritten; after clearing a snooze, a one-off
     *  with nothing left to ring is switched off; the watermark advances to now (never to/after [ring]).
     *  Lane E (0.2): a WAKE_CHECK ring -> the same as [onWakeConfirmed] (the check is cleared; a finished one-off is
     *  switched off); an HOURLY alarm's MAIN or SERIES ring -> skipRingAt = ring.at (ONE ring, never the night), and
     *  a one-off HOURLY with nothing left to ring is switched off ([onDisabled]).
     *  R5b M2 (ruling): there is only ONE skipRingAt, so while the alarm has another skipped ring still ahead
     *  ([dismissUpcomingBlocker] != null: an HOURLY MAIN/SERIES ring, a.skipRingAt != 0 and != ring.at, and
     *  skipRingAt > the settled watermark) this REFUSES: the inputs are returned unchanged, so a second "Dismiss
     *  now" can never un-skip the first. Callers check [canDismissUpcoming] first and show "Already skipping 1:00 AM —
     *  cancel that skip first" (an external DISMISS is rejected with `already-skipping`). SNOOZE / WAKE_CHECK rings
     *  and non-HOURLY alarms are never refused (they don't touch skipRingAt). One-off HOURLY "Skip next" must go
     *  through [skipNextWithState] (it refuses a 2nd skip the same way). NOT changed (0.1 behaviour, kept exactly):
     *  a repeating non-HOURLY MAIN ring dismissed while another skipOccurrence is active replaces it. */
    fun dismissUpcoming(
        a: Alarm, g: AlarmGroup?, s: AlarmState, ring: Ring, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE,
    ): Pair<Alarm, AlarmState> {
        if (dismissUpcomingBlocker(a, s, ring, now) != null) return a to s
        // Settle the watermark first (never past [ring]): replacing a skip whose occurrence passed un-rung must not
        // make that occurrence due again.
        val s1 = settled(s, ring.takeIf { it.at <= now }, now)
        return when {
            ring.kind == RingKind.SNOOZE -> {
                val st = s1.copy(snoozeUntil = 0L)
                switchOffIfDone(a, st, zone, maxOf(st.watermark, now), off) to st
            }
            ring.kind == RingKind.WAKE_CHECK -> {
                val st = clearWake(s1)
                switchOffIfDone(a, st, zone, maxOf(st.watermark, now), off) to st
            }
            Sched.hourly(a) -> {
                val a2 = a.copy(skipRingAt = ring.at)
                if (a.oneOff && Sched.nextRing(a2, null, s1, maxOf(s1.watermark, now), zone, off) == null) onDisabled(a2, s1)
                else a2 to s1
            }
            a.oneOff -> onDisabled(a, s1)
            ring.kind == RingKind.MAIN -> a.copy(skipOccurrence = ring.occurrence) to s1
            else -> a to s1.copy(seriesStopOccurrence = ring.occurrence)
        }
    }

    /** 0.2 (R5b M2): the already-skipped ring instant that makes [dismissUpcoming] refuse [ring] at [now] (for the
     *  "Already skipping 1:00 AM" message), or null when the dismiss would be applied. Non-null only for an HOURLY
     *  alarm's MAIN or SERIES ring while a.skipRingAt != 0, != ring.at and > the watermark the dismiss would settle
     *  to (max(watermark, now), never at/after a due [ring]) — i.e. the other skip still matters. Pure. */
    fun dismissUpcomingBlocker(a: Alarm, s: AlarmState, ring: Ring, now: Long): Long? {
        if (ring.kind != RingKind.MAIN && ring.kind != RingKind.SERIES) return null
        if (!Sched.hourly(a)) return null
        val k = a.skipRingAt
        if (k == 0L || k == ring.at) return null
        return if (k > settled(s, ring.takeIf { it.at <= now }, now).watermark) k else null
    }

    /** 0.2 (R5b M2): whether [dismissUpcoming] would act on [ring] at [now] (false = it refuses; see
     *  [dismissUpcomingBlocker] for the instant to name). [g], [zone], [off] are accepted for a uniform call site
     *  (today's rule does not depend on them). Pure. */
    @Suppress("UNUSED_PARAMETER")
    fun canDismissUpcoming(
        a: Alarm, g: AlarmGroup?, s: AlarmState, ring: Ring, now: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE,
    ): Boolean = dismissUpcomingBlocker(a, s, ring, now) == null

    /** The wall clock or the time zone changed (TIME_SET / TIMEZONE_CHANGED): watermark = max(watermark, now), so
     *  nothing that is now in the past rings. Pending snoozes and wake-up checks (absolute instants) are kept. */
    fun onClockChanged(s: AlarmState, now: Long): AlarmState = s.copy(watermark = maxOf(s.watermark, now))

    /** 0.2.0 (lane EZ, QA E7/E8; F9 SHOULD-2): the wall clock that [from] shows at instant [x], as an instant in [to]:
     *  the FIRST instant at which [to]'s wall clock reaches it — the same rule as [instantFor]: a local time in a
     *  spring-forward GAP of [to] -> the transition instant (02:30 on spring-forward day -> 03:00 DST; before F9 java.time
     *  moved it later by the gap, 03:30, past the gap ring), in an OVERLAP of [to] -> the EARLIER offset. Non-decreasing
     *  in the wall clock. Pure. */
    fun zoneWall(x: Long, from: ZoneId, to: ZoneId): Long = wallIn(wallOf(x, from), to)

    private fun wallOf(x: Long, zone: ZoneId): LocalDateTime = Instant.ofEpochMilli(x).atZone(zone).toLocalDateTime()

    /** F9: the spring-forward gap of [zone] that local time [w] falls in, or null (a valid or an overlap local time). */
    private fun gapOf(w: LocalDateTime, zone: ZoneId): ZoneOffsetTransition? = zone.rules.getTransition(w)?.takeIf { it.isGap }

    /** F9: local time [w] as the first instant of [to] showing it (gap -> the transition instant, overlap -> the earlier
     *  offset). */
    private fun wallIn(w: LocalDateTime, to: ZoneId): Long =
        gapOf(w, to)?.instant?.toEpochMilli() ?: w.atZone(to).toInstant().toEpochMilli()

    /** The HIGH-WATER wall clock of [from] at [x]: inside the repeated hour of a fall-back overlap of [from] (second
     *  pass) the wall clock already reached the end of the first pass, so that one is used (01:20 PST second pass ->
     *  01:59:59.999). Non-decreasing in [x]. */
    private fun hwWall(x: Long, from: ZoneId): LocalDateTime {
        val w = wallOf(x, from)
        val tr = from.rules.previousTransition(Instant.ofEpochMilli(x).plusMillis(1)) ?: return w
        if (!tr.isOverlap) return w
        val t = tr.instant.toEpochMilli()
        val len = (tr.offsetBefore.totalSeconds - tr.offsetAfter.totalSeconds) * 1000L
        if (x < t || x - t >= len) return w
        val first = wallOf(t - 1, from)
        return if (first > w) first else w
    }

    /** HW(x) for a WATERMARK (and a repeating / dated alarm's armedAt): the high-water wall clock of [from] at [x] as an
     *  instant of [to]. F9 SHOULD-2: when it falls in a spring-forward GAP of [to] it maps to just BEFORE the transition
     *  (transition - 1 ms): the gap ring (at the transition instant) stands for every h:mm of the gap, also the ones after
     *  the wall clock already reached, so it stays due (late / Missed) instead of being marked handled silently; a gap
     *  h:mm the old zone already passed AND rang is covered by the twin floor ([zoneTwinFloor]: its twin is the gap ring).
     *  Non-decreasing in [x] (high-water wall clock, then a non-decreasing map; NIT-3: before F9 the java.time gap shift
     *  made it non-monotone across a gap of [to]). */
    private fun zoneWallHW(x: Long, from: ZoneId, to: ZoneId): Long {
        val w = hwWall(x, from)
        val g = gapOf(w, to) ?: return w.atZone(to).toInstant().toEpochMilli()
        return g.instant.toEpochMilli() - 1
    }

    /** F9 SHOULD-1 / SHOULD-2: the armedAt of an unpinned DATELESS one-off in [to] (both hop directions), so that its
     *  occurrence stays "the first h:mm strictly after the wall clock it was armed at": the high-water wall clock w of
     *  [from] at [x] as an instant of [to]. When w falls in a spring-forward GAP of [to] (every gap h:mm rings at the one
     *  transition instant): transition - 1 ms if the alarm's h:mm is after w's time of day (today's gap ring, or a later
     *  h:mm, still comes), else the transition instant (a gap h:mm at / before w waits for the next day). */
    private fun zoneArm(a: Alarm, x: Long, from: ZoneId, to: ZoneId): Long {
        val w = hwWall(x, from)
        val g = gapOf(w, to) ?: return w.atZone(to).toInstant().toEpochMilli()
        val t = g.instant.toEpochMilli()
        return if (LocalTime.of(a.hour, a.minute) > w.toLocalTime()) t - 1 else t
    }

    /** Occurrence [o] of [a] in [from], as the SAME occurrence (same local date / the one-off's occurrence) of [a2]
     *  ([a] with its translated armedAt) in [to]; null when [o] is not an occurrence of [a] in [from]. */
    private fun zoneOcc(a: Alarm, s: AlarmState, o: Long, from: ZoneId, a2: Alarm, to: ZoneId): Long? {
        if (a.oneOff) return if (o == Sched.oneOffOccurrence(a, s, from)) Sched.oneOffOccurrence(a2, s, to) else null
        val d = Sched.localDate(o, from)
        if (!Days.has(a.days, d.dayOfWeek) || Sched.instantFor(d, a.hour, a.minute, from) != o) return null
        return Sched.instantFor(d, a.hour, a.minute, to)
    }

    /** The occurrence (in [zone]) owning MAIN / SERIES ring instant [r] of [a] (r == O, or r = O + i*interval with
     *  1 <= i <= the clamped count), latest local date first; null = none. */
    private fun zoneOwner(a: Alarm, s: AlarmState, r: Long, zone: ZoneId): Long? {
        fun owns(o: Long): Boolean {
            if (r == o) return true
            val ser = Sched.validSeries(a) ?: return false
            val step = ser.intervalMin * MINUTE
            val d = r - o
            return d > 0 && d % step == 0L && d / step <= ser.count
        }
        if (a.oneOff) return Sched.oneOffOccurrence(a, s, zone).takeIf { owns(it) }
        val day = Sched.localDate(r, zone)
        for (k in 0L..2L) {
            val d = day.minusDays(k)
            if (!Days.has(a.days, d.dayOfWeek)) continue
            val o = Sched.instantFor(d, a.hour, a.minute, zone)
            if (owns(o)) return o
        }
        return null
    }

    /** Repeating [a]: the latest twin in [to] (same local date's occurrence via [instantFor] + the same series offset)
     *  of a MAIN / SERIES ring instant of [a] in [from] that is <= [x] (owners on the local dates of x .. x-2); 0 = none.
     *  It differs from HW(ring) only when a DST transition lies inside the series span in ONE of the two zones. */
    private fun zoneTwinFloor(a: Alarm, x: Long, from: ZoneId, to: ZoneId): Long {
        val ser = Sched.validSeries(a)
        val step = if (ser == null) 0L else ser.intervalMin * MINUTE
        val day = Sched.localDate(x, from)
        var best = 0L
        for (k in 0L..2L) {
            val d = day.minusDays(k)
            if (!Days.has(a.days, d.dayOfWeek)) continue
            val o = Sched.instantFor(d, a.hour, a.minute, from)
            if (o > x) continue
            val i = if (ser == null || step <= 0L) 0L else minOf(ser.count.toLong(), (x - o) / step)
            best = maxOf(best, Sched.instantFor(d, a.hour, a.minute, to) + i * step)
        }
        return best
    }

    /** 0.2.0 (lane EZ; QA E7/E8; coordinator rule in engine-zone-task.md, record engine-zone.md):
     *  the phone's time zone changed from [from] to [to] (TIMEZONE_CHANGED with a known, different previous zone). A
     *  zone change is a WALL-CLOCK JUMP, handled like the E3-1 clock-change rule in wall-clock terms. Call it for every
     *  alarm BEFORE the due pass (fireDue: late <= [LATE_RING_WINDOW_MS] rings, older -> one grouped Missed notice), then
     *  [onClockChanged] (now - [ON_TIME_SLACK_MS]) and re-arm, exactly as for TIME_SET. [from] == [to] (or the same
     *  rules) -> unchanged.
     *  With HW(x) = the high-water wall clock of [from] at x, as an instant in [to] ([zoneWallHW]; F9 SHOULD-2: a wall
     *  clock in a spring-forward GAP of [to] -> transition - 1 ms, just before the gap ring):
     *  - watermark' = min(watermark, max(HW(watermark), T)), T = the latest new-zone twin of a repeating alarm's MAIN /
     *    SERIES ring <= watermark (same date's occurrence + same offset; 0 for a one-off): only ever EARLIER. T matters
     *    only when a DST transition lies inside a series span in ONE zone (HW(ring) and the ring's twin then differ by
     *    the DST shift: e.g. Phoenix -> Denver on spring-forward day). Forward (east) hop: the rings the new wall clock
     *    jumped over ring late / get one Missed notice (F9: also when the watermark's wall clock lies in a gap of [to];
     *    before F9 the java.time gap shift marked the gap ring and the rings after it handled, silently). The one
     *    exception is a pending snooze / check (next point). Backward (west) hop: unchanged (never marks a ring
     *    handled), so a new-zone ring at a wall clock the old zone already passed rings again (or is Missed if older
     *    than the late window), exactly as before 0.2.0 ("when in doubt, the alarm rings").
     *  - F9 MUST-1 (review R5-delta3): while a snooze or a wake-up check of this alarm is PENDING (snoozeUntil /
     *    wakeRingAt > the watermark), watermark' = watermark: the hop moves nothing of this alarm earlier. Every
     *    new-zone ring of this alarm at or before that watermark then stays handled (F10 NIT-1, review R5-delta4: not
     *    only the twins of the wake-up the snooze / check belongs to, but also its other HOURLY feeds and the new
     *    zone's next-day first ring when that falls at or before it — all of them wall clocks before the hop), and the
     *    snooze / check rings at its absolute instant. Before F9 the due pass judged those rings MISSED, and a MISSED
     *    ring cleared the snooze / check (onRingResolved): the snooze / check the user asked for never rang. A new-zone ring
     *    AFTER the watermark that the hop jumped over by more than 30 min is still Missed (Missed notice); since F10
     *    that no longer clears a snooze pending at a later instant ([onRingResolved] MISSED), and since F12 nor a
     *    pending check (SPEC_0.2 §2 "Never stray", amended: only a later ring that actually rings cancels it) — the
     *    snooze / check rings once at its own instant, its chain's occurrence and counters unchanged. The kept
     *    snooze / check keeps the occurrence it was set for (absolute, see below), so "Turn off the rest" on it names
     *    the old zone's occurrence: the new zone's remaining series rings still ring (errs toward ringing; open
     *    issue in fix-F12.md, as for any hop with a pending snooze).
     *  - armedAt' = min(armedAt, HW(armedAt)) for a repeating or dated alarm (never later). F9 SHOULD-1: an unpinned
     *    DATELESS one-off -> its high-water wall clock in [to] in BOTH hop directions ([zoneArm]; in a gap of [to]:
     *    transition - 1 ms when its h:mm is after that wall clock, else the transition instant), so its occurrence stays
     *    "the first h:mm after the wall clock it was armed at" (E8) and a backward hop no longer consumes it at a wall
     *    time the old zone already passed (Missed + switched off, or a ring a day early). Its armedAt' can then be
     *    later than watermark' (and than now): the watermark is deliberately NOT raised to it (a ring in
     *    (now, armedAt'] would be lost silently; a timing edit / switch-on re-arms at now, 1.0 FXF F1); [isStaleRing]
     *    is then false, the plain path, and (watermark', armedAt'] holds no ring of this arming (unpinned: nothing of it fired).
     *  - skipOccurrence / seriesStopOccurrence (repeating) -> the same local date's occurrence in [to]
     *    ([instantFor]: a DST-gap target is the engine's gap ring); a one-off's skip
     *    -> its occurrence in [to]. skipRingAt -> owner occurrence O' in [to] + the same offset (E7: "the 10 PM ring"
     *    stays the 10 PM ring). A value that is not an occurrence / ring of the alarm -> plain [zoneWall] (F9: a gap of
     *    [to] -> the transition instant, the same rule as [instantFor]).
     *  - Absolute (durations, unchanged): a pending snooze (snoozeUntil / snoozeOccurrence / count), a pending wake-up
     *    check, and a PINNED one-off (it rang: every instant of it is absolute; returned unchanged). A snooze / check
     *    instant already <= the watermark (it can't ring) is cleared when the watermark moves earlier, so it can't
     *    come back (a pending one keeps the watermark, F9 MUST-1, so it is never cleared by the hop or the due pass
     *    after it). Pause dates and days off are local dates (unchanged).
     *  - [ringing]: this alarm's ring that is ringing right now (the Android layer's active ring): the watermark stays
     *    >= its instant (the new zone can't ring that instant again) and armedAt is kept (a stale ring stays stale).
     *  No double ring: a ring fired at instant r <= watermark; on a repeating alarm its twin in [to] is <= T (T is the
     *  max over those twins), so it is <= watermark' on a forward hop (F9: also a ring whose wall clock lies in a gap of
     *  [to]: its twin is the gap ring, the transition instant, <= T, while HW maps to just before it; the outer min
     *  still keeps watermark' <= watermark); an unpinned one-off has not rung in this arming (a fired MAIN / SERIES
     *  ring pins it), so moving its armedAt either way can't repeat a ring; a pinned one-off / snooze / check never
     *  moves, and while a snooze / check is pending watermark' = watermark (F9 MUST-1).
     *  (A backward hop leaves the watermark as it was: the same absolute instants are handled as before 0.2.0.)
     *  O2 (out of scope, unchanged): a one-off whose series already rang keeps its absolute cadence (it is pinned); a
     *  repeating alarm's series follows the new zone's occurrence, as before.
     *  SPENT skip / stop (every ring it covers is <= [now]: it already took effect) whose translation is still ahead
     *  (a backward hop: the same local date comes again) -> kept as it was (spent, never re-applied; pruned later): that
     *  wall-clock repeat rings, as before 0.2.0 ("when in doubt, the alarm rings"). On a forward hop its translation
     *  is in the past and IS applied, so the jumped-over twin of a skipped ring is not rung late / Missed by the due
     *  pass. Rings after [now] never depend on whether pruneStale already cleared a spent value (kept = stale = no
     *  effect); a value pruned before the hop can't suppress its twin in the due window (EZ-1: as before 0.2.0). */
    fun onZoneChanged(a: Alarm, s: AlarmState, from: ZoneId, to: ZoneId, now: Long, ringing: Ring? = null): Pair<Alarm, AlarmState> {
        if (from == to || from.rules == to.rules) return a to s // same zone (or an alias with the same rules)
        if (a.oneOff && s.snoozeOccurrence != 0L) return a to s // pinned one-off: absolute
        val ring = ringing?.takeIf { it.alarmId == a.id }
        fun hw(x: Long) = zoneWallHW(x, from, to)
        val armed = when {
            ring != null || a.armedAt <= 0L -> a.armedAt
            a.oneOff && a.date == null -> zoneArm(a, a.armedAt, from, to) // F9 SHOULD-1: both directions
            else -> minOf(a.armedAt, hw(a.armedAt))
        }
        var wm = if (s.watermark <= 0L) s.watermark
        else minOf(s.watermark, maxOf(hw(s.watermark), if (a.oneOff) 0L else zoneTwinFloor(a, s.watermark, from, to)))
        // F9 MUST-1: a pending snooze / wake-up check keeps the watermark (every new-zone ring of this alarm at or
        // before it stays handled: its wake-up's twins, other HOURLY feeds, the next-day first ring — F10 NIT-1)
        if ((s.snoozeUntil != 0L && s.snoozeUntil > s.watermark) || (s.wakeRingAt != 0L && s.wakeRingAt > s.watermark)) {
            wm = maxOf(wm, s.watermark)
        }
        if (ring != null) {
            wm = maxOf(wm, ring.at)
            if (isStaleRing(a, s, ring)) wm = maxOf(wm, a.armedAt)
        }
        val a2 = a.copy(armedAt = armed)
        val span = Sched.span(a)
        // spent (all its rings <= now: it already took effect) and its twin still ahead (backward hop) -> kept as it was
        fun spent(x: Long, x2: Long, len: Long) = x + len <= now && x2 + len > now
        val skip = if (a.skipOccurrence == 0L) 0L else {
            val t = zoneOcc(a, s, a.skipOccurrence, from, a2, to) ?: zoneWall(a.skipOccurrence, from, to)
            if (spent(a.skipOccurrence, t, span)) a.skipOccurrence else t
        }
        val ringSkip = if (a.skipRingAt == 0L) 0L else {
            val o = zoneOwner(a, s, a.skipRingAt, from)
            val o2 = o?.let { zoneOcc(a, s, it, from, a2, to) }
            val t = if (o != null && o2 != null) o2 + (a.skipRingAt - o) else zoneWall(a.skipRingAt, from, to)
            if (spent(a.skipRingAt, t, 0L)) a.skipRingAt else t
        }
        val stop = if (s.seriesStopOccurrence == 0L || a.oneOff) s.seriesStopOccurrence else {
            val t = zoneOcc(a, s, s.seriesStopOccurrence, from, a2, to) ?: s.seriesStopOccurrence
            if (spent(s.seriesStopOccurrence, t, span)) s.seriesStopOccurrence else t
        }
        var s2 = s.copy(watermark = wm, seriesStopOccurrence = stop)
        if (wm < s.watermark) {
            if (s.snoozeUntil != 0L && s.snoozeUntil <= s.watermark) s2 = s2.copy(snoozeUntil = 0L)
            if (s.wakeRingAt != 0L && s.wakeRingAt <= s.watermark) s2 = s2.copy(wakePromptAt = 0L, wakeRingAt = 0L)
        }
        val out = a2.copy(skipOccurrence = skip, skipRingAt = ringSkip)
        return (if (out == a) a else out) to (if (s2 == s) s else s2)
    }

    /** One-off with no pending ring, no pending snooze and (0.2) no pending wake-up check (repeating alarms are never
     *  finished). Lane A: judged after the watermark with the group ignored (a one-off in a switched-off group is not
     *  finished). 0.2: days off ([off]) and skipRingAt count, so a one-off whose rings are all skipped is finished. */
    fun isFinished(a: Alarm, g: AlarmGroup?, s: AlarmState, zone: ZoneId, off: DaysOff = DaysOff.NONE): Boolean =
        a.oneOff && Sched.nextRing(a, null, s, s.watermark, zone, off) == null

    /** Housekeeping: clears a skip whose occurrence is <= now and a pause whose date is <= today in [zone].
     *  Lane A: "stale" includes the series span (skip: occurrence + span <= now; pause: now >= start of that date +
     *  span). Lane E (0.2): also clears a skipRingAt <= now. CAUTION: without the state this can't know the watermark;
     *  if the watermark is still before the skipped / paused-over occurrence it would come back as a due ring. Prefer
     *  [pruneStale] (a, s, now, zone). */
    fun pruneStale(a: Alarm, now: Long, zone: ZoneId): Alarm {
        val skip = if (skipStale(a, now)) 0L else a.skipOccurrence
        val ringSkip = if (a.skipRingAt != 0L && a.skipRingAt <= now) 0L else a.skipRingAt
        val p = a.pausedUntil
        val pause = if (p != null && now >= Sched.startOfDay(p, zone) + Sched.span(a)) null else p
        return if (skip == a.skipOccurrence && pause == p && ringSkip == a.skipRingAt) a
        else a.copy(skipOccurrence = skip, pausedUntil = pause, skipRingAt = ringSkip)
    }

    /** Lane A (recommended): [pruneStale] judged at min(now, watermark): only clears what can no longer affect any
     *  ring, so it never changes what rings (0.2: skipRingAt cleared once <= min(now, watermark)). */
    fun pruneStale(a: Alarm, s: AlarmState, now: Long, zone: ZoneId): Alarm = pruneStale(a, minOf(now, s.watermark), zone)

    private fun forOccurrence(s: AlarmState, ring: Ring): AlarmState =
        if (s.snoozeOccurrence != ring.occurrence) s.copy(snoozeOccurrence = ring.occurrence, snoozeCount = 0) else s

    /** A one-off with no ring left after [after] (group ignored; a pending snooze / wake-up check counts) is switched
     *  off. */
    private fun switchOffIfDone(a: Alarm, st: AlarmState, zone: ZoneId, after: Long, off: DaysOff): Alarm =
        if (a.oneOff && a.enabled && Sched.nextRing(a, null, st, after, zone, off) == null) a.copy(enabled = false) else a
}
