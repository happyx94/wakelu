package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.WheelEntry
import com.lulabs.wakelu.clocks.ui.timer.EntryMode
import com.lulabs.wakelu.clocks.ui.timer.Key
import com.lulabs.wakelu.clocks.ui.timer.SetupEntry
import java.util.Random

/*
 * Fix wave 3 (lane F8), QA04b-2: on the Timer tab the wheel's default 0:05:00 used to reach the keypad as typed digits
 * "500", so typing 1, 5 shifted in after it (05:00:15, a 5-hour timer). The carried value is now provisional: the
 * first key replaces it (0 / 00 / backspace leave it empty), an untouched Start uses it.
 *
 * CARRY (this file) uses ONLY the SetupEntry API that existed before the fix (constructor without `carried`, toggled,
 * press, withLength, withWheel, lengthMs, canStart, keypad), so it also compiles against the pre-fix SetupModel.kt,
 * where it fails (fix3-record.md). PROV (ProvisionalCases.kt) covers the new API. [RefSetup] is a brute-force
 * reference written without KeypadEntry (digits as a String), shared by both groups.
 */

/** Reference model of the setup panel after QA04b-2. */
class RefSetup {
    var keypadMode = false
    var wheelSec = 0L              // the wheel, normalized, whole seconds
    var digits = ""                // the keypad as typed: no leading zero, at most 6
    var prov = false               // the keypad shows a carried value nobody typed

    companion object {
        const val MAX_SEC = 99 * 3600L + 59 * 60L + 59L
        fun digitsOf(sec: Long): String {
            val v = minOf(MAX_SEC, maxOf(0L, sec))
            val t = String.format("%02d%02d%02d", v / 3600, (v / 60) % 60, v % 60)
            return t.trimStart('0')
        }
        fun secOf(d: String): Long {
            val p = d.padStart(6, '0')
            return minOf(MAX_SEC, p.substring(0, 2).toLong() * 3600 + p.substring(2, 4).toLong() * 60 + p.substring(4, 6).toLong())
        }
    }

    fun lengthMs(): Long = 1000L * if (keypadMode) secOf(digits) else wheelSec
    fun canStart(): Boolean = lengthMs() in 1000L..MAX_SEC * 1000L

    fun toggle() {
        if (!keypadMode) { keypadMode = true; digits = if (wheelSec == 0L) "" else digitsOf(wheelSec); prov = digits.isNotEmpty() }
        else { keypadMode = false; wheelSec = secOf(digits); prov = false }
    }

    private fun push(d: Int) { if (digits.length < 6 && !(d == 0 && digits.isEmpty())) digits += ('0' + d) }

    fun key(k: Key) {
        if (prov) { digits = ""; prov = false }           // the first key starts over
        when (k) {
            Key.BACK -> if (digits.isNotEmpty()) digits = digits.dropLast(1)
            Key.D00 -> { push(0); push(0) }
            else -> push(k.digit)
        }
    }

    fun clearKeypad() { digits = ""; prov = false }
    fun wheel(h: Int, m: Int, s: Int) { wheelSec = h.coerceIn(0, 99) * 3600L + m.coerceIn(0, 59) * 60L + s.coerceIn(0, 59) }
    fun length(ms: Long) {
        val sec = if (ms <= 0L) 0L else minOf(MAX_SEC, ms / 1000)
        wheelSec = sec
        digits = digitsOf(sec)
        prov = keypadMode && digits.isNotEmpty()
    }

    /** hh, mm, ss: which display fields count as typed. */
    fun typedFields(): List<Boolean> {
        if (prov) return listOf(false, false, false)
        val n = digits.length
        return listOf(n >= 5, n >= 3, n >= 1)
    }

    fun fieldValues(): List<String> { val p = digits.padStart(6, '0'); return listOf(p.substring(0, 2), p.substring(2, 4), p.substring(4, 6)) }

