package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.ListMath
import com.lulabs.wakelu.clocks.ui.world.Phrases
import com.lulabs.wakelu.clocks.ui.world.StripModel
import com.lulabs.wakelu.clocks.ui.world.WorldText
import com.lulabs.wakelu.clocks.world.Converter
import com.lulabs.wakelu.clocks.world.WorldMath
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/* Resource + source drift checks. */
object ResourceCases {
    private val SIMPLIFIED = "时钟后调换区择删选项开关闹铃复与为这个们国门间应该输网页设计览华湾欧亚罗马兰尔维纳长东车书话说读写钱银买卖单号码边动态众实际电脑发么无现见进还过样让将储载检".toSet()
    private val PH = Regex("%(\\d+)\\$([sd])")

    fun run() {
        val en = R.en; val zh = R.zh
        T.check("res EN has every Phrases key", Phrases.KEYS.all { "${R.PREFIX}$it" in en }) { Phrases.KEYS.filter { "${R.PREFIX}$it" !in en }.toString() }
        T.check("res ZH has every Phrases key", Phrases.KEYS.all { "${R.PREFIX}$it" in zh }) { Phrases.KEYS.filter { "${R.PREFIX}$it" !in zh }.toString() }
        T.check("res EN and ZH name the same strings", en.keys == zh.keys) { "EN-only ${en.keys - zh.keys} ZH-only ${zh.keys - en.keys}" }
        T.check("res every name has the clocks_w_ prefix", (en.keys + zh.keys).all { it.startsWith(R.PREFIX) }) { (en.keys + zh.keys).filter { !it.startsWith(R.PREFIX) }.toString() }
        val bad = en.keys.filter { k -> zh[k] != null && PH.findAll(en[k]!!).map { it.value }.toSet() != PH.findAll(zh[k]!!).map { it.value }.toSet() }
        T.check("res EN and ZH have the same placeholders", bad.isEmpty()) { bad.toString() }
        val unpositional = (en + zh.mapKeys { "zh:" + it.key }).filter { (_, v) -> Regex("%[sd]").containsMatchIn(v) }
        T.check("res every placeholder is positional", unpositional.isEmpty()) { unpositional.keys.toString() }
        val simp = zh.filter { (_, v) -> v.any { it in SIMPLIFIED } }
        T.check("res ZH has no simplified characters", simp.isEmpty()) { simp.toString() }
        val noHan = zh.filter { (k, v) -> v.none { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } && k !in NO_HAN_OK }
        T.check("res ZH strings are Chinese (except pure-format ones)", noHan.isEmpty()) { noHan.keys.toString() }
        T.check("res ZH not a copy of EN", zh.filter { (k, v) -> en[k] == v }.keys == SAME_OK) { zh.filter { (k, v) -> en[k] == v }.keys.toString() }
        T.check("res EN uses U+2212 for behind", listOf("off_behind_h", "off_behind_hm", "off_behind_m").all { en[R.PREFIX + it]!!.startsWith("\u2212") })

        // the alarm editor's extras (ui/X02Main.kt, read only): drift check of the literals WorldNav uses
        val x02 = R.src("app/src/main/java/com/lulabs/wakelu/ui/X02Main.kt")
        for (k in listOf("X02_DAYS", "X02_DATE", "X02_LABEL")) {
            T.check("drift X02Main still reads com.lulabs.wakelu.extra.$k", x02.contains("\"com.lulabs.wakelu.extra.$k\""))
        }
        val nav = R.src("app/src/main/java/com/lulabs/wakelu/clocks/ui/world/WorldNav.kt")
        for (k in listOf("X02_DAYS", "X02_DATE", "X02_LABEL")) {
            T.check("drift WorldNav writes com.lulabs.wakelu.extra.$k", nav.contains("\"com.lulabs.wakelu.extra.$k\""))
        }
        T.check("drift X02Main preset keeps a future date (isBefore today)", x02.contains("isBefore(today)"))

        // the phone's phrase map covers every key, and every R.string.clocks_w_ used exists
        val ws = R.src("app/src/main/java/com/lulabs/wakelu/clocks/ui/world/WorldStrings.kt")
        T.check("drift WorldStrings maps every Phrases key", Phrases.KEYS.all { ws.contains("\"$it\" to R.string.clocks_w_$it") }) {
            Phrases.KEYS.filter { !ws.contains("\"$it\" to R.string.clocks_w_$it") }.toString()
        }
        val dir = File(R.root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val used = HashSet<String>()
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            Regex("R\\.string\\.clocks_w_(\\w+)").findAll(f.readText()).forEach { used += it.groupValues[1] }
        }
        T.check("drift every R.string.clocks_w_ in the UI exists (${used.size} used)", used.isNotEmpty() && used.all { "${R.PREFIX}$it" in en }) {
            used.filter { "${R.PREFIX}$it" !in en }.toString()
        }
    }

