package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part F: wake-up check interplay + sunrise (lane E). */

fun wakeCases2(t: Suite) {
    val t0 = D1 + 30_000
    t.case("wake: a MAIN ring at the same instant as a pending re-ring consumes it (one ring)") {
        val s = st(D1 + DAY - 10 * M).copy(wakePromptAt = D1 + DAY - 2 * M, wakeRingAt = D1 + DAY, wakeOccurrence = D1, wakeCount = 1)
        val r = pend(wk(), s)!!
        eq(main0(wk(), D1 + DAY), r)
        val f = Engine.onRingFired(wk(), s, r)
        eq(0L, f.wakeRingAt); eq(main0(wk(), D1 + 2 * DAY), pend(wk(), f))
    }
    t.case("wake: tie order SERIES > SNOOZE > WAKE_CHECK at one instant") {
        val a = wk(series = Series(10, 3))
        val s = st(D1).copy(snoozeUntil = D1 + 10 * M, snoozeOccurrence = D1, wakePromptAt = D1 + 8 * M, wakeRingAt = D1 + 10 * M, wakeOccurrence = D1)
        eq(RingKind.SERIES, pend(a, s)?.kind)
        eq(RingKind.SNOOZE, pend(a, s.copy(seriesStopOccurrence = D1))?.kind)
        eq(RingKind.WAKE_CHECK, pend(a, s.copy(seriesStopOccurrence = D1, snoozeUntil = 0L))?.kind)
    }
    t.case("wake: a series ring before (or at) the re-ring cancels the check; its dismiss starts a fresh one") {
        val a = wk(min = 3, series = Series(5, 3))
        val (a1, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, D1)
        val r = pend(a1, s)!!
        eq(ser(a, D1, 1, 5 * M), r) // re-ring D1+5 ties with series ring 1 -> SERIES wins
        val (_, s2) = fireResolve(a1, s, r, RingOutcome.DISMISS, r.at)
        eq(1, s2.wakeCount); eq(r.at + 5 * M, s2.wakeRingAt)
    }
    t.case("wake: a Test alarm never gets a check") {
        val a = wk().copy(isTest = true, days = 0, armedAt = D1 - M)
        val (a2, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, t0)
        eq(0L, s.wakeRingAt); eq(false, a2.enabled)
    }
    t.case("wake: DISMISS_STOP_SERIES starts a check too") {
        val a = wk(series = Series(10, 3))
        val (_, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS_STOP_SERIES, t0)
        eq(t0 + 7 * M, s.wakeRingAt); eq(D1, s.seriesStopOccurrence)
    }
    t.case("wake: wakeCheckMin 0 -> never") {
        eq(0L, fireResolve(daily(), st(D1 - M), main0(daily(), D1), RingOutcome.DISMISS, t0).second.wakeRingAt)
    }
    t.case("wake: a refused SNOOZE (none left) falls back to DISMISS and starts a check") {
        val a = wk().copy(snoozeMin = 0)
        eq(t0 + 7 * M, fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.SNOOZE, t0).second.wakeRingAt)
    }
    t.case("wake: one-off with a pending check is not finished; I'm up switches it off") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, wakeCheckMin = 5)
        val (a1, s) = fireResolve(a, st(D1 - 60 * M), main0(a, D1), RingOutcome.DISMISS, t0)
        eq(true, a1.enabled); eq(false, Engine.isFinished(a1, null, s, LA))
        val (a2, s2) = Engine.onWakeConfirmed(a1, s, t0 + 6 * M, LA)
        eq(false, a2.enabled); eq(true, Engine.isFinished(a2, null, s2, LA))
    }
    t.case("wake: one-off after the cap: the last dismiss switches it off") {
        var (a, s) = fireResolve(Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, wakeCheckMin = 3),
            st(D1 - 60 * M), main0(daily(), D1), RingOutcome.DISMISS, t0)
        var n = 0
        while (a.enabled && n < 10) { val r = pend(a, s)!!; eq(RingKind.WAKE_CHECK, r.kind); val p = fireResolve(a, s, r, RingOutcome.DISMISS); a = p.first; s = p.second; n++ }
        eq(3, n); eq(false, a.enabled)
    }
    t.case("wake: a re-ring shares the occurrence's snooze budget (canSnooze)") {
        val a = wk().copy(snoozeMax = 1)
        val (a1, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, t0)
        val r = pend(a1, s)!!
        eq(true, Engine.canSnooze(a1, Engine.onRingFired(a1, s, r), r))
        eq(false, Engine.canSnooze(a1, Engine.onRingFired(a1, s.copy(snoozeCount = 1), r), r))
    }
    t.case("wake: a snoozed re-ring rings as SNOOZE; its dismiss continues the chain (count 2)") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val (a2, s2) = fireResolve(a, s, wkRing(a, s), RingOutcome.SNOOZE, s.wakeRingAt)
        val r = pend(a2, s2)!!
        eq(Ring(1, s.wakeRingAt + 5 * M, D1, -1, RingKind.SNOOZE), r)
        eq(2, fireResolve(a2, s2, r, RingOutcome.DISMISS).second.wakeCount)
    }
    t.case("wake: HOURLY - every feed ring starts a fresh check (4th feed still checked)") {
        var a = hourly().copy(wakeCheckMin = 5)
        var s = st(N1 - M)
        val got = ArrayList<String>()
        repeat(4) {
            val r = pend(a, s)!!
            val p = fireResolve(a, s, r, RingOutcome.DISMISS); a = p.first; s = p.second
            got += "${r.kind}${r.index}:${s.wakeCount}"
            s = Engine.onWakeConfirmed(a, s, r.at + 6 * M, LA).second
        }
        eq(listOf("MAIN0:1", "SERIES1:1", "SERIES2:1", "SERIES3:1"), got)
    }
    t.case("wake: the re-ring ignores days off, skipOccurrence and pause") {
        val a = wk().copy(skipDaysOff = true, skipOccurrence = D1 + DAY, pausedUntil = day("2026-11-20"))
        val s = st(D1).copy(wakePromptAt = D1 + 5 * M, wakeRingAt = D1 + 7 * M, wakeOccurrence = D1, wakeCount = 1)
        eq(Ring(1, D1 + 7 * M, D1, -2, RingKind.WAKE_CHECK), Engine.pendingRing(a, null, s, LA, offOf("2026-11-10")))
    }
    t.case("wake: dismissUpcoming on the re-ring = I'm up") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val (a2, s2) = Engine.dismissUpcoming(a, null, s, wkRing(a, s), t0 + 5 * M + 10_000, LA)
        eq(0L, s2.wakeRingAt); eq(true, a2.enabled); eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("wake: wakePrompt may lie in the past; null once the watermark passed the re-ring") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val jumped = Engine.onClockChanged(s, t0 + 6 * M)
        eq(t0 + 5 * M, Engine.wakePrompt(a, null, jumped)); eq(RingKind.WAKE_CHECK, pend(a, jumped)?.kind)
        val past = Engine.onClockChanged(s, t0 + 8 * M)
        eq(null, Engine.wakePrompt(a, null, past)); eq(main0(a, D1 + DAY), pend(a, past))
        eq(s.wakeRingAt, past.wakeRingAt, "onClockChanged keeps the instants")
    }
    t.case("wake: ringsBetween lists a pending re-ring once and adds none") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val rs = Engine.ringsBetween(a, null, s, s.watermark, D1 + 2 * DAY, LA, 10)
        eq(listOf(t0 + 7 * M, D1 + DAY, D1 + 2 * DAY).map { iso(it) }, ats(rs)); eq(RingKind.WAKE_CHECK, rs[0].kind)
    }
}

