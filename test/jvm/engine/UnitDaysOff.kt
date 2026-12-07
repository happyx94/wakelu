package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/* Unit tests 0.2, part A: days off (lane E). D1 = Tue 2026-11-10 07:00 PST; Thanksgiving = Thu 2026-11-26. */

/** A DaysOff from explicit dates and inclusive ranges ("2026-11-10" or "2026-11-10..2026-11-12"). */
fun offOf(vararg spec: String): DaysOff {
    val set = HashSet<LocalDate>()
    for (s in spec) {
        val p = s.split("..")
        var d = day(p[0])
        val e = day(p.getOrElse(1) { p[0] })
        while (!d.isAfter(e)) { set += d; d = d.plusDays(1) }
    }
    return DaysOff { it in set }
}

fun dOff(h: Int = 7, m: Int = 0, days: Int = Days.EVERY_DAY, series: Series? = null) =
    daily(h, m, series = series, days = days).copy(skipDaysOff = true)

fun pendO(a: Alarm, s: com.lulabs.wakelu.engine.AlarmState, off: DaysOff, g: AlarmGroup? = null, zone: java.time.ZoneId = LA) =
    Engine.pendingRing(a, g, s, zone, off)

fun daysOffCases(t: Suite) {
    val pre = D1 - 60 * M
    t.case("days off: skipDaysOff=false or DaysOff.NONE behave exactly as 0.1") {
        eq(main0(daily(), D1), pendO(daily(), st(pre), offOf("2026-11-10")))
        eq(main0(dOff(), D1), pendO(dOff(), st(pre), DaysOff.NONE))
        eq(main0(dOff(), D1), pend(dOff(), st(pre)))
    }
    t.case("days off: one day off skips that occurrence") {
        eq(main0(dOff(), D1 + DAY), pendO(dOff(), st(pre), offOf("2026-11-10")))
    }
    t.case("days off: an inclusive range skips every day in it") {
        eq(main0(dOff(), D1 + 3 * DAY), pendO(dOff(), st(pre), offOf("2026-11-10..2026-11-12")))
    }
    t.case("days off: weekday alarm over Thanksgiving -> Friday") {
        val a = dOff(days = Days.WEEKDAYS)
        eq(main0(a, lt(LA, 2026, 11, 27, 7, 0)), pendO(a, st(lt(LA, 2026, 11, 25, 8, 0)), offOf("2026-11-26")))
    }
    t.case("days off: the whole occurrence incl. its series is skipped") {
        val a = dOff(series = Series(10, 3))
        eq(main0(a, D1 + DAY), pendO(a, st(pre), offOf("2026-11-10")))
    }
    t.case("days off: marking today off mid-series stops its remaining series rings") {
        val a = dOff(series = Series(10, 3))
        eq(ser(a, D1, 1, 10 * M), pendO(a, st(D1), DaysOff.NONE))
        eq(main0(a, D1 + DAY), pendO(a, st(D1), offOf("2026-11-10")))
    }
    t.case("days off: overnight series starting the evening before a holiday rings in full") {
        val a = dOff(23, 50, series = Series(20, 3))
        val o = lt(LA, 2026, 11, 25, 23, 50)
        val rs = Engine.ringsBetween(a, null, st(o - M), o - M, o + 2 * DAY, LA, 10, offOf("2026-11-26"))
        eq(listOf(o, o + 20 * M, o + 40 * M, o + 60 * M, o + 2 * DAY).map { iso(it) }, ats(rs))
    }
    t.case("days off: a holiday inside an overnight HOURLY series (judged by the occurrence's start date)") {
        val a = dOff(22, 0, series = Series(180, 3, Series.HOURLY))
        val o = lt(LA, 2026, 11, 25, 22, 0)
        val rs = Engine.ringsBetween(a, null, st(o - M), o - M, o + 2 * DAY, LA, 10, offOf("2026-11-26"))
        eq(listOf(o, o + 180 * M, o + 360 * M, o + 540 * M, o + 2 * DAY).map { iso(it) }, ats(rs))
        eq(listOf(0, 1, 2, 3, 0), rs.map { it.index })
    }
    t.case("days off: a pending snooze still rings on a day off") {
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1, snoozeCount = 1)
        eq(snz(dOff(), D1 + 5 * M, D1), pendO(dOff(), s, offOf("2026-11-10")))
    }
    t.case("days off: a pending wake-up check still rings on a day off") {
        val a = dOff().copy(wakeCheckMin = 5)
        val s = st(D1).copy(wakePromptAt = D1 + 5 * M, wakeRingAt = D1 + 7 * M, wakeOccurrence = D1, wakeCount = 1)
        eq(RingKind.WAKE_CHECK, pendO(a, s, offOf("2026-11-10"))?.kind)
        eq(D1 + 5 * M, Engine.wakePrompt(a, null, s))
    }
    t.case("days off: dated one-off on a day off still rings (R5b M3: one-offs never skip days off)") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-12"), skipDaysOff = true)
        val off = offOf("2026-11-12")
        eq(main0(a, lt(LA, 2026, 11, 12, 7, 0)), pendO(a, st(pre), off)); eq(false, Engine.isFinished(a, null, st(pre), LA, off))
        eq(main0(a, lt(LA, 2026, 11, 12, 7, 0)), pend(a, st(pre))); eq(false, Engine.isFinished(a, null, st(pre), LA))
    }
    t.case("days off: undated one-off on a day off still rings that day (R5b M3)") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = pre, skipDaysOff = true)
        eq(main0(a, D1), pendO(a, st(pre), offOf("2026-11-10")))
    }
    t.case("days off: skipNext passes over a day off") {
        eq(D1 + DAY, Engine.skipNext(dOff(), null, st(pre - DAY), pre, LA, offOf("2026-11-10"))?.skipOccurrence)
    }
    t.case("days off: skipNext passes over pause and day off together") {
        val a = dOff().copy(pausedUntil = day("2026-11-12"))
        eq(lt(LA, 2026, 11, 13, 7, 0), Engine.skipNext(a, null, st(pre), pre, LA, offOf("2026-11-12"))?.skipOccurrence)
    }
    t.case("days off: skipNext on a one-off whose day is off -> skips that occurrence (R5b M3: days off ignored)") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = pre, skipDaysOff = true)
        eq(D1, Engine.skipNext(a, null, st(pre), pre + M, LA, offOf("2026-11-10"))?.skipOccurrence)
    }
    t.case("days off: skipNextWithState skips the first ringing day; pending = the one after") {
        val off = offOf("2026-11-10")
        val (a2, s2) = Engine.skipNextWithState(dOff(), null, st(pre - 30 * M), pre, LA, off)!!
        eq(D1 + DAY, a2.skipOccurrence); eq(pre, s2.watermark); eq(main0(a2, D1 + 2 * DAY), pendO(a2, s2, off))
    }
    t.case("days off: a skip of a day that also becomes a day off -> next ring after both") {
        val a = dOff().copy(skipOccurrence = D1 + DAY)
        eq(main0(a, D1 + 2 * DAY), pendO(a, st(pre), offOf("2026-11-10")))
    }
    t.case("days off: earliest honors days off") {
        val a1 = dOff(6, 0).copy(id = 1)
        val a2 = daily(8, 0, id = 2)
        val states = mapOf(1L to st(pre - 2 * 60 * M, 1), 2L to st(pre - 2 * 60 * M, 2))
        eq(2L, Engine.earliest(listOf(a1, a2), emptyList(), states, LA, offOf("2026-11-10"))?.alarmId)
        eq(1L, Engine.earliest(listOf(a1, a2), emptyList(), states, LA)?.alarmId)
    }
    t.case("days off: ringsBetween over Thanksgiving week (weekdays + vacation Fri)") {
        val a = dOff(days = Days.WEEKDAYS)
        val from = lt(LA, 2026, 11, 22, 12, 0)
        val rs = Engine.ringsBetween(a, null, st(from), from, from + 8 * DAY, LA, 10, offOf("2026-11-26", "2026-11-27"))
        eq(listOf(23, 24, 25, 30).map { iso(lt(LA, 2026, 11, it, 7, 0)) }, ats(rs))
    }
    t.case("days off: judged by the local date in the zone passed in (Taipei)") {
        val off = offOf("2026-11-11")
        eqT(lt(TPE, 2026, 11, 12, 7, 0), pendO(dOff(), st(z("2026-11-10T12:00Z")), off, zone = TPE)?.at)
        eqT(lt(LA, 2026, 11, 10, 7, 0), pendO(dOff(), st(z("2026-11-10T12:00Z")), off)?.at)
    }
    t.case("days off: one-off marked off mid-series keeps its series (R5b M3), so its dismiss keeps it on") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = pre, series = Series(10, 3), skipDaysOff = true)
        val s = Engine.onRingFired(a, st(pre), main0(a, D1))
        val (a2, s2) = Engine.onRingResolved(a, null, s, main0(a, D1), RingOutcome.DISMISS, D1 + M, LA, offOf("2026-11-10"))
        eq(true, a2.enabled); eq(false, Engine.isFinished(a2, null, s2, LA, offOf("2026-11-10")))
        eq(ser(a, D1, 1, 10 * M), pendO(a2, s2, offOf("2026-11-10")))
        eq(true, Engine.onRingResolved(a, null, s, main0(a, D1), RingOutcome.DISMISS, D1 + M, LA).first.enabled)
    }
}
