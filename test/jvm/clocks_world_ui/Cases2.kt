package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.ListMath
import com.lulabs.wakelu.clocks.ui.world.StripModel
import com.lulabs.wakelu.clocks.ui.world.WorldText
import com.lulabs.wakelu.clocks.world.Converter
import com.lulabs.wakelu.clocks.world.WorldMath
import java.time.LocalDateTime
import java.time.ZoneId

/* DST notes on rows (city first / home first / both the same day) and the home header note. LA = home. */
object DstCases {
    private fun note(city: ZoneId, home: ZoneId, at: Long, zh: Boolean = false): String? {
        val o = WorldMath.row(city, home, at).outlook
        val hn = WorldMath.nextTransition(home, at)
        return if (zh) WorldText.cityNote(R.ZH, o, hn, W.dateZh) else WorldText.cityNote(R.EN, o, hn, W.dateEn)
    }

    fun run() {
        val oct20 = W.u(2026, 10, 20, 19)
        T.eq("note London Oct 20 EN (city first)", note(W.LON, W.LA, oct20), "Clocks go back 1 h on Sun, Oct 25 · then +7 h")
        T.eq("note London Oct 20 ZH", note(W.LON, W.LA, oct20, true), "10月25日(週日) 調回 1 小時 · 之後快 7 小時")
        T.eq("note Tokyo Oct 20 EN (home first)", note(W.TOKYO, W.LA, oct20), "From Sun, Nov 1: +17 h")
        T.eq("note Tokyo Oct 20 ZH", note(W.TOKYO, W.LA, oct20, true), "11月1日(週日)起：快 17 小時")
        T.eq("note New York Oct 20 EN (same day, same shift)", note(W.NYC, W.LA, oct20), "Clocks go back 1 h on Sun, Nov 1 · same as here")
        T.eq("note New York Oct 20 ZH", note(W.NYC, W.LA, oct20, true), "11月1日(週日) 調回 1 小時 · 與本地同步調整")
        T.eq("note LA row with a New York home (home shifts first)", note(W.LA, W.NYC, oct20), "Clocks go back 1 h on Sun, Nov 1 · same as here")
        val sep20 = W.u(2026, 9, 20, 19)
        T.eq("note Sydney Sep 20 EN", note(W.SYD, W.LA, sep20), "Clocks go forward 1 h on Sun, Oct 4 · then +18 h")
        T.eq("note Lord Howe Sep 20 EN (30 min forward)", note(W.LHI, W.LA, sep20), "Clocks go forward 30 min on Sun, Oct 4 · then +18 h")
        T.eq("note Lord Howe Sep 20 ZH", note(W.LHI, W.LA, sep20, true), "10月4日(週日) 調快 30 分鐘 · 之後快 18 小時")
        T.eq("note Lord Howe Mar 20 2027 EN (30 min back)", note(W.LHI, W.LA, W.u(2027, 3, 20, 19)), "Clocks go back 30 min on Sun, Apr 4 · then +17 h 30 min")
        T.eq("note Kathmandu Jul 1 none", note(W.KTM, W.LA, W.u(2026, 7, 1, 19)), null)
        T.eq("note Kiritimati Oct 20 EN (home first)", note(W.KIR, W.LA, oct20), "From Sun, Nov 1: +22 h")
        T.eq("note Honolulu Oct 20 EN (home first, behind)", note(W.HNL, W.LA, oct20), "From Sun, Nov 1: \u22122 h")
        T.eq("note Phoenix Oct 20 EN", note(W.PHX, W.LA, oct20), "From Sun, Nov 1: +1 h")
        T.eq("note Phoenix Mar 1 2027 EN (to same time)", note(W.PHX, W.LA, W.u(2027, 3, 1, 19)), "From Sun, Mar 14: same time")
        T.eq("note Phoenix Mar 1 2027 ZH", note(W.PHX, W.LA, W.u(2027, 3, 1, 19), true), "3月14日(週日)起：時間相同")
        T.eq("note Tokyo Nov 9 none (LA next change > 60 days)", note(W.TOKYO, W.LA, W.u(2026, 11, 9, 20)), null)

        fun home(at: Long, zone: ZoneId = W.LA, zh: Boolean = false): String? =
            if (zh) WorldText.homeNote(R.ZH, WorldMath.nextTransition(zone, at), W.dateZh)
            else WorldText.homeNote(R.EN, WorldMath.nextTransition(zone, at), W.dateEn)
        T.eq("home LA DST day 2026-03-08 EN", home(W.u(2026, 2, 20, 19)), "Clocks here go forward 1 h on Sun, Mar 8")
        T.eq("home LA DST day 2026-03-08 ZH", home(W.u(2026, 2, 20, 19), zh = true), "本地時間 3月8日(週日) 調快 1 小時")
        T.eq("home LA DST day 2026-11-01 EN", home(W.u(2026, 10, 1, 19)), "Clocks here go back 1 h on Sun, Nov 1")
        T.eq("home LA DST day 2027-03-14 EN", home(W.u(2027, 3, 1, 19)), "Clocks here go forward 1 h on Sun, Mar 14")
        T.eq("home LA DST day 2027-11-07 EN", home(W.u(2027, 10, 15, 19)), "Clocks here go back 1 h on Sun, Nov 7")
        T.eq("home LA DST day 2027-11-07 ZH", home(W.u(2027, 10, 15, 19), zh = true), "本地時間 11月7日(週日) 調回 1 小時")
        T.eq("home LA Nov 9 2026 none", home(W.u(2026, 11, 9, 20)), null)
        T.eq("home Lord Howe 2027-03-20 EN", home(W.u(2027, 3, 20, 0), W.LHI), "Clocks here go back 30 min on Sun, Apr 4")
        T.eq("home LA on the change day after it (Nov 1 12:00Z) none", home(W.u(2026, 11, 1, 12)), null)
    }
}

