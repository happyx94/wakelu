package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AckDrain
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.CommandDecode
import com.lulabs.wakelu.link.FinishOnce
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkLocal
import com.lulabs.wakelu.link.LinkReliability
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStateJson
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.PushMode
import com.lulabs.wakelu.link.PushPolicy
import com.lulabs.wakelu.link.ServerStatus
import com.lulabs.wakelu.link.StatusExtras
import com.lulabs.wakelu.link.SyncBudget
import com.lulabs.wakelu.link.SyncPlan
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/* PROTOCOL v1.4 "reliability fixes" (reliability.md): the pure parts of R-M1, R-S1, R-S2, R-S5,
 * R-N4, R-N6, R-N7, R-N8, R-N12 (LinkReliability.kt, LinkWire v1.4 fields, LinkStateJson, SyncPlan). The Android
 * wiring (JobScheduler, receivers, executors) is compile-checked only; see INTEGRATION.md §8 + the drills. */
object ReliabilityCases {
    private val TOKEN = "dGVzdC10b2tlbg:APA91b" + "x".repeat(140)
    private val TOKEN2 = "dGVzdC10b2tlbg:APA91b" + "y".repeat(140)
    private val CONFIRMED = listOf(LocalAgent("aide", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY))
    private val ON = LinkState(enabled = true, agents = CONFIRMED)
    /** The phone believes the server holds its token. */
    private val BELIEVES = ON.copy(push = PushMode.AVAILABLE, pushToken = TOKEN, pushTokenSent = true)

