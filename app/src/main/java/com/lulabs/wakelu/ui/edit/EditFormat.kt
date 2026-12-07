package com.lulabs.wakelu.ui.edit

import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.Tones
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/* Text for the edit screen (lane C2): summaries and value lines. Strings: res/values/strings_edit.xml (+ zh-rTW). */
object EditFormat {
    private const val TAG = "WakeluEdit"

    /** "Mon, Nov 9" / "11月9日 週一" (year added when it isn't this year). */
    fun dateText(ctx: Context, d: LocalDate, today: LocalDate): String {
        val loc = Fmt.locale(ctx)
        val pattern = DateFormat.getBestDateTimePattern(loc, if (d.year == today.year) "EEEMMMd" else "EEEMMMdy")
        return d.format(DateTimeFormatter.ofPattern(pattern, loc))
    }

    /** "Every day", "Weekdays", "Every Mon, Wed, Fri"; one-off: "Tomorrow · Mon, Nov 9" (date or next occurrence). */
    fun repeatLine(ctx: Context, a: Alarm, nextOccurrenceMs: Long?, zone: ZoneId, nowMs: Long): String {
        if (a.repeating) return when (a.days and Days.EVERY_DAY) {
            Days.EVERY_DAY -> ctx.getString(R.string.edit_repeat_every_day)
            Days.WEEKDAYS -> ctx.getString(R.string.edit_repeat_weekdays)
            Days.WEEKEND -> ctx.getString(R.string.edit_repeat_weekends)
            else -> ctx.getString(R.string.edit_repeat_days,
                Fmt.weekOrder(ctx).filter { Days.has(a.days, it) }.joinToString(ctx.getString(R.string.fmt_list_sep)) { Fmt.dayShort(ctx, it) })
        }
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val today = now.toLocalDate()
        // 0.1.1 (lane A3, R3-N4): the card's rule (Fmt.oneOffDate), so card and editor name the same day. One exception:
        // a date picked in this draft that is no longer ahead stays shown as picked — the "won't ring" warning and the
        // refused Save are about exactly that day (a stored stale date is already cleared by EditLogic.normalizeLoaded,
        // except — vc8, lane A4, R5-S1 — on a busy one-off: that date is today, where it rings / is snoozed, so "Today").
        val d = a.date?.takeIf { !DisplayRules.dateAhead(it, a.hour, a.minute, nowMs, zone) }
            ?: Fmt.oneOffDate(a, nextOccurrenceMs, nowMs, zone)
        val full = dateText(ctx, d, today)
        return when (d) {
            today -> ctx.getString(R.string.edit_date_today, full)
            today.plusDays(1) -> ctx.getString(R.string.edit_date_tomorrow, full)
            else -> full
        }
    }

    /** Countdown for the toast: "6 h 12 min" / "6 小時 12 分鐘". */
    fun duration(ctx: Context, deltaMs: Long): String {
        if (deltaMs < 60_000L) return ctx.getString(R.string.edit_dur_now)
        val (d, h, m) = EditLogic.split(deltaMs)
        return when {
            d > 0 && h == 0L -> ctx.getString(R.string.edit_dur_d, d)
            d > 0 -> ctx.getString(R.string.edit_dur_dh, d, h)
            h == 0L -> ctx.getString(R.string.edit_dur_m, m)
            m == 0L -> ctx.getString(R.string.edit_dur_h, h)
            else -> ctx.getString(R.string.edit_dur_hm, h, m)
        }
    }

    fun minutes(ctx: Context, n: Int): String = ctx.resources.getQuantityString(R.plurals.edit_minutes, n, n)
    fun times(ctx: Context, n: Int): String =
        if (n < 0) ctx.getString(R.string.edit_snooze_unlimited) else ctx.resources.getQuantityString(R.plurals.edit_times, n, n)

    /** "5 minutes, 3 times" or "Off". */
    fun snoozeLine(ctx: Context, a: Alarm): String =
        if (a.snoozeMin <= 0) ctx.getString(R.string.edit_off)
        else ctx.getString(R.string.edit_snooze_value, minutes(ctx, a.snoozeMin), times(ctx, a.snoozeMax))

    fun gradualLine(ctx: Context, sec: Int): String = when {
        sec <= 0 -> ctx.getString(R.string.edit_off)
        sec < 60 || sec % 60 != 0 -> ctx.resources.getQuantityString(R.plurals.edit_seconds, sec, sec)
        else -> minutes(ctx, sec / 60)
    }

    /** "Every 10 min × 3" or "Off". */
    fun seriesValue(ctx: Context, s: Series?): String =
        if (s == null) ctx.getString(R.string.edit_off) else ctx.getString(R.string.edit_series_value, s.intervalMin, s.count)

    /** "6:30 AM, then every 10 min × 3 (until 7:00 AM)". [occurrenceMs] (the engine's ring) gives the true end.
     *  F4 (emulator QA N1): an Every-N-hours series reads in hours — "10:00 PM, then 3 more, every 3 h (until 7:00 AM)",
     *  "… every 3 h 30 min …" — never "every 180 min"; a "then every N min" series keeps minutes. */
    fun seriesSummary(ctx: Context, a: Alarm, occurrenceMs: Long?, zone: ZoneId): String? {
        val s = a.series ?: return null
        val until = if (occurrenceMs != null) Fmt.timeFull(ctx, occurrenceMs + s.intervalMin * s.count * 60_000L, zone)
        else EditLogic.seriesEnd(a.hour, a.minute, s).let { Fmt.timeFull(ctx, it.first, it.second) }
        // 0.4 lane-C2:zh1 (NIT-zh-1): the zh templates are tight around 每 / 至 (「（至%4$s）」); obj puts the one space
        // back before a 24 h time (「（至 07:00）」), objEnd after an interval ending in Latin text. EN: no-ops.
        val untilText = X02Fmt.obj(ctx, until)
        if (X02Fmt.speaksHours(s)) return ctx.getString(R.string.x02f4_hourly_summary, Fmt.timeFull(ctx, a.hour, a.minute),
            X02Fmt.obj(ctx, X02Fmt.objEnd(ctx, X02Fmt.interval(ctx, s.intervalMin))), s.count, untilText)
        return ctx.getString(R.string.edit_series_summary, Fmt.timeFull(ctx, a.hour, a.minute), s.intervalMin, s.count, untilText)
    }

    /** Sound name for the row; never throws (falls back to the bundled name / "Custom sound"). */
    fun soundName(ctx: Context, sound: String): String {
        Tones.builtinFor(sound)?.let { return ctx.getString(it.nameRes) }
        return try { Tones.displayName(ctx, sound) } catch (t: Throwable) {
            Log.w(TAG, "displayName failed", t); ctx.getString(R.string.edit_sound_custom)
        }
    }
}
