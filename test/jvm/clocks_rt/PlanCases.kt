package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.clocks.rt.NAct
import com.lulabs.wakelu.clocks.rt.RingCtx
import com.lulabs.wakelu.clocks.rt.RingPlan
import com.lulabs.wakelu.clocks.rt.RtCodes
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.TimerIntentPlan
import com.lulabs.wakelu.clocks.rt.TimerIntentRules
import com.lulabs.wakelu.clocks.rt.TimerNotifPlanner
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerPhase

object NotifCases {
    fun run() {
        T.case("notif.order_running_then_paused") {
            var s = H.running(300_000, 60_000, 120_000, 600_000)       // t1..t4
            s = RtOps.pause(s, H.n(10_000), "t4").snap                     // t4 paused with 590 s left
            s = RtOps.pause(s, H.n(10_000), "t3").snap                     // t3 paused with 110 s left
            val p = TimerNotifPlanner.plan(s.state, H.n(20_000))
            T.eq(p.cards.map { it.id }, listOf("t2", "t1", "t3"), "order")
            T.eq(p.moreCount, 1, "more")
            T.eq(p.tags, listOf(RtCodes.timerTag("t2"), RtCodes.timerTag("t1"), RtCodes.timerTag("t3")), "tags")
        }
        T.case("notif.max_three_plus_more") {
            val s = H.running(10_000, 20_000, 30_000, 40_000, 50_000, 60_000)
            val p = TimerNotifPlanner.plan(s.state, H.n(0))
            T.eq(p.cards.size, 3, "cards")
            T.eq(p.moreCount, 3, "more")
            T.eq(TimerNotifPlanner.plan(H.running(10_000, 20_000).state, H.n(0)).moreCount, 0, "two -> no more")
        }
        T.case("notif.hidden_left_out_and_not_counted") {
            val s = H.running(10_000, 20_000, 30_000, 40_000)
            val p = TimerNotifPlanner.plan(s.state, H.n(0), hidden = setOf("t1", "t4"))
            T.eq(p.cards.map { it.id }, listOf("t2", "t3"), "cards")
            T.eq(p.moreCount, 0, "more")
        }
        T.case("notif.running_card_uses_chronometer") {
            val s = H.running(90_000)
            val c = TimerNotifPlanner.plan(s.state, H.n(30_000)).cards.single()
            T.eq(c.chronometer, true, "chronometer")
            T.eq(c.whenWall, H.WALL0 + 90_000, "when = due wall")
            T.eq(c.staticText, "", "no drifting text")
            T.eq(c.actions, listOf(NAct.PAUSE, NAct.ADD_MINUTE, NAct.STOP), "actions")
            T.eq(c.pausedChip, false, "chip")
        }
        T.case("notif.running_card_follows_wall_clock_change") {
            val s = H.running(90_000)
            // the wall clock jumped +1 h; the countdown must still end 60 s from now
            val c = TimerNotifPlanner.plan(s.state, H.n(30_000, wallShift = 3_600_000)).cards.single()
            T.eq(c.whenWall, H.WALL0 + 30_000 + 3_600_000 + 60_000, "when after wall jump")
        }
        T.case("notif.paused_card_static") {
            val s = RtOps.pause(H.running(90_000), H.n(30_400), "t1").snap
            val c = TimerNotifPlanner.plan(s.state, H.n(99_000)).cards.single()
            T.eq(c.chronometer, false, "no chronometer")
            T.eq(c.staticText, "1:00", "59.6 s left rounds up to 1:00")
            T.eq(c.pausedChip, true, "chip")
            T.eq(c.actions, listOf(NAct.RESUME, NAct.ADD_MINUTE, NAct.STOP), "actions")
        }
        T.case("notif.ringing_and_idle_have_no_card") {
            var s = H.running(10_000, 60_000)
            s = RtOps.reset(s, H.n(1_000), "t2").snap
            T.eq(TimerNotifPlanner.plan(s.state, H.n(10_000)).cards.size, 0, "t1 due exactly now = ringing, t2 idle")
        }
        T.case("notif.stopwatch_cards") {
            val s0 = RtOps.swStart(H.empty, H.n(1_000)).snap
            val r = TimerNotifPlanner.stopwatch(s0.state.stopwatch, H.n(61_000), false)!!
            T.eq(r.chronometer, true, "chronometer")
            T.eq(r.whenWall, H.WALL0 + 1_000, "base = wall at start")
            T.eq(r.actions, listOf(NAct.SW_LAP, NAct.SW_PAUSE), "running actions")
            val s1 = RtOps.swPause(RtOps.swLap(s0, H.n(31_000)).snap, H.n(62_340)).snap
            val p = TimerNotifPlanner.stopwatch(s1.state.stopwatch, H.n(99_000), false)!!
            T.eq(p.phase, StopwatchPhase.PAUSED, "paused")
            T.eq(p.staticText.isNotEmpty(), true, "static text")
            T.eq(p.laps, 1, "laps")
            T.eq(p.actions, listOf(NAct.SW_RESUME, NAct.SW_RESET), "paused actions")
            T.eq(TimerNotifPlanner.stopwatch(s1.state.stopwatch, H.n(99_000), true), null, "hidden")
            T.eq(TimerNotifPlanner.stopwatch(H.empty.state.stopwatch, H.n(0), false), null, "idle")
        }
    }
}

