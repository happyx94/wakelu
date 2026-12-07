package com.lulabs.wakelu.data

import com.lulabs.wakelu.R
import android.content.Context
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.Notifs
import com.lulabs.wakelu.alarm.Ringer
import com.lulabs.wakelu.alarm.SetAlarmRules
import com.lulabs.wakelu.engine.Engine
import java.time.LocalDate
import java.time.ZoneId

/*
 * The one data API for UI, widgets, notifications and intents. CONTRACT FILE: the coordinator froze these
 * signatures; lane B (alarm core) implements the bodies (and may add functions).
 *
 * Every mutation: applies the matching Engine transition, persists atomically to device-protected storage,
 * re-arms AlarmManager (AlarmScheduler), refreshes the upcoming notification, calls WidgetUpdater.updateAll(ctx),
 * then notifies listeners on the main thread. Calls are cheap and synchronous (small JSON file, in-memory cache);
 * they may be called from the main thread and from receivers.
 */
data class Snapshot(
    val alarms: List<Alarm>,
    val groups: List<AlarmGroup>,
    val states: Map<Long, AlarmState>,
    val settings: AppSettings,
)

/** One alarm for display, with its next ring (null = off / finished / group off) and whether that ring is late-pending. */
data class AlarmView(
    val alarm: Alarm,
    val group: AlarmGroup?,
    val state: AlarmState,
    val next: Ring?,
    /** The skipped base occurrence, if a skip is active (alarm.skipOccurrence > now). */
    val skipped: Long?,
    /** Paused until this local date (only when it is after today). */
    val pausedUntil: LocalDate?,
    /** 0.2: the base occurrence the days-off calendar skips next (Engine.dayOffSkip), shown "Skips Thu · day off". */
    val dayOffSkip: Long? = null,
    /** 0.2: the one ring an HOURLY skip drops (alarm.skipRingAt > now), shown "Skips 1:00 AM". */
    val skipRing: Long? = null,
) {
    /** 0.2 ruling (5): a skip is pending → offer "Cancel skip", never a second "Skip next". */
    val skipPending: Boolean get() = skipped != null || skipRing != null
}

object AlarmRepo {
    fun snapshot(ctx: Context): Snapshot {
        val d = Store.read(ctx)
        return Snapshot(d.alarms, d.groups, d.states, d.settings)
    }

    /** Every alarm (isTest ones excluded unless [includeTest]) as AlarmView, computed at [now] in the current zone,
     *  in the order of settings.sortMode (0 = next ring first, alarms that are off after those that ring).
     *  R5c N-12: [only] limits the work to the rows a caller needs (the widget's switch reads one alarm / one group). */
    fun views(ctx: Context, now: Long = System.currentTimeMillis(), includeTest: Boolean = false,
              only: ((Alarm) -> Boolean)? = null): List<AlarmView> {
        val d = Store.read(ctx)
        val zone = AlarmScheduler.zone()
        val today = LocalDate.now(zone)
        val list = d.alarms.filter { (includeTest || !it.isTest) && (only == null || only(it)) }.map { a ->
            val next = if (a.isTest) d.test?.takeIf { it.alarmId == a.id && !it.fired }?.let { AlarmScheduler.testRing(it) }
            else AlarmScheduler.pendingSafe(d, a, zone)
            val off = if (a.isTest) null else try { X02Engine.dayOffSkip(d, a, d.state(a.id), now, zone) } catch (t: Throwable) { null }
            AlarmView(a, d.groupOf(a), d.state(a.id), next,
                a.skipOccurrence.takeIf { it > now }, a.pausedUntil?.takeIf { it.isAfter(today) },
                dayOffSkip = off, skipRing = a.skipRingAt.takeIf { it > now })
        }
        val tod = compareBy<AlarmView>({ it.alarm.hour * 60 + it.alarm.minute }, { it.alarm.id })
        return when (d.settings.sortMode) {
            1 -> list.sortedWith(tod)
            2 -> list.sortedWith(compareBy<AlarmView>({ it.alarm.order }, { it.alarm.id }))
            else -> list.sortedWith(compareBy<AlarmView>({ if (it.next == null) 1 else 0 }, { it.next?.at ?: 0L })
                .thenComparing(tod))
        }
    }

    /** The next ring over all alarms (tests included), or null. */
    fun nextRing(ctx: Context, now: Long = System.currentTimeMillis()): Pair<Alarm, Ring>? =
        AlarmScheduler.nextRing(Store.read(ctx), AlarmScheduler.zone())

    fun alarm(ctx: Context, id: Long): Alarm? = Store.read(ctx).alarm(id)
    fun group(ctx: Context, id: Long): AlarmGroup? = Store.read(ctx).group(id)

    /** Insert (alarm.id == 0 -> a new id is assigned) or update. Returns the stored alarm. */
    fun save(ctx: Context, alarm: Alarm): Alarm {
        var out = alarm
        RepoOps.mutate(ctx, "save") { d0, now -> val (d, a) = saveTx(d0, alarm, now); out = a; d }
        return out
    }

