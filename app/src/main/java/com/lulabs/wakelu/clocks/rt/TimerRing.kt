package com.lulabs.wakelu.clocks.rt

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmPlayer
import com.lulabs.wakelu.alarm.AlarmVibe
import com.lulabs.wakelu.alarm.Ringer
import com.lulabs.wakelu.clocks.timer.Now

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): timer ringing.
 *  - TimerRingService (foreground; systemExempted on API 34+, mediaPlayback as the fallback type, exactly like the alarm
 *    RingService) is alive while ANY timer is RINGING inside its 5-min timeout, sounding or not. It plays the head
 *    timer's sound with AlarmPlayer (USAGE_ALARM, bundled tone fallback) + AlarmVibe, posts the one "Time's up"
 *    notification (full-screen intent -> TimerRingActivity), holds a bounded wake lock (<= 6 min) and ticks at the
 *    timeout (the runtime then dismisses the timer and posts "missed").
 *  - D-T3, the alarm owns the speaker: sound only while no alarm rings (RingPlan.decide). RingService.startHead calls
 *    TimerRing.onAlarmStarted (anchored edit) BEFORE it starts the alarm's own sound + vibration, so the timer goes
 *    quiet synchronously; the Ringer listener re-syncs when the alarm queue changes, so a timer that is still inside its
 *    timeout sounds again once the alarm is done. F9 (R1b S-A / S-B): both queue edges are COMMITTED (AlarmEdges):
 *    the start edge posted from onAlarmStarted, the empty edge from Ringer resolve / fallback OR any AlarmRepo change
 *    (the RepoOps prune), so the ring service is re-synced on every real edge. A1 deviation from D-T3's "vibrate once": no timer vibration at all
 *    while an alarm rings — AlarmVibe drives the one default Vibrator, and any timer vibration would cancel the alarm's
 *    looping pattern.
 *  - Auto-repeat round ends beep (<= 4 s) via [TimerRing.beep], never while an alarm rings or a timer sounds.
 *  - D-T3b (fix lane F1): the deadlines come from RingPlan.decide(snapshot incl. side marks, now, Clocks.ringCtx):
 *    5 min from when the timer could first be heard, only the cap while an alarm rings. R1-S2: while an alarm rings
 *    the timer never covers it: no in-app ring screen, no full-screen intent (the key includes the alarm state, so
 *    the notification is re-posted with its full-screen intent once the queue is empty).
 *  - R1-S1, never silent: when the service can't start or can't enter the foreground, [TimerRing.fallback] follows
 *    RingFallback.plan: the Time's up notification on base's Notifs.CH_BACKUP with FLAG_INSISTENT, or (that channel
 *    can't sound) the tone played directly for 8 s — a minimal copy of base's PRIVATE Ringer.playDirect — and the
 *    exact wake-up ~1 s later to retry the start, at most RingFallback.MAX_RETRIES (3) times per ringing episode.
 * Main thread only (AlarmPlayer is main-thread only).
 */
object TimerRing {
    private const val TAG = "Wakelu"
    const val BEEP_MS = 4_000L
    private val main = Handler(Looper.getMainLooper())

    @Volatile var service: TimerRingService? = null
    @Volatile private var startRequestedAt = 0L
    private var beeper: AlarmPlayer? = null
    private var beepKeep: BroadcastReceiver.PendingResult? = null
    private val beepStop = Runnable { stopBeep() }
    /** R1-S1: failed service starts in this ringing episode (reset in the foreground or when nothing rings). */
    private var failures = 0
    /** R1-S1: the fallback tone played without a service (base Ringer.playDirect is private; minimal copy). */
    private var direct: AlarmPlayer? = null
    private val directStop = Runnable { stopDirect() }
    /** FX4 (REL-N5): a short partial wake lock while [direct] plays (no service holds one then); bounded by its timeout. */
    private var directWake: PowerManager.WakeLock? = null

    /** A timer sound is playing right now (ring, beep or the fallback tone). */
    fun sounding(): Boolean = service?.isSounding() == true || beeper != null || direct != null

    private fun onMain(r: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) r() else main.post(r) }

    /** Anchored hook in RingService.startHead (main thread, before the alarm's own sound + vibration start): the timer
     *  goes quiet synchronously. F9: R1b N-3, the ring fallback's insistent backup post (it loops its own tone) is
     *  cancelled too; R1b S-A, the start edge is committed — POSTED (Clocks.postAlarmStarted), so the alarm's own sound
     *  start right after this hook is never delayed by the commit; its TimerRing.sync then re-posts the quiet card
     *  and the ring screen steps aside (N-5). */
    fun onAlarmStarted(ctx: Context) {
        onMain {
            stopBeep()
            stopDirect()
            service?.quietForAlarm()
            ClocksNotifs.cancelRingFallback(ctx)
        }
        Clocks.postAlarmStarted(ctx)
    }

    /** Make the ring service match the state: start it when a timer rings and it isn't running; else let it re-sync. */
    fun sync(ctx: Context, why: String) {
        val app = ctx.applicationContext ?: ctx
        onMain { syncNow(app, why) }
    }

    private fun syncNow(ctx: Context, why: String) {
        val s = service
        if (s != null) { s.sync(why); return }
        val snap = ClocksStore.snap(ctx)
        val n = ClocksStore.now(ctx)
        val d = RingPlan.decide(snap, n, Clocks.ringCtx(ctx))
        if (d.ringing.isEmpty()) { endEpisode(ctx); return }
        val t = System.currentTimeMillis()
        if (t - startRequestedAt in 0..10_000L) return
        startRequestedAt = t
        try {
            ctx.startForegroundService(Intent(ctx, TimerRingService::class.java).putExtra(RtCodes.EXTRA_WHY, why))
            Log.i(TAG, "timer ring service start requested ($why) ringing=${d.ringing.size} alarm=${d.alarmRinging}")
        } catch (e: Throwable) {
            // e.g. ForegroundServiceStartNotAllowedException from a background start that has no exemption
            Log.e(TAG, "timer ring service start failed ($why): ${e.javaClass.simpleName}: ${e.message} -> fallback")
            startRequestedAt = 0L
            fallback(ctx, snap, n, d, why)
        }
    }

    internal fun serviceGone() { startRequestedAt = 0L }

    /** R1-S1 (main thread): the ring service could not start or could not enter the foreground. Never silent while no
     *  alarm rings: insistent backup-channel post, or the tone directly; plus a bounded ~1 s retry of the start. */
    internal fun fallback(ctx: Context, snap: RtSnap, n: Now, d: RingDecision, why: String) {
        val app = ctx.applicationContext ?: ctx
        failures++
        val s = d.headId?.let { snap.side.soundOf(it) } ?: TimerSound()
        val canSound = try { com.lulabs.wakelu.alarm.Notifs.backupChannelCanSound(app) } catch (t: Throwable) { false }
        val plan = RingFallback.plan(d.alarmRinging, s.volume, canSound, failures)
        val posted = ClocksNotifs.postRingFallback(app, snap, n, d, plan.insistent)
        // the post failed (or the channel can't sound): the tone directly is the last line
        val directMs = if (!posted && !d.alarmRinging && s.volume > 0) RingFallback.DIRECT_MS else plan.directMs
        if (directMs > 0) playDirect(app, s, directMs)
        plan.retryInMs?.let { ms -> try { TimerScheduler.armRetry(app, ms, why) } catch (t: Throwable) { Log.e(TAG, "timer retry arm failed: $t") } }
        Log.w(TAG, "timer ring FALLBACK #$failures ($why) insistent=${plan.insistent} posted=$posted direct=${directMs}ms " +
            "retry=${plan.retryInMs} alarm=${d.alarmRinging} volume=${s.volume} backupChannelSound=$canSound")
    }

    /** The service is in the foreground: the episode's fallback is over (it plays the sound itself). */
    internal fun onForeground() {
        failures = 0
        stopDirect()
        TimerScheduler.clearRetry()
    }

    /** Nothing rings any more: clear the fallback state. */
    private fun endEpisode(ctx: Context) {
        ClocksNotifs.cancelRingFallback(ctx)
        failures = 0
        stopDirect()
        TimerScheduler.clearRetry()
    }

    /** Minimal copy of base Ringer.playDirect (private there): one AlarmPlayer for [ms], one at a time — a retry does
     *  not restart it. FX4 (REL-N5): holds a partial wake lock for [ms] + 1 s (timeout = the safety net), released in
     *  [stopDirect] — so the CPU can't sleep mid-tone in Doze (the receiver's goAsync is already finished). */
    private fun playDirect(ctx: Context, s: TimerSound, ms: Long) {
        if (direct != null) return
        try {
            directWake = try {
                ctx.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wakelu:timer-direct")
                    ?.apply { setReferenceCounted(false); acquire(ms + 1_000L) }
            } catch (t: Throwable) { Log.w(TAG, "timer fallback wake lock failed: ${t.javaClass.simpleName}"); null }
            val p = AlarmPlayer(ctx)
            p.start(s.sound, s.volume, 0)
            direct = p
            main.postDelayed(directStop, ms)
            Log.w(TAG, "timer fallback direct playback ${ms}ms")
        } catch (t: Throwable) {
            Log.e(TAG, "timer fallback direct playback failed: ${t.javaClass.simpleName}")
            stopDirect()
        }
    }

    private fun stopDirect() {
        main.removeCallbacks(directStop)
        direct?.let { try { it.stop() } catch (t: Throwable) { } }
        direct = null
        directWake?.let { try { if (it.isHeld) it.release() } catch (t: Throwable) { } }
        directWake = null
    }

    /** Short sound for an auto-repeat round end. [keep] (a receiver's goAsync) is finished when the beep ends. */
    fun beep(ctx: Context, id: String, s: TimerSound, keep: BroadcastReceiver.PendingResult?) {
        val app = ctx.applicationContext ?: ctx
        onMain {
            var handed = false
            try {
                stopBeep()
                if (Ringer.isRinging(app) || service?.isSounding() == true || direct != null) { keep?.finish(); return@onMain }
                beepKeep = keep
                handed = true
                beeper = AlarmPlayer(app).also { it.start(s.sound, s.volume, 0) }
                if (s.vibrate) AlarmVibe.once(app, 0)
                main.postDelayed(beepStop, BEEP_MS)
                Log.i(TAG, "timer round beep id=${id.take(8)}")
            } catch (t: Throwable) {
                Log.w(TAG, "timer beep failed: $t")
                stopBeep()                          // finishes [keep] once it was handed over
                if (!handed) try { keep?.finish() } catch (e: Throwable) { }
            }
        }
    }

    private fun stopBeep() {
        main.removeCallbacks(beepStop)
        beeper?.let { try { it.stop() } catch (t: Throwable) { } }
        beeper = null
        val k = beepKeep
        beepKeep = null
        try { k?.finish() } catch (t: Throwable) { }
    }
}

class TimerRingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: AlarmPlayer? = null
    private var playingId: String? = null
    private var vibrating = false
    private var inForeground = false
    private var postedKey: String? = null
    private var openedInApp = false
    private var wake: PowerManager.WakeLock? = null
    private val alarmListener: () -> Unit = { sync("alarm-queue") }
    /** The alarm state the in-app ring screen was skipped for (R1-S2), for the log only. */
    private var skippedForAlarm = false
    private val timeoutRun = Runnable { Clocks.tick(this, "ring-timeout") }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TimerRing.service = this
        ClocksNotifs.createChannels(this)
        Ringer.addListener(alarmListener)
        Clocks.ensureAlarmListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TimerRing.service = this
        if (!inForeground && !goForeground()) return START_NOT_STICKY
        sync(intent?.getStringExtra(RtCodes.EXTRA_WHY) ?: "start")
        return START_STICKY
    }

    fun isSounding(): Boolean = player != null

    private fun fgsTypes(): IntArray = if (Build.VERSION.SDK_INT >= 34)
        intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    else intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, 0)

    private fun goForeground(): Boolean {
        val snap = ClocksStore.snap(this)
        val n = ClocksStore.now(this)
        val d = RingPlan.decide(snap, n, Clocks.ringCtx(this))
        val onScreen = TimerRingActivity.showing
        val notif = try { ClocksNotifs.ringing(this, snap, n, d, onScreen) } catch (t: Throwable) {
            Log.w(TAG, "timer ring notification build failed: $t"); null
        } ?: ClocksNotifs.ringingPlaceholder(this)
        for (t in fgsTypes()) {
            try {
                if (t == 0) startForeground(RtCodes.NID_RING, notif) else startForeground(RtCodes.NID_RING, notif, t)
                inForeground = true
                postedKey = keyOf(d, onScreen)
                TimerRing.onForeground()
                Log.i(TAG, "timer ring service foreground type=$t sdk=${Build.VERSION.SDK_INT}")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "timer startForeground type=$t failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        Log.e(TAG, "timer ring service could not enter foreground -> fallback")
        TimerRing.service = null
        TimerRing.serviceGone()
        if (d.ringing.isNotEmpty()) TimerRing.fallback(this, snap, n, d, "fgs") else ClocksNotifs.cancelRingFallback(this)
        stopSelf()
        return false
    }

    /** What the posted notification shows; R1-S2: includes the alarm state (quiet card vs full-screen card). */
    private fun keyOf(d: RingDecision, onScreen: Boolean): String = RingPlan.ringKey(d, onScreen, Clocks.fullScreenAllowed(this))

    /** Match sound, notification, screen, timeout and wake lock to the current state (main thread). */
    fun sync(why: String) {
        if (!inForeground) return
        val snap = ClocksStore.snap(this)
        val n = ClocksStore.now(this)
        val rc = Clocks.ringCtx(this)
        val alarm = rc.alarmRinging
        val d = RingPlan.decide(snap, n, rc)
        if (d.timedOut.isNotEmpty()) handler.post { Clocks.tick(this, "ring-timeout") }   // dismiss + missed; syncs back
        if (d.ringing.isEmpty()) { shutdown("nothing rings ($why)"); return }
        ClocksNotifs.cancelRingFallback(this)

        // the in-app ring screen (the system shows a full-screen intent only as a heads-up while the phone is in use).
        // R1-S2: never while an alarm rings (it would cover the alarm's ring screen); opened once the queue is empty.
        val front = com.lulabs.wakelu.WakeluApp.Foreground.resumed
        if (d.alarmRinging) {
            if (!skippedForAlarm) Log.i(TAG, "timer ring screen held back: an alarm is ringing ($why)")
            skippedForAlarm = true
            openedInApp = false        // F9 (N-5): the ring screen steps aside for the alarm; opened in-app again after it
        } else if (!openedInApp && front != null && front !is TimerRingActivity && !TimerRingActivity.showing) {
            skippedForAlarm = false
            try { front.startActivity(Intent(front, TimerRingActivity::class.java)); openedInApp = true }
            catch (t: Throwable) { Log.w(TAG, "open timer ring screen in-app failed: $t") }
        }
        val onScreen = TimerRingActivity.showing
        val key = keyOf(d, onScreen)
        if (key != postedKey) {
            try { ClocksNotifs.nm(this).notify(RtCodes.NID_RING, ClocksNotifs.ringing(this, snap, n, d, onScreen)) }
            catch (t: Throwable) { Log.w(TAG, "timer ring notification update failed: $t") }
            postedKey = key
        }

        val head = d.headId
        if (d.sound && head != null) {
            if (playingId != head) {
                stopSound(alarmRinging = false)
                val s = snap.side.soundOf(head)
                player = AlarmPlayer(this).also { it.start(s.sound, s.volume, 0) }
                playingId = head
                if (s.vibrate) { AlarmVibe.start(this, 0); vibrating = true }
                Log.i(TAG, "timer RING head=${head.take(8)} ringing=${d.ringing.size} volume=${s.volume} vibrate=${s.vibrate} ($why)")
            }
        } else if (player != null || vibrating) {
            stopSound(alarmRinging = alarm)
            Log.i(TAG, "timer ring quiet: alarm ringing=$alarm ($why)")
        }

        handler.removeCallbacks(timeoutRun)
        d.nextTimeoutElapsed?.let { at ->
            val inMs = (at - n.elapsedMs).coerceAtLeast(500L)
            handler.postDelayed(timeoutRun, inMs)
            acquireWake(minOf(inMs + 30_000L, MAX_WAKE_MS))
        }
    }

    /** An alarm starts ringing: stop the timer's sound + vibration now (the alarm's start right after us wins). */
    fun quietForAlarm() {
        player?.let { try { it.stop() } catch (t: Throwable) { } }
        player = null
        playingId = null
        if (vibrating) { AlarmVibe.stop(this); vibrating = false }
        Log.i(TAG, "timer ring quiet: an alarm started")
    }

    /** [alarmRinging]: the alarm's vibration already replaced ours on the shared Vibrator; cancelling would stop it. */
    private fun stopSound(alarmRinging: Boolean) {
        player?.let { try { it.stop() } catch (t: Throwable) { } }
        player = null
        playingId = null
        if (vibrating && !alarmRinging) AlarmVibe.stop(this)
        vibrating = false
    }

    private fun acquireWake(ms: Long) {
        try {
            if (wake == null) {
                wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wakelu:timer")
                    .apply { setReferenceCounted(false) }
            }
            wake?.acquire(ms.coerceIn(1_000L, MAX_WAKE_MS))
        } catch (e: Exception) { Log.w(TAG, "timer wake lock failed: ${e.javaClass.simpleName}") }
    }

    private fun shutdown(why: String) {
        Log.i(TAG, "timer ring service stop ($why)")
        handler.removeCallbacks(timeoutRun)
        stopSound(alarmRinging = try { Ringer.isRinging(this) } catch (t: Throwable) { false })
        inForeground = false
        postedKey = null
        openedInApp = false
        skippedForAlarm = false
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
        if (TimerRing.service === this) TimerRing.service = null
        TimerRing.serviceGone()
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeoutRun)
        stopSound(alarmRinging = try { Ringer.isRinging(this) } catch (t: Throwable) { false })
        Ringer.removeListener(alarmListener)
        if (TimerRing.service === this) TimerRing.service = null
        TimerRing.serviceGone()
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Wakelu"
        /** Wake lock bound: the 5-min ring timeout + margin, never more than 6 min per acquire (while an alarm rings
         *  the next deadline is the cap, so the lock is re-acquired on every sync instead of held to the cap). */
        const val MAX_WAKE_MS = 6 * 60_000L
    }
}
