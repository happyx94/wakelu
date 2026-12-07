package com.lulabs.wakelu.clocks.rt

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Now
import java.lang.reflect.Method

/*
 * Wakelu 0.4 "Clocks" facade (lane A1) — the contract in FACADE.md, implemented exactly (members only
 * added, none renamed / removed / changed). Callers: U1 (timer + stopwatch screens), U2 (world clock), W (widgets),
 * A2 (backup, quick add), plus A1's own receivers, notification actions, ring screen and intent handler.
 *
 * Every mutation runs one pipeline:
 *   ClocksStore.update (lock; RtOps = tick first + E1 engine call + the runtime rules; persisted when changed)
 *   -> events (a final round: the ring service syncs; an auto-repeat round end: a short beep)
 *   -> missed timers (D-T3b deadline / cap) -> "Missed timer" notification (alerting once when it was never heard)
 *   -> a failed write (R1-N4) -> the "Couldn't save your timers" notification
 *   -> TimerScheduler.rearm (one exact wake-up) -> ClocksNotifs.refresh (running timers + stopwatch)
 *   -> TimerRing.sync -> listeners (main thread) -> widget hook (lane W, via reflection; absent = skipped).
 * Nothing after the store runs when nothing changed (state() is called every second by the screens).
 *
 * Threading (FACADE.md): every member is callable from ANY thread (A2's BackupActivity worker calls backupSection /
 * restoreSection; screens call from main; receivers from their own). state() = memory after the first small file
 * read per process; a mutation = memory + one atomic write under ClocksStore's lock. Listeners and the widget hook
 * always run on the main thread (posted); AlarmPlayer / the ring service are driven only on the main thread (TimerRing).
 *
 * D-T3b (fix lane F1): every operation gets the ring context ([ringCtx]: alarm ringing, AppSettings.ringMinutes, this
 * process's start) read BEFORE the store lock (it reads the base alarm Store) and carried on the input snapshot
 * (RtSnap.withRing) into RtOps' ring rules. A process-wide alarm-queue listener ([ensureAlarmListener]) commits the
 * queue's on / empty edges (RtSide.alarmOn / quiet) as they happen.
 */
object Clocks {
    private const val TAG = "Wakelu"

    /** Extras for the Timer tab (lane U1 may honour them; unknown extras are harmless). */
    const val EXTRA_OPEN_KEYPAD = "com.lulabs.wakelu.clocks.extra.OPEN_KEYPAD"
    const val EXTRA_TIMER_ID = "com.lulabs.wakelu.clocks.extra.TIMER_ID"

    // ------------------------------------------------------------------------------------------------ FACADE.md

    /** Current time base (elapsedRealtime, currentTimeMillis, Settings.Global.BOOT_COUNT). */
    fun now(ctx: Context): Now = ClocksStore.now(ctx)

    /** Rebased + ticked snapshot (cheap; cached in memory, file read once per process). Never blocks > 1 small read. */
    fun state(ctx: Context): ClocksState = run(ctx, "state") { s, n -> RtOps.refresh(s, n) }.snap.state

    /** Main-thread callback after ANY change (UI, notification action, widget, receiver, intent). */
    fun addListener(l: () -> Unit) { ClocksStore.addListener(l) }
    fun removeListener(l: () -> Unit) { ClocksStore.removeListener(l) }

