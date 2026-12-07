package com.lulabs.wakelu.link

import java.util.concurrent.atomic.AtomicBoolean

/*
 * Wakelu Link 0.3 — PROTOCOL v1.4 "reliability fixes" (reliability.md). PURE KOTLIN, JVM-tested
 * (group "reliability"); LinkSync / LinkJobs / LinkSwitch / LinkPushEntry / LinkActionReceiver only call these.
 *   SyncBudget    one sync: no new request after 60 s, at most 30 requests (R-M1 3, R-S5)
 *   AckDrain      the ack loop: stops at the first Net / Server / Rate / AccessRefused (also auth / device-gone /
 *                 replaced) outcome, the rest stay unsent; drops an ack the server can never take (4xx, not 404); stays
 *                 inside the sync's budget (R-S5)
 *   PushPolicy    the push token: a failed fetch keeps push AVAILABLE and is retried with backoff (R-S1); the server's
 *                 "push" field and Play services' token reset force a fresh token, at most once per backoff (R-S2);
 *                 which periodic interval applies
 *   StatusExtras  what the status line adds (R-N8)
 *   FinishOnce    the action receiver's finish(): exactly once, from the work or from the 8 s timer (R-M1 2)
 */
object LinkReliability {
    const val SYNC_DEADLINE_MS = 60_000L
    const val MAX_REQUESTS_PER_SYNC = 30
    /** The server's page size (server/src/commands.js deliver(): LIMIT 50): a full page means there may be more. */
    const val COMMANDS_PAGE = 50
    /** v1.4: the action receiver calls finish() within this, even if its work is still running. */
    const val ACTION_FINISH_MS = 8_000L
    /** A run that stopped at its budget with work left (acks, more pages) asks for another run this much later (the
     *  server's phone bucket — burst 40, 2 requests/s — has refilled by then). */
    const val FOLLOW_UP_MS = 30_000L
    /** Requests kept back for PUT /v1/phone/state (one stale-seq retry included). */
    const val UPLOAD_RESERVE = 2
    /** A serverNow outside 2020-09 .. 2100 is ignored (the phone's clock is used, as before v1.4). */
    const val SERVER_NOW_MIN = 1_600_000_000_000L
    const val SERVER_NOW_MAX = 4_102_444_800_000L

    fun serverNowOk(v: Long): Boolean = v in SERVER_NOW_MIN..SERVER_NOW_MAX

    /** R-N7: the instant command expiry is judged at. skew = phone now − serverNow, so phone now − skew = serverNow:
     *  the server's own clock when the reply carried a sane serverNow, else the phone's. */
    fun expiryNow(phoneNow: Long, serverNow: Long): Long = phoneNow - skew(phoneNow, serverNow)

    fun skew(phoneNow: Long, serverNow: Long): Long = if (serverNowOk(serverNow)) phoneNow - serverNow else 0L

    /** R-N4: another GET right away? `more: true`, or a full page (a server without `more`), or over the phone's cap. */
    fun morePages(more: Boolean, pageSize: Int): Boolean = more || pageSize >= COMMANDS_PAGE || pageSize > LinkWire.MAX_COMMANDS_PER_SYNC
}

/** v1.4: one sync's limits. [clock] is monotonic (SystemClock.elapsedRealtime on the phone). A request that started
 *  before the deadline may finish after it; none starts after it. */
class SyncBudget(
    private val clock: () -> Long,
    val deadlineMs: Long = LinkReliability.SYNC_DEADLINE_MS,
    val maxRequests: Int = LinkReliability.MAX_REQUESTS_PER_SYNC,
) {
    private val start = clock()
    var used = 0
        private set

    fun elapsed(): Long = clock() - start
    fun expired(): Boolean = elapsed() !in 0 until deadlineMs
    /** May one more request start while [reserve] stay available for later steps? */
    fun canStart(reserve: Int = 0): Boolean = !expired() && used + 1 + reserve.coerceAtLeast(0) <= maxRequests
    /** Counts a request that is about to start; false (nothing counted) when it may not start. */
    fun take(reserve: Int = 0): Boolean {
        if (!canStart(reserve)) return false
        used++
        return true
    }
}

