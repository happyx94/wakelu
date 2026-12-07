package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Series
import java.util.Random

/* Seeded random stores (valid definitions) for the round-trip property and the fuzzers. */
class RandStore(seed: Long) {
    val r = Random(seed)
    private var uuidN = seed * 1000 + 1
    private fun <X> pick(vararg xs: X): X = xs[r.nextInt(xs.size)]
    fun chance(p: Double) = r.nextDouble() < p
    fun uuid(): String = F.u((uuidN++) and 0xFFFFFFFFFFFFL)

    private val LABELS = arrayOf("", "Work", "Gym 🏋", "起床", "Feed \"baby\"", "a\\b", "x".repeat(40), "Tab", "Ünïcødé", "  ", "\uD83D\uDE00\uD83D\uDE00")
    private val SOUNDS = arrayOf("", "builtin:chime", "builtin:pulse", "content://media/external/audio/media/17", "android.resource://com.lulabs.wakelu/raw/wakelu")
    private val BYS = arrayOf("user", "user", "agent:alpha", "agent:beta", "app:com.example.clock", "deeplink", "restore")

    fun series(): Series? = when (r.nextInt(4)) {
        0 -> Series(1 + r.nextInt(120), 1 + r.nextInt(10), Series.REPEAT)
        1 -> { val iv = 60 + 30 * r.nextInt(23); Series(iv, 1 + r.nextInt(minOf(23, 1439 / iv)), Series.HOURLY) }
        else -> null
    }

    fun alarm(id: Long, groups: List<AlarmGroup>): Alarm {
        val oneOff = chance(0.4)
        val days = if (oneOff) 0 else 1 + r.nextInt(127)
        return Alarm(
            id = id, hour = r.nextInt(24), minute = r.nextInt(60), days = days,
            date = if (oneOff && chance(0.6)) F.TODAY.plusDays((r.nextInt(40) - 5).toLong()) else null,
            enabled = chance(0.75), label = LABELS[r.nextInt(LABELS.size)].trim(),
            groupId = if (groups.isNotEmpty() && chance(0.5)) groups[r.nextInt(groups.size)].id else 0,
            armedAt = F.NOW - r.nextInt(5 * 24 * 60).toLong() * 60_000,
            pausedUntil = if (chance(0.15)) F.TODAY.plusDays((r.nextInt(20) - 3).toLong()) else null,
            series = series(), sound = SOUNDS[r.nextInt(SOUNDS.size)], volume = r.nextInt(101), vibrate = chance(0.7),
            vibrationPattern = r.nextInt(4), snoozeMin = pick(0, 5, 10, 15, 30), snoozeMax = pick(-1, 1, 3, 5, 10),
            gradualSec = pick(0, 30, 60, 300, 600), order = r.nextInt(50), createdAt = F.NOW - r.nextInt(1_000_000),
            isTest = chance(0.08), skipDaysOff = chance(0.4), wakeCheckMin = pick(0, 0, 3, 5, 10),
            sunriseMin = pick(0, 0, 5, 10, 15, 20, 30), uuid = uuid(), createdBy = BYS[r.nextInt(BYS.size)],
            updatedBy = BYS[r.nextInt(BYS.size)], updatedAt = F.NOW - r.nextInt(1_000_000),
        )
    }

    fun store(): StoreData {
        val groups = (0 until r.nextInt(4)).map { k ->
            AlarmGroup(id = 500L + k, name = pick("Work", "Weekend", "Night feeds", "宝宝", "g$k"), enabled = chance(0.8),
                collapsed = chance(0.3), order = k, uuid = uuid())
        }
        var d = StoreData(groups = groups, nextId = 1 + r.nextInt(3).toLong())
        val n = r.nextInt(9)
        for (k in 0 until n) {
            val a = alarm(1L + k, groups)
            d = d.withAlarm(a).withState(AlarmState(alarmId = a.id, watermark = F.NOW - r.nextInt(3 * 24 * 60).toLong() * 60_000,
                snoozeUntil = if (chance(0.1)) F.NOW + 300_000 else 0L, snoozeCount = r.nextInt(3)))
        }
        val ranges = (0 until r.nextInt(4)).map { val s = F.TODAY.plusDays((r.nextInt(60) - 10).toLong()); DayRange(s, s.plusDays(r.nextInt(10).toLong()), pick("", "Trip", "假期")) }
        val off = DaysOffCalendar(usHolidays = chance(0.5), holidays = setOf("us.labor", "us.thanksgiving", "us.christmas").filter { chance(0.6) }.toSet(),
            ranges = ranges, workdays = (0 until r.nextInt(3)).map { F.TODAY.plusDays(r.nextInt(30).toLong()) }.toSet())
        val st = AppSettings(themeMode = r.nextInt(3), upcomingLeadMin = pick(0, 10, 15, 30, 60), volumeKeys = r.nextInt(3),
            ringMinutes = 1 + r.nextInt(30), defaultSnoozeMin = pick(5, 10, 15, 30), defaultSnoozeMax = pick(3, 5, -1),
            defaultVolume = r.nextInt(101), defaultGradualSec = pick(0, 30, 300), defaultSound = SOUNDS[r.nextInt(SOUNDS.size)],
            defaultVibrate = chance(0.5), sortMode = r.nextInt(3), healthAck = if (chance(0.5)) setOf("xiaomi.autostart") else emptySet())
        return d.copy(daysOff = off, settings = st, upcomingHidden = if (chance(0.2)) "1@5" else "")
    }
}
