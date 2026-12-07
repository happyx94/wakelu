package com.lulabs.wakelu.clocks.rt

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.ui.x02.X02Host

/*
 * Wakelu 0.4 "Clocks" (lane A2): Settings › Backup & restore carries the timers + world clock (Section.CLOCKS,
 * backup format version 2). Android glue over [ClocksBackupCore]; called ONLY by ui/x02/BackupActivity (the file the
 * owner saves / picks). DECISIONS D-B1 / D-L1: never call this from Link (LinkHostImpl.syncDocJson keeps
 * Backup.fromStore(..., Backup.SYNC) → version 1, ALARMS / DAYS_OFF only — the Link server rejects anything else).
 * Facade use (FACADE.md): Clocks.backupSection, Clocks.restoreSection only. Both run on BackupActivity's
 * worker thread, like the 0.2 backup / restore calls next to them. Nothing here throws.
 */
object ClocksBackup {
    private const val TAG = "Wakelu"

    /** The 0.2 file doc + CLOCKS (Clocks.backupSection) via lane B's recipe. Throws if the facade does. */
    fun attach(ctx: Context, doc: BackupDoc): BackupDoc = ClocksBackupCore.attach(doc, Clocks.backupSection(ctx))

    /**
     * BackupActivity's "Save backup file" text: Backup.fromStore of the whole store exactly as 0.2's
     * X02HostImpl.backupJson builds it (same store, zone, version name / code), plus the CLOCKS section. If the clocks
     * part fails (or would not fit), the plain 0.2 file is written and [ClocksBackupCore.Export.withClocks] is false
     * (the screen adds one warning line). null = even the 0.2 file failed (the screen says "Couldn't save").
     */
    fun export(ctx: Context, host: X02Host, now: Long): ClocksBackupCore.Export? {
        val doc = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            Backup.fromStore(Store.read(ctx), now, host.zone(), pi.versionName ?: "", pi.longVersionCode.toInt())
        } catch (t: Throwable) { Log.e(TAG, "backup doc failed: ${t.javaClass.simpleName}"); null }
        if (doc == null) return host.backupJson(ctx, now)?.let { ClocksBackupCore.Export(it, false) }
        val section = try { Clocks.backupSection(ctx) } catch (t: Throwable) { Log.e(TAG, "clocks backup failed: ${t.javaClass.simpleName}"); null }
        return try { ClocksBackupCore.export(doc, section) } catch (t: Throwable) {
            Log.e(TAG, "backup encode failed: ${t.javaClass.simpleName}")
            host.backupJson(ctx, now)?.let { ClocksBackupCore.Export(it, false) }
        }
    }

    /** Outcome of the clocks half of a restore: [ok] = restored; [warnings] = items the codec dropped or kept back. */
    class Restored(val ok: Boolean, val warnings: Int)

    /**
     * After the alarm restore succeeded: the file's clocks section → Clocks.restoreSection (REPLACE swaps presets,
     * cities and saved timers but keeps timers running on the phone; MERGE adds what's missing). null = the file has
     * no clocks section (a version-1 / 0.2 file): nothing touched. A failure here never undoes the alarm restore.
     */
    fun restore(ctx: Context, doc: BackupDoc, mode: RestoreMode): Restored? {
        val section = ClocksBackupCore.clocksOf(doc) ?: return null
        return try {
            Restored(true, Clocks.restoreSection(ctx, section, mode).size)
        } catch (t: Throwable) {
            Log.e(TAG, "clocks restore failed: ${t.javaClass.simpleName}")
            Restored(false, 0)
        }
    }

    /** The one line under "Restored: …" for [r]. */
    fun restoredLine(ctx: Context, r: Restored): String = when {
        !r.ok -> ctx.getString(R.string.clocks_a2_bk_res_clocks_failed)
        r.warnings > 0 -> ctx.resources.getQuantityString(R.plurals.clocks_a2_bk_res_clocks_skipped, r.warnings, r.warnings)
        else -> ctx.getString(R.string.clocks_a2_bk_res_clocks)
    }

    /** BackupActivity.restore's result text: the 0.2 line, plus the clocks line when the file had a clocks section. */
    fun restoreResult(ctx: Context, base: String, r: Restored?): String = if (r == null) base else base + "\n" + restoredLine(ctx, r)

    /** "3 timers · 2 cities" (+ "8 presets" when the file's presets aren't the stock set) for the preview card. */
    fun previewParts(ctx: Context, d: BackupDoc): List<String> {
        val s = try { ClocksBackupCore.summary(d) } catch (t: Throwable) { null } ?: return emptyList()
        val res = ctx.resources
        val out = ArrayList<String>(3)
        out.add(res.getQuantityString(R.plurals.clocks_a2_bk_timers, s.timers, s.timers))
        if (s.customPresets) out.add(res.getQuantityString(R.plurals.clocks_a2_bk_presets, s.presets, s.presets))
        out.add(res.getQuantityString(R.plurals.clocks_a2_bk_cities, s.cities, s.cities))
        return out
    }

    /** The preview card's modes note, plus one sentence on what Add / Replace all do to timers and cities. */
    fun modesNote(ctx: Context, d: BackupDoc, base: String): String =
        if (ClocksBackupCore.clocksOf(d) == null) base else base + "\n" + ctx.getString(R.string.clocks_a2_bk_modes_note)
}
