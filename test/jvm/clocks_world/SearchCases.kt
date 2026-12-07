package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityFold
import com.lulabs.wakelu.clocks.world.CityHit
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.CuratedCities
import com.lulabs.wakelu.clocks.world.MatchKind
import java.time.Instant
import java.time.ZoneId

/* City search + folding table cases, on catalogue A (tzdb names) and B (ICU 74 names, phone-like). */
object SearchCases {
    private val JAN = W.u(2026, 1, 15, 12)
    private val JUL = W.u(2026, 7, 15, 12)

    private fun keys(h: List<CityHit>) = h.map { it.entry.key }
    private fun first(h: List<CityHit>) = h.firstOrNull()?.entry?.key

    fun run() {
        folding()
        offsets()
        for ((tag, idx) in listOf("A" to W.indexA, "B" to W.indexB)) ranking(tag, idx)
        phoneOnly()
        api()
        synthetic()
    }

    private fun folding() {
        val f = CityFold::fold
        T.eq("fold zurich", f("Zürich"), "zurich")
        T.eq("fold sao paulo", f("São Paulo"), "sao paulo")
        T.eq("fold st johns", f("St. John's"), "st johns")
        T.eq("fold st johns curly", f("St. John’s"), "st johns")
        T.eq("fold fullwidth", f("ＴＯＫＹＯ"), "tokyo")
        T.eq("fold tai", f("臺北"), "台北")
        T.eq("fold guangzhou simp", f("广州"), "廣州")
        T.eq("fold tokyo simp", f("东京"), "東京")
        T.eq("fold newyork simp", f("纽约"), "紐約")
        T.eq("fold london simp", f("伦敦"), "倫敦")
        T.eq("fold beijing same", f("北京"), "北京")
        T.eq("fold hk same", f("香港"), "香港")
        T.eq("fold lodz", f("Łódź"), "lodz")
        T.eq("fold strasse", f("Straße"), "strasse")
        T.eq("fold istanbul dotted", f("İstanbul"), "istanbul")
        T.eq("fold punctuation", f("  a--b  "), "a b")
        T.eq("fold empty", f(""), "")
        T.eq("fold ideographic space", f("新　竹"), "新 竹")
        T.eq("compact new york", CityFold.compact("New York"), "newyork")
        T.eq("compact xian", CityFold.compact("Xi'an"), "xian")
        T.eq("compact zone", CityFold.compact("America/Los_Angeles"), "americalosangeles")
        T.check("fold table has no chains", CityFold.foldedHanSources.all { CityFold.hanCanonical(CityFold.hanCanonical(it)) == CityFold.hanCanonical(it) })
        T.check("fold table size >= 100", CityFold.foldedHanSources.size >= 100) { "${CityFold.foldedHanSources.size}" }
    }

    private fun offsets() {
        val p = CityFold::parseOffsetSec
        val cases = listOf(
            "UTC+9" to 32400, "utc+5:30" to 19800, "GMT-3:30" to -12600, "+0530" to 19800, "+5h30" to 19800, "UTC" to 0,
            "gmt" to 0, "9" to null, "UTC+15" to null, "UTC-13" to null, "UTC+14" to 50400, "UTC-12" to -43200,
            "UTC+5:60" to null, "ＵＴＣ＋９" to 32400, "UTC\u22128" to -28800, "utc + 8" to 28800, "tokyo" to null, "" to null,
            "+" to null, "UTC+" to null, "+5.5" to null, "+05.30" to 19800, "-0930" to -34200, "UTC+5:45" to 20700,
            "GMT+13:45" to 49500, "utc+00" to 0, "utc-0" to 0, "UTC+530" to 19800, "UTC+1260" to null, "UTC+12345" to null,
            "UTC 9" to null,
        )
        for ((q, e) in cases) T.eq("offset parse '$q'", p(q), e)
        T.eq("offset format +5:30", CityIndex.formatOffset(19800), "UTC+5:30")
        T.eq("offset format -3:30", CityIndex.formatOffset(-12600), "UTC-3:30")
        T.eq("offset format 0", CityIndex.formatOffset(0), "UTC")
        T.eq("offset format +9", CityIndex.formatOffset(32400), "UTC+9")
        T.eq("offset format -9:30", CityIndex.formatOffset(-34200), "UTC-9:30")
        T.eq("offset format +0:45", CityIndex.formatOffset(2700), "UTC+0:45")
    }

