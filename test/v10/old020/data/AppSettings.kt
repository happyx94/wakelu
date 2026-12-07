// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/data/AppSettings.kt (sha256 f3f5c6003e490584), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.data

/*
 * App-wide settings. CONTRACT FILE (coordinator-owned): frozen fields; lanes may add fields WITH defaults.
 * Persisted by AlarmRepo in device-protected storage next to the alarms (readable before first unlock).
 */
data class AppSettings(
    /** 0 = follow system, 1 = light, 2 = dark (applied with UiModeManager.setApplicationNightMode). */
    val themeMode: Int = 0,
    /** Upcoming-alarm notification lead in minutes; 0 = off. */
    val upcomingLeadMin: Int = 30,
    /** Volume keys while ringing: 0 = snooze, 1 = dismiss, 2 = do nothing. */
    val volumeKeys: Int = 0,
    /** Ring this many minutes without an answer, then auto-snooze (if snoozes left) or stop + Missed notification. */
    val ringMinutes: Int = 10,
    /** Defaults for new alarms. */
    val defaultSnoozeMin: Int = 5,
    val defaultSnoozeMax: Int = 3,
    val defaultVolume: Int = 70,
    val defaultGradualSec: Int = 30,
    val defaultSound: String = "",
    val defaultVibrate: Boolean = true,
    /** Alarm list sort: 0 = by when it rings next, 1 = by time of day, 2 = custom order. */
    val sortMode: Int = 0,
    /** Alarm check items the user confirmed by hand (e.g. "samsung_never_sleeping", "hyperos_autostart"). */
    val healthAck: Set<String> = emptySet(),
)
