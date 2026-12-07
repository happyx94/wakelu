package com.lulabs.wakelu.data

import com.lulabs.wakelu.alarm.SetAlarmRules
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingOutcome
import java.time.ZoneId

/*
 * Wakelu 0.1.1 vc8 (lane A4, R5-N1): PURE rule (engine + StoreData only, no android.*) for switching a group OFF while
 * one of its alarms rings. JVM-tested in App2Test.kt; AlarmRepo.setGroupEnabled / saveGroup call
 * it inside their mutation.
 *
 * vc7 only pruned such a ring (RepoOps.pruneActive): a one-off member stayed switched on with nothing pending, so
 * switching the group back on re-armed it for the next day (resumeGroup, R3-S3's rule). Now the ring is resolved the way
 * the ring screen's Dismiss resolves it (Engine.onRingResolved, through AlarmScheduler.resolvedSafe like Ringer.resolve),
 * so a one-off switches off as if dismissed and resumeGroup's `enabled` guard skips it.
 *
 * 0.2.0 fix lane F3 (R5-delta S2): + [rearmPassedOneOff], the 0.1.1 R3-S3 re-arm moved here out of AlarmRepo.resumeGroup
 * (pure: engine + StoreData + SetAlarmRules.staleDate, the engine calls injected), so deleteGroup uses the same rule.
 */
object GroupOffRules {
    /** The outcome a member's ring is resolved with: DISMISS — except a one-off WITH A SERIES gets DISMISS_STOP_SERIES
     *  (the ring screen's "Turn off the rest"). A plain DISMISS leaves the rest of that series pending
     *  (Engine.onRingResolved → switchOffIfDone keeps it on), the rest would pass while the group is off, and switching
     *  the group on would then re-arm it for the next day — R5-N1 again. A repeating alarm keeps plain DISMISS: its next
     *  day is unaffected, and switching the group back on during today's series still rings the rest of it (as vc7). */
    fun outcomeFor(a: Alarm): RingOutcome =
        if (a.days == 0 && a.series != null) RingOutcome.DISMISS_STOP_SERIES else RingOutcome.DISMISS

    /**
     * [d0] with every active ring (head or queued) of group [groupId]'s alarms resolved through [resolve] (production:
     * AlarmScheduler.resolvedSafe = Engine.onRingResolved, the call Ringer.resolve makes) with [outcomeFor] and removed
     * from the queue. Call it with the group as it is (still on), then switch the group off. Rings of other alarms are
     * untouched and keep their order. Returns the new data and the rings that ended (the caller stops a fallback ring's
     * backup notification / direct playback, as Ringer.resolve does).
     */
    fun resolveMemberRings(d0: StoreData, groupId: Long,
                           resolve: (Alarm, AlarmGroup?, AlarmState, Ring, RingOutcome) -> Pair<Alarm, AlarmState>): Pair<StoreData, List<ActiveRing>> {
        if (groupId == 0L || d0.active.isEmpty()) return d0 to emptyList()
        var d = d0
        val ended = ArrayList<ActiveRing>()
        for (ar in d0.active) {
            val a = d.alarm(ar.ring.alarmId) ?: continue
            if (a.groupId != groupId || a.isTest) continue
            val (a1, s1) = resolve(a, d.groupOf(a), d.state(a.id), ar.ring, outcomeFor(a))
            d = d.withAlarm(a1).withState(s1).copy(active = d.active.filter { it.key != ar.key })
            ended.add(ar)
        }
        return d to ended
    }

    /**
     * 0.1.1 R3-S3 (+ R5c N-5); since 0.2.0 fix lane F3 (R5-delta S2) the ONE rule for both ways a member of a switched-off
     * group becomes active again: the group is switched back on (AlarmRepo.resumeGroup) or deleted while off with its
     * alarms kept (AlarmRepo.deleteGroup). Call it after the member's RepoOps.groupEnabled, on data where the member
     * already has its new group (the group on, or none).
     *
     * A switched-on, non-test, unpaused, unskipped ONE-OFF with no pending ring (its time passed while the group was off
     * and it never rang in this arming) would show ON with a day label but never ring. So, as when a one-off is switched
     * on (AlarmRepo.setEnabled), a stale set date is cleared and it is re-armed through [enable] (production:
     * RepoOps.enabled = Engine.onEnabled) at the next h:mm, the day its card shows.
     *
     * Left as it is (null): ringing right now ([ringing]), off, repeating, test, paused, a skipOccurrence set, a
     * still-pending HOURLY one-ring skip (skipRingAt > now: re-arming would clear it; a spent skipRingAt <= now doesn't
     * count), or a ring still pending ([pending], production AlarmScheduler.pendingSafe; an engine error there reads as
     * "no ring", so it is re-armed: when in doubt, it rings). [pending] is asked last (only for a candidate).
     * Returns the new data and whether the set date was cleared. Pure.
     */
    fun rearmPassedOneOff(d: StoreData, id: Long, ringing: Set<Long>, now: Long, zone: ZoneId,
                          pending: (StoreData, Alarm) -> Ring?,
                          enable: (Alarm, AlarmState, Long) -> Pair<Alarm, AlarmState>): Pair<StoreData, Boolean>? {
        val a = d.alarm(id) ?: return null
        if (!a.enabled || a.days != 0 || a.isTest || a.pausedUntil != null || a.skipOccurrence != 0L || a.skipRingAt > now ||
            a.id in ringing || pending(d, a) != null) return null
        val a1 = if (SetAlarmRules.staleDate(a, now, zone)) a.copy(date = null) else a
        val (a2, s2) = enable(a1, d.state(a.id), now)
        return d.withAlarm(a2).withState(s2) to (a1.date != a.date)
    }
}
