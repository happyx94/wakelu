package com.lulabs.wakelu.test.clocks.ui

import java.io.File
import kotlin.system.exitProcess

/*
 * Wakelu 0.4 lane U1: JVM tests for the PURE Timer / Stopwatch tab models (the files named ...Model.kt in
 * clocks/ui/timer and clocks/ui/stopwatch). Run: tools/clocks_ui_test.sh.
 *   FIT   (FitCases.kt)        auto-fit maths for the big digits, incl. font 2.0 on a 393 dp HyperOS + a fuzz
 *   CARD  (TimerCases.kt)      timer cards per phase, list order, header pick, ticker delays + a boundary fuzz
 *   SETUP (SetupCases.kt)      wheel <-> keypad glue, keypad keys / fields, duration words, preset chips, repeat, modes
 *   SW    (StopwatchCases.kt)  laps table, best / worst marks, controls, paging, big time
 *   RES   (ResCases.kt)        fix wave 1: U1 string files (EN = zh, placeholders, full-width zh) + edit_sound drift;
 *                              fix wave 3b: zh " · " spacing
 *   CARRY (CarryCases.kt)      fix wave 3, QA04b-2: the keypad's carried value is replaced by the first key (pre-fix API
 *                              only, so it also runs against the pre-fix model) + a reference-model random test
 *   PROV  (ProvisionalCases.kt) fix wave 3: provisional flag, muted fields, enabled keys, TalkBack string, view wiring
 *   SFIT  (SetupFitCases.kt)   fix wave 3b, QA04b-5: the setup's input fits above the dock on open (font 1.0 / 1.3 / 2.0
 *                              x 360x640 / 393x870 dp x wheel / keypad), edges, fuzz, view wiring; env
 *                              CLOCKS_UI_PREFIX_STANDIN=1 judges the pre-fix behaviour instead (it fails)
 * args[0] = results dir (summary.txt + failures.txt). Exit 0 = every case passed.
 */
object R {
    var pass = 0
    var fail = 0
    private val perGroup = LinkedHashMap<String, IntArray>()
    val failures = ArrayList<String>()
    var group = "?"

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        val g = perGroup.getOrPut(group) { IntArray(2) }
        if (ok) { pass++; g[0]++ } else { fail++; g[1]++; failures.add("$group/$name: ${detail()}") }
    }

    fun <T> eq(name: String, actual: T, expected: T) = check(name, actual == expected) { "expected <$expected> got <$actual>" }

    fun summary(): String {
        val sb = StringBuilder()
        for ((g, c) in perGroup) sb.append(String.format("%-6s pass %4d  fail %d%n", g, c[0], c[1]))
        sb.append("TOTAL  pass ").append(pass).append("  fail ").append(fail).append('\n')
        sb.append(if (fail == 0) "RESULT OK" else "RESULT FAILED").append('\n')
        return sb.toString()
    }
}

fun main(args: Array<String>) {
    val out = File(if (args.isNotEmpty()) args[0] else "build-jvm/clocks-ui/results")
    out.mkdirs()
    val t0 = System.nanoTime()
    R.group = "FIT"; fitCases()
    R.group = "CARD"; timerCases()
    R.group = "SETUP"; setupCases()
    R.group = "CARRY"; carryCases()
    R.group = "SW"; stopwatchCases()
    // the runner's results dir is <tree>/build-jvm/clocks-ui/results
    val root = if (args.size > 1) File(args[1]) else out.absoluteFile.parentFile.parentFile.parentFile
    R.group = "RES"; ResCases.run(root)
    R.group = "PROV"; ProvisionalCases.run(root)
    R.group = "SFIT"; SetupFitCases.run(root)
    R.group = "V10FXA"; V10FxaUiCases.run(root)          // 1.0 lane FXA: P2-S3 presets / Name row above the dock
    val ms = (System.nanoTime() - t0) / 1_000_000
    val s = R.summary() + "run ${ms} ms\n"
    print(s)
    for (f in R.failures.take(60)) println("FAIL $f")
    File(out, "summary.txt").writeText(s)
    File(out, "failures.txt").writeText(R.failures.joinToString("\n") + if (R.failures.isEmpty()) "" else "\n")
    exitProcess(if (R.fail == 0) 0 else 1)
}
