package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import java.time.ZoneId

/* Engine-driven simulation: emulates the Android layer (arm Engine.earliest, fire, resolve, apply user actions). */
class EngineSim(private val sc: Scenario, private val stats: PropStats) {
    private val alarms = LinkedHashMap<Long, Alarm>()
    private val states = HashMap<Long, AlarmState>()
    private val groups = ArrayList<AlarmGroup>()
    private var zone: ZoneId = sc.zone0
    val log = ArrayList<String>()
    val violations = ArrayList<String>()

    // invariant bookkeeping
    private val epoch = HashMap<Long, Int>()
    private val nonSnoozeRings = HashMap<String, Int>()
    private val snoozeRings = HashMap<String, Int>()
    private val snoozesGranted = HashMap<String, Int>()
    private val lastAt = HashMap<Long, Long>()
    private val mainPerDate = HashSet<String>()

    private fun key(id: Long) = "$id/${epoch[id] ?: 0}"
    private fun bump(id: Long) { epoch[id] = (epoch[id] ?: 0) + 1 }
    private fun groupOf(a: Alarm): AlarmGroup? = if (a.groupId == 0L) null else groups.firstOrNull { it.id == a.groupId }
    private fun bad(msg: String) { if (violations.size < 20) violations += msg }

    fun run(): List<String> {
        sc.groupIds.forEach { groups += AlarmGroup(it, "g$it") }
        for (s in sc.alarms) {
            val (a, st) = Engine.onCreated(Alarm(id = s.id, hour = s.hour, minute = s.minute, days = s.days, date = s.date,
                enabled = s.enabled, groupId = s.groupId, series = s.series, snoozeMin = s.snoozeMin, snoozeMax = s.snoozeMax), sc.start)
            alarms[a.id] = a; states[a.id] = st; bump(a.id)
        }
        var cursor = sc.start
        var ai = 0
        while (true) {
            val r = Engine.earliest(alarms.values.toList(), groups, states, zone)
            val act = if (ai < sc.acts.size) sc.acts[ai] else null
            if (r != null && r.at <= sc.end && (act == null || r.at <= act.at)) {
                if (r.at < cursor) bad("due ring in the past: $r (cursor ${iso(cursor)})")
                ring(r)
                cursor = maxOf(cursor, r.at)
            } else if (act != null) {
                apply(act)
                ai++
                cursor = act.at
            } else break
        }
        return log
    }

    private fun ring(r: Ring) {
        val a = alarms.getValue(r.alarmId)
        val s = states.getValue(r.alarmId)
        val g = groupOf(a)
        stats.invariantChecks += 4
        if (r.at <= s.watermark) bad("ring at/before watermark: $r wm=${iso(s.watermark)}")
        if (!a.enabled || (g != null && !g.enabled)) bad("ring of an off alarm/group: $r")
        val prev = lastAt[a.id]
        if (prev != null && r.at <= prev) bad("rings not strictly increasing for ${a.id}: ${iso(prev)} then $r")
        lastAt[a.id] = r.at
        log += ringStr(r.alarmId, r.at, r.kind, r.index, r.occurrence)
        stats.kinds[r.kind] = (stats.kinds[r.kind] ?: 0) + 1
        if (r.kind != RingKind.SNOOZE && s.snoozeUntil == r.at) stats.snoozeTies++
        checkDst(a, r)
        val k = key(a.id)
        if (r.kind == RingKind.SNOOZE) snoozeRings[k] = (snoozeRings[k] ?: 0) + 1 else nonSnoozeRings[k] = (nonSnoozeRings[k] ?: 0) + 1
        if (a.oneOff) {
            stats.invariantChecks++
            val cap = 1 + (a.series?.count ?: 0)
            if ((nonSnoozeRings[k] ?: 0) > cap) bad("one-off ${a.id} rang ${nonSnoozeRings[k]} non-snooze rings > $cap")
            if ((snoozeRings[k] ?: 0) > (snoozesGranted[k] ?: 0)) bad("one-off ${a.id} snooze rings > snoozes granted")
        }
        val (out, delay) = Gen.outcome(sc.seed, a.id, r.at, r.index)
        val now = r.at + delay
        val fired = if (out == RingOutcome.MISSED) s else Engine.onRingFired(a, s, r)
        val canSnooze = Engine.canSnooze(a, fired, r)
        val (a2, s2) = Engine.onRingResolved(a, g, fired, r, out, now, zone)
        if (out == RingOutcome.SNOOZE && canSnooze) snoozesGranted[k] = (snoozesGranted[k] ?: 0) + 1
        alarms[a.id] = a2; states[a.id] = s2
        stats.outcomes[out] = (stats.outcomes[out] ?: 0) + 1
    }

