package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.Rules
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * PROTOCOL v1.3 "Upload body", phone side (pure, no android.*). Two halves:
 *
 *  - [validate] / [validateAlarm]: a Kotlin port of the server's STRICT check (server/src/mirror.js validateState +
 *    format.js, Link 0.3.0). The server refuses the WHOLE upload with
 *    400 "bad-mirror:<path>" on one bad key or value; this returns the same "bad-mirror:<path>" (null = accepted).
 *  - the normalisers ([alarm], [doc], [change], [pending], [next], [wireZone]): turn whatever the phone has into
 *    v1.3-valid JSON — exact key sets, values in range, labels/notes cleaned (control, bidi, BOM, lone surrogates
 *    removed; Kotlin-trimmed; at most 40 UTF-16 units). Something that cannot be repaired (an alarm without a usable
 *    uuid or time) is LEFT OUT of the upload instead, so one odd alarm can never make every upload fail forever. The
 *    phone keeps everything; only the mirror omits it.
 *
 * LinkWire.encodeUpload runs the normalisers, then [validate] once more as a last guard (a failure there is a bug,
 * reported as the upload error, never sent).
 */
object LinkMirror {
    // ------------------------------------------------------------------ the server's limits (mirror.js)
    const val EPOCH_MAX = 100_000_000_000_000L
    const val SAFE_INT_MAX = 9_007_199_254_740_991L
    const val MAX_DEPTH = 8
    const val ALARMS_MAX = 500
    const val GROUPS_MAX = 200
    const val HOLIDAYS_MAX = 200
    const val RANGES_MAX = 1000
    const val WORKDAYS_MAX = 2000
    const val NEXT_MAX = 500
    const val LIST_MAX = 50
    const val LABEL_MAX = 40
    const val NOTE_MAX = 40
    const val CHANGE_NOTE_MAX = 1024
    const val VERSION_NAME_MAX = 32
    const val VERSION_CODE_MAX = 2_100_000_000L

    val TOP_REQUIRED = listOf("link", "deviceSeq", "zone", "doc")
    val TOP_OPTIONAL = listOf("next", "changes", "pendingApprovals")
    val DOC_REQUIRED = listOf("format", "version", "sections")
    val DOC_OPTIONAL = listOf("exportedAt", "zone", "appVersionName", "appVersionCode", "alarms", "groups", "daysOff", "truncated")
    /** Every one required; "updatedAt" is allowed (optional) only when updatedBy starts with "agent:". */
    val ALARM_KEYS = listOf("uuid", "hour", "minute", "days", "date", "enabled", "label", "groupUuid", "series", "skipDaysOff",
        "pausedUntil", "skipOccurrence", "skipRingAt", "sound", "volume", "vibrate", "vibrationPattern", "snoozeMin", "snoozeMax",
        "gradualSec", "wakeCheckMin", "sunriseMin", "createdBy", "updatedBy")
    val GROUP_KEYS = listOf("uuid", "enabled")
    val DAYS_OFF_KEYS = listOf("usHolidays", "holidays", "ranges", "workdays")
    val RANGE_REQUIRED = listOf("start", "end")
    val RANGE_OPTIONAL = listOf("note")
    val SERIES_KEYS = listOf("style", "intervalMin", "count")
    val CHANGE_REQUIRED = listOf("seq", "at", "by", "action", "status")
    val CHANGE_OPTIONAL = listOf("alarmUuid", "before", "after", "requestId", "note")
    val PENDING_KEYS = listOf("requestId", "by", "action", "alarmUuid", "at")
    val ACTIONS = setOf("ADD", "EDIT", "ENABLE", "DISABLE", "SKIP_NEXT", "CANCEL_SKIP", "PAUSE", "RESUME", "DELETE", "DAYS_OFF",
        "RESTORE", "UNDO")
    val STATUSES = setOf("APPLIED", "REJECTED", "NEEDS_APPROVAL", "DUPLICATE")
    val SECTIONS = setOf("ALARMS", "DAYSOFF")
    val WAKE = setOf(0L, 3L, 5L, 10L)
    val SUNRISE = setOf(0L, 5L, 10L, 15L, 20L, 30L)

