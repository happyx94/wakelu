package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.quickadd.AskKind.AM_PM
import com.lulabs.wakelu.quickadd.AskKind.NOON_MIDNIGHT
import com.lulabs.wakelu.quickadd.Parse
import java.time.Instant

/* Systematic families with expectations computed from the stated rules (not from the parser). now = N0. */
fun casesGen(t: T) {
    // 1. "HH:MM" with a 2-digit hour: exact on a 24-hour phone; on a 12-hour phone only a leading zero, 0 or 13–23 is.
    for (h in 0..23) for (m in listOf(0, 7, 30, 59)) {
        val s = "%02d:%02d".format(h, m)
        t.c(s, ok(h, m), name = "hhmm $s")
        val e: Parse = when {
            h < 10 || h >= 13 -> ok(h, m)
            h == 12 -> ask(NOON_MIDNIGHT, dr(12, m), dr(0, m))
            else -> ask(AM_PM, dr(h, m), dr(h + 12, m))
        }
        t.c(s, e, h24 = false, name = "hhmm $s")
    }
    // 2. "h:15am/pm" for every dial hour.
    for (h12 in 1..12) for (ap in listOf("am", "pm")) {
        val h = if (ap == "am") h12 % 12 else h12 % 12 + 12
        t.b("$h12:15$ap", ok(h, 15))
    }
    // 3. Chinese periods with every legal dial hour.
    for (h in 1..11) { t.b("上午${h}點", ok(h, 0)); t.b("下午${h}點", ok(h + 12, 0)) }
    for (h in 5..11) t.b("晚上${h}點", ok(h + 12, 0))
    for (h in 1..5) t.b("凌晨${h}點", ok(h, 0))
    // 4. Chinese numeral hours on a 24-hour phone.
    val cn = listOf("", "一", "兩", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二")
    for (h in 1..12) { t.c("${cn[h]}點", ok(h, 0)); t.c("${cn[h]}點半", ok(h, 30)) }
    // 5. Relative minutes: now + N rounded up (N0 is on a whole minute).
    for (n in listOf(1, 5, 15, 45, 59, 60, 61, 119, 240, 1439)) {
        val z = Instant.ofEpochMilli(N0 + n * 60_000L).atZone(LA)
        t.b("in $n min", ok(z.hour, z.minute, date = z.toLocalDate(), rel = n))
        t.b("${n}分鐘後", ok(z.hour, z.minute, date = z.toLocalDate(), rel = n))
    }
    // 6. Weekdays: plural / every / 每週 = repeating; singular = the next such date with 7:00 still ahead (N0 = Sun 10:56).
    val en = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    val zh = "一二三四五六日"
    for (i in 0..6) {
        val bit = 1 shl i
        val next = if (i == 6) d("2026-11-15") else d("2026-11-09").plusDays(i.toLong())
        t.b("every ${en[i]} 7am", ok(7, 0, bit))
        t.b("${en[i]}s 7am", ok(7, 0, bit))
        t.b("每週${zh[i]} 早上7點", ok(7, 0, bit))
        t.b("${en[i]} 7am", ok(7, 0, date = next))
        t.b("星期${zh[i]} 早上7點", ok(7, 0, date = next))
    }
}
