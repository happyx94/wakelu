package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.v10.old020.backup.Backup
import com.lulabs.wakelu.v10.old020.data.ActiveRing
import com.lulabs.wakelu.v10.old020.data.AppSettings
import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.data.StoreJson
import com.lulabs.wakelu.v10.old020.data.TestInfo
import com.lulabs.wakelu.v10.old020.data.TestResult
import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar
import com.lulabs.wakelu.v10.old020.daysoff.Holidays
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup
import com.lulabs.wakelu.v10.old020.engine.Days
import com.lulabs.wakelu.v10.old020.engine.Engine
import com.lulabs.wakelu.v10.old020.engine.Ring
import com.lulabs.wakelu.v10.old020.engine.RingKind
import com.lulabs.wakelu.v10.old020.engine.RingOutcome
import com.lulabs.wakelu.v10.old020.engine.Series

/*
 * Wakelu 1.0 lane U: the 0.2.0 (vc18) store, built ONLY with the 0.2.0 code (test/v10/old020 = verbatim copies of
 * private repo commit c2a5f3bc engine / data / backup / daysoff / widget-prefs files), same recipe as Fix011 (onCreated,
 * DISMISS history, today's edge actions through the 0.2 engine with off = the store's calendar), written with the
 * 0.2.0 StoreJson.encode(d).toString() (schema 2). Everything Fix011 has, plus: days off (US holidays on with extra
 * picks incl. Veterans Day = tomorrow, a CJK-noted vacation range, a range with quote / slash, a workday inside the
 * range), skipDaysOff set AGAINST its default both ways, an HOURLY series ("night feeds", every 3 h x 4 from 22:00)
 * with its one-ring skip (skipRingAt), a wake-up check pending (wakeCheckMin 10, prompt at 08:02), sunrise 15 min,
 * uuids on every alarm and group, createdBy "app:..." / updatedBy "restore", installId and lastZone.
 */
object Fix020 {
    private const val DAY = 86_400_000L
    private const val MIN = 60_000L

    fun uuid(kind: Int, id: Long): String = String.format("%08x-1111-4222-8333-%012x", kind, id)

    val groups = listOf(
        AlarmGroup(10, "Work 工作", enabled = true, collapsed = false, order = 0, uuid = uuid(0x6, 10)),
        AlarmGroup(11, "Weekend trips", enabled = false, collapsed = true, order = 1, uuid = uuid(0x6, 11)),
    )

    val calendar = DaysOffCalendar(
        usHolidays = true,
        holidays = Holidays.DEFAULT_ON + setOf(Holidays.VETERANS, Holidays.THANKSGIVING_FRIDAY, Holidays.CHRISTMAS_EVE),
        ranges = listOf(DayRange(d("2026-12-21"), d("2026-12-31"), "寒假 🎄 vacation"),
            DayRange(d("2027-02-15"), d("2027-02-16"), "Ski / \"trip\"")),
        workdays = setOf(d("2026-12-28")),
    )

    private fun a(id: Long, h: Int, m: Int, days: Int = 0, skip: Boolean? = null, f: (Alarm) -> Alarm = { it }): Alarm {
        val base = Alarm(id, h, m, days = days, uuid = uuid(0xa, id), updatedAt = NOW0 - (50 - id) * DAY)
        // skipDaysOff: the 0.2 default for a new alarm (Mon-Fri-only repeating, not HOURLY) unless set explicitly.
        val x = f(base)
        val dflt = x.days != 0 && (x.days and Days.WEEKEND) == 0 && x.series?.style != Series.HOURLY
        return x.copy(skipDaysOff = skip ?: (dflt && !x.isTest))
    }

