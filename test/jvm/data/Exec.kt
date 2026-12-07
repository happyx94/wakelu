package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Series

/* A test-only stand-in for Phase B's AlarmRepo.applyExternal: executes an Op through the frozen engine transitions.
 * (lane D2, R5a S12) Op.SkipNext runs exactly like the real path (live AlarmRepo.skipNext): a one-off goes through
 * Engine.dismissUpcoming (it is switched off), a repeating or HOURLY alarm through Engine.skipNextWithState (a one-off
 * HOURLY with nothing left is switched off); all days-off aware. */
object Exec {
    fun run(d: StoreData, op: Op?): StoreData {
        val now = F.NOW
        val z = F.ZONE
        return when (op) {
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
                val g = d.groupOf(a)
                val s = d.state(a.id)
                if (a.oneOff && a.series?.style != Series.HOURLY) {
                    val ring = Engine.pendingRing(a, g, s, z, d.daysOff)
                    if (ring == null) d else Engine.dismissUpcoming(a, g, s, ring, now, z, d.daysOff).let { (a2, s2) -> d.withAlarm(a2).withState(s2) }
                } else {
                    val r = Engine.skipNextWithState(a, g, s, now, z, d.daysOff)
                    if (r == null) d else {
                        // R5b M2: a one-off HOURLY whose last ring was skipped is switched off (onDisabled).
                        val (a2, s2) = if (a.oneOff && r.first != a && Engine.isFinished(r.first, g, r.second, z, d.daysOff)) Engine.onDisabled(r.first, r.second) else r
                        d.withAlarm(a2).withState(s2)
                    }
                }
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

    /** Definitions only (identity = uuid; runtime/bookkeeping fields blanked). */
    fun defs(d: StoreData): Map<String, Alarm> = d.alarms.filter { !it.isTest }.associate {
        it.uuid to it.copy(id = 0, groupId = 0, armedAt = 0, updatedBy = "", updatedAt = 0)
    }

    /** [approved] = the owner taps "Allow" (since R5a: the pending entry is logged, then External.approve(seq)). */
    fun ap(c: ExternalChange, by: String = "agent:alpha", approved: Boolean = false, d: StoreData = F.base(),
           log: ChangeLog = ChangeLog()): ApplyResult {
        val r = External.apply(d, log, c, by, F.NOW, F.ZONE, false, F.gen())
        if (!approved || r.status != ApplyStatus.NEEDS_APPROVAL) return r
        val log2 = Changes.append(log, r.change!!)
        return External.approve(d, log2, log2.entries.last().seq, F.NOW, F.ZONE, F.gen())
    }

    /** Apply + execute + log, like the Android layer ([approved]: an Allow tap follows a NEEDS_APPROVAL). */
    fun step(d: StoreData, log: ChangeLog, c: ExternalChange, by: String, approved: Boolean = false): Triple<StoreData, ChangeLog, ApplyResult> {
        var r = External.apply(d, log, c, by, F.NOW, F.ZONE, false, F.gen())
        var log1 = log
        if (approved && r.status == ApplyStatus.NEEDS_APPROVAL) {
            log1 = Changes.append(log, r.change!!)
            r = External.approve(d, log1, log1.entries.last().seq, F.NOW, F.ZONE, F.gen())
        }
        return finish(d, log1, r)
    }

    /** Execute + log an ApplyResult (DUPLICATE: nothing). */
    fun finish(d: StoreData, log: ChangeLog, r: ApplyResult): Triple<StoreData, ChangeLog, ApplyResult> {
        val d2 = if (r.status == ApplyStatus.APPLIED) run(d, r.op) else d
        val log2 = r.change?.let { Changes.append(log, it) } ?: log
        return Triple(d2, log2, r)
    }

    /** The owner's Undo of [seq], executed + logged. */
    fun undo(d: StoreData, log: ChangeLog, seq: Long, by: String = "user"): Triple<StoreData, ChangeLog, ApplyResult> =
        finish(d, log, External.undo(d, log, seq, by, F.NOW, F.ZONE, false, F.gen()))

    fun st(r: ApplyResult) = r.status.name + (if (r.reason.isEmpty()) "" else ":" + r.reason)
}
