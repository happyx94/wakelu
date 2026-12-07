package com.lulabs.wakelu.backup

import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/*
 * Wakelu 0.2 backup + agent-ready data layer. CONTRACT (0.2 coordinator): every type below is frozen for lanes D and
 * Phase B, and the 0.3 "Wakelu Link" build reuses it as its sync + command format (keep it stable; additive changes
 * only, with defaults). PURE KOTLIN. Lane D implements the objects declared at the bottom (in more files of this
 * package) and documents the whole thing in agent-ready.md (-> agent-ready.md in Phase B).
 * Spec: SPEC_0.2.md §6–7 + data-task.md.
 */

// ------------------------------------------------------------------------------------------------ backup / sync doc

/** Separable sections. A file backup writes all of them; Link's sync uses ALARMS (alarms + groups) and DAYS_OFF only.
 *  0.4 (D-B1): CLOCKS = timers / presets / world-clock cities ([BackupDoc.clocks]); a doc carrying it is written as
 *  version 2 (Backup.VERSION_CLOCKS) and is never sent to Link. [Backup.ALL] / [Backup.SYNC] don't include it:
 *  callers add it with `doc.copy(sections = doc.sections + Section.CLOCKS, clocks = obj)`. */
enum class Section { ALARMS, DAYS_OFF, SETTINGS, CLOCKS }

/**
 * The backup / sync document: `{"format":"wakelu.backup","version":1,...}`. Only alarm definitions (+ the groups they
 * belong to), the days-off calendar and app settings — never runtime state (watermarks, snoozes, ringing), Test alarms,
 * widget ids, device ids or anything secret. Identity is the uuid: local Long ids are never written (an alarm refers to its
 * group by the group's uuid in JSON).
 */
data class BackupDoc(
    val version: Int,
    /** Epoch ms when written. */
    val exportedAt: Long,
    /** The phone's zone id when written (informational; times are wall-clock). */
    val zone: String,
    val appVersionName: String,
    val appVersionCode: Int,
    /** Present sections (what was written / found). */
    val sections: Set<Section>,
    /** Definitions; ids are 0 in a decoded doc (restore assigns local ids). Dateless enabled one-offs are written with an
     *  explicit date (their pending ring's local date) so a restore rings them at the same moment. */
    val alarms: List<Alarm> = emptyList(),
    /** groupId inside [alarms] refers to the index-free uuid mapping: see [BackupDoc.groupUuidOf]. */
    val groups: List<AlarmGroup> = emptyList(),
    /** Alarm uuid -> group uuid ("" = no group). */
    val groupUuidOf: Map<String, String> = emptyMap(),
    val daysOff: DaysOffCalendar? = null,
    val settings: AppSettings? = null,
    /** (changed after R5a, S6) true = not everything fitted: [Backup.fromStore] left alarms / ranges out past
     *  Backup.MAX_ALARMS / MAX_RANGES (the user's own alarms are written first), or [Backup.decode] dropped some. The UI
     *  must show it ("Some alarms didn't fit in this backup"). Never written to JSON. */
    val truncated: Boolean = false,
    /** 0.4: timers / presets / world-clock cities, written by com.lulabs.wakelu.clocks.timer.ClocksCodec.backupOf;
     *  opaque here so backup/ has no dependency on clocks/. Written (as `"clocks"`, with version 2) only when
     *  [sections] contains [Section.CLOCKS]; set by [Backup.decode] when the file has a `"clocks"` object. */
    val clocks: JObj? = null,
)

sealed class Decoded {
    data class Ok(val doc: BackupDoc, val warnings: List<String> = emptyList()) : Decoded()
    data class Err(val code: DecodeError, val detail: String = "") : Decoded()
}

enum class DecodeError { EMPTY, TOO_BIG, NOT_JSON, NOT_WAKELU, TOO_NEW, BROKEN }

enum class RestoreMode {
    /** Delete every current alarm + group, then add the backup's (confirm in the UI). */
    REPLACE,
    /** Keep current alarms; add the backup's alarms whose uuid isn't here (groups matched by uuid, else by name). */
    MERGE,
}

data class RestoreReport(val added: Int, val removed: Int, val keptExisting: Int, val restoredOff: Int,
                         val daysOffRestored: Boolean, val settingsRestored: Boolean)

// ------------------------------------------------------------------------------------------------ change log

enum class ChangeAction { ADD, EDIT, ENABLE, DISABLE, SKIP_NEXT, CANCEL_SKIP, PAUSE, RESUME, DELETE, DAYS_OFF, RESTORE, UNDO }

enum class ApplyStatus {
    APPLIED,
    /** Invalid / unknown alarm / not allowed at all. Nothing changed. */
    REJECTED,
    /** Allowed only after the owner taps OK on the phone (guard rail). Nothing changed yet. */
    NEEDS_APPROVAL,
    /** Same requestId seen before: nothing changed again; [ApplyResult.reason] carries the earlier status name. */
    DUPLICATE,
}