    private fun ack(n: Int) = Ack(F.cid(n), Ack.APPLIED)
    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)
    private fun today(env: FakeEnv) = Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()
    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, today(env)).items, st, env)

    fun run() {
        T.group = "reliability"
        constants()
        budget()
        ackDrain()
        pushPolicy()
        statusExtras()
        finishOnce()
        wire()
        stateJson()
        lostNotices()
        linkOffOrphans()
    }

    // ------------------------------------------------------------------------------------------- consts + clock skew
    private fun constants() {
        T.eq("rel.const.deadline", LinkReliability.SYNC_DEADLINE_MS, 60_000L)
        T.eq("rel.const.requests", LinkReliability.MAX_REQUESTS_PER_SYNC, 30)
        T.eq("rel.const.page", LinkReliability.COMMANDS_PAGE, 50)
        T.eq("rel.const.finish", LinkReliability.ACTION_FINISH_MS, 8_000L)
        T.check("rel.servernow.ok", LinkReliability.serverNowOk(F.NOW))
        T.check("rel.servernow.bad", listOf(0L, -1L, 1_000L, 5_000_000_000_000L).none { LinkReliability.serverNowOk(it) })
        // phone 10 min fast: skew +10 min, expiry judged at the server's clock
        T.eq("rel.skew.fast", LinkReliability.skew(F.NOW + 600_000, F.NOW), 600_000L)
        T.eq("rel.skew.slow", LinkReliability.skew(F.NOW - 3 * F.HOUR, F.NOW), -3 * F.HOUR)
        T.eq("rel.expiry-now.server", LinkReliability.expiryNow(F.NOW + 600_000, F.NOW), F.NOW)
        T.eq("rel.expiry-now.no-server", LinkReliability.expiryNow(F.NOW + 600_000, 0), F.NOW + 600_000)
        T.eq("rel.expiry-now.bad-server", LinkReliability.expiryNow(F.NOW, 42), F.NOW)
        T.eq("rel.more-pages", listOf(false to 0, false to 49, false to 50, true to 0, true to 3, false to 101).map { LinkReliability.morePages(it.first, it.second) },
            listOf(false, false, true, true, true, true))
    }

    // ------------------------------------------------------------------------------------------- SyncBudget (R-M1, R-S5)
    private fun budget() {
        var t = 1_000L
        val b = SyncBudget({ t })
        var n = 0
        while (b.take()) n++
        T.eq("rel.budget.max-requests", n, 30)
        T.eq("rel.budget.used", b.used, 30)
        T.check("rel.budget.refused-not-counted", !b.take() && b.used == 30)

        t = 0
        val r = SyncBudget({ t })
        repeat(27) { r.take() }
        T.check("rel.budget.reserve-fits", r.canStart(2))
        r.take()
        T.check("rel.budget.reserve-kept", !r.canStart(2) && !r.take(2) && r.canStart(0) && r.used == 28)
        T.check("rel.budget.reserve-used-last", r.take() && r.take() && !r.take() && r.used == 30)

        t = 0
        val d = SyncBudget({ t })
        t = 59_999
        T.check("rel.budget.before-deadline", d.canStart() && !d.expired())
        t = 60_000
        T.check("rel.budget.at-deadline", d.expired() && !d.take() && d.used == 0)
        t = -5
        T.check("rel.budget.clock-backwards-stops", d.expired() && !d.canStart())
        val small = SyncBudget({ 0L }, deadlineMs = 10, maxRequests = 3)
        T.check("rel.budget.custom-limits", small.take() && small.take() && small.take() && !small.take())
    }

    // ------------------------------------------------------------------------------------------- AckDrain (R-S5)
    private fun ackDrain() {
        fun drainWith(outs: List<LinkHttp.Outcome>, n: Int = outs.size, budget: SyncBudget = SyncBudget({ 0L }), reserve: Int = 0): Pair<AckDrain.Run, Int> {
            var calls = 0
            val acks = (1..n).map { ack(it) }
            val r = AckDrain.drain(acks, budget, reserve) { _ -> outs[calls++] }
            return r to calls
        }
        val ok = LinkHttp.Outcome.Ok(200, "{}")
        val (all, allCalls) = drainWith(listOf(ok, ok, ok))
        T.check("rel.ack.all-sent", all.sent.size == 3 && all.rest.isEmpty() && all.stop == null && !all.budgetHit && allCalls == 3)

        val (mix, mixCalls) = drainWith(listOf(LinkHttp.Outcome.Client(404, "unknown-command"), LinkHttp.Outcome.Client(400, "bad:status"), ok))
        T.check("rel.ack.404-sent-400-dropped", mix.sent.map { it.commandId } == listOf(F.cid(1), F.cid(3)) &&
            mix.dropped.map { it.commandId } == listOf(F.cid(2)) && mix.rest.isEmpty() && mixCalls == 3)

        val stops = listOf(
            "net" to LinkHttp.Outcome.Net("io"), "server" to LinkHttp.Outcome.Server(503), "rate" to LinkHttp.Outcome.Rate("rate-limited"),
            "access" to LinkHttp.Outcome.AccessRefused(403), "auth" to LinkHttp.Outcome.Auth(401, "unknown-device"),
            "offline" to LinkHttp.Outcome.Client(409, "offline"), "replaced" to LinkHttp.Outcome.Replaced,
            "local" to LinkHttp.Outcome.Client(0, "local-lock"),
        )
        for ((name, o) in stops) {
            val (r, calls) = drainWith(listOf(ok, o, ok, ok))
            T.check("rel.ack.stops-at-first.$name", r.stop == o && calls == 2 && r.sent.size == 1 &&
                r.rest.map { it.commandId } == listOf(F.cid(2), F.cid(3), F.cid(4)) && !r.budgetHit) { "calls=$calls rest=${r.rest.size}" }
        }
        // budget: 3 requests, 2 kept for the upload -> one ack goes now, two stay unsent
        val (b, bCalls) = drainWith(listOf(ok, ok, ok), budget = SyncBudget({ 0L }, maxRequests = 3), reserve = 2)
        T.check("rel.ack.budget-hit", b.sent.size == 1 && b.rest.size == 2 && b.budgetHit && b.stop == null && bCalls == 1)
        // pacing: 100 acks in one fresh sync -> 28 requests (30 − 2 for the PUT), the other 72 wait for the follow-up
        val (p, pCalls) = drainWith(List(100) { ok }, budget = SyncBudget({ 0L }), reserve = LinkReliability.UPLOAD_RESERVE)
        T.check("rel.ack.paced-30", pCalls == 28 && p.sent.size == 28 && p.rest.size == 72 && p.budgetHit) { "calls=$pCalls" }
        val (e, eCalls) = drainWith(emptyList(), n = 0)
        T.check("rel.ack.empty", e.sent.isEmpty() && e.rest.isEmpty() && eCalls == 0 && !e.budgetHit)
        T.eq("rel.ack.verdicts", listOf(ok, LinkHttp.Outcome.Client(404, ""), LinkHttp.Outcome.Client(400, "bad:x"), LinkHttp.Outcome.Server(500))
            .map { AckDrain.verdict(it) }, listOf(AckDrain.Verdict.SENT, AckDrain.Verdict.SENT, AckDrain.Verdict.DROPPED, AckDrain.Verdict.STOP))
        T.eq("rel.http.local-error-code", listOf(LinkHttp.errorCode(LinkHttp.Outcome.Client(0, "upload:no-doc")),
            LinkHttp.errorCode(LinkHttp.Outcome.Client(0, "")), LinkHttp.errorCode(LinkHttp.Outcome.Client(400, "bad:x"))),
            listOf("upload:no-doc", "local", "http:400:bad:x"))
        T.check("rel.http.local-not-retryable", !LinkHttp.retryable(LinkHttp.Outcome.Client(0, "save-device")) &&
            LinkHttp.statusOf(LinkHttp.Outcome.Client(0, "save-device")) == ServerStatus.ERROR)
    }

    // ------------------------------------------------------------------------------------------- PushPolicy (R-S1, R-S2)
    private fun pushPolicy() {
        T.eq("rel.push.decode", listOf<Any?>("ok", "none", "unregistered", "OK", "maybe", 1L, null, true).map { PushPolicy.decode(it) },
            listOf("ok", "none", "unregistered", null, null, null, null, null))
        T.check("rel.push.believes", PushPolicy.believesToken(BELIEVES) && !PushPolicy.believesToken(BELIEVES.copy(pushTokenSent = false)) &&
            !PushPolicy.believesToken(BELIEVES.copy(pushToken = "")) && !PushPolicy.believesToken(BELIEVES.copy(push = PushMode.UNAVAILABLE)))
        T.eq("rel.push.working", listOf(BELIEVES, BELIEVES.copy(serverPush = "ok"), BELIEVES.copy(serverPush = "none"),
            BELIEVES.copy(serverPush = "unregistered"), BELIEVES.copy(pushToken = ""), BELIEVES.copy(push = PushMode.UNAVAILABLE)).map { PushPolicy.working(it) },
            listOf(true, true, false, false, false, false))

        val absent = PushPolicy.onServerPush(BELIEVES, null, F.NOW)
        T.check("rel.push.absent-ignored", absent.state == BELIEVES && !absent.refresh)
        val ok = PushPolicy.onServerPush(BELIEVES, "ok", F.NOW)
        T.check("rel.push.ok-no-refresh", !ok.refresh && ok.state.serverPush == "ok" && ok.state.pushToken == TOKEN)

        val none = PushPolicy.onServerPush(BELIEVES, "none", F.NOW)
        T.check("rel.push.none-refreshes", none.refresh && !none.resetIdentity && none.state.pushToken.isEmpty() && !none.state.pushTokenSent &&
            none.state.serverPush == "none" && none.state.tokenRefreshes == 1 && none.state.tokenAttemptAt == F.NOW)
        T.check("rel.push.none-30-min", !PushPolicy.working(none.state))
        val unreg = PushPolicy.onServerPush(BELIEVES, "unregistered", F.NOW)
        T.check("rel.push.unregistered-refreshes", unreg.refresh && unreg.state.pushToken.isEmpty())
        // not sent yet (the push-token POST is still to come): the server's "none" is expected, no refresh
        val notSent = PushPolicy.onServerPush(BELIEVES.copy(pushTokenSent = false), "none", F.NOW)
        T.check("rel.push.none-before-send", !notSent.refresh && notSent.state.pushToken == TOKEN && notSent.state.serverPush == "none")
        val noTok = PushPolicy.onServerPush(ON.copy(push = PushMode.UNAVAILABLE), "none", F.NOW)
        T.check("rel.push.none-without-push", !noTok.refresh && noTok.state.serverPush == "none")

        // bounded: a server that keeps saying "none" right after each new token never makes a token <-> sync loop
        fun withNewToken(s: LinkState, tok: String) = PushPolicy.onToken(s, tok, true, F.NOW).copy(pushTokenSent = true)
        val s1 = withNewToken(none.state, TOKEN2)
        val again = PushPolicy.onServerPush(s1, "none", F.NOW + 1_000)
        T.check("rel.push.refresh-bounded", !again.refresh && again.state.pushToken == TOKEN2)
        val later = PushPolicy.onServerPush(s1, "none", F.NOW + LinkHttp.backoffMs(0))
        T.check("rel.push.refresh-after-backoff", later.refresh && !later.resetIdentity && later.state.tokenRefreshes == 2)
        val s2 = withNewToken(later.state, TOKEN)
        T.check("rel.push.refresh-second-wait", !PushPolicy.onServerPush(s2, "none", F.NOW + LinkHttp.backoffMs(0) + LinkHttp.backoffMs(1) - 1).refresh)
        val third = PushPolicy.onServerPush(s2, "none", F.NOW + LinkHttp.backoffMs(0) + LinkHttp.backoffMs(1))
        T.check("rel.push.third-resets-identity", third.refresh && third.resetIdentity && third.state.tokenRefreshes == 3)
        T.check("rel.push.refresh-clock-back", PushPolicy.refresh(s2, F.NOW - F.DAY).refresh)
        T.check("rel.push.refresh-off-noop", !PushPolicy.refresh(BELIEVES.copy(enabled = false), F.NOW).refresh &&
            !PushPolicy.refresh(BELIEVES.copy(push = PushMode.UNAVAILABLE), F.NOW).refresh)
        T.check("rel.push.ping-resets", PushPolicy.onPing(third.state).tokenRefreshes == 0 && PushPolicy.onPing(BELIEVES) === BELIEVES)

        // R-S1: tokenDue / onToken
        val avail = ON.copy(push = PushMode.AVAILABLE)
        T.check("rel.token.due-first", PushPolicy.tokenDue(avail, F.NOW))
        val asked = PushPolicy.attempt(avail, F.NOW)
        T.check("rel.token.in-flight", !PushPolicy.tokenDue(asked, F.NOW + 59_999) && PushPolicy.tokenDue(asked, F.NOW + 60_000))
        val failed = PushPolicy.onToken(asked, null, true, F.NOW + 5_000)
        T.check("rel.token.fail-keeps-available", failed.push == PushMode.AVAILABLE && failed.pushToken.isEmpty() && failed.tokenFailures == 1)
        T.check("rel.token.fail-backoff", !PushPolicy.tokenDue(failed, F.NOW + LinkHttp.backoffMs(0) - 1) && PushPolicy.tokenDue(failed, F.NOW + LinkHttp.backoffMs(0)))
        val failed2 = PushPolicy.onToken(PushPolicy.attempt(failed, F.NOW + 30_000), null, true, F.NOW + 31_000)
        T.check("rel.token.fail-backoff-grows", failed2.tokenFailures == 2 && !PushPolicy.tokenDue(failed2, F.NOW + 30_000 + LinkHttp.backoffMs(1) - 1) &&
            PushPolicy.tokenDue(failed2, F.NOW + 30_000 + LinkHttp.backoffMs(1)))
        T.check("rel.token.clock-back-due", PushPolicy.tokenDue(failed2, F.NOW))
        T.check("rel.token.not-due", !PushPolicy.tokenDue(BELIEVES, F.NOW) && !PushPolicy.tokenDue(avail.copy(enabled = false), F.NOW) &&
            !PushPolicy.tokenDue(ON.copy(push = PushMode.UNAVAILABLE), F.NOW))
        val got = PushPolicy.onToken(failed2, TOKEN, true, F.NOW)
        T.check("rel.token.got", got.push == PushMode.AVAILABLE && got.pushToken == TOKEN && !got.pushTokenSent && got.tokenFailures == 0)
        T.check("rel.token.same-kept-sent", PushPolicy.onToken(BELIEVES, TOKEN, true, F.NOW).pushTokenSent)
        T.check("rel.token.new-unsent", PushPolicy.onToken(BELIEVES, TOKEN2, true, F.NOW).let { it.pushToken == TOKEN2 && !it.pushTokenSent })
        val unavailable = PushPolicy.onToken(BELIEVES, null, false, F.NOW)
        T.check("rel.token.unavailable-only-when-cannot", unavailable.push == PushMode.UNAVAILABLE && unavailable.pushToken.isEmpty() && !unavailable.pushTokenSent)
        T.check("rel.token.fail-keeps-token", PushPolicy.onToken(BELIEVES, null, true, F.NOW).let { it.pushToken == TOKEN && it.pushTokenSent && it.tokenFailures == 0 })
        T.check("rel.token.malformed-is-none", PushPolicy.onToken(avail, "short", true, F.NOW).let { it.pushToken.isEmpty() && it.tokenFailures == 1 })
    }

    // ------------------------------------------------------------------------------------------- StatusExtras (R-N8)
    private fun statusExtras() {
        val st = BELIEVES.copy(lastSyncAt = F.NOW - F.HOUR)
        T.eq("rel.status.offline-last-sync", StatusExtras.of(st.copy(status = ServerStatus.OFFLINE)), StatusExtras.Extras(F.NOW - F.HOUR, false))
        T.eq("rel.status.rate-last-sync", StatusExtras.of(st.copy(status = ServerStatus.RATE_LIMITED)).lastSyncAt, F.NOW - F.HOUR)
        T.eq("rel.status.offline-never", StatusExtras.of(st.copy(status = ServerStatus.OFFLINE, lastSyncAt = 0)), StatusExtras.Extras(0, false))
        T.eq("rel.status.connected-push-ok", StatusExtras.of(st.copy(status = ServerStatus.CONNECTED)), StatusExtras.Extras(0, false))
        T.eq("rel.status.connected-push-off", StatusExtras.of(st.copy(status = ServerStatus.CONNECTED, serverPush = "none")), StatusExtras.Extras(0, true))
        T.eq("rel.status.connected-no-play", StatusExtras.of(ON.copy(status = ServerStatus.CONNECTED, push = PushMode.UNAVAILABLE)), StatusExtras.Extras(0, true))
        T.eq("rel.status.error-plain", StatusExtras.of(st.copy(status = ServerStatus.ERROR)), StatusExtras.Extras(0, false))
        T.eq("rel.status.off-plain", StatusExtras.of(st.copy(enabled = false, status = ServerStatus.OFFLINE)), StatusExtras.Extras(0, false))
    }

    // ------------------------------------------------------------------------------------------- FinishOnce + LinkLocal (R-M1)
    private fun finishOnce() {
        val n = AtomicInteger()
        val f = FinishOnce { n.incrementAndGet() }
        T.check("rel.finish.not-yet", !f.finished && n.get() == 0)
        f.run(); f.run()
        T.check("rel.finish.once", f.finished && n.get() == 1)
        val m = AtomicInteger()
        val g = FinishOnce { m.incrementAndGet() }
        val go = CountDownLatch(1)
        val threads = (1..8).map { Thread { go.await(); g.run() }.apply { start() } }
        go.countDown(); threads.forEach { it.join(5_000) }
        T.eq("rel.finish.once-racing", m.get(), 1)
        val h = FinishOnce { throw IllegalStateException("finish failed") }
        T.check("rel.finish.throwing-still-once", runCatching { h.run() }.isSuccess && h.finished && runCatching { h.run() }.isSuccess)

        T.check("rel.local.not-held", !LinkLocal.heldByMe())
        T.check("rel.local.held-inside", LinkLocal.run { LinkLocal.heldByMe() })
        T.check("rel.local.reentrant", LinkLocal.run { LinkLocal.run { LinkLocal.heldByMe() } } && !LinkLocal.heldByMe())
        T.check("rel.local.released-on-throw", runCatching { LinkLocal.run { error("x") } }.isFailure && !LinkLocal.heldByMe())
        var other = true
        LinkLocal.run { val t = Thread { other = LinkLocal.heldByMe() }; t.start(); t.join(5_000) }
        T.check("rel.local.per-thread", !other)
    }

    // ------------------------------------------------------------------------------------------- wire (R-N4, R-N7, R-S2)
    private fun wire() {
        val c = F.cmd(F.cid(1), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Gym")))
        fun body(extra: Map<String, Any?>, vararg cmds: Map<String, Any?>) = LinkJson.write(linkedMapOf<String, Any?>("commands" to cmds.toList()) + extra)

        val v14 = LinkWire.decodeCommands(body(mapOf("serverNow" to F.NOW, "more" to true, "push" to "none"), c), F.NOW, F.TODAY)
        T.check("rel.wire.v14-fields", v14.error == null && v14.serverNow == F.NOW && v14.more && v14.push == "none" && v14.truncated && v14.items.size == 1)
        val old = LinkWire.decodeCommands(F.body(c), F.NOW, F.TODAY)
        T.check("rel.wire.older-server", old.error == null && old.serverNow == 0L && !old.more && old.push == null && !old.truncated)
        val bad = LinkWire.decodeCommands(body(mapOf("serverNow" to "soon", "more" to "yes", "push" to "maybe"), c), F.NOW, F.TODAY)
        T.check("rel.wire.junk-fields-ignored", bad.error == null && bad.serverNow == 0L && !bad.more && bad.push == null && bad.items.size == 1)
        T.eq("rel.wire.insane-servernow", LinkWire.decodeCommands(body(mapOf("serverNow" to 12L), c), F.NOW, F.TODAY).serverNow, 0L)
        val shapeErr = LinkWire.decodeCommands(LinkJson.write(linkedMapOf("serverNow" to F.NOW, "push" to "ok")), F.NOW, F.TODAY)
        T.check("rel.wire.shape-error-keeps-push", shapeErr.error == "shape" && shapeErr.push == "ok" && !shapeErr.truncated)

        // a full page of 50 without `more` (a server between versions): ask again; 49: done
        val fifty = (1..50).map { F.cmd(F.cid(100 + it), "aide", "full", ch("type" to "skip_next", "uuid" to F.U2)) }
        T.check("rel.wire.full-page-more", LinkWire.decodeCommands(F.body(*fifty.toTypedArray()), F.NOW, F.TODAY).truncated)
        T.check("rel.wire.short-page-done", !LinkWire.decodeCommands(F.body(*fifty.take(49).toTypedArray()), F.NOW, F.TODAY).truncated)

        // R-N7: a command valid for 1 more minute at the server; the phone's clock is 10 min fast
        val soon = F.cmd(F.cid(2), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "A")), createdAt = F.NOW - 60_000, expiresAt = F.NOW + 60_000)
        val fast = F.NOW + 600_000
        T.check("rel.wire.skew-fast-not-expired", LinkWire.decodeCommands(body(mapOf("serverNow" to F.NOW), soon), fast, F.TODAY).items.single() is CommandDecode.Ok)
        T.check("rel.wire.no-servernow-phone-clock", (LinkWire.decodeCommands(F.body(soon), fast, F.TODAY).items.single() as? CommandDecode.Bad)?.reason == "expired")
        // expired 1 min ago at the server; the phone's clock is 2 h slow
        val gone = F.cmd(F.cid(3), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "B")), createdAt = F.NOW - F.HOUR, expiresAt = F.NOW - 60_000)
        T.check("rel.wire.skew-slow-expired", (LinkWire.decodeCommands(body(mapOf("serverNow" to F.NOW), gone), F.NOW - 2 * F.HOUR, F.TODAY).items.single() as? CommandDecode.Bad)?.reason == "expired")

        T.eq("rel.wire.state-reply-push", listOf("""{"ok":true,"deviceSeq":3,"push":"none"}""", """{"ok":true,"deviceSeq":3}""",
            """{"push":"unregistered"}""", """{"push":"weird"}""", "not json", "[]", null).map { LinkWire.decodePushReply(it) },
            listOf("none", null, "unregistered", null, null, null, null))
    }

    // ------------------------------------------------------------------------------------------- state JSON
    private fun stateJson() {
        val s = BELIEVES.copy(serverPush = "unregistered", tokenFailures = 3, tokenAttemptAt = F.NOW, tokenRefreshes = 2, notified = listOf(4L, 9L, 12L))
        val back = LinkStateJson.decode(LinkStateJson.encode(s))
        T.check("rel.state.roundtrip", back.serverPush == "unregistered" && back.tokenFailures == 3 && back.tokenAttemptAt == F.NOW &&
            back.tokenRefreshes == 2 && back.notified == listOf(4L, 9L, 12L)) { "$back" }
        T.eq("rel.state.whole-roundtrip", back, s)
        val raw = LinkStateJson.encode(s).replace("\"unregistered\"", "\"bogus\"").replace("\"tokenFailures\":3", "\"tokenFailures\":-7")
            .replace("[4,9,12]", "[4,-1,\"x\",0,12]")
        val junk = LinkStateJson.decode(raw)
        T.check("rel.state.junk-coerced", junk.serverPush == "" && junk.tokenFailures == 0 && junk.notified == listOf(4L, 12L)) { "$junk" }
        val many = LinkStateJson.decode(LinkStateJson.encode(s.copy(notified = (1L..250L).toList())))
        T.check("rel.state.notified-capped", many.notified.size == LinkState.NOTIFIED_MAX && many.notified.first() == 51L && many.notified.last() == 250L)
        val older = LinkStateJson.decode("""{"enabled":true,"push":"AVAILABLE","pushToken":"$TOKEN","pushTokenSent":true}""")
        T.check("rel.state.pre-v14-defaults", older.serverPush == "" && older.tokenFailures == 0 && older.tokenRefreshes == 0 && older.notified.isEmpty())
        val off = LinkState.offState(s.copy(undone = listOf(4L)), keyLost = false)
        T.check("rel.state.off-keeps-notified", off.notified == listOf(4L, 9L, 12L) && off.undone == listOf(4L) && off.serverPush == "" &&
            off.tokenFailures == 0 && off.tokenRefreshes == 0 && off.tokenAttemptAt == 0L)
    }

    // ------------------------------------------------------------------------------------------- R-N6 lost Undo notices
    private fun lostNotices() {
        val env = FakeEnv(F.base())
        val c1 = F.cmd(F.cid(1), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Gym")))
        val o = feed(env, ON, c1)
        val n = o.notices.single() as Notice.Applied
        // the process died between the apply and LinkNotifs.show: the re-delivery posts the Undo notice it never got
        val calls = env.applyCalls
        val r1 = feed(env, o.state, c1)
        T.check("rel.notice.redeliver-posts-lost", r1.acks.single().status == Ack.APPLIED && env.applyCalls == calls &&
            (r1.notices.singleOrNull() as? Notice.Applied)?.let { it.change.seq == n.change.seq && it.agent == "aide" } == true) { "${r1.notices}" }
        // shown + recorded (LinkSync commits notifiedAfter right after show): never posted again
        val shown = SyncPlan.notifiedAfter(o.state, o.notices)
        T.check("rel.notice.recorded", shown.notified == listOf(n.change.seq))
        T.check("rel.notice.recorded-idempotent", SyncPlan.notifiedAfter(shown, o.notices) === shown && SyncPlan.notifiedAfter(shown, emptyList()) === shown)
        T.check("rel.notice.redeliver-shown-silent", feed(env, shown, c1).notices.isEmpty())
        T.check("rel.notice.new-id-same-rid-silent", feed(env, shown, c1 + ("id" to F.cid(2))).let { it.acks.single().status == Ack.APPLIED && it.notices.isEmpty() })
        // the ledger was lost too (restore): the change log answers; posted once unless recorded
        T.check("rel.notice.ledger-lost-posts", feed(env, ON, c1 + ("id" to F.cid(3))).notices.singleOrNull() is Notice.Applied)
        T.check("rel.notice.ledger-lost-recorded", feed(env, ON.copy(notified = listOf(n.change.seq)), c1 + ("id" to F.cid(4))).notices.isEmpty())
        // undone already: nothing to undo, no notice
        val (st5, r5) = SyncPlan.undo(n.change.seq, o.state, env)
        T.check("rel.notice.undone-precondition", r5 is SyncPlan.UndoResult.Done)
        T.check("rel.notice.undone-silent", feed(env, st5, c1).notices.isEmpty())
        T.check("rel.notice.undone-log-silent", feed(env, ON, c1 + ("id" to F.cid(5))).notices.isEmpty())
        // the cap
        val many = (1L..205L).map { Notice.Applied(n.change.copy(seq = it), "aide") }
        val capped = SyncPlan.notifiedAfter(ON, many)
        T.check("rel.notice.cap", capped.notified.size == LinkState.NOTIFIED_MAX && capped.notified.last() == 205L && capped.notified.first() == 6L)
        T.check("rel.notice.only-applied", SyncPlan.notifiedAfter(ON, listOf(Notice.ApprovalGone(F.cid(9)), Notice.Undone(3))) === ON)
        // a refused command never posts an Undo notice on re-delivery
        val envR = FakeEnv(F.base())
        val view = listOf(LocalAgent("aide", AgentLevel.VIEW, confirmedAt = F.NOW - F.DAY))
        val cr = F.cmd(F.cid(6), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "X")))
        val or1 = feed(envR, ON.copy(agents = view), cr)
        T.check("rel.notice.refused-silent", or1.acks.single().status != Ack.APPLIED && feed(envR, or1.state, cr).notices.isEmpty() &&
            feed(envR, ON.copy(agents = view), cr + ("id" to F.cid(7))).notices.isEmpty())
    }

    // ------------------------------------------------------------------------------------------- R-N12 Link-off orphans
    private fun asked(env: FakeEnv, rid: String, at: Long, by: String = "agent:aide"): Change =
        env.record(Change(seq = 0, at = at, by = by, action = ChangeAction.DELETE, alarmUuid = F.U1, before = null, after = null,
            requestId = rid, status = ApplyStatus.NEEDS_APPROVAL, note = "guard:user-alarm"))

    private fun linkOffOrphans() {
        // the batch's commit was refused (Link went off mid-sync): the log says "asked", the phone holds no approval
        val env = FakeEnv(F.base())
        asked(env, "aide:r-orphan", F.NOW - F.HOUR)
        asked(env, "aide:r-old", F.NOW - 2 * F.DAY)
        asked(env, "app:r-other", F.NOW - F.HOUR, by = "app:com.example.other")
        asked(env, "aide:r-done", F.NOW - F.HOUR)
        env.record(Change(seq = 0, at = F.NOW - 30 * 60_000, by = "agent:aide", action = ChangeAction.DELETE, alarmUuid = F.U1, before = null,
            after = null, requestId = "aide:r-done", status = ApplyStatus.REJECTED, note = "denied"))
        val size0 = env.log.entries.size
        val off = SyncPlan.dropAllPending(ON, env)
        val added = env.log.entries.drop(size0)
        T.check("rel.off.orphans-resolved", added.size == 2 && added.all { it.status == ApplyStatus.REJECTED && it.by == "agent:aide" }) { "$added" }
        T.eq("rel.off.orphan-link-off", added.firstOrNull { it.requestId == "aide:r-orphan" }?.note, SyncPlan.R_LINK_OFF)
        T.eq("rel.off.orphan-expired", added.firstOrNull { it.requestId == "aide:r-old" }?.note, SyncPlan.R_APPROVAL_EXPIRED)
        T.check("rel.off.resolved-untouched", added.none { it.requestId == "aide:r-done" || it.requestId == "app:r-other" })
        T.check("rel.off.orphans-no-notice", off.notices.isEmpty() && off.state.pending.isEmpty() && off.upload)
        val size1 = env.log.entries.size
        val twice = SyncPlan.dropAllPending(ON, env)
        T.check("rel.off.idempotent", env.log.entries.size == size1 && !twice.upload)
        // with an open approval: the pending path logs it once, the orphan pass does not log it again
        val env2 = FakeEnv(F.base())
        val o = feed(env2, ON, F.cmd(F.cid(60), "aide", "full", ch("type" to "delete", "uuid" to F.U1)))
        asked(env2, "aide:r-orphan2", F.NOW - F.HOUR)
        val size2 = env2.log.entries.size
        val off2 = SyncPlan.dropAllPending(o.state, env2)
        val added2 = env2.log.entries.drop(size2)
        T.check("rel.off.pending-and-orphan", added2.map { it.requestId }.sorted() == listOf("aide:r-${F.cid(60)}", "aide:r-orphan2").sorted() &&
            added2.all { it.note == SyncPlan.R_LINK_OFF && it.status == ApplyStatus.REJECTED } && off2.notices == listOf(Notice.ApprovalGone(F.cid(60)))) { "$added2" }
        // the activity list shows the orphan as refused "link off", not as still asking
        T.check("rel.off.orphan-activity", com.lulabs.wakelu.link.LinkCopy.activity(env.log.entries, emptyList())
            .firstOrNull { it.reasonKey == "link_why_link_off" } != null)
        // a re-delivered command for the resolved orphan is answered from the log, never re-asked
        val env3 = FakeEnv(F.base())
        val c = F.cmd(F.cid(61), "aide", "full", ch("type" to "delete", "uuid" to F.U1))
        val first = feed(env3, ON, c)
        T.check("rel.off.orphan-precondition", first.acks.single().status == Ack.NEEDS_APPROVAL)
        SyncPlan.dropAllPending(ON, env3)   // the approval itself never got stored
        val calls = env3.applyCalls
        val re = feed(env3, ON, c + ("id" to F.cid(62)))
        T.check("rel.off.orphan-redeliver-refused", re.acks.single().let { it.status != Ack.NEEDS_APPROVAL && it.status != Ack.APPLIED } &&
            re.state.pending.isEmpty() && env3.applyCalls == calls && env3.d.alarmByUuid(F.U1) != null) { "${re.acks}" }
    }
}
