package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.quickadd.Draft
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

/* Round-trip generator: one random Draft + its rendering (EN or 繁中). */
private fun <T> Random.pk(l: List<T>): T = l[nextInt(l.size)]

private val EN_LABELS = listOf("Gym", "Take pills", "Standup", "Yoga class", "Feed Rosy", "Laundry", "Water plants", "Dentist", "Bake bread", "Pick up dry cleaning", "Call the bank", "Run")
private val ZH_LABELS = listOf("吃藥", "開會", "倒垃圾", "運動", "買菜", "澆花", "吃早餐", "繳費", "寫日記", "复习", "接小孩")
private val SPECIAL = listOf(
    "2026-11-01T00:30:00", "2026-11-01T01:30:00", "2026-11-01T23:59:00", "2027-03-14T01:59:00", "2027-03-14T03:00:00",
    "2026-11-08T10:56:00", "2026-11-14T08:00:30", "2026-12-31T23:59:59", "2027-01-01T00:00:00", "2026-11-09T00:00:00",
)
private val WD_EN = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
private val WD3 = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
private val MON3 = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** Joins parts; ZH may drop the space unless an ASCII letter/digit would touch another. */
private fun join(r: Random, parts: List<String>, zh: Boolean): String {
    val sb = StringBuilder()
    for (p in parts) {
        if (sb.isNotEmpty()) {
            val a = sb.last()
            val b = p.first()
            val asciiTouch = a.isLetterOrDigit() && a.code < 128 || b.isLetterOrDigit() && b.code < 128
            if (!zh || asciiTouch || r.nextBoolean()) sb.append(' ')
        }
        sb.append(p)
    }
    return sb.toString()
}

private fun hoursText(iv: Int, zh: Boolean, r: Random): String = when {
    iv % 60 == 0 -> (iv / 60).toString()
    zh && iv == 90 && r.nextBoolean() -> "一個半"
    else -> (iv / 60).toString() + ".5"
}

