package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkMirror
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.PendingApproval

/* v1.3 STRICT server (Link 0.3.0): every upload must pass mirror.js validateState exactly, and no
 * single odd alarm / change may make every upload fail. LinkMirror = the phone's port of that check + the normalisers. */
object MirrorCases {
    var fuzzDocs = 0
    var fuzzAlarms = 0

    fun run() {
        T.group = "mirror"
        keySets()
        validatorParity()
        updatedAtRule()
        edgeUpload()
        zones()
        big()
        fuzz()
    }

    // ------------------------------------------------------------------ helpers

    /** Deep mutable copy of parsed JSON. */
    @Suppress("UNCHECKED_CAST")
    private fun mut(v: Any?): Any? = when (v) {
        is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> for ((k, x) in v) m[k as String] = mut(x) }
        is List<*> -> ArrayList<Any?>(v.map { mut(it) })
        else -> v
    }

    @Suppress("UNCHECKED_CAST")
    private fun obj(v: Any?): MutableMap<String, Any?> = v as MutableMap<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun arr(v: Any?): MutableList<Any?> = v as MutableList<Any?>

    /** A valid v1.3 body from the real 0.2 encoder (F.base) — the base every parity mutation starts from. */
    private fun baseBody(): Map<String, Any?> {
        val d = F.base()
        val doc = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val log = Changes.append(ChangeLog(), Change(seq = 0, at = F.NOW, by = "agent:aide", action = ChangeAction.EDIT, alarmUuid = F.U2,
            before = d.alarm(2), after = d.alarm(2), requestId = "aide:r1", status = ApplyStatus.APPLIED, note = "edit hour"))
        val pend = listOf(PendingApproval(F.cid(1), "aide:x", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + 1, "{}", "guard:user-alarm"))
        val u = LinkWire.encodeUpload(doc, 3, "America/Los_Angeles", mapOf(F.U1 to F.NOW + 60_000), log.entries, pend) { id -> d.group(id)?.uuid ?: "" }
        return LinkJson.parseObject(u.body ?: "{}", 1 shl 20) ?: emptyMap()
    }

    /** Independent of LinkMirror: the label/note rules the coordinator listed (≤ 40 after trim, already trimmed, no
     *  control / bidi / BOM / LS / PS, no lone surrogate). */
    private fun textOk(s: Any?, max: Int): Boolean {
        if (s !is String) return false
        if (s != s.trim() || s.length > max) return false
        var i = 0
        while (i < s.length) {
            val c = s[i]; val x = c.code
            if (x < 0x20 || x in 0x7F..0x9F || x == 0x2028 || x == 0x2029 || x in 0x202A..0x202E || x in 0x2066..0x2069 || x == 0xFEFF) return false
            if (Character.isHighSurrogate(c)) { if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return false; i += 2; continue }
            if (Character.isLowSurrogate(c)) return false
            i++
        }
        return true
    }

    private val ALARM24 = LinkMirror.ALARM_KEYS.toSet()

    /** Independent shape check of a parsed upload: exact v1.3 key sets everywhere + the text rules. null = ok. */
    private fun shape(o: Map<String, Any?>): String? {
        if (!o.keys.all { it in LinkMirror.TOP_REQUIRED + LinkMirror.TOP_OPTIONAL }) return "top ${o.keys}"
        val doc = o["doc"] as? Map<*, *> ?: return "doc"
        if (!doc.keys.all { it in LinkMirror.DOC_REQUIRED + LinkMirror.DOC_OPTIONAL }) return "doc ${doc.keys}"
        fun alarmShape(a: Any?, where: String): String? {
            val m = a as? Map<*, *> ?: return "$where not object"
            val agent = (m["updatedBy"] as? String)?.startsWith("agent:") == true
            val ks = m.keys.map { it.toString() }.toSet()
            if (!(ks == ALARM24 || (agent && ks == ALARM24 + "updatedAt"))) return "$where keys $ks"
            if (!textOk(m["label"], 40)) return "$where label <${m["label"]}>"
            return null
        }
        (doc["alarms"] as? List<*>).orEmpty().forEachIndexed { i, a -> alarmShape(a, "alarms[$i]")?.let { return it } }
        (doc["groups"] as? List<*>).orEmpty().forEach { g -> if ((g as Map<*, *>).keys != setOf("uuid", "enabled")) return "group ${g.keys}" }
        (doc["daysOff"] as? Map<*, *>)?.let { dm ->
            if (dm.keys != setOf("usHolidays", "holidays", "ranges", "workdays")) return "daysOff ${dm.keys}"
            (dm["ranges"] as List<*>).forEach { r ->
                val rm = r as Map<*, *>
                if (!rm.keys.all { it in setOf("start", "end", "note") } || "from" in rm || "to" in rm) return "range ${rm.keys}"
                if ("note" in rm && !textOk(rm["note"], 40)) return "range note <${rm["note"]}>"
            }
        }
        (o["changes"] as? List<*>).orEmpty().forEachIndexed { i, c ->
            val cm = c as Map<*, *>
            if (!cm.keys.all { it in LinkMirror.CHANGE_REQUIRED + LinkMirror.CHANGE_OPTIONAL }) return "changes[$i] ${cm.keys}"
            for (k in listOf("before", "after")) if (cm[k] != null) alarmShape(cm[k], "changes[$i].$k")?.let { return it }
            val n = cm["note"]
            if (n != null && (n !is String || n.length > 1024 || n.any { it.code < 0x20 || it.code > 0x7e })) return "changes[$i].note"
        }
        (o["pendingApprovals"] as? List<*>).orEmpty().forEach { p -> if ((p as Map<*, *>).keys != setOf("requestId", "by", "action", "alarmUuid", "at")) return "pending ${p.keys}" }
        return null
    }

    // ------------------------------------------------------------------ key sets (coordinator item 1)

    private fun keySets() {
        T.eq("mirror.range-keys", LinkWire.RANGE_KEYS, setOf("start", "end", "note"))
        T.eq("mirror.alarm-keys-match-server", LinkWire.ALARM_KEYS, ALARM24 + "updatedAt")
        T.eq("mirror.group-keys-match-server", LinkWire.GROUP_KEYS, LinkMirror.GROUP_KEYS.toSet())
        T.eq("mirror.daysoff-keys-match-server", LinkWire.DAYS_OFF_KEYS, LinkMirror.DAYS_OFF_KEYS.toSet())
        T.eq("mirror.top-keys-match-server", LinkWire.UPLOAD_KEYS, LinkMirror.TOP_REQUIRED + LinkMirror.TOP_OPTIONAL)
        T.check("mirror.doc-keys-within-server", LinkWire.DOC_KEYS.all { it in LinkMirror.DOC_REQUIRED + LinkMirror.DOC_OPTIONAL })
        val b = baseBody()
        T.eq("mirror.base.valid", LinkMirror.validate(b), null)
        T.eq("mirror.base.shape", shape(b), null)
        // a doc whose ranges carry the old from/to: stripped, the upload still valid
        val doc = LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 1, "alarms" to emptyList<Any?>(),
            "daysOff" to linkedMapOf("usHolidays" to true, "holidays" to listOf("us.new_year"), "workdays" to emptyList<Any?>(),
                "ranges" to listOf(linkedMapOf("start" to "2026-12-24", "end" to "2026-12-26", "note" to "Xmas", "from" to "2026-12-24", "to" to "2026-12-26")))))
        val u = LinkWire.encodeUpload(doc, 1, "UTC", emptyMap(), emptyList(), emptyList()) { "" }
        val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) }
        val r = ((o?.get("doc") as? Map<*, *>)?.get("daysOff") as? Map<*, *>)?.get("ranges") as? List<*>
        T.eq("mirror.range.from-to-dropped", (r?.singleOrNull() as? Map<*, *>)?.keys, setOf("start", "end", "note"))
        T.check("mirror.range.from-to-stripped", "daysOff.ranges[].from" in u.stripped && "daysOff.ranges[].to" in u.stripped) { "${u.stripped}" }
        T.eq("mirror.range.upload-valid", o?.let { LinkMirror.validate(it) }, null)
    }

    // ------------------------------------------------------------------ the port matches mirror.js rule by rule

    private fun validatorParity() {
        val base = baseBody()
        fun bad(name: String, expected: String, f: (MutableMap<String, Any?>) -> Unit) {
            val b = obj(mut(base))
            f(b)
            T.eq("mirror.parity.$name", LinkMirror.validate(b), expected)
        }
        fun a0(b: MutableMap<String, Any?>) = obj(arr(obj(b["doc"])["alarms"])[0])
        val user = { b: MutableMap<String, Any?> -> arr(obj(b["doc"])["alarms"]).map { obj(it) }.indexOfFirst { it["updatedBy"] == "user" } }
        bad("top-extra", "bad-mirror:body.extra") { it["extra"] = 1 }
        bad("top-missing-zone", "bad-mirror:body.zone") { it.remove("zone") }
        bad("link", "bad-mirror:link") { it["link"] = 2 }
        bad("zone-unknown", "bad-mirror:zone") { it["zone"] = "Mars/Olympus" }
        bad("zone-colon", "bad-mirror:zone") { it["zone"] = "+08:00" }
        bad("doc-version", "bad-mirror:doc.version") { obj(it["doc"])["version"] = 2 }
        bad("doc-settings", "bad-mirror:doc.settings") { obj(it["doc"])["settings"] = emptyMap<String, Any?>() }
        bad("doc-sections-empty", "bad-mirror:doc.sections") { obj(it["doc"])["sections"] = emptyList<Any?>() }
        bad("alarm-extra-createdAt", "bad-mirror:doc.alarms[0].createdAt") { b -> a0(b)["createdAt"] = 1L }
        bad("alarm-missing-groupUuid", "bad-mirror:doc.alarms[0].groupUuid") { b -> a0(b).remove("groupUuid") }
        bad("alarm-user-updatedAt", "bad-mirror:doc.alarms[0].updatedAt") { b -> val i = user(b); obj(arr(obj(b["doc"])["alarms"])[i])["updatedAt"] = 5L
            if (i != 0) arr(obj(b["doc"])["alarms"]).add(0, arr(obj(b["doc"])["alarms"]).removeAt(i)) }
        bad("alarm-label-41", "bad-mirror:doc.alarms[0].label") { b -> a0(b)["label"] = "x".repeat(41) }
        bad("alarm-label-bidi", "bad-mirror:doc.alarms[0].label") { b -> a0(b)["label"] = "a\u202Eb" }
        bad("alarm-label-control", "bad-mirror:doc.alarms[0].label") { b -> a0(b)["label"] = "a\u0007b" }
        bad("alarm-label-lone-surrogate", "bad-mirror:doc.alarms[0].label") { b -> a0(b)["label"] = "a" + Char(0xD800) }
        bad("alarm-hour", "bad-mirror:doc.alarms[0].hour") { b -> a0(b)["hour"] = 24L }
        bad("alarm-wake", "bad-mirror:doc.alarms[0].wakeCheckMin") { b -> a0(b)["wakeCheckMin"] = 7L }
        bad("alarm-sunrise", "bad-mirror:doc.alarms[0].sunriseMin") { b -> a0(b)["sunriseMin"] = 13L }
        bad("alarm-snoozeMax-0", "bad-mirror:doc.alarms[0].snoozeMax") { b -> a0(b)["snoozeMax"] = 0L }
        bad("alarm-sound-uri", "bad-mirror:doc.alarms[0].sound") { b -> a0(b)["sound"] = "content://x" }
        bad("alarm-by-raw-app", "bad-mirror:doc.alarms[0].createdBy") { b -> a0(b)["createdBy"] = "app:com.x" }
        bad("alarm-date-bad", "bad-mirror:doc.alarms[0].date") { b -> a0(b)["date"] = "2026-02-30" }
        bad("alarm-series-hourly", "bad-mirror:doc.alarms[0].series.intervalMin") { b -> a0(b)["series"] = linkedMapOf("style" to "hourly", "intervalMin" to 45L, "count" to 3L) }
        bad("alarm-dup-uuid", "bad-mirror:doc.alarms[1].uuid") { b -> val l = arr(obj(b["doc"])["alarms"]); obj(l[1])["uuid"] = obj(l[0])["uuid"] }
        bad("group-name", "bad-mirror:doc.groups[0].name") { b -> obj(arr(obj(b["doc"])["groups"])[0])["name"] = "Work" }
        bad("range-from", "bad-mirror:doc.daysOff.ranges[0].from") { b ->
            obj(obj(b["doc"])["daysOff"])["ranges"] = arrayListOf<Any?>(linkedMapOf("start" to "2026-12-24", "end" to "2026-12-24", "from" to "x")) }
        bad("range-note-41", "bad-mirror:doc.daysOff.ranges[0].note") { b ->
            obj(obj(b["doc"])["daysOff"])["ranges"] = arrayListOf<Any?>(linkedMapOf("start" to "2026-12-24", "end" to "2026-12-24", "note" to "n".repeat(41))) }
        bad("next-key", "bad-mirror:next.not-a-uuid!") { it["next"] = linkedMapOf("not-a-uuid!" to 5L) }
        bad("change-note", "bad-mirror:changes[0].note") { b -> obj(arr(b["changes"])[0])["note"] = "é" }
        bad("change-after-updatedAt-user", "bad-mirror:changes[0].after.updatedAt") { b -> obj(obj(arr(b["changes"])[0])["after"])["updatedBy"] = "user" }
        bad("pending-by", "bad-mirror:pendingApprovals[0].by") { b -> obj(arr(b["pendingApprovals"])[0])["by"] = "agent:Bad" }
        bad("depth", "bad-mirror:depth") { b -> obj(arr(obj(b["doc"])["alarms"])[0])["series"] = linkedMapOf("style" to listOf(listOf(listOf(listOf(1L))))) }
        // accepted edges: a label of 40 after Kotlin trim, an emoji pair, U+FFFD (a lone surrogate after MiniJson)
        val ok = obj(mut(base)); a0(ok)["label"] = "  " + "y".repeat(40) + " "
        T.eq("mirror.parity.label-trim-40-ok", LinkMirror.validate(ok), null)
        a0(ok)["label"] = "😀".repeat(20) + "\uFFFD"
        T.eq("mirror.parity.label-41-units-refused", LinkMirror.validate(ok), "bad-mirror:doc.alarms[0].label")
        a0(ok)["label"] = "😀".repeat(19) + "\uFFFD"
        T.eq("mirror.parity.label-emoji-ok", LinkMirror.validate(ok), null)
    }

    // ------------------------------------------------------------------ coordinator item 3

    private fun updatedAtRule() {
        val bad = F.alarm(41, 6, 0).copy(updatedBy = "agent:Bad Name!", updatedAt = F.NOW, createdBy = "agent:" + "x".repeat(40))
        val j = LinkWire.alarmJson(bad, "")
        T.eq("mirror.updatedAt.malformed-agent.by", j?.get("updatedBy"), "other")
        T.eq("mirror.updatedAt.malformed-agent.created", j?.get("createdBy"), "other")
        T.check("mirror.updatedAt.malformed-agent.not-sent", j != null && "updatedAt" !in j) { "${j?.keys}" }
        T.eq("mirror.updatedAt.malformed-agent.valid", LinkMirror.validateAlarm(j), null)
        val good = F.alarm(42, 6, 0, by = "agent:aide").copy(updatedAt = F.NOW)
        T.eq("mirror.updatedAt.agent.sent", LinkWire.alarmJson(good, "")?.get("updatedAt"), F.NOW)
        T.check("mirror.updatedAt.sendsUpdatedAt-emitted", !LinkWire.sendsUpdatedAt("agent:Bad Name!") && !LinkWire.sendsUpdatedAt("agent:") && LinkWire.sendsUpdatedAt("agent:claude-code"))
        // the same through the backup-doc path
        val doc = LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 1, "alarms" to listOf(
            LinkJson.parseObject(LinkJson.write(LinkWire.alarmJson(F.alarm(43, 7, 0), "")!!))!!.toMutableMap().also {
                it["updatedBy"] = "agent:UPPER"; it["updatedAt"] = 123L; it["createdAt"] = 5L; it["order"] = 2L })))
        val (f, stripped) = LinkWire.filterDoc(doc)
        val a = (f?.get("alarms") as? List<*>)?.singleOrNull() as? Map<*, *>
        T.check("mirror.updatedAt.doc.malformed-agent", a != null && a["updatedBy"] == "other" && "updatedAt" !in a) { "$a" }
        T.check("mirror.updatedAt.doc.stripped-created-order", "alarms[].createdAt" in stripped && "alarms[].order" in stripped && "alarms[].updatedAt" !in stripped) { "$stripped" }
        T.eq("mirror.updatedAt.doc.valid", LinkMirror.validateAlarm(a, "a"), null)
    }

    // ------------------------------------------------------------------ coordinator item 4: odd alarms / changes

    private fun edgeUpload() {
        val lone = Char(0xD800).toString()
        val worst = linkedMapOf<String, Any?>(
            "uuid" to F.u(51), "hour" to 6L, "minute" to 30L, "days" to 31L, "date" to "2026-02-30", "enabled" to true,
            "label" to "  \uFEFF\u202EGym\u0007 " + "z".repeat(60) + "\u2066 ", "groupUuid" to "bad uuid!",
            "series" to linkedMapOf("style" to "hourly", "intervalMin" to 45L, "count" to 3L, "extra" to 1L), "skipDaysOff" to "yes",
            "pausedUntil" to "1999-01-01", "skipOccurrence" to -1L, "skipRingAt" to 1e15, "sound" to "content://media/77", "volume" to 300L,
            "vibrate" to null, "vibrationPattern" to 9L, "snoozeMin" to 99L, "snoozeMax" to 0L, "gradualSec" to -5L, "wakeCheckMin" to 7L,
            "sunriseMin" to 13L, "createdBy" to "app:com.example.secret", "updatedBy" to "agent:BAD", "updatedAt" to 5L,
            "createdAt" to 1L, "order" to 3L, "group" to "Work", "foo" to listOf(1L),
        )
        val normal = LinkJson.parseObject(LinkJson.write(LinkWire.alarmJson(F.alarm(52, 8, 0, by = "agent:aide").copy(updatedAt = F.NOW), "")!!))!!
        val alarms = listOf(
            worst,
            linkedMapOf("uuid" to "", "hour" to 7L, "minute" to 0L, "days" to 0L, "enabled" to true),       // no uuid: left out
            normal.toMutableMap().also { it["uuid"] = F.u(53); it["hour"] = 24L },                            // bad hour: left out
            normal,
            normal.toMutableMap().also { it["label"] = "dup" },                                                // duplicate uuid: left out
            normal.toMutableMap().also { it["uuid"] = F.u(54); it["label"] = "x".repeat(39) + "😀" },         // 41 units: cut, pair kept whole
            normal.toMutableMap().also { it["uuid"] = F.u(55); it["hour"] = 7.0; it["volume"] = 50.5 },     // integral double ok, 50.5 → default
            "not an object",
        )
        val doc = LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 1, "exportedAt" to -3L, "zone" to "+08:00",
            "appVersionName" to "0.3.0\u0000β", "appVersionCode" to 3_000_000_000L, "alarms" to alarms,
            "groups" to listOf(linkedMapOf("uuid" to "bad!", "enabled" to true), linkedMapOf("uuid" to F.G2, "enabled" to "no", "name" to "Secret group", "collapsed" to true)),
            "daysOff" to linkedMapOf("usHolidays" to "x", "holidays" to listOf("us.new_year", "BAD KEY", "us.new_year"), "extra" to 1L,
                "ranges" to listOf(
                    linkedMapOf("start" to "2026-12-24", "end" to "2026-12-26", "note" to "\u202EXmas   " + "y".repeat(50), "from" to "x", "to" to "y"),
                    linkedMapOf("start" to "2026-12-30", "end" to "2026-12-01"),
                    linkedMapOf("start" to "2026-12-31", "end" to "2026-12-31", "note" to 5L)),
                "workdays" to listOf("2026-13-01", "2026-11-14", "2026-11-14"))))
        val oddAlarm = F.alarm(61, 9, 0, by = "agent:aide").copy(label = "\u202E" + "w".repeat(50) + lone, volume = 999, wakeCheckMin = 4,
            sunriseMin = 7, snoozeMax = 0, vibrationPattern = -1, gradualSec = 9999, sound = "file:///sdcard/x.mp3",
            series = Series(intervalMin = 500, count = 50, style = Series.REPEAT), updatedBy = "agent:Not Valid", updatedAt = F.NOW)
        val noUuid = F.alarm(62, 9, 0).copy(uuid = "")
        fun ch(by: String, rid: String, note: String, before: Alarm?, after: Alarm?, uuid: String = F.U1, at: Long = F.NOW) =
            Change(seq = 0, at = at, by = by, action = ChangeAction.EDIT, alarmUuid = uuid, before = before, after = after, requestId = rid,
                status = ApplyStatus.APPLIED, note = note)
        var log = ChangeLog()
        for (c in listOf(
            ch("agent:aide", "aide:r1", "ok", F.alarm(1, 7, 0), F.alarm(1, 7, 15)),
            ch("agent:aide", "bad id with spaces", "é\nnote\u0000" + "n".repeat(2000), oddAlarm, noUuid, uuid = "x y"),
            ch("agent:aide", "aide:r3", "", null, oddAlarm, uuid = ""),
            ch("agent:aide", "aide:r4", "negative at", null, null, at = -5),
        )) log = Changes.append(log, c)
        val pend = listOf(
            PendingApproval(F.cid(1), "aide:p1", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + 1, "{}", "guard:user-alarm"),
            PendingApproval(F.cid(2), "bad request id!", "aide", AgentLevel.FULL, ChangeAction.EDIT, F.U1, F.NOW, F.NOW + 1, "{}", "guard:user-alarm"),
            PendingApproval(F.cid(3), "x:p3", "Bad Agent", AgentLevel.FULL, ChangeAction.EDIT, "not a uuid", -7, F.NOW + 1, "{}", "guard:user-alarm"),
        )
        val next = mapOf(F.U1 to F.NOW + 60_000, F.u(52) to 2e14.toLong(), "nope" to 5L)
        val u = LinkWire.encodeUpload(doc, 9, "GMT+08:00", next, log.entries, pend) { "" }
        T.check("mirror.edge.built", u.body != null && u.error == null) { "${u.error} ${u.stripped}" }
        val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) } ?: return
        T.eq("mirror.edge.server-valid", LinkMirror.validate(o), null)
        T.eq("mirror.edge.shape", shape(o), null)
        val d = o["doc"] as Map<*, *>
        val al = (d["alarms"] as List<*>).map { it as Map<*, *> }
        T.eq("mirror.edge.alarms-kept", al.map { it["uuid"] }, listOf(F.u(51), F.u(52), F.u(54), F.u(55)))
        val w = al[0]
        T.eq("mirror.edge.worst.label", w["label"], "Gym " + "z".repeat(36))
        T.eq("mirror.edge.worst.values", listOf(w["date"], w["groupUuid"], w["series"], w["skipDaysOff"], w["pausedUntil"], w["skipOccurrence"], w["skipRingAt"],
            w["sound"], w["volume"], w["vibrate"], w["vibrationPattern"], w["snoozeMin"], w["snoozeMax"], w["gradualSec"], w["wakeCheckMin"], w["sunriseMin"]),
            listOf(null, "", null, false, null, 0L, 0L, "custom", 100L, true, 0L, 60L, -1L, 0L, 0L, 0L))
        T.check("mirror.edge.worst.by", w["createdBy"] == "app" && w["updatedBy"] == "other" && "updatedAt" !in w && u.body?.contains("com.example.secret") == false) { "$w" }
        T.check("mirror.edge.agent-keeps-updatedAt", al[1]["updatedAt"] == F.NOW)
        T.eq("mirror.edge.emoji-cut", al[2]["label"], "x".repeat(39))
        T.check("mirror.edge.integral-double", al[3]["hour"] == 7L && al[3]["volume"] == 70L) { "${al[3]}" }
        T.check("mirror.edge.left-out-noted", u.stripped.count { it == "fixed:alarms[]-unusable-left-out" } >= 1 && "fixed:alarms[]-duplicate-uuid-left-out" in u.stripped) { "${u.stripped}" }
        T.eq("mirror.edge.zone", o["zone"], "Etc/GMT-8")
        T.eq("mirror.edge.doc-zone", d["zone"], "Etc/GMT-8")
        T.check("mirror.edge.doc-fields", "exportedAt" !in d && "appVersionCode" !in d && d["appVersionName"] == "0.3.0__") { "$d" }
        T.eq("mirror.edge.groups", d["groups"], listOf(mapOf("uuid" to F.G2, "enabled" to true)))
        val dof = d["daysOff"] as Map<*, *>
        T.eq("mirror.edge.daysOff", listOf(dof["usHolidays"], dof["holidays"], dof["workdays"]), listOf(false, listOf("us.new_year"), listOf("2026-11-14")))
        T.eq("mirror.edge.ranges", dof["ranges"], listOf(mapOf("start" to "2026-12-24", "end" to "2026-12-26", "note" to "Xmas   " + "y".repeat(33)),
            mapOf("start" to "2026-12-31", "end" to "2026-12-31", "note" to "")))
        val chs = (o["changes"] as List<*>).map { it as Map<*, *> }
        T.eq("mirror.edge.changes-kept", chs.size, 3)
        val c2 = chs[1]
        T.check("mirror.edge.change-normalised", c2["requestId"] == null && c2["alarmUuid"] == "" && c2["after"] == null &&
            (c2["note"] as String).length == 1024 && (c2["note"] as String).startsWith("__note_")) { "$c2" }
        val ob = c2["before"] as Map<*, *>
        T.check("mirror.edge.change-before-normalised", ob["label"] == "w".repeat(40) && ob["volume"] == 100L && ob["wakeCheckMin"] == 0L &&
            ob["series"] == null && ob["sound"] == "custom" && ob["updatedBy"] == "other" && "updatedAt" !in ob) { "$ob" }
        T.eq("mirror.edge.pending", (o["pendingApprovals"] as List<*>).map { (it as Map<*, *>)["requestId"] to it["by"] },
            listOf("aide:p1" to "agent:aide", "x:p3" to "other"))
        T.check("mirror.edge.pending-normalised", ((o["pendingApprovals"] as List<*>)[1] as Map<*, *>).let { it["alarmUuid"] == "" && it["at"] == 0L })
        T.eq("mirror.edge.next", o["next"], mapOf(F.U1 to F.NOW + 60_000))
        T.eq("mirror.edge.alarmJson-no-uuid", LinkWire.alarmJson(noUuid, ""), null)
        // the ack "after" path (SyncPlan.alarmAfter → alarmJson) is valid too, and small
        val after = LinkWire.alarmJson(oddAlarm, "")
        T.eq("mirror.edge.ack-after-valid", LinkMirror.validateAlarm(after), null)
        T.check("mirror.edge.ack-after-kept", LinkJson.parseObject(LinkWire.encodeAck(com.lulabs.wakelu.link.Ack(F.cid(9), com.lulabs.wakelu.link.Ack.APPLIED, "", F.U1, after)))?.get("after") != null)
        // a doc in a future format version is still refused upstream with the server's path, never sent
        val v2 = LinkWire.encodeUpload(LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 2, "alarms" to emptyList<Any?>())), 1, "UTC", emptyMap(), emptyList(), emptyList()) { "" }
        T.check("mirror.edge.doc-version-guard", v2.body == null && v2.error == "doc:version") { "${v2.error}" }   // 0.4 l4: filterDoc refuses first
    }

    // ------------------------------------------------------------------ count cap 500 + size: never "too-big" forever

    private fun big() {
        // 520 alarms (the phone allows 1000): 500 go up, every enabled one first, "truncated": true
        var d = F.base()
        for (i in 0 until 520) d = d.withAlarm(F.alarm(7000L + i, i % 24, i % 60, days = Days.WEEKDAYS, enabled = i % 20 != 0))
        val doc = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val u = LinkWire.encodeUpload(doc, 1, "America/Los_Angeles", emptyMap(), emptyList(), emptyList()) { "" }
        val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) }
        val al = ((o?.get("doc") as? Map<*, *>)?.get("alarms") as? List<*>).orEmpty().map { it as Map<*, *> }
        val enabledAll = 520 - 26 + 4   // 26 of the 520 disabled; base U1, U2, U3, U5 enabled (U4 off, U6 test)
        T.check("mirror.cap.500", u.error == null && al.size == 500 && al.count { it["enabled"] == true } == enabledAll) { "${u.error} n=${al.size} on=${al.count { it["enabled"] == true }}" }
        T.check("mirror.cap.truncated", (o?.get("doc") as? Map<*, *>)?.get("truncated") == true && "fixed:alarms-over-500" in u.stripped) { "${u.stripped}" }
        T.eq("mirror.cap.valid", o?.let { LinkMirror.validate(it) }, null)
        // 500 alarms at the size limit (20-emoji labels, a series, a 40-char built-in tone, paused): ~300 KB of doc alone
        var h = F.store(groups = F.GROUPS)
        for (i in 0 until 500) h = h.withAlarm(F.alarm(9000L + i, i % 24, i % 60, days = Days.WEEKDAYS, by = "agent:claude-code", enabled = i % 4 != 0,
            sound = "builtin:" + "a".repeat(32)).copy(label = "😀".repeat(20), series = Series(intervalMin = 5, count = 10),
            pausedUntil = F.TODAY.plusDays(30), skipOccurrence = F.NOW + i, skipRingAt = F.NOW + i, updatedAt = F.NOW))
        val hd = Backup.encode(Backup.fromStore(h, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val hu = LinkWire.encodeUpload(hd, 2, "America/Los_Angeles", emptyMap(), emptyList(), emptyList()) { "" }
        val ho = hu.body?.let { LinkJson.parseObject(it, 1 shl 20) }
        val hal = ((ho?.get("doc") as? Map<*, *>)?.get("alarms") as? List<*>).orEmpty().map { it as Map<*, *> }
        T.check("mirror.size.trimmed-to-fit", hu.error == null && hu.body != null && LinkJson.utf8Len(hu.body!!) <= LinkWire.UPLOAD_MAX_BYTES &&
            hal.size in 300..499 && "fixed:alarms-trimmed-to-fit" in hu.stripped) { "${hu.error} n=${hal.size} ${hu.stripped}" }
        T.check("mirror.size.disabled-first", hal.size >= 375 && hal.count { it["enabled"] == true } == 375 || hal.size < 375 && hal.all { it["enabled"] == true }) { "n=${hal.size} on=${hal.count { it["enabled"] == true }}" }
        T.check("mirror.size.truncated", (ho?.get("doc") as? Map<*, *>)?.get("truncated") == true)
        T.eq("mirror.size.valid", ho?.let { LinkMirror.validate(it) }, null)
    }

    private fun zones() {
        T.eq("mirror.zone.map", listOf("America/Los_Angeles", "Asia/Taipei", "UTC", "Etc/GMT-8", "+08:00", "GMT-05:00", "UTC+3", "Z", "UT", "+05:30", "Not/AZone", "", "GMT")
            .map { LinkMirror.wireZone(it) },
            listOf("America/Los_Angeles", "Asia/Taipei", "UTC", "Etc/GMT-8", "Etc/GMT-8", "Etc/GMT+5", "Etc/GMT-3", "UTC", "UTC", "UTC", "UTC", "UTC", "GMT"))
        T.check("mirror.zone.all-valid", listOf("+14:00", "-12:00", "+18:00", "GMT+8").all { LinkMirror.zoneOk(LinkMirror.wireZone(it)) })
    }

    // ------------------------------------------------------------------ fuzz: garbage alarms never break the upload

    private fun fuzz() {
        val rnd = java.util.Random(20261108)
        val texts = listOf("", " ", "Gym", "a\u202Eb", "\uFEFF", "x".repeat(41), "😀".repeat(25), "\u0000", "\u2028", "é", "  pad  ", "\u2066i\u2069", "\uFFFD")
        fun junk(): Any? = when (rnd.nextInt(12)) {
            0 -> null; 1 -> rnd.nextBoolean(); 2 -> rnd.nextInt(200) - 50L; 3 -> rnd.nextLong(); 4 -> rnd.nextDouble() * 100
            5 -> texts[rnd.nextInt(texts.size)]; 6 -> listOf(1L, "a"); 7 -> linkedMapOf("style" to "repeat", "intervalMin" to rnd.nextInt(130).toLong(), "count" to rnd.nextInt(12).toLong())
            8 -> "2026-0${1 + rnd.nextInt(9)}-${10 + rnd.nextInt(25)}"; 9 -> "agent:" + listOf("aide", "Bad", "", "x".repeat(33))[rnd.nextInt(4)]
            10 -> F.u(rnd.nextInt(20).toLong()); else -> rnd.nextInt(24).toLong()
        }
        val keys = LinkWire.ALARM_KEYS.toList() + listOf("createdAt", "order", "group", "isTest", "zzz")
        var bad = 0; var noBody = 0; var shapeBad = 0
        var firstFail = ""
        for (i in 0 until 400) {
            val list = (0 until 1 + rnd.nextInt(6)).map {
                val m = LinkJson.parseObject(LinkJson.write(LinkWire.alarmJson(F.alarm(3000L + rnd.nextInt(40), rnd.nextInt(24), rnd.nextInt(60), by = "agent:aide").copy(updatedAt = F.NOW), "")!!))!!.toMutableMap()
                repeat(1 + rnd.nextInt(6)) { m[keys[rnd.nextInt(keys.size)]] = junk() }
                if (rnd.nextInt(5) == 0) m.remove(keys[rnd.nextInt(keys.size)])
                if (m["isTest"] != null && m["isTest"] != false) m.remove("isTest")
                m
            }
            fuzzAlarms += list.size
            val docJson = LinkJson.write(linkedMapOf("format" to "wakelu.backup", "version" to 1, "zone" to junk(), "alarms" to list,
                "daysOff" to linkedMapOf("usHolidays" to junk(), "holidays" to listOf(junk(), "us.labor"), "workdays" to listOf(junk()),
                    "ranges" to listOf(linkedMapOf("start" to junk(), "end" to junk(), "note" to junk())))))
            val oddA = F.alarm(4000L + i, rnd.nextInt(24), rnd.nextInt(60)).copy(label = texts[rnd.nextInt(texts.size)] + texts[rnd.nextInt(texts.size)],
                volume = rnd.nextInt(400) - 100, snoozeMax = rnd.nextInt(15) - 3, wakeCheckMin = rnd.nextInt(12), updatedBy = if (rnd.nextBoolean()) "agent:aide" else "agent:B A D",
                updatedAt = rnd.nextLong())
            val log = Changes.append(ChangeLog(), Change(seq = 0, at = F.NOW, by = "agent:aide", action = ChangeAction.EDIT, alarmUuid = oddA.uuid,
                before = oddA, after = oddA, requestId = "aide:f$i", status = ApplyStatus.APPLIED, note = texts[rnd.nextInt(texts.size)]))
            val u = LinkWire.encodeUpload(docJson, i.toLong(), listOf("America/Los_Angeles", "+08:00", "Z", "Bogus/Zone")[rnd.nextInt(4)], emptyMap(), log.entries, emptyList()) { "" }
            fuzzDocs++
            val o = u.body?.let { LinkJson.parseObject(it, 1 shl 20) }
            if (o == null) { noBody++; if (firstFail.isEmpty()) firstFail = "no body: ${u.error}"; continue }
            LinkMirror.validate(o)?.let { bad++; if (firstFail.isEmpty()) firstFail = it }
            shape(o)?.let { shapeBad++; if (firstFail.isEmpty()) firstFail = "shape $it" }
        }
        T.check("mirror.fuzz.always-uploadable($fuzzDocs docs, $fuzzAlarms alarms)", noBody == 0 && bad == 0 && shapeBad == 0) { "noBody=$noBody bad=$bad shape=$shapeBad first=$firstFail" }
    }
}
