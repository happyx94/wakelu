package com.lulabs.wakelu.clocks.world

import java.time.Instant
import java.time.ZoneId
import java.time.zone.ZoneRules

/*
 * Wakelu 0.4 "Clocks", lane E2: the on-device city search index. PURE KOTLIN (java.time only).
 *
 * Built once from the catalogue (Android: clocks.rt.CityCatalog = ICU exemplar cities + CuratedCities; JVM tests: tzdb
 * ids + CuratedCities). Every name, alias and country name is folded once at construction (CityFold); a search folds
 * the query once and scans the ~550 entries (microseconds), so it is safe to run on every keystroke.
 *
 * search(query, lang, limit, now):
 *  - names of ALL languages + aliases (CityExtras) match regardless of `lang`; `lang` picks the display name used for
 *    tie-breaking and duplicate detection;
 *  - ranking: EXACT > ZONE_ID > PREFIX > WORD_PREFIX > SUBSTRING > ZONE_PREFIX > COUNTRY > OFFSET > OFFSET_STANDARD
 *    (see MatchKind), ties by rank (desc), then display name, then key;
 *  - "Asia/Tokyo" (any case, "/" or "_" or spaces) finds the zone's exemplar first, then other cities in that zone;
 *    a typed "Area/Pre" path lists zones starting with it;
 *  - "UTC+9", "GMT-3:30", "+0530", "UTC" list the cities whose offset NOW (or standard offset) equals it;
 *  - "Japan" / 「日本」 / "jp" list that country's cities (below any name match);
 *  - empty / blank query = the prominent cities (rank desc) as MatchKind.POPULAR;
 *  - results never repeat an entry, never show two entries with the same display name AND identical zone rules (an
 *    ICU exemplar that a curated row duplicates on an older Android, e.g. Montreal before CLDR 43), and never exceed
 *    `limit` (limit <= 0 -> empty). Queries longer than MAX_QUERY chars are truncated.
 */
class CityIndex(entries: List<CityEntry>) {
    private class FName(val raw: String, val compact: String, val starts: IntArray)

    private class Prepared(
        val e: CityEntry,
        val names: Array<FName>,
        val countries: Array<FName>,
        val zoneCompact: String,
        val rules: ZoneRules,
        val ccLower: String,
        val sortEn: String,
        val sortZh: String,
    ) {
        fun sortName(lang: String): String = if (lang == CityEntry.ZH) sortZh else sortEn
    }

    private class Cand(val p: Prepared, val kind: MatchKind, val matched: String)

    /** The accepted entries, in input order (invalid zone ids, blank keys and repeated keys are dropped). */
    val entries: List<CityEntry>

    /** How many input entries were dropped (blank key, duplicate key, or a zone id java.time does not know). */
    val dropped: Int

    private val prepared: Array<Prepared>
    private val byKeyMap: HashMap<String, Prepared>

    init {
        val list = ArrayList<Prepared>(entries.size)
        val map = HashMap<String, Prepared>(entries.size * 2)
        var bad = 0
        for (e in entries) {
            if (e.key.isBlank() || map.containsKey(e.key)) { bad++; continue }
            val rules = try { ZoneId.of(e.zoneId).rules } catch (t: Exception) { null }
            if (rules == null) { bad++; continue }
            val p = prepare(e, rules)
            list += p
            map[e.key] = p
        }
        prepared = list.toTypedArray()
        byKeyMap = map
        this.entries = list.map { it.e }
        dropped = bad
    }

    /** The entry with this exact key, or null (e.g. a key from a newer catalogue). */
    fun byKey(key: String): CityEntry? = byKeyMap[key]?.e

    /**
     * [byKey], else for a "tz:<zoneId>" key whose zone java.time knows, a fallback entry named after the zone id
     * ([synthetic]); else null.
     */
    fun resolve(key: String): CityEntry? {
        byKeyMap[key]?.let { return it.e }
        if (!key.startsWith(CityEntry.TZ_PREFIX)) return null
        val id = key.substring(CityEntry.TZ_PREFIX.length)
        return if (zoneOrNull(id) != null) synthetic(id) else null
    }