/* TalkBack row text. */
object SpokenCases {
    fun run() {
        T.eq("spoken Tokyo EN", WorldText.spokenRow(R.EN, "Tokyo", "Japan", "3:12 PM", 1, 17 * 60, null),
            "Tokyo, Japan, 3:12 PM tomorrow, 17 hours ahead")
        T.eq("spoken Tokyo ZH", WorldText.spokenRow(R.ZH, "東京", "日本", "下午3:12", 1, 17 * 60, null),
            "東京，日本，明天 下午3:12，快 17 小時")
        T.eq("spoken London EN with note", WorldText.spokenRow(R.EN, "London", "United Kingdom", "3:00 AM", 1, 8 * 60,
            "Clocks go back 1 h on Sun, Oct 25 · then +7 h"),
            "London, United Kingdom, 3:00 AM tomorrow, 8 hours ahead. Clocks go back 1 h on Sun, Oct 25 · then +7 h")
        T.eq("spoken ZH with note", WorldText.spokenRow(R.ZH, "倫敦", "英國", "上午3:00", 1, 8 * 60, "10月25日(週日) 調回 1 小時"),
            "倫敦，英國，明天 上午3:00，快 8 小時。10月25日(週日) 調回 1 小時")
        T.eq("spoken no country EN", WorldText.spokenRow(R.EN, "UTC", "", "8:00 PM", 0, 8 * 60, null), "UTC, 8:00 PM today, 8 hours ahead")
        T.eq("spoken Kathmandu EN", WorldText.spokenRow(R.EN, "Kathmandu", "Nepal", "1:45 AM", 1, 13 * 60 + 45, null),
            "Kathmandu, Nepal, 1:45 AM tomorrow, 13 hours 45 minutes ahead")
        T.eq("spoken Kiritimati +2 EN", WorldText.spokenRow(R.EN, "Kiritimati", "Kiribati", "1:00 AM", 2, 22 * 60, null),
            "Kiritimati, Kiribati, 1:00 AM in 2 days, 22 hours ahead")
        T.eq("spoken Honolulu ZH behind", WorldText.spokenRow(R.ZH, "檀香山", "美國", "上午10:00", 0, -120, null),
            "檀香山，美國，今天 上午10:00，慢 2 小時")
        T.eq("spoken Hong Kong country != name", WorldText.spokenRow(R.EN, "Hong Kong", "Hong Kong SAR China", "4:00 AM", 1, 16 * 60, null),
            "Hong Kong, Hong Kong SAR China, 4:00 AM tomorrow, 16 hours ahead")
        T.eq("spoken Singapore country == name", WorldText.spokenRow(R.EN, "Singapore", "Singapore", "4:00 AM", 1, 16 * 60, null),
            "Singapore, 4:00 AM tomorrow, 16 hours ahead")
        T.eq("alarm label EN", WorldText.alarmLabel(R.EN, "Tokyo", "9:00 AM"), "Tokyo 9:00 AM")
        T.eq("alarm label ZH", WorldText.alarmLabel(R.ZH, "東京", "上午9:00"), "東京 上午9:00")
        T.eq("alarm label trimmed to 40", WorldText.alarmLabel(R.EN, "Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch", "9:00 AM").length, 40)
    }
}

