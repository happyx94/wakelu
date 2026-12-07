package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part C: HOURLY series, span clamp, skipRingAt (lane E). N1 = Tue 2026-11-10 22:00 PST. */

val N1: Long = lt(LA, 2026, 11, 10, 22, 0)

fun hourly(h: Int = 22, m: Int = 0, every: Int = 180, count: Int = 3, days: Int = Days.EVERY_DAY) =
    Alarm(id = 1, hour = h, minute = m, days = days, series = Series(every, count, Series.HOURLY))

fun night(o: Long, every: Int, count: Int): List<String> = (0..count).map { iso(o + it * every * M) }

fun hourlyCases(t: Suite) {
    val pre = N1 - 60 * M
    t.case("clamp: HOURLY every 60 min x 30 -> 23 rings after the main") {
        val a = hourly(every = 60, count = 30)
        val rs = Engine.ringsBetween(a, null, st(pre), pre, N1 + DAY - M, LA, 100)
        eq(night(N1, 60, 23), ats(rs))
    }
    t.case("clamp: REPEAT every 120 min x 15 -> 11 (span < 24 h)") {
        val a = daily(series = Series(120, 15))
        val rs = Engine.ringsBetween(a, null, st(D1 - M), D1 - M, D1 + DAY - M, LA, 100)
        eq(12, rs.size); eq(D1 + 22 * 60 * M, rs.last().at)
    }
    t.case("clamp: every 720 min x 3 -> 1; interval > 1439 -> no series") {
        val a = hourly(every = 720, count = 3)
        eq(night(N1, 720, 1), ats(Engine.ringsBetween(a, null, st(pre), pre, N1 + DAY - M, LA, 10)))
        val b = hourly(every = 1500, count = 1)
        eq(listOf(iso(N1)), ats(Engine.ringsBetween(b, null, st(pre), pre, N1 + DAY - M, LA, 10)))
    }
    t.case("clamp also bounds the skip / pause span (stale skip after the clamped span)") {
        val a = hourly(every = 60, count = 30).copy(skipOccurrence = N1)
        eq(N1, Engine.pruneStale(a, N1 + 22 * 60 * M, LA).skipOccurrence)
        eq(0L, Engine.pruneStale(a, N1 + 23 * 60 * M, LA).skipOccurrence)
    }
    t.case("HOURLY 1.5 h: 22:00 every 90 min x 6 -> 22:00 ... 07:00") {
        val a = hourly(every = 90, count = 6)
        eq(night(N1, 90, 6), ats(Engine.ringsBetween(a, null, st(pre), pre, N1 + 12 * 60 * M, LA, 20)))
        eqT(lt(LA, 2026, 11, 11, 7, 0), N1 + 6 * 90 * M)
    }
    t.case("HOURLY until past midnight: 22:00 every 3 h x 3, then the next night") {
        val a = hourly()
        val rs = Engine.ringsBetween(a, null, st(pre), pre, N1 + DAY, LA, 20)
        eq(night(N1, 180, 3) + iso(N1 + DAY), ats(rs))
        eq(listOf(RingKind.MAIN, RingKind.SERIES, RingKind.SERIES, RingKind.SERIES, RingKind.MAIN), rs.map { it.kind })
    }
    t.case("HOURLY skipNext before the night skips ONE ring (the main); the feeds stay") {
        val a = Engine.skipNext(hourly(), null, st(pre), pre, LA)!!
        eq(N1, a.skipRingAt); eq(0L, a.skipOccurrence)
        eq(ser(a, N1, 1, 180 * M), pend(a, st(pre)))
    }
    t.case("HOURLY skipNext during the night skips the next feed only") {
        val s = st(N1 + 180 * M)
        val a = Engine.skipNext(hourly(), null, s, N1 + 200 * M, LA)!!
        eq(N1 + 360 * M, a.skipRingAt)
        eq(ser(a, N1, 3, 180 * M), pend(a, s))
    }
    t.case("HOURLY skipNext with an active skipRingAt returns it unchanged; a stale one is replaced") {
        val a = hourly().copy(skipRingAt = N1 + 180 * M)
        eq(a, Engine.skipNext(a, null, st(N1), N1 + M, LA))
        eq(N1 + 360 * M, Engine.skipNext(a, null, st(N1 + 180 * M), N1 + 190 * M, LA)?.skipRingAt)
    }
    t.case("HOURLY skipNextWithState: watermark settles, skipped ring never due") {
        val (a, s) = Engine.skipNextWithState(hourly(), null, st(pre - 30 * M), pre, LA)!!
        eq(N1, a.skipRingAt); eq(pre, s.watermark); eq(ser(a, N1, 1, 180 * M), pend(a, s))
    }
    t.case("HOURLY skipNext passes over a day off and ignores a pending snooze") {
        val a = hourly().copy(skipDaysOff = true)
        val s = st(pre).copy(snoozeUntil = pre + 5 * M, snoozeOccurrence = N1 - DAY)
        eq(N1 + DAY, Engine.skipNext(a, null, s, pre, LA, offOf("2026-11-10"))?.skipRingAt)
    }
    t.case("REPEAT skipNext still skips the whole occurrence") {
        val a = Engine.skipNext(daily(series = Series(10, 3)), null, st(D1 - 60 * M), D1 - 60 * M, LA)!!
        eq(D1, a.skipOccurrence); eq(0L, a.skipRingAt)
    }
    t.case("HOURLY dismissUpcoming on the MAIN ring -> skipRingAt; the series still rings") {
        val (a, s) = Engine.dismissUpcoming(hourly(), null, st(pre), main0(hourly(), N1), N1 - 20 * M, LA)
        eq(N1, a.skipRingAt); eq(0L, a.skipOccurrence); eq(0L, s.seriesStopOccurrence)
        eq(ser(a, N1, 1, 180 * M), pend(a, s))
    }
    t.case("HOURLY dismissUpcoming on a SERIES ring -> that ring only, later feeds stay") {
        val s0 = st(N1 + 180 * M)
        val (a, s) = Engine.dismissUpcoming(hourly(), null, s0, ser(hourly(), N1, 2, 180 * M), N1 + 300 * M, LA)
        eq(N1 + 360 * M, a.skipRingAt); eq(0L, s.seriesStopOccurrence)
        eq(ser(a, N1, 3, 180 * M), pend(a, s))
    }
    t.case("HOURLY one-off dismissUpcoming with feeds left -> stays on") {
        val o = Alarm(id = 1, hour = 22, minute = 0, armedAt = pre, series = Series(180, 3, Series.HOURLY))
        val (a, s) = Engine.dismissUpcoming(o, null, st(pre), main0(o, N1), N1 - 5 * M, LA)
        eq(true, a.enabled); eq(N1, a.skipRingAt); eq(ser(a, N1, 1, 180 * M), pend(a, s))
    }
    t.case("HOURLY one-off dismissUpcoming on its last ring -> switched off") {
        val o = Alarm(id = 1, hour = 22, minute = 0, armedAt = pre, series = Series(180, 3, Series.HOURLY))
        val s0 = st(N1 + 360 * M).copy(snoozeOccurrence = N1)
        val (a, s) = Engine.dismissUpcoming(o, null, s0, ser(o, N1, 3, 180 * M), N1 + 400 * M, LA)
        eq(false, a.enabled); eq(null, pend(a, s))
    }
    t.case("HOURLY one-off: skipNext of the only remaining feed -> finished") {
        val o = Alarm(id = 1, hour = 22, minute = 0, armedAt = pre, series = Series(180, 3, Series.HOURLY))
        val s = st(N1 + 360 * M).copy(snoozeOccurrence = N1)
        val a = Engine.skipNext(o, null, s, N1 + 400 * M, LA)!!
        eq(N1 + 540 * M, a.skipRingAt); eq(true, Engine.isFinished(a, null, s, LA)); eq(false, Engine.isFinished(o, null, s, LA))
    }
    t.case("cancelSkip clears skipOccurrence and skipRingAt; state-aware advances the watermark") {
        val a = hourly().copy(skipRingAt = N1 + 180 * M, skipOccurrence = N1 + DAY)
        val c = Engine.cancelSkip(a)
        eq(0L, c.skipRingAt); eq(0L, c.skipOccurrence)
        val (c2, s2) = Engine.cancelSkip(a, st(N1), N1 + 200 * M)
        eq(0L, c2.skipRingAt); eq(N1 + 200 * M, s2.watermark); eq(ser(c2, N1, 2, 180 * M), pend(c2, s2))
    }
}
