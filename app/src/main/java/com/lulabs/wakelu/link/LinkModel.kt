package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ExternalChange

/*
 * Wakelu Link 0.3 — the phone side's data model. PURE KOTLIN (JVM-tested). Wire format: PROTOCOL.md.
 * Everything here is persisted in Link's own state file in CREDENTIAL-ENCRYPTED app storage (never device-protected:
 * nothing of Link runs before the first unlock, and the alarm ring path never touches it).
 */

/** Per-agent access level, set on the server (PROTOCOL §2). */
enum class AgentLevel(val wire: String) {
    VIEW("view"),
    EDIT_OWN("edit_own"),
    FULL("full");

    companion object {
        fun of(s: Any?): AgentLevel? = values().firstOrNull { it.wire == s }
    }
}

/** A validated command from the server mailbox (PROTOCOL §4). [agent] = the name without "agent:". */
data class LinkCommand(
    val id: String,
    val requestId: String,
    val agent: String,
    val level: AgentLevel,
    val createdAt: Long,
    val expiresAt: Long,
    val change: ExternalChange,
) {
    val by: String get() = "agent:$agent"
}

sealed class CommandDecode {
    data class Ok(val cmd: LinkCommand) : CommandDecode()

    /**
     * Refused before any policy check (bad shape, unknown type/field, out of range, expired). [id] == null: the command
     * id itself is unusable, so it can't even be acked (the server expires it). [action]/[alarmUuid] are best-effort
     * for the activity log.
     */
    data class Bad(
        val id: String?,
        val requestId: String?,
        val agent: String?,
        val reason: String,
        val action: ChangeAction? = null,
        val alarmUuid: String = "",
    ) : CommandDecode()
}

/** An agent command waiting for the owner's Allow / Deny tap (guard rail, PROTOCOL §5). */
data class PendingApproval(
    val commandId: String,
    val requestId: String,
    val agent: String,
    val level: AgentLevel,
    val action: ChangeAction,
    val alarmUuid: String,
    /** When the phone received it. */
    val at: Long,
    /** at + 24 h: after this it is rejected "approval-expired". */
    val expiresAt: Long,
    /** The change re-encoded in wire form (LinkWire.encodeChange) so it can be re-validated on Allow. */
    val changeJson: String,
    /** Why it needs a tap — External.apply's reason ("guard:user-alarm", "guard:not-own", "guard:days-off"). */
    val reason: String,
    /** An edit that moves the ring time: the new time ("…wants to change 6:30 AM → 7:15 AM"); -1 = not a time change. */
    val toHour: Int = -1,
    val toMinute: Int = -1,
    /** days_off_add: how many alarms would not ring on those days ("(silences 2 alarms)"); -1 = not counted. */
    val silences: Int = -1,
    /** skip_next: the ring it would skip, epoch ms ("…wants to skip Mon 6:30 AM"); -1 = unknown. */
    val ringAt: Long = -1,
    /** v1.3 (M1): every changed guarded field "field: before → after" (a delete: time, days, date, label with
     *  after = null), computed from External's logged NEEDS_APPROVAL entry (LinkCopy.approvalLines). */
    val lines: List<ApprovalLine> = emptyList(),
    /** v1.3 (M1): whose alarm it is, sanitized createdBy ("user", "agent:<name>", "app", "restore", ...); "" = none
     *  (days off). */
    val owner: String = "",
    /** v1.3 (M1): the alarm's label was last changed by an outside source ("agent:<name>" / "app") at [labelAt];
     *  "" = by the owner (or never). */
    val labelBy: String = "",
    val labelAt: Long = 0,
    /** v1.5.1 (security R2-8): this request's own notification id + PendingIntent request code, from the persisted
     *  counter [LinkState.approvalCodeNext] (LinkIds.nextApprovalCode); 0 = an approval stored before L7 (its code then
     *  falls back to the old commandId hash, LinkIds.approvalCode). */
    val code: Int = 0,
) {
    val by: String get() = "agent:$agent"
}

/**
 * One line of the approval prompt (v1.3 M1): [field] = LinkCopy.F_* ("time", "days", ...), [before] / [after] in a
 * canonical text form LinkText formats (time "H:MM", days = bitmask, date ISO or "", series "style:interval:count"
 * or "", sound "" / "builtin:<id>" / "custom", numbers as decimal, booleans "true"/"false", group = the group's NAME
 * or "" — shown only on this phone, never uploaded — label = the text). [after] == null: a delete (the line shows
 * only the value it had).
 */
