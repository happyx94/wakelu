package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/* Unit tests 0.2.0, lane EZ: a time-zone change is a wall-clock jump (engine-zone-task.md; QA-EMU E7/E8).
 *  Engine.onZoneChanged(a, s, from, to, now, ringing) runs for every alarm BEFORE the due pass; then the existing pass
 *  (fireDue: late <= 30 min rings, older -> Missed) and onClockChanged(now - 2 min). [zoneDue] mirrors fireDue for one
 *  alarm (AlarmScheduler.fireDue: MISSED -> onRingResolved(MISSED); ON_TIME / LATE -> onRingFired, a newer due ring
 *  supersedes it: the older one is resolved DISMISS first). Nov 2026: PST = UTC-8, MST = UTC-7, HST = UTC-10. */

val DEN: ZoneId = ZoneId.of("America/Denver")
val HNL: ZoneId = ZoneId.of("Pacific/Honolulu")
val DAC: ZoneId = ZoneId.of("Asia/Dhaka")
val PHX: ZoneId = ZoneId.of("America/Phoenix")

class ZoneDue(val a: Alarm, val s: AlarmState, val rings: List<Pair<Ring, Engine.Due>>)

/** The due pass at [now] in [zone] for one alarm (as AlarmScheduler.fireDue), then onClockChanged(now - slack). */
fun zoneDue(a0: Alarm, s0: AlarmState, now: Long, zone: ZoneId): ZoneDue {
    var a = a0
    var s = s0
    var active: Ring? = null
    val out = ArrayList<Pair<Ring, Engine.Due>>()
    for (n in 0 until 64) {
        val r = Engine.pendingRing(a, null, s, zone) ?: break
        if (r.at > now) break
        val due = Engine.classify(r, now)
        out += r to due
        if (due == Engine.Due.MISSED) {
            val p = Engine.onRingResolved(a, null, s, r, RingOutcome.MISSED, now, zone); a = p.first; s = p.second
        } else {
            active?.let { old -> val p = Engine.onRingResolved(a, null, s, old, RingOutcome.DISMISS, now, zone); a = p.first; s = p.second }
            s = Engine.onRingFired(a, s, r)
            active = r
        }
    }
    return ZoneDue(a, Engine.onClockChanged(s, now - Engine.ON_TIME_SLACK_MS), out)
}

private fun localIn(t: Long, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), zone)

