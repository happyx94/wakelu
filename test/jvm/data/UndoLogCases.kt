package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series

/* undoOf -> apply -> original definitions; ChangeLog append/cap; ChangeLogJson. */
object UndoLogCases {
    fun run() {
        val d0 = F.base()
        val D3 = F.TODAY.plusDays(3)
        val cases: List<Pair<String, ExternalChange>> = listOf(
            "add" to ExternalChange.Add(AlarmSpec(hour = 5, minute = 0, days = Days.WEEKDAYS, groupUuid = F.G1)),
            "delete" to ExternalChange.Delete(F.U1),
            "delete-oneoff" to ExternalChange.Delete(F.U3),
            "delete-agent" to ExternalChange.Delete(F.U2),
            "edit" to ExternalChange.Edit(F.U1, AlarmPatch(hour = 9, label = "New", volume = 20, series = Opt(Series(5, 2)), skipDaysOff = false)),
            "edit-group" to ExternalChange.Edit(F.U2, AlarmPatch(groupUuid = F.G1)),
            "edit-oneoff-date" to ExternalChange.Edit(F.U3, AlarmPatch(date = Opt(D3))),
            "enable" to ExternalChange.SetEnabled(F.u(4), true),
            "disable" to ExternalChange.SetEnabled(F.U1, false),
            "skip" to ExternalChange.SkipNext(F.U2),
            "pause" to ExternalChange.PauseUntil(F.U1, D3),
            "daysoff-add" to ExternalChange.DaysOffAdd(DayRange(D3, D3.plusDays(2), "Trip")),
        )
        for ((n, c) in cases) {
            val (d1, log1, r) = Exec.step(d0, ChangeLog(), c, "user")
            val seq = log1.entries.last().seq
            val u = External.undo(d1, log1, seq, "user", F.NOW, F.ZONE, newUuid = F.gen())
            T.eq("undo.$n.applied", u.status, ApplyStatus.APPLIED)
            val d2 = Exec.run(d1, u.op)
            T.test("undo.$n.defs-restored") {
                val a = Exec.defs(d2).mapValues { it.value.copy(skipOccurrence = 0, order = 0) }
                val b = Exec.defs(d0).mapValues { it.value.copy(skipOccurrence = 0, order = 0) }
                r.status == ApplyStatus.APPLIED && a == b && d2.daysOff == d0.daysOff
            }
            T.test("undo.$n.logged-as-undo") { u.change!!.action == ChangeAction.UNDO && u.change!!.requestId == "" && u.change!!.undoes == seq && u.change!!.note.startsWith("undo:$seq:") }
            val log2 = Changes.append(log1, u.change!!)
            T.eq("undo.$n.second-tap-dup", External.undo(d2, log2, seq, "user", F.NOW, F.ZONE).status, ApplyStatus.DUPLICATE)
        }
        T.test("undo.delete-keeps-owner") {
            val (d1, log1, _) = Exec.step(d0, ChangeLog(), ExternalChange.Delete(F.U2), "agent:alpha")
            val u = External.undo(d1, log1, log1.entries.last().seq, "user", F.NOW, F.ZONE)
            (u.op as Op.Create).alarm.let { it.createdBy == "agent:alpha" && it.uuid == F.U2 && it.order == 2 && it.createdAt == F.NOW - 2 * F.DAY }
        }
        T.test("undo.delete-regroups") {
            val g = F.base().let { it.withAlarm(it.alarm(1)!!.copy(groupId = 101)) }
            val (d1, log1, _) = Exec.step(g, ChangeLog(), ExternalChange.Delete(F.U1), "user")
            (External.undo(d1, log1, log1.entries.last().seq, "user", F.NOW, F.ZONE).op as Op.Create).groupId == 101L
        }
        T.test("undo.agent-undo-guarded") {
            val (d1, log1, _) = Exec.step(d0, ChangeLog(), ExternalChange.SetEnabled(F.u(4), true), "user")
            External.undo(d1, log1, log1.entries.last().seq, "agent:beta", F.NOW, F.ZONE).status == ApplyStatus.NEEDS_APPROVAL
        }
        val (dC, logC, _) = Exec.step(Exec.run(d0, Op.SkipNext(2)), ChangeLog(), ExternalChange.CancelSkip(F.U2), "user")
        T.eq("undo.cancel-skip-not-undoable", External.undo(dC, logC, logC.entries.last().seq, "user", F.NOW, F.ZONE).reason, "not-undoable")
        T.eq("undo.unknown-seq", External.undo(d0, ChangeLog(), 42, "user", F.NOW, F.ZONE).reason, "unknown-change")
        val (_, logN, _) = Exec.step(d0, ChangeLog(), ExternalChange.Delete(F.U1), "agent:beta")
        T.eq("undo.na-not-undoable", External.undo(d0, logN, logN.entries.last().seq, "user", F.NOW, F.ZONE).reason, "not-undoable")
        T.test("undo.restore-null") { Changes.undoOf(Change(seq = 1, at = 0, by = "restore", action = ChangeAction.RESTORE)) == null }
        T.test("undo.undo-null") { Changes.undoOf(Change(seq = 1, at = 0, by = "user", action = ChangeAction.UNDO)) == null }
        T.test("undo.rejected-null") { Changes.undoOf(Change(seq = 1, at = 0, by = "user", action = ChangeAction.ADD, alarmUuid = F.U1, status = ApplyStatus.REJECTED)) == null }
        T.test("undo.map-add") { Changes.undoOf(Change(seq = 3, at = 0, by = "user", action = ChangeAction.ADD, alarmUuid = F.U1)) == ExternalChange.Delete(F.U1) }
        T.test("undo.map-skip") { Changes.undoOf(Change(seq = 3, at = 0, by = "user", action = ChangeAction.SKIP_NEXT, alarmUuid = F.U1)) == ExternalChange.CancelSkip(F.U1) }
        T.test("undo.map-disable") { Changes.undoOf(Change(seq = 3, at = 0, by = "user", action = ChangeAction.DISABLE, alarmUuid = F.U1)) == ExternalChange.SetEnabled(F.U1, true) }

        // change log cap + seq
        var log = ChangeLog()
        for (k in 1..250) log = Changes.append(log, Change(seq = 0, at = k.toLong(), by = "user", action = ChangeAction.EDIT))
        T.eq("log.cap", log.entries.size, ChangeLog.MAX)
        T.test("log.keeps-newest") { log.entries.first().seq == 51L && log.entries.last().seq == 250L && log.nextSeq == 251L }
        T.test("log.seq-increasing") { log.entries.zipWithNext().all { (a, b) -> b.seq == a.seq + 1 } }
        T.test("log.seq-after-gap") { Changes.append(ChangeLog(listOf(Change(seq = 9, at = 0, by = "user", action = ChangeAction.ADD)), nextSeq = 3), Change(seq = 0, at = 0, by = "user", action = ChangeAction.ADD)).entries.last().seq == 10L }

        // ChangeLogJson
        val (_, real, _) = Exec.step(d0, ChangeLog(), ExternalChange.Edit(F.U1, AlarmPatch(label = "é \"q\"")), "agent:alpha", approved = true)
        val text = ChangeLogJson.encode(real)
        val back = ChangeLogJson.decode(text)
        T.test("logjson.roundtrip") {
            fun norm(l: ChangeLog) = l.entries.map { it.copy(before = it.before?.copy(armedAt = 0), after = it.after?.copy(armedAt = 0)) }
            back.ok && norm(back.log) == norm(real) && back.log.nextSeq == real.nextSeq && back.warnings.isEmpty()
        }
        T.test("logjson.local-has-ids") { "\"id\"" in text }
        T.test("logjson.sync-no-ids") { ChangeLogJson.encode(real, local = false).let { "\"id\"" !in it && "\"groupId\"" !in it && "\"uuid\"" in it } }
        T.test("logjson.pretty-decodes") { ChangeLogJson.decode(ChangeLogJson.encode(log, pretty = true)).log == log }
        T.test("logjson.empty") { !ChangeLogJson.decode("").ok }
        T.test("logjson.not-json") { ChangeLogJson.decode("{x").let { !it.ok && it.log == ChangeLog() } }
        T.test("logjson.wrong-format") { !ChangeLogJson.decode("{\"format\":\"wakelu.backup\",\"version\":1}").ok }
        T.test("logjson.too-new") { !ChangeLogJson.decode("{\"format\":\"wakelu.changes\",\"version\":2,\"entries\":[]}").ok }
        val mixed = "{\"format\":\"wakelu.changes\",\"version\":1,\"nextSeq\":2,\"entries\":[7,{\"seq\":5,\"action\":\"NOPE\",\"status\":\"APPLIED\"}," +
            "{\"seq\":4,\"at\":1,\"by\":\"agent:x\",\"action\":\"ADD\",\"status\":\"APPLIED\",\"alarmUuid\":\"${F.U1}\",\"requestId\":\"x:1\"}," +
            "{\"seq\":4,\"action\":\"EDIT\",\"status\":\"APPLIED\"},{\"seq\":0,\"action\":\"EDIT\",\"status\":\"APPLIED\"}]}"
        val m = ChangeLogJson.decode(mixed)
        T.test("logjson.bad-entries-dropped") { m.ok && m.log.entries.size == 1 && m.log.entries[0].requestId == "x:1" && m.warnings.size >= 3 }
        T.eq("logjson.nextseq-repaired", m.log.nextSeq, 5L)
        T.test("logjson.bad-fields-cleaned") { ChangeLogJson.decode("{\"format\":\"wakelu.changes\",\"version\":1,\"entries\":[{\"seq\":1,\"action\":\"ADD\",\"status\":\"APPLIED\",\"by\":\"a b\",\"alarmUuid\":\"zz\",\"requestId\":\"no spaces\"}]}").log.entries.single().let { it.by == "ab" && it.alarmUuid == "" && it.requestId == "" } }
        T.test("logjson.capped-on-read") { ChangeLogJson.decode(ChangeLogJson.encode(ChangeLog((1..260L).map { Change(seq = it, at = 0, by = "user", action = ChangeAction.EDIT) }, 261))).log.entries.size == ChangeLog.MAX }
    }
}
