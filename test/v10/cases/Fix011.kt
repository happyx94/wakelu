package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.v10.old011.data.ActiveRing
import com.lulabs.wakelu.v10.old011.data.AppSettings
import com.lulabs.wakelu.v10.old011.data.StoreData
import com.lulabs.wakelu.v10.old011.data.StoreJson
import com.lulabs.wakelu.v10.old011.data.TestInfo
import com.lulabs.wakelu.v10.old011.data.TestResult
import com.lulabs.wakelu.v10.old011.engine.Alarm
import com.lulabs.wakelu.v10.old011.engine.AlarmGroup
import com.lulabs.wakelu.v10.old011.engine.AlarmState
import com.lulabs.wakelu.v10.old011.engine.Days
import com.lulabs.wakelu.v10.old011.engine.Engine
import com.lulabs.wakelu.v10.old011.engine.RingOutcome
import com.lulabs.wakelu.v10.old011.engine.Series
import com.lulabs.wakelu.v10.old011.widget.WidgetKind
import com.lulabs.wakelu.v10.old011.widget.WidgetOptions
import com.lulabs.wakelu.v10.old011.widget.WidgetPrefs

/*
 * Wakelu 1.0 lane U: the 0.1.1 (vc11) store, built ONLY with the 0.1.1 code (test/v10/old011 = verbatim copies of
 * the shipped engine / data / widget-prefs files) the way the 0.1.1 app builds it: every alarm saved through
 * Engine.onCreated, every past ring answered through Engine.onRingResolved (DISMISS, a minute after it rang), then
 * the edge actions of the day (snooze, stop series, skip next, pause) through the 0.1.1 engine, and written with the
 * 0.1.1 StoreJson.encode(d).toString() — the exact bytes Store.persist writes to wakelu-store.json.
 * Alarm kinds: weekdays, weekend (CJK + emoji label, custom tone / volume / vibration), daily with a series and a
 * pending snooze (unlimited snoozes, gradual volume), dated one-off, dateless one-off, skip-next, paused, off, in an
 * OFF group, snooze off, a label with quote / backslash / slash / newline, 00:00, 23:59, 02:30 (US DST gap) and 01:30
 * with a series and a stopped series (US DST overlap), an enabled dated one-off whose ring never fired (phone off),
 * and the Test alarm (pending TestInfo + a last result). Two active rings, upcomingHidden, non-default settings.
 */
object Fix011 {
    private const val DAY = 86_400_000L
    private const val MIN = 60_000L

    val groups = listOf(
        AlarmGroup(10, "Work 工作", enabled = true, collapsed = false, order = 0),
        AlarmGroup(11, "Weekend trips", enabled = false, collapsed = true, order = 1),
    )

    private val defs = listOf(
        Alarm(1, 6, 45, days = Days.WEEKDAYS, label = "Work", groupId = 10, order = 0),
        Alarm(2, 9, 30, days = Days.WEEKEND, label = "週末 ☀️ brunch 🥞", sound = "content://media/internal/audio/media/42",
            volume = 55, vibrate = false, vibrationPattern = 2, order = 1),
        Alarm(3, 7, 55, days = Days.EVERY_DAY, label = "Series + snooze", series = Series(10, 3), snoozeMin = 9,
            snoozeMax = -1, gradualSec = 60, order = 2),
        Alarm(4, 5, 15, date = d("2026-12-05"), label = "Dated one-off", order = 3),
        Alarm(5, 14, 20, label = "Dateless one-off", order = 4),
        Alarm(6, 5, 50, days = Days.MON or Days.WED or Days.FRI, label = "Skip next", groupId = 10, order = 5),
        Alarm(7, 8, 15, days = Days.WEEKDAYS, label = "Paused", order = 6),
        Alarm(8, 10, 0, days = Days.EVERY_DAY, enabled = false, label = "Off", order = 7),
        Alarm(9, 8, 0, days = Days.SAT, label = "In off group", groupId = 11, order = 8),
        Alarm(12, 6, 0, days = Days.TUE or Days.THU, label = "No snooze", snoozeMin = 0, order = 9),
        Alarm(13, 23, 59, days = Days.EVERY_DAY, label = "Quote \" back\\ slash / new\nline", vibrationPattern = 1, order = 10),
        Alarm(14, 0, 0, days = Days.EVERY_DAY, label = "", snoozeMax = 10, order = 11),
        Alarm(15, 2, 30, days = Days.EVERY_DAY, label = "DST gap", order = 12),
        Alarm(16, 1, 30, days = Days.EVERY_DAY, label = "DST overlap", series = Series(30, 2), order = 13),
        Alarm(17, 7, 0, date = d("2026-11-01"), label = "Missed while off", order = 14),
        Alarm(18, 12, 0, label = "Test alarm", isTest = true, volume = 40, snoozeMin = 0, gradualSec = 0, order = 0),
    )

