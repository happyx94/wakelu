package com.lulabs.wakelu.clocks.rt

/*
 * Wakelu 1.0 lane FXA (P2-S5 = QB-EMU SHOULD-2): how the timer ring screen lays out its three buttons, decided by
 * MEASURING each label against the width its button would get, not by font scale (0.4 stacked only at fontScale >= 1.3,
 * so zh 「重新開始」 broke as 「重新開／始」 at font 1.0 on a 360 dp screen and the baseline-aligned row clipped the pill).
 * Pure (no android.*): TimerRingActivity's RingButtonRow passes real pixel widths measured with each button's own Paint
 * (system typeface, bold, the text size after the font-scale curve), so any system font (Roboto, SamsungOne, MiSans),
 * display size and window width is handled; the JVM test feeds it the dp math for 360 / 384 / 393 dp x font 1.0-2.0.
 *   ONE_ROW     [+1 min][Restart][ Stop ]    weights 1 / 1 / 1.2 with a gap between (the 0.4 look)
 *   STOP_ABOVE  [         Stop          ]    then [+1 min][Restart] in equal halves (primary first, as FX4 UX-S2)
 *   COLUMN      Stop / +1 min / Restart, each the full width (only when half the row can't hold a label)
 * A label fits when its whole one-line width (ceil) + SLACK_PX <= the button's text room (button width - its padding),
 * so a label never breaks mid-word, and "+1 min" never breaks at its space either.
 */
object RingButtonPlan {
    enum class Mode { ONE_ROW, STOP_ABOVE, COLUMN }

    const val W_MINUTE = 1f
    const val W_RESTART = 1f
    const val W_STOP = 1.2f
    /** Rounding margin between the measured float width and the integer room TextView lays the line into. */
    const val SLACK_PX = 2

    /** One button's place: [row] (0 = top), x from the start edge, width (px). */
    data class Cell(val row: Int, val x: Int, val width: Int)

    /** Cells for +1 min, Restart, Stop (in that order) for [mode] in a row [rowPx] wide with [gapPx] gaps. */
    fun cells(mode: Mode, rowPx: Int, gapPx: Int): List<Cell> {
        val w = maxOf(0, rowPx)
        val g = maxOf(0, gapPx)
        return when (mode) {
            Mode.ONE_ROW -> {
                val a = maxOf(0, w - 2 * g)
                val total = W_MINUTE + W_RESTART + W_STOP
                val m = (a * W_MINUTE / total).toInt()
                val r = (a * W_RESTART / total).toInt()
                val s = a - m - r
                listOf(Cell(0, 0, m), Cell(0, m + g, r), Cell(0, m + g + r + g, s))
            }
            Mode.STOP_ABOVE -> {
                val a = maxOf(0, w - g)
                val m = a / 2
                listOf(Cell(1, 0, m), Cell(1, m + g, a - m), Cell(0, 0, w))
            }
            Mode.COLUMN -> listOf(Cell(1, 0, w), Cell(2, 0, w), Cell(0, 0, w))
        }
    }

    fun rows(mode: Mode): Int = when (mode) { Mode.ONE_ROW -> 1; Mode.STOP_ABOVE -> 2; Mode.COLUMN -> 3 }

    /** The whole label on one line inside a button [buttonPx] wide with [padPx] of horizontal padding. */
    fun fits(labelPx: Float, buttonPx: Int, padPx: Int): Boolean =
        !labelPx.isNaN() && Math.ceil(labelPx.toDouble()).toLong() + SLACK_PX <= (buttonPx - padPx).toLong()

    /** Every label fits its cell in [mode]. Labels in the order +1 min, Restart, Stop. */
    fun allFit(mode: Mode, rowPx: Int, gapPx: Int, padPx: Int, labels: FloatArray): Boolean {
        val c = cells(mode, rowPx, gapPx)
        for (i in 0 until 3) if (!fits(labels[i], c[i].width, padPx)) return false
        return true
    }

    /** The first of ONE_ROW, STOP_ABOVE in which every label fits on one line; else COLUMN. */
    fun decide(rowPx: Int, gapPx: Int, padPx: Int, minutePx: Float, restartPx: Float, stopPx: Float): Mode {
        val labels = floatArrayOf(minutePx, restartPx, stopPx)
        if (allFit(Mode.ONE_ROW, rowPx, gapPx, padPx, labels)) return Mode.ONE_ROW
        if (allFit(Mode.STOP_ABOVE, rowPx, gapPx, padPx, labels)) return Mode.STOP_ABOVE
        return Mode.COLUMN
    }
}
