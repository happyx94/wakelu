package com.lulabs.wakelu.clocks.widget

import com.lulabs.wakelu.clocks.timer.Clock
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.clocks.world.WorldMath
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/*
 * Wakelu 0.4 "Clocks", lane W: the PURE rules of the Timer / Stopwatch / World clock widgets (no android.*, no
 * org.json), tested on the JVM by tools/clocks_widget_test.sh (test/jvm/clocks_widget). The widget code passes in the
 * facade's Now / ClocksState and the dp sizes the launcher reported; everything that decides WHAT is shown and every
 * Chronometer base lives here.
 *
 * Chronometer facts (RESEARCH.md Q6, Chronometer.java API 34): the base is in SystemClock.elapsedRealtime() of the
 * CURRENT boot; the shown seconds are (countDown ? base - now : now - base) / 1000, truncated toward zero; a negative
 * value shows "−" + the text; the text is DateUtils.formatElapsedTime ("MM:SS", "H:MM:SS"). A pushed base is only
 * valid for the boot it was computed in: after a reboot every base is pushed again (ClocksWidgetSystemReceiver) from a
 * fresh Now, and TimerEngine.remaining / StopwatchEngine.elapsed are cross-boot safe (wall clock across a bootId change).
 */
object ClocksWidgetRules {
    /** Timers a widget shows at most (the rest is "+N"). */
    const val MAX_TIMERS_SHOWN = 3
    /** Count-down bases are pushed this much late so the Chronometer shows CEILING seconds (a timer with 1 ms left
     *  reads 00:01) and reads 00:00 exactly from its due moment (truncation of 999 / 1000 = 0). */
    const val CEIL_MS = 999L
    /** Cities a World clock widget shows at most. */
    const val MAX_CITIES = 4

    // ------------------------------------------------------------------------------------------ timers: which rows

    /** The timers a widget shows ([shown], as they are AT [Now], round ends applied) and how many more there are. */
    class TimerRows(val shown: List<TimerItem>, val more: Int)

    /**
     * Row choice: RINGING first (the one that came due earliest first), then RUNNING (least time left first), then
     * PAUSED (list order); ties keep list order. IDLE timers (set but not started) are not shown: the empty state is
     * the preset chips. At most [max] rows; [TimerRows.more] counts the active timers left out.
     */
    fun timerRows(timers: List<TimerItem>, now: Now, max: Int = MAX_TIMERS_SHOWN): TimerRows {
        class R(val i: Int, val t: TimerItem, val key: Long)
        val ringing = ArrayList<R>()
        val running = ArrayList<R>()
        val paused = ArrayList<R>()
        timers.forEachIndexed { i, t0 ->
            val t = TimerEngine.current(t0, now)
            when (t.phase) {
                TimerPhase.RINGING -> ringing.add(R(i, t, -TimerEngine.overtime(t, now)))
                TimerPhase.RUNNING -> running.add(R(i, t, TimerEngine.remaining(t, now)))
                TimerPhase.PAUSED -> paused.add(R(i, t, 0L))
                TimerPhase.IDLE -> Unit
            }
        }
        val order = compareBy<R>({ it.key }, { it.i })
        val all = ringing.sortedWith(order) + running.sortedWith(order) + paused.sortedWith(order)
        val m = Math.max(0, max)
        return TimerRows(all.take(m).map { it.t }, Math.max(0, all.size - m))
    }

    /** True when [timers] has at least one RUNNING, PAUSED or RINGING timer at [now] (else the preset chips). */
    fun anyActive(timers: List<TimerItem>, now: Now): Boolean =
        timers.any { TimerEngine.current(it, now).phase != TimerPhase.IDLE }

    // ------------------------------------------------------------------------------------------ Chronometer bases

    /** Count-down base for a timer RUNNING at [now] (elapsedRealtime of [now]'s boot), else null. */
    fun countdownBase(t: TimerItem, now: Now): Long? {
        val c = TimerEngine.current(t, now)
        if (c.phase != TimerPhase.RUNNING) return null
        return Clock.satAdd(now.elapsedMs, Clock.satAdd(TimerEngine.remaining(c, now), CEIL_MS))
    }

    /** Count-up base of a RINGING timer's overtime ("−00:12", floored like DurationFormat.overtime), else null. */
    fun overtimeBase(t: TimerItem, now: Now): Long? {
        val c = TimerEngine.current(t, now)
        if (c.phase != TimerPhase.RINGING) return null
        return Clock.satSub(now.elapsedMs, TimerEngine.overtime(c, now))
    }

