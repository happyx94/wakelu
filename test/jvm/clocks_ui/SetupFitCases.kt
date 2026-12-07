package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.ui.timer.FitWhy
import com.lulabs.wakelu.clocks.ui.timer.KeypadLimits
import com.lulabs.wakelu.clocks.ui.timer.KeypadMetrics
import com.lulabs.wakelu.clocks.ui.timer.KeypadSize
import com.lulabs.wakelu.clocks.ui.timer.SetupFit
import com.lulabs.wakelu.clocks.ui.timer.SetupFrame
import com.lulabs.wakelu.clocks.ui.timer.SetupPlan
import java.io.File
import java.util.Random

/*
 * Fix wave 3b (lane F10, QA04b-5): SetupFit — the Timer setup's input must sit between the header and the floating
 * Cancel / Start dock right after it opens (font 1.0 / 1.3 / 2.0 x 360x640 dp and 393x870 dp x wheel / keypad).
 *
 * [Lay] rebuilds the setup screen's geometry in px from the real layout constants (file:line = the pre-fix4 copies in
 * the internal notes, i.e. the F8 sources, plus base / lane-t files):
 *   Ui.dp = (v * density + 0.5).toInt()                                      base ui/kit/Ui.kt:42
 *   toolbar barH 56 dp; expandedH = max(insetTop+barH+150 dp, 0.39 h) if portrait && h >= 560 dp, else insetTop+barH;
 *     collapseRange = expandedH - insetTop - barH                            base ui/kit/CollapsingScreen.kt:60,160,167-168
 *   content.minimumHeight = h - insetTop - barH - tabs.height - 24 dp; scroll paddingBottom = tabs.height + 24 dp
 *                                                                            CollapsingScreen.kt:185-189 (+ lane t tabs-pad)
 *   entry card: cardLp(4) top margin; entryTop padding-top 4 dp + 48 dp toggle; frame margin-bottom 20 dp
 *                                                                            TimerActivity.kt:126-142
 *   digits numPx = max(30 dp, min(min(50 sp, 68 dp), 0.11 h))                 timer/TimerViews.kt:187-195
 *   wheel: rowPx = num * 1.32, 3 rows, h = (rowPx * 3).toInt() (WheelView.onMeasure) + a 14 sp unit label
 *                                                                            TimerViews.kt:240,268-275; base ui/edit/WheelView.kt:133
 *   keypad: field num px (includeFontPadding off) + 14 sp unit label; grid margin-top 12 dp; 4 rows; keys 60 dp
 *     (48 dp if h < 480 dp) with 4 dp margins                                TimerViews.kt:327-350,381
 *   dock: row padding 8 dp v; Start = Ui.primaryButton 16 sp, padding 12 dp v, minHeight 52 dp (Cancel = tonal 15 sp,
 *     10 dp, 48 dp: never taller)                                            TimerActivity.kt:185-191; base Ui.kt:188-207
 *   tab bar: hair max(1, dp 0.75) + 2 dp + slot + 2 dp; slot = max(64 dp, 6+32+4 dp + label + 6 dp); label 12 sp, 1 line
 *     at font 1.0 and (upper bound) 2 lines above it                         lane t clocks/ui/TabBar.kt:55,73,181-201
 *   text line heights (Roboto): includeFontPadding on = floor(1.327 px) + 2, off = ceil(1.172 px)
 * Font scale: 1.0 / 1.3 linear (Android 12/13 exactly; minSdk 31), 2.0 = Android 14+'s non-linear table (it matches
 * QA run 2's font-2.0 dumps: 50 sp -> 111.4 px, 14 sp -> 26 dp at density 2). Tab-bar labels and the digit width fit are
 * taken at their upper bound (2-line labels, no width shrink): taller parts = a harder fit.
 * The estimator is cross-checked against QA run 2's px dumps (the internal notes, 22, 92; 720x1280 px @2.0).
 *
 * CLOCKS_UI_PREFIX_STANDIN=1 (environment): the matrix judges the PRE-FIX behaviour instead (setup always at scrollY 0,
 * the natural keypad) -> the cases the bug report names fail (pre-fix evidence run).
 */