object AckDrain {
    enum class Verdict { SENT, DROPPED, STOP }

    /** One ack's answer. SENT also covers 404 (the server no longer knows the command: nothing left to tell it). */
    fun verdict(o: LinkHttp.Outcome): Verdict = when {
        o is LinkHttp.Outcome.Ok -> Verdict.SENT
        o is LinkHttp.Outcome.Client && o.code == 404 -> Verdict.SENT
        LinkHttp.deviceGone(o) -> Verdict.STOP
        o is LinkHttp.Outcome.Client && o.code == 0 -> Verdict.STOP   // a local failure, no request made: kept
        // 400 bad:* (or another 4xx): the server will never take this ack — keeping it would block every later sync at
        // the same ack; the server expires the command by itself ("no-ack")
        o is LinkHttp.Outcome.Client -> Verdict.DROPPED
        else -> Verdict.STOP   // Net, Server, Rate, AccessRefused, Auth, Replaced, DeviceExists
    }

    /** [sent] acks the server has (or no longer needs), [dropped] refused for good, [rest] still to send (the one that
     *  stopped the loop included), [stop] = the outcome that stopped it, [budgetHit] = stopped by the sync's budget. */
    data class Run(val sent: List<Ack>, val dropped: List<Ack>, val rest: List<Ack>, val stop: LinkHttp.Outcome?, val budgetHit: Boolean)

    fun drain(acks: List<Ack>, budget: SyncBudget, reserve: Int, send: (Ack) -> LinkHttp.Outcome): Run {
        val sent = ArrayList<Ack>()
        val dropped = ArrayList<Ack>()
        for ((i, a) in acks.withIndex()) {
            if (!budget.take(reserve)) return Run(sent, dropped, acks.subList(i, acks.size).toList(), null, true)
            val o = send(a)
            when (verdict(o)) {
                Verdict.SENT -> sent += a
                Verdict.DROPPED -> dropped += a
                Verdict.STOP -> return Run(sent, dropped, acks.subList(i, acks.size).toList(), o, false)
            }
        }
        return Run(sent, dropped, emptyList(), null, false)
    }
}

object PushPolicy {
    const val OK = "ok"
    const val NONE = "none"
    const val UNREGISTERED = "unregistered"
    /** A token request started less than this ago (and not answered yet) is treated as still running. */
    const val FETCH_INFLIGHT_MS = 60_000L
    /** From the third forced refresh in a row (no push ping in between) the Firebase installation is reset as well: a
     *  new FID gets a new token for sure. */
    const val RESET_IDENTITY_AFTER = 2

    /** The server's "push" field; anything but the three known values (or absent: an older server) = null, ignored. */
    fun decode(v: Any?): String? = (v as? String)?.takeIf { it == OK || it == NONE || it == UNREGISTERED }

    /** The phone thinks the server holds its token. */
    fun believesToken(st: LinkState): Boolean = st.push == PushMode.AVAILABLE && st.pushToken.isNotEmpty() && st.pushTokenSent

    /** Instant push works as far as the phone knows: the 6 h periodic applies; otherwise 30 min (v1.4: "use the 30-min
     *  periodic until push is ok again"). */
    fun working(st: LinkState): Boolean =
        st.push == PushMode.AVAILABLE && st.pushToken.isNotEmpty() && st.serverPush != NONE && st.serverPush != UNREGISTERED

    /** [refresh]: drop the cached token and request a fresh one now ([resetIdentity]: also a new Firebase installation). */
    data class Out(val state: LinkState, val refresh: Boolean = false, val resetIdentity: Boolean = false)

    /** The server's "push" field (GET /v1/phone/commands, PUT /v1/phone/state replies). */
    fun onServerPush(st: LinkState, push: String?, now: Long): Out {
        if (push == null) return Out(st)
        val s = if (st.serverPush == push) st else st.copy(serverPush = push)
        if (push == OK || !believesToken(st)) return Out(s)
        return refresh(s, now)
    }

