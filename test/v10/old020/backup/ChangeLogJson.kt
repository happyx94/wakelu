// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/ChangeLogJson.kt (sha256 9e6b7417c29be42a), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

/*
 * Wakelu 0.2 (lane D; R5a fixes by lane D2): changes.json — the change log's own file (device-protected storage, NOT
 * inside the alarm store). `{"format":"wakelu.changes","version":1,"nextSeq":N,"entries":[...],"seen":[...]}`;
 * schema in agent-ready.md §6. Same robustness rules as the backup decoder: never throws; a bad entry is dropped
 * with a warning; a file that is not a change log (or broken JSON) gives an empty log with ok = false (the caller
 * keeps going — the log is a convenience, never needed to ring).
 * [local] = true (the phone's own file) also writes each alarm's local id + groupId, the stored request of a
 * NEEDS_APPROVAL entry and the dedupe memory (seen). Changed after R5a: additive keys "request", "undoes",
 * "resolves", "range", "seen" (version stays 1; an older reader ignores them); note cap 1024 (M7); file cap 4 MiB.
 * NOTHING from here goes to an agent except [forAgent] (Link's changes_recent, R5a S7).
 */
object ChangeLogJson {
    const val FORMAT = "wakelu.changes"
    const val VERSION = 1
    const val NOTE_MAX = 1024
    const val MAX_BYTES = 4 shl 20

    data class Result(val log: ChangeLog, val ok: Boolean, val warnings: List<String> = emptyList())