    /** 0.2: the pure body of [save] (also runs Op.Create / Op.Update for outside changes). */
    internal fun saveTx(d0: StoreData, alarm: Alarm, now: Long): Pair<StoreData, Alarm> {
        var out = alarm
        val d = run {
            val old = if (alarm.id != 0L) d0.alarm(alarm.id) else null
            if (old == null) {
                val (id, d1) = if (alarm.id != 0L) alarm.id to d0 else d0.allocId()
                val order = if (alarm.order != 0) alarm.order else (d1.alarms.maxOfOrNull { it.order } ?: -1) + 1
                val base = alarm.copy(id = id, order = order, createdAt = if (alarm.createdAt > 0) alarm.createdAt else now)
                var (a, s) = RepoOps.created(base, now)
                if (!a.enabled) { val p = RepoOps.disabled(a, s); a = p.first.copy(enabled = false); s = p.second }
                out = a
                d1.withAlarm(a).withState(s)
            } else {
                val (a, s) = RepoOps.edited(d0, old, alarm, d0.state(alarm.id), now)
                val (a2, s2) = if (old.enabled && !a.enabled) RepoOps.disabled(a, s) else a to s
                out = a2
                d0.withAlarm(a2).withState(s2)
            }
        }
        return d to out
    }

    fun delete(ctx: Context, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        RepoOps.mutate(ctx, "delete") { d, _ -> d.withoutAlarms(ids) }
        clearMissed(ctx, ids)
    }

    fun setEnabled(ctx: Context, id: Long, on: Boolean) = setEnabled(ctx, listOf(id), on)

    /** Same as setEnabled for many alarms (one persist + one re-arm).
     *  0.1.1 (lane A2): switching ON a one-off whose set date has passed (it already rang on that date) clears the date,
     *  so it rings at the next h:mm — the day its card shows (DisplayRules.oneOffDate). 0.1.0 left it "on" with no
     *  ring at all. Same rule as the editor's EditLogic.normalizeLoaded. */
    fun setEnabled(ctx: Context, ids: Collection<Long>, on: Boolean) {
        RepoOps.mutate(ctx, if (on) "enable" else "disable") { d0, now -> setEnabledTx(d0, ids, on, now) }
    }

    /** 0.2: the pure body of [setEnabled] (also runs Op.SetEnabled). */
    internal fun setEnabledTx(d0: StoreData, ids: Collection<Long>, on: Boolean, now: Long): StoreData {
        return run {
            var d = d0
            val zone = AlarmScheduler.zone()
            for (id in ids) {
                val a0 = d.alarm(id) ?: continue
                if (a0.enabled == on) continue
                val a = if (on && SetAlarmRules.staleDate(a0, now, zone)) a0.copy(date = null) else a0
                val (a2, s2) = if (on) RepoOps.enabled(a, d.state(id), now) else RepoOps.disabled(a, d.state(id))
                d = d.withAlarm(a2).withState(s2)
            }
            d
        }
    }

    // R5c N-1 (lane A2): the 0.1.1 makeRing is deleted (dead since 0.2: SET_ALARM's "make it ring" runs through
    // External in AlarmIntentActivity; the old path called the off-less SetAlarmRules.madeToRing). The pure
    // SetAlarmRules.madeToRing and the constant below stay only because the 0.1.1 regression test
    // App2Test.kt still references them; nothing in the 0.2 app calls either.

    /** vc8 (lane A4, R5-N2): the deleted makeRing's "busy, nothing changed" answer. Never a real ring. No 0.2 caller. */
    val MAKE_RING_BUSY: Ring = Ring(alarmId = -1L, at = Long.MIN_VALUE, occurrence = Long.MIN_VALUE, index = Int.MIN_VALUE, kind = RingKind.MAIN)

    /** Ids a SET_ALARM must not match (SetAlarmRules.busyOneOff, R3 M1/S1), read from the store at [now].
     *  vc8 (lane A4, R5-N3): pending rings are computed for one-offs only (SetAlarmRules.busyIds). */
    fun setAlarmBusy(ctx: Context, now: Long): Set<Long> {
        val d = Store.read(ctx)
        val zone = AlarmScheduler.zone()
        val ringing = d.active.mapTo(HashSet()) { it.ring.alarmId }
        return SetAlarmRules.busyIds(d.alarms, ringing, now) { AlarmScheduler.pendingSafe(d, it, zone) }
    }

    /** The next ring of [id] as the list shows it (AlarmView.next), or null. */
    fun nextOf(ctx: Context, id: Long): Ring? {
        val d = Store.read(ctx)
        val a = d.alarm(id) ?: return null
        return AlarmScheduler.pendingSafe(d, a, AlarmScheduler.zone())
    }

