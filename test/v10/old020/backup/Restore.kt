// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/Restore.kt (sha256 120abf5b6a1111c2), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup
import com.lulabs.wakelu.v10.old020.engine.AlarmState
import com.lulabs.wakelu.v10.old020.engine.Engine
import java.time.ZoneId

/*
 * Wakelu 0.2 (lane D): restore a [BackupDoc] into the store (Settings › Backup & restore), and normalize a store that
 * Android Auto Backup put onto a new phone. PURE KOTLIN. Only the sections PRESENT in the doc are touched.
 * Everything restored is re-armed from NOW: fresh AlarmState(watermark = now), dated one-offs whose instant <= now come
 * back OFF, armedAt = now, updatedBy = "restore", updatedAt = now (createdBy kept). With watermark = now nothing that
 * already passed can ring late; the Android layer re-arms (AlarmScheduler) right after persisting the result.
 */
object Restore {
    fun apply(current: StoreData, doc: BackupDoc, mode: RestoreMode, now: Long, zone: ZoneId,
              newUuid: () -> String): Pair<StoreData, RestoreReport> {
        var d = current
        var added = 0
        var removed = 0
        var kept = 0
        var off = 0
        if (Section.ALARMS in doc.sections) {
            val taken = HashSet<String>()
            if (mode == RestoreMode.REPLACE) {
                val gone = d.alarms.filter { !it.isTest }.map { it.id }
                removed = gone.size
                d = d.withoutAlarms(gone).copy(groups = emptyList(), upcomingHidden = "")
            }
            for (a in d.alarms) taken += Rules.normUuid(a.uuid)
            for (g in d.groups) taken += Rules.normUuid(g.uuid)
            val visible = d.alarms.filter { !it.isTest }.map { Rules.normUuid(it.uuid) }.toHashSet()
            val groupIdOf = HashMap<String, Long>() // doc group uuid -> local id
            fun groupFor(docUuid: String): Long {
                if (docUuid.isEmpty()) return 0
                groupIdOf[docUuid]?.let { return it }
                val dg = doc.groups.firstOrNull { it.uuid == docUuid } ?: return 0
                val match = if (mode == RestoreMode.REPLACE) null
                    else d.groups.firstOrNull { Rules.normUuid(it.uuid) == docUuid } ?: d.groups.firstOrNull { it.name == dg.name }
                if (match != null) { groupIdOf[docUuid] = match.id; return match.id }
                val (id, d2) = d.allocId()
                val uuid = pick(dg.uuid, taken, newUuid)
                val order = if (mode == RestoreMode.REPLACE) dg.order else (d.groups.maxOfOrNull { it.order } ?: -1) + 1
                d = d2.withGroup(AlarmGroup(id = id, name = dg.name, enabled = dg.enabled, collapsed = dg.collapsed, order = order, uuid = uuid))
                groupIdOf[docUuid] = id
                return id
            }
            if (mode == RestoreMode.REPLACE) for (g in doc.groups) groupFor(g.uuid)
            var nextOrder = (d.alarms.filter { !it.isTest }.maxOfOrNull { it.order } ?: -1) + 1
            val incoming: List<Alarm> = if (mode == RestoreMode.MERGE) {
                doc.alarms.withIndex().sortedWith(compareBy<IndexedValue<Alarm>>({ it.value.order }, { it.index })).map { it.value }
            } else doc.alarms
            for (src in incoming) {
                val u0 = Rules.normUuid(src.uuid)
                if (mode == RestoreMode.MERGE && Rules.uuidOk(u0) && u0 in visible) { kept++; continue }
                // R5a N2: a doc uuid that collides with a group / Test alarm gets a DERIVED replacement, so merging
                // the same file twice finds it the second time instead of adding it again.
                if (mode == RestoreMode.MERGE && Rules.uuidOk(u0) && u0 in taken && alt(u0, 0) in visible) { kept++; continue }
                val uuid = pick(u0, taken, newUuid)
                visible += uuid
                val gid = groupFor(doc.groupUuidOf[src.uuid] ?: doc.groupUuidOf[u0] ?: "")
                val (id, d2) = d.allocId()
                val order = if (mode == RestoreMode.REPLACE) src.order else nextOrder++
                // R5a S9 (changed after R5a): a file restore never hands an alarm to an outside source — every
                // restored alarm is the user's (createdBy "user"), so the guard rail protects all of them.
                var a = src.copy(id = id, groupId = gid, uuid = uuid, isTest = false, order = order, armedAt = now,
                    createdBy = "user", updatedBy = "restore", updatedAt = now)
                if (passedOneOff(a, now, zone)) { if (a.enabled) off++; a = a.copy(enabled = false) }
                d = d2.withAlarm(a).withState(AlarmState(alarmId = id, watermark = now))
                added++
            }
        }
        var daysOffRestored = false
        val doff = doc.daysOff
        if (Section.DAYS_OFF in doc.sections && doff != null) {
            val cur = d.daysOff
            val next = if (mode == RestoreMode.REPLACE) doff else mergeDaysOff(cur, doff)
            daysOffRestored = true
            if (next != cur) {
                val old = d
                d = d.withDaysOff(next)
                // State-aware Engine.onCalendarChanged (R5b S2 / Lane A request R-A1, coordinator 21:42Z): settles a
                // due-but-unfired ring against the calendar BEFORE the restore, so it still rings / is classified.
                // R5a N8: only for alarms whose pending ring changed.
                d = d.copy(states = d.alarms.associate { a ->
                    val s = d.state(a.id)
                    val same = try {
                        Engine.pendingRing(a, old.groupOf(a), s, zone, cur) == Engine.pendingRing(a, d.groupOf(a), s, zone, next)
                    } catch (t: Throwable) { false }
                    a.id to (if (same) s else Engine.onCalendarChanged(a, old.groupOf(a), s, now, zone, cur))
                })
            }
        }
        var settingsRestored = false
        val st = doc.settings
        if (mode == RestoreMode.REPLACE && Section.SETTINGS in doc.sections && st != null) {
            d = d.copy(settings = st.copy(healthAck = current.settings.healthAck))
            settingsRestored = true
        }
        return d to RestoreReport(added = added, removed = removed, keptExisting = kept, restoredOff = off,
            daysOffRestored = daysOffRestored, settingsRestored = settingsRestored)
    }