    fun store(): StoreData {
        val z = LA
        var d = StoreData(groups = groups, nextId = 19)
        // Saved over the last weeks (alarm 5 this morning, so its dateless ring is today's 14:20).
        for ((k, a0) in defs.withIndex()) {
            val created = if (a0.id == 5L) NOW0 - 30 * MIN else NOW0 - (40 - k) * DAY + k * 7 * MIN
            val (a, s) = Engine.onCreated(a0.copy(createdAt = created), created)
            d = d.withAlarm(a).withState(s)
        }
        // History: every ring up to 05:00 today (alarm 16: 01:00) answered with DISMISS a minute later (alarm 17: the
        // phone was off, it never fired).
        for (id in d.alarms.map { it.id }) {
            if (id == 17L || id == 18L) continue
            var guard = 0
            while (guard++ < 2000) {
                val a = d.alarm(id)!!
                val s = d.state(id)
                val r = Engine.pendingRing(a, d.groupOf(a), s, z) ?: break
                if (r.at > (if (id == 16L) la(2026, 11, 10, 1, 0) else la(2026, 11, 10, 5, 0))) break
                val (a2, s2) = Engine.onRingResolved(a, d.groupOf(a), Engine.onRingFired(a, s, r), r, RingOutcome.DISMISS, r.at + MIN, z)
                d = d.withAlarm(a2).withState(s2)
            }
        }
        // Today: 06:45 (alarm 1) dismissed, 07:55 (alarm 3) snoozed at 07:56 -> 08:05, alarm 16's 01:30 series
        // stopped, alarm 6 "skip next", alarm 7 paused until Dec 24.
        fun resolve(id: Long, outcome: RingOutcome, at: Long) {
            val a = d.alarm(id)!!; val s = d.state(id)
            val r = Engine.pendingRing(a, d.groupOf(a), s, z)!!
            val (a2, s2) = Engine.onRingResolved(a, d.groupOf(a), Engine.onRingFired(a, s, r), r, outcome, at, z)
            d = d.withAlarm(a2).withState(s2)
        }
        resolve(16, RingOutcome.DISMISS_STOP_SERIES, la(2026, 11, 10, 1, 31))
        resolve(1, RingOutcome.DISMISS, la(2026, 11, 10, 6, 46))
        resolve(3, RingOutcome.SNOOZE, la(2026, 11, 10, 7, 56))
        run {
            val a = d.alarm(6)!!
            d = d.withAlarm(Engine.skipNext(a, d.groupOf(a), d.state(6), NOW0, z)!!).withState(Engine.onResumed(d.state(6), NOW0))
        }
        run {
            val (a, s) = Engine.pause(d.alarm(7)!!, d.state(7), d("2026-12-24"), NOW0)
            d = d.withAlarm(a).withState(s)
        }
        val a1 = d.alarm(1)!!
        val up1 = Engine.pendingRing(a1, d.groupOf(a1), d.state(1), z)!!
        val r13 = com.lulabs.wakelu.v10.old011.engine.Ring(13, la(2026, 11, 9, 23, 59), la(2026, 11, 9, 23, 59), 0,
            com.lulabs.wakelu.v10.old011.engine.RingKind.MAIN)
        val r14 = com.lulabs.wakelu.v10.old011.engine.Ring(14, la(2026, 11, 10, 0, 0), la(2026, 11, 10, 0, 0), 0,
            com.lulabs.wakelu.v10.old011.engine.RingKind.MAIN)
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

    /** The bytes 0.1.1's Store.persist writes (StoreJson.encode(d).toString(), UTF-8). */
    fun json(d: StoreData): String = StoreJson.encode(d).toString()

    /** 0.1.1 decode of its own file (the reference for "what the old app would have read"). */
    fun decode(text: String): StoreData = StoreJson.decode(org.json.JSONObject(text))

    // ---------------------------------------------------------------- widget prefs written by 0.1.1's WidgetPrefs

    /** 0.1.1 widget settings: widget 41 (Alarms: 35 % see-through, wallpaper colors, only-on, white text), 42 (Next:
     *  light), 43 (Clock: never configured -> no keys at all), the R2-M2 "switched off from a widget" bookkeeping and
     *  the API 35 preview key. Returns the shared_prefs XML 0.1.1 leaves in device-protected storage. */
    fun widgets(): String {
        val ctx = FakeCtx()
        WidgetPrefs.put(ctx, 41, WidgetOptions(transparency = 35, colorMode = 3, showAll = false))
        WidgetPrefs.putTextColor(ctx, 41, 1)
        WidgetPrefs.put(ctx, 42, WidgetOptions(transparency = 0, colorMode = 1, showAll = true))
        WidgetPrefs.putTextColor(ctx, 42, 2)
        val since = la(2026, 11, 10, 0, 0)
        WidgetPrefs.markOff(ctx, 8, off = true, ringAt = 0L, now = NOW0 - 3_600_000L, since = since)
        WidgetPrefs.markOff(ctx, 1, off = true, ringAt = la(2026, 11, 11, 6, 45), now = NOW0 - 1_800_000L, since = since)
        WidgetPrefs.markGroupOff(ctx, 10, off = true, now = NOW0 - 600_000L, since = since)
        WidgetPrefs.markGroupMembers(ctx, off = true, rings = linkedMapOf(1L to la(2026, 11, 11, 6, 45), 6L to la(2026, 11, 13, 5, 50)),
            memberIds = listOf(1L, 6L), now = NOW0 - 600_000L, since = since)
        WidgetPrefs.setPreviewKey(ctx, WidgetKind.ALARMS, "11|en-US")
        WidgetPrefs.setPreviewKey(ctx, WidgetKind.NEXT, "11|zh-TW")
        T.check("0.1.1 WidgetPrefs never reads credential-encrypted prefs", ctx.ceReads == 0)
        return ctx.files["widgets"]!!.toXml()
    }
}
