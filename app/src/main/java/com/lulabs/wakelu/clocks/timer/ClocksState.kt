package com.lulabs.wakelu.clocks.timer

/*
 * Wakelu 0.4 "Clocks" (lane E1): everything 0.4 persists, as one immutable value (SPEC §8). Lane A's ClocksStore
 * keeps it as `clocks04.json` (ClocksCodec) in device-protected storage and passes every load through
 * [ClocksEngine.rebase]. PURE KOTLIN.
 */

/**
 * The whole 0.4 clocks state. [timers] in list order (creation order; <= 20); [presets] (<= 24, defaults
 * [Presets.DEFAULTS] until edited); [lastFinished] for "Repeat last timer"; [stopwatch]; [cities] = the world-clock
 * list (opaque keys owned by lane E2, the user's order, no duplicates, <= 30); [lastTab] = the tab a launcher start opens
 * (0 alarm, 1 world clock, 2 stopwatch, 3 timer). The JSON document carries [VERSION].
 */
data class ClocksState(
    val timers: List<TimerItem> = emptyList(),
    val presets: List<Preset> = Presets.DEFAULTS,
    val lastFinished: LastTimer? = null,
    val stopwatch: StopwatchState = StopwatchState(),
    val cities: List<String> = emptyList(),
    val lastTab: Int = TAB_ALARM,
) {
    fun timer(id: String): TimerItem? = timers.firstOrNull { it.id == id }

    companion object {
        /** Version written by [ClocksCodec.encode]; a newer file keeps its known fields (with a warning). */
        const val VERSION = 1
        const val TAB_ALARM = 0
        const val TAB_WORLD = 1
        const val TAB_STOPWATCH = 2
        const val TAB_TIMER = 3
        fun tabOk(t: Int): Boolean = t in TAB_ALARM..TAB_TIMER
    }
}

/** State-wide helpers that span timers and the stopwatch. */
object ClocksEngine {
    /**
     * Re-express every running / ringing anchor (timers + stopwatch) in the current boot ([Clock.rebase]). Lossless
     * (every remaining / elapsed / overtime value at [now] is unchanged), idempotent, never fires anything: call it on
     * every load, after boot and on ACTION_TIME_CHANGED / ACTION_TIMEZONE_CHANGED, then [TimerEngine.tick] for events.
     * Returns the same instance when nothing changed.
     */
    fun rebase(state: ClocksState, now: Now): ClocksState {
        var changed = false
        val timers = state.timers.map { t ->
            val a = t.anchor
            if (a == null || (t.phase != TimerPhase.RUNNING && t.phase != TimerPhase.RINGING)) t
            else {
                val na = Clock.rebase(a, now)
                if (na == a) t else { changed = true; t.copy(anchor = na) }
            }
        }
        val sw = StopwatchEngine.rebase(state.stopwatch, now)
        if (sw != state.stopwatch) changed = true
        return if (changed) state.copy(timers = timers, stopwatch = sw) else state
    }

    /** Remember the tab a launcher start opens (ignored when out of range). */
    fun setLastTab(state: ClocksState, tab: Int): ClocksState =
        if (!ClocksState.tabOk(tab) || tab == state.lastTab) state else state.copy(lastTab = tab)
}
