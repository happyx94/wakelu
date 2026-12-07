package com.lulabs.wakelu.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.Ringer
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.widget.WidgetUpdater
import java.util.concurrent.CopyOnWriteArrayList

/*
 * Mutation plumbing behind AlarmRepo (lane B). Every change: Engine transition (guarded: a throwing Engine falls
 * back to a minimal equivalent so the user's change is never lost) → persist atomically → drop active rings of
 * alarms that can no longer ring → re-arm → ring queue → widgets (guarded) → listeners on the main thread.
 */
internal object RepoOps {
    private const val TAG = "Wakelu"
    private val main = Handler(Looper.getMainLooper())
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** 0.2: [by] stamps provenance (X02Stamp: uuid, createdBy, updatedBy/updatedAt) on what [f] changed; with [log]
     *  one change-log entry per changed alarm is appended AFTER the store lock is released (never on the ring path).
     *  Outside changes (X02Repo.applyExternal) pass log = false and append External's own entry.
     *  [committed] (vc8, lane A4): runs after the write and BEFORE the re-arm / ring-queue sync, e.g. to stop a ring's
     *  fallback notification the way Ringer.resolve does before its ensureRinging (a failure there is logged only).
     *  [inLock] (R5c N-2): runs INSIDE the store critical section with the final data (after the stamp), right BEFORE
     *  the store commit — X02Repo appends an outside change's log entry there (lock order Store.lock → ChangeStore
     *  lock), so no other thread ever sees the change applied but unlogged, and a process death between the two writes
     *  leaves a logged change the store doesn't have (a retried requestId gets DUPLICATE, a resolved approval can't be
     *  approved twice: nothing outside is ever applied twice; the user's alarms keep ringing). A failure there is logged only. */
    fun mutate(ctx: Context, reason: String, rearm: Boolean = true, committed: ((Context) -> Unit)? = null,
               by: String = "user", log: Boolean = true, inLock: ((StoreData) -> Unit)? = null,
               f: (StoreData, Long) -> StoreData) {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        var changes: List<com.lulabs.wakelu.backup.Change> = emptyList()
        Store.update(app) { d0 ->
            // 0.2.0 (lane EZ, QA E7/E8): settle a time-zone hop BEFORE the change (an edit made in the new zone before
            // TIMEZONE_CHANGED arrives is armed at now and never translated as old-zone time); the settled data is the
            // "before" of the stamp, so a translation is never stamped / logged as a change by [by].
            val d = ZoneHop.settle(d0, AlarmScheduler.zone(), now) { Log.e(TAG, it) }
            val (d1, ch) = X02Stamp.stamp(d, pruneActive(f(d, now)), now, by, log)
            changes = ch
            inLock?.let { try { it(d1) } catch (t: Throwable) { Log.e(TAG, "in-lock ($reason) failed: $t") } }
            d1 to Unit
        }
        if (changes.isNotEmpty()) X02Stamp.append(app, changes)
        committed?.let { try { it(app) } catch (t: Throwable) { Log.e(TAG, "after-commit ($reason) failed: $t") } }
        after(app, reason, rearm)
    }

    fun after(ctx: Context, reason: String, rearm: Boolean = true) {
        if (rearm) {
            try { AlarmScheduler.rearm(ctx, reason) } catch (t: Throwable) { Log.e(TAG, "rearm ($reason) failed: $t") }
            try { Ringer.ensureRinging(ctx) } catch (t: Throwable) { Log.e(TAG, "ensureRinging failed: $t") }
        }
        notifyChanged(ctx)
    }

    fun notifyChanged(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        com.lulabs.wakelu.link.Link.onLocalChange(app)   // Wakelu Link 0.3 (phase B): upload ~1.5 s later (+ backstop job); no-op while off
        try { WidgetUpdater.updateAll(app) } catch (t: Throwable) { Log.w(TAG, "widgets update failed: ${t.javaClass.simpleName}") }
        main.post { for (l in listeners) try { l() } catch (t: Throwable) { Log.w(TAG, "repo listener: $t") } }
    }

    /** Active rings of alarms that are gone, switched off or in a switched-off group stop ringing. */
    fun pruneActive(d: StoreData): StoreData {
        if (d.active.isEmpty()) return d
        val keep = d.active.filter { ar ->
            val a = d.alarm(ar.ring.alarmId)
            a != null && a.enabled && (d.groupOf(a)?.enabled ?: true)
        }
        return if (keep.size == d.active.size) d else d.copy(active = keep)
    }

    // ---------------------------------------------------------------- guarded Engine transitions

    fun created(a: Alarm, now: Long): Pair<Alarm, AlarmState> = try { Engine.onCreated(a, now) }
    catch (t: Throwable) { err("onCreated", t); a.copy(armedAt = now) to AlarmState(alarmId = a.id, watermark = now) }

    fun enabled(a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> = try { Engine.onEnabled(a, s, now) }
    catch (t: Throwable) {
        err("onEnabled", t)
        // 1.0 FXF F1: a switch-on is a FRESH ARMING (Engine.rearmed): watermark = now, never a stale future watermark.
        a.copy(enabled = true, armedAt = now) to s.copy(watermark = now, snoozeUntil = 0, seriesStopOccurrence = 0,
            wakePromptAt = 0, wakeRingAt = 0)
    }

    fun disabled(a: Alarm, s: AlarmState): Pair<Alarm, AlarmState> = try { Engine.onDisabled(a, s) }
    catch (t: Throwable) {
        err("onDisabled", t)
        // 0.2: never a stray ring after switching off: the wake-up check (prompt + re-ring) goes too.
        a.copy(enabled = false, skipOccurrence = 0, skipRingAt = 0) to s.copy(snoozeUntil = 0, wakePromptAt = 0, wakeRingAt = 0)
    }

    /** 0.2: Engine.onEdited, state-aware (R5b S2: g = old group, off = d.daysOff) through the facade. */
    fun edited(d: StoreData, old: Alarm, new: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> =
        try { X02Engine.edited(d, old, new, s, now, com.lulabs.wakelu.alarm.AlarmScheduler.zone()) }
    catch (t: Throwable) {
        err("onEdited", t)
        val timing = old.hour != new.hour || old.minute != new.minute || old.days != new.days || old.date != new.date ||
            old.series != new.series || (!old.enabled && new.enabled)
        // 1.0 FXF F1: a timing edit is a FRESH ARMING (Engine.rearmed): watermark = now.
        if (!timing) new to (if (old.groupId != new.groupId || new.wakeCheckMin <= 0) s.copy(wakePromptAt = 0, wakeRingAt = 0) else s)
        else new.copy(armedAt = now, skipOccurrence = 0, skipRingAt = 0) to s.copy(watermark = now, snoozeUntil = 0,
            seriesStopOccurrence = 0, wakePromptAt = 0, wakeRingAt = 0)
    }

    fun resumed(s: AlarmState, now: Long): AlarmState = try { Engine.onResumed(s, now) }
    catch (t: Throwable) { err("onResumed", t); s.copy(watermark = maxOf(s.watermark, now)) }

    /** 0.2 (lane L0-E): group switched back ON: Engine.onGroupEnabled through the facade (members resume from [now];
     *  a one-off whose remaining rings all passed while its group was off is switched off, never re-armed for the next
     *  day). Fallback: onResumed only, the alarm unchanged (when in doubt, it rings). */
    fun groupEnabled(d: StoreData, a: Alarm, s: AlarmState, now: Long): Pair<Alarm, AlarmState> =
        try { X02Engine.groupEnabled(d, a, s, now, com.lulabs.wakelu.alarm.AlarmScheduler.zone()) }
        catch (t: Throwable) { err("onGroupEnabled", t); a to resumed(s, now) }

    fun clockChanged(s: AlarmState, now: Long): AlarmState = try { Engine.onClockChanged(s, now) }
    catch (t: Throwable) { err("onClockChanged", t); s.copy(watermark = maxOf(s.watermark, now)) }

    // ---------------------------------------------------------------- 0.2 (lane A) guarded transitions

    /** Group switched OFF: Engine.onGroupDisabled (pending wake-up check cleared: no prompt, no re-ring). */
    fun groupDisabled(s: AlarmState): AlarmState = try { Engine.onGroupDisabled(s) }
    catch (t: Throwable) { err("onGroupDisabled", t); s.copy(wakePromptAt = 0, wakeRingAt = 0) }

    /** Days-off calendar changed: state-aware Engine.onCalendarChanged with the calendar as it was [before] (R5b S2).
     *  Fallback: state unchanged (when in doubt, it rings). */
    fun calendarChanged(before: StoreData, a: Alarm, s: AlarmState, now: Long): AlarmState =
        try { X02Engine.calendarChanged(before, a, s, now, com.lulabs.wakelu.alarm.AlarmScheduler.zone()) }
        catch (t: Throwable) { err("onCalendarChanged", t); s }

    /** "I'm up": Engine.onWakeConfirmed (check cleared; a finished one-off switched off). */
    fun wakeConfirmed(d: StoreData, a: Alarm, s: AlarmState, now: Long, zone: java.time.ZoneId, forRingAt: Long? = null): Pair<Alarm, AlarmState> =
        try { X02Engine.wakeConfirmed(d, a, s, now, zone, forRingAt) }
        catch (t: Throwable) { err("onWakeConfirmed", t); a to s.copy(wakePromptAt = 0, wakeRingAt = 0) }

    private fun err(fn: String, t: Throwable) = Log.e(TAG, "engine $fn failed (${t.javaClass.simpleName}); minimal fallback used")
}