    /**
     * The entry to show as "home" for the phone's zone [zoneId]: the [preferredKey] entry when it follows the same zone
     * (same id or identical rules; e.g. the user picked Portland while the phone says America/Los_Angeles), else the
     * zone's exemplar ("tz:" key), else an exemplar whose rules are identical (an alias id such as Asia/Calcutta for
     * Asia/Kolkata, America/Los_Angeles for US/Pacific; highest rank wins), else the highest-ranked catalogue city in
     * exactly that zone (e.g. "UTC" -> the curated UTC row), else [synthetic]. Never null.
     */
    fun homeEntry(zoneId: String, preferredKey: String? = null): CityEntry {
        val zone = zoneOrNull(zoneId) ?: return synthetic(zoneId)
        if (preferredKey != null) {
            val p = byKeyMap[preferredKey]
            if (p != null && (p.e.zoneId == zoneId || p.rules == zone.rules)) return p.e
        }
        byKeyMap[CityEntry.tzKey(zoneId)]?.let { return it.e }
        val rules = zone.rules
        var best: Prepared? = null
        for (p in prepared) if (p.e.isTz && p.rules == rules && better(p, best)) best = p
        if (best != null) return best.e
        for (p in prepared) if (p.e.zoneId == zoneId && better(p, best)) best = p
        return best?.e ?: synthetic(zoneId)
    }

    /** The prominent cities for an empty query, rank desc then display name (MatchKind.POPULAR). */
    fun popular(lang: String = CityEntry.EN, limit: Int = DEFAULT_LIMIT): List<CityHit> {
        if (limit <= 0) return emptyList()
        val cands = ArrayList<Cand>(prepared.size)
        for (p in prepared) cands += Cand(p, MatchKind.POPULAR, p.e.name(lang))
        return finish(cands, lang, limit)
    }

    /** Searches the catalogue (see the file header). [nowEpochMs] is only used for offset queries. */
    fun search(
        query: String,
        lang: String = CityEntry.EN,
        limit: Int = DEFAULT_LIMIT,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): List<CityHit> {
        if (limit <= 0) return emptyList()
        val q = if (query.length > MAX_QUERY) query.substring(0, MAX_QUERY) else query
        val qc = CityFold.compact(q)
        val offset = CityFold.parseOffsetSec(q)
        if (qc.isEmpty() && offset == null) return popular(lang, limit)
        val slash = q.indexOf('/') >= 0 || q.indexOf('\uFF0F') >= 0
        val instant = Instant.ofEpochMilli(nowEpochMs)
        val offsetLabel = if (offset != null) formatOffset(offset) else ""
        val cands = ArrayList<Cand>()
        for (p in prepared) {
            var kind: MatchKind? = null
            var matched = ""
            if (qc.isNotEmpty()) {
                for (n in p.names) {
                    val k = matchName(n, qc) ?: continue
                    if (kind == null || k.ordinal < kind.ordinal) { kind = k; matched = n.raw }
                    if (k == MatchKind.EXACT) break
                }
                val zk = when {
                    qc == p.zoneCompact -> if (p.e.isTz) MatchKind.ZONE_ID else MatchKind.ZONE_PREFIX
                    slash && p.zoneCompact.startsWith(qc) -> MatchKind.ZONE_PREFIX
                    else -> null
                }
                if (zk != null && (kind == null || zk.ordinal < kind.ordinal)) { kind = zk; matched = p.e.zoneId }
                if (kind == null || kind.ordinal > MatchKind.COUNTRY.ordinal) {
                    var hit: String? = null
                    for (c in p.countries) if (matchCountry(c, qc)) { hit = c.raw; break }
                    if (hit == null && qc.length == 2 && p.ccLower == qc) hit = p.e.countryCode
                    if (hit != null) { kind = MatchKind.COUNTRY; matched = hit }
                }
            }
            if (offset != null && (kind == null || kind.ordinal > MatchKind.OFFSET.ordinal)) {
                if (p.rules.getOffset(instant).totalSeconds == offset) { kind = MatchKind.OFFSET; matched = offsetLabel }
                else if (kind == null && p.rules.getStandardOffset(instant).totalSeconds == offset) {
                    kind = MatchKind.OFFSET_STANDARD; matched = offsetLabel
                }
            }
            if (kind != null) cands += Cand(p, kind, matched)
        }
        return finish(cands, lang, limit)
    }

    private fun finish(cands: ArrayList<Cand>, lang: String, limit: Int): List<CityHit> {
        cands.sortWith(Comparator { a, b ->
            var c = a.kind.ordinal.compareTo(b.kind.ordinal)
            if (c == 0) c = b.p.e.rank.compareTo(a.p.e.rank)
            if (c == 0) c = a.p.sortName(lang).compareTo(b.p.sortName(lang))
            if (c == 0) c = a.p.e.key.compareTo(b.p.e.key)
            c
        })
        val out = ArrayList<CityHit>(Math.min(limit, cands.size))
        val seen = HashMap<String, ArrayList<ZoneRules>>()
        for (cd in cands) {
            if (out.size >= limit) break
            val name = cd.p.sortName(lang)
            val rulesList = seen.getOrPut(name) { ArrayList(1) }
            if (rulesList.any { it == cd.p.rules }) continue
            rulesList += cd.p.rules
            out += CityHit(cd.p.e, cd.kind, cd.matched)
        }
        return out
    }