fun gen(r: Random): RoundTrip.Gen {
    val zone = if (r.nextInt(4) == 0) TPE else LA
    val nowLdt = if (r.nextInt(5) == 0) LocalDateTime.parse(r.pk(SPECIAL))
        else LocalDateTime.parse("2026-10-25T00:00:00").plusSeconds(r.nextLong(0, 420L * 86400))
    val now = nowLdt.atZone(zone).toInstant().toEpochMilli() + (if (r.nextInt(3) == 0) r.nextLong(0, 1000) else 0)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val h24 = r.nextBoolean()
    val zh = r.nextBoolean()
    val h = r.nextInt(24)
    val m = if (r.nextBoolean()) r.pk(listOf(0, 15, 30, 45)) else r.nextInt(60)
    val label = when (r.nextInt(3)) { 0 -> ""; else -> if (zh) r.pk(ZH_LABELS) else r.pk(EN_LABELS) }
    val skip: Boolean? = when (r.nextInt(5)) { 0 -> true; 1 -> false; else -> null }
    val kind = r.nextInt(6)
    val parts = ArrayList<String>()
    if (label.isNotEmpty()) parts.add(label)
    skip?.let { parts.add(if (zh) (if (it) r.pk(listOf("假日不響", "國定假日除外", "休假日略過")) else "假日也響") else (if (it) r.pk(listOf("except holidays", "skip holidays", "not on holidays")) else "even on holidays")) }
    fun t(hh: Int, mm: Int) = if (zh) RoundTrip.zhTime(r, hh, mm, h24) else RoundTrip.enTime(r, hh, mm, h24)

    if (kind == 5) { // relative
        val min = if (r.nextBoolean()) r.nextInt(1, 181) else r.nextInt(1, 1441)
        val nap = r.nextInt(3) == 0
        val txt = when {
            zh && nap -> "小睡${min}分鐘"
            zh && min % 60 == 0 && r.nextBoolean() -> "${min / 60}小時後"
            zh -> "${min}分鐘後"
            nap -> "nap $min"
            min % 60 == 0 && r.nextBoolean() -> "in ${min / 60}h"
            else -> r.pk(listOf("in $min min", "in $min minutes", "$min min"))
        }
        parts.add(txt)
        parts.shuffle(r)
        var tt = now + min * 60_000L
        val rem = Math.floorMod(tt, 60_000L)
        if (rem != 0L) tt += 60_000L - rem
        val ldt = Instant.ofEpochMilli(tt).atZone(zone).toLocalDateTime()
        val lab = label.ifEmpty { if (nap) (if (zh) "小睡" else "Nap") else "" }
        return RoundTrip.Gen(Draft(ldt.hour, ldt.minute, 0, ldt.toLocalDate(), lab, null, min, skip), join(r, parts, zh), now, zone, h24)
    }

    var days = 0
    var date: LocalDate? = null
    when (kind) {
        1 -> { // explicit date
            date = today.plusDays(r.nextLong(2, 300))
            val y = date.year; val mo = date.monthValue; val dd = date.dayOfMonth
            parts.add(if (zh) r.pk(listOf("${mo}月${dd}日", "${mo}月${dd}號", "${y}年${mo}月${dd}日"))
                else r.pk(listOf("${MON3[mo - 1]} $dd", "$dd ${MON3[mo - 1]}", "$mo/$dd", "%d-%02d-%02d".format(y, mo, dd))))
        }
        2 -> { val k = r.nextInt(1, 3); date = today.plusDays(k.toLong()); parts.add(if (zh) (if (k == 1) r.pk(listOf("明天", "明日")) else "後天") else (if (k == 1) "tomorrow" else "day after tomorrow")) }
        3 -> {
            date = today.plusDays(r.nextLong(1, 7)); val i = date.dayOfWeek.value - 1
            parts.add(if (zh) r.pk(listOf("週", "星期", "禮拜")) + "一二三四五六日"[i] else r.pk(listOf(WD_EN[i], WD3[i], "next ${WD_EN[i]}", "on ${WD3[i]}")))
        }
        4 -> {
            days = when (r.nextInt(4)) { 0 -> r.pk(listOf(Days.WEEKDAYS, Days.WEEKEND, Days.EVERY_DAY)); else -> r.nextInt(1, 128) }
            parts.add(if (zh) RoundTrip.zhDays(r, days) else RoundTrip.enDays(r, days))
        }
    }
    var series: Series? = null
    when (r.nextInt(5)) {
        0 -> {
            val iv = r.nextInt(1, 121); val ct = r.nextInt(1, 11); series = Series(iv, ct, Series.REPEAT)
            parts.add(t(h, m)); parts.shuffle(r)
            parts.add(if (zh) r.pk(listOf("之後每${iv}分鐘 ${ct}次", "每${iv}分鐘響${ct}次")) else r.pk(listOf("then every $iv min $ct times", "+ every $iv min x$ct", "then every $iv minutes x $ct")))
        }
        1 -> {
            val iv = r.nextInt(2, 25) * 30
            val maxCt = 1439 / iv
            val noEnd = r.nextInt(4) == 0 && 720 / iv in 1..maxCt
            val ct = if (noEnd) 720 / iv else r.nextInt(1, maxCt + 1)
            series = Series(iv, ct, Series.HOURLY)
            val e = (h * 60 + m + iv * ct) % 1440
            val st = t(h, m)
            val en = t(e / 60, e % 60)
            val hs = hoursText(iv, zh, r)
            val txt = when {
                zh && noEnd -> "每${hs}${if (hs.contains('個')) "" else "個"}小時 從${st}開始"
                zh -> "每${hs}小時 ${st}到$en"
                noEnd -> "every $hs hours from $st"
                r.nextBoolean() -> "every $hs hours from $st to $en"
                else -> "every ${iv} minutes from $st until $en"
            }
            parts.shuffle(r); parts.add(txt)
        }
        else -> { parts.add(t(h, m)); parts.shuffle(r) }
    }
    return RoundTrip.Gen(Draft(h, m, days, date, label, series, 0, skip), join(r, parts, zh), now, zone, h24)
}
