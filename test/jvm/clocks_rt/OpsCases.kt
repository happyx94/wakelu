package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.clocks.rt.RingCtx
import com.lulabs.wakelu.clocks.rt.RingPlan
import com.lulabs.wakelu.clocks.rt.RtDoc
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.RtOutcome
import com.lulabs.wakelu.clocks.rt.RtSnap
import com.lulabs.wakelu.clocks.rt.TimerSound
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerPhase

object OpsCases {
    private fun done(o: RtOutcome) = o.events.filterIsInstance<TimerEvent.Done>()

    fun run() {
        T.case("ops.start_timer") {
            val o = RtOps.startTimer(H.empty, H.n(0), 60_000, "Pasta", 1, null, true, H.ids("p1"))
            T.eq(o.ok, true, "ok"); T.eq(o.result.timerId, "p1", "id")
            T.eq(phaseOf(o.snap, "p1"), TimerPhase.RUNNING, "running")
            T.eq(o.snap.state.timer("p1")?.name, "Pasta", "name")
        }
        T.case("ops.refused_start_keeps_ticked_state") {
            val s = H.running(10_000)
            val o = RtOps.startTimer(s, H.n(12_000), 500, "", 1, null, true)
            T.eq(o.result.refusal, Refusal.BAD_LENGTH, "refusal")
            T.eq(phaseOf(o.snap, "t1"), TimerPhase.RINGING, "the tick still happened")
            T.eq(done(o).map { it.id to it.final }, listOf("t1" to true), "its event is reported")
        }
        T.case("ops.tick_rings_and_reports") {
            val o = RtOps.tick(H.running(10_000, 60_000), H.n(10_000))
            T.eq(done(o).map { it.id }, listOf("t1"), "events")
            T.eq(phaseOf(o.snap, "t1"), TimerPhase.RINGING, "ringing"); T.eq(phaseOf(o.snap, "t2"), TimerPhase.RUNNING, "t2")
            T.eq(o.missed, emptyList<com.lulabs.wakelu.clocks.timer.TimerItem>(), "nothing missed")
        }
        T.case("ops.ring_timeout_dismisses_and_reports_missed") {
            val s = RtOps.tick(H.running(10_000), H.n(10_000)).snap
            val o = RtOps.tick(s, H.n(10_000 + TimerEngine.DEFAULT_RING_TIMEOUT_MS))
            T.eq(phaseOf(o.snap, "t1"), TimerPhase.IDLE, "dismissed")
            T.eq(o.missed.map { it.id }, listOf("t1"), "missed")
            T.eq(o.missedUnheard, emptySet<String>(), "it was heard: its missed notification is silent")
            T.eq(o.snap.state.lastFinished?.timerId, "t1", "repeat last remembers it")
            val again = RtOps.tick(o.snap, H.n(10_000 + TimerEngine.DEFAULT_RING_TIMEOUT_MS + 5))
            T.eq(again.missed.size, 0, "reported once")
        }
        T.case("ops.long_power_off_goes_straight_to_missed") {
            val s = H.running(60_000)
            val o = RtOps.tick(s, Now(3_000, H.WALL0 + 3_600_000, 2))   // phone was off for an hour
            T.eq(done(o).size, 1, "done event")
            T.eq(o.missed.map { it.id }, listOf("t1"), "missed without ringing")
            T.eq(o.missedUnheard, setOf("t1"), "never heard: F1/D-T3b its missed notification alerts once (59 min > 40 min cap)")
            T.eq(RingPlan.decide(o.snap, Now(3_000, H.WALL0 + 3_600_000, 2), RingCtx()).ringing.size, 0, "nothing rings")
        }
        T.case("ops.skip_ui_timer_deleted_after_dismiss") {
            val o = RtOps.startSkipUi(H.empty, H.n(0), 30_000, "Eggs", H.ids("s1"))
            T.eq(o.snap.side.skipUiDelete, setOf("s1"), "marked")
            val r = RtOps.tick(o.snap, H.n(30_000)).snap
            T.eq(phaseOf(r, "s1"), TimerPhase.RINGING, "rings")
            val d = RtOps.dismiss(r, H.n(31_000), "s1")
            T.eq(d.ok, true, "dismiss ok")
            T.eq(d.snap.state.timer("s1"), null, "deleted")
            T.eq(d.snap.side.skipUiDelete, emptySet<String>(), "mark pruned")
        }
        T.case("ops.skip_ui_timer_deleted_after_timeout") {
            val o = RtOps.startSkipUi(H.empty, H.n(0), 30_000, "", H.ids("s1"))
            // F1/D-T3b: seen ringing at its due moment, then the 5 min pass
            val seen = RtOps.tick(o.snap, H.n(30_000)).snap
            val t = RtOps.tick(seen, H.n(30_000 + TimerEngine.DEFAULT_RING_TIMEOUT_MS + 1))
            T.eq(t.snap.state.timer("s1"), null, "deleted")
            T.eq(t.missed.map { it.id }, listOf("s1"), "missed posted")
        }
        T.case("ops.skip_ui_timer_kept_while_restarted") {
            val o = RtOps.startSkipUi(H.empty, H.n(0), 30_000, "", H.ids("s1"))
            val r = RtOps.restart(RtOps.tick(o.snap, H.n(30_000)).snap, H.n(31_000), "s1")
            T.eq(phaseOf(r.snap, "s1"), TimerPhase.RUNNING, "restarted, kept")
        }
        T.case("ops.hidden_until_his_next_change") {
            val s = H.running(60_000, 90_000)
            val h = RtOps.hide(s, H.n(1_000), "t1")
            T.eq(h.ok, true, "hide ok"); T.eq(h.snap.side.hidden, setOf("t1"), "hidden")
            val other = RtOps.pause(h.snap, H.n(2_000), "t2")
            T.eq(other.snap.side.hidden, setOf("t1"), "a change to another timer keeps it hidden")
            val bad = RtOps.resume(other.snap, H.n(3_000), "t1")       // refused: t1 is running
            T.eq(bad.result.refusal, Refusal.WRONG_PHASE, "refused")
            T.eq(bad.snap.side.hidden, setOf("t1"), "a refused action keeps it hidden")
            val p = RtOps.pause(bad.snap, H.n(4_000), "t1")
            T.eq(p.snap.side.hidden, emptySet<String>(), "the user's change un-hides")
            T.eq(RtOps.hide(p.snap, H.n(5_000), "nope").result.refusal, Refusal.WRONG_PHASE, "unknown id")
        }
        T.case("ops.timer_sounds") {
            val s = H.running(60_000)
            val d = RtOps.setTimerSound(s, H.n(1), null, TimerSound("builtin:chime", 55, false))
            T.eq(d.snap.side.soundOf("t1"), TimerSound("builtin:chime", 55, false), "defaults apply")
            val own = RtOps.setTimerSound(d.snap, H.n(2), "t1", TimerSound("content://x", 120, true))
            T.eq(own.snap.side.soundOf("t1"), TimerSound("content://x", 100, true), "own, clamped")
            T.eq(RtOps.setTimerSound(own.snap, H.n(3), "zzz", TimerSound()).result.refusal, Refusal.NOT_FOUND, "unknown id")
            val del = RtOps.delete(own.snap, H.n(4), "t1")
            T.eq(del.snap.side.sounds.isEmpty(), true, "dropped with the timer")
            T.eq(del.snap.side.defaults, TimerSound("builtin:chime", 55, false), "defaults stay")
        }
        T.case("ops.dismiss_all_ringing") {
            val s = RtOps.tick(H.running(10_000, 20_000, 90_000), H.n(25_000)).snap
            val o = RtOps.dismissAllRinging(s, H.n(26_000))
            T.eq(o.ok, true, "ok")
            T.eq(listOf("t1", "t2", "t3").map { phaseOf(o.snap, it) }, listOf(TimerPhase.IDLE, TimerPhase.IDLE, TimerPhase.RUNNING), "phases")
            T.eq(RtOps.dismissAllRinging(o.snap, H.n(27_000)).result.refusal, Refusal.NOT_FOUND, "none ringing")
        }
        T.case("ops.rename_and_edit_tick_first") {
            val s = H.running(10_000)
            val o = RtOps.rename(s, H.n(10_500), "t1", "Rice")
            T.eq(done(o).map { it.id }, listOf("t1"), "tick event kept")
            T.eq(o.snap.state.timer("t1")?.name, "Rice", "renamed")
            val e = RtOps.edit(o.snap, H.n(11_000), "t1", 120_000, "Rice", 3)
            T.eq(e.result.refusal, Refusal.WRONG_PHASE, "edit needs IDLE")
            val e2 = RtOps.edit(RtOps.reset(o.snap, H.n(11_000), "t1").snap, H.n(11_000), "t1", 120_000, "Rice", 3)
            T.eq(e2.ok, true, "edit idle")
            T.eq(e2.snap.state.timer("t1")?.repeatTotal, 3, "rounds")
        }
        T.case("ops.presets_and_cities") {
            val a = RtOps.addPreset(H.empty, H.n(0), 420_000, "Tea", H.ids("pt"))
            T.eq(a.ok, true, "add")
            T.eq(a.snap.state.presets.last().id, "pt", "appended")
            T.eq(RtOps.addPreset(a.snap, H.n(0), 420_000, "Tea").result.refusal, Refusal.DUPLICATE, "duplicate")
            val m = RtOps.movePreset(a.snap, H.n(0), "pt", 0)
            T.eq(m.snap.state.presets.first().id, "pt", "moved")
            T.eq(RtOps.movePreset(a.snap, H.n(0), "pt", 99).result.refusal, Refusal.BAD_INDEX, "bad index")
            val c = RtOps.setCities(H.empty, H.n(0), listOf("tz:Asia/Taipei", "tz:Asia/Taipei", " bad", "c:portland"))
            T.eq(c.snap.state.cities, listOf("tz:Asia/Taipei", "c:portland"), "sanitized")
            T.eq(RtOps.addCity(c.snap, H.n(0), "c:portland").result.refusal, Refusal.DUPLICATE, "dup city")
            T.eq(RtOps.moveCity(c.snap, H.n(0), "c:portland", 0).snap.state.cities.first(), "c:portland", "move city")
            T.eq(RtOps.removeCity(c.snap, H.n(0), "tz:Asia/Taipei").snap.state.cities, listOf("c:portland"), "remove")
        }
        T.case("ops.stopwatch") {
            var s = RtOps.swStart(H.empty, H.n(1_000)).snap
            s = RtOps.swLap(s, H.n(11_000)).snap
            s = RtOps.hideStopwatch(s, H.n(12_000)).snap
            T.eq(s.side.swHidden, true, "hidden")
            val p = RtOps.swPause(s, H.n(21_000))
            T.eq(p.snap.side.swHidden, false, "the user's change shows it again")
            T.eq(p.snap.state.stopwatch.accumulatedMs, 20_000L, "paused total")
            T.eq(RtOps.swLap(p.snap, H.n(22_000)).result.refusal, Refusal.WRONG_PHASE, "lap while paused")
            T.eq(RtOps.swReset(p.snap, H.n(23_000)).snap.state.stopwatch.phase, StopwatchPhase.IDLE, "reset")
        }
        T.case("ops.auto_repeat_rounds_beep_not_ring") {
            val s = RtOps.startTimer(H.empty, H.n(0), 10_000, "Interval", 3, null, true, H.ids("r1")).snap
            val o = RtOps.tick(s, H.n(10_000))
            val e = done(o).single()
            T.eq(e.final, false, "round end")
            T.eq(RingPlan.events(o.events, false, false).beep, true, "beep")
            T.eq(phaseOf(o.snap, "r1"), TimerPhase.RUNNING, "next round runs")
            val last = RtOps.tick(o.snap, H.n(30_000))
            T.eq(done(last).single().final, true, "last round rings")
        }
        T.case("ops.repeat_last") {
            T.eq(RtOps.repeatLast(H.empty, H.n(0)).result.refusal, Refusal.NOTHING_TO_REPEAT, "nothing yet")
            val s = RtOps.dismiss(RtOps.tick(H.running(10_000), H.n(10_000)).snap, H.n(11_000), "t1").snap
            val r = RtOps.repeatLast(s, H.n(12_000))
            T.eq(r.result.timerId, "t1", "same timer reused")
            T.eq(phaseOf(r.snap, "t1"), TimerPhase.RUNNING, "running")
        }
        T.case("ops.refresh_does_not_resync_same_boot_wall") {
            val s = H.running(60_000)
            val r = RtOps.refresh(s, H.n(1_000, wallShift = 1))      // 1 ms jitter between the two clock reads
            T.check(r.snap == s) { "refresh changed an untouched state: ${r.snap.state.timers}" }
            val t = RtOps.tick(s, H.n(1_000, wallShift = 1))
            T.check(t.snap != s) { "a full tick re-syncs the wall reading" }
            T.eq(t.snap.state.timer("t1")?.anchor?.elapsedMs, 0L, "elapsed reading kept")
        }
        T.case("ops.other_boot_anchor_rebased_by_every_op") {
            val s = H.running(60_000)
            val after = Now(2_000, H.WALL0 + 30_000, 2)            // rebooted; 30 s since the start by the wall clock
            val o = RtOps.pause(s, after, "t1")
            T.eq(o.ok, true, "pause ok")
            T.eq(o.snap.state.timer("t1")?.remainingMs, 30_000L, "30 s left after the reboot")
            val r = RtOps.refresh(s, after)
            T.eq(r.snap.state.timer("t1")?.anchor?.bootId, 2, "refresh rebased the other-boot anchor")
        }
        T.case("ops.restore_replace_keeps_running") {
            val s = H.running(60_000)
            val sec = ClocksCodec.backupOf(RtOps.startTimer(H.empty, H.n(0), 30_000, "B", 1, null, false, H.ids("b1")).snap.state)
            val o = RtOps.restore(s, H.n(1_000), sec, RestoreMode.REPLACE)
            T.eq(phaseOf(o.snap, "t1"), TimerPhase.RUNNING, "running kept")
            T.eq(phaseOf(o.snap, "b1"), TimerPhase.IDLE, "backup timer idle")
            T.eq(o.warnings, emptyList<String>(), "warnings")
            val bad = RtOps.restore(s, H.n(1_000), MiniJson.obj(), RestoreMode.MERGE)
            T.check(bad.snap.state.timers.size == 1) { "merge of empty section changed timers" }
        }
    }
}