object SetupFitCases {
    private val standIn = System.getenv("CLOCKS_UI_PREFIX_STANDIN") == "1"

    private val A14_FROM = floatArrayOf(8f, 10f, 12f, 14f, 18f, 20f, 24f, 30f, 100f)
    private val A14_TO_200 = floatArrayOf(16f, 20f, 24f, 26f, 30f, 34f, 36f, 38f, 100f)

    /** sp -> dp at [scale]; [a14] = Android 14+'s non-linear curve (only the 2.0 table is used here). */
    fun spToDp(sp: Float, scale: Float, a14: Boolean): Float {
        if (!a14 || scale != 2f) return sp * scale
        if (sp >= A14_FROM.last()) return sp * A14_TO_200.last() / A14_FROM.last()
        for (i in 0 until A14_FROM.size - 1) {
            if (sp >= A14_FROM[i] && sp <= A14_FROM[i + 1]) {
                return A14_TO_200[i] + (sp - A14_FROM[i]) * (A14_TO_200[i + 1] - A14_TO_200[i]) / (A14_FROM[i + 1] - A14_FROM[i])
            }
        }
        return sp * scale
    }

    /** The setup screen's geometry at one size / font / inset combination (px; column coordinates for the content). */
    class Lay(val name: String, val wDp: Int, val hDp: Int, val d: Float, val scale: Float, val a14: Boolean,
              itDp: Int, ibDp: Int, val labelLines: Int = if (scale <= 1f) 1 else 2) {
        val h: Int = (hDp * d).toInt()
        fun dp(v: Float): Int = (v * d + 0.5f).toInt()
        fun dp(v: Int): Int = dp(v.toFloat())
        fun dpF(v: Float): Float = v * d
        fun sp(v: Float): Float = spToDp(v, scale, a14) * d
        fun lineP(px: Float): Int = Math.floor((1.327f * px).toDouble()).toInt() + 2
        fun lineN(px: Float): Int = Math.ceil((1.172f * px).toDouble()).toInt()
        val insetTop: Int = dp(itDp)
        val insetBottom: Int = dp(ibDp)
        val barH: Int get() = dp(56)
        val expandable: Boolean get() = hDp >= 560
        val expandedH: Int get() = if (expandable) Math.max(insetTop + barH + dp(150), (h * 0.39f).toInt()) else insetTop + barH
        val num: Float get() = Math.max(dpF(30f), Math.min(Math.min(sp(50f), dpF(68f)), h * 0.11f))
        val unitH: Int get() = lineP(sp(14f))
        val dockH: Int get() {
            val start = Math.max(dp(52), lineP(sp(16f)) + 2 * dp(12))
            val cancel = Math.max(dp(48), lineP(sp(15f)) + 2 * dp(10))
            return Math.max(start, cancel) + 2 * dp(8)
        }
        val tabBarH: Int get() {
            val l = sp(12f)
            val label = if (labelLines == 1) lineP(l) else Math.ceil((2 * 1.172f * l + 0.155f * l).toDouble()).toInt()
            val slot = Math.max(dp(64), dp(6) + dp(32) + dp(4) + label + dp(6))
            return Math.max(1, dp(0.75f)) + dp(2) + slot + dp(2)
        }
        val toggleTop: Int get() = expandedH + dp(4) + dp(4)
        val inputTop: Int get() = toggleTop + dp(48)
        val wheelH: Int get() = (num * 1.32f * 3.0f).toInt() + unitH
        val keyNatural: Int get() = dp(if (hDp < 480) 48 else 60)

        fun keypadMetrics(): KeypadMetrics {
            val field = lineN(num)
            return KeypadMetrics(field + unitH, field, num, 0, dp(12), keyNatural, dp(4), 4)
        }
        fun keypadLimits(): KeypadLimits =
            KeypadLimits(keyNatural, Math.min(keyNatural, dp(48)), dp(4), dp(2), dp(12), dp(4), dpF(30f))
        /** The keypad's input box (display top .. last key bottom) at a size, from the layout rules. */
        fun keypadBoxH(s: KeypadSize): Int = lineN(s.numPx) + unitH + s.gridTopPx + 4 * (s.keyPx + 2 * s.marginPx) - s.marginPx

        fun frame(inputPanelH: Int, dock: Boolean = true, tabs: Boolean = true): SetupFrame {
            val dk = if (dock) dockH else 0
            val tb = if (tabs) tabBarH else 0
            val tabsH = dk + tb + insetBottom
            val pad = tabsH + dp(24)
            // lower bound for the content: the entry card + the 12 dp spacer (presets / options left out)
            val content = dp(4) + dp(4) + dp(48) + inputPanelH + dp(20) + dp(12)
            val contentMin = Math.max(0, h - insetTop - barH - tabsH - dp(24))
            return SetupFrame(h, insetTop, insetBottom, barH, expandedH, dk, tb, pad, expandedH + Math.max(content, contentMin), dp(8))
        }
    }

