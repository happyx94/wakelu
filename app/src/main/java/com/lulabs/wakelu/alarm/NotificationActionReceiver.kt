package com.lulabs.wakelu.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.engine.RingOutcome

/*
 * Notification buttons (lane B, not exported, directBootAware). Ringing: Snooze / Dismiss / Turn off the rest
 * (keyed by ring key "alarmId@at", so a stale button can never act on a different ring). Upcoming: Skip /
 * Dismiss now (keyed by alarm id + ring instant; ignored if the alarm's next ring changed meanwhile) and the
 * swipe-away delete intent (hides the heads-up for that ring only).
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext ?: context
        val key = intent.getStringExtra(EXTRA_KEY)
        val id = intent.getLongExtra(EXTRA_ALARM_ID, 0)
        val at = intent.getLongExtra(EXTRA_AT, 0)
        Log.i(TAG, "notification action ${intent.action} key=$key alarm=$id at=$at")
        try {
            when (intent.action) {
                ACTION_SNOOZE -> Ringer.resolve(ctx, key, RingOutcome.SNOOZE, why = "notification")
                ACTION_DISMISS -> Ringer.resolve(ctx, key, RingOutcome.DISMISS, why = "notification")
                ACTION_DISMISS_REST -> Ringer.resolve(ctx, key, RingOutcome.DISMISS_STOP_SERIES, why = "notification")
                ACTION_SKIP, ACTION_DISMISS_NOW -> AlarmRepo.dismissUpcoming(ctx, id, at)
                ACTION_UPCOMING_DELETED -> AlarmRepo.hideUpcoming(ctx, id, at)
                ACTION_CANCEL_SKIP -> AlarmRepo.cancelSkip(ctx, id)   // 0.2 ruling (5)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "notification action failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "Wakelu"
        const val ACTION_SNOOZE = "com.lulabs.wakelu.action.SNOOZE"
        const val ACTION_DISMISS = "com.lulabs.wakelu.action.DISMISS"
        const val ACTION_DISMISS_REST = "com.lulabs.wakelu.action.DISMISS_REST"
        const val ACTION_SKIP = "com.lulabs.wakelu.action.SKIP_UPCOMING"
        const val ACTION_DISMISS_NOW = "com.lulabs.wakelu.action.DISMISS_UPCOMING"
        const val ACTION_UPCOMING_DELETED = "com.lulabs.wakelu.action.UPCOMING_DELETED"
        const val ACTION_CANCEL_SKIP = "com.lulabs.wakelu.action.CANCEL_SKIP"
        const val EXTRA_KEY = "com.lulabs.wakelu.extra.RING_KEY"
        const val EXTRA_ALARM_ID = "com.lulabs.wakelu.extra.ALARM_ID"
        const val EXTRA_AT = "com.lulabs.wakelu.extra.RING_AT"
    }
}