fun zoneCases(t: Suite) {
    // ------------------------------------------------------------------------------------------------ QA E7 / E8
    val hop = z("2026-11-09T05:29:45Z") // 9:29:45 PM PST -> 10:29:45 PM MST
    t.case("EZ E7: hourly 10 PM, its 10 PM ring skipped, LA -> Denver at 9:29 PM: the skip follows the 10 PM ring, nothing rings") {
        val a = Alarm(id = 13, hour = 22, minute = 0, date = day("2026-11-08"), series = Series(180, 3, Series.HOURLY),
            armedAt = lt(LA, 2026, 11, 8, 9, 0), skipRingAt = z("2026-11-09T06:00Z"))
        val s = AlarmState(13, watermark = z("2026-11-09T03:40Z"))
        eq(Ring(13, z("2026-11-09T09:00Z"), z("2026-11-09T06:00Z"), 1, RingKind.SERIES), pend(a, s), "witness LA: 10 PM skipped -> 1 AM")
        eq(Ring(13, z("2026-11-09T05:00Z"), z("2026-11-09T05:00Z"), 0, RingKind.MAIN), pend(a, s, zone = DEN), "witness (the bug): untranslated skip -> Denver 10 PM due")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, hop)
        eqT(z("2026-11-09T05:00Z"), a2.skipRingAt, "skipRingAt = Denver 10 PM")
        eqT(z("2026-11-09T02:40Z"), s2.watermark, "watermark = 7:40 PM MST (wall clock of 7:40 PM PST)")
        val d = zoneDue(a2, s2, hop, DEN)
        eq(0, d.rings.size, "due rings ${d.rings}")
        eq(Ring(13, z("2026-11-09T08:00Z"), z("2026-11-09T05:00Z"), 1, RingKind.SERIES), pend(d.a, d.s, zone = DEN), "next = 1 AM MST")
    }
    t.case("EZ E8: one-off 9:31 PM saved 9:25 PM PST, LA -> Denver at 9:29 PM: 9:31 PM was jumped over -> Missed, then off") {
        val (a, s) = Engine.onCreated(Alarm(id = 22, hour = 21, minute = 31), z("2026-11-09T05:25:32Z"))
        eq(main0(a, z("2026-11-09T05:31Z")), pend(a, s), "witness LA")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, hop)
        eqT(z("2026-11-09T04:25:32Z"), a2.armedAt, "armedAt = the same wall clock in Denver")
        eqT(z("2026-11-09T04:25:32Z"), s2.watermark, "watermark")
        val d = zoneDue(a2, s2, hop, DEN)
        eq(listOf(main0(a, z("2026-11-09T04:31Z")) to Engine.Due.MISSED), d.rings, "one Missed ring")
        eq(false, d.a.enabled, "the one-off is finished")
        eq(null, pend(d.a, d.s, zone = DEN), "nothing left (never silently moved to tomorrow)")
    }
    t.case("EZ E7/E8 mirror: backward LA -> Honolulu keeps an 8 PM alarm still ahead in wall time; the watermark never moves later") {
        val a = daily(20, 0, id = 3).copy(armedAt = z("2026-11-01T00:00Z"))
        val now = z("2026-11-09T03:30Z") // Sun 7:30 PM PST -> 5:30 PM HST
        val s = st(z("2026-11-09T03:28Z"), 3) // a recent watermark (e.g. an earlier clock pass)
        eq(a to s, Engine.onZoneChanged(a, s, LA, HNL, now), "backward, no skip: nothing changes (watermark never later)")
        val d = zoneDue(a, s, now, HNL)
        eq(0, d.rings.size, "due rings ${d.rings}")
        eq(main0(a, z("2026-11-09T06:00Z")), pend(d.a, d.s, zone = HNL), "Sun 8 PM HST still rings")
        // after its Sun 8 PM PST ring, hop at 9 PM PST -> 7 PM HST: 8 PM HST is a future ring -> it rings (as before 0.2.0)
        val s4 = st(z("2026-11-09T04:00:20Z"), 3)
        val later = z("2026-11-09T05:00Z")
        val (a4, s5) = Engine.onZoneChanged(a, s4, LA, HNL, later)
        eqT(s4.watermark, s5.watermark, "after the 8 PM PST ring: watermark unchanged")
        eq(0, zoneDue(a4, s5, later, HNL).rings.size, "nothing due at 7 PM HST")
        eq(main0(a, z("2026-11-09T06:00Z")), pend(a4, s5, zone = HNL), "8 PM HST rings (a future ring is never marked handled)")
        // an old watermark (no clock pass since Sat's 8 PM PST ring): Sat 8 PM HST comes back as ONE Missed — unchanged
        // behaviour (the coordinator's rule keeps the watermark on a backward hop; record: open issue EZ-1)
        val so = st(z("2026-11-08T04:00:20Z"), 3)
        val (ao, so2) = Engine.onZoneChanged(a, so, LA, HNL, now)
        eq(a to so, ao to so2, "old watermark: unchanged")
        eq(listOf(main0(a, z("2026-11-08T06:00Z")) to Engine.Due.MISSED), zoneDue(ao, so2, now, HNL).rings,
            "old watermark: Sat 8 PM HST -> one Missed, as before 0.2.0")
    }
    // ------------------------------------------------------------------------------------------------ skips both ways
    t.case("EZ skipOccurrence: forward LA -> Denver and backward Denver -> LA keep the skipped 7 AM, nothing rings twice") {
        val now = z("2026-11-09T18:00Z")
        val a = daily(7, 0, id = 4).copy(skipOccurrence = z("2026-11-10T15:00Z"))
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2026-11-09T15:30Z"), 4), LA, DEN, now)
        eqT(z("2026-11-10T14:00Z"), a2.skipOccurrence, "forward: Tue 7 AM MST")
        eqT(z("2026-11-09T14:30Z"), s2.watermark, "forward watermark")
        val d = zoneDue(a2, s2, now, DEN)
        eq(0, d.rings.size, "forward: today's 7 AM MST (14:00Z) already rang as 7 AM PST: ${d.rings}")
        eq(main0(a, z("2026-11-11T14:00Z")), pend(d.a, d.s, zone = DEN), "forward: Tue skipped -> Wed 7 AM MST")
        val b = daily(7, 0, id = 5).copy(skipOccurrence = z("2026-11-10T14:00Z"))
        val (b2, u2) = Engine.onZoneChanged(b, st(z("2026-11-09T17:58Z"), 5), DEN, LA, now)
        eqT(z("2026-11-10T15:00Z"), b2.skipOccurrence, "backward: Tue 7 AM PST")
        eqT(z("2026-11-09T17:58Z"), u2.watermark, "backward watermark unchanged (never later)")
        val e = zoneDue(b2, u2, now, LA)
        eq(0, e.rings.size, "backward: today's 7 AM PST must not ring again: ${e.rings}")
        eq(main0(b, z("2026-11-11T15:00Z")), pend(e.a, e.s), "backward: Tue skipped -> Wed 7 AM PST")
    }
    t.case("EZ skipRingAt on a series ring (hourly 1 AM feed) follows its feed both ways") {
        val a = daily(22, 0, id = 6, series = Series(180, 3, Series.HOURLY)).copy(skipRingAt = z("2026-11-10T09:00Z"))
        val now = z("2026-11-09T20:00Z")
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2026-11-09T18:00Z"), 6), LA, DEN, now)
        eqT(z("2026-11-10T08:00Z"), a2.skipRingAt, "forward: Denver's 1 AM feed")
        eq(0, zoneDue(a2, s2, now, DEN).rings.size, "forward: nothing due")
        eq(listOf(z("2026-11-10T05:00Z"), z("2026-11-10T11:00Z"), z("2026-11-10T14:00Z")),
            Engine.ringsBetween(a2, null, s2, s2.watermark, z("2026-11-10T15:00Z"), DEN, 10).map { it.at }, "forward: 10 PM, (1 AM skipped), 4 AM, 7 AM MST")
        val (b2, _) = Engine.onZoneChanged(a2, s2, DEN, LA, now)
        eqT(z("2026-11-10T09:00Z"), b2.skipRingAt, "back to LA: the 1 AM PST feed again")
    }
    t.case("EZ DST-gap target: TPE -> LA, a skipped 2:30 AM on spring-forward day stays on the engine's gap ring (03:00 PDT)") {
        val skip = Engine.instantFor(day("2027-03-14"), 2, 30, TPE)
        val a = daily(2, 30, id = 7).copy(skipOccurrence = skip)
        val now = z("2027-03-13T12:00Z")
        eqT(z("2027-03-14T10:00Z"), Engine.zoneWall(skip, TPE, LA), "F9: plain zoneWall maps a gap time to the transition instant (03:00 PDT), the same rule as instantFor (before F9 java.time moved it to 03:30)")
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2027-03-13T11:00Z"), 7), TPE, LA, now)
        eqT(z("2027-03-14T10:00Z"), a2.skipOccurrence, "skip = the gap ring instant (Engine.instantFor)")
        val d = zoneDue(a2, s2, now, LA)
        eq(0, d.rings.size, "nothing due: ${d.rings}")
        eq(main0(a, z("2027-03-15T09:30Z")), pend(d.a, d.s), "Mar 14 skipped -> Mar 15 2:30 AM PDT")
    }
    t.case("EZ seriesStopOccurrence (Turn off the rest at 10 PM PST) follows the occurrence: no late series rings in Denver") {
        val a = daily(22, 0, id = 10, series = Series(10, 3))
        val s = st(z("2026-11-09T06:00:20Z"), 10).copy(seriesStopOccurrence = z("2026-11-09T06:00Z"))
        val now = z("2026-11-09T06:05Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, now)
        eqT(z("2026-11-09T05:00Z"), s2.seriesStopOccurrence, "stop = Denver 10 PM")
        val d = zoneDue(a2, s2, now, DEN)
        eq(0, d.rings.size, "no 10:10 / 10:20 / 10:30 MST late rings: ${d.rings}")
        eq(main0(a, z("2026-11-10T05:00Z")), pend(d.a, d.s, zone = DEN), "next = Mon 10 PM MST")
    }
    // ------------------------------------------------------------------------------------------------ no-ops
    t.case("EZ from == to: onZoneChanged changes nothing") {
        val (a, s) = Engine.onCreated(Alarm(id = 22, hour = 21, minute = 31), z("2026-11-09T05:25:32Z"))
        eq(a to s, Engine.onZoneChanged(a, s, LA, LA, hop), "one-off")
        val h = Alarm(id = 13, hour = 22, minute = 0, date = day("2026-11-08"), series = Series(180, 3, Series.HOURLY), skipRingAt = z("2026-11-09T06:00Z"))
        val hs = AlarmState(13, watermark = z("2026-11-09T03:40Z"))
        eq(h to hs, Engine.onZoneChanged(h, hs, LA, LA, hop), "hourly with a skip")
        eq(h to hs, Engine.onZoneChanged(h, hs, LA, ZoneId.of("America/Los_Angeles"), hop), "same id, another instance")
    }
    // ------------------------------------------------------------------------------------------------ big hop
    t.case("EZ +14 h hop LA -> Dhaka: late rings <= 30 min ring, older ones = one Missed set, nothing twice, nothing silent") {
        val now = z("2026-11-09T03:00Z") // Sun 7 PM PST -> Mon 9 AM Dhaka: wall time (Sun 19:00, Mon 09:00] jumped over
        val old = z("2026-11-01T12:00Z")
        data class C(val a: Alarm, val s: AlarmState, val want: List<Pair<Long, Engine.Due>>)
        val (a6, s6) = Engine.onCreated(daily(21, 0, id = 6), z("2026-11-09T02:50Z"))
        val (a7, s7) = Engine.onCreated(daily(8, 50, id = 7), z("2026-11-09T02:50Z"))
        val hourly = daily(20, 30, id = 4, series = Series(120, 6, Series.HOURLY)).copy(armedAt = old)
        val cs = listOf(
            C(daily(8, 45, id = 1).copy(armedAt = old), st(z("2026-11-08T16:45:20Z"), 1), listOf(z("2026-11-09T02:45Z") to Engine.Due.LATE)),
            C(daily(7, 0, id = 2).copy(armedAt = old), st(z("2026-11-08T15:00:20Z"), 2), listOf(z("2026-11-09T01:00Z") to Engine.Due.MISSED)),
            C(daily(23, 0, id = 3).copy(armedAt = old), st(z("2026-11-08T07:00:20Z"), 3), listOf(z("2026-11-08T17:00Z") to Engine.Due.MISSED)),
            C(hourly, st(z("2026-11-08T16:30:20Z"), 4),
                (0..5).map { z("2026-11-08T14:30Z") + it * 120 * M to Engine.Due.MISSED } + listOf(z("2026-11-09T02:30Z") to Engine.Due.LATE)),
            C(Alarm(id = 5, hour = 18, minute = 30, armedAt = z("2026-11-08T12:00Z")),
                AlarmState(5, watermark = z("2026-11-09T02:30:20Z"), snoozeUntil = z("2026-11-09T03:05Z"), snoozeOccurrence = z("2026-11-09T02:30Z"), snoozeCount = 1),
                emptyList()),
            C(a6, s6, listOf(z("2026-11-08T15:00Z") to Engine.Due.MISSED)),
            C(a7, s7, listOf(z("2026-11-09T02:50Z") to Engine.Due.LATE)),
        )
        var missed = 0
        var late = 0
        for (c in cs) {
            val (a2, s2) = Engine.onZoneChanged(c.a, c.s, LA, DAC, now)
            val d = zoneDue(a2, s2, now, DAC)
            eq(c.want.map { iso(it.first) to it.second }, d.rings.map { iso(it.first.at) to it.second }, "alarm ${c.a.id} due rings")
            for ((r, due) in d.rings) {
                if (due == Engine.Due.MISSED) missed++ else late++
                yes(now - r.at > 30 * M == (due == Engine.Due.MISSED), "alarm ${c.a.id}: ${iso(r.at)} late ${(now - r.at) / M} min -> $due")
                val w = localIn(r.at, DAC)
                yes(w > localIn(now, LA) && w <= localIn(now, DAC), "alarm ${c.a.id}: ${iso(r.at)} (Dhaka $w) is inside the jumped-over wall time")
            }
            eq(d.rings.size, d.rings.map { it.first.at }.toSet().size, "alarm ${c.a.id}: no ring twice")
            eq(0, zoneDue(d.a, d.s, now, DAC).rings.size, "alarm ${c.a.id}: a second pass finds nothing")
            val next = pend(d.a, d.s, zone = DAC)
            yes(next == null || next.at > now, "alarm ${c.a.id}: next ring ahead: $next")
        }
        eq(9, missed, "Missed rings (one grouped notice in the app)")
        eq(3, late, "late rings")
        val p5 = Engine.onZoneChanged(cs[4].a, cs[4].s, LA, DAC, now)
        eq(cs[4].a to cs[4].s, p5, "a pinned one-off (it rang, snoozed) keeps every instant")
        eq(RingKind.SNOOZE, pend(p5.first, p5.second, zone = DAC)?.kind, "its snooze still rings at 7:05 PM PST's instant")
    }
    // ------------------------------------------------------------------------------------------------ guards
    t.case("EZ active-ring guard: an hourly feed ringing at the hop is not rung again by the new zone's same instant") {
        val a = daily(22, 0, id = 8, series = Series(60, 5, Series.HOURLY)).copy(armedAt = z("2026-11-01T12:00Z"))
        val r = Ring(8, z("2026-11-09T07:00Z"), z("2026-11-09T06:00Z"), 1, RingKind.SERIES) // 11 PM PST feed
        val s = Engine.onRingFired(a, st(z("2026-11-09T06:00:30Z"), 8), r)
        val now = z("2026-11-09T07:10Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, now, ringing = r)
        yes(s2.watermark >= r.at, "watermark kept at/after the ringing ring: ${iso(s2.watermark)}")
        eq(Ring(8, z("2026-11-09T08:00Z"), z("2026-11-09T05:00Z"), 3, RingKind.SERIES), pend(a2, s2, zone = DEN), "next = 1 AM MST feed")
        val (a3, s3) = Engine.onZoneChanged(a, s, LA, DEN, now)
        eq(Ring(8, z("2026-11-09T07:00Z"), z("2026-11-09T05:00Z"), 2, RingKind.SERIES), pend(a3, s3, zone = DEN), "witness without the guard: the ringing instant comes back")
    }
    t.case("EZ stale-ring guard: a ring made stale by an edit stays stale across the hop") {
        val a0 = daily(7, 0, id = 9).copy(armedAt = z("2026-11-01T12:00Z"))
        val r = main0(a0, D1)
        val (a1, s1) = Engine.onEdited(a0, a0.copy(minute = 30), Engine.onRingFired(a0, st(D1 - 60 * M, 9), r), D1 + 60_000)
        yes(Engine.isStaleRing(a1, s1, r), "witness: stale before the hop")
        val (a2, s2) = Engine.onZoneChanged(a1, s1, LA, DEN, D1 + 2 * M, ringing = r)
        yes(Engine.isStaleRing(a2, s2, r), "still stale after the hop")
        yes(s2.watermark >= r.at, "watermark >= the ringing ring")
    }
    t.case("EZ fall-back overlap: hop from LA's second 1 AM hour uses the high-water wall clock (no double 1:50 AM)") {
        val a = daily(1, 50, id = 11).copy(armedAt = z("2026-10-01T12:00Z"))
        val s = st(z("2026-11-01T09:20Z"), 11) // 1:20 AM PST (second pass); 1:50 AM PDT rang at 08:50Z
        val now = z("2026-11-01T09:20:30Z")
        eqT(z("2026-10-31T17:20Z"), Engine.zoneWall(s.watermark, LA, TPE), "plain wall clock of the watermark: 1:20 AM")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, TPE, now)
        eqT(z("2026-10-31T17:59:59.999Z"), s2.watermark, "high-water wall clock: 1:59:59.999 AM")
        val d = zoneDue(a2, s2, now, TPE)
        eq(0, d.rings.size, "1:50 AM Taipei (already rung as 1:50 AM PDT): ${d.rings}")
        eq(main0(a, z("2026-11-01T17:50Z")), pend(d.a, d.s, zone = TPE), "next = Mon 1:50 AM Taipei")
    }
    t.case("EZ twin floor: Phoenix -> Denver on Denver's spring-forward day, a series ring that rang is not rung again") {
        // 1 AM + 3 rings every 60 min. Phoenix (no DST): 08:00Z, 09:00Z, 10:00Z, 11:00Z. Denver's 1 AM MST occurrence
        // (08:00Z) has the same instants, but its wall clock jumped 2 -> 3 AM at 09:00Z, so HW(watermark) alone (Phoenix
        // 3:00:20 AM -> 3:00:20 AM MDT = 09:00:20Z) would bring ring #2 (10:00Z, rang 1 min ago) back as a late ring.
        val a = daily(1, 0, id = 12, series = Series(60, 3)).copy(armedAt = z("2027-03-01T12:00Z"))
        val s = st(z("2027-03-14T10:00:20Z"), 12) // ring #2 at 10:00Z rang (3 AM Phoenix)
        val now = z("2027-03-14T10:01Z")
        eq(Ring(12, z("2027-03-14T10:00Z"), z("2027-03-14T08:00Z"), 2, RingKind.SERIES),
            pend(a, s.copy(watermark = z("2027-03-14T09:00:20Z")), zone = DEN), "witness: with HW(watermark) only, #2 is due again")
        val (a2, s2) = Engine.onZoneChanged(a, s, PHX, DEN, now)
        eqT(z("2027-03-14T10:00Z"), s2.watermark, "watermark = the twin of ring #2 (never later than before)")
        val d = zoneDue(a2, s2, now, DEN)
        eq(0, d.rings.size, "nothing rings twice: ${d.rings}")
        eq(Ring(12, z("2027-03-14T11:00Z"), z("2027-03-14T08:00Z"), 3, RingKind.SERIES), pend(d.a, d.s, zone = DEN), "next = ring #3")
    }
    t.case("EZ spent skip: backward Taipei -> LA keeps it (the same date's 4 AM PST rings); forward LA -> Denver applies it (no Missed twin)") {
        // backward: Mon Nov 2 4 AM Taipei (Nov 1 20:00Z) was skipped there; at Sun 10:03 PM PST, Mon 4 AM PST is ahead
        val a = daily(4, 0, id = 14).copy(skipOccurrence = z("2026-11-01T20:00Z"))
        val now = z("2026-11-02T06:03Z")
        val (a2, s2) = Engine.onZoneChanged(a, st(z("2026-11-02T05:00Z"), 14), TPE, LA, now)
        eqT(z("2026-11-01T20:00Z"), a2.skipOccurrence, "spent skip kept as it was (its twin, Mon 4 AM PST, is ahead)")
        val d = zoneDue(a2, s2, now, LA)
        eq(0, d.rings.size, "nothing due: ${d.rings}")
        eq(main0(a, z("2026-11-02T12:00Z")), pend(d.a, d.s), "Mon 4 AM PST rings (when in doubt, the alarm rings)")
        // forward: Mon 7 AM PST (15:00Z) skipped; at 8 AM PST -> 9 AM MST its twin Mon 7 AM MST (14:00Z) was jumped over
        val b = daily(7, 0, id = 15).copy(skipOccurrence = z("2026-11-09T15:00Z"))
        val now2 = z("2026-11-09T16:00Z")
        val (b2, u2) = Engine.onZoneChanged(b, st(z("2026-11-08T15:00:20Z"), 15), LA, DEN, now2) // Sun's 7 AM PST rang
        eqT(z("2026-11-09T14:00Z"), b2.skipOccurrence, "spent skip, twin in the past: translated")
        eqT(z("2026-11-08T14:00:20Z"), u2.watermark, "watermark = Sun 7:00:20 AM MST")
        val e = zoneDue(b2, u2, now2, DEN)
        eq(0, e.rings.size, "the skipped Mon 7 AM MST is not Missed: ${e.rings}")
        eq(main0(b, z("2026-11-10T14:00Z")), pend(e.a, e.s, zone = DEN), "next = Tue 7 AM MST")
        eq(listOf(main0(b, z("2026-11-09T14:00Z")) to Engine.Due.MISSED), zoneDue(b2.copy(skipOccurrence = b.skipOccurrence), u2, now2, DEN).rings,
            "witness: an untranslated skip would give a Missed notice for the skipped morning")
    }
    // 0.2.0 fix lane F9 (review R5-delta3: MUST-1 / SHOULD-1 / SHOULD-2): UnitZoneF9.kt
    zoneCasesF9(t)
}
