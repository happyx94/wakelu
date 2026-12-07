package com.lulabs.wakelu.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.StoreData
import java.time.LocalDate
import java.time.ZoneId

/** SyncPlan's environment on the real phone: the data layer through LinkHost. Reads are fresh on every call. */
class LinkEnv(private val ctx: Context, private val host: LinkHost, override val now: Long = System.currentTimeMillis()) : PlanEnv {
    override val zone: ZoneId = host.zone()
    override fun store(): StoreData = host.store(ctx)
    override fun log(): ChangeLog = host.changeLog(ctx)
    override fun evaluate(change: ExternalChange, by: String, approved: Boolean): ApplyResult = host.evaluate(ctx, change, by, approved, now)
    override fun apply(change: ExternalChange, by: String, approved: Boolean): ApplyResult = host.applyExternal(ctx, change, by, approved, now)
    override fun record(change: Change): Change = host.appendChange(ctx, change)
    override fun undo(seq: Long, by: String): ApplyResult = host.undoExternal(ctx, seq, by, now)
    override fun approve(change: ExternalChange, by: String, asked: Change): ApplyResult =
        host.approveExternal(ctx, change, by, asked.seq, now)
    override fun deny(denied: Change, asked: Change): Change = host.denyExternal(ctx, denied, asked.seq, now)
    val today: LocalDate get() = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
}

/*
 * Wakelu Link 0.3 — one sync run (always on LinkExec's thread): register if needed -> push token -> unsent acks ->
 * GET commands -> SyncPlan -> notifications -> acks (-> another page while `more`) -> PUT state. Stops at the first
 * non-retryable answer. Access refused (PROTOCOL v1.1) is never retried automatically: only an app open / the owner's
 * tap ([manual] = true) tries again.
 * v1.4: one SyncBudget per run (no request starts after 60 s, at most 30 requests, two kept for the PUT); the plan /
 * apply / commit / notify section holds LinkLocal and nothing else does here (no network call under it); the ack loop
 * stops at the first failure (AckDrain); the reply's serverNow judges expiry, `more` / a full page asks again, `push`
 * keeps the push token honest (PushPolicy). The caller (LinkJobs.afterRun) turns [Result.retry] into a persisted retry
 * job (backoffMs(failures)) and [Result.more] into a follow-up job (30 s).
 */
object LinkSync {
    private const val TAG = "WakeluLink"
    /** LinkHttp.Outcome.Net(BUDGET): the run's budget is used up — no request was made. */
    const val BUDGET = "budget"

    /** [retry]: a retryable failure (Net / 5xx / 429 / device gone). [more]: stopped at its budget with work left. */
    data class Result(val ok: Boolean, val retry: Boolean, val more: Boolean = false)

    private fun stop() = Result(false, false)

