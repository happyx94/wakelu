package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase

/** The documented invariants of [ClocksState] (Timer.kt / Stopwatch.kt / ClocksState.kt headers). Returns the list of
 *  violations (empty = valid). Used by the oracle after every step and by the codec fuzz on every decoded state. */
object Invariants {
    private fun anchorOk(a: Anchor?) = a != null && a.elapsedMs in -Anchor.LIMIT..Anchor.LIMIT && a.wallMs in -Anchor.LIMIT..Anchor.LIMIT

    fun timer(t: TimerItem): List<String> {
        val v = ArrayList<String>()
        fun need(ok: Boolean, what: String) { if (!ok) v += "timer ${t.id}: $what" }
        need(TimerEngine.idOk(t.id), "id")
        need(TimerEngine.cleanName(t.name) == t.name, "name not clean")
        need(TimerEngine.lengthOk(t.lengthMs), "lengthMs")
        need(TimerEngine.repeatOk(t.repeatTotal), "repeatTotal")
        need(t.round >= 1 && (t.repeatTotal == TimerEngine.UNTIL_STOPPED || t.round <= t.repeatTotal), "round ${t.round}/${t.repeatTotal}")
        need(t.phase == TimerPhase.RINGING || t.ringingSinceWall == 0L, "ringingSinceWall set while ${t.phase}")
        need(t.createdWall in -Anchor.LIMIT..Anchor.LIMIT, "createdWall")
        need(t.presetId == null || TimerEngine.idOk(t.presetId), "presetId")
        when (t.phase) {
            TimerPhase.IDLE -> need(t.remainingMs == t.lengthMs && t.roundMs == t.lengthMs && t.round == 1 && t.anchor == null, "IDLE fields")
            TimerPhase.PAUSED -> need(t.anchor == null && t.remainingMs in 1..t.roundMs && t.roundMs <= TimerEngine.MAX_MS, "PAUSED fields")
            TimerPhase.RUNNING -> need(anchorOk(t.anchor) && t.remainingMs in 1..t.roundMs && t.roundMs <= TimerEngine.MAX_MS, "RUNNING fields")
            TimerPhase.RINGING -> need(anchorOk(t.anchor) && t.remainingMs == 0L && t.roundMs in 1..TimerEngine.MAX_MS, "RINGING fields")
        }
        return v
    }

    fun stopwatch(sw: StopwatchState): List<String> {
        val v = ArrayList<String>()
        fun need(ok: Boolean, what: String) { if (!ok) v += "stopwatch: $what" }
        need(sw.laps.size <= StopwatchEngine.MAX_LAPS, "laps > 999")
        var prev = 0L
        for (x in sw.laps) { need(x >= prev, "laps decreasing"); prev = x }
        need(sw.accumulatedMs >= 0, "accumulated < 0")
        when (sw.phase) {
            StopwatchPhase.IDLE -> need(sw == StopwatchState(), "IDLE not empty")
            StopwatchPhase.PAUSED -> need(sw.anchor == null && sw.accumulatedMs >= (sw.laps.lastOrNull() ?: 0L), "PAUSED fields")
            StopwatchPhase.RUNNING -> need(anchorOk(sw.anchor), "RUNNING anchor")
        }
        return v
    }

    fun state(s: ClocksState): List<String> {
        val v = ArrayList<String>()
        if (s.timers.size > TimerEngine.MAX_TIMERS) v += "more than 20 timers"
        if (s.timers.map { it.id }.toSet().size != s.timers.size) v += "duplicate timer ids"
        for (t in s.timers) v += timer(t)
        if (s.presets.size > Presets.MAX) v += "more than 24 presets"
        if (s.presets.map { it.id }.toSet().size != s.presets.size) v += "duplicate preset ids"
        for ((i, p) in s.presets.withIndex()) {
            if (!TimerEngine.idOk(p.id) || !TimerEngine.lengthOk(p.lengthMs) || TimerEngine.cleanName(p.name) != p.name) v += "preset ${p.id} invalid"
            if (s.presets.subList(0, i).any { Presets.sameAs(it, p.lengthMs, p.name) }) v += "preset ${p.id} duplicates another"
        }
        s.lastFinished?.let { l ->
            if (!TimerEngine.lengthOk(l.lengthMs) || !TimerEngine.repeatOk(l.repeatTotal) || TimerEngine.cleanName(l.name) != l.name ||
                (l.timerId != null && !TimerEngine.idOk(l.timerId))) v += "lastFinished invalid"
        }
        v += stopwatch(s.stopwatch)
        if (s.cities.size > CityKeys.MAX || s.cities.toSet().size != s.cities.size || s.cities.any { !CityKeys.keyOk(it) }) v += "cities invalid"
        if (!ClocksState.tabOk(s.lastTab)) v += "lastTab"
        return v
    }
}
