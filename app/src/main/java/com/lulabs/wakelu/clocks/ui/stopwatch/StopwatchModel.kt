package com.lulabs.wakelu.clocks.ui.stopwatch

import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.LapRow
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState

/*
 * Wakelu 0.4 lane U1: PURE model of the Stopwatch tab (no android.*; JVM-tested in test/jvm/clocks_ui).
 * StopwatchActivity binds it: the big time, the Samsung-layout buttons, the laps table (newest first, the live lap on
 * top) with best / worst marks that are a word + an icon, never colour alone.
 */

/** Fastest / slowest lap (lane E1's rule: >= 3 completed laps that are not all equal; ties -> the earliest). */
enum class LapMark { NONE, BEST, WORST }

/** One row of the laps table. [number] is padded like the shared text (LapText): "01", "12", "100". [current] = the
 *  lap in progress (live; never marked). */
data class LapLine(
    val index: Int,
    val number: String,
    val lapMs: Long,
    val splitMs: Long,
    val lap: String,
    val split: String,
    val mark: LapMark,
    val current: Boolean,
)

/** The dock buttons. */
enum class SwButton { START, PAUSE, RESUME, LAP, RESET }

/** Samsung layout: [left] = Lap / Reset (none before the first start), [right] = Start / Pause / Resume.
 *  [leftEnabled] = false only for Lap at the 999-lap limit. */
data class SwControls(val left: SwButton?, val right: SwButton, val leftEnabled: Boolean)

object StopwatchModel {
    /** Laps drawn at first; "Show earlier laps" adds the rest in pages of this size (999 rows at once is slow). */
    const val PAGE = 100

    fun number(index: Int): String = index.toString().padStart(2, '0')

    fun line(r: LapRow, current: Boolean): LapLine = LapLine(
        index = r.index, number = number(r.index), lapMs = r.lapMs, splitMs = r.splitMs,
        lap = DurationFormat.stopwatch(r.lapMs), split = DurationFormat.stopwatch(r.splitMs),
        mark = when { current -> LapMark.NONE; r.isBest -> LapMark.BEST; r.isWorst -> LapMark.WORST; else -> LapMark.NONE },
        current = current,
    )

    /** Completed laps, newest first. */
    fun completed(sw: StopwatchState): List<LapLine> = StopwatchEngine.laps(sw).asReversed().map { line(it, false) }

    /** The live lap row: only once a lap exists (before that it would just repeat the big time) and not when IDLE. */
    fun current(sw: StopwatchState, now: Now): LapLine? {
        if (sw.laps.isEmpty()) return null
        return StopwatchEngine.currentLap(sw, now)?.let { line(it, true) }
    }

    /** The whole table, top to bottom: the live lap, then the completed laps newest first. */
    fun lines(sw: StopwatchState, now: Now): List<LapLine> = listOfNotNull(current(sw, now)) + completed(sw)

    fun controls(sw: StopwatchState): SwControls = when (sw.phase) {
        StopwatchPhase.IDLE -> SwControls(null, SwButton.START, true)
        StopwatchPhase.RUNNING -> SwControls(SwButton.LAP, SwButton.PAUSE, sw.laps.size < StopwatchEngine.MAX_LAPS)
        StopwatchPhase.PAUSED -> SwControls(SwButton.RESET, SwButton.RESUME, true)
    }

    /** The big time: "00:05.12", "1:00:00.00" (centiseconds floored). */
    fun big(sw: StopwatchState, now: Now): String = DurationFormat.stopwatch(StopwatchEngine.elapsed(sw, now))

    /** Index where the centiseconds (".12") start in [text] (drawn a little lighter), or -1. */
    fun centisStart(text: String): Int = text.lastIndexOf('.')

    /** Frames are needed only while it runs (paused / idle = one static draw, no ticker). */
    fun needsFrames(sw: StopwatchState): Boolean = sw.phase == StopwatchPhase.RUNNING

    /** Copy / Share make sense once it has been started (IDLE has no time and no laps by E1's invariant). */
    fun canShare(sw: StopwatchState): Boolean = sw.phase != StopwatchPhase.IDLE

    /** How many completed laps to draw: [shown] (>= one page) capped at [total]. */
    fun visibleCount(total: Int, shown: Int): Int = minOf(total, maxOf(shown, PAGE)).coerceAtLeast(0)

    /** The newest completed lap (for the polite TalkBack line after "Lap"), or null. */
    fun lastLap(sw: StopwatchState): LapLine? = StopwatchEngine.laps(sw).lastOrNull()?.let { line(it, false) }

    /** A Now for a frame (same rule as the Timer tab's ticker: TimerCards.frameNow). */
    fun frameNow(base: Now, elapsedMs: Long, wallMs: Long): Now = com.lulabs.wakelu.clocks.ui.timer.TimerCards.frameNow(base, elapsedMs, wallMs)
}

/**
 * 1.0 (QB-HyperOS, carried in PB_UX P2): Android 13+ shows its own "Copied" confirmation for a clipboard write, so the
 * app's toast would double it — but Xiaomi's HyperOS / MIUI shows none, and copying laps then gave no
 * feedback at all. Our toast: below API 33, or on a Xiaomi-family phone at any API level.
 */
object CopyConfirm {
    private val NO_SYSTEM_CHIP = setOf("xiaomi", "redmi", "poco")
    fun ownToast(sdk: Int, manufacturer: String?): Boolean =
        sdk < 33 || (manufacturer?.trim()?.lowercase(java.util.Locale.ROOT) ?: "") in NO_SYSTEM_CHIP
}
