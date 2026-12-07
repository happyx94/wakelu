package com.lulabs.wakelu.clocks.timer

import com.lulabs.wakelu.backup.Rules
import java.util.UUID

/*
 * Wakelu 0.4 "Clocks" (lane E1): timers (SPEC §3). PURE KOTLIN. Immutable data + pure transitions
 * `(state, now, action) -> Step(state', events)`; the Android layer (lane A) persists [ClocksState], arms one exact
 * wake-up at [TimerEngine.nextDue] and turns [TimerEvent.Done] into sound / notifications.
 *
 * Time base: see TimeBase.kt. A RUNNING timer stores the remaining time measured at its [TimerItem.anchor]; nothing is
 * ever decremented by ticks, so the remaining time cannot drift however often (or rarely) the app looks at it.
 *
 * Every transition that takes a [Now] first runs [TimerEngine.tick] at that moment, so an action never works on a
 * stale state (e.g. "pause" arriving 5 ms after the timer came due finds it RINGING and is refused with WRONG_PHASE).
 * Its [Step.events] then carry the Done events of that implicit tick: the caller must process the events of EVERY
 * step (ring / beep), not only those of explicit ticks. A refused step still returns the ticked state.
 */

/** Phase of one timer. */
enum class TimerPhase {
    /** Set but not started (or reset / dismissed): remaining = full length. */
    IDLE,
    /** Counting down: remaining is measured from [TimerItem.anchor]. */
    RUNNING,
    /** Stopped part-way: [TimerItem.remainingMs] is frozen. */
    PAUSED,
    /** Came due (last round): rings until dismissed, restarted, +1 min'd, reset or deleted. */
    RINGING,
}

/**
 * One timer. Invariants (kept by [TimerEngine], enforced by [ClocksCodec.decode]):
 *  - [id]: 1..64 chars, no control / bidi characters, unique in the state (a uuid when made by [TimerEngine.add]).
 *  - [name]: cleaned (trimmed, <= 40 UTF-16 units, no control / bidi characters); "" = unnamed.
 *  - [lengthMs]: as set, whole seconds, 1 s .. 99:59:59 ([TimerEngine.MIN_MS] .. [TimerEngine.MAX_MS]).
 *  - IDLE: remainingMs == roundMs == lengthMs, round 1, anchor null. PAUSED: 1 <= remainingMs <= roundMs <= MAX_MS,
 *    anchor null. RUNNING: anchor != null, 1 <= remainingMs <= roundMs <= MAX_MS (remaining measured AT the anchor).
 *    RINGING: anchor = the moment it came due, remainingMs 0, 1 <= roundMs <= MAX_MS.
 *  - [ringingSinceWall] is 0 unless RINGING.
 *  - [repeatTotal]: 1 = once, 2..20 = that many rounds, 0 = until stopped; [round] 1-based, <= repeatTotal when > 0.
 */
data class TimerItem(
    val id: String,
    val name: String = "",
    val lengthMs: Long,
    val phase: TimerPhase = TimerPhase.IDLE,
    /** IDLE: = lengthMs. PAUSED: remaining when paused. RUNNING: remaining AT [anchor]. RINGING: 0. */
    val remainingMs: Long = lengthMs,
    /** Length of the current round including +1 min additions: the progress ring's denominator. */
    val roundMs: Long = lengthMs,
    /** RUNNING: when [remainingMs] was measured. RINGING: the moment it came due. Otherwise null. */
    val anchor: Anchor? = null,
    /** RINGING: wall-clock time it came due (display only: "Done at 2:05 PM"); 0 otherwise. Overtime is measured
     *  from [anchor], never from this. */
    val ringingSinceWall: Long = 0L,
    val repeatTotal: Int = 1,
    val round: Int = 1,
    /** Wall-clock time it was added (display / sorting only). */
    val createdWall: Long = 0L,
    /** The preset it was started from, if any (display only; the preset may since have been deleted). */
    val presetId: String? = null,
) {
    /** True for an auto-repeat timer (2..20 rounds or until stopped). */
    val repeating: Boolean get() = repeatTotal != 1
}

