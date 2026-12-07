package com.lulabs.wakelu.widget

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Lane D / W2 (R2-M4, R2-S6, QA B11). Clock + alarms widget (4x2): TextClock digits (h:mm / HH:mm; the host ticks
 * them), AM/PM and the date as TextViews in the app language (refreshed at noon / midnight by WidgetTick), the "!"
 * badge beside the clock (replaces the chip row; the date is always kept, B3), then the next 1-3 alarms as mini rows.
 * Budget (dp, from the reported size, measured with WidgetFit): 9 top + clock line + date line + n x mini + 2 bottom.
 * The alarm lines take priority over clock size down to MIN_CLOCK_SP; when not even one fits, the date line says
 * "⏰ 6:45 AM" after the date instead. Pixel 4x2 (260x135): 9 + 59 (50sp) + 17 + 2 x 24 + 2 = 135.
 * 1.1 lane WA (WIDGET_DESIGN_1.1 e.4): the clock 56 regular (40-64), AM/PM 16/56 of it in a 500 face, the date 14 sp
 * medium text2; the lines in an inner tonal panel (inset 8, padding 10 / 8: PANEL_V = 8 + 8 + 8 dp under it when
 * shown), all on_tonal, row 1 dotted. Budget: 10 top + clock + date + (n > 0: n x mini + PANEL_V, else 2 bottom); the
 * lines still win over clock size down to MIN_CLOCK_SP (1.0's order). One UI 4x2 (~352 x 206): 3 lines, clock ~60 sp;
 * Pixel 4x2 (built 136): 1 line at font 1.0 with the 24 dp panel (1.0: 2), so CR-S1 (1.1 code review) gives short cells
 * a tight panel (12 dp: 4 bottom inset, 4 / 4 padding) when that buys a line back: Pixel 4x2 = 2 lines again.
 * CR-S1b (QE11-R, RC3 on the emulator's Launcher3 4x2, drawn 260x137: 1 line with 2 alarms): when the tight panel alone
 * can't, the clock's floor drops to MIN_CLOCK_TIGHT_SP (32) for that line (WidgetRules.clockPanelPlan2).
 */
internal object WidgetClock {
    private const val PAD_TOP = 10        // 1.1 WA: was 9
    private const val PAD_BOTTOM = 2
    private const val PAD_H = 20          // 16 start + 4 end (w_c_head)
    private const val MAX_CLOCK_SP = 64f
    private const val MIN_CLOCK_SP = 40f
    /** W3: AM/PM : digits (1.1 WA, e.4: 16 sp at the 56 sp display clock; 1.0: 15 at 48). */
    private const val MARK_CLOCK = 16f / 56f
    /** 1.1 WA (e.4): the date line, title 14 sp medium. */
    private const val DATE_SP = 14f
    /** 1.1 WA (e.4): the panel's 8 dp inset from the card's sides and bottom and its 10 / 8 dp padding. */
    private const val PANEL_INSET = 8
    private const val PANEL_PAD_H = 10
    private const val PANEL_PAD_V = 8
    private const val PANEL_V = PANEL_INSET + 2 * PANEL_PAD_V
    /** 1.1 code review CR-S1: on a short cell (Pixel 4x2, 136 dp built: room 107) the 24 dp panel cost one of 1.0's two
     *  lines. Where the full panel would show fewer lines than min(2, alarms) and a tighter one shows more, the panel
     *  keeps its 8 dp side insets and 10 dp side padding but takes 4 dp bottom inset + 4 / 4 dp padding (12 dp). */
    private const val PANEL_INSET_TIGHT = 4
    private const val PANEL_PAD_V_TIGHT = 4
    private const val PANEL_V_TIGHT = PANEL_INSET_TIGHT + 2 * PANEL_PAD_V_TIGHT
    /** 1.1 CR-S1b (emulator QA QE11-R, Launcher3 4x2 drawn 260x137: still 1 line on the tight panel): the clock's floor
     *  when the tight panel alone can't give min(2, alarms) lines back (WidgetRules.clockPanelPlan2). */
    private const val MIN_CLOCK_TIGHT_SP = 32f

    private const val MAX_ROWS = 3
    private const val BADGE = 48

    fun build(ctx: Context, d: WidgetData, ink: Ink, w: Int, h: Int): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_clock, R.layout.widget_clock_sh))
        ink.background(rv)
        val now = java.time.Instant.ofEpochMilli(d.now).atZone(ZoneId.systemDefault())
        val marker = Fmt.amPm(ctx, now.hour)
        val pre = Fmt.amPmFirst(ctx)
        val markId = if (pre) R.id.w_c_ampm_pre else R.id.w_c_ampm
        rv.setViewVisibility(R.id.w_c_ampm_pre, View.GONE)
        rv.setViewVisibility(R.id.w_c_ampm, View.GONE)
        if (marker != null) {
            rv.setViewVisibility(markId, View.VISIBLE)
            rv.setTextViewText(markId, marker)
            ink.text(rv, markId, Ink.Role.TEXT2)
        }
        ink.text(rv, R.id.w_c_time)
        ink.text(rv, R.id.w_c_date, Ink.Role.TEXT2)
        ink.backgroundTint(rv, R.id.w_c_panel, Ink.Role.TONAL)   // 1.1 WA: opaque tonal (spec c.4), on_tonal lines
        val open = WidgetIntents.openApp(ctx)
        rv.setOnClickPendingIntent(R.id.w_c_timebox, open)
        rv.setOnClickPendingIntent(R.id.w_c_date, open)
        rv.setContentDescription(R.id.w_c_timebox, WidgetText.openApp(ctx))   // R2-M5: "Open Wakelu"
        WidgetRows.badge(ctx, ink, rv, d.attention)

        // budget
        val dateH = Math.ceil(WidgetFit.line(ctx, DATE_SP, WidgetFit.MEDIUM, "Ag上") + 1.0).toInt()
        val miniH = Math.max(24, Math.ceil(Math.max(WidgetFit.line(ctx, 15f, WidgetFit.MEDIUM_NUM),
            WidgetFit.line(ctx, 13f, WidgetFit.REGULAR, "Ag上")) + 5.0).toInt())
        val minClock = Math.ceil(WidgetFit.line(ctx, MIN_CLOCK_SP, WidgetFit.REGULAR_NUM).toDouble()).toInt()
        val minClockTight = Math.ceil(WidgetFit.line(ctx, MIN_CLOCK_TIGHT_SP, WidgetFit.REGULAR_NUM).toDouble()).toInt()
        val list = d.ordered(d.active.filter { it.next != null })   // W3: the one ring order (engine/ListOrder.flat)
        val room = h - PAD_TOP - dateH
        val (n, tight, clockFloor) = WidgetRules.clockPanelPlan2(room, minClock, minClockTight, miniH, list.size, MAX_ROWS,
            PANEL_V, PANEL_V_TIGHT)
        val panelV = if (tight) PANEL_V_TIGHT else PANEL_V
        val clockH = Math.max(clockFloor, room - (if (n > 0) panelV + n * miniH else PAD_BOTTOM))
        // CR-S1: set both ways (the host reapplies onto the views it shows, 1.0 FXW OBS-2)
        val dens = ctx.resources.displayMetrics.density
        val padH = Math.round(PANEL_PAD_H * dens)
        val padV = Math.round((if (tight) PANEL_PAD_V_TIGHT else PANEL_PAD_V) * dens)
        rv.setViewPadding(R.id.w_c_panel, padH, padV, padH, padV)
        rv.setViewLayoutMargin(R.id.w_c_panel, RemoteViews.MARGIN_BOTTOM,
            (if (tight) PANEL_INSET_TIGHT else PANEL_INSET).toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        // W3 (QA N24): AM/PM scales with the digits (MARK_CLOCK x the clock size, >= 10sp), the rule every widget time
        // uses (WidgetFit.fitTime / markSp), so a clock shrunk to fit at 1.3x font doesn't keep an outsized "AM"
        val clockW = w - PAD_H - (if (d.attention) BADGE else 0) - 4f
        val sp = WidgetRows.fitTimeMed(ctx, "00:00", marker, MAX_CLOCK_SP, 24f, MARK_CLOCK, 5f, clockW, clockH.toFloat())
        // F17: DIP, the measured sizes (WidgetFit.size): a late font-scale change can't redraw them bigger, cut
        WidgetFit.size(ctx, rv, R.id.w_c_time, sp)
        if (marker != null) WidgetFit.size(ctx, rv, markId, WidgetFit.markSp(sp, MARK_CLOCK))
        rv.setViewLayoutHeight(R.id.w_c_top, clockH.toFloat(), TypedValue.COMPLEX_UNIT_DIP)

        // date (app language, not the launcher's; R2-S6) + the next alarm when no alarm line fits
        val date = try {
            DateTimeFormatter.ofPattern(ctx.getString(R.string.w_date_fmt), Fmt.locale(ctx)).format(LocalDate.now())
        } catch (t: Throwable) { Fmt.dateLabel(ctx, LocalDate.now()) }
        val first = list.firstOrNull()
        val dateText: CharSequence = if (n == 0 && first != null) {
            // 0.2.0 F5 (emulator QA E6): the time that will ring (a snooze time, an Every-N-hours feed), as the lines
            val withNext = WidgetText.join(ctx, date, ctx.getString(R.string.w_clock_next,
                WidgetText.timeFull(ctx, WidgetText.shown(first, labelled = false))))
            WidgetFit.pick(ctx, listOf(withNext, date), DATE_SP, WidgetFit.MEDIUM, (w - PAD_H - 12).toFloat())
        } else date
        rv.setTextViewText(R.id.w_c_date, dateText)
        WidgetFit.size(ctx, rv, R.id.w_c_date, DATE_SP)   // F17: the 14 sp dateH / pick measured

        rv.removeAllViews(R.id.w_rows)
        rv.setViewVisibility(R.id.w_rows, if (n == 0) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.w_c_panel, if (n == 0) View.GONE else View.VISIBLE)   // the panel follows its lines
        // F13: each line's room = the panel's inner width (1.1 WA: card - 2 x 8 inset - 2 x 10 padding; WidgetRows.mini
        // then keeps its 12 dp dot slot)
        val rowW = (w - 2 * PANEL_INSET - 2 * PANEL_PAD_H).toFloat()
        list.take(n).forEachIndexed { i, v -> rv.addView(R.id.w_rows, WidgetRows.mini(ctx, ink, d, v, miniH, null, rowW, first = i == 0)) }
        return rv
    }
}
