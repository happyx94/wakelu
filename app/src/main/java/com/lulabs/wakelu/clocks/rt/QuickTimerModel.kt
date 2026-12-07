package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.clocks.timer.TimerPhrase

/*
 * Wakelu 0.4 "Clocks" (lane A2): what the Alarm-tab quick add shows for a timer phrase. PURE (QuickAddPanel renders
 * it; tools/clocks_a2_test.sh tests it).
 *  - TimerPhrase.parse (lane E3) runs BEFORE the 0.2 alarm parser. null = not a timer phrase (also whenever an alarm
 *    word is present, even next to "timer"): the 0.2 alarm path runs unchanged.
 *  - Never guesses (the 0.2 rule): an Ask — even one holding a single choice — enables "Start timer" only after a chip
 *    is tapped; the panel never starts a timer by itself (a wakelu://add link only fills the field).
 */
object QuickTimerModel {

    sealed class Shown {
        /** "Timer · 10 min · Pasta", Start enabled. */
        data class Ready(val timer: TimerPhrase.Result.Ok) : Shown()
        /** One chip per reading; Start enabled once [picked] (one of [choices]) is set. */
        data class Choose(val choices: List<TimerPhrase.Result.Ok>, val picked: TimerPhrase.Result.Ok?) : Shown()
        /** A timer phrase that can't be started: one reason line, no Start. */
        data class Problem(val reason: TimerPhrase.FailReason) : Shown()
    }

    /** TimerPhrase.parse, guarded (it never throws by contract; a crash here must not break the alarm path). */
    fun parse(text: String): TimerPhrase.Result? = try { TimerPhrase.parse(text) } catch (t: Throwable) { null }

    /** What to show for [r] with the chip [picked] (ignored unless it is one of the current choices). */
    fun shown(r: TimerPhrase.Result?, picked: TimerPhrase.Result.Ok?): Shown? = when (r) {
        null -> null
        is TimerPhrase.Result.Ok -> Shown.Ready(r)
        is TimerPhrase.Result.Ask -> Shown.Choose(r.choices, picked?.takeIf { it in r.choices })
        is TimerPhrase.Result.Fail -> Shown.Problem(r.reason)
    }

    /** The timer "Start timer" starts; null = Start disabled (Ask without a tapped chip, Fail, not a timer). */
    fun startable(s: Shown?): TimerPhrase.Result.Ok? = when (s) {
        is Shown.Ready -> s.timer
        is Shown.Choose -> s.picked
        else -> null
    }

    /** The chip [picked] keeps after the text changes: only while the new result still offers it. */
    fun keepPick(old: TimerPhrase.Result?, new: TimerPhrase.Result?, picked: TimerPhrase.Result.Ok?): TimerPhrase.Result.Ok? =
        if (new != old || new !is TimerPhrase.Result.Ask) null else picked?.takeIf { it in new.choices }

    // ---------------------------------------------------------------- fix1 R2-N3: the "Ends at …" line ticks

    /** The length whose "Ends at …" line the preview shows: Ready, or Choose with a tapped chip; null = no Ends line. */
    fun endsLength(s: Shown?): Long? = when (s) {
        is Shown.Ready -> s.timer.lengthMs
        is Shown.Choose -> s.picked?.lengthMs
        else -> null
    }

    /** Re-render this long after a minute boundary, so the new minute is already showing. */
    const val TICK_SLACK_MS = 50L
    private const val MINUTE_MS = 60_000L

    /**
     * Ms from [nowMs] until the Ends line of a [lengthMs] timer is next re-rendered: the next minute boundary of the end
     * instant (its clock text) or of now (its today / tomorrow check flips at midnight), whichever comes first, plus
     * [TICK_SLACK_MS]. Minute boundaries are epoch-minute multiples (every UTC offset in use is a whole number of
     * minutes). Always in (TICK_SLACK_MS, 60 000 + TICK_SLACK_MS], so a tick that fires a little early simply re-arms.
     */
    fun tickDelay(nowMs: Long, lengthMs: Long): Long {
        val toEnd = MINUTE_MS - Math.floorMod(nowMs + lengthMs, MINUTE_MS)
        val toNow = MINUTE_MS - Math.floorMod(nowMs, MINUTE_MS)
        return minOf(toEnd, toNow) + TICK_SLACK_MS
    }
}
