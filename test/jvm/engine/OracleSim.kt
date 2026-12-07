package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome

/** 0.2: window of the "Skips <day> · day off" note compared by both sims (N| log entries). */
const val NOTE_WINDOW: Long = 10 * DAY

/** 0.2: wake-up check constants as the oracle reads them from SPEC_0.2 §8 (not from Engine). */
const val O_WAKE_WINDOW: Long = 2 * M
const val O_WAKE_MAX = 3

/** E3: late-ring classification as the oracle reads it from engine-task.md (classify) and
 *  alarm.md §3 (not from Engine): on time up to 2 min late, LATE up to 30 min, else MISSED. */
const val O_ON_TIME_SLACK: Long = 2 * M
const val O_LATE_WINDOW: Long = 30 * M

/** L0-E: how far the oracle looks for "a one-off with nothing left to ring" (was 2 days: every remaining ring of a
 *  one-off that rang was within its series span). Since L0-E a one-off whose time was edited while it rang can keep a
 *  snooze / check that belongs to its NEW occurrence, up to ~9 days ahead (Gen date range), so look 12 days. */
const val O_ONEOFF_LOOK: Long = 12 * DAY

/* Oracle-driven simulation: scans every UTC minute of the scenario (plus snooze / wake re-ring instants, action
 * instants and "I'm up" confirm instants). Same-instant order: rings, then actions, then confirms. */
class OracleSim(private val sc: Scenario, private val tables: Map<java.time.ZoneId, ZoneTable>, private val cnt: OStats = OStats()) {
    private val offSet = HashSet<Long>(sc.offInit)
    private val alarms: List<OA> = sc.alarms.sortedBy { it.id }.map { s ->
        OA(s.id, offSet).apply {
            hour = s.hour; minute = s.minute; days = s.days; date = s.date; enabled = s.enabled; groupId = s.groupId
            serInt = s.series?.intervalMin ?: 0; serCountRaw = s.series?.count ?: 0; serStyle = s.series?.style ?: 0
            snoozeMin = s.snoozeMin; snoozeMax = s.snoozeMax
            skipDaysOff = s.skipDaysOff; wakeMin = s.wakeMin; sunriseMin = s.sunriseMin; isTest = s.isTest
        }
    }
    private val byIndex: List<OA> = sc.alarms.map { s -> alarms.first { it.id == s.id } }
    private val groupOn = HashMap<Long, Boolean>().apply { sc.groupIds.forEach { put(it, true) } }
    private var tz: ZoneTable = tables.getValue(sc.zone0)
    private val confirmAt = HashMap<Long, Long>()
    private val confirmFor = HashMap<Long, Long>()
    val log = ArrayList<String>()
    var minutes = 0L
    /** Hourly one-ring dismisses the oracle refused (R5b M2 ruling). */
    var refused = 0L

    private fun live(a: OA) = a.enabled && (a.groupId == 0L || groupOn[a.groupId] != false)

    private var cursor = 0L
    // E3 phone-off scan: > 0 while scanning a phone-off period (rings found are DUE at offT1, not rung)
    private var offT1 = 0L
    /** E3 clock variant: rings at or before this instant are passed over without a notice (0 = none). */
    private var offCut = 0L
    private val dueLate = HashMap<Long, ORing>()
    private val offEntries = HashMap<Long, ArrayList<String>>()

    private fun hit(a: OA, r: ORing) = if (offT1 == 0L) fire(a, r) else offRing(a, r)