/** The last timer that finished (for "Repeat last timer" / the ring screen's "Restart"). */
data class LastTimer(
    val lengthMs: Long,
    val name: String = "",
    val repeatTotal: Int = 1,
    /** The timer it came from (it may since have been deleted). */
    val timerId: String? = null,
)

/** What a tick (explicit or implicit) found. */
sealed class TimerEvent {
    /**
     * Timer [id] passed one or more round ends since it was last looked at. Exactly ONE event per timer per tick:
     * rounds [firstRound]..[round] all ended (more than one only when the app could not look in time, e.g. the phone
     * was off — the runtime should then ring / beep once). [final] = the last round ended and the timer is now
     * RINGING (ring normally); otherwise an auto-repeat round ended and the next round is already RUNNING, started AT
     * the round end so rounds never drift (beep <= 5 s, SPEC §3). [dueElapsedMs] / [dueWallMs] = when round [round]
     * ended, in the current boot's elapsed time base / the current wall clock (dueElapsedMs may be negative when it
     * ended before this boot).
     */
    data class Done(
        val id: String,
        val round: Int,
        val final: Boolean,
        val firstRound: Int = round,
        val dueElapsedMs: Long = 0L,
        val dueWallMs: Long = 0L,
    ) : TimerEvent() {
        /** How many round ends this event covers (>= 1). */
        val rounds: Int get() = round - firstRound + 1
    }
}

/** Why an action was not applied (state unchanged apart from the implicit tick). Shared by every clocks engine. */
enum class Refusal {
    /** No timer / preset / city with that id. */
    NOT_FOUND,
    /** The action does not apply in the current phase (e.g. pause an IDLE timer, lap a paused stopwatch). */
    WRONG_PHASE,
    /** A list is full (20 timers, 24 presets, 30 cities). */
    TOO_MANY,
    /** Length not whole seconds in 1 s .. 99:59:59. */
    BAD_LENGTH,
    /** repeatTotal not 0 / 1..20. */
    BAD_REPEAT,
    /** "Repeat last" with nothing finished yet. */
    NOTHING_TO_REPEAT,
    /** Same preset (length + name) or city already there; [Step.timerId] / [ListStep.id] = the existing one. */
    DUPLICATE,
    /** +1 min with the remaining time already at 99:59:59. */
    AT_MAX,
    /** 999 laps already. */
    LAP_LIMIT,
    /** Move to an index outside the list. */
    BAD_INDEX,
    /** The id source gave an unusable / colliding id three times, or a key is malformed. */
    BAD_ID,
}

/** Result of a timer transition: the new state, the Done events of the (implicit) tick, why it was refused (null =
 *  applied) and the timer it concerned (the new id for add / repeatLast). */
data class Step(
    val state: ClocksState,
    val events: List<TimerEvent> = emptyList(),
    val refusal: Refusal? = null,
    val timerId: String? = null,
) {
    val ok: Boolean get() = refusal == null
}

/** The next moment the scheduler must wake up for timer [timerId]: in [inMs] ms (0 = a round already ended — tick
 *  now), i.e. at [atElapsedMs] on the elapsed clock (ELAPSED_REALTIME_WAKEUP) / about [atWallMs] wall time. */
data class Due(val timerId: String, val inMs: Long, val atElapsedMs: Long, val atWallMs: Long)

/** Pure timer transitions over [ClocksState]. */
object TimerEngine {
    const val MIN_MS = 1_000L
    /** 99:59:59. */
    const val MAX_MS = 359_999_000L
    const val MAX_TIMERS = 20
    const val NAME_MAX = 40
    const val ID_MAX = 64
    const val MAX_REPEAT = 20
    /** [TimerItem.repeatTotal] value for "until stopped". */
    const val UNTIL_STOPPED = 0
    const val ADD_MINUTE_MS = 60_000L
    /** Default ringing timeout (like alarms, SPEC §3). */
    const val DEFAULT_RING_TIMEOUT_MS = 300_000L