/**
 * One entry of the append-only change log (newest last, the last [ChangeLog.MAX] kept). Persisted in its OWN file (not in
 * the alarm store, so the ring path never parses it). [before]/[after] are alarm definitions (enough to undo and to show
 * "Agent changed 6:30 → 6:45").
 */
data class Change(
    val seq: Long,
    val at: Long,
    /** "user", "app:<package>", "deeplink", "restore", later "agent:<name>". */
    val by: String,
    val action: ChangeAction,
    val alarmUuid: String = "",
    val before: Alarm? = null,
    val after: Alarm? = null,
    /** External idempotency id ("" for the phone's own UI). */
    val requestId: String = "",
    val status: ApplyStatus = ApplyStatus.APPLIED,
    /** Short machine-readable detail ("guard:user-alarm", "bad:hour", "restore:merge 6 added"). */
    val note: String = "",
    // ---- changed after R5a (additive, defaults; lane D2)
    /** The exact outside request this entry came from (set by External.apply on every entry it returns; null for the
     *  phone's own UI, restore and Undo). [External.approve] re-runs exactly this. Persisted in changes.json only
     *  (local form); never sent to an agent. */
    val request: ExternalChange? = null,
    /** UNDO entries: the seq of the entry undone (0 = not an undo). Undo's dedupe key — never a request id. */
    val undoes: Long = 0,
    /** Owner's decision entries ("Allow" -> the APPLIED re-run, "Don't allow" -> REJECTED "guard:denied"): the seq
     *  of the NEEDS_APPROVAL entry decided (0 = none). A NEEDS_APPROVAL entry is pending until one exists. */
    val resolves: Long = 0,
    /** DAYS_OFF entries: the range added / removed (typed; the note keeps the "daysoff:…" form too). */
    val range: DayRange? = null,
)

/** (changed after R5a, M6 / S11) One remembered outside request, for dedupe beyond the entries kept in the log. */
data class SeenRequest(val by: String, val requestId: String, val status: ApplyStatus, val alarmUuid: String = "",
                       val at: Long = 0)

data class ChangeLog(
    val entries: List<Change> = emptyList(),
    val nextSeq: Long = 1,
    /** (changed after R5a) (by, requestId) of the last [SEEN_MAX] outside requests that were logged, newest last. */
    val seen: List<SeenRequest> = emptyList(),
) {
    companion object {
        /** Kept APPLIED entries + owner decisions (class A). */
        const val MAX = 200
        /** (changed after R5a, M6) kept REJECTED / NEEDS_APPROVAL entries (class B) — a flood of refused requests can
         *  never evict an APPLIED entry (the user's Undo) or the dedupe memory. */
        const val REFUSED_MAX = 50
        const val SEEN_MAX = 2000
    }
}

// ------------------------------------------------------------------------------------------------ external changes

/** A full alarm description from outside (agent, deep link, other app, undo). Defaults = the app's new-alarm defaults. */
data class AlarmSpec(
    val hour: Int,
    val minute: Int,
    val days: Int = 0,
    val date: LocalDate? = null,
    val label: String = "",
    val series: Series? = null,
    /** null = the default rule (true for a Mon–Fri-only repeating alarm). */
    val skipDaysOff: Boolean? = null,
    val enabled: Boolean = true,
    /** null = app defaults (AppSettings.default*). */
    val sound: String? = null,
    val volume: Int? = null,
    val vibrate: Boolean? = null,
    val snoozeMin: Int? = null,
    val snoozeMax: Int? = null,
    val gradualSec: Int? = null,
    val wakeCheckMin: Int = 0,
    val sunriseMin: Int = 0,
    /** "" = no group; else an existing group's uuid. */
    val groupUuid: String = "",
    /** "" = assign a new uuid; else use it (must not exist yet). */
    val uuid: String = "",
)

/** Partial edit: null = unchanged. [date]/[series]/[pausedUntil] use [Opt] so "set to null" is expressible. */
data class AlarmPatch(
    val hour: Int? = null,
    val minute: Int? = null,
    val days: Int? = null,
    val date: Opt<LocalDate>? = null,
    val label: String? = null,
    val series: Opt<Series>? = null,
    val skipDaysOff: Boolean? = null,
    val sound: String? = null,
    val volume: Int? = null,
    val vibrate: Boolean? = null,
    val snoozeMin: Int? = null,
    val snoozeMax: Int? = null,
    val gradualSec: Int? = null,
    val wakeCheckMin: Int? = null,
    val sunriseMin: Int? = null,
    val groupUuid: String? = null,
)

/** A value that may be explicitly null. */
data class Opt<T>(val value: T?)

sealed class ExternalChange {
    /** Idempotency id (<= 64 chars of [A-Za-z0-9._:-]); "" = none. */
    abstract val requestId: String