    /** Strings that are pure format (identical in both languages). */
    private val NO_HAN_OK = setOf("clocks_w_sp_join_hm", "clocks_w_conv_at", "clocks_w_alarm_label", "clocks_w_sp_place",
        "clocks_w_sp_time_day", "clocks_w_sp_row", "clocks_w_sp_note")
    /** ... of which these are identical in EN (the rest use full-width punctuation or a different order). */
    private val SAME_OK = setOf("clocks_w_sp_join_hm", "clocks_w_conv_at", "clocks_w_alarm_label")
}

/* Offsets vs home (visible + spoken), EN + zh. */
object OffsetCases {
    private fun off(city: ZoneId, home: ZoneId, at: Long) = WorldMath.offsetVsHomeMin(city, home, at)

    fun run() {
        val en = R.EN; val zh = R.ZH
        val nov = W.u(2026, 11, 9, 20)
        val jul = W.u(2026, 7, 1, 20)
        val tokyo = off(W.TOKYO, W.LA, nov)
        T.eq("offset LA>Tokyo Nov minutes", tokyo, 17 * 60)
        T.eq("offset LA>Tokyo EN", WorldText.offsetShort(en, tokyo), "+17 h")
        T.eq("offset LA>Tokyo ZH", WorldText.offsetShort(zh, tokyo), "快 17 小時")
        T.eq("offset LA>Tokyo spoken EN", WorldText.offsetSpoken(en, tokyo), "17 hours ahead")
        T.eq("offset LA>Tokyo spoken ZH", WorldText.offsetSpoken(zh, tokyo), "快 17 小時")

        val ktm = off(W.KTM, W.LA, nov)
        T.eq("Kathmandu LA Nov EN", WorldText.offsetShort(en, ktm), "+13 h 45 min")
        T.eq("Kathmandu LA Nov ZH", WorldText.offsetShort(zh, ktm), "快 13 小時 45 分")
        T.eq("Kathmandu LA Nov spoken EN", WorldText.offsetSpoken(en, ktm), "13 hours 45 minutes ahead")
        T.eq("Kathmandu LA Nov spoken ZH", WorldText.offsetSpoken(zh, ktm), "快 13 小時 45 分鐘")
        T.eq("Kathmandu LA Jul EN (LA on summer time)", WorldText.offsetShort(en, off(W.KTM, W.LA, jul)), "+12 h 45 min")

        T.eq("Lord Howe LA Nov EN (LHI summer +11)", WorldText.offsetShort(en, off(W.LHI, W.LA, nov)), "+19 h")
        T.eq("Lord Howe LA Jul EN (+10:30 vs PDT)", WorldText.offsetShort(en, off(W.LHI, W.LA, jul)), "+17 h 30 min")
        T.eq("Lord Howe LA Jul ZH", WorldText.offsetShort(zh, off(W.LHI, W.LA, jul)), "快 17 小時 30 分")
        T.eq("Lord Howe LA Jul spoken EN", WorldText.offsetSpoken(en, off(W.LHI, W.LA, jul)), "17 hours 30 minutes ahead")

        T.eq("Kiritimati LA Nov EN", WorldText.offsetShort(en, off(W.KIR, W.LA, nov)), "+22 h")
        T.eq("Kiritimati LA Nov ZH", WorldText.offsetShort(zh, off(W.KIR, W.LA, nov)), "快 22 小時")
        T.eq("Kiritimati vs Pago Pago home EN (+25 h)", WorldText.offsetShort(en, off(W.KIR, W.PPG, nov)), "+25 h")

        val hnl = off(W.HNL, W.LA, nov)
        T.eq("Honolulu LA Nov EN (U+2212)", WorldText.offsetShort(en, hnl), "\u22122 h")
        T.eq("Honolulu LA Nov ZH", WorldText.offsetShort(zh, hnl), "慢 2 小時")
        T.eq("Honolulu LA Nov spoken EN", WorldText.offsetSpoken(en, hnl), "2 hours behind")
        T.eq("Honolulu LA Jul EN", WorldText.offsetShort(en, off(W.HNL, W.LA, jul)), "\u22123 h")

        T.eq("Phoenix LA Nov EN", WorldText.offsetShort(en, off(W.PHX, W.LA, nov)), "+1 h")
        T.eq("Phoenix LA Nov spoken EN (singular)", WorldText.offsetSpoken(en, off(W.PHX, W.LA, nov)), "1 hour ahead")
        T.eq("Phoenix LA Jul EN same", WorldText.offsetShort(en, off(W.PHX, W.LA, jul)), "Same time")
        T.eq("Phoenix LA Jul ZH same", WorldText.offsetShort(zh, off(W.PHX, W.LA, jul)), "時間相同")
        T.eq("Phoenix LA Jul spoken EN", WorldText.offsetSpoken(en, off(W.PHX, W.LA, jul)), "same time as here")
        T.eq("Phoenix LA Jul spoken ZH", WorldText.offsetSpoken(zh, off(W.PHX, W.LA, jul)), "與本地時間相同")

        T.eq("Kathmandu vs Kolkata home EN", WorldText.offsetShort(en, off(W.KTM, W.CCU, nov)), "+15 min")
        T.eq("Kathmandu vs Kolkata home ZH", WorldText.offsetShort(zh, off(W.KTM, W.CCU, nov)), "快 15 分")
        T.eq("Kathmandu vs Kolkata home spoken EN", WorldText.offsetSpoken(en, off(W.KTM, W.CCU, nov)), "15 minutes ahead")
        T.eq("Kolkata vs Kathmandu home EN", WorldText.offsetShort(en, off(W.CCU, W.KTM, nov)), "\u221215 min")
        T.eq("Kolkata vs Kathmandu home ZH", WorldText.offsetShort(zh, off(W.CCU, W.KTM, nov)), "慢 15 分")
        T.eq("offset -90 EN", WorldText.offsetShort(en, -90), "\u22121 h 30 min")
        T.eq("offset -61 spoken EN (singulars)", WorldText.offsetSpoken(en, -61), "1 hour 1 minute behind")
        T.eq("offset -90 spoken ZH", WorldText.offsetSpoken(zh, -90), "慢 1 小時 30 分鐘")
    }
}