    // timers
    fun startTimer(ctx: Context, lengthMs: Long, name: String = "", repeatTotal: Int = 1, presetId: String? = null, start: Boolean = true): ClocksResult =
        run(ctx, "startTimer") { s, n -> RtOps.startTimer(s, n, lengthMs, name, repeatTotal, presetId, start) }.result
    fun pause(ctx: Context, id: String): ClocksResult = run(ctx, "pause") { s, n -> RtOps.pause(s, n, id) }.result
    fun resume(ctx: Context, id: String): ClocksResult = run(ctx, "resume") { s, n -> RtOps.resume(s, n, id) }.result
    fun reset(ctx: Context, id: String): ClocksResult = run(ctx, "reset") { s, n -> RtOps.reset(s, n, id) }.result
    fun delete(ctx: Context, id: String): ClocksResult = run(ctx, "delete") { s, n -> RtOps.delete(s, n, id) }.result
    fun addMinute(ctx: Context, id: String): ClocksResult = run(ctx, "addMinute") { s, n -> RtOps.addMinute(s, n, id) }.result
    fun dismiss(ctx: Context, id: String): ClocksResult = run(ctx, "dismiss") { s, n -> RtOps.dismiss(s, n, id) }.result
    fun dismissAllRinging(ctx: Context): ClocksResult = run(ctx, "dismissAll") { s, n -> RtOps.dismissAllRinging(s, n) }.result
    fun restart(ctx: Context, id: String): ClocksResult = run(ctx, "restart") { s, n -> RtOps.restart(s, n, id) }.result
    fun rename(ctx: Context, id: String, name: String): ClocksResult = run(ctx, "rename") { s, n -> RtOps.rename(s, n, id, name) }.result
    fun edit(ctx: Context, id: String, lengthMs: Long, name: String, repeatTotal: Int): ClocksResult =
        run(ctx, "edit") { s, n -> RtOps.edit(s, n, id, lengthMs, name, repeatTotal) }.result
    fun repeatLast(ctx: Context): ClocksResult = run(ctx, "repeatLast") { s, n -> RtOps.repeatLast(s, n) }.result
    fun timerSound(ctx: Context, id: String?): TimerSound = ClocksStore.snap(ctx).side.soundOf(id)
    fun setTimerSound(ctx: Context, id: String?, s: TimerSound): ClocksResult =
        run(ctx, "setTimerSound") { snap, n -> RtOps.setTimerSound(snap, n, id, s) }.result

    // presets
    fun addPreset(ctx: Context, lengthMs: Long, name: String = ""): ClocksResult = run(ctx, "addPreset") { s, n -> RtOps.addPreset(s, n, lengthMs, name) }.result
    fun renamePreset(ctx: Context, id: String, name: String): ClocksResult = run(ctx, "renamePreset") { s, n -> RtOps.renamePreset(s, n, id, name) }.result
    fun deletePreset(ctx: Context, id: String): ClocksResult = run(ctx, "deletePreset") { s, n -> RtOps.deletePreset(s, n, id) }.result
    fun movePreset(ctx: Context, id: String, toIndex: Int): ClocksResult = run(ctx, "movePreset") { s, n -> RtOps.movePreset(s, n, id, toIndex) }.result

    // stopwatch
    fun swStart(ctx: Context): ClocksResult = run(ctx, "swStart") { s, n -> RtOps.swStart(s, n) }.result
    fun swPause(ctx: Context): ClocksResult = run(ctx, "swPause") { s, n -> RtOps.swPause(s, n) }.result
    fun swResume(ctx: Context): ClocksResult = run(ctx, "swResume") { s, n -> RtOps.swResume(s, n) }.result
    fun swLap(ctx: Context): ClocksResult = run(ctx, "swLap") { s, n -> RtOps.swLap(s, n) }.result
    fun swReset(ctx: Context): ClocksResult = run(ctx, "swReset") { s, n -> RtOps.swReset(s, n) }.result

    // world clock (keys from lane E2's CityIndex: "tz:<id>" / "c:<slug>")
    fun setCities(ctx: Context, keys: List<String>): ClocksResult = run(ctx, "setCities") { s, n -> RtOps.setCities(s, n, keys) }.result
    fun addCity(ctx: Context, key: String): ClocksResult = run(ctx, "addCity") { s, n -> RtOps.addCity(s, n, key) }.result
    fun removeCity(ctx: Context, key: String): ClocksResult = run(ctx, "removeCity") { s, n -> RtOps.removeCity(s, n, key) }.result
    fun moveCity(ctx: Context, key: String, toIndex: Int): ClocksResult = run(ctx, "moveCity") { s, n -> RtOps.moveCity(s, n, key, toIndex) }.result

    // backup (lane A2; D-B1 / D-L1: only the user-visible file export / import)
    /** ClocksCodec.backupOf(state(ctx)): the opaque CLOCKS section body. */
    fun backupSection(ctx: Context): JObj = ClocksCodec.backupOf(state(ctx))
    /** ClocksCodec.restoreFrom(section, current, mode, wallNow) → persist → rearm → refresh; returns the codec warnings. */
    fun restoreSection(ctx: Context, section: JsonValue, mode: RestoreMode): List<String> =
        run(ctx, "restore") { s, n -> RtOps.restore(s, n, section, mode) }.warnings

