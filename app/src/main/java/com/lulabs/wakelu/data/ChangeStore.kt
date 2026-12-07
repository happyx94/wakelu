package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/*
 * 0.2 (lane A, Phase B prep): the change log file `changes.json` (lane D format `wakelu.changes` v1, newest last, last
 * 200 kept by Changes.append). Device-protected storage next to the store, but its OWN file and its OWN lock: the ring
 * path (AlarmScheduler / Ringer / RingService) never reads or parses it, and a broken log never blocks an alarm.
 * Not in Android Auto Backup (res/xml/data_extraction_rules.xml includes only the store file).
 * Atomic writes (tmp + fsync + rename). Decode never throws (ChangeLogJson.decode drops bad entries).
 */
object ChangeStore {
    private const val TAG = "Wakelu"
    private const val FILE = "changes.json"
    private val lock = Any()
    @Volatile private var cache: ChangeLog? = null

    private fun dir(ctx: Context): File = Store.dir(ctx)

    fun read(ctx: Context): ChangeLog {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val f = File(dir(ctx), FILE)
            val log = try {
                if (!f.exists() || f.length() == 0L) ChangeLog()
                else {
                    val (l, ok) = X02Data.decodeLog(f.readText(Charsets.UTF_8))
                    if (!ok) Log.w(TAG, "changes.json partly unreadable; kept ${l.entries.size} entries")
                    l
                }
            } catch (t: Throwable) {
                Log.w(TAG, "changes.json read failed: ${t.javaClass.simpleName}")
                ChangeLog()
            }
            cache = log
            return log
        }
    }

    /** Append [c] (seq assigned by Changes.append) and persist; returns the stored entry (or [c] if nothing stored).
     *  Lock order everywhere: (X02Repo.applyLock →) Store.lock → ChangeStore.lock; this file never calls into Store's lock. */
    fun append(ctx: Context, c: Change): Change {
        synchronized(lock) {
            val old = read(ctx)
            val nl = try { X02Data.append(old, c) } catch (t: Throwable) { Log.e(TAG, "change append failed: $t"); return c }
            cache = nl
            persist(ctx, nl)
            return nl.entries.lastOrNull() ?: c
        }
    }

    private fun persist(ctx: Context, log: ChangeLog) {
        try {
            val d = dir(ctx)
            if (!d.exists() && !d.mkdirs()) throw IOException("mkdirs failed")
            val tmp = File(d, "$FILE.tmp")
            val main = File(d, FILE)
            FileOutputStream(tmp).use { out ->
                out.write(X02Data.encodeLog(log).toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(main)) throw IOException("rename failed")
        } catch (t: Throwable) {
            Log.e(TAG, "changes.json write FAILED: ${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
