package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.quickadd.AskKind
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.quickadd.Parse
import com.lulabs.wakelu.quickadd.QuickAddParser
import java.time.LocalDateTime
import kotlin.random.Random

/* Fuzz: token soup from the grammar + random unicode/emoji/garbage, lengths 0..200 -> no exception, valid output. */
class FzResult(val n: Int, val exceptions: Int, val invalid: Int, val examples: List<String>)

object Fuzz {
    private val TOK = listOf(
        "6:45", "06:45", "6.45", "645", "0645", "7am", "7 am", "6:45pm", "p.m.", "a.m.", "pm", "am", "18:45", "noon", "midnight",
        "half past", "quarter to", "o'clock", "12", "7", "0", "23", "24", "25:00", "13pm", "7:61", "99", "1440", "1441", "0:00",
        "today", "tomorrow", "day after tomorrow", "tonight", "morning", "evening", "night", "next", "every", "each", "mon",
        "monday", "mondays", "fri", "sat", "sun", "weekdays", "weekends", "daily", "every day", "mon-fri", "thu", "-", "~", "to",
        "until", "from", "then", "x3", "times", "3", "10", "min", "minutes", "hours", "h", "hourly", "every 3 hours", "every 90 minutes",
        "every 5 min", "nap", "nap 20", "in", "in 20 min", "in 1.5 hours", "1.5", "nov", "26", "nov 26", "feb 30", "11/26", "13/40",
        "2026-11-26", "2025-01-01", "at", "on", "for", "remind me to", "alarm", "except holidays", "even on holidays", "gym",
        "7點", "7点", "七點", "十二點", "兩點", "半", "一刻", "三刻", "分", "分鐘", "分钟", "後", "后", "小時", "小时", "個", "每", "週", "周",
        "星期", "禮拜", "一", "二", "三", "四", "五", "六", "日", "天", "到", "至", "從", "開始", "凌晨", "半夜", "早上", "上午", "中午",
        "下午", "傍晚", "晚上", "今晚", "明早", "明晚", "今天", "明天", "後天", "週末", "平日", "工作日", "每天", "假日", "假日不響",
        "國定假日除外", "假日也響", "提醒我", "吃藥", "鬧鐘", "次", "之後", "月", "號", "年", "小睡", "午睡", "７：３０", "　", "，", "。",
        "、", "!", "?", ":", ".", "/", "+", "&", ",", " ", "  ", "😀", "👍🏽", "\u0301", "\u200d", "\uFFFF", "\t", "\n", "Ⅻ", "١٢",
    )
    private val NOWS = listOf("2026-11-01T01:30:00", "2026-11-08T10:56:00", "2027-03-14T02:30:00", "2026-12-31T23:59:59", "2027-01-01T00:00:00")

    private fun randChar(r: Random): String = when (r.nextInt(6)) {
        0 -> (0x20 + r.nextInt(0x5F)).toChar().toString()
        1 -> (0x4E00 + r.nextInt(0x5200)).toChar().toString()
        2 -> String(Character.toChars(0x1F300 + r.nextInt(0x300)))
        3 -> (0xFF01 + r.nextInt(0x5E)).toChar().toString()
        4 -> r.nextInt(0x10000).toChar().toString() // may be a lone surrogate
        else -> "0123456789:.點点時分半".let { it[r.nextInt(it.length)].toString() }
    }

    fun valid(d: Draft): String? {
        if (d.hour !in 0..23 || d.minute !in 0..59) return "time"
        if (d.days !in 0..127) return "days"
        if (d.label.length > 40) return "label length"
        if (d.label.isNotEmpty() && Character.isHighSurrogate(d.label.last())) return "label split surrogate"
        for (i in d.label.indices) {
            val c = d.label[i]
            if (Character.isHighSurrogate(c) && (i + 1 >= d.label.length || !Character.isLowSurrogate(d.label[i + 1]))) return "label unpaired surrogate"
            if (Character.isLowSurrogate(c) && (i == 0 || !Character.isHighSurrogate(d.label[i - 1]))) return "label unpaired surrogate"
            if (Character.isISOControl(c)) return "label control char"
        }
        if (d.label != d.label.trim()) return "label not trimmed"
        if (d.days != 0 && d.date != null) return "days+date"
        if (d.relativeMin !in 0..1440) return "relativeMin"
        if (d.relativeMin > 0 && d.date == null) return "relative without date"
        val s: Series? = d.series
        if (s != null) {
            if (s.style == Series.REPEAT && (s.intervalMin !in 1..120 || s.count !in 1..10)) return "repeat range"
            if (s.style == Series.HOURLY && (s.intervalMin !in 60..720 || s.intervalMin % 30 != 0 || s.count !in 1..23)) return "hourly range"
            if (s.intervalMin * s.count >= 1440) return "series span"
        }
        return null
    }

    fun run(n: Int): FzResult {
        val r = Random(424242)
        var exc = 0
        var bad = 0
        val ex = ArrayList<String>()
        for (i in 0 until n) {
            val len = r.nextInt(0, 201)
            val sb = StringBuilder()
            while (sb.length < len) {
                if (r.nextInt(4) == 0) sb.append(randChar(r)) else sb.append(TOK[r.nextInt(TOK.size)])
                if (r.nextInt(3) == 0) sb.append(' ')
            }
            val text = if (r.nextInt(10) == 0) sb.toString() else sb.toString().take(len)
            val zone = if (r.nextBoolean()) LA else TPE
            val now = LocalDateTime.parse(NOWS[r.nextInt(NOWS.size)]).atZone(zone).toInstant().toEpochMilli() + r.nextLong(0, 86_400_000L)
            val h24 = r.nextBoolean()
            val p = try { QuickAddParser.parseStrict(text, now, zone, h24) } catch (e: Throwable) {
                exc++
                if (ex.size < 30) ex.add("EXC #$i \"$text\": $e @ ${e.stackTrace.take(4).joinToString(" < ")}")
                continue
            }
            val why: String? = when (p) {
                is Parse.Ok -> valid(p.draft)
                is Parse.Ask -> when {
                    p.kind == AskKind.PAST && p.choices.isEmpty() -> "ask PAST empty"
                    p.kind != AskKind.PAST && p.choices.size < 2 -> "ask <2 choices"
                    p.choices.distinct().size != p.choices.size -> "ask dup choices"
                    else -> p.choices.firstNotNullOfOrNull { valid(it) }
                }
                is Parse.Fail -> if (text.length > 120 && p.reason != com.lulabs.wakelu.quickadd.FailReason.TOO_LONG) "long not TOO_LONG" else if (p.at < -1 || p.at > text.length) "fail.at" else null
            }
            if (p !is Parse.Fail && text.length > 120) { bad++; if (ex.size < 30) ex.add("INVALID #$i long text parsed: \"$text\""); continue }
            if (why != null) { bad++; if (ex.size < 30) ex.add("INVALID #$i ($why) \"$text\" -> $p") }
        }
        return FzResult(n, exc, bad, ex)
    }
}
