package com.lulabs.wakelu.clocks.rt

import android.content.Context
import android.icu.text.LocaleDisplayNames
import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import android.icu.util.ULocale
import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityExtras
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.CuratedCities
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks", lane E2: the on-phone city catalogue (the only Android file of the world-clock core).
 *
 * Built from the phone's own ICU / CLDR data (android.icu, API 24+; minSdk 31) — nothing is bundled, nothing is
 * downloaded, no permission is needed:
 *  - one "tz:<id>" entry per canonical tz LOCATION (TimeZone.getAvailableIDs(CANONICAL_LOCATION, null, null); ICU's
 *    canonical ids are the CLDR ones, e.g. Asia/Calcutta, Asia/Saigon, Europe/Kiev — stable across Android releases,
 *    so the keys are safe in backups);
 *  - English + Traditional Chinese (Taiwan) names from TimeZoneNames.getExemplarLocationName (falls back to the id's
 *    city part when ICU returns null);
 *  - the country from TimeZone.getRegion(id) ("001" and other non-country regions -> no country) and its names from
 *    LocaleDisplayNames;
 *  - rank from CityExtras.rankForZone; plus every CuratedCities row ("c:<slug>").
 * Ids java.time cannot resolve on this phone are skipped (CityIndex would drop them anyway).
 *
 * Threading: the first call does ~420 ICU lookups (tens of ms): call [entries] / [index] / [homeEntry] off the main
 * thread (e.g. Dispatchers.Default / a background executor); later calls return the cached result. Thread-safe.
 */
object CityCatalog {
    @Volatile private var cachedEntries: List<CityEntry>? = null
    @Volatile private var cachedIndex: CityIndex? = null
    private val lock = Any()

    /** Every searchable city (ICU exemplars + curated rows), cached for the process. Call off the main thread. */
    fun entries(@Suppress("UNUSED_PARAMETER") ctx: Context): List<CityEntry> {
        cachedEntries?.let { return it }
        synchronized(lock) {
            cachedEntries?.let { return it }
            val built = build()
            cachedEntries = built
            return built
        }
    }

    /** The search index over [entries], cached for the process. Call off the main thread. */
    fun index(ctx: Context): CityIndex {
        cachedIndex?.let { return it }
        val e = entries(ctx)
        synchronized(lock) {
            cachedIndex?.let { return it }
            val built = CityIndex(e)
            cachedIndex = built
            return built
        }
    }

    /**
     * The city to show as "home" for the phone's zone (default: the current system zone), honouring the user's own
     * pick [preferredKey] when it follows the same zone (see CityIndex.homeEntry). The zone id is first mapped to its
     * ICU canonical id (Asia/Kolkata -> Asia/Calcutta) so it finds the "tz:" key. Never null. Call off the main thread.
     */
    fun homeEntry(ctx: Context, zone: ZoneId = ZoneId.systemDefault(), preferredKey: String? = null): CityEntry =
        index(ctx).homeEntry(canonicalId(zone.id), preferredKey)

    /** ICU's canonical (CLDR) id for [id] ("Asia/Kolkata" -> "Asia/Calcutta"), or [id] itself if ICU doesn't know it. */
    fun canonicalId(id: String): String = try { TimeZone.getCanonicalID(id) ?: id } catch (t: Exception) { id }

    /** The "tz:" key for a zone id, canonicalised the same way the catalogue builds its keys. */
    fun tzKeyFor(zone: ZoneId): String = CityEntry.tzKey(canonicalId(zone.id))

    private fun build(): List<CityEntry> {
        val zhLocale = ULocale("zh_Hant_TW")
        val namesEn = TimeZoneNames.getInstance(ULocale.ENGLISH)
        val namesZh = TimeZoneNames.getInstance(zhLocale)
        val regionEn = LocaleDisplayNames.getInstance(ULocale.ENGLISH)
        val regionZh = LocaleDisplayNames.getInstance(zhLocale)
        val countryCache = HashMap<String, Map<String, String>>()
        fun countryNames(code: String): Map<String, String> = countryCache.getOrPut(code) {
            val m = HashMap<String, String>(2)
            regionName(regionEn, code)?.let { m[CityEntry.EN] = it }
            regionName(regionZh, code)?.let { m[CityEntry.ZH] = it }
            m
        }

        val out = ArrayList<CityEntry>(500)
        val ids = try {
            TimeZone.getAvailableIDs(TimeZone.SystemTimeZoneType.CANONICAL_LOCATION, null, null)
        } catch (t: Exception) {
            emptySet<String>()
        }
        for (id in ids.sorted()) {
            if (!javaTimeKnows(id)) continue
            val fallback = CityEntry.zoneCityPart(id)
            val en = CityExtras.enName(id, exemplar(namesEn, id) ?: fallback)   // P2-N5: "São Paulo"
            val zh = exemplar(namesZh, id)
            val names = HashMap<String, List<String>>(2)
            names[CityEntry.EN] = listOf(en)
            if (zh != null && zh != en) names[CityEntry.ZH] = listOf(zh)
            val region = try { TimeZone.getRegion(id) } catch (t: Exception) { "001" }
            val code = if (region.length == 2 && region.all { it in 'A'..'Z' }) region else ""
            out += CityEntry(
                key = CityEntry.tzKey(id),
                zoneId = id,
                names = names,
                country = if (code.isEmpty()) emptyMap() else countryNames(code),
                countryCode = code,
                rank = CityExtras.rankForZone(id),
            )
        }
        out += CuratedCities.entries { code, lang -> countryNames(code)[lang] ?: "" }
        return out
    }

    private fun exemplar(names: TimeZoneNames, id: String): String? =
        try { names.getExemplarLocationName(id)?.takeIf { it.isNotBlank() } } catch (t: Exception) { null }

    private fun regionName(names: LocaleDisplayNames, code: String): String? =
        try { names.regionDisplayName(code)?.takeIf { it.isNotBlank() && it != code } } catch (t: Exception) { null }

    private fun javaTimeKnows(id: String): Boolean = try { ZoneId.of(id); true } catch (t: Exception) { false }
}