    /** MERGE rule: ranges ∪ (exact duplicates dropped), workdays ∪, usHolidays = cur || doc,
     *  holidays = if (cur.usHolidays) cur.holidays else doc.holidays. */
    fun mergeDaysOff(cur: DaysOffCalendar, doc: DaysOffCalendar): DaysOffCalendar {
        val ranges = LinkedHashSet(cur.ranges).apply { addAll(doc.ranges) }.toList()
        val workdays = LinkedHashSet(cur.workdays).apply { addAll(doc.workdays) }
        return DaysOffCalendar(usHolidays = cur.usHolidays || doc.usHolidays,
            holidays = if (cur.usHolidays) cur.holidays else doc.holidays, ranges = ranges, workdays = workdays)
    }

    /** A dated one-off whose ring instant is <= now. */
    fun passedOneOff(a: Alarm, now: Long, zone: ZoneId): Boolean {
        val date = a.date ?: return false
        return a.oneOff && Engine.instantFor(date, a.hour, a.minute, zone) <= now
    }

    private fun alt(want: String, n: Int): String = Codec.derivedUuid("wakelu.restore:${Rules.normUuid(want)}:$n")

    /** [want] if free, else a replacement DERIVED from it (R5a N2: deterministic), bounded (R5a N6). */
    private fun pick(want: String, taken: MutableSet<String>, newUuid: () -> String): String {
        val w = Rules.normUuid(want)
        if (Rules.uuidOk(w) && taken.add(w)) return w
        for (n in 0 until 1000) { val u = alt(w, n); if (taken.add(u)) return u }
        repeat(16) {
            val u = Rules.normUuid(newUuid())
            if (Rules.uuidOk(u) && taken.add(u)) return u
        }
        for (n in 0 until 100_000) { val u = Codec.derivedUuid("wakelu.restore:$w:${taken.size}:$n"); if (taken.add(u)) return u }
        error("no free uuid")
    }

    /** R5a M8 (changed after R5a): what the app is starting on. */
    enum class Detect {
        /** No store file at all (first install): assign an install id (marker first, then the store). */
        FRESH,
        /** A store without an install id (written by 0.1, or by 0.2 before lane D2): an UPDATE, never a restore —
         *  assign an id (marker first, then the store); do NOT call [afterSystemRestore]. */
        UPGRADE,
        /** Store id == marker id: a normal start. */
        SAME,
        /** The store has an id but the marker is missing / different: Android restored the store onto this install.
         *  Call [afterSystemRestore], then assign a NEW id (marker first, then the store). */
        RESTORED,
    }

