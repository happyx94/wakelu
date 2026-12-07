package com.lulabs.wakelu.clocks.ui.timer

/*
 * Wakelu 0.4 lane U1, fix wave 3b (F10, QA04b-5): PURE fit of the Timer setup's input above the floating dock — no
 * android.*, JVM-tested in test/jvm/clocks_ui (SetupFitCases.kt). TimerActivity only measures the laid-out screen,
 * asks this model, and applies the answer once per open (CollapsingScreen offers no "collapse" call: the large header
 * collapses by scrolling, and HeaderScrollView snaps any resting 0 < scrollY < collapseRange back to 0 or the range,
 * so a plan only ever rests at 0 or >= collapseRange).
 *
 * Order (coordinator's design): 1. leave the screen alone when the input already fits; 2. collapse the header
 * (scrollY = collapseRange); 3. scroll the least amount more so the input's bottom clears the dock by [SetupFrame.gap]
 * (8 dp). The wheel <-> keypad toggle just above the input is kept in view when it fits too. In keypad mode the keys
 * shrink first (60 -> 48 dp, the touch-target floor SetupSizes.short already uses), then the key / grid gaps
 * (4 -> 2 dp, 12 -> 4 dp), and only for the input alone the display digits (down to SetupSizes' 30 dp floor). An input
 * that still can't fit gets its top (the length display) right under the pinned toolbar: [SetupPlan.fits] = false,
 * [FitWhy.TOO_TALL].
 */

/** Why [SetupFit.plan] picked its scrollY. */
enum class FitWhy { FITS_OPEN, KEPT, COLLAPSED, SCROLLED, TOO_TALL, NO_LAYOUT,
    /** 1.0 FXA (P2-S3): moved on by [SetupFit.reveal] so (part of) what follows the input clears the dock too. */
    REVEALED }

/**
 * The laid-out Timer screen, px. "Column" coordinates = the scroll child of CollapsingScreen: the large header on top
 * (0 until [expandedH]), the content under it; a column y is on screen at y - scrollY.
 */
data class SetupFrame(
    /** CollapsingScreen.root height (the scroll view fills it). */
    val viewportH: Int,
    /** Status bar / cutout: the pinned toolbar sits under it. */
    val insetTop: Int,
    /** Navigation bar (the tab bar box is padded by it). */
    val insetBottom: Int,
    /** The pinned toolbar (CollapsingScreen.barH, 56 dp). */
    val barH: Int,
    /** The large header's height = its bottom at scrollY 0 (insetTop + barH when it is not expandable). */
    val expandedH: Int,
    /** The floating Cancel / Start dock; 0 = hidden. */
    val dockH: Int,
    /** The tab bar under the dock, as laid out (2-line labels at big fonts make it taller); 0 = none. */
    val tabBarH: Int,
    /** The scroll view's bottom padding (tabs height + 24 dp). */
    val scrollPadBottom: Int,
    /** The column's height (header + content), for the scroll range. */
    val columnH: Int,
    /** The clearance wanted between the input's bottom and the dock's top (8 dp). */
    val gap: Int,
) {
    /** Bottom of the pinned toolbar = the header's bottom once collapsed. */
    val pinnedBottom: Int get() = insetTop + barH
    val collapseRange: Int get() = Math.max(0, expandedH - pinnedBottom)
    /** Top of what floats over the bottom of the screen (the dock, else the tab bar, else the nav bar). */
    val floatTop: Int get() = viewportH - insetBottom - tabBarH - dockH
    /** ScrollView's range: column height minus the viewport above the bottom padding. */
    val maxScroll: Int get() = Math.max(0, columnH - (viewportH - scrollPadBottom))
    /** The most height an input can ever get: pinned toolbar bottom .. dock top - gap. */
    val room: Int get() = floatTop - gap - pinnedBottom

    /** The header's bottom on screen at [scrollY] (it shrinks until only the pinned toolbar is left). */
    fun headerBottom(scrollY: Int): Int = Math.max(expandedH - scrollY, pinnedBottom)

    /** Column span [top, bottom) fully between the header's bottom and the dock's top (minus the gap) at [scrollY]. */
    fun visible(top: Int, bottom: Int, scrollY: Int): Boolean =
        top - scrollY >= headerBottom(scrollY) && bottom - scrollY + gap <= floatTop
}

/** What TimerActivity applies: scrollTo(0, [scrollY]). [toggleShown] = the wheel / keypad toggle is in view too. */
data class SetupPlan(val scrollY: Int, val collapsed: Boolean, val fits: Boolean, val toggleShown: Boolean, val why: FitWhy)

/** The keypad's vertical parts as laid out now, px (KeypadPanel.metrics()). */
data class KeypadMetrics(
    /** The "00 : 05 : 00" row: digit fields + unit labels. */
    val displayH: Int,
    /** One digit field's height at [numPx] (includeFontPadding off: ~1.17 x the size). */
    val fieldH: Int,
    val numPx: Float,
    /** The "up to 99:59:59" note incl. its top margin; 0 while hidden. */
    val noteH: Int,
    val gridTopPx: Int,
    val keyPx: Int,
    val marginPx: Int,
    val rows: Int = 4,
)

