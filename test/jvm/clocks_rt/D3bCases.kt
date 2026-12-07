package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.clocks.rt.FallbackPlan
import com.lulabs.wakelu.clocks.rt.RingCtx
import com.lulabs.wakelu.clocks.rt.RingFallback
import com.lulabs.wakelu.clocks.rt.RingPlan
import com.lulabs.wakelu.clocks.rt.RtDoc
import com.lulabs.wakelu.clocks.rt.RtMark
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.RtOutcome
import com.lulabs.wakelu.clocks.rt.RtSide
import com.lulabs.wakelu.clocks.rt.RtSnap
import com.lulabs.wakelu.clocks.rt.StoreErrorPlan
import com.lulabs.wakelu.clocks.rt.TimerSound
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase

/**
 * Fix lane F1 (R1-M1 / D-T3b, R1-S1, R1-S2, R1-N4): a due timer's ring is never silently lost.
 * Each step runs with the ring context Clocks would read (alarm ringing or not), exactly as on the phone.
 */
object D3bCases {
    private val TO = TimerEngine.DEFAULT_RING_TIMEOUT_MS
    private const val MIN = 60_000L
    private val QUIET = RingCtx()
    private val ALARM = RingCtx(alarmRinging = true)

    private fun tick(s: RtSnap, n: Now, rc: RingCtx): RtOutcome = RtOps.tick(s.withRing(rc), n)
    private fun refresh(s: RtSnap, n: Now, rc: RingCtx): RtOutcome = RtOps.refresh(s.withRing(rc), n)
    private fun ph(s: RtSnap, id: String) = s.state.timer(id)?.phase

