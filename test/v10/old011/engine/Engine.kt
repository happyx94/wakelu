// Wakelu 1.0 lane U: VERBATIM copy of old011 app/src/main/java/com/lulabs/wakelu/engine/Engine.kt (sha256 248260580a30f635), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old011 (test-only).
package com.lulabs.wakelu.v10.old011.engine

import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu scheduling engine: the single source of truth for "when does each alarm ring next".
 * PURE KOTLIN (java.time only). CONTRACT FILE: the coordinator froze every public signature below; lane A (engine)
 * implements the bodies and may ADD functions, but must not rename/remove/change the meaning of these.
 * Every function is pure: it never reads the clock (callers pass `now`) or the default zone (callers pass `zone`).
 *
 * Lane A notes (full semantics: engine.md):
 *  - "stale skip" = skipOccurrence + series span <= t (a skip also covers its occurrence's series rings);
 *  - a pause is judged by the local date (in the zone passed in) of the occurrence instant;
 *  - anything that can re-admit already-passed candidates must also advance the watermark to now: use the
 *    state-aware overloads cancelSkip(a, s, now), pause(a, s, until, now) and pruneStale(a, s, now, zone)
 *    (or call onResumed(s, now) yourself), otherwise a passed occurrence comes back as a due (late/missed) ring.
 */
object Engine {
    const val MINUTE = 60_000L

    /** A ring that fires up to this late is "on time" (no late note). */
    const val ON_TIME_SLACK_MS = 2 * MINUTE

    /** A due ring found later than this after its instant (phone off, process frozen) is not rung: it becomes Missed. */
    const val LATE_RING_WINDOW_MS = 30 * MINUTE

    enum class Due { ON_TIME, LATE, MISSED }

    /** Instant of local [date] at [hour]:[minute] in [zone]. DST gap -> the transition instant (first valid instant
     *  after the gap); DST overlap -> the earlier instant. */
    fun instantFor(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): Long = Sched.instantFor(date, hour, minute, zone)

    /** First base occurrence strictly after [afterExclusive] (ignores enabled, group, skip, pause, series, snooze).
     *  null when there is none (a one-off whose occurrence is not after [afterExclusive]). */
    fun nextOccurrence(a: Alarm, afterExclusive: Long, zone: ZoneId): Long? {
        if (a.repeating) return Sched.nextRepeating(a, afterExclusive, zone, skipPaused = false)
        val o = Sched.oneOffOccurrence(a, zone)
        return if (o > afterExclusive) o else null
    }

    /** The next ring strictly after [afterExclusive], honoring enabled, group (null or enabled), skipOccurrence,
     *  pausedUntil, series, seriesStopOccurrence and a pending snooze (snoozeUntil > afterExclusive). null = none. */
    fun nextRing(a: Alarm, g: AlarmGroup?, s: AlarmState, afterExclusive: Long, zone: ZoneId): Ring? =
        Sched.nextRing(a, g, s, afterExclusive, zone)

    /** The ring to arm for this alarm: [nextRing] after the watermark. Its instant may be <= now (due / late / missed). */
    fun pendingRing(a: Alarm, g: AlarmGroup?, s: AlarmState, zone: ZoneId): Ring? = nextRing(a, g, s, s.watermark, zone)

    /** Rings in (fromExclusive, toInclusive], ascending, at most [limit], assuming the user does nothing (no snoozes). */
    fun ringsBetween(a: Alarm, g: AlarmGroup?, s: AlarmState, fromExclusive: Long, toInclusive: Long, zone: ZoneId, limit: Int): List<Ring> {
        val out = ArrayList<Ring>()
        var st = s
        var cur = fromExclusive
        while (out.size < limit) {
            val r = Sched.nextRing(a, g, st, cur, zone) ?: break
            if (r.at > toInclusive) break
            out += r
            st = onRingFired(a, st, r) // consumes a pending snooze, pins a one-off, like the real ring would
            cur = r.at
        }
        return out
    }

    /** Earliest [pendingRing] over all alarms (ties: lower alarm id first). [states] missing an id = AlarmState(id). */
    fun earliest(alarms: List<Alarm>, groups: List<AlarmGroup>, states: Map<Long, AlarmState>, zone: ZoneId): Ring? {
        var best: Ring? = null
        for (a in alarms) {
            val g = if (a.groupId != 0L) groups.firstOrNull { it.id == a.groupId } else null
            val s = states[a.id] ?: AlarmState(a.id)
            val r = pendingRing(a, g, s, zone) ?: continue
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

    // ---------------------------------------------------------------- transitions (pure; return the new values)

    /** A brand-new alarm saved at [now]: armedAt = now, watermark = now (nothing before now rings). */
    fun onCreated(a: Alarm, now: Long): Pair<Alarm, AlarmState> =
        a.copy(armedAt = now) to AlarmState(alarmId = a.id, watermark = now)

    /** Switched on: enabled = true, armedAt = now, watermark = max(watermark, now), snooze + series-stop cleared,
     *  a stale skip (occurrence <= now) cleared. */
    fun onEnabled(a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> {
        val skip = if (skipStale(a, now)) 0L else a.skipOccurrence
        return a.copy(enabled = true, armedAt = now, skipOccurrence = skip) to rearmed(s, now)
    }

    /** Switched off: enabled = false, pending snooze cleared, skip cleared. */
    fun onDisabled(a: Alarm, s: AlarmState): Pair<Alarm, AlarmState> =
        a.copy(enabled = false, skipOccurrence = 0L) to s.copy(snoozeUntil = 0L)

    /** Edited. If any timing field changed (hour, minute, days, date, series, enabled false->true): armedAt = now,
     *  watermark = max(watermark, now), skip/snooze/series-stop cleared. Otherwise (label, sound, volume, ...) state
     *  is kept as is. The returned alarm is [new] with those adjustments.
     *  Lane A additions: enabled true->false behaves like [onDisabled]; a change of groupId, pausedUntil or
     *  skipOccurrence only advances the watermark to now (so passed candidates never come back as due rings). */
    fun onEdited(old: Alarm, new: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> {
        val timing = old.hour != new.hour || old.minute != new.minute || old.days != new.days ||
            old.date != new.date || old.series != new.series || (!old.enabled && new.enabled)
        if (timing) return new.copy(armedAt = now, skipOccurrence = 0L) to rearmed(s, now)
        if (old.enabled && !new.enabled) return onDisabled(new, s)
        if (old.groupId != new.groupId || old.pausedUntil != new.pausedUntil || old.skipOccurrence != new.skipOccurrence) {
            return new to onResumed(s, now)
        }
        return new to s
    }

    /** A group was switched on at [now] (or a paused alarm resumed): rings that fell while it was off never ring late. */
    fun onResumed(s: AlarmState, now: Long): AlarmState = s.copy(watermark = maxOf(s.watermark, now))

    private fun rearmed(s: AlarmState, now: Long): AlarmState = s.copy(
        watermark = maxOf(s.watermark, now), snoozeUntil = 0L, snoozeCount = 0,
        snoozeOccurrence = 0L, seriesStopOccurrence = 0L,
    )

    private fun skipStale(a: Alarm, t: Long): Boolean = a.skipOccurrence != 0L && a.skipOccurrence + Sched.span(a) <= t

    /** Skip next: skipOccurrence = the next base occurrence after max(now, watermark) that would otherwise ring
     *  (not paused). Returns null when nothing would ring (off, group off, finished). For a one-off this is the same
     *  as switching it off; callers use [dismissUpcoming] for one-offs.
     *  Lane A: a skip that is still active (not stale) is kept: the alarm is returned unchanged (UI offers cancel). */
    fun skipNext(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId): Alarm? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        val t = maxOf(now, s.watermark)
        if (a.skipOccurrence != 0L && !skipStale(a, t)) return a
        val o = if (a.repeating) {
            Sched.nextRepeating(a, t, zone, skipPaused = true)
        } else {
            Sched.oneOffOccurrence(a, s, zone).takeIf { it > t && !Sched.paused(a, it, zone) }
        }
        return o?.let { a.copy(skipOccurrence = it) }
    }

    /** Lane A (recommended): [skipNext] plus watermark = max(watermark, now) (kept before a ring that is already due).
     *  CAUTION for the frozen [skipNext]: replacing a skip whose occurrence has passed while the watermark is still
     *  before it makes that occurrence a due (late/missed) ring again; this overload can't. null = nothing to skip. */
    fun skipNextWithState(a: Alarm, g: AlarmGroup?, s: AlarmState, now: Long, zone: ZoneId): Pair<Alarm, AlarmState>? {
        val n = skipNext(a, g, s, now, zone) ?: return null
        return n to settled(s, pendingRing(a, g, s, zone), now)
    }

    /** watermark = max(watermark, now), but never at/after [due] when that ring is already due (<= now). */
    private fun settled(s: AlarmState, due: Ring?, now: Long): AlarmState {
        val to = if (due != null && due.at <= now) due.at - 1 else now
        return if (to > s.watermark) s.copy(watermark = to) else s
    }

    fun cancelSkip(a: Alarm): Alarm = a.copy(skipOccurrence = 0L)

    /** Lane A (recommended): [cancelSkip] plus watermark = max(watermark, now), so an occurrence that passed while it
     *  was skipped never comes back as a due ring. */
    fun cancelSkip(a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> = cancelSkip(a) to onResumed(s, now)

    /** Pause until [until] (resumes on that local date). null = resume now. */
    fun pause(a: Alarm, until: LocalDate?): Alarm = a.copy(pausedUntil = until)

    /** Lane A (recommended): [pause] plus watermark = max(watermark, now) (resuming never rings paused-over
     *  occurrences late). */
    fun pause(a: Alarm, s: AlarmState, until: LocalDate?, now: Long): Pair<Alarm, AlarmState> =
        pause(a, until) to onResumed(s, now)

    /** [ring] started ringing: watermark = ring.at; a pending snooze is consumed; a ring of a new occurrence resets
     *  the snooze counter (snoozeOccurrence = ring.occurrence, snoozeCount = 0). */
    fun onRingFired(a: Alarm, s: AlarmState, ring: Ring): AlarmState =
        forOccurrence(s, ring).copy(watermark = maxOf(s.watermark, ring.at), snoozeUntil = 0L)

    /** Whether the ringing [ring] may be snoozed (snoozeMin > 0 and snoozes left for this occurrence). */
    fun canSnooze(a: Alarm, s: AlarmState, ring: Ring): Boolean {
        if (a.snoozeMin <= 0) return false
        val used = if (s.snoozeOccurrence == ring.occurrence) s.snoozeCount else 0
        return a.snoozeMax < 0 || used < a.snoozeMax
    }

    /** The user (or auto-silence, or the missed path) resolved [ring] at [now]:
     *  SNOOZE -> snoozeUntil = now + snoozeMin min, snoozeCount + 1 (falls back to DISMISS when [canSnooze] is false);
     *  DISMISS -> pending snooze cleared; DISMISS_STOP_SERIES -> also seriesStopOccurrence = ring.occurrence;
     *  MISSED -> watermark = max(watermark, ring.at), pending snooze cleared.
     *  Afterwards a one-off with no further ring and no pending snooze is switched off (enabled = false).
     *  Lane A: every outcome also does watermark = max(watermark, ring.at) and the snooze-counter/pin bookkeeping of
     *  [onRingFired] (the missed path may resolve a ring that never fired); the group is ignored for "further ring". */
    fun onRingResolved(a: Alarm, g: AlarmGroup?, s: AlarmState, ring: Ring, outcome: RingOutcome, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> {
        var st = forOccurrence(s, ring).let { it.copy(watermark = maxOf(it.watermark, ring.at)) }
        val out = if (outcome == RingOutcome.SNOOZE && !canSnooze(a, st, ring)) RingOutcome.DISMISS else outcome
        st = when (out) {
            RingOutcome.SNOOZE -> st.copy(snoozeUntil = now + a.snoozeMin * MINUTE, snoozeCount = st.snoozeCount + 1)
            RingOutcome.DISMISS -> st.copy(snoozeUntil = 0L)
            RingOutcome.DISMISS_STOP_SERIES -> st.copy(snoozeUntil = 0L, seriesStopOccurrence = ring.occurrence)
            RingOutcome.MISSED -> st.copy(snoozeUntil = 0L)
        }
        return switchOffIfDone(a, st, zone, st.watermark) to st
    }

    /** "Dismiss now" / "Skip" on the upcoming notification, before [ring] rings: a pending snooze ring -> snooze
     *  cleared; a repeating alarm -> skipOccurrence = ring.occurrence; a one-off -> switched off.
     *  Lane A: for a repeating alarm's SERIES ring (its main ring already passed) the rest of that series is stopped
     *  (seriesStopOccurrence) so a skip of a later occurrence is not overwritten; after clearing a snooze, a one-off
     *  with nothing left to ring is switched off; the watermark advances to now (never to/after [ring]). */
    fun dismissUpcoming(a: Alarm, g: AlarmGroup?, s: AlarmState, ring: Ring, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> {
        // Settle the watermark first (never past [ring]): replacing a skip whose occurrence passed un-rung must not
        // make that occurrence due again.
        val s1 = settled(s, ring.takeIf { it.at <= now }, now)
        return when {
            ring.kind == RingKind.SNOOZE -> {
                val st = s1.copy(snoozeUntil = 0L)
                switchOffIfDone(a, st, zone, maxOf(st.watermark, now)) to st
            }
            a.oneOff -> onDisabled(a, s1)
            ring.kind == RingKind.MAIN -> a.copy(skipOccurrence = ring.occurrence) to s1
            else -> a to s1.copy(seriesStopOccurrence = ring.occurrence)
        }
    }

    /** The wall clock or the time zone changed (TIME_SET / TIMEZONE_CHANGED): watermark = max(watermark, now), so
     *  nothing that is now in the past rings. Pending snoozes (absolute) are kept. */
    fun onClockChanged(s: AlarmState, now: Long): AlarmState = s.copy(watermark = maxOf(s.watermark, now))

    /** One-off with no pending ring and no pending snooze (repeating alarms are never finished).
     *  Lane A: judged after the watermark with the group ignored (a one-off in a switched-off group is not finished). */
    fun isFinished(a: Alarm, g: AlarmGroup?, s: AlarmState, zone: ZoneId): Boolean =
        a.oneOff && Sched.nextRing(a, null, s, s.watermark, zone) == null

    /** Housekeeping: clears a skip whose occurrence is <= now and a pause whose date is <= today in [zone].
     *  Lane A: "stale" includes the series span (skip: occurrence + span <= now; pause: now >= start of that date +
     *  span). CAUTION: without the state this can't know the watermark; if the watermark is still before the skipped /
     *  paused-over occurrence it would come back as a due ring. Prefer [pruneStale] (a, s, now, zone). */
    fun pruneStale(a: Alarm, now: Long, zone: ZoneId): Alarm {
        val skip = if (skipStale(a, now)) 0L else a.skipOccurrence
        val p = a.pausedUntil
        val pause = if (p != null && now >= Sched.startOfDay(p, zone) + Sched.span(a)) null else p
        return if (skip == a.skipOccurrence && pause == p) a else a.copy(skipOccurrence = skip, pausedUntil = pause)
    }

    /** Lane A (recommended): [pruneStale] judged at min(now, watermark): only clears what can no longer affect any
     *  ring, so it never changes what rings. */
    fun pruneStale(a: Alarm, s: AlarmState, now: Long, zone: ZoneId): Alarm = pruneStale(a, minOf(now, s.watermark), zone)

    private fun forOccurrence(s: AlarmState, ring: Ring): AlarmState =
        if (s.snoozeOccurrence != ring.occurrence) s.copy(snoozeOccurrence = ring.occurrence, snoozeCount = 0) else s

    /** A one-off with no ring left after [after] (group ignored) is switched off. */
    private fun switchOffIfDone(a: Alarm, st: AlarmState, zone: ZoneId, after: Long): Alarm =
        if (a.oneOff && a.enabled && Sched.nextRing(a, null, st, after, zone) == null) a.copy(enabled = false) else a
}