    // ------------------------------------------------------------------------------------------------ added by A1

    /** Notification "Stop": a RINGING timer (as of now) is dismissed, any other is reset — decided and applied in one
     *  locked step, so a timer that times out between the two can't be reset by mistake. */
    fun stop(ctx: Context, id: String): ClocksResult = run(ctx, "stop") { s, n ->
        val t = s.state.timer(id)
        val ringing = t != null && com.lulabs.wakelu.clocks.timer.TimerEngine.current(t, n).phase == com.lulabs.wakelu.clocks.timer.TimerPhase.RINGING
        if (ringing) RtOps.dismiss(s, n, id) else RtOps.reset(s, n, id)
    }.result

    /** IDLE timer -> RUNNING from its full length (SET_TIMER re-using an identical idle timer). */
    fun start(ctx: Context, id: String): ClocksResult = run(ctx, "start") { s, n -> RtOps.start(s, n, id) }.result

    /** SET_TIMER + EXTRA_SKIP_UI: a new running timer that is deleted once dismissed (or timed out). */
    fun startSkipUi(ctx: Context, lengthMs: Long, name: String): ClocksResult =
        run(ctx, "startSkipUi") { s, n -> RtOps.startSkipUi(s, n, lengthMs, name) }.result

    /** The user swiped timer [id]'s running notification away: keep it away until the user's next change to that timer. */
    fun hide(ctx: Context, id: String): ClocksResult = run(ctx, "hide") { s, n -> RtOps.hide(s, n, id) }.result
    fun hideStopwatch(ctx: Context): ClocksResult = run(ctx, "hideStopwatch") { s, n -> RtOps.hideStopwatch(s, n) }.result

    /** Snapshot incl. A1's side state (sounds, hidden notifications), rebased + ticked. */
    fun snapshot(ctx: Context): RtSnap = run(ctx, "snapshot") { s, n -> RtOps.refresh(s, n) }.snap

    /** Process start (WakeluApp.onCreate anchor): rebase + tick, re-arm, re-post, resume a ring that was cut off. */
    fun onProcessStart(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        ClocksNotifs.createChannels(app)
        ensureAlarmListener(app)
        val o = run(app, "process-start", force = true) { s, n -> RtOps.tick(s, n) }
        Log.i(TAG, "clocks process start: timers=${o.snap.state.timers.size} events=${o.events.size} missed=${o.missed.size}")
    }

    /** Boot / update / clock change (ClocksSystemReceiver): full rebase + tick + re-arm + re-post. */
    fun onSystemEvent(ctx: Context, why: String, keep: BroadcastReceiver.PendingResult? = null) {
        val app = ctx.applicationContext ?: ctx
        ClocksNotifs.createChannels(app)
        run(app, why, force = true, keep = keep) { s, n -> RtOps.tick(s, n) }
    }

    /** The exact wake-up fired (TimerReceiver). [armedAt] = the elapsed moment it was armed for (-1 unknown). */
    fun onWake(ctx: Context, armedAt: Long, keep: BroadcastReceiver.PendingResult?) {
        val app = ctx.applicationContext ?: ctx
        val n0 = now(app)
        if (armedAt >= 0) Log.i(TAG, "timer wake fired late=${n0.elapsedMs - armedAt}ms (armed for elapsed $armedAt)")
        else Log.i(TAG, "timer wake fired (armed moment unknown)")
        TimerScheduler.forget()
        run(app, "wake", force = true, keep = keep) { s, n -> RtOps.tick(s, n) }
    }

    /** Tick now (ring timeout handler, ring screen). */
    fun tick(ctx: Context, why: String) { run(ctx, why) { s, n -> RtOps.refresh(s, n) } }

