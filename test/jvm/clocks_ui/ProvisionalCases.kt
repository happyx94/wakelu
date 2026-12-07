package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.timer.KeypadEntry
import com.lulabs.wakelu.clocks.timer.WheelEntry
import com.lulabs.wakelu.clocks.ui.timer.EntryMode
import com.lulabs.wakelu.clocks.ui.timer.Key
import com.lulabs.wakelu.clocks.ui.timer.KeyField
import com.lulabs.wakelu.clocks.ui.timer.Keypad
import com.lulabs.wakelu.clocks.ui.timer.SetupEntry
import java.io.File
import java.nio.charset.Charset
import java.util.Random

/*
 * Fix wave 3 (lane F8), QA04b-2, the new API: SetupEntry.carried / provisional / keyFields / keyEnabled /
 * clearedKeypad, Keypad.fields / enabled with `provisional`, the TalkBack string, and source checks that the keypad
 * view and TimerActivity read the provisional state (the JVM cannot run the view). Behaviour that the pre-fix API can
 * express is in CarryCases.kt.
 */
object ProvisionalCases {
    private val ALL_KEYS = Key.values().toList()
    private val MUTED_00_05_00 = listOf(KeyField("00", false), KeyField("05", false), KeyField("00", false))

    /** The new-API state of [e] vs [r] (keypad mode: provisional, fields, every key's enabled state); null = same. */
    fun newDiff(e: SetupEntry, r: RefSetup): String? {
        oldDiff(e, r)?.let { return it }
        if (e.provisional != r.prov) return "provisional ${e.provisional} vs ${r.prov}"
        if (!r.keypadMode) return null
        val f = e.keyFields
        if (f.map { it.typed } != r.typedFields()) return "typed ${f.map { it.typed }} vs ${r.typedFields()}"
        if (f.map { it.value } != r.fieldValues()) return "fields ${f.map { it.value }} vs ${r.fieldValues()}"
        val en = ALL_KEYS.filter { e.keyEnabled(it) != r.enabled(it) }
        if (en.isNotEmpty()) return "enabled differs for $en"
        return null
    }

