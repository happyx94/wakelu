// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/data/StoreJson.kt (sha256 b00f5176330a7792), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.data

import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup
import com.lulabs.wakelu.v10.old020.engine.AlarmState
import com.lulabs.wakelu.v10.old020.engine.Ring
import com.lulabs.wakelu.v10.old020.engine.RingKind
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/* org.json codec for [StoreData] (lane B). Unknown keys are ignored; missing keys take the model defaults. */
object StoreJson {
    /** 1 = 0.1.x; 2 = 0.2 (fields in StoreJson02). */
    const val SCHEMA = 2

    fun encode(d: StoreData): JSONObject = JSONObject().apply {
        put("v", SCHEMA)
        put("nextId", d.nextId)
        put("settings", settings(d.settings))
        put("alarms", JSONArray().also { arr -> d.alarms.forEach { arr.put(alarm(it)) } })
        put("groups", JSONArray().also { arr -> d.groups.forEach { arr.put(group(it)) } })
        put("states", JSONArray().also { arr -> d.states.values.forEach { arr.put(state(it)) } })
        d.test?.let { put("test", JSONObject().put("id", it.alarmId).put("at", it.at).put("fired", it.fired)) }
        put("active", JSONArray().also { arr -> d.active.forEach { arr.put(active(it)) } })
        put("upcomingHidden", d.upcomingHidden)
        put("daysOff", StoreJson02.daysOff(d.daysOff))
        if (d.installId.isNotEmpty()) put("installId", d.installId)   // 0.2 (R5a M8): never in the SAF backup file (it does go to Android Auto Backup on purpose: that is how RESTORED is detected; R5c N-7)
        if (d.lastZone.isNotEmpty()) put("lastZone", d.lastZone)   // 0.2.0 lane EZ (ZoneHop): reset to "" on an Android backup restore
        d.lastTest?.let {
            put("lastTest", JSONObject().put("id", it.alarmId).put("scheduledAt", it.scheduledAt).put("rangAt", it.rangAt)
                .put("outcome", it.outcome).put("resolvedAt", it.resolvedAt).put("silent", it.silent))
        }
    }

    /** Throws (JSONException / IllegalArgumentException) on a structurally broken file. */
    fun decode(o: JSONObject): StoreData = decodeVersioned(o).first

    /** 0.2: the data plus the file's schema ("v"); Store migrates a schema < 2 file once. */
    fun decodeVersioned(o: JSONObject): Pair<StoreData, Int> {
        if (!o.has("v")) throw IllegalArgumentException("no schema version")
        val alarms = o.optJSONArray("alarms").objs().map { alarmOf(it) }
        val groups = o.optJSONArray("groups").objs().map { groupOf(it) }
        val states = o.optJSONArray("states").objs().map { stateOf(it) }.associateBy { it.alarmId }
        val test = o.optJSONObject("test")?.let { TestInfo(it.getLong("id"), it.getLong("at"), it.optBoolean("fired")) }
        val active = o.optJSONArray("active").objs().map { activeOf(it) }
        val last = o.optJSONObject("lastTest")?.let {
            TestResult(it.getLong("id"), it.optLong("scheduledAt"), it.optLong("rangAt"), it.optString("outcome"),
                it.optLong("resolvedAt"), it.optBoolean("silent"))
        }
        return StoreData(
            alarms = alarms, groups = groups, states = states,
            settings = o.optJSONObject("settings")?.let { settingsOf(it) } ?: AppSettings(),
            nextId = o.optLong("nextId", 1), test = test, active = active,
            upcomingHidden = o.optString("upcomingHidden", ""), lastTest = last,
            daysOff = StoreJson02.daysOffOf(o.optJSONObject("daysOff")),
            installId = o.optString("installId", ""),
            lastZone = o.optString("lastZone", ""),
        ) to o.optInt("v", 1)
    }

