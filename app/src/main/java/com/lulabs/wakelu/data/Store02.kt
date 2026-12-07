package com.lulabs.wakelu.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import java.io.File
import java.io.FileOutputStream

/*
 * 0.2 (lane A, Phase B #3/#4): what Store does once per process right after it loads the file, before anything reads
 * the data (so before any ring is computed). Runs under Store.lock; never touches the change log (ChangeStore) here.
 *  1. schema 1 (written by 0.1.x) → StoreMigration.upgrade(from01 = true) ONCE (via X02Data); the result is persisted
 *     as schema 2 (StoreJson.SCHEMA), so it never runs again on the user's own 0.2 choices. Schema 2 → upgrade(from01 = false)
 *     only fills a missing / duplicate uuid (idempotent).
 *  2. Restore vs upgrade (R5a M8, changed after R5a): Restore.detect(store installId, marker) via X02Data.
 *     - The marker is a one-line file in the device-protected noBackupFilesDir (never in any backup: Auto Backup
 *       excludes noBackupFilesDir, and our rules include only the store file). The store's StoreData.installId IS
 *       backed up with the store, so a restored store arrives with an id that doesn't match a (missing) marker.
 *     - FRESH (no store file read) / UPGRADE (store without id, e.g. 0.1): new id, MARKER FIRST, then the store.
 *       Never "marker missing ⇒ restore". If the marker write fails, the store keeps "" (next start = UPGRADE again),
 *       so a failed write can never turn into a false RESTORED.
 *     - SAME: nothing.  RESTORED: Restore.afterSystemRestore(d, now, zone, confirmed = false) — no positive evidence
 *       (no BackupAgent in 0.2), so snoozes / wake checks due within 24 h and rings fired within 24 h are KEPT — then
 *       a new id (marker first) and a visible notice (Notifs.postRestoredSystem, posted after the lock).
 *     - FRESH does not force a store write (a corrupt-file start must not overwrite anything); the id is cached and
 *       persisted with the first real write, and the marker already matches it.
 */
internal object Store02 {
    private const val TAG = "Wakelu"
    private const val MARKER = "wakelu-install-id"

    private fun markerFile(ctx: Context): File {
        val app = ctx.applicationContext ?: ctx
        val de = if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
        return File(de.noBackupFilesDir, MARKER)
    }

    private fun readMarker(ctx: Context): String? = try {
        val f = markerFile(ctx)
        if (f.exists()) f.readText(Charsets.UTF_8).trim() else null
    } catch (t: Throwable) {
        Log.w(TAG, "store: install marker unreadable (${t.javaClass.simpleName})"); null
    }

    /** Write the marker (fsynced). True only when it is on disk with exactly [id]. */
    private fun writeMarker(ctx: Context, id: String): Boolean = try {
        val f = markerFile(ctx)
        f.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(f.parentFile, "$MARKER.tmp")
        FileOutputStream(tmp).use { it.write(id.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException("rename failed") }
        readMarker(ctx) == id
    } catch (t: Throwable) {
        Log.e(TAG, "store: install marker write FAILED (${t.javaClass.simpleName})"); false
    }

    /** Marker first; returns [d] carrying the new id only when the marker holds it. */
    private fun assignId(ctx: Context, d: StoreData, now: Long): StoreData {
        val id = X02Data.newInstallId(now)
        return if (writeMarker(ctx, id)) d.copy(installId = id) else d
    }

    /** Returns the data to cache and whether it must be persisted now. [schema] 0 = no store file was read. */
    fun afterLoad(ctx: Context, loaded: StoreData, schema: Int): Pair<StoreData, Boolean> {
        val now = System.currentTimeMillis()
        var d = loaded
        var write = false
        val from01 = schema in 1 until StoreJson.SCHEMA
        val up = X02Data.upgrade(d, now, from01)
        if (up != d || from01) { d = up; write = true }
        if (from01) Log.i(TAG, "store: migrated schema $schema -> ${StoreJson.SCHEMA} (alarms=${d.alarms.size})")
        val storeId: String? = if (schema == 0) null else d.installId
        when (X02Data.detect(storeId, readMarker(ctx))) {
            X02Data.Install.FRESH -> d = assignId(ctx, d, now)
            X02Data.Install.UPGRADE -> {
                val n = assignId(ctx, d, now)
                if (n !== d) { d = n; write = true }
            }
            X02Data.Install.SAME -> Unit
            X02Data.Install.RESTORED -> {
                d = X02Data.afterSystemRestore(d, now, AlarmScheduler.zone(), confirmed = false)
                // 0.2.0 (lane EZ): the restored lastZone belongs to the backed-up phone and moment; the normalized
                // alarms are settled in the current zone -> "" (unknown) = no zone-hop translation of a restore.
                d = d.copy(lastZone = "")
                d = assignId(ctx, d, now)
                write = true
                Log.w(TAG, "store: restored by Android backup -> normalized (alarms=${d.alarms.size})")
                val app = ctx.applicationContext ?: ctx
                Handler(Looper.getMainLooper()).post {
                    try { com.lulabs.wakelu.alarm.Notifs.postRestoredSystem(app) } catch (t: Throwable) { }
                }
            }
        }
        return d to write
    }
}
