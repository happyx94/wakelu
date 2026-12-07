package com.lulabs.wakelu.ui.edit

/*
 * PURE math for the edit screen's wheel time picker (lane C2). No android imports, so it can be checked on the JVM.
 *
 * Model: a wheel has a continuous scroll position `pos` measured in rows; the selected row is nearestRow(pos).
 * Looping wheels have unbounded integer rows and show labels with a period; non-looping wheels have rows 0 until count.
 *
 * Hours: the hour wheel's absolute row lives in 24-hour space in BOTH modes: hour24 = floorMod(row, 24).
 *  - 24-h mode: labels 00..23 (period 24).
 *  - 12-h mode: labels 12, 1, 2, ..., 11 repeating every 12 rows. Scrolling forward from 11 (AM, row 11) lands on
 *    row 12 = 12 PM, so AM/PM follows the hour wheel by itself (the 11 <-> 12 flip); back from 12 PM gives 11 AM;
 *    forward from 11 PM (row 23) gives row 24 = 12 AM. Choosing AM/PM on its own wheel shifts the hour row by +-12,
 *    which changes hour24 by 12 but not the 12-h label, so the hour wheel does not visibly move.
 */
object WheelMath {
    fun floorMod(a: Int, n: Int): Int = ((a % n) + n) % n

    /** Nearest whole row to a continuous position (x.5 rounds up). */
    fun nearestRow(pos: Float): Int = Math.floor(pos.toDouble() + 0.5).toInt()

    fun clampRow(row: Int, looping: Boolean, count: Int): Int = if (looping) row else row.coerceIn(0, count - 1)

    /** Displayed index (0 until period) of an absolute row. */
    fun indexOf(row: Int, looping: Boolean, period: Int): Int = if (looping) floorMod(row, period) else row

    /** The absolute row showing [index] (mod [period]) that is closest to [current]; ties go forward. */
    fun nearestRowFor(current: Int, index: Int, period: Int, looping: Boolean): Int {
        if (!looping) return index.coerceIn(0, period - 1)
        val base = current - floorMod(current, period) + floorMod(index, period)
        var best = base
        var bestD = Math.abs(base - current)
        for (c in intArrayOf(base - period, base + period)) {
            val d = Math.abs(c - current)
            if (d < bestD || (d == bestD && c > best)) { best = c; bestD = d }
        }
        return best
    }

    // ------------------------------------------------------------------ hours / minutes

    fun hour24(row: Int): Int = floorMod(row, 24)
    fun hour12(h24: Int): Int = if (h24 % 12 == 0) 12 else h24 % 12
    fun isPm(h24: Int): Boolean = h24 >= 12
    fun minute(row: Int): Int = floorMod(row, 60)
    fun two(v: Int): String = if (v in 0..9) "0$v" else v.toString()

    fun hourLabel(row: Int, is24: Boolean): String = if (is24) two(hour24(row)) else hour12(hour24(row)).toString()
    fun minuteLabel(row: Int): String = two(minute(row))

    /** Row shift (0 or +-12) that moves the hour into the AM ([pm] = false) or PM half, keeping its 12-h label. */
    fun amPmShift(hourRow: Int, pm: Boolean): Int = when {
        isPm(hour24(hourRow)) == pm -> 0
        pm -> 12
        else -> -12
    }

    /** AM/PM wheel row (0 = AM, 1 = PM) for an hour row. */
    fun amPmRow(hourRow: Int): Int = if (isPm(hour24(hourRow))) 1 else 0

    /**
     * An hour typed on the keyboard -> hour24, or null when invalid.
     * 24-h: 0..23. 12-h: 1..11 keep the current half; 12 = noon in PM / midnight in AM; 0 = 12 AM; 13..23 = that hour.
     */
    fun typedHour(text: String, is24: Boolean, pm: Boolean): Int? {
        val v = text.trim().toIntOrNull() ?: return null
        if (is24) return if (v in 0..23) v else null
        return when (v) {
            0 -> 0
            in 1..11 -> if (pm) v + 12 else v
            12 -> if (pm) 12 else 0
            in 13..23 -> v
            else -> null
        }
    }

    fun typedMinute(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 0..59 }

