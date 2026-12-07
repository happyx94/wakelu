package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests, part 5: ring lifecycle (fire / snooze / resolve / dismissUpcoming), clock changes, prune, zone hops. */

fun snz(a: Alarm, at: Long, occ: Long) = Ring(a.id, at, occ, -1, RingKind.SNOOZE)

/** Fire [r] and resolve it with [o] at [now]. */
fun fireResolve(a: Alarm, s: AlarmState, r: Ring, o: RingOutcome, now: Long = r.at): Pair<Alarm, AlarmState> =
    Engine.onRingResolved(a, null, Engine.onRingFired(a, s, r), r, o, now, LA)

/** Snooze ring after ring until the engine refuses; returns how many snoozes were granted (cap 60). */
fun snoozesGranted(a: Alarm): Int {
    var s = st(D1 - M)
    var r: Ring = main0(a, D1)
    var n = 0
    while (n < 60) {
        val fired = Engine.onRingFired(a, s, r)
        if (!Engine.canSnooze(a, fired, r)) break
        s = Engine.onRingResolved(a, null, fired, r, RingOutcome.SNOOZE, r.at + 30_000, LA).second
        n++
        r = pend(a, s)!!
        eq(RingKind.SNOOZE, r.kind, "snooze ring $n"); eq(D1, r.occurrence)
    }
    return n
}