    /** Count-up base of a RUNNING stopwatch, else null. */
    fun stopwatchBase(sw: StopwatchState, now: Now): Long? =
        if (sw.phase != StopwatchPhase.RUNNING) null else Clock.satSub(now.elapsedMs, StopwatchEngine.elapsed(sw, now))

    /** Count-up base of the lap in progress of a RUNNING stopwatch, else null. */
    fun lapBase(sw: StopwatchState, now: Now): Long? {
        if (sw.phase != StopwatchPhase.RUNNING) return null
        val lap = StopwatchEngine.currentLap(sw, now) ?: return null
        return Clock.satSub(now.elapsedMs, lap.lapMs)
    }

    /** What a Chronometer with [base] shows at elapsedRealtime [at], in whole seconds (Chronometer.updateText). */
    fun chronoSeconds(base: Long, at: Long, countDown: Boolean): Long = (if (countDown) base - at else at - base) / 1000L

    /** The Chronometer's own text for [seconds] (DateUtils.formatElapsedTime + "−" for negatives): "04:59",
     *  "1:04:59", "−00:03". Static (paused) texts use it so a pause / resume never changes the look. */
    fun chronoText(seconds: Long): String {
        val neg = seconds < 0
        val s = if (neg) -seconds else seconds
        val h = s / 3600
        val m = (s / 60) % 60
        val sec = s % 60
        val body = if (h > 0) "$h:${two(m)}:${two(sec)}" else "${two(m)}:${two(sec)}"
        return if (neg) "\u2212$body" else body
    }

    /** Static text of a paused / idle timer: ceiling seconds (what the running count-down showed at the pause). */
    fun pausedTimerText(remainingMs: Long): String = chronoText((Math.max(0L, remainingMs) + CEIL_MS) / 1000L)

    /** Static text of a paused stopwatch: floored seconds ("05:12") + its centiseconds (".34"). */
    fun pausedStopwatchText(elapsedMs: Long): Pair<String, String> {
        val e = Math.max(0L, elapsedMs)
        return chronoText(e / 1000L) to "." + two((e / 10L) % 100L)
    }

    private fun two(v: Long): String = if (v < 10) "0$v" else v.toString()

    // ------------------------------------------------------------------------------------------ timer layout plan

    enum class TimerMode { PRESETS, TILES, ROWS }

    /** [count] timers in [mode]; [buttons] per timer (1 = the primary only, 2 = + secondary). */
    class TimerPlan(val mode: TimerMode, val count: Int, val buttons: Int) {
        override fun toString(): String = "$mode x$count b$buttons"
    }

    // 1.1 lane WC (WIDGET_DESIGN_1.1 §e.0 / §b.3 / §b.4): the card's content sits on a 16 dp start / end line, 14 dp
    // from the top and 12 dp from the bottom. A 40 dp disc is drawn centred in its 48 dp touch box, 4 dp in from each
    // side, so the disc widgets' box (clocks_wg_root) is padded 12 / 14 / 12 / 8 (the disc's EDGE lands on the 16 / 12
    // lines) and their text views start [TEXT_INSET] dp in. The World clock (no discs) uses 16 / 14 / 16 / 12 itself.
    /** Card padding to the content line, start / end (dp). */
    const val PAD_TEXT = 16
    const val PAD_TOP = 14
    const val PAD_BOTTOM = 12
    /** The disc drawn inside a [BTN] touch box. */
    const val DISC = 40
    const val BTN = 48
    /** (BTN - DISC) / 2: how far a disc's edge sits inside its touch box. */
    const val HIT_INSET = (BTN - DISC) / 2
    /** Box padding start / end of the disc widgets (Timer, Stopwatch): 16 - 4 = 12. */
    const val PAD = PAD_TEXT - HIT_INSET
    /** Box padding bottom of the disc widgets: 12 - 4 = 8. */
    const val PAD_BOTTOM_DISC = PAD_BOTTOM - HIT_INSET
    /** Text blocks of the disc widgets start this far inside the box (on the 16 dp line). */
    const val TEXT_INSET = HIT_INSET
    /** Space between a text block and its first touch box (the disc edge is 4 dp further: 12 dp). Boxes abut, so two
     *  40 dp discs are 8 dp apart (§b.4 disc gap 8). */
    const val TEXT_GAP = 8
    /** Space between side-by-side timer tiles. */
    const val GAP = 6
    const val ROW_MIN_H = 56
    /** "88:88" at the time's 22 sp floor (Roboto tabular: 4 x 0.5615 em + colon 0.2476 em = 2.49 em = 54.8 dp). */
    const val TEXT_MIN_W = 55
    const val TILE_MIN_W = 72
    const val TILE_MIN_H = 100
    const val ROWS_WIDE_W = 200

