package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules as R
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules.SwMode
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules.TimerMode
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules.WorldMode

/* Layout plans at the sizes One UI Home / Pixel launchers report (Samsung portrait cells ~ 124 x 135 dp at 4x5; the
 * values below are the reference sizes of SCREEN_PLAN.md) + geometry properties over a 4 dp grid of every size. */
object PlanCases {
    var gridSizes = 0

    fun run() {
        // --- Timer
        T.eq("plan.timer.n0-presets", R.timerPlan(260, 135, 0).mode, TimerMode.PRESETS)
        T.eq("plan.timer.4x2-1", R.timerPlan(260, 135, 1).toString(), "ROWS x1 b2")
        T.eq("plan.timer.4x2-2", R.timerPlan(260, 135, 2).toString(), "ROWS x2 b2")
        T.eq("plan.timer.4x2-3-tiles", R.timerPlan(260, 135, 3).toString(), "TILES x3 b1")
        T.eq("plan.timer.2x2-1-tile", R.timerPlan(124, 135, 1).toString(), "TILES x1 b2")
        // 1.1 lane WC (16 dp content line + 40 dp disc in a 48 dp box, §e.0 / §b.3): at the full 12 dp box a Pixel 2x2
        // (124 dp) row would keep 124 - 24 - 4 - 8 - 48 = 40 dp beside one disc, under the 55 dp "88:88" at the 22 sp
        // floor; a narrow card's row padding gives way (R.tight: box 6, gap 4 -> 56 dp), so two rows stay (as 1.0).
        // A One UI 2x2 (176 dp) keeps two rows at the full padding (92 dp; the 2+-timer tie goes to ROWS, §e.5).
        T.eq("plan.timer.2x2-2-rows", R.timerPlan(124, 135, 2).toString(), "ROWS x2 b1")
        T.eq("plan.timer.oneui-2x2-2-rows", R.timerPlan(176, 200, 2).toString(), "ROWS x2 b1")
        T.eq("plan.timer.hyperos-2x2-2-rows", R.timerPlan(135, 147, 2).toString(), "ROWS x2 b1")
        T.eq("plan.timer.tight", listOf(124, 135, 138, 139, 176, 260).map { "${R.tight(it)}/${R.rowPad(it)}/${R.rowGap(it)}/${R.rowTextW(R.rowInnerW(it), 1, R.rowGap(it))}" },
            listOf("true/6/4/56", "true/6/4/67", "true/6/4/70", "false/12/8/55", "false/12/8/92", "false/12/8/176"))
        T.eq("plan.timer.rowButtons", listOf(124, 135, 186, 187, 260).map { R.rowButtons(it) }, listOf(1, 1, 1, 2, 2))
        T.eq("plan.timer.4x4-3-rows", R.timerPlan(260, 290, 3).toString(), "ROWS x3 b2")
        T.eq("plan.timer.too-small-fallback", R.timerPlan(60, 60, 1).toString(), "ROWS x1 b1")
        T.eq("plan.timer.4x1-short", R.timerPlan(260, 58, 2).toString(), "ROWS x1 b1")

        // --- preset chips
        T.eq("plan.preset.4x2", R.presetPlan(260, 135, 6, 70).toString(), "2x3 chips=5 +")
        T.eq("plan.preset.4x4-header", R.presetPlan(260, 290, 6, 70).toString(), "H 2x3 chips=6")
        T.eq("plan.preset.no-presets-plus-only", R.presetPlan(260, 135, 0, 70).toString(), "1x3 chips=0 +")
        T.eq("plan.preset.chip-min-48", R.presetPlan(260, 135, 6, 10).cols, 4)
        T.eq("plan.preset.2x2", R.presetPlan(124, 135, 6, 48).toString(), "2x1 chips=1 +")

        // --- padding + stopwatch
        // 1.1 lane WC: the disc widgets' box top / bottom (14 / 8: 16 / 14 / 12 content lines less the disc's 4 dp
        // inset at the bottom) give way evenly on a 1-row cell so the 48 dp touch row fits (58 -> 5 / 5)
        T.eq("plan.padTop", listOf(0, 48, 50, 58, 63, 64, 70, 135).map { R.padTop(it) }, listOf(14, 1, 1, 5, 7, 8, 14, 14))
        T.eq("plan.padBottom", listOf(0, 48, 50, 58, 63, 64, 70, 135).map { R.padBottom(it) }, listOf(8, 1, 1, 5, 7, 8, 8, 8))
        T.eq("plan.worldPad", listOf(0, 40, 58, 65, 66, 135).map { "${R.worldPadTop(it)}/${R.worldPadBottom(it)}" },
            listOf("14/12", "1/1", "9/9", "12/12", "14/12", "14/12"))
        // 1.1 lane WC: the World clock's 16 dp sides give way under 108 dp (the 1x1: Samsung 80, Pixel 56), never below 8
        T.eq("plan.worldPadH", listOf(0, 56, 80, 92, 100, 107, 108, 124).map { R.worldPadH(it) }, listOf(16, 8, 8, 8, 12, 15, 16, 16))
        T.eq("plan.world.oneRow", listOf(0, 58, 66, 90, 105, 119, 120, 135).map { R.oneRow(it) },
            listOf(false, true, true, true, true, true, false, false))
        T.eq("plan.sw.2x2-column", R.stopwatchPlan(124, 135, 0).toString(), "COLUMN 2b laps=0 line main=112")
        T.eq("plan.sw.4x2-row-lap", R.stopwatchPlan(260, 135, 5).toString(), "ROW 2b laps=1 line main=88")
        T.eq("plan.sw.2x1-row", R.stopwatchPlan(124, 58, 0).toString(), "ROW 1b laps=0 line main=48")
        T.eq("plan.sw.4x1-row-2b", R.stopwatchPlan(260, 58, 3).toString(), "ROW 2b laps=0 line main=48")
        T.eq("plan.sw.4x4-laps-capped", R.stopwatchPlan(260, 290, 10).lapRows, 6)
        T.eq("plan.sw.short-2x2-not-column", R.stopwatchPlan(124, 120, 0).mode, SwMode.ROW)

        // --- world clock
        T.eq("plan.world.4x2-3", R.worldPlan(260, 135, 3).toString(), "ROWS x3 1x3 2l")
        // 1.1 lane WC: a Pixel 4x2 has 135 - 14 - 12 = 109 dp inside (1.0: 135 - 16): three 28 dp one-line rows vs a
        // 2 x 2 grid of 40 dp cells that shows all four, so the grid (1.0: "ROWS x4 1x4 1l"). One UI 4x2 (~190 dp tall)
        // and HyperOS 4x2 (284 x 147) still list all four as rows.
        T.eq("plan.world.4x2-4-grid", R.worldPlan(260, 135, 4).toString(), "CELLS x4 2x2 1l")
        T.eq("plan.world.oneui-4x2-4-rows", R.worldPlan(260, 190, 4).toString(), "ROWS x4 1x4 2l")
        T.eq("plan.world.hyperos-4x2-4-rows", R.worldPlan(284, 147, 4).toString(), "ROWS x4 1x4 1l")
        T.eq("plan.world.4x1-4-cells", R.worldPlan(260, 58, 4).toString(), "CELLS x2 2x1 1l")
        // 1.1 lane WC (§e.7 "4x1: two or three city cells side by side"; 1x1 / 1-row = city over the time): a one-row
        // widget gets two-line cells, and side-by-side cells win a tie from two cities up (1.0 Samsung 4x1 at 90 dp tall:
        // "ROWS x2 1x2 1l"); one city on a 4x1 stays a row (city + day line beside the time)
        T.eq("plan.world.oneui-4x1-2-cells", R.worldPlan(340, 90, 2).toString(), "CELLS x2 2x1 1l")
        T.eq("plan.world.oneui-4x1-3-cells", R.worldPlan(340, 90, 3).toString(), "CELLS x3 3x1 1l")
        T.eq("plan.world.oneui-4x1-1-row", R.worldPlan(340, 90, 1).toString(), "ROWS x1 1x1 2l")
        T.eq("plan.world.oneui-1x1-two-line", R.worldPlan(80, 90, 1).toString(), "CELLS x1 1x1 1l")
        T.eq("plan.world.oneui-2x1-two-line", R.worldPlan(165, 90, 2).toString(), "CELLS x1 1x1 1l")
        T.eq("plan.world.4x1-1", R.worldPlan(260, 58, 1).toString(), "ROWS x1 1x1 2l")
        T.eq("plan.world.2x2-1-three-line", R.worldPlan(124, 135, 1).toString(), "CELLS x1 1x1 2l")
        T.eq("plan.world.2x2-4", R.worldPlan(124, 135, 4).toString(), "CELLS x2 1x2 1l")
        T.eq("plan.world.2x4-4", R.worldPlan(124, 290, 4).toString(), "CELLS x4 1x4 2l")
        T.eq("plan.world.none", R.worldPlan(260, 135, 0).count, 0)
        T.eq("plan.world.max4", R.worldPlan(400, 600, 9).count, 4)

        grid()
    }

