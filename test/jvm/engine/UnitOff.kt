package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.ZoneId

/* Unit tests 0.2, part H (lane E3): phone off / app process dead across due instants, then the power-on re-arm the way
 * the Android layer does it (alarm.md §3 "Late / missed"; engine.md "Android layer must…").
 * LA local times; D1 = Tue 2026-11-10 07:00 PST, N1 = Tue 2026-11-10 22:00 PST. */

/** Result of [boot]: entries "M|D|L <iso> <KIND><index>[ <due>]" in order; [late] = the ring that now rings (fired,
 *  not yet resolved by the user), null = none. */
class Boot(val entries: List<String>, val a: Alarm, val s: AlarmState, val late: Ring?)

fun tag(r: Ring) = "${iso(r.at)} ${r.kind}${r.index}"

/** Power-on re-arm of ONE alarm at [t1]: [clock] = a TIME_SET first (0.1 AlarmRepo: onClockChanged(t1 - 2 min));
 *  state-aware pruneStale; fireDue: the due ring (pendingRing.at <= t1) is classified at t1: MISSED ->
 *  onRingResolved(MISSED); else onRingFired + queued; a newer due ring supersedes the queued one (old resolved DISMISS
 *  at t1 first, then the new one fires: N3). Then pruneStale again (the re-arm after fireDue). */
fun boot(a0: Alarm, s0: AlarmState, t1: Long, off: DaysOff = DaysOff.NONE, g: AlarmGroup? = null, zone: ZoneId = LA, clock: Boolean = false): Boot {
    var s = if (clock) Engine.onClockChanged(s0, t1 - Engine.ON_TIME_SLACK_MS) else s0
    var a = Engine.pruneStale(a0, s, t1, zone)
    val out = ArrayList<String>()
    var queued: Ring? = null
    for (n in 0 until 500) {
        val r = Engine.pendingRing(a, g, s, zone, off) ?: break
        if (r.at > t1) break
        val q = queued
        if (q != null) {
            val p = Engine.onRingResolved(a, g, s, q, RingOutcome.DISMISS, t1, zone, off)
            a = p.first; s = p.second
            out += "D ${tag(q)}"
            queued = null
            continue
        }
        if (Engine.classify(r, t1) == Engine.Due.MISSED) {
            val p = Engine.onRingResolved(a, g, s, r, RingOutcome.MISSED, t1, zone, off)
            a = p.first; s = p.second
            out += "M ${tag(r)}"
        } else {
            s = Engine.onRingFired(a, s, r)
            queued = r
        }
    }
    queued?.let { out += "L ${tag(it)} ${Engine.classify(it, t1)}" }
    a = Engine.pruneStale(a, s, t1, zone)
    return Boot(out, a, s, queued)
}

/** LA local on 2026-11-10 at h:m:sec. */
fun t10(h: Int, m: Int, sec: Int = 0): Long = nov(10, h, m) + sec * 1000L

