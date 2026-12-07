package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.External
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Op
import com.lulabs.wakelu.backup.Restore
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.LinkHostCore
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.PlanEnv
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/* Lane L test harness: uniquely named cases, every failure collected (never stops at the first). */
object T {
    var cases = 0
    var passed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()
    val groupCounts = LinkedHashMap<String, Int>()
    var group = ""

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        cases++
        groupCounts[group] = (groupCounts[group] ?: 0) + 1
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
    /** Sun 2026-11-08 10:00 in [ZONE]. */
    val NOW: Long = ZonedDateTime.of(2026, 11, 8, 10, 0, 0, 0, ZONE).toInstant().toEpochMilli()
    val TODAY: LocalDate = LocalDate.of(2026, 11, 8)
    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L

    fun u(n: Long): String = String.format("00000000-0000-4000-8000-%012x", n)
    /** 1 user weekday 7:00 skipDaysOff · 2 agent:aide daily 8:30 · 3 agent:claude-code one-off tomorrow 6:00 ·
     *  4 user weekend 9:00 OFF · 5 app:com.example.other daily 5:00 · 6 Test alarm · groups 101 Work (on), 102 Off (off). */
    val U1 = u(1); val U2 = u(2); val U3 = u(3); val U4 = u(4); val U5 = u(5); val U6 = u(6); val G1 = u(101); val G2 = u(102)
    val MISSING = u(999)

    class Gen(start: Long = 5000) { var n = start; fun next(): String = u(n++) }

    fun alarm(id: Long, h: Int, m: Int, days: Int = 0, by: String = "user", enabled: Boolean = true, date: LocalDate? = null,
              groupId: Long = 0, skipDaysOff: Boolean = false, isTest: Boolean = false, sound: String = "", volume: Int = 70) =
        Alarm(id = id, hour = h, minute = m, days = days, date = date, enabled = enabled, groupId = groupId, armedAt = NOW - DAY,
            uuid = u(id), createdBy = by, updatedBy = by, skipDaysOff = skipDaysOff, order = id.toInt(), createdAt = NOW - 2 * DAY,
            isTest = isTest, sound = sound, volume = volume)

    fun store(vararg alarms: Alarm, groups: List<AlarmGroup> = emptyList()): StoreData {
        var d = StoreData(groups = groups, nextId = 1000)
        for (a in alarms) d = d.withAlarm(a).withState(AlarmState(alarmId = a.id, watermark = NOW - 60_000))
        return d
    }

    val GROUPS = listOf(AlarmGroup(id = 101, name = "Work", uuid = G1, order = 0), AlarmGroup(id = 102, name = "Off", enabled = false, uuid = G2, order = 1))

    fun base(u1SkipDaysOff: Boolean = true, u1Enabled: Boolean = true): StoreData = store(
        alarm(1, 7, 0, days = Days.WEEKDAYS, skipDaysOff = u1SkipDaysOff, enabled = u1Enabled),
        alarm(2, 8, 30, days = Days.EVERY_DAY, by = "agent:aide"),
        alarm(3, 6, 0, date = TODAY.plusDays(1), by = "agent:claude-code"),
        alarm(4, 9, 0, days = Days.WEEKEND, enabled = false),
        alarm(5, 5, 0, days = Days.EVERY_DAY, by = "app:com.example.other", sound = "content://media/external/audio/77"),
        alarm(6, 10, 30, isTest = true),
        groups = GROUPS,
    )

    /** A server command as JSON text (the real decode path). */
    fun cmd(id: String, agent: String, level: String, change: Map<String, Any?>, rid: String = "$agent:r-$id",
            createdAt: Long = NOW - 60_000, expiresAt: Long = createdAt + 12 * HOUR, by: String = "agent:$agent"): Map<String, Any?> =
        linkedMapOf("id" to id, "requestId" to rid, "by" to by, "level" to level, "createdAt" to createdAt, "expiresAt" to expiresAt, "change" to change)

    fun body(vararg cmds: Map<String, Any?>): String = LinkJson.write(linkedMapOf("commands" to cmds.toList()))

    fun cid(n: Int): String = "c_" + String.format("%016x", n)
}

