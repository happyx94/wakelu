package com.lulabs.wakelu.data

import com.lulabs.wakelu.engine.Engine
import java.time.ZoneId

/*
 * 0.2.0 (lane EZ; QA-EMU E7/E8; coordinator rule in engine-zone-task.md, record engine-zone.md):
 * settle the store in the phone's current time zone. [StoreData.lastZone] = the zone the alarms were last settled in.
 * Callers hold Store.lock and write the result in the same lock, so the translation and the new lastZone always land
 * together: a hop is translated exactly once. Every Store transaction that judges or arms alarms settles first
 * ([settle]): AlarmRepo.onClockChanged (TIMEZONE_CHANGED, before its due pass), AlarmScheduler.fireDue (a ring that
 * fires before the broadcast arrives), AlarmScheduler.rearmLocked (a hop first seen at boot / a missed broadcast),
 * RepoOps.mutate (an edit made in the new zone before the broadcast: armed at now, never translated as old-zone time)
 * and (F9 NIT-1) Ringer.resolve (a ring answered before the first settle: it is still active, so it is passed as
 * `ringing`). X02Repo.preCheck (a display-only dry run) settles its in-memory read copy and never writes it.
 *  - lastZone "" or not a valid zone id (a 0.1 / early-0.2 store; reset after an Android backup restore) -> only the
 *    current zone is recorded: today's behaviour (rule 3: unknown previous zone).
 *  - the same zone (or another id with the same rules) -> only the id is recorded.
 *  - else Engine.onZoneChanged for every non-Test alarm, with that alarm's active ring (if any) as `ringing`. An
 *    exception keeps that alarm exactly as it was (today's behaviour: never fewer rings) and is reported through
 *    [onError]; the other alarms are still translated. A Test alarm, the Test info and the active rings are absolute.
 * Pure (no Android classes): returns [d] itself when nothing changes.
 */
object ZoneHop {
    fun apply(d: StoreData, to: ZoneId, now: Long, onError: (Long, Throwable) -> Unit = { _, _ -> }): StoreData {
        val id = to.id
        if (d.lastZone == id) return d
        val from = zoneOf(d.lastZone)
        if (from == null || from == to || sameRules(from, to)) return d.copy(lastZone = id)
        var out = d
        for (a in d.alarms) {
            if (a.isTest) continue
            val s = d.state(a.id)
            val ringing = d.active.firstOrNull { it.ring.alarmId == a.id }?.ring
            try {
                val (a2, s2) = Engine.onZoneChanged(a, s, from, to, now, ringing)
                if (a2 != a) out = out.withAlarm(a2)
                if (s2 != s) out = out.withState(s2)
            } catch (t: Throwable) {
                try { onError(a.id, t) } catch (e: Throwable) { }
            }
        }
        return out.copy(lastZone = id)
    }

    /** [apply] that never throws (every Store transaction that judges or arms alarms calls it first: RepoOps.mutate,
     *  AlarmScheduler.fireDue / rearmLocked, AlarmRepo.onClockChanged): a failure keeps [d] exactly as it was (today's
     *  behaviour) and is reported through [log]. */
    fun settle(d: StoreData, to: ZoneId, now: Long, log: (String) -> Unit): StoreData = try {
        apply(d, to, now) { id, t -> log("zone hop: alarm $id kept as it was: ${t.javaClass.simpleName}: ${t.message}") }
    } catch (t: Throwable) {
        try { log("zone hop failed: ${t.javaClass.simpleName}: ${t.message} (alarms kept as they were)") } catch (e: Throwable) { }
        d
    }

    /** 1.0 FXF F2: the zone a TIMEZONE_CHANGED pass hops FROM, read BEFORE [settle] in the same transaction: the zone
     *  [d] was last settled in, or null when it is unknown: "" / invalid (rule 3), or already [to] (another
     *  transaction - fireDue, rearmLocked, RepoOps.mutate, Ringer.resolve - settled this hop first, so the previous
     *  zone is gone). EventGuards.missedByZoneChange keeps the "· time zone changed" suffix for null. */
    fun hopFrom(d: StoreData, to: ZoneId): ZoneId? = zoneOf(d.lastZone)?.takeIf { it.id != to.id }

    /** 1.0 FXF F2: the alarms whose rings are ABSOLUTE instants in a hop ([apply] leaves them as they are): Test alarms
     *  and pinned one-offs (a one-off whose ring already fired in this arming: snoozeOccurrence != 0, the same test as
     *  Engine.onZoneChanged). Read BEFORE [settle]. */
    fun absoluteIds(d: StoreData): Set<Long> =
        d.alarms.filter { it.isTest || (it.oneOff && d.state(it.id).snoozeOccurrence != 0L) }.map { it.id }.toSet()

    /** The zone for a stored id, or null ("" / unknown / invalid id). */
    fun zoneOf(id: String): ZoneId? =
        if (id.isEmpty()) null else try { ZoneId.of(id) } catch (t: Throwable) { null }

    private fun sameRules(a: ZoneId, b: ZoneId): Boolean = try { a.rules == b.rules } catch (t: Throwable) { false }
}
