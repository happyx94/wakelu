// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/daysoff/HolidayRules.kt (sha256 19d311b5e7d8218a), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.daysoff

import java.time.DayOfWeek
import java.time.LocalDate

/*
 * Lane C (Wakelu 0.2 "Days off"): the built-in US holiday rules behind Holidays.actual / Holidays.observed, and the
 * per-calendar-year lookup table behind DaysOffCalendar.isOff / reason. PURE KOTLIN (java.time only): no clock reads,
 * no android.*, deterministic.
 *
 * Rules (5 U.S.C. 6103(a); observed days per 5 U.S.C. 6103(b) + Executive Order 11582 sec. 3(a), as OPM applies them for
 * Monday-Friday employees):
 *   New Year's Day Jan 1 · Birthday of Martin Luther King, Jr. 3rd Monday of January · Washington's Birthday ("Presidents'
 *   Day") 3rd Monday of February · Memorial Day last Monday of May · Juneteenth June 19 (2021 on) · Independence Day July 4
 *   · Labor Day 1st Monday of September · Columbus Day 2nd Monday of October · Veterans Day Nov 11 · Thanksgiving 4th
 *   Thursday of November · Christmas Dec 25. Inauguration Day is NOT included (DC-area only, not a nationwide day off).
 *   Fixed-date ones: Saturday -> the Friday before, Sunday -> the Monday after (New Year's Day on a Saturday -> Fri Dec 31
 *   of the year before).
 *   Non-federal: Day after Thanksgiving = the Friday after Thanksgiving (never moves); Christmas Eve = the last weekday
 *   (Mon-Fri) strictly before Christmas's OBSERVED date (see Holidays.observed KDoc).
 *
 * Coverage: years MIN_YEAR..MAX_YEAR. 1986 is the first year the current federal list applies (MLK Day first observed
 * Jan 20, 1986; Veterans Day back on Nov 11 since 1978; Juneteenth is gated separately to 2021+). Outside the range every
 * lookup returns null = no holiday = the alarm rings (safety direction). Future changes to the law can't be predicted.
 *
 * Verified against OPM's published federal holiday tables for 2011-2030 (test/jvm/calendar/Main.kt, OPM_ROWS).
 */
internal object HolidayRules {
    const val MIN_YEAR = 1986
    const val MAX_YEAR = 9999

    /** Bit i of a holiday mask = KEYS[i]; KEYS is Holidays.ALL (display order), which is also reason()'s tie-break order
     *  (no two built-in holidays share an observed date with the current rules; the tests check 1986-2400). */
    val KEYS: Array<String> = Holidays.ALL.toTypedArray()
    private val INDEX: Map<String, Int> = HashMap<String, Int>().also { m -> KEYS.forEachIndexed { i, k -> m[k] = i } }

    /** Bit index of [key], or -1 for an unknown key. */
    fun indexOf(key: String): Int = INDEX[key] ?: -1

    fun actual(key: String, year: Int): LocalDate? {
        if (year < MIN_YEAR || year > MAX_YEAR) return null
        return when (key) {
            Holidays.NEW_YEAR -> LocalDate.of(year, 1, 1)
            Holidays.MLK -> nthWeekday(year, 1, DayOfWeek.MONDAY, 3)
            Holidays.PRESIDENTS -> nthWeekday(year, 2, DayOfWeek.MONDAY, 3)
            Holidays.MEMORIAL -> lastWeekday(year, 5, DayOfWeek.MONDAY)
            Holidays.JUNETEENTH -> if (year >= 2021) LocalDate.of(year, 6, 19) else null
            Holidays.INDEPENDENCE -> LocalDate.of(year, 7, 4)
            Holidays.LABOR -> nthWeekday(year, 9, DayOfWeek.MONDAY, 1)
            Holidays.COLUMBUS -> nthWeekday(year, 10, DayOfWeek.MONDAY, 2)
            Holidays.VETERANS -> LocalDate.of(year, 11, 11)
            Holidays.THANKSGIVING -> nthWeekday(year, 11, DayOfWeek.THURSDAY, 4)
            Holidays.THANKSGIVING_FRIDAY -> nthWeekday(year, 11, DayOfWeek.THURSDAY, 4).plusDays(1)
            Holidays.CHRISTMAS_EVE -> LocalDate.of(year, 12, 24)
            Holidays.CHRISTMAS -> LocalDate.of(year, 12, 25)
            else -> null
        }
    }

