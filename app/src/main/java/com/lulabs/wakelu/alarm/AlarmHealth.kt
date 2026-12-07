package com.lulabs.wakelu.alarm

import android.content.Context
import android.content.Intent

/*
 * Alarm check: everything that could stop an alarm from ringing. CONTRACT FILE: frozen model + signatures;
 * lane B implements detection + fix intents, lane C draws the screen, lane D shows an amber chip when [needsAttention].
 */
enum class HealthStatus { OK, WARN, FAIL, MANUAL }

data class HealthItem(
    /** Stable key, e.g. "notifications", "exact_alarms", "full_screen", "battery", "background_restricted",
     *  "alarm_volume", "dnd", "channel", "samsung_never_sleeping", "hyperos_autostart", "hyperos_battery". */
    val key: String,
    val status: HealthStatus,
    /** Localized one-line title and a short explanation / guided steps (already localized). */
    val title: String,
    val detail: String,
    /** One-tap fix (a settings screen or the app's own request), or null. Callers start it with startActivity. */
    val fix: Intent?,
    /** Label for the fix button (localized), e.g. "Allow" / "Open settings". */
    val fixLabel: String? = null,
    /** MANUAL items (can't be detected): the user can mark them done; AppSettings.healthAck holds the keys. */
    val ackable: Boolean = false,
)

object AlarmHealth {
    /** All checks, most serious first. Cheap (no I/O beyond system service calls). */
    fun check(ctx: Context): List<HealthItem> = AlarmHealthImpl.check(ctx)
    /** true when any item is FAIL, or WARN for something that would silence or block an alarm. Drives the widget chip. */
    fun needsAttention(ctx: Context): Boolean = AlarmHealthImpl.needsAttention(ctx)
}
