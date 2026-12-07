package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Due
import com.lulabs.wakelu.clocks.timer.LastTimer
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.Step
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.test.clocks.timer.F.W0
import java.util.Random

/**
 * Timer ORACLE: random action sequences against a brute-force millisecond simulation that knows nothing of the
 * engine's arithmetic. The world has a true time `tau` (ms); the phone sees elapsed = tau - bootTau (restarts at each
 * reboot, new bootId) and wall = W0 + tau + wallOff (jumps when the user / network changes the clock). The model
 * counts every RUNNING timer down 1 ms at a time and records each round end ("crossing") at its exact tau.
 *
 * Checked after every step: list order + every timer's phase / round / roundMs / name / length / rounds, remaining
 * and overtime exact to the ms (via the engine's lazy readers, ticked or not), nextDue exact, lastFinished, all
 * invariants. Checked on every engine call that ticks: refusal, and the Done events exactly (one per timer that
 * crossed, in list order, covering exactly the crossings since the last tick: firstRound..round, final, due moment in
 * the current boot's elapsed base and the current wall clock) — so no event can be missed, duplicated or late.
 *
 * Environment rules the runtime (lane A) guarantees and the model therefore follows: ClocksEngine.rebase runs after
 * boot (here: right away with p 0.7, else later but before any wall change) and after a wall change (TIME_SET; here
 * with p 0.5, else before the next shutdown). Without them a cross-boot measurement is only as good as the wall clock
 * (open issue in record.md).
 */
object TimerOracle {
    var sequences = 0
    var failures = 0
    val details = ArrayList<String>()
    private val stat = LinkedHashMap<String, Long>()
    private fun bump(k: String, by: Long = 1) { stat[k] = (stat[k] ?: 0L) + by }
    fun stats(): String = stat.entries.joinToString(" ") { "${it.key}=${it.value}" }

    private class MT(val id: String, var name: String, var len: Long, var rep: Int) {
        var phase = TimerPhase.IDLE
        var rem = len
        var roundMs = len
        var round = 1
        var ringTau = 0L
        /** Crossings since the engine last ticked: [round, tau, final 0/1]. */
        val pending = ArrayList<LongArray>()
        fun idle() { phase = TimerPhase.IDLE; rem = len; roundMs = len; round = 1 }
        fun run() { idle(); phase = TimerPhase.RUNNING }
    }

    private class Fail(msg: String) : RuntimeException(msg)

    private val NAMES = listOf("", "Tea", "Pasta", "Eggs \uD83C\uDF73", "麵", "  Laundry  ", "Run 5k")
    private enum class Op { ADD, START, PAUSE, RESUME, RESET, DELETE, ADDMIN, DISMISS, RESTART, REPEATLAST, TICK, RENAME, EDIT, NOTFOUND, REBOOT, WALLJUMP, REBASE, PERSIST }
    private val WEIGHTS = intArrayOf(13, 6, 8, 8, 4, 3, 6, 7, 5, 4, 10, 3, 3, 2, 4, 4, 3, 4)