/* Test-only stand-in for Phase B's LinkHost/AlarmRepo.applyExternal: executes an Op through the frozen engine. */
object Exec {
    fun run(d: StoreData, op: Op?, now: Long, z: ZoneId): StoreData = when (op) {
        null -> d
        is Op.Create -> {
            val (id, d2) = d.allocId()
            d2.withAlarm(op.alarm.copy(id = id, groupId = op.groupId)).withState(AlarmState(alarmId = id, watermark = now))
        }
        is Op.Update -> {
            val old = d.alarm(op.alarmId)!!
            val (a, s) = Engine.onEdited(old, op.alarm, d.state(old.id), now)
            d.withAlarm(a).withState(s)
        }
        is Op.SetEnabled -> {
            var a = d.alarm(op.alarmId)!!
            if (op.enabled && !a.enabled && Restore.passedOneOff(a, now, z)) a = a.copy(date = null)
            val (a2, s2) = if (op.enabled) Engine.onEnabled(a, d.state(a.id), now) else Engine.onDisabled(a, d.state(a.id))
            d.withAlarm(a2).withState(s2)
        }
        is Op.SkipNext -> {
            val a = d.alarm(op.alarmId)!!
            val r = Engine.skipNextWithState(a, d.groupOf(a), d.state(a.id), now, z)
            if (r == null) d else d.withAlarm(r.first).withState(r.second)
        }
        is Op.CancelSkip -> {
            val a = d.alarm(op.alarmId)!!
            val (a2, s2) = Engine.cancelSkip(a, d.state(a.id), now)
            d.withAlarm(a2).withState(s2)
        }
        is Op.Pause -> {
            val a = d.alarm(op.alarmId)!!
            val (a2, s2) = Engine.pause(a, d.state(a.id), op.until, now)
            d.withAlarm(a2).withState(s2)
        }
        is Op.Delete -> d.withoutAlarms(listOf(op.alarmId))
        is Op.SetDaysOff -> d.withDaysOff(op.calendar)
    }
}

/* Test-only PlanEnv over a real store, backed by phase B's LinkHostCore (lane P's FakeEnv_host.kt.part, adopted by L5
 * on Nov 9, 2026; the harness vendors the current 0.2 data layer + stages LinkHostCore via tools/stage_phaseb.sh). Same counters and behaviour as
 * the old FakeEnv, except Allow / Deny / Undo go through the host core exactly as LinkSync -> LinkHostImpl does on the
 * phone: approve = External.approve(asked.seq) (the stored request re-runs; `approved` flags are kept for the cases
 * that count asks), deny = External.deny(asked.seq) with Link's note, every write = one step + its log entry. */
open class FakeEnv(var d: StoreData, var log: ChangeLog = ChangeLog(), override var now: Long = F.NOW) : PlanEnv {
    override val zone: ZoneId = F.ZONE
    private val gen = F.Gen()
    var applyCalls = 0
    val approvedFlags = ArrayList<Boolean>()
    var evaluateCalls = 0
    private val exec: (StoreData, Op, Long) -> StoreData = { s, op, t -> Exec.run(s, op, t, F.ZONE) }

    override fun store(): StoreData = d
    override fun log(): ChangeLog = log

    private fun commit(s: LinkHostCore.Step): ApplyResult {
        d = s.store
        val e = LinkHostCore.entryOf(s.result, s.store) ?: return s.result
        log = Changes.append(log, e)
        return s.result.copy(change = log.entries.last())
    }

    override fun evaluate(change: ExternalChange, by: String, approved: Boolean): ApplyResult {
        evaluateCalls++
        val g = F.Gen(90_000)
        return LinkHostCore.evaluate(d, log, change, by, now, zone) { g.next() }
    }

    open override fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult {
        applyCalls++; approvedFlags += approved
        return commit(LinkHostCore.apply(d, log, change, by, now, zone, { gen.next() }, exec))
    }

    override fun record(change: Change): Change { log = Changes.append(log, change); return log.entries.last() }

    open override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult {
        applyCalls++; approvedFlags += true
        return commit(LinkHostCore.approve(d, log, change, by, asked.seq, now, zone, { gen.next() }, exec))
    }

    open override fun deny(denied: Change, asked: Change): Change {
        val (e, back) = LinkHostCore.deny(log, denied, asked.seq, now)
        return if (e != null) record(e) else back
    }

    override fun undo(seq: Long, by: String): ApplyResult =
        commit(LinkHostCore.undo(d, log, seq, by, now, zone, { gen.next() }, exec))
}
