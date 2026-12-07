package com.lulabs.wakelu.test.clocks.bed

import com.lulabs.wakelu.clocks.bed.BedtimePlan
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Plan
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Reason
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * Lane X table cases. Every expected instant is written as LOCAL wall-clock text (F.at / F.atOffset), an independent
 * path from the planner's instant arithmetic; the DST / Lord Howe values were cross-checked with Python zoneinfo
 * (record.md step 3). LA 2026: spring forward Sun Mar 8 02:00 PST -> 03:00 PDT; fall back Sun Nov 1 02:00 PDT -> 01:00 PST.
 */
object Cases {
    private val LA = F.LA
    private val TPE = F.TPE
    private val KOL = F.KOL
    private val LH: ZoneId = ZoneId.of("Australia/Lord_Howe")

    private fun plan(ring: Long?, now: Long, z: ZoneId = LA, goal: Int = 480, lead: Int = 15, dismissed: String? = null,
                     enabled: Boolean = true, eligible: Boolean = true, key: String? = ring?.let { F.key(1, it) }): Plan =
        BedtimePlan.plan(ring, key, eligible, now, z, goal, lead, dismissed, enabled)

    private fun at(remind: Long, bed: Long, ring: Long, catchUp: Boolean = false, id: Long = 1) =
        Plan.At(remind, bed, ring, F.key(id, ring), catchUp)

    private fun none(r: Reason, bed: Long = 0, ring: Long = 0) = Plan.None(r, bed, ring)

    fun run() {
        basic(); dst(); taipei(); boundaries(); remindNow(); dismissed(); reasons(); snap(); helpers(); night()
    }

    // ------------------------------------------------------------------ basic (LA, Mon Nov 9 2026, alarm Tue 06:45)
    private val R = F.at("2026-11-10T06:45")
    private val N0 = F.at("2026-11-09T14:00")

    private fun basic() {
        T.eq("basic.goal8.lead15", plan(R, N0), at(F.at("2026-11-09T22:30"), F.at("2026-11-09T22:45"), R))
        T.eq("basic.goal8.lead0", plan(R, N0, lead = 0), at(F.at("2026-11-09T22:45"), F.at("2026-11-09T22:45"), R))
        T.eq("basic.goal8.lead30", plan(R, N0, lead = 30), at(F.at("2026-11-09T22:15"), F.at("2026-11-09T22:45"), R))
        T.eq("basic.goal8.lead60", plan(R, N0, lead = 60), at(F.at("2026-11-09T21:45"), F.at("2026-11-09T22:45"), R))
        T.eq("basic.goal6.lead15", plan(R, N0, goal = 360), at(F.at("2026-11-10T00:30"), F.at("2026-11-10T00:45"), R))
        T.eq("basic.goal10.lead15", plan(R, N0, goal = 600), at(F.at("2026-11-09T20:30"), F.at("2026-11-09T20:45"), R))
        T.eq("basic.goal7h30.lead15", plan(R, N0, goal = 450), at(F.at("2026-11-09T23:00"), F.at("2026-11-09T23:15"), R))
        T.eq("basic.goal9h30.lead60", plan(R, N0, goal = 570, lead = 60), at(F.at("2026-11-09T20:15"), F.at("2026-11-09T21:15"), R))
        T.eq("basic.goal10.lead60.remind1945", plan(R, N0, goal = 600, lead = 60), at(F.at("2026-11-09T19:45"), F.at("2026-11-09T20:45"), R))
        T.eq("basic.alarm.id.in.key", plan(R, N0, key = F.key(42, R)), at(F.at("2026-11-09T22:30"), F.at("2026-11-09T22:45"), R, id = 42))
        // a weekend: alarm Monday 07:30 seen on Friday afternoon -> Sunday night
        val mon = F.at("2026-11-16T07:30")
        T.eq("basic.days.ahead", plan(mon, F.at("2026-11-13T15:00")), at(F.at("2026-11-15T23:15"), F.at("2026-11-15T23:30"), mon))
    }

