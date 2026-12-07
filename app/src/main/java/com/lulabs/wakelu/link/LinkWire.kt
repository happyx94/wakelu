package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.AlarmPatch
import com.lulabs.wakelu.backup.AlarmSpec
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Opt
import com.lulabs.wakelu.backup.Rules
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/*
 * Wakelu Link 0.3 wire codec (PROTOCOL §3 upload body, §4 commands, §8 responses). PURE KOTLIN, JVM-tested.
 *
 * Inbound (server -> phone) is STRICT: every command is validated field by field; an unknown change type or field, a
 * wrong type, an out-of-range value or an expired command is refused with a precise machine reason (`bad:<field>`,
 * `bad:type`, `expired`, ...) and never reaches the alarm store. External.apply validates again (phone wins).
 * Outbound (phone -> server) is ALLOW-LISTED: the backup doc from Backup.encode(sections = ALARMS + DAYS_OFF) is
 * re-parsed and only the keys PROTOCOL §3 names survive (no settings, no runtime state, no test alarms; custom
 * ringtone URIs become "custom"; "app:<package>" sources become "app").
 */
object LinkWire {
    const val LINK_VERSION = 1
    const val UPLOAD_MAX_BYTES = 256 * 1024
    const val RESPONSE_MAX_BYTES = 512 * 1024
    const val MAX_COMMANDS_PER_SYNC = 100
    const val CHANGES_MAX = 50
    /** Same as the editor's EditLogic.LABEL_MAX and External's label rule; the server (format.js LABEL_MAX) is 40 too. */
    const val LABEL_MAX = Rules.LABEL_MAX
    const val REQUEST_ID_MAX = 64
    /** Dates an agent may name: today-1 ... today+400 (PROTOCOL §9). */
    const val DATE_BACK_DAYS = 1L
    const val DATE_AHEAD_DAYS = 400L

    private val CMD_ID = Regex("^c_[0-9a-f]{16}$")
    private val AGENT_NAME = Regex("^[a-z0-9][a-z0-9-]{0,31}$")
    private val REQ_ID = Regex("^[A-Za-z0-9._:-]{1,64}$")
    private val DATE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val BUILTIN_SOUND = Regex("^builtin:[a-z0-9_]{1,32}$")
    private val DEVICE_ID = Regex("^[0-9a-f]{16}$")
    private val DEVICE_KEY = Regex("^[A-Za-z0-9_-]{43}$")
    private val CLIENT_ID = Regex("^[A-Za-z0-9._-]{8,128}$")
    private val CLIENT_SECRET = Regex("^[A-Za-z0-9._~+/=-]{16,256}$")
    private val SAFE_CODE = Regex("^[A-Za-z0-9._:-]{1,40}$")
    private val FIELD_NAME = Regex("^[A-Za-z0-9_]{1,24}$")
    /** The server's push-token rule (server.js POST /v1/phone/push-token: /^[A-Za-z0-9_:.-]{20,4096}$/). A token it would
     *  refuse with 400 would block every sync at the push-token step, so the phone treats it as "no token" instead. */
    private val PUSH_TOKEN = Regex("^[A-Za-z0-9_:.-]{20,4096}$")

    fun pushTokenOk(t: String): Boolean = PUSH_TOKEN.matches(t)

    /** Index i == bit i of the engine's Days bitmask (MON = 1 ... SUN = 64). */
    val DAY_NAMES = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    val TYPES = listOf("add", "edit", "set_enabled", "skip_next", "cancel_skip", "pause_until", "delete", "days_off_add", "days_off_remove")

    private val SPEC_KEYS = setOf("hour", "minute", "days", "date", "label", "enabled", "series", "skipDaysOff", "sound", "volume",
        "vibrate", "snoozeMin", "snoozeMax", "gradualSec", "wakeCheckMin", "sunriseMin", "groupUuid")
    private val PATCH_KEYS = SPEC_KEYS - setOf("enabled")
    private val TYPE_KEYS: Map<String, Set<String>> = mapOf(
        "add" to SPEC_KEYS,
        "edit" to setOf("uuid", "patch"),
        "set_enabled" to setOf("uuid", "enabled"),
        "skip_next" to setOf("uuid"),
        "cancel_skip" to setOf("uuid"),
        "pause_until" to setOf("uuid", "until"),
        "delete" to setOf("uuid"),
        "days_off_add" to setOf("from", "to"),
        "days_off_remove" to setOf("from", "to"),
    )

    /** Same rule as the data layer (Rules.uuidOk: canonical 8-4-4-4-12, any case); decoded uuids are lower-cased. */
    fun isUuid(s: String): Boolean = Rules.uuidOk(s)
    fun isAgentName(s: String): Boolean = AGENT_NAME.matches(s)
    fun isRequestId(s: String): Boolean = s.length <= REQUEST_ID_MAX && REQ_ID.matches(s)
    fun isCommandId(s: String): Boolean = CMD_ID.matches(s)

    /** The action a change maps to in the change log. */
    fun actionOf(c: ExternalChange): ChangeAction = when (c) {
        is ExternalChange.Add -> ChangeAction.ADD
        is ExternalChange.Edit -> ChangeAction.EDIT
        is ExternalChange.SetEnabled -> if (c.enabled) ChangeAction.ENABLE else ChangeAction.DISABLE
        is ExternalChange.SkipNext -> ChangeAction.SKIP_NEXT
        is ExternalChange.CancelSkip -> ChangeAction.CANCEL_SKIP
        is ExternalChange.PauseUntil -> if (c.until == null) ChangeAction.RESUME else ChangeAction.PAUSE
        is ExternalChange.Delete -> ChangeAction.DELETE
        is ExternalChange.DaysOffAdd, is ExternalChange.DaysOffRemove -> ChangeAction.DAYS_OFF
    }

    fun uuidOf(c: ExternalChange): String = when (c) {
        is ExternalChange.Add -> ""
        is ExternalChange.Edit -> c.uuid
        is ExternalChange.SetEnabled -> c.uuid
        is ExternalChange.SkipNext -> c.uuid
        is ExternalChange.CancelSkip -> c.uuid
        is ExternalChange.PauseUntil -> c.uuid
        is ExternalChange.Delete -> c.uuid
        is ExternalChange.DaysOffAdd, is ExternalChange.DaysOffRemove -> ""
    }

