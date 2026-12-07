package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Op
import com.lulabs.wakelu.link.LinkHost
import java.time.ZoneId

/*
 * Wakelu Link 0.3 (phase B, lane P): the Android LinkHost (WakeluApp is the LinkHost.Provider). The logic lives in
 * the pure LinkHostCore (JVM-tested); this object only wires it to the 0.2 data layer, the same way 0.2's X02Repo runs
 * its own outside changes:
 *   - every write is ONE RepoOps.mutate: External on the FRESH store inside the lambda, the Op through X02Repo.execOp
 *     (AlarmRepo's own transaction bodies), the log entry appended in the inLock hook with `after` = the alarm as
 *     stored (lock order Store.lock -> ChangeStore lock), then re-arm, ring queue, widgets and listeners (RepoOps.after);
 *   - REJECTED / NEEDS_APPROVAL entries are logged in the same step (nothing in the store changes for them);
 *   - Deny appends under Store.lock too, so an Allow and a Deny of the same entry can never both be logged.
 * Time: the data layer's own clock at the write (RepoOps.mutate's `now`), never the sync's start time Link passes in
 * (up to a minute old), so watermarks never move backwards; `now` is used only by the dry run [evaluate].
 * Locks (INTEGRATION §8): callers hold LinkLocal (outermost); this object takes only data-layer locks and never calls
 * back into Link. Nothing here runs on the ring path. Never throws to Link: failures come back REJECTED "internal:…".
 */
object LinkHostImpl : LinkHost {
    private const val TAG = "WakeluLink"
    @Volatile private var version: Pair<String, Int>? = null

    private fun app(ctx: Context): Context = ctx.applicationContext ?: ctx

    override fun store(ctx: Context): StoreData = Store.read(app(ctx))
    override fun zone(): ZoneId = AlarmScheduler.zone()
    override fun changeLog(ctx: Context): ChangeLog = ChangeStore.read(app(ctx))

    override fun evaluate(ctx: Context, change: ExternalChange, by: String, approved: Boolean, now: Long): ApplyResult = try {
        val a = app(ctx)
        LinkHostCore.evaluate(Store.read(a), ChangeStore.read(a), change, by, now, zone(), X02Data::newUuid)
    } catch (t: Throwable) { internal("evaluate", t) }

    /** [approved] is ignored, as in External.apply: only the owner's Allow ([approveExternal]) passes the guard rail. */
    override fun applyExternal(ctx: Context, change: ExternalChange, by: String, approved: Boolean, now: Long): ApplyResult =
        write(ctx, "link-external", by) { d, log, t -> LinkHostCore.apply(d, log, change, by, t, zone(), X02Data::newUuid, X02Repo::execOp) }

    /** The owner's Undo (SyncPlan.undo passes by = "user"). */
    override fun undoExternal(ctx: Context, seq: Long, by: String, now: Long): ApplyResult =
        write(ctx, "link-undo", by) { d, log, t -> LinkHostCore.undo(d, log, seq, by, t, zone(), X02Data::newUuid, X02Repo::execOp) }

    override fun approveExternal(ctx: Context, change: ExternalChange, by: String, askedSeq: Long, now: Long): ApplyResult {
        if (askedSeq <= 0L) return LinkHostCore.refused()
        return write(ctx, "link-approved", by) { d, log, t ->
            LinkHostCore.approve(d, log, change, by, askedSeq, t, zone(), X02Data::newUuid, X02Repo::execOp)
        }
    }

    override fun denyExternal(ctx: Context, denied: Change, askedSeq: Long, now: Long): Change {
        if (askedSeq <= 0L) return denied
        val a = app(ctx)
        return try {
            val out = synchronized(Store.lock) {
                val (entry, back) = LinkHostCore.deny(ChangeStore.read(a), denied, askedSeq, System.currentTimeMillis())
                if (entry != null) ChangeStore.append(a, entry) else back
            }
            RepoOps.notifyChanged(a)   // Recent changes / Link screen redraw (no store change, no re-arm)
            out
        } catch (t: Throwable) {
            Log.e(TAG, "deny failed: ${t.javaClass.simpleName}")
            denied
        }
    }

    override fun appendChange(ctx: Context, c: Change): Change = try {
        val a = app(ctx)
        synchronized(Store.lock) { ChangeStore.append(a, c) }
    } catch (t: Throwable) { Log.e(TAG, "append failed: ${t.javaClass.simpleName}"); c }

    override fun syncDocJson(ctx: Context, now: Long): String? = try {
        val a = app(ctx)
        val (vn, vc) = versionOf(a)
        val doc = Backup.fromStore(Store.read(a), now, zone(), LinkHostCore.appVersionLabel(vn, vc), vc, Backup.SYNC)
        // 0.4 lane-L4:sync-no-clocks (D-B1): Link's server accepts doc version 1 only and a doc carrying CLOCKS is
        // written as version 2, so the sync doc must never hold it. Violation -> logged below, null = no upload.
        require(com.lulabs.wakelu.backup.Section.CLOCKS !in doc.sections) { "sync doc carries CLOCKS" }
        Backup.encode(doc, pretty = false)
    } catch (t: Throwable) { Log.e(TAG, "sync doc failed: ${t.javaClass.simpleName}"); null }

    /** Same test as 0.2's X02HostImpl: an alarm is ringing while the store lists an active ring. */
    override fun isRinging(ctx: Context): Boolean = try { Store.read(app(ctx)).active.isNotEmpty() } catch (t: Throwable) { false }

    override fun addListener(l: () -> Unit) { RepoOps.listeners.add(l) }
    override fun removeListener(l: () -> Unit) { RepoOps.listeners.remove(l) }

    // ---------------------------------------------------------------------------------------------------------------

    /** One atomic write: [run] decides on the fresh store + log inside RepoOps.mutate; its entry is appended in the same
     *  critical section (inLock), built from the final (stamped) store. */
    private fun write(ctx: Context, reason: String, by: String,
                      run: (StoreData, ChangeLog, Long) -> LinkHostCore.Step): ApplyResult {
        val a = app(ctx)
        var r = ApplyResult(ApplyStatus.REJECTED, "internal:not-run")
        var logged: Change? = null
        try {
            RepoOps.mutate(a, reason, by = by, log = false,
                inLock = { d1 -> logged = LinkHostCore.entryOf(r, d1)?.let { ChangeStore.append(a, it) } }) { d0, t ->
                val s = run(d0, ChangeStore.read(a), t)
                r = s.result
                s.store
            }
        } catch (t: Throwable) {
            return internal(reason, t)
        }
        (r.op as? Op.Delete)?.let { op ->   // like X02Repo: a deleted alarm's "missed" notification goes too
            try { a.getSystemService(android.app.NotificationManager::class.java)
                .cancel(com.lulabs.wakelu.alarm.Notifs.TAG_MISSED, op.alarmId.toInt()) } catch (t: Throwable) { }
        }
        Log.i(TAG, "$reason by=$by -> ${r.status} ${r.reason}")
        return r.copy(change = logged ?: r.change)
    }

    private fun versionOf(ctx: Context): Pair<String, Int> = version ?: try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        ((pi.versionName ?: "") to pi.longVersionCode.toInt()).also { version = it }
    } catch (t: Throwable) { "" to 0 }

    private fun internal(what: String, t: Throwable): ApplyResult {
        Log.e(TAG, "$what failed: ${t.javaClass.simpleName}")
        return ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
    }
}
