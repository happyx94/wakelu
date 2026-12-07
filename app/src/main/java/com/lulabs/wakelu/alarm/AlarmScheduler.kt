package com.lulabs.wakelu.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.TestInfo
import com.lulabs.wakelu.data.TestResult
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.ui.Nav
import java.time.Instant
import java.time.ZoneId

/*
 * AlarmManager side of Wakelu (lane B). [rearm] is THE re-arm function: it recomputes the earliest ring from the
 * store via the Engine (never from stale PendingIntents) and arms exactly one setAlarmClock for it, plus one quiet
 * exact alarm for the upcoming-alarm notification. It never rings by itself: a ring that is already due is armed at
 * "now", so every ring arrives through AlarmReceiver(ACTION_RING) — the exact-alarm broadcast that carries the
 * foreground-service start exemption — where [fireDue] classifies it (on time / late / missed).
 */
object AlarmScheduler {
    private const val TAG = "Wakelu"
    const val ACTION_RING = "com.lulabs.wakelu.action.RING"
    const val ACTION_UPCOMING = "com.lulabs.wakelu.action.UPCOMING"
    const val ACTION_RING_TIMEOUT = "com.lulabs.wakelu.action.RING_TIMEOUT"
    const val EXTRA_KEY = "com.lulabs.wakelu.extra.RING_KEY"
    const val EXTRA_AT = "com.lulabs.wakelu.extra.RING_AT"

    private const val RC_RING = 1
    private const val RC_UPCOMING = 2
    private const val RC_TIMEOUT = 3
    private const val RC_SHOW = 4
    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    data class FireResult(val changed: Boolean, val missed: List<Pair<Alarm, Ring>>)

    @Volatile private var dueKey = ""
    @Volatile private var dueCount = 0
    @Volatile private var dueSince = 0L

    fun zone(): ZoneId = ZoneId.systemDefault()

    fun testRing(t: TestInfo): Ring = Ring(t.alarmId, t.at, t.at, 0, RingKind.MAIN)

    private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()

    // ---------------------------------------------------------------- computing rings (engine calls are guarded)

    /** Engine.pendingRing, null (and [errors] += alarm) when the Engine throws for this alarm. 0.2: with the store's
     *  days-off calendar (off = d.daysOff), like every engine call. */
    fun pendingSafe(d: StoreData, a: Alarm, zone: ZoneId, errors: MutableList<Alarm>? = null): Ring? = try {
        com.lulabs.wakelu.data.X02Engine.pending(d, a, zone)
    } catch (t: Throwable) {
        Log.e(TAG, "engine pendingRing failed alarm=${a.id}: ${t.javaClass.simpleName}")
        errors?.add(a)
        null
    }

    /** The earliest ring over everything (tests included): Engine.earliest over the non-test alarms (per-alarm
     *  fallback isolates an alarm the Engine can't handle) vs. the pending test alarm. May be <= now (due). */
    fun nextRing(d: StoreData, zone: ZoneId, errors: MutableList<Alarm>? = null): Pair<Alarm, Ring>? {
        val real = d.alarms.filter { !it.isTest }
        var best: Pair<Alarm, Ring>? = try {
            com.lulabs.wakelu.data.X02Engine.earliest(d, real, zone)?.let { r -> d.alarm(r.alarmId)?.let { it to r } }
        } catch (t: Throwable) {
            Log.e(TAG, "engine earliest failed (${t.javaClass.simpleName}); per-alarm fallback")
            var b: Pair<Alarm, Ring>? = null
            for (a in real.sortedBy { it.id }) {
                val r = pendingSafe(d, a, zone, errors) ?: continue
                if (b == null || r.at < b.second.at) b = a to r
            }
            b
        }
        val t = d.test
        if (t != null && !t.fired) {
            val ta = d.alarm(t.alarmId)
            if (ta != null && (best == null || t.at < best.second.at)) best = ta to testRing(t)
        }
        return best
    }

