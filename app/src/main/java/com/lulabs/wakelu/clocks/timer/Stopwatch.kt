package com.lulabs.wakelu.clocks.timer

/*
 * Wakelu 0.4 "Clocks" (lane E1): the stopwatch + laps (SPEC §4). PURE KOTLIN. Elapsed time = [accumulatedMs] +
 * the time since [StopwatchState.anchor] while running (TimeBase.kt rule), so it never drifts and survives process
 * death and reboot. Laps store lap END totals; lap / split rows are derived, so they can never disagree with the total.
 */

enum class StopwatchPhase { IDLE, RUNNING, PAUSED }

/**
 * Invariants (kept by [StopwatchEngine], enforced by [ClocksCodec.decode]): IDLE = accumulated 0, no anchor, no laps;
 * RUNNING = anchor != null; PAUSED = anchor null; [laps] non-decreasing, each >= 0, at most 999, and (when not
 * running) each <= [accumulatedMs].
 */
data class StopwatchState(
    val phase: StopwatchPhase = StopwatchPhase.IDLE,
    /** Time counted before the current run (all of it when PAUSED). */
    val accumulatedMs: Long = 0L,
    /** RUNNING: when the current run started. Otherwise null. */
    val anchor: Anchor? = null,
    /** Lap END totals (elapsed at each lap press), oldest first. */
    val laps: List<Long> = emptyList(),
)

/** One lap row: [index] 1-based, [lapMs] = this lap's own time, [splitMs] = the total at its end. [isBest] (fastest)
 *  / [isWorst] (slowest) only with >= 3 completed laps that are not all equal; ties -> the earliest lap. */
data class LapRow(val index: Int, val lapMs: Long, val splitMs: Long, val isBest: Boolean = false, val isWorst: Boolean = false)

/** Result of a stopwatch transition ([refusal] null = applied). */
data class SwStep(val state: StopwatchState, val refusal: Refusal? = null) {
    val ok: Boolean get() = refusal == null
}

object StopwatchEngine {
    const val MAX_LAPS = 999

    /** Elapsed time at [now] (never below the last lap end, so a lap can never be negative). */
    fun elapsed(sw: StopwatchState, now: Now): Long {
        val a = sw.anchor
        val raw = if (sw.phase == StopwatchPhase.RUNNING && a != null) Clock.satAdd(sw.accumulatedMs, Clock.elapsedSince(a, now)) else sw.accumulatedMs
        val last = sw.laps.lastOrNull() ?: 0L
        return if (raw < last) last else raw
    }

    /** IDLE -> RUNNING from 0 (PAUSED: WRONG_PHASE, use [resume]). */
    fun start(sw: StopwatchState, now: Now): SwStep =
        if (sw.phase != StopwatchPhase.IDLE) SwStep(sw, Refusal.WRONG_PHASE)
        else SwStep(StopwatchState(StopwatchPhase.RUNNING, 0L, Anchor.of(now), emptyList()))

    /** RUNNING -> PAUSED (the shown time is frozen exactly). */
    fun pause(sw: StopwatchState, now: Now): SwStep =
        if (sw.phase != StopwatchPhase.RUNNING) SwStep(sw, Refusal.WRONG_PHASE)
        else SwStep(sw.copy(phase = StopwatchPhase.PAUSED, accumulatedMs = elapsed(sw, now), anchor = null))

    /** PAUSED -> RUNNING, continuing from the paused time. */
    fun resume(sw: StopwatchState, now: Now): SwStep =
        if (sw.phase != StopwatchPhase.PAUSED) SwStep(sw, Refusal.WRONG_PHASE)
        else SwStep(sw.copy(phase = StopwatchPhase.RUNNING, anchor = Anchor.of(now)))

    /** Record a lap (RUNNING only: WRONG_PHASE otherwise; LAP_LIMIT at 999 laps). */
    fun lap(sw: StopwatchState, now: Now): SwStep {
        if (sw.phase != StopwatchPhase.RUNNING) return SwStep(sw, Refusal.WRONG_PHASE)
        if (sw.laps.size >= MAX_LAPS) return SwStep(sw, Refusal.LAP_LIMIT)
        return SwStep(sw.copy(laps = sw.laps + elapsed(sw, now)))
    }

    /** Any phase -> IDLE (time and laps cleared). */
    @Suppress("UNUSED_PARAMETER")
    fun reset(sw: StopwatchState): SwStep = SwStep(StopwatchState())

    /** Re-express the running anchor in the current boot (see [Clock.rebase]); other phases unchanged. */
    fun rebase(sw: StopwatchState, now: Now): StopwatchState {
        val a = sw.anchor ?: return sw
        return if (sw.phase == StopwatchPhase.RUNNING) sw.copy(anchor = Clock.rebase(a, now)) else sw
    }

