package com.lulabs.wakelu.test.v10fxf

import com.lulabs.wakelu.alarm.EventGuards
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import java.time.ZoneId

/**
 * F2 (QE-V RC2, SHOULD): after a time-zone hop the Missed notice dropped "· time zone changed" when the hopped-over
 * ring's NEW-zone instant was before the boot (uptime < hop size): Pacific -> Taipei, 6:49 PM Nov 10 became 10:49Z Nov
 * 10, before the boot at 02:44:27Z Nov 11 -> no suffix, "15 hours ago". The TIMEZONE_CHANGED pass must judge a
 * wall-clock ring by its PRE-hop instant (the instant its wall time had in the previous zone) against the boot; an
 * absolute ring (snooze, wake-up check, pinned one-off, Test alarm) by its own instant; an unknown previous zone keeps
 * the suffix. The TIME_SET rule (FXR REL N2) is unchanged.
 * The decision under test goes through [F2Seam.suffix] (the failing-first run bound it to 11395f0's rule).
 */
object F2Cases {
    var n = 0; var suffix = 0; var none = 0
    private const val M = 60_000L
    private const val H = 60 * M
    private val LA = ZoneId.of("America/Los_Angeles")
    private val TPE = ZoneId.of("Asia/Taipei")
    private val DEN = ZoneId.of("America/Denver")
    private fun at(z: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0) = F1Cases.at(z, y, mo, d, h, mi, s)
    private fun iso(t: Long?) = F1Cases.iso(t)

    private fun expect(want: Boolean, ring: Ring, absolute: Boolean, from: ZoneId?, to: ZoneId, now: Long, up: Long, what: String) {
        n++
        val got = F2Seam.suffix(ring, absolute, from, to, now, up)
        if (got) suffix++ else none++
        T.eq(got, want, "$what (ring ${ring.kind}@${iso(ring.at)} from=${from?.id} to=${to.id} boot=${iso(now - up)})")
    }

    private fun main(at: Long) = Ring(1, at, at, 0, RingKind.MAIN)

