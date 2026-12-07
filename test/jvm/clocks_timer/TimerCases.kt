package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Due
import com.lulabs.wakelu.clocks.timer.LastTimer
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.Step
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEngine.MAX_MS
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.test.clocks.timer.F.MIN
import com.lulabs.wakelu.test.clocks.timer.F.S
import com.lulabs.wakelu.test.clocks.timer.F.W0

/* Timer transitions (table cases). Times: elapsed ms in boot 1 unless stated; wall = W0 + elapsed. */
object TimerCases {
    private val EMPTY = ClocksState(presets = emptyList())
    private fun n(e: Long, b: Int = 1, ws: Long = 0L) = F.now(e, b, ws)
    private fun one(s: Step): TimerItem = s.state.timers.single()
    private fun done(s: Step): TimerEvent.Done? = s.events.singleOrNull() as? TimerEvent.Done

    fun run() {
        basics()
        validation()
        phases()
        plusMinute()
        renameEdit()
        repeatLast()
        implicitTick()
        autoRepeat()
        lastFinishedOrder()
        nextDue()
        reboots()
    }

    private fun basics() {
        val id = F.ids()
        val a = TimerEngine.add(EMPTY, 5 * MIN, "Tea", n(10_000), newId = id)
        T.eq("t.add.ok", a.ok, true)
        T.eq("t.add.id", a.timerId, "t-0")
        val t = one(a)
        T.eq("t.add.phase", t.phase, TimerPhase.RUNNING)
        T.eq("t.add.name", t.name, "Tea")
        T.eq("t.add.anchor", t.anchor, Anchor.of(n(10_000)))
        T.eq("t.add.created", t.createdWall, W0 + 10_000)
        T.eq("t.add.round", t.round to t.repeatTotal, 1 to 1)
        T.eq("t.remaining.start", TimerEngine.remaining(t, n(10_000)), 300_000L)
        T.eq("t.remaining.1s", TimerEngine.remaining(t, n(11_000)), 299_000L)
        T.eq("t.remaining.1ms-left", TimerEngine.remaining(t, n(309_999)), 1L)
        T.eq("t.remaining.at-due", TimerEngine.remaining(t, n(310_000)), 0L)
        T.eq("t.current.at-due-ringing", TimerEngine.current(t, n(310_000)).phase, TimerPhase.RINGING)
        T.eq("t.current.before-due", TimerEngine.current(t, n(309_999)), t)
        T.eq("t.progress.half", TimerEngine.progress(t, n(160_000)), 0.5)
        T.eq("t.dueAtElapsed", TimerEngine.dueAtElapsed(t), 310_000L)
        T.eq("t.dueAtWall.anchor", TimerEngine.dueAtWall(t), W0 + 310_000)
        T.eq("t.dueAtWall.now-after-jump", TimerEngine.dueAtWall(t, n(20_000, ws = 3_600_000)), W0 + 310_000 + 3_600_000)
        val s0 = a.state
        val k1 = TimerEngine.tick(s0, n(309_999))
        T.check("t.tick.before-due.same-instance", k1.state === s0 && k1.events.isEmpty())
        val k2 = TimerEngine.tick(s0, n(310_000))
        T.eq("t.tick.due.event", k2.events, listOf<TimerEvent>(TimerEvent.Done("t-0", 1, true, 1, 310_000, W0 + 310_000)))
        val r = one(k2)
        T.eq("t.tick.due.ringing", r.phase to r.remainingMs, TimerPhase.RINGING to 0L)
        T.eq("t.tick.due.since-wall", r.ringingSinceWall, W0 + 310_000)
        T.eq("t.tick.due.last", k2.state.lastFinished, LastTimer(300_000, "Tea", 1, "t-0"))
        T.check("t.tick.no-duplicate", TimerEngine.tick(k2.state, n(310_500)).events.isEmpty())
        T.eq("t.overtime", TimerEngine.overtime(r, n(315_000)), 5_000L)
        T.eq("t.overtime.unticked", TimerEngine.overtime(t, n(315_000)), 5_000L)
        T.eq("t.progress.ringing", TimerEngine.progress(r, n(315_000)), 0.0)
        T.eq("t.ringTimedOut.before", TimerEngine.ringTimedOut(r, n(609_999)), false)
        T.eq("t.ringTimedOut.at", TimerEngine.ringTimedOut(r, n(610_000)), true)
        T.eq("t.ringTimedOut.custom", TimerEngine.ringTimedOut(r, n(320_000), 10_000), true)
        T.eq("t.timedOut.list", TimerEngine.timedOut(k2.state, n(700_000)), listOf("t-0"))
        val d = TimerEngine.dismiss(k2.state, "t-0", n(320_000))
        val di = one(d)
        T.test("t.dismiss.idle") { di.phase == TimerPhase.IDLE && di.remainingMs == 300_000L && di.anchor == null && di.ringingSinceWall == 0L && di.round == 1 }
        T.eq("t.dismiss.again", TimerEngine.dismiss(d.state, "t-0", n(321_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.dismiss.keeps-last", d.state.lastFinished, LastTimer(300_000, "Tea", 1, "t-0"))
        T.eq("t.dueAtElapsed.idle-null", TimerEngine.dueAtElapsed(di), null)
        T.eq("t.find", TimerEngine.find(d.state, "t-0")?.id, "t-0")
        T.eq("t.state.timer", d.state.timer("nope"), null)
    }

    private fun validation() {
        val id = F.ids()
        fun add(len: Long, rep: Int = 1) = TimerEngine.add(EMPTY, len, "", n(0), repeatTotal = rep, newId = id)
        T.eq("t.add.len.999ms", add(999).refusal, Refusal.BAD_LENGTH)
        T.eq("t.add.len.0", add(0).refusal, Refusal.BAD_LENGTH)
        T.eq("t.add.len.negative", add(-1000).refusal, Refusal.BAD_LENGTH)
        T.eq("t.add.len.not-whole", add(1_500).refusal, Refusal.BAD_LENGTH)
        T.eq("t.add.len.over-max", add(MAX_MS + 1_000).refusal, Refusal.BAD_LENGTH)
        T.eq("t.add.len.max-ok", add(MAX_MS).ok, true)
        T.eq("t.add.len.1s-ok", add(1_000).ok, true)
        T.eq("t.add.repeat.21", add(S, 21).refusal, Refusal.BAD_REPEAT)
        T.eq("t.add.repeat.-1", add(S, -1).refusal, Refusal.BAD_REPEAT)
        T.eq("t.add.repeat.0-ok", add(S, 0).ok, true)
        T.eq("t.add.repeat.20-ok", add(S, 20).ok, true)
        var s = EMPTY
        for (k in 0 until 20) s = TimerEngine.add(s, S, "n$k", n(0), newId = id).state
        val full = TimerEngine.add(s, S, "x", n(0), newId = id)
        T.eq("t.add.too-many", full.refusal to full.state.timers.size, Refusal.TOO_MANY to 20)
        val idle = TimerEngine.add(EMPTY, 90 * S, "", n(0), start = false, newId = id)
        T.test("t.add.idle") { one(idle).phase == TimerPhase.IDLE && one(idle).anchor == null && one(idle).remainingMs == 90_000L }
        T.eq("t.add.idle.no-due", TimerEngine.nextDue(idle.state, n(0)), null)
        T.eq("t.add.bad-id", TimerEngine.add(EMPTY, S, "", n(0)) { "" }.refusal, Refusal.BAD_ID)
        val withOne = TimerEngine.add(EMPTY, S, "", n(0)) { "same" }.state
        T.eq("t.add.dup-id", TimerEngine.add(withOne, S, "", n(0)) { "same" }.refusal, Refusal.BAD_ID)
        T.eq("t.add.name.clean", one(TimerEngine.add(EMPTY, S, "  Pasta\nnight  ", n(0), newId = id)).name, "Pasta night")
        T.eq("t.add.name.bidi-dropped", one(TimerEngine.add(EMPTY, S, "a\u202Eb", n(0), newId = id)).name, "ab")
        T.eq("t.add.name.cut-40", one(TimerEngine.add(EMPTY, S, "x".repeat(41), n(0), newId = id)).name.length, 40)
        T.eq("t.add.name.cut-surrogate", one(TimerEngine.add(EMPTY, S, "x".repeat(39) + "\uD83C\uDF5D", n(0), newId = id)).name, "x".repeat(39))
        T.eq("t.add.preset.kept", one(TimerEngine.add(EMPTY, S, "", n(0), presetId = "default-5m", newId = id)).presetId, "default-5m")
        T.eq("t.add.preset.bad-dropped", one(TimerEngine.add(EMPTY, S, "", n(0), presetId = " x", newId = id)).presetId, null)
        T.eq("t.add.uuid-default", TimerEngine.idOk(one(TimerEngine.add(EMPTY, S, "", n(0))).id), true)
    }

    private fun phases() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 60 * S, "", n(1_000), start = false, newId = id).state
        T.eq("t.start.unknown", TimerEngine.start(s, "nope", n(2_000)).refusal, Refusal.NOT_FOUND)
        val st = TimerEngine.start(s, "t-0", n(2_000))
        T.test("t.start.running") { one(st).phase == TimerPhase.RUNNING && one(st).anchor == Anchor.of(n(2_000)) && one(st).remainingMs == 60_000L }
        T.eq("t.start.twice", TimerEngine.start(st.state, "t-0", n(3_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.resume.running", TimerEngine.resume(st.state, "t-0", n(3_000)).refusal, Refusal.WRONG_PHASE)
        val p = TimerEngine.pause(st.state, "t-0", n(12_000))
        T.test("t.pause.frozen") { one(p).phase == TimerPhase.PAUSED && one(p).remainingMs == 50_000L && one(p).anchor == null }
        T.eq("t.pause.remaining-later", TimerEngine.remaining(one(p), n(99_000)), 50_000L)
        T.eq("t.pause.no-due", TimerEngine.nextDue(p.state, n(99_000)), null)
        T.eq("t.pause.twice", TimerEngine.pause(p.state, "t-0", n(13_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.pause.idle", TimerEngine.pause(s, "t-0", n(13_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.start.paused", TimerEngine.start(p.state, "t-0", n(13_000)).refusal, Refusal.WRONG_PHASE)
        val r = TimerEngine.resume(p.state, "t-0", n(100_000))
        T.eq("t.resume.continues", TimerEngine.remaining(one(r), n(110_000)), 40_000L)
        T.eq("t.resume.due", TimerEngine.nextDue(r.state, n(110_000)), Due("t-0", 40_000, 150_000, W0 + 150_000))
        val rs = TimerEngine.reset(r.state, "t-0", n(120_000))
        T.test("t.reset.running") { one(rs).phase == TimerPhase.IDLE && one(rs).remainingMs == 60_000L && one(rs).anchor == null }
        T.eq("t.reset.paused", one(TimerEngine.reset(p.state, "t-0", n(13_000))).phase, TimerPhase.IDLE)
        val ring = TimerEngine.tick(st.state, n(62_000)).state
        T.eq("t.reset.ringing", one(TimerEngine.reset(ring, "t-0", n(63_000))).phase, TimerPhase.IDLE)
        val ri = TimerEngine.reset(s, "t-0", n(13_000))
        T.test("t.reset.idle-ok") { ri.ok && ri.state == s }
        val rr = TimerEngine.restart(ring, "t-0", n(70_000))
        T.test("t.restart.ringing") { one(rr).phase == TimerPhase.RUNNING && one(rr).remainingMs == 60_000L && one(rr).anchor == Anchor.of(n(70_000)) && one(rr).ringingSinceWall == 0L }
        T.eq("t.restart.idle", one(TimerEngine.restart(s, "t-0", n(70_000))).phase, TimerPhase.RUNNING)
        T.eq("t.restart.paused", TimerEngine.restart(p.state, "t-0", n(70_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.restart.running", TimerEngine.restart(st.state, "t-0", n(3_000)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.dismiss.running", TimerEngine.dismiss(st.state, "t-0", n(3_000)).refusal, Refusal.WRONG_PHASE)
        val del = TimerEngine.delete(st.state, "t-0", n(3_000))
        T.test("t.delete") { del.ok && del.state.timers.isEmpty() && del.timerId == "t-0" }
        T.eq("t.delete.unknown", TimerEngine.delete(st.state, "x", n(3_000)).refusal, Refusal.NOT_FOUND)
        T.eq("t.delete.ringing", TimerEngine.delete(ring, "t-0", n(63_000)).state.timers.size, 0)
    }

    private fun plusMinute() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 30 * S, "", n(0), newId = id).state
        val r = TimerEngine.addMinute(s, "t-0", n(10_000))
        T.test("t.plus.running") { TimerEngine.remaining(one(r), n(10_000)) == 80_000L && one(r).roundMs == 90_000L && one(r).anchor == Anchor.of(n(10_000)) }
        T.eq("t.plus.running.due", TimerEngine.nextDue(r.state, n(10_000))?.atElapsedMs, 90_000L)
        val p = TimerEngine.pause(s, "t-0", n(5_000)).state
        val pp = TimerEngine.addMinute(p, "t-0", n(6_000))
        T.test("t.plus.paused") { one(pp).phase == TimerPhase.PAUSED && one(pp).remainingMs == 85_000L && one(pp).roundMs == 90_000L }
        val ring = TimerEngine.tick(s, n(31_000)).state
        val rp = TimerEngine.addMinute(ring, "t-0", n(40_000))
        T.test("t.plus.ringing") { one(rp).phase == TimerPhase.RUNNING && one(rp).remainingMs == 60_000L && one(rp).roundMs == 60_000L && one(rp).anchor == Anchor.of(n(40_000)) && one(rp).ringingSinceWall == 0L && one(rp).round == 1 }
        T.eq("t.plus.ringing.due", TimerEngine.nextDue(rp.state, n(40_000))?.inMs, 60_000L)
        val idle = TimerEngine.add(EMPTY, 30 * S, "", n(0), start = false, newId = id).state
        T.eq("t.plus.idle", TimerEngine.addMinute(idle, "t-1", n(1)).refusal, Refusal.WRONG_PHASE)
        T.eq("t.plus.unknown", TimerEngine.addMinute(idle, "zz", n(1)).refusal, Refusal.NOT_FOUND)
        val big = TimerEngine.add(EMPTY, MAX_MS, "", n(0), newId = id).state
        T.eq("t.plus.at-max", TimerEngine.addMinute(big, "t-2", n(0)).refusal, Refusal.AT_MAX)
        val capped = TimerEngine.addMinute(big, "t-2", n(30_000))
        T.test("t.plus.capped") { capped.ok && TimerEngine.remaining(one(capped), n(30_000)) == MAX_MS && one(capped).roundMs == MAX_MS }
        val bp = TimerEngine.pause(big, "t-2", n(0)).state
        T.eq("t.plus.paused-at-max", TimerEngine.addMinute(bp, "t-2", n(1)).refusal, Refusal.AT_MAX)
        // +1 min during round 2 of 3: the next round is the normal length again
        val rep = TimerEngine.add(EMPTY, 10 * S, "", n(0), repeatTotal = 3, newId = id).state
        val r2 = TimerEngine.addMinute(rep, "t-3", n(12_000))
        T.test("t.plus.round2") { one(r2).round == 2 && TimerEngine.remaining(one(r2), n(12_000)) == 68_000L && r2.events.size == 1 }
        val after = TimerEngine.tick(r2.state, n(80_000))
        T.test("t.plus.round2.then-round3") { (done(after)?.round == 2) && one(after).round == 3 && TimerEngine.remaining(one(after), n(80_000)) == 10_000L && one(after).roundMs == 10_000L }
    }

    private fun renameEdit() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 30 * S, "a", n(0), newId = id).state
        val r = TimerEngine.rename(s, "t-0", "  Eggs  ")
        T.test("t.rename") { r.ok && one(r).name == "Eggs" && r.events.isEmpty() }
        T.eq("t.rename.unknown", TimerEngine.rename(s, "x", "y").refusal, Refusal.NOT_FOUND)
        T.eq("t.rename.running-ok", one(r).phase, TimerPhase.RUNNING)
        T.eq("t.edit.running", TimerEngine.edit(s, "t-0", 5 * S, "b", 1).refusal, Refusal.WRONG_PHASE)
        val idle = TimerEngine.add(EMPTY, 30 * S, "a", n(0), start = false, newId = id).state
        val e = TimerEngine.edit(idle, "t-1", 45 * S, " b ", 4)
        T.test("t.edit.idle") { one(e).lengthMs == 45_000L && one(e).remainingMs == 45_000L && one(e).roundMs == 45_000L && one(e).name == "b" && one(e).repeatTotal == 4 }
        T.eq("t.edit.bad-len", TimerEngine.edit(idle, "t-1", 45_500, "", 1).refusal, Refusal.BAD_LENGTH)
        T.eq("t.edit.bad-rep", TimerEngine.edit(idle, "t-1", 45_000, "", 99).refusal, Refusal.BAD_REPEAT)
        T.eq("t.edit.unknown", TimerEngine.edit(idle, "q", 45_000, "", 1).refusal, Refusal.NOT_FOUND)
    }

    private fun repeatLast() {
        val id = F.ids()
        T.eq("t.repeatLast.none", TimerEngine.repeatLast(EMPTY, n(0), id).refusal, Refusal.NOTHING_TO_REPEAT)
        val s = TimerEngine.add(EMPTY, 20 * S, "Tea", n(0), repeatTotal = 2, newId = id).state
        val rang = TimerEngine.tick(s, n(40_000)).state
        T.eq("t.repeatLast.remembered", rang.lastFinished, LastTimer(20_000, "Tea", 2, "t-0"))
        val dis = TimerEngine.dismiss(rang, "t-0", n(41_000)).state
        val rl = TimerEngine.repeatLast(dis, n(50_000), id)
        T.test("t.repeatLast.restarts-same") { rl.ok && rl.timerId == "t-0" && rl.state.timers.size == 1 && one(rl).phase == TimerPhase.RUNNING && one(rl).anchor == Anchor.of(n(50_000)) && one(rl).round == 1 }
        val rlr = TimerEngine.repeatLast(rang, n(50_000), id)
        T.test("t.repeatLast.ringing-restarts") { rlr.timerId == "t-0" && one(rlr).phase == TimerPhase.RUNNING }
        val gone = TimerEngine.delete(rang, "t-0", n(41_000)).state
        val rn = TimerEngine.repeatLast(gone, n(50_000), id)
        T.test("t.repeatLast.adds-new") { rn.ok && rn.timerId == "t-1" && one(rn).name == "Tea" && one(rn).lengthMs == 20_000L && one(rn).repeatTotal == 2 && one(rn).phase == TimerPhase.RUNNING }
        val running = rl.state
        val again = TimerEngine.repeatLast(running, n(51_000), id)
        T.test("t.repeatLast.while-running-adds") { again.ok && again.state.timers.size == 2 && again.timerId == "t-2" }
        var full = dis
        for (k in 0 until 19) full = TimerEngine.add(full, S, "", n(41_000), start = false, newId = id).state
        val fr = TimerEngine.repeatLast(TimerEngine.start(full, "t-0", n(41_500)).state, n(42_000), id)
        T.eq("t.repeatLast.full", fr.refusal, Refusal.TOO_MANY)
    }

    private fun implicitTick() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 10 * S, "", n(0), newId = id).state
        val p = TimerEngine.pause(s, "t-0", n(10_000))
        T.test("t.implicit.pause-at-due") { p.refusal == Refusal.WRONG_PHASE && one(p).phase == TimerPhase.RINGING && done(p)?.final == true }
        val p1 = TimerEngine.pause(s, "t-0", n(9_999))
        T.test("t.implicit.pause-1ms-before") { p1.ok && one(p1).remainingMs == 1L && p1.events.isEmpty() }
        val a = TimerEngine.add(s, 5 * S, "b", n(10_500), newId = id)
        T.test("t.implicit.add-carries-event") { a.ok && a.events.size == 1 && done(a)?.id == "t-0" && a.state.timers[0].phase == TimerPhase.RINGING }
        val nf = TimerEngine.start(s, "zz", n(10_000))
        T.test("t.implicit.refused-still-ticked") { nf.refusal == Refusal.NOT_FOUND && nf.events.size == 1 && one(nf).phase == TimerPhase.RINGING }
        val d = TimerEngine.delete(s, "t-0", n(10_000))
        T.test("t.implicit.delete-at-due-reports") { d.ok && d.events.size == 1 && d.state.timers.isEmpty() && d.state.lastFinished?.timerId == "t-0" }
    }

    private fun autoRepeat() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 10 * S, "Run", n(0), repeatTotal = 3, newId = id).state
        val k1 = TimerEngine.tick(s, n(10_000))
        T.test("t.rep.round1") { done(k1) == TimerEvent.Done("t-0", 1, false, 1, 10_000, W0 + 10_000) && one(k1).round == 2 && one(k1).phase == TimerPhase.RUNNING }
        T.eq("t.rep.round2.remaining", TimerEngine.remaining(one(k1), n(10_000)), 10_000L)
        val k2 = TimerEngine.tick(k1.state, n(25_000))
        T.test("t.rep.round2") { done(k2)?.round == 2 && done(k2)?.final == false && one(k2).round == 3 && TimerEngine.remaining(one(k2), n(25_000)) == 5_000L }
        val k3 = TimerEngine.tick(k2.state, n(30_000))
        T.test("t.rep.round3.final") { done(k3)?.round == 3 && done(k3)?.final == true && one(k3).phase == TimerPhase.RINGING && one(k3).round == 3 }
        T.eq("t.rep.final.last", k3.state.lastFinished, LastTimer(10_000, "Run", 3, "t-0"))
        val late = TimerEngine.tick(s, n(10_700))
        T.test("t.rep.no-drift") { TimerEngine.remaining(one(late), n(10_700)) == 9_300L && TimerEngine.nextDue(late.state, n(10_700))?.atElapsedMs == 20_000L }
        val cu = TimerEngine.tick(s, n(35_000))
        T.test("t.rep.catchup.final") { done(cu) == TimerEvent.Done("t-0", 3, true, 1, 30_000, W0 + 30_000) && done(cu)?.rounds == 3 && TimerEngine.overtime(one(cu), n(35_000)) == 5_000L }
        val cp = TimerEngine.tick(s, n(21_000))
        T.test("t.rep.catchup.partial") { done(cp)?.firstRound == 1 && done(cp)?.round == 2 && done(cp)?.final == false && one(cp).round == 3 && TimerEngine.remaining(one(cp), n(21_000)) == 9_000L }
        T.eq("t.rep.remaining-unticked", TimerEngine.remaining(one(TimerEngine.add(EMPTY, 10 * S, "", n(0), repeatTotal = 3, newId = id)), n(21_000)), 9_000L)
        T.eq("t.rep.current-unticked", TimerEngine.current(s.timers[0], n(21_000)).round, 3)
        val u = TimerEngine.add(EMPTY, 2 * S, "", n(0), repeatTotal = 0, newId = id).state
        val uk = TimerEngine.tick(u, n(7_000))
        T.test("t.rep.until-stopped") { done(uk)?.firstRound == 1 && done(uk)?.round == 3 && done(uk)?.final == false && one(uk).round == 4 && TimerEngine.remaining(one(uk), n(7_000)) == 1_000L }
        val day = TimerEngine.tick(TimerEngine.add(EMPTY, 10 * S, "", n(0), repeatTotal = 0, newId = id).state, n(F.DAY))
        T.test("t.rep.until-stopped.day") { done(day)?.round == 8_640 && one(day).round == 8_641 && TimerEngine.remaining(one(day), n(F.DAY)) == 10_000L && one(day).phase == TimerPhase.RUNNING }
        val pr = TimerEngine.pause(k1.state, "t-0", n(15_000))
        val rr = TimerEngine.resume(pr.state, "t-0", n(50_000))
        T.test("t.rep.pause-keeps-round") { one(pr).round == 2 && one(rr).round == 2 && TimerEngine.remaining(one(rr), n(50_000)) == 5_000L }
        T.eq("t.rep.reset-round1", one(TimerEngine.reset(k2.state, "t-0", n(26_000))).round, 1)
        T.eq("t.rep.repeating-flag", one(TimerEngine.add(EMPTY, S, "", n(0), repeatTotal = 0, newId = id)).repeating, true)
    }

