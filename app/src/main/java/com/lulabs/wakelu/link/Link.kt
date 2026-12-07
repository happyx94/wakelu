package com.lulabs.wakelu.link

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/*
 * Wakelu Link 0.3 — the hooks Phase B calls from the existing app (INTEGRATION.md). Every hook is cheap, never throws,
 * does nothing while Link is off (no file beyond Link's own small state is read, nothing is scheduled), and does
 * nothing before the first unlock (WakeluApp.onCreate also runs in direct boot).
 */
object Link {
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastOpenSync = 0L
    private const val OPEN_SYNC_GAP_MS = 60_000L

    /** WakeluApp.onCreate: make jobs / push receiver match the switch. v1.4 (R-N1): the reconcile (state file,
     *  JobScheduler, PackageManager) runs on LinkLocalExec. FX2 (N1): so do the channels now (LinkSwitch.reconcile ->
     *  LinkNotifs.ensureChannels); nothing of Link runs on the main thread here beyond the unlock check + one enqueue. */
    fun onProcessStart(ctx: Context) {
        if (!com.lulabs.wakelu.BuildFlavor.link(ctx)) return   // 1.0 lane P: the Play build has no Link
        try {
            if (LinkStore.unlocked(ctx)) onUnlocked(ctx)
        } catch (t: Throwable) {}
    }

    /** v1.4 (R-N11): BOOT_COMPLETED / USER_UNLOCKED (the first moment Link's credential-encrypted state is readable
     *  after a reboot): the same reconcile, in the background — persisted jobs come back by themselves; this re-checks
     *  push and re-requests a token that is missing. Nothing while locked or while Link is off (beyond cancelling). */
    fun onUnlocked(ctx: Context) {
        if (!com.lulabs.wakelu.BuildFlavor.link(ctx)) return   // 1.0 lane P: the Play build has no Link
        try {
            val app = ctx.applicationContext
            if (!LinkStore.unlocked(app)) return
            LinkLocalExec.submit { LinkSwitch.reconcile(app) }
        } catch (t: Throwable) {}
    }

    private val local = LocalUpload()
    @Volatile private var localCtx: Context? = null
    private val localFire = Runnable { fireLocal() }

    /**
     * RepoOps.notifyChanged — every owner / system write of alarms, groups and days off ends there (Phase B hook) —
     * while Link is on. v1.5 (emulator QA F4): the persisted 7302 job stays the backstop (it survives this process),
     * and 1.5 s after the last change one sync runs right here (LinkExec), so a list switch, widget toggle or days-off
     * edit reaches the mirror in ~2 s instead of the 30–44 s the system took to run the job. That sync cancels the
     * backstop when it uploaded everything. A change a running sync applies (an agent command, on LinkExec) is uploaded
     * by that sync. Link off: nothing (no timer, no job, no network).
     * FX2 (S1): RepoOps.notifyChanged calls this first, possibly on the main thread inside the ring broadcast. The caller
     * pays only for reading which thread it is on and one LinkLocalExec enqueue; the unlock / switch checks (state file),
     * the generation bump, the JobScheduler call and the timer run in [localChanged] on LinkLocalExec. [inSync] keeps
     * its meaning: it is read here, on the caller's thread (true only on LinkExec during a sync).
     */
    fun onLocalChange(ctx: Context) {
        if (!com.lulabs.wakelu.BuildFlavor.link(ctx)) return   // 1.0 lane P: the Play build has no Link
        try {
            val inSync = LinkExec.onThread()
            val app = ctx.applicationContext
            LinkLocalExec.submit { localChanged(app, inSync) }
        } catch (t: Throwable) {}
    }

    /** FX2 (S1), on LinkLocalExec. The generation bump comes BEFORE the backstop job is scheduled: a "local" sync that
     *  checks cancelBackstop in between sees the newer generation and leaves the new job alone. */
    private fun localChanged(app: Context, inSync: Boolean) {
        try {
            if (!LinkStore.unlocked(app) || !LinkStore.enabled(app)) return
            val delay = local.onChange(enabled = true, inSync = inSync)
            LinkJobs.uploadSoon(app)   // the backstop, as before v1.5
            if (delay == null) return
            localCtx = app
            main.removeCallbacks(localFire)
            main.postDelayed(localFire, delay)
        } catch (t: Throwable) {}
    }

    /** The debounce timer (main thread): only an enqueue. FX2 (S1): the switch check (state file) and the covered
     *  generation are read on LinkExec, right before the sync starts — every change counted by then is uploaded by it. */
    private fun fireLocal() {
        try {
            val app = localCtx ?: return
            LinkExec.submit {
                val covered = local.onFire(LinkStore.unlocked(app) && LinkStore.enabled(app)) ?: return@submit
                val r = LinkSync.run(app, "local", manual = false)
                if (local.cancelBackstop(r.ok, covered)) LinkJobs.cancelUpload(app)
                LinkJobs.afterRun(app, r)
                notifyListeners()
            }
        } catch (t: Throwable) {}
    }

    /** MainActivity.onResume: a sync (at most once a minute) — the no-push fallback, and the retry after Access refused. */
    fun onAppOpen(ctx: Context) {
        if (!com.lulabs.wakelu.BuildFlavor.link(ctx)) return   // 1.0 lane P: the Play build has no Link
        try {
            if (!LinkStore.unlocked(ctx) || !LinkStore.enabled(ctx)) return
            val now = System.currentTimeMillis()
            if (now - lastOpenSync < OPEN_SYNC_GAP_MS) return
            lastOpenSync = now
            val app = ctx.applicationContext
            LinkExec.submit {
                val r = LinkSync.run(app, "open", manual = true)
                LinkJobs.afterRun(app, r)   // v1.4 (R-S3): a failed open sync retries too (persisted, backoff)
                notifyListeners()
            }
        } catch (t: Throwable) {}
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** Fires the Link screen's listeners on the main thread. */
    fun notifyListeners() {
        main.post { for (l in listeners) try { l() } catch (t: Throwable) {} }
    }
}
