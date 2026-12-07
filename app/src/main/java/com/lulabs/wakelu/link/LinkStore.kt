package com.lulabs.wakelu.link

import android.content.Context
import android.os.UserManager
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException

/*
 * Wakelu Link 0.3 — persistence. Everything Link keeps lives in CREDENTIAL-ENCRYPTED app storage (Context.filesDir of
 * the normal app context, never the device-protected one the alarm store uses), under files/link/:
 *   state.json   LinkState (LinkStateJson)        device.json   {deviceId, deviceKey} (own file: turning off = one delete)
 * Before the first unlock nothing here is readable, so Link counts as OFF (and no Link component is direct-boot aware).
 * Writes are atomic (AtomicFile) and serialized by [lock]; background code changes state only via [update] on the
 * latest value and never sets `enabled` (only LinkSwitch does, through [setEnabled]).
 */
object LinkStore {
    private const val TAG = "WakeluLink"
    private val lock = Any()
    @Volatile private var cache: LinkState? = null

    fun unlocked(ctx: Context): Boolean = try {
        ctx.getSystemService(UserManager::class.java)?.isUserUnlocked ?: false
    } catch (t: Throwable) { false }

    private fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "link").also { it.mkdirs() }
    private fun stateFile(ctx: Context) = AtomicFile(File(dir(ctx), "state.json"))
    private fun deviceFile(ctx: Context) = AtomicFile(File(dir(ctx), "device.json"))

    private fun readText(f: AtomicFile): String? = try { String(f.readFully(), Charsets.UTF_8) } catch (e: FileNotFoundException) { null } catch (t: Throwable) {
        Log.w(TAG, "read failed: ${t.javaClass.simpleName}"); null
    }

    private fun writeText(f: AtomicFile, s: String): Boolean {
        val out = try { f.startWrite() } catch (t: Throwable) { Log.w(TAG, "write failed: ${t.javaClass.simpleName}"); return false }
        return try {
            out.write(s.toByteArray(Charsets.UTF_8)); f.finishWrite(out); true
        } catch (t: Throwable) {
            f.failWrite(out); Log.w(TAG, "write failed: ${t.javaClass.simpleName}"); false
        }
    }

    /** The current state; LinkState() (off) while the user is locked or the file is missing / broken. */
    fun read(ctx: Context): LinkState {
        if (!unlocked(ctx)) return LinkState()
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val s = LinkStateJson.decode(readText(stateFile(ctx)))
            cache = s
            return s
        }
    }

    fun enabled(ctx: Context): Boolean = read(ctx).enabled

    /** Functional update of everything except `enabled` (kept from the stored value). Returns the new state. */
    fun update(ctx: Context, f: (LinkState) -> LinkState): LinkState {
        if (!unlocked(ctx)) return LinkState()
        synchronized(lock) {
            val cur = read(ctx)
            val next = f(cur).copy(enabled = cur.enabled)
            if (next != cur) { if (writeText(stateFile(ctx), LinkStateJson.encode(next))) cache = next }
            return cache ?: next
        }
    }

    /** A sync's result: dropped entirely when Link was switched off while the sync ran (nothing may come back). */
    fun commitSync(ctx: Context, f: (LinkState) -> LinkState): LinkState = update(ctx) { cur -> if (!cur.enabled) cur else f(cur) }

    /** Only LinkSwitch calls this. [f] shapes the rest of the state in the same atomic write. */
    fun setEnabled(ctx: Context, on: Boolean, f: (LinkState) -> LinkState = { it }): LinkState {
        if (!unlocked(ctx)) return LinkState()
        synchronized(lock) {
            val next = f(read(ctx)).copy(enabled = on)
            if (writeText(stateFile(ctx), LinkStateJson.encode(next))) cache = next
            else if (!on) cache = next   // closing the network gate must never fail open: memory says off even if the disk write failed
            return cache ?: next
        }
    }

    /** v1.4 (R-N3): a device key the server issued that could not be written (disk full): kept in memory so this process
     *  still resumes with it, written again on every sync until a write works. */
    @Volatile private var unsavedDevice: LinkWire.Registered? = null

    fun device(ctx: Context): LinkWire.Registered? {
        if (!unlocked(ctx)) return null
        unsavedDevice?.let { return it }
        synchronized(lock) { return LinkStateJson.decodeDevice(readText(deviceFile(ctx))) }
    }

    fun deviceUnsaved(): Boolean = unsavedDevice != null

    fun saveDevice(ctx: Context, r: LinkWire.Registered): Boolean {
        synchronized(lock) {
            val ok = writeText(deviceFile(ctx), LinkStateJson.encodeDevice(r.deviceId, r.deviceKey))
            unsavedDevice = if (ok) null else r
            return ok
        }
    }

    fun wipeDevice(ctx: Context) {
        synchronized(lock) {
            unsavedDevice = null
            try { deviceFile(ctx).delete() } catch (t: Throwable) { Log.w(TAG, "wipe failed: ${t.javaClass.simpleName}") }
        }
    }
}