    fun run(root: File) {
        // ---- the provisional state
        val k5 = SetupEntry().withLength(5 * 60_000L).toggled()
        R.eq("prov: wheel 0:05:00 -> keypad is provisional", k5.provisional, true)
        R.eq("prov: ... carried", k5.carried, true)
        R.eq("prov: ... display 00 05 00, all muted", k5.keyFields, MUTED_00_05_00)
        R.check("prov: ... every key enabled", ALL_KEYS.all { k5.keyEnabled(it) }) { ALL_KEYS.filter { !k5.keyEnabled(it) }.toString() }
        val k1 = k5.press(Key.D1)
        R.eq("prov: first digit -> typed, not provisional", k1.provisional to k1.carried, false to false)
        R.eq("prov: first digit -> display 00 00 01, ss typed", k1.keyFields, listOf(KeyField("00", false), KeyField("00", false), KeyField("01", true)))
        val kb = k5.press(Key.BACK)
        R.eq("prov: backspace -> empty, not provisional", kb.keypad.isEmpty to kb.provisional, true to false)
        R.eq("prov: backspace -> 00 00 00 muted", kb.keyFields, listOf(KeyField("00", false), KeyField("00", false), KeyField("00", false)))
        R.eq("prov: backspace -> empty-keypad keys (back off, 0 off, 00 off, 5 on)",
            listOf(kb.keyEnabled(Key.BACK), kb.keyEnabled(Key.D0), kb.keyEnabled(Key.D00), kb.keyEnabled(Key.D5)), listOf(false, false, false, true))
        val k10 = SetupEntry().withWheel(10, 0, 0).toggled()
        R.check("prov: carried 10:00:00 (6 digits) keeps 1-9, 0, 00, backspace enabled", ALL_KEYS.all { k10.keyEnabled(it) }) { ALL_KEYS.filter { !k10.keyEnabled(it) }.toString() }
        R.eq("prov: typed 6 digits -> digits off (rule unchanged)", typed(Key.D1, Key.D2, Key.D3, Key.D4, Key.D5, Key.D6).keyEnabled(Key.D5), false)
        R.eq("prov: zero wheel -> keypad is not provisional", SetupEntry().toggled().provisional, false)
        R.eq("prov: EXTRA_OPEN_KEYPAD entry (empty keypad) is not provisional", SetupEntry(mode = EntryMode.KEYPAD).provisional, false)
        R.eq("prov: the wheel itself is never provisional", SetupEntry().withWheel(0, 5, 0).provisional, false)
        val kw = k5.toggled()
        R.eq("prov: keypad -> wheel clears it", kw.provisional to kw.carried, false to false)
        R.eq("prov: ... back on the keypad it is provisional again", kw.toggled().provisional, true)
        R.eq("prov: typed -> wheel -> keypad is provisional", typed(Key.D9, Key.D0).toggled().toggled().provisional, true)
        R.eq("prov: typed 9 0 -> wheel -> keypad: 00 01 30 all muted", typed(Key.D9, Key.D0).toggled().toggled().keyFields.map { it.typed }, listOf(false, false, false))
        val wl = SetupEntry(mode = EntryMode.KEYPAD).withLength(600_000L)
        R.eq("prov: withLength on the keypad is provisional", wl.provisional, true)
        R.eq("prov: withLength 0 on the keypad is not", SetupEntry(mode = EntryMode.KEYPAD).withLength(0L).provisional, false)
        R.eq("prov: withLength 500 ms on the keypad (floors to empty) is not", SetupEntry(mode = EntryMode.KEYPAD).withLength(500L).provisional, false)
        R.eq("prov: withLength on the wheel does not set carried", SetupEntry().withLength(600_000L).carried, false)
        R.eq("prov: withLength on a provisional keypad -> provisional (new value)", k5.withLength(60_000L).let { it.provisional to it.keypad.digits }, true to "100")
        R.eq("prov: withLength on a typed keypad -> provisional", typed(Key.D4).withLength(60_000L).provisional, true)
        val kc = k5.clearedKeypad()
        R.eq("prov: long-press clear -> empty, not provisional", kc.keypad.isEmpty to kc.provisional, true to false)
        R.eq("prov: long-press clear keeps the wheel", kc.wheel, WheelEntry(0, 5, 0))
        R.eq("prov: long-press clear, 7 = 7 s", kc.press(Key.D7).lengthMs, 7_000L)
        val stray = k5.copy(keypad = KeypadEntry.EMPTY)
        R.eq("prov: an empty keypad is never provisional (even with carried set)", stray.provisional, false)
        R.eq("prov: ... and the next digit is typed normally", stray.press(Key.D1).let { it.keypad.digits to it.carried }, "1" to false)
        R.eq("prov: carried 99:59:59 is not capped", SetupEntry().withWheel(99, 59, 59).toggled().capped, false)
        R.eq("prov: Keypad.fields default = not provisional", Keypad.fields(KeypadEntry.of("123")), Keypad.fields(KeypadEntry.of("123"), false))
        R.check("prov: Keypad.enabled default = not provisional", ALL_KEYS.all { Keypad.enabled(KeypadEntry.of("1"), it) == Keypad.enabled(KeypadEntry.of("1"), it, false) })
        R.check("prov: Keypad.enabled(empty, provisional) = the empty-keypad rule", ALL_KEYS.all { Keypad.enabled(KeypadEntry.EMPTY, it, true) == Keypad.enabled(KeypadEntry.EMPTY, it) })

        // ---- random sequences (incl. long-press clear) vs the reference: provisional, fields, enabled keys; seeds 1001..1400
        var steps = 0; var mism = 0; var first = ""
        val hit = IntArray(5)                 // provisional digit / provisional 0-00 / provisional back / clear / back to provisional
        for (seed in 1001..1400) {
            val rnd = Random(seed.toLong())
            var e = SetupEntry().withLength(5 * 60_000L)
            val ref = RefSetup().also { it.length(5 * 60_000L) }
            val trail = ArrayList<SetupOp>()
            for (step in 0 until 60) {
                val op = SetupOp.random(rnd, ref.keypadMode, allowClear = true)
                if (op is SetupOp.Press && ref.prov) hit[when (op.k) { Key.BACK -> 2; Key.D0, Key.D00 -> 1; else -> 0 }]++
                if (op == SetupOp.Clear) hit[3]++
                val wasProv = ref.prov
                trail.add(op)
                e = if (op == SetupOp.Clear) e.clearedKeypad() else applyOld(e, op)
                applyRef(ref, op); steps++
                if (ref.prov && !wasProv) hit[4]++
                val d = newDiff(e, ref)
                if (d != null) { if (mism == 0) first = "seed $seed step $step after ${trail.takeLast(6)}: $d"; mism++; break }
            }
        }
        R.check("prov random: 400 sequences x 60 steps match the reference (provisional, fields, keys)", mism == 0) { "$mism differ; first: $first" }
        R.check("prov random: covered digit / 0-00 / backspace on carried values, clears, re-carries (each >= 20)", hit.all { it >= 20 }) { hit.toList().toString() + " in $steps steps" }

        // ---- the TalkBack string (EN + zh, Big5) and the view / activity wiring (source checks)
        val enF = File(root, "app/src/main/res/values/strings_clocks_u1.xml")
        val zhF = File(root, "app/src/main/res/values-zh-rTW/strings_clocks_u1.xml")
        if (enF.isFile && zhF.isFile) {
            val en = ResCases.parse(enF); val zh = ResCases.parse(zhF)
            R.eq("res EN length_carried_a11y (QA04b-2)", en["clocks_u1_length_carried_a11y"], "Timer length: %1\$s. Type a new time to replace it.")
            R.eq("res ZH length_carried_a11y (QA04b-2)", zh["clocks_u1_length_carried_a11y"], "計時長度：%1\$s。輸入新的時間即可取代。")
            val z = zh["clocks_u1_length_carried_a11y"] ?: ""
            // Big5 family, as lanes a2 / bed do (Java's Big5 and CP950 differ on a few symbols); Python's s.encode('big5')
            // is the authoritative check (fix3-record.md)
            val encs = listOf("Big5", "x-windows-950").mapNotNull { n -> try { Charset.forName(n) } catch (t: Throwable) { null } }
            R.check("res ZH length_carried_a11y is Big5", encs.isNotEmpty() && z.isNotEmpty() && z.all { c -> encs.any { it.newEncoder().canEncode(c) } }) { "charsets $encs" }
            R.eq("res EN key_clear kept (backspace label on a carried value)", en["clocks_u1_key_clear"], "Clear")
        } else R.check("res files present (PROV)", false) { "${enF.path} ${zhF.path}" }
        val ui = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val views = File(ui, "timer/TimerViews.kt")
        val act = File(ui, "TimerActivity.kt")
        R.check("drift TimerViews.kt + TimerActivity.kt present", views.isFile && act.isFile)
        if (views.isFile) {
            val src = views.readText()
            val at = src.indexOf("fun bind(s: SetupEntry")
            val body = if (at < 0) "" else src.substring(at, src.indexOf("\n    }\n", at).let { if (it < 0) src.length else it })
            R.check("drift KeypadPanel.bind takes the SetupEntry", at >= 0)
            R.check("drift KeypadPanel.bind colours from keyFields", body.contains("s.keyFields"))
            R.check("drift KeypadPanel.bind enables keys by keyEnabled", body.contains("s.keyEnabled(k)"))
            R.check("drift KeypadPanel.bind: carried TalkBack string + backspace reads Clear",
                body.contains("R.string.clocks_u1_length_carried_a11y") && body.contains("R.string.clocks_u1_key_clear"))
            R.check("drift TimerViews.kt has no Keypad.fields( / Keypad.enabled( call (they would skip provisional)",
                !src.contains("Keypad.fields(") && !src.contains("Keypad.enabled("))
        }
        if (act.isFile) {
            val src = act.readText()
            R.check("drift TimerActivity long-press clear uses clearedKeypad()", src.contains("keypad.onClear = { setEntry(setup.clearedKeypad()"))
            R.check("drift TimerActivity never copies a keypad into SetupEntry (would keep `carried`)", !src.contains("copy(keypad ="))
            R.check("drift TimerActivity binds the keypad with the whole SetupEntry", src.contains("keypad.bind(e, "))
        }
    }
}
