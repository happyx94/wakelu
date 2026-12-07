package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): WHAT the ongoing timer / stopwatch notifications show (DECISIONS D-T2),
 * as plain data. PURE (JVM-tested); ClocksNotifs turns a plan into Notification.Builder calls + strings.
 *  - One notification per RUNNING / PAUSED timer, soonest first (RUNNING by time left, then PAUSED by time left,
 *    ties = list order), at most [MAX_CARDS]; the rest are counted in one plain "N more timers" notification.
 *  - A timer the user swiped away ([RtSide.hidden]) is left out (and not counted) until the user's next change to it.
 *  - RUNNING: Chronometer count-down to [TimerCard.whenWall] (no per-second re-posts); PAUSED: a static remaining time
 *    + the "Paused" chip (setShortCriticalText, SDK 36). No text ever holds a time that drifts.
 *  - RINGING / IDLE timers have no ongoing card (the ringing one is on the "Time's up" notification).
 */

/** Notification action buttons. */
enum class NAct { PAUSE, RESUME, ADD_MINUTE, STOP, SW_LAP, SW_PAUSE, SW_RESUME, SW_RESET }

data class TimerCard(
    val id: String,
    /** "" = unnamed (the notification shows the generic "Timer" title + its set length). */
    val name: String,
    val lengthMs: Long,
    val phase: TimerPhase,
    /** RUNNING: true (count-down Chronometer to [whenWall]); PAUSED: false. */
    val chronometer: Boolean,
    /** RUNNING: wall time it comes due; PAUSED: 0. */
    val whenWall: Long,
    /** Time left at plan time (PAUSED: frozen, shown as [staticText]). */
    val remainingMs: Long,
    /** PAUSED: the frozen time left ("4:12"); RUNNING: "" (the Chronometer shows it). */
    val staticText: String,
    val round: Int,
    val repeatTotal: Int,
    val actions: List<NAct>,
    /** SDK 36 status-chip text "Paused" (only while paused, D-T2). */
    val pausedChip: Boolean,
)

data class TimerNotifPlan(val cards: List<TimerCard>, val moreCount: Int) {
    /** Tags (RtCodes.timerTag) that must be on screen; any other clocks timer tag is cancelled. */
    val tags: List<String> get() = cards.map { RtCodes.timerTag(it.id) }
}

data class SwCard(
    val phase: StopwatchPhase,
    val chronometer: Boolean,
    /** RUNNING: wallNow - elapsed (Chronometer counts up from it); PAUSED: 0. */
    val whenWall: Long,
    val elapsedMs: Long,
    /** PAUSED: the frozen total ("1:23.45"); RUNNING: "". */
    val staticText: String,
    val laps: Int,
    val actions: List<NAct>,
)

object TimerNotifPlanner {
    const val MAX_CARDS = 3

    /**
     * 1.0 P2-N1: the shade orders one app's notifications by sort key (lexicographic). Cards keep the plan's order
     * (running first, soonest first) and the "N more timers" note comes after every card (it used to sort above them).
     */
    fun cardSortKey(index: Int): String = "c" + index.coerceIn(0, 99).toString().padStart(2, '0')
    const val MORE_SORT_KEY = "m"

    fun plan(state: ClocksState, now: Now, hidden: Set<String> = emptySet()): TimerNotifPlan {
        data class C(val idx: Int, val running: Boolean, val left: Long, val card: TimerCard)
        val cs = ArrayList<C>()
        state.timers.forEachIndexed { i, raw ->
            if (raw.id in hidden) return@forEachIndexed
            val t = TimerEngine.current(raw, now)
            when (t.phase) {
                TimerPhase.RUNNING -> {
                    val left = TimerEngine.remaining(t, now)
                    val due = TimerEngine.dueAtWall(t, now) ?: Clocksafe.add(now.wallMs, left)
                    cs += C(i, true, left, TimerCard(t.id, t.name, t.lengthMs, t.phase, true, due, left, "", t.round,
                        t.repeatTotal, listOf(NAct.PAUSE, NAct.ADD_MINUTE, NAct.STOP), false))
                }
                TimerPhase.PAUSED -> {
                    val left = t.remainingMs
                    cs += C(i, false, left, TimerCard(t.id, t.name, t.lengthMs, t.phase, false, 0L, left,
                        DurationFormat.hms(left, roundUp = true), t.round, t.repeatTotal,
                        listOf(NAct.RESUME, NAct.ADD_MINUTE, NAct.STOP), true))
                }
                else -> {}
            }
        }
        val sorted = cs.sortedWith(compareBy<C>({ if (it.running) 0 else 1 }, { it.left }, { it.idx }))
        val shown = sorted.take(MAX_CARDS).map { it.card }
        return TimerNotifPlan(shown, (sorted.size - shown.size).coerceAtLeast(0))
    }

    fun stopwatch(sw: StopwatchState, now: Now, hidden: Boolean): SwCard? {
        if (hidden || sw.phase == StopwatchPhase.IDLE) return null
        val e = StopwatchEngine.elapsed(sw, now)
        return if (sw.phase == StopwatchPhase.RUNNING)
            SwCard(sw.phase, true, Clocksafe.sub(now.wallMs, e), e, "", sw.laps.size, listOf(NAct.SW_LAP, NAct.SW_PAUSE))
        else SwCard(sw.phase, false, 0L, e, DurationFormat.stopwatch(e), sw.laps.size, listOf(NAct.SW_RESUME, NAct.SW_RESET))
    }
}

/** Saturating wall-time arithmetic (E1's Clock.satAdd / satSub under a short local name). */
internal object Clocksafe {
    fun add(a: Long, b: Long): Long = com.lulabs.wakelu.clocks.timer.Clock.satAdd(a, b)
    fun sub(a: Long, b: Long): Long = com.lulabs.wakelu.clocks.timer.Clock.satSub(a, b)
}
