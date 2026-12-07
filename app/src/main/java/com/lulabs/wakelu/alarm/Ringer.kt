package com.lulabs.wakelu.alarm

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.TestResult
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import java.util.concurrent.CopyOnWriteArrayList

/** Everything the ring UI / notification needs about the ringing head of the queue. */
data class RingInfo(
    val ar: ActiveRing,
    val alarm: Alarm?,
    val state: AlarmState,
    val canSnooze: Boolean,
    /** Series rings still to come for this occurrence (0 = no "Turn off the rest"). */
    val restLeft: Int,
    /** Minutes late at the moment it started (0 = on time). */
    val lateMin: Int,
    /** Other rings waiting behind this one. */
    val queued: Int,
)

/*
 * The ring queue coordinator (lane B). The persisted queue is StoreData.active (head rings, others wait — never
 * dropped). [ensureRinging] makes reality match the queue: RingService running while it is non-empty (or the
 * never-silent fallback notification when the service can't start), nothing when it is empty. [resolve] is the one
 * way a ring ends (user, notification action, AlarmClock intent, auto-silence).
 */
object Ringer {
    private const val TAG = "Wakelu"
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile var service: RingService? = null
    @Volatile private var startRequestedAt = 0L

    fun serviceAliveOrStarting(): Boolean =
        service != null || System.currentTimeMillis() - startRequestedAt in 0..15_000L

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun fireListeners() {
        main.post { for (l in listeners) try { l() } catch (t: Throwable) { Log.w(TAG, "ring listener: $t") } }
    }

    fun queue(ctx: Context): List<ActiveRing> = Store.read(ctx).active

    fun isRinging(ctx: Context): Boolean = Store.read(ctx).active.isNotEmpty()

    fun restLeft(a: Alarm?, ring: Ring): Int {
        val s = a?.series ?: return 0
        if (s.count <= 0 || ring.kind == RingKind.SNOOZE || ring.kind == RingKind.WAKE_CHECK) return 0   // 0.2: index -2
        return (s.count - ring.index).coerceAtLeast(0)
    }

    fun infoFor(d: StoreData, ar: ActiveRing): RingInfo {
        val a = d.alarm(ar.ring.alarmId)
        val s = d.state(ar.ring.alarmId)
        val start = if (ar.startedAt > 0) ar.startedAt else ar.firedAt
        val lateMs = start - ar.ring.at
        val lateMin = if (lateMs > Engine.ON_TIME_SLACK_MS) (lateMs / Engine.MINUTE).toInt() else 0
        val snooze = a != null && AlarmScheduler.canSnoozeSafe(a, s, ar.ring)
        return RingInfo(ar, a, s, snooze, restLeft(a, ar.ring), lateMin, (d.active.size - 1).coerceAtLeast(0))
    }

    fun head(ctx: Context): RingInfo? {
        val d = Store.read(ctx)
        val ar = d.active.firstOrNull() ?: return null
        return infoFor(d, ar)
    }

    /** The service started sounding [key]: record startedAt (late note + auto-silence base). */
    fun markStarted(ctx: Context, key: String) {
        Store.update(ctx) { d ->
            val i = d.active.indexOfFirst { it.key == key }
            if (i < 0 || (d.active[i].startedAt > 0 && !d.active[i].fallback)) d to Unit
            else {
                val l = d.active.toMutableList()
                l[i] = l[i].copy(startedAt = if (l[i].startedAt > 0) l[i].startedAt else System.currentTimeMillis(), fallback = false)
                d.copy(active = l) to Unit
            }
        }
    }

