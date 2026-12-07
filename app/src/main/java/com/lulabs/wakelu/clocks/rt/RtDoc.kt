package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.backup.JArr
import com.lulabs.wakelu.backup.JBool
import com.lulabs.wakelu.backup.JLong
import com.lulabs.wakelu.backup.JNull
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the persisted file `clocks04.json` = lane E1's ClocksCodec document plus
 * ONE namespaced key [KEY] with the runtime's own side state (E1's decoder ignores unknown keys, so E1 never sees it).
 * PURE (JVM-tested). E1's TimerItem has no sound fields, so the per-timer sound + vibrate (D-X1) lives here.
 */

/** Runtime side state next to the E1 state. All id sets / maps are pruned to the live timers on every commit. */
data class RtSide(
    /** Defaults for timers without their own entry (facade `timerSound(ctx, null)`). */
    val defaults: TimerSound = TimerSound(),
    /** Per-timer sound + vibrate (facade `timerSound(ctx, id)`); a timer without an entry uses [defaults]. */
    val sounds: Map<String, TimerSound> = emptyMap(),
    /** Timers made by another app's SET_TIMER with SKIP_UI: deleted after they are dismissed (AlarmClock reference). */
    val skipUiDelete: Set<String> = emptySet(),
    /** Running / paused timers whose notification the user swiped away: not re-posted until the user's next change to it. */
    val hidden: Set<String> = emptySet(),
    /** The stopwatch notification was swiped away (until the next stopwatch change). */
    val swHidden: Boolean = false,
    // ---- D-T3b (fix lane F1): a due timer's ring is never silently lost. Kept only while a timer is RINGING.
    /** firstSeen: the first commit that saw each RINGING timer RINGING in this boot + process (RingPlan.validMark). */
    val seen: Map<String, RtMark> = emptyMap(),
    /** RINGING timers that were audible at least once (seen inside their window with no alarm ringing): a timer that
     *  ends missed WITHOUT being in here posts a missed notification that alerts once. */
    val heard: Set<String> = emptySet(),
    /** An alarm was ringing at the last commit that saw a RINGING timer (the queue-empty edge sets [quiet]). */
    val alarmOn: Boolean = false,
    /** quietEnd: when the alarm queue was last seen empty again (elapsed + bootCount; another boot = invalid). */
    val quiet: RtMark? = null,
) {
    fun soundOf(id: String?): TimerSound = if (id == null) defaults else sounds[id] ?: defaults
}

/** A moment on one boot's elapsed clock ([bootId] = Settings.Global.BOOT_COUNT, as in E1's Now). */
data class RtMark(val elapsedMs: Long, val bootId: Int) {
    companion object { fun of(now: com.lulabs.wakelu.clocks.timer.Now): RtMark = RtMark(now.elapsedMs, now.bootId) }
}

/** A decoded file. [corrupt] = the text was not a JSON object (keep a `.bad` copy, start empty, post nothing). */
data class RtDecoded(val state: ClocksState, val side: RtSide, val warnings: List<String>, val corrupt: Boolean)

object RtDoc {
    const val KEY = "a1rt"
    const val FILE = "clocks04.json"

    fun encode(state: ClocksState, side: RtSide): JObj {
        val m = LinkedHashMap(ClocksCodec.encode(state).fields)
        m[KEY] = sideJson(side)
        return JObj(m)
    }

    fun encodeText(state: ClocksState, side: RtSide): String = MiniJson.write(encode(state, side), false)

    private fun soundJson(s: TimerSound): JObj =
        MiniJson.obj("sound" to JStr(s.sound), "volume" to JLong(s.volume.toLong()), "vibrate" to JBool(s.vibrate))

