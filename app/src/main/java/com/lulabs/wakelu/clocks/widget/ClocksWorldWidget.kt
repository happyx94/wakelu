package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.ui.Tabs
import com.lulabs.wakelu.clocks.world.WorldMath
import com.lulabs.wakelu.util.Fmt
import com.lulabs.wakelu.widget.Ink
import com.lulabs.wakelu.widget.WidgetFit
import java.time.Instant
import java.time.ZoneId

/*
 * Lane W: the World clock widget (2x1 ... 4x2): 1-4 cities (default = the first cities of the World clock list; or the
 * widget's own pick, ClocksWidgetConfigActivity). Each time is a TextClock in the city's zone (setString
 * "setTimeZone"; digits h:mm / HH:mm ticked by the launcher, never by us). The AM/PM mark (12-hour) and the day line
 * ("Tomorrow · +17 h" / 「明天 · 快 17 小時」, the World tab's offset words (fix1 R2-M5); E2 WorldMath.dayDelta can be
 * ±2) are app-language TextViews (base R2-S6 rule), refreshed at the next boundary by ClocksWidgetHost.planBoundary
 * (one inexact non-wakeup alarm). Two shown cities with the same name carry their country (fix1 R2-S10,
 * [ClocksWidgetHost.City.label]). Tap = the World clock tab.
 */
internal object ClocksWorldWidget {
    // 1.1 lane WC (WIDGET_DESIGN_1.1 §e.7): rows = city `title` 14 medium text over the day line `small` 12 text2, the
    // time `row_time` 24 regular tabular + marker `row_mark` 12; cells: 1x1 / 1-row = city 12 medium text2 over the time
    // 22, taller cells city 14 medium text (a lone tall cell's time up to 40). Drop order: the "+9 h" offset -> the
    // relative day -> the time shrinks to 18; only the city name may be cut. (The optional 12 dp day / night glyph is not
    // drawn in 1.1: lane WC's record.)
    private const val MARK = 12f / 24f   // AM/PM : digits (row_mark 12 : row_time 24; WidgetFit.markSp)
    private const val ROW_TIME_SP = 24f
    private const val CELL_TIME_ONE_ROW_SP = 22f
    private const val CELL_TIME_SP = 28f
    private const val CELL_TIME_LONE_SP = 40f
    private const val TIME_MIN_SP = 18f
    private const val CITY_SP = 14f
    private const val CITY_ONE_ROW_SP = 12f
    private const val DAY_SP = 12f
    /** A cell this short (or less) is the 1x1 / 1-row form. */
    private const val ONE_ROW_CELL_H = 48f