    fun run() {
        T.case("fxf.f2.taipei_hop_end_to_end") {
            // QE-V p0-s06c: 'Q10 Zone' 6:49 PM saved 18:46:20 PT; booted 02:44:27Z; zone -> Taipei at ~02:47:30Z
            val saved = at(LA, 2026, 11, 10, 18, 46, 20)
            val boot = at(LA, 2026, 11, 10, 18, 44, 27)
            val hop = at(LA, 2026, 11, 10, 18, 47, 30)
            val (a0, s0) = Engine.onCreated(Alarm(id = 18, hour = 18, minute = 49, label = "Q10 Zone"), saved)
            val d0 = StoreData(alarms = listOf(a0), lastZone = LA.id).withState(s0)
            T.eq(Engine.pendingRing(a0, null, s0, LA)?.at, at(LA, 2026, 11, 10, 18, 49), "before the hop: 6:49 PM Pacific")
            val from = F2Seam.hopFrom(d0, TPE)
            val absolute = F2Seam.absoluteIds(d0)
            val d1 = ZoneHop.settle(d0, TPE, hop) { T.fail("settle: $it") }
            T.eq(d1.lastZone, TPE.id, "settled in Taipei")
            val r = Engine.pendingRing(d1.alarm(18)!!, null, d1.state(18), TPE)
            T.eq(r?.at, at(TPE, 2026, 11, 10, 18, 49), "after the hop: wall 18:49 Nov 10 in Taipei (= 10:49Z, QE-V logcat)")
            T.eq(r?.let { Engine.classify(it, hop) }, Engine.Due.MISSED, "the due pass finds it MISSED")
            T.eq(from, LA, "previous zone captured before the settle")
            T.eq(18L in absolute, false, "unpinned one-off: wall-clock ring")
            if (r != null) expect(true, r, 18L in absolute, from, TPE, hop, hop - boot, "Taipei hop, uptime 3 min: suffix")
        }
        T.case("fxf.f2.denver_retest_unchanged") {
            // QE-V F2 retest: Pacific -> Denver with uptime ~59 min: the suffix appeared (and must stay)
            val boot = at(LA, 2026, 11, 10, 18, 44, 27)
            val hop = at(LA, 2026, 11, 10, 19, 43, 27)
            expect(true, main(at(DEN, 2026, 11, 10, 19, 52)), false, LA, DEN, hop, hop - boot, "Denver hop, uptime 59 min")
        }
        T.case("fxf.f2.phone_off_then_travelled_no_suffix") {
            // daily 6:30 AM; the phone was OFF from Nov 10 05:00 PT, flew, booted in Taipei (10:00 Nov 11 local) and the
            // app first settles the hop 2 min later: the due pass finds Taipei's 6:30 AM Nov 10 (22:30Z Nov 9) missed - its
            // pre-hop instant (6:30 AM Nov 10 Pacific = 14:30Z Nov 10) came while the phone was off -> no suffix
            val boot = at(TPE, 2026, 11, 11, 10, 0)
            val now = boot + 2 * M
            expect(false, main(at(TPE, 2026, 11, 10, 6, 30)), false, LA, TPE, now, now - boot,
                "6:30 AM Nov 10 (pre-hop before the boot)")
            // ... while Taipei's 6:30 AM Nov 11 (22:30Z Nov 10, also before the boot) was jumped over BY the hop: its
            // Pacific time (14:30Z Nov 11) was still ahead -> suffix (11395f0: none, its new-zone instant is before boot)
            expect(true, main(at(TPE, 2026, 11, 11, 6, 30)), false, LA, TPE, now, now - boot,
                "6:30 AM Nov 11 (pre-hop still ahead: skipped by the hop)")
            // westward: phone off in Taipei at its 01:00 ring, booted later, zone -> Pacific: the new-zone instant is after
            // the boot but the ring's time came while the phone was off (pre-hop 17:00Z Nov 9) -> no suffix
            val boot2 = at(LA, 2026, 11, 9, 16, 0)        // 00:00Z Nov 10
            val now2 = at(LA, 2026, 11, 10, 2, 0)          // 10:00Z Nov 10 (up 10 h)
            expect(false, main(at(LA, 2026, 11, 10, 1, 0)), false, TPE, LA, now2, now2 - boot2,
                "westward: post-hop after boot, pre-hop before boot")
        }
        T.case("fxf.f2.unknown_previous_zone_keeps_suffix") {
            val boot = at(LA, 2026, 11, 10, 18, 44, 27); val hop = at(LA, 2026, 11, 10, 18, 47, 30)
            expect(true, main(at(TPE, 2026, 11, 10, 18, 49)), false, null, TPE, hop, hop - boot, "previous zone unknown")
        }
        T.case("fxf.f2.absolute_rings_judged_by_their_instant") {
            val boot = at(LA, 2026, 11, 10, 18, 0); val hop = at(LA, 2026, 11, 10, 19, 0)
            val sn = { t: Long -> Ring(1, t, t - 5 * M, -1, RingKind.SNOOZE) }
            val wk = { t: Long -> Ring(1, t, t - 9 * M, -2, RingKind.WAKE_CHECK) }
            expect(false, sn(boot - M), false, LA, TPE, hop, hop - boot, "snooze before the boot (absolute): none")
            expect(true, sn(boot + M), false, LA, TPE, hop, hop - boot, "snooze after the boot (absolute): suffix")
            expect(false, wk(boot - M), false, LA, TPE, hop, hop - boot, "wake-up check before the boot: none")
            // a pinned one-off's series ring (absolute: it already rang in this arming)
            expect(false, Ring(1, boot - M, boot - 11 * M, 1, RingKind.SERIES), true, LA, TPE, hop, hop - boot, "pinned one-off before boot")
            expect(true, Ring(1, boot + M, boot - 9 * M, 1, RingKind.SERIES), true, LA, TPE, hop, hop - boot, "pinned one-off after boot")
        }
        T.case("fxf.f2.series_ring_pre_hop") {
            // a repeating alarm's series ring keeps its offset from the (wall-clock) occurrence
            val boot = at(LA, 2026, 11, 10, 18, 44, 27); val hop = at(LA, 2026, 11, 10, 18, 50)
            val occ = at(TPE, 2026, 11, 10, 18, 40)
            expect(true, Ring(1, occ + 10 * M, occ, 1, RingKind.SERIES), false, LA, TPE, hop, hop - boot,
                "series ring 18:50 (pre-hop 18:50 PT, after boot)")
        }
        T.case("fxf.f2.time_set_rule_unchanged") {
            // FXR REL N2 cases, verbatim: the TIME_SET pass keeps EventGuards.missedByClockChange(ring.at, ...)
            val now = 1_762_790_400_000L
            T.check(!EventGuards.missedByClockChange(now - 2 * H, now, 1 * M)) { "ring before boot: no suffix" }
            T.check(!EventGuards.missedByClockChange(now - M - 1, now, 1 * M)) { "1 ms before boot: no suffix" }
            T.check(EventGuards.missedByClockChange(now - M, now, 1 * M)) { "at the boot instant: the phone was up" }
            T.check(EventGuards.missedByClockChange(now - 1 * H, now, 5 * H)) { "forward jump while up: suffix" }
            T.check(EventGuards.missedByClockChange(now - 30 * M, now, 30 * M + 1)) { "ring right after boot: suffix" }
        }
        F2Seam.extra()
    }
}
