// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/ExternalDaysOff.kt (sha256 4080fe1b079bb0c7), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.daysoff.DayRange

/*
 * Wakelu 0.2 (lane D; R5a fixes by lane D2): days-off changes for External.apply. A range is identified by its exact
 * (start, end). Add: start <= end, years 2000..2100 ("bad:range"), at most Rules.RANGE_MAX_DAYS days
 * ("bad:range-too-long"), note <= 40 clean chars ("bad:note"), end not before today ("bad:past-date"), not already there
 * ("bad:range-exists"), from outside at most Backup.MAX_RANGES ranges in all ("limit:ranges", R5a N7).
 * Guard (changed after R5a, M5): EVERY add from a non-user source -> NEEDS_APPROVAL "guard:days-off", whatever alarms
 * exist now (days off also silence alarms the user switches on or makes later — new Mon–Fri alarms skip days off by default).
 * Remove: every range with that exact (start, end) goes ("unknown-range" when none); never guarded (rings more).
 * The Change carries the typed range ([Change.range], R5a M7) and the note "daysoff:add|remove:<start>:<end>:<enc. note>".
 */
internal object ExternalDaysOff {
    private fun rangeProblem(r: DayRange): String? {
        if (!Rules.yearOk(r.start) || !Rules.yearOk(r.end) || r.start.isAfter(r.end)) return "bad:range"
        return null
    }

    fun add(x: ExternalRun, r0: DayRange): ApplyResult {
        rangeProblem(r0)?.let { return x.rejectedPub(it) }
        if (x.spanDays(r0.start, r0.end) > Rules.RANGE_MAX_DAYS) return x.rejectedPub("bad:range-too-long")
        val note = Rules.cleanText(r0.note, Rules.NOTE_MAX) ?: return x.rejectedPub("bad:note")
        if (r0.end.isBefore(Check.today(x.now, x.zone))) return x.rejectedPub("bad:past-date")
        val cal = x.d.daysOff
        if (cal.ranges.any { it.start == r0.start && it.end == r0.end }) return x.rejectedPub("bad:range-exists")
        if (x.by != "user" && cal.ranges.size >= Backup.MAX_RANGES) return x.rejectedPub("limit:ranges")
        val r = DayRange(r0.start, r0.end, note)
        x.guardPub(x.by != "user", "guard:days-off", r)?.let { return it }
        return x.appliedPub(Op.SetDaysOff(cal.copy(ranges = cal.ranges + r), added = r), Changes.daysOffNote("add", r), r)
    }

    fun remove(x: ExternalRun, r0: DayRange): ApplyResult {
        rangeProblem(r0)?.let { return x.rejectedPub(it) }
        val cal = x.d.daysOff
        val hit = cal.ranges.filter { it.start == r0.start && it.end == r0.end }
        if (hit.isEmpty()) return x.rejectedPub("unknown-range")
        val left = cal.ranges.filter { !(it.start == r0.start && it.end == r0.end) }
        val r = hit.first()
        return x.appliedPub(Op.SetDaysOff(cal.copy(ranges = left), removed = r), Changes.daysOffNote("remove", r), r)
    }
}
