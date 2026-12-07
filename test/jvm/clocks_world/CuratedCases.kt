package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityExtras
import com.lulabs.wakelu.clocks.world.CityFold
import com.lulabs.wakelu.clocks.world.CuratedCities
import java.time.ZoneId
import java.util.Locale

/*
 * Curated-table checks. "Not an exemplar" method (no android.icu on the JVM):
 *  (1) no curated English name (folded, compact) equals the city part of ANY id in ZoneId.getAvailableZoneIds() —
 *      canonical zones AND every backward link — except the documented link-only names (Montreal, Tel Aviv, Chongqing,
 *      Harbin, Canberra): each of those must be a tzdb backward link whose target has rules identical to the curated
 *      zone, must NOT be a zone.tab location, and must NOT be an ICU exemplar in the ICU 74 fixture;
 *  (2) no curated English name equals an ICU 74 (CLDR 44) English exemplar name, and no curated zh name equals an ICU 74
 *      zh-TW exemplar name — except San Diego 聖地牙哥 = America/Santiago's zh-TW exemplar (documented: different rules,
 *      both are shown with their country).
 */
object CuratedCases {
    private val LINK_ONLY = mapOf(
        "montreal" to "America/Montreal", "tel-aviv" to "Asia/Tel_Aviv", "chongqing" to "Asia/Chongqing",
        "harbin" to "Asia/Harbin", "canberra" to "Australia/Canberra",
    )
    private val ZH_COLLISION_OK = setOf("san-diego")

