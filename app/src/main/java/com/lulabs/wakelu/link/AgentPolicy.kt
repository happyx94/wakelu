package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.engine.Alarm

/*
 * Wakelu Link 0.3 — access LEVELS (PROTOCOL v1.2 §5 (a)), checked on the phone against the CURRENT alarm store before
 * anything else. PURE KOTLIN, JVM-tested row by row.
 *
 *   view       every write                                                    -> FORBIDDEN forbidden:level
 *   edit_own   add                                                            -> PASS
 *              any change to an alarm whose createdBy == "agent:<self>"       -> PASS
 *              any change to any other alarm; days_off_add / days_off_remove  -> FORBIDDEN forbidden:level
 *   full       any write                                                      -> PASS
 *   any level  add while the agent already holds QUOTA (10) live alarms it made -> FORBIDDEN forbidden:quota (v1.3 N2)
 *   (a uuid the store does not have -> PASS: External.apply answers "unknown-alarm" / "bad:uuid", like the server's
 *    pre-check, which also says unknown-alarm before it looks at the level)
 *
 * PASS is NOT "allowed": the caller then runs External.apply(by = "agent:<name>", approved = false), and the 0.2 data
 * layer's own guard rail (§5 (b): an alarm this agent did not create — the user's OR another agent's — cannot be deleted,
 * switched off, skipped, paused or edited so it rings less, and no day off may silence one, without the owner's tap)
 * decides APPLIED / NEEDS_APPROVAL / REJECTED. This object deliberately knows nothing about that rule, so it can never
 * re-implement it differently or weaken it.
 */
object AgentPolicy {
    sealed class Decision {
        /** The level allows it: hand it to External.apply (approved = false). */
        object Pass : Decision() { override fun toString() = "Pass" }
        data class Forbidden(val reason: String) : Decision()
    }

    const val R_LEVEL = "forbidden:level"
    /** v1.3 (S1/S2): the owner removed this agent on the phone. */
    const val R_REVOKED = "forbidden:revoked"
    /** v1.3 (N2): an agent may hold at most [QUOTA] live alarms it created; the next add is refused. */
    const val R_QUOTA = "forbidden:quota"
    const val QUOTA = 10

    /** External.apply's reasons that the Link UI explains (ExternalRun / ExternalDaysOff). */
    const val R_UNKNOWN = "unknown-alarm"
    const val R_GUARD = "guard:user-alarm"
    const val R_NOT_OWN = "guard:not-own"
    const val R_DAYS_OFF = "guard:days-off"

    /** [alarms] = the current store's alarms (Test alarms are invisible to agents, as in StoreData.alarmByUuid). */
    fun decide(change: ExternalChange, agent: String, level: AgentLevel, alarms: List<Alarm>): Decision {
        if (level == AgentLevel.VIEW) return Decision.Forbidden(R_LEVEL)
        if (change is ExternalChange.Add && ownedBy(agent, alarms) >= QUOTA) return Decision.Forbidden(R_QUOTA)
        if (level == AgentLevel.FULL) return Decision.Pass
        // edit_own
        return when (change) {
            is ExternalChange.Add -> Decision.Pass
            is ExternalChange.DaysOffAdd, is ExternalChange.DaysOffRemove -> Decision.Forbidden(R_LEVEL)
            else -> {
                val uuid = LinkWire.uuidOf(change)
                val a = alarms.firstOrNull { !it.isTest && it.uuid.equals(uuid, ignoreCase = true) } ?: return Decision.Pass
                if (a.createdBy == "agent:$agent") Decision.Pass else Decision.Forbidden(R_LEVEL)
            }
        }
    }

    /** Live (non-Test) alarms in the store this agent created (deleted ones are gone from the store). */
    fun ownedBy(agent: String, alarms: List<Alarm>): Int = alarms.count { !it.isTest && it.createdBy == "agent:$agent" }

    /** What the owner's Connected agents screen says an agent may do. */
    fun canWrite(level: AgentLevel): Boolean = level != AgentLevel.VIEW
}
