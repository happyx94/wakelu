package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.LapLang
import com.lulabs.wakelu.clocks.timer.LapText
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.SwStep
import com.lulabs.wakelu.test.clocks.timer.F.W0
import java.util.Random

/**
 * Stopwatch property test: random start / pause / resume / lap / reset / lap bursts to the 999 limit, with time
 * passing, reboots, wall jumps, rebases and persist round trips (same environment rules as the timer oracle). Model:
 * true elapsed time counted while running + the list of lap end totals. Checked after every step: elapsed exact,
 * phase, laps, sum(laps) + current lap == elapsed, the shown time never goes backwards between resets, fastest /
 * slowest = brute-force min / max (>= 3 laps, not all equal, ties -> earliest), invariants, LapText shape.
 */
object StopwatchProps {
    var sequences = 0
    var failures = 0
    val details = ArrayList<String>()
    private val stat = LinkedHashMap<String, Long>()
    private fun bump(k: String, by: Long = 1) { stat[k] = (stat[k] ?: 0L) + by }
    fun stats(): String = stat.entries.joinToString(" ") { "${it.key}=${it.value}" }

    private class Fail(msg: String) : RuntimeException(msg)
    private enum class Op { START, PAUSE, RESUME, LAP, RESET, LAPBURST, REBOOT, WALLJUMP, REBASE, PERSIST, LOOK }
    private val WEIGHTS = intArrayOf(10, 10, 10, 22, 3, 1, 4, 4, 3, 4, 10)

    fun run(n: Int, stepsPer: Int = 40, seed0: Long = 0x5709A7C0L) {
        for (k in 0 until n) {
            sequences++
            val seed = seed0 + k
            try { sequence(Random(seed), stepsPer) } catch (f: Fail) {
                failures++
                if (details.size < 25) details += "seed=$seed ${f.message}"
            } catch (t: Throwable) {
                failures++
                if (details.size < 25) details += "seed=$seed THREW ${t.stackTraceToString().take(800)}"
            }
        }
    }

