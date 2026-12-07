package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — PROTOCOL v1.5 phone side (emulator QA Q1 fixes, lane L6). PURE KOTLIN, JVM-tested (group "l6").
 *   LinkStatusView  what the Link screen's top card shows: the status line's resource name and whether the push line and
 *                   the Connected agents section appear (F11: a refused register leaves Link OFF with its reason)
 *   Registration    the state after POST /v1/phone/register answered 200 (F12: new credentials -> a new device: seq 0,
 *                   push token again, full first upload)
 *   LocalUpload     an owner / system change reaches the mirror ~1.5 s later from this process, the 7302 job is only the
 *                   backstop (F4)
 */
object LinkStatusView {
    /** [key] = the status line's string resource; [showPush] = the "Instant: …" / "No instant updates…" line;
     *  [showAgents] = the Connected agents section (both only while Link is on). */
    data class View(val key: String, val showPush: Boolean, val showAgents: Boolean)

    fun of(st: LinkState): View {
        if (!st.enabled) {
            val k = when (st.status) {
                ServerStatus.REPLACED -> "link_status_replaced"
                // v1.5 (F11 + UX U1-3): Link turned itself off because the register was refused for good
                // (LinkState.REFUSED_OFF); the texts that say "tries again" have an off twin
                ServerStatus.DEVICE_EXISTS -> "link_status_device_exists"
                // FX2 (UX R4-8): says Link is off, like the other off twins (on: link_status_access, "check for an update")
                ServerStatus.ACCESS_REFUSED -> "link_status_access_off"
                ServerStatus.AUTH_FAILED -> "link_status_auth_off"
                ServerStatus.ERROR -> "link_status_error_off"
                else -> "link_status_off"
            }
            return View(k, showPush = false, showAgents = false)
        }
        val k = when (st.status) {
            ServerStatus.OFF, ServerStatus.CONNECTING -> "link_status_connecting"
            ServerStatus.CONNECTED -> if (StatusExtras.of(st).pushOff) "link_status_connected_push_off" else "link_status_connected"
            ServerStatus.OFFLINE -> "link_status_offline"
            ServerStatus.ACCESS_REFUSED -> "link_status_access"
            ServerStatus.AUTH_FAILED -> "link_status_auth"
            ServerStatus.REPLACED -> "link_status_replaced"
            ServerStatus.NO_CREDENTIALS -> "link_status_unavailable"
            ServerStatus.RATE_LIMITED -> "link_status_rate"
            ServerStatus.ERROR -> "link_status_error"
            ServerStatus.DEVICE_EXISTS -> "link_status_device_exists"
        }
        return View(k, showPush = true, showAgents = true)
    }

    /** Every resource name [of] can return (the string-parity test checks each exists in EN and zh-TW). */
    val KEYS = listOf("link_status_replaced", "link_status_device_exists", "link_status_auth_off", "link_status_error_off", "link_status_off", "link_status_connecting", "link_status_connected_push_off", "link_status_connected",
        "link_status_offline", "link_status_access", "link_status_auth", "link_status_unavailable", "link_status_rate", "link_status_error",
        "link_status_access_off")
}

object Registration {
    /** [fresh] = this answer made a new device for the server (the old mirror, if any, was retired). */
    data class After(val state: LinkState, val fresh: Boolean)

