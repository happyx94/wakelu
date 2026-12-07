package com.lulabs.wakelu.link

import android.content.Context
import android.util.Log

/*
 * Wakelu Link 0.3 — the switch (PROTOCOL §10, promises P1 / P9). OFF by default (LinkState() has enabled = false).
 *
 * Turning ON (after the owner confirmed the explainer dialog): enabled = true -> push receiver component enabled ->
 * periodic job -> one sync now; that sync requests the push token once register (resume) succeeded (v1.5.1 L8, Q2b N8:
 * a register refused for good never fetches a token just to delete it).
 * Turning OFF, in this order, so nothing can reach the network afterwards:
 *   1. enabled = false persisted (LinkNet's gate is closed from this instant; a running sync's results are dropped)
 *   2. every Link job cancelled            3. push receiver component disabled      4. push token deleted (unregister,
 *      on the push thread, through its own one-shot NetGate allowance: <= 1 FIS auth refresh + 1 FIS DELETE)
 *   5. ONE POST /v1/phone/offline through the single-use offline ticket (best effort). If it never arrives (the phone
 *      is offline), the server does the same by itself after 72 h without contact from this phone (v1.5.1, lane S6):
 *      device set offline, its copy of the alarms (mirror) deleted, push token cleared
 *   6. push token / approvals / ledger / unsent acks wiped (LinkState.offState), request notifications cancelled; open
 *      approvals logged as refused "link-off". PROTOCOL v1.3 (M2): the device id + key are KEPT (credentials to our own
 *      server in credential-encrypted storage, not network use — P8 unaffected), so switching Link on again RESUMES this
 *      phone with them instead of enrolling a new one. Only 409 replaced (another phone took the slot) deletes them.
 */
object LinkSwitch {
    private const val TAG = "WakeluLink"

    enum class Blocked { NONE, LOCKED, NO_HOST, NO_CREDENTIALS }

    fun canTurnOn(ctx: Context): Blocked = when {
        !LinkStore.unlocked(ctx) -> Blocked.LOCKED
        LinkHost.of(ctx) == null -> Blocked.NO_HOST
        LinkCreds.get(ctx) == null -> Blocked.NO_CREDENTIALS
        else -> Blocked.NONE
    }

    fun turnOn(ctx0: Context): Boolean {
        val ctx = ctx0.applicationContext
        if (canTurnOn(ctx) != Blocked.NONE) return false
        LinkNotifs.ensureChannels(ctx)   // FX2 (N1): before the first Link notification can be posted
        val push = PushClients.get()
        val avail = try { push.isAvailable(ctx) } catch (t: Throwable) { false }
        LinkStore.setEnabled(ctx, true) {
            it.copy(status = ServerStatus.CONNECTING, lastError = "", failures = 0, push = if (avail) PushMode.AVAILABLE else PushMode.UNAVAILABLE,
                pushToken = "", pushTokenSent = false, registered = false,   // v1.3 M2: register (resume) first
                serverPush = "", tokenFailures = 0, tokenAttemptAt = 0, tokenRefreshes = 0, lastPingAt = 0)   // 1.0 FXC: pings since on
        }
        if (avail) {
            try { push.setReceiverEnabled(ctx, true) } catch (t: Throwable) { Log.w(TAG, "receiver on failed: ${t.javaClass.simpleName}") }
            // v1.5.1 (L8, Q2b N8): no token request here — the switch-on sync asks for it after register (LinkSync step 2a);
            // a failure is retried there with backoff (R-S1)
        }
        LinkJobs.ensurePeriodic(ctx, withPush = false)   // 30 min until a token arrives (onNewToken widens it to 6 h)
        LinkJobs.syncNow(ctx, "switch-on")
        Link.notifyListeners()
        return true
    }

    fun turnOff(ctx0: Context) = off(ctx0.applicationContext, tellServer = true, finalStatus = ServerStatus.OFF)

    /** 409 replaced: another phone registered. Off without telling the server (it already knows) + a notice. */
    fun replaced(ctx: Context) {
        off(ctx.applicationContext, tellServer = false, finalStatus = ServerStatus.REPLACED)
        LinkNotifs.replaced(ctx.applicationContext)
    }

    /** v1.5 (Q1 F11): POST /v1/phone/register was refused for good (LinkHttp.registerTerminal: 409 device-exists, an
     *  Access / principal refusal, any other 4xx). Link turns fully off on this phone exactly like the switch (no job, no
     *  network, push token deleted, pending approvals dropped) but without the offline POST (the server never took this
     *  phone); the device key is kept (only 409 replaced deletes it). [status] + [error] stay for the status line
     *  (LinkState.REFUSED_OFF, LinkStatusView), until the owner switches Link on again. */
    fun registerRefused(ctx: Context, status: ServerStatus, error: String) {
        Log.i(TAG, "register refused ($error): Link off")
        off(ctx.applicationContext, tellServer = false, finalStatus = status, error = error)
    }

