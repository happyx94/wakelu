package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.LapLang
import com.lulabs.wakelu.clocks.timer.LapText
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.ui.stopwatch.LapMark
import com.lulabs.wakelu.clocks.ui.stopwatch.StopwatchModel
import com.lulabs.wakelu.clocks.ui.stopwatch.SwButton
import com.lulabs.wakelu.clocks.ui.stopwatch.SwControls

/** Start at 0 and press Lap at each of [lapAt] (ms since start), through the engine. */
fun swWithLaps(vararg lapAt: Long): StopwatchState {
    var sw = StopwatchEngine.start(StopwatchState(), at(0)).also { check(it.refusal == null) }.state
    for (t in lapAt) sw = StopwatchEngine.lap(sw, at(t)).also { check(it.refusal == null) { "lap refused ${it.refusal}" } }.state
    return sw
}

fun stopwatchCases() {
    val idle = StopwatchState()
    R.eq("idle: controls", StopwatchModel.controls(idle), SwControls(null, SwButton.START, true))
    R.eq("idle: no rows", StopwatchModel.lines(idle, at(0)).size, 0)
    R.eq("idle: big", StopwatchModel.big(idle, at(0)), "00:00.00")
    R.eq("idle: no share", StopwatchModel.canShare(idle), false)
    R.eq("idle: no frames", StopwatchModel.needsFrames(idle), false)

    val run = swWithLaps()
    R.eq("running: big floored", StopwatchModel.big(run, at(5_129)), "00:05.12")
    R.eq("running: controls Lap | Pause", StopwatchModel.controls(run), SwControls(SwButton.LAP, SwButton.PAUSE, true))
    R.eq("running: frames", StopwatchModel.needsFrames(run), true)
    R.eq("running, no laps: no live row (it would repeat the big time)", StopwatchModel.lines(run, at(5_000)).size, 0)
    R.eq("running: share", StopwatchModel.canShare(run), true)
    R.eq("running: an hour", StopwatchModel.big(run, at(3_600_000)), "1:00:00.00")

    val one = swWithLaps(10_000)
    val l1 = StopwatchModel.lines(one, at(12_500))
    R.eq("1 lap: rows = live + lap 1", l1.map { it.index to it.current }, listOf(2 to true, 1 to false))
    R.eq("1 lap: live lap time", l1[0].lap, "00:02.50")
    R.eq("1 lap: live split", l1[0].split, "00:12.50")
    R.eq("1 lap: lap 1", l1[1].lap to l1[1].split, "00:10.00" to "00:10.00")
    R.eq("1 lap: no marks below 3 laps", l1.map { it.mark }.toSet(), setOf(LapMark.NONE))

    val three = swWithLaps(10_000, 18_000, 30_000)     // laps 10.00, 8.00, 12.00
    val l3 = StopwatchModel.completed(three)
    R.eq("3 laps: newest first", l3.map { it.index }, listOf(3, 2, 1))
    R.eq("3 laps: best = lap 2", l3.first { it.mark == LapMark.BEST }.index, 2)
    R.eq("3 laps: worst = lap 3", l3.first { it.mark == LapMark.WORST }.index, 3)
    R.eq("3 laps: lap 1 unmarked", l3.first { it.index == 1 }.mark, LapMark.NONE)
    R.eq("3 laps: live row on top, never marked", StopwatchModel.lines(three, at(31_000)).first().let { it.current to it.mark }, true to LapMark.NONE)
    R.eq("3 laps: lap texts", l3.map { it.lap }, listOf("00:12.00", "00:08.00", "00:10.00"))
    R.eq("3 laps: split texts", l3.map { it.split }, listOf("00:30.00", "00:18.00", "00:10.00"))
    val eq = swWithLaps(5_000, 10_000, 15_000)
    R.eq("equal laps: no marks", StopwatchModel.completed(eq).map { it.mark }.toSet(), setOf(LapMark.NONE))
    val tie = swWithLaps(5_000, 9_000, 13_000, 20_000)  // 5, 4, 4, 7 -> best = lap 2 (earliest of the tie)
    R.eq("tie: best = earliest", StopwatchModel.completed(tie).first { it.mark == LapMark.BEST }.index, 2)

    val paused = StopwatchEngine.pause(three, at(40_000)).state
    R.eq("paused: controls Reset | Resume", StopwatchModel.controls(paused), SwControls(SwButton.RESET, SwButton.RESUME, true))
    R.eq("paused: frozen big", StopwatchModel.big(paused, at(99_000)), "00:40.00")
    R.eq("paused: no frames", StopwatchModel.needsFrames(paused), false)
    R.eq("paused: live row frozen", StopwatchModel.lines(paused, at(99_000)).first().lap, "00:10.00")
    R.eq("paused: phase", paused.phase, StopwatchPhase.PAUSED)

    val full = StopwatchState(StopwatchPhase.RUNNING, 0L, com.lulabs.wakelu.clocks.timer.Anchor.of(at(0)), List(StopwatchEngine.MAX_LAPS) { (it + 1) * 1000L })
    R.eq("999 laps: Lap disabled", StopwatchModel.controls(full).leftEnabled, false)
    R.eq("999 laps: lap number 999", StopwatchModel.completed(full).first().number, "999")
    R.eq("number 1", StopwatchModel.number(1), "01")
    R.eq("number 12", StopwatchModel.number(12), "12")
    R.eq("number 100", StopwatchModel.number(100), "100")
    R.eq("centis start mm:ss", StopwatchModel.centisStart("00:05.12"), 5)
    R.eq("centis start h", StopwatchModel.centisStart("1:00:00.00"), 7)
    R.eq("centis none", StopwatchModel.centisStart("12:34"), -1)
    R.eq("paging: none", StopwatchModel.visibleCount(0, 0), 0)
    R.eq("paging: under a page", StopwatchModel.visibleCount(50, 0), 50)
    R.eq("paging: first page", StopwatchModel.visibleCount(999, 0), 100)
    R.eq("paging: two pages", StopwatchModel.visibleCount(999, 200), 200)
    R.eq("paging: capped", StopwatchModel.visibleCount(150, 300), 150)
    R.eq("last lap: none", StopwatchModel.lastLap(run), null)
    R.eq("last lap: newest", StopwatchModel.lastLap(three)?.let { it.index to it.lap }, 3 to "00:12.00")

    // the SCREEN_PLAN state: 12 laps running -> 13 rows; numbers match the shared text (same layout as the screen)
    val twelve = swWithLaps(*LongArray(12) { (it + 1) * 7_310L + (it % 3) * 410L })
    val rows = StopwatchModel.lines(twelve, at(95_000))
    R.eq("12 laps: 13 rows", rows.size, 13)
    val shared = LapText.format(StopwatchEngine.laps(twelve), StopwatchEngine.elapsed(twelve, at(95_000)), LapLang.EN)
    val sharedLines = shared.lines().drop(2)
    R.eq("12 laps: shared text has the 12 lap rows", sharedLines.size, 12)
    R.check("12 laps: each shared line starts with the screen's number, newest first",
        StopwatchModel.completed(twelve).zip(sharedLines).all { (r, l) -> l.trimStart().startsWith(r.number) }) { shared }
    R.eq("frameNow keeps the boot", StopwatchModel.frameNow(at(0), 9L, 10L).bootId, BOOT)
}
