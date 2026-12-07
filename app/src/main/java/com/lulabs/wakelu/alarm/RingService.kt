package com.lulabs.wakelu.alarm

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingOutcome

/*
 * Plays the head of the ring queue (lane B). Foreground service, type systemExempted on Android 14+ (allowed for
 * apps holding USE_EXACT_ALARM / SCHEDULE_EXACT_ALARM — developer.android.com/develop/background-work/services/
 * fgs/service-types), mediaPlayback as the fallback type; if no type can be started the never-silent fallback
 * notification takes over (Ringer.fallback). Started only from the exact-alarm broadcast (FGS start exemption),
 * a notification action, or a visible activity. START_STICKY: a killed service comes back and re-syncs.
 */
class RingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: AlarmPlayer? = null
    private var currentKey: String? = null
    private var notifId = Notifs.ID_RING_A
    private var wake: PowerManager.WakeLock? = null
    private var inForeground = false
    private val timeoutRun = Runnable { currentKey?.let { Ringer.timeout(this, it) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Ringer.service = this
        Notifs.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Ringer.service = this   // R1 S6: shutdown() cleared it; this instance is live again
        if (!inForeground && !goForeground()) return START_NOT_STICKY
        sync()
        return START_STICKY
    }

    private fun fgsTypes(): IntArray = if (Build.VERSION.SDK_INT >= 34)
        intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    else intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, 0)

    /** startForeground first thing (must happen within seconds of startForegroundService). */
    private fun goForeground(): Boolean {
        val info = try { Ringer.head(this) } catch (t: Throwable) { null }
        // QA EMU vc4 B14-R: with the app in front the ring screen opens right away (startHead), so the very first
        // post is already the quiet one; screenCheckRun puts the heads-up + full-screen intent back if it doesn't.
        val inApp = RingActivity.showing || com.lulabs.wakelu.WakeluApp.Foreground.resumed != null
        val n = try { if (info != null) Notifs.ringing(this, info, onScreen = inApp) else Notifs.ringingPlaceholder(this) }
        catch (t: Throwable) { Notifs.ringingPlaceholder(this) }
        postedQuiet = info != null && inApp
        for (t in fgsTypes()) {
            try {
                if (t == 0) startForeground(notifId, n) else startForeground(notifId, n, t)
                inForeground = true
                currentNotifKey = info?.ar?.key
                Log.i(TAG, "ring service foreground type=${typeName(t)} sdk=${Build.VERSION.SDK_INT}")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "startForeground type=${typeName(t)} failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        Log.e(TAG, "ring service could not enter foreground -> fallback")
        Ringer.service = null
        Ringer.fallback(this, "startForeground denied")
        stopSelf()
        return false
    }

    private var currentNotifKey: String? = null
    /** The ringing notification currently posted is the quiet "Alarm screen open" one (B14-R). */
    private var postedQuiet = false
    /** If the quiet notification is up but the ring screen never showed, go back to heads-up + full-screen intent. */
    private val screenCheckRun = Runnable {
        if (currentKey != null && postedQuiet && !RingActivity.showing) {
            Log.w(TAG, "ring screen not showing 3 s after a quiet post -> heads-up")
            refreshNotification()
        }
    }

    private fun typeName(t: Int) = when (t) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK -> "mediaPlayback"
        0 -> "none"
        else -> if (Build.VERSION.SDK_INT >= 34 && t == ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) "systemExempted" else "$t"
    }

    /** Make the service match the queue head (main thread). */
    fun sync() {
        if (!inForeground) return
        val d = Store.read(this)
        val head = d.active.firstOrNull()
        if (head == null) { shutdown("queue empty"); return }
        if (d.alarm(head.ring.alarmId) == null) { Ringer.resolve(this, head.key, RingOutcome.DISMISS, why = "alarm gone"); return }
        // R1 S4: a ring that was queued but never started (process killed / phone off) is judged from when it fired,
        // so it can't ring hours late after a reboot; a sounding fallback is still exempt.
        val start = when {
            head.fallback -> 0L
            head.startedAt > 0 -> head.startedAt
            else -> head.firedAt
        }
        if (start > 0 && System.currentTimeMillis() - start > (d.settings.ringMinutes + 30) * Engine.MINUTE) {
            Log.w(TAG, "ring ${head.key} started long ago (process killed?) -> missed")
            Ringer.resolve(this, head.key, RingOutcome.MISSED, why = "stale")
            return
        }
        if (head.key != currentKey) startHead(head.key)
    }

    private fun startHead(key: String) {
        stopSound()
        currentKey = key
        Ringer.markStarted(this, key)
        try { com.lulabs.wakelu.clocks.rt.TimerRing.onAlarmStarted(this) } catch (t: Throwable) { android.util.Log.w("Wakelu", "timer quiet failed: $t") }   // 0.4 lane-A1:alarm-started
        Notifs.cancelFallback(this)
        AlarmScheduler.cancelFallbackTimeout(this)
        Ringer.stopDirect()
        val d = Store.read(this)
        val ar = d.active.firstOrNull { it.key == key } ?: return
        val info = Ringer.infoFor(d, ar)
        val a = info.alarm ?: return
        // HyperOS QA R-S4: the user is in the app right now -> show the ring screen directly (allowed: we're visible).
        val front = com.lulabs.wakelu.WakeluApp.Foreground.resumed
        var openedInApp = false
        if (front != null && front !is RingActivity) {
            try { front.startActivity(Intent(front, RingActivity::class.java)); openedInApp = true }
            catch (t: Throwable) { Log.w(TAG, "open ring screen in-app failed: $t") }
        }
        val quiet = RingActivity.showing || openedInApp
        if (currentNotifKey != key) {
            // A new notification id so the full-screen intent fires again for the next alarm in the queue.
            val old = notifId
            notifId = if (notifId == Notifs.ID_RING_A) Notifs.ID_RING_B else Notifs.ID_RING_A
            try {
                val n = Notifs.ringing(this, info, onScreen = quiet)
                if (Build.VERSION.SDK_INT >= 34) startForeground(notifId, n, foregroundServiceType) else startForeground(notifId, n)
                postedQuiet = quiet
            } catch (e: Exception) {
                try { Notifs.nm(this).notify(notifId, Notifs.ringing(this, info)) } catch (e2: Exception) { }
                postedQuiet = false
            }
            try { Notifs.nm(this).cancel(old) } catch (e: Exception) { }
            currentNotifKey = key
        }
        acquireWake(d.settings.ringMinutes + 1)
        player = AlarmPlayer(this).also { it.start(a.sound, a.volume, a.gradualSec) }
        if (a.vibrate) AlarmVibe.start(this, a.vibrationPattern)
        val remaining = ar.startedAt + d.settings.ringMinutes * Engine.MINUTE - System.currentTimeMillis()
        handler.removeCallbacks(timeoutRun)
        handler.postDelayed(timeoutRun, remaining.coerceAtLeast(1_000L))
        handler.removeCallbacks(screenCheckRun)
        if (postedQuiet) handler.postDelayed(screenCheckRun, 3_000L)
        Log.i(TAG, "RING START key=$key alarm=${a.id} kind=${ar.ring.kind} late=${info.lateMin}min volume=${a.volume} " +
            "vibrate=${a.vibrate} test=${a.isTest} queued=${info.queued} autoSilenceInMs=$remaining notif=${if (postedQuiet) "quiet" else "heads-up"}")
    }

    /** Re-post the current ringing notification (e.g. after a locale change). */
    fun refreshNotification() {
        val key = currentKey ?: return
        try {
            val d = Store.read(this)
            val ar = d.active.firstOrNull { it.key == key } ?: return
            val q = RingActivity.showing
            Notifs.nm(this).notify(notifId, Notifs.ringing(this, Ringer.infoFor(d, ar), onScreen = q))
            if (q != postedQuiet) Log.i(TAG, "ring notif -> ${if (q) "quiet" else "heads-up"}")
            postedQuiet = q
        } catch (e: Exception) { }
    }

    private fun acquireWake(minutes: Int) {
        try {
            if (wake == null) {
                wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wakelu:ring")
                    .apply { setReferenceCounted(false) }
            }
            wake?.acquire(minutes * Engine.MINUTE)
        } catch (e: Exception) { Log.w(TAG, "wake lock failed: ${e.javaClass.simpleName}") }
    }

    private fun stopSound() {
        handler.removeCallbacks(timeoutRun)
        handler.removeCallbacks(screenCheckRun)
        player?.stop()
        player = null
        AlarmVibe.stop(this)
    }

    private fun shutdown(why: String) {
        Log.i(TAG, "ring service stop ($why)")
        stopSound()
        currentKey = null
        // R1 S6: a start delivered to this instance before onDestroy must go foreground again.
        inForeground = false
        currentNotifKey = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
        Ringer.service = null
        stopSelf()
    }

    override fun onDestroy() {
        stopSound()
        if (Ringer.service === this) Ringer.service = null
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }

    companion object { private const val TAG = "Wakelu" }
}