/** Random facade sequences: the runtime invariants hold after EVERY operation and the file round-trips.
 *  F1/D-T3b oracle: every operation runs with a random ring context (an alarm that starts / stops at random, a
 *  ringMinutes per sequence, a simulated process restart now and then), and an independent reference model of the
 *  D-T3b bookkeeping (firstSeen per boot + process, quietEnd per boot, heard) is kept next to the runtime:
 *   - the persisted side marks equal the model's (seen / heard / alarmOn / quiet);
 *   - a timer still RINGING after the op is before its model deadline; a timer the runtime missed is at / past it;
 *   - model-free bounds: missed => overtime >= 5 min; missed while an alarm rings => overtime >= the cap;
 *     still RINGING => overtime < cap + 5 min (a ring never starts after the cap);
 *   - missedUnheard = the missed ids the model never heard; RingPlan.missedAlert = its first, none while an alarm rings;
 *   - wakeAt (with the ring context) is armed iff something runs / rings, never in the past, never after a deadline. */
object OpsFuzz {
    class Result(val sequences: Int, val ops: Int, val failures: Int, val rings: Int, val timeouts: Int, val skipDeleted: Int,
                 val samples: List<String>, val alarmEdges: Int = 0, val unheard: Int = 0, val capMisses: Int = 0, val restarts: Int = 0)

