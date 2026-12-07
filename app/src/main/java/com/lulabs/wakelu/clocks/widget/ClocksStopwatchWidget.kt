package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.ui.Tabs
import com.lulabs.wakelu.widget.Ink
import com.lulabs.wakelu.widget.WidgetFit

/*
 * Lane W: the Stopwatch widget (2x1 ... 4x2). Running: a count-up Chronometer (base = elapsedRealtime - elapsed,
 * ClocksWidgetRules.stopwatchBase) and, once a lap exists, a second Chronometer for the lap in progress ("Lap 4 · 00:12");
 * buttons Lap + Pause. Paused: static "05:12" + ".34", "Paused · 3 laps", Reset + Resume. Idle: "00:00.00" + Start.
 * Completed laps listed under it when there is room (newest first, the fastest of 3+ one step up in text).
 * Hundredths are shown only while stopped: a running widget never redraws per second.
 * 1.1 lane WC (WIDGET_DESIGN_1.1 §e.6): lap line `body` 13 tabular text2 on top, measured WHOLE and dropped whole
 * (never "Lap 4 · 2:3…"); hero `display_time` 40 (28 at 2x2, 24 at 1-row) regular tabular text, floor 22; laps
 * `small` 12 text2 (no accent: it competed with the hero); discs lap = tonal, pause / play = primary. Drop order:
 * previous-lap rows -> lap line -> lap disc -> the hero shrinks to 22.
 */
internal object ClocksStopwatchWidget {
    private const val LINE_SP = 13f
    private const val LAP_SP = 12f
    private const val HERO_SP = 40f
    private const val HERO_COLUMN_SP = 28f
    private const val HERO_ONE_ROW_SP = 24f
    private const val HERO_MIN_SP = 22f