object RingCases {
    fun run() {
        T.case("ring.nothing_ringing") {
            val d = RingPlan.decide(H.running(60_000), H.n(1_000), RingCtx())
            T.eq(d.ringing, emptyList<String>(), "ringing")
            T.eq(d.fullScreen, false, "nothing to show")
            T.eq(d.sound, false, "sound")
            T.eq(d.headId, null, "head")
            T.eq(d.nextTimeoutElapsed, null, "timeout")
        }
        T.case("ring.head_is_first_due_and_alarm_owns_speaker") {
            val s = H.running(30_000, 10_000, 20_000)
            val d = RingPlan.decide(s, H.n(40_000), RingCtx())
            T.eq(d.ringing, listOf("t2", "t3", "t1"), "order")
            T.eq(d.headId, "t2", "head")
            T.eq(d.sound, true, "sound")
            T.eq(RingPlan.moreCount(d), 2, "more")
            val q = RingPlan.decide(s, H.n(40_000), RingCtx(alarmRinging = true))
            T.eq(q.sound, false, "alarm ringing -> silent")
            T.eq(q.ringing, d.ringing, "still listed")
        }
        T.case("ring.timeout_boundary") {
            // F1/D-T3b: the 5 min count from firstSeen = the tick at the due moment (10 s), which leaves the mark
            val s = RtOps.tick(H.running(10_000), H.n(10_000)).snap
            val to = TimerEngine.DEFAULT_RING_TIMEOUT_MS
            T.eq(RingPlan.decide(s, H.n(10_000 + to - 1), RingCtx()).ringing, listOf("t1"), "just inside")
            val d = RingPlan.decide(s, H.n(10_000 + to), RingCtx())
            T.eq(d.timedOut, listOf("t1"), "at the timeout")
            T.eq(d.ringing, emptyList<String>(), "not ringing")
        }
        T.case("ring.next_timeout_moment") {
            // F1/D-T3b: each timer seen at its own due moment (ticks at 10 s and 70 s)
            val s = RtOps.tick(RtOps.tick(H.running(10_000, 70_000), H.n(10_000)).snap, H.n(70_000)).snap
            val d = RingPlan.decide(s, H.n(100_000), RingCtx())
            T.eq(d.nextTimeoutElapsed, 10_000 + TimerEngine.DEFAULT_RING_TIMEOUT_MS, "earliest timeout")
        }
        T.case("ring.wake_at_is_min_of_due_and_timeout") {
            val s = H.running(10_000, 400_000)
            val rc = RingCtx()
            T.eq(RingPlan.wakeAt(s, H.n(0), rc), 10_000L, "first due")
            T.eq(RingPlan.wakeAt(s, H.n(20_000), rc), 20_000L, "un-ticked state with t1 past due -> now (E1 nextDue inMs 0)")
            val r0 = RtOps.tick(s, H.n(10_000)).snap
            T.eq(RingPlan.wakeAt(r0, H.n(20_000), rc), 310_000L, "seen at its due moment: timeout of t1 (310 s) before t2 due (400 s)")
            // F1/D-T3b: a wake-up 10 s late (Doze) = first seen at 20 s, so its 5 min count from there
            val r = RtOps.tick(s, H.n(20_000)).snap
            T.eq(RingPlan.wakeAt(r, H.n(20_000), rc), 320_000L, "first seen at 20 s: timeout at 320 s")
            T.eq(RingPlan.wakeAt(r0, H.n(350_000), rc), 350_000L, "t1 already timed out -> now")
            val t = RtOps.tick(r0, H.n(350_000)).snap
            T.eq(RingPlan.wakeAt(t, H.n(350_000), rc), 400_000L, "after the timeout dismissal: t2 due")
        }
        T.case("ring.wake_at_null_when_idle") {
            T.eq(RingPlan.wakeAt(H.empty, H.n(0), RingCtx()), null, "empty")
            val s = RtOps.pause(H.running(10_000), H.n(1), "t1").snap
            T.eq(RingPlan.wakeAt(s, H.n(5_000), RingCtx()), null, "paused only")
        }
        T.case("ring.event_plan") {
            val fin = TimerEvent.Done("a", 1, true)
            val rnd = TimerEvent.Done("b", 1, false)
            T.eq(RingPlan.events(listOf(fin), false, false).ring, true, "final rings")
            T.eq(RingPlan.events(listOf(fin, rnd), false, false).beep, false, "ring wins over beep")
            T.eq(RingPlan.events(listOf(rnd), false, false), RingPlan.EventPlan(false, true, "b"), "round beeps")
            T.eq(RingPlan.events(listOf(rnd), true, false).beep, false, "alarm ringing: no beep")
            T.eq(RingPlan.events(listOf(rnd), false, true).beep, false, "timer sounding: no beep")
            T.eq(RingPlan.events(emptyList(), false, false), RingPlan.EventPlan(false, false, null), "nothing")
        }
        T.case("ring.other_boot_overtime_from_wall") {
            // came due before a reboot: overtime measured on the wall clock (E1 Clock.elapsedSince)
            val s = H.running(10_000)
            val after = com.lulabs.wakelu.clocks.timer.Now(5_000, H.WALL0 + 70_000, 2)
            val d = RingPlan.decide(s, after, RingCtx())
            T.eq(d.ringing, listOf("t1"), "ringing after reboot")
            T.eq(TimerEngine.overtime(s.state.timer("t1")!!, after), 60_000L, "60 s overtime by the wall clock")
            // F1/D-T3b: first seen on the new boot -> a full 5 min from now (it was 5 s + 5 min - 60 s before)
            T.eq(d.nextTimeoutElapsed, 5_000 + TimerEngine.DEFAULT_RING_TIMEOUT_MS, "timeout on the new boot clock")
        }
    }
}