    /** One matrix result: the input box, the frame it was judged in, the plan, the keypad size (keypad mode). */
    class Fit(val lay: Lay, val wheel: Boolean, val frame: SetupFrame, val top: Int, val bottom: Int, val plan: SetupPlan, val size: KeypadSize?,
              val predictedH: Int)

    /** The fixed behaviour: keypad sized by the model, then the plan. */
    fun fitNow(l: Lay, wheel: Boolean): Fit {
        if (wheel) {
            val f = l.frame(l.wheelH)
            val top = l.inputTop
            return Fit(l, true, f, top, top + l.wheelH, SetupFit.plan(f, top, top + l.wheelH, l.toggleTop, 0), null, l.wheelH)
        }
        val m = l.keypadMetrics()
        val natural = KeypadSize(m.keyPx, m.marginPx, m.gridTopPx, m.numPx, true, true, "natural")
        val f0 = l.frame(l.keypadBoxH(natural) + m.marginPx)
        val size = SetupFit.keypadSize(m, l.keypadLimits(), f0.room, f0.room - (l.inputTop - l.toggleTop))
        val boxH = l.keypadBoxH(size)
        val f = l.frame(boxH + size.marginPx)
        val top = l.inputTop
        return Fit(l, false, f, top, top + boxH, SetupFit.plan(f, top, top + boxH, l.toggleTop, 0), size,
            SetupFit.keypadH(m, size.keyPx, size.marginPx, size.gridTopPx, size.numPx))
    }

    /** The pre-fix behaviour: natural keypad, scrollTo(0, 0), nothing else (TimerActivity.kt:257/466 before F10). */
    fun fitPre(l: Lay, wheel: Boolean): Fit {
        val m = l.keypadMetrics()
        val boxH = if (wheel) l.wheelH else l.keypadBoxH(KeypadSize(m.keyPx, m.marginPx, m.gridTopPx, m.numPx, true, true, "natural"))
        val f = l.frame(if (wheel) boxH else boxH + m.marginPx)
        val top = l.inputTop
        val ok = f.visible(top, top + boxH, 0)
        return Fit(l, wheel, f, top, top + boxH, SetupPlan(0, false, ok, f.visible(l.toggleTop, top + boxH, 0), FitWhy.FITS_OPEN), null, boxH)
    }

    private fun desc(x: Fit): String {
        val f = x.frame; val y = x.plan.scrollY
        return "${x.lay.name} ${if (x.wheel) "wheel" else "keypad"}: y=$y (${x.plan.why}) range=${f.collapseRange} max=${f.maxScroll} " +
            "input ${x.top - y}..${x.bottom - y} on screen, header bottom ${f.headerBottom(y)}, dock top ${f.floatTop} (gap ${f.gap})" +
            (x.size?.let { " keys ${it.keyPx} gaps ${it.marginPx}/${it.gridTopPx} digits ${"%.1f".format(it.numPx)} ${it.level}" } ?: "")
    }

