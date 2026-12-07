package com.lulabs.wakelu.clocks.world

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * Wakelu 0.4 "Clocks", lane E2: world-clock row math. PURE KOTLIN (java.time only; no android.*, no org.json).
 * Every function is pure: callers pass the instant (`epochMs`) and both zones; nothing reads the clock or the default
 * zone. Cheap enough to call per frame while the converter strip is being dragged (no allocation-heavy paths:
 * offsets come straight from ZoneRules, dates from epoch-day arithmetic).
 *
 * Definitions (all tested against brute-force oracles in test/jvm/clocks_world):
 *  - offsetVsHomeMin = (city UTC offset - home UTC offset) at the instant, in minutes. Can be a 15/30/45-minute value
 *    (Kathmandu +5:45, Lord Howe, Chatham). Truncates toward zero for historic second-precision offsets (pre-1972 LMT);
 *    every offset from 2000 on is a whole number of minutes.
 *  - dayDelta = city local date - home local date. BOUND (proved in the tests from tzdb itself): every UTC offset in
 *    use 2000-2040 lies in [-12:00, +14:00], so city-home offsets differ by at most 26 h and
 *    dayDelta = floor((homeSecondOfDay + delta) / 86400) lies in [-2, +2]. It is +/-1 or 0 whenever |delta| <= 24 h
 *    (every pair involving UTC, LA or Taipei as home); +/-2 needs |delta| > 24 h, e.g. home Pago Pago (-11) with city
 *    Kiritimati (+14) during the home's last hour of the day. The UI must therefore handle +/-2 ("in 2 days").
 *  - nextTransition = the zone's next UTC-offset change strictly after the instant and at most `withinDays` days after
 *    it (from ZoneRules.nextTransition; ZoneRules only reports real wall-offset changes, so offsetBefore != offsetAfter
 *    always). kind = DST_START when DST goes off -> on, DST_END when on -> off, else OFFSET_CHANGE (a zone changing its
 *    standard time, or a DST-to-DST jump such as Apia skipping 2011-12-30). DST status = ZoneRules.isDaylightSavings
 *    (offset != standard offset), so Lord Howe's 30-minute DST is a normal DST_START / DST_END.
 *  - homeChangesToo = the outlook that tells a row whether its "offset vs home" will change soon: the city's next
 *    transition, the home's next transition when that comes first (or at the same instant), and the first instant in
 *    the window at which offsetVsHome really changes (simultaneous changes such as London/Paris cancel out).
 */

/** What a zone transition does to daylight saving time. */
enum class TransitionKind {
    /** Daylight saving time begins (clocks go forward; 30 min at Lord Howe). */
    DST_START,
    /** Daylight saving time ends (clocks go back). */
    DST_END,
    /** The UTC offset changes without a DST on/off switch (a zone changing its standard time, a DST-to-DST jump). */
    OFFSET_CHANGE,
}

/**
 * One UTC-offset change of a zone.
 * @property atEpochMs the instant of the change (the first instant with [offsetAfterSec]).
 * @property offsetBeforeSec UTC offset in seconds just before the change.
 * @property offsetAfterSec UTC offset in seconds from the change on (never equal to [offsetBeforeSec]).
 * @property kind DST start / end / other offset change.
 * @property localDateAfter the zone's local date at [atEpochMs] (wall clock after the change) — the date to show in
 *   "DST ends Sun, Nov 1".
 */
data class Transition(
    val atEpochMs: Long,
    val offsetBeforeSec: Int,
    val offsetAfterSec: Int,
    val kind: TransitionKind,
    val localDateAfter: LocalDate,
) {
    /** offsetAfter - offsetBefore in seconds (positive = clocks go forward). */
    val deltaSec: Int get() = offsetAfterSec - offsetBeforeSec

    /** The zone's wall-clock time just after the change (e.g. 03:00 on LA's spring-forward day). */
    val localDateTimeAfter: LocalDateTime
        get() = LocalDateTime.ofEpochSecond(Math.floorDiv(atEpochMs, 1000L), 0, ZoneOffset.ofTotalSeconds(offsetAfterSec))

    /** The zone's wall-clock time at the change, read with the old offset (e.g. 02:00 on LA's spring-forward day). */
    val localDateTimeBefore: LocalDateTime
        get() = LocalDateTime.ofEpochSecond(Math.floorDiv(atEpochMs, 1000L), 0, ZoneOffset.ofTotalSeconds(offsetBeforeSec))
}

