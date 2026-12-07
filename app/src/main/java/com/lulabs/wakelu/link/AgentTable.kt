package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — the phone's own agent table (PROTOCOL v1.3, S1/S2). PURE KOTLIN, JVM-tested.
 *
 * The server decides who may talk to Wakelu and at which level, but a server-side mistake (or a compromised server
 * account) must not be able to raise an agent above what the owner set on this phone. So the phone keeps
 * {name, level, revoked, confirmedAt} per agent and every command runs at:
 *
 *   locally revoked                -> nothing ("forbidden:revoked"; its open approvals are dropped)
 *   not confirmed on this phone    -> min(server level, edit_own)
 *   confirmed                      -> min(server level, phone level)          (view < edit_own < full)
 *
 * Confirmed = the owner copied the agent's setup key on this phone (level = the server's level at that moment), or
 * set its level / removed it here. Nothing the server sends confirms an agent or raises a phone level.
 */
object AgentTable {
    /** The stricter of two levels (VIEW < EDIT_OWN < FULL). */
    fun stricter(a: AgentLevel, b: AgentLevel): AgentLevel = if (a.ordinal <= b.ordinal) a else b

    fun find(agents: List<LocalAgent>, name: String): LocalAgent? = agents.firstOrNull { it.name == name }

    fun confirmed(agents: List<LocalAgent>, name: String): Boolean = find(agents, name)?.let { it.confirmedAt > 0 } == true

    fun revoked(agents: List<LocalAgent>, name: String): Boolean = find(agents, name)?.revoked == true

    /** The level a command from [name] runs at; null = locally revoked (refuse everything). */
    fun effective(agents: List<LocalAgent>, name: String, server: AgentLevel): AgentLevel? {
        val e = find(agents, name)
        if (e != null && e.revoked) return null
        if (e == null || e.confirmedAt <= 0) return stricter(server, AgentLevel.EDIT_OWN)
        return stricter(server, e.level)
    }

    /** Writes [a] (moved to the end) and keeps at most AGENTS_MAX rows. v1.5.1 (security R2-10): over the cap the OLDEST
     *  NOT-removed rows go first — forgetting one only drops that agent to the unconfirmed cap (Edit own at most), while
     *  forgetting a removal would let the server's level apply again — so a removed row is evicted only once no
     *  not-removed row is left. */
    fun upsert(agents: List<LocalAgent>, a: LocalAgent): List<LocalAgent> {
        val all = agents.filter { it.name != a.name } + a
        var over = all.size - LinkState.AGENTS_MAX
        if (over <= 0) return all
        val drop = HashSet<Int>()
        for (pass in 0..1) for (i in all.indices) {
            if (over == 0) break
            if (i !in drop && (pass == 1 || !all[i].revoked)) { drop += i; over-- }
        }
        return all.filterIndexed { i, _ -> i !in drop }
    }

    /** "Copy setup key" succeeded on this phone: confirmed at the server's level of that moment. A (re-)issued setup
     *  key is a new enrolment, so it also clears an earlier local removal. */
    fun confirmOnSetupKey(agents: List<LocalAgent>, name: String, serverLevel: AgentLevel, now: Long): List<LocalAgent> =
        upsert(agents, LocalAgent(name, serverLevel, revoked = false, confirmedAt = now))

    /** The owner picked [level] in "Change access" on this phone (confirms the agent; a local removal stays). */
    fun setLevel(agents: List<LocalAgent>, name: String, level: AgentLevel, now: Long): List<LocalAgent> =
        upsert(agents, LocalAgent(name, level, revoked = find(agents, name)?.revoked == true, confirmedAt = now))

    /** The owner tapped "Remove access" on this phone. */
    fun revoke(agents: List<LocalAgent>, name: String, now: Long): List<LocalAgent> =
        upsert(agents, LocalAgent(name, find(agents, name)?.level ?: AgentLevel.VIEW, revoked = true, confirmedAt = now))

    /** What the Connected agents row shows. [level] = the effective level (null when removed). */
    data class Row(val name: String, val level: AgentLevel?, val confirmed: Boolean, val removed: Boolean)

    fun row(info: LinkWire.AgentInfo, agents: List<LocalAgent>): Row {
        val removed = info.revoked || revoked(agents, info.name)
        val lvl = if (removed) null else effective(agents, info.name, info.level)
        return Row(info.name, lvl, confirmed(agents, info.name), removed)
    }

    /** v1.5 (emulator QA F5): the level the Change access dialog pre-checks = the level commands from [info] run at on
     *  this phone now ([effective]: the confirmed level, or the unconfirmed cap); the server's level for a removed agent. */
    fun dialogLevel(info: LinkWire.AgentInfo, agents: List<LocalAgent>): AgentLevel = askedLevel(info, agents) ?: row(info, agents).level ?: info.level

    /** v1.5.1 (L7 fix 3, docs D2): for an agent NOT confirmed on this phone (and not removed) the level the server lists for
     *  it — what the agent asked for. Change access pre-selects it and says "Asked for: <level>. Pick a level to confirm
     *  it."; any tap confirms the tapped level ([pickChanges]). null = confirmed here, or removed: the dialog pre-selects
     *  the level it runs at ([row]). */
    fun askedLevel(info: LinkWire.AgentInfo, agents: List<LocalAgent>): AgentLevel? {
        val r = row(info, agents)
        return if (r.removed || r.confirmed) null else info.level
    }

    /** v1.5 (F5): whether tapping [picked] in Change access does anything (POST level, then [setLevel] — which confirms).
     *  A no-op only for a confirmed agent whose server level AND phone level both already are [picked] (so it runs at
     *  [picked]); for an agent not confirmed on this phone ANY tap, also the server's current level, confirms it at that
     *  level, and a tap that lines the server and the phone up (e.g. phone Edit own, server Full, tap Edit own) is sent. */
    fun pickChanges(info: LinkWire.AgentInfo, agents: List<LocalAgent>, picked: AgentLevel): Boolean {
        val local = find(agents, info.name)
        val confirmedHere = local != null && local.confirmedAt > 0 && !local.revoked && !info.revoked
        return !(confirmedHere && info.level == picked && local!!.level == picked)
    }
}
