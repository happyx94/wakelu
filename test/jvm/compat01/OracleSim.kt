package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome

/* Oracle-driven simulation: scans every UTC minute of the scenario (plus snooze instants and action instants). */
class OracleSim(private val sc: Scenario, private val tables: Map<java.time.ZoneId, ZoneTable>) {
    private val alarms: List<OA> = sc.alarms.sortedBy { it.id }.map { s ->
        OA(s.id).apply {
            hour = s.hour; minute = s.minute; days = s.days; date = s.date; enabled = s.enabled; groupId = s.groupId
            serInt = s.series?.intervalMin ?: 0; serCount = s.series?.count ?: 0
            snoozeMin = s.snoozeMin; snoozeMax = s.snoozeMax
        }
    }
    private val byIndex: List<OA> = sc.alarms.map { s -> alarms.first { it.id == s.id } }
    private val groupOn = HashMap<Long, Boolean>().apply { sc.groupIds.forEach { put(it, true) } }
    private var tz: ZoneTable = tables.getValue(sc.zone0)
    val log = ArrayList<String>()
    var minutes = 0L

    private fun live(a: OA) = a.enabled && (a.groupId == 0L || groupOn[a.groupId] != false)

    fun run(): List<String> {
        for (a in alarms) Oracle.arm(a, sc.start, tz)
        var cursor = sc.start
        var ai = 0
        while (true) {
            val nextMin = (Math.floorDiv(cursor, M) + 1) * M
            var nextSn = Long.MAX_VALUE
            for (a in alarms) if (a.snoozeAt > cursor && a.snoozeAt < nextSn) nextSn = a.snoozeAt
            val nextAct = if (ai < sc.acts.size) sc.acts[ai].at else Long.MAX_VALUE
            val t = minOf(nextMin, nextSn, nextAct)
            if (t > sc.end) break
            if (t == nextMin) minuteStep(t) else if (t == nextSn) snoozeStep(t)
            while (ai < sc.acts.size && sc.acts[ai].at == t) apply(sc.acts[ai++])
            cursor = t
        }
        return log
    }

    private fun minuteStep(t: Long) {
        minutes++
        val u = t / M
        for (a in alarms) {
            val no = Oracle.crossing(a, u, tz, a.consumed)
            val r = Oracle.minuteRing(a, t, tz, live(a), a.occs, no)
            if (no != 0L) {
                a.occs.add(no)
                if (!a.repeating) a.consumed = true
            }
            if (a.occs.isNotEmpty()) a.occs.removeAll { it + a.span <= t && it != no }
            if (r != null) fire(a, r)
        }
    }

    private fun snoozeStep(t: Long) {
        for (a in alarms) if (a.snoozeAt == t && live(a)) fire(a, ORing(a.id, t, a.snoozeOcc, -1, RingKind.SNOOZE))
    }

    private fun fire(a: OA, r: ORing) {
        log += r.toString()
        val po = a.snoozeOcc; val pc = a.snoozeCount // F12: restored when a MISSED [r] keeps the snooze
        if (r.occ != a.snoozeOcc) { a.snoozeOcc = r.occ; a.snoozeCount = 0 }
        val sn = a.snoozeAt
        a.snoozeAt = 0L
        if (!a.repeating) a.pinned = true
        val (out, delay) = Gen.outcome(sc.seed, a.id, r.at, r.index)
        val now = r.at + delay
        when (out) {
            RingOutcome.SNOOZE -> if (a.snoozeMin > 0 && (a.snoozeMax < 0 || a.snoozeCount < a.snoozeMax)) {
                a.snoozeAt = now + a.snoozeMin * M
                a.snoozeCount++
            }
            RingOutcome.DISMISS_STOP_SERIES -> a.stop = r.occ
            // 0.2.0 fix lane F10 SHOULD-1 (review R5-delta4; the 0.2 engine rule, not 0.1.1): a MISSED ring never rang,
            // so a snooze pending at a LATER instant is not consumed by it (one at r.at itself is); fix lane F12 item 2:
            // nor does it re-pin the kept snooze's occurrence / count (no fresh wake-up began)
            RingOutcome.MISSED -> if (sn > r.at) {
                a.snoozeAt = sn
                if (po != 0L) { a.snoozeOcc = po; a.snoozeCount = pc }
            }
            else -> {}
        }
        if (!a.repeating && a.enabled && Oracle.lookahead(a, r.at, tz, true, r.at + 2 * DAY) == null) a.enabled = false
    }

    private fun apply(x: Act) {
        val now = x.at
        val a = byIndex[x.alarm]
        when (x.type) {
            ActType.TOGGLE -> if (a.enabled) {
                a.enabled = false; a.snoozeAt = 0L; a.skip = 0L
            } else {
                if (a.skip != 0L && a.skip + a.span <= now) a.skip = 0L
                a.enabled = true
                Oracle.arm(a, now, tz)
            }
            ActType.EDIT_TIME -> retime(a, now) { a.hour = x.h; a.minute = x.m }
            ActType.EDIT_KIND -> retime(a, now) { a.days = x.days; a.date = x.date }
            ActType.EDIT_SERIES -> retime(a, now) { a.serInt = x.series?.intervalMin ?: 0; a.serCount = x.series?.count ?: 0 }
            ActType.EDIT_OTHER -> { a.snoozeMin = x.snoozeMin; a.snoozeMax = x.snoozeMax; a.groupId = x.groupId }
            ActType.SKIP -> if (live(a) && !(a.skip != 0L && a.skip + a.span > now)) {
                val o = Oracle.nextBase(a, now, tz, now + 30 * DAY)
                if (o != 0L) a.skip = o
            }
            ActType.CANCEL_SKIP -> a.skip = 0L
            ActType.PAUSE -> a.pause = x.pause
            ActType.GROUP -> groupOn[x.groupId] = groupOn[x.groupId] == false
            ActType.DISMISS_UP -> dismissUpcoming(a, now)
            ActType.HOP -> {
                tz = tables.getValue(Gen.other(tz.zone))
                for (b in alarms) if (b.repeating || !b.pinned) Oracle.resetOccs(b, now, tz)
            }
        }
    }

    /** A definition edit: if any timing field really changed, the alarm is re-armed and its skip cleared. */
    private inline fun retime(a: OA, now: Long, change: () -> Unit) {
        val before = listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCount)
        change()
        if (before != listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCount)) {
            a.skip = 0L
            Oracle.arm(a, now, tz)
        }
    }

    private fun dismissUpcoming(a: OA, now: Long) {
        val r = Oracle.lookahead(a, now, tz, live(a), now + 30 * DAY) ?: return
        when {
            r.kind == RingKind.SNOOZE -> {
                a.snoozeAt = 0L
                if (!a.repeating && a.enabled && Oracle.lookahead(a, now, tz, true, now + 2 * DAY) == null) a.enabled = false
            }
            !a.repeating -> { a.enabled = false; a.snoozeAt = 0L; a.skip = 0L }
            r.kind == RingKind.MAIN -> a.skip = r.occ
            else -> a.stop = r.occ
        }
    }
}
