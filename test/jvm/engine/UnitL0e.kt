package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part L0-E: the 0.1.1 leftovers.
 *  E1: a timing edit while a ring rings, then the user's reaction to that (now stale) ring.
 *  E2: a group switched back on (Engine.onGroupEnabled, the A4 gap).
 * D1 = Tue 2026-11-10 07:00 PST, N1 = Tue 2026-11-10 22:00 PST (no DST change near either). */

/** L0-E: fire [r], edit the alarm with [n] at [te] (state-aware onEdited, as the app does), then resolve [r] with [o] at
 *  [now] (the ring kept ringing through the edit). */
fun editInRing(
    a: Alarm, s: AlarmState, r: Ring, n: (Alarm) -> Alarm, te: Long, o: RingOutcome, now: Long, off: DaysOff = DaysOff.NONE,
): Pair<Alarm, AlarmState> {
    val fired = Engine.onRingFired(a, s, r)
    val (a2, s2) = Engine.onEdited(a, n(a), null, fired, te, LA, off)
    return Engine.onRingResolved(a2, null, s2, r, o, now, LA, off)
}

/** A dateless one-off at [h]:[m], saved at D1 - 60 min (so it rings at D1-day [h]:[m] when that is later). */
fun once(h: Int = 7, m: Int = 0, wake: Int = 0, groupId: Long = 0, series: Series? = null): Pair<Alarm, AlarmState> =
    Engine.onCreated(Alarm(id = 1, hour = h, minute = m, wakeCheckMin = wake, groupId = groupId, series = series), D1 - 60 * M)

