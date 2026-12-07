package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine

/* Unit tests 0.2, part B: dayOffSkip notes, onCalendarChanged, skipDaysOff edits (lane E). */

fun daysOffCases2(t: Suite) {
    val pre = D1 - 60 * M
    val off10 = offOf("2026-11-10")
    t.case("dayOffSkip: next occurrence on a day off -> its instant; pending = the following day") {
        eqT(D1, Engine.dayOffSkip(dOff(), null, st(pre), pre, LA, off10))
        eq(main0(dOff(), D1 + DAY), pendO(dOff(), st(pre), off10))
    }
    t.case("dayOffSkip: none when the next occurrence rings") {
        eq(null, Engine.dayOffSkip(dOff(), null, st(pre), pre, LA, offOf("2026-11-11")))
    }
    t.case("dayOffSkip: null when skipDaysOff is false, the alarm or its group is off, or NONE") {
        eq(null, Engine.dayOffSkip(daily(), null, st(pre), pre, LA, off10))
        eq(null, Engine.dayOffSkip(dOff().copy(enabled = false), null, st(pre), pre, LA, off10))
        eq(null, Engine.dayOffSkip(dOff().copy(groupId = 4), AlarmGroup(4, "g", enabled = false), st(pre), pre, LA, off10))
        eq(null, Engine.dayOffSkip(dOff(), null, st(pre), pre, LA, DaysOff.NONE))
    }
    t.case("dayOffSkip: a range reports its first day") {
        eqT(D1, Engine.dayOffSkip(dOff(), null, st(pre), pre, LA, offOf("2026-11-10..2026-11-14")))
        eq(main0(dOff(), D1 + 5 * DAY), pendO(dOff(), st(pre), offOf("2026-11-10..2026-11-14")))
    }
    t.case("dayOffSkip: an occurrence also skipped by skipOccurrence is not 'only a day off'") {
        val a = dOff().copy(skipOccurrence = D1)
        eqT(D1 + DAY, Engine.dayOffSkip(a, null, st(pre), pre, LA, offOf("2026-11-10..2026-11-11")))
    }
    t.case("dayOffSkip: paused occurrences are never reported") {
        val a = dOff().copy(pausedUntil = day("2026-11-12"))
        eq(null, Engine.dayOffSkip(a, null, st(pre), pre, LA, offOf("2026-11-10..2026-11-11")))
        eqT(lt(LA, 2026, 11, 12, 7, 0), Engine.dayOffSkip(a, null, st(pre), pre, LA, offOf("2026-11-10..2026-11-12")))
    }
    t.case("dayOffSkip: a pending snooze no longer hides the day-off note (R5b N7: limit = next MAIN/SERIES ring)") {
        val s = st(D1 - DAY).copy(snoozeUntil = D1 - DAY + 5 * M, snoozeOccurrence = D1 - DAY)
        eqT(D1, Engine.dayOffSkip(dOff(), null, s, D1 - DAY + M, LA, off10))
        eqT(D1, Engine.dayOffSkip(dOff(), null, st(D1 - DAY + 6 * M), D1 - DAY + 6 * M, LA, off10))
    }
    t.case("dayOffSkip: judged after max(now, watermark)") {
        eq(null, Engine.dayOffSkip(dOff(), null, st(D1), D1 - 2 * M, LA, off10))
        eq(null, Engine.dayOffSkip(dOff(), null, st(pre), D1, LA, off10))
    }
    t.case("dayOffSkip: dated one-off on a day off -> null; it rings (R5b M3)") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-10"), skipDaysOff = true)
        eq(null, Engine.dayOffSkip(a, null, st(pre), pre, LA, off10))
        eq(main0(a, D1), pendO(a, st(pre), off10))
    }
    t.case("dayOffSkip: weekday alarm before Thanksgiving reports Thu Nov 26") {
        val a = dOff(days = com.lulabs.wakelu.engine.Days.WEEKDAYS)
        val now = lt(LA, 2026, 11, 25, 8, 0)
        eqT(lt(LA, 2026, 11, 26, 7, 0), Engine.dayOffSkip(a, null, st(now), now, LA, offOf("2026-11-26")))
    }
    t.case("dayOffSkip is pure: same answer twice, state untouched") {
        val s = st(pre)
        eq(Engine.dayOffSkip(dOff(), null, s, pre, LA, off10), Engine.dayOffSkip(dOff(), null, s, pre, LA, off10))
        eq(st(pre), s)
    }
    t.case("onCalendarChanged = onResumed (watermark = max(watermark, now))") {
        eq(Engine.onResumed(st(pre), D1), Engine.onCalendarChanged(st(pre), D1))
        eq(D1, Engine.onCalendarChanged(st(D1), pre).watermark)
    }
    t.case("un-marking today after its time never rings it late (onCalendarChanged)") {
        val s = st(D1 - DAY) // yesterday's ring was the last; today 7:00 was skipped as a day off
        eq(main0(dOff(), D1), pendO(dOff(), s, DaysOff.NONE), "hazard without the call: today becomes due")
        eq(main0(dOff(), D1 + DAY), pendO(dOff(), Engine.onCalendarChanged(s, D1 + 2 * 60 * M), DaysOff.NONE))
    }
    t.case("un-marking today mid-series: only the rest of the series after now rings") {
        val a = dOff(series = com.lulabs.wakelu.engine.Series(10, 3))
        val s = Engine.onCalendarChanged(st(D1 - DAY), D1 + 15 * M)
        eq(ser(a, D1, 2, 10 * M), pendO(a, s, DaysOff.NONE))
    }
    t.case("marking tomorrow off: tomorrow's ring disappears, today's stays") {
        val s = Engine.onCalendarChanged(st(pre), pre + M)
        eq(main0(dOff(), D1), pendO(dOff(), s, offOf("2026-11-11")))
        eq(main0(dOff(), D1 + 2 * DAY), pendO(dOff(), Engine.onRingFired(dOff(), s, main0(dOff(), D1)), offOf("2026-11-11")))
    }
    t.case("onEdited: skipDaysOff on -> off advances the watermark (no late ring)") {
        val old = dOff()
        val (a, s) = Engine.onEdited(old, old.copy(skipDaysOff = false), st(D1 - DAY), D1 + 60 * M)
        eq(D1 + 60 * M, s.watermark); eq(main0(a, D1 + DAY), pendO(a, s, off10))
    }
    t.case("onEdited: skipDaysOff off -> on advances the watermark, keeps snooze") {
        val old = daily()
        val s0 = st(pre).copy(snoozeUntil = D1 + 4 * M, snoozeOccurrence = D1 - DAY)
        val (a, s) = Engine.onEdited(old, old.copy(skipDaysOff = true), s0, D1 - 30 * M)
        eq(true, a.skipDaysOff); eq(D1 - 30 * M, s.watermark); eq(D1 + 4 * M, s.snoozeUntil); eq(old.armedAt, a.armedAt)
    }
}
