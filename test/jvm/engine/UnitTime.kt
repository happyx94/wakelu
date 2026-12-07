package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/* Unit tests, part 1: instantFor and nextOccurrence. */

/** Brute force: first UTC minute whose local wall time (in [zone]) is >= date@h:m. Independent of the engine. */
fun bruteFirstReach(zone: ZoneId, date: LocalDate, h: Int, m: Int): Long {
    val target = LocalDateTime.of(date, LocalTime.of(h, m))
    var t = date.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    while (Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime().isBefore(target)) t += M
    return t
}

fun instantCases(t: Suite) {
    fun inst(d: String, h: Int, m: Int, zone: ZoneId) = Engine.instantFor(day(d), h, m, zone)
    t.case("instantFor LA normal 07:00 PST") { eqT(z("2026-11-10T15:00Z"), inst("2026-11-10", 7, 0, LA)) }
    t.case("instantFor LA gap 02:30 -> 10:00Z") { eqT(z("2027-03-14T10:00Z"), inst("2027-03-14", 2, 30, LA)) }
    t.case("instantFor LA gap 02:00 -> 10:00Z") { eqT(z("2027-03-14T10:00Z"), inst("2027-03-14", 2, 0, LA)) }
    t.case("instantFor LA 01:59 before gap -> 09:59Z") { eqT(z("2027-03-14T09:59Z"), inst("2027-03-14", 1, 59, LA)) }
    t.case("instantFor LA 03:00 after gap -> 10:00Z") { eqT(z("2027-03-14T10:00Z"), inst("2027-03-14", 3, 0, LA)) }
    t.case("instantFor LA overlap 01:30 -> earlier 08:30Z") { eqT(z("2026-11-01T08:30Z"), inst("2026-11-01", 1, 30, LA)) }
    t.case("instantFor LA overlap 01:00 -> earlier 08:00Z") { eqT(z("2026-11-01T08:00Z"), inst("2026-11-01", 1, 0, LA)) }
    t.case("instantFor LA fall-back day 00:59 -> 07:59Z") { eqT(z("2026-11-01T07:59Z"), inst("2026-11-01", 0, 59, LA)) }
    t.case("instantFor LA fall-back day 02:00 -> 10:00Z") { eqT(z("2026-11-01T10:00Z"), inst("2026-11-01", 2, 0, LA)) }
    t.case("instantFor Taipei control 02:30 (no DST)") { eqT(z("2027-03-13T18:30Z"), inst("2027-03-14", 2, 30, TPE)) }
    t.case("instantFor London gap 01:30 -> 01:00Z") { eqT(z("2027-03-28T01:00Z"), inst("2027-03-28", 1, 30, LON)) }
    t.case("instantFor London overlap 01:30 -> 00:30Z") { eqT(z("2026-10-25T00:30Z"), inst("2026-10-25", 1, 30, LON)) }
    t.case("instantFor Lord Howe 30-min gap 02:15") { eqT(z("2026-10-03T15:30Z"), inst("2026-10-04", 2, 15, LHI)) }
    t.case("instantFor Lord Howe 30-min overlap 01:45 earlier") { eqT(z("2027-04-03T14:45Z"), inst("2027-04-04", 1, 45, LHI)) }
    t.case("instantFor Lord Howe 01:15 before overlap") { eqT(z("2027-04-03T14:15Z"), inst("2027-04-04", 1, 15, LHI)) }
    t.case("instantFor Feb 29 2028") { eqT(z("2028-02-29T15:00Z"), inst("2028-02-29", 7, 0, LA)) }
    t.case("instantFor equals brute-force first reach around all transitions (quarter hours)") {
        var n = 0
        val sets = listOf(
            LA to listOf("2026-10-31", "2026-11-01", "2026-11-02", "2027-03-13", "2027-03-14", "2027-03-15"),
            TPE to listOf("2026-11-01", "2027-03-14"),
            LON to listOf("2026-10-25", "2027-03-28"),
            LHI to listOf("2026-10-04", "2027-04-04"),
        )
        for ((zone, dates) in sets) for (d in dates) for (q in 0 until 96) {
            val h = q / 4
            val m = (q % 4) * 15
            eqT(bruteFirstReach(zone, day(d), h, m), Engine.instantFor(day(d), h, m, zone), "$zone $d $h:$m")
            n++
        }
        yes(n == 12 * 96, "covered $n")
    }
}

