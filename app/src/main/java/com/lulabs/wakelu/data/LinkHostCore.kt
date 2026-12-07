package com.lulabs.wakelu.data

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.External
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Op
import java.time.ZoneId

/*
 * Wakelu Link 0.3 (phase B, lane P): the PURE half of LinkHostImpl, so the JVM tests run exactly the code the phone
 * runs. No android.*, no clock, no I/O, never throws. Every call works on a store + change log handed in and returns
 * what the Android half must persist:
 *   - [Step.store]  the store after the Op ran (the input store itself when nothing applied),
 *   - [entryOf]     the log entry to append, built from the FINAL store (`after` = the alarm as stored),
 * The Android half runs the step inside ONE RepoOps.mutate (store write) and appends [entryOf] in its inLock hook
 * (Store.lock -> ChangeStore lock), the way 0.2's X02Repo does for its own outside changes.
 *
 * The guard rail is the 0.2 data layer's own (External.apply never skips it; `approved` is ignored there). Only the
 * owner's Allow re-runs a stored request (External.approve), and only on the NEEDS_APPROVAL entry Link names
 * ([approve] adds: askedSeq > 0, same `by`, same request id).
 */
object LinkHostCore {
    /** Link's refusal reason for an Allow it can't tie to External's own pending entry (PROTOCOL v1.3 M3). */
    const val GUARD_EXTERNAL = "guard:external"

    /** v1.5 (L6): the app version the Link mirror carries, "<versionName>-vc<versionCode>" (e.g. "0.3.0-vc14"), so the
     *  server's device_status can tell two builds with the same name apart. The server (mirror.js VERSION_RE) and
     *  LinkMirror accept 0-32 printable ASCII; a label that would not fit stays the plain versionName. */
    const val VERSION_LABEL_MAX = 32

    fun appVersionLabel(versionName: String, versionCode: Int): String {
        val l = "$versionName-vc$versionCode"
        return if (l.length <= VERSION_LABEL_MAX && l.all { it in ' '..'~' }) l else versionName
    }

    /** The result of one write step: what External answered, and the store after its Op (if any) ran. */
    class Step(val result: ApplyResult, val store: StoreData)

    fun refused(reason: String = GUARD_EXTERNAL, alarmUuid: String = ""): ApplyResult =
        ApplyResult(ApplyStatus.REJECTED, reason, alarmUuid)

    /** Dry run (LinkHost.evaluate): External.apply on [d] / [log], nothing written, nothing logged. */
    fun evaluate(d: StoreData, log: ChangeLog, change: ExternalChange, by: String, now: Long, zone: ZoneId,
                 newUuid: () -> String): ApplyResult = try {
        External.apply(d, log, change, by, now, zone, false, newUuid)
    } catch (t: Throwable) { refused("internal:" + t.javaClass.simpleName) }

    /** LinkHost.applyExternal: External.apply on the fresh store, then its Op (APPLIED only). */
    fun apply(d: StoreData, log: ChangeLog, change: ExternalChange, by: String, now: Long, zone: ZoneId,
              newUuid: () -> String, exec: (StoreData, Op, Long) -> StoreData): Step =
        step(d, now, exec) { External.apply(d, log, change, by, now, zone, false, newUuid) }

    /** LinkHost.undoExternal: External.undo of entry [seq] (the owner's Undo; by = "user"). */
    fun undo(d: StoreData, log: ChangeLog, seq: Long, by: String, now: Long, zone: ZoneId,
             newUuid: () -> String, exec: (StoreData, Op, Long) -> StoreData): Step =
        step(d, now, exec) { External.undo(d, log, seq, by, now, zone, false, newUuid) }

    /**
     * LinkHost.approveExternal (the owner's Allow): External.approve(askedSeq) re-runs EXACTLY the request stored in
     * that NEEDS_APPROVAL entry. Refused "guard:external" (nothing applied, nothing logged) when askedSeq <= 0, when the
     * entry is not in the log, is not a NEEDS_APPROVAL entry, or belongs to another source / request than the one Link
     * asks about. External itself answers REJECTED "not-pending" / DUPLICATE "dup:<status>" for one already decided.
     */
    fun approve(d: StoreData, log: ChangeLog, change: ExternalChange, by: String, askedSeq: Long, now: Long, zone: ZoneId,
                newUuid: () -> String, exec: (StoreData, Op, Long) -> StoreData): Step {
        if (askedSeq <= 0L) return Step(refused(), d)
        val asked = try { Changes.find(log, askedSeq) } catch (t: Throwable) { null }
        if (asked == null || asked.status != ApplyStatus.NEEDS_APPROVAL || asked.by != by || asked.requestId != change.requestId)
            return Step(refused(GUARD_EXTERNAL, asked?.alarmUuid ?: ""), d)
        return step(d, now, exec) { External.approve(d, log, askedSeq, now, zone, newUuid) }
    }

    /**
     * LinkHost.denyExternal (the owner's Deny): External.deny(askedSeq). Returns the entry to append (null = append
     * nothing) and the Change to hand back to Link. The appended entry is External's own (same by / action / uuid /
     * requestId, resolves = askedSeq) with Link's note ("guard:denied" + its days-off token) kept.
     * Nothing is appended when askedSeq <= 0, when [denied] names another source / request than the entry, or when
     * the entry is no longer pending (already decided -> its decision comes back; otherwise [denied] unlogged).
     */
    fun deny(log: ChangeLog, denied: Change, askedSeq: Long, now: Long): Pair<Change?, Change> = try {
        val asked = if (askedSeq > 0L) Changes.find(log, askedSeq) else null
        when {
            asked == null -> null to denied
            asked.by != denied.by || asked.requestId != denied.requestId -> null to denied
            else -> {
                val c = External.deny(log, askedSeq, now).change
                if (c == null) null to (Changes.decisionOf(log, askedSeq) ?: denied)
                else {
                    val e = c.copy(note = denied.note.ifBlank { c.note })
                    e to e
                }
            }
        }
    } catch (t: Throwable) { null to denied }

    /** The log entry for [r] on the final store [d1] (0.2 X02Repo.logResult's rule): DUPLICATE / no change -> null;
     *  APPLIED non-DELETE -> `after` replaced by the alarm as stored. */
    fun entryOf(r: ApplyResult, d1: StoreData): Change? {
        val c = r.change ?: return null
        if (r.status == ApplyStatus.DUPLICATE) return null
        val stored = if (r.status == ApplyStatus.APPLIED && c.action != ChangeAction.DELETE && r.alarmUuid.isNotEmpty())
            d1.alarmByUuid(r.alarmUuid) else null
        return if (stored != null) c.copy(after = stored) else c
    }

    private inline fun step(d: StoreData, now: Long, exec: (StoreData, Op, Long) -> StoreData, f: () -> ApplyResult): Step {
        val r = try { f() } catch (t: Throwable) { refused("internal:" + t.javaClass.simpleName) }
        val op = r.op
        val d1 = if (r.status == ApplyStatus.APPLIED && op != null) exec(d, op, now) else d
        return Step(r, d1)
    }
}