/*
 * The network gate: the ONLY place that says whether Link may open a connection. Open while Link is on; closed the
 * moment LinkSwitch writes enabled = false. Exception: one in-memory "offline ticket" (granted by turnOff, valid 60 s,
 * consumed on first use) lets exactly one POST /v1/phone/offline through after the switch went off.
 */
object LinkNet {
    const val ROUTE_OFFLINE = NetGate.ROUTE_OFFLINE
    private val gate = NetGate()

    fun grantOfflineTicket(now: Long = System.currentTimeMillis()) = gate.grantOffline(now)
    fun revokeOfflineTicket() = gate.revokeOffline()
    /** LinkSwitch.off only: the FCM token deletion's allowance (see NetGate). */
    fun grantPushDeleteTicket(now: Long = System.currentTimeMillis()) = gate.grantPushDelete(now)
    fun revokePushDeleteTicket() = gate.revokePushDelete()

    /** The single network choke point (NetGate): LinkClient.call passes its route, push/Fis.kt its FIS_* kind. */
    fun allowed(ctx: Context, kind: String, now: Long = System.currentTimeMillis()): Boolean =
        gate.allowed(LinkStore.enabled(ctx), kind, now)
}

/* Credentials of THIS build, read from the APK asset assets/dbl/c.bin written by tools/gen_link_creds.py at build time
 * (never in source, never in git). Format: "DBL1" + 32-byte mask + (UTF-8 JSON {"id","secret","host","fcm"?} XOR mask;
 * "fcm" = the optional Firebase client config). The mask is obfuscation only (anyone with the APK can recover it), so an
 * APK built with credentials stays private and its token is rotated if it ever leaves. No asset, or an asset without a
 * host = NO_CREDENTIALS: Link can't be switched on. */
object LinkCreds {
    data class Creds(val clientId: String, val clientSecret: String) {
        override fun toString() = "Creds(<redacted>)"
    }

    @Volatile private var cached: LinkCredsCodec.Decoded? = null
    @Volatile private var missing = false

    private fun load(ctx: Context): LinkCredsCodec.Decoded? {
        cached?.let { return it }
        if (missing) return null
        val c = try { ctx.applicationContext.assets.open("dbl/c.bin").use { LinkCredsCodec.decodeFull(it.readBytes()) } } catch (t: Throwable) { null }
        if (c == null) missing = true else cached = c
        return c
    }

    /** The phone's Cloudflare Access service token (null = a build without Link credentials, or an asset without
     *  the server host: Link then shows "Not available" and never opens a socket). */
    fun get(ctx: Context): Creds? = load(ctx)?.takeIf { it.host != null }?.let { Creds(it.clientId, it.clientSecret) }

    /** The Link server's hostname from the build-time asset (null = Link not available in this build). */
    fun host(ctx: Context): String? = load(ctx)?.host

    /** Lane F's hook: the Firebase client config (FirebaseOptions: applicationId = appId, apiKey, projectId,
     *  gcmSenderId = senderId). null = no push in this build (Link polls every 30 min + on app open). */
    fun fcm(ctx: Context): LinkCredsCodec.Fcm? = load(ctx)?.fcm
}