    // ------------------------------------------------------------------ DST nights (LA) + Lord Howe (30-min shift)
    private fun dst() {
        val s1 = F.at("2026-03-08T06:45")   // PDT
        val p1 = plan(s1, F.at("2026-03-07T12:00"))
        T.eq("dst.spring.0645", p1, at(F.at("2026-03-07T21:30"), F.at("2026-03-07T21:45"), s1))
        T.eq("dst.spring.real8h", s1 - (p1 as Plan.At).bedtimeMs, 8 * F.H)
        T.eq("dst.spring.wall9h", ChronoUnit.MINUTES.between(LocalDateTime.parse("2026-03-07T21:45"),
            Instant.ofEpochMilli(s1).atZone(LA).toLocalDateTime()), 9 * 60L)
        val s2 = F.at("2026-03-08T10:00")
        T.eq("dst.spring.bed0100pst", plan(s2, F.at("2026-03-07T20:00")), at(F.at("2026-03-08T00:45"), F.at("2026-03-08T01:00"), s2))
        val s3 = F.at("2026-03-08T11:00")
        T.eq("dst.spring.bed.at.transition", plan(s3, F.at("2026-03-07T20:00")), at(F.at("2026-03-08T01:45"), F.at("2026-03-08T03:00"), s3))
        val s4 = F.at("2026-03-08T13:30")
        T.eq("dst.spring.daytime0530", plan(s4, F.at("2026-03-07T20:00")), none(Reason.DAYTIME, F.at("2026-03-08T05:30"), s4))
        val s5 = F.at("2026-03-08T12:59")
        T.eq("dst.spring.0459.ok", plan(s5, F.at("2026-03-07T20:00")), at(F.at("2026-03-08T04:44"), F.at("2026-03-08T04:59"), s5))
        val s6 = F.at("2026-03-08T13:00")
        T.eq("dst.spring.0500.daytime", plan(s6, F.at("2026-03-07T20:00")), none(Reason.DAYTIME, F.at("2026-03-08T05:00"), s6))

        val f1 = F.at("2026-11-01T06:45")   // PST
        val q1 = plan(f1, F.at("2026-10-31T12:00"))
        T.eq("dst.fall.0645", q1, at(F.at("2026-10-31T23:30"), F.at("2026-10-31T23:45"), f1))
        T.eq("dst.fall.real8h", f1 - (q1 as Plan.At).bedtimeMs, 8 * F.H)
        T.eq("dst.fall.wall7h", ChronoUnit.MINUTES.between(LocalDateTime.parse("2026-10-31T23:45"),
            Instant.ofEpochMilli(f1).atZone(LA).toLocalDateTime()), 7 * 60L)
        val f2 = F.at("2026-11-01T09:00")
        T.eq("dst.fall.bed.second0100", plan(f2, F.at("2026-10-31T20:00")),
            at(F.atOffset("2026-11-01T01:45", -7), F.atOffset("2026-11-01T01:00", -8), f2))
        val f3 = F.at("2026-11-01T08:00")
        T.eq("dst.fall.bed.first0100", plan(f3, F.at("2026-10-31T20:00")),
            at(F.at("2026-11-01T00:45"), F.atOffset("2026-11-01T01:00", -7), f3))
        T.eq("dst.fall.overlap.helper", F.at("2026-11-01T01:30", later = true) - F.at("2026-11-01T01:30"), F.H)
        val f4 = F.at("2026-11-02T06:45")
        T.eq("dst.fall.next.day", plan(f4, F.at("2026-11-01T12:00")), at(F.at("2026-11-01T22:30"), F.at("2026-11-01T22:45"), f4))
        val f5 = F.at("2026-11-01T12:59")
        T.eq("dst.fall.0459.ok", plan(f5, F.at("2026-10-31T20:00")), at(F.at("2026-11-01T04:44"), F.at("2026-11-01T04:59"), f5))
        val f6 = F.at("2026-11-01T13:00")
        T.eq("dst.fall.0500.daytime", plan(f6, F.at("2026-10-31T20:00")), none(Reason.DAYTIME, F.at("2026-11-01T05:00"), f6))
        // remind-now across the overlap: it is 01:50 PDT (first pass), remind was 01:45 PDT, bedtime 01:00 PST later
        val n = F.atOffset("2026-11-01T01:50", -7)
        T.eq("dst.fall.catchup.in.overlap", plan(f2, n), Plan.At(n, F.atOffset("2026-11-01T01:00", -8), f2, F.key(1, f2), true))

        val l1 = F.at("2026-04-05T06:45", LH)   // Lord Howe: +11 -> +10:30 at 02:00 on Apr 5 2026
        T.eq("dst.lordhowe.april", plan(l1, F.at("2026-04-04T12:00", LH), LH),
            at(F.at("2026-04-04T23:00", LH), F.at("2026-04-04T23:15", LH), l1))
        val l2 = F.at("2026-10-04T06:45", LH)   // +10:30 -> +11 on Oct 4 2026
        T.eq("dst.lordhowe.october", plan(l2, F.at("2026-10-03T12:00", LH), LH),
            at(F.at("2026-10-03T22:00", LH), F.at("2026-10-03T22:15", LH), l2))
    }

