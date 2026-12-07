package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.LapLang
import com.lulabs.wakelu.clocks.timer.LapText
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.test.clocks.timer.F.W0
import java.util.Random

/** Codec properties: round trip on random valid states; fuzz (mutated documents + damaged text) never throws, never
 *  hits the internal-error path, always yields a valid state that is itself a fixed point; restore fuzz likewise;
 *  engine reads / actions on fuzzed states never throw. */
object CodecProps {
    var rtN = 0; var rtFail = 0
    var fuzzN = 0; var fuzzExceptions = 0; var fuzzBad = 0
    var restoreN = 0; var restoreExceptions = 0; var restoreBad = 0
    var engineOnFuzzN = 0; var engineExceptions = 0
    var genBad = 0
    val details = ArrayList<String>()
    private val stat = LinkedHashMap<String, Long>()
    private fun bump(k: String, by: Long = 1) { stat[k] = (stat[k] ?: 0L) + by }
    fun stats(): String = stat.entries.joinToString(" ") { "${it.key}=${it.value}" }
    private fun note(s: String) { if (details.size < 30) details += s }

    fun roundTrip(n: Int, seed0: Long = 0xC0DEC0L) {
        for (k in 0 until n) {
            rtN++
            val rnd = Random(seed0 + k)
            try {
                val s = Gen.state(rnd)
                val inv = Invariants.state(s)
                if (inv.isNotEmpty()) { genBad++; rtFail++; note("rt seed=${seed0 + k} generator made an invalid state: $inv"); continue }
                val (a, wa) = ClocksCodec.decode(ClocksCodec.encodeText(s, false))
                val (b, wb) = ClocksCodec.decode(ClocksCodec.encodeText(s, true))
                val (c, wc) = ClocksCodec.decode(ClocksCodec.encode(s))
                if (a != s || b != s || c != s || wa.isNotEmpty() || wb.isNotEmpty() || wc.isNotEmpty()) {
                    rtFail++; note("rt seed=${seed0 + k} differs: warnings=$wa $wb $wc equal=${a == s},${b == s},${c == s}")
                }
                bump("rtTimers", s.timers.size.toLong()); bump("rtLaps", s.stopwatch.laps.size.toLong())
            } catch (t: Throwable) { rtFail++; note("rt seed=${seed0 + k} THREW $t") }
        }
    }

    fun fuzz(n: Int, seed0: Long = 0xF022L) {
        for (k in 0 until n) {
            fuzzN++
            val rnd = Random(seed0 + k)
            val seed = seed0 + k
            try {
                val base = Gen.state(rnd)
                val text = if (rnd.nextInt(8) == 0) Gen.damageText(ClocksCodec.encodeText(base, rnd.nextBoolean()), rnd).also { bump("textDamage") }
                else {
                    var v = ClocksCodec.encode(base) as com.lulabs.wakelu.backup.JsonValue
                    repeat(1 + rnd.nextInt(5)) { v = Gen.mutate(v, rnd) }
                    MiniJson.write(v, rnd.nextBoolean())
                }
                val (d, w) = ClocksCodec.decode(text)
                if (w.isNotEmpty()) bump("withWarnings")
                if (w.any { it.contains("internal:") }) { fuzzBad++; note("fuzz seed=$seed internal: $w"); continue }
                val inv = Invariants.state(d)
                if (inv.isNotEmpty()) { fuzzBad++; note("fuzz seed=$seed invalid decoded state: $inv"); continue }
                val (d2, w2) = ClocksCodec.decode(ClocksCodec.encodeText(d))
                if (d2 != d || w2.isNotEmpty()) { fuzzBad++; note("fuzz seed=$seed decode not a fixed point: $w2"); continue }
                engineOn(d, rnd, seed)
            } catch (t: Throwable) { fuzzExceptions++; note("fuzz seed=$seed THREW ${t.stackTraceToString().take(500)}") }
        }
    }

