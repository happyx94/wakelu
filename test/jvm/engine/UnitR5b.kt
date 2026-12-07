package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/* Unit tests 0.2, part G: review R5b findings (lane E2). Named after R5b's probes P1..P10 (R5bMain.kt) and
 * findings M1-M4 / S1-S3 / N1, N2, N7. All instants LA local unless noted. */

/** Tiny driver (like R5b's probe Sim): fire the pending ring, resolve it [delayMs] later. */
class R5Sim(var a: Alarm, var s: AlarmState, val off: DaysOff = DaysOff.NONE) {
    fun pend(): Ring? = Engine.pendingRing(a, null, s, LA, off)
    fun ring(out: RingOutcome, delayMs: Long = 0): Ring {
        val x = pend()!!
        s = Engine.onRingFired(a, s, x)
        val (a2, s2) = Engine.onRingResolved(a, null, s, x, out, x.at + delayMs, LA, off)
        a = a2; s = s2
        return x
    }
    fun prompt(): Long? = Engine.wakePrompt(a, null, s)
    fun up(r: Ring, now: Long) { val p = Engine.dismissUpcoming(a, null, s, r, now, LA, off); a = p.first; s = p.second }
}

fun r5(a: Alarm, at: Long, off: DaysOff = DaysOff.NONE): R5Sim { val (a2, s2) = Engine.onCreated(a, at); return R5Sim(a2, s2, off) }

fun r5h(h: Int, iv: Int, n: Int, days: Int = Days.EVERY_DAY, date: LocalDate? = null, wake: Int = 0) =
    Alarm(id = 1, hour = h, minute = 0, days = days, date = date, series = Series(iv, n, Series.HOURLY), wakeCheckMin = wake)

/** LA local time in Nov 2026. */
fun nov(d: Int, h: Int, m: Int = 0): Long = lt(LA, 2026, 11, d, h, m)

