package com.lulabs.wakelu.clocks.world

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks", lane E2: the world-clock converter strip ("drag the time"). PURE KOTLIN (java.time only).
 *
 * Model: position 0 = "now" (the exact instant; double-tap returns here). Positions k != 0 sit on a grid of
 * `stepMin`-minute marks in HOME local time: k = +1 is the first mark after now, k = -1 the last mark at or before now
 * (when now is exactly on a mark, +/-1 are the neighbouring marks). The range is clamped to marks within
 * +/-`rangeHours` of now (inclusive), so with the defaults (15 min, 24 h) there are at most 96 marks each way.
 *
 * DST safety: the grid base (the last mark at or before now) is found from now's home wall-clock time, then every
 * mark is reached by ADDING MINUTES TO THE INSTANT, never by local-time arithmetic. Across a DST change the marks stay
 * exactly stepMin apart in real time and the label (homeTimeAt) shows the real wall-clock time: LA's spring-forward
 * day reads 01:30, 01:45, 03:00, 03:15 (no 02:xx); its fall-back day reads 01:45 PDT, 01:00 PST, 01:15 PST. Every UTC
 * offset in use since 2000 is a multiple of 15 minutes and every DST change moves the clock by 30 or 60 minutes, so
 * with stepMin = 15 (or any divisor of 15) the marks stay on the wall-clock grid after a change too; larger steps can
 * read as off-grid (e.g. 00:30) only after a 30-minute change.
 *
 * "Set an alarm at this time" = [Converter.alarmFor]: a one-off alarm in home time at the instant's home wall-clock
 * date + time (rounded UP to a whole minute, so it is never before the instant).
 */

/**
 * Home wall-clock date + time for a one-off alarm (see [Converter.alarmFor]).
 * @property date home local date.
 * @property hour 0-23.
 * @property minute 0-59.
 * @property epochMs the instant the alarm stands for (the requested instant rounded up to a whole minute).
 * @property laterOfOverlap true when this wall-clock time occurs twice that day (fall-back overlap) and the instant is
 *   the SECOND occurrence. The alarm engine rings a one-off at the FIRST occurrence (engine Sched.instantFor), i.e. one
 *   DST shift earlier than the scrubbed instant — the UI should mention it or accept it.
 */
data class AlarmAt(
    val date: LocalDate,
    val hour: Int,
    val minute: Int,
    val epochMs: Long,
    val laterOfOverlap: Boolean,
)

/**
 * The strip positions for one "now" (create with [Converter.steps]). Immutable; create a new one when now moves
 * (e.g. each minute while the strip is idle).
 * @property nowEpochMs the instant at position 0.
 * @property homeZone the home zone whose wall-clock grid the marks follow.
 * @property stepMin minutes between marks.
 * @property rangeHours how far the strip reaches each way.
 * @property gridBaseEpochMs the last mark at or before now.
 * @property onGrid true when now is exactly a mark.
 * @property minSteps the lowest valid position (<= 0).
 * @property maxSteps the highest valid position (>= 0).
 */