    private fun ranking(tag: String, idx: CityIndex) {
        val en = CityEntry.EN
        val zh = CityEntry.ZH
        val tokyo = "tz:Asia/Tokyo"
        T.eq("search.$tag portl -> portland", first(idx.search("portl", en, 50, JAN)), "c:portland")
        T.eq("search.$tag 波特 -> portland", first(idx.search("波特", zh, 50, JAN)), "c:portland")
        T.eq("search.$tag 波特蘭 exact", idx.search("波特蘭", zh, 50, JAN).firstOrNull()?.let { it.entry.key to it.kind }, "c:portland" to MatchKind.EXACT)
        T.eq("search.$tag 波特兰 simp", first(idx.search("波特兰", zh, 50, JAN)), "c:portland")
        T.eq("search.$tag portland zone", W.indexA.byKey("c:portland")?.zoneId, "America/Los_Angeles")
        T.eq("search.$tag tokyo", first(idx.search("tokyo", en, 50, JAN)), tokyo)
        T.eq("search.$tag 東京", first(idx.search("東京", zh, 50, JAN)), tokyo)
        T.eq("search.$tag 东京", first(idx.search("东京", zh, 50, JAN)), tokyo)
        T.eq("search.$tag fullwidth tokyo", first(idx.search("ｔｏｋｙｏ", en, 50, JAN)), tokyo)
        T.eq("search.$tag TOKYO caps", first(idx.search("TOKYO", en, 50, JAN)), tokyo)
        T.eq("search.$tag 台北", first(idx.search("台北", zh, 50, JAN)), "tz:Asia/Taipei")
        T.eq("search.$tag 臺北 = 台北", keys(idx.search("臺北", zh, 50, JAN)), keys(idx.search("台北", zh, 50, JAN)))
        T.eq("search.$tag 台中", first(idx.search("台中", zh, 50, JAN)), "c:taichung")
        T.eq("search.$tag 臺中", first(idx.search("臺中", zh, 50, JAN)), "c:taichung")
        T.eq("search.$tag 臺南", first(idx.search("臺南", zh, 50, JAN)), "c:tainan")
        T.eq("search.$tag 新北", first(idx.search("新北", zh, 50, JAN)), "c:new-taipei")
        T.eq("search.$tag kaohsiung", first(idx.search("kaoh", en, 50, JAN)), "c:kaohsiung")

        val ist = idx.search("UTC+5:30", en, 50, JAN)
        T.check("search.$tag utc+5:30 all offset", ist.isNotEmpty() && ist.all { it.kind == MatchKind.OFFSET && off(it.entry, JAN) == 19800 }) { "$ist" }
        T.check("search.$tag utc+5:30 has kolkata+mumbai", keys(ist).containsAll(listOf("c:mumbai", "c:new-delhi")) &&
            keys(ist).any { it == "tz:Asia/Kolkata" || it == "tz:Asia/Calcutta" }) { "${keys(ist)}" }
        T.eq("search.$tag utc+5:30 first mumbai (rank)", first(ist), "c:mumbai")
        T.eq("search.$tag utc+5:30 matched label", ist.firstOrNull()?.matched, "UTC+5:30")
        val nf = idx.search("GMT-3:30", en, 50, JAN)
        T.check("search.$tag gmt-3:30 jan st johns offset", nf.any { it.entry.key == "tz:America/St_Johns" && it.kind == MatchKind.OFFSET }) { "$nf" }
        val nfj = idx.search("GMT-3:30", en, 50, JUL)
        T.check("search.$tag gmt-3:30 jul st johns standard", nfj.any { it.entry.key == "tz:America/St_Johns" && it.kind == MatchKind.OFFSET_STANDARD }) { "$nfj" }
        val p9 = idx.search("UTC+9", en, 50, JAN)
        T.eq("search.$tag utc+9 first tokyo", first(p9), tokyo)
        T.check("search.$tag utc+9 seoul osaka", keys(p9).containsAll(listOf("tz:Asia/Seoul", "c:osaka", "c:busan"))) { "${keys(p9)}" }
        T.check("search.$tag ＵＴＣ＋９ same", keys(idx.search("ＵＴＣ＋９", en, 50, JAN)) == keys(p9))
        T.check("search.$tag utc-8 jul la standard", idx.search("UTC-8", en, 50, JUL).any { it.entry.key == "c:portland" && it.kind == MatchKind.OFFSET_STANDARD })
        T.check("search.$tag utc-7 jul la offset", idx.search("UTC-7", en, 50, JUL).any { it.entry.key == "c:portland" && it.kind == MatchKind.OFFSET })
        val utc = idx.search("utc", en, 50, JAN)
        T.eq("search.$tag utc first", first(utc), "c:utc")
        T.check("search.$tag utc offset zero", utc.drop(1).all {
            it.kind.ordinal < MatchKind.COUNTRY.ordinal || (it.kind == MatchKind.OFFSET && off(it.entry, JAN) == 0) ||
                (it.kind == MatchKind.OFFSET_STANDARD && std(it.entry, JAN) == 0 && off(it.entry, JAN) != 0)
        }) { "$utc" }
        T.check("search.$tag utc has london offset", utc.any { it.entry.key == "tz:Europe/London" && it.kind == MatchKind.OFFSET })

        val jp = idx.search("Japan", en, 50, JAN)
        T.eq("search.$tag japan first", first(jp), tokyo)
        T.check("search.$tag japan all JP country", jp.all { it.entry.countryCode == "JP" && it.kind == MatchKind.COUNTRY }) { "$jp" }
        T.eq("search.$tag japan count", jp.size, 10)
        T.eq("search.$tag 日本 = japan", keys(idx.search("日本", zh, 50, JAN)).toSet(), keys(jp).toSet())
        T.eq("search.$tag jp code", keys(idx.search("jp", en, 50, JAN)).toSet(), keys(jp).toSet())
        val tw = idx.search("Taiwan", en, 50, JAN)
        T.eq("search.$tag taiwan first", first(tw), "tz:Asia/Taipei")
        T.eq("search.$tag taiwan count", tw.size, 13)
        T.eq("search.$tag 台灣", keys(idx.search("台灣", zh, 50, JAN)).toSet(), keys(tw).toSet())
        T.eq("search.$tag 臺灣", keys(idx.search("臺灣", zh, 50, JAN)).toSet(), keys(tw).toSet())
        val kr = idx.search("korea", en, 50, JAN)
        T.eq("search.$tag korea first", first(kr), "tz:Asia/Seoul")
        T.check("search.$tag korea has pyongyang", keys(kr).contains("tz:Asia/Pyongyang")) { "${keys(kr)}" }
        val us = idx.search("usa", en, 50, JAN).filter { it.kind == MatchKind.COUNTRY }
        T.eq("search.$tag usa first country hit", first(us), "tz:America/New_York")
        T.check("search.$tag usa country hits all US", us.isNotEmpty() && us.all { it.entry.countryCode == "US" }) { "$us" }
        T.check("search.$tag usa substring busan before country", idx.search("usa", en, 50, JAN).let { h ->
            h.indexOfFirst { it.entry.key == "c:busan" } in 0 until h.indexOfFirst { it.kind == MatchKind.COUNTRY } })
        val us2 = idx.search("united states", en, 50, JAN)
        T.eq("search.$tag united states first", first(us2), "tz:America/New_York")
        T.check("search.$tag united states all US", us2.all { it.entry.countryCode == "US" && it.kind == MatchKind.COUNTRY }) { "$us2" }

        T.eq("search.$tag zone id", idx.search("Asia/Tokyo", en, 50, JAN).firstOrNull()?.let { it.entry.key to it.kind }, tokyo to MatchKind.ZONE_ID)
        T.check("search.$tag zone id lists osaka", idx.search("Asia/Tokyo", en, 50, JAN).any { it.entry.key == "c:osaka" && it.kind == MatchKind.ZONE_PREFIX })
        T.eq("search.$tag zone id lower", first(idx.search("asia/tokyo", en, 50, JAN)), tokyo)
        T.eq("search.$tag zone id spaced", first(idx.search("asia tokyo", en, 50, JAN)), tokyo)
        val at = idx.search("asia/tok", en, 50, JAN)
        T.check("search.$tag zone prefix", keys(at).contains(tokyo) && at.all { it.entry.zoneId.startsWith("Asia/Tok") || it.kind.ordinal < MatchKind.ZONE_PREFIX.ordinal }) { "$at" }
        T.eq("search.$tag america/ limit", idx.search("america/", en, 50, JAN).size, 50)

        T.eq("search.$tag LA alias", first(idx.search("LA", en, 50, JAN)), "tz:America/Los_Angeles")
        T.eq("search.$tag NYC alias", first(idx.search("NYC", en, 50, JAN)), "tz:America/New_York")
        T.eq("search.$tag SF alias", first(idx.search("SF", en, 50, JAN)), "c:san-francisco")
        T.eq("search.$tag 洛杉磯", first(idx.search("洛杉磯", zh, 50, JAN)), "tz:America/Los_Angeles")
        T.eq("search.$tag krakow accent", first(idx.search("Kraków", en, 50, JAN)), "c:krakow")
        T.eq("search.$tag krakow plain", first(idx.search("krakow", en, 50, JAN)), "c:krakow")
        T.eq("search.$tag zurich accent", first(idx.search("Zürich", en, 50, JAN)), "tz:Europe/Zurich")
        T.eq("search.$tag brasilia", first(idx.search("brasilia", en, 50, JAN)), "c:brasilia")
        T.eq("search.$tag sao paulo", first(idx.search("São Paulo", en, 50, JAN)), "tz:America/Sao_Paulo")
        T.eq("search.$tag xi'an", first(idx.search("Xi'an", en, 50, JAN)), "c:xian")
        T.eq("search.$tag xian", first(idx.search("xian", en, 50, JAN)), "c:xian")
        T.eq("search.$tag york word prefix", idx.search("york", en, 50, JAN).firstOrNull()?.let { it.entry.key to it.kind }, "tz:America/New_York" to MatchKind.WORD_PREFIX)
        T.eq("search.$tag new-york", first(idx.search("new-york", en, 50, JAN)), "tz:America/New_York")
        T.eq("search.$tag st johns", first(idx.search("st johns", en, 50, JAN)), "tz:America/St_Johns")
        T.eq("search.$tag 悉尼 alias", first(idx.search("悉尼", zh, 50, JAN)), "tz:Australia/Sydney")
        T.eq("search.$tag 雪梨", first(idx.search("雪梨", zh, 50, JAN)), "tz:Australia/Sydney")
        T.eq("search.$tag 广州", first(idx.search("广州", zh, 50, JAN)), "c:guangzhou")
        T.eq("search.$tag 纽约", first(idx.search("纽约", zh, 50, JAN)), "tz:America/New_York")
        T.eq("search.$tag 伦敦", first(idx.search("伦敦", zh, 50, JAN)), "tz:Europe/London")
        T.eq("search.$tag bombay", first(idx.search("bombay", en, 50, JAN)), "c:mumbai")
        T.eq("search.$tag okinawa", first(idx.search("沖繩", zh, 50, JAN)), "c:okinawa")
        T.eq("search.$tag substring", idx.search("ngel", en, 50, JAN).firstOrNull()?.let { it.entry.key to it.kind }, "tz:America/Los_Angeles" to MatchKind.SUBSTRING)

        val pop = idx.search("", en, 50, JAN)
        T.eq("search.$tag blank popular kind", pop.all { it.kind == MatchKind.POPULAR }, true)
        T.eq("search.$tag blank first london", first(pop), "tz:Europe/London")
        T.eq("search.$tag blank size", pop.size, 50)
        T.check("search.$tag blank rank desc", pop.zipWithNext().all { (a, b) -> a.entry.rank >= b.entry.rank })
        T.eq("search.$tag spaces popular", keys(idx.search("   ", en, 50, JAN)), keys(pop))
        T.eq("search.$tag limit 0", idx.search("tokyo", en, 0, JAN).size, 0)
        T.eq("search.$tag limit -1", idx.search("", en, -1, JAN).size, 0)
        T.eq("search.$tag limit 5", idx.search("a", en, 5, JAN).size, 5)
        T.eq("search.$tag nonsense", idx.search("zzqxj", en, 50, JAN).size, 0)
        T.check("search.$tag limit prefix", keys(idx.search("san", en, 7, JAN)) == keys(idx.search("san", en, 500, JAN)).take(7))
        T.check("search.$tag no dup keys", idx.search("a", en, 1000, JAN).let { h -> h.map { it.entry.key }.toSet().size == h.size })
    }

