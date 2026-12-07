package com.lulabs.wakelu.ui.x02

import android.content.Context
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.RestoreReport
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Ring
import java.time.ZoneId

/*
 * Wakelu 0.2 UI drafts (lane U) — the ONE seam between the new 0.2 screens (this package) and the data layer.
 * NO implementation here and no persistence: Phase B implements this interface in the data layer (AlarmRepo + the lane D
 * backup/External objects + the lane C calendar) and makes WakeluApp implement [X02Host.Provider]. Until then every
 * screen shows its "unavailable" state instead of crashing (see [X02Host.of]).
 *
 * Rules the implementation must keep (they are what the screens assume):
 *  - Every write goes through the existing tested mutation paths (engine transitions, re-arm, widgets refresh) and
 *    appends one Change to the change log (backup/Contract.kt), "by" = "user" for anything done on these screens.
 *  - Listeners fire on the main thread after any store / calendar / change-log write (same as AlarmRepo.addListener).
 *  - Nothing here throws to the UI: failures return null / false / an Err value (screens show a one-line error).
 */
interface X02Host {

    /** WakeluApp implements this in Phase B. */
    interface Provider { fun x02Host(): X02Host }

    // ------------------------------------------------------------------ reads

    /** The current store (alarms, groups, states, settings). Cheap: the repo's cached copy. */
    fun store(ctx: Context): StoreData

    /** The zone every engine call uses (AlarmScheduler.zone()). */
    fun zone(): ZoneId

    /** The days-off calendar (lane C type). Default DaysOffCalendar() when none is stored. */
    fun daysOff(ctx: Context): DaysOffCalendar

    /** The change log (newest LAST, as stored; screens reverse it). */
    fun changeLog(ctx: Context): ChangeLog

    /**
     * The next ring a (possibly unsaved) alarm would make if saved now, with the days-off calendar applied
     * (Engine.onCreated / onEdited + Engine.nextRing(..., off = calendar)). null = it would never ring.
     * Used by the Quick add preview and the editor's day-off hint.
     */
    fun previewRing(ctx: Context, alarm: Alarm, now: Long): Ring?

    /** Engine.dayOffSkip for [alarm] (stored or draft): the first occurrence skipped ONLY because of a day off, before
     *  its next real ring; null = none. Drives "Next skip: Thu, Nov 26 · Thanksgiving" and "Skips Thu · day off". */
    fun nextDayOffSkip(ctx: Context, alarm: Alarm, now: Long): Long?

    fun addListener(l: () -> Unit)
    fun removeListener(l: () -> Unit)

    // ------------------------------------------------------------------ days off

    /** Replace the calendar (by = "user"): persist, log a DAYS_OFF change, Engine.onCalendarChanged for every alarm,
     *  re-arm, refresh widgets. false = not saved (screen keeps the old value and says so). */
    fun setDaysOff(ctx: Context, cal: DaysOffCalendar): Boolean

    // ------------------------------------------------------------------ backup / restore

    /** Backup.encode(Backup.fromStore(...)) of the whole store: all sections. null = failed. Must run off the main thread
     *  only if it can be slow (the screen calls it from a worker thread). */
    fun backupJson(ctx: Context, now: Long): String?

    /** Backup.decode(text). Pure, never throws. */
    fun decodeBackup(text: String): Decoded

    /** Restore.apply + persist + re-arm everything from now + log a RESTORE change (by = "restore"). null = failed,
     *  nothing changed. */
    fun restore(ctx: Context, doc: BackupDoc, mode: RestoreMode): RestoreReport?

    // ------------------------------------------------------------------ guard rail (deep links, other apps, later agents)

    /** A change waiting for the owner's tap (ApplyStatus.NEEDS_APPROVAL, or a deep link with confirm = true). The
     *  deep-link trampoline / AlarmIntentActivity registers it and starts DeepLinkConfirmActivity with its [token].
     *  null = unknown or expired token (the screen closes). */
    fun pendingApproval(ctx: Context, token: String): X02Pending?

    /** Allow = External.apply(..., approved = true) through the normal paths; Don't allow = drop it and log the refusal.
     *  Either way the token is consumed. null = token already used / expired. */
    fun resolveApproval(ctx: Context, token: String, allow: Boolean): ApplyResult?

    // ------------------------------------------------------------------ wake-up check

    /** The pending "Still up?" check of [alarmId] (AlarmState.wakePromptAt != 0 and the alarm + group are on), else null. */
    fun stillUp(ctx: Context, alarmId: Long, now: Long): X02StillUp?

    /** "I'm up": Engine.onWakeConfirmed + cancel the re-ring + remove the notification. false = no check was pending.
     *  [forRingAt] (R5 N2, additive): the re-ring time the caller showed (X02StillUp.ringAgainAt), like the notification
     *  action's EXTRA_RING_AT — an "I'm up" for an older check is then ignored (the current check still prompts / re-rings).
     *  null = whatever check is pending (0.2 behaviour before the fix). */
    fun confirmAwake(ctx: Context, alarmId: Long, forRingAt: Long? = null): Boolean

    // ------------------------------------------------------------------ sunrise

    /** The sunrise of [alarmId]'s MAIN ring at [ringAt] if that is STILL its pending ring and the alarm has sunriseMin > 0
     *  (alarm on, group on, not skipped / edited / deleted). null = the screen must close itself. */
    fun sunrise(ctx: Context, alarmId: Long, ringAt: Long, now: Long): X02Sunrise?

    /** "Skip this alarm" = dismissUpcoming of that ring (repeating: the next one still rings). false = nothing to skip. */
    fun skipUpcoming(ctx: Context, alarmId: Long, ringAt: Long): Boolean

    /** "Stop sunrise": the alarm still rings at ring.at; just don't show this sunrise again (cancel its full-screen
     *  notification / don't re-launch it on re-arm or reboot for this ring). Idempotent. */
    fun sunriseStopped(ctx: Context, alarmId: Long, ringAt: Long)

    companion object {
        /** The host, or null before Phase B wires WakeluApp (screens then show their "unavailable" state). */
        fun of(ctx: Context): X02Host? = (ctx.applicationContext as? Provider)?.x02Host()
    }
}

/** A change waiting for approval. [by] = "deeplink", "app:<package>", later "agent:<name>". */
data class X02Pending(
    val token: String,
    val change: ExternalChange,
    val by: String,
    val createdAt: Long,
)

/** A pending wake-up check: prompt time, the instant it rings again unless confirmed, and which check of the
 *  occurrence this is (1..Engine.WAKE_MAX_CHECKS). */
data class X02StillUp(
    val alarm: Alarm,
    val promptAt: Long,
    val ringAgainAt: Long,
    val checkNo: Int,
)

/** A live sunrise: [startAt] = Engine.sunriseStart (ring.at - sunriseMin min), [ring] = the MAIN ring it leads to,
 *  [ringMinutes] = AppSettings.ringMinutes (the screen's own hard stop is ring.at + ringMinutes). */
data class X02Sunrise(
    val alarm: Alarm,
    val ring: Ring,
    val startAt: Long,
    val ringMinutes: Int,
)
