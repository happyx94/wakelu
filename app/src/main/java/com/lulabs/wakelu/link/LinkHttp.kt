package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — how the phone reads an HTTP answer (PURE, JVM-tested). PROTOCOL v1.1 (d): Cloudflare Access answers a
 * missing / wrong phone token with 403 + an HTML block page (302 before the app had policies). Neither is the Wakelu
 * server talking, so both mean "Access refused" — a build whose phone token was rotated or removed. That is NEVER retried
 * in a loop: the status line says "Can't reach Wakelu Link — check for an app update" and only the next app open /
 * the owner's own tap tries again.
 *
 * The server's own errors are JSON `{"error":"<code>"}` (also accepted: "code"), e.g. 403 revoked / unknown-principal,
 * 401 device-key, 409 replaced / offline / stale-seq, 429 rate-limited (server/src/server.js + auth.js, read Nov 8);
 * v1.3 (M2) adds 409 device-exists (a keyless register while another phone holds the slot).
 */
object LinkHttp {
    sealed class Outcome {
        /** 2xx. */
        data class Ok(val code: Int, val body: String) : Outcome()
        /** Cloudflare Access (not the server) refused us. Stop; don't retry until the app opens again. */
        data class AccessRefused(val code: Int) : Outcome()
        /** The server refused the phone principal or device key ([error] e.g. "bad-device", "revoked"). */
        data class Auth(val code: Int, val error: String) : Outcome()
        /** 409 replaced: a newer registration took over. Link turns off on this phone. */
        object Replaced : Outcome() { override fun toString() = "Replaced" }
        /** v1.3 (M2) 409 device-exists: this phone has no (valid) key and another phone holds Wakelu Link. Never
         *  retried automatically. The slot frees only when the server's admin opens enrolment or releases the old
         *  device (server devices.js slotTaken, v1.5.1: an `active` device blocks — except one of this phone principal's
         *  own that never uploaded — and so does an `offline` device of a DIFFERENT phone principal; this principal's own
         *  offline devices, e.g. one the 72 h no-contact expiry set offline, and replaced devices never block); then the
         *  owner taps (or reopens the screen). */
        object DeviceExists : Outcome() { override fun toString() = "DeviceExists" }
        /** 429: back off. */
        data class Rate(val error: String) : Outcome()
        /** 5xx or a 502/530 from the edge (tunnel down): retry later with backoff. */
        data class Server(val code: Int) : Outcome()
        /** Any other 4xx (a bug on one side): logged, not retried in a loop. [error] = the server's code if any;
         *  [storedSeq] = the server's deviceSeq on 409 stale-seq (else -1). v1.4: code 0 = a local failure with no
         *  request made ("upload:<why>", "save-device", "local-lock"); its lastError is [error] itself. */
        data class Client(val code: Int, val error: String, val storedSeq: Long = -1) : Outcome()
        /** No answer at all (DNS, TLS, timeout, too large). */
        data class Net(val why: String) : Outcome()
    }

    fun isJson(contentType: String?): Boolean {
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return ct == "application/json" || (ct.startsWith("application/") && ct.endsWith("+json"))
    }

    /** The server's error code, only when the body really is the server's JSON error object. */
    fun serverError(contentType: String?, body: String?): String? =
        if (!isJson(contentType)) null else LinkWire.decodeErrorCode(body)

    fun classify(code: Int, contentType: String?, body: String?): Outcome {
        val err = serverError(contentType, body)
        return when {
            code in 200..299 -> Outcome.Ok(code, body ?: "")
            code in 300..399 -> Outcome.AccessRefused(code)                    // instanceFollowRedirects = false
            code == 401 || code == 403 -> if (err == null) Outcome.AccessRefused(code) else Outcome.Auth(code, err)
            code == 409 -> when (err) {
                "replaced" -> Outcome.Replaced
                "device-exists" -> Outcome.DeviceExists
                "stale-seq" -> Outcome.Client(code, err, (LinkJson.parseObject(body ?: "", 16 * 1024)?.get("storedSeq") as? Long)?.takeIf { it >= 0 } ?: -1)
                else -> Outcome.Client(code, err ?: "")
            }
            code == 429 -> Outcome.Rate(err ?: "rate-limited")
            code >= 500 -> Outcome.Server(code)
            else -> Outcome.Client(code, err ?: "")
        }
    }

