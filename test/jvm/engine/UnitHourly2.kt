package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series

/* Unit tests 0.2, part D: skipRingAt housekeeping + HOURLY across both 2026/27 DST nights in Los Angeles (lane E). */

fun rk(rs: List<Ring>): List<String> = rs.map { "${iso(it.at)} ${it.kind}${it.index} occ=${iso(it.occurrence)}" }

fun hourlyCases2(t: Suite) {
    val pre = N1 - 60 * M
    t.case("stale skipRingAt (in the past) is harmless") {
        eq(main0(hourly(), N1), pend(hourly().copy(skipRingAt = N1 - DAY), st(pre)))
    }
    t.case("skipRingAt never passes a snooze ring at the same instant") {
        val a = hourly().copy(skipRingAt = N1 + 180 * M)
        val s = st(N1).copy(snoozeUntil = N1 + 180 * M, snoozeOccurrence = N1, snoozeCount = 1)
        eq(snz(a, N1 + 180 * M, N1), pend(a, s))
    }
    t.case("a skipped feed in a full HOURLY night: every other ring stays") {
        val a = hourly().copy(skipRingAt = N1 + 360 * M)
        val rs = Engine.ringsBetween(a, null, st(pre), pre, N1 + 12 * 60 * M, LA, 10)
        eq(listOf(N1, N1 + 180 * M, N1 + 540 * M).map { iso(it) }, ats(rs))
    }
    t.case("pruneStale clears skipRingAt once <= min(now, watermark), keeps it otherwise") {
        val a = hourly().copy(skipRingAt = N1 + 180 * M)
        eq(0L, Engine.pruneStale(a, st(N1 + 180 * M), N1 + 300 * M, LA).skipRingAt)
        eq(N1 + 180 * M, Engine.pruneStale(a, st(N1), N1 + 300 * M, LA).skipRingAt)
        eq(a, Engine.pruneStale(a, N1, LA))
    }
    t.case("onDisabled clears skipRingAt") {
        eq(0L, Engine.onDisabled(hourly().copy(skipRingAt = N1), st(pre)).first.skipRingAt)
    }
    t.case("onEdited: a timing edit clears skipRingAt; a skipRingAt-only change advances the watermark") {
        val old = hourly().copy(skipRingAt = N1)
        eq(0L, Engine.onEdited(old, old.copy(hour = 21), st(pre - DAY), pre).first.skipRingAt)
        eq(0L, Engine.onEdited(old, old.copy(series = Series(120, 4, Series.HOURLY)), st(pre - DAY), pre).first.skipRingAt)
        val (a, s) = Engine.onEdited(old, old.copy(skipRingAt = 0L), st(pre - DAY), pre)
        eq(0L, a.skipRingAt); eq(pre, s.watermark)
    }
    t.case("onEdited: switching style REPEAT -> HOURLY is a timing edit") {
        val old = daily(series = Series(60, 3)).copy(skipOccurrence = D1)
        val (a, s) = Engine.onEdited(old, old.copy(series = Series(60, 3, Series.HOURLY)), st(D1 - DAY), D1 - 30 * M)
        eq(0L, a.skipOccurrence); eq(D1 - 30 * M, a.armedAt); eq(D1 - 30 * M, s.watermark)
    }
    t.case("onEnabled clears a stale skipRingAt, keeps an active one") {
        eq(0L, Engine.onEnabled(hourly().copy(skipRingAt = pre - M), st(0), pre).first.skipRingAt)
        eq(N1, Engine.onEnabled(hourly().copy(skipRingAt = N1), st(0), pre).first.skipRingAt)
    }
    t.case("HOURLY 'Turn off the rest' (DISMISS_STOP_SERIES) still stops the night") {
        val (a, s) = fireResolve(hourly(), st(N1), ser(hourly(), N1, 1, 180 * M), RingOutcome.DISMISS_STOP_SERIES)
        eq(N1, s.seriesStopOccurrence); eq(main0(a, N1 + DAY), pend(a, s))
    }
    t.case("DST fall-back night 2026-10-31 22:00 every 3 h x3: absolute offsets, none lost, none doubled") {
        val a = hourly()
        val rs = Engine.ringsBetween(a, null, st(0), z("2026-10-31T15:00Z"), z("2026-11-02T06:00Z"), LA, 10)
        eq(listOf("2026-11-01T05:00:00Z", "2026-11-01T08:00:00Z", "2026-11-01T11:00:00Z", "2026-11-01T14:00:00Z",
            "2026-11-02T06:00:00Z"), ats(rs))
    }
    t.case("DST fall-back: 01:00 every 60 min x3 on 2026-11-01 rings in the repeated hour exactly once more") {
        val a = Alarm(id = 1, hour = 1, minute = 0, date = day("2026-11-01"), series = Series(60, 3, Series.HOURLY))
        val rs = Engine.ringsBetween(a, null, st(0), z("2026-10-31T12:00Z"), z("2026-11-02T12:00Z"), LA, 10)
        eq(listOf("2026-11-01T08:00:00Z", "2026-11-01T09:00:00Z", "2026-11-01T10:00:00Z", "2026-11-01T11:00:00Z"), ats(rs))
    }
    t.case("DST spring-forward night 2027-03-13 22:00 every 2 h x4: absolute offsets, none lost, none doubled") {
        val a = hourly(every = 120, count = 4)
        val rs = Engine.ringsBetween(a, null, st(0), z("2027-03-13T15:00Z"), z("2027-03-15T05:00Z"), LA, 10)
        eq(listOf("2027-03-14T06:00:00Z", "2027-03-14T08:00:00Z", "2027-03-14T10:00:00Z", "2027-03-14T12:00:00Z",
            "2027-03-14T14:00:00Z", "2027-03-15T05:00:00Z"), ats(rs))
    }
    t.case("DST spring-forward: 01:00 every 60 min x3 on 2027-03-14 keeps 1 h spacing across the gap") {
        val a = Alarm(id = 1, hour = 1, minute = 0, date = day("2027-03-14"), series = Series(60, 3, Series.HOURLY))
        val rs = Engine.ringsBetween(a, null, st(0), z("2027-03-13T12:00Z"), z("2027-03-15T12:00Z"), LA, 10)
        eq(listOf("2027-03-14T09:00:00Z", "2027-03-14T10:00:00Z", "2027-03-14T11:00:00Z", "2027-03-14T12:00:00Z"), ats(rs))
    }
    t.case("23-hour day: the last feed of one night and the next main share an instant -> ONE ring, the MAIN") {
        val a = hourly(3, 0, every = 60, count = 23)
        val o1 = z("2027-03-13T11:00Z"); val o2 = z("2027-03-14T10:00Z")
        val rs = Engine.ringsBetween(a, null, st(0), z("2027-03-14T08:30Z"), z("2027-03-14T11:30Z"), LA, 10)
        eq(listOf(Ring(1, o2 - 60 * M, o1, 22, RingKind.SERIES), Ring(1, o2, o2, 0, RingKind.MAIN),
            Ring(1, o2 + 60 * M, o2, 1, RingKind.SERIES)).let { rk(it) }, rk(rs))
    }
    t.case("23-hour day: skipRingAt at the shared instant passes both rings there") {
        val o2 = z("2027-03-14T10:00Z")
        val a = hourly(3, 0, every = 60, count = 23).copy(skipRingAt = o2)
        val rs = Engine.ringsBetween(a, null, st(0), z("2027-03-14T08:30Z"), z("2027-03-14T11:30Z"), LA, 10)
        eq(listOf("2027-03-14T09:00:00Z", "2027-03-14T11:00:00Z"), ats(rs)); eq(o2, rs[1].occurrence)
    }
    t.case("25-hour day: 03:00 every 60 min x23 -> last feed 09:00Z, next main 11:00Z (nothing doubled)") {
        val a = hourly(3, 0, every = 60, count = 23)
        val rs = Engine.ringsBetween(a, null, st(0), z("2026-11-01T08:30Z"), z("2026-11-01T11:30Z"), LA, 10)
        eq(listOf("2026-11-01T09:00:00Z SERIES23 occ=2026-10-31T10:00:00Z", "2026-11-01T11:00:00Z MAIN0 occ=2026-11-01T11:00:00Z"), rk(rs))
    }
    t.case("a skipped main with a long interval: a later occurrence can ring first (search continues)") {
        val a = daily(3, 0, series = Series(1400, 1, Series.HOURLY)).copy(skipRingAt = z("2027-03-13T11:00Z"))
        // O1 = Mar 13 11:00Z (skipped main), its feed at +1400 min = Mar 14 10:20Z; O2 = Mar 14 10:00Z (23-hour day).
        eq(main0(a, z("2027-03-14T10:00Z")), Engine.nextRing(a, null, st(0), z("2027-03-13T10:30Z"), LA))
    }
}