    fun lengthOk(ms: Long): Boolean = ms in MIN_MS..MAX_MS && ms % 1000L == 0L
    fun repeatOk(n: Int): Boolean = n == UNTIL_STOPPED || n in 1..MAX_REPEAT

    /** Ids (timers, presets, lastFinished.timerId): 1..64 chars, no surrounding spaces, no control / bidi characters,
     *  no lone surrogates. */
    fun idOk(id: String): Boolean =
        id.isNotEmpty() && id.length <= ID_MAX && id.trim() == id && id.none { Rules.badChar(it) } && !Rules.hasLoneSurrogate(id)

    /** A timer / preset name as stored: line breaks -> spaces, control / bidi characters dropped, trimmed, <= 40 units
     *  (cut at a code-point boundary). Never null. */
    fun cleanName(raw: String): String = Rules.repairLabel(raw, NAME_MAX)

    fun randomId(): String = UUID.randomUUID().toString()

    fun find(state: ClocksState, id: String): TimerItem? = state.timers.firstOrNull { it.id == id }

    // ------------------------------------------------------------------------------------------------ reading

    /** [t] as it is at [now] (round ends applied, like a tick, without events). Only RUNNING timers change. */
    fun current(t: TimerItem, now: Now): TimerItem = advance(t, now).item

    /** Remaining time of the current round at [now], >= 0 (0 while RINGING). Exact to the ms. */
    fun remaining(t: TimerItem, now: Now): Long = when (t.phase) {
        TimerPhase.IDLE, TimerPhase.PAUSED -> t.remainingMs
        TimerPhase.RINGING -> 0L
        TimerPhase.RUNNING -> {
            val c = advance(t, now).item
            if (c.phase == TimerPhase.RUNNING) runningLeft(c, now) else 0L
        }
    }

    /** How long it has been ringing (time since it came due) at [now]; 0 unless RINGING. */
    fun overtime(t: TimerItem, now: Now): Long {
        val c = current(t, now)
        val a = c.anchor
        return if (c.phase == TimerPhase.RINGING && a != null) Clock.elapsedSince(a, now) else 0L
    }

    /** Remaining / round length in 0.0..1.0 (1.0 = full; 0.0 when ringing): the progress ring. */
    fun progress(t: TimerItem, now: Now): Double {
        val c = current(t, now)
        if (c.phase == TimerPhase.RINGING || c.roundMs <= 0) return 0.0
        val r = remaining(c, now).toDouble() / c.roundMs.toDouble()
        return if (r < 0.0) 0.0 else if (r > 1.0) 1.0 else r
    }

    /** End of the current round on the elapsed clock of the anchor's boot (RUNNING only, else null). Meaningful for
     *  AlarmManager only after [ClocksEngine.rebase] to the current boot; [nextDue] is the safe choice. */
    fun dueAtElapsed(t: TimerItem): Long? {
        val a = t.anchor ?: return null
        return if (t.phase == TimerPhase.RUNNING) Clock.satAdd(a.elapsedMs, t.remainingMs) else null
    }

    /** Estimated wall-clock end of the current round from the anchor's wall reading (RUNNING only). Prefer the
     *  [now] overload: it follows wall-clock changes since the anchor. */
    fun dueAtWall(t: TimerItem): Long? {
        val a = t.anchor ?: return null
        return if (t.phase == TimerPhase.RUNNING) Clock.satAdd(a.wallMs, t.remainingMs) else null
    }

    /** Wall-clock end of the current round as seen at [now] (`now.wallMs + remaining`), null unless running at [now]. */
    fun dueAtWall(t: TimerItem, now: Now): Long? {
        val c = current(t, now)
        return if (c.phase == TimerPhase.RUNNING) Clock.satAdd(now.wallMs, runningLeft(c, now)) else null
    }

