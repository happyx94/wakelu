package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.AlarmPatch
import com.lulabs.wakelu.backup.AlarmSpec
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentPolicy
import com.lulabs.wakelu.link.AgentPolicy.Decision

/* PROTOCOL v1.2 §5 (a): access LEVELS only, row by row, on the CURRENT store. The guard rail (§5 (b)) is External's
 * and is tested through SyncPlan (PlanCases) — AgentPolicy must pass everything a level allows straight through. */
object PolicyCases {
    private val PASS: Decision = Decision.Pass
    private val LEVEL: Decision = Decision.Forbidden(AgentPolicy.R_LEVEL)

    private val range = DayRange(F.TODAY.plusDays(5), F.TODAY.plusDays(6))

    /** One of every change type against [uuid]. */
    private fun every(uuid: String): List<Pair<String, ExternalChange>> = listOf(
        "edit-time" to ExternalChange.Edit(uuid, AlarmPatch(hour = 6)),
        "edit-label" to ExternalChange.Edit(uuid, AlarmPatch(label = "Work")),
        "edit-volume0" to ExternalChange.Edit(uuid, AlarmPatch(volume = 0)),
        "disable" to ExternalChange.SetEnabled(uuid, false),
        "enable" to ExternalChange.SetEnabled(uuid, true),
        "skip" to ExternalChange.SkipNext(uuid),
        "cancel-skip" to ExternalChange.CancelSkip(uuid),
        "pause" to ExternalChange.PauseUntil(uuid, F.TODAY.plusDays(3)),
        "resume" to ExternalChange.PauseUntil(uuid, null),
        "delete" to ExternalChange.Delete(uuid),
    )

    /** Compiles only while Decision has exactly these two kinds (AgentPolicy never asks for a tap itself). */
    private fun kind(d: Decision): String = when (d) {
        Decision.Pass -> "pass"
        is Decision.Forbidden -> "forbidden"
    }

    fun run() {
        T.group = "policy"
        val d = F.base()
        fun dec(c: ExternalChange, agent: String, level: AgentLevel, store: com.lulabs.wakelu.data.StoreData = d) =
            AgentPolicy.decide(c, agent, level, store.alarms)
        val full = AgentLevel.FULL; val own = AgentLevel.EDIT_OWN; val view = AgentLevel.VIEW
        val add = ExternalChange.Add(AlarmSpec(hour = 6, minute = 0))
        val doAdd = ExternalChange.DaysOffAdd(range)
        val doRem = ExternalChange.DaysOffRemove(range)

        // view: every write refused, whoever made the alarm
        for (u in listOf(F.U1, F.U2, F.U3, F.U5, F.MISSING)) for ((n, c) in every(u)) T.eq("policy.view.${u.takeLast(3)}.$n", dec(c, "aide", view), LEVEL)
        T.eq("policy.view.add", dec(add, "aide", view), LEVEL)
        T.eq("policy.view.days-off-add", dec(doAdd, "aide", view), LEVEL)
        T.eq("policy.view.days-off-remove", dec(doRem, "aide", view), LEVEL)

        // full: everything passes to External (which then guards the user's and other agents' alarms)
        for (u in listOf(F.U1, F.U2, F.U3, F.U4, F.U5)) for ((n, c) in every(u)) T.eq("policy.full.${u.takeLast(3)}.$n", dec(c, "aide", full), PASS)
        T.eq("policy.full.add", dec(add, "aide", full), PASS)
        T.eq("policy.full.days-off-add", dec(doAdd, "aide", full), PASS)
        T.eq("policy.full.days-off-remove", dec(doRem, "aide", full), PASS)

        // edit_own: add + its own alarms (U3 is claude-code's); the user's (U1, U4), another agent's (U2 = aide's) and another
        // app's (U5) are refused at the level, before External sees them; days off are refused both ways
        T.eq("policy.own.add", dec(add, "claude-code", own), PASS)
        for ((n, c) in every(F.U3)) T.eq("policy.own.mine.$n", dec(c, "claude-code", own), PASS)
        for (u in listOf(F.U1, F.U4, F.U2, F.U5)) for ((n, c) in every(u)) T.eq("policy.own.not-mine.${u.takeLast(3)}.$n", dec(c, "claude-code", own), LEVEL)
        T.eq("policy.own.days-off-add", dec(doAdd, "claude-code", own), LEVEL)
        T.eq("policy.own.days-off-remove", dec(doRem, "claude-code", own), LEVEL)
        // the owner check is exact: agent "claude" does not own agent "claude-code"'s alarm
        T.eq("policy.own.prefix-not-owner", dec(ExternalChange.Delete(F.U3), "claude", own), LEVEL)
        // uuid case does not matter (same alarm)
        T.eq("policy.own.uuid-case", dec(ExternalChange.Delete(F.U3.uppercase()), "claude-code", own), PASS)
        T.eq("policy.own.uuid-case-not-mine", dec(ExternalChange.Delete(F.U1.uppercase()), "claude-code", own), LEVEL)
        // unknown alarm / the Test alarm (invisible to agents): passed on so External answers "unknown-alarm"
        T.eq("policy.own.unknown", dec(ExternalChange.Delete(F.MISSING), "claude-code", own), PASS)
        T.eq("policy.own.test-alarm", dec(ExternalChange.Delete(F.U6), "claude-code", own), PASS)
        // ownership is read from the store passed in, never cached
        val reMade = d.withAlarm(d.alarm(3)!!.copy(createdBy = "user"))
        T.eq("policy.own.current-store", dec(ExternalChange.Delete(F.U3), "claude-code", own, reMade), LEVEL)

        T.eq("policy.kinds", listOf(kind(PASS), kind(LEVEL)), listOf("pass", "forbidden"))
        T.check("policy.canWrite", !AgentPolicy.canWrite(view) && AgentPolicy.canWrite(own) && AgentPolicy.canWrite(full))
        T.check("policy.reasons-match-external", AgentPolicy.R_GUARD == "guard:user-alarm" && AgentPolicy.R_NOT_OWN == "guard:not-own" &&
            AgentPolicy.R_DAYS_OFF == "guard:days-off" && AgentPolicy.R_UNKNOWN == "unknown-alarm")
    }
}