    fun run(ctx0: Context, reason: String, manual: Boolean): Result {
        val ctx = ctx0.applicationContext
        if (!LinkStore.unlocked(ctx)) return stop()
        val st0 = LinkStore.read(ctx)
        if (!st0.enabled) return stop()
        if (!manual && st0.status == ServerStatus.ACCESS_REFUSED) return stop()   // no retry loop on an edge refusal
        if (!manual && st0.status == ServerStatus.DEVICE_EXISTS) return stop()    // v1.3 M2: never auto-retried
        val creds = LinkCreds.get(ctx) ?: run {
            LinkStore.commitSync(ctx) { it.copy(status = ServerStatus.NO_CREDENTIALS, lastError = "no-credentials") }; return stop()
        }
        val host = LinkHost.of(ctx) ?: run {
            LinkStore.commitSync(ctx) { it.copy(status = ServerStatus.ERROR, lastError = "no-host") }; return stop()
        }
        val now = System.currentTimeMillis()
        val budget = SyncBudget({ SystemClock.elapsedRealtime() })
        fun call(method: String, path: String, body: String?, dev: LinkWire.Registered?, reserve: Int = 0): LinkHttp.Outcome =
            if (!budget.take(reserve)) LinkHttp.Outcome.Net(BUDGET) else LinkClient.call(ctx, method, path, body, creds, dev)

        // v1.5.1 (L7 fix 1): a "device gone" answer (409 offline: Link off elsewhere or the server's 72 h no-contact expiry;
        // 401 device-key) at the acks, the mailbox, a re-assert or the PUT makes THIS run register again with the kept key
        // (resume) and start over once (Resume) — push token again, then a full first upload (the server holds no mirror).
        passes@ for (pass in 0..Resume.IN_RUN) {
        // 1. register. v1.3 (M2): a kept device key is sent along (X-Wakelu-Device) so the server RESUMES this phone
        //    (same id + key); without one the register is keyless and the server allows it only while no other phone
        //    holds the slot or an enrolment window is open (else 409 device-exists, shown, never retried by itself).
        var device = LinkStore.device(ctx)
        val held = device   // v1.5.1 (R2-2(4)): the key this pass started with
        for (attempt in 0..1) {
            if (device == null || !LinkStore.read(ctx).registered) {
                val kept = device
                val o = call("POST", "/v1/phone/register", LinkWire.encodeRegister(), kept)
                if (kept != null && o is LinkHttp.Outcome.Auth && o.code == 401 && attempt == 0) {
                    // the server refused the kept key at register itself: it is dead, enrol keyless instead (once)
                    LinkStore.wipeDevice(ctx); device = null; continue
                }
                if (o !is LinkHttp.Outcome.Ok) {
                    // v1.5 (Q1 F11): refused for good (device-exists, Access / principal refused, any other 4xx): Link turns
                    // fully off here, the status line says why; network / 5xx / 429 keep the retry below
                    if (LinkHttp.registerTerminal(o)) { LinkSwitch.registerRefused(ctx, LinkHttp.statusOf(o), LinkHttp.errorCode(o)); return stop() }
                    return fail(ctx, o)
                }
                val r = (if (kept != null) LinkWire.decodeRegisterResume(o.body, kept) else LinkWire.decodeRegister(o.body))
                    ?: return fail(ctx, LinkHttp.Outcome.Client(200, "bad-register"))
                if (!LinkStore.enabled(ctx)) return stop()
                // v1.4 (R-N3): the key must be on disk before the phone counts as registered (a disk-full write keeps it
                // in memory for this process and is tried again on every sync). v1.5 (F12): a kept key the server no
                // longer held live comes back as NEW credentials: stored here, then Registration.after restarts the
                // device's seq and the next PUT is its full first upload. v1.5.1 (L7 fix 2): new credentials also queue
                // the re-assert of this phone's agent table (step 2b).
                if ((Registration.mustSave(kept, r) || LinkStore.deviceUnsaved()) && !LinkStore.saveDevice(ctx, r)) return fail(ctx, LinkHttp.Outcome.Client(0, "save-device"))
                val takeover = Registration.takeover(held, r, LinkWire.decodeRegisterPrevious(o.body))
                LinkStore.commitSync(ctx) { cur -> Registration.after(cur, kept, r).state.let { if (takeover) it.copy(takeoverAt = System.currentTimeMillis()) else it } }
                if (takeover) {
                    // v1.5.1 (security R2-2(4)): once, here — the Link screen keeps the line until it is dismissed
                    Log.i(TAG, "register gave new credentials while a key was held: takeover notice")
                    LinkNotifs.takeover(ctx)
                }
                device = r
            }
            // 2. push token (null token = tell the server there is none)
            val st = LinkStore.read(ctx)
            if (!st.pushTokenSent) {
                val o = call("POST", "/v1/phone/push-token", LinkWire.encodePushToken(st.pushToken.ifEmpty { null }), device)
                if (LinkHttp.deviceGone(o) && attempt == 0) {   // v1.3 M2: keep the key, register (resume) again
                    LinkStore.commitSync(ctx) { it.copy(registered = false) }; continue
                }
                if (o !is LinkHttp.Outcome.Ok) return fail(ctx, o)
                LinkStore.commitSync(ctx) { it.copy(pushTokenSent = it.pushToken == st.pushToken) }
            }
            break
        }
        val dev = device ?: return stop()
        // 2a. v1.4 (R-S1): a missing push token is asked for (first request after switch-on, or again after a failed
        //     fetch, with backoff). v1.5.1 (L8, Q2b N8): only once register (resume) succeeded, so a register refused
        //     for good (LinkSwitch.registerRefused) never fetches a token just to delete it; a new token is sent by the
        //     "token" sync onNewToken starts.
        LinkPushEntry.tokenIfDue(ctx)
        var more = false

        // 2b. v1.5.1 (L7 fix 2): after NEW credentials, before Link reports connected: this phone's agent table again —
        //     POST revoke for every agent removed here, POST level for every agent confirmed here (Reassert). Each name
        //     leaves the list once it landed (or the server doesn't know it / refused it for good); the rest stay for the
        //     next run. Nothing here on a resume (the list is empty).
        while (true) {
            val cur = LinkStore.read(ctx)
            val name = cur.reassert.firstOrNull() ?: break
            val c = Reassert.call(cur.agents, name)
            if (c != null) {
                val o = call("POST", c.path, c.body, dev, 1 + LinkReliability.UPLOAD_RESERVE)
                if (o is LinkHttp.Outcome.Net && o.why == BUDGET) return Result(false, false, more = true)
                when (Reassert.classify(o)) {
                    Reassert.Step.DONE -> {}
                    Reassert.Step.DROP -> Log.w(TAG, "re-assert ${if (c.revoke) "revoke" else "level"} refused for good: ${LinkHttp.errorCode(o)}")
                    Reassert.Step.GONE -> { if (Resume.again(o, pass)) { resumeMark(ctx); continue@passes }; return gone(ctx, o) }
                    Reassert.Step.STOP -> return fail(ctx, o)
                }
            }
            LinkStore.commitSync(ctx) { s -> s.copy(reassert = s.reassert.filter { it != name }) }
            if (!LinkStore.enabled(ctx)) return stop()
        }

        // 3. acks that could not be delivered last time (v1.4: stops at the first failure; one GET + the PUT stay possible)
        val unsent = LinkStore.read(ctx).unsentAcks
        if (unsent.isNotEmpty()) {
            val r = AckDrain.drain(unsent, budget, 1 + LinkReliability.UPLOAD_RESERVE) { a -> postAck(ctx, creds, dev, a) }
            val gone = (r.sent + r.dropped).map { it.commandId }.toSet()
            if (gone.isNotEmpty()) LinkStore.commitSync(ctx) { s -> s.copy(unsentAcks = s.unsentAcks.filter { it.commandId !in gone }) }
            if (r.dropped.isNotEmpty()) Log.w(TAG, "${r.dropped.size} ack(s) refused by the server for good: dropped")
            val stopped = r.stop   // (no continue@ from inside a lambda in Kotlin 1.9)
            if (stopped != null) { if (Resume.again(stopped, pass)) { resumeMark(ctx); continue@passes }; return failAck(ctx, stopped) }
            if (r.budgetHit) more = true
        }

        // 4. the mailbox, page by page (v1.4 R-N4: `more` / a full page -> the next page right away, inside the budget)
        var total = 0
        while (true) {
            val got = call("GET", "/v1/phone/commands", null, dev, LinkReliability.UPLOAD_RESERVE)
            if (got is LinkHttp.Outcome.Net && got.why == BUDGET) { more = true; break }
            if (LinkHttp.deviceGone(got)) {   // register (resume, key kept — v1.3 M2): in this run once, else on the retry
                if (Resume.again(got, pass)) { resumeMark(ctx); continue@passes }
                return gone(ctx, got)
            }
            if (got !is LinkHttp.Outcome.Ok) return fail(ctx, got)
            val phoneNow = System.currentTimeMillis()
            val env = LinkEnv(ctx, host, phoneNow)
            val cmds = LinkWire.decodeCommands(got.body, phoneNow, env.today)   // v1.4 R-N7: expiry at serverNow
            if (cmds.error != null) Log.w(TAG, "commands body unusable: ${cmds.error}")
            missedPush(ctx, cmds, phoneNow)   // 1.0 FXC (SHOULD-R1): before serverPush may change what "working" means
            serverPush(ctx, cmds.push, phoneNow)
            // R-M1: the only LinkLocal section of a sync — plan, apply, commit, notify. No network inside.
            val acks = LinkLocal.run section@{
                if (!LinkStore.enabled(ctx)) return@section null
                val plan = SyncPlan.processCommands(cmds.items, LinkStore.read(ctx), env)
                val exp = SyncPlan.expire(plan.state, env)
                // Only the plan's own fields; push token / acks may have changed on another thread meanwhile.
                // v1.5.1 (R2-8): approvalCodeNext is the plan's too (the counter its new approvals took codes from)
                LinkStore.commitSync(ctx) { cur -> cur.copy(pending = exp.state.pending, ledger = exp.state.ledger, undone = exp.state.undone,
                    approvalCodeNext = exp.state.approvalCodeNext) }
                val notices = plan.notices + exp.notices
                LinkNotifs.show(ctx, host, notices)
                LinkStore.commitSync(ctx) { cur -> SyncPlan.notifiedAfter(cur, notices) }   // R-N6: posted now
                plan.acks + exp.acks
            } ?: return stop()
            total += cmds.items.size
            if (acks.isNotEmpty()) {
                val r = AckDrain.drain(acks, budget, LinkReliability.UPLOAD_RESERVE) { a -> postAck(ctx, creds, dev, a) }
                if (r.rest.isNotEmpty()) keepUnsent(ctx, r.rest)
                if (r.dropped.isNotEmpty()) Log.w(TAG, "${r.dropped.size} ack(s) refused by the server for good: dropped")
                val stopped = r.stop
                if (stopped != null) { if (Resume.again(stopped, pass)) { resumeMark(ctx); continue@passes }; return failAck(ctx, stopped) }
                if (r.budgetHit) { more = true; break }
            }
            if (!cmds.truncated || cmds.items.isEmpty()) break   // an empty page never asks again
            if (!budget.canStart(LinkReliability.UPLOAD_RESERVE)) { more = true; break }
        }

        // 5. the mirror (every PUT carries the whole state: after a resume of an offline device it is the full first upload)
        val up = upload(ctx, host, creds, dev, now, budget)
        if (up is LinkHttp.Outcome.Net && up.why == BUDGET) {
            Log.i(TAG, "sync stopped at its budget ($reason): ${budget.used} request(s), ${budget.elapsed()} ms")
            return Result(false, false, more = true)
        }
        if (up != null) {
            // v1.5.1 (L7 fix 1): before, a 409 offline at the PUT was a plain error (status ERROR, no retry)
            if (LinkHttp.deviceGone(up)) { if (Resume.again(up, pass)) { resumeMark(ctx); continue@passes }; return gone(ctx, up) }
            return fail(ctx, up)
        }
        LinkStore.commitSync(ctx) { it.copy(status = ServerStatus.CONNECTED, lastSyncAt = now, lastContactAt = now, lastError = "", failures = 0) }
        LinkJobs.ensurePeriodic(ctx, withPush = PushPolicy.working(LinkStore.read(ctx)))
        Log.i(TAG, "sync ok ($reason): $total command(s), ${budget.used} request(s)${if (more) ", more to do" else ""}${if (pass > 0) ", after a resume" else ""}")
        return Result(true, false, more)
        }
        return stop()   // not reached: the last pass never continues (Resume.again is false there)
    }