    private fun off(e: CityEntry, at: Long): Int = ZoneId.of(e.zoneId).rules.getOffset(Instant.ofEpochMilli(at)).totalSeconds
    private fun std(e: CityEntry, at: Long): Int = ZoneId.of(e.zoneId).rules.getStandardOffset(Instant.ofEpochMilli(at)).totalSeconds

    /** Cases that depend on ICU's real names (catalogue B only). */
    private fun phoneOnly() {
        val b = W.indexB
        val sd = b.search("聖地牙哥", CityEntry.ZH, 50, JAN)
        T.check("searchB 聖地牙哥 both san diego + santiago", keys(sd).containsAll(listOf("c:san-diego", "tz:America/Santiago"))) { "${keys(sd)}" }
        T.eq("searchB 首爾", first(b.search("首爾", CityEntry.ZH, 50, JAN)), "tz:Asia/Seoul")
        T.eq("searchB kolkata", first(b.search("kolkata", CityEntry.EN, 50, JAN)), "tz:Asia/Calcutta")
        T.eq("searchB calcutta alias", first(b.search("calcutta", CityEntry.EN, 50, JAN)), "tz:Asia/Calcutta")
        T.eq("searchB saigon alias", first(b.search("saigon", CityEntry.EN, 50, JAN)), "tz:Asia/Saigon")
        T.eq("searchB kiev alias", first(b.search("kiev", CityEntry.EN, 50, JAN)), "tz:Europe/Kiev")
        T.eq("searchB honolulu 檀香山", first(b.search("檀香山", CityEntry.ZH, 50, JAN)), "tz:Pacific/Honolulu")
        T.eq("searchB hawaii alias", first(b.search("hawaii", CityEntry.EN, 50, JAN)), "tz:Pacific/Honolulu")
        T.eq("searchB rank twin calcutta", b.byKey("tz:Asia/Calcutta")?.rank, 80)
        T.eq("searchB home kolkata -> calcutta", b.homeEntry("Asia/Kolkata").key, "tz:Asia/Calcutta")
        T.eq("searchB home taipei", b.homeEntry("Asia/Taipei").name(CityEntry.ZH), "台北")
        T.eq("searchB dropped", b.dropped, 0)
    }