    private val UUID_RE = Regex("^[A-Za-z0-9-]{1,64}$")
    private val BY_RE = Regex("^(user|restore|deeplink|app|other|agent:[a-z0-9][a-z0-9-]{0,31})$")
    private val SOUND_RE = Regex("^(|custom|builtin:[a-z0-9_]{1,32})$")
    private val HOLIDAY_RE = Regex("^[a-z]{2}\\.[a-z0-9_]{1,40}$")
    private val REQUEST_RE = Regex("^[A-Za-z0-9._:-]{0,64}$")
    private val NOTE_RE = Regex("^[\\x20-\\x7e]{0,1024}$")
    private val VERSION_RE = Regex("^[\\x20-\\x7e]{0,32}$")
    private val ZONE_RE = Regex("^[A-Za-z0-9_+\\-/]+$")
    private val DATE_RE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val NON_PRINTABLE = Regex("[^\\x20-\\x7e]")
    private val OFFSET_PREFIX = Regex("^(GMT|UTC|UT)[+-]")

    // ================================================================== shared value rules

    /** JSON integer: Int / Long / Short / Byte, or an integral Double (JS Number.isInteger). */
    fun int(v: Any?): Long? = when (v) {
        is Long -> v
        is Int -> v.toLong()
        is Short -> v.toLong()
        is Byte -> v.toLong()
        is Double -> if (v.isFinite() && v == Math.rint(v) && Math.abs(v) <= SAFE_INT_MAX.toDouble()) v.toLong() else null
        is Float -> int(v.toDouble())
        else -> null
    }

    private fun isInt(v: Any?, lo: Long, hi: Long): Boolean = int(v)?.let { it in lo..hi } == true

    /** mirror.js phoneDate: a real calendar date "YYYY-MM-DD", 2000-01-01 … 2100-12-31. */
    fun phoneDate(v: Any?): Boolean {
        if (v !is String || !DATE_RE.matches(v)) return false
        val d = runCatching { LocalDate.parse(v) }.getOrNull() ?: return false
        return d.toString() == v && v >= "2000-01-01" && v <= "2100-12-31"
    }

    /** mirror.js PHONE_BAD (= Rules.badChar): C0, DEL, C1, LS/PS, bidi embeddings/overrides/isolates. */
    private fun phoneBad(c: Char): Boolean = Rules.badChar(c)

    /** mirror.js cleanText(s, max): Kotlin trim, then ≤ max UTF-16 units, no lone surrogate, no bad character. */
    fun cleanTextOk(v: Any?, max: Int): Boolean =
        v is String && v.trim().length <= max && !Rules.hasLoneSurrogate(v) && v.none { phoneBad(it) }

    /** mirror.js validZone, minus Intl: 1–64 chars of [A-Za-z0-9_+-/] that java.time also knows. */
    fun zoneOk(v: Any?): Boolean = v is String && v.isNotEmpty() && v.length <= 64 && ZONE_RE.matches(v) &&
        runCatching { ZoneId.of(v) }.isSuccess

    // ================================================================== validator (mirror.js port)

    private class Bad(val path: String) : RuntimeException(path)

    private fun fail(path: String): Nothing = throw Bad(path)

    private fun tooDeep(v: Any?, cap: Int, d: Int = 1): Boolean {
        if (v !is Map<*, *> && v !is List<*>) return false
        if (d > cap) return true
        val kids = if (v is Map<*, *>) v.values else (v as List<*>)
        for (x in kids) if (tooDeep(x, cap, d + 1)) return true
        return false
    }

    private fun keys(o: Any?, path: String, required: List<String>, optional: List<String> = emptyList()): Map<*, *> {
        if (o !is Map<*, *>) fail(path)
        for (k in o.keys) if (k !is String || (k !in required && k !in optional)) fail("$path.${k.toString().take(40)}")
        for (k in required) if (!o.containsKey(k)) fail("$path.$k")
        return o
    }