    /** Force a fresh token (server said it holds none / FCM unregistered it, or Play services' token reset). Bounded: the
     *  n-th forced refresh since the last push ping waits backoffMs(n − 1) after the previous request, so a server that
     *  keeps saying "none" can never start a token ↔ sync loop. */
    fun refresh(st: LinkState, now: Long): Out {
        if (!st.enabled || st.push != PushMode.AVAILABLE) return Out(st)
        if (st.tokenRefreshes > 0 && now >= st.tokenAttemptAt && now - st.tokenAttemptAt < LinkHttp.backoffMs(st.tokenRefreshes - 1)) return Out(st)
        val reset = st.tokenRefreshes >= RESET_IDENTITY_AFTER
        return Out(st.copy(pushToken = "", pushTokenSent = false, tokenFailures = 0, tokenAttemptAt = now,
            tokenRefreshes = (st.tokenRefreshes + 1).coerceAtMost(1000)), refresh = true, resetIdentity = reset)
    }

    /** R-S1: push can work here but there is no token: request one (first try, or the next try after backoff). */
    fun tokenDue(st: LinkState, now: Long): Boolean {
        if (!st.enabled || st.push != PushMode.AVAILABLE || st.pushToken.isNotEmpty()) return false
        if (st.tokenAttemptAt <= 0L || now < st.tokenAttemptAt) return true
        val wait = if (st.tokenFailures == 0) FETCH_INFLIGHT_MS else LinkHttp.backoffMs(st.tokenFailures - 1)
        return now - st.tokenAttemptAt >= wait
    }

    fun attempt(st: LinkState, now: Long): LinkState = st.copy(tokenAttemptAt = now)

    /**
     * A token request answered. [token] null / malformed = no token. [available] = push can work on this phone at all
     * (PushClient.isAvailable: Play services usable + Firebase config present) — v1.4: only that makes push UNAVAILABLE;
     * a failed fetch keeps AVAILABLE with an empty token and counts a failure (retried by [tokenDue]). A failed refresh
     * never drops a token the phone already has.
     */
    fun onToken(st: LinkState, token: String?, available: Boolean, now: Long): LinkState {
        val t = token?.takeIf { LinkWire.pushTokenOk(it) } ?: ""
        if (t.isNotEmpty()) return st.copy(push = PushMode.AVAILABLE, pushToken = t, pushTokenSent = st.pushTokenSent && t == st.pushToken, tokenFailures = 0)
        if (!available) return st.copy(push = PushMode.UNAVAILABLE, pushToken = "", pushTokenSent = st.pushTokenSent && st.pushToken.isEmpty(), tokenFailures = 0)
        if (st.pushToken.isNotEmpty()) return st.copy(push = PushMode.AVAILABLE)
        return st.copy(push = PushMode.AVAILABLE, tokenFailures = (st.tokenFailures + 1).coerceAtMost(1000),
            tokenAttemptAt = if (st.tokenAttemptAt > 0) st.tokenAttemptAt else now)
    }

    /** A real push ping arrived: the token works, so forced refreshes start over. */
    fun onPing(st: LinkState): LinkState = if (st.tokenRefreshes == 0) st else st.copy(tokenRefreshes = 0)
}

