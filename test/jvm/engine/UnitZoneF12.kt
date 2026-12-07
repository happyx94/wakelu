package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2.0, fix lane F12 (coordinator ruling fix-F12-task.md; record fix-F12.md).
 *  Item 1: a MISSED ring of the alarm (found more than 30 min late by the due pass, it never rang) that is not a
 *  WAKE_CHECK ring no longer clears a wake-up check still pending at a LATER instant (wakeRingAt > max(watermark, that
 *  ring)): the check rings at its own instant (late when it is already due; its "Still up?" prompt is posted at once
 *  when its time passed), once. A MISSED WAKE_CHECK ring itself, a MISSED ring at the check's own instant and every
 *  ring that actually rings still consume it. (F10 probe chk, run 20261109T110720Z-db-f10-chk-3d2a: LOST=144.)
 *  Item 2: when a MISSED ring keeps a snooze (F10) or a check (F12), it never rang, so no fresh wake-up began: the kept
 *  chain's occurrence and counters (snoozeOccurrence / snoozeCount, wakeOccurrence / wakeCount) stay as they were. F10
 *  re-pinned / reset them: "Turn off the rest" on a kept snooze could name the NEXT day's occurrence and silently stop
 *  its series; snoozeMax and the 3-check cap were restarted by a ring that never rang.
 * Nov 2026: PST = UTC-8, MST = UTC-7. */

/** The due-pass rings of [d] with their occurrence and verdict (readable failure messages). */
private fun f12Due(d: ZoneDue): List<String> =
    d.rings.map { "${it.first.kind}#${it.first.index}@${iso(it.first.at)}/occ=${iso(it.first.occurrence)}=${it.second}" }