    fun withRequestId(c: ExternalChange, rid: String): ExternalChange = when (c) {
        is ExternalChange.Add -> c.copy(requestId = rid)
        is ExternalChange.Edit -> c.copy(requestId = rid)
        is ExternalChange.SetEnabled -> c.copy(requestId = rid)
        is ExternalChange.SkipNext -> c.copy(requestId = rid)
        is ExternalChange.CancelSkip -> c.copy(requestId = rid)
        is ExternalChange.PauseUntil -> c.copy(requestId = rid)
        is ExternalChange.Delete -> c.copy(requestId = rid)
        is ExternalChange.DaysOffAdd -> c.copy(requestId = rid)
        is ExternalChange.DaysOffRemove -> c.copy(requestId = rid)
    }

    private fun typeAction(type: String, obj: Map<String, Any?>): ChangeAction? = when (type) {
        "add" -> ChangeAction.ADD
        "edit" -> ChangeAction.EDIT
        "set_enabled" -> if (obj["enabled"] == false) ChangeAction.DISABLE else ChangeAction.ENABLE
        "skip_next" -> ChangeAction.SKIP_NEXT
        "cancel_skip" -> ChangeAction.CANCEL_SKIP
        "pause_until" -> if (obj["until"] == null) ChangeAction.RESUME else ChangeAction.PAUSE
        "delete" -> ChangeAction.DELETE
        "days_off_add", "days_off_remove" -> ChangeAction.DAYS_OFF
        else -> null
    }

    // ================================================================================================ inbound commands

    /** [truncated] = ask again right away (v1.4: `more: true`, a full page of [LinkReliability.COMMANDS_PAGE], or over
     *  the phone's cap). [serverNow] = the server's clock (0 = not sent / not sane), [more] = the server's flag, [push] =
     *  what the server holds for our push (PushPolicy.decode; null = not said). */
    data class Commands(val items: List<CommandDecode>, val error: String? = null, val truncated: Boolean = false,
                        val serverNow: Long = 0, val more: Boolean = false, val push: String? = null)

    /** GET /v1/phone/commands body: `{"commands":[…], "serverNow", "more", "push"}` (a bare array is accepted too).
     *  v1.4 (R-N7): expiry is judged at the server's clock when the reply carries a sane serverNow, else [now]. */
    fun decodeCommands(body: String, now: Long, today: LocalDate): Commands {
        val r = LinkJson.parse(body, RESPONSE_MAX_BYTES)
        if (r !is LinkJson.Parsed.Ok) return Commands(emptyList(), "json:" + (r as LinkJson.Parsed.Err).message)
        var serverNow = 0L
        var more = false
        var push: String? = null
        val list: List<*> = when (val v = r.value) {
            is Map<*, *> -> {
                serverNow = (v["serverNow"] as? Long)?.takeIf { LinkReliability.serverNowOk(it) } ?: 0L
                more = v["more"] == true
                push = PushPolicy.decode(v["push"])
                (v["commands"] as? List<*>) ?: return Commands(emptyList(), "shape", serverNow = serverNow, push = push)
            }
            is List<*> -> v
            else -> return Commands(emptyList(), "shape")
        }
        val at = LinkReliability.expiryNow(now, serverNow)
        val out = ArrayList<CommandDecode>()
        for (item in list.take(MAX_COMMANDS_PER_SYNC)) {
            @Suppress("UNCHECKED_CAST")
            out.add(if (item is Map<*, *>) decodeCommand(item as Map<String, Any?>, at, today) else CommandDecode.Bad(null, null, null, "bad:shape"))
        }
        return Commands(out, null, LinkReliability.morePages(more, list.size), serverNow, more, push)
    }

    /** v1.4: the `push` field of a PUT /v1/phone/state 200 reply (null = absent / unknown / not JSON). */
    fun decodePushReply(body: String?): String? {
        if (body == null) return null
        return PushPolicy.decode(LinkJson.parseObject(body, 16 * 1024)?.get("push"))
    }

    fun decodeCommand(o: Map<String, Any?>, now: Long, today: LocalDate): CommandDecode {
        val id = (o["id"] as? String)?.takeIf { isCommandId(it) }
            ?: return CommandDecode.Bad(null, null, null, "bad:id")
        val by = o["by"] as? String
        val agent = by?.takeIf { it.startsWith("agent:") }?.removePrefix("agent:")?.takeIf { isAgentName(it) }
            ?: return CommandDecode.Bad(id, null, null, "bad:by")
        val rid = (o["requestId"] as? String)?.takeIf { isRequestId(it) && it.startsWith("$agent:") && it.length > agent.length + 1 }
            ?: return CommandDecode.Bad(id, null, agent, "bad:requestId")
        val changeObj = o["change"] as? Map<*, *>
        @Suppress("UNCHECKED_CAST")
        val ch = changeObj as? Map<String, Any?>
        val type = ch?.get("type") as? String
        val action = if (ch != null && type != null) typeAction(type, ch) else null
        val uuidHint = (ch?.get("uuid") as? String)?.takeIf { isUuid(it) }?.let { Rules.normUuid(it) } ?: ""
        fun bad(reason: String) = CommandDecode.Bad(id, rid, agent, reason, action, uuidHint)
        val level = AgentLevel.of(o["level"]) ?: return bad("bad:level")
        val createdAt = (o["createdAt"] as? Long)?.takeIf { it > 0 } ?: return bad("bad:createdAt")
        val expiresAt = (o["expiresAt"] as? Long)?.takeIf { it > createdAt } ?: return bad("bad:expiresAt")
        if (ch == null) return bad("bad:change")
        if (type == null || type !in TYPE_KEYS) return bad("bad:type")
        if (now > expiresAt) return bad("expired")
        return when (val d = decodeChange(type, ch, rid, today)) {
            is Dec.Ok -> CommandDecode.Ok(LinkCommand(id, rid, agent, level, createdAt, expiresAt, d.change))
            is Dec.Err -> bad(d.reason)
        }
    }

