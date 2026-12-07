package com.lulabs.wakelu.test.v11pill

import com.lulabs.wakelu.widget.WidgetPillRules
import com.lulabs.wakelu.widget.WidgetPillRules.Input
import com.lulabs.wakelu.widget.WidgetPillRules.Measure
import java.io.File
import kotlin.system.exitProcess

// Wakelu 1.1 lane P JVM tests: the pure rules of the "Next alarm (compact)" pill (widget/WidgetPillRules.kt), spec
// WIDGET_DESIGN_1.1.md §e.1 (lane D v2) + the coordinator amendments C1 (bold digits, label line from 14 sp)
// and C4 (horizontal|vertical resize, the 80 dp cap centred).
//   geometry   pill height / radius / disc / paddings across the launcher cells of ONEUI_WIDGET_FIT.md,
//              a full w x h sweep, tall rows centred
//   drop       exact plans at font scale 1.0 / 1.3 / 2.0 (en 12 h / en 24 h / zh 12 h / zh 24 h, a ring > 24 h away,
//              3x1 / 4x1 countdowns) with lane W2's em-table fit model (App2Test F11_EM)
//   invariants every plan of 24 cells x 6 font scales x 6 formats x 7 states: whole or absent (no line wider than its
//              column), every line inside the pill's outline, floors, hierarchy, the required day word
//   states     label-line forms per state, the time-row order, the 24 h day-word boundary, the empty state
//   upgrade    WidgetKind ordinals + WidgetPrefs keys unchanged; WidgetPill reuses the shared rules (source witness)
// args[0] = results dir; -Dwakelu.root=<tree> for the witnesses. Writes <results>/summary.txt. Exit 1 on failure.
// Expected values: computed by lane P's float32 Python mirror of the rules (recorded in
// record.md) and checked here against the Kotlin rules themselves.
object T {
    var cases = 0; var passed = 0; var checks = 0
    val failures = ArrayList<String>()
    val names = ArrayList<String>()
    private var current = ""
    private var currentOk = true

    fun case(name: String, body: () -> Unit) {
        cases++; current = name; currentOk = true; names += name
        try { body() } catch (t: Throwable) { fail("threw ${t.javaClass.simpleName}: ${t.message} @ ${t.stackTrace.take(3).joinToString(" | ")}") }
        if (currentOk) passed++ else names[names.size - 1] = "$name  FAILED"
    }

    fun fail(msg: String) { currentOk = false; failures += "$current: $msg" }
    fun check(cond: Boolean, msg: () -> String) { checks++; if (!cond) fail(msg()) }
    fun <A> eq(actual: A, expected: A, what: String) { checks++; if (actual != expected) fail("$what: expected <$expected> got <$actual>") }

    val root: File = File(System.getProperty("wakelu.root") ?: ".")
    fun src(rel: String): String? = File(root, "app/src/main/java/com/lulabs/wakelu/$rel").takeIf { it.isFile }?.readText()
}

/** Lane W2's fit model (App2Test F11_EM: Noto Sans Regular advances, conservative vs the phone's Roboto; U+2060 = 0,
 *  U+00A0 = a space), plus b, x, B, O, U (Noto Sans Regular); any other character counts 1.0 em (every CJK ideograph
 *  is 1.0 em). MEDIUM = sans-serif-medium = Regular x 1.04; BOLD (the C1 digits, WidgetFit.BOLD_NUM) = Regular x 1.04:
 *  measured by lane P from the VM's Noto Sans TTFs (fontTools): the digits are 0.572 em in Regular, Medium and Bold
 *  alike, the colon 0.268 / 0.273 / 0.285 em, so "10:45" is x1.007 in Bold and "Work" x1.021 in Medium; 1.04 stays
 *  conservative. Line heights: Latin 1.17 em, CJK 1.448 em (WidgetFit's comment: Roboto ~1.17, Noto Sans CJK 1.448). */
object Fit {
    val EM: Map<Char, Double> = mapOf(
        ' ' to 0.26, ',' to 0.268, '-' to 0.322, '0' to 0.572, '1' to 0.572, '2' to 0.572, '3' to 0.572, '4' to 0.572,
        '5' to 0.572, '6' to 0.572, '7' to 0.572, '8' to 0.572, '9' to 0.572, ':' to 0.268, '?' to 0.434, 'A' to 0.639,
        'D' to 0.73, 'F' to 0.519, 'G' to 0.728, 'H' to 0.741, 'M' to 0.907, 'N' to 0.76, 'P' to 0.605, 'Q' to 0.781,
        'S' to 0.549, 'T' to 0.556, 'W' to 0.93, 'a' to 0.561, 'c' to 0.48, 'd' to 0.615, 'e' to 0.564, 'f' to 0.344,
        'g' to 0.615, 'h' to 0.618, 'i' to 0.258, 'k' to 0.534, 'l' to 0.258, 'm' to 0.935, 'n' to 0.618, 'o' to 0.605,
        'p' to 0.615, 'r' to 0.413, 's' to 0.479, 't' to 0.361, 'u' to 0.618, 'v' to 0.508, 'w' to 0.786, 'y' to 0.51,
        'z' to 0.47, '\u00a0' to 0.26, '\u00b7' to 0.268, '\u2060' to 0.0,
        // not in F11_EM (Noto Sans Regular): b, x, B, O, U
        'b' to 0.615, 'x' to 0.52, 'B' to 0.653, 'O' to 0.79, 'U' to 0.729)
    const val MEDIUM = 1.04
    const val BOLD = 1.04
    fun cjk(t: String): Boolean = t.any { it.code >= 0x2E80 }
    fun em(t: String): Double = t.sumOf { EM[it] ?: 1.0 }
    fun m(fs: Float, zh: Boolean) = Measure(
        { t, sp -> (em(t) * sp * fs * MEDIUM).toFloat() },
        { t, sp -> (em(t) * sp * fs * 1.0).toFloat() },
        { t, sp -> (em(t) * sp * fs * BOLD).toFloat() },
        { t, sp -> sp * fs * (if (cjk(t)) 1.448f else 1.17f) },
        { sp, ms -> Math.max(sp * fs * 1.17f, ms * fs * (if (zh) 1.448f else 1.17f)) })
}

class Cell(val name: String, val w: Int, val h: Int, val cols: Int)

/** ONEUI_WIDGET_FIT.md's cells (One UI 8 4x6 / 5x6 / 4x5 / 5x5, Pixel, HyperOS) at 2x1, resized to 3x1 /
 *  4x1, a vertical resize to 2x2, the compact form (a short vertical resize), the provider minimum 110 x 40, and the
 *  in-app gallery (GalleryPreview.widgetDp at 360 and 393 dp screens). */
val CELLS = listOf(
    Cell("oneui-4x6 2x1", 176, 98, 2),
    Cell("oneui-4x6 2x1 lo", 165, 90, 2),
    Cell("oneui-4x6 2x1 hi", 185, 105, 2),
    Cell("oneui-5x6 2x1", 140, 98, 2),
    Cell("oneui-5x6 2x1 lo", 135, 90, 2),
    Cell("oneui-5x6 2x1 hi", 148, 105, 2),
    Cell("oneui-4x5 2x1", 176, 118, 2),
    Cell("oneui-5x5 2x1 tall", 140, 125, 2),
    Cell("pixel 2x1", 130, 102, 2),
    Cell("pixel 2x1 hi", 150, 110, 2),
    Cell("hyperos 2x1", 160, 95, 2),
    Cell("oneui-4x6 3x1", 262, 98, 3),
    Cell("oneui-5x6 3x1", 205, 98, 3),
    Cell("pixel 3x1", 203, 102, 3),
    Cell("oneui-4x6 4x1", 352, 98, 4),
    Cell("oneui-5x6 4x1", 285, 98, 4),
    Cell("pixel 4x1", 276, 102, 4),
    Cell("2x2 resize", 176, 200, 2),
    Cell("compact 2x1", 176, 44, 2),
    Cell("min resize", 110, 40, 2),
    Cell("gallery 2x1", 124, 58, 2),
    Cell("gallery 3x1", 192, 58, 3),
    Cell("gallery 4x1", 260, 58, 4),
    Cell("gallery393 2x1", 135, 63, 2))
fun cell(n: String): Cell = CELLS.first { it.name == n }

val FONTS = listOf(1.0f, 1.15f, 1.3f, 1.5f, 1.8f, 2.0f)
/** (name, zh, 12 h, digits) */
val FMTS = listOf(Fmt("en12", false, true, "9:45"), Fmt("en12w", false, true, "10:45"), Fmt("en24", false, false, "21:45"),
    Fmt("zh12", true, true, "9:45"), Fmt("zh12w", true, true, "10:45"), Fmt("zh24", true, false, "21:45"))
class Fmt(val name: String, val zh: Boolean, val h12: Boolean, val digits: String)

fun inp(zh: Boolean, h12: Boolean, digits: String, day: String? = null, label: String? = null, cues: List<String> = emptyList(),
        named: Set<String> = emptySet(), rel: String? = null, fallback: Boolean = true, cd: List<String> = emptyList()): Input =
    Input(digits, if (h12) (if (zh) "上午" else "AM") else null, zh, day, label ?: (if (zh) "上班" else "Work"), cues, named, rel,
        fallback, cd, if (zh) "·" else " · ")

/** The state variants of the invariant matrix (the app's own strings: w_snoozed_x, w10_resumes, w_until_*). */
fun variant(name: String, f: Fmt): Input {
    val zh = f.zh
    return when (name) {
        "plain" -> inp(zh, f.h12, f.digits)
        "day" -> inp(zh, f.h12, f.digits, day = if (zh) "週四" else "Thu")
        "date" -> inp(zh, f.h12, f.digits, day = if (zh) "11月20日" else "Nov 20")
        "count" -> inp(zh, f.h12, f.digits, rel = if (zh) "今天" else "Today", cd = if (zh)
            listOf("8\u00a0小\u2060時\u00a030\u00a0分\u2060鐘\u2060後", "8\u00a0小\u2060時\u00a030\u00a0分\u2060後", "8\u2060小\u2060時\u206030\u2060分\u2060後", "8\u2060小\u2060時\u2060後")
            else listOf("in 8\u00a0h 30\u00a0min", "in 8\u00a0h 30\u00a0m", "in\u00a08h\u00a030m", "in\u00a08h"))
        "snoozed" -> inp(zh, f.h12, f.digits, cues = listOf(if (zh) "貪睡中" else "Snoozed"), rel = if (zh) "今天" else "Today")
        "long" -> inp(zh, f.h12, f.digits, label = if (zh) "早上跟Rosy去公園跑步" else "Morning run with Rosy", rel = if (zh) "明天" else "Tomorrow")
        "paused" -> { val c = if (zh) "週四恢復" else "Resumes Thu"; inp(zh, f.h12, f.digits, day = if (zh) "週四" else "Thu", cues = listOf(c), named = setOf(c)) }
        else -> error(name)
    }
}
val VARIANTS = listOf("plain", "day", "date", "count", "snoozed", "long", "paused")

