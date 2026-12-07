package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series

/* The guard-rail matrix (incl. approved = true). */
object GuardCases {
    private val D3 = F.TODAY.plusDays(3)
    private fun st(r: ApplyResult) = r.status.name + (if (r.reason.isEmpty()) "" else ":" + r.reason)

    fun run() {
        val wk = F.base().let { b -> b.withAlarm(b.alarm(1)!!.copy(wakeCheckMin = 5)).let { it.withAlarm(it.alarm(2)!!.copy(wakeCheckMin = 5)) } }
        // risky: (name, change for uuid, store)
        val risky: List<Triple<String, (String) -> ExternalChange, StoreData>> = listOf(
            Triple("off", { u: String -> ExternalChange.SetEnabled(u, false) }, F.base()),
            Triple("delete", { u: String -> ExternalChange.Delete(u) }, F.base()),
            Triple("pause", { u: String -> ExternalChange.PauseUntil(u, D3) }, F.base()),
            Triple("skip", { u: String -> ExternalChange.SkipNext(u) }, F.base()),
            Triple("hour", { u: String -> ExternalChange.Edit(u, AlarmPatch(hour = 11)) }, F.base()),
            Triple("minute", { u: String -> ExternalChange.Edit(u, AlarmPatch(minute = 5)) }, F.base()),
            Triple("days", { u: String -> ExternalChange.Edit(u, AlarmPatch(days = Days.MON)) }, F.base()),
            Triple("series", { u: String -> ExternalChange.Edit(u, AlarmPatch(series = Opt(Series(5, 3)))) }, F.base()),
            Triple("skipdaysoff", { u: String -> ExternalChange.Edit(u, AlarmPatch(skipDaysOff = u != F.U1)) }, F.base()),
            Triple("volume-down", { u: String -> ExternalChange.Edit(u, AlarmPatch(volume = 10)) }, F.base()),
            Triple("vibrate-off", { u: String -> ExternalChange.Edit(u, AlarmPatch(vibrate = false)) }, F.base()),
            Triple("gradual-up", { u: String -> ExternalChange.Edit(u, AlarmPatch(gradualSec = 60)) }, F.base()),
            Triple("group-off", { u: String -> ExternalChange.Edit(u, AlarmPatch(groupUuid = F.G2)) }, F.base()),
            Triple("wake-off", { u: String -> ExternalChange.Edit(u, AlarmPatch(wakeCheckMin = 0)) }, wk),
            Triple("wake-longer", { u: String -> ExternalChange.Edit(u, AlarmPatch(wakeCheckMin = 10)) }, wk),
            Triple("label-and-hour", { u: String -> ExternalChange.Edit(u, AlarmPatch(label = "x", hour = 12)) }, F.base()),
            // R5a S2 / S3 (lane D2): snooze longer / off / fewer, any sound change, any group change.
            Triple("sound", { u: String -> ExternalChange.Edit(u, AlarmPatch(sound = "builtin:pulse")) }, F.base()),
            Triple("snooze-longer", { u: String -> ExternalChange.Edit(u, AlarmPatch(snoozeMin = 10)) }, F.base()),
            Triple("snooze-off", { u: String -> ExternalChange.Edit(u, AlarmPatch(snoozeMin = 0)) }, F.base()),
            Triple("snooze-fewer", { u: String -> ExternalChange.Edit(u, AlarmPatch(snoozeMax = 1)) }, F.base()),
            Triple("group-on", { u: String -> ExternalChange.Edit(u, AlarmPatch(groupUuid = F.G1)) }, F.base()),
        )
        for ((n, mk, d) in risky) {
            T.eq("guard.risky.$n.beta-on-user", st(Exec.ap(mk(F.U1), "agent:beta", d = d)), "NEEDS_APPROVAL:guard:user-alarm")
            T.eq("guard.risky.$n.beta-on-alpha", st(Exec.ap(mk(F.U2), "agent:beta", d = d)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("guard.risky.$n.alpha-on-own", Exec.ap(mk(F.U2), "agent:alpha", d = d).status, ApplyStatus.APPLIED)
            T.eq("guard.risky.$n.user-on-user", Exec.ap(mk(F.U1), "user", d = d).status, ApplyStatus.APPLIED)
            T.eq("guard.risky.$n.user-on-agent", Exec.ap(mk(F.U2), "user", d = d).status, ApplyStatus.APPLIED)
            T.eq("guard.risky.$n.deeplink", st(Exec.ap(mk(F.U1), "deeplink", d = d)), "NEEDS_APPROVAL:guard:user-alarm")
            val ap = Exec.ap(mk(F.U1), "agent:beta", approved = true, d = d)
            T.test("guard.risky.$n.approved") { ap.status == ApplyStatus.APPLIED && ap.op != null && "guard:approved" in ap.change!!.note }
            val na = Exec.ap(mk(F.U1), "agent:beta", d = d)
            T.test("guard.risky.$n.na-logged") { na.op == null && na.change!!.status == ApplyStatus.NEEDS_APPROVAL && na.change!!.before != null && na.change!!.alarmUuid == F.U1 }
        }
        T.eq("guard.oneoff-date.beta", st(Exec.ap(ExternalChange.Edit(F.U3, AlarmPatch(date = Opt(D3))), "agent:beta")), "NEEDS_APPROVAL:guard:user-alarm")
        T.eq("guard.app-source.delete", st(Exec.ap(ExternalChange.Delete(F.U1), "app:com.example.x")), "NEEDS_APPROVAL:guard:user-alarm")
        T.test("guard.na-after-proposed") { Exec.ap(ExternalChange.SetEnabled(F.U1, false), "agent:beta").change!!.after!!.enabled == false }

        val safe: List<Triple<String, ExternalChange, StoreData>> = listOf(
            Triple("on", ExternalChange.SetEnabled(F.u(4), true), F.base()),
            Triple("on-noop", ExternalChange.SetEnabled(F.U1, true), F.base()),
            Triple("off-already-off", ExternalChange.SetEnabled(F.u(4), false), F.base()),
            Triple("cancel-skip", ExternalChange.CancelSkip(F.U1), F.base()),
            Triple("resume", ExternalChange.PauseUntil(F.U1, null), F.base()),
            Triple("label", ExternalChange.Edit(F.U1, AlarmPatch(label = "Gym")), F.base()),
            Triple("sound-same", ExternalChange.Edit(F.U1, AlarmPatch(sound = "")), F.base()),
            Triple("snooze-shorter", ExternalChange.Edit(F.U1, AlarmPatch(snoozeMin = 3)), F.base()),
            Triple("snooze-max", ExternalChange.Edit(F.U1, AlarmPatch(snoozeMax = 5)), F.base()),
            Triple("snooze-unlimited", ExternalChange.Edit(F.U1, AlarmPatch(snoozeMax = -1)), F.base()),
            Triple("sunrise", ExternalChange.Edit(F.U1, AlarmPatch(sunriseMin = 10)), F.base()),
            Triple("volume-up", ExternalChange.Edit(F.U1, AlarmPatch(volume = 90)), F.base()),
            Triple("volume-same", ExternalChange.Edit(F.U1, AlarmPatch(volume = 70)), F.base()),
            Triple("vibrate-on", ExternalChange.Edit(F.U1, AlarmPatch(vibrate = true)), F.base()),
            Triple("gradual-same", ExternalChange.Edit(F.U1, AlarmPatch(gradualSec = 0)), F.base()),
            Triple("hour-same", ExternalChange.Edit(F.U1, AlarmPatch(hour = 7, minute = 0)), F.base()),
            Triple("group-none", ExternalChange.Edit(F.U1, AlarmPatch(groupUuid = "")), F.base()),
            Triple("wake-shorter", ExternalChange.Edit(F.U1, AlarmPatch(wakeCheckMin = 3)), wk),
            Triple("wake-on", ExternalChange.Edit(F.U1, AlarmPatch(wakeCheckMin = 5)), F.base()),
            Triple("add", ExternalChange.Add(AlarmSpec(hour = 5, minute = 0)), F.base()),
            Triple("daysoff-remove", ExternalChange.DaysOffRemove(DayRange(D3, D3)), F.base().withDaysOff(com.lulabs.wakelu.daysoff.DaysOffCalendar(ranges = listOf(DayRange(D3, D3))))),
        )
        for ((n, c, d) in safe) {
            T.eq("guard.safe.$n", st(Exec.ap(c, "agent:beta", d = d)), "APPLIED")
            T.test("guard.safe.$n.no-approved-note") { "guard:approved" !in (Exec.ap(c, "agent:beta", approved = true, d = d).change?.note ?: "x") }
        }

        // days off guard
        val add = ExternalChange.DaysOffAdd(DayRange(D3, D3, "Trip"))
        T.eq("guard.daysoff.beta-user-skip-alarm", st(Exec.ap(add, "agent:beta")), "NEEDS_APPROVAL:guard:days-off")
        T.eq("guard.daysoff.user", st(Exec.ap(add, "user")), "APPLIED")
        T.eq("guard.daysoff.approved", Exec.ap(add, "agent:beta", approved = true).status, ApplyStatus.APPLIED)
        val onlyAlpha = F.base().let { b -> b.withAlarm(b.alarm(1)!!.copy(skipDaysOff = false)).let { it.withAlarm(it.alarm(2)!!.copy(skipDaysOff = true)) } }
        // R5a M5 (coordinator ruling): EVERY outside days-off add is guarded, whatever alarms exist now.
        T.eq("guard.daysoff.alpha-own-only", st(Exec.ap(add, "agent:alpha", d = onlyAlpha)), "NEEDS_APPROVAL:guard:days-off")
        T.eq("guard.daysoff.beta-alpha-alarm", st(Exec.ap(add, "agent:beta", d = onlyAlpha)), "NEEDS_APPROVAL:guard:days-off")
        val noneOn = F.base().let { b -> b.withAlarm(b.alarm(1)!!.copy(enabled = false)) }
        T.eq("guard.daysoff.skip-alarm-disabled", st(Exec.ap(add, "agent:beta", d = noneOn)), "NEEDS_APPROVAL:guard:days-off")
        T.eq("guard.daysoff.empty-store", st(Exec.ap(add, "agent:beta", d = StoreData())), "NEEDS_APPROVAL:guard:days-off")
        T.eq("guard.daysoff.app-source", st(Exec.ap(add, "app:com.example.x", d = StoreData())), "NEEDS_APPROVAL:guard:days-off")
        T.eq("guard.daysoff.restore-source", st(Exec.ap(add, "deeplink")), "NEEDS_APPROVAL:guard:days-off")
    }
}
