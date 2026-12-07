package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days

/* Lane A2 (R5c fixes, Sun Nov 8, 2026): SHOULD-1 (sticky "user" stamp, also on the phone-side re-stamp), SHOULD-2
 * (unverified sources never own an alarm), SHOULD-3 (a link's add always confirms). The phone-side stamp (data/X02Stamp)
 * is Android code; [phone] reproduces exactly what it does for a changed alarm: Check.restamp(stored, after, by, now). */
object R5cFixCases {
    private fun st(r: ApplyResult?) = if (r == null) "null" else Exec.st(r)
    private val EVERY = Days.EVERY_DAY

    /** X02Stamp's pass for alarm [uuid] after a change by [by] (core changed): stamp decided on the stored alarm. */
    private fun phone(before: StoreData, after: StoreData, uuid: String, by: String): StoreData {
        val old = before.alarmByUuid(uuid)!!
        val x = after.alarmByUuid(uuid)!!
        return after.withAlarm(Check.restamp(old, x, by, F.NOW))
    }

    /** [by] adds a 7:00 every-day alarm; returns (store, log, uuid). */
    private fun added(by: String): Triple<StoreData, ChangeLog, String> {
        val (d, l, r) = Exec.step(F.base(), ChangeLog(), ExternalChange.Add(AlarmSpec(hour = 7, minute = 0, days = EVERY, label = "A"), "add:1"), by)
        check(r.status == ApplyStatus.APPLIED) { "add by $by: ${Exec.st(r)}" }
        return Triple(d, l, r.alarmUuid)
    }

