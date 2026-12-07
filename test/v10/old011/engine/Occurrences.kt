// Wakelu 1.0 lane U: VERBATIM copy of old011 app/src/main/java/com/lulabs/wakelu/engine/Occurrences.kt (sha256 a5d42de65fc53592), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old011 (test-only).
package com.lulabs.wakelu.v10.old011.engine

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/*
 * Engine internals (lane A): occurrence enumeration and the next-ring search behind Engine.nextRing & co.
 * PURE KOTLIN (java.time only). Never minute-scans: repeating alarms iterate local dates (normally <= 9 dates; a pause
 * jumps straight to pausedUntil). Safety bound: at most MAX_SCAN_DAYS dates per search.
 *
 * Definitions used throughout (see engine.md):
 *  - occurrence O = Engine.instantFor(D, hour, minute) for an eligible local date D;
 *  - span = series.intervalMin * series.count minutes (0 without a series); occurrence O owns rings O + i*interval;
 *  - "paused" = the local date of the instant O in the zone passed in is before pausedUntil;
 *  - a one-off is PINNED once any ring of it fired or was resolved (state.snoozeOccurrence != 0, reset by
 *    onCreated/onEnabled/timing edits): its only occurrence is then state.snoozeOccurrence, so a time-zone hop can't
 *    make it ring a second "main" ring at the new zone's hh:mm.
 */
internal object Sched {
    const val MIN = 60_000L

    /** Max local dates examined in one search (a repeating alarm always finds one within 15 dates of its start). */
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

    fun validSeries(a: Alarm): Series? = a.series?.takeIf { it.intervalMin > 0 && it.count > 0 }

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

    fun excluded(a: Alarm, o: Long, zone: ZoneId): Boolean =
        (a.skipOccurrence != 0L && o == a.skipOccurrence) || paused(a, o, zone)

    /** First local date to examine for a repeating alarm when looking for occurrences after [from]. */
    private fun startDate(a: Alarm, from: Long, zone: ZoneId): LocalDate {
        var d = localDate(from, zone).minusDays(1)
        val p = a.pausedUntil
        if (p != null && p.minusDays(1) > d) d = p.minusDays(1)
        return d
    }

    /** Next base occurrence of a repeating alarm strictly after [after]; [skipPaused] also passes over paused ones. */
    fun nextRepeating(a: Alarm, after: Long, zone: ZoneId, skipPaused: Boolean): Long? {
        var d = if (skipPaused) startDate(a, after, zone) else localDate(after, zone).minusDays(1)
        for (n in 0..MAX_SCAN_DAYS) {
            if (Days.has(a.days, d.dayOfWeek)) {
                val o = instantFor(d, a.hour, a.minute, zone)
                if (o > after && !(skipPaused && paused(a, o, zone))) return o
            }
            d = d.plusDays(1)
        }
        return null
    }

    /** Earliest MAIN/SERIES ring of occurrence [o] strictly after [after] (exclusions already checked), or null. */
    fun ringOf(a: Alarm, s: AlarmState, o: Long, after: Long): Ring? {
        if (o > after) return Ring(a.id, o, o, 0, RingKind.MAIN)
        val ser = validSeries(a) ?: return null
        if (s.seriesStopOccurrence == o) return null
        val step = ser.intervalMin * MIN
        val i = (after - o) / step + 1 // smallest i >= 1 with o + i*step > after
        if (i > ser.count) return null
        return Ring(a.id, o + i * step, o, i.toInt(), RingKind.SERIES)
    }

    /** Earliest MAIN/SERIES ring strictly after [after] (no enabled/group/snooze checks). */
    fun nextBaseRing(a: Alarm, s: AlarmState, after: Long, zone: ZoneId): Ring? {
        val from = after - span(a) // an occurrence o can still own a ring after [after] only if o > from
        if (a.oneOff) {
            val o = oneOffOccurrence(a, s, zone)
            if (o <= from || excluded(a, o, zone)) return null
            return ringOf(a, s, o, after)
        }
        var d = startDate(a, from, zone)
        var best: Ring? = null
        for (n in 0..MAX_SCAN_DAYS) {
            if (Days.has(a.days, d.dayOfWeek)) {
                val o = instantFor(d, a.hour, a.minute, zone)
                if (o > after && best != null && best.at <= o) break
                if (o > from && !excluded(a, o, zone)) {
                    val r = ringOf(a, s, o, after)
                    if (r != null && (best == null || r.at < best.at)) best = r
                    if (o > after) break // its main ring; every later occurrence is later still
                }
            }
            d = d.plusDays(1)
        }
        return best
    }

    /** Engine.nextRing: base ring vs pending snooze; a tie goes to the MAIN/SERIES ring (it consumes the snooze). */
    fun nextRing(a: Alarm, g: AlarmGroup?, s: AlarmState, after: Long, zone: ZoneId): Ring? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        val base = nextBaseRing(a, s, after, zone)
        if (s.snoozeUntil > after && (base == null || s.snoozeUntil < base.at)) {
            return Ring(a.id, s.snoozeUntil, s.snoozeOccurrence, -1, RingKind.SNOOZE)
        }
        return base
    }
}