    fun observed(key: String, year: Int): LocalDate? {
        val a = actual(key, year) ?: return null
        return when (key) {
            Holidays.NEW_YEAR, Holidays.JUNETEENTH, Holidays.INDEPENDENCE, Holidays.VETERANS, Holidays.CHRISTMAS ->
                federalObserved(a)
            Holidays.CHRISTMAS_EVE -> lastWeekdayBefore(federalObserved(LocalDate.of(year, 12, 25)))
            else -> a // Monday / Thursday holidays and the Friday after Thanksgiving never fall on a weekend
        }
    }

    /** Federal in-lieu rule: Saturday -> the Friday before, Sunday -> the Monday after, weekdays unchanged. */
    fun federalObserved(d: LocalDate): LocalDate = when (d.dayOfWeek) {
        DayOfWeek.SATURDAY -> d.minusDays(1)
        DayOfWeek.SUNDAY -> d.plusDays(1)
        else -> d
    }

    /** The last Monday-Friday date strictly before [d]. */
    fun lastWeekdayBefore(d: LocalDate): LocalDate {
        var x = d.minusDays(1)
        while (x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY) x = x.minusDays(1)
        return x
    }

    /** The [n]th (1-based) [dow] of [month] in [year]. */
    fun nthWeekday(year: Int, month: Int, dow: DayOfWeek, n: Int): LocalDate {
        val first = LocalDate.of(year, month, 1)
        val shift = (dow.value - first.dayOfWeek.value + 7) % 7
        return first.plusDays((shift + 7 * (n - 1)).toLong())
    }

    /** The last [dow] of [month] in [year]. */
    fun lastWeekday(year: Int, month: Int, dow: DayOfWeek): LocalDate {
        val first = LocalDate.of(year, month, 1)
        val last = first.withDayOfMonth(first.lengthOfMonth())
        val back = (last.dayOfWeek.value - dow.value + 7) % 7
        return last.minusDays(back.toLong())
    }

    // ---- Per-calendar-year table: which holidays are OBSERVED on each day of calendar year Y. ----
    // It includes year Y+1's New Year's Day when that is observed on Dec 31 of Y (and, defensively, anything of Y-1 that
    // lands in Y — nothing does with the current rules). ~150 bytes per year, built once on first use.
    //
    // Thread safety (Android main thread + a broadcast receiver): a YearTable is immutable (final fields; its arrays are
    // filled BEFORE the constructor runs), so by the JMM final-field rule any thread that sees the reference sees the
    // complete table. A race on an empty slot only means two threads build identical tables; either one wins. No locks.
    class YearTable(private val bits: LongArray, private val days: IntArray, private val masks: IntArray) {
        /** Holiday mask observed on [dayOfYear] (1-based) of this table's year; 0 = none. */
        fun maskAt(dayOfYear: Int): Int {
            val i = dayOfYear - 1
            if (i < 0 || i >= 366) return 0
            if (((bits[i ushr 6] ushr (i and 63)) and 1L) == 0L) return 0
            for (j in days.indices) if (days[j] == dayOfYear) return masks[j]
            return 0
        }
    }

    private val EMPTY = YearTable(LongArray(6), IntArray(0), IntArray(0))
    private const val FIRST_TABLE_YEAR = MIN_YEAR - 1 // could hold MIN_YEAR's New Year's Day on Dec 31
    private const val LAST_TABLE_YEAR = MAX_YEAR
    private val tables = arrayOfNulls<YearTable>(LAST_TABLE_YEAR - FIRST_TABLE_YEAR + 1)

    fun table(year: Int): YearTable {
        if (year < FIRST_TABLE_YEAR || year > LAST_TABLE_YEAR) return EMPTY
        val slot = year - FIRST_TABLE_YEAR
        val cached = tables[slot]
        if (cached != null) return cached
        val built = build(year)
        tables[slot] = built
        return built
    }

    private fun build(year: Int): YearTable {
        val byDay = HashMap<Int, Int>()
        for (k in KEYS.indices) {
            for (y in year - 1..year + 1) {
                val d = observed(KEYS[k], y) ?: continue
                if (d.year == year) byDay[d.dayOfYear] = (byDay[d.dayOfYear] ?: 0) or (1 shl k)
            }
        }
        val sorted = byDay.keys.sorted()
        val bits = LongArray(6)
        val days = IntArray(sorted.size)
        val masks = IntArray(sorted.size)
        for ((j, doy) in sorted.withIndex()) {
            val i = doy - 1
            bits[i ushr 6] = bits[i ushr 6] or (1L shl (i and 63))
            days[j] = doy
            masks[j] = byDay.getValue(doy)
        }
        return YearTable(bits, days, masks)
    }

    /** Bitmask (bit i = KEYS[i]) of the built-in holidays whose OBSERVED date is [date]; 0 when none. */
    fun maskOn(date: LocalDate): Int = table(date.year).maskAt(date.dayOfYear)
}
