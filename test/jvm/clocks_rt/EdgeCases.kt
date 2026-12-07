package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.clocks.rt.AlarmEdges
import com.lulabs.wakelu.clocks.rt.MissedPost
import com.lulabs.wakelu.clocks.rt.RingChannel
import com.lulabs.wakelu.clocks.rt.RingCtx
import com.lulabs.wakelu.clocks.rt.RingPlan
import com.lulabs.wakelu.clocks.rt.RingPosts
import com.lulabs.wakelu.clocks.rt.RingScreen
import com.lulabs.wakelu.clocks.rt.RtMark
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.RtOutcome
import com.lulabs.wakelu.clocks.rt.RtSide
import com.lulabs.wakelu.clocks.rt.RtSnap
import com.lulabs.wakelu.clocks.rt.StoreErrorPlan
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase
import java.io.File

/**
 * Fix lane F9 (R1b S-A / S-B / S-C, N-3, N-5 + QA04b-3, N-6, N-7).
 *
 * OpsFuzzEdges (N-7): the timeline the phone really produces. Unlike OpsFuzz (which hands every op the true alarm state
 * and so commits every alarm toggle), alarm-queue changes here are NOT commits by themselves: each one delivers only
 * the signals the runtime really gets (AlarmEdges.Signal), and a commit happens only when the policy under test says
 * so. Delivery modelled on the base code (int5):
 *  - an alarm starts: RingService.startHead -> TimerRing.onAlarmStarted (the timer goes quiet at once) -> STARTED;
 *    the AlarmRepo change of AlarmReceiver.onRing (REPO) is delivered in only half the starts (a ring started by
 *    Ringer.ensureRinging / retryService after a restart has no onRing), in either order;
 *  - the queue empties via Ringer.resolve (REPO then RINGER: notifyChanged is posted before fireListeners) OR via the
 *    RepoOps.mutate prune (switch off / delete / group off / widget switch / Link / restore: REPO only);
 *  - a second alarm joins / leaves the queue (no edge): REPO, and STARTED when the head changed;
 *  - the ring service's own Ringer listener re-syncs on RINGER (no commit);
 *  - the exact wake-ups (RingPlan.wakeAt of the last commit) fire on time; process restarts and reboots commit a tick.
 * Each commit runs with the TRUE ring context and is checked by OpsFuzz's invariant + independent D-T3b model; then:
 *  - P1 (S-A): a timer missed before its cap had 5 quiet minutes: no alarm at the miss, and the miss is >= 5 min after
 *    the last moment it could start being heard again (the last real queue-empty edge, process start, boot);
 *  - P2 (S-B): whenever no alarm rings and RingPlan.decide (true context) has a timer inside its window, the modelled
 *    ring service is SOUNDING (its sound follows decide at every sync; onAlarmStarted silences it).
 * Same seed scheme as OpsFuzz (one fixed seed), new sequences (seed 20261110). Policies: PROD = AlarmEdges.commits;
 * INT5 = the pre-fix runtime (only Ringer listeners commit); NO_STARTED / NO_REPO = each half of the fix removed.
 * Main requires PROD = 0 failures and every mutant > 0.
 */
object OpsFuzzEdges {
    const val SEED = 20261110L
    val PROD: (AlarmEdges.Signal, Boolean) -> Boolean = { s, stale -> AlarmEdges.commits(s, stale) }
    val INT5: (AlarmEdges.Signal, Boolean) -> Boolean = { s, _ -> s == AlarmEdges.Signal.RINGER }
    val NO_STARTED: (AlarmEdges.Signal, Boolean) -> Boolean = { s, stale -> s != AlarmEdges.Signal.STARTED && AlarmEdges.commits(s, stale) }
    val NO_REPO: (AlarmEdges.Signal, Boolean) -> Boolean = { s, stale -> s != AlarmEdges.Signal.REPO && AlarmEdges.commits(s, stale) }

    class Result(val sequences: Int, val steps: Int, val commits: Int, val failures: Int, val starts: Int, val startsNoRepo: Int,
                 val endsResolve: Int, val endsPrune: Int, val repoSignals: Int, val repoCommits: Int, val audibleChecks: Int,
                 val missed: Int, val p1: Int, val p2: Int, val samples: List<String>)

