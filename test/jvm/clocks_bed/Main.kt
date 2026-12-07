package com.lulabs.wakelu.test.clocks.bed

import java.io.File
import kotlin.system.exitProcess

// Lane X (clocks.bed) tests: table cases (>= 60) + the brute-force minute-scan oracle (>= 20,000, 0 failures).
// args[0] = results dir; optional: oracle=N (default 20000) seed=S. Writes <results>/summary.txt. Exit 1 on any failure.
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/clocks-bed/results").apply { mkdirs() }
    val opt = args.drop(1).mapNotNull { a -> a.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    val nOracle = opt["oracle"]?.toInt() ?: 20_000
    val seed = opt["seed"]?.toLong() ?: 0x0BED_2026L
    val t0 = System.nanoTime()
    val times = LinkedHashMap<String, Double>()
    fun timed(name: String, body: () -> Unit) {
        val s = System.nanoTime()
        try { body() } catch (t: Throwable) { T.check("group.$name.completed", false) { "threw ${t.stackTraceToString().take(800)}" } }
        times[name] = (System.nanoTime() - s) / 1e9
    }
    timed("cases") { Cases.run() }
    timed("fix1") { Fix1.run() }   // review-fix wave 1: R1-N5 keepPosted + night simulation, R2-S4 / N8 zh strings
    val tableCases = T.cases
    timed("oracle") { Oracle.run(nOracle, seed) }
    timed("probe") { Oracle.mutationProbe() }
    val secs = (System.nanoTime() - t0) / 1e9
    val failed = T.failures.size
    val ok = failed == 0 && tableCases >= 60 && Oracle.failures == 0 && Oracle.n >= nOracle && nOracle >= 20_000 &&
        Oracle.killed.size == Oracle.mutants.size && Oracle.survivors().isEmpty()
    val lines = listOf(
        "BED cases=$tableCases passed=${T.passed} failed=$failed",
        "ORACLE n=${Oracle.n} failures=${Oracle.failures} seed=0x${java.lang.Long.toHexString(seed)}",
        "ORACLE stats ${Oracle.stats()}",
        "PROBE ${Oracle.probeStats()} survivors=${Oracle.survivors()}",
        "FIX1 ${Fix1.stats()}",
        "DATA java=${System.getProperty("java.version")} tzdb=${java.time.zone.ZoneRulesProvider.getVersions("UTC").lastKey()}",
        "TIME %.1f s (%s)".format(secs, times.entries.joinToString(" ") { "%s=%.1f".format(it.key, it.value) }),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val detail = StringBuilder()
    for (l in lines) detail.append(l).append('\n')
    fun section(title: String, items: List<String>) {
        if (items.isEmpty()) return
        detail.append("\n# ").append(title).append('\n')
        items.take(60).forEach { detail.append(it.take(3000)).append('\n') }
    }
    section("case failures", T.failures)
    section("oracle failures (first 25)", Oracle.details)
    File(out, "summary.txt").writeText(detail.toString())
    print(detail)
    if (!ok) exitProcess(1)
}
