package com.lulabs.wakelu.test.v10mode

import java.io.File
import kotlin.system.exitProcess

// Wakelu 1.1 lane M (colour-mode defaults, WIDGET_DESIGN_1.1.md §c.5) JVM tests, run by
// tools/v10_mode_test.sh:
//   ModeCases     M1 default 3 for new widgets, M2 missing-key fallbacks 3 (base + clocks), M3 stored 0/1/2/3 kept
//                 (no migration), M4 restore copies a stored value and keeps a missing key missing, M5 the
//                 index <-> mode maps (Wallpaper colors · Wakelu · Light · Dark = [3, 0, 1, 2]) and their round trips
//   WitnessCases  M6 source / resource witnesses: both config screens and the gallery go through the shared map, pin
//                 fallbacks, strings (EN + zh-TW), backup rules
// args[0] = results dir; -Dwakelu.root=<tree> for the witnesses. Writes <results>/summary.txt. Exit 1 on failure.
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
    val out = File(args.getOrNull(0) ?: "build-jvm/v10-mode/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    ModeCases.run()
    WitnessCases.run()
    val secs = (System.nanoTime() - t0) / 1e9
    val ok = T.failures.isEmpty() && T.cases >= 20
    val lines = listOf(
        "V10MODE cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks_failed=${T.failures.size}",
        "V10MODE_MAP order=${ModeCases.orderSeen} roundTrips=${ModeCases.roundTrips}",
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