    /** D-T3b inputs, read outside the clocks lock: is an alarm ringing (Ringer.isRinging), the alarm ring length
     *  (AppSettings.ringMinutes: the timer cap is this + 30 min), and this process's start (a firstSeen mark from an
     *  older process is stale). Cheap: the base Store is served from memory after its first read. */
    fun ringCtx(ctx: Context): RingCtx {
        val app = ctx.applicationContext ?: ctx
        val alarm = try { com.lulabs.wakelu.alarm.Ringer.isRinging(app) } catch (t: Throwable) { false }
        val mins = try { com.lulabs.wakelu.data.Store.read(app).settings.ringMinutes } catch (t: Throwable) { RingCtx.DEFAULT_RING_MINUTES }
        return RingCtx(alarm, mins, procStart)
    }

    private val procStart: Long by lazy { try { android.os.Process.getStartElapsedRealtime() } catch (t: Throwable) { Long.MIN_VALUE } }

    /** The alarm queue changed (an alarm started or the queue emptied): commit the edge (RtSide.alarmOn / quiet), so a
     *  timer that came due during the alarm gets its 5 min from now, then the ring service re-syncs. Main thread. */
    fun onAlarmQueueChanged(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        run(app, "alarm-queue") { s, n -> RtOps.refresh(s, n) }
        TimerRing.sync(app, "alarm-queue")
    }

    /** F9 (R1b S-A / S-B): one alarm-queue signal (main thread; see AlarmEdges): commit when AlarmEdges.commits says so.
     *  STARTED / RINGER always; REPO / RECHECK only when "an alarm is ringing" really changed since the last commit
     *  that saw a RINGING timer (AlarmEdges.stale: two memory reads, so every alarm edit stays cheap). */
    fun onAlarmSignal(ctx: Context, signal: AlarmEdges.Signal) {
        val app = ctx.applicationContext ?: ctx
        val stale = try {
            AlarmEdges.stale(ClocksStore.snap(app), ClocksStore.now(app), com.lulabs.wakelu.alarm.Ringer.isRinging(app))
        } catch (t: Throwable) { true }                     // can't tell: commit (refresh is idempotent)
        if (!AlarmEdges.commits(signal, stale)) return
        Log.i(TAG, "clocks alarm-queue edge: $signal")
        onAlarmQueueChanged(app)
    }

    private val alarmListenerOn = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var alarmListenerCtx: Context? = null
    private fun signal(signal: AlarmEdges.Signal) {
        alarmListenerCtx?.let { c -> try { onAlarmSignal(c, signal) } catch (t: Throwable) { Log.w(TAG, "clocks alarm-queue: $t") } }
    }
    /** Ringer listeners: Ringer.resolve / Ringer.fallback (posted to main by base). */
    private val alarmListener: () -> Unit = { signal(AlarmEdges.Signal.RINGER) }
    /** F9 (S-B): AlarmRepo listeners = RepoOps.notifyChanged after every alarm mutation (posted to main by base): the
     *  queue prune in RepoOps.mutate empties the queue without any Ringer listener. */
    private val repoListener: () -> Unit = { signal(AlarmEdges.Signal.REPO) }

    /** Register the process-wide alarm-queue listeners once (process start; the ring service again, harmless): the
     *  Ringer listener (resolve / fallback) and, F9 (S-B), the AlarmRepo listener (every alarm change incl. the prune). */
    fun ensureAlarmListener(ctx: Context) {
        alarmListenerCtx = ctx.applicationContext ?: ctx
        if (alarmListenerOn.compareAndSet(false, true)) {
            com.lulabs.wakelu.alarm.Ringer.addListener(alarmListener)
            com.lulabs.wakelu.data.AlarmRepo.addListener(repoListener)
        }
    }

    /** F9 (S-A): RingService.startHead -> TimerRing.onAlarmStarted: commit the start edge, POSTED (never inline in
     *  startHead, so the commit's file write can't delay the alarm's own sound start). */
    internal fun postAlarmStarted(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        main.post { try { onAlarmSignal(app, AlarmEdges.Signal.STARTED) } catch (t: Throwable) { Log.w(TAG, "clocks alarm-started: $t") } }
    }

    /** Live Updates (Android 16): may this app's ongoing notifications be promoted? (true below API 36: no such gate). */
    fun promotionAllowed(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT < 36) true
        else try { ctx.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() } catch (t: Throwable) { true }

    /** Settings screen where the user turns Live Updates on for Wakelu (resolved; falls back to app notifications). */
    fun promotionSettingsIntent(ctx: Context): Intent {
        if (Build.VERSION.SDK_INT >= 36) {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            if (i.resolveActivity(ctx.packageManager) != null) return i
        }
        return Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    }

