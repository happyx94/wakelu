package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Alarm
import java.util.Random

/* Lane D2, R5a S12 suggested invariant: for an APPLIED change C on a random store, Undo(C) — after a ChangeLogJson
 * round trip of the log — restores every definition field of the alarm (or the days-off ranges).
 * Documented normalisations (deliberate Undo behaviour, R5a M2/M4): run-time skip fields; a pause date before today
 * or today (the engine rings ON that date) == no pause; a one-off whose own date is not after today keeps its on/off state but not its date
 * (Undo of a delete re-adds a finished one-off with date = null). */
object UndoProperty {
    var failures = 0
    private val notes = ArrayList<String>()

    private fun norm(a: Alarm): Alarm {
        var x = a.copy(id = 0, groupId = 0, armedAt = 0, updatedBy = "", updatedAt = 0, skipOccurrence = 0, skipRingAt = 0, order = 0)
        if (x.pausedUntil != null && !x.pausedUntil!!.isAfter(F.TODAY)) x = x.copy(pausedUntil = null)  // rings on/after that date
        if (x.oneOff && (x.date == null || !x.date!!.isAfter(F.TODAY))) x = x.copy(date = null)
        return x
    }
    private fun defs(d: StoreData) = d.alarms.filter { !it.isTest }.associate { it.uuid to norm(it) }

    fun run(count: Int = 300) {
        var applied = 0
        for (k in 0 until count) {
            val seed = 7000L + k
            try {
                if (one(seed)) applied++
            } catch (t: Throwable) { failures++; if (notes.size < 3) notes += "seed $seed threw $t" }
        }
        T.check("s12.undo-property applied=$applied/$count", failures == 0 && applied >= count / 3) { notes.joinToString(" | ") }
    }

    /** true when the random change was APPLIED (and so checked). */
    private fun one(seed: Long): Boolean {
        val d0 = RandStore(seed).store()
        val r = Random(seed)
        val vis = d0.alarms.filter { !it.isTest }
        if (vis.isEmpty() && d0.daysOff.ranges.isEmpty()) return false
        val a = if (vis.isEmpty()) null else vis[r.nextInt(vis.size)]
        val c: ExternalChange = when (if (a == null) 5 else r.nextInt(7)) {
            0 -> ExternalChange.Edit(a!!.uuid, AlarmPatch(hour = r.nextInt(24), minute = r.nextInt(60), label = "P$seed", volume = r.nextInt(101), snoozeMin = 1 + r.nextInt(30)))
            1 -> ExternalChange.Delete(a!!.uuid)
            2 -> ExternalChange.SetEnabled(a!!.uuid, false)
            3 -> ExternalChange.PauseUntil(a!!.uuid, F.TODAY.plusDays(1L + r.nextInt(30)))
            4 -> if (a!!.days != 0) ExternalChange.SkipNext(a.uuid) else ExternalChange.Edit(a.uuid, AlarmPatch(vibrate = !a.vibrate))
            5 -> d0.daysOff.ranges.firstOrNull()?.let { ExternalChange.DaysOffRemove(it) }
                ?: ExternalChange.DaysOffAdd(DayRange(F.TODAY.plusDays(400), F.TODAY.plusDays(401), "P"))
            else -> ExternalChange.DaysOffAdd(DayRange(F.TODAY.plusDays(400L + r.nextInt(50)), F.TODAY.plusDays(460), "Trip $seed"))
        }
        val (d1, log1, r1) = Exec.step(d0, ChangeLog(), c, "user")
        if (r1.status != ApplyStatus.APPLIED) return false
        val back = ChangeLogJson.decode(ChangeLogJson.encode(log1))
        val u = External.undo(d1, back.log, back.log.entries.last().seq, "user", F.NOW, F.ZONE, newUuid = F.gen())
        val d2 = if (u.status == ApplyStatus.APPLIED) Exec.run(d1, u.op) else d1
        val noop = r1.change?.note == "noop" || r1.change?.before == r1.change?.after && r1.change?.before != null
        val ok = (u.status == ApplyStatus.APPLIED || noop) && defs(d2) == defs(d0) &&
            d2.daysOff.ranges.toSet() == d0.daysOff.ranges.toSet() && d2.daysOff.copy(ranges = emptyList()) == d0.daysOff.copy(ranges = emptyList())
        if (!ok) {
            failures++
            if (notes.size < 3) {
                val bad = defs(d0).keys.firstOrNull { defs(d0)[it] != defs(d2)[it] }
                notes += "seed $seed ${c.javaClass.simpleName} undo=${Exec.st(u)} at $bad: ${bad?.let { defs(d0)[it] }} -> ${bad?.let { defs(d2)[it] }}"
            }
        }
        return true
    }
}
