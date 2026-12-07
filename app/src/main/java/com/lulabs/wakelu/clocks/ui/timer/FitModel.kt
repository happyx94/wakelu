package com.lulabs.wakelu.clocks.ui.timer

/*
 * Wakelu 0.4 lane U1: PURE auto-fit maths for the big digits of the Timer and Stopwatch tabs (no android.*; JVM-tested
 * in test/jvm/clocks_ui). The screens measure with Paint.measureText and pass it in as [DigitFit.fit]'s `measure`.
 *
 * Why: at font scale 2.0 a 64 sp countdown is 128 dp of glyph height, and "99:59:59" at that size is far wider than a
 * 393 dp HyperOS screen. The digits keep their font-scaled size while it fits and shrink to the width otherwise, so
 * nothing is ever clipped or ellipsized. They are fitted for a STABLE sample (the widest text the view will show this
 * round / this hour), so the size does not jump while the time counts.
 */
object DigitFit {
    /** Every ASCII digit -> '0'. With tabular figures ("tnum") all digits share one advance, so this "shape" decides
     *  the width: "4:12" and "9:59" fit the same; "10:00" is a different shape. */
    fun shape(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) sb.append(if (c in '0'..'9') '0' else c)
        return sb.toString()
    }

    /** The wider of two samples by length of their shape (a tie keeps [a]); helper for "fit the widest of both". */
    fun wider(a: String, b: String): String = if (shape(b).length > shape(a).length) b else a

    /**
     * The largest text size in [minPx]..[maxPx] (steps of [stepPx] below the linear estimate) at which [measure]
     * (width of the sample at a size) is <= [availPx]. Text width is close to linear in size, so it starts at the
     * linear estimate and steps down until it fits (at most [MAX_STEPS] steps). Returns [maxPx] when that fits;
     * never returns less than [minPx] (the caller then still shows the whole text, it just may touch the edges).
     * Degenerate input (avail <= 0, max <= min) returns min(max, min) floor.
     */
    fun fit(availPx: Float, maxPx: Float, minPx: Float, stepPx: Float = 1f, measure: (Float) -> Float): Float {
        val lo = if (minPx < 1f) 1f else minPx
        if (maxPx <= lo) return if (maxPx < 1f) 1f else maxPx
        if (availPx <= 0f) return lo
        val wMax = measure(maxPx)
        if (wMax <= availPx) return maxPx
        val step = if (stepPx <= 0f) 1f else stepPx
        var s = if (wMax > 0f) Math.floor((maxPx * availPx / wMax).toDouble()).toFloat() else maxPx
        if (s > maxPx) s = maxPx
        // An offset in the width (side bearings, a sign) can put the estimate below the floor: start the search at
        // the floor then, and still climb (fuzz case FIT/fuzz, run db04-u1-2).
        if (s < lo) s = lo
        var guard = 0
        while (s > lo && measure(s) > availPx && guard < MAX_STEPS) { s -= step; guard++ }
        if (s < lo) s = lo
        if (measure(s) > availPx) return s
        // The estimate can land low when width is not exactly proportional (hinting, side bearings): climb back up
        // while the next step still fits, so the result is the largest fitting size on the step grid.
        guard = 0
        while (s + step < maxPx && measure(s + step) <= availPx && guard < MAX_STEPS) { s += step; guard++ }
        return s
    }

    /** Upper bound for a font-scaled size: [spPx] (the sp size in px at the current font scale) capped at [capPx]
     *  (a dp cap so 2.0 does not make one row taller than the screen). */
    fun capped(spPx: Float, capPx: Float): Float = if (capPx > 0f && spPx > capPx) capPx else spPx

    const val MAX_STEPS = 400

    /**
     * A row whose width is linear in its text size (width = a * size + [fixedPx], e.g. the h:m:s wheels: digits and
     * colons scale, the side paddings do not), measured [desiredPx] wide at [curPx]: the largest size that fits
     * [availPx], never above [curPx] and never below [minPx] (half a px of slack against rounding).
     */
    fun shrinkLinear(desiredPx: Float, fixedPx: Float, availPx: Float, curPx: Float, minPx: Float): Float {
        if (curPx <= 0f || desiredPx <= availPx) return curPx
        val scaled = desiredPx - fixedPx
        if (scaled <= 0f) return curPx
        val room = availPx - fixedPx
        if (room <= 0f) return minOf(minPx, curPx)
        return (curPx * room / scaled - 0.5f).coerceAtMost(curPx).coerceAtLeast(minOf(minPx, curPx))
    }

    /** The sample a timer's countdown is fitted for: the shape of its round length (what it shows when it starts;
     *  the remaining time only gets shorter), or the shape of the overtime text while ringing. */
    fun timerSample(roundText: String, ringingText: String?): String = shape(ringingText ?: roundText)

    /** The sample for the stopwatch: "00:00.00" below an hour, then the shape of the current text (h grows). */
    fun stopwatchSample(text: String): String = wider("00:00.00", shape(text)).let { shape(it) }
}
