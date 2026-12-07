package com.lulabs.wakelu.link.push

import android.content.Context
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.util.Base64
import com.lulabs.wakelu.link.LinkIo
import com.lulabs.wakelu.link.NetGate
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPOutputStream

class FisException(val code: Int, msg: String, val retryable: Boolean) : IOException(msg)

/** FID + its current FIS auth token. */
class FisCreds(val fid: String, val authToken: String)

/**
 * Firebase Installations (FIS) REST client, framework only. Port of firebase-android-sdk
 * firebase-installations/.../remote/FirebaseInstallationServiceClient.java + RandomFidGenerator.java + Utils.java
 * (commit 5b6db7c219ce55ac262e906ddc43395c636c003d): same endpoints, headers, gzip body, FIS_v2 auth, 1 h refresh
 * buffer. Blocking: call from a worker thread only. State lives in SharedPreferences "link_fis" (app-private).
 *
 * Attribution: protocol details ported from firebase-android-sdk (https://github.com/firebase/firebase-android-sdk),
 * Copyright Google LLC, licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Changes: rewritten in Kotlin on the Android framework only, plus Wakelu Link's network gate.
 *
 * Network (promise P8): this is the only file in link/push/ that opens a socket, and every request first asks
 * [gate] with its kind (NetGate.FIS_*): create / refresh need Link on; the Link-off deletion uses LinkSwitch.off's
 * one-shot allowance (at most one FIS_DELETE_AUTH refresh + exactly one FIS_DELETE).
 */
object Fis {
    private const val BASE = "https://firebaseinstallations.googleapis.com/v1/"

    /** Same "a:<version>" shape the official SDK sends; 20.0.0 = latest released firebase-installations. */
    const val SDK_VERSION = "a:20.0.0"
    private const val PREFS = "link_fis"
    private const val REFRESH_BUFFER_S = 3600L
    private const val TIMEOUT_MS = 10_000

    /** TrafficStats tag on every Link socket, so a netstats/tcpdump check can attribute (or rule out) Link traffic. */
    const val TRAFFIC_TAG = 0x4C4E4B31 // "LNK1"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Network gate checked before EVERY FIS request, with the request's kind (NetGate.FIS_*). Closed by default;
     * FcmPushClient points it at LinkNet.allowed (Link on, or LinkSwitch.off's one-shot deletion allowance).
     */
    @Volatile
    var gate: (Context, String) -> Boolean = { _, _ -> false }

    fun storedFid(ctx: Context): String? = prefs(ctx).getString("fid", null)

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().commit()
    }

    /**
     * Returns a FID with an auth token valid for at least one more hour, creating the installation if needed.
     * allowCreate=false (token deletion): never registers a new installation; throws FisException(404) instead.
     */
    @Synchronized
    fun creds(ctx: Context, cfg: FcmConfig, forceRefresh: Boolean = false, allowCreate: Boolean = true): FisCreds {
        val p = prefs(ctx)
        if (p.getString("fid", null) == null || p.getString("refresh", null) == null) {
            if (!allowCreate) throw FisException(404, "no installation", false)
            register(ctx, cfg)
        }
        val now = System.currentTimeMillis() / 1000
        val token = p.getString("auth", null)
        if (!forceRefresh && token != null && p.getLong("authExp", 0) > now + REFRESH_BUFFER_S) {
            return FisCreds(p.getString("fid", null)!!, token)
        }
        try {
            generateAuthToken(ctx, cfg, if (allowCreate) NetGate.FIS_AUTH else NetGate.FIS_DELETE_AUTH)
        } catch (e: FisException) {
            if (e.code != 401 && e.code != 404) throw e
            if (!allowCreate) throw e
            FcmLog.w("FIS refresh token rejected (${e.code}); re-registering")
            clear(ctx)
            register(ctx, cfg)
        }
        return FisCreds(p.getString("fid", null)!!, p.getString("auth", null)!!)
    }

    private fun register(ctx: Context, cfg: FcmConfig) {
        val fid = newFid()
        val body = JSONObject()
            .put("fid", fid).put("appId", cfg.appId).put("authVersion", "FIS_v2").put("sdkVersion", SDK_VERSION)
        val (code, text) = http(ctx, cfg, NetGate.FIS_CREATE, "POST", "projects/${cfg.projectId}/installations", body.toString(), null)
        if (code !in 200..299) throw FisException(code, "FIS create HTTP $code ${errorSummary(text)}", code == 429 || code >= 500)
        val j = JSONObject(text)
        val auth = j.getJSONObject("authToken")
        val now = System.currentTimeMillis() / 1000
        val serverFid = j.optString("fid", fid)
        prefs(ctx).edit()
            .putString("fid", serverFid)
            .putString("refresh", j.getString("refreshToken"))
            .putString("auth", auth.getString("token"))
            .putLong("authExp", now + parseExpiresIn(auth.optString("expiresIn")))
            .commit()
        FcmLog.i("FIS created installation fid=${FcmLog.redact(serverFid)} (sent fid kept: ${serverFid == fid}) expiresIn=${auth.optString("expiresIn")}")
    }