    private fun better(p: Prepared, best: Prepared?): Boolean {
        if (best == null) return true
        if (p.e.isTz != best.e.isTz) return p.e.isTz
        return p.e.rank > best.e.rank
    }

    private fun prepare(e: CityEntry, rules: ZoneRules): Prepared {
        val names = LinkedHashMap<String, FName>()
        fun addName(raw: String) {
            val f = fname(raw) ?: return
            if (!names.containsKey(f.compact)) names[f.compact] = f
        }
        e.names[CityEntry.EN]?.forEach { addName(it) }
        e.names[CityEntry.ZH]?.forEach { addName(it) }
        for ((lang, list) in e.names) if (lang != CityEntry.EN && lang != CityEntry.ZH) list.forEach { addName(it) }
        if (names.isEmpty()) addName(CityEntry.zoneCityPart(e.zoneId))
        CityExtras.aliasesFor(e).forEach { addName(it) }
        val countries = LinkedHashMap<String, FName>()
        fun addCountry(raw: String) {
            val f = fname(raw) ?: return
            if (!countries.containsKey(f.compact)) countries[f.compact] = f
        }
        e.country.values.forEach { addCountry(it) }
        CityExtras.countryAliases(e.countryCode).forEach { addCountry(it) }
        return Prepared(
            e, names.values.toTypedArray(), countries.values.toTypedArray(), CityFold.compact(e.zoneId), rules,
            e.countryCode.lowercase(java.util.Locale.ROOT), CityFold.compact(e.name(CityEntry.EN)),
            CityFold.compact(e.name(CityEntry.ZH)),
        )
    }

    private fun fname(raw: String): FName? {
        val spaced = CityFold.fold(raw)
        if (spaced.isEmpty()) return null
        val starts = ArrayList<Int>(4)
        val sb = StringBuilder(spaced.length)
        var atStart = true
        for (ch in spaced) {
            if (ch == ' ') { atStart = true; continue }
            if (atStart) { starts += sb.length; atStart = false }
            sb.append(ch)
        }
        return FName(raw, sb.toString(), starts.toIntArray())
    }

    private fun matchName(n: FName, qc: String): MatchKind? {
        val c = n.compact
        if (c.length < qc.length) return null
        if (c.length == qc.length) return if (c == qc) MatchKind.EXACT else null
        if (c.startsWith(qc)) return MatchKind.PREFIX
        for (s in n.starts) if (s > 0 && c.startsWith(qc, s)) return MatchKind.WORD_PREFIX
        return if (c.contains(qc)) MatchKind.SUBSTRING else null
    }

    private fun matchCountry(n: FName, qc: String): Boolean {
        val c = n.compact
        if (c.length < qc.length) return false
        if (c.startsWith(qc)) return true
        for (s in n.starts) if (s > 0 && c.startsWith(qc, s)) return true
        return false
    }

    companion object {
        /** Default result cap. */
        const val DEFAULT_LIMIT = 50

        /** Longer queries are truncated to this many chars. */
        const val MAX_QUERY = 64

        /** A fallback entry for a zone id that has no catalogue city (name = the id's city part, no country, rank 0). */
        fun synthetic(zoneId: String): CityEntry = CityEntry(
            CityEntry.tzKey(zoneId), zoneId, mapOf(CityEntry.EN to listOf(CityEntry.zoneCityPart(zoneId))), emptyMap(), "", 0,
        )

        /** "UTC+9", "UTC+5:30", "UTC-3:30", "UTC" for 0. */
        fun formatOffset(sec: Int): String {
            if (sec == 0) return "UTC"
            val sign = if (sec < 0) "-" else "+"
            val abs = Math.abs(sec)
            val h = abs / 3600
            val m = (abs % 3600) / 60
            return if (m == 0) "UTC$sign$h" else "UTC$sign$h:" + (if (m < 10) "0$m" else "$m")
        }

        private fun zoneOrNull(id: String): ZoneId? = try { ZoneId.of(id) } catch (t: Exception) { null }
    }
}