    private fun sideJson(s: RtSide): JObj = MiniJson.obj(
        "defaults" to soundJson(s.defaults),
        "sounds" to JObj(LinkedHashMap<String, JsonValue>().apply { for ((k, v) in s.sounds.toSortedMap()) put(k, soundJson(v)) }),
        "skipUiDelete" to JArr(s.skipUiDelete.sorted().map { JStr(it) }),
        "hidden" to JArr(s.hidden.sorted().map { JStr(it) }),
        "swHidden" to JBool(s.swHidden),
        "seen" to JObj(LinkedHashMap<String, JsonValue>().apply { for ((k, v) in s.seen.toSortedMap()) put(k, markJson(v)) }),
        "heard" to JArr(s.heard.sorted().map { JStr(it) }),
        "alarmOn" to JBool(s.alarmOn),
        "quiet" to (s.quiet?.let { markJson(it) } ?: JNull),
    )

    private fun markJson(m: RtMark): JObj = MiniJson.obj("e" to JLong(m.elapsedMs), "b" to JLong(m.bootId.toLong()))

    private fun markOf(v: JsonValue?, where: String, w: MutableList<String>): RtMark? {
        if (v == null || v is JNull) return null
        val f = (v as? JObj)?.fields
        val e = (f?.get("e") as? JLong)?.v
        val b = (f?.get("b") as? JLong)?.v
        if (e == null || b == null || b < Int.MIN_VALUE || b > Int.MAX_VALUE) { w += "$where invalid: dropped"; return null }
        return RtMark(e, b.toInt())
    }

    /** Never throws. Empty / missing text = a fresh install (not corrupt). */
    fun decode(text: String?): RtDecoded {
        if (text == null || text.isBlank()) return RtDecoded(ClocksState(), RtSide(), emptyList(), corrupt = false)
        val p = try { MiniJson.parse(text) } catch (t: Throwable) { JsonParse.Err(0, "internal:${t.javaClass.simpleName}") }
        val v = when (p) {
            is JsonParse.Err -> return RtDecoded(ClocksState(), RtSide(), listOf("clocks: not JSON (${p.msg} at ${p.pos})"), corrupt = true)
            is JsonParse.Ok -> p.value
        }
        if (v !is JObj) return RtDecoded(ClocksState(), RtSide(), listOf("clocks: not an object"), corrupt = true)
        val (state, w) = ClocksCodec.decode(v)
        val warnings = ArrayList(w)
        val side = try { sideOf(v.fields[KEY], warnings) } catch (t: Throwable) { warnings += "a1rt: internal ${t.javaClass.simpleName}"; RtSide() }
        return RtDecoded(state, prune(side, state), warnings, corrupt = false)
    }

    private fun soundOf(v: JsonValue?, where: String, w: MutableList<String>): TimerSound? {
        if (v !is JObj) { w += "$where invalid: dropped"; return null }
        val f = v.fields
        val snd = (f["sound"] as? JStr)?.v ?: run { if (f["sound"] != null) w += "$where.sound invalid"; "" }
        val vol = (f["volume"] as? JLong)?.v ?: run { if (f["volume"] != null) w += "$where.volume invalid"; 70L }
        val vib = (f["vibrate"] as? JBool)?.v ?: run { if (f["vibrate"] != null) w += "$where.vibrate invalid"; true }
        if (vol !in 0L..100L) w += "$where.volume $vol out of range: clamped"
        val raw = TimerSound(snd, vol.coerceIn(0L, 100L).toInt(), vib)
        val c = TimerSound.clean(raw)
        if (c.sound != raw.sound) w += "$where.sound unusable: app default tone"
        return c
    }

    private fun idsOf(v: JsonValue?, where: String, w: MutableList<String>): Set<String> {
        if (v == null) return emptySet()
        if (v !is JArr) { w += "$where invalid: none"; return emptySet() }
        val out = LinkedHashSet<String>()
        for (x in v.items) { val s = (x as? JStr)?.v; if (s != null && TimerEngine.idOk(s)) out += s else w += "$where item dropped" }
        return out
    }

