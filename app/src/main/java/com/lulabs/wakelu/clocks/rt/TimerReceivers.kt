package com.lulabs.wakelu.clocks.rt

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.lulabs.wakelu.alarm.EventGuards

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the three broadcast receivers.
 *  - TimerReceiver: the exact wake-up (TimerScheduler). Not exported. goAsync() so an auto-repeat beep (<= 5 s) can
 *    finish inside the broadcast's time window; a final round starts TimerRingService from here (exact-alarm
 *    broadcasts may start a foreground service).
 *  - TimerActionReceiver: notification buttons / delete intents (immutable PendingIntents, request codes in
 *    RtCodes' space, the timer id in the data URI wakelu-timer:<id> so each timer's PendingIntents are distinct).
 *  - ClocksSystemReceiver: boot / update / clock change -> full rebase + tick + re-arm + re-post. Exported like the
 *    base SystemEventReceiver (system broadcasts; every action is a protected broadcast except QUICKBOOT_POWERON, see
 *    below), directBootAware.
 *    FX4 (REL-N3): + QUICKBOOT_POWERON (vendor fast boot, NOT a protected broadcast: any app can send it; base
 *    SystemEventReceiver handles it too, and like there a rebase + re-arm is all it can cause) and SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED (exact alarms granted again -> the
 *    wake-up is re-armed exactly: TimerScheduler keys on exact vs inexact).
 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != RtCodes.ACTION_WAKE) return
        val keep = goAsync()
        try {
            Clocks.onWake(ctx, intent.getLongExtra(TimerScheduler.EXTRA_AT, -1L), keep)
        } catch (t: Throwable) {
            Log.e("Wakelu", "timer wake handling failed: $t")
            try { keep.finish() } catch (e: Throwable) { }
        }
    }
}

class TimerActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != RtCodes.ACTION_OP) return
        val op = intent.getIntExtra(RtCodes.EXTRA_OP, -1)
        val id = RtCodes.idOfUri(intent.dataString)
        val r: ClocksResult? = try {
            when (op) {
                RtCodes.OP_PAUSE -> id?.let { Clocks.pause(ctx, it) }
                RtCodes.OP_RESUME -> id?.let { Clocks.resume(ctx, it) }
                RtCodes.OP_ADD_MINUTE, RtCodes.OP_ADD_MINUTE_HEAD -> id?.let { Clocks.addMinute(ctx, it) }
                RtCodes.OP_STOP -> id?.let { Clocks.stop(ctx, it) }
                RtCodes.OP_RESTART -> id?.let { Clocks.restart(ctx, it) }
                RtCodes.OP_HIDE -> id?.let { Clocks.hide(ctx, it) }
                RtCodes.OP_DISMISS_ALL -> Clocks.dismissAllRinging(ctx)
                RtCodes.OP_SW_LAP -> Clocks.swLap(ctx)
                RtCodes.OP_SW_PAUSE -> Clocks.swPause(ctx)
                RtCodes.OP_SW_RESUME -> Clocks.swResume(ctx)
                RtCodes.OP_SW_RESET -> Clocks.swReset(ctx)
                RtCodes.OP_SW_HIDE -> Clocks.hideStopwatch(ctx)
                else -> null
            }
        } catch (t: Throwable) {
            Log.e("Wakelu", "timer action op=$op failed: $t"); null
        }
        Log.i("Wakelu", "timer action op=0x${Integer.toHexString(op)} id=${id != null} -> ${r ?: "ignored"}")
    }

}

class ClocksSystemReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val a = intent.action ?: return
        val why = when (a) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> "locked-boot"
            Intent.ACTION_BOOT_COMPLETED -> "boot"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "package-replaced"
            Intent.ACTION_TIME_CHANGED -> "time-set"
            Intent.ACTION_TIMEZONE_CHANGED -> "timezone"
            "android.intent.action.QUICKBOOT_POWERON" -> "quickboot"
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> "exact-permission"
            else -> return
        }
        // 1.0 FXR (SEC10-N1): QUICKBOOT_POWERON (unprotected) only right after a real boot; else logged + ignored
        if (a == EventGuards.ACTION_QUICKBOOT_POWERON) {
            val up = SystemClock.elapsedRealtime()
            if (!EventGuards.quickbootActs(up)) { Log.w("Wakelu", "clocks system event quickboot ignored: ${up / 60_000} min after boot (not a boot)"); return }
        }
        val keep = goAsync()
        try {
            Clocks.onSystemEvent(ctx, why, keep)
        } catch (t: Throwable) {
            Log.e("Wakelu", "clocks system event $why failed: $t")
            try { keep.finish() } catch (e: Throwable) { }
        }
    }
}