    private fun lastFinishedOrder() {
        val id = F.ids()
        var s = TimerEngine.add(EMPTY, 10 * S, "A", n(0), newId = id).state
        s = TimerEngine.add(s, 10 * S, "B", n(0), newId = id).state
        val same = TimerEngine.tick(s, n(10_000))
        T.test("t.last.tie-later-in-list") { same.events.size == 2 && same.state.lastFinished?.timerId == "t-1" }
        var s2 = TimerEngine.add(EMPTY, 30 * S, "late", n(0), newId = id).state
        s2 = TimerEngine.add(s2, 10 * S, "early", n(0), newId = id).state
        val k = TimerEngine.tick(s2, n(40_000))
        T.test("t.last.latest-due-wins") { k.events.size == 2 && k.state.lastFinished?.name == "late" }
        T.test("t.last.events-list-order") { k.events.map { (it as TimerEvent.Done).id } == listOf("t-2", "t-3") }
        var s3 = TimerEngine.add(EMPTY, 10 * S, "rep", n(0), repeatTotal = 3, newId = id).state
        s3 = TimerEngine.tick(s3, n(10_000)).state
        T.eq("t.last.round-end-not-last", s3.lastFinished, null)
    }

    private fun nextDue() {
        val id = F.ids()
        T.eq("t.nextDue.empty", TimerEngine.nextDue(EMPTY, n(0)), null)
        var s = TimerEngine.add(EMPTY, 30 * S, "", n(0), newId = id).state
        s = TimerEngine.add(s, 20 * S, "", n(0), newId = id).state
        s = TimerEngine.add(s, 20 * S, "", n(0), newId = id).state
        s = TimerEngine.add(s, 5 * S, "", n(0), start = false, newId = id).state
        T.eq("t.nextDue.earliest-tie-first", TimerEngine.nextDue(s, n(1_000)), Due("t-1", 19_000, 20_000, W0 + 20_000))
        val p = TimerEngine.pause(s, "t-1", n(1_000)).state
        T.eq("t.nextDue.skips-paused", TimerEngine.nextDue(p, n(1_000))?.timerId, "t-2")
        T.eq("t.nextDue.overdue-unticked", TimerEngine.nextDue(s, n(25_000)), Due("t-1", 0, 25_000, W0 + 25_000))
        val k = TimerEngine.tick(s, n(25_000)).state
        T.eq("t.nextDue.after-tick", TimerEngine.nextDue(k, n(25_000))?.timerId, "t-0")
        T.eq("t.nextDue.all-ringing", TimerEngine.nextDue(TimerEngine.tick(k, n(31_000)).state, n(31_000)), null)
        T.eq("t.nextDue.wall-follows-now", TimerEngine.nextDue(s, n(1_000, ws = -50_000))?.atWallMs, W0 + 20_000 - 50_000)
    }

