package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ChangeAction

/*
 * Wakelu Link 0.3 — LinkState <-> JSON (Link's own file, credential-encrypted storage). PURE, never throws: a broken
 * or unknown file decodes to the default (Link OFF), so a corrupted file can never turn Link on by itself.
 */
object LinkStateJson {
    const val FORMAT = "wakelu.link"
    const val VERSION = 1

    fun encode(s: LinkState): String = LinkJson.write(linkedMapOf(
        "format" to FORMAT, "version" to VERSION,
        "enabled" to s.enabled, "deviceId" to s.deviceId, "status" to s.status.name,
        "lastSyncAt" to s.lastSyncAt, "lastContactAt" to s.lastContactAt, "lastError" to s.lastError, "failures" to s.failures,
        "push" to s.push.name, "pushToken" to s.pushToken, "pushTokenSent" to s.pushTokenSent, "deviceSeq" to s.deviceSeq,
        "pending" to s.pending.map { p -> linkedMapOf(
            "commandId" to p.commandId, "requestId" to p.requestId, "agent" to p.agent, "level" to p.level.wire,
            "action" to p.action.name, "alarmUuid" to p.alarmUuid, "at" to p.at, "expiresAt" to p.expiresAt,
            "changeJson" to p.changeJson, "reason" to p.reason, "toHour" to p.toHour, "toMinute" to p.toMinute,
            "silences" to p.silences, "ringAt" to p.ringAt,
            "lines" to p.lines.map { l -> linkedMapOf("field" to l.field, "before" to l.before, "after" to l.after) },
            "owner" to p.owner, "labelBy" to p.labelBy, "labelAt" to p.labelAt, "code" to p.code) },
        "ledger" to s.ledger.map { e -> linkedMapOf("commandId" to e.commandId, "requestId" to e.requestId, "status" to e.status,
            "reason" to e.reason, "at" to e.at) },
        "unsentAcks" to s.unsentAcks.map { a -> linkedMapOf("commandId" to a.commandId, "status" to a.status, "reason" to a.reason,
            "alarmUuid" to a.alarmUuid, "after" to a.after) },
        "undone" to s.undone,
        "registered" to s.registered,
        "agents" to s.agents.map { a -> linkedMapOf("name" to a.name, "level" to a.level.wire, "revoked" to a.revoked, "confirmedAt" to a.confirmedAt) },
        // v1.4
        "serverPush" to s.serverPush, "tokenFailures" to s.tokenFailures, "tokenAttemptAt" to s.tokenAttemptAt,
        "tokenRefreshes" to s.tokenRefreshes, "notified" to s.notified,
        // v1.5.1 (L7)
        "reassert" to s.reassert, "takeoverAt" to s.takeoverAt, "approvalCodeNext" to s.approvalCodeNext,
        // 1.0 FXC (SHOULD-R1)
        "lastPingAt" to s.lastPingAt, "pushMissedAt" to s.pushMissedAt,
    ))

    private fun str(m: Map<*, *>, k: String) = m[k] as? String ?: ""
    private fun long(m: Map<*, *>, k: String) = m[k] as? Long ?: 0L
    /** -1 when absent (older state files) or out of range. */
    private fun int(m: Map<*, *>, k: String) = (m[k] as? Long)?.takeIf { it in -1L..10_000L }?.toInt() ?: -1
    /** v1.5.1 (R2-8): an approval code / the code counter; 0 when absent (older files) or not a positive int. */
    private fun code(m: Map<*, *>, k: String) = (m[k] as? Long)?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt() ?: 0

