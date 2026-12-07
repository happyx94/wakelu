package com.lulabs.wakelu.widget

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews

/*
 * Coordinator (R1 M3 / lane D W3). No-display trampoline behind the large Alarms widget's list template.
 *  - "open" (row tap): starts the alarm list + editor stack from this activity, which the launcher itself started
 *    from the widget tap, so no background-activity-launch rule applies.
 *  - toggles (alarm / group switch): forwarded unchanged to WidgetActionReceiver (explicit, not exported), which does
 *    the work under goAsync() and redraws every widget.
 * Theme.NoDisplay: it must finish() before onResume, so everything happens in onCreate.
 */
class WidgetListTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val i = intent
            val id = i.getLongExtra(WidgetIntents.EXTRA_ID, 0L)
            when (i.getIntExtra(WidgetIntents.EXTRA_OP, 0)) {
                WidgetIntents.OP_OPEN -> WidgetIntents.startEdit(this, id)   // list + editor in the app's own task
                WidgetIntents.OP_TOGGLE, WidgetIntents.OP_GROUP -> {
                    val b = WidgetIntents.receiverIntent(this, WidgetIntents.ACTION_LIST, id)
                        .putExtra(WidgetIntents.EXTRA_OP, i.getIntExtra(WidgetIntents.EXTRA_OP, 0))
                    if (i.hasExtra(RemoteViews.EXTRA_CHECKED)) {
                        b.putExtra(RemoteViews.EXTRA_CHECKED, i.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false))
                    }
                    sendBroadcast(b)
                }
                else -> Log.w(TAG, "list tap without an op")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "list tap failed: ${t.javaClass.simpleName}")
        }
        finish()
        overridePendingTransition(0, 0)
    }

    private companion object { const val TAG = "Wakelu" }
}
