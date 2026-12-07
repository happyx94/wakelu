package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingOutcome
import java.io.File

/* Randomized property test: engine-driven simulation vs the brute-force oracle simulation, plus invariants. */

class PropStats {
    var invariantChecks = 0L
    val outcomes = HashMap<RingOutcome, Int>()
    val actions = HashMap<ActType, Int>()
    var ringsTaipei = 0L
    var dstOverlapMain = 0L
    var dstGapMain = 0L
    var dstSeriesAcross = 0L
    var dstSnoozeAcross = 0L
    var skipsSet = 0L
    var dismissUpcoming = 0L
    var hops = 0L
    var prunes = 0L
    val kinds = HashMap<com.lulabs.wakelu.engine.RingKind, Int>()
    var snoozeTies = 0L
}

fun runProperty(scenarios: Int, seed: Long, dir: File): PropReport {
    val t0 = System.currentTimeMillis()
    val from = z("2026-10-10T00:00Z") / M
    val to = z("2027-05-05T00:00Z") / M
    val tables = mapOf(LA to ZoneTable(LA, from, to), TPE to ZoneTable(TPE, from, to))
    val tTables = System.currentTimeMillis() - t0
    val stats = PropStats()
    var compared = 0L
    var failures = 0
    var crashes = 0
    var minutes = 0L
    var scenariosWithHop = 0
    var longScenarios = 0
    var maxRings = 0
    val fail = StringBuilder()
    for (i in 0 until scenarios) {
        val sc = Gen.scenario(seed + i)
        if (sc.acts.any { it.type == ActType.HOP }) scenariosWithHop++
        if (sc.start < z("2026-11-01T08:00Z") && sc.end > z("2027-03-14T11:00Z")) longScenarios++
        try {
            val es = EngineSim(sc, stats)
            val elog = es.run()
            val os = OracleSim(sc, tables)
            val olog = os.run()
            minutes += os.minutes
            val n = maxOf(elog.size, olog.size)
            var diff = -1
            for (k in 0 until n) if (elog.getOrNull(k) != olog.getOrNull(k)) { diff = k; break }
            compared += if (diff < 0) elog.size.toLong() else diff.toLong()
            if (elog.size > maxRings) maxRings = elog.size
            if (diff >= 0 || es.violations.isNotEmpty()) {
                failures++
                if (failures <= 5) {
                    fail.append("=== FAIL scenario #$i ").append(sc.describe())
                    if (diff >= 0) {
                        fail.append("first difference at ring #$diff\n")
                        for (k in maxOf(0, diff - 4)..minOf(n - 1, diff + 4)) {
                            fail.append("  [$k] engine ${elog.getOrNull(k)}\n  [$k] oracle ${olog.getOrNull(k)}\n")
                        }
                    }
                    es.violations.forEach { fail.append("  INVARIANT $it\n") }
                }
            }
        } catch (e: Throwable) {
            failures++
            crashes++
            if (failures <= 5) fail.append("=== CRASH scenario #$i ").append(sc.describe()).append("  $e\n")
                .append(e.stackTrace.take(8).joinToString("\n") { "    at $it" }).append('\n')
        }
    }
    val lines = ArrayList<String>()
    lines += "PROP scenarios=$scenarios baseSeed=$seed (scenario i uses seed baseSeed+i) failures=$failures crashes=$crashes"
    lines += "PROP rings compared (engine log == oracle log, entry by entry) = $compared; max rings in one scenario = $maxRings"
    lines += "PROP oracle UTC minutes scanned = $minutes; scenarios with a zone hop = $scenariosWithHop; hops applied = ${stats.hops}"
    lines += "PROP actions applied: " + ActType.values().joinToString(" ") { "$it=${stats.actions[it] ?: 0}" }
    lines += "PROP ring outcomes: " + RingOutcome.values().joinToString(" ") { "$it=${stats.outcomes[it] ?: 0}" }
    lines += "PROP DST coverage (LA): MAIN 01:xx first pass of 2026-11-01 overlap=${stats.dstOverlapMain}, MAIN 02:xx at the " +
        "2027-03-14 gap (10:00Z)=${stats.dstGapMain}, SERIES across a transition=${stats.dstSeriesAcross}, " +
        "SNOOZE across a transition=${stats.dstSnoozeAcross}; rings while in Asia/Taipei=${stats.ringsTaipei}"
    lines += "PROP invariant checks=${stats.invariantChecks}; skips set=${stats.skipsSet}; dismissUpcoming applied=" +
        "${stats.dismissUpcoming}; pruneStale changes=${stats.prunes} (oracle tables ${tTables} ms)"
    lines += "PROP ring kinds (engine): " + stats.kinds.entries.sortedBy { it.key.name }.joinToString(" ") { "${it.key}=${it.value}" } +
        "; MAIN/SERIES rings at the same instant as a pending snooze (snooze consumed)=${stats.snoozeTies}" +
        "; long scenarios spanning both transitions=$longScenarios"
    val sw = instantSweep()
    if (sw.mismatches > 0) { failures++; fail.append("=== instantFor sweep mismatches\n").append(sw.sample.joinToString("\n")).append('\n') }
    lines += "PROP instantFor sweep (every local minute, LA/Taipei/London/Lord Howe) compared=${sw.compared} " +
        "mismatches=${sw.mismatches} (gap minutes=${sw.gapMinutes}, overlap minutes=${sw.overlapMinutes})"
    lines += if (failures == 0) "PROP OK" else "PROP FAILED (details: prop_failures.txt)"
    File(dir, "prop_failures.txt").writeText(if (failures == 0) "none\n" else fail.toString())
    return PropReport(failures == 0, lines)
}