    /** Skip the next ring of a repeating alarm (a one-off is switched off instead). false = nothing to skip. */
    fun skipNext(ctx: Context, id: Long): Boolean {
        var ok = false
        RepoOps.mutate(ctx, "skip") { d0, now -> val (d, r) = skipNextTx(d0, id, now); ok = r; d }
        return ok
    }

    /** 0.2: the pure body of [skipNext] (also runs Op.SkipNext); off = d.daysOff at every engine call. */
    internal fun skipNextTx(d: StoreData, id: Long, now: Long): Pair<StoreData, Boolean> {
        val a = d.alarm(id) ?: return d to false
        val zone = AlarmScheduler.zone()
        val s = d.state(id)
        // Ruling (5) / R5b M2: never a second skip over a pending one (a 2nd tap would silently un-skip the first);
        // the UI offers "Cancel skip" instead, so this only refuses a race (caller shows "Already skipping …").
        if (skipBlockedAt(a, now) != null) return d to false
        return if (a.oneOff && !X02Engine.isHourlyOneOff(a)) {
            val ring = AlarmScheduler.pendingSafe(d, a, zone) ?: return d to false
            if (!X02Engine.canDismissUpcoming(d, a, ring, now, zone)) return d to false
            val (a2, s2) = try { X02Engine.dismissUpcoming(d, a, ring, now, zone) } catch (t: Throwable) { RepoOps.disabled(a, s) }
            d.withAlarm(a2).withState(s2) to true
        } else {
            // Repeating, or a one-off HOURLY series (R5b M2: passes over ONE ring). Coordinator (lane A F1): the
            // state-aware skip also settles the watermark, so a passed skip can never turn into a late/missed ring.
            val (a2, s2) = try { X02Engine.skipNext(d, a, now, zone) } catch (t: Throwable) { Log.e(TAG, "engine skipNext failed: $t"); null }
                ?: return d to false
            // R5-final M1 (coordinator, Phase B): a one-off HOURLY series whose remaining rings are now all skipped is
            // finished — switch it off (Engine.skipNext KDoc; same rule as ExternalRun), judged on the NEW state, so it
            // never sits ON with nothing left to ring.
            val finished = a2.oneOff && try {
                Engine.isFinished(a2, d.groupOf(a2), s2, zone, d.daysOff)
            } catch (t: Throwable) { Log.e(TAG, "engine isFinished failed: $t"); false }
            val (a3, s3) = if (finished) RepoOps.disabled(a2, s2) else a2 to s2
            d.withAlarm(a3).withState(s3) to true
        }
    }

    /** 0.2: the instant of a still-pending skip of [a] (skipRingAt / skipOccurrence after [now]), else null. */
    fun skipBlockedAt(a: Alarm, now: Long): Long? = when {
        a.skipRingAt > now -> a.skipRingAt
        a.skipOccurrence > now -> a.skipOccurrence
        else -> null
    }

    fun cancelSkip(ctx: Context, id: Long) {
        RepoOps.mutate(ctx, "cancel-skip") { d, now -> cancelSkipTx(d, id, now) }
    }

    /** 0.2: the pure body of [cancelSkip] (also runs Op.CancelSkip); clears skipRingAt too. */
    internal fun cancelSkipTx(d: StoreData, id: Long, now: Long): StoreData {
        val a = d.alarm(id) ?: return d
        // R5b S2: state-aware settle (a ring that was already due still rings). Fallback: field change only, watermark
        // untouched (when in doubt, it rings).
        val (a2, s2) = try { X02Engine.cancelSkip(d, a, now, AlarmScheduler.zone()) }
            catch (t: Throwable) { Log.e(TAG, "engine cancelSkip failed: $t"); a.copy(skipOccurrence = 0, skipRingAt = 0) to d.state(id) }
        return d.withAlarm(a2).withState(s2)
    }

    /** Pause until [until] (null = resume) for every id. */
    fun pauseUntil(ctx: Context, ids: Collection<Long>, until: LocalDate?) {
        RepoOps.mutate(ctx, if (until == null) "resume" else "pause") { d0, now -> pauseTx(d0, ids, until, now) }
    }

    /** 0.2: the pure body of [pauseUntil] (also runs Op.Pause). */
    internal fun pauseTx(d0: StoreData, ids: Collection<Long>, until: LocalDate?, now: Long): StoreData {
        return run {
            var d = d0
            for (id in ids) {
                val a = d.alarm(id) ?: continue
                // Coordinator (lane A F1): state-aware pause/resume settles the watermark (paused-over occurrences
                // never come back as late/missed rings).
                // R5b S2: + group / calendar aware (off = d.daysOff); also clears a pending wake-up check (N1).
                val (a2, s1) = try { X02Engine.pause(d, a, until, now, AlarmScheduler.zone()) }
                    catch (t: Throwable) {
                        Log.e(TAG, "engine pause failed: $t")
                        val s0 = d.state(id)
                        a.copy(pausedUntil = until) to (if (until != null) s0.copy(wakePromptAt = 0, wakeRingAt = 0) else s0)
                    }
                // R1 S5: pausing also cancels a pending snooze (the UI says "paused", so nothing may ring).
                val s2 = if (until != null && s1.snoozeUntil > now) s1.copy(snoozeUntil = 0L) else s1
                d = d.withAlarm(a2).withState(s2)
            }
            d
        }
    }

