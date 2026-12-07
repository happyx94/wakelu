package com.lulabs.wakelu.util

import android.content.Context
import android.text.format.DateFormat
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.kit.DisplayRules
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.WeekFields
import java.util.Locale

/*
 * Shared formatting (12/24 h, countdowns, repeat days) for UI, widgets and notifications.
 * Owned by lane C (app UI). Signatures are a CONTRACT for lanes B and D: add functions freely, don't change these.
 * Strings: res/values/strings_fmt.xml (+ values-zh-rTW/strings_fmt.xml).
 */
object Fmt {
    fun is24(ctx: Context): Boolean = DateFormat.is24HourFormat(ctx)
    fun locale(ctx: Context): Locale = ctx.resources.configuration.locales[0]
    private fun isZh(ctx: Context) = locale(ctx).language == "zh"

    /** "6:45" (12 h, no marker) or "06:45" (24 h). */
    fun time(ctx: Context, hour: Int, minute: Int): String =
        if (is24(ctx)) String.format(Locale.US, "%02d:%02d", hour, minute)
        else String.format(Locale.US, "%d:%02d", if (hour % 12 == 0) 12 else hour % 12, minute)

    /** "AM"/"PM" ("上午"/"下午" in zh) or null in 24 h. */
    fun amPm(ctx: Context, hour: Int): String? =
        if (is24(ctx)) null else ctx.getString(if (hour < 12) R.string.fmt_am else R.string.fmt_pm)

    /** true when the AM/PM marker goes before the time (zh: 上午 6:45). */
    fun amPmFirst(ctx: Context): Boolean = isZh(ctx)

    /** "6:45 AM" / "上午 6:45" / "06:45". */
    fun timeFull(ctx: Context, hour: Int, minute: Int): String {
        val t = time(ctx, hour, minute); val m = amPm(ctx, hour) ?: return t
        return if (amPmFirst(ctx)) "$m $t" else "$t $m"
    }

    fun timeFull(ctx: Context, epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val z = Instant.ofEpochMilli(epochMs).atZone(zone)
        return timeFull(ctx, z.hour, z.minute)
    }

    /** Short countdown: "in 6 h 12 min" / "6 小時 12 分鐘後"; under a minute: "in under a minute".
     *  0.1.1 (lane A2, QA V4-N1): FLOORED via DisplayRules.countdown — 23 h 59 min stays "in 23 h 59 min", never "1 d". */
    fun until(ctx: Context, deltaMs: Long): String {
        val c = DisplayRules.countdown(deltaMs)
        if (c.underMinute) return ctx.getString(R.string.fmt_until_now)
        if (c.days > 0L) {
            return if (c.hours == 0L) ctx.getString(R.string.fmt_until_d, c.days)
            else ctx.getString(R.string.fmt_until_dh, c.days, c.hours)
        }
        return when {
            c.hours == 0L -> ctx.getString(R.string.fmt_until_m, c.minutes)
            c.minutes == 0L -> ctx.getString(R.string.fmt_until_h, c.hours)
            else -> ctx.getString(R.string.fmt_until_hm, c.hours, c.minutes)
        }
    }

    /** Header line: "Alarm in 6 hours 12 minutes" / "6 小時 12 分鐘後響鈴" (main list big title + editor countdown).
     *  0.1.1: FLOORED like [until] (under 24 h: hours + minutes; from 24 h: days + hours). */
    fun untilLong(ctx: Context, deltaMs: Long): String {
        val c = DisplayRules.countdown(deltaMs)
        if (c.underMinute) return ctx.getString(R.string.fmt_head_now)
        val r = ctx.resources
        val parts = ArrayList<String>()
        if (c.days > 0L) {
            val d = c.days.toInt(); val hh = c.hours.toInt()
            parts.add(r.getQuantityString(R.plurals.fmt_days, d, d))
            if (hh > 0) parts.add(r.getQuantityString(R.plurals.fmt_hours, hh, hh))
        } else {
            val h = c.hours.toInt(); val m = c.minutes.toInt()
            if (h > 0) parts.add(r.getQuantityString(R.plurals.fmt_hours, h, h))
            if (m > 0) parts.add(r.getQuantityString(R.plurals.fmt_minutes, m, m))
        }
        return ctx.getString(R.string.fmt_head_in, parts.joinToString(ctx.getString(R.string.fmt_join)))
    }