class Steps internal constructor(
    val nowEpochMs: Long,
    val homeZone: ZoneId,
    val stepMin: Int,
    val rangeHours: Int,
    val gridBaseEpochMs: Long,
    val onGrid: Boolean,
) {
    private val stepMs = stepMin * 60_000L
    private val rangeMs = rangeHours * 3_600_000L

    val maxSteps: Int = Math.floorDiv(nowEpochMs + rangeMs - gridBaseEpochMs, stepMs).toInt()

    val minSteps: Int = run {
        // onGrid: base + k*S >= now - R.  Off grid (k < 0 maps to base + (k+1)*S): base + (k+1)*S >= now - R.
        val num = nowEpochMs - rangeMs - gridBaseEpochMs
        val c = -Math.floorDiv(-num, stepMs) // ceil(num / S)
        (if (onGrid) c else c - 1).toInt().coerceAtMost(0)
    }

    /** Total number of positions (including 0 = now). */
    val count: Int get() = maxSteps - minSteps + 1

    /** [k] clamped into [minSteps, maxSteps]. */
    fun clamp(k: Int): Int = k.coerceIn(minSteps, maxSteps)

    /** True when position [k] (after clamping) is "now". */
    fun isNow(k: Int): Boolean = clamp(k) == 0

    /** The instant at position [offsetSteps] (clamped to the range). Strictly increasing in the position. */
    fun instantAt(offsetSteps: Int): Long {
        val k = clamp(offsetSteps)
        return when {
            k == 0 -> nowEpochMs
            onGrid || k > 0 -> gridBaseEpochMs + k * stepMs
            else -> gridBaseEpochMs + (k + 1) * stepMs
        }
    }

    /** Home wall-clock date + time at position [offsetSteps] — the strip's label (real local time, DST-correct). */
    fun homeTimeAt(offsetSteps: Int): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(instantAt(offsetSteps)), homeZone)

    /** Minutes between now and position [offsetSteps] (signed; 0 at now). */
    fun minutesFromNow(offsetSteps: Int): Long = Math.floorDiv(instantAt(offsetSteps) - nowEpochMs, 60_000L)

    /** The valid position whose instant is closest to [epochMs] (ties go to the earlier position). */
    fun nearestStep(epochMs: Long): Int {
        val guess = when {
            epochMs == nowEpochMs -> 0
            onGrid || epochMs > nowEpochMs -> Math.floorDiv(epochMs - gridBaseEpochMs, stepMs).toInt()
            else -> Math.floorDiv(epochMs - gridBaseEpochMs, stepMs).toInt() - 1
        }
        var best = clamp(guess)
        var bestD = Math.abs(instantAt(best) - epochMs)
        for (k in clamp(guess - 2)..clamp(guess + 2)) {
            val d = Math.abs(instantAt(k) - epochMs)
            if (d < bestD || (d == bestD && k < best)) { best = k; bestD = d }
        }
        return best
    }
}

/** Converter-strip math: [steps] builds the positions, [alarmFor] turns a scrubbed instant into a one-off alarm time. */
object Converter {
    const val DEFAULT_STEP_MIN = 15
    const val DEFAULT_RANGE_HOURS = 24

    /**
     * Positions for the strip around [nowEpochMs] in [homeZone]: grid of [stepMin]-minute marks in home wall-clock time,
     * clamped to +/-[rangeHours]. [stepMin] must divide 1440 and be 1..720; [rangeHours] must be 1..168
     * (IllegalArgumentException otherwise).
     */
    fun steps(nowEpochMs: Long, homeZone: ZoneId, stepMin: Int = DEFAULT_STEP_MIN, rangeHours: Int = DEFAULT_RANGE_HOURS): Steps {
        require(stepMin in 1..720 && 1440 % stepMin == 0) { "stepMin must divide 1440: $stepMin" }
        require(rangeHours in 1..168) { "rangeHours out of range: $rangeHours" }
        val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), homeZone)
        val stepSec = stepMin * 60L
        val sinceMarkMs = (local.toLocalTime().toSecondOfDay() % stepSec) * 1000L + local.nano / 1_000_000
        val base = nowEpochMs - sinceMarkMs
        return Steps(nowEpochMs, homeZone, stepMin, rangeHours, base, sinceMarkMs == 0L)
    }

    /**
     * The one-off alarm for "Set an alarm at this time": the home wall-clock date + time of [instantEpochMs] rounded UP
     * to a whole minute (a mark is already whole; "now" with seconds becomes the next minute). See [AlarmAt.laterOfOverlap]
     * for the fall-back hour.
     */
    fun alarmFor(instantEpochMs: Long, homeZone: ZoneId): AlarmAt {
        val t = -Math.floorDiv(-instantEpochMs, 60_000L) * 60_000L // ceil to the minute
        val inst = Instant.ofEpochMilli(t)
        val rules = homeZone.rules
        val ldt = LocalDateTime.ofInstant(inst, homeZone)
        val valid = rules.getValidOffsets(ldt)
        val actual = rules.getOffset(inst).totalSeconds
        var maxOff = Int.MIN_VALUE
        for (o in valid) if (o.totalSeconds > maxOff) maxOff = o.totalSeconds
        val later = valid.size > 1 && actual < maxOff // larger offset = earlier instant for the same wall time
        return AlarmAt(ldt.toLocalDate(), ldt.hour, ldt.minute, t, later)
    }
}