    /** Earliest ring with instant <= now, skipping alarms in [exclude]. */
    private fun dueCandidate(d: StoreData, now: Long, zone: ZoneId, exclude: Set<Long>): Pair<Alarm, Ring>? {
        var best: Pair<Alarm, Ring>? = null
        for (a in d.alarms.sortedBy { it.id }) {
            if (a.isTest || a.id in exclude) continue
            val r = pendingSafe(d, a, zone) ?: continue
            if (r.at <= now && (best == null || r.at < best.second.at)) best = a to r
        }
        val t = d.test
        if (t != null && !t.fired && t.at <= now && t.alarmId !in exclude) {
            val ta = d.alarm(t.alarmId)
            if (ta != null && (best == null || t.at < best.second.at)) best = ta to testRing(t)
        }
        return best
    }

    fun classify(ring: Ring, now: Long): Engine.Due = try {
        Engine.classify(ring, now)
    } catch (t: Throwable) {
        val late = now - ring.at
        when {
            late <= Engine.ON_TIME_SLACK_MS -> Engine.Due.ON_TIME
            late <= Engine.LATE_RING_WINDOW_MS -> Engine.Due.LATE
            else -> Engine.Due.MISSED
        }
    }

    /** Engine.onRingFired; if the Engine throws, a minimal equivalent so the alarm still rings and can't re-fire. */
    fun firedSafe(a: Alarm, s: AlarmState, ring: Ring): AlarmState = try {
        Engine.onRingFired(a, s, ring)
    } catch (t: Throwable) {
        Log.e(TAG, "engine onRingFired failed alarm=${a.id}: ${t.javaClass.simpleName}; minimal fallback")
        val newOcc = s.snoozeOccurrence != ring.occurrence
        s.copy(watermark = maxOf(s.watermark, ring.at), snoozeUntil = 0,
            snoozeOccurrence = ring.occurrence, snoozeCount = if (newOcc) 0 else s.snoozeCount, wakePromptAt = 0, wakeRingAt = 0)
    }

    /** Engine.onRingResolved; minimal equivalent if the Engine throws (the ring is never left unresolved). 0.2: [off]
     *  (the store's days-off calendar) is required so no call site can forget it. */
    fun resolvedSafe(d: StoreData, a: Alarm, s: AlarmState, ring: Ring, outcome: RingOutcome, now: Long, zone: ZoneId): Pair<Alarm, AlarmState> = try {
        com.lulabs.wakelu.data.X02Engine.resolved(d, a, s, ring, outcome, now, zone)
    } catch (t: Throwable) {
        Log.e(TAG, "engine onRingResolved failed alarm=${a.id}: ${t.javaClass.simpleName}; minimal fallback")
        val base = s.copy(watermark = maxOf(s.watermark, ring.at), wakePromptAt = 0, wakeRingAt = 0)
        when (outcome) {
            RingOutcome.SNOOZE -> a to base.copy(snoozeUntil = now + maxOf(1, a.snoozeMin) * Engine.MINUTE, snoozeCount = base.snoozeCount + 1)
            RingOutcome.DISMISS_STOP_SERIES -> a to base.copy(snoozeUntil = 0, seriesStopOccurrence = ring.occurrence)
            // F10 SHOULD-1 / F12 (as Engine.onRingResolved): a MISSED ring keeps a snooze, and a wake-up check that is
            // not its own re-ring, pending at a later instant (the fallback never resets the chain's bookkeeping)
            RingOutcome.MISSED -> {
                val keepCheck = ring.kind != RingKind.WAKE_CHECK && s.wakeRingAt > base.watermark
                a to base.copy(snoozeUntil = if (base.snoozeUntil > base.watermark) base.snoozeUntil else 0,
                    wakePromptAt = if (keepCheck) s.wakePromptAt else 0, wakeRingAt = if (keepCheck) s.wakeRingAt else 0)
            }
            else -> a to base.copy(snoozeUntil = 0)
        }
    }