    // ------------------------------------------------------------------ Asia/Taipei (+8, no DST)
    private fun taipei() {
        val r = F.at("2026-11-10T07:00", TPE)
        val n = F.at("2026-11-09T18:00", TPE)
        T.eq("tpe.basic", plan(r, n, TPE), at(F.at("2026-11-09T22:45", TPE), F.at("2026-11-09T23:00", TPE), r))
        T.eq("tpe.goal6.lead0", plan(r, n, TPE, goal = 360, lead = 0), at(F.at("2026-11-10T01:00", TPE), F.at("2026-11-10T01:00", TPE), r))
        T.eq("tpe.goal10.lead60", plan(r, n, TPE, goal = 600, lead = 60), at(F.at("2026-11-09T20:00", TPE), F.at("2026-11-09T21:00", TPE), r))
        val b1 = F.at("2026-11-10T12:59", TPE)
        T.eq("tpe.0459.ok", plan(b1, n, TPE), at(F.at("2026-11-10T04:44", TPE), F.at("2026-11-10T04:59", TPE), b1))
        val b2 = F.at("2026-11-10T13:00", TPE)
        T.eq("tpe.0500.daytime", plan(b2, n, TPE), none(Reason.DAYTIME, F.at("2026-11-10T05:00", TPE), b2))
        val b3 = F.at("2026-11-11T01:59", TPE)
        T.eq("tpe.1759.daytime", plan(b3, n, TPE), none(Reason.DAYTIME, F.at("2026-11-10T17:59", TPE), b3))
        val b4 = F.at("2026-11-11T02:00", TPE)
        T.eq("tpe.1800.ok", plan(b4, F.at("2026-11-10T12:00", TPE), TPE), at(F.at("2026-11-10T17:45", TPE), F.at("2026-11-10T18:00", TPE), b4))
        // the zone decides: LA 06:45 PST = Taipei 22:45 -> bedtime 14:45 Taipei = daytime
        T.eq("tpe.zone.decides", plan(R, N0, TPE), none(Reason.DAYTIME, F.at("2026-11-09T22:45"), R))
        T.eq("tpe.same.instant.bed", F.at("2026-11-09T22:45"), F.at("2026-11-10T14:45", TPE))
    }

