package com.lulabs.wakelu.test.engine

import java.io.File
import kotlin.system.exitProcess

/* Entry: com.lulabs.wakelu.test.engine.MainKt <resultsDir> [scenarios] [baseSeed] [unit|prop|all] */
fun main(args: Array<String>) {
    val dir = File(args.getOrNull(0) ?: "build-jvm/engine/results").apply { mkdirs() }
    val scenarios = args.getOrNull(1)?.toIntOrNull() ?: 6000
    val seed = args.getOrNull(2)?.toLongOrNull() ?: 20261108L
    val mode = args.getOrNull(3) ?: "all"
    val out = StringBuilder()
    fun say(s: String) { println(s); out.append(s).append('\n') }
    var ok = true

    val t0 = System.currentTimeMillis()
    val unit = Suite("unit")
    if (mode != "prop") {
        instantCases(unit)
        occurrenceCases(unit)
        unitGroups().forEach { it(unit) }
        say("UNIT cases=${unit.count} passed=${unit.passed} failed=${unit.failed} (${System.currentTimeMillis() - t0} ms)")
        unit.failures.forEach { say("  FAIL $it") }
        if (unit.failed > 0) ok = false
    }

    if (mode != "unit") {
        val t1 = System.currentTimeMillis()
        val rep = runProperty(scenarios, seed, dir)
        rep.lines.forEach { say(it) }
        say("PROP time ${System.currentTimeMillis() - t1} ms")
        if (!rep.ok) ok = false
    }
    say(if (ok) "RESULT OK" else "RESULT FAILED")
    File(dir, "summary.txt").writeText(out.toString())
    if (!ok) exitProcess(1)
}

class PropReport(val ok: Boolean, val lines: List<String>)