object GeoCases {
    val TABLE = listOf(
            "oneui-4x6 2x1" to "176x98 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=84.0 bare=124.0 icon=26 t0=29.0",
            "oneui-4x6 2x1 lo" to "165x90 P=79 r=39.5 disc=52 inset=13.5 gap=9 end=16 col=74.5 bare=113.5 icon=26 t0=28.0",
            "oneui-4x6 2x1 hi" to "185x105 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=93.0 bare=133.0 icon=26 t0=29.0",
            "oneui-5x6 2x1" to "140x98 P=67 r=33.5 disc=46 inset=10.5 gap=8 end=15 col=60.5 bare=95.5 icon=23 t0=24.0",
            "oneui-5x6 2x1 lo" to "135x90 P=65 r=32.5 disc=44 inset=10.5 gap=8 end=15 col=57.5 bare=91.5 icon=22 t0=23.0",
            "oneui-5x6 2x1 hi" to "148x105 P=71 r=35.5 disc=48 inset=11.5 gap=9 end=15 col=64.5 bare=101.5 icon=24 t0=26.0",
            "oneui-4x5 2x1" to "176x118 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=84.0 bare=124.0 icon=26 t0=29.0",
            "oneui-5x5 2x1 tall" to "140x125 P=67 r=33.5 disc=46 inset=10.5 gap=8 end=15 col=60.5 bare=95.5 icon=23 t0=24.0",
            "pixel 2x1" to "130x102 P=62 r=31.0 disc=42 inset=10.0 gap=8 end=14 col=56.0 bare=89.0 icon=21 t0=22.0",
            "pixel 2x1 hi" to "150x110 P=72 r=36.0 disc=49 inset=11.5 gap=9 end=15 col=65.5 bare=103.0 icon=25 t0=26.0",
            "hyperos 2x1" to "160x95 P=77 r=38.5 disc=52 inset=12.5 gap=9 end=16 col=70.5 bare=109.5 icon=26 t0=28.0",
            "oneui-4x6 3x1" to "262x98 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=170.0 bare=210.0 icon=26 t0=29.0",
            "oneui-5x6 3x1" to "205x98 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=113.0 bare=153.0 icon=26 t0=29.0",
            "pixel 3x1" to "203x102 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=111.0 bare=151.0 icon=26 t0=29.0",
            "oneui-4x6 4x1" to "352x98 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=260.0 bare=300.0 icon=26 t0=29.0",
            "oneui-5x6 4x1" to "285x98 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=193.0 bare=233.0 icon=26 t0=29.0",
            "pixel 4x1" to "276x102 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=184.0 bare=224.0 icon=26 t0=29.0",
            "2x2 resize" to "176x200 P=80 r=40.0 disc=52 inset=14.0 gap=10 end=16 col=84.0 bare=124.0 icon=26 t0=29.0",
            "compact 2x1" to "176x44 P=44 r=22.0 disc=30 inset=7.0 gap=8 end=12 col=119.0 bare=146.0 icon=18 t0=22.0",
            "min resize" to "110x40 P=40 r=20.0 disc=27 inset=6.5 gap=8 end=12 col=56.5 bare=82.0 icon=18 t0=20.0",
            "gallery 2x1" to "124x58 P=58 r=29.0 disc=39 inset=9.5 gap=8 end=14 col=53.5 bare=85.0 icon=20 t0=21.0",
            "gallery 3x1" to "192x58 P=58 r=29.0 disc=39 inset=9.5 gap=8 end=14 col=121.5 bare=153.0 icon=20 t0=21.0",
            "gallery 4x1" to "260x58 P=58 r=29.0 disc=39 inset=9.5 gap=8 end=14 col=189.5 bare=221.0 icon=20 t0=21.0",
            "gallery393 2x1" to "135x63 P=63 r=31.5 disc=43 inset=10.0 gap=8 end=14 col=60.0 bare=93.5 icon=22 t0=23.0")
    fun run() {
        T.case("geometry: P = min(h, 80, round(0.48 w)), disc clamp(round(0.68 P), 32, 52), gap, end, columns, glyph, pill_time per cell") {
            T.eq(TABLE.map { it.first }, CELLS.map { it.name }, "cells")
            for ((n, exp) in TABLE) {
                val c = cell(n)
                val g = WidgetPillRules.geo(c.w, c.h)
                T.eq("$g icon=${WidgetPillRules.iconDp(g.disc)} t0=${WidgetPillRules.timeMax(g.p)}", exp, n)
            }
        }
        T.case("geometry sweep 100..420 x 36..220 dp: height cap 80, centred, radius = P/2, disc and glyph floors, columns > 0") {
            var n = 0
            for (w in 100..420) for (h in 36..220) {
                val g = WidgetPillRules.geo(w, h); n++
                if (g.p > 80 || g.p > h || g.p > Math.round(w * 0.48f) || g.p < 1) { T.fail("${w}x$h P=${g.p}"); return@case }
                if (g.radius != g.p / 2f || g.top != (h - g.p) / 2f || g.top < 0f) { T.fail("${w}x$h radius/top"); return@case }
                if (g.p >= 48 && (g.disc < 32 || g.disc > 52)) { T.fail("${w}x$h disc ${g.disc}"); return@case }
                if (g.inset(g.disc) < 0f || g.inset(g.disc) + g.disc / 2f != g.p / 2f) { T.fail("${w}x$h disc not concentric with the left cap"); return@case }
                if (g.col(g.disc) <= 0f || g.col(0) <= g.col(g.disc)) { T.fail("${w}x$h columns ${g.col(g.disc)} / ${g.col(0)}"); return@case }
                if (WidgetPillRules.iconDp(g.disc) < 18) { T.fail("${w}x$h glyph"); return@case }
                if (g.compact != (g.p < 48)) { T.fail("${w}x$h compact flag"); return@case }
            }
            T.eq(n, 321 * 185, "sizes swept")
        }
        T.case("tall rows (One UI 4x5 / 5x5, a 2x2 resize) keep the 80 dp cap, centred: no fat blob") {
            for ((n, top) in listOf("oneui-4x5 2x1" to 19f, "oneui-5x5 2x1 tall" to 29f, "2x2 resize" to 60f)) {
                val c = cell(n); val g = WidgetPillRules.geo(c.w, c.h)
                T.eq(g.top, top, "$n top")
                T.check(g.p <= 80) { "$n P=${g.p}" }
            }
            // the reference proportions (the user's screenshot, ~440 x 203 px: height = 0.46 x width; disc ~0.74 P): 0.48 w and 0.68 P
            T.eq(WidgetPillRules.pillH(176, 98), 80, "One UI 4x6 2x1: the cap")
            T.eq(WidgetPillRules.pillH(140, 98), 67, "One UI 5x6 2x1: 0.48 w")
        }
        T.case("outline: inside() treats the end caps as circles (a box in the corner is outside, the same box mid-pill inside)") {
            val g = WidgetPillRules.geo(176, 98)   // P 80, r 40
            T.check(!WidgetPillRules.inside(g, 160f, 170f, 2f, 10f)) { "top-right corner box must be outside" }
            T.check(WidgetPillRules.inside(g, 60f, 100f, 2f, 10f)) { "mid-pill box must be inside" }
            T.check(!WidgetPillRules.inside(g, 60f, 100f, 0f, 10f)) { "the 1 dp margin" }
            T.check(WidgetPillRules.inside(g, 36f, 140f, 4f, 76f)) { "the no-disc column start, P - 8 block" }
        }
    }
}