    /** First day of the week for the current locale (US/TW: Sunday). */
    fun firstDay(ctx: Context): DayOfWeek = WeekFields.of(locale(ctx)).firstDayOfWeek

    /** The 7 days in display order starting at [firstDay]. */
    fun weekOrder(ctx: Context): List<DayOfWeek> { val f = firstDay(ctx); return (0..6).map { f.plus(it.toLong()) } }

    /** One-letter (EN "S M T W T F S") / one-character (zh "日 一 二 …") day label. */
    fun dayLetter(ctx: Context, d: DayOfWeek): String =
        ctx.resources.getStringArray(R.array.fmt_day_letters)[d.value - 1]

    /** Short day name: "Mon" / "週一". */
    fun dayShort(ctx: Context, d: DayOfWeek): String =
        ctx.resources.getStringArray(R.array.fmt_day_short)[d.value - 1]

    /** "Today" / "Tomorrow" / "Sun, Nov 9" (locale medium date without year when this year). */
    fun dateLabel(ctx: Context, date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
        today -> ctx.getString(R.string.fmt_today)
        today.plusDays(1) -> ctx.getString(R.string.fmt_tomorrow)
        else -> {
            val skeleton = if (date.year == today.year) "EEEMMMd" else "EEEMMMdy"
            val pattern = DateFormat.getBestDateTimePattern(locale(ctx), skeleton)
            date.format(DateTimeFormatter.ofPattern(pattern, locale(ctx)))
        }
    }

    /** The day label date of a one-off alarm (0.1.1, QA V3-N2; the ONE rule, see DisplayRules.oneOffDate): its set date
     *  while that ring is ahead, else the date of [nextRingMs] (pass the ring's occurrence), else the day it would ring
     *  if switched on now (today / tomorrow). Same label on and off — never "Once". Widgets may call this directly. */
    fun oneOffDate(a: Alarm, nextRingMs: Long?, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        DisplayRules.oneOffDate(a.hour, a.minute, a.date, nextRingMs, nowMs, zone)

    /** Repeat summary for an alarm card: "Every day", "Weekdays", "Weekends", "Mon, Wed, Fri"; for a one-off the
     *  day of [oneOffDate] ("Today", "Tomorrow", "Sun, Nov 9"), switched on or off. */
    fun repeatSummary(ctx: Context, a: Alarm, nextRingMs: Long?, zone: ZoneId = ZoneId.systemDefault()): String {
        val nowMs = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        if (a.repeating) return when (a.days and Days.EVERY_DAY) {
            Days.EVERY_DAY -> ctx.getString(R.string.fmt_every_day)
            Days.WEEKDAYS -> ctx.getString(R.string.fmt_weekdays)
            Days.WEEKEND -> ctx.getString(R.string.fmt_weekends)
            else -> weekOrder(ctx).filter { Days.has(a.days, it) }.joinToString(ctx.getString(R.string.fmt_list_sep)) { dayShort(ctx, it) }
        }
        return dateLabel(ctx, oneOffDate(a, nextRingMs, nowMs, zone), today)
    }

    /** 0.2.0 fix lane F5 (emulator QA BUG E6): the days words of a row whose time is [shown] (DisplayRules.shown, THE
     *  row time rule): a one-off with an instant names that instant's day (DisplayRules.shownDate, never before today),
     *  so "1:00 AM · Tomorrow" for a later Every-N-hours feed, never "10:00 PM · Tomorrow"; anything else (a repeating
     *  alarm, an off row) is exactly [repeatSummary] with [nextRingMs] (the ring's occurrence). */
    fun rowDays(ctx: Context, a: Alarm, nextRingMs: Long?, shown: DisplayRules.Shown, zone: ZoneId = ZoneId.systemDefault(),
                nowMs: Long = System.currentTimeMillis()): String {
        if (a.repeating) return repeatSummary(ctx, a, nextRingMs, zone)
        val day = DisplayRules.shownDate(shown, nowMs, zone) ?: return repeatSummary(ctx, a, nextRingMs, zone)
        return dateLabel(ctx, day, Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
    }

    /** "Mon 6:45 AM" / "週一 上午 6:45" (today/tomorrow use the words; [mid] = lower-case words for use inside a sentence). */
    fun whenShort(ctx: Context, epochMs: Long, zone: ZoneId = ZoneId.systemDefault(), mid: Boolean = false): String {
        val z = Instant.ofEpochMilli(epochMs).atZone(zone)
        return whenShort(ctx, epochMs, z.hour, z.minute, zone, mid)
    }

    /** 0.2.0 fix lane F6 (R5-delta2 N4): [whenShort] with the time given — the day of [epochMs] with [hour]:[minute]
     *  (a DisplayRules.Shown, so the Alarms widget header names its ring exactly as the rows do). */
    fun whenShort(ctx: Context, epochMs: Long, hour: Int, minute: Int, zone: ZoneId = ZoneId.systemDefault(), mid: Boolean = false): String {
        val z = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = LocalDate.now(zone)
        val day = when (z.toLocalDate()) {
            today -> ctx.getString(if (mid) R.string.fmt_today_mid else R.string.fmt_today)
            today.plusDays(1) -> ctx.getString(if (mid) R.string.fmt_tomorrow_mid else R.string.fmt_tomorrow)
            else -> if (z.toLocalDate().isBefore(today.plusDays(7))) dayShort(ctx, z.dayOfWeek) else dateLabel(ctx, z.toLocalDate(), today)
        }
        return ctx.getString(R.string.fmt_day_time, day, timeFull(ctx, hour, minute))
    }

    /** Medium date for pickers/notes: "Nov 20, 2026" / "2026年11月20日". */
    fun dateMedium(ctx: Context, date: LocalDate): String =
        date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale(ctx)))