/* Day markers -2..+2 (E2: Kiritimati / Pago Pago reach +-2). */
object DayCases {
    fun run() {
        val en = R.EN; val zh = R.ZH
        val a = W.u(2026, 11, 9, 11)                     // LA Mon 03:00 -> Kiritimati Tue 01:00 (22 h never spans 2 dates)
        T.eq("Kiritimati vs LA at LA 03:00 is tomorrow", WorldText.dayWord(en, WorldMath.dayDelta(W.KIR, W.LA, a)), "Tomorrow")
        T.eq("day +2 EN", WorldText.dayWord(en, 2), "In 2 days")
        T.eq("day +2 ZH", WorldText.dayWord(zh, 2), "後天")
        T.eq("day +2 spoken EN", WorldText.dayWord(en, 2, spoken = true), "in 2 days")
        T.eq("Kiritimati vs LA at LA 00:30 today", WorldText.dayWord(en, WorldMath.dayDelta(W.KIR, W.LA, W.u(2026, 11, 9, 8, 30))), "Today")
        val b = W.u(2026, 11, 9, 10, 30)                 // Pago Pago Sun 23:30, Kiritimati Tue 00:30
        T.eq("Kiritimati vs Pago Pago home +2 ZH", WorldText.dayWord(zh, WorldMath.dayDelta(W.KIR, W.PPG, b)), "後天")
        T.eq("Pago Pago vs Kiritimati home -2 EN", WorldText.dayWord(en, WorldMath.dayDelta(W.PPG, W.KIR, b)), "2 days ago")
        T.eq("Pago Pago vs Kiritimati home -2 ZH", WorldText.dayWord(zh, WorldMath.dayDelta(W.PPG, W.KIR, b)), "前天")
        T.eq("Kiritimati vs Pago Pago at 12:00Z +1 EN", WorldText.dayWord(en, WorldMath.dayDelta(W.KIR, W.PPG, W.u(2026, 11, 9, 12))), "Tomorrow")
        T.eq("Tokyo vs LA at LA 06:00 today ZH", WorldText.dayWord(zh, WorldMath.dayDelta(W.TOKYO, W.LA, W.u(2026, 11, 9, 14))), "今天")
        T.eq("Tokyo vs LA at LA 08:00 tomorrow ZH", WorldText.dayWord(zh, WorldMath.dayDelta(W.TOKYO, W.LA, W.u(2026, 11, 9, 16))), "明天")
        T.eq("LA vs Tokyo home yesterday EN", WorldText.dayWord(en, WorldMath.dayDelta(W.LA, W.TOKYO, W.u(2026, 11, 9, 16))), "Yesterday")
        T.eq("LA vs Tokyo home yesterday ZH", WorldText.dayWord(zh, WorldMath.dayDelta(W.LA, W.TOKYO, W.u(2026, 11, 9, 16))), "昨天")
        T.eq("day clamp +3 -> +2", WorldText.dayWord(en, 3), "In 2 days")
        T.eq("row info EN", WorldText.rowInfo(en, "Japan", 1, 17 * 60), "Japan · Tomorrow · +17 h")
        T.eq("row info ZH", WorldText.rowInfo(zh, "日本", 1, 17 * 60), "日本 · 明天 · 快 17 小時")
        T.eq("row info EN no country", WorldText.rowInfo(en, "", 0, 0), "Today · Same time")
    }
}