/* Converter strip on LA DST days + Lord Howe; relative phrases; strip marks. */
object ConverterCases {
    fun run() {
        val en = R.EN; val zh = R.ZH
        // LA spring forward 2026-03-08: now 01:30 PST (09:30Z) on a mark
        val sp = Converter.steps(W.u(2026, 3, 8, 9, 30), W.LA)
        val spm = StripModel(sp)
        T.eq("LA 2026-03-08 k=1 is 01:45", sp.homeTimeAt(1), LocalDateTime.of(2026, 3, 8, 1, 45))
        T.eq("LA 2026-03-08 k=2 is 03:00 (no 02:xx)", sp.homeTimeAt(2), LocalDateTime.of(2026, 3, 8, 3, 0))
        T.check("LA 2026-03-08 k=2 is an hour mark", spm.isHour(2))
        T.eq("LA 2026-03-08 hours crossed 0..2", spm.hoursCrossed(0, 2), 1)
        T.eq("LA 2026-03-08 label k=2 EN", WorldText.converterLabel(en, sp, 2, W.dateTimeEn), "Sun, Mar 8, 3:00 AM · in 30 min")
        T.eq("LA 2026-03-08 label k=2 ZH", WorldText.converterLabel(zh, sp, 2, W.dateTimeZh), "3月8日(週日) 上午3:00 · 30 分鐘後")
        T.eq("LA 2026-03-08 alarm at k=2 (03:00, not overlap)", Converter.alarmFor(sp.instantAt(2), W.LA).let { Triple(it.hour, it.minute, it.laterOfOverlap) }, Triple(3, 0, false))

        // LA fall back 2026-11-01: now 00:40 PDT (07:40Z), off the grid
        val fb = Converter.steps(W.u(2026, 11, 1, 7, 40), W.LA)
        val fbm = StripModel(fb)
        T.check("LA 2026-11-01 now is off the grid", !fb.onGrid)
        T.check("LA 2026-11-01 k=0 (now) is not an hour mark", !fbm.isHour(0))
        T.check("LA 2026-11-01 1 AM twice (k=2 PDT, k=6 PST)", fb.homeTimeAt(2).hour == 1 && fb.homeTimeAt(6).hour == 1 &&
            fbm.isHour(2) && fbm.isHour(6) && fb.instantAt(6) - fb.instantAt(2) == W.HOUR) { "${fb.homeTimeAt(2)} ${fb.homeTimeAt(6)}" }
        T.eq("LA 2026-11-01 hours crossed 0..10", fbm.hoursCrossed(0, 10), 3)
        T.eq("LA 2026-11-01 hours crossed back 10..0 (lands on 6, 2)", fbm.hoursCrossed(10, 0), 2)
        T.eq("LA 2026-11-01 label k=7 EN (2nd 1:15)", WorldText.converterLabel(en, fb, 7, W.dateTimeEn), "Sun, Nov 1, 1:15 AM · in 1 h 35 min")
        val second = Converter.alarmFor(fb.instantAt(7), W.LA)
        val first = Converter.alarmFor(fb.instantAt(3), W.LA)
        T.check("LA 2026-11-01 2nd 1:15 is laterOfOverlap", second.laterOfOverlap && second.hour == 1 && second.minute == 15)
        T.check("LA 2026-11-01 1st 1:15 is not", !first.laterOfOverlap && first.hour == 1 && first.minute == 15)
        val ldt = LocalDateTime.of(second.date, java.time.LocalTime.of(second.hour, second.minute))
        T.eq("LA 2026-11-01 overlap warning EN", WorldText.overlapWarning(en, W.LA, ldt, second.laterOfOverlap, "1:15 AM"),
            "Clocks go back that night, so 1:15 AM happens twice. The alarm rings at the first 1:15 AM, 1 h before the moment you picked.")
        T.eq("LA 2026-11-01 overlap warning ZH", WorldText.overlapWarning(zh, W.LA, ldt, second.laterOfOverlap, "上午1:15"),
            "當晚時鐘會調回，上午1:15 會出現兩次。鬧鐘會在第一次的 上午1:15 響起，比你選的時間早 1 小時。")
        T.eq("LA 2026-11-01 no warning for the 1st 1:15", WorldText.overlapWarning(en, W.LA, ldt, first.laterOfOverlap, "1:15 AM"), null)

        // LA fall back 2027-11-07: now 00:00 PDT (07:00Z) exactly on a mark (midnight)
        val f7 = Converter.steps(W.u(2027, 11, 7, 7, 0), W.LA)
        val f7m = StripModel(f7)
        T.check("LA 2027-11-07 now on the grid at midnight", f7.onGrid && f7m.isMidnight(0))
        T.check("LA 2027-11-07 k=4 and k=8 both 1 AM", f7.homeTimeAt(4).hour == 1 && f7.homeTimeAt(8).hour == 1)
        T.check("LA 2027-11-07 09:30Z alarm is laterOfOverlap", Converter.alarmFor(W.u(2027, 11, 7, 9, 30), W.LA).laterOfOverlap)
        T.eq("LA 2027-11-07 hours crossed 0..8", f7m.hoursCrossed(0, 8), 2)

        // LA spring forward 2027-03-14: now 01:00 PST (09:00Z)
        val s7 = Converter.steps(W.u(2027, 3, 14, 9, 0), W.LA)
        T.eq("LA 2027-03-14 k=4 is 03:00 PDT", s7.homeTimeAt(4), LocalDateTime.of(2027, 3, 14, 3, 0))
        T.eq("LA 2027-03-14 hours crossed 0..4", StripModel(s7).hoursCrossed(0, 4), 1)
        T.eq("LA 2027-03-14 label k=4 EN", WorldText.converterLabel(en, s7, 4, W.dateTimeEn), "Sun, Mar 14, 3:00 AM · in 1 h")

        // midnight + date marks on an ordinary day
        val n9 = Converter.steps(W.u(2026, 11, 9, 20, 7), W.LA)  // LA 12:07
        val n9m = StripModel(n9)
        val midK = (n9.minSteps..n9.maxSteps).filter { n9m.isMidnight(it) }
        T.eq("Nov 9 strip has 2 midnights in +-24 h", midK.map { n9.homeTimeAt(it).toLocalDate().toString() }, listOf("2026-11-09", "2026-11-10"))
        T.eq("Nov 9 strip hour marks in +-24 h", (n9.minSteps..n9.maxSteps).count { n9m.isHour(it) }, 48)
        T.eq("strip stepAt rounds + clamps", Triple(n9m.stepAt(17f, 12f), n9m.stepAt(-1e6f, 12f), n9m.stepAt(1e6f, 12f)), Triple(1, n9.minSteps, n9.maxSteps))
        T.eq("strip labelEvery", listOf(StripModel.labelEvery(40f, 48f), StripModel.labelEvery(60f, 48f), StripModel.labelEvery(100f, 48f),
            StripModel.labelEvery(150f, 48f), StripModel.labelEvery(500f, 48f)), listOf(1, 2, 3, 4, 12))
        T.check("strip labelled every 2: 2 PM yes, 1 PM no", n9m.labelled(n9.nearestStep(W.u(2026, 11, 9, 22)), 2) && !n9m.labelled(n9.nearestStep(W.u(2026, 11, 9, 21)), 2))
        T.eq("converter hint EN", WorldText.converterLabel(en, n9, 0, W.dateTimeEn), "Now · drag to compare times")
        T.eq("converter hint ZH", WorldText.converterLabel(zh, n9, 0, W.dateTimeZh), "現在 · 拖曳以換算時間")
        T.eq("converter label k=-1 EN (12:00, 7 min ago)", WorldText.converterLabel(en, n9, -1, W.dateTimeEn), "Mon, Nov 9, 12:00 PM · 7 min ago")

        // Lord Howe home: 30-minute fall-back 2027-04-04 02:00 LHDT -> 01:30 LHST (15:00Z)
        val lh = Converter.alarmFor(W.u(2027, 4, 3, 15, 15), W.LHI)
        T.check("Lord Howe 2nd 01:45 is laterOfOverlap", lh.laterOfOverlap && lh.hour == 1 && lh.minute == 45)
        val lhl = LocalDateTime.of(lh.date, java.time.LocalTime.of(lh.hour, lh.minute))
        T.eq("Lord Howe overlap is 30 min", WorldText.overlapSec(W.LHI, lhl), 1800)
        T.check("Lord Howe warning says 30 min", WorldText.overlapWarning(en, W.LHI, lhl, true, "1:45 AM")?.contains("30 min before") == true)
        T.eq("Lord Howe 1st 01:45 not later", Converter.alarmFor(W.u(2027, 4, 3, 14, 45), W.LHI).laterOfOverlap, false)

        // relative phrases (floored minutes)
        T.eq("relative -15m24s EN", WorldText.relative(en, -(15 * W.MIN + 24_000)), "15 min ago")
        T.eq("relative +30s EN", WorldText.relative(en, 30_000), "in under a minute")
        T.eq("relative -20s EN", WorldText.relative(en, -20_000), "under a minute ago")
        T.eq("relative +65 min ZH", WorldText.relative(zh, 65 * W.MIN), "1 小時 5 分鐘後")
        T.eq("relative +24 h ZH", WorldText.relative(zh, 24 * W.HOUR), "24 小時後")
        T.eq("relative -2 h EN", WorldText.relative(en, -2 * W.HOUR), "2 h ago")
    }
}

