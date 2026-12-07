package com.lulabs.wakelu.link.push

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.lulabs.wakelu.link.FinishOnce
import com.lulabs.wakelu.link.LinkLocalExec
import com.lulabs.wakelu.link.LinkPushEntry
import com.lulabs.wakelu.link.LinkReliability

/*
 * Wakelu Link 0.3 — FCM delivery (lane F). Declared android:enabled="false"; FcmPushClient.setReceiverEnabled turns
 * it on only while Link is on. Protected by com.google.android.c2dm.permission.SEND (signature-level: only Google Play
 * services can deliver). The push content is never trusted or read beyond the "t" marker: a sync ping only schedules
 * the expedited sync job, which pulls from our own server.
 * FX2 (N3): onReceive never throws and does no disk work on the main thread. It sets the ordered broadcast's result
 * FIRST (setResultCode after goAsync() would throw: the PendingResult has been handed out), then hands the
 * classification (FcmConfig.load decodes the credentials asset) and LinkPushEntry (LinkStore.commitSync, JobScheduler)
 * to LinkLocalExec under goAsync(). finish() runs exactly once: when that work is done, or after 8 s at the latest
 * (LinkReliability.ACTION_FINISH_MS, the same bound as LinkActionReceiver).
 */
class LinkPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (intent.action != ACTION_RECEIVE) return
            if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
            val app = context.applicationContext
            val type = intent.getStringExtra("message_type")
            val from = intent.getStringExtra("from")
            val marker = intent.getStringExtra("t")
            val pr = goAsync()
            val once = FinishOnce { pr.finish() }
            val timer = Handler(Looper.getMainLooper())
            val timeout = Runnable { if (!once.finished) FcmLog.w("push still running after 8 s: broadcast finished"); once.run() }
            timer.postDelayed(timeout, LinkReliability.ACTION_FINISH_MS)
            val queued = LinkLocalExec.submit {
                try { handle(app, type, from, marker) } catch (t: Throwable) { FcmLog.w("push handling failed", t) }
                finally { timer.removeCallbacks(timeout); once.run() }
            }
            if (!queued) { timer.removeCallbacks(timeout); once.run() }
        } catch (t: Throwable) {
            try { FcmLog.w("push receive failed", t) } catch (t2: Throwable) {}
        }
    }

    /** On LinkLocalExec (local only: no network call is ever made from here). */
    private fun handle(app: Context, type: String?, from: String?, marker: String?) {
        // Defence in depth: other apps are already blocked by c2dm.permission.SEND, but Android exempts same-app senders
        // from a receiver's permission (ActivityManager.checkComponentPermission isSameApp), and every real Wakelu
        // push carries from == our sender id (emulator round trip, Nov 8, 2026: 9/9 real = true, self-spoof = null).
        val sync = type == null && from == FcmConfig.load(app).senderId && marker == "sync"
        // deleted_messages = FCM dropped pending messages for us: a sync catches up on whatever they were.
        if (sync || type == "deleted_messages") LinkPushEntry.onSyncPing(app)
        // v1.4 (R-S2): Play services' own token-reset notice (firebase-messaging handles from == "google.com/iid" as a
        // token refresh). Nothing is read from it: it only schedules a bounded fresh-token request (PushPolicy.refresh).
        else if (from == IID_SENDER) LinkPushEntry.onTokenReset(app)
    }

    companion object {
        const val ACTION_RECEIVE = "com.google.android.c2dm.intent.RECEIVE"
        const val IID_SENDER = "google.com/iid"
    }
}