    /** What the status line shows for an outcome (OFFLINE = will retry by itself). */
    fun statusOf(o: Outcome): ServerStatus = when (o) {
        is Outcome.Ok -> ServerStatus.CONNECTED
        is Outcome.AccessRefused -> ServerStatus.ACCESS_REFUSED
        is Outcome.Auth -> ServerStatus.AUTH_FAILED
        Outcome.Replaced -> ServerStatus.REPLACED
        Outcome.DeviceExists -> ServerStatus.DEVICE_EXISTS
        is Outcome.Rate -> ServerStatus.RATE_LIMITED
        is Outcome.Server, is Outcome.Net -> ServerStatus.OFFLINE
        is Outcome.Client -> ServerStatus.ERROR
    }

    /** Short machine code for LinkState.lastError (never a body, never a header value). */
    fun errorCode(o: Outcome): String = when (o) {
        is Outcome.Ok -> ""
        is Outcome.AccessRefused -> "access:${o.code}"
        is Outcome.Auth -> "auth:${o.error}"
        Outcome.Replaced -> "replaced"
        Outcome.DeviceExists -> "device-exists"
        is Outcome.Rate -> "rate"
        is Outcome.Server -> "http:${o.code}"
        is Outcome.Client -> if (o.code == 0) o.error.ifEmpty { "local" } else if (o.error.isEmpty()) "http:${o.code}" else "http:${o.code}:${o.error}"
        is Outcome.Net -> "net:${o.why}"
    }

    /** The server no longer accepts this device key as active: 401 device-key (unknown key, e.g. after a server DB
     *  loss) or 409 offline (Link was off). v1.3 (M2): the phone KEEPS the key and registers again WITH the device
     *  header — the server resumes a known active/offline device (same id + key) and treats an unknown key as keyless
     *  (a new key only when no other phone holds the slot or an enrolment window is open, else 409 device-exists).
     *  Only 409 replaced deletes the key. */
    fun deviceGone(o: Outcome): Boolean = (o is Outcome.Auth && o.code == 401) || (o is Outcome.Client && o.code == 409 && o.error == "offline")

    /** Whether the periodic / expedited job should keep retrying by itself. AccessRefused / Replaced / DeviceExists /
     *  Client: no. */
    fun retryable(o: Outcome): Boolean = o is Outcome.Server || o is Outcome.Net || o is Outcome.Rate

    /** v1.5 (Q1 F11): a POST /v1/phone/register answer that ends this attempt to switch Link on for good: 409
     *  device-exists, an Access refusal (3xx / 401 / 403 without the server's JSON), the server refusing the phone
     *  principal (401 / 403 with its JSON error) or any other 4xx. Link then turns fully off on this phone (LinkSwitch
     *  .registerRefused) and the status line shows why. Network / 5xx / 429 keep today's retry; a local failure (code 0,
     *  e.g. save-device) or an unusable 200 body (bad-register) is not a refusal and keeps today's handling. */
    fun registerTerminal(o: Outcome): Boolean = when (o) {
        Outcome.DeviceExists -> true
        is Outcome.AccessRefused -> true
        is Outcome.Auth -> true
        is Outcome.Client -> o.code in 400..499
        else -> false
    }

    /** Backoff before the next automatic try after [failures] consecutive retryable failures: 30 s · 2^n, max 30 min. */
    fun backoffMs(failures: Int): Long {
        val n = failures.coerceIn(0, 6)
        return minOf(30_000L shl n, 30L * 60 * 1000)
    }
}
