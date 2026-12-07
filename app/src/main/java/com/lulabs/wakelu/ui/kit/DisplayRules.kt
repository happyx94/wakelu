package com.lulabs.wakelu.ui.kit

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Series
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu 0.1.1 (lane A2): PURE display rules (java.time + engine only, no android.*), JVM-tested in
 * App2Test.kt. util/Fmt.kt (and through it the widgets), the editor and the alarm-intent code
 * call these, so every "rings in …" countdown and every one-off day label in the app follows ONE rule.
 */
object DisplayRules {
    /**
     * A countdown split for display. FLOORED: it never says more time than is left (QA V4-N1: 23 h 59 min used to
     * round up to "1 day"). [underMinute] = less than a minute left (callers say "in under a minute", never "0 min").
     * Under 24 h: days = 0 and hours/minutes are exact whole units. From 24 h on: days + hours (minutes = 0, dropped).
     */
    data class Countdown(val days: Long, val hours: Long, val minutes: Long, val underMinute: Boolean)

    fun countdown(deltaMs: Long): Countdown {
        if (deltaMs < 60_000L) return Countdown(0L, 0L, 0L, true)
        val mins = deltaMs / 60_000L
        val h = mins / 60L
        return if (h >= 24L) Countdown(h / 24L, h % 24L, 0L, false) else Countdown(0L, h, mins % 60L, false)
    }

    /** True when [date] at [hour]:[minute] in [zone] (the engine's instant rule, DST included) is after [nowMs]. */
    fun dateAhead(date: LocalDate, hour: Int, minute: Int, nowMs: Long, zone: ZoneId): Boolean =
        Engine.instantFor(date, hour, minute, zone) > nowMs

    /** The day a one-off with no (usable) date would ring if switched on at [nowMs] (it rings at the first h:mm strictly
     *  after the moment it is switched on): today when its h:mm is still ahead today, else tomorrow. */
    fun dayIfSwitchedOn(hour: Int, minute: Int, nowMs: Long, zone: ZoneId): LocalDate {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return if (dateAhead(today, hour, minute, nowMs, zone)) today else today.plusDays(1)
    }

