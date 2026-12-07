package com.lulabs.wakelu.link.push

import android.content.Context
import com.lulabs.wakelu.link.LinkCreds

/**
 * The four Firebase client values the FCM client needs (projectId, senderId, appId, apiKey). Wakelu reads them from
 * the build's credentials asset assets/dbl/c.bin (written at build time by gen_link_creds.py from a
 * google-services.json kept OUTSIDE the source tree; LinkCredsCodec checks their shapes and that the app id's project
 * number equals the sender id). Never hardcoded, never in res/. Not secrets (every Firebase app ships them), but
 * per-app. No asset, or an asset without "fcm" = not configured -> FcmPushClient.isAvailable() is false -> Link runs
 * push-less (app open + 30-min periodic sync).
 * (Lane F's spike generated link_fcm_* string resources with gen_config.py instead; Wakelu doesn't use that route.)
 */
class FcmConfig(val projectId: String, val senderId: String, val appId: String, val apiKey: String) {
    val isComplete: Boolean
        get() = projectId.isNotBlank() && senderId.isNotBlank() && appId.isNotBlank() && apiKey.isNotBlank()

    override fun toString(): String = if (isComplete) "FcmConfig(configured)" else "FcmConfig(unconfigured)"

    companion object {
        private val NONE = FcmConfig("", "", "", "")

        fun load(ctx: Context): FcmConfig = try {
            LinkCreds.fcm(ctx)?.let { FcmConfig(it.projectId.trim(), it.senderId.trim(), it.appId.trim(), it.apiKey.trim()) }
        } catch (t: Throwable) {
            null
        } ?: NONE
    }
}
