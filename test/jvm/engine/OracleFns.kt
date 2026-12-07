package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingKind

/** Oracle-side coverage counters (only the real oracle scan counts, never a lookahead). */
class OStats {
    var dayOffExclusions = 0L
    var skipRingPasses = 0L
    var mainOverSeriesTies = 0L
    // E3 (counted only during a phone-off scan)
    var offSkipRingPasses = 0L
    var offDayOffExclusions = 0L
    var offClockDropped = 0L
    // 0.2.0 lane EZ: values Oracle.hopTranslate changed at a hop / plain wall-clock fallbacks (not an occurrence)
    var hopSkips = 0L
    var hopSkipRings = 0L
    var hopArmed = 0L
    var hopStops = 0L
    var hopWallFallbacks = 0L
}

object Oracle {
    fun weekdayBit(epochDay: Long): Int = 1 shl Math.floorMod(epochDay + 3, 7L).toInt() // 1970-01-01 = Thursday

    /** Base crossing of [a] at UTC minute [u]: the occurrence instant, or 0 (none / ineligible). */
    fun crossing(a: OA, u: Long, tz: ZoneTable, consumed: Boolean): Long {
        if (!a.repeating && a.fixedOcc != 0L) return if (!consumed && u * M == a.fixedOcc) u * M else 0L // L0-E
        val loc = tz.localMin(u)
        val x = loc - Math.floorMod(loc - a.hm, 1440L)
        if (tz.maxBefore(u) >= x) return 0L
        val d = Math.floorDiv(x, 1440L)
        val ok = when {
            a.repeating -> (a.days and weekdayBit(d)) != 0
            a.date != null -> !consumed && d == a.date!!.toEpochDay()
            else -> !consumed && u * M > a.armedAt
        }
        return if (ok) u * M else 0L
    }

    fun paused(a: OA, o: Long, tz: ZoneTable): Boolean {
        val p = a.pause ?: return false
        return tz.localDay(o) < p.toEpochDay()
    }

    /** 0.2: occurrence [o] is on a day off (local date in the current zone) and the alarm skips days off. */
    /** Days off exclude occurrences of REPEATING alarms only: a one-off always rings the morning the user set (ruling after
     *  R5b M3). */
    fun dayOff(a: OA, o: Long, tz: ZoneTable): Boolean = a.repeating && a.skipDaysOff && tz.localDay(o) in a.offSet

    fun excluded(a: OA, o: Long, tz: ZoneTable): Boolean = (a.skip != 0L && o == a.skip) || paused(a, o, tz) || dayOff(a, o, tz)

    /** Series index of a ring of occurrence [o] at [t], or -1. */
    fun seriesIdx(a: OA, o: Long, t: Long): Int {
        if (a.serCount <= 0 || o == a.stop) return -1
        val d = t - o
        if (d <= 0 || d % a.step != 0L) return -1
        val i = d / a.step
        return if (i in 1..a.serCount) i.toInt() else -1
    }

    /** The ring of [a] at whole minute [t]: a new main first (0.2 tie rule), then series of known occurrences (earliest
     *  occurrence first) — neither when t is the skipped ring — then the snooze [sn], then the wake re-ring [wk]. */
    fun minuteRing(
        a: OA, t: Long, tz: ZoneTable, live: Boolean, occs: List<Long>, newOcc: Long,
        sn: Long = a.snoozeAt, wk: Long = a.wakeRing, cnt: OStats? = null,
    ): ORing? {
        if (!live) return null
        var base: ORing? = null
        if (newOcc != 0L) {
            if (!excluded(a, newOcc, tz)) base = ORing(a.id, t, newOcc, 0, RingKind.MAIN)
            else if (cnt != null && dayOff(a, newOcc, tz)) cnt.dayOffExclusions++
        }
        for (o in occs) {
            if (excluded(a, o, tz)) continue
            val i = seriesIdx(a, o, t)
            if (i > 0) {
                if (base == null) base = ORing(a.id, t, o, i, RingKind.SERIES) else if (cnt != null) cnt.mainOverSeriesTies++
                break
            }
        }
        if (base != null) {
            if (t != a.skipRing) return base
            if (cnt != null) cnt.skipRingPasses++
        }
        if (sn == t) return ORing(a.id, t, a.snoozeOcc, -1, RingKind.SNOOZE)
        if (wk == t) return ORing(a.id, t, a.wakeOcc, -2, RingKind.WAKE_CHECK)
        return null
    }

