package com.lulabs.wakelu.quickadd

/* Lane Q: one written time -> its possible 24-hour readings (the AM/PM rule, periods, 12 = noon/midnight). */

/** One reading: [shift] = +1 day (晚上12點 / midnight = 00:00 that ENDS the named day). */
internal data class Cand(val h: Int, val m: Int, val shift: Int = 0)

/** [kind] null = unambiguous (exactly one cand). */
internal class CandSet(val cands: List<Cand>, val kind: AskKind?)

internal object TimeRules {
    /** 24-hour hours a period word allows (for checking an explicit time against it). */
    fun inRange(p: Period, h: Int): Boolean = when (p) {
        Period.AM -> h in 0..12
        Period.EARLY -> h in 0..6
        Period.MIDNIGHT_EARLY -> h in 0..5 || h in 21..23
        Period.NOON -> h in 11..14
        Period.PM -> h in 12..23
        Period.EVENING -> h in 15..23
        Period.NIGHT -> h in 17..23 || h in 0..4
    }

    /** Readings of a dial hour 1..12 under period [p]; null = the period contradicts the hour. */
    private fun conv(p: Period, h: Int, m: Int): CandSet? = when (p) {
        Period.AM -> if (h == 12) CandSet(listOf(Cand(12, m), Cand(0, m)), AskKind.NOON_MIDNIGHT) else one(h, m)
        Period.EARLY -> if (h == 12) one(0, m) else one(h, m)
        Period.MIDNIGHT_EARLY -> when (h) {
            12 -> CandSet(listOf(Cand(0, m, 1)), null)
            in 1..5 -> one(h, m)
            in 9..11 -> one(h + 12, m)
            else -> null
        }
        Period.NOON -> when (h) { 12 -> one(12, m); 11 -> one(11, m); 1, 2 -> one(h + 12, m); else -> null }
        Period.PM -> if (h == 12) one(12, m) else one(h + 12, m)
        Period.EVENING -> if (h == 12) null else one(h + 12, m)
        Period.NIGHT -> when (h) {
            12 -> CandSet(listOf(Cand(0, m, 1)), null)
            in 5..11 -> one(h + 12, m)
            else -> CandSet(listOf(Cand(h, m, 1), Cand(h + 12, m)), AskKind.AM_PM)
        }
    }

    private fun one(h: Int, m: Int, shift: Int = 0) = CandSet(listOf(Cand(h, m, shift)), null)

    /**
     * Readings of [t] with period [p] (its own word, else the line's global one). Returns null + sets [conflictAt]
     * via the callback when the period contradicts the time ("下午 7am", "早上18:00").
     */
    fun cands(t: TimeTok, p: PeriodTok?, use24h: Boolean, conflict: (Int) -> Unit): CandSet? {
        val sh = t.shift
        if (t.marker != 0) {
            val h24 = if (t.marker == 1) t.h % 12 else t.h % 12 + 12
            if (p != null && !inRange(p.p, h24)) { conflict(p.start); return null }
            return one(h24, t.m, sh)
        }
        if (p != null && t.h in 1..12 && t.shift == 0 && !(t.exact && t.h == 12)) {
            val c = conv(p.p, t.h, t.m)
            if (c == null) conflict(p.start)
            return c
        }
        if (t.exact || use24h) {
            if (p != null && !inRange(p.p, t.h)) { conflict(p.start); return null }
            return one(t.h, t.m, sh)
        }
        // Bare dial hour 1..12 on a 12-hour phone: ask. Best guess first: AM for 4..11, PM for 1..3; 12 = noon first.
        return when (t.h) {
            12 -> CandSet(listOf(Cand(12, t.m), Cand(0, t.m)), AskKind.NOON_MIDNIGHT)
            in 4..11 -> CandSet(listOf(Cand(t.h, t.m), Cand(t.h + 12, t.m)), AskKind.AM_PM)
            in 1..3 -> CandSet(listOf(Cand(t.h + 12, t.m), Cand(t.h, t.m)), AskKind.AM_PM)
            else -> one(t.h, t.m, sh)
        }
    }
}