    private fun checkSeries(s: Any?, path: String) {
        if (s == null) return
        val m = keys(s, path, SERIES_KEYS)
        val style = m["style"]
        if (style != "repeat" && style != "hourly") fail("$path.style")
        val i = int(m["intervalMin"]) ?: fail("$path.intervalMin")
        val c = int(m["count"]) ?: fail("$path.count")
        if (style == "repeat") {
            if (i < 1 || i > 120) fail("$path.intervalMin")
            if (c < 1 || c > 10) fail("$path.count")
        } else {
            if (i < 60 || i > 720 || i % 30 != 0L) fail("$path.intervalMin")
            if (c < 1 || c > 23 || i * c > 1439) fail("$path.count")
        }
    }

    private fun checkAlarm(a: Any?, path: String) {
        if (a !is Map<*, *>) fail(path)
        val agentEdited = (a["updatedBy"] as? String)?.startsWith("agent:") == true
        keys(a, path, ALARM_KEYS, if (agentEdited) listOf("updatedAt") else emptyList())
        fun p(k: String) = "$path.$k"
        if ((a["uuid"] as? String)?.let { UUID_RE.matches(it) } != true) fail(p("uuid"))
        if (!isInt(a["hour"], 0, 23)) fail(p("hour"))
        if (!isInt(a["minute"], 0, 59)) fail(p("minute"))
        if (!isInt(a["days"], 0, 127)) fail(p("days"))
        if (a["date"] != null && !phoneDate(a["date"])) fail(p("date"))
        if (a["enabled"] !is Boolean) fail(p("enabled"))
        if (!cleanTextOk(a["label"], LABEL_MAX)) fail(p("label"))
        val g = a["groupUuid"]
        if (g !is String || (g != "" && !UUID_RE.matches(g))) fail(p("groupUuid"))
        checkSeries(a["series"], p("series"))
        if (a["skipDaysOff"] !is Boolean) fail(p("skipDaysOff"))
        if (a["pausedUntil"] != null && !phoneDate(a["pausedUntil"])) fail(p("pausedUntil"))
        if (!isInt(a["skipOccurrence"], 0, EPOCH_MAX)) fail(p("skipOccurrence"))
        if (!isInt(a["skipRingAt"], 0, EPOCH_MAX)) fail(p("skipRingAt"))
        if ((a["sound"] as? String)?.let { SOUND_RE.matches(it) } != true) fail(p("sound"))
        if (!isInt(a["volume"], 0, 100)) fail(p("volume"))
        if (a["vibrate"] !is Boolean) fail(p("vibrate"))
        if (!isInt(a["vibrationPattern"], 0, 3)) fail(p("vibrationPattern"))
        if (!isInt(a["snoozeMin"], 0, 60)) fail(p("snoozeMin"))
        if (!(int(a["snoozeMax"]) == -1L || isInt(a["snoozeMax"], 1, 10))) fail(p("snoozeMax"))
        if (!isInt(a["gradualSec"], 0, 600)) fail(p("gradualSec"))
        if (int(a["wakeCheckMin"]) !in WAKE) fail(p("wakeCheckMin"))
        if (int(a["sunriseMin"]) !in SUNRISE) fail(p("sunriseMin"))
        if ((a["createdBy"] as? String)?.let { BY_RE.matches(it) } != true) fail(p("createdBy"))
        if ((a["updatedBy"] as? String)?.let { BY_RE.matches(it) } != true) fail(p("updatedBy"))
        if (a.containsKey("updatedAt") && !isInt(a["updatedAt"], 0, EPOCH_MAX)) fail(p("updatedAt"))
    }