object DropCases {
    var plans = 0
    val TABLE = listOf(
        "oneui-4x6 2x1|en12|-|1.0|P=80 disc=52 time=28.0 mark=13.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|en12|-|1.3|P=80 disc=32 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|en12|-|2.0|P=80 disc=0 time=20.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1|en12w|-|1.0|P=80 disc=52 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|en12w|-|1.3|P=80 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|en12w|-|2.0|P=80 disc=0 time=16.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1|en24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|en24|-|1.3|P=80 disc=52 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|en24|-|2.0|P=80 disc=0 time=23.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1|zh12|-|1.0|P=80 disc=52 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|zh12|-|1.3|P=80 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|zh12|-|2.0|P=80 disc=0 time=18.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1|zh12w|-|1.0|P=80 disc=32 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|zh12w|-|1.3|P=80 disc=0 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=124.0",
        "oneui-4x6 2x1|zh12w|-|2.0|P=80 disc=0 time=14.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1|zh24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|zh24|-|1.3|P=80 disc=52 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|zh24|-|2.0|P=80 disc=0 time=23.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x6 2x1 lo|en12|-|1.0|P=79 disc=52 time=25.0 mark=11.5 line=\"Work\"@14.0 count=- room=74.5",
        "oneui-4x6 2x1 lo|en12|-|1.3|P=79 disc=32 time=21.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|en12|-|2.0|P=79 disc=0 time=18.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 lo|en12w|-|1.0|P=79 disc=32 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|en12w|-|1.3|P=79 disc=0 time=25.0 mark=11.5 line=\"Work\"@14.0 count=- room=113.5",
        "oneui-4x6 2x1 lo|en12w|-|2.0|P=79 disc=0 time=14.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 lo|en24|-|1.0|P=79 disc=52 time=28.0 mark=13.0 line=\"Work\"@14.0 count=- room=74.5",
        "oneui-4x6 2x1 lo|en24|-|1.3|P=79 disc=32 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|en24|-|2.0|P=79 disc=0 time=21.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 lo|zh12|-|1.0|P=79 disc=52 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=74.5",
        "oneui-4x6 2x1 lo|zh12|-|1.3|P=79 disc=32 time=19.0 mark=11.0 line=\"上班\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|zh12|-|2.0|P=79 disc=0 time=15.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 lo|zh12w|-|1.0|P=79 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|zh12w|-|1.3|P=79 disc=0 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=113.5",
        "oneui-4x6 2x1 lo|zh12w|-|2.0|P=79 disc=0 time=12.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 lo|zh24|-|1.0|P=79 disc=52 time=28.0 mark=13.0 line=\"上班\"@14.0 count=- room=74.5",
        "oneui-4x6 2x1 lo|zh24|-|1.3|P=79 disc=32 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=84.5",
        "oneui-4x6 2x1 lo|zh24|-|2.0|P=79 disc=0 time=21.0 mark=11.0 line=- count=- room=113.5",
        "oneui-4x6 2x1 hi|en12|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|en12|-|1.3|P=80 disc=52 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|en12|-|2.0|P=80 disc=0 time=22.0 mark=11.0 line=- count=- room=133.0",
        "oneui-4x6 2x1 hi|en12w|-|1.0|P=80 disc=52 time=26.0 mark=12.0 line=\"Work\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|en12w|-|1.3|P=80 disc=32 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=103.0",
        "oneui-4x6 2x1 hi|en12w|-|2.0|P=80 disc=0 time=17.0 mark=11.0 line=- count=- room=133.0",
        "oneui-4x6 2x1 hi|en24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|en24|-|1.3|P=80 disc=52 time=26.0 mark=12.0 line=\"Work\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|en24|-|2.0|P=80 disc=32 time=19.0 mark=11.0 line=- count=- room=103.0",
        "oneui-4x6 2x1 hi|zh12|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|zh12|-|1.3|P=80 disc=52 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|zh12|-|2.0|P=80 disc=0 time=20.0 mark=11.0 line=- count=- room=133.0",
        "oneui-4x6 2x1 hi|zh12w|-|1.0|P=80 disc=52 time=24.0 mark=11.0 line=\"上班\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|zh12w|-|1.3|P=80 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=103.0",
        "oneui-4x6 2x1 hi|zh12w|-|2.0|P=80 disc=0 time=15.0 mark=11.0 line=- count=- room=133.0",
        "oneui-4x6 2x1 hi|zh24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|zh24|-|1.3|P=80 disc=52 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=93.0",
        "oneui-4x6 2x1 hi|zh24|-|2.0|P=80 disc=32 time=19.0 mark=11.0 line=- count=- room=103.0",
        "oneui-5x6 2x1|en12|-|1.0|P=67 disc=32 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=67.5",
        "oneui-5x6 2x1|en12|-|1.3|P=67 disc=0 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|en12|-|2.0|P=67 disc=0 time=13.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x6 2x1|en12w|-|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|en12w|-|1.3|P=67 disc=0 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|en12w|-|2.0|P=67 disc=0 time=10.0 mark=10.0 line=- count=- room=95.5",
        "oneui-5x6 2x1|en24|-|1.0|P=67 disc=46 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=60.5",
        "oneui-5x6 2x1|en24|-|1.3|P=67 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=67.5",
        "oneui-5x6 2x1|en24|-|2.0|P=67 disc=0 time=17.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x6 2x1|zh12|-|1.0|P=67 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=67.5",
        "oneui-5x6 2x1|zh12|-|1.3|P=67 disc=0 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|zh12|-|2.0|P=67 disc=0 time=11.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x6 2x1|zh12w|-|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"上班\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|zh12w|-|1.3|P=67 disc=0 time=18.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x6 2x1|zh12w|-|2.0|P=67 disc=0 time=17.0 mark=- line=- count=- room=95.5",
        "oneui-5x6 2x1|zh24|-|1.0|P=67 disc=46 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=60.5",
        "oneui-5x6 2x1|zh24|-|1.3|P=67 disc=32 time=18.0 mark=11.0 line=\"上班\"@14.0 count=- room=67.5",
        "oneui-5x6 2x1|zh24|-|2.0|P=67 disc=0 time=17.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x6 2x1 lo|en12|-|1.0|P=65 disc=32 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=63.5",
        "oneui-5x6 2x1 lo|en12|-|1.3|P=65 disc=0 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=91.5",
        "oneui-5x6 2x1 lo|en12|-|2.0|P=65 disc=0 time=12.0 mark=11.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|en12w|-|1.0|P=65 disc=0 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=91.5",
        "oneui-5x6 2x1 lo|en12w|-|1.3|P=65 disc=0 time=18.0 mark=11.0 line=\"Work\"@14.0 count=- room=91.5",
        "oneui-5x6 2x1 lo|en12w|-|2.0|P=65 disc=0 time=10.0 mark=10.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|en24|-|1.0|P=65 disc=32 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=63.5",
        "oneui-5x6 2x1 lo|en24|-|1.3|P=65 disc=32 time=18.0 mark=11.0 line=\"Work\"@14.0 count=- room=63.5",
        "oneui-5x6 2x1 lo|en24|-|2.0|P=65 disc=0 time=17.0 mark=11.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|zh12|-|1.0|P=65 disc=32 time=18.0 mark=11.0 line=\"上班\"@14.0 count=- room=63.5",
        "oneui-5x6 2x1 lo|zh12|-|1.3|P=65 disc=0 time=19.0 mark=11.0 line=\"上班\"@14.0 count=- room=91.5",
        "oneui-5x6 2x1 lo|zh12|-|2.0|P=65 disc=0 time=10.0 mark=10.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|zh12w|-|1.0|P=65 disc=0 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=91.5",
        "oneui-5x6 2x1 lo|zh12w|-|1.3|P=65 disc=0 time=17.0 mark=11.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|zh12w|-|2.0|P=65 disc=0 time=17.0 mark=- line=- count=- room=91.5",
        "oneui-5x6 2x1 lo|zh24|-|1.0|P=65 disc=32 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=63.5",
        "oneui-5x6 2x1 lo|zh24|-|1.3|P=65 disc=32 time=18.0 mark=11.0 line=- count=- room=63.5",
        "oneui-5x6 2x1 lo|zh24|-|2.0|P=65 disc=0 time=17.0 mark=11.0 line=- count=- room=91.5",
        "oneui-5x6 2x1 hi|en12|-|1.0|P=71 disc=32 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=72.5",
        "oneui-5x6 2x1 hi|en12|-|1.3|P=71 disc=0 time=25.0 mark=11.5 line=\"Work\"@14.0 count=- room=101.5",
        "oneui-5x6 2x1 hi|en12|-|2.0|P=71 disc=0 time=15.0 mark=11.0 line=- count=- room=101.5",
        "oneui-5x6 2x1 hi|en12w|-|1.0|P=71 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=72.5",
        "oneui-5x6 2x1 hi|en12w|-|1.3|P=71 disc=0 time=21.0 mark=11.0 line=\"Work\"@14.0 count=- room=101.5",
        "oneui-5x6 2x1 hi|en12w|-|2.0|P=71 disc=0 time=11.0 mark=11.0 line=- count=- room=101.5",
        "oneui-5x6 2x1 hi|en24|-|1.0|P=71 disc=48 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=64.5",
        "oneui-5x6 2x1 hi|en24|-|1.3|P=71 disc=32 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=72.5",
        "oneui-5x6 2x1 hi|en24|-|2.0|P=71 disc=0 time=19.0 mark=11.0 line=- count=- room=101.5",
        "oneui-5x6 2x1 hi|zh12|-|1.0|P=71 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=72.5",
        "oneui-5x6 2x1 hi|zh12|-|1.3|P=71 disc=0 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=101.5",
        "oneui-5x6 2x1 hi|zh12|-|2.0|P=71 disc=0 time=12.0 mark=11.0 line=- count=- room=101.5",
        "oneui-5x6 2x1 hi|zh12w|-|1.0|P=71 disc=0 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=101.5",
        "oneui-5x6 2x1 hi|zh12w|-|1.3|P=71 disc=0 time=19.0 mark=11.0 line=\"上班\"@14.0 count=- room=101.5",
        "oneui-5x6 2x1 hi|zh12w|-|2.0|P=71 disc=0 time=10.0 mark=10.0 line=- count=- room=101.5",
        "oneui-5x6 2x1 hi|zh24|-|1.0|P=71 disc=48 time=24.0 mark=11.0 line=\"上班\"@14.0 count=- room=64.5",
        "oneui-5x6 2x1 hi|zh24|-|1.3|P=71 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=72.5",
        "oneui-5x6 2x1 hi|zh24|-|2.0|P=71 disc=0 time=19.0 mark=11.0 line=- count=- room=101.5",
        "pixel 2x1|en12|-|1.0|P=62 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=61.0",
        "pixel 2x1|en12|-|1.3|P=62 disc=0 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=89.0",
        "pixel 2x1|en12|-|2.0|P=62 disc=0 time=12.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1|en12w|-|1.0|P=62 disc=0 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=89.0",
        "pixel 2x1|en12w|-|1.3|P=62 disc=0 time=18.0 mark=11.0 line=\"Work\"@14.0 count=- room=89.0",
        "pixel 2x1|en12w|-|2.0|P=62 disc=0 time=10.0 mark=10.0 line=- count=- room=89.0",
        "pixel 2x1|en24|-|1.0|P=62 disc=32 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=61.0",
        "pixel 2x1|en24|-|1.3|P=62 disc=0 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=89.0",
        "pixel 2x1|en24|-|2.0|P=62 disc=0 time=16.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1|zh12|-|1.0|P=62 disc=0 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=89.0",
        "pixel 2x1|zh12|-|1.3|P=62 disc=0 time=20.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1|zh12|-|2.0|P=62 disc=0 time=10.0 mark=10.0 line=- count=- room=89.0",
        "pixel 2x1|zh12w|-|1.0|P=62 disc=0 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=89.0",
        "pixel 2x1|zh12w|-|1.3|P=62 disc=0 time=16.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1|zh12w|-|2.0|P=62 disc=0 time=16.0 mark=- line=- count=- room=89.0",
        "pixel 2x1|zh24|-|1.0|P=62 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=61.0",
        "pixel 2x1|zh24|-|1.3|P=62 disc=0 time=22.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1|zh24|-|2.0|P=62 disc=0 time=16.0 mark=11.0 line=- count=- room=89.0",
        "pixel 2x1 hi|en12|-|1.0|P=72 disc=32 time=25.0 mark=11.5 line=\"Work\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|en12|-|1.3|P=72 disc=0 time=26.0 mark=12.0 line=\"Work\"@14.0 count=- room=103.0",
        "pixel 2x1 hi|en12|-|2.0|P=72 disc=0 time=15.0 mark=11.0 line=- count=- room=103.0",
        "pixel 2x1 hi|en12w|-|1.0|P=72 disc=32 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|en12w|-|1.3|P=72 disc=0 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=103.0",
        "pixel 2x1 hi|en12w|-|2.0|P=72 disc=0 time=12.0 mark=11.0 line=\"Work\"@12.0 count=- room=103.0",
        "pixel 2x1 hi|en24|-|1.0|P=72 disc=49 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=65.5",
        "pixel 2x1 hi|en24|-|1.3|P=72 disc=32 time=21.0 mark=11.0 line=\"Work\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|en24|-|2.0|P=72 disc=0 time=19.0 mark=11.0 line=- count=- room=103.0",
        "pixel 2x1 hi|zh12|-|1.0|P=72 disc=32 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|zh12|-|1.3|P=72 disc=0 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=103.0",
        "pixel 2x1 hi|zh12|-|2.0|P=72 disc=0 time=13.0 mark=11.0 line=- count=- room=103.0",
        "pixel 2x1 hi|zh12w|-|1.0|P=72 disc=32 time=18.0 mark=11.0 line=\"上班\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|zh12w|-|1.3|P=72 disc=0 time=19.0 mark=11.0 line=\"上班\"@14.0 count=- room=103.0",
        "pixel 2x1 hi|zh12w|-|2.0|P=72 disc=0 time=10.0 mark=10.0 line=- count=- room=103.0",
        "pixel 2x1 hi|zh24|-|1.0|P=72 disc=49 time=24.0 mark=11.0 line=\"上班\"@14.0 count=- room=65.5",
        "pixel 2x1 hi|zh24|-|1.3|P=72 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=74.0",
        "pixel 2x1 hi|zh24|-|2.0|P=72 disc=0 time=19.0 mark=11.0 line=- count=- room=103.0",
        "hyperos 2x1|en12|-|1.0|P=77 disc=52 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=70.5",
        "hyperos 2x1|en12|-|1.3|P=77 disc=32 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=80.5",
        "hyperos 2x1|en12|-|2.0|P=77 disc=0 time=17.0 mark=11.0 line=- count=- room=109.5",
        "hyperos 2x1|en12w|-|1.0|P=77 disc=32 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=80.5",
        "hyperos 2x1|en12w|-|1.3|P=77 disc=0 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=109.5",
        "hyperos 2x1|en12w|-|2.0|P=77 disc=0 time=13.0 mark=11.0 line=\"Work\"@13.0 count=- room=109.5",
        "hyperos 2x1|en24|-|1.0|P=77 disc=52 time=26.0 mark=12.0 line=\"Work\"@14.0 count=- room=70.5",
        "hyperos 2x1|en24|-|1.3|P=77 disc=32 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=80.5",
        "hyperos 2x1|en24|-|2.0|P=77 disc=0 time=20.0 mark=11.0 line=- count=- room=109.5",
        "hyperos 2x1|zh12|-|1.0|P=77 disc=32 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=80.5",
        "hyperos 2x1|zh12|-|1.3|P=77 disc=0 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=109.5",
        "hyperos 2x1|zh12|-|2.0|P=77 disc=0 time=14.0 mark=11.0 line=- count=- room=109.5",
        "hyperos 2x1|zh12w|-|1.0|P=77 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=80.5",
        "hyperos 2x1|zh12w|-|1.3|P=77 disc=0 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=109.5",
        "hyperos 2x1|zh12w|-|2.0|P=77 disc=0 time=11.0 mark=11.0 line=- count=- room=109.5",
        "hyperos 2x1|zh24|-|1.0|P=77 disc=52 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=70.5",
        "hyperos 2x1|zh24|-|1.3|P=77 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=80.5",
        "hyperos 2x1|zh24|-|2.0|P=77 disc=0 time=20.0 mark=11.0 line=- count=- room=109.5",
        "oneui-4x5 2x1|en12|-|1.0|P=80 disc=52 time=28.0 mark=13.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|en12|-|1.3|P=80 disc=32 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=94.0",
        "oneui-4x5 2x1|en12|-|2.0|P=80 disc=0 time=20.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x5 2x1|en12w|-|1.0|P=80 disc=52 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|en12w|-|1.3|P=80 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=94.0",
        "oneui-4x5 2x1|en12w|-|2.0|P=80 disc=0 time=16.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x5 2x1|en24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|en24|-|1.3|P=80 disc=52 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|en24|-|2.0|P=80 disc=0 time=23.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x5 2x1|zh12|-|1.0|P=80 disc=52 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|zh12|-|1.3|P=80 disc=32 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=94.0",
        "oneui-4x5 2x1|zh12|-|2.0|P=80 disc=0 time=18.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x5 2x1|zh12w|-|1.0|P=80 disc=32 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=94.0",
        "oneui-4x5 2x1|zh12w|-|1.3|P=80 disc=0 time=25.0 mark=11.5 line=\"上班\"@14.0 count=- room=124.0",
        "oneui-4x5 2x1|zh12w|-|2.0|P=80 disc=0 time=14.0 mark=11.0 line=- count=- room=124.0",
        "oneui-4x5 2x1|zh24|-|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|zh24|-|1.3|P=80 disc=52 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=84.0",
        "oneui-4x5 2x1|zh24|-|2.0|P=80 disc=0 time=23.0 mark=11.0 line=- count=- room=124.0",
        "oneui-5x5 2x1 tall|en12|-|1.0|P=67 disc=32 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=67.5",
        "oneui-5x5 2x1 tall|en12|-|1.3|P=67 disc=0 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x5 2x1 tall|en12|-|2.0|P=67 disc=0 time=13.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|en12w|-|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x5 2x1 tall|en12w|-|1.3|P=67 disc=0 time=20.0 mark=11.0 line=\"Work\"@14.0 count=- room=95.5",
        "oneui-5x5 2x1 tall|en12w|-|2.0|P=67 disc=0 time=10.0 mark=10.0 line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|en24|-|1.0|P=67 disc=46 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=60.5",
        "oneui-5x5 2x1 tall|en24|-|1.3|P=67 disc=32 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=67.5",
        "oneui-5x5 2x1 tall|en24|-|2.0|P=67 disc=0 time=17.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|zh12|-|1.0|P=67 disc=32 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=67.5",
        "oneui-5x5 2x1 tall|zh12|-|1.3|P=67 disc=0 time=20.0 mark=11.0 line=\"上班\"@14.0 count=- room=95.5",
        "oneui-5x5 2x1 tall|zh12|-|2.0|P=67 disc=0 time=11.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|zh12w|-|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"上班\"@14.0 count=- room=95.5",
        "oneui-5x5 2x1 tall|zh12w|-|1.3|P=67 disc=0 time=18.0 mark=11.0 line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|zh12w|-|2.0|P=67 disc=0 time=17.0 mark=- line=- count=- room=95.5",
        "oneui-5x5 2x1 tall|zh24|-|1.0|P=67 disc=46 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=60.5",
        "oneui-5x5 2x1 tall|zh24|-|1.3|P=67 disc=32 time=18.0 mark=11.0 line=\"上班\"@14.0 count=- room=67.5",
        "oneui-5x5 2x1 tall|zh24|-|2.0|P=67 disc=0 time=17.0 mark=11.0 line=- count=- room=95.5",
        "compact 2x1|en12|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en12|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en12|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "compact 2x1|en12w|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en12w|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en12w|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "compact 2x1|en24|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en24|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|en24|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "compact 2x1|zh12|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh12|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh12|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "compact 2x1|zh12w|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh12w|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh12w|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "compact 2x1|zh24|-|1.0|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh24|-|1.3|P=44 disc=30 time=22.0 mark=11.0 line=- count=- room=119.0",
        "compact 2x1|zh24|-|2.0|P=44 disc=0 time=15.0 mark=11.0 line=- count=- room=146.0",
        "min resize|en12|-|1.0|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|en12|-|1.3|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|en12|-|2.0|P=40 disc=0 time=10.0 mark=10.0 line=- count=- room=82.0",
        "min resize|en12w|-|1.0|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|en12w|-|1.3|P=40 disc=0 time=16.0 mark=11.0 line=- count=- room=82.0",
        "min resize|en12w|-|2.0|P=40 disc=0 time=13.0 mark=- line=- count=- room=82.0",
        "min resize|en24|-|1.0|P=40 disc=27 time=20.0 mark=11.0 line=- count=- room=56.5",
        "min resize|en24|-|1.3|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|en24|-|2.0|P=40 disc=0 time=13.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh12|-|1.0|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh12|-|1.3|P=40 disc=0 time=18.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh12|-|2.0|P=40 disc=0 time=13.0 mark=- line=- count=- room=82.0",
        "min resize|zh12w|-|1.0|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh12w|-|1.3|P=40 disc=0 time=14.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh12w|-|2.0|P=40 disc=0 time=13.0 mark=- line=- count=- room=82.0",
        "min resize|zh24|-|1.0|P=40 disc=27 time=20.0 mark=11.0 line=- count=- room=56.5",
        "min resize|zh24|-|1.3|P=40 disc=0 time=20.0 mark=11.0 line=- count=- room=82.0",
        "min resize|zh24|-|2.0|P=40 disc=0 time=13.0 mark=11.0 line=- count=- room=82.0",
        "gallery393 2x1|en12|-|1.0|P=63 disc=32 time=21.0 mark=11.0 line=\"Work\"@14.0 count=- room=65.5",
        "gallery393 2x1|en12|-|1.3|P=63 disc=0 time=21.0 mark=11.0 line=\"Work\"@14.0 count=- room=93.5",
        "gallery393 2x1|en12|-|2.0|P=63 disc=0 time=13.0 mark=11.0 line=- count=- room=93.5",
        "gallery393 2x1|en12w|-|1.0|P=63 disc=0 time=23.0 mark=11.0 line=\"Work\"@14.0 count=- room=93.5",
        "gallery393 2x1|en12w|-|1.3|P=63 disc=0 time=19.0 mark=11.0 line=\"Work\"@14.0 count=- room=93.5",
        "gallery393 2x1|en12w|-|2.0|P=63 disc=0 time=10.0 mark=10.0 line=- count=- room=93.5",
        "gallery393 2x1|en24|-|1.0|P=63 disc=43 time=22.0 mark=11.0 line=\"Work\"@14.0 count=- room=60.0",
        "gallery393 2x1|en24|-|1.3|P=63 disc=32 time=18.0 mark=11.0 line=\"Work\"@14.0 count=- room=65.5",
        "gallery393 2x1|en24|-|2.0|P=63 disc=0 time=17.0 mark=11.0 line=- count=- room=93.5",
        "gallery393 2x1|zh12|-|1.0|P=63 disc=32 time=19.0 mark=11.0 line=\"上班\"@14.0 count=- room=65.5",
        "gallery393 2x1|zh12|-|1.3|P=63 disc=0 time=18.0 mark=11.0 line=\"上班\"@14.0 count=- room=93.5",
        "gallery393 2x1|zh12|-|2.0|P=63 disc=0 time=10.0 mark=10.0 line=- count=- room=93.5",
        "gallery393 2x1|zh12w|-|1.0|P=63 disc=0 time=23.0 mark=11.0 line=\"上班\"@14.0 count=- room=93.5",
        "gallery393 2x1|zh12w|-|1.3|P=63 disc=0 time=17.0 mark=11.0 line=- count=- room=93.5",
        "gallery393 2x1|zh12w|-|2.0|P=63 disc=0 time=17.0 mark=- line=- count=- room=93.5",
        "gallery393 2x1|zh24|-|1.0|P=63 disc=43 time=22.0 mark=11.0 line=\"上班\"@14.0 count=- room=60.0",
        "gallery393 2x1|zh24|-|1.3|P=63 disc=32 time=18.0 mark=11.0 line=- count=- room=65.5",
        "gallery393 2x1|zh24|-|2.0|P=63 disc=0 time=17.0 mark=11.0 line=- count=- room=93.5",
        "oneui-4x6 2x1|en12w|day|1.0|P=80 disc=52 time=23.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=84.0",
        "oneui-4x6 2x1|en12w|day|1.3|P=80 disc=32 time=19.0 mark=11.0 line=\"Thu\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|en12w|day|2.0|P=80 disc=0 time=15.0 mark=11.0 line=\"Thu\"@12.0 count=- room=124.0",
        "oneui-4x6 2x1|zh12w|day|1.0|P=80 disc=32 time=25.0 mark=11.5 line=\"週四·上班\"@14.0 count=- room=94.0",
        "oneui-4x6 2x1|zh12w|day|1.3|P=80 disc=0 time=25.0 mark=11.5 line=\"週四·上班\"@14.0 count=- room=124.0",
        "oneui-4x6 2x1|zh12w|day|2.0|P=80 disc=0 time=13.0 mark=11.0 line=\"週四\"@12.0 count=- room=124.0",
        "oneui-5x6 2x1|en12w|day|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|en12w|day|1.3|P=67 disc=0 time=20.0 mark=11.0 line=\"Thu\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|en12w|day|2.0|P=67 disc=0 time=10.0 mark=10.0 line=\"Thu\"@12.0 count=- room=95.5",
        "oneui-5x6 2x1|zh12w|day|1.0|P=67 disc=0 time=24.0 mark=11.0 line=\"週四·上班\"@14.0 count=- room=95.5",
        "oneui-5x6 2x1|zh12w|day|1.3|P=67 disc=0 time=18.0 mark=11.0 line=\"週四·上班\"@13.5 count=- room=95.5",
        "oneui-5x6 2x1|zh12w|day|2.0|P=67 disc=0 time=12.0 mark=- line=\"週四\"@12.0 count=- room=95.5",
        "pixel 2x1|en12w|day|1.0|P=62 disc=0 time=22.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=89.0",
        "pixel 2x1|en12w|day|1.3|P=62 disc=0 time=18.0 mark=11.0 line=\"Thu\"@14.0 count=- room=89.0",
        "pixel 2x1|en12w|day|2.0|P=62 disc=0 time=10.0 mark=- line=\"Thu\"@12.0 count=- room=89.0",
        "pixel 2x1|zh12w|day|1.0|P=62 disc=0 time=22.0 mark=11.0 line=\"週四·上班\"@14.0 count=- room=89.0",
        "pixel 2x1|zh12w|day|1.3|P=62 disc=0 time=16.0 mark=11.0 line=\"週四·上班\"@13.0 count=- room=89.0",
        "pixel 2x1|zh12w|day|2.0|P=62 disc=0 time=10.0 mark=- line=\"週四\"@12.0 count=- room=89.0",
        "hyperos 2x1|en12w|day|1.0|P=77 disc=32 time=22.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=80.5",
        "hyperos 2x1|en12w|day|1.3|P=77 disc=0 time=24.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=109.5",
        "hyperos 2x1|en12w|day|2.0|P=77 disc=0 time=13.0 mark=11.0 line=\"Thu\"@13.0 count=- room=109.5",
        "hyperos 2x1|zh12w|day|1.0|P=77 disc=32 time=20.0 mark=11.0 line=\"週四·上班\"@14.0 count=- room=80.5",
        "hyperos 2x1|zh12w|day|1.3|P=77 disc=0 time=22.0 mark=11.0 line=\"週四·上班\"@14.0 count=- room=109.5",
        "hyperos 2x1|zh12w|day|2.0|P=77 disc=0 time=10.0 mark=- line=\"週四·上班\"@12.0 count=- room=109.5",
        "compact 2x1|en12w|day|1.0|P=44 disc=30 time=22.0 mark=11.0 dayIn line=- count=- room=119.0",
        "compact 2x1|en12w|day|1.3|P=44 disc=30 time=18.0 mark=11.0 dayIn line=- count=- room=119.0",
        "compact 2x1|en12w|day|2.0|P=44 disc=0 time=11.0 mark=11.0 dayIn line=- count=- room=146.0",
        "compact 2x1|zh12w|day|1.0|P=44 disc=30 time=22.0 mark=11.0 dayIn line=- count=- room=119.0",
        "compact 2x1|zh12w|day|1.3|P=44 disc=0 time=22.0 mark=11.0 dayIn line=- count=- room=146.0",
        "compact 2x1|zh12w|day|2.0|P=44 disc=0 time=10.0 mark=10.0 dayIn line=- count=- room=146.0",
        "gallery393 2x1|en12w|day|1.0|P=63 disc=0 time=23.0 mark=11.0 line=\"Thu · Work\"@14.0 count=- room=93.5",
        "gallery393 2x1|en12w|day|1.3|P=63 disc=0 time=19.0 mark=11.0 line=\"Thu\"@14.0 count=- room=93.5",
        "gallery393 2x1|en12w|day|2.0|P=63 disc=0 time=10.0 mark=10.0 line=\"Thu\"@12.0 count=- room=93.5",
        "gallery393 2x1|zh12w|day|1.0|P=63 disc=0 time=23.0 mark=11.0 line=\"週四·上班\"@14.0 count=- room=93.5",
        "gallery393 2x1|zh12w|day|1.3|P=63 disc=0 time=17.0 mark=11.0 line=\"週四·上班\"@13.5 count=- room=93.5",
        "gallery393 2x1|zh12w|day|2.0|P=63 disc=0 time=10.0 mark=- line=\"週四\"@12.0 count=- room=93.5",
        "oneui-5x6 3x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=113.0",
        "oneui-5x6 3x1|en12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=113.0",
        "oneui-5x6 3x1|en12|count|2.0|P=80 disc=32 time=20.0 mark=11.0 line=- count=- room=123.0",
        "oneui-5x6 3x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=113.0",
        "oneui-5x6 3x1|zh12|count|1.3|P=80 disc=52 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=113.0",
        "oneui-5x6 3x1|zh12|count|2.0|P=80 disc=0 time=24.0 mark=11.0 line=- count=- room=153.0",
        "pixel 3x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=- room=111.0",
        "pixel 3x1|en12|count|1.3|P=80 disc=52 time=28.0 mark=13.0 line=\"Work\"@14.0 count=- room=111.0",
        "pixel 3x1|en12|count|2.0|P=80 disc=32 time=20.0 mark=11.0 line=- count=- room=121.0",
        "pixel 3x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=111.0",
        "pixel 3x1|zh12|count|1.3|P=80 disc=52 time=26.0 mark=12.0 line=\"上班\"@14.0 count=- room=111.0",
        "pixel 3x1|zh12|count|2.0|P=80 disc=0 time=24.0 mark=11.0 line=- count=- room=151.0",
        "oneui-4x6 3x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in 8\u00a0h 30\u00a0m room=170.0",
        "oneui-4x6 3x1|en12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in\u00a08h room=170.0",
        "oneui-4x6 3x1|en12|count|2.0|P=80 disc=52 time=28.0 mark=13.0 line=- count=- room=170.0",
        "oneui-4x6 3x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=8\u2060小\u2060時\u2060後 room=170.0",
        "oneui-4x6 3x1|zh12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=170.0",
        "oneui-4x6 3x1|zh12|count|2.0|P=80 disc=52 time=27.0 mark=12.5 line=- count=- room=170.0",
        "oneui-5x6 4x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in 8\u00a0h 30\u00a0min room=193.0",
        "oneui-5x6 4x1|en12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in\u00a08h room=193.0",
        "oneui-5x6 4x1|en12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=193.0",
        "oneui-5x6 4x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=8\u00a0小\u2060時\u00a030\u00a0分\u2060後 room=193.0",
        "oneui-5x6 4x1|zh12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=193.0",
        "oneui-5x6 4x1|zh12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=193.0",
        "pixel 4x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in 8\u00a0h 30\u00a0min room=184.0",
        "pixel 4x1|en12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in\u00a08h room=184.0",
        "pixel 4x1|en12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=184.0",
        "pixel 4x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=8\u2060小\u2060時\u206030\u2060分\u2060後 room=184.0",
        "pixel 4x1|zh12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=184.0",
        "pixel 4x1|zh12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=184.0",
        "oneui-4x6 4x1|en12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in 8\u00a0h 30\u00a0min room=260.0",
        "oneui-4x6 4x1|en12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"Work\"@14.0 count=in 8\u00a0h 30\u00a0min room=260.0",
        "oneui-4x6 4x1|en12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=260.0",
        "oneui-4x6 4x1|zh12|count|1.0|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=8\u00a0小\u2060時\u00a030\u00a0分\u2060鐘\u2060後 room=260.0",
        "oneui-4x6 4x1|zh12|count|1.3|P=80 disc=52 time=29.0 mark=13.5 line=\"上班\"@14.0 count=- room=260.0",
        "oneui-4x6 4x1|zh12|count|2.0|P=80 disc=52 time=29.0 mark=13.5 line=- count=- room=260.0")
    fun run() {
        for (group in listOf("-", "day", "count")) {
            val rows = TABLE.map { it.split('|') }.filter { it[2] == group }
            val title = when (group) {
                "-" -> "drop: 2x1 cells x en12 / en24 / zh12 / zh24 x font 1.0 / 1.3 / 2.0 (exact plans)"
                "day" -> "drop: a ring > 24 h away keeps its day word (label line, else on the time line) at 1.0 / 1.3 / 2.0"
                else -> "drop: 3x1 / 4x1 countdown beside the time (long -> short -> absent), yielding to the label line"
            }
            T.case(title) {
                for (r in rows) {
                    val c = cell(r[0]); val f = FMTS.first { it.name == r[1] }; val fs = r[3].toFloat()
                    val i = when (group) {
                        "-" -> inp(f.zh, f.h12, f.digits)
                        "day" -> inp(f.zh, f.h12, f.digits, day = if (f.zh) "週四" else "Thu")
                        else -> variant("count", f)
                    }
                    plans++
                    T.eq(WidgetPillRules.plan(c.w, c.h, i, Fit.m(fs, f.zh)).toString(), r[4], "${r[0]} ${r[1]} f${r[3]}")
                }
            }
        }
        T.case("drop order: the disc goes before the digits fall under 22, the digits under 18 only without a disc") {
            for (r in TABLE.map { it.split('|') }) {
                val p = Regex("disc=(\\d+) time=([0-9.]+)").find(r[4])!!
                val disc = p.groupValues[1].toInt(); val sp = p.groupValues[2].toFloat()
                val c = cell(r[0]); val g = WidgetPillRules.geo(c.w, c.h)
                if (g.compact) continue
                if (disc == g.disc && sp < Math.min(22f, WidgetPillRules.timeMax(g.p)) && r[2] != "count") T.fail("${r.take(4)}: full disc at $sp")
                if (disc == 32 && disc != g.disc && sp < 18f) T.fail("${r.take(4)}: 32 dp disc at $sp")
            }
        }
    }
}

