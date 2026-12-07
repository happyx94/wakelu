package com.lulabs.wakelu.clocks.world

/*
 * Wakelu 0.4 "Clocks", lane E2: the city catalogue entry + search result types. PURE KOTLIN.
 *
 * Keys are STABLE FOREVER (they go into backups and the world-clock list):
 *  - "tz:<zoneId>" — an ICU exemplar city (one per canonical tz location; on Android the id is ICU's CLDR canonical id,
 *    e.g. "tz:Asia/Calcutta", which CLDR never renames);
 *  - "c:<slug>"    — a curated city from CuratedCities (slug = [a-z0-9-]+; never reused for another city).
 * An unknown key (a backup made by a newer catalogue) resolves to null in CityIndex.byKey; for a "tz:" key the UI keeps
 * the zone (CityIndex.resolve builds a fallback entry from the zone id).
 */

/**
 * One searchable city.
 * @property key stable id ("tz:<zoneId>" or "c:<slug>").
 * @property zoneId the tz id whose rules the city follows (java.time ZoneId.of(zoneId) must work).
 * @property names display names per language ([EN], [ZH]); the first name of a language is its display name. Search
 *   matches every name of every language (plus aliases from CityExtras).
 * @property country country display name per language ([EN], [ZH]); may be empty for non-country zones.
 * @property countryCode ISO 3166 alpha-2 region ("" when unknown / not a country).
 * @property rank prominence (bigger = more prominent); breaks search ties and orders the empty-query list. 0 = default.
 */
data class CityEntry(
    val key: String,
    val zoneId: String,
    val names: Map<String, List<String>>,
    val country: Map<String, String>,
    val countryCode: String,
    val rank: Int,
) {
    /** Display name in [lang] (falls back to English, then any name, then the zone id's city part). */
    fun name(lang: String): String =
        names[lang]?.firstOrNull { it.isNotBlank() }
            ?: names[EN]?.firstOrNull { it.isNotBlank() }
            ?: names.values.asSequence().flatten().firstOrNull { it.isNotBlank() }
            ?: zoneCityPart(zoneId)

    /** Country display name in [lang] (falls back to English, then ""). */
    fun countryName(lang: String): String = country[lang]?.takeIf { it.isNotBlank() } ?: country[EN] ?: ""

    /** True for a curated ("c:") entry. */
    val isCurated: Boolean get() = key.startsWith(CURATED_PREFIX)

    /** True for an ICU exemplar ("tz:") entry. */
    val isTz: Boolean get() = key.startsWith(TZ_PREFIX)

    companion object {
        /** Language code for English names. */
        const val EN = "en"
        /** Language code for Traditional Chinese (Taiwan) names. */
        const val ZH = "zh"
        const val TZ_PREFIX = "tz:"
        const val CURATED_PREFIX = "c:"

        /** The key of the ICU exemplar entry for [zoneId]. */
        fun tzKey(zoneId: String): String = TZ_PREFIX + zoneId

        /** The key of the curated city [slug]. */
        fun curatedKey(slug: String): String = CURATED_PREFIX + slug

        /** "America/Argentina/Buenos_Aires" -> "Buenos Aires"; "UTC" -> "UTC". */
        fun zoneCityPart(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')
    }
}

/**
 * How a search result matched, in ranking order (earlier = better). Results sort by kind, then rank (desc), then
 * display name, then key.
 */
enum class MatchKind {
    /** A name equals the query (after folding). */
    EXACT,
    /** The query is the entry's own tz id ("Asia/Tokyo" -> the Tokyo exemplar). */
    ZONE_ID,
    /** A name starts with the query. */
    PREFIX,
    /** A later word of a name starts with the query ("york" -> New York). */
    WORD_PREFIX,
    /** A name contains the query. */
    SUBSTRING,
    /** Another city in the exact zone typed, or a zone id starting with a typed "Area/Pre…" path. */
    ZONE_PREFIX,
    /** The query is (the start of) the entry's country name or its 2-letter code ("Japan", 「日本」, "jp"). */
    COUNTRY,
    /** The query is a UTC offset ("UTC+9") equal to the entry's offset now. */
    OFFSET,
    /** The query is a UTC offset equal to the entry's STANDARD offset now (e.g. "UTC-8" for LA in summer). */
    OFFSET_STANDARD,
    /** Empty query: the prominent-cities list. */
    POPULAR,
}

/**
 * One search result.
 * @property entry the city.
 * @property kind how it matched.
 * @property matched the name / alias / country / zone id that matched (as written in the catalogue), for highlighting.
 */
data class CityHit(val entry: CityEntry, val kind: MatchKind, val matched: String)
