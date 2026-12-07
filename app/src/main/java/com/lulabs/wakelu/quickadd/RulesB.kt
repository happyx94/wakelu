package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.quickadd.Rx.L
import com.lulabs.wakelu.quickadd.Rx.R

/* Lane Q rules, pass 2: explicit dates, relative days, weekday names / lists / ranges, day sets (EN + 繁 + 简). */
internal object RulesB {
    private const val CN = Rx.CN
    private val MONTHS = linkedMapOf(
        "january" to 1, "february" to 2, "march" to 3, "april" to 4, "may" to 5, "june" to 6, "july" to 7,
        "august" to 8, "september" to 9, "sept" to 9, "october" to 10, "november" to 11, "december" to 12,
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10,
        "nov" to 11, "dec" to 12,
    )
    private val MON_RX = MONTHS.keys.joinToString("|")
    /** EN weekday words -> index 0 = Monday … 6 = Sunday. Full names first so the alternation prefers them. */
    private val WD = linkedMapOf(
        "monday" to 0, "tuesday" to 1, "wednesday" to 2, "thursday" to 3, "friday" to 4, "saturday" to 5, "sunday" to 6,
        "tues" to 1, "weds" to 2, "thurs" to 3, "thur" to 3, "mon" to 0, "tue" to 1, "wed" to 2, "thu" to 3,
        "fri" to 4, "sat" to 5, "sun" to 6,
    )
    private val WD_RX = WD.keys.joinToString("|")
    private const val DAYC = "[一二三四五六日天]"
    private const val ZWK = "(?:週|星期|禮拜)"
    private const val YR = "(?:,?\\s*(20[0-9]{2})(?![0-9:.]|\\s*(?:a\\.?m|p\\.?m|點|時)))"

    fun bit(i: Int): Int = 1 shl i

    fun cnDay(c: Char): Int = when (c) {
        '一' -> 0; '二' -> 1; '三' -> 2; '四' -> 3; '五' -> 4; '六' -> 5; '日', '天' -> 6; else -> -1
    }

    /** Mask for the weekday range a..b inclusive, wrapping (fri-mon = fri sat sun mon). */
    fun range(a: Int, b: Int): Int {
        var mask = 0
        var i = a
        for (k in 0..6) { mask = mask or bit(i); if (i == b) break; i = (i + 1) % 7 }
        return mask
    }

    private val ISO = Rx.re("(?<![0-9])(20[0-9]{2})[-/.]([0-9]{1,2})[-/.]([0-9]{1,2})(?![0-9])")
    private val US = Rx.re("(?<![0-9/.:])([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{2}|[0-9]{4}))?(?![0-9/])")
    private val ZH_DATE = Rx.re("(?:(20[0-9]{2})\\s*年\\s*)?($CN)\\s*月\\s*($CN)\\s*(?:日|號)?")
    private val EN_MD = Rx.re("$L(?:on\\s+)?(?:the\\s+)?($MON_RX)\\.?\\s*([0-9]{1,2})(?:st|nd|rd|th)?$R(?!\\s*(?:[:.][0-9]|a\\.?m|p\\.?m|點|時|o'?\\s*clock))$YR?")
    private val EN_DM = Rx.re("$L(?:on\\s+)?(?:the\\s+)?([0-9]{1,2})(?:st|nd|rd|th)?\\s*(?:of\\s+)?($MON_RX)\\.?$R$YR?")
    private val REL_EN = listOf(
        Rx.re("$L(?:the\\s+)?day\\s+after\\s+tomorrow$R") to 2,
        Rx.re("$L(?:tomorrow|tmrw|tmr|tomorow|tommorow|tommorrow)$R") to 1,
        Rx.re("$L(?:today|tdy)$R") to 0,
    )
    private val REL_ZH = listOf(Rx.re("大後天") to 3, Rx.re("後天") to 2, Rx.re("明天|明日|明兒") to 1, Rx.re("今天|今日") to 0)
    private val SET_EN = listOf(
        Rx.re("$L(?:every\\s+|on\\s+|each\\s+)?(?:weekdays|weekday|workdays|workday|work\\s+days|business\\s+days)$R") to Days.WEEKDAYS,
        Rx.re("$L(?:every\\s+|on\\s+|each\\s+)?(?:the\\s+)?weekends?$R") to Days.WEEKEND,
        Rx.re("$L(?:every\\s*day|everyday|daily|each\\s+day|all\\s+week)$R") to Days.EVERY_DAY,
    )
    private val SET_ZH = listOf(
        Rx.re("(?:每個?)?(?:平日|工作日|上班日|平常日)") to Days.WEEKDAYS,
        Rx.re("(?:每個?)?(?:週末|(?<!國定|節|休)假日|雙休日)") to Days.WEEKEND,
        Rx.re("每一?天|每日|天天") to Days.EVERY_DAY,
    )
    private val WD_RANGE = Rx.re("$L(every\\s+|from\\s+)?($WD_RX)s?\\s*(?:-|~|to|through|thru|until)\\s*($WD_RX)s?$R")
    private val WD_ONE = Rx.re("$L(every\\s+|each\\s+|next\\s+|this\\s+|on\\s+)?($WD_RX)(s)?$R")
    private val ZH_RANGE = Rx.re("(每個?)?\\s*$ZWK\\s*($DAYC)\\s*(?:到|至|-|~)\\s*$ZWK?\\s*($DAYC)")
    private val ZH_LIST = Rx.re("(每個?|每隔)?\\s*$ZWK\\s*($DAYC(?:\\s*[、,和及]?\\s*$DAYC(?![點時:十]))*)")

