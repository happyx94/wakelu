package com.lulabs.wakelu.clocks.ui.timer

import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 lane U1: PURE models of the Timer tab's running list (no android.*; JVM-tested in test/jvm/clocks_ui).
 * TimerActivity binds these to views; every rule a reviewer would check (what a card shows in each phase, which
 * buttons it has, which timer the header names, when the next redraw is due) lives here.
 */

/** The colour / emphasis family a card is drawn in. */
enum class CardTone { IDLE, RUNNING, PAUSED, RINGING }

/** Everything a card (or its overflow menu) can do. Each maps to one facade call in TimerActivity. */
enum class CardAction { START, PAUSE, RESUME, STOP, ADD_MINUTE, RESET, RESTART, EDIT, RENAME, SOUND, DELETE }

/**
 * One timer card at one moment.
 *  [big] = the big digits: the countdown (seconds rounded UP, so "0:00" only when done) or, while ringing, the time
 *  since it came due with a real minus sign ("−0:12"). [sample] = what the digits are auto-fitted for (stable for the
 *  round). [progress] = remaining / round length, 1 = full, 0 while ringing. [key] changes exactly when [big] changes
 *  (the ticker redraws a card only then). [endsAtWall] = wall-clock end of the current round (RUNNING only).
 */
data class TimerCard(
    val id: String,
    val tone: CardTone,
    val name: String,
    val big: String,
    val sample: String,
    val progress: Float,
    val lengthMs: Long,
    val roundMs: Long,
    val remainingMs: Long,
    val overtimeMs: Long,
    val round: Int,
    val repeatTotal: Int,
    val endsAtWall: Long?,
    val primary: CardAction,
    val buttons: List<CardAction>,
    val menu: List<CardAction>,
    val addMinuteEnabled: Boolean,
    val key: Long,
) {
    /** Show the "Round 2 of 5" line (auto-repeat timers only). */
    val showsRound: Boolean get() = repeatTotal != 1
}

/** What the tall header says: nothing running = the tab title; else the timer that needs attention first. */
enum class HeaderKind { IDLE, RUNNING, PAUSED, RINGING }

/** [timerId]/[name] = the timer named in the header (null / "" = none or unnamed); [time] = its countdown ("4:12") or
 *  overtime ("−0:12"); [count] = how many timers are in that phase (header sub-line: "+2 more"). */
data class TimerHeader(val kind: HeaderKind, val timerId: String?, val name: String, val time: String, val count: Int)

object TimerCards {
    /** U+2212 MINUS SIGN: the overtime prefix (DurationFormat.overtime uses a hyphen; the screen shows the real sign). */
    const val MINUS = "\u2212"
    /** Added to every tick delay so the redraw lands just after the second boundary, never just before it. */
    const val TICK_SLACK_MS = 12L

    fun card(t: TimerItem, now: Now): TimerCard {
        val c = TimerEngine.current(t, now)
        val tone = when (c.phase) {
            TimerPhase.IDLE -> CardTone.IDLE
            TimerPhase.RUNNING -> CardTone.RUNNING
            TimerPhase.PAUSED -> CardTone.PAUSED
            TimerPhase.RINGING -> CardTone.RINGING
        }
        val rem = if (tone == CardTone.IDLE) c.lengthMs else TimerEngine.remaining(c, now)
        val ot = if (tone == CardTone.RINGING) TimerEngine.overtime(c, now) else 0L
        val big = if (tone == CardTone.RINGING) overtimeText(ot) else DurationFormat.hms(rem)
        val sample = DigitFit.timerSample(DurationFormat.hms(maxOf(c.roundMs, rem)), if (tone == CardTone.RINGING) big else null)
        val progress = if (tone == CardTone.IDLE) 1f else TimerEngine.progress(c, now).toFloat()
        val (primary, buttons, menu) = actions(tone)
        return TimerCard(
            id = c.id, tone = tone, name = c.name, big = big, sample = sample, progress = progress,
            lengthMs = c.lengthMs, roundMs = c.roundMs, remainingMs = rem, overtimeMs = ot,
            round = c.round, repeatTotal = c.repeatTotal,
            endsAtWall = if (tone == CardTone.RUNNING) TimerEngine.dueAtWall(c, now) else null,
            primary = primary, buttons = buttons, menu = menu,
            addMinuteEnabled = when (tone) {
                CardTone.IDLE -> false
                CardTone.RINGING -> true
                else -> rem < TimerEngine.MAX_MS
            },
            key = if (tone == CardTone.RINGING) -1L - ot / 1000L else ceilSeconds(rem),
        )
    }

    /** "−0:12", "−1:00:05": floored, so it never claims more overtime than there is. */
    fun overtimeText(ms: Long): String = MINUS + DurationFormat.hms(if (ms < 0) 0L else ms, roundUp = false)

