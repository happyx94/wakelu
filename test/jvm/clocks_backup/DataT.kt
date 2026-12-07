package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/* Lane D test harness: uniquely named cases, failures collected (never stops at the first). */
object T {
    var cases = 0
    var passed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        cases++
        if (!names.add(name)) { failures += "DUPLICATE CASE NAME $name"; return }
        if (ok) passed++ else failures += "$name: ${detail()}"
    }

    fun test(name: String, body: () -> Boolean) {
        val r = try { body() } catch (t: Throwable) { check(name, false) { "threw $t" }; return }
        check(name, r)
    }

    fun <A> eq(name: String, actual: A, expected: A) = check(name, actual == expected) { "expected <$expected> got <$actual>" }
}

object F {
    val ZONE: ZoneId = ZoneId.of("America/Los_Angeles")
    /** Sun 2026-11-08 10:00 PST. */
    val NOW: Long = ZonedDateTime.of(2026, 11, 8, 10, 0, 0, 0, ZONE).toInstant().toEpochMilli()
    val TODAY: LocalDate = LocalDate.of(2026, 11, 8)
    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L

    fun u(n: Long): String = String.format("00000000-0000-4000-8000-%012x", n)
    val U1 = u(1); val U2 = u(2); val U3 = u(3); val U4 = u(4); val G1 = u(101); val G2 = u(102)

    /** Deterministic uuid source for library calls. */
    class Gen(start: Long = 5000) { var n = start; fun next(): String = u(n++) }
    fun gen(): () -> String { val g = Gen(); return { g.next() } }

    fun alarm(id: Long, h: Int, m: Int, days: Int = 0, uuid: String = u(id), by: String = "user", enabled: Boolean = true,
              date: LocalDate? = null, groupId: Long = 0, skipDaysOff: Boolean = false, order: Int = id.toInt()) =
        Alarm(id = id, hour = h, minute = m, days = days, date = date, enabled = enabled, groupId = groupId, armedAt = NOW - DAY,
            uuid = uuid, createdBy = by, updatedBy = by, skipDaysOff = skipDaysOff, order = order, createdAt = NOW - 2 * DAY)

    fun store(vararg alarms: Alarm, groups: List<AlarmGroup> = emptyList()): StoreData {
        var d = StoreData(groups = groups, nextId = 1000)
        for (a in alarms) d = d.withAlarm(a).withState(AlarmState(alarmId = a.id, watermark = NOW - 60_000))
        return d
    }

    /** Store: 1 = user weekday 7:00, 2 = agent:alpha daily 8:30, 3 = user one-off tomorrow 6:00, 4 = user off weekend 9:00. */
    fun base(): StoreData = store(
        alarm(1, 7, 0, days = com.lulabs.wakelu.engine.Days.WEEKDAYS, skipDaysOff = true),
        alarm(2, 8, 30, days = com.lulabs.wakelu.engine.Days.EVERY_DAY, by = "agent:alpha"),
        alarm(3, 6, 0, date = TODAY.plusDays(1)),
        alarm(4, 9, 0, days = com.lulabs.wakelu.engine.Days.WEEKEND, enabled = false),
        groups = listOf(AlarmGroup(id = 101, name = "Work", uuid = G1, order = 0), AlarmGroup(id = 102, name = "Off", enabled = false, uuid = G2, order = 1)),
    )
}
