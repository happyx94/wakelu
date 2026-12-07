package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate
import java.time.ZoneId

/* Property test: random scenarios (shared, immutable input for both the engine-driven and the oracle-driven sim).
 * 0.2 (lane E): skipDaysOff / wake-up check / sunrise / Test flag per alarm, HOURLY series, a per-scenario days-off
 * calendar (epoch days of LOCAL dates) and the DAYSOFF_TOGGLE / CALENDAR_CHANGE actions. Generator: Gen.kt. */

class SAlarm(
    val id: Long, val hour: Int, val minute: Int, val days: Int, val date: LocalDate?, val enabled: Boolean,
    val groupId: Long, val series: Series?, val snoozeMin: Int, val snoozeMax: Int,
    val skipDaysOff: Boolean = false, val wakeMin: Int = 0, val sunriseMin: Int = 0, val isTest: Boolean = false,
)

enum class ActType {
    TOGGLE, EDIT_TIME, EDIT_KIND, EDIT_SERIES, EDIT_OTHER, SKIP, CANCEL_SKIP, PAUSE, GROUP, DISMISS_UP, HOP,
    DAYSOFF_TOGGLE, CALENDAR_CHANGE,
    /** E3: the phone is off / the app process is dead for [Act.offMs] (nothing delivered), then the power-on re-arm. */
    PHONE_OFF,
}

class Act(
    val at: Long, val type: ActType, val alarm: Int, val h: Int = 0, val m: Int = 0, val days: Int = 0,
    val date: LocalDate? = null, val series: Series? = null, val snoozeMin: Int = 5, val snoozeMax: Int = 3,
    val groupId: Long = 0, val pause: LocalDate? = null,
    val wakeMin: Int = 0, val sunriseMin: Int = 0, val offDays: List<Long> = emptyList(), val offAdd: Boolean = true,
    /** E3 PHONE_OFF: off from [at] to [at] + [offMs]; [clock] = a TIME_SET arrives at power-on (0.1 onClockChanged). */
    val offMs: Long = 0, val clock: Boolean = false,
)

class Scenario(
    val seed: Long, val start: Long, val end: Long, val zone0: ZoneId, val alarms: List<SAlarm>, val groupIds: List<Long>,
    val acts: List<Act>, val offInit: Set<Long> = emptySet(),
) {
    fun describe(): String = buildString {
        append("seed=$seed start=${iso(start)} end=${iso(end)} zone0=$zone0 daysOff=${offInit.sorted().map { LocalDate.ofEpochDay(it) }}\n")
        for (a in alarms) append("  alarm ${a.id} ${a.hour}:${a.minute} days=${a.days} date=${a.date} on=${a.enabled} g=${a.groupId} series=${a.series} snooze=${a.snoozeMin}/${a.snoozeMax} skipOff=${a.skipDaysOff} wake=${a.wakeMin} sunrise=${a.sunriseMin} test=${a.isTest}\n")
        for (x in acts) {
            append("  act ${iso(x.at)} ${x.type} #${x.alarm} h=${x.h}:${x.m} days=${x.days} date=${x.date} ser=${x.series} sn=${x.snoozeMin}/${x.snoozeMax} g=${x.groupId} pause=${x.pause}")
            if (x.type == ActType.EDIT_OTHER) append(" wake=${x.wakeMin} sunrise=${x.sunriseMin}")
            if (x.type == ActType.PHONE_OFF) append(" until=${iso(x.at + x.offMs)} clock=${x.clock}")
            if (x.type == ActType.CALENDAR_CHANGE) append(" ${if (x.offAdd) "add" else "remove"}=${x.offDays.map { LocalDate.ofEpochDay(it) }}")
            append('\n')
        }
    }
}

fun ringStr(id: Long, at: Long, kind: RingKind, index: Int, occ: Long) = "$id|${iso(at)}|$kind|$index|${iso(occ)}"

/** Wake-check prompt log entry (identical format in both sims). */
fun promptStr(id: Long, prompt: Long, ring: Long, occ: Long, count: Int) = "P|$id|${iso(prompt)}|${iso(ring)}|${iso(occ)}|$count"
