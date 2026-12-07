package com.lulabs.wakelu.quickadd

import java.time.ZoneId

/*
 * Lane Q: the quick-add parser entry point. Pipeline: normalise -> RulesA (days off, series, relative) -> RulesB (dates,
 * days) -> RulesC (periods, times) -> bare-number probe -> Links (period->time, from/to) -> Labels -> Resolve.
 * Grammar, decisions and gaps: quickadd.md.
 */
internal object QuickAddParser {
    /** Production entry: [parseStrict] plus a last-resort guard so a parser bug can never crash the Alarm tab. The
     *  tests call [parseStrict] directly, so any exception still counts as a failure there. */
    fun parse(text: String, now: Long, zone: ZoneId, use24h: Boolean): Parse =
        try { parseStrict(text, now, zone, use24h) } catch (e: RuntimeException) { Parse.Fail(FailReason.NO_TIME, -1) }

    fun parseStrict(text: String, now: Long, zone: ZoneId, use24h: Boolean): Parse {
        if (text.isBlank()) return Parse.Fail(FailReason.EMPTY, -1)
        if (text.length > QuickAdd.MAX_LEN) return Parse.Fail(FailReason.TOO_LONG, QuickAdd.MAX_LEN)
        val sc = Scan(text)
        RulesA.run(sc)
        RulesB.run(sc)
        RulesC.run(sc)
        if (sc.times.isEmpty() && sc.rels.isEmpty()) bare(sc)
        Links.run(sc)
        val label = Labels.of(sc)
        return Resolve.run(sc, now, zone, use24h, label)
    }

    private val BARE = Regex("(?<![0-9a-z.:/])([0-9]{1,2})(?![0-9a-z:./])")

    /** "tomorrow 7", "早上 7", "7": a lone number is the hour ONLY when nothing else is left for a label (so "gym 7" or
     *  "room 5 weekdays" stay NO_TIME rather than silently becoming 7:00 / 5:00). */
    private fun bare(sc: Scan) {
        val hits = ArrayList<MatchResult>()
        sc.each(BARE) { m -> hits.add(m); false }
        if (hits.size != 1) return
        val m = hits[0]
        if (Labels.of(sc, m.range).isNotEmpty()) return
        sc.mark(m.range.first, m.range.last + 1)
        val h = m.groupValues[1].toInt()
        if (h > 23) { sc.failAt(FailReason.BAD_TIME, m.range.first); return }
        val lead0 = m.groupValues[1].length == 2 && m.groupValues[1][0] == '0'
        sc.times.add(TimeTok(m.range.first, m.range.last + 1, h, 0, exact = lead0 || h == 0 || h >= 13))
    }
}