    fun enabled(k: Key): Boolean {
        if (prov) return true
        return when (k) {
            Key.BACK -> digits.isNotEmpty()
            Key.D0, Key.D00 -> digits.isNotEmpty() && digits.length < 6
            else -> digits.length < 6
        }
    }
}

/** A random step of the setup panel, as the UI can send it: keys / clear only on the keypad, the wheel only on the wheel. */
sealed class SetupOp {
    object Toggle : SetupOp() { override fun toString() = "toggle" }
    object Clear : SetupOp() { override fun toString() = "clear" }
    data class Press(val k: Key) : SetupOp()
    data class Wheel(val h: Int, val m: Int, val s: Int) : SetupOp()
    data class Length(val ms: Long) : SetupOp()

    companion object {
        private val KEYS = Key.values()
        fun random(rnd: Random, keypadMode: Boolean, allowClear: Boolean): SetupOp {
            val p = rnd.nextInt(100)
            return if (keypadMode) when {
                p < 62 -> Press(KEYS[rnd.nextInt(KEYS.size)])
                p < 80 -> Toggle
                p < 92 || !allowClear -> Length(randomMs(rnd))
                else -> Clear
            } else when {
                p < 45 -> Wheel(if (rnd.nextInt(4) == 0) rnd.nextInt(100) else rnd.nextInt(3), rnd.nextInt(60), rnd.nextInt(60))
                p < 55 -> Wheel(0, 0, 0)
                p < 88 -> Toggle
                else -> Length(randomMs(rnd))
            }
        }

        fun randomMs(rnd: Random): Long = when (rnd.nextInt(6)) {
            0 -> 0L
            1 -> rnd.nextInt(1000).toLong()                                    // under a second: floors to empty
            2 -> (rnd.nextInt(3600) + 1) * 1000L
            3 -> (rnd.nextInt(60) + 1) * 60_000L
            4 -> (TimerEngine.MAX_MS / 1000 - rnd.nextInt(5)) * 1000L + rnd.nextInt(1000)
            else -> (rnd.nextLong() and Long.MAX_VALUE) % (TimerEngine.MAX_MS + 10_000L)
        }
    }
}

/** Apply [op] with the pre-fix API only (Clear has no pre-fix equivalent). */
fun applyOld(e: SetupEntry, op: SetupOp): SetupEntry = when (op) {
    SetupOp.Toggle -> e.toggled()
    is SetupOp.Press -> e.press(op.k)
    is SetupOp.Wheel -> e.withWheel(op.h, op.m, op.s)
    is SetupOp.Length -> e.withLength(op.ms)
    SetupOp.Clear -> throw IllegalArgumentException("clear is not in the pre-fix API")
}

fun applyRef(r: RefSetup, op: SetupOp) = when (op) {
    SetupOp.Toggle -> r.toggle()
    is SetupOp.Press -> r.key(op.k)
    is SetupOp.Wheel -> r.wheel(op.h, op.m, op.s)
    is SetupOp.Length -> r.length(op.ms)
    SetupOp.Clear -> r.clearKeypad()
}

/** The pre-fix-observable state of [e] vs [r]; null = same, else what differs. */
fun oldDiff(e: SetupEntry, r: RefSetup): String? {
    if ((e.mode == EntryMode.KEYPAD) != r.keypadMode) return "mode ${e.mode} vs keypad=${r.keypadMode}"
    if (e.lengthMs != r.lengthMs()) return "lengthMs ${e.lengthMs} vs ${r.lengthMs()}"
    if (e.canStart != r.canStart()) return "canStart ${e.canStart} vs ${r.canStart()}"
    if (r.keypadMode && e.keypad.digits != r.digits) return "digits \"${e.keypad.digits}\" vs \"${r.digits}\""
    if (!r.keypadMode && e.wheel.toMs() != r.wheelSec * 1000L) return "wheel ${e.wheel} vs ${r.wheelSec} s"
    return null
}

/** Press [ks] in order. */
fun SetupEntry.keys(vararg ks: Key): SetupEntry { var e = this; for (k in ks) e = e.press(k); return e }