    fun decode(text: String?): LinkState {
        if (text == null) return LinkState()
        val o = LinkJson.parseObject(text, 1 shl 20) ?: return LinkState()
        if (o["format"] != FORMAT || o["version"] != VERSION.toLong()) return LinkState()
        return try {
            LinkState(
                enabled = o["enabled"] == true,
                deviceId = str(o, "deviceId"),
                status = ServerStatus.values().firstOrNull { it.name == o["status"] } ?: ServerStatus.OFF,
                lastSyncAt = long(o, "lastSyncAt"),
                lastContactAt = long(o, "lastContactAt"),
                lastError = str(o, "lastError"),
                failures = long(o, "failures").toInt().coerceIn(0, 1000),
                push = PushMode.values().firstOrNull { it.name == o["push"] } ?: PushMode.UNKNOWN,
                pushToken = str(o, "pushToken"),
                pushTokenSent = o["pushTokenSent"] == true,
                deviceSeq = long(o, "deviceSeq"),
                pending = (o["pending"] as? List<*>).orEmpty().mapNotNull { x ->
                    val m = x as? Map<*, *> ?: return@mapNotNull null
                    PendingApproval(str(m, "commandId"), str(m, "requestId"), str(m, "agent"),
                        AgentLevel.of(m["level"]) ?: return@mapNotNull null,
                        ChangeAction.values().firstOrNull { it.name == m["action"] } ?: return@mapNotNull null,
                        str(m, "alarmUuid"), long(m, "at"), long(m, "expiresAt"), str(m, "changeJson"), str(m, "reason"),
                        int(m, "toHour"), int(m, "toMinute"), int(m, "silences"),
                        (m["ringAt"] as? Long)?.takeIf { it > 0 } ?: -1,
                        lines = (m["lines"] as? List<*>).orEmpty().mapNotNull { y ->
                            val l = y as? Map<*, *> ?: return@mapNotNull null
                            val f = l["field"] as? String ?: return@mapNotNull null
                            ApprovalLine(f, str(l, "before"), l["after"] as? String)
                        }.take(LinkCopy.LINES_MAX),
                        owner = str(m, "owner"), labelBy = str(m, "labelBy"), labelAt = long(m, "labelAt"),
                        code = code(m, "code"))
                }.filter { LinkWire.isCommandId(it.commandId) && LinkWire.isAgentName(it.agent) }.take(LinkState.PENDING_LOAD_MAX),
                ledger = (o["ledger"] as? List<*>).orEmpty().mapNotNull { x ->
                    val m = x as? Map<*, *> ?: return@mapNotNull null
                    LedgerEntry(str(m, "commandId"), str(m, "requestId"), str(m, "status"), str(m, "reason"), long(m, "at"))
                }.takeLast(LinkState.LEDGER_MAX),
                unsentAcks = (o["unsentAcks"] as? List<*>).orEmpty().mapNotNull { x ->
                    val m = x as? Map<*, *> ?: return@mapNotNull null
                    @Suppress("UNCHECKED_CAST")
                    Ack(str(m, "commandId"), str(m, "status"), str(m, "reason"), str(m, "alarmUuid"), m["after"] as? Map<String, Any?>)
                }.filter { LinkWire.isCommandId(it.commandId) }.takeLast(LinkState.UNSENT_MAX),
                undone = (o["undone"] as? List<*>).orEmpty().mapNotNull { it as? Long }.takeLast(LinkState.UNDONE_MAX),
                registered = o["registered"] == true,
                // a missing / broken entry is simply absent: that agent is then unconfirmed (capped at edit_own), never
                // raised; a locally removed agent whose entry was lost is still refused by the server's own revocation
                agents = (o["agents"] as? List<*>).orEmpty().mapNotNull { x ->
                    val m = x as? Map<*, *> ?: return@mapNotNull null
                    val n = str(m, "name").takeIf { LinkWire.isAgentName(it) } ?: return@mapNotNull null
                    LocalAgent(n, AgentLevel.of(m["level"]) ?: return@mapNotNull null, m["revoked"] == true, long(m, "confirmedAt"))
                }.distinctBy { it.name }.takeLast(LinkState.AGENTS_MAX),
                // v1.4 (older files: absent -> defaults)
                serverPush = PushPolicy.decode(o["serverPush"]) ?: "",
                tokenFailures = long(o, "tokenFailures").coerceIn(0, 1000).toInt(),
                tokenAttemptAt = long(o, "tokenAttemptAt").coerceAtLeast(0),
                tokenRefreshes = long(o, "tokenRefreshes").coerceIn(0, 1000).toInt(),
                notified = (o["notified"] as? List<*>).orEmpty().mapNotNull { (it as? Long)?.takeIf { s -> s > 0 } }.takeLast(LinkState.NOTIFIED_MAX),
                // v1.5.1 (L7; older files: absent -> defaults)
                reassert = (o["reassert"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.takeIf { n -> LinkWire.isAgentName(n) } }
                    .distinct().take(LinkState.AGENTS_MAX),
                takeoverAt = long(o, "takeoverAt").coerceAtLeast(0),
                approvalCodeNext = code(o, "approvalCodeNext"),
                // 1.0 FXC (older files: absent -> 0)
                lastPingAt = long(o, "lastPingAt").coerceAtLeast(0),
                pushMissedAt = long(o, "pushMissedAt").coerceAtLeast(0),
            )
        } catch (t: Throwable) {
            LinkState()
        }
    }

    /** device.json: {deviceId, deviceKey} — the phone's app-level device key, its own file. v1.3 (M2): kept while Link is
     *  off (resume); deleted only on 409 replaced or when the server refuses it at register. */
    fun encodeDevice(id: String, key: String): String = LinkJson.write(linkedMapOf("deviceId" to id, "deviceKey" to key))

    fun decodeDevice(text: String?): LinkWire.Registered? = text?.let { LinkWire.decodeRegister(it) }
}