object IntentCases {
    fun run() {
        T.case("intent.length_parsing") {
            T.eq(TimerIntentRules.lengthMs(90), 90_000L, "int")
            T.eq(TimerIntentRules.lengthMs(90L), 90_000L, "long")
            T.eq(TimerIntentRules.lengthMs(" 120 "), 120_000L, "string")
            T.eq(TimerIntentRules.lengthMs(0), null, "zero")
            T.eq(TimerIntentRules.lengthMs(-5), null, "negative")
            T.eq(TimerIntentRules.lengthMs(359_999), 359_999_000L, "max")
            T.eq(TimerIntentRules.lengthMs(360_000), null, "over max")
            T.eq(TimerIntentRules.lengthMs(1.5), null, "fraction")
            T.eq(TimerIntentRules.lengthMs(60.0), 60_000L, "whole double")
            T.eq(TimerIntentRules.lengthMs(null), null, "null")
            T.eq(TimerIntentRules.lengthMs("abc"), null, "text")
        }
        T.case("intent.set_timer_without_length_opens_tab") {
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, false, null, "x", true, null, H.empty.state),
                TimerIntentPlan.OpenTimers, "no length (skip ui ignored)")
        }
        T.case("intent.bad_length_refused") {
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, true, 0, null, false, null, H.empty.state),
                TimerIntentPlan.Refuse("length"), "zero")
        }
        T.case("intent.reuses_identical_idle_timer") {
            var s = RtOps.startTimer(H.empty, H.n(0), 300_000, "Tea", 1, null, false, H.ids("idle1")).snap
            s = RtOps.startTimer(s, H.n(0), 300_000, "Tea", 1, null, true, H.ids("run1")).snap
            val p = TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, true, 300, "  Tea ", false, null, s.state)
            T.eq(p, TimerIntentPlan.Start(300_000, "Tea", false, "idle1"), "reuse idle")
            val q = TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, true, 300, "Coffee", false, null, s.state)
            T.eq(q, TimerIntentPlan.Start(300_000, "Coffee", false, null), "other name -> new")
        }
        T.case("intent.skip_ui_never_reuses") {
            val s = RtOps.startTimer(H.empty, H.n(0), 300_000, "", 1, null, false, H.ids("idle1")).snap
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, true, 300, null, true, null, s.state),
                TimerIntentPlan.Start(300_000, "", true, null), "skip ui")
        }
        T.case("intent.show_and_unknown") {
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_SHOW_TIMERS, false, null, null, false, null, H.empty.state),
                TimerIntentPlan.OpenTimers, "show")
            T.eq(TimerIntentRules.plan("android.intent.action.SET_ALARM", false, null, null, false, null, H.empty.state),
                TimerIntentPlan.Refuse("action"), "other")
            T.eq(TimerIntentRules.plan(null, false, null, null, false, null, H.empty.state), TimerIntentPlan.Refuse("action"), "null")
        }
        T.case("intent.dismiss_targets") {
            val s = H.running(10_000, 20_000)
            val st = RtOps.tick(s, H.n(15_000)).snap.state      // t1 ringing, t2 running
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_DISMISS_TIMER, false, null, null, false, RtCodes.timerUri("t1"), st),
                TimerIntentPlan.DismissOne("t1"), "ours, ringing")
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_DISMISS_TIMER, false, null, null, false, RtCodes.timerUri("t2"), st),
                TimerIntentPlan.DismissAll, "ours, not ringing -> all ringing")
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_DISMISS_TIMER, false, null, null, false, null, st),
                TimerIntentPlan.DismissAll, "no uri")
            T.eq(TimerIntentRules.plan(TimerIntentRules.ACTION_DISMISS_TIMER, false, null, null, false, "content://other/1", st),
                TimerIntentPlan.DismissAll, "foreign uri")
        }
        T.case("intent.name_is_cleaned") {
            val p = TimerIntentRules.plan(TimerIntentRules.ACTION_SET_TIMER, true, 60, "a\nb" + "x".repeat(60), false, null, H.empty.state)
            val st = p as TimerIntentPlan.Start
            T.check(st.name.length <= TimerEngine.NAME_MAX && !st.name.contains('\n')) { "name ${st.name}" }
        }
    }
}

/** Shared: the phase of timer [id] in a snap. */
fun phaseOf(s: com.lulabs.wakelu.clocks.rt.RtSnap, id: String): TimerPhase? = s.state.timer(id)?.phase
