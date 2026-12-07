package com.lulabs.wakelu.backup

import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.Engine
import java.time.Instant
import java.time.ZoneId

/*
 * Wakelu 0.2 (lane D): the backup / sync document `{"format":"wakelu.backup","version":1,...}` (schema + example:
 * agent-ready.md §3). Contains ONLY alarm definitions (+ groups), the days-off calendar and app settings — never
 * runtime state (AlarmState, snoozes, active rings, Test info / lastTest / upcomingHidden), Test alarms, nextId, local
 * Long ids, widget ids or AppSettings.healthAck. PURE KOTLIN; errors are values.
 */
object Backup {
    const val FORMAT = "wakelu.backup"
    const val VERSION = 1
    /** 0.4 (D-B1): the version written when the doc carries a CLOCKS section; v1-only docs stay [VERSION]. */
    const val VERSION_CLOCKS = 2
    /** Newest version [decode] reads (1..this); newer = TOO_NEW. */
    const val MAX_READ_VERSION = 2
    const val MAX_BYTES = 1 shl 20
    const val MAX_ALARMS = 1000
    const val MAX_GROUPS = 200
    const val MAX_RANGES = 1000
    const val MAX_WORKDAYS = 2000

    val ALL: Set<Section> = setOf(Section.ALARMS, Section.DAYS_OFF, Section.SETTINGS)
    /** Wakelu Link's sync body (0.3): alarms + groups + days off, no settings. */
    val SYNC: Set<Section> = setOf(Section.ALARMS, Section.DAYS_OFF)

    /**
     * The document for [d] at [now]. Doc alarms/groups carry id 0 / groupId 0 / armedAt 0 (identity = uuid; group
     * membership in [BackupDoc.groupUuidOf]). A dateless ENABLED one-off gets an explicit date = the local date (in
     * [zone]) of its pending ring's occurrence, so a restore rings it at the same moment; with no pending ring it is
     * written disabled with date null. The store's days-off calendar is passed to the engine call in [resolveOneOff]
     * (coordinator, Nov 8): a dateless enabled one-off set to skip days off whose next occurrence is a day off is written off.
     */
    fun fromStore(d: StoreData, now: Long, zone: ZoneId, appVersionName: String, appVersionCode: Int,
                  sections: Set<Section> = ALL, sync: Boolean = sections == SYNC): BackupDoc {
        val withAlarms = Section.ALARMS in sections
        val groups = if (!withAlarms) emptyList() else d.groups.take(MAX_GROUPS).map { g ->
            g.copy(id = 0, uuid = uuidOrDerived(g.uuid, "group:${g.id}"))
        }
        var truncated = withAlarms && d.groups.size > MAX_GROUPS
        val groupUuid = HashMap<Long, String>()
        d.groups.forEachIndexed { k, g -> groupUuid[g.id] = groups.getOrNull(k)?.uuid ?: "" }
        val alarms = ArrayList<Alarm>()
        val map = LinkedHashMap<String, String>()
        // R5a S6 (changed after R5a): the user's own alarms first, so a flood of outside alarms can never push one of the user's out
        // of the MAX_ALARMS a backup holds; anything past it is left out and the doc says so (truncated).
        val src = d.alarms.filter { !it.isTest }.sortedBy { if (it.createdBy == "user") 0 else 1 }
        if (withAlarms) for (a in src) {
            if (alarms.size >= MAX_ALARMS) { truncated = true; break }
            val uuid = uuidOrDerived(a.uuid, "alarm:${a.id}")
            var def = resolveOneOff(d, a, zone).copy(id = 0, groupId = 0, armedAt = 0, isTest = false, uuid = uuid)
            // R5a S8: Link's sync body never carries a phone-local tone URI.
            if (sync) def = def.copy(sound = Rules.soundForSync(def.sound))
            alarms += def
            val gu = if (a.groupId != 0L) groupUuid[a.groupId] ?: "" else ""
            if (gu.isNotEmpty()) map[uuid] = gu
        }
        val ranges = d.daysOff.ranges.filter { !it.start.isAfter(it.end) }
        if (Section.DAYS_OFF in sections && ranges.size > MAX_RANGES) truncated = true
        return BackupDoc(
            // R5a N4: no zone in Link's sync body.
            version = VERSION, exportedAt = now, zone = if (sync) "" else zone.id, appVersionName = appVersionName,
            appVersionCode = appVersionCode, sections = sections.toSet(), alarms = alarms, groups = groups,
            groupUuidOf = map,
            daysOff = if (Section.DAYS_OFF in sections) d.daysOff.copy(ranges = ranges.take(MAX_RANGES)) else null,
            settings = if (Section.SETTINGS in sections) d.settings.copy(healthAck = emptySet()) else null,
            truncated = truncated,
        )
    }

