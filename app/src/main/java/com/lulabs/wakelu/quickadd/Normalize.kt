package com.lulabs.wakelu.quickadd

/*
 * Lane Q: text normalisation for the quick-add parser. Every mapping is 1 char -> 1 char, so an index into the
 * normalised string is the same index into the raw text (labels are cut from the raw text, `Fail.at` points at it).
 */
internal object Norm {
    /** Simplified -> Traditional for the handful of chars the grammar uses (matching only; labels keep the raw text). */
    private val S2T: Map<Char, Char> = mapOf(
        '点' to '點', '钟' to '鐘', '周' to '週', '后' to '後', '时' to '時', '个' to '個', '两' to '兩', '礼' to '禮',
        '号' to '號', '闹' to '鬧', '响' to '響', '国' to '國', '过' to '過', '从' to '從', '开' to '開', '头' to '頭',
        '设' to '設', '节' to '節', '这' to '這', '间' to '間', '里' to '裡', '复' to '複', '隔' to '隔', '晚' to '晚',
    )

    fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c0 in raw) {
            var c = c0
            if (c in '\uFF01'..'\uFF5E') c = (c.code - 0xFEE0).toChar()
            c = when (c) {
                '\u3000', '\u00A0', '\t', '\n', '\r', '\u2009', '\u200A', '\u202F' -> ' '
                '\u2013', '\u2014', '\u2010', '\u2011', '\u2212', '\u301C' -> '-'
                '\u2019', '\u2018', '\u00B4', '`' -> '\''
                '\uFF61', '\u3002' -> '。'
                '\u00D7' -> 'x'
                else -> c
            }
            c = S2T[c] ?: c
            if (c in 'A'..'Z') c = c + 32
            sb.append(c)
        }
        return sb.toString()
    }

    private const val CN_DIGITS = "零〇一二兩三四五六七八九"

    /** Value of one CN digit char (0..9) or -1. */
    private fun cnDigit(c: Char): Int = when (c) {
        '零', '〇' -> 0
        '一' -> 1
        '二', '兩' -> 2
        '三' -> 3
        '四' -> 4
        '五' -> 5
        '六' -> 6
        '七' -> 7
        '八' -> 8
        '九' -> 9
        else -> -1
    }

    /**
     * ASCII digits ("07", "45") or Chinese numerals up to 999 ("七", "十二", "四十五", "二十", "兩", "一百二十", "零五").
     * null when it isn't a number we accept (empty, "二五" with no unit, > 4 ASCII digits).
     */
    fun num(str0: String): Int? {
        val str = str0.trim()
        if (str.isEmpty()) return null
        if (str.all { it in '0'..'9' }) return if (str.length <= 4) str.toInt() else null
        var s = str
        // "零5" / "零五": a leading zero placeholder before a digit (minutes "7點零5分").
        while (s.length > 1 && (s[0] == '零' || s[0] == '〇')) s = s.substring(1)
        if (s.all { it in '0'..'9' }) return if (s.length <= 4) s.toInt() else null
        var total = 0
        var cur = -1
        var lastUnit = 1000
        for (c in s) {
            val d = cnDigit(c)
            if (d >= 0) {
                if (cur >= 0) return null
                cur = d
                continue
            }
            val unit = when (c) { '十' -> 10; '百' -> 100; else -> return null }
            if (unit >= lastUnit) return null
            total += (if (cur < 0) 1 else cur) * unit
            cur = -1
            lastUnit = unit
        }
        if (cur >= 0) total += cur
        return total
    }

    fun isCnNumChar(c: Char): Boolean = c in CN_DIGITS || c == '十' || c == '百'

    /** EN number words used for hours ("seven am", "half past six") and counts ("three times"). */
    val EN_NUM: Map<String, Int> = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "once" to 1, "twice" to 2,
    )

    /** Digits, EN number word, or CN numeral. */
    fun anyNum(s: String): Int? = EN_NUM[s.trim()] ?: num(s)

    /** "1.5" -> 90 (minutes for hour units), "2" -> 120; null when not a clean decimal. [mul] = 60 for hours. */
    fun decimalTimes(s: String, mul: Int): Int? {
        val t = s.trim()
        val dot = t.indexOf('.')
        if (dot < 0) return anyNum(t)?.let { if (it > 100000) null else it * mul }
        val a = t.substring(0, dot)
        val b = t.substring(dot + 1)
        if (a.isEmpty() || b.isEmpty() || a.length > 3 || b.length > 2 || !(a + b).all { it in '0'..'9' }) return null
        val frac = b.toInt() * mul / (if (b.length == 1) 10 else 100)
        val rem = b.toInt() * mul % (if (b.length == 1) 10 else 100)
        if (rem != 0) return null
        return a.toInt() * mul + frac
    }
}
