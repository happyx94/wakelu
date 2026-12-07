package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — which PushClient this build uses (framework-only FCM client).
 * FcmPushClient reports isAvailable()=false when the build has no Firebase config
 * (LinkCreds.fcm(ctx) == null: no assets/dbl/c.bin or no "fcm" in it) or the phone has no usable Google Play
 * services, so Link then runs push-less
 * (app open + 30-min periodic sync) exactly as with NoPushClient.
 */
object PushClients {
    @Volatile private var instance: PushClient? = null

    fun get(): PushClient = instance ?: create().also { instance = it }

    private fun create(): PushClient = com.lulabs.wakelu.link.push.FcmPushClient
}