fun r5bCases(t: Suite) {
    t.case("R5b P1 (M1): a snoozed later HOURLY feed gets its own check chain (prompt 03:08, count 1)") {
        val z = r5(r5h(1, 120, 2, wake = 3), nov(10, 0))
        eqT(nov(10, 1), z.ring(RingOutcome.DISMISS).at)
        repeat(3) { eq(RingKind.WAKE_CHECK, z.ring(RingOutcome.DISMISS).kind, "check ring ${it + 1}") }
        eq(null, z.prompt(), "01:00 chain capped after 3 checks")
        val feed = z.ring(RingOutcome.SNOOZE)
        eq(RingKind.SERIES, feed.kind); eqT(nov(10, 3), feed.at); eq(0, z.s.wakeCount, "chain reset when the feed FIRED")
        eq(RingKind.SNOOZE, z.ring(RingOutcome.DISMISS).kind)
        eqT(nov(10, 3, 8), z.prompt()); eq(1, z.s.wakeCount)
        eq(Ring(1, nov(10, 3, 10), nov(10, 1), -2, RingKind.WAKE_CHECK), z.pend())
    }
    t.case("R5b P1b (M1): 01:00 chain confirmed after 1 check, 03:00 feed snoozed -> 3 checks in its chain") {
        val y = r5(r5h(1, 120, 2, wake = 3), nov(10, 0))
        y.ring(RingOutcome.DISMISS)
        y.s = Engine.onWakeConfirmed(y.a, y.s, nov(10, 1, 4), LA).second
        y.ring(RingOutcome.SNOOZE); y.ring(RingOutcome.DISMISS)
        eq(1, y.s.wakeCount)
        var n = 1
        while (y.pend()?.kind == RingKind.WAKE_CHECK) { y.ring(RingOutcome.DISMISS); if (y.prompt() != null) n++ else break }
        eq(3, n, "checks in the 03:00 feed's chain")
    }
    t.case("M1: onRingFired of a MAIN / SERIES ring resets wakeCount; SNOOZE / WAKE_CHECK rings keep it") {
        val a = hourly().copy(wakeCheckMin = 3)
        val s = st(N1 - M).copy(wakeOccurrence = N1, wakeCount = 3, snoozeOccurrence = N1)
        eq(0, Engine.onRingFired(a, s, main0(a, N1)).wakeCount)
        eq(0, Engine.onRingFired(a, s, ser(a, N1, 1, 180 * M)).wakeCount)
        eq(3, Engine.onRingFired(a, s, snz(a, N1 + 5 * M, N1)).wakeCount)
        eq(3, Engine.onRingFired(a, s, Ring(1, N1 + 7 * M, N1, -2, RingKind.WAKE_CHECK)).wakeCount)
    }
    t.case("R5b P8 (S1): HOURLY snooze budget resets per feed (01:00 feed can snooze after 3 snoozes at 22:00)") {
        val z = r5(r5h(22, 180, 3), nov(10, 20))
        repeat(3) { z.ring(RingOutcome.SNOOZE, 30_000) }
        eq(3, z.s.snoozeCount)
        eq(false, Engine.canSnooze(z.a, Engine.onRingFired(z.a, z.s, z.pend()!!), z.pend()!!), "4th snooze at 22:00 refused")
        z.ring(RingOutcome.DISMISS)
        val f = z.pend()!!
        eq(RingKind.SERIES, f.kind); eqT(nov(11, 1), f.at)
        eq(true, Engine.canSnooze(z.a, z.s, f), "unfired feed = fresh budget")
        val fired = Engine.onRingFired(z.a, z.s, f)
        eq(0, fired.snoozeCount); eq(true, Engine.canSnooze(z.a, fired, f))
        z.ring(RingOutcome.SNOOZE, 30_000)
        eq(1, z.s.snoozeCount); eq(RingKind.SNOOZE, z.pend()?.kind)
    }
    t.case("S1: a REPEAT series keeps the 0.1 per-occurrence snooze budget (only MAIN + HOURLY feeds reset)") {
        val a = daily(series = Series(10, 3)).copy(snoozeMax = 1)
        val (_, s1) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.SNOOZE, D1 + 1000)
        val r1 = ser(a, D1, 1, 10 * M)
        eq(false, Engine.canSnooze(a, Engine.onRingFired(a, s1, r1), r1))
        val h = hourly().copy(snoozeMax = 1)
        val (_, s2) = fireResolve(h, st(N1 - M), main0(h, N1), RingOutcome.SNOOZE, N1 + 1000)
        val f1 = ser(h, N1, 1, 180 * M)
        eq(true, Engine.canSnooze(h, Engine.onRingFired(h, s2, f1), f1))
    }
    t.case("R5b P2 (M2): a 2nd one-ring dismissUpcoming is refused while 22:00 is skipped (repeating)") {
        val z = r5(r5h(22, 180, 3), nov(10, 20))
        val r1 = z.pend()!!; z.up(r1, nov(10, 21))
        eqT(nov(10, 22), z.a.skipRingAt); eqT(nov(11, 1), z.pend()?.at)
        val r2 = z.pend()!!
        eq(false, Engine.canDismissUpcoming(z.a, null, z.s, r2, nov(10, 21, 1), LA))
        eqT(nov(10, 22), Engine.dismissUpcomingBlocker(z.a, z.s, r2, nov(10, 21, 1)))
        val before = z.a to z.s
        z.up(r2, nov(10, 21, 1))
        eq(before, z.a to z.s, "refused: inputs unchanged")
        val night = Engine.ringsBetween(z.a, null, z.s, z.s.watermark, nov(11, 12), LA, 10).map { it.at }
        eq(listOf(nov(11, 1), nov(11, 4), nov(11, 7)).map { iso(it) }, night.map { iso(it) }, "22:00 never rings")
    }
    t.case("R5b P2 (M2): one-off HOURLY form refused too and stays on; skipNextWithState agrees") {
        val z = r5(r5h(22, 180, 3, days = 0, date = day("2026-11-10")), nov(10, 20))
        z.up(z.pend()!!, nov(10, 21))
        val r2 = z.pend()!!
        z.up(r2, nov(10, 21, 1))
        eqT(nov(10, 22), z.a.skipRingAt); eq(true, z.a.enabled); eq(r2, z.pend())
        val w = r5(r5h(22, 180, 3), nov(10, 20))
        Engine.skipNextWithState(w.a, null, w.s, nov(10, 21), LA)!!.let { w.a = it.first; w.s = it.second }
        eqT(nov(10, 22), Engine.skipNextWithState(w.a, null, w.s, nov(10, 21, 1), LA)!!.first.skipRingAt)
    }
    t.case("R5b P2 boundary (M2): 60-min feeds, 01:00 skipped; dismiss 02:00 at 00:59:59.999 refused, at 01:00 allowed") {
        for ((now, exp) in listOf(nov(10, 0, 30) to nov(10, 2), nov(10, 1) - 1 to nov(10, 2), nov(10, 1) to nov(10, 3))) {
            val z = r5(r5h(1, 60, 3), nov(10, 0))
            Engine.skipNextWithState(z.a, null, z.s, nov(10, 0, 10), LA)!!.let { z.a = it.first; z.s = it.second }
            eqT(nov(10, 1), z.a.skipRingAt)
            val up = z.pend()!!
            eqT(nov(10, 2), up.at)
            z.up(up, now)
            eqT(exp, z.pend()?.at, "pending after dismiss at ${iso(now)}")
            yes(Engine.ringsBetween(z.a, null, z.s, z.s.watermark, nov(10, 6), LA, 10).none { it.at == nov(10, 1) }, "01:00 never rings")
        }
    }
    t.case("M2: canDismissUpcoming is true for SNOOZE / WAKE_CHECK rings, REPEAT alarms and the skipped ring itself") {
        val a = hourly().copy(skipRingAt = N1 + 180 * M)
        val s = st(N1 - 60 * M)
        val now = N1 - 30 * M
        eq(true, Engine.canDismissUpcoming(a, null, s, snz(a, N1 - 10 * M, N1 - DAY), now, LA))
        eq(true, Engine.canDismissUpcoming(a, null, s, Ring(1, N1 - 10 * M, N1 - DAY, -2, RingKind.WAKE_CHECK), now, LA))
        eq(true, Engine.canDismissUpcoming(a, null, s, ser(a, N1, 1, 180 * M), now, LA))
        eq(false, Engine.canDismissUpcoming(a, null, s, main0(a, N1), now, LA))
        val rep = daily(22, 0, series = Series(10, 3)).copy(skipRingAt = N1 + 10 * M)
        eq(true, Engine.canDismissUpcoming(rep, null, s, main0(rep, N1), now, LA))
        eq(null, Engine.dismissUpcomingBlocker(a.copy(skipRingAt = now - M), s, main0(a, N1), now), "passed skip doesn't block")
    }
}