fun ringFlowCases(t: Suite) {
    t.case("onRingFired: watermark, snooze consumed, counter reset on a new occurrence") {
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 + 3 * M, snoozeCount = 2, snoozeOccurrence = D1 - DAY)
        eq(AlarmState(1, D1, 0L, 0, D1, 0L), Engine.onRingFired(daily(), s0, main0(daily(), D1)))
    }
    t.case("onRingFired: a snooze ring of the same occurrence keeps the counter") {
        val s0 = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeCount = 2, snoozeOccurrence = D1)
        eq(AlarmState(1, D1 + 5 * M, 0L, 2, D1, 0L), Engine.onRingFired(daily(), s0, snz(daily(), D1 + 5 * M, D1)))
    }
    t.case("snooze limit 3") { eq(3, snoozesGranted(daily().copy(snoozeMax = 3))) }
    t.case("snooze limit 5") { eq(5, snoozesGranted(daily().copy(snoozeMax = 5))) }
    t.case("snooze unlimited (-1)") { eq(60, snoozesGranted(daily().copy(snoozeMax = -1))) }
    t.case("snooze off (0 min): canSnooze false, SNOOZE falls back to DISMISS") {
        val a = daily().copy(snoozeMin = 0)
        eq(false, Engine.canSnooze(a, st(D1), main0(a, D1)))
        val (a2, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.SNOOZE)
        eq(0L, s.snoozeUntil); eq(0, s.snoozeCount); eq(main0(a2, D1 + DAY), pend(a2, s))
    }
    t.case("snooze counter resets when a new occurrence rings") {
        val a = daily().copy(snoozeMax = 3)
        val used = st(D1 + 20 * M).copy(snoozeCount = 3, snoozeOccurrence = D1)
        eq(false, Engine.canSnooze(a, used, snz(a, D1 + 15 * M, D1)))
        val next = main0(a, D1 + DAY)
        eq(true, Engine.canSnooze(a, Engine.onRingFired(a, used, next), next))
    }
    t.case("onRingResolved SNOOZE: snoozeUntil = now + snoozeMin, count + 1, next ring is the snooze") {
        val a = daily().copy(snoozeMin = 10)
        val (_, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.SNOOZE, D1 + 42_000)
        eq(D1 + 42_000 + 10 * M, s.snoozeUntil); eq(1, s.snoozeCount); eq(D1, s.snoozeOccurrence)
        eq(snz(a, D1 + 42_000 + 10 * M, D1), pend(a, s))
    }
    t.case("onRingResolved DISMISS: snooze cleared, the series continues") {
        val a = daily(series = Series(10, 2))
        val (_, s) = fireResolve(a, st(D1 - M).copy(snoozeUntil = D1 + 4 * M), main0(a, D1), RingOutcome.DISMISS)
        eq(0L, s.snoozeUntil); eq(ser(a, D1, 1, 10 * M), pend(a, s))
    }
    t.case("onRingResolved DISMISS_STOP_SERIES stops the rest of the series") {
        val a = daily(series = Series(10, 3))
        val (_, s) = fireResolve(a, st(D1 - M), ser(a, D1, 1, 10 * M), RingOutcome.DISMISS_STOP_SERIES)
        eq(D1, s.seriesStopOccurrence); eq(main0(a, D1 + DAY), pend(a, s))
    }
    t.case("onRingResolved MISSED (never fired): watermark, snooze cleared, counter bookkeeping") {
        val a = daily()
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 - DAY + 5 * M, snoozeCount = 2, snoozeOccurrence = D1 - DAY)
        val (_, s) = Engine.onRingResolved(a, null, s0, main0(a, D1), RingOutcome.MISSED, D1 + 45 * M, LA)
        eq(AlarmState(1, D1, 0L, 0, D1, 0L), s)
    }
    t.case("one-off switches off after its only ring is dismissed") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val (a2, s) = fireResolve(a, st(D1 - 60 * M), main0(a, D1), RingOutcome.DISMISS)
        eq(false, a2.enabled); eq(null, pend(a2, s)); eq(true, Engine.isFinished(a2, null, s, LA))
    }
    t.case("one-off with a series stays on until its last series ring is resolved") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, series = Series(5, 2))
        var cur = a
        var s = st(D1 - 60 * M)
        val seen = ArrayList<Int>()
        while (true) {
            val r = pend(cur, s) ?: break
            seen += r.index
            val p = fireResolve(cur, s, r, RingOutcome.DISMISS)
            cur = p.first; s = p.second
            eq(r.index < 2, cur.enabled, "enabled after index ${r.index}")
        }
        eq(listOf(0, 1, 2), seen)
    }
    t.case("one-off with a pending snooze stays on, switches off after the snooze is dismissed") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val (a2, s2) = fireResolve(a, st(D1 - 60 * M), main0(a, D1), RingOutcome.SNOOZE)
        eq(true, a2.enabled); eq(false, Engine.isFinished(a2, null, s2, LA))
        val r = pend(a2, s2)!!
        val (a3, _) = fireResolve(a2, s2, r, RingOutcome.DISMISS)
        eq(false, a3.enabled)
    }
    t.case("one-off: stop-series on its main ring switches it off") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, series = Series(5, 3))
        eq(false, fireResolve(a, st(D1 - 60 * M), main0(a, D1), RingOutcome.DISMISS_STOP_SERIES).first.enabled)
    }
    t.case("dismissUpcoming repeating MAIN -> skips that occurrence") {
        val a = daily()
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1 - DAY), main0(a, D1), D1 - 20 * M, LA)
        eq(D1, a2.skipOccurrence); eq(true, a2.enabled); eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming repeating SERIES -> rest of the series stopped, a later skip kept") {
        val a = daily(series = Series(10, 3)).copy(skipOccurrence = D1 + DAY)
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1), ser(a, D1, 1, 10 * M), D1 + 5 * M, LA)
        eq(D1 + DAY, a2.skipOccurrence); eq(D1, s2.seriesStopOccurrence)
        eq(main0(a2, D1 + 2 * DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming one-off -> switched off") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1 - 60 * M), main0(a, D1), D1 - 20 * M, LA)
        eq(false, a2.enabled); eq(null, pend(a2, s2))
    }
    t.case("dismissUpcoming snooze -> snooze cleared, repeating alarm keeps its next main") {
        val a = daily()
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1)
        val (a2, s2) = Engine.dismissUpcoming(a, null, s, snz(a, D1 + 5 * M, D1), D1 + 2 * M, LA)
        eq(0L, s2.snoozeUntil); eq(true, a2.enabled); eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming snooze of a one-off with nothing left switches it off") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1, snoozeCount = 1)
        eq(false, Engine.dismissUpcoming(a, null, s, snz(a, D1 + 5 * M, D1), D1 + 2 * M, LA).first.enabled)
    }
}
