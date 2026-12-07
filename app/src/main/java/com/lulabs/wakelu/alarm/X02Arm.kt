package com.lulabs.wakelu.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.data.X02Repo
import com.lulabs.wakelu.ui.x02.X02Nav
import java.time.ZoneId

/*
 * 0.2 (lane A): arming of the wake-up check prompt and the sunrise start. Called from AlarmScheduler.rearmLocked with the
 * same store snapshot as the ring alarm, so every store change (switch off, delete, edit, group off, skip, calendar
 * change, ring fired, "I'm up") recomputes it: ONE pending intent per kind (RC 5 / 6) at the earliest due instant, and
 * every posted prompt / sunrise notification that is no longer valid is removed here (the "never stray" cancel path).
 * The re-ring itself is NOT armed here: it is the WAKE_CHECK ring Engine.pendingRing returns, armed with setAlarmClock
 * like every ring (so a lost prompt can never lose the re-ring).
 */
object X02Arm {
    private const val TAG = "Wakelu"
    private const val RC_WAKE_PROMPT = 5
    private const val RC_SUNRISE = 6
    private const val RC_DAILY = 7
    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun pi(ctx: Context, rc: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, rc, Intent(ctx, X02Receiver::class.java).setAction(action), PI_FLAGS)

    fun arm(ctx: Context, m: AlarmManager, d: StoreData, now: Long, zone: ZoneId, exact: Boolean) {
        armPrompts(ctx, m, d, now, exact)
        armSunrise(ctx, m, d, now, zone, exact)
        armDaily(ctx, m, now, zone)
    }