    sealed class Dec {
        data class Ok(val change: ExternalChange) : Dec()
        data class Err(val reason: String) : Dec()
    }

    private class Reject(val reason: String) : RuntimeException(reason)

    private fun fieldReason(k: String) = if (FIELD_NAME.matches(k)) "bad:field:$k" else "bad:field"

    /** Decodes one change object (its "type" key included). [rid] becomes the ExternalChange's requestId. */
    fun decodeChange(type: String, o: Map<String, Any?>, rid: String, today: LocalDate): Dec {
        val allowed = TYPE_KEYS[type] ?: return Dec.Err("bad:type")
        for (k in o.keys) if (k != "type" && k !in allowed) return Dec.Err(fieldReason(k))
        return try {
            Dec.Ok(when (type) {
                "add" -> ExternalChange.Add(spec(o, today), rid)
                "edit" -> {
                    val p = o["patch"] as? Map<*, *> ?: throw Reject("bad:patch")
                    @Suppress("UNCHECKED_CAST")
                    ExternalChange.Edit(uuid(o), patch(p as Map<String, Any?>, today), rid)
                }
                "set_enabled" -> ExternalChange.SetEnabled(uuid(o), bool(o, "enabled", required = true)!!, rid)
                "skip_next" -> ExternalChange.SkipNext(uuid(o), rid)
                "cancel_skip" -> ExternalChange.CancelSkip(uuid(o), rid)
                "pause_until" -> {
                    if (!o.containsKey("until")) throw Reject("bad:until")
                    ExternalChange.PauseUntil(uuid(o), date(o["until"], "until", today, nullable = true), rid)
                }
                "delete" -> ExternalChange.Delete(uuid(o), rid)
                "days_off_add" -> ExternalChange.DaysOffAdd(range(o, today), rid)
                "days_off_remove" -> ExternalChange.DaysOffRemove(range(o, today), rid)
                else -> throw Reject("bad:type")
            })
        } catch (e: Reject) {
            Dec.Err(e.reason)
        }
    }

    private fun uuid(o: Map<String, Any?>): String =
        (o["uuid"] as? String)?.takeIf { isUuid(it) }?.let { Rules.normUuid(it) } ?: throw Reject("bad:uuid")

    private fun int(v: Any?, f: String): Int {
        val l = v as? Long ?: throw Reject("bad:$f")
        if (l < Int.MIN_VALUE || l > Int.MAX_VALUE) throw Reject("bad:$f")
        return l.toInt()
    }

    private fun intIn(v: Any?, f: String, ok: (Int) -> Boolean): Int = int(v, f).also { if (!ok(it)) throw Reject("bad:$f") }

    private fun bool(o: Map<String, Any?>, f: String, required: Boolean): Boolean? {
        if (!o.containsKey(f)) { if (required) throw Reject("bad:$f"); return null }
        return o[f] as? Boolean ?: throw Reject("bad:$f")
    }

    private fun hourOk(h: Int) = h in 0..23
    private fun minuteOk(m: Int) = m in 0..59
    private fun volumeOk(v: Int) = v in 0..100
    private fun snoozeMinOk(v: Int) = v == 0 || v in 1..60
    private fun snoozeMaxOk(v: Int) = v == -1 || v in 1..10
    private fun gradualOk(v: Int) = v in 0..600
    private fun wakeOk(v: Int) = v in setOf(0, 3, 5, 10)
    private fun sunriseOk(v: Int) = v in setOf(0, 5, 10, 15, 20, 30)

    private fun days(v: Any?): Int {
        val l = v as? List<*> ?: throw Reject("bad:days")
        var mask = 0
        for (x in l) {
            val i = DAY_NAMES.indexOf(x as? String ?: throw Reject("bad:days"))
            if (i < 0) throw Reject("bad:days")
            val bit = 1 shl i
            if (mask and bit != 0) throw Reject("bad:days")
            mask = mask or bit
        }
        return mask
    }

    fun daysToNames(mask: Int): List<String> = DAY_NAMES.filterIndexed { i, _ -> mask and (1 shl i) != 0 }

    private fun date(v: Any?, f: String, today: LocalDate, nullable: Boolean): LocalDate? {
        if (v == null) { if (nullable) return null; throw Reject("bad:$f") }
        val s = v as? String ?: throw Reject("bad:$f")
        if (!DATE.matches(s)) throw Reject("bad:$f")
        val d = try { LocalDate.parse(s) } catch (e: Exception) { throw Reject("bad:$f") }
        if (!Rules.yearOk(d) || d.isBefore(today.minusDays(DATE_BACK_DAYS)) || d.isAfter(today.plusDays(DATE_AHEAD_DAYS))) throw Reject("bad:$f")
        return d
    }

    /** Rules.cleanText: <= 40 UTF-16 units after trim, no control / line-separator / bidi-override chars, no lone
     *  surrogates (so "<agent> wants to turn off …" can't be made to display as something else). */
    private fun label(v: Any?): String {
        val s = v as? String ?: throw Reject("bad:label")
        return Rules.cleanText(s, LABEL_MAX) ?: throw Reject("bad:label")
    }

    private fun sound(v: Any?): String {
        val s = v as? String ?: throw Reject("bad:sound")
        if (Rules.soundOkExternal(s)) return s
        throw Reject("bad:sound")   // agents may only pick the default or a bundled tone, never a URI or a path
    }

    /** v1.5.1 (security R2-5): Link commands may not move an alarm into a group. An alarm in a switched-off group never
     *  rings, and the approval prompt can't show that, so a group move would be a silent "turn off". The server's tool
     *  schema never sends a group (add sets ""), and the phone does not rely on that (P5): a non-empty groupUuid in an
     *  add or an edit is refused here, before any approval prompt, as [R_GROUP]. "" (no group) still decodes. */
    private fun groupUuid(v: Any?): String {
        val s = v as? String ?: throw Reject("bad:groupUuid")
        if (s.isEmpty()) return s
        throw Reject(R_GROUP)
    }