    /** The earlier of a pending snooze [sn] / wake re-ring [wk] strictly before [t] (snooze first on a tie). */
    private fun subRing(a: OA, sn: Long, wk: Long, t: Long): ORing? {
        val s = sn != 0L && sn < t
        val w = wk != 0L && wk < t
        if (s && (!w || sn <= wk)) return ORing(a.id, sn, a.snoozeOcc, -1, RingKind.SNOOZE)
        if (w) return ORing(a.id, wk, a.wakeOcc, -2, RingKind.WAKE_CHECK)
        return null
    }

    /** Side-effect-free forward minute scan: the next ring of [a] strictly after [from], up to [until].
     *  [base] = only MAIN/SERIES rings (the HOURLY skip target ignores a pending snooze / wake re-ring). */
    fun lookahead(a: OA, from: Long, tz: ZoneTable, live: Boolean, until: Long, base: Boolean = false): ORing? {
        if (!live) return null
        val occs = ArrayList(a.occs)
        var consumed = a.consumed
        val sn = if (!base && a.snoozeAt > from) a.snoozeAt else 0L
        val wk = if (!base && a.wakeRing > from) a.wakeRing else 0L
        var u = Math.floorDiv(from, M) + 1
        while (u * M <= until) {
            val t = u * M
            subRing(a, sn, wk, t)?.let { return it }
            val no = crossing(a, u, tz, consumed)
            val r = minuteRing(a, t, tz, true, occs, no, sn, wk)
            if (r != null) return r
            if (no != 0L) {
                occs.add(no)
                if (!a.repeating) consumed = true
            }
            u++
        }
        return subRing(a, sn, wk, until + 1)
    }

    /** Next base occurrence strictly after [from] that is not paused and (0.2) not on a day off (skip target), or 0. */
    fun nextBase(a: OA, from: Long, tz: ZoneTable, until: Long): Long {
        var consumed = a.consumed
        var u = Math.floorDiv(from, M) + 1
        while (u * M <= until) {
            val o = crossing(a, u, tz, consumed)
            if (o != 0L) {
                if (!paused(a, o, tz) && !dayOff(a, o, tz)) return o
                if (!a.repeating) consumed = true
            }
            u++
        }
        return 0L
    }

    /** 0.2 "Skips <day> · day off" note of a live alarm: the first base occurrence after [now] and before both its next
     *  MAIN/SERIES ring (a pending snooze / check re-ring doesn't hide it: R5b N7) and [until] that rings only not
     *  because of the day off (not the skipped occurrence, not paused); 0 = none (always for a one-off). */
    fun dayOffNote(a: OA, now: Long, tz: ZoneTable, until: Long): Long {
        if (!a.skipDaysOff || !a.repeating) return 0L
        val lim = minOf(lookahead(a, now, tz, true, until, base = true)?.at ?: Long.MAX_VALUE, until)
        var consumed = a.consumed
        var u = Math.floorDiv(now, M) + 1
        while (u * M < lim) {
            val o = crossing(a, u, tz, consumed)
            if (o != 0L) {
                if (dayOff(a, o, tz) && o != a.skip && !paused(a, o, tz)) return o
                if (!a.repeating) consumed = true
            }
            u++
        }
        return 0L
    }

    /** Repeating: occurrences at or before [now] (first-reach instants) whose series could still ring after [now]. */
    fun pastOccurrences(a: OA, now: Long, tz: ZoneTable): ArrayList<Long> {
        val out = ArrayList<Long>()
        val today = tz.localDay(now)
        for (d in today - 2..today) {
            if ((a.days and weekdayBit(d)) == 0) continue
            val o = tz.firstReach(d * 1440 + a.hm)
            if (o <= now && o + a.span > now) out.add(o)
        }
        return out
    }