    fun run(n: Int, policy: (AlarmEdges.Signal, Boolean) -> Boolean, seed: Long = SEED): Result {
        val r = java.util.Random(seed)
        val to = TimerEngine.DEFAULT_RING_TIMEOUT_MS
        var steps = 0; var commits = 0; var fails = 0; var starts = 0; var startsNoRepo = 0; var endsResolve = 0
        var endsPrune = 0; var repoSignals = 0; var repoCommits = 0; var audible = 0; var missedN = 0; var p1N = 0; var p2N = 0
        val samples = ArrayList<String>()
        for (seq in 0 until n) {
            var s: RtSnap = H.empty
            var e = 0L
            var boot = 1
            var wallShift = 0L
            var q = 0                                  // alarm queue size; > 0 = an alarm is ringing
            var procStart = 0L
            val ringMinutes = intArrayOf(1, 10, 10, 30, 60)[r.nextInt(5)]
            val m = OpsFuzz.Model()
            var wake: Long? = null
            var sounding = false                       // the modelled TimerRingService plays the head's sound
            var floor = Long.MIN_VALUE                 // P1: last real queue-empty edge / process start / boot (this boot)
            var bad: String? = null
            val log = ArrayList<String>()
            fun now() = H.n(e, boot, wallShift)
            fun rc() = RingCtx(q > 0, ringMinutes, procStart)
            fun sync() { sounding = RingPlan.decide(s, now(), rc(), to).sound }
            fun commit(why: String, op: (RtSnap, Now) -> RtOutcome) {
                if (bad != null) return
                val c = rc(); val nw = now()
                val o = op(s.withRing(c), nw)
                commits++
                missedN += o.missed.size
                log += "$why@$e/b$boot q=$q -> ${o.result.ok} missed=${o.missed.map { it.id }} alarmOn=${o.snap.side.alarmOn} quiet=${o.snap.side.quiet}"
                var b = OpsFuzz.invariant(o) ?: OpsFuzz.ringOracle(o, nw, c, m, to)
                if (b == null) { b = p1(o, nw, c, floor, to); if (b != null) p1N++ }
                bad = b
                s = o.snap
                wake = RingPlan.wakeAt(s, nw, c, to)
                sync()                                 // after-steps -> TimerRing.sync -> the service follows decide
            }
            fun signal(sig: AlarmEdges.Signal) {
                if (bad != null) return
                val stale = AlarmEdges.stale(s, now(), q > 0)
                if (sig == AlarmEdges.Signal.REPO) repoSignals++
                log += "signal $sig@$e q=$q stale=$stale"
                if (policy(sig, stale)) {
                    if (sig == AlarmEdges.Signal.REPO) repoCommits++
                    commit("edge-$sig") { x, nw -> RtOps.refresh(x, nw) }   // Clocks.onAlarmQueueChanged
                }
                if (sig == AlarmEdges.Signal.RINGER) sync()  // TimerRingService's own Ringer listener: sync, no commit
            }
            fun started() { sounding = false; signal(AlarmEdges.Signal.STARTED) }   // onAlarmStarted: quiet at once
            fun advance(target: Long) {
                var guard = 0
                while (bad == null) {
                    val w = wake ?: break
                    if (w > target) break
                    if (++guard > 500) { bad = "wake loop at $w"; break }
                    e = maxOf(e, w)
                    commit("wake") { x, nw -> RtOps.tick(x, nw) }
                }
                if (bad == null) e = maxOf(e, target)
            }
            fun probe() {                              // P2
                if (bad != null || q > 0) return
                val d = RingPlan.decide(s, now(), rc(), to)
                if (d.ringing.isNotEmpty()) {
                    audible++
                    if (!sounding) { bad = "P2 silent at $e: ${d.ringing} inside their window, no alarm, ring service quiet"; p2N++ }
                }
            }
            fun alarmChange() {
                val start = q == 0 || (q == 1 && r.nextBoolean())
                if (start) {
                    q++
                    if (q == 1) starts++
                    val repo = r.nextBoolean()
                    if (q == 1 && !repo) startsNoRepo++
                    val head = q == 1 || r.nextBoolean()
                    if (repo && r.nextBoolean()) { signal(AlarmEdges.Signal.REPO); if (head) started() }
                    else { if (head) started(); if (repo) signal(AlarmEdges.Signal.REPO) }
                } else {
                    q--
                    if (q == 0) floor = maxOf(floor, e)
                    if (r.nextBoolean()) { if (q == 0) endsResolve++; signal(AlarmEdges.Signal.REPO); signal(AlarmEdges.Signal.RINGER) }
                    else { if (q == 0) endsPrune++; signal(AlarmEdges.Signal.REPO) }
                    if (q > 0 && r.nextBoolean()) started()   // the next ring in the queue starts
                }
            }
            fun userOp() {
                val ids = s.state.timers.map { it.id }
                val id = if (ids.isEmpty() || r.nextInt(8) == 0) "x${r.nextInt(3)}" else ids[r.nextInt(ids.size)]
                val op = r.nextInt(14)
                commit("op$op") { x, nw ->
                    when (op) {
                        0, 1, 2, 3, 4 -> RtOps.startTimer(x, nw, (1 + r.nextInt(600)) * 1000L, "", if (r.nextInt(4) == 0) 2 + r.nextInt(3) else 1, null, r.nextInt(5) != 0)
                        5 -> RtOps.pause(x, nw, id); 6 -> RtOps.resume(x, nw, id); 7 -> RtOps.reset(x, nw, id)
                        8 -> RtOps.delete(x, nw, id); 9 -> RtOps.addMinute(x, nw, id); 10 -> RtOps.dismiss(x, nw, id)
                        11 -> RtOps.restart(x, nw, id); 12 -> RtOps.start(x, nw, id)
                        else -> RtOps.dismissAllRinging(x, nw)
                    }
                }
            }
            commit("op-first") { x, nw -> RtOps.startTimer(x, nw, (1 + r.nextInt(600)) * 1000L, "", 1, null, true) }
            for (k in 0 until 40) {
                steps++
                var target = e + when (r.nextInt(5)) { 0 -> 0L; 1 -> r.nextInt(2_000).toLong(); 2 -> r.nextInt(60_000).toLong(); 3 -> r.nextInt(400_000).toLong(); else -> 1_000L }
                if (r.nextInt(30) == 0) target += 1_800_000L + r.nextInt(3_600_000)    // 30-90 min gap: the cap
                advance(target)
                probe()
                if (r.nextInt(40) == 0) {                                              // reboot: queue gone, wake lost
                    wallShift += e + r.nextInt(600_000)                                // wall keeps going (phone off <= 10 min)
                    boot++; e = r.nextInt(5_000).toLong(); procStart = e; q = 0; wake = null; sounding = false; floor = e
                    commit("boot") { x, nw -> RtOps.tick(x, nw) }
                } else if (r.nextInt(50) == 0) {                                       // process restart (sound died with it)
                    procStart = e; sounding = false; floor = maxOf(floor, e)
                    commit("process-start") { x, nw -> RtOps.tick(x, nw) }
                    if (q > 0) started()                                               // RingService restarts the head
                }
                if (r.nextInt(5) == 0) alarmChange()
                if (r.nextInt(3) == 0) userOp()
                probe()
                if (bad != null) {
                    fails++
                    if (samples.size < 10) samples += "seq $seq step $k: $bad | ${log.takeLast(6)}"
                    break
                }
            }
        }
        return Result(n, steps, commits, fails, starts, startsNoRepo, endsResolve, endsPrune, repoSignals, repoCommits, audible,
            missedN, p1N, p2N, samples)
    }

