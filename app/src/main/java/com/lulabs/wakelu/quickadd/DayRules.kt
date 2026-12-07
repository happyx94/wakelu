package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.engine.Days
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/* Lane Q: what the day tokens mean together — one-off date, one-off weekday, or a repeating mask. */
internal class DayPlan(
    /** Repeating mask (0 = one-off). */
    val mask: Int,
    /** Explicit date from today/tomorrow/11/26/明天… (null = none). [yearGiven] = typed with a year. */
    val date: LocalDate?,
    val yearGiven: Boolean,
    /** One-off weekday bit (0 = none). */
    val wdOnce: Int,
)

internal object DayRules {
    /** Monday=0 … Sunday=6 for a LocalDate. */
    fun wdIndex(d: LocalDate): Int = d.dayOfWeek.value - 1

    fun validMd(y: Int, mo: Int, d: Int): Boolean =
        y in 1900..2200 && mo in 1..12 && d >= 1 && d <= java.time.YearMonth.of(y, mo).lengthOfMonth()

    /** Rotate a days mask one day later (Mon -> Tue … Sun -> Mon): "weekdays at midnight" = the midnights ending them. */
    fun rotate(mask: Int): Int = ((mask shl 1) and Days.EVERY_DAY) or (if (mask and Days.SUN != 0) Days.MON else 0)

    fun instant(d: LocalDate, h: Int, m: Int, zone: ZoneId): Long =
        ZonedDateTime.of(d, LocalTime.of(h, m), zone).toInstant().toEpochMilli()

    /** Resolve the day tokens; returns a Fail for BAD_DATE / CONFLICT. */
    fun plan(sc: Scan, today: LocalDate): Any {
        val dated = sc.dates.filter { it.kind == DateTok.ABS || it.kind == DateTok.REL }.sortedBy { it.start }
        val wds = sc.dates.filter { it.kind == DateTok.WD }.sortedBy { it.start }
        val sets = sc.dates.filter { it.kind == DateTok.SET }.sortedBy { it.start }
        val repeating = sets.isNotEmpty() || wds.any { it.repeat } || wds.size >= 2
        var mask = 0
        if (repeating) { for (t in sets) mask = mask or t.mask; for (t in wds) mask = mask or t.mask }
        val wdOnce = if (!repeating && wds.size == 1) wds[0].mask else 0
        var date: LocalDate? = null
        var yearGiven = false
        var first: DateTok? = null
        for (t in dated) {
            val d: LocalDate = when (t.kind) {
                DateTok.REL -> today.plusDays(t.offset.toLong())
                else -> {
                    if (t.year != 0) {
                        if (!validMd(t.year, t.month, t.day)) return Parse.Fail(FailReason.BAD_DATE, t.start)
                        yearGiven = true
                        LocalDate.of(t.year, t.month, t.day)
                    } else {
                        val y = today.year
                        val thisYear = if (validMd(y, t.month, t.day)) LocalDate.of(y, t.month, t.day) else null
                        when {
                            thisYear != null && !thisYear.isBefore(today) -> thisYear
                            validMd(y + 1, t.month, t.day) -> LocalDate.of(y + 1, t.month, t.day)
                            else -> return Parse.Fail(FailReason.BAD_DATE, t.start)
                        }
                    }
                }
            }
            if (date == null) { date = d; first = t } else if (d != date) return Parse.Fail(FailReason.CONFLICT, t.start)
        }
        if (date != null && (repeating || wdOnce != 0)) {
            val dayTok = (sets + wds).minByOrNull { it.start }!!
            if (repeating) return Parse.Fail(FailReason.CONFLICT, maxOf(dayTok.start, first!!.start))
            if (wdIndex(date) != Integer.numberOfTrailingZeros(wdOnce)) return Parse.Fail(FailReason.CONFLICT, maxOf(dayTok.start, first!!.start))
            return DayPlan(0, date, yearGiven, 0)
        }
        return DayPlan(mask, date, yearGiven, wdOnce)
    }

    /** First date >= today whose weekday is [bit] and whose [h]:[m] (+[shift] days) is still ahead of [now]. */
    fun nextWeekday(bit: Int, h: Int, m: Int, shift: Int, now: Long, today: LocalDate, zone: ZoneId): LocalDate {
        val want = Integer.numberOfTrailingZeros(bit)
        for (k in 0..14) {
            val d = today.plusDays(k.toLong())
            if (wdIndex(d) == want && instant(d.plusDays(shift.toLong()), h, m, zone) > now) return d.plusDays(shift.toLong())
        }
        return today.plusDays(7)
    }

    /** The PAST answer for an explicit date that has passed: typed with a year in the past -> the next upcoming same
     *  month/day; otherwise (today) -> tomorrow at the same time. */
    fun pastFix(d: LocalDate, h: Int, m: Int, now: Long, today: LocalDate, zone: ZoneId): LocalDate {
        if (d.isBefore(today)) {
            for (y in today.year..today.year + 8) {
                if (validMd(y, d.monthValue, d.dayOfMonth)) {
                    val c = LocalDate.of(y, d.monthValue, d.dayOfMonth)
                    if (!c.isBefore(today) && instant(c, h, m, zone) > now) return c
                }
            }
        }
        return d.plusDays(1).let { if (instant(it, h, m, zone) > now) it else today.plusDays(1) }
    }
}