    val SCREENS: List<(Float, Boolean) -> Lay> = listOf(
        // QA's emulator: 720x1280 px @2.0, status bar 128 px, gesture nav 48 px (the internal notes e1-e3)
        { s, a -> Lay("360x640 qa fs$s", 360, 640, 2f, s, a, 64, 24) },
        { s, a -> Lay("360x640 3-button fs$s", 360, 640, 2f, s, a, 24, 48) },
        { s, a -> Lay("360x640 no-insets fs$s", 360, 640, 2f, s, a, 0, 0) },
        // A common 393x870 dp @2.75 phone class; insets assumed 40 dp status + 24 dp gesture nav
        { s, a -> Lay("393x870 hyperos fs$s", 393, 870, 2.75f, s, a, 40, 24) },
        { s, a -> Lay("393x870 3-button fs$s", 393, 870, 2.75f, s, a, 24, 48) },
        { s, a -> Lay("393x870 no-insets fs$s", 393, 870, 2.75f, s, a, 0, 0) },
    )
    private val FONTS = listOf(1.0f to false, 1.3f to false, 2.0f to true)

    fun run(root: File) {
        crossCheck()
        matrix()
        edges()
        fuzz()
        wiring(root)
    }

    /** The estimator against QA run 2's measured px (360x640 dp @2.0, insets 128 / 48 px). */
    private fun crossCheck() {
        val l1 = Lay("qa fs1", 360, 640, 2f, 1f, false, 64, 24)
        val l2 = Lay("qa fs2", 360, 640, 2f, 2f, true, 64, 24)
        fun near(name: String, est: Int, meas: Int, tol: Int = 2) = R.check("xcheck $name est $est ~ QA $meas", Math.abs(est - meas) <= tol) { "est $est meas $meas" }
        val y1 = l1.expandedH - l1.insetTop - l1.barH
        near("expandedH (card top 548 - 8)", l1.expandedH, 540, 0)
        near("toggle top at y=range (ev/21:31)", l1.toggleTop - y1, 256, 0)
        near("wheel top (ev/21:32)", l1.inputTop - y1, 352, 0)
        near("wheel rows fs1 (ev/21:32 h 396)", (l1.num * 1.32f * 3f).toInt(), 396, 0)
        near("unit label fs1 (ev/21:33 h 38)", l1.unitH, 38)
        near("dock fs1 (Start ev/21:49 974..1078 + 2x8 dp)", l1.dockH, 136, 0)
        val m1 = l1.keypadMetrics()
        near("keypad display fs1 (ev/22:32 h 155)", m1.displayH, 155)
        near("keypad field fs1 (ev/22:33 h 117)", m1.fieldH, 117, 1)
        near("first key top fs1 (ev/22:41)", l1.inputTop - y1 + m1.displayH + m1.gridTopPx + m1.marginPx, 539)
        near("last key bottom fs1 (ev/22:50 947+120)", l1.inputTop - y1 + SetupFit.keypadH(m1), 1067)
        near("wheel rows fs2 (ev/92:33 h 441)", (l2.num * 1.32f * 3f).toInt(), 441, 0)
        near("unit label fs2 (ev/92:34 h 70)", l2.unitH, 70)
        near("dock fs2 (Start ev/92:46 880..1004 + 2x8 dp)", l2.dockH, 156, 0)
        // tab bar: the estimate may only be TALLER (= harder fit), by at most 16 px; QA: 1094..1232 / 1020..1232
        R.check("xcheck tab bar fs1 est ${l1.tabBarH} >= QA 138, <= +16", l1.tabBarH in 138..154)
        R.check("xcheck tab bar fs2 est ${l2.tabBarH} >= QA 212, <= +16 (2-line labels, ev/92:47 slots 202 px)", l2.tabBarH in 212..228)
        R.check("xcheck the QA bug is reproduced: keypad last row 1067 under dock top 958 at y=range (ev/22:50)",
            l1.inputTop - y1 + SetupFit.keypadH(m1) > l1.h - l1.insetBottom - l1.tabBarH - l1.dockH)
    }