    /** Insert (id == 0) or update a group. */
    fun saveGroup(ctx: Context, g: AlarmGroup): AlarmGroup {
        var out = g
        var ended: List<ActiveRing> = emptyList()
        RepoOps.mutate(ctx, "save-group", committed = { app -> endRings(app, ended) }) { d0, now ->
            val old = if (g.id != 0L) d0.group(g.id) else null
            if (old == null) {
                val (id, d1) = if (g.id != 0L) g.id to d0 else d0.allocId()
                out = g.copy(id = id, order = if (g.order != 0) g.order else (d1.groups.maxOfOrNull { it.order } ?: -1) + 1)
                d1.withGroup(out)
            } else {
                out = g
                when {
                    !old.enabled && g.enabled -> resumeGroup(d0.withGroup(g), g.id, now)
                    // vc8 R5-N1 (end the members' active rings) + 0.2 (cancel their pending wake-up checks)
                    old.enabled && !g.enabled -> groupWakeOff(groupOff(d0, g.id, now) { ended = it }, g.id).withGroup(g)
                    else -> d0.withGroup(g)
                }
            }
        }
        return out
    }

    /** vc8 (lane A4, R5-N1): group [groupId] is being switched off (still on in [d0]): its members' active rings are
     *  resolved as dismissed (GroupOffRules → AlarmScheduler.resolvedSafe = Engine.onRingResolved, Ringer.resolve's
     *  call) instead of only being pruned, so a ringing one-off switches off and switching the group on doesn't re-arm
     *  it for tomorrow. [onEnded] gets the ended rings for [endRings]. The caller switches the group off. */
    private fun groupOff(d0: StoreData, groupId: Long, now: Long, onEnded: (List<ActiveRing>) -> Unit): StoreData {
        val zone = AlarmScheduler.zone()
        val (d, ended) = GroupOffRules.resolveMemberRings(d0, groupId) { a, g, s, ring, outcome ->
            AlarmScheduler.resolvedSafe(d0, a, s, ring, outcome, now, zone)   // 0.2 facade form (off = d0.daysOff; g = d0.groupOf(a))
        }
        for (ar in ended) {
            val a = d.alarm(ar.ring.alarmId)
            Log.i(TAG, "group-off: ring ${ar.key} resolved as ${a?.let { GroupOffRules.outcomeFor(it) }} " +
                "(one-off=${a?.oneOff}, enabled after=${a?.enabled}, fallback=${ar.fallback})")
        }
        onEnded(ended)
        return d
    }

    /** vc8 (lane A4, R5-N1): what Ringer.resolve does after its write for a ring that ended, before its re-arm and
     *  ensureRinging: a FALLBACK ring's backup notification, its auto-silence alarm and its direct playback stop. The rest
     *  comes from RepoOps.after, as for every mutation: re-arm, Ringer.ensureRinging (RingService.sync → stops the sound
     *  and removes the ringing notification, or starts the next queued ring) and notifyChanged (widgets + repo
     *  listeners — RingActivity listens and closes when the queue is empty). */
    private fun endRings(app: Context, ended: List<ActiveRing>) {
        if (ended.none { it.fallback }) return
        Notifs.cancelFallback(app)
        AlarmScheduler.cancelFallbackTimeout(app)
        Ringer.stopDirect()
    }

