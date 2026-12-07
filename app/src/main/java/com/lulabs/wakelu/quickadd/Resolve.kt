package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.engine.Series
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* Lane Q: assemble the tokens into Ok / Ask / Fail. */
internal object Resolve {
    private fun conflictAt(i: Int) = Parse.Fail(FailReason.CONFLICT, i)

    fun run(sc: Scan, now: Long, zone: ZoneId, use24h: Boolean, label: String): Parse {
        sc.fail?.let { return it }
        val offs = sc.daysOff.sortedBy { it.first }
        val skip = offs.firstOrNull()?.second
        offs.firstOrNull { it.second != skip }?.let { return conflictAt(it.first) }
        val ser = sc.series.sortedBy { it.start }
        if (ser.size > 1) return conflictAt(ser[1].start)
        val series = ser.firstOrNull()
        val rels = sc.rels.sortedBy { it.start }
        if (rels.size > 1) return conflictAt(rels[1].start)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        val rel = rels.firstOrNull()
        if (rel != null) {
            val other = (sc.times.map { it.start } + sc.dates.map { it.start } + sc.periods.map { it.start } +
                (if (series?.hourly == true) listOf(series.start) else emptyList())).minOrNull()
            if (other != null) return conflictAt(maxOf(other, rel.start))
            var t = now + rel.minutes * 60_000L
            val r = Math.floorMod(t, 60_000L)
            if (r != 0L) t += 60_000L - r
            val ldt = Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime()
            val ser2 = series?.let { Series(it.intervalMin, it.count, Series.REPEAT) }
            return Parse.Ok(Draft(ldt.hour, ldt.minute, 0, ldt.toLocalDate(), label.ifEmpty { rel.napLabel }, ser2, rel.minutes, skip))
        }

        val plan = DayRules.plan(sc, today)
        if (plan is Parse.Fail) return plan
        plan as DayPlan

        val glob = sc.periods.filter { !it.attached }.sortedBy { it.start }
        glob.firstOrNull { it.p != glob[0].p }?.let { return conflictAt(it.start) }
        var gp = glob.firstOrNull()
        val times = ArrayList(sc.times.sortedBy { it.start })
        if (times.isEmpty() && gp != null && gp.p == Period.NOON) {
            times.add(TimeTok(gp.start, gp.end, 12, 0, exact = true))
            gp = null
        }
        if (times.isEmpty()) return Parse.Fail(FailReason.NO_TIME, -1)
        val hourly = series?.hourly == true
        var startT: TimeTok
        var endT: TimeTok? = null
        if (!hourly) {
            if (times.size > 1) return conflictAt(times[1].leadStart)
            startT = times[0]
        } else {
            if (times.size > 2) return conflictAt(times[2].start)
            val s1 = times.filter { it.role == 1 }
            val e1 = times.filter { it.role == 2 }
            if (s1.size > 1) return conflictAt(s1[1].start)
            if (e1.size > 1) return conflictAt(e1[1].start)
            val free = times.filter { it.role == 0 }.toMutableList()
            startT = s1.firstOrNull() ?: free.removeFirstOrNull() ?: return Parse.Fail(FailReason.NO_TIME, -1)
            endT = e1.firstOrNull() ?: free.removeFirstOrNull()
        }
        var cf = -1
        val sc1 = TimeRules.cands(startT, startT.period ?: gp, use24h) { cf = it } ?: return conflictAt(cf)
        val sc2 = endT?.let { e -> TimeRules.cands(e, e.period ?: gp, use24h) { cf = it } ?: return conflictAt(cf) }
        val kinds = listOfNotNull(sc1.kind, sc2?.kind)
        val kind = if (kinds.isEmpty()) null else if (kinds.all { it == AskKind.NOON_MIDNIGHT }) AskKind.NOON_MIDNIGHT else AskKind.AM_PM

        class Out(val d: Draft, val past: Boolean, val fixed: Draft?)
        val outs = ArrayList<Out>()
        for (a in sc1.cands) for (b in (sc2?.cands ?: listOf<Cand?>(null))) {
            val s: Series? = when {
                series == null -> null
                !series.hourly -> Series(series.intervalMin, series.count, Series.REPEAT)
                else -> {
                    val span = if (b == null) 720 else Math.floorMod(b.h * 60 + b.m - (a.h * 60 + a.m), 1440)
                    val count = span / series.intervalMin
                    if (count < 1 || count * series.intervalMin >= 1440) null else Series(series.intervalMin, count, Series.HOURLY)
                }
            }
            if (series != null && s == null) continue
            var days = plan.mask
            var date: LocalDate? = null
            if (days != 0) {
                if (a.shift > 0) days = DayRules.rotate(days)
            } else if (plan.date != null) {
                date = plan.date.plusDays(a.shift.toLong())
            } else if (plan.wdOnce != 0) {
                date = DayRules.nextWeekday(plan.wdOnce, a.h, a.m, a.shift, now, today, zone)
            }
            val d = Draft(a.h, a.m, days, date, label, s, 0, skip)
            val explicit = plan.date != null
            val past = explicit && DayRules.instant(date!!, a.h, a.m, zone) <= now
            val fixed = if (past) d.copy(date = DayRules.pastFix(date!!, a.h, a.m, now, today, zone)) else null
            outs.add(Out(d, past, fixed))
        }
        if (outs.isEmpty()) return Parse.Fail(FailReason.BAD_REPEAT, series?.start ?: -1)
        if (outs.size == 1) {
            val o = outs[0]
            return if (o.past) Parse.Ask(AskKind.PAST, listOf(o.fixed!!)) else Parse.Ok(o.d)
        }
        val choices = (outs.filter { !it.past }.map { it.d } + outs.filter { it.past }.map { it.fixed!! }).distinct()
        if (choices.size == 1) return if (outs.any { it.past }) Parse.Ask(AskKind.PAST, choices) else Parse.Ok(choices[0])
        return Parse.Ask(kind ?: AskKind.AM_PM, choices)
    }
}