    /**
     * What the scheduler arms: the earliest round end among RUNNING timers (ties -> earlier in the list), or null when
     * nothing runs. A timer whose round already ended without a tick gives inMs = 0 (tick now), so an un-ticked state
     * can never hide a due timer.
     */
    fun nextDue(state: ClocksState, now: Now): Due? {
        var best: Due? = null
        for (t in state.timers) {
            if (t.phase != TimerPhase.RUNNING) continue
            val adv = advance(t, now)
            val inMs = when {
                adv.done != null -> 0L
                adv.item.phase == TimerPhase.RUNNING -> runningLeft(adv.item, now)
                else -> continue
            }
            if (best == null || inMs < best.inMs) best = Due(t.id, inMs, Clock.satAdd(now.elapsedMs, inMs), Clock.satAdd(now.wallMs, inMs))
        }
        return best
    }

    /** True when [t] is RINGING at [now] and has rung for at least [timeoutMs]: the runtime then stops the sound,
     *  posts the "Timer done" missed notification and dismisses it (SPEC §3). */
    fun ringTimedOut(t: TimerItem, now: Now, timeoutMs: Long = DEFAULT_RING_TIMEOUT_MS): Boolean {
        val c = current(t, now)
        return c.phase == TimerPhase.RINGING && overtime(c, now) >= timeoutMs
    }

    /** Ids of every timer for which [ringTimedOut] holds, in list order. */
    fun timedOut(state: ClocksState, now: Now, timeoutMs: Long = DEFAULT_RING_TIMEOUT_MS): List<String> =
        state.timers.filter { ringTimedOut(it, now, timeoutMs) }.map { it.id }

    // ------------------------------------------------------------------------------------------------ tick

    /**
     * Apply every round end up to [now] (inclusive: a round ending exactly at now counts). RUNNING -> RINGING after
     * the last round, or -> the next round RUNNING (anchored AT the round end) while rounds are left. One
     * [TimerEvent.Done] per timer that passed a round end, in list order. [ClocksState.lastFinished] becomes the timer
     * that came due last (latest due moment; ties -> later in the list) among those that went RINGING in this tick.
     * Returns the same state instance when nothing changed.
     */
    fun tick(state: ClocksState, now: Now): Step {
        var changed = false
        val events = ArrayList<TimerEvent>()
        var last: TimerItem? = null
        var lastSince = Long.MAX_VALUE
        val out = ArrayList<TimerItem>(state.timers.size)
        for (t in state.timers) {
            val adv = advance(t, now)
            val d = adv.done
            if (d == null) { out += t; continue }
            changed = true
            out += adv.item
            events += d
            if (d.final && adv.since <= lastSince) { last = adv.item; lastSince = adv.since }
        }
        if (!changed) return Step(state)
        val l = last
        val lf = if (l != null) LastTimer(l.lengthMs, l.name, l.repeatTotal, l.id) else state.lastFinished
        return Step(state.copy(timers = out, lastFinished = lf), events)
    }

    // ------------------------------------------------------------------------------------------------ actions

