package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests, part 4: transitions (create/enable/disable/edit/resume/skip/pause). */

fun unitGroups(): List<(Suite) -> Unit> = listOf(::ringCases, ::ringListCases, ::dstRingCases, ::transitionCases, ::ringFlowCases, ::hopCases, ::hazardCases, ::orderCases,
    // 0.2 (lane E)
    ::daysOffCases, ::daysOffCases2, ::hourlyCases, ::hourlyCases2, ::wakeCases, ::wakeCases2, ::sunriseCases,
    // 0.2 R5b fixes (lane E2)
    ::r5bCases, ::r5bCases2,
    // 0.2 phone off / late re-arm (lane E3)
    ::offCases, ::offCases2,
    // 0.2 leftovers from 0.1.1 (lane L0-E)
    ::l0eCases,
    // 0.2.0 time-zone hop = wall-clock jump (lane EZ, QA E7/E8)
    ::zoneCases)

fun pend(a: Alarm, s: AlarmState, g: AlarmGroup? = null, zone: java.time.ZoneId = LA): Ring? = Engine.pendingRing(a, g, s, zone)

fun transitionCases(t: Suite) {
    t.case("onCreated: armedAt = now, watermark = now") {
        val (a, s) = Engine.onCreated(daily(), D1 - 5 * 60 * M)
        eq(D1 - 5 * 60 * M, a.armedAt); eq(D1 - 5 * 60 * M, s.watermark); eq(1L, s.alarmId)
        eq(main0(a, D1), pend(a, s))
    }
    t.case("onEnabled: on, armedAt, watermark = now (fresh arming), snooze + series-stop cleared") {
        val s0 = st(D1 - 2 * 60 * M).copy(snoozeUntil = D1, snoozeCount = 2, snoozeOccurrence = D1 - DAY, seriesStopOccurrence = D1 - DAY)
        val (a, s) = Engine.onEnabled(daily().copy(enabled = false), s0, D1 - 60 * M)
        eq(true, a.enabled); eq(D1 - 60 * M, a.armedAt); eq(D1 - 60 * M, s.watermark)
        eq(0L, s.snoozeUntil); eq(0, s.snoozeCount); eq(0L, s.snoozeOccurrence); eq(0L, s.seriesStopOccurrence)
        // 1.0 FXF F1: a switch-on is a FRESH ARMING (watermark = now, like a new alarm), also when a clock change left
        // the watermark ahead (it used to stay at max(watermark, now) and stranded a re-armed alarm: QE-V RC2 F1).
        eq(D1, Engine.onEnabled(daily(), st(D1 + 60 * M), D1).second.watermark, "fresh arming: watermark = now")
    }
    t.case("onEnabled clears a stale skip, keeps an active one") {
        eq(0L, Engine.onEnabled(daily().copy(skipOccurrence = D1 - DAY), st(0), D1).first.skipOccurrence)
        eq(D1 + DAY, Engine.onEnabled(daily().copy(skipOccurrence = D1 + DAY), st(0), D1).first.skipOccurrence)
    }
    t.case("onEnabled re-arms a one-off without date to the next hh:mm") {
        val old = Alarm(id = 1, hour = 7, minute = 0, enabled = false, armedAt = D1 - 3 * DAY)
        val (a, s) = Engine.onEnabled(old, st(D1 - 3 * DAY), D1 + 60 * M)
        eq(main0(a, D1 + DAY), pend(a, s))
    }
    t.case("onDisabled: off, snooze and skip cleared, nothing rings") {
        val (a, s) = Engine.onDisabled(daily().copy(skipOccurrence = D1), st(D1 - M).copy(snoozeUntil = D1 + M))
        eq(false, a.enabled); eq(0L, a.skipOccurrence); eq(0L, s.snoozeUntil); eq(null, pend(a, s))
    }
    t.case("onEdited timing change (hour) re-arms and clears skip/snooze/stop") {
        val old = daily().copy(skipOccurrence = D1)
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 - 5 * M, snoozeCount = 1, snoozeOccurrence = D1 - DAY, seriesStopOccurrence = D1 - DAY)
        val (a, s) = Engine.onEdited(old, old.copy(hour = 8), s0, D1 - 30 * M)
        eq(D1 - 30 * M, a.armedAt); eq(0L, a.skipOccurrence); eq(D1 - 30 * M, s.watermark)
        eq(AlarmState(1, D1 - 30 * M), s)
        eq(main0(a, D1 + 60 * M), pend(a, s))
    }
    t.case("onEdited series / days / date changes are timing changes") {
        val old = daily()
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 + M)
        for (n in listOf(old.copy(series = Series(5, 2)), old.copy(days = Days.WEEKDAYS), old.copy(days = 0, date = day("2026-11-20")))) {
            val (a, s) = Engine.onEdited(old, n, s0, D1 - 30 * M)
            eq(D1 - 30 * M, a.armedAt, "armedAt for $n"); eq(0L, s.snoozeUntil, "snooze for $n")
        }
    }
    t.case("onEdited non-timing (label, sound, volume, snooze settings) keeps state") {
        val old = daily()
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 + M, snoozeCount = 1, snoozeOccurrence = D1 - DAY)
        val n = old.copy(label = "Gym", sound = "builtin:dawn", volume = 30, snoozeMin = 10, snoozeMax = 5, vibrate = false)
        val (a, s) = Engine.onEdited(old, n, s0, D1 - 30 * M)
        eq(n, a); eq(s0, s)
    }
    t.case("onEdited enabled false->true counts as a timing change") {
        val old = daily().copy(enabled = false)
        val (a, s) = Engine.onEdited(old, old.copy(enabled = true), st(D1 - DAY).copy(snoozeUntil = D1), D1 - 30 * M)
        eq(true, a.enabled); eq(D1 - 30 * M, a.armedAt); eq(0L, s.snoozeUntil); eq(D1 - 30 * M, s.watermark)
    }
    t.case("onEdited enabled true->false behaves like onDisabled") {
        val old = daily().copy(skipOccurrence = D1)
        val (a, s) = Engine.onEdited(old, old.copy(enabled = false), st(D1 - DAY).copy(snoozeUntil = D1 + M), D1 - 30 * M)
        eq(false, a.enabled); eq(0L, a.skipOccurrence); eq(0L, s.snoozeUntil)
    }
    t.case("onEdited group change only advances the watermark") {
        val old = daily()
        val s0 = st(D1 - DAY).copy(snoozeUntil = D1 + M, snoozeOccurrence = D1 - DAY)
        val (a, s) = Engine.onEdited(old, old.copy(groupId = 4), s0, D1 - 30 * M)
        eq(4L, a.groupId); eq(D1 - 30 * M, s.watermark); eq(D1 + M, s.snoozeUntil)
    }
    t.case("onResumed: watermark = max(watermark, now)") {
        eq(D1, Engine.onResumed(st(D1 - DAY), D1).watermark)
        eq(D1, Engine.onResumed(st(D1), D1 - DAY).watermark)
    }
    t.case("group off over a ring, then on: it never rings late") {
        val a = daily().copy(groupId = 2)
        val s = st(D1 - 60 * M)
        eq(null, pend(a, s, AlarmGroup(2, "g", enabled = false)))
        eq(main0(a, D1 + DAY), pend(a, Engine.onResumed(s, D1 + 60 * M), AlarmGroup(2, "g")))
    }
    t.case("skipNext targets the next occurrence after now") {
        eq(D1, Engine.skipNext(daily(), null, st(D1 - 2 * 60 * M), D1 - 60 * M, LA)?.skipOccurrence)
    }
    t.case("skipNext uses max(now, watermark)") {
        eq(D1 + DAY, Engine.skipNext(daily(), null, st(D1), D1 - 60 * M, LA)?.skipOccurrence)
    }
    t.case("skipNext while a skip is active returns the alarm unchanged") {
        val a = daily().copy(skipOccurrence = D1)
        eq(a, Engine.skipNext(a, null, st(D1 - DAY), D1 - 60 * M, LA))
    }
    t.case("skipNext when off or group off -> null") {
        eq(null, Engine.skipNext(daily().copy(enabled = false), null, st(0), D1 - 60 * M, LA))
        eq(null, Engine.skipNext(daily().copy(groupId = 1), AlarmGroup(1, "g", enabled = false), st(0), D1 - 60 * M, LA))
    }
    t.case("skipNext on a paused alarm targets the first not-paused occurrence") {
        val a = daily().copy(pausedUntil = day("2026-11-13"))
        eq(lt(LA, 2026, 11, 13, 7, 0), Engine.skipNext(a, null, st(D1 - DAY), D1 - 60 * M, LA)?.skipOccurrence)
    }
    t.case("skipNext one-off: pending -> its occurrence, finished -> null") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 2 * 60 * M)
        eq(D1, Engine.skipNext(a, null, st(D1 - 2 * 60 * M), D1 - 60 * M, LA)?.skipOccurrence)
        eq(null, Engine.skipNext(a, null, st(D1).copy(snoozeOccurrence = D1), D1 + M, LA))
    }
    t.case("skipNext during a running series skips the next occurrence; the series continues") {
        val a0 = daily(series = Series(10, 3))
        val a = Engine.skipNext(a0, null, st(D1), D1 + 5 * M, LA)!!
        eq(D1 + DAY, a.skipOccurrence)
        eq(ser(a, D1, 1, 10 * M), pend(a, st(D1)))
    }
    t.case("cancelSkip clears; the state-aware overload advances the watermark") {
        val a = daily().copy(skipOccurrence = D1)
        eq(0L, Engine.cancelSkip(a).skipOccurrence)
        eq(main0(a, D1), pend(Engine.cancelSkip(a), st(D1 - DAY)), "1-arg + old watermark: the passed occurrence is due again")
        val (a2, s2) = Engine.cancelSkip(a, st(D1 - DAY), D1 + 5 * M)
        eq(main0(a2, D1 + DAY), pend(a2, s2))
    }
    t.case("pause sets and clears pausedUntil; the state-aware overload advances the watermark") {
        val p = day("2026-11-20")
        eq(p, Engine.pause(daily(), p).pausedUntil)
        eq(null, Engine.pause(daily().copy(pausedUntil = p), null).pausedUntil)
        val (a, s) = Engine.pause(daily().copy(pausedUntil = p), st(D1 - DAY), null, D1 + 2 * DAY + 60 * M)
        eq(main0(a, D1 + 3 * DAY), pend(a, s))
    }
}
