package com.lulabs.wakelu.test.v10fxf

import com.lulabs.wakelu.alarm.EventGuards
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/**
 * The decision under test in [F2Cases], bound to the app's TIMEZONE_CHANGED rule.
 * FAILING-FIRST history (lane FXF): in d58322b / 46e8175 (app code = 11395f0) [suffix] was bound to 11395f0's rule,
 * data/AlarmRepo.kt:555-557 `EventGuards.missedByClockChange(it.at, wallNow, up)` with the POST-hop instant for every
 * ring, and [hopFrom] / [absoluteIds] were written here from the store fields (11395f0 had no helpers): runs
 * 20261111T045839Z-db10-fxf-ff-v10-fxf-c931 and 20261111T050335Z-db10-fxf-ff2-v10-fxf-3446 failed the Taipei,
 * "6:30 AM Nov 11", westward, unknown-zone and series cases. The F2 fix binds them to EventGuards.missedByZoneChange
 * and ZoneHop.hopFrom / absoluteIds, the calls AlarmRepo.onClockChanged makes (wiring witness in [extra]).
 */
object F2Seam {
    fun suffix(ring: Ring, absolute: Boolean, from: ZoneId?, to: ZoneId, nowWallMs: Long, elapsedRealtimeMs: Long): Boolean =
        EventGuards.missedByZoneChange(ring, absolute, from, to, nowWallMs, elapsedRealtimeMs)

    fun hopFrom(d: StoreData, to: ZoneId): ZoneId? = ZoneHop.hopFrom(d, to)

    fun absoluteIds(d: StoreData): Set<Long> = ZoneHop.absoluteIds(d)

    var propN = 0; var propPre = 0; var propBad = 0
    private const val M = 60_000L
    private const val H = 60 * M
    private val LA = ZoneId.of("America/Los_Angeles")
    private val TPE = ZoneId.of("Asia/Taipei")