data class ApprovalLine(val field: String, val before: String, val after: String?)

/**
 * v1.3 (S1/S2): this phone's own record of an agent. An agent is CONFIRMED once the owner copied its setup key on this
 * phone (level = the server's level then) or set its level / removed it here. [level] = the level the owner set (or
 * confirmed) on this phone; the effective level is the stricter of this and the server's (AgentTable.effective).
 */
data class LocalAgent(val name: String, val level: AgentLevel, val revoked: Boolean = false, val confirmedAt: Long = 0)

/** The final answer the phone gave for a command (bounded; used to re-ack re-deliveries exactly). */
data class LedgerEntry(val commandId: String, val requestId: String, val status: String, val reason: String, val at: Long)

/** One ack to POST /v1/phone/commands/<id>/ack. [after] = the alarm as it is now (wire JSON), when applied. */
data class Ack(
    val commandId: String,
    val status: String,
    val reason: String = "",
    val alarmUuid: String = "",
    val after: Map<String, Any?>? = null,
) {
    companion object {
        const val APPLIED = "applied"
        const val REJECTED = "rejected"
        const val NEEDS_APPROVAL = "needs_approval"
        const val DUPLICATE = "duplicate"
    }
}

/** What the settings screen shows on its status line. */
enum class ServerStatus {
    OFF, CONNECTING, CONNECTED,
    /** No network / server unreachable / 5xx: retried by the job's backoff. */
    OFFLINE,
    /** Cloudflare Access refused the phone (any 3xx, or 401/403 whose body is not the server's JSON error — e.g. the
     *  HTML block page). Not retried in a loop: "Can't reach Wakelu Link — check for an app update". */
    ACCESS_REFUSED,
    /** The server itself refused the device key (401/403 with its JSON error, e.g. "bad-device"): re-register once. */
    AUTH_FAILED,
    /** Another phone registered (409 replaced): Link turned itself off. */
    REPLACED,
    NO_CREDENTIALS, RATE_LIMITED, ERROR,
    /** v1.3 (M2): a keyless register was refused because another phone holds Wakelu Link (409 device-exists). Never
     *  retried automatically: "Turn Link off on that phone, then try again." (link_status_device_exists) */
    DEVICE_EXISTS,
}

/** Whether instant push (FCM through Google Play services) is in use. */
enum class PushMode { UNKNOWN, AVAILABLE, UNAVAILABLE }

/**
 * Link's whole persisted state (except the device key, which lives in its own file so a wipe is one delete).
 * Rule: background code only ever changes it through LinkStore.update { it.copy(...) } on the latest value, and never
 * writes [enabled] — only LinkSwitch does — so a sync that finishes after the switch went off can't turn it back on.
 */