    /** Completed lap rows, oldest first (the UI shows them newest first). */
    fun laps(sw: StopwatchState): List<LapRow> {
        val n = sw.laps.size
        if (n == 0) return emptyList()
        val lapMs = LongArray(n)
        var prev = 0L
        for (i in 0 until n) { lapMs[i] = sw.laps[i] - prev; prev = sw.laps[i] }
        val (best, worst) = bestWorst(lapMs)
        return List(n) { i -> LapRow(i + 1, lapMs[i], sw.laps[i], i == best, i == worst) }
    }

    /** The lap in progress (index = completed + 1, lapMs = elapsed - last lap end, splitMs = elapsed); null when IDLE. */
    fun currentLap(sw: StopwatchState, now: Now): LapRow? {
        if (sw.phase == StopwatchPhase.IDLE) return null
        val e = elapsed(sw, now)
        return LapRow(sw.laps.size + 1, e - (sw.laps.lastOrNull() ?: 0L), e)
    }

    /** (best index, worst index), 0-based, -1 = none: needs >= 3 laps that are not all equal; ties -> earliest. */
    fun bestWorst(lapMs: LongArray): Pair<Int, Int> {
        if (lapMs.size < 3) return -1 to -1
        var b = 0
        var w = 0
        for (i in 1 until lapMs.size) {
            if (lapMs[i] < lapMs[b]) b = i
            if (lapMs[i] > lapMs[w]) w = i
        }
        return if (lapMs[b] == lapMs[w]) -1 to -1 else b to w
    }
}

/** Language of the shared lap text. */
enum class LapLang { EN, ZH }

/** Copy / Share laps as plain text (SPEC §4): durations only, so it reads the same in 12 h and 24 h. */
object LapText {
    /**
     * Header "Stopwatch  01:23.45" / 「碼錶  01:23.45」 ([totalMs]), then — when there are laps — a column header and
     * one line per row: lap number (2+ digits), lap time, total, and "Fastest" / "Slowest" (「最快」/「最慢」).
     * Columns are right-aligned with spaces (lines up in a monospace font, no trailing spaces). [newestFirst] = the
     * screen's order. Times use [DurationFormat.stopwatch] (centiseconds floored).
     */
    fun format(rows: List<LapRow>, totalMs: Long, lang: LapLang, newestFirst: Boolean = true): String {
        val en = lang == LapLang.EN
        val sb = StringBuilder()
        sb.append(if (en) "Stopwatch" else "碼錶").append("  ").append(DurationFormat.stopwatch(totalMs))
        if (rows.isEmpty()) return sb.toString()
        val hLap = if (en) "Lap" else "圈數"
        val hTime = if (en) "Lap time" else "單圈時間"
        val hTotal = if (en) "Total" else "總時間"
        val ordered = if (newestFirst) rows.sortedByDescending { it.index } else rows.sortedBy { it.index }
        val idx = ordered.map { it.index.toString().padStart(2, '0') }
        val laps = ordered.map { DurationFormat.stopwatch(it.lapMs) }
        val tots = ordered.map { DurationFormat.stopwatch(it.splitMs) }
        // UX-N9 (= R2-N1): pad by display columns, so the full-width zh headers (圈數 = 4 columns) line up too
        val w0 = maxOf(cols(hLap), idx.maxOf { cols(it) })
        val w1 = maxOf(cols(hTime), laps.maxOf { cols(it) })
        val w2 = maxOf(cols(hTotal), tots.maxOf { cols(it) })
        sb.append('\n').append(pad(hLap, w0)).append("  ").append(pad(hTime, w1)).append("  ").append(pad(hTotal, w2))
        for (k in ordered.indices) {
            val r = ordered[k]
            sb.append('\n').append(pad(idx[k], w0)).append("  ").append(pad(laps[k], w1)).append("  ").append(pad(tots[k], w2))
            if (r.isBest) sb.append("  ").append(if (en) "Fastest" else "最快")
            if (r.isWorst) sb.append("  ").append(if (en) "Slowest" else "最慢")
        }
        return sb.toString()
    }

    /** Monospace display columns of [s]: East Asian wide / full-width characters count 2 (UAX #11 W and F). */
    fun cols(s: String): Int {
        var n = 0; var i = 0
        while (i < s.length) { val cp = s.codePointAt(i); i += Character.charCount(cp); n += if (wide(cp)) 2 else 1 }
        return n
    }

    private fun wide(cp: Int): Boolean =
        cp in 0x1100..0x115F || cp in 0x2E80..0x303E || cp in 0x3041..0x33FF || cp in 0x3400..0x4DBF ||
            cp in 0x4E00..0x9FFF || cp in 0xA000..0xA4CF || cp in 0xAC00..0xD7A3 || cp in 0xF900..0xFAFF ||
            cp in 0xFE30..0xFE4F || cp in 0xFF00..0xFF60 || cp in 0xFFE0..0xFFE6 || cp in 0x20000..0x3FFFD

    /** [s] right-aligned to [w] display columns. */
    private fun pad(s: String, w: Int): String { val c = cols(s); return if (c >= w) s else " ".repeat(w - c) + s }
}