    // ------------------------------------------------------------------ 05:00 / 18:00 boundaries (LA)
    private fun boundaries() {
        val n = F.at("2026-11-09T12:00")
        val a0030 = F.at("2026-11-10T00:30")
        T.eq("bound.alarm0030.bed1630.daytime", plan(a0030, n), none(Reason.DAYTIME, F.at("2026-11-09T16:30"), a0030))
        val a1259 = F.at("2026-11-10T12:59")
        T.eq("bound.0459.ok", plan(a1259, n), at(F.at("2026-11-10T04:44"), F.at("2026-11-10T04:59"), a1259))
        val a1300 = F.at("2026-11-10T13:00")
        T.eq("bound.0500.daytime", plan(a1300, n), none(Reason.DAYTIME, F.at("2026-11-10T05:00"), a1300))
        val a0159 = F.at("2026-11-11T01:59")
        T.eq("bound.1759.daytime", plan(a0159, n), none(Reason.DAYTIME, F.at("2026-11-10T17:59"), a0159))
        val a0200 = F.at("2026-11-11T02:00")
        T.eq("bound.1800.ok", plan(a0200, F.at("2026-11-10T12:00")), at(F.at("2026-11-10T17:45"), F.at("2026-11-10T18:00"), a0200))
        val g6a = F.at("2026-11-10T11:00")
        T.eq("bound.goal6.0500.daytime", plan(g6a, n, goal = 360), none(Reason.DAYTIME, F.at("2026-11-10T05:00"), g6a))
        val g6b = F.at("2026-11-10T10:59")
        T.eq("bound.goal6.0459.ok", plan(g6b, n, goal = 360), at(F.at("2026-11-10T04:44"), F.at("2026-11-10T04:59"), g6b))
        val g10a = F.at("2026-11-11T04:00")
        T.eq("bound.goal10.1800.ok", plan(g10a, F.at("2026-11-10T12:00"), goal = 600), at(F.at("2026-11-10T17:45"), F.at("2026-11-10T18:00"), g10a))
        val g10b = F.at("2026-11-11T03:59")
        T.eq("bound.goal10.1759.daytime", plan(g10b, F.at("2026-11-10T12:00"), goal = 600), none(Reason.DAYTIME, F.at("2026-11-10T17:59"), g10b))
        // remind may fall in the daytime; only the BEDTIME decides (18:00 bedtime, lead 60 -> remind 17:00)
        T.eq("bound.1800.lead60.remind1700", plan(a0200, F.at("2026-11-10T12:00"), lead = 60), at(F.at("2026-11-10T17:00"), F.at("2026-11-10T18:00"), a0200))
        val k1 = F.at("2026-11-10T13:00", KOL)
        T.eq("bound.kolkata.0500.daytime", plan(k1, F.at("2026-11-09T12:00", KOL), KOL), none(Reason.DAYTIME, F.at("2026-11-10T05:00", KOL), k1))
        val k2 = F.at("2026-11-10T12:59", KOL)
        T.eq("bound.kolkata.0459.ok", plan(k2, F.at("2026-11-09T12:00", KOL), KOL), at(F.at("2026-11-10T04:44", KOL), F.at("2026-11-10T04:59", KOL), k2))
        T.eq("bound.isDaytime.0500", BedtimePlan.isDaytime(F.at("2026-11-10T05:00"), LA), true)
        T.eq("bound.isDaytime.0459.999", BedtimePlan.isDaytime(F.at("2026-11-10T05:00") - 1, LA), false)
        T.eq("bound.isDaytime.1759.999", BedtimePlan.isDaytime(F.at("2026-11-10T18:00") - 1, LA), true)
        T.eq("bound.isDaytime.1800", BedtimePlan.isDaytime(F.at("2026-11-10T18:00"), LA), false)
        T.eq("bound.isDaytime.midnight", BedtimePlan.isDaytime(F.at("2026-11-10T00:00"), LA), false)
        T.eq("bound.isDaytime.noon", BedtimePlan.isDaytime(F.at("2026-11-10T12:00"), LA), true)
    }