data class LinkState(
    val enabled: Boolean = false,
    /** 16 hex from POST /v1/phone/register; "" = not registered. */
    val deviceId: String = "",
    val status: ServerStatus = ServerStatus.OFF,
    val lastSyncAt: Long = 0,
    val lastContactAt: Long = 0,
    /** Short machine code of the last failure ("net", "http:503", "auth:revoked", ...); "" = none. */
    val lastError: String = "",
    val failures: Int = 0,
    val push: PushMode = PushMode.UNKNOWN,
    /** Current FCM registration token ("" = none) and whether the server has it. */
    val pushToken: String = "",
    val pushTokenSent: Boolean = false,
    /** Monotonic upload counter (PROTOCOL §3 deviceSeq). */
    val deviceSeq: Long = 0,
    val pending: List<PendingApproval> = emptyList(),
    val ledger: List<LedgerEntry> = emptyList(),
    /** Acks that could not be delivered yet (sent first on the next sync). */
    val unsentAcks: List<Ack> = emptyList(),
    /** Change-log seqs already undone from a notification (a second tap does nothing). */
    val undone: List<Long> = emptyList(),
    /** v1.3 (M2): the server confirmed this device (register / resume answered 200) since Link was last switched on.
     *  false -> the next sync registers first: WITH the device header when a key is kept (resume), else keyless. */
    val registered: Boolean = false,
    /** v1.3 (S1/S2): this phone's agent table (kept while Link is off). */
    val agents: List<LocalAgent> = emptyList(),
    /** v1.4 (R-S2): what the server last said it holds for our push (\"ok\" / \"none\" / \"unregistered\"; \"\" = not said). */
    val serverPush: String = "",
    /** v1.4 (R-S1/R-S2): token requests — consecutive failed fetches, when the last request started, forced refreshes
     *  since the last push ping actually arrived (PushPolicy). */
    val tokenFailures: Int = 0,
    val tokenAttemptAt: Long = 0,
    val tokenRefreshes: Int = 0,
    /** v1.4 (R-N6): change-log seqs whose Undo notification was posted (a re-delivered APPLIED command whose seq is not
     *  here gets its notification then). */
    val notified: List<Long> = emptyList(),
    /** v1.5.1 (L7 fix 2): agents whose phone-side entry (confirmed level / removal) must be re-sent to the server
     *  because a register gave this phone NEW credentials (the server's table for the new device starts empty). One
     *  name per agent, removed as each POST level / revoke lands (Reassert); [] = nothing to re-send. */
    val reassert: List<String> = emptyList(),
    /** v1.5.1 (security R2-2(4)): when a register gave NEW credentials to a phone that held a device key (another phone
     *  took over Link while it was off here); the Link screen shows the one-time notice line until the owner dismisses
     *  it. 0 = none. */
    val takeoverAt: Long = 0,
    /** v1.5.1 (security R2-8): the next approval code to hand out (LinkIds.nextApprovalCode). */
    val approvalCodeNext: Int = 0,
    /** 1.0 FXC (SHOULD-R1, PushTrust): when the last push ping arrived (phone clock; 0 = none since Link went on) and
     *  when this phone last MISSED a push (0 = never) — a miss keeps the 30 min periodic check for PushTrust
     *  .MISSED_HOLD_MS. Device facts only: never uploaded. */
    val lastPingAt: Long = 0,
    val pushMissedAt: Long = 0,
) {
    companion object {
        const val NOTIFIED_MAX = 200
        const val LEDGER_MAX = 200
        const val UNDONE_MAX = 100
        const val UNSENT_MAX = 100
        /** FX2 (M1): open approvals the phone ADMITS (SyncPlan.openApproval refuses the next one with R_BUSY). Was 50;
         *  10 keeps the Allow / Deny notifications within LinkNotifBudget's 8 + the summary. */
        const val PENDING_MAX = 10
        /** FX2: what a stored state / an upload may carry (LinkStateJson.decode, LinkWire upload; the server's mirror
         *  takes up to 50), so a state saved by an earlier build with more than [PENDING_MAX] open is never cut. */
        const val PENDING_LOAD_MAX = 50
        const val AGENTS_MAX = 64

        /**
         * v1.3 (M2): the state after Link went off. Kept: the device id (its key stays in device.json — credentials to
         * our own server, not network use), deviceSeq, the agent table, the undo list, the status line. Dropped: open
         * approvals (logged "link-off" first), the ledger, unsent acks, the push token. [keyLost] (409 replaced: the
         * slot belongs to another phone now) also forgets the device id + seq (the caller deletes device.json).
         */
        fun offState(s: LinkState, keyLost: Boolean): LinkState = LinkState(
            status = s.status, lastSyncAt = s.lastSyncAt,
            deviceId = if (keyLost) "" else s.deviceId, deviceSeq = if (keyLost) 0 else s.deviceSeq,
            agents = s.agents, undone = s.undone, notified = s.notified,   // v1.4 R-N6: an Undo once posted is never re-posted
            lastError = if (s.status in REFUSED_OFF) s.lastError else "",   // v1.5 (F11): the status line still says why
            // v1.5.1 (L7): an unfinished re-assert continues at the next connect; the takeover line stays until dismissed;
            // approval codes never restart (a stale notification id is never reused)
            reassert = if (keyLost) emptyList() else s.reassert, takeoverAt = s.takeoverAt, approvalCodeNext = s.approvalCodeNext,
            // 1.0 FXC: a missed push is a fact about this phone, kept across off / on; the ping time starts over
            pushMissedAt = s.pushMissedAt,
        )

        /** v1.5 (Q1 F11): the statuses a refused register leaves behind once Link turned itself off (LinkSwitch
         *  .registerRefused); the status line keeps showing them while Link is off (LinkStatusView). */
        val REFUSED_OFF = setOf(ServerStatus.DEVICE_EXISTS, ServerStatus.ACCESS_REFUSED, ServerStatus.AUTH_FAILED, ServerStatus.ERROR)
    }
}