    /** One-off base occurrence in [tz]: its date's first reach, or the first hh:mm first-reach after armedAt. */
    fun oneOffOcc(a: OA, tz: ZoneTable): Long {
        val dt = a.date
        if (dt != null) return tz.firstReach(dt.toEpochDay() * 1440 + a.hm)
        val d0 = tz.localDay(a.armedAt)
        var best = Long.MAX_VALUE
        for (d in d0 - 1..d0 + 3) {
            val o = tz.firstReach(d * 1440 + a.hm)
            if (o > a.armedAt && o < best) best = o
        }
        return best
    }

    /** Recompute what the oracle knows about past occurrences after an arming or a zone change at [now]. */
    fun resetOccs(a: OA, now: Long, tz: ZoneTable) {
        if (a.repeating) {
            a.occs = pastOccurrences(a, now, tz)
            a.consumed = false
            return
        }
        val o = oneOffOcc(a, tz)
        a.occs = ArrayList()
        if (o <= now) {
            a.consumed = true
            if (o + a.span > now) a.occs.add(o)
        } else {
            a.consumed = false
        }
    }

    /** create / enable / timing edit at [now] (0.2: the wake-up check and its counters are reset too). */
    fun arm(a: OA, now: Long, tz: ZoneTable) {
        a.armedAt = now
        a.snoozeAt = 0L; a.snoozeOcc = 0L; a.snoozeCount = 0; a.stop = 0L
        a.clearWake(); a.wakeOcc = 0L; a.wakeCount = 0
        a.pinned = false; a.fixedOcc = 0L
        resetOccs(a, now, tz)
    }

    /** 0.2.0 lane EZ, modelled from the coordinator's rule (a zone change is a wall-clock jump; see
     *  engine-zone.md) with the oracle's own tables only (no Engine / Sched / java.time): the wall clock of instant [x]
     *  in [a] (ms; [hw]: in the repeated hour of a fall-back overlap of [a], the end of its first pass — the high-water
     *  wall clock), as the instant of [b] showing it: the first reach of that minute in [b] (= the earlier offset in an
     *  overlap). In a spring-forward gap of [b] (no instant shows it) — F9 SHOULD-2 (review R5-delta3), before F9
     *  "shifted later by the gap": plain -> the transition instant (the first reach, as the occurrence tables do); [hw]
     *  (a watermark / a repeating or dated alarm's armedAt) -> 1 ms before it (the gap ring stays due). Both maps are
     *  non-decreasing in the wall clock. */
    fun hopWall(x: Long, a: ZoneTable, b: ZoneTable, hw: Boolean): Long =
        mapWall(wallMs(x, a, hw), b) { t -> if (hw) t - 1 else t }

    /** F9 SHOULD-1 / SHOULD-2: the armedAt of an unpinned DATELESS one-off [o] after a hop from [a] to [b], in BOTH
     *  directions (no min): its high-water wall clock w in [a] at [x] as the instant of [b] showing it; in a gap of [b]:
     *  1 ms before the transition when the alarm's h:mm is after w's time of day, else the transition instant. Its
     *  occurrence stays "the first h:mm after the wall clock it was armed at". */
    fun hopArm(o: OA, x: Long, a: ZoneTable, b: ZoneTable): Long {
        val w = wallMs(x, a, true)
        val mod = Math.floorMod(Math.floorDiv(w, M), 1440L)
        return mapWall(w, b) { t -> if (o.hm > mod) t - 1 else t }
    }

    /** The wall clock of [x] in [a] as local ms (local minute * M + the ms inside it); [hw]: in the repeated hour of a
     *  fall-back overlap of [a] (the max local minute before is >= this one) the end of the first pass. */
    private fun wallMs(x: Long, a: ZoneTable, hw: Boolean): Long {
        val u = Math.floorDiv(x, M)
        val lm = a.localMin(u)
        val plain = lm * M + (x - u * M)
        val mb = a.maxBefore(u)
        return if (hw && mb >= lm) maxOf(plain, mb * M + (M - 1)) else plain
    }

    /** Local wall time [w] (local ms) as the first instant of [b] showing it; a minute no instant of [b] shows (a gap)
     *  -> [inGap] of the transition instant (its first reach). */
    private inline fun mapWall(w: Long, b: ZoneTable, inGap: (Long) -> Long): Long {
        val wm = Math.floorDiv(w, M)
        val t = b.firstReach(wm)
        return if (b.localMin(t / M) == wm) t + (w - wm * M) else inGap(t)
    }