    private fun checkDaysOff(d: Any?, path: String) {
        val m = keys(d, path, DAYS_OFF_KEYS)
        if (m["usHolidays"] !is Boolean) fail("$path.usHolidays")
        val h = m["holidays"] as? List<*> ?: fail("$path.holidays")
        if (h.size > HOLIDAYS_MAX) fail("$path.holidays")
        h.forEachIndexed { i, x -> if ((x as? String)?.let { HOLIDAY_RE.matches(it) } != true) fail("$path.holidays[$i]") }
        val r = m["ranges"] as? List<*> ?: fail("$path.ranges")
        if (r.size > RANGES_MAX) fail("$path.ranges")
        r.forEachIndexed { i, x ->
            val q = "$path.ranges[$i]"
            val rm = keys(x, q, RANGE_REQUIRED, RANGE_OPTIONAL)
            if (!phoneDate(rm["start"])) fail("$q.start")
            if (!phoneDate(rm["end"]) || (rm["end"] as String) < (rm["start"] as String)) fail("$q.end")
            if (rm.containsKey("note") && !cleanTextOk(rm["note"], NOTE_MAX)) fail("$q.note")
        }
        val w = m["workdays"] as? List<*> ?: fail("$path.workdays")
        if (w.size > WORKDAYS_MAX) fail("$path.workdays")
        w.forEachIndexed { i, x -> if (!phoneDate(x)) fail("$path.workdays[$i]") }
    }

    private fun checkChange(c: Any?, path: String) {
        val m = keys(c, path, CHANGE_REQUIRED, CHANGE_OPTIONAL)
        if (!isInt(m["seq"], 0, SAFE_INT_MAX)) fail("$path.seq")
        if (!isInt(m["at"], 0, EPOCH_MAX)) fail("$path.at")
        if ((m["by"] as? String)?.let { BY_RE.matches(it) } != true) fail("$path.by")
        if (m["action"] !in ACTIONS) fail("$path.action")
        if (m["status"] !in STATUSES) fail("$path.status")
        val u = m["alarmUuid"]
        if (u != null && (u !is String || (u != "" && !UUID_RE.matches(u)))) fail("$path.alarmUuid")
        val r = m["requestId"]
        if (r != null && (r !is String || !REQUEST_RE.matches(r))) fail("$path.requestId")
        val n = m["note"]
        if (n != null && (n !is String || !NOTE_RE.matches(n))) fail("$path.note")
        for (k in listOf("before", "after")) if (m[k] != null) checkAlarm(m[k], "$path.$k")
    }

    private fun checkPending(p: Any?, path: String) {
        val m = keys(p, path, PENDING_KEYS)
        if ((m["requestId"] as? String)?.let { REQUEST_RE.matches(it) } != true) fail("$path.requestId")
        if ((m["by"] as? String)?.let { BY_RE.matches(it) } != true) fail("$path.by")
        if (m["action"] !in ACTIONS) fail("$path.action")
        val u = m["alarmUuid"]
        if (u !is String || (u != "" && !UUID_RE.matches(u))) fail("$path.alarmUuid")
        if (!isInt(m["at"], 0, EPOCH_MAX)) fail("$path.at")
    }

