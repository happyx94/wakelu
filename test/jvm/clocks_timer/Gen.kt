package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.backup.JArr
import com.lulabs.wakelu.backup.JBool
import com.lulabs.wakelu.backup.JDouble
import com.lulabs.wakelu.backup.JLong
import com.lulabs.wakelu.backup.JNull
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.LastTimer
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.test.clocks.timer.F.W0
import java.util.Random
import java.util.UUID

/** Random VALID states (every documented invariant holds; checked by the caller) + JSON mutators for the fuzz. */
object Gen {
    private const val ID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_:./"
    private val NAME_BITS = listOf("Tea", "Pasta night", "麵", "Eggs \uD83C\uDF73", "Run 5k", "洗衣", "\"quoted\"", "back\\slash", "a/b",
        "ünïcödé", "x".repeat(40), "\uD83C\uDF5D\uD83C\uDF5D", " ", "  spaced  ", "tab\there", "line\nbreak", "\u202Ebidi", "")

    fun long(rnd: Random, lo: Long, hi: Long): Long {
        if (hi <= lo) return lo
        val span = hi - lo + 1
        return if (span <= 0) lo + (rnd.nextLong() and Long.MAX_VALUE) % (hi - lo) else lo + (rnd.nextLong() and Long.MAX_VALUE) % span
    }

    fun id(rnd: Random): String = when (rnd.nextInt(6)) {
        0, 1 -> UUID(rnd.nextLong(), rnd.nextLong()).toString()
        2 -> "default-${1 + rnd.nextInt(60)}m"
        3 -> (1..(1 + rnd.nextInt(64))).map { ID_CHARS[rnd.nextInt(ID_CHARS.length)] }.joinToString("")
        4 -> "計時-" + rnd.nextInt(1000)
        else -> "t" + rnd.nextInt(100_000)
    }

    fun name(rnd: Random): String {
        val sb = StringBuilder()
        repeat(rnd.nextInt(4)) { sb.append(NAME_BITS[rnd.nextInt(NAME_BITS.size)]) }
        return TimerEngine.cleanName(sb.toString())
    }

    fun length(rnd: Random): Long = when (rnd.nextInt(4)) {
        0 -> 1_000L * (1 + rnd.nextInt(60))
        1 -> 60_000L * (1 + rnd.nextInt(60))
        2 -> TimerEngine.MAX_MS - 1_000L * rnd.nextInt(3)
        else -> 1_000L * (1 + rnd.nextInt(359_999))
    }

    fun rounds(rnd: Random): Int = when (rnd.nextInt(4)) { 0 -> 0; 1 -> 2 + rnd.nextInt(19); else -> 1 }

    fun wall(rnd: Random): Long = when (rnd.nextInt(6)) {
        0 -> 0L
        1 -> long(rnd, -Anchor.LIMIT, Anchor.LIMIT)
        2 -> if (rnd.nextBoolean()) Anchor.LIMIT else -Anchor.LIMIT
        else -> W0 + long(rnd, -F.DAY * 400, F.DAY * 400)
    }

    fun anchor(rnd: Random): Anchor {
        val e = when (rnd.nextInt(5)) {
            0 -> long(rnd, -Anchor.LIMIT, Anchor.LIMIT)
            1 -> -long(rnd, 0, F.DAY)
            else -> long(rnd, 0, 30 * F.DAY)
        }
        val b = when (rnd.nextInt(4)) { 0 -> rnd.nextInt(); 1 -> Int.MIN_VALUE + rnd.nextInt(2) ; else -> rnd.nextInt(5000) }
        return Anchor(e, wall(rnd), b)
    }

    fun timer(rnd: Random, tid: String): TimerItem {
        val len = length(rnd)
        val rep = rounds(rnd)
        val base = TimerItem(id = tid, name = name(rnd), lengthMs = len, repeatTotal = rep, createdWall = wall(rnd),
            presetId = if (rnd.nextInt(3) == 0) id(rnd) else null)
        val round = if (rep == 0) 1 + rnd.nextInt(if (rnd.nextBoolean()) 10 else Int.MAX_VALUE) else 1 + rnd.nextInt(rep)
        val roundMs = if (rnd.nextBoolean()) len else long(rnd, 1, TimerEngine.MAX_MS)
        return when (rnd.nextInt(4)) {
            0 -> base
            1 -> base.copy(phase = TimerPhase.PAUSED, roundMs = roundMs, remainingMs = long(rnd, 1, roundMs), round = round)
            2 -> base.copy(phase = TimerPhase.RUNNING, roundMs = roundMs, remainingMs = long(rnd, 1, roundMs), round = round, anchor = anchor(rnd))
            else -> base.copy(phase = TimerPhase.RINGING, roundMs = roundMs, remainingMs = 0L, round = round, anchor = anchor(rnd),
                ringingSinceWall = wall(rnd))
        }
    }