    /**
     * v1.3 (M2) + v1.5 (F12): [r] = what POST /v1/phone/register gave back for [kept] (the device key we sent; null =
     * keyless). The server resumes a live device (same id + key) and treats a key it no longer holds live (replaced,
     * released, unknown) as keyless, so a kept key can come back with a NEW id + key: the caller stores [r] first
     * (device.json is one AtomicFile, id + key together), then commits this state. Fresh — new credentials, or our state
     * names another device id (a process death between those two writes) — restarts deviceSeq at 0 and sends the push
     * token again; every PUT /v1/phone/state carries the whole state, so the next upload is the new device's full first
     * mirror. A resume keeps deviceSeq.
     */
    fun after(st: LinkState, kept: LinkWire.Registered?, r: LinkWire.Registered): After {
        val fresh = r != kept || st.deviceId != r.deviceId
        // v1.5.1 (L7 fix 2): a fresh device starts with an empty server-side agent table, so every agent this phone has
        // confirmed or removed is re-sent (Reassert) before Link reports connected. A resume keeps whatever is still left.
        // (Fresh also covers a process death between saving NEW credentials and this commit: that re-assert never ran.)
        val reassert = if (fresh) Reassert.names(st.agents) else st.reassert
        return After(st.copy(deviceId = r.deviceId, registered = true, pushTokenSent = false, deviceSeq = if (fresh) 0 else st.deviceSeq,
            reassert = reassert), fresh)
    }

    /** Whether [r] must be written to device.json (new credentials; an unsaved key is retried by the caller anyway). */
    fun mustSave(kept: LinkWire.Registered?, r: LinkWire.Registered): Boolean = r != kept

    /** The register reply's `previous` value that names a takeover (server v1.5.1, R2-2(4)). */
    const val PREVIOUS_REPLACED = "replaced"

    /**
     * v1.5.1 (security R2-2(4)): whether this register is a takeover the owner must hear about — the phone held a device
     * key when the run started ([held]; it may have been wiped by a 401 at register meanwhile) and the reply is a NEW pair.
     * The precise signal is the server's `previous:"replaced"` (the key we sent belonged to a device another registration
     * retired); a reply without the field (a server before v1.5.1, or a key the server no longer knows at all) is judged
     * by the new pair alone (Registration.after's `fresh`); any OTHER `previous` value names something else and shows no
     * takeover notice. Never on a first registration (no key held) or a resume (same pair).
     */
    fun takeover(held: LinkWire.Registered?, r: LinkWire.Registered, previous: String?): Boolean =
        held != null && r != held && (previous == null || previous == PREVIOUS_REPLACED)
}

/**
 * v1.5.1 (L7 fix 1): a phone route answering "device gone" — 409 `offline` (Link was switched off, or, since server S6,
 * 72 h without contact: the server set the device offline itself, mirror deleted, push token cleared) or 401 device-key —
 * makes the SAME sync register again with the kept key (the server resumes it: same id + key) and carry on: the push
 * token is sent again and the PUT is a full first upload (every PUT carries the whole state; the server has no mirror
 * row, so no stale-seq). Once per run ([IN_RUN]); a second "gone" in the same run keeps the old path (registered =
 * false, persisted retry with backoff). Nothing is shown unless that register itself fails.
 */
object Resume {
    const val IN_RUN = 1

    /** Whether a sync on pass [pass] (0-based) answers [o] by registering again right away. */
    fun again(o: LinkHttp.Outcome, pass: Int): Boolean = LinkHttp.deviceGone(o) && pass < IN_RUN

    /** The state that makes the next register step run (key kept: a resume) and resend the push token. */
    fun mark(st: LinkState): LinkState = st.copy(registered = false, pushTokenSent = false)

    /** A settings-screen call ([LinkSync.phoneCall]) that got [o]: resume through one sync and try it once more. */
    fun uiRetry(o: LinkHttp.Outcome, enabled: Boolean, retried: Boolean): Boolean = enabled && !retried && LinkHttp.deviceGone(o)
}

/**
 * v1.5.1 (L7 fix 2): after a NON-resumed registration (new credentials) the phone re-sends its own agent table, which
 * the server's per-device table for the new device lacks: POST /v1/phone/agents/<n>/revoke for every agent removed here,
 * POST /v1/phone/agents/<n>/level {level} for every agent confirmed here, at its confirmed level. Existing routes, no new
 * wire fields; idempotent (a repeat sets the same values), best effort with the sync's normal retry. Each call is built
 * from the CURRENT table when it is sent (a change made meanwhile wins). Note: the server's level route also sets that
 * agent's server-wide level and a downgrade cancels its in-flight commands — exactly what the same tap in Change access
 * does.
 */
