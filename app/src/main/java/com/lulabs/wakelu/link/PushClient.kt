package com.lulabs.wakelu.link

import android.content.Context

/*
 * Wakelu Link 0.3 — instant push, behind an interface so the module builds and works without it. The implementation is
 * lane F's framework-only FCM client (link/push/FcmPushClient, chosen in PushClientFactory.kt); [NoPushClient] = no
 * Play-services push: Link syncs on app open + every 30 min while on (Settings says so).
 *
 * Contract for an implementation:
 *  - [isAvailable]: push can work on this phone right now (e.g. Google Play services present). Cheap, no network.
 *  - [getToken]: asynchronously obtain the registration token; call [cb] once with the token or null. Must not do any
 *    network work unless LinkStore.enabled(ctx) is true at the time of the call.
 *  - [deleteToken]: unregister (FCM token deletion) — called right after Link is switched off. Any HTTP it does goes
 *    through LinkNet.allowed with the one-shot deletion allowance LinkSwitch.off grants just before (NetGate).
 *  - Every socket an implementation opens must ask LinkNet.allowed first (P8 audit, INTEGRATION.md §6).
 *  - [setReceiverEnabled]: enable / disable the push receiver COMPONENT (PackageManager component state, DONT_KILL_APP),
 *    so while Link is off no push can even wake the app.
 *  - [refreshToken] (v1.4): like [getToken] but never the cached token: the server said it holds none / FCM unregistered
 *    ours, or Play services reset the token. [resetIdentity] = also start a new installation (a new FID gets a new
 *    token for sure).
 *  - The receiver forwards a data message {"t":"sync"} from our sender id, and FCM's "deleted_messages" notice (pushes
 *    were dropped: catch up), to [LinkPushEntry.onSyncPing], Play services' token-reset message (from "google.com/iid")
 *    to [LinkPushEntry.onTokenReset], and new tokens to [LinkPushEntry.onNewToken]. It ignores every other message and
 *    never reads alarm data from a push.
 */
interface PushClient {
    fun isAvailable(ctx: Context): Boolean
    fun getToken(ctx: Context, cb: (String?) -> Unit)
    fun refreshToken(ctx: Context, resetIdentity: Boolean, cb: (String?) -> Unit) = getToken(ctx, cb)
    fun deleteToken(ctx: Context)
    fun setReceiverEnabled(ctx: Context, on: Boolean)
}

/** No push in this build: every call is a no-op; Link falls back to app-open + 30-min periodic sync. */
object NoPushClient : PushClient {
    override fun isAvailable(ctx: Context) = false
    override fun getToken(ctx: Context, cb: (String?) -> Unit) = cb(null)
    override fun deleteToken(ctx: Context) {}
    override fun setReceiverEnabled(ctx: Context, on: Boolean) {}
}

/** Entry points for the push receiver (lane F) and the token plumbing. All cheap, no network themselves: they update
 *  LinkState atomically and schedule jobs / a token request on the push thread. */
object LinkPushEntry {
    /** A {"t":"sync"} data message (or FCM's deleted_messages) arrived: the token works (PushPolicy.onPing). */
    fun onSyncPing(ctx: Context) {
        val app = ctx.applicationContext
        if (!LinkStore.unlocked(app) || !LinkStore.enabled(app)) return
        LinkStore.commitSync(app) { PushTrust.pinged(PushPolicy.onPing(it), System.currentTimeMillis()) }   // 1.0 FXC: + ping time
        LinkJobs.syncNow(app, "push")
    }

    /**
     * A token request answered ([token] null = none). v1.4 (R-S1): PushPolicy.onToken — only "push can't work here"
     * (no Play services / no Firebase config) makes push UNAVAILABLE; a failed fetch keeps AVAILABLE and is retried with
     * backoff by [tokenIfDue] (next sync, next reconcile). A changed token is stored and sent by the next sync.
     */
    fun onNewToken(ctx: Context, token: String?) {
        val app = ctx.applicationContext
        if (!LinkStore.unlocked(app) || !LinkStore.enabled(app)) return
        val available = try { PushClients.get().isAvailable(app) } catch (t: Throwable) { false }
        val before = LinkStore.read(app)
        val after = LinkStore.commitSync(app) { PushPolicy.onToken(it, token, available, System.currentTimeMillis()) }
        LinkJobs.ensurePeriodic(app, withPush = PushPolicy.working(after))
        val changed = after.pushToken != before.pushToken || after.push != before.push || (before.pushTokenSent && !after.pushTokenSent)
        if (changed && !after.pushTokenSent) LinkJobs.syncNow(app, "token")
        if (changed) Link.notifyListeners()   // Q3 NEW-1: an open Link screen shows the new push state
    }

    /** R-S1: push can work here but the phone has no token (an earlier fetch failed): ask again once its backoff is over. */
    fun tokenIfDue(ctx: Context) {
        val app = ctx.applicationContext
        if (!LinkStore.unlocked(app)) return
        val now = System.currentTimeMillis()
        var due = false
        LinkStore.commitSync(app) { st -> if (PushPolicy.tokenDue(st, now)) { due = true; PushPolicy.attempt(st, now) } else st }
        if (!due) return
        try { PushClients.get().getToken(app) { t -> onNewToken(app, t) } } catch (t: Throwable) { onNewToken(app, null) }
    }

    /** v1.4 (R-S2): the server holds no working token for us — a fresh one, never the cached one. The caller already
     *  dropped the cached token from LinkState (PushPolicy.refresh). */
    fun refreshToken(ctx: Context, resetIdentity: Boolean) {
        val app = ctx.applicationContext
        if (!LinkStore.unlocked(app) || !LinkStore.enabled(app)) return
        LinkJobs.ensurePeriodic(app, withPush = false)   // 30 min until push is "ok" again
        try { PushClients.get().refreshToken(app, resetIdentity) { t -> onNewToken(app, t) } } catch (t: Throwable) { onNewToken(app, null) }
    }

    /** v1.4: Play services said our token was reset (a message from "google.com/iid"; no data is read from it). */
    fun onTokenReset(ctx: Context) {
        val app = ctx.applicationContext
        if (!LinkStore.unlocked(app) || !LinkStore.enabled(app)) return
        var out: PushPolicy.Out? = null
        LinkStore.commitSync(app) { st -> PushPolicy.refresh(st, System.currentTimeMillis()).also { out = it }.state }
        val o = out ?: return
        if (o.refresh) refreshToken(app, o.resetIdentity)
    }
}
