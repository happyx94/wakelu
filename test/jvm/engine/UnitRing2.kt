package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Series

/* Unit tests, part 3: ringsBetween, earliest, classify and DST ring sequences. */

fun ats(rs: List<Ring>): List<String> = rs.map { iso(it.at) }

fun ringListCases(t: Suite) {
    t.case("ringsBetween daily over a week, limit 3") {
        val rs = Engine.ringsBetween(daily(), null, st(D1 - M), D1 - M, D1 + 7 * DAY, LA, 3)
        eq(listOf(D1, D1 + DAY, D1 + 2 * DAY).map { iso(it) }, ats(rs))
    }
    t.case("ringsBetween includes a pending snooze once and adds none") {
        val s = st(D1).copy(snoozeUntil = D1 + 5 * M, snoozeOccurrence = D1)
        val rs = Engine.ringsBetween(daily(), null, s, D1, D1 + 2 * DAY, LA, 10)
        eq(listOf(D1 + 5 * M, D1 + DAY, D1 + 2 * DAY).map { iso(it) }, ats(rs))
        eq(RingKind.SNOOZE, rs[0].kind)
    }
    t.case("ringsBetween one-off series across fall-back keeps absolute spacing") {
        val a = Alarm(id = 1, hour = 1, minute = 30, date = day("2026-11-01"), series = Series(30, 3))
        val rs = Engine.ringsBetween(a, null, st(z("2026-10-31T12:00Z")), z("2026-10-31T12:00Z"), z("2026-11-02T00:00Z"), LA, 10)
        eq(listOf("2026-11-01T08:30:00Z", "2026-11-01T09:00:00Z", "2026-11-01T09:30:00Z", "2026-11-01T10:00:00Z"), ats(rs))
        eq(listOf(0, 1, 2, 3), rs.map { it.index })
    }
    t.case("ringsBetween one-off series across spring-forward") {
        val a = Alarm(id = 1, hour = 1, minute = 45, date = day("2027-03-14"), series = Series(30, 2))
        val rs = Engine.ringsBetween(a, null, st(z("2027-03-13T12:00Z")), z("2027-03-13T12:00Z"), z("2027-03-15T00:00Z"), LA, 10)
        eq(listOf("2027-03-14T09:45:00Z", "2027-03-14T10:15:00Z", "2027-03-14T10:45:00Z"), ats(rs))
    }
    t.case("ringsBetween upper bound is inclusive") {
        eq(listOf(iso(D1)), ats(Engine.ringsBetween(daily(), null, st(0), D1 - M, D1, LA, 5)))
    }
    t.case("ringsBetween limit 0 -> empty") {
        eq(0, Engine.ringsBetween(daily(), null, st(0), D1 - M, D1 + DAY, LA, 0).size)
    }
    t.case("earliest picks the earliest alarm") {
        val a1 = daily(8, 0, id = 1)
        val a2 = daily(7, 0, id = 2)
        val r = Engine.earliest(listOf(a1, a2), emptyList(), mapOf(1L to st(D1 - 2 * 60 * M, 1), 2L to st(D1 - 2 * 60 * M, 2)), LA)
        eq(main0(a2, D1), r)
    }
    t.case("earliest tie -> lower alarm id first") {
        val a2 = daily(7, 0, id = 2)
        val a1 = daily(7, 0, id = 1)
        val r = Engine.earliest(listOf(a2, a1), emptyList(), mapOf(1L to st(D1 - M, 1), 2L to st(D1 - M, 2)), LA)
        eq(1L, r?.alarmId)
    }
    t.case("earliest: group lookup by id, unknown group = none, missing state = AlarmState(id)") {
        val a1 = daily(6, 0, id = 1).copy(groupId = 9)
        val a2 = daily(7, 0, id = 2)
        val a3 = daily(6, 30, id = 3).copy(groupId = 77)
        val states = mapOf(1L to st(D1 - 2 * 60 * M, 1), 2L to st(D1 - 2 * 60 * M, 2))
        val off = listOf(AlarmGroup(9, "g", enabled = false))
        eq(Ring(3, z("1970-01-01T14:30Z"), z("1970-01-01T14:30Z"), 0, RingKind.MAIN), Engine.earliest(listOf(a1, a2, a3), off, states, LA))
        eq(2L, Engine.earliest(listOf(a1, a2), off, states, LA)?.alarmId)
        eq(1L, Engine.earliest(listOf(a1, a2), listOf(AlarmGroup(9, "g")), states, LA)?.alarmId)
    }
    t.case("earliest of nothing -> null") { eq(null, Engine.earliest(emptyList(), emptyList(), emptyMap(), LA)) }
    t.case("classify ON_TIME up to 2 min late (and early)") {
        val r = main0(daily(), D1)
        eq(Engine.Due.ON_TIME, Engine.classify(r, D1))
        eq(Engine.Due.ON_TIME, Engine.classify(r, D1 + 2 * M))
        eq(Engine.Due.ON_TIME, Engine.classify(r, D1 - 5 * M))
    }
    t.case("classify LATE within 30 min") {
        val r = main0(daily(), D1)
        eq(Engine.Due.LATE, Engine.classify(r, D1 + 2 * M + 1))
        eq(Engine.Due.LATE, Engine.classify(r, D1 + 30 * M))
    }
    t.case("classify MISSED after 30 min") { eq(Engine.Due.MISSED, Engine.classify(main0(daily(), D1), D1 + 30 * M + 1)) }
}