    private val defs = listOf(
        a(1, 6, 45, Days.WEEKDAYS, skip = false) { it.copy(label = "Work", groupId = 10, order = 0, wakeCheckMin = 5) },
        a(2, 9, 30, Days.WEEKEND, skip = true) { it.copy(label = "週末 ☀️ brunch 🥞", sound = "content://media/internal/audio/media/42",
            volume = 55, vibrate = false, vibrationPattern = 2, order = 1) },
        a(3, 7, 55, Days.EVERY_DAY) { it.copy(label = "Series + snooze", series = Series(10, 3), snoozeMin = 9, snoozeMax = -1,
            gradualSec = 60, order = 2, sunriseMin = 15) },
        a(4, 5, 15) { it.copy(date = d("2026-12-05"), label = "Dated one-off", order = 3) },
        a(5, 14, 20) { it.copy(label = "Dateless one-off", order = 4) },
        a(6, 5, 50, Days.MON or Days.WED or Days.FRI) { it.copy(label = "Skip next", groupId = 10, order = 5) },
        a(7, 8, 15, Days.WEEKDAYS) { it.copy(label = "Paused", order = 6) },
        a(8, 10, 0, Days.EVERY_DAY) { it.copy(enabled = false, label = "Off", order = 7) },
        a(9, 8, 0, Days.SAT) { it.copy(label = "In off group", groupId = 11, order = 8) },
        a(12, 6, 0, Days.TUE or Days.THU) { it.copy(label = "No snooze", snoozeMin = 0, order = 9) },
        a(13, 23, 59, Days.EVERY_DAY) { it.copy(label = "Quote \" back\\ slash / new\nline", vibrationPattern = 1, order = 10) },
        a(14, 0, 0, Days.EVERY_DAY) { it.copy(label = "", snoozeMax = 10, order = 11) },
        a(15, 2, 30, Days.EVERY_DAY) { it.copy(label = "DST gap", order = 12) },
        a(16, 1, 30, Days.EVERY_DAY) { it.copy(label = "DST overlap", series = Series(30, 2), order = 13) },
        a(17, 7, 0) { it.copy(date = d("2026-11-01"), label = "Missed while off", order = 14) },
        a(18, 12, 0) { it.copy(label = "Test alarm", isTest = true, volume = 40, snoozeMin = 0, order = 0) },
        a(19, 22, 0, Days.EVERY_DAY) { it.copy(label = "Night feeds 🍼", series = Series(180, 4, Series.HOURLY), order = 15) },
        a(20, 6, 30, Days.WEEKDAYS) { it.copy(label = "From another app", createdBy = "app:com.example.sleep",
            updatedBy = "restore", order = 16) },
        a(21, 7, 50, Days.EVERY_DAY) { it.copy(label = "Wake check", wakeCheckMin = 10, order = 17) },
    )

