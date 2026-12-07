package com.lulabs.wakelu.ui.edit

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/* PURE draft logic for the edit screen (lane C2): what counts as a change, option lists, duration split. */
object EditLogic {
    val SNOOZE_INTERVALS = listOf(5, 10, 15, 30)
    /** -1 = unlimited (kept last). */
    val SNOOZE_REPEATS = listOf(3, 5, -1)
    val GRADUAL_SECS = listOf(0, 30, 60, 120, 300)
    val SERIES_INTERVALS = listOf(5, 10, 15)
    val SERIES_COUNTS = listOf(2, 3, 5)
    val DEFAULT_SERIES = Series(10, 3)
    const val LABEL_MAX = 40
    const val GROUP_NAME_MAX = 30

    /** [options] plus [current] when it is a value set elsewhere (intents, older versions), so a choice is never lost.
     *  -1 (unlimited) stays last. */
    fun withCurrent(options: List<Int>, current: Int): List<Int> {
        if (current in options) return options
        val plain = (options.filter { it >= 0 } + current).filter { it >= 0 }.sorted()
        return if (options.contains(-1) || current == -1) plain + (-1) else plain
    }

    /** Same timing fields the engine's onEdited looks at (hour, minute, days, date, series, off -> on). */
    fun timingChanged(old: Alarm, new: Alarm): Boolean =
        old.hour != new.hour || old.minute != new.minute || old.days != new.days || old.date != new.date ||
            old.series != new.series || (!old.enabled && new.enabled)

    /** Anything the user changed on this screen (for "Discard changes?"). [label] is the live text field.
     *  F13: the 0.2 rows too (wake-up check, sunrise, Skip days off) — a change to only those was dropped on Back with no
     *  question. App2Test (group f13-dirty) flips every editor field and classifies every Alarm field by reflection. */
    fun dirty(orig: Alarm, draft: Alarm, origLabel: String, label: String, pendingGroup: String?): Boolean =
        orig.hour != draft.hour || orig.minute != draft.minute || orig.days != draft.days || orig.date != draft.date ||
            orig.series != draft.series || orig.groupId != draft.groupId || orig.sound != draft.sound ||
            orig.volume != draft.volume || orig.vibrate != draft.vibrate ||
            orig.vibrationPattern != draft.vibrationPattern || orig.snoozeMin != draft.snoozeMin ||
            orig.snoozeMax != draft.snoozeMax || orig.gradualSec != draft.gradualSec ||
            orig.wakeCheckMin != draft.wakeCheckMin || orig.sunriseMin != draft.sunriseMin ||
            orig.skipDaysOff != draft.skipDaysOff ||
            origLabel != label || pendingGroup != null

    fun toggleDay(days: Int, d: DayOfWeek, on: Boolean): Int =
        (if (on) days or Days.bit(d) else days and Days.bit(d).inv()) and Days.EVERY_DAY

    /** Choosing days clears a specific date; choosing a date clears the days. */
    fun withDays(a: Alarm, days: Int): Alarm = a.copy(days = days and Days.EVERY_DAY, date = if (days != 0) null else a.date)
    fun withDate(a: Alarm, date: LocalDate?): Alarm = a.copy(date = date, days = if (date != null) 0 else a.days)

    /** A stored one-off whose set date can no longer ring opens as "next occurrence" instead. 0.1.1 (lane A3, R3-N4):
     *  the same rule as switching it on (SetAlarmRules.staleDate: that date's h:mm is not after now), so an off one-off
     *  dated today whose time has passed opens as the day its card names (tomorrow), not as a "won't ring" today.
     *  0.1.1 vc8 (lane A4, R5-S1): NOT for a [busy] one-off (SetAlarmRules.busyOneOff: ringing, a pending snooze or
     *  series ring, or a due main ring; the caller passes AlarmRepo.setAlarmBusy). Its date is today and still in use:
     *  clearing it made every Save — a label-only one too — a timing change (Engine.onEdited → rearmed), which dropped
     *  that snooze / series / ring. [busy] defaults to false (the vc7 rule) for callers that don't know. */
    fun normalizeLoaded(a: Alarm, nowMs: Long, zone: ZoneId, busy: Boolean = false): Alarm =
        if (!busy && com.lulabs.wakelu.alarm.SetAlarmRules.staleDate(a, nowMs, zone)) a.copy(date = null) else a

