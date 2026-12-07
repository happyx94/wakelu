package com.lulabs.wakelu.quickadd

/* Lane Q: the label = what's left after the recognised tokens, minus filler words, cut from the RAW text. */
internal object Labels {
    const val MAX = 40
    private const val PUNCT = " ,，。.!！?？、;；:：~-+&/|·\"'()（）「」『』[]…"
    private val EN_FILL = listOf(
        "remind me to", "remind me", "set an alarm for", "set an alarm", "set alarm for", "set alarm", "set a alarm",
        "an alarm for", "an alarm", "alarm for", "alarm", "wake me up", "wake me", "please", "starting", "at", "on",
        "for", "from", "to", "until", "till", "then", "and", "every", "each", "the", "of", "in", "me",
    ).sortedByDescending { it.length }
    private val ZH_FILL = listOf("提醒我", "提醒", "鬧鐘", "叫我", "設定", "幫我", "給我", "一個", "開始", "之後", "然後", "的", "在", "和", "跟", "及", "再")
        .sortedByDescending { it.length }
    /** Single chars dropped only when a whole segment is made of them. */
    private const val ZH_LONE = "設到至從每響要請我個的在和跟及再起"

    private fun isW(c: Char) = c in 'a'..'z' || c in '0'..'9'

    /** Strips fillers from both edges of normalised [n]; returns the kept [a, b) range. */
    private fun strip(n: String): IntRange {
        var a = 0
        var b = n.length
        var changed = true
        var guard = 0
        while (changed && a < b && guard++ < 200) {
            changed = false
            while (a < b && n[a] in PUNCT) { a++; changed = true }
            while (b > a && n[b - 1] in PUNCT) { b--; changed = true }
            for (w in EN_FILL) {
                if (b - a >= w.length && n.startsWith(w, a) && (a + w.length == b || !isW(n[a + w.length]))) { a += w.length; changed = true; break }
                if (b - a >= w.length && n.startsWith(w, b - w.length) && (b - w.length == a || !isW(n[b - w.length - 1]))) { b -= w.length; changed = true; break }
            }
            for (w in ZH_FILL) {
                if (b - a >= w.length && n.startsWith(w, a)) { a += w.length; changed = true; break }
                if (b - a >= w.length && n.startsWith(w, b - w.length)) { b -= w.length; changed = true; break }
            }
        }
        if (a < b && (a until b).all { n[it] in ZH_LONE || n[it] in PUNCT }) return 0 until 0
        return a until b
    }

    /** Label from the scanner's free chars; [extraUsed] = a span to treat as used (bare-number probe). */
    fun of(sc: Scan, extraUsed: IntRange? = null): String {
        val parts = ArrayList<String>()
        var i = 0
        val n = sc.s.length
        fun usedAt(k: Int) = sc.used[k] || (extraUsed != null && k in extraUsed)
        while (i < n) {
            if (usedAt(i)) { i++; continue }
            var j = i
            while (j < n && !usedAt(j)) j++
            val r = strip(sc.s.substring(i, j))
            if (!r.isEmpty()) {
                val sb = StringBuilder()
                for (k in i + r.first..i + r.last) sb.append(if (sc.s[k] == ' ' || Character.isWhitespace(sc.raw[k]) || Character.isISOControl(sc.raw[k])) ' ' else sc.raw[k])
                parts.add(sb.toString())
            }
            i = j
        }
        val joined = parts.joinToString(" ").trim().replace(Regex("\\s+"), " ")
        return cut(joined)
    }

    /** Cut to [MAX] chars without splitting a surrogate pair; trims trailing spaces left by the cut. */
    fun cut(s0: String): String {
        // Drop unpaired surrogates (raw input may carry them), then cut without splitting a pair.
        val sb = StringBuilder(s0.length)
        var i = 0
        while (i < s0.length) {
            val c = s0[i]
            if (Character.isHighSurrogate(c) && i + 1 < s0.length && Character.isLowSurrogate(s0[i + 1])) { sb.append(c).append(s0[i + 1]); i += 2; continue }
            if (Character.isISOControl(c)) sb.append(' ') else if (!Character.isSurrogate(c)) sb.append(c)
            i++
        }
        var s = sb.toString().trim().replace(Regex("\\s+"), " ")
        if (s.length > MAX) s = s.substring(0, MAX)
        while (s.isNotEmpty() && Character.isHighSurrogate(s.last())) s = s.dropLast(1)
        return s.trim()
    }
}
