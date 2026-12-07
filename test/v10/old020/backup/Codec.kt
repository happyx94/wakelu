// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/Codec.kt (sha256 c581f9228876be2b), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.AppSettings
import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar
import com.lulabs.wakelu.v10.old020.daysoff.Holidays
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup
import com.lulabs.wakelu.v10.old020.engine.Series
import java.time.LocalDate
import java.util.UUID

/*
 * Wakelu 0.2 (lane D): JSON <-> model codecs shared by the backup / sync document (Backup), the change log
 * (ChangeLogJson) and their tests. PURE KOTLIN. The schema is documented in agent-ready.md §3; key names are the
 * model's field names. Decoding is lenient where the safety direction allows it ("when in doubt, the alarm RINGS"):
 * only an alarm whose WHEN can't be known (hour / minute / days / a one-off's date) is dropped; any other bad value
 * falls back to its default with a warning.
 */
internal object Codec {
    private val D = Alarm(id = 0, hour = 0, minute = 0)
    private val S = AppSettings()

    fun derivedUuid(seed: String): String = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()

    fun parseDate(s: String): LocalDate? {
        if (s.length != 10 || s[4] != '-' || s[7] != '-') return null
        for (k in s.indices) if (k != 4 && k != 7 && s[k] !in '0'..'9') return null
        val d = try { LocalDate.parse(s) } catch (e: Exception) { return null }
        return if (Rules.yearOk(d)) d else null
    }

    fun dateJson(d: LocalDate?): JsonValue = if (d == null) JNull else JStr(d.toString())

    // ------------------------------------------------------------------------------------------------ series

    fun seriesJson(s: Series?): JsonValue = if (s == null) JNull else MiniJson.obj(
        "style" to JStr(if (s.style == Series.HOURLY) "hourly" else "repeat"),
        "intervalMin" to JLong(s.intervalMin.toLong()),
        "count" to JLong(s.count.toLong()),
    )

    /** null + reason when invalid. */
    fun seriesOf(v: JsonValue): Pair<Series?, String?> {
        if (v !is JObj) return null to "bad:series"
        val st = v.fields["style"]
        val style = when {
            st == null || st is JNull -> Series.REPEAT
            st is JStr && st.v == "repeat" -> Series.REPEAT
            st is JStr && st.v == "hourly" -> Series.HOURLY
            else -> return null to "bad:series-style"
        }
        val iv = v.fields["intervalMin"]
        val cv = v.fields["count"]
        if (iv !is JLong || iv.v !in 0L..10_000L) return null to "bad:series-interval"
        if (cv !is JLong || cv.v !in 0L..10_000L) return null to "bad:series-count"
        val s = Series(iv.v.toInt(), cv.v.toInt(), style)
        val p = Rules.seriesProblem(s)
        return if (p != null) null to p else s to null
    }

    // ------------------------------------------------------------------------------------------------ alarm

