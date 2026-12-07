// Wakelu 1.0 lane U: VERBATIM copy of old011 app/src/main/java/com/lulabs/wakelu/data/StoreData.kt (sha256 a6da41bbe604bec4), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old011 (test-only).
package com.lulabs.wakelu.v10.old011.data

import com.lulabs.wakelu.v10.old011.engine.Alarm
import com.lulabs.wakelu.v10.old011.engine.AlarmGroup
import com.lulabs.wakelu.v10.old011.engine.AlarmState
import com.lulabs.wakelu.v10.old011.engine.Ring

/*
 * Everything Wakelu persists, as one immutable value (lane B). Stored by [Store] as org.json in device-protected
 * storage so alarms can be read and rung before the first unlock (direct boot).
 */

/** The Alarm check "Test alarm": rings at [at] (epoch ms, may carry seconds). It never goes through the Engine. */
data class TestInfo(val alarmId: Long, val at: Long, val fired: Boolean = false)

/**
 * A ring that has fired and is ringing (head of [StoreData.active]) or waiting for the one before it to be answered.
 * [startedAt] = when it actually started ringing (0 = still queued); [fallback] = the ring service could not start and
 * the receiver posted the backup notification instead.
 */
data class ActiveRing(
    val ring: Ring,
    val late: Boolean,
    val firedAt: Long,
    val startedAt: Long = 0,
    val fallback: Boolean = false,
) {
    val key: String get() = keyOf(ring)

    companion object {
        fun keyOf(r: Ring): String = "${r.alarmId}@${r.at}"
    }
}

/** Result of the last Test alarm, for Alarm check's "Test passed?" step. outcome: DISMISS, SNOOZE, TIMEOUT, MISSED. */
data class TestResult(
    val alarmId: Long,
    val scheduledAt: Long,
    val rangAt: Long,
    val outcome: String,
    val resolvedAt: Long,
    val silent: Boolean,
)

data class StoreData(
    val alarms: List<Alarm> = emptyList(),
    val groups: List<AlarmGroup> = emptyList(),
    val states: Map<Long, AlarmState> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    /** Shared id counter for alarms and groups. */
    val nextId: Long = 1,
    val test: TestInfo? = null,
    val active: List<ActiveRing> = emptyList(),
    /** Ring key whose upcoming notification the user swiped away (don't re-post it). */
    val upcomingHidden: String = "",
    val lastTest: TestResult? = null,
) {
    fun alarm(id: Long): Alarm? = alarms.firstOrNull { it.id == id }
    fun group(id: Long): AlarmGroup? = if (id == 0L) null else groups.firstOrNull { it.id == id }
    fun groupOf(a: Alarm): AlarmGroup? = group(a.groupId)
    fun state(id: Long): AlarmState = states[id] ?: AlarmState(id)

    fun withAlarm(a: Alarm): StoreData =
        if (alarms.any { it.id == a.id }) copy(alarms = alarms.map { if (it.id == a.id) a else it })
        else copy(alarms = alarms + a)

    fun withState(s: AlarmState): StoreData = copy(states = states + (s.alarmId to s))

    fun withoutAlarms(ids: Collection<Long>): StoreData {
        val set = ids.toHashSet()
        return copy(
            alarms = alarms.filter { it.id !in set },
            states = states.filterKeys { it !in set },
            active = active.filter { it.ring.alarmId !in set },
            test = test?.takeIf { it.alarmId !in set },
        )
    }

    fun withGroup(g: AlarmGroup): StoreData =
        if (groups.any { it.id == g.id }) copy(groups = groups.map { if (it.id == g.id) g else it })
        else copy(groups = groups + g)

    fun allocId(): Pair<Long, StoreData> {
        val maxUsed = maxOf(alarms.maxOfOrNull { it.id } ?: 0L, groups.maxOfOrNull { it.id } ?: 0L)
        val id = maxOf(nextId, maxUsed + 1)
        return id to copy(nextId = id + 1)
    }
}
