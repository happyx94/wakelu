package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.KeypadEntry
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.WheelEntry
import com.lulabs.wakelu.clocks.ui.timer.DurationWords
import com.lulabs.wakelu.clocks.ui.timer.EntryMode
import com.lulabs.wakelu.clocks.ui.timer.Key
import com.lulabs.wakelu.clocks.ui.timer.KeyField
import com.lulabs.wakelu.clocks.ui.timer.Keypad
import com.lulabs.wakelu.clocks.ui.timer.PresetChips
import com.lulabs.wakelu.clocks.ui.timer.RepeatChoice
import com.lulabs.wakelu.clocks.ui.timer.SetupEntry
import com.lulabs.wakelu.clocks.ui.timer.TimerMode
import com.lulabs.wakelu.clocks.ui.timer.TimerScreen
import com.lulabs.wakelu.clocks.ui.timer.Units

val EN = Units("h", "min", "sec")              // visible words, clocks_u1_word_h (R2-S8: "1 h 30 min" like the app)
val EN_SPOKEN = Units("hr", "min", "sec")      // TalkBack words (clocks_u1_unit_h), unchanged
val ZH = Units("小時", "分鐘", "秒")

fun typed(vararg keys: Key): SetupEntry {
    var e = SetupEntry(mode = EntryMode.KEYPAD)
    for (k in keys) e = e.press(k)
    return e
}

