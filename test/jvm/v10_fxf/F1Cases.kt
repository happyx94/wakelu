package com.lulabs.wakelu.test.v10fxf

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.DaysOff
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * F1 (QE-V RC2, MUST): the clock jumped forward (TIME_SET ~19:09: Engine.onClockChanged moved the watermark there) and
 * came back (~18:37: the watermark only moves forward, so it stayed in the future); a timing edit / switch-on then
 * re-armed BELOW that stale watermark (Engine.rearmed: watermark = max(watermark, now)), so the new time (18:42) was
 * never armed: "Alarm in 3 minutes" in the editor, ON on the card, rearm next=none, no ring, no Missed notice.
 * Ruling: a timing edit / switch-on is a FRESH ARMING - it rings at the first time after now that the new definition
 * gives, exactly like a new alarm (Engine.onCreated: watermark = now).
 */
object F1Cases {
    const val M = 60_000L
    const val H = 60 * M
    const val DAY = 24 * H
    val LA: ZoneId = ZoneId.of("America/Los_Angeles")
    fun at(z: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, s, 0, z).toInstant().toEpochMilli()
    fun iso(t: Long?): String = t?.let { Instant.ofEpochMilli(it).toString() } ?: "null"
    fun ringStr(r: Ring?): String = r?.let { "${it.kind}@${iso(it.at)}#${it.index}" } ?: "null"

    var propN = 0; var propAhead = 0; var propWindow = 0; var propMust = 0; var oracleN = 0; var propBad = 0

    // 2026-11-10 (Tue) 18:37 PT: the clock is back from its jump to ~19:09
    private val T0 = at(LA, 2026, 11, 10, 18, 37)

    /** The QE-V sequence for one alarm: saved before the jump, watermark moved by the forward TIME_SET (T0 + 32 min),
     *  then the backward TIME_SET at T0 (max: it stays at T0 + 32 min). */
    private fun jumped(s: AlarmState): AlarmState = Engine.onClockChanged(Engine.onClockChanged(s, T0 + 32 * M), T0)

