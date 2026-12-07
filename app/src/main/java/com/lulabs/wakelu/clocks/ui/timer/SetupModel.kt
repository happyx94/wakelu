package com.lulabs.wakelu.clocks.ui.timer

import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.KeypadEntry
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.WheelEntry

/*
 * Wakelu 0.4 lane U1: PURE models of the Timer tab's setup panel (wheel / keypad, presets, repeat) — no android.*,
 * JVM-tested in test/jvm/clocks_ui. Words come in from string resources ([Units]), so the logic is tested here while
 * every visible string stays in strings_clocks_u1.xml (EN + zh-rTW).
 */

/** Which input the setup panel shows. */
enum class EntryMode { WHEEL, KEYPAD }

/**
 * The setup panel's value. The wheel and the keypad each keep their own entry; switching carries the duration over
 * (wheel 0:05:00 -> keypad "500"; keypad "90" = 00:00:90 -> wheel 0:01:30), so a toggle never loses what was set.
 *
 * QA04b-2 (fix wave 3): a value the keypad got from the wheel ([toggled]) or from [withLength] is [provisional] until
 * a key is pressed. It shows muted (every [KeyField.typed] false), the first key REPLACES it (the entry starts from
 * empty, then takes that key: wheel 0:05:00 -> keypad, 1, 5 = 00:00:15, not 05:00:15), so 0 / 00 / backspace leave
 * it empty, and an untouched Start uses it. Keypad -> wheel still carries the typed value; back on the keypad it is
 * provisional again.
 */
data class SetupEntry(
    val mode: EntryMode = EntryMode.WHEEL,
    val wheel: WheelEntry = WheelEntry(),
    val keypad: KeypadEntry = KeypadEntry.EMPTY,
    /** The keypad value was carried in (toggle / [withLength]), not typed. Read [provisional]. */
    val carried: Boolean = false,
) {
    /** What Start would use (keypad capped at 99:59:59 by KeypadEntry). */
    val lengthMs: Long get() = if (mode == EntryMode.WHEEL) wheel.toMs() else keypad.toMs()
    /** Start / "save as preset" are enabled only for a valid length (1 s .. 99:59:59): disabled at 0:00. */
    val canStart: Boolean get() = TimerEngine.lengthOk(lengthMs)
    /** The keypad holds more than 99:59:59 (Start uses 99:59:59; the panel says so). */
    val capped: Boolean get() = mode == EntryMode.KEYPAD && keypad.overMax
    /** The keypad shows a carried value nobody typed: muted, and the next key starts over (never shifts in after it). */
    val provisional: Boolean get() = carried && mode == EntryMode.KEYPAD && !keypad.isEmpty
    /** The keypad display (all three fields muted while [provisional]). */
    val keyFields: List<KeyField> get() = Keypad.fields(keypad, provisional)
    /** Whether keypad key [k] does anything now (every key does on a [provisional] value: it replaces or clears it). */
    fun keyEnabled(k: Key): Boolean = Keypad.enabled(keypad, k, provisional)

    fun toggled(): SetupEntry = when (mode) {
        EntryMode.WHEEL -> {
            val k = if (wheel.isZero) KeypadEntry.EMPTY else KeypadEntry.fromMs(wheel.toMs())
            copy(mode = EntryMode.KEYPAD, keypad = k, carried = !k.isEmpty)
        }
        EntryMode.KEYPAD -> copy(mode = EntryMode.WHEEL, wheel = WheelEntry.fromMs(keypad.toMs()), carried = false)
    }

    /** Both inputs set to [ms] (editing an idle timer, "+" after a preset), mode kept; provisional on the keypad. */
    fun withLength(ms: Long): SetupEntry {
        val k = if (ms <= 0L) KeypadEntry.EMPTY else KeypadEntry.fromMs(ms)
        return copy(wheel = WheelEntry.fromMs(ms), keypad = k, carried = mode == EntryMode.KEYPAD && !k.isEmpty)
    }

    fun withWheel(h: Int, m: Int, s: Int): SetupEntry = copy(wheel = WheelEntry(h, m, s).normalized())
    /** A keypad key: on a [provisional] value the entry starts from empty first; afterwards the value counts as typed. */
    fun press(key: Key): SetupEntry = copy(keypad = Keypad.apply(if (provisional) KeypadEntry.EMPTY else keypad, key), carried = false)
    /** Long-press backspace: an empty keypad (the wheel keeps its value). */
    fun clearedKeypad(): SetupEntry = copy(keypad = KeypadEntry.EMPTY, carried = false)
    fun cleared(): SetupEntry = copy(wheel = WheelEntry(), keypad = KeypadEntry.EMPTY, carried = false)
}

/** Keypad keys (Samsung / Google layout: 1-9, then 00, 0, backspace). */
enum class Key(val digit: Int) { D1(1), D2(2), D3(3), D4(4), D5(5), D6(6), D7(7), D8(8), D9(9), D00(-2), D0(0), BACK(-1) }

/** One of the three fields of the keypad display: "05" and whether a typed digit is in it (typed = strong colour). */
data class KeyField(val value: String, val typed: Boolean)

object Keypad {
    /** Grid rows, top to bottom. */
    val ROWS: List<List<Key>> = listOf(
        listOf(Key.D1, Key.D2, Key.D3), listOf(Key.D4, Key.D5, Key.D6), listOf(Key.D7, Key.D8, Key.D9), listOf(Key.D00, Key.D0, Key.BACK),
    )

