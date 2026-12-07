package com.lulabs.wakelu.test.v10fxf

import java.io.File
import kotlin.system.exitProcess

// Wakelu 1.0 lane FXF (device-QA fixes for RC4) JVM tests:
//   F1 (MUST)  a timing edit / switch-on is a FRESH ARMING: it rings at the definition's first time after now, even when
//              a clock change left the watermark in the future (engine; exact QE-V repro + property test + consequences)
//   F1 UI      the editor's "Alarm in ..." / "won't ring" prediction uses the ring the scheduler arms (source witness)
//   F2 (SHOULD) after a zone hop the Missed notice keeps "· time zone changed" when the ring's PRE-hop instant was after
//              the boot (alarm/EventGuards + data/ZoneHop helpers; the TIME_SET rule unchanged)
//   F5 (SHOULD) Select / Reorder / World "Select cities" bars share CollapsingScreen's painted bottom slot (witness)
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
    /** The whole member declaration that starts at [head], expression bodies and `= try { .. } catch { .. }` included:
     *  from [head] up to the next line at the head line's indentation that starts another member / comment. */
    fun decl(s: String?, head: String): String? {
        if (s == null) return null
        val k = s.indexOf(head); if (k < 0) return null
        val ls = s.lastIndexOf('\n', k) + 1
        val indent = s.substring(ls, k).takeWhile { it == ' ' || it == '\t' }
        val starts = listOf("fun ", "private ", "internal ", "public ", "override ", "val ", "var ", "/**", "/*", "//", "@", "}")
        var i = s.indexOf('\n', k)
        while (i >= 0 && i + 1 < s.length) {
            val e = s.indexOf('\n', i + 1).let { if (it < 0) s.length else it }
            val line = s.substring(i + 1, e)
            val lead = line.takeWhile { it == ' ' || it == '\t' }
            if (line.isNotBlank() && lead.length <= indent.length && starts.any { line.substring(lead.length).startsWith(it) })
                return s.substring(k, i)
            i = if (e >= s.length) -1 else e
        }
        return s.substring(k)
    }
    fun need(s: String?, what: String, vararg parts: String) {
        if (s == null) { fail("$what: source missing"); return }
        for (p in parts) check(s.contains(p)) { "$what lacks <$p>" }
    }
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/v10-fxf/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    F1Cases.run()
    F2Cases.run()
    UiCases.run()
    val secs = (System.nanoTime() - t0) / 1e9
    val ok = T.failures.isEmpty() && T.cases >= 15
    val lines = listOf(
        "V10FXF cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks_failed=${T.failures.size}",
        "V10FXF_F1PROP scenarios=${F1Cases.propN} watermarkAhead=${F1Cases.propAhead} ringInStaleWindow=${F1Cases.propWindow}" +
            " mustRing=${F1Cases.propMust} oracleChecked=${F1Cases.oracleN} bad=${F1Cases.propBad}",
        "V10FXF_F2 cases=${F2Cases.n} suffix=${F2Cases.suffix} none=${F2Cases.none}",
        "V10FXF_F2PROP scenarios=${F2Seam.propN} preChecked=${F2Seam.propPre} bad=${F2Seam.propBad}",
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