    /** May the "Time's up" screen open over the lock screen (USE_FULL_SCREEN_INTENT, user-revocable on API 34+)? */
    fun fullScreenAllowed(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT < 34) true
        else try { ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() } catch (t: Throwable) { true }

    /** Settings screen for the full-screen permission (API 34+; else app notification settings). */
    fun fullScreenSettingsIntent(ctx: Context): Intent {
        if (Build.VERSION.SDK_INT >= 34) {
            val i = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:" + ctx.packageName))
            if (i.resolveActivity(ctx.packageManager) != null) return i
        }
        return Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    }

    /** Intent for the Timer tab (lane U1's TimerActivity via lane T's Tabs), MainActivity when that tab isn't built in. */
    fun timersIntent(ctx: Context, keypad: Boolean = false, timerId: String? = null): Intent =
        tabIntent(ctx, com.lulabs.wakelu.clocks.ui.Tabs.Tab.TIMER).apply {
            if (keypad) putExtra(EXTRA_OPEN_KEYPAD, true)
            if (timerId != null) putExtra(EXTRA_TIMER_ID, timerId)
        }

    fun stopwatchIntent(ctx: Context): Intent = tabIntent(ctx, com.lulabs.wakelu.clocks.ui.Tabs.Tab.STOPWATCH)