    private fun reboots() {
        val id = F.ids()
        val s = TimerEngine.add(EMPTY, 60 * S, "", n(1_000, b = 1), newId = id).state
        // phone off ~40 s (wall +40 s), new boot: elapsed restarts near 0
        val nb = Now2.at(5_000, W0 + 41_000, 2)
        T.eq("t.reboot.remaining", TimerEngine.remaining(s.timers[0], nb), 20_000L)
        T.eq("t.reboot.nextDue", TimerEngine.nextDue(s, nb), Due("t-0", 20_000, 25_000, W0 + 61_000))
        val rb = ClocksEngine.rebase(s, nb)
        T.eq("t.reboot.rebased-anchor", rb.timers[0].anchor, Anchor(5_000 - 40_000, W0 + 1_000, 2))
        T.eq("t.reboot.rebased-due", TimerEngine.dueAtElapsed(rb.timers[0]), 25_000L)
        T.eq("t.reboot.rebase-idempotent", ClocksEngine.rebase(rb, nb) === rb, true)
        T.eq("t.reboot.then-wall-jump", TimerEngine.remaining(rb.timers[0], Now2.at(6_000, W0 + 42_000 + F.DAY, 2)), 19_000L)
        val k = TimerEngine.tick(rb, Now2.at(25_000, W0 + 61_000 + F.DAY, 2))
        T.eq("t.reboot.done-after-jump", done(k), TimerEvent.Done("t-0", 1, true, 1, 25_000, W0 + 61_000 + F.DAY))
        T.eq("t.no-reboot.wall-jump-ignored", TimerEngine.remaining(s.timers[0], n(11_000, ws = -1_000_000_000)), 50_000L)
        val off = TimerEngine.tick(s, Now2.at(3_000, W0 + 1_000 + 2 * F.H, 2))
        T.test("t.reboot.due-while-off") { done(off)?.final == true && TimerEngine.overtime(one(off), Now2.at(3_000, W0 + 1_000 + 2 * F.H, 2)) == 2 * F.H - 60_000 }
        T.test("t.reboot.overtime-across-boot") { TimerEngine.overtime(one(off), Now2.at(1_000, W0 + 1_000 + 3 * F.H, 3)) == 3 * F.H - 60_000 }
        val p = TimerEngine.pause(s, "t-0", n(11_000)).state
        T.eq("t.reboot.paused-unaffected", TimerEngine.remaining(p.timers[0], Now2.at(1, W0 + F.DAY, 9)), 50_000L)
        T.eq("t.reboot.idle-rebase-noop", ClocksEngine.rebase(p, Now2.at(1, W0, 9)) === p, true)
    }
}

/** Now with an explicit wall reading (reboot cases). */
object Now2 {
    fun at(e: Long, wall: Long, b: Int) = com.lulabs.wakelu.clocks.timer.Now(e, wall, b)
}