    /** Reads + actions on a decoded (possibly extreme) state at a realistic moment: must never throw. */
    private fun engineOn(s0: com.lulabs.wakelu.clocks.timer.ClocksState, rnd: Random, seed: Long) {
        engineOnFuzzN++
        try {
            val now = Now(Gen.long(rnd, 0, 40 * F.DAY), W0 + Gen.long(rnd, -F.DAY * 400, F.DAY * 400), rnd.nextInt(5000))
            var s = ClocksEngine.rebase(s0, now)
            s = TimerEngine.tick(s, now).state
            TimerEngine.nextDue(s, now)
            TimerEngine.timedOut(s, now)
            for (t in s.timers) {
                TimerEngine.remaining(t, now); TimerEngine.overtime(t, now); TimerEngine.progress(t, now)
                TimerEngine.dueAtWall(t, now); TimerEngine.dueAtElapsed(t)
                com.lulabs.wakelu.clocks.timer.DurationFormat.hms(TimerEngine.remaining(t, now))
            }
            s.timers.firstOrNull()?.let { t ->
                s = TimerEngine.addMinute(s, t.id, now).state
                s = TimerEngine.pause(s, t.id, now).state
                s = TimerEngine.resume(s, t.id, now).state
                s = TimerEngine.restart(s, t.id, now).state
            }
            s = TimerEngine.add(s, 60_000, "x", now).state
            TimerEngine.repeatLast(s, now)
            val sw = s.stopwatch
            val e = StopwatchEngine.elapsed(sw, now)
            LapText.format(StopwatchEngine.laps(sw), e, LapLang.ZH)
            StopwatchEngine.currentLap(sw, now)
            StopwatchEngine.lap(sw, now); StopwatchEngine.pause(sw, now)
            ClocksCodec.backupOf(s)
        } catch (t: Throwable) { engineExceptions++; note("engine-on-fuzz seed=$seed THREW ${t.stackTraceToString().take(500)}") }
    }

    fun restoreFuzz(n: Int, seed0: Long = 0x8E570L) {
        for (k in 0 until n) {
            restoreN++
            val rnd = Random(seed0 + k)
            val seed = seed0 + k
            try {
                val cur = Gen.state(rnd)
                var sec = ClocksCodec.backupOf(Gen.state(rnd)) as com.lulabs.wakelu.backup.JsonValue
                val muts = rnd.nextInt(4)
                repeat(muts) { sec = Gen.mutate(sec, rnd) }
                val mode = if (rnd.nextBoolean()) RestoreMode.REPLACE else RestoreMode.MERGE
                val (r, w) = ClocksCodec.restoreFrom(sec, cur, mode, W0)
                if (w.any { it.contains("internal:") }) { restoreBad++; note("restore seed=$seed internal: $w"); continue }
                val inv = Invariants.state(r)
                if (inv.isNotEmpty()) { restoreBad++; note("restore seed=$seed invalid: $inv"); continue }
                if (r.stopwatch != cur.stopwatch || r.lastFinished != cur.lastFinished || r.lastTab != cur.lastTab) {
                    restoreBad++; note("restore seed=$seed touched stopwatch / lastFinished / lastTab"); continue
                }
                if (w.contains("clocks: not an object: nothing restored")) {
                    if (r != cur) { restoreBad++; note("restore seed=$seed non-object section changed the state") } else bump("nonObject")
                    continue
                }
                // phone timers that are not IDLE always survive, unchanged and first (REPLACE) / in place (MERGE)
                val busy = cur.timers.filter { it.phase != com.lulabs.wakelu.clocks.timer.TimerPhase.IDLE }
                if (mode == RestoreMode.REPLACE && r.timers.take(busy.size) != busy) { restoreBad++; note("restore seed=$seed REPLACE lost a busy timer"); continue }
                if (mode == RestoreMode.MERGE && r.timers.take(cur.timers.size) != cur.timers) { restoreBad++; note("restore seed=$seed MERGE changed phone timers"); continue }
                val (d2, w2) = ClocksCodec.decode(ClocksCodec.encodeText(r))
                if (d2 != r || w2.isNotEmpty()) { restoreBad++; note("restore seed=$seed result not a fixed point: $w2"); continue }
                // a clean section only ever warns about list limits or a busy phone timer holding the same id
                if (muts == 0 && w.any { !it.contains("more than") && !it.contains("skipped") }) { restoreBad++; note("restore seed=$seed clean section gave warnings $w"); continue }
                bump(if (mode == RestoreMode.REPLACE) "replace" else "merge")
            } catch (t: Throwable) { restoreExceptions++; note("restore seed=$seed THREW ${t.stackTraceToString().take(500)}") }
        }
    }
}