    private fun sequence(rnd: Random, stepsPer: Int) {
        var tau = 0L
        var bootId = 1 + rnd.nextInt(50)
        var bootTau = -(rnd.nextInt(3_600_000).toLong())
        var wallOff = 0L
        var needsBootRebase = false
        var pendingJump = false
        fun now() = Now(tau - bootTau, W0 + tau + wallOff, bootId)

        var sw = StopwatchState()
        var phase = StopwatchPhase.IDLE
        var elapsed = 0L
        val laps = ArrayList<Long>()
        var lastShown = 0L
        val trace = ArrayList<String>()
        fun fail(what: String): Nothing = throw Fail("$what | trace: ${trace.takeLast(10).joinToString(" ; ")}")

        fun advance(d: Long) { if (phase == StopwatchPhase.RUNNING) elapsed += d; tau += d }

        fun expect(label: String, st: SwStep, refusal: Refusal?) {
            if (st.refusal != refusal) fail("$label refusal: expected $refusal got ${st.refusal}")
            if (refusal != null) bump("refused.$refusal")
            sw = st.state
        }

        fun rebaseNow(label: String) {
            val n = now()
            val r = StopwatchEngine.rebase(sw, n)
            if (StopwatchEngine.rebase(r, n) != r) fail("$label rebase not idempotent")
            val viaState = ClocksEngine.rebase(ClocksState(stopwatch = sw), n).stopwatch
            if (viaState != r) fail("$label ClocksEngine.rebase differs from StopwatchEngine.rebase")
            sw = r
        }

        fun lap(label: String) {
            val st = StopwatchEngine.lap(sw, now())
            val refusal = when {
                phase != StopwatchPhase.RUNNING -> Refusal.WRONG_PHASE
                laps.size >= StopwatchEngine.MAX_LAPS -> Refusal.LAP_LIMIT
                else -> null
            }
            if (refusal == null) laps += elapsed
            expect(label, st, refusal)
        }

        fun checkAll(label: String) {
            val n = now()
            val inv = Invariants.stopwatch(sw)
            if (inv.isNotEmpty()) fail("$label invariants $inv")
            if (sw.phase != phase) fail("$label phase ${sw.phase} model $phase")
            val e = StopwatchEngine.elapsed(sw, n)
            if (e != elapsed) fail("$label elapsed engine $e model $elapsed")
            if (e < lastShown) fail("$label shown time went backwards $lastShown -> $e")
            lastShown = e
            if (sw.laps != laps) fail("$label laps differ")
            val rows = StopwatchEngine.laps(sw)
            if (rows.map { it.splitMs } != laps || rows.map { it.index } != (1..laps.size).toList()) fail("$label rows")
            val cur = StopwatchEngine.currentLap(sw, n)
            if (phase == StopwatchPhase.IDLE) { if (cur != null || rows.isNotEmpty()) fail("$label idle rows") }
            else {
                if (cur == null || cur.index != laps.size + 1 || cur.splitMs != e) fail("$label current lap $cur")
                if (rows.sumOf { it.lapMs } + cur.lapMs != e) fail("$label sum(laps) + current != elapsed")
            }
            // brute-force fastest / slowest
            var expB = -1
            var expW = -1
            if (laps.size >= 3) {
                val d = LongArray(laps.size) { i -> laps[i] - (if (i == 0) 0L else laps[i - 1]) }
                val mn = d.minOrNull()!!
                val mx = d.maxOrNull()!!
                if (mn != mx) { expB = d.indexOfFirst { it == mn }; expW = d.indexOfFirst { it == mx } }
            }
            if (rows.indexOfFirst { it.isBest } != expB || rows.indexOfFirst { it.isWorst } != expW ||
                rows.count { it.isBest } > 1 || rows.count { it.isWorst } > 1) fail("$label best/worst")
            if (expB >= 0) bump("bestWorstShown")
            if (laps.isNotEmpty() && rnd.nextInt(8) == 0) {
                val txt = LapText.format(rows, e, if (rnd.nextBoolean()) LapLang.EN else LapLang.ZH, rnd.nextBoolean())
                if (txt.lines().size != laps.size + 2 || txt.lines().any { it.endsWith(" ") }) fail("$label LapText shape")
                bump("lapTexts")
            }
        }

        for (step in 0 until stepsPer) {
            var r = rnd.nextInt(WEIGHTS.sum())
            var oi = 0
            while (r >= WEIGHTS[oi]) { r -= WEIGHTS[oi]; oi++ }
            val op = Op.values()[oi]
            bump("op.$op")
            if (op != Op.REBOOT) {
                val q = rnd.nextInt(100)
                advance(when { q < 15 -> 0L; q < 70 -> 1L + rnd.nextInt(3_000); q < 95 -> 3_000L + rnd.nextInt(60_000); else -> 60_000L + rnd.nextInt(7_200_000) })
            }
            val label = "step$step:$op@tau=$tau"
            trace += label
            when (op) {
                Op.START -> {
                    val st = StopwatchEngine.start(sw, now())
                    val ok = phase == StopwatchPhase.IDLE
                    if (ok) { phase = StopwatchPhase.RUNNING; elapsed = 0L; laps.clear(); lastShown = 0L }
                    expect(label, st, if (ok) null else Refusal.WRONG_PHASE)
                }
                Op.PAUSE -> {
                    val st = StopwatchEngine.pause(sw, now())
                    val ok = phase == StopwatchPhase.RUNNING
                    if (ok) phase = StopwatchPhase.PAUSED
                    expect(label, st, if (ok) null else Refusal.WRONG_PHASE)
                }
                Op.RESUME -> {
                    val st = StopwatchEngine.resume(sw, now())
                    val ok = phase == StopwatchPhase.PAUSED
                    if (ok) phase = StopwatchPhase.RUNNING
                    expect(label, st, if (ok) null else Refusal.WRONG_PHASE)
                }
                Op.LAP -> lap(label)
                Op.RESET -> {
                    expect(label, StopwatchEngine.reset(sw), null)
                    phase = StopwatchPhase.IDLE; elapsed = 0L; laps.clear(); lastShown = 0L
                }
                Op.LAPBURST -> {
                    if (phase == StopwatchPhase.IDLE) {
                        expect("$label start", StopwatchEngine.start(sw, now()), null)
                        phase = StopwatchPhase.RUNNING; elapsed = 0L; laps.clear(); lastShown = 0L
                    }
                    if (phase == StopwatchPhase.PAUSED) { expect("$label resume", StopwatchEngine.resume(sw, now()), null); phase = StopwatchPhase.RUNNING }
                    val want = StopwatchEngine.MAX_LAPS - laps.size + 2
                    for (k in 0 until want) { advance(rnd.nextInt(4).toLong()); lap("$label#$k") }
                    bump("lapBursts")
                }
                Op.REBOOT -> {
                    if (pendingJump) { rebaseNow("$label pre-shutdown"); pendingJump = false }
                    val off = rnd.nextInt(600_001).toLong()
                    val delay = rnd.nextInt(60_001).toLong()
                    advance(off + delay)
                    bootId++
                    bootTau = tau - delay
                    bump("reboots")
                    if (rnd.nextInt(10) < 7) { rebaseNow("$label boot"); needsBootRebase = false } else needsBootRebase = true
                }
                Op.WALLJUMP -> {
                    if (needsBootRebase) { rebaseNow("$label late-boot"); needsBootRebase = false }
                    val mag = if (rnd.nextBoolean()) 1L + rnd.nextInt(5_000) else 3_600_000L + (rnd.nextDouble() * 2 * F.DAY).toLong()
                    wallOff += if (rnd.nextBoolean()) mag else -mag
                    bump("wallJumps")
                    if (rnd.nextBoolean()) { rebaseNow("$label time-set"); pendingJump = false } else pendingJump = true
                }
                Op.REBASE -> { rebaseNow(label); needsBootRebase = false; pendingJump = false }
                Op.PERSIST -> {
                    val st = ClocksState(stopwatch = sw)
                    val (d, w) = ClocksCodec.decode(ClocksCodec.encodeText(st, rnd.nextBoolean()))
                    if (w.isNotEmpty() || d != st) fail("$label persist: warnings $w")
                    sw = d.stopwatch
                    bump("persists")
                }
                Op.LOOK -> {}
            }
            checkAll(label)
            bump("steps")
        }
    }
}
