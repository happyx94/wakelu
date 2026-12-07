package com.lulabs.wakelu.ui

import android.content.Context
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.X02Engine
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.util.Fmt
import com.lulabs.wakelu.ui.x02.X02Fmt

/*
 * 0.2 (lane A): row / widget text shared by the list card (AlarmCardBind) and the widgets (WidgetText).
 * HOURLY series show their REAL last ring from the engine facade (R5b S3: on a DST night "every 3 h until 7:00 AM"
 * must not be hour arithmetic); REPEAT keeps the 0.1 line.
 */
object X02Rows {
    /** "Every 3 h until 7:00 AM" (real last ring of the next night) / the 0.1 "then every N min × k" line.
     *  [a11y] (F4, emulator QA N1): the spoken form for the card's TalkBack text — same words, but a non-whole interval
     *  reads "3 h 30 min" (X02Fmt.interval) instead of "3.5 h"; REPEAT lines are unchanged. */
    fun seriesLine(ctx: Context, v: AlarmView, a11y: Boolean = false): String {
        val a = v.alarm
        val s = a.series ?: return ""
        if (s.style != Series.HOURLY) return Fmt.seriesLine(ctx, s)
        val first = v.next
        val last = if (first == null) null else runCatching {
            X02Engine.hourlyLastRing(Store.read(ctx), a, first, AlarmScheduler.zone())
        }.getOrNull()
        val every = if (a11y) X02Fmt.interval(ctx, s.intervalMin) else X02Fmt.hours(ctx, s.intervalMin)
        return if (last == null) X02Fmt.repeatWithin(ctx, a.hour, a.minute, s, a11y)
        else ctx.getString(R.string.x02_hourly_value, X02Fmt.obj(ctx, X02Fmt.objEnd(ctx, every)),
            X02Fmt.obj(ctx, Fmt.timeFull(ctx, last)))   // 0.4 lane-C2:zh1 (NIT-zh-1): zh 「每%1$s至%2$s」 is tight
    }
}
