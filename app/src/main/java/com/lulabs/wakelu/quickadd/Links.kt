package com.lulabs.wakelu.quickadd

/* Lane Q: links after extraction — period words to their time, from/to roles (every N hours), connector words. */
internal object Links {
    private val START_W = listOf("starting at", "starting from", "starting", "start at", "beginning at", "from", "從", "自", "由")
    private val END_W = listOf("until", "till", "til", "through", "thru", "to", "-", "~", "直到", "到", "至")
    private val AFTER_START = listOf("開始", "起")

    /** True when [w] ends at index [end] (exclusive) on free chars and (for ASCII words) starts at a word edge. */
    private fun endsWith(sc: Scan, end: Int, w: String): Boolean {
        val a = end - w.length
        if (a < 0 || !sc.free(a, end) || sc.s.regionMatches(a, w, 0, w.length).not()) return false
        if (w[0] in 'a'..'z' && a > 0 && (sc.s[a - 1] in 'a'..'z' || sc.s[a - 1] in '0'..'9')) return false
        return true
    }

    private fun startsWithAt(sc: Scan, st: Int, w: String): Boolean {
        val b = st + w.length
        return b <= sc.s.length && sc.free(st, b) && sc.s.regionMatches(st, w, 0, w.length)
    }

    fun run(sc: Scan) {
        sc.times.sortBy { it.start }
        sc.periods.sortBy { it.start }
        for (p in sc.periods) {
            val zh = p.p.let { sc.s[p.start] !in 'a'..'z' }
            val next = sc.times.firstOrNull { it.start >= p.end }
            val prev = sc.times.lastOrNull { it.end <= p.start }
            val okNext = next != null && next.period == null && sc.gapIsBlank(p.end, next.start) && noTimeBetween(sc, p.end, next.start)
            val okPrev = prev != null && prev.period == null && sc.gapIsBlank(prev.end, p.start) && noTimeBetween(sc, prev.end, p.start)
            val t = if (zh) (if (okNext) next else if (okPrev) prev else null) else (if (okPrev) prev else if (okNext) next else null)
            if (t != null) {
                t.period = p
                p.attached = true
                if (p.start < t.leadStart) t.leadStart = p.start
            }
        }
        for (t in sc.times) {
            var i = t.leadStart
            while (i > 0 && sc.s[i - 1] == ' ' && !sc.used[i - 1]) i--
            val sw = START_W.firstOrNull { endsWith(sc, i, it) }
            val ew = if (sw == null) END_W.firstOrNull { endsWith(sc, i, it) } else null
            when {
                sw != null -> { t.role = 1; sc.mark(i - sw.length, i) }
                ew != null -> { t.role = 2; sc.mark(i - ew.length, i) }
            }
            var j = t.end
            while (j < sc.s.length && sc.s[j] == ' ' && !sc.used[j]) j++
            val aw = AFTER_START.firstOrNull { startsWithAt(sc, j, it) }
            if (aw != null && t.role == 0) { t.role = 1; sc.mark(j, j + aw.length) }
        }
    }

    private fun noTimeBetween(sc: Scan, a: Int, b: Int): Boolean = sc.times.none { it.start >= a && it.end <= b }
}