    // ------------------------------------------------------------------ remind-now rule + PAST (ring R: bed 22:45, remind 22:30)
    private fun remindNow() {
        val bed = F.at("2026-11-09T22:45"); val rem = F.at("2026-11-09T22:30")
        T.eq("now.remind.minus1ms", plan(R, rem - 1), at(rem, bed, R))
        T.eq("now.at.remind.catchup", plan(R, rem), Plan.At(rem, bed, R, F.key(1, R), true))
        val odd = rem + 7 * F.MIN + 13_500
        T.eq("now.mid.window.catchup.exact.now", plan(R, odd), Plan.At(odd, bed, R, F.key(1, R), true))
        T.eq("now.bed.minus1ms.catchup", plan(R, bed - 1), Plan.At(bed - 1, bed, R, F.key(1, R), true))
        T.eq("now.at.bed.catchup", plan(R, bed), Plan.At(bed, bed, R, F.key(1, R), true))
        T.eq("now.grace.last.ms.catchup", plan(R, bed + 30 * F.MIN - 1), Plan.At(bed + 30 * F.MIN - 1, bed, R, F.key(1, R), true))
        T.eq("now.grace.end.past", plan(R, bed + 30 * F.MIN), none(Reason.PAST, bed, R))
        T.eq("now.ring.minus1min.past", plan(R, R - F.MIN), none(Reason.PAST, bed, R))
        T.eq("now.at.ring.past", plan(R, R), none(Reason.PAST, bed, R))
        T.eq("now.after.ring.past", plan(R, R + 2 * F.H), none(Reason.PAST, bed, R))
        val late0 = bed + 3 * F.MIN   // lead 0: the 5-min window delivered 3 min after bedtime
        T.eq("now.lead0.late.window.catchup", plan(R, late0, lead = 0), Plan.At(late0, bed, R, F.key(1, R), true))
        val n60 = bed - 45 * F.MIN    // lead 60: remind 21:45, now 22:00
        T.eq("now.lead60.catchup", plan(R, n60, lead = 60), Plan.At(n60, bed, R, F.key(1, R), true))
        T.eq("now.lead60.before", plan(R, bed - 61 * F.MIN, lead = 60), at(bed - 60 * F.MIN, bed, R))
    }

    // ------------------------------------------------------------------ Not tonight (dismissedKey)
    private fun dismissed() {
        val bed = F.at("2026-11-09T22:45"); val rem = F.at("2026-11-09T22:30")
        val k = F.key(1, R)
        T.eq("dis.same.key", plan(R, N0, dismissed = k), none(Reason.DISMISSED, bed, R))
        T.eq("dis.yesterday.key", plan(R, N0, dismissed = F.key(1, R - 24 * F.H)), at(rem, bed, R))
        T.eq("dis.edited.alarm.new.key", plan(R, N0, dismissed = F.key(1, R - 15 * F.MIN)), at(rem, bed, R))
        T.eq("dis.other.alarm", plan(R, N0, dismissed = F.key(2, R)), at(rem, bed, R))
        T.eq("dis.in.catchup.window", plan(R, rem + F.MIN, dismissed = k), none(Reason.DISMISSED, bed, R))
        T.eq("dis.past.wins", plan(R, bed + 31 * F.MIN, dismissed = k), none(Reason.PAST, bed, R))
        val d = F.at("2026-11-10T13:00")
        T.eq("dis.daytime.wins", plan(d, N0, dismissed = F.key(1, d)), none(Reason.DAYTIME, F.at("2026-11-10T05:00"), d))
        T.eq("dis.empty.string.never.matches.null.key", plan(R, N0, key = null, dismissed = ""), none(Reason.NO_ALARM))
    }

