package com.lulabs.wakelu.test.clocks.timer

import java.io.File
import kotlin.system.exitProcess

// Lane E1 (clocks.timer) tests: table cases, the timer oracle, the stopwatch property, codec round trip + fuzz.
// args[0] = results dir; optional args: oracle=N stopwatch=N roundtrip=N fuzz=N restore=N (defaults = task.md minimums).
// Writes <results>/summary.txt. Exit 1 on any failure.
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/clocks-timer/results").apply { mkdirs() }
    val opt = args.drop(1).mapNotNull { a -> a.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1].toInt() } }.toMap()
    val nOracle = opt["oracle"] ?: 20_000
    val nSw = opt["stopwatch"] ?: 5_000
    val nRt = opt["roundtrip"] ?: 5_000
    val nFuzz = opt["fuzz"] ?: 20_000
    val nRestore = opt["restore"] ?: 5_000
    val t0 = System.nanoTime()
    val times = LinkedHashMap<String, Double>()
    fun timed(name: String, body: () -> Unit) {
        val s = System.nanoTime()
        try { body() } catch (t: Throwable) { T.check("group.$name.completed", false) { "threw ${t.stackTraceToString().take(600)}" } }
        times[name] = (System.nanoTime() - s) / 1e9
    }
    timed("timebase") { TimeBaseCases.run() }
    timed("timer") { TimerCases.run() }
    timed("presets") { PresetCases.run() }
    timed("stopwatch") { StopwatchCases.run() }
    timed("format") { FormatCases.run() }
    timed("codec") { CodecCases.run() }
    val tableCases = T.cases
    timed("oracle") { TimerOracle.run(nOracle) }
    timed("swprop") { StopwatchProps.run(nSw) }
    timed("roundtrip") { CodecProps.roundTrip(nRt) }
    timed("fuzz") { CodecProps.fuzz(nFuzz) }
    timed("restorefuzz") { CodecProps.restoreFuzz(nRestore) }
    val secs = (System.nanoTime() - t0) / 1e9

    val failed = T.failures.size
    val c = CodecProps
    val ok = failed == 0 && tableCases >= 200 &&
        TimerOracle.failures == 0 && TimerOracle.sequences >= nOracle &&
        StopwatchProps.failures == 0 && StopwatchProps.sequences >= nSw &&
        c.rtFail == 0 && c.fuzzExceptions == 0 && c.fuzzBad == 0 && c.restoreExceptions == 0 && c.restoreBad == 0 && c.engineExceptions == 0
    val lines = listOf(
        "TIMER cases=$tableCases passed=${T.passed} failed=$failed",
        "ORACLE n=${TimerOracle.sequences} failures=${TimerOracle.failures}",
        "STOPWATCH n=${StopwatchProps.sequences} failures=${StopwatchProps.failures}",
        "ROUNDTRIP n=${c.rtN} failures=${c.rtFail}",
        "FUZZ n=${c.fuzzN} exceptions=${c.fuzzExceptions} bad=${c.fuzzBad} engineOnFuzz=${c.engineOnFuzzN} engineExceptions=${c.engineExceptions}",
        "RESTOREFUZZ n=${c.restoreN} exceptions=${c.restoreExceptions} bad=${c.restoreBad}",
        "ORACLE stats ${TimerOracle.stats()}",
        "STOPWATCH stats ${StopwatchProps.stats()}",
        "CODEC stats ${c.stats()}",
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
    section("oracle failures (first 25)", TimerOracle.details)
    section("stopwatch failures (first 25)", StopwatchProps.details)
    section("codec failures (first 30)", c.details)
    File(out, "summary.txt").writeText(detail.toString())
    print(detail)
    if (!ok) exitProcess(1)
}