    /** [groupUuid] null = don't write the key (change-log form writes the local groupId instead). */
    fun alarmJson(a: Alarm, groupUuid: String?, local: Boolean): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        if (local) { m["id"] = JLong(a.id); m["groupId"] = JLong(a.groupId) }
        m["uuid"] = JStr(a.uuid)
        m["hour"] = JLong(a.hour.toLong())
        m["minute"] = JLong(a.minute.toLong())
        m["days"] = JLong(a.days.toLong())
        m["date"] = dateJson(a.date)
        m["enabled"] = JBool(a.enabled)
        m["label"] = JStr(a.label)
        if (groupUuid != null) m["groupUuid"] = JStr(groupUuid)
        m["series"] = seriesJson(a.series)
        m["skipDaysOff"] = JBool(a.skipDaysOff)
        m["skipOccurrence"] = JLong(a.skipOccurrence)
        m["skipRingAt"] = JLong(a.skipRingAt)
        m["pausedUntil"] = dateJson(a.pausedUntil)
        m["sound"] = JStr(a.sound)
        m["volume"] = JLong(a.volume.toLong())
        m["vibrate"] = JBool(a.vibrate)
        m["vibrationPattern"] = JLong(a.vibrationPattern.toLong())
        m["snoozeMin"] = JLong(a.snoozeMin.toLong())
        m["snoozeMax"] = JLong(a.snoozeMax.toLong())
        m["gradualSec"] = JLong(a.gradualSec.toLong())
        m["wakeCheckMin"] = JLong(a.wakeCheckMin.toLong())
        m["sunriseMin"] = JLong(a.sunriseMin.toLong())
        m["order"] = JLong(a.order.toLong())
        m["createdAt"] = JLong(a.createdAt)
        m["createdBy"] = JStr(a.createdBy)
        m["updatedBy"] = JStr(a.updatedBy)
        m["updatedAt"] = JLong(a.updatedAt)
        return JObj(m)
    }

    class AlarmRead(val alarm: Alarm, val groupUuid: String)

    /**
     * Decode one alarm object. null = dropped (a warning was added). [alarm.uuid] is the normalized uuid, or "" when it
     * was missing / malformed (the caller assigns one). [local] = change-log form (reads id + groupId).
     */
    fun alarmOf(v: JsonValue, where: String, w: MutableList<String>, local: Boolean): AlarmRead? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val r = Fields(v.fields, where, w)
        fun drop(why: String): AlarmRead? { w += "$where dropped: $why"; return null }
        val hour = r.reqInt("hour", Rules::hourOk) ?: return drop("bad:hour")
        val minute = r.reqInt("minute", Rules::minuteOk) ?: return drop("bad:minute")
        val days = r.strictInt("days", 0, Rules::daysOk) ?: return drop("bad:days")
        var date: LocalDate? = null
        val dv = v.fields["date"]
        if (dv != null && dv !is JNull) {
            val d = (dv as? JStr)?.let { parseDate(it.v) }
            if (days != 0) { w += "$where.date ignored: a repeating alarm has no date" }
            else if (d == null) return drop("bad:date")
            else date = d
        }
        var series: Series? = null
        val sv = v.fields["series"]
        if (sv != null && sv !is JNull) {
            val (s, why) = seriesOf(sv)
            if (s == null) w += "$where.series ignored: $why" else series = s
        }
        val rawUuid = r.str("uuid", "")
        val uuid = if (Rules.uuidOk(rawUuid)) Rules.normUuid(rawUuid) else {
            w += "$where.uuid ${if (rawUuid.isEmpty()) "missing" else "invalid"}: a new one is assigned"
            ""
        }
        val (label, fixed) = Rules.repairText(r.str("label", ""), Rules.LABEL_MAX)
        if (fixed) w += "$where.label repaired (too long or bad characters)"
        val gRaw = r.str("groupUuid", "")
        val groupUuid = when {
            gRaw.isEmpty() -> ""
            Rules.uuidOk(gRaw) -> Rules.normUuid(gRaw)
            else -> { w += "$where.groupUuid invalid: no group"; "" }
        }
        var sound = r.str("sound", D.sound)
        if (sound.length > Rules.SOUND_MAX || sound.any { it.code < 0x20 } || Rules.hasLoneSurrogate(sound)) {
            w += "$where.sound invalid: default tone"; sound = ""
        }
        var pausedUntil: LocalDate? = null
        val pv = v.fields["pausedUntil"]
        if (pv != null && pv !is JNull) {
            pausedUntil = (pv as? JStr)?.let { parseDate(it.v) }
            if (pausedUntil == null) w += "$where.pausedUntil invalid: not paused"
        }
        val createdBy = r.str("createdBy", "user").let { if (Rules.byOk(it)) it else { w += "$where.createdBy invalid: \"user\""; "user" } }
        val updatedBy = r.str("updatedBy", "user").let { if (Rules.byOk(it)) it else { w += "$where.updatedBy invalid: \"user\""; "user" } }
        val a = Alarm(
            id = if (local) r.long("id", 0L) { it >= 0 } else 0L,
            hour = hour, minute = minute, days = days, date = date,
            enabled = r.bool("enabled", true),
            label = label,
            groupId = if (local) r.long("groupId", 0L) { it >= 0 } else 0L,
            armedAt = 0,
            skipOccurrence = r.long("skipOccurrence", 0) { it >= 0 },
            pausedUntil = pausedUntil,
            series = series,
            sound = sound,
            volume = r.int("volume", D.volume, Rules::volumeOk),
            vibrate = r.bool("vibrate", D.vibrate),
            vibrationPattern = r.int("vibrationPattern", D.vibrationPattern, Rules::vibPatternOk),
            snoozeMin = r.int("snoozeMin", D.snoozeMin, Rules::snoozeMinOk),
            snoozeMax = r.int("snoozeMax", D.snoozeMax, Rules::snoozeMaxOk),
            gradualSec = r.int("gradualSec", D.gradualSec, Rules::gradualOk),
            order = r.int("order", 0) { true },
            createdAt = r.long("createdAt", 0) { it >= 0 },
            isTest = false,
            skipDaysOff = r.bool("skipDaysOff", false),
            skipRingAt = r.long("skipRingAt", 0) { it >= 0 },
            wakeCheckMin = r.int("wakeCheckMin", 0, Rules::wakeOk),
            sunriseMin = r.int("sunriseMin", 0, Rules::sunriseOk),
            uuid = uuid,
            createdBy = createdBy,
            updatedBy = updatedBy,
            updatedAt = r.long("updatedAt", 0) { it >= 0 },
        )
        return AlarmRead(a, groupUuid)
    }

    // ------------------------------------------------------------------------------------------------ group

    fun groupJson(g: AlarmGroup): JObj = MiniJson.obj(
        "uuid" to JStr(g.uuid),
        "name" to JStr(g.name),
        "enabled" to JBool(g.enabled),
        "collapsed" to JBool(g.collapsed),
        "order" to JLong(g.order.toLong()),
    )

    /** uuid "" when missing / malformed (caller assigns). */
    fun groupOf(v: JsonValue, where: String, w: MutableList<String>): AlarmGroup? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val r = Fields(v.fields, where, w)
        val rawUuid = r.str("uuid", "")
        val uuid = if (Rules.uuidOk(rawUuid)) Rules.normUuid(rawUuid) else {
            w += "$where.uuid ${if (rawUuid.isEmpty()) "missing" else "invalid"}: a new one is assigned"; ""
        }
        val (name, fixed) = Rules.repairText(r.str("name", ""), Rules.GROUP_NAME_MAX)
        if (fixed) w += "$where.name repaired (too long or bad characters)"
        return AlarmGroup(id = 0, name = name, enabled = r.bool("enabled", true), collapsed = r.bool("collapsed", false),
            order = r.int("order", 0) { true }, uuid = uuid)
    }

    // ------------------------------------------------------------------------------------------------ days off

    private val HOLIDAY_KEY = Regex("^[a-z]{2}\\.[a-z0-9_]{1,40}$")

    fun rangeJson(r: DayRange): JObj = MiniJson.obj("start" to JStr(r.start.toString()), "end" to JStr(r.end.toString()), "note" to JStr(r.note))

    fun daysOffJson(c: DaysOffCalendar): JObj = MiniJson.obj(
        "usHolidays" to JBool(c.usHolidays),
        "holidays" to JArr(c.holidays.sorted().map { JStr(it) }),
        "ranges" to JArr(c.ranges.filter { !it.start.isAfter(it.end) }.map { rangeJson(it) }),
        "workdays" to JArr(c.workdays.sorted().map { JStr(it.toString()) }),
    )

    fun rangeOf(v: JsonValue, where: String, w: MutableList<String>): DayRange? {
        if (v !is JObj) { w += "$where dropped: not an object"; return null }
        val s = (v.fields["start"] as? JStr)?.let { parseDate(it.v) }
        val e = (v.fields["end"] as? JStr)?.let { parseDate(it.v) }
        if (s == null || e == null) { w += "$where dropped: bad date"; return null }
        if (s.isAfter(e)) { w += "$where dropped: start after end"; return null }
        val nv = v.fields["note"]
        val (note, fixed) = Rules.repairText((nv as? JStr)?.v ?: "", Rules.NOTE_MAX)
        if (fixed || (nv != null && nv !is JNull && nv !is JStr)) w += "$where.note repaired"
        return DayRange(s, e, note)
    }

    fun daysOffOf(o: JObj, w: MutableList<String>, maxRanges: Int, maxWorkdays: Int): DaysOffCalendar {
        val r = Fields(o.fields, "daysOff", w)
        val us = r.bool("usHolidays", false)
        val hv = o.fields["holidays"]
        val holidays: Set<String> = when {
            hv == null || hv is JNull -> Holidays.DEFAULT_ON
            hv !is JArr -> { w += "daysOff.holidays invalid: default set"; Holidays.DEFAULT_ON }
            else -> {
                val out = LinkedHashSet<String>()
                hv.items.forEachIndexed { k, it ->
                    if (it is JStr && HOLIDAY_KEY.matches(it.v)) { out += it.v } else { w += "daysOff.holidays[$k] dropped" }
                }
                out
            }
        }
        val ranges = ArrayList<DayRange>()
        when (val rv = o.fields["ranges"]) {
            null, JNull -> {}
            is JArr -> rv.items.forEachIndexed { k, it ->
                if (ranges.size >= maxRanges) {
                    if (k == maxRanges) { w += "daysOff.ranges: more than $maxRanges, rest dropped" }
                } else {
                    val x = rangeOf(it, "daysOff.ranges[$k]", w)
                    if (x != null) { ranges += x }
                }
            }
            else -> { w += "daysOff.ranges invalid: none" }
        }
        val workdays = LinkedHashSet<LocalDate>()
        when (val wv = o.fields["workdays"]) {
            null, JNull -> {}
            is JArr -> wv.items.forEachIndexed { k, it ->
                val d = (it as? JStr)?.let { s -> parseDate(s.v) }
                if (d == null) { w += "daysOff.workdays[$k] dropped" }
                else if (workdays.size < maxWorkdays) { workdays += d }
            }
            else -> { w += "daysOff.workdays invalid: none" }
        }
        return DaysOffCalendar(usHolidays = us, holidays = holidays, ranges = ranges, workdays = workdays)
    }

    // ------------------------------------------------------------------------------------------------ settings

    /** NEVER writes healthAck (device-specific Alarm-check acknowledgements). */
    fun settingsJson(s: AppSettings): JObj = MiniJson.obj(
        "themeMode" to JLong(s.themeMode.toLong()),
        "upcomingLeadMin" to JLong(s.upcomingLeadMin.toLong()),
        "volumeKeys" to JLong(s.volumeKeys.toLong()),
        "ringMinutes" to JLong(s.ringMinutes.toLong()),
        "defaultSnoozeMin" to JLong(s.defaultSnoozeMin.toLong()),
        "defaultSnoozeMax" to JLong(s.defaultSnoozeMax.toLong()),
        "defaultVolume" to JLong(s.defaultVolume.toLong()),
        "defaultGradualSec" to JLong(s.defaultGradualSec.toLong()),
        "defaultSound" to JStr(s.defaultSound),
        "defaultVibrate" to JBool(s.defaultVibrate),
        "sortMode" to JLong(s.sortMode.toLong()),
    )

    /** Allowed "upcoming notification" lead times (coordinator R5b ruling, changed after R5a): any other value read
     *  from a file -> the nearest allowed one (ties -> the larger), with a warning. Keeps the skip-one-ring promise. */
    val LEAD_MIN: List<Int> = listOf(0, 10, 15, 30, 60)

    fun leadMin(v: Int, w: MutableList<String>): Int {
        if (v in LEAD_MIN) return v
        val best = LEAD_MIN.minWithOrNull(compareBy<Int>({ Math.abs(it - v) }, { -it }))!!
        w += "settings.upcomingLeadMin $v not allowed: $best"
        return best
    }

    /** healthAck is never read (always empty here; Restore keeps the phone's own). */
    fun settingsOf(o: JObj, w: MutableList<String>): AppSettings {
        val r = Fields(o.fields, "settings", w)
        var sound = r.str("defaultSound", S.defaultSound)
        if (sound.length > Rules.SOUND_MAX || sound.any { it.code < 0x20 } || Rules.hasLoneSurrogate(sound)) {
            w += "settings.defaultSound invalid: default tone"; sound = ""
        }
        return AppSettings(
            themeMode = r.int("themeMode", S.themeMode) { it in 0..2 },
            upcomingLeadMin = leadMin(r.int("upcomingLeadMin", S.upcomingLeadMin) { it in 0..1440 }, w),
            volumeKeys = r.int("volumeKeys", S.volumeKeys) { it in 0..2 },
            ringMinutes = r.int("ringMinutes", S.ringMinutes) { it in 1..60 },
            defaultSnoozeMin = r.int("defaultSnoozeMin", S.defaultSnoozeMin, Rules::snoozeMinOk),
            defaultSnoozeMax = r.int("defaultSnoozeMax", S.defaultSnoozeMax, Rules::snoozeMaxOk),
            defaultVolume = r.int("defaultVolume", S.defaultVolume, Rules::volumeOk),
            defaultGradualSec = r.int("defaultGradualSec", S.defaultGradualSec, Rules::gradualOk),
            defaultSound = sound,
            defaultVibrate = r.bool("defaultVibrate", S.defaultVibrate),
            sortMode = r.int("sortMode", S.sortMode) { it in 0..2 },
            healthAck = emptySet(),
        )
    }
}

