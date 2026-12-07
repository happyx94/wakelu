package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.quickadd.AskKind.AM_PM
import com.lulabs.wakelu.quickadd.AskKind.NOON_MIDNIGHT
import com.lulabs.wakelu.quickadd.AskKind.PAST
import com.lulabs.wakelu.quickadd.FailReason.*

/* Must-work EN examples + core EN time forms. now = N0 = Sun 2026-11-08 10:56 PST unless given. */
fun casesEn1(t: T) {
    val today = d("2026-11-08")
    val tmr = d("2026-11-09")
    t.c("6:45 weekdays", ok(6, 45, Days.WEEKDAYS))
    t.c("6:45 weekdays", ask(AM_PM, dr(6, 45, Days.WEEKDAYS), dr(18, 45, Days.WEEKDAYS)), h24 = false)
    t.b("nap 20", ok(11, 16, date = today, label = "Nap", rel = 20))
    t.b("every 3 hours from 10pm", ok(22, 0, series = hourly(180, 4)))
    t.b("7am tomorrow", ok(7, 0, date = tmr))
    t.c("gym 6:30 mon wed fri", ok(6, 30, Days.MON or Days.WED or Days.FRI, label = "gym"))
    t.c("gym 6:30 mon wed fri", ask(AM_PM, dr(6, 30, Days.MON or Days.WED or Days.FRI, label = "gym"), dr(18, 30, Days.MON or Days.WED or Days.FRI, label = "gym")), h24 = false)
    t.b("every 3 hours from 10pm to 7am", ok(22, 0, series = hourly(180, 3)))
    t.b("in 20 min", ok(11, 16, date = today, rel = 20))
    t.b("noon", ok(12, 0))
    t.c("6:30 then every 10 min 3 times", ok(6, 30, series = rep(10, 3)))
    t.c("6:30 then every 10 min 3 times", ask(AM_PM, dr(6, 30, series = rep(10, 3)), dr(18, 30, series = rep(10, 3))), h24 = false)
    t.b("today 6am", ask(PAST, dr(6, 0, date = tmr)))
    t.b("6am pm", fail(CONFLICT, 4))
    t.b("tomorrow weekdays", fail(CONFLICT, 9))
    t.b("7am 8am", fail(CONFLICT, 4))
    t.b("25:00", fail(BAD_TIME, 0))
    t.b("13pm", fail(BAD_TIME, 0))
    t.b("7:61", fail(BAD_TIME, 0))
    t.b("", fail(EMPTY, -1), )
    t.c("   ", fail(EMPTY, -1), name = "blank3")
    t.c("a".repeat(121), fail(TOO_LONG, 120), name = "121 chars")
    t.c("a".repeat(120), fail(NO_TIME, -1), name = "120 chars no time")
    t.b("gym", fail(NO_TIME, -1))
    t.b("weekdays", fail(NO_TIME, -1))
    t.b("feb 30 7am", fail(BAD_DATE, 0))
    t.b("midnight", ok(0, 0))
    t.c("6:45", ok(6, 45))
    t.c("6:45", ask(AM_PM, dr(6, 45), dr(18, 45)), h24 = false)
    t.b("06:45", ok(6, 45))
    t.b("18:45", ok(18, 45))
    t.b("0645", ok(6, 45))
    t.c("645", ok(6, 45))
    t.c("645", ask(AM_PM, dr(6, 45), dr(18, 45)), h24 = false)
    t.c("12", ok(12, 0))
    t.c("12", ask(NOON_MIDNIGHT, dr(12, 0), dr(0, 0)), h24 = false)
    t.c("half past 6", ok(6, 30))
    t.c("quarter to 7", ok(6, 45))
    t.c("7 o'clock", ask(AM_PM, dr(7, 0), dr(19, 0)), h24 = false)
    t.b("6:45 p.m.", ok(18, 45))
}
