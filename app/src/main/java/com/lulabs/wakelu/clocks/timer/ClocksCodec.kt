package com.lulabs.wakelu.clocks.timer

import com.lulabs.wakelu.backup.JArr
import com.lulabs.wakelu.backup.JBool
import com.lulabs.wakelu.backup.JDouble
import com.lulabs.wakelu.backup.JLong
import com.lulabs.wakelu.backup.JNull
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.RestoreMode

/*
 * Wakelu 0.4 "Clocks" (lane E1): JSON for [ClocksState] (the persisted `clocks04.json`) and the backup's `clocks`
 * section (definitions only). PURE KOTLIN, JSON via backup/MiniJson.
 *
 * Decoding NEVER throws and never refuses a whole document: a bad item is dropped with a warning, a bad field falls
 * back to a safe value with a warning, unknown fields are ignored, a newer `version` keeps the known fields (warning).
 * Safety direction: a running timer whose anchor is unreadable is kept PAUSED (never rings by surprise, never lost);
 * a ringing one without its due moment is kept dismissed (IDLE at full length).
 * Property (JVM-tested on 5,000 random states): decode(encode(s)) == s with no warnings.
 *
 * Document: {"format":"wakelu.clocks","version":1,"timers":[…],"presets":[…],"lastFinished":{…}|null,
 *            "stopwatch":{…},"cities":[…],"lastTab":0}
 * Timer: {"id","name","lengthMs","phase":"idle|running|paused|ringing","remainingMs","roundMs","anchor":A|null,
 *         "ringingSinceWall","repeatTotal","round","createdWall","presetId":s|null}
 * Anchor A: {"elapsedMs","wallMs","bootId"}.  Stopwatch: {"phase":"idle|running|paused","accumulatedMs","anchor","laps":[…]}
 * Backup section ([backupOf]): {"version":1,"presets":[{"id","name","lengthMs"}],"timers":[{"id","name","lengthMs",
 *         "repeatTotal"}],"cities":[…]} — no running state, no stopwatch, no lastTab.
 */
object ClocksCodec {
    const val FORMAT = "wakelu.clocks"

    // ------------------------------------------------------------------------------------------------ encode