/** Who causes the next change of a row's "offset vs home". */
enum class ChangeSource { CITY, HOME, BOTH }

/**
 * The DST outlook of one world-clock row over the window (see [WorldMath.homeChangesToo]).
 * @property city the city's next transition within the window, or null.
 * @property home the home zone's next transition within the window, reported only when it comes before the city's
 *   transition or at the same instant (or the city has none in the window); else null.
 * @property changeAtEpochMs the first instant in (now, now + window] at which offsetVsHome changes; null = it does not
 *   change in the window (no transitions, or simultaneous ones that cancel out).
 * @property offsetVsHomeAfterMin offsetVsHome from [changeAtEpochMs] on; null when [changeAtEpochMs] is null.
 * @property changedBy whose transition(s) happen at [changeAtEpochMs]; null when [changeAtEpochMs] is null.
 */
data class DstOutlook(
    val city: Transition?,
    val home: Transition?,
    val changeAtEpochMs: Long?,
    val offsetVsHomeAfterMin: Int?,
    val changedBy: ChangeSource?,
)

/**
 * Everything one world-clock row needs at one instant (see [WorldMath.row]).
 * @property localDateTime the city's wall-clock time.
 * @property offsetVsHomeMin city offset - home offset, minutes.
 * @property dayDelta city local date - home local date (-2..+2; see the bound in the file header).
 * @property outlook next DST / offset changes relevant to this row within the window.
 */
data class WorldRow(
    val localDateTime: LocalDateTime,
    val offsetVsHomeMin: Int,
    val dayDelta: Int,
    val outlook: DstOutlook,
)

/** Pure world-clock math. See the file header for exact definitions. */
object WorldMath {
    /** Default look-ahead for "next DST change" (SPEC §5: shown when within 60 days). */
    const val DEFAULT_WINDOW_DAYS = 60
    const val DAY_MS = 86_400_000L
    private const val DAY_SEC = 86_400L

    /** Upper bound on transitions examined per zone per window (real zones have <= 4 in 60 days; Morocco has 2). */
    private const val MAX_TRANSITIONS_PER_WINDOW = 32

    /** The zone's UTC offset in seconds at the instant. */
    fun offsetSec(zone: ZoneId, epochMs: Long): Int = zone.rules.getOffset(Instant.ofEpochMilli(epochMs)).totalSeconds

    /** The zone's standard (non-DST) UTC offset in seconds at the instant. */
    fun standardOffsetSec(zone: ZoneId, epochMs: Long): Int =
        zone.rules.getStandardOffset(Instant.ofEpochMilli(epochMs)).totalSeconds

    /** True when the zone observes daylight saving time at the instant. */
    fun isDst(zone: ZoneId, epochMs: Long): Boolean = zone.rules.isDaylightSavings(Instant.ofEpochMilli(epochMs))

    /** City UTC offset minus home UTC offset at the instant, in minutes (e.g. Tokyo vs LA in winter = +1020). */
    fun offsetVsHomeMin(cityZone: ZoneId, homeZone: ZoneId, epochMs: Long): Int =
        (offsetSec(cityZone, epochMs) - offsetSec(homeZone, epochMs)) / 60

    /** City local date minus home local date at the instant: -1 / 0 / +1, or +/-2 when the zones are > 24 h apart. */
    fun dayDelta(cityZone: ZoneId, homeZone: ZoneId, epochMs: Long): Int {
        val sec = Math.floorDiv(epochMs, 1000L)
        val cityDay = Math.floorDiv(sec + offsetSec(cityZone, epochMs), DAY_SEC)
        val homeDay = Math.floorDiv(sec + offsetSec(homeZone, epochMs), DAY_SEC)
        return (cityDay - homeDay).toInt()
    }

    /** The zone's wall-clock date and time at the instant (millisecond precision). */
    fun localDateTime(zone: ZoneId, epochMs: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone)

    /**
     * The zone's next UTC-offset change strictly after [epochMs] and no later than [epochMs] + [withinDays] days, or null
     * (fixed-offset zones, zones without DST, or nothing in the window). [withinDays] < 0 is treated as 0.
     */
    fun nextTransition(zone: ZoneId, epochMs: Long, withinDays: Int = DEFAULT_WINDOW_DAYS): Transition? =
        nextUntil(zone, epochMs, windowEnd(epochMs, withinDays))

