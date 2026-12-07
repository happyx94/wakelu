package com.lulabs.wakelu.test.link

import java.io.File
import kotlin.system.exitProcess

// Lane L (Wakelu Link module) JVM tests. args[0] = results dir, args[1] = project root (the internal notes).
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/results").apply { mkdirs() }
    val root = File(args.getOrNull(1) ?: ".")
    val t0 = System.nanoTime()
    val groups: List<Pair<String, () -> Unit>> = listOf(
        "wire" to { WireCases.run() }, "policy" to { PolicyCases.run() }, "plan" to { PlanCases.run() },
        "misc" to { MiscCases.run(root) }, "strings" to { StringsCases.run(root) }, "security" to { SecurityCases.run() },
        "mirror" to { MirrorCases.run() }, "reliability" to { ReliabilityCases.run() }, "l5" to { L5Cases.run() }, "l6" to { L6Cases.run() },
        "l7" to { L7Cases.run(root) }, "l8" to { L8Cases.run(root) }, "fx2" to { FX2Cases.run(root) },
        "l4" to { L4Cases.run(root) },   // 0.4 lane l4 (Phase B): doc version 1 only, sync doc never CLOCKS
        "fxc" to { FxcCases.run(root) },   // 1.0 lane FXC: SHOULD-R1 PushTrust, Link carry-over NITs, no-credentials
    )
    for ((name, body) in groups) {
        try { body() } catch (t: Throwable) { T.check("group.$name.completed", false) { "threw ${t.stackTraceToString().take(900)}" } }
    }
    val secs = (System.nanoTime() - t0) / 1_000_000_000.0
    val failed = T.failures.size
    val ok = failed == 0 && T.cases >= 250
    val sb = StringBuilder()
    sb.append("LINK cases=${T.cases} passed=${T.passed} failed=$failed\n")
    sb.append("GROUPS " + T.groupCounts.entries.joinToString(" ") { "${it.key}=${it.value}" } + "\n")
    sb.append("PLAN-FUZZ batches=${PlanCases.fuzzBatches} commands=${PlanCases.fuzzCommands}\n")
    sb.append("TIME %.1f s\n".format(secs))
    sb.append(if (ok) "RESULT OK\n" else "RESULT FAIL\n")
    if (T.failures.isNotEmpty()) { sb.append("\n# failures\n"); T.failures.take(200).forEach { sb.append(it.take(1500)).append('\n') } }
    File(out, "summary.txt").writeText(sb.toString())
    print(sb)
    if (!ok) exitProcess(1)
}
