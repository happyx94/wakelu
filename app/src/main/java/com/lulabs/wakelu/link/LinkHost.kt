package com.lulabs.wakelu.link

import android.content.Context
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.StoreData
import java.time.ZoneId

/*
 * Wakelu Link 0.3 — the ONE seam between the Link module and the alarm data layer (same pattern as the 0.2 X02Host).
 * Phase B implements it with AlarmRepo + the 0.2 backup objects and makes WakeluApp implement [LinkHost.Provider].
 * Until then [of] returns null and Link shows "not available in this build" and can't be switched on.
 *
 * Rules the implementation must keep (Link relies on them):
 *  - [applyExternal] / [undoExternal] are ATOMIC: one Store.update evaluates External.apply / External.undo on the
 *    current store + change log, executes the Op through the existing tested paths (engine transitions, re-arm,
 *    widgets), replaces change.after with the stored result, appends the Change (Changes.append) and returns the
 *    result whose `change` is the entry AS LOGGED (seq assigned). REJECTED / NEEDS_APPROVAL entries are logged too.
 *  - [evaluate] is the same External.apply call with NO write (dry run).
 *  - [syncDocJson] = Backup.encode(Backup.fromStore(d, now, zone, versionName, versionCode, Backup.SYNC), pretty = false)
 *    — alarms + groups + days off ONLY, never the settings section.
 *  - Every listener registered with [addListener] also fires for changes made by Link (so the screens redraw).
 *  - Nothing here throws to Link: failures come back as REJECTED results / null.
 */
interface LinkHost {
    interface Provider { fun linkHost(): LinkHost }

    fun store(ctx: Context): StoreData
    fun zone(): ZoneId
    fun changeLog(ctx: Context): ChangeLog

    fun evaluate(ctx: Context, change: ExternalChange, by: String, approved: Boolean, now: Long): ApplyResult
    fun applyExternal(ctx: Context, change: ExternalChange, by: String, approved: Boolean, now: Long): ApplyResult
    fun undoExternal(ctx: Context, seq: Long, by: String, now: Long): ApplyResult
    /** Appends a Link-made entry (refusal, approval asked, denial, expiry) and returns it as logged. */
    fun appendChange(ctx: Context, c: Change): Change

    /**
     * The owner tapped Allow on an open approval. [askedSeq] = the seq of External's NEEDS_APPROVAL entry for
     * ([by], change.requestId) as logged; SyncPlan only calls this with one it found in the log (askedSeq > 0) and
     * refuses the Allow "guard:external" itself otherwise (security review M3).
     * NO DEFAULT (PROTOCOL v1.3, M3): the current 0.2 External.apply IGNORES `approved`, so the old default
     * (applyExternal(approved = true)) could only ever fail closed. Phase B implements this on the final 0.2 API:
     * External.approve(d, log, askedSeq, now, zone, newUuid), atomically like [applyExternal], and must reject
     * askedSeq <= 0 explicitly (REJECTED "guard:external", nothing applied).
     */
    fun approveExternal(ctx: Context, change: ExternalChange, by: String, askedSeq: Long, now: Long): ApplyResult

    /**
     * The owner tapped Deny. [denied] = External.denied(asked, now) with Link's note ("guard:denied" + days-off token);
     * [askedSeq] > 0 = External's NEEDS_APPROVAL entry (SyncPlan [appendChange]s its own record when there is none).
     * NO DEFAULT (M3): Phase B implements this with the final 0.2 External.deny(log, askedSeq, now) (its entry carries
     * `resolves = seq`, so the NEEDS_APPROVAL entry counts as decided) and keeps [denied]'s note.
     */
    fun denyExternal(ctx: Context, denied: Change, askedSeq: Long, now: Long): Change

    /** The upload's `doc` (see the rules above). null = could not be built (the sync then skips the upload). */
    fun syncDocJson(ctx: Context, now: Long): String?
    // (v1.3 S6: the upload's `next` is NOT the host's — the engine's pending ring would include a snooze or a wake-up
    //  check re-ring. LinkSync computes it with the pure LinkNext.map(store(ctx), now, zone()) instead.)
    /** True while any alarm is ringing (Link then posts every notification silently, never a heads-up sound). */
    fun isRinging(ctx: Context): Boolean

    fun addListener(l: () -> Unit)
    fun removeListener(l: () -> Unit)

    companion object {
        fun of(ctx: Context): LinkHost? = (ctx.applicationContext as? Provider)?.linkHost()
    }
}
