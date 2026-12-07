package com.lulabs.wakelu.link

import android.content.Context
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.net.CookieHandler
import java.net.ResponseCache
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/*
 * Wakelu Link 0.3 — the only class that opens a connection to Wakelu's server (the push client's link/push/Fis.kt,
 * to Firebase Installations, is the one other socket in the app; both ask LinkNet first). Every call first asks LinkNet
 * (closed while Link is off). HTTPS to the one configured host only (set at build time); no cookie jar, no HTTP cache, no redirects (any 3xx = Access refused,
 * PROTOCOL v1.1), 15 s timeouts, request <= 256 KB, response <= 512 KB. User-Agent is a fixed "WakeluLink/1" so the
 * platform default (which names the phone model and Android build) never leaves the phone. Nothing about a request or
 * response body is ever logged — only the route and the outcome code.
 */
object LinkClient {
    private const val TAG = "WakeluLink"
    // The one server host comes from the build-time credentials asset (LinkCreds.host); no asset = no host = no call.
    private const val TIMEOUT_MS = 15_000
    const val USER_AGENT = "WakeluLink/1"

    init {
        // The app never uses a cookie jar or an HTTP cache for anything; make sure no default one is installed.
        try { CookieHandler.setDefault(null) } catch (t: Throwable) {}
        try { ResponseCache.setDefault(null) } catch (t: Throwable) {}
    }

    /** [device] null = the register call (phone token only). */
    fun call(ctx: Context, method: String, path: String, body: String?, creds: LinkCreds.Creds,
             device: LinkWire.Registered?): LinkHttp.Outcome {
        // v1.4 (R-M1): never a network call while this thread holds Link's local lock (an Undo tap would wait for it)
        if (LinkLocal.heldByMe()) { Log.w(TAG, "$method ${route(path)} refused: local lock held"); return LinkHttp.Outcome.Client(0, "local-lock") }
        if (!LinkNet.allowed(ctx, path)) return LinkHttp.Outcome.Net("link-off")
        if (!path.startsWith("/v1/phone/") || path.contains("..") || path.any { it.code <= 0x20 || it.code >= 0x7F }) return LinkHttp.Outcome.Net("bad-path")
        val bytes = body?.toByteArray(Charsets.UTF_8)
        if (bytes != null && bytes.size > LinkWire.UPLOAD_MAX_BYTES) return LinkHttp.Outcome.Net("too-big")
        var c: HttpsURLConnection? = null
        // 1.0 FXR (SEC10-N2): Link's own sockets carry the same TrafficStats tag as push/Fis.kt's, so a netstats check
        // can attribute (or rule out) every Link byte; the thread's previous tag is restored in finally.
        val prevTag = android.net.TrafficStats.getThreadStatsTag()
        android.net.TrafficStats.setThreadStatsTag(com.lulabs.wakelu.link.push.Fis.TRAFFIC_TAG)
        return try {
            val host = LinkCreds.host(ctx) ?: return LinkHttp.Outcome.Net("no-host")
            val url = URL("https://$host$path")
            if (url.protocol != "https" || url.host != host) return LinkHttp.Outcome.Net("bad-host")
            c = url.openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.defaultUseCaches = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.requestMethod = method
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("CF-Access-Client-Id", creds.clientId)
            c.setRequestProperty("CF-Access-Client-Secret", creds.clientSecret)
            if (device != null) c.setRequestProperty("X-Wakelu-Device", device.deviceId + "." + device.deviceKey)
            if (bytes != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            val ct = c.contentType
            val stream: InputStream? = if (code >= 400) c.errorStream else try { c.inputStream } catch (e: IOException) { c.errorStream }
            val text = stream?.use { LinkIo.readCapped(it, LinkWire.RESPONSE_MAX_BYTES) }
            if (stream != null && text == null) return LinkHttp.Outcome.Net("response-too-big")
            val o = LinkHttp.classify(code, ct, text)
            if (o !is LinkHttp.Outcome.Ok) Log.i(TAG, "$method ${route(path)} -> ${LinkHttp.errorCode(o)}")
            o
        } catch (e: IOException) {
            Log.i(TAG, "$method ${route(path)} -> net:${e.javaClass.simpleName}")
            LinkHttp.Outcome.Net(e.javaClass.simpleName)
        } catch (t: Throwable) {
            Log.w(TAG, "$method ${route(path)} -> ${t.javaClass.simpleName}")
            LinkHttp.Outcome.Net(t.javaClass.simpleName)
        } finally {
            try { c?.disconnect() } catch (t: Throwable) {}
            android.net.TrafficStats.setThreadStatsTag(prevTag)
        }
    }

    /** The route without ids (command / agent names are not logged). */
    private fun route(path: String): String = path.split('/').take(4).joinToString("/")
}

/* v1.4 (R-M1) thread model — three single threads, so no Link work ever waits behind another kind:
 *   LinkExec       "wakelu-link"        syncs (all their network calls) and Link-off's one /offline POST
 *   LinkLocalExec  "wakelu-link-local"  Undo / Allow / Deny, the phone's agent table, reconcile at process start: local
 *                                         only, never a network call
 *   LinkUiExec     "wakelu-link-ui"     the Connected-agents screen's calls (agents list, level, revoke, setup key)
 * They never race on LinkState or the change log: plan / apply / commit sections hold LinkLocal (LinkReliability.kt),
 * every other state change is one atomic LinkStore.update. Receivers and the UI only submit work. */
object LinkExec {
    @Volatile private var thread: Thread? = null
    private val ex: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "wakelu-link").apply { isDaemon = true; thread = this } }

    /** v1.5 (F4): true on the sync thread itself (a change a running sync applies is uploaded by that sync). */
    fun onThread(): Boolean = Thread.currentThread() === thread

    fun submit(f: () -> Unit) {
        try { ex.execute { try { f() } catch (t: Throwable) { Log.w("WakeluLink", "task failed: ${t.javaClass.simpleName}") } } }
        catch (t: Throwable) { Log.w("WakeluLink", "submit failed: ${t.javaClass.simpleName}") }
    }
}

object LinkLocalExec {
    private val ex: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "wakelu-link-local").apply { isDaemon = true } }

    /** false = could not be queued (the caller still finishes what it must, e.g. the receiver's finish()). */
    fun submit(f: () -> Unit): Boolean = try {
        ex.execute { try { f() } catch (t: Throwable) { Log.w("WakeluLink", "local task failed: ${t.javaClass.simpleName}") } }
        true
    } catch (t: Throwable) { Log.w("WakeluLink", "local submit failed: ${t.javaClass.simpleName}"); false }
}

object LinkUiExec {
    private val ex: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "wakelu-link-ui").apply { isDaemon = true } }

    fun submit(f: () -> Unit) {
        try { ex.execute { try { f() } catch (t: Throwable) { Log.w("WakeluLink", "ui task failed: ${t.javaClass.simpleName}") } } }
        catch (t: Throwable) { Log.w("WakeluLink", "ui submit failed: ${t.javaClass.simpleName}") }
    }
}
