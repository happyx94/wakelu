package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingKind

/* Unit tests, part 7: lagging-watermark hazards found by the property test (a passed, skipped occurrence must never
 * come back as a due ring when the skip is replaced). D1 = Tue 2026-11-10 07:00 PST. */

fun hazardCases(t: Suite) {
    t.case("frozen skipNext replacing a passed skip re-admits it as due (documented hazard)") {
        val a = daily().copy(skipOccurrence = D1)
        val a2 = Engine.skipNext(a, null, st(D1 - DAY), D1 + 60 * M, LA)!!
        eq(D1 + DAY, a2.skipOccurrence); eq(main0(a2, D1), pend(a2, st(D1 - DAY)))
    }
    t.case("skipNextWithState replacing a passed skip: nothing in the past rings") {
        val a = daily().copy(skipOccurrence = D1)
        val (a2, s2) = Engine.skipNextWithState(a, null, st(D1 - DAY), D1 + 60 * M, LA)!!
        eq(D1 + DAY, a2.skipOccurrence); eq(D1 + 60 * M, s2.watermark); eq(main0(a2, D1 + 2 * DAY), pend(a2, s2))
    }
    t.case("skipNextWithState keeps a ring that is already due (watermark stops just before it)") {
        val a = daily()
        val (a2, s2) = Engine.skipNextWithState(a, null, st(D1 - 60 * M), D1 + 30_000, LA)!!
        eq(D1 + DAY, a2.skipOccurrence); eq(D1 - 1, s2.watermark); eq(main0(a2, D1), pend(a2, s2))
    }
    t.case("skipNextWithState: null when off / group off, unchanged alarm when a skip is active") {
        eq(null, Engine.skipNextWithState(daily().copy(enabled = false), null, st(D1 - DAY), D1 - 60 * M, LA))
        val a = daily().copy(skipOccurrence = D1)
        eq(a, Engine.skipNextWithState(a, null, st(D1 - DAY), D1 - 60 * M, LA)!!.first)
    }
    t.case("dismissUpcoming replacing a passed skip doesn't re-admit it") {
        val a = daily().copy(skipOccurrence = D1)
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1 - DAY), main0(a, D1 + DAY), D1 + 60 * M, LA)
        eq(D1 + DAY, a2.skipOccurrence); eq(D1 + 60 * M, s2.watermark); eq(main0(a2, D1 + 2 * DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming of a series ring: rest stopped, watermark settles to now") {
        val a = daily(series = com.lulabs.wakelu.engine.Series(10, 3)).copy(skipOccurrence = D1 - DAY)
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1 + 10 * M), ser(a, D1, 2, 10 * M), D1 + 15 * M, LA)
        eq(D1, s2.seriesStopOccurrence); eq(D1 + 15 * M, s2.watermark); eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming never moves the watermark to/after the ring it dismisses") {
        val a = daily()
        val (a2, s2) = Engine.dismissUpcoming(a, null, st(D1 - 60 * M), main0(a, D1), D1 + 10_000, LA)
        eq(D1, a2.skipOccurrence); eq(D1 - 1, s2.watermark); eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("dismissUpcoming snooze of a one-off: switched off when nothing is left after now") {
        val a = com.lulabs.wakelu.engine.Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val s = st(D1).copy(snoozeUntil = D1 + 12 * M, snoozeOccurrence = D1, snoozeCount = 2)
        val (a2, s2) = Engine.dismissUpcoming(a, null, s, snz(a, D1 + 12 * M, D1), D1 + 8 * M, LA)
        eq(false, a2.enabled); eq(0L, s2.snoozeUntil); eq(D1 + 8 * M, s2.watermark); eq(null, pend(a2, s2))
    }
    t.case("state-aware pruneStale never changes the pending ring with a lagging watermark") {
        val a = daily().copy(skipOccurrence = D1, pausedUntil = day("2026-11-10"))
        val s = st(D1 - DAY)
        val p = Engine.pruneStale(a, s, D1 + 60 * M, LA)
        eq(a, p); eq(pend(a, s), pend(p, s)); eq(RingKind.MAIN, pend(p, s)?.kind)
    }
}