object InvariantCases {
    val LOST = listOf(
        "oneui-5x6 2x1|zh12|date|1.8",
        "oneui-5x6 2x1|zh12w|date|1.8",
        "oneui-5x6 2x1|zh24|date|1.8",
        "oneui-5x6 2x1|zh12|date|2.0",
        "oneui-5x6 2x1|zh12w|date|2.0",
        "oneui-5x6 2x1|zh24|date|2.0",
        "oneui-5x6 2x1 lo|zh12|date|1.8",
        "oneui-5x6 2x1 lo|zh12w|date|1.8",
        "oneui-5x6 2x1 lo|zh24|date|1.8",
        "oneui-5x6 2x1 lo|zh12|date|2.0",
        "oneui-5x6 2x1 lo|zh12w|date|2.0",
        "oneui-5x6 2x1 lo|zh24|date|2.0",
        "oneui-5x6 2x1 hi|zh12|date|2.0",
        "oneui-5x6 2x1 hi|zh12w|date|2.0",
        "oneui-5x6 2x1 hi|zh24|date|2.0",
        "oneui-5x5 2x1 tall|zh12|date|1.8",
        "oneui-5x5 2x1 tall|zh12w|date|1.8",
        "oneui-5x5 2x1 tall|zh24|date|1.8",
        "oneui-5x5 2x1 tall|zh12|date|2.0",
        "oneui-5x5 2x1 tall|zh12w|date|2.0",
        "oneui-5x5 2x1 tall|zh24|date|2.0",
        "pixel 2x1|zh12|date|1.8",
        "pixel 2x1|zh12w|date|1.8",
        "pixel 2x1|zh24|date|1.8",
        "pixel 2x1|zh12|date|2.0",
        "pixel 2x1|zh12w|date|2.0",
        "pixel 2x1|zh24|date|2.0",
        "pixel 2x1 hi|zh12|date|2.0",
        "pixel 2x1 hi|zh12w|date|2.0",
        "pixel 2x1 hi|zh24|date|2.0",
        "compact 2x1|zh12w|date|2.0",
        "compact 2x1|zh24|date|2.0",
        "min resize|zh12w|date|1.15",
        "min resize|zh24|date|1.15",
        "min resize|en12w|date|1.3",
        "min resize|en24|date|1.3",
        "min resize|zh12|date|1.3",
        "min resize|zh12w|date|1.3",
        "min resize|zh24|date|1.3",
        "min resize|en12|date|1.5",
        "min resize|en12w|date|1.5",
        "min resize|en24|date|1.5",
        "min resize|zh12|date|1.5",
        "min resize|zh12w|date|1.5",
        "min resize|zh24|date|1.5",
        "min resize|en12|date|1.8",
        "min resize|en12w|day|1.8",
        "min resize|en12w|date|1.8",
        "min resize|en12w|paused|1.8",
        "min resize|en24|day|1.8",
        "min resize|en24|date|1.8",
        "min resize|en24|paused|1.8",
        "min resize|zh12|date|1.8",
        "min resize|zh12w|day|1.8",
        "min resize|zh12w|date|1.8",
        "min resize|zh12w|paused|1.8",
        "min resize|zh24|day|1.8",
        "min resize|zh24|date|1.8",
        "min resize|zh24|paused|1.8",
        "min resize|en12|day|2.0",
        "min resize|en12|date|2.0",
        "min resize|en12|paused|2.0",
        "min resize|en12w|day|2.0",
        "min resize|en12w|date|2.0",
        "min resize|en12w|paused|2.0",
        "min resize|en24|day|2.0",
        "min resize|en24|date|2.0",
        "min resize|en24|paused|2.0",
        "min resize|zh12|day|2.0",
        "min resize|zh12|date|2.0",
        "min resize|zh12|paused|2.0",
        "min resize|zh12w|day|2.0",
        "min resize|zh12w|date|2.0",
        "min resize|zh12w|paused|2.0",
        "min resize|zh24|day|2.0",
        "min resize|zh24|date|2.0",
        "min resize|zh24|paused|2.0",
        "gallery 2x1|zh12|date|1.8",
        "gallery 2x1|zh12w|date|1.8",
        "gallery 2x1|zh24|date|1.8",
        "gallery 2x1|en12|date|2.0",
        "gallery 2x1|en12w|date|2.0",
        "gallery 2x1|en24|date|2.0",
        "gallery 2x1|zh12|day|2.0",
        "gallery 2x1|zh12|date|2.0",
        "gallery 2x1|zh12|paused|2.0",
        "gallery 2x1|zh12w|day|2.0",
        "gallery 2x1|zh12w|date|2.0",
        "gallery 2x1|zh12w|paused|2.0",
        "gallery 2x1|zh24|day|2.0",
        "gallery 2x1|zh24|date|2.0",
        "gallery 2x1|zh24|paused|2.0",
        "gallery 3x1|zh12|date|2.0",
        "gallery 3x1|zh24|date|2.0",
        "gallery393 2x1|zh12|date|1.8",
        "gallery393 2x1|zh12w|date|1.8",
        "gallery393 2x1|zh24|date|1.8",
        "gallery393 2x1|zh12|date|2.0",
        "gallery393 2x1|zh12w|date|2.0",
        "gallery393 2x1|zh24|date|2.0")
    fun run() {
        val lost = ArrayList<String>()
        var n = 0
        T.case("invariants: 6048 plans: whole or absent, inside the outline, floors 10 / 12, label <= digits, marker <= digits") {
            for (c in CELLS) for (fs in FONTS) for (f in FMTS) for (vn in VARIANTS) {
                val i = variant(vn, f); val m = Fit.m(fs, f.zh)
                val p = WidgetPillRules.plan(c.w, c.h, i, m); n++
                val tag = "${c.name}|${f.name}|$vn|$fs"
                val g = p.geo
                val rows = ArrayList<Pair<Float, Float>>()
                p.line?.let { rows.add(m.text(it, p.lineSp) to m.lineH(it, p.lineSp)) }
                val cw = p.count?.let { WidgetPillRules.COUNT_GAP + m.body(it, WidgetPillRules.COUNT_SP) } ?: 0f
                rows.add(WidgetPillRules.timeW(i, m, p.timeSp, p.mark, p.dayInTime) + cw to WidgetPillRules.timeH(i, m, p.timeSp, p.mark))
                val inset = if (i.day != null && (p.line != null || p.dayInTime)) WidgetPillRules.RELAXED_INSET else WidgetPillRules.V_INSET
                if (!rows.all { it.first <= g.col(p.disc) }) T.fail("$tag: a line wider than its column (would be cut: never \"…\")")
                if (!WidgetPillRules.fitsV(g, g.start(p.disc), rows, inset)) T.fail("$tag: outside the pill / over P - $inset")
                if (p.timeSp < 10f) T.fail("$tag: time ${p.timeSp}")
                if (p.line != null && p.lineSp < 12f) T.fail("$tag: label ${p.lineSp}")
                if (p.line != null && p.lineSp > p.timeSp && i.day == null) T.fail("$tag: label ${p.lineSp} > digits ${p.timeSp}")
                if (p.mark && p.markSp > p.timeSp) T.fail("$tag: marker over the digits")
                if (p.disc != 0 && p.disc != g.disc && p.disc != 32) T.fail("$tag: disc ${p.disc}")
                if (p.disc != 0 && p.icon < 18) T.fail("$tag: glyph ${p.icon}")
                if (g.compact && (p.line != null || p.count != null)) T.fail("$tag: compact form has one line")
                val day = i.day
                val ln = p.line
                if (day != null && !p.dayInTime && !(ln != null && (ln.contains(day) || i.named.any { ln.contains(it) }))) lost += tag
            }
            T.eq(n, 6048, "plans")
        }
        T.case("the required day word is lost only at font >= 1.8 or at the 110 x 40 minimum (exact list, TalkBack keeps it)") {
            T.eq(lost.size, LOST.size, "lost count")
            T.eq(lost.toSet(), LOST.toSet(), "lost plans")
            for (x in lost) { val q = x.split('|'); if (q[3].toFloat() < 1.8f && q[0] != "min resize") T.fail("$x: lost below 1.8") }
        }
    }
}