    /** Make reality match the persisted queue. Safe from any thread / component. */
    fun ensureRinging(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        val d = Store.read(app)
        val svc = service
        if (d.active.isEmpty()) {
            Notifs.cancelFallback(app)
            AlarmScheduler.cancelFallbackTimeout(app)
            // 0.2 (lane A, Phase B #7): nothing is active any more (e.g. a REPLACE restore dropped the ringing alarm)
            // → the never-silent fallback's direct playback stops too, never a stray ring.
            if (direct != null) main.post { stopDirect() }
            svc?.let { s -> main.post { s.sync() } }
            return
        }
        if (svc != null) { main.post { svc.sync() }; return }
        if (System.currentTimeMillis() - startRequestedAt in 0..15_000L) return
        try {
            startRequestedAt = System.currentTimeMillis()
            app.startForegroundService(Intent(app, RingService::class.java))
            Log.i(TAG, "ring service start requested head=${d.active.first().key}")
        } catch (t: Throwable) {
            startRequestedAt = 0
            Log.e(TAG, "ring service start FAILED (${t.javaClass.simpleName}: ${t.message}) -> fallback")
            fallback(app, t.javaClass.simpleName)
        }
    }

    /** RingActivity (visible = allowed to start a foreground service) retries the service after a fallback. */
    fun retryService(ctx: Context) {
        if (service != null || !isRinging(ctx)) return
        startRequestedAt = 0
        ensureRinging(ctx)
    }

    // ---------------------------------------------------------------- fallback (service could not start)

    @Volatile private var direct: AlarmPlayer? = null
    @Volatile var directUntil = 0L
        private set

    /** Never-silent path: mark the head as fallback, post the full-screen backup notification (insistent bundled tone
     *  on the backup channel; silent at volume 0), play the tone directly for a few seconds if that channel can't
     *  sound, and arm the auto-silence timer through AlarmManager. */
    fun fallback(ctx: Context, why: String) {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        val d = Store.update(app) { d0 ->
            val h = d0.active.firstOrNull() ?: return@update d0 to d0
            val l = d0.active.toMutableList()
            l[0] = h.copy(fallback = true, startedAt = if (h.startedAt > 0) h.startedAt else now)
            val nd = d0.copy(active = l)
            nd to nd
        }
        val ar = d.active.firstOrNull() ?: return
        val info = infoFor(d, ar)
        val vol = info.alarm?.volume ?: 70
        val canSound = Notifs.backupChannelCanSound(app)
        Notifs.postFallback(app, info, withSound = vol > 0 && canSound)
        if (vol > 0 && !canSound) playDirect(app, info, 8_000L)
        AlarmScheduler.armFallbackTimeout(app, ar.key, ar.startedAt + d.settings.ringMinutes * Engine.MINUTE)
        Log.w(TAG, "FALLBACK ring key=${ar.key} why=$why volume=$vol backupChannelSound=$canSound")
        AlarmRepo.notifyChanged(app)
        fireListeners()
    }

    private fun playDirect(ctx: Context, info: RingInfo, ms: Long) {
        try {
            stopDirect()
            val p = AlarmPlayer(ctx)
            p.start(info.alarm?.sound ?: "", info.alarm?.volume ?: 70, 0)
            direct = p
            directUntil = System.currentTimeMillis() + ms
            main.postDelayed({ stopDirect() }, ms)
            Log.w(TAG, "fallback direct playback ${ms}ms")
        } catch (t: Throwable) {
            Log.e(TAG, "fallback direct playback failed: ${t.javaClass.simpleName}")
        }
    }

    fun stopDirect() {
        direct?.let { try { it.stop() } catch (t: Throwable) { } }
        direct = null
        directUntil = 0
    }

    // ---------------------------------------------------------------- resolving