fun sunriseCases(t: Suite) {
    val a = daily().copy(sunriseMin = 20)
    t.case("sunriseStart: MAIN ring -> ring.at - N min") { eqT(D1 - 20 * M, Engine.sunriseStart(a, main0(a, D1))) }
    t.case("sunriseStart: null for SERIES / SNOOZE / WAKE_CHECK rings and for sunriseMin 0") {
        eq(null, Engine.sunriseStart(a, ser(a, D1, 1, 10 * M)))
        eq(null, Engine.sunriseStart(a, snz(a, D1 + 5 * M, D1)))
        eq(null, Engine.sunriseStart(a, Ring(1, D1 + 7 * M, D1, -2, RingKind.WAKE_CHECK)))
        eq(null, Engine.sunriseStart(daily(), main0(daily(), D1)))
    }
    t.case("sunriseStart is pure: rings are identical with and without a sunrise") {
        val s = st(D1 - DAY)
        eq(Engine.ringsBetween(daily(), null, s, s.watermark, D1 + 3 * DAY, LA, 10), Engine.ringsBetween(a, null, s, s.watermark, D1 + 3 * DAY, LA, 10))
    }
    t.case("sunriseStart at the 2027-03-14 gap: absolute minutes before the transition instant") {
        val b = daily(2, 30).copy(sunriseMin = 30)
        val r = Engine.nextRing(b, null, st(0), z("2027-03-14T08:00Z"), LA)!!
        eqT(z("2027-03-14T10:00Z"), r.at); eqT(z("2027-03-14T09:30Z"), Engine.sunriseStart(b, r))
    }
}
