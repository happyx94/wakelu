package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Days

/* Idempotency (requestId), each Op's shape, Op execution. */
object DedupeOpsCases {
    fun run() {
        val d0 = F.base()
        val add = ExternalChange.Add(AlarmSpec(hour = 5, minute = 30, days = Days.WEEKDAYS, label = "Run"), "alpha:1")
        val (d1, log1, r1) = Exec.step(d0, ChangeLog(), add, "agent:alpha")
        T.eq("dedupe.first-applied", r1.status, ApplyStatus.APPLIED)
        val r2 = Exec.ap(add, "agent:alpha", d = d1, log = log1)
        T.eq("dedupe.second", r2.status.name + ":" + r2.reason, "DUPLICATE:dup:APPLIED")
        T.test("dedupe.second-no-op-no-change") { r2.op == null && r2.change == null && r2.alarmUuid == r1.alarmUuid }
        T.eq("dedupe.other-content-same-rid", Exec.ap(ExternalChange.Delete(F.U2, "alpha:1"), "agent:alpha", d = d1, log = log1).status, ApplyStatus.DUPLICATE)
        // R5a S11 (changed after R5a): request ids are scoped per source.
        T.eq("dedupe.other-source-same-rid", Exec.ap(add, "agent:beta", d = d1, log = log1).status, ApplyStatus.APPLIED)
        val noRid = ExternalChange.Add(AlarmSpec(hour = 5, minute = 30))
        val (dA, logA, _) = Exec.step(d0, ChangeLog(), noRid, "user")
        T.eq("dedupe.empty-rid-never", Exec.ap(noRid, "user", d = dA, log = logA).status, ApplyStatus.APPLIED)
        val off = ExternalChange.SetEnabled(F.U1, false, "beta:7")
        val (dN, logN, rN) = Exec.step(d0, ChangeLog(), off, "agent:beta")
        T.eq("dedupe.na-first", rN.status, ApplyStatus.NEEDS_APPROVAL)
        T.eq("dedupe.na-retry-dup", Exec.ap(off, "agent:beta", d = dN, log = logN).reason, "dup:NEEDS_APPROVAL")
        // R5a S1 (changed after R5a): "Allow" = External.approve(seq) of the pending entry; a retry of the request is
        // still DUPLICATE (dup:NEEDS_APPROVAL while pending, dup:APPLIED once allowed).
        val (dY, logY, rY) = Exec.finish(dN, logN, External.approve(dN, logN, logN.entries.last().seq, F.NOW, F.ZONE, F.gen()))
        T.test("dedupe.na-then-approved") { rY.status == ApplyStatus.APPLIED && !dY.alarm(1)!!.enabled && rY.change!!.resolves == logN.entries.last().seq }
        T.eq("dedupe.after-approved-dup", Exec.ap(off, "agent:beta", approved = true, d = dY, log = logY).reason, "dup:APPLIED")
        val logD = Changes.append(logN, External.deny(logN, logN.entries.last().seq, F.NOW + 1).change!!)
        T.eq("dedupe.after-denied", Exec.ap(off, "agent:beta", approved = true, d = dN, log = logD).reason, "dup:REJECTED")
        T.test("dedupe.denied-entry") { External.denied(rN.change!!, 5).let { it.status == ApplyStatus.REJECTED && it.note == "guard:denied" && it.requestId == "beta:7" } }
        val bad = ExternalChange.Add(AlarmSpec(hour = 99, minute = 0), "alpha:bad")
        val (_, logR, _) = Exec.step(d0, ChangeLog(), bad, "agent:alpha")
        T.eq("dedupe.rejected-dup", Exec.ap(bad.copy(spec = AlarmSpec(hour = 9, minute = 0)), "agent:alpha", log = logR).reason, "dup:REJECTED")
        var big = logA
        for (k in 0..ChangeLog.MAX) big = Changes.append(big, Change(seq = 0, at = k.toLong(), by = "user", action = ChangeAction.ENABLE, requestId = "fill:$k"))
        T.eq("dedupe.log-capped", big.entries.size, ChangeLog.MAX)
        // R5a M6 (changed after R5a): a request id stays known after its entry left the 200 kept (ChangeLog.seen).
        T.eq("dedupe.horizon-200", Exec.ap(ExternalChange.Add(AlarmSpec(hour = 5, minute = 0), "fill:0"), "user", log = big).status, ApplyStatus.DUPLICATE)
        T.eq("dedupe.within-horizon", Exec.ap(ExternalChange.Add(AlarmSpec(hour = 5, minute = 0), "fill:1"), "user", log = big).status, ApplyStatus.DUPLICATE)

        // ops
        val op = r1.op as? Op.Create
        T.test("op.add.create") { op != null && op.groupId == 0L }
        T.test("op.add.fields") { op!!.alarm.let { it.createdBy == "agent:alpha" && it.updatedBy == "agent:alpha" && it.createdAt == F.NOW && it.armedAt == F.NOW && it.updatedAt == F.NOW && it.label == "Run" } }
        T.test("op.add.uuid-generated") { op!!.alarm.uuid == F.u(5000) && r1.alarmUuid == F.u(5000) }
        T.test("op.add.order-last") { op!!.alarm.order == 5 }
        T.test("op.add.defaults-from-settings") { op!!.alarm.let { it.volume == 70 && it.snoozeMin == 5 && it.snoozeMax == 3 && it.gradualSec == 30 && it.vibrate && it.sound == "" } }
        T.test("op.add.skipdaysoff-rule") { op!!.alarm.skipDaysOff && (Exec.ap(ExternalChange.Add(AlarmSpec(hour = 5, minute = 0, days = Days.EVERY_DAY))).op as Op.Create).alarm.skipDaysOff == false }
        T.test("op.add.skipdaysoff-explicit") { (Exec.ap(ExternalChange.Add(AlarmSpec(hour = 5, minute = 0, days = Days.WEEKDAYS, skipDaysOff = false))).op as Op.Create).alarm.skipDaysOff == false }
        T.test("op.add.group") { (Exec.ap(ExternalChange.Add(AlarmSpec(hour = 5, minute = 0, groupUuid = F.G1))).op as Op.Create).groupId == 101L }
        T.test("op.add.no-generator") { External.apply(d0, ChangeLog(), add, "agent:alpha", F.NOW, F.ZONE).alarmUuid.let { Rules.uuidOk(it) && d0.alarmByUuid(it) == null } }
        T.test("op.add.executed") { d1.alarmByUuid(r1.alarmUuid)!!.let { it.hour == 5 && it.minute == 30 && it.id > 0 } }
        T.test("op.add.change") { r1.change!!.let { it.action == ChangeAction.ADD && it.before == null && it.after != null && it.requestId == "alpha:1" && it.by == "agent:alpha" } }
        T.test("op.edit") { Exec.ap(ExternalChange.Edit(F.U2, AlarmPatch(label = "Gym", hour = 9)), "agent:alpha").let { val o = it.op as Op.Update; o.alarmId == 2L && o.alarm.label == "Gym" && o.alarm.hour == 9 && o.alarm.updatedBy == "agent:alpha" && it.change!!.action == ChangeAction.EDIT } }
        T.test("op.edit.label-trimmed") { (Exec.ap(ExternalChange.Edit(F.U2, AlarmPatch(label = "  Gym ")), "agent:alpha").op as Op.Update).alarm.label == "Gym" }
        T.test("op.edit.group-move") { (Exec.ap(ExternalChange.Edit(F.U2, AlarmPatch(groupUuid = F.G1)), "agent:alpha").op as Op.Update).alarm.groupId == 101L }
        T.test("op.edit.noop-note") { Exec.ap(ExternalChange.Edit(F.U2, AlarmPatch(hour = 8)), "agent:alpha").change!!.note == "noop" }
        T.test("op.enable") { Exec.ap(ExternalChange.SetEnabled(F.u(4), true), "user").let { it.op == Op.SetEnabled(4, true) && it.change!!.action == ChangeAction.ENABLE } }
        T.test("op.disable") { Exec.ap(ExternalChange.SetEnabled(F.U2, false)).let { it.op == Op.SetEnabled(2, false) && it.change!!.action == ChangeAction.DISABLE } }
        val stale = F.base().withAlarm(F.alarm(3, 6, 0, date = F.TODAY.minusDays(1), enabled = false))
        T.test("op.enable-stale-date-cleared") { Exec.ap(ExternalChange.SetEnabled(F.U3, true), "user", d = stale).change!!.after!!.date == null }
        T.test("op.skip") { Exec.ap(ExternalChange.SkipNext(F.U2)).let { it.op == Op.SkipNext(2) && it.change!!.after!!.skipOccurrence > F.NOW } }
        T.test("op.skip-oneoff") { Exec.ap(ExternalChange.SkipNext(F.U3), "user").let { it.op == Op.SkipNext(3) && it.status == ApplyStatus.APPLIED } }
        val skipped = Exec.run(d0, Op.SkipNext(2))
        // coordinator R5b #4 (changed after R5a): the engine keeps an active skip -> REJECTED already-skipping, not a noop.
        T.eq("op.skip-already", Exec.st(Exec.ap(ExternalChange.SkipNext(F.U2), d = skipped)), "REJECTED:already-skipping")
        T.test("op.cancel-skip") { Exec.ap(ExternalChange.CancelSkip(F.U2), d = skipped).let { it.op == Op.CancelSkip(2) && it.change!!.after!!.skipOccurrence == 0L && it.change!!.note == "" } }
        T.test("op.pause") { Exec.ap(ExternalChange.PauseUntil(F.U2, F.TODAY.plusDays(2))).let { it.op == Op.Pause(2, F.TODAY.plusDays(2)) && it.change!!.action == ChangeAction.PAUSE } }
        T.test("op.resume") { Exec.ap(ExternalChange.PauseUntil(F.U2, null)).let { it.op == Op.Pause(2, null) && it.change!!.action == ChangeAction.RESUME && it.change!!.note == "noop" } }
        T.test("op.delete") { Exec.ap(ExternalChange.Delete(F.U2)).let { it.op == Op.Delete(2) && it.change!!.before!!.uuid == F.U2 && it.change!!.after == null } }
        T.test("op.daysoff-add") { Exec.ap(ExternalChange.DaysOffAdd(DayRange(F.TODAY, F.TODAY.plusDays(1), " Trip ")), "user").let { (it.op as Op.SetDaysOff).calendar.ranges == listOf(DayRange(F.TODAY, F.TODAY.plusDays(1), "Trip")) && it.change!!.action == ChangeAction.DAYS_OFF && it.change!!.note.startsWith("daysoff:add:2026-11-08:2026-11-09:") } }
        T.test("op.daysoff-note-roundtrip") { Changes.parseDaysOffNote(Changes.daysOffNote("add", DayRange(F.TODAY, F.TODAY, "a b:c%é"))) == ("add" to DayRange(F.TODAY, F.TODAY, "a b:c%é")) }
        T.test("op.daysoff-note-bad") { Changes.parseDaysOffNote("daysoff:add:x:y:") == null && Changes.parseDaysOffNote("hello") == null }
        T.test("op.never-mutates-input") { val before = F.base(); Exec.ap(ExternalChange.Delete(F.U2), d = before); before == F.base() }
        T.test("op.deterministic") { Exec.ap(add) == Exec.ap(add) }
        T.test("op.action-of") { External.actionOf(ExternalChange.PauseUntil(F.U1, null)) == ChangeAction.RESUME && External.actionOf(ExternalChange.DaysOffRemove(DayRange(F.TODAY, F.TODAY))) == ChangeAction.DAYS_OFF }
    }
}