fun l0eCases(t: Suite) {
    val te = D1 + 20_000
    val now = D1 + 40_000
    val m30 = D1 + 30 * M
    t.case("L0-E E1a: one-off 07:00 edited to 07:30 while it rings, then Dismiss -> stays on, rings 07:30, then off") {
        val (a, s) = once()
        val r = pend(a, s)!!
        eq(main0(a, D1), r)
        val (a3, s3) = editInRing(a, s, r, { it.copy(minute = 30) }, te, RingOutcome.DISMISS, now)
        eq(true, a3.enabled, "enabled after the dismiss"); eq(main0(a3, m30), pend(a3, s3)); eq(0L, s3.snoozeOccurrence, "no pin")
        eq(te, s3.watermark, "watermark left at the edit")
        val (a4, _) = fireResolve(a3, s3, main0(a3, m30), RingOutcome.DISMISS, m30 + 5_000)
        eq(false, a4.enabled, "the 07:30 ring finishes it")
    }
    t.case("L0-E E1b: dated one-off moved to Thu while it rings, Dismiss -> rings Thu 07:00") {
        val (a, s) = Engine.onCreated(Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-10")), D1 - 60 * M)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(date = day("2026-11-12")) }, te, RingOutcome.DISMISS, now)
        eq(true, a3.enabled); eq(main0(a3, D1 + 2 * DAY), pend(a3, s3))
    }
    t.case("L0-E E1c: one-off edited to 07:30 + Snooze -> snooze at now+5 (occurrence 07:30), then the 07:30 ring") {
        val (a, s) = once()
        val r = main0(a, D1)
        val (a2, s2) = Engine.onEdited(a, a.copy(minute = 30), null, Engine.onRingFired(a, s, r), te, LA)
        yes(Engine.canSnooze(a2, s2, r), "canSnooze on the stale ring (the edit restarted the budget)")
        val (a3, s3) = Engine.onRingResolved(a2, null, s2, r, RingOutcome.SNOOZE, now, LA)
        eq(true, a3.enabled); eq(now + 5 * M, s3.snoozeUntil); eq(m30, s3.snoozeOccurrence); eq(1, s3.snoozeCount)
        val sr = pend(a3, s3)!!
        eq(Ring(1, now + 5 * M, m30, -1, RingKind.SNOOZE), sr)
        val (a4, s4) = fireResolve(a3, s3, sr, RingOutcome.DISMISS, sr.at + 10_000)
        eq(true, a4.enabled, "after the snooze ring"); eq(main0(a4, m30), pend(a4, s4))
        val (a5, _) = fireResolve(a4, s4, main0(a4, m30), RingOutcome.DISMISS, m30 + 5_000)
        eq(false, a5.enabled)
    }
    t.case("L0-E E1d: one-off edited to 07:03 + Snooze 5 min -> the 07:03 ring comes first and takes over the snooze") {
        val (a, s) = once()
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 3) }, te, RingOutcome.SNOOZE, now)
        eq(true, a3.enabled); eq(main0(a3, D1 + 3 * M), pend(a3, s3))
        val f = Engine.onRingFired(a3, s3, main0(a3, D1 + 3 * M))
        eq(0L, f.snoozeUntil, "snooze consumed")
        val (a4, _) = Engine.onRingResolved(a3, null, f, main0(a3, D1 + 3 * M), RingOutcome.DISMISS, D1 + 3 * M + 5_000, LA)
        eq(false, a4.enabled)
    }
    t.case("L0-E E1e: repeating edited to 07:30 while it rings, Dismiss -> stays on, next 07:30 today") {
        val (a, s) = Engine.onCreated(daily(), D1 - 60 * M)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 30) }, te, RingOutcome.DISMISS, now)
        eq(true, a3.enabled); eq(main0(a3, m30), pend(a3, s3))
    }
    t.case("L0-E E1f: repeating edited while it rings + Snooze -> snooze honoured (occurrence = the ringing one)") {
        val (a, s) = Engine.onCreated(daily(), D1 - 60 * M)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 30) }, te, RingOutcome.SNOOZE, now)
        eq(snz(a3, now + 5 * M, D1), pend(a3, s3)); eq(1, s3.snoozeCount)
        val (a4, s4) = fireResolve(a3, s3, snz(a3, now + 5 * M, D1), RingOutcome.DISMISS, now + 5 * M)
        eq(main0(a4, m30), pend(a4, s4))
    }
    t.case("L0-E E1g: HOURLY repeating, interval 180->120 during the 01:00 feed, Dismiss -> stays on, next feed 02:00") {
        val (a0, s0) = Engine.onCreated(hourly(), N1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, N1), RingOutcome.DISMISS, N1 + 10_000)
        val f1 = pend(a1, s1)!!
        eq(ser(a1, N1, 1, 180 * M), f1)
        val (a3, s3) = editInRing(a1, s1, f1, { it.copy(series = Series(120, 3, Series.HOURLY)) }, f1.at + 20_000, RingOutcome.DISMISS, f1.at + 40_000)
        eq(true, a3.enabled); eq(ser(a3, N1, 2, 120 * M), pend(a3, s3))
    }
    t.case("L0-E E1h: HOURLY one-off, time edited to 22:30 during the 01:00 feed, Dismiss -> stays on, next 22:30") {
        val (a0, s0) = Engine.onCreated(hourly(days = 0), N1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, N1), RingOutcome.DISMISS, N1 + 10_000)
        val f1 = pend(a1, s1)!!
        eq(ser(a1, N1, 1, 180 * M), f1)
        val (a3, s3) = editInRing(a1, s1, f1, { it.copy(minute = 30) }, f1.at + 20_000, RingOutcome.DISMISS, f1.at + 40_000)
        eq(true, a3.enabled, "enabled"); eq(main0(a3, N1 + DAY + 30 * M), pend(a3, s3))
    }
    t.case("L0-E E1i: dated HOURLY one-off, interval edited during a feed -> the rest of that night follows the new interval") {
        val a = Alarm(id = 1, hour = 22, minute = 0, date = day("2026-11-10"), series = Series(180, 3, Series.HOURLY))
        val (a0, s0) = Engine.onCreated(a, N1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, N1), RingOutcome.DISMISS, N1 + 10_000)
        val f1 = pend(a1, s1)!!
        val (a3, s3) = editInRing(a1, s1, f1, { it.copy(series = Series(120, 3, Series.HOURLY)) }, f1.at + 20_000, RingOutcome.DISMISS, f1.at + 40_000)
        eq(true, a3.enabled); eq(ser(a3, N1, 2, 120 * M), pend(a3, s3))
    }
    t.case("L0-E E1j: repeating, time edited during a WAKE_CHECK re-ring, Dismiss -> new check count 1, still on") {
        val (a0, s0) = Engine.onCreated(wk(5), D1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, D1), RingOutcome.DISMISS, D1 + 30_000)
        val w = pend(a1, s1)!!
        eq(RingKind.WAKE_CHECK, w.kind); eq(D1 + 30_000 + 7 * M, w.at)
        val (a3, s3) = editInRing(a1, s1, w, { it.copy(minute = 30) }, w.at + 20_000, RingOutcome.DISMISS, w.at + 40_000)
        eq(true, a3.enabled); eq(1, s3.wakeCount); eq(D1, s3.wakeOccurrence); eq(w.at + 40_000 + 5 * M, s3.wakePromptAt)
        eq(Ring(1, w.at + 40_000 + 7 * M, D1, -2, RingKind.WAKE_CHECK), pend(a3, s3))
    }
    t.case("L0-E E1k: one-off with a check, edited to 07:30 while it rings, Dismiss -> check of 07:30; I'm up -> still on") {
        val (a, s) = once(wake = 5)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 30) }, te, RingOutcome.DISMISS, now)
        eq(true, a3.enabled); eq(1, s3.wakeCount); eq(m30, s3.wakeOccurrence); eq(now + 5 * M, s3.wakePromptAt)
        val (a4, s4) = Engine.onWakeConfirmed(a3, s3, now + 5 * M + 30_000, LA)
        eq(true, a4.enabled, "after I'm up"); eq(main0(a4, m30), pend(a4, s4))
        // no answer instead: the re-ring (a ring of the new 07:30 occurrence) rings; its dismiss continues the chain
        val w = pend(a3, s3)!!
        eq(Ring(1, now + 7 * M, m30, -2, RingKind.WAKE_CHECK), w)
        val (a5, s5) = fireResolve(a3, s3, w, RingOutcome.DISMISS, w.at + 5_000)
        eq(true, a5.enabled, "after the re-ring"); eq(2, s5.wakeCount); eq(m30, s5.snoozeOccurrence)
        eq(Ring(1, w.at + 5_000 + 7 * M, m30, -2, RingKind.WAKE_CHECK), pend(a5, s5))
        val (a6, s6) = Engine.onWakeConfirmed(a5, s5, w.at + 5_000 + 5 * M + 1_000, LA)
        eq(true, a6.enabled); eq(main0(a6, m30), pend(a6, s6))
    }
    t.case("L0-E E1l: supersede (fireDue order): one-off edited to 07:01 while ringing; at 07:01 old DISMISS, new ring due") {
        val (a, s) = once()
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 1) }, te, RingOutcome.DISMISS, D1 + M)
        eq(true, a3.enabled); eq(main0(a3, D1 + M), pend(a3, s3)); eq(Engine.Due.ON_TIME, Engine.classify(pend(a3, s3)!!, D1 + M))
    }
    t.case("L0-E E1m: label-only edit while ringing -> Dismiss still switches the one-off off (A4)") {
        val (a, s) = once()
        val (a3, _) = editInRing(a, s, main0(a, D1), { it.copy(label = "x") }, te, RingOutcome.DISMISS, now)
        eq(false, a3.enabled)
    }
    t.case("L0-E E1n: switched off and on while ringing (re-armed), then Dismiss -> stays on for the next 07:00") {
        val (a, s) = once()
        val r = main0(a, D1)
        val (aOff, sOff) = Engine.onDisabled(a, Engine.onRingFired(a, s, r))
        val (aOn, sOn) = Engine.onEnabled(aOff, sOff, te)
        val (a3, s3) = Engine.onRingResolved(aOn, null, sOn, r, RingOutcome.DISMISS, now, LA)
        eq(true, a3.enabled); eq(main0(a3, D1 + DAY), pend(a3, s3))
    }
    t.case("L0-E E1o: guard: watermark before armedAt (no re-arm after the ring) -> the plain path (pins, finishes)") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 + 20_000)
        val r = main0(a, D1)
        val (a3, s3) = Engine.onRingResolved(a, null, st(D1 - M), r, RingOutcome.DISMISS, now, LA)
        eq(D1, s3.snoozeOccurrence); eq(false, a3.enabled)
    }
    t.case("L0-E E1p: stale MISSED (auto-silence after the edit) changes nothing; the one-off stays on") {
        val (a, s) = once()
        val r = main0(a, D1)
        val (a2, s2) = Engine.onEdited(a, a.copy(minute = 30), null, Engine.onRingFired(a, s, r), te, LA)
        val (a3, s3) = Engine.onRingResolved(a2, null, s2, r, RingOutcome.MISSED, D1 + 5 * M, LA)
        eq(a2, a3); eq(s2, s3)
    }
    t.case("L0-E E1q: stale Turn off the rest (series-only edit of a REPEAT series) stops that occurrence; next tomorrow") {
        val (a, s) = Engine.onCreated(daily(series = Series(10, 3)), D1 - 60 * M)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(series = Series(5, 3)) }, te, RingOutcome.DISMISS_STOP_SERIES, now)
        eq(D1, s3.seriesStopOccurrence); eq(main0(a3, D1 + DAY), pend(a3, s3))
    }
    t.case("L0-E E1r: stale Turn off the rest on a WAKE_CHECK ring = Dismiss (R5b M4): no stop, a check") {
        val (a0, s0) = Engine.onCreated(wk(5, series = Series(10, 3)), D1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, D1), RingOutcome.DISMISS, D1 + 1_000)
        val w = pend(a1, s1)!!
        eq(RingKind.WAKE_CHECK, w.kind)
        val (_, s3) = editInRing(a1, s1, w, { it.copy(minute = 30) }, w.at + 20_000, RingOutcome.DISMISS_STOP_SERIES, w.at + 40_000)
        eq(0L, s3.seriesStopOccurrence); eq(1, s3.wakeCount)
    }
    t.case("L0-E E1s: the stale ring follows the NEW settings: snooze off -> Snooze = Dismiss; check off -> no check") {
        val (a, s) = once(wake = 5)
        val r = main0(a, D1)
        val (a2, s2) = Engine.onEdited(a, a.copy(minute = 30, snoozeMin = 0), null, Engine.onRingFired(a, s, r), te, LA)
        eq(false, Engine.canSnooze(a2, s2, r))
        val (a3, s3) = Engine.onRingResolved(a2, null, s2, r, RingOutcome.SNOOZE, now, LA)
        eq(0L, s3.snoozeUntil); eq(now + 5 * M, s3.wakePromptAt, "dismissed -> check"); eq(true, a3.enabled)
        val (a4, s4) = editInRing(a, s, r, { it.copy(minute = 30, wakeCheckMin = 0) }, te, RingOutcome.DISMISS, now)
        eq(0L, s4.wakeRingAt); eq(true, a4.enabled); eq(main0(a4, m30), pend(a4, s4))
    }
    t.case("L0-E E1t: two timing edits during one ring = the last one") {
        val (a, s) = once()
        val r = main0(a, D1)
        val f = Engine.onRingFired(a, s, r)
        val (a1, s1) = Engine.onEdited(a, a.copy(minute = 15), null, f, D1 + 10_000, LA)
        val (a2, s2) = Engine.onEdited(a1, a1.copy(minute = 30), null, s1, te, LA)
        val (a3, s3) = Engine.onRingResolved(a2, null, s2, r, RingOutcome.DISMISS, now, LA)
        eq(true, a3.enabled); eq(main0(a3, m30), pend(a3, s3))
    }
    t.case("L0-E E1u: repeating -> one-off while ringing + Snooze: the snooze belongs to the one-off's 07:30") {
        val (a, s) = Engine.onCreated(daily(), D1 - 60 * M)
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(days = 0, minute = 30) }, te, RingOutcome.SNOOZE, now)
        eq(m30, s3.snoozeOccurrence); eq(Ring(1, now + 5 * M, m30, -1, RingKind.SNOOZE), pend(a3, s3))
        val (a4, s4) = fireResolve(a3, s3, pend(a3, s3)!!, RingOutcome.DISMISS, now + 5 * M)
        eq(true, a4.enabled); eq(main0(a4, m30), pend(a4, s4))
    }
    t.case("L0-E E1v: a ring of the NEW definition is never stale (07:30 ring of an edited one-off finishes it)") {
        val (a, s) = once()
        val (a3, s3) = editInRing(a, s, main0(a, D1), { it.copy(minute = 30) }, te, RingOutcome.DISMISS, now)
        val (a4, s4) = fireResolve(a3, s3, main0(a3, m30), RingOutcome.SNOOZE, m30 + 1_000)
        eq(m30, s4.snoozeOccurrence); eq(true, a4.enabled)
        val (a5, _) = fireResolve(a4, s4, pend(a4, s4)!!, RingOutcome.DISMISS, m30 + 7 * M)
        eq(false, a5.enabled)
    }

    // ---------------------------------------------------------------- E2: group switched back on (A4 gap)
    val g = AlarmGroup(5, "g")
    t.case("L0-E E2a: A4 gap: one-off snoozed when its group goes off, snooze passes while off -> group on: off") {
        val (a, s) = once(groupId = 5)
        val (a1, s1) = fireResolve(a, s, main0(a, D1), RingOutcome.SNOOZE, D1 + 30_000)
        eq(D1 + 30_000 + 5 * M, s1.snoozeUntil)
        val s2 = Engine.onGroupDisabled(s1) // group off 07:02
        val (a3, s3) = Engine.onGroupEnabled(a1, g, s2, D1 + 20 * M, LA)
        eq(false, a3.enabled, "switched off"); eq(D1 + 20 * M, s3.watermark)
        yes(Engine.isFinished(a1, g, s3, LA), "nothing left")
    }
    t.case("L0-E E2b: group back on before the snooze passes -> stays on, the snooze rings") {
        val (a, s) = once(groupId = 5)
        val (a1, s1) = fireResolve(a, s, main0(a, D1), RingOutcome.SNOOZE, D1 + 30_000)
        val (a3, s3) = Engine.onGroupEnabled(a1, g, Engine.onGroupDisabled(s1), D1 + 4 * M, LA)
        eq(true, a3.enabled); eq(snz(a3, D1 + 30_000 + 5 * M, D1), pend(a3, s3, g))
    }
    t.case("L0-E E2c: a one-off that never rang (its time passed while off) is left on (Android re-arms it, R3-S3)") {
        val (a, s) = once(groupId = 5)
        val (a3, s3) = Engine.onGroupEnabled(a, g, Engine.onGroupDisabled(s), D1 + 20 * M, LA)
        eq(true, a3.enabled); eq(0L, s3.snoozeOccurrence); eq(null, pend(a3, s3, g))
    }
    t.case("L0-E E2d: pinned one-off HOURLY: feeds still ahead after group-on keep ringing") {
        val (a0, s0) = Engine.onCreated(hourly(days = 0).copy(groupId = 5), N1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, N1), RingOutcome.DISMISS, N1 + 10_000)
        val (a3, s3) = Engine.onGroupEnabled(a1, g, Engine.onGroupDisabled(s1), N1 + 150 * M, LA)
        eq(true, a3.enabled); eq(ser(a3, N1, 1, 180 * M), pend(a3, s3, g))
    }
    t.case("L0-E E2e: pinned one-off HOURLY: all remaining feeds passed while off -> off") {
        val (a0, s0) = Engine.onCreated(hourly(days = 0).copy(groupId = 5), N1 - 60 * M)
        val (a1, s1) = fireResolve(a0, s0, main0(a0, N1), RingOutcome.DISMISS, N1 + 10_000)
        val (a3, _) = Engine.onGroupEnabled(a1, g, Engine.onGroupDisabled(s1), N1 + 570 * M, LA)
        eq(false, a3.enabled)
    }
    t.case("L0-E E2f: one-off whose wake-up check was pending when the group went off -> group on: off") {
        val (a, s) = once(wake = 5, groupId = 5)
        val (a1, s1) = fireResolve(a, s, main0(a, D1), RingOutcome.DISMISS, D1 + 30_000)
        yes(s1.wakeRingAt != 0L, "check pending"); eq(true, a1.enabled)
        val (a3, _) = Engine.onGroupEnabled(a1, g, Engine.onGroupDisabled(s1), D1 + 3 * M, LA)
        eq(false, a3.enabled)
    }
    t.case("L0-E E2g: repeating member = onResumed; a member that is off is unchanged") {
        val (a, s) = Engine.onCreated(daily().copy(groupId = 5), D1 - 60 * M)
        val (a1, s1) = fireResolve(a, s, main0(a, D1), RingOutcome.SNOOZE, D1 + 30_000)
        eq(a1 to Engine.onResumed(s1, D1 + 20 * M), Engine.onGroupEnabled(a1, g, s1, D1 + 20 * M, LA))
        val (o, so) = once(groupId = 5)
        val (o1, os1) = fireResolve(o, so, main0(o, D1), RingOutcome.SNOOZE, D1 + 30_000)
        val (oOff, sOff) = Engine.onDisabled(o1, os1)
        eq(oOff to Engine.onResumed(sOff, D1 + 20 * M), Engine.onGroupEnabled(oOff, g, sOff, D1 + 20 * M, LA))
    }
}