/**
 * 1.0 FXC (0.3 SHOULD-R1, HyperOS QR2 l.52): may this phone trust push to wake Wakelu in the background? PURE (JVM group
 * "pushtrust"); LinkJobs.ensurePeriodic feeds it the device's own signals ([Device], read on the phone), the Link screen
 * shows [why]. On a HyperOS phone with battery optimization on, 3/3 HIGH-priority pings the server sent
 * (http 200) never reached Wakelu in the background, and as push counted as working the periodic job ran only every
 * 6 h: an agent change could wait hours, until the app was opened. Now the 6 h interval needs push working AND trusted;
 * anything else keeps the 30 min check (the v1.4 "no push" interval). Phone-side only: no server / protocol change,
 * no new network use (the same periodic job, just more often).
 * Untrusted ([why] != NONE) when the phone itself can tell:
 *   BACKGROUND_RESTRICTED  the owner restricted Wakelu's background use (ActivityManager.isBackgroundRestricted)
 *   XIAOMI_BATTERY         a Xiaomi / Redmi / POCO phone (HealthChecks.isXiaomi) where Wakelu is not exempt from
 *                          battery optimization (unknown counts as not exempt) — the QR2 case
 *   STANDBY_RESTRICTED     Android put Wakelu in the RESTRICTED standby bucket (API 30+: few pings, few jobs)
 *   MISSED_PUSH            this phone missed a push within the last [MISSED_HOLD_MS] ([missed]: any brand, e.g. a
 *                          Samsung "deep sleeping" app) — the evidence the brand list can't give
 */
object PushTrust {
    const val PERIOD_NO_PUSH_MS = 30L * 60 * 1000
    const val PERIOD_PUSH_MS = 6L * 60 * 60 * 1000
    /** A command that waited this long (server clock) with no push ping since the last good sync = a missed push.
     *  The server's re-push gap is 2 min (PROTOCOL v1.4): 5 min is past the first ping and two re-pushes' worth of FCM
     *  latency, and well under QR2's measured 8–11 min. */
    const val MISSED_AFTER_MS = 5L * 60 * 1000
    /** A missed push keeps the 30 min check this long (each new miss restarts it); a later ping does NOT end it early —
     *  on HyperOS pings do arrive while Wakelu is in the foreground and still fail in the background. */
    const val MISSED_HOLD_MS = 72L * 3_600_000

    enum class Why { NONE, BACKGROUND_RESTRICTED, XIAOMI_BATTERY, STANDBY_RESTRICTED, MISSED_PUSH }

    /** The phone's own signals. null = couldn't be read. */
    data class Device(val xiaomiFamily: Boolean, val batteryUnrestricted: Boolean?, val backgroundRestricted: Boolean?,
                      val standbyRestricted: Boolean = false)

    fun why(d: Device, st: LinkState, now: Long): Why = when {
        d.backgroundRestricted == true -> Why.BACKGROUND_RESTRICTED
        d.xiaomiFamily && d.batteryUnrestricted != true -> Why.XIAOMI_BATTERY
        d.standbyRestricted -> Why.STANDBY_RESTRICTED
        missedRecently(st, now) -> Why.MISSED_PUSH
        else -> Why.NONE
    }

    fun trusted(d: Device, st: LinkState, now: Long): Boolean = why(d, st, now) == Why.NONE

    /** The periodic job's interval: 6 h only while push works as far as the server and the phone know AND the phone can
     *  trust it to arrive; else 30 min. */
    fun periodMs(pushWorking: Boolean, trusted: Boolean): Long = if (pushWorking && trusted) PERIOD_PUSH_MS else PERIOD_NO_PUSH_MS

    /** A miss within the hold. A clock set back a little (pushMissedAt up to one hold in the future) still counts — the
     *  safe side; one further ahead than that is a broken value and is ignored (never a 30 min check for good). */
    fun missedRecently(st: LinkState, now: Long): Boolean =
        st.pushMissedAt > 0 && now - st.pushMissedAt < MISSED_HOLD_MS && st.pushMissedAt - now < MISSED_HOLD_MS

    /** The Link screen's push line. CHECKING (1.0 FXC, QE1 NIT-1 l.116): push can work here, the phone has neither a
     *  token nor the server's answer yet, no fetch failed, and it is still connecting or a token request is running
     *  (PushPolicy.FETCH_INFLIGHT_MS) — before, "No instant updates…" showed under "Connecting…" on every switch-on.
     *  A fetch that never answers falls back to OFF after that minute. UNSURE (SHOULD-R1): push works but this phone
     *  may hold it back ([why] != NONE). */
    enum class Line { NONE, CHECKING, ON, UNSURE, OFF }

