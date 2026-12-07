package com.lulabs.wakelu.test.clocks.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/*
 * Fix wave 1 (lane F3): the U1 string files + two source drift checks.
 *   - EN and zh name the same strings, with the same placeholders; zh is Chinese text with full-width punctuation (R2-M1 rule)
 *   - the new / changed wording: R2-M3 "Timer sound", R2-S1 進行中, R2-S3 「+1 分鐘」, R2-S8 "h", R2-S9 "Ends at" + one too-many message
 *   - the Timer tab no longer labels its sound with the alarm editor's edit_sound ("Alarm sound")
 *   - fix wave 3b (F10): every zh middle dot is " · " (one space each side), like EN and the rest of the app
 * [root] = the tree root (the runner's results dir is <root>/build-jvm/clocks-ui/results).
 */
object ResCases {
    private val PH = Regex("%(\\d+)\\$([sd])")

    fun parse(f: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val list = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until list.length) {
            val e = list.item(i) as org.w3c.dom.Element
            out[e.getAttribute("name")] = unescape(e.textContent)
        }
        return out
    }

    /** aapt2's rules for what these files use: outer "..." quotes keep spaces, \' \" \\ \n \t. */
    fun unescape(s: String): String {
        var t = s.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length - 1)
        val b = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '\\' && i + 1 < t.length) {
                when (val n = t[i + 1]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); else -> b.append(n) }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    private fun isCjk(c: Char): Boolean {
        val o = c.code
        return o in 0x3400..0x9FFF || o in 0x3000..0x303F || o in 0xFF00..0xFFEF || o in 0x2E80..0x2FDF
    }

    private val PH_END = Regex("%\\d+\\$[sd]$")
    private val PH_START = Regex("^%\\d+\\$[sd]")

    /** Same rule as zh_scan.py: ASCII , : ( ) ; next to CJK / a format code, or , ; ( ) anywhere in Han text. */
    fun asciiPunctHits(s: String): Int {
        val hasHan = s.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        var n = 0
        for ((i, c) in s.withIndex()) {
            if (c !in ",:();") continue
            var l = i - 1; while (l >= 0 && s[l] == ' ') l--
            var r = i + 1; while (r < s.length && s[r] == ' ') r++
            val lc = if (l >= 0) s[l] else null
            val rc = if (r < s.length) s[r] else null
            if (c == ':' && lc != null && rc != null && lc.isDigit() && rc.isDigit()) continue
            val lph = l >= 0 && PH_END.containsMatchIn(s.substring(0, l + 1))
            val rph = r < s.length && PH_START.containsMatchIn(s.substring(r))
            val adj = (lc != null && !lph && isCjk(lc)) || (rc != null && !rph && isCjk(rc))
            if (adj || lph || rph || (hasHan && c in ",;()")) n++
        }
        return n
    }

    /** F10: a U+00B7 middle dot without exactly one ASCII space on each side (string edges count as missing). */
    fun dotSpacingHits(s: String): Int {
        var n = 0
        for ((i, c) in s.withIndex()) {
            if (c != '\u00B7') continue
            val leftOk = i >= 1 && s[i - 1] == ' ' && (i < 2 || s[i - 2] != ' ')
            val rightOk = i + 1 < s.length && s[i + 1] == ' ' && (i + 2 >= s.length || s[i + 2] != ' ')
            if (!leftOk || !rightOk) n++
        }
        return n
    }

    fun run(root: File) {
        val enF = File(root, "app/src/main/res/values/strings_clocks_u1.xml")
        val zhF = File(root, "app/src/main/res/values-zh-rTW/strings_clocks_u1.xml")
        R.check("res files present", enF.isFile && zhF.isFile) { "${enF.path} ${zhF.path}" }
        if (!enF.isFile || !zhF.isFile) return
        val en = parse(enF); val zh = parse(zhF)
        R.check("res EN and ZH name the same strings (${en.size})", en.keys == zh.keys) { "EN-only ${en.keys - zh.keys} ZH-only ${zh.keys - en.keys}" }
        R.check("res every name has the clocks_u1_ prefix", en.keys.all { it.startsWith("clocks_u1_") }) { en.keys.filter { !it.startsWith("clocks_u1_") }.toString() }
        val phBad = en.keys.filter { k -> zh[k] != null && PH.findAll(en[k]!!).map { it.value }.toList() != PH.findAll(zh[k]!!).map { it.value }.toList() }
        R.check("res EN and ZH have the same placeholders in the same order", phBad.isEmpty()) { phBad.toString() }
        val punct = zh.filter { (_, v) -> asciiPunctHits(v) > 0 }
        R.check("res ZH uses full-width punctuation (${zh.size} strings)", punct.isEmpty()) { punct.toString() }
        R.eq("punct rule catches %1\$s,%2\$s", asciiPunctHits("%1\$s,%2\$s"), 1)
        R.eq("punct rule leaves 99:59:59 alone", asciiPunctHits("最長 99:59:59"), 0)
        R.eq("punct rule catches 時間(本地)", asciiPunctHits("時間(本地)"), 2)

        // fix wave 1 wording
        R.eq("res EN timer_sound (R2-M3)", en["clocks_u1_timer_sound"], "Timer sound")
        R.eq("res ZH timer_sound (R2-M3)", zh["clocks_u1_timer_sound"], "計時器鈴聲")
        R.eq("res ZH sub_running (R2-S1)", zh["clocks_u1_sub_running"], "%1\$d 個進行中")
        R.eq("res ZH add_minute (R2-S3)", zh["clocks_u1_add_minute"], "+1 分鐘")
        R.eq("res ZH add_minute_a11y kept (R2-S3)", zh["clocks_u1_add_minute_a11y"], "再加 1 分鐘")
        R.eq("res EN word_h (R2-S8)", en["clocks_u1_word_h"], "h")
        R.eq("res EN unit_h kept as column label (R2-S8)", en["clocks_u1_unit_h"], "hr")
        R.eq("res EN ends (R2-S9)", en["clocks_u1_ends"], "Ends at %1\$s")
        R.eq("res ZH ends unchanged (R2-S9)", zh["clocks_u1_ends"], "%1\$s 結束")
        R.eq("res EN too_many (R2-S9)", en["clocks_u1_err_too_many"], "You can run up to 20 timers. Delete one first.")
        R.eq("res ZH too_many (R2-S9)", zh["clocks_u1_err_too_many"], "最多同時使用 20 個計時器，請先刪除一個。")
        R.eq("res EN sound sub sep", en["clocks_u1_sub_sep"], " · ")

        // fix wave 3b (F10): the zh middle dot is spaced " · " like the rest of the app (EN already is)
        val dotBad = zh.filter { (_, v) -> dotSpacingHits(v) > 0 }
        R.check("res ZH every · has one space on each side (${zh.values.sumOf { v -> v.count { it == '\u00B7' } }} dots)", dotBad.isEmpty()) { dotBad.toString() }
        R.eq("res ZH sub_sep (F10)", zh["clocks_u1_sub_sep"], " · ")
        R.eq("res ZH repeat_last (F10)", zh["clocks_u1_repeat_last"], "重複上次 · %1\$s")
        R.eq("res EN repeat_last unchanged (F10)", en["clocks_u1_repeat_last"], "Repeat last · %1\$s")
        R.eq("dot rule catches 重複上次·%1\$s", dotSpacingHits("重複上次·%1\$s"), 1)
        R.eq("dot rule catches a bare ·", dotSpacingHits("·"), 1)
        R.eq("dot rule catches a double space", dotSpacingHits("a  · b"), 1)
        R.eq("dot rule leaves \" · \" alone", dotSpacingHits(" · "), 0)

        // the Timer tab's sound row / sheet title / card menu: not the alarm editor's "Alarm sound" any more (R2-M3)
        val ui = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val alarmWord = Regex("R\\.string\\.edit_sound(?![_A-Za-z0-9])")
        for (rel in listOf("TimerActivity.kt", "timer/TimerCardView.kt", "timer/TimerSheets.kt")) {
            val f = File(ui, rel)
            R.check("drift $rel present", f.isFile)
            if (f.isFile) R.check("drift $rel has no R.string.edit_sound", !alarmWord.containsMatchIn(f.readText()))
        }
        val act = File(ui, "TimerActivity.kt")
        if (act.isFile) {
            val src = act.readText()
            R.check("drift TimerActivity labels the row clocks_u1_timer_sound", src.contains("R.string.clocks_u1_timer_sound"))
            R.check("drift TimerActivity names the default sound (soundLabel)", src.contains("TimerSheets.soundLabel("))
            R.check("drift TimerActivity visible units use clocks_u1_word_h", src.contains("R.string.clocks_u1_word_h"))
        }
    }
}