    fun run() {
        // ---------------------------------------------------------------------------------------------- D-T3b (a)-(e)
        T.case("d3b.a_alarm_10min_timer_due_1min_sounds_after_alarm_then_5min") {
            // the alarm rings from 0 to 10 min; the timer comes due at +1 min
            val due = RtOps.tick(H.running(MIN).withRing(ALARM), H.n(MIN))
            val s1 = due.snap
            T.eq(ph(s1, "t1"), TimerPhase.RINGING, "due while the alarm rings")
            T.eq(s1.side.seen["t1"], RtMark(MIN, 1), "first seen at +1 min")
            T.eq(s1.side.alarmOn, true, "alarm state kept")
            T.eq(s1.side.heard, emptySet<String>(), "not audible yet")
            val d1 = RingPlan.decide(s1, H.n(MIN), ALARM)
            T.eq(d1.sound, false, "the alarm owns the speaker")
            T.eq(d1.fullScreen, false, "R1-S2: never covers the alarm")
            T.eq(d1.nextTimeoutElapsed, MIN + 40 * MIN, "only the cap (due + 10 + 30 min) while the alarm rings")
            T.eq(RingPlan.wakeAt(s1, H.n(MIN), ALARM), MIN + 40 * MIN, "no timeout wake while the alarm rings; the cap wake stays")
            // the old D-T3a rule would have dropped it at +6 min
            val mid = tick(s1, H.n(MIN + TO + 1), ALARM)
            T.eq(ph(mid.snap, "t1"), TimerPhase.RINGING, "+6 min with the alarm still ringing: kept")
            T.eq(mid.missed.size, 0, "nothing missed")
            // the alarm is resolved at +10 min
            val end = refresh(mid.snap, H.n(10 * MIN), QUIET)
            T.eq(end.snap.side.quiet, RtMark(10 * MIN, 1), "quietEnd = +10 min")
            T.eq(end.snap.side.alarmOn, false, "alarm off")
            T.eq(end.snap.side.heard, setOf("t1"), "audible now")
            val d2 = RingPlan.decide(end.snap, H.n(10 * MIN), QUIET)
            T.eq(d2.sound, true, "sounds once the alarm is resolved")
            T.eq(d2.headId, "t1", "head")
            T.eq(d2.fullScreen, true, "full screen allowed again")
            T.eq(d2.nextTimeoutElapsed, 15 * MIN, "times out 5 min after the alarm")
            T.eq(RingPlan.wakeAt(end.snap, H.n(10 * MIN), QUIET), 15 * MIN, "wake at the timeout")
            T.eq(ph(tick(end.snap, H.n(15 * MIN - 1), QUIET).snap, "t1"), TimerPhase.RINGING, "1 ms before: rings")
            val out = tick(end.snap, H.n(15 * MIN), QUIET)
            T.eq(out.missed.map { it.id }, listOf("t1"), "times out at +15 min")
            T.eq(out.missedUnheard, emptySet<String>(), "it was heard: silent missed notification")
            T.eq(ph(out.snap, "t1"), TimerPhase.IDLE, "dismissed")
            T.eq(out.snap.side, RtSide(), "marks pruned")
        }
        T.case("d3b.b_first_seen_6min_late_after_reboot_rings") {
            val s = H.running(MIN)                                        // due at +1 min on boot 1
            val after = Now(30_000, H.WALL0 + MIN + 6 * MIN, 2)           // rebooted, first tick 6 min after due
            T.eq(TimerEngine.ringTimedOut(s.state.timer("t1")!!, after), true, "the old rule (overtime >= 5 min) would drop it")
            val o = tick(s, after, QUIET)
            T.eq(o.missed.size, 0, "not missed")
            T.eq(ph(o.snap, "t1"), TimerPhase.RINGING, "rings")
            T.eq(o.snap.side.seen["t1"], RtMark(30_000, 2), "first seen on the new boot")
            val d = RingPlan.decide(o.snap, after, QUIET)
            T.eq(d.sound, true, "sounds")
            T.eq(d.nextTimeoutElapsed, 30_000 + TO, "a full 5 min from first seen")
            T.eq(ph(tick(o.snap, Now(30_000 + TO - 1, H.WALL0 + 7 * MIN + TO - 1, 2), QUIET).snap, "t1"), TimerPhase.RINGING, "just inside")
            val out = tick(o.snap, Now(30_000 + TO, H.WALL0 + 7 * MIN + TO, 2), QUIET)
            T.eq(out.missed.map { it.id }, listOf("t1"), "then times out")
            T.eq(out.missedUnheard, emptySet<String>(), "heard")
        }
        T.case("d3b.c_first_seen_past_cap_missed_alerting_once") {
            val s = H.running(MIN)                                        // due at +1 min
            val late = H.n(MIN + 41 * MIN)                                // due + ringMinutes (10) + 31 min, same boot
            val o = tick(s, late, RingCtx(procStartElapsed = late.elapsedMs - 1_000))   // a process started just now
            T.eq(o.missed.map { it.id }, listOf("t1"), "missed at once")
            T.eq(o.missedUnheard, setOf("t1"), "never audible")
            T.eq(RingPlan.missedAlert(o.missed.map { it.id }, o.missedUnheard, false), "t1", "its missed notification alerts once")
            T.eq(RingPlan.missedAlert(o.missed.map { it.id }, o.missedUnheard, true), null, "but not while an alarm rings")
            T.eq(ph(o.snap, "t1"), TimerPhase.IDLE, "dismissed")
            // boundary: first seen 1 ms before the cap still rings for its full 5 min; at the cap it is missed
            val inside = tick(s, H.n(MIN + 40 * MIN - 1), QUIET)
            T.eq(inside.missed.size, 0, "1 ms before the cap: rings")
            T.eq(RingPlan.decide(inside.snap, H.n(MIN + 40 * MIN - 1), QUIET).nextTimeoutElapsed, MIN + 40 * MIN - 1 + TO, "full 5 min")
            T.eq(tick(s, H.n(MIN + 40 * MIN), QUIET).missedUnheard, setOf("t1"), "at the cap: missed, never heard")
            // the cap follows AppSettings.ringMinutes
            T.eq(tick(s, late, RingCtx(ringMinutes = 60)).missed.size, 0, "ringMinutes 60 -> cap 90 min: still rings at +41 min")
            T.eq(tick(s, H.n(MIN + 31 * MIN + 1), RingCtx(ringMinutes = 1)).missed.size, 1, "ringMinutes 1 -> cap 31 min")
        }
        T.case("d3b.d_alarm_toggles_timeout_follows_last_quiet_end") {
            var s = tick(H.running(MIN), H.n(MIN), ALARM).snap            // due at 1 min while an alarm rings
            s = refresh(s, H.n(2 * MIN), QUIET).snap                     // alarm done at 2 min
            T.eq(RingPlan.decide(s, H.n(2 * MIN), QUIET).nextTimeoutElapsed, 7 * MIN, "5 min after the first quiet end")
            s = refresh(s, H.n(3 * MIN), ALARM).snap                     // another alarm at 3 min
            T.eq(RingPlan.decide(s, H.n(3 * MIN), ALARM).nextTimeoutElapsed, 41 * MIN, "while it rings: only the cap")
            val held = tick(s, H.n(7 * MIN + 30_000), ALARM)
            T.eq(held.missed.size, 0, "the 7-min deadline passes while the alarm rings: kept")
            s = refresh(held.snap, H.n(8 * MIN), QUIET).snap             // done at 8 min
            s = refresh(s, H.n(9 * MIN), ALARM).snap                     // again at 9 min
            s = refresh(s, H.n(11 * MIN), QUIET).snap                    // done at 11 min
            T.eq(s.side.quiet, RtMark(11 * MIN, 1), "the last quiet end")
            T.eq(RingPlan.decide(s, H.n(11 * MIN), QUIET).nextTimeoutElapsed, 16 * MIN, "5 min after the LAST quiet end")
            T.eq(tick(s, H.n(16 * MIN - 1), QUIET).missed.size, 0, "1 ms before")
            val out = tick(s, H.n(16 * MIN), QUIET)
            T.eq(out.missed.map { it.id }, listOf("t1"), "times out at 16 min")
            T.eq(out.missedUnheard, emptySet<String>(), "it was heard between the alarms")
        }
        T.case("d3b.e_boot_change_invalidates_quiet_end") {
            val side = RtSide(quiet = RtMark(900_000, 1))
            T.eq(RingPlan.quietEnd(side, H.n(1_000_000), QUIET), 900_000L, "same boot: kept")
            T.eq(RingPlan.quietEnd(side, Now(1_000_000, H.WALL0 + 2_000_000, 2), QUIET), null, "another boot: invalid")
            T.eq(RingPlan.quietEnd(side, H.n(800_000), QUIET), null, "in the future: invalid")
            T.eq(RingPlan.quietEnd(RtSide(alarmOn = true), H.n(5), QUIET), 5L, "an uncommitted queue-empty edge = now")
            // through the rule: after a reboot a stale quiet mark that is LATER than firstSeen must not extend the ring
            val s = H.running(MIN)
            val b2 = tick(s, Now(30_000, H.WALL0 + MIN + 2 * MIN, 2), QUIET).snap   // first seen on boot 2 at 30 s
            val stale = RtSnap(b2.state, b2.side.copy(quiet = RtMark(100_000, 1)))
            val same = RtSnap(b2.state, b2.side.copy(quiet = RtMark(100_000, 2)))
            val at = Now(200_000, H.WALL0 + MIN + 2 * MIN + 170_000, 2)
            T.eq(RingPlan.decide(stale, at, QUIET).nextTimeoutElapsed, 30_000 + TO, "boot-1 quiet mark ignored: 5 min from firstSeen")
            T.eq(RingPlan.decide(same, at, QUIET).nextTimeoutElapsed, 100_000 + TO, "a boot-2 mark would count")
        }
        // ---------------------------------------------------------------------------------------------- D-T3b details
        T.case("d3b.process_restart_counts_as_first_seen") {
            val s = tick(H.running(MIN), H.n(MIN), QUIET).snap           // seen + heard at its due moment
            T.eq(tick(s, H.n(MIN + TO), QUIET).missed.size, 1, "same process: 5 min after due")
            val r = tick(s, H.n(3 * MIN), RingCtx(procStartElapsed = 3 * MIN - 500))   // the process died; a new one at 3 min
            T.eq(r.snap.side.seen["t1"], RtMark(3 * MIN, 1), "seen afresh by the new process")
            T.eq(RingPlan.decide(r.snap, H.n(3 * MIN), QUIET).nextTimeoutElapsed, 3 * MIN + TO, "a new 5 min")
            T.eq(r.snap.side.heard, setOf("t1"), "heard stays (it did sound before)")
        }
        T.case("d3b.marks_pruned_and_rearmed_after_add_minute") {
            val s = tick(H.running(MIN), H.n(MIN), QUIET).snap
            val plus = RtOps.addMinute(s.withRing(QUIET), H.n(MIN + 10_000), "t1")
            T.eq(ph(plus.snap, "t1"), TimerPhase.RUNNING, "+1 min runs again")
            T.eq(plus.snap.side.seen.isEmpty() && plus.snap.side.heard.isEmpty(), true, "marks dropped while it runs")
            val again = tick(plus.snap, H.n(2 * MIN + 10_000), QUIET).snap
            T.eq(again.side.seen["t1"], RtMark(2 * MIN + 10_000, 1), "seen afresh at its new due moment")
            T.eq(RtOps.dismiss(again.withRing(QUIET), H.n(2 * MIN + 20_000), "t1").snap.side, RtSide(), "dismiss prunes every mark")
        }
        T.case("d3b.missed_alert_once_per_commit") {
            T.eq(RingPlan.missedAlert(listOf("a", "b", "c"), setOf("b", "c"), false), "b", "first never-heard one")
            T.eq(RingPlan.missedAlert(listOf("a"), emptySet(), false), null, "heard: silent")
            T.eq(RingPlan.missedAlert(listOf("a"), setOf("a"), true), null, "alarm ringing: silent")
            // two timers past the cap in one tick: both missed, both unheard, one alert
            val o = tick(H.running(MIN, 2 * MIN), H.n(50 * MIN), QUIET)
            T.eq(o.missed.map { it.id }, listOf("t1", "t2"), "both missed")
            T.eq(o.missedUnheard, setOf("t1", "t2"), "both unheard")
            T.eq(RingPlan.missedAlert(o.missed.map { it.id }, o.missedUnheard, false), "t1", "one alert")
        }
        T.case("d3b.no_timeout_while_alarm_until_cap") {
            val s = tick(H.running(MIN), H.n(MIN), ALARM).snap
            T.eq(tick(s, H.n(MIN + 40 * MIN - 1), ALARM).missed.size, 0, "kept up to the cap")
            val o = tick(s, H.n(MIN + 40 * MIN), ALARM)
            T.eq(o.missed.map { it.id }, listOf("t1"), "missed at the cap while the alarm still rings")
            T.eq(o.missedUnheard, setOf("t1"), "never audible")
            T.eq(RingPlan.missedAlert(listOf("t1"), o.missedUnheard, true), null, "no alert over the alarm")
        }
        T.case("d3b.side_codec_round_trip_and_old_files") {
            val s = tick(H.running(MIN, 2 * MIN), H.n(2 * MIN), ALARM).snap
            val side = s.side.copy(heard = setOf("t1"), quiet = RtMark(90_000, 1))
            val d = RtDoc.decode(RtDoc.encodeText(s.state, side))
            T.eq(d.warnings, emptyList<String>(), "warnings")
            T.eq(d.side, side, "side round trip (seen, heard, alarmOn, quiet)")
            // a 0.4 file written before F1 (no D-T3b keys) decodes to defaults without warnings
            val p = MiniJson.parse(RtDoc.encodeText(s.state, RtSide())) as JsonParse.Ok
            val top = LinkedHashMap((p.value as JObj).fields)
            val a1 = LinkedHashMap((top[RtDoc.KEY] as JObj).fields)
            for (k in listOf("seen", "heard", "alarmOn", "quiet")) T.check(a1.remove(k) != null) { "key $k missing" }
            top[RtDoc.KEY] = JObj(a1)
            val old = RtDoc.decode(MiniJson.write(JObj(top), false))
            T.eq(old.warnings, emptyList<String>(), "old file: no warnings")
            T.eq(old.side, RtSide(), "old file: default side")
            // a bad mark is dropped with a warning; a mark for a timer that is not ringing is pruned
            val p2 = MiniJson.parse(RtDoc.encodeText(s.state, side)) as JsonParse.Ok
            val top2 = LinkedHashMap((p2.value as JObj).fields)
            val a2 = LinkedHashMap((top2[RtDoc.KEY] as JObj).fields)
            T.check(a2["quiet"] is JObj) { "quiet written as an object" }
            a2["quiet"] = MiniJson.obj("e" to JStr("x"))
            top2[RtDoc.KEY] = JObj(a2)
            val bad = RtDoc.decode(MiniJson.write(JObj(top2), false))
            T.eq(bad.side.quiet, null, "bad quiet dropped")
            T.check(bad.warnings.any { it.contains("a1rt.quiet") }) { "warning: ${bad.warnings}" }
            val idle = RtDoc.decode(RtDoc.encodeText(H.running(MIN).state, RtSide(seen = mapOf("t1" to RtMark(1, 1)), heard = setOf("t1"))))
            T.eq(idle.side, RtSide(), "marks of a running timer pruned")
        }
        // ---------------------------------------------------------------------------------------------- R1-S1
        T.case("s1.fallback_plan") {
            T.eq(RingFallback.plan(false, 70, true, 1), FallbackPlan(true, 0L, true, 1_000L), "backup channel sounds: insistent")
            T.eq(RingFallback.plan(false, 70, false, 1), FallbackPlan(false, 8_000L, true, 1_000L), "it can't: tone directly 8 s")
            T.eq(RingFallback.plan(false, 0, true, 1), FallbackPlan(false, 0L, true, 1_000L), "volume 0: silent heads-up, still retried")
            T.eq(RingFallback.plan(true, 70, true, 1), FallbackPlan(false, 0L, false, null), "an alarm rings: quiet, no FSI, no retry")
            T.eq(RingFallback.plan(false, 70, true, RingFallback.MAX_RETRIES).retryInMs, 1_000L, "3rd failure: last retry")
            T.eq(RingFallback.plan(false, 70, true, RingFallback.MAX_RETRIES + 1).retryInMs, null, "4th: no more retries")
            T.eq(RingFallback.plan(false, 70, true, RingFallback.MAX_RETRIES + 1).insistent, true, "but still never silent")
            T.eq(RingFallback.MAX_RETRIES, 3, "retry cap")
        }
        T.case("s1.wake_with_retry") {
            T.eq(RingFallback.wakeWithRetry(null, 5_000, 4_000), 5_000L, "only the retry")
            T.eq(RingFallback.wakeWithRetry(300_000, 5_000, 4_000), 5_000L, "retry first")
            T.eq(RingFallback.wakeWithRetry(4_500, 5_000, 4_000), 4_500L, "deadline first")
            T.eq(RingFallback.wakeWithRetry(300_000, 4_000, 4_000), 300_000L, "a retry not in the future is dropped")
            T.eq(RingFallback.wakeWithRetry(null, null, 4_000), null, "nothing")
        }
        // ---------------------------------------------------------------------------------------------- R1-S2
        T.case("s2.alarm_never_covered_and_key_changes") {
            val s = tick(H.running(MIN), H.n(MIN), QUIET).snap
            val q = RingPlan.decide(s, H.n(MIN + 1_000), QUIET)
            val a = RingPlan.decide(s, H.n(MIN + 1_000), ALARM)
            T.eq(q.fullScreen, true, "no alarm: full screen")
            T.eq(a.fullScreen, false, "alarm: no full-screen intent, no in-app screen")
            T.eq(a.ringing, q.ringing, "still listed (quiet card)")
            T.check(RingPlan.ringKey(q, false, true) != RingPlan.ringKey(a, false, true)) { "key must change with the alarm state" }
            T.eq(RingPlan.ringKey(q, false, true), RingPlan.ringKey(RingPlan.decide(s, H.n(MIN + 2_000), QUIET), false, true), "stable otherwise")
        }
        // ---------------------------------------------------------------------------------------------- R1-N4
        T.case("n4.store_error_notice_plan") {
            T.eq(StoreErrorPlan.next(shown = false, persistFailed = true, changed = true), StoreErrorPlan.Act.POST, "first failure posts")
            T.eq(StoreErrorPlan.next(shown = true, persistFailed = true, changed = true), StoreErrorPlan.Act.NONE, "once per streak")
            T.eq(StoreErrorPlan.next(shown = true, persistFailed = false, changed = true), StoreErrorPlan.Act.CLEAR, "a good write clears it")
            T.eq(StoreErrorPlan.next(shown = true, persistFailed = false, changed = false), StoreErrorPlan.Act.NONE, "no write: keep it")
            T.eq(StoreErrorPlan.next(shown = false, persistFailed = false, changed = true), StoreErrorPlan.Act.NONE, "all good")
        }
        T.case("d3b.ring_ctx_is_not_state") {
            val s = H.running(MIN)
            T.eq(s.withRing(ALARM), s, "the ring context is not part of equality (never persisted)")
            T.eq(s.withRing(ALARM).ring, ALARM, "but it travels with the input snapshot")
            T.eq(RtOps.refresh(s.withRing(ALARM), H.n(1_000)).snap.ring, RingCtx.NONE, "an output snapshot carries none")
            T.eq(RingCtx(ringMinutes = 0).capMs, 31 * MIN, "ringMinutes clamped to 1..60")
            T.eq(RingCtx(ringMinutes = 500).capMs, 90 * MIN, "upper clamp")
        }
    }
}
