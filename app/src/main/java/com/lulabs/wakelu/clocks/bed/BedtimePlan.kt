package com.lulabs.wakelu.clocks.bed

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * Wakelu 0.4 "Clocks" (lane X): the Bedtime reminder's whole decision, PURE (no android.*; JVM-tested by
 * tools/clocks_bed_test.sh against a brute-force minute-scan oracle). Spec: DECISIONS.md D-X1.
 *
 *   bedtime = ring - sleep goal      (instant arithmetic: 8 h of real sleep, also across a DST change)
 *   remind  = bedtime - lead         (lead 0 / 15 / 30 / 60 min)
 *
 * Reasons, checked in this order (the first that applies wins):
 *   OFF           the switch is off (default)
 *   NO_ALARM      nothing rings
 *   NOT_ELIGIBLE  the next ring is not the MAIN ring of a real alarm (snooze, series, wake-up check, test alarm)
 *   DAYTIME       bedtime's local time is 05:00-17:59 (a daytime / nap alarm: an evening bedtime makes no sense)
 *   PAST          now >= bedtime + GRACE (30 min): too late to be useful, nothing is posted
 *   DISMISSED     "Not tonight" was pressed for this very ring (key "alarmId@ringAt": an edited alarm = a new key)
 * Otherwise At(remindAt):
 *   remind > now  -> remindAt = remind (armed as ONE inexact non-wakeup RTC window of 5 min)
 *   remind <= now -> remindAt = now, catchUp = true: the REMIND-NOW rule. The reminder is due (switch turned on late,
 *                    an earlier evening alarm kept the plan on another ring until it rang, the phone was asleep when the
 *                    non-wakeup window opened, a reboot): post it NOW, once - "once" = the caller's lastPostedKey.
 *   Why GRACE instead of "bedtime > now": the window is non-wakeup + inexact, so it can be delivered after bedtime
 *   (lead 0 always fires at or after bedtime); a late nudge is still useful for half an hour, after that it is noise.
 */
object BedtimePlan {
    const val MINUTE = 60_000L
    const val GOAL_MIN = 360
    const val GOAL_MAX = 600
    const val GOAL_STEP = 30
    const val GOAL_DEFAULT = 480
    val LEADS: List<Int> = listOf(0, 15, 30, 60)
    const val LEAD_DEFAULT = 15
    /** Daytime = local [DAY_FROM_HOUR]:00 .. [DAY_UNTIL_HOUR]:00 (exclusive): 05:00-17:59. */
    const val DAY_FROM_HOUR = 5
    const val DAY_UNTIL_HOUR = 18
    /** A due reminder is still posted until bedtime + GRACE_MS. */
    const val GRACE_MS = 30 * MINUTE
    /** AlarmManager.setWindow length (inexact, non-wakeup). */
    const val WINDOW_MS = 5 * MINUTE

    enum class Reason { OFF, NO_ALARM, NOT_ELIGIBLE, DAYTIME, PAST, DISMISSED }

    sealed class Plan {
        /** Remind at [remindAtMs] (= now when [catchUp]) for the ring [ringKey] at [ringAtMs]; bedtime [bedtimeMs]. */
        data class At(val remindAtMs: Long, val bedtimeMs: Long, val ringAtMs: Long, val ringKey: String,
                      val catchUp: Boolean = false) : Plan()

        /** No reminder. [bedtimeMs] / [ringAtMs] are 0 when unknown (OFF, NO_ALARM; NOT_ELIGIBLE has only the ring). */
        data class None(val reason: Reason, val bedtimeMs: Long = 0, val ringAtMs: Long = 0) : Plan()
    }

    /** Nearest allowed sleep goal (360..600 in 30-min steps; a tie goes up). */
    fun snapGoal(v: Int): Int {
        val c = v.coerceIn(GOAL_MIN, GOAL_MAX)
        return GOAL_MIN + ((c - GOAL_MIN + GOAL_STEP / 2) / GOAL_STEP) * GOAL_STEP
    }

    /** Nearest allowed lead (0/15/30/60; a tie goes up, e.g. 45 -> 60). */
    fun snapLead(v: Int): Int {
        var best = LEADS[0]
        for (l in LEADS) if (Math.abs(v.toLong() - l) <= Math.abs(v.toLong() - best)) best = l
        return best
    }

    /** True when the local time of [ms] in [zone] is 05:00-17:59. */
    fun isDaytime(ms: Long, zone: ZoneId): Boolean =
        Instant.ofEpochMilli(ms).atZone(zone).hour.let { it >= DAY_FROM_HOUR && it < DAY_UNTIL_HOUR }