    /** v1.5.1 (L7 fix 1): register (resume) again in this run. */
    private fun resumeMark(ctx: Context) {
        Log.i(TAG, "device gone: registering again (resume) in this run")
        LinkStore.commitSync(ctx) { Resume.mark(it) }
    }

    private fun postAck(ctx: Context, creds: LinkCreds.Creds, dev: LinkWire.Registered, a: Ack): LinkHttp.Outcome =
        LinkClient.call(ctx, "POST", "/v1/phone/commands/${a.commandId}/ack", LinkWire.encodeAck(a), creds, dev)

    /** Acks not delivered yet: kept for the next run (never lost: the server re-delivers until acked anyway). */
    private fun keepUnsent(ctx: Context, rest: List<Ack>) {
        LinkStore.commitSync(ctx) { s ->
            s.copy(unsentAcks = (s.unsentAcks.filter { u -> rest.none { it.commandId == u.commandId } } + rest).takeLast(LinkState.UNSENT_MAX))
        }
    }

    /** The ack loop stopped at [o]: a gone device registers again on the retry; anything else is a normal failure. */
    private fun failAck(ctx: Context, o: LinkHttp.Outcome): Result = if (LinkHttp.deviceGone(o)) gone(ctx, o) else fail(ctx, o)

    private fun gone(ctx: Context, o: LinkHttp.Outcome): Result {
        LinkStore.commitSync(ctx) { it.copy(registered = false, pushTokenSent = false, failures = it.failures + 1, lastError = LinkHttp.errorCode(o)) }
        return Result(false, true)
    }

