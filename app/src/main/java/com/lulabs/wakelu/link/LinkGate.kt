package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — the network gate's decision (promise P8, "internet only while Link is on"). No android.* import
 * so the JVM tests cover it; LinkNet (LinkStore.kt) owns the one instance and feeds it LinkStore.enabled(ctx).
 *
 * Exactly two files may open a socket, and both ask this gate before EVERY request:
 *   link/LinkClient.kt     kind = its route path ("/v1/phone/…")
 *   link/push/Fis.kt       kind = FIS_* below (Firebase Installations; the rest of the push client is IPC to Play services)
 *
 * Link ON  -> every request may go.
 * Link OFF -> nothing, except two one-shot allowances that only LinkSwitch.off grants (never the code that uses them):
 *   OFFLINE       one POST /v1/phone/offline (LinkClient), valid 60 s, used up by that request.
 *   PUSH DELETE   the FCM token deletion (FcmClient.deleteToken): at most ONE FIS auth-token refresh (FIS_DELETE_AUTH,
 *                 only to authorise the Play services delete request) and exactly ONE FIS DELETE (FIS_DELETE, which
 *                 uses the allowance up). Valid 300 s: the deletion waits behind any token request already running on
 *                 the push thread (worst case ~2 min of 10 s FIS timeouts + 40 s IPC waits), then needs up to ~1.5 min
 *                 itself; measured Nov 8 on the emulator: 1.1 s.
 *   FIS_CREATE (a new installation) and FIS_AUTH (a refresh for a token REQUEST) are never allowed while off, so a token
 *   request still in flight when Link goes off can't reach the network, and a deletion can never create an installation.
 */
class NetGate {
    companion object {
        const val ROUTE_OFFLINE = "/v1/phone/offline"
        const val FIS_CREATE = "fis:create"
        const val FIS_AUTH = "fis:auth"
        const val FIS_DELETE_AUTH = "fis:delete-auth"
        const val FIS_DELETE = "fis:delete"
        const val OFFLINE_TICKET_MS = 60_000L
        const val PUSH_DELETE_TICKET_MS = 300_000L
    }

    private var offlineUntil = 0L
    private var pushUntil = 0L
    private var pushAuthLeft = 0

    @Synchronized fun grantOffline(now: Long) { offlineUntil = now + OFFLINE_TICKET_MS }
    @Synchronized fun revokeOffline() { offlineUntil = 0L }
    @Synchronized fun grantPushDelete(now: Long) { pushUntil = now + PUSH_DELETE_TICKET_MS; pushAuthLeft = 1 }
    @Synchronized fun revokePushDelete() { pushUntil = 0L; pushAuthLeft = 0 }

    /** May a request of [kind] go out now? Using a one-shot allowance consumes it (the call itself counts as use). */
    @Synchronized fun allowed(enabled: Boolean, kind: String, now: Long): Boolean {
        if (enabled) return true
        when (kind) {
            ROUTE_OFFLINE -> if (offlineUntil != 0L && now <= offlineUntil) { offlineUntil = 0L; return true }
            FIS_DELETE_AUTH -> if (pushUntil != 0L && now <= pushUntil && pushAuthLeft > 0) { pushAuthLeft--; return true }
            FIS_DELETE -> if (pushUntil != 0L && now <= pushUntil) { pushUntil = 0L; pushAuthLeft = 0; return true }
        }
        return false
    }
}
