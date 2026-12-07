package com.lulabs.wakelu.test.calendar

import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.daysoff.Holidays
import com.lulabs.wakelu.daysoff.OFF_DATES_MAX_SPAN_DAYS
import com.lulabs.wakelu.daysoff.nextObserved
import com.lulabs.wakelu.daysoff.normalized
import com.lulabs.wakelu.daysoff.offDatesBetween
import com.lulabs.wakelu.daysoff.prunedBefore
import com.lulabs.wakelu.engine.DaysOff
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Random
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess

/*
 * Lane C — Wakelu 0.2 "Days off" calendar tests (pure JVM, remote only: tools/pure_test.sh calendar).
 * args[0] = results dir; writes summary.txt + cases.txt; exit 1 on any failure.
 *
 * Ground truth:
 *  - OPM_TEXT: every row of OPM's published federal holiday tables 2011-2030, transcribed from
 *    https://www.opm.gov/policy-data-oversight/pay-leave/federal-holidays/ (fetched Nov 8, 2026; page copy crawled
 *    2026-11-08 17:42 UTC; cross-checked against an archived copy crawled 2026-10-27). Inauguration Day rows (2021, 2025)
 *    are excluded on purpose (not a nationwide day off; not a built-in key). The weekday after each date is the weekday
 *    OPM printed, except 2011 Christmas: OPM's table prints "Tuesday, December 26", a typo (Dec 26, 2011 is a Monday, and
 *    OPM's own footnote says "Monday, December 26"), so the row carries MON.
 *  - Weekend / Christmas Eve / Day-after-Thanksgiving rows marked "rule" are rule-derived, not OPM-verified (OPM publishes
 *    through 2030); their weekdays were checked with GNU date on the dev machine.
 *  - An independent brute-force oracle (day-by-day scans, written separately from HolidayRules) for 1986-2400.
 */

private class Check {
    val errs = ArrayList<String>()
    fun eq(what: String, got: Any?, want: Any?) { if (got != want) errs.add("$what: got $got, want $want") }
    fun ok(what: String, cond: Boolean) { if (!cond) errs.add(what) }
}

private class Case(val group: String, val name: String, val body: Check.() -> Unit)

private val CASES = ArrayList<Case>()
private fun case(group: String, name: String, body: Check.() -> Unit) { CASES.add(Case(group, name, body)) }

private fun d(s: String): LocalDate = LocalDate.parse(s)
private val ALLK: Set<String> = Holidays.ALL.toSet()
private val FEDERAL: List<String> = listOf(Holidays.NEW_YEAR, Holidays.MLK, Holidays.PRESIDENTS, Holidays.MEMORIAL,
    Holidays.JUNETEENTH, Holidays.INDEPENDENCE, Holidays.LABOR, Holidays.COLUMBUS, Holidays.VETERANS,
    Holidays.THANKSGIVING, Holidays.CHRISTMAS)

private fun cal(
    us: Boolean = true,
    keys: Set<String> = ALLK,
    ranges: List<DayRange> = emptyList(),
    work: Set<LocalDate> = emptySet(),
) = DaysOffCalendar(usHolidays = us, holidays = keys, ranges = ranges, workdays = work)

private fun r(a: String, b: String, note: String = "") = DayRange(d(a), d(b), note)

// ---------------------------------------------------------------------------------------------------------------------
// OPM rows: "year: CODE observed-date WEEKDAY, ..." (year = the OPM table the row is listed under).
private const val OPM_TEXT = """
2030: NY 2030-01-01 TUE, MLK 2030-01-21 MON, PRES 2030-02-18 MON, MEM 2030-05-27 MON, JUN 2030-06-19 WED, IND 2030-07-04 THU, LAB 2030-09-02 MON, COL 2030-10-14 MON, VET 2030-11-11 MON, THX 2030-11-28 THU, XMAS 2030-12-25 WED
2029: NY 2029-01-01 MON, MLK 2029-01-15 MON, PRES 2029-02-19 MON, MEM 2029-05-28 MON, JUN 2029-06-19 TUE, IND 2029-07-04 WED, LAB 2029-09-03 MON, COL 2029-10-08 MON, VET 2029-11-12 MON, THX 2029-11-22 THU, XMAS 2029-12-25 TUE
2028: NY 2027-12-31 FRI, MLK 2028-01-17 MON, PRES 2028-02-21 MON, MEM 2028-05-29 MON, JUN 2028-06-19 MON, IND 2028-07-04 TUE, LAB 2028-09-04 MON, COL 2028-10-09 MON, VET 2028-11-10 FRI, THX 2028-11-23 THU, XMAS 2028-12-25 MON
2027: NY 2027-01-01 FRI, MLK 2027-01-18 MON, PRES 2027-02-15 MON, MEM 2027-05-31 MON, JUN 2027-06-18 FRI, IND 2027-07-05 MON, LAB 2027-09-06 MON, COL 2027-10-11 MON, VET 2027-11-11 THU, THX 2027-11-25 THU, XMAS 2027-12-24 FRI
2026: NY 2026-01-01 THU, MLK 2026-01-19 MON, PRES 2026-02-16 MON, MEM 2026-05-25 MON, JUN 2026-06-19 FRI, IND 2026-07-03 FRI, LAB 2026-09-07 MON, COL 2026-10-12 MON, VET 2026-11-11 WED, THX 2026-11-26 THU, XMAS 2026-12-25 FRI
2025: NY 2025-01-01 WED, MLK 2025-01-20 MON, PRES 2025-02-17 MON, MEM 2025-05-26 MON, JUN 2025-06-19 THU, IND 2025-07-04 FRI, LAB 2025-09-01 MON, COL 2025-10-13 MON, VET 2025-11-11 TUE, THX 2025-11-27 THU, XMAS 2025-12-25 THU
2024: NY 2024-01-01 MON, MLK 2024-01-15 MON, PRES 2024-02-19 MON, MEM 2024-05-27 MON, JUN 2024-06-19 WED, IND 2024-07-04 THU, LAB 2024-09-02 MON, COL 2024-10-14 MON, VET 2024-11-11 MON, THX 2024-11-28 THU, XMAS 2024-12-25 WED
2023: NY 2023-01-02 MON, MLK 2023-01-16 MON, PRES 2023-02-20 MON, MEM 2023-05-29 MON, JUN 2023-06-19 MON, IND 2023-07-04 TUE, LAB 2023-09-04 MON, COL 2023-10-09 MON, VET 2023-11-10 FRI, THX 2023-11-23 THU, XMAS 2023-12-25 MON
2022: NY 2021-12-31 FRI, MLK 2022-01-17 MON, PRES 2022-02-21 MON, MEM 2022-05-30 MON, JUN 2022-06-20 MON, IND 2022-07-04 MON, LAB 2022-09-05 MON, COL 2022-10-10 MON, VET 2022-11-11 FRI, THX 2022-11-24 THU, XMAS 2022-12-26 MON
2021: NY 2021-01-01 FRI, MLK 2021-01-18 MON, PRES 2021-02-15 MON, MEM 2021-05-31 MON, JUN 2021-06-18 FRI, IND 2021-07-05 MON, LAB 2021-09-06 MON, COL 2021-10-11 MON, VET 2021-11-11 THU, THX 2021-11-25 THU, XMAS 2021-12-24 FRI
2020: NY 2020-01-01 WED, MLK 2020-01-20 MON, PRES 2020-02-17 MON, MEM 2020-05-25 MON, IND 2020-07-03 FRI, LAB 2020-09-07 MON, COL 2020-10-12 MON, VET 2020-11-11 WED, THX 2020-11-26 THU, XMAS 2020-12-25 FRI
2019: NY 2019-01-01 TUE, MLK 2019-01-21 MON, PRES 2019-02-18 MON, MEM 2019-05-27 MON, IND 2019-07-04 THU, LAB 2019-09-02 MON, COL 2019-10-14 MON, VET 2019-11-11 MON, THX 2019-11-28 THU, XMAS 2019-12-25 WED
2018: NY 2018-01-01 MON, MLK 2018-01-15 MON, PRES 2018-02-19 MON, MEM 2018-05-28 MON, IND 2018-07-04 WED, LAB 2018-09-03 MON, COL 2018-10-08 MON, VET 2018-11-12 MON, THX 2018-11-22 THU, XMAS 2018-12-25 TUE
2017: NY 2017-01-02 MON, MLK 2017-01-16 MON, PRES 2017-02-20 MON, MEM 2017-05-29 MON, IND 2017-07-04 TUE, LAB 2017-09-04 MON, COL 2017-10-09 MON, VET 2017-11-10 FRI, THX 2017-11-23 THU, XMAS 2017-12-25 MON
2016: NY 2016-01-01 FRI, MLK 2016-01-18 MON, PRES 2016-02-15 MON, MEM 2016-05-30 MON, IND 2016-07-04 MON, LAB 2016-09-05 MON, COL 2016-10-10 MON, VET 2016-11-11 FRI, THX 2016-11-24 THU, XMAS 2016-12-26 MON
2015: NY 2015-01-01 THU, MLK 2015-01-19 MON, PRES 2015-02-16 MON, MEM 2015-05-25 MON, IND 2015-07-03 FRI, LAB 2015-09-07 MON, COL 2015-10-12 MON, VET 2015-11-11 WED, THX 2015-11-26 THU, XMAS 2015-12-25 FRI
2014: NY 2014-01-01 WED, MLK 2014-01-20 MON, PRES 2014-02-17 MON, MEM 2014-05-26 MON, IND 2014-07-04 FRI, LAB 2014-09-01 MON, COL 2014-10-13 MON, VET 2014-11-11 TUE, THX 2014-11-27 THU, XMAS 2014-12-25 THU
2013: NY 2013-01-01 TUE, MLK 2013-01-21 MON, PRES 2013-02-18 MON, MEM 2013-05-27 MON, IND 2013-07-04 THU, LAB 2013-09-02 MON, COL 2013-10-14 MON, VET 2013-11-11 MON, THX 2013-11-28 THU, XMAS 2013-12-25 WED
2012: NY 2012-01-02 MON, MLK 2012-01-16 MON, PRES 2012-02-20 MON, MEM 2012-05-28 MON, IND 2012-07-04 WED, LAB 2012-09-03 MON, COL 2012-10-08 MON, VET 2012-11-12 MON, THX 2012-11-22 THU, XMAS 2012-12-25 TUE
2011: NY 2010-12-31 FRI, MLK 2011-01-17 MON, PRES 2011-02-21 MON, MEM 2011-05-30 MON, IND 2011-07-04 MON, LAB 2011-09-05 MON, COL 2011-10-10 MON, VET 2011-11-11 FRI, THX 2011-11-24 THU, XMAS 2011-12-26 MON
"""