fun carryCases() {
    // ---- the QA run 2 sequence (QA04b-2): the tab opens on the wheel at 0:05:00, "Type the time", 1, 5
    val qa = SetupEntry().withLength(5 * 60_000L)              // TimerActivity's default (buildContent)
    R.eq("QA04b-2 default wheel 0:05:00", qa.lengthMs, 300_000L)
    val qk = qa.toggled()
    R.eq("QA04b-2 keypad still shows the wheel's 5 min", qk.keypad.digits to qk.lengthMs, "500" to 300_000L)
    val q15 = qk.keys(Key.D1, Key.D5)
    R.eq("QA04b-2 wheel 0:05:00 -> keypad -> 1, 5 = 15 000 ms", q15.lengthMs, 15_000L)
    R.eq("QA04b-2 ... display 00:00:15", q15.keypad.text(), "00:00:15")
    R.eq("QA04b-2 ... Start enabled", q15.canStart, true)
    R.eq("QA04b-2 ... then 0, 0 = 15:00 (shift-in after the first key)", q15.keys(Key.D0, Key.D0).lengthMs, 900_000L)
    R.eq("QA04b-2 ... then backspace = 1 s", q15.press(Key.BACK).keypad.digits, "1")

    // ---- backspace / 0 / 00 on the carried value, and Start untouched
    val qb = qk.press(Key.BACK)
    R.eq("carried + backspace -> empty", qb.keypad.digits, "")
    R.eq("carried + backspace -> 0 ms", qb.lengthMs, 0L)
    R.eq("carried + backspace -> Start disabled", qb.canStart, false)
    R.eq("carried + backspace + backspace stays empty", qb.press(Key.BACK).keypad.isEmpty, true)
    R.eq("Start untouched = the carried 5 min", qk.lengthMs to qk.canStart, 300_000L to true)
    val q00 = qk.press(Key.D00)
    R.eq("carried + 00 first -> empty", q00.keypad.digits, "")
    R.eq("carried + 00 first -> Start disabled", q00.canStart, false)
    R.eq("carried + 00, 1 = 1 s", q00.press(Key.D1).lengthMs, 1_000L)
    R.eq("carried + 0 first -> empty", qk.press(Key.D0).keypad.isEmpty, true)
    R.eq("carried + 0, 3, 0 = 30 s (as from empty)", qk.keys(Key.D0, Key.D3, Key.D0).lengthMs, 30_000L)
    val k10h = SetupEntry().withWheel(10, 0, 0).toggled()
    R.eq("carried 10:00:00 is 6 digits", k10h.keypad.digits, "100000")
    R.eq("carried 10:00:00 + 5 = 5 s (not ignored as a 7th digit)", k10h.press(Key.D5).lengthMs, 5_000L)
    R.eq("zero wheel -> keypad, 1, 5 = 15 s", SetupEntry().toggled().keys(Key.D1, Key.D5).lengthMs, 15_000L)
    R.eq("typed (not carried) values keep shifting: 1, 2, 3", typed(Key.D1, Key.D2).press(Key.D3).keypad.digits, "123")

    // ---- toggle round trips
    val back = qk.toggled()
    R.eq("round trip wheel 0:05:00 -> keypad -> wheel", back.mode to back.wheel, EntryMode.WHEEL to WheelEntry(0, 5, 0))
    R.eq("two round trips keep 5 min", back.toggled().toggled().toggled().lengthMs, 300_000L)
    val t90 = typed(Key.D9, Key.D0).toggled()
    R.eq("typed 90 -> wheel 0:01:30", t90.wheel, WheelEntry(0, 1, 30))
    val t90k = t90.toggled()
    R.eq("... -> keypad again \"130\" = 90 s", t90k.keypad.digits to t90k.lengthMs, "130" to 90_000L)
    R.eq("... carried again: 2 = 2 s", t90k.press(Key.D2).lengthMs, 2_000L)
    R.eq("typed 1, 2 -> wheel -> keypad, 7 = 7 s", typed(Key.D1, Key.D2).toggled().toggled().press(Key.D7).lengthMs, 7_000L)

    // ---- withLength (editing an idle timer, "+" after a preset) on the keypad
    val wl = SetupEntry(mode = EntryMode.KEYPAD).withLength(600_000L)
    R.eq("withLength 10 min on the keypad", wl.lengthMs, 600_000L)
    R.eq("withLength on the keypad + 3 = 3 s", wl.press(Key.D3).lengthMs, 3_000L)
    R.eq("withLength on the keypad + backspace = empty", wl.press(Key.BACK).canStart, false)
    R.eq("withLength 0 on the keypad + 3 = 3 s", SetupEntry(mode = EntryMode.KEYPAD).withLength(0L).press(Key.D3).lengthMs, 3_000L)
    R.eq("withLength on the wheel -> keypad, 4 = 4 s", SetupEntry().withLength(420_000L).toggled().press(Key.D4).lengthMs, 4_000L)

    // ---- every first key on a carried value acts exactly as on an empty keypad
    for (w in listOf(WheelEntry(0, 0, 1), WheelEntry(0, 5, 0), WheelEntry(1, 30, 0), WheelEntry(10, 0, 0), WheelEntry(99, 59, 59))) {
        val bad = Key.values().filter { k ->
            val got = SetupEntry().withWheel(w.h, w.m, w.s).toggled().press(k)
            val want = typed(k)
            got.keypad.digits != want.keypad.digits || got.lengthMs != want.lengthMs
        }
        R.check("carried $w: each of the 12 keys acts as on an empty keypad", bad.isEmpty()) { "keys that shift into the carried value: $bad" }
    }

    // ---- property: after "Type the time", what was typed is what starts (500 random wheels x key runs, seed 4042)
    val rnd = Random(4042L)
    var bad = 0; var first = ""
    repeat(500) {
        val h = if (rnd.nextBoolean()) 0 else rnd.nextInt(100); val m = rnd.nextInt(60); val s = rnd.nextInt(60)
        val ks = Array(1 + rnd.nextInt(8)) { Key.values()[rnd.nextInt(12)] }
        val got = SetupEntry().withWheel(h, m, s).toggled().keys(*ks)
        val want = typed(*ks)
        if (got.lengthMs != want.lengthMs || got.keypad.digits != want.keypad.digits) {
            if (bad == 0) first = "wheel $h:$m:$s keys ${ks.toList()} -> ${got.keypad.text()} vs ${want.keypad.text()}"
            bad++
        }
    }
    R.check("property: wheel -> keypad -> keys == the same keys on an empty keypad (500 runs)", bad == 0) { "$bad mismatches; first: $first" }

    // ---- random sequences vs the reference (pre-fix-observable state only), seeds 1..400 x 60 steps
    var steps = 0; var provPresses = 0; var mism = 0; var firstMism = ""
    for (seed in 1..400) {
        val r2 = Random(seed.toLong())
        var e = SetupEntry().withLength(5 * 60_000L)
        val ref = RefSetup().also { it.length(5 * 60_000L) }
        val trail = ArrayList<SetupOp>()
        for (step in 0 until 60) {
            val op = SetupOp.random(r2, ref.keypadMode, allowClear = false)
            if (op is SetupOp.Press && ref.prov) provPresses++
            trail.add(op)
            e = applyOld(e, op); applyRef(ref, op); steps++
            val d = oldDiff(e, ref)
            if (d != null) { if (mism == 0) firstMism = "seed $seed step $step after ${trail.takeLast(6)}: $d"; mism++; break }
        }
    }
    R.check("random: 400 sequences x 60 steps match the reference", mism == 0) { "$mism sequences differ; first: $firstMism" }
    R.check("random: the run pressed keys on carried values (>= 200)", provPresses >= 200) { "only $provPresses (steps $steps)" }
}
