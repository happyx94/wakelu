package com.lulabs.wakelu.clocks.bed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/*
 * Wakelu 0.4 (lane X): the Bedtime reminder's only receiver (exported=false, directBootAware).
 *   FIRE         the non-wakeup window opened -> re-plan from the store through AlarmScheduler.rearm (alarms may have
 *                changed since it was armed); Bedtime.arm posts once per ring key when it is due.
 *   NOT_TONIGHT  the notification action -> remember the ring key (sticks for that ring only), remove the
 *                notification, re-plan (cancels the window). The alarm itself is never touched.
 * Work runs off the main thread (goAsync), like X02Receiver.
 */
class BedtimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext ?: context
        val action = intent.action
        if (action != Bedtime.ACTION_FIRE && action != Bedtime.ACTION_NOT_TONIGHT) return
        val key = intent.getStringExtra(Bedtime.EXTRA_KEY)
        val pending = goAsync()
        Thread {
            try {
                if (action == Bedtime.ACTION_NOT_TONIGHT) {
                    if (!key.isNullOrEmpty()) BedtimePrefs.setDismissed(app, key)
                    Bedtime.cancelShown(app)
                    Bedtime.refresh(app, "not-tonight")
                } else {
                    Bedtime.refresh(app, "fire")
                }
            } catch (t: Throwable) {
                Log.e("Wakelu", "bedtime receiver failed: ${t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }.start()
    }
}