    fun presets(rnd: Random): List<Preset> {
        if (rnd.nextInt(3) == 0) return Presets.DEFAULTS
        val out = ArrayList<Preset>()
        val want = if (rnd.nextInt(5) == 0) Presets.MAX else rnd.nextInt(8)
        var guard = 0
        while (out.size < want && guard++ < 200) {
            val p = Preset(id(rnd), name(rnd), length(rnd))
            if (out.none { it.id == p.id || Presets.sameAs(it, p.lengthMs, p.name) }) out += p
        }
        return out
    }

    fun stopwatch(rnd: Random): StopwatchState {
        val phase = StopwatchPhase.values()[rnd.nextInt(3)]
        if (phase == StopwatchPhase.IDLE) return StopwatchState()
        val n = when (rnd.nextInt(10)) { 0 -> StopwatchEngine.MAX_LAPS; 1 -> 0; else -> rnd.nextInt(12) }
        val laps = ArrayList<Long>()
        var t = 0L
        val stepMax = if (rnd.nextInt(10) == 0) Anchor.LIMIT / 1000 else 600_000L
        repeat(n) { t += long(rnd, 0, stepMax); laps += t }
        val acc = (laps.lastOrNull() ?: 0L) + long(rnd, 0, 3_600_000)
        return if (phase == StopwatchPhase.PAUSED) StopwatchState(phase, acc, null, laps)
        else StopwatchState(phase, long(rnd, 0, acc), anchor(rnd), laps)
    }

    fun cityKey(rnd: Random): String = when (rnd.nextInt(3)) {
        0 -> "tz:" + listOf("America/Los_Angeles", "Asia/Taipei", "Europe/London", "Asia/Tokyo", "Australia/Sydney")[rnd.nextInt(5)]
        1 -> "city:" + rnd.nextInt(100_000)
        else -> "城市:" + listOf("台北", "東京", "Portland")[rnd.nextInt(3)] + rnd.nextInt(10)
    }

    fun state(rnd: Random): ClocksState {
        val timers = ArrayList<TimerItem>()
        val nt = when (rnd.nextInt(10)) { 0 -> TimerEngine.MAX_TIMERS; 1 -> 0; else -> rnd.nextInt(6) }
        var guard = 0
        while (timers.size < nt && guard++ < 100) {
            val i = id(rnd)
            if (timers.none { it.id == i }) timers += timer(rnd, i)
        }
        val cities = ArrayList<String>()
        val nc = if (rnd.nextInt(8) == 0) CityKeys.MAX else rnd.nextInt(6)
        guard = 0
        while (cities.size < nc && guard++ < 200) { val c = cityKey(rnd); if (c !in cities) cities += c }
        val last = if (rnd.nextBoolean()) null else LastTimer(length(rnd), name(rnd), rounds(rnd), if (rnd.nextBoolean()) id(rnd) else null)
        return ClocksState(timers = timers, presets = presets(rnd), lastFinished = last, stopwatch = stopwatch(rnd), cities = cities,
            lastTab = rnd.nextInt(4))
    }

    // ------------------------------------------------------------------------------------------------ mutators

    private val LONGS = longArrayOf(0, -1, 1, 999, 1_000, 1_500, 59_999, TimerEngine.MAX_MS, TimerEngine.MAX_MS + 1_000, Long.MAX_VALUE,
        Long.MIN_VALUE, Anchor.LIMIT, Anchor.LIMIT + 1, -Anchor.LIMIT - 1, Int.MAX_VALUE.toLong() + 1, Int.MIN_VALUE.toLong() - 1, 20, 21,
        3, 4, -5, 24, 30, 999, 1000)
    private val DOUBLES = doubleArrayOf(1_000.0, 1_000.5, 1e300, -0.0, 9e15, 9.5e15, 1e16, 0.1, -1e-9, 60_000.0, 3.0)
    private val STRINGS = listOf("", " ", "idle", "running", "paused", "ringing", "boiling", "RUNNING", "wakelu.clocks", "\u0000",
        "\u202E", "\uD800", "a\uDC00b", "x".repeat(70), "default-5m", "null", "{}", "1000")