    /** 1.0 FXC (SHOULD-R1): commands that waited [PushTrust.MISSED_AFTER_MS]+ with no push ping since the last good
     *  sync = this phone missed a push: remembered (pushMissedAt), so the periodic check stays at 30 min for the hold
     *  (the end of this sync re-schedules it through ensurePeriodic). Local only: nothing is sent anywhere. */
    private fun missedPush(ctx: Context, cmds: LinkWire.Commands, phoneNow: Long) {
        val created = cmds.items.mapNotNull { (it as? CommandDecode.Ok)?.cmd?.createdAt }
        if (created.isEmpty()) return
        val at = PushTrust.missed(LinkStore.read(ctx), created, phoneNow, LinkReliability.skew(phoneNow, cmds.serverNow)) ?: return
        LinkStore.commitSync(ctx) { it.copy(pushMissedAt = at) }
        Log.i(TAG, "a push did not wake Wakelu (commands waited with no ping): periodic check every 30 min for 72 h")
    }

    /** v1.4 (R-S2): the server said what it holds for our push. Anything but "ok" while the phone thinks the server has
     *  its token -> a fresh token is requested (bounded, PushPolicy.refresh) and the periodic job runs every 30 min. */
    private fun serverPush(ctx: Context, push: String?, now: Long) {
        if (push == null) return
        var out: PushPolicy.Out? = null
        LinkStore.commitSync(ctx) { cur -> PushPolicy.onServerPush(cur, push, now).also { out = it }.state }
        val o = out ?: return
        if (o.refresh) {
            Log.i(TAG, "server push=$push: requesting a fresh token${if (o.resetIdentity) " (new installation)" else ""}")
            LinkPushEntry.refreshToken(ctx, o.resetIdentity)
        }
        if (!PushPolicy.working(o.state)) LinkJobs.ensurePeriodic(ctx, withPush = false)
    }

