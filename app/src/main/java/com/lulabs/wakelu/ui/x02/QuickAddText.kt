package com.lulabs.wakelu.ui.x02

import android.content.Context
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.quickadd.AskKind
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.quickadd.FailReason
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* Text for the Quick add panel (lane U): the preview line of a parsed Draft, its "Rings in …" line, ask questions, fail
 * reasons. Pure formatting over Fmt / X02Fmt. */
internal object QuickAddText {

    /** "Weekdays", "Mon, Wed, Fri", "Every day"; one-off: "Today" / "Tomorrow" / "Sun, Nov 9" (from its date or the
     *  previewed ring), or null when unknown. */
    fun days(ctx: Context, d: Draft, ringAt: Long?, zone: ZoneId): String? {
        val today = LocalDate.now(zone)
        if (d.days != 0) return when (d.days and Days.EVERY_DAY) {
            Days.EVERY_DAY -> ctx.getString(R.string.fmt_every_day)
            Days.WEEKDAYS -> ctx.getString(R.string.fmt_weekdays)
            Days.WEEKEND -> ctx.getString(R.string.fmt_weekends)
            else -> Fmt.weekOrder(ctx).filter { Days.has(d.days, it) }
                .joinToString(ctx.getString(R.string.fmt_list_sep)) { Fmt.dayShort(ctx, it) }
        }
        val date = d.date ?: ringAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: return null
        return Fmt.dateLabel(ctx, date, today)
    }

    /** "Weekdays · 6:45 AM · Gym" (the card's title). */
    fun title(ctx: Context, d: Draft, ringAt: Long?, zone: ZoneId): String {
        val t = X02Fmt.alarm(ctx, d.hour, d.minute, d.label)
        val day = days(ctx, d, ringAt, zone) ?: return t
        return ctx.getString(R.string.x02_dot, day, t)
    }

    /** A choice chip: just the time ("6:45 AM"), or day + time when choices differ by day (PAST asks). */
    fun choice(ctx: Context, d: Draft, kind: AskKind, zone: ZoneId): String {
        val t = Fmt.timeFull(ctx, d.hour, d.minute)
        if (kind != AskKind.PAST) return t
        val day = days(ctx, d, null, zone) ?: return t
        return ctx.getString(R.string.x02_dot, day, t)
    }

    /** Extra lines under the title: the repeat within the day and the days-off choice, when the text set them. Fix lane
     *  F2: a one-off never shows "Skips days off" (it rings on a day off; X02EditRules.quickAddDaysOffLine). */
    fun extras(ctx: Context, d: Draft): List<String> {
        val out = ArrayList<String>()
        if (d.series != null) out.add(X02Fmt.repeatWithin(ctx, d.hour, d.minute, d.series))
        when (com.lulabs.wakelu.ui.edit.X02EditRules.quickAddDaysOffLine(d.days, d.skipDaysOff)) {
            true -> out.add(ctx.getString(R.string.x02_qa_skips_days_off))
            false -> out.add(ctx.getString(R.string.x02_qa_rings_days_off))
            null -> {}
        }
        return out
    }

    /** "Rings in 20 h 39 min" or "Won't ring" (null ring). */
    fun ringsIn(ctx: Context, ringAt: Long?, now: Long): String =
        if (ringAt == null) ctx.getString(R.string.x02_qa_never)
        else ctx.getString(R.string.x02_qa_rings_in, Fmt.until(ctx, (ringAt - now).coerceAtLeast(0L)))

    fun ask(ctx: Context, kind: AskKind): String = ctx.getString(when (kind) {
        AskKind.AM_PM -> R.string.x02_qa_ask_ampm
        AskKind.NOON_MIDNIGHT -> R.string.x02_qa_ask_noon
        AskKind.PAST -> R.string.x02_qa_ask_past
    })

    /** One-line reason; null for EMPTY (nothing to say while the field is empty). */
    fun fail(ctx: Context, r: FailReason): String? = when (r) {
        FailReason.EMPTY -> null
        FailReason.NO_TIME -> ctx.getString(R.string.x02_qa_fail_no_time)
        FailReason.BAD_TIME -> ctx.getString(R.string.x02_qa_fail_bad_time)
        FailReason.BAD_DATE -> ctx.getString(R.string.x02_qa_fail_bad_date)
        FailReason.CONFLICT -> ctx.getString(R.string.x02_qa_fail_conflict)
        FailReason.BAD_REPEAT -> ctx.getString(R.string.x02_qa_fail_bad_repeat)
        FailReason.TOO_LONG -> ctx.getString(R.string.x02_qa_fail_too_long)
    }
}