    /**
     * R5a M8. [storeInstallId] = StoreData.installId of the store read at startup (null = there is no store file;
     * "" = a store without one); [markerId] = the content of the no-backup marker file (null = missing). The marker
     * lives in Context.getNoBackupFilesDir() (device-protected), so Auto Backup never restores it. Write order for every
     * new id: MARKER FIRST, then the store — a crash in between leaves UPGRADE (store still "") or RESTORED again (store
     * still has the old id; [afterSystemRestore] runs once more, harmless), never a false RESTORED on an update; and
     * even a false one can't lose a ring due within 24 h, because [afterSystemRestore] keeps those unless confirmed.
     */
    fun detect(storeInstallId: String?, markerId: String?): Detect {
        if (storeInstallId == null) return Detect.FRESH
        val s = storeInstallId.trim()
        if (s.isEmpty()) return Detect.UPGRADE
        val m = markerId?.trim().orEmpty()
        return if (m.isNotEmpty() && m == s) Detect.SAME else Detect.RESTORED
    }

    /** A new install id (a uuid from [newUuid], else derived from [now]). */
    fun newInstallId(now: Long, newUuid: () -> String): String {
        val u = try { Rules.normUuid(newUuid()) } catch (t: Throwable) { "" }
        return if (Rules.uuidOk(u)) u else Codec.derivedUuid("wakelu.install:$now")
    }

    const val KEEP_WINDOW_MS = 24L * 3_600_000L

    /**
     * A store that Android Auto Backup restored onto a new install ([detect] == RESTORED): Test alarms removed; every
     * state reset (watermark = max(old, now); series stops cleared); Test info, lastTest and upcomingHidden cleared;
     * one-offs whose own occurrence is not after now switched off. Changed after R5a (M8): unless [confirmed], a pending
     * snooze (snoozeUntil) or wake-up check (wakePromptAt / wakeRingAt) due within the next 24 h is KEPT with its
     * counters (a one-off holding one stays on), and so are active rings fired within the last 24 h — a false
     * detection (e.g. an update) can then never silence a ring; on a real restore such a ring at worst rings once more.
     * [confirmed] = the caller has evidence beyond the marker (e.g. BackupAgent.onRestoreFinished, or the user confirmed it):
     * then all of them are cleared as before. Idempotent for the same [now]. [zone] null skips the cosmetic switch-off of
     * finished one-offs — they can't ring anyway (watermark = now).
     */
    fun afterSystemRestore(d: StoreData, now: Long, zone: ZoneId? = null, confirmed: Boolean = false): StoreData {
        val x = d.withoutAlarms(d.alarms.filter { it.isTest }.map { it.id })
        val horizon = now + KEEP_WINDOW_MS
        fun soon(t: Long) = !confirmed && t > now && t <= horizon
        val states = HashMap<Long, AlarmState>()
        for (a in x.alarms) {
            val s = x.state(a.id)
            var n = AlarmState(alarmId = a.id, watermark = maxOf(s.watermark, now))
            if (soon(s.snoozeUntil)) n = n.copy(snoozeUntil = s.snoozeUntil, snoozeCount = s.snoozeCount, snoozeOccurrence = s.snoozeOccurrence)
            if (soon(s.wakeRingAt) || soon(s.wakePromptAt)) n = n.copy(wakePromptAt = s.wakePromptAt, wakeRingAt = s.wakeRingAt,
                wakeOccurrence = s.wakeOccurrence, wakeCount = s.wakeCount)
            states[a.id] = n
        }
        val alarms = x.alarms.map { a ->
            val st = states[a.id]!!
            val holds = st.snoozeUntil != 0L || st.wakeRingAt != 0L || st.wakePromptAt != 0L
            val gone = !holds && zone != null && a.oneOff && a.enabled && (try { Engine.nextOccurrence(a, now, zone) } catch (t: Throwable) { null }) == null
            if (gone) a.copy(enabled = false) else a
        }
        val active = if (confirmed) emptyList() else x.active.filter { it.firedAt in (now - KEEP_WINDOW_MS)..now }
        return x.copy(alarms = alarms, states = states, active = active, test = null, lastTest = null, upcomingHidden = "")
    }

    /** The log entry for a finished restore (by = "restore", action RESTORE; not undoable). */
    fun changeOf(report: RestoreReport, mode: RestoreMode, now: Long): Change = Change(
        seq = 0, at = now, by = "restore", action = ChangeAction.RESTORE,
        note = "restore:${mode.name.lowercase()} added=${report.added} removed=${report.removed} kept=${report.keptExisting} off=${report.restoredOff}" +
            (if (report.daysOffRestored) " daysOff" else "") + (if (report.settingsRestored) " settings" else ""),
    )
}
