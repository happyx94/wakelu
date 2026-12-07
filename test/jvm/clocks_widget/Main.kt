package com.lulabs.wakelu.test.clocks.widget

import java.io.File
import kotlin.system.exitProcess

// Lane W (clocks.widget) pure tests: Chronometer bases (incl. after a reboot), texts, row choice, layout plans + a
// size-grid property, world clock rules (day words, keys, boundaries, two-hop alarm), contrast, resources, request
// codes, review-fix wave 1 (Fix1Cases), wave 3 (Fix3Cases: RemoteViews containers cleared before addView). args[0] = results dir, args[1] = tree root (default "."). Writes <results>/summary.txt + contrast.txt.
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/clocks-widget/results").apply { mkdirs() }
    val root = File(args.getOrNull(1) ?: ".").absoluteFile
    val t0 = System.nanoTime()
    val times = LinkedHashMap<String, Double>()
    fun timed(name: String, body: () -> Unit) {
        val s = System.nanoTime()
        try { body() } catch (t: Throwable) { T.check("group.$name.completed", false) { "threw ${t.stackTraceToString().take(800)}" } }
        times[name] = (System.nanoTime() - s) / 1e9
    }
    timed("bases") { BaseCases.run() }
    timed("plans") { PlanCases.run() }
    timed("world") { WorldCases.run() }
    timed("contrast") { ContrastCases.run(root) }
    timed("res") { ResCases.run(root) }
    timed("codes") { CodeCases.run() }
    timed("fix1") { Fix1Cases.run(root) }
    timed("fix3") { Fix3Cases.run(root) }
    timed("fx4") { Fx4Cases.run(root) }   // FX4: UX-S3 two-line gate witness
    timed("v10fxa") { V10FxaWidgetCases.run(root) }   // 1.0 lane FXA: P2-N11 zh compact offset + one-line day word
    val secs = (System.nanoTime() - t0) / 1e9
    val failed = T.failures.size
    val ok = failed == 0 && T.cases >= 40
    val lines = listOf(
        "CLOCKS_WIDGET cases=${T.cases} passed=${T.passed} failed=$failed",
        "GRID sizes=${PlanCases.gridSizes} (40..420 x 40..420 dp, 4 dp steps; timer n1..5, presets 15 combos, stopwatch 3, world n1..5)",
        "BOUNDARY samples=${WorldCases.boundarySamples}",
        "CONTRAST pairs=${ContrastCases.pairsChecked} min=%.2f".format(ContrastCases.minRatio),
        "RES en=${ResCases.enCount} zh=${ResCases.zhCount}",
        "CODES widgetIntentsChecked=${CodeCases.idsChecked}",
        "FIX1 offsetsChecked=${Fix1Cases.offsetsChecked} countrySets=${Fix1Cases.countrySets}",
        "FIX3 files=${Fix3Cases.filesScanned} addViews=${Fix3Cases.addsChecked} violations=${Fix3Cases.treeViolations} fixtures=${Fix3Cases.fixtures} reapplyRounds=${Fix3Cases.reapplyRounds}",
        "FX4 checks=${Fx4Cases.checks}",
        "TIME %.1f s (%s)".format(secs, times.entries.joinToString(" ") { "%s=%.2f".format(it.key, it.value) }),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val sb = StringBuilder()
    for (l in lines) sb.append(l).append('\n')
    if (T.failures.isNotEmpty()) { sb.append("FAILURES\n"); for (f in T.failures) sb.append("  ").append(f).append('\n') }
    File(out, "summary.txt").writeText(sb.toString())
    File(out, "contrast.txt").writeText(ContrastCases.table.toString())
    print(sb)
    print(ContrastCases.table)
    exitProcess(if (ok) 0 else 1)
}