    fun encode(s: ClocksState): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        m["format"] = JStr(FORMAT)
        m["version"] = JLong(ClocksState.VERSION.toLong())
        m["timers"] = JArr(s.timers.map { timerJson(it) })
        m["presets"] = JArr(s.presets.map { presetJson(it) })
        m["lastFinished"] = s.lastFinished?.let { lastJson(it) } ?: JNull
        m["stopwatch"] = stopwatchJson(s.stopwatch)
        m["cities"] = JArr(s.cities.map { JStr(it) })
        m["lastTab"] = JLong(s.lastTab.toLong())
        return JObj(m)
    }

    fun encodeText(s: ClocksState, pretty: Boolean = false): String = MiniJson.write(encode(s), pretty)

    private fun anchorJson(a: Anchor?): JsonValue = if (a == null) JNull else MiniJson.obj(
        "elapsedMs" to JLong(a.elapsedMs), "wallMs" to JLong(a.wallMs), "bootId" to JLong(a.bootId.toLong()))

    private fun phaseName(p: TimerPhase): String = when (p) {
        TimerPhase.IDLE -> "idle"; TimerPhase.RUNNING -> "running"; TimerPhase.PAUSED -> "paused"; TimerPhase.RINGING -> "ringing"
    }

    private fun timerJson(t: TimerItem): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        m["id"] = JStr(t.id)
        m["name"] = JStr(t.name)
        m["lengthMs"] = JLong(t.lengthMs)
        m["phase"] = JStr(phaseName(t.phase))
        m["remainingMs"] = JLong(t.remainingMs)
        m["roundMs"] = JLong(t.roundMs)
        m["anchor"] = anchorJson(t.anchor)
        m["ringingSinceWall"] = JLong(t.ringingSinceWall)
        m["repeatTotal"] = JLong(t.repeatTotal.toLong())
        m["round"] = JLong(t.round.toLong())
        m["createdWall"] = JLong(t.createdWall)
        m["presetId"] = t.presetId?.let { JStr(it) } ?: JNull
        return JObj(m)
    }

    private fun presetJson(p: Preset): JObj = MiniJson.obj("id" to JStr(p.id), "name" to JStr(p.name), "lengthMs" to JLong(p.lengthMs))

    private fun lastJson(l: LastTimer): JObj = MiniJson.obj(
        "lengthMs" to JLong(l.lengthMs), "name" to JStr(l.name), "repeatTotal" to JLong(l.repeatTotal.toLong()),
        "timerId" to (l.timerId?.let { JStr(it) } ?: JNull))

    private fun stopwatchJson(sw: StopwatchState): JObj = MiniJson.obj(
        "phase" to JStr(when (sw.phase) { StopwatchPhase.IDLE -> "idle"; StopwatchPhase.RUNNING -> "running"; StopwatchPhase.PAUSED -> "paused" }),
        "accumulatedMs" to JLong(sw.accumulatedMs),
        "anchor" to anchorJson(sw.anchor),
        "laps" to JArr(sw.laps.map { JLong(it) }))

    // ------------------------------------------------------------------------------------------------ decode

    /** Parse + decode. Unparseable text -> the default state + a warning. Never throws. */
    fun decode(text: String): Pair<ClocksState, List<String>> {
        return try {
            when (val p = MiniJson.parse(text)) {
                is JsonParse.Err -> ClocksState() to listOf("clocks: not JSON (${p.msg} at ${p.pos}): defaults used")
                is JsonParse.Ok -> decode(p.value)
            }
        } catch (t: Throwable) {
            ClocksState() to listOf("internal:${t.javaClass.simpleName}")
        }
    }

    /** Decode a parsed document (see the file header). Never throws. */
    fun decode(v: JsonValue): Pair<ClocksState, List<String>> {
        val w = ArrayList<String>()
        return try {
            decodeObj(v, w) to w
        } catch (t: Throwable) {
            ClocksState() to (w + "internal:${t.javaClass.simpleName}")
        }
    }

    private fun decodeObj(v: JsonValue, w: MutableList<String>): ClocksState {
        if (v !is JObj) { w += "clocks: not an object: defaults used"; return ClocksState() }
        val f = v.fields
        val fmt = f["format"]
        if (fmt != null && !(fmt is JStr && fmt.v == FORMAT)) w += "clocks.format unexpected: read anyway"
        val ver = whole(f["version"])
        when {
            ver == null -> w += "clocks.version missing or invalid: read as ${ClocksState.VERSION}"
            ver > ClocksState.VERSION -> w += "clocks.version $ver is newer: known fields kept"
            ver < 1 -> w += "clocks.version $ver invalid: read as ${ClocksState.VERSION}"
        }
        val r = Rd(f, "clocks", w)
        // timers
        val timers = ArrayList<TimerItem>()
        when (val tv = f["timers"]) {
            null, JNull -> {}
            is JArr -> tv.items.forEachIndexed { k, it ->
                val where = "clocks.timers[$k]"
                if (timers.size >= TimerEngine.MAX_TIMERS) { w += "$where dropped: more than ${TimerEngine.MAX_TIMERS} timers" }
                else {
                    val t = timerOf(it, where, w)
                    if (t != null) {
                        if (timers.any { x -> x.id == t.id }) w += "$where dropped: duplicate id" else timers += t
                    }
                }
            }
            else -> w += "clocks.timers invalid: none"
        }
        val presets = presetsOf(f["presets"], "clocks.presets", w) ?: Presets.DEFAULTS
        val last = when (val lv = f["lastFinished"]) { null, JNull -> null; else -> lastOf(lv, w) }
        val sw = when (val sv = f["stopwatch"]) {
            null, JNull -> StopwatchState()
            else -> stopwatchOf(sv, w)
        }
        val cities = citiesOf(f["cities"], "clocks.cities", w) ?: emptyList()
        val tab = r.int("lastTab", ClocksState.TAB_ALARM) { ClocksState.tabOk(it) }
        return ClocksState(timers = timers, presets = presets, lastFinished = last, stopwatch = sw, cities = cities, lastTab = tab)
    }

    private fun anchorOf(v: JsonValue?, where: String, w: MutableList<String>): Anchor? {
        if (v == null || v is JNull) return null
        if (v !is JObj) { w += "$where invalid: none"; return null }
        val e = whole(v.fields["elapsedMs"])
        val wl = whole(v.fields["wallMs"])
        val b = whole(v.fields["bootId"])
        if (e == null || wl == null || b == null || e !in -Anchor.LIMIT..Anchor.LIMIT || wl !in -Anchor.LIMIT..Anchor.LIMIT ||
            b < Int.MIN_VALUE || b > Int.MAX_VALUE) { w += "$where invalid: none"; return null }
        return Anchor(e, wl, b.toInt())
    }

    private fun phaseOf(v: JsonValue?, where: String, w: MutableList<String>): TimerPhase {
        val s = (v as? JStr)?.v
        return when (s) {
            "idle" -> TimerPhase.IDLE
            "running" -> TimerPhase.RUNNING
            "paused" -> TimerPhase.PAUSED
            "ringing" -> TimerPhase.RINGING
            else -> { if (v != null && v !is JNull) w += "$where.phase invalid: idle"; TimerPhase.IDLE }
        }
    }

    private fun nameOf(v: JsonValue?, where: String, w: MutableList<String>): String {
        if (v == null || v is JNull) return ""
        if (v !is JStr) { w += "$where.name invalid: none"; return "" }
        val n = TimerEngine.cleanName(v.v)
        if (n != v.v) w += "$where.name repaired (too long or bad characters)"
        return n
    }

    private fun idOf(v: JsonValue?): String? = (v as? JStr)?.v?.takeIf { TimerEngine.idOk(it) }

    private fun timerOf(v: JsonValue, where: String, w: MutableList<String>): TimerItem? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val f = v.fields
        val id = idOf(f["id"]) ?: run { w += "$where dropped: bad:id"; return null }
        val len = whole(f["lengthMs"])
        if (len == null || !TimerEngine.lengthOk(len)) { w += "$where dropped: bad:lengthMs"; return null }
        val r = Rd(f, where, w)
        val name = nameOf(f["name"], where, w)
        val rep = r.int("repeatTotal", 1) { TimerEngine.repeatOk(it) }
        val round = r.int("round", 1) { it >= 1 && (rep == TimerEngine.UNTIL_STOPPED || it <= rep) }
        var phase = phaseOf(f["phase"], where, w)
        val anchor = anchorOf(f["anchor"], "$where.anchor", w)
        val created = r.long("createdWall", 0L) { it in -Anchor.LIMIT..Anchor.LIMIT }
        val since = r.long("ringingSinceWall", 0L) { it in -Anchor.LIMIT..Anchor.LIMIT }
        val pv = f["presetId"]
        val presetId = if (pv == null || pv is JNull) null else idOf(pv) ?: run { w += "$where.presetId invalid: none"; null }
        val rem = whole(f["remainingMs"])
        val remOk = rem != null && rem in 1..TimerEngine.MAX_MS
        if (phase == TimerPhase.RUNNING && anchor == null) {
            phase = if (remOk) TimerPhase.PAUSED else TimerPhase.IDLE
            w += "$where running without a valid anchor: ${if (remOk) "paused" else "reset"}"
        } else if (phase == TimerPhase.RINGING && anchor == null) {
            phase = TimerPhase.IDLE
            w += "$where ringing without a valid anchor: dismissed"
        } else if ((phase == TimerPhase.RUNNING || phase == TimerPhase.PAUSED) && !remOk) {
            phase = TimerPhase.IDLE
            w += "$where.remainingMs invalid: reset"
        }
        val base = TimerItem(id = id, name = name, lengthMs = len, repeatTotal = rep, createdWall = created, presetId = presetId)
        return when (phase) {
            TimerPhase.IDLE -> base
            TimerPhase.PAUSED, TimerPhase.RUNNING -> {
                val left = rem!!
                val roundMs = roundOf(f["roundMs"], left, len, where, w)
                base.copy(phase = phase, remainingMs = left, roundMs = roundMs, round = round,
                    anchor = if (phase == TimerPhase.RUNNING) anchor else null)
            }
            TimerPhase.RINGING -> {
                val roundMs = roundOf(f["roundMs"], 1L, len, where, w)
                base.copy(phase = phase, remainingMs = 0L, roundMs = roundMs, round = round, anchor = anchor, ringingSinceWall = since)
            }
        }
    }

    /** roundMs must lie in [min]..MAX_MS; otherwise max(min, len) with a warning. */
    private fun roundOf(v: JsonValue?, min: Long, len: Long, where: String, w: MutableList<String>): Long {
        val x = whole(v)
        if (x != null && x in min..TimerEngine.MAX_MS) return x
        w += "$where.roundMs invalid: fixed"
        return maxOf(min, len)
    }

    private fun presetOf(v: JsonValue, where: String, w: MutableList<String>): Preset? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val id = idOf(v.fields["id"]) ?: run { w += "$where dropped: bad:id"; return null }
        val len = whole(v.fields["lengthMs"])
        if (len == null || !TimerEngine.lengthOk(len)) { w += "$where dropped: bad:lengthMs"; return null }
        return Preset(id, nameOf(v.fields["name"], where, w), len)
    }

    /** null = key missing / null (caller's default); invalid type -> null + warning. */
    private fun presetsOf(v: JsonValue?, where: String, w: MutableList<String>): List<Preset>? {
        if (v == null || v is JNull) return null
        if (v !is JArr) { w += "$where invalid: defaults"; return null }
        val out = ArrayList<Preset>()
        v.items.forEachIndexed { k, it ->
            val wk = "$where[$k]"
            if (out.size >= Presets.MAX) { w += "$wk dropped: more than ${Presets.MAX} presets"; return@forEachIndexed }
            val p = presetOf(it, wk, w) ?: return@forEachIndexed
            when {
                out.any { x -> x.id == p.id } -> w += "$wk dropped: duplicate id"
                out.any { x -> Presets.sameAs(x, p.lengthMs, p.name) } -> w += "$wk dropped: duplicate preset"
                else -> out += p
            }
        }
        return out
    }

    private fun citiesOf(v: JsonValue?, where: String, w: MutableList<String>): List<String>? {
        if (v == null || v is JNull) return null
        if (v !is JArr) { w += "$where invalid: none"; return null }
        val out = ArrayList<String>()
        v.items.forEachIndexed { k, it ->
            val s = (it as? JStr)?.v
            when {
                s == null || !CityKeys.keyOk(s) -> w += "$where[$k] dropped: bad key"
                s in out -> w += "$where[$k] dropped: duplicate"
                out.size >= CityKeys.MAX -> w += "$where[$k] dropped: more than ${CityKeys.MAX} cities"
                else -> out += s
            }
        }
        return out
    }

    private fun lastOf(v: JsonValue, w: MutableList<String>): LastTimer? {
        val where = "clocks.lastFinished"
        if (v !is JObj) { w += "$where invalid: none"; return null }
        val len = whole(v.fields["lengthMs"])
        if (len == null || !TimerEngine.lengthOk(len)) { w += "$where invalid: none"; return null }
        val r = Rd(v.fields, where, w)
        val tv = v.fields["timerId"]
        val tid = if (tv == null || tv is JNull) null else idOf(tv) ?: run { w += "$where.timerId invalid: none"; null }
        return LastTimer(len, nameOf(v.fields["name"], where, w), r.int("repeatTotal", 1) { TimerEngine.repeatOk(it) }, tid)
    }

    private fun stopwatchOf(v: JsonValue, w: MutableList<String>): StopwatchState {
        val where = "clocks.stopwatch"
        if (v !is JObj) { w += "$where invalid: reset"; return StopwatchState() }
        val f = v.fields
        var phase = when ((f["phase"] as? JStr)?.v) {
            "idle" -> StopwatchPhase.IDLE
            "running" -> StopwatchPhase.RUNNING
            "paused" -> StopwatchPhase.PAUSED
            else -> { w += "$where.phase invalid: reset"; return StopwatchState() }
        }
        if (phase == StopwatchPhase.IDLE) return StopwatchState()
        val r = Rd(f, where, w)
        var acc = r.long("accumulatedMs", 0L) { it in 0..Anchor.LIMIT }
        val anchor = anchorOf(f["anchor"], "$where.anchor", w)
        if (phase == StopwatchPhase.RUNNING && anchor == null) { phase = StopwatchPhase.PAUSED; w += "$where running without a valid anchor: paused" }
        val laps = ArrayList<Long>()
        when (val lv = f["laps"]) {
            null, JNull -> {}
            is JArr -> lv.items.forEachIndexed { k, it ->
                val x = whole(it)
                when {
                    laps.size >= StopwatchEngine.MAX_LAPS -> { if (k == StopwatchEngine.MAX_LAPS) w += "$where.laps: more than ${StopwatchEngine.MAX_LAPS}, rest dropped" }
                    x == null || x < 0 || x > Anchor.LIMIT || x < (laps.lastOrNull() ?: 0L) -> w += "$where.laps[$k] dropped"
                    else -> laps += x
                }
            }
            else -> w += "$where.laps invalid: none"
        }
        val lastLap = laps.lastOrNull() ?: 0L
        if (phase == StopwatchPhase.PAUSED && acc < lastLap) { w += "$where.accumulatedMs below the last lap: raised"; acc = lastLap }
        return StopwatchState(phase, acc, if (phase == StopwatchPhase.RUNNING) anchor else null, laps)
    }

    // ------------------------------------------------------------------------------------------------ backup

    /** The backup's `clocks` section (BackupDoc.clocks, lane B): presets, timer definitions (every timer, as set —
     *  no running state) and the city list. */
    fun backupOf(s: ClocksState): JObj = MiniJson.obj(
        "version" to JLong(ClocksState.VERSION.toLong()),
        "presets" to JArr(s.presets.map { presetJson(it) }),
        "timers" to JArr(s.timers.map {
            MiniJson.obj("id" to JStr(it.id), "name" to JStr(it.name), "lengthMs" to JLong(it.lengthMs), "repeatTotal" to JLong(it.repeatTotal.toLong()))
        }),
        "cities" to JArr(s.cities.map { JStr(it) }),
    )

    /**
     * Restore a backup `clocks` section onto [current]. Restored timers arrive IDLE at their length ([nowWall] =
     * their createdWall). Never touches the stopwatch, lastFinished or lastTab.
     *  - REPLACE: presets and cities become the backup's (a section without that key keeps the phone's, warning);
     *    saved (IDLE) timers are replaced by the backup's — RUNNING / PAUSED / RINGING timers on the phone are kept
     *    (first), a backup timer with the id of a kept one is skipped; cut at 20 with a warning.
     *  - MERGE: adds backup presets whose id and length+name are new (<= 24), timers whose id is new (<= 20) and
     *    cities not yet listed (<= 30), each at the end.
     * Never throws; bad items are dropped with a warning.
     */
    fun restoreFrom(section: JsonValue, current: ClocksState, mode: RestoreMode, nowWall: Long = 0L): Pair<ClocksState, List<String>> {
        val w = ArrayList<String>()
        return try {
            restoreObj(section, current, mode, nowWall, w) to w
        } catch (t: Throwable) {
            current to (w + "internal:${t.javaClass.simpleName}")
        }
    }

    private fun restoreObj(v: JsonValue, cur: ClocksState, mode: RestoreMode, nowWall: Long, w: MutableList<String>): ClocksState {
        if (v !is JObj) { w += "clocks: not an object: nothing restored"; return cur }
        val f = v.fields
        val ver = whole(f["version"])
        if (ver != null && ver > ClocksState.VERSION) w += "clocks.version $ver is newer: known fields restored"
        val presets = presetsOf(f["presets"], "clocks.presets", w)
        val cities = citiesOf(f["cities"], "clocks.cities", w)
        val defs = ArrayList<TimerItem>()
        when (val tv = f["timers"]) {
            null, JNull -> {}
            is JArr -> tv.items.forEachIndexed { k, it ->
                val where = "clocks.timers[$k]"
                val t = timerDefOf(it, where, nowWall, w) ?: return@forEachIndexed
                if (defs.any { x -> x.id == t.id }) w += "$where dropped: duplicate id" else defs += t
            }
            else -> w += "clocks.timers invalid: none"
        }
        return when (mode) {
            RestoreMode.REPLACE -> {
                if (presets == null) w += "clocks.presets missing: kept"
                if (cities == null) w += "clocks.cities missing: kept"
                val kept = cur.timers.filter { it.phase != TimerPhase.IDLE }
                val out = ArrayList(kept)
                for (t in defs) {
                    if (out.any { it.id == t.id }) { w += "clocks timer ${t.id} skipped: a running timer has that id"; continue }
                    if (out.size >= TimerEngine.MAX_TIMERS) { w += "clocks timers: more than ${TimerEngine.MAX_TIMERS}, rest dropped"; break }
                    out += t
                }
                cur.copy(presets = presets ?: cur.presets, timers = out, cities = cities ?: cur.cities)
            }
            RestoreMode.MERGE -> {
                val ps = ArrayList(cur.presets)
                for (p in presets ?: emptyList()) {
                    if (ps.any { it.id == p.id || Presets.sameAs(it, p.lengthMs, p.name) }) continue
                    if (ps.size >= Presets.MAX) { w += "clocks presets: more than ${Presets.MAX}, rest dropped"; break }
                    ps += p
                }
                val ts = ArrayList(cur.timers)
                for (t in defs) {
                    if (ts.any { it.id == t.id }) continue
                    if (ts.size >= TimerEngine.MAX_TIMERS) { w += "clocks timers: more than ${TimerEngine.MAX_TIMERS}, rest dropped"; break }
                    ts += t
                }
                val cs = ArrayList(cur.cities)
                for (c in cities ?: emptyList()) {
                    if (c in cs) continue
                    if (cs.size >= CityKeys.MAX) { w += "clocks cities: more than ${CityKeys.MAX}, rest dropped"; break }
                    cs += c
                }
                cur.copy(presets = ps, timers = ts, cities = cs)
            }
        }
    }

    private fun timerDefOf(v: JsonValue, where: String, nowWall: Long, w: MutableList<String>): TimerItem? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val id = idOf(v.fields["id"]) ?: run { w += "$where dropped: bad:id"; return null }
        val len = whole(v.fields["lengthMs"])
        if (len == null || !TimerEngine.lengthOk(len)) { w += "$where dropped: bad:lengthMs"; return null }
        val rep = Rd(v.fields, where, w).int("repeatTotal", 1) { TimerEngine.repeatOk(it) }
        return TimerItem(id = id, name = nameOf(v.fields["name"], where, w), lengthMs = len, repeatTotal = rep, createdWall = nowWall)
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** An integral JSON number (a whole double like 7.0 counts, as in backup/Codec), else null. */
    private fun whole(v: JsonValue?): Long? = when {
        v is JLong -> v.v
        v is JDouble && v.v.isFinite() && v.v == Math.floor(v.v) && Math.abs(v.v) <= 9.0e15 -> v.v.toLong()
        else -> null
    }

    /** Typed optional fields: missing / null -> default (silent); wrong type / out of range -> default + warning. */
    private class Rd(val o: Map<String, JsonValue>, val where: String, val w: MutableList<String>) {
        fun long(k: String, def: Long, ok: (Long) -> Boolean): Long {
            val v = o[k] ?: return def
            if (v is JNull) return def
            val x = ClocksCodec.whole(v)
            if (x == null || !ok(x)) { w += "$where.$k invalid: default used"; return def }
            return x
        }

        fun int(k: String, def: Int, ok: (Int) -> Boolean): Int {
            val v = o[k] ?: return def
            if (v is JNull) return def
            val x = ClocksCodec.whole(v)
            if (x == null || x < Int.MIN_VALUE || x > Int.MAX_VALUE || !ok(x.toInt())) { w += "$where.$k invalid: default used"; return def }
            return x.toInt()
        }

        @Suppress("unused")
        fun bool(k: String, def: Boolean): Boolean {
            val v = o[k] ?: return def
            if (v is JNull) return def
            if (v !is JBool) { w += "$where.$k invalid: default used"; return def }
            return v.v
        }
    }
}