    fun line(st: LinkState, why: Why, now: Long): Line = when {
        !st.enabled -> Line.NONE
        PushPolicy.working(st) -> if (why == Why.NONE) Line.ON else Line.UNSURE
        st.push == PushMode.AVAILABLE && st.pushToken.isEmpty() && st.serverPush.isEmpty() && st.tokenFailures == 0 &&
            (st.status == ServerStatus.CONNECTING ||
                (st.tokenAttemptAt > 0 && now >= st.tokenAttemptAt && now - st.tokenAttemptAt < PushPolicy.FETCH_INFLIGHT_MS)) -> Line.CHECKING
        else -> Line.OFF
    }

    /** A push ping arrived (LinkPushEntry.onSyncPing). */
    fun pinged(st: LinkState, now: Long): LinkState = st.copy(lastPingAt = now)

    /**
     * A sync fetched commands created at [createdAt] (server clock) at phone time [now]; [skew] = phone − server
     * (LinkReliability.skew). A push was MISSED when push looked working, the phone had synced before ([LinkState
     * .lastSyncAt] > 0 — that run is the reference), no ping arrived since that sync, and a command created after it
     * has waited [MISSED_AFTER_MS] or more. The moment to keep as [LinkState.pushMissedAt], or null (nothing missed).
     * A push-woken sync never counts: its ping is newer than the last sync.
     */
    fun missed(st: LinkState, createdAt: List<Long>, now: Long, skew: Long): Long? {
        if (!st.enabled || !PushPolicy.working(st) || st.lastSyncAt <= 0L || createdAt.isEmpty()) return null
        if (st.lastPingAt > st.lastSyncAt) return null
        val waited = createdAt.any { c ->
            val atPhone = c + skew
            c > 0 && atPhone > st.lastSyncAt && now - atPhone >= MISSED_AFTER_MS
        }
        return if (waited) now else null
    }
}

object StatusExtras {
    /** [lastSyncAt] > 0: add "Last sync <time>." (OFFLINE / RATE_LIMITED); [pushOff]: add "push off — checks every 30 min"
     *  (CONNECTED, whose own text already names the last sync). */
    data class Extras(val lastSyncAt: Long, val pushOff: Boolean)

    fun of(st: LinkState): Extras {
        if (!st.enabled) return Extras(0, false)
        val waiting = st.status == ServerStatus.OFFLINE || st.status == ServerStatus.RATE_LIMITED
        return Extras(if (waiting && st.lastSyncAt > 0) st.lastSyncAt else 0, st.status == ServerStatus.CONNECTED && !PushPolicy.working(st))
    }
}

/** R-M1: the receiver's PendingResult.finish() exactly once — from the finished work or from the 8 s timer. */
class FinishOnce(private val finish: () -> Unit) {
    private val done = AtomicBoolean(false)
    /** true when this call finished it. */
    fun run(): Boolean {
        if (!done.compareAndSet(false, true)) return false
        try { finish() } catch (t: Throwable) {}
        return true
    }
    val finished: Boolean get() = done.get()
}

/**
 * R-M1 (v1.4): Link's LOCAL lock. Held only around plan / apply / commit / notify sections — SyncPlan with the data
 * layer's apply, the LinkStore commit of its result, LinkNotifs.show — never across a network call (LinkClient.call
 * refuses to run while the calling thread holds it). Undo / Allow / Deny wait at most one such section (milliseconds),
 * never for the network. Lock order (INTEGRATION.md §8): LinkLocal → data layer (rearmLock → Store.lock → ChangeStore
 * lock) → LinkStore.lock. Nothing that holds a data-layer lock or LinkStore.lock takes LinkLocal (Link.onLocalChange
 * doesn't), and the ring path never takes it.
 */
object LinkLocal {
    private val lock = java.util.concurrent.locks.ReentrantLock()

    fun <T> run(f: () -> T): T {
        lock.lock()
        try { return f() } finally { lock.unlock() }
    }

