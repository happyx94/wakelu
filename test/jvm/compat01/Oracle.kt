package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * ORACLE (property test): an independent brute-force model. It never calls Engine or Sched. Its only time-zone input
 * is ZoneRules.getOffset(Instant) sampled once per UTC minute into a table (a different java.time path than the
 * engine's getValidOffsets/getTransition). A base occurrence of hh:mm on local date D is the FIRST UTC minute at
 * which the zone's wall clock reaches D@hh:mm (running maximum of local time >= target): this is exactly
 * "local(t-1) < target <= local(t), first crossing only" — the transition instant in a gap, the earlier instant
 * in an overlap — and it does not depend on the alarm's history (edits / hops can't re-open a crossed target).
 */
class ZoneTable(val zone: ZoneId, val startMin: Long, val endMin: Long) {
    val n: Int = (endMin - startMin).toInt()
    private val local = LongArray(n)
    private val runMax = LongArray(n)

    init {
        var mx = Long.MIN_VALUE
        for (k in 0 until n) {
            val u = startMin + k
            val off = zone.rules.getOffset(Instant.ofEpochSecond(u * 60)).totalSeconds
            require(off % 60 == 0) { "non-minute offset in $zone" }
            local[k] = u + off / 60
            if (local[k] > mx) mx = local[k]
            runMax[k] = mx
        }
    }

    private fun k(u: Long): Int {
        val k = u - startMin
        if (k < 1 || k >= n) throw IllegalStateException("UTC minute $u outside the oracle table of $zone")
        return k.toInt()
    }

    /** Local wall time at UTC minute [u], as minutes since the local epoch. */
    fun localMin(u: Long): Long = local[k(u)]

    /** Max local wall time over all minutes before [u]. */
    fun maxBefore(u: Long): Long = runMax[k(u) - 1]

    /** Local epoch day of instant [t] (ms). */
    fun localDay(t: Long): Long = Math.floorDiv(localMin(Math.floorDiv(t, M)), 1440L)

    /** First UTC minute (as ms) whose local wall time is >= [x]; Long.MAX_VALUE if beyond the table. */
    fun firstReach(x: Long): Long {
        if (runMax[n - 1] < x) return Long.MAX_VALUE
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (runMax[mid] >= x) hi = mid else lo = mid + 1
        }
        if (lo == 0) throw IllegalStateException("target $x reached before the table start ($zone)")
        return (startMin + lo) * M
    }
}

data class ORing(val id: Long, val at: Long, val occ: Long, val index: Int, val kind: RingKind) {
    override fun toString() = "$id|${iso(at)}|$kind|$index|${iso(occ)}"
}

/** Oracle alarm: definition + the oracle's own runtime model. */
class OA(val id: Long) {
    var hour = 0; var minute = 0; var days = 0; var date: LocalDate? = null
    var enabled = true; var groupId = 0L; var armedAt = 0L; var skip = 0L; var pause: LocalDate? = null
    var serInt = 0; var serCount = 0; var snoozeMin = 5; var snoozeMax = 3
    var snoozeAt = 0L; var snoozeOcc = 0L; var snoozeCount = 0; var stop = 0L
    /** One-off: a ring of the current arming happened (its occurrence is fixed). */
    var pinned = false
    /** One-off: its base occurrence has been reached (it can't occur again in this arming). */
    var consumed = false
    /** Known occurrences (instants) whose series may still ring. */
    var occs = ArrayList<Long>()

    val hm: Int get() = hour * 60 + minute
    val repeating: Boolean get() = days != 0
    val step: Long get() = serInt * M
    val span: Long get() = serInt.toLong() * serCount * M
}

object Oracle {
    fun weekdayBit(epochDay: Long): Int = 1 shl Math.floorMod(epochDay + 3, 7L).toInt() // 1970-01-01 = Thursday

    /** Base crossing of [a] at UTC minute [u]: the occurrence instant, or 0 (none / ineligible). */
    fun crossing(a: OA, u: Long, tz: ZoneTable, consumed: Boolean): Long {
        val loc = tz.localMin(u)
        val x = loc - Math.floorMod(loc - a.hm, 1440L)
        if (tz.maxBefore(u) >= x) return 0L
        val d = Math.floorDiv(x, 1440L)
        val ok = when {
            a.repeating -> (a.days and weekdayBit(d)) != 0
            a.date != null -> !consumed && d == a.date!!.toEpochDay()
            else -> !consumed && u * M > a.armedAt
        }
        return if (ok) u * M else 0L
    }

    fun paused(a: OA, o: Long, tz: ZoneTable): Boolean {
        val p = a.pause ?: return false
        return tz.localDay(o) < p.toEpochDay()
    }

