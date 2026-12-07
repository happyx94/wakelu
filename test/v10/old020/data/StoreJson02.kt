// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/data/StoreJson02.kt (sha256 ccf550b6ef760d8a), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.data

import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar
import com.lulabs.wakelu.v10.old020.daysoff.Holidays
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.AlarmState
import com.lulabs.wakelu.v10.old020.engine.Series
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/*
 * 0.2 (lane A, Phase B prep): the store fields added in 0.2, kept out of StoreJson.kt so the 0.1.1 → 0.2 merge of that
 * file stays a few lines. Store schema 2 (StoreJson.SCHEMA):
 *   alarm  + skipDaysOff, skipRing (skipRingAt), wakeMin (wakeCheckMin), sunriseMin, uuid, createdBy, updatedBy,
 *            updatedAt; series + style (0 REPEAT / 1 HOURLY)
 *   group  + uuid
 *   state  + wakePrompt (wakePromptAt), wakeRing (wakeRingAt), wakeOcc (wakeOccurrence), wakeCount
 *   top    + daysOff {usHolidays, holidays[], ranges[{start,end,note}], workdays[]}
 * A schema-1 (0.1) file decodes with the model defaults; Store then runs StoreMigration.upgrade(from01 = true) once and
 * persists the result. Every 0.2 field decodes leniently: a bad value takes its default (= the alarm rings), never an
 * exception that would lose the whole store. 0.1.x apps reading a schema-2 file ignore the new keys (only "v" present
 * is checked there).
 */
internal object StoreJson02 {
    private val WAKE = setOf(0, 3, 5, 10)
    private val SUNRISE = setOf(0, 5, 10, 15, 20, 30)

    fun putAlarm(o: JSONObject, a: Alarm) {
        o.put("skipDaysOff", a.skipDaysOff); o.put("skipRing", a.skipRingAt); o.put("wakeMin", a.wakeCheckMin)
        o.put("sunriseMin", a.sunriseMin); o.put("uuid", a.uuid); o.put("createdBy", a.createdBy)
        o.put("updatedBy", a.updatedBy); o.put("updatedAt", a.updatedAt)
    }

    /** [a] (decoded with 0.1 fields) + the 0.2 fields of [o]. */
    fun alarmOf(o: JSONObject, a: Alarm): Alarm = a.copy(
        skipDaysOff = o.optBoolean("skipDaysOff", false),
        skipRingAt = o.optLong("skipRing", 0L).coerceAtLeast(0L),
        wakeCheckMin = o.optInt("wakeMin", 0).takeIf { it in WAKE } ?: 0,
        sunriseMin = o.optInt("sunriseMin", 0).takeIf { it in SUNRISE } ?: 0,
        uuid = o.optString("uuid", ""),
        createdBy = o.optString("createdBy", "user").ifEmpty { "user" },
        updatedBy = o.optString("updatedBy", "user").ifEmpty { "user" },
        updatedAt = o.optLong("updatedAt", 0L),
    )

    fun series(s: Series): JSONObject = JSONObject().put("interval", s.intervalMin).put("count", s.count).put("style", s.style)

    fun seriesOf(o: JSONObject): Series {
        val style = o.optInt("style", Series.REPEAT).takeIf { it == Series.REPEAT || it == Series.HOURLY } ?: Series.REPEAT
        return Series(o.getInt("interval"), o.getInt("count"), style)
    }

    fun putState(o: JSONObject, s: AlarmState) {
        o.put("wakePrompt", s.wakePromptAt); o.put("wakeRing", s.wakeRingAt); o.put("wakeOcc", s.wakeOccurrence)
        o.put("wakeCount", s.wakeCount)
    }

    fun stateOf(o: JSONObject, s: AlarmState): AlarmState = s.copy(
        wakePromptAt = o.optLong("wakePrompt", 0L), wakeRingAt = o.optLong("wakeRing", 0L),
        wakeOccurrence = o.optLong("wakeOcc", 0L), wakeCount = o.optInt("wakeCount", 0).coerceAtLeast(0),
    )

    fun daysOff(c: DaysOffCalendar): JSONObject = JSONObject().apply {
        put("usHolidays", c.usHolidays)
        put("holidays", JSONArray().also { arr -> c.holidays.sorted().forEach { arr.put(it) } })
        put("ranges", JSONArray().also { arr ->
            c.ranges.forEach { arr.put(JSONObject().put("start", it.start.toString()).put("end", it.end.toString()).put("note", it.note)) }
        })
        put("workdays", JSONArray().also { arr -> c.workdays.sorted().forEach { arr.put(it.toString()) } })
    }

    /** Lenient: a broken entry is dropped (that day is NOT off = alarms ring); a broken section = empty calendar. */
    fun daysOffOf(o: JSONObject?): DaysOffCalendar {
        if (o == null) return DaysOffCalendar()
        return try {
            val hol = o.optJSONArray("holidays")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it, null) }.toSet() }
            val ranges = ArrayList<DayRange>()
            o.optJSONArray("ranges")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val s = date(r.optString("start", "")) ?: continue
                    val e = date(r.optString("end", "")) ?: continue
                    ranges += DayRange(s, e, r.optString("note", ""))
                }
            }
            val work = o.optJSONArray("workdays")?.let { arr -> (0 until arr.length()).mapNotNull { date(arr.optString(it, "")) }.toSet() }
            DaysOffCalendar(
                usHolidays = o.optBoolean("usHolidays", false),
                holidays = hol ?: Holidays.DEFAULT_ON,
                ranges = ranges,
                workdays = work ?: emptySet(),
            )
        } catch (t: Throwable) {
            DaysOffCalendar()
        }
    }

    private fun date(s: String): LocalDate? = if (s.isEmpty()) null else try { LocalDate.parse(s) } catch (t: Throwable) { null }
}
