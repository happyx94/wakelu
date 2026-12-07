package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part H: review R5b findings, continued (lane E2): M3, M4, S2 (due-but-unfired actions), S3, N1, N2, N7. */

fun r5bCases2(t: Suite) {
    val thx = offOf("2026-11-26")
    t.case("R5b P3 (M3): dated one-off with skipDaysOff on a day off rings; no note; not finished") {
        val z = r5(Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-26"), skipDaysOff = true), nov(20, 12), thx)
        eq(Ring(1, nov(26, 7), nov(26, 7), 0, RingKind.MAIN), z.pend())
        eq(false, Engine.isFinished(z.a, null, z.s, LA, thx))
        eq(null, Engine.dayOffSkip(z.a, null, z.s, nov(20, 12), LA, thx))
        z.ring(RingOutcome.DISMISS)
        eq(false, z.a.enabled, "after its ring it switches off as usual")
    }
    t.case("R5b P3 (M3): dateless one-off saved the evening before a day off rings that morning") {
        val z = r5(Alarm(id = 1, hour = 7, minute = 0, skipDaysOff = true), nov(25, 22), thx)
        eqT(nov(26, 7), z.pend()?.at); eq(null, Engine.dayOffSkip(z.a, null, z.s, nov(25, 22), LA, thx))
    }
    t.case("R5b P3 (M3): weekday alarm edited into a one-off keeps the flag but still rings on Thanksgiving") {
        val z = r5(Alarm(id = 1, hour = 7, minute = 0, days = Days.WEEKDAYS, skipDaysOff = true), nov(20, 12), thx)
        val (a2, s2) = Engine.onEdited(z.a, z.a.copy(days = 0), null, z.s, nov(25, 22), LA, thx)
        eq(true, a2.skipDaysOff); eq(true, a2.enabled)
        eqT(nov(26, 7), Engine.pendingRing(a2, null, s2, LA, thx)?.at)
    }
    t.case("R5b P10 (M4): 'Turn off the rest' on a WAKE_CHECK ring = Dismiss; the night's feeds stay") {
        val z = r5(r5h(22, 180, 3, wake = 3), nov(10, 20))
        z.ring(RingOutcome.DISMISS)
        val x = z.ring(RingOutcome.DISMISS_STOP_SERIES)
        eq(RingKind.WAKE_CHECK, x.kind); eq(0L, z.s.seriesStopOccurrence)
        eq(2, z.s.wakeCount, "treated as DISMISS: the chain continues")
        z.s = Engine.onWakeConfirmed(z.a, z.s, x.at + M, LA).second
        eq(Ring(1, nov(11, 1), nov(10, 22), 1, RingKind.SERIES), z.pend())
        val (_, s3) = fireResolve(hourly(), st(N1), ser(hourly(), N1, 1, 180 * M), RingOutcome.DISMISS_STOP_SERIES)
        eq(N1, s3.seriesStopOccurrence, "on a feed ring it still stops the night")
    }
    t.case("R5b P4 (S2): state-aware onCalendarChanged keeps a due-but-unfired ring (ON_TIME, rings)") {
        val z = r5(daily(), nov(10, 6))
        val now = D1 + 20_000
        @Suppress("DEPRECATION")
        val old = Engine.onCalendarChanged(z.s, now)
        eqT(D1 + DAY, pend(z.a, old)?.at, "hazard of the old overload: dropped silently")
        val s2 = Engine.onCalendarChanged(z.a, null, z.s, now, LA, DaysOff.NONE)
        eq(main0(z.a, D1), pend(z.a, s2)); eq(Engine.Due.ON_TIME, Engine.classify(pend(z.a, s2)!!, now))
        eq(D1 - 1, s2.watermark)
    }
    t.case("S2: onCalendarChanged(state-aware) - un-marking today after its time never rings it late") {
        val s = st(D1 - DAY)
        val s2 = Engine.onCalendarChanged(dOff(), null, s, D1 + 2 * 60 * M, LA, offOf("2026-11-10"))
        eq(main0(dOff(), D1 + DAY), pendO(dOff(), s2, DaysOff.NONE)); eq(D1 + 2 * 60 * M, s2.watermark)
    }
    t.case("S2: onCalendarChanged(state-aware) - marking today off while its ring is due: not rung (the user turned it off)") {
        val s2 = Engine.onCalendarChanged(dOff(), null, st(D1 - 60 * M), D1 + 20_000, LA, DaysOff.NONE)
        eq(main0(dOff(), D1 + DAY), pendO(dOff(), s2, offOf("2026-11-10")))
        eq(main0(dOff(), D1), pendO(dOff(), s2, offOf("2026-11-26")), "an unrelated change keeps it due")
    }
    t.case("S2: onCalendarChanged(state-aware) = old overload when nothing is due; a due snooze stays due") {
        val s = st(D1 - 60 * M)
        @Suppress("DEPRECATION")
        val viaOld = Engine.onCalendarChanged(s, D1 - 10 * M)
        eq(viaOld, Engine.onCalendarChanged(daily(), null, s, D1 - 10 * M, LA, DaysOff.NONE))
        val sn = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1, snoozeCount = 1)
        val s2 = Engine.onCalendarChanged(daily(), null, sn, D1 + 5 * M + 9_000, LA, DaysOff.NONE)
        eq(snz(daily(), D1 + 5 * M, D1), pend(daily(), s2))
    }
    t.case("S2: onEdited(state-aware) - skipDaysOff change while a ring is due keeps it due; 4-arg form drops it") {
        val now = D1 + 20_000
        val s = st(D1 - 60 * M)
        val (a2, s2) = Engine.onEdited(daily(), dOff(), null, s, now, LA, thx)
        eq(main0(a2, D1), pendO(a2, s2, thx))
        val (a3, s3) = Engine.onEdited(daily(), dOff(), s, now)
        eqT(D1 + DAY, pendO(a3, s3, thx)?.at, "hazard of the 4-arg form")
    }
    t.case("S2: onEdited(state-aware) - turning skipDaysOff off after a day off's time never rings it late") {
        val off = offOf("2026-11-10")
        val (a2, s2) = Engine.onEdited(dOff(), daily(), null, st(D1 - DAY), D1 + 30 * M, LA, off)
        eq(main0(a2, D1 + DAY), pendO(a2, s2, off))
    }
    t.case("S2: cancelSkip(state-aware) keeps a due ring; the 0.1 form drops it") {
        val a = daily().copy(skipOccurrence = D1 + DAY)
        val now = D1 + 20_000
        val (a2, s2) = Engine.cancelSkip(a, null, st(D1 - 60 * M), now, LA)
        eq(0L, a2.skipOccurrence); eq(main0(a2, D1), pend(a2, s2))
        val (a3, s3) = Engine.cancelSkip(a, st(D1 - 60 * M), now)
        eqT(D1 + DAY, pend(a3, s3)?.at)
    }
    t.case("R5b P6 (N1): a pause clears a pending check (both state-aware forms + onEdited); a resume keeps it") {
        val a = wk(5)
        val (_, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, D1)
        eq(D1 + 5 * M, Engine.wakePrompt(a, null, s))
        val (p1, ps1) = Engine.pause(a, s, day("2026-11-20"), D1 + M)
        eq(null, Engine.wakePrompt(p1, null, ps1)); eqT(lt(LA, 2026, 11, 20, 7, 0), pend(p1, ps1)?.at)
        val (p2, ps2) = Engine.pause(a, null, s, day("2026-11-20"), D1 + M, LA)
        eq(null, Engine.wakePrompt(p2, null, ps2)); eqT(lt(LA, 2026, 11, 20, 7, 0), pend(p2, ps2)?.at)
        val (p3, ps3) = Engine.onEdited(a, a.copy(pausedUntil = day("2026-11-20")), s, D1 + M)
        eq(null, Engine.wakePrompt(p3, null, ps3))
        val (r4, rs4) = Engine.pause(a, s, null, D1 + M)
        eq(D1 + 5 * M, Engine.wakePrompt(r4, null, rs4), "resume keeps the check")
    }
    t.case("N2: a stale 'I'm up' (forRingAt != current check) changes nothing; matching / null clear it") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M, wakeCheckMin = 5)
        val (a1, s) = fireResolve(a, st(D1 - M), main0(a, D1), RingOutcome.DISMISS, D1)
        eq(true, a1.enabled)
        eq(a1 to s, Engine.onWakeConfirmed(a1, s, D1 + 6 * M, LA, forRingAt = D1 + 99 * M))
        val (a2, s2) = Engine.onWakeConfirmed(a1, s, D1 + 6 * M, LA, forRingAt = s.wakeRingAt)
        eq(0L, s2.wakeRingAt); eq(false, a2.enabled, "one-off off after I'm up")
        eq(a2 to s2, Engine.onWakeConfirmed(a1, s, D1 + 6 * M, LA))
        val cleared = s.copy(wakePromptAt = 0L, wakeRingAt = 0L)
        eq(a1 to cleared, Engine.onWakeConfirmed(a1, cleared, D1 + 9 * M, LA, forRingAt = s.wakeRingAt), "check already gone")
    }
    t.case("N7: dayOffSkip still reports the day off while a snooze ring is pending") {
        val off = offOf("2026-11-11")
        val (_, s) = fireResolve(dOff(), st(D1 - M), main0(dOff(), D1), RingOutcome.SNOOZE, D1 + 1000)
        eq(RingKind.SNOOZE, pendO(dOff(), s, off)?.kind)
        eqT(D1 + DAY, Engine.dayOffSkip(dOff(), null, s, D1 + M, LA, off))
    }
    t.case("R5b P7 (S3): seriesRings = the real rings of a DST night (absolute spacing), same as ringsBetween") {
        for ((d, exp) in listOf(
            day("2027-03-13") to listOf("2027-03-14T06:00Z", "2027-03-14T09:00Z", "2027-03-14T12:00Z", "2027-03-14T15:00Z"),
            day("2026-10-31") to listOf("2026-11-01T05:00Z", "2026-11-01T08:00Z", "2026-11-01T11:00Z", "2026-11-01T14:00Z"),
        )) {
            val a = r5h(22, 180, 3, days = 0, date = d)
            val o = Engine.instantFor(d, 22, 0, LA)
            eq(exp.map { iso(z(it)) }, Engine.seriesRings(a, o).map { iso(it) }, "$d")
            val st0 = st(o - 60 * M)
            eq(Engine.seriesRings(a, o), Engine.ringsBetween(a, null, st0, st0.watermark, o + DAY, LA, 10).map { it.at })
        }
        eq(listOf(D1), Engine.seriesRings(daily(), D1))
        eq(12, Engine.seriesRings(daily(series = Series(120, 15)), D1).size, "clamped to 11 series rings")
    }
}