    /** Every size 40..420 x 40..420 dp (4 dp steps) x every count: what a plan shows always fits its box. */
    private fun grid() {
        val tBad = ArrayList<String>(); val pBad = ArrayList<String>(); val sBad = ArrayList<String>(); val wBad = ArrayList<String>()
        var w = 40
        while (w <= 420) {
            var h = 40
            while (h <= 420) {
                gridSizes++
                // 1.1 lane WC: the disc widgets' box (R.innerW / R.innerH: 12 dp sides, 14 / 8 top / bottom)
                // (a ROW layout: R.rowInnerW / R.rowGap, the narrow card's sides giving way)
                val iw = R.innerW(w)
                val ih = R.innerH(h)
                val riw = R.rowInnerW(w)
                val rg = R.rowGap(w)
                for (n in 1..5) {
                    val p = R.timerPlan(w, h, n)
                    val fallback = p.mode == TimerMode.ROWS && p.count == 1 && (ih < R.ROW_MIN_H || R.rowTextW(riw, 1, rg) < R.TEXT_MIN_W)
                    val ok = p.count in 1..Math.min(n, 3) && p.buttons in 1..2 && (fallback || when (p.mode) {
                        TimerMode.ROWS -> p.count * R.ROW_MIN_H <= ih && R.rowTextW(riw, p.buttons, rg) >= R.TEXT_MIN_W
                        TimerMode.TILES -> ih >= R.TILE_MIN_H && p.count * R.TILE_MIN_W + (p.count - 1) * R.GAP <= iw &&
                            (p.buttons == 1 || (iw - (p.count - 1) * R.GAP) / p.count >= 2 * R.BTN)
                        else -> false
                    })
                    if (!ok && tBad.size < 5) tBad += "${w}x$h n$n $p"
                }
                for (presets in intArrayOf(0, 1, 3, 6, 16)) for (cmw in intArrayOf(48, 70, 120)) {
                    val p = R.presetPlan(w, h, presets, cmw)
                    val avail = ih - (if (p.header) R.HEADER_H else 0)
                    val cells = p.chips + (if (p.plus) 1 else 0)
                    // chip rows abut (48 dp touch rows, 16 dp between the 32 dp pills); chips share R.chipsW, 6 dp apart
                    val fits = (p.rows * R.CHIP_H <= avail || p.rows == 1) &&
                        (p.cols * Math.max(48, cmw) + (p.cols - 1) * R.CHIP_GAP <= R.chipsW(w) || p.cols == 1) &&
                        (R.chipW(w, p.cols) >= Math.max(48, cmw) || p.cols == 1) &&
                        cells <= p.rows * p.cols && p.chips <= presets && p.header != p.plus && p.cols <= R.MAX_CHIP_COLS
                    if (!fits && pBad.size < 5) pBad += "${w}x$h p$presets c$cmw $p"
                }
                if (h >= 50) for (laps in intArrayOf(0, 2, 12)) {
                    val p = R.stopwatchPlan(w, h, laps)
                    val ihV = R.innerH(h)
                    val ok = p.mainH <= ihV && p.lapRows * R.LAP_ROW_H + (if (p.lapRows > 0) p.mainH + 4 else 0) <= ihV &&
                        p.lapRows <= Math.min(laps, R.MAX_LAP_ROWS) && R.BTN <= ihV
                    if (!ok && sBad.size < 5) sBad += "${w}x$h laps$laps $p (ih $ihV)"
                }
                for (n in 1..5) {
                    val p = R.worldPlan(w, h, n)
                    val wiw = R.worldInnerW(w)
                    val wih = R.worldInnerH(h)
                    val ok = p.count in 1..Math.min(n, 4) && when (p.mode) {
                        WorldMode.ROWS -> wiw >= R.ROWS_MIN_W && p.count * (if (p.twoLine) R.ROW2_H else R.ROW1_H) <= wih
                        WorldMode.CELLS -> (p.cols == 1 || p.cols * R.CELL_MIN_W + (p.cols - 1) * R.CELL_GAP <= wiw) &&
                            (wih < R.CELL2_H || p.rowsN * (if (p.twoLine) R.CELL3_H else R.CELL2_H) <= wih) &&
                            p.count <= p.cols * p.rowsN
                    }
                    if (!ok && wBad.size < 5) wBad += "${w}x$h n$n $p"
                }
                h += 4
            }
            w += 4
        }
        T.check("grid.timer.fits", tBad.isEmpty()) { tBad.toString() }
        T.check("grid.presets.fit", pBad.isEmpty()) { pBad.toString() }
        T.check("grid.stopwatch.fits", sBad.isEmpty()) { sBad.toString() }
        T.check("grid.world.fits", wBad.isEmpty()) { wBad.toString() }
    }
}
