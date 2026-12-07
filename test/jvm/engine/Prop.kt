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
    // 0.2 (lane E)
    var hourlyRings = 0L
    var hourlyAcrossDst = 0L
    var skipRingsSet = 0L
    var wakePrompts = 0L
    var wakeReRings = 0L
    var wakeConfirms = 0L
    var wakeCaps = 0L
    var dayOffNotes = 0L
    var sunriseStarts = 0L
    // 0.2 R5b fixes (lane E2)
    var dismissRefused = 0L
    var staleConfirms = 0L
    var skipOverwrites01 = 0L
    // E3 phone-off / late re-arm
    var offPeriods = 0L
    var offClock = 0L
    var offConfirmsDropped = 0L
    var offMissed = 0L
    var offLate = 0L
    var offOnTime = 0L
    var offSuperseded = 0L
    var offWakeMissed = 0L
    var offWakeLate = 0L
    var offSnoozeDue = 0L
    var offHourlyMissed = 0L
    var offHourlyLate = 0L
    var offLatePrompts = 0L
    var offSunriseAtOnce = 0L
    var offSunriseSuppressed = 0L
    var offSkipRingPruned = 0L
    var offMaxSteps = 0L
    // L0-E: timing edits saved while a ring rang (stale rings) / of those, one-offs still on after the answer
    var editsInRing = 0L
    var editsInRingOneOffKept = 0L
    var stalePinHopMains = 0L
    // 0.2.0 lane EZ: values Engine.onZoneChanged changed at a hop
    var hopSkips = 0L
    var hopSkipRings = 0L
    var hopArmed = 0L
    var hopStops = 0L
    // F9 NIT-2: the invariant-only due pass at a hop (EngineSim.hopDueProbe, on a copy): rings it rang / Missed,
    // alarms with a snooze / check pending at the hop, and of those, the ones whose snooze / check that pass kept
    var hopDueRang = 0L
    var hopDueMissed = 0L
    var hopPending = 0L
    var hopPendingKept = 0L
    // F10 SHOULD-1: MISSED rings that kept a snooze pending at a later instant (phone on / at a power-on re-arm)
    var missedSnoozeKept = 0L
    var offMissedSnoozeKept = 0L
    // F12: MISSED rings that kept a wake-up check pending at a later instant (phone on / at a power-on re-arm)
    var missedCheckKept = 0L
    var offMissedCheckKept = 0L
}