    // ------------------------------------------------------------------ OFF / NO_ALARM / NOT_ELIGIBLE precedence
    private fun reasons() {
        T.eq("why.off", plan(R, N0, enabled = false), none(Reason.OFF))
        T.eq("why.off.beats.no.alarm", plan(null, N0, enabled = false), none(Reason.OFF))
        T.eq("why.no.alarm", plan(null, N0), none(Reason.NO_ALARM))
        T.eq("why.no.key", plan(R, N0, key = null), none(Reason.NO_ALARM))
        T.eq("why.not.eligible", plan(R, N0, eligible = false), none(Reason.NOT_ELIGIBLE, 0, R))
        T.eq("why.no.alarm.beats.not.eligible", plan(null, N0, eligible = false), none(Reason.NO_ALARM))
        val d = F.at("2026-11-10T13:00")
        T.eq("why.not.eligible.beats.daytime", plan(d, N0, eligible = false), none(Reason.NOT_ELIGIBLE, 0, d))
        T.eq("why.not.eligible.beats.past", plan(R, R + F.H, eligible = false), none(Reason.NOT_ELIGIBLE, 0, R))
        T.eq("why.off.beats.everything", plan(R, R + F.H, eligible = false, enabled = false, dismissed = F.key(1, R)), none(Reason.OFF))
    }

    // ------------------------------------------------------------------ value snapping
    private fun snap() {
        for ((v, e) in listOf(0 to 360, 359 to 360, 360 to 360, 374 to 360, 375 to 390, 389 to 390, 465 to 480, 480 to 480,
            599 to 600, 600 to 600, 601 to 600, Int.MAX_VALUE to 600, Int.MIN_VALUE to 360, -30 to 360))
            T.eq("snap.goal.$v", BedtimePlan.snapGoal(v), e)
        for ((v, e) in listOf(Int.MIN_VALUE to 0, -5 to 0, 0 to 0, 7 to 0, 8 to 15, 15 to 15, 22 to 15, 23 to 30, 30 to 30,
            44 to 30, 45 to 60, 60 to 60, 61 to 60, Int.MAX_VALUE to 60))
            T.eq("snap.lead.$v", BedtimePlan.snapLead(v), e)
        T.eq("snap.plan.goal465.is.480", plan(R, N0, goal = 465), plan(R, N0, goal = 480))
        T.eq("snap.plan.lead20.is.15", plan(R, N0, lead = 20), plan(R, N0, lead = 15))
        T.eq("snap.plan.goal9999.is.600", plan(R, N0, goal = 9999), plan(R, N0, goal = 600))
        T.eq("snap.goals.list", BedtimePlan.goals(), listOf(360, 390, 420, 450, 480, 510, 540, 570, 600))
        T.eq("snap.leads.list", BedtimePlan.LEADS, listOf(0, 15, 30, 60))
        T.eq("snap.goalParts.450", BedtimePlan.goalParts(450), 7 to 30)
        T.eq("snap.goalParts.480", BedtimePlan.goalParts(480), 8 to 0)
        T.eq("snap.goalParts.unsnapped.599", BedtimePlan.goalParts(599), 10 to 0)
        T.eq("snap.defaults", listOf(BedtimePlan.GOAL_DEFAULT, BedtimePlan.LEAD_DEFAULT), listOf(480, 15))
    }

