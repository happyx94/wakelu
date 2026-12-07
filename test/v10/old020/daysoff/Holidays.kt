// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/daysoff/Holidays.kt (sha256 21feb9387245f8c0), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.daysoff

import java.time.LocalDate

/*
 * Built-in holiday rules (lane C implements). CONTRACT: the keys and DEFAULT_ON are frozen (coordinator, SPEC_0.2.md §1).
 */
object Holidays {
    const val NEW_YEAR = "us.new_year"
    const val MLK = "us.mlk"
    const val PRESIDENTS = "us.presidents"
    const val MEMORIAL = "us.memorial"
    const val JUNETEENTH = "us.juneteenth"
    const val INDEPENDENCE = "us.independence"
    const val LABOR = "us.labor"
    const val COLUMBUS = "us.columbus"
    const val VETERANS = "us.veterans"
    const val THANKSGIVING = "us.thanksgiving"
    const val CHRISTMAS = "us.christmas"
    /** Not federal, but common employer holidays. */
    const val THANKSGIVING_FRIDAY = "us.thanksgiving_friday"
    const val CHRISTMAS_EVE = "us.christmas_eve"

    /** Display order. */
    val ALL: List<String> = listOf(NEW_YEAR, MLK, PRESIDENTS, MEMORIAL, JUNETEENTH, INDEPENDENCE, LABOR, COLUMBUS,
        VETERANS, THANKSGIVING, THANKSGIVING_FRIDAY, CHRISTMAS_EVE, CHRISTMAS)

    /** Checked by default when the user turns US holidays on (the six nearly every employer gives). */
    val DEFAULT_ON: Set<String> = setOf(NEW_YEAR, MEMORIAL, INDEPENDENCE, LABOR, THANKSGIVING, CHRISTMAS)

    /** The actual (calendar) date of holiday [key] in [year], or null if it doesn't exist that year (unknown key;
     *  Juneteenth before 2021; a year outside 1986..9999). Christmas Eve's actual date is Dec 24; the Day after
     *  Thanksgiving's is the Friday after Thanksgiving. */
    fun actual(key: String, year: Int): LocalDate? = HolidayRules.actual(key, year)

    /** The OBSERVED day off for holiday [key] of [year] (null when [actual] is null):
     *  - Federal fixed-date holidays (New Year's Day, Juneteenth, Independence Day, Veterans Day, Christmas): Saturday ->
     *    the Friday before (5 U.S.C. 6103(b)), Sunday -> the Monday after (E.O. 11582 sec. 3(a)), as OPM lists them. New
     *    Year's Day on a Saturday -> Fri Dec 31 of year-1 (e.g. New Year's Day 2028 -> Fri 2027-12-31), so a late-December
     *    date must be checked against year+1's New Year's Day (the calendar's per-year table does this).
     *  - MLK Day, Presidents' Day, Memorial Day, Labor Day, Columbus Day (Mondays) and Thanksgiving (Thursday) never move.
     *  - Day after Thanksgiving (not federal): the Friday after Thanksgiving; never moves.
     *  - Christmas Eve (not federal): the last weekday (Mon-Fri) strictly BEFORE Christmas's OBSERVED date, so it never
     *    collapses into Christmas. Dec 25 on Tue-Fri -> Dec 24; on Mon -> Fri Dec 22; on Sat (Christmas observed Fri
     *    Dec 24) -> Thu Dec 23; on Sun (Christmas observed Mon Dec 26) -> Fri Dec 23. E.g. 2021 Thu Dec 23, 2022 Fri
     *    Dec 23, 2023 Fri Dec 22, 2024 Tue Dec 24, 2027 Thu Dec 23.
     *  The federal dates are verified against OPM's published tables for 2011-2030 (calendar tests). */
    fun observed(key: String, year: Int): LocalDate? = HolidayRules.observed(key, year)
}