    fun excluded(a: OA, o: Long, tz: ZoneTable): Boolean = (a.skip != 0L && o == a.skip) || paused(a, o, tz)

    /** Series index of a ring of occurrence [o] at [t], or -1. */
    fun seriesIdx(a: OA, o: Long, t: Long): Int {
        if (a.serInt <= 0 || o == a.stop) return -1
        val d = t - o
        if (d <= 0 || d % a.step != 0L) return -1
        val i = d / a.step
        return if (i in 1..a.serCount) i.toInt() else -1
    }

    /** The ring of [a] at whole minute [t] (series of known occurrences first, then a new main, then a snooze). */
    fun minuteRing(a: OA, t: Long, tz: ZoneTable, live: Boolean, occs: List<Long>, newOcc: Long): ORing? {
        if (!live) return null
        for (o in occs) {
            if (excluded(a, o, tz)) continue
            val i = seriesIdx(a, o, t)
            if (i > 0) return ORing(a.id, t, o, i, RingKind.SERIES)
        }
        if (newOcc != 0L && !excluded(a, newOcc, tz)) return ORing(a.id, t, newOcc, 0, RingKind.MAIN)
        if (a.snoozeAt == t) return ORing(a.id, t, a.snoozeOcc, -1, RingKind.SNOOZE)
        return null
    }

    /** Side-effect-free forward minute scan: the next ring of [a] strictly after [from], up to [until]. */
    fun lookahead(a: OA, from: Long, tz: ZoneTable, live: Boolean, until: Long): ORing? {
        if (!live) return null
        val occs = ArrayList(a.occs)
        var consumed = a.consumed
        val sn = if (a.snoozeAt > from) a.snoozeAt else 0L
        var u = Math.floorDiv(from, M) + 1
        while (u * M <= until) {
            val t = u * M
            if (sn != 0L && sn < t) return ORing(a.id, sn, a.snoozeOcc, -1, RingKind.SNOOZE)
            val no = crossing(a, u, tz, consumed)
            val r = minuteRing(a, t, tz, true, occs, no)
            if (r != null) return r
            if (no != 0L) {
                occs.add(no)
                if (!a.repeating) consumed = true
            }
            u++
        }
        return if (sn != 0L && sn <= until) ORing(a.id, sn, a.snoozeOcc, -1, RingKind.SNOOZE) else null
    }

    /** Next base occurrence strictly after [from] that is not paused (skip target), or 0. */
    fun nextBase(a: OA, from: Long, tz: ZoneTable, until: Long): Long {
        var consumed = a.consumed
        var u = Math.floorDiv(from, M) + 1
        while (u * M <= until) {
            val o = crossing(a, u, tz, consumed)
            if (o != 0L) {
                if (!paused(a, o, tz)) return o
                if (!a.repeating) consumed = true
            }
            u++
        }
        return 0L
    }

    /** Repeating: occurrences at or before [now] (first-reach instants) whose series could still ring after [now]. */
    fun pastOccurrences(a: OA, now: Long, tz: ZoneTable): ArrayList<Long> {
        val out = ArrayList<Long>()
        val today = tz.localDay(now)
        for (d in today - 2..today) {
            if ((a.days and weekdayBit(d)) == 0) continue
            val o = tz.firstReach(d * 1440 + a.hm)
            if (o <= now && o + a.span > now) out.add(o)
        }
        return out
    }

    /** One-off base occurrence in [tz]: its date's first reach, or the first hh:mm first-reach after armedAt. */
    fun oneOffOcc(a: OA, tz: ZoneTable): Long {
        val dt = a.date
        if (dt != null) return tz.firstReach(dt.toEpochDay() * 1440 + a.hm)
        val d0 = tz.localDay(a.armedAt)
        var best = Long.MAX_VALUE
        for (d in d0 - 1..d0 + 3) {
            val o = tz.firstReach(d * 1440 + a.hm)
            if (o > a.armedAt && o < best) best = o
        }
        return best
    }

    /** Recompute what the oracle knows about past occurrences after an arming or a zone change at [now]. */
    fun resetOccs(a: OA, now: Long, tz: ZoneTable) {
        if (a.repeating) {
            a.occs = pastOccurrences(a, now, tz)
            a.consumed = false
            return
        }
        val o = oneOffOcc(a, tz)
        a.occs = ArrayList()
        if (o <= now) {
            a.consumed = true
            if (o + a.span > now) a.occs.add(o)
        } else {
            a.consumed = false
        }
    }

    /** create / enable / timing edit at [now]. */
    fun arm(a: OA, now: Long, tz: ZoneTable) {
        a.armedAt = now
        a.snoozeAt = 0L; a.snoozeOcc = 0L; a.snoozeCount = 0; a.stop = 0L
        a.pinned = false
        resetOccs(a, now, tz)
    }
}