    private fun abs(sc: Scan, m: MatchResult, y: Int, mo: Int?, d: Int?) {
        if (mo == null || d == null || mo !in 1..12 || d !in 1..31) { sc.failAt(FailReason.BAD_DATE, m.range.first); return }
        sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.ABS, month = mo, day = d, year = y))
    }

    fun run(sc: Scan) {
        sc.each(ISO) { m -> abs(sc, m, m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()); true }
        sc.each(US) { m ->
            val y = sc.g(m, 3)?.let { if (it.length == 2) 2000 + it.toInt() else it.toInt() } ?: 0
            abs(sc, m, y, m.groupValues[1].toInt(), m.groupValues[2].toInt()); true
        }
        sc.each(ZH_DATE) { m ->
            abs(sc, m, sc.g(m, 1)?.toInt() ?: 0, Norm.num(m.groupValues[2]), Norm.num(m.groupValues[3])); true
        }
        sc.each(EN_MD) { m -> abs(sc, m, sc.g(m, 3)?.toInt() ?: 0, MONTHS[m.groupValues[1]], m.groupValues[2].toInt()); true }
        sc.each(EN_DM) { m -> abs(sc, m, sc.g(m, 3)?.toInt() ?: 0, MONTHS[m.groupValues[2]], m.groupValues[1].toInt()); true }
        for ((re, off) in REL_EN) sc.each(re) { m -> sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.REL, offset = off)); true }
        for ((re, off) in REL_ZH) sc.each(re) { m -> sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.REL, offset = off)); true }
        for ((re, mask) in SET_EN) sc.each(re) { m -> sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.SET, mask = mask)); true }
        sc.each(WD_RANGE) { m ->
            val mask = range(WD[m.groupValues[2]]!!, WD[m.groupValues[3]]!!)
            sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.WD, mask = mask, repeat = true)); true
        }
        sc.each(WD_ONE) { m ->
            val pre = m.groupValues[1].trim()
            val rep = pre == "every" || pre == "each" || m.groups[3] != null
            sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.WD, mask = bit(WD[m.groupValues[2]]!!), repeat = rep)); true
        }
        sc.each(ZH_RANGE) { m ->
            val mask = range(cnDay(m.groupValues[2][0]), cnDay(m.groupValues[3][0]))
            sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.WD, mask = mask, repeat = true)); true
        }
        sc.each(ZH_LIST) { m ->
            var mask = 0
            var n = 0
            for (c in m.groupValues[2]) { val d = cnDay(c); if (d >= 0) { mask = mask or bit(d); n++ } }
            val rep = m.groups[1] != null || n >= 2
            sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.WD, mask = mask, repeat = rep)); true
        }
        for ((re, mask) in SET_ZH) sc.each(re) { m -> sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.SET, mask = mask)); true }
    }
}