    /** v1.5.1 (R2-5): the refusal reason of a Link command that names a group. */
    const val R_GROUP = "forbidden:group"

    private fun series(v: Any?): Series? {
        if (v == null) return null
        val o = v as? Map<*, *> ?: throw Reject("bad:series")
        for (k in o.keys) if (k !in setOf("intervalMin", "count", "style")) throw Reject("bad:series")
        val style = when (o["style"] ?: "repeat") { "repeat" -> Series.REPEAT; "hourly" -> Series.HOURLY; else -> throw Reject("bad:series") }
        val iv = int(o["intervalMin"], "series")
        val n = int(o["count"], "series")
        val s = Series(iv, n, style)
        if (Rules.seriesProblem(s) != null) throw Reject("bad:series")
        return s
    }

    private fun spec(o: Map<String, Any?>, today: LocalDate): AlarmSpec {
        if (!o.containsKey("hour")) throw Reject("bad:hour")
        if (!o.containsKey("minute")) throw Reject("bad:minute")
        val h = intIn(o["hour"], "hour", ::hourOk)
        val m = intIn(o["minute"], "minute", ::minuteOk)
        val d = if (o.containsKey("days")) days(o["days"]) else 0
        val date = if (o.containsKey("date")) date(o["date"], "date", today, nullable = true) else null
        if (date != null && d != 0) throw Reject("bad:date")   // a date is only for one-offs
        fun <T> opt(k: String, f: (Any?) -> T): T? = if (!o.containsKey(k) || o[k] == null) null else f(o[k])
        return AlarmSpec(
            hour = h, minute = m, days = d, date = date,
            label = if (o.containsKey("label")) label(o["label"]) else "",
            series = if (o.containsKey("series")) series(o["series"]) else null,
            skipDaysOff = opt("skipDaysOff") { it as? Boolean ?: throw Reject("bad:skipDaysOff") },
            enabled = bool(o, "enabled", required = false) ?: true,
            sound = opt("sound") { sound(it) },
            volume = opt("volume") { intIn(it, "volume", ::volumeOk) },
            vibrate = opt("vibrate") { it as? Boolean ?: throw Reject("bad:vibrate") },
            snoozeMin = opt("snoozeMin") { intIn(it, "snoozeMin", ::snoozeMinOk) },
            snoozeMax = opt("snoozeMax") { intIn(it, "snoozeMax", ::snoozeMaxOk) },
            gradualSec = opt("gradualSec") { intIn(it, "gradualSec", ::gradualOk) },
            wakeCheckMin = if (o.containsKey("wakeCheckMin")) intIn(o["wakeCheckMin"], "wakeCheckMin", ::wakeOk) else 0,
            sunriseMin = if (o.containsKey("sunriseMin")) intIn(o["sunriseMin"], "sunriseMin", ::sunriseOk) else 0,
            groupUuid = if (o.containsKey("groupUuid")) groupUuid(o["groupUuid"]) else "",
        )
    }

    private fun patch(o: Map<String, Any?>, today: LocalDate): AlarmPatch {
        for (k in o.keys) if (k !in PATCH_KEYS) throw Reject(fieldReason(k))
        if (o.isEmpty()) throw Reject("bad:patch-empty")
        /** Only date and series may be explicitly null. */
        fun <T> nn(k: String, f: (Any?) -> T): T? {
            if (!o.containsKey(k)) return null
            if (o[k] == null) throw Reject("bad:$k")
            return f(o[k])
        }
        return AlarmPatch(
            hour = nn("hour") { intIn(it, "hour", ::hourOk) },
            minute = nn("minute") { intIn(it, "minute", ::minuteOk) },
            days = nn("days") { days(it) },
            date = if (o.containsKey("date")) Opt(date(o["date"], "date", today, nullable = true)) else null,
            label = nn("label") { label(it) },
            series = if (o.containsKey("series")) Opt(series(o["series"])) else null,
            skipDaysOff = nn("skipDaysOff") { it as? Boolean ?: throw Reject("bad:skipDaysOff") },
            sound = nn("sound") { sound(it) },
            volume = nn("volume") { intIn(it, "volume", ::volumeOk) },
            vibrate = nn("vibrate") { it as? Boolean ?: throw Reject("bad:vibrate") },
            snoozeMin = nn("snoozeMin") { intIn(it, "snoozeMin", ::snoozeMinOk) },
            snoozeMax = nn("snoozeMax") { intIn(it, "snoozeMax", ::snoozeMaxOk) },
            gradualSec = nn("gradualSec") { intIn(it, "gradualSec", ::gradualOk) },
            wakeCheckMin = nn("wakeCheckMin") { intIn(it, "wakeCheckMin", ::wakeOk) },
            sunriseMin = nn("sunriseMin") { intIn(it, "sunriseMin", ::sunriseOk) },
            groupUuid = nn("groupUuid") { groupUuid(it) },
        )
    }

    private fun range(o: Map<String, Any?>, today: LocalDate): DayRange {
        if (!o.containsKey("from")) throw Reject("bad:from")
        if (!o.containsKey("to")) throw Reject("bad:to")
        val a = date(o["from"], "from", today, nullable = false)!!
        val b = date(o["to"], "to", today, nullable = false)!!
        if (b.isBefore(a) || java.time.temporal.ChronoUnit.DAYS.between(a, b) >= Rules.RANGE_MAX_DAYS) throw Reject("bad:range")
        return DayRange(a, b)
    }

    // ------------------------------------------------------------------ change -> wire (pending approvals, tests)

    private fun seriesJson(s: Series?): Map<String, Any?>? = s?.let {
        linkedMapOf("intervalMin" to it.intervalMin, "count" to it.count, "style" to if (it.style == Series.HOURLY) "hourly" else "repeat")
    }

