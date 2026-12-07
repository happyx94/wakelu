package com.lulabs.wakelu.test.clocks.phrase

import com.lulabs.wakelu.clocks.timer.TimerPhrase
import com.lulabs.wakelu.clocks.timer.TimerPhrase.Result
import kotlin.random.Random

/* Fuzz: token soup from the timer + alarm grammars mixed with random CJK / ASCII / digits / emoji / garbage, lengths
 * 0..~160 chars, half of them starting with a timer word so they get past the gate. Per input: no exception; Ok =
 * whole seconds in 1 s..99:59:59 and a trimmed name ≤ 40 chars without a split surrogate pair; Ask = 2..MAX_CHOICES
 * distinct valid readings sharing one name (1 only when the input has a 3+ digit run: fix1 bare-number rule);
 * looksLikeTimer == (parse != null); parse == parseStrict; deterministic. */
class FzResult(
    val n: Int, val exceptions: Int, val invalid: Int, val gated: Int, val ok: Int, val ask: Int, val fail: Int,
    val examples: List<String>, val samples: List<String>,
)

object Fuzz {
    private val TOK = listOf(
        "timer", "Timer", "timers", "countdown", "count down", "計時", "計時器", "倒數", "倒數計時", "定時", "计时", "倒计时",
        "10", "1", "0", "90", "99", "100", "359999", "360000", "6000", "1.5", "2.25", "1.255", "1/2", "3/4", "1 1/2", "½",
        "1:30", "0:45", "1:30:00", "99:59:59", "1:5", "1:75", ":", "::", "1:", "１０", "１：３０", "0:00",
        "h", "hr", "hrs", "hour", "hours", "m", "min", "mins", "minute", "minutes", "s", "sec", "secs", "second", "seconds",
        "half", "an", "a", "and", "and a half", "quarter", "of", "for", "set", "the", "pasta", "Pizza", "eggs",
        "one", "five", "ten", "twenty", "twenty-five", "ninety", "zero",
        "小時", "個小時", "鐘頭", "分鐘", "分", "秒", "秒鐘", "刻鐘", "半", "個", "兩", "十", "二十五", "一百二十", "九十九", "零", "一",
        "又", "和", "，", "、", "幫我", "一個", "的", "吧", "煮麵", "泡茶",
        "7am", "pm", "noon", "tomorrow", "in", "in 20 min", "nap", "alarm", "every", "at 7", "11/26", "nov 26", "later",
        "7點", "明天", "每", "後", "之後", "小睡", "鬧鐘", "早上", "週一",
        " ", "  ", "　", ",", ".", "-", "+", "?", "!", "/", "😀", "🍝", "👍🏽", "\u0301", "\u200d", "\uFFFF", "\t", "\n", "Ⅻ", "١٢",
    )
    private val WORDS = listOf("timer", "計時", "倒數", "countdown", "定時", "計時器")

    private fun randChar(r: Random): String = when (r.nextInt(6)) {
        0 -> ('a' + r.nextInt(26)).toString()
        1 -> ('0' + r.nextInt(10)).toString()
        2 -> (0x4E00 + r.nextInt(0x9FFF - 0x4E00)).toChar().toString()
        3 -> String(Character.toChars(0x1F300 + r.nextInt(0x2FF)))
        4 -> (0xFF01 + r.nextInt(0x5E)).toChar().toString()
        else -> r.nextInt(0x20, 0x7F).toChar().toString()
    }

    private fun gen(r: Random): String {
        val sb = StringBuilder()
        if (r.nextBoolean()) sb.append(WORDS[r.nextInt(WORDS.size)]).append(if (r.nextBoolean()) " " else "")
        val k = r.nextInt(0, 14)
        for (i in 0 until k) {
            if (r.nextInt(5) == 0) sb.append(randChar(r)) else sb.append(TOK[r.nextInt(TOK.size)])
            if (r.nextInt(3) != 0) sb.append(' ')
        }
        if (r.nextInt(40) == 0) sb.append("x".repeat(r.nextInt(60, 130)))
        return sb.toString()
    }

    private val DIGITS3 = Regex("[0-9０-９]{3}")

    /** null = valid, else what's wrong. [input] = the text (a one-choice Ask needs a 3+ digit run in it). */
    fun check(a: Result?, input: String): String? = when (a) {
        null -> null
        is Result.Ok -> okErr(a)
        is Result.Ask -> when {
            a.choices.isEmpty() || a.choices.size > TimerPhrase.MAX_CHOICES -> "ask size ${a.choices.size}"
            a.choices.size == 1 && !DIGITS3.containsMatchIn(input) -> "ask size 1 without a 3+ digit number"
            a.choices.map { it.lengthMs }.toSet().size != a.choices.size -> "ask duplicate lengths"
            a.choices.map { it.name }.toSet().size != 1 -> "ask names differ"
            else -> a.choices.firstNotNullOfOrNull { okErr(it) }
        }
        is Result.Fail -> null
    }

    private fun okErr(o: Result.Ok): String? {
        if (o.lengthMs % 1000L != 0L) return "not whole seconds"
        if (o.lengthMs < 1000L || o.lengthMs > TimerPhrase.MAX_SEC * 1000L) return "length out of range ${o.lengthMs}"
        if (o.name.length > TimerPhrase.NAME_MAX) return "name > 40"
        if (o.name != o.name.trim()) return "name not trimmed"
        if (o.name.isNotEmpty() && Character.isHighSurrogate(o.name.last())) return "split surrogate"
        return null
    }

    fun run(n: Int): FzResult {
        val r = Random(4049)
        var exc = 0
        var inv = 0
        var gated = 0
        var ok = 0
        var ask = 0
        var fail = 0
        val ex = ArrayList<String>()
        val samples = ArrayList<String>()
        for (i in 0 until n) {
            val s = gen(r)
            try {
                val a = TimerPhrase.parseStrict(s)
                val b = TimerPhrase.parseStrict(s)
                val err = check(a, s) ?: when {
                    a != b -> "not deterministic"
                    TimerPhrase.looksLikeTimer(s) != (a != null) -> "looksLikeTimer mismatch"
                    TimerPhrase.parse(s) != a -> "parse != parseStrict"
                    else -> null
                }
                when (a) {
                    null -> {}
                    is Result.Ok -> { gated++; ok++ }
                    is Result.Ask -> { gated++; ask++ }
                    is Result.Fail -> { gated++; fail++ }
                }
                if (err != null) {
                    inv++
                    if (ex.size < 30) ex.add("invalid ($err): \"$s\" -> ${show(a)}")
                }
                if (a != null && samples.size < 300 && i % 7 == 0) samples.add("\"$s\" -> ${show(a)}")
            } catch (e: Throwable) {
                exc++
                if (ex.size < 30) ex.add("EXCEPTION \"$s\": $e")
            }
        }
        return FzResult(n, exc, inv, gated, ok, ask, fail, ex, samples)
    }
}
