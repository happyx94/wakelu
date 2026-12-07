package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules as R
import com.lulabs.wakelu.test.clocks.widget.F.MIN
import com.lulabs.wakelu.test.clocks.widget.F.S
import com.lulabs.wakelu.test.clocks.widget.F.W0

/* Chronometer bases (count-down ceiling, count-up floor, reboot = bootId change), the Chronometer's text, the paused
 * texts and which timers a widget shows. */
object BaseCases {
    private fun running(id: String, lenMs: Long, remMs: Long, a: Anchor, name: String = "") =
        TimerItem(id, name, lenMs, TimerPhase.RUNNING, remMs, lenMs, a)

    private fun paused(id: String, lenMs: Long, remMs: Long) = TimerItem(id, "", lenMs, TimerPhase.PAUSED, remMs, lenMs, null)
    private fun idle(id: String, lenMs: Long) = TimerItem(id, "", lenMs)

    /** What the Chronometer shows for [base] at elapsed [at] (count-down). */
    private fun shownDown(base: Long, at: Long) = R.chronoText(R.chronoSeconds(base, at, true))
    private fun shownUp(base: Long, at: Long) = R.chronoText(R.chronoSeconds(base, at, false))

    fun run() {
        // --- count-down base (ceiling seconds, 00:00 exactly at the due moment)
        val t5 = running("a", 5 * MIN, 5 * MIN, F.anchor(10 * S))
        val n0 = F.now(10 * S)
        val b = R.countdownBase(t5, n0)
        T.eq("base.countdown.value", b, 10 * S + 5 * MIN + R.CEIL_MS)
        T.eq("base.countdown.start-shows-05:00", shownDown(b!!, 10 * S), "05:00")
        T.eq("base.countdown.1ms-later-still-05:00", shownDown(b, 10 * S + 1), "05:00")
        T.eq("base.countdown.1s-later-04:59", shownDown(b, 11 * S), "04:59")
        T.eq("base.countdown.1ms-before-due-00:01", shownDown(b, 10 * S + 5 * MIN - 1), "00:01")
        T.eq("base.countdown.at-due-00:00", shownDown(b, 10 * S + 5 * MIN), "00:00")
        // the same base later in the same boot (a redraw mid-run) is identical: no drift, no jump on redraw
        T.eq("base.countdown.redraw-same-base", R.countdownBase(t5, F.now(10 * S + 123_456)), b)
        // property: shown seconds == ceil(remaining / 1000) at every ms sample of the run
        var bad = 0
        var at = 10 * S
        while (at <= 10 * S + 5 * MIN) {
            val rem = TimerEngine.remaining(t5, F.now(at))
            if (R.chronoSeconds(b, at, true) != (rem + 999) / 1000) bad++
            at += 997
        }
        T.check("base.countdown.ceil-property", bad == 0) { "$bad samples off" }

        // --- REBOOT: anchor in boot 1, read in boot 2 (elapsed restarted at 0; wall says 60 s passed)
        val anchorBoot1 = F.anchor(10 * S, b = 1)
        val tr = running("r", 5 * MIN, 5 * MIN, anchorBoot1)
        val afterBoot = Now(4 * S, W0 + 10 * S + 60 * S, 2)
        val rb = R.countdownBase(tr, afterBoot)
        T.eq("base.reboot.countdown-in-new-boot", rb, 4 * S + 4 * MIN + R.CEIL_MS)
        T.eq("base.reboot.countdown-shows-04:00", shownDown(rb!!, 4 * S), "04:00")
        T.check("base.reboot.old-base-would-be-wrong", R.countdownBase(tr, F.now(70 * S, b = 1)) != rb) { "same base across boots" }
        // phone off for longer than the timer: it rings in the new boot (no count-down base, an overtime base instead)
        val longOff = Now(2 * S, W0 + 10 * S + 7 * MIN, 2)
        T.eq("base.reboot.expired-no-countdown", R.countdownBase(tr, longOff), null)
        val ob = R.overtimeBase(tr, longOff)
        T.eq("base.reboot.overtime-2min", ob?.let { R.chronoSeconds(it, 2 * S, false) }, 120L)
        // stopwatch across a reboot: 90 s on the wall clock since the anchor -> base negative in the new boot
        val sw = StopwatchState(StopwatchPhase.RUNNING, 0L, F.anchor(1 * S, b = 1), emptyList())
        val nb = Now(2 * S, W0 + 1 * S + 90 * S, 2)
        val sb = R.stopwatchBase(sw, nb)
        T.eq("base.reboot.stopwatch-base", sb, 2 * S - 90 * S)
        T.eq("base.reboot.stopwatch-shows-01:30", shownUp(sb!!, 2 * S), "01:30")
        // elapsed went backwards with the same (fallback) boot id = a reboot too (E1 Clock.sameBoot)
        val sameIdBack = Now(500L, W0 + 1 * S + 30 * S, 1)
        T.eq("base.reboot.same-id-elapsed-back", R.stopwatchBase(sw, sameIdBack)?.let { R.chronoSeconds(it, 500L, false) }, 30L)

        // --- stopwatch + lap bases
        val sw2 = StopwatchState(StopwatchPhase.RUNNING, 5 * S, F.anchor(10 * S), listOf(10 * S))
        val n2 = F.now(30 * S)   // elapsed = 5 s + 20 s = 25 s; lap in progress = 15 s
        T.eq("base.stopwatch.value", R.stopwatchBase(sw2, n2), 30 * S - 25 * S)
        T.eq("base.lap.value", R.lapBase(sw2, n2), 30 * S - 15 * S)
        T.eq("base.stopwatch.paused-null", R.stopwatchBase(sw2.copy(phase = StopwatchPhase.PAUSED, anchor = null), n2), null)
        T.eq("base.lap.idle-null", R.lapBase(StopwatchState(), n2), null)

        // --- overtime base of a ringing timer, null bases for other phases
        val due = running("o", 5 * S, 5 * S, F.anchor(0L))
        val n3 = F.now(17 * S)
        T.eq("base.overtime.12s", R.overtimeBase(due, n3)?.let { R.chronoSeconds(it, 17 * S, false) }, 12L)
        T.eq("base.countdown.paused-null", R.countdownBase(paused("p", MIN, 30 * S), n3), null)
        T.eq("base.countdown.ringing-null", R.countdownBase(due, n3), null)
        T.eq("base.overtime.running-null", R.overtimeBase(t5, n0), null)

        // --- the Chronometer's text (DateUtils.formatElapsedTime + U+2212)
        T.eq("text.chrono.0", R.chronoText(0), "00:00")
        T.eq("text.chrono.59", R.chronoText(59), "00:59")
        T.eq("text.chrono.3599", R.chronoText(3599), "59:59")
        T.eq("text.chrono.3600", R.chronoText(3600), "1:00:00")
        T.eq("text.chrono.10h", R.chronoText(36_061L), "10:01:01")
        T.eq("text.chrono.negative", R.chronoText(-3L), "\u221200:03")
        T.eq("text.paused-timer.ceil", R.pausedTimerText(59_001), "01:00")
        T.eq("text.paused-timer.1ms", R.pausedTimerText(1), "00:01")
        T.eq("text.paused-timer.0", R.pausedTimerText(0), "00:00")
        T.eq("text.paused-timer.negative-clamped", R.pausedTimerText(-5_000L), "00:00")
        T.eq("text.paused-stopwatch", R.pausedStopwatchText(65_340), "01:05" to ".34")
        // a pause freezes exactly what the running count-down showed (ceiling both sides)
        val p = TimerEngine.pause(com.lulabs.wakelu.clocks.timer.ClocksState(timers = listOf(t5)), "a", F.now(10 * S + 42_500)).state.timers[0]
        T.eq("text.pause-matches-running", R.pausedTimerText(p.remainingMs), shownDown(b, 10 * S + 42_500))

        // --- which timers the widget shows
        val list = listOf(
            paused("p1", MIN, 30 * S),
            running("r-long", 10 * MIN, 10 * MIN, F.anchor(0L)),
            idle("i1", MIN),
            running("ring-late", 2 * S, 2 * S, F.anchor(0L)),     // due at 2 s
            running("r-short", 2 * MIN, 2 * MIN, F.anchor(0L)),
            running("ring-early", 1 * S, 1 * S, F.anchor(0L)),    // due at 1 s: rang first
            paused("p2", MIN, 20 * S),
        )
        val n4 = F.now(5 * S)
        val rows = R.timerRows(list, n4, 7)
        T.eq("rows.order", rows.shown.map { it.id }, listOf("ring-early", "ring-late", "r-short", "r-long", "p1", "p2"))
        T.eq("rows.phases-current", rows.shown.take(2).map { it.phase }, listOf(TimerPhase.RINGING, TimerPhase.RINGING))
        val three = R.timerRows(list, n4)
        T.eq("rows.max3", three.shown.size, 3)
        T.eq("rows.more", three.more, 3)
        T.eq("rows.idle-hidden", rows.shown.none { it.id == "i1" }, true)
        T.eq("rows.anyActive.idle-only", R.anyActive(listOf(idle("x", MIN)), n4), false)
        T.eq("rows.anyActive.paused", R.anyActive(listOf(idle("x", MIN), paused("y", MIN, S)), n4), true)
        T.eq("rows.empty", R.timerRows(emptyList(), n4).let { it.shown.size to it.more }, 0 to 0)
    }
}
