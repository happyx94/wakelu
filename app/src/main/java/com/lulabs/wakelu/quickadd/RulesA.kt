package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.quickadd.Rx.HRU
import com.lulabs.wakelu.quickadd.Rx.L
import com.lulabs.wakelu.quickadd.Rx.MINU
import com.lulabs.wakelu.quickadd.Rx.R

/* Lane Q rules, pass 1: days-off phrases, series (then-every REPEAT, every-N-hours HOURLY), relative ("nap 20"). */
internal object RulesA {
    private const val CN = Rx.CN
    private const val CNT = "(?:[0-9]{1,3}|one|two|three|four|five|six|seven|eight|nine|ten)"
    private const val NUMW = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
    private val MIN_WORDS = mapOf(
        "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty-five" to 45,
        "fifty" to 50, "sixty" to 60, "ninety" to 90,
    )

    private val OFF_T = listOf(
        Rx.re("$L(?:except|excluding|but\\s+not|not|skip|skipping|no|off\\s+on)\\s+(?:on\\s+)?(?:the\\s+)?(?:public\\s+|bank\\s+|national\\s+)?holidays?$R"),
        Rx.re("${L}holidays?\\s+off$R"),
        Rx.re("(?:國定假日|國定假期|休假日|節假日|假日|節日|休息日|假期)(?:不用響|不要響|不響|除外|略過|跳過|停響|不叫)"),
        Rx.re("(?:跳過|略過|除了)(?:國定)?(?:假日|節日|節假日|休假日)(?:以外|之外)?"),
    )
    private val OFF_F = listOf(
        Rx.re("$L(?:even|also|including)\\s+(?:on\\s+)?(?:public\\s+)?holidays?(?:\\s+too)?$R"),
        Rx.re("$L(?:on\\s+)?holidays\\s+too$R"),
        Rx.re("(?:國定假日|休假日|節假日|假日|節日|假期)(?:也要響|也響|照常響|照響|也叫)"),
    )

    /** Repeat patterns the alarm model can't hold (every N days/weeks, monthly…): Fail(BAD_REPEAT) instead of a silent one-off. */
    private val UNSUPPORTED = listOf(
        Rx.re("$L(?:every|each)\\s+(?:other|second|third|[0-9]{1,3}|two|three|four|five|six|seven|eight|nine|ten)\\s+(?:days?|weeks?|months?|years?)$R"),
        Rx.re("$L(?:every|each)\\s+(?:month|year)$R"),
        Rx.re("$L(?:monthly|yearly|annually|biweekly|fortnightly)$R"),
        Rx.re("每隔\\s*一?\\s*(?:天|日|週|星期|禮拜|個月|年)"),
        Rx.re("每隔?\\s*(?:[0-9]{1,3}|[兩二三四五六七八九十]{1,3})\\s*(?:天|日|週|星期|禮拜|個月|年)(?![一二三四五六日天])"),
        Rx.re("每個?月|每年"),
    )

    fun run(sc: Scan) {
        for (re in UNSUPPORTED) sc.each(re) { sc.failAt(FailReason.BAD_REPEAT, it.range.first); true }
        for (re in OFF_T) sc.each(re) { sc.daysOff.add(it.range.first to true); true }
        for (re in OFF_F) sc.each(re) { sc.daysOff.add(it.range.first to false); true }
        repeat(sc)
        hourly(sc)
        relative(sc)
    }

    private val REP_EN = Rx.re(
        "$L(?:(?:and\\s+)?then\\s+|\\+\\s*|and\\s+)?(?:repeat\\s+|ring\\s+|again\\s+)?every\\s+([0-9]{1,4}|$NUMW)\\s*$MINU$R" +
            "[\\s,]*(?:(?:x|\\*)\\s*($CNT)$R|($CNT)\\s*(?:x|more\\s+times?|times?)$R|for\\s+($CNT)\\s*times?$R|(twice|once)$R)",
    )
    private val REP_ZH = Rx.re(
        "(?:(?:之後|然後|接著|再)\\s*)?每隔?\\s*($CN)\\s*分鐘?\\s*(?:響|叫)?\\s*(?:一次)?\\s*[,，、]?\\s*(?:共|再)?\\s*(?:響|叫|重複)?\\s*($CN)\\s*次",
    )

