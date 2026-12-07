package com.lulabs.wakelu.daysoff

import java.time.LocalDate

/*
 * Lane C (Wakelu 0.2 "Days off"): helpers for the Days off screen, the alarm editor hint and backup/restore.
 * Extension functions (the contract files stay frozen); from another package import them, e.g.
 * `import com.lulabs.wakelu.daysoff.nextObserved`. PURE KOTLIN (java.time only); callers pass "today" — nothing here
 * reads the clock.
 */

/**
 * The next OBSERVED day off of holiday [key] on or after [from] (inclusive: on Thanksgiving itself it returns today),
 * for the checklist line "Thanksgiving · Thu, Nov 26". Null for an unknown key, or when there is none within
 * HolidayRules.MIN_YEAR..MAX_YEAR. Note New Year's Day can come out in late December (e.g. from 2027-12-01 -> Fri
 * 2027-12-31, New Year's Day 2028 observed), and from 2028-01-01 the next one is 2029-01-01.
 */
fun Holidays.nextObserved(key: String, from: LocalDate): LocalDate? {
    if (HolidayRules.indexOf(key) < 0) return null
    if (from.year > HolidayRules.MAX_YEAR) return null
    // observed(key, y) strictly increases with y, and is never later than Dec 31 of y (New Year's Day may be Dec 31 of
    // y-1), so scanning y upward from from.year-1 and returning the first date >= from is exact.
    var y = maxOf(from.year - 1, HolidayRules.MIN_YEAR)
    while (y <= HolidayRules.MAX_YEAR) {
        val d = HolidayRules.observed(key, y)
        if (d != null && !d.isBefore(from)) return d
        y++
    }
    return null
}

/**
 * 1.0 lane FXB (OBS-6, QA-EMU-vc14): the Days off screen's holiday checklist in the order they come up from [from] —
 * soonest next observed day off first ([nextObserved], so the order matches the date each row shows). Ties and keys
 * with no next date keep their [Holidays.ALL] order (unknown dates last). [Holidays.ALL] itself (the frozen contract's
 * display list) is unchanged; this only re-orders it. Before 1.0 the screen listed calendar order, so in November the
 * next ones (Veterans Day, Thanksgiving) sat at the bottom after New Year's Day of the next year.
 */
fun Holidays.byNextObserved(from: LocalDate, keys: List<String> = ALL): List<String> {
    val next = keys.associateWith { nextObserved(it, from) }
    return keys.withIndex().sortedWith(compareBy<IndexedValue<String>>({ next[it.value] == null }, { next[it.value] }, { it.index }))
        .map { it.value }
}

/**
 * A tidy copy for storage/backup/display: ranges with start > end are DROPPED (they never count as days off anyway) and
 * the rest are SORTED by start, then end (stable: equal ranges keep their order). Nothing is merged — overlapping or
 * adjacent ranges stay separate entries with their own notes. usHolidays, holidays (unknown keys are kept for forward
 * compatibility; isOff ignores them) and workdays are unchanged. The set of days off is unchanged; only the
 * "range:<index>" numbers of reason() can change, because they refer to the list the calendar holds.
 */
fun DaysOffCalendar.normalized(): DaysOffCalendar {
    val tidy = ranges.filter { !it.start.isAfter(it.end) }
        .sortedWith(compareBy<DayRange>({ it.start }, { it.end }))
    return if (tidy == ranges) this else copy(ranges = tidy)
}

/**
 * A copy without the entries that ended before [cutoff]: ranges whose end is before it (a range with start > end is
 * dropped only when both its dates are before it) and workdays before it. A range or workday ON the cutoff date is kept;
 * remaining ranges keep their order (no sorting). The Days off screen passes cutoff = today minus 30 days to auto-hide
 * old entries (SPEC_0.2 §1: "past entries auto-hide after 30 days"). Days off on or after [cutoff] are unchanged.
 */
fun DaysOffCalendar.prunedBefore(cutoff: LocalDate): DaysOffCalendar {
    val keptRanges = ranges.filter { !(it.end.isBefore(cutoff) && it.start.isBefore(cutoff)) }
    val keptWorkdays = workdays.filterTo(LinkedHashSet<LocalDate>()) { !it.isBefore(cutoff) }
    if (keptRanges.size == ranges.size && keptWorkdays.size == workdays.size) return this
    return copy(ranges = keptRanges, workdays = keptWorkdays)
}

/** Longest span [offDatesBetween] scans: 3,660 days (just over 10 years). */
const val OFF_DATES_MAX_SPAN_DAYS: Int = 3660

/**
 * Every day off in [from]..[to] (both inclusive, ascending), each with its [DaysOffCalendar.reason] (holiday key or
 * "range:<index>") — e.g. for the editor hint "Next skip: Thu, Nov 26 · Thanksgiving". Empty when from > to. At most
 * [OFF_DATES_MAX_SPAN_DAYS] days starting at [from] are scanned: a longer span is cut to from + 3,659 days (so a range
 * like LocalDate.MIN..MAX can't run forever).
 */
fun DaysOffCalendar.offDatesBetween(from: LocalDate, to: LocalDate): List<Pair<LocalDate, String>> {
    if (from.isAfter(to)) return emptyList()
    val start = from.toEpochDay()
    val end = minOf(to.toEpochDay(), start + OFF_DATES_MAX_SPAN_DAYS - 1)
    val out = ArrayList<Pair<LocalDate, String>>()
    var e = start
    while (e <= end) {
        val d = LocalDate.ofEpochDay(e)
        val r = reason(d)
        if (r != null) out.add(d to r)
        e++
    }
    return out
}