    fun canSnoozeSafe(a: Alarm, s: AlarmState, ring: Ring): Boolean = if (a.isTest) false else try {
        Engine.canSnooze(a, s, ring)
    } catch (t: Throwable) {
        a.snoozeMin > 0 && (a.snoozeMax < 0 || s.snoozeCount < a.snoozeMax)
    }

    // ---------------------------------------------------------------- firing (AlarmReceiver ACTION_RING only)

    /**
     * Handle every ring that is due now: MISSED → resolved as missed (caller posts the notifications); ON_TIME / LATE →
     * Engine.onRingFired and appended to the active queue (head rings, the rest wait their turn). A newer ring of an
     * alarm that already has an active ring supersedes it: the old one is resolved DISMISS first, the new one takes
     * its place in the queue. Persists once.
     */
    fun fireDue(ctx: Context): FireResult {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        val zone = zone()
        val missed = ArrayList<Pair<Alarm, Ring>>()
        var changed = false
        synchronized(Store.lock) {
            var d = Store.read(app)
            // 0.2.0 (lane EZ, QA E7/E8): settle a time-zone hop first (a ring can fire before TIMEZONE_CHANGED arrives),
            // so this due pass judges translated skips / watermarks; written with the pass (no-op when settled).
            ZoneHop.settle(d, zone, now) { Log.e(TAG, it) }.let { if (it !== d) { d = it; changed = true } }
            val exclude = HashSet<Long>()
            val handled = HashSet<String>()
            val slot = HashMap<Long, Int>()
            var guard = 0
            while (guard++ < 64) {
                val (a, ring) = dueCandidate(d, now, zone, exclude) ?: break
                val key = ActiveRing.keyOf(ring)
                if (!handled.add(key)) {
                    Log.e(TAG, "fireDue: ring $key came back after firing (engine made no progress); skipping alarm ${a.id}")
                    exclude.add(a.id); continue
                }
                val due = classify(ring, now)
                if (a.isTest) {
                    val t = d.test ?: break
                    d = if (due == Engine.Due.MISSED) {
                        missed.add(a to ring)
                        d.withoutAlarms(listOf(a.id)).copy(lastTest = TestResult(a.id, t.at, 0, "MISSED", now, a.volume <= 0))
                    } else {
                        d.copy(test = t.copy(fired = true), active = d.active + ActiveRing(ring, due == Engine.Due.LATE, now))
                    }
                    changed = true
                    Log.i(TAG, "fire test alarm=${a.id} due=$due")
                    continue
                }
                val old = d.active.firstOrNull { it.ring.alarmId == a.id }
                if (old != null) {
                    // R5b N3 (keep this order): the superseded ring is resolved FIRST (a DISMISS may start a wake-up
                    // check), then the loop comes back and onRingFired of the new ring clears that check. F14 (R5-delta5
                    // NIT-1): if the new ring is Missed instead (found more than 30 min late), F12 keeps that check and
                    // it rings at its own instant (a ring that was still ringing when the phone went off counts as
                    // dismissed at power-on).
                    val (a1, s1) = resolvedSafe(d, a, d.state(a.id), old.ring, RingOutcome.DISMISS, now, zone)
                    slot[a.id] = d.active.indexOf(old)
                    d = d.withAlarm(a1).withState(s1).copy(active = d.active.filter { it.key != old.key })
                    handled.remove(key)
                    changed = true
                    Log.i(TAG, "fire: ${old.key} superseded by $key")
                    continue
                }
                if (due == Engine.Due.MISSED) {
                    val (a2, s2) = resolvedSafe(d, a, d.state(a.id), ring, RingOutcome.MISSED, now, zone)
                    d = d.withAlarm(a2).withState(s2)
                    missed.add(a to ring)
                    Log.i(TAG, "fire: MISSED alarm=${a.id} at=${iso(ring.at)} kind=${ring.kind}")
                } else {
                    d = d.withState(firedSafe(a, d.state(a.id), ring))
                    val ar = ActiveRing(ring, due == Engine.Due.LATE, now)
                    val pos = slot.remove(a.id)
                    val list = d.active.toMutableList()
                    if (pos != null) list.add(pos.coerceIn(0, list.size), ar) else list.add(ar)
                    d = d.copy(active = list)
                    Log.i(TAG, "fire: alarm=${a.id} at=${iso(ring.at)} kind=${ring.kind} index=${ring.index} due=$due queue=${list.size}")
                }
                changed = true
            }
            if (changed) Store.write(app, d)
        }
        return FireResult(changed, missed)
    }

