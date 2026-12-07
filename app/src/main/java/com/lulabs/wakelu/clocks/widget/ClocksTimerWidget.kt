package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.clocks.ui.Tabs
import com.lulabs.wakelu.widget.Ink
import com.lulabs.wakelu.widget.WidgetFit

/*
 * Lane W: the Timer widget (2x2 ... 4x2). Up to 3 active timers (ClocksWidgetRules.timerRows: ringing first, then the
 * soonest to finish, then paused), each a RemoteViews Chronometer that counts by itself:
 *   running -> count-down, base = elapsedRealtime of the due moment + 999 ms (ceiling seconds), Pause + "+1 min";
 *   ringing -> "Time's up", count-up overtime "−00:12" in the accent colour, Stop + "+1 min";
 *   paused  -> static ceiling-second text, Resume + Reset.
 * No timer running -> the preset chips (start one in one tap) + "+" (opens Timer). Redrawn only on state changes.
 */
internal object ClocksTimerWidget {
    // 1.1 lane WC (WIDGET_DESIGN_1.1 §e.5): name `title` 14 medium, time `display_time` 28-40 regular tabular (a lone
    // tall row / tile 40, else 28; drop order secondary disc -> name -> the time shrinks to 22), chips `label` 13 medium
    // with 12 dp side padding in a 32 dp pill.
    private const val NAME_SP = 14f
    private const val TIME_MAX_SP = 40f
    private const val TIME_ROWS_SP = 28f
    private const val TIME_MIN_SP = 22f
    private const val CHIP_SP = 13f
    private const val CHIP_SUB_SP = 12f
    private const val CHIP_PAD = 24

    fun build(ctx: Context, snap: ClocksWidgetHost.Snap, ink: ClocksInk, w: Int, h: Int): RemoteViews {
        val open = ClocksWidgetIntents.openTab(ctx, Tabs.Tab.TIMER)
        val rows = ClocksWidgetRules.timerRows(snap.state.timers, snap.now)
        val total = rows.shown.size + rows.more
        val plan = ClocksWidgetRules.timerPlan(w, h, total)
        if (plan.mode == ClocksWidgetRules.TimerMode.PRESETS) return presets(ctx, snap, ink, w, h, open)
        val asRows = plan.mode == ClocksWidgetRules.TimerMode.ROWS
        val rv = ClocksWidgetViews.root(ctx, ink, open, if (asRows) Gravity.TOP else Gravity.CENTER_VERTICAL, h,
            side = if (asRows) ClocksWidgetRules.rowPad(w) else ClocksWidgetRules.PAD)
        // fix3 QA04b-4: a redraw is reapplied onto the old tree, so clear before adding (ClocksWidgetViews.root)
        rv.removeAllViews(R.id.clocks_wg_box)
        val shown = rows.shown.take(plan.count)
        val more = total - shown.size
        val iw = if (asRows) ClocksWidgetRules.rowInnerW(w) else ClocksWidgetRules.innerW(w)
        val ih = ClocksWidgetRules.innerH(h)
        if (asRows) {
            val rowH = ih / Math.max(1, shown.size)
            val gap = ClocksWidgetRules.rowGap(w)
            val textW = ClocksWidgetRules.rowTextW(iw, plan.buttons, gap).toFloat()
            // the name drops before the time shrinks below 22 sp (§e.5 drop order): a short 1-row cell keeps the time
            val nameSp = ClocksWidgetViews.lineSp(ctx, NAME_SP, rowH * 0.36f, WidgetFit.MEDIUM)
            val withName = rowH - WidgetFit.line(ctx, nameSp, WidgetFit.MEDIUM) - 2f >= WidgetFit.line(ctx, TIME_MIN_SP, WidgetFit.REGULAR_NUM, "88:88")
            val timeH = rowH - (if (withName) WidgetFit.line(ctx, nameSp, WidgetFit.MEDIUM) + 2f else 0f)
            val maxSp = if (shown.size == 1 && rowH >= 80) TIME_MAX_SP else TIME_ROWS_SP
            shown.forEachIndexed { i, t ->
                val row = item(ctx, snap, ink, t, false, plan.buttons, textW, if (withName) nameSp else 0f, timeH, maxSp,
                    if (i == 0) more else 0)
                // the buttons' gap after the text (8 dp; 4 on a narrow card), set on every build
                ClocksWidgetViews.marginStart(row, R.id.clocks_wg_t_btns, gap)
                rv.addView(R.id.clocks_wg_box, row)
            }
        } else {
            val strip = RemoteViews(ctx.packageName, R.layout.clocks_wg_hbox)
            strip.removeAllViews(R.id.clocks_wg_hbox)
            val n = Math.max(1, shown.size)
            val tileW = ((iw - (n - 1) * ClocksWidgetRules.GAP) / n).toFloat()
            val nameSp = ClocksWidgetViews.lineSp(ctx, NAME_SP, 22f, WidgetFit.MEDIUM)
            val timeH = ih - WidgetFit.line(ctx, nameSp, WidgetFit.MEDIUM) - ClocksWidgetRules.TEXT_GAP - ClocksWidgetRules.BTN - 2f
            val maxSp = if (shown.size == 1) TIME_MAX_SP else TIME_ROWS_SP
            shown.forEachIndexed { i, t ->
                val tile = item(ctx, snap, ink, t, true, plan.buttons, tileW - 2f * ClocksWidgetRules.TEXT_INSET, nameSp, timeH, maxSp,
                    if (i == 0) more else 0)
                ClocksWidgetViews.marginStart(tile, R.id.clocks_wg_t_item, if (i == 0) 0 else ClocksWidgetRules.GAP)
                strip.addView(R.id.clocks_wg_hbox, tile)
            }
            rv.addView(R.id.clocks_wg_box, strip)
        }
        return rv
    }