    private fun check(s: Any?) {
        if (s !is Map<*, *>) fail("body")
        if (tooDeep(s, MAX_DEPTH)) fail("depth")
        keys(s, "body", TOP_REQUIRED, TOP_OPTIONAL)
        if (int(s["link"]) != 1L) fail("link")
        if (!isInt(s["deviceSeq"], 0, SAFE_INT_MAX)) fail("deviceSeq")
        if (!zoneOk(s["zone"])) fail("zone")
        val d = keys(s["doc"], "doc", DOC_REQUIRED, DOC_OPTIONAL)
        if (d["format"] != "wakelu.backup") fail("doc.format")
        if (int(d["version"]) != 1L) fail("doc.version")
        val secs = d["sections"] as? List<*> ?: fail("doc.sections")
        if (secs.isEmpty() || secs.size > 4) fail("doc.sections")
        secs.forEachIndexed { i, x ->
            if (x !is String || x.length > 16 || x.uppercase().replace(Regex("[^A-Z]"), "") !in SECTIONS) fail("doc.sections[$i]")
        }
        if (d.containsKey("exportedAt") && !isInt(d["exportedAt"], 0, EPOCH_MAX)) fail("doc.exportedAt")
        if (d.containsKey("zone") && d["zone"] != "" && !zoneOk(d["zone"])) fail("doc.zone")
        if (d.containsKey("appVersionName") && (d["appVersionName"] as? String)?.let { VERSION_RE.matches(it) } != true) fail("doc.appVersionName")
        if (d.containsKey("appVersionCode") && !isInt(d["appVersionCode"], 0, VERSION_CODE_MAX)) fail("doc.appVersionCode")
        if (d.containsKey("truncated") && d["truncated"] !is Boolean) fail("doc.truncated")
        if (d.containsKey("alarms")) {
            val al = d["alarms"] as? List<*> ?: fail("doc.alarms")
            if (al.size > ALARMS_MAX) fail("doc.alarms")
            val seen = HashSet<Any?>()
            al.forEachIndexed { i, a ->
                checkAlarm(a, "doc.alarms[$i]")
                if (!seen.add((a as Map<*, *>)["uuid"])) fail("doc.alarms[$i].uuid")
            }
        }
        if (d.containsKey("groups")) {
            val gl = d["groups"] as? List<*> ?: fail("doc.groups")
            if (gl.size > GROUPS_MAX) fail("doc.groups")
            gl.forEachIndexed { i, g ->
                val gm = keys(g, "doc.groups[$i]", GROUP_KEYS)
                if ((gm["uuid"] as? String)?.let { UUID_RE.matches(it) } != true) fail("doc.groups[$i].uuid")
                if (gm["enabled"] !is Boolean) fail("doc.groups[$i].enabled")
            }
        }
        if (d.containsKey("daysOff")) checkDaysOff(d["daysOff"], "doc.daysOff")
        if (s.containsKey("next")) {
            val nx = s["next"] as? Map<*, *> ?: fail("next")
            if (nx.size > NEXT_MAX) fail("next")
            for ((k, v) in nx) if (k !is String || !UUID_RE.matches(k) || !isInt(v, 0, EPOCH_MAX)) fail("next.${k.toString().take(64)}")
        }
        if (s.containsKey("changes")) {
            val cl = s["changes"] as? List<*> ?: fail("changes")
            if (cl.size > LIST_MAX) fail("changes")
            cl.forEachIndexed { i, c -> checkChange(c, "changes[$i]") }
        }
        if (s.containsKey("pendingApprovals")) {
            val pl = s["pendingApprovals"] as? List<*> ?: fail("pendingApprovals")
            if (pl.size > LIST_MAX) fail("pendingApprovals")
            pl.forEachIndexed { i, p -> checkPending(p, "pendingApprovals[$i]") }
        }
    }

    private inline fun attempt(fn: () -> Unit): String? = try { fn(); null } catch (e: Bad) { "bad-mirror:" + e.path }

    /** null when the v1.3 server would accept this PUT /v1/phone/state body, else "bad-mirror:<path>". */
    fun validate(body: Map<String, Any?>): String? = attempt { check(body) }

    /** One alarm in Link JSON (change before/after, ack "after"): null when valid, else "bad-mirror:<path>". */
    fun validateAlarm(a: Any?, path: String = "after"): String? = attempt { if (tooDeep(a, 3)) fail(path); checkAlarm(a, path) }

    // ================================================================== normalisers

    /** A label / note the server accepts: bad characters, BOM and lone surrogates removed, Kotlin-trimmed, cut to
     *  [max] UTF-16 units without splitting a surrogate pair (Rules.repairText, plus U+FEFF). */
    fun text(raw: Any?, max: Int): String = if (raw !is String) "" else Rules.repairText(raw.replace("\uFEFF", ""), max).first

    /** Printable-ASCII text (change-log notes, version names): anything else becomes "_", cut to [max]. */
    fun ascii(raw: Any?, max: Int): String = if (raw !is String) "" else raw.replace(NON_PRINTABLE, "_").take(max)

    private fun uuidOrNull(v: Any?): String? = (v as? String)?.takeIf { UUID_RE.matches(it) }

    private fun series(v: Any?): Map<String, Any?>? {
        val m = v as? Map<*, *> ?: return null
        val style = m["style"] as? String ?: return null
        val i = int(m["intervalMin"]) ?: return null
        val c = int(m["count"]) ?: return null
        val ok = when (style) {
            "repeat" -> i in 1..120 && c in 1..10
            "hourly" -> i in 60..720 && i % 30 == 0L && c in 1..23 && i * c <= 1439
            else -> false
        }
        return if (ok) linkedMapOf("style" to style, "intervalMin" to i, "count" to c) else null
    }