    /** The inverse of [decodeChange]: decode(encode(c)) == c for every valid change (requestId travels separately). */
    fun encodeChange(c: ExternalChange): Map<String, Any?> = when (c) {
        is ExternalChange.Add -> {
            val s = c.spec
            linkedMapOf("type" to "add", "hour" to s.hour, "minute" to s.minute, "days" to daysToNames(s.days),
                "date" to s.date?.toString(), "label" to s.label, "enabled" to s.enabled, "series" to seriesJson(s.series),
                "skipDaysOff" to s.skipDaysOff, "sound" to s.sound, "volume" to s.volume, "vibrate" to s.vibrate,
                "snoozeMin" to s.snoozeMin, "snoozeMax" to s.snoozeMax, "gradualSec" to s.gradualSec,
                "wakeCheckMin" to s.wakeCheckMin, "sunriseMin" to s.sunriseMin, "groupUuid" to s.groupUuid)
        }
        is ExternalChange.Edit -> {
            val p = c.patch
            val m = LinkedHashMap<String, Any?>()
            p.hour?.let { m["hour"] = it }
            p.minute?.let { m["minute"] = it }
            p.days?.let { m["days"] = daysToNames(it) }
            p.date?.let { m["date"] = it.value?.toString() }
            p.label?.let { m["label"] = it }
            p.series?.let { m["series"] = seriesJson(it.value) }
            p.skipDaysOff?.let { m["skipDaysOff"] = it }
            p.sound?.let { m["sound"] = it }
            p.volume?.let { m["volume"] = it }
            p.vibrate?.let { m["vibrate"] = it }
            p.snoozeMin?.let { m["snoozeMin"] = it }
            p.snoozeMax?.let { m["snoozeMax"] = it }
            p.gradualSec?.let { m["gradualSec"] = it }
            p.wakeCheckMin?.let { m["wakeCheckMin"] = it }
            p.sunriseMin?.let { m["sunriseMin"] = it }
            p.groupUuid?.let { m["groupUuid"] = it }
            linkedMapOf("type" to "edit", "uuid" to c.uuid, "patch" to m)
        }
        is ExternalChange.SetEnabled -> linkedMapOf("type" to "set_enabled", "uuid" to c.uuid, "enabled" to c.enabled)
        is ExternalChange.SkipNext -> linkedMapOf("type" to "skip_next", "uuid" to c.uuid)
        is ExternalChange.CancelSkip -> linkedMapOf("type" to "cancel_skip", "uuid" to c.uuid)
        is ExternalChange.PauseUntil -> linkedMapOf("type" to "pause_until", "uuid" to c.uuid, "until" to c.until?.toString())
        is ExternalChange.Delete -> linkedMapOf("type" to "delete", "uuid" to c.uuid)
        is ExternalChange.DaysOffAdd -> linkedMapOf("type" to "days_off_add", "from" to c.range.start.toString(), "to" to c.range.end.toString())
        is ExternalChange.DaysOffRemove -> linkedMapOf("type" to "days_off_remove", "from" to c.range.start.toString(), "to" to c.range.end.toString())
    }

    /** Re-decodes a stored pending change (validated again on Allow). */
    fun decodeChangeJson(json: String, rid: String, today: LocalDate): Dec {
        val o = LinkJson.parseObject(json, 64 * 1024) ?: return Dec.Err("bad:change")
        val type = o["type"] as? String ?: return Dec.Err("bad:type")
        return decodeChange(type, o, rid, today)
    }

    // ================================================================================================ outbound upload

    /** "user" / "restore" / "deeplink" / "agent:<name>" pass; "app:<package>" -> "app" (other apps' ids stay on the phone). */
    fun sanitizeBy(by: String): String = when {
        by == "user" || by == "restore" || by == "deeplink" -> by
        by.startsWith("agent:") && isAgentName(by.removePrefix("agent:")) -> by
        by == "app" || by.startsWith("app:") -> "app"
        else -> "other"
    }

    /** Default / bundled tones pass as their id; any picked file or content URI becomes "custom". */
    fun sanitizeSound(s: Any?): Any? = when {
        s !is String -> s
        s.isEmpty() || BUILTIN_SOUND.matches(s) -> s
        else -> "custom"
    }

    /** FX2 (security NIT-4): + "truncated" (Backup.encode writes it, true only, when the doc left alarms / ranges out;
     *  LinkMirror.DOC_OPTIONAL and the server's mirror.js DOC_OPTIONAL accept a Boolean), so agents can see a capped list. */
    val DOC_KEYS = setOf("format", "version", "exportedAt", "zone", "appVersionName", "appVersionCode", "sections", "alarms", "groups", "daysOff",
        "truncated")
    /** PROTOCOL v1.3 (P10 tidy): EXACTLY these keys per alarm; "updatedAt" only when updatedBy is "agent:*" (when
     *  the user or another app last changed an alarm is not sent). Never "createdAt", "order" or the legacy "group". */
    val ALARM_KEYS = setOf("uuid", "hour", "minute", "days", "date", "enabled", "label", "groupUuid", "series", "skipDaysOff",
        "pausedUntil", "skipOccurrence", "skipRingAt", "sound", "volume", "vibrate", "vibrationPattern", "snoozeMin", "snoozeMax",
        "gradualSec", "wakeCheckMin", "sunriseMin", "createdBy", "updatedBy", "updatedAt")

    /** "updatedAt" goes up only for an alarm an agent changed last (v1.3) — decided on the EMITTED updatedBy: a malformed
     *  agent name goes up as "other", so its updatedAt does not (the server refuses updatedAt next to a non-agent). */
    fun sendsUpdatedAt(rawUpdatedBy: Any?): Boolean = (rawUpdatedBy as? String)?.let { sanitizeBy(it) }?.startsWith("agent:") == true
    /** No "collapsed": that is list UI state on this phone, not an alarm setting (P10), and the server never reads it
     *  (guard.js uses groups[].uuid + enabled only). */
    /** P10: groups go up as uuid + enabled only — the server guard needs
     *  nothing else; group names are not alarm data the user approved sending. */
    val GROUP_KEYS = setOf("uuid", "enabled")
    val DAYS_OFF_KEYS = setOf("usHolidays", "holidays", "ranges", "workdays")
    /** Exactly what the 0.2 Codec writes (Codec.rangeJson: start, end, note); the v1.3 server refuses any other key. */
    val RANGE_KEYS = setOf("start", "end", "note")
    val UPLOAD_KEYS = listOf("link", "deviceSeq", "zone", "doc", "next", "changes", "pendingApprovals")

