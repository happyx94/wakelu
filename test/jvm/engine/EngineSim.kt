package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.ZoneId

/* Engine-driven simulation: emulates the Android layer (arm Engine.earliest, fire, resolve, apply user actions,
 * 0.2: pass the days-off calendar everywhere, schedule the wake prompt / re-ring and the "I'm up" confirms). */
class EngineSim(private val sc: Scenario, private val stats: PropStats) {
    private val alarms = LinkedHashMap<Long, Alarm>()
    private val states = HashMap<Long, AlarmState>()
    private val groups = ArrayList<AlarmGroup>()
    private var zone: ZoneId = sc.zone0
    private val offSet = HashSet<Long>(sc.offInit)
    private val off = DaysOff { it.toEpochDay() in offSet }
    private val confirmAt = HashMap<Long, Long>()
    private val confirmFor = HashMap<Long, Long>()
    val log = ArrayList<String>()
    val violations = ArrayList<String>()

    // invariant bookkeeping
    private val epoch = HashMap<Long, Int>()
    private val nonSnoozeRings = HashMap<String, Int>()
    private val snoozeRings = HashMap<String, Int>()
    private val wakeRings = HashMap<String, Int>()
    private val snoozesGranted = HashMap<String, Int>()
    private val lastAt = HashMap<Long, Long>()
    private val mainPerDate = HashSet<String>()
    // R5b M2 invariant: instants the user skipped / dismissed in advance, per alarm epoch (cleared by cancelSkip; a
    // re-arm starts a new epoch). ring instants (skipRingAt), occurrences (skipOccurrence), "S<at>"/"W<at>" dismissed
    // snooze / check rings.
    private val skippedRings = HashMap<String, HashSet<Long>>()
    private val skippedOccs = HashMap<String, HashSet<Long>>()
    private val dismissedSub = HashMap<String, HashSet<String>>()
    // L0-E: stale rings (edited while ringing) resolved into an epoch: each may start a check chain there
    private val staleCredit = HashMap<String, Int>()
    /** L0-E: a one-off's NEW occurrence (an absolute instant) that a stale answer bound a snooze or a wake-up check to,
     *  and the zone it was computed in. That snooze / check ring pins the one-off to it (Occurrences.kt pin rule), so
     *  after a zone hop its MAIN ring keeps that instant, not the new zone's h:mm. */
    private val stalePin = HashMap<Long, Pair<Long, ZoneId>>()

    private fun key(id: Long) = "$id/${epoch[id] ?: 0}"
    private fun bump(id: Long) { epoch[id] = (epoch[id] ?: 0) + 1 }
    private fun <T> bag(m: HashMap<String, HashSet<T>>, id: Long): HashSet<T> = m.getOrPut(key(id)) { HashSet() }
    private fun groupOf(a: Alarm): AlarmGroup? = if (a.groupId == 0L) null else groups.firstOrNull { it.id == a.groupId }
    private fun bad(msg: String) { if (violations.size < 20) violations += msg }
    private fun inc(m: HashMap<String, Int>, k: String) { m[k] = (m[k] ?: 0) + 1 }
    private fun clamped(s: Series?): Int = if (s == null || s.intervalMin <= 0 || s.count <= 0) 0 else minOf(s.count, 1439 / s.intervalMin)
    private fun isHourly(a: Alarm) = a.series?.style == Series.HOURLY && clamped(a.series) > 0

    fun run(): List<String> {
        sc.groupIds.forEach { groups += AlarmGroup(it, "g$it") }
        for (s in sc.alarms) {
            val (a, st) = Engine.onCreated(Alarm(id = s.id, hour = s.hour, minute = s.minute, days = s.days, date = s.date,
                enabled = s.enabled, groupId = s.groupId, series = s.series, snoozeMin = s.snoozeMin, snoozeMax = s.snoozeMax,
                skipDaysOff = s.skipDaysOff, wakeCheckMin = s.wakeMin, sunriseMin = s.sunriseMin, isTest = s.isTest), sc.start)
            alarms[a.id] = a; states[a.id] = st; bump(a.id)
        }
        var cursor = sc.start
        var ai = 0
        while (true) {
            val r = Engine.earliest(alarms.values.toList(), groups, states, zone, off)?.takeIf { it.at <= sc.end }
            val act = if (ai < sc.acts.size) sc.acts[ai].takeIf { it.at <= sc.end } else null
            var cId = 0L
            var cAt = Long.MAX_VALUE
            for ((id, c) in confirmAt) if (c <= sc.end && (c < cAt || (c == cAt && id < cId))) { cAt = c; cId = id }
            // same instant: the ring first, then the action, then the confirm
            if (r != null && (act == null || r.at <= act.at) && r.at <= cAt) {
                if (r.at < cursor) bad("due ring in the past: $r (cursor ${iso(cursor)})")
                ring(r)
                cursor = maxOf(cursor, r.at)
            } else if (act != null && act.at <= cAt) {
                apply(act)
                ai++
                cursor = if (act.type == ActType.PHONE_OFF) act.at + act.offMs else act.at
            } else if (cId != 0L) {
                confirm(cId, cAt)
                cursor = cAt
            } else break
        }
        return log
    }