    /** The reference model of D-T3b's side marks (independent of RtOps.finish / RingPlan.timing). F9: internal (was
     *  private) so OpsFuzzEdges reuses it with [invariant] / [ringOracle]; this run's sequences are unchanged. */
    internal class Model {
        val seen = HashMap<String, com.lulabs.wakelu.clocks.rt.RtMark>()
        val heard = HashSet<String>()
        var alarmOn = false
        var quiet: com.lulabs.wakelu.clocks.rt.RtMark? = null
    }

    fun run(n: Int): Result {
        val r = java.util.Random(20261109)
        var ops = 0; var fails = 0; var rings = 0; var timeouts = 0; var skipDel = 0
        var edges = 0; var unheardN = 0; var capN = 0; var restarts = 0
        val samples = ArrayList<String>()
        val to = TimerEngine.DEFAULT_RING_TIMEOUT_MS
        for (seq in 0 until n) {
            var s: RtSnap = H.empty
            var e = 0L
            var boot = 1
            var wallShift = 0L
            var alarm = false
            var procStart = 0L
            val ringMinutes = intArrayOf(1, 10, 10, 30, 60)[r.nextInt(5)]
            val m = Model()
            val log = ArrayList<String>()
            fun now() = H.n(e, boot, wallShift)
            for (k in 0 until 40) {
                e += when (r.nextInt(5)) { 0 -> 0L; 1 -> r.nextInt(2_000).toLong(); 2 -> r.nextInt(60_000).toLong(); 3 -> r.nextInt(400_000).toLong(); else -> 1_000L }
                if (r.nextInt(40) == 0) { boot++; e = r.nextInt(5_000).toLong(); procStart = e; alarm = false }   // reboot: elapsed restarts
                if (r.nextInt(60) == 0) wallShift += (r.nextInt(7_200_001) - 3_600_000).toLong()  // clock change
                if (r.nextInt(30) == 0) e += 1_800_000L + r.nextInt(3_600_000)                    // 30-90 min gap: the cap
                if (r.nextInt(8) == 0) { alarm = !alarm; edges++ }                                  // an alarm starts / stops
                if (r.nextInt(50) == 0) { procStart = e; restarts++ }                               // process restart
                val rc = RingCtx(alarm, ringMinutes, procStart)
                val ids = s.state.timers.map { it.id }
                val id = if (ids.isEmpty() || r.nextInt(8) == 0) "x${r.nextInt(3)}" else ids[r.nextInt(ids.size)]
                val nw = now()
                val skipBefore = s.side.skipUiDelete
                val op = r.nextInt(22)
                val si = s.withRing(rc)
                val o: RtOutcome = when (op) {
                    0, 1 -> RtOps.startTimer(si, nw, (1 + r.nextInt(600)) * 1000L, "", if (r.nextInt(4) == 0) 2 + r.nextInt(3) else 1, null, r.nextInt(5) != 0)
                    2 -> RtOps.startSkipUi(si, nw, (1 + r.nextInt(300)) * 1000L, "")
                    3 -> RtOps.pause(si, nw, id); 4 -> RtOps.resume(si, nw, id); 5 -> RtOps.reset(si, nw, id)
                    6 -> RtOps.delete(si, nw, id); 7 -> RtOps.addMinute(si, nw, id); 8 -> RtOps.dismiss(si, nw, id)
                    9 -> RtOps.restart(si, nw, id); 10 -> RtOps.rename(si, nw, id, "n${r.nextInt(9)}")
                    11 -> RtOps.dismissAllRinging(si, nw); 12 -> RtOps.repeatLast(si, nw)
                    13 -> RtOps.setTimerSound(si, nw, if (r.nextBoolean()) null else id, TimerSound("builtin:chime", r.nextInt(130), r.nextBoolean()))
                    14 -> RtOps.hide(si, nw, id); 15 -> RtOps.swStart(si, nw); 16 -> RtOps.swLap(si, nw); 17 -> RtOps.hideStopwatch(si, nw)
                    18 -> RtOps.swPause(si, nw); 19 -> RtOps.swReset(si, nw)
                    else -> RtOps.tick(si, nw)
                }
                ops++
                log += "op$op@$e/b$boot alarm=$alarm rm=$ringMinutes ps=$procStart -> ${o.result}"
                rings += o.events.count { it is TimerEvent.Done && it.final }
                timeouts += o.missed.size
                unheardN += o.missedUnheard.size
                if (alarm) capN += o.missed.size
                skipDel += skipBefore.count { it !in o.snap.side.skipUiDelete && o.snap.state.timer(it) == null }
                val bad = invariant(o) ?: ringOracle(o, nw, rc, m, to)
                if (bad != null) {
                    fails++
                    if (samples.size < 10) samples += "seq $seq step $k: $bad | ${log.takeLast(4)}"
                    break
                }
                s = o.snap
            }
        }
        return Result(n, ops, fails, rings, timeouts, skipDel, samples, edges, unheardN, capN, restarts)
    }

