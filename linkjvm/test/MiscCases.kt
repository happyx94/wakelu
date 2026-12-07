package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.ApprovalLine
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.LedgerEntry
import com.lulabs.wakelu.link.LinkCredsCodec
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkHttp.Outcome
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStateJson
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.NetGate
import com.lulabs.wakelu.link.PendingApproval
import com.lulabs.wakelu.link.PushMode
import com.lulabs.wakelu.link.ServerStatus
import com.lulabs.wakelu.backup.ChangeAction
import java.io.File

/* HTTP classification (PROTOCOL v1.1 (d)), persisted state, the credentials asset, the upload allowlist (P10). */
object MiscCases {
    fun run(root: File) {
        http(); state(); creds(root); upload(); json(); gate()
    }

    /** P8: the single network gate (NetGate, LinkGate.kt) used by LinkClient and push/Fis.kt. */
    private fun gate() {
        T.group = "gate"
        val t0 = 1_000_000L
        val all = listOf("/v1/phone/register", "/v1/phone/state", NetGate.ROUTE_OFFLINE, NetGate.FIS_CREATE, NetGate.FIS_AUTH, NetGate.FIS_DELETE_AUTH, NetGate.FIS_DELETE)
        val g = NetGate()
        T.check("gate.on-allows-all", all.all { g.allowed(true, it, t0) })
        T.check("gate.off-closed-without-tickets", all.none { g.allowed(false, it, t0) })
        // offline ticket: exactly one POST /offline within 60 s, nothing else
        g.grantOffline(t0)
        T.check("gate.offline.other-kinds-still-closed", listOf("/v1/phone/state", NetGate.FIS_CREATE, NetGate.FIS_AUTH, NetGate.FIS_DELETE_AUTH, NetGate.FIS_DELETE).none { g.allowed(false, it, t0 + 1) })
        T.check("gate.offline.once", g.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 59_000) && !g.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 59_001))
        g.grantOffline(t0); T.check("gate.offline.expires", !g.allowed(false, NetGate.ROUTE_OFFLINE, t0 + NetGate.OFFLINE_TICKET_MS + 1))
        g.grantOffline(t0); g.revokeOffline(); T.check("gate.offline.revoked", !g.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 1))
        // push deletion: <= 1 auth refresh + exactly 1 DELETE; never a create or a token-request refresh
        g.grantPushDelete(t0)
        T.check("gate.push.never-create-or-request-auth", !g.allowed(false, NetGate.FIS_CREATE, t0 + 1) && !g.allowed(false, NetGate.FIS_AUTH, t0 + 1))
        T.check("gate.push.not-routes", !g.allowed(false, "/v1/phone/state", t0 + 1) && !g.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 1))
        T.check("gate.push.auth-once", g.allowed(false, NetGate.FIS_DELETE_AUTH, t0 + 2) && !g.allowed(false, NetGate.FIS_DELETE_AUTH, t0 + 3))
        T.check("gate.push.delete-once", g.allowed(false, NetGate.FIS_DELETE, t0 + 4) && !g.allowed(false, NetGate.FIS_DELETE, t0 + 5))
        T.check("gate.push.delete-uses-up-auth", run { g.grantPushDelete(t0); g.allowed(false, NetGate.FIS_DELETE, t0 + 1) } && !g.allowed(false, NetGate.FIS_DELETE_AUTH, t0 + 2))
        g.grantPushDelete(t0)
        T.check("gate.push.expires", !g.allowed(false, NetGate.FIS_DELETE_AUTH, t0 + NetGate.PUSH_DELETE_TICKET_MS + 1) && !g.allowed(false, NetGate.FIS_DELETE, t0 + NetGate.PUSH_DELETE_TICKET_MS + 1))
        g.grantPushDelete(t0); g.revokePushDelete(); T.check("gate.push.revoked", !g.allowed(false, NetGate.FIS_DELETE, t0 + 1))
        // the two allowances are independent
        val h = NetGate(); h.grantOffline(t0); h.grantPushDelete(t0)
        T.check("gate.independent", h.allowed(false, NetGate.FIS_DELETE, t0 + 1) && h.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 2) && all.none { h.allowed(false, it, t0 + 3) })
        // Link on never consumes an allowance (a later off still has it)
        val k = NetGate(); k.grantOffline(t0)
        T.check("gate.on-does-not-consume", k.allowed(true, NetGate.ROUTE_OFFLINE, t0 + 1) && k.allowed(false, NetGate.ROUTE_OFFLINE, t0 + 2))
    }

    private fun http() {
        T.group = "http"
        val html = "<!DOCTYPE html><html><head><title>Access denied | wakelu-link.example.com</title></head></html>"
        T.eq("http.200", LinkHttp.classify(200, "application/json", "{}"), Outcome.Ok(200, "{}"))
        T.eq("http.204", LinkHttp.classify(204, null, null), Outcome.Ok(204, ""))
        T.eq("http.302", LinkHttp.classify(302, "text/html", ""), Outcome.AccessRefused(302))
        T.eq("http.403.html", LinkHttp.classify(403, "text/html; charset=UTF-8", html), Outcome.AccessRefused(403))
        T.eq("http.403.json-no-error", LinkHttp.classify(403, "application/json", "{\"ok\":false}"), Outcome.AccessRefused(403))
        T.eq("http.403.json-claimed-but-html", LinkHttp.classify(403, "application/json", html), Outcome.AccessRefused(403))
        T.eq("http.403.text-with-json-body", LinkHttp.classify(403, "text/html", "{\"error\":\"revoked\"}"), Outcome.AccessRefused(403))
        T.eq("http.403.server", LinkHttp.classify(403, "application/json; charset=utf-8", "{\"error\":\"revoked\"}"), Outcome.Auth(403, "revoked"))
        T.eq("http.403.unknown-principal", LinkHttp.classify(403, "application/json", "{\"error\":\"unknown-principal\"}"), Outcome.Auth(403, "unknown-principal"))
        T.eq("http.401.device-key", LinkHttp.classify(401, "application/json", "{\"error\":\"device-key\"}"), Outcome.Auth(401, "device-key"))
        T.check("http.device-gone.401", LinkHttp.deviceGone(Outcome.Auth(401, "device-key")))
        T.check("http.device-gone.409-offline", LinkHttp.deviceGone(LinkHttp.classify(409, "application/json", "{\"error\":\"offline\"}")))
        T.check("http.device-gone.not-403", !LinkHttp.deviceGone(Outcome.Auth(403, "revoked")) && !LinkHttp.deviceGone(Outcome.Replaced))
        T.eq("http.409.stale-seq", LinkHttp.classify(409, "application/json", "{\"error\":\"stale-seq\",\"storedSeq\":41}"), Outcome.Client(409, "stale-seq", 41))
        T.eq("http.409.stale-seq-no-seq", LinkHttp.classify(409, "application/json", "{\"error\":\"stale-seq\"}"), Outcome.Client(409, "stale-seq", -1))
        T.eq("http.409.stale-seq-negative", LinkHttp.classify(409, "application/json", "{\"error\":\"stale-seq\",\"storedSeq\":-3}"), Outcome.Client(409, "stale-seq", -1))
        T.eq("http.429.retry", LinkHttp.retryable(LinkHttp.classify(429, "application/json", "{\"error\":\"rate-limited\"}")), true)
        T.eq("http.401.empty", LinkHttp.classify(401, null, null), Outcome.AccessRefused(401))
        T.eq("http.409.replaced", LinkHttp.classify(409, "application/json", "{\"error\":\"replaced\"}"), Outcome.Replaced)
        T.eq("http.409.other", LinkHttp.classify(409, "application/json", "{\"error\":\"conflict\"}"), Outcome.Client(409, "conflict"))
        T.eq("http.429", LinkHttp.classify(429, "application/json", "{\"error\":\"rate-limited\"}"), Outcome.Rate("rate-limited"))
        T.eq("http.503", LinkHttp.classify(503, "text/html", html), Outcome.Server(503))
        T.eq("http.530", LinkHttp.classify(530, "text/html", html), Outcome.Server(530))
        T.eq("http.404", LinkHttp.classify(404, "application/json", "{\"error\":\"not-found\"}"), Outcome.Client(404, "not-found"))
        T.eq("http.problem+json", LinkHttp.classify(403, "application/problem+json", "{\"error\":\"revoked\"}"), Outcome.Auth(403, "revoked"))
        T.eq("http.status.access", LinkHttp.statusOf(Outcome.AccessRefused(403)), ServerStatus.ACCESS_REFUSED)
        T.eq("http.status.net", LinkHttp.statusOf(Outcome.Net("timeout")), ServerStatus.OFFLINE)
        T.eq("http.status.auth", LinkHttp.statusOf(Outcome.Auth(403, "revoked")), ServerStatus.AUTH_FAILED)
        T.check("http.retry.access-never", !LinkHttp.retryable(Outcome.AccessRefused(302)) && !LinkHttp.retryable(Outcome.AccessRefused(403)))
        T.check("http.retry.replaced-never", !LinkHttp.retryable(Outcome.Replaced) && !LinkHttp.retryable(Outcome.Client(400, "")) && !LinkHttp.retryable(Outcome.Auth(401, "x")))
        T.check("http.retry.transient", LinkHttp.retryable(Outcome.Server(502)) && LinkHttp.retryable(Outcome.Net("dns")) && LinkHttp.retryable(Outcome.Rate("r")))
        T.eq("http.errorcode.access", LinkHttp.errorCode(Outcome.AccessRefused(403)), "access:403")
        T.eq("http.errorcode.no-body", LinkHttp.errorCode(Outcome.Client(400, "")), "http:400")
        T.eq("http.backoff", listOf(0, 1, 6, 50).map { LinkHttp.backoffMs(it) }, listOf(30_000L, 60_000L, 1_800_000L, 1_800_000L))
    }

    private fun state() {
        T.group = "state"
        val p = PendingApproval(F.cid(1), "aide:x", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + 86_400_000,
            "{\"type\":\"delete\",\"uuid\":\"${F.U1}\"}", "guard:user-alarm")
        val p2 = PendingApproval(F.cid(5), "aide:z", "aide", AgentLevel.FULL, ChangeAction.EDIT, F.U1, F.NOW, F.NOW + 86_400_000,
            "{\"type\":\"edit\",\"uuid\":\"${F.U1}\",\"patch\":{\"hour\":7}}", "guard:user-alarm", toHour = 7, toMinute = 15, silences = 2, ringAt = F.NOW + 3_600_000,
            lines = listOf(ApprovalLine("time", "7:00", "7:15"), ApprovalLine("label", "a\"b → c", null)), owner = "user", labelBy = "agent:aide", labelAt = F.NOW - 60_000)
        val s = LinkState(enabled = true, deviceId = "0123456789abcdef", status = ServerStatus.ACCESS_REFUSED, lastSyncAt = 5, lastContactAt = 6,
            lastError = "access:403", failures = 2, push = PushMode.AVAILABLE, pushToken = "tok:en", pushTokenSent = true, deviceSeq = 42,
            pending = listOf(p, p2), ledger = listOf(LedgerEntry(F.cid(2), "aide:y", Ack.APPLIED, "", 7)),
            unsentAcks = listOf(Ack(F.cid(3), Ack.REJECTED, "denied", F.U1), Ack(F.cid(4), Ack.APPLIED, "", F.U2, linkedMapOf("hour" to 7L, "label" to "a\"b"))),
            undone = listOf(3L, 9L), registered = true,
            agents = listOf(LocalAgent("aide", AgentLevel.FULL, confirmedAt = 11), LocalAgent("claude-code", AgentLevel.EDIT_OWN, revoked = true, confirmedAt = 12)))
        T.eq("state.roundtrip", LinkStateJson.decode(LinkStateJson.encode(s)), s)
        val bad = LinkStateJson.encode(s).replace("\"claude-code\"", "\"Bad Name!\"")
        T.eq("state.agents-validated", LinkStateJson.decode(bad).agents.map { it.name }, listOf("aide"))
        T.eq("state.default", LinkStateJson.decode(LinkStateJson.encode(LinkState())), LinkState())
        T.eq("state.broken", LinkStateJson.decode("{not json"), LinkState())
        T.eq("state.null", LinkStateJson.decode(null), LinkState())
        T.eq("state.other-format", LinkStateJson.decode("{\"format\":\"x\",\"version\":1,\"enabled\":true}").enabled, false)
        T.check("state.no-device-key", !LinkStateJson.encode(s).contains("deviceKey"))
        val key = "B".repeat(43)
        T.eq("state.device.roundtrip", LinkStateJson.decodeDevice(LinkStateJson.encodeDevice("0123456789abcdef", key)), LinkWire.Registered("0123456789abcdef", key))
        T.eq("state.device.bad", LinkStateJson.decodeDevice("{\"deviceId\":\"x\"}"), null)
    }

    private fun creds(root: File) {
        T.group = "creds"
        val fx = File(root, "fixtures/dbl_fixture.bin")
        T.test("creds.fixture-exists") { fx.isFile && fx.length() > 40 }
        val dec = if (fx.isFile) LinkCredsCodec.decode(fx.readBytes()) else null
        T.eq("creds.python-generator-decodes", dec, "synthetic-test-id.access" to "synthetic+fake/value=0123456789\"q\\b")
        val mask = ByteArray(32) { (it * 37 + 11).toByte() }
        val enc = LinkCredsCodec.encode("abc12345.access", "s3cr3t-value-0123456789", mask)
        T.eq("creds.kotlin-roundtrip", LinkCredsCodec.decode(enc), "abc12345.access" to "s3cr3t-value-0123456789")
        T.check("creds.masked", !String(enc, Charsets.ISO_8859_1).contains("s3cr3t") && !String(enc, Charsets.ISO_8859_1).contains("abc12345"))
        T.eq("creds.bad-magic", LinkCredsCodec.decode(enc.copyOf().also { it[0] = 'X'.code.toByte() }), null)
        T.eq("creds.truncated", LinkCredsCodec.decode(enc.copyOf(30)), null)
        T.eq("creds.flipped", LinkCredsCodec.decode(enc.copyOf().also { it[40] = (it[40].toInt() xor 0x55).toByte() }), null)
        T.eq("creds.empty-secret", LinkCredsCodec.decode(LinkCredsCodec.encode("abc12345.access", "", mask)), null)
        T.eq("creds.non-ascii", LinkCredsCodec.decode(LinkCredsCodec.encode("abc12345.access", "sé", mask)), null)
        // Firebase client config (lane F's FirebaseOptions), from the real generator with SYNTHETIC values
        val fx2 = File(root, "fixtures/dbl_fixture_fcm.bin")
        val full = if (fx2.isFile) LinkCredsCodec.decodeFull(fx2.readBytes()) else null
        T.eq("creds.fcm.python-generator", full?.fcm, LinkCredsCodec.Fcm("synthetic-proj", "123456789012", "1:123456789012:android:0123456789abcdef", "SYNTHETICsyntheticSYNTHETICsynth_-01"))
        T.eq("creds.fcm.token-too", full?.let { it.clientId to it.clientSecret }, "synthetic-test-id.access" to "synthetic+fake/value=0123456789\"q\\b")
        T.eq("creds.host.python-generator", if (fx.isFile) LinkCredsCodec.decodeFull(fx.readBytes())?.host else "no-fixture", "link.example.com")
        T.eq("creds.host.kotlin-roundtrip", LinkCredsCodec.decodeFull(LinkCredsCodec.encode("abc12345.access", "s3cr3t-value-0123456789", mask, null, "link.example.org"))?.host, "link.example.org")
        T.eq("creds.host.absent", LinkCredsCodec.decodeFull(enc)?.host, null)
        T.eq("creds.host.bad", LinkCredsCodec.decodeFull(LinkCredsCodec.encode("abc12345.access", "s3cr3t-value-0123456789", mask, null, "evil.example/x"))?.host, null)
        T.eq("creds.fcm.absent", if (fx.isFile) LinkCredsCodec.decodeFull(fx.readBytes())?.fcm else "no-fixture", null)
        val fcm = LinkCredsCodec.Fcm("wakelu-test", "1234567", "1:1234567:android:abcdef0123", "K".repeat(39))
        T.eq("creds.fcm.kotlin-roundtrip", LinkCredsCodec.decodeFull(LinkCredsCodec.encode("abc12345.access", "s3cr3t-value-0123456789", mask, fcm))?.fcm, fcm)
        val wrongSender = fcm.copy(appId = "1:7654321:android:abcdef0123")
        val dw = LinkCredsCodec.decodeFull(LinkCredsCodec.encode("abc12345.access", "s3cr3t-value-0123456789", mask, wrongSender))
        T.check("creds.fcm.mismatch-means-no-push", dw != null && dw.fcm == null && dw.clientId == "abc12345.access")
        T.check("creds.redacted-toString", !fcm.toString().contains("KKKK") && dw?.toString()?.contains("s3cr3t") == false)
    }

    /** A Kotlin port of server/src/mirror.js validateState (read Nov 8): null = the server would accept the body. */
    private fun serverValidate(s: Map<String, Any?>): String? {
        val top = setOf("link", "deviceSeq", "zone", "doc", "next", "changes", "pendingApprovals")
        val uuid = Regex("[A-Za-z0-9-]{1,64}")
        fun isInt(v: Any?, lo: Long, hi: Long) = v is Long && v in lo..hi
        for (k in s.keys) if (k !in top) return "bad:unknown-key"
        if (s["link"] != 1L) return "bad:link"
        if (!isInt(s["deviceSeq"], 0, 9_007_199_254_740_991)) return "bad:deviceSeq"
        val z = s["zone"] as? String ?: return "bad:zone"
        if (z.isEmpty() || z.length > 64 || !Regex("[A-Za-z0-9_+\\-/]+").matches(z) || runCatching { java.time.ZoneId.of(z) }.isFailure) return "bad:zone"
        val d = s["doc"] as? Map<*, *> ?: return "bad:doc"
        if (d["format"] != "wakelu.backup") return "bad:format"
        if (d["version"] != 1L) return "bad:version"
        val secs = d["sections"] as? List<*> ?: return "bad:sections"
        if (secs.isEmpty() || secs.any { x -> (x as? String)?.uppercase()?.replace(Regex("[^A-Z]"), "") !in setOf("ALARMS", "DAYSOFF") }) return "bad:sections"
        if ("settings" in d) return "bad:settings"
        (d["alarms"])?.let { al ->
            val l = al as? List<*> ?: return "bad:alarms"
            if (l.size > 500) return "bad:alarms"
            for (a in l) { val m = a as? Map<*, *> ?: return "bad:alarm"; if ((m["uuid"] as? String)?.let { uuid.matches(it) } != true || !isInt(m["hour"], 0, 23) || !isInt(m["minute"], 0, 59)) return "bad:alarm" }
        }
        (s["next"])?.let { nx ->
            val m = nx as? Map<*, *> ?: return "bad:next"
            if (m.size > 500 || m.any { (k, v) -> !uuid.matches(k.toString()) || !isInt(v, 0, 100_000_000_000_000) }) return "bad:next"
        }
        for (k in listOf("changes", "pendingApprovals")) s[k]?.let { v -> val l = v as? List<*> ?: return "bad:$k"; if (l.size > 50 || l.any { it !is Map<*, *> }) return "bad:$k" }
        return null
    }

    private fun walkKeys(v: Any?, out: MutableList<String>) {
        when (v) {
            is Map<*, *> -> for ((k, x) in v) { out += k.toString(); walkKeys(x, out) }
            is List<*> -> for (x in v) walkKeys(x, out)
        }
    }

    private fun upload() {
        T.group = "upload"
        val d = F.base()
        val docAll = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Section.values().toSet()), false)
        val docSync = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val (fAll, strippedAll) = LinkWire.filterDoc(docAll)
        T.check("upload.filter.settings-stripped", fAll != null && "settings" !in fAll && "settings" in strippedAll) { "$strippedAll" }
        val env = FakeEnv(d)
        val log = (1..60).fold(ChangeLog()) { l, i ->
            com.lulabs.wakelu.backup.Changes.append(l, com.lulabs.wakelu.backup.Change(seq = 0, at = F.NOW + i, by = if (i % 2 == 0) "app:com.example.other" else "agent:aide",
                action = ChangeAction.EDIT, alarmUuid = F.U5, before = d.alarm(5), after = d.alarm(5), requestId = "", status = com.lulabs.wakelu.backup.ApplyStatus.APPLIED, note = ""))
        }
        env.log = log
        val pend = listOf(PendingApproval(F.cid(1), "aide:x", "aide", AgentLevel.FULL, ChangeAction.DELETE, F.U1, F.NOW, F.NOW + 1, "{}", "guard:user-alarm"))
        val u = LinkWire.encodeUpload(docSync, 7, "America/Los_Angeles", mapOf(F.U1 to F.NOW + 3_600_000, "not-a-uuid" to 5L, F.U2 to 0L), log.entries, pend) { id -> d.group(id)?.uuid ?: "" }
        val body = u.body ?: ""
        val o = LinkJson.parseObject(body, 1 shl 20)
        T.check("upload.ok", u.error == null && o != null) { "${u.error}" }
        if (o == null) return
        T.eq("upload.top-keys", o.keys.toList(), LinkWire.UPLOAD_KEYS)
        val doc = o["doc"] as Map<*, *>
        T.check("upload.doc-keys", doc.keys.all { it in LinkWire.DOC_KEYS } && "settings" !in doc) { "${doc.keys}" }
        val alarms = doc["alarms"] as List<*>
        T.eq("upload.no-test-alarm", alarms.map { (it as Map<*, *>)["uuid"] }.toSet(), setOf(F.U1, F.U2, F.U3, F.U4, F.U5))
        T.check("upload.alarm-keys", alarms.all { a -> (a as Map<*, *>).keys.all { it in LinkWire.ALARM_KEYS } && "id" !in a && "groupId" !in a && "isTest" !in a })
        // v1.3 P10: never createdAt / order / the legacy group; updatedAt only for an alarm an agent changed last
        T.check("upload.alarm-keys.no-created-order", alarms.none { a -> (a as Map<*, *>).keys.any { it == "createdAt" || it == "order" || it == "group" } })
        T.eq("upload.alarm-keys.updatedAt-agent-only", alarms.filter { "updatedAt" in (it as Map<*, *>) }.map { (it as Map<*, *>)["uuid"] }.toSet(), setOf(F.U2, F.U3))
        T.eq("upload.alarm-keys.exact-user", (alarms.first { (it as Map<*, *>)["uuid"] == F.U1 } as Map<*, *>).keys, LinkWire.ALARM_KEYS - "updatedAt")
        T.eq("upload.alarm-keys.exact-agent", (alarms.first { (it as Map<*, *>)["uuid"] == F.U2 } as Map<*, *>).keys, LinkWire.ALARM_KEYS)
        val a5 = alarms.first { (it as Map<*, *>)["uuid"] == F.U5 } as Map<*, *>
        T.check("upload.sound-custom", a5["sound"] == "custom")
        T.check("upload.app-id-hidden", a5["createdBy"] == "app" && !body.contains("com.example.other") && !body.contains("content://"))
        T.eq("upload.next", o["next"], mapOf(F.U1 to F.NOW + 3_600_000))
        // v1.3: of the 60 entries only the 30 agent ones (odd seqs) go up; the other app's 30 stay on the phone
        T.eq("upload.changes-agent-only", (o["changes"] as List<*>).size, 30)
        T.eq("upload.changes-newest", ((o["changes"] as List<*>).last() as Map<*, *>)["seq"], 59L)
        T.check("upload.changes-no-app", (o["changes"] as List<*>).all { (it as Map<*, *>)["by"] == "agent:aide" })
        T.eq("upload.pending", (o["pendingApprovals"] as List<*>).single(), mapOf("requestId" to "aide:x", "by" to "agent:aide", "action" to "DELETE", "alarmUuid" to F.U1, "at" to F.NOW))
        val keys = ArrayList<String>(); walkKeys(o, keys)
        T.check("upload.no-device-identifiers", keys.filter { it != "deviceSeq" }.none { k -> listOf("device", "model", "serial", "imei", "android", "settings", "phone").any { k.lowercase().contains(it) } }) { keys.distinct().toString() }
        val groupsSent = doc["groups"] as List<*>
        T.check("upload.groups-keys", groupsSent.size == 2 && groupsSent.all { g -> (g as Map<*, *>).keys.all { it in LinkWire.GROUP_KEYS } && "collapsed" !in g && "id" !in g && "name" !in g && "order" !in g }) { "$groupsSent" }
        T.check("upload.groups-guard-fields", groupsSent.any { g -> (g as Map<*, *>)["uuid"] == F.G2 && g["enabled"] == false })
        T.check("upload.no-collapsed-anywhere", "collapsed" !in keys && docSync.contains("\"collapsed\""))
        // the server's push-token rule (server.js /^[A-Za-z0-9_:.-]{20,4096}$/)
        T.check("push-token.fcm-shape", LinkWire.pushTokenOk("dGVzdC10b2tlbg:APA91b" + "x".repeat(140)))
        T.check("push-token.refused-shapes", listOf("", "short:token", "a".repeat(19), "a".repeat(4097), "x".repeat(30) + "/", "x".repeat(30) + " ", "x".repeat(30) + "+", "x".repeat(30) + "\n")
            .none { LinkWire.pushTokenOk(it) })
        T.check("push-token.bounds", LinkWire.pushTokenOk("a".repeat(20)) && LinkWire.pushTokenOk("A-_.:9".repeat(682) + "abcd"))
        T.check("upload.size", LinkJson.utf8Len(body) <= LinkWire.UPLOAD_MAX_BYTES)
        T.eq("upload.server-validate", serverValidate(o), null)
        T.eq("upload.sections", doc["sections"], listOf("ALARMS", "DAYS_OFF"))
        T.eq("upload.server-validate.all-sections-doc", LinkWire.encodeUpload(docAll, 7, "America/Los_Angeles", emptyMap(), emptyList(), emptyList()) { "" }
            .body?.let { LinkJson.parseObject(it, 1 shl 20) }?.let { serverValidate(it) }, null)
        val docNoSections = docSync.replace("\"sections\":[\"ALARMS\",\"DAYS_OFF\"],", "")
        T.eq("upload.sections-derived", LinkWire.filterDoc(docNoSections).first?.get("sections"), listOf("ALARMS", "DAYS_OFF"))
        // big store: changes are trimmed before the doc is (480 agent alarms with 40-char labels ≈ 220 KB of doc; the v1.3
        // server takes at most 500 alarms, so the doc alone no longer reaches 256 KB with alarms like these)
        var big = d
        for (i in 0 until 480) big = big.withAlarm(F.alarm(2000L + i, i % 24, i % 60, days = Days.WEEKDAYS, by = "agent:aide").copy(label = "L".repeat(40)))
        val docBig = Backup.encode(Backup.fromStore(big, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val docBigLen = LinkJson.utf8Len(LinkWire.filterDoc(docBig).first?.let { LinkJson.write(it) } ?: "")
        T.check("upload.big.doc-size", docBigLen in 200 * 1024..250 * 1024) { "$docBigLen" }
        val bigChanges = (1..50).fold(ChangeLog()) { l, i ->
            com.lulabs.wakelu.backup.Changes.append(l, com.lulabs.wakelu.backup.Change(seq = 0, at = F.NOW + i, by = "agent:aide", action = ChangeAction.EDIT,
                alarmUuid = F.U2, before = big.alarm(2), after = big.alarm(2), requestId = "aide:r$i", status = com.lulabs.wakelu.backup.ApplyStatus.APPLIED, note = ""))
        }.entries
        val ub = LinkWire.encodeUpload(docBig, 8, "America/Los_Angeles", emptyMap(), bigChanges, emptyList()) { "" }
        T.check("upload.big.trimmed", ub.body != null && ub.changesSent < 50 && LinkJson.utf8Len(ub.body!!) <= LinkWire.UPLOAD_MAX_BYTES) { "doc=$docBigLen sent=${ub.changesSent} err=${ub.error}" }
        // (v1.3: a doc over 256 KB on its own now sheds alarms instead of failing "too-big" forever — MirrorCases.big)
        T.eq("upload.bad-doc", LinkWire.encodeUpload("{\"format\":\"other\"}", 1, "UTC", emptyMap(), emptyList(), emptyList()) { "" }.error, "doc:format")
    }

    private fun json() {
        T.group = "json"
        T.check("json.depth", LinkJson.parse("[".repeat(40) + "]".repeat(40)) is LinkJson.Parsed.Err)
        T.check("json.trailing", LinkJson.parse("{} x") is LinkJson.Parsed.Err)
        T.check("json.too-big", LinkJson.parse("\"" + "a".repeat(2000) + "\"", 1000) is LinkJson.Parsed.Err)
        T.eq("json.numbers", (LinkJson.parse("[1,-2,3.5,1e3]") as LinkJson.Parsed.Ok).value, listOf(1L, -2L, 3.5, 1000.0))
        T.eq("json.escape-roundtrip", LinkJson.parseObject(LinkJson.write(mapOf("k" to "a\"b\\c\n\u0001é😀"))), mapOf("k" to "a\"b\\c\n\u0001é😀"))
        T.check("json.lone-surrogate", LinkJson.parse("\"\\ud800\"") is LinkJson.Parsed.Err || LinkJson.parse("\"\\ud800\"") is LinkJson.Parsed.Ok)
        T.eq("json.utf8Len", LinkJson.utf8Len("aé😀"), 1 + 2 + 4)
        // fuzz: never throws on garbage
        val rnd = java.util.Random(7)
        val alphabet = "{}[]\",:0123456789-+.eEtrufalsn \\u".toCharArray()
        var threw = 0
        for (i in 0 until 20000) {
            val s = String(CharArray(rnd.nextInt(40)) { alphabet[rnd.nextInt(alphabet.size)] })
            try { LinkJson.parse(s); LinkWire.decodeCommands(s, F.NOW, F.TODAY) } catch (t: Throwable) { threw++ }
        }
        T.check("json.fuzz.no-throw(20000)", threw == 0) { "threw $threw" }
        // mutate a valid command batch byte by byte
        val base = F.body(F.cmd(F.cid(1), "aide", "full", linkedMapOf("type" to "edit", "uuid" to F.U1, "patch" to linkedMapOf("hour" to 6L, "label" to "x"))))
        var threw2 = 0
        for (i in 0 until 20000) {
            val b = StringBuilder(base)
            repeat(1 + rnd.nextInt(3)) { val p = rnd.nextInt(b.length); b.setCharAt(p, alphabet[rnd.nextInt(alphabet.size)]) }
            try { LinkWire.decodeCommands(b.toString(), F.NOW, F.TODAY) } catch (t: Throwable) { threw2++ }
        }
        T.check("json.mutate.no-throw(20000)", threw2 == 0) { "threw $threw2" }
    }

    @Suppress("unused") private fun unused(a: Alarm) = a
}