    private fun ring(r: Ring) {
        val a = alarms.getValue(r.alarmId)
        checkRing(a, states.getValue(r.alarmId), r)
        log += ringStr(r.alarmId, r.at, r.kind, r.index, r.occurrence)
        val sr = Engine.sunriseStart(a, r)
        if (sr != null) { log += "S|${a.id}|${iso(sr)}"; stats.sunriseStarts++ }
        if ((r.kind == RingKind.MAIN && a.sunriseMin > 0) != (sr != null) || (sr != null && sr != r.at - a.sunriseMin * M)) bad("sunriseStart wrong for $r: ${iso(sr)}")
        resolve(r, r.at, hook = true)
    }

    /** Invariants + counters for a ring that is about to ring (or, E3, is found due at power-on). */
    private fun checkRing(a: Alarm, s: AlarmState, r: Ring) {
        val g = groupOf(a)
        stats.invariantChecks += 8
        if (r.at <= s.watermark) bad("ring at/before watermark: $r wm=${iso(s.watermark)}")
        if (!a.enabled || (g != null && !g.enabled)) bad("ring of an off alarm/group: $r")
        val prev = lastAt[a.id]
        if (prev != null && r.at <= prev) bad("rings not strictly increasing for ${a.id}: ${iso(prev)} then $r")
        lastAt[a.id] = r.at
        val base = r.kind == RingKind.MAIN || r.kind == RingKind.SERIES
        if (base && a.skipRingAt != 0L && r.at == a.skipRingAt) bad("MAIN/SERIES ring at skipRingAt: $r")
        stats.invariantChecks += 2
        if (base && (r.at in bag(skippedRings, a.id) || r.occurrence in bag(skippedOccs, a.id))) bad("ring at an instant the user skipped in advance: $r")
        if (!base && ((if (r.kind == RingKind.SNOOZE) "S" else "W") + r.at) in bag(dismissedSub, a.id)) bad("ring the user dismissed in advance: $r")
        if (base && a.repeating && a.skipDaysOff && off.isOff(java.time.Instant.ofEpochMilli(r.occurrence).atZone(zone).toLocalDate())) bad("ring of a day-off occurrence: $r")
        if (r.kind == RingKind.WAKE_CHECK && (r.at != s.wakeRingAt || r.occurrence != s.wakeOccurrence || r.index != -2)) bad("WAKE_CHECK ring != state: $r")
        stats.kinds[r.kind] = (stats.kinds[r.kind] ?: 0) + 1
        if (r.kind != RingKind.SNOOZE && s.snoozeUntil == r.at) stats.snoozeTies++
        if (base && isHourly(a)) stats.hourlyRings++
        if (r.kind == RingKind.WAKE_CHECK) stats.wakeReRings++
        val pinnedElsewhere = a.oneOff && r.kind == RingKind.MAIN && s.snoozeOccurrence == r.occurrence &&
            stalePin[a.id]?.let { it.first == r.occurrence && it.second != zone } == true
        checkDst(a, r, pinnedElsewhere)
        val k = key(a.id)
        when (r.kind) { RingKind.SNOOZE -> inc(snoozeRings, k); RingKind.WAKE_CHECK -> inc(wakeRings, k); else -> inc(nonSnoozeRings, k) }
        if (a.oneOff) {
            stats.invariantChecks += 3
            val cap = 1 + clamped(a.series)
            if ((nonSnoozeRings[k] ?: 0) > cap) bad("one-off ${a.id} rang ${nonSnoozeRings[k]} MAIN/SERIES rings > $cap")
            if ((snoozeRings[k] ?: 0) > (snoozesGranted[k] ?: 0)) bad("one-off ${a.id} snooze rings > snoozes granted")
            if ((wakeRings[k] ?: 0) > Engine.WAKE_MAX_CHECKS * ((nonSnoozeRings[k] ?: 0) + (staleCredit[k] ?: 0))) bad("one-off ${a.id} wake re-rings > 3 per MAIN/SERIES ring")
        }
    }

