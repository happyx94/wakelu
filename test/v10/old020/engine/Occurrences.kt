// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/engine/Occurrences.kt (sha256 3ad1a8b4bcdc8544), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.engine

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/*
 * Engine internals (lane A 0.1, lane E 0.2): occurrence enumeration and the next-ring search behind Engine.nextRing & co.
 * PURE KOTLIN (java.time only). Never minute-scans: repeating alarms iterate local dates (normally <= 9 dates; a pause
 * jumps straight to pausedUntil; days off cost one date each). Safety bound: at most MAX_SCAN_DAYS dates per search.
 *
 * Definitions used throughout (see engine.md and engine.md):
 *  - occurrence O = Engine.instantFor(D, hour, minute) for an eligible local date D;
 *  - series = Alarm.series with count CLAMPED to floor(Series.MAX_SPAN_MIN / intervalMin) (0.2, both styles); span =
 *    intervalMin * clampedCount minutes (0 without a valid series); occurrence O owns rings O + i*interval, i = 0..count
 *    (absolute minutes, so a series crossing a DST change keeps its spacing);
 *  - O is EXCLUDED (the whole occurrence, series rings included) when O == skipOccurrence, or the local date of O in the
 *    zone passed in is before pausedUntil ("paused"), or (0.2) alarm.skipDaysOff && off.isOff(local date of O) for a
 *    REPEATING alarm (R5b M3: one-offs never skip days off);
 *  - (0.2) a single MAIN or SERIES ring whose instant == Alarm.skipRingAt is passed over (the occurrence's other rings
 *    stay); a pending snooze / wake-up-check ring is never affected by skips, pauses or days off;
 *  - a one-off is PINNED once any ring of it fired or was resolved (state.snoozeOccurrence != 0, reset by
 *    onCreated/onEnabled/timing edits): its only occurrence is then state.snoozeOccurrence, so a time-zone hop can't
 *    make it ring a second "main" ring at the new zone's hh:mm.
 */
internal object Sched {
    const val MIN = 60_000L

    /** Max local dates examined in one search (a repeating alarm always finds one within 15 dates of its start, unless
     *  days off cover more than that: a > 400-day run of days off means "no ring found"). R5b N4: the search starts at
     *  the watermark, so the Android layer must, at least once a day, settle every alarm with the state-aware
     *  Engine.onCalendarChanged(a, g, s, now, zone, off) (moves the watermark to now, never past a due ring) and re-arm;
     *  worst-case cost measured ~10 ms per earliest(50 alarms) on a JVM box, so compute off the main thread. */
    const val MAX_SCAN_DAYS = 400

    fun instantFor(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): Long {
        val ldt = LocalDateTime.of(date, LocalTime.of(hour, minute))
        val rules = zone.rules
        val offsets = rules.getValidOffsets(ldt)
        if (offsets.isEmpty()) {
            // DST gap: the first valid instant after the gap = the transition instant.
            val tr = rules.getTransition(ldt) ?: return ldt.atZone(zone).toInstant().toEpochMilli()
            return tr.instant.toEpochMilli()
        }
        // Normal (1 offset) or overlap (2 offsets): the earlier instant.
        var best = Long.MAX_VALUE
        for (o in offsets) {
            val e = ldt.toEpochSecond(o) * 1000L
            if (e < best) best = e
        }
        return best
    }