    /**
     * End the ring [key] (null = head) with [outcome]. SNOOZE falls back to DISMISS when snoozing isn't allowed;
     * [snoozeOverrideMin] > 0 (AlarmClock EXTRA_ALARM_SNOOZE_DURATION) replaces the snooze length. A test alarm is
     * deleted and its result recorded. Then: missed notification (if MISSED), re-arm, next queued ring starts,
     * widgets + listeners. Returns false when there was no such ring.
     */
    fun resolve(ctx: Context, key: String?, outcome: RingOutcome, snoozeOverrideMin: Int = 0, why: String = "user"): Boolean {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        var ar: ActiveRing? = null
        var alarm: Alarm? = null
        var eff = outcome
        synchronized(Store.lock) {
            var d = Store.read(app)
            // F9 NIT-1 (review R5-delta3): settle a pending time-zone hop first, like every other Store transaction that
            // judges alarms (fireDue / rearmLocked / RepoOps.mutate). The ring being answered is still in d.active, so
            // ZoneHop passes it as `ringing` and its guard holds (a ring answered between TIMEZONE_CHANGED and the
            // first settle no longer loses it). Lock order unchanged: only Store.lock is held, settle is pure (no
            // lock, no I/O); on the `return false` path below nothing is written (the next settle redoes it).
            d = ZoneHop.settle(d, AlarmScheduler.zone(), now) { Log.e(TAG, it) }
            val r = (if (key.isNullOrEmpty()) d.active.firstOrNull() else d.active.firstOrNull { it.key == key }) ?: return false
            ar = r
            val a = d.alarm(r.ring.alarmId)
            alarm = a
            val start = if (r.startedAt > 0) r.startedAt else r.firedAt
            d = when {
                a == null -> d.copy(active = d.active.filter { it.key != r.key })
                a.isTest -> {
                    val res = if (outcome == RingOutcome.MISSED) "TIMEOUT" else "DISMISS"
                    d.withoutAlarms(listOf(a.id)).copy(lastTest = TestResult(a.id, d.test?.at ?: r.ring.at, start, res, now, a.volume <= 0))
                }
                else -> {
                    val s = d.state(a.id)
                    if (eff == RingOutcome.SNOOZE && !AlarmScheduler.canSnoozeSafe(a, s, r.ring)) eff = RingOutcome.DISMISS
                    var (a1, s1) = AlarmScheduler.resolvedSafe(d, a, s, r.ring, eff, now, AlarmScheduler.zone())
                    if (eff == RingOutcome.SNOOZE && snoozeOverrideMin > 0) s1 = s1.copy(snoozeUntil = now + snoozeOverrideMin * Engine.MINUTE)
                    d.withAlarm(a1).withState(s1).copy(active = d.active.filter { it.key != r.key })
                }
            }
            Store.write(app, d)
        }
        val r = ar ?: return false
        Log.i(TAG, "resolve key=${r.key} outcome=$eff (asked $outcome) why=$why test=${alarm?.isTest == true}")
        val a = alarm
        if (eff == RingOutcome.MISSED && a != null && !a.isTest) Notifs.postMissed(app, a, r.ring, noAnswer = true)
        if (r.fallback) {
            Notifs.cancelFallback(app)
            AlarmScheduler.cancelFallbackTimeout(app)
            stopDirect()
        }
        AlarmScheduler.rearm(app, "resolve")
        ensureRinging(app)
        AlarmRepo.notifyChanged(app)
        fireListeners()
        return true
    }

    /** Auto-silence after settings.ringMinutes: snooze when allowed, else missed (with a missed notification). */
    fun timeout(ctx: Context, key: String) {
        val d = Store.read(ctx)
        val ar = d.active.firstOrNull { it.key == key } ?: return
        val a = d.alarm(ar.ring.alarmId)
        val snooze = a != null && !a.isTest && AlarmScheduler.canSnoozeSafe(a, d.state(a.id), ar.ring)
        resolve(ctx, key, if (snooze) RingOutcome.SNOOZE else RingOutcome.MISSED, why = "auto-silence")
    }

    /** For MainActivity.onResume (request to lane C1): bring the ring screen back if something is ringing. */
    fun openRingScreenIfRinging(ctx: Context) {
        if (!isRinging(ctx)) return
        try {
            ctx.startActivity(Intent(ctx, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) { Log.w(TAG, "open ring screen failed: $t") }
    }
}
