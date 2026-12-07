package com.lulabs.wakelu.clocks.bed

import android.content.Context
import android.content.SharedPreferences

/*
 * Wakelu 0.4 (lane X): the Bedtime reminder's settings + bookkeeping, in device-protected SharedPreferences
 * (readable in direct boot, like X02State; NOT in Android Auto Backup: the backup rules include only the store file,
 * and D-X1 says "Not in backup"). Losing this file is harmless: the switch goes back to Off (the default).
 *   enabled          switch (default false)
 *   goal_min         sleep goal 360..600 step 30 (default 480)
 *   lead_min         remind 0 / 15 / 30 / 60 min before bedtime (default 15)
 *   dismissed_key    "alarmId@ringAt" of the ring "Not tonight" was pressed for (sticks for that ring only)
 *   last_posted_key  "alarmId@ringAt" of the ring a reminder was already posted for (one reminder per ring)
 */
object BedtimePrefs {
    private const val FILE = "wakelu_clocks_bedtime"
    private const val K_ENABLED = "enabled"
    private const val K_GOAL = "goal_min"
    private const val K_LEAD = "lead_min"
    private const val K_DISMISSED = "dismissed_key"
    private const val K_POSTED = "last_posted_key"

    data class Values(val enabled: Boolean, val goalMin: Int, val leadMin: Int, val dismissedKey: String?,
                      val lastPostedKey: String?)

    private fun prefs(ctx: Context): SharedPreferences {
        val app = ctx.applicationContext ?: ctx
        val de = if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
        return de.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun read(ctx: Context): Values = try {
        val p = prefs(ctx)
        Values(
            enabled = p.getBoolean(K_ENABLED, false),
            goalMin = BedtimePlan.snapGoal(p.getInt(K_GOAL, BedtimePlan.GOAL_DEFAULT)),
            leadMin = BedtimePlan.snapLead(p.getInt(K_LEAD, BedtimePlan.LEAD_DEFAULT)),
            dismissedKey = p.getString(K_DISMISSED, null),
            lastPostedKey = p.getString(K_POSTED, null),
        )
    } catch (t: Throwable) {
        Values(false, BedtimePlan.GOAL_DEFAULT, BedtimePlan.LEAD_DEFAULT, null, null)
    }

    fun setEnabled(ctx: Context, on: Boolean) = edit(ctx) { putBoolean(K_ENABLED, on) }
    fun setGoal(ctx: Context, min: Int) = edit(ctx) { putInt(K_GOAL, BedtimePlan.snapGoal(min)) }
    fun setLead(ctx: Context, min: Int) = edit(ctx) { putInt(K_LEAD, BedtimePlan.snapLead(min)) }
    fun setDismissed(ctx: Context, key: String?) = edit(ctx) { if (key == null) remove(K_DISMISSED) else putString(K_DISMISSED, key) }
    fun setPosted(ctx: Context, key: String?) = edit(ctx) { if (key == null) remove(K_POSTED) else putString(K_POSTED, key) }

    /** commit(), not apply(): these are rare, tiny writes, and "one reminder per ring" must survive a process death
     *  right after the post (the receiver's process can be killed as soon as onReceive returns). */
    private inline fun edit(ctx: Context, f: SharedPreferences.Editor.() -> Unit): Boolean = try {
        prefs(ctx).edit().apply(f).commit()
    } catch (t: Throwable) { false }
}
