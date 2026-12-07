package com.lulabs.wakelu.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.Store

/*
 * System events (lane B, exported for the protected system broadcasts listed in the manifest, directBootAware).
 * Boot (incl. LOCKED_BOOT_COMPLETED: device-protected storage is readable before the first unlock) and app update
 * re-arm from the store — AlarmManager forgets everything on reboot / package replace. Time and time-zone changes
 * go through Engine.onClockChanged first so a clock jump can't fire a burst of old rings; locale changes rename
 * the channels and re-post notifications in the new language.
 */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext ?: context
        val action = intent.action ?: return
        Log.i(TAG, "system event $action")
        // 1.0 FXR (SEC10-N1): QUICKBOOT_POWERON is not a protected broadcast (any app can send it): it re-arms and
        // reconciles Link only right after a real boot (EventGuards.quickbootActs); later it is logged and ignored.
        // BOOT_COMPLETED / LOCKED_BOOT_COMPLETED / MY_PACKAGE_REPLACED are unchanged.
        if (action == EventGuards.ACTION_QUICKBOOT_POWERON) {
            val up = SystemClock.elapsedRealtime()
            if (!EventGuards.quickbootActs(up)) { Log.w(TAG, "system event QUICKBOOT_POWERON ignored: ${up / 60_000} min after boot (not a boot)"); return }
        }
        try {
            when (action) {
                Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED,
                "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED -> {
                    Notifs.createChannels(ctx)
                    if (action != Intent.ACTION_MY_PACKAGE_REPLACED) clearFallbackFlags(ctx)
                    AlarmScheduler.rearm(ctx, "event:" + action.substringAfterLast('.'))
                    // Wakelu Link 0.3 (phase B): BOOT_COMPLETED / QUICKBOOT_POWERON / MY_PACKAGE_REPLACED reconcile
                    // Link (no-op while locked or off); never from LOCKED_BOOT_COMPLETED.
                    if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED) com.lulabs.wakelu.link.Link.onUnlocked(ctx)
                }
                Intent.ACTION_TIME_CHANGED -> AlarmRepo.onClockChanged(ctx)
                // 0.2.0 (lane EZ, QA E7/E8): a zone change is settled (ZoneHop) before the same due pass.
                Intent.ACTION_TIMEZONE_CHANGED -> AlarmRepo.onClockChanged(ctx, zoneChanged = true)
                Intent.ACTION_LOCALE_CHANGED -> {
                    Notifs.createChannels(ctx)
                    AlarmScheduler.rearm(ctx, "locale")
                    Ringer.service?.let { s -> Handler(Looper.getMainLooper()).post { s.refreshNotification() } }
                }
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> AlarmScheduler.rearm(ctx, "exact-permission")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "system event $action failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        AlarmRepo.notifyChanged(ctx)
    }

    /** After a reboot the fallback notification is gone: clear the flag so rearm treats a ring that was in progress
     *  as interrupted and brings it back (RingService then resumes it or resolves it as missed if it is stale). */
    private fun clearFallbackFlags(ctx: Context) {
        Store.update(ctx) { d ->
            if (d.active.none { it.fallback }) d to Unit
            else d.copy(active = d.active.map { it.copy(fallback = false) }) to Unit
        }
    }

    companion object { private const val TAG = "Wakelu" }
}
