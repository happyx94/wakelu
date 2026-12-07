package com.lulabs.wakelu.link

import java.io.ByteArrayOutputStream
import java.io.InputStream

/*
 * Wakelu Link 0.3 — capped response reading for the app's two sockets (LinkClient: 512 KB from Wakelu's server;
 * push/Fis.kt: 64 KB from Firebase Installations, security review N6). PURE (java.io only), JVM-tested: a body over
 * [max] bytes is never buffered beyond max + one 8 KB read; the caller gets null and treats it as a failed request.
 */
object LinkIo {
    const val FIS_RESPONSE_MAX = 64 * 1024

    fun readCapped(s: InputStream, max: Int): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