    fun run(): List<String> {
        for (a in alarms) Oracle.arm(a, sc.start, tz)
        cursor = sc.start
        var ai = 0
        while (true) {
            val nextMin = (Math.floorDiv(cursor, M) + 1) * M
            var nextSub = Long.MAX_VALUE
            for (a in alarms) {
                if (a.snoozeAt > cursor && a.snoozeAt < nextSub) nextSub = a.snoozeAt
                if (a.wakeRing > cursor && a.wakeRing < nextSub) nextSub = a.wakeRing
            }
            val nextAct = if (ai < sc.acts.size) sc.acts[ai].at else Long.MAX_VALUE
            var nextConf = Long.MAX_VALUE
            for (c in confirmAt.values) if (c > cursor && c < nextConf) nextConf = c
            val t = minOf(minOf(nextMin, nextSub), minOf(nextAct, nextConf))
            if (t > sc.end) break
            if (t == nextMin) minuteStep(t) else if (t == nextSub) subStep(t)
            while (ai < sc.acts.size && sc.acts[ai].at == t) apply(sc.acts[ai++])
            if (t == nextConf) for (a in alarms) if (confirmAt[a.id] == t) confirm(a, t)
            cursor = maxOf(t, cursor) // a phone-off period advances it to its power-on instant
        }
        return log
    }

    private fun minuteStep(t: Long) {
        minutes++
        val u = t / M
        for (a in alarms) {
            val no = Oracle.crossing(a, u, tz, a.consumed)
            val r = Oracle.minuteRing(a, t, tz, live(a), a.occs, no, cnt = cnt)
            if (no != 0L) {
                a.occs.add(no)
                if (!a.repeating) a.consumed = true
            }
            if (a.occs.isNotEmpty()) a.occs.removeAll { it + a.span <= t && it != no }
            if (r != null) hit(a, r)
        }
    }

    /** A snooze or wake re-ring between whole minutes (snooze first when both are due at [t]). */
    private fun subStep(t: Long) {
        for (a in alarms) {
            if (!live(a)) continue
            if (a.snoozeAt == t) hit(a, ORing(a.id, t, a.snoozeOcc, -1, RingKind.SNOOZE))
            else if (a.wakeRing == t) hit(a, ORing(a.id, t, a.wakeOcc, -2, RingKind.WAKE_CHECK))
        }
    }

    private fun fire(a: OA, r: ORing) {
        log += r.toString()
        if (r.kind == RingKind.MAIN && a.sunriseMin > 0) log += "S|${a.id}|${iso(r.at - a.sunriseMin * M)}"
        val k = Kept(a) // F10 SHOULD-1 / F12: restored by [react] ([missed]) when [r] turns out MISSED
        consume(a, r)
        // L0-E: a timing edit saved while [r] rings (before the user answers it) re-arms the alarm; the answer then
        // belongs to a ring of the old definition.
        val e = if (a.isTest) null else Gen.ringEdit(sc.seed, a.id, r.at, r.index, java.time.LocalDate.ofEpochDay(Math.floorDiv(r.at, DAY)))
        if (e != null && editInRing(a, r.at, e)) {
            log += "E|${a.id}|${iso(r.at)}"
            reactStale(a, r, r.at)
        } else react(a, r, r.at, k)
    }

    /** F12: what a ring of the alarm may leave pending, as it was before the ring was reached ([consume] resets it). */
    private class Kept(a: OA) {
        val snoozeAt = a.snoozeAt; val snoozeOcc = a.snoozeOcc; val snoozeCount = a.snoozeCount
        val wakePrompt = a.wakePrompt; val wakeRing = a.wakeRing; val wakeCount = a.wakeCount
    }

    /** A MISSED [r] never rang (F10 SHOULD-1 for a snooze, F12 for a wake-up check; SPEC_0.2 §2 "Never stray" as
     *  amended): a snooze pending at a LATER instant than [r], and a check pending at a later instant that is not [r]
     *  itself, are not consumed by it (one at r.at itself is: one wake-up, one ring). F12 item 2: when it keeps either,
     *  no fresh wake-up began, so the chain's occurrence and counters are restored as they were before [r] was reached
     *  ([consume] reset them) — except an unpinned chain (snoozeOcc 0: nothing of this arming rang), which keeps the
     *  occurrence [consume] gave it. Nothing kept: [consume]'s bookkeeping stays (a pending check cleared). */
    private fun missed(a: OA, r: ORing, k: Kept) {
        val keepS = k.snoozeAt > r.at
        val keepC = r.kind != RingKind.WAKE_CHECK && k.wakeRing > r.at
        if (!keepS && !keepC) return
        if (keepS) a.snoozeAt = k.snoozeAt
        if (keepC) { a.wakePrompt = k.wakePrompt; a.wakeRing = k.wakeRing }
        a.wakeCount = k.wakeCount
        if (k.snoozeOcc != 0L) { a.snoozeOcc = k.snoozeOcc; a.snoozeCount = k.snoozeCount }
    }