    // ------------------------------------------------------------------ armAt / postNow / keepPosted / minutesLeft
    private fun helpers() {
        val k = F.key(1, R)
        val fut = plan(R, N0)
        val rem = F.at("2026-11-09T22:30")
        val cu = plan(R, rem + F.MIN)
        val no = plan(null, N0)
        T.eq("arm.future", BedtimePlan.armAt(fut, null, N0), rem)
        T.eq("arm.future.other.posted", BedtimePlan.armAt(fut, F.key(1, R - 24 * F.H), N0), rem)
        T.eq("arm.future.already.posted", BedtimePlan.armAt(fut, k, N0), null)
        T.eq("arm.catchup.never.armed", BedtimePlan.armAt(cu, null, rem + F.MIN), null)
        T.eq("arm.none", BedtimePlan.armAt(no, null, N0), null)
        T.eq("post.catchup", BedtimePlan.postNow(cu, null, rem + F.MIN), true)
        T.eq("post.catchup.other.posted", BedtimePlan.postNow(cu, F.key(1, R - 24 * F.H), rem + F.MIN), true)
        T.eq("post.catchup.once", BedtimePlan.postNow(cu, k, rem + F.MIN), false)
        T.eq("post.future.no", BedtimePlan.postNow(fut, null, N0), false)
        T.eq("post.none.no", BedtimePlan.postNow(no, null, N0), false)
        T.eq("post.future.reached", BedtimePlan.postNow(fut, null, rem), true)
        fun keep(en: Boolean = true, el: Boolean = true, next: String? = k, ring: Long? = R, posted: String? = k,
                 dis: String? = null, now: Long = rem + F.MIN) = BedtimePlan.keepPosted(en, el, next, ring, posted, dis, now)
        T.eq("keep.yes", keep(), true)
        T.eq("keep.switch.off", keep(en = false), false)
        T.eq("keep.ineligible", keep(el = false), false)
        T.eq("keep.alarm.edited", keep(next = F.key(1, R + 15 * F.MIN)), false)
        T.eq("keep.no.alarm", keep(next = null, ring = null), false)
        T.eq("keep.not.tonight", keep(dis = k), false)
        T.eq("keep.rang", keep(now = R), false)
        T.eq("keep.nothing.posted", keep(posted = null), false)
        T.eq("keep.after.bedtime.until.ring", keep(now = R - F.MIN), true)
        T.eq("left.15min", BedtimePlan.minutesLeft(rem + 15 * F.MIN, rem), 15)
        T.eq("left.14m59s", BedtimePlan.minutesLeft(rem + 15 * F.MIN - 1_000, rem), 15)
        T.eq("left.30s", BedtimePlan.minutesLeft(rem + 30_000, rem), 1)
        T.eq("left.1ms", BedtimePlan.minutesLeft(rem + 1, rem), 1)
        T.eq("left.zero", BedtimePlan.minutesLeft(rem, rem), 0)
        T.eq("left.negative", BedtimePlan.minutesLeft(rem - 5 * F.MIN, rem), 0)
        T.eq("left.60min", BedtimePlan.minutesLeft(rem + 60 * F.MIN, rem), 60)
    }

    // ------------------------------------------------------------------ which night (preview wording)
    private fun night() {
        val mon14 = F.at("2026-11-09T14:00")
        T.eq("night.tonight", BedtimePlan.nightOffset(F.at("2026-11-09T22:45"), mon14, LA), 0L)
        T.eq("night.after.midnight.is.tonight", BedtimePlan.nightOffset(F.at("2026-11-10T00:30"), mon14, LA), 0L)
        T.eq("night.still.up.0010", BedtimePlan.nightOffset(F.at("2026-11-10T00:45"), F.at("2026-11-10T00:10"), LA), 0L)
        T.eq("night.tomorrow", BedtimePlan.nightOffset(F.at("2026-11-10T22:45"), mon14, LA), 1L)
        T.eq("night.0300.same.day.is.tonight", BedtimePlan.nightOffset(F.at("2026-11-10T22:45"), F.at("2026-11-10T03:00"), LA), 0L)
        T.eq("night.weekend", BedtimePlan.nightOffset(F.at("2026-11-15T23:30"), F.at("2026-11-13T15:00"), LA), 2L)
        T.eq("night.week.out", BedtimePlan.nightOffset(F.at("2026-11-17T01:00"), mon14, LA), 7L)
        T.eq("night.weekday.sunday", BedtimePlan.nightWeekday(F.at("2026-11-15T23:30"), LA), DayOfWeek.SUNDAY)
        T.eq("night.weekday.after.midnight", BedtimePlan.nightWeekday(F.at("2026-11-16T00:30"), LA), DayOfWeek.SUNDAY)
        T.eq("night.weekday.0459", BedtimePlan.nightWeekday(F.at("2026-11-16T04:59"), LA), DayOfWeek.SUNDAY)
        T.eq("night.dst.fall.0100.second", BedtimePlan.nightOf(F.atOffset("2026-11-01T01:00", -8), LA).toString(), "2026-10-31")
        T.eq("night.dst.spring.0300", BedtimePlan.nightOf(F.at("2026-03-08T03:00"), LA).toString(), "2026-03-07")
    }
}