    fun randomString(rnd: Random): String = when (rnd.nextInt(3)) {
        0 -> STRINGS[rnd.nextInt(STRINGS.size)]
        1 -> id(rnd)
        else -> (0 until rnd.nextInt(80)).map { (rnd.nextInt(0x3000)).toChar() }.joinToString("")
    }

    fun randomValue(rnd: Random): JsonValue = when (rnd.nextInt(7)) {
        0 -> JNull
        1 -> JBool(rnd.nextBoolean())
        2 -> JStr(randomString(rnd))
        3 -> JLong(LONGS[rnd.nextInt(LONGS.size)])
        4 -> JDouble(DOUBLES[rnd.nextInt(DOUBLES.size)])
        5 -> JArr(if (rnd.nextBoolean()) emptyList() else listOf(JLong(rnd.nextLong()), JStr("x")))
        else -> JObj(if (rnd.nextBoolean()) emptyMap() else linkedMapOf("elapsedMs" to JLong(5), "wallMs" to JLong(W0), "bootId" to JLong(1)))
    }

    private fun leaf(v: JsonValue, rnd: Random): JsonValue = when (rnd.nextInt(10)) {
        0 -> if (v is JLong) JLong(v.v + (rnd.nextInt(5) - 2)) else randomValue(rnd)
        1 -> if (v is JLong) JLong(-v.v) else randomValue(rnd)
        2 -> if (v is JLong) JDouble(v.v.toDouble() + if (rnd.nextBoolean()) 0.0 else 0.5) else randomValue(rnd)
        3 -> if (v is JStr) JStr(v.v + STRINGS[rnd.nextInt(STRINGS.size)]) else randomValue(rnd)
        4 -> if (v is JLong) JStr(v.v.toString()) else randomValue(rnd)
        else -> randomValue(rnd)
    }

    /** One random structural / value mutation somewhere in [v]. */
    fun mutate(v: JsonValue, rnd: Random): JsonValue {
        if (v is JObj && v.fields.isNotEmpty() && rnd.nextInt(5) != 0) {
            val keys = v.fields.keys.toList()
            val k = keys[rnd.nextInt(keys.size)]
            val m = LinkedHashMap(v.fields)
            when (rnd.nextInt(12)) {
                0 -> m.remove(k)
                1 -> m["x" + rnd.nextInt(100)] = randomValue(rnd)
                2 -> m[k] = JNull
                else -> m[k] = mutate(v.fields.getValue(k), rnd)
            }
            return JObj(m)
        }
        if (v is JArr && v.items.isNotEmpty() && rnd.nextInt(5) != 0) {
            val items = ArrayList(v.items)
            val i = rnd.nextInt(items.size)
            when (rnd.nextInt(12)) {
                0 -> items.removeAt(i)
                1 -> items.add(i, items[i])
                2 -> repeat(1 + rnd.nextInt(30)) { items.add(items[i]) }
                3 -> items.add(i, randomValue(rnd))
                4 -> items.reverse()
                else -> items[i] = mutate(items[i], rnd)
            }
            return JArr(items)
        }
        return leaf(v, rnd)
    }

    /** Text-level damage: truncation, a flipped character, inserted junk, or garbage. */
    fun damageText(t: String, rnd: Random): String {
        if (t.isEmpty()) return "{"
        val i = rnd.nextInt(t.length)
        return when (rnd.nextInt(5)) {
            0 -> t.substring(0, i)
            1 -> t.substring(0, i) + "{}[]\",:0123456789-.eE\\nulltrue"[rnd.nextInt(30)] + t.substring(i + 1)
            2 -> t.substring(0, i) + listOf("\u0000", "\\u", "\"", "]]]", ",,", "1e999", "-", "\uD800")[rnd.nextInt(8)] + t.substring(i)
            3 -> t + t.substring(i)
            else -> (0 until rnd.nextInt(200)).map { "{}[]\",: abc123"[rnd.nextInt(14)] }.joinToString("")
        }
    }
}