    data class Add(val spec: AlarmSpec, override val requestId: String = "") : ExternalChange()
    data class Edit(val uuid: String, val patch: AlarmPatch, override val requestId: String = "") : ExternalChange()
    data class SetEnabled(val uuid: String, val enabled: Boolean, override val requestId: String = "") : ExternalChange()
    data class SkipNext(val uuid: String, override val requestId: String = "") : ExternalChange()
    data class CancelSkip(val uuid: String, override val requestId: String = "") : ExternalChange()
    /** until == null = resume now. */
    data class PauseUntil(val uuid: String, val until: LocalDate?, override val requestId: String = "") : ExternalChange()
    data class Delete(val uuid: String, override val requestId: String = "") : ExternalChange()
    data class DaysOffAdd(val range: DayRange, override val requestId: String = "") : ExternalChange()
    data class DaysOffRemove(val range: DayRange, override val requestId: String = "") : ExternalChange()
}

/**
 * What the Android layer must do for an APPLIED change. The PURE layer validates, applies the guard rail, dedupes and maps
 * to exactly one [Op]; the Android layer (AlarmRepo.applyExternal, Phase B) executes it through its existing, tested
 * mutation paths (engine transitions, re-arm, widgets), then appends the [Change] to the log.
 */
sealed class Op {
    data class Create(val alarm: Alarm, val groupId: Long) : Op()
    /** (changed after R5a, S5) [patch] = the change itself (null = [alarm] is authoritative). Phase B runs
     *  External.apply inside the same RepoOps.mutate lambda, so [alarm] is already computed on the fresh store; when it
     *  can't, External.rebase(op, fresh) re-applies [patch] to the fresh alarm (patch semantics: fields the patch
     *  doesn't set keep their fresh values). [raw] = values came from this phone (Undo): applied without the outside
     *  value rules. */
    data class Update(val alarmId: Long, val alarm: Alarm, val patch: AlarmPatch? = null, val raw: Boolean = false) : Op()
    data class SetEnabled(val alarmId: Long, val enabled: Boolean) : Op()
    data class SkipNext(val alarmId: Long) : Op()
    data class CancelSkip(val alarmId: Long) : Op()
    data class Pause(val alarmId: Long, val until: LocalDate?) : Op()
    data class Delete(val alarmId: Long) : Op()
    /** (changed after R5a, S5) [added] / [removed] = the delta, so External.rebase can re-apply it to a fresh calendar. */
    data class SetDaysOff(val calendar: DaysOffCalendar, val added: DayRange? = null, val removed: DayRange? = null) : Op()
}

data class ApplyResult(
    val status: ApplyStatus,
    /** Machine-readable reason for REJECTED / NEEDS_APPROVAL / DUPLICATE ("unknown-alarm", "bad:hour", "guard:user-alarm",
     *  "dup:APPLIED"…); "" when applied. */
    val reason: String = "",
    val alarmUuid: String = "",
    /** Non-null only when [status] == APPLIED. */
    val op: Op? = null,
    /** The log entry to append (also for REJECTED / NEEDS_APPROVAL, so the activity log shows refused attempts). */
    val change: Change? = null,
)

/** Result of parsing a `wakelu://` link. */
sealed class DeepLink {
    /** A change; [confirm] = show the confirm screen first (anything that turns off, pauses, skips or deletes). */
    data class Change(val change: ExternalChange, val confirm: Boolean) : DeepLink()
    /** `wakelu://add?text=…` — free text for the Quick add parser (Phase B wires it), always shown as a preview first. */
    data class AddText(val text: String) : DeepLink()
    /** `wakelu://open?id=<uuid>` (editor) or `wakelu://alarms` (uuid == ""). */
    data class Open(val uuid: String) : DeepLink()
    data class Bad(val reason: String) : DeepLink()
}

// Implemented by lane D / D2 (bodies in other files of this package; changed after R5a — see data.md top):
//   object Backup        { const val FORMAT = "wakelu.backup"; const val VERSION = 1; MAX_BYTES
//                          fun fromStore(...): BackupDoc; fun encode(doc): String; fun decode(text): Decoded }
//   object Restore       { fun apply(current, doc, mode, now, zone, newUuid): Pair<StoreData, RestoreReport>
//                          fun detect(storeInstallId, markerId): Detect
//                          fun afterSystemRestore(d, now, zone, confirmed = false): StoreData }
//   object StoreMigration{ fun upgrade(d, now, newUuid): StoreData }   // 0.1 store -> 0.2 fields
//   object Changes       { fun append(log, change): ChangeLog; fun pending(log); fun undoOf(change): ExternalChange? }
//   object External      { fun apply(d, log, change, by, now, zone, newUuid): ApplyResult
//                          fun approve(d, log, seq, now, zone, newUuid); fun deny(log, seq, now)
//                          fun undo(d, log, seq, by, now, zone, newUuid); fun rebase(op, fresh): Op? }
//   object DeepLinks     { fun parse(uri: String): DeepLink }
//   object ChangeLogJson { encode / decode (phone file); forAgent(log, by, visible) (Link changes_recent) }
//   object MiniJson      { parse / write (tiny, strict, depth- and size-limited) }