fun offCases(t: Suite) {
    val (a0, s0) = Engine.onCreated(daily(), t10(6, 0))
    t.case("E3 boot: daily 07:00, phone off 06:50-07:10 -> the 07:00 ring rings LATE once at power-on") {
        val b = boot(a0, s0, t10(7, 10))
        eq(listOf("L ${iso(D1)} MAIN0 LATE"), b.entries)
        eqT(D1, b.s.watermark, "fired")
        eqT(D1 + DAY, pend(b.a, b.s)?.at, "next ring tomorrow, no second ring")
    }
    t.case("E3 classify boundaries at power-on: 2:00 ON_TIME, 2:00.001 LATE, 30:00 LATE, 30:00.001 MISSED") {
        eq(listOf("L ${iso(D1)} MAIN0 ON_TIME"), boot(a0, s0, D1 + 2 * M).entries)
        eq(listOf("L ${iso(D1)} MAIN0 LATE"), boot(a0, s0, D1 + 2 * M + 1).entries)
        eq(listOf("L ${iso(D1)} MAIN0 LATE"), boot(a0, s0, D1 + 30 * M).entries)
        val b = boot(a0, s0, D1 + 30 * M + 1)
        eq(listOf("M ${iso(D1)} MAIN0"), b.entries)
        eq(null, b.late); eq(true, b.a.enabled); eqT(D1 + DAY, pend(b.a, b.s)?.at)
    }
    t.case("E3 boot after 30 h off: one Missed per day (never dropped), then idempotent (no double ring)") {
        val (a, s) = Engine.onCreated(daily(), nov(9, 6, 0))
        val b = boot(a, s, nov(10, 12, 0))
        eq(listOf("M ${iso(nov(9, 7))} MAIN0", "M ${iso(D1)} MAIN0"), b.entries)
        eqT(D1 + DAY, pend(b.a, b.s)?.at)
        eq(emptyList<String>(), boot(b.a, b.s, nov(10, 12, 0)).entries, "re-arm again at the same instant")
    }
    val rep = daily(series = Series(5, 3))
    val (r0, rs0) = Engine.onCreated(rep, t10(6, 0))
    t.case("E3 boot 07:12, REPEAT every 5 min x3: 07:00 and 07:05 superseded, 07:10 rings (ON_TIME), 07:15 still ahead") {
        val b = boot(r0, rs0, t10(7, 12))
        eq(listOf("D ${iso(D1)} MAIN0", "D ${iso(t10(7, 5))} SERIES1", "L ${iso(t10(7, 10))} SERIES2 ON_TIME"), b.entries)
        val (a2, s2) = Engine.onRingResolved(b.a, null, b.s, b.late!!, RingOutcome.DISMISS, t10(7, 12, 5), LA)
        eq(ser(rep, D1, 3, 5 * M), pend(a2, s2))
    }
    t.case("E3 boot 07:40, REPEAT every 5 min x3: > 30 min Missed, 07:10 (exactly 30 min) superseded, 07:15 rings LATE") {
        val b = boot(r0, rs0, t10(7, 40))
        eq(listOf("M ${iso(D1)} MAIN0", "M ${iso(t10(7, 5))} SERIES1", "D ${iso(t10(7, 10))} SERIES2",
            "L ${iso(t10(7, 15))} SERIES3 LATE"), b.entries)
    }
    // wake-up check: 07:00 dismissed at 07:00:20 -> prompt 07:05:20, re-ring 07:07:20 (count 1)
    val (w0, ws0) = Engine.onCreated(wk(5), t10(6, 0))
    val (w1, ws1) = fireResolve(w0, ws0, main0(w0, D1), RingOutcome.DISMISS, t10(7, 0, 20))
    t.case("E3 wake check: off 07:01-07:06 (prompt passed, re-ring ahead) -> prompt shown at once, re-ring still armed") {
        eqT(t10(7, 5, 20), ws1.wakePromptAt); eqT(t10(7, 7, 20), ws1.wakeRingAt)
        val b = boot(w1, ws1, t10(7, 6))
        eq(emptyList<String>(), b.entries)
        val p = Engine.wakePrompt(b.a, null, b.s)
        yes(p != null && p <= t10(7, 6), "prompt due -> the Android layer shows it at once: ${iso(p)}")
        eq(Ring(1, t10(7, 7, 20), D1, -2, RingKind.WAKE_CHECK), pend(b.a, b.s))
    }
    t.case("E3 wake check: off 07:01-07:20 -> the re-ring passed 12:40 ago: it rings LATE; its dismiss starts check 2") {
        val b = boot(w1, ws1, t10(7, 20))
        eq(listOf("L ${iso(t10(7, 7, 20))} WAKE_CHECK-2 LATE"), b.entries)
        val (_, s2) = Engine.onRingResolved(b.a, null, b.s, b.late!!, RingOutcome.DISMISS, t10(7, 20, 10), LA)
        eqT(t10(7, 25, 10), s2.wakePromptAt); eq(2, s2.wakeCount)
    }
    t.case("E3 wake check: off 07:01-07:50 -> re-ring 42:40 late = MISSED (Missed notice), check cleared, no new one") {
        val b = boot(w1, ws1, t10(7, 50))
        eq(listOf("M ${iso(t10(7, 7, 20))} WAKE_CHECK-2"), b.entries)
        eq(null, Engine.wakePrompt(b.a, null, b.s)); eq(0L, b.s.wakeRingAt); eq(1, b.s.wakeCount)
        eq(main0(w1, D1 + DAY), pend(b.a, b.s)); eq(true, b.a.enabled)
    }
    t.case("E3 wake check on a dated one-off: re-ring MISSED while off -> switched off (finished), never a silent zombie") {
        val o = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-10"), wakeCheckMin = 5)
        val (o0, os0) = Engine.onCreated(o, t10(6, 0))
        val (o1, os1) = fireResolve(o0, os0, main0(o0, D1), RingOutcome.DISMISS, t10(7, 0, 20))
        eq(true, o1.enabled, "a pending check keeps it on")
        val b = boot(o1, os1, t10(7, 50))
        eq(listOf("M ${iso(t10(7, 7, 20))} WAKE_CHECK-2"), b.entries)
        eq(false, b.a.enabled); eq(true, Engine.isFinished(b.a, null, b.s, LA))
    }
    t.case("E3 wake check superseded: re-ring 07:07:20 and series 07:10 both due at 07:15 -> only 07:10 rings, fresh chain") {
        val (v0, vs0) = Engine.onCreated(wk(5, Series(10, 1)), t10(6, 0))
        val (v1, vs1) = fireResolve(v0, vs0, main0(v0, D1), RingOutcome.DISMISS, t10(7, 0, 20))
        val b = boot(v1, vs1, t10(7, 15))
        eq(listOf("D ${iso(t10(7, 7, 20))} WAKE_CHECK-2", "L ${iso(t10(7, 10))} SERIES1 LATE"), b.entries)
        eq(0L, b.s.wakeRingAt, "the superseded ring's dismiss check is consumed by the 07:10 ring"); eq(0, b.s.wakeCount)
        val (_, s2) = Engine.onRingResolved(b.a, null, b.s, b.late!!, RingOutcome.DISMISS, t10(7, 15, 5), LA)
        eq(1, s2.wakeCount); eqT(t10(7, 20, 5), s2.wakePromptAt)
    }
    t.case("E3 snooze that passed while off rings LATE as a SNOOZE ring") {
        val (a1, s1) = fireResolve(a0, s0, main0(a0, D1), RingOutcome.SNOOZE, t10(7, 0, 30))
        eq(listOf("L ${iso(t10(7, 5, 30))} SNOOZE-1 LATE"), boot(a1, s1, t10(7, 10)).entries)
    }
    t.case("E3 no double ring: after the late ring is resolved, a re-arm a second later finds nothing due") {
        val b = boot(a0, s0, t10(7, 10))
        val (a2, s2) = Engine.onRingResolved(b.a, null, b.s, b.late!!, RingOutcome.DISMISS, t10(7, 10, 5), LA)
        eq(emptyList<String>(), boot(a2, s2, t10(7, 10, 6)).entries)
        yes(pend(a2, s2)!!.at > t10(7, 10, 6), "pending ring is in the future")
    }
    t.case("E3 dated one-off whose time passed while off -> Missed + switched off") {
        val (o0, os0) = Engine.onCreated(Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-10")), t10(6, 0))
        val b = boot(o0, os0, t10(9, 0))
        eq(listOf("M ${iso(D1)} MAIN0"), b.entries); eq(false, b.a.enabled)
    }
    t.case("E3 paused / skipped occurrences that passed while off: no entry at all (no ring, no Missed notice)") {
        val (p0, ps0) = Engine.onCreated(daily().copy(pausedUntil = day("2026-11-12")), t10(6, 0))
        eq(emptyList<String>(), boot(p0, ps0, nov(11, 12, 0)).entries)
        val (k0, ks0) = Engine.onCreated(daily().copy(skipOccurrence = D1), t10(6, 0))
        val b = boot(k0, ks0, t10(7, 10))
        eq(emptyList<String>(), b.entries); eqT(D1 + DAY, pend(b.a, b.s)?.at)
    }
}

fun offCases2(t: Suite) {
    val (h0, hs0) = Engine.onCreated(hourly(), nov(10, 20, 0)) // 22:00, 01:00, 04:00, 07:00
    val n01 = nov(11, 1); val n04 = nov(11, 4); val n07 = nov(11, 7)
    t.case("E3 every 3 h feeds 22:00 x3, phone off 21:00-04:20: 22:00 + 01:00 Missed, 04:00 rings LATE, 07:00 ahead") {
        val b = boot(h0, hs0, nov(11, 4, 20))
        eq(listOf("M ${iso(N1)} MAIN0", "M ${iso(n01)} SERIES1", "L ${iso(n04)} SERIES2 LATE"), b.entries)
        eq(ser(hourly(), N1, 3, 180 * M), pend(b.a, b.s))
    }
    t.case("E3 skip-one-ring 01:00 passed while off: no entry for it, others as usual, skip pruned after, 07:00 rings") {
        val b = boot(h0.copy(skipRingAt = n01), hs0, nov(11, 4, 20))
        eq(listOf("M ${iso(N1)} MAIN0", "L ${iso(n04)} SERIES2 LATE"), b.entries)
        eq(0L, b.a.skipRingAt, "stale skipRingAt pruned at re-arm"); eqT(n07, pend(b.a, b.s)?.at)
    }
    t.case("E3 skip-one-ring 04:00 (the one that would ring late): 22:00 + 01:00 Missed, nothing rings, 07:00 next") {
        val b = boot(h0.copy(skipRingAt = n04), hs0, nov(11, 4, 20))
        eq(listOf("M ${iso(N1)} MAIN0", "M ${iso(n01)} SERIES1"), b.entries)
        eq(null, b.late); eqT(n07, pend(b.a, b.s)?.at)
    }
    t.case("E3 days off: Thanksgiving 2026-11-26 off, weekday 07:00, phone off Wed 07:30-Thu 13:30 -> nothing; Fri next") {
        val created = lt(LA, 2026, 11, 25, 7, 20)
        val back = lt(LA, 2026, 11, 26, 13, 30)
        val off = offOf("2026-11-26")
        val (a0, s0) = Engine.onCreated(dOff(days = Days.WEEKDAYS), created)
        val b = boot(a0, s0, back, off)
        eq(emptyList<String>(), b.entries); eqT(lt(LA, 2026, 11, 27, 7, 0), pendO(b.a, b.s, off)?.at)
        val (c0, cs0) = Engine.onCreated(daily(days = Days.WEEKDAYS), created)
        eq(listOf("M ${iso(lt(LA, 2026, 11, 26, 7, 0))} MAIN0"), boot(c0, cs0, back, off).entries, "without Skip days off")
    }
    val (u0, us0) = Engine.onCreated(daily().copy(sunriseMin = 20), t10(6, 0))
    t.case("E3 sunrise 20 min: back 06:50 -> start passed, ring ahead: the light starts at once; back 07:05 -> rings LATE") {
        val b = boot(u0, us0, t10(6, 50))
        eq(emptyList<String>(), b.entries)
        val p = pend(b.a, b.s)!!
        eq(main0(u0, D1), p); eqT(t10(6, 40), Engine.sunriseStart(b.a, p))
        eq(listOf("L ${iso(D1)} MAIN0 LATE"), boot(u0, us0, t10(7, 5)).entries)
    }
    t.case("E3 LA fall-back 2026-11-01, every 60 min x8 from Sat 22:00 PDT, off 04:30Z-10:20Z: both 01:00 passes Missed once each, 10Z LATE") {
        val (a0, s0) = Engine.onCreated(hourly(22, 0, 60, 8), lt(LA, 2026, 10, 31, 20, 0))
        val b = boot(a0, s0, z("2026-11-01T10:20Z"))
        eq(listOf("M ${iso(z("2026-11-01T05:00Z"))} MAIN0", "M ${iso(z("2026-11-01T06:00Z"))} SERIES1",
            "M ${iso(z("2026-11-01T07:00Z"))} SERIES2", "M ${iso(z("2026-11-01T08:00Z"))} SERIES3",
            "M ${iso(z("2026-11-01T09:00Z"))} SERIES4", "L ${iso(z("2026-11-01T10:00Z"))} SERIES5 LATE"), b.entries)
        eqT(z("2026-11-01T11:00Z"), pend(b.a, b.s)?.at)
    }
    t.case("E3 LA fall-back daily 01:30, off 07:30Z-09:45Z: one Missed (08:30Z), the repeated 01:30 is no second ring") {
        val (a0, s0) = Engine.onCreated(daily(1, 30), lt(LA, 2026, 10, 31, 20, 0))
        val b = boot(a0, s0, z("2026-11-01T09:45Z"))
        eq(listOf("M ${iso(z("2026-11-01T08:30Z"))} MAIN0"), b.entries)
        eqT(z("2026-11-02T09:30Z"), pend(b.a, b.s)?.at)
    }
    t.case("E3 LA spring-forward 2027-03-14: daily 02:30 (gap -> 10:00Z), off 09:50Z-10:20Z -> rings LATE once") {
        val (a0, s0) = Engine.onCreated(daily(2, 30), lt(LA, 2027, 3, 13, 20, 0))
        val b = boot(a0, s0, z("2027-03-14T10:20Z"))
        eq(listOf("L ${iso(z("2027-03-14T10:00Z"))} MAIN0 LATE"), b.entries)
        yes(pend(b.a, b.s)!!.at > z("2027-03-14T10:20Z"), "next ring after power-on")
    }
    t.case("E3 LA spring-forward, every 60 min x6 from Sat 23:00 PST, off 06:30Z-10:10Z: 07Z-09Z Missed, 10Z LATE, 11Z next") {
        val (a0, s0) = Engine.onCreated(hourly(23, 0, 60, 6), lt(LA, 2027, 3, 13, 20, 0))
        val b = boot(a0, s0, z("2027-03-14T10:10Z"))
        eq(listOf("M ${iso(z("2027-03-14T07:00Z"))} MAIN0", "M ${iso(z("2027-03-14T08:00Z"))} SERIES1",
            "M ${iso(z("2027-03-14T09:00Z"))} SERIES2", "L ${iso(z("2027-03-14T10:00Z"))} SERIES3 LATE"), b.entries)
        eqT(z("2027-03-14T11:00Z"), pend(b.a, b.s)?.at)
    }
    val (a0, s0) = Engine.onCreated(daily(), t10(6, 0))
    t.case("E3 clock variant (TIME_SET at power-on, 0.1 rule now - 2 min): 1:30 late still rings ON_TIME; 10 min late is dropped") {
        eq(listOf("L ${iso(D1)} MAIN0 ON_TIME"), boot(a0, s0, t10(7, 1, 30), clock = true).entries)
        val b = boot(a0, s0, t10(7, 10), clock = true)
        eq(emptyList<String>(), b.entries, "0.1 rule: rings > 2 min old are dropped silently (gap vs Principle #1, see engine.md)")
        eqT(D1 + DAY, pend(b.a, b.s)?.at)
    }
    t.case("E3 clock variant: a wake re-ring 2:40 old at a TIME_SET power-on is dropped -> no prompt, tomorrow next") {
        val (w0, ws0) = Engine.onCreated(wk(5), t10(6, 0))
        val (w1, ws1) = fireResolve(w0, ws0, main0(w0, D1), RingOutcome.DISMISS, t10(7, 0, 20))
        val b = boot(w1, ws1, t10(7, 10), clock = true)
        eq(emptyList<String>(), b.entries); eq(null, Engine.wakePrompt(b.a, null, b.s))
        eq(main0(w1, D1 + DAY), pend(b.a, b.s))
    }
    t.case("E3 a group switched off: nothing passed while off rings or shows as Missed") {
        val g = AlarmGroup(id = 7, name = "Work", enabled = false)
        val (a1, s1) = Engine.onCreated(daily().copy(groupId = 7), t10(6, 0))
        eq(emptyList<String>(), boot(a1, s1, t10(9, 0), g = g).entries)
    }
}
