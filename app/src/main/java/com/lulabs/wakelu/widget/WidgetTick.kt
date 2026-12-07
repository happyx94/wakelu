package com.lulabs.wakelu.widget

import android.app.AlarmManager
import android.content.Context
import java.time.ZoneId

/*
 * Lane D. Countdown refresh without waking the phone. ONE pending non-wakeup AlarmManager.set(RTC, t, pi) at a time
 * (re-planned on every redraw; FLAG_UPDATE_CURRENT replaces it). RTC (not RTC_WAKEUP) never wakes the device: if the
 * screen is off it fires at the next wake, which is exactly when a stale countdown could first be seen. set() is inexact
 * on API 19+, so no exact-alarm permission is involved and the OS may batch it.
 * Granularity of t, by how far away the next ring is (the text shows minutes):
 *   < 1 h -> next minute boundary; < 3 h -> next 5-minute boundary; otherwise next 15-minute boundary;
 *   and never later than the moment the ring comes within 24 h (1.1 CR-N4: the weekday drops), the header changes (the ring / skipped ring passes), local noon (the Clock
 *   widget's AM/PM TextView, R2-S6) or local midnight ("Today"/"Tomorrow", today's highlighted weekday, the Clock
 *   widget's date TextView, and the end of the widgets' "switched off today" hold). Nothing placed / nothing on -> cancelled (midnight only
 *   if widgets are placed, for the date words).
 * Clock digits are TextClock (digits only, ticked by the host), never by this.
 */
internal object WidgetTick {
    private const val MIN = 60_000L

    fun nextAt(d: WidgetData): Long {
        val now = d.now
        val zone = ZoneId.systemDefault()
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        var t = midnight
        if (noon > now) t = noon // W2 / R2-S6: the Clock widget's AM/PM is a TextView in the app language
        val n = d.next?.next?.at
        if (n != null && n > now) {
            val delta = n - now
            val step = when { delta < 60 * MIN -> MIN; delta < 180 * MIN -> 5 * MIN; else -> 15 * MIN }
            t = minOf(t, (now / step + 1) * step)
            t = minOf(t, n)
            // 1.1 code review CR-N4: the pill / Next 1x1 name a ring more than 24 h away by its weekday; redraw when it
            // comes within 24 h, not up to one 15-minute step later
            val dayEdge = n - 24 * 60 * MIN
            if (dayEdge > now) t = minOf(t, dayEdge)
        }
        val h = d.head.at
        if (d.head.kind != WidgetData.HeadKind.NONE && h > now) t = minOf(t, h)
        return t + 500 // land just after the boundary so the minute text has rolled over
    }

    fun plan(ctx: Context, d: WidgetData, placed: Boolean) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val pi = WidgetIntents.tick(ctx)
            if (!placed) { am.cancel(pi); return }
            am.set(AlarmManager.RTC, nextAt(d), pi)
        } catch (t: Throwable) { }
    }
}
