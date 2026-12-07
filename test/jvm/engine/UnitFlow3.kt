package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests, part 6: clock changes, isFinished, pruneStale, time-zone hops, performance sanity. */

fun hopCases(t: Suite) {
    t.case("onClockChanged forward jump: nothing in the past rings (no phantom)") {
        val s = Engine.onClockChanged(st(D1 - 60 * M), D1 + 3 * 60 * M)
        eq(D1 + 3 * 60 * M, s.watermark); eq(main0(daily(), D1 + DAY), pend(daily(), s))
    }
    t.case("onClockChanged backward jump: nothing already done re-rings") {
        val s = Engine.onClockChanged(st(D1), D1 - 2 * 60 * M)
        eq(D1, s.watermark); eq(main0(daily(), D1 + DAY), pend(daily(), s))
    }
    t.case("onClockChanged keeps a pending snooze") {
        val s = Engine.onClockChanged(st(D1).copy(snoozeUntil = D1 + 9 * M, snoozeOccurrence = D1), D1 + 2 * M)
        eq(D1 + 9 * M, s.snoozeUntil); eq(RingKind.SNOOZE, pend(daily(), s)?.kind)
    }
    t.case("isFinished: repeating never; one-off true after its ring, false while pending") {
        eq(false, Engine.isFinished(daily(), null, st(D1 + 5 * DAY), LA))
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        eq(false, Engine.isFinished(a, null, st(D1 - 60 * M), LA))
        eq(true, Engine.isFinished(a, null, st(D1).copy(snoozeOccurrence = D1), LA))
        eq(false, Engine.isFinished(a, null, st(D1).copy(snoozeOccurrence = D1, snoozeUntil = D1 + 5 * M), LA))
    }
    t.case("pruneStale clears a stale skip and pause, keeps active ones") {
        val a = daily().copy(skipOccurrence = D1 - DAY, pausedUntil = day("2026-11-09"))
        val p = Engine.pruneStale(a, D1, LA)
        eq(0L, p.skipOccurrence); eq(null, p.pausedUntil)
        val b = daily().copy(skipOccurrence = D1 + DAY, pausedUntil = day("2026-11-12"))
        eq(b, Engine.pruneStale(b, D1, LA))
    }
    t.case("pruneStale keeps a skip whose series is still running") {
        val a = daily(series = Series(10, 3)).copy(skipOccurrence = D1)
        eq(D1, Engine.pruneStale(a, D1 + 15 * M, LA).skipOccurrence)
        eq(0L, Engine.pruneStale(a, D1 + 30 * M, LA).skipOccurrence)
    }
    t.case("pruneStale pause is stale only from the start of that date + series span") {
        val a = daily(23, 50, series = Series(20, 3)).copy(pausedUntil = day("2026-11-11"))
        eq(day("2026-11-11"), Engine.pruneStale(a, lt(LA, 2026, 11, 11, 0, 30), LA).pausedUntil)
        eq(null, Engine.pruneStale(a, lt(LA, 2026, 11, 11, 1, 0), LA).pausedUntil)
    }
    t.case("pruneStale state-aware never clears what still matters") {
        val a = daily().copy(skipOccurrence = D1)
        val s = st(D1 - DAY)
        eq(D1, Engine.pruneStale(a, s, D1 + 60 * M, LA).skipOccurrence, "watermark still before the skip")
        eq(0L, Engine.pruneStale(a, st(D1 + M), D1 + 60 * M, LA).skipOccurrence)
        eq(main0(a, D1 + DAY), pend(Engine.pruneStale(a, s, D1 + 60 * M, LA), s))
    }
    t.case("zone hop LA -> Taipei keeps hh:mm local") {
        val s = Engine.onClockChanged(Engine.onRingFired(daily(), st(D1 - M), main0(daily(), D1)), D1 + 60 * M)
        eqT(lt(TPE, 2026, 11, 11, 7, 0), pend(daily(), s, zone = TPE)?.at)
        eqT(z("2026-11-10T23:00Z"), pend(daily(), s, zone = TPE)?.at)
    }
    t.case("zone hop Taipei -> LA rings the same local date again in the new zone") {
        val r = main0(daily(), lt(TPE, 2026, 11, 11, 7, 0))
        val s = Engine.onClockChanged(Engine.onRingFired(daily(), st(r.at - M), r), z("2026-11-11T00:00Z"))
        eqT(lt(LA, 2026, 11, 11, 7, 0), pend(daily(), s, zone = LA)?.at)
    }
    t.case("zone hop with a running one-off series: pinned, no second main ring") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, series = Series(30, 2))
        val (a1, s1) = fireResolve(a, st(D1 - 60 * M), main0(a, D1), RingOutcome.DISMISS)
        var cur = a1
        var s = Engine.onClockChanged(s1, D1 + 10 * M)
        val got = ArrayList<String>()
        while (true) {
            val r = pend(cur, s, zone = TPE) ?: break
            got += "${r.kind}${r.index}@${iso(r.at)}"
            val p = Engine.onRingResolved(cur, null, Engine.onRingFired(cur, s, r), r, RingOutcome.DISMISS, r.at, TPE)
            cur = p.first; s = p.second
        }
        eq(listOf("SERIES1@${iso(D1 + 30 * M)}", "SERIES2@${iso(D1 + 60 * M)}"), got)
        eq(false, cur.enabled)
    }
    t.case("zone hop before a one-off rings: it rings at hh:mm in the new zone") {
        val (a, s0) = Engine.onCreated(Alarm(id = 1, hour = 7, minute = 0), lt(LA, 2026, 11, 10, 6, 0))
        val s = Engine.onClockChanged(s0, lt(LA, 2026, 11, 10, 6, 30))
        eqT(lt(TPE, 2026, 11, 11, 7, 0), pend(a, s, zone = TPE)?.at)
    }
    t.case("performance: 20,000 nextRing calls incl. far pauses stay fast") {
        val alarms = listOf(daily(series = Series(10, 10)), daily(days = 64).copy(pausedUntil = day("2031-01-01")),
            Alarm(id = 1, hour = 5, minute = 5, date = day("2099-02-28")))
        val t0 = System.nanoTime()
        var n = 0
        for (i in 0 until 20_000) {
            if (Engine.nextRing(alarms[i % 3], null, st(0), D1 + i * 7 * M, LA) != null) n++
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        eq(20_000, n); yes(ms < 5_000, "took $ms ms")
    }
}