    /** True when the typed hour can't take another digit (so focus moves on to the minutes). */
    fun hourEntryComplete(text: String, is24: Boolean): Boolean {
        if (text.length >= 2) return true
        val d = text.firstOrNull()?.let { if (it in '0'..'9') it - '0' else -1 } ?: return false
        if (d < 0) return false
        return if (is24) d >= 3 else d >= 2
    }

    fun minuteEntryComplete(text: String): Boolean {
        if (text.length >= 2) return true
        val d = text.firstOrNull()?.let { if (it in '0'..'9') it - '0' else -1 } ?: return false
        return d >= 6
    }

    // ------------------------------------------------------------------ motion

    /** Fling time constant (s): an exponentially decaying fling at v rows/s travels v * TAU rows. */
    const val TAU = 0.33f
    /** Fastest fling we honour, rows/s (keeps a hard flick from spinning ~forever). */
    const val MAX_FLING_ROWS = 45f

    /** Resting row of a fling released at [pos] with [velocity] rows/s: decayed distance, snapped, clamped. */
    fun flingTarget(pos: Float, velocity: Float, looping: Boolean, count: Int): Int {
        val v = velocity.coerceIn(-MAX_FLING_ROWS, MAX_FLING_ROWS)
        return clampRow(nearestRow(pos + v * TAU), looping, count)
    }

    /** Duration (ms) of a cubic ease-out (initial slope 3) covering [distanceRows] so it starts at the release speed. */
    fun flingDurationMs(distanceRows: Float, velocity: Float): Long {
        val v = Math.abs(velocity.coerceIn(-MAX_FLING_ROWS, MAX_FLING_ROWS))
        if (v < 0.01f) return snapDurationMs(distanceRows)
        return (3f * Math.abs(distanceRows) / v * 1000f).toLong().coerceIn(180L, 1400L)
    }

    /** Settle to the nearest row after a slow release / a tap on a neighbour row. */
    fun snapDurationMs(distanceRows: Float): Long = (150f + 110f * Math.abs(distanceRows)).toLong().coerceIn(150L, 420L)

    /** Programmatic jump (typed value, TalkBack step) of [rows] rows. */
    fun jumpDurationMs(rows: Float): Long = (200f + 28f * Math.abs(rows)).toLong().coerceIn(200L, 560L)

    /** Drag on a non-looping wheel past its ends moves at 35% and stops half a row out. */
    fun dragClamp(pos: Float, delta: Float, looping: Boolean, count: Int): Float {
        if (looping) return pos + delta
        val max = (count - 1).toFloat()
        val raw = pos + delta
        val out = raw < 0f || raw > max
        return (if (out) pos + delta * 0.35f else raw).coerceIn(-0.5f, max + 0.5f)
    }

    // ------------------------------------------------------------------ drawing (decorative fade of neighbours)

    /** Opacity of a row [d] rows from the centre: 1 at the centre, [neighbor] one row out (the resting neighbours;
     *  chosen so they still pass WCAG, see edit.md), fading to 0 at 1.5 rows (the wheel shows +-1.5 rows). */
    fun rowAlpha(d: Float, neighbor: Float): Float {
        val a = Math.abs(d)
        return when {
            a <= 1f -> 1f - (1f - neighbor) * a
            a < 1.5f -> neighbor * (1f - (a - 1f) / 0.5f)
            else -> 0f
        }
    }

    /** Text scale of a row [d] rows from the centre (drum look). */
    fun rowScale(d: Float): Float {
        val a = Math.abs(d)
        return if (a <= 1f) 1f - 0.22f * a else (0.78f - 0.16f * (a - 1f)).coerceAtLeast(0.5f)
    }

    // ------------------------------------------------------------------ wall-clock helpers

    /** Default time for a new alarm: the next whole 5 minutes strictly after [h]:[m]. */
    fun nextFive(h: Int, m: Int): Pair<Int, Int> {
        val t = h * 60 + m + 1
        val r = floorMod(((t + 4) / 5) * 5, 1440)
        return Pair(r / 60, r % 60)
    }

    /** [h]:[m] plus [deltaMin] minutes on the 24-h wall clock. */
    fun addMinutes(h: Int, m: Int, deltaMin: Int): Pair<Int, Int> {
        val r = floorMod(h * 60 + m + deltaMin, 1440)
        return Pair(r / 60, r % 60)
    }
}