    /** Width inside the disc widgets' box ([PAD] both sides). */
    fun innerW(w: Int): Int = w - 2 * PAD

    /** Top / bottom box padding of the disc widgets at height [h] dp: [PAD_TOP] / [PAD_BOTTOM_DISC], both giving way
     *  (split evenly, never below 1) on a 1-row cell so a 48 dp button row still fits (h 58 -> 5 / 5); 0 = unknown
     *  height -> the full padding. */
    fun padTop(h: Int): Int = if (h <= 0 || h >= BTN + PAD_TOP + PAD_BOTTOM_DISC) PAD_TOP else Math.max(1, (h - BTN) / 2)
    fun padBottom(h: Int): Int = if (h <= 0 || h >= BTN + PAD_TOP + PAD_BOTTOM_DISC) PAD_BOTTOM_DISC else Math.max(1, (h - BTN) / 2)
    /** Height inside the disc widgets' box. */
    fun innerH(h: Int): Int = h - padTop(h) - padBottom(h)

    /** Text width a row keeps beside [buttons] touch boxes: inset + [gap] + boxes taken from [innerW]. */
    fun rowTextW(innerW: Int, buttons: Int, gap: Int = TEXT_GAP): Int =
        innerW - TEXT_INSET - (if (buttons > 0) gap + buttons * BTN else 0)

    /** A ROW layout's side padding on a narrow card gives way (1.1 lane WC): at the full 12 dp box + 8 dp gap a card
     *  under 139 dp (Pixel 2x1 / 2x2 = 124, HyperOS 135, Samsung 5x6 2x2 135) would keep under [TEXT_MIN_W] for the time
     *  beside one disc (1.0 kept 54 dp at 124), so there the box is [PAD_TIGHT] and the gap [TEXT_GAP_TIGHT]: the disc
     *  edge sits 10 dp from the card edge (on a 58 dp 2x1 almost concentric with its round end) and the time keeps
     *  w - 68 dp (124 -> 56). Tiles, the Stopwatch column and the chips keep the full padding. */
    const val PAD_TIGHT = 6
    const val TEXT_GAP_TIGHT = 4
    fun tight(w: Int): Boolean = w > 0 && rowTextW(innerW(w), 1) < TEXT_MIN_W
    fun rowPad(w: Int): Int = if (tight(w)) PAD_TIGHT else PAD
    fun rowGap(w: Int): Int = if (tight(w)) TEXT_GAP_TIGHT else TEXT_GAP
    /** Width inside a ROW layout's box ([rowPad] both sides). */
    fun rowInnerW(w: Int): Int = w - 2 * rowPad(w)

    /** Touch boxes a row at card width [w] keeps (2, 1, or 0 when even one leaves the time under [TEXT_MIN_W]). */
    fun rowButtons(w: Int): Int = when {
        rowTextW(rowInnerW(w), 2, rowGap(w)) >= TEXT_MIN_W -> 2
        rowTextW(rowInnerW(w), 1, rowGap(w)) >= TEXT_MIN_W -> 1
        else -> 0
    }

    /** Two abutting touch boxes (96 dp) fit the tile. */
    private fun tileButtons(tileW: Int): Int = if (tileW >= 2 * BTN) 2 else 1