    /** PUT /v1/phone/state. null = done; else the failure (v1.4 R-N2: a mirror that could not be built is one too). */
    fun upload(ctx: Context, host: LinkHost, creds: LinkCreds.Creds, dev: LinkWire.Registered, now: Long, budget: SyncBudget,
               retried: Boolean = false): LinkHttp.Outcome? {
        val doc = host.syncDocJson(ctx, now) ?: return LinkHttp.Outcome.Client(0, "upload:no-doc")
        val st = LinkStore.read(ctx)
        val d = host.store(ctx)
        val seq = st.deviceSeq + 1
        // v1.3 S6: `next` = the next SCHEDULED ring (LinkNext), never a snooze or a wake-up check re-ring
        val u = LinkWire.encodeUpload(doc, seq, host.zone().id, LinkNext.map(d, now, host.zone()), host.changeLog(ctx).entries, st.pending) { id ->
            d.group(id)?.uuid ?: ""
        }
        val body = u.body ?: run {
            Log.w(TAG, "upload not built: ${u.error}")
            return LinkHttp.Outcome.Client(0, "upload:" + (u.error ?: "unbuilt").filter { it.isLetterOrDigit() || it == '-' || it == ':' }.take(24))
        }
        if (!budget.take()) return LinkHttp.Outcome.Net(BUDGET)
        val o = LinkClient.call(ctx, "PUT", "/v1/phone/state", body, creds, dev)
        if (o is LinkHttp.Outcome.Client && o.error == "stale-seq" && o.storedSeq >= seq && !retried) {
            // the server holds a newer seq than we remember (state restored / cleared): continue after it, once
            LinkStore.commitSync(ctx) { it.copy(deviceSeq = o.storedSeq) }
            return upload(ctx, host, creds, dev, now, budget, retried = true)
        }
        if (o !is LinkHttp.Outcome.Ok) return o
        LinkStore.commitSync(ctx) { it.copy(deviceSeq = seq, lastContactAt = now) }
        serverPush(ctx, LinkWire.decodePushReply(o.body), now)
        return null
    }