    private fun api() {
        val a = W.indexA
        T.eq("api byKey portland", a.byKey("c:portland")?.name(CityEntry.ZH), "波特蘭")
        T.eq("api byKey unknown curated", a.byKey("c:atlantis"), null)
        T.eq("api byKey tokyo", a.byKey("tz:Asia/Tokyo")?.zoneId, "Asia/Tokyo")
        T.eq("api resolve unknown zone", a.resolve("tz:Mars/Base"), null)
        T.eq("api resolve unknown curated", a.resolve("c:gone"), null)
        T.eq("api resolve link zone", a.resolve("tz:Asia/Calcutta")?.let { it.key to it.name(CityEntry.EN) }, "tz:Asia/Calcutta" to "Calcutta")
        T.eq("api resolve garbage", a.resolve("xyz"), null)
        T.eq("api home la", a.homeEntry("America/Los_Angeles").key, "tz:America/Los_Angeles")
        T.eq("api home la pref portland", a.homeEntry("America/Los_Angeles", "c:portland").key, "c:portland")
        T.eq("api home la pref unknown", a.homeEntry("America/Los_Angeles", "c:nowhere").key, "tz:America/Los_Angeles")
        T.eq("api home tokyo pref portland ignored", a.homeEntry("Asia/Tokyo", "c:portland").key, "tz:Asia/Tokyo")
        T.eq("api home us/pacific pref portland", a.homeEntry("US/Pacific", "c:portland").key, "c:portland")
        T.eq("api home us/pacific", a.homeEntry("US/Pacific").key, "tz:America/Los_Angeles")
        T.eq("api home utc", a.homeEntry("UTC").key, "c:utc")
        T.eq("api home etc", a.homeEntry("Etc/GMT+5").let { it.key to it.name(CityEntry.EN) }, "tz:Etc/GMT+5" to "GMT+5")
        T.eq("api home invalid", a.homeEntry("Not/AZone").key, "tz:Not/AZone")
        T.eq("api entry name fallback", CityEntry("tz:X/Y_Z", "America/Los_Angeles", emptyMap(), emptyMap(), "", 0).name(CityEntry.ZH), "Los Angeles")
        T.eq("api entry zh falls back to en", CityEntry("tz:A/B", "UTC", mapOf(CityEntry.EN to listOf("Bee")), emptyMap(), "", 0).name(CityEntry.ZH), "Bee")
        T.eq("api entry country fallback", CityEntry("tz:A/B", "UTC", emptyMap(), mapOf(CityEntry.EN to "Land"), "", 0).countryName(CityEntry.ZH), "Land")
        T.eq("api curated flags", a.byKey("c:portland")?.let { it.isCurated to it.isTz }, true to false)
        T.eq("api country zh", a.byKey("c:taichung")?.countryName(CityEntry.ZH)?.let { CityFold.fold(it) }, "台灣")
        T.eq("api country en", a.byKey("c:osaka")?.countryName(CityEntry.EN), "Japan")
        T.eq("api default country en", CuratedCities.defaultCountryName("TW", CityEntry.EN), "Taiwan")
        T.eq("api default country empty", CuratedCities.defaultCountryName("", CityEntry.EN), "")
        T.eq("api default country ill-formed", CuratedCities.defaultCountryName("1x", CityEntry.ZH), "")
        T.eq("api A dropped", a.dropped, 0)
    }