    /**
     * The Timer widget's layout at [w] x [h] dp for [n] active timers (0 = the preset chips). ROWS = one row per timer
     * ([name / time] left, buttons right), TILES = side-by-side tiles (name, time, buttons below). The plan showing
     * more timers wins; on a tie ROWS when the widget is wide (>= 200 dp) or shows 2+ timers, else TILES. When nothing fits (a launcher
     * smaller than minResize), one row with the primary button.
     */
    fun timerPlan(w: Int, h: Int, n: Int): TimerPlan {
        if (n <= 0) return TimerPlan(TimerMode.PRESETS, 0, 0)
        val want = Math.min(n, MAX_TIMERS_SHOWN)
        val iw = innerW(w)
        val ih = innerH(h)
        var kRows = 0
        for (k in want downTo 1) if (ih / k >= ROW_MIN_H && rowButtons(w) >= 1) { kRows = k; break }
        var kTiles = 0
        if (ih >= TILE_MIN_H) for (k in want downTo 1) if ((iw - (k - 1) * GAP) / k >= TILE_MIN_W) { kTiles = k; break }
        if (kRows == 0 && kTiles == 0) return TimerPlan(TimerMode.ROWS, 1, 1)
        // 1.1 lane WC (§e.5 "2x2: two rows at 28 sp"): a tie of two or more timers is ROWS at any width (the row time
        // gets the width beside one disc: Samsung 2x2 176 dp -> 92 dp vs a 73 dp tile); a tie of one stays width-based
        val rows = kRows > kTiles || (kRows == kTiles && (w >= ROWS_WIDE_W || kRows >= 2))
        return if (rows) TimerPlan(TimerMode.ROWS, kRows, rowButtons(w))
        else TimerPlan(TimerMode.TILES, kTiles, tileButtons((iw - (kTiles - 1) * GAP) / kTiles))
    }

    // ------------------------------------------------------------------------------------------ preset chips plan

    /** [rows] x [cols] grid of [chips] preset chips + the "+" cell ([plus]; it opens the Timer tab); [header] = the
     *  "Timer" title row with its own "+" button (then [plus] is false). */
    class PresetPlan(val header: Boolean, val rows: Int, val cols: Int, val chips: Int, val plus: Boolean) {
        override fun toString(): String = "${if (header) "H " else ""}${rows}x$cols chips=$chips${if (plus) " +" else ""}"
    }

    /** A chip's touch row (the 32 dp pill is centred in it: 16 dp between the pills of two rows). */
    const val CHIP_H = 48
    /** 1.1 lane WC (§e.5): the tonal pill drawn in the chip cell. */
    const val CHIP_FILL_H = 32
    /** The pill when a named chip also shows its length line (two lines, gated at 40 dp; still inside the 48 dp cell). */
    const val CHIP_FILL_TALL_H = 44
    const val CHIP_GAP = 6
    const val HEADER_H = 48
    const val MAX_CHIP_COLS = 4

    /** Width the chips share: the content line to the content line (16 dp each side; clocks_wg_chips_row is inset
     *  so the first and the last pill sit on it). */
    fun chipsW(w: Int): Int = w - 2 * PAD_TEXT

    /** Width of one chip in a [cols]-column grid at [w] dp (each chip [CHIP_GAP] after the previous one). */
    fun chipW(w: Int, cols: Int): Int = (chipsW(w) + CHIP_GAP) / Math.max(1, cols) - CHIP_GAP

    /** Preset grid at [w] x [h] dp for [presets] presets whose widest chip needs [chipMinW] dp (label + padding,
     *  measured by the caller at the current font scale; >= 48). Geometry = the layouts (1.1 lane WC): chips share
     *  [chipsW], [CHIP_GAP] apart (clocks_wg_chip margins 3 + 3, the row inset 1 dp inside the 12 dp box); rows are
     *  [CHIP_H] touch rows that abut (clocks_wg_chips_row). The header row appears only when it still leaves two chip
     *  rows. */
    fun presetPlan(w: Int, h: Int, presets: Int, chipMinW: Int): PresetPlan {
        val ih = innerH(h)
        val rowH = CHIP_H
        val header = ih >= HEADER_H + 2 * rowH
        val avail = ih - (if (header) HEADER_H else 0)
        val maxRows = Math.max(1, avail / rowH)
        val cw = Math.max(BTN, chipMinW)
        val cols = Math.max(1, Math.min(MAX_CHIP_COLS, (chipsW(w) + CHIP_GAP) / (cw + CHIP_GAP)))
        val plus = !header
        val cells = maxRows * cols
        val chips = Math.max(0, Math.min(presets, cells - (if (plus) 1 else 0)))
        val used = chips + (if (plus) 1 else 0)
        val rows = Math.max(1, Math.min(maxRows, (used + cols - 1) / cols))
        return PresetPlan(header, rows, cols, chips, plus)
    }

