package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Series
import java.time.ZoneId

/* Unit tests, part 2: nextRing, ringsBetween, earliest, classify. */

/** Tue 2026-11-10 07:00 PST. */
val D1: Long = lt(LA, 2026, 11, 10, 7, 0)
const val DAY = 24 * 60 * M

fun daily(h: Int = 7, m: Int = 0, id: Long = 1, series: Series? = null, days: Int = Days.EVERY_DAY) =
    Alarm(id = id, hour = h, minute = m, days = days, series = series)

fun st(wm: Long, id: Long = 1) = AlarmState(alarmId = id, watermark = wm)

fun nr(a: Alarm, s: AlarmState, after: Long = s.watermark, g: AlarmGroup? = null, zone: ZoneId = LA): Ring? =
    Engine.nextRing(a, g, s, after, zone)

fun main0(a: Alarm, at: Long) = Ring(a.id, at, at, 0, RingKind.MAIN)
fun ser(a: Alarm, occ: Long, i: Int, step: Long) = Ring(a.id, occ + i * step, occ, i, RingKind.SERIES)

fun ringCases(t: Suite) {
    val pre = D1 - 60 * M
    t.case("nextRing disabled -> null") { eq(null, nr(daily().copy(enabled = false), st(pre))) }
    t.case("nextRing group off -> null, group on -> main") {
        val a = daily().copy(groupId = 5)
        eq(null, nr(a, st(pre), g = AlarmGroup(5, "g", enabled = false)))
        eq(main0(a, D1), nr(a, st(pre), g = AlarmGroup(5, "g", enabled = true)))
    }
    t.case("nextRing skip -> the following occurrence") {
        val a = daily().copy(skipOccurrence = D1)
        eq(main0(a, lt(LA, 2026, 11, 11, 7, 0)), nr(a, st(pre)))
    }
    t.case("nextRing stale skip is harmless") {
        val a = daily().copy(skipOccurrence = lt(LA, 2026, 11, 9, 7, 0))
        eq(main0(a, D1), nr(a, st(pre)))
    }
    t.case("nextRing pause: dates before P don't ring, P rings") {
        val a = daily().copy(pausedUntil = day("2026-11-13"))
        eq(main0(a, lt(LA, 2026, 11, 13, 7, 0)), nr(a, st(pre)))
    }
    t.case("nextRing pause past several weekday occurrences -> Monday after") {
        val a = daily(days = Days.WEEKDAYS).copy(pausedUntil = day("2026-11-21"))
        eq(main0(a, lt(LA, 2026, 11, 23, 7, 0)), nr(a, st(pre)))
    }
    t.case("nextRing pause far in the future jumps straight there") {
        val a = daily().copy(pausedUntil = day("2031-06-02"))
        eq(main0(a, lt(LA, 2031, 6, 2, 7, 0)), nr(a, st(pre)))
    }
    t.case("nextRing pause on a one-off before its date -> nothing") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-12"), pausedUntil = day("2026-11-13"))
        eq(null, nr(a, st(pre)))
        eq(true, Engine.isFinished(a, null, st(pre), LA))
    }
    t.case("nextRing series: main, series 1..3, then next day") {
        val a = daily(series = Series(10, 3))
        eq(main0(a, D1), nr(a, st(pre)))
        eq(ser(a, D1, 1, 10 * M), nr(a, st(D1)))
        eq(ser(a, D1, 3, 10 * M), nr(a, st(D1 + 25 * M)))
        eq(main0(a, D1 + DAY), nr(a, st(D1 + 30 * M)))
    }
    t.case("nextRing series stopped -> next occurrence") {
        val a = daily(series = Series(10, 3))
        eq(main0(a, D1 + DAY), nr(a, st(D1).copy(seriesStopOccurrence = D1)))
    }
    t.case("nextRing skip covers the occurrence's series") {
        val a = daily(series = Series(10, 3)).copy(skipOccurrence = D1)
        eq(main0(a, D1 + DAY), nr(a, st(D1 + 5 * M)))
    }
    t.case("nextRing pause covers a series crossing midnight") {
        val a = daily(23, 50, series = Series(20, 3)).copy(pausedUntil = day("2026-11-11"))
        eq(main0(a, lt(LA, 2026, 11, 11, 23, 50)), nr(a, st(lt(LA, 2026, 11, 10, 23, 55))))
    }
    t.case("nextRing series crossing midnight keeps its occurrence") {
        val a = daily(23, 50, series = Series(20, 3))
        val o = lt(LA, 2026, 11, 10, 23, 50)
        eq(ser(a, o, 1, 20 * M), nr(a, st(o)))
        eq(lt(LA, 2026, 11, 11, 0, 10), nr(a, st(o))?.at)
    }
    t.case("nextRing pending snooze beats the next main") {
        val a = daily()
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1, snoozeCount = 1)
        eq(Ring(1, D1 + 5 * M, D1, -1, RingKind.SNOOZE), nr(a, s))
    }
    t.case("nextRing snooze at the same instant as a series ring -> one SERIES ring") {
        val a = daily(series = Series(10, 3))
        val s = st(D1).copy(snoozeUntil = D1 + 10 * M, snoozeOccurrence = D1, snoozeCount = 1)
        eq(ser(a, D1, 1, 10 * M), nr(a, s))
        val s2 = Engine.onRingFired(a, s, ser(a, D1, 1, 10 * M))
        eq(0L, s2.snoozeUntil, "snooze consumed")
        eq(ser(a, D1, 2, 10 * M), nr(a, s2))
    }
    t.case("nextRing snooze later than the next series ring -> series first, consumes it") {
        val a = daily(series = Series(10, 3))
        val s = st(D1 + 5 * M).copy(snoozeUntil = D1 + 15 * M, snoozeOccurrence = D1, snoozeCount = 1)
        val r = nr(a, s)
        eq(ser(a, D1, 1, 10 * M), r)
        eq(ser(a, D1, 2, 10 * M), nr(a, Engine.onRingFired(a, s, r!!)))
    }
    t.case("nextRing snooze survives pause and skip of later occurrences") {
        val a = daily().copy(pausedUntil = day("2026-11-20"), skipOccurrence = lt(LA, 2026, 11, 20, 7, 0))
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1)
        eq(Ring(1, D1 + 5 * M, D1, -1, RingKind.SNOOZE), nr(a, s))
    }
    t.case("nextRing snooze not after afterExclusive is ignored") {
        val a = daily()
        val s = st(D1 + 5 * M).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1)
        eq(main0(a, D1 + DAY), nr(a, s))
    }
    t.case("nextRing snooze suppressed while its group is off") {
        val a = daily().copy(groupId = 3)
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1)
        eq(null, nr(a, s, g = AlarmGroup(3, "g", enabled = false)))
    }
    t.case("nextRing pinned one-off keeps its occurrence across a zone hop") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = D1 - 60 * M)
        val unpinned = st(D1 + M)
        val pinned = unpinned.copy(snoozeOccurrence = D1)
        yes(nr(a, unpinned, zone = TPE) != null, "unpinned one-off recomputes in the new zone")
        eq(null, nr(a, pinned, zone = TPE))
    }
    t.case("nextRing dated one-off at or before the watermark never rings") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-11-10"))
        eq(null, nr(a, st(D1)))
        eq(main0(a, D1), nr(a, st(D1 - 1)))
    }
}
