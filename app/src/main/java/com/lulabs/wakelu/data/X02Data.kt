package com.lulabs.wakelu.data

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.ChangeLogJson
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.DeepLink
import com.lulabs.wakelu.backup.DeepLinks
import com.lulabs.wakelu.backup.Defaults
import com.lulabs.wakelu.backup.External
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Restore
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.RestoreReport
import com.lulabs.wakelu.backup.StoreMigration
import com.lulabs.wakelu.daysoff.DayRange
import java.time.ZoneId
import java.util.UUID

/*
 * 0.2 (lane A): the ONE adapter between the Android layer and lane D's pure backup/ package. Every call into backup/
 * from the internal notes goes through here. Re-pointed to lane D2's final API (R5a fixes, data.md "API changes after
 * R5a"): External.approve / deny (approval = phone UI only), Undo keyed by Change.undoes, Restore.detect + the
 * StoreData install id, Defaults.skipDaysOffFor(days, series). ChangeLogJson.forAgent is NOT used in 0.2 (0.3 Link).
 * Every function is total (never throws): a failing library call returns the safe value (REJECTED / empty / unchanged).
 */
object X02Data {
    fun newUuid(): String = UUID.randomUUID().toString()

    // ---------------------------------------------------------------- outside changes (SET_ALARM, wakelu://, agents)

    /** Dedupe → validate → guard → Op, on the FRESH store [d] (call inside the RepoOps.mutate lambda that runs the op). */
    fun apply(d: StoreData, log: ChangeLog, change: ExternalChange, by: String, now: Long, zone: ZoneId): ApplyResult =
        External.apply(d, log, change, by, now, zone, false, ::newUuid)

    /** The owner tapped "Allow" on the phone for pending NEEDS_APPROVAL entry [seq] (R5a S1): re-runs exactly its stored
     *  request on the fresh store [d] (call inside the RepoOps.mutate lambda). Its Change has resolves = seq. */
    fun approve(d: StoreData, log: ChangeLog, seq: Long, now: Long, zone: ZoneId): ApplyResult =
        External.approve(d, log, seq, now, zone, ::newUuid)

    /** The owner tapped "Don't allow" on pending entry [seq]: REJECTED "guard:denied" with the entry to append, or
     *  no change when nothing is pending any more (DUPLICATE once decided). */
    fun deny(log: ChangeLog, seq: Long, now: Long): ApplyResult = External.deny(log, seq, now)

    /** Pending NEEDS_APPROVAL entry [seq] (no decision yet), else null. */
    fun pendingEntry(log: ChangeLog, seq: Long): Change? =
        try { Changes.pending(log).firstOrNull { it.seq == seq } } catch (t: Throwable) { null }

    /** Undo of log entry [seq] by the owner (Recent changes / notification Undo). Since R5a Undo is keyed by
     *  Change.undoes (phone side, request id ""), so it never collides with an outside (by, requestId). */
    fun undo(d: StoreData, log: ChangeLog, seq: Long, now: Long, zone: ZoneId): ApplyResult =
        External.undo(d, log, seq, "user", now, zone, false, ::newUuid)

    fun append(log: ChangeLog, c: Change): ChangeLog = Changes.append(log, c)
    fun actionOf(c: ExternalChange): com.lulabs.wakelu.backup.ChangeAction = External.actionOf(c)
    fun find(log: ChangeLog, seq: Long): Change? = try { Changes.find(log, seq) } catch (t: Throwable) { null }
    fun daysOffNote(kind: String, r: DayRange): String = try { Changes.daysOffNote(kind, r) } catch (t: Throwable) { "daysoff:$kind" }
    /** R5c SHOULD-1: updatedBy / updatedAt of a phone-side change [old] → [x] by [by] = the library's stamp rule
     *  (backup Check.restamp: updatedBy == "user" is sticky against every outside source). Used by X02Stamp. */
    fun restamp(old: com.lulabs.wakelu.engine.Alarm, x: com.lulabs.wakelu.engine.Alarm, by: String, now: Long): com.lulabs.wakelu.engine.Alarm =
        com.lulabs.wakelu.backup.Check.restamp(old, x, by, now)