    /**
     * Add a timer of [lengthMs] (whole seconds, 1 s..99:59:59) named [name] (cleaned), RUNNING from [now] when [start]
     * else IDLE, with [repeatTotal] rounds (1 once, 2..20, 0 until stopped). Refused: BAD_LENGTH, BAD_REPEAT, TOO_MANY
     * (20 timers), BAD_ID (the id source failed 3 times). [Step.timerId] = the new id. [presetId] is kept only when it
     * is a valid id.
     */
    fun add(
        state: ClocksState, lengthMs: Long, name: String, now: Now, start: Boolean = true, repeatTotal: Int = 1,
        presetId: String? = null, newId: () -> String = ::randomId,
    ): Step {
        val tk = tick(state, now)
        val s = tk.state
        if (!lengthOk(lengthMs)) return tk.copy(refusal = Refusal.BAD_LENGTH)
        if (!repeatOk(repeatTotal)) return tk.copy(refusal = Refusal.BAD_REPEAT)
        if (s.timers.size >= MAX_TIMERS) return tk.copy(refusal = Refusal.TOO_MANY)
        val id = freshId(s, newId) ?: return tk.copy(refusal = Refusal.BAD_ID)
        val t = TimerItem(
            id = id, name = cleanName(name), lengthMs = lengthMs,
            phase = if (start) TimerPhase.RUNNING else TimerPhase.IDLE,
            anchor = if (start) Anchor.of(now) else null,
            repeatTotal = repeatTotal, createdWall = now.wallMs,
            presetId = presetId?.takeIf { idOk(it) },
        )
        return tk.copy(state = s.copy(timers = s.timers + t), timerId = id)
    }

    /** IDLE -> RUNNING from the full length, round 1. Anything else: WRONG_PHASE (use [resume] / [restart]). */
    fun start(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t ->
        if (t.phase != TimerPhase.IDLE) null
        else t.copy(phase = TimerPhase.RUNNING, remainingMs = t.lengthMs, roundMs = t.lengthMs, round = 1, anchor = Anchor.of(now))
    }

    /** RUNNING -> PAUSED with the remaining time frozen. */
    fun pause(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t ->
        if (t.phase != TimerPhase.RUNNING) null
        else t.copy(phase = TimerPhase.PAUSED, remainingMs = runningLeft(t, now), anchor = null)
    }

    /** PAUSED -> RUNNING from [now]. */
    fun resume(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t ->
        if (t.phase != TimerPhase.PAUSED) null
        else t.copy(phase = TimerPhase.RUNNING, anchor = Anchor.of(now))
    }

    /** Any phase -> IDLE at the full length, round 1 (an IDLE timer is unchanged; still ok). */
    fun reset(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t -> idle(t) }

    /** Remove the timer (any phase). */
    fun delete(state: ClocksState, id: String, now: Now): Step {
        val tk = tick(state, now)
        val s = tk.state
        val i = s.timers.indexOfFirst { it.id == id }
        if (i < 0) return tk.copy(refusal = Refusal.NOT_FOUND, timerId = id)
        return tk.copy(state = s.copy(timers = s.timers.filterIndexed { k, _ -> k != i }), timerId = id)
    }

    /**
     * +1 min: RUNNING / PAUSED -> remaining + 60 s (capped at 99:59:59; AT_MAX when already there); RINGING -> RUNNING
     * with 60 s left from [now] (Google Clock behaviour; the round number stays). The round length grows with it.
     * IDLE: WRONG_PHASE.
     */
    fun addMinute(state: ClocksState, id: String, now: Now): Step {
        val tk = tick(state, now)
        val s = tk.state
        val i = s.timers.indexOfFirst { it.id == id }
        if (i < 0) return tk.copy(refusal = Refusal.NOT_FOUND, timerId = id)
        val t = s.timers[i]
        val nt = when (t.phase) {
            TimerPhase.IDLE -> return tk.copy(refusal = Refusal.WRONG_PHASE, timerId = id)
            TimerPhase.RINGING -> t.copy(phase = TimerPhase.RUNNING, remainingMs = ADD_MINUTE_MS, roundMs = ADD_MINUTE_MS,
                anchor = Anchor.of(now), ringingSinceWall = 0L)
            TimerPhase.RUNNING, TimerPhase.PAUSED -> {
                val left = if (t.phase == TimerPhase.RUNNING) runningLeft(t, now) else t.remainingMs
                if (left >= MAX_MS) return tk.copy(refusal = Refusal.AT_MAX, timerId = id)
                val nl = minOf(MAX_MS, left + ADD_MINUTE_MS)
                val nr = maxOf(nl, minOf(MAX_MS, t.roundMs + ADD_MINUTE_MS))
                if (t.phase == TimerPhase.RUNNING) t.copy(remainingMs = nl, roundMs = nr, anchor = Anchor.of(now))
                else t.copy(remainingMs = nl, roundMs = nr)
            }
        }
        return tk.copy(state = s.copy(timers = s.timers.replacedAt(i, nt)), timerId = id)
    }