fun zoneCasesF12(t: Suite) {
    // ------------------------------------------------------------------------------------------------ item 1
    t.case("F12 item 1 (F10 worked example): HOURLY 10 PM every 2 h x 5, snooze 30, 10-min check after the 08:50Z snooze ring, LA -> Denver at 09:30:30Z: the 09:00Z feed is Missed, the 09:31Z check rings once, then the 4 AM MST feed") {
        val a = Alarm(id = 72, hour = 22, minute = 0, days = Days.EVERY_DAY, series = Series(120, 5, Series.HOURLY), snoozeMin = 30,
            snoozeMax = 3, armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = 10)
        val o = z("2026-11-10T06:00Z") // 10 PM PST Mon Nov 9
        val r = Ring(72, z("2026-11-10T08:00Z"), o, 1, RingKind.SERIES) // the 12 AM PST feed
        eq(r, pend(a, AlarmState(72, watermark = r.at - 1)), "witness: the 12 AM PST feed")
        var s = Engine.onRingFired(a, AlarmState(72, watermark = r.at - 1), r)
        s = Engine.onRingResolved(a, null, s, r, RingOutcome.SNOOZE, z("2026-11-10T08:20Z"), LA).second // auto-silence -> 08:50Z
        val sr = Ring(72, z("2026-11-10T08:50Z"), o, -1, RingKind.SNOOZE)
        eq(sr, pend(a, s), "witness: the snooze ring 08:50Z")
        s = Engine.onRingFired(a, s, sr)
        s = Engine.onRingResolved(a, null, s, sr, RingOutcome.DISMISS, z("2026-11-10T09:19Z"), LA).second
        eqT(z("2026-11-10T09:29Z"), s.wakePromptAt, "witness: check prompt 09:29Z")
        eqT(z("2026-11-10T09:31Z"), s.wakeRingAt, "witness: check ring 09:31Z")
        eq(1, s.wakeCount, "witness: check 1")
        eqT(z("2026-11-10T08:50Z"), s.watermark, "witness watermark")
        val hop = z("2026-11-10T09:30:30Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, hop)
        eqT(s.wakeRingAt, s2.wakeRingAt, "onZoneChanged keeps the check (F9 MUST-1)")
        eqT(s.watermark, s2.watermark, "F9 MUST-1: the watermark stays while the check is pending")
        val d = zoneDue(a2, s2, hop, DEN)
        eq(listOf("SERIES#2@2026-11-10T09:00:00Z/occ=2026-11-10T05:00:00Z=MISSED"), f12Due(d),
            "the 12 AM MST feed (09:00Z, 30.5 min late) gets its Missed notice")
        eqT(z("2026-11-10T09:31Z"), d.s.wakeRingAt, "F12: the check is still pending after the Missed feed")
        eqT(z("2026-11-10T09:29Z"), d.s.wakePromptAt, "F12: its prompt too")
        eqT(o, d.s.wakeOccurrence, "the check still belongs to the wake-up it checks")
        eq(1, d.s.wakeCount, "F12 item 2: the Missed feed never rang: the check chain is not restarted")
        eqT(z("2026-11-10T09:29Z"), Engine.wakePrompt(d.a, null, d.s), "\"Still up?\" is due: the app posts it at once")
        val wc = Ring(72, z("2026-11-10T09:31Z"), o, -2, RingKind.WAKE_CHECK)
        eq(wc, pend(d.a, d.s, zone = DEN), "the next ring: the check, 09:31Z")
        val f = Engine.onRingFired(d.a, d.s, wc)
        val next = Ring(72, z("2026-11-10T11:00Z"), z("2026-11-10T05:00Z"), 3, RingKind.SERIES)
        eq(next, pend(d.a, f, zone = DEN), "once it rang, the check can't ring again")
        val (a3, s3) = Engine.onRingResolved(d.a, null, f, wc, RingOutcome.DISMISS, z("2026-11-10T09:31:30Z"), DEN)
        eq(2, s3.wakeCount, "its dismiss continues the chain: check 2")
        val (a4, s4) = Engine.onWakeConfirmed(a3, s3, z("2026-11-10T09:42Z"), DEN, forRingAt = s3.wakeRingAt)
        eqT(0L, s4.wakeRingAt, "I'm up")
        eq(next, pend(a4, s4, zone = DEN), "then the 4 AM MST feed (SERIES#3, 11:00Z)")
    }
    t.case("F12 item 1+2 cap: HOURLY 7 AM every 60 min x 2, check 10 min, check 3 pending at 16:02Z, phone off 15:55-16:31Z: the 16:00Z feed is Missed, check 3 rings late once, no 4th check") {
        val a = daily(7, 0, id = 73, series = Series(60, 2, Series.HOURLY)).copy(armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = 10)
        val o = z("2026-11-12T15:00Z") // 7 AM PST Thu Nov 12
        val s0 = st(z("2026-11-11T17:30Z"), 73) // after Wednesday's last feed (17:00Z)
        eq(main0(a, o), pend(a, s0), "witness: 7 AM PST")
        var s = Engine.onRingResolved(a, null, Engine.onRingFired(a, s0, main0(a, o)), main0(a, o), RingOutcome.DISMISS,
            z("2026-11-12T15:00:30Z"), LA).second
        for ((at, answer) in listOf(z("2026-11-12T15:12:30Z") to z("2026-11-12T15:30Z"), z("2026-11-12T15:42Z") to z("2026-11-12T15:50Z"))) {
            val c = Ring(73, at, o, -2, RingKind.WAKE_CHECK)
            eq(c, pend(a, s), "witness: check ring ${iso(at)}")
            s = Engine.onRingResolved(a, null, Engine.onRingFired(a, s, c), c, RingOutcome.DISMISS, answer, LA).second
        }
        eq(3, s.wakeCount, "witness: check 3 of 3")
        eqT(z("2026-11-12T16:02Z"), s.wakeRingAt, "witness: check 3 rings at 16:02Z")
        eq(Ring(73, z("2026-11-12T16:00Z"), o, 1, RingKind.SERIES), pend(a, s), "witness: the 8 AM feed comes first")
        val now = z("2026-11-12T16:31Z")
        val d = zoneDue(a, s, now, LA)
        eq(listOf("SERIES#1@2026-11-12T16:00:00Z/occ=2026-11-12T15:00:00Z=MISSED",
            "WAKE_CHECK#-2@2026-11-12T16:02:00Z/occ=2026-11-12T15:00:00Z=LATE"), f12Due(d),
            "the 8 AM feed is Missed (31 min); check 3 rings 29 min late")
        eq(3, d.s.wakeCount, "F12 item 2: the Missed feed did not restart the chain")
        val (_, e) = Engine.onRingResolved(d.a, null, d.s, d.rings[1].first, RingOutcome.DISMISS, now + 10_000L, LA)
        eqT(0L, e.wakeRingAt, "the cap: no 4th check")
        eq(Ring(73, z("2026-11-12T17:00Z"), o, 2, RingKind.SERIES), pend(d.a, e), "next: the 9 AM feed")
    }
    t.case("F12 item 1 one-off: 7 AM + 10 min x 1, check 10 min, phone off 7:05-7:41 AM: the series ring is Missed, the one-off stays on, its check rings late once, I'm up ends it") {
        val a = Alarm(id = 74, hour = 7, minute = 0, series = Series(10, 1), wakeCheckMin = 10, armedAt = z("2026-11-12T14:00Z"))
        val o = z("2026-11-12T15:00Z")
        val s0 = AlarmState(74, watermark = z("2026-11-12T14:00Z"))
        eq(main0(a, o), pend(a, s0), "witness: 7 AM PST today")
        val (a1, s1) = Engine.onRingResolved(a, null, Engine.onRingFired(a, s0, main0(a, o)), main0(a, o), RingOutcome.DISMISS,
            z("2026-11-12T15:00:30Z"), LA)
        eqT(z("2026-11-12T15:12:30Z"), s1.wakeRingAt, "witness: check ring 7:12:30 AM")
        eq(Ring(74, z("2026-11-12T15:10Z"), o, 1, RingKind.SERIES), pend(a1, s1), "witness: the 7:10 series ring comes first")
        val now = z("2026-11-12T15:41Z")
        val d = zoneDue(a1, s1, now, LA)
        eq(listOf("SERIES#1@2026-11-12T15:10:00Z/occ=2026-11-12T15:00:00Z=MISSED",
            "WAKE_CHECK#-2@2026-11-12T15:12:30Z/occ=2026-11-12T15:00:00Z=LATE"), f12Due(d),
            "7:10 Missed (31 min), then the check rings 28.5 min late")
        eq(true, d.a.enabled, "still on: its check is ringing")
        val (e, es) = Engine.onRingResolved(d.a, null, d.s, d.rings[1].first, RingOutcome.DISMISS, now + 10_000L, LA)
        eq(true, e.enabled, "dismissing the check starts check 2: still on")
        eq(2, es.wakeCount, "check 2")
        val (f, fs) = Engine.onWakeConfirmed(e, es, z("2026-11-12T15:52Z"), LA, forRingAt = es.wakeRingAt)
        eq(false, f.enabled, "I'm up ends the one-off")
        eq(true, Engine.isFinished(f, null, fs, LA), "finished")
    }
    t.case("F12 item 1 guards: a Missed check ring, a Missed ring at the check's own instant and a ring that rings still consume the check; a later check is kept") {
        val a = daily(7, 0, id = 75, series = Series(10, 3)).copy(armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = 10)
        val o = z("2026-11-12T15:00Z")
        val wk = AlarmState(75, watermark = o, snoozeOccurrence = o, wakePromptAt = z("2026-11-12T15:10:30Z"),
            wakeRingAt = z("2026-11-12T15:12:30Z"), wakeOccurrence = o, wakeCount = 1)
        val r1 = Ring(75, z("2026-11-12T15:10Z"), o, 1, RingKind.SERIES)
        eq(r1, pend(a, wk), "witness: the 7:10 series ring comes first")
        // later check, Missed series ring: kept, chain untouched
        val (_, k) = Engine.onRingResolved(a, null, wk, r1, RingOutcome.MISSED, z("2026-11-12T15:45Z"), LA)
        eq(wk.copy(watermark = r1.at), k, "kept: only the watermark moves")
        // the check ring itself is Missed: cleared, never revived
        val cr = Ring(75, z("2026-11-12T15:12:30Z"), o, -2, RingKind.WAKE_CHECK)
        val (_, u) = Engine.onRingResolved(a, null, k, cr, RingOutcome.MISSED, z("2026-11-12T15:45Z"), LA)
        eqT(0L, u.wakeRingAt, "a Missed check ring is consumed")
        eqT(0L, u.wakePromptAt, "its prompt too")
        // same instant: the 7:20 series ring wins over a 7:20 check; Missed, it consumes the check (one ring per instant)
        val tie = wk.copy(watermark = z("2026-11-12T15:10Z"), wakePromptAt = z("2026-11-12T15:18Z"), wakeRingAt = z("2026-11-12T15:20Z"))
        val r2 = Ring(75, z("2026-11-12T15:20Z"), o, 2, RingKind.SERIES)
        eq(r2, pend(a, tie), "witness: the series ring wins the tie")
        val (_, v) = Engine.onRingResolved(a, null, tie, r2, RingOutcome.MISSED, z("2026-11-12T15:55Z"), LA)
        eqT(0L, v.wakeRingAt, "a Missed ring at the check's instant consumes it")
        // a ring that actually rings (on time / late) consumes the check, as before
        eqT(0L, Engine.onRingFired(a, wk, r1).wakeRingAt, "the 7:10 ring rings: the check is consumed")
        // a Missed SNOOZE ring of another chain keeps a later check too (any kind but WAKE_CHECK)
        val both = wk.copy(snoozeUntil = z("2026-11-12T15:05Z"), snoozeCount = 1)
        val sr = Ring(75, z("2026-11-12T15:05Z"), o, -1, RingKind.SNOOZE)
        val (_, w) = Engine.onRingResolved(a, null, both, sr, RingOutcome.MISSED, z("2026-11-12T15:40Z"), LA)
        eqT(0L, w.snoozeUntil, "the Missed snooze ring is consumed")
        eqT(z("2026-11-12T15:12:30Z"), w.wakeRingAt, "the later check is kept")
    }
    // ------------------------------------------------------------------------------------------------ item 2
    t.case("F12 item 2 cross-occurrence: HOURLY 7 AM every 60 min x 23, last feed snoozed twice past the next 7 AM, phone off 6:55-7:40 AM: the kept snooze keeps its own occurrence; Turn off the rest does not stop the new day") {
        val a = daily(7, 0, id = 76, series = Series(60, 23, Series.HOURLY)).copy(snoozeMin = 30, armedAt = z("2026-11-01T00:00Z"))
        val o1 = z("2026-11-12T15:00Z") // 7 AM PST Thu Nov 12
        val o2 = z("2026-11-13T15:00Z") // 7 AM PST Fri Nov 13
        val r = Ring(76, z("2026-11-13T14:00Z"), o1, 23, RingKind.SERIES) // Thu's last feed, Fri 6 AM PST
        eq(r, pend(a, AlarmState(76, watermark = r.at - 1)), "witness: Thursday's 23rd feed")
        var s = Engine.onRingFired(a, AlarmState(76, watermark = r.at - 1), r)
        s = Engine.onRingResolved(a, null, s, r, RingOutcome.SNOOZE, z("2026-11-13T14:00:30Z"), LA).second // -> 14:30:30Z
        val sr = Ring(76, z("2026-11-13T14:30:30Z"), o1, -1, RingKind.SNOOZE)
        eq(sr, pend(a, s), "witness: the snooze ring")
        s = Engine.onRingFired(a, s, sr)
        s = Engine.onRingResolved(a, null, s, sr, RingOutcome.SNOOZE, z("2026-11-13T14:50:30Z"), LA).second // auto-silence -> 15:20:30Z
        eq(2, s.snoozeCount, "witness: 2 snoozes")
        eqT(z("2026-11-13T15:20:30Z"), s.snoozeUntil, "witness: the snooze crosses Friday's 7 AM")
        eq(main0(a, o2), pend(a, s), "witness: Friday's 7 AM comes first")
        val now = z("2026-11-13T15:40Z")
        val d = zoneDue(a, s, now, LA)
        eq(listOf("MAIN#0@2026-11-13T15:00:00Z/occ=2026-11-13T15:00:00Z=MISSED",
            "SNOOZE#-1@2026-11-13T15:20:30Z/occ=2026-11-12T15:00:00Z=LATE"), f12Due(d),
            "Friday 7 AM Missed (40 min); Thursday's snooze rings 19.5 min late and still carries Thursday's occurrence")
        eqT(o1, d.s.snoozeOccurrence, "F12 item 2: the kept chain keeps its occurrence")
        eq(2, d.s.snoozeCount, "and its snooze count")
        yes(Engine.canSnooze(d.a, d.s, d.rings[1].first), "snoozeMax 3: one snooze left")
        val (e, es) = Engine.onRingResolved(d.a, null, d.s, d.rings[1].first, RingOutcome.DISMISS_STOP_SERIES, now + 10_000L, LA)
        eqT(o1, es.seriesStopOccurrence, "Turn off the rest names Thursday's occurrence")
        eq(Ring(76, z("2026-11-13T16:00Z"), o2, 1, RingKind.SERIES), pend(e, es),
            "Friday's 8 AM feed still rings (F10: Friday's whole series was silently stopped)")
    }
    t.case("F12 item 2 HOURLY budget: 10 PM every 60 min x 5, snooze 30, snoozeMax 2, snoozed twice, phone off 10:55-11:35 PM: the feed is Missed, the kept snooze rings late and can't be snoozed a 3rd time") {
        val a = daily(22, 0, id = 77, series = Series(60, 5, Series.HOURLY)).copy(snoozeMin = 30, snoozeMax = 2, armedAt = z("2026-11-01T00:00Z"))
        val o = z("2026-11-10T06:00Z") // 10 PM PST Mon Nov 9
        val s0 = st(z("2026-11-09T12:00Z"), 77)
        eq(main0(a, o), pend(a, s0), "witness: 10 PM PST")
        var s = Engine.onRingResolved(a, null, Engine.onRingFired(a, s0, main0(a, o)), main0(a, o), RingOutcome.SNOOZE,
            z("2026-11-10T06:00:30Z"), LA).second // -> 06:30:30Z
        val sr = Ring(77, z("2026-11-10T06:30:30Z"), o, -1, RingKind.SNOOZE)
        eq(sr, pend(a, s), "witness: the snooze ring")
        s = Engine.onRingResolved(a, null, Engine.onRingFired(a, s, sr), sr, RingOutcome.SNOOZE, z("2026-11-10T06:50:30Z"), LA).second
        eq(2, s.snoozeCount, "witness: 2 of 2 snoozes used")
        eq(Ring(77, z("2026-11-10T07:00Z"), o, 1, RingKind.SERIES), pend(a, s), "witness: the 11 PM feed comes first")
        val now = z("2026-11-10T07:35Z")
        val d = zoneDue(a, s, now, LA)
        eq(listOf("SERIES#1@2026-11-10T07:00:00Z/occ=2026-11-10T06:00:00Z=MISSED",
            "SNOOZE#-1@2026-11-10T07:20:30Z/occ=2026-11-10T06:00:00Z=LATE"), f12Due(d), "11 PM Missed (35 min); the snooze rings late")
        eq(2, d.s.snoozeCount, "F12 item 2: the Missed feed never rang: no fresh budget")
        eq(false, Engine.canSnooze(d.a, d.s, d.rings[1].first), "snoozeMax 2 is honoured (F10: a 3rd snooze)")
        val (e, es) = Engine.onRingResolved(d.a, null, d.s, d.rings[1].first, RingOutcome.SNOOZE, now + 10_000L, LA)
        eqT(0L, es.snoozeUntil, "Snooze falls back to Dismiss")
        val f2 = Ring(77, z("2026-11-10T08:00Z"), o, 2, RingKind.SERIES)
        eq(f2, pend(e, es), "next: the 12 AM feed")
        yes(Engine.canSnooze(e, Engine.onRingFired(e, es, f2), f2), "the next feed that rings starts a fresh budget")
    }
    t.case("F12 item 2 hop (F10 N3 data): the snooze kept across the Missed Denver feed keeps its LA occurrence and count; Turn off the rest on it errs toward ringing (open issue)") {
        val a = Alarm(id = 71, hour = 22, minute = 0, days = Days.EVERY_DAY, series = Series(120, 5, Series.HOURLY), snoozeMin = 30,
            snoozeMax = 3, armedAt = z("2026-11-01T00:00Z"))
        val o = z("2026-11-10T06:00Z")
        val r = Ring(71, o + 2 * 60 * M, o, 1, RingKind.SERIES)
        var s = Engine.onRingFired(a, AlarmState(71, watermark = r.at - 1), r)
        s = Engine.onRingResolved(a, null, s, r, RingOutcome.SNOOZE, r.at + 20 * M, LA).second
        val sr = Ring(71, z("2026-11-10T08:50Z"), o, -1, RingKind.SNOOZE)
        eq(sr, pend(a, s), "witness: the snooze ring 08:50Z")
        s = Engine.onRingResolved(a, null, Engine.onRingFired(a, s, sr), sr, RingOutcome.SNOOZE, sr.at + 20 * M, LA).second
        val now = z("2026-11-10T09:35Z")
        val (a2, s2) = Engine.onZoneChanged(a, s, LA, DEN, now)
        val d = zoneDue(a2, s2, now, DEN)
        eq(listOf("SERIES#2@2026-11-10T09:00:00Z/occ=2026-11-10T05:00:00Z=MISSED"), f12Due(d), "the late 12 AM MST feed is Missed")
        eqT(o, d.s.snoozeOccurrence, "F12 item 2: the kept snooze keeps its own (LA) occurrence (F10: Denver's 05:00Z)")
        eq(2, d.s.snoozeCount, "and its count (F10: 0)")
        val k = Ring(71, z("2026-11-10T09:40Z"), o, -1, RingKind.SNOOZE)
        eq(k, pend(d.a, d.s, zone = DEN), "the snooze rings at 09:40Z")
        val f = Engine.onRingFired(d.a, d.s, k)
        yes(Engine.canSnooze(d.a, f, k), "one snooze of 3 left")
        val (e, es) = Engine.onRingResolved(d.a, null, f, k, RingOutcome.DISMISS_STOP_SERIES, k.at + 30_000L, DEN)
        // open issue (fix-F12.md): snooze / check occurrences are absolute across a hop (EZ rule), so "Turn off the
        // rest" on a post-hop snooze names the LA occurrence and leaves Denver's remaining feeds ringing — the same as
        // for any hop with a pending snooze and no Missed ring. It errs toward ringing.
        eq(Ring(71, z("2026-11-10T11:00Z"), z("2026-11-10T05:00Z"), 3, RingKind.SERIES), pend(e, es, zone = DEN),
            "the 4 AM MST feed still rings")
    }
    // ------------------------------------------------------------------------------------- F14 (review R5-delta5)
    t.case("F14 NIT-2 unpinned exception: one-off 7 AM, check 5 min, edited to 7:05 while it rings, phone off, boot 7:40 AM: the stale ring's dismiss starts a check, the Missed 7:05 MAIN keeps it and pins the one-off to 7:05 (count 0); I'm up ends it") {
        val (a0, s0) = Engine.onCreated(Alarm(id = 78, hour = 7, minute = 0, wakeCheckMin = 5), z("2026-11-12T14:00Z"))
        val o = z("2026-11-12T15:00Z") // 7 AM PST Thu Nov 12
        val r0 = main0(a0, o)
        eq(r0, pend(a0, s0), "witness: 7 AM PST today")
        // L0-E: a timing edit (7:00 -> 7:05) saved while the 7 AM ring rings (state-aware onEdited, as the app does)
        val (a1, s1) = Engine.onEdited(a0, a0.copy(minute = 5), null, Engine.onRingFired(a0, s0, r0), z("2026-11-12T15:01Z"), LA)
        val o2 = z("2026-11-12T15:05Z") // the new time, 7:05 AM PST
        eqT(0L, s1.snoozeOccurrence, "witness: the edit re-armed it (unpinned)")
        // the phone went off while the stale ring rang; boot at 7:40 AM: the supersede path resolves it DISMISS first
        val now = z("2026-11-12T15:40Z")
        yes(Engine.isStaleRing(a1, s1, r0), "witness: the 7 AM ring is a ring of the earlier arming")
        val (a2, s2) = Engine.onRingResolved(a1, null, s1, r0, RingOutcome.DISMISS, now, LA)
        eqT(0L, s2.snoozeOccurrence, "witness: still unpinned after the stale dismiss (L0-E)")
        eqT(z("2026-11-12T15:45Z"), s2.wakePromptAt, "witness: check prompt at boot + 5 min")
        eqT(z("2026-11-12T15:47Z"), s2.wakeRingAt, "witness: check ring 7:47 AM")
        eqT(o2, s2.wakeOccurrence, "witness: the check belongs to the new 7:05 occurrence")
        eq(1, s2.wakeCount, "witness: check 1")
        eq(true, a2.enabled, "witness: still on")
        val r = main0(a2, o2)
        eq(r, pend(a2, s2), "witness: the 7:05 MAIN comes first")
        eq(Engine.Due.MISSED, Engine.classify(r, now), "witness: 35 min late: Missed")
        val (b, bs) = Engine.onRingResolved(a2, null, s2, r, RingOutcome.MISSED, now, LA)
        eqT(z("2026-11-12T15:47Z"), bs.wakeRingAt, "F12: the Missed MAIN keeps the later check")
        eqT(z("2026-11-12T15:45Z"), bs.wakePromptAt, "its prompt too")
        eqT(r.occurrence, bs.snoozeOccurrence, "the unpinned exception: the one-off is pinned to the Missed MAIN's occurrence")
        eq(0, bs.snoozeCount, "with snooze count 0")
        eq(1, bs.wakeCount, "the check chain is not restarted")
        eq(true, b.enabled, "still on: its check is pending")
        eq(Ring(78, z("2026-11-12T15:47Z"), o2, -2, RingKind.WAKE_CHECK), pend(b, bs), "the next ring: the check, 7:47 AM")
        val (f, fs) = Engine.onWakeConfirmed(b, bs, z("2026-11-12T15:46Z"), LA, forRingAt = bs.wakeRingAt)
        eqT(0L, fs.wakeRingAt, "I'm up")
        eq(false, f.enabled, "I'm up ends the one-off")
        eq(true, Engine.isFinished(f, null, fs, LA), "finished")
    }
    t.case("F14 NIT-1 supersede then Missed: daily 7 AM + 10 min x 3, check 5 min, the phone went off while the 7 AM MAIN rang, boot 8:05 AM: the MAIN counts as dismissed, its check is kept through the 3 Missed series rings and rings once at 8:12 AM, then tomorrow's 7 AM") {
        val a = daily(7, 0, id = 79, series = Series(10, 3)).copy(armedAt = z("2026-11-01T00:00Z"), wakeCheckMin = 5)
        val o = z("2026-11-12T15:00Z") // 7 AM PST Thu Nov 12
        val s0 = st(z("2026-11-11T16:00Z"), 79) // after Wednesday's last series ring (15:30Z)
        eq(main0(a, o), pend(a, s0), "witness: 7 AM PST")
        val f = Engine.onRingFired(a, s0, main0(a, o)) // it rang at 7 AM and was still active when the phone went off
        val now = z("2026-11-12T16:05Z") // boot, 8:05 AM PST
        // AlarmScheduler.fireDue supersede path (R5b N3 order): the old MAIN is resolved DISMISS at boot first
        var (a1, s1) = Engine.onRingResolved(a, null, f, main0(a, o), RingOutcome.DISMISS, now, LA)
        eqT(z("2026-11-12T16:10Z"), s1.wakePromptAt, "supersede: check prompt 8:10 AM")
        eqT(z("2026-11-12T16:12Z"), s1.wakeRingAt, "supersede: check ring 8:12 AM")
        eq(1, s1.wakeCount, "supersede: check 1")
        // then the due pass resolves SERIES#1..#3 (15:10 / 15:20 / 15:30Z, all more than 30 min late) as MISSED, in order
        for (i in 1..3) {
            val r = ser(a, o, i, 10 * M)
            eq(r, pend(a1, s1), "the due pass: SERIES#$i comes next")
            eq(Engine.Due.MISSED, Engine.classify(r, now), "SERIES#$i is Missed")
            val p = Engine.onRingResolved(a1, null, s1, r, RingOutcome.MISSED, now, LA); a1 = p.first; s1 = p.second
            eqT(z("2026-11-12T16:12Z"), s1.wakeRingAt, "SERIES#$i Missed: the check is kept")
        }
        eqT(z("2026-11-12T16:10Z"), s1.wakePromptAt, "after the boot pass: wakePromptAt 8:10 AM")
        eqT(z("2026-11-12T16:12Z"), s1.wakeRingAt, "after the boot pass: wakeRingAt 8:12 AM")
        val wc = Ring(79, z("2026-11-12T16:12Z"), o, -2, RingKind.WAKE_CHECK)
        eq(wc, pend(a1, s1), "the next pending ring: that check, 8:12 AM")
        eq(1, s1.wakeCount, "one check: the Missed rings did not restart the chain")
        val (a3, s3) = Engine.onRingResolved(a1, null, Engine.onRingFired(a1, s1, wc), wc, RingOutcome.DISMISS,
            z("2026-11-12T16:12:30Z"), LA)
        eq(2, s3.wakeCount, "its dismiss continues the chain: check 2")
        val (a4, s4) = Engine.onWakeConfirmed(a3, s3, z("2026-11-12T16:18Z"), LA, forRingAt = s3.wakeRingAt)
        eqT(0L, s4.wakeRingAt, "I'm up")
        eq(main0(a4, z("2026-11-13T15:00Z")), pend(a4, s4), "then tomorrow's 7 AM PST MAIN (15:00Z Nov 13)")
    }
}