    fun run() {
        // ---- SHOULD-2: "app:unknown" / "deeplink" never own an alarm (every guarded change needs the user's tap).
        T.test("r5c.s2.unverified-ids") { Check.unverified("app:unknown") && Check.unverified("deeplink") && !Check.unverified("app:com.example.sleep") && !Check.unverified("agent:alpha") && !Check.unverified("user") }
        for (by in listOf("app:unknown", "deeplink")) {
            val (d, l, u) = added(by)
            T.test("r5c.s2.$by.created-by") { d.alarmByUuid(u)!!.createdBy == by }
            // A creates it as `by`; unrelated B arrives as the same `by` and asks to skip / switch off / delete / pause / move it.
            T.eq("r5c.s2.$by.skip-next", st(Exec.ap(ExternalChange.SkipNext(u, "b:1"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("r5c.s2.$by.off", st(Exec.ap(ExternalChange.SetEnabled(u, false, "b:2"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("r5c.s2.$by.delete", st(Exec.ap(ExternalChange.Delete(u, "b:3"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("r5c.s2.$by.pause", st(Exec.ap(ExternalChange.PauseUntil(u, F.TODAY.plusDays(3), "b:4"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("r5c.s2.$by.edit-time", st(Exec.ap(ExternalChange.Edit(u, AlarmPatch(hour = 9), "b:5"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            T.eq("r5c.s2.$by.edit-quieter", st(Exec.ap(ExternalChange.Edit(u, AlarmPatch(volume = 1), "b:6"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            // Changes that can only make it ring stay free (agent-ready §5.3 "no" rows).
            T.eq("r5c.s2.$by.label-free", st(Exec.ap(ExternalChange.Edit(u, AlarmPatch(label = "B"), "b:7"), by, d = d, log = l)), "APPLIED")
            T.eq("r5c.s2.$by.cancel-skip-free", st(Exec.ap(ExternalChange.CancelSkip(u, "b:8"), by, d = d, log = l)), "APPLIED")
            T.eq("r5c.s2.$by.resume-free", st(Exec.ap(ExternalChange.PauseUntil(u, null, "b:9"), by, d = d, log = l)), "APPLIED")
            val off = d.withAlarm(d.alarmByUuid(u)!!.copy(enabled = false))
            T.eq("r5c.s2.$by.on-free", st(Exec.ap(ExternalChange.SetEnabled(u, true, "b:10"), by, d = off, log = l)), "APPLIED")
            // The user's approval still works.
            T.eq("r5c.s2.$by.skip-approved", st(Exec.ap(ExternalChange.SkipNext(u, "b:11"), by, approved = true, d = d, log = l)), "APPLIED")
            // The user's own alarms: unchanged (guarded, user-alarm reason).
            T.eq("r5c.s2.$by.the user's-alarm", st(Exec.ap(ExternalChange.SkipNext(F.U1, "b:12"), by, d = d, log = l)), "NEEDS_APPROVAL:guard:user-alarm")
        }
        // A verified app keeps the own-alarm rule (its own untouched alarm: free).
        run {
            val by = "app:com.example.sleep"
            val (d, l, u) = added(by)
            T.eq("r5c.s2.verified.skip-own", st(Exec.ap(ExternalChange.SkipNext(u, "v:1"), by, d = d, log = l)), "APPLIED")
            T.eq("r5c.s2.verified.off-own", st(Exec.ap(ExternalChange.SetEnabled(u, false, "v:2"), by, d = d, log = l)), "APPLIED")
            T.eq("r5c.s2.verified.delete-own", st(Exec.ap(ExternalChange.Delete(u, "v:3"), by, d = d, log = l)), "APPLIED")
            // ...but not on an alarm app:unknown made, and app:unknown not on its alarm.
            T.eq("r5c.s2.verified.not-unknowns", st(Exec.ap(ExternalChange.SkipNext(u, "v:4"), "app:unknown", d = d, log = l)), "NEEDS_APPROVAL:guard:not-own")
            val (d2, l2, u2) = added("app:unknown")
            T.eq("r5c.s2.verified.unknown-made", st(Exec.ap(ExternalChange.SkipNext(u2, "v:5"), by, d = d2, log = l2)), "NEEDS_APPROVAL:guard:not-own")
        }
        // Undo of an unverified source's own change is guarded too (ExternalUndo uses the same predicate).
        run {
            val (d, l, u) = added("deeplink")
            val seq = l.entries.last().seq
            T.eq("r5c.s2.undo-add-by-deeplink", st(External.undo(d, l, seq, "deeplink", F.NOW, F.ZONE, false, F.gen())), "NEEDS_APPROVAL:guard:not-own")
            T.test("r5c.s2.undo-add-by-user-free") { External.undo(d, l, seq, "user", F.NOW, F.ZONE, false, F.gen()).status == ApplyStatus.APPLIED && u.isNotEmpty() }
        }

        // ---- SHOULD-1: updatedBy == "user" is sticky against every outside source, incl. the phone-side re-stamp.
        run {
            val app = "app:com.example.sleep"
            val (d0, l0, u) = added(app)
            // The user edits it in Wakelu (X02Stamp by "user").
            val e = d0.withAlarm(d0.alarmByUuid(u)!!.copy(label = "Mine", enabled = false))
            val d1 = phone(d0, e, u, "user")
            T.test("r5c.s1.user-edit-marks") { d1.alarmByUuid(u)!!.updatedBy == "user" }
            // The same app switches it back on (unguarded) — the store re-stamp must keep "user".
            val (d2a, l2, r2) = Exec.step(d1, l0, ExternalChange.SetEnabled(u, true, "s1:on"), app)
            val d2 = phone(d1, d2a, u, app)
            T.test("r5c.s1.app-on-applied") { r2.status == ApplyStatus.APPLIED && d2.alarmByUuid(u)!!.enabled }
            T.eq("r5c.s1.sticky-after-app-on", d2.alarmByUuid(u)!!.updatedBy, "user")
            T.eq("r5c.s1.app-skip-needs-ok", st(Exec.ap(ExternalChange.SkipNext(u, "s1:skip"), app, d = d2, log = l2)), "NEEDS_APPROVAL:guard:user-alarm")
            // Another source's harmless change can't hand it back to its creator (library stamp AND phone re-stamp).
            val (d3a, l3, r3) = Exec.step(d1, l0, ExternalChange.Edit(u, AlarmPatch(label = "Run"), "s1:beta"), "agent:beta")
            T.test("r5c.s1.cross-op-stamp") { r3.status == ApplyStatus.APPLIED && (r3.op as Op.Update).alarm.updatedBy == "user" }
            val d3 = phone(d1, d3a, u, "agent:beta")
            T.eq("r5c.s1.cross-sticky", d3.alarmByUuid(u)!!.updatedBy, "user")
            // (the alarm is still off in d3, so a skip would be REJECTED:nothing-to-skip — delete and a time edit are guarded either way)
            T.eq("r5c.s1.cross-creator-delete", st(Exec.ap(ExternalChange.Delete(u, "s1:del2"), app, d = d3, log = l3)), "NEEDS_APPROVAL:guard:user-alarm")
            T.eq("r5c.s1.cross-creator-time", st(Exec.ap(ExternalChange.Edit(u, AlarmPatch(hour = 9), "s1:time2"), app, d = d3, log = l3)), "NEEDS_APPROVAL:guard:user-alarm")
        }
        run {
            val a: Alarm = F.alarm(9, 6, 0, days = EVERY, by = "agent:alpha")
            T.eq("r5c.s1.restamp-own", Check.restamp(a, a.copy(label = "x"), "agent:alpha", F.NOW).updatedBy, "agent:alpha")
            T.eq("r5c.s1.restamp-user", Check.restamp(a, a.copy(label = "x"), "user", F.NOW).updatedBy, "user")
            val owned = a.copy(updatedBy = "user")
            T.eq("r5c.s1.restamp-sticky", Check.restamp(owned, owned.copy(updatedBy = "agent:alpha"), "agent:alpha", F.NOW).updatedBy, "user")
            T.eq("r5c.s1.restamp-sticky-other", Check.restamp(owned, owned.copy(label = "y"), "app:unknown", F.NOW).updatedBy, "user")
            T.test("r5c.s1.restamp-keeps-created") { Check.restamp(owned, owned.copy(createdBy = "agent:alpha"), "user", F.NOW).let { it.createdBy == "agent:alpha" && it.updatedAt == F.NOW } }
            // N-11: the user's file restore stamps "restore" (restored alarms are new ids, createdBy "user").
            T.eq("r5c.n11.restamp-restore", Check.restamp(a, a.copy(label = "z"), "restore", F.NOW).updatedBy, "restore")
        }

        // ---- SHOULD-3: every link add waits for the confirm screen; only on / cancel-skip / resume run at once.
        val adds = listOf("wakelu://add?time=3:00&days=everyday&label=x", "wakelu://add?time=7:00&date=2026-12-24",
            "wakelu://add?time=7:00&skipDaysOff=1&rid=r1", "wakelu://add?time=23:59&days=mon,wed")
        for ((i, uri) in adds.withIndex()) T.test("r5c.s3.add-confirm.$i") { (DeepLinks.parse(uri) as DeepLink.Change).confirm }
        val id = F.U1
        val now = listOf("on", "cancel-skip", "resume").map { DeepLinks.parse("wakelu://$it?id=$id") as DeepLink.Change }
        T.test("r5c.s3.uuid-only-run-at-once") { now.none { it.confirm } }
        T.test("r5c.s3.text-prefill") { DeepLinks.parse("wakelu://add?text=7am") is DeepLink.AddText }
    }
}