    fun heldByMe(): Boolean = lock.isHeldByCurrentThread
}

/**
 * FX2 (Phase B reliability review, M1): how many Link notifications may be up at once. Android refuses an app's 51st
 * notification that is not a foreground service's (NotificationManagerService MAX_PACKAGE_NOTIFICATIONS) WITHOUT any
 * error, and the ones it would refuse first are 0.2's safety nets (Notifs.postFallback / postEmergency, missed-alarm
 * notices, the X02 wake-up check and Sunrise prompts). So Link keeps to its own budget. PURE (JVM group "fx2");
 * LinkNotifs only feeds it the app's active notifications and does what [plan] says.
 *   - at most [MAX_LINK] notifications tagged link_change + link_request;
 *   - full: the OLDEST link_change is cancelled to make room (a request outranks a change); all requests: not posted;
 *   - at [PACKAGE_GUARD] app notifications or more, Link never ADDS one (the summary included); replacing one, or
 *     evicting one to post one (the count stays), is fine;
 *   - whenever something was cancelled or not posted: one silent summary (link_notice / [ID_SUMMARY], no count, so
 *     nothing is persisted) that opens Agent access, where every change can be undone and every request answered.
 */
object LinkNotifBudget {
    const val MAX_LINK = 8
    const val PACKAGE_GUARD = 40
    const val TAG_CHANGE = "link_change"
    const val TAG_REQUEST = "link_request"
    const val TAG_NOTICE = "link_notice"
    const val ID_SUMMARY = 7392
    /** link_change notifications (and the summary) time out like requests do. */
    const val CHANGE_TIMEOUT_MS = 24 * 3_600_000L
    /** NotificationManager.notify / cancel are asynchronous: what this process did in the last few seconds counts even
     *  if getActiveNotifications doesn't show it yet ([NotifShadow]). */
    const val SHADOW_MS = 3_000L
    /** X02Notifs.TAG_SUNRISE / TAG_STILL_UP (alarm/X02Notifs.kt): while one is up, Link never peeks a heads-up over it. */
    val QUIET_TAGS = setOf("x02_sunrise", "x02_still_up")

    data class Active(val tag: String?, val id: Int, val postTime: Long)
    data class Key(val tag: String?, val id: Int)
    enum class Kind(val tag: String) { CHANGE(TAG_CHANGE), REQUEST(TAG_REQUEST) }
    enum class Summary { NONE, POST, REFRESH }
    /** Cancel [cancel] (in order), then post the new notification if [post], then post / refresh the summary. */
    data class Plan(val cancel: List<Key>, val post: Boolean, val summary: Summary)

    fun isLink(tag: String?): Boolean = tag == TAG_CHANGE || tag == TAG_REQUEST

    private fun has(active: List<Active>, tag: String?, id: Int) = active.any { it.tag == tag && it.id == id }

    /** [active] = the app's active notifications (all tags), [packageTotal] = how many the app has (the larger of the
     *  two counts); the new one is [kind] with notification id [id]. */
    fun plan(active: List<Active>, packageTotal: Int, kind: Kind, id: Int): Plan {
        if (has(active, kind.tag, id)) return Plan(emptyList(), post = true, summary = Summary.NONE)   // a replacement
        val total = maxOf(packageTotal, active.size)
        val links = active.count { isLink(it.tag) }
        val changes = active.filter { it.tag == TAG_CHANGE }.sortedWith(compareBy<Active>({ it.postTime }, { it.id }))
        // evictions: room in Link's own budget (also trims a backlog an older build left), and one-for-one at the guard
        val need = maxOf(0, links - (MAX_LINK - 1), if (total >= PACKAGE_GUARD) 1 else 0)
        val post = need <= changes.size
        val cancel = ArrayList<Key>()
        if (post) changes.take(need).forEach { cancel += Key(it.tag, it.id) }
        if (post && cancel.isEmpty()) return Plan(emptyList(), post = true, summary = Summary.NONE)
        val after = total - cancel.size + (if (post) 1 else 0)
        val summary = when {
            has(active, TAG_NOTICE, ID_SUMMARY) -> Summary.REFRESH
            after < PACKAGE_GUARD -> Summary.POST
            else -> {
                // at the guard the summary is added only in place of one more (the oldest remaining) change
                val more = changes.drop(cancel.size).firstOrNull()
                if (more != null) { cancel += Key(more.tag, more.id); Summary.POST } else Summary.NONE
            }
        }
        return Plan(cancel, post, summary)
    }

