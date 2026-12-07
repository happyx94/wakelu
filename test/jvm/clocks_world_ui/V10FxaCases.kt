package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.EmptyFit
import com.lulabs.wakelu.clocks.ui.world.EmptyPlan
import com.lulabs.wakelu.clocks.ui.world.StripModel
import com.lulabs.wakelu.clocks.world.Converter
import java.io.File

/*
 * Wakelu 1.0 lane FXA:
 *   P2-S1  converter ruler: marks are drawn time-linearly (StripModel.markX), so the hour holding "now" is no longer one
 *          step (25 %) wider; snapping / dragging stay on the uniform k * stepPx positions.
 *   P2-N7  ruler edge labels: a label that would be cut by the strip's edge is left out (StripModel.labelFits).
 *   P2-S2  World empty state above the tab bar: EmptyFit.plan (globe 120 / 72 / none, tight spacing, then collapse).
 * Reference numbers (RV-UX2 P2-S1): emulator 96 vs 120 px per hour (stepPx 12 dp = 24 px at density 2).
 */
object V10FxaCases {
    fun run() {
        ruler()
        edges()
        empty()
        wiring()
    }

    private fun ruler() {
        val stepPx = 24f; val cx = 540f
        var worstOld = 0f; var worstNew = 0f; var combos = 0
        // off-grid nows (incl. 1 ms past a mark and 1 ms before the next) on a plain day, the LA spring-forward and
        // fall-back days, Kathmandu (+5:45) and Lord Howe (half-hour DST)
        val cases = listOf(
            "LA 09:06" to Converter.steps(W.u(2026, 6, 10, 16, 6), W.LA),
            "LA 09:00:00.001" to Converter.steps(W.u(2026, 6, 10, 16, 0) + 1, W.LA),
            "LA 09:14:59.999" to Converter.steps(W.u(2026, 6, 10, 16, 15) - 1, W.LA),
            "LA spring 01:52" to Converter.steps(W.u(2026, 3, 8, 9, 52), W.LA),
            "LA fall 01:37 (1st)" to Converter.steps(W.u(2026, 11, 1, 8, 37), W.LA),
            "KTM 10:03" to Converter.steps(W.u(2026, 6, 10, 4, 18), W.KTM),
            "LHI 02:11" to Converter.steps(W.u(2026, 10, 4, 15, 11), W.LHI),
            "LA on grid 09:15" to Converter.steps(W.u(2026, 6, 10, 16, 15), W.LA),
        )
        for ((name, s) in cases) {
            val m = StripModel(s)
            for (k in listOf(-9, -5, -2, -1, 0, 1, 2, 5, 9)) for (frac in listOf(0f, 0.37f, -0.5f)) {
                val offset = (k + frac) * stepPx
                combos++
                val marks = ((k - 6)..(k + 6)).filter { it in s.minSteps..s.maxSteps && (it != 0 || s.onGrid) }
                val xs = marks.map { m.markX(it, offset, stepPx, cx) }
                for (j in 1 until xs.size) {
                    val d = Math.abs(xs[j] - xs[j - 1] - stepPx)
                    worstNew = Math.max(worstNew, d)
                }
                val old = marks.map { cx + it * stepPx - offset }
                for (j in 1 until old.size) worstOld = Math.max(worstOld, Math.abs(old[j] - old[j - 1] - stepPx))
                if (frac == 0f) {
                    // snapped: the needle sits exactly on the instant the readout shows
                    T.check("v10fxa.s1 $name k=$k: needle instant = instantAt(k)",
                        Math.abs(m.instantAtPx(offset, stepPx) - s.instantAt(k)) < 1.0) { "${m.instantAtPx(offset, stepPx)} vs ${s.instantAt(k)}" }
                }
            }
            // now's dot: on the needle at k = 0, a fractional step away from its grid neighbours
            val nowX = m.xOfInstant(s.nowEpochMs.toDouble(), 0f, stepPx, cx)
            T.check("v10fxa.s1 $name: now's dot under the needle at k=0", Math.abs(nowX - cx) < 0.01f) { "$nowX" }
            if (!s.onGrid) {
                val before = m.markX(-1, 0f, stepPx, cx); val after = m.markX(1, 0f, stepPx, cx)
                val frac = (s.nowEpochMs - s.gridBaseEpochMs) / (s.stepMin * 60_000.0)
                T.check("v10fxa.s1 $name: grid marks around now one step apart, now at its fraction",
                    Math.abs(after - before - stepPx) < 0.01f && Math.abs((cx - before) / stepPx - frac) < 1e-4) { "before $before after $after frac $frac" }
            }
            // monotonic in time across a drag through now
            var prev = Double.NEGATIVE_INFINITY; var mono = true
            for (i in -40..40) { val sel = m.instantAtPx(i * stepPx / 8f, stepPx); if (sel <= prev) mono = false; prev = sel }
            T.check("v10fxa.s1 $name: needle instant monotonic while dragging", mono)
        }
        T.check("v10fxa.s1 every drawn step is exactly stepPx apart (worst deviation < 0.01 px)", worstNew < 0.01f) { "worst $worstNew" }
        T.check("v10fxa.s1 the pre-fix drawing deviated (witness of the bug)", worstOld > 1f) { "worst old $worstOld" }
        // the report's figure: the hour holding now, 09:00 -> 10:00 at now 09:06 (emulator 24 px steps)
        val s = Converter.steps(W.u(2026, 6, 10, 16, 6), W.LA)
        val m = StripModel(s)
        val h9 = -1; val h10 = 4; val h11 = 8                // 09:00 = the grid mark before now; then 4 marks an hour
        T.check("v10fxa.s1 pin: marks -1 / 4 / 8 are 9:00 / 10:00 / 11:00", m.isHour(h9) && m.isHour(h10) && m.isHour(h11) &&
            s.homeTimeAt(h9).hour == 9 && s.homeTimeAt(h10).hour == 10 && s.homeTimeAt(h11).hour == 11)
        val oldNow = (h10 - h9) * stepPx; val oldNext = (h11 - h10) * stepPx
        val newNow = m.markX(h10, 0f, stepPx, cx) - m.markX(h9, 0f, stepPx, cx)
        val newNext = m.markX(h11, 0f, stepPx, cx) - m.markX(h10, 0f, stepPx, cx)
        T.check("v10fxa.s1 pin: pre-fix hour with now 120 px vs 96 px (RV-UX2 emulator figure)", oldNow == 120f && oldNext == 96f) { "$oldNow / $oldNext" }
        T.check("v10fxa.s1 pin: now every hour 96 px", Math.abs(newNow - 96f) < 0.01f && Math.abs(newNext - 96f) < 0.01f) { "$newNow / $newNext" }
        println("V10FXA_S1 combos=$combos worstStepDeviationPx old=$worstOld new=$worstNew hourWithNow old=$oldNow new=$newNow")
    }

