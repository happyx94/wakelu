package com.lulabs.wakelu.clocks.ui.world

import com.lulabs.wakelu.clocks.world.Steps

/*
 * Wakelu 0.4 lane U2: pure geometry + marks of the converter strip (ConverterStrip.kt draws it). PURE KOTLIN.
 * Positions are uniform per STEP (k * stepPx; k = 0 = the exact now under the centre needle), so a drag of one step
 * width moves one 15-minute mark whatever the DST day does; since 1.0 the marks are DRAWN time-linearly (markX). Marks: a tick per step, a taller tick + hour label on home
 * whole hours, the date under home midnight. Hours come from E2's Steps.homeTimeAt (real wall-clock time), so the LA
 * spring-forward day shows 1 AM, 3 AM (no 2 AM) and the fall-back day shows 1 AM twice.
 */
class StripModel(val steps: Steps) {

    /** True when position [k] is a whole home hour (k = 0 only when now is exactly on a mark). */
    fun isHour(k: Int): Boolean {
        if (k < steps.minSteps || k > steps.maxSteps) return false
        if (k == 0 && !steps.onGrid) return false
        val t = steps.homeTimeAt(k)
        return t.minute == 0 && t.second == 0 && t.nano == 0
    }

    /** True when position [k] is home midnight (the strip shows the date there). */
    fun isMidnight(k: Int): Boolean = isHour(k) && steps.homeTimeAt(k).hour == 0

    /** How many hour marks a move from [from] to [to] passes, counting the mark you land on, not the one you leave. */
    fun hoursCrossed(from: Int, to: Int): Int {
        if (from == to) return 0
        val a = steps.clamp(from)
        val b = steps.clamp(to)
        var n = 0
        if (b > a) { for (k in a + 1..b) if (isHour(k)) n++ } else { for (k in b until a) if (isHour(k)) n++ }
        return n
    }

    /** Nearest valid position for a scroll offset of [px] (positive = later) with [stepPx] per step. */
    fun stepAt(px: Float, stepPx: Float): Int {
        if (stepPx <= 0f) return 0
        return steps.clamp(Math.round(px / stepPx))
    }

    /** Scroll offset of position [k]. */
    fun pxOf(k: Int, stepPx: Float): Float = steps.clamp(k) * stepPx

    /** Scroll range in px: [min, max]. */
    fun minPx(stepPx: Float): Float = steps.minSteps * stepPx
    fun maxPx(stepPx: Float): Float = steps.maxSteps * stepPx

    // ---- 1.0 FXA (P2-S1): marks are DRAWN time-linearly. The snap positions stay uniform (k * stepPx, so a drag of
    // one step width still moves one mark), but k = 0 is the exact off-grid now and k = +-1 the grid marks around it,
    // so drawing mark k at k * stepPx made the hour holding now one step (25 %) wider (emulator 120 vs 96 px, HyperOS
    // 169 vs 135 px). Now every mark sits at cx + (its instant - the instant under the needle) / step * stepPx: equal
    // gaps everywhere, and the needle reads true against the labels (now's dot sits at its fractional place).

    private val stepMs: Double get() = steps.stepMin * 60_000.0

    /** The instant under the needle at scroll offset [px]: instantAt(k) at each snap position, linear in between. */
    fun instantAtPx(px: Float, stepPx: Float): Double {
        if (stepPx <= 0f) return steps.nowEpochMs.toDouble()
        val pos = (px / stepPx).toDouble().coerceIn(steps.minSteps.toDouble(), steps.maxSteps.toDouble())
        val k0 = Math.floor(pos).toInt()
        val a = steps.instantAt(k0).toDouble()
        if (k0 >= steps.maxSteps) return a
        val b = steps.instantAt(k0 + 1).toDouble()
        return a + (b - a) * (pos - k0)
    }

    /** Screen x of the mark at position [k] for scroll [offset], needle at [cx]: time-linear (see above). */
    fun markX(k: Int, offset: Float, stepPx: Float, cx: Float): Float =
        xOfInstant(steps.instantAt(k).toDouble(), offset, stepPx, cx)

    /** Screen x of any instant (e.g. now's dot) on the same time-linear ruler. */
    fun xOfInstant(epochMs: Double, offset: Float, stepPx: Float, cx: Float): Float =
        (cx + (epochMs - instantAtPx(offset, stepPx)) / stepMs * stepPx).toFloat()

    /** P2-N7: an hour label centred at [x], [labelPx] wide, is drawn only when it fits inside [0, width] whole (no "1:"). */
    fun labelFits(x: Float, labelPx: Float, width: Float): Boolean = x - labelPx / 2f >= 0f && x + labelPx / 2f <= width

    /** Show an hour label every N hours so labels [labelPx] wide (plus a gap) fit [hourPx] apart: 1, 2, 3, 4, 6 or 12. */
    fun labelEvery(labelPx: Float, hourPx: Float): Int = Companion.labelEvery(labelPx, hourPx)

    /** True when the hour mark at [k] gets a text label for [every]. */
    fun labelled(k: Int, every: Int): Boolean = isHour(k) && steps.homeTimeAt(k).hour % every == 0

    companion object {
        private val EVERY = intArrayOf(1, 2, 3, 4, 6, 12)

        fun labelEvery(labelPx: Float, hourPx: Float): Int {
            if (hourPx <= 0f) return 12
            for (e in EVERY) if (e * hourPx >= labelPx) return e
            return 12
        }
    }
}