    private fun checkDst(a: Alarm, r: Ring) {
        if (zone != LA) { stats.ringsTaipei++; return }
        val sf = z("2027-03-14T10:00Z")
        val fbStart = z("2026-11-01T09:00Z")
        val fbEnd = z("2026-11-01T10:00Z")
        stats.invariantChecks += 2
        if (r.kind == RingKind.MAIN) {
            if (r.at in fbStart until fbEnd) bad("MAIN ring in the second pass of the fall-back overlap: $r")
            if (a.hour == 1 && r.at in z("2026-11-01T08:00Z") until fbStart) stats.dstOverlapMain++
            if (a.hour == 2 && r.at == sf) stats.dstGapMain++
            // local date 2027-03-14 in LA = [08:00Z, 07:00Z next day); every 02:xx MAIN ring that day must be at 10:00Z
            if (a.hour == 2 && r.at >= z("2027-03-14T08:00Z") && r.at < z("2027-03-15T07:00Z") && r.at != sf) {
                bad("spring-forward gap ring not at the transition: $r")
            }
            if (a.repeating) {
                val d = java.time.Instant.ofEpochMilli(r.occurrence).atZone(LA).toLocalDate()
                if (!mainPerDate.add("${key(a.id)}/$d")) bad("second MAIN ring for local date $d: $r")
            }
        } else {
            for (tr in longArrayOf(z("2026-11-01T09:00Z"), sf)) if (r.occurrence < tr && r.at >= tr) {
                if (r.kind == RingKind.SERIES) stats.dstSeriesAcross++ else stats.dstSnoozeAcross++
            }
        }
    }

    private fun apply(x: Act) {
        val now = x.at
        val sa = sc.alarms[x.alarm]
        val a = alarms.getValue(sa.id)
        val s = states.getValue(sa.id)
        val g = groupOf(a)
        stats.actions[x.type] = (stats.actions[x.type] ?: 0) + 1
        fun put(p: Pair<Alarm, AlarmState>) { alarms[p.first.id] = p.first; states[p.first.id] = p.second }
        fun edit(n: Alarm) {
            val timing = n.hour != a.hour || n.minute != a.minute || n.days != a.days || n.date != a.date || n.series != a.series
            if (timing) bump(a.id)
            put(Engine.onEdited(a, n, s, now))
        }
        when (x.type) {
            ActType.TOGGLE -> if (a.enabled) put(Engine.onDisabled(a, s)) else { bump(a.id); put(Engine.onEnabled(a, s, now)) }
            ActType.EDIT_TIME -> edit(a.copy(hour = x.h, minute = x.m))
            ActType.EDIT_KIND -> edit(a.copy(days = x.days, date = x.date))
            ActType.EDIT_SERIES -> edit(a.copy(series = x.series))
            ActType.EDIT_OTHER -> edit(a.copy(snoozeMin = x.snoozeMin, snoozeMax = x.snoozeMax, groupId = x.groupId, label = "e${x.at % 97}"))
            ActType.SKIP -> Engine.skipNextWithState(a, g, s, now, zone)?.let { if (it.first != a) stats.skipsSet++; put(it) }
            ActType.CANCEL_SKIP -> put(Engine.cancelSkip(a, s, now))
            ActType.PAUSE -> put(Engine.pause(a, s, x.pause, now))
            ActType.GROUP -> {
                val i = groups.indexOfFirst { it.id == x.groupId }
                val on = !groups[i].enabled
                groups[i] = groups[i].copy(enabled = on)
                if (on) for (b in alarms.values.toList()) if (b.groupId == x.groupId) states[b.id] = Engine.onResumed(states.getValue(b.id), now)
            }
            ActType.DISMISS_UP -> {
                val r = Engine.pendingRing(a, g, s, zone)
                if (r != null && r.at > now) { stats.dismissUpcoming++; put(Engine.dismissUpcoming(a, g, s, r, now, zone)) }
            }
            ActType.HOP -> {
                zone = Gen.other(zone)
                stats.hops++
                for (id in states.keys.toList()) states[id] = Engine.onClockChanged(states.getValue(id), now)
            }
        }
        // Housekeeping on every action (state-aware pruneStale): it must never change the pending ring. Its skip part
        // is applied; its pause part is only checked, not applied: after a pause has ended in one zone, a hop to a zone
        // whose local date is still before pausedUntil makes it apply again (judged by local date, like the oracle)
        // until the app happens to prune it — an app-timing artefact the oracle can't mirror (see engine.md).
        for (b in alarms.values.toList()) {
            val st = states.getValue(b.id)
            val p = Engine.pruneStale(b, st, now, zone)
            if (p == b) continue
            stats.invariantChecks++
            val g = groupOf(b)
            if (Engine.pendingRing(p, g, st, zone) != Engine.pendingRing(b, g, st, zone)) bad("pruneStale changed the pending ring of ${b.id} at ${iso(now)}")
            if (p.skipOccurrence != b.skipOccurrence) { stats.prunes++; alarms[b.id] = b.copy(skipOccurrence = p.skipOccurrence) }
        }
        // isFinished agrees with "one-off and nothing pending (group ignored)".
        for (b in alarms.values) {
            stats.invariantChecks++
            val st = states.getValue(b.id)
            if (Engine.isFinished(b, groupOf(b), st, zone) != (b.oneOff && Engine.pendingRing(b, null, st, zone) == null)) bad("isFinished mismatch for ${b.id}")
        }
    }
}
