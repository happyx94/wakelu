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
 * 0.2 (lane E), modelled from SPEC_0.2 §8 directly: days off (dynamic set of local epoch days), the series span clamp,
 * HOURLY skips of ONE ring (skipRing), the wake-up check (prompt / re-ring / confirm / cap) and sunrise.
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
class OA(val id: Long, val offSet: Set<Long>) {
    var hour = 0; var minute = 0; var days = 0; var date: LocalDate? = null
    var enabled = true; var groupId = 0L; var armedAt = 0L; var skip = 0L; var pause: LocalDate? = null
    var serInt = 0; var serCountRaw = 0; var serStyle = 0; var snoozeMin = 5; var snoozeMax = 3
    var snoozeAt = 0L; var snoozeOcc = 0L; var snoozeCount = 0; var stop = 0L
    /** 0.2 */
    var skipDaysOff = false; var wakeMin = 0; var sunriseMin = 0; var isTest = false
    /** 0.2: the ONE skipped ring instant of an "every N hours" alarm (0 = none). */
    var skipRing = 0L
    /** 0.2 wake-up check: pending prompt / re-ring (0 = none) and the chain's occurrence + count. */
    var wakePrompt = 0L; var wakeRing = 0L; var wakeOcc = 0L; var wakeCount = 0
    /** One-off: a ring of the current arming happened (its occurrence is fixed). */
    var pinned = false
    /** L0-E: one-off pinned to an occurrence still AHEAD (an answer to a ring of an earlier arming belongs to the new
     *  occurrence, SPEC_0.2 "when in doubt, the alarm rings"): its base occurrence is exactly this instant, in every
     *  zone (0 = none; set only together with [pinned]; cleared by an arming). */
    var fixedOcc = 0L
    /** One-off: its base occurrence has been reached (it can't occur again in this arming). */
    var consumed = false
    /** Known occurrences (instants) whose series may still ring. */
    var occs = ArrayList<Long>()

    val hm: Int get() = hour * 60 + minute
    val repeating: Boolean get() = days != 0
    /** §8 clamp: at most floor(1439 / interval) series rings (span < 24 h), both styles. */
    val serCount: Int get() = if (serInt <= 0 || serCountRaw <= 0) 0 else minOf(serCountRaw, 1439 / serInt)
    val step: Long get() = serInt * M
    val span: Long get() = serInt.toLong() * serCount * M
    val hourly: Boolean get() = serStyle == 1 && serCount > 0

    fun clearWake() { wakePrompt = 0L; wakeRing = 0L }
}