    /** R5b N4: daily re-arm safety net — one inexact wake-up at ~03:17 local every day (moved forward by every
     *  re-arm) → X02Receiver → AlarmScheduler.rearm("daily") + widgets. Costs one cheap wake per day; DATE_CHANGED
     *  can't be received by a manifest receiver on Android 8+, so this is the dependable path. */
    private fun armDaily(ctx: Context, m: AlarmManager, now: Long, zone: ZoneId) {
        try {
            val t = java.time.Instant.ofEpochMilli(now).atZone(zone)
            var next = t.toLocalDate().atTime(3, 17).atZone(zone)
            if (!next.isAfter(t)) next = t.toLocalDate().plusDays(1).atTime(3, 17).atZone(zone)
            m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), pi(ctx, RC_DAILY, X02Receiver.ACTION_DAILY))
        } catch (t: Throwable) { Log.w(TAG, "daily re-arm arm failed: ${t.javaClass.simpleName}") }
    }

    private fun armPrompts(ctx: Context, m: AlarmManager, d: StoreData, now: Long, exact: Boolean) {
        val due = HashMap<Long, Pair<Long, Long>>()   // alarmId -> (promptAt, reRingAt)
        var nextAt: Long? = null
        for (a in d.alarms) {
            if (a.isTest || a.wakeCheckMin <= 0) continue
            val s = d.state(a.id)
            val p = try { Engine.wakePrompt(a, d.groupOf(a), s) } catch (t: Throwable) { null } ?: continue
            if (d.active.any { it.ring.alarmId == a.id }) continue   // ringing now: no prompt over the ring
            if (p <= now) due[a.id] = p to s.wakeRingAt
            else if (nextAt == null || p < nextAt) nextAt = p
        }
        // remove prompts that are no longer pending (switched off, deleted, edited, group off, rang, confirmed)
        for ((id, at) in X02Notifs.posted(ctx, X02Notifs.TAG_STILL_UP)) {
            val keep = due[id]
            if (keep == null || (at != 0L && at != keep.second)) X02Notifs.cancelStillUp(ctx, id)
        }
        for ((id, pr) in due) {
            val a = d.alarm(id) ?: continue
            val key = X02State.key(id, pr.second)
            if (X02State.has(ctx, X02State.SU_POSTED, key)) continue   // posted once (maybe swiped): the re-ring still comes
            X02State.add(ctx, X02State.SU_POSTED, key, now)
            X02Notifs.postStillUp(ctx, a, pr.second, alert = now - pr.first < Engine.WAKE_WINDOW_MS)
        }
        val p = pi(ctx, RC_WAKE_PROMPT, X02Receiver.ACTION_WAKE_PROMPT)
        try {
            val at = nextAt
            if (at == null) m.cancel(p)
            else if (exact) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (t: Throwable) { Log.w(TAG, "wake prompt arm failed: ${t.javaClass.simpleName} (the re-ring is armed anyway)") }
    }

    private fun armSunrise(ctx: Context, m: AlarmManager, d: StoreData, now: Long, zone: ZoneId, exact: Boolean) {
        val due = HashMap<Long, Long>()   // alarmId -> ring.at, sunrise window open now
        var nextAt: Long? = null
        val allowed = X02Notifs.canFullScreen(ctx)   // SPEC §5: no full-screen permission -> no sunrise
        if (allowed) for (a in d.alarms) {
            if (a.isTest || a.sunriseMin <= 0) continue
            val ring = AlarmScheduler.pendingSafe(d, a, zone) ?: continue
            if (ring.kind != RingKind.MAIN || ring.at <= now) continue
            val start = try { Engine.sunriseStart(a, ring) } catch (t: Throwable) { null } ?: continue
            val key = X02State.key(a.id, ring.at)
            if (X02State.has(ctx, X02State.SR_STOPPED, key)) continue
            if (start <= now) { if (d.active.isEmpty()) due[a.id] = ring.at }
            else if (nextAt == null || start < nextAt) nextAt = start
        }
        for ((id, at) in X02Notifs.posted(ctx, X02Notifs.TAG_SUNRISE)) {
            if (due[id] == null || (at != 0L && at != due[id])) X02Notifs.cancelSunrise(ctx, id)
        }
        for ((id, ringAt) in due) {
            val a = d.alarm(id) ?: continue
            val key = X02State.key(id, ringAt)
            if (X02State.has(ctx, X02State.SR_SHOWN, key)) continue
            X02State.add(ctx, X02State.SR_SHOWN, key, now)
            X02Notifs.postSunrise(ctx, a, ringAt)
        }
        val p = pi(ctx, RC_SUNRISE, X02Receiver.ACTION_SUNRISE)
        try {
            val at = nextAt
            if (at == null) m.cancel(p)
            else if (exact) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (t: Throwable) { Log.w(TAG, "sunrise arm failed: ${t.javaClass.simpleName} (the alarm still rings)") }
    }
}

/** 0.2 (lane A): wake-up for the prompt / sunrise instants, and the "I'm up" notification action. Not exported. */
class X02Receiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext ?: context
        val pending = goAsync()
        val wl = try {
            app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wakelu:x02")
                .apply { acquire(10_000L) }
        } catch (t: Throwable) { null }
        Thread {
            try {
                when (intent.action) {
                    ACTION_IM_UP -> {
                        val id = intent.getLongExtra(X02Nav.EXTRA_ALARM_ID, 0L)
                        Log.i(TAG, "I'm up (notification) alarm=$id")
                        val at = intent.getLongExtra(X02Nav.EXTRA_RING_AT, 0L).takeIf { it > 0L }
                        val ok = try { X02Repo.confirmAwake(app, id, at) } catch (t: Throwable) { null }
                        if (ok != true) { X02Notifs.cancelStillUp(app, id); AlarmScheduler.rearm(app, "x02 im-up") }
                    }
                    ACTION_WAKE_PROMPT, ACTION_SUNRISE -> AlarmScheduler.rearm(app, "x02 ${intent.action?.substringAfterLast('.')}")
                    ACTION_DAILY -> {
                        AlarmScheduler.rearm(app, "daily")
                        try { com.lulabs.wakelu.widget.WidgetUpdater.updateAll(app) } catch (t: Throwable) { }
                    }
                }
                val hold = X02Notifs.holdUntil - System.currentTimeMillis()
                if (hold > 0) Thread.sleep(minOf(hold, 4_000L))   // let the 3-s chime finish
            } catch (t: Throwable) {
                Log.e(TAG, "x02 receiver failed: ${t.javaClass.simpleName}")
            } finally {
                try { wl?.release() } catch (t: Throwable) { }
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "Wakelu"
        const val ACTION_WAKE_PROMPT = "com.lulabs.wakelu.action.WAKE_PROMPT"
        const val ACTION_SUNRISE = "com.lulabs.wakelu.action.SUNRISE"
        const val ACTION_IM_UP = "com.lulabs.wakelu.action.IM_UP"
        const val ACTION_DAILY = "com.lulabs.wakelu.action.DAILY_REARM"
    }
}
