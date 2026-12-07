package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.LapLang
import com.lulabs.wakelu.clocks.timer.LapRow
import com.lulabs.wakelu.clocks.timer.LapText
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.test.clocks.timer.F.W0

/* Stopwatch + laps + share text (table cases). */
object StopwatchCases {
    private fun n(e: Long, b: Int = 1, ws: Long = 0L) = F.now(e, b, ws)
    private val SW = StopwatchEngine

    fun run() {
        basics()
        lapRows()
        bestWorst()
        reboots()
        text()
    }

    private fun basics() {
        val idle = StopwatchState()
        T.eq("sw.idle.elapsed", SW.elapsed(idle, n(5_000)), 0L)
        T.eq("sw.idle.currentLap", SW.currentLap(idle, n(5_000)), null)
        val st = SW.start(idle, n(1_000))
        T.test("sw.start") { st.ok && st.state.phase == StopwatchPhase.RUNNING && st.state.anchor == Anchor.of(n(1_000)) }
        T.eq("sw.elapsed.running", SW.elapsed(st.state, n(2_234)), 1_234L)
        T.eq("sw.start.twice", SW.start(st.state, n(2_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("sw.resume.running", SW.resume(st.state, n(2_000)).refusal, Refusal.WRONG_PHASE)
        val p = SW.pause(st.state, n(11_000))
        T.test("sw.pause") { p.ok && p.state.phase == StopwatchPhase.PAUSED && p.state.accumulatedMs == 10_000L && p.state.anchor == null }
        T.eq("sw.pause.frozen", SW.elapsed(p.state, n(99_000)), 10_000L)
        T.eq("sw.pause.twice", SW.pause(p.state, n(12_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("sw.pause.idle", SW.pause(idle, n(12_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("sw.start.paused", SW.start(p.state, n(12_000)).refusal, Refusal.WRONG_PHASE)
        val r = SW.resume(p.state, n(50_000))
        T.eq("sw.resume.continues", SW.elapsed(r.state, n(52_500)), 12_500L)
        T.eq("sw.lap.paused", SW.lap(p.state, n(12_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("sw.lap.idle", SW.lap(idle, n(12_000)).refusal, Refusal.WRONG_PHASE)
        val l = SW.lap(r.state, n(51_000))
        T.eq("sw.lap.records-total", l.state.laps, listOf(11_000L))
        T.eq("sw.reset.paused", SW.reset(p.state).state, StopwatchState())
        T.eq("sw.reset.running", SW.reset(l.state).state, StopwatchState())
        var many = st.state
        for (k in 1..999) many = SW.lap(many, n(1_000L + k)).state
        T.eq("sw.lap.999", many.laps.size, 999)
        T.eq("sw.lap.limit", SW.lap(many, n(5_000)).refusal, Refusal.LAP_LIMIT)
        T.eq("sw.lap.zero-length-allowed", SW.lap(SW.lap(st.state, n(3_000)).state, n(3_000)).state.laps, listOf(2_000L, 2_000L))
    }

    private fun lapRows() {
        var s = SW.start(StopwatchState(), n(0)).state
        s = SW.lap(s, n(30_000)).state
        s = SW.lap(s, n(50_000)).state
        s = SW.lap(s, n(95_000)).state
        s = SW.lap(s, n(120_000)).state
        val rows = SW.laps(s)
        T.eq("sw.rows.lap", rows.map { it.lapMs }, listOf(30_000L, 20_000L, 45_000L, 25_000L))
        T.eq("sw.rows.split", rows.map { it.splitMs }, listOf(30_000L, 50_000L, 95_000L, 120_000L))
        T.eq("sw.rows.index", rows.map { it.index }, listOf(1, 2, 3, 4))
        T.eq("sw.rows.best", rows.map { it.isBest }, listOf(false, true, false, false))
        T.eq("sw.rows.worst", rows.map { it.isWorst }, listOf(false, false, true, false))
        val cur = SW.currentLap(s, n(130_500))
        T.eq("sw.currentLap", cur, LapRow(5, 10_500, 130_500))
        T.test("sw.sum-laps-plus-current") { rows.sumOf { it.lapMs } + cur!!.lapMs == SW.elapsed(s, n(130_500)) }
        T.eq("sw.rows.empty", SW.laps(StopwatchState()), emptyList<LapRow>())
        val paused = SW.pause(s, n(121_000)).state
        T.eq("sw.currentLap.paused", SW.currentLap(paused, n(999_999)), LapRow(5, 1_000, 121_000))
    }

    private fun lapsOf(vararg lap: Long): StopwatchState {
        var t = 0L
        return StopwatchState(StopwatchPhase.PAUSED, lap.sum(), null, lap.map { t += it; t })
    }

    private fun flags(s: StopwatchState) = SW.laps(s).map { (if (it.isBest) "B" else "") + (if (it.isWorst) "W" else "") }

    private fun bestWorst() {
        T.eq("sw.bw.two-laps-none", flags(lapsOf(5, 9)), listOf("", ""))
        T.eq("sw.bw.three", flags(lapsOf(5, 9, 7)), listOf("B", "W", ""))
        T.eq("sw.bw.tie-best-earliest", flags(lapsOf(5, 9, 5, 7)), listOf("B", "W", "", ""))
        T.eq("sw.bw.tie-worst-earliest", flags(lapsOf(9, 5, 9, 7)), listOf("W", "B", "", ""))
        T.eq("sw.bw.all-equal-none", flags(lapsOf(4, 4, 4)), listOf("", "", ""))
        T.eq("sw.bw.two-values", flags(lapsOf(4, 8, 4, 8)), listOf("B", "W", "", ""))
        T.eq("sw.bw.zero-lap", flags(lapsOf(3, 0, 6)), listOf("", "B", "W"))
        T.eq("sw.bw.helper-short", SW.bestWorst(longArrayOf(1, 2)), -1 to -1)
        T.eq("sw.bw.helper", SW.bestWorst(longArrayOf(3, 1, 2, 9, 9, 1)), 1 to 3)
    }

    private fun reboots() {
        val s = SW.start(StopwatchState(), n(10_000)).state
        // phone off: new boot, wall +30 s since the anchor
        val nb = Now2.at(2_000, W0 + 40_000, 2)
        T.eq("sw.reboot.elapsed", SW.elapsed(s, nb), 30_000L)
        val rb = SW.rebase(s, nb)
        T.eq("sw.reboot.rebase", rb.anchor, Anchor(2_000 - 30_000, W0 + 10_000, 2))
        T.eq("sw.reboot.after-rebase-elapsed-rules", SW.elapsed(rb, Now2.at(5_000, W0 - F.DAY, 2)), 33_000L)
        T.eq("sw.wall-jump-ignored", SW.elapsed(s, n(20_000, ws = 5 * F.H)), 10_000L)
        val lapped = SW.lap(s, n(40_000)).state
        T.eq("sw.reboot.never-below-last-lap", SW.elapsed(lapped, Now2.at(100, W0 - F.DAY, 3)), 30_000L)
        T.eq("sw.rebase.paused-noop", SW.rebase(SW.pause(s, n(11_000)).state, nb).anchor, null)
    }

    private fun text() {
        val rows = SW.laps(lapsOf(32_300, 30_050, 21_100))
        val total = 83_450L
        T.eq("sw.text.en", LapText.format(rows, total, LapLang.EN),
            "Stopwatch  01:23.45\n" +
            "Lap  Lap time     Total\n" +
            " 03  00:21.10  01:23.45  Fastest\n" +
            " 02  00:30.05  01:02.35\n" +
            " 01  00:32.30  00:32.30  Slowest")
        T.eq("sw.text.zh", LapText.format(rows, total, LapLang.ZH),
            "碼錶  01:23.45\n" +
            "圈數  單圈時間    總時間\n" +                 // UX-N9: 圈數 / 單圈時間 / 總時間 are 4 / 8 / 6 columns wide
            "  03  00:21.10  01:23.45  最快\n" +
            "  02  00:30.05  01:02.35\n" +
            "  01  00:32.30  00:32.30  最慢")
        // every zh line has its columns at the same display offsets as the header (monospace, CJK = 2 columns)
        T.test("sw.text.zh-columns-aligned") {
            val ls = LapText.format(rows, total, LapLang.ZH).lines().drop(1)
            fun ends(l: String): List<Int> { val out = ArrayList<Int>(); var c = 0; var prevSpace = true
                for (ch in l) { val w = LapText.cols(ch.toString()); if (ch == ' ') { if (!prevSpace) out += c; prevSpace = true } else prevSpace = false; c += w }
                if (!prevSpace) out += c; return out.take(3) }
            ls.map { ends(it) }.distinct().size == 1
        }
        T.eq("sw.text.cols", listOf(LapText.cols("圈數"), LapText.cols("Lap"), LapText.cols("00:21.10"), LapText.cols("單圈時間"), LapText.cols("ＡＢ")), listOf(4, 3, 8, 8, 4))
        T.eq("sw.text.oldest-first", LapText.format(rows, total, LapLang.EN, newestFirst = false).lines().drop(2).map { it.trim().take(2) }, listOf("01", "02", "03"))
        T.eq("sw.text.no-laps", LapText.format(emptyList(), 5_129, LapLang.EN), "Stopwatch  00:05.12")
        T.eq("sw.text.no-laps.zh", LapText.format(emptyList(), 0, LapLang.ZH), "碼錶  00:00.00")
        val long = LapText.format(SW.laps(lapsOf(3_600_000, 1_000, 2_000)), 3_603_000, LapLang.EN)
        T.eq("sw.text.hour-alignment", long.lines()[2], " 03    00:02.00  1:00:03.00")
        T.test("sw.text.no-trailing-spaces") { LapText.format(rows, total, LapLang.EN).lines().none { it.endsWith(" ") } }
        val hundred = SW.laps(StopwatchState(StopwatchPhase.PAUSED, 100L * 1000, null, (1..100).map { it * 1000L }))
        T.eq("sw.text.3-digit-index", LapText.format(hundred, 100_000, LapLang.EN).lines()[2].take(5), "100  ")
    }
}