    /** A preset's duration split for its chip label: whole hours / minutes / seconds. */
    class Parts(val h: Long, val m: Int, val s: Int)

    fun parts(lengthMs: Long): Parts {
        val total = Math.max(0L, lengthMs) / 1000L
        return Parts(total / 3600, ((total / 60) % 60).toInt(), (total % 60).toInt())
    }

    /** Presets in the order the widget offers them (the user's order; blank-length entries never exist, E1 rules). */
    fun presetsShown(presets: List<Preset>, n: Int): List<Preset> = presets.take(Math.max(0, n))

    // ------------------------------------------------------------------------------------------ stopwatch plan

    enum class SwMode { ROW, COLUMN }

    /** ROW = time block left, buttons right (any height; 1-row and wide widgets); COLUMN = header, time, buttons
     *  row below (narrow and tall: 2x2). [secondary] = the Lap / Reset button fits; [lapRows] = completed laps listed
     *  under the main block; [smallLine] = the "Stopwatch" / "Lap 3 · 00:12" line above the time. */
    class SwPlan(val mode: SwMode, val secondary: Boolean, val lapRows: Int, val smallLine: Boolean, val mainH: Int) {
        override fun toString(): String = "$mode${if (secondary) " 2b" else " 1b"} laps=$lapRows${if (smallLine) " line" else ""} main=$mainH"
    }

    const val SW_ROW_MAIN_MAX = 88
    /** 1.1 lane WC: a completed lap's row (`small` 12 sp, 14 dp of text + 3 dp above and below). */
    const val LAP_ROW_H = 20
    const val SMALL_LINE_H = 18
    const val SW_TIME_MIN_W = 64
    /** The hero's line in COLUMN (28 sp regular tabular, includeFontPadding off: 1.17 em = 32.8 dp). */
    const val SW_COLUMN_TIME_H = 34
    /** COLUMN's main block (clocks_wg_sw_col): small line 18 + 4 + time 34 + 8 + 48 dp buttons = 112 dp; COLUMN is
     *  chosen only when it fits whole (a 2x2 at 124 x 135 dp has 135 - 14 - 8 = 113 dp inside). */
    const val SW_COLUMN_MIN_H = SMALL_LINE_H + 4 + SW_COLUMN_TIME_H + TEXT_GAP + BTN
    const val MAX_LAP_ROWS = 6

    fun stopwatchPlan(w: Int, h: Int, laps: Int): SwPlan {
        val iw = innerW(w)
        val ih = innerH(h)
        if (w < ROWS_WIDE_W && ih >= SW_COLUMN_MIN_H) {
            val secondary = iw >= 2 * BTN
            val main = SW_COLUMN_MIN_H
            val lapRows = Math.min(Math.min(laps, MAX_LAP_ROWS), Math.max(0, ih - main - 4) / LAP_ROW_H)
            return SwPlan(SwMode.COLUMN, secondary, lapRows, true, main)
        }
        val secondary = rowTextW(rowInnerW(w), 2, rowGap(w)) >= SW_TIME_MIN_W
        val main = Math.min(ih, SW_ROW_MAIN_MAX)
        val lapRows = Math.min(Math.min(laps, MAX_LAP_ROWS), Math.max(0, ih - main - 4) / LAP_ROW_H)
        return SwPlan(SwMode.ROW, secondary, lapRows, main >= 40, main)
    }

    // ------------------------------------------------------------------------------------------ world clock

    enum class WorldMode { CELLS, ROWS }

    /** [count] cities; ROWS = one per row (name + day line left, time right; [twoLine] = with the day line, else the
     *  day word follows the name), CELLS = a [cols] x [rowsN] grid of cells (name, time, [twoLine] = day line). */
    class WorldPlan(val mode: WorldMode, val count: Int, val cols: Int, val rowsN: Int, val twoLine: Boolean) {
        override fun toString(): String = "$mode x$count ${cols}x$rowsN${if (twoLine) " 2l" else " 1l"}"
    }

    /** 1.1 lane WC: a two-line row = city `title` 14 medium (16.4 dp) + 2 + day line `small` 12 (14.1 dp) + 3 dp. */
    const val ROW2_H = 36
    const val ROW1_H = 28
    const val CELL_MIN_W = 76
    /** Two-line cell: city 12-14 sp + the time at 22 sp (25.8 dp). */
    const val CELL2_H = 40
    const val CELL3_H = 60
    /** §e.7: side-by-side city cells are 16 dp apart. */
    const val CELL_GAP = 16
    const val ROWS_MIN_W = 180

