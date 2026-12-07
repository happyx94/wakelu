package com.lulabs.wakelu.link

import android.app.ActivityManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/*
 * Wakelu Link 0.3 — background sync with the framework JobScheduler (no WorkManager). Exactly three job ids, all with
 * a network constraint, ALL PERSISTED across reboot (v1.4 R-S3; RECEIVE_BOOT_COMPLETED is in the app manifest), all
 * cancelled when Link goes off:
 *   7301 NOW       expedited (push ping / Allow / Undo / switch on); falls back to a normal job if the expedited quota
 *                  is used up. v1.4: also the RETRY after a retryable failure of any run (not expedited, minimum
 *                  latency LinkHttp.backoffMs(failures), runs once the network is back) and the FOLLOW-UP of a run that
 *                  stopped at its budget with work left (30 s)
 *   7302 UPLOAD    a local edit: debounced 3 s, so ten quick edits are one upload. v1.5 (F4): the BACKSTOP — Link
 *                  .onLocalChange also runs one in-process sync 1.5 s after the last edit and cancels this job when that
 *                  sync uploaded everything
 *   7303 PERIODIC  every 30 min without working push (no Play services / no token / the server holds none), every 6 h
 *                  with push. 1.0 FXC (SHOULD-R1): 6 h only when the phone can also TRUST push to wake it in the
 *                  background (PushTrust: not a battery-optimized Xiaomi, not background-restricted, not in the
 *                  RESTRICTED standby bucket, no missed push in the last 72 h); else 30 min
 * v1.4 (R-N13): a NOW / UPLOAD request that arrives while that job runs is not rescheduled over it (that would stop the
 * running job); it is remembered and scheduled when the run ends. P8: nothing is scheduled while Link is off.
 */
object LinkJobs {
    private const val TAG = "WakeluLink"
    const val ID_NOW = 7301
    const val ID_UPLOAD = 7302
    const val ID_PERIODIC = 7303
    val IDS = intArrayOf(ID_NOW, ID_UPLOAD, ID_PERIODIC)

    const val EXTRA_REASON = "reason"
    const val PERIOD_NO_PUSH_MS = PushTrust.PERIOD_NO_PUSH_MS
    const val PERIOD_PUSH_MS = PushTrust.PERIOD_PUSH_MS
    private const val DEBOUNCE_MS = 3_000L

    /** Job ids whose run is in flight (onStartJob .. its LinkExec task finished) -> requests that came in meanwhile. */
    private val running: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val again = ConcurrentHashMap<Int, String>()

    private fun js(ctx: Context): JobScheduler? = ctx.getSystemService(JobScheduler::class.java)
    private fun cn(ctx: Context) = ComponentName(ctx, LinkJobService::class.java)
    private fun extras(reason: String) = PersistableBundle().apply { putString(EXTRA_REASON, reason) }

    fun syncNow(ctx: Context, reason: String) {
        if (!LinkStore.enabled(ctx)) return
        if (ID_NOW in running) { again[ID_NOW] = reason; return }   // R-N13: after the running sync, not over it
        val s = js(ctx) ?: return
        val expedited = JobInfo.Builder(ID_NOW, cn(ctx))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setExpedited(true)
            .setPersisted(true)   // expedited jobs may be persisted (JobInfo.Builder: network, storage-not-low, persistence)
            .setExtras(extras(reason))
            .build()
        val r = try { s.schedule(expedited) } catch (t: Throwable) { JobScheduler.RESULT_FAILURE }
        if (r == JobScheduler.RESULT_SUCCESS) return
        schedule(ctx, ID_NOW, reason, latencyMs = 0)
    }

    fun uploadSoon(ctx: Context) {
        if (!LinkStore.enabled(ctx)) return
        if (ID_UPLOAD in running) { again[ID_UPLOAD] = "local"; return }
        schedule(ctx, ID_UPLOAD, "local", latencyMs = DEBOUNCE_MS)
    }

