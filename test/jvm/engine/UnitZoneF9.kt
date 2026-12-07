package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.ZoneId

/* Unit tests 0.2.0, fix lane F9 (review R5_delta3.md; record fix-F9.md): the EZ time-zone
 * hop, measured holes closed. Probe data reused from Probe.kt (P1/P1b, Q1/Q1b, Q2/Q2b/
 * Q2c, P2/P2b, Q3/Q3c). Every case runs Engine.onZoneChanged, then [zoneDue] (the fireDue mirror in UnitZone.kt):
 *  - MUST-1: a pending snooze / wake-up check across a FORWARD hop rings once at its own instant; the new zone's twin
 *    series rings of the same wake-up are never late / Missed (a Missed ring would clear the snooze / check);
 *  - SHOULD-1: a BACKWARD hop keeps a dateless one-off on the first h:mm after the wall clock the user armed it at;
 *  - SHOULD-2: a watermark / armedAt wall time inside the NEW zone's spring-forward gap never drops a ring silently.
 * Nov 2026: PST = UTC-8, MST = UTC-7, EST = UTC-5, HST = UTC-10. Mar 14 2027: Denver jumps 2:00 MST -> 3:00 MDT at
 * 09:00Z; Phoenix stays MST (UTC-7). */

val NY: ZoneId = ZoneId.of("America/New_York")

/** Fire every ring of [a0] pending in (watermark, [until]] in [zone] and answer it DISMISS 30 s later, as the app
 *  would (a dismiss may start / continue a wake-up check); the rings in order. */
fun walkF9(a0: Alarm, s0: AlarmState, until: Long, zone: ZoneId): List<Ring> {
    var a = a0
    var s = s0
    val out = ArrayList<Ring>()
    for (n in 0 until 32) {
        val r = Engine.pendingRing(a, null, s, zone) ?: break
        if (r.at > until) break
        out += r
        s = Engine.onRingFired(a, s, r)
        val p = Engine.onRingResolved(a, null, s, r, RingOutcome.DISMISS, r.at + 30_000L, zone); a = p.first; s = p.second
    }
    return out
}