object Reassert {
    data class Call(val name: String, val revoke: Boolean, val level: AgentLevel) {
        val path: String get() = "/v1/phone/agents/$name/" + if (revoke) "revoke" else "level"
        val body: String get() = if (revoke) "{}" else LinkWire.encodeLevel(level)
    }

    /** The agents a new device must hear about: removed ones first, then confirmed ones (table order). */
    fun names(agents: List<LocalAgent>): List<String> {
        val removed = agents.filter { it.revoked }.map { it.name }
        val confirmed = agents.filter { !it.revoked && it.confirmedAt > 0 }.map { it.name }
        return (removed + confirmed).distinct()
    }

    /** What to send for [name] now; null = nothing any more (no longer in the table, or not confirmed). */
    fun call(agents: List<LocalAgent>, name: String): Call? {
        val a = AgentTable.find(agents, name) ?: return null
        return when {
            a.revoked -> Call(name, revoke = true, level = a.level)
            a.confirmedAt > 0 -> Call(name, revoke = false, level = a.level)
            else -> null
        }
    }

    enum class Step {
        /** Landed (200), or the server doesn't know the agent (404 unknown-agent: nothing to assert). */
        DONE,
        /** Refused for good (any other 4xx but 409): dropped with a log line, the rest continue. */
        DROP,
        /** Device gone (409 offline / 401 device-key): register again (Resume). */
        GONE,
        /** Anything else (network, 5xx, 429, Access refused, 409 replaced, 403 principal): the sync's normal failure
         *  handling; the remaining names stay and the next run sends them. */
        STOP,
    }

    fun classify(o: LinkHttp.Outcome): Step = when {
        o is LinkHttp.Outcome.Ok -> Step.DONE
        LinkHttp.deviceGone(o) -> Step.GONE
        o is LinkHttp.Outcome.Client && o.code == 404 -> Step.DONE
        o is LinkHttp.Outcome.Client && o.code in 400..499 && o.code != 409 -> Step.DROP
        else -> Step.STOP
    }
}

/**
 * v1.5 (Q1 F4): RepoOps.notifyChanged — the one call every owner / system write of alarms, groups and days off ends in —
 * reaches Link.onLocalChange. Before, that only scheduled the non-expedited 7302 job (3 s minimum latency), which the
 * system ran 30–44 s later. Now, while Link is on: the 7302 job is still scheduled (the backstop if this process dies),
 * and a 1.5 s debounce timer in this process runs one sync ("local") on LinkExec. When that sync succeeds and no newer
 * change arrived meanwhile, the pending 7302 job is cancelled (its upload would repeat ours). A change made by a running
 * sync itself (an agent command applied on LinkExec) starts no timer: that sync uploads at its end. Nothing at all while
 * Link is off (no timer, no job, no network). Thread-safe; this class only decides, Link.kt does the scheduling.
 */
class LocalUpload(private val debounceMs: Long = DEBOUNCE_MS) {
    companion object { const val DEBOUNCE_MS = 1_500L }

    private var gen = 0L

    /** A local change. Returns the delay to (re)start the debounce timer with; null = no timer (Link off, or the change
     *  came from the running sync on LinkExec). Every change while on counts, also one with no timer. */
    @Synchronized fun onChange(enabled: Boolean, inSync: Boolean): Long? {
        if (!enabled) return null
        gen++
        return if (inSync) null else debounceMs
    }

    /** The timer fired: the change generation the sync about to run covers; null = Link went off meanwhile (no sync). */
    @Synchronized fun onFire(enabled: Boolean): Long? = if (enabled) gen else null

    /** The sync for [covered] ended: cancel the pending 7302 job only when it succeeded and nothing changed since. */
    @Synchronized fun cancelBackstop(ok: Boolean, covered: Long): Boolean = ok && covered == gen
}
