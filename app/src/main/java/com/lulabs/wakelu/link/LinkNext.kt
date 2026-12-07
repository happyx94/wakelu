package com.lulabs.wakelu.link

import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingKind
import java.time.ZoneId

/*
 * Wakelu Link 0.3 — the upload's `next` (PROTOCOL v1.3, security review S6). PURE KOTLIN, JVM-tested.
 *
 * `next` is the alarm's next SCHEDULED ring: the first MAIN / SERIES ring strictly after now from its settings alone —
 * enabled + group on, after skip next (skipOccurrence / skipRingAt), pause and days off. It is computed on a FRESH
 * AlarmState, so nothing of what is happening on the phone right now leaves it: no pending snooze, no wake-up check
 * re-ring, no "turn off the rest" of a series, no snoozed one-off pin. (Engine.pendingRing would include all of those
 * — it tells the alarm scheduler what to arm, not an agent what the alarm is set to.)
 */
object LinkNext {
    fun scheduled(a: Alarm, g: AlarmGroup?, now: Long, zone: ZoneId, off: DaysOff): Long? {
        if (a.isTest) return null
        val r = Engine.nextRing(a, g, AlarmState(a.id), now, zone, off) ?: return null
        return if (r.kind == RingKind.MAIN || r.kind == RingKind.SERIES) r.at else null
    }

    /** uuid -> next scheduled ring, every non-Test alarm that has one (the upload's `next`). */
    fun map(d: StoreData, now: Long, zone: ZoneId): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (a in d.alarms) {
            if (a.isTest || a.uuid.isEmpty()) continue
            scheduled(a, d.groupOf(a), now, zone, d.daysOff)?.let { out[a.uuid] = it }
        }
        return out
    }
}