    /** World clock box padding (no discs: the content line itself): [PAD_TEXT] start / end, giving way on a card
     *  narrower than [CELL_MIN_W] + 2 x 16 = 108 dp (the 1x1: Samsung 80 -> 8, Pixel 56 -> 8; never below 8); top / bottom
     *  [PAD_TOP] / [PAD_BOTTOM], giving way evenly on a 1-row cell so a two-line cell ([CELL2_H]) still fits
     *  (h 58 -> 9 / 9); 0 = unknown size -> the full padding. */
    fun worldPadH(w: Int): Int = if (w <= 0 || w >= CELL_MIN_W + 2 * PAD_TEXT) PAD_TEXT else Math.max(8, (w - CELL_MIN_W) / 2)
    fun worldPadTop(h: Int): Int = if (h <= 0 || h >= CELL2_H + PAD_TOP + PAD_BOTTOM) PAD_TOP else Math.max(1, (h - CELL2_H) / 2)
    fun worldPadBottom(h: Int): Int = if (h <= 0 || h >= CELL2_H + PAD_TOP + PAD_BOTTOM) PAD_BOTTOM else Math.max(1, (h - CELL2_H) / 2)
    fun worldInnerW(w: Int): Int = w - 2 * worldPadH(w)

    /** One launcher row tall (Samsung 90-105 dp, Pixel 58, HyperOS ~66; two rows start at 135): the World clock's
     *  1x1 / 1-row form (§e.7: city 12 medium text2 over the time 22; the day word joins the city line when it fits)
     *  and, on a 4x1, cells side by side. */
    const val ONE_ROW_MAX_H = 120
    fun oneRow(h: Int): Boolean = h in 1 until ONE_ROW_MAX_H
    fun worldInnerH(h: Int): Int = h - worldPadTop(h) - worldPadBottom(h)

    fun worldPlan(w: Int, h: Int, n: Int): WorldPlan {
        val k = Math.max(0, Math.min(n, MAX_CITIES))
        if (k == 0) return WorldPlan(WorldMode.ROWS, 0, 1, 0, false)
        val iw = worldInnerW(w)
        val ih = worldInnerH(h)
        val one = oneRow(h)
        val cells = cellsPlan(iw, ih, k, one)
        if (iw >= ROWS_MIN_W) {
            val fit2 = ih / ROW2_H
            val fit1 = ih / ROW1_H
            val rows = when {
                fit2 >= k -> WorldPlan(WorldMode.ROWS, k, 1, k, true)
                // a 4x1 or a short 4x2: one line per row when it shows more cities, else as many two-line rows as fit
                fit1 > fit2 && fit1 >= 2 -> { val c = Math.min(k, fit1); WorldPlan(WorldMode.ROWS, c, 1, c, false) }
                fit2 >= 1 -> WorldPlan(WorldMode.ROWS, Math.min(k, fit2), 1, Math.min(k, fit2), true)
                else -> null
            }
            // rows read best (name + day line beside the time); side-by-side cells when they show MORE cities, and on
            // a one-row widget (4x1, §e.7: two or three cells side by side) whenever they show as many, from two up
            if (rows != null && (rows.count > cells.count || (rows.count == cells.count && !(one && cells.count >= 2)))) return rows
        }
        return cells
    }

    /** Side-by-side cells: as many columns as fit [CELL_MIN_W]; three-line cells (name, time, day line) when they fit
     *  every city or two-line cells would not show more, else two-line cells (the day word joins the name line).
     *  A [oneRow] widget always gets two-line cells (§e.7's 1x1 / 1-row form). */
    private fun cellsPlan(iw: Int, ih: Int, k: Int, oneRow: Boolean): WorldPlan {
        val cols = Math.max(1, Math.min(k, (iw + CELL_GAP) / (CELL_MIN_W + CELL_GAP)))
        val need = (k + cols - 1) / cols
        val r3 = ih / CELL3_H
        val r2 = ih / CELL2_H
        val three = !oneRow && r3 >= 1 && (r3 >= need || r2 <= r3)
        val rowsN = Math.max(1, if (three) r3 else r2)
        val count = Math.min(k, cols * rowsN)
        val usedRows = Math.max(1, (count + cols - 1) / cols)
        val usedCols = Math.min(cols, count)
        return WorldPlan(WorldMode.CELLS, count, usedCols, usedRows, three || (!oneRow && ih >= usedRows * CELL3_H))
    }

