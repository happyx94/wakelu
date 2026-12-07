package com.lulabs.wakelu.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import com.lulabs.wakelu.data.AlarmRepo

/*
 * Lane D / W2. Every widget action (manifest: exported=false; only our own PendingIntents reach it). Work runs off the
 * main thread under goAsync(); every path ends with a full redraw, because widget switches are stateless: the host
 * flips the switch locally and only our redraw makes the stored state the shown state (also after a no-op/failure).
 * No vibration: haptics are the launcher's job.
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext ?: ctx
        val pending = goAsync()
        Thread {
            try { handle(app, intent) } catch (t: Throwable) {
                Log.w(TAG, "action ${intent.action} failed: ${t.javaClass.simpleName}")
            } finally {
                try { WidgetHost.updateAll(app) } catch (t: Throwable) { }
                pending.finish()
            }
        }.start()
    }

    private fun handle(ctx: Context, i: Intent) {
        val id = i.getLongExtra(WidgetIntents.EXTRA_ID, 0L)
        when (i.action) {
            WidgetIntents.ACTION_TOGGLE -> toggle(ctx, id, i)
            WidgetIntents.ACTION_GROUP -> group(ctx, id, i)
            WidgetIntents.ACTION_SKIP -> AlarmRepo.skipNext(ctx, id)
            WidgetIntents.ACTION_UNDO -> AlarmRepo.cancelSkip(ctx, id)
            WidgetIntents.ACTION_LIST -> when (i.getIntExtra(WidgetIntents.EXTRA_OP, 0)) {
                WidgetIntents.OP_TOGGLE -> toggle(ctx, id, i)
                WidgetIntents.OP_GROUP -> group(ctx, id, i)
                WidgetIntents.OP_OPEN -> WidgetIntents.startEdit(ctx, id)
            }
            WidgetPinImpl.ACTION_PINNED -> WidgetPinImpl.onPinned(ctx, i)
            WidgetIntents.ACTION_TICK -> Unit // the redraw in onReceive is the whole job
        }
    }

    private fun toggle(ctx: Context, id: Long, i: Intent) {
        if (id == 0L) return
        val on = if (i.hasExtra(RemoteViews.EXTRA_CHECKED)) i.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
        else !(AlarmRepo.alarm(ctx, id)?.enabled ?: return)
        // R2-M2: an alarm switched off here keeps its row (dimmed, same slot) until local midnight / the app opens
        val now = System.currentTimeMillis()
        val ringAt = if (on) 0L else try { AlarmRepo.views(ctx, now, only = { it.id == id }).firstOrNull()?.next?.at ?: 0L }
            catch (t: Throwable) { 0L }   // R5c N-12: this one row only (was every row's days-off scan)
        try { WidgetPrefs.markOff(ctx, id, !on, ringAt, now, WidgetData.midnight(now)) } catch (t: Throwable) { }
        AlarmRepo.setEnabled(ctx, id, on)
    }

    private fun group(ctx: Context, id: Long, i: Intent) {
        if (id == 0L) return
        val on = if (i.hasExtra(RemoteViews.EXTRA_CHECKED)) i.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
        else !(AlarmRepo.group(ctx, id)?.enabled ?: return)
        val now = System.currentTimeMillis()
        val since = WidgetData.midnight(now)
        try { WidgetPrefs.markGroupOff(ctx, id, !on, now, since) } catch (t: Throwable) { }
        // W3: the members keep their ring-order slot (the ring each had) while held, like a row switched off here
        try {
            val members = AlarmRepo.views(ctx, now, only = { it.groupId == id })   // R5c N-12: the group's rows only
            val rings = members.associate { it.alarm.id to (it.next?.at ?: 0L) }
            WidgetPrefs.markGroupMembers(ctx, !on, rings, rings.keys, now, since)
        } catch (t: Throwable) { }
        AlarmRepo.setGroupEnabled(ctx, id, on)
    }

    companion object {
        private const val TAG = "WakeluWidget"
    }
}
