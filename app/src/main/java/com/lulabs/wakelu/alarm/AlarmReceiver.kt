package com.lulabs.wakelu.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.lulabs.wakelu.data.AlarmRepo

/*
 * AlarmManager deliveries (lane B, not exported, directBootAware):
 *  RING — the exact alarm (setAlarmClock). The only place rings start: fireDue → missed notifications →
 *         Ringer.ensureRinging (starts RingService under the exact-alarm FGS exemption) → rearm.
 *  UPCOMING — time to show the upcoming-alarm notification (rearm refreshes it).
 *  RING_TIMEOUT — auto-silence for a ring that is in fallback mode (no service to time it).
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext ?: context
        val pending = goAsync()
        val wl = try {
            ctx.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wakelu:alarm").apply { acquire(60_000L) }
        } catch (e: Exception) { null }
        try {
            when (intent.action) {
                AlarmScheduler.ACTION_RING -> onRing(ctx, intent)
                AlarmScheduler.ACTION_UPCOMING -> AlarmScheduler.rearm(ctx, "upcoming")
                AlarmScheduler.ACTION_RING_TIMEOUT ->
                    intent.getStringExtra(AlarmScheduler.EXTRA_KEY)?.let { Ringer.timeout(ctx, it) }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AlarmReceiver ${intent.action} failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        // Fallback direct playback (backup channel unable to sound) needs the process alive for a few seconds.
        val hold = Ringer.directUntil - System.currentTimeMillis()
        val done = Runnable {
            try { wl?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
            pending.finish()
        }
        if (hold > 0) Handler(Looper.getMainLooper()).postDelayed(done, hold.coerceAtMost(9_000L)) else done.run()
    }

    private fun onRing(ctx: Context, intent: Intent) {
        Log.i(TAG, "RING broadcast scheduledAt=${intent.getLongExtra(AlarmScheduler.EXTRA_AT, 0)} now=${System.currentTimeMillis()}")
        Notifs.createChannels(ctx)
        try {
            val r = AlarmScheduler.fireDue(ctx)
            Notifs.postMissedAll(ctx, r.missed)   // 0.2 (R5c E3-2): one notice per alarm, "missed N times"
            Ringer.ensureRinging(ctx)
        } catch (t: Throwable) {
            Log.e(TAG, "fireDue failed: ${t.javaClass.simpleName}: ${t.message} -> emergency notification")
            Notifs.postEmergency(ctx)
        }
        try { AlarmScheduler.rearm(ctx, "ring") } catch (t: Throwable) { Log.e(TAG, "rearm after ring failed: $t") }
        AlarmRepo.notifyChanged(ctx)
    }

    companion object { private const val TAG = "Wakelu" }
}