    /**
     * THE one-off day-label rule (QA V3-N2: an off one-off used to flip 今天 → 僅一次). A one-off's label is
     *  1. its set [date] while that date's ring is still ahead;
     *  2. otherwise the local date of [nextRingMs] (pass the ring's occurrence) when it has one (on, snoozed, …) —
     *     0.2 (lane L0-E, R3-N7): never before today: a ring still pending belongs to today or later, so a snooze /
     *     series / wake-up check ring of yesterday's occurrence (snoozed past midnight) is labelled today, not yesterday;
     *  3. otherwise the day it would ring if switched on now ([dayIfSwitchedOn]).
     * Never "Once": switched off, the label is the same day it shows while on.
     */
    fun oneOffDate(hour: Int, minute: Int, date: LocalDate?, nextRingMs: Long?, nowMs: Long, zone: ZoneId): LocalDate = when {
        date != null && dateAhead(date, hour, minute, nowMs, zone) -> date
        nextRingMs != null -> maxOf(Instant.ofEpochMilli(nextRingMs).atZone(zone).toLocalDate(), Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
        else -> dayIfSwitchedOn(hour, minute, nowMs, zone)
    }

    /**
     * 0.2.0 fix lane F5 (emulator QA BUG E6): what a row shows as its time, and the instant its day word names, so the
     * two always describe the SAME instant. [at] = that instant (null = the row has no ring: off, or its group is off;
     * it shows the set time and the off-row day rule, [oneOffDate] with no ring). [hour]:[minute] = the wall-clock time
     * of [at] — 0.2.0 fix lane F6 (R5-delta2 N4): also in a DST gap, where the ring really happens at the gap's end
     * (a 2:30 AM alarm on the spring-forward day rings at 3:00 AM and every surface says "3:00 AM": rows, the app
     * card, the Next widget, the Alarms widget header and the Skip / Undo action alike); an Every-N-hours feed: "1:00 AM".
     */
    data class Shown(val at: Long?, val hour: Int, val minute: Int)

    /**
     * THE row time rule (F5, E6). [n] = the alarm's pending ring, or null when the row is off (alarm or group off).
     *  - A MAIN ring, and an Every-N-hours feed (a SERIES ring of an HOURLY series: a ring of its own, so "1:00 AM ·
     *    Tomorrow", never the night's "10:00 PM" with the feed's day), are shown at the ring itself.
     *  - [labelled] = the row draws a state line that names a pending snooze / wake-up check / "then N more" ring (the
     *    app's alarm card and the Alarms widget rows: "6:00 AM · Snoozed until 6:25 AM"). Such a ring is shown at the
     *    ring it belongs to — the occurrence (the set time), or for an Every-N-hours alarm the feed it came from — while
     *    that is today or later; one of an earlier day (snoozed / a series past midnight) is shown at [n].at, so the
     *    row never says "11:55 PM · Today" for last night's 11:55 PM.
     *  - Not [labelled] (the Next alarm widget, the Clock widget's alarm lines and its "⏰" line): always [n].at, the
     *    instant that will ring.
     * The instant shown is always [n].at or a scheduled ring of [n]'s occurrence, and never before today.
     */
    fun shown(a: Alarm, n: Ring?, nowMs: Long, zone: ZoneId, labelled: Boolean = true): Shown {
        if (n == null) return Shown(null, a.hour, a.minute)
        var x = n.at
        if (labelled && n.kind != RingKind.MAIN) {
            val anchor = if (hourly(a)) Engine.seriesRings(a, n.occurrence).lastOrNull { it <= n.at } ?: n.occurrence
                else n.occurrence
            if (!localDate(anchor, zone).isBefore(localDate(nowMs, zone))) x = anchor
        }
        return shownAt(a, x, zone)
    }

    /** F5: [a] shown at the explicit instant [at] (the Next widget's skipped or held ring, the Skip / Undo action, and
     *  since F6 the Alarms widget header): the wall clock of [at]. F6 (R5-delta2 N4): F5 showed the set time when [at]
     *  was that time's [Engine.instantFor] — identical except in a DST gap, where the header (wall clock) then said
     *  "3:00 AM" while the rows and the Next widget said "2:30" for the same ring; the ring really happens at 3:00 AM,
     *  so that is what every surface now shows (no extra text). [a] stays for callers (the set time is the row's own
     *  business when it has no ring: [shown] with n = null). */
    @Suppress("UNUSED_PARAMETER")
    fun shownAt(a: Alarm, at: Long, zone: ZoneId): Shown {
        val z = Instant.ofEpochMilli(at).atZone(zone)
        return Shown(at, z.hour, z.minute)
    }

    /** F5: the day a one-off row names for [s] ("Today" / "Tomorrow" / a date): the local date of [Shown.at], never
     *  before today (R3-N7); null when [s] has no instant (off rows keep [oneOffDate]). */
    fun shownDate(s: Shown, nowMs: Long, zone: ZoneId): LocalDate? =
        s.at?.let { maxOf(localDate(it, zone), localDate(nowMs, zone)) }

    private fun hourly(a: Alarm): Boolean = a.series?.let { it.style == Series.HOURLY && it.count > 0 } == true

    private fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /**
     * 0.1.1 (lane A3, R4-N4): the local day an alarm WOULD ring next if it (and its group) were switched on now — the
     * order of the Alarm tab's rows that have no ring (off, or in a group that is off), so 10:45 today comes before
     * 07:00 tomorrow instead of being sorted by time of day.
     *  - one-off ([days] == 0): [oneOffDate] with no ring = the day its card label already names (今天 / 明天 / date);
     *  - repeating: the first day from today — not before [pausedUntil] when that is after today — that is on [days]
     *    and whose h:mm is after [nowMs] (an active skip is ignored: it belongs to an occurrence, not to the order).
     */
    fun dayIfOn(hour: Int, minute: Int, days: Int, date: LocalDate?, pausedUntil: LocalDate?, nowMs: Long, zone: ZoneId): LocalDate {
        if (days == 0) return oneOffDate(hour, minute, date, null, nowMs, zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        var d = if (pausedUntil != null && pausedUntil.isAfter(today)) pausedUntil else today
        for (i in 0..7) {   // a matching weekday comes within 7 days of the first day whose h:mm is ahead
            if (Days.has(days, d.dayOfWeek) && dateAhead(d, hour, minute, nowMs, zone)) return d
            d = d.plusDays(1)
        }
        return d
    }

    /**
     * 0.1.1 (lane A3, R4-N4): the `tod` sort key ListOrder gives a row WITHOUT a ring (ListOrder sorts those rows by
     * `tod`, then id): minutes from today's local midnight to [dayIfOn] at h:mm, i.e. days ahead × 1440 + h × 60 + m.
     * Monotonic in the would-be ring for every row, and equal to the plain time of day for a row that would ring today.
     */
    fun offRank(hour: Int, minute: Int, days: Int, date: LocalDate?, pausedUntil: LocalDate?, nowMs: Long, zone: ZoneId): Int {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val ahead = java.time.temporal.ChronoUnit.DAYS.between(today, dayIfOn(hour, minute, days, date, pausedUntil, nowMs, zone))
        return (ahead.coerceIn(0L, 1_000_000L) * 1440L + hour * 60L + minute).toInt()
    }
}
