package com.lulabs.wakelu.test.clocks.phrase

import com.lulabs.wakelu.clocks.timer.TimerPhrase
import kotlin.random.Random

/* Round trip: a random length (1 s..99:59:59, random subset of h / m / s) rendered in an EN or 繁中 style with a
 * random name; the expectation comes from h / m / s and the name, never from the parser. Fixed seed. */
class RtRes(val n: Int, val failures: Int, val en: Int, val zh: Int, val colon: Int, val examples: List<String>)

object RoundTrip {
    private val EN_NAMES = listOf("", "", "", "pasta", "Tea", "laundry", "eggs", "Pizza Oven", "🍝", "Bake bread")
    private val ZH_NAMES = listOf("", "", "", "煮麵", "泡茶", "面膜", "洗衣服", "烤蛋糕", "煮飯", "蒸魚")
    private val HU = listOf("h", "hr", "hrs", "hour", "hours")
    private val MU = listOf("m", "min", "mins", "minute", "minutes")
    private val SU = listOf("s", "sec", "secs", "second", "seconds")
    private val ZH_H = listOf("小時", "個小時", "鐘頭", "个小时", "小时")
    private val ZH_M = listOf("分鐘", "分", "分钟")
    private val ZH_S = listOf("秒", "秒鐘", "秒钟")
    private val ONES = listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val CN = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

    private fun <T> Random.pk(l: List<T>): T = l[nextInt(l.size)]

    fun enWord(v: Int, r: Random): String = when {
        v < 20 -> ONES[v]
        v % 10 == 0 -> TENS[v / 10]
        else -> TENS[v / 10] + (if (r.nextBoolean()) "-" else " ") + ONES[v % 10]
    }

    /** 1..99 as a Chinese numeral (2 may be 兩). */
    fun cnNum(v: Int, r: Random): String = when {
        v == 2 && r.nextBoolean() -> "兩"
        v < 10 -> CN[v]
        v == 10 -> "十"
        v < 20 -> "十" + CN[v % 10]
        v % 10 == 0 -> CN[v / 10] + "十"
        else -> CN[v / 10] + "十" + CN[v % 10]
    }

    fun run(n: Int): RtRes {
        val r = Random(20261109)
        var fails = 0
        var en = 0
        var zh = 0
        var colon = 0
        val ex = ArrayList<String>()
        for (i in 0 until n) {
            val mask = r.nextInt(1, 8)
            val h = if (mask and 4 != 0) r.nextInt(1, 100) else 0
            val m = if (mask and 2 != 0) r.nextInt(1, 60) else 0
            val s = if (mask and 1 != 0) r.nextInt(1, 60) else 0
            val kind = r.nextInt(10)
            val text: String
            val name: String
            when {
                kind < 4 -> {
                    en++
                    name = r.pk(EN_NAMES)
                    val words = r.nextInt(4) == 0
                    val parts = ArrayList<String>()
                    for ((v, units) in listOf(h to HU, m to MU, s to SU)) {
                        if (v == 0) continue
                        val num = if (words) enWord(v, r) else v.toString()
                        val u = r.pk(units)
                        parts.add(num + (if (words || u.length > 1 && r.nextBoolean() || r.nextInt(3) == 0) " " else "") + u)
                    }
                    val sb = StringBuilder()
                    for ((k, p) in parts.withIndex()) {
                        if (k > 0) sb.append(if (words) r.pk(listOf(" ", ", ", " and ")) else r.pk(listOf(" ", ", ", " and ", "")))
                        sb.append(p)
                    }
                    val len = sb.toString()
                    val word = r.pk(listOf("timer", "Timer", "countdown", "count down"))
                    text = when (r.nextInt(4)) {
                        0 -> "$word $len" + (if (name.isEmpty()) "" else " $name")
                        1 -> (if (name.isEmpty()) "" else "$name ") + "$word $len"
                        2 -> "$len $word" + (if (name.isEmpty()) "" else " $name")
                        else -> "set a " + (if (name.isEmpty()) "" else "$name ") + "timer for $len"
                    }
                }
                kind < 8 -> {
                    zh++
                    name = r.pk(ZH_NAMES)
                    val cn = r.nextInt(3) == 0
                    val sb = StringBuilder()
                    for ((v, units) in listOf(h to ZH_H, m to ZH_M, s to ZH_S)) {
                        if (v == 0) continue
                        if (sb.isNotEmpty()) sb.append(r.pk(listOf("", " ", "", "又")))
                        sb.append(if (cn) cnNum(v, r) else v.toString())
                        if (r.nextInt(4) == 0) sb.append(' ')
                        sb.append(r.pk(units))
                    }
                    val len = sb.toString()
                    val word = r.pk(listOf("計時", "計時器", "倒數", "倒數計時", "定時", "计时", "倒计时"))
                    val gap = if (r.nextBoolean()) " " else ""
                    text = when (r.nextInt(4)) {
                        0 -> "$name$word$gap$len"
                        1 -> "$word$gap$len" + (if (name.isEmpty()) "" else " $name")
                        2 -> "$len$gap$word" + (if (name.isEmpty()) "" else " $name")
                        else -> "幫我$name$word$gap$len"
                    }
                }
                else -> {
                    colon++
                    name = r.pk(EN_NAMES)
                    val w = r.pk(listOf("timer", "countdown", "計時", "倒數"))
                    text = "$w $h:%02d:%02d".format(m, s) + (if (name.isEmpty()) "" else " $name")
                }
            }
            val want = TimerPhrase.Result.Ok((h * 3600L + m * 60L + s) * 1000L, name)
            val got = try { TimerPhrase.parseStrict(text) } catch (e: Throwable) { null.also { ex.add("EXCEPTION \"$text\": $e") } }
            if (got != want) {
                fails++
                if (ex.size < 40) ex.add("#$i \"$text\"\n   want=${show(want)}\n   got =${show(got)}")
            }
        }
        return RtRes(n, fails, en, zh, colon, ex)
    }
}
