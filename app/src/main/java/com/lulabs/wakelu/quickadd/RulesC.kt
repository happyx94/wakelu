package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.quickadd.Rx.AMPM
import com.lulabs.wakelu.quickadd.Rx.HOURW
import com.lulabs.wakelu.quickadd.Rx.L
import com.lulabs.wakelu.quickadd.Rx.R

/* Lane Q rules, pass 3: period words (早上/下午/tonight…), clock times (EN + 中), stray am/pm, links (period -> time,
 * from/to roles for every-N-hours). */
internal object RulesC {
    private const val CN = Rx.CN
    private const val NT = "(?<![0-9a-z.:/])"

    private val P_DATE = listOf(
        Rx.re("今早") to (0 to Period.AM), Rx.re("今晚") to (0 to Period.NIGHT),
        Rx.re("明早") to (1 to Period.AM), Rx.re("明晚") to (1 to Period.NIGHT),
        Rx.re("${L}tonight$R") to (0 to Period.NIGHT), Rx.re("${L}this\\s+morning$R") to (0 to Period.AM),
        Rx.re("${L}this\\s+afternoon$R") to (0 to Period.PM), Rx.re("${L}this\\s+evening$R") to (0 to Period.EVENING),
    )
    private val P_ONLY = listOf(
        Rx.re("凌晨") to Period.EARLY, Rx.re("半夜|深夜") to Period.MIDNIGHT_EARLY,
        Rx.re("清晨|早上|早晨|上午") to Period.AM, Rx.re("中午") to Period.NOON, Rx.re("下午|午後") to Period.PM,
        Rx.re("傍晚|黃昏") to Period.EVENING, Rx.re("晚上|夜裡|夜晚|晚間") to Period.NIGHT,
        Rx.re("$L(?:in\\s+the\\s+)?morning$R") to Period.AM, Rx.re("$L(?:in\\s+the\\s+)?afternoon$R") to Period.PM,
        Rx.re("$L(?:in\\s+the\\s+)?evening$R") to Period.EVENING, Rx.re("$L(?:at\\s+)?night$R") to Period.NIGHT,
    )

    private val T_COLON = Rx.re("$NT([0-9]{1,2})[:.]([0-9]{2})(?![0-9])(?:\\s*$AMPM$R)?")
    private val T_PAST = Rx.re("$L(half|quarter|[0-9]{1,2}|five|ten|twenty|twenty-five)\\s+(?:minutes?\\s+)?(past|after|to|before)\\s+($HOURW|noon|midnight)(?:\\s*$AMPM$R|$R)")
    private val T_OCLOCK = Rx.re("$NT($HOURW)\\s*o'?\\s*clock$R(?:\\s*$AMPM$R)?")
    private val T_AMPM = Rx.re("$NT($HOURW)\\s*$AMPM$R")
    private val T_DIG = Rx.re("$NT([0-9]{3,4})(?![0-9:./年月點時])(?:\\s*$AMPM)?$R")
    private val T_NOON = Rx.re("$L(?:12\\s*)?(noon|midday)$R")
    private val T_MID = Rx.re("$L(?:12\\s*)?midnight$R")
    private val T_ZH = Rx.re(
        "($CN)\\s*(?:點|時)鐘?(?:\\s*(半)|\\s*(一刻)|\\s*(三刻)|\\s*(零?$CN)\\s*分鐘?|(零?$CN)(?![0-9]|\\s*(?:分|點|時|小|個|號|日|月|次)))?",
    )
    private val T_AT = Rx.re("$L(?:at|@)\\s*([0-9]{1,2})(?![0-9:.a-z]|\\s*(?:點|時|分))")
    private val T_FROM = Rx.re("$L(?:from|to|until|till|starting\\s+at)\\s+([0-9]{1,2})(?![0-9:.a-z]|\\s*(?:點|時|分|-|~))")
    private val STRAY = Rx.re("(?<![a-z0-9])$AMPM$R")

    fun run(sc: Scan) {
        for ((re, v) in P_DATE) sc.each(re) { m ->
            sc.dates.add(DateTok(m.range.first, m.range.last + 1, DateTok.REL, offset = v.first))
            sc.periods.add(PeriodTok(m.range.first, m.range.last + 1, v.second)); true
        }
        for ((re, p) in P_ONLY) sc.each(re) { m -> sc.periods.add(PeriodTok(m.range.first, m.range.last + 1, p)); true }
        sc.each(T_COLON) { m -> add(sc, m, m.groupValues[1], m.groupValues[2].toInt(), sc.g(m, 3)) }
        sc.each(T_PAST) { m -> past(sc, m) }
        sc.each(T_OCLOCK) { m -> add(sc, m, m.groupValues[1], 0, sc.g(m, 2)) }
        sc.each(T_AMPM) { m -> add(sc, m, m.groupValues[1], 0, m.groupValues[2]) }
        sc.each(T_DIG) { m ->
            val d = m.groupValues[1]
            add(sc, m, d.substring(0, d.length - 2), d.substring(d.length - 2).toInt(), sc.g(m, 2))
        }
        sc.each(T_NOON) { m -> sc.times.add(TimeTok(m.range.first, m.range.last + 1, 12, 0, exact = true)); true }
        sc.each(T_MID) { m -> sc.times.add(TimeTok(m.range.first, m.range.last + 1, 0, 0, exact = true, shift = 1)); true }
        sc.each(T_ZH) { m -> zh(sc, m) }
        sc.each(T_AT) { m -> add(sc, m, m.groupValues[1], 0, null) }
        // "from 10 to 7": the number is the time; the connector stays free so Links can read the from/to role.
        sc.each(T_FROM) { m ->
            val g = m.groups[1]!!
            if (sc.free(g.range.first, g.range.last + 1)) {
                val h = g.value.toInt()
                if (h > 23) sc.failAt(FailReason.BAD_TIME, g.range.first)
                else sc.times.add(TimeTok(g.range.first, g.range.last + 1, h, 0, exact = (g.value.length == 2 && g.value[0] == '0') || h == 0 || h >= 13))
                sc.mark(g.range.first, g.range.last + 1)
            }
            false
        }
        sc.each(STRAY) { m -> sc.periods.add(PeriodTok(m.range.first, m.range.last + 1, if (Rx.marker(m.groupValues[1]) == 1) Period.AM else Period.PM)); true }
    }