    fun run() {
        val all = CuratedCities.ALL
        val cities = CuratedCities.CITIES
        T.check("cur count >= 80", cities.size >= 80) { "${cities.size}" }
        T.eq("cur utc row is the only non-city", all.size - cities.size, 1)
        T.eq("cur slugs unique", all.map { it.slug }.toSet().size, all.size)
        T.check("cur slug pattern", all.all { Regex("[a-z0-9-]+").matches(it.slug) }) { all.filterNot { Regex("[a-z0-9-]+").matches(it.slug) }.toString() }
        val badZones = all.filter { r -> try { ZoneId.of(r.zoneId); false } catch (e: Exception) { true } }
        T.check("cur zones exist in tzdb", badZones.isEmpty()) { badZones.map { it.slug }.toString() }
        T.check("cur zones are canonical tzdb ids", cities.none { W.links.containsKey(it.zoneId) && !W.zoneTab.containsKey(it.zoneId) }) {
            cities.filter { W.links.containsKey(it.zoneId) && !W.zoneTab.containsKey(it.zoneId) }.map { it.slug + "=" + it.zoneId }.toString()
        }
        T.check("cur ranks 0..100", all.all { it.rank in 0..100 })
        T.check("cur en/zh non-blank", all.all { it.en.isNotBlank() && it.zh.isNotBlank() })
        val simp = CityFold.foldedHanSources
        val simpRows = all.filter { r -> r.zh.any { it in simp } }
        T.check("cur zh has no simplified chars", simpRows.isEmpty()) { simpRows.map { it.slug + "=" + it.zh }.toString() }
        val iso = Locale.getISOCountries().toSet()
        T.check("cur country codes ISO", cities.all { it.countryCode in iso }) { cities.filter { it.countryCode !in iso }.map { it.slug }.toString() }
        val ccBad = cities.filter { W.countryOf(it.zoneId) != it.countryCode }
        T.check("cur country matches zone.tab", ccBad.isEmpty()) { ccBad.map { "${it.slug}:${it.countryCode}/${W.countryOf(it.zoneId)}" }.toString() }

        // (1) tzdb exemplar check.
        val segs = HashMap<String, String>()
        for (id in ZoneId.getAvailableZoneIds()) segs[CityFold.compact(CityEntry.zoneCityPart(id))] = id
        val hits = cities.filter { segs.containsKey(CityFold.compact(it.en)) }
        T.eq("cur exemplar collisions = documented link-only set", hits.map { it.slug }.toSet(), LINK_ONLY.keys)
        for ((slug, linkId) in LINK_ONLY) {
            val row = cities.firstOrNull { it.slug == slug }
            val target = W.links[linkId]
            T.check("cur link-only $slug is a backward link", row != null && target != null && !W.zoneTab.containsKey(linkId)) { "row=$row target=$target" }
            T.check("cur link-only $slug same rules", row != null && ZoneId.of(linkId).rules == ZoneId.of(row.zoneId).rules)
            T.check("cur link-only $slug not ICU exemplar", !W.icu.containsKey(linkId) &&
                W.icu.values.none { CityFold.compact(it.first) == CityFold.compact(row?.en ?: "") })
        }
        // (2) ICU 74 exemplar check.
        val icuEn = W.icu.values.map { CityFold.compact(it.first) }.toSet()
        val icuZh = HashMap<String, String>()
        for ((id, n) in W.icu) icuZh[CityFold.compact(n.second)] = id
        val enHits = cities.filter { CityFold.compact(it.en) in icuEn }
        T.check("cur no ICU EN exemplar collision", enHits.isEmpty()) { enHits.map { it.slug }.toString() }
        val zhHits = cities.filter { icuZh.containsKey(CityFold.compact(it.zh)) }.map { it.slug }.toSet()
        T.eq("cur ICU zh collisions = documented", zhHits, ZH_COLLISION_OK)
        T.eq("cur san diego vs santiago zh", icuZh[CityFold.compact("聖地牙哥")], "America/Santiago")
        T.eq("cur ICU fixture rows", W.icu.size, 418)
        val icuBad = W.icu.keys.filter { id -> try { ZoneId.of(id); false } catch (e: Exception) { true } }
        T.check("cur ICU fixture ids known to java.time", icuBad.isEmpty()) { icuBad.toString() }

        // Spot rows from the task / RESEARCH Q7.
        val portland = cities.first { it.slug == "portland" }
        T.eq("cur portland", Triple(portland.zoneId, portland.zh, portland.countryCode), Triple("America/Los_Angeles", "波特蘭", "US"))
        for ((slug, zh) in listOf("san-francisco" to "舊金山", "washington-dc" to "華盛頓特區", "boston" to "波士頓", "kaohsiung" to "高雄",
            "taichung" to "台中", "osaka" to "大阪", "kyoto" to "京都", "mumbai" to "孟買", "calgary" to "卡加利", "hanoi" to "河內")) {
            T.eq("cur zh $slug", cities.firstOrNull { it.slug == slug }?.zh, zh)
        }
        T.eq("cur calgary zone", cities.first { it.slug == "calgary" }.zoneId, "America/Edmonton")
        T.eq("cur hanoi zone", cities.first { it.slug == "hanoi" }.zoneId, "Asia/Ho_Chi_Minh")
        T.eq("cur doha zone", cities.first { it.slug == "doha" }.zoneId, "Asia/Qatar")
        T.eq("cur bali zone", cities.first { it.slug == "bali" }.zoneId, "Asia/Makassar")
        T.eq("cur entries size", CuratedCities.entries().size, all.size)
        T.eq("cur byKey", CuratedCities.byKey("c:portland")?.en, "Portland")
        T.eq("cur key format", portland.key, "c:portland")

        // CityExtras tables.
        val rankBad = CityExtras.rankedZoneIds.filter { id -> try { ZoneId.of(id); false } catch (e: Exception) { true } }
        T.check("extras rank zones valid", rankBad.isEmpty()) { rankBad.toString() }
        val aliasBad = CityExtras.aliasedZoneIds.filter { id -> try { ZoneId.of(id); false } catch (e: Exception) { true } }
        T.check("extras alias zones valid", aliasBad.isEmpty()) { aliasBad.toString() }
        val twinBad = CityExtras.CLDR_TWINS.filter { (a, b) -> try { ZoneId.of(a).rules != ZoneId.of(b).rules } catch (e: Exception) { true } }
        T.check("extras CLDR twins same rules", twinBad.isEmpty()) { twinBad.toString() }
        T.check("extras CLDR twins are ICU ids", CityExtras.CLDR_TWINS.values.filter { it in W.icu }.size >= 10) {
            CityExtras.CLDR_TWINS.values.filter { it !in W.icu }.toString()
        }
        val rankedNotInCatalogue = CityExtras.rankedZoneIds.filter { !W.zoneTab.containsKey(it) && !W.icu.containsKey(it) }
        T.check("extras ranked ids are zone.tab or ICU locations", rankedNotInCatalogue.isEmpty()) { rankedNotInCatalogue.toString() }
        T.eq("extras rank tokyo", CityExtras.rankForZone("Asia/Tokyo"), 99)
        T.eq("extras rank unknown", CityExtras.rankForZone("Antarctica/Troll"), 0)
        T.eq("extras rank twin", CityExtras.rankForZone("Asia/Saigon"), CityExtras.rankForZone("Asia/Ho_Chi_Minh"))
        T.eq("extras country alias US", CityExtras.countryAliases("US").contains("USA"), true)
        T.eq("extras country alias none", CityExtras.countryAliases("ZZ"), emptyList<String>())
    }
}
