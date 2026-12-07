package com.lulabs.wakelu.quickadd

/*
 * Lane Q: the scanner and the token types. Rules run regexes over the normalised text; a match is taken only when
 * every char of it is still free, then its span is marked used. What stays free at the end becomes the label.
 */

/** Period words: 早上/上午/morning = AM, 凌晨/半夜 = EARLY, 中午 = NOON, 下午/afternoon = PM, 傍晚/evening = EVENING,
 *  晚上/今晚/tonight/night = NIGHT. [midShift]: "12" under this period means 00:00 of the NEXT day (晚上12點, 半夜12點). */
internal enum class Period(val midShift: Boolean) {
    AM(false), EARLY(false), MIDNIGHT_EARLY(true), NOON(false), PM(false), EVENING(false), NIGHT(true),
}

/** A clock time as written. [marker] 0 = none, 1 = am, 2 = pm. [exact] = unambiguous as written (leading zero, 0,
 *  13–23, noon/midnight words). [shift] = +1 day (the "midnight" word = the midnight that ENDS the named day). */
internal class TimeTok(
    val start: Int, val end: Int, val h: Int, val m: Int,
    val marker: Int = 0, val exact: Boolean = false, val shift: Int = 0,
) {
    var period: PeriodTok? = null
    var leadStart: Int = start
    /** 0 none, 1 = START (from/從/開始), 2 = END (to/until/到/至/-). */
    var role: Int = 0
}

internal class PeriodTok(val start: Int, val end: Int, val p: Period) {
    var attached = false
}

/** Date-ish tokens. ABS = a calendar date; REL = today + [offset] days; WD = weekdays mask ([repeat] = plural/every/每,
 *  or a list/range); SET = weekdays/weekend/every day (always repeating). */
internal class DateTok(
    val start: Int, val end: Int, val kind: Int,
    val month: Int = 0, val day: Int = 0, val year: Int = 0,
    val offset: Int = 0, val mask: Int = 0, val repeat: Boolean = false,
) {
    companion object {
        const val ABS = 0
        const val REL = 1
        const val WD = 2
        const val SET = 3
    }
}

internal class RelTok(val start: Int, val end: Int, val minutes: Int, val napLabel: String)

/** [hourly] = Every-N-hours (HOURLY, interval in minutes); else REPEAT with [count]. */
internal class SeriesTok(val start: Int, val end: Int, val intervalMin: Int, val count: Int, val hourly: Boolean)

internal class Scan(val raw: String) {
    val s: String = Norm.normalize(raw)
    val used = BooleanArray(s.length)
    val times = ArrayList<TimeTok>()
    val periods = ArrayList<PeriodTok>()
    val dates = ArrayList<DateTok>()
    val rels = ArrayList<RelTok>()
    val series = ArrayList<SeriesTok>()
    val daysOff = ArrayList<Pair<Int, Boolean>>()
    /** First extraction failure by position (BAD_TIME / BAD_DATE / BAD_REPEAT). */
    var fail: Parse.Fail? = null

    fun failAt(reason: FailReason, at: Int) {
        val f = fail
        if (f == null || at < f.at) fail = Parse.Fail(reason, at)
    }

    fun free(a: Int, b: Int): Boolean {
        if (a < 0 || b > s.length || a >= b) return false
        for (i in a until b) if (used[i]) return false
        return true
    }

    fun mark(a: Int, b: Int) {
        for (i in maxOf(0, a) until minOf(b, s.length)) used[i] = true
    }

    /** For each match of [re] lying on free chars, call [f]; when it returns true the match is consumed. */
    fun each(re: Regex, f: (MatchResult) -> Boolean) {
        var from = 0
        var guard = 0
        while (from < s.length && guard++ < 1000) {
            val m = re.find(s, from) ?: break
            val r = m.range
            if (r.isEmpty()) { from = r.first + 1; continue }
            if (free(r.first, r.last + 1) && f(m)) {
                mark(r.first, r.last + 1)
                from = r.last + 1
            } else {
                from = r.first + 1
            }
        }
    }

    /** Index of the first non-space char at or after [i] that is used, or s.length; skipping only spaces. */
    fun gapIsBlank(a: Int, b: Int): Boolean {
        for (i in maxOf(0, a) until minOf(b, s.length)) if (s[i] != ' ' && !used[i]) return false
        return true
    }

    /** Lowest start among all tokens except [exceptStart], for CONFLICT positions. */
    fun g(m: MatchResult, i: Int): String? = m.groups[i]?.value
    fun gs(m: MatchResult, i: Int): Int = m.groups[i]?.range?.first ?: m.range.first
}

/** Regex building blocks (normalised text is lowercase ASCII + CJK). */
internal object Rx {
    const val L = "(?<![a-z0-9])"
    const val R = "(?![a-z0-9])"
    /** Chinese numeral or digits. */
    const val CN = "(?:[0-9]{1,4}|[零〇一二兩三四五六七八九十百]{1,4})"
    const val NB = "(?<![0-9零〇一二兩三四五六七八九十百.])"
    const val HOURW = "(?:[0-9]{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"
    const val AMPM = "(a\\.?m\\.?|p\\.?m\\.?)"
    const val MINU = "(?:m|min|mins|minute|minutes)"
    const val HRU = "(?:h|hr|hrs|hour|hours)"
    fun re(p: String) = Regex(p)

    /** 1 = am, 2 = pm, 0 = none. */
    fun marker(s: String?): Int = when {
        s == null -> 0
        s.startsWith("a") -> 1
        s.startsWith("p") -> 2
        else -> 0
    }
}