    /** Adds a time from an hour string (digits or EN word); validates ranges (BAD_TIME at the token). */
    fun add(sc: Scan, m: MatchResult, hs: String, min: Int, amPm: String?): Boolean {
        val h = Norm.anyNum(hs)
        val mk = Rx.marker(amPm)
        val st = m.range.first
        if (h == null || h > 23 || min > 59 || (mk != 0 && (h == 0 || h > 12))) { sc.failAt(FailReason.BAD_TIME, st); return true }
        val lead0 = hs.length == 2 && hs[0] == '0'
        sc.times.add(TimeTok(st, m.range.last + 1, h, min, marker = mk, exact = mk == 0 && (lead0 || h == 0 || h >= 13)))
        return true
    }

    private fun past(sc: Scan, m: MatchResult): Boolean {
        val a = m.groupValues[1]
        if (a[0] in '0'..'9') { // "from 10 to 7" is a range, not 6:50
            var i = m.range.first
            while (i > 0 && sc.s[i - 1] == ' ') i--
            if (i >= 4 && sc.s.regionMatches(i - 4, "from", 0, 4)) return false
        }
        val mins = when (a) { "half" -> 30; "quarter" -> 15; "five" -> 5; "ten" -> 10; "twenty" -> 20; "twenty-five" -> 25; else -> a.toInt() }
        if (mins !in 1..59) { sc.failAt(FailReason.BAD_TIME, m.range.first); return true }
        val toward = m.groupValues[2] == "to" || m.groupValues[2] == "before"
        val tgt = m.groupValues[3]
        val mk = Rx.marker(sc.g(m, 4))
        val st = m.range.first
        val en = m.range.last + 1
        if (tgt == "noon" || tgt == "midnight") {
            if (mk != 0) { sc.failAt(FailReason.CONFLICT, sc.gs(m, 4)); return true }
            val base = if (tgt == "noon") 12 * 60 else 24 * 60
            val t = if (toward) base - mins else base + mins
            sc.times.add(TimeTok(st, en, (t / 60) % 24, t % 60, exact = true, shift = if (tgt == "midnight" && toward) 0 else if (tgt == "midnight") 1 else 0))
            return true
        }
        val h0 = Norm.anyNum(tgt)
        if (h0 == null || h0 > 23 || (mk != 0 && (h0 == 0 || h0 > 12))) { sc.failAt(FailReason.BAD_TIME, st); return true }
        if (!toward) {
            sc.times.add(TimeTok(st, en, h0, mins, marker = mk, exact = mk == 0 && (h0 == 0 || h0 >= 13)))
        } else if (mk != 0 || h0 == 0 || h0 >= 13) {
            // Fully specified: "quarter to 7 pm" = 18:45, "quarter to 0" = 23:45.
            val hh = if (mk == 0) h0 else if (mk == 1) h0 % 12 else h0 % 12 + 12
            val t = ((hh * 60 - mins) % 1440 + 1440) % 1440
            sc.times.add(TimeTok(st, en, t / 60, t % 60, exact = true))
        } else {
            // Bare dial hour: "quarter to 7" = 6:45 (AM/PM still open); "quarter to 1" = 12:45 (noon/midnight question).
            val h = if (h0 == 1) 12 else h0 - 1
            sc.times.add(TimeTok(st, en, h, 60 - mins))
        }
        return true
    }

    private fun zh(sc: Scan, m: MatchResult): Boolean {
        val st0 = m.range.first
        // A free numeral right before means we matched the tail of a longer number; a USED one (週三|三點) is fine.
        if (st0 > 0 && !sc.used[st0 - 1] && (sc.s[st0 - 1] in '0'..'9' || Norm.isCnNumChar(sc.s[st0 - 1]) || sc.s[st0 - 1] == '.')) return false
        val hs = m.groupValues[1]
        val h = Norm.num(hs)
        val min = when {
            m.groups[2] != null -> 30
            m.groups[3] != null -> 15
            m.groups[4] != null -> 45
            m.groups[5] != null -> Norm.num(m.groupValues[5])
            m.groups[6] != null -> Norm.num(m.groupValues[6])
            else -> 0
        }
        val st = m.range.first
        if (h == null || h > 23 || min == null || min > 59) { sc.failAt(FailReason.BAD_TIME, st); return true }
        val lead0 = hs.length == 2 && hs[0] == '0'
        sc.times.add(TimeTok(st, m.range.last + 1, h, min, exact = lead0 || h == 0 || h >= 13))
        return true
    }
}