    /**
     * One alarm as v1.3 JSON: exactly [ALARM_KEYS], plus "updatedAt" only when the EMITTED updatedBy is "agent:*"
     * (a malformed agent name is emitted as "other", so its updatedAt is left out as well). Repairs what it can (label cleaned,
     * settings outside their range → the nearest valid value or the app default, a bad optional date → null); returns
     * null — the alarm is left out of the mirror — when uuid, hour, minute, days or enabled is unusable.
     */
    fun alarm(m: Map<*, *>): Map<String, Any?>? {
        val uuid = uuidOrNull(m["uuid"]) ?: return null
        val hour = int(m["hour"])?.takeIf { it in 0..23 } ?: return null
        val minute = int(m["minute"])?.takeIf { it in 0..59 } ?: return null
        val days = int(m["days"])?.takeIf { it in 0..127 } ?: return null
        val enabled = m["enabled"] as? Boolean ?: return null
        val createdBy = (m["createdBy"] as? String)?.let { LinkWire.sanitizeBy(it) } ?: "other"
        val updatedBy = (m["updatedBy"] as? String)?.let { LinkWire.sanitizeBy(it) } ?: "other"
        val snoozeMax: Long = int(m["snoozeMax"]).let { when { it == null -> 3L; it == -1L || it in 1..10 -> it; it > 10 -> 10L; else -> -1L } }
        val out = linkedMapOf<String, Any?>(
            "uuid" to uuid, "hour" to hour, "minute" to minute, "days" to days,
            "date" to (m["date"] as? String)?.takeIf { phoneDate(it) },
            "enabled" to enabled,
            "label" to text(m["label"], LABEL_MAX),
            "groupUuid" to ((m["groupUuid"] as? String)?.takeIf { it.isEmpty() || UUID_RE.matches(it) } ?: ""),
            "series" to series(m["series"]),
            "skipDaysOff" to (m["skipDaysOff"] as? Boolean ?: false),
            "pausedUntil" to (m["pausedUntil"] as? String)?.takeIf { phoneDate(it) },
            "skipOccurrence" to (int(m["skipOccurrence"])?.takeIf { it in 0..EPOCH_MAX } ?: 0L),
            "skipRingAt" to (int(m["skipRingAt"])?.takeIf { it in 0..EPOCH_MAX } ?: 0L),
            "sound" to ((LinkWire.sanitizeSound(m["sound"]) as? String)?.takeIf { SOUND_RE.matches(it) } ?: ""),
            "volume" to (int(m["volume"])?.coerceIn(0L, 100L) ?: 70L),
            "vibrate" to (m["vibrate"] as? Boolean ?: true),
            "vibrationPattern" to (int(m["vibrationPattern"])?.takeIf { it in 0..3 } ?: 0L),
            "snoozeMin" to (int(m["snoozeMin"])?.coerceIn(0L, 60L) ?: 5L),
            "snoozeMax" to snoozeMax,
            "gradualSec" to (int(m["gradualSec"])?.coerceIn(0L, 600L) ?: 0L),
            "wakeCheckMin" to (int(m["wakeCheckMin"])?.takeIf { it in WAKE } ?: 0L),
            "sunriseMin" to (int(m["sunriseMin"])?.takeIf { it in SUNRISE } ?: 0L),
            "createdBy" to createdBy,
            "updatedBy" to updatedBy,
        )
        if (updatedBy.startsWith("agent:")) int(m["updatedAt"])?.takeIf { it in 0..EPOCH_MAX }?.let { out["updatedAt"] = it }
        return out
    }

    private fun range(v: Any?): Map<String, Any?>? {
        val m = v as? Map<*, *> ?: return null
        val s = m["start"] as? String ?: return null
        val e = m["end"] as? String ?: return null
        if (!phoneDate(s) || !phoneDate(e) || e < s) return null
        val out = linkedMapOf<String, Any?>("start" to s, "end" to e)
        if (m.containsKey("note")) out["note"] = text(m["note"], NOTE_MAX)
        return out
    }

