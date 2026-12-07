package com.lulabs.wakelu.test.clocks.rt

import java.io.File
import kotlin.system.exitProcess

// Lane A1 (clocks.rt) JVM tests: the PURE runtime rules (request codes, file codec, notification plan, ring plan,
// AlarmClock intent rules, facade operations). args[0] = results dir. Writes <results>/summary.txt. Exit 1 on failure.
object T {
    var cases = 0; var passed = 0
    val failures = ArrayList<String>()
    val names = ArrayList<String>()
    private var current = ""
    private var currentOk = true

    /** One named case = a group of checks; it passes when every check passes. */
    fun case(name: String, body: () -> Unit) {
        cases++; current = name; currentOk = true; names += name
        try { body() } catch (t: Throwable) { fail("threw ${t.javaClass.simpleName}: ${t.message} @ ${t.stackTrace.take(3).joinToString(" | ")}") }
        if (currentOk) passed++
    }

    fun fail(msg: String) { currentOk = false; failures += "$current: $msg" }
    fun check(cond: Boolean, msg: () -> String) { if (!cond) fail(msg()) }
    fun <A> eq(actual: A, expected: A, what: String) { if (actual != expected) fail("$what: expected <$expected> got <$actual>") }
}

fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: "build-jvm/clocks-rt/results").apply { mkdirs() }
    val t0 = System.nanoTime()
    CodesCases.run()
    DocCases.run()
    NotifCases.run()
    RingCases.run()
    IntentCases.run()
    OpsCases.run()
    D3bCases.run()
    EdgeCases.run()                                     // fix lane F9
    Fx4Cases.run()                                      // FX4 (vc23): REL-S1 / UX-M1 / UX-S2 / REL-N1 N3 N5
    V10FxaCases.run()                                   // 1.0 lane FXA: P2-S5 measured ring buttons, ...
    val fuzz = OpsFuzz.run(3_000)
    // F9 (N-7): real edge delivery; the production rule must pass, the pre-fix rule and each half-fix must be caught
    val edges = OpsFuzzEdges.run(3_000, OpsFuzzEdges.PROD)
    val mInt5 = OpsFuzzEdges.run(3_000, OpsFuzzEdges.INT5)
    val mNoStart = OpsFuzzEdges.run(3_000, OpsFuzzEdges.NO_STARTED)
    val mNoRepo = OpsFuzzEdges.run(3_000, OpsFuzzEdges.NO_REPO)
    val secs = (System.nanoTime() - t0) / 1e9
    val mutantsCaught = mInt5.failures > 0 && mNoStart.failures > 0 && mNoRepo.failures > 0
    val ok = T.failures.isEmpty() && T.cases >= 40 && fuzz.failures == 0 && edges.failures == 0 && mutantsCaught
    fun e(x: OpsFuzzEdges.Result) = "sequences=${x.sequences} steps=${x.steps} commits=${x.commits} failures=${x.failures} p1=${x.p1} p2=${x.p2}"
    val lines = listOf(
        "CLOCKS_RT cases=${T.cases} passed=${T.passed} failed=${T.cases - T.passed} checks_failed=${T.failures.size}",
        "OPSFUZZ sequences=${fuzz.sequences} ops=${fuzz.ops} failures=${fuzz.failures} rings=${fuzz.rings} timeouts=${fuzz.timeouts} skipUiDeleted=${fuzz.skipDeleted}" +
            " alarmEdges=${fuzz.alarmEdges} missedUnheard=${fuzz.unheard} missedWhileAlarm=${fuzz.capMisses} procRestarts=${fuzz.restarts}",
        "OPSFUZZ_EDGES policy=PROD seed=${OpsFuzzEdges.SEED} ${e(edges)} alarmStarts=${edges.starts} startsNoRepo=${edges.startsNoRepo}" +
            " endsResolve=${edges.endsResolve} endsPrune=${edges.endsPrune} repoSignals=${edges.repoSignals} repoCommits=${edges.repoCommits}" +
            " audibleChecks=${edges.audibleChecks} missed=${edges.missed}",
        "OPSFUZZ_EDGES_MUTANTS INT5(${e(mInt5)}) NO_STARTED(${e(mNoStart)}) NO_REPO(${e(mNoRepo)}) caught=$mutantsCaught",
        "FX4 storeReadCombos=64 ringPressedContrastMin=%.2f".format(Fx4Cases.minPressed),
        "V10FXA ringCombos=${V10FxaCases.ringCombos} ringWraps=${V10FxaCases.ringWraps} oldRuleWraps=${V10FxaCases.oldRuleWraps}",
        "TIME %.1f s".format(secs),
        if (ok) "RESULT OK" else "RESULT FAIL",
    )
    val sb = StringBuilder()
    for (l in lines) sb.append(l).append('\n')
    sb.append("\n# cases\n"); for (n in T.names) sb.append(n).append('\n')
    if (T.failures.isNotEmpty()) { sb.append("\n# failures\n"); for (f in T.failures.take(200)) sb.append(f).append('\n') }
    if (fuzz.samples.isNotEmpty()) { sb.append("\n# fuzz failures\n"); for (f in fuzz.samples) sb.append(f).append('\n') }
    if (edges.samples.isNotEmpty()) { sb.append("\n# edge fuzz failures (PROD)\n"); for (f in edges.samples) sb.append(f).append('\n') }
    for ((nm, x) in listOf("INT5" to mInt5, "NO_STARTED" to mNoStart, "NO_REPO" to mNoRepo)) {
        sb.append("\n# mutant $nm samples (expected to fail)\n"); for (f in x.samples.take(3)) sb.append(f).append('\n')
    }
    File(out, "summary.txt").writeText(sb.toString())
    print(lines.joinToString("\n") + "\n")
    if (T.failures.isNotEmpty()) { println("FAILURES:"); for (f in T.failures.take(40)) println("  $f") }
    if (fuzz.samples.isNotEmpty()) { println("FUZZ FAILURES:"); for (f in fuzz.samples.take(10)) println("  $f") }
    if (edges.samples.isNotEmpty()) { println("EDGE FUZZ FAILURES (PROD):"); for (f in edges.samples.take(10)) println("  $f") }
    for ((nm, x) in listOf("INT5" to mInt5, "NO_STARTED" to mNoStart, "NO_REPO" to mNoRepo))
        if (x.samples.isNotEmpty()) println("MUTANT $nm first failure (expected): ${x.samples.first().take(600)}")
    exitProcess(if (ok) 0 else 1)
}