    /** v1.5 (F4): the in-process local upload (Link.onLocalChange) uploaded everything: the waiting 7302 backstop would
     *  only repeat it. A 7302 run already in flight is left alone. */
    fun cancelUpload(ctx: Context) {
        if (ID_UPLOAD in running) return
        try { js(ctx)?.cancel(ID_UPLOAD) } catch (t: Throwable) {}
    }

    /** v1.4 (R-S3): a run failed with a retryable outcome (Net / 5xx / 429 / device gone): one persisted sync once the
     *  network is back, at least backoffMs(failures) later. A NOW job already waiting (a push ping, an Allow) is kept. */
    fun retryLater(ctx: Context, failures: Int, reason: String = "retry", ownNowRun: Boolean = false) =
        later(ctx, LinkHttp.backoffMs(failures), reason, ownNowRun)

    /** v1.4: a run stopped at its budget with acks / pages left: the next run in 30 s. */
    fun followUp(ctx: Context, ownNowRun: Boolean = false) = later(ctx, LinkReliability.FOLLOW_UP_MS, "more", ownNowRun)

    /** [ownNowRun] (QE1 SHOULD-1, Nov 10): called as a 7301 run ends. Right after jobFinished JobScheduler still lists that
     *  finishing 7301 as pending, so the "a NOW job already waiting is kept" check dropped every retry after a failed
     *  push sync (no retry for 10+ min on the emulator). While 7301 runs, nothing else schedules 7301 (syncNow / later
     *  park in [again], R-N13), so the pending 7301 is the run itself: schedule over it. */
    private fun later(ctx: Context, latencyMs: Long, reason: String, ownNowRun: Boolean = false) {
        if (!LinkStore.enabled(ctx)) return
        if (ID_NOW in running) { again.putIfAbsent(ID_NOW, reason); return }
        if (!ownNowRun) {
            val pending = try { js(ctx)?.getPendingJob(ID_NOW) } catch (t: Throwable) { null }
            if (pending != null) return
        }
        schedule(ctx, ID_NOW, reason, latencyMs)
    }

    private fun schedule(ctx: Context, id: Int, reason: String, latencyMs: Long) {
        try {
            val b = JobInfo.Builder(id, cn(ctx))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .setExtras(extras(reason))
            if (latencyMs > 0) b.setMinimumLatency(latencyMs)
            js(ctx)?.schedule(b.build())
        } catch (t: Throwable) { Log.w(TAG, "schedule $id failed: ${t.javaClass.simpleName}") }
    }

    /** (Re)schedules the periodic safety sync for the current push mode. Same interval already pending = no-op.
     *  [withPush] = push works as far as the phone and the server know (PushPolicy.working); 1.0 FXC (SHOULD-R1): the
     *  6 h interval also needs PushTrust's verdict on this phone's own signals, read here on every call. */
    fun ensurePeriodic(ctx: Context, withPush: Boolean) {
        if (!LinkStore.enabled(ctx)) return
        // R-N13: re-scheduling the periodic job while it runs would stop that run: done when it ends instead
        if (ID_PERIODIC in running) { again[ID_PERIODIC] = if (withPush) "push" else "no-push"; return }
        val s = js(ctx) ?: return
        val why = if (withPush) LinkDevice.why(ctx, LinkStore.read(ctx)) else PushTrust.Why.NONE
        val period = PushTrust.periodMs(withPush, why == PushTrust.Why.NONE)
        val cur = try { s.getPendingJob(ID_PERIODIC) } catch (t: Throwable) { null }
        if (cur != null && cur.intervalMillis == period) return
        Log.i(TAG, "periodic sync every ${period / 60_000} min (push ${if (withPush) "working" else "off"}, trust $why)")
        try {
            s.schedule(JobInfo.Builder(ID_PERIODIC, cn(ctx))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(period)
                .setPersisted(true)
                .setExtras(extras("periodic"))
                .build())
        } catch (t: Throwable) { Log.w(TAG, "schedule periodic failed: ${t.javaClass.simpleName}") }
    }