    /** Small hand-built indexes: rank/kind ordering, duplicates, dropped rows. */
    private fun synthetic() {
        fun e(key: String, zone: String, name: String, rank: Int, zh: String? = null) =
            CityEntry(key, zone, if (zh == null) mapOf(CityEntry.EN to listOf(name)) else mapOf(CityEntry.EN to listOf(name), CityEntry.ZH to listOf(zh)), emptyMap(), "", rank)
        val idx = CityIndex(listOf(
            e("c:abc", "Asia/Tokyo", "Abc", 0), e("c:abcdef", "Asia/Tokyo", "Abcdef", 100), e("c:abcxy", "Asia/Tokyo", "Abcxy", 50),
            e("c:abczz", "Asia/Tokyo", "Abczz", 50), e("c:dup", "Asia/Tokyo", "Dup", 1), e("c:dup", "Asia/Tokyo", "Dup2", 1),
            e("c:badzone", "Mars/Base", "Bad", 1), e("", "Asia/Tokyo", "Blank", 1),
        ))
        T.eq("syn dropped", idx.dropped, 2 + 1)
        T.eq("syn kind beats rank", keys(idx.search("abc", CityEntry.EN, 50, JAN)), listOf("c:abc", "c:abcdef", "c:abcxy", "c:abczz"))
        val mon = CityIndex(listOf(
            e("tz:America/Montreal", "America/Montreal", "Montreal", 0), e("c:montreal", "America/Toronto", "Montreal", 80, "蒙特婁"),
            e("tz:America/Toronto", "America/Toronto", "Toronto", 88),
        ))
        val mh = mon.search("montreal", CityEntry.EN, 50, JAN)
        T.eq("syn montreal dedupe", keys(mh), listOf("c:montreal"))
        val other = CityIndex(listOf(e("c:a", "America/Los_Angeles", "Same", 5), e("c:b", "Asia/Tokyo", "Same", 4)))
        T.eq("syn same name diff rules both", keys(other.search("same", CityEntry.EN, 50, JAN)), listOf("c:a", "c:b"))
        val empty = CityIndex(emptyList())
        T.eq("syn empty index", Pair(empty.search("tokyo").size, empty.search("").size), Pair(0, 0))
        T.eq("syn empty home synthetic", empty.homeEntry("Asia/Tokyo").name(CityEntry.EN), "Tokyo")
        T.eq("syn long query", idx.search("a".repeat(500), CityEntry.EN, 50, JAN).size, 0)
    }
}