    // ---------------------------------------------------------------- arming

    private fun am(ctx: Context): AlarmManager = ctx.getSystemService(AlarmManager::class.java)

    fun canExact(ctx: Context): Boolean = try { am(ctx).canScheduleExactAlarms() } catch (t: Throwable) { false }

    private fun ringPi(ctx: Context, alarmId: Long, at: Long): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_RING)
            .putExtra(Nav.EXTRA_ALARM_ID, alarmId).putExtra(EXTRA_AT, at)
        return PendingIntent.getBroadcast(ctx, RC_RING, i, PI_FLAGS)
    }

    private fun upcomingPi(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, RC_UPCOMING, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_UPCOMING), PI_FLAGS)

    private fun timeoutPi(ctx: Context, key: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, RC_TIMEOUT,
            Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_RING_TIMEOUT).putExtra(EXTRA_KEY, key), PI_FLAGS)

    private fun showPi(ctx: Context, alarmId: Long): PendingIntent? = try {
        PendingIntent.getActivity(ctx, RC_SHOW, Nav.main(ctx, alarmId), PI_FLAGS)
    } catch (t: Throwable) { null }

    /** Auto-silence timer for the fallback path (no ring service running to time it). */
    fun armFallbackTimeout(ctx: Context, key: String, at: Long) {
        val m = am(ctx)
        val pi = timeoutPi(ctx, key)
        try {
            if (canExact(ctx)) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: Exception) { Log.w(TAG, "fallback timeout arm failed: ${e.javaClass.simpleName}") }
    }

    fun cancelFallbackTimeout(ctx: Context) {
        try { am(ctx).cancel(timeoutPi(ctx, "")) } catch (e: Exception) { }
    }

    /**
     * THE re-arm. Recompute from the store and arm: one setAlarmClock for the earliest ring (at "now" if it is already
     * due, or if an active ring was interrupted by a process death), one quiet exact alarm for the upcoming
     * notification; cancel both when nothing rings. Without exact-alarm permission it falls back to
     * setAndAllowWhileIdle (inexact, best effort) and Alarm check shows FAIL. Also refreshes the upcoming notification.
     */
    fun rearm(ctx: Context, reason: String) {
        // R1 S2: one lock across compute + arm, so an older snapshot's setAlarmClock can never land last
        // (widget actions re-arm on a worker thread while UI/receivers re-arm on main). Never called under Store.lock.
        synchronized(rearmLock) { rearmLocked(ctx, reason) }
    }

    private val rearmLock = Any()

    private fun rearmLocked(ctx: Context, reason: String) {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        val zone = zone()
        val errors = ArrayList<Alarm>()
        val d: StoreData
        val next: Pair<Alarm, Ring>?
        synchronized(Store.lock) {
            var cur = Store.read(app)
            var dirty = false
            // 0.2.0 (lane EZ, QA E7/E8): settle a time-zone hop first (normally AlarmRepo.onClockChanged did it before its
            // due pass; this covers a hop first seen here: boot in another zone, a missed broadcast). A translated
            // jumped-over ring is due now -> armed at now -> the RING path's due pass rings it late or posts Missed.
            val settled = ZoneHop.settle(cur, zone, now) { Log.e(TAG, it) }
            if (settled !== cur) { cur = settled; dirty = true }
            val pruned = cur.alarms.map { a ->
                if (a.isTest) a else try { Engine.pruneStale(a, cur.state(a.id), now, zone) } catch (t: Throwable) { a }
            }
            if (pruned != cur.alarms) {
                cur = cur.copy(alarms = pruned)
                dirty = true
            }
            if (dirty) Store.write(app, cur)
            d = cur
            next = nextRing(cur, zone, errors)
        }
        val m = am(app)
        val exact = canExact(app)
        val interrupted = d.active.isNotEmpty() && !Ringer.serviceAliveOrStarting() && d.active.none { it.fallback }
        var trigger: Long? = when {
            interrupted -> now
            next != null -> maxOf(next.second.at, now)
            else -> null
        }
        if (!interrupted && next != null && next.second.at <= now) {
            // Loop guard: an Engine that makes no progress would re-arm the same due ring at "now" forever.
            val k = ActiveRing.keyOf(next.second)
            if (k == dueKey && now - dueSince < 60_000L) dueCount++ else { dueKey = k; dueCount = 1; dueSince = now }
            if (dueCount > 8) {
                trigger = now + 30_000L
                Log.e(TAG, "rearm: due ring $k re-armed $dueCount times in a minute (engine not progressing); retry in 30 s")
            }
        }
        try {
            if (trigger == null) {
                m.cancel(ringPi(app, 0, 0))
            } else {
                val op = ringPi(app, next?.first?.id ?: 0, next?.second?.at ?: trigger)
                var armed = false
                if (exact) {
                    try {
                        m.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showPi(app, next?.first?.id ?: 0)), op)
                        armed = true
                    } catch (e: SecurityException) {
                        Log.e(TAG, "setAlarmClock denied: ${e.message}")
                    }
                }
                if (!armed) m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, op)
            }
        } catch (e: Exception) {
            Log.e(TAG, "rearm: arming failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        armUpcoming(app, m, d, next, now, exact)
        // 0.2: wake-up check prompts + sunrise starts, recomputed from the same snapshot (cancelled when none is due).
        try { X02Arm.arm(app, m, d, now, zone, exact) } catch (t: Throwable) { Log.e(TAG, "x02 arm failed: $t") }
        try { com.lulabs.wakelu.clocks.bed.Bedtime.arm(app, m, d, next, now, zone) } catch (t: Throwable) { Log.e(TAG, "bedtime arm failed: $t") }   // 0.4 lane X: bedtime
        Notifs.refreshUpcoming(app, d, next, now)
        if (errors.isEmpty()) Notifs.cancelScheduleError(app) else errors.forEach { Notifs.postScheduleError(app, it) }
        Log.i(TAG, "rearm reason=$reason next=" + (next?.let { "alarm=${it.first.id} at=${iso(it.second.at)} kind=${it.second.kind}" } ?: "none") +
            " trigger=" + (trigger?.let { iso(it) } ?: "none") + " exact=$exact interrupted=$interrupted active=${d.active.size} sdk=${Build.VERSION.SDK_INT}")
    }

    private fun armUpcoming(ctx: Context, m: AlarmManager, d: StoreData, next: Pair<Alarm, Ring>?, now: Long, exact: Boolean) {
        val pi = upcomingPi(ctx)
        try {
            val lead = d.settings.upcomingLeadMin
            // 0.2: a wake-up check re-ring has its own "Still up?" prompt instead of an upcoming notification.
            val at = if (next != null && !next.first.isTest && lead > 0 && next.second.kind != RingKind.WAKE_CHECK)
                next.second.at - lead * Engine.MINUTE else null
            if (at == null || at <= now) { m.cancel(pi); return }
            // Non-wakeup: the heads-up only matters while the phone is in use; the alarm itself wakes the phone.
            if (exact) m.setExact(AlarmManager.RTC, at, pi) else m.set(AlarmManager.RTC, at, pi)
        } catch (e: Exception) {
            Log.w(TAG, "upcoming arm failed: ${e.javaClass.simpleName}")
        }
    }
}