    fun store(): StoreData {
        val z = LA
        var d = StoreData(groups = groups, nextId = 22, daysOff = calendar, installId = "5e1f0000-0000-4000-8000-00000000c0de",
            lastZone = "America/Los_Angeles")
        for ((k, a0) in defs.withIndex()) {
            val created = if (a0.id == 5L) NOW0 - 30 * MIN else NOW0 - (40 - k) * DAY + k * 7 * MIN
            val (a, s) = Engine.onCreated(a0.copy(createdAt = created), created)
            d = d.withAlarm(a).withState(s)
        }
        for (id in d.alarms.map { it.id }) {
            if (id == 17L || id == 18L) continue
            val cut = when (id) { 16L -> la(2026, 11, 10, 1, 0); 19L -> la(2026, 11, 9, 21, 0); else -> la(2026, 11, 10, 5, 0) }
            var guard = 0
            while (guard++ < 2000) {
                val a = d.alarm(id)!!
                val s = d.state(id)
                val r = Engine.pendingRing(a, d.groupOf(a), s, z, d.daysOff) ?: break
                if (r.at > cut) break
                // History rings are dismissed with the wake check already answered (no check left pending).
                val (a2, s2) = Engine.onRingResolved(a.copy(wakeCheckMin = 0), d.groupOf(a), Engine.onRingFired(a, s, r), r,
                    RingOutcome.DISMISS, r.at + MIN, z, d.daysOff)
                d = d.withAlarm(a2.copy(wakeCheckMin = a.wakeCheckMin)).withState(s2)
            }
        }
        fun resolve(id: Long, outcome: RingOutcome, at: Long) {
            val a = d.alarm(id)!!; val s = d.state(id)
            val r = Engine.pendingRing(a, d.groupOf(a), s, z, d.daysOff)!!
            val (a2, s2) = Engine.onRingResolved(a, d.groupOf(a), Engine.onRingFired(a, s, r), r, outcome, at, z, d.daysOff)
            d = d.withAlarm(a2).withState(s2)
        }
        resolve(16, RingOutcome.DISMISS_STOP_SERIES, la(2026, 11, 10, 1, 31))
        resolve(1, RingOutcome.DISMISS, la(2026, 11, 10, 6, 46))
        resolve(3, RingOutcome.SNOOZE, la(2026, 11, 10, 7, 56))
        resolve(21, RingOutcome.DISMISS, la(2026, 11, 10, 7, 52))            // wake check prompt at 08:02
        // Night feeds: last night's 22:00 + 01:00 + 04:00 + 07:00 rang (history cut at 21:00 -> answered here); 10:00 next.
        repeat(4) { resolve(19, RingOutcome.DISMISS, Engine.pendingRing(d.alarm(19)!!, null, d.state(19), z, d.daysOff)!!.at + MIN) }
        run {
            val a = d.alarm(6)!!
            d = d.withAlarm(Engine.skipNext(a, d.groupOf(a), d.state(6), NOW0, z, d.daysOff)!!)
        }
        run {
            val a = d.alarm(19)!!
            d = d.withAlarm(Engine.skipNext(a, null, d.state(19), NOW0, z, d.daysOff)!!)   // HOURLY: one ring (skipRingAt)
        }
        run {
            val a = d.alarm(7)!!
            val (a2, s2) = Engine.pause(a, d.groupOf(a), d.state(7), d("2026-12-24"), NOW0, z, d.daysOff)
            d = d.withAlarm(a2).withState(s2)
        }
        val a1 = d.alarm(1)!!
        val up1 = Engine.pendingRing(a1, d.groupOf(a1), d.state(1), z, d.daysOff)!!
        val r13 = Ring(13, la(2026, 11, 9, 23, 59), la(2026, 11, 9, 23, 59), 0, RingKind.MAIN)
        val r14 = Ring(14, la(2026, 11, 10, 0, 0), la(2026, 11, 10, 0, 0), 0, RingKind.MAIN)
        return d.copy(
            settings = AppSettings(themeMode = 2, upcomingLeadMin = 60, volumeKeys = 1, ringMinutes = 5, defaultSnoozeMin = 7,
                defaultSnoozeMax = 5, defaultVolume = 80, defaultGradualSec = 0,
                defaultSound = "content://settings/system/alarm_alert", defaultVibrate = false, sortMode = 1,
                healthAck = setOf("battery", "exact")),
            test = TestInfo(18, NOW0 + 60_000L, fired = false),
            active = listOf(
                ActiveRing(r13, late = false, firedAt = r13.at + 150, startedAt = r13.at + 900, fallback = false),
                ActiveRing(r14, late = true, firedAt = r14.at + 200_000, startedAt = 0, fallback = true),
            ),
            upcomingHidden = ActiveRing.keyOf(up1),
            lastTest = TestResult(18, NOW0 - DAY, NOW0 - DAY + 1_200, "DISMISS", NOW0 - DAY + 15_000, silent = false),
        )
    }

    fun json(d: StoreData): String = StoreJson.encode(d).toString()
    fun decode(text: String): StoreData = StoreJson.decode(org.json.JSONObject(text))
    fun decodeVersioned(text: String): Pair<StoreData, Int> = StoreJson.decodeVersioned(org.json.JSONObject(text))

    /** The 0.2.0 Settings › Backup & restore file (format version 1): Backup.encode(Backup.fromStore(...), pretty). */
    fun backupV1(d: StoreData): String = Backup.encode(Backup.fromStore(d, NOW0, LA, "0.2.0", 18), pretty = true)
}
