// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/daysoff/DaysOffImpl.kt (sha256 515b8d0f1969cc88), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.daysoff

import java.time.LocalDate

/*
 * Lane C (Wakelu 0.2 "Days off"): the bodies behind DaysOffCalendar.isOff / reason. PURE KOTLIN (java.time only).
 *
 * Precedence (SPEC_0.2.md §1, safety direction "unclear = NOT a day off = the alarm rings"):
 *   1. date in workdays            -> NOT off (reason null), whatever else says ("Work this day anyway").
 *   2. inside a ranges entry       -> off, reason "range:<index>" (inclusive; lowest index wins when ranges overlap;
 *                                     a range with start > end is ignored = never off).
 *   3. usHolidays && date is the OBSERVED date of a key in holidays -> off, reason = that key (unknown keys ignored;
 *                                     ties -> the first key in Holidays.ALL order).
 *   4. otherwise                   -> not off.
 * isOff(date) == (reason(date) != null) always.
 *
 * Cost per call: a workdays hash lookup (skipped when empty), a scan of ranges (a handful), and one array/bit lookup in
 * the cached per-year holiday table (HolidayRules.table). 1,000,000 calls take well under the 2 s budget (measured in the
 * calendar tests).
 */
internal object DaysOffImpl {
    fun isOff(c: DaysOffCalendar, date: LocalDate): Boolean {
        if (isWorkday(c, date)) return false
        if (rangeIndex(c.ranges, date) >= 0) return true
        return c.usHolidays && holidayKey(c.holidays, date) != null
    }

    fun reason(c: DaysOffCalendar, date: LocalDate): String? {
        if (isWorkday(c, date)) return null
        val r = rangeIndex(c.ranges, date)
        if (r >= 0) return "range:$r"
        return if (c.usHolidays) holidayKey(c.holidays, date) else null
    }

    private fun isWorkday(c: DaysOffCalendar, date: LocalDate): Boolean =
        c.workdays.isNotEmpty() && c.workdays.contains(date)

    /** Index of the first valid (start <= end) range containing [date], or -1. */
    fun rangeIndex(ranges: List<DayRange>, date: LocalDate): Int {
        var i = 0
        for (r in ranges) {
            if (!r.start.isAfter(r.end) && !date.isBefore(r.start) && !date.isAfter(r.end)) return i
            i++
        }
        return -1
    }

    /** The first key (Holidays.ALL order) in [enabled] whose OBSERVED date is [date], or null. Unknown keys never match. */
    fun holidayKey(enabled: Set<String>, date: LocalDate): String? {
        if (enabled.isEmpty()) return null
        val m = HolidayRules.maskOn(date)
        if (m == 0) return null
        val keys = HolidayRules.KEYS
        for (i in keys.indices) {
            if (((m ushr i) and 1) != 0 && enabled.contains(keys[i])) return keys[i]
        }
        return null
    }
}
