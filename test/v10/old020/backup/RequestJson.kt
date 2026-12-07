// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/RequestJson.kt (sha256 f057867a9bc35986), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.engine.Series

/*
 * Wakelu 0.2 (lane D2, R5a S1 — changed after R5a): JSON form of an [ExternalChange], stored in changes.json
 * (phone-local form only) on NEEDS_APPROVAL entries so the owner's "Allow" can re-run EXACTLY that request after an
 * app restart. `{"type":"add|edit|enable|skip-next|cancel-skip|pause|delete|days-off-add|days-off-remove",
 * "requestId":…, …}`. Decoding is strict (any bad value -> null = "no-request": the approval can't be re-run, the
 * owner is told to ask again); External re-validates everything when it runs anyway. Never throws.
 */
internal object RequestJson {
    fun encode(c: ExternalChange): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        fun put(k: String, v: JsonValue) { m[k] = v }
        when (c) {
            is ExternalChange.Add -> { put("type", JStr("add")); put("spec", spec(c.spec)) }
            is ExternalChange.Edit -> { put("type", JStr("edit")); put("uuid", JStr(c.uuid)); put("patch", patch(c.patch)) }
            is ExternalChange.SetEnabled -> { put("type", JStr("enable")); put("uuid", JStr(c.uuid)); put("enabled", JBool(c.enabled)) }
            is ExternalChange.SkipNext -> { put("type", JStr("skip-next")); put("uuid", JStr(c.uuid)) }
            is ExternalChange.CancelSkip -> { put("type", JStr("cancel-skip")); put("uuid", JStr(c.uuid)) }
            is ExternalChange.PauseUntil -> { put("type", JStr("pause")); put("uuid", JStr(c.uuid)); put("until", Codec.dateJson(c.until)) }
            is ExternalChange.Delete -> { put("type", JStr("delete")); put("uuid", JStr(c.uuid)) }
            is ExternalChange.DaysOffAdd -> { put("type", JStr("days-off-add")); put("range", Codec.rangeJson(c.range)) }
            is ExternalChange.DaysOffRemove -> { put("type", JStr("days-off-remove")); put("range", Codec.rangeJson(c.range)) }
        }
        put("requestId", JStr(c.requestId))
        return JObj(m)
    }

    private fun opt(v: Int?): JsonValue = if (v == null) JNull else JLong(v.toLong())

    private fun spec(s: AlarmSpec): JObj = MiniJson.obj(
        "hour" to JLong(s.hour.toLong()), "minute" to JLong(s.minute.toLong()), "days" to JLong(s.days.toLong()),
        "date" to Codec.dateJson(s.date), "label" to JStr(s.label), "series" to Codec.seriesJson(s.series),
        "skipDaysOff" to (s.skipDaysOff?.let { JBool(it) } ?: JNull), "enabled" to JBool(s.enabled),
        "sound" to (s.sound?.let { JStr(it) } ?: JNull), "volume" to opt(s.volume),
        "vibrate" to (s.vibrate?.let { JBool(it) } ?: JNull), "snoozeMin" to opt(s.snoozeMin), "snoozeMax" to opt(s.snoozeMax),
        "gradualSec" to opt(s.gradualSec), "wakeCheckMin" to JLong(s.wakeCheckMin.toLong()),
        "sunriseMin" to JLong(s.sunriseMin.toLong()), "groupUuid" to JStr(s.groupUuid), "uuid" to JStr(s.uuid),
    )

    /** Absent key = unchanged; for date / series a present key (value or null) = Opt(value). */
    private fun patch(p: AlarmPatch): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        p.hour?.let { m["hour"] = JLong(it.toLong()) }
        p.minute?.let { m["minute"] = JLong(it.toLong()) }
        p.days?.let { m["days"] = JLong(it.toLong()) }
        p.date?.let { m["date"] = Codec.dateJson(it.value) }
        p.label?.let { m["label"] = JStr(it) }
        p.series?.let { m["series"] = Codec.seriesJson(it.value) }
        p.skipDaysOff?.let { m["skipDaysOff"] = JBool(it) }
        p.sound?.let { m["sound"] = JStr(it) }
        p.volume?.let { m["volume"] = JLong(it.toLong()) }
        p.vibrate?.let { m["vibrate"] = JBool(it) }
        p.snoozeMin?.let { m["snoozeMin"] = JLong(it.toLong()) }
        p.snoozeMax?.let { m["snoozeMax"] = JLong(it.toLong()) }
        p.gradualSec?.let { m["gradualSec"] = JLong(it.toLong()) }
        p.wakeCheckMin?.let { m["wakeCheckMin"] = JLong(it.toLong()) }
        p.sunriseMin?.let { m["sunriseMin"] = JLong(it.toLong()) }
        p.groupUuid?.let { m["groupUuid"] = JStr(it) }
        return JObj(m)
    }

    private class Bad : Exception() { override fun fillInStackTrace(): Throwable = this }

    fun decode(v: JsonValue?): ExternalChange? = try { inner(v) } catch (t: Throwable) { null }

    private fun inner(v: JsonValue?): ExternalChange? {
        if (v !is JObj) return null
        val f = v.fields
        val rid = str(f, "requestId") ?: ""
        if (rid.isNotEmpty() && !Rules.requestIdOk(rid)) return null
        fun uuid() = str(f, "uuid")?.takeIf { Rules.uuidOk(it) } ?: throw Bad()
        fun range() = Codec.rangeOf(f["range"] ?: throw Bad(), "range", ArrayList()) ?: throw Bad()
        return when (str(f, "type")) {
            "add" -> ExternalChange.Add(specOf(f["spec"] as? JObj ?: return null), rid)
            "edit" -> ExternalChange.Edit(uuid(), patchOf(f["patch"] as? JObj ?: return null), rid)
            "enable" -> ExternalChange.SetEnabled(uuid(), (f["enabled"] as? JBool ?: return null).v, rid)
            "skip-next" -> ExternalChange.SkipNext(uuid(), rid)
            "cancel-skip" -> ExternalChange.CancelSkip(uuid(), rid)
            "pause" -> ExternalChange.PauseUntil(uuid(), date(f["until"]), rid)
            "delete" -> ExternalChange.Delete(uuid(), rid)
            "days-off-add" -> ExternalChange.DaysOffAdd(range(), rid)
            "days-off-remove" -> ExternalChange.DaysOffRemove(range(), rid)
            else -> null
        }
    }

    private fun str(f: Map<String, JsonValue>, k: String): String? = when (val x = f[k]) { null, JNull -> null; is JStr -> x.v; else -> throw Bad() }
    private fun int(f: Map<String, JsonValue>, k: String): Int? = when (val x = f[k]) {
        null, JNull -> null
        is JLong -> if (x.v in -100_000L..100_000L) x.v.toInt() else throw Bad()
        else -> throw Bad()
    }
    private fun bool(f: Map<String, JsonValue>, k: String): Boolean? = when (val x = f[k]) { null, JNull -> null; is JBool -> x.v; else -> throw Bad() }
    private fun date(x: JsonValue?) = when (x) { null, JNull -> null; is JStr -> Codec.parseDate(x.v) ?: throw Bad(); else -> throw Bad() }
    private fun series(x: JsonValue?): Series? = when (x) { null, JNull -> null; else -> Codec.seriesOf(x).first ?: throw Bad() }

    private fun specOf(o: JObj): AlarmSpec {
        val f = o.fields
        return AlarmSpec(
            hour = int(f, "hour") ?: throw Bad(), minute = int(f, "minute") ?: throw Bad(), days = int(f, "days") ?: 0,
            date = date(f["date"]), label = str(f, "label") ?: "", series = series(f["series"]),
            skipDaysOff = bool(f, "skipDaysOff"), enabled = bool(f, "enabled") ?: true, sound = str(f, "sound"),
            volume = int(f, "volume"), vibrate = bool(f, "vibrate"), snoozeMin = int(f, "snoozeMin"),
            snoozeMax = int(f, "snoozeMax"), gradualSec = int(f, "gradualSec"), wakeCheckMin = int(f, "wakeCheckMin") ?: 0,
            sunriseMin = int(f, "sunriseMin") ?: 0, groupUuid = str(f, "groupUuid") ?: "", uuid = str(f, "uuid") ?: "",
        )
    }

    private fun patchOf(o: JObj): AlarmPatch {
        val f = o.fields
        return AlarmPatch(
            hour = int(f, "hour"), minute = int(f, "minute"), days = int(f, "days"),
            date = if (f.containsKey("date")) Opt(date(f["date"])) else null, label = str(f, "label"),
            series = if (f.containsKey("series")) Opt(series(f["series"])) else null, skipDaysOff = bool(f, "skipDaysOff"),
            sound = str(f, "sound"), volume = int(f, "volume"), vibrate = bool(f, "vibrate"), snoozeMin = int(f, "snoozeMin"),
            snoozeMax = int(f, "snoozeMax"), gradualSec = int(f, "gradualSec"), wakeCheckMin = int(f, "wakeCheckMin"),
            sunriseMin = int(f, "sunriseMin"), groupUuid = str(f, "groupUuid"),
        )
    }
}
