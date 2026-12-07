package com.lulabs.wakelu.clocks.rt

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.Now
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the timers / presets / stopwatch / cities file.
 *  - clocks04.json in device-protected storage (same directory as the alarm Store, so timers work in direct boot right
 *    after a reboot). Content = RtDoc: E1's ClocksCodec document + A1's "a1rt" side object (sounds, SKIP_UI marks,
 *    swiped-away notifications).
 *  - Atomic writes like data/Store: tmp + fsync + rename, the previous good copy kept as .bak.
 *  - Load: main -> (missing main) tmp -> bak. A corrupt main is moved to clocks04.json.bad (one copy, replaced each
 *    time), the last good .bak is used if readable, else the state starts empty. FX4 (REL-S1, StoreReadPlan): only a
 *    parse / decode failure counts as corrupt (a read error is retried once and never renamed), and when the newest
 *    copy couldn't be read (or a .bak exists but nothing could be read) a "couldn't read your timers" notice is posted
 *    (ClocksNotifs.postReadError, posted to the main looper like data/Store's surface()).
 *  - Every load does ClocksEngine.rebase (E1 contract). One lock; read once per process, then served from memory.
 *  - Listeners fire on the main thread after every committed change (Clocks calls [fire]).
 * Writes are small (a few kB) and synchronous under the lock, exactly like data/Store's alarm writes.
 *
 * Threading (FACADE.md "Threading"): callable from ANY thread. One private lock guards the cache, the file and the
 * commit counter; [update] takes the time base INSIDE the lock, so commits are applied in elapsed-time order even when
 * two threads race (a thread that read the clock earlier can never apply an older "now" over a newer commit). The cache
 * is an immutable RtSnap behind a @Volatile field: readers that find it skip the lock. Nothing under the lock calls out
 * (no listener, no NotificationManager / AlarmManager, no other lock), so it can't deadlock. Listeners are posted to
 * the main looper, never run on the caller's thread.
 */
object ClocksStore {
    private const val TAG = "Wakelu"
    const val FILE = RtDoc.FILE
    private val lock = Any()
    @Volatile private var cache: RtSnap? = null
    /** Commit counter (guarded by [lock]): +1 per persisted change; lets Clocks drop stale after-steps. */
    private var seq = 0L
    @Volatile private var bootCount = -1
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun dir(ctx: Context): File = com.lulabs.wakelu.data.Store.dir(ctx)

    /** The time base: elapsedRealtime, wall clock, Settings.Global.BOOT_COUNT (0 if unreadable). BOOT_COUNT can't change
     *  while this process lives, so it is read once (a binder call) and then cached. */
    fun now(ctx: Context): Now {
        var boot = bootCount
        if (boot < 0) {
            boot = try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0) } catch (t: Throwable) { 0 }
            if (boot > 0) bootCount = boot
        }
        return Now(SystemClock.elapsedRealtime(), System.currentTimeMillis(), boot)
    }

    /** One [update]: the outcome, whether it changed the state, the commit number it left, the time base it ran at.
     *  [persistFailed] (R1-N4): the change is in memory but the atomic write threw — Clocks makes that visible
     *  (ClocksNotifs.postStoreError); the next successful write persists everything. */
    class Commit(val outcome: RtOutcome, val changed: Boolean, val seq: Long, val now: Now, val persistFailed: Boolean = false)

    /** The rebased snapshot (file read once per process). Not ticked: Clocks.state ticks and handles the events. */
    fun snap(ctx: Context): RtSnap {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val loaded = load(ctx)
            val n = now(ctx)
            val s = RtSnap(ClocksEngine.rebase(loaded.state, n), RtDoc.prune(loaded.side, loaded.state))
            cache = s
            return s
        }
    }

    /** Read-modify-write under the lock: [f] gets the snapshot and a time base taken under the lock ([f] must be pure:
     *  RtOps). Persists only when the snapshot changed (one atomic write). */
    fun update(ctx: Context, f: (RtSnap, Now) -> RtOutcome): Commit {
        synchronized(lock) {
            val old = snap(ctx)
            val n = now(ctx)
            val o = f(old, n)
            val changed = o.snap !== old && o.snap != old
            var failed = false
            if (changed) {
                cache = o.snap
                seq++
                try { persist(ctx, o.snap) } catch (e: Exception) {
                    failed = true
                    Log.e(TAG, "clocks store write FAILED: ${e.javaClass.simpleName}: ${e.message} -> store-error notification")
                }
            }
            return Commit(o, changed, seq, n, failed)
        }
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** Run every listener on the main thread (posted, so a caller holding locks never re-enters). */
    fun fire() {
        if (listeners.isEmpty()) return
        main.post { for (l in listeners) try { l() } catch (t: Throwable) { Log.w(TAG, "clocks listener: $t") } }
    }

    /** Drop the cache (after an external file change; tests). */
    fun invalidate() { synchronized(lock) { cache = null; seq++ } }

    private fun persist(ctx: Context, s: RtSnap) {
        val dir = dir(ctx)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("mkdirs failed")
        val mainF = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        val bak = File(dir, "$FILE.bak")
        val bytes = RtDoc.encodeText(s.state, s.side).toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (mainF.exists()) {
            if (bak.exists()) bak.delete()
            if (!mainF.renameTo(bak)) Log.w(TAG, "clocks store: could not keep .bak")
        }
        if (!tmp.renameTo(mainF)) throw IOException("rename tmp->main failed")
    }

    /** One file read for [load]: what happened ([StoreReadPlan.Read]) and the document when it is OK. */
    private class FileRead(val read: StoreReadPlan.Read, val doc: RtDecoded? = null, val warnings: List<String> = emptyList())

    private val NOT_READ = FileRead(StoreReadPlan.Read.MISSING)

    /** FX4 (REL-S1): never throws; only a parse / decode failure (or a file too large to be ours) is CORRUPT. A read
     *  failure is retried once, then reported as IO_ERROR (the file stays where it is). */
    private fun readDoc(f: File): FileRead {
        if (!f.exists() || f.length() == 0L) return NOT_READ
        if (f.length() > com.lulabs.wakelu.backup.Backup.MAX_BYTES) {
            Log.e(TAG, "clocks store: ${f.name} too large (${f.length()} bytes)")
            return FileRead(StoreReadPlan.Read.CORRUPT, warnings = listOf("too large"))
        }
        val text = try { f.readText(Charsets.UTF_8) } catch (e: Exception) {
            Log.w(TAG, "clocks store: ${f.name} read failed (${e.javaClass.simpleName}), retrying once")
            try { f.readText(Charsets.UTF_8) } catch (e2: Exception) {
                Log.e(TAG, "clocks store: ${f.name} unreadable (${e2.javaClass.simpleName}), left in place")
                return FileRead(StoreReadPlan.Read.IO_ERROR)
            }
        }
        val d = try { RtDoc.decode(text) } catch (e: Exception) {
            Log.e(TAG, "clocks store: ${f.name} undecodable (${e.javaClass.simpleName})")
            return FileRead(StoreReadPlan.Read.CORRUPT, warnings = listOf("undecodable"))
        }
        return if (d.corrupt) FileRead(StoreReadPlan.Read.CORRUPT, warnings = d.warnings) else FileRead(StoreReadPlan.Read.OK, d)
    }

    /** FX4 (REL-S1): tell them the timers couldn't be read (posted, never under the lock; never throws). */
    private fun surface(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        try { main.post { try { ClocksNotifs.postReadError(app) } catch (t: Throwable) { } } } catch (t: Throwable) { }
    }

    private fun load(ctx: Context): RtDecoded {
        val dir = dir(ctx)
        val mainF = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        val bak = File(dir, "$FILE.bak")
        val m = readDoc(mainF)
        if (m.read == StoreReadPlan.Read.OK) { val d = m.doc!!; warn(mainF, d); return d }
        val t = if (m.read == StoreReadPlan.Read.MISSING) readDoc(tmp) else NOT_READ
        val b = if (t.read == StoreReadPlan.Read.OK) NOT_READ else readDoc(bak)
        val p = StoreReadPlan.plan(m.read, t.read, b.read)
        if (p.moveMainToBad) {
            val bad = File(dir, "$FILE.bad")
            if (bad.exists()) bad.delete()
            if (mainF.renameTo(bad)) Log.e(TAG, "clocks store: corrupt $FILE kept as ${bad.name} (${m.warnings.take(3)})")
            else Log.e(TAG, "clocks store: corrupt $FILE and the .bad copy failed")
        }
        if (p.notify) surface(ctx)
        return when (p.from) {
            StoreReadPlan.From.MAIN -> m.doc!!
            StoreReadPlan.From.TMP -> { Log.w(TAG, "clocks store: recovered from .tmp"); t.doc!! }
            StoreReadPlan.From.BAK -> { Log.w(TAG, "clocks store: loaded the last good copy (.bak) notify=${p.notify}"); b.doc!! }
            StoreReadPlan.From.EMPTY -> {
                if (p.notify) Log.e(TAG, "clocks store: no readable copy, starting empty (main=${m.read} bak=${b.read})")
                RtDoc.decode(null)
            }
        }
    }

    private fun warn(f: File, d: RtDecoded) {
        if (d.warnings.isNotEmpty()) Log.w(TAG, "clocks store: ${f.name} read with ${d.warnings.size} repair(s): ${d.warnings.take(5)}")
    }
}
