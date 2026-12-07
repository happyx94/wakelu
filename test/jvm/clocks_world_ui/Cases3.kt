package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.ListMath
import com.lulabs.wakelu.clocks.ui.world.WorldListState
import com.lulabs.wakelu.clocks.ui.world.WorldText

/*
 * Fix wave 1, R2-S11: saved city keys this phone can't resolve get a quiet footer (never vanish silently), and a
 * failed city index is its own state (never "No cities yet" over a saved list). Plus the R2-M1 rule as a resource
 * check: zh text uses full-width ，：（）； next to Chinese or a placeholder.
 */
object HiddenCases {
    private val known = setOf("tz:Asia/Tokyo", "c:san-diego", "tz:Europe/London")
    private val resolves: (String) -> Boolean = { it in known }

    fun run() {
        // split keeps stored order, drops a duplicate's second slot, never loses a key
        val keys = listOf("tz:Asia/Tokyo", "c:new-city-2027", "c:san-diego", "c:other-new", "tz:Asia/Tokyo")
        val (shown, hidden) = ListMath.split(keys, resolves)
        T.eq("hidden split shown keeps order", shown, listOf("tz:Asia/Tokyo", "c:san-diego"))
        T.eq("hidden split hidden keeps order", hidden, listOf("c:new-city-2027", "c:other-new"))
        T.eq("hidden split covers every distinct key", (shown + hidden).toSet(), keys.toSet())
        T.eq("hidden split all known", ListMath.split(listOf("c:san-diego"), resolves), Pair(listOf("c:san-diego"), emptyList<String>()))
        T.eq("hidden split none known", ListMath.split(listOf("c:x", "c:y"), resolves), Pair(emptyList<String>(), listOf("c:x", "c:y")))
        T.eq("hidden split empty", ListMath.split(emptyList(), resolves), Pair(emptyList<String>(), emptyList<String>()))

        // which state the list area shows
        T.eq("state failed wins over everything", ListMath.state(indexReady = false, indexFailed = true, shown = 0, hidden = 3), WorldListState.FAILED)
        T.eq("state failed even with rows cached", ListMath.state(true, true, 2, 0), WorldListState.FAILED)
        T.eq("state loading", ListMath.state(false, false, 0, 0), WorldListState.LOADING)
        T.eq("state list", ListMath.state(true, false, 2, 0), WorldListState.LIST)
        T.eq("state list with hidden", ListMath.state(true, false, 2, 1), WorldListState.LIST)
        T.eq("state only hidden is not empty", ListMath.state(true, false, 0, 2), WorldListState.HIDDEN_ONLY)
        T.eq("state empty only when nothing stored", ListMath.state(true, false, 0, 0), WorldListState.EMPTY)
        // the review's bug: a saved list whose keys all fail to resolve must never show "No cities yet"
        for (h in 1..30) T.check("state never EMPTY with $h saved hidden", ListMath.state(true, false, 0, h) != WorldListState.EMPTY)
        // a failed index never looks like "no cities"
        for (n in 0..3) T.check("state failed index never EMPTY ($n saved)", ListMath.state(false, true, 0, n) != WorldListState.EMPTY)

        // footer visibility
        T.eq("footer with hidden over list", ListMath.showHiddenFooter(WorldListState.LIST, 1, false), true)
        T.eq("footer with only hidden", ListMath.showHiddenFooter(WorldListState.HIDDEN_ONLY, 2, false), true)
        T.eq("footer not in select mode", ListMath.showHiddenFooter(WorldListState.LIST, 1, true), false)
        T.eq("footer not without hidden", ListMath.showHiddenFooter(WorldListState.LIST, 0, false), false)
        T.eq("footer not while loading", ListMath.showHiddenFooter(WorldListState.LOADING, 2, false), false)
        T.eq("footer not over the index error", ListMath.showHiddenFooter(WorldListState.FAILED, 2, false), false)

        // footer text, EN + zh
        T.eq("footer EN one", WorldText.hiddenFooter(R.EN, 1), "1 city can't be shown on this phone")
        T.eq("footer EN other", WorldText.hiddenFooter(R.EN, 3), "3 cities can't be shown on this phone")
        T.eq("footer ZH one", WorldText.hiddenFooter(R.ZH, 1), "有 1 個城市無法在這支手機上顯示")
        T.eq("footer ZH other", WorldText.hiddenFooter(R.ZH, 12), "有 12 個城市無法在這支手機上顯示")
        T.eq("footer none at 0", WorldText.hiddenFooter(R.EN, 0), null)

        // the strings the footer / error state use exist in both languages
        for (k in listOf("hidden_remove_a11y", "removed_hidden_one", "load_failed", "retry", "remove", "removed_n")) {
            T.check("res S11 string $k EN + ZH", R.en.containsKey(R.PREFIX + k) && R.zh.containsKey(R.PREFIX + k))
        }
        T.eq("res EN load_failed", R.en[R.PREFIX + "load_failed"], "Couldn't load cities. Try again.")
        T.eq("res ZH load_failed", R.zh[R.PREFIX + "load_failed"], "無法載入城市，請再試一次。")
        T.eq("res ZH moved_to uses 位 (R2-N2)", R.zh[R.PREFIX + "moved_to"], "%1\$s已移到第 %2\$d 位")
        T.eq("res ZH home_first clause break (R2-M1)", R.zh[R.PREFIX + "home_first"], "%1\$s起：%2\$s")

        // R2-M1 as a rule over every zh string: no ASCII , ; ( ) in Chinese text, no ASCII : next to Chinese
        val bad = R.zh.filter { (_, v) -> asciiPunctHits(v) > 0 }
        T.check("res ZH uses full-width punctuation (${R.zh.size} strings)", bad.isEmpty()) { bad.toString() }
        // and the rule itself catches the pre-fix forms
        T.eq("punct rule catches %1\$s,%2\$s", asciiPunctHits("%1\$s,%2\$s"), 1)
        T.eq("punct rule catches 本地時間:", asciiPunctHits("%1\$s本地時間:%3\$s %2\$s"), 1)
        T.eq("punct rule catches (本地時間)", asciiPunctHits("%2\$s(本地時間)"), 2)
        T.eq("punct rule leaves 99:59 alone", asciiPunctHits("還剩 99:59"), 0)
        T.eq("punct rule leaves full-width alone", asciiPunctHits("時區（如 Asia/Tokyo）或時差（如 UTC+9）。"), 0)
    }

    private val PH_END = Regex("%\\d+\\$[sd]$")
    private val PH_START = Regex("^%\\d+\\$[sd]")

    private fun isCjk(c: Char): Boolean {
        val o = c.code
        return o in 0x3400..0x9FFF || o in 0x3000..0x303F || o in 0xFF00..0xFFEF || o in 0x2E80..0x2FDF
    }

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
}