object StateCases {
    val EMPTY = listOf(
        "oneui-4x6 2x1|en|No alarms on|Tap to add|1.0|P=80 disc=52 head=\"No alarms on\"@12.5 sub=@12.5 room=84.0",
        "oneui-4x6 2x1|en|No alarms on|Tap to add|1.3|P=80 disc=0 head=\"No alarms on\"@14.0 sub=@13.0 room=124.0",
        "oneui-4x6 2x1|en|No alarms on|Tap to add|2.0|P=80 disc=52 head=- sub=- room=84.0",
        "oneui-4x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=80 disc=32 head=\"沒有開啟的鬧鐘\"@12.5 sub=@12.5 room=94.0",
        "oneui-4x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=80 disc=0 head=\"沒有開啟的鬧鐘\"@13.0 sub=@13.0 room=124.0",
        "oneui-4x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=80 disc=52 head=- sub=- room=84.0",
        "oneui-4x6 2x1|en|Group off|Tap to open|1.0|P=80 disc=52 head=\"Group off\"@14.0 sub=@13.0 room=84.0",
        "oneui-4x6 2x1|en|Group off|Tap to open|1.3|P=80 disc=52 head=\"Group off\"@13.5 sub=- room=84.0",
        "oneui-4x6 2x1|en|Group off|Tap to open|2.0|P=80 disc=0 head=\"Group off\"@13.0 sub=- room=124.0",
        "oneui-4x6 2x1|zh|群組已關閉|點一下開啟|1.0|P=80 disc=52 head=\"群組已關閉\"@14.0 sub=@13.0 room=84.0",
        "oneui-4x6 2x1|zh|群組已關閉|點一下開啟|1.3|P=80 disc=52 head=\"群組已關閉\"@12.0 sub=@12.0 room=84.0",
        "oneui-4x6 2x1|zh|群組已關閉|點一下開啟|2.0|P=80 disc=0 head=\"群組已關閉\"@11.5 sub=- room=124.0",
        "oneui-5x6 2x1|en|No alarms on|Tap to add|1.0|P=67 disc=0 head=\"No alarms on\"@14.0 sub=@13.0 room=95.5",
        "oneui-5x6 2x1|en|No alarms on|Tap to add|1.3|P=67 disc=0 head=\"No alarms on\"@11.0 sub=- room=95.5",
        "oneui-5x6 2x1|en|No alarms on|Tap to add|2.0|P=67 disc=46 head=- sub=- room=60.5",
        "oneui-5x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=67 disc=0 head=\"沒有開啟的鬧鐘\"@13.0 sub=@13.0 room=95.5",
        "oneui-5x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=67 disc=0 head=\"沒有開啟的鬧鐘\"@10.0 sub=- room=95.5",
        "oneui-5x6 2x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=67 disc=46 head=- sub=- room=60.5",
        "oneui-5x6 2x1|en|Group off|Tap to open|1.0|P=67 disc=46 head=\"Group off\"@12.5 sub=- room=60.5",
        "oneui-5x6 2x1|en|Group off|Tap to open|1.3|P=67 disc=0 head=\"Group off\"@14.0 sub=@13.0 room=95.5",
        "oneui-5x6 2x1|en|Group off|Tap to open|2.0|P=67 disc=0 head=\"Group off\"@10.0 sub=- room=95.5",
        "oneui-5x6 2x1|zh|群組已關閉|點一下開啟|1.0|P=67 disc=32 head=\"群組已關閉\"@12.5 sub=@12.5 room=67.5",
        "oneui-5x6 2x1|zh|群組已關閉|點一下開啟|1.3|P=67 disc=0 head=\"群組已關閉\"@14.0 sub=@13.0 room=95.5",
        "oneui-5x6 2x1|zh|群組已關閉|點一下開啟|2.0|P=67 disc=46 head=- sub=- room=60.5",
        "pixel 2x1|en|No alarms on|Tap to add|1.0|P=62 disc=0 head=\"No alarms on\"@13.5 sub=@13.0 room=89.0",
        "pixel 2x1|en|No alarms on|Tap to add|1.3|P=62 disc=0 head=\"No alarms on\"@10.0 sub=- room=89.0",
        "pixel 2x1|en|No alarms on|Tap to add|2.0|P=62 disc=42 head=- sub=- room=56.0",
        "pixel 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=62 disc=0 head=\"沒有開啟的鬧鐘\"@12.0 sub=@12.0 room=89.0",
        "pixel 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=62 disc=42 head=- sub=- room=56.0",
        "pixel 2x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=62 disc=42 head=- sub=- room=56.0",
        "pixel 2x1|en|Group off|Tap to open|1.0|P=62 disc=32 head=\"Group off\"@12.5 sub=- room=61.0",
        "pixel 2x1|en|Group off|Tap to open|1.3|P=62 disc=0 head=\"Group off\"@14.0 sub=@12.0 room=89.0",
        "pixel 2x1|en|Group off|Tap to open|2.0|P=62 disc=42 head=- sub=- room=56.0",
        "pixel 2x1|zh|群組已關閉|點一下開啟|1.0|P=62 disc=0 head=\"群組已關閉\"@14.0 sub=@13.0 room=89.0",
        "pixel 2x1|zh|群組已關閉|點一下開啟|1.3|P=62 disc=0 head=\"群組已關閉\"@13.0 sub=@13.0 room=89.0",
        "pixel 2x1|zh|群組已關閉|點一下開啟|2.0|P=62 disc=42 head=- sub=- room=56.0",
        "hyperos 2x1|en|No alarms on|Tap to add|1.0|P=77 disc=32 head=\"No alarms on\"@12.0 sub=@12.0 room=80.5",
        "hyperos 2x1|en|No alarms on|Tap to add|1.3|P=77 disc=0 head=\"No alarms on\"@12.5 sub=@12.5 room=109.5",
        "hyperos 2x1|en|No alarms on|Tap to add|2.0|P=77 disc=52 head=- sub=- room=70.5",
        "hyperos 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=77 disc=0 head=\"沒有開啟的鬧鐘\"@14.0 sub=@13.0 room=109.5",
        "hyperos 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=77 disc=0 head=\"沒有開啟的鬧鐘\"@11.5 sub=- room=109.5",
        "hyperos 2x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=77 disc=52 head=- sub=- room=70.5",
        "hyperos 2x1|en|Group off|Tap to open|1.0|P=77 disc=52 head=\"Group off\"@14.0 sub=@12.5 room=70.5",
        "hyperos 2x1|en|Group off|Tap to open|1.3|P=77 disc=32 head=\"Group off\"@13.0 sub=- room=80.5",
        "hyperos 2x1|en|Group off|Tap to open|2.0|P=77 disc=0 head=\"Group off\"@11.5 sub=- room=109.5",
        "hyperos 2x1|zh|群組已關閉|點一下開啟|1.0|P=77 disc=52 head=\"群組已關閉\"@13.5 sub=@13.0 room=70.5",
        "hyperos 2x1|zh|群組已關閉|點一下開啟|1.3|P=77 disc=0 head=\"群組已關閉\"@14.0 sub=@13.0 room=109.5",
        "hyperos 2x1|zh|群組已關閉|點一下開啟|2.0|P=77 disc=0 head=\"群組已關閉\"@10.5 sub=- room=109.5",
        "oneui-4x6 3x1|en|No alarms on|Tap to add|1.0|P=80 disc=52 head=\"No alarms on\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|en|No alarms on|Tap to add|1.3|P=80 disc=52 head=\"No alarms on\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|en|No alarms on|Tap to add|2.0|P=80 disc=52 head=\"No alarms on\"@12.5 sub=@12.5 room=170.0",
        "oneui-4x6 3x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=80 disc=52 head=\"沒有開啟的鬧鐘\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=80 disc=52 head=\"沒有開啟的鬧鐘\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=80 disc=32 head=\"沒有開啟的鬧鐘\"@12.0 sub=- room=180.0",
        "oneui-4x6 3x1|en|Group off|Tap to open|1.0|P=80 disc=52 head=\"Group off\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|en|Group off|Tap to open|1.3|P=80 disc=52 head=\"Group off\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|en|Group off|Tap to open|2.0|P=80 disc=52 head=\"Group off\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|zh|群組已關閉|點一下開啟|1.0|P=80 disc=52 head=\"群組已關閉\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|zh|群組已關閉|點一下開啟|1.3|P=80 disc=52 head=\"群組已關閉\"@14.0 sub=@13.0 room=170.0",
        "oneui-4x6 3x1|zh|群組已關閉|點一下開啟|2.0|P=80 disc=52 head=\"群組已關閉\"@14.0 sub=- room=170.0",
        "compact 2x1|en|No alarms on|Tap to add|1.0|P=44 disc=30 head=\"No alarms on\"@14.0 sub=- room=119.0",
        "compact 2x1|en|No alarms on|Tap to add|1.3|P=44 disc=30 head=\"No alarms on\"@13.5 sub=- room=119.0",
        "compact 2x1|en|No alarms on|Tap to add|2.0|P=44 disc=0 head=\"No alarms on\"@11.0 sub=- room=146.0",
        "compact 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=44 disc=30 head=\"沒有開啟的鬧鐘\"@14.0 sub=- room=119.0",
        "compact 2x1|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=44 disc=30 head=\"沒有開啟的鬧鐘\"@12.5 sub=- room=119.0",
        "compact 2x1|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=44 disc=0 head=\"沒有開啟的鬧鐘\"@10.0 sub=- room=146.0",
        "compact 2x1|en|Group off|Tap to open|1.0|P=44 disc=30 head=\"Group off\"@14.0 sub=- room=119.0",
        "compact 2x1|en|Group off|Tap to open|1.3|P=44 disc=30 head=\"Group off\"@14.0 sub=- room=119.0",
        "compact 2x1|en|Group off|Tap to open|2.0|P=44 disc=30 head=\"Group off\"@12.5 sub=- room=119.0",
        "compact 2x1|zh|群組已關閉|點一下開啟|1.0|P=44 disc=30 head=\"群組已關閉\"@14.0 sub=- room=119.0",
        "compact 2x1|zh|群組已關閉|點一下開啟|1.3|P=44 disc=30 head=\"群組已關閉\"@14.0 sub=- room=119.0",
        "compact 2x1|zh|群組已關閉|點一下開啟|2.0|P=44 disc=0 head=\"群組已關閉\"@12.0 sub=- room=146.0",
        "min resize|en|No alarms on|Tap to add|1.0|P=40 disc=0 head=\"No alarms on\"@12.0 sub=- room=82.0",
        "min resize|en|No alarms on|Tap to add|1.3|P=40 disc=27 head=- sub=- room=56.5",
        "min resize|en|No alarms on|Tap to add|2.0|P=40 disc=27 head=- sub=- room=56.5",
        "min resize|zh|沒有開啟的鬧鐘|點一下新增|1.0|P=40 disc=0 head=\"沒有開啟的鬧鐘\"@11.0 sub=- room=82.0",
        "min resize|zh|沒有開啟的鬧鐘|點一下新增|1.3|P=40 disc=27 head=- sub=- room=56.5",
        "min resize|zh|沒有開啟的鬧鐘|點一下新增|2.0|P=40 disc=27 head=- sub=- room=56.5",
        "min resize|en|Group off|Tap to open|1.0|P=40 disc=0 head=\"Group off\"@14.0 sub=- room=82.0",
        "min resize|en|Group off|Tap to open|1.3|P=40 disc=0 head=\"Group off\"@13.0 sub=- room=82.0",
        "min resize|en|Group off|Tap to open|2.0|P=40 disc=27 head=- sub=- room=56.5",
        "min resize|zh|群組已關閉|點一下開啟|1.0|P=40 disc=0 head=\"群組已關閉\"@14.0 sub=- room=82.0",
        "min resize|zh|群組已關閉|點一下開啟|1.3|P=40 disc=0 head=\"群組已關閉\"@12.0 sub=- room=82.0",
        "min resize|zh|群組已關閉|點一下開啟|2.0|P=40 disc=27 head=- sub=- room=56.5")
    fun run() {
        T.case("states: label-line forms en (normal, > 24 h, skip before next, same-clock skip, paused, snoozed, wake-up check, held, unlabeled)") {
            fun f(i: Input) = WidgetPillRules.forms(i)
            T.eq(f(inp(false, true, "9:45", rel = "Today")), listOf("Work", "Today"), "normal")
            T.eq(f(inp(false, true, "9:45", day = "Thu")), listOf("Thu · Work", "Thu"), "> 24 h: the weekday leads")
            T.eq(f(inp(false, true, "9:45", cues = listOf("Skips 6:30 AM"), rel = "Today")),
                listOf("Skips 6:30 AM · Work", "Skips 6:30 AM", "Work", "Today"), "skip before the next ring: a cue, never the big time")
            T.eq(f(inp(false, true, "6:30", day = "Fri", cues = listOf("Skipping tomorrow", "Skipping Thu", "Skips Thu"))),
                listOf("Fri · Skipping tomorrow · Work", "Fri · Skipping Thu · Work", "Fri · Skips Thu · Work", "Fri · Skipping tomorrow",
                    "Fri · Skipping Thu", "Fri · Skips Thu", "Fri · Work", "Fri"), "same-clock skip")
            T.eq(f(inp(false, true, "9:45", day = "Thu", cues = listOf("Paused until Thu", "Resumes Thu"), named = setOf("Paused until Thu", "Resumes Thu"))),
                listOf("Paused until Thu · Work", "Resumes Thu · Work", "Paused until Thu", "Resumes Thu", "Thu · Work", "Thu"), "paused: a cue naming the day gets no day before it")
            T.eq(f(inp(false, true, "9:54", cues = listOf("Snoozed"), rel = "Today")), listOf("Snoozed · Work", "Snoozed", "Work", "Today"), "snoozed")
            T.eq(f(inp(false, true, "9:45", cues = listOf("Wake-up check", "Still up?"), rel = "Today")),
                listOf("Wake-up check · Work", "Still up? · Work", "Wake-up check", "Still up?", "Work", "Today"), "wake-up check")
            T.eq(f(inp(false, true, "9:45", cues = listOf("Off"), fallback = false, rel = "Today")), listOf("Off · Work", "Off"), "held: never without Off")
            T.eq(f(inp(false, true, "9:45", label = "Alarm", rel = "Tomorrow")), listOf("Alarm", "Tomorrow"), "unlabeled: the stand-in")
        }
        T.case("states: label-line forms zh-TW (「·」 separator, 上班 / 週四 / 貪睡中 / 已關閉 / 鬧鐘)") {
            fun f(i: Input) = WidgetPillRules.forms(i)
            T.eq(f(inp(true, true, "9:45", rel = "今天")), listOf("上班", "今天"), "normal")
            T.eq(f(inp(true, true, "9:45", day = "週四")), listOf("週四·上班", "週四"), "> 24 h")
            T.eq(f(inp(true, true, "9:54", cues = listOf("貪睡中"), rel = "今天")), listOf("貪睡中·上班", "貪睡中", "上班", "今天"), "snoozed")
            T.eq(f(inp(true, true, "9:45", day = "週四", cues = listOf("暫停至週四", "週四恢復"), named = setOf("暫停至週四", "週四恢復"))),
                listOf("暫停至週四·上班", "週四恢復·上班", "暫停至週四", "週四恢復", "週四·上班", "週四"), "paused")
            T.eq(f(inp(true, true, "9:45", cues = listOf("已關閉"), fallback = false)), listOf("已關閉·上班", "已關閉"), "held")
            T.eq(f(inp(true, true, "9:45", label = "鬧鐘", rel = "明天")), listOf("鬧鐘", "明天"), "unlabeled")
            for (v in VARIANTS) for (fm in FMTS) for (x in f(variant(v, fm)))
                T.check(x.isNotEmpty() && !x.startsWith("·") && !x.endsWith("·") && !x.startsWith(" ") && !x.endsWith(" ")) { "$v ${fm.name}: <$x>" }
        }
        T.case("format matrix: the time row in display order, en 12 h / en 24 h / zh 12 h / zh 24 h, compact day first") {
            T.eq(WidgetPillRules.rowParts(inp(false, true, "9:45")), listOf("9:45", "AM"), "en 12 h")
            T.eq(WidgetPillRules.rowParts(inp(false, false, "21:45")), listOf("21:45"), "en 24 h")
            T.eq(WidgetPillRules.rowParts(inp(true, true, "9:45")), listOf("上午", "9:45"), "zh 12 h: 「上午 9:45」")
            T.eq(WidgetPillRules.rowParts(inp(true, false, "21:45")), listOf("21:45"), "zh 24 h")
            T.eq(WidgetPillRules.rowParts(inp(false, true, "9:45", day = "Thu"), dayIn = true), listOf("Thu", "9:45", "AM"), "en day in the row")
            T.eq(WidgetPillRules.rowParts(inp(true, true, "9:45", day = "週四"), dayIn = true), listOf("週四", "上午", "9:45"), "zh day in the row")
            T.eq(WidgetPillRules.rowParts(inp(false, true, "9:45"), mark = false), listOf("9:45"), "marker dropped")
            // pill_time / pill_mark (§e.1 + C1)
            T.eq(listOf(80, 67, 62, 58, 44, 40).map { WidgetPillRules.timeMax(it) }, listOf(29f, 24f, 22f, 21f, 22f, 20f), "pill_time")
            T.eq(listOf(29f, 24f, 22f, 18f, 10f).map { WidgetPillRules.markSp(it) }, listOf(13.5f, 11f, 11f, 11f, 10f), "pill_mark 0.46x, floor 11, <= digits")
        }
        T.case("day word: a ring more than 24 h away needs it (spec §e.1), exactly 24 h does not") {
            val h = 3_600_000L
            T.eq(WidgetPillRules.needsDay(23 * h), false, "23 h")
            T.eq(WidgetPillRules.needsDay(24 * h), false, "24 h")
            T.eq(WidgetPillRules.needsDay(24 * h + 1), true, "24 h + 1 ms")
            T.eq(WidgetPillRules.needsDay(6 * 24 * h), true, "6 d")
        }
        T.case("empty state: head + sub (whole or absent, sub never above the head), en + zh, at 1.0 / 1.3 / 2.0 (exact plans)") {
            for (r in EMPTY.map { it.split('|') }) {
                val c = cell(r[0]); val zh = r[1] == "zh"
                T.eq(WidgetPillRules.emptyPlan(c.w, c.h, r[2], r[3], Fit.m(r[4].toFloat(), zh)).toString(), r[5], "${r[0]} ${r[2]} f${r[4]}")
            }
            for (c in CELLS) for (fs in FONTS) for ((hd, sb, zh) in listOf(Triple("No alarms on", "Tap to add", false), Triple("沒有開啟的鬧鐘", "點一下新增", true))) {
                val m = Fit.m(fs, zh); val e = WidgetPillRules.emptyPlan(c.w, c.h, hd, sb, m)
                if (e.head != null && m.text(hd, e.headSp) > e.room) T.fail("${c.name} f$fs: head cut")
                if (e.sub && (m.body(sb, e.subSp) > e.room || e.subSp > e.headSp)) T.fail("${c.name} f$fs: sub")
                if (e.head == null && e.sub) T.fail("${c.name} f$fs: sub without head")
            }
        }
    }
}

