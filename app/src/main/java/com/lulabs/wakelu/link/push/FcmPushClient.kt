package com.lulabs.wakelu.link.push

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.lulabs.wakelu.link.ComponentSwitch
import com.lulabs.wakelu.link.LinkNet
import com.lulabs.wakelu.link.LinkStore
import com.lulabs.wakelu.link.PushClient
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/*
 * Wakelu Link 0.3 — instant push through Google Play services.
 * Framework-only FCM client: Firebase Installations REST (Fis) + Play services token IPC (Gms) + the
 * c2dm RECEIVE receiver (LinkPushReceiver). No Firebase/AndroidX libraries.
 *
 * Network rules (promise P8, "internet only while Link is on"):
 *  - Fis.gate = LinkNet.allowed, the same choke point LinkClient uses (NetGate in LinkGate.kt): every FIS request needs
 *    Link on, except the Link-off deletion, which runs on the one-shot allowance LinkSwitch.off grants (at most one
 *    auth refresh + exactly one FIS DELETE; never a new installation). Nothing else in this package opens a socket
 *    (Gms is IPC to Play services).
 *  - getToken does nothing unless LinkStore.enabled at the moment it runs.
 *  - deleteToken runs once per Link-off on the push thread (never the caller's); skipped if Link is back on by then.
 * All blocking work runs on one "wakelu-link-push" thread, so get/delete are serialised in call order.
 */
object FcmPushClient : PushClient {
    private val exec: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "wakelu-link-push").apply { isDaemon = true } }

    init {
        Fis.gate = { ctx, kind -> LinkNet.allowed(ctx.applicationContext, kind) }
    }

    override fun isAvailable(ctx: Context): Boolean =
        FcmConfig.load(ctx).isComplete && Gms.availability(ctx).usable

    /** Cached token if still fresh (7 days, same app version — no IPC, no network), else a new token request. */
    override fun getToken(ctx: Context, cb: (String?) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            val tok = try {
                if (!LinkStore.enabled(app)) null
                else FcmClient.cachedToken(app)?.takeIf { !FcmClient.needsRefresh(app) }
                    ?: FcmClient.getToken(app, FcmConfig.load(app)).also { FcmLog.i("getToken: $it") }.token
            } catch (t: Throwable) {
                FcmLog.w("getToken failed", t); null
            }
            try { cb(tok) } catch (t: Throwable) { FcmLog.w("token callback failed", t) }
        }
    }

    /** v1.4 (R-S2): never the cached token — the server holds none / FCM unregistered ours / Play services reset it. */
    override fun refreshToken(ctx: Context, resetIdentity: Boolean, cb: (String?) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            val tok = try {
                if (!LinkStore.enabled(app)) null
                else {
                    FcmClient.forgetToken(app, resetIdentity)
                    FcmClient.getToken(app, FcmConfig.load(app)).also { FcmLog.i("refreshToken(reset=$resetIdentity): $it") }.token
                }
            } catch (t: Throwable) {
                FcmLog.w("refreshToken failed", t); null
            }
            try { cb(tok) } catch (t: Throwable) { FcmLog.w("token callback failed", t) }
        }
    }

    override fun deleteToken(ctx: Context) {
        val app = ctx.applicationContext
        exec.execute {
            if (LinkStore.enabled(app)) return@execute          // switched back on before we ran: keep the token
            try {
                FcmLog.i("deleteToken: " + FcmClient.deleteToken(app, FcmConfig.load(app)))
            } catch (t: Throwable) {
                FcmLog.w("deleteToken failed (local state cleared)", t)
            }
        }
    }

    /** FX2 (N4): only when the current setting differs (ComponentSwitch.needsChange): the manifest declares the receiver
     *  enabled="false", so DEFAULT already means off and a never-on phone's reconcile writes nothing. */
    override fun setReceiverEnabled(ctx: Context, on: Boolean) {
        val pm = ctx.packageManager
        val cn = ComponentName(ctx, LinkPushReceiver::class.java)
        val cur = try { pm.getComponentEnabledSetting(cn) } catch (t: Throwable) { -1 }
        if (!ComponentSwitch.needsChange(cur, on)) return
        pm.setComponentEnabledSetting(
            cn,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** For Settings / diagnostics: Play services state, e.g. "OK gms=264131038 …" (no network). */
    fun describe(ctx: Context): String = Gms.availability(ctx).toString() + " config=" + FcmConfig.load(ctx).isComplete
}