fun occurrenceCases(t: Suite) {
    fun every(h: Int, m: Int, days: Int = Days.EVERY_DAY) = Alarm(id = 1, hour = h, minute = m, days = days)
    t.case("nextOccurrence weekdays Fri evening -> Mon") {
        eqT(lt(LA, 2026, 11, 16, 7, 0), Engine.nextOccurrence(every(7, 0, Days.WEEKDAYS), lt(LA, 2026, 11, 13, 20, 0), LA))
    }
    t.case("nextOccurrence is strictly after (equal instant excluded)") {
        eqT(lt(LA, 2026, 11, 11, 7, 0), Engine.nextOccurrence(every(7, 0), lt(LA, 2026, 11, 10, 7, 0), LA))
    }
    t.case("nextOccurrence weekend mask from Monday -> Saturday") {
        eqT(lt(LA, 2026, 11, 14, 9, 30), Engine.nextOccurrence(every(9, 30, Days.WEEKEND), lt(LA, 2026, 11, 9, 8, 0), LA))
    }
    t.case("nextOccurrence one-off no date armed before hh:mm -> today") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = lt(LA, 2026, 11, 10, 6, 0))
        eqT(lt(LA, 2026, 11, 10, 7, 0), Engine.nextOccurrence(a, a.armedAt, LA))
    }
    t.case("nextOccurrence one-off no date armed after hh:mm -> tomorrow") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = lt(LA, 2026, 11, 10, 8, 0))
        eqT(lt(LA, 2026, 11, 11, 7, 0), Engine.nextOccurrence(a, a.armedAt, LA))
    }
    t.case("nextOccurrence one-off no date armed exactly at hh:mm -> tomorrow") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = lt(LA, 2026, 11, 10, 7, 0))
        eqT(lt(LA, 2026, 11, 11, 7, 0), Engine.nextOccurrence(a, a.armedAt, LA))
    }
    t.case("nextOccurrence one-off no date: null once its occurrence is not after") {
        val a = Alarm(id = 1, hour = 7, minute = 0, armedAt = lt(LA, 2026, 11, 10, 6, 0))
        eqT(null, Engine.nextOccurrence(a, lt(LA, 2026, 11, 10, 7, 0), LA))
    }
    t.case("nextOccurrence dated one-off -> that date only") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2026-12-25"))
        eqT(lt(LA, 2026, 12, 25, 7, 0), Engine.nextOccurrence(a, lt(LA, 2026, 11, 10, 12, 0), LA))
        eqT(null, Engine.nextOccurrence(a, lt(LA, 2026, 12, 25, 7, 0), LA))
    }
    t.case("nextOccurrence year end weekly Friday -> 2027-01-01") {
        eqT(lt(LA, 2027, 1, 1, 7, 0), Engine.nextOccurrence(every(7, 0, Days.FRI), lt(LA, 2026, 12, 31, 12, 0), LA))
    }
    t.case("nextOccurrence year end daily 23:59 Dec 31 -> Jan 1") {
        eqT(lt(LA, 2027, 1, 1, 23, 59), Engine.nextOccurrence(every(23, 59), lt(LA, 2026, 12, 31, 23, 59), LA))
    }
    t.case("nextOccurrence Feb 29 2028 (Tuesday mask)") {
        eqT(lt(LA, 2028, 2, 29, 7, 0), Engine.nextOccurrence(every(7, 0, Days.TUE), lt(LA, 2028, 2, 28, 12, 0), LA))
        eqT(lt(LA, 2028, 3, 7, 7, 0), Engine.nextOccurrence(every(7, 0, Days.TUE), lt(LA, 2028, 2, 29, 7, 0), LA))
    }
    t.case("nextOccurrence dated one-off on Feb 29 2028") {
        val a = Alarm(id = 1, hour = 6, minute = 15, date = day("2028-02-29"))
        eqT(lt(LA, 2028, 2, 29, 6, 15), Engine.nextOccurrence(a, lt(LA, 2026, 11, 8, 0, 0), LA))
    }
    t.case("nextOccurrence far-future date 2099-12-31") {
        val a = Alarm(id = 1, hour = 7, minute = 0, date = day("2099-12-31"))
        eqT(lt(LA, 2099, 12, 31, 7, 0), Engine.nextOccurrence(a, lt(LA, 2026, 11, 8, 0, 0), LA))
    }
    t.case("nextOccurrence ignores enabled, skip and pause") {
        val o = lt(LA, 2026, 11, 11, 7, 0)
        val a = every(7, 0).copy(enabled = false, skipOccurrence = o, pausedUntil = day("2026-12-01"))
        eqT(o, Engine.nextOccurrence(a, lt(LA, 2026, 11, 10, 8, 0), LA))
    }
    t.case("nextOccurrence Sunday mask on spring-forward day 02:30 -> 10:00Z") {
        eqT(z("2027-03-14T10:00Z"), Engine.nextOccurrence(every(2, 30, Days.SUN), z("2027-03-13T12:00Z"), LA))
    }
}