    /** One alarm definition in Link's own JSON (change-log before/after, ack "after"): the SAME keys and shapes as the
     *  backup doc's alarms (Codec.alarmJson, local = false: days = bitmask int, series {style,intervalMin,count},
     *  groupUuid) — but sound sanitized and "app:<package>" mapped to "app". No local ids. Made v1.3-valid by
     *  LinkMirror.alarm; null when the alarm has no usable uuid / time (it is then left out, never sent broken). */
    fun alarmJson(a: Alarm, groupUuid: String): Map<String, Any?>? {
        val m = linkedMapOf<String, Any?>(
            "uuid" to a.uuid, "hour" to a.hour, "minute" to a.minute, "days" to a.days, "date" to a.date?.toString(),
            "enabled" to a.enabled, "label" to a.label, "groupUuid" to groupUuid, "skipOccurrence" to a.skipOccurrence,
            "skipRingAt" to a.skipRingAt, "pausedUntil" to a.pausedUntil?.toString(), "series" to seriesJson(a.series),
            "sound" to sanitizeSound(a.sound), "volume" to a.volume, "vibrate" to a.vibrate, "vibrationPattern" to a.vibrationPattern,
            "snoozeMin" to a.snoozeMin, "snoozeMax" to a.snoozeMax, "gradualSec" to a.gradualSec, "wakeCheckMin" to a.wakeCheckMin,
            "sunriseMin" to a.sunriseMin, "skipDaysOff" to a.skipDaysOff, "createdBy" to sanitizeBy(a.createdBy),
            "updatedBy" to sanitizeBy(a.updatedBy), "updatedAt" to a.updatedAt,
        )
        return LinkMirror.alarm(m)   // drops updatedAt unless the emitted updatedBy is "agent:*"
    }

    /** One change-log entry for the upload. An Undo entry (0.2: action UNDO, `undoes` = the seq it reverses, requestId
     *  "") goes up as requestId "undo:<seq>" — the v1.3 wire form; the wire has no `undoes` key (server CHANGE_KEYS). */
    fun changeJson(c: Change, groupUuid: (Long) -> String): Map<String, Any?> = linkedMapOf(
        "seq" to c.seq, "at" to c.at, "by" to sanitizeBy(c.by), "action" to c.action.name, "alarmUuid" to c.alarmUuid,
        "before" to c.before?.let { if (it.isTest) null else alarmJson(it, groupUuid(it.groupId)) },
        "after" to c.after?.let { if (it.isTest) null else alarmJson(it, groupUuid(it.groupId)) },
        "requestId" to wireRequestId(c), "status" to c.status.name, "note" to c.note,
    )

    /** The requestId an entry carries on the wire: an Undo without one -> "undo:<undoes>", else its own. */
    fun wireRequestId(c: Change): String =
        if (c.undoes != 0L && c.requestId.isEmpty()) UNDO_PREFIX + c.undoes else c.requestId

    private const val UNDO_PREFIX = "undo:"

    /** The seq an entry undoes: 0.2's `undoes`, or the pre-R5a requestId form "undo:<seq>" (older logs); 0 = none. */
    fun undoneSeqOf(c: Change): Long = when {
        c.undoes != 0L -> c.undoes
        c.requestId.startsWith(UNDO_PREFIX) -> c.requestId.removePrefix(UNDO_PREFIX).toLongOrNull() ?: 0L
        else -> 0L
    }

    /** True when the log holds an APPLIED Undo of entry [seq] (either form above). */
    fun isUndone(entries: List<Change>, seq: Long): Boolean =
        seq > 0 && entries.any { it.status == ApplyStatus.APPLIED && undoneSeqOf(it) == seq }

    fun pendingJson(p: PendingApproval): Map<String, Any?> = linkedMapOf(
        "requestId" to p.requestId, "by" to p.by, "action" to p.action.name, "alarmUuid" to p.alarmUuid, "at" to p.at,
    )

    data class Upload(val body: String?, val error: String? = null, val stripped: List<String> = emptyList(), val changesSent: Int = 0)

