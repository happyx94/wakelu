package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/* External.apply validation: every REJECTED reason. */
object ValidationCases {
    private fun reason(c: ExternalChange, by: String = "user", d: com.lulabs.wakelu.data.StoreData = F.base()) =
        Exec.ap(c, by, d = d).let { if (it.status == ApplyStatus.REJECTED) it.reason else "${it.status}:${it.reason}" }

    private fun add(s: AlarmSpec) = ExternalChange.Add(s, "t:add")
    private fun edit(u: String, p: AlarmPatch) = ExternalChange.Edit(u, p, "t:edit")
    private val S = AlarmSpec(hour = 7, minute = 0, days = Days.WEEKDAYS)
    private val T1 = F.TODAY
    private val TOMORROW = F.TODAY.plusDays(1)

    fun run() {
        val addCases = listOf(
            "hour-24" to S.copy(hour = 24) to "bad:hour",
            "hour-neg" to S.copy(hour = -1) to "bad:hour",
            "minute-60" to S.copy(minute = 60) to "bad:minute",
            "minute-neg" to S.copy(minute = -5) to "bad:minute",
            "days-128" to S.copy(days = 128) to "bad:days",
            "days-neg" to S.copy(days = -1) to "bad:days",
            "date-with-days" to S.copy(date = TOMORROW) to "bad:date",
            "date-year-2101" to S.copy(days = 0, date = LocalDate.of(2101, 1, 1)) to "bad:date",
            "date-year-1999" to S.copy(days = 0, date = LocalDate.of(1999, 1, 1)) to "bad:date",
            "date-yesterday" to S.copy(days = 0, date = T1.minusDays(1)) to "bad:past-date",
            "date-today-earlier" to S.copy(days = 0, hour = 9, date = T1) to "bad:past-date",
            "date-today-now" to S.copy(days = 0, hour = 10, date = T1) to "bad:past-date",
            "label-41" to S.copy(label = "x".repeat(41)) to "bad:label",
            "label-control" to S.copy(label = "a\u0007") to "bad:label",
            "label-newline" to S.copy(label = "a\nb") to "bad:label",
            "label-bidi" to S.copy(label = "a\u202Eb") to "bad:label",
            "label-lone-surrogate" to S.copy(label = "a\uD800") to "bad:label",
            "series-interval-0" to S.copy(series = Series(0, 3)) to "bad:series-interval",
            "series-interval-121" to S.copy(series = Series(121, 3)) to "bad:series-interval",
            "series-count-0" to S.copy(series = Series(5, 0)) to "bad:series-count",
            "series-count-11" to S.copy(series = Series(5, 11)) to "bad:series-count",
            "series-hourly-45" to S.copy(series = Series(45, 3, Series.HOURLY)) to "bad:series-interval",
            "series-hourly-75" to S.copy(series = Series(75, 3, Series.HOURLY)) to "bad:series-interval",
            "series-hourly-count-24" to S.copy(series = Series(60, 24, Series.HOURLY)) to "bad:series-count",
            "series-hourly-span" to S.copy(series = Series(720, 2, Series.HOURLY)) to "bad:series-span",
            "series-style" to S.copy(series = Series(5, 3, 7)) to "bad:series-style",
            "sound-uri" to S.copy(sound = "content://media/1") to "bad:sound",
            "sound-file" to S.copy(sound = "file:///sdcard/x.mp3") to "bad:sound",
            "sound-builtin-upper" to S.copy(sound = "builtin:Chime") to "bad:sound",
            "sound-builtin-empty" to S.copy(sound = "builtin:") to "bad:sound",
            "volume-101" to S.copy(volume = 101) to "bad:volume",
            "volume-neg" to S.copy(volume = -1) to "bad:volume",
            "snoozemin-61" to S.copy(snoozeMin = 61) to "bad:snoozeMin",
            "snoozemax-0" to S.copy(snoozeMax = 0) to "bad:snoozeMax",
            "snoozemax-11" to S.copy(snoozeMax = 11) to "bad:snoozeMax",
            "gradual-601" to S.copy(gradualSec = 601) to "bad:gradualSec",
            "wake-4" to S.copy(wakeCheckMin = 4) to "bad:wakeCheckMin",
            "sunrise-7" to S.copy(sunriseMin = 7) to "bad:sunriseMin",
            "group-bad" to S.copy(groupUuid = "nope") to "bad:groupUuid",
            "group-unknown" to S.copy(groupUuid = F.u(999)) to "unknown-group",
            "uuid-bad" to S.copy(uuid = "1234") to "bad:uuid",
            "uuid-taken" to S.copy(uuid = F.U1) to "bad:uuid-taken",
            "uuid-taken-upper" to S.copy(uuid = F.U1.uppercase()) to "bad:uuid-taken",
            "uuid-taken-group" to S.copy(uuid = F.G1) to "bad:uuid-taken",
        )
        for ((p, want) in addCases) T.eq("ext.reject.add.${p.first}", reason(add(p.second)), want)
        val okAdds = listOf(
            "date-today-later" to S.copy(days = 0, hour = 10, minute = 1, date = T1),
            "label-40" to S.copy(label = "x".repeat(40)),
            "label-trim" to S.copy(label = "  hi  "),
            "label-emoji" to S.copy(label = "\uD83D\uDE00 起床"),
            "series-hourly-ok" to S.copy(series = Series(180, 3, Series.HOURLY)),
            "series-repeat-ok" to S.copy(series = Series(10, 3)),
            "sound-builtin" to S.copy(sound = "builtin:chime"),
            "sound-default" to S.copy(sound = ""),
            "snoozemax-unlimited" to S.copy(snoozeMax = -1),
            "snoozemin-off" to S.copy(snoozeMin = 0),
            "wake-10" to S.copy(wakeCheckMin = 10),
            "sunrise-30" to S.copy(sunriseMin = 30),
            "group-known" to S.copy(groupUuid = F.G1),
            "group-upper" to S.copy(groupUuid = F.G1.uppercase()),
            "uuid-given" to S.copy(uuid = F.u(600)),
            "oneoff-dateless" to S.copy(days = 0),
            "disabled" to S.copy(enabled = false),
        )
        for ((n, s) in okAdds) T.eq("ext.ok.add.$n", reason(add(s)), "APPLIED:")
        T.eq("ext.reject.rid-space", reason(ExternalChange.Add(S, "has space")), "bad:requestId")
        T.eq("ext.reject.rid-65", reason(ExternalChange.Add(S, "a".repeat(65))), "bad:requestId")
        T.test("ext.reject.rid-not-logged") { Exec.ap(ExternalChange.Add(S, "bad rid")).change!!.requestId == "" }
        T.eq("ext.reject.by-bad", reason(add(S), by = "hacker"), "bad:by")
        T.eq("ext.reject.by-agent-empty", reason(add(S), by = "agent:"), "bad:by")
        T.eq("ext.reject.by-agent-space", reason(add(S), by = "agent:a b"), "bad:by")
        T.test("ext.reject.by-sanitized-in-log") { Exec.ap(add(S), by = "x y\n").change!!.by.none { it == ' ' || it == '\n' } }

        // target lookups
        T.eq("ext.reject.edit-bad-uuid", reason(edit("x", AlarmPatch(label = "a"))), "bad:uuid")
        T.eq("ext.reject.edit-unknown", reason(edit(F.u(999), AlarmPatch(label = "a"))), "unknown-alarm")
        val withTest = F.base().withAlarm(Alarm(id = 9, hour = 1, minute = 0, isTest = true, uuid = F.u(9)))
        T.eq("ext.reject.edit-test-invisible", reason(edit(F.u(9), AlarmPatch(label = "a")), d = withTest), "unknown-alarm")
        T.eq("ext.reject.delete-unknown", reason(ExternalChange.Delete(F.u(999))), "unknown-alarm")
        T.eq("ext.reject.enable-bad-uuid", reason(ExternalChange.SetEnabled("", true)), "bad:uuid")
        T.eq("ext.reject.edit-empty", reason(edit(F.U1, AlarmPatch())), "bad:empty-patch")
        val patchCases = listOf(
            "hour" to AlarmPatch(hour = 24) to "bad:hour", "minute" to AlarmPatch(minute = 99) to "bad:minute",
            "days" to AlarmPatch(days = 200) to "bad:days", "label" to AlarmPatch(label = "x".repeat(50)) to "bad:label",
            "series" to AlarmPatch(series = Opt(Series(0, 1))) to "bad:series-interval", "sound" to AlarmPatch(sound = "http://x") to "bad:sound",
            "volume" to AlarmPatch(volume = 300) to "bad:volume", "snoozemin" to AlarmPatch(snoozeMin = -1) to "bad:snoozeMin",
            "snoozemax" to AlarmPatch(snoozeMax = -2) to "bad:snoozeMax", "gradual" to AlarmPatch(gradualSec = -1) to "bad:gradualSec",
            "wake" to AlarmPatch(wakeCheckMin = 1) to "bad:wakeCheckMin", "sunrise" to AlarmPatch(sunriseMin = 60) to "bad:sunriseMin",
            "group-bad" to AlarmPatch(groupUuid = "zz") to "bad:groupUuid", "group-unknown" to AlarmPatch(groupUuid = F.u(998)) to "unknown-group",
            "date-on-repeating" to AlarmPatch(date = Opt(TOMORROW)) to "bad:date",
            "date-year" to AlarmPatch(date = Opt(LocalDate.of(2200, 1, 1))) to "bad:date",
        )
        for ((p, want) in patchCases) T.eq("ext.reject.patch.${p.first}", reason(edit(F.U1, p.second)), want)
        T.eq("ext.reject.patch.oneoff-past", reason(edit(F.U3, AlarmPatch(date = Opt(T1.minusDays(1))))), "bad:past-date")
        T.eq("ext.reject.patch.oneoff-time-past", reason(edit(F.U3, AlarmPatch(date = Opt(T1), hour = 6))), "bad:past-date")
        T.eq("ext.ok.patch.oneoff-to-repeating", reason(edit(F.U3, AlarmPatch(days = Days.MON, date = Opt(null)))), "APPLIED:")
        T.eq("ext.reject.patch.oneoff-days-keep-date", reason(edit(F.U3, AlarmPatch(days = Days.MON))), "bad:date")
        T.eq("ext.reject.skip-disabled", reason(ExternalChange.SkipNext(F.u(4))), "nothing-to-skip")
        val offGroup = F.base().withAlarm(F.alarm(1, 7, 0, days = Days.WEEKDAYS, groupId = 102))
        T.eq("ext.reject.skip-group-off", reason(ExternalChange.SkipNext(F.U1), d = offGroup), "nothing-to-skip")
        T.eq("ext.reject.pause-today", reason(ExternalChange.PauseUntil(F.U1, T1)), "bad:past-date")
        T.eq("ext.reject.pause-past", reason(ExternalChange.PauseUntil(F.U1, T1.minusDays(3))), "bad:past-date")
        T.eq("ext.reject.pause-2101", reason(ExternalChange.PauseUntil(F.U1, LocalDate.of(2101, 1, 1))), "bad:until")

        // days off
        fun r(a: LocalDate, b: LocalDate, n: String = "") = DayRange(a, b, n)
        val cal = F.base().withDaysOff(DaysOffCalendar(ranges = listOf(r(TOMORROW, TOMORROW.plusDays(2), "Trip"))))
        T.eq("ext.reject.daysoff.reversed", reason(ExternalChange.DaysOffAdd(r(TOMORROW, T1))), "bad:range")
        T.eq("ext.reject.daysoff.year", reason(ExternalChange.DaysOffAdd(r(T1, LocalDate.of(2101, 1, 1)))), "bad:range")
        T.eq("ext.reject.daysoff.too-long", reason(ExternalChange.DaysOffAdd(r(T1, T1.plusDays(366)))), "bad:range-too-long")
        T.eq("ext.ok.daysoff.366", reason(ExternalChange.DaysOffAdd(r(T1, T1.plusDays(365)))), "APPLIED:")
        T.eq("ext.reject.daysoff.note", reason(ExternalChange.DaysOffAdd(r(T1, T1, "n".repeat(41)))), "bad:note")
        T.eq("ext.reject.daysoff.note-control", reason(ExternalChange.DaysOffAdd(r(T1, T1, "a\u0000"))), "bad:note")
        T.eq("ext.reject.daysoff.past", reason(ExternalChange.DaysOffAdd(r(T1.minusDays(5), T1.minusDays(1)))), "bad:past-date")
        T.eq("ext.ok.daysoff.ends-today", reason(ExternalChange.DaysOffAdd(r(T1.minusDays(5), T1))), "APPLIED:")
        T.eq("ext.reject.daysoff.exists", reason(ExternalChange.DaysOffAdd(r(TOMORROW, TOMORROW.plusDays(2))), d = cal), "bad:range-exists")
        T.eq("ext.reject.daysoff.remove-unknown", reason(ExternalChange.DaysOffRemove(r(T1, T1)), d = cal), "unknown-range")
        T.eq("ext.reject.daysoff.remove-reversed", reason(ExternalChange.DaysOffRemove(r(TOMORROW, T1)), d = cal), "bad:range")
        T.eq("ext.ok.daysoff.remove", reason(ExternalChange.DaysOffRemove(r(TOMORROW, TOMORROW.plusDays(2))), d = cal), "APPLIED:")
        T.test("ext.reject.logged-with-status") { Exec.ap(add(S.copy(hour = 99))).change!!.let { it.status == ApplyStatus.REJECTED && it.note == "bad:hour" && it.requestId == "t:add" } }
        T.test("ext.reject.no-op") { Exec.ap(add(S.copy(hour = 99))).op == null }
    }
}