    fun cancelAll(ctx: Context) {
        again.clear()
        val s = js(ctx) ?: return
        for (id in IDS) try { s.cancel(id) } catch (t: Throwable) {}
    }

    fun pending(ctx: Context): List<Int> {
        val s = js(ctx) ?: return emptyList()
        return IDS.filter { id -> try { s.getPendingJob(id) != null } catch (t: Throwable) { false } }
    }

    internal fun started(id: Int) { running.add(id) }

    /** A job's run ended (after jobFinished): what came in meanwhile first, else the run's own retry / follow-up. */
    internal fun ended(ctx: Context, id: Int, r: LinkSync.Result) {
        running.remove(id)
        val wanted = again.remove(id)
        when {
            id == ID_PERIODIC -> { if (wanted != null) ensurePeriodic(ctx, wanted == "push"); afterRun(ctx, r) }
            wanted != null && id == ID_UPLOAD -> uploadSoon(ctx)
            wanted != null -> syncNow(ctx, wanted)
            else -> afterRun(ctx, r, ownNowRun = id == ID_NOW)
        }
    }

    /** Any run's result (a job's, or the app-open sync's): retry with backoff, or follow up. Nothing while Link is off.
     *  [ownNowRun] = the run that ended is the 7301 job itself (see [later]). */
    fun afterRun(ctx: Context, r: LinkSync.Result, ownNowRun: Boolean = false) {
        when {
            r.retry -> retryLater(ctx, LinkStore.read(ctx).failures, ownNowRun = ownNowRun)
            r.more -> followUp(ctx, ownNowRun)
        }
    }
}

/** 1.0 FXC (SHOULD-R1): this phone's own push-trust signals for PushTrust — cheap local system calls, no network, no
 *  permission (own package). A signal that can't be read is null (PushTrust: unknown battery state on a Xiaomi = not
 *  exempt). */
object LinkDevice {
    fun signals(ctx: Context): PushTrust.Device {
        val battery = try { ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) } catch (t: Throwable) { null }
        val restricted = try { ctx.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted } catch (t: Throwable) { null }
        val bucket = try { ctx.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket } catch (t: Throwable) { null }
        val xiaomi = try { com.lulabs.wakelu.alarm.HealthChecks.isXiaomi() } catch (t: Throwable) { false }
        return PushTrust.Device(xiaomi, battery, restricted, standbyRestricted = bucket == UsageStatsManager.STANDBY_BUCKET_RESTRICTED)
    }

    fun why(ctx: Context, st: LinkState): PushTrust.Why = PushTrust.why(signals(ctx), st, System.currentTimeMillis())
}

class LinkJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        if (!LinkStore.unlocked(ctx) || !LinkStore.enabled(ctx)) return false
        val reason = params.extras.getString(LinkJobs.EXTRA_REASON) ?: "job"
        val id = params.jobId
        LinkJobs.started(id)
        LinkExec.submit {
            var r = LinkSync.Result(false, false)
            try {
                r = LinkSync.run(ctx, reason, manual = false)
            } finally {
                // v1.4 (R-S3): never the job's own reschedule — retries go through LinkJobs.afterRun (persisted, network,
                // backoffMs(failures)), the same for the periodic job, whose own retry would wait a full period
                try { jobFinished(params, false) } catch (t: Throwable) {}
                LinkJobs.ended(ctx, id, r)
                // Q3 NEW-1 (Nov 9): job syncs (switch-on, token, push, periodic) change what the Link screen shows (push
                // state, last sync); an open Link screen redraws (no-op without listeners) — before, only local/open did.
                Link.notifyListeners()
            }
        }
        return true
    }

    /** Stopped by the system (network lost, quota): retry later unless Link went off. */
    override fun onStopJob(params: JobParameters): Boolean = LinkStore.enabled(applicationContext)

    /** QE1 NIT-2: API 34+ logs "onNetworkChanged() not implemented" without this. A sync uses whatever network is up. */
    override fun onNetworkChanged(params: JobParameters) {}
}