    /** The active list once [p] (for [kind] / [id]) is done at [now] — LinkNotifs posts several in one go. */
    fun after(active: List<Active>, p: Plan, kind: Kind, id: Int, now: Long): List<Active> {
        val gone = p.cancel.toHashSet()
        val out = active.filter { Key(it.tag, it.id) !in gone }.toMutableList()
        if (p.post) { out.removeAll { it.tag == kind.tag && it.id == id }; out += Active(kind.tag, id, now) }
        if (p.summary != Summary.NONE) { out.removeAll { it.tag == TAG_NOTICE && it.id == ID_SUMMARY }; out += Active(TAG_NOTICE, ID_SUMMARY, now) }
        return out
    }

    /** A one-off Link notice (replaced, started over): posted only if it is already up or the app is under the guard. */
    fun mayAdd(active: List<Active>, packageTotal: Int, tag: String?, id: Int): Boolean =
        has(active, tag, id) || maxOf(packageTotal, active.size) < PACKAGE_GUARD

    /** Post silently (no heads-up): an alarm is ringing, or the Sunrise / wake-up check prompt is up. */
    fun quiet(ringing: Boolean, activeTags: Collection<String?>): Boolean = ringing || activeTags.any { it in QUIET_TAGS }
}

/** FX2 (M1): what this process posted / cancelled in the last [windowMs], merged into getActiveNotifications (which
 *  lags behind notify / cancel), so two posts a moment apart never both see a free slot. Thread-safe. */
class NotifShadow(private val windowMs: Long = LinkNotifBudget.SHADOW_MS) {
    private class Op(val posted: Boolean, val at: Long)
    private val ops = LinkedHashMap<LinkNotifBudget.Key, Op>()

    @Synchronized fun posted(k: LinkNotifBudget.Key, at: Long) { ops.remove(k); ops[k] = Op(true, at) }
    @Synchronized fun cancelled(k: LinkNotifBudget.Key, at: Long) { ops.remove(k); ops[k] = Op(false, at) }

    @Synchronized fun merge(active: List<LinkNotifBudget.Active>, now: Long): List<LinkNotifBudget.Active> {
        ops.entries.removeAll { now - it.value.at !in 0..windowMs }
        val out = ArrayList<LinkNotifBudget.Active>()
        for (a in active) {
            val op = ops[LinkNotifBudget.Key(a.tag, a.id)]
            when {
                op == null -> out += a
                op.posted -> out += a.copy(postTime = maxOf(a.postTime, op.at))
                else -> {}   // cancelled a moment ago, not gone from the list yet
            }
        }
        for ((k, op) in ops) if (op.posted && out.none { it.tag == k.tag && it.id == k.id }) out += LinkNotifBudget.Active(k.tag, k.id, op.at)
        return out
    }
}

/** FX2 (N4): PackageManager component states (COMPONENT_ENABLED_STATE_*). LinkPushReceiver is declared
 *  android:enabled="false", so DEFAULT and every DISABLED_* state already mean "off": Link writes the setting only
 *  when it would change something (a never-on phone's first start of this build changes nothing). */
object ComponentSwitch {
    const val DEFAULT = 0
    const val ENABLED = 1
    const val DISABLED = 2

    /** [current] = getComponentEnabledSetting (negative = couldn't be read: write, as before). */
    fun needsChange(current: Int, on: Boolean): Boolean = if (on) current != ENABLED else current == ENABLED || current < 0
}