    /** The user's reaction to ringing [r], [base] + the scenario's delay (base = r.at; E3: the power-on instant for a
     *  ring that rings late). */
    private fun resolve(r: Ring, base: Long, hook: Boolean = false) {
        var a = alarms.getValue(r.alarmId)
        val s = states.getValue(r.alarmId)
        var g = groupOf(a)
        val (out, delay) = Gen.outcome(sc.seed, a.id, r.at, r.index)
        val now = base + delay
        var fired = if (out == RingOutcome.MISSED) s else Engine.onRingFired(a, s, r)
        // L0-E: the user saves a timing edit while [r] rings (at r.at, before reacting to it): the alarm is re-armed and
        // [r] becomes a ring of the old definition (Engine.isStaleRing) — its reaction must not finish the new one.
        val e = if (hook && !a.isTest) Gen.ringEdit(sc.seed, a.id, r.at, r.index, java.time.LocalDate.ofEpochDay(Math.floorDiv(r.at, DAY))) else null
        var stale = false
        if (e != null) {
            val n = when (e.type) {
                ActType.EDIT_TIME -> a.copy(hour = e.h, minute = e.m)
                ActType.EDIT_KIND -> a.copy(days = e.days, date = e.date)
                else -> a.copy(series = e.series)
            }
            if (n.hour != a.hour || n.minute != a.minute || n.days != a.days || n.date != a.date || n.series != a.series) {
                bump(a.id)
                val p = Engine.onEdited(a, n, g, fired, r.at, zone, off)
                stats.invariantChecks += 2
                if (p != Engine.onEdited(a, n, fired, r.at)) bad("in-ring timing edit: state-aware onEdited != 4-arg form: $r")
                if (!Engine.isStaleRing(p.first, p.second, r)) bad("in-ring timing edit: ring not stale after the re-arm: $r")
                a = p.first; fired = p.second; g = groupOf(a); stale = true
                alarms[a.id] = a; states[a.id] = fired
                stats.editsInRing++
                log += "E|${a.id}|${iso(r.at)}"
            }
        }
        val k = key(a.id)
        val canSnooze = Engine.canSnooze(a, fired, r)
        val (a2, s2) = Engine.onRingResolved(a, g, fired, r, out, now, zone, off)
        var keptCheck = false
        if (out == RingOutcome.MISSED && !stale) {
            // F10 SHOULD-1 (review R5-delta4) / F12: a MISSED ring (it never rang) keeps a snooze, and a wake-up check
            // that is not its own re-ring, pending at a LATER instant, and then changes no bookkeeping of the kept
            // chain (F12 item 2: no fresh wake-up); a snooze / check at or before it is consumed
            val wm = maxOf(fired.watermark, r.at)
            val keep = fired.snoozeUntil > wm
            keptCheck = r.kind != RingKind.WAKE_CHECK && fired.wakeRingAt > wm
            stats.invariantChecks += 2
            if (s2.snoozeUntil != (if (keep) fired.snoozeUntil else 0L) || s2.wakeRingAt != (if (keptCheck) fired.wakeRingAt else 0L) ||
                s2.wakePromptAt != (if (keptCheck) fired.wakePromptAt else 0L)) bad("MISSED resolve: check / snooze wrong (keep=$keep keptCheck=$keptCheck): $r")
            if ((keep || keptCheck) && !chainKept(fired, s2)) bad("MISSED resolve reset a kept chain's bookkeeping: $r")
            if (keep) stats.missedSnoozeKept++
            if (keptCheck) stats.missedCheckKept++
        }
        if (out == RingOutcome.SNOOZE && canSnooze) snoozesGranted[k] = (snoozesGranted[k] ?: 0) + 1
        alarms[a.id] = a2; states[a.id] = s2
        stats.outcomes[out] = (stats.outcomes[out] ?: 0) + 1
        // the occurrence a check started by this answer belongs to: a stale one-off's (new) occurrence, else r's
        val occ = if (stale && a.oneOff) com.lulabs.wakelu.engine.Sched.oneOffOccurrence(a, fired, zone) else r.occurrence
        if (stale) {
            inc(staleCredit, k)
            stats.invariantChecks += 2
            if (s2.watermark != fired.watermark) bad("stale resolve moved the watermark: $r")
            if (a.oneOff && s2.snoozeOccurrence != 0L && s2.snoozeOccurrence != occ) bad("stale resolve pinned another occurrence: $r -> ${iso(s2.snoozeOccurrence)}")
            if (a.oneOff && a2.enabled) stats.editsInRingOneOffKept++
            if (a.oneOff && occ != 0L && (s2.snoozeOccurrence == occ || (s2.wakeRingAt != 0L && s2.wakeOccurrence == occ))) stalePin[a.id] = occ to zone
            if (Gen.L0E_TRACE) println("L0E-TRACE stale $r out=$out a=${a.hour}:${a.minute} days=${a.days} date=${a.date} zone=$zone occ=${iso(occ)} pin=${iso(s2.snoozeOccurrence)} on=${a2.enabled}")
            if (out != RingOutcome.DISMISS_STOP_SERIES && !a2.enabled && Engine.pendingRing(a, null, fired, zone, off) != null) bad("stale resolve switched off a one-off with a ring ahead: $r")
        }
        afterResolve(a, r, out, canSnooze, now, a2, s2, g, occ, keptCheck)
    }

    /** F12 item 2: a MISSED ring that kept a snooze / check left the chain's bookkeeping as it was (an unpinned chain,
     *  snoozeOccurrence 0, may be pinned to the Missed ring's occurrence: the one-off pin). */
    private fun chainKept(b: AlarmState, s2: AlarmState): Boolean =
        s2.wakeCount == b.wakeCount && s2.wakeOccurrence == b.wakeOccurrence &&
            (b.snoozeOccurrence == 0L || (s2.snoozeOccurrence == b.snoozeOccurrence && s2.snoozeCount == b.snoozeCount))