    /** P1: a timer missed before its cap had 5 quiet minutes (see the header). */
    private fun p1(o: RtOutcome, now: Now, rc: RingCtx, floor: Long, to: Long): String? {
        for (t in o.missed) {
            val over = TimerEngine.overtime(t, now)
            if (over >= rc.capMs) continue
            if (rc.alarmRinging) return "P1 missed ${t.id} while an alarm rings before the cap"
            if (floor != Long.MIN_VALUE && now.elapsedMs < floor + to)
                return "P1 missed ${t.id} at ${now.elapsedMs}: only ${now.elapsedMs - floor} ms after the last quiet start $floor (over $over)"
        }
        return null
    }
}

/** D3b-style cases for F9 + source scans of the Android files the pure suite can't compile. */
object EdgeCases {
    private val TO = TimerEngine.DEFAULT_RING_TIMEOUT_MS
    private const val MIN = 60_000L
    private val QUIET = RingCtx()
    private val ALARM = RingCtx(alarmRinging = true)
    private val STARTED = AlarmEdges.Signal.STARTED
    private val RINGER = AlarmEdges.Signal.RINGER
    private val REPO = AlarmEdges.Signal.REPO
    private val RECHECK = AlarmEdges.Signal.RECHECK

    private fun tick(s: RtSnap, n: Now, rc: RingCtx): RtOutcome = RtOps.tick(s.withRing(rc), n)
    private fun refresh(s: RtSnap, n: Now, rc: RingCtx): RtOutcome = RtOps.refresh(s.withRing(rc), n)
    private fun ph(s: RtSnap, id: String) = s.state.timer(id)?.phase

