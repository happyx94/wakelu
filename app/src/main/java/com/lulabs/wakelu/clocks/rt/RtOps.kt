package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.Clock
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.ListStep
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.Step
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.SwStep
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): every facade mutation as a PURE function (state + side state + now ->
 * outcome), so the whole rule set is JVM-tested; Clocks.kt only adds the lock, the file, the alarm, the
 * notifications and the listeners. E1's contract: every action ticks first and the events of EVERY step are kept
 * ([RtOutcome.events]); a refused action still returns the ticked state (it is persisted too).
 * After every operation [finish] applies the runtime's own rules:
 *  1. D-T3b ring rules (RingPlan; the operation's RingCtx travels on the input snapshot, [RtSnap.ring]):
 *     a. while a timer rings, track the alarm queue: alarm ringing -> RtSide.alarmOn; the first commit that sees the
 *        queue empty again -> RtSide.quiet = now (quietEnd, with bootCount);
 *     b. firstSeen: every RINGING timer without a valid mark (none / another boot / an older process) is seen now;
 *     c. a RINGING timer at / past its deadline (audibleFrom + 5 min; the cap while an alarm rings; at once when it
 *        can no longer start before the cap) is dismissed (IDLE) and reported in [RtOutcome.missed] — and in
 *        [RtOutcome.missedUnheard] when it was never audible (that missed notification alerts once);
 *     d. heard: a timer inside its window while no alarm rings is audible now (RtSide.heard);
 *  2. SET_TIMER + SKIP_UI timers (RtSide.skipUiDelete) are deleted once they are IDLE again (dismissed / timed out /
 *     reset) — the AlarmClock reference's "remove the timer after it is dismissed";
 *  3. the timer the user acted on is un-hidden (D-T2: a swiped notification comes back on the user's next change);
 *  4. side state is pruned to the live timers.
 */
data class RtSnap(val state: ClocksState, val side: RtSide) {
    /** The ring context of the operation this snapshot is the INPUT of (alarm ringing, ringMinutes, process start).
     *  Declared in the body on purpose: never persisted and not part of equals / hashCode / copy, so ClocksStore's
     *  "changed" test and every comparison ignore it. Set only through [withRing] (Clocks does it for every
     *  operation); RtOps reads it as `before.ring`; a snapshot an operation returns carries [RingCtx.NONE]. */
    var ring: RingCtx = RingCtx.NONE
        private set

    fun withRing(rc: RingCtx): RtSnap = RtSnap(state, side).also { it.ring = rc }
}

data class RtOutcome(
    val snap: RtSnap,
    val result: ClocksResult,
    /** Done events of every step involved (tick + action), in order. */
    val events: List<TimerEvent>,
    /** Timers that timed out ringing in this operation (as they were just before the runtime dismissed them). */
    val missed: List<TimerItem>,
    /** Restore warnings (restoreSection only). */
    val warnings: List<String> = emptyList(),
    /** Ids in [missed] that were never audible (D-T3b: their missed notification alerts once, unless an alarm rings). */
    val missedUnheard: Set<String> = emptySet(),
) {
    val ok: Boolean get() = result.ok
}

object RtOps {
    /** The runtime rules after any step (see the header). [touched] = the timer the user acted on (un-hide it). */
    fun finish(before: RtSnap, step: Step, now: Now, touched: String? = null, side: RtSide = before.side,
               extraEvents: List<TimerEvent> = emptyList(), swTouched: Boolean = false): RtOutcome {
        var s = step.state
        var sd = side
        val rc = before.ring
        val missed = ArrayList<TimerItem>()
        val unheard = LinkedHashSet<String>()
        val events = ArrayList<TimerEvent>(extraEvents); events += step.events
        // 1. D-T3b ring rules
        val ringingNow = s.timers.filter { TimerEngine.current(it, now).phase == TimerPhase.RINGING }
        if (ringingNow.isNotEmpty()) {
            // a. the alarm queue edge (only while a timer rings: a quiet moment before every due moment never matters)
            if (rc.alarmRinging) { if (!sd.alarmOn) sd = sd.copy(alarmOn = true) }
            else if (sd.alarmOn) sd = sd.copy(alarmOn = false, quiet = RtMark.of(now))
            // b. firstSeen
            var seen = sd.seen
            for (t in ringingNow) if (RingPlan.validMark(seen[t.id], now, rc.procStartElapsed) == null) seen = seen + (t.id to RtMark.of(now))
            if (seen !== sd.seen) sd = sd.copy(seen = seen)
            // c. deadlines
            val d = RingPlan.decide(RtSnap(s, sd), now, rc)
            for (id in d.timedOut) {
                val t = s.timer(id) ?: continue
                missed += TimerEngine.current(t, now)
                if (id !in sd.heard) unheard += id
                val x = TimerEngine.dismiss(s, id, now)
                events += x.events
                s = x.state
            }
            // d. heard: inside the window with no alarm ringing = the ring service sounds it now
            if (!rc.alarmRinging) {
                val add = d.ringing.filter { it !in sd.heard }
                if (add.isNotEmpty()) sd = sd.copy(heard = sd.heard + add)
            }
        }
        // 2. SKIP_UI timers go once idle
        if (sd.skipUiDelete.isNotEmpty()) {
            for (t in s.timers.toList()) {
                if (t.id in sd.skipUiDelete && t.phase == TimerPhase.IDLE) {
                    val d = TimerEngine.delete(s, t.id, now)
                    events += d.events
                    s = d.state
                }
            }
        }
        // 3. un-hide what the user touched
        if (step.ok && touched != null && touched in sd.hidden) sd = sd.copy(hidden = sd.hidden - touched)
        if (step.ok && swTouched && sd.swHidden) sd = sd.copy(swHidden = false)
        // 4. prune
        sd = RtDoc.prune(sd, s)
        return RtOutcome(RtSnap(s, sd), ClocksResult(step.ok, step.refusal, step.timerId), events, missed, missedUnheard = unheard)
    }

    // ------------------------------------------------------------------------------------------------ ticks

    /** Rebase + tick (process start, boot, time change, the wake-up alarm, the ring timeout). */
    fun tick(snap: RtSnap, now: Now): RtOutcome {
        val rb = ClocksEngine.rebase(snap.state, now)
        return finish(snap, TimerEngine.tick(rb, now), now)
    }

    /** E1 contract: rebase on every load (ClocksStore does a full rebase when it reads the file; [tick] does one on
     *  boot / update / time change / wake-up). Every other operation rebases only an anchor from ANOTHER boot (a
     *  stale anchor can never reach the engine), but not a same-boot anchor: re-syncing its wall reading on every call
     *  would change the state by the 0–1 ms jitter between the two clock reads and rewrite the file every second. */
    private fun base(snap: RtSnap, now: Now): ClocksState {
        val s = snap.state
        val stale = s.timers.any { t ->
            val a = t.anchor
            a != null && (t.phase == TimerPhase.RUNNING || t.phase == TimerPhase.RINGING) && !Clock.sameBoot(a, now)
        } || s.stopwatch.anchor.let { a -> a != null && !Clock.sameBoot(a, now) }
        return if (stale) ClocksEngine.rebase(s, now) else s
    }

    /** Tick without a same-boot wall re-sync (Clocks.state: called often, must not rewrite an unchanged file). */
    fun refresh(snap: RtSnap, now: Now): RtOutcome = finish(snap, TimerEngine.tick(base(snap, now), now), now)

    private fun ticked(snap: RtSnap, now: Now): Step = TimerEngine.tick(base(snap, now), now)

    // ------------------------------------------------------------------------------------------------ timers

    fun startTimer(snap: RtSnap, now: Now, lengthMs: Long, name: String, repeatTotal: Int, presetId: String?, start: Boolean,
                   newId: () -> String = TimerEngine::randomId): RtOutcome {
        val st = TimerEngine.add(base(snap, now), lengthMs, name, now, start, repeatTotal, presetId, newId)
        return finish(snap, st, now, touched = st.timerId)
    }

    /** SET_TIMER + SKIP_UI: start a new timer that is deleted once dismissed. */
    fun startSkipUi(snap: RtSnap, now: Now, lengthMs: Long, name: String, newId: () -> String = TimerEngine::randomId): RtOutcome {
        val st = TimerEngine.add(base(snap, now), lengthMs, name, now, true, 1, null, newId)
        val side = if (st.ok && st.timerId != null) snap.side.copy(skipUiDelete = snap.side.skipUiDelete + st.timerId) else snap.side
        return finish(snap, st, now, touched = st.timerId, side = side)
    }

    /** One of pause / resume / reset / delete / addMinute / dismiss / restart / start on timer [id]. */
    fun timerOp(snap: RtSnap, now: Now, id: String, op: (ClocksState, String, Now) -> Step): RtOutcome =
        finish(snap, op(base(snap, now), id, now), now, touched = id)

    fun pause(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::pause)
    fun resume(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::resume)
    fun reset(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::reset)
    fun delete(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::delete)
    fun addMinute(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::addMinute)
    fun dismiss(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::dismiss)
    fun restart(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::restart)
    fun start(snap: RtSnap, now: Now, id: String) = timerOp(snap, now, id, TimerEngine::start)

    /** Stop every RINGING timer. Refused NOT_FOUND when none rings. */
    fun dismissAllRinging(snap: RtSnap, now: Now): RtOutcome {
        val tk = ticked(snap, now)
        var s = tk.state
        val events = ArrayList(tk.events)
        var n = 0
        for (t in s.timers.toList()) {
            if (TimerEngine.current(t, now).phase != TimerPhase.RINGING) continue
            val d = TimerEngine.dismiss(s, t.id, now)
            if (d.ok) n++
            events += d.events
            s = d.state
        }
        val step = Step(s, emptyList(), if (n > 0) null else Refusal.NOT_FOUND, null)
        return finish(snap, step, now, extraEvents = events)
    }

    /** rename / edit take no `now` in E1: tick first, keep the tick's events. */
    fun rename(snap: RtSnap, now: Now, id: String, name: String): RtOutcome {
        val tk = ticked(snap, now)
        return finish(snap, TimerEngine.rename(tk.state, id, name), now, touched = id, extraEvents = tk.events)
    }

    fun edit(snap: RtSnap, now: Now, id: String, lengthMs: Long, name: String, repeatTotal: Int): RtOutcome {
        val tk = ticked(snap, now)
        return finish(snap, TimerEngine.edit(tk.state, id, lengthMs, name, repeatTotal), now, touched = id, extraEvents = tk.events)
    }

    fun repeatLast(snap: RtSnap, now: Now, newId: () -> String = TimerEngine::randomId): RtOutcome {
        val st = TimerEngine.repeatLast(base(snap, now), now, newId)
        return finish(snap, st, now, touched = st.timerId)
    }

    // ------------------------------------------------------------------------------------------------ sounds

    /** id null = the defaults for timers without their own sound; else timer [id] (NOT_FOUND when absent). */
    fun setTimerSound(snap: RtSnap, now: Now, id: String?, s: TimerSound): RtOutcome {
        val tk = ticked(snap, now)
        val c = TimerSound.clean(s)
        if (id == null) return finish(snap, tk, now, side = snap.side.copy(defaults = c))
        if (tk.state.timer(id) == null) return finish(snap, tk.copy(refusal = Refusal.NOT_FOUND, timerId = id), now)
        return finish(snap, tk.copy(timerId = id), now, touched = id, side = snap.side.copy(sounds = snap.side.sounds + (id to c)))
    }

    // ------------------------------------------------------------------------------------------------ lists

    private fun <T> listOp(snap: RtSnap, now: Now, get: (ClocksState) -> List<T>, f: (List<T>) -> ListStep<T>,
                           put: (ClocksState, List<T>) -> ClocksState): RtOutcome {
        val tk = ticked(snap, now)
        val ls = f(get(tk.state))
        val s = if (ls.ok) put(tk.state, ls.items) else tk.state
        return finish(snap, Step(s, emptyList(), ls.refusal, ls.id), now, extraEvents = tk.events)
    }

    private val presetsOf: (ClocksState) -> List<com.lulabs.wakelu.clocks.timer.Preset> = { it.presets }
    private val putPresets: (ClocksState, List<com.lulabs.wakelu.clocks.timer.Preset>) -> ClocksState = { s, l -> s.copy(presets = l) }
    private val citiesOf: (ClocksState) -> List<String> = { it.cities }
    private val putCities: (ClocksState, List<String>) -> ClocksState = { s, l -> s.copy(cities = l) }

    fun addPreset(snap: RtSnap, now: Now, lengthMs: Long, name: String, newId: () -> String = TimerEngine::randomId) =
        listOp(snap, now, presetsOf, { Presets.add(it, lengthMs, name, newId) }, putPresets)
    fun renamePreset(snap: RtSnap, now: Now, id: String, name: String) = listOp(snap, now, presetsOf, { Presets.rename(it, id, name) }, putPresets)
    fun deletePreset(snap: RtSnap, now: Now, id: String) = listOp(snap, now, presetsOf, { Presets.delete(it, id) }, putPresets)
    fun movePreset(snap: RtSnap, now: Now, id: String, toIndex: Int) = listOp(snap, now, presetsOf, { Presets.move(it, id, toIndex) }, putPresets)

    fun setCities(snap: RtSnap, now: Now, keys: List<String>) = listOp(snap, now, citiesOf, { ListStep(CityKeys.sanitize(keys)) }, putCities)
    fun addCity(snap: RtSnap, now: Now, key: String) = listOp(snap, now, citiesOf, { CityKeys.add(it, key) }, putCities)
    fun removeCity(snap: RtSnap, now: Now, key: String) = listOp(snap, now, citiesOf, { CityKeys.remove(it, key) }, putCities)
    fun moveCity(snap: RtSnap, now: Now, key: String, toIndex: Int) = listOp(snap, now, citiesOf, { CityKeys.move(it, key, toIndex) }, putCities)

    // ------------------------------------------------------------------------------------------------ stopwatch

    private fun swOp(snap: RtSnap, now: Now, f: (com.lulabs.wakelu.clocks.timer.StopwatchState) -> SwStep): RtOutcome {
        val tk = ticked(snap, now)
        val r = f(tk.state.stopwatch)
        val s = if (r.ok) tk.state.copy(stopwatch = r.state) else tk.state
        return finish(snap, Step(s, emptyList(), r.refusal, null), now, extraEvents = tk.events, swTouched = true)
    }

    fun swStart(snap: RtSnap, now: Now) = swOp(snap, now) { StopwatchEngine.start(it, now) }
    fun swPause(snap: RtSnap, now: Now) = swOp(snap, now) { StopwatchEngine.pause(it, now) }
    fun swResume(snap: RtSnap, now: Now) = swOp(snap, now) { StopwatchEngine.resume(it, now) }
    fun swLap(snap: RtSnap, now: Now) = swOp(snap, now) { StopwatchEngine.lap(it, now) }
    fun swReset(snap: RtSnap, now: Now) = swOp(snap, now) { StopwatchEngine.reset(it) }

    // ------------------------------------------------------------------------------------------------ hide / backup

    /** The user swiped timer [id]'s ongoing notification away. */
    fun hide(snap: RtSnap, now: Now, id: String): RtOutcome {
        val tk = ticked(snap, now)
        val t = tk.state.timer(id)
        val ok = t != null && (TimerEngine.current(t, now).phase == TimerPhase.RUNNING || t.phase == TimerPhase.PAUSED)
        val side = if (ok) snap.side.copy(hidden = snap.side.hidden + id) else snap.side
        return finish(snap, tk.copy(refusal = if (ok) null else Refusal.WRONG_PHASE, timerId = id), now, side = side)
    }

    fun hideStopwatch(snap: RtSnap, now: Now): RtOutcome = finish(snap, ticked(snap, now), now, side = snap.side.copy(swHidden = true))

    /** Backup restore (lane A2): tick, then E1's restoreFrom; warnings returned. */
    fun restore(snap: RtSnap, now: Now, section: JsonValue, mode: RestoreMode): RtOutcome {
        val tk = ticked(snap, now)
        val (s, w) = ClocksCodec.restoreFrom(section, tk.state, mode, now.wallMs)
        return finish(snap, Step(s, emptyList()), now, extraEvents = tk.events).copy(warnings = w)
    }
}