    /** Day word of a city vs home: city local date minus home local date (E2 WorldMath.dayDelta, -2..+2). */
    enum class DayWord { TODAY, TOMORROW, YESTERDAY, IN_TWO_DAYS, TWO_DAYS_AGO }

    fun dayWord(delta: Int): DayWord = when {
        delta >= 2 -> DayWord.IN_TWO_DAYS
        delta == 1 -> DayWord.TOMORROW
        delta == 0 -> DayWord.TODAY
        delta == -1 -> DayWord.YESTERDAY
        else -> DayWord.TWO_DAYS_AGO
    }

    /** The cities a World clock widget shows: mode 0 = follow the World clock list (its first [MAX_CITIES]), 1 = the
     *  widget's own [chosen] keys (in their order). Unknown keys ([known] false) are skipped; no duplicates. */
    fun worldKeys(listKeys: List<String>, mode: Int, chosen: List<String>, known: (String) -> Boolean): List<String> {
        val src = if (mode == 1 && chosen.isNotEmpty()) chosen else listKeys
        val out = ArrayList<String>(MAX_CITIES)
        for (k in src) {
            if (out.size >= MAX_CITIES) break
            if (k.isNotBlank() && k !in out && known(k)) out.add(k)
        }
        return out
    }

    /** Stored form of a widget's chosen city keys (one per line; keys never hold a line break, E2 "tz:" / "c:"). */
    fun encodeKeys(keys: List<String>): String =
        keys.filter { it.isNotBlank() && '\n' !in it && '\r' !in it }.distinct().take(MAX_CITIES).joinToString("\n")