fun zoneCasesF9(t: Suite) {
    // ------------------------------------------------------------------------------------------------ MUST-1
    // Matrix: daily 10 PM (series 10 min x 3 / hourly every 60 min x 5) x (snooze / wake-up check pending) x
    // (LA -> Denver, LA -> New York). The 10 PM PST MAIN ring (06:00Z) fired, answered at 06:00:30Z: Snooze (5 min ->
    // 06:05:30Z) or Dismiss with a 3-min check (prompt 06:03:30Z, re-ring 06:05:30Z). The phone takes the new zone at
    // 06:02Z (10:02 PM PST). P1 / P1b of the review = series 10 x 3, LA -> Denver.
    var id = 40L
    for (series in listOf(Series(10, 3), Series(60, 5, Series.HOURLY))) for (check in listOf(false, true)) for (to in listOf(DEN, NY)) {
        val aid = id++
        val sn = if (series.style == Series.HOURLY) "hourly 60 min x 5" else "series 10 min x 3"
        val what = if (check) "wake-up check" else "snooze"
        val tag = if (series.style == Series.REPEAT && to == DEN) (if (check) " (P1b)" else " (P1)") else ""
        t.case("F9 MUST-1 matrix: daily 10 PM, $sn, $what pending, LA -> ${to.id}$tag: rings once at its instant, no late / Missed twin") {
            val a = daily(22, 0, id = aid, series = series).copy(armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = if (check) 3 else 0)
            val occ = z("2026-11-09T06:00Z")
            val ring = main0(a, occ)
            val s0 = st(z("2026-11-08T12:00Z"), aid)
            eq(ring, pend(a, s0), "witness: 10 PM PST is the next ring")
            val fired = Engine.onRingFired(a, s0, ring)
            val (_, s1) = Engine.onRingResolved(a, null, fired, ring, if (check) RingOutcome.DISMISS else RingOutcome.SNOOZE,
                occ + 30_000L, LA)
            val want = z("2026-11-09T06:05:30Z")
            eqT(if (check) 0L else want, s1.snoozeUntil, "witness snooze")
            eqT(if (check) want else 0L, s1.wakeRingAt, "witness check re-ring")
            val hop = z("2026-11-09T06:02Z")
            val (a2, s2) = Engine.onZoneChanged(a, s1, LA, to, hop)
            eqT(s1.snoozeUntil, s2.snoozeUntil, "onZoneChanged keeps the snooze")
            eqT(s1.wakePromptAt, s2.wakePromptAt, "onZoneChanged keeps the check prompt")
            eqT(s1.wakeRingAt, s2.wakeRingAt, "onZoneChanged keeps the check re-ring")
            yes(s2.watermark >= occ, "the answered ring stays handled: watermark ${iso(s2.watermark)}")
            val d = zoneDue(a2, s2, hop, to)
            eq(emptyList<String>(), d.rings.map { "${it.first.kind}#${it.first.index}@${iso(it.first.at)}=${it.second}" },
                "no late / Missed ring at the hop (a twin of the answered wake-up)")
            eqT(if (check) 0L else want, d.s.snoozeUntil, "snooze still pending after the due pass")
            eqT(if (check) want else 0L, d.s.wakeRingAt, "check still pending after the due pass")
            if (check) eqT(z("2026-11-09T06:03:30Z"), Engine.wakePrompt(d.a, null, d.s), "\"Still up?\" prompt still due")
            eq(listOf(want to (if (check) RingKind.WAKE_CHECK else RingKind.SNOOZE)),
                walkF9(d.a, d.s, want + M, to).map { it.at to it.kind }, "rings exactly once, at its own instant")
            // F10 NIT-2 (review R5-delta4): and what rings after it, in the NEW zone. A check is dismissed each time by
            // the walk, so its chain goes on (checks 2 and 3, then the cap). Then: series 10 min x 3 -> tomorrow's
            // 10 PM MAIN (tonight's new-zone rings are all at or before the kept watermark: handled); hourly 60 min x 5
            // -> the next feed tonight, 07:00Z (the 06:00Z twin feed stays handled).
            val next = when {
                series.style == Series.REPEAT && to == DEN -> main0(a, z("2026-11-10T05:00Z"))
                series.style == Series.REPEAT -> main0(a, z("2026-11-10T03:00Z"))
                to == DEN -> Ring(aid, z("2026-11-09T07:00Z"), z("2026-11-09T05:00Z"), 2, RingKind.SERIES)
                else -> Ring(aid, z("2026-11-09T07:00Z"), z("2026-11-09T03:00Z"), 4, RingKind.SERIES)
            }
            val chain = if (check) listOf(z("2026-11-09T06:11Z") to RingKind.WAKE_CHECK, z("2026-11-09T06:16:30Z") to RingKind.WAKE_CHECK)
                else emptyList()
            val w = walkF9(d.a, d.s, next.at, to)
            eq(listOf(want to (if (check) RingKind.WAKE_CHECK else RingKind.SNOOZE)) + chain + listOf(next.at to next.kind),
                w.map { it.at to it.kind }, "F10 NIT-2: the rings up to the next ring of the alarm")
            eq(next, w.lastOrNull(), "F10 NIT-2: the next ring after the ${if (check) "check" else "snooze"}")
        }
    }
    t.case("F9 MUST-1 Q1: red-eye LA -> New York, daily 5 AM + 5 min x 3, snoozed 10 min at 5:00:30 AM PST: the snooze rings at 13:10:30Z, no Missed") {
        val occ = z("2026-11-09T13:00Z")
        val a = Alarm(id = 11, hour = 5, minute = 0, days = com.lulabs.wakelu.engine.Days.EVERY_DAY, series = Series(5, 3), snoozeMin = 10,
            armedAt = z("2026-11-01T00:00Z"))
        val ring = Ring(11, occ, occ, 0, RingKind.MAIN)
        val s = Engine.onRingFired(a, AlarmState(11, watermark = z("2026-11-08T13:00Z")), ring)
        val (_, s1) = Engine.onRingResolved(a, null, s, ring, RingOutcome.SNOOZE, z("2026-11-09T13:00:30Z"), LA)
        val now = z("2026-11-09T13:05Z")
        val (a2, s2) = Engine.onZoneChanged(a, s1, LA, NY, now)
        val d = zoneDue(a2, s2, now, NY)
        eq(emptyList<String>(), d.rings.map { "${it.first.kind}#${it.first.index}@${iso(it.first.at)}=${it.second}" }, "no Missed 5:05 / 5:10 / 5:15 AM EST")
        eq(listOf(z("2026-11-09T13:10:30Z") to RingKind.SNOOZE), walkF9(d.a, d.s, z("2026-11-09T13:11:30Z"), NY).map { it.at to it.kind },
            "the snooze rings once")
    }
    t.case("F9 MUST-1 Q1b: same flight, Dismiss with a 3-min wake-up check: the check re-rings at 13:05:30Z, no Missed") {
        val occ = z("2026-11-09T13:00Z")
        val b = Alarm(id = 12, hour = 5, minute = 0, days = com.lulabs.wakelu.engine.Days.EVERY_DAY, series = Series(5, 3), snoozeMin = 10,
            armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = 3)
        val rb = Ring(12, occ, occ, 0, RingKind.MAIN)
        val sb = Engine.onRingFired(b, AlarmState(12, watermark = z("2026-11-08T13:00Z")), rb)
        val (_, sb1) = Engine.onRingResolved(b, null, sb, rb, RingOutcome.DISMISS, z("2026-11-09T13:00:30Z"), LA)
        eqT(z("2026-11-09T13:05:30Z"), sb1.wakeRingAt, "witness")
        val now = z("2026-11-09T13:05Z")
        val (b2, u2) = Engine.onZoneChanged(b, sb1, LA, NY, now)
        val d = zoneDue(b2, u2, now, NY)
        eq(emptyList<String>(), d.rings.map { "${it.first.kind}#${it.first.index}@${iso(it.first.at)}=${it.second}" }, "no Missed twin")
        eq(listOf(z("2026-11-09T13:05:30Z") to RingKind.WAKE_CHECK), walkF9(d.a, d.s, z("2026-11-09T13:06:30Z"), NY).map { it.at to it.kind },
            "the check re-rings once")
    }
    t.case("F9 MUST-1 guard: a snooze that can no longer ring (<= watermark) is still cleared at a forward hop, never revived") {
        val a = daily(22, 0, id = 48, series = Series(10, 3)).copy(armedAt = z("2026-11-01T00:00Z"))
        val s = AlarmState(48, watermark = z("2026-11-09T06:30Z"), snoozeUntil = z("2026-11-09T06:05:30Z"),
            snoozeOccurrence = z("2026-11-09T06:00Z"), snoozeCount = 1)
        val now = z("2026-11-09T06:40Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, now)
        yes(s2.watermark < s.watermark, "the watermark moved earlier: ${iso(s2.watermark)}")
        eqT(0L, s2.snoozeUntil, "a passed snooze is cleared, so it can't come back")
        val d = zoneDue(a2, s2, now, DEN)
        eq(0, d.rings.count { it.first.kind == RingKind.SNOOZE }, "no snooze ring: ${d.rings}")
    }
    t.case("F9 MUST-1 backward hop: a pending snooze across LA -> Honolulu rings once, nothing else changes") {
        val a = daily(22, 0, id = 49, series = Series(10, 3)).copy(armedAt = z("2026-11-01T00:00Z"))
        val occ = z("2026-11-09T06:00Z")
        val fired = Engine.onRingFired(a, st(z("2026-11-08T12:00Z"), 49), main0(a, occ))
        val (_, s1) = Engine.onRingResolved(a, null, fired, main0(a, occ), RingOutcome.SNOOZE, occ + 30_000L, LA)
        val now = z("2026-11-09T06:02Z")
        val (a2, s2) = Engine.onZoneChanged(a, s1, LA, HNL, now)
        eq(a to s1, a2 to s2, "backward: unchanged")
        val d = zoneDue(a2, s2, now, HNL)
        eq(0, d.rings.size, "nothing due: ${d.rings}")
        eq(listOf(z("2026-11-09T06:05:30Z") to RingKind.SNOOZE), walkF9(d.a, d.s, z("2026-11-09T06:06:30Z"), HNL).map { it.at to it.kind },
            "the snooze rings once")
    }
    // ------------------------------------------------------------------------------------------------ SHOULD-1
    t.case("F9 SHOULD-1 Q2: one-off 5:00 AM saved Mon 8 PM Taipei, TPE -> LA at Mon 6 AM PST: rings Tue 5:00 AM PST, not Missed / off") {
        val o = Alarm(id = 13, hour = 5, minute = 0, armedAt = z("2026-11-09T12:00Z"))
        val now = z("2026-11-09T14:00Z")
        val (a2, s2) = Engine.onZoneChanged(o, AlarmState(13, watermark = z("2026-11-09T12:00Z")), TPE, LA, now)
        eqT(z("2026-11-10T04:00Z"), a2.armedAt, "armedAt = the wall clock the user armed it at (Mon 8 PM), now in LA")
        val d = zoneDue(a2, s2, now, LA)
        eq(0, d.rings.size, "nothing due at the hop: ${d.rings}")
        eq(true, d.a.enabled, "still on")
        eq(main0(o, z("2026-11-10T13:00Z")), pend(d.a, d.s), "Tue 5:00 AM PST")
    }
    t.case("F9 SHOULD-1 Q2b: one-off 5:45 AM, same flight: rings Tue 5:45 AM PST, not at once on Monday") {
        val o = Alarm(id = 14, hour = 5, minute = 45, armedAt = z("2026-11-09T12:00Z"))
        val now = z("2026-11-09T14:00Z")
        val (a2, s2) = Engine.onZoneChanged(o, AlarmState(14, watermark = z("2026-11-09T12:00Z")), TPE, LA, now)
        val d = zoneDue(a2, s2, now, LA)
        eq(0, d.rings.size, "nothing due at the hop: ${d.rings}")
        eq(main0(o, z("2026-11-10T13:45Z")), pend(d.a, d.s), "Tue 5:45 AM PST")
    }
    t.case("F9 SHOULD-1 Q2c: one-off 7:30 PM saved 8 PM PST, LA -> Honolulu: rings tomorrow 7:30 PM HST; a later edit still rings") {
        val o = Alarm(id = 15, hour = 19, minute = 30, armedAt = z("2026-11-10T04:00Z"))
        val now = z("2026-11-10T04:10Z")
        val (a2, s2) = Engine.onZoneChanged(o, AlarmState(15, watermark = z("2026-11-10T04:00Z")), LA, HNL, now)
        eqT(z("2026-11-10T06:00Z"), a2.armedAt, "armedAt = 8 PM HST")
        val d = zoneDue(a2, s2, now, HNL)
        eq(0, d.rings.size, "nothing due at the hop: ${d.rings}")
        eq(main0(o, z("2026-11-11T05:30Z")), pend(d.a, d.s, zone = HNL), "tomorrow 7:30 PM HST")
        // the hop must never leave a watermark in the future: an edit to 7:00 PM made at 6:15 PM HST rings today
        val (e, es) = Engine.onEdited(d.a, d.a.copy(hour = 19, minute = 0), null, d.s, z("2026-11-10T04:15Z"), HNL)
        eq(main0(o, z("2026-11-10T05:00Z")), pend(e, es, zone = HNL), "edited to 7:00 PM after the hop: today 7:00 PM HST")
    }
    t.case("F9 SHOULD-1 controls: a DATED one-off and a repeating alarm keep armedAt on a backward hop") {
        val dated = Alarm(id = 16, hour = 5, minute = 0, date = day("2026-11-10"), armedAt = z("2026-11-09T12:00Z"))
        val now = z("2026-11-09T14:00Z")
        val (d2, ds2) = Engine.onZoneChanged(dated, AlarmState(16, watermark = z("2026-11-09T12:00Z")), TPE, LA, now)
        eqT(dated.armedAt, d2.armedAt, "dated one-off: armedAt unchanged")
        eq(main0(dated, z("2026-11-10T13:00Z")), pend(d2, ds2), "Nov 10 5:00 AM PST")
        val rep = daily(5, 0, id = 17).copy(armedAt = z("2026-11-09T12:00Z"))
        val (r2, _) = Engine.onZoneChanged(rep, st(z("2026-11-09T12:00Z"), 17), TPE, LA, now)
        eqT(rep.armedAt, r2.armedAt, "repeating: armedAt unchanged (never later)")
    }
    // ------------------------------------------------------------------------------------------------ SHOULD-2
    val gapNow = z("2027-03-14T09:30Z") // 2:30 AM Phoenix -> 3:30 AM MDT (Denver's 2:00-3:00 AM is skipped)
    t.case("F9 SHOULD-2 P2: daily 3:10 AM, watermark 2:20 AM Phoenix, Phoenix -> Denver at 2:30 AM on spring-forward day: LATE, never silently tomorrow") {
        val a = daily(3, 10, id = 18).copy(armedAt = z("2027-03-01T00:00Z"))
        val s = st(z("2027-03-14T09:20Z"), 18)
        eqT(z("2027-03-14T09:00Z"), Engine.zoneWall(s.watermark, PHX, DEN), "zoneWall: 2:20 AM (Denver's gap) -> the transition instant, as instantFor")
        val (a2, s2) = Engine.onZoneChanged(a, s, PHX, DEN, gapNow)
        yes(s2.watermark < z("2027-03-14T09:00Z"), "watermark before Denver's gap: ${iso(s2.watermark)}")
        val d = zoneDue(a2, s2, gapNow, DEN)
        eq(listOf(main0(a, z("2027-03-14T09:10Z")) to Engine.Due.LATE), d.rings, "3:10 AM MDT rings 20 min late")
    }
    t.case("F9 SHOULD-2 Q3: daily 2:40 AM (its Denver ring is the gap ring 3:00 MDT), same hop: LATE, never silent") {
        val a = daily(2, 40, id = 19).copy(armedAt = z("2027-03-01T00:00Z"))
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2027-03-14T09:20Z"), 19), PHX, DEN, gapNow)
        val d = zoneDue(a2, s2, gapNow, DEN)
        eq(listOf(main0(a, z("2027-03-14T09:00Z")) to Engine.Due.LATE), d.rings, "the gap ring (3:00 MDT) rings 30 min late")
    }
    t.case("F9 SHOULD-2 P2b: dateless one-off 3:10 AM saved 2:20 AM Phoenix, same hop: rings today (LATE), not moved to Mar 15") {
        val o = Alarm(id = 20, hour = 3, minute = 10, armedAt = z("2027-03-14T09:20Z"))
        val (a2, s2) = Engine.onZoneChanged(o, AlarmState(20, watermark = z("2027-03-14T09:20Z")), PHX, DEN, gapNow)
        val d = zoneDue(a2, s2, gapNow, DEN)
        eq(listOf(main0(o, z("2027-03-14T09:10Z")) to Engine.Due.LATE), d.rings, "3:10 AM MDT today, 20 min late")
    }
    t.case("F9 SHOULD-2 one-offs inside Denver's gap: 2:40 AM saved at 2:20 AM Phoenix rings at the gap ring; 2:10 AM waits for tomorrow") {
        val o40 = Alarm(id = 21, hour = 2, minute = 40, armedAt = z("2027-03-14T09:20Z"))
        val (a2, s2) = Engine.onZoneChanged(o40, AlarmState(21, watermark = z("2027-03-14T09:20Z")), PHX, DEN, gapNow)
        eq(listOf(main0(o40, z("2027-03-14T09:00Z")) to Engine.Due.LATE), zoneDue(a2, s2, gapNow, DEN).rings,
            "2:40 AM is after the wall clock the user armed it at: today's gap ring, 30 min late")
        val o10 = Alarm(id = 22, hour = 2, minute = 10, armedAt = z("2027-03-14T09:20Z"))
        val (b2, u2) = Engine.onZoneChanged(o10, AlarmState(22, watermark = z("2027-03-14T09:20Z")), PHX, DEN, gapNow)
        val e = zoneDue(b2, u2, gapNow, DEN)
        eq(0, e.rings.size, "2:10 AM was before the wall clock he armed it at: nothing today: ${e.rings}")
        eq(main0(o10, z("2027-03-15T08:10Z")), pend(e.a, e.s, zone = DEN), "tomorrow 2:10 AM MDT")
    }
    t.case("F9 SHOULD-2 no double ring: daily 2:10 AM rang at 2:10 AM Phoenix; its Denver twin (the gap ring) is not rung again") {
        val a = daily(2, 10, id = 23).copy(armedAt = z("2027-03-01T00:00Z"))
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2027-03-14T09:10:20Z"), 23), PHX, DEN, gapNow)
        yes(s2.watermark >= z("2027-03-14T09:00Z"), "watermark covers the twin: ${iso(s2.watermark)}")
        val d = zoneDue(a2, s2, gapNow, DEN)
        eq(0, d.rings.size, "nothing rings twice: ${d.rings}")
        eq(main0(a, z("2027-03-15T08:10Z")), pend(d.a, d.s, zone = DEN), "next = tomorrow 2:10 AM MDT")
    }
    t.case("F9 SHOULD-2 Q3c summer control: daily 3:10 AM, same hop on Jul 11 2027 (no gap): LATE, as before") {
        val b = daily(3, 10, id = 24).copy(armedAt = z("2027-07-01T00:00Z"))
        val now = z("2027-07-11T09:30Z")
        val (b2, u2) = Engine.onZoneChanged(b, st(z("2027-07-11T09:20Z"), 24), PHX, DEN, now)
        eqT(z("2027-07-11T08:20Z"), u2.watermark, "watermark = 2:20 AM MDT")
        eq(listOf(main0(b, z("2027-07-11T09:10Z")) to Engine.Due.LATE), zoneDue(b2, u2, now, DEN).rings, "3:10 AM MDT, 20 min late")
    }
    // fix lane F10 (review R5-delta4): UnitZoneF10.kt
    zoneCasesF10(t)
}