    fun run() {
        T.case("fxf.f1.repro_oneoff_timing_edit") {
            // existing one-off saved at 18:12 for 7:15 PM (still ahead when the clock jumps to 19:09)
            val (a0, s0) = Engine.onCreated(Alarm(id = 10, hour = 19, minute = 15, label = "Q10 Sound A"), T0 - 25 * M)
            val s1 = jumped(s0)
            T.eq(s1.watermark, T0 + 32 * M, "precondition: watermark left at the jumped clock")
            val n = a0.copy(hour = 18, minute = 42)   // edited to 6:42 PM and saved at 18:37
            val want = Ring(10, T0 + 5 * M, T0 + 5 * M, 0, RingKind.MAIN)
            val (a7, s7) = Engine.onEdited(a0, n, null, s1, T0, LA)          // the app's state-aware form (X02Engine.edited)
            T.eq(ringStr(Engine.pendingRing(a7, null, s7, LA)), ringStr(want), "7-arg onEdited: pending ring = 6:42 PM today")
            val (a4, s4) = Engine.onEdited(a0, n, s1, T0)
            T.eq(ringStr(Engine.pendingRing(a4, null, s4, LA)), ringStr(want), "4-arg onEdited: pending ring = 6:42 PM today")
            T.eq(s7.watermark, T0, "fresh arming: watermark = now")
            T.eq(a7.armedAt, T0, "armedAt = now")
            T.check(!Engine.isFinished(a7, null, s7, LA)) { "an enabled one-off with no pending ring (stranded ON)" }
            // dated form of the same edit (the editor keeps today's date): same ring
            val (ad, sd) = Engine.onEdited(a0, n.copy(date = LocalDate.of(2026, 11, 10)), null, s1, T0, LA)
            T.eq(ringStr(Engine.pendingRing(ad, null, sd, LA)), ringStr(want), "dated 6:42 PM today")
        }
        T.case("fxf.f1.repro_repeating_timing_edit") {
            val (a0, s0) = Engine.onCreated(Alarm(id = 12, hour = 7, minute = 0, days = Days.EVERY_DAY), T0 - 3 * DAY)
            val s1 = jumped(s0)
            val (a1, s2) = Engine.onEdited(a0, a0.copy(hour = 18, minute = 42), null, s1, T0, LA)
            T.eq(ringStr(Engine.pendingRing(a1, null, s2, LA)), ringStr(Ring(12, T0 + 5 * M, T0 + 5 * M, 0, RingKind.MAIN)),
                "daily -> 6:42 PM today, not tomorrow")
            val (w1, w2) = Engine.onEdited(a0, a0.copy(hour = 18, minute = 42, days = Days.WEEKDAYS), null, s1, T0, LA)
            T.eq(Engine.pendingRing(w1, null, w2, LA)?.at, T0 + 5 * M, "weekdays (Tue) -> 6:42 PM today")
        }
        T.case("fxf.f1.repro_switch_on") {
            // one-off 6:42 PM switched off two days ago; the clock pass moves every alarm's watermark (RepoOps.clockChanged)
            val one = Alarm(id = 11, hour = 18, minute = 42, enabled = false, armedAt = T0 - 2 * DAY)
            val s1 = jumped(AlarmState(11, watermark = T0 - 2 * DAY))
            val (a1, s2) = Engine.onEnabled(one, s1, T0)
            T.eq(ringStr(Engine.pendingRing(a1, null, s2, LA)), ringStr(Ring(11, T0 + 5 * M, T0 + 5 * M, 0, RingKind.MAIN)),
                "one-off switched on at 18:37 -> 6:42 PM today")
            T.check(!Engine.isFinished(a1, null, s2, LA)) { "switched ON with nothing armed" }
            T.eq(s2.watermark, T0, "switch-on: watermark = now")
            val rep = Alarm(id = 13, hour = 18, minute = 42, days = Days.EVERY_DAY, enabled = false, armedAt = T0 - 9 * DAY)
            val (r1, r2) = Engine.onEnabled(rep, jumped(AlarmState(13, watermark = T0 - 9 * DAY)), T0)
            T.eq(Engine.pendingRing(r1, null, r2, LA)?.at, T0 + 5 * M, "daily switched on -> 6:42 PM today")
            // switch-on through an edit (enabled false -> true is a timing edit)
            val (e1, e2) = Engine.onEdited(one, one.copy(enabled = true), null, s1, T0, LA)
            T.eq(Engine.pendingRing(e1, null, e2, LA)?.at, T0 + 5 * M, "edit that switches it on -> 6:42 PM today")
        }
        T.case("fxf.f1.non_timing_edit_keeps_state") {
            // a label-only edit is not an arming: the state (and its watermark) is kept as before
            val (a0, s0) = Engine.onCreated(Alarm(id = 14, hour = 19, minute = 15), T0 - 25 * M)
            val s1 = jumped(s0)
            val (_, s2) = Engine.onEdited(a0, a0.copy(label = "x"), null, s1, T0, LA)
            T.eq(s2, s1, "label edit: state unchanged")
        }
        T.case("fxf.f1.property_fresh_arming") { property(6000, 20261111L) }
        T.case("fxf.f1.consequence_a_dismiss_now_then_rearm") { consequenceA() }
        T.case("fxf.f1.consequence_b_stale_ring") { consequenceB() }
        T.case("fxf.f1.consequence_c_no_double_ring") { consequenceC(3000, 7L) }
    }

    // ------------------------------------------------------------------ property

    private val ZONES = listOf("America/Los_Angeles", "Asia/Taipei", "Europe/London", "Australia/Lord_Howe", "America/Denver",
        "Asia/Kolkata").map { ZoneId.of(it) }
    private val BASES = listOf(at(LA, 2026, 3, 7, 12, 0), at(LA, 2026, 10, 31, 12, 0), at(LA, 2026, 11, 10, 9, 0),
        at(ZoneId.of("Europe/London"), 2026, 3, 28, 12, 0), at(ZoneId.of("Australia/Lord_Howe"), 2026, 10, 3, 12, 0),
        at(ZoneId.of("Australia/Lord_Howe"), 2026, 4, 4, 12, 0), at(LA, 2026, 6, 15, 0, 0))

