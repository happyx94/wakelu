package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2.0, fix lane F10 (review R5_delta4.md; record fix-F10.md).
 *  SHOULD-1: a MISSED ring of the alarm (a ring found more than 30 min late by the due pass, never rung) no longer
 *  clears a snooze that is still pending (snoozeUntil > max(watermark, that ring)): the snooze rings at its own
 *  instant (late when it is already due), once. A MISSED SNOOZE ring itself and a ring at the snooze's own instant
 *  still consume it; the wake-up check rule is unchanged (any reached ring of the alarm consumes a pending check).
 *  (Fix lane F12 changed that check rule too: a Missed ring keeps a check pending at a later instant; the guards case
 *  below is flipped, UnitZoneF12.kt has the F12 cases.)
 *  N3 = the reviewer's probe (Probe.kt "N3"), UI values only.
 * Nov 2026: PST = UTC-8, MST = UTC-7. */

fun zoneCasesF10(t: Suite) {
    t.case("F10 SHOULD-1 N3: HOURLY 10 PM every 2 h x 5, snooze 30, two auto-snoozes, LA -> Denver at 09:35Z: the late feed is Missed, the 09:40Z snooze still rings once") {
        val a = Alarm(id = 60, hour = 22, minute = 0, days = Days.EVERY_DAY, series = Series(120, 5, Series.HOURLY), snoozeMin = 30,
            snoozeMax = 3, armedAt = z("2026-11-01T00:00Z"))
        val o = z("2026-11-10T06:00Z") // 10 PM PST Mon Nov 9
        val r = Ring(60, o + 2 * 60 * M, o, 1, RingKind.SERIES) // the 12 AM PST feed, 08:00Z
        eq(r, pend(a, AlarmState(60, watermark = r.at - 1)), "witness: the 12 AM PST feed")
        var s = Engine.onRingFired(a, AlarmState(60, watermark = r.at - 1), r)
        s = Engine.onRingResolved(a, null, s, r, RingOutcome.SNOOZE, r.at + 20 * M, LA).second // auto-silence 08:20 -> 08:50
        val sr = pend(a, s)!!
        eq(Ring(60, z("2026-11-10T08:50Z"), o, -1, RingKind.SNOOZE), sr, "witness: the snooze ring 08:50Z")
        s = Engine.onRingFired(a, s, sr)
        s = Engine.onRingResolved(a, null, s, sr, RingOutcome.SNOOZE, sr.at + 20 * M, LA).second // 09:10 -> 09:40
        eqT(z("2026-11-10T08:50Z"), s.watermark, "witness watermark")
        eqT(z("2026-11-10T09:40Z"), s.snoozeUntil, "witness snooze")
        eq(2, s.snoozeCount, "witness snooze count")
        val now = z("2026-11-10T09:35Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, now)
        eqT(s.snoozeUntil, s2.snoozeUntil, "onZoneChanged keeps the snooze")
        val d = zoneDue(a2, s2, now, DEN)
        // Denver's 10 PM MST occurrence = 05:00Z; its feeds 07:00Z (<= the kept watermark 08:50Z: handled) and 09:00Z
        // (35 min late at the hop: Missed notice)
        eq(listOf(Ring(60, z("2026-11-10T09:00Z"), z("2026-11-10T05:00Z"), 2, RingKind.SERIES) to Engine.Due.MISSED), d.rings,
            "the late 12 AM MST feed gets its Missed notice")
        eqT(z("2026-11-10T09:40Z"), d.s.snoozeUntil, "the snooze is still pending after the Missed feed")
        eq(listOf(z("2026-11-10T09:40Z") to RingKind.SNOOZE, z("2026-11-10T11:00Z") to RingKind.SERIES),
            walkF9(d.a, d.s, z("2026-11-10T11:30Z"), DEN).map { it.at to it.kind },
            "the snooze rings once at 09:40Z, then the 4 AM MST feed; nothing rings twice")
    }
    t.case("F10 SHOULD-1 phone off: daily 7 AM + 10 min x 1, snoozed 30 min, phone off 7:05-7:45 AM: the series ring is Missed, the snooze still rings (late), once") {
        val a = daily(7, 0, id = 61, series = Series(10, 1)).copy(snoozeMin = 30, armedAt = z("2026-11-01T00:00Z"))
        val occ = z("2026-11-12T15:00Z") // 7 AM PST
        val s0 = st(z("2026-11-11T16:00Z"), 61)
        eq(main0(a, occ), pend(a, s0), "witness: 7 AM PST")
        val (_, s1) = Engine.onRingResolved(a, null, Engine.onRingFired(a, s0, main0(a, occ)), main0(a, occ), RingOutcome.SNOOZE,
            occ + 20_000L, LA)
        eqT(z("2026-11-12T15:30:20Z"), s1.snoozeUntil, "witness snooze")
        val now = z("2026-11-12T15:45Z")
        val d = zoneDue(a, s1, now, LA)
        eq(listOf(Ring(61, z("2026-11-12T15:10Z"), occ, 1, RingKind.SERIES) to Engine.Due.MISSED,
            Ring(61, z("2026-11-12T15:30:20Z"), occ, -1, RingKind.SNOOZE) to Engine.Due.LATE), d.rings,
            "7:10 AM Missed (35 min), then the 7:30:20 AM snooze rings 15 min late")
        eqT(0L, d.s.snoozeUntil, "the snooze was consumed by its own ring (no second ring)")
        eq(null, pend(d.a, d.s)?.takeIf { it.at <= z("2026-11-13T14:00Z") }, "nothing else today")
    }
    t.case("F10 SHOULD-1 one-off: a Missed series ring keeps the one-off on while its snooze is pending; it ends after the snooze") {
        val a = Alarm(id = 62, hour = 7, minute = 0, series = Series(10, 1), snoozeMin = 30, armedAt = z("2026-11-12T14:00Z"))
        val occ = z("2026-11-12T15:00Z")
        val s0 = AlarmState(62, watermark = z("2026-11-12T14:00Z"))
        eq(main0(a, occ), pend(a, s0), "witness: 7 AM PST today")
        val (a1, s1) = Engine.onRingResolved(a, null, Engine.onRingFired(a, s0, main0(a, occ)), main0(a, occ), RingOutcome.SNOOZE,
            occ + 20_000L, LA)
        val now = z("2026-11-12T15:45Z")
        val d = zoneDue(a1, s1, now, LA)
        eq(listOf(Ring(62, z("2026-11-12T15:10Z"), occ, 1, RingKind.SERIES) to Engine.Due.MISSED,
            Ring(62, z("2026-11-12T15:30:20Z"), occ, -1, RingKind.SNOOZE) to Engine.Due.LATE), d.rings, "the snooze rings late")
        eq(true, d.a.enabled, "still on: its snooze is ringing")
        val (e, _) = Engine.onRingResolved(d.a, null, d.s, Ring(62, z("2026-11-12T15:30:20Z"), occ, -1, RingKind.SNOOZE),
            RingOutcome.DISMISS, now + 10_000L, LA)
        eq(false, e.enabled, "dismissing the snooze ends the one-off")
    }
    t.case("F10 SHOULD-1 guards: a Missed SNOOZE ring and a Missed ring at the snooze's own instant still consume it; (F12) a later pending check is kept") {
        val a = daily(7, 0, id = 63, series = Series(10, 3)).copy(snoozeMin = 10, armedAt = z("2026-11-01T00:00Z"))
        val occ = z("2026-11-12T15:00Z")
        // the snooze ring itself is Missed: cleared, never revived
        val sn = AlarmState(63, watermark = occ, snoozeUntil = z("2026-11-12T15:05Z"), snoozeOccurrence = occ, snoozeCount = 1)
        val rs = Ring(63, z("2026-11-12T15:05Z"), occ, -1, RingKind.SNOOZE)
        eq(rs, pend(a, sn), "witness: the snooze ring")
        val (_, u) = Engine.onRingResolved(a, null, sn, rs, RingOutcome.MISSED, z("2026-11-12T15:40Z"), LA)
        eqT(0L, u.snoozeUntil, "a Missed snooze ring is consumed")
        // same instant: the 7:10 series ring wins over the 7:10 snooze; Missed, it consumes the snooze
        val tie = AlarmState(63, watermark = z("2026-11-12T15:05Z"), snoozeUntil = z("2026-11-12T15:10Z"), snoozeOccurrence = occ, snoozeCount = 1)
        val r1 = Ring(63, z("2026-11-12T15:10Z"), occ, 1, RingKind.SERIES)
        eq(r1, pend(a, tie), "witness: the series ring wins the tie")
        val (_, v) = Engine.onRingResolved(a, null, tie, r1, RingOutcome.MISSED, z("2026-11-12T15:45Z"), LA)
        eqT(0L, v.snoozeUntil, "a Missed ring at the snooze's instant consumes it (one wake-up, one ring)")
        // fix lane F12 (flipped): a Missed ring of the alarm no longer consumes a wake-up check pending at a LATER
        // instant (SPEC_0.2 §2 "Never stray", amended); the chain's occurrence / count stay (F12 item 2)
        val b = a.copy(id = 64, wakeCheckMin = 10)
        val wk = AlarmState(64, watermark = occ, wakePromptAt = z("2026-11-12T15:10:30Z"), wakeRingAt = z("2026-11-12T15:12:30Z"),
            wakeOccurrence = occ, wakeCount = 1)
        val (_, w) = Engine.onRingResolved(b, null, wk, Ring(64, z("2026-11-12T15:10Z"), occ, 1, RingKind.SERIES), RingOutcome.MISSED,
            z("2026-11-12T15:45Z"), LA)
        eqT(z("2026-11-12T15:12:30Z"), w.wakeRingAt, "F12: the later check is kept")
        eqT(z("2026-11-12T15:10:30Z"), w.wakePromptAt, "its prompt too")
        eq(1, w.wakeCount, "F12 item 2: its count too")
        eqT(occ, w.wakeOccurrence, "and its occurrence")
    }
    // fix lane F12 (Missed rings keep a later wake-up check; kept chains keep their bookkeeping): UnitZoneF12.kt
    zoneCasesF12(t)
}