/** KeypadPanel's size range, px: natural = the max values. */
data class KeypadLimits(
    val keyMax: Int, val keyMin: Int,
    val marginMax: Int, val marginMin: Int,
    val gridTopMax: Int, val gridTopMin: Int,
    val numMin: Float,
)

/** The keypad size to apply. [level]: "natural", "keys", "gaps", "digits", "too_tall". */
data class KeypadSize(val keyPx: Int, val marginPx: Int, val gridTopPx: Int, val numPx: Float, val fits: Boolean,
                      val keepsToggle: Boolean, val level: String)

object SetupFit {
    /** Rounding slack for the digit step (a field's height is predicted from the measured ratio, +-1 px). */
    const val DIGIT_SAFETY_PX = 2

    /**
     * Where to scroll so the input [inputTop, inputBottom) (column coordinates; in keypad mode down to the last key's
     * bottom edge) sits between the header and the dock, preferring to show the toggle above it from [toggleTop].
     * [currentY] (the scroll now; 0 right after an open) is kept when it already shows that ([FitWhy.KEPT]).
     */
    fun plan(f: SetupFrame, inputTop: Int, inputBottom: Int, toggleTop: Int = inputTop, currentY: Int = 0): SetupPlan {
        if (f.viewportH <= 0 || inputBottom <= inputTop) return SetupPlan(currentY, false, false, false, FitWhy.NO_LAYOUT)
        val tops = if (toggleTop < inputTop) intArrayOf(toggleTop, inputTop) else intArrayOf(inputTop)
        val resting = currentY == 0 || (currentY >= f.collapseRange && currentY <= f.maxScroll)
        for (top in tops) {
            if (resting && f.visible(top, inputBottom, currentY)) {
                return SetupPlan(currentY, f.collapseRange > 0 && currentY >= f.collapseRange, true,
                    toggleTop - currentY >= f.headerBottom(currentY), if (currentY == 0) FitWhy.FITS_OPEN else FitWhy.KEPT)
            }
            val y = scrollFor(f, top, inputBottom) ?: continue
            val why = when {
                y == 0 -> FitWhy.FITS_OPEN
                f.collapseRange > 0 && y == f.collapseRange -> FitWhy.COLLAPSED
                else -> FitWhy.SCROLLED
            }
            return SetupPlan(y, f.collapseRange > 0 && y >= f.collapseRange, true, toggleTop - y >= f.headerBottom(y), why)
        }
        // taller than the room: its top (the length display / the wheel's first row) right under the pinned toolbar
        val y = Math.min(Math.max(0, inputTop - f.pinnedBottom), f.maxScroll)
        return SetupPlan(y, f.collapseRange > 0 && y >= f.collapseRange, false, toggleTop - y >= f.headerBottom(y), FitWhy.TOO_TALL)
    }

    /**
     * 1.0 FXA (P2-S3, also QB-HyperOS NIT-7 / QB-EMU NIT-1): after [plan] placed the input, also bring what follows it
     * above the floating dock — the preset chips start a timer on one tap, so a chip row peeking out right above
     * Cancel / Start (or hidden under it) made both device lanes start timers by mistake. [targets] = column-coordinate
     * bottoms to try, most wanted first (e.g. the Name row's bottom, the last chip row's, the first chip row's), each
     * shown from [revealTop] (the "Presets" header's top). The first target that ONE resting scroll (0 or
     * >= collapseRange, <= maxScroll) shows together with everything [p] showed — the whole input, plus the toggle when
     * [SetupPlan.toggleShown] — wins: the least such scroll, [FitWhy.REVEALED]. The first target already shows at
     * p.scrollY: [p] unchanged. None fits with the toggle, but the LAST target's row ([peekTop] .. it, the first chip
     * row) peeks out over the dock's top edge at p.scrollY: that row alone is retried keeping only the input — a
     * half-covered chip right above Start is the mis-tap, a toggle scrolled under the toolbar is one swipe away. Still
     * nothing: [p] unchanged (the input always outranks the presets).
     */
    fun reveal(f: SetupFrame, p: SetupPlan, inputTop: Int, inputBottom: Int, toggleTop: Int, revealTop: Int,
               targets: IntArray, peekTop: Int = Int.MAX_VALUE): SetupPlan {
        if (!p.fits || f.viewportH <= 0 || inputBottom <= inputTop) return p
        val keepTop = if (p.toggleShown) Math.min(toggleTop, inputTop) else inputTop
        for (bottom in targets) {
            if (bottom <= revealTop) continue
            if (f.visible(revealTop, bottom, p.scrollY)) return p            // already in view: leave the page alone
            revealAt(f, p, keepTop, inputBottom, toggleTop, revealTop, bottom)?.let { return it }
        }
        val last = targets.lastOrNull() ?: return p
        if (p.toggleShown && peeks(f, peekTop, last, p.scrollY)) {
            revealAt(f, p, inputTop, inputBottom, toggleTop, revealTop, last)?.let { return it }
        }
        return p
    }