    fun encodeLog(log: ChangeLog): String = ChangeLogJson.encode(log, local = true)
    fun decodeLog(text: String): Pair<ChangeLog, Boolean> = try {
        val r = ChangeLogJson.decode(text); r.log to r.ok
    } catch (t: Throwable) { ChangeLog() to false }

    fun deepLink(uri: String): DeepLink = try { DeepLinks.parse(uri) } catch (t: Throwable) { DeepLink.Bad("internal") }

    fun skipDaysOffDefault(days: Int, series: com.lulabs.wakelu.engine.Series? = null): Boolean =
        try { Defaults.skipDaysOffFor(days, series) } catch (t: Throwable) { false }   // HOURLY → false (R5b #2)

    // ---------------------------------------------------------------- backup / restore (SAF file)

    fun backupJson(d: StoreData, now: Long, zone: ZoneId, appName: String, versionCode: Int): String? = try {
        Backup.encode(Backup.fromStore(d, now, zone, appName, versionCode), pretty = true)
    } catch (t: Throwable) { null }

    fun decodeBackup(text: String): Decoded = try { Backup.decode(text) } catch (t: Throwable) {
        Decoded.Err(com.lulabs.wakelu.backup.DecodeError.BROKEN, t.javaClass.simpleName)
    }

    fun restore(cur: StoreData, doc: BackupDoc, mode: RestoreMode, now: Long, zone: ZoneId): Pair<StoreData, RestoreReport>? =
        try { Restore.apply(cur, doc, mode, now, zone, ::newUuid).let { (d, r) -> d.copy(installId = cur.installId) to r } }
        catch (t: Throwable) { null }   // a file restore never changes this install's id (it isn't in backups)

    fun restoreChange(report: RestoreReport, mode: RestoreMode, now: Long): Change? =
        try { Restore.changeOf(report, mode, now) } catch (t: Throwable) { null }

    // ---------------------------------------------------------------- store load (migration + system restore)

    /** 0.1 → 0.2 migration (uuids, skipDaysOff default) / uuid repair; returns [d] unchanged on failure. */
    fun upgrade(d: StoreData, now: Long, from01: Boolean): StoreData =
        try { StoreMigration.upgrade(d, now, ::newUuid, from01 = from01) } catch (t: Throwable) { d }

    enum class Install { FRESH, UPGRADE, SAME, RESTORED }

    /** Restore-vs-upgrade decision (R5a M8): Restore.detect(storeInstallId, markerId) — null store id = no store file,
     *  "" = a store without an id (0.1 / pre-D2) = UPGRADE. Never "marker missing ⇒ restore". On a library failure:
     *  SAME (nothing is dropped). */
    fun detect(storeInstallId: String?, markerId: String?): Install = try {
        when (Restore.detect(storeInstallId, markerId)) {
            Restore.Detect.FRESH -> Install.FRESH
            Restore.Detect.UPGRADE -> Install.UPGRADE
            Restore.Detect.SAME -> Install.SAME
            Restore.Detect.RESTORED -> Install.RESTORED
        }
    } catch (t: Throwable) { Install.SAME }

    fun newInstallId(now: Long): String = try { Restore.newInstallId(now, ::newUuid) } catch (t: Throwable) { newUuid() }

    /** Only for [Install.RESTORED]. [confirmed] = positive evidence beyond the marker (none in 0.2 → false: rings due
     *  within 24 h are kept). */
    fun afterSystemRestore(d: StoreData, now: Long, zone: ZoneId, confirmed: Boolean): StoreData =
        try { Restore.afterSystemRestore(d, now, zone, confirmed) } catch (t: Throwable) { d }
}

/** A NEEDS_APPROVAL outside change waiting for the owner's tap (phone UI only), keyed by a single-use token. */
data class X02Request(val token: String, val seq: Long, val change: ExternalChange, val by: String, val createdAt: Long)