    /** doc.daysOff with exactly [DAYS_OFF_KEYS]; null when it is not an object. */
    fun daysOff(v: Any?): Map<String, Any?>? {
        val m = v as? Map<*, *> ?: return null
        return linkedMapOf(
            "usHolidays" to (m["usHolidays"] as? Boolean ?: false),
            "holidays" to (m["holidays"] as? List<*>).orEmpty().filterIsInstance<String>().filter { HOLIDAY_RE.matches(it) }.distinct().take(HOLIDAYS_MAX),
            "ranges" to (m["ranges"] as? List<*>).orEmpty().mapNotNull { range(it) }.take(RANGES_MAX),
            "workdays" to (m["workdays"] as? List<*>).orEmpty().filter { phoneDate(it) }.distinct().take(WORKDAYS_MAX),
        )
    }

    /** The zone id the server accepts: an IANA-style id as is; a fixed whole-hour offset ("+08:00", "GMT+8", "Z") as
     *  "UTC" / "Etc/GMT∓h" (POSIX sign); anything else → "UTC" (ring instants stay exact, only the wall-clock text
     *  agents read would be off). */
    fun wireZone(id: String): String {
        if (id == "Z" || id == "UT") return "UTC"
        val zid = runCatching { ZoneId.of(id) }.getOrNull() ?: return "UTC"
        if (zid !is ZoneOffset && !OFFSET_PREFIX.containsMatchIn(id) && zoneOk(id)) return id
        val off = zid.normalized() as? ZoneOffset ?: return "UTC"
        if (off.totalSeconds % 3600 != 0) return "UTC"
        val h = off.totalSeconds / 3600
        return when {
            h == 0 -> "UTC"
            h in 1..14 -> "Etc/GMT-$h"
            h in -12..-1 -> "Etc/GMT+${-h}"
            else -> "UTC"
        }
    }