    /** 0.2.0 lane EZ: what a hop from [a] to [b] does to [o] (call it for a repeating alarm or a one-off that is not
     *  pinned; never for a Test alarm — the app keeps those absolute): armedAt -> min(armedAt, hopWall hw) (F9
     *  SHOULD-1: an unpinned dateless one-off -> [hopArm], both directions); skip ->
     *  the same local date's first reach in [b] (one-off: its occurrence in [b] with the new armedAt); skipRing -> its
     *  owner's twin + the same offset; stop (repeating) -> the same date's first reach; a skip / skipRing that is no
     *  occurrence / ring of [o] -> plain wall clock (counted), a stop that is no occurrence -> unchanged. SPENT (every
     *  ring it covers <= [now]) with its translation still ahead (backward hop) -> kept: it already took effect, the
     *  wall-clock repeat rings ("when in doubt, the alarm rings"). F9 MUST-1 (a pending snooze / check keeps the
     *  engine's watermark at a hop) has nothing to mirror here: the oracle has no watermark, and its sim re-bases the
     *  occurrences at the hop instant (resetOccs) while a pending snooze / check stays absolute, as in the engine sim. */
    fun hopTranslate(o: OA, a: ZoneTable, b: ZoneTable, now: Long, cnt: OStats) {
        val oldOcc = if (o.repeating) 0L else oneOffOcc(o, a)
        if (o.armedAt > 0L) {
            val w = if (!o.repeating && o.date == null) hopArm(o, o.armedAt, a, b)
            else minOf(o.armedAt, hopWall(o.armedAt, a, b, true))
            if (w != o.armedAt) { o.armedAt = w; cnt.hopArmed++ }
        }
        val newOcc = if (o.repeating) 0L else oneOffOcc(o, b)
        fun twin(x: Long): Long? {
            if (!o.repeating) return if (x == oldOcc && oldOcc != Long.MAX_VALUE) newOcc else null
            val d = a.localDay(x)
            if ((o.days and weekdayBit(d)) == 0 || a.firstReach(d * 1440 + o.hm) != x) return null
            return b.firstReach(d * 1440 + o.hm)
        }
        fun owns(occ: Long, r: Long): Boolean {
            if (r == occ) return true
            val k = r - occ
            return o.serCount > 0 && k > 0 && k % o.step == 0L && k / o.step <= o.serCount
        }
        fun owner(r: Long): Long? {
            if (!o.repeating) return if (oldOcc != Long.MAX_VALUE && owns(oldOcc, r)) oldOcc else null
            val day = a.localDay(r)
            for (k in 0L..2L) {
                val d = day - k
                if ((o.days and weekdayBit(d)) == 0) continue
                val occ = a.firstReach(d * 1440 + o.hm)
                if (owns(occ, r)) return occ
            }
            return null
        }
        fun spent(x: Long, x2: Long, len: Long) = x + len <= now && x2 + len > now
        if (o.skip != 0L) {
            val t = twin(o.skip) ?: hopWall(o.skip, a, b, false).also { cnt.hopWallFallbacks++ }
            val n = if (spent(o.skip, t, o.span)) o.skip else t
            if (n != o.skip) { o.skip = n; cnt.hopSkips++ }
        }
        if (o.skipRing != 0L) {
            val occ = owner(o.skipRing)
            val t = if (occ == null) null else twin(occ)
            val x = if (occ != null && t != null) t + (o.skipRing - occ) else hopWall(o.skipRing, a, b, false).also { cnt.hopWallFallbacks++ }
            val n = if (spent(o.skipRing, x, 0L)) o.skipRing else x
            if (n != o.skipRing) { o.skipRing = n; cnt.hopSkipRings++ }
        }
        if (o.stop != 0L && o.repeating) {
            val t = twin(o.stop)
            val n = if (t == null || spent(o.stop, t, o.span)) o.stop else t
            if (n != o.stop) { o.stop = n; cnt.hopStops++ }
        }
    }
}
