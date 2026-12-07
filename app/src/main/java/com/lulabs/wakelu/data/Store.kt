package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/*
 * The one persisted file (lane B): org.json in DEVICE-PROTECTED storage (readable before the first unlock, so alarms
 * ring after a reboot while the phone is still locked). Writes are atomic: temp file + fsync + rename; the previous
 * good copy is kept as ".bak". A corrupt main file is moved aside (".corrupt-<ms>") and the last good copy is used.
 * In-memory cache; every read-modify-write holds [lock].
 */
object Store {
    private const val TAG = "Wakelu"
    private const val FILE = "wakelu-store.json"
    val lock = Any()

    @Volatile private var cache: StoreData? = null
    /** 0.2: schema ("v") of the file the last successful parse read (0 = none). */
    @Volatile private var loadedSchema = 0

    fun dir(ctx: Context): File {
        val app = ctx.applicationContext ?: ctx
        val de = if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
        return de.filesDir
    }

    fun read(ctx: Context): StoreData {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            loadedSchema = 0
            val (d, persistNow) = Store02.afterLoad(ctx, load(ctx), loadedSchema)   // 0.2: migration + system-restore check
            cache = d
            if (persistNow) write(ctx, d)
            return d
        }
    }

    /** Persist [d] (atomic) and make it the cached value. An I/O failure is logged; the cache still moves on so the
     *  running process stays consistent (the next successful write persists everything). */
    fun write(ctx: Context, d: StoreData) {
        synchronized(lock) {
            cache = d
            try {
                persist(ctx, d)
            } catch (e: Exception) {
                Log.e(TAG, "store write FAILED: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** Read-modify-write under the lock. [f] returns the new data (same instance = no write) and a result. */
    fun <T> update(ctx: Context, f: (StoreData) -> Pair<StoreData, T>): T {
        synchronized(lock) {
            val old = read(ctx)
            val (nd, r) = f(old)
            if (nd !== old && nd != old) write(ctx, nd)
            return r
        }
    }

    private fun persist(ctx: Context, d: StoreData) {
        val dir = dir(ctx)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("mkdirs failed")
        val main = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        val bak = File(dir, "$FILE.bak")
        val bytes = StoreJson.encode(d).toString().toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (main.exists()) {
            if (bak.exists()) bak.delete()
            if (!main.renameTo(bak)) Log.w(TAG, "store: could not keep .bak")
        }
        if (!tmp.renameTo(main)) throw IOException("rename tmp->main failed")
    }

    private fun parse(f: File): StoreData? {
        if (!f.exists() || f.length() == 0L) return null
        return try {
            StoreJson.decodeVersioned(JSONObject(f.readText(Charsets.UTF_8))).let { loadedSchema = it.second; it.first }
        } catch (e: Exception) {
            Log.e(TAG, "store: ${f.name} unreadable (${e.javaClass.simpleName})")
            null
        }
    }

    /** R1 S3: never lose alarms silently — tell the user when the saved list couldn't be read (posted after load). */
    private fun surface(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { com.lulabs.wakelu.alarm.Notifs.postStoreError(app) } catch (t: Throwable) { }
        }
    }

    private fun load(ctx: Context): StoreData {
        var justMovedAside = false
        val dir = dir(ctx)
        val main = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        val bak = File(dir, "$FILE.bak")
        parse(main)?.let { return it }
        if (main.exists()) {
            // Corrupt main: move it aside so the next write can't rotate it over the good .bak.
            val aside = File(dir, "$FILE.corrupt-${System.currentTimeMillis()}")
            if (main.renameTo(aside)) { Log.e(TAG, "store: corrupt file moved to ${aside.name}"); justMovedAside = true }
        } else if (tmp.exists()) {
            // Crash between the two renames: tmp is complete (fsynced before any rename) and newest.
            parse(tmp)?.let { Log.w(TAG, "store: recovered from .tmp"); return it }
        }
        val mainWasBad = justMovedAside || main.exists()   // main.exists() here = corrupt and the rename aside failed
        parse(bak)?.let {
            Log.w(TAG, "store: loaded last good copy (.bak)")
            if (mainWasBad) surface(ctx)   // the newest change(s) may be lost
            return it
        }
        if (mainWasBad || bak.exists()) {
            Log.e(TAG, "store: no readable copy, starting empty")
            surface(ctx)
        }
        return StoreData()
    }

    /** Drop the cache (tests / after an external restore). */
    fun invalidate() {
        synchronized(lock) { cache = null }
    }
}