    private fun matrix() {
        var n = 0
        for (scr in SCREENS) for ((s, a) in FONTS) for (wheel in listOf(true, false)) {
            val l = scr(s, a)
            val x = if (standIn) fitPre(l, wheel) else fitNow(l, wheel)
            val f = x.frame; val p = x.plan; val y = p.scrollY
            val tag = "${l.name} ${if (wheel) "wheel" else "keypad"}"
            n++
            R.check("matrix $tag: input fully between header bottom and dock top - 8 dp", p.fits && f.visible(x.top, x.bottom, y)) { desc(x) }
            R.check("matrix $tag: scrollY in [0, maxScroll]", y >= 0 && y <= f.maxScroll) { desc(x) }
            R.check("matrix $tag: resting scrollY (0 or >= collapse range)", y == 0 || y >= f.collapseRange) { desc(x) }
            if (wheel) {
                // the selected row + both neighbours = the 3 wheel rows (WheelPanel top .. rows' bottom)
                val rowsBottom = x.top + (l.num * 1.32f * 3f).toInt()
                R.check("matrix $tag: 3 wheel rows visible", f.visible(x.top, rowsBottom, y)) { desc(x) }
            }
            if (!standIn && p.why == FitWhy.SCROLLED) R.check("matrix $tag: least scroll (y-1 hides it)", !f.visible(x.top, x.bottom, y - 1)) { desc(x) }
            x.size?.let { z ->
                val lim = l.keypadLimits()
                R.check("matrix $tag: keypad size within limits", z.fits && z.keyPx in lim.keyMin..lim.keyMax && z.marginPx >= lim.marginMin &&
                    z.gridTopPx >= lim.gridTopMin && z.numPx >= lim.numMin - 0.01f) { desc(x) }
                R.check("matrix $tag: model height >= laid-out height (never under-predicts)", x.predictedH >= x.bottom - x.top) { "pred ${x.predictedH} box ${x.bottom - x.top}" }
                if (l.wDp == 393) R.eq("matrix $tag: no keypad shrink on 393x870", z.level, "natural")
            }
        }
        R.eq("matrix size (6 screens x 3 fonts x 2 modes)", n, 36)
        if (standIn) return
        // pinned outcomes
        val hyperos1 = fitNow(SCREENS[3](1f, false), true)
        R.eq("pin 393x870 fs1.0 wheel already fits: page untouched", hyperos1.plan.why, FitWhy.FITS_OPEN)
        val qa1w = fitNow(SCREENS[0](1f, false), true)
        R.eq("pin 360x640 fs1.0 wheel: header collapsed, no more", qa1w.plan.why, FitWhy.COLLAPSED)
        R.check("pin 360x640 fs1.0 wheel keeps the toggle in view", qa1w.plan.toggleShown) { desc(qa1w) }
        val qa1k = fitNow(SCREENS[0](1f, false), false)
        R.check("pin 360x640 fs1.0 keypad keeps the toggle via smaller keys/gaps", qa1k.plan.toggleShown && qa1k.size?.keepsToggle == true) { desc(qa1k) }
        val qa2k = fitNow(SCREENS[0](2f, true), false)
        R.eq("pin 360x640 fs2.0 keypad needs the digit step", qa2k.size?.level, "digits")
        val hyperos2w = fitNow(SCREENS[3](2f, true), true)
        R.check("pin 393x870 fs2.0 wheel: collapsed and fits", hyperos2w.plan.collapsed && hyperos2w.plan.fits) { desc(hyperos2w) }

        // the pre-fix stand-in (scrollY 0, natural keypad) fails exactly where QA saw it: every 360x640 case and fs2.0
        for ((si, fonts) in listOf(0 to FONTS, 3 to listOf(2.0f to true))) for ((s, a) in fonts) for (wheel in listOf(true, false)) {
            val pre = fitPre(SCREENS[si](s, a), wheel)
            R.check("pre-fix stand-in hides the input: ${pre.lay.name} ${if (wheel) "wheel" else "keypad"}", !pre.plan.fits) { desc(pre) }
        }
    }