object UpgradeCases {
    fun run() {
        T.case("upgrade: WidgetKind keeps ALARMS=0 NEXT=1 CLOCK=2 (placed widgets, pin callbacks); NEXT_COMPACT is appended last (C3)") {
            val s = T.src("widget/Widgets.kt")
            val line = s?.lines()?.firstOrNull { it.startsWith("enum class WidgetKind") }
            T.eq(line, "enum class WidgetKind { ALARMS, NEXT, CLOCK, NEXT_COMPACT }", "the enum line (one line: tools/v10_upgrade_test.sh reads it)")
            T.check(T.src("widget/WidgetPinImpl.kt")?.contains("kind.ordinal") == true) { "pin callback still carries the ordinal" }
        }
        T.case("upgrade: WidgetPrefs keys unchanged (t_ c_ a_ x_ ro rg gr) and the preview key per kind name") {
            val p = T.src("widget/WidgetPrefs.kt") ?: ""
            for (k in listOf("\"t_\$widgetId\"", "\"c_\$widgetId\"", "\"a_\$widgetId\"", "\"x_\$widgetId\"", "\"ro\"", "\"rg\"", "\"gr\""))
                T.check(p.contains(k)) { "WidgetPrefs lacks $k" }
            // the generated-preview key is per kind NAME (WidgetPrefs.previewKey / setPreviewKey), so a new kind adds
            // "pv_NEXT_COMPACT" and never reuses an existing kind's key
            T.eq(Regex("\"pv_\\\$\\{kind\\.name\\}\"").findAll(p).count(), 2, "WidgetPrefs pv_\${kind.name} (get + put)")
        }
        T.case("reuse: WidgetPill draws through the shared rules (no fork), measures with BOLD_NUM, sizes in dp") {
            val s = T.src("widget/WidgetPill.kt")
            T.check(s != null) { "WidgetPill.kt missing" }
            for (n in listOf("WidgetPillRules.plan(", "WidgetPillRules.emptyPlan(", "d.nextPlan", "WidgetNext.skipNoteForms(", "WidgetNext.ringCueForms(",
                    "WidgetText.stateForms(", "WidgetCues.nextCues(", "WidgetText.dayNamedForms(", "WidgetNext.nextDesc(", "WidgetText.dayShortOf(",
                    "WidgetText.hm(", "WidgetFit.size(", "WidgetFit.BOLD_NUM", "WidgetFit.until(", "WidgetIntents.edit(", "WidgetIntents.add(",
                    "WidgetIntents.openApp(", "setViewOutlinePreferredRadius(", "R.drawable.ic_w11_alarm", "R.drawable.ic_w11_alarm_off", "R.drawable.ic_w11_snooze"))
                T.check(s?.contains(n) == true) { "WidgetPill lacks $n" }
            T.check(s?.contains("updateAppWidget") != true) { "WidgetPill must not push updates itself (WidgetHost does)" }
            T.check(s?.contains("COMPLEX_UNIT_SP") != true) { "SP text size (F17)" }
            val fit = T.src("widget/WidgetFit.kt") ?: ""
            T.check(fit.contains("val BOLD_NUM")) { "WidgetFit lacks the C1 BOLD_NUM face" }
        }
        // P-R1: every §e.1 state has its drawn form in WidgetPill (source witness; the pure label-line forms of each state
        // are StateCases above): normal, none on, none at all, skipped ring before the next (the REAL next = d.nextPlan,
        // the skip a cue), a pending skip with nothing after it, same-clock skip / paused / day off (the 1.0 cue + state
        // forms), all in off groups, snoozed (zZ glyph), wake-up check, held (Off, disc 60 %, time in container2)
        T.case("states: every §e.1 state maps to a drawn form in WidgetPill (glyph, texts, tap)") {
            val s = T.src("widget/WidgetPill.kt") ?: ""
            val forms = linkedMapOf(
                "normal: the plan's label line + time row" to listOf("WidgetPillRules.plan(", "R.id.w11p_time", "WidgetIntents.edit(ctx, v.alarm.id)"),
                "none on: No alarms on + Tap to add (a new alarm)" to listOf("R.string.w_empty)", "R.string.p11_tap_add", "WidgetIntents.add(ctx)", "R.drawable.ic_w11_alarm_off"),
                "no alarms at all: No alarms + Tap to add" to listOf("R.string.w_empty_none"),
                "all in off groups: Group off + Tap to open" to listOf("R.string.w_grp_off", "R.string.p11_tap_open", "d.groupOff(it)", "WidgetIntents.openApp(ctx)"),
                "skip before the next: the real next ring, the skip as a cue" to listOf("val plan = d.nextPlan", "WidgetNext.skipNoteForms(ctx, d, plan, shown)"),
                "pending skip with nothing after it: Skipped · <when>" to listOf("WidgetCues.NextKind.SKIP_ONLY", "R.string.w_skipped_head"),
                "same-clock skip / paused / day off: the 1.0 state forms" to listOf("WidgetText.stateForms(ctx, d, v)", "WidgetRules.soleCue("),
                "snoozed: the zZ glyph + the snooze cue" to listOf("RingKind.SNOOZE", "R.drawable.ic_w11_snooze", "WidgetNext.ringCueForms(ctx, v, at)"),
                "held: Off, disc at 60 %, the time in container2" to listOf("R.string.w_off", "HELD_DISC_ALPHA = 153", "if (on) 255 else HELD_DISC_ALPHA",
                    "if (on) Ink.Role.ON_CONTAINER else Ink.Role.CONTAINER2"),
                "data not ready: Open Wakelu" to listOf("WidgetText.openApp(ctx)"),
                "TalkBack: one sentence whatever was dropped" to listOf("WidgetNext.nextDesc(ctx, d, v, shown, at,", "R.string.p11_empty_desc"))
            for ((state, needles) in forms) for (n in needles) T.check(s.contains(n)) { "$state: WidgetPill lacks $n" }
            // every visibility is set on every build (a reapplied RemoteViews never inherits another state's views)
            for (id in listOf("w11p_line", "w11p_row", "w11p_sub"))
                T.eq(Regex("setViewVisibility\\(R\\.id\\.$id\\b").findAll(s).count(), 2, "$id visibility set in the ring build and the empty build")
            T.check(s.contains("for (id in intArrayOf(R.id.w11p_day, R.id.w11p_pre, R.id.w11p_post, R.id.w11p_count)) rv.setViewVisibility(id, View.GONE)")) {
                "the empty build hides the day / markers / countdown" }
            T.check(s.contains("rv.setViewVisibility(R.id.w11p_discbox, if (disc > 0) View.VISIBLE else View.GONE)")) { "the disc's visibility follows the plan (geometry)" }
        }
    }
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/v10-pill/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    GeoCases.run()
    DropCases.run()
    InvariantCases.run()
    StateCases.run()
    UpgradeCases.run()
    val secs = (System.nanoTime() - t0) / 1e9
    val ok = T.failures.isEmpty() && T.cases >= 18
    val lines = listOf(
        "V11PILL cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks=${T.checks} checks_failed=${T.failures.size}",
        "V11PILL_DROP plans=${DropCases.plans} cells=${CELLS.size}",
        "TIME %.1f s".format(secs),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val sb = StringBuilder()
    for (l in lines) sb.append(l).append('\n')
    sb.append("\n# cases\n"); for (n in T.names) sb.append(n).append('\n')
    if (T.failures.isNotEmpty()) { sb.append("\n# failures\n"); for (f in T.failures.take(300)) sb.append(f).append('\n') }
    File(out, "summary.txt").writeText(sb.toString())
    print(lines.joinToString("\n") + "\n")
    for (n in T.names) if (n.endsWith("FAILED")) println("CASE $n")
    if (T.failures.isNotEmpty()) { println("FAILURES (first 60):"); for (f in T.failures.take(60)) println("  $f") }
    exitProcess(if (ok) 0 else 1)
}
