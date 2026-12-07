package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.quickadd.Parse
import com.lulabs.wakelu.quickadd.QuickAddParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/* Round-trip property: random Drafts -> EN / 繁中 text (templates below) -> parse -> the same Draft. */
class RtResult(val n: Int, val failures: Int, val examples: List<String>)

object RoundTrip {
    private val EN_LABELS = listOf("Gym", "Take pills", "Standup", "Yoga class", "Feed Rosy", "Laundry", "Water plants", "Dentist", "Bake bread", "Pick up dry cleaning", "Call the bank", "Run")
    private val ZH_LABELS = listOf("吃藥", "開會", "倒垃圾", "運動", "買菜", "澆花", "吃早餐", "繳費", "寫日記", "复习", "接小孩")
    private val WD_EN = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val WD3 = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val WD_ZH = "一二三四五六日"
    private val MON_EN = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val CN_NUM = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二")
    private val SPECIAL_NOW = listOf(
        "2026-11-01T00:30:00", "2026-11-01T01:30:00", "2026-11-01T23:59:00", "2027-03-14T01:59:00", "2027-03-14T03:00:00",
        "2026-11-08T10:56:00", "2026-11-14T08:00:30", "2026-12-31T23:59:59", "2027-01-01T00:00:00", "2026-11-09T00:00:00",
    )

    class Gen(val draft: Draft, val text: String, val now: Long, val zone: ZoneId, val h24: Boolean)

    fun run(n: Int): RtResult {
        val rnd = Random(20261108)
        var fails = 0
        val ex = ArrayList<String>()
        for (i in 0 until n) {
            val g = gen(rnd)
            val act = try { QuickAddParser.parseStrict(g.text, g.now, g.zone, g.h24) } catch (e: Throwable) { null }
            if (act != Parse.Ok(g.draft)) {
                fails++
                if (ex.size < 40) ex.add("#$i text=\"${g.text}\" zone=${g.zone} now=${Instant.ofEpochMilli(g.now)} h24=${g.h24}\n   want=${g.draft}\n   got =$act")
            }
        }
        return RtResult(n, fails, ex)
    }

    private fun <T> Random.pick(l: List<T>): T = l[nextInt(l.size)]

    /** 12-hour EN / digits time text that is unambiguous on [h24]'s phone. */
    fun enTime(r: Random, h: Int, m: Int, h24: Boolean): String {
        val h12 = if (h % 12 == 0) 12 else h % 12
        val ap = if (h < 12) r.pick(listOf("am", "am", "a.m.", " am")) else r.pick(listOf("pm", "pm", "p.m.", " pm"))
        val v = r.nextInt(4)
        return when {
            v == 0 && (h24 || h < 10 || h >= 13) -> "%02d:%02d".format(h, m)
            v == 1 && m == 0 -> "$h12$ap"
            v == 2 && m == 30 && r.nextBoolean() -> "half past $h12 ${ap.trim()}"
            else -> "$h12:%02d$ap".format(m)
        }
    }

    fun cnHour(r: Random, h: Int): String = if (h <= 12 && r.nextInt(3) == 0) CN_NUM[h] else h.toString()

    /** 繁中 time text, unambiguous on any phone (period word, or 24-hour digits). */
    fun zhTime(r: Random, h: Int, m: Int, h24: Boolean): String {
        if (r.nextInt(4) == 0 && (h24 || h < 10 || h >= 13)) return "%02d:%02d".format(h, m)
        val (p, hh) = when (h) {
            0 -> "凌晨" to 0
            in 1..4 -> "凌晨" to h
            in 5..11 -> r.pick(listOf("早上", "上午")) to h
            12 -> "中午" to 12
            in 13..17 -> "下午" to h - 12
            else -> "晚上" to h - 12
        }
        val mm = when {
            m == 0 -> if (r.nextBoolean()) "" else "整".let { "" }
            m == 30 && r.nextBoolean() -> "半"
            m == 15 && r.nextBoolean() -> "一刻"
            m == 45 && r.nextBoolean() -> "三刻"
            m < 10 -> "0${m}分"
            else -> "${m}分"
        }
        val hs = if (hh == 0) "0" else cnHour(r, hh)
        return "$p$hs${r.pick(listOf("點", "点", "點"))}$mm"
    }

    fun enDays(r: Random, mask: Int): String {
        when (mask) {
            Days.WEEKDAYS -> return r.pick(listOf("weekdays", "every weekday", "mon-fri", "workdays"))
            Days.WEEKEND -> return r.pick(listOf("weekends", "every weekend", "sat sun"))
            Days.EVERY_DAY -> return r.pick(listOf("every day", "daily", "everyday"))
        }
        val idx = (0..6).filter { mask and (1 shl it) != 0 }
        if (idx.size == 1) return r.pick(listOf("every ${WD_EN[idx[0]]}", "${WD_EN[idx[0]]}s", "every ${WD3[idx[0]]}"))
        val contiguous = idx.last() - idx.first() + 1 == idx.size
        if (contiguous && idx.size >= 3 && r.nextBoolean()) return "${WD3[idx.first()]}-${WD3[idx.last()]}"
        val names = idx.map { if (r.nextBoolean()) WD3[it] else WD_EN[it] }
        return when (r.nextInt(3)) {
            0 -> names.joinToString(" ")
            1 -> names.dropLast(1).joinToString(", ") + " & " + names.last()
            else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        }
    }

    fun zhDays(r: Random, mask: Int): String {
        when (mask) {
            Days.WEEKDAYS -> return r.pick(listOf("平日", "週一到週五", "工作日", "周一到周五"))
            Days.WEEKEND -> return r.pick(listOf("週末", "周末", "每個週末"))
            Days.EVERY_DAY -> return r.pick(listOf("每天", "每日"))
        }
        val idx = (0..6).filter { mask and (1 shl it) != 0 }
        val pre = r.pick(listOf("每週", "每周", "每星期", "週"))
        val contiguous = idx.last() - idx.first() + 1 == idx.size
        if (contiguous && idx.size >= 3 && r.nextBoolean()) return "$pre${WD_ZH[idx.first()]}到週${WD_ZH[idx.last()]}"
        val p = if (idx.size == 1 && pre == "週") "每週" else pre
        return p + idx.joinToString("") { WD_ZH[it].toString() }
    }
}
