// Wakelu 1.0 lane U: VERBATIM copy of old011 app/src/main/java/com/lulabs/wakelu/engine/Model.kt (sha256 18dc0754c9bcc417), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old011 (test-only).
package com.lulabs.wakelu.v10.old011.engine

import java.time.DayOfWeek
import java.time.LocalDate

/*
 * Wakelu scheduling model. PURE KOTLIN: no android.* imports anywhere in this package (tools/jvm_test.sh enforces it).
 * CONTRACT FILE (coordinator-owned): field names, types and meanings below are frozen for every lane. Adding new
 * fields with defaults is allowed; renaming/removing/changing meaning is not.
 *
 * All instants are epoch milliseconds (UTC). All rings fall on whole minutes (second = 0, millis = 0) except a
 * snooze, which is "now + snoozeMin minutes" and therefore may carry seconds.
 */

/** Weekday bitmask: bit (DayOfWeek.value - 1), i.e. MON = 1 ... SUN = 64. 0 = not repeating (one-off). */
object Days {
    const val MON = 1
    const val TUE = 2
    const val WED = 4
    const val THU = 8
    const val FRI = 16
    const val SAT = 32
    const val SUN = 64
    const val WEEKDAYS = MON or TUE or WED or THU or FRI
    const val WEEKEND = SAT or SUN
    const val EVERY_DAY = WEEKDAYS or WEEKEND

    fun bit(d: DayOfWeek): Int = 1 shl (d.value - 1)
    fun has(mask: Int, d: DayOfWeek): Boolean = (mask and bit(d)) != 0
    fun count(mask: Int): Int = Integer.bitCount(mask and EVERY_DAY)
}

/**
 * A series ("then every [intervalMin] min x [count]"): after the main ring at the occurrence instant O, extra rings at
 * O + i * intervalMin minutes for i = 1..count (absolute minutes, so a series crossing a DST change keeps its spacing).
 * intervalMin 1..120, count 1..10.
 */
data class Series(val intervalMin: Int, val count: Int)

/**
 * One alarm definition (what the user set). Wall-clock time: an alarm keeps [hour]:[minute] local time in whatever
 * time zone the phone is in when it is computed.
 *
 * Occurrence rule (the "base occurrences", before skip/pause/series/snooze):
 *  - days != 0 (repeating): every local date D whose weekday is in [days].
 *  - days == 0 and date != null: only that local date.
 *  - days == 0 and date == null: the first local hh:mm strictly after [armedAt] (set whenever it is switched on/edited).
 * The instant for local date D is D at hour:minute in the zone; if that local time does not exist (DST gap) it is the
 * first valid instant after the gap (the transition instant); if it exists twice (DST overlap) it is the EARLIER one,
 * and it rings only once.
 */
data class Alarm(
    val id: Long,
    val hour: Int,
    val minute: Int,
    val days: Int = 0,
    val date: LocalDate? = null,
    val enabled: Boolean = true,
    val label: String = "",
    /** 0 = no group. */
    val groupId: Long = 0,
    /** For a one-off without a date: it rings at the first hh:mm strictly after this instant. */
    val armedAt: Long = 0,
    /** Base-occurrence instant to skip (the whole occurrence incl. its series). 0 = none. Stale values (in the past) are ignored. */
    val skipOccurrence: Long = 0,
    /** No occurrence whose local date is before this date rings ("paused until": it resumes ON this date). null = not paused. */
    val pausedUntil: LocalDate? = null,
    val series: Series? = null,
    /** "" = the app's default tone; "builtin:<name>" = a bundled tone in res/raw; otherwise a content:// or file URI string. */
    val sound: String = "",
    /** Per-alarm player gain 0..100 (applied to the player, never to the phone's alarm volume setting). */
    val volume: Int = 70,
    val vibrate: Boolean = true,
    /** 0 = basic, 1 = heartbeat, 2 = ticktock, 3 = waltz (patterns defined by the Android layer). */
    val vibrationPattern: Int = 0,
    /** Snooze interval in minutes; 0 = snooze off. */
    val snoozeMin: Int = 5,
    /** Max snoozes per occurrence; -1 = unlimited. */
    val snoozeMax: Int = 3,
    /** Gradual volume ramp in seconds; 0 = off. */
    val gradualSec: Int = 0,
    /** Manual sort position (lower first). */
    val order: Int = 0,
    val createdAt: Long = 0,
    /** A Test alarm from Alarm check: rings once, then deletes itself. Never shown in widgets. */
    val isTest: Boolean = false,
) {
    val repeating: Boolean get() = days != 0
    val oneOff: Boolean get() = days == 0
}

data class AlarmGroup(
    val id: Long,
    val name: String,
    val enabled: Boolean = true,
    val collapsed: Boolean = false,
    val order: Int = 0,
)

/**
 * Runtime state of one alarm (what has happened). Kept separate from the definition.
 * [watermark]: rings at or before this instant are done (fired, dismissed, missed or deliberately passed over).
 * The next ring is always the earliest candidate strictly after the watermark, so a re-arm after a reboot finds a ring
 * that should have happened while the phone was off (its instant <= now) and the Android layer decides late vs missed.
 */
data class AlarmState(
    val alarmId: Long,
    val watermark: Long = 0,
    /** Pending snooze ring instant; 0 = none. Any ring of this alarm consumes (clears) a pending snooze. */
    val snoozeUntil: Long = 0,
    /** Snoozes used for [snoozeOccurrence]. */
    val snoozeCount: Int = 0,
    val snoozeOccurrence: Long = 0,
    /** The base occurrence whose remaining series rings were stopped ("turn off the rest"). 0 = none. */
    val seriesStopOccurrence: Long = 0,
)

enum class RingKind { MAIN, SERIES, SNOOZE }

/**
 * One concrete ring. [occurrence] = the base occurrence instant it belongs to; [index] 0 = main ring, 1..count = series
 * ring i; a SNOOZE ring carries the occurrence it was snoozed from and index -1.
 */
data class Ring(
    val alarmId: Long,
    val at: Long,
    val occurrence: Long,
    val index: Int,
    val kind: RingKind,
)

/** What the user did with a ringing alarm. */
enum class RingOutcome { DISMISS, DISMISS_STOP_SERIES, SNOOZE, MISSED }
