package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.clocks.rt.RingButtonPlan
import com.lulabs.wakelu.clocks.rt.TimerNotifPlanner
import java.io.File

/**
 * Wakelu 1.0 lane FXA: witnesses for the clocks carry-overs fixed in clocks/rt.
 *  - P2-S5 (QB-EMU SHOULD-2): RingButtonPlan, the measured layout of the timer ring buttons. The dp math of the record
 *    (ring_dp_math.py) is re-done here: 360 / 384 / 393 dp x API 34+ non-linear and API 31-33
 *    linear font curves x font 1.0 / 1.15 / 1.3 / 1.5 / 2.0 x EN / zh-TW. Label widths in em: Latin = Liberation Sans
 *    Bold advance widths (Arial metrics, a conservative stand-in for Roboto Bold), CJK = 1 em. On a device the row
 *    measures the real labels with the real paint; this proves the rule, not the font.
 *  - The wiring: TimerRingActivity builds RingButtonRow (no fontScale switch, no baseline-aligned LinearLayout row),
 *    and RingButtonRow measures with Layout.getDesiredWidth and evens the heights per row.
 */
object V10FxaCases {
    // ------------------------------------------------------------------ font metrics + curves (see the record)
    private val EM = mapOf(
        "en" to floatArrayOf(3.195796875f, 3.445828125f, 2.221703125f),            // "+1 min", "Restart", "Stop"
        "zh" to floatArrayOf(1.41796875f + 2f, 4f, 2f),                            // 「+1 分鐘」「重新開始」「停止」
    )
    private val FROM = floatArrayOf(8f, 10f, 12f, 14f, 18f, 20f, 24f, 30f, 100f)
    /** AOSP FontScaleConverterFactory (Android 14+) tables. */
    private val TABLES = mapOf(
        1.15f to floatArrayOf(9.2f, 11.5f, 13.8f, 16.4f, 19.8f, 21.8f, 25.2f, 30f, 100f),
        1.3f to floatArrayOf(10.4f, 13f, 15.6f, 18.8f, 21.6f, 23.6f, 26.4f, 30f, 100f),
        1.5f to floatArrayOf(12f, 15f, 18f, 22f, 24f, 26f, 28f, 30f, 100f),
        1.8f to floatArrayOf(14.4f, 18f, 21.6f, 24.4f, 27.6f, 30.8f, 32.8f, 34.8f, 100f),
        2.0f to floatArrayOf(16f, 20f, 24f, 26f, 30f, 34f, 36f, 38f, 100f),
    )
    val SCALES = floatArrayOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)

    fun nonLinear(sp: Float, scale: Float): Float {
        if (scale <= 1.0f) return sp * scale
        val t = TABLES.getValue(scale)
        for (i in 0 until FROM.size - 1) if (sp >= FROM[i] && sp <= FROM[i + 1]) {
            val f = (sp - FROM[i]) / (FROM[i + 1] - FROM[i]); return t[i] + f * (t[i + 1] - t[i])
        }
        return sp * scale
    }

    private fun dp(v: Int, d: Float): Int = (v * d + 0.5f).toInt()

    class Combo(val screenDp: Int, val density: Float, val linear: Boolean, val scale: Float, val lang: String) {
        val rowPx: Int get() = dp(screenDp, density) - 2 * dp(20, density) - 2 * dp(16, density)
        val gapPx: Int get() = dp(8, density)
        val padPx: Int get() = 2 * dp(10, density)
        val sizeDp: Float get() = if (linear) 17f * scale else nonLinear(17f, scale)
        val labels: FloatArray get() = EM.getValue(lang).let { e -> FloatArray(3) { e[it] * sizeDp * density } }
        override fun toString() = "${screenDp}dp@$density ${if (linear) "API31-33" else "API34+"} font=$scale $lang"
    }

    fun combos(): List<Combo> {
        val out = ArrayList<Combo>()
        for ((w, d) in listOf(360 to 2.0f, 384 to 2.8125f, 393 to 2.75f))
            for (linear in listOf(false, true)) for (s in SCALES) for (lang in listOf("en", "zh")) out += Combo(w, d, linear, s, lang)
        return out
    }

    /** The 0.4 rule: one row below fontScale 1.3, Stop above at >= 1.3. */
    private fun oldMode(c: Combo) = if (c.scale >= 1.3f) RingButtonPlan.Mode.STOP_ABOVE else RingButtonPlan.Mode.ONE_ROW

    var ringCombos = 0; private set
    var ringWraps = 0; private set
    var oldRuleWraps = 0; private set

    // ------------------------------------------------------------------ source helpers (as Fx4Cases)
    private fun root(): File? = System.getProperty("wakelu.root")?.let { File(it) }?.takeIf { File(it, "app/src/main/java").isDirectory }
    private fun file(rel: String): String? {
        val r = root() ?: run { T.fail("no -Dwakelu.root: can't read $rel"); return null }
        val f = File(r, rel)
        if (!f.isFile) { T.fail("missing $rel"); return null }
        return f.readText()
    }
    private fun rt(name: String): String? = file("app/src/main/java/com/lulabs/wakelu/clocks/rt/$name")
    private fun code(s: String?): String? = s?.replace(Regex("(?s)/\\*.*?\\*/"), " ")?.lines()?.joinToString("\n") { l ->
        val i = l.indexOf("//"); if (i >= 0 && l.lastIndexOf('"', i) < 0) l.substring(0, i) else l
    }
    private fun body(text: String?, sig: String): String? {
        if (text == null) return null
        val i = text.indexOf(sig); if (i < 0) return null
        val open = text.indexOf('{', i); if (open < 0) return null
        var depth = 0
        for (k in open until text.length) when (text[k]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return text.substring(open, k + 1) } }
        return null
    }
    private fun need(text: String?, what: String, vararg parts: String) {
        if (text == null) { T.fail("$what: not found"); return }
        for (p in parts) T.check(text.contains(p)) { "$what: missing `$p`" }
    }

    fun run() {
        T.case("v10fxa.ring_buttons_matrix") {
            val all = combos()
            ringCombos = all.size
            ringWraps = 0; oldRuleWraps = 0
            T.eq(all.size, 60, "combos")
            for (c in all) {
                val l = c.labels
                val m = RingButtonPlan.decide(c.rowPx, c.gapPx, c.padPx, l[0], l[1], l[2])
                if (!RingButtonPlan.allFit(m, c.rowPx, c.gapPx, c.padPx, l)) { ringWraps++; T.fail("1.0 rule wraps: $c -> $m") }
                if (!RingButtonPlan.allFit(oldMode(c), c.rowPx, c.gapPx, c.padPx, l)) oldRuleWraps++
                // never a later mode than needed: the earlier mode really didn't fit
                if (m != RingButtonPlan.Mode.ONE_ROW) T.check(!RingButtonPlan.allFit(RingButtonPlan.Mode.ONE_ROW, c.rowPx, c.gapPx, c.padPx, l)) { "needless stacking: $c" }
                if (m == RingButtonPlan.Mode.COLUMN) T.check(!RingButtonPlan.allFit(RingButtonPlan.Mode.STOP_ABOVE, c.rowPx, c.gapPx, c.padPx, l)) { "needless column: $c" }
            }
            T.eq(ringWraps, 0, "1.0 rule: labels that wrap")
            T.check(oldRuleWraps > 0) { "the 0.4 fontScale rule must wrap somewhere (non-vacuous): $oldRuleWraps" }
            fun mode(w: Int, d: Float, s: Float, lang: String, linear: Boolean = false): RingButtonPlan.Mode {
                val c = Combo(w, d, linear, s, lang); val l = c.labels
                return RingButtonPlan.decide(c.rowPx, c.gapPx, c.padPx, l[0], l[1], l[2])
            }
            // the reported case: zh at font 1.0 on the 360 dp (720 px) emulator
            T.eq(mode(360, 2.0f, 1.0f, "zh"), RingButtonPlan.Mode.STOP_ABOVE, "zh 360 dp font 1.0 (QB-EMU SHOULD-2)")
            T.eq(mode(360, 2.0f, 1.0f, "en"), RingButtonPlan.Mode.ONE_ROW, "EN 360 dp font 1.0 keeps one row")
            T.eq(mode(393, 2.75f, 1.0f, "zh"), RingButtonPlan.Mode.ONE_ROW, "zh HyperOS 393 dp font 1.0 one row")
            T.eq(mode(384, 2.8125f, 1.0f, "zh"), RingButtonPlan.Mode.ONE_ROW, "zh Samsung 384 dp font 1.0 one row")
            T.eq(mode(393, 2.75f, 1.15f, "zh"), RingButtonPlan.Mode.STOP_ABOVE, "zh HyperOS font 1.15 stacks (0.4 wrapped)")
            T.eq(mode(384, 2.8125f, 1.15f, "zh"), RingButtonPlan.Mode.STOP_ABOVE, "zh Samsung font 1.15 stacks (0.4 wrapped)")
            T.eq(mode(360, 2.0f, 2.0f, "zh", linear = true), RingButtonPlan.Mode.COLUMN, "zh 360 dp linear 2.0: one per row")
            // calibration with the QB-EMU pixels: the one-row Restart cell is the measured 170 px pill, its text room
            // (130 px) is below four 17sp CJK glyphs at density 2.0 (136 px)
            val cells = RingButtonPlan.cells(RingButtonPlan.Mode.ONE_ROW, Combo(360, 2.0f, false, 1.0f, "zh").rowPx, 16)
            T.eq(cells[1].width, 170, "emulator Restart pill width (measured 170 px)")
            T.check(!RingButtonPlan.fits(4f * 17f * 2.0f, 170, 40)) { "four glyphs don't fit the 0.4 pill" }
        }

        T.case("v10fxa.ring_buttons_cells") {
            var n = 0
            val rnd = java.util.Random(20261110L)
            for (k in 0 until 4000) {
                val row = 100 + rnd.nextInt(1600); val gap = rnd.nextInt(41)
                for (m in RingButtonPlan.Mode.values()) {
                    n++
                    val c = RingButtonPlan.cells(m, row, gap)
                    val key = "$m row=$row gap=$gap $c"
                    T.eq(c.size, 3, "cells $key")
                    T.check(c.all { it.x >= 0 && it.width >= 0 && it.x + it.width <= row && it.row in 0 until RingButtonPlan.rows(m) }) { "inside: $key" }
                    for (r in 0 until RingButtonPlan.rows(m)) {
                        val inRow = c.filter { it.row == r }.sortedBy { it.x }
                        T.check(inRow.isNotEmpty()) { "row $r used: $key" }
                        var x = 0
                        for ((i, cell) in inRow.withIndex()) { T.eq(cell.x, if (i == 0) 0 else x + gap, "gap $key"); x = cell.x + cell.width }
                        T.eq(x, row, "row $r spans the width: $key")
                    }
                    when (m) {
                        RingButtonPlan.Mode.ONE_ROW -> T.check(c[2].width >= c[0].width && c[2].width >= c[1].width && c[2].x > c[1].x && c[1].x > c[0].x) { "one row: +1, Restart, wider Stop: $key" }
                        RingButtonPlan.Mode.STOP_ABOVE -> T.check(c[2].row == 0 && c[0].row == 1 && c[1].row == 1 && Math.abs(c[0].width - c[1].width) <= 1) { "Stop above two halves: $key" }
                        RingButtonPlan.Mode.COLUMN -> T.check(c[2].row == 0 && c[0].row == 1 && c[1].row == 2) { "column Stop, +1, Restart: $key" }
                    }
                }
            }
            T.eq(n, 12000, "geometry checks")
        }

        T.case("v10fxa.ring_buttons_monotonic") {
            val rnd = java.util.Random(7L)
            for (k in 0 until 3000) {
                val row = 300 + rnd.nextInt(1200); val gap = rnd.nextInt(30); val pad = rnd.nextInt(60)
                val l = FloatArray(3) { 20f + rnd.nextFloat() * 500f }
                val m = RingButtonPlan.decide(row, gap, pad, l[0], l[1], l[2])
                // +2 px or more: integer shares can move 1 px between cells when the row grows by exactly 1 px
                val wider = RingButtonPlan.decide(row + 2 + rnd.nextInt(200), gap, pad, l[0], l[1], l[2])
                T.check(wider.ordinal <= m.ordinal) { "a wider row never stacks more: $row ${l.toList()} $m -> $wider" }
                val i = rnd.nextInt(3); val l2 = l.copyOf(); l2[i] += 1f + rnd.nextFloat() * 100f
                val longer = RingButtonPlan.decide(row, gap, pad, l2[0], l2[1], l2[2])
                T.check(longer.ordinal >= m.ordinal) { "a longer label never stacks less: $row ${l.toList()} $m -> $longer" }
            }
            T.check(!RingButtonPlan.fits(Float.NaN, 1000, 0)) { "NaN never fits" }
            T.check(RingButtonPlan.fits(97.2f, 100, 0) && !RingButtonPlan.fits(98.1f, 100, 0)) { "ceil + 2 px slack" }
        }

        // P2-S4 (RV-UX2): the timer ring card sat at the top (y 181..658 of 1280, lower half empty) and the overtime was
        // a fixed 52 sp (alarm ring: 88..112 sp). P2-N4: ASCII "-0:04". Source witnesses (UI-only; dp math in record.md).
        T.case("v10fxa.ring_overtime_layout") {
            val a = code(rt("TimerRingActivity.kt"))
            val create = body(a, "override fun onCreate(")
            need(create, "TimerRingActivity.onCreate", "orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL",
                "isFillViewport = true")
            val blk = body(a, "private fun block(")
            need(blk, "TimerRingActivity.block", "R.dimen.ring_time_max", "R.dimen.ring_time_h", "maxLines = 1",
                "setAutoSizeTextTypeUniformWithConfiguration(lo, maxPx, maxOf(1, dp(2)), TypedValue.COMPLEX_UNIT_PX)",
                "TypedValue.COMPLEX_UNIT_SP, OVERTIME_MIN_SP", "if (compact) it * 2 / 3 else it")
            T.check(blk != null && !blk.contains("setPadding(0, dp(4), 0, dp(8))")) { "the old fixed-size overtime padding is gone" }
            T.check(a != null && a.contains("const val OVERTIME_MIN_SP = 40f")) { "40 sp floor" }
            val ref = body(a, "private fun refresh(")
            need(ref, "TimerRingActivity.refresh", "val compact = d.ringing.size > 1", "list.addView(block(it, compact))")
            val upd = body(a, "private fun updateOvertime(")
            need(upd, "TimerRingActivity.updateOvertime", "v.text = overtimeText(TimerEngine.overtime(c, n))")
            T.check(upd != null && !upd.contains("DurationFormat.overtime(")) { "the tick goes through overtimeText (U+2212)" }
            // overtimeText is an expression body (`= …`, no braces): body() would return the NEXT block (the companion
            // object), so match the whole one-line declaration instead (FXA2, c-rt run 20261110T171636Z-…-d764).
            need(a, "TimerRingActivity.overtimeText",
                "private fun overtimeText(ms: Long): String = DurationFormat.overtime(ms).replaceFirst(\"-\", \"\\u2212\")")
            // the ringing heads-up: a count-down chronometer from the due moment (shows "−00:04", not a bare "00:04")
            val n = code(rt("ClocksNotifs.kt"))
            need(n, "ClocksNotifs ringing", "if (due != null) b.setWhen(due).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)")
            T.check(n != null && !n.contains("setUsesChronometer(true).setChronometerCountDown(false)\n        else b.setShowWhen(false)\n        if (plan.onlyAlertOnce)")) { "old count-up ringing chronometer" }
            // the dimens it reads are the alarm ring's (88 sp, 112 sp on >= 720 dp tall screens; boxes 96 / 120 dp)
            val d0 = file("app/src/main/res/values/dimens_ring.xml"); val d1 = file("app/src/main/res/values-h720dp/dimens_ring.xml")
            need(d0, "values/dimens_ring.xml", "<dimen name=\"ring_time_max\">88sp</dimen>", "<dimen name=\"ring_time_h\">96dp</dimen>")
            need(d1, "values-h720dp/dimens_ring.xml", "<dimen name=\"ring_time_max\">112sp</dimen>", "<dimen name=\"ring_time_h\">120dp</dimen>")
            // the platform throws unless 0 < min < max: the guard keeps min below max for every density / font scale
            for (dens in floatArrayOf(1f, 2f, 2.625f, 2.75f, 3f, 3.5f, 4f)) for (fs in floatArrayOf(0.85f, 1f, 1.3f, 2f)) for (max in floatArrayOf(88f, 112f)) for (compact in booleanArrayOf(false, true)) {
                val maxPx = (max * fs * dens + 0.5f).toInt().let { if (compact) it * 2 / 3 else it }
                val minPx = (40f * fs * dens).toInt()
                val lo = minOf(minPx, maxPx * 3 / 4)
                T.check(lo in 1 until maxPx) { "autosize bounds d=$dens fs=$fs max=$max compact=$compact: $lo / $maxPx" }
            }
        }

        // P2-N1: notification group order — cards soonest-first, the "N more" note last (sort keys, lexicographic)
        T.case("v10fxa.notif_sort_keys") {
            val keys = (0 until TimerNotifPlanner.MAX_CARDS).map { TimerNotifPlanner.cardSortKey(it) }
            T.check(keys == keys.sorted() && keys.distinct().size == keys.size) { "card keys ascending: $keys" }
            T.check(keys.all { it < TimerNotifPlanner.MORE_SORT_KEY }) { "more note after every card: $keys vs ${TimerNotifPlanner.MORE_SORT_KEY}" }
            T.check((0..99).map { TimerNotifPlanner.cardSortKey(it) }.zipWithNext().all { (x, y) -> x < y }) { "0..99 strictly ascending" }
            val n = code(rt("ClocksNotifs.kt"))
            need(n, "ClocksNotifs sort keys", "timerCard(ctx, c, TimerNotifPlanner.cardSortKey(i))", ".setSortKey(sortKey)",
                ".setSortKey(TimerNotifPlanner.MORE_SORT_KEY)", "for ((i, c) in plan.cards.withIndex())")
        }

        T.case("v10fxa.ring_buttons_wiring") {
            val a = code(rt("TimerRingActivity.kt"))
            val blk = body(a, "private fun block(")
            need(blk, "TimerRingActivity.block", "box.addView(RingButtonRow(this, minute, restart, stop, dp(8)),",
                "LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)")
            T.check(a != null && !a.contains("fontScale")) { "no font-scale switch left in TimerRingActivity" }
            T.check(blk != null && !blk.contains("orientation = LinearLayout.HORIZONTAL")) { "no LinearLayout button row (it aligned baselines)" }
            val r = code(rt("RingButtonRow.kt"))
            need(r, "RingButtonRow", "Layout.getDesiredWidth(v.text ?: \"\", v.paint)", "RingButtonPlan.decide(w, gap, pad, labelPx(buttons[0]), labelPx(buttons[1]), labelPx(buttons[2]))",
                "b.compoundPaddingLeft + b.compoundPaddingRight", "MeasureSpec.makeMeasureSpec(heights[c.row], MeasureSpec.EXACTLY)",
                "setMeasuredDimension(w, resolveSize(y, heightMeasureSpec))", "View.LAYOUT_DIRECTION_RTL")   // 1.0 FXR (CODE N9): resolveSize
            val meas = body(r, "override fun onMeasure(")
            T.check(meas != null && meas.indexOf("RingButtonPlan.decide(") < meas.indexOf("RingButtonPlan.cells(mode, w, gap)")) { "decide, then cells" }
            T.check(r != null && !r.contains("isBaselineAligned") && !r.contains("baseline")) { "no baseline alignment in the row" }
            val init = r?.let { Regex("init \\{ for \\(b in buttons\\) addView\\(b\\) \\}").containsMatchIn(it) } ?: false
            T.check(init) { "children added in one-row order (+1 min, Restart, Stop)" }
            T.check(r != null && r.contains("private val buttons = arrayOf(minute, restart, stop)")) { "button order" }
        }
    }
}