    fun decodeKeys(s: String?): List<String> =
        if (s.isNullOrEmpty()) emptyList() else s.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_CITIES)

    /** Fix1 R2-M5: lane U2's offset templates (strings_clocks_u2.xml, the World tab's own words), by resource name.
     *  The widget's long offset uses exactly these, so tab and widget read the same: "+17 h" / 「快 17 小時」. */
    enum class OffKey(val res: String) {
        AHEAD_H("clocks_w_off_ahead_h"), AHEAD_HM("clocks_w_off_ahead_hm"), AHEAD_M("clocks_w_off_ahead_m"),
        BEHIND_H("clocks_w_off_behind_h"), BEHIND_HM("clocks_w_off_behind_hm"), BEHIND_M("clocks_w_off_behind_m")
    }

    /** One long offset: which U2 template and its %d arguments, in placeholder order. */
    class OffsetText(val key: OffKey, val args: List<Int>) {
        override fun toString(): String = "${key.name}$args"
    }

    /** The long offset of a city [offsetMin] minutes vs home, chosen like U2's WorldText.offsetShort: whole hours ->
     *  _h (17), under an hour -> _m (30), else _hm (5, 30); ahead when > 0, behind when < 0. null for 0 (the widget
     *  then shows the day word alone, as before). */
    fun offsetText(offsetMin: Int): OffsetText? {
        if (offsetMin == 0) return null
        val ahead = offsetMin > 0
        val abs = Math.abs(offsetMin.toLong())
        val h = (abs / 60L).toInt()
        val m = (abs % 60L).toInt()
        return when {
            m == 0 -> OffsetText(if (ahead) OffKey.AHEAD_H else OffKey.BEHIND_H, listOf(h))
            h == 0 -> OffsetText(if (ahead) OffKey.AHEAD_M else OffKey.BEHIND_M, listOf(m))
            else -> OffsetText(if (ahead) OffKey.AHEAD_HM else OffKey.BEHIND_HM, listOf(h, m))
        }
    }

    /** Fix1 R2-S10: for each city of one set (a widget's cities, or the config screen's list), whether its visible
     *  name gets the country (clocks_wg_city_country, 「聖地牙哥（智利）」): only when ANOTHER city of the same set has
     *  the same display name (trimmed, case-insensitive; San Diego and Santiago are both 聖地牙哥 in zh) and the city
     *  has a country name that is not blank and not the name itself. Every other name stays as it is. */
    fun showCountry(names: List<String>, countries: List<String>): List<Boolean> {
        val norm = names.map { it.trim().lowercase(Locale.ROOT) }
        val seen = HashMap<String, Int>()
        for (n in norm) if (n.isNotEmpty()) seen[n] = (seen[n] ?: 0) + 1
        return norm.indices.map { i ->
            val c = countries.getOrNull(i)?.trim().orEmpty()
            (seen[norm[i]] ?: 0) > 1 && c.isNotEmpty() && c.lowercase(Locale.ROOT) != norm[i]
        }
    }

    /**
     * The next moment a World clock widget's TEXT can change (its digits are TextClocks, ticked by the launcher): the
     * next local midnight (day word) and, in 12-hour mode ([noons]), the next local noon (the app-language AM/PM
     * TextView) of every shown zone and of [home], and the next UTC-offset change of any of them within 60 days (the
     * "+15 h" text). Always > [nowMs]; Long.MAX_VALUE when there is nothing to watch.
     */
    fun nextBoundary(zones: Collection<ZoneId>, home: ZoneId, nowMs: Long, noons: Boolean): Long {
        var best = Long.MAX_VALUE
        val all = LinkedHashSet<ZoneId>(zones)
        all.add(home)
        val inst = Instant.ofEpochMilli(nowMs)
        for (z in all) {
            val date = try { inst.atZone(z).toLocalDate() } catch (t: Exception) { continue }
            val midnight = date.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
            if (midnight > nowMs) best = Math.min(best, midnight)
            if (noons) {
                val noon = date.atTime(12, 0).atZone(z).toInstant().toEpochMilli()
                best = Math.min(best, if (noon > nowMs) noon else date.plusDays(1).atTime(12, 0).atZone(z).toInstant().toEpochMilli())
            }
            val tr = try { WorldMath.nextTransition(z, nowMs, 60) } catch (t: Exception) { null }
            if (tr != null && tr.atEpochMs > nowMs) best = Math.min(best, tr.atEpochMs)
        }
        return best
    }

    /** Final hop of the boundary alarm. An inexact set() is never early and, on API 31+, is delivered within 1 h of
     *  its trigger time unless battery saver / Doze defer it (developer.android.com "Schedule alarms"); AOSP's
     *  heuristic window is a fraction of the lead time (0.75 x lead in AlarmManagerService.maxTriggerTime: from
     *  memory, NOT verified). So a boundary further than [HOP_LEAD_MS] away is reached in two hops: first [HOP_LEAD_MS]
     *  before it, then (re-planned from that redraw) just after it, whose window is then short (90 s under the 0.75
     *  rule; the documented bound is 1 h either way). Lands [LAND_MS] after the boundary so the text has rolled over. */
    const val HOP_LEAD_MS = 120_000L
    const val LAND_MS = 500L

    // ------------------------------------------------------------------------------------------ request codes

    /** Lane W's PendingIntent request codes: 0x3000_0006 | (slot shl 3), slot 0..255 -> 0x3000_0006..0x3000_07FE.
     *  Low 3 bits always 6 and bit 30 clear: disjoint from A1's 0x2000_0007..0x2000_07FF (low bits 7), base
     *  WidgetIntents ((id % 0x0FFFFFFF) shl 3) | op, op 0..5 (low bits 0..5), alarmPiCode (bit 30 set), lane X
     *  0x0BED0000..0x0BED00FF, base 1..4 / 5..7 / 10..13 / 20..25 / 41, Link 7300 (JVM-checked in clocks_widget). */
    const val RC_BASE = 0x3000_0006
    const val RC_OP = 0          // + op index (0..15): widget buttons
    const val RC_BOUNDARY = 32   // the World clock day-marker alarm (fix1 R1-N6: to the non-exported action receiver)
    const val RC_TAB = 40        // + Tabs.Tab ordinal (0..6): open a tab
    const val RC_NEW_TIMER = 47  // Timer tab with the keypad open ("+")
    const val RC_PIN = 48        // + ClocksWidgetKind ordinal: requestPinAppWidget callback

    fun rc(slot: Int): Int = RC_BASE or ((slot and 0xFF) shl 3)

    fun alarmAt(nowMs: Long, boundaryMs: Long): Long =
        if (boundaryMs == Long.MAX_VALUE) Long.MAX_VALUE
        else if (boundaryMs - nowMs > HOP_LEAD_MS + LAND_MS) boundaryMs - HOP_LEAD_MS
        else boundaryMs + LAND_MS
}
