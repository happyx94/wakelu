package com.lulabs.wakelu.clocks.rt

import android.content.Context
import android.text.Layout
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/*
 * Wakelu 1.0 lane FXA (P2-S5 = QB-EMU SHOULD-2): the timer ring screen's +1 min / Restart / Stop, laid out by
 * RingButtonPlan from labels measured with each button's own Paint (Layout.getDesiredWidth = the width TextView itself
 * uses for a one-line label) against the width this row really gets in onMeasure. So rotation, split screen, display
 * size and the system font are all handled (TimerRingActivity keeps itself across those config changes, so a choice
 * made once in onCreate could go stale).
 * No baseline alignment: the 0.4 LinearLayout row aligned baselines, which pushed a 2-line pill down and the card clipped
 * it flat. Here every button in a row gets that row's tallest height, top-aligned, rows stacked with [gap] between.
 * Child order = the one-row order (+1 min, Restart, Stop); TalkBack orders children by their place on screen, so in
 * STOP_ABOVE / COLUMN it reads Stop first (primary first, as FX4 UX-S2 wanted).
 */
internal class RingButtonRow(
    ctx: Context, minute: TextView, restart: TextView, stop: TextView, private val gap: Int,
) : ViewGroup(ctx) {
    private val buttons = arrayOf(minute, restart, stop)
    private var cells: List<RingButtonPlan.Cell> = RingButtonPlan.cells(RingButtonPlan.Mode.ONE_ROW, 0, gap)
    private var rowTops = IntArray(1)

    /** The layout chosen by the last measure pass. */
    var mode = RingButtonPlan.Mode.ONE_ROW
        private set

    init { for (b in buttons) addView(b) }

    /** One-line width of the label with the button's real paint (typeface, bold, size after the font-scale curve). */
    private fun labelPx(v: TextView): Float =
        try { Layout.getDesiredWidth(v.text ?: "", v.paint) } catch (e: Exception) { Float.MAX_VALUE }

    override fun shouldDelayChildPressedState(): Boolean = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.widthPixels
                else MeasureSpec.getSize(widthMeasureSpec)
        var pad = 0
        for (b in buttons) pad = maxOf(pad, b.compoundPaddingLeft + b.compoundPaddingRight)
        mode = RingButtonPlan.decide(w, gap, pad, labelPx(buttons[0]), labelPx(buttons[1]), labelPx(buttons[2]))
        cells = RingButtonPlan.cells(mode, w, gap)
        val n = RingButtonPlan.rows(mode)
        val heights = IntArray(n)
        val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in buttons.indices) {
            val c = cells[i]
            buttons[i].measure(MeasureSpec.makeMeasureSpec(c.width, MeasureSpec.EXACTLY), any)
            heights[c.row] = maxOf(heights[c.row], buttons[i].measuredHeight)
        }
        // equal heights within a row: no pill taller, lower or shorter than its neighbour
        for (i in buttons.indices) {
            val c = cells[i]
            if (buttons[i].measuredHeight != heights[c.row]) buttons[i].measure(
                MeasureSpec.makeMeasureSpec(c.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(heights[c.row], MeasureSpec.EXACTLY))
        }
        val tops = IntArray(n)
        var y = 0
        for (r in 0 until n) { tops[r] = y; y += heights[r]; if (r < n - 1) y += gap }
        rowTops = tops
        // the whole height, never clipped (the ring list scrolls when it doesn't fit: UNSPECIFIED there, so resolveSize
        // = y); 1.0 FXR (CODE N9): under an AT_MOST / EXACTLY parent it reports what the parent allows, per the contract
        setMeasuredDimension(w, resolveSize(y, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        for (i in buttons.indices) {
            val c = cells.getOrNull(i) ?: continue
            val v = buttons[i]
            val x = if (rtl) w - c.x - v.measuredWidth else c.x
            val y = rowTops.getOrElse(c.row) { 0 }
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }
}
