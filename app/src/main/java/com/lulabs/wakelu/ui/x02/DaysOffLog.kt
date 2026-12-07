package com.lulabs.wakelu.ui.x02

import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import java.time.LocalDate

/*
 * HyperOS N-R2 (0.2.0 fix lane F): what one Days-off edit changed, for Settings › Recent changes. PURE (java.time + the
 * backup/daysoff types only; App2Test group "days-off-log").
 * Range edits already carry their range (note "daysoff:add|remove:<start>:<end>:<enc. note>", Changes.daysOffNote, and/or
 * the typed Change.range). Calendar edits used to log one bare "daysoff:calendar" note, so every holiday / switch /
 * work-day edit read "Changed days off". Each calendar edit now logs a detail note in the same family:
 *   daysoff:calendar:us:on | daysoff:calendar:us:off               the US holidays switch
 *   daysoff:calendar:hol-on:<key> | daysoff:calendar:hol-off:<key> one holiday ticked / unticked (Holidays keys)
 *   daysoff:calendar:work-add:<yyyy-mm-dd> | ...:work-remove:<…>    a "Work this day anyway" date added / removed
 * More than [MAX_DETAILS] calendar differences in one save (the Days off screen saves per tap, so only an unusual caller)
 * — or a holiday key that isn't a plain token — log the bare "daysoff:calendar" exactly as before. Every detail note
 * starts with "daysoff:calendar", so Changes.daysOffOf / Undo treat them exactly like the bare note (not a range → not
 * undoable). Old logs (bare note) keep showing the generic "Changed days off". Display only: nothing reads these notes to
 * decide what rings.
 */
object DaysOffLog {
    const val CAL = "daysoff:calendar"
    const val MAX_DETAILS = 4
    private val KEY = Regex("[A-Za-z0-9._-]{1,64}")

    sealed class Detail {
        /** A vacation / other days-off range added ([add]) or removed. */
        data class Range(val add: Boolean, val range: DayRange) : Detail()
        /** The US holidays switch turned on / off. */
        data class UsHolidays(val on: Boolean) : Detail()
        /** One built-in holiday ticked ([on]) or unticked in the checklist. */
        data class Holiday(val key: String, val on: Boolean) : Detail()
        /** A "Work this day anyway" date added ([add]) or removed. */
        data class Workday(val date: LocalDate, val add: Boolean) : Detail()
    }

    /** The detail notes of one calendar save [o] → [n] (switch, holiday checklist, work days; NOT ranges — those keep
     *  Changes.daysOffNote). Empty when none of those changed. One note = one Recent-changes entry. */
    fun calendarNotes(o: DaysOffCalendar, n: DaysOffCalendar): List<String> {
        val out = ArrayList<String>()
        if (o.usHolidays != n.usHolidays) out.add("$CAL:us:" + if (n.usHolidays) "on" else "off")
        val on = (n.holidays - o.holidays).sorted()
        val off = (o.holidays - n.holidays).sorted()
        for (k in on) out.add("$CAL:hol-on:$k")
        for (k in off) out.add("$CAL:hol-off:$k")
        for (d in (n.workdays - o.workdays).sorted()) out.add("$CAL:work-add:$d")
        for (d in (o.workdays - n.workdays).sorted()) out.add("$CAL:work-remove:$d")
        if (out.size > MAX_DETAILS || (on + off).any { !KEY.matches(it) }) return listOf(CAL)
        return out
    }

    /** What a DAYS_OFF log entry changed, or null = unknown / bare "daysoff:calendar" (show the generic line). */
    fun detail(c: Change): Detail? {
        if (c.action != ChangeAction.DAYS_OFF) return null
        val r = try { Changes.daysOffOf(c) } catch (e: Exception) { null }
        if (r != null) return Detail.Range(r.first == "add", r.second)
        return detail(c.note)
    }

    /** The calendar detail of a note (first "daysoff:calendar:…" token), null for anything else. */
    fun detail(note: String): Detail? {
        val tok = note.split(' ').firstOrNull { it.startsWith("$CAL:") } ?: return null
        val p = tok.split(':', limit = 4)
        if (p.size != 4 || p[3].isEmpty()) return null
        val v = p[3]
        return when (p[2]) {
            "us" -> when (v) { "on" -> Detail.UsHolidays(true); "off" -> Detail.UsHolidays(false); else -> null }
            "hol-on" -> if (KEY.matches(v)) Detail.Holiday(v, true) else null
            "hol-off" -> if (KEY.matches(v)) Detail.Holiday(v, false) else null
            "work-add" -> date(v)?.let { Detail.Workday(it, true) }
            "work-remove" -> date(v)?.let { Detail.Workday(it, false) }
            else -> null
        }
    }

    private fun date(s: String): LocalDate? =
        if (s.length != 10) null else try { LocalDate.parse(s) } catch (e: Exception) { null }
}
