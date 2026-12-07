package com.lulabs.wakelu.test.v10fxr

import java.io.File
import kotlin.system.exitProcess

// Wakelu 1.0 lane FXR (review fixes for RC2) JVM tests: SEC10-S1 local sound allow-list (every entry point that is
// pure: backup restore, change log, settings, clocks store, timer sound op), SEC10-S2 snooze cap, SEC10-N1 quickboot
// window, REL N3 overtime floor, plus source witnesses for the Android-side wiring (player, pickers, receivers).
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
        if (currentOk) passed++
    }

    fun fail(msg: String) { currentOk = false; failures += "$current: $msg" }
    fun check(cond: Boolean, msg: () -> String) { if (!cond) fail(msg()) }
    fun <A> eq(actual: A, expected: A, what: String) { if (actual != expected) fail("$what: expected <$expected> got <$actual>") }

    val root: File = File(System.getProperty("wakelu.root") ?: ".")
    fun src(rel: String): String? = File(root, "app/src/main/java/com/lulabs/wakelu/$rel").takeIf { it.isFile }?.readText()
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
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/v10-fxr/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    SoundCases.run()
    GuardCases.run()
    FitCases.run()
    WiringCases.run()
    val secs = (System.nanoTime() - t0) / 1e9
    val ok = T.failures.isEmpty() && T.cases >= 15
    val lines = listOf(
        "V10FXR cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks_failed=${T.failures.size}",
        "V10FXR_SOUND refused=${SoundCases.refusedN} kept=${SoundCases.keptN} entryPoints=${SoundCases.entryPoints}" +
            " oldRuleAcceptedRefused=${SoundCases.oldAccepted}/${SoundCases.refusedN}",
        "V10FXR_FIT combos=${FitCases.combos} newClipped=${FitCases.newClipped} oldClipped=${FitCases.oldClipped}" +
            " unchangedAtFs1=${FitCases.unchangedFs1}",
        "TIME %.1f s".format(secs),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val sb = StringBuilder()
    for (l in lines) sb.append(l).append('\n')
    sb.append("\n# fit table (dp; density 2.75, linear sp)\n"); for (r in FitCases.table) sb.append(r).append('\n')
    sb.append("\n# cases\n"); for (n in T.names) sb.append(n).append('\n')
    if (T.failures.isNotEmpty()) { sb.append("\n# failures\n"); for (f in T.failures.take(200)) sb.append(f).append('\n') }
    File(out, "summary.txt").writeText(sb.toString())
    print(lines.joinToString("\n") + "\n")
    for (r in FitCases.table) println("FIT $r")
    if (T.failures.isNotEmpty()) { println("FAILURES:"); for (f in T.failures.take(40)) println("  $f") }
    exitProcess(if (ok) 0 else 1)
}