    private fun off(ctx: Context, tellServer: Boolean, finalStatus: ServerStatus, error: String = "") {
        val device = LinkStore.device(ctx)
        // 1. the gate closes
        LinkStore.setEnabled(ctx, false) { it.copy(status = finalStatus, lastError = error) }
        if (tellServer && device != null) LinkNet.grantOfflineTicket()
        // 2. - 4.
        LinkJobs.cancelAll(ctx)
        val push = PushClients.get()
        try { push.setReceiverEnabled(ctx, false) } catch (t: Throwable) { Log.w(TAG, "receiver off failed: ${t.javaClass.simpleName}") }
        // the push client's one-shot deletion allowance (NetGate: <= 1 FIS auth refresh + 1 FIS DELETE, never a create);
        // granted here, never by the push code itself
        LinkNet.grantPushDeleteTicket()
        try { push.deleteToken(ctx) } catch (t: Throwable) { Log.w(TAG, "token delete failed: ${t.javaClass.simpleName}") }
        LinkNotifs.cancelRequests(ctx)
        // 5. - 6. on the Link thread, after any sync that is still running
        LinkExec.submit {
            // v1.5.1 (security R2-11): again on the Link thread — a sync that was running at step 2 may have scheduled a
            // retry / follow-up job before it saw the closed gate
            LinkJobs.cancelAll(ctx)
            val creds = LinkCreds.get(ctx)
            if (tellServer && device != null && creds != null && !LinkStore.enabled(ctx)) LinkClient.call(ctx, "POST", LinkNet.ROUTE_OFFLINE, "{}", creds, device)
            LinkNet.revokeOfflineTicket()
            val host = LinkHost.of(ctx)
            // v1.4 (R-N12): always, also with no open approval (an asked-for change whose approval never got stored)
            if (host != null) LinkLocal.run {
                val st = LinkStore.read(ctx)
                if (!st.enabled) SyncPlan.dropAllPending(st, LinkEnv(ctx, host))
            }
            if (!LinkStore.read(ctx).enabled) {
                val keyLost = finalStatus == ServerStatus.REPLACED
                if (keyLost) LinkStore.wipeDevice(ctx)
                LinkStore.update(ctx) { LinkState.offState(it, keyLost) }
            }
            LinkNotifs.cancelRequests(ctx)
            Link.notifyListeners()
        }
        Link.notifyListeners()
    }

    /** Process start / app open: make the system state match the switch (jobs + receiver), never the other way round. */
    fun reconcile(ctx0: Context) {
        val ctx = ctx0.applicationContext
        if (!LinkStore.unlocked(ctx)) return
        LinkNotifs.ensureChannels(ctx)   // FX2 (N1): here (LinkLocalExec at process start), no longer on the main thread
        val st0 = LinkStore.read(ctx)
        val push = PushClients.get()
        if (st0.enabled) {
            // v1.4 (R-S1): push availability is re-checked (Play services updated / disabled since): only "can't work here"
            // is UNAVAILABLE; it becoming usable again starts a fresh token request
            val avail = try { push.isAvailable(ctx) } catch (t: Throwable) { false }
            val st = LinkStore.commitSync(ctx) { s ->
                when {
                    avail && s.push != PushMode.AVAILABLE -> s.copy(push = PushMode.AVAILABLE, tokenFailures = 0, tokenAttemptAt = 0)
                    !avail && s.push == PushMode.AVAILABLE -> PushPolicy.onToken(s, null, false, System.currentTimeMillis())
                    else -> s
                }
            }
            LinkJobs.ensurePeriodic(ctx, withPush = PushPolicy.working(st))
            try { push.setReceiverEnabled(ctx, st.push == PushMode.AVAILABLE) } catch (t: Throwable) {}
            if (st.push == PushMode.AVAILABLE && st.pushToken.isEmpty()) LinkPushEntry.tokenIfDue(ctx)
            // token freshness: the cached token comes back with no IPC / network while it is < 7 days old
            // and the app version is unchanged; a new one is stored + sent by onNewToken
            else if (st.push == PushMode.AVAILABLE) try {
                push.getToken(ctx) { t -> if (t != null && t != LinkStore.read(ctx).pushToken) LinkPushEntry.onNewToken(ctx, t) }
            } catch (t: Throwable) {}
            if (st.push != st0.push && !st.pushTokenSent) LinkJobs.syncNow(ctx, "push-changed")
        } else {
            if (LinkJobs.pending(ctx).isNotEmpty()) LinkJobs.cancelAll(ctx)
            // FX2 (N4): FcmPushClient writes the component setting only when it differs (ComponentSwitch.needsChange),
            // so a phone that never had Link on changes nothing here
            try { push.setReceiverEnabled(ctx, false) } catch (t: Throwable) {}
        }
    }
}