/* Undo / drag / recent helpers. */
object ListCases {
    fun run() {
        T.eq("reinsert middle", ListMath.reinsert(listOf("a", "c"), listOf("b" to 1), 30), listOf("a", "b", "c"))
        T.eq("reinsert several ascending", ListMath.reinsert(listOf("b", "d"), listOf("c" to 2, "a" to 0), 30), listOf("a", "b", "c", "d"))
        T.eq("reinsert past the end clamps", ListMath.reinsert(listOf("a"), listOf("z" to 9), 30), listOf("a", "z"))
        T.eq("reinsert skips a key already back", ListMath.reinsert(listOf("a", "b"), listOf("b" to 0), 30), listOf("a", "b"))
        T.eq("reinsert stops at max", ListMath.reinsert(listOf("a", "b"), listOf("x" to 0, "y" to 1), 3), listOf("x", "a", "b"))
        T.eq("removal pairs", ListMath.removal(listOf("a", "b", "c", "d"), setOf("d", "b")), listOf("b" to 1, "d" to 3))
        T.eq("removal + reinsert round trip", ListMath.reinsert(listOf("a", "c"), ListMath.removal(listOf("a", "b", "c", "d"), setOf("b", "d")), 30), listOf("a", "b", "c", "d"))
        T.eq("drop index down", ListMath.dropIndex(listOf(50, 150, 250, 350), 0, 260), 2)
        T.eq("drop index up", ListMath.dropIndex(listOf(50, 150, 250, 350), 3, 120), 1)
        T.eq("drop index stays", ListMath.dropIndex(listOf(50, 150, 250), 1, 160), 1)
        T.eq("move", ListMath.move(listOf("a", "b", "c", "d"), 0, 2), listOf("b", "c", "a", "d"))
        T.eq("push recent dedupe + cap", ListMath.pushRecent(listOf("a", "b", "c"), "c", 3), listOf("c", "a", "b"))
        T.eq("push recent cap", ListMath.pushRecent((1..8).map { "k$it" }, "new", 8).size, 8)
        T.eq("recent encode/decode", ListMath.decode(ListMath.encode(listOf("tz:Asia/Tokyo", "c:san-diego", ""))), listOf("tz:Asia/Tokyo", "c:san-diego"))
        T.eq("recent decode null", ListMath.decode(null), emptyList<String>())
    }
}
