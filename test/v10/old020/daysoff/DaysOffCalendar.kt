// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/daysoff/DaysOffCalendar.kt (sha256 7e6d07a194fe63da), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.daysoff

import com.lulabs.wakelu.v10.old020.engine.DaysOff
import java.time.LocalDate

/*
 * Wakelu 0.2 "Days off" calendar. CONTRACT (0.2 coordinator): the field names/types/meanings below are frozen for every
 * lane (lane C implements the bodies + Holidays.kt; lane D serializes these fields into the backup/store; Phase B UI edits
 * them). Adding fields WITH defaults is allowed. PURE KOTLIN (java.time only).
 * Spec: SPEC_0.2.md §1. Safety direction: anything unclear = NOT a day off (the alarm rings).
 */

/** An inclusive local-date range; a single day has start == end. [note] is the user's own text ("Taipei trip"). */
data class DayRange(val start: LocalDate, val end: LocalDate, val note: String = "")

data class DaysOffCalendar(
    /** The "US holidays" switch. Off = no built-in holiday is a day off (the [holidays] choice is kept for next time). */
    val usHolidays: Boolean = false,
    /** Keys of the built-in holidays that count when [usHolidays] is on (see Holidays.ALL; default Holidays.DEFAULT_ON). */
    val holidays: Set<String> = Holidays.DEFAULT_ON,
    /** Vacation / other days off. */
    val ranges: List<DayRange> = emptyList(),
    /** "Work this day anyway": these dates are never days off, whatever else says. */
    val workdays: Set<LocalDate> = emptySet(),
) : DaysOff {
    /** True when [date] is a day off: not in [workdays], and either inside a [ranges] entry or (usHolidays) the OBSERVED
     *  date of an enabled holiday. Must be cheap (called per occurrence by the engine): cache per year. */
    override fun isOff(date: LocalDate): Boolean = DaysOffImpl.isOff(this, date)

    /** Why [date] is off, for UI notes: the holiday key (e.g. "us.thanksgiving"), "range:<index>", or null if not off. */
    fun reason(date: LocalDate): String? = DaysOffImpl.reason(this, date)
}
