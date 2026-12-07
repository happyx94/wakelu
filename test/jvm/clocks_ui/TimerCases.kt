package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.LastTimer
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.clocks.ui.timer.CardAction
import com.lulabs.wakelu.clocks.ui.timer.CardTone
import com.lulabs.wakelu.clocks.ui.timer.HeaderKind
import com.lulabs.wakelu.clocks.ui.timer.TimerCards
import com.lulabs.wakelu.clocks.ui.timer.TimerScreen
import java.util.Random

const val WALL0 = 1_762_700_000_000L
const val BOOT = 7

fun at(ms: Long): Now = Now(ms, WALL0 + ms, BOOT)

/** Add a timer through the engine (so every invariant holds); [start] = running from [t]. */
fun ClocksState.plus(id: String, lengthMs: Long, t: Long, name: String = "", start: Boolean = true, repeat: Int = 1): ClocksState {
    val st = TimerEngine.add(this, lengthMs, name, at(t), start = start, repeatTotal = repeat, newId = { id })
    check(st.ok) { "add $id refused: ${st.refusal}" }
    return st.state
}

fun ClocksState.pause(id: String, t: Long): ClocksState = TimerEngine.pause(this, id, at(t)).also { check(it.ok) }.state

const val M5 = 300_000L

fun timerCases() {
    val s1 = ClocksState(presets = emptyList()).plus("a", M5, 0L, "Pasta")
    val a = s1.timers[0]
    val c0 = TimerCards.card(a, at(0))
    R.eq("running: tone", c0.tone, CardTone.RUNNING)
    R.eq("running: big at start", c0.big, "5:00")
    R.eq("running: primary", c0.primary, CardAction.PAUSE)
    R.eq("running: buttons", c0.buttons, listOf(CardAction.ADD_MINUTE, CardAction.RESET))
    R.eq("running: menu", c0.menu, listOf(CardAction.RENAME, CardAction.SOUND, CardAction.DELETE))
    R.eq("running: progress full", c0.progress, 1f)
    R.eq("running: key = shown seconds", c0.key, 300L)
    R.eq("running: name", c0.name, "Pasta")
    R.eq("running: ends at", c0.endsAtWall, WALL0 + M5)
    R.eq("running: 0.5 s in still 5:00 (ceil)", TimerCards.card(a, at(500)).big, "5:00")
    R.eq("running: 1 s in 4:59", TimerCards.card(a, at(1000)).big, "4:59")
    R.eq("running: 1 ms left shows 0:01", TimerCards.card(a, at(M5 - 1)).big, "0:01")
    val half = TimerCards.card(a, at(M5 / 2))
    R.check("running: progress half", Math.abs(half.progress - 0.5f) < 1e-6f) { "${half.progress}" }
    R.eq("running: sample = round shape", c0.sample, "0:00")
    R.eq("running: +1 min enabled", c0.addMinuteEnabled, true)
    R.eq("running: no round line", c0.showsRound, false)

    val ring = TimerCards.card(a, at(M5))
    R.eq("due: ringing at its end", ring.tone, CardTone.RINGING)
    R.eq("ringing: big −0:00", ring.big, "\u22120:00")
    R.eq("ringing: primary Stop", ring.primary, CardAction.STOP)
    R.eq("ringing: buttons", ring.buttons, listOf(CardAction.ADD_MINUTE, CardAction.RESTART))
    R.eq("ringing: progress 0", ring.progress, 0f)
    R.eq("ringing: overtime floored", TimerCards.card(a, at(M5 + 12_900)).big, "\u22120:12")
    R.eq("ringing: sample", TimerCards.card(a, at(M5 + 12_900)).sample, "\u22120:00")
    R.eq("ringing: no ends-at", ring.endsAtWall, null)
    R.check("ringing: key differs per overtime second", TimerCards.card(a, at(M5 + 999)).key != TimerCards.card(a, at(M5 + 1000)).key) { "" }

    val sp = s1.pause("a", 61_500L)
    val p = TimerCards.card(sp.timers[0], at(200_000))
    R.eq("paused: tone", p.tone, CardTone.PAUSED)
    R.eq("paused: frozen at pause (238.5 s -> 3:59)", p.big, "3:59")
    R.eq("paused: primary Resume", p.primary, CardAction.RESUME)
    R.eq("paused: no ends-at", p.endsAtWall, null)

    val si = ClocksState(presets = emptyList()).plus("i", 90_000L, 0L, start = false)
    val ic = TimerCards.card(si.timers[0], at(50_000))
    R.eq("idle: tone", ic.tone, CardTone.IDLE)
    R.eq("idle: shows its length", ic.big, "1:30")
    R.eq("idle: primary Start", ic.primary, CardAction.START)
    R.eq("idle: buttons Edit + Delete", ic.buttons, listOf(CardAction.EDIT, CardAction.DELETE))
    R.eq("idle: +1 min disabled", ic.addMinuteEnabled, false)
    R.eq("idle: progress full", ic.progress, 1f)

    val sl = ClocksState(presets = emptyList()).plus("l", 5_400_000L, 0L)
    R.eq("long timer: sample stays h:mm:ss at 59:59 left", TimerCards.card(sl.timers[0], at(1_801_000)).sample, "0:00:00")
    R.eq("long timer: big 59:59", TimerCards.card(sl.timers[0], at(1_801_000)).big, "59:59")

    val sm = ClocksState(presets = emptyList()).plus("m", TimerEngine.MAX_MS, 0L)
    R.eq("max: +1 min disabled at 99:59:59", TimerCards.card(sm.timers[0], at(0)).addMinuteEnabled, false)
    R.eq("max: +1 min enabled 1 s later", TimerCards.card(sm.timers[0], at(1000)).addMinuteEnabled, true)
    R.eq("max: big", TimerCards.card(sm.timers[0], at(0)).big, "99:59:59")

    val sr = ClocksState(presets = emptyList()).plus("r", 30_000L, 0L, repeat = 5).plus("u", 30_000L, 0L, repeat = 0)
    R.eq("repeat 5: round line", TimerCards.card(sr.timers[0], at(0)).showsRound, true)
    R.eq("repeat until stopped: round line", TimerCards.card(sr.timers[1], at(0)).showsRound, true)
    val r2 = TimerCards.card(sr.timers[0], at(31_000))
    R.eq("repeat 5: rolls into round 2", r2.round to r2.tone, 2 to CardTone.RUNNING)

    // order: newest first; same creation time -> later in the list first
    val so = ClocksState(presets = emptyList()).plus("x", M5, 0L).plus("y", M5, 5_000L).plus("z", M5, 5_000L).plus("w", M5, 1_000L)
    R.eq("order newest on top", TimerCards.order(so.timers).map { it.id }, listOf("z", "y", "w", "x"))
    R.eq("order empty", TimerCards.order(emptyList()).size, 0)

    // header
    R.eq("header: no timers", TimerCards.header(ClocksState(), at(0)).kind, HeaderKind.IDLE)
    val hi = TimerCards.header(si, at(0))
    R.eq("header: idle timers only", hi.kind to hi.count, HeaderKind.IDLE to 1)
    val sh = ClocksState(presets = emptyList()).plus("p", 600_000L, 0L, "Tea").plus("q", 400_000L, 0L, "Pasta").plus("s", 400_000L, 0L, "Eggs")
    val h1 = TimerCards.header(sh, at(148_000))
    R.eq("header: soonest running (tie -> earlier in list)", h1.timerId, "q")
    R.eq("header: its countdown", h1.time, "4:12")
    R.eq("header: its name + count", h1.name to h1.count, "Pasta" to 3)
    val sh2 = sh.plus("k", 10_000L, 0L, "Kettle").plus("j", 20_000L, 0L, "Jam")
    val h2 = TimerCards.header(sh2, at(25_000))
    R.eq("header: ringing beats running", h2.kind, HeaderKind.RINGING)
    R.eq("header: the one ringing longest", h2.timerId, "k")
    R.eq("header: ringing count + overtime", h2.count to h2.time, 2 to "\u22120:15")
    val shp = ClocksState(presets = emptyList()).plus("a1", M5, 0L).pause("a1", 1000L).plus("a2", M5, 2000L).pause("a2", 3000L)
    val h3 = TimerCards.header(shp, at(10_000))
    R.eq("header: paused only -> newest paused", h3.kind to h3.timerId, HeaderKind.PAUSED to "a2")
    R.eq("header: paused time", h3.time, "4:59")

    // ticker
    R.eq("tick: nothing -> null", TimerCards.tickDelayMs(ClocksState(), at(0)), null)
    R.eq("tick: idle + paused only -> null", TimerCards.tickDelayMs(shp.plus("i2", M5, 0L, start = false), at(5_000)), null)
    R.eq("tick: running at a boundary -> 1 s", TimerCards.tickDelayMs(s1, at(0)), 1000L + TimerCards.TICK_SLACK_MS)
    R.eq("tick: running 250 ms in", TimerCards.tickDelayMs(s1, at(250)), 750L + TimerCards.TICK_SLACK_MS)
    R.eq("tick: ringing 300 ms over", TimerCards.tickDelayMs(s1, at(M5 + 300)), 700L + TimerCards.TICK_SLACK_MS)
    val two = ClocksState(presets = emptyList()).plus("a", M5, 0L).plus("b", M5, 400L)
    R.eq("tick: min over timers", TimerCards.tickDelayMs(two, at(1_000)), 400L + TimerCards.TICK_SLACK_MS)

    // fuzz: at now + delay the shown digits of some timer change; just before it, none do
    val rnd = Random(9901)
    var bad = 0
    var firstBad = ""
    for (i in 0 until 2000) {
        var st = ClocksState(presets = emptyList())
        val n = 1 + rnd.nextInt(4)
        for (k in 0 until n) {
            val len = (1 + rnd.nextInt(7200)) * 1000L
            st = st.plus("t$k", len, k * 1000L + rnd.nextInt(1000), repeat = if (rnd.nextInt(5) == 0) 3 else 1)
        }
        for (k in 0 until n) if (rnd.nextInt(6) == 0) {
            val ps = TimerEngine.pause(st, "t$k", at(6000L))
            if (ps.ok) st = ps.state
        }
        val now = 6000L + rnd.nextInt(8_000_000)
        val d = TimerCards.tickDelayMs(st, at(now)) ?: continue
        val edge = now + d - TimerCards.TICK_SLACK_MS
        fun keys(t: Long) = st.timers.map { TimerCards.card(it, at(t)).let { c -> c.key to c.tone } }
        val before = keys(edge - 1)
        val ok = keys(now) == before && keys(edge) != before
        if (!ok) { bad++; if (firstBad.isEmpty()) firstBad = "case $i now $now delay $d" }
    }
    R.check("tick fuzz 2000: redraw lands on the first digit change", bad == 0) { "$bad bad, first: $firstBad" }

    // misc
    R.eq("ceil 0", TimerCards.ceilSeconds(0L), 0L)
    R.eq("ceil 1 ms", TimerCards.ceilSeconds(1L), 1L)
    R.eq("ceil 1000", TimerCards.ceilSeconds(1000L), 1L)
    R.eq("ceil 1001", TimerCards.ceilSeconds(1001L), 2L)
    R.eq("ceil negative", TimerCards.ceilSeconds(-5L), 0L)
    R.eq("overtime negative -> −0:00", TimerCards.overtimeText(-5L), "\u22120:00")
    R.eq("overtime 1:02:03", TimerCards.overtimeText(3_723_000L), "\u22121:02:03")
    R.eq("frameNow keeps the boot", TimerCards.frameNow(Now(5L, 6L, 42), 100L, 200L), Now(100L, 200L, 42))
    R.eq("ringing count", TimerCards.ringingCount(sh2, at(25_000)), 2)
    R.eq("ringing phase via engine", TimerEngine.current(sh2.timers[3], at(25_000)).phase, TimerPhase.RINGING)
    R.eq("repeat-last chip hidden before a finish", TimerScreen.showRepeatLast(ClocksState()), false)
    R.eq("repeat-last chip after a finish", TimerScreen.showRepeatLast(ClocksState(lastFinished = LastTimer(M5))), true)
}
