package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityExtras
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.CuratedCities
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.BufferedInputStream
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.ZoneOffset

/* Lane E2 test harness: uniquely named cases, failures collected (never stops at the first). */
object T {
    var cases = 0
    var passed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        cases++
        if (!names.add(name)) { failures += "DUPLICATE CASE NAME $name"; return }
        if (ok) passed++ else failures += "$name: ${detail()}"
    }

    fun test(name: String, body: () -> Boolean) {
        val r = try { body() } catch (t: Throwable) { check(name, false) { "threw $t" }; return }
        check(name, r)
    }

    fun <A> eq(name: String, actual: A, expected: A) = check(name, actual == expected) { "expected <$expected> got <$actual>" }

    /** Runs [body]; an exception becomes a failed case named [name]. */
    fun guard(name: String, body: () -> Unit) {
        try { body() } catch (t: Throwable) { check(name, false) { "threw $t" } }
    }
}

/** Instants, zones and the two JVM test catalogues. */
object W {
    val LA: ZoneId = ZoneId.of("America/Los_Angeles")
    val TPE: ZoneId = ZoneId.of("Asia/Taipei")
    val UTC: ZoneId = ZoneId.of("UTC")
    const val MIN = 60_000L
    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L

    fun z(id: String): ZoneId = ZoneId.of(id)

    /** UTC instant in epoch ms. */
    fun u(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0, ms: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, s, ms * 1_000_000, ZoneOffset.UTC).toInstant().toEpochMilli()

    /** The tzdb backward links of the running JDK (alias -> target), parsed from $java.home/lib/tzdb.dat. */
    val links: Map<String, String> by lazy { readTzdbLinks() }

    /** tzdb version string of the running JDK (e.g. "2026e"), or "?" */
    var tzdbVersion = "?"
        private set

    private fun readTzdbLinks(): Map<String, String> {
        val f = File(System.getProperty("java.home"), "lib/tzdb.dat")
        if (!f.exists()) return emptyMap()
        DataInputStream(BufferedInputStream(FileInputStream(f))).use { dis ->
            if (dis.readByte().toInt() != 1) return emptyMap()
            dis.readUTF() // "TZDB"
            val versionCount = dis.readShort().toInt()
            val versions = (0 until versionCount).map { dis.readUTF() }
            tzdbVersion = versions.joinToString(",")
            val regions = Array(dis.readShort().toInt()) { dis.readUTF() }
            val ruleCount = dis.readShort().toInt()
            repeat(ruleCount) { val n = dis.readShort().toInt() and 0xffff; dis.readFully(ByteArray(n)) }
            repeat(versionCount) { val n = dis.readShort().toInt(); repeat(n) { dis.readShort(); dis.readShort() } }
            val out = HashMap<String, String>()
            val aliasCount = dis.readShort().toInt()
            repeat(aliasCount) {
                val a = regions[dis.readShort().toInt() and 0xffff]
                val b = regions[dis.readShort().toInt() and 0xffff]
                out[a] = b
            }
            return out
        }
    }

    /** zone.tab: zone -> country code. */
    val zoneTab: Map<String, String> by lazy {
        val m = LinkedHashMap<String, String>()
        for (line in Fixtures.ZONE_TAB.split('\n')) {
            val p = line.split('\t'); if (p.size == 2) m[p[1]] = p[0]
        }
        m
    }

    /** ICU 74 fixture rows: cldrId -> (en, zh). */
    val icu: Map<String, Pair<String, String>> by lazy {
        val m = LinkedHashMap<String, Pair<String, String>>()
        for (line in Fixtures.ICU74.split('\n')) {
            val p = line.split('\t'); if (p.size == 3) m[p[0]] = Pair(p[1], p[2])
        }
        m
    }

    private val twinsBack: Map<String, String> by lazy { CityExtras.CLDR_TWINS.entries.associate { it.value to it.key } }

    /** Country of a zone id via zone.tab, following tzdb links / CLDR twins. */
    fun countryOf(id: String): String {
        zoneTab[id]?.let { return it }
        links[id]?.let { t -> zoneTab[t]?.let { return it } }
        twinsBack[id]?.let { t -> zoneTab[t]?.let { return it } }
        return ""
    }

    private val AREAS = setOf("Africa", "America", "Antarctica", "Arctic", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

    fun countryNames(code: String): Map<String, String> {
        if (code.isEmpty()) return emptyMap()
        val m = HashMap<String, String>()
        val en = CuratedCities.defaultCountryName(code, CityEntry.EN)
        val zh = CuratedCities.defaultCountryName(code, CityEntry.ZH)
        if (en.isNotEmpty()) m[CityEntry.EN] = en
        if (zh.isNotEmpty()) m[CityEntry.ZH] = zh
        return m
    }

    private fun curated(): List<CityEntry> = CuratedCities.entries()

    /**
     * Catalogue A (the task's "tzdb" catalogue): every Area/City id of ZoneId.getAvailableZoneIds() that is a zone.tab
     * location or not a backward link (drops US/Pacific, Asia/Calcutta, America/Montreal …; keeps per-country locations
     * like Europe/Amsterdam that tzdb 2022+ made links); EN name = last path segment ("_" -> space), ZH name from the
     * ICU 74 fixture when it has the zone (directly or via its CLDR twin); + every curated row.
     */
    val catalogueA: List<CityEntry> by lazy {
        val out = ArrayList<CityEntry>()
        for (id in ZoneId.getAvailableZoneIds().sorted()) {
            val area = id.substringBefore('/', "")
            if (area !in AREAS) continue
            if (links.containsKey(id) && !zoneTab.containsKey(id)) continue
            val en = CityEntry.zoneCityPart(id)
            val zh = icu[id]?.second ?: CityExtras.CLDR_TWINS[id]?.let { icu[it]?.second }
            val names = HashMap<String, List<String>>()
            names[CityEntry.EN] = listOf(en)
            if (zh != null) names[CityEntry.ZH] = listOf(zh)
            val cc = countryOf(id)
            out += CityEntry(CityEntry.tzKey(id), id, names, countryNames(cc), cc, CityExtras.rankForZone(id))
        }
        out += curated()
        out
    }

    /** Catalogue B (phone-like): the 418 ICU 74 canonical locations with ICU's EN / zh-TW names + every curated row. */
    val catalogueB: List<CityEntry> by lazy {
        val out = ArrayList<CityEntry>()
        for ((id, n) in icu) {
            val names = HashMap<String, List<String>>()
            names[CityEntry.EN] = listOf(n.first)
            if (n.second != n.first) names[CityEntry.ZH] = listOf(n.second)
            val cc = countryOf(id)
            out += CityEntry(CityEntry.tzKey(id), id, names, countryNames(cc), cc, CityExtras.rankForZone(id))
        }
        out += curated()
        out
    }

    val indexA: CityIndex by lazy { CityIndex(catalogueA) }
    val indexB: CityIndex by lazy { CityIndex(catalogueB) }
}