    fun run(n: Int, stepsPer: Int = 30, seed0: Long = 0x0DA4B12EL) {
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
        // world
        var tau = 0L
        var bootId = 1 + rnd.nextInt(50)
        var bootTau = -(rnd.nextInt(3_600_000).toLong())   // elapsed at start: 0..1 h
        var wallOff = if (rnd.nextBoolean()) 0L else (rnd.nextInt(2_000_001) - 1_000_000).toLong()
        var needsBootRebase = false
        var pendingJump = false
        fun now() = Now(tau - bootTau, W0 + tau + wallOff, bootId)

        // engine + model
        var s = ClocksState(presets = emptyList())
        val ts = ArrayList<MT>()
        var last: LastTimer? = null
        var idSeq = 0
        val trace = ArrayList<String>()

        fun fail(what: String): Nothing = throw Fail("$what | trace: ${trace.takeLast(12).joinToString(" ; ")}")

        fun simulate(d: Long) {
            if (d <= 0) return
            bump("simMs", d)
            for (m in ts) {
                if (m.phase != TimerPhase.RUNNING) continue
                var ms = 0L
                while (ms < d) {
                    ms++
                    m.rem--
                    if (m.rem == 0L) {
                        val at = tau + ms
                        bump("crossings")
                        if (m.rep == TimerEngine.UNTIL_STOPPED || m.round < m.rep) {
                            m.pending += longArrayOf(m.round.toLong(), at, 0L)
                            m.round++; m.rem = m.len; m.roundMs = m.len
                        } else {
                            m.pending += longArrayOf(m.round.toLong(), at, 1L)
                            m.phase = TimerPhase.RINGING; m.rem = 0L; m.ringTau = at
                            break
                        }
                    }
                }
            }
            tau += d
        }

        /** The engine ticks at the start of this call: expected events (and lastFinished update). */
        fun modelTick(): List<TimerEvent> {
            val ev = ArrayList<TimerEvent>()
            var best: MT? = null
            var bestTau = Long.MIN_VALUE
            for (m in ts) {
                if (m.pending.isEmpty()) continue
                val first = m.pending.first()
                val lst = m.pending.last()
                val fin = lst[2] == 1L
                ev += TimerEvent.Done(m.id, lst[0].toInt(), fin, first[0].toInt(), lst[1] - bootTau, W0 + lst[1] + wallOff)
                if (m.pending.size > 1) bump("collapsedEvents")
                if (fin && lst[1] >= bestTau) { best = m; bestTau = lst[1] }
                m.pending.clear()
            }
            best?.let { last = LastTimer(it.len, it.name, it.rep, it.id) }
            bump("events", ev.size.toLong())
            return ev
        }

        fun expect(label: String, st: Step, events: List<TimerEvent>, refusal: Refusal?) {
            if (st.refusal != refusal) fail("$label refusal: expected $refusal got ${st.refusal}")
            if (st.events != events) fail("$label events: expected $events got ${st.events}")
            if (refusal != null) bump("refused.$refusal")
        }

        fun pick(pred: (MT) -> Boolean): MT? {
            if (ts.isEmpty()) return null
            val c = ts.filter(pred)
            return if (c.isNotEmpty() && rnd.nextInt(10) < 8) c[rnd.nextInt(c.size)] else ts[rnd.nextInt(ts.size)]
        }

        fun pickLen(): Long = when (rnd.nextInt(10)) { in 0..7 -> 1_000L * (1 + rnd.nextInt(6)); else -> 1_000L * (7 + rnd.nextInt(14)) }
        fun pickRep(): Int = when (rnd.nextInt(10)) { in 0..5 -> 1; in 6..8 -> 2 + rnd.nextInt(3); else -> 0 }
        fun pickName(): String = NAMES[rnd.nextInt(NAMES.size)]

        fun rebaseNow(label: String) {
            val n = now()
            val r = ClocksEngine.rebase(s, n)
            if (ClocksEngine.rebase(r, n) !== r) fail("$label rebase not idempotent")
            s = r
            bump("rebases")
        }

        fun checkAll(label: String) {
            val n = now()
            val inv = Invariants.state(s)
            if (inv.isNotEmpty()) fail("$label invariants: $inv")
            if (s.timers.map { it.id } != ts.map { it.id }) fail("$label ids: engine ${s.timers.map { it.id }} model ${ts.map { it.id }}")
            for ((i, t) in s.timers.withIndex()) {
                val m = ts[i]
                val c = TimerEngine.current(t, n)
                if (c.phase != m.phase || c.round != m.round || c.roundMs != m.roundMs)
                    fail("$label ${m.id} state: engine ${c.phase} r${c.round} roundMs=${c.roundMs}; model ${m.phase} r${m.round} roundMs=${m.roundMs}")
                if (t.name != TimerEngine.cleanName(m.name) || t.lengthMs != m.len || t.repeatTotal != m.rep) fail("$label ${m.id} definition differs")
                val expRem = if (m.phase == TimerPhase.RINGING) 0L else m.rem
                val rem = TimerEngine.remaining(t, n)
                if (rem != expRem) fail("$label ${m.id} remaining: engine $rem model $expRem (${m.phase})")
                val expOver = if (m.phase == TimerPhase.RINGING) tau - m.ringTau else 0L
                val over = TimerEngine.overtime(t, n)
                if (over != expOver) fail("$label ${m.id} overtime: engine $over model $expOver")
                val dw = TimerEngine.dueAtWall(t, n)
                val expDw = if (m.phase == TimerPhase.RUNNING) n.wallMs + m.rem else null
                if (dw != expDw) fail("$label ${m.id} dueAtWall: engine $dw model $expDw")
            }
            if (s.lastFinished != last) fail("$label lastFinished: engine ${s.lastFinished} model $last")
            // nextDue: a timer with un-ticked crossings is due now (0); else running ones by remaining; ties -> first
            var exp: Due? = null
            for (m in ts) {
                val inMs = when {
                    m.pending.isNotEmpty() -> 0L
                    m.phase == TimerPhase.RUNNING -> m.rem
                    else -> continue
                }
                if (exp == null || inMs < exp.inMs) exp = Due(m.id, inMs, n.elapsedMs + inMs, n.wallMs + inMs)
            }
            val nd = TimerEngine.nextDue(s, n)
            if (nd != exp) fail("$label nextDue: engine $nd model $exp")
        }

        // 1 sequence in 25 starts with a burst of 22 adds (fills the list: TOO_MANY, many timers at once)
        var burst = if (rnd.nextInt(25) == 0) 22 else 0
        if (burst > 0) bump("addBursts")
        for (step in 0 until stepsPer + burst) {
            // choose the op
            val op: Op
            if (burst > 0) { burst--; op = Op.ADD } else {
                var r = rnd.nextInt(WEIGHTS.sum())
                var oi = 0
                while (r >= WEIGHTS[oi]) { r -= WEIGHTS[oi]; oi++ }
                op = Op.values()[oi]
            }
            bump("op.$op")
            // time passes first (except a reboot, which brings its own gap)
            if (op != Op.REBOOT) {
                val nd = TimerEngine.nextDue(s, now())
                val q = rnd.nextInt(100)
                val d: Long = when {
                    q < 15 -> 0L
                    q < 35 && nd != null -> nd.inMs
                    q < 50 && nd != null -> maxOf(0L, nd.inMs + if (rnd.nextBoolean()) 1 else -1)
                    q < 85 -> 1L + rnd.nextInt(2_500)
                    q < 97 -> 2_500L + rnd.nextInt(9_500)
                    else -> 12_000L + rnd.nextInt(58_000)
                }
                simulate(d)
            }
            val n = now()
            val label = "step$step:$op@tau=$tau"
            trace += label
            when (op) {
                Op.ADD -> {
                    val len = pickLen(); val rep = pickRep(); val start = rnd.nextInt(4) != 0; val name = pickName()
                    val id = "o-" + (idSeq++)
                    val ev = modelTick()
                    val st = TimerEngine.add(s, len, name, n, start, rep, if (rnd.nextInt(5) == 0) "default-5m" else null) { id }
                    val full = ts.size >= TimerEngine.MAX_TIMERS
                    expect(label, st, ev, if (full) Refusal.TOO_MANY else null)
                    if (!full) {
                        if (st.timerId != id) fail("$label timerId ${st.timerId}")
                        val m = MT(id, TimerEngine.cleanName(name), len, rep)
                        if (start) m.run()
                        ts += m
                    }
                    s = st.state
                    trace[trace.size - 1] = "$label($id len=$len rep=$rep start=$start)"
                }
                Op.START, Op.PAUSE, Op.RESUME, Op.RESET, Op.DELETE, Op.ADDMIN, Op.DISMISS, Op.RESTART -> {
                    val m = pick { x ->
                        when (op) {
                            Op.START -> x.phase == TimerPhase.IDLE
                            Op.PAUSE -> x.phase == TimerPhase.RUNNING
                            Op.RESUME -> x.phase == TimerPhase.PAUSED
                            Op.DISMISS -> x.phase == TimerPhase.RINGING
                            Op.RESTART -> x.phase == TimerPhase.RINGING || x.phase == TimerPhase.IDLE
                            Op.ADDMIN -> x.phase != TimerPhase.IDLE
                            else -> true
                        }
                    }
                    val id = m?.id ?: "missing"
                    trace[trace.size - 1] = "$label($id ${m?.phase})"
                    val ev = modelTick()
                    val st = when (op) {
                        Op.START -> TimerEngine.start(s, id, n)
                        Op.PAUSE -> TimerEngine.pause(s, id, n)
                        Op.RESUME -> TimerEngine.resume(s, id, n)
                        Op.RESET -> TimerEngine.reset(s, id, n)
                        Op.DELETE -> TimerEngine.delete(s, id, n)
                        Op.ADDMIN -> TimerEngine.addMinute(s, id, n)
                        Op.DISMISS -> TimerEngine.dismiss(s, id, n)
                        else -> TimerEngine.restart(s, id, n)
                    }
                    var refusal: Refusal? = null
                    if (m == null) refusal = Refusal.NOT_FOUND
                    else when (op) {
                        Op.START -> if (m.phase == TimerPhase.IDLE) m.run() else refusal = Refusal.WRONG_PHASE
                        Op.PAUSE -> if (m.phase == TimerPhase.RUNNING) m.phase = TimerPhase.PAUSED else refusal = Refusal.WRONG_PHASE
                        Op.RESUME -> if (m.phase == TimerPhase.PAUSED) m.phase = TimerPhase.RUNNING else refusal = Refusal.WRONG_PHASE
                        Op.RESET -> m.idle()
                        Op.DELETE -> ts.remove(m)
                        Op.ADDMIN -> when (m.phase) {
                            TimerPhase.IDLE -> refusal = Refusal.WRONG_PHASE
                            TimerPhase.RINGING -> { m.phase = TimerPhase.RUNNING; m.rem = 60_000L; m.roundMs = 60_000L }
                            else -> if (m.rem >= TimerEngine.MAX_MS) refusal = Refusal.AT_MAX else {
                                val nl = minOf(TimerEngine.MAX_MS, m.rem + 60_000L)
                                m.roundMs = maxOf(nl, minOf(TimerEngine.MAX_MS, m.roundMs + 60_000L)); m.rem = nl
                            }
                        }
                        Op.DISMISS -> if (m.phase == TimerPhase.RINGING) m.idle() else refusal = Refusal.WRONG_PHASE
                        else -> if (m.phase == TimerPhase.RINGING || m.phase == TimerPhase.IDLE) m.run() else refusal = Refusal.WRONG_PHASE
                    }
                    expect(label, st, ev, refusal)
                    s = st.state
                }
                Op.REPEATLAST -> {
                    val ev = modelTick()
                    val id = "o-" + (idSeq++)
                    val st = TimerEngine.repeatLast(s, n) { id }
                    val lf = last
                    var refusal: Refusal? = null
                    var expId: String? = null
                    if (lf == null) refusal = Refusal.NOTHING_TO_REPEAT
                    else {
                        val m = ts.firstOrNull { it.id == lf.timerId }
                        if (m != null && (m.phase == TimerPhase.IDLE || m.phase == TimerPhase.RINGING)) { m.run(); expId = m.id }
                        else if (ts.size >= TimerEngine.MAX_TIMERS) refusal = Refusal.TOO_MANY
                        else { val nm = MT(id, lf.name, lf.lengthMs, lf.repeatTotal); nm.run(); ts += nm; expId = id }
                    }
                    expect(label, st, ev, refusal)
                    if (refusal == null && st.timerId != expId) fail("$label timerId ${st.timerId} expected $expId")
                    s = st.state
                }
                Op.TICK -> {
                    val ev = modelTick()
                    val st = TimerEngine.tick(s, n)
                    expect(label, st, ev, null)
                    if (ev.isEmpty() && st.state !== s) fail("$label empty tick changed the state instance")
                    s = st.state
                }
                Op.NOTFOUND -> {
                    val ev = modelTick()
                    val st = when (rnd.nextInt(4)) {
                        0 -> TimerEngine.pause(s, "nope", n); 1 -> TimerEngine.dismiss(s, "nope", n)
                        2 -> TimerEngine.addMinute(s, "nope", n); else -> TimerEngine.delete(s, "nope", n)
                    }
                    expect(label, st, ev, Refusal.NOT_FOUND)
                    s = st.state
                }
                Op.RENAME -> {   // no tick: crossings stay pending
                    val m = pick { true }
                    val name = pickName()
                    val st = TimerEngine.rename(s, m?.id ?: "missing", name)
                    if (st.events.isNotEmpty()) fail("$label rename produced events")
                    if (m == null) { if (st.refusal != Refusal.NOT_FOUND) fail("$label rename refusal ${st.refusal}") }
                    else { if (!st.ok) fail("$label rename refused ${st.refusal}"); m.name = TimerEngine.cleanName(name) }
                    s = st.state
                }
                Op.EDIT -> {     // no tick; IDLE only (a timer with pending crossings is stored RUNNING: refused too)
                    val m = pick { it.phase == TimerPhase.IDLE }
                    val len = pickLen(); val rep = pickRep(); val name = pickName()
                    val st = TimerEngine.edit(s, m?.id ?: "missing", len, name, rep)
                    val refusal = when {
                        m == null -> Refusal.NOT_FOUND
                        m.phase != TimerPhase.IDLE -> Refusal.WRONG_PHASE
                        else -> null
                    }
                    if (st.refusal != refusal || st.events.isNotEmpty()) fail("$label edit: expected $refusal got ${st.refusal}")
                    if (refusal == null && m != null) { m.len = len; m.rep = rep; m.name = TimerEngine.cleanName(name); m.idle() }
                    s = st.state
                }
                Op.REBOOT -> {
                    if (pendingJump) { rebaseNow("$label pre-shutdown"); pendingJump = false }
                    val off = rnd.nextInt(20_001).toLong()
                    val delay = rnd.nextInt(20_001).toLong()
                    simulate(off + delay)
                    bootId++
                    bootTau = tau - delay
                    bump("reboots")
                    trace[trace.size - 1] = "$label(off=$off delay=$delay boot=$bootId)"
                    if (rnd.nextInt(10) < 7) { rebaseNow("$label boot"); needsBootRebase = false } else needsBootRebase = true
                }
                Op.WALLJUMP -> {
                    if (needsBootRebase) { rebaseNow("$label late-boot"); needsBootRebase = false }
                    val mag = if (rnd.nextBoolean()) 1L + rnd.nextInt(5_000) else 3_600_000L + (rnd.nextDouble() * 2 * F.DAY).toLong()
                    val delta = if (rnd.nextBoolean()) mag else -mag
                    wallOff += delta
                    bump(if (delta > 0) "wallJumpsForward" else "wallJumpsBack")
                    trace[trace.size - 1] = "$label(delta=$delta)"
                    if (rnd.nextBoolean()) { rebaseNow("$label time-set"); pendingJump = false } else pendingJump = true
                }
                Op.REBASE -> { rebaseNow(label); needsBootRebase = false; pendingJump = false }
                Op.PERSIST -> {
                    val text = ClocksCodec.encodeText(s, rnd.nextBoolean())
                    val (d, w) = ClocksCodec.decode(text)
                    if (w.isNotEmpty() || d != s) fail("$label persist: warnings $w equal=${d == s}")
                    s = d
                    bump("persists")
                }
            }
            checkAll(label)
            bump("steps")
        }
    }
}