    /** 0.2 wake-up check bookkeeping after a resolve: prompt log + invariants + the user's "I'm up" instant.
     *  F12: [keptCheck] = the check pending in [s2] was kept across a MISSED ring (checked by the caller): it is not a
     *  new check (no prompt logged; its "I'm up" instant stays as scheduled). */
    private fun afterResolve(a: Alarm, r: Ring, out: RingOutcome, canSnooze: Boolean, now: Long, a2: Alarm, s2: AlarmState, g: AlarmGroup?, occ: Long = r.occurrence, keptCheck: Boolean = false) {
        stats.invariantChecks += 3
        val dismissed = out == RingOutcome.DISMISS || out == RingOutcome.DISMISS_STOP_SERIES || (out == RingOutcome.SNOOZE && !canSnooze)
        if (keptCheck) {
            if (s2.wakeRingAt == 0L || s2.wakeRingAt - s2.wakePromptAt != Engine.WAKE_WINDOW_MS) bad("kept check lost / wrong: $r")
        } else if (s2.wakeRingAt != 0L) {
            stats.wakePrompts++
            if (a.isTest) bad("Test alarm got a wake-up check: $r")
            if (!dismissed || a.wakeCheckMin <= 0) bad("wake-up check after $out (wakeCheckMin=${a.wakeCheckMin}): $r")
            if (s2.wakeRingAt - s2.wakePromptAt != Engine.WAKE_WINDOW_MS || s2.wakePromptAt != now + a.wakeCheckMin * M) bad("wake times wrong: $r -> ${iso(s2.wakePromptAt)}/${iso(s2.wakeRingAt)}")
            if (s2.wakeCount !in 1..Engine.WAKE_MAX_CHECKS || s2.wakeOccurrence != occ) bad("wake count/occurrence wrong: $r -> ${s2.wakeCount}")
            if (Engine.wakePrompt(a2, g, s2) != s2.wakePromptAt) bad("wakePrompt != wakePromptAt for $r")
            log += promptStr(a.id, s2.wakePromptAt, s2.wakeRingAt, s2.wakeOccurrence, s2.wakeCount)
            val c = Gen.confirm(sc.seed, a.id, now, s2.wakePromptAt, s2.wakeRingAt, s2.wakeCount)
            if (c != 0L) { confirmAt[a.id] = c; confirmFor[a.id] = s2.wakeRingAt } else { confirmAt.remove(a.id); confirmFor.remove(a.id) }
        } else {
            if (s2.wakePromptAt != 0L) bad("wakePromptAt without wakeRingAt: $r")
            if (dismissed && a.wakeCheckMin > 0 && !a.isTest) {
                stats.wakeCaps++
                if (s2.wakeCount != Engine.WAKE_MAX_CHECKS || r.kind == RingKind.MAIN || r.kind == RingKind.SERIES) bad("no check after a dismiss below the cap: $r count=${s2.wakeCount}")
            }
        }
    }

    private fun confirm(id: Long, c: Long) {
        val forRing = confirmFor[id]
        confirmAt.remove(id); confirmFor.remove(id)
        val a = alarms.getValue(id)
        val s = states.getValue(id)
        if (s.wakeRingAt == 0L || s.wakeRingAt != forRing) {
            // R5b N2: the engine itself must ignore an "I'm up" for a check that is gone / was replaced.
            stats.invariantChecks++
            if (Engine.onWakeConfirmed(a, s, c, zone, off, forRingAt = forRing ?: -1L) != (a to s)) bad("stale onWakeConfirmed changed $id")
            stats.staleConfirms++
            return
        }
        val (a2, s2) = Engine.onWakeConfirmed(a, s, c, zone, off, forRingAt = forRing)
        stats.invariantChecks++
        if (s2.wakeRingAt != 0L || Engine.wakePrompt(a2, groupOf(a2), s2) != null || s2.watermark != s.watermark) bad("onWakeConfirmed left a check / moved the watermark for $id")
        log += "C|$id|${iso(c)}"
        stats.wakeConfirms++
        alarms[id] = a2; states[id] = s2
    }

    private fun checkDst(a: Alarm, r: Ring, pinnedElsewhere: Boolean = false) {
        if (pinnedElsewhere) {
            // L0-E: the instant was computed in another zone (stale SNOOZE pin, then a hop): the LA h:mm rules below
            // don't apply to it; the oracle comparison still checks it entry by entry.
            stats.stalePinHopMains++
            if (Gen.L0E_TRACE) println("L0E-TRACE pinned-elsewhere MAIN $r zone=$zone pinZone=${stalePin[a.id]?.second}")
        }
        if (zone != LA) { stats.ringsTaipei++; return }
        val sf = z("2027-03-14T10:00Z")
        val fbStart = z("2026-11-01T09:00Z")
        val fbEnd = z("2026-11-01T10:00Z")
        stats.invariantChecks += 2
        if (r.kind == RingKind.MAIN && !pinnedElsewhere) {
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
        } else if (r.kind == RingKind.SERIES || r.kind == RingKind.SNOOZE) {
            for (tr in longArrayOf(z("2026-11-01T09:00Z"), sf)) if (r.occurrence < tr && r.at >= tr) {
                if (r.kind == RingKind.SERIES) {
                    stats.dstSeriesAcross++
                    if (isHourly(a)) stats.hourlyAcrossDst++
                } else stats.dstSnoozeAcross++
            }
        }
    }

    /** 0.2 "Skips <day> · day off" note (N| log entry, compared with the oracle). */
    private fun note(id: Long, now: Long) {
        val b = alarms.getValue(id)
        val st = states.getValue(id)
        val v = Engine.dayOffSkip(b, groupOf(b), st, now, zone, off)?.takeIf { it < now + NOTE_WINDOW }
        log += "N|$id|${if (v == null) "-" else iso(v)}"
        if (v == null) return
        stats.dayOffNotes++
        stats.invariantChecks++
        val p = Engine.pendingRing(b, groupOf(b), st, zone, off)
        // R5b N7: a pending snooze / check re-ring may come first; no MAIN/SERIES ring may come at or before the note.
        val baseFirst = Engine.ringsBetween(b, groupOf(b), st, st.watermark, v, zone, 40, off)
            .firstOrNull { it.kind == RingKind.MAIN || it.kind == RingKind.SERIES }
        if (v <= now || baseFirst != null || !off.isOff(java.time.Instant.ofEpochMilli(v).atZone(zone).toLocalDate())) bad("dayOffSkip $id = ${iso(v)} vs pending $p / first MAIN-SERIES $baseFirst")
    }

