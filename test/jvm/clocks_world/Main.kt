package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CuratedCities
import java.io.File
import java.time.ZoneId
import kotlin.system.exitProcess

/*
 * Lane E2 JVM tests (Wakelu 0.4 world clock core + city search).
 * Usage: MainKt <resultsDir> [quick]   ("quick" = small property sizes for development runs; the coordinator's numbers
 * come from a full run). Writes <resultsDir>/summary.txt; exit 1 on any failure.
 */
fun main(args: Array<String>) {
    val out = File(if (args.isNotEmpty()) args[0] else "build-jvm/clocks-world/results")
    out.mkdirs()
    val quick = args.size > 1 && args[1] == "quick"
    val t0 = System.currentTimeMillis()

    T.guard("suite MathCases") { MathCases.run() }
    T.guard("suite ConverterCases") { ConverterCases.run() }
    T.guard("suite SearchCases") { SearchCases.run() }
    T.guard("suite CuratedCases") { CuratedCases.run() }
    T.guard("suite V10FxaWorldCases") { V10FxaWorldCases.run() }   // 1.0 lane FXA: P2-N5
    val tables = System.currentTimeMillis() - t0

    try { Oracle.run(if (quick) Oracle.QUICK else Oracle.FULL) } catch (t: Throwable) {
        Oracle.lines += "PROPERTY SUITE THREW $t"; Oracle.failures++
    }

    val linkCount = W.links.size
    val lines = ArrayList<String>()
    lines += "WORLD cases=${T.cases} passed=${T.passed} failed=${T.failures.size} ms=$tables"
    lines += Oracle.lines
    lines += "DATA java=${System.getProperty("java.version")} tzdb=${W.tzdbVersion} zoneIds=${ZoneId.getAvailableZoneIds().size} " +
        "links=$linkCount catalogueA=${W.catalogueA.size} catalogueB=${W.catalogueB.size} curatedCities=${CuratedCities.CITIES.size} " +
        "mode=${if (quick) "quick" else "full"}"
    lines += "TIME ms=${System.currentTimeMillis() - t0}"
    val ok = T.failures.isEmpty() && Oracle.failures == 0
    if (!ok) {
        lines += "FAILURES (first 60):"
        T.failures.take(60).forEach { lines += "  $it" }
        Oracle.failureSamples().forEach { lines += "  $it" }
    }
    lines += if (ok) "RESULT OK" else "RESULT FAIL"
    val text = lines.joinToString("\n") + "\n"
    File(out, "summary.txt").writeText(text)
    print(text)
    if (!ok) exitProcess(1)
}