    fun entryJson(c: Change, local: Boolean): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        m["seq"] = JLong(c.seq)
        m["at"] = JLong(c.at)
        m["by"] = JStr(c.by)
        m["action"] = JStr(c.action.name)
        m["alarmUuid"] = JStr(c.alarmUuid)
        m["requestId"] = JStr(c.requestId)
        m["status"] = JStr(c.status.name)
        m["note"] = JStr(c.note)
        m["before"] = c.before?.let { Codec.alarmJson(it, null, local) } ?: JNull
        m["after"] = c.after?.let { Codec.alarmJson(it, null, local) } ?: JNull
        if (c.undoes != 0L) m["undoes"] = JLong(c.undoes)
        if (c.resolves != 0L) m["resolves"] = JLong(c.resolves)
        c.range?.let { m["range"] = Codec.rangeJson(it) }
        val req = c.request
        if (local && req != null) m["request"] = RequestJson.encode(req)
        return JObj(m)
    }

    fun encode(log: ChangeLog, local: Boolean = true, pretty: Boolean = false): String {
        val m = LinkedHashMap<String, JsonValue>()
        m["format"] = JStr(FORMAT)
        m["version"] = JLong(VERSION.toLong())
        m["nextSeq"] = JLong(log.nextSeq)
        m["entries"] = JArr(log.entries.map { entryJson(it, local) })
        if (local) m["seen"] = JArr(log.seen.map {
            MiniJson.obj("by" to JStr(it.by), "requestId" to JStr(it.requestId), "status" to JStr(it.status.name),
                "alarmUuid" to JStr(it.alarmUuid), "at" to JLong(it.at))
        })
        return MiniJson.write(JObj(m), pretty)
    }

    /**
     * R5a S7 — the ONLY thing Link's `changes_recent` may send to agent [by]: that agent's own entries (alarm bodies
     * scrubbed: a phone-local tone -> "custom", createdBy / updatedBy other than "user" or [by] -> "other", no local
     * ids, no stored requests), plus for every other APPLIED change to an alarm in [visibleUuids] only
     * {seq, action, alarmUuid, by: "user"|"other"} — no time, note, request id or alarm body, never an "app:*" name.
     * Days-off changes by others are left out (the calendar itself is in the sync body). Newest last.
     */
    fun forAgent(log: ChangeLog, by: String, visibleUuids: Set<String>): String {
        val vis = visibleUuids.map { Rules.normUuid(it) }.toHashSet()
        val out = ArrayList<JsonValue>()
        for (c in log.entries) {
            if (c.by == by) {
                val e = entryJson(c.copy(request = null), local = false)
                val f = LinkedHashMap(e.fields)
                for (k in listOf("before", "after")) (f[k] as? JObj)?.let { f[k] = scrub(it, by) }
                out += JObj(f)
            } else if (c.status == ApplyStatus.APPLIED && c.alarmUuid.isNotEmpty() && Rules.normUuid(c.alarmUuid) in vis) {
                out += MiniJson.obj("seq" to JLong(c.seq), "action" to JStr(c.action.name), "alarmUuid" to JStr(c.alarmUuid),
                    "by" to JStr(if (c.by == "user") "user" else "other"))
            }
        }
        return MiniJson.write(MiniJson.obj("format" to JStr(FORMAT), "version" to JLong(VERSION.toLong()), "entries" to JArr(out)))
    }

    private fun scrub(a: JObj, by: String): JObj {
        val f = LinkedHashMap(a.fields)
        (f["sound"] as? JStr)?.let { f["sound"] = JStr(Rules.soundForSync(it.v)) }
        for (k in listOf("createdBy", "updatedBy")) (f[k] as? JStr)?.let { if (it.v != "user" && it.v != by) f[k] = JStr("other") }
        return JObj(f)
    }

    fun decode(text: String): Result = try { inner(text) } catch (t: Throwable) {
        Result(ChangeLog(), false, listOf("internal:" + t.javaClass.simpleName))
    }

    private fun inner(text0: String): Result {
        val text = if (text0.startsWith("\uFEFF")) text0.substring(1) else text0
        if (text.isBlank()) return Result(ChangeLog(), false, listOf("empty"))
        val top = when (val p = MiniJson.parse(text, MAX_BYTES)) {
            is JsonParse.Err -> return Result(ChangeLog(), false, listOf("not-json:${p.msg}"))
            is JsonParse.Ok -> p.value
        }
        if (top !is JObj || (top.fields["format"] as? JStr)?.v != FORMAT) return Result(ChangeLog(), false, listOf("not-a-change-log"))
        val ver = top.fields["version"] as? JLong
        if (ver == null || ver.v < 1 || ver.v > VERSION) return Result(ChangeLog(), false, listOf("version"))
        val w = ArrayList<String>()
        val arr = top.fields["entries"] as? JArr ?: return Result(ChangeLog(), false, listOf("entries"))
        val out = ArrayList<Change>()
        arr.items.forEachIndexed { k, v -> entryOf(v, "entries[$k]", w)?.let { out += it } }
        out.sortBy { it.seq }
        val dedup = ArrayList<Change>()
        for (c in out) {
            if (dedup.isEmpty() || dedup.last().seq != c.seq) { dedup += c } else { w += "entries seq ${c.seq} duplicate: dropped" }
        }
        val kept = Changes.trim(dedup)
        val fileNext = (top.fields["nextSeq"] as? JLong)?.v ?: 1L
        val next = maxOf(fileNext, (kept.lastOrNull()?.seq ?: 0L) + 1, 1L)
        val seen = ArrayList<SeenRequest>()
        (top.fields["seen"] as? JArr)?.items?.forEach { v -> seenOf(v)?.let { if (seen.size < ChangeLog.SEEN_MAX) seen += it } ?: run { w += "seen entry dropped" } }
        return Result(ChangeLog(kept, next, seen), true, w)
    }

    private fun seenOf(v: JsonValue): SeenRequest? {
        val f = (v as? JObj)?.fields ?: return null
        val by = (f["by"] as? JStr)?.v?.takeIf { Rules.byOk(it) } ?: return null
        val rid = (f["requestId"] as? JStr)?.v?.takeIf { Rules.storedRequestIdOk(it) } ?: return null
        val st = (f["status"] as? JStr)?.v?.let { n -> ApplyStatus.values().firstOrNull { it.name == n } } ?: return null
        val u = (f["alarmUuid"] as? JStr)?.v?.let { if (it.isEmpty() || Rules.uuidOk(it)) Rules.normUuid(it) else "" } ?: ""
        return SeenRequest(by, rid, st, u, (f["at"] as? JLong)?.v?.takeIf { it >= 0 } ?: 0L)
    }

    private fun entryOf(v: JsonValue, where: String, w: MutableList<String>): Change? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val f = v.fields
        val seq = (f["seq"] as? JLong)?.v?.takeIf { it >= 1 } ?: run { w += "$where dropped: seq"; return null }
        val action = (f["action"] as? JStr)?.v?.let { n -> ChangeAction.values().firstOrNull { it.name == n } }
            ?: run { w += "$where dropped: action"; return null }
        val status = (f["status"] as? JStr)?.v?.let { n -> ApplyStatus.values().firstOrNull { it.name == n } }
            ?: run { w += "$where dropped: status"; return null }
        val r = Fields(f, where, w)
        val by = r.str("by", "user").let { if (Rules.byOk(it)) it else Rules.sanitizeBy(it) }
        val uuid = r.str("alarmUuid", "").let { if (it.isEmpty() || Rules.uuidOk(it)) Rules.normUuid(it) else { w += "$where.alarmUuid invalid"; "" } }
        val rid = r.str("requestId", "").let { if (it.isEmpty() || Rules.storedRequestIdOk(it)) it else { w += "$where.requestId invalid"; "" } }
        val note = r.str("note", "").let { if (it.length <= NOTE_MAX && it.none { c -> c.code < 0x20 }) it else { w += "$where.note invalid"; "" } }
        fun alarm(k: String) = f[k]?.takeIf { it !is JNull }?.let { av -> Codec.alarmOf(av, "$where.$k", w, local = true)?.alarm }
        val range = f["range"]?.takeIf { it !is JNull }?.let { Codec.rangeOf(it, "$where.range", w) }
        val request = f["request"]?.takeIf { it !is JNull }?.let { RequestJson.decode(it) ?: run { w += "$where.request invalid"; null } }
        return Change(seq = seq, at = r.long("at", 0L) { it >= 0 }, by = by, action = action, alarmUuid = uuid,
            before = alarm("before"), after = alarm("after"), requestId = rid, status = status, note = note,
            request = request, undoes = r.long("undoes", 0L) { it >= 0 }, resolves = r.long("resolves", 0L) { it >= 0 },
            range = range)
    }
}
