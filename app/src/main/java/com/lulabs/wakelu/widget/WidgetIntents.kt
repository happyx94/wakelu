package com.lulabs.wakelu.widget

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.lulabs.wakelu.ui.Nav

/*
 * Lane D. Every PendingIntent a widget uses. Identity: activities differ by requestCode, broadcasts by a data URI
 * (wakelu-widget://<op>/<id>), so each alarm's action stays distinct. All targets are explicit components.
 *  - Taps that open the app are activity PendingIntents sent by the launcher itself (no receiver trampoline).
 *  - Toggles need FLAG_MUTABLE so the host can add RemoteViews.EXTRA_CHECKED; everything else is IMMUTABLE.
 *  - Inside the large list only one template is allowed, so every list action (incl. "open") is a broadcast.
 */
internal object WidgetIntents {
    const val ACTION_TOGGLE = "com.lulabs.wakelu.widget.TOGGLE"
    const val ACTION_GROUP = "com.lulabs.wakelu.widget.GROUP_TOGGLE"
    const val ACTION_SKIP = "com.lulabs.wakelu.widget.SKIP"
    const val ACTION_UNDO = "com.lulabs.wakelu.widget.UNDO_SKIP"
    const val ACTION_LIST = "com.lulabs.wakelu.widget.LIST"
    const val ACTION_TICK = "com.lulabs.wakelu.widget.TICK"
    const val EXTRA_OP = "com.lulabs.wakelu.widget.extra.OP"
    const val EXTRA_ID = "com.lulabs.wakelu.widget.extra.ID"
    const val OP_TOGGLE = 1
    const val OP_GROUP = 2
    const val OP_OPEN = 3

    private const val IMM = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private const val MUT = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun receiverIntent(ctx: Context, action: String, id: Long = 0): Intent =
        Intent(action).setComponent(ComponentName(ctx, WidgetActionReceiver::class.java))
            .setData(Uri.parse("wakelu-widget://${action.substringAfterLast('.').lowercase()}/$id"))
            .putExtra(EXTRA_ID, id)

    private fun rc(id: Long, op: Int): Int = ((id % 0x0FFFFFFFL).toInt() shl 3) or op

    private fun newTask(i: Intent): Intent = i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Alarm list underneath the editor, so Back from the editor lands in the app, not on an empty task. */
    fun editStack(ctx: Context, alarmId: Long): Array<Intent> =
        arrayOf(Nav.main(ctx, alarmId), Nav.edit(ctx, alarmId))

    fun edit(ctx: Context, alarmId: Long): PendingIntent =
        PendingIntent.getActivities(ctx, rc(alarmId, 1), editStack(ctx, alarmId), IMM)

    fun add(ctx: Context): PendingIntent = PendingIntent.getActivities(ctx, rc(0, 2), editStack(ctx, 0), IMM)

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, rc(0, 3), Nav.main(ctx), IMM)

    fun alarmCheck(ctx: Context): PendingIntent =
        PendingIntent.getActivities(ctx, rc(0, 4), arrayOf(Nav.main(ctx), Nav.alarmCheck(ctx)), IMM)

    fun toggle(ctx: Context, alarmId: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, receiverIntent(ctx, ACTION_TOGGLE, alarmId), MUT)

    fun groupToggle(ctx: Context, groupId: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, receiverIntent(ctx, ACTION_GROUP, groupId), MUT)

    fun skip(ctx: Context, alarmId: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, receiverIntent(ctx, ACTION_SKIP, alarmId), IMM)

    fun undo(ctx: Context, alarmId: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, receiverIntent(ctx, ACTION_UNDO, alarmId), IMM)

    /** The large list's single template; items add EXTRA_OP + EXTRA_ID (+ EXTRA_CHECKED from the host). */
    /** Coordinator (R1 M3 / W3): the large list's single template is an ACTIVITY PendingIntent (a no-display
     *  trampoline the launcher starts itself — a widget tap is an allowed activity start), because a broadcast that
     *  then starts the editor can be blocked by Android 14+ background-activity-launch rules on some launchers.
     *  Toggles from the list are forwarded by the trampoline to [WidgetActionReceiver] as an explicit broadcast. */
    fun listTemplate(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, rc(0, 5),
            Intent(ACTION_LIST).setComponent(ComponentName(ctx, WidgetListTapActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS),
            MUT)

    fun fill(op: Int, id: Long): Intent = Intent().putExtra(EXTRA_OP, op).putExtra(EXTRA_ID, id)

    fun tick(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, receiverIntent(ctx, ACTION_TICK), IMM)

    /** Used by WidgetListTapActivity for list "open" taps (and by the receiver as a legacy path). */
    fun startEdit(ctx: Context, alarmId: Long) {
        try { ctx.startActivities(editStack(ctx, alarmId).also { newTask(it[0]) }) } catch (t: Throwable) {
            android.util.Log.w("Wakelu", "startEdit failed: alarm $alarmId", t)   // QA vc2 Step 7 (a): never silent
        }
    }
}
