package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine

/* Restore.apply (REPLACE / MERGE), afterSystemRestore, StoreMigration. */
object RestoreCases {
    fun defs(d: StoreData): Set<Alarm> = d.alarms.filter { !it.isTest }.map {
        it.copy(id = 0, groupId = 0, armedAt = 0, order = 0, updatedBy = "", updatedAt = 0, createdBy = "")
    }.toSet()

    fun run() {
        val src = F.base().copy(settings = AppSettings(ringMinutes = 20, healthAck = setOf("a")),
            daysOff = DaysOffCalendar(ranges = listOf(DayRange(F.TODAY.plusDays(3), F.TODAY.plusDays(5), "Trip"))))
            .withAlarm(F.alarm(5, 5, 0, days = Days.WEEKDAYS, groupId = 101))
        val doc = (Backup.decode(Backup.encode(Backup.fromStore(src, F.NOW, F.ZONE, "0.2.0", 20))) as Decoded.Ok).doc
        val empty = StoreData(settings = AppSettings(healthAck = setOf("mine")))
        val later = F.NOW + F.HOUR
        val (r1, rep1) = Restore.apply(empty, doc, RestoreMode.REPLACE, later, F.ZONE, F.gen())
        T.eq("restore.replace.added", rep1.added, 5)
        T.test("restore.replace.defs") { defs(r1) == defs(src) }
        T.test("restore.replace.uuids-kept") { r1.alarms.map { it.uuid }.toSet() == src.alarms.map { it.uuid }.toSet() }
        T.test("restore.replace.ids-unique") { (r1.alarms.map { it.id } + r1.groups.map { it.id }).let { it.size == it.toSet().size && it.all { id -> id > 0 } } }
        T.test("restore.replace.groups") { r1.groups.map { it.uuid to it.name }.toSet() == src.groups.map { it.uuid to it.name }.toSet() }
        T.test("restore.replace.group-membership") { r1.alarmByUuid(F.u(5))!!.let { r1.group(it.groupId)!!.uuid == F.G1 } }
        T.test("restore.replace.rearmed") { r1.alarms.all { it.armedAt == later && r1.state(it.id).watermark == later && it.updatedBy == "restore" && it.updatedAt == later } }
        // R5a S9 (changed after R5a): a restored file can't hand the user's alarms to a source -> every alarm is the user's.
        T.test("restore.replace.createdby-user") { r1.alarms.all { it.createdBy == "user" } && src.alarmByUuid(F.U2)!!.createdBy == "agent:alpha" }
        T.test("restore.replace.settings") { r1.settings.ringMinutes == 20 && r1.settings.healthAck == setOf("mine") && rep1.settingsRestored }
        T.test("restore.replace.daysoff") { r1.daysOff == src.daysOff && rep1.daysOffRestored }
        T.test("restore.replace.no-ring-before-now") { r1.alarms.all { a -> Engine.pendingRing(a, r1.groupOf(a), r1.state(a.id), F.ZONE, r1.daysOff).let { it == null || it.at > later } } }
        val withMine = F.store(F.alarm(77, 4, 0, days = 1, uuid = F.u(77))).withAlarm(Alarm(id = 78, hour = 1, minute = 0, isTest = true, uuid = F.u(78)))
            .copy(upcomingHidden = "77@1")
        val (r2, rep2) = Restore.apply(withMine, doc, RestoreMode.REPLACE, later, F.ZONE, F.gen())
        T.test("restore.replace.removes-mine") { r2.alarmByUuid(F.u(77)) == null && rep2.removed == 1 }
        T.test("restore.replace.keeps-test") { r2.alarms.any { it.isTest } }
        T.test("restore.replace.clears-hidden") { r2.upcomingHidden == "" }

        // MERGE
        val (m1, mr1) = Restore.apply(F.base(), doc, RestoreMode.MERGE, later, F.ZONE, F.gen())
        T.eq("restore.merge.added-only-new", mr1.added, 1)
        T.eq("restore.merge.kept", mr1.keptExisting, 4)
        val (m2, mr2) = Restore.apply(m1, doc, RestoreMode.MERGE, later, F.ZONE, F.gen())
        T.test("restore.merge.twice-no-dups") { mr2.added == 0 && m2.alarms.size == m1.alarms.size && m2.groups.size == m1.groups.size }
        T.test("restore.merge.group-matched-by-uuid") { m1.groups.size == 2 && m1.alarmByUuid(F.u(5))!!.groupId == 101L }
        val renamed = F.store(F.alarm(1, 1, 0, days = 1, uuid = F.u(900)), groups = listOf(AlarmGroup(id = 50, name = "Work", uuid = F.u(950))))
        val (m3, _) = Restore.apply(renamed, doc, RestoreMode.MERGE, later, F.ZONE, F.gen())
        T.test("restore.merge.group-matched-by-name") { m3.groups.size == 1 && m3.alarmByUuid(F.u(5))!!.groupId == 50L }
        T.test("restore.merge.order-after") { m3.alarms.filter { it.uuid != F.u(900) }.all { it.order > 1 } }
        T.test("restore.merge.settings-untouched") { m1.settings == F.base().settings && !mr1.settingsRestored }
        T.test("restore.merge.daysoff-union") { m1.daysOff.ranges == src.daysOff.ranges }
        T.test("restore.merge.daysoff-merge-rule") {
            val a = DaysOffCalendar(usHolidays = false, holidays = setOf("us.labor"), ranges = listOf(DayRange(F.TODAY, F.TODAY)), workdays = setOf(F.TODAY))
            val b = DaysOffCalendar(usHolidays = true, holidays = setOf("us.mlk"), ranges = listOf(DayRange(F.TODAY, F.TODAY), DayRange(F.TODAY.plusDays(1), F.TODAY.plusDays(1))))
            Restore.mergeDaysOff(a, b).let { it.usHolidays && it.holidays == setOf("us.mlk") && it.ranges.size == 2 && it.workdays == setOf(F.TODAY) }
        }
        T.test("restore.merge.daysoff-cur-on-keeps-cur") { Restore.mergeDaysOff(DaysOffCalendar(usHolidays = true, holidays = setOf("us.labor")), DaysOffCalendar(usHolidays = true)).holidays == setOf("us.labor") }

        // passed one-offs come back OFF
        val past = Backup.fromStore(F.store(F.alarm(1, 6, 0, date = F.TODAY.plusDays(1))), F.NOW, F.ZONE, "x", 1)
        val (p1, pr1) = Restore.apply(StoreData(), past, RestoreMode.REPLACE, F.NOW + 2 * F.DAY, F.ZONE, F.gen())
        T.test("restore.past-oneoff-off") { !p1.alarms.single().enabled && pr1.restoredOff == 1 }
        val (p2, pr2) = Restore.apply(StoreData(), past, RestoreMode.REPLACE, F.NOW, F.ZONE, F.gen())
        T.test("restore.future-oneoff-on") { p2.alarms.single().enabled && pr2.restoredOff == 0 }
        T.test("restore.only-present-sections") {
            val onlyOff = Backup.fromStore(src, F.NOW, F.ZONE, "x", 1, setOf(Section.DAYS_OFF))
            val (x, rep) = Restore.apply(F.base(), onlyOff, RestoreMode.REPLACE, later, F.ZONE, F.gen())
            x.alarms == F.base().alarms && rep.added == 0 && rep.removed == 0 && x.daysOff == src.daysOff
        }
        // R5a N8 (changed after R5a): only alarms whose next ring changed resume from now; the rest keep their state.
        T.test("restore.daysoff-change-resumes") {
            val mon = src.copy(daysOff = DaysOffCalendar(ranges = listOf(DayRange(F.TODAY.plusDays(1), F.TODAY.plusDays(1), "Mon"))))
            val onlyOff = Backup.fromStore(mon, F.NOW, F.ZONE, "x", 1, setOf(Section.DAYS_OFF))
            val x = Restore.apply(F.base(), onlyOff, RestoreMode.REPLACE, later, F.ZONE, F.gen()).first
            x.state(1).watermark >= later && x.state(2).watermark == F.NOW - 60_000
        }
        T.test("restore.uuid-taken-reassigned") {
            val clash = F.store(Alarm(id = 1, hour = 1, minute = 0, isTest = true, uuid = F.U1))
            Restore.apply(clash, doc, RestoreMode.REPLACE, later, F.ZONE, F.gen()).first.alarms.filter { !it.isTest }.map { it.uuid }.let { F.U1 !in it && it.toSet().size == 5 }
        }
        T.test("restore.changeof") { Restore.changeOf(rep1, RestoreMode.REPLACE, later).let { it.action == ChangeAction.RESTORE && it.by == "restore" && "replace" in it.note && Changes.undoOf(it) == null } }

        // afterSystemRestore
        val sys = F.base().withAlarm(Alarm(id = 9, hour = 3, minute = 0, isTest = true, uuid = F.u(9)))
            .withAlarm(F.alarm(10, 6, 0, date = F.TODAY.minusDays(1), uuid = F.u(10)))
            .withState(AlarmState(alarmId = 1, watermark = F.NOW - F.DAY, snoozeUntil = F.NOW + 5, snoozeCount = 2)).copy(upcomingHidden = "x")
        // confirmed = true: the pre-R5a behaviour (everything cleared); the unconfirmed default is in R5aFixCases (M8).
        val s1 = Restore.afterSystemRestore(sys, F.NOW, F.ZONE, confirmed = true)
        T.test("sysrestore.no-test") { s1.alarms.none { it.isTest } }
        T.test("sysrestore.past-oneoff-off") { !s1.alarm(10)!!.enabled && s1.alarm(3)!!.enabled }
        T.test("sysrestore.states-reset") { s1.alarms.all { s1.state(it.id).let { s -> s.snoozeUntil == 0L && s.watermark >= F.NOW } } }
        T.test("sysrestore.cleared") { s1.upcomingHidden == "" && s1.active.isEmpty() && s1.test == null && s1.lastTest == null }
        T.test("sysrestore.idempotent") { Restore.afterSystemRestore(s1, F.NOW, F.ZONE, confirmed = true) == s1 }
        T.test("sysrestore.no-zone-keeps-oneoff") { Restore.afterSystemRestore(sys, F.NOW).alarm(10)!!.enabled }
        T.test("sysrestore.watermark-never-back") { Restore.afterSystemRestore(sys.withState(AlarmState(1, watermark = F.NOW + F.DAY)), F.NOW, F.ZONE).state(1).watermark == F.NOW + F.DAY }

        // StoreMigration
        val old = F.store(F.alarm(1, 7, 0, days = Days.WEEKDAYS, uuid = ""), F.alarm(2, 8, 0, days = Days.EVERY_DAY, uuid = "BAD"),
            F.alarm(3, 9, 0, uuid = F.U3.uppercase()), F.alarm(4, 9, 0, days = Days.MON, uuid = F.U3),
            groups = listOf(AlarmGroup(id = 101, name = "g", uuid = "")))
        val g1 = StoreMigration.upgrade(old, F.NOW, F.gen(), from01 = true)
        T.test("migrate.uuids-valid") { (g1.alarms.map { it.uuid } + g1.groups.map { it.uuid }).all { Rules.uuidOk(it) && it == it.lowercase() } }
        T.test("migrate.uuids-unique") { (g1.alarms.map { it.uuid } + g1.groups.map { it.uuid }).let { it.size == it.toSet().size } }
        T.test("migrate.lowercased-kept") { g1.alarm(3)!!.uuid == F.U3 && g1.alarm(4)!!.uuid != F.U3 }
        T.test("migrate.skip-days-off-rule") { g1.alarm(1)!!.skipDaysOff && !g1.alarm(2)!!.skipDaysOff && !g1.alarm(3)!!.skipDaysOff && g1.alarm(4)!!.skipDaysOff }
        T.test("migrate.idempotent") { StoreMigration.upgrade(g1, F.NOW, F.gen()) == g1 }
        T.test("migrate.idempotent-from01") { StoreMigration.upgrade(g1, F.NOW, F.gen(), from01 = true) == g1 }
        T.test("migrate.not-from01-keeps-choice") { StoreMigration.upgrade(F.store(F.alarm(1, 7, 0, days = Days.WEEKDAYS)), F.NOW, F.gen()).alarm(1)!!.skipDaysOff == false }
        T.test("migrate.bad-generator-fallback") { StoreMigration.upgrade(old, F.NOW, { "same" }).alarms.map { it.uuid }.let { it.all { u -> Rules.uuidOk(u) } && it.toSet().size == it.size } }
        T.test("migrate.contract-3-arg") { StoreMigration.upgrade(StoreData(), F.NOW, F.gen()) == StoreData() }
        T.test("defaults.skip-rule") { Defaults.skipDaysOffFor(Days.WEEKDAYS) && Defaults.skipDaysOffFor(Days.MON or Days.WED) && !Defaults.skipDaysOffFor(0) && !Defaults.skipDaysOffFor(Days.EVERY_DAY) && !Defaults.skipDaysOffFor(Days.SAT) }
    }
}