private val CODE = mapOf("NY" to Holidays.NEW_YEAR, "MLK" to Holidays.MLK, "PRES" to Holidays.PRESIDENTS,
    "MEM" to Holidays.MEMORIAL, "JUN" to Holidays.JUNETEENTH, "IND" to Holidays.INDEPENDENCE, "LAB" to Holidays.LABOR,
    "COL" to Holidays.COLUMBUS, "VET" to Holidays.VETERANS, "THX" to Holidays.THANKSGIVING, "XMAS" to Holidays.CHRISTMAS)
private val DOW = mapOf("MON" to DayOfWeek.MONDAY, "TUE" to DayOfWeek.TUESDAY, "WED" to DayOfWeek.WEDNESDAY,
    "THU" to DayOfWeek.THURSDAY, "FRI" to DayOfWeek.FRIDAY, "SAT" to DayOfWeek.SATURDAY, "SUN" to DayOfWeek.SUNDAY)

private class Row(val year: Int, val code: String, val key: String, val date: LocalDate, val dow: DayOfWeek)

private fun parseOpm(): List<Row> = OPM_TEXT.trim().lines().filter { it.isNotBlank() }.flatMap { line ->
    val y = line.substringBefore(":").trim().toInt()
    line.substringAfter(":").split(",").map { e ->
        val p = e.trim().split(" ")
        require(p.size == 3) { "bad OPM entry '$e'" }
        Row(y, p[0], CODE.getValue(p[0]), LocalDate.parse(p[1]), DOW.getValue(p[2]))
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Independent oracle (day-by-day scans; deliberately not sharing code with HolidayRules).
private fun oShift(x: LocalDate): LocalDate = when (x.dayOfWeek) {
    DayOfWeek.SATURDAY -> x.minusDays(1)
    DayOfWeek.SUNDAY -> x.plusDays(1)
    else -> x
}
private fun weekend(x: LocalDate) = x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY
private fun oNth(y: Int, m: Int, dow: DayOfWeek, n: Int): LocalDate {
    var c = 0
    var x = LocalDate.of(y, m, 1)
    while (true) {
        if (x.dayOfWeek == dow) { c++; if (c == n) return x }
        x = x.plusDays(1)
    }
}
private fun oLast(y: Int, m: Int, dow: DayOfWeek): LocalDate {
    var x = LocalDate.of(y, m, 1).plusMonths(1).minusDays(1)
    while (x.dayOfWeek != dow) x = x.minusDays(1)
    return x
}
private fun oObserved(key: String, y: Int): LocalDate? {
    if (y < 1986 || y > 9999) return null
    return when (key) {
        Holidays.NEW_YEAR -> oShift(LocalDate.of(y, 1, 1))
        Holidays.MLK -> oNth(y, 1, DayOfWeek.MONDAY, 3)
        Holidays.PRESIDENTS -> oNth(y, 2, DayOfWeek.MONDAY, 3)
        Holidays.MEMORIAL -> oLast(y, 5, DayOfWeek.MONDAY)
        Holidays.JUNETEENTH -> if (y >= 2021) oShift(LocalDate.of(y, 6, 19)) else null
        Holidays.INDEPENDENCE -> oShift(LocalDate.of(y, 7, 4))
        Holidays.LABOR -> oNth(y, 9, DayOfWeek.MONDAY, 1)
        Holidays.COLUMBUS -> oNth(y, 10, DayOfWeek.MONDAY, 2)
        Holidays.VETERANS -> oShift(LocalDate.of(y, 11, 11))
        Holidays.THANKSGIVING -> oNth(y, 11, DayOfWeek.THURSDAY, 4)
        Holidays.THANKSGIVING_FRIDAY -> oNth(y, 11, DayOfWeek.THURSDAY, 4).plusDays(1)
        Holidays.CHRISTMAS_EVE -> {
            var e = oShift(LocalDate.of(y, 12, 25)).minusDays(1)
            while (weekend(e)) e = e.minusDays(1)
            e
        }
        Holidays.CHRISTMAS -> oShift(LocalDate.of(y, 12, 25))
        else -> null
    }
}
/** date -> first enabled key (Holidays.ALL order) observed on it, over [years]. */
private fun oMap(keys: Set<String>, years: IntRange): Map<LocalDate, String> {
    val m = HashMap<LocalDate, String>()
    for (k in Holidays.ALL) if (k in keys) for (y in years) { val x = oObserved(k, y) ?: continue; m.putIfAbsent(x, k) }
    return m
}
private fun oReason(c: DaysOffCalendar, x: LocalDate, hol: Map<LocalDate, String>): String? {
    if (x in c.workdays) return null
    for ((i, rg) in c.ranges.withIndex()) if (rg.start <= rg.end && x >= rg.start && x <= rg.end) return "range:$i"
    return if (c.usHolidays) hol[x] else null
}

private var timingLine = "TIMING not run"

// ---------------------------------------------------------------------------------------------------------------------
private fun register(opm: List<Row>) {
    // ---- contract (frozen keys) ----
    case("contract", "Holidays.ALL is the 13 frozen keys in display order") {
        eq("ALL", Holidays.ALL, listOf("us.new_year", "us.mlk", "us.presidents", "us.memorial", "us.juneteenth",
            "us.independence", "us.labor", "us.columbus", "us.veterans", "us.thanksgiving", "us.thanksgiving_friday",
            "us.christmas_eve", "us.christmas"))
    }
    case("contract", "DEFAULT_ON is the six frozen keys") {
        eq("DEFAULT_ON", Holidays.DEFAULT_ON, setOf("us.new_year", "us.memorial", "us.independence", "us.labor",
            "us.thanksgiving", "us.christmas"))
    }
    case("contract", "DaysOffCalendar() defaults: switch off, DEFAULT_ON kept, nothing off") {
        val c = DaysOffCalendar()
        eq("usHolidays", c.usHolidays, false); eq("holidays", c.holidays, Holidays.DEFAULT_ON)
        eq("ranges", c.ranges, emptyList<DayRange>()); eq("workdays", c.workdays, emptySet<LocalDate>())
        for (row in opm) ok("default calendar off on ${row.date}", !c.isOff(row.date))
    }
    case("contract", "DaysOffCalendar(usHolidays = true) uses DEFAULT_ON") {
        val c = DaysOffCalendar(usHolidays = true)
        eq("thanksgiving 2026", c.isOff(d("2026-11-26")), true); eq("christmas 2026", c.isOff(d("2026-12-25")), true)
        eq("mlk 2027", c.isOff(d("2027-01-18")), false); eq("veterans 2026", c.isOff(d("2026-11-11")), false)
    }
    case("contract", "usable as engine DaysOff; DaysOff.NONE never off") {
        val off: DaysOff = cal(keys = Holidays.DEFAULT_ON)
        eq("isOff via interface", off.isOff(d("2026-11-26")), true)
        eq("plain day", off.isOff(d("2026-11-25")), false)
        eq("NONE", DaysOff.NONE.isOff(d("2026-11-26")), false)
    }

    // ---- OPM rows (every published row 2011-2030) ----
    for (row in opm) {
        case("opm", "OPM ${row.year} ${row.code} observed ${row.date} ${row.dow.name.take(3)}") {
            eq("Holidays.observed(${row.key}, ${row.year})", Holidays.observed(row.key, row.year), row.date)
            eq("weekday OPM printed", row.date.dayOfWeek, row.dow)
            val one = cal(keys = setOf(row.key))
            eq("isOff (only this key)", one.isOff(row.date), true)
            eq("reason", one.reason(row.date), row.key)
            eq("day before", one.isOff(row.date.minusDays(1)), false)
            eq("day after", one.isOff(row.date.plusDays(1)), false)
            eq("key unchecked", cal(keys = ALLK - row.key).isOff(row.date), false)
            eq("switch off", cal(us = false).isOff(row.date), false)
        }
    }
    val opmYears = opm.map { it.year }.distinct().sorted()
    for (y in opmYears) {
        val rows = opm.filter { it.year == y }
        case("opm-year", "OPM $y: the rules give exactly OPM's ${rows.size} federal rows") {
            val want = rows.associate { it.key to it.date }
            val got = FEDERAL.mapNotNull { k -> Holidays.observed(k, y)?.let { k to it } }.toMap()
            eq("federal observed set", got, want)
        }
    }
    // Calendar-year sweeps: every day of year Y is off (federal keys on) iff it is an OPM date in Y.
    val opmDates = opm.associate { it.date to it.key }
    for (y in opmYears) {
        case("opm-sweep", "calendar year $y day by day: off days == OPM dates in $y") {
            val c = cal(keys = FEDERAL.toSet())
            var x = LocalDate.of(y, 1, 1)
            while (x.year == y) {
                eq("isOff($x)", c.isOff(x), opmDates.containsKey(x))
                if (opmDates.containsKey(x)) eq("reason($x)", c.reason(x), opmDates[x])
                x = x.plusDays(1)
            }
        }
    }

    // ---- observed rule: every fixed-date holiday on a Saturday and on a Sunday ----
    class W(val key: String, val year: Int, val falls: DayOfWeek, val want: String, val src: String)
    val sat = DayOfWeek.SATURDAY; val sun = DayOfWeek.SUNDAY
    val weekendRows = listOf(
        W(Holidays.NEW_YEAR, 2022, sat, "2021-12-31", "OPM"), W(Holidays.NEW_YEAR, 2028, sat, "2027-12-31", "OPM"),
        W(Holidays.NEW_YEAR, 2011, sat, "2010-12-31", "OPM"), W(Holidays.NEW_YEAR, 2033, sat, "2032-12-31", "rule"),
        W(Holidays.NEW_YEAR, 2023, sun, "2023-01-02", "OPM"), W(Holidays.NEW_YEAR, 2017, sun, "2017-01-02", "OPM"),
        W(Holidays.NEW_YEAR, 2012, sun, "2012-01-02", "OPM"), W(Holidays.NEW_YEAR, 2034, sun, "2034-01-02", "rule"),
        W(Holidays.JUNETEENTH, 2021, sat, "2021-06-18", "OPM"), W(Holidays.JUNETEENTH, 2027, sat, "2027-06-18", "OPM"),
        W(Holidays.JUNETEENTH, 2032, sat, "2032-06-18", "rule"), W(Holidays.JUNETEENTH, 2022, sun, "2022-06-20", "OPM"),
        W(Holidays.JUNETEENTH, 2033, sun, "2033-06-20", "rule"),
        W(Holidays.INDEPENDENCE, 2026, sat, "2026-07-03", "OPM"), W(Holidays.INDEPENDENCE, 2020, sat, "2020-07-03", "OPM"),
        W(Holidays.INDEPENDENCE, 2037, sat, "2037-07-03", "rule"), W(Holidays.INDEPENDENCE, 2027, sun, "2027-07-05", "OPM"),
        W(Holidays.INDEPENDENCE, 2021, sun, "2021-07-05", "OPM"), W(Holidays.INDEPENDENCE, 2032, sun, "2032-07-05", "rule"),
        W(Holidays.VETERANS, 2028, sat, "2028-11-10", "OPM"), W(Holidays.VETERANS, 2023, sat, "2023-11-10", "OPM"),
        W(Holidays.VETERANS, 2034, sat, "2034-11-10", "rule"), W(Holidays.VETERANS, 2029, sun, "2029-11-12", "OPM"),
        W(Holidays.VETERANS, 2018, sun, "2018-11-12", "OPM"), W(Holidays.VETERANS, 2035, sun, "2035-11-12", "rule"),
        W(Holidays.CHRISTMAS, 2027, sat, "2027-12-24", "OPM"), W(Holidays.CHRISTMAS, 2021, sat, "2021-12-24", "OPM"),
        W(Holidays.CHRISTMAS, 2032, sat, "2032-12-24", "rule"), W(Holidays.CHRISTMAS, 2022, sun, "2022-12-26", "OPM"),
        W(Holidays.CHRISTMAS, 2016, sun, "2016-12-26", "OPM"), W(Holidays.CHRISTMAS, 2033, sun, "2033-12-26", "rule"),
    )
    for (w in weekendRows) {
        case("weekend", "${w.key} ${w.year} on ${w.falls.name.take(3)} -> observed ${w.want} (${w.src})") {
            val actual = Holidays.actual(w.key, w.year)
            ok("actual is non-null", actual != null)
            if (actual != null) {
                eq("actual weekday", actual.dayOfWeek, w.falls)
                val c = cal(keys = setOf(w.key))
                eq("the ${w.falls.name.lowercase()} itself is not the day off", c.isOff(actual), false)
            }
            eq("observed", Holidays.observed(w.key, w.year), d(w.want))
            eq("observed weekday", d(w.want).dayOfWeek, if (w.falls == sat) DayOfWeek.FRIDAY else DayOfWeek.MONDAY)
            eq("isOff(observed)", cal(keys = setOf(w.key)).isOff(d(w.want)), true)
        }
    }

    // ---- New Year's Day on a Saturday: Dec 31 consults year+1 ----
    case("newyear", "isOff(2027-12-31) = New Year's Day 2028 (Sat) observed") {
        val c = cal(keys = setOf(Holidays.NEW_YEAR))
        eq("isOff", c.isOff(d("2027-12-31")), true); eq("reason", c.reason(d("2027-12-31")), Holidays.NEW_YEAR)
        eq("Sat 2028-01-01 itself", c.isOff(d("2028-01-01")), false)
        eq("Mon 2028-01-03", c.isOff(d("2028-01-03")), false)
        eq("observed(NY, 2028)", Holidays.observed(Holidays.NEW_YEAR, 2028), d("2027-12-31"))
        eq("observed(NY, 2027)", Holidays.observed(Holidays.NEW_YEAR, 2027), d("2027-01-01"))
    }
    case("newyear", "2027 has two New Year's days off (Jan 1 and Dec 31)") {
        val c = cal(keys = setOf(Holidays.NEW_YEAR))
        eq("2027 off dates", c.offDatesBetween(d("2027-01-01"), d("2027-12-31")).map { it.first },
            listOf(d("2027-01-01"), d("2027-12-31")))
        eq("2028 off dates (none: its New Year's Day was in 2027)",
            c.offDatesBetween(d("2028-01-01"), d("2028-12-31")).size, 0)
    }
    case("newyear", "isOff(2021-12-31) = New Year's Day 2022 observed (first lookup of a fresh year: 2049/2050)") {
        val c = cal(keys = setOf(Holidays.NEW_YEAR))
        eq("2021-12-31", c.isOff(d("2021-12-31")), true)
        // Jan 1, 2050 is a Saturday (oracle check), so 2049-12-31 must be off even if 2050's table was never built.
        eq("oracle: 2050-01-01 weekday", d("2050-01-01").dayOfWeek, DayOfWeek.SATURDAY)
        eq("2049-12-31", c.isOff(d("2049-12-31")), true)
        eq("2050-01-01", c.isOff(d("2050-01-01")), false)
    }
    case("newyear", "Sunday New Year's Day -> Monday Jan 2 (2023, 2034)") {
        val c = cal(keys = setOf(Holidays.NEW_YEAR))
        eq("2023-01-02", c.isOff(d("2023-01-02")), true); eq("2023-01-01", c.isOff(d("2023-01-01")), false)
        eq("2022-12-30", c.isOff(d("2022-12-30")), false); eq("2034-01-02", c.isOff(d("2034-01-02")), true)
    }

    // ---- Juneteenth ----
    for (y in listOf(1986, 2000, 2019, 2020)) {
        case("juneteenth", "no Juneteenth in $y (federal from 2021)") {
            eq("actual", Holidays.actual(Holidays.JUNETEENTH, y), null)
            eq("observed", Holidays.observed(Holidays.JUNETEENTH, y), null)
            val x = LocalDate.of(y, 6, 19)
            eq("isOff(June 19) all keys", cal().isOff(x), false)
            eq("isOff(Fri before / Mon after)", cal().isOff(oShift(x)), false)
        }
    }
    case("juneteenth", "first Juneteenth day off is Fri 2021-06-18; nextObserved skips the years before") {
        eq("observed 2021", Holidays.observed(Holidays.JUNETEENTH, 2021), d("2021-06-18"))
        eq("nextObserved from 2015-03-01", Holidays.nextObserved(Holidays.JUNETEENTH, d("2015-03-01")), d("2021-06-18"))
    }

    // ---- Christmas Eve (last weekday strictly before Christmas's observed date) ----
    val eves = listOf(2021 to "2021-12-23", 2022 to "2022-12-23", 2023 to "2023-12-22", 2024 to "2024-12-24",
        2025 to "2025-12-24", 2026 to "2026-12-24", 2027 to "2027-12-23", 2028 to "2028-12-22", 2029 to "2029-12-24",
        2030 to "2030-12-24", 2032 to "2032-12-23", 2033 to "2033-12-23")
    for ((y, want) in eves) {
        case("christmas-eve", "Christmas Eve $y = $want${if (y > 2030) " (rule)" else ""}") {
            val e = Holidays.observed(Holidays.CHRISTMAS_EVE, y)
            eq("observed", e, d(want))
            val xmas = Holidays.observed(Holidays.CHRISTMAS, y)!!
            ok("before Christmas observed $xmas", e != null && e.isBefore(xmas))
            ok("is a weekday", e != null && !weekend(e))
            if (e != null) {
                var x = e.plusDays(1)
                while (x.isBefore(xmas)) { ok("no weekday between Eve and Christmas ($x)", weekend(x)); x = x.plusDays(1) }
            }
            eq("actual", Holidays.actual(Holidays.CHRISTMAS_EVE, y), LocalDate.of(y, 12, 24))
            val both = cal(keys = setOf(Holidays.CHRISTMAS_EVE, Holidays.CHRISTMAS))
            eq("reason(eve)", both.reason(d(want)), Holidays.CHRISTMAS_EVE)
            eq("reason(christmas)", both.reason(xmas), Holidays.CHRISTMAS)
            eq("eve alone: christmas not off", cal(keys = setOf(Holidays.CHRISTMAS_EVE)).isOff(xmas), false)
        }
    }
    case("christmas-eve", "2021/2027: Christmas observed Fri Dec 24 -> Eve Thu Dec 23 (no collapse)") {
        val c = cal(keys = setOf(Holidays.CHRISTMAS_EVE, Holidays.CHRISTMAS))
        eq("2027 off", c.offDatesBetween(d("2027-12-20"), d("2027-12-27")),
            listOf(d("2027-12-23") to Holidays.CHRISTMAS_EVE, d("2027-12-24") to Holidays.CHRISTMAS))
        eq("2021 off", c.offDatesBetween(d("2021-12-20"), d("2021-12-27")),
            listOf(d("2021-12-23") to Holidays.CHRISTMAS_EVE, d("2021-12-24") to Holidays.CHRISTMAS))
    }

    // ---- Day after Thanksgiving ----
    val thx = opm.filter { it.key == Holidays.THANKSGIVING }.associate { it.year to it.date }
    for ((y, want) in listOf(2021 to "2021-11-26", 2022 to "2022-11-25", 2023 to "2023-11-24", 2024 to "2024-11-29",
        2025 to "2025-11-28", 2026 to "2026-11-27", 2027 to "2027-11-26", 2028 to "2028-11-24", 2029 to "2029-11-23",
        2030 to "2030-11-29")) {
        case("thanksgiving-friday", "Day after Thanksgiving $y = $want") {
            eq("observed", Holidays.observed(Holidays.THANKSGIVING_FRIDAY, y), d(want))
            eq("actual (never moves)", Holidays.actual(Holidays.THANKSGIVING_FRIDAY, y), d(want))
            eq("= OPM Thanksgiving + 1", thx[y]?.plusDays(1), d(want))
            eq("Friday", d(want).dayOfWeek, DayOfWeek.FRIDAY)
            val c = cal(keys = setOf(Holidays.THANKSGIVING_FRIDAY))
            eq("isOff", c.isOff(d(want)), true); eq("Thanksgiving itself", c.isOff(thx[y]!!), false)
        }
    }

    // ---- rule-derived floating holidays 2031-2035 (GNU date day-scan on the dev machine) ----
    val floats = mapOf(
        2031 to listOf("2031-01-20", "2031-02-17", "2031-05-26", "2031-09-01", "2031-10-13", "2031-11-27"),
        2032 to listOf("2032-01-19", "2032-02-16", "2032-05-31", "2032-09-06", "2032-10-11", "2032-11-25"),
        2033 to listOf("2033-01-17", "2033-02-21", "2033-05-30", "2033-09-05", "2033-10-10", "2033-11-24"),
        2034 to listOf("2034-01-16", "2034-02-20", "2034-05-29", "2034-09-04", "2034-10-09", "2034-11-23"),
        2035 to listOf("2035-01-15", "2035-02-19", "2035-05-28", "2035-09-03", "2035-10-08", "2035-11-22"))
    val floatKeys = listOf(Holidays.MLK, Holidays.PRESIDENTS, Holidays.MEMORIAL, Holidays.LABOR, Holidays.COLUMBUS,
        Holidays.THANKSGIVING)
    for ((y, dates) in floats) {
        case("rule-derived", "$y Monday/Thursday holidays (rule-derived, not OPM-verified)") {
            for ((i, k) in floatKeys.withIndex()) eq("$k $y", Holidays.observed(k, y), d(dates[i]))
        }
    }

    // ---- ranges ----
    case("ranges", "single-day range") {
        val c = cal(us = false, ranges = listOf(r("2026-12-31", "2026-12-31", "NYE")))
        eq("on", c.isOff(d("2026-12-31")), true); eq("reason", c.reason(d("2026-12-31")), "range:0")
        eq("before", c.isOff(d("2026-12-30")), false); eq("after", c.isOff(d("2027-01-01")), false)
    }
    case("ranges", "multi-month range, inclusive ends") {
        val c = cal(us = false, ranges = listOf(r("2027-06-15", "2027-09-10", "summer")))
        for (x in listOf("2027-06-15", "2027-07-31", "2027-08-01", "2027-09-10")) eq("in $x", c.isOff(d(x)), true)
        for (x in listOf("2027-06-14", "2027-09-11", "2026-07-01", "2028-07-01")) eq("out $x", c.isOff(d(x)), false)
    }
    case("ranges", "range crossing a year boundary") {
        val c = cal(us = false, ranges = listOf(r("2026-12-20", "2027-01-05", "Taipei trip")))
        for (x in listOf("2026-12-20", "2026-12-31", "2027-01-01", "2027-01-05")) eq("in $x", c.isOff(d(x)), true)
        for (x in listOf("2026-12-19", "2027-01-06")) eq("out $x", c.isOff(d(x)), false)
    }
    case("ranges", "range with start > end is ignored (not off)") {
        val c = cal(us = false, ranges = listOf(r("2027-03-10", "2027-03-01")))
        for (x in listOf("2027-03-01", "2027-03-05", "2027-03-10")) {
            eq("isOff $x", c.isOff(d(x)), false); eq("reason $x", c.reason(d(x)), null)
        }
    }
    case("ranges", "invalid range keeps its list slot: next valid range reports range:1") {
        val c = cal(us = false, ranges = listOf(r("2027-03-10", "2027-03-01"), r("2027-03-04", "2027-03-06")))
        eq("reason 03-05", c.reason(d("2027-03-05")), "range:1"); eq("03-02", c.isOff(d("2027-03-02")), false)
    }
    case("ranges", "overlapping ranges: off in the union, reason = lowest index") {
        val c = cal(us = false, ranges = listOf(r("2027-04-01", "2027-04-10"), r("2027-04-05", "2027-04-20")))
        eq("04-03", c.reason(d("2027-04-03")), "range:0"); eq("04-07", c.reason(d("2027-04-07")), "range:0")
        eq("04-15", c.reason(d("2027-04-15")), "range:1"); eq("04-21", c.isOff(d("2027-04-21")), false)
    }
    case("ranges", "leap day range 2028-02-29") {
        val c = cal(us = false, ranges = listOf(r("2028-02-29", "2028-02-29")))
        eq("02-29", c.isOff(d("2028-02-29")), true); eq("02-28", c.isOff(d("2028-02-28")), false)
        eq("03-01", c.isOff(d("2028-03-01")), false)
    }
    case("ranges", "ranges count with the US holidays switch off") {
        val c = cal(us = false, keys = ALLK, ranges = listOf(r("2026-11-20", "2026-11-22")))
        eq("range day", c.isOff(d("2026-11-21")), true); eq("Thanksgiving (switch off)", c.isOff(d("2026-11-26")), false)
    }
    case("ranges", "empty calendar: nothing off across 2026-2027") {
        val c = cal(us = false, keys = emptySet())
        eq("off dates", c.offDatesBetween(d("2026-01-01"), d("2027-12-31")).size, 0)
    }
    case("ranges", "range LocalDate.MIN..MAX covers everything") {
        val c = cal(us = false, ranges = listOf(DayRange(LocalDate.MIN, LocalDate.MAX)))
        eq("MIN", c.isOff(LocalDate.MIN), true); eq("MAX", c.isOff(LocalDate.MAX), true)
        eq("2026-11-08", c.isOff(d("2026-11-08")), true)
    }

    // ---- workdays ----
    case("workdays", "workday overrides a holiday") {
        val c = cal(work = setOf(d("2026-11-26")))
        eq("Thanksgiving", c.isOff(d("2026-11-26")), false); eq("reason", c.reason(d("2026-11-26")), null)
        eq("day after Thanksgiving still off", c.isOff(d("2026-11-27")), true)
    }
    case("workdays", "workday overrides a range") {
        val c = cal(us = false, ranges = listOf(r("2027-01-01", "2027-01-10")), work = setOf(d("2027-01-05")))
        eq("01-05", c.isOff(d("2027-01-05")), false); eq("01-04", c.isOff(d("2027-01-04")), true)
        eq("01-06", c.isOff(d("2027-01-06")), true)
    }
    case("workdays", "workday overrides range + holiday on the same day") {
        val c = cal(ranges = listOf(r("2026-12-20", "2026-12-31")), work = setOf(d("2026-12-25")))
        eq("12-25", c.isOff(d("2026-12-25")), false); eq("reason", c.reason(d("2026-12-25")), null)
        eq("12-24", c.reason(d("2026-12-24")), "range:0")
    }
    case("workdays", "workday on an ordinary day changes nothing else") {
        val base = cal(keys = Holidays.DEFAULT_ON)
        val c = base.copy(workdays = setOf(d("2026-11-10")))
        eq("11-10", c.isOff(d("2026-11-10")), false)
        eq("same off dates", c.offDatesBetween(d("2026-01-01"), d("2027-12-31")),
            base.offDatesBetween(d("2026-01-01"), d("2027-12-31")))
    }
    case("workdays", "workday on Sat Jul 4 2026 doesn't touch the observed Fri Jul 3") {
        val c = cal(work = setOf(d("2026-07-04")))
        eq("07-03", c.isOff(d("2026-07-03")), true)
    }
    case("workdays", "workday on 2027-12-31 cancels New Year's Day 2028 observed") {
        val c = cal(work = setOf(d("2027-12-31")))
        eq("12-31", c.isOff(d("2027-12-31")), false); eq("2028-01-17 MLK", c.isOff(d("2028-01-17")), true)
    }

    // ---- switch + subsets + unknown keys ----
    case("subset", "US holidays switch off: no OPM date is off even with every key checked") {
        val c = cal(us = false, keys = ALLK)
        for (row in opm) ok("${row.date} off with switch off", !c.isOff(row.date))
    }
    case("subset", "DEFAULT_ON: the six count, the rest don't (2026-2027)") {
        val c = cal(keys = Holidays.DEFAULT_ON)
        for (x in listOf("2026-11-26", "2026-12-25", "2027-01-01", "2027-05-31", "2027-07-05", "2027-09-06"))
            eq("on $x", c.isOff(d(x)), true)
        for (x in listOf("2026-11-11", "2026-11-27", "2026-12-24", "2027-01-18", "2027-02-15", "2027-06-18",
            "2027-10-11")) eq("off $x", c.isOff(d(x)), false)
    }
    for (k in Holidays.ALL) {
        case("subset", "only $k checked: exactly its observed date is off in 2026") {
            val c = cal(keys = setOf(k))
            eq("off dates 2026", c.offDatesBetween(d("2026-01-01"), d("2026-12-31")),
                listOf(oObserved(k, 2026)!! to k))
        }
    }
    case("subset", "empty holiday set with the switch on: nothing off") {
        val c = cal(keys = emptySet())
        for (row in opm) ok("${row.date}", !c.isOff(row.date))
    }
    case("subset", "unknown / malformed keys are ignored") {
        val junk = cal(keys = setOf("us.bogus", "", "US.THANKSGIVING", "us.thanksgiving ", "range:0"))
        eq("junk only", junk.offDatesBetween(d("2026-01-01"), d("2027-12-31")).size, 0)
        val mixed = cal(keys = setOf("us.bogus", Holidays.THANKSGIVING))
        eq("mixed", mixed.offDatesBetween(d("2026-01-01"), d("2026-12-31")),
            listOf(d("2026-11-26") to Holidays.THANKSGIVING))
        eq("actual(unknown)", Holidays.actual("us.bogus", 2026), null)
        eq("observed(unknown)", Holidays.observed("us.bogus", 2026), null)
    }
    case("subset", "Inauguration Day is not built in (2021-01-20 Wed; 2025-01-20 = MLK only)") {
        eq("2021-01-20", cal().isOff(d("2021-01-20")), false)
        eq("2025-01-20 reason", cal().reason(d("2025-01-20")), Holidays.MLK)
        eq("2025-01-20 without MLK", cal(keys = ALLK - Holidays.MLK).isOff(d("2025-01-20")), false)
    }

    // ---- reason() precedence ----
    case("reason", "precedence: workday > range > holiday > null") {
        val c = cal(ranges = listOf(r("2026-11-20", "2026-11-30")), work = setOf(d("2026-11-27")))
        eq("range over holiday", c.reason(d("2026-11-26")), "range:0")
        eq("workday over range+holiday", c.reason(d("2026-11-27")), null)
        eq("holiday", c.reason(d("2026-12-25")), Holidays.CHRISTMAS)
        eq("plain", c.reason(d("2026-12-02")), null)
    }
    case("reason", "isOff == (reason != null) on 200,000 random dates, random calendars (seed 7)") {
        val rnd = Random(7)
        val lo = d("2019-01-01").toEpochDay(); val hi = d("2036-12-31").toEpochDay()
        var bad = 0
        repeat(40) {
            val ranges = List(rnd.nextInt(4)) {
                val a = lo + rnd.nextInt((hi - lo).toInt()); val b = a + rnd.nextInt(40) - 5
                DayRange(LocalDate.ofEpochDay(a), LocalDate.ofEpochDay(b))
            }
            val work = HashSet<LocalDate>().also { s -> repeat(rnd.nextInt(5)) { s.add(LocalDate.ofEpochDay(lo + rnd.nextInt((hi - lo).toInt()))) } }
            val extra: Set<String> = if (rnd.nextBoolean()) setOf("us.bogus") else emptySet()
            val keys: Set<String> = Holidays.ALL.filter { rnd.nextBoolean() }.toSet() + extra
            val c = cal(us = rnd.nextBoolean(), keys = keys, ranges = ranges, work = work)
            val hol = oMap(keys, 2017..2038)
            repeat(5000) {
                val x = LocalDate.ofEpochDay(lo + rnd.nextInt((hi - lo + 1).toInt()))
                val want = oReason(c, x, hol)
                if (c.reason(x) != want || c.isOff(x) != (want != null)) bad++
            }
        }
        eq("mismatches vs oracle", bad, 0)
    }

    // ---- nextObserved ----
    case("nextObserved", "Thanksgiving from 2026-11-08 / on the day / the day after") {
        eq("from 11-08", Holidays.nextObserved(Holidays.THANKSGIVING, d("2026-11-08")), d("2026-11-26"))
        eq("on 11-26 (inclusive)", Holidays.nextObserved(Holidays.THANKSGIVING, d("2026-11-26")), d("2026-11-26"))
        eq("from 11-27", Holidays.nextObserved(Holidays.THANKSGIVING, d("2026-11-27")), d("2027-11-25"))
    }
    case("nextObserved", "New Year's Day around 2027/2028") {
        eq("from 2026-11-08", Holidays.nextObserved(Holidays.NEW_YEAR, d("2026-11-08")), d("2027-01-01"))
        eq("from 2027-12-01", Holidays.nextObserved(Holidays.NEW_YEAR, d("2027-12-01")), d("2027-12-31"))
        eq("from 2027-12-31", Holidays.nextObserved(Holidays.NEW_YEAR, d("2027-12-31")), d("2027-12-31"))
        eq("from 2028-01-01", Holidays.nextObserved(Holidays.NEW_YEAR, d("2028-01-01")), d("2029-01-01"))
    }
    case("nextObserved", "Christmas Eve / Christmas from 2027-12-01") {
        eq("eve", Holidays.nextObserved(Holidays.CHRISTMAS_EVE, d("2027-12-01")), d("2027-12-23"))
        eq("christmas", Holidays.nextObserved(Holidays.CHRISTMAS, d("2027-12-01")), d("2027-12-24"))
        eq("christmas from 12-25", Holidays.nextObserved(Holidays.CHRISTMAS, d("2027-12-25")), d("2028-12-25"))
    }
    case("nextObserved", "unknown key / out of range -> null") {
        eq("unknown", Holidays.nextObserved("us.bogus", d("2026-11-08")), null)
        eq("empty", Holidays.nextObserved("", d("2026-11-08")), null)
        eq("from MAX", Holidays.nextObserved(Holidays.CHRISTMAS, LocalDate.MAX), null)
        eq("from 9999-12-26", Holidays.nextObserved(Holidays.CHRISTMAS, d("9999-12-26")), null)
        eq("from MIN -> 1986", Holidays.nextObserved(Holidays.NEW_YEAR, LocalDate.MIN), d("1986-01-01"))
        eq("MLK from 1900", Holidays.nextObserved(Holidays.MLK, d("1900-06-01")), d("1986-01-20"))
    }
    case("nextObserved", "Days off checklist for today 2026-11-08: next date of every key") {
        val want = mapOf(Holidays.NEW_YEAR to "2027-01-01", Holidays.MLK to "2027-01-18",
            Holidays.PRESIDENTS to "2027-02-15", Holidays.MEMORIAL to "2027-05-31", Holidays.JUNETEENTH to "2027-06-18",
            Holidays.INDEPENDENCE to "2027-07-05", Holidays.LABOR to "2027-09-06", Holidays.COLUMBUS to "2027-10-11",
            Holidays.VETERANS to "2026-11-11", Holidays.THANKSGIVING to "2026-11-26",
            Holidays.THANKSGIVING_FRIDAY to "2026-11-27", Holidays.CHRISTMAS_EVE to "2026-12-24",
            Holidays.CHRISTMAS to "2026-12-25")
        for (k in Holidays.ALL) eq(k, Holidays.nextObserved(k, d("2026-11-08")), d(want.getValue(k)))
    }
    case("nextObserved", "every day 2020-2035 x every key == oracle's first observed date >= from") {
        val all = Holidays.ALL.associateWith { k -> (2019..2037).mapNotNull { oObserved(k, it) }.sorted() }
        var x = d("2020-01-01"); var bad = 0; var n = 0
        while (x <= d("2035-12-31")) {
            for (k in Holidays.ALL) {
                n++
                val want = all.getValue(k).firstOrNull { !it.isBefore(x) }
                if (Holidays.nextObserved(k, x) != want) { bad++; if (bad <= 5) errs.add("$k from $x: got ${Holidays.nextObserved(k, x)}, want $want") }
            }
            x = x.plusDays(1)
        }
        ok("checked $n", n > 70000); eq("mismatches", bad, 0)
    }

    // ---- prunedBefore (cutoff = today 2026-11-08 minus 30 days = 2026-10-09) ----
    val cutoff = d("2026-10-09")
    val pr = cal(keys = Holidays.DEFAULT_ON, ranges = listOf(
        r("2026-09-01", "2026-10-08", "old"), r("2026-12-20", "2027-01-05", "future"), r("2026-10-01", "2026-10-09", "ends on cutoff"),
        r("2026-10-01", "2026-10-20", "spans"), r("2026-10-05", "2026-10-01", "invalid, old"), r("2026-11-05", "2026-11-01", "invalid, new")),
        work = setOf(d("2026-10-08"), d("2026-10-09"), d("2026-12-01")))
    case("prunedBefore", "drops ranges that ended before the cutoff, keeps the rest in order") {
        eq("notes", pr.prunedBefore(cutoff).ranges.map { it.note },
            listOf("future", "ends on cutoff", "spans", "invalid, new"))
    }
    case("prunedBefore", "drops workdays before the cutoff, keeps one on it") {
        eq("workdays", pr.prunedBefore(cutoff).workdays, setOf(d("2026-10-09"), d("2026-12-01")))
    }
    case("prunedBefore", "keeps usHolidays + holidays") {
        val p = pr.prunedBefore(cutoff)
        eq("usHolidays", p.usHolidays, true); eq("holidays", p.holidays, Holidays.DEFAULT_ON)
    }
    case("prunedBefore", "days off on/after the cutoff unchanged (2026-10-09..2027-12-31)") {
        val p = pr.prunedBefore(cutoff)
        eq("off dates", p.offDatesBetween(cutoff, d("2027-12-31")).map { it.first },
            pr.offDatesBetween(cutoff, d("2027-12-31")).map { it.first })
    }
    case("prunedBefore", "nothing to prune -> same calendar") {
        val c = cal(ranges = listOf(r("2027-01-01", "2027-01-02")), work = setOf(d("2027-05-05")))
        val p = c.prunedBefore(cutoff)
        eq("equal", p, c); ok("same instance", p === c)
    }
    case("prunedBefore", "cutoff far in the future clears ranges + workdays only") {
        val p = pr.prunedBefore(d("2100-01-01"))
        eq("ranges", p.ranges.size, 0); eq("workdays", p.workdays.size, 0); eq("usHolidays", p.usHolidays, true)
    }

    // ---- normalized ----
    val messy = cal(keys = setOf(Holidays.THANKSGIVING, "us.bogus"), ranges = listOf(
        r("2027-05-01", "2027-05-03", "C"), r("2027-03-10", "2027-03-01", "bad"), r("2027-01-10", "2027-01-20", "A"),
        r("2027-01-10", "2027-01-15", "A-short"), r("2027-01-12", "2027-02-01", "B"), r("2027-05-01", "2027-05-03", "C2")),
        work = setOf(d("2027-01-14")))
    case("normalized", "drops start > end, sorts by start then end, merges nothing, stable") {
        eq("notes", messy.normalized().ranges.map { it.note }, listOf("A-short", "A", "B", "C", "C2"))
    }
    case("normalized", "keeps usHolidays, holidays (incl. unknown keys) and workdays") {
        val n = messy.normalized()
        eq("usHolidays", n.usHolidays, messy.usHolidays); eq("holidays", n.holidays, messy.holidays)
        eq("workdays", n.workdays, messy.workdays)
    }
    case("normalized", "idempotent; already-normal calendar returned as is") {
        val n = messy.normalized()
        eq("twice", n.normalized(), n); ok("same instance when already normal", n.normalized() === n)
    }
    case("normalized", "same days off before and after (2026-12-01..2027-12-31)") {
        eq("off dates", messy.normalized().offDatesBetween(d("2026-12-01"), d("2027-12-31")).map { it.first },
            messy.offDatesBetween(d("2026-12-01"), d("2027-12-31")).map { it.first })
    }
    case("normalized", "reason indexes refer to the normalized list") {
        val n = messy.normalized()
        eq("01-11", n.reason(d("2027-01-11")), "range:0"); eq("01-18", n.reason(d("2027-01-18")), "range:1")
        eq("01-25", n.reason(d("2027-01-25")), "range:2"); eq("01-14 workday", n.reason(d("2027-01-14")), null)
    }

    // ---- offDatesBetween ----
    case("offDatesBetween", "DEFAULT_ON, rest of 2026 from today") {
        eq("list", cal(keys = Holidays.DEFAULT_ON).offDatesBetween(d("2026-11-08"), d("2026-12-31")),
            listOf(d("2026-11-26") to Holidays.THANKSGIVING, d("2026-12-25") to Holidays.CHRISTMAS))
    }
    case("offDatesBetween", "editor hint: next skip from 2026-11-08 = Thu Nov 26 · Thanksgiving") {
        val first = cal(keys = Holidays.DEFAULT_ON).offDatesBetween(d("2026-11-08"), d("2027-11-08")).firstOrNull()
        eq("first", first, d("2026-11-26") to Holidays.THANKSGIVING)
        eq("weekday", first?.first?.dayOfWeek, DayOfWeek.THURSDAY)
    }
    case("offDatesBetween", "from > to -> empty; from == to") {
        val c = cal(keys = Holidays.DEFAULT_ON)
        eq("reversed", c.offDatesBetween(d("2026-12-31"), d("2026-01-01")), emptyList<Pair<LocalDate, String>>())
        eq("single holiday", c.offDatesBetween(d("2026-11-26"), d("2026-11-26")), listOf(d("2026-11-26") to Holidays.THANKSGIVING))
        eq("single plain", c.offDatesBetween(d("2026-11-25"), d("2026-11-25")).size, 0)
    }
    case("offDatesBetween", "inclusive at both ends") {
        val c = cal(us = false, ranges = listOf(r("2027-03-01", "2027-03-03")))
        eq("ends at start", c.offDatesBetween(d("2027-02-25"), d("2027-03-01")), listOf(d("2027-03-01") to "range:0"))
        eq("starts at end", c.offDatesBetween(d("2027-03-03"), d("2027-03-10")), listOf(d("2027-03-03") to "range:0"))
    }
    case("offDatesBetween", "range + holidays + workday, ascending") {
        val c = cal(ranges = listOf(r("2027-12-20", "2027-12-27")), work = setOf(d("2027-12-31")))
        val want = (20..27).map { LocalDate.of(2027, 12, it) to "range:0" } + listOf(d("2028-01-17") to Holidays.MLK)
        eq("list", c.offDatesBetween(d("2027-12-15"), d("2028-01-20")), want)
    }
    case("offDatesBetween", "calendar year 2027, every key: 14 days off") {
        val want = listOf("2027-01-01" to Holidays.NEW_YEAR, "2027-01-18" to Holidays.MLK, "2027-02-15" to Holidays.PRESIDENTS,
            "2027-05-31" to Holidays.MEMORIAL, "2027-06-18" to Holidays.JUNETEENTH, "2027-07-05" to Holidays.INDEPENDENCE,
            "2027-09-06" to Holidays.LABOR, "2027-10-11" to Holidays.COLUMBUS, "2027-11-11" to Holidays.VETERANS,
            "2027-11-25" to Holidays.THANKSGIVING, "2027-11-26" to Holidays.THANKSGIVING_FRIDAY,
            "2027-12-23" to Holidays.CHRISTMAS_EVE, "2027-12-24" to Holidays.CHRISTMAS, "2027-12-31" to Holidays.NEW_YEAR)
            .map { d(it.first) to it.second }
        eq("list", cal().offDatesBetween(d("2027-01-01"), d("2027-12-31")), want)
    }
    case("offDatesBetween", "span capped at $OFF_DATES_MAX_SPAN_DAYS days (MIN..MAX can't run forever)") {
        val c = cal(us = false, ranges = listOf(DayRange(LocalDate.MIN, LocalDate.MAX)))
        val l = c.offDatesBetween(LocalDate.MIN, LocalDate.MAX)
        eq("size", l.size, OFF_DATES_MAX_SPAN_DAYS); eq("first", l.firstOrNull()?.first, LocalDate.MIN)
        eq("last", l.lastOrNull()?.first, LocalDate.MIN.plusDays((OFF_DATES_MAX_SPAN_DAYS - 1).toLong()))
    }

    // ---- out of range years ----
    case("range-years", "years outside 1986..9999 have no holidays (alarm rings)") {
        eq("actual NY 1985", Holidays.actual(Holidays.NEW_YEAR, 1985), null)
        eq("observed XMAS 10000", Holidays.observed(Holidays.CHRISTMAS, 10000), null)
        ok("observed XMAS 9999 exists", Holidays.observed(Holidays.CHRISTMAS, 9999) != null)
        eq("isOff 1985-01-01", cal().isOff(d("1985-01-01")), false)
        eq("isOff MIN", cal().isOff(LocalDate.MIN), false); eq("isOff MAX", cal().isOff(LocalDate.MAX), false)
        eq("reason MIN", cal().reason(LocalDate.MIN), null)
        eq("first covered", Holidays.observed(Holidays.MLK, 1986), d("1986-01-20"))
    }

    // ---- independent oracle properties ----
    for (k in Holidays.ALL) {
        case("oracle", "$k observed == brute-force oracle for 1986-2400") {
            var bad = 0
            for (y in 1986..2400) {
                val got = Holidays.observed(k, y); val want = oObserved(k, y)
                if (got != want) { bad++; if (bad <= 3) errs.add("$y: got $got, want $want") }
                if (got != null && weekend(got)) errs.add("$y: observed $got is a weekend")
            }
            eq("mismatches", bad, 0)
        }
    }
    case("oracle", "no two built-in holidays share an observed date (1986-2400)") {
        for (y in 1986..2400) {
            val ds = Holidays.ALL.mapNotNull { Holidays.observed(it, y) }
            if (ds.size != ds.toSet().size) errs.add("$y: duplicate observed dates $ds")
        }
        // and across the year seam: New Year's Day of y+1 on Dec 31 never meets Christmas / Christmas Eve of y
        for (y in 1986..2400) {
            val ny = Holidays.observed(Holidays.NEW_YEAR, y + 1)
            if (ny == Holidays.observed(Holidays.CHRISTMAS, y) || ny == Holidays.observed(Holidays.CHRISTMAS_EVE, y))
                errs.add("$y: New Year's Day ${y + 1} collides")
        }
    }
    case("oracle", "every day 2000-2060, all keys: isOff/reason == oracle") {
        val c = cal(); val hol = oMap(ALLK, 1999..2061)
        var x = d("2000-01-01"); var bad = 0; var offs = 0
        while (x <= d("2060-12-31")) {
            val want = hol[x]
            if (c.reason(x) != want || c.isOff(x) != (want != null)) { bad++; if (bad <= 5) errs.add("$x: got ${c.reason(x)}, want $want") }
            if (want != null) offs++
            x = x.plusDays(1)
        }
        eq("mismatches", bad, 0); ok("off days counted ($offs)", offs > 61 * 12)
    }

    // ---- thread safety: 8 threads build fresh year tables (2101-2160) at once ----
    case("threads", "8 threads racing on never-built years 2101-2160 all agree with the oracle") {
        val c = cal(); val hol = oMap(ALLK, 2100..2161)
        val want = ArrayList<String?>(); run { var x = d("2101-01-01"); while (x <= d("2160-12-31")) { want.add(hol[x]); x = x.plusDays(1) } }
        val start = CountDownLatch(1); val results = arrayOfNulls<List<String?>>(8); val crashes = arrayOfNulls<Throwable>(8)
        val ts = (0 until 8).map { t ->
            Thread {
                try {
                    start.await(); val got = ArrayList<String?>()
                    var x = d("2101-01-01"); while (x <= d("2160-12-31")) { got.add(c.reason(x)); x = x.plusDays(1) }
                    results[t] = got
                } catch (e: Throwable) { crashes[t] = e }
            }.also { it.start() }
        }
        start.countDown(); ts.forEach { it.join() }
        for (t in 0 until 8) { ok("thread $t crashed: ${crashes[t]}", crashes[t] == null); eq("thread $t result", results[t] == want, true) }
    }

}

/** Registered FIRST, so its first pass runs JIT-cold with no year tables built yet (the strict measurement). */
private fun registerTiming() {
    // ---- speed: 1,000,000 isOff calls on random dates 2020-2035 ----
    case("timing", "1,000,000 isOff calls (random 2020-2035, seed 20261108) < 2000 ms, results == oracle") {
        val c = cal(ranges = listOf(r("2027-06-15", "2027-09-10"), r("2030-02-01", "2030-02-03"), r("2024-12-20", "2025-01-05")),
            work = setOf(d("2026-11-26"), d("2031-07-04")))
        val rnd = Random(20261108L)
        val lo = d("2020-01-01").toEpochDay(); val span = (d("2035-12-31").toEpochDay() - lo + 1).toInt()
        val dates = Array(1_000_000) { LocalDate.ofEpochDay(lo + rnd.nextInt(span)) }
        var offs1 = 0
        val t0 = System.nanoTime()
        for (x in dates) if (c.isOff(x)) offs1++
        val firstMs = (System.nanoTime() - t0) / 1_000_000.0
        var offs2 = 0
        val t1 = System.nanoTime()
        for (x in dates) if (c.isOff(x)) offs2++
        val secondMs = (System.nanoTime() - t1) / 1_000_000.0
        val hol = oMap(ALLK, 2019..2036)
        var want = 0; for (x in dates) if (oReason(c, x, hol) != null) want++
        timingLine = "TIMING isOff x1,000,000 random dates 2020-2035: first pass %.1f ms, second pass %.1f ms (limit 2000 ms on the first pass); off=%d"
            .format(firstMs, secondMs, offs1)
        ok("first pass ${"%.1f".format(firstMs)} ms < 2000", firstMs < 2000.0)
        eq("off count pass 1 == oracle", offs1, want); eq("off count pass 2 == pass 1", offs2, offs1)
    }
}

/*
 * Mutation self-checks: plausible wrong rule sets (written in the test, not in the library) must be CAUGHT by the same
 * ground truth the real rules pass (OPM rows + OPM year sets + the Christmas Eve table + "no Juneteenth before 2021").
 * Proves the tables above can fail, so a green run means something.
 */
private fun registerMutants(opm: List<Row>) {
    val eves = mapOf(2021 to "2021-12-23", 2022 to "2022-12-23", 2023 to "2023-12-22", 2024 to "2024-12-24",
        2025 to "2025-12-24", 2026 to "2026-12-24", 2027 to "2027-12-23", 2028 to "2028-12-22", 2029 to "2029-12-24",
        2030 to "2030-12-24").mapValues { d(it.value) }
    val years = opm.map { it.year }.distinct()
    fun misses(rule: (String, Int) -> LocalDate?): Int {
        var n = 0
        for (row in opm) if (rule(row.key, row.year) != row.date) n++
        for (y in years) for (k in FEDERAL) if (rule(k, y) != null && opm.none { it.year == y && it.key == k }) n++
        for ((y, e) in eves) if (rule(Holidays.CHRISTMAS_EVE, y) != e) n++
        for (y in listOf(2019, 2020)) if (rule(Holidays.JUNETEENTH, y) != null) n++
        return n
    }
    case("mutation", "control: the oracle itself has 0 misses against the ground truth") {
        eq("misses", misses(::oObserved), 0)
    }
    case("mutation", "control: the library rules have 0 misses against the ground truth") {
        eq("misses", misses { k, y -> Holidays.observed(k, y) }, 0)
    }
    val mutants = ArrayList<Pair<String, (String, Int) -> LocalDate?>>()
    fun m(name: String, f: (String, Int) -> LocalDate?) { mutants.add(name to f) }
    m("Christmas Eve always Dec 24") { k, y -> if (k == Holidays.CHRISTMAS_EVE) LocalDate.of(y, 12, 24) else oObserved(k, y) }
    m("Christmas Eve = day before Christmas observed (may be a weekend)") { k, y ->
        if (k == Holidays.CHRISTMAS_EVE) oShift(LocalDate.of(y, 12, 25)).minusDays(1) else oObserved(k, y) }
    m("New Year's Day on Saturday -> Monday Jan 3") { k, y ->
        if (k == Holidays.NEW_YEAR && LocalDate.of(y, 1, 1).dayOfWeek == DayOfWeek.SATURDAY) LocalDate.of(y, 1, 3)
        else oObserved(k, y) }
    m("New Year's Day never moves to Dec 31 (Saturday stays Jan 1)") { k, y ->
        if (k == Holidays.NEW_YEAR && LocalDate.of(y, 1, 1).dayOfWeek == DayOfWeek.SATURDAY) LocalDate.of(y, 1, 1)
        else oObserved(k, y) }
    m("no weekend shift at all") { k, y ->
        when (k) {
            Holidays.NEW_YEAR -> LocalDate.of(y, 1, 1)
            Holidays.INDEPENDENCE -> LocalDate.of(y, 7, 4)
            Holidays.VETERANS -> LocalDate.of(y, 11, 11)
            Holidays.CHRISTMAS -> LocalDate.of(y, 12, 25)
            Holidays.JUNETEENTH -> if (y >= 2021) LocalDate.of(y, 6, 19) else null
            else -> oObserved(k, y)
        } }
    m("Juneteenth from 2020") { k, y -> if (k == Holidays.JUNETEENTH && y == 2020) d("2020-06-19") else oObserved(k, y) }
    m("Memorial Day = 4th Monday of May") { k, y -> if (k == Holidays.MEMORIAL) oNth(y, 5, DayOfWeek.MONDAY, 4) else oObserved(k, y) }
    m("Thanksgiving = last Thursday of November") { k, y ->
        if (k == Holidays.THANKSGIVING) oLast(y, 11, DayOfWeek.THURSDAY) else oObserved(k, y) }
    m("MLK = 3rd Monday counted from Jan 2 (off-by-one start)") { k, y ->
        if (k == Holidays.MLK) oNth(y, 1, DayOfWeek.MONDAY, if (LocalDate.of(y, 1, 1).dayOfWeek == DayOfWeek.MONDAY) 4 else 3)
        else oObserved(k, y) }
    m("Sunday holidays -> Friday before (wrong direction)") { k, y ->
        val a = Holidays.actual(k, y)
        if (a != null && k in setOf(Holidays.INDEPENDENCE, Holidays.VETERANS, Holidays.CHRISTMAS, Holidays.JUNETEENTH) &&
            a.dayOfWeek == DayOfWeek.SUNDAY) a.minusDays(2) else oObserved(k, y) }
    for ((name, rule) in mutants) {
        case("mutation", "mutant caught: $name") { val n = misses(rule); ok("mutant not caught (misses=$n)", n > 0) }
    }
}

fun main(args: Array<String>) {
    val out = File(if (args.isNotEmpty()) args[0] else "build-jvm/calendar/results")
    out.mkdirs()
    val log = ArrayList<String>()
    var passed = 0
    var failed = 0
    var opmRows = 0
    var opmYears = ""
    try {
        val opm = parseOpm()
        opmRows = opm.size
        opmYears = opm.map { it.year }.distinct().sorted().let { "${it.first()}-${it.last()} (${it.size} years)" }
        registerTiming()
        register(opm)
        registerMutants(opm)
    } catch (t: Throwable) {
        failed++; log.add("FAIL [setup] parse/register: $t")
    }
    for (c in CASES) {
        val chk = Check()
        try { c.body.invoke(chk) } catch (t: Throwable) { chk.errs.add("EXCEPTION $t") }
        if (chk.errs.isEmpty()) { passed++; log.add("PASS [${c.group}] ${c.name}") }
        else { failed++; log.add("FAIL [${c.group}] ${c.name}: ${chk.errs.take(8).joinToString("; ")}") }
    }
    val groups = CASES.groupingBy { it.group }.eachCount().entries.joinToString(" ") { "${it.key}=${it.value}" }
    val summary = listOf(
        "CALENDAR cases=${passed + failed} passed=$passed failed=$failed",
        "CALENDAR OPM rows=$opmRows years=$opmYears (source: opm.gov federal-holidays tables, fetched 2026-11-08)",
        "CALENDAR groups: $groups",
        timingLine,
    ) + log.filter { it.startsWith("FAIL") } + listOf(if (failed == 0) "RESULT OK" else "RESULT FAIL")
    summary.forEach { println(it) }
    File(out, "summary.txt").writeText(summary.joinToString("\n") + "\n")
    File(out, "cases.txt").writeText(log.joinToString("\n") + "\n")
    if (failed != 0) exitProcess(1)
}