    /** Group switched back on: members resume from [now] (nothing that passed while it was off rings late).
     *  0.1.1 (R3 S3): a switched-on one-off member whose ring passed while the group was off would show ON with a day
     *  label but never ring; the same rule as switching a one-off on (setEnabled) applies — a stale date is cleared and
     *  it rings at the next h:mm, the day its card shows. Paused / skipped / ringing members are left as they are.
     *  R5c N-5: "skipped" also covers a still-pending HOURLY one-ring skip (skipRingAt > now) — re-arming through
     *  RepoOps.enabled would clear it, so such a member is left as it is too (a spent skipRingAt ≤ now doesn't count).
     *  0.2 (lane L0-E, the 0.1.1 A4 gap): members go through RepoOps.groupEnabled (Engine.onGroupEnabled) instead of
     *  resumed: a one-off that ALREADY RANG in this arming (e.g. snoozed when the group went off, the snooze passing
     *  while it was off) and has nothing left to ring is switched off — as if that snooze had been dismissed, the end
     *  state vc8 R5-N1 gives a one-off that was ringing at group-off — instead of being re-armed below for the next
     *  h:mm. A one-off that never rang keeps R3-S3's re-arm; a snooze / ring still ahead keeps ringing; a member with an
     *  active ring right now keeps plain resumed (never switched off under a ringing screen).
     *  0.2.0 fix lane F3 (R5-delta S2): the R3-S3 re-arm is [rearmPassedOneOff] (GroupOffRules.rearmPassedOneOff, same
     *  conditions), shared with deleteGroup's switched-off branch so both paths behave identically. */
    private fun resumeGroup(d0: StoreData, groupId: Long, now: Long): StoreData {
        var d = d0
        val zone = AlarmScheduler.zone()
        val ringing = d0.active.mapTo(HashSet()) { it.ring.alarmId }
        for (a0 in d0.alarms) if (a0.groupId == groupId) {
            if (a0.id in ringing) d = d.withState(RepoOps.resumed(d.state(a0.id), now))   // ringing now: never switched off here
            else {
                val (aOn, sOn) = RepoOps.groupEnabled(d, a0, d.state(a0.id), now)
                d = d.withAlarm(aOn).withState(sOn)
                if (a0.enabled && !aOn.enabled) { Log.i(TAG, "group-on: one-off alarm=${a0.id} rang before its group went off and has nothing left (switched off)"); continue }
            }
            d = rearmPassedOneOff(d, a0.id, ringing, now, zone, "group-on")
        }
        return d
    }

    /** 0.2.0 fix lane F3 (R5-delta S2): the 0.1.1 R3-S3 re-arm (GroupOffRules.rearmPassedOneOff: a switched-on one-off
     *  member with no pending ring gets a stale date cleared and is re-armed at the next h:mm through RepoOps.enabled)
     *  for member [id] of a group that was off and is active again: switched on ([resumeGroup]) or deleted with its
     *  alarms kept ([deleteGroup]). [why] = the log prefix. Unchanged data when the rule leaves the member as it is. */
    private fun rearmPassedOneOff(d: StoreData, id: Long, ringing: Set<Long>, now: Long, zone: ZoneId, why: String): StoreData {
        val (d2, dateCleared) = GroupOffRules.rearmPassedOneOff(d, id, ringing, now, zone,
            pending = { dd, a -> AlarmScheduler.pendingSafe(dd, a, zone) },
            enable = { a, s, t -> RepoOps.enabled(a, s, t) }) ?: return d
        Log.i(TAG, "$why: one-off alarm=$id re-armed at the next h:mm (date cleared=$dateCleared)")
        return d2
    }

    /** 0.2: group switched OFF → Engine.onGroupDisabled for every member (pending wake-up checks cancelled: no prompt,
     *  no re-ring; SPEC §4 "never stray"). */
    private fun groupWakeOff(d0: StoreData, groupId: Long): StoreData {
        var d = d0
        for (a in d0.alarms) if (a.groupId == groupId) d = d.withState(RepoOps.groupDisabled(d.state(a.id)))
        return d
    }

    /** Delete a group: its alarms are deleted too when [withAlarms], otherwise they move to "no group".
     *  0.2.0 (R5-delta2 N3, lane EZ): the member list is taken INSIDE the transaction (from d0, under Store.lock).
     *  Read before it, an alarm added to the group in the gap was missed: not deleted with it, and not re-armed by
     *  rearmPassedOneOff when the group was off. No new lock: RepoOps.mutate's Store.update as before. */
    fun deleteGroup(ctx: Context, id: Long, withAlarms: Boolean) {
        var deleted: List<Long> = emptyList()
        RepoOps.mutate(ctx, "delete-group") { d0, now ->
            val members = d0.alarms.filter { it.groupId == id }.map { it.id }
            val d = d0.copy(groups = d0.groups.filter { it.id != id })
            if (withAlarms) { deleted = members; d.withoutAlarms(members) }
            else {
                val wasOff = d0.group(id)?.enabled == false
                var d2 = d.copy(alarms = d.alarms.map { if (it.groupId == id) it.copy(groupId = 0) else it })
                // Leaving a switched-off group must not make its missed past rings fire late.
                // 0.2 (lane L0-E, A4 gap): leaving it = its members are active again, so the same rule as group-on —
                // a one-off that already rang in this arming with nothing left (its snooze passed while the group was
                // off) is switched off instead of ringing again at the next h:mm. Ringing members keep plain resumed.
                // 0.2.0 fix lane F3 (R5-delta S2): + group-on's R3-S3 re-arm (the shared rearmPassedOneOff): a one-off
                // whose time passed while the group was off (it never rang) used to stay ON "Tomorrow" with no ring.
                if (wasOff) {
                    val zone = AlarmScheduler.zone()
                    val ringing = d0.active.mapTo(HashSet()) { it.ring.alarmId }
                    for (m in members) {
                        val am = d2.alarm(m) ?: continue
                        if (m in ringing) { d2 = d2.withState(RepoOps.resumed(d2.state(m), now)); continue }
                        val (aOn, sOn) = RepoOps.groupEnabled(d2, am, d2.state(m), now)
                        d2 = d2.withAlarm(aOn).withState(sOn)
                        if (am.enabled && !aOn.enabled) { Log.i(TAG, "delete-group: one-off alarm=$m rang before its group went off and has nothing left (switched off)"); continue }
                        d2 = rearmPassedOneOff(d2, m, ringing, now, zone, "delete-group")
                    }
                }
                d2
            }
        }
        if (withAlarms) clearMissed(ctx, deleted)
    }