    fun build(ctx: Context, snap: ClocksWidgetHost.Snap, ink: ClocksInk, w: Int, h: Int): RemoteViews {
        val now = snap.now
        val sw = snap.state.stopwatch
        val laps = StopwatchEngine.laps(sw)
        val plan = ClocksWidgetRules.stopwatchPlan(w, h, laps.size)
        val open = ClocksWidgetIntents.openTab(ctx, Tabs.Tab.STOPWATCH)
        val column = plan.mode == ClocksWidgetRules.SwMode.COLUMN
        val rv = ClocksWidgetViews.root(ctx, ink, open, if (plan.lapRows == 0) Gravity.CENTER_VERTICAL else Gravity.TOP, h,
            side = if (column) ClocksWidgetRules.PAD else ClocksWidgetRules.rowPad(w))
        // fix3 QA04b-4: a redraw is reapplied onto the old tree, so clear before adding (ClocksWidgetViews.root)
        rv.removeAllViews(R.id.clocks_wg_box)
        val main = if (column) ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_sw_col, R.layout.clocks_wg_sw_col_sh)
        else ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_sw_row, R.layout.clocks_wg_sw_row_sh)
        main.removeAllViews(R.id.clocks_wg_sw_btns)
        val iw = if (column) ClocksWidgetRules.innerW(w) else ClocksWidgetRules.rowInnerW(w)
        val nb = if (plan.secondary) 2 else 1
        val textW = (if (column) iw - 2 * ClocksWidgetRules.TEXT_INSET else ClocksWidgetRules.rowTextW(iw, nb, ClocksWidgetRules.rowGap(w))).toFloat()
        // the buttons' gap after the text (8 dp; 4 on a narrow card), set on every build
        if (!column) ClocksWidgetViews.marginStart(main, R.id.clocks_wg_sw_btns, ClocksWidgetRules.rowGap(w))
        val lineSp = ClocksWidgetViews.lineSp(ctx, LINE_SP, if (column) 18f else Math.max(14f, plan.mainH * 0.34f))
        val elapsed = StopwatchEngine.elapsed(sw, now)
        val hours = elapsed >= 3_000_000L   // H:MM:SS from 50 min: a running Chronometer passes 1 h without a redraw

        // the small line: "Stopwatch" / live "Lap 4 · 00:12" / "Paused · 3 laps", whole or dropped (§e.6)
        val name = ctx.getString(R.string.clocks_wg_sw_name)
        val lapBase = ClocksWidgetRules.lapBase(sw, now)
        val lapLive = sw.phase == StopwatchPhase.RUNNING && laps.isNotEmpty() && lapBase != null
        // the live lap line grows by itself (no redraw): measured at its widest form, "Lap 12 · 8:88:88" from 50 min
        val lapSample = ctx.getString(R.string.clocks_wg_lap_fmt, laps.size + 1, if (hours) "8:88:88" else "88:88")
        val lapFits = WidgetFit.width(ctx, lapSample, lineSp, WidgetFit.REGULAR_NUM) <= textW
        val lineText: CharSequence? = if (lapLive) null else ClocksWidgetViews.whole(ctx, when {
            sw.phase == StopwatchPhase.PAUSED && laps.isNotEmpty() -> listOf(ClocksWidgetText.join(ctx,
                ctx.getString(R.string.clocks_wg_paused), ctx.resources.getQuantityString(R.plurals.clocks_wg_laps, laps.size, laps.size)),
                ctx.getString(R.string.clocks_wg_paused))
            sw.phase == StopwatchPhase.PAUSED -> listOf(ctx.getString(R.string.clocks_wg_paused))
            else -> listOf(name)
        }, lineSp, WidgetFit.REGULAR_NUM, textW)
        val lineFits = if (lapLive) lapFits else lineText != null
        val lineOn = plan.smallLine && lineFits
        ClocksWidgetViews.show(main, R.id.clocks_wg_sw_linebox, lineOn)
        if (lapLive && lineOn && lapBase != null) {
            main.setViewVisibility(R.id.clocks_wg_sw_line, View.GONE)
            main.setViewVisibility(R.id.clocks_wg_sw_lapchrono, View.VISIBLE)
            main.setChronometer(R.id.clocks_wg_sw_lapchrono, lapBase, ctx.getString(R.string.clocks_wg_lap_fmt, laps.size + 1, "%s"), true)
            WidgetFit.size(ctx, main, R.id.clocks_wg_sw_lapchrono, lineSp)
            ink.text(main, R.id.clocks_wg_sw_lapchrono, Ink.Role.TEXT2)
        } else if (lineOn && lineText != null) {
            main.setTextViewText(R.id.clocks_wg_sw_line, lineText)
            WidgetFit.size(ctx, main, R.id.clocks_wg_sw_line, lineSp)
            ink.text(main, R.id.clocks_wg_sw_line, Ink.Role.TEXT2)
        }
        val lineH = if (lineOn) WidgetFit.line(ctx, lineSp) else 0f
        val timeH = if (column) ClocksWidgetRules.SW_COLUMN_TIME_H.toFloat() else plan.mainH - lineH - 2f
        val maxSp = when {
            column -> HERO_COLUMN_SP
            plan.mainH >= 72 -> HERO_SP
            plan.mainH >= 56 -> HERO_COLUMN_SP
            else -> HERO_ONE_ROW_SP
        }

        // the time
        val base = ClocksWidgetRules.stopwatchBase(sw, now)
        val sample: String
        if (sw.phase == StopwatchPhase.RUNNING && base != null) {
            main.setChronometer(R.id.clocks_wg_sw_chrono, base, null, true)
            sample = if (hours) "8:88:88" else "88:88"
            val sp = WidgetFit.fitSp(ctx, sample, WidgetFit.REGULAR_NUM, maxSp, HERO_MIN_SP, textW, Math.max(16f, timeH))
            WidgetFit.size(ctx, main, R.id.clocks_wg_sw_chrono, sp)
            ink.text(main, R.id.clocks_wg_sw_chrono, Ink.Role.TEXT)
        } else {
            val (mmss, cs) = ClocksWidgetRules.pausedStopwatchText(elapsed)
            main.setViewVisibility(R.id.clocks_wg_sw_chrono, View.GONE)
            main.setViewVisibility(R.id.clocks_wg_sw_static, View.VISIBLE)
            main.setViewVisibility(R.id.clocks_wg_sw_cs, View.VISIBLE)
            main.setTextViewText(R.id.clocks_wg_sw_static, mmss)
            main.setTextViewText(R.id.clocks_wg_sw_cs, cs)
            // the static time reads as one duration (the hundredths view is hidden from TalkBack in the layout)
            main.setContentDescription(R.id.clocks_wg_sw_static, ClocksWidgetText.spoken(ctx, elapsed, roundUp = false))
            val fitText = mmss.replace(Regex("[0-9]"), "8") + ".8"
            val sp = WidgetFit.fitSp(ctx, fitText, WidgetFit.REGULAR_NUM, maxSp, HERO_MIN_SP, textW, Math.max(16f, timeH))
            WidgetFit.size(ctx, main, R.id.clocks_wg_sw_static, sp)
            WidgetFit.size(ctx, main, R.id.clocks_wg_sw_cs, Math.max(10f, sp * 0.62f))
            // a paused / reset stopwatch is not counting: its time in text2, like a paused timer (§e.5)
            ink.text(main, R.id.clocks_wg_sw_static, if (sw.phase == StopwatchPhase.PAUSED) Ink.Role.TEXT2 else Ink.Role.TEXT)
            ink.text(main, R.id.clocks_wg_sw_cs, Ink.Role.TEXT2)
        }
        main.setOnClickPendingIntent(R.id.clocks_wg_sw_text, open)

        // buttons: secondary (Lap / Reset) first, the primary at the end
        when (sw.phase) {
            StopwatchPhase.RUNNING -> {
                if (plan.secondary) main.addView(R.id.clocks_wg_sw_btns, ClocksWidgetViews.disc(ctx, ink, false, R.drawable.ic_clocks_wg_lap,
                    ctx.getString(R.string.clocks_wg_a_sw_lap), ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_SW_LAP)))
                main.addView(R.id.clocks_wg_sw_btns, ClocksWidgetViews.disc(ctx, ink, true, R.drawable.ic_clocks_wg_pause,
                    ctx.getString(R.string.clocks_wg_a_sw_pause), ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_SW_PAUSE)))
            }
            StopwatchPhase.PAUSED -> {
                if (plan.secondary) main.addView(R.id.clocks_wg_sw_btns, ClocksWidgetViews.disc(ctx, ink, false, R.drawable.ic_clocks_wg_reset,
                    ctx.getString(R.string.clocks_wg_a_sw_reset), ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_SW_RESET)))
                main.addView(R.id.clocks_wg_sw_btns, ClocksWidgetViews.disc(ctx, ink, true, R.drawable.ic_clocks_wg_play,
                    ctx.getString(R.string.clocks_wg_a_sw_resume), ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_SW_RESUME)))
            }
            else -> main.addView(R.id.clocks_wg_sw_btns, ClocksWidgetViews.disc(ctx, ink, true, R.drawable.ic_clocks_wg_play,
                ctx.getString(R.string.clocks_wg_a_sw_start), ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_SW_START)))
        }
        rv.addView(R.id.clocks_wg_box, main)

        // completed laps, newest first
        if (plan.lapRows > 0) {
            val sp = ClocksWidgetViews.lineSp(ctx, LAP_SP, ClocksWidgetRules.LAP_ROW_H - 2f)
            val marks = laps.size >= 3
            for (lap in laps.asReversed().take(plan.lapRows)) {
                val row = ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_lap_row, R.layout.clocks_wg_lap_row_sh)
                val best = marks && lap.isBest
                row.setTextViewText(R.id.clocks_wg_lap_name, ctx.getString(R.string.clocks_wg_lap_n, lap.index))
                row.setTextViewText(R.id.clocks_wg_lap_time, DurationFormat.stopwatch(lap.lapMs))
                WidgetFit.size(ctx, row, R.id.clocks_wg_lap_name, sp)
                WidgetFit.size(ctx, row, R.id.clocks_wg_lap_time, sp)
                // §e.6: laps are text2 (accent competed with the hero); the fastest is one step up, in text
                ink.text(row, R.id.clocks_wg_lap_name, if (best) Ink.Role.TEXT else Ink.Role.TEXT2)
                ink.text(row, R.id.clocks_wg_lap_time, if (best) Ink.Role.TEXT else Ink.Role.TEXT2)
                val said = ClocksWidgetText.spoken(ctx, lap.lapMs, roundUp = false)
                row.setContentDescription(R.id.clocks_wg_lap, ctx.getString(
                    if (best) R.string.clocks_wg_a_lap_best else R.string.clocks_wg_a_lap_row, lap.index, said))
                rv.addView(R.id.clocks_wg_box, row)
            }
        }
        return rv
    }
}