    /** Rename (any phase); the name is cleaned ([cleanName]). No time involved, so no tick and no events. */
    fun rename(state: ClocksState, id: String, name: String): Step {
        val i = state.timers.indexOfFirst { it.id == id }
        if (i < 0) return Step(state, refusal = Refusal.NOT_FOUND, timerId = id)
        return Step(state.copy(timers = state.timers.replacedAt(i, state.timers[i].copy(name = cleanName(name)))), timerId = id)
    }

    /** Change an IDLE timer's length / name / rounds (WRONG_PHASE otherwise; BAD_LENGTH / BAD_REPEAT). No tick. */
    fun edit(state: ClocksState, id: String, lengthMs: Long, name: String, repeatTotal: Int): Step {
        val i = state.timers.indexOfFirst { it.id == id }
        if (i < 0) return Step(state, refusal = Refusal.NOT_FOUND, timerId = id)
        val t = state.timers[i]
        if (t.phase != TimerPhase.IDLE) return Step(state, refusal = Refusal.WRONG_PHASE, timerId = id)
        if (!lengthOk(lengthMs)) return Step(state, refusal = Refusal.BAD_LENGTH, timerId = id)
        if (!repeatOk(repeatTotal)) return Step(state, refusal = Refusal.BAD_REPEAT, timerId = id)
        val nt = t.copy(name = cleanName(name), lengthMs = lengthMs, remainingMs = lengthMs, roundMs = lengthMs, repeatTotal = repeatTotal)
        return Step(state.copy(timers = state.timers.replacedAt(i, nt)), timerId = id)
    }

    /** RINGING -> IDLE at the full length ("repeat last" already remembers it from the moment it came due). */
    fun dismiss(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t ->
        if (t.phase != TimerPhase.RINGING) null else idle(t)
    }

    /** RINGING / IDLE -> RUNNING from the full length, round 1, from [now] (the ring screen's "Restart").
     *  RUNNING / PAUSED: WRONG_PHASE. */
    fun restart(state: ClocksState, id: String, now: Now): Step = act(state, id, now) { t ->
        if (t.phase != TimerPhase.RINGING && t.phase != TimerPhase.IDLE) null
        else idle(t).copy(phase = TimerPhase.RUNNING, anchor = Anchor.of(now))
    }

    /**
     * "Repeat last timer": restart the last finished timer when it is still in the list and IDLE or RINGING; otherwise
     * add a new RUNNING timer with its length / name / rounds. NOTHING_TO_REPEAT when nothing has finished yet; add's
     * refusals apply. [Step.timerId] = the timer that now runs.
     */
    fun repeatLast(state: ClocksState, now: Now, newId: () -> String = ::randomId): Step {
        val tk = tick(state, now)
        val s = tk.state
        val lf = s.lastFinished ?: return tk.copy(refusal = Refusal.NOTHING_TO_REPEAT)
        val i = if (lf.timerId == null) -1 else s.timers.indexOfFirst { it.id == lf.timerId }
        if (i >= 0) {
            val t = s.timers[i]
            if (t.phase == TimerPhase.IDLE || t.phase == TimerPhase.RINGING) {
                val nt = idle(t).copy(phase = TimerPhase.RUNNING, anchor = Anchor.of(now))
                return tk.copy(state = s.copy(timers = s.timers.replacedAt(i, nt)), timerId = t.id)
            }
        }
        val r = add(s, lf.lengthMs, lf.name, now, start = true, repeatTotal = lf.repeatTotal, newId = newId)
        return r.copy(events = tk.events + r.events)
    }