    /** vc8 (lane A4, R5-S1): the screen kept a busy one-off's date; once it is no longer [busy] (its ring / snooze /
     *  series ended while the editor was open), [normalizeLoaded] applies after all — to [orig] and, when the user
     *  hasn't changed the date or days, to [draft] too — so Save rings at the next h:mm, as for an idle one-off, instead
     *  of being refused as "won't ring". Returns the pair unchanged otherwise (busy, not stale, or already cleared). */
    fun renormalized(orig: Alarm, draft: Alarm, nowMs: Long, zone: ZoneId, busy: Boolean): Pair<Alarm, Alarm> {
        val o = normalizeLoaded(orig, nowMs, zone, busy)
        if (o == orig) return orig to draft
        val d = if (draft.date == orig.date && draft.days == orig.days) draft.copy(date = null) else draft
        return o to d
    }

    /** vc9 (R6-N1): a TIMING edit (h:mm / series) of a one-off whose kept date the user left alone clears that date when
     *  it is stale for the NEW h:mm, as vc7 did on load. A timing edit re-arms the alarm anyway (Engine.onEdited →
     *  rearmed), so keeping a busy one-off's date then protects nothing; an earlier h:mm then means tomorrow instead of
     *  "won't ring", and a later h:mm today keeps the date and still rings today. Label / sound edits are untouched. */
    fun dateForTimingEdit(orig: Alarm, draft: Alarm, nowMs: Long, zone: ZoneId): Alarm =
        if (draft.date != null && draft.date == orig.date && draft.days == orig.days &&
            (orig.hour != draft.hour || orig.minute != draft.minute || orig.series != draft.series))
            normalizeLoaded(draft, nowMs, zone, busy = false) else draft

    /** vc8 (lane A4, R5-S1): the engine finds no ring after now for the alarm Save would store, yet Save keeps a ring:
     *  [stored] is a busy one-off (ringing, or its ring is due now) and [toSave] changes no timing field, so
     *  Engine.onEdited keeps its state and the current ring goes on exactly as before (a label / sound edit made while
     *  it rings). The editor then neither warns "won't ring" nor refuses Save. [busy] is only asked when it matters. */
    /** 0.2.0 fix lane F15 (R6-delta N2), defense in depth: the editor never edits an alarm's identity. Saving an EXISTING
     *  alarm ([stored] non-null) keeps the stored alarm's uuid and createdBy whatever the draft carries (a draft restored
     *  from a saved state, any future mix-up); every other field is the draft's. A NEW alarm ([stored] null) is returned
     *  unchanged: its uuid stays "" until X02Stamp mints exactly one. Pure (App2Test group f15-n2). */
    fun keepIdentity(stored: Alarm?, a: Alarm): Alarm =
        if (stored == null || (a.uuid == stored.uuid && a.createdBy == stored.createdBy)) a
        else a.copy(uuid = stored.uuid, createdBy = stored.createdBy)

    fun keepsBusyRing(stored: Alarm?, toSave: Alarm, busy: () -> Boolean): Boolean =
        stored != null && !timingChanged(stored, toSave) && busy()

    /** Split a countdown into (days, hours, minutes), FLOORED like Fmt (0.1.1, QA V4-N1: 23 h 59 min is never "1 day";
     *  one rule: ui/kit/DisplayRules.countdown). Under 24 h days = 0; from 24 h minutes = 0. Under a minute = (0, 0, 0)
     *  (callers say "under a minute"). */
    fun split(deltaMs: Long): Triple<Long, Long, Long> {
        val c = com.lulabs.wakelu.ui.kit.DisplayRules.countdown(deltaMs)
        return Triple(c.days, c.hours, c.minutes)
    }

    /** Wall-clock end of a series: main time + interval * count minutes (display only; the engine owns real instants). */
    fun seriesEnd(hour: Int, minute: Int, s: Series): Pair<Int, Int> = WheelMath.addMinutes(hour, minute, s.intervalMin * s.count)
}