    private fun JSONArray?.objs(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).map { getJSONObject(it) }
    }

    private fun alarm(a: Alarm) = JSONObject().apply {
        put("id", a.id); put("hour", a.hour); put("minute", a.minute); put("days", a.days)
        a.date?.let { put("date", it.toString()) }
        put("enabled", a.enabled); put("label", a.label); put("groupId", a.groupId); put("armedAt", a.armedAt)
        put("skip", a.skipOccurrence)
        a.pausedUntil?.let { put("pausedUntil", it.toString()) }
        a.series?.let { put("series", StoreJson02.series(it)) }
        put("sound", a.sound); put("volume", a.volume); put("vibrate", a.vibrate); put("vibPattern", a.vibrationPattern)
        put("snoozeMin", a.snoozeMin); put("snoozeMax", a.snoozeMax); put("gradualSec", a.gradualSec)
        put("order", a.order); put("createdAt", a.createdAt); put("isTest", a.isTest)
        StoreJson02.putAlarm(this, a)
    }

    private fun alarmOf(o: JSONObject) = StoreJson02.alarmOf(o, Alarm(
        id = o.getLong("id"), hour = o.getInt("hour").coerceIn(0, 23), minute = o.getInt("minute").coerceIn(0, 59),
        days = o.optInt("days", 0),
        date = o.optString("date", "").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) },
        enabled = o.optBoolean("enabled", true), label = o.optString("label", ""), groupId = o.optLong("groupId", 0),
        armedAt = o.optLong("armedAt", 0), skipOccurrence = o.optLong("skip", 0),
        pausedUntil = o.optString("pausedUntil", "").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) },
        series = o.optJSONObject("series")?.let { StoreJson02.seriesOf(it) },
        sound = o.optString("sound", ""), volume = o.optInt("volume", 70), vibrate = o.optBoolean("vibrate", true),
        vibrationPattern = o.optInt("vibPattern", 0), snoozeMin = o.optInt("snoozeMin", 5),
        snoozeMax = o.optInt("snoozeMax", 3), gradualSec = o.optInt("gradualSec", 0), order = o.optInt("order", 0),
        createdAt = o.optLong("createdAt", 0), isTest = o.optBoolean("isTest", false),
    ))

    private fun group(g: AlarmGroup) = JSONObject().put("id", g.id).put("name", g.name).put("enabled", g.enabled)
        .put("collapsed", g.collapsed).put("order", g.order).put("uuid", g.uuid)

    private fun groupOf(o: JSONObject) = AlarmGroup(o.getLong("id"), o.optString("name", ""),
        o.optBoolean("enabled", true), o.optBoolean("collapsed", false), o.optInt("order", 0), o.optString("uuid", ""))

    private fun state(s: AlarmState) = JSONObject().put("id", s.alarmId).put("watermark", s.watermark)
        .put("snoozeUntil", s.snoozeUntil).put("snoozeCount", s.snoozeCount).put("snoozeOcc", s.snoozeOccurrence)
        .put("seriesStop", s.seriesStopOccurrence).also { StoreJson02.putState(it, s) }

    private fun stateOf(o: JSONObject) = StoreJson02.stateOf(o, AlarmState(o.getLong("id"), o.optLong("watermark"), o.optLong("snoozeUntil"),
        o.optInt("snoozeCount"), o.optLong("snoozeOcc"), o.optLong("seriesStop")))

    private fun ring(r: Ring) = JSONObject().put("id", r.alarmId).put("at", r.at).put("occ", r.occurrence)
        .put("index", r.index).put("kind", r.kind.name)

    private fun ringOf(o: JSONObject) = Ring(o.getLong("id"), o.getLong("at"), o.optLong("occ"), o.optInt("index"),
        RingKind.valueOf(o.optString("kind", "MAIN")))

    private fun active(a: ActiveRing) = JSONObject().put("ring", ring(a.ring)).put("late", a.late)
        .put("firedAt", a.firedAt).put("startedAt", a.startedAt).put("fallback", a.fallback)

    private fun activeOf(o: JSONObject) = ActiveRing(ringOf(o.getJSONObject("ring")), o.optBoolean("late"),
        o.optLong("firedAt"), o.optLong("startedAt"), o.optBoolean("fallback"))

    private fun settings(s: AppSettings) = JSONObject().apply {
        put("themeMode", s.themeMode); put("upcomingLeadMin", s.upcomingLeadMin); put("volumeKeys", s.volumeKeys)
        put("ringMinutes", s.ringMinutes); put("defaultSnoozeMin", s.defaultSnoozeMin)
        put("defaultSnoozeMax", s.defaultSnoozeMax); put("defaultVolume", s.defaultVolume)
        put("defaultGradualSec", s.defaultGradualSec); put("defaultSound", s.defaultSound)
        put("defaultVibrate", s.defaultVibrate); put("sortMode", s.sortMode)
        put("healthAck", JSONArray().also { arr -> s.healthAck.sorted().forEach { arr.put(it) } })
    }

    private fun settingsOf(o: JSONObject): AppSettings {
        val d = AppSettings()
        val ack = o.optJSONArray("healthAck")?.let { arr -> (0 until arr.length()).map { arr.getString(it) }.toSet() }
        return AppSettings(
            themeMode = o.optInt("themeMode", d.themeMode), upcomingLeadMin = o.optInt("upcomingLeadMin", d.upcomingLeadMin),
            volumeKeys = o.optInt("volumeKeys", d.volumeKeys), ringMinutes = o.optInt("ringMinutes", d.ringMinutes),
            defaultSnoozeMin = o.optInt("defaultSnoozeMin", d.defaultSnoozeMin),
            defaultSnoozeMax = o.optInt("defaultSnoozeMax", d.defaultSnoozeMax),
            defaultVolume = o.optInt("defaultVolume", d.defaultVolume),
            defaultGradualSec = o.optInt("defaultGradualSec", d.defaultGradualSec),
            defaultSound = o.optString("defaultSound", d.defaultSound),
            defaultVibrate = o.optBoolean("defaultVibrate", d.defaultVibrate), sortMode = o.optInt("sortMode", d.sortMode),
            healthAck = ack ?: d.healthAck,
        )
    }
}