    private fun repeat(sc: Scan) {
        val take = { m: MatchResult, iv: Int?, ct: Int? ->
            if (iv == null || ct == null || iv !in 1..120 || ct !in 1..10) sc.failAt(FailReason.BAD_REPEAT, m.range.first)
            else sc.series.add(SeriesTok(m.range.first, m.range.last + 1, iv, ct, false))
            true
        }
        sc.each(REP_EN) { m ->
            val c = (2..5).firstNotNullOfOrNull { sc.g(m, it) }
            take(m, Norm.anyNum(m.groupValues[1]), c?.let { Norm.anyNum(it) })
        }
        sc.each(REP_ZH) { m -> take(m, Norm.num(m.groupValues[1]), Norm.num(m.groupValues[2])) }
    }

    private val HR_EN = listOf(
        Rx.re("$L(?:ring\\s+)?every\\s+([0-9]{1,2}(?:\\.[0-9]{1,2})?)\\s*$HRU$R") to 1,
        Rx.re("$L(?:ring\\s+)?every\\s+([0-9]{1,2}|$NUMW)\\s+and\\s+a\\s+half\\s+hours?$R") to 2,
        Rx.re("$L(?:ring\\s+)?every\\s+($NUMW)\\s+hours?$R") to 3,
        Rx.re("$L(?:ring\\s+)?every\\s+(?:an?\\s+|one\\s+)?(half\\s+(?:an\\s+)?)?hour$R") to 4,
        Rx.re("${L}hourly$R") to 5,
        Rx.re("$L(?:ring\\s+)?every\\s+other\\s+hour$R") to 6,
        Rx.re("$L(?:ring\\s+)?every\\s+([0-9]{1,4}|$NUMW)\\s*$MINU$R") to 7,
    )
    private val HR_ZH = Rx.re("每隔?\\s*($CN(?:\\.[0-9]{1,2})?)?\\s*個?\\s*(半)?\\s*(?:小時|鐘頭)")
    private val HR_ZH_MIN = Rx.re("每隔?\\s*($CN)\\s*分鐘?")

    private fun hourly(sc: Scan) {
        val take = { m: MatchResult, iv: Int? ->
            if (iv == null || iv < 60 || iv > 720 || iv % 30 != 0) sc.failAt(FailReason.BAD_REPEAT, m.range.first)
            else sc.series.add(SeriesTok(m.range.first, m.range.last + 1, iv, 0, true))
            true
        }
        for ((re, k) in HR_EN) sc.each(re) { m ->
            val g1 = if (m.groups.size > 1) m.groups[1]?.value else null
            val iv = when (k) {
                1 -> Norm.decimalTimes(g1 ?: "", 60)
                2 -> Norm.anyNum(g1 ?: "")?.let { it * 60 + 30 }
                3 -> Norm.anyNum(g1 ?: "")?.let { it * 60 }
                4 -> if (g1 != null) 30 else 60
                5 -> 60
                6 -> 120
                else -> Norm.anyNum(g1 ?: "")
            }
            take(m, iv)
        }
        sc.each(HR_ZH) { m ->
            val n = m.groups[1]?.value
            val half = m.groups[2] != null
            val iv = when {
                n == null -> if (half) 30 else 60
                else -> Norm.decimalTimes(n, 60)?.let { it + if (half) 30 else 0 }
            }
            take(m, iv)
        }
        sc.each(HR_ZH_MIN) { m -> take(m, Norm.num(m.groupValues[1])) }
    }

