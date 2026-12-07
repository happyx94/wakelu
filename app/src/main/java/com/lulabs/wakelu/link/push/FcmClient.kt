package com.lulabs.wakelu.link.push

import android.content.Context
import com.lulabs.wakelu.link.LinkStore

/**
 * High-level FCM token API (what the Link module calls). Worker thread only.
 *  getToken: FIS creds -> Play services token request (BIND first, BROADCAST fallback) -> token (also cached).
 *  deleteToken: Play services delete request (same FID) -> FIS installation delete -> local state cleared.
 *
 * Attribution: token freshness (Store.Token.needsRefresh) and the identity-reset retry (GmsRpc) are ported from
 * firebase-android-sdk (https://github.com/firebase/firebase-android-sdk, commit 5b6db7c2), Copyright Google LLC,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0). Changes: Kotlin,
 * Android framework only.
 */
object FcmClient {
    private const val PREFS = "link_fcm"

    class TokenResult(val token: String?, val error: String?, val detail: String) {
        override fun toString() = if (token != null) "token=${FcmLog.redact(token)} $detail" else "error=$error $detail"
    }

    fun cachedToken(ctx: Context): String? = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", null)

    /** Store.Token.needsRefresh in firebase-messaging: re-request after 7 days or when the app version changed. */
    private const val REFRESH_MS = 7L * 24 * 60 * 60 * 1000
    fun needsRefresh(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("token", null) == null) return true
        val at = p.getLong("at", 0L)
        return now > at + REFRESH_MS || now < at || p.getString("appVer", "") != Gms.appVersionCode(ctx)
    }

    /** v1.4 (R-S2): forget the cached token so the next [getToken] asks Play services again; [resetIdentity] also drops
     *  the local Firebase installation (Fis.clear — the next request creates a new FID, which gets a new token). No
     *  network here. */
    fun forgetToken(ctx: Context, resetIdentity: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("token").remove("at").remove("appVer").commit()
        if (resetIdentity) Fis.clear(ctx)
    }

    fun getToken(ctx: Context, cfg: FcmConfig): TokenResult {
        if (!cfg.isComplete) return TokenResult(null, "not-configured", "")
        val av = Gms.availability(ctx)
        if (!av.usable) return TokenResult(null, "play-services-" + av.state, av.toString())
        var creds = try { Fis.creds(ctx, cfg) } catch (e: FisException) {
            return TokenResult(null, if (e.retryable) "fis-retry" else "fis-error", e.message ?: "")
        } catch (e: Exception) {
            return TokenResult(null, "fis-io", e.javaClass.simpleName + ": " + e.message)
        }
        // v1.5.1 (L8, Q2b N8): Link may have gone off while the installation was created (a register refused for good runs
        // in parallel with the switch-on token request): no token request then — the off path deletes the installation
        if (!LinkStore.enabled(ctx)) return TokenResult(null, "link-off", "")
        var res = request(ctx, Gms.tokenRequest(ctx, cfg.senderId, cfg.appId, creds.fid, creds.authToken, false))
        val err = res.error ?: ""
        if (err == "RST" || err == "INSTANCE_ID_RESET" || err.contains("FID_ALREADY_USED")) {
            // GmsRpc / GmsRegistrationClient: identity reset -> new FID, try exactly once more.
            FcmLog.w("token request said $err; new FID, one retry")
            Fis.clear(ctx)
            creds = try { Fis.creds(ctx, cfg) } catch (e: Exception) { return TokenResult(null, "fis-error", e.message ?: "") }
            if (!LinkStore.enabled(ctx)) return TokenResult(null, "link-off", "")   // L8 (N8): as above
            res = request(ctx, Gms.tokenRequest(ctx, cfg.senderId, cfg.appId, creds.fid, creds.authToken, false))
        }
        val t = res.token
        if (t != null) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("token", t)
            .putLong("at", System.currentTimeMillis()).putString("appVer", Gms.appVersionCode(ctx)).commit()
        return TokenResult(t, if (t == null) (res.error ?: "no-token") else null, res.toString())
    }

    fun deleteToken(ctx: Context, cfg: FcmConfig): TokenResult {
        val fid = Fis.storedFid(ctx)
        var detail = ""
        var error: String? = null
        if (fid != null && cfg.isComplete && Gms.availability(ctx).usable) {
            val auth = try { Fis.creds(ctx, cfg, allowCreate = false).authToken } catch (e: Exception) { null }
            val res = request(ctx, Gms.tokenRequest(ctx, cfg.senderId, cfg.appId, fid, auth, true))
            detail = res.toString()
            error = res.error
        }
        val fisCode = Fis.delete(ctx, cfg)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        return TokenResult(null, error, "$detail fisDelete=$fisCode")
    }

    /** BIND (what current SDKs use on modern Play services) first; BROADCAST (TOKEN_REQUEST) if BIND is refused. */
    fun request(ctx: Context, data: android.os.Bundle): Gms.RpcResult {
        val a = Gms.rpc(ctx, data, Gms.Transport.BIND)
        val e = a.error ?: return a
        if (!(e.startsWith("bind-") || e == "unsupported" || e == "no-data")) return a
        FcmLog.w("BIND transport failed ($e); trying BROADCAST")
        return Gms.rpc(ctx, android.os.Bundle(data), Gms.Transport.BROADCAST)
    }
}