    fun localDate(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    fun startOfDay(d: LocalDate, zone: ZoneId): Long = d.atStartOfDay(zone).toInstant().toEpochMilli()

    /** The alarm's series with the 0.2 span clamp applied (count = min(count, MAX_SPAN_MIN / intervalMin)), or null when
     *  it has none / it is invalid (interval <= 0, count <= 0, or interval > MAX_SPAN_MIN). */
    fun validSeries(a: Alarm): Series? {
        val s = a.series ?: return null
        if (s.intervalMin <= 0 || s.count <= 0) return null
        val c = minOf(s.count, Series.MAX_SPAN_MIN / s.intervalMin)
        if (c <= 0) return null
        return if (c == s.count) s else s.copy(count = c)
    }

    /** 0.2: an HOURLY ("every N hours") alarm with a valid series: skip next / "Dismiss now" act on ONE ring. */
    fun hourly(a: Alarm): Boolean = validSeries(a)?.style == Series.HOURLY

    fun span(a: Alarm): Long = validSeries(a)?.let { it.intervalMin.toLong() * it.count * MIN } ?: 0L

    /** First hh:mm instant (any weekday) strictly after [after]. */
    fun firstAfter(a: Alarm, after: Long, zone: ZoneId): Long {
        var d = localDate(after, zone).minusDays(1)
        var o = instantFor(d, a.hour, a.minute, zone)
        var n = 0
        while (o <= after && n++ < 8) {
            d = d.plusDays(1)
            o = instantFor(d, a.hour, a.minute, zone)
        }
        return o
    }

    /** The base occurrence of a one-off, ignoring state: its date, or the first hh:mm after armedAt. */
    fun oneOffOccurrence(a: Alarm, zone: ZoneId): Long =
        a.date?.let { instantFor(it, a.hour, a.minute, zone) } ?: firstAfter(a, a.armedAt, zone)

    /** One-off occurrence honoring the pin (see header). */
    fun oneOffOccurrence(a: Alarm, s: AlarmState, zone: ZoneId): Long =
        if (s.snoozeOccurrence != 0L) s.snoozeOccurrence else oneOffOccurrence(a, zone)

    fun paused(a: Alarm, o: Long, zone: ZoneId): Boolean {
        val p = a.pausedUntil ?: return false
        return localDate(o, zone) < p
    }

    /** 0.2: occurrence [o] falls on a day off and the alarm skips days off. R5b M3 (coordinator ruling): a ONE-OFF
     *  (dated or dateless) never skips days off — its skipDaysOff flag is ignored, so the morning the user explicitly set
     *  always rings (no silent "finished but enabled" zombie). */
    fun dayOff(a: Alarm, o: Long, zone: ZoneId, off: DaysOff): Boolean =
        a.skipDaysOff && !a.oneOff && off !== DaysOff.NONE && off.isOff(localDate(o, zone))

    fun excluded(a: Alarm, o: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Boolean =
        (a.skipOccurrence != 0L && o == a.skipOccurrence) || paused(a, o, zone) || dayOff(a, o, zone, off)

    /** First local date to examine for a repeating alarm when looking for occurrences after [from]. */
    private fun startDate(a: Alarm, from: Long, zone: ZoneId): LocalDate {
        var d = localDate(from, zone).minusDays(1)
        val p = a.pausedUntil
        if (p != null && p.minusDays(1) > d) d = p.minusDays(1)
        return d
    }

    /** Next base occurrence of a repeating alarm strictly after [after]; [skipPaused] also passes over paused ones and
     *  (0.2) ones on a day off ([off]) — the skip-next target. */
    fun nextRepeating(a: Alarm, after: Long, zone: ZoneId, skipPaused: Boolean, off: DaysOff = DaysOff.NONE): Long? {
        var d = if (skipPaused) startDate(a, after, zone) else localDate(after, zone).minusDays(1)
        for (n in 0..MAX_SCAN_DAYS) {
            if (Days.has(a.days, d.dayOfWeek)) {
                val o = instantFor(d, a.hour, a.minute, zone)
                if (o > after && !(skipPaused && (paused(a, o, zone) || dayOff(a, o, zone, off)))) return o
            }
            d = d.plusDays(1)
        }
        return null
    }

    /** Earliest MAIN/SERIES ring of occurrence [o] strictly after [after] (occurrence exclusions already checked), or
     *  null. 0.2: the ring at Alarm.skipRingAt is passed over (main -> series ring 1; series ring i -> i + 1). */
    fun ringOf(a: Alarm, s: AlarmState, o: Long, after: Long): Ring? {
        val skip = a.skipRingAt
        if (o > after && o != skip) return Ring(a.id, o, o, 0, RingKind.MAIN)
        val ser = validSeries(a) ?: return null
        if (s.seriesStopOccurrence == o) return null
        val step = ser.intervalMin * MIN
        // smallest i >= 1 with o + i*step > after
        var i = if (o > after) 1L else (after - o) / step + 1
        if (skip != 0L && o + i * step == skip) i++
        if (i > ser.count) return null
        return Ring(a.id, o + i * step, o, i.toInt(), RingKind.SERIES)
    }

    /** Earliest MAIN/SERIES ring strictly after [after] (no enabled/group/snooze/wake checks). */
    fun nextBaseRing(a: Alarm, s: AlarmState, after: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Ring? {
        val from = after - span(a) // an occurrence o can still own a ring after [after] only if o > from
        if (a.oneOff) {
            val o = oneOffOccurrence(a, s, zone)
            if (o <= from || excluded(a, o, zone, off)) return null
            return ringOf(a, s, o, after)
        }
        var d = startDate(a, from, zone)
        var best: Ring? = null
        for (n in 0..MAX_SCAN_DAYS) {
            if (Days.has(a.days, d.dayOfWeek)) {
                val o = instantFor(d, a.hour, a.minute, zone)
                if (o > after && best != null && best.at < o) break
                if (o > from && !excluded(a, o, zone, off)) {
                    val r = ringOf(a, s, o, after)
                    // Same instant (0.2: a long series can reach the next occurrence on a 23-hour day): a MAIN ring
                    // wins (the new day's alarm: its sunrise, snooze budget, wake-up check); otherwise the earlier
                    // occurrence's ring. One ring either way; firing it passes the other (watermark).
                    if (r != null && (best == null || r.at < best.at || (r.at == best.at && r.kind == RingKind.MAIN))) best = r
                    // Its main ring: every later occurrence rings later still. (0.2: if its main ring was passed over
                    // by skipRingAt, a later occurrence may still ring earlier than its series ring -> keep looking;
                    // the check at the top of the loop ends the search.)
                    if (o > after && r != null && r.kind == RingKind.MAIN) break
                }
            }
            d = d.plusDays(1)
        }
        return best
    }

    /** Engine.nextRing: base ring vs pending snooze vs pending wake-up-check ring. Same-instant ties: MAIN/SERIES, then
     *  SNOOZE, then WAKE_CHECK (one ring; firing it consumes the others, see Engine.onRingFired). */
    fun nextRing(a: Alarm, g: AlarmGroup?, s: AlarmState, after: Long, zone: ZoneId, off: DaysOff = DaysOff.NONE): Ring? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        var best = nextBaseRing(a, s, after, zone, off)
        if (s.snoozeUntil > after && (best == null || s.snoozeUntil < best.at)) {
            best = Ring(a.id, s.snoozeUntil, s.snoozeOccurrence, -1, RingKind.SNOOZE)
        }
        if (s.wakeRingAt > after && (best == null || s.wakeRingAt < best.at)) {
            best = Ring(a.id, s.wakeRingAt, s.wakeOccurrence, -2, RingKind.WAKE_CHECK)
        }
        return best
    }
}
