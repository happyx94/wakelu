package com.lulabs.wakelu.clocks.rt

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lulabs.wakelu.clocks.timer.Now

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the ONE AlarmManager wake-up for timers (D-T1).
 *  - setExactAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP) for the earliest moment in RingPlan.wakeAt: the next round end
 *    (TimerEngine.nextDue) or the next ring timeout (so a 5-min timeout happens even if the ring service died).
 *    Never setAlarmClock (D-T1: timers must not show as the "next alarm").
 *  - canScheduleExactAlarms() false (USE_EXACT_ALARM is held, so this only happens on unusual builds): inexact
 *    setAndAllowWhileIdle + a warning in the log.
 *  - Cancelled when nothing runs or rings. PendingIntent: broadcast to TimerReceiver, immutable, request code
 *    RtCodes.rc(OP_WAKE) (bit-29 space: clear of Notifs 10–25, AlarmScheduler / X02Arm 1–7, alarmPiCode bit 30).
 *  - The armed moment travels in the intent so the receiver logs the lateness (Doze) in ms.
 *  - D-T3b: the moment comes from RingPlan.wakeAt(snapshot incl. side state, now, RingCtx): the next deadline is
 *    audibleFrom + 5 min, or only the cap while an alarm rings (the alarm-queue listener re-ticks when it empties).
 *  - R1-S1: [armRetry] — the ring service could not start: also wake ~1 s later so the start is retried from the
 *    exact-alarm broadcast (FGS-start exempt). Bounded by RingFallback.MAX_RETRIES per ringing episode (TimerRing).
 *    Note (FX4, REL-N1): in Doze an app holding USE_EXACT_ALARM gets 72 allow-while-idle exact alarms per hour
 *    (the internal notes RESEARCH.md, DECISIONS.md), not one per ~9 min, so this retry is normally not deferred; the insistent
 *    fallback notification is already sounding meanwhile.
 *  - FX4 (REL-N3): exact vs inexact is part of the "already armed" key, so a re-grant of exact alarms
 *    (SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> ClocksSystemReceiver) re-arms the same moment exactly.
 */
object TimerScheduler {
    private const val TAG = "Wakelu"
    const val EXTRA_AT = "at"

    /** The elapsed moment armed by this process (null = none / unknown); skips identical re-arms. */
    @Volatile private var armed: Long? = null
    @Volatile private var known = false
    /** FX4 (REL-N3): whether [armed] was set exactly (setExactAndAllowWhileIdle) or inexactly. */
    @Volatile private var armedExact = false
    /** R1-S1: a pending ring-service retry moment (elapsed), or null. */
    @Volatile private var retryAt: Long? = null

    private fun pi(ctx: Context, at: Long, create: Boolean): PendingIntent? {
        val i = Intent(ctx, TimerReceiver::class.java).setAction(RtCodes.ACTION_WAKE).putExtra(EXTRA_AT, at)
        val flags = PendingIntent.FLAG_IMMUTABLE or if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(ctx, RtCodes.rc(RtCodes.OP_WAKE), i, flags)
    }

    /** Arm / move / cancel the wake-up for [snap] at [now]. Synchronized: any thread (Clocks also serializes it). */
    @Synchronized fun rearm(ctx: Context, snap: RtSnap, now: Now, rc: RingCtx, why: String) {
        val base = try { RingPlan.wakeAt(snap, now, rc) } catch (t: Throwable) { Log.e(TAG, "timer wakeAt failed: $t"); null }
        val r = retryAt
        if (r != null && r <= now.elapsedMs) retryAt = null
        val at = RingFallback.wakeWithRetry(base, retryAt, now.elapsedMs)
        val m = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = at != null && try { m.canScheduleExactAlarms() } catch (t: Throwable) { false }
        if (known && armed == at && armedExact == exact) return
        try {
            if (at == null) {
                pi(ctx, -1L, create = false)?.let { m.cancel(it); it.cancel() }
                Log.i(TAG, "timer wake cancelled ($why)")
            } else {
                val p = pi(ctx, at, create = true) ?: return
                if (exact) m.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, p)
                else {
                    m.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, p)
                    Log.w(TAG, "timer wake: exact alarms not allowed -> inexact (may be late in Doze)")
                }
                Log.i(TAG, "timer wake armed in ${at - now.elapsedMs}ms exact=$exact ($why)")
            }
            armed = at
            armedExact = exact
            known = true
        } catch (t: Throwable) {
            known = false
            Log.e(TAG, "timer wake arm failed ($why): ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /** The armed alarm fired (or the process doubts its record): the next rearm always talks to AlarmManager. */
    @Synchronized fun forget() { known = false; armed = null }

    /** R1-S1: also wake [inMs] from now (the ring service start failed); re-arms from the store's latest snapshot. The
     *  inputs are read before this object's monitor is taken (rearm takes it). */
    fun armRetry(ctx: Context, inMs: Long, why: String) {
        val app = ctx.applicationContext ?: ctx
        val n = ClocksStore.now(app)
        val snap = ClocksStore.snap(app)
        val rc = Clocks.ringCtx(app)
        synchronized(this) { retryAt = n.elapsedMs + inMs }
        rearm(app, snap, n, rc, "retry:$why")
    }

    /** The ring service is up (or nothing rings): drop a pending retry (the next rearm moves the wake-up back). */
    @Synchronized fun clearRetry() { retryAt = null }
}
