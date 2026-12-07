package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.ChangeSource
import com.lulabs.wakelu.clocks.world.TransitionKind
import com.lulabs.wakelu.clocks.world.WorldMath
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * WorldMath table cases. Every expected value was derived independently with Python zoneinfo on IANA tzdata 2026e
 * (same version as the boxes' JDK 17.0.21 tzdb.dat), not with java.time.
 */
object MathCases {
    private fun u(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0, ms: Int = 0): Long = W.u(y, mo, d, h, mi, s, ms)

    fun run() {
        val z = W::z
        val jan = u(2026, 1, 15, 12)
        val jul = u(2026, 7, 15, 12)

        // ---- offsetVsHomeMin (half-hour / 45-minute zones, DST both sides) ----
        val off = listOf(
            Triple("Asia/Kolkata", "America/Los_Angeles", jan) to 810,
            Triple("Asia/Kolkata", "America/Los_Angeles", jul) to 750,
            Triple("Asia/Kathmandu", "UTC", jan) to 345,
            Triple("Asia/Kathmandu", "Asia/Kolkata", jan) to 15,
            Triple("Australia/Lord_Howe", "UTC", jan) to 660,
            Triple("Australia/Lord_Howe", "UTC", jul) to 630,
            Triple("Pacific/Chatham", "UTC", jan) to 825,
            Triple("Pacific/Chatham", "UTC", jul) to 765,
            Triple("Asia/Taipei", "America/Los_Angeles", jan) to 960,
            Triple("Asia/Taipei", "America/Los_Angeles", jul) to 900,
            Triple("America/Los_Angeles", "Asia/Taipei", jan) to -960,
            Triple("America/Los_Angeles", "Asia/Taipei", jul) to -900,
            Triple("America/St_Johns", "UTC", jan) to -210,
            Triple("America/St_Johns", "UTC", jul) to -150,
            Triple("Pacific/Kiritimati", "Pacific/Pago_Pago", jan) to 1500,
            Triple("Pacific/Pago_Pago", "Pacific/Kiritimati", jan) to -1500,
            Triple("Asia/Tehran", "UTC", jul) to 210,
            Triple("Australia/Eucla", "UTC", jan) to 525,
            Triple("America/Caracas", "UTC", jan) to -240,
            Triple("Asia/Pyongyang", "Asia/Seoul", jan) to 0,
            Triple("Australia/Adelaide", "UTC", jan) to 630,
            Triple("Australia/Adelaide", "UTC", jul) to 570,
            Triple("Europe/London", "America/Los_Angeles", jan) to 480,
            Triple("Europe/London", "America/Los_Angeles", jul) to 480,
            Triple("Europe/London", "America/Los_Angeles", u(2026, 3, 15, 12)) to 420,
            Triple("Europe/London", "America/New_York", u(2026, 10, 28, 12)) to 240,
            Triple("Europe/London", "America/New_York", u(2026, 11, 2, 12)) to 300,
            Triple("UTC", "UTC", jan) to 0,
            Triple("Asia/Taipei", "Asia/Taipei", jul) to 0,
            Triple("Pacific/Honolulu", "America/Los_Angeles", jan) to -120,
            Triple("Pacific/Honolulu", "America/Los_Angeles", jul) to -180,
        )
        for ((t, exp) in off) T.eq("math.offset ${t.first}~${t.second}@${t.third}", WorldMath.offsetVsHomeMin(z(t.first), z(t.second), t.third), exp)

        // ---- dayDelta (date line, ±2 exists only when |offset difference| > 24 h) ----
        val n9 = u(2026, 11, 9, 22)
        T.eq("math.day taipei-la evening", WorldMath.dayDelta(W.TPE, W.LA, n9), 1)
        T.eq("math.day la-taipei evening", WorldMath.dayDelta(W.LA, W.TPE, n9), -1)
        T.eq("math.day taipei-la morning", WorldMath.dayDelta(W.TPE, W.LA, u(2026, 11, 9, 10)), 0)
        T.eq("math.day kiritimati-pagopago +2", WorldMath.dayDelta(z("Pacific/Kiritimati"), z("Pacific/Pago_Pago"), u(2026, 1, 10, 10, 30)), 2)
        T.eq("math.day pagopago-kiritimati -2", WorldMath.dayDelta(z("Pacific/Pago_Pago"), z("Pacific/Kiritimati"), u(2026, 1, 10, 10, 30)), -2)
        T.eq("math.day kiritimati-pagopago +1", WorldMath.dayDelta(z("Pacific/Kiritimati"), z("Pacific/Pago_Pago"), u(2026, 1, 10, 9, 30)), 1)
        T.eq("math.day kiritimati-honolulu 24h", WorldMath.dayDelta(z("Pacific/Kiritimati"), z("Pacific/Honolulu"), u(2026, 1, 10, 10, 30)), 1)
        T.eq("math.day utc-utc", WorldMath.dayDelta(W.UTC, W.UTC, n9), 0)
        T.eq("math.day negative epoch", WorldMath.dayDelta(W.TPE, W.UTC, u(1969, 12, 31, 23)), 1)
        T.eq("math.day negative epoch same", WorldMath.dayDelta(W.TPE, W.UTC, u(1969, 12, 31, 12)), 0)
        T.eq("math.day kathmandu midnight edge", WorldMath.dayDelta(z("Asia/Kathmandu"), W.UTC, u(2026, 1, 1, 18, 14)), 0)
        T.eq("math.day kathmandu midnight edge+1", WorldMath.dayDelta(z("Asia/Kathmandu"), W.UTC, u(2026, 1, 1, 18, 15)), 1)

        // ---- localDateTime ----
        T.eq("math.ldt kathmandu", WorldMath.localDateTime(z("Asia/Kathmandu"), u(2026, 1, 1)), LocalDateTime.of(2026, 1, 1, 5, 45))
        T.eq("math.ldt chatham", WorldMath.localDateTime(z("Pacific/Chatham"), u(2026, 1, 1)), LocalDateTime.of(2026, 1, 1, 13, 45))
        T.eq("math.ldt lordhowe winter", WorldMath.localDateTime(z("Australia/Lord_Howe"), u(2026, 7, 1)), LocalDateTime.of(2026, 7, 1, 10, 30))
        T.eq("math.ldt pagopago", WorldMath.localDateTime(z("Pacific/Pago_Pago"), u(2026, 1, 10, 10, 30)), LocalDateTime.of(2026, 1, 9, 23, 30))
        T.eq("math.ldt kiritimati", WorldMath.localDateTime(z("Pacific/Kiritimati"), u(2026, 1, 10, 10, 30)), LocalDateTime.of(2026, 1, 11, 0, 30))

        // ---- nextTransition (instant, before, after, kind, local date after) ----
        data class X(val zone: String, val from: Long, val at: Long, val before: Int, val after: Int, val kind: TransitionKind?, val date: LocalDate)
        val xs = listOf(
            X("America/Los_Angeles", u(2026, 3, 1), u(2026, 3, 8, 10), -28800, -25200, TransitionKind.DST_START, LocalDate.of(2026, 3, 8)),
            X("America/Los_Angeles", u(2026, 10, 1), u(2026, 11, 1, 9), -25200, -28800, TransitionKind.DST_END, LocalDate.of(2026, 11, 1)),
            X("Europe/London", u(2026, 3, 1), u(2026, 3, 29, 1), 0, 3600, TransitionKind.DST_START, LocalDate.of(2026, 3, 29)),
            X("Europe/London", u(2026, 10, 1), u(2026, 10, 25, 1), 3600, 0, TransitionKind.DST_END, LocalDate.of(2026, 10, 25)),
            X("Australia/Sydney", u(2026, 3, 10), u(2026, 4, 4, 16), 39600, 36000, TransitionKind.DST_END, LocalDate.of(2026, 4, 5)),
            X("Australia/Sydney", u(2026, 9, 10), u(2026, 10, 3, 16), 36000, 39600, TransitionKind.DST_START, LocalDate.of(2026, 10, 4)),
            X("America/Santiago", u(2026, 3, 10), u(2026, 4, 5, 3), -10800, -14400, TransitionKind.DST_END, LocalDate.of(2026, 4, 4)),
            X("America/Santiago", u(2026, 8, 10), u(2026, 9, 6, 4), -14400, -10800, TransitionKind.DST_START, LocalDate.of(2026, 9, 6)),
            X("Australia/Lord_Howe", u(2026, 3, 10), u(2026, 4, 4, 15), 39600, 37800, TransitionKind.DST_END, LocalDate.of(2026, 4, 5)),
            X("Australia/Lord_Howe", u(2026, 9, 10), u(2026, 10, 3, 15, 30), 37800, 39600, TransitionKind.DST_START, LocalDate.of(2026, 10, 4)),
            X("Pacific/Chatham", u(2026, 3, 10), u(2026, 4, 4, 14), 49500, 45900, TransitionKind.DST_END, LocalDate.of(2026, 4, 5)),
            X("Pacific/Chatham", u(2026, 9, 1), u(2026, 9, 26, 14), 45900, 49500, TransitionKind.DST_START, LocalDate.of(2026, 9, 27)),
            X("Pacific/Apia", u(2011, 12, 1), u(2011, 12, 30, 10), -36000, 50400, TransitionKind.OFFSET_CHANGE, LocalDate.of(2011, 12, 31)),
            X("Africa/Casablanca", u(2026, 2, 1), u(2026, 2, 15, 2), 3600, 0, null, LocalDate.of(2026, 2, 15)),
            X("Africa/Casablanca", u(2026, 3, 1), u(2026, 3, 22, 2), 0, 3600, null, LocalDate.of(2026, 3, 22)),
            X("America/New_York", u(2026, 10, 1), u(2026, 11, 1, 6), -14400, -18000, TransitionKind.DST_END, LocalDate.of(2026, 11, 1)),
            X("America/New_York", u(2026, 3, 1), u(2026, 3, 8, 7), -18000, -14400, TransitionKind.DST_START, LocalDate.of(2026, 3, 8)),
            X("Pacific/Auckland", u(2026, 3, 10), u(2026, 4, 4, 14), 46800, 43200, TransitionKind.DST_END, LocalDate.of(2026, 4, 5)),
            X("Pacific/Auckland", u(2026, 9, 1), u(2026, 9, 26, 14), 43200, 46800, TransitionKind.DST_START, LocalDate.of(2026, 9, 27)),
            X("Europe/Dublin", u(2026, 3, 1), u(2026, 3, 29, 1), 0, 3600, null, LocalDate.of(2026, 3, 29)),
            X("America/St_Johns", u(2026, 3, 1), u(2026, 3, 8, 5, 30), -12600, -9000, TransitionKind.DST_START, LocalDate.of(2026, 3, 8)),
        )
        for (x in xs) {
            val tag = "${x.zone}@${x.from}"
            val tr = WorldMath.nextTransition(z(x.zone), x.from)
            T.check("math.next at $tag", tr != null && tr.atEpochMs == x.at) { "got $tr expected at ${x.at}" }
            T.check("math.next offsets $tag", tr != null && tr.offsetBeforeSec == x.before && tr.offsetAfterSec == x.after) { "got $tr" }
            if (x.kind != null) T.check("math.next kind $tag", tr != null && tr.kind == x.kind) { "got ${tr?.kind} expected ${x.kind}" }
            T.check("math.next date $tag", tr != null && tr.localDateAfter == x.date) { "got ${tr?.localDateAfter} expected ${x.date}" }
        }
        val laNov = WorldMath.nextTransition(W.LA, u(2026, 10, 1))
        T.eq("math.next la nov delta", laNov?.deltaSec, -3600)
        T.eq("math.next la nov ldt after", laNov?.localDateTimeAfter, LocalDateTime.of(2026, 11, 1, 1, 0))
        T.eq("math.next la nov ldt before", laNov?.localDateTimeBefore, LocalDateTime.of(2026, 11, 1, 2, 0))
        val lh = WorldMath.nextTransition(z("Australia/Lord_Howe"), u(2026, 9, 10))
        T.eq("math.next lordhowe 30min delta", lh?.deltaSec, 1800)
        T.eq("math.next lordhowe ldt after", lh?.localDateTimeAfter, LocalDateTime.of(2026, 10, 4, 2, 30))

        val mar8 = u(2026, 3, 8, 10)
        T.eq("math.next none in window la nov9", WorldMath.nextTransition(W.LA, u(2026, 11, 9)), null)
        T.eq("math.next la nov9 200d", WorldMath.nextTransition(W.LA, u(2026, 11, 9), 200)?.atEpochMs, u(2027, 3, 14, 10))
        T.eq("math.next strictly after (at instant)", WorldMath.nextTransition(W.LA, mar8), null)
        T.eq("math.next strictly after 300d", WorldMath.nextTransition(W.LA, mar8, 300)?.atEpochMs, u(2026, 11, 1, 9))
        T.eq("math.next 1ms before", WorldMath.nextTransition(W.LA, mar8 - 1)?.atEpochMs, mar8)
        T.eq("math.next window end inclusive", WorldMath.nextTransition(W.LA, mar8 - 60 * W.DAY)?.atEpochMs, mar8)
        T.eq("math.next window end exclusive", WorldMath.nextTransition(W.LA, mar8 - 60 * W.DAY - 1), null)
        T.eq("math.next negative window", WorldMath.nextTransition(W.LA, mar8 - 1, -5), null)
        T.eq("math.next zero window", WorldMath.nextTransition(W.LA, mar8 - 1, 0), null)
        T.eq("math.next taipei none", WorldMath.nextTransition(W.TPE, u(2026, 1, 1), 3650), null)
        T.eq("math.next utc none", WorldMath.nextTransition(W.UTC, u(2026, 1, 1), 3650), null)
        T.eq("math.next fixed offset none", WorldMath.nextTransition(ZoneOffset.ofHours(5), u(2026, 1, 1), 3650), null)
        T.eq("math.next tehran none since 2022", WorldMath.nextTransition(z("Asia/Tehran"), u(2026, 3, 1)), null)
        T.eq("math.next saopaulo none", WorldMath.nextTransition(z("America/Sao_Paulo"), u(2026, 10, 1)), null)
        T.eq("math.next huge window no overflow", WorldMath.nextTransition(W.LA, u(2026, 10, 1), Int.MAX_VALUE)?.atEpochMs, u(2026, 11, 1, 9))
        val laYear = WorldMath.transitionsWithin(W.LA, u(2026, 1, 1), 365)
        T.eq("math.within la 2026", laYear.map { it.atEpochMs }, listOf(mar8, u(2026, 11, 1, 9)))
        T.eq("math.within la kinds", laYear.map { it.kind }, listOf(TransitionKind.DST_START, TransitionKind.DST_END))
        T.eq("math.within taipei", WorldMath.transitionsWithin(W.TPE, u(2026, 1, 1), 365).size, 0)
        T.eq("math.isDst la jul", WorldMath.isDst(W.LA, jul), true)
        T.eq("math.isDst la jan", WorldMath.isDst(W.LA, jan), false)
        T.eq("math.std la jul", WorldMath.standardOffsetSec(W.LA, jul), -28800)
        T.eq("math.offsetSec la jul", WorldMath.offsetSec(W.LA, jul), -25200)

        // ---- homeChangesToo ----
        val lon = z("Europe/London")
        val o1 = WorldMath.homeChangesToo(lon, W.LA, u(2026, 3, 1))
        T.eq("math.outlook home first: home at", o1.home?.atEpochMs, mar8)
        T.eq("math.outlook home first: city at", o1.city?.atEpochMs, u(2026, 3, 29, 1))
        T.eq("math.outlook home first: change", Triple(o1.changeAtEpochMs, o1.offsetVsHomeAfterMin, o1.changedBy), Triple(mar8, 420, ChangeSource.HOME))
        val o2 = WorldMath.homeChangesToo(lon, W.LA, u(2026, 3, 20))
        T.eq("math.outlook city only: home", o2.home, null)
        T.eq("math.outlook city only: change", Triple(o2.changeAtEpochMs, o2.offsetVsHomeAfterMin, o2.changedBy), Triple(u(2026, 3, 29, 1), 480, ChangeSource.CITY))
        val o3 = WorldMath.homeChangesToo(z("America/New_York"), W.LA, u(2026, 3, 1))
        T.eq("math.outlook ny before la: home hidden", o3.home, null)
        T.eq("math.outlook ny before la: change", Triple(o3.changeAtEpochMs, o3.offsetVsHomeAfterMin, o3.changedBy), Triple(u(2026, 3, 8, 7), 240, ChangeSource.CITY))
        val o4 = WorldMath.homeChangesToo(W.TPE, W.LA, u(2026, 10, 15))
        T.eq("math.outlook taipei home la", Triple(o4.city, o4.home?.atEpochMs, o4.changeAtEpochMs), Triple(null, u(2026, 11, 1, 9), u(2026, 11, 1, 9)))
        T.eq("math.outlook taipei home la after", Pair(o4.offsetVsHomeAfterMin, o4.changedBy), Pair(960, ChangeSource.HOME))
        val o5 = WorldMath.homeChangesToo(W.TPE, W.TPE, u(2026, 10, 15))
        T.eq("math.outlook taipei taipei nothing", listOf(o5.city, o5.home, o5.changeAtEpochMs, o5.offsetVsHomeAfterMin, o5.changedBy), listOf<Any?>(null, null, null, null, null))
        val o6 = WorldMath.homeChangesToo(W.LA, W.LA, u(2026, 10, 15))
        T.eq("math.outlook la la cancels", Triple(o6.city?.atEpochMs, o6.home?.atEpochMs, o6.changeAtEpochMs), Triple(u(2026, 11, 1, 9), u(2026, 11, 1, 9), null))
        val o7 = WorldMath.homeChangesToo(z("Europe/Paris"), lon, u(2026, 3, 1))
        T.eq("math.outlook paris london same instant", Triple(o7.city != null, o7.home != null, o7.changeAtEpochMs), Triple(true, true, null))
        val o8 = WorldMath.homeChangesToo(z("Australia/Sydney"), W.LA, u(2026, 3, 1))
        T.eq("math.outlook sydney la", Triple(o8.changeAtEpochMs, o8.offsetVsHomeAfterMin, o8.changedBy), Triple(mar8, 1080, ChangeSource.HOME))
        T.eq("math.outlook sydney la city", o8.city?.atEpochMs, u(2026, 4, 4, 16))

        // ---- splitOffset / row ----
        T.eq("math.split -570", WorldMath.splitOffset(-570), Triple(-1, 9, 30))
        T.eq("math.split 345", WorldMath.splitOffset(345), Triple(1, 5, 45))
        T.eq("math.split 0", WorldMath.splitOffset(0), Triple(0, 0, 0))
        T.eq("math.split 60", WorldMath.splitOffset(60), Triple(1, 1, 0))
        T.eq("math.split -30", WorldMath.splitOffset(-30), Triple(-1, 0, 30))
        val row = WorldMath.row(lon, W.LA, u(2026, 3, 1))
        T.eq("math.row fields", Triple(row.localDateTime, row.offsetVsHomeMin, row.dayDelta), Triple(LocalDateTime.of(2026, 3, 1, 0, 0), 480, 1))
        T.eq("math.row outlook", row.outlook, o1)
    }
}
