package com.lulabs.wakelu.link.push

import android.util.Log

/** Logging for the FCM client. Never log a full token, FID, auth token or API key: callers pass redacted text. */
object FcmLog {
    const val TAG = "LinkFcm"

    /** Optional extra sink (the spike's on-screen log; Wakelu: nothing or its debug log). */
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun i(msg: String) {
        Log.i(TAG, msg)
        sink?.invoke(msg)
    }

    fun w(msg: String, t: Throwable? = null) {
        Log.w(TAG, msg, t)
        sink?.invoke("WARN " + msg + (t?.let { " (" + it.javaClass.simpleName + ": " + it.message + ")" } ?: ""))
    }

    /** 1.0 FXR (SEC10-N3): no prefix of the secret any more: "<len 163 sha256:1a2b>" (length + the first 4 hex of its
     *  SHA-256, enough to tell two values apart in a log, nothing of the value itself). */
    fun redact(s: String?): String {
        if (s == null) return "null"
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return "<len " + s.length + " sha256:" + "%02x%02x".format(d[0].toInt() and 0xFF, d[1].toInt() and 0xFF) + ">"
    }
}