fun runProperty(scenarios: Int, seed: Long, dir: File): PropReport {
    val t0 = System.currentTimeMillis()
    val from = z("2026-10-10T00:00Z") / M
    val to = z("2027-05-05T00:00Z") / M
    val tables = mapOf(LA to ZoneTable(LA, from, to), TPE to ZoneTable(TPE, from, to))
    val tTables = System.currentTimeMillis() - t0
    val stats = PropStats()
    val ost = OStats()
    var compared = 0L
    var failures = 0
    var crashes = 0
    var minutes = 0L
    var scenariosWithHop = 0
    var longScenarios = 0
    var maxRings = 0
    var oracleRefused = 0L
    val fail = StringBuilder()
    for (i in 0 until scenarios) {
        val sc = Gen.scenario(seed + i)
        if (sc.acts.any { it.type == ActType.HOP }) scenariosWithHop++
        if (sc.start < z("2026-11-01T08:00Z") && sc.end > z("2027-03-14T11:00Z")) longScenarios++
        try {
            val es = EngineSim(sc, stats)
            val elog = es.run()
            val os = OracleSim(sc, tables, ost)
            val olog = os.run()
            minutes += os.minutes
            oracleRefused += os.refused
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
    val cov = linkedMapOf(
        "dayOffExclusions(oracle)" to ost.dayOffExclusions, "hourlyRings" to stats.hourlyRings,
        "hourlyRingsAcrossDst" to stats.hourlyAcrossDst, "skipRingPasses(oracle)" to ost.skipRingPasses,
        "wakePrompts" to stats.wakePrompts, "wakeReRings" to stats.wakeReRings, "wakeConfirms" to stats.wakeConfirms,
        "wakeCapsHit" to stats.wakeCaps, "dismissRefused(R5b M2)" to stats.dismissRefused,
        "staleConfirms(R5b N2)" to stats.staleConfirms,
    )
    if (Gen.EDIT_IN_RING) { cov["editsInRing(L0-E)"] = stats.editsInRing; cov["editsInRingOneOffKept(L0-E)"] = stats.editsInRingOneOffKept }
    lines += "PROP 0.2 coverage: " + cov.entries.joinToString(" ") { "${it.key}=${it.value}" }
    if (Gen.EDIT_IN_RING) lines += "PROP L0-E: one-off MAIN rings at a stale-answer pin (snooze / check) computed in another zone (LA h:mm DST rules exempt)=${stats.stalePinHopMains}"
    lines += "PROP 0.2 extra: skipRingAt set=${stats.skipRingsSet} dayOffSkip notes=${stats.dayOffNotes} " +
        "sunrise starts=${stats.sunriseStarts} MAIN-over-SERIES same-instant ties(oracle)=${ost.mainOverSeriesTies}"
    lines += "PROP R5b: dismissUpcoming refused engine=${stats.dismissRefused} oracle=$oracleRefused; stale I'm-up " +
        "ignored=${stats.staleConfirms}; 0.1 skipOccurrence overwrites (inherited gap, not a failure)=${stats.skipOverwrites01}"
    if (stats.dismissRefused != oracleRefused) { failures++; fail.append("=== refused dismisses differ: engine ${stats.dismissRefused} oracle $oracleRefused\n") }
    val zero = cov.filterValues { it == 0L }.keys
    if (zero.isNotEmpty()) { failures++; fail.append("=== coverage counters at 0: $zero\n") }
    lines += "PROP 0.2 coverage gate (every counter > 0): ${if (zero.isEmpty()) "OK" else "FAILED $zero"}"
    // E3 phone-off / late re-arm (engine-side counts from EngineSim, oracle-side from the oracle's off scan)
    val offCov = linkedMapOf(
        "offPeriods" to stats.offPeriods, "clockVariant" to stats.offClock, "missed" to stats.offMissed,
        "rungLate" to stats.offLate, "onTime" to stats.offOnTime, "superseded" to stats.offSuperseded,
        "wakeReRingLate" to stats.offWakeLate, "wakeReRingMissed" to stats.offWakeMissed,
        "wakePromptAtOnce" to stats.offLatePrompts, "hourlyMissed" to stats.offHourlyMissed,
        "hourlyLate" to stats.offHourlyLate, "snoozeDue" to stats.offSnoozeDue,
        "skipRingPassedWhileOff(oracle)" to ost.offSkipRingPasses, "skipRingPrunedAfter" to stats.offSkipRingPruned,
        "dayOffExcludedWhileOff(oracle)" to ost.offDayOffExclusions, "sunriseAtOnce" to stats.offSunriseAtOnce,
        "sunriseSuppressedLate" to stats.offSunriseSuppressed, "clockDropped(oracle)" to ost.offClockDropped,
    )
    lines += "PROP E3 phone-off coverage: " + offCov.entries.joinToString(" ") { "${it.key}=${it.value}" }
    lines += "PROP E3 extra: confirms dropped (phone off / check gone)=${stats.offConfirmsDropped}; max fireDue steps in one " +
        "power-on re-arm=${stats.offMaxSteps} (0.1 AlarmScheduler guard = 64 per call)"
    lines += "PROP F10 MISSED rings that kept a later pending snooze (not gated): phone-on=${stats.missedSnoozeKept} " +
        "power-on=${stats.offMissedSnoozeKept}"
    lines += "PROP F12 MISSED rings that kept a later pending check (not gated): phone-on=${stats.missedCheckKept} " +
        "power-on=${stats.offMissedCheckKept}"
    val offZero = offCov.filterValues { it == 0L }.keys
    if (offZero.isNotEmpty()) { failures++; fail.append("=== E3 coverage counters at 0: $offZero\n") }
    lines += "PROP E3 coverage gate (every counter > 0): ${if (offZero.isEmpty()) "OK" else "FAILED $offZero"}"
    // 0.2.0 lane EZ: a hop translates skips / armedAt by wall clock (engine: Engine.onZoneChanged; oracle: its own
    // Oracle.hopTranslate). Off with WAKELU_ZONE_HOP=0 (pre-EZ hop, must reproduce the old ring counts exactly).
    if (Gen.ZONE_HOP) {
        val hopCov = linkedMapOf(
            "skipOccurrence(engine)" to stats.hopSkips, "skip(oracle)" to ost.hopSkips,
            "skipRingAt(engine)" to stats.hopSkipRings, "skipRing(oracle)" to ost.hopSkipRings,
            "armedAt(engine)" to stats.hopArmed, "armedAt(oracle)" to ost.hopArmed,
            "seriesStop(engine)" to stats.hopStops, "stop(oracle)" to ost.hopStops,
        )
        lines += "PROP EZ zone-hop translations: " + hopCov.entries.joinToString(" ") { "${it.key}=${it.value}" } +
            "; plain wall-clock fallbacks(oracle)=${ost.hopWallFallbacks}"
        val hopZero = hopCov.filterValues { it == 0L }.keys
        if (hopZero.isNotEmpty()) { failures++; fail.append("=== EZ zone-hop counters at 0: $hopZero\n") }
        lines += "PROP EZ coverage gate (every counter > 0): ${if (hopZero.isEmpty()) "OK" else "FAILED $hopZero"}"
        lines += "PROP F9 hop due pass (copy, invariant-only, not gated): rang=${stats.hopDueRang} missed=${stats.hopDueMissed} " +
            "pending snooze/check at a hop=${stats.hopPending} kept=${stats.hopPendingKept}"
    } else lines += "PROP EZ zone hop: OFF (WAKELU_ZONE_HOP=0: pre-EZ hop)"
    if (sw.mismatches > 0) { failures++; fail.append("=== instantFor sweep mismatches\n").append(sw.sample.joinToString("\n")).append('\n') }
    lines += "PROP instantFor sweep (every local minute, LA/Taipei/London/Lord Howe) compared=${sw.compared} " +
        "mismatches=${sw.mismatches} (gap minutes=${sw.gapMinutes}, overlap minutes=${sw.overlapMinutes})"
    lines += if (failures == 0) "PROP OK" else "PROP FAILED (details: prop_failures.txt)"
    File(dir, "prop_failures.txt").writeText(if (failures == 0) "none\n" else fail.toString())
    return PropReport(failures == 0, lines)
}