    /** F9 NIT-2 (review R5-delta3): the due pass the app runs right after a hop (ZoneHop settle -> fireDue), on a COPY
     *  of one alarm ([b2] / [st2] = Engine.onZoneChanged of [b0] / [s0]); invariant-only (logs + sim state untouched,
     *  so engine == oracle still compares the same events; the oracle has no watermark to mirror it). Mirrors
     *  UnitZone's zoneDue: MISSED -> onRingResolved(MISSED); ON_TIME / LATE -> onRingFired (a newer due ring dismisses
     *  the older one first). Checks the MUST-1 rule: a snooze / wake-up check pending before the hop (> the watermark)
     *  is never cleared by that pass unless one of the pass's rings actually rings (or it is itself Missed). */
    private fun hopDueProbe(b0: Alarm, s0: AlarmState, b2: Alarm, st2: AlarmState, now: Long) {
        val g = groupOf(b2)
        val snoozed = s0.snoozeUntil != 0L && s0.snoozeUntil > s0.watermark
        val checked = s0.wakeRingAt != 0L && s0.wakeRingAt > s0.watermark
        var a = b2
        var s = st2
        var active: Ring? = null
        var rang = 0
        var ownMissed = false
        for (n in 0 until 64) {
            val r = Engine.pendingRing(a, g, s, zone, off) ?: break
            if (r.at > now) break
            if (Engine.classify(r, now) == Engine.Due.MISSED) {
                val p = Engine.onRingResolved(a, g, s, r, RingOutcome.MISSED, now, zone, off); a = p.first; s = p.second
                stats.hopDueMissed++
                if (r.kind == RingKind.SNOOZE || r.kind == RingKind.WAKE_CHECK) ownMissed = true
            } else {
                active?.let { old -> val p = Engine.onRingResolved(a, g, s, old, RingOutcome.DISMISS, now, zone, off); a = p.first; s = p.second }
                s = Engine.onRingFired(a, s, r)
                active = r
                rang++
                stats.hopDueRang++
            }
        }
        if (!snoozed && !checked) return
        stats.hopPending++
        stats.invariantChecks++
        if (st2.snoozeUntil != s0.snoozeUntil || st2.wakeRingAt != s0.wakeRingAt) bad("onZoneChanged dropped a pending snooze / check: ${b0.id} at ${iso(now)}")
        val kept = (!snoozed || s.snoozeUntil == s0.snoozeUntil) && (!checked || s.wakeRingAt == s0.wakeRingAt)
        if (kept) stats.hopPendingKept++
        else if (rang == 0 && !ownMissed) bad("a hop's due pass cleared a pending snooze / check with nothing ringing: ${b0.id} at ${iso(now)}")
    }