    /** (primary, row buttons, overflow) per phase. The primary is the big round button inside the progress ring. */
    fun actions(tone: CardTone): Triple<CardAction, List<CardAction>, List<CardAction>> = when (tone) {
        CardTone.IDLE -> Triple(CardAction.START, listOf(CardAction.EDIT, CardAction.DELETE), listOf(CardAction.RENAME, CardAction.SOUND))
        CardTone.RUNNING -> Triple(CardAction.PAUSE, listOf(CardAction.ADD_MINUTE, CardAction.RESET),
            listOf(CardAction.RENAME, CardAction.SOUND, CardAction.DELETE))
        CardTone.PAUSED -> Triple(CardAction.RESUME, listOf(CardAction.ADD_MINUTE, CardAction.RESET),
            listOf(CardAction.RENAME, CardAction.SOUND, CardAction.DELETE))
        CardTone.RINGING -> Triple(CardAction.STOP, listOf(CardAction.ADD_MINUTE, CardAction.RESTART),
            listOf(CardAction.RENAME, CardAction.SOUND, CardAction.DELETE))
    }

    /** List order on screen: newest on top (created later first; equal times: later in the stored list first). */
    fun order(timers: List<TimerItem>): List<TimerItem> =
        timers.withIndex()
            .sortedWith(compareByDescending<IndexedValue<TimerItem>> { it.value.createdWall }.thenByDescending { it.index })
            .map { it.value }

    /**
     * The header: any RINGING timer wins (the one ringing longest; ties -> earlier in the stored list), then the
     * RUNNING timer that ends first (ties -> earlier in the stored list, like TimerEngine.nextDue), then PAUSED (the
     * newest), else IDLE (the tab title). Phases are read at [now] (a round that just ended counts as ringing).
     */
    fun header(state: ClocksState, now: Now): TimerHeader {
        val cur = state.timers.map { TimerEngine.current(it, now) }
        val ringing = cur.filter { it.phase == TimerPhase.RINGING }
        if (ringing.isNotEmpty()) {
            var best = ringing[0]
            var bestOt = TimerEngine.overtime(best, now)
            for (t in ringing.drop(1)) { val o = TimerEngine.overtime(t, now); if (o > bestOt) { best = t; bestOt = o } }
            return TimerHeader(HeaderKind.RINGING, best.id, best.name, overtimeText(bestOt), ringing.size)
        }
        val running = cur.filter { it.phase == TimerPhase.RUNNING }
        if (running.isNotEmpty()) {
            var best = running[0]
            var bestRem = TimerEngine.remaining(best, now)
            for (t in running.drop(1)) { val r = TimerEngine.remaining(t, now); if (r < bestRem) { best = t; bestRem = r } }
            return TimerHeader(HeaderKind.RUNNING, best.id, best.name, DurationFormat.hms(bestRem), running.size)
        }
        val paused = order(cur.filter { it.phase == TimerPhase.PAUSED })
        if (paused.isNotEmpty()) {
            val p = paused[0]
            return TimerHeader(HeaderKind.PAUSED, p.id, p.name, DurationFormat.hms(p.remainingMs), paused.size)
        }
        return TimerHeader(HeaderKind.IDLE, null, "", "", state.timers.size)
    }

    /**
     * Milliseconds until any digit on the Timer tab changes (a running countdown's shown second, a ringing timer's
     * overtime second), + [TICK_SLACK_MS]; null when nothing counts (no ticker at all: idle / paused timers only).
     */
    fun tickDelayMs(state: ClocksState, now: Now): Long? {
        var best: Long? = null
        for (t in state.timers) {
            val c = TimerEngine.current(t, now)
            val d = when (c.phase) {
                TimerPhase.RUNNING -> { val r = TimerEngine.remaining(c, now); if (r <= 0L) 1L else ((r - 1L) % 1000L) + 1L }
                TimerPhase.RINGING -> 1000L - (TimerEngine.overtime(c, now) % 1000L)
                else -> null
            } ?: continue
            if (best == null || d < best) best = d
        }
        return best?.let { it + TICK_SLACK_MS }
    }

    /** Whole seconds shown for [ms] by the countdown rule (rounded up; 0 for <= 0). */
    fun ceilSeconds(ms: Long): Long = if (ms <= 0L) 0L else (ms + 999L) / 1000L

    /** A Now for a ticker frame: the same boot as [base] (a process never outlives a reboot), the clocks read now. Saves a
     *  Settings.Global read per frame (Clocks.now reads BOOT_COUNT); [base] is refreshed from Clocks.now on every state
     *  change and onStart. */
    fun frameNow(base: Now, elapsedMs: Long, wallMs: Long): Now = Now(elapsedMs, wallMs, base.bootId)

    /** How many timers are ringing at [now] ("Stop all" shows from 2). */
    fun ringingCount(state: ClocksState, now: Now): Int = state.timers.count { TimerEngine.current(it, now).phase == TimerPhase.RINGING }
}
