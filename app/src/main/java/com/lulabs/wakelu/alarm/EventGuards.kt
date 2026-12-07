package com.lulabs.wakelu.alarm

import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import java.time.ZoneId

/*
 * Wakelu 1.0 lane FXR: two PURE guards on what another app can make Wakelu do (no android.*; JVM-tested in
 * test/jvm/v10_fxr, tools/v10_fxr_test.sh).
 *  - SEC10-S2: AlarmClock.ACTION_SNOOZE_ALARM's EXTRA_ALARM_SNOOZE_DURATION is capped to the app's own snooze range
 *    (1..60 min, the editor's and Rules.snoozeMinOk's maximum); before 1.0 any value up to 24 h was taken, so another
 *    app could push a ringing alarm a whole day away. The toast says the minutes really used.
 *  - SEC10-N1: QUICKBOOT_POWERON is not a protected broadcast on most phones (any app can send it), so it re-arms /
 *    reconciles only right after a real boot (elapsedRealtime < 10 min); otherwise it is logged and ignored. The
 *    protected BOOT_COMPLETED / LOCKED_BOOT_COMPLETED paths never ask this.
 *  - REL N2 (also pure, lives here for the same suite): which Missed notices of a clock / zone change pass get the
 *    "· clock changed" / "· time zone changed" suffix; 1.0 FXF F2: the zone pass judges a wall-clock ring by its
 *    pre-hop instant ([missedByZoneChange], JVM-tested in test/jvm/v10_fxf, tools/v10_fxf_test.sh).
 */
object EventGuards {
    /** The longest snooze another app may ask for (minutes) = the app's own snooze maximum. */
    const val SNOOZE_MAX_MIN = 60

    /** EXTRA_ALARM_SNOOZE_DURATION ([extraMin]; absent = -1) -> the override for Ringer.resolve: 1..60, or 0 = the
     *  alarm's own snooze length. */
    fun snoozeOverrideMin(extraMin: Int): Int = if (extraMin > 0) extraMin.coerceAtMost(SNOOZE_MAX_MIN) else 0

    /** The minutes the "Snoozed for N min" toast shows: the override, else the alarm's own [alarmSnoozeMin]. */
    fun snoozeShownMin(extraMin: Int, alarmSnoozeMin: Int): Int =
        snoozeOverrideMin(extraMin).takeIf { it > 0 } ?: alarmSnoozeMin

    const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    /** A QUICKBOOT_POWERON later than this after boot can't be the phone's own power-on broadcast. */
    const val QUICKBOOT_WINDOW_MS = 10 * 60_000L

    /** True when a QUICKBOOT_POWERON arriving [elapsedRealtimeMs] after boot is acted on (a real boot). */
    fun quickbootActs(elapsedRealtimeMs: Long): Boolean = elapsedRealtimeMs < QUICKBOOT_WINDOW_MS

    /** REL N2: a ring the TIME_SET / TIMEZONE_CHANGED pass finds missed was skipped BY the change only if the phone was
     *  already up at its instant ([ringAtMs] >= boot instant = [nowWallMs] - [elapsedRealtimeMs], both on the corrected
     *  clock); a ring before the boot was missed because the phone was off (network time arriving before the boot
     *  re-arm), so its notice gets no reason suffix. The notice itself posts either way (Principle #1). */
    fun missedByClockChange(ringAtMs: Long, nowWallMs: Long, elapsedRealtimeMs: Long): Boolean =
        ringAtMs >= nowWallMs - elapsedRealtimeMs

    /** 1.0 FXF F2 (QE-V RC2): the TIMEZONE_CHANGED pass's form of [missedByClockChange]. A wall-clock ring (MAIN /
     *  SERIES of an alarm that is not [absolute]) is judged by its PRE-hop instant: the instant its wall time had in
     *  the previous zone [from] (Engine.zoneWall of its occurrence, plus the ring's offset from it), against the boot
     *  instant. Before F2 it was judged by its new-zone instant, so a hop east larger than the uptime (Pacific ->
     *  Taipei, phone up 3 min: 6:49 PM Nov 10 became 10:49Z, before the 02:44Z boot) dropped "· time zone changed".
     *  An absolute ring (SNOOZE, WAKE_CHECK, a pinned one-off or Test alarm: ZoneHop.absoluteIds) keeps its own
     *  instant. [from] null = previous zone unknown -> true (this zone-change pass found it missed); the same rules ->
     *  the ring's own instant (pre-hop = post-hop). The TIME_SET pass keeps [missedByClockChange] as it is. */
    fun missedByZoneChange(ring: Ring, absolute: Boolean, from: ZoneId?, to: ZoneId, nowWallMs: Long, elapsedRealtimeMs: Long): Boolean {
        if (absolute || ring.kind == RingKind.SNOOZE || ring.kind == RingKind.WAKE_CHECK)
            return missedByClockChange(ring.at, nowWallMs, elapsedRealtimeMs)
        if (from == null) return true
        val pre = try {
            if (from == to || from.rules == to.rules) ring.at
            else Engine.zoneWall(ring.occurrence, to, from) + (ring.at - ring.occurrence)
        } catch (t: Throwable) { return true }
        return missedByClockChange(pre, nowWallMs, elapsedRealtimeMs)
    }
}