    private fun edges() {
        val l = Lay("360x640 qa fs1", 360, 640, 2f, 1f, false, 64, 24)
        // input taller than the room: its top goes right under the pinned toolbar, flagged
        kotlin.run {
            val f = l.frame(2000)
            val top = l.inputTop
            val p = SetupFit.plan(f, top, top + f.room + 50, l.toggleTop)
            R.eq("edge too tall: why", p.why, FitWhy.TOO_TALL)
            R.check("edge too tall: fits = false (said so)", !p.fits)
            R.eq("edge too tall: input top = header bottom on screen", top - p.scrollY, f.headerBottom(p.scrollY))
            R.check("edge too tall: y within [0, maxScroll]", p.scrollY in 0..f.maxScroll)
        }
        // keypad that can't fit at all: minimum sizes, flagged
        kotlin.run {
            val m = l.keypadMetrics()
            val z = SetupFit.keypadSize(m, l.keypadLimits(), 300, 200)
            R.check("edge keypad too tall: fits=false, min sizes", !z.fits && z.level == "too_tall" && z.keyPx == l.dp(48) && z.marginPx == l.dp(2))
        }
        // dock hidden: the tab bar top is the limit; never more scroll than with the dock
        kotlin.run {
            val top = l.inputTop; val b = top + l.wheelH
            val withDock = SetupFit.plan(l.frame(l.wheelH), top, b, l.toggleTop)
            val f = l.frame(l.wheelH, dock = false)
            val p = SetupFit.plan(f, top, b, l.toggleTop)
            R.eq("edge dock hidden: dockH 0", f.dockH, 0)
            R.check("edge dock hidden: fits above the tab bar", p.fits && f.visible(top, b, p.scrollY) && f.floatTop == f.viewportH - f.insetBottom - f.tabBarH)
            R.check("edge dock hidden: scroll <= with dock", p.scrollY <= withDock.scrollY)
        }
        // zero insets, no dock, no tab bar: the screen bottom is the limit
        kotlin.run {
            val z = Lay("393 none", 393, 870, 2.75f, 2f, true, 0, 0)
            val f = z.frame(z.wheelH, dock = false, tabs = false)
            val top = z.inputTop
            val p = SetupFit.plan(f, top, top + z.wheelH, z.toggleTop)
            R.check("edge zero insets + nothing floating: floatTop = viewport", f.floatTop == f.viewportH && f.pinnedBottom == f.barH)
            R.check("edge zero insets + nothing floating: fits", p.fits && f.visible(top, top + z.wheelH, p.scrollY))
        }
        // not expandable (landscape-like 640x360 dp): no collapse range, any resting y; fits or top-aligned
        kotlin.run {
            val w = Lay("640x360", 640, 360, 2f, 1f, false, 24, 0)
            val f = w.frame(w.wheelH)
            val top = w.inputTop
            val p = SetupFit.plan(f, top, top + w.wheelH, w.toggleTop)
            R.eq("edge not expandable: collapse range 0", f.collapseRange, 0)
            R.check("edge not expandable: fits, or flagged with the top under the toolbar",
                (p.fits && f.visible(top, top + w.wheelH, p.scrollY)) || (!p.fits && top - p.scrollY == f.pinnedBottom)) { "y=${p.scrollY} ${p.why} room ${f.room} wheel ${w.wheelH}" }
        }
        // a page the user already has right: kept; a scroll in the snap band is never kept
        kotlin.run {
            val f = l.frame(l.wheelH)
            val top = l.inputTop; val b = top + l.wheelH
            val keep = SetupFit.plan(f, top, b, l.toggleTop, f.collapseRange)
            R.eq("edge current scroll already shows it: kept", keep.why, FitWhy.KEPT)
            R.eq("edge kept: same y", keep.scrollY, f.collapseRange)
            val band = SetupFit.plan(f, top, b, l.toggleTop, f.collapseRange / 3)
            R.check("edge snap band (0 < y < range) is replaced by a resting y", band.scrollY == 0 || band.scrollY >= f.collapseRange)
        }
        // nothing laid out yet
        kotlin.run {
            val p = SetupFit.plan(SetupFrame(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, 0, 0, 7)
            R.check("edge no layout: NO_LAYOUT, scroll left as it was", p.why == FitWhy.NO_LAYOUT && p.scrollY == 7 && !p.fits)
        }
        // a short scroll range: the plan never asks for more than ScrollView can do
        kotlin.run {
            val f0 = l.frame(l.wheelH)
            val f = f0.copy(columnH = f0.viewportH - f0.scrollPadBottom + f0.collapseRange)   // max = range only
            val top = l.inputTop
            val p = SetupFit.plan(f, top, top + f.room + 10, l.toggleTop)
            R.check("edge clamp: y <= maxScroll (${f.maxScroll})", p.scrollY <= f.maxScroll && !p.fits)
        }
        // the "up to 99:59:59" note makes the keypad taller; on 393x870 it still fits without shrinking
        kotlin.run {
            val z = Lay("393 note", 393, 870, 2.75f, 2f, true, 40, 24)
            val m = z.keypadMetrics().copy(noteH = z.lineP(z.sp(14f)) + z.dp(4))
            val box = SetupFit.keypadH(m)
            val f = z.frame(box + m.marginPx)
            val size = SetupFit.keypadSize(m, z.keypadLimits(), f.room, f.room - z.dp(48))
            val p = SetupFit.plan(f, z.inputTop, z.inputTop + box, z.toggleTop)
            R.check("edge keypad with the max note (393 fs2.0): natural size, fits", size.level == "natural" && p.fits) { "${size.level} ${p.why}" }
        }
        // field prediction for smaller digits: never below the real line height
        kotlin.run {
            val m = l.keypadMetrics()
            var bad = 0
            var n = l.dpF(30f)
            while (n <= m.numPx) { if (SetupFit.fieldFor(m, n) < l.lineN(n)) bad++; n += 0.5f }
            R.eq("edge fieldFor never under-predicts a smaller digit line", bad, 0)
        }
    }

    /** Random frames (fixed seed): the plan's promises hold everywhere; a bigger room never gives smaller keys. */
    private fun fuzz() {
        val rnd = Random(4104L)
        var range = 0; var resting = 0; var fitsBad = 0; var tallBad = 0; var keepBad = 0; var total = 0
        for (i in 0 until 4000) {
            val d = 1.5f + rnd.nextInt(6) * 0.25f
            val hDp = 480 + rnd.nextInt(500)
            val l = Lay("fz$i", 320 + rnd.nextInt(120), hDp, d, 1f + rnd.nextInt(11) * 0.1f, false, rnd.nextInt(60), rnd.nextInt(49))
            val inputH = l.dp(120 + rnd.nextInt(500))
            val f = l.frame(inputH, dock = rnd.nextInt(5) != 0, tabs = rnd.nextInt(7) != 0)
            val top = l.inputTop
            val cur = if (rnd.nextBoolean()) 0 else rnd.nextInt(f.maxScroll + 1)
            val p = SetupFit.plan(f, top, top + inputH, l.toggleTop, cur)
            total++
            if (p.scrollY < 0 || p.scrollY > f.maxScroll) range++
            if (!(p.scrollY == 0 || p.scrollY >= f.collapseRange || p.why == FitWhy.KEPT && p.scrollY == cur)) resting++
            if (p.fits && !f.visible(top, top + inputH, p.scrollY)) fitsBad++
            if (!p.fits && p.why == FitWhy.TOO_TALL && p.scrollY < f.maxScroll && top - p.scrollY != f.pinnedBottom) tallBad++
            if (p.why == FitWhy.KEPT && p.scrollY != cur) keepBad++
        }
        R.eq("fuzz $total plans: y within [0, maxScroll]", range, 0)
        R.eq("fuzz: resting y (0, >= range, or the user's kept y)", resting, 0)
        R.eq("fuzz: fits => visible", fitsBad, 0)
        R.eq("fuzz: TOO_TALL => top under the toolbar (unless clamped)", tallBad, 0)
        R.eq("fuzz: KEPT keeps the current y", keepBad, 0)
        var mono = 0; var limBad = 0; var predBad = 0
        for (i in 0 until 1500) {
            val l = Lay("kz$i", 360, 600 + rnd.nextInt(300), 2f + rnd.nextInt(4) * 0.25f, 1f + rnd.nextInt(11) * 0.1f, false, 24, 24)
            val m = l.keypadMetrics(); val lim = l.keypadLimits()
            val room = l.dp(250 + rnd.nextInt(300))
            val a = SetupFit.keypadSize(m, lim, room, room - l.dp(48))
            val b = SetupFit.keypadSize(m, lim, room + l.dp(20), room + l.dp(20) - l.dp(48))
            if (b.keyPx < a.keyPx && b.level == a.level && b.keepsToggle == a.keepsToggle) mono++
            if (a.keyPx < lim.keyMin || a.keyPx > lim.keyMax || a.marginPx < lim.marginMin || a.gridTopPx < lim.gridTopMin) limBad++
            if (a.fits && SetupFit.keypadH(m, a.keyPx, a.marginPx, a.gridTopPx, a.numPx) > room) predBad++
        }
        R.eq("fuzz keypad: more room never gives smaller keys (same level)", mono, 0)
        R.eq("fuzz keypad: sizes within limits", limBad, 0)
        R.eq("fuzz keypad: fits => predicted height <= room", predBad, 0)
    }

    /** The view side (source checks): TimerActivity measures + applies SetupFit; KeypadPanel takes the size. */
    private fun wiring(root: File) {
        val ui = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val act = File(ui, "TimerActivity.kt")
        val views = File(ui, "timer/TimerViews.kt")
        R.check("wiring files present", act.isFile && views.isFile)
        if (!act.isFile || !views.isFile) return
        val a = act.readText()
        R.check("wiring TimerActivity asks SetupFit.plan", a.contains("SetupFit.plan("))
        R.check("wiring TimerActivity sizes the keypad with SetupFit.keypadSize", a.contains("SetupFit.keypadSize("))
        R.check("wiring fit runs after layout (OnPreDrawListener)", a.contains("addOnPreDrawListener(fitDraw)") && a.contains("removeOnPreDrawListener(fitDraw)"))
        R.check("wiring armed when setup opens", a.contains("if (setupShown && !wasSetup) armFit()"))
        R.check("wiring armed on a wheel <-> keypad switch", a.contains("if (modeChanged && setupShown) armFit()"))
        R.check("wiring armed on a window change", Regex("keypad\\.applySize\\(\\)\\s*\\n\\s*armFit\\(\\)").containsMatchIn(a))
        R.check("wiring a user drag cancels a pending fit", a.contains("fitTouched = true") && a.contains("fitTouched ||"))
        R.check("wiring uses the real tab bar height", a.contains("s.tabs.height - insetBottom - dockH"))
        val v = views.readText()
        val kp = v.indexOf("class KeypadPanel")
        val initAt = v.indexOf("init {", kp)
        val numAt = v.indexOf("private var numPx = 0f", kp)
        R.check("wiring KeypadPanel.numPx declared above init (no re-zero after applySize)", kp >= 0 && numAt in (kp + 1) until initAt) { "class $kp numPx $numAt init $initAt" }
        R.check("wiring KeypadPanel.applyFit / metrics / limits", v.contains("fun applyFit(s: KeypadSize)") && v.contains("fun metrics(): KeypadMetrics") && v.contains("fun limits(): KeypadLimits"))
    }
}