    /** E3: phone off / app process dead from T0 = x.at to T1 = x.at + x.offMs: nothing is delivered (no ring, action
     *  or "I'm up"). At power-on the app re-arms like the Android layer (alarm.md §3; engine.md
     *  "Android layer must…"): [clock variant: TIME_SET first -> onClockChanged(T1 - 2 min)], state-aware pruneStale,
     *  then fireDue: the earliest due ring (pendingRing.at <= T1, ties lower id) is classified at T1: MISSED ->
     *  onRingResolved(MISSED) (Missed notice); ON_TIME / LATE -> onRingFired + queued; a newer due ring of an alarm
     *  already queued supersedes it (old resolved DISMISS at T1 first, then the new one fires: N3). Each queued ring
     *  then rings (no sunrise: it is already due) and the user resolves it; a pending check whose prompt passed is
     *  shown at once; a sunrise whose start passed starts at once for a ring not yet due. Log (same format as the
     *  oracle): O|, per alarm (id order) its M| / D| entries and L|ring|due, then LP|, SL|, N|. */
    private fun phoneOff(x: Act) {
        val t0 = x.at
        val t1 = x.at + x.offMs
        stats.offPeriods++
        log += "O|${iso(t0)}|${iso(t1)}|${if (x.clock) "clock" else "boot"}"
        for ((id, c) in confirmAt.toList()) if (c in t0..t1) { confirmAt.remove(id); confirmFor.remove(id); stats.offConfirmsDropped++ }
        if (x.clock) {
            stats.offClock++
            for (id in states.keys.toList()) states[id] = Engine.onClockChanged(states.getValue(id), t1 - Engine.ON_TIME_SLACK_MS)
        }
        offPrune(t1)
        val queued = HashMap<Long, Ring>()
        val entries = HashMap<Long, ArrayList<String>>()
        fun rs(r: Ring) = ringStr(r.alarmId, r.at, r.kind, r.index, r.occurrence)
        var steps = 0
        while (true) {
            var best: Ring? = null
            for (b in alarms.values.sortedBy { it.id }) {
                val p = Engine.pendingRing(b, groupOf(b), states.getValue(b.id), zone, off) ?: continue
                if (p.at <= t1 && (best == null || p.at < best.at)) best = p
            }
            val r = best ?: break
            if (++steps > 4000) { bad("power-on re-arm makes no progress at ${iso(t1)}: $r"); break }
            val a = alarms.getValue(r.alarmId)
            val g = groupOf(a)
            val s = states.getValue(a.id)
            val list = entries.getOrPut(a.id) { ArrayList() }
            val old = queued.remove(a.id)
            if (old != null) { // superseded: resolve the old ring first, then the new one fires (N3)
                val (a1, s1) = Engine.onRingResolved(a, g, s, old, RingOutcome.DISMISS, t1, zone, off)
                alarms[a.id] = a1; states[a.id] = s1
                list += "D|" + rs(old)
                stats.offSuperseded++
                continue
            }
            stats.invariantChecks += 2
            if (r.at <= t0) bad("due ring at power-on from before the phone went off: $r")
            checkRing(a, s, r)
            val hourly = (r.kind == RingKind.MAIN || r.kind == RingKind.SERIES) && isHourly(a)
            if (r.kind == RingKind.MAIN && Engine.sunriseStart(a, r) != null) stats.offSunriseSuppressed++
            if (Engine.classify(r, t1) == Engine.Due.MISSED) {
                if (t1 - r.at <= 30 * M) bad("MISSED within 30 min: $r at ${iso(t1)}")
                val (a2, s2) = Engine.onRingResolved(a, g, s, r, RingOutcome.MISSED, t1, zone, off)
                alarms[a.id] = a2; states[a.id] = s2
                // F10 SHOULD-1 / F12: a snooze, and a check that is not this ring, pending at a LATER instant survive
                // (each is due / Missed itself next, or rings after power-on), their chain's bookkeeping unchanged
                val wm = maxOf(s.watermark, r.at)
                val keep = s.snoozeUntil > wm
                val keepC = r.kind != RingKind.WAKE_CHECK && s.wakeRingAt > wm
                if (s2.snoozeUntil != (if (keep) s.snoozeUntil else 0L) || s2.wakeRingAt != (if (keepC) s.wakeRingAt else 0L) ||
                    s2.wakePromptAt != (if (keepC) s.wakePromptAt else 0L)) bad("a MISSED ring left a wrong check / snooze (keep=$keep keepC=$keepC): $r")
                if ((keep || keepC) && !chainKept(s, s2)) bad("a MISSED ring reset a kept chain's bookkeeping: $r")
                if (keep) stats.offMissedSnoozeKept++
                if (keepC) stats.offMissedCheckKept++
                list += "M|" + rs(r)
                stats.offMissed++
                if (r.kind == RingKind.WAKE_CHECK) stats.offWakeMissed++
                if (r.kind == RingKind.SNOOZE) stats.offSnoozeDue++
                if (hourly) stats.offHourlyMissed++
            } else {
                states[a.id] = Engine.onRingFired(a, s, r)
                queued[a.id] = r
            }
        }
        if (steps > stats.offMaxSteps) stats.offMaxSteps = steps.toLong()
        for (id in alarms.keys.sorted()) {
            entries[id]?.let { log.addAll(it) }
            val r = queued[id] ?: continue
            val due = Engine.classify(r, t1)
            log += "L|" + rs(r) + "|$due"
            stats.offLate++
            if (due == Engine.Due.ON_TIME) stats.offOnTime++
            if (r.kind == RingKind.WAKE_CHECK) stats.offWakeLate++
            if (r.kind == RingKind.SNOOZE) stats.offSnoozeDue++
            if ((r.kind == RingKind.MAIN || r.kind == RingKind.SERIES) && isHourly(alarms.getValue(id))) stats.offHourlyLate++
            resolve(r, t1) // the user's reaction (no sunrise for a ring that is already due)
        }
        offPrune(t1)
        for (id in alarms.keys.sorted()) {
            val b = alarms.getValue(id)
            val st = states.getValue(id)
            val gb = groupOf(b)
            val p = Engine.pendingRing(b, gb, st, zone, off)
            stats.invariantChecks += 2
            if (p != null && p.at <= t1) bad("a due ring is left after the power-on re-arm (double ring): $p")
            val wp = Engine.wakePrompt(b, gb, st)
            if (wp == null) {
                if (confirmAt.remove(id) != null) { confirmFor.remove(id); stats.offConfirmsDropped++ }
            } else if (wp <= t1) {
                log += "LP|$id|${iso(wp)}|${iso(st.wakeRingAt)}"
                stats.offLatePrompts++
                if (p == null || p.kind != RingKind.WAKE_CHECK || p.at != st.wakeRingAt) bad("late prompt without its re-ring armed: $id $p")
                if (confirmFor[id] != st.wakeRingAt) {
                    val c = Gen.confirmLate(sc.seed, id, t1, st.wakeRingAt)
                    if (c != 0L) { confirmAt[id] = c; confirmFor[id] = st.wakeRingAt } else { confirmAt.remove(id); confirmFor.remove(id) }
                }
            }
            val sr = if (p == null) null else Engine.sunriseStart(b, p)
            if (p != null && sr != null && sr <= t1 && p.at > t1) { log += "SL|$id|${iso(p.at)}"; stats.offSunriseAtOnce++ }
        }
        for (id in alarms.keys.sorted()) note(id, t1)
    }