fun dstRingCases(t: Suite) {
    t.case("DST spring-forward: 03:00 and 02:30 alarms both ring at 10:00Z once each, lower id first") {
        val a1 = daily(3, 0, id = 1, days = Days.SUN)
        val a2 = daily(2, 30, id = 2, days = Days.SUN)
        val alarms = listOf(a2, a1)
        val w = z("2027-03-14T08:00Z")
        var states = mapOf(1L to st(w, 1), 2L to st(w, 2))
        val log = ArrayList<String>()
        repeat(4) {
            val r = Engine.earliest(alarms, emptyList(), states, LA)!!
            log += "${r.alarmId}@${iso(r.at)}"
            val a = alarms.first { it.id == r.alarmId }
            states = states + (r.alarmId to Engine.onRingFired(a, states[r.alarmId]!!, r))
        }
        eq(listOf("1@2027-03-14T10:00:00Z", "2@2027-03-14T10:00:00Z", "2@2027-03-21T09:30:00Z", "1@2027-03-21T10:00:00Z"), log)
    }
    t.case("DST spring-forward daily 02:00 -> 10:00Z, then 09:00Z next day") {
        val rs = Engine.ringsBetween(daily(2, 0), null, st(0), z("2027-03-14T08:00Z"), z("2027-03-15T12:00Z"), LA, 5)
        eq(listOf("2027-03-14T10:00:00Z", "2027-03-15T09:00:00Z"), ats(rs))
    }
    t.case("DST spring-forward 01:59 rings 09:59Z (before the gap)") {
        eqT(z("2027-03-14T09:59Z"), nr(daily(1, 59), st(z("2027-03-14T08:00Z")))?.at)
    }
    t.case("DST fall-back daily 01:30 rings 08:30Z once, never 09:30Z") {
        val rs = Engine.ringsBetween(daily(1, 30), null, st(0), z("2026-11-01T07:00Z"), z("2026-11-02T12:00Z"), LA, 5)
        eq(listOf("2026-11-01T08:30:00Z", "2026-11-02T09:30:00Z"), ats(rs))
    }
    t.case("DST fall-back: watermark inside the overlap -> next day, not the second 01:30") {
        eqT(z("2026-11-02T09:30Z"), nr(daily(1, 30), st(z("2026-11-01T09:10Z")))?.at)
    }
    t.case("DST fall-back day 00:59 and 02:00 ring normally") {
        eqT(z("2026-11-01T07:59Z"), nr(daily(0, 59), st(z("2026-11-01T06:00Z")))?.at)
        eqT(z("2026-11-01T10:00Z"), nr(daily(2, 0), st(z("2026-11-01T06:00Z")))?.at)
    }
    t.case("Taipei control: daily 02:30 every day at 18:30Z") {
        val rs = Engine.ringsBetween(daily(2, 30), null, st(0), z("2027-03-12T12:00Z"), z("2027-03-15T12:00Z"), TPE, 5)
        eq(listOf("2027-03-12T18:30:00Z", "2027-03-13T18:30:00Z", "2027-03-14T18:30:00Z"), ats(rs))
    }
    t.case("London daily 01:30 on its spring-forward day -> 01:00Z, then 00:30Z") {
        val rs = Engine.ringsBetween(daily(1, 30), null, st(0), z("2027-03-27T12:00Z"), z("2027-03-29T12:00Z"), LON, 5)
        eq(listOf("2027-03-28T01:00:00Z", "2027-03-29T00:30:00Z"), ats(rs))
    }
    t.case("Lord Howe daily 02:15 in its 30-min gap -> transition, then 15:15Z") {
        val rs = Engine.ringsBetween(daily(2, 15), null, st(0), z("2026-10-03T00:00Z"), z("2026-10-05T00:00Z"), LHI, 5)
        eq(listOf("2026-10-03T15:30:00Z", "2026-10-04T15:15:00Z"), ats(rs))
    }
    t.case("Lord Howe daily 01:45 in its 30-min overlap rings once") {
        val rs = Engine.ringsBetween(daily(1, 45), null, st(0), z("2027-04-03T12:00Z"), z("2027-04-04T12:00Z"), LHI, 5)
        eq(listOf("2027-04-03T14:45:00Z"), ats(rs))
    }
    t.case("series every 60 min x 3 from 00:30 crossing spring-forward keeps absolute minutes") {
        val a = daily(0, 30, series = Series(60, 3), days = Days.SUN)
        val rs = Engine.ringsBetween(a, null, st(0), z("2027-03-14T07:00Z"), z("2027-03-14T12:00Z"), LA, 9)
        eq(listOf("2027-03-14T08:30:00Z", "2027-03-14T09:30:00Z", "2027-03-14T10:30:00Z", "2027-03-14T11:30:00Z"), ats(rs))
    }
}