    /** All of the zone's transitions in (epochMs, epochMs + withinDays], in time order (normally 0-2). */
    fun transitionsWithin(zone: ZoneId, epochMs: Long, withinDays: Int = DEFAULT_WINDOW_DAYS): List<Transition> {
        val limit = windowEnd(epochMs, withinDays)
        val out = ArrayList<Transition>(2)
        var t = epochMs
        while (out.size < MAX_TRANSITIONS_PER_WINDOW) {
            val tr = nextUntil(zone, t, limit) ?: break
            out += tr
            t = tr.atEpochMs
        }
        return out
    }

    /** The next transition strictly after [epochMs] and at or before [limitMs], or null. */
    private fun nextUntil(zone: ZoneId, epochMs: Long, limitMs: Long): Transition? {
        val rules = zone.rules
        val tr = rules.nextTransition(Instant.ofEpochMilli(epochMs)) ?: return null
        val at = tr.instant
        val atMs = at.toEpochMilli()
        if (atMs <= epochMs || atMs > limitMs) return null
        val dstBefore = rules.isDaylightSavings(at.minusSeconds(1))
        val dstAfter = rules.isDaylightSavings(at)
        val kind = when {
            !dstBefore && dstAfter -> TransitionKind.DST_START
            dstBefore && !dstAfter -> TransitionKind.DST_END
            else -> TransitionKind.OFFSET_CHANGE
        }
        val after = tr.offsetAfter
        val localDate = LocalDate.ofEpochDay(Math.floorDiv(at.epochSecond + after.totalSeconds, DAY_SEC))
        return Transition(atMs, tr.offsetBefore.totalSeconds, after.totalSeconds, kind, localDate)
    }

    /**
     * The row's DST outlook (see [DstOutlook]): the city's next transition, the home's next transition when it is not
     * later than the city's, and the first instant in the window at which offsetVsHome actually changes.
     */
    fun homeChangesToo(cityZone: ZoneId, homeZone: ZoneId, epochMs: Long, withinDays: Int = DEFAULT_WINDOW_DAYS): DstOutlook {
        val cityList = transitionsWithin(cityZone, epochMs, withinDays)
        val homeList = transitionsWithin(homeZone, epochMs, withinDays)
        val city = cityList.firstOrNull()
        val homeFirst = homeList.firstOrNull()
        val home = if (homeFirst != null && (city == null || homeFirst.atEpochMs <= city.atEpochMs)) homeFirst else null
        val start = offsetVsHomeMin(cityZone, homeZone, epochMs)
        // Merge both lists; at each distinct instant re-evaluate offsetVsHome (simultaneous changes may cancel).
        val instants = java.util.TreeSet<Long>()
        for (t in cityList) instants += t.atEpochMs
        for (t in homeList) instants += t.atEpochMs
        for (at in instants) {
            val v = offsetVsHomeMin(cityZone, homeZone, at)
            if (v != start) {
                val byCity = cityList.any { it.atEpochMs == at }
                val byHome = homeList.any { it.atEpochMs == at }
                val src = when {
                    byCity && byHome -> ChangeSource.BOTH
                    byCity -> ChangeSource.CITY
                    else -> ChangeSource.HOME
                }
                return DstOutlook(city, home, at, v, src)
            }
        }
        return DstOutlook(city, home, null, null, null)
    }

    /** One call for a whole row: local time, offset vs home, day delta and the DST outlook. */
    fun row(cityZone: ZoneId, homeZone: ZoneId, epochMs: Long, withinDays: Int = DEFAULT_WINDOW_DAYS): WorldRow = WorldRow(
        localDateTime(cityZone, epochMs),
        offsetVsHomeMin(cityZone, homeZone, epochMs),
        dayDelta(cityZone, homeZone, epochMs),
        homeChangesToo(cityZone, homeZone, epochMs, withinDays),
    )

    /**
     * Splits a signed minute offset for labels: sign (-1 / 0 / +1), whole hours and remaining minutes, e.g.
     * -570 -> (-1, 9, 30) for "9 hr 30 min behind" / 「慢 9 小時 30 分」.
     */
    fun splitOffset(offsetMin: Int): Triple<Int, Int, Int> {
        val sign = Integer.signum(offsetMin)
        val abs = Math.abs(offsetMin)
        return Triple(sign, abs / 60, abs % 60)
    }

    private fun windowEnd(epochMs: Long, withinDays: Int): Long {
        val d = Math.max(0, withinDays).toLong()
        val end = epochMs + d * DAY_MS
        return if (end < epochMs) Long.MAX_VALUE else end
    }
}