    private fun tabIntent(ctx: Context, tab: com.lulabs.wakelu.clocks.ui.Tabs.Tab): Intent {
        val t = com.lulabs.wakelu.clocks.ui.Tabs
        val i = try { if (tab in t.enabled(ctx)) t.intentFor(ctx, tab) else null } catch (e: Throwable) { null }
        return (i ?: Intent().setClassName(ctx.packageName, "com.lulabs.wakelu.ui.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    // ------------------------------------------------------------------------------------------------ pipeline

    /**
     * One operation through the whole pipeline. [force] = run the after-steps even when nothing changed (process start,
     * boot, wake-up: the alarm and the notifications must be re-armed / re-posted anyway). [keep] = a receiver's
     * goAsync() result, finished when an auto-repeat beep ends (or at once when there is none).
     * Any thread (FACADE.md "Threading"): the read-modify-write + one atomic write happen under ClocksStore's lock with
     * a time base taken inside it; the after-steps are serialized under [postLock] and skip re-arm / re-post when a
     * newer commit already did them; sound, ring service and listeners go to the main thread.
     */
    private fun run(ctx: Context, why: String, force: Boolean = false, keep: BroadcastReceiver.PendingResult? = null,
                    op: (RtSnap, Now) -> RtOutcome): RtOutcome {
        val app = ctx.applicationContext ?: ctx
        val rc = ringCtx(app)                                    // outside the clocks lock (reads the alarm Store)
        val c = try { ClocksStore.update(app) { s, n -> op(s.withRing(rc), n) } } catch (t: Throwable) {
            Log.e(TAG, "clocks $why failed: $t")
            try { keep?.finish() } catch (e: Throwable) { }
            val s = try { ClocksStore.snap(app) } catch (t2: Throwable) { RtSnap(ClocksState(), RtSide()) }
            return RtOutcome(s, ClocksResult(false), emptyList(), emptyList())
        }
        val o = c.outcome
        if (!o.ok) Log.i(TAG, "clocks $why refused: ${o.result.refusal}")
        if (c.changed || force || o.events.isNotEmpty() || o.missed.isNotEmpty()) after(app, c, rc, why, keep)
        else try { keep?.finish() } catch (e: Throwable) { }
        return o
    }

    /** Serializes the after-steps of concurrent callers (receiver thread, BackupActivity worker, main). */
    private val postLock = Any()
    /** Commit number whose snapshot the wake-up + notifications currently show (guarded by [postLock]). */
    private var postedSeq = -1L

    private fun after(ctx: Context, c: ClocksStore.Commit, rc0: RingCtx, why: String, keep: BroadcastReceiver.PendingResult?) {
        val o = c.outcome
        val n = c.now
        var keepHandedOver = false
        try {
            val alarmRinging = try { com.lulabs.wakelu.alarm.Ringer.isRinging(ctx) } catch (t: Throwable) { false }
            val rc = if (alarmRinging == rc0.alarmRinging) rc0 else rc0.copy(alarmRinging = alarmRinging)
            val ev = RingPlan.events(o.events, alarmRinging, TimerRing.sounding())
            if (o.events.isNotEmpty()) Log.i(TAG, "clocks $why events=${o.events} ring=${ev.ring} beep=${ev.beep}")
            // F9 (R1b S-A / S-B): the queue changed between the ring-context read (outside the clocks lock) and here: the
            // marks just written may be behind it -> posted, gated re-check (AlarmEdges.Signal.RECHECK)
            if (alarmRinging != rc0.alarmRinging) main.post { try { onAlarmSignal(ctx, AlarmEdges.Signal.RECHECK) } catch (t: Throwable) { } }
            // R1-N4: a failed write is never silent (posted once per failure streak, cleared by the next good write);
            // F9 (R1b N-6): unknown in a new process -> the first changed good write cancels a notice left by a dead one
            when (StoreErrorPlan.nextOrUnknown(ClocksNotifs.storeErrorShown, c.persistFailed, c.changed)) {
                StoreErrorPlan.Act.POST -> ClocksNotifs.postStoreError(ctx)
                StoreErrorPlan.Act.CLEAR -> ClocksNotifs.clearStoreError(ctx)
                StoreErrorPlan.Act.NONE -> {}
            }
            synchronized(postLock) {
                if (o.missed.isNotEmpty()) {
                    // D-T3b: one that was never audible alerts once, unless an alarm is ringing right now
                    val alert = RingPlan.missedAlert(o.missed.map { it.id }, o.missedUnheard, alarmRinging)
                    Log.w(TAG, "clocks $why: ${o.missed.size} timer(s) missed, never heard=${o.missedUnheard.size}, alerting=${alert != null}")
                    ClocksNotifs.postMissed(ctx, o.missed, n, alertId = alert, unheard = o.missedUnheard)
                }
                // A newer commit's after-steps already ran (threads raced): its snapshot is the truth, don't go back.
                if (c.seq >= postedSeq) {
                    TimerScheduler.rearm(ctx, o.snap, n, rc, why)
                    ClocksNotifs.refresh(ctx, o.snap, n)
                    postedSeq = c.seq
                } else Log.i(TAG, "clocks $why: re-arm skipped, commit ${c.seq} < posted $postedSeq")
            }
            TimerRing.sync(ctx, why)                      // main thread; reads the store's latest snapshot itself
            if (ev.beep && ev.beepId != null) {
                TimerRing.beep(ctx, ev.beepId, o.snap.side.soundOf(ev.beepId), keep)   // main thread; finishes keep
                keepHandedOver = true
            }
        } catch (t: Throwable) {
            Log.e(TAG, "clocks $why after-steps failed: $t")
        } finally {
            if (!keepHandedOver) try { keep?.finish() } catch (e: Throwable) { }
        }
        if (c.changed || o.events.isNotEmpty()) {
            ClocksStore.fire()                            // posted to the main looper
            widgetHook(ctx)
        }
    }

    @Volatile private var hookMethod: Method? = null
    @Volatile private var hookLooked = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var hookCtx: Context? = null
    private val hookRun = Runnable { hookCtx?.let { invokeHook(it) } }

    /** lane W's ClocksWidgetHook.refresh(ctx), looked up once (absent = skipped). Posted to the main thread and
     *  coalesced (a burst of commits = one widget refresh), so W's code never runs on a worker thread or re-enters
     *  this pipeline on the caller's stack. */
    private fun widgetHook(ctx: Context) {
        hookCtx = ctx
        main.removeCallbacks(hookRun)
        main.post(hookRun)
    }

    private fun invokeHook(ctx: Context) {
        if (!hookLooked) {
            hookMethod = try {
                Class.forName("com.lulabs.wakelu.clocks.widget.ClocksWidgetHook").getMethod("refresh", Context::class.java)
            } catch (t: Throwable) { null }
            hookLooked = true
        }
        val m = hookMethod ?: return
        try { m.invoke(null, ctx) } catch (t: Throwable) { Log.w(TAG, "clocks widget hook failed: ${t.cause ?: t}") }
    }
}