    private fun uuidOrDerived(u: String, seed: String): String =
        if (Rules.uuidOk(u)) Rules.normUuid(u) else Codec.derivedUuid("wakelu.local:$seed")

    internal fun resolveOneOff(d: StoreData, a: Alarm, zone: ZoneId): Alarm {
        if (!a.oneOff || !a.enabled || a.date != null) return a
        // Group ignored: a switched-off group must not silently turn its one-offs off in the backup.
        val ring = try { Engine.pendingRing(a, null, d.state(a.id), zone, d.daysOff) } catch (t: Throwable) { null }
            ?: return a.copy(enabled = false, date = null)
        // A SNOOZE / WAKE_CHECK ring reports the pinned base occurrence; an inconsistent state may report 0 — then use
        // the one-off's own base occurrence. A date the format can't hold (years 2000..2100) -> written off.
        val occ = if (ring.occurrence > 0) ring.occurrence else (Engine.nextOccurrence(a, Long.MIN_VALUE, zone) ?: 0L)
        val date = Instant.ofEpochMilli(occ).atZone(zone).toLocalDate()
        return if (Rules.yearOk(date)) a.copy(date = date) else a.copy(enabled = false, date = null)
    }

    fun encode(doc: BackupDoc, pretty: Boolean = true): String {
        val m = LinkedHashMap<String, JsonValue>()
        m["format"] = JStr(FORMAT)
        // 0.4 (D-B1): version 2 + "clocks" ONLY when the doc carries a CLOCKS object; otherwise byte-identical to
        // 0.2 / Link 0.3 (Link's server accepts version 1 only).
        val clocks = if (Section.CLOCKS in doc.sections) doc.clocks else null
        m["version"] = JLong((if (clocks != null) VERSION_CLOCKS else VERSION).toLong())
        m["exportedAt"] = JLong(doc.exportedAt)
        m["zone"] = JStr(doc.zone)
        m["appVersionName"] = JStr(doc.appVersionName)
        m["appVersionCode"] = JLong(doc.appVersionCode.toLong())
        // R5a S6 (additive, version stays 1): written only when true; older readers ignore the key.
        if (doc.truncated) m["truncated"] = JBool(true)
        if (Section.ALARMS in doc.sections) {
            m["groups"] = JArr(doc.groups.map { Codec.groupJson(it) })
            m["alarms"] = JArr(doc.alarms.map { Codec.alarmJson(it, doc.groupUuidOf[it.uuid] ?: "", local = false) })
        }
        if (Section.DAYS_OFF in doc.sections) m["daysOff"] = Codec.daysOffJson(doc.daysOff ?: com.lulabs.wakelu.daysoff.DaysOffCalendar())
        if (Section.SETTINGS in doc.sections) m["settings"] = Codec.settingsJson(doc.settings ?: com.lulabs.wakelu.data.AppSettings())
        if (clocks != null) m["clocks"] = clocks
        val s = MiniJson.write(JObj(m), pretty)
        return if (pretty) s + "\n" else s
    }

    fun decode(text: String): Decoded = try { decodeInner(text) } catch (t: Throwable) {
        Decoded.Err(DecodeError.BROKEN, "internal:" + t.javaClass.simpleName)
    }