    /** Short date: "Nov 20" / "11月20日" (year added when it isn't this year). */
    fun dateShort(ctx: Context, date: LocalDate, today: LocalDate = LocalDate.now()): String {
        val skeleton = if (date.year == today.year) "MMMd" else "MMMdy"
        val pattern = DateFormat.getBestDateTimePattern(locale(ctx), skeleton)
        return date.format(DateTimeFormatter.ofPattern(pattern, locale(ctx)))
    }

    /** Main-screen header line for the next ring: "Mon, Nov 9 · 6:45 AM" / "11月9日 週一 · 上午 6:45" (always the date).
     *  [unit] wraps the date and the time separately (RC7 F-S5b-3: the main screen passes TextFit.keepTogether so a big
     *  font breaks only at " · ", never inside 「週三」). */
    fun nextRingLine(ctx: Context, epochMs: Long, zone: ZoneId = ZoneId.systemDefault(), unit: (String) -> String = { it }): String {
        val z = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = LocalDate.now(zone)
        val skeleton = if (z.year == today.year) "EEEMMMd" else "EEEMMMdy"
        val pattern = DateFormat.getBestDateTimePattern(locale(ctx), skeleton)
        val date = z.toLocalDate().format(DateTimeFormatter.ofPattern(pattern, locale(ctx)))
        return ctx.getString(R.string.fmt_date_dot_time, unit(date), unit(timeFull(ctx, z.hour, z.minute)))
    }

    /** Series sub-line: "then every 10 min × 3" / "之後每 10 分鐘再響 3 次". */
    fun seriesLine(ctx: Context, s: Series): String = ctx.getString(R.string.fmt_series, s.intervalMin, s.count)

    /** Full series summary: "6:30 AM, then every 10 min × 3 (until 7:00 AM)" / "上午 6:30，之後每 10 分鐘再響 3 次（到上午 7:00）". */
    fun seriesSummary(ctx: Context, hour: Int, minute: Int, s: Series): String {
        val end = hour * 60 + minute + s.intervalMin * s.count
        val eh = (end / 60) % 24; val em = end % 60
        return ctx.getString(R.string.fmt_series_full, timeFull(ctx, hour, minute), seriesLine(ctx, s), timeFull(ctx, eh, em))
    }
}
