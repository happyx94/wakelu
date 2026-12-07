package com.lulabs.wakelu.test.clocks.world_ui

import java.io.File
import java.time.ZoneId
import kotlin.system.exitProcess

/*
 * Lane U2 JVM tests (Wakelu 0.4 World clock UI text, converter strip marks, list helpers, resource drift).
 * Usage: MainKt <resultsDir> <treeRoot>. Writes <resultsDir>/summary.txt; exit 1 on any failure.
 */
fun main(args: Array<String>) {
    val out = File(if (args.isNotEmpty()) args[0] else "build-jvm/clocks-world-ui/results")
    out.mkdirs()
    R.root = File(if (args.size > 1) args[1] else ".").absoluteFile
    val t0 = System.currentTimeMillis()
    val suites = listOf<Pair<String, () -> Unit>>(
        "ResourceCases" to { ResourceCases.run() },
        "OffsetCases" to { OffsetCases.run() },
        "DayCases" to { DayCases.run() },
        "DstCases" to { DstCases.run() },
        "SpokenCases" to { SpokenCases.run() },
        "ConverterCases" to { ConverterCases.run() },
        "ListCases" to { ListCases.run() },
        "HiddenCases" to { HiddenCases.run() },
        "PickerCases" to { PickerCases.run() },
        "PhraseScanCases" to { PhraseScanCases.run() },
        "PhraseSoftCases" to { PhraseSoftCases.run() },
        "V10FxaCases" to { V10FxaCases.run() },                 // 1.0 lane FXA: P2-S1, P2-N7, P2-S2
    )
    val per = ArrayList<String>()
    for ((n, body) in suites) {
        val c0 = T.cases; val p0 = T.passed
        T.guard("suite $n") { body() }
        per += "$n=${T.passed - p0}/${T.cases - c0}"
    }
    val lines = ArrayList<String>()
    lines += "WORLD_UI cases=${T.cases} passed=${T.passed} failed=${T.failures.size} ms=${System.currentTimeMillis() - t0}"
    lines += "SUITES ${per.joinToString(" ")}"
    lines += "DATA java=${System.getProperty("java.version")} zoneIds=${ZoneId.getAvailableZoneIds().size} " +
        "strings en=${R.en.size} zh=${R.zh.size}"
    val ok = T.failures.isEmpty()
    if (!ok) {
        lines += "FAILURES:"
        T.failures.take(80).forEach { lines += "  $it" }
    }
    lines += if (ok) "RESULT OK" else "RESULT FAIL"
    val text = lines.joinToString("\n") + "\n"
    File(out, "summary.txt").writeText(text)
    print(text)
    if (!ok) exitProcess(1)
}