    private fun edges() {
        val s = Converter.steps(W.u(2026, 6, 10, 16, 6), W.LA)
        val m = StripModel(s)
        T.check("v10fxa.n7 label inside fits", m.labelFits(100f, 60f, 1000f))
        T.check("v10fxa.n7 label cut at the left edge is left out", !m.labelFits(20f, 60f, 1000f))
        T.check("v10fxa.n7 label cut at the right edge is left out", !m.labelFits(990f, 60f, 1000f))
        T.check("v10fxa.n7 label touching both edges exactly fits", m.labelFits(30f, 60f, 60f))
    }

    private fun empty() {
        val art = { a: Int -> a * 3 }               // density 3
        // room 1000, need without the globe 500: 120 dp globe (360 px) fits
        T.eq("v10fxa.s2 big globe when it fits", EmptyFit.plan(1000, 600, 500, 168, art), EmptyPlan(120, false, false, true))
        T.eq("v10fxa.s2 72 dp globe next", EmptyFit.plan(800, 600, 500, 168, art), EmptyPlan(72, false, false, true))
        T.eq("v10fxa.s2 no globe next", EmptyFit.plan(600, 600, 500, 168, art), EmptyPlan(0, false, false, true))
        T.eq("v10fxa.s2 tight spacing before collapsing", EmptyFit.plan(400, 600, 500, 168, art), EmptyPlan(0, true, false, true))
        T.eq("v10fxa.s2 collapse when tight isn't enough", EmptyFit.plan(300, 600, 500, 168, art), EmptyPlan(0, true, true, true))
        T.eq("v10fxa.s2 collapsed but still short: fits = false", EmptyFit.plan(100, 100, 500, 168, art), EmptyPlan(0, true, true, false))
        T.eq("v10fxa.s2 header can't collapse (landscape / short)", EmptyFit.plan(100, 0, 500, 168, art), EmptyPlan(0, true, false, false))
        T.eq("v10fxa.s2 exact fit counts", EmptyFit.plan(860, 600, 500, 168, art), EmptyPlan(120, false, false, true))
        T.eq("v10fxa.s2 tight saves 56 dp", EmptyFit.TIGHT_SAVES_DP, 56)
        // dp-math pins (world_empty_dp_math.py, density 1 = dp): 360x640 emulator fs1.0 EN
        // room 269.2, need w/o globe 312.6 -> tight 256.6 fits with the header open; HyperOS fs1.0 zh room 429.9, need
        // w/o globe 320.9 -> 72 dp globe (392.9) fits, 120 dp (440.9) was cut by the tab bar
        val one = { a: Int -> a }
        T.eq("v10fxa.s2 pin 360x640 fs1.0 en: tight, header open", EmptyFit.plan(269, 150, 313, 56, one), EmptyPlan(0, true, false, true))
        T.eq("v10fxa.s2 pin 393x870 fs1.0 zh: 72 dp globe", EmptyFit.plan(429, 243, 321, 56, one), EmptyPlan(72, false, false, true))
        T.check("v10fxa.s2 pin 393x870 fs1.0 zh: the old 120 dp globe didn't fit", 321 + 120 > 429)
    }