    /** Row [top, bottom) is partly on screen right above the dock: its top above the dock's top edge, its bottom not
     *  clear of it (by the gap). */
    fun peeks(f: SetupFrame, top: Int, bottom: Int, scrollY: Int): Boolean =
        top < bottom && top - scrollY < f.floatTop && bottom - scrollY + f.gap > f.floatTop

    /** The least resting scroll >= p.scrollY showing [keepTop, inputBottom) and [revealTop, bottom); null = none. */
    private fun revealAt(f: SetupFrame, p: SetupPlan, keepTop: Int, inputBottom: Int, toggleTop: Int, revealTop: Int,
                         bottom: Int): SetupPlan? {
        var y = Math.max(p.scrollY, bottom + f.gap - f.floatTop)
        if (y in 1 until f.collapseRange) y = f.collapseRange                  // HeaderScrollView only rests at 0 / >= range
        if (y > f.maxScroll) return null
        if (!f.visible(keepTop, inputBottom, y) || !f.visible(revealTop, bottom, y)) return null
        return SetupPlan(y, f.collapseRange > 0 && y >= f.collapseRange, true, toggleTop - y >= f.headerBottom(y), FitWhy.REVEALED)
    }

    /** The least resting scrollY (0, or >= collapseRange) that shows [top, bottom) with the gap; null = none does. */
    private fun scrollFor(f: SetupFrame, top: Int, bottom: Int): Int? {
        val need = bottom + f.gap - f.floatTop
        val y = Math.min(if (need <= 0) 0 else Math.max(need, f.collapseRange), f.maxScroll)
        return if (f.visible(top, bottom, y)) y else null
    }

    /** A digit field's height at [num], from the measured ratio (never taller than measured for a smaller size). */
    fun fieldFor(m: KeypadMetrics, num: Float): Int =
        if (num >= m.numPx || m.numPx <= 0f) m.fieldH else Math.ceil((m.fieldH * num / m.numPx).toDouble()).toInt()

    /** The keypad's input box height for a size: display + note + grid gap + rows x (key + 2 gaps) - the last gap. */
    fun keypadH(m: KeypadMetrics, keyPx: Int, marginPx: Int, gridTopPx: Int, numPx: Float): Int =
        m.displayH - m.fieldH + fieldFor(m, numPx) + m.noteH + gridTopPx + m.rows * (keyPx + 2 * marginPx) - marginPx

    /** The box height as laid out now. */
    fun keypadH(m: KeypadMetrics): Int = keypadH(m, m.keyPx, m.marginPx, m.gridTopPx, m.numPx)

    /**
     * The biggest keypad that fits: first with the toggle above it ([roomWithToggle]; keys then gaps), then the input
     * alone ([room]; keys, gaps, then digits). [m] must be measured at the natural size (the digits only shrink from
     * [KeypadMetrics.numPx]).
     */
    fun keypadSize(m: KeypadMetrics, lim: KeypadLimits, room: Int, roomWithToggle: Int): KeypadSize {
        val num = m.numPx
        for (withToggle in booleanArrayOf(true, false)) {
            val t = if (withToggle) roomWithToggle else room
            largestKey(m, lim, t, lim.marginMax, lim.gridTopMax, num)?.let { k ->
                return KeypadSize(k, lim.marginMax, lim.gridTopMax, num, true, withToggle, if (k < lim.keyMax) "keys" else "natural")
            }
            largestKey(m, lim, t, lim.marginMin, lim.gridTopMin, num)?.let { k ->
                return KeypadSize(k, lim.marginMin, lim.gridTopMin, num, true, withToggle, "gaps")
            }
            if (withToggle) continue
            val over = keypadH(m, lim.keyMin, lim.marginMin, lim.gridTopMin, num) - t
            val fieldMax = m.fieldH - over - DIGIT_SAFETY_PX
            if (m.fieldH > 0 && fieldMax > 0) {
                val n = num * fieldMax / m.fieldH
                if (n >= lim.numMin && keypadH(m, lim.keyMin, lim.marginMin, lim.gridTopMin, n) <= t) {
                    return KeypadSize(lim.keyMin, lim.marginMin, lim.gridTopMin, n, true, false, "digits")
                }
            }
        }
        return KeypadSize(lim.keyMin, lim.marginMin, lim.gridTopMin, Math.min(num, lim.numMin), false, false, "too_tall")
    }

    /** The largest key height in [keyMin, keyMax] whose keypad fits [room]; null = not even keyMin. */
    private fun largestKey(m: KeypadMetrics, lim: KeypadLimits, room: Int, marginPx: Int, gridTopPx: Int, num: Float): Int? {
        if (m.rows <= 0) return null
        val fixed = keypadH(m, 0, marginPx, gridTopPx, num)
        val k = Math.floorDiv(room - fixed, m.rows)
        return if (k >= lim.keyMin) Math.min(k, lim.keyMax) else null
    }
}