    /** New-API cases (added with the fix). */
    fun extra() {
        T.case("fxf.f2.hop_helpers") {
            val d = StoreData(lastZone = LA.id)
            T.eq(ZoneHop.hopFrom(d, TPE), LA, "lastZone LA, hop to Taipei: from = LA")
            T.eq(ZoneHop.hopFrom(d, LA), null, "lastZone already = the new zone (settled by another transaction): unknown")
            T.eq(ZoneHop.hopFrom(StoreData(lastZone = ""), TPE), null, "empty lastZone (0.1 store / restore): unknown")
            T.eq(ZoneHop.hopFrom(StoreData(lastZone = "Not/AZone"), TPE), null, "invalid lastZone: unknown")
            val usp = ZoneHop.hopFrom(StoreData(lastZone = "US/Pacific"), LA)
            T.eq(usp?.id, "US/Pacific", "another id with the same rules: known")
            // same rules: the pre-hop instant is the ring's own instant
            val now = F1Cases.at(LA, 2026, 11, 10, 19, 0); val up = 30 * M
            val ring = { t: Long -> Ring(1, t, t, 0, RingKind.MAIN) }
            T.eq(EventGuards.missedByZoneChange(ring(now - up - M), false, usp, LA, now, up), false, "same rules, ring before boot: none")
            T.eq(EventGuards.missedByZoneChange(ring(now - up + M), false, usp, LA, now, up), true, "same rules, ring after boot: suffix")
            // absolute ids: Test alarms + pinned one-offs only
            val alarms = listOf(
                Alarm(id = 1, hour = 7, minute = 0, isTest = true),
                Alarm(id = 2, hour = 7, minute = 0),                       // one-off, pinned below
                Alarm(id = 3, hour = 7, minute = 0),                       // one-off, unpinned
                Alarm(id = 4, hour = 7, minute = 0, days = 0x7F),          // repeating with a snooze: not absolute
            )
            val sd = StoreData(alarms = alarms, lastZone = LA.id)
                .withState(AlarmState(2, watermark = now, snoozeOccurrence = now - H))
                .withState(AlarmState(4, watermark = now, snoozeOccurrence = now - H))
            T.eq(ZoneHop.absoluteIds(sd), setOf(1L, 2L), "absolute = Test alarm + pinned one-off")
            // property: a phone up long before both instants always gets the suffix; no hop (from = to) = the TIME_SET
            // rule on the ring's own instant; unknown previous zone = suffix; the pre-hop instant shows in [from] the
            // wall clock the occurrence shows in [to]
            val zones = listOf(LA, TPE, ZoneId.of("Europe/London"), ZoneId.of("Asia/Kolkata"), ZoneId.of("Australia/Lord_Howe"),
                ZoneId.of("Pacific/Kiritimati"), ZoneId.of("Pacific/Pago_Pago"), ZoneId.of("America/Denver"))
            val rnd = Random(20261111)
            var bad = 0; var preChecked = 0
            repeat(4000) {
                val from = zones[rnd.nextInt(zones.size)]; val to = zones[rnd.nextInt(zones.size)]
                val occ = F1Cases.at(to, 2026, 1 + rnd.nextInt(12), 1 + rnd.nextInt(28), rnd.nextInt(24), rnd.nextInt(60))
                val idx = rnd.nextInt(0, 4)
                val r = Ring(9, occ + idx * rnd.nextLong(1, 90) * M, occ, idx, if (idx == 0) RingKind.MAIN else RingKind.SERIES)
                val nowR = r.at + rnd.nextLong(0, 30 * H)
                if (!EventGuards.missedByZoneChange(r, rnd.nextBoolean(), from, to, nowR, nowR - r.at + 60 * H)) bad++
                val upR = rnd.nextLong(1, 40 * H)
                if (EventGuards.missedByZoneChange(r, false, to, to, nowR, upR) != EventGuards.missedByClockChange(r.at, nowR, upR)) bad++
                if (!EventGuards.missedByZoneChange(r, false, null, to, nowR, upR)) bad++
                if (from.rules != to.rules) {
                    // every ring kind judged here (MAIN / SERIES): its occurrence's wall clock, moved to [from], plus
                    // the ring's own offset from the occurrence
                    val w = Instant.ofEpochMilli(occ).atZone(to).toLocalDateTime()
                    val pre = Engine.zoneWall(occ, to, from)
                    if (from.rules.getTransition(w)?.isGap != true) {
                        preChecked++
                        if (Instant.ofEpochMilli(pre).atZone(from).toLocalDateTime() != w) bad++
                    }
                    val preRing = pre + (r.at - r.occurrence)
                    if (EventGuards.missedByZoneChange(r, false, from, to, nowR, upR) != EventGuards.missedByClockChange(preRing, nowR, upR)) bad++
                }
            }
            propN = 4000; propPre = preChecked; propBad = bad
            T.check(preChecked > 3000) { "too few pre-hop wall-clock checks: $preChecked" }   // ~4000 x 7/8 zone pairs differ
            T.eq(bad, 0, "random 4000: long uptime -> suffix; from = to -> the TIME_SET rule; unknown -> suffix; pre-hop wall clock")
        }
        T.case("fxf.f2.wire_alarmrepo_zone_pass") {
            val o = T.body(T.src("data/AlarmRepo.kt"), "fun onClockChanged(")
            T.need(o, "AlarmRepo.onClockChanged",
                "try { hopFrom = ZoneHop.hopFrom(d, zone); absolute = ZoneHop.absoluteIds(d) } catch (t: Throwable) { }",
                "ZoneHop.settle(d, zone, now) { Log.e(TAG, it) } to Unit",
                "if (zoneChanged && to != null) com.lulabs.wakelu.alarm.EventGuards.missedByZoneChange(it, it.alarmId in absolute, hopFrom, to, wallNow, up)",
                "else com.lulabs.wakelu.alarm.EventGuards.missedByClockChange(it.at, wallNow, up)",
                "val wallNow = System.currentTimeMillis(); val up = android.os.SystemClock.elapsedRealtime()",
                "Notifs.postMissedAll(ctx, r.missed, ctx.getString(if (zoneChanged) R.string.x10b_missed_zone else R.string.x10b_missed_clock)) {")
            if (o != null) {
                val cap = o.indexOf("hopFrom = ZoneHop.hopFrom(d, zone)")
                val settle = o.indexOf("ZoneHop.settle(")
                val due = o.indexOf("AlarmScheduler.fireDue(ctx)")
                T.check(cap in 0 until settle) { "previous zone read BEFORE the settle (same transaction)" }
                T.check(settle in 0 until due) { "zone settle still before the due pass (EZ)" }
                T.check(due < o.indexOf("val wallNow")) { "clock read after the due pass (FXR)" }
            }
        }
    }
}