    private fun wiring() {
        val j = File(R.root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val cs = File(j, "world/ConverterStrip.kt").readText()
        T.check("v10fxa.s1 wiring: ConverterStrip draws marks with m.markX", cs.contains("m.markX(i, offset, stepPx, cx)"))
        T.check("v10fxa.s1 wiring: the old uniform draw position is gone", !cs.contains("cx + i * stepPx - offset"))
        T.check("v10fxa.s1 wiring: now's dot on the same ruler", cs.contains("m.xOfInstant(s.nowEpochMs.toDouble(), offset, stepPx, cx)"))
        T.check("v10fxa.n7 wiring: hour + date labels go through labelFits", Regex("labelFits\\(").findAll(cs).count() >= 2)
        val w = File(j, "WorldClockActivity.kt").readText()
        T.check("v10fxa.s2 wiring: WorldClockActivity asks EmptyFit.plan", w.contains("EmptyFit.plan("))
        T.check("v10fxa.s2 wiring: armed when the empty state shows, the chips change and on a config change",
            w.contains("if (emptyView.visibility == View.VISIBLE && emptyWas != View.VISIBLE) armEmptyFit()") &&
                Regex("armEmptyFit\\(\\)").findAll(w).count() >= 4)
        T.check("v10fxa.s2 wiring: the globe is no longer a fixed 120 dp only", w.contains("emptyArt.visibility = View.GONE"))
        T.check("v10fxa.ux-n6 wiring: the World Retry has its a11y label", w.contains("retry.contentDescription = getString(R.string.clocks_w_retry_a11y)"))
        val cat = File(R.root, "app/src/main/java/com/lulabs/wakelu/clocks/rt/CityCatalog.kt").readText()
        T.check("v10fxa.n5 wiring: the catalog's EN exemplar names go through CityExtras.enName (São Paulo)",
            cat.contains("val en = CityExtras.enName(id, exemplar(namesEn, id) ?: fallback)"))
    }
}
