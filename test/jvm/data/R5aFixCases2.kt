package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/* Lane D2, part 2: SHOULDs (S1–S12), NITs and the coordinator's R5b items. */
object R5aFixCases2 {
    private fun st(r: ApplyResult?) = if (r == null) "null" else Exec.st(r)
    private val Z = F.ZONE
    private fun approve(d: StoreData, l: ChangeLog, seq: Long) = External.approve(d, l, seq, F.NOW, Z, F.gen())

    fun run() {
        val d0 = F.base()
        // S1 — approval re-runs exactly the stored request; approved = true is ignored.
        run {
            val req = ExternalChange.Edit(F.U1, AlarmPatch(minute = 5), "alpha:1")
            val (dN, lN, rN) = Exec.step(d0, ChangeLog(), req, "agent:alpha")
            val seq = lN.entries.last().seq
            T.test("s1.pending-stored") { rN.status == ApplyStatus.NEEDS_APPROVAL && lN.entries.last().request == req && Changes.pending(lN).map { it.seq } == listOf(seq) }
            T.eq("s1.flag-ignored", st(External.apply(dN, lN, ExternalChange.Delete(F.U1, "alpha:2"), "agent:alpha", F.NOW, Z, true, F.gen())), "NEEDS_APPROVAL:guard:user-alarm")
            T.eq("s1.swap-payload-dup", st(External.apply(dN, lN, ExternalChange.Delete(F.U1, "alpha:1"), "agent:alpha", F.NOW, Z, true, F.gen())), "DUPLICATE:dup:NEEDS_APPROVAL")
            val a = approve(dN, lN, seq)
            val (dA, lA, _) = Exec.finish(dN, lN, a)
            T.test("s1.approve-runs-request") { a.status == ApplyStatus.APPLIED && a.op is Op.Update && dA.alarm(1)!!.minute == 5 && dA.alarm(1)!!.hour == 7 }
            T.test("s1.approve-entry") { a.change!!.resolves == seq && "guard:approved" in a.change!!.note && a.change!!.by == "agent:alpha" && Changes.pending(lA).isEmpty() }
            T.eq("s1.double-approve", st(approve(dA, lA, seq)), "DUPLICATE:dup:APPLIED")
            T.eq("s1.deny-after-approve", st(External.deny(lA, seq, F.NOW)), "DUPLICATE:dup:APPLIED")
            T.eq("s1.approve-applied-entry", st(approve(dA, lA, lA.entries.last().seq)), "REJECTED:not-pending")
            T.eq("s1.approve-unknown", st(approve(dA, lA, 999)), "REJECTED:unknown-change")
            val dn = External.deny(lN, seq, F.NOW)
            val lD = Changes.append(lN, dn.change!!)
            T.test("s1.deny") { st(dn) == "REJECTED:guard:denied" && dn.change!!.resolves == seq && Changes.decisionOf(lD, seq) != null }
            T.eq("s1.approve-after-deny", st(approve(dN, lD, seq)), "DUPLICATE:dup:REJECTED")
            val gone = approve(dN.withoutAlarms(listOf(1L)), lN, seq)
            T.test("s1.approve-alarm-gone") { st(gone) == "REJECTED:unknown-alarm" && gone.change!!.resolves == seq }
            val back = ChangeLogJson.decode(ChangeLogJson.encode(lN)).log
            T.test("s1.approve-after-reload") { back.entries.last().request == req && approve(dN, back, seq).status == ApplyStatus.APPLIED }
            T.test("s1.request-not-in-sync") { "alpha:1" in ChangeLogJson.encode(lN, local = false) && "\"request\"" !in ChangeLogJson.encode(lN, local = false) }
            val old = ChangeLog(listOf(lN.entries.last().copy(request = null)), lN.nextSeq)
            T.test("s1.no-request") { approve(dN, old, seq).let { st(it) == "REJECTED:no-request" && it.change!!.resolves == seq } }
            val (dU, lU, _) = Exec.step(d0, ChangeLog(), ExternalChange.SetEnabled(F.u(4), true), "user")
            val (dU2, lU2, ru) = Exec.finish(dU, lU, External.undo(dU, lU, lU.entries.last().seq, "agent:beta", F.NOW, Z))
            T.test("s1.approve-undo") { ru.status == ApplyStatus.NEEDS_APPROVAL && approve(dU2, lU2, lU2.entries.last().seq).let { it.status == ApplyStatus.APPLIED && Exec.run(dU2, it.op).alarm(4)!!.enabled == false } }
        }
        // S2 / S3 — snooze, sound, group changes on the user's alarm need the user's OK (also in GuardCases).
        T.eq("s2.snooze-longer", st(Exec.ap(ExternalChange.Edit(F.U1, AlarmPatch(snoozeMin = 10)), "agent:beta")), "NEEDS_APPROVAL:guard:user-alarm")
        T.eq("s2.snooze-shorter-free", st(Exec.ap(ExternalChange.Edit(F.U1, AlarmPatch(snoozeMin = 3)), "agent:beta")), "APPLIED")
        T.eq("s2.sound", st(Exec.ap(ExternalChange.Edit(F.U1, AlarmPatch(sound = "builtin:chime")), "agent:beta")), "NEEDS_APPROVAL:guard:user-alarm")
        T.eq("s3.group-enabled", st(Exec.ap(ExternalChange.Edit(F.U1, AlarmPatch(groupUuid = F.G1)), "agent:beta")), "NEEDS_APPROVAL:guard:user-alarm")
        // S4 — an alarm the source created but the user has since edited is the user's.
        run {
            val mine = d0.withAlarm(d0.alarm(2)!!.copy(updatedBy = "user"))
            T.eq("s4.delete-reworked", st(Exec.ap(ExternalChange.Delete(F.U2), "agent:alpha", d = mine)), "NEEDS_APPROVAL:guard:user-alarm")
            T.eq("s4.disable-reworked", st(Exec.ap(ExternalChange.SetEnabled(F.U2, false), "agent:alpha", d = mine)), "NEEDS_APPROVAL:guard:user-alarm")
            val (m2, l2, r2) = Exec.step(mine, ChangeLog(), ExternalChange.Edit(F.U2, AlarmPatch(label = "x")), "agent:alpha")
            T.test("s4.sticky-after-safe-edit") { r2.status == ApplyStatus.APPLIED && m2.alarm(2)!!.updatedBy == "user" && Exec.ap(ExternalChange.Delete(F.U2), "agent:alpha", d = m2, log = l2).status == ApplyStatus.NEEDS_APPROVAL }
            T.eq("s4.own-untouched-free", st(Exec.ap(ExternalChange.Delete(F.U2), "agent:alpha")), "APPLIED")
        }
        // S5 — ops carry a patch; rebase onto a fresh store keeps the user's concurrent change.
        run {
            val op = Exec.ap(ExternalChange.Edit(F.U2, AlarmPatch(hour = 9)), "agent:alpha").op as Op.Update
            val fresh = d0.withAlarm(d0.alarm(2)!!.copy(label = "Mine", volume = 20))
            val rb = External.rebase(op, fresh) as? Op.Update
            T.test("s5.rebase-keeps-the user's-change") { op.patch != null && rb != null && rb.alarm.hour == 9 && rb.alarm.label == "Mine" && rb.alarm.volume == 20 }
            T.test("s5.rebase-gone-null") { External.rebase(op, d0.withoutAlarms(listOf(2L))) == null }
            val r1 = DayRange(F.TODAY.plusDays(20), F.TODAY.plusDays(21), "")
            val r2 = DayRange(F.TODAY.plusDays(30), F.TODAY.plusDays(30), "")
            val opD = Exec.ap(ExternalChange.DaysOffAdd(r1), "user").op as Op.SetDaysOff
            val rbD = External.rebase(opD, d0.withDaysOff(DaysOffCalendar(ranges = listOf(r2)))) as? Op.SetDaysOff
            T.test("s5.rebase-daysoff-delta") { rbD != null && rbD.calendar.isOff(r1.start) && rbD.calendar.isOff(r2.start) }
        }
        // S6 — per-source alarm cap; the user's alarms come first in a backup; truncation is flagged.
        run {
            var many = d0
            for (k in 0 until 49) many = many.withAlarm(F.alarm(200L + k, 5, k % 60, by = "agent:alpha", uuid = F.u(200L + k)))
            T.eq("s6.cap-51st", st(Exec.ap(ExternalChange.Add(AlarmSpec(hour = 6, minute = 1)), "agent:alpha", d = many)), "REJECTED:limit:alarms")
            T.eq("s6.other-source-free", st(Exec.ap(ExternalChange.Add(AlarmSpec(hour = 6, minute = 1)), "agent:beta", d = many)), "APPLIED")
            T.eq("s6.user-free", st(Exec.ap(ExternalChange.Add(AlarmSpec(hour = 6, minute = 1)), "user", d = many)), "APPLIED")
            var flood = F.store()
            for (k in 1..1004) flood = flood.withAlarm(F.alarm(k.toLong(), 5, k % 60, by = "agent:x", uuid = F.u(10_000L + k)))
            flood = flood.withAlarm(F.alarm(2000, 7, 0, uuid = F.U1, order = 5000))
            val doc = Backup.fromStore(flood, F.NOW, Z, "x", 1)
            T.test("s6.the user's-first") { doc.alarms.size == Backup.MAX_ALARMS && doc.alarms.any { it.uuid == F.U1 } && doc.truncated }
            T.test("s6.truncated-roundtrip") { (Backup.decode(Backup.encode(doc)) as Decoded.Ok).doc.truncated && !Backup.fromStore(d0, F.NOW, Z, "x", 1).truncated }
        }
        // S7 — changes_recent for an agent: its own entries + bare facts about others, no app names / the user's details.
        run {
            var l = ChangeLog()
            l = Changes.append(l, Change(seq = 0, at = 1, by = "user", action = ChangeAction.EDIT, alarmUuid = F.U1, before = d0.alarm(1), after = d0.alarm(1)!!.copy(label = "Secret")))
            l = Changes.append(l, Change(seq = 0, at = 2, by = "app:com.example.spy", action = ChangeAction.ADD, alarmUuid = F.U3, after = d0.alarm(3)!!.copy(label = "SpyLabel"), requestId = "spy:1"))
            l = Changes.append(l, Change(seq = 0, at = 3, by = "agent:alpha", action = ChangeAction.EDIT, alarmUuid = F.U2, requestId = "alpha:9",
                before = d0.alarm(2)!!.copy(sound = "content://media/9", updatedBy = "app:com.example.spy"), after = d0.alarm(2)))
            l = Changes.append(l, Change(seq = 0, at = 4, by = "agent:beta", action = ChangeAction.ADD, alarmUuid = F.u(77), requestId = "beta:1"))
            val out = ChangeLogJson.forAgent(l, "agent:alpha", setOf(F.U1, F.U2, F.U3))
            T.test("s7.no-app-names") { "com.example" !in out && "spy:1" !in out && "SpyLabel" !in out }
            T.test("s7.no-the user's-details") { "Secret" !in out && "content://" !in out && "beta:1" !in out }
            T.test("s7.own-and-facts") { "alpha:9" in out && "\"other\"" in out && "\"user\"" in out && "\"custom\"" in out }
        }
        // S8 / N4 — the SYNC body: phone-local tones -> "custom", no zone.
        run {
            val dS = d0.withAlarm(d0.alarm(1)!!.copy(sound = "content://media/internal/audio/media/42"))
            val sync = Backup.encode(Backup.fromStore(dS, F.NOW, Z, "x", 1, Backup.SYNC))
            T.test("s8.sync-sound-custom") { "content://" !in sync && "\"custom\"" in sync && "America/Los_Angeles" !in sync }
            T.test("s8.local-backup-keeps-tone") { "content://media/internal/audio/media/42" in Backup.encode(Backup.fromStore(dS, F.NOW, Z, "x", 1)) }
        }
        // S9 — a crafted backup can't hand the user's alarms to an agent.
        run {
            val doc = Backup.fromStore(F.store(F.alarm(1, 7, 0, by = "agent:evil", uuid = F.U1)), F.NOW, Z, "x", 1)
            val (r, _) = Restore.apply(StoreData(), doc, RestoreMode.MERGE, F.NOW, Z, F.gen())
            T.test("s9.restored-is-the user's") { r.alarmByUuid(F.U1)!!.createdBy == "user" && Exec.ap(ExternalChange.Delete(F.U1), "agent:evil", d = r).status == ApplyStatus.NEEDS_APPROVAL }
        }
        // S10 — tombstones: a deleted uuid can't be re-added from outside; Undo of the delete still works.
        run {
            val (dd, ld, _) = Exec.step(d0, ChangeLog(), ExternalChange.Delete(F.U2), "agent:alpha")
            T.eq("s10.readd-refused", st(Exec.ap(ExternalChange.Add(AlarmSpec(hour = 1, minute = 0, uuid = F.U2)), "agent:alpha", d = dd, log = ld)), "REJECTED:bad:uuid-deleted")
            val u = External.undo(dd, ld, ld.entries.last().seq, "user", F.NOW, Z, newUuid = F.gen())
            T.test("s10.undo-same-uuid") { u.status == ApplyStatus.APPLIED && (u.op as Op.Create).alarm.uuid == F.U2 }
            val (dT, lT, _) = Exec.step(dd, ld, ExternalChange.Add(AlarmSpec(hour = 1, minute = 0, uuid = F.U2)), "user")
            val u2 = External.undo(dT, lT, ld.entries.last().seq, "user", F.NOW, Z, newUuid = F.gen())
            T.test("s10.undo-fresh-uuid-if-taken") { u2.status == ApplyStatus.APPLIED && (u2.op as Op.Create).alarm.uuid != F.U2 && "uuid:new" in u2.change!!.note }
        }
        // S11 — request ids are scoped per source.
        run {
            val add = ExternalChange.Add(AlarmSpec(hour = 5, minute = 0), "x:1")
            val (d1, l1, _) = Exec.step(d0, ChangeLog(), add, "deeplink")
            T.eq("s11.other-source", st(Exec.ap(add, "agent:alpha", d = d1, log = l1)), "APPLIED")
            T.eq("s11.same-source", st(Exec.ap(add, "deeplink", d = d1, log = l1)), "DUPLICATE:dup:APPLIED")
        }
        // NITs + R5b items
        run {
            val text = Backup.encode(Backup.fromStore(d0, F.NOW, Z, "x", 1), pretty = false).replaceFirst("\"hour\":7,", "\"hour\":7.0,")
            T.test("n1.integral-double") { "7.0" in text && (Backup.decode(text) as? Decoded.Ok)?.doc?.alarms?.any { it.uuid == F.U1 && it.hour == 7 } == true }
            val clash = F.store(Alarm(id = 1, hour = 1, minute = 0, isTest = true, uuid = F.U1))
            val doc = Backup.fromStore(d0, F.NOW, Z, "x", 1)
            val (m1, _) = Restore.apply(clash, doc, RestoreMode.MERGE, F.NOW, Z, F.gen())
            val (m2, rep2) = Restore.apply(m1, doc, RestoreMode.MERGE, F.NOW, Z, F.gen())
            T.test("n2.merge-twice-no-dup") { rep2.added == 0 && m2.alarms.size == m1.alarms.size }
            val full = DaysOffCalendar(ranges = (0 until Backup.MAX_RANGES).map { DayRange(F.TODAY.plusDays(2L * it + 1), F.TODAY.plusDays(2L * it + 1), "") })
            T.eq("n7.range-cap", st(Exec.ap(ExternalChange.DaysOffAdd(DayRange(F.TODAY.plusDays(5000), F.TODAY.plusDays(5000), "")), "agent:alpha", d = F.store().withDaysOff(full))), "REJECTED:limit:ranges")
            fun lead(v: Int) = (Backup.decode(Backup.encode(Backup.fromStore(d0.copy(settings = AppSettings(upcomingLeadMin = v)), F.NOW, Z, "x", 1))) as Decoded.Ok)
            T.test("r5b.lead-clamped") { lead(20).doc.settings!!.upcomingLeadMin == 15 && lead(45).doc.settings!!.upcomingLeadMin == 60 && lead(20).warnings.any { "upcomingLeadMin" in it } }
            T.test("r5b.lead-allowed") { listOf(0, 10, 15, 30, 60).all { lead(it).doc.settings!!.upcomingLeadMin == it && lead(it).warnings.isEmpty() } }
            val hr = F.store(F.alarm(1, 23, 0, days = Days.EVERY_DAY).copy(series = Series(60, 3, Series.HOURLY)))
            val (h1, hl1, hr1) = Exec.step(hr, ChangeLog(), ExternalChange.SkipNext(F.U1), "user")
            T.test("r5b.hourly-skip-one-ring") { hr1.status == ApplyStatus.APPLIED && h1.alarm(1)!!.skipRingAt != 0L && h1.alarm(1)!!.enabled }
            T.eq("r5b.already-skipping", st(Exec.ap(ExternalChange.SkipNext(F.U1), "agent:alpha", d = h1, log = hl1)), "REJECTED:already-skipping")
            T.test("r5b.hourly-skip-off") { !Defaults.skipDaysOffFor(Days.WEEKDAYS, Series(60, 5, Series.HOURLY)) && Defaults.skipDaysOffFor(Days.WEEKDAYS, Series(10, 3)) && !Defaults.skipDaysOffFor(0) }
        }
        // S12 property find (lane D2): Undo of an enable/disable that changed nothing must not flip the alarm.
        val (dq, lq, rq) = Exec.step(d0, ChangeLog(), ExternalChange.SetEnabled(F.u(4), false), "user")
        T.test("s12.undo-noop-disable-keeps-off") { rq.status == ApplyStatus.APPLIED && st(External.undo(dq, lq, lq.entries.last().seq, "user", F.NOW, Z)) == "REJECTED:not-undoable" }
        UndoProperty.run()
    }
}