    /** E3 re-arm housekeeping: state-aware pruneStale (must never change the pending ring; skip parts applied). */
    private fun offPrune(now: Long) {
        for (b in alarms.values.toList()) {
            val st = states.getValue(b.id)
            val p = Engine.pruneStale(b, st, now, zone)
            if (p == b) continue
            stats.invariantChecks++
            val gb = groupOf(b)
            if (Engine.pendingRing(p, gb, st, zone, off) != Engine.pendingRing(b, gb, st, zone, off)) bad("pruneStale at power-on changed the pending ring of ${b.id}")
            if (p.skipRingAt != b.skipRingAt) stats.offSkipRingPruned++
            if (p.skipOccurrence != b.skipOccurrence || p.skipRingAt != b.skipRingAt) alarms[b.id] = b.copy(skipOccurrence = p.skipOccurrence, skipRingAt = p.skipRingAt)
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
            // R5b S2: the state-aware overload (in this sim no ring is ever due at an action, so it must equal the
            // 4-argument form — checked).
            val p = Engine.onEdited(a, n, g, s, now, zone, off)
            stats.invariantChecks++
            if (p != Engine.onEdited(a, n, s, now)) bad("state-aware onEdited != 4-arg form without a due ring: ${a.id} at ${iso(now)}")
            put(p)
        }
        /** Record what the user just skipped / dismissed in advance (R5b M2 invariant). */
        fun recordSkips(before: Alarm, after: Alarm, r: Ring?) {
            if (after.skipRingAt != 0L && after.skipRingAt != before.skipRingAt) bag(skippedRings, a.id) += after.skipRingAt
            if (after.skipOccurrence != 0L && after.skipOccurrence != before.skipOccurrence) {
                // still active = some ring of the skipped occurrence (its MAIN or a later series ring) is still ahead
                val active = before.skipOccurrence != 0L && Engine.seriesRings(before, before.skipOccurrence).last() > now
                if (active && bag(skippedOccs, a.id).remove(before.skipOccurrence)) stats.skipOverwrites01++
                bag(skippedOccs, a.id) += after.skipOccurrence
            }
            if (r != null && r.kind == RingKind.SNOOZE) bag(dismissedSub, a.id) += "S${r.at}"
            if (r != null && r.kind == RingKind.WAKE_CHECK) bag(dismissedSub, a.id) += "W${r.at}"
        }
        when (x.type) {
            ActType.TOGGLE -> if (a.enabled) put(Engine.onDisabled(a, s)) else { bump(a.id); put(Engine.onEnabled(a, s, now)) }
            ActType.EDIT_TIME -> edit(a.copy(hour = x.h, minute = x.m))
            ActType.EDIT_KIND -> edit(a.copy(days = x.days, date = x.date))
            ActType.EDIT_SERIES -> edit(a.copy(series = x.series))
            ActType.EDIT_OTHER -> edit(a.copy(snoozeMin = x.snoozeMin, snoozeMax = x.snoozeMax, groupId = x.groupId, label = "e${x.at % 97}",
                wakeCheckMin = x.wakeMin, sunriseMin = x.sunriseMin))
            ActType.SKIP -> {
                Engine.skipNextWithState(a, g, s, now, zone, off)?.let {
                    if (it.first != a) { stats.skipsSet++; if (it.first.skipRingAt != a.skipRingAt) stats.skipRingsSet++ }
                    recordSkips(a, it.first, null)
                    put(it)
                }
                note(a.id, now)
            }
            ActType.CANCEL_SKIP -> {
                val p = Engine.cancelSkip(a, g, s, now, zone, off)
                stats.invariantChecks++
                if (p != Engine.cancelSkip(a, s, now)) bad("state-aware cancelSkip != 0.1 form without a due ring: ${a.id}")
                bag(skippedRings, a.id).clear(); bag(skippedOccs, a.id).clear()
                put(p)
            }
            ActType.PAUSE -> {
                val p = Engine.pause(a, g, s, x.pause, now, zone, off)
                stats.invariantChecks++
                if (p != Engine.pause(a, s, x.pause, now)) bad("state-aware pause != 4-arg form without a due ring: ${a.id}")
                put(p)
            }
            ActType.GROUP -> {
                val i = groups.indexOfFirst { it.id == x.groupId }
                val on = !groups[i].enabled
                groups[i] = groups[i].copy(enabled = on)
                for (b in alarms.values.toList()) if (b.groupId == x.groupId) {
                    states[b.id] = if (on) Engine.onResumed(states.getValue(b.id), now) else Engine.onGroupDisabled(states.getValue(b.id))
                }
            }
            ActType.DISMISS_UP -> {
                val r = Engine.pendingRing(a, g, s, zone, off)
                if (r != null && r.at > now) {
                    stats.dismissUpcoming++
                    val can = Engine.canDismissUpcoming(a, g, s, r, now, zone, off)
                    val p = Engine.dismissUpcoming(a, g, s, r, now, zone, off)
                    stats.invariantChecks++
                    if (can == (p == (a to s))) bad("canDismissUpcoming=$can disagrees with dismissUpcoming for $r at ${iso(now)}")
                    if (!can) stats.dismissRefused++ else recordSkips(a, p.first, r)
                    if (p.first.skipRingAt != a.skipRingAt && p.first.skipRingAt == r.at) stats.skipRingsSet++
                    put(p)
                }
            }
            ActType.HOP -> {
                val from = zone
                zone = Gen.other(zone)
                stats.hops++
                for (id in states.keys.toList()) {
                    val st = states.getValue(id)
                    val b = alarms.getValue(id)
                    // 0.2.0 lane EZ: the app's ZoneHop (every non-Test alarm, no ring is active at an action in this
                    // sim) BEFORE the clock pass. This sim has no due pass at a hop (the watermark goes to now, as
                    // before): the jumped-over late / Missed rings are covered by the UnitZone cases. F9 NIT-2: an
                    // invariant-only due pass runs on a COPY at every hop ([hopDueProbe]; logs + state untouched).
                    if (Gen.ZONE_HOP && !b.isTest) {
                        val (b2, st2) = Engine.onZoneChanged(b, st, from, zone, now)
                        stats.invariantChecks += 2
                        if (st2.watermark > st.watermark) bad("onZoneChanged moved the watermark later: $id at ${iso(now)}")
                        // F9 SHOULD-1: an unpinned dateless one-off's armedAt follows its wall clock both ways
                        if (b2.armedAt > b.armedAt && !(b.oneOff && b.date == null)) bad("onZoneChanged moved armedAt later: $id at ${iso(now)}")
                        hopDueProbe(b, st, b2, st2, now)
                        if (b2.skipRingAt != b.skipRingAt) {
                            stats.hopSkipRings++
                            if (bag(skippedRings, id).remove(b.skipRingAt)) bag(skippedRings, id) += b2.skipRingAt
                        }
                        if (b2.skipOccurrence != b.skipOccurrence) {
                            stats.hopSkips++
                            if (bag(skippedOccs, id).remove(b.skipOccurrence)) bag(skippedOccs, id) += b2.skipOccurrence
                        }
                        if (b2.armedAt != b.armedAt) stats.hopArmed++
                        if (Gen.EZ_TRACE) println("EZ-TRACE engine ${iso(now)} $id ${from.id}->${zone.id} skip ${iso(b.skipOccurrence)}->${iso(b2.skipOccurrence)} ring ${iso(b.skipRingAt)}->${iso(b2.skipRingAt)} stop ${iso(st.seriesStopOccurrence)}->${iso(st2.seriesStopOccurrence)} armed ${iso(b.armedAt)}->${iso(b2.armedAt)}")
                        if (st2.seriesStopOccurrence != st.seriesStopOccurrence) stats.hopStops++
                        alarms[id] = b2
                        states[id] = Engine.onClockChanged(st2, now)
                    } else states[id] = Engine.onClockChanged(st, now)
                }
            }
            ActType.DAYSOFF_TOGGLE -> { edit(a.copy(skipDaysOff = !a.skipDaysOff)); note(a.id, now) }
            ActType.PHONE_OFF -> phoneOff(x)
            ActType.CALENDAR_CHANGE -> {
                // R5b S2: settle with the state-aware overload and the calendar as it was BEFORE the change.
                val before = HashSet(offSet)
                val offBefore = DaysOff { it.toEpochDay() in before }
                if (x.offAdd) offSet.addAll(x.offDays) else offSet.removeAll(x.offDays.toSet())
                for (id in states.keys.toList()) {
                    val b = alarms.getValue(id)
                    val st = states.getValue(id)
                    val ns = Engine.onCalendarChanged(b, groupOf(b), st, now, zone, offBefore)
                    stats.invariantChecks++
                    @Suppress("DEPRECATION")
                    val viaOld = Engine.onCalendarChanged(st, now)
                    if (ns != viaOld) bad("state-aware onCalendarChanged != old form without a due ring: $id")
                    states[id] = ns
                }
                for (id in alarms.keys.toList()) note(id, now)
            }
        }
        // Housekeeping on every action (state-aware pruneStale): it must never change the pending ring. Its skip parts
        // (skipOccurrence, 0.2 skipRingAt) are applied; its pause part is only checked, not applied: after a pause has
        // ended in one zone, a hop to a zone whose local date is still before pausedUntil makes it apply again (judged
        // by local date, like the oracle) until the app happens to prune it — an app-timing artefact the oracle can't
        // mirror (see engine.md).
        for (b in alarms.values.toList()) {
            val st = states.getValue(b.id)
            val p = Engine.pruneStale(b, st, now, zone)
            if (p == b) continue
            stats.invariantChecks++
            val gb = groupOf(b)
            if (Engine.pendingRing(p, gb, st, zone, off) != Engine.pendingRing(b, gb, st, zone, off)) bad("pruneStale changed the pending ring of ${b.id} at ${iso(now)}")
            if (p.skipOccurrence != b.skipOccurrence || p.skipRingAt != b.skipRingAt) {
                stats.prunes++
                alarms[b.id] = b.copy(skipOccurrence = p.skipOccurrence, skipRingAt = p.skipRingAt)
            }
        }
        // isFinished agrees with "one-off and nothing pending (group ignored)"; a pending check is announced by wakePrompt.
        for (b in alarms.values) {
            stats.invariantChecks += 2
            val st = states.getValue(b.id)
            if (Engine.isFinished(b, groupOf(b), st, zone, off) != (b.oneOff && Engine.pendingRing(b, null, st, zone, off) == null)) bad("isFinished mismatch for ${b.id}")
            val wp = Engine.wakePrompt(b, groupOf(b), st)
            if (wp != null && Engine.pendingRing(b, groupOf(b), st, zone, off) == null) bad("wakePrompt without a pending ring for ${b.id}")
            // R5b: a live alarm is never silently dead (it rings, or the list shows why not), and a one-off ignores
            // days off entirely (M3).
            val gb = groupOf(b)
            val pend = Engine.pendingRing(b, gb, st, zone, off)
            stats.invariantChecks += 2
            if (b.enabled && (gb == null || gb.enabled) && b.pausedUntil == null && !Engine.isFinished(b, gb, st, zone, off) &&
                pend == null && Engine.dayOffSkip(b, gb, st, st.watermark, zone, off) == null) bad("live alarm ${b.id} with no ring and no day-off note")
            if (b.oneOff && (pend != Engine.pendingRing(b, gb, st, zone, DaysOff.NONE) || Engine.dayOffSkip(b, gb, st, st.watermark, zone, off) != null)) bad("one-off ${b.id} affected by days off")
        }
    }
}