    /** L0-E: apply the in-ring edit [e] at [now] like the same edit action; true if it re-armed the alarm. */
    private fun editInRing(a: OA, now: Long, e: Act): Boolean {
        val before = listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCountRaw, a.serStyle)
        when (e.type) {
            ActType.EDIT_TIME -> retime(a, now) { a.hour = e.h; a.minute = e.m }
            ActType.EDIT_KIND -> retime(a, now) { a.days = e.days; a.date = e.date }
            else -> retime(a, now) { a.serInt = e.series?.intervalMin ?: 0; a.serCountRaw = e.series?.count ?: 0; a.serStyle = e.series?.style ?: 0 }
        }
        return before != listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCountRaw, a.serStyle)
    }

    /** L0-E (SPEC_0.2 "when in doubt, the alarm rings"; ruling in leftovers-engine.md): the user's answer to a
     *  ring of the OLD definition after a timing edit re-armed the alarm. It belongs to the new arming's occurrence
     *  for a one-off (its new time), to the ringing occurrence for a repeating alarm. Dismiss / Missed change nothing
     *  (the new time rings); "Turn off the rest" stops only the ringing occurrence's rest (a plain Dismiss on a check
     *  re-ring); Snooze, when the (new) snooze settings allow one, snoozes that occurrence (a one-off is pinned to
     *  it); a dismiss starts a new wake-up check (count 1) when the check is on; then the usual one-off end rule. */
    private fun reactStale(a: OA, r: ORing, base: Long) {
        val (out, delay) = Gen.outcome(sc.seed, a.id, r.at, r.index)
        val now = base + delay
        val occ = if (a.repeating) r.occ else Oracle.oneOffOcc(a, tz)
        var dismissed = out == RingOutcome.DISMISS || out == RingOutcome.DISMISS_STOP_SERIES
        when (out) {
            RingOutcome.SNOOZE -> {
                val used = if (a.snoozeOcc == occ) a.snoozeCount else 0
                if (a.snoozeMin > 0 && (a.snoozeMax < 0 || used < a.snoozeMax)) {
                    a.snoozeAt = now + a.snoozeMin * M
                    a.snoozeOcc = occ
                    a.snoozeCount = used + 1
                    if (!a.repeating) pin(a, occ, r.at)
                } else dismissed = true
            }
            RingOutcome.DISMISS_STOP_SERIES -> if (r.kind != RingKind.WAKE_CHECK) a.stop = r.occ
            else -> {}
        }
        if (dismissed && a.wakeMin > 0 && !a.isTest) {
            // the re-arm started a new chain: this is its first check
            a.wakeCount = 0
            a.wakePrompt = now + a.wakeMin * M
            a.wakeRing = a.wakePrompt + O_WAKE_WINDOW
            a.wakeOcc = occ
            a.wakeCount++
            log += promptStr(a.id, a.wakePrompt, a.wakeRing, a.wakeOcc, a.wakeCount)
            val c = Gen.confirm(sc.seed, a.id, now, a.wakePrompt, a.wakeRing, a.wakeCount)
            if (c != 0L) { confirmAt[a.id] = c; confirmFor[a.id] = a.wakeRing } else { confirmAt.remove(a.id); confirmFor.remove(a.id) }
        }
        if (!a.repeating && a.enabled && Oracle.lookahead(a, r.at, tz, true, r.at + O_ONEOFF_LOOK) == null) a.enabled = false
    }

    /** One-off: a ring (or an answer) of occurrence [occ] fixes its occurrence; L0-E: when [occ] is still ahead of [t]
     *  (it belongs to the new time of an alarm edited while it rang) that instant becomes its base occurrence. */
    private fun pin(a: OA, occ: Long, t: Long) {
        a.pinned = true
        if (occ > t) { a.fixedOcc = occ; a.consumed = false; a.occs = ArrayList() }
    }

    /** What reaching a ring of the alarm does, whatever happens next (it rings, is missed or superseded). */
    private fun consume(a: OA, r: ORing) {
        // Ruling "after R5b M1/S1" (SPEC §8): a MAIN ring or a SERIES ring that FIRES starts a new wake-up. The check
        // chain starts over for both; the snooze budget starts over for a MAIN ring and for each feed of an "every N
        // hours" alarm (a "then every N min" series stays one wake-up with one budget, as in 0.1). Snooze rings and
        // check re-rings stay inside the wake-up they belong to.
        val newWakeUp = r.kind == RingKind.MAIN || r.kind == RingKind.SERIES
        if (newWakeUp) a.wakeCount = 0
        if (r.kind == RingKind.MAIN || (r.kind == RingKind.SERIES && a.hourly) || r.occ != a.snoozeOcc) {
            a.snoozeOcc = r.occ; a.snoozeCount = 0
        }
        a.snoozeAt = 0L
        a.clearWake() // any ring of the alarm consumes a pending check (count kept)
        if (!a.repeating) pin(a, r.occ, r.at)
    }

    /** The user's reaction to ringing [r] at [base] + the scenario's delay (base = r.at; E3: the power-on instant).
     *  F10 SHOULD-1 (review R5-delta4) / F12: [k] = the chain pending before [r] was reached (phone on; null = E3 late
     *  ring, which really rang): a MISSED [r] never rang, so a snooze / check pending at a LATER instant is not
     *  consumed by it and still rings at its own instant, with its chain's bookkeeping ([missed]). */
    private fun react(a: OA, r: ORing, base: Long, k: Kept? = null) {
        val (out, delay) = Gen.outcome(sc.seed, a.id, r.at, r.index)
        val now = base + delay
        var dismissed = out == RingOutcome.DISMISS || out == RingOutcome.DISMISS_STOP_SERIES
        when (out) {
            RingOutcome.SNOOZE -> if (a.snoozeMin > 0 && (a.snoozeMax < 0 || a.snoozeCount < a.snoozeMax)) {
                a.snoozeAt = now + a.snoozeMin * M
                a.snoozeCount++
            } else dismissed = true // no snooze left: the alarm is dismissed
            // "Turn off the rest" never applies to a check re-ring: there it is a plain Dismiss (ruling after R5b M4).
            RingOutcome.DISMISS_STOP_SERIES -> if (r.kind != RingKind.WAKE_CHECK) a.stop = r.occ
            else -> {}
        }
        if (out == RingOutcome.MISSED && k != null) missed(a, r, k)
        if (dismissed && a.wakeMin > 0 && !a.isTest) {
            // At most O_WAKE_MAX checks per wake-up: wakeCount = checks started since the wake-up's MAIN/SERIES ring
            // fired (or since the alarm was armed).
            if (a.wakeCount < O_WAKE_MAX) {
                a.wakePrompt = now + a.wakeMin * M
                a.wakeRing = a.wakePrompt + O_WAKE_WINDOW
                a.wakeOcc = r.occ
                a.wakeCount++
                log += promptStr(a.id, a.wakePrompt, a.wakeRing, a.wakeOcc, a.wakeCount)
                val c = Gen.confirm(sc.seed, a.id, now, a.wakePrompt, a.wakeRing, a.wakeCount)
                if (c != 0L) { confirmAt[a.id] = c; confirmFor[a.id] = a.wakeRing } else { confirmAt.remove(a.id); confirmFor.remove(a.id) }
            }
        }
        if (!a.repeating && a.enabled && Oracle.lookahead(a, r.at, tz, true, r.at + O_ONEOFF_LOOK) == null) a.enabled = false
    }

    // ------------------------------------------------------------------ E3 phone off / late re-arm
    /** A ring reached while the phone is off, judged at power-on offT1 (alarm.md §3): more than 30 min late
     *  -> Missed (it never rings; a Missed notice; a one-off with nothing left is switched off); otherwise it is queued
     *  to ring late, and a newer due ring of the same alarm supersedes it (the queued one is dismissed first). Either
     *  way it is a ring of the alarm: it consumes a pending snooze / check (F10 SHOULD-1 / F12: a Missed one leaves a
     *  snooze / check pending at a LATER instant, with its chain's bookkeeping), and a MAIN / SERIES ring that rings
     *  starts a new wake-up. Clock variant (TIME_SET at power-on,
     *  0.1 rule "watermarks move to now - 2 min"): a ring at or before offCut is simply passed over (no notice, nothing
     *  consumed). */
    private fun offRing(a: OA, r: ORing) {
        if (r.at <= offCut) { cnt.offClockDropped++; return }
        val list = offEntries.getOrPut(a.id) { ArrayList() }
        val prev = dueLate.remove(a.id)
        if (prev != null) { list += "D|$prev"; superseded(a, prev) }
        val k = Kept(a)
        consume(a, r)
        if (offT1 - r.at > O_LATE_WINDOW) {
            list += "M|$r"
            // F10 SHOULD-1 / F12: a Missed ring never rang: a snooze / check pending at a LATER instant is not consumed
            // by it (it is reached later in this scan: due / Missed itself, or it rings after power-on), its chain's
            // bookkeeping kept ([missed])
            missed(a, r, k)
            if (!a.repeating && a.enabled && Oracle.lookahead(a, r.at, tz, true, r.at + O_ONEOFF_LOOK) == null) a.enabled = false
        } else dueLate[a.id] = r
    }

    /** The queued late ring [prev] is dismissed at power-on because a newer ring of the alarm is due: a plain Dismiss
     *  (a check would start, under the cap; the newer ring then consumes it at once; a one-off is not finished: the
     *  newer ring is still ahead of [prev]). Nothing is logged: the user never hears [prev]. */
    private fun superseded(a: OA, prev: ORing) {
        if (a.wakeMin > 0 && !a.isTest && a.wakeCount < O_WAKE_MAX) {
            a.wakePrompt = offT1 + a.wakeMin * M
            a.wakeRing = a.wakePrompt + O_WAKE_WINDOW
            a.wakeOcc = prev.occ
            a.wakeCount++
        }
    }

    /** Phone off from x.at to T1 = x.at + x.offMs: nothing is delivered (no ring, action or "I'm up"); the oracle scans
     *  the minutes (and snooze / re-ring instants) of the period, every ring it reaches is DUE (offRing). At T1, per
     *  alarm: its Missed / superseded entries, then its newest due ring rings late (L, ON_TIME when <= 2 min late) and
     *  the user reacts at T1. Then: a pending check whose prompt time passed is shown at once (LP; the prompt lives
     *  until its re-ring); a sunrise whose start passed starts at once for a MAIN ring not yet due (SL); notes. */
    private fun phoneOff(x: Act) {
        val t0 = x.at
        val t1 = x.at + x.offMs
        log += "O|${iso(t0)}|${iso(t1)}|${if (x.clock) "clock" else "boot"}"
        for ((id, c) in confirmAt.toList()) if (c in t0..t1) { confirmAt.remove(id); confirmFor.remove(id) }
        val sd = cnt.dayOffExclusions
        val ss = cnt.skipRingPasses
        offT1 = t1
        offCut = if (x.clock) t1 - O_ON_TIME_SLACK else 0L
        var c = t0
        while (true) {
            val nextMin = (Math.floorDiv(c, M) + 1) * M
            var nextSub = Long.MAX_VALUE
            for (a in alarms) {
                if (a.snoozeAt > c && a.snoozeAt < nextSub) nextSub = a.snoozeAt
                if (a.wakeRing > c && a.wakeRing < nextSub) nextSub = a.wakeRing
            }
            val t = minOf(nextMin, nextSub)
            if (t > t1) break
            if (t == nextMin) minuteStep(t) else subStep(t)
            c = t
        }
        cnt.offDayOffExclusions += cnt.dayOffExclusions - sd
        cnt.offSkipRingPasses += cnt.skipRingPasses - ss
        offT1 = 0L
        offCut = 0L
        cursor = t1
        for (a in alarms) {
            offEntries[a.id]?.let { log.addAll(it) }
            val r = dueLate.remove(a.id) ?: continue
            log += "L|$r|${if (t1 - r.at <= O_ON_TIME_SLACK) "ON_TIME" else "LATE"}"
            react(a, r, t1)
        }
        offEntries.clear()
        for (a in alarms) {
            if (!(live(a) && a.wakeRing > t1)) { confirmAt.remove(a.id); confirmFor.remove(a.id) }
            else if (a.wakePrompt <= t1) {
                log += "LP|${a.id}|${iso(a.wakePrompt)}|${iso(a.wakeRing)}"
                if (confirmFor[a.id] != a.wakeRing) {
                    val cf = Gen.confirmLate(sc.seed, a.id, t1, a.wakeRing)
                    if (cf != 0L) { confirmAt[a.id] = cf; confirmFor[a.id] = a.wakeRing } else { confirmAt.remove(a.id); confirmFor.remove(a.id) }
                }
            }
            val p = Oracle.lookahead(a, t1, tz, live(a), t1 + 31 * M)
            if (p != null && p.kind == RingKind.MAIN && a.sunriseMin > 0 && p.at - a.sunriseMin * M <= t1) log += "SL|${a.id}|${iso(p.at)}"
        }
        for (a in alarms) note(a, t1)
    }

    /** "I'm up" for the check it was scheduled for (ignored once that check is gone). */
    private fun confirm(a: OA, t: Long) {
        val forRing = confirmFor[a.id]
        confirmAt.remove(a.id); confirmFor.remove(a.id)
        if (a.wakeRing == 0L || a.wakeRing != forRing) return
        a.clearWake()
        log += "C|${a.id}|${iso(t)}"
        if (!a.repeating && a.enabled && Oracle.lookahead(a, t, tz, true, t + O_ONEOFF_LOOK) == null) a.enabled = false
    }

    private fun disable(a: OA) {
        a.enabled = false; a.snoozeAt = 0L; a.skip = 0L; a.skipRing = 0L; a.clearWake()
    }

    private fun note(a: OA, now: Long) {
        val v = if (live(a)) Oracle.dayOffNote(a, now, tz, now + NOTE_WINDOW) else 0L
        log += "N|${a.id}|${if (v == 0L) "-" else iso(v)}"
    }

    private fun apply(x: Act) {
        val now = x.at
        val a = byIndex[x.alarm]
        when (x.type) {
            ActType.TOGGLE -> if (a.enabled) {
                disable(a)
            } else {
                if (a.skip != 0L && a.skip + a.span <= now) a.skip = 0L
                if (a.skipRing <= now) a.skipRing = 0L
                a.enabled = true
                Oracle.arm(a, now, tz)
            }
            ActType.EDIT_TIME -> retime(a, now) { a.hour = x.h; a.minute = x.m }
            ActType.EDIT_KIND -> retime(a, now) { a.days = x.days; a.date = x.date }
            ActType.EDIT_SERIES -> retime(a, now) {
                a.serInt = x.series?.intervalMin ?: 0; a.serCountRaw = x.series?.count ?: 0; a.serStyle = x.series?.style ?: 0
            }
            ActType.EDIT_OTHER -> {
                // Moving to another group or turning the check off drops a pending check (never a stray re-ring).
                if (x.groupId != a.groupId || (a.wakeMin > 0 && x.wakeMin <= 0)) a.clearWake()
                a.snoozeMin = x.snoozeMin; a.snoozeMax = x.snoozeMax; a.groupId = x.groupId
                a.wakeMin = x.wakeMin; a.sunriseMin = x.sunriseMin
            }
            ActType.SKIP -> {
                val active = (a.skip != 0L && a.skip + a.span > now) || (a.skipRing != 0L && a.skipRing > now)
                if (live(a) && !active) {
                    if (a.hourly) {
                        // "Every N hours": skip ONE ring = the next MAIN/SERIES ring (snooze / re-ring ignored).
                        Oracle.lookahead(a, now, tz, true, now + 30 * DAY, base = true)?.let { a.skipRing = it.at }
                    } else {
                        val o = Oracle.nextBase(a, now, tz, now + 30 * DAY)
                        if (o != 0L) a.skip = o
                    }
                }
                note(a, now)
            }
            ActType.CANCEL_SKIP -> { a.skip = 0L; a.skipRing = 0L }
            ActType.PAUSE -> { a.pause = x.pause; if (x.pause != null) a.clearWake() } // a pause drops a pending check (ruling after R5b N1)
            ActType.GROUP -> {
                val on = groupOn[x.groupId] == false
                groupOn[x.groupId] = on
                if (!on) for (b in alarms) if (b.groupId == x.groupId) b.clearWake()
            }
            ActType.DISMISS_UP -> dismissUpcoming(a, now)
            ActType.HOP -> {
                val from = tz
                tz = tables.getValue(Gen.other(tz.zone))
                for (b in alarms) if (b.repeating || !b.pinned) {
                    val tr = if (Gen.EZ_TRACE) "skip ${b.skip} ring ${b.skipRing} stop ${b.stop} armed ${b.armedAt}" else ""
                    if (Gen.ZONE_HOP && !b.isTest) Oracle.hopTranslate(b, from, tz, now, cnt) // 0.2.0 lane EZ
                    if (Gen.EZ_TRACE) println("EZ-TRACE oracle $now ${b.id} $tr -> skip ${b.skip} ring ${b.skipRing} stop ${b.stop} armed ${b.armedAt}")
                    Oracle.resetOccs(b, now, tz)
                }
            }
            ActType.DAYSOFF_TOGGLE -> { a.skipDaysOff = !a.skipDaysOff; note(a, now) }
            ActType.PHONE_OFF -> phoneOff(x)
            ActType.CALENDAR_CHANGE -> {
                if (x.offAdd) offSet.addAll(x.offDays) else offSet.removeAll(x.offDays.toSet())
                for (b in alarms) note(b, now)
            }
        }
    }

    /** A definition edit: if any timing field really changed, the alarm is re-armed and its skips cleared. */
    private inline fun retime(a: OA, now: Long, change: () -> Unit) {
        val before = listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCountRaw, a.serStyle)
        change()
        if (before != listOf(a.hour, a.minute, a.days, a.date, a.serInt, a.serCountRaw, a.serStyle)) {
            a.skip = 0L; a.skipRing = 0L
            Oracle.arm(a, now, tz)
        }
    }

    private fun dismissUpcoming(a: OA, now: Long) {
        val r = Oracle.lookahead(a, now, tz, live(a), now + 30 * DAY) ?: return
        when {
            r.kind == RingKind.SNOOZE -> {
                a.snoozeAt = 0L
                if (!a.repeating && a.enabled && Oracle.lookahead(a, now, tz, true, now + O_ONEOFF_LOOK) == null) a.enabled = false
            }
            r.kind == RingKind.WAKE_CHECK -> { // = "I'm up"
                a.clearWake()
                if (!a.repeating && a.enabled && Oracle.lookahead(a, now, tz, true, now + O_ONEOFF_LOOK) == null) a.enabled = false
            }
            a.hourly -> { // ONE ring, never the night
                // Ruling after R5b M2: a second one-ring dismiss while another skipped ring is still ahead is refused
                // (only one skipped ring can be remembered, and a dismiss must never un-skip an earlier one).
                if (a.skipRing != 0L && a.skipRing > now && a.skipRing != r.at) { refused++; return }
                a.skipRing = r.at
                if (!a.repeating && Oracle.lookahead(a, now, tz, true, now + 12 * DAY) == null) disable(a)
            }
            !a.repeating -> disable(a)
            r.kind == RingKind.MAIN -> a.skip = r.occ
            else -> a.stop = r.occ
        }
    }
}