    private fun decodeInner(text0: String): Decoded {
        val text = if (text0.startsWith("\uFEFF")) text0.substring(1) else text0
        if (text.isBlank()) return Decoded.Err(DecodeError.EMPTY)
        if (MiniJson.utf8Length(text, MAX_BYTES.toLong()) > MAX_BYTES) return Decoded.Err(DecodeError.TOO_BIG)
        val top = when (val p = MiniJson.parse(text, MAX_BYTES)) {
            is JsonParse.Err -> return Decoded.Err(DecodeError.NOT_JSON, "${p.msg}@${p.pos}")
            is JsonParse.Ok -> p.value
        }
        if (top !is JObj) return Decoded.Err(DecodeError.NOT_WAKELU, "not an object")
        val f = top.fields
        if ((f["format"] as? JStr)?.v != FORMAT) return Decoded.Err(DecodeError.NOT_WAKELU, "format")
        val ver = f["version"] as? JLong ?: return Decoded.Err(DecodeError.BROKEN, "version")
        if (ver.v > MAX_READ_VERSION) return Decoded.Err(DecodeError.TOO_NEW, "version ${ver.v}")
        if (ver.v < 1) return Decoded.Err(DecodeError.BROKEN, "version ${ver.v}")
        val w = ArrayList<String>()
        val r = Fields(f, "doc", w)
        val sections = LinkedHashSet<Section>()
        fun present(k: String) = f[k] != null && f[k] !is JNull
        val alarmsV = f["alarms"]
        val groupsV = f["groups"]
        if (present("alarms") && alarmsV !is JArr) return Decoded.Err(DecodeError.BROKEN, "alarms")
        if (present("groups") && groupsV !is JArr) return Decoded.Err(DecodeError.BROKEN, "groups")
        val daysV = f["daysOff"]
        if (present("daysOff") && daysV !is JObj) return Decoded.Err(DecodeError.BROKEN, "daysOff")
        val setV = f["settings"]
        if (present("settings") && setV !is JObj) return Decoded.Err(DecodeError.BROKEN, "settings")

        val groups = ArrayList<AlarmGroup>()
        val alarms = ArrayList<Alarm>()
        val map = LinkedHashMap<String, String>()
        if (alarmsV is JArr) {
            sections += Section.ALARMS
            val gUsed = HashSet<String>()
            val gItems = (groupsV as? JArr)?.items ?: emptyList()
            for ((k, gv) in gItems.withIndex()) {
                if (groups.size >= MAX_GROUPS) {
                    if (k == MAX_GROUPS) w += "groups: more than $MAX_GROUPS, rest dropped"
                    continue
                }
                val g = Codec.groupOf(gv, "groups[$k]", w) ?: continue
                var u = g.uuid
                if (u.isEmpty() || u in gUsed) {
                    if (u.isNotEmpty()) w += "groups[$k].uuid duplicate: a new one is assigned"
                    u = fresh(gUsed, "group:$k:" + MiniJson.write(gv))
                }
                gUsed += u
                groups += g.copy(uuid = u)
            }
            val aUsed = HashSet<String>()
            for ((k, av) in alarmsV.items.withIndex()) {
                if (alarms.size >= MAX_ALARMS) {
                    if (k == MAX_ALARMS) w += "alarms: more than $MAX_ALARMS, rest dropped"
                    continue
                }
                val read = Codec.alarmOf(av, "alarms[$k]", w, local = false) ?: continue
                var u = read.alarm.uuid
                if (u.isEmpty() || u in aUsed) {
                    if (u.isNotEmpty()) w += "alarms[$k].uuid duplicate: a new one is assigned"
                    u = fresh(aUsed, "alarm:$k:" + MiniJson.write(av))
                }
                aUsed += u
                alarms += read.alarm.copy(uuid = u)
                if (read.groupUuid.isNotEmpty()) {
                    if (read.groupUuid in gUsed) map[u] = read.groupUuid
                    else w += "alarms[$k].groupUuid unknown: no group"
                }
            }
        }
        val daysOff = (daysV as? JObj)?.let { sections += Section.DAYS_OFF; Codec.daysOffOf(it, w, MAX_RANGES, MAX_WORKDAYS) }
        val settings = (setV as? JObj)?.let { sections += Section.SETTINGS; Codec.settingsOf(it, w) }
        // 0.4 (D-B1): the optional CLOCKS section, opaque here (clocks.timer.ClocksCodec reads it). Lenient: a version 1
        // file that carries one is read too (warning); a value that isn't an object is ignored (warning), the rest of
        // the file still decodes.
        val clocksV = f["clocks"]
        val clocks: JObj? = when {
            clocksV == null -> null
            clocksV is JObj -> {
                sections += Section.CLOCKS
                if (ver.v < VERSION_CLOCKS) w += "doc.clocks in a version ${ver.v} file: read anyway"
                clocksV
            }
            else -> { w += "doc.clocks invalid: ignored"; null }
        }
        val zone = r.str("zone", "").let { if (it.length <= 64 && it.all { c -> c.code in 0x21..0x7E }) it else { w += "doc.zone invalid"; "" } }
        val name = r.str("appVersionName", "").let { if (it.length <= 64 && it.none { c -> c.code < 0x20 }) it else { w += "doc.appVersionName invalid"; "" } }
        val doc = BackupDoc(
            version = ver.v.toInt(), exportedAt = r.long("exportedAt", 0L) { it >= 0 }, zone = zone,
            appVersionName = name, appVersionCode = r.int("appVersionCode", 0) { it >= 0 }, sections = sections,
            alarms = alarms, groups = groups, groupUuidOf = map, daysOff = daysOff, settings = settings,
            clocks = clocks,
            truncated = (f["truncated"] as? JBool)?.v == true || w.any { it.contains(": more than ") },
        )
        return Decoded.Ok(doc, w)
    }

    /** A deterministic uuid not yet in [used] (name-based, so decoding the same file twice gives the same uuids and a
     *  MERGE of it twice adds nothing twice). */
    private fun fresh(used: Set<String>, seed: String): String {
        for (n in 0 until 100_000) {
            val u = Codec.derivedUuid("wakelu.backup:$seed:$n")
            if (u !in used) return u
        }
        error("no free uuid")
    }
}