    fun setGroupEnabled(ctx: Context, id: Long, on: Boolean) {
        var ended: List<ActiveRing> = emptyList()
        RepoOps.mutate(ctx, if (on) "group-on" else "group-off", committed = { app -> endRings(app, ended) }) { d, now ->
            val g = d.group(id) ?: return@mutate d
            if (g.enabled == on) return@mutate d
            if (on) resumeGroup(d.withGroup(g.copy(enabled = true)), id, now)
            else groupWakeOff(groupOff(d, id, now) { ended = it }, id).withGroup(g.copy(enabled = false))   // vc8 (lane A4, R5-N1) + 0.2
        }
    }

    fun setGroupCollapsed(ctx: Context, id: Long, collapsed: Boolean) {
        RepoOps.mutate(ctx, "group-collapse", rearm = false) { d, _ ->
            val g = d.group(id) ?: return@mutate d
            d.withGroup(g.copy(collapsed = collapsed))
        }
    }

    /** Custom order: the given ids get order 0..n-1 (alarm ids and group ids share one id space). */
    fun reorder(ctx: Context, idsInOrder: List<Long>) {
        val pos = HashMap<Long, Int>()
        idsInOrder.forEachIndexed { i, id -> pos[id] = i }
        RepoOps.mutate(ctx, "reorder", rearm = false) { d, _ ->
            d.copy(alarms = d.alarms.map { a -> pos[a.id]?.let { a.copy(order = it) } ?: a },
                groups = d.groups.map { g -> pos[g.id]?.let { g.copy(order = it) } ?: g })
        }
    }

    fun settings(ctx: Context): AppSettings = Store.read(ctx).settings
    fun updateSettings(ctx: Context, s: AppSettings) {
        RepoOps.mutate(ctx, "settings") { d, _ -> d.copy(settings = s) }
    }

    /** Alarm check "Test alarm": a one-off isTest alarm ringing in [seconds] s with the default tone at the given
     *  volume (it deletes itself after it rings and is resolved). Returns its id. */
    fun createTestAlarm(ctx: Context, seconds: Int = 10, volume: Int = 70, vibrate: Boolean = true): Long {
        var newId = 0L
        RepoOps.mutate(ctx, "test-alarm") { d0, now ->
            val d = d0.withoutAlarms(d0.alarms.filter { it.isTest }.map { it.id })
            val (id, d1) = d.allocId()
            newId = id
            val at = now + seconds.coerceAtLeast(1) * 1000L
            val t = java.time.Instant.ofEpochMilli(at).atZone(AlarmScheduler.zone())
            val a = Alarm(id = id, hour = t.hour, minute = t.minute, date = t.toLocalDate(), enabled = true,
                armedAt = now, sound = "", volume = volume.coerceIn(0, 100), vibrate = vibrate, snoozeMin = 0,
                snoozeMax = 0, gradualSec = 0, createdAt = now, isTest = true)
            Log.i(TAG, "test alarm id=$id in ${seconds}s volume=$volume vibrate=$vibrate")
            d1.withAlarm(a).withState(AlarmState(alarmId = id, watermark = now)).copy(test = TestInfo(id, at), lastTest = null)
        }
        return newId
    }

    /** Delete every isTest alarm (cleanup). */
    fun deleteTestAlarms(ctx: Context) {
        RepoOps.mutate(ctx, "delete-tests") { d, _ -> d.withoutAlarms(d.alarms.filter { it.isTest }.map { it.id }) }
    }

    /** Called (main thread) after any change, from any source (UI, widget, notification, receiver). */
    fun addListener(l: () -> Unit) { RepoOps.listeners.add(l) }
    fun removeListener(l: () -> Unit) { RepoOps.listeners.remove(l) }

    // ---------------------------------------------------------------- lane B additions (public, used by alarm/ui/widgets)

    /** Widgets + listeners after a change made outside the mutators (ring start/stop, receivers). */
    fun notifyChanged(ctx: Context) = RepoOps.notifyChanged(ctx)