    /**
     * The filtered backup doc (LinkWire.filterDoc, keys already limited to DOC_KEYS) made v1.3-valid in place of its
     * values. Notes what it repaired or left out in [notes] ("fixed:<what>"). "format" / "version" are not touched:
     * a doc in another format is refused upstream, a new doc version is a protocol change.
     */
    fun doc(d: Map<String, Any?>, notes: MutableList<String>): LinkedHashMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in d) {
            when (k) {
                "exportedAt" -> int(v)?.takeIf { it in 0..EPOCH_MAX }?.let { out[k] = it } ?: notes.add("fixed:doc.exportedAt")
                "zone" -> out[k] = (v as? String)?.let { if (it.isEmpty()) it else wireZone(it) } ?: ""
                "appVersionName" -> out[k] = ascii(v, VERSION_NAME_MAX)
                "appVersionCode" -> int(v)?.takeIf { it in 0..VERSION_CODE_MAX }?.let { out[k] = it } ?: notes.add("fixed:doc.appVersionCode")
                "alarms" -> {
                    val seen = HashSet<String>()
                    val list = ArrayList<Map<String, Any?>>()
                    for (raw in (v as? List<*>).orEmpty()) {
                        val a = (raw as? Map<*, *>)?.let { alarm(it) }
                        if (a == null) { notes.add("fixed:alarms[]-unusable-left-out"); continue }
                        if (!seen.add(a["uuid"] as String)) { notes.add("fixed:alarms[]-duplicate-uuid-left-out"); continue }
                        if (validateAlarm(a, "a") != null) { notes.add("fixed:alarms[]-invalid-left-out"); continue }
                        list.add(a)
                    }
                    if (list.size > ALARMS_MAX) {
                        notes.add("fixed:alarms-over-$ALARMS_MAX")
                        out["truncated"] = true
                    }
                    out[k] = cap(list, ALARMS_MAX)
                }
                "groups" -> out[k] = (v as? List<*>).orEmpty().mapNotNull { g ->
                    val gm = g as? Map<*, *> ?: return@mapNotNull null
                    val u = uuidOrNull(gm["uuid"]) ?: run { notes.add("fixed:groups[]-left-out"); return@mapNotNull null }
                    linkedMapOf("uuid" to u, "enabled" to (gm["enabled"] as? Boolean ?: true))
                }.take(GROUPS_MAX)
                "daysOff" -> daysOff(v)?.let { out[k] = it } ?: notes.add("fixed:daysOff-left-out")
                else -> out[k] = v
            }
        }
        return out
    }

    /** At most [max] alarms, enabled ones first (agents act on what rings), in their original order. */
    fun cap(list: List<Map<String, Any?>>, max: Int): List<Map<String, Any?>> {
        if (list.size <= max) return list
        val keep = (list.filter { it["enabled"] == true } + list.filter { it["enabled"] != true }).take(max).map { it["uuid"] }.toHashSet()
        return list.filter { it["uuid"] in keep }
    }

    /** The doc with about a tenth fewer alarms (disabled ones go first) and "truncated": true, for a body that would
     *  pass 256 KB even with no change-log entries; null when no alarm is left to drop. */
    fun shrink(d: Map<String, Any?>): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        val list = (d["alarms"] as? List<Map<String, Any?>>).orEmpty()
        if (list.isEmpty()) return null
        val out = LinkedHashMap(d)
        out["alarms"] = cap(list, list.size - maxOf(1, list.size / 10))
        out["truncated"] = true
        return out
    }

    /** One change-log entry (LinkWire.changeJson) made v1.3-valid; null when seq / at / action / status is unusable. */
    fun change(c: Map<String, Any?>): Map<String, Any?>? {
        val seq = int(c["seq"])?.takeIf { it in 0..SAFE_INT_MAX } ?: return null
        val at = int(c["at"])?.takeIf { it in 0..EPOCH_MAX } ?: return null
        val action = (c["action"] as? String)?.takeIf { it in ACTIONS } ?: return null
        val status = (c["status"] as? String)?.takeIf { it in STATUSES } ?: return null
        val out = linkedMapOf<String, Any?>(
            "seq" to seq, "at" to at, "by" to ((c["by"] as? String)?.let { LinkWire.sanitizeBy(it) } ?: "other"),
            "action" to action,
            "alarmUuid" to (c["alarmUuid"] as? String)?.let { if (it.isEmpty() || UUID_RE.matches(it)) it else "" },
            "before" to (c["before"] as? Map<*, *>)?.let { alarm(it) }?.takeIf { validateAlarm(it) == null },
            "after" to (c["after"] as? Map<*, *>)?.let { alarm(it) }?.takeIf { validateAlarm(it) == null },
            "requestId" to (c["requestId"] as? String)?.takeIf { REQUEST_RE.matches(it) },
            "status" to status,
            "note" to (c["note"] as? String)?.let { ascii(it, CHANGE_NOTE_MAX) },
        )
        return out
    }

    /** One pending approval (LinkWire.pendingJson) made v1.3-valid; null when requestId / action is unusable. */
    fun pending(p: Map<String, Any?>): Map<String, Any?>? {
        val rid = (p["requestId"] as? String)?.takeIf { REQUEST_RE.matches(it) } ?: return null
        val action = (p["action"] as? String)?.takeIf { it in ACTIONS } ?: return null
        return linkedMapOf(
            "requestId" to rid, "by" to ((p["by"] as? String)?.let { LinkWire.sanitizeBy(it) } ?: "other"), "action" to action,
            "alarmUuid" to ((p["alarmUuid"] as? String)?.takeIf { it.isEmpty() || UUID_RE.matches(it) } ?: ""),
            "at" to (int(p["at"])?.coerceIn(0L, EPOCH_MAX) ?: 0L),
        )
    }

    /** next: uuid → epoch ms of the next ring, at most [NEXT_MAX] entries, sorted by uuid. */
    fun next(m: Map<String, Long>): LinkedHashMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in m.entries.sortedBy { it.key }) {
            if (out.size >= NEXT_MAX) break
            if (Rules.uuidOk(k) && v > 0 && v <= EPOCH_MAX) out[k] = v
        }
        return out
    }
}
