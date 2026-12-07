package com.lulabs.wakelu.alarm

import android.content.Context
import android.content.SharedPreferences

/*
 * 0.2 (lane A): tiny bookkeeping for the wake-up check prompt and the sunrise, in device-protected SharedPreferences
 * (readable in direct boot; NOT in Android Auto Backup — the backup rules include only the store file). Keys are
 * "<alarmId>@<instant>". Losing this file is harmless: at worst a prompt / sunrise is shown once more. It never decides
 * whether an alarm rings (that is the store + Engine only).
 *   su_posted  — "Still up?" prompts already posted (don't re-alert on every re-arm, don't re-post a swiped one)
 *   sr_shown   — sunrise notifications already posted for that ring
 *   sr_stopped — "Stop sunrise" pressed for that ring (X02Host.sunriseStopped): never shown again for it
 */
object X02State {
    private const val PREFS = "wakelu_x02"
    const val SU_POSTED = "su_posted"
    const val SR_SHOWN = "sr_shown"
    const val SR_STOPPED = "sr_stopped"
    private const val KEEP_MS = 2 * 24 * 3600_000L

    private fun prefs(ctx: Context): SharedPreferences {
        val app = ctx.applicationContext ?: ctx
        val de = if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
        return de.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun key(alarmId: Long, at: Long): String = "$alarmId@$at"

    fun has(ctx: Context, set: String, key: String): Boolean = try {
        prefs(ctx).getStringSet(set, emptySet())?.contains(key) == true
    } catch (t: Throwable) { false }

    /** Adds [key]; drops entries whose instant is more than 2 days old. */
    fun add(ctx: Context, set: String, key: String, now: Long) {
        try {
            val p = prefs(ctx)
            val cur = p.getStringSet(set, emptySet()) ?: emptySet()
            val next = HashSet<String>()
            for (k in cur) if ((k.substringAfter('@', "").toLongOrNull() ?: 0L) > now - KEEP_MS) next.add(k)
            next.add(key)
            p.edit().putStringSet(set, next).apply()
        } catch (t: Throwable) { }
    }

    fun remove(ctx: Context, set: String, key: String) {
        try {
            val p = prefs(ctx)
            val cur = p.getStringSet(set, emptySet()) ?: return
            if (!cur.contains(key)) return
            p.edit().putStringSet(set, HashSet(cur).apply { remove(key) }).apply()
        } catch (t: Throwable) { }
    }
}