    /** One alarm-queue signal as Clocks.onAlarmSignal handles it: commit (refresh with [rc]) when AlarmEdges says so. */
    private fun deliver(s: RtSnap, n: Now, rc: RingCtx, sig: AlarmEdges.Signal): Pair<RtSnap, Boolean> {
        val c = AlarmEdges.commits(sig, AlarmEdges.stale(s, n, rc.alarmRinging))
        return (if (c) refresh(s, n, rc).snap else s) to c
    }

    // ------------------------------------------------------------------------------------------------ source scans
    private fun root(): File? = System.getProperty("wakelu.root")?.let { File(it) }?.takeIf { File(it, "app/src/main/java").isDirectory }

    private fun src(rel: String): String? {
        val r = root() ?: run { T.fail("no -Dwakelu.root (tools/clocks_rt_test.sh passes it): can't scan $rel"); return null }
        val f = File(r, "app/src/main/java/com/lulabs/wakelu/$rel")
        if (!f.isFile) { T.fail("missing $rel"); return null }
        return f.readText()
    }

    /** The body of the first function whose declaration contains [sig] (brace matched), or null. */
    private fun body(text: String, sig: String): String? {
        val i = text.indexOf(sig)
        if (i < 0) return null
        val open = text.indexOf('{', i)
        if (open < 0) return null
        var depth = 0
        for (k in open until text.length) {
            when (text[k]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return text.substring(open, k + 1) } }
        }
        return null
    }

    private fun need(text: String?, what: String, vararg parts: String) {
        if (text == null) { T.fail("$what: not found"); return }
        for (p in parts) T.check(text.contains(p)) { "$what: missing `$p`" }
    }

    /** A minimal model of how NotificationManagerService alerts for one tag / id: a post alerts when it is not
     *  silenced (GROUP_SILENT child) and is NEW (no live card) or an update without onlyAlertOnce. */
    private class Shade {
        val live = HashSet<String>()
        fun post(key: String, p: MissedPost): Boolean {
            if (p.cancelFirst) live.remove(key)
            val update = key in live
            live += key
            return !p.silent && (!update || !p.onlyAlertOnce)
        }
    }

    fun run() {
        // ------------------------------------------------------------------------------------------- S-A start edge
        T.case("f9.sa_start_edge_committed_heard_timer_gets_5min_after_the_alarm") {
            // R1b S-A: due 1:00 and heard, an alarm rings 2:00-5:50, resolved. Before F9 nothing committed the start, so
            // the end commit saw no edge and the timer was missed at its old 6:00 deadline, 10 s after the alarm.
            var s = tick(H.running(MIN), H.n(MIN), QUIET).snap
            T.eq(s.side.heard, setOf("t1"), "heard before the alarm")
            T.eq(AlarmEdges.stale(s, H.n(2 * MIN), true), true, "the queue's start is not recorded yet")
            val (s2, c2) = deliver(s, H.n(2 * MIN), ALARM, STARTED)
            T.eq(c2, true, "STARTED commits (posted from TimerRing.onAlarmStarted)")
            T.eq(s2.side.alarmOn, true, "start edge recorded")
            T.eq(RingPlan.decide(s2, H.n(2 * MIN), ALARM).sound, false, "the alarm owns the speaker")
            T.eq(RingPlan.wakeAt(s2, H.n(2 * MIN), ALARM), MIN + 40 * MIN, "only the cap wake while it rings")
            s = s2
            val (s3, c3) = deliver(s, H.n(5 * MIN + 50_000), QUIET, REPO)   // Ringer.resolve: notifyChanged first
            T.eq(c3, true, "the empty edge commits")
            T.eq(s3.side.quiet, RtMark(5 * MIN + 50_000, 1), "quietEnd = 5:50")
            val (s4, c4) = deliver(s3, H.n(5 * MIN + 50_000), QUIET, RINGER)
            T.eq(c4, true, "RINGER commits (as before F9), a no-op now")
            T.eq(s4, s3, "idempotent")
            T.eq(RingPlan.decide(s4, H.n(5 * MIN + 50_000), QUIET).nextTimeoutElapsed, 10 * MIN + 50_000, "5 min from the alarm's end")
            T.eq(tick(s4, H.n(6 * MIN), QUIET).missed.size, 0, "the old 6:00 deadline: still ringing")
            T.eq(ph(tick(s4, H.n(10 * MIN + 49_999), QUIET).snap, "t1"), TimerPhase.RINGING, "1 ms before: rings")
            val out = tick(s4, H.n(10 * MIN + 50_000), QUIET)
            T.eq(out.missed.map { it.id }, listOf("t1"), "times out at 10:50")
            // the pre-fix path for contrast (start never committed): the empty-edge commit finds no edge
            val pre = refresh(tick(H.running(MIN), H.n(MIN), QUIET).snap, H.n(5 * MIN + 50_000), QUIET).snap
            T.eq(pre.side.quiet, null, "pre-fix: no quiet mark")
            T.eq(tick(pre, H.n(6 * MIN), QUIET).missed.map { it.id }, listOf("t1"), "pre-fix: missed at 6:00 (the bug)")
        }
        T.case("f9.sa_start_while_nothing_rings_records_nothing") {
            val s = H.running(10 * MIN)
            T.eq(AlarmEdges.stale(s, H.n(MIN), true), false, "no RINGING timer: nothing to record")
            val (s2, c) = deliver(s, H.n(MIN), ALARM, STARTED)
            T.eq(c, true, "STARTED commits anyway (refresh is idempotent)")
            T.eq(s2.side, RtSide(), "no marks while nothing rings")
        }
        // ------------------------------------------------------------------------------------------- S-B prune paths
        // Every one of them empties the queue inside RepoOps.mutate (pruneActive) or a store replace, then
        // RepoOps.after -> Ringer.ensureRinging (no Ringer listener) -> notifyChanged -> AlarmRepo listeners = REPO only.
        val prunePaths = listOf(
            "switch_off_ringing_alarm", "delete_ringing_alarm", "group_off_GroupOffRules", "alarms_widget_switch",
            "link_external_change", "restore_clears_active")
        for ((i, path) in prunePaths.withIndex()) T.case("f9.sb_prune_$path") {
            // a timer due at 1:00 while an alarm rings (recorded by the wake's commit), then (i odd) heard before it
            var s: RtSnap
            if (i % 2 == 0) {
                s = tick(H.running(MIN), H.n(MIN), ALARM).snap
                T.eq(s.side.alarmOn, true, "due during the alarm: alarmOn")
            } else {
                s = tick(H.running(MIN), H.n(MIN), QUIET).snap
                s = deliver(s, H.n(MIN + 10_000), ALARM, STARTED).first
                T.eq(s.side.alarmOn, true, "heard, then an alarm started")
            }
            // an ordinary alarm edit while the alarm still rings: REPO, not stale -> no commit
            val (same, c0) = deliver(s, H.n(2 * MIN), ALARM, REPO)
            T.eq(c0, false, "an alarm edit that doesn't change 'an alarm is ringing' doesn't commit")
            T.eq(same, s, "unchanged")
            // the queue empties at 4:00 through the prune: REPO only
            val at = H.n(4 * MIN)
            T.eq(AlarmEdges.stale(s, at, false), true, "stale: alarmOn but the queue is empty")
            val (s2, c) = deliver(s, at, QUIET, REPO)
            T.eq(c, true, "REPO commits the empty edge")
            T.eq(s2.side.quiet, RtMark(4 * MIN, 1), "quietEnd = 4:00")
            T.eq(s2.side.alarmOn, false, "alarm off")
            val d = RingPlan.decide(s2, at, QUIET)
            T.eq(d.sound, true, "sounds at once (TimerRing.sync after the commit)")
            T.eq(d.fullScreen, true, "full screen again")
            T.eq(d.nextTimeoutElapsed, 9 * MIN, "5 min from the prune")
            T.eq(RingPlan.wakeAt(s2, at, QUIET), 9 * MIN, "wake at the timeout, not the 41-min cap")
            T.eq(deliver(s2, at, QUIET, REPO).second, false, "the next alarm edit: no commit (no loop)")
            // pre-fix: nothing committed, the snapshot keeps alarmOn and the only wake is the cap
            T.eq(RingPlan.wakeAt(s, H.n(MIN), ALARM), 41 * MIN, "pre-fix: the armed wake stays at the cap")
        }
        T.case("f9.sb_supersede_keeps_the_queue_no_quiet_mark") {
            // AlarmScheduler.fireDue supersede: the head's old ring is resolved and its new ring queued in ONE mutation:
            // the queue never empties, the new head's startHead delivers STARTED: no quiet mark, no 5 min
            var s = tick(H.running(MIN), H.n(MIN), ALARM).snap
            val (s1, c1) = deliver(s, H.n(3 * MIN), ALARM, REPO)
            T.eq(c1, false, "REPO: not stale")
            val (s2, c2) = deliver(s1, H.n(3 * MIN), ALARM, STARTED)
            T.eq(c2, true, "STARTED commits")
            T.eq(s2.side.quiet, null, "no quiet mark while the queue never emptied")
            T.eq(RingPlan.decide(s2, H.n(3 * MIN), ALARM).nextTimeoutElapsed, 41 * MIN, "still only the cap")
        }
        T.case("f9.gate_table") {
            val ringing = tick(H.running(MIN), H.n(MIN), QUIET).snap               // alarmOn = false, t1 RINGING
            val running = H.running(10 * MIN)
            T.eq(AlarmEdges.stale(ringing, H.n(MIN), false), false, "matches: quiet")
            T.eq(AlarmEdges.stale(ringing, H.n(MIN), true), true, "an alarm started")
            val on = refresh(ringing, H.n(MIN), ALARM).snap
            T.eq(AlarmEdges.stale(on, H.n(MIN), true), false, "matches: ringing")
            T.eq(AlarmEdges.stale(on, H.n(MIN), false), true, "the queue emptied")
            T.eq(AlarmEdges.stale(running, H.n(MIN), true), false, "nothing rings: never stale")
            T.eq(AlarmEdges.stale(H.empty, H.n(MIN), true), false, "no timers")
            for (st in listOf(true, false)) {
                T.eq(AlarmEdges.commits(STARTED, st), true, "STARTED always ($st)")
                T.eq(AlarmEdges.commits(RINGER, st), true, "RINGER always ($st)")
                T.eq(AlarmEdges.commits(REPO, st), st, "REPO only when stale ($st)")
                T.eq(AlarmEdges.commits(RECHECK, st), st, "RECHECK only when stale ($st)")
            }
            // a timer that came due since the last commit (RUNNING in the snapshot, RINGING by now) counts
            T.eq(AlarmEdges.stale(running, H.n(10 * MIN + 1), true), true, "due since the last commit: stale")
        }
        // ------------------------------------------------------------------------------------------- S-C loud missed
        T.case("f9.sc_loud_missed_post_alerts_over_an_old_card") {
            // round 1: t1 heard, times out -> a SILENT missed card that the user leaves in the shade
            var s = tick(H.running(MIN), H.n(MIN), QUIET).snap
            val r1 = tick(s, H.n(6 * MIN), QUIET)
            T.eq(r1.missed.map { it.id }, listOf("t1"), "round 1 missed")
            val a1 = RingPlan.missedAlert(r1.missed.map { it.id }, r1.missedUnheard, false)
            T.eq(a1, null, "heard: silent")
            val shade = Shade()
            T.eq(shade.post("t1", RingPosts.missed("t1", a1)), false, "silent card posted")
            // round 2: the saved timer (same id) starts again, comes due while the process is dead, first seen past the cap
            s = RtOps.start(r1.snap, H.n(7 * MIN), "t1").snap
            T.eq(ph(s, "t1"), TimerPhase.RUNNING, "started again, same id")
            val late = H.n(8 * MIN + 41 * MIN)
            val r2 = tick(s, late, RingCtx(procStartElapsed = late.elapsedMs - 1_000))
            T.eq(r2.missed.map { it.id }, listOf("t1"), "round 2 missed")
            T.eq(r2.missedUnheard, setOf("t1"), "never heard")
            val a2 = RingPlan.missedAlert(r2.missed.map { it.id }, r2.missedUnheard, false)
            T.eq(a2, "t1", "the loud one")
            val p = RingPosts.missed("t1", a2)
            T.eq(p, MissedPost(loud = true, cancelFirst = true, onlyAlertOnce = false, silent = false), "loud plan")
            T.eq(shade.post("t1", p), true, "it ALERTS although the old card is still up")
            // the pre-fix post (onlyAlertOnce always, no cancel) is an update that doesn't alert
            T.eq(Shade().apply { live += "t1" }.post("t1", MissedPost(true, false, true, false)), false, "pre-fix: swallowed")
            // silent posts stay silent
            T.eq(RingPosts.missed("t2", "t1"), MissedPost(loud = false, cancelFirst = false, onlyAlertOnce = true, silent = true), "others silent")
            T.eq(RingPosts.missed("t1", null), MissedPost(loud = false, cancelFirst = false, onlyAlertOnce = true, silent = true), "none loud")
        }
        T.case("f9.sc_source_postMissed_uses_the_plan") {
            val nf = src("clocks/rt/ClocksNotifs.kt") ?: return@case
            val pm = body(nf, "fun postMissed(")
            need(pm, "postMissed", "RingPosts.missed(t.id, alertId)", "if (plan.cancelFirst)", "cancel(RtCodes.missedTag(t.id), RtCodes.NID_MISSED)",
                "if (plan.onlyAlertOnce) b.setOnlyAlertOnce(true)", "if (plan.silent) silence(b)")
            T.check(pm != null && !Regex("\\n\\s*\\.setOnlyAlertOnce\\(true\\)").containsMatchIn(pm)) { "postMissed: an unconditional .setOnlyAlertOnce(true) in the builder chain" }
            if (pm != null) T.check(pm.indexOf("cancel(RtCodes.missedTag") < pm.indexOf("notify(RtCodes.missedTag")) { "cancel must come before notify" }
        }
        // ------------------------------------------------------------------------------------------- wiring (S-A / S-B / N-3)
        T.case("f9.wiring_start_edge_posted_and_fallback_cancelled") {
            val tr = src("clocks/rt/TimerRing.kt") ?: return@case
            val oas = body(tr, "fun onAlarmStarted(")
            need(oas, "TimerRing.onAlarmStarted", "service?.quietForAlarm()", "ClocksNotifs.cancelRingFallback(ctx)", "Clocks.postAlarmStarted(ctx)")
            T.check(oas?.contains("onAlarmQueueChanged") != true && oas?.contains("Clocks.tick") != true) { "onAlarmStarted must not commit inline" }
            val ck = src("clocks/rt/Clocks.kt") ?: return@case
            val pas = body(ck, "fun postAlarmStarted(")
            need(pas, "Clocks.postAlarmStarted", "main.post", "AlarmEdges.Signal.STARTED")
            if (pas != null) T.check(pas.indexOf("main.post") < pas.indexOf("onAlarmSignal")) { "postAlarmStarted: the commit must be inside main.post" }
            // the anchored base hook is where the edit put it
            val rs = src("alarm/RingService.kt") ?: return@case
            val sh = body(rs, "private fun startHead(")
            need(sh, "RingService.startHead", "Ringer.markStarted(this, key)", "TimerRing.onAlarmStarted(this)")
            if (sh != null) T.check(sh.indexOf("Ringer.markStarted(this, key)") < sh.indexOf("TimerRing.onAlarmStarted(this)")) { "hook after markStarted" }
        }
        T.case("f9.wiring_repo_listener_registered_and_gated") {
            val ck = src("clocks/rt/Clocks.kt") ?: return@case
            need(body(ck, "fun ensureAlarmListener("), "Clocks.ensureAlarmListener", "Ringer.addListener(alarmListener)", "AlarmRepo.addListener(repoListener)", "compareAndSet(false, true)")
            T.check(ck.contains("private val repoListener: () -> Unit = { signal(AlarmEdges.Signal.REPO) }")) { "repoListener -> REPO" }
            T.check(ck.contains("private val alarmListener: () -> Unit = { signal(AlarmEdges.Signal.RINGER) }")) { "alarmListener -> RINGER" }
            need(body(ck, "fun onAlarmSignal("), "Clocks.onAlarmSignal", "AlarmEdges.stale(", "AlarmEdges.commits(signal, stale)", "onAlarmQueueChanged(app)")
            need(body(ck, "private fun after("), "Clocks.after", "AlarmEdges.Signal.RECHECK", "main.post")
            // base delivery: every RepoOps.mutate prunes the queue, then after -> notifyChanged -> AlarmRepo listeners
            val ro = src("data/RepoOps.kt") ?: return@case
            need(body(ro, "fun mutate("), "RepoOps.mutate", "pruneActive(f(d, now))", "after(app, reason, rearm)")
            need(body(ro, "fun after("), "RepoOps.after", "Ringer.ensureRinging(ctx)", "notifyChanged(ctx)")
            need(body(ro, "fun notifyChanged("), "RepoOps.notifyChanged", "main.post", "for (l in listeners)")
        }
        // ------------------------------------------------------------------------------------------- N-5 / QA04b-3
        T.case("f9.n5_ring_screen_steps_aside") {
            T.eq(RingScreen.stepAside(alarmRinging = false, visible = true), RingScreen.Act.STAY, "no alarm: stays")
            T.eq(RingScreen.stepAside(alarmRinging = false, visible = false), RingScreen.Act.STAY, "no alarm, behind: stays")
            T.eq(RingScreen.stepAside(alarmRinging = true, visible = true), RingScreen.Act.FINISH_OPEN_ALARM, "visible: hands over")
            T.eq(RingScreen.stepAside(alarmRinging = true, visible = false), RingScreen.Act.FINISH, "behind: closes")
            val a = src("clocks/rt/TimerRingActivity.kt") ?: return@case
            need(body(a, "override fun onResume("), "TimerRingActivity.onResume", "stepAside(Clocks.ringCtx(this).alarmRinging)")
            need(body(a, "private fun refresh("), "TimerRingActivity.refresh", "if (stepAside(d.alarmRinging)) return")
            need(body(a, "private fun stepAside("), "TimerRingActivity.stepAside", "RingScreen.stepAside(alarmRinging, started)",
                "Ringer.openRingScreenIfRinging(this)", "finish()")
            val tr = src("clocks/rt/TimerRing.kt") ?: return@case
            val sy = body(tr, "fun sync(why: String)")
            need(sy, "TimerRingService.sync", "openedInApp = false")
        }
        T.case("f9.qa04b3_ring_post_on_screen_is_low_no_heads_up") {
            for (fsi in listOf(true, false)) {
                val on = RingPosts.ring(alarmRinging = false, onScreen = true, backup = false, fsiAllowed = fsi)
                T.eq(on.channel, RingChannel.TIMERS_LOW, "on screen: LOW channel (fsi=$fsi)")
                T.eq(on.onlyAlertOnce, true, "on screen: alert once")
                T.eq(on.fullScreen, false, "on screen: no full-screen intent")
                T.eq(on.fsiSettingsAction, false, "on screen: no settings action")
                val off = RingPosts.ring(alarmRinging = false, onScreen = false, backup = false, fsiAllowed = fsi)
                T.eq(off.channel, RingChannel.DONE, "off screen: clocks_timer_done (fsi=$fsi)")
                T.eq(off.onlyAlertOnce, false, "off screen: alerts")
                T.eq(off.fullScreen, fsi, "full screen when allowed")
                T.eq(off.fsiSettingsAction, !fsi, "else the settings action")
                for (scr in listOf(true, false)) {
                    val al = RingPosts.ring(alarmRinging = true, onScreen = scr, backup = false, fsiAllowed = fsi)
                    T.eq(al.channel to al.fullScreen, RingChannel.TIMERS_LOW to false, "alarm: LOW, no FSI")
                    T.eq(al.onlyAlertOnce, true, "alarm: alert once")
                    val bk = RingPosts.ring(alarmRinging = true, onScreen = false, backup = true, fsiAllowed = fsi)
                    T.eq(bk.insistent, false, "backup ignored while an alarm rings")
                }
                val bk = RingPosts.ring(alarmRinging = false, onScreen = false, backup = true, fsiAllowed = fsi)
                T.eq(bk.channel, RingChannel.BACKUP, "fallback: backup channel")
                T.eq(bk.insistent, true, "fallback: insistent")
                T.eq(bk.fullScreen, fsi, "fallback: full screen when allowed")
            }
            val nf = src("clocks/rt/ClocksNotifs.kt") ?: return@case
            need(body(nf, "fun ringing("), "ClocksNotifs.ringing", "RingPosts.ring(d.alarmRinging, onScreen, backup, fsiOk)",
                "RingChannel.TIMERS_LOW -> CH_TIMERS", "if (plan.fullScreen) b.setFullScreenIntent(full, true)", "if (plan.insistent)")
        }
        // ------------------------------------------------------------------------------------------- N-6
        T.case("f9.n6_store_error_cleared_after_process_death") {
            T.eq(StoreErrorPlan.nextOrUnknown(null, persistFailed = false, changed = true), StoreErrorPlan.Act.CLEAR, "new process, good write: clear")
            T.eq(StoreErrorPlan.nextOrUnknown(null, persistFailed = true, changed = true), StoreErrorPlan.Act.POST, "new process, failure: post")
            T.eq(StoreErrorPlan.nextOrUnknown(null, persistFailed = false, changed = false), StoreErrorPlan.Act.NONE, "no write")
            for (sh in listOf(true, false)) for (pf in listOf(true, false)) for (ch in listOf(true, false))
                T.eq(StoreErrorPlan.nextOrUnknown(sh, pf, ch), StoreErrorPlan.next(sh, pf, ch), "known = next ($sh,$pf,$ch)")
            val nf = src("clocks/rt/ClocksNotifs.kt") ?: return@case
            T.check(nf.contains("@Volatile var storeErrorShown: Boolean? = null")) { "storeErrorShown starts unknown" }
            val ck = src("clocks/rt/Clocks.kt") ?: return@case
            T.check(ck.contains("StoreErrorPlan.nextOrUnknown(ClocksNotifs.storeErrorShown, c.persistFailed, c.changed)")) { "Clocks uses nextOrUnknown" }
        }
    }
}
