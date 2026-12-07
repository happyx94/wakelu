package com.lulabs.wakelu.link

/* PURE: the assets/dbl/c.bin format shared with tools/gen_link_creds.py (JVM-tested against the generator's output).
 * "DBL1" + 32-byte mask + (UTF-8 JSON {"id","secret","fcm"?,"host"?} XOR mask, repeating). Obfuscation only, not
 * protection: anyone holding the APK can recover the values (see the README, "Wakelu Link").
 * "fcm" = the Firebase client config from google-services.json (projectId, senderId = project number, appId =
 * mobilesdk_app_id, apiKey = api_key current_key) for lane F's push client; absent = no push (30-min polling). */
object LinkCredsCodec {
    const val MAGIC = "DBL1"
    const val MASK_LEN = 32

    /** Firebase client config for the push client. Not a secret by Google's design, but kept out of the repo. */
    data class Fcm(val projectId: String, val senderId: String, val appId: String, val apiKey: String) {
        override fun toString() = "Fcm(<redacted>)"
    }

    /** [host] = the Link server's hostname (open-source build: set at build time, see tools/gen_link_creds.py);
     *  null = an asset without a host, which the app treats like no asset at all (Link "not available"). */
    data class Decoded(val clientId: String, val clientSecret: String, val fcm: Fcm?, val host: String? = null) {
        override fun toString() = "Decoded(<redacted>)"
    }

    private val PROJECT = Regex("[a-z][a-z0-9-]{4,29}")
    private val SENDER = Regex("[0-9]{6,20}")
    private val APP_ID = Regex("1:([0-9]{6,20}):android:[0-9a-f]{8,40}")
    private val API_KEY = Regex("[A-Za-z0-9_-]{30,60}")
    private val HOST = Regex("(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}")

    private fun printable(s: String, max: Int) = s.isNotEmpty() && s.length <= max && s.all { it.code in 0x21..0x7E }

    /** The whole asset, or null when the bytes are not a valid credentials asset (a malformed "fcm" = no push). */
    fun decodeFull(b: ByteArray): Decoded? {
        if (b.size < 4 + MASK_LEN + 2) return null
        for (i in 0 until 4) if (b[i] != MAGIC[i].code.toByte()) return null
        val body = ByteArray(b.size - 4 - MASK_LEN) { i -> (b[4 + MASK_LEN + i].toInt() xor b[4 + (i % MASK_LEN)].toInt()).toByte() }
        val o = LinkJson.parseObject(String(body, Charsets.UTF_8), 4096) ?: return null
        val id = o["id"] as? String ?: return null
        val sec = o["secret"] as? String ?: return null
        if (!printable(id, 128) || !printable(sec, 256)) return null
        val f = o["fcm"] as? Map<*, *>
        val fcm = f?.let {
            val p = it["projectId"] as? String; val s = it["senderId"] as? String
            val a = it["appId"] as? String; val k = it["apiKey"] as? String
            if (p != null && s != null && a != null && k != null && PROJECT.matches(p) && SENDER.matches(s) && API_KEY.matches(k) &&
                APP_ID.matchEntire(a)?.groupValues?.get(1) == s) Fcm(p, s, a, k) else null
        }
        val host = (o["host"] as? String)?.takeIf { HOST.matches(it) }
        return Decoded(id, sec, fcm, host)
    }

    /** (clientId, clientSecret) or null when the bytes are not a valid credentials asset. */
    fun decode(b: ByteArray): Pair<String, String>? = decodeFull(b)?.let { it.clientId to it.clientSecret }

    /** Test helper / reference encoder (the build uses the Python generator). */
    fun encode(id: String, secret: String, mask: ByteArray, fcm: Fcm? = null, host: String? = null): ByteArray {
        require(mask.size == MASK_LEN)
        val m = linkedMapOf<String, Any?>("id" to id, "secret" to secret)
        if (fcm != null) m["fcm"] = linkedMapOf("projectId" to fcm.projectId, "senderId" to fcm.senderId, "appId" to fcm.appId, "apiKey" to fcm.apiKey)
        if (host != null) m["host"] = host
        val body = LinkJson.write(m).toByteArray(Charsets.UTF_8)
        return MAGIC.toByteArray(Charsets.US_ASCII) + mask + ByteArray(body.size) { i -> (body[i].toInt() xor mask[i % MASK_LEN].toInt()).toByte() }
    }
}