    private fun sideOf(v: JsonValue?, w: MutableList<String>): RtSide {
        if (v == null) return RtSide()
        if (v !is JObj) { w += "a1rt invalid: defaults"; return RtSide() }
        val f = v.fields
        val defaults = if (f["defaults"] == null) TimerSound() else soundOf(f["defaults"], "a1rt.defaults", w) ?: TimerSound()
        val sounds = LinkedHashMap<String, TimerSound>()
        when (val sv = f["sounds"]) {
            null -> {}
            is JObj -> for ((k, x) in sv.fields) {
                if (!TimerEngine.idOk(k)) { w += "a1rt.sounds key dropped"; continue }
                soundOf(x, "a1rt.sounds[$k]", w)?.let { sounds[k] = it }
            }
            else -> w += "a1rt.sounds invalid: none"
        }
        val sw = when (val b = f["swHidden"]) { null -> false; is JBool -> b.v; else -> { w += "a1rt.swHidden invalid"; false } }
        val seen = LinkedHashMap<String, RtMark>()
        when (val sv = f["seen"]) {
            null -> {}
            is JObj -> for ((k, x) in sv.fields) {
                if (!TimerEngine.idOk(k)) { w += "a1rt.seen key dropped"; continue }
                markOf(x, "a1rt.seen[$k]", w)?.let { seen[k] = it }
            }
            else -> w += "a1rt.seen invalid: none"
        }
        val alarmOn = when (val b = f["alarmOn"]) { null -> false; is JBool -> b.v; else -> { w += "a1rt.alarmOn invalid"; false } }
        return RtSide(defaults, sounds, idsOf(f["skipUiDelete"], "a1rt.skipUiDelete", w), idsOf(f["hidden"], "a1rt.hidden", w), sw,
            seen, idsOf(f["heard"], "a1rt.heard", w), alarmOn, markOf(f["quiet"], "a1rt.quiet", w))
    }

    /** Drop entries of timers that no longer exist; [RtSide.hidden] keeps only RUNNING / PAUSED timers; the stopwatch
     *  flag only while the stopwatch has time on it; the D-T3b marks ([RtSide.seen], [RtSide.heard]) only for RINGING
     *  timers, and [RtSide.alarmOn] / [RtSide.quiet] only while some timer is RINGING (a quiet moment before a due
     *  moment never matters). Returns the same instance when nothing changed. */
    fun prune(side: RtSide, state: ClocksState): RtSide {
        val ids = state.timers.mapTo(HashSet()) { it.id }
        val active = state.timers.filter { it.phase == TimerPhase.RUNNING || it.phase == TimerPhase.PAUSED }.mapTo(HashSet()) { it.id }
        val ringing = state.timers.filter { it.phase == TimerPhase.RINGING }.mapTo(HashSet()) { it.id }
        val sounds = if (side.sounds.keys.all { it in ids }) side.sounds else side.sounds.filterKeys { it in ids }
        val skip = if (side.skipUiDelete.all { it in ids }) side.skipUiDelete else side.skipUiDelete.filterTo(LinkedHashSet()) { it in ids }
        val hidden = if (side.hidden.all { it in active }) side.hidden else side.hidden.filterTo(LinkedHashSet()) { it in active }
        val swh = side.swHidden && state.stopwatch.phase != com.lulabs.wakelu.clocks.timer.StopwatchPhase.IDLE
        val seen = if (side.seen.keys.all { it in ringing }) side.seen else side.seen.filterKeys { it in ringing }
        val heard = if (side.heard.all { it in ringing }) side.heard else side.heard.filterTo(LinkedHashSet()) { it in ringing }
        val alarmOn = side.alarmOn && ringing.isNotEmpty()
        val quiet = if (ringing.isEmpty()) null else side.quiet
        if (sounds === side.sounds && skip === side.skipUiDelete && hidden === side.hidden && swh == side.swHidden &&
            seen === side.seen && heard === side.heard && alarmOn == side.alarmOn && quiet == side.quiet) return side
        return RtSide(side.defaults, sounds, skip, hidden, swh, seen, heard, alarmOn, quiet)
    }
}
