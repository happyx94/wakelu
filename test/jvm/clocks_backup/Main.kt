package com.lulabs.wakelu.test.clocks.backup

import java.io.File
import kotlin.system.exitProcess

/*
 * Wakelu 0.4 lane B: backup format v2 ("clocks" section) + migration tests. args[0] = results dir; optional
 * `--data02 <tree's build-jvm/data/results/summary.txt> --data02-base <cases>/<passed>/<failed>` = gate the unchanged 0.2
 * data suite's result (run in the same job, before this module) against the base tree's recorded counts.
 * Expected 0.2-suite difference (D-B1): test/jvm/data BackupCases `decode.err.too-new` feeds a bare version 2 file and
 * expects TOO_NEW; 0.4 reads version 2 (task (d): "v2 without a clocks object but version 2 -> Ok").
 */
val EXPECTED_DATA02_FAILURES = setOf("decode.err.too-new")

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/clocks-backup/results").apply { mkdirs() }
    fun arg(k: String): String? = args.indexOf(k).let { if (it >= 0) args.getOrNull(it + 1) else null }
    val t0 = System.nanoTime()
    try { Cases.run() } catch (t: Throwable) { T.check("group.cases.completed", false) { "threw ${t.stackTraceToString().take(800)}" } }
    Golden.run(stores = 250)
    Diff.run(count = 10_000)
    Fuzz2.run(count = 20_000)

    // ---- the 0.2 data suite (tools/pure_test.sh data, same tree, same job)
    var data02Line = "DATA02 not run in this job (tree + base counts: record.md)"
    var data02Ok = true
    val sumPath = arg("--data02")
    if (sumPath != null) {
        val f = File(sumPath)
        val txt = if (f.isFile) f.readText() else ""
        val m = Regex("DATA cases=(\\d+) passed=(\\d+) failed=(\\d+)").find(txt)
        val rt = Regex("ROUNDTRIP n=(\\d+) failures=(\\d+)").find(txt)
        val fz = Regex("FUZZ n=(\\d+) exceptions=(\\d+)").find(txt)
        val fails = txt.substringAfter("# case failures\n", "").substringBefore("\n\n").lines().filter { it.isNotBlank() }
        val failNames = fails.map { it.substringBefore(":") }.toSet()
        val base = arg("--data02-base")?.split("/")?.mapNotNull { it.toIntOrNull() }
        val cases = m?.groupValues?.get(1)?.toInt()
        data02Ok = m != null && rt != null && fz != null && base != null && base.size == 3 && cases == base[0] &&
            rt.groupValues[2] == "0" && fz.groupValues[2] == "0" && EXPECTED_DATA02_FAILURES.containsAll(failNames) &&
            m.groupValues[3].toInt() == fails.size
        data02Line = if (m == null) "DATA02 summary missing at $sumPath" else
            "DATA02 cases=${m.groupValues[1]} passed=${m.groupValues[2]} failed=${m.groupValues[3]} " +
                "(base ${base?.let { "cases=${it.getOrNull(0)} passed=${it.getOrNull(1)} failed=${it.getOrNull(2)}" } ?: "?"}); " +
                "roundtrip failures=${rt?.groupValues?.get(2)} fuzz exceptions=${fz?.groupValues?.get(2)}; " +
                "failed cases=${failNames.sorted()} (expected by D-B1: ${EXPECTED_DATA02_FAILURES.sorted()}) -> ${if (data02Ok) "as expected" else "UNEXPECTED"}"
    }

    val secs = (System.nanoTime() - t0) / 1_000_000_000.0
    val failed = T.failures.size
    val ok = failed == 0 && T.cases >= 60 &&
        Golden.n >= 200 && Golden.diffs == 0 && Golden.decDiffs == 0 &&
        Diff.mismatches == 0 && Diff.n == 10_000 &&
        Fuzz2.n == 20_000 && Fuzz2.exceptions == 0 && Fuzz2.rtFailures == 0 && Fuzz2.reencodeFailures == 0 &&
        data02Ok
    val lines = listOf(
        "BACKUP2 cases=${T.cases} passed=${T.passed} failed=$failed",
        "GOLDEN n=${Golden.n} diffs=${Golden.diffs} (250 random stores x ${Golden.SETS.size} v1 section sets x pretty/compact vs the base encoder; decode n=${Golden.decN} diffs=${Golden.decDiffs})",
        "DIFF n=${Diff.n} mismatches=${Diff.mismatches} skipped-intended=${Diff.skipped} (mutated 0.2 files: decode == base decode)",
        "ROUNDTRIP2 n=${Fuzz2.rtN} failures=${Fuzz2.rtFailures}",
        "FUZZ n=${Fuzz2.n} exceptions=${Fuzz2.exceptions} (mutated-ok=${Fuzz2.mutatedOk} reencode-failures=${Fuzz2.reencodeFailures})",
        data02Line,
        "TIME %.1f s".format(secs),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val detail = StringBuilder()
    for (l in lines) detail.append(l).append('\n')
    if (T.failures.isNotEmpty()) { detail.append("\n# case failures\n"); T.failures.take(200).forEach { detail.append(it.take(1500)).append('\n') } }
    if (Golden.examples.isNotEmpty()) { detail.append("\n# golden diffs\n"); Golden.examples.forEach { detail.append(it).append('\n') } }
    if (Diff.examples.isNotEmpty()) { detail.append("\n# decode differential\n"); Diff.examples.forEach { detail.append(it).append('\n') } }
    if (Fuzz2.examples.isNotEmpty()) { detail.append("\n# fuzz\n"); Fuzz2.examples.forEach { detail.append(it).append('\n') } }
    File(out, "summary.txt").writeText(detail.toString())
    print(detail)
    if (!ok) exitProcess(1)
}