    private const val AMT = "([0-9]{1,4}(?:\\.[0-9]{1,2})?)\\s*($HRU|$MINU)$R(?:\\s*(?:and\\s+)?([0-9]{1,2})\\s*$MINU$R)?"
    private val NAP_EN = Rx.re("$L(?:power\\s+)?(?:nap|snooze)\\s*(?:for\\s+)?([0-9]{1,4}(?:\\.[0-9]{1,2})?)\\s*(?:($HRU|$MINU)$R(?:\\s*(?:and\\s+)?([0-9]{1,2})\\s*$MINU$R)?)?(?![0-9a-z:.])")
    private val IN_EN = Rx.re("${L}in\\s+(?:about\\s+)?$AMT")
    private val IN_HOUR = Rx.re("${L}in\\s+(?:an?|one)\\s+hour(\\s+and\\s+a\\s+half)?$R")
    private val IN_HALF = Rx.re("${L}in\\s+(?:half\\s+an?|a\\s+half)\\s+hour$R")
    private val IN_WORD_H = Rx.re("${L}in\\s+($NUMW)\\s+hours?$R")
    private val IN_WORD_M = Rx.re("${L}in\\s+(five|ten|fifteen|twenty|thirty|forty-five|forty|fifty|sixty|ninety)\\s+minutes?$R")
    private val BARE_EN = Rx.re("(?<![0-9a-z.:/])$AMT(?:\\s+(?:from\\s+now|later))?")
    private val NAP_ZH = Rx.re("(?:小睡|午睡|打盹|打個盹)\\s*($CN(?:\\.[0-9])?)\\s*(分鐘|分|個?小時|個?鐘頭)?")
    private val HRS_ZH = Rx.re("${Rx.NB}($CN(?:\\.[0-9]{1,2})?)?\\s*個?\\s*(半)?\\s*(?:小時|鐘頭)\\s*(?:($CN)\\s*分鐘?)?\\s*(?:之後|以後|後)")
    private val MIN_ZH = Rx.re("(?<![點時0-9零〇一二兩三四五六七八九十百.])($CN)\\s*分鐘?\\s*(?:之後|以後|後)")

    /** Minutes for an EN amount match (groups: amount, unit, extra minutes) or null. */
    private fun amount(a: String?, unit: String?, extra: String?): Int? {
        if (a == null) return null
        val isHour = unit != null && unit.startsWith("h")
        val base = if (isHour) Norm.decimalTimes(a, 60) else Norm.decimalTimes(a, 1) ?: return null
        val ex = extra?.let { Norm.num(it) } ?: 0
        if (extra != null && !isHour) return null
        return base?.plus(ex)
    }

    private fun addRel(sc: Scan, m: MatchResult, min: Int?, nap: String): Boolean {
        if (min == null || min !in 1..1440) sc.failAt(FailReason.BAD_TIME, m.range.first)
        else sc.rels.add(RelTok(m.range.first, m.range.last + 1, min, nap))
        return true
    }

    private fun relative(sc: Scan) {
        sc.each(NAP_EN) { m -> addRel(sc, m, amount(m.groupValues[1], sc.g(m, 2), sc.g(m, 3)), "Nap") }
        sc.each(IN_EN) { m -> addRel(sc, m, amount(m.groupValues[1], sc.g(m, 2), sc.g(m, 3)), "") }
        sc.each(IN_HOUR) { m -> addRel(sc, m, if (m.groups[1] != null) 90 else 60, "") }
        sc.each(IN_HALF) { m -> addRel(sc, m, 30, "") }
        sc.each(IN_WORD_H) { m -> addRel(sc, m, Norm.anyNum(m.groupValues[1])?.times(60), "") }
        sc.each(IN_WORD_M) { m -> addRel(sc, m, MIN_WORDS[m.groupValues[1]], "") }
        sc.each(NAP_ZH) { m ->
            val n = m.groupValues[1]
            val u = sc.g(m, 2)
            val min = if (u != null && (u.contains("小時") || u.contains("鐘頭"))) Norm.decimalTimes(n, 60) else Norm.num(n)
            addRel(sc, m, min, "小睡")
        }
        sc.each(HRS_ZH) { m ->
            val n = sc.g(m, 1)
            val half = m.groups[2] != null
            if (n == null && !half) return@each false
            val h = if (n == null) 0 else Norm.decimalTimes(n, 60)
            val extra = sc.g(m, 3)?.let { Norm.num(it) } ?: if (sc.g(m, 3) != null) null else 0
            addRel(sc, m, if (h == null || extra == null) null else h + (if (half) 30 else 0) + extra, "")
        }
        sc.each(MIN_ZH) { m -> addRel(sc, m, Norm.num(m.groupValues[1]), "") }
        sc.each(BARE_EN) { m -> addRel(sc, m, amount(m.groupValues[1], sc.g(m, 2), sc.g(m, 3)), "") }
    }
}