    fun apply(e: KeypadEntry, k: Key): KeypadEntry = when (k) {
        Key.BACK -> e.backspace()
        Key.D00 -> e.press(0).press(0)
        else -> e.press(k.digit)
    }

    /** A key that would change nothing is disabled: digits when 6 are typed, 0 / 00 before the first digit (a leading
     *  zero is ignored), backspace when empty. On a [provisional] (carried) value every key is enabled: a digit
     *  replaces it, 0 / 00 / backspace clear it (QA04b-2). */
    fun enabled(e: KeypadEntry, k: Key, provisional: Boolean = false): Boolean = if (provisional && !e.isEmpty) true else when (k) {
        Key.BACK -> !e.isEmpty
        Key.D0, Key.D00 -> !e.isEmpty && e.digits.length < KeypadEntry.MAX_DIGITS
        else -> e.digits.length < KeypadEntry.MAX_DIGITS
    }

    /** hh, mm, ss exactly as typed ("00", "00", "90") with which of them hold typed digits (the shift-in from the
     *  right: the 1st digit lands in ss, the 3rd reaches mm, the 5th reaches hh). A [provisional] (carried) value is
     *  shown but nothing in it counts as typed: all three fields are muted (QA04b-2). */
    fun fields(e: KeypadEntry, provisional: Boolean = false): List<KeyField> {
        val parts = e.text().split(':')
        val firstTyped = if (provisional) Int.MAX_VALUE else KeypadEntry.MAX_DIGITS - e.digits.length
        return parts.mapIndexed { i, v -> KeyField(v, 2 * i + 1 >= firstTyped) }
    }
}

/** Unit words for [DurationWords] (from string resources: "hr" / "min" / "sec", 「小時」/「分鐘」/「秒」). */
data class Units(val h: String, val m: String, val s: String)

object DurationWords {
    /** "1 hr 30 min", "45 sec", "2 min 5 sec", "99 hr 59 min 59 sec"; zero parts dropped; 0 -> "0 sec". Floored to
     *  whole seconds. Used for preset chips and the round-length line. */
    fun short(ms: Long, u: Units): String {
        val p = DurationFormat.parts(if (ms < 0) 0L else ms, roundUp = false)
        val out = ArrayList<String>(3)
        if (p.h > 0) out.add("${p.h} ${u.h}")
        if (p.m > 0) out.add("${p.m} ${u.m}")
        if (p.s > 0 || out.isEmpty()) out.add("${p.s} ${u.s}")
        return out.joinToString(" ")
    }
}

object PresetChips {
    /** A preset name longer than this is shortened on its chip (the long-press sheet shows it in full). */
    const val NAME_CHARS = 14

    /** Chip text: the duration for an unnamed preset ("5 min"), else "name · duration" ("Pasta · 8 min"). */
    fun label(p: Preset, u: Units): String {
        val d = DurationWords.short(p.lengthMs, u)
        val n = p.name.trim()
        return if (n.isEmpty()) d else clip(n, NAME_CHARS) + " · " + d
    }

    /** [s] cut to [max] code points + "…" (never splits a surrogate pair). */
    fun clip(s: String, max: Int): String {
        val cps = s.codePointCount(0, s.length)
        if (cps <= max) return s
        return s.substring(0, s.offsetByCodePoints(0, maxOf(1, max - 1))) + "…"
    }

    /** "+" (save the current value as a preset) is enabled for a valid length while fewer than 24 presets exist. */
    fun canSave(lengthMs: Long, presets: List<Preset>): Boolean = TimerEngine.lengthOk(lengthMs) && presets.size < Presets.MAX

    /** Where "Move earlier" / "Move later" would put preset [id] (null = it is already first / last, or unknown). */
    fun moveTarget(presets: List<Preset>, id: String, dir: Int): Int? {
        val i = presets.indexOfFirst { it.id == id }
        if (i < 0) return null
        val j = i + dir
        return if (j in presets.indices && j != i) j else null
    }
}

/** Auto-repeat choices (D-X1): Off (1 round), 2..20 rounds, until stopped (0). */
object RepeatChoice {
    val OPTIONS: List<Int> = listOf(1) + (2..TimerEngine.MAX_REPEAT).toList() + listOf(TimerEngine.UNTIL_STOPPED)

    /** Index in [OPTIONS] of [n] (an invalid value reads as Off). */
    fun indexOf(n: Int): Int = OPTIONS.indexOf(n).let { if (it < 0) 0 else it }
}

/** What the Timer tab shows: the setup panel (nothing set up yet, "Add timer", or editing an idle timer) or the list. */
enum class TimerMode { SETUP, LIST }

object TimerScreen {
    fun mode(timerCount: Int, wantSetup: Boolean): TimerMode = if (timerCount == 0 || wantSetup) TimerMode.SETUP else TimerMode.LIST
    /** Back leaves the setup panel for the list only when there is a list to go back to. */
    fun backToList(mode: TimerMode, timerCount: Int): Boolean = mode == TimerMode.SETUP && timerCount > 0
    /** Another timer can be added (20 at most). */
    fun canAdd(timerCount: Int): Boolean = timerCount < TimerEngine.MAX_TIMERS
    /** The "Repeat last timer" chip shows once a timer has finished. */
    fun showRepeatLast(state: ClocksState): Boolean = state.lastFinished != null
}