    /** Skip / dismiss the upcoming ring of [id]. SPEC §8 second amendment: for a repeating alarm the ONLY callers are
     *  the upcoming notification's action (NotificationActionReceiver ACTION_SKIP / ACTION_DISMISS_NOW, lead ≤ 60 min)
     *  and — with [onlyKind] = SNOOZE — the list card's "Dismiss now" of a pending snooze; every other skip entry point
     *  uses [skipNext] / ExternalChange.SkipNext / [skipUpcomingRing]. When [expectedAt] > 0 it only acts if the
     *  alarm's next ring is still that instant; [onlyKind] != null: only if that ring is of that kind. A ringing alarm
     *  is not touched here (use Ringer.resolve). false = nothing done. */
    fun dismissUpcoming(ctx: Context, id: Long, expectedAt: Long = 0, onlyKind: RingKind? = null): Boolean {
        var ok = false
        var blockedAt = 0L
        RepoOps.mutate(ctx, "dismiss-upcoming") { d, now ->
            val a = d.alarm(id) ?: return@mutate d
            if (a.isTest || d.active.any { it.ring.alarmId == id }) return@mutate d
            val zone = AlarmScheduler.zone()
            val ring = AlarmScheduler.pendingSafe(d, a, zone) ?: return@mutate d
            if (expectedAt > 0 && ring.at != expectedAt) return@mutate d
            if (onlyKind != null && ring.kind != onlyKind) return@mutate d
            // R5b M2 / ruling (5): never replace a pending skip (the skipped ring would ring again).
            X02Engine.dismissBlocker(d, a, ring, now)?.let { b -> blockedAt = b; return@mutate d }
            val (a2, s2) = try { X02Engine.dismissUpcoming(d, a, ring, now, zone) } catch (t: Throwable) {
                Log.e(TAG, "engine dismissUpcoming failed: $t")
                return@mutate d
            }
            ok = true
            Log.i(TAG, "upcoming dismissed alarm=$id at=${ring.at} kind=${ring.kind}")
            d.withAlarm(a2).withState(s2)
        }
        if (blockedAt != 0L) Log.i(TAG, "dismiss refused alarm=$id: skip pending at $blockedAt (cancel it first)")
        return ok
    }

    /** Sunrise screen's "Skip this alarm" (X02Host.skipUpcoming): skip the MAIN ring of [id] at [expectedAt] if that is
     *  still its pending ring and it isn't ringing. Repeating / HOURLY one-off → the state-aware skipNext (refuses an
     *  active skip, SPEC §8 second amendment); a plain one-off → dismissUpcoming (one-offs are allowed). */
    fun skipUpcomingRing(ctx: Context, id: Long, expectedAt: Long): Boolean {
        var ok = false
        RepoOps.mutate(ctx, "skip-upcoming") { d, now ->
            val a = d.alarm(id) ?: return@mutate d
            if (a.isTest || d.active.any { it.ring.alarmId == id }) return@mutate d
            val ring = AlarmScheduler.pendingSafe(d, a, AlarmScheduler.zone()) ?: return@mutate d
            if (ring.at != expectedAt || ring.kind != RingKind.MAIN) return@mutate d
            val (d2, r) = skipNextTx(d, id, now)
            ok = r
            d2
        }
        return ok
    }

    /** The upcoming notification for ring ([id], [at]) was swiped away: don't re-post it for that ring. */
    fun hideUpcoming(ctx: Context, id: Long, at: Long) {
        Store.update(ctx) { d -> d.copy(upcomingHidden = "$id@$at") to Unit }
    }