/** Typed field access with warnings: missing / null -> default (silent); wrong type / out of range -> default + warning. */
internal class Fields(val o: Map<String, JsonValue>, val where: String, val w: MutableList<String>) {
    private fun bad(k: String) { w += "$where.$k invalid: default used" }

    fun int(k: String, def: Int, ok: (Int) -> Boolean): Int {
        val v = o[k] ?: return def
        if (v is JNull) return def
        val x = whole(v)
        if (x == null || x < Int.MIN_VALUE || x > Int.MAX_VALUE || !ok(x.toInt())) { bad(k); return def }
        return x.toInt()
    }

    /** R5a N1: an integral number written as a double (7.0, other tools / hand edits) counts as that integer. */
    private fun whole(v: JsonValue): Long? = when {
        v is JLong -> v.v
        v is JDouble && v.v.isFinite() && v.v == Math.floor(v.v) && Math.abs(v.v) <= 9.0e15 -> v.v.toLong()
        else -> null
    }

    /** Required: null when missing, null, wrong type or out of range. */
    fun reqInt(k: String, ok: (Int) -> Boolean): Int? {
        val x = o[k]?.let { whole(it) } ?: return null
        if (x < Int.MIN_VALUE || x > Int.MAX_VALUE || !ok(x.toInt())) return null
        return x.toInt()
    }

    /** Missing / null -> def; present but invalid -> null (caller drops). */
    fun strictInt(k: String, def: Int, ok: (Int) -> Boolean): Int? {
        val v = o[k] ?: return def
        if (v is JNull) return def
        return reqInt(k, ok)
    }

    fun long(k: String, def: Long, ok: (Long) -> Boolean): Long {
        val v = o[k] ?: return def
        if (v is JNull) return def
        val x = whole(v)
        if (x == null || !ok(x)) { bad(k); return def }
        return x
    }

    fun bool(k: String, def: Boolean): Boolean {
        val v = o[k] ?: return def
        if (v is JNull) return def
        if (v !is JBool) { bad(k); return def }
        return v.v
    }

    fun str(k: String, def: String): String {
        val v = o[k] ?: return def
        if (v is JNull) return def
        if (v !is JStr) { bad(k); return def }
        return v.v
    }
}