    /**
     * The plan for the next ring. [nextRingAtMs] / [ringKey]: the earliest ring (null = nothing rings); [eligible]:
     * it is a MAIN ring of a non-test alarm. [goalMin] / [leadMin] are snapped to the allowed values.
     */
    fun plan(nextRingAtMs: Long?, ringKey: String?, eligible: Boolean, nowMs: Long, zone: ZoneId,
             goalMin: Int, leadMin: Int, dismissedKey: String?, enabled: Boolean): Plan {
        if (!enabled) return Plan.None(Reason.OFF)
        if (nextRingAtMs == null || ringKey == null) return Plan.None(Reason.NO_ALARM)
        val ring = nextRingAtMs
        if (!eligible) return Plan.None(Reason.NOT_ELIGIBLE, 0, ring)
        val bed = ring - snapGoal(goalMin) * MINUTE
        val remind = bed - snapLead(leadMin) * MINUTE
        if (isDaytime(bed, zone)) return Plan.None(Reason.DAYTIME, bed, ring)
        if (nowMs >= bed + GRACE_MS) return Plan.None(Reason.PAST, bed, ring)
        if (dismissedKey != null && dismissedKey == ringKey) return Plan.None(Reason.DISMISSED, bed, ring)
        return if (remind <= nowMs) Plan.At(nowMs, bed, ring, ringKey, catchUp = true)
        else Plan.At(remind, bed, ring, ringKey)
    }

    /** Post right now: a due plan whose ring has not had its reminder yet. */
    fun postNow(p: Plan, lastPostedKey: String?, nowMs: Long): Boolean =
        p is Plan.At && p.ringKey != lastPostedKey && p.remindAtMs <= nowMs

    /** The instant to arm the window at, or null = cancel (no plan, already posted for this ring, or due now). */
    fun armAt(p: Plan, lastPostedKey: String?, nowMs: Long): Long? =
        if (p is Plan.At && p.ringKey != lastPostedKey && p.remindAtMs > nowMs) p.remindAtMs else null

    /**
     * A posted reminder (for ring [postedKey]) stays only while it is still about the ring it was posted for: switch
     * on, not dismissed, and
     *  - the next ring is eligible: it must be that very ring, still ahead (an earlier MAIN alarm added since takes
     *    over the plan, so the old reminder goes);
     *  - the next ring is NOT eligible (a test alarm, a snooze / repeat ring / wake-up check of another alarm, or
     *    nothing at all) - fix1 R1-N5: it stays while the posted ring is still its non-test alarm's pending MAIN ring
     *    and still ahead ([postedPendingAtMs], from [postedPendingAt]; null = gone or changed). Before fix1 a test
     *    alarm armed at 22:30 removed the reminder for good.
     * Anything else (alarm edited / off / deleted, it rang, switch off, Not tonight) removes it - the "never stray"
     * rule. Its own timeout also ends it at the ring time.
     */
    fun keepPosted(enabled: Boolean, eligible: Boolean, nextKey: String?, nextRingAtMs: Long?, postedKey: String?,
                   dismissedKey: String?, nowMs: Long, postedPendingAtMs: Long? = null): Boolean {
        if (!enabled || postedKey == null || dismissedKey == postedKey) return false
        if (eligible) return nextKey == postedKey && nextRingAtMs != null && nowMs < nextRingAtMs
        return postedPendingAtMs != null && nowMs < postedPendingAtMs
    }

    /** One alarm's pending (next) ring, as [postedPendingAt] sees it: key "alarmId@ringAt", instant, MAIN?, test alarm? */
    data class Pending(val key: String, val atMs: Long, val main: Boolean, val test: Boolean)

    /**
     * fix1 R1-N5: the instant of ring [postedKey] while it is still some non-test alarm's pending MAIN ring (same key =
     * same alarm, same instant: an edited, skipped, dismissed-early, deleted or switched-off alarm no longer matches);
     * null otherwise. [pending] = every alarm's pending ring (Bedtime.arm builds it from the engine, only when needed).
     */
    fun postedPendingAt(postedKey: String?, pending: List<Pending>): Long? {
        if (postedKey == null) return null
        for (p in pending) if (p.key == postedKey && p.main && !p.test) return p.atMs
        return null
    }

    /** Notification title: minutes left until bedtime (rounded up), or 0 = "Time for bed" (bedtime reached). */
    fun minutesLeft(bedtimeMs: Long, nowMs: Long): Int {
        val d = bedtimeMs - nowMs
        if (d <= 0) return 0
        return ((d + MINUTE - 1) / MINUTE).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Which night [bedtimeMs] belongs to, relative to today (preview wording): 0 = tonight (also any bedtime still
     * ahead whose night started yesterday, e.g. 00:45 when it is 00:10), 1 = tomorrow night, n = in n days. A
     * bedtime after midnight (00:00-04:59) belongs to the evening before.
     */
    fun nightOffset(bedtimeMs: Long, nowMs: Long, zone: ZoneId): Long {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(today, nightOf(bedtimeMs, zone)).coerceAtLeast(0)
    }

    /** The evening date a bedtime belongs to (local time minus 5 h). */
    fun nightOf(bedtimeMs: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(bedtimeMs).atZone(zone).toLocalDateTime().minusHours(DAY_FROM_HOUR.toLong()).toLocalDate()

    fun nightWeekday(bedtimeMs: Long, zone: ZoneId): DayOfWeek = nightOf(bedtimeMs, zone).dayOfWeek

    /** Sleep goal split for display: (hours, minutes). */
    fun goalParts(goalMin: Int): Pair<Int, Int> = snapGoal(goalMin).let { it / 60 to it % 60 }

    /** Every allowed goal, ascending (the settings list). */
    fun goals(): List<Int> = (GOAL_MIN..GOAL_MAX step GOAL_STEP).toList()
}
