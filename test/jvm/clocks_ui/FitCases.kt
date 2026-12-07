package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.ui.timer.DigitFit
import java.util.Random

/** A fake Paint.measureText with Roboto-like advances in em: tabular digits 0.562, ':' 0.27, '.' 0.25, minus 0.6. */
fun emWidth(text: String): Float {
    var w = 0f
    for (c in text) w += when (c) {
        in '0'..'9' -> 0.562f
        ':' -> 0.27f
        '.' -> 0.25f
        '\u2212', '-' -> 0.6f
        else -> 0.55f
    }
    return w
}

fun measurer(text: String): (Float) -> Float = { size -> emWidth(text) * size }

fun fitCases() {
    // shape
    R.eq("shape 4:12", DigitFit.shape("4:12"), "0:00")
    R.eq("shape minus", DigitFit.shape("\u221212:34"), "\u221200:00")
    R.eq("shape keeps non-digits", DigitFit.shape("abc9.5"), "abc0.0")
    R.eq("shape same for any digits", DigitFit.shape("99:59:59"), DigitFit.shape("10:00:00"))
    R.eq("wider picks longer shape", DigitFit.wider("0:00", "00:00"), "00:00")
    R.eq("wider tie keeps first", DigitFit.wider("1:00", "9:59"), "1:00")

    // shrinkLinear (wheel / keypad display rows: width = a * size + fixed)
    R.eq("shrink: fits -> unchanged", DigitFit.shrinkLinear(300f, 60f, 320f, 50f, 20f), 50f)
    R.eq("shrink: exact fit -> unchanged", DigitFit.shrinkLinear(320f, 60f, 320f, 50f, 20f), 50f)
    run {
        // a = 6 px per size px, fixed 72: at 68 -> 480 wide; avail 329
        val s2 = DigitFit.shrinkLinear(6f * 68f + 72f, 72f, 329f, 68f, 20f)
        R.check("shrink: result fits", 6f * s2 + 72f <= 329f) { "size $s2 -> ${6f * s2 + 72f}" }
        R.check("shrink: within 1 px of the largest fit", 6f * (s2 + 1f) + 72f > 329f) { "size $s2" }
    }
    R.eq("shrink: no room -> min", DigitFit.shrinkLinear(500f, 400f, 300f, 50f, 20f), 20f)
    R.eq("shrink: never below min", DigitFit.shrinkLinear(5000f, 0f, 100f, 50f, 20f), 20f)
    R.eq("shrink: min above cur -> cur", DigitFit.shrinkLinear(500f, 0f, 100f, 10f, 20f), 10f)
    R.eq("shrink: cur 0 -> 0", DigitFit.shrinkLinear(500f, 0f, 100f, 0f, 20f), 0f)
    run {
        val rnd = Random(4242)
        var bad = 0; var first = ""
        repeat(3000) {
            val a = 2f + rnd.nextFloat() * 8f; val fixed = rnd.nextFloat() * 120f
            val cur = 20f + rnd.nextFloat() * 120f; val avail = 50f + rnd.nextFloat() * 600f
            val r = DigitFit.shrinkLinear(a * cur + fixed, fixed, avail, cur, 16f)
            val fits = a * r + fixed <= avail + 0.001f
            val ok = r <= cur && (fits || r == 16f) && (a * cur + fixed > avail || r == cur)
            if (!ok) { bad++; if (first.isEmpty()) first = "a=$a fixed=$fixed cur=$cur avail=$avail -> $r" }
        }
        R.check("shrink fuzz 3000", bad == 0) { "$bad bad, first: $first" }
    }

    // fit basics
    R.eq("fits at max -> max", DigitFit.fit(1000f, 100f, 10f) { it * 2f }, 100f)
    val lin = DigitFit.fit(300f, 200f, 10f) { it * 4.8f }
    R.check("linear: fits", lin * 4.8f <= 300f) { "size $lin" }
    R.check("linear: maximal on the 1 px grid", (lin + 1f) * 4.8f > 300f) { "size $lin" }
    R.eq("linear: value", lin, 62f)
    R.eq("avail <= 0 -> min", DigitFit.fit(0f, 100f, 12f) { it }, 12f)
    R.eq("tiny avail floors at min", DigitFit.fit(5f, 100f, 12f) { it * 3f }, 12f)
    R.eq("max <= min -> max", DigitFit.fit(500f, 8f, 12f) { it }, 8f)
    val off = DigitFit.fit(400f, 300f, 10f) { it * 3f - 30f }   // sub-linear: the estimate lands low, climb back up
    R.check("offset measure: fits", off * 3f - 30f <= 400f) { "size $off" }
    R.check("offset measure: maximal", (off + 1f) * 3f - 30f > 400f) { "size $off" }
    val sup = DigitFit.fit(400f, 300f, 10f) { it * 3f + 30f }
    R.check("super-linear: fits + maximal", sup * 3f + 30f <= 400f && (sup + 1f) * 3f + 30f > 400f) { "size $sup" }
    val half = DigitFit.fit(300f, 200f, 10f, 0.5f) { it * 4.8f }
    R.check("0.5 px steps: fits + maximal", half * 4.8f <= 300f && (half + 0.5f) * 4.8f > 300f) { "size $half" }
    R.eq("capped above cap", DigitFit.capped(200f, 150f), 150f)
    R.eq("capped below cap", DigitFit.capped(100f, 150f), 100f)
    R.eq("capped no cap", DigitFit.capped(100f, 0f), 100f)

    // samples
    R.eq("timer sample = round shape", DigitFit.timerSample("1:30:00", null), "0:00:00")
    R.eq("timer sample ringing", DigitFit.timerSample("5:00", "\u22120:12"), "\u22120:00")
    R.eq("stopwatch sample < 1 h", DigitFit.stopwatchSample("00:05.12"), "00:00.00")
    R.eq("stopwatch sample >= 1 h", DigitFit.stopwatchSample("1:00:00.00"), "0:00:00.00")
    R.eq("stopwatch sample >= 100 h", DigitFit.stopwatchSample("123:04:05.06"), "000:00:00.00")

    // font 2.0 on a 393 dp, 2.75x phone: a card's digits area is 393 - 2*16 (gutters) - 2*20
    // (card padding) - 76 (ring) - 12 (gap) = 233 dp; the digits are 56 sp, capped at 96 dp.
    val d = 2.75f
    val area = 233f * d
    for (scale in listOf(1.0f, 1.3f, 2.0f)) {
        val maxPx = DigitFit.capped(56f * scale * d, 96f * d)
        for (text in listOf(DurationFormat.hms(TimerEngine.MAX_MS), "\u2212" + DurationFormat.hms(TimerEngine.MAX_MS, false), "59:59", "0:09")) {
            val s = DigitFit.fit(area, maxPx, 12f * d, 1f, measurer(DigitFit.shape(text)))
            R.check("HyperOS font $scale '$text' fits", emWidth(text) * s <= area && s >= 12f * d) { "size ${s / d} dp width ${emWidth(text) * s / d} dp of ${area / d}" }
        }
    }
    val big = DigitFit.fit(area, DigitFit.capped(56f * 2f * d, 96f * d), 12f * d, 1f, measurer("0:00:00"))
    R.check("HyperOS font 2.0 '99:59:59' stays big (>= 48 dp)", big / d >= 48f) { "size ${big / d} dp" }
    // stopwatch: full width 393 - 32 = 361 dp, 72 sp capped at 112 dp; 999:59:59.99 (beyond E1's 999-h laps cap) still fits
    val swArea = 361f * d
    for (text in listOf("00:00.00", "9:59:59.99", "999:59:59.99")) {
        val s = DigitFit.fit(swArea, DigitFit.capped(72f * 2f * d, 112f * d), 14f * d, 1f, measurer(DigitFit.shape(text)))
        R.check("HyperOS stopwatch font 2.0 '$text' fits", emWidth(text) * s <= swArea) { "size ${s / d} dp" }
    }

    // fuzz: result always in [min, max]; it fits unless it is the min floor; it is maximal on the grid unless max
    val rnd = Random(4041)
    var bad = 0
    var firstBad = ""
    for (i in 0 until 5000) {
        val k = 0.5f + rnd.nextFloat() * 8f
        val c = (rnd.nextFloat() - 0.5f) * 60f
        val avail = rnd.nextFloat() * 1200f - 50f
        val max = 5f + rnd.nextFloat() * 400f
        val min = 1f + rnd.nextFloat() * 40f
        val m: (Float) -> Float = { s -> Math.max(0f, k * s + c) }
        val r = DigitFit.fit(avail, max, min, 1f, m)
        val lo = Math.max(1f, min)
        val ok = if (max <= lo) r == Math.max(1f, max)
        else r >= lo && r <= max && (r == lo || m(r) <= avail) && (r == max || r + 1f >= max || m(r + 1f) > avail || r == lo && m(r) > avail)
        if (!ok) { bad++; if (firstBad.isEmpty()) firstBad = "k=$k c=$c avail=$avail max=$max min=$min -> $r" }
    }
    R.check("fuzz 5000: bounds, fit, maximal", bad == 0) { "$bad bad, first: $firstBad" }
}
