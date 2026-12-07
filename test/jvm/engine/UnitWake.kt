package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part E: wake-up check (lane E). D1 = Tue 2026-11-10 07:00 PST. */

fun wk(min: Int = 5, series: Series? = null) = daily(series = series).copy(wakeCheckMin = min)

fun wkRing(a: Alarm, s: AlarmState) = Ring(a.id, s.wakeRingAt, s.wakeOccurrence, -2, RingKind.WAKE_CHECK)

fun wakeCases(t: Suite) {
    val t0 = D1 + 30_000
    t.case("wake: dismiss -> prompt = now + N min, re-ring = prompt + 2 min, occurrence, count 1") {
        val (_, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        eq(t0 + 5 * M, s.wakePromptAt); eq(t0 + 7 * M, s.wakeRingAt); eq(D1, s.wakeOccurrence); eq(1, s.wakeCount)
        eq(Engine.WAKE_WINDOW_MS, s.wakeRingAt - s.wakePromptAt); eq(3, Engine.WAKE_MAX_CHECKS)
    }
    t.case("wake: wakePrompt = prompt; pendingRing = the WAKE_CHECK ring (index -2)") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        eq(t0 + 5 * M, Engine.wakePrompt(a, null, s))
        eq(Ring(1, t0 + 7 * M, D1, -2, RingKind.WAKE_CHECK), pend(a, s))
    }
    t.case("wake: I'm up clears the check; the next ring is the next occurrence") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val (a2, s2) = Engine.onWakeConfirmed(a, s, t0 + 6 * M, LA)
        eq(0L, s2.wakePromptAt); eq(0L, s2.wakeRingAt); eq(1, s2.wakeCount); eq(D1, s2.wakeOccurrence)
        eq(null, Engine.wakePrompt(a2, null, s2)); eq(main0(a2, D1 + DAY), pend(a2, s2)); eq(s.watermark, s2.watermark)
    }
    t.case("wake: no answer -> the alarm rings again; dismissing it starts check 2") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val r = pend(a, s)!!
        val fired = Engine.onRingFired(a, s, r)
        eq(0L, fired.wakeRingAt); eq(0L, fired.wakePromptAt); eq(1, fired.wakeCount)
        val (_, s2) = Engine.onRingResolved(a, null, fired, r, RingOutcome.DISMISS, r.at + 10_000, LA)
        eq(2, s2.wakeCount); eq(r.at + 10_000 + 5 * M, s2.wakePromptAt)
    }
    t.case("wake: at most 3 checks; dismissing the 3rd re-ring starts none") {
        var (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val counts = ArrayList<Int>()
        while (true) {
            val r = pend(a, s)!!
            if (r.kind != RingKind.WAKE_CHECK) { eq(main0(a, D1 + DAY), r); break }
            val p = fireResolve(a, s, r, RingOutcome.DISMISS, r.at + 1000)
            a = p.first; s = p.second; counts += s.wakeCount
        }
        eq(listOf(2, 3, 3), counts); eq(0L, s.wakeRingAt)
    }
    t.case("wake: a new occurrence resets the count") {
        val s0 = st(D1 - M).copy(wakeOccurrence = D1 - DAY, wakeCount = 3)
        val (_, s) = fireResolve(wk(), s0, main0(wk(), D1), RingOutcome.DISMISS, t0)
        eq(1, s.wakeCount); eq(D1, s.wakeOccurrence); eq(t0 + 7 * M, s.wakeRingAt)
    }
    t.case("wake: SNOOZE -> no check; the snooze ring's dismiss starts one") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.SNOOZE, t0)
        eq(0L, s.wakeRingAt); eq(null, Engine.wakePrompt(a, null, s))
        val r = pend(a, s)!!
        eq(RingKind.SNOOZE, r.kind)
        val (_, s2) = fireResolve(a, s, r, RingOutcome.DISMISS, r.at)
        eq(1, s2.wakeCount); eq(r.at + 5 * M, s2.wakePromptAt)
    }
    t.case("wake: MISSED -> no check; (F12) a check pending later is kept, one at its instant is cleared") {
        val s0 = st(D1 - M).copy(wakePromptAt = D1 + M, wakeRingAt = D1 + 3 * M, wakeOccurrence = D1 - DAY, wakeCount = 1)
        val (_, s) = Engine.onRingResolved(wk(), null, s0, main0(wk(), D1), RingOutcome.MISSED, D1 + 40 * M, LA)
        eq(D1 + M, s.wakePromptAt); eq(D1 + 3 * M, s.wakeRingAt); eq(1, s.wakeCount); eq(D1 - DAY, s.wakeOccurrence)
        val (_, s2) = Engine.onRingResolved(wk(), null, s0.copy(wakePromptAt = D1 - 2 * M, wakeRingAt = D1), main0(wk(), D1),
            RingOutcome.MISSED, D1 + 40 * M, LA)
        eq(0L, s2.wakePromptAt); eq(0L, s2.wakeRingAt)
    }
    t.case("wake: onDisabled clears the check") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        val (a2, s2) = Engine.onDisabled(a, s)
        eq(0L, s2.wakeRingAt); eq(0L, s2.wakePromptAt); eq(null, Engine.wakePrompt(a2, null, s2))
    }
    t.case("wake: onEnabled and timing edits clear the check and its counters") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        for (s2 in listOf(Engine.onEnabled(a, s, t0 + M).second, Engine.onEdited(a, a.copy(minute = 5), s, t0 + M).second)) {
            eq(0L, s2.wakeRingAt); eq(0L, s2.wakePromptAt); eq(0, s2.wakeCount); eq(0L, s2.wakeOccurrence)
        }
    }
    t.case("wake: group off -> onGroupDisabled clears; while off nothing is offered") {
        val a = wk().copy(groupId = 6)
        val (a1, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, t0)
        val off = AlarmGroup(6, "g", enabled = false)
        eq(null, Engine.wakePrompt(a1, off, s)); eq(null, pend(a1, s, off))
        val s2 = Engine.onGroupDisabled(s)
        eq(0L, s2.wakeRingAt); eq(s.snoozeUntil, s2.snoozeUntil)
        eq(main0(a1, D1 + DAY), pend(a1, Engine.onResumed(s2, t0 + M), AlarmGroup(6, "g")))
    }
    t.case("wake: onEdited group change or check -> Off clears; a label edit keeps it") {
        val (a, s) = fireResolve(wk(), st(D1 - M), main0(wk(), D1), RingOutcome.DISMISS, t0)
        eq(0L, Engine.onEdited(a, a.copy(groupId = 3), s, t0 + M).second.wakeRingAt)
        eq(0L, Engine.onEdited(a, a.copy(wakeCheckMin = 0), s, t0 + M).second.wakeRingAt)
        eq(s, Engine.onEdited(a, a.copy(label = "Gym", wakeCheckMin = 10), s, t0 + M).second)
    }
}
