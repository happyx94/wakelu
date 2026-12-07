package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): what another app's AlarmClock timer intent means (RESEARCH Q5). PURE
 * (JVM-tested); ClocksIntentActivity reads the extras and carries the plan out.
 *  - SET_TIMER without EXTRA_LENGTH -> open the Timer tab (SKIP_UI is ignored, per the reference).
 *  - SET_TIMER with a length (seconds; the reference says 1..86400, we accept up to our 99:59:59 max) -> start a timer
 *    ("This action always starts the timer"). An identical unused (IDLE, same length + name) timer is re-used, except
 *    with SKIP_UI: that timer is new and is deleted after it is dismissed (so a user's own timer is never deleted).
 *  - A length that is present but not a whole number of seconds in range -> refused (toast; nothing changes).
 *  - SHOW_TIMERS -> the Timer tab.
 *  - DISMISS_TIMER: a data URI naming one of our ringing timers (RtCodes.timerUri) -> that one; no / unknown URI ->
 *    every ringing timer ("If no data URI is provided, dismiss all expired timers").
 */
sealed class TimerIntentPlan {
    object OpenTimers : TimerIntentPlan()
    data class Start(val lengthMs: Long, val name: String, val skipUi: Boolean, val reuseId: String?) : TimerIntentPlan()
    object DismissAll : TimerIntentPlan()
    data class DismissOne(val id: String) : TimerIntentPlan()
    data class Refuse(val why: String) : TimerIntentPlan()
}

object TimerIntentRules {
    const val ACTION_SET_TIMER = "android.intent.action.SET_TIMER"
    const val ACTION_SHOW_TIMERS = "android.intent.action.SHOW_TIMERS"
    const val ACTION_DISMISS_TIMER = "android.intent.action.DISMISS_TIMER"
    const val MAX_SECONDS = TimerEngine.MAX_MS / 1000L

    /** EXTRA_LENGTH as ms: an Int / Long / Short / Byte, or a numeric String, of whole seconds 1..[MAX_SECONDS];
     *  anything else (incl. a fractional Double) -> null. */
    fun lengthMs(v: Any?): Long? {
        val s: Long = when (v) {
            is Int -> v.toLong()
            is Long -> v
            is Short -> v.toLong()
            is Byte -> v.toLong()
            is String -> v.trim().toLongOrNull() ?: return null
            is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong() else return null
            is Float -> if (v.toDouble() == Math.floor(v.toDouble()) && !v.isInfinite()) v.toLong() else return null
            else -> return null
        }
        if (s < 1 || s > MAX_SECONDS) return null
        return s * 1000L
    }

    fun plan(action: String?, hasLength: Boolean, length: Any?, message: String?, skipUi: Boolean, dataUri: String?,
             state: ClocksState): TimerIntentPlan = when (action) {
        ACTION_SHOW_TIMERS -> TimerIntentPlan.OpenTimers
        ACTION_DISMISS_TIMER -> {
            val id = RtCodes.idOfUri(dataUri)
            val t = if (id == null) null else state.timer(id)
            if (t != null && t.phase == TimerPhase.RINGING) TimerIntentPlan.DismissOne(t.id) else TimerIntentPlan.DismissAll
        }
        ACTION_SET_TIMER -> {
            if (!hasLength) TimerIntentPlan.OpenTimers
            else {
                val ms = lengthMs(length)
                if (ms == null) TimerIntentPlan.Refuse("length")
                else {
                    val name = TimerEngine.cleanName(message ?: "")
                    val reuse = if (skipUi) null
                    else state.timers.firstOrNull { it.phase == TimerPhase.IDLE && it.lengthMs == ms && it.name == name }?.id
                    TimerIntentPlan.Start(ms, name, skipUi, reuse)
                }
            }
        }
        else -> TimerIntentPlan.Refuse("action")
    }
}