    internal fun invariant(o: RtOutcome): String? {
        val st = o.snap.state; val sd = o.snap.side
        val ids = st.timers.map { it.id }.toSet()
        if (!ids.containsAll(sd.sounds.keys)) return "sounds not pruned"
        if (!ids.containsAll(sd.skipUiDelete)) return "skip not pruned"
        for (h in sd.hidden) { val p = st.timer(h)?.phase; if (p != TimerPhase.RUNNING && p != TimerPhase.PAUSED) return "hidden $h is $p" }
        for (t in st.timers) {
            if (t.id in sd.skipUiDelete && t.phase == TimerPhase.IDLE) return "skip-ui ${t.id} idle"
        }
        if (sd.swHidden && st.stopwatch.phase == StopwatchPhase.IDLE) return "swHidden with idle stopwatch"
        val ringingIds = st.timers.filter { it.phase == TimerPhase.RINGING }.map { it.id }.toSet()
        if (!ringingIds.containsAll(sd.seen.keys) || !ringingIds.containsAll(sd.heard)) return "D-T3b marks not pruned"
        if (ringingIds.isEmpty() && (sd.alarmOn || sd.quiet != null)) return "alarm marks kept with nothing ringing"
        val d = RtDoc.decode(RtDoc.encodeText(st, sd))
        if (d.corrupt || d.warnings.isNotEmpty() || d.state != st || d.side != sd) return "round trip: ${d.warnings.take(3)}"
        return null
    }