    /** TIME_SET / TIMEZONE_CHANGED. R5c E3-1 (lane A2, engine lane E3 "phone-off" ruling): FIRST the same due-ring
     *  pass as boot / a RING (AlarmScheduler.fireDue: a ring due within the LATE window rings late, an older one is
     *  resolved MISSED and gets a Missed notice — one per alarm, E3-2), THEN the watermarks move to now − 2 min (rings
     *  due in the last 2 minutes still ring, so a network time correction racing an alarm can't swallow it), then
     *  RepoOps.after re-arms + ensureRinging. Before 0.2 the watermark move came first, so a ring that became due more
     *  than 2 min before the correction (phone booted after an alarm time, the network time arriving before the boot
     *  re-arm) was dropped with no notice — against Principle #1.
     *  - No prune is needed before fireDue: the E3 invariant "pruneStale never changes the pending ring" holds.
     *  - A backward jump never rings anything twice: nothing is due before the watermark, and the watermark only
     *    ever moves forward (Engine.onClockChanged = max(watermark, t)) EXCEPT a fresh arming (timing edit / switch
     *    on), which sets it to now (1.0 FXF F1: the alarm rings at the next time after now its definition gives, like
     *    a new alarm; a forward-then-back jump no longer strands an edited alarm with nothing armed). Only the user's
     *    own re-arming after a backward jump can ring a wall time the jumped clock already rang.
     *  - Consequence (accepted by the ruling): a forward jump of the clock or the zone past an alarm's time now rings it
     *    late (≤ LATE window) or posts a Missed notice, where 0.1 skipped it silently.
     *  0.2.0 (lane EZ, QA E7/E8): [zoneChanged] (TIMEZONE_CHANGED) settles the zone hop FIRST, before the due pass, in its
     *  own store transaction (ZoneHop.apply -> Engine.onZoneChanged per alarm: skips keep their wall-clock ring, the
     *  watermarks move only earlier, so the wall time jumped over rings late / is Missed instead of moving silently).
     *  TIME_SET (or the same zone, or an unknown previous zone) = the path above exactly. A failure keeps the alarms as
     *  they were (today's behaviour) and the due pass still runs.
     *  1.0 FXF F2 (QE-V RC2): the zone pass's Missed notices judge "· time zone changed" with
     *  EventGuards.missedByZoneChange: a wall-clock ring by its PRE-hop instant (ZoneHop.hopFrom, read in the settle
     *  transaction before the settle; unknown -> suffix), an absolute ring (snooze, wake-up check, pinned one-off, Test:
     *  ZoneHop.absoluteIds) by its own instant. TIME_SET keeps EventGuards.missedByClockChange on the ring's instant. */
    fun onClockChanged(ctx: Context, zoneChanged: Boolean = false) {
        // 1.0 FXF F2: the hop's previous zone + the absolute alarms, read in the settle transaction BEFORE the settle
        var hopFrom: java.time.ZoneId? = null; var hopTo: java.time.ZoneId? = null; var absolute: Set<Long> = emptySet()
        if (zoneChanged) {
            try {
                val zone = AlarmScheduler.zone()
                val now = System.currentTimeMillis()
                hopTo = zone
                Store.update(ctx) { d ->
                    try { hopFrom = ZoneHop.hopFrom(d, zone); absolute = ZoneHop.absoluteIds(d) } catch (t: Throwable) { }
                    ZoneHop.settle(d, zone, now) { Log.e(TAG, it) } to Unit
                }
                Log.i(TAG, "clock-changed: zone settled in ${zone.id}")
            } catch (t: Throwable) {
                Log.e(TAG, "clock-changed zone hop failed: ${t.javaClass.simpleName}: ${t.message} (alarms kept as they were)")
            }
        }
        try {
            try { Notifs.createChannels(ctx) } catch (t: Throwable) { }
            val r = AlarmScheduler.fireDue(ctx)
            // 1.0 FXB (OBS-1): a Missed notice from this pass says the zone / clock changed (the EZ rule stays as is).
            // 1.0 FXR (REL N2): only for rings the change skipped (the phone was up at their instant); a ring from before
            // the boot (phone off, network time arriving before the boot re-arm) gets no suffix.
            // 1.0 FXF F2: a zone change judges a wall-clock ring by its PRE-hop instant (unknown previous zone: suffix);
            // TIME_SET exactly as before.
            val wallNow = System.currentTimeMillis(); val up = android.os.SystemClock.elapsedRealtime()
            val to = hopTo
            Notifs.postMissedAll(ctx, r.missed, ctx.getString(if (zoneChanged) R.string.x10b_missed_zone else R.string.x10b_missed_clock)) {
                if (zoneChanged && to != null) com.lulabs.wakelu.alarm.EventGuards.missedByZoneChange(it, it.alarmId in absolute, hopFrom, to, wallNow, up)
                else com.lulabs.wakelu.alarm.EventGuards.missedByClockChange(it.at, wallNow, up)
            }
            Log.i(TAG, "clock-changed: due pass changed=${r.changed} missed=${r.missed.size}")
        } catch (t: Throwable) {
            Log.e(TAG, "clock-changed fireDue failed: ${t.javaClass.simpleName}: ${t.message} -> emergency notification")
            try { Notifs.postEmergency(ctx) } catch (e: Throwable) { }
        }
        RepoOps.mutate(ctx, "clock-changed") { d, now ->
            val t = now - Engine.ON_TIME_SLACK_MS
            d.copy(states = d.alarms.associate { a -> a.id to RepoOps.clockChanged(d.state(a.id), t) })
        }
    }

    /** Result of the last Alarm check test alarm (null = none yet / a new test is pending). */
    fun lastTestResult(ctx: Context): TestResult? = Store.read(ctx).lastTest

    /** When the pending test alarm will ring (epoch ms), or null when no test is waiting. */
    fun pendingTestAt(ctx: Context): Long? = Store.read(ctx).test?.takeIf { !it.fired }?.at

    /** True while a test alarm is ringing. */
    fun testRinging(ctx: Context): Boolean {
        val d = Store.read(ctx)
        val t = d.test ?: return false
        return t.fired && d.active.any { it.ring.alarmId == t.alarmId }
    }

    fun clearLastTest(ctx: Context) {
        Store.update(ctx) { d -> d.copy(lastTest = null) to Unit }
        RepoOps.notifyChanged(ctx)
    }

    private fun clearMissed(ctx: Context, ids: Collection<Long>) {
        try {
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            for (id in ids) nm.cancel(Notifs.TAG_MISSED, id.toInt())
        } catch (e: Exception) { }
    }

    private const val TAG = "Wakelu"
}
