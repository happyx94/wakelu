package com.lulabs.wakelu.ui.x02

import android.content.Context
import android.content.Intent

/*
 * Intents into the 0.2 screens (lane U draft). Phase B may fold these into ui/Nav.kt (a CONTRACT file, so lane U can't
 * edit it). Class names here must match the manifest entries listed in ui.md.
 */
object X02Nav {
    const val EXTRA_ALARM_ID = "com.lulabs.wakelu.extra.ALARM_ID"   // same key as Nav.EXTRA_ALARM_ID
    const val EXTRA_RING_AT = "com.lulabs.wakelu.extra.RING_AT"
    const val EXTRA_TOKEN = "com.lulabs.wakelu.extra.APPROVAL_TOKEN"

    fun daysOff(ctx: Context): Intent = Intent(ctx, DaysOffActivity::class.java)
    fun backup(ctx: Context): Intent = Intent(ctx, BackupActivity::class.java)
    fun recentChanges(ctx: Context): Intent = Intent(ctx, RecentChangesActivity::class.java)

    /** Full-screen intent target of the "Still up?" notification (channel wake_check). */
    fun stillUp(ctx: Context, alarmId: Long): Intent =
        Intent(ctx, StillUpActivity::class.java).putExtra(EXTRA_ALARM_ID, alarmId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    /** Full-screen intent target at Engine.sunriseStart for the MAIN ring at [ringAt]. */
    fun sunrise(ctx: Context, alarmId: Long, ringAt: Long): Intent =
        Intent(ctx, SunriseActivity::class.java).putExtra(EXTRA_ALARM_ID, alarmId).putExtra(EXTRA_RING_AT, ringAt)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    /** Guard-rail confirm for a change registered with the host under [token]. */
    fun confirm(ctx: Context, token: String): Intent =
        Intent(ctx, DeepLinkConfirmActivity::class.java).putExtra(EXTRA_TOKEN, token)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** R5c N-3: ONE confirm screen for several requests (e.g. every guarded match of a DISMISS_ALARM). */
    const val EXTRA_TOKENS = "com.lulabs.wakelu.extra.TOKENS"
    fun confirmAll(ctx: Context, tokens: List<String>): Intent =
        Intent(ctx, DeepLinkConfirmActivity::class.java).putStringArrayListExtra(EXTRA_TOKENS, ArrayList(tokens))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