    private fun generateAuthToken(ctx: Context, cfg: FcmConfig, kind: String) {
        val p = prefs(ctx)
        val fid = p.getString("fid", null)!!
        val body = JSONObject().put("installation", JSONObject().put("sdkVersion", SDK_VERSION))
        val (code, text) = http(ctx, cfg, kind, "POST", "projects/${cfg.projectId}/installations/$fid/authTokens:generate",
            body.toString(), p.getString("refresh", null))
        if (code !in 200..299) throw FisException(code, "FIS authTokens:generate HTTP $code ${errorSummary(text)}", code == 429 || code >= 500)
        val j = JSONObject(text)
        val now = System.currentTimeMillis() / 1000
        p.edit().putString("auth", j.getString("token")).putLong("authExp", now + parseExpiresIn(j.optString("expiresIn"))).commit()
        FcmLog.i("FIS auth token refreshed expiresIn=${j.optString("expiresIn")}")
    }

    /** Deletes the installation server-side (200/401/404 all mean gone) and always clears local state. */
    fun delete(ctx: Context, cfg: FcmConfig): Int {
        val p = prefs(ctx)
        val fid = p.getString("fid", null)
        val refresh = p.getString("refresh", null)
        if (fid == null || refresh == null || !cfg.isComplete) {
            clear(ctx); return 0
        }
        return try {
            val (code, text) = http(ctx, cfg, NetGate.FIS_DELETE, "DELETE", "projects/${cfg.projectId}/installations/$fid", null, refresh)
            FcmLog.i("FIS delete HTTP $code ${if (code in 200..299) "" else errorSummary(text)}")
            code
        } catch (e: IOException) {
            FcmLog.w("FIS delete failed (local state cleared anyway)", e); -1
        } finally {
            clear(ctx)
        }
    }

    private fun http(ctx: Context, cfg: FcmConfig, kind: String, method: String, path: String, json: String?, refresh: String?): Pair<Int, String> {
        if (!gate(ctx, kind)) throw FisException(0, "network gate closed (Link off): $kind", false)
        val prevTag = TrafficStats.getThreadStatsTag()
        TrafficStats.setThreadStatsTag(TRAFFIC_TAG)
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.useCaches = false
            c.requestMethod = method
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Cache-Control", "no-cache")
            c.setRequestProperty("X-Android-Package", ctx.packageName)
            certSha1(ctx)?.let { c.setRequestProperty("X-Android-Cert", it) }
            c.setRequestProperty("x-goog-api-key", cfg.apiKey)
            if (refresh != null) c.setRequestProperty("Authorization", "FIS_v2 $refresh")
            if (json != null) {
                c.setRequestProperty("Content-Encoding", "gzip")
                c.doOutput = true
                GZIPOutputStream(c.outputStream).use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            // v1.3 N6: at most 64 KB from Google (FIS answers are < 2 KB); more = a failed, non-retryable request
            val text = if (stream == null) "" else stream.use { LinkIo.readCapped(it, LinkIo.FIS_RESPONSE_MAX) }
                ?: throw FisException(code, "response over ${LinkIo.FIS_RESPONSE_MAX} bytes", false)
            return code to text
        } finally {
            c.disconnect()
            TrafficStats.setThreadStatsTag(prevTag)
        }
    }

    /** Google error body -> "STATUS: message" (first 160 chars); never echoes request headers. */
    private fun errorSummary(text: String): String = try {
        val e = JSONObject(text).getJSONObject("error")
        (e.optString("status") + ": " + e.optString("message")).take(160)
    } catch (x: Exception) {
        text.take(120).replace('\n', ' ')
    }

    private fun parseExpiresIn(s: String?): Long {
        if (s == null || !s.matches(Regex("[0-9]+s"))) return 0
        return s.dropLast(1).toLong()
    }

    /** SHA-1 of the signing certificate, upper-case hex without colons (X-Android-Cert, API-key app restriction). */
    @Suppress("DEPRECATION")
    fun certSha1(ctx: Context): String? = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val sig = pi.signingInfo?.apkContentsSigners?.firstOrNull()
        if (sig == null) null else MessageDigest.getInstance("SHA-1").digest(sig.toByteArray())
            .joinToString("") { String.format("%02X", it.toInt() and 0xff) }
    } catch (e: Exception) {
        null
    }

    /** RandomFidGenerator: 17 bytes of a random UUID, first 4 bits = 0111, base64url, 22 chars. */
    fun newFid(): String {
        val u = UUID.randomUUID()
        val b = ByteBuffer.wrap(ByteArray(17)).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()
        b[16] = b[0]
        b[0] = ((0x0F and b[0].toInt()) or 0x70).toByte()
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP).substring(0, 22)
    }
}