    /** D-T3b against the reference model (updated here for this commit, then compared). */
    internal fun ringOracle(o: RtOutcome, now: Now, rc: RingCtx, m: Model, to: Long): String? {
        val st = o.snap.state; val sd = o.snap.side
        val capMs = (rc.ringMinutes + 30) * 60_000L
        fun ok(mk: com.lulabs.wakelu.clocks.rt.RtMark?, needProc: Boolean) =
            mk != null && mk.bootId == now.bootId && mk.elapsedMs <= now.elapsedMs && (!needProc || mk.elapsedMs >= rc.procStartElapsed)
        // what the ring rules saw ringing in this commit = still ringing + what they missed
        val still = st.timers.filter { TimerEngine.current(it, now).phase == TimerPhase.RINGING }
        val all = still + o.missed
        if (all.isNotEmpty()) {
            if (rc.alarmRinging) m.alarmOn = true
            else if (m.alarmOn) { m.alarmOn = false; m.quiet = com.lulabs.wakelu.clocks.rt.RtMark(now.elapsedMs, now.bootId) }
            for (t in all) if (!ok(m.seen[t.id], true)) m.seen[t.id] = com.lulabs.wakelu.clocks.rt.RtMark(now.elapsedMs, now.bootId)
        }
        fun deadline(t: com.lulabs.wakelu.clocks.timer.TimerItem): Long {
            val over = TimerEngine.overtime(t, now)
            val due = now.elapsedMs - over
            val cap = due + capMs
            val q = m.quiet?.takeIf { ok(it, false) }?.elapsedMs ?: Long.MIN_VALUE
            val from = maxOf(due, m.seen[t.id]!!.elapsedMs, q)
            return if (from >= cap) now.elapsedMs else if (rc.alarmRinging) cap else from + to
        }
        for (t in o.missed) {
            val over = TimerEngine.overtime(t, now)
            if (over < to) return "missed ${t.id} after only $over ms"
            if (rc.alarmRinging && over < capMs) return "missed ${t.id} while an alarm rings before the cap ($over < $capMs)"
            if (now.elapsedMs < deadline(t)) return "missed ${t.id} before its deadline ${deadline(t)} (now ${now.elapsedMs})"
        }
        for (t in still) {
            val over = TimerEngine.overtime(t, now)
            if (over >= capMs + to) return "still ringing ${t.id} past cap + 5 min ($over)"
            if (now.elapsedMs >= deadline(t)) return "still ringing ${t.id} at / past its deadline ${deadline(t)}"
        }
        val unheard = o.missed.map { it.id }.filter { it !in m.heard }.toSet()
        if (o.missedUnheard != unheard) return "missedUnheard ${o.missedUnheard} != model $unheard"
        val alert = RingPlan.missedAlert(o.missed.map { it.id }, o.missedUnheard, rc.alarmRinging)
        if (rc.alarmRinging && alert != null) return "missed alert while an alarm rings"
        if (!rc.alarmRinging && alert != o.missed.map { it.id }.firstOrNull { it in unheard }) return "missed alert $alert"
        if (!rc.alarmRinging) m.heard += still.map { it.id }
        // prune the model like the runtime: marks only for RINGING timers, alarm marks only while one rings
        val live = still.map { it.id }.toSet()
        m.seen.keys.retainAll(live); m.heard.retainAll(live)
        if (live.isEmpty()) { m.alarmOn = false; m.quiet = null }
        if (sd.seen != m.seen) return "seen ${sd.seen} != model ${m.seen}"
        if (sd.heard != m.heard) return "heard ${sd.heard} != model ${m.heard}"
        if (sd.alarmOn != m.alarmOn) return "alarmOn ${sd.alarmOn} != model ${m.alarmOn}"
        if (sd.quiet != m.quiet) return "quiet ${sd.quiet} != model ${m.quiet}"
        val w = RingPlan.wakeAt(o.snap, now, rc, to)
        val needs = st.timers.any { val c = TimerEngine.current(it, now); c.phase == TimerPhase.RUNNING || c.phase == TimerPhase.RINGING }
        if ((w != null) != needs) return "wakeAt=$w needs=$needs"
        if (w != null && w < now.elapsedMs) return "wakeAt in the past"
        for (t in still) if (w != null && w > deadline(t)) return "wakeAt $w after ${t.id}'s deadline ${deadline(t)}"
        return null
    }
}