    /** 1.1 lane WC "whole or absent" (§e.0 / §e.5): the state words first and whole ("Paused · Tea" / 「已暫停 · 茶」),
     *  then the user's label, which alone may be cut; when even the state does not fit, the state alone. */
    private fun stateFirst(ctx: Context, state: String, label: String): List<CharSequence> =
        listOf(ClocksWidgetText.join(ctx, state, label), state)

    private fun item(ctx: Context, snap: ClocksWidgetHost.Snap, ink: ClocksInk, t0: TimerItem, tile: Boolean, buttons: Int,
                     textW: Float, nameSp: Float, timeH: Float, maxSp: Float, more: Int): RemoteViews {
        val now = snap.now
        val t = TimerEngine.current(t0, now)
        val rv = if (tile) ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_timer_tile, R.layout.clocks_wg_timer_tile_sh)
        else ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_timer_row, R.layout.clocks_wg_timer_row_sh)
        rv.removeAllViews(R.id.clocks_wg_t_btns)
        val label = ClocksWidgetText.timerLabel(ctx, t)
        val spoken = ClocksWidgetText.timerSpoken(ctx, t)
        val ringing = t.phase == TimerPhase.RINGING
        // name line (nameSp 0 = dropped, §e.5): the longest form that fits the column; state words first and whole
        val tags = when (t.phase) {
            TimerPhase.RINGING -> stateFirst(ctx, ctx.getString(R.string.clocks_wg_times_up), label)
            TimerPhase.PAUSED -> stateFirst(ctx, ctx.getString(R.string.clocks_wg_paused), label)
            else -> listOfNotNull(ClocksWidgetText.round(ctx, t)?.let { ClocksWidgetText.join(ctx, label, it) }, label)
        }
        val nameOn = nameSp > 0f
        val moreW = if (more > 0 && nameOn) WidgetFit.width(ctx, ctx.getString(R.string.clocks_wg_more, more), nameSp, WidgetFit.MEDIUM_NUM) + 6f else 0f
        // running: the last candidate is the user's label (it may be cut); paused / ringing: the state alone, whole or absent
        val name = if (!nameOn) null
        else if (t.phase == TimerPhase.PAUSED || t.phase == TimerPhase.RINGING) ClocksWidgetViews.whole(ctx, tags, nameSp, WidgetFit.MEDIUM, textW - moreW)
        else WidgetFit.pick(ctx, tags, nameSp, WidgetFit.MEDIUM, textW - moreW)
        ClocksWidgetViews.show(rv, R.id.clocks_wg_t_name, name != null)
        if (name != null) {
            rv.setTextViewText(R.id.clocks_wg_t_name, name)
            WidgetFit.size(ctx, rv, R.id.clocks_wg_t_name, nameSp)
        }
        ink.text(rv, R.id.clocks_wg_t_name, if (ringing) Ink.Role.ACCENT else Ink.Role.TEXT2)
        if (more > 0 && nameOn) {
            rv.setViewVisibility(R.id.clocks_wg_t_more, View.VISIBLE)
            rv.setTextViewText(R.id.clocks_wg_t_more, ctx.getString(R.string.clocks_wg_more, more))
            rv.setContentDescription(R.id.clocks_wg_t_more, ctx.getString(R.string.clocks_wg_more_desc, more))
            WidgetFit.size(ctx, rv, R.id.clocks_wg_t_more, nameSp)
            ink.text(rv, R.id.clocks_wg_t_more, Ink.Role.TEXT2)
        }
        // the time
        val chrono = R.id.clocks_wg_t_chrono
        val stat = R.id.clocks_wg_t_static
        val sample: String
        when (t.phase) {
            TimerPhase.RUNNING -> {
                val base = ClocksWidgetRules.countdownBase(t, now) ?: now.elapsedMs
                rv.setChronometer(chrono, base, null, true)
                rv.setChronometerCountDown(chrono, true)
                sample = if (TimerEngine.remaining(t, now) >= 3_600_000L) "8:88:88" else "88:88"
            }
            TimerPhase.RINGING -> {
                val base = ClocksWidgetRules.overtimeBase(t, now) ?: now.elapsedMs
                rv.setChronometer(chrono, base, "\u2212%s", true)
                rv.setChronometerCountDown(chrono, false)
                sample = if (TimerEngine.overtime(t, now) >= 3_000_000L) "\u22128:88:88" else "\u221288:88"
            }
            else -> {
                val text = ClocksWidgetRules.pausedTimerText(TimerEngine.remaining(t, now))
                rv.setViewVisibility(chrono, View.GONE)
                rv.setViewVisibility(stat, View.VISIBLE)
                rv.setTextViewText(stat, text)
                rv.setContentDescription(stat, ctx.getString(R.string.clocks_wg_a_left,
                    ClocksWidgetText.spoken(ctx, TimerEngine.remaining(t, now), roundUp = true)))
                sample = text.replace(Regex("[0-9]"), "8")
            }
        }
        val timeId = if (t.phase == TimerPhase.PAUSED || t.phase == TimerPhase.IDLE) stat else chrono
        val sp = WidgetFit.fitSp(ctx, sample, WidgetFit.REGULAR_NUM, maxSp, TIME_MIN_SP, textW, Math.max(16f, timeH))
        WidgetFit.size(ctx, rv, timeId, sp)
        // §e.5: a paused timer's time is text2 (it is not counting); ringing keeps the accent, running text
        val timeRole = when {
            ringing -> Ink.Role.ACCENT
            t.phase == TimerPhase.PAUSED -> Ink.Role.TEXT2
            else -> Ink.Role.TEXT
        }
        ink.text(rv, timeId, timeRole)
        // buttons: secondary first, the primary at the end (thumb side)
        val primary = when (t.phase) {
            TimerPhase.RUNNING -> Triple(R.drawable.ic_clocks_wg_pause, R.string.clocks_wg_a_pause, ClocksWidgetIntents.OP_PAUSE)
            TimerPhase.RINGING -> Triple(R.drawable.ic_clocks_wg_stop, R.string.clocks_wg_a_stop, ClocksWidgetIntents.OP_STOP)
            else -> Triple(R.drawable.ic_clocks_wg_play, R.string.clocks_wg_a_resume, ClocksWidgetIntents.OP_RESUME)
        }
        val secondary = when (t.phase) {
            TimerPhase.PAUSED, TimerPhase.IDLE -> Triple(R.drawable.ic_clocks_wg_reset, R.string.clocks_wg_a_reset, ClocksWidgetIntents.OP_RESET)
            else -> Triple(R.drawable.ic_clocks_wg_plus1, R.string.clocks_wg_a_add, ClocksWidgetIntents.OP_ADD)
        }
        if (buttons >= 2) rv.addView(R.id.clocks_wg_t_btns, ClocksWidgetViews.disc(ctx, ink, false, secondary.first,
            ctx.getString(secondary.second, spoken), ClocksWidgetIntents.action(ctx, secondary.third, t.id)))
        if (buttons >= 1) rv.addView(R.id.clocks_wg_t_btns, ClocksWidgetViews.disc(ctx, ink, true, primary.first,
            ctx.getString(primary.second, spoken), ClocksWidgetIntents.action(ctx, primary.third, t.id)))
        rv.setOnClickPendingIntent(R.id.clocks_wg_t_item, ClocksWidgetIntents.openTab(ctx, Tabs.Tab.TIMER))
        return rv
    }

    // ------------------------------------------------------------------------------------------ empty: preset chips

    private fun chipLabels(ctx: Context, p: Preset): List<String> {
        val name = p.name.trim()
        return if (name.isNotEmpty()) listOf(name) else listOf(ClocksWidgetText.length(ctx, p.lengthMs),
            ClocksWidgetText.length(ctx, p.lengthMs, compact = true))
    }

    private fun presets(ctx: Context, snap: ClocksWidgetHost.Snap, ink: ClocksInk, w: Int, h: Int,
                        open: android.app.PendingIntent): RemoteViews {
        val list = snap.state.presets.take(16)
        var minW = ClocksWidgetRules.BTN
        for (p in list) {
            val l = chipLabels(ctx, p)
            val need = if (p.name.isBlank()) WidgetFit.width(ctx, l.last(), CHIP_SP, WidgetFit.MEDIUM_NUM)
            else Math.min(WidgetFit.width(ctx, l[0], CHIP_SP, WidgetFit.MEDIUM), 64f)
            minW = Math.max(minW, Math.ceil(need.toDouble()).toInt() + CHIP_PAD)
        }
        val plan = ClocksWidgetRules.presetPlan(w, h, list.size, minW)
        val rv = ClocksWidgetViews.root(ctx, ink, open, if (plan.header) Gravity.TOP else Gravity.CENTER_VERTICAL, h)
        // fix3 QA04b-4: a redraw is reapplied onto the old tree, so clear before adding (ClocksWidgetViews.root)
        rv.removeAllViews(R.id.clocks_wg_box)
        if (plan.header) {
            val head = ClocksWidgetViews.part(ctx, ink, R.layout.clocks_wg_header, R.layout.clocks_wg_header_sh)
            head.setTextViewText(R.id.clocks_wg_head_title, ctx.getString(R.string.clocks_wg_timer_name))
            WidgetFit.size(ctx, head, R.id.clocks_wg_head_title, ClocksWidgetViews.lineSp(ctx, 14f, 40f, WidgetFit.MEDIUM))
            ink.text(head, R.id.clocks_wg_head_title, Ink.Role.TEXT)
            ink.icon(head, R.id.clocks_wg_head_icon, Ink.Role.TEXT2)
            // 1.1 lane WC: the "+" is a tonal disc like the timers' secondary buttons (tonal / on_tonal)
            ink.secondary(head, R.id.clocks_wg_head_plus_fill, R.id.clocks_wg_head_plus_icon)
            head.setOnClickPendingIntent(R.id.clocks_wg_head_plus, ClocksWidgetIntents.newTimer(ctx))
            head.setContentDescription(R.id.clocks_wg_head_plus, ctx.getString(R.string.clocks_wg_new_timer))
            rv.addView(R.id.clocks_wg_box, head)
        }
        val chipW = ClocksWidgetRules.chipW(w, plan.cols).toFloat()
        // 1.1 lane WC (§e.5): one label line in the 32 dp pill; a named chip adds its length line under the name only
        // when both lines fit 40 dp (13 sp medium + 12 sp = ~34 dp at font 1.0; not at 1.3+), and its pill grows to 44 dp
        val labelSp = ClocksWidgetViews.lineSp(ctx, CHIP_SP, ClocksWidgetRules.CHIP_FILL_H - 4f, WidgetFit.MEDIUM)
        val subSp = ClocksWidgetViews.lineSp(ctx, CHIP_SUB_SP, 16f)
        val twoLines = WidgetFit.line(ctx, labelSp, WidgetFit.MEDIUM) + WidgetFit.line(ctx, subSp) <= 40f
        val shown = ClocksWidgetRules.presetsShown(list, plan.chips)
        for (r in 0 until plan.rows) {
            val row = RemoteViews(ctx.packageName, R.layout.clocks_wg_chips_row)
            row.removeAllViews(R.id.clocks_wg_chips)
            for (c in 0 until plan.cols) {
                val i = r * plan.cols + c
                val chip = RemoteViews(ctx.packageName, R.layout.clocks_wg_chip)
                ink.chip(chip, R.id.clocks_wg_chip_fill, R.id.clocks_wg_chip_label, R.id.clocks_wg_chip_sub, R.id.clocks_wg_chip_icon)
                WidgetFit.size(ctx, chip, R.id.clocks_wg_chip_label, labelSp)
                when {
                    i < shown.size -> {
                        val p = shown[i]
                        chip.setTextViewText(R.id.clocks_wg_chip_label,
                            WidgetFit.pick(ctx, chipLabels(ctx, p), labelSp, WidgetFit.MEDIUM_NUM, chipW - CHIP_PAD))
                        val sub = if (p.name.isNotBlank() && twoLines) ClocksWidgetText.length(ctx, p.lengthMs, compact = true) else null
                        // fix1 R2-M4 re-check: the named chip's length line was never in minW, and zh 「1小時30分」 is one
                        // character longer than before: shown only when it fits whole (a cut 「1小時3…」 would misread)
                        if (sub != null && WidgetFit.width(ctx, sub, subSp) <= chipW - CHIP_PAD) {
                            chip.setViewVisibility(R.id.clocks_wg_chip_sub, View.VISIBLE)
                            chip.setTextViewText(R.id.clocks_wg_chip_sub, sub)
                            WidgetFit.size(ctx, chip, R.id.clocks_wg_chip_sub, subSp)
                            chip.setViewLayoutHeight(R.id.clocks_wg_chip_fill, ClocksWidgetRules.CHIP_FILL_TALL_H.toFloat(), android.util.TypedValue.COMPLEX_UNIT_DIP)
                        }
                        val said = p.name.trim().ifEmpty { ctx.getString(R.string.clocks_wg_timer_of, ClocksWidgetText.length(ctx, p.lengthMs)) }
                        chip.setContentDescription(R.id.clocks_wg_chip, ctx.getString(R.string.clocks_wg_a_start_preset, said))
                        chip.setOnClickPendingIntent(R.id.clocks_wg_chip, ClocksWidgetIntents.action(ctx, ClocksWidgetIntents.OP_PRESET, p.id))
                    }
                    i == shown.size && plan.plus -> {
                        if (shown.isEmpty()) chip.setTextViewText(R.id.clocks_wg_chip_label, ctx.getString(R.string.clocks_wg_new_timer))
                        else {
                            chip.setViewVisibility(R.id.clocks_wg_chip_label, View.GONE)
                            chip.setViewVisibility(R.id.clocks_wg_chip_icon, View.VISIBLE)
                        }
                        chip.setContentDescription(R.id.clocks_wg_chip, ctx.getString(R.string.clocks_wg_new_timer))
                        chip.setOnClickPendingIntent(R.id.clocks_wg_chip, ClocksWidgetIntents.newTimer(ctx))
                    }
                    else -> chip.setViewVisibility(R.id.clocks_wg_chip, View.INVISIBLE)   // keeps the grid's columns
                }
                row.addView(R.id.clocks_wg_chips, chip)
            }
            rv.addView(R.id.clocks_wg_box, row)
        }
        return rv
    }
}
