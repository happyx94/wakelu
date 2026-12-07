package com.lulabs.wakelu.test.v10wc

import java.io.File
import kotlin.system.exitProcess

// Wakelu 1.1 lane WC (clocks-widget polish, WIDGET_DESIGN_1.1.md §e.5 Timer, §e.6 Stopwatch, §e.7 World
// clock, §g previews) JVM witnesses, run by tools/v10_wc_test.sh. The pure suite can't inflate RemoteViews, so these
// read the tree's layouts, drawables, strings and the clocks/widget sources (-Dwakelu.root=<tree>):
//   W1 card padding 16 / 14 / 12 (+ the 4 dp disc-edge rule), root background + clipToOutline
//   W2 type tokens W.T.Tk.* / W.TS.Tk.* in every clocks_wg_* text view, no light face, regular tabular digits measured
//   W3 tabular numerals on every time / lap view
//   W4 discs: 40 dp fill in a 48 dp box, boxes abut (8 dp visual gap), tinted through ClocksInk only
//   W5 roles: paused timer time text2, stopwatch laps / split text2 (no accent), world day line text2 (no accent)
//   W6 preset chips: 32 dp tonal pill in a 48 dp hit row, 12 dp padding, label 13 medium, one line
//   W7 previews: Wallpaper-colors resources only, samples from @string (en + zh-TW), no QA labels, 1.1 padding
//   W8 _sh copies = their source with every @style/W.T. -> W.TS. (nothing else differs)
//   W9 whole-or-absent: state text first, lap line never ellipsizes, only user labels may
//   W10 strings_11wc.xml en = zh names, wc11_ prefix, translated
//   W11 icons: lane A's ic_w11_* + the hand-built ic_w11_sun (one white evenOdd path, not mirrored)
// args[0] = results dir. Writes <results>/summary.txt. Exit 1 on failure.
object T {
    var cases = 0; var passed = 0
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
    fun check(cond: Boolean, msg: () -> String) { if (!cond) fail(msg()) }
    fun <A> eq(actual: A, expected: A, what: String) { if (actual != expected) fail("$what: expected <$expected> got <$actual>") }

    val root: File = File(System.getProperty("wakelu.root") ?: ".")
    fun src(rel: String): String? = File(root, "app/src/main/java/com/lulabs/wakelu/$rel").takeIf { it.isFile }?.readText()
    fun res(rel: String): String? = File(root, "app/src/main/res/$rel").takeIf { it.isFile }?.readText()
    fun resDir(dir: String): List<File> = (File(root, "app/src/main/res/$dir").listFiles() ?: emptyArray()).filter { it.isFile }.sortedBy { it.name }
    /** The text of the block that starts at [head] (balanced braces from the first '{' after it), or null. */
    fun body(s: String?, head: String): String? {
        if (s == null) return null
        val k = s.indexOf(head); if (k < 0) return null
        val open = s.indexOf('{', k); if (open < 0) return null
        var depth = 0
        for (i in open until s.length) {
            when (s[i]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return s.substring(k, i + 1) } }
        }
        return null
    }
    fun need(s: String?, what: String, vararg parts: String) {
        if (s == null) { fail("$what: source missing"); return }
        for (p in parts) check(s.contains(p)) { "$what lacks <$p>" }
    }
    fun never(s: String?, what: String, vararg parts: String) {
        if (s == null) { fail("$what: source missing"); return }
        for (p in parts) check(!s.contains(p)) { "$what still has <$p>" }
    }
    /** <string name="[name]">value</string> of res/[dir]/[file], or null. */
    fun str(dir: String, file: String, name: String): String? =
        res("$dir/$file")?.let { Regex("<string name=\"" + Regex.escape(name) + "\"[^>]*>([^<]*)</string>").find(it)?.groupValues?.get(1) }
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/v10-wc/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    WcCases.run()
    val secs = (System.nanoTime() - t0) / 1e9
    val ok = T.failures.isEmpty() && T.cases >= 20
    val lines = listOf(
        "V10WC cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks_failed=${T.failures.size}",
        "V10WC layouts=${WcCases.layoutsRead} textViews=${WcCases.textViews} shPairs=${WcCases.shPairs}",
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