    private fun localDate(t: Long, z: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(z).toLocalDate()

    /** Independent wall-clock rule (SPEC: a time in a spring-forward gap rings at the transition, an overlap time at the
     *  earlier instant) - written without the engine's code. */
    private fun inst(d: LocalDate, h: Int, m: Int, z: ZoneId): Long {
        val ldt = LocalDateTime.of(d, LocalTime.of(h, m))
        val tr = z.rules.getTransition(ldt)
        return if (tr != null && tr.isGap) tr.instant.toEpochMilli() else ldt.atZone(z).toInstant().toEpochMilli()
    }

    /** Independent oracle (alarms without a series): the definition's first ring strictly after [now] - pause date,
     *  days off (repeating alarms only, R5b M3), skipOccurrence / skipRingAt, group off. */
    private fun oracle(a: Alarm, g: AlarmGroup?, now: Long, z: ZoneId, off: DaysOff): Long? {
        if (!a.enabled || (g != null && !g.enabled)) return null
        fun ok(c: Long, repeating: Boolean): Boolean {
            if (c <= now) return false
            val p = a.pausedUntil
            if (p != null && localDate(c, z) < p) return false
            if (repeating && a.skipDaysOff && off.isOff(localDate(c, z))) return false
            if (a.skipOccurrence != 0L && c == a.skipOccurrence) return false
            if (a.skipRingAt != 0L && c == a.skipRingAt) return false
            return true
        }
        if (a.days == 0) {
            val c = a.date?.let { inst(it, a.hour, a.minute, z) } ?: run {
                var d = localDate(a.armedAt, z).minusDays(1)
                var c = inst(d, a.hour, a.minute, z)
                while (c <= a.armedAt) { d = d.plusDays(1); c = inst(d, a.hour, a.minute, z) }
                c
            }
            return if (ok(c, false)) c else null
        }
        var d = localDate(now, z).minusDays(1)
        repeat(402) {
            if (Days.has(a.days, d.dayOfWeek)) { val c = inst(d, a.hour, a.minute, z); if (ok(c, true)) return c }
            d = d.plusDays(1)
        }
        return null
    }

    private fun property(n: Int, seed: Long) {
        val rnd = Random(seed)
        var shown = 0
        repeat(n) { k ->
            val z = ZONES[rnd.nextInt(ZONES.size)]
            val now = BASES[rnd.nextInt(BASES.size)] + rnd.nextLong(0, 48 * H) + rnd.nextLong(0, 60_000)
            val today = localDate(now, z)
            val wm = when (rnd.nextInt(6)) {
                0, 1 -> now - rnd.nextLong(0, 3 * DAY)
                2 -> now
                3 -> now + rnd.nextLong(1, 40 * M)        // the QE-V case: a few minutes .. half an hour ahead
                4 -> now + rnd.nextLong(1, 3 * H)
                else -> now + rnd.nextLong(1, 2 * DAY)
            }
            val days = if (rnd.nextInt(3) == 0) 0 else rnd.nextInt(1, 128)
            val date = if (days == 0 && rnd.nextBoolean()) today.plusDays(rnd.nextLong(-1, 3)) else null
            val series = when (rnd.nextInt(5)) {
                0 -> Series(rnd.nextInt(1, 31), rnd.nextInt(1, 6))
                1 -> Series(60 * rnd.nextInt(1, 4), rnd.nextInt(1, 5), Series.HOURLY)
                else -> null
            }
            val offSet = (0 until rnd.nextInt(0, 5)).map { today.plusDays(rnd.nextLong(-1, 9)) }.toSet()
            val off = if (offSet.isEmpty()) DaysOff.NONE else DaysOff { it in offSet }
            val g = when (rnd.nextInt(6)) { 0 -> AlarmGroup(7, "G", enabled = false); 1 -> AlarmGroup(7, "G"); else -> null }
            val near = { now + rnd.nextLong(-DAY, 2 * DAY) }
            val old = Alarm(id = 1, hour = rnd.nextInt(24), minute = rnd.nextInt(60), days = days, date = date,
                enabled = rnd.nextBoolean(), groupId = g?.id ?: 0L, armedAt = now - rnd.nextLong(0, 5 * DAY),
                skipOccurrence = if (rnd.nextInt(4) == 0) near() else 0L, skipRingAt = if (rnd.nextInt(6) == 0) near() else 0L,
                pausedUntil = if (rnd.nextInt(4) == 0) today.plusDays(rnd.nextLong(-2, 6)) else null, series = series,
                skipDaysOff = rnd.nextBoolean(), wakeCheckMin = if (rnd.nextBoolean()) 5 else 0)
            val s = AlarmState(1, watermark = wm,
                snoozeUntil = if (rnd.nextInt(4) == 0) near() else 0L, snoozeCount = rnd.nextInt(3),
                snoozeOccurrence = if (rnd.nextInt(3) == 0) near() else 0L,
                seriesStopOccurrence = if (rnd.nextInt(5) == 0) near() else 0L,
                wakePromptAt = if (rnd.nextInt(5) == 0) near() else 0L, wakeRingAt = if (rnd.nextInt(5) == 0) near() else 0L)
            val action = rnd.nextInt(3)
            val (a2, s2) = when (action) {
                0 -> Engine.onEnabled(old.copy(enabled = false), s, now)                                   // switch on
                1 -> Engine.onEdited(old.copy(enabled = false), old.copy(enabled = true), g, s, now, z, off) // edit that turns it on
                else -> {                                                                                     // timing edit + Save (on)
                    val nd = when (rnd.nextInt(4)) { 0 -> 0; 1 -> rnd.nextInt(1, 128); else -> old.days }
                    var nw = old.copy(hour = if (rnd.nextBoolean()) rnd.nextInt(24) else old.hour,
                        minute = if (rnd.nextBoolean()) rnd.nextInt(60) else old.minute, days = nd,
                        date = if (nd == 0) (if (rnd.nextBoolean()) today.plusDays(rnd.nextLong(0, 3)) else null) else null,
                        series = if (rnd.nextInt(4) == 0) (if (rnd.nextBoolean()) null else Series(rnd.nextInt(1, 31), rnd.nextInt(1, 6))) else old.series,
                        enabled = true)
                    val timing = nw.hour != old.hour || nw.minute != old.minute || nw.days != old.days || nw.date != old.date ||
                        nw.series != old.series || !old.enabled
                    if (!timing) nw = nw.copy(minute = (old.minute + 1) % 60)
                    if (rnd.nextBoolean()) Engine.onEdited(old, nw, g, s, now, z, off) else Engine.onEdited(old, nw, s, now)
                }
            }
            propN++
            if (wm > now) propAhead++
            // the definition's first ring after now, with nothing carried over (= a new alarm saved now)
            val want = Engine.nextRing(a2, g, AlarmState(1), now, z, off)
            val created = Engine.onCreated(a2, now)
            val asNew = Engine.pendingRing(created.first, g, created.second, z, off)
            val got = Engine.pendingRing(a2, g, s2, z, off)
            if (want != null && want.at <= wm) propWindow++
            val must = a2.enabled && (g == null || g.enabled) && want != null
            if (must) propMust++
            var isBad = false
            fun bad(msg: String) {
                isBad = true
                if (shown++ < 25) T.fail("#$k ${z.id} now=${iso(now)} wm=${iso(wm)} act=$action old=${old.hour}:${old.minute} d=${old.days} " +
                    "date=${old.date} ser=${old.series} new=${a2.hour}:${a2.minute} d=${a2.days} date=${a2.date} ser=${a2.series} " +
                    "g=${g?.enabled}: $msg")
            }
            if (got != want) bad("pending ${ringStr(got)} != definition's first ring after now ${ringStr(want)}")
            if (got != asNew) bad("pending ${ringStr(got)} != the same alarm created now ${ringStr(asNew)}")
            if (must && (got == null || got.at <= now)) bad("enabled with an occurrence ahead but pending ${ringStr(got)}")
            if (s2.watermark != now) bad("watermark ${iso(s2.watermark)} != now")
            if (a2.armedAt != now) bad("armedAt ${iso(a2.armedAt)} != now")
            if (a2.series == null) {
                oracleN++
                val o = oracle(a2, g, now, z, off)
                if (o != want?.at) bad("engine's first ring after now ${ringStr(want)} != independent oracle ${iso(o)}")
            }
            if (isBad) propBad++
        }
        T.check(propBad == 0) { "property: $propBad of $propN scenarios bad" }
        T.check(propWindow > 300) { "too few scenarios with the ring inside the stale-watermark window: $propWindow" }
    }

    // ------------------------------------------------------------------ consequences (a)-(c)

    private fun consequenceA() {
        // (a) "Dismiss now" on an upcoming ring, then off -> on or a time change: rings after now come back (the user re-armed).
        val now = at(LA, 2026, 11, 11, 6, 0)   // Wed 06:00, upcoming 07:00
        val daily = Alarm(id = 20, hour = 7, minute = 0, days = Days.EVERY_DAY, armedAt = now - 3 * DAY)
        val s0 = AlarmState(20, watermark = now - H)
        val r = Engine.pendingRing(daily, null, s0, LA)!!
        T.eq(r.at, at(LA, 2026, 11, 11, 7, 0), "upcoming 07:00")
        val (d1, s1) = Engine.dismissUpcoming(daily, null, s0, r, now, LA)
        T.check(s1.watermark <= now) { "Dismiss now keeps the watermark <= now (it uses skipOccurrence): ${iso(s1.watermark)}" }
        T.eq(d1.skipOccurrence, r.occurrence, "dismissed via skipOccurrence")
        T.eq(Engine.pendingRing(d1, null, s1, LA)?.at, at(LA, 2026, 11, 12, 7, 0), "after Dismiss now: Thu 07:00")
        val (o1, os1) = Engine.onDisabled(d1, s1)
        val (o2, os2) = Engine.onEnabled(o1, os1, now + M)
        T.eq(Engine.pendingRing(o2, null, os2, LA)?.at, r.at, "off -> on: today's 07:00 is back (intended)")
        val (e1, es1) = Engine.onEdited(d1, d1.copy(minute = 5), null, s1, now + M, LA)
        T.eq(Engine.pendingRing(e1, null, es1, LA)?.at, at(LA, 2026, 11, 11, 7, 5), "time change: today's 07:05")
        // one-off: Dismiss now switches it off; switching it on re-arms the next 07:00 (today)
        val one = Alarm(id = 21, hour = 7, minute = 0, armedAt = now - H)
        val so = AlarmState(21, watermark = now - H)
        val (x1, xs1) = Engine.dismissUpcoming(one, null, so, Engine.pendingRing(one, null, so, LA)!!, now, LA)
        T.eq(x1.enabled, false, "one-off Dismiss now = off")
        val (x2, xs2) = Engine.onEnabled(x1, xs1, now + M)
        T.eq(Engine.pendingRing(x2, null, xs2, LA)?.at, r.at, "one-off back on: today's 07:00")
        // the task's hypothesis (watermark AT the dismissed future ring): the fresh arming still brings it back
        val (h1, hs1) = Engine.onEnabled(daily.copy(enabled = false), AlarmState(20, watermark = r.at), now + M)
        T.eq(Engine.pendingRing(h1, null, hs1, LA)?.at, r.at, "watermark at the future ring, off -> on: 07:00 today")
    }

    private fun consequenceB() {
        // (b) an edit made while a ring is ringing: that ring is stale (isStaleRing) with watermark = armedAt = now, and
        // answering it never finishes / pins the new arming.
        val t7 = at(LA, 2026, 11, 11, 7, 0)
        for (oneOff in listOf(false, true)) {
            val a = Alarm(id = 30, hour = 7, minute = 0, days = if (oneOff) 0 else Days.EVERY_DAY, armedAt = t7 - DAY, wakeCheckMin = 0)
            val s = AlarmState(30, watermark = t7 - H)
            val r = Engine.pendingRing(a, null, s, LA)!!
            T.eq(r.at, t7, "ring 07:00 (oneOff=$oneOff)")
            val fired = Engine.onRingFired(a, s, r)
            val editAt = t7 + 20_000
            val (a2, s2) = Engine.onEdited(a, a.copy(hour = 7, minute = 30), null, fired, editAt, LA)
            T.eq(s2.watermark, editAt, "watermark = now (oneOff=$oneOff)")
            T.eq(a2.armedAt, editAt, "armedAt = now (oneOff=$oneOff)")
            T.check(Engine.isStaleRing(a2, s2, r)) { "the ringing 07:00 is stale after the edit (oneOff=$oneOff)" }
            for (out in listOf(RingOutcome.DISMISS, RingOutcome.SNOOZE, RingOutcome.DISMISS_STOP_SERIES, RingOutcome.MISSED)) {
                val (a3, s3) = Engine.onRingResolved(a2, null, s2, r, out, editAt + 10_000, LA)
                T.eq(a3.enabled, true, "$out on the stale ring keeps the alarm on (oneOff=$oneOff)")
                val p = Engine.pendingRing(a3, null, s3, LA)
                val want = if (out == RingOutcome.SNOOZE) editAt + 10_000 + 5 * M else at(LA, 2026, 11, 11, 7, 30)
                T.eq(p?.at, want, "$out -> next ring (oneOff=$oneOff)")
            }
            // switched off and on again while ringing: also stale (re-armed at now >= ring.at)
            val (b1, bs1) = Engine.onDisabled(a, fired)
            val (b2, bs2) = Engine.onEnabled(b1, bs1, editAt)
            T.check(Engine.isStaleRing(b2, bs2, r)) { "off -> on while ringing: stale (oneOff=$oneOff)" }
        }
    }

    private fun consequenceC(n: Int, seed: Long) {
        // (c) no occurrence rings twice: a ring that fired is <= now (the normal clock), and after a fresh arming at now
        // every pending ring is > now.
        val rnd = Random(seed)
        var checked = 0
        repeat(n) {
            val z = ZONES[rnd.nextInt(ZONES.size)]
            val t0 = BASES[rnd.nextInt(BASES.size)] + rnd.nextLong(0, 24 * H)
            val days = if (rnd.nextBoolean()) 0 else rnd.nextInt(1, 128)
            val ser = if (rnd.nextInt(3) == 0) Series(rnd.nextInt(1, 31), rnd.nextInt(1, 5)) else null
            val a = Alarm(id = 40, hour = rnd.nextInt(24), minute = rnd.nextInt(60), days = days, armedAt = t0, series = ser)
            val s = AlarmState(40, watermark = t0)
            val r = Engine.pendingRing(a, null, s, z) ?: return@repeat
            val fired = Engine.onRingFired(a, s, r)
            val ans = r.at + rnd.nextLong(0, 10 * M)
            val (a1, s1) = Engine.onRingResolved(a, null, fired, r, RingOutcome.DISMISS, ans, z)
            val now = ans + rnd.nextLong(0, 3 * H)
            val (a2, s2) = if (rnd.nextBoolean()) {
                val (x, y) = Engine.onDisabled(a1, s1); Engine.onEnabled(x, y, now)
            } else Engine.onEdited(a1, a1.copy(minute = (a1.minute + 1 + rnd.nextInt(58)) % 60, enabled = true), null, s1, now, z)
            val p = Engine.pendingRing(a2, null, s2, z)
            checked++
            if (p != null && p.at <= now) T.fail("re-armed at ${iso(now)} but pending ${ringStr(p)} <= now (fired ${ringStr(r)})")
        }
        T.check(checked > n / 2) { "too few rings: $checked" }
        // documented: after a BACKWARD clock jump the same wall time can ring again after a fresh arming (like a new alarm
        // saved now; "when in doubt, the alarm rings"): 07:00 rang at the jumped clock, clock set back to 06:50, off -> on.
        val t7 = at(LA, 2026, 11, 11, 7, 0)
        val a = Alarm(id = 41, hour = 7, minute = 0, days = Days.EVERY_DAY, armedAt = t7 - DAY)
        val r = Engine.pendingRing(a, null, AlarmState(41, watermark = t7 - H), LA)!!
        val fired = Engine.onRingFired(a, AlarmState(41, watermark = t7 - H), r)
        val (a1, s1) = Engine.onRingResolved(a, null, fired, r, RingOutcome.DISMISS, t7 + M, LA)
        val back = Engine.onClockChanged(s1, t7 - 10 * M)        // the clock comes back: watermark stays at 07:00
        T.eq(Engine.pendingRing(a1, null, back, LA)?.at, t7 + DAY, "no fresh arming: tomorrow 07:00 (unchanged)")
        val (x, y) = Engine.onDisabled(a1, back)
        val (a2, s2) = Engine.onEnabled(x, y, t7 - 10 * M)
        T.eq(Engine.pendingRing(a2, null, s2, LA)?.at, t7, "fresh arming at 06:50 after the jump back: 07:00 today (intended)")
    }
}