    /** Filters the backup doc (already JSON from Backup.encode) to PROTOCOL §3's key list. [stripped] names removed keys. */
    fun filterDoc(docJson: String): Pair<Map<String, Any?>?, List<String>> {
        val doc = LinkJson.parseObject(docJson, 1 shl 20) ?: return null to listOf("doc:unparsable")
        val stripped = ArrayList<String>()
        if (doc["format"] != "wakelu.backup") return null to listOf("doc:format")
        // 0.4 lane-L4:doc-version (D-B1): Link's server rejects doc.version !== 1; 0.4 writes version 2 only for a
        // doc carrying CLOCKS (never synced). LinkJson numbers are Long (integral) or Double: exactly 1 passes.
        val ver = doc["version"] as? Number
        if (ver == null || ver.toLong() != 1L || ver.toDouble() != 1.0) return null to listOf("doc:version")
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in doc) {
            if (k !in DOC_KEYS) { stripped.add(k); continue }
            if (k == "truncated") { if (v == true) out[k] = true else stripped.add(k); continue }   // FX2: only ever true
            out[k] = when (k) {
                "sections" -> (v as? List<*>)?.filter { it is String && (it.equals("ALARMS", true) || it.equals("DAYS_OFF", true)) }
                "alarms" -> (v as? List<*>)?.mapNotNull { a ->
                    val m = a as? Map<*, *> ?: return@mapNotNull null
                    if (m["isTest"] == true) { stripped.add("alarms[].isTest-alarm"); return@mapNotNull null }
                    val f = LinkedHashMap<String, Any?>()
                    for ((ak, av) in m) {
                        val key = ak as? String ?: continue
                        if (key !in ALARM_KEYS) { stripped.add("alarms[].$key"); continue }
                        f[key] = av   // values: LinkMirror.doc (sound / by sanitized, updatedAt only next to "agent:*")
                    }
                    f
                } ?: emptyList<Any?>()
                "groups" -> (v as? List<*>)?.mapNotNull { g -> (g as? Map<*, *>)?.let { keep(it, GROUP_KEYS, "groups[]", stripped) } } ?: emptyList<Any?>()
                "daysOff" -> (v as? Map<*, *>)?.let { dm ->
                    val f = keep(dm, DAYS_OFF_KEYS, "daysOff", stripped)
                    (f["ranges"] as? List<*>)?.let { rl -> f["ranges"] = rl.mapNotNull { r -> (r as? Map<*, *>)?.let { keep(it, RANGE_KEYS, "daysOff.ranges[]", stripped) } } }
                    f
                }
                else -> v
            }
        }
        // Backup.encode writes no "sections" key; the live server (server/src/mirror.js validateState) requires a
        // non-empty one. Derive it from what the doc carries so either side may change without breaking uploads.
        val secs = (out["sections"] as? List<*>).orEmpty().filterIsInstance<String>().map { it.uppercase() }.toMutableList()
        if ("ALARMS" !in secs && "alarms" in out) secs += "ALARMS"
        if ("DAYS_OFF" !in secs && "daysOff" in out) secs += "DAYS_OFF"
        if (secs.isEmpty()) return null to listOf("doc:no-sections")
        val ordered = LinkedHashMap<String, Any?>()
        for ((k, v) in out) { if (k == "sections") continue; ordered[k] = v; if (k == "appVersionCode") ordered["sections"] = secs }
        if ("sections" !in ordered) ordered["sections"] = secs
        // v1.3 strict server: every value made valid; what can't be repaired is left out (noted "fixed:...")
        return LinkMirror.doc(ordered, stripped) to stripped.distinct()
    }

    private fun keep(m: Map<*, *>, allowed: Set<String>, path: String, stripped: MutableList<String>): LinkedHashMap<String, Any?> {
        val f = LinkedHashMap<String, Any?>()
        for ((k, v) in m) {
            val key = k as? String ?: continue
            if (key in allowed) f[key] = v else stripped.add("$path.$key")
        }
        return f
    }

    /**
     * PROTOCOL v1.3: which change-log entries go up — agent requests and their outcomes only. An entry made by an agent
     * ("agent:*": applied, refused, asked, and the owner's Allow / Deny, which External logs under the agent), plus the
     * owner's Undo of one of those (by "user"; 0.2 logs it with `undoes` = the agent entry's seq and requestId "", older
     * logs used requestId "undo:<seq>" — both count, [undoneSeqOf]). The owner's own edits, other apps' changes and
     * restores stay on the phone.
     */
    fun uploadable(changes: List<Change>): List<Change> {
        val agentSeqs = changes.filter { it.by.startsWith("agent:") }.map { it.seq }.toHashSet()
        return changes.filter { c ->
            c.by.startsWith("agent:") || (c.by == "user" && undoneSeqOf(c).let { it != 0L && it in agentSeqs })
        }
    }

    /**
     * PUT /v1/phone/state body (PROTOCOL §3): exactly link, deviceSeq, zone, doc, next, changes, pendingApprovals.
     * [changes] = the change log (any order): only [uploadable] entries, the newest [CHANGES_MAX] of them, fewer if the
     * body would pass 256 KB.
     */
    fun encodeUpload(docJson: String, deviceSeq: Long, zone: String, next: Map<String, Long>, changes: List<Change>,
                     pending: List<PendingApproval>, groupUuid: (Long) -> String): Upload {
        val (doc, stripped) = filterDoc(docJson)
        if (doc == null) return Upload(null, stripped.firstOrNull() ?: "doc", stripped)
        val nextOut = LinkMirror.next(next)
        // v1.3: each entry made valid (LinkMirror.change / pending); an unusable one is left out, never sent broken
        val newest = uploadable(changes).sortedBy { it.seq }.mapNotNull { LinkMirror.change(changeJson(it, groupUuid)) }.takeLast(CHANGES_MAX)
        val pend = pending.mapNotNull { LinkMirror.pending(pendingJson(it)) }.take(LinkState.PENDING_LOAD_MAX)
        val wz = LinkMirror.wireZone(zone)
        val notes = if (wz != zone) stripped + "fixed:zone" else stripped
        fun body(d: Map<String, Any?>, n: Int) = linkedMapOf<String, Any?>(
            "link" to LINK_VERSION, "deviceSeq" to deviceSeq.coerceIn(0L, LinkMirror.SAFE_INT_MAX), "zone" to wz, "doc" to d,
            "next" to nextOut, "changes" to newest.takeLast(n), "pendingApprovals" to pend,
        )
        for (n in listOf(newest.size, minOf(newest.size, 20), 0)) {
            val b = body(doc, n)
            // last guard: the same check the server runs; a failure here is a bug and is reported, never sent
            LinkMirror.validate(b)?.let { return Upload(null, it, notes) }
            val s = LinkJson.write(b)
            if (LinkJson.utf8Len(s) <= UPLOAD_MAX_BYTES) return Upload(s, null, notes, n)
        }
        // still over 256 KB with no change-log entries: shed alarms (disabled first, ~10% a round, "truncated": true)
        // rather than fail every upload; the phone keeps them all
        var d: Map<String, Any?> = doc
        for (round in 0 until 64) {
            d = LinkMirror.shrink(d) ?: break
            val b = body(d, 0)
            LinkMirror.validate(b)?.let { return Upload(null, it, notes) }
            val s = LinkJson.write(b)
            if (LinkJson.utf8Len(s) <= UPLOAD_MAX_BYTES) return Upload(s, null, notes + "fixed:alarms-trimmed-to-fit", 0)
        }
        return Upload(null, "too-big", notes)
    }

    // ================================================================================================ other bodies

    /** The server's ack checks (server/src/commands.js, v1.3): only status / reason / alarmUuid / after; reason
     *  [A-Za-z0-9._:- ]{0,80}; alarmUuid [A-Za-z0-9-]{0,64}; `after` an object or null. An `after` that is not one valid
     *  v1.3 alarm (mirror.js validateAlarm) is stored as null with a note and the ack still counts — the server no
     *  longer caps its length. An ack the server would refuse with 400 would be re-sent forever, so the phone still
     *  makes every ack acceptable and small: odd reason characters become "_", a bad uuid becomes "", `after` is the
     *  LinkMirror-normalised alarm (SyncPlan via alarmJson) and is dropped when over [ACK_AFTER_MAX] chars (the next
     *  state upload carries the alarm anyway). */
    private val ACK_REASON_BAD = Regex("[^A-Za-z0-9._:\\- ]")
    private val ACK_UUID = Regex("[A-Za-z0-9-]{0,64}")
    const val ACK_AFTER_MAX = 8000

    fun ackReason(r: String): String = r.replace(ACK_REASON_BAD, "_").take(80)

    fun encodeAck(a: Ack): String {
        val uuid = a.alarmUuid.takeIf { ACK_UUID.matches(it) } ?: ""
        val after = a.after?.takeIf { LinkJson.write(it).length <= ACK_AFTER_MAX }
        return LinkJson.write(linkedMapOf("status" to a.status, "reason" to ackReason(a.reason), "alarmUuid" to uuid, "after" to after))
    }

    fun encodeRegister(): String = LinkJson.write(linkedMapOf("linkVersion" to LINK_VERSION))

    fun encodePushToken(token: String?): String = LinkJson.write(linkedMapOf("token" to token))

    fun encodeLevel(level: AgentLevel): String = LinkJson.write(linkedMapOf("level" to level.wire))

    data class Registered(val deviceId: String, val deviceKey: String) {
        /** 1.0 FXR (SEC10-N5): never the device key (or id) in a log line or crash message. */
        override fun toString() = "Registered(<redacted>)"
    }

    fun decodeRegister(body: String): Registered? {
        val o = LinkJson.parseObject(body, 16 * 1024) ?: return null
        val id = o["deviceId"] as? String ?: return null
        val key = o["deviceKey"] as? String ?: return null
        return if (DEVICE_ID.matches(id) && DEVICE_KEY.matches(key)) Registered(id, key) else null
    }

    /**
     * v1.3 (M2) register answer when the phone sent its kept device header ([existing]): either a resume —
     * `{deviceId, resumed:true}`, no key in the body, deviceId == ours -> [existing] unchanged — or a fresh registration
     * `{deviceId, deviceKey}` (the server didn't know our key and the slot was free) -> the new pair. Anything else
     * (a resume naming another device id, a key of the wrong shape) -> null (bad-register; the kept key stays).
     */
    fun decodeRegisterResume(body: String, existing: Registered): Registered? {
        val o = LinkJson.parseObject(body, 16 * 1024) ?: return null
        if (o["deviceKey"] != null) return decodeRegister(body)
        val id = o["deviceId"] as? String ?: return null
        return if (o["resumed"] == true && id == existing.deviceId) existing else null
    }

    /** v1.5.1 (security R2-2(4)): the register reply's additive `previous` field — "replaced" = the device key this phone
     *  sent belonged to a device another registration had retired (another phone took over Link while it was off here).
     *  null when absent or not a short string. The register decode reads only the keys it knows, so this and any other
     *  extra field are harmless (PROTOCOL: additive fields). */
    fun decodeRegisterPrevious(body: String): String? =
        (LinkJson.parseObject(body, 16 * 1024)?.get("previous") as? String)?.takeIf { it.length <= 32 }

    data class AgentInfo(val name: String, val clientId: String, val level: AgentLevel, val lastSeenAt: Long, val revoked: Boolean,
                         val setupKeyAvailable: Boolean)

    /** GET /v1/phone/agents → `[ … ]` (or `{"agents":[…]}`). Invalid rows are dropped; null = unusable body. */
    fun decodeAgents(body: String): List<AgentInfo>? {
        val r = LinkJson.parse(body, 64 * 1024) as? LinkJson.Parsed.Ok ?: return null
        val list = when (val v = r.value) { is List<*> -> v; is Map<*, *> -> v["agents"] as? List<*> ?: return null; else -> return null }
        return list.take(64).mapNotNull { x ->
            val m = x as? Map<*, *> ?: return@mapNotNull null
            val name = (m["name"] as? String)?.takeIf { isAgentName(it) } ?: return@mapNotNull null
            val cid = (m["clientId"] as? String)?.takeIf { CLIENT_ID.matches(it) } ?: ""
            val level = AgentLevel.of(m["level"]) ?: return@mapNotNull null
            AgentInfo(name, cid, level, (m["lastSeenAt"] as? Long) ?: 0L, m["revoked"] == true, m["setupKeyAvailable"] == true)
        }
    }

    data class SetupKey(val clientId: String, val clientSecret: String)

    fun decodeSetupKey(body: String): SetupKey? {
        val o = LinkJson.parseObject(body, 16 * 1024) ?: return null
        val id = (o["clientId"] as? String)?.takeIf { CLIENT_ID.matches(it) } ?: return null
        val sec = (o["clientSecret"] as? String)?.takeIf { CLIENT_SECRET.matches(it) } ?: return null
        return SetupKey(id, sec)
    }

    /** `{"error":"revoked"}` / `{"code":"replaced"}` → the code if it is a short safe token. */
    fun decodeErrorCode(body: String?): String? {
        if (body == null) return null
        val o = LinkJson.parseObject(body, 16 * 1024) ?: return null
        val c = (o["error"] ?: o["code"]) as? String ?: return null
        return c.takeIf { SAFE_CODE.matches(it) }
    }

    /** Maps External's DUPLICATE reason ("dup:APPLIED") or a logged status to the ack status word. */
    fun ackStatusOf(s: ApplyStatus): String = when (s) {
        ApplyStatus.APPLIED -> Ack.APPLIED
        ApplyStatus.REJECTED -> Ack.REJECTED
        ApplyStatus.NEEDS_APPROVAL -> Ack.NEEDS_APPROVAL
        ApplyStatus.DUPLICATE -> Ack.DUPLICATE
    }

    fun ackStatusOfDup(reason: String): String = when (reason.removePrefix("dup:")) {
        "APPLIED" -> Ack.APPLIED
        "REJECTED" -> Ack.REJECTED
        "NEEDS_APPROVAL" -> Ack.NEEDS_APPROVAL
        else -> Ack.DUPLICATE
    }
}
