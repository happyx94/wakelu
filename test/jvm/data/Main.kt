package com.lulabs.wakelu.test.data

import java.io.File
import kotlin.system.exitProcess

// Lane D (data layer) tests: case groups, the round-trip property and the fuzzers. args[0] = results dir.
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/data/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    val groups: List<Pair<String, () -> Unit>> = listOf(
        "json" to { JsonCases.run() }, "backup" to { BackupCases.run() }, "restore" to { RestoreCases.run() },
        "validation" to { ValidationCases.run() }, "guard" to { GuardCases.run() }, "dedupe-ops" to { DedupeOpsCases.run() },
        "undo-log" to { UndoLogCases.run() }, "deeplinks" to { DeepLinkCases.run() },
        "r5a-must" to { R5aFixCases.run() }, "r5a-should" to { R5aFixCases2.run() }, "r5c" to { R5cFixCases.run() },
    )
    for ((name, body) in groups) {
        try { body() } catch (t: Throwable) { T.check("group.$name.completed", false) { "threw ${t.stackTraceToString().take(600)}" } }
    }
    Props.roundTrip(2000)
    Fuzz.run(jsonCount = 20000, linkCount = 5000, extCount = 5000)
    val secs = (System.nanoTime() - t0) / 1_000_000_000.0
    val failed = T.failures.size
    val ok = failed == 0 && Props.failures == 0 && Fuzz.exceptions == 0 && T.cases >= 350
    val lines = listOf(
        "DATA cases=${T.cases} passed=${T.passed} failed=$failed",
        "ROUNDTRIP n=${Props.n} failures=${Props.failures}",
        "FUZZ n=${Fuzz.n} exceptions=${Fuzz.exceptions}",
        "TIME %.1f s".format(secs),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val detail = StringBuilder()
    for (l in lines) detail.append(l).append('\n')
    if (T.failures.isNotEmpty()) { detail.append("\n# case failures\n"); T.failures.take(200).forEach { detail.append(it).append('\n') } }
    if (Props.examples.isNotEmpty()) { detail.append("\n# round-trip failures\n"); Props.examples.forEach { detail.append(it).append('\n') } }
    if (Fuzz.examples.isNotEmpty()) { detail.append("\n# fuzz exceptions\n"); Fuzz.examples.forEach { detail.append(it).append('\n') } }
    File(out, "summary.txt").writeText(detail.toString())
    print(detail)
    if (!ok) exitProcess(1)
}
