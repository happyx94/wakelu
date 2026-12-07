// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/data/StoreData.kt (sha256 ec56dfa78209809b), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.data

import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup
import com.lulabs.wakelu.v10.old020.engine.AlarmState
import com.lulabs.wakelu.v10.old020.engine.Ring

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
    /** 0.2 Days off (lane D): the calendar the engine asks per occurrence (DaysOffCalendar implements DaysOff). Empty
     *  by default = nothing is a day off. Persisted with the alarms (the ring path needs it before first unlock). */
    val daysOff: DaysOffCalendar = DaysOffCalendar(),
    /** 0.2 (lane D2, R5a M8 — changed after R5a): this install's id, kept ALSO in a no-backup marker file. "" = not
     *  assigned yet (a 0.1 store, or a store written before D2). Restore.detect compares the two to tell an update
     *  from an Android Auto Backup restore. NEVER exported: not in backups, not in Link's sync body, not in the log. */
    val installId: String = "",
    /** 0.2.0 (lane EZ, QA E7/E8): the time-zone id the alarms were last settled in (ZoneHop). "" = unknown (a 0.1 /
     *  early 0.2 store, or reset after an Android backup restore) = no zone-hop translation, today's behaviour. Kept in
     *  the store (not prefs) so the translation and this mark are written atomically: never translated twice. Not in
     *  SAF backups or Link's sync body. */
    val lastZone: String = "",
) {
    fun alarm(id: Long): Alarm? = alarms.firstOrNull { it.id == id }

    /** 0.2 (lane D): the non-Test alarm with this uuid (case-insensitive), or null. Test alarms are invisible to every
     *  outside source (agents, deep links, other apps, backups). */
    fun alarmByUuid(uuid: String): Alarm? {
        if (uuid.isEmpty()) return null
        return alarms.firstOrNull { !it.isTest && it.uuid.equals(uuid, ignoreCase = true) }
    }

    /** 0.2 (lane D): the group with this uuid (case-insensitive), or null. */
    fun groupByUuid(uuid: String): AlarmGroup? {
        if (uuid.isEmpty()) return null
        return groups.firstOrNull { it.uuid.equals(uuid, ignoreCase = true) }
    }

    /** 0.2 (lane D): the alarms an outside source can see (everything but Test alarms). */
    fun visibleAlarms(): List<Alarm> = alarms.filter { !it.isTest }

    fun withDaysOff(c: DaysOffCalendar): StoreData = copy(daysOff = c)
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