    fun build(ctx: Context, snap: ClocksWidgetHost.Snap, cities: List<ClocksWidgetHost.City>, ink: ClocksInk,
              w: Int, h: Int): RemoteViews {
        val open = ClocksWidgetIntents.openTab(ctx, Tabs.Tab.WORLD)
        if (cities.isEmpty()) {
            val rv = ClocksWidgetViews.root(ctx, ink, open, Gravity.CENTER, h, world = true, side = ClocksWidgetRules.worldPadH(w))
            // fix3 QA04b-4: a redraw is reapplied onto the old tree, so clear before adding (ClocksWidgetViews.root)
            rv.removeAllViews(R.id.clocks_wg_box)
            val e = ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_empty, R.layout.clocks_wg_empty_sh)
            e.setTextViewText(R.id.clocks_wg_empty_text, ctx.getString(R.string.clocks_wg_add_city))
            WidgetFit.size(ctx, e, R.id.clocks_wg_empty_text, ClocksWidgetViews.lineSp(ctx, CITY_SP, ClocksWidgetRules.worldInnerH(h).toFloat(), WidgetFit.MEDIUM))
            ink.text(e, R.id.clocks_wg_empty_text, Ink.Role.TEXT)
            ink.icon(e, R.id.clocks_wg_empty_icon, Ink.Role.ACCENT)
            e.setOnClickPendingIntent(R.id.clocks_wg_empty, open)
            e.setContentDescription(R.id.clocks_wg_empty, ctx.getString(R.string.clocks_wg_add_city_desc))
            rv.addView(R.id.clocks_wg_box, e)
            return rv
        }
        val plan = ClocksWidgetRules.worldPlan(w, h, cities.size)
        val shown = cities.take(plan.count)
        val home = ZoneId.systemDefault()
        val nowMs = snap.now.wallMs
        val iw = ClocksWidgetRules.worldInnerW(w)
        val ih = ClocksWidgetRules.worldInnerH(h)
        val rv = ClocksWidgetViews.root(ctx, ink, open, Gravity.CENTER_VERTICAL, h, world = true, side = ClocksWidgetRules.worldPadH(w))
        // fix3 QA04b-4: a redraw is reapplied onto the old tree, so clear before adding (ClocksWidgetViews.root)
        rv.removeAllViews(R.id.clocks_wg_box)
        if (plan.mode == ClocksWidgetRules.WorldMode.ROWS) {
            val rowH = (ih / Math.max(1, plan.rowsN)).toFloat()
            val rowW = iw.toFloat()
            for (c in shown) rv.addView(R.id.clocks_wg_box, city(ctx, ink, c, home, nowMs, false, plan.twoLine, rowW, rowH, open, false, false))
        } else {
            val gap = ClocksWidgetRules.CELL_GAP
            val cellW = ((iw - (plan.cols - 1) * gap) / Math.max(1, plan.cols)).toFloat()
            val cellH = (ih / Math.max(1, plan.rowsN)).toFloat()
            val lone = plan.count == 1
            // §e.7's 1x1 / 1-row form: a one-row widget (or a cell that short), city 12 medium text2 over the time 22
            val small = ClocksWidgetRules.oneRow(h) || cellH <= ONE_ROW_CELL_H
            for (r in 0 until plan.rowsN) {
                val strip = RemoteViews(ctx.packageName, R.layout.clocks_wg_hbox)
                strip.removeAllViews(R.id.clocks_wg_hbox)
                for (col in 0 until plan.cols) {
                    val i = r * plan.cols + col
                    val cellRv = if (i < shown.size) city(ctx, ink, shown[i], home, nowMs, true, plan.twoLine, cellW, cellH, open, lone, small)
                    else ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_city_cell, R.layout.clocks_wg_city_cell_sh).also {
                        it.setViewVisibility(R.id.clocks_wg_city, View.INVISIBLE)
                    }
                    // §e.7: side-by-side cells 16 dp apart (set on every build: the parts are fresh inflations)
                    ClocksWidgetViews.marginStart(cellRv, R.id.clocks_wg_city, if (col == 0) 0 else gap)
                    strip.addView(R.id.clocks_wg_hbox, cellRv)
                }
                rv.addView(R.id.clocks_wg_box, strip)
            }
        }
        return rv
    }

    private fun city(ctx: Context, ink: ClocksInk, c: ClocksWidgetHost.City, home: ZoneId, nowMs: Long, cell: Boolean,
                     twoLine: Boolean, wDp: Float, hDp: Float, open: android.app.PendingIntent, lone: Boolean,
                     small: Boolean): RemoteViews {
        val rv = if (cell) ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_city_cell, R.layout.clocks_wg_city_cell_sh)
        else ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_city_row, R.layout.clocks_wg_city_row_sh)
        val zdt = Instant.ofEpochMilli(nowMs).atZone(c.zone)
        val delta = try { WorldMath.dayDelta(c.zone, home, nowMs) } catch (t: Throwable) { 0 }
        val offMin = try { WorldMath.offsetVsHomeMin(c.zone, home, nowMs) } catch (t: Throwable) { 0 }
        val day = ClocksWidgetText.day(ctx, ClocksWidgetRules.dayWord(delta))
        val offLong = ClocksWidgetText.offset(ctx, offMin, short = false)
        val offShort = ClocksWidgetText.offset(ctx, offMin, short = true)
        val dayLines = listOfNotNull(offLong?.let { ClocksWidgetText.join(ctx, day, it) },
            offShort?.let { ClocksWidgetText.join(ctx, day, it) }, day)

        // the time: TextClock in the city's zone + the app-language AM/PM of the city's hour
        rv.setString(R.id.clocks_wg_city_time, "setTimeZone", c.zone.id)
        val marker = Fmt.amPm(ctx, zdt.hour)
        val pre = Fmt.amPmFirst(ctx)
        val markId = if (pre) R.id.clocks_wg_city_ampm_pre else R.id.clocks_wg_city_ampm
        if (marker != null) {
            rv.setViewVisibility(markId, View.VISIBLE)
            rv.setTextViewText(markId, marker)
            ink.text(rv, markId, Ink.Role.TEXT2)
        }
        ink.text(rv, R.id.clocks_wg_city_time, Ink.Role.TEXT)

        val nameSp: Float
        val daySp: Float
        val timeSp: Float
        // 1x1 / 1-row cells: the city in text2 over the time (§e.7); everything else: the city in text
        var cityRole = Ink.Role.TEXT
        if (cell) {
            // name / time / day line stacked, centred
            val lines = if (twoLine) 3 else 2
            nameSp = ClocksWidgetViews.lineSp(ctx, if (small) CITY_ONE_ROW_SP else CITY_SP, hDp / lines, WidgetFit.MEDIUM)
            daySp = ClocksWidgetViews.lineSp(ctx, DAY_SP, hDp / lines)
            if (small) cityRole = Ink.Role.TEXT2
            val maxSp = when { small -> CELL_TIME_ONE_ROW_SP; lone && twoLine -> CELL_TIME_LONE_SP; else -> CELL_TIME_SP }
            val timeH = hDp - WidgetFit.line(ctx, nameSp, WidgetFit.MEDIUM) - (if (twoLine) WidgetFit.line(ctx, daySp) else 0f)
            timeSp = WidgetFit.fitTime(ctx, "88:88", marker, maxSp, TIME_MIN_SP, MARK, 2f, wDp, Math.max(16f, timeH))
            if (twoLine) {
                rv.setTextViewText(R.id.clocks_wg_city_name, c.label)
                // fix1 R2-M5: the World tab's words first ("Today · +8 h" / 「今天 · 快 8 小時」), compact only when they
                // don't fit; 1.1 lane WC: whole or absent (never "Tomor…")
                val dayText = ClocksWidgetViews.whole(ctx, dayLines, daySp, WidgetFit.REGULAR, wDp)
                ClocksWidgetViews.show(rv, R.id.clocks_wg_city_day, dayText != null)
                if (dayText != null) rv.setTextViewText(R.id.clocks_wg_city_day, dayText)
            } else {
                rv.setViewVisibility(R.id.clocks_wg_city_day, View.GONE)
                rv.setTextViewText(R.id.clocks_wg_city_name, WidgetFit.pick(ctx, oneLine(ctx, c.label, day, delta, offShort), nameSp, WidgetFit.MEDIUM, wDp))
            }
        } else {
            // name (+ day line) left, the time right
            val timeH = hDp - 4f
            timeSp = WidgetFit.fitTime(ctx, "88:88", marker, ROW_TIME_SP, TIME_MIN_SP, MARK, 3f, wDp * 0.45f, Math.max(16f, timeH))
            val timeW = WidgetFit.width(ctx, "88:88", timeSp, WidgetFit.REGULAR_NUM) +
                (if (marker == null) 0f else 3f + WidgetFit.width(ctx, marker, WidgetFit.markSp(timeSp, MARK), WidgetFit.MEDIUM))
            val textW = wDp - timeW - 8f
            if (twoLine) {
                nameSp = ClocksWidgetViews.lineSp(ctx, CITY_SP, hDp * 0.5f, WidgetFit.MEDIUM)
                daySp = ClocksWidgetViews.lineSp(ctx, DAY_SP, hDp * 0.42f)
                rv.setTextViewText(R.id.clocks_wg_city_name, c.label)
                val dayText = ClocksWidgetViews.whole(ctx, dayLines, daySp, WidgetFit.REGULAR, textW)
                ClocksWidgetViews.show(rv, R.id.clocks_wg_city_day, dayText != null)
                if (dayText != null) rv.setTextViewText(R.id.clocks_wg_city_day, dayText)
            } else {
                nameSp = ClocksWidgetViews.lineSp(ctx, CITY_SP, hDp - 2f, WidgetFit.MEDIUM)
                daySp = DAY_SP
                rv.setViewVisibility(R.id.clocks_wg_city_day, View.GONE)
                rv.setTextViewText(R.id.clocks_wg_city_name, WidgetFit.pick(ctx, oneLine(ctx, c.label, day, delta, offShort), nameSp, WidgetFit.MEDIUM, textW))
            }
        }
        WidgetFit.size(ctx, rv, R.id.clocks_wg_city_name, nameSp)
        WidgetFit.size(ctx, rv, R.id.clocks_wg_city_day, daySp)
        WidgetFit.size(ctx, rv, R.id.clocks_wg_city_time, timeSp)
        if (marker != null) WidgetFit.size(ctx, rv, markId, WidgetFit.markSp(timeSp, MARK))
        ink.text(rv, R.id.clocks_wg_city_name, cityRole)
        // §e.7: the day line is text2 on every day (1.0 drew other days in the accent)
        ink.text(rv, R.id.clocks_wg_city_day, Ink.Role.TEXT2)

        // TalkBack: "Tokyo, Japan" · the TextClock reads its own live time · "Tomorrow, 17 hours ahead"
        // (clocks_wg_a_where keeps the pre-fix1 spoken form; clocks_wg_city_country is now the VISIBLE "Name (Country)")
        val where = if (c.country.isNotBlank() && c.country != c.name) ctx.getString(R.string.clocks_wg_a_where, c.name, c.country) else c.name
        rv.setContentDescription(R.id.clocks_wg_city_name, where)
        val diff = when {
            offMin > 0 -> ctx.getString(R.string.clocks_wg_a_ahead, ClocksWidgetText.spoken(ctx, offMin * 60_000L, roundUp = false))
            offMin < 0 -> ctx.getString(R.string.clocks_wg_a_behind, ClocksWidgetText.spoken(ctx, -offMin * 60_000L, roundUp = false))
            else -> ctx.getString(R.string.clocks_wg_a_same)
        }
        val said = ctx.getString(R.string.clocks_wg_a_city, day, diff)
        rv.setContentDescription(R.id.clocks_wg_city_day, said)
        if (!twoLine) rv.setContentDescription(R.id.clocks_wg_city_name, ctx.getString(R.string.clocks_wg_a_city, where, said))
        rv.setOnClickPendingIntent(R.id.clocks_wg_city, open)
        return rv
    }

    /** One line for name + day: "Tokyo · Tomorrow · +17h" ([name] = the city's visible label), shortened until it fits (the day word stays while it
     *  is not today: it is what a glance at a world clock is for). 1.0 P2-N11: "Today" is never on a one-line row
     *  (it used to show on the rows where it happened to fit and vanish on the others: 「聖保羅 · +5小時」 next to
     *  「東京 · 今天 · +17小時」); a day word on one line now always means another day. */
    private fun oneLine(ctx: Context, name: String, day: String, delta: Int, offShort: String?): List<CharSequence> {
        val one = ArrayList<CharSequence>()
        if (delta != 0) {
            if (offShort != null) one.add(ClocksWidgetText.join(ctx, name, ClocksWidgetText.join(ctx, day, offShort)))
            one.add(ClocksWidgetText.join(ctx, name, day))
        } else if (offShort != null) one.add(ClocksWidgetText.join(ctx, name, offShort))
        one.add(name)
        return one
    }
}