    private fun fail(ctx: Context, o: LinkHttp.Outcome): Result {
        when (o) {
            LinkHttp.Outcome.Replaced -> { LinkSwitch.replaced(ctx); return stop() }
            is LinkHttp.Outcome.Net -> {
                if (o.why == "link-off") return stop()
                if (o.why == BUDGET) return Result(false, false, more = true)   // not a failure: the follow-up continues
            }
            else -> {}
        }
        val status = LinkHttp.statusOf(o)
        LinkStore.commitSync(ctx) {
            it.copy(status = status, lastError = LinkHttp.errorCode(o), failures = if (LinkHttp.retryable(o)) it.failures + 1 else it.failures)
        }
        return Result(false, LinkHttp.retryable(o))
    }

    /** Connected agents calls from the settings screen (on LinkUiExec, never the action path). v1.5.1 (L7 fix 1): a
     *  "device gone" answer while Link is on runs one sync on the Link thread (it registers again — resume — and does
     *  the full first upload) and then makes the call once more; only that second answer reaches the screen. */
    fun phoneCall(ctx: Context, method: String, path: String, body: String?, retried: Boolean = false): LinkHttp.Outcome {
        val creds = LinkCreds.get(ctx) ?: return LinkHttp.Outcome.Net("no-credentials")
        val dev = LinkStore.device(ctx) ?: return LinkHttp.Outcome.Net("not-registered")
        val o = LinkClient.call(ctx, method, path, body, creds, dev)
        if (o == LinkHttp.Outcome.Replaced) LinkSwitch.replaced(ctx)
        else if (o is LinkHttp.Outcome.AccessRefused) LinkStore.commitSync(ctx) { it.copy(status = ServerStatus.ACCESS_REFUSED, lastError = LinkHttp.errorCode(o)) }
        else if (Resume.uiRetry(o, LinkStore.enabled(ctx), retried) && !LinkExec.onThread()) {
            LinkStore.commitSync(ctx) { Resume.mark(it) }
            val done = java.util.concurrent.CountDownLatch(1)
            var r: Result? = null
            LinkExec.submit { try { r = LinkSync.run(ctx, "resume", manual = false) } finally { done.countDown() } }
            val finished = try { done.await(UI_RESUME_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (t: InterruptedException) { false }
            r?.let { LinkJobs.afterRun(ctx, it) }
            if (finished && LinkStore.enabled(ctx) && LinkStore.read(ctx).registered) return phoneCall(ctx, method, path, body, retried = true)
        }
        return o
    }

    /** How long a settings-screen call waits for its resume sync (a sync stops starting requests after 60 s). */
    private const val UI_RESUME_WAIT_MS = 70_000L
}
