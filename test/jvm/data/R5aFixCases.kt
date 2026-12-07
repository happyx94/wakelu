package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import java.time.LocalDate

/* Lane D2: one regression case (or more) per R5a finding (R5a_data.md). Each fails on the pre-R5a code. */
object R5aFixCases {
    private fun st(r: ApplyResult?) = if (r == null) "null" else Exec.st(r)
    private fun undo(d: StoreData, l: ChangeLog, seq: Long) = External.undo(d, l, seq, "user", F.NOW, F.ZONE, newUuid = F.gen())

    fun run() = musts()

    private fun musts() {
        val d0 = F.base()
        // M1 — Undo can't be pre-occupied: "undo:" request ids are refused; Undo's identity is Change.undoes.
        run {
            val (d1, l1, _) = Exec.step(d0, ChangeLog(), ExternalChange.Edit(F.U1, AlarmPatch(hour = 11, minute = 30)), "agent:alpha", approved = true)
            val seq = l1.entries.last().seq
            val (d2, l2, r2) = Exec.step(d1, l1, ExternalChange.Edit(F.u(999), AlarmPatch(label = "x"), "undo:$seq"), "agent:alpha")
            T.eq("m1.agent-undo-rid-refused", st(r2), "REJECTED:bad:requestId")
            T.test("m1.refused-entry-has-no-rid") { l2.entries.last().requestId == "" }
            val (d3, l3, r3) = Exec.step(d1, l1, ExternalChange.Edit(F.u(999), AlarmPatch(label = "x"), "UNDO:$seq"), "agent:alpha")
            T.eq("m1.case-insensitive", st(r3), "REJECTED:bad:requestId")
            val u = undo(d2, l2, seq)
            T.test("m1.owner-undo-applied") { u.status == ApplyStatus.APPLIED && Exec.run(d2, u.op).alarm(1)!!.let { it.hour == 7 && it.minute == 0 } }
            T.test("m1.undo-entry-shape") { u.change!!.undoes == seq && u.change!!.requestId == "" && u.change!!.action == ChangeAction.UNDO }
            T.eq("m1.deeplink-undo-rid", (DeepLinks.parse("wakelu://add?time=03:00&rid=undo:$seq") as? DeepLink.Bad)?.reason, "bad:rid")
            val u3 = undo(d3, l3, seq)
            T.eq("m1.second-undo-dup", st(undo(Exec.run(d3, u3.op), Changes.append(l3, u3.change!!), seq)), "DUPLICATE:dup:APPLIED")
        }
        // M2 — Undo of a skip on a one-off switches it back on.
        run {
            val (e1, m1, s1) = Exec.step(d0, ChangeLog(), ExternalChange.SkipNext(F.U3), "agent:alpha", approved = true)
            T.test("m2.skip-switches-oneoff-off") { s1.status == ApplyStatus.APPLIED && !e1.alarm(3)!!.enabled && s1.change!!.after!!.enabled == false }
            val u = undo(e1, m1, m1.entries.last().seq)
            val back = Exec.run(e1, u.op).alarm(3)!!
            T.test("m2.undo-switches-back-on") { u.status == ApplyStatus.APPLIED && back.enabled && back.date == F.TODAY.plusDays(1) }
            T.test("m2.undo-rings-again") { Engine.nextOccurrence(back, F.NOW, F.ZONE) != null }
        }
        // M3 — Undo restores a picked ringtone / an over-long legacy label (no outside value rules on the way back).
        run {
            val snd = "content://media/internal/audio/media/42"
            val dS = d0.withAlarm(d0.alarm(1)!!.copy(sound = snd))
            val (a1, la1, _) = Exec.step(dS, ChangeLog(), ExternalChange.Edit(F.U1, AlarmPatch(hour = 11, minute = 30)), "agent:alpha", approved = true)
            val ua = undo(a1, la1, la1.entries.last().seq)
            T.test("m3.undo-edit-custom-sound") { ua.status == ApplyStatus.APPLIED && Exec.run(a1, ua.op).alarm(1)!!.let { it.hour == 7 && it.sound == snd } }
            val (b1, lb1, _) = Exec.step(dS, ChangeLog(), ExternalChange.Delete(F.U1), "agent:alpha", approved = true)
            val ub = undo(b1, lb1, lb1.entries.last().seq)
            T.test("m3.undo-delete-custom-sound") { ub.status == ApplyStatus.APPLIED && Exec.run(b1, ub.op).alarmByUuid(F.U1)!!.sound == snd }
            val dL = d0.withAlarm(d0.alarm(1)!!.copy(label = "x".repeat(41)))
            val (c1, lc1, _) = Exec.step(dL, ChangeLog(), ExternalChange.Delete(F.U1), "agent:alpha", approved = true)
            val uc = undo(c1, lc1, lc1.entries.last().seq)
            T.test("m3.undo-delete-41char-label") { uc.status == ApplyStatus.APPLIED && Exec.run(c1, uc.op).alarmByUuid(F.U1)!!.label.length == 41 }
        }
        // M4 — Undo of a pause whose earlier date is today / past: applied, never stays paused for the new period.
        for ((tag, pu) in listOf("today" to F.TODAY, "stale" to F.TODAY.minusDays(3))) {
            val dP = d0.withAlarm(d0.alarm(1)!!.copy(pausedUntil = pu))
            val (p1, lp1, _) = Exec.step(dP, ChangeLog(), ExternalChange.PauseUntil(F.U1, F.TODAY.plusDays(14)), "agent:alpha", approved = true)
            val up = undo(p1, lp1, lp1.entries.last().seq)
            val back = Exec.run(p1, up.op).alarm(1)!!
            T.test("m4.$tag.undo-pause") { up.status == ApplyStatus.APPLIED && (back.pausedUntil == null || back.pausedUntil == pu) && back.pausedUntil != F.TODAY.plusDays(14) }
        }
        // M5 — every outside days-off add needs the user's OK; removing days off stays free.
        run {
            val rng = DayRange(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 13), "")
            val off = F.store(F.alarm(1, 7, 0, days = Days.WEEKDAYS, skipDaysOff = true, enabled = false))
            T.eq("m5.the user's-alarm-off", st(Exec.ap(ExternalChange.DaysOffAdd(rng), "agent:alpha", d = off)), "NEEDS_APPROVAL:guard:days-off")
            T.eq("m5.empty-store", st(Exec.ap(ExternalChange.DaysOffAdd(rng), "agent:alpha", d = F.store())), "NEEDS_APPROVAL:guard:days-off")
            T.eq("m5.user-free", st(Exec.ap(ExternalChange.DaysOffAdd(rng), "user", d = F.store())), "APPLIED")
            val withR = F.store().withDaysOff(DaysOffCalendar(ranges = listOf(rng)))
            val (x, _, rr) = Exec.step(withR, ChangeLog(), ExternalChange.DaysOffRemove(rng), "agent:alpha")
            T.test("m5.remove-free") { rr.status == ApplyStatus.APPLIED && !x.daysOff.isOff(rng.start) }
            T.test("m5.approved-adds") { Exec.ap(ExternalChange.DaysOffAdd(rng), "agent:alpha", approved = true, d = off).let { it.status == ApplyStatus.APPLIED && it.change!!.range == rng } }
        }
        // M6 — a flood of refused requests can't evict the user's Undo or let an old request id replay.
        run {
            val (f1, lf1, _) = Exec.step(d0, ChangeLog(), ExternalChange.Edit(F.U1, AlarmPatch(hour = 11)), "agent:alpha", approved = true)
            val seq7 = lf1.entries.last().seq
            val (g1, lg1, rg1) = Exec.step(f1, lf1, ExternalChange.Add(AlarmSpec(hour = 4, minute = 0), "alpha:add1"), "agent:alpha")
            var ff = g1; var ll = lg1
            repeat(300) { k -> val t = Exec.step(ff, ll, ExternalChange.Edit(F.u(9000L + k), AlarmPatch(label = "x")), "agent:alpha"); ff = t.first; ll = t.second }
            T.test("m6.rejects-capped") { ll.entries.count { it.status == ApplyStatus.REJECTED } <= ChangeLog.REFUSED_MAX && ll.entries.size <= ChangeLog.MAX }
            val u7 = undo(ff, ll, seq7)
            T.test("m6.undo-survives") { rg1.status == ApplyStatus.APPLIED && u7.status == ApplyStatus.APPLIED }
            val re = External.apply(ff, ll, ExternalChange.Add(AlarmSpec(hour = 4, minute = 0), "alpha:add1"), "agent:alpha", F.NOW, F.ZONE, false, F.gen())
            T.eq("m6.replay-dup", st(re), "DUPLICATE:dup:APPLIED")
            var big = ll
            repeat(250) { k -> big = Changes.append(big, Change(seq = 0, at = 0, by = "agent:alpha", action = ChangeAction.EDIT, alarmUuid = F.U2, requestId = "fill:$k")) }
            val back = ChangeLogJson.decode(ChangeLogJson.encode(big)).log
            T.eq("m6.seen-outlives-entries", st(External.apply(ff, back, ExternalChange.Add(AlarmSpec(hour = 4, minute = 0), "alpha:add1"), "agent:alpha", F.NOW, F.ZONE, false, F.gen())), "DUPLICATE:dup:APPLIED")
            T.test("m6.seen-not-in-sync") { "\"seen\"" !in ChangeLogJson.encode(big, local = false) }
        }
        // M7 — a long CJK days-off note stays undoable after a ChangeLogJson round trip.
        run {
            val note = "春節連假回台北探親順便去看外婆和舅舅一家人一起吃年夜飯好開心".take(30)
            val rng = DayRange(LocalDate.of(2027, 2, 5), LocalDate.of(2027, 2, 14), note)
            val (h1, lh1, rh1) = Exec.step(F.store(), ChangeLog(), ExternalChange.DaysOffAdd(rng), "agent:alpha", approved = true)
            val back = ChangeLogJson.decode(ChangeLogJson.encode(lh1))
            T.test("m7.note-kept") { back.warnings.isEmpty() && back.log.entries.last().note == lh1.entries.last().note && back.log.entries.last().range == rng }
            val uh = undo(h1, back.log, back.log.entries.last().seq)
            T.test("m7.undo-after-reload") { rh1.status == ApplyStatus.APPLIED && uh.status == ApplyStatus.APPLIED && Exec.run(h1, uh.op).daysOff.ranges.isEmpty() }
            val emoji = DayRange(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2), "😀".repeat(10))
            val (e1, le1, _) = Exec.step(F.store(), ChangeLog(), ExternalChange.DaysOffAdd(emoji), "user")
            val eb = ChangeLogJson.decode(ChangeLogJson.encode(le1)).log
            T.eq("m7.emoji-undo-after-reload", undo(e1, eb, eb.entries.last().seq).status, ApplyStatus.APPLIED)
        }
        // M8 — upgrade vs restore: install id in the store + a no-backup marker; afterSystemRestore keeps near rings.
        run {
            val id = F.u(777)
            T.eq("m8.detect.fresh", Restore.detect(null, null), Restore.Detect.FRESH)
            T.eq("m8.detect.fresh-marker", Restore.detect(null, id), Restore.Detect.FRESH)
            T.eq("m8.detect.upgrade-0.1", Restore.detect("", null), Restore.Detect.UPGRADE)
            T.eq("m8.detect.upgrade-marker", Restore.detect("", id), Restore.Detect.UPGRADE)
            T.eq("m8.detect.same", Restore.detect(id, "$id\n"), Restore.Detect.SAME)
            T.eq("m8.detect.restored-no-marker", Restore.detect(id, null), Restore.Detect.RESTORED)
            T.eq("m8.detect.restored-other", Restore.detect(id, F.u(778)), Restore.Detect.RESTORED)
            T.test("m8.new-install-id") { Restore.newInstallId(F.NOW, F.gen()) == F.u(5000) && Rules.uuidOk(Restore.newInstallId(F.NOW) { "nope" }) }
            T.test("m8.install-id-not-exported") { F.base().copy(installId = id).let { id !in Backup.encode(Backup.fromStore(it, F.NOW, F.ZONE, "x", 1)) } }
            val ring = Ring(alarmId = 3, at = F.NOW - 60_000, occurrence = F.NOW - 60_000, index = 0, kind = RingKind.values()[0])
            val sys = d0.withAlarm(d0.alarm(3)!!.copy(date = F.TODAY))
                .withState(AlarmState(alarmId = 1, watermark = F.NOW - F.DAY, snoozeUntil = F.NOW + 5 * 60_000, snoozeCount = 2))
                .withState(AlarmState(alarmId = 2, watermark = F.NOW - F.DAY, snoozeUntil = F.NOW + 25 * F.HOUR, snoozeCount = 1))
                .withState(AlarmState(alarmId = 3, watermark = F.NOW - F.DAY, wakeRingAt = F.NOW + 10 * 60_000))
                .copy(active = listOf(ActiveRing(ring, late = false, firedAt = F.NOW - 60_000)))
            val keep = Restore.afterSystemRestore(sys, F.NOW, F.ZONE)
            T.test("m8.snooze-within-24h-kept") { keep.state(1).let { it.snoozeUntil == F.NOW + 5 * 60_000 && it.snoozeCount == 2 && it.watermark == F.NOW } }
            T.test("m8.snooze-past-24h-dropped") { keep.state(2).snoozeUntil == 0L }
            T.test("m8.wake-kept-oneoff-stays-on") { keep.state(3).wakeRingAt == F.NOW + 10 * 60_000 && keep.alarm(3)!!.enabled }
            T.test("m8.active-ring-kept") { keep.active.size == 1 }
            val conf = Restore.afterSystemRestore(sys, F.NOW, F.ZONE, confirmed = true)
            T.test("m8.confirmed-clears") { conf.state(1).snoozeUntil == 0L && conf.state(3).wakeRingAt == 0L && conf.active.isEmpty() && !conf.alarm(3)!!.enabled }
            T.test("m8.idempotent") { Restore.afterSystemRestore(keep, F.NOW, F.ZONE) == keep }
        }
        // M9 — labels from other apps / links are repaired, never a lost alarm.
        run {
            T.eq("m9.newline", Rules.repairLabel("Take\npills"), "Take pills")
            T.eq("m9.bidi", Rules.repairLabel("\u202Eabc\u2066"), "abc")
            val cut = Rules.repairLabel("x".repeat(39) + "😀")
            T.test("m9.surrogate-not-split") { cut.length <= Rules.LABEL_MAX && cut.indices.none { k -> Character.isHighSurrogate(cut[k]) && (k + 1 >= cut.length || !Character.isLowSurrogate(cut[k + 1])) } }
            val r = Exec.ap(ExternalChange.Add(AlarmSpec(hour = 7, minute = 0, label = "Line1\nLine2\u202E")), "app:com.example.x")
            T.test("m9.set-alarm-repaired") { r.status == ApplyStatus.APPLIED && (r.op as Op.Create).alarm.label == "Line1 Line2" && "label:repaired" in r.change!!.note }
            T.eq("m9.agent-still-strict", st(Exec.ap(ExternalChange.Add(AlarmSpec(hour = 7, minute = 0, label = "a\nb")), "agent:alpha")), "REJECTED:bad:label")
            val dl = DeepLinks.parse("wakelu://add?time=7:00&label=a%0Ab") as? DeepLink.Change
            T.eq("m9.deeplink-label", (dl?.change as? ExternalChange.Add)?.spec?.label, "a b")
            T.eq("m9.deeplink-long", ((DeepLinks.parse("wakelu://add?time=7:00&label=${"y".repeat(41)}") as? DeepLink.Change)?.change as? ExternalChange.Add)?.spec?.label?.length, 40)
        }
    }
}