fun setupCases() {
    // wheel <-> keypad
    val e0 = SetupEntry()
    R.eq("empty: 0 ms", e0.lengthMs, 0L)
    R.eq("empty: Start disabled", e0.canStart, false)
    val w5 = e0.withWheel(0, 5, 0)
    R.eq("wheel 0:05:00", w5.lengthMs, 300_000L)
    R.eq("wheel 0:05:00 Start enabled", w5.canStart, true)
    R.eq("wheel 0:00:01 Start enabled", e0.withWheel(0, 0, 1).canStart, true)
    val k5 = w5.toggled()
    R.eq("toggle -> keypad mode", k5.mode, EntryMode.KEYPAD)
    R.eq("toggle carries 5 min as \"500\"", k5.keypad.digits, "500")
    R.eq("toggle keeps the length", k5.lengthMs, 300_000L)
    R.eq("toggle a zero wheel -> empty keypad", e0.toggled().keypad.isEmpty, true)
    val k90 = typed(Key.D9, Key.D0)
    R.eq("keypad 90 = 90 s", k90.lengthMs, 90_000L)
    R.eq("keypad 90 -> wheel 0:01:30", k90.toggled().wheel, WheelEntry(0, 1, 30))
    R.eq("keypad -> wheel mode", k90.toggled().mode, EntryMode.WHEEL)
    val over = typed(Key.D9, Key.D9, Key.D9, Key.D9, Key.D9, Key.D9)
    R.eq("keypad 99:99:99 capped", over.capped, true)
    R.eq("keypad 99:99:99 starts at 99:59:59", over.lengthMs, TimerEngine.MAX_MS)
    R.eq("keypad 99:99:99 -> wheel 99:59:59", over.toggled().wheel, WheelEntry(99, 59, 59))
    R.eq("wheel never capped", over.toggled().capped, false)
    R.eq("00 before any digit is ignored", typed(Key.D00).keypad.isEmpty, true)
    R.eq("1 then 00 = 1:00", typed(Key.D1, Key.D00).lengthMs, 60_000L)
    R.eq("backspace", typed(Key.D1, Key.D2, Key.BACK).keypad.digits, "1")
    R.eq("backspace on empty", typed(Key.BACK).keypad.isEmpty, true)
    R.eq("7th digit ignored", typed(Key.D1, Key.D2, Key.D3, Key.D4, Key.D5, Key.D6, Key.D7).keypad.digits, "123456")
    R.eq("withLength 0 -> empty keypad", w5.withLength(0L).keypad.isEmpty, true)
    R.eq("withLength 90 s -> wheel 0:01:30", e0.withLength(90_000L).wheel, WheelEntry(0, 1, 30))
    R.eq("withLength keeps mode", k5.withLength(60_000L).mode, EntryMode.KEYPAD)
    R.eq("withWheel clamps", e0.withWheel(120, 75, -3).wheel, WheelEntry(99, 59, 0))
    R.eq("cleared", w5.cleared().lengthMs, 0L)

    // keypad keys + fields
    val empty = KeypadEntry.EMPTY
    val full = KeypadEntry.of("123456")
    R.eq("keys: grid 4 rows x 3", Keypad.ROWS.map { it.size }, listOf(3, 3, 3, 3))
    R.eq("keys: empty backspace off", Keypad.enabled(empty, Key.BACK), false)
    R.eq("keys: empty 0 off", Keypad.enabled(empty, Key.D0), false)
    R.eq("keys: empty 00 off", Keypad.enabled(empty, Key.D00), false)
    R.eq("keys: empty 5 on", Keypad.enabled(empty, Key.D5), true)
    R.eq("keys: full 5 off", Keypad.enabled(full, Key.D5), false)
    R.eq("keys: full 0 off", Keypad.enabled(full, Key.D0), false)
    R.eq("keys: full backspace on", Keypad.enabled(full, Key.BACK), true)
    R.eq("keys: 1 typed 0 on", Keypad.enabled(KeypadEntry.of("1"), Key.D0), true)
    R.eq("fields: empty", Keypad.fields(empty), listOf(KeyField("00", false), KeyField("00", false), KeyField("00", false)))
    R.eq("fields: 5 -> ss typed", Keypad.fields(KeypadEntry.of("5")).map { it.typed }, listOf(false, false, true))
    R.eq("fields: 123", Keypad.fields(KeypadEntry.of("123")), listOf(KeyField("00", false), KeyField("01", true), KeyField("23", true)))
    R.eq("fields: 12345 reaches hh", Keypad.fields(KeypadEntry.of("12345")).map { it.typed }, listOf(true, true, true))
    R.eq("fields: 90 as typed", Keypad.fields(KeypadEntry.of("90")).map { it.value }, listOf("00", "00", "90"))

    // duration words
    R.eq("words 0", DurationWords.short(0L, EN), "0 sec")
    R.eq("words 45 s", DurationWords.short(45_000L, EN), "45 sec")
    R.eq("words 1 min", DurationWords.short(60_000L, EN), "1 min")
    R.eq("words 1 h 30 min", DurationWords.short(5_400_000L, EN), "1 h 30 min")
    R.eq("words 1 h 2 min 3 sec", DurationWords.short(3_723_000L, EN), "1 h 2 min 3 sec")
    R.eq("words max", DurationWords.short(TimerEngine.MAX_MS, EN), "99 h 59 min 59 sec")
    R.eq("words 1 h exact", DurationWords.short(3_600_000L, EN), "1 h")
    R.eq("words spoken 1 hr 30 min", DurationWords.short(5_400_000L, EN_SPOKEN), "1 hr 30 min")
    R.eq("words spoken max", DurationWords.short(TimerEngine.MAX_MS, EN_SPOKEN), "99 hr 59 min 59 sec")
    R.eq("words floor", DurationWords.short(1_999L, EN), "1 sec")
    R.eq("words negative", DurationWords.short(-1L, EN), "0 sec")
    R.eq("words zh", DurationWords.short(5_400_000L, ZH), "1 小時 30 分鐘")
    R.eq("words zh seconds", DurationWords.short(30_000L, ZH), "30 秒")

    // presets
    R.eq("chip unnamed default", PresetChips.label(Presets.DEFAULTS[2], EN), "5 min")
    R.eq("chip unnamed zh", PresetChips.label(Presets.DEFAULTS[0], ZH), "1 分鐘")
    R.eq("chip named", PresetChips.label(Preset("p", "Pasta", 480_000L), EN), "Pasta · 8 min")
    R.eq("chip named zh", PresetChips.label(Preset("p", "煮麵", 480_000L), ZH), "煮麵 · 8 分鐘")
    R.eq("chip blank name = unnamed", PresetChips.label(Preset("p", "   ", 60_000L), EN), "1 min")
    R.eq("chip long name clipped", PresetChips.label(Preset("p", "Sourdough second rise", 3_600_000L), EN), "Sourdough sec… · 1 h")
    R.eq("chip 1 h 30 min (R2-S8)", PresetChips.label(Preset("p", "", 5_400_000L), EN), "1 h 30 min")
    R.eq("clip short unchanged", PresetChips.clip("Tea", 14), "Tea")
    R.eq("clip exact length unchanged", PresetChips.clip("12345678901234", 14), "12345678901234")
    val emoji = "\uD83C\uDF5D".repeat(20)      // 20 x spaghetti (surrogate pairs)
    val ce = PresetChips.clip(emoji, 14)
    R.eq("clip never splits a surrogate pair", ce, "\uD83C\uDF5D".repeat(13) + "…")
    R.eq("save: 0 -> no", PresetChips.canSave(0L, Presets.DEFAULTS), false)
    R.eq("save: 7 min -> yes", PresetChips.canSave(420_000L, Presets.DEFAULTS), true)
    R.eq("save: 24 presets -> no", PresetChips.canSave(420_000L, List(Presets.MAX) { Preset("p$it", "", (it + 1) * 1000L) }), false)
    R.eq("move first earlier -> none", PresetChips.moveTarget(Presets.DEFAULTS, "default-1m", -1), null)
    R.eq("move first later -> 1", PresetChips.moveTarget(Presets.DEFAULTS, "default-1m", 1), 1)
    R.eq("move last later -> none", PresetChips.moveTarget(Presets.DEFAULTS, "default-30m", 1), null)
    R.eq("move unknown -> none", PresetChips.moveTarget(Presets.DEFAULTS, "nope", 1), null)

    // repeat + screen modes
    R.eq("repeat options: Off, 2..20, until stopped", RepeatChoice.OPTIONS.size, 21)
    R.eq("repeat options ends", RepeatChoice.OPTIONS.first() to RepeatChoice.OPTIONS.last(), 1 to TimerEngine.UNTIL_STOPPED)
    R.eq("repeat options all valid", RepeatChoice.OPTIONS.all { TimerEngine.repeatOk(it) }, true)
    R.eq("repeat index of until stopped", RepeatChoice.indexOf(0), 20)
    R.eq("repeat index of 7", RepeatChoice.indexOf(7), 6)
    R.eq("repeat index of invalid -> Off", RepeatChoice.indexOf(99), 0)
    R.eq("mode: no timers -> setup", TimerScreen.mode(0, false), TimerMode.SETUP)
    R.eq("mode: timers -> list", TimerScreen.mode(2, false), TimerMode.LIST)
    R.eq("mode: Add timer -> setup", TimerScreen.mode(2, true), TimerMode.SETUP)
    R.eq("back: setup with a list", TimerScreen.backToList(TimerMode.SETUP, 2), true)
    R.eq("back: setup, nothing to go back to", TimerScreen.backToList(TimerMode.SETUP, 0), false)
    R.eq("back: list", TimerScreen.backToList(TimerMode.LIST, 2), false)
    R.eq("add: 19 timers", TimerScreen.canAdd(19), true)
    R.eq("add: 20 timers (max)", TimerScreen.canAdd(TimerEngine.MAX_TIMERS), false)
}