    // ------------------------------------------------------------------------------------------------ internals

    private class Adv(val item: TimerItem, val done: TimerEvent.Done?, val since: Long)

    private fun TimerItem.unchanged() = Adv(this, null, 0L)

    /**
     * Round ends of a RUNNING timer up to [now]. Round ends lie at anchor + R, + R + L, + R + 2L, ... (R = remaining at
     * the anchor, L = lengthMs); k = how many lie at or before now (capped at the rounds left). The anchor moves to the
     * last of them (exact shift in the anchor's own time base), so the next round starts AT the round end.
     */
    private fun advance(t: TimerItem, now: Now): Adv {
        if (t.phase != TimerPhase.RUNNING) return t.unchanged()
        val a = t.anchor ?: return t.unchanged()
        val e = Clock.elapsedSince(a, now)
        val r = t.remainingMs
        if (e < r) return t.unchanged()
        val len = if (t.lengthMs > 0) t.lengthMs else MIN_MS
        val left: Long = if (t.repeatTotal == UNTIL_STOPPED) Long.MAX_VALUE else maxOf(0L, (t.repeatTotal - t.round).toLong())
        val possible = 1L + (e - r) / len
        val k = if (possible > left) left + 1 else possible
        val shift = r + (k - 1) * len
        val since = e - shift
        val na = Clock.shift(a, shift)
        val lastRound = t.round.toLong() + k - 1
        val final = t.repeatTotal != UNTIL_STOPPED && k == left + 1
        val dueWall = Clock.satSub(now.wallMs, since)
        val item = if (final) {
            t.copy(phase = TimerPhase.RINGING, remainingMs = 0L, roundMs = if (k == 1L) t.roundMs else len, anchor = na,
                ringingSinceWall = dueWall, round = clampInt(lastRound))
        } else {
            t.copy(remainingMs = len, roundMs = len, anchor = na, round = clampInt(lastRound + 1))
        }
        val done = TimerEvent.Done(t.id, clampInt(lastRound), final, t.round, Clock.satSub(now.elapsedMs, since), dueWall)
        return Adv(item, done, since)
    }

    private fun clampInt(v: Long): Int = if (v > Int.MAX_VALUE) Int.MAX_VALUE else v.toInt()

    /** Remaining of a RUNNING timer whose round has not ended at [now] (> 0 after a tick). */
    private fun runningLeft(t: TimerItem, now: Now): Long {
        val a = t.anchor ?: return t.remainingMs
        val left = t.remainingMs - Clock.elapsedSince(a, now)
        return if (left < 0) 0L else left
    }

    private fun idle(t: TimerItem): TimerItem = t.copy(phase = TimerPhase.IDLE, remainingMs = t.lengthMs, roundMs = t.lengthMs,
        anchor = null, ringingSinceWall = 0L, round = 1)

    /** Tick, find [id], apply [f] (null = WRONG_PHASE). */
    private inline fun act(state: ClocksState, id: String, now: Now, f: (TimerItem) -> TimerItem?): Step {
        val tk = tick(state, now)
        val s = tk.state
        val i = s.timers.indexOfFirst { it.id == id }
        if (i < 0) return tk.copy(refusal = Refusal.NOT_FOUND, timerId = id)
        val nt = f(s.timers[i]) ?: return tk.copy(refusal = Refusal.WRONG_PHASE, timerId = id)
        return tk.copy(state = s.copy(timers = s.timers.replacedAt(i, nt)), timerId = id)
    }

    private fun freshId(s: ClocksState, newId: () -> String): String? {
        repeat(3) {
            val id = newId()
            if (idOk(id) && s.timers.none { it.id == id }) return id
        }
        return null
    }
}

internal fun <T> List<T>.replacedAt(i: Int, v: T): List<T> {
    val out = ArrayList(this)
    out[i] = v
    return out
}
