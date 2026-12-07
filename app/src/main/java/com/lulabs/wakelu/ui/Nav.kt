package com.lulabs.wakelu.ui

import android.content.Context
import android.content.Intent

/*
 * Intents into the app's screens, used by notifications, widgets and intent handlers. CONTRACT FILE: frozen
 * signatures; lane C (app UI) owns the activities (class names are fixed by the manifest).
 */
object Nav {
    const val EXTRA_ALARM_ID = "com.lulabs.wakelu.extra.ALARM_ID"
    const val EXTRA_GROUP_ID = "com.lulabs.wakelu.extra.GROUP_ID"
    const val EXTRA_HOUR = "com.lulabs.wakelu.extra.HOUR"
    const val EXTRA_MINUTE = "com.lulabs.wakelu.extra.MINUTE"
    const val EXTRA_HIGHLIGHT = "com.lulabs.wakelu.extra.HIGHLIGHT"

    /** The alarm list; [highlightId] != 0 scrolls to and briefly highlights that alarm. */
    fun main(ctx: Context, highlightId: Long = 0): Intent =
        Intent(ctx, MainActivity::class.java).putExtra(EXTRA_HIGHLIGHT, highlightId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Edit alarm [alarmId], or a new alarm when 0 (optionally preset to [hour]:[minute] and group [groupId]). */
    fun edit(ctx: Context, alarmId: Long = 0, groupId: Long = 0, hour: Int = -1, minute: Int = -1): Intent =
        Intent(ctx, EditAlarmActivity::class.java).putExtra(EXTRA_ALARM_ID, alarmId).putExtra(EXTRA_GROUP_ID, groupId)
            .putExtra(EXTRA_HOUR, hour).putExtra(EXTRA_MINUTE, minute)

    fun alarmCheck(ctx: Context): Intent = Intent(ctx, AlarmCheckActivity::class.java)
    fun widgetGallery(ctx: Context): Intent = Intent(ctx, WidgetGalleryActivity::class.java)
    fun settings(ctx: Context): Intent = Intent(ctx, SettingsActivity::class.java)
}
