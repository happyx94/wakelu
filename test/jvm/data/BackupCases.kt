package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate
import java.time.ZonedDateTime

/* Backup.fromStore / encode / decode. */
object BackupCases {
    fun errCode(s: String): DecodeError? = (Backup.decode(s) as? Decoded.Err)?.code
    fun okDoc(s: String): Decoded.Ok? = Backup.decode(s) as? Decoded.Ok
    const val HEAD = "{\"format\":\"wakelu.backup\",\"version\":1"
    fun alarmsDoc(vararg alarms: String, groups: String = "[]") = "$HEAD,\"groups\":$groups,\"alarms\":[${alarms.joinToString(",")}]}"

    fun run() {
        // --- decode errors
        T.eq("decode.err.empty", errCode(""), DecodeError.EMPTY)
        T.eq("decode.err.blank", errCode("  \n "), DecodeError.EMPTY)
        T.eq("decode.err.bom-only", errCode("\uFEFF"), DecodeError.EMPTY)
        T.eq("decode.err.too-big", errCode("\"" + "x".repeat(Backup.MAX_BYTES) + "\""), DecodeError.TOO_BIG)
        T.eq("decode.err.too-big-multibyte", errCode("\"" + "é".repeat(Backup.MAX_BYTES / 2 + 1) + "\""), DecodeError.TOO_BIG)
        T.eq("decode.err.not-json", errCode("{nope"), DecodeError.NOT_JSON)
        T.eq("decode.err.not-json-trailing", errCode("$HEAD} x"), DecodeError.NOT_JSON)
        T.eq("decode.err.array-top", errCode("[]"), DecodeError.NOT_WAKELU)
        T.eq("decode.err.string-top", errCode("\"wakelu.backup\""), DecodeError.NOT_WAKELU)
        T.eq("decode.err.no-format", errCode("{\"version\":1}"), DecodeError.NOT_WAKELU)
        T.eq("decode.err.wrong-format", errCode("{\"format\":\"wakelu.changes\",\"version\":1}"), DecodeError.NOT_WAKELU)
        T.eq("decode.err.format-case", errCode("{\"format\":\"Wakelu.Backup\",\"version\":1}"), DecodeError.NOT_WAKELU)
        T.eq("decode.err.too-new", errCode("{\"format\":\"wakelu.backup\",\"version\":3}"), DecodeError.TOO_NEW)
        T.eq("decode.err.version-0", errCode("{\"format\":\"wakelu.backup\",\"version\":0}"), DecodeError.BROKEN)
        T.eq("decode.err.version-str", errCode("{\"format\":\"wakelu.backup\",\"version\":\"1\"}"), DecodeError.BROKEN)
        T.eq("decode.err.version-missing", errCode("{\"format\":\"wakelu.backup\"}"), DecodeError.BROKEN)
        T.eq("decode.err.version-float", errCode("{\"format\":\"wakelu.backup\",\"version\":1.5}"), DecodeError.BROKEN)
        T.eq("decode.err.alarms-object", errCode("$HEAD,\"alarms\":{}}"), DecodeError.BROKEN)
        T.eq("decode.err.groups-string", errCode("$HEAD,\"alarms\":[],\"groups\":\"x\"}"), DecodeError.BROKEN)
        T.eq("decode.err.daysoff-array", errCode("$HEAD,\"daysOff\":[]}"), DecodeError.BROKEN)
        T.eq("decode.err.settings-number", errCode("$HEAD,\"settings\":3}"), DecodeError.BROKEN)
        T.eq("decode.err.dup-key", errCode("$HEAD,\"version\":1}"), DecodeError.NOT_JSON)
        T.test("decode.ok.bom") { okDoc("\uFEFF$HEAD}") != null }
        T.test("decode.ok.minimal-no-sections") { okDoc("$HEAD}")!!.doc.sections.isEmpty() }
        T.test("decode.ok.null-sections-absent") { okDoc("$HEAD,\"alarms\":null,\"daysOff\":null,\"settings\":null}")!!.doc.sections.isEmpty() }
        T.test("decode.ok.unknown-keys-ignored") { okDoc("$HEAD,\"future\":{\"x\":[1]},\"alarms\":[]}")!!.doc.sections == setOf(Section.ALARMS) }

        // --- alarm robustness
        val good = "{\"uuid\":\"${F.U1}\",\"hour\":7,\"minute\":30,\"days\":31,\"enabled\":true,\"label\":\"Work\"}"
        T.test("decode.alarm.minimal") { okDoc(alarmsDoc(good))!!.doc.alarms.single().let { it.hour == 7 && it.minute == 30 && it.days == 31 && it.label == "Work" && it.id == 0L } }
        T.test("decode.alarm.defaults") { okDoc(alarmsDoc("{\"hour\":7,\"minute\":0}"))!!.doc.alarms.single().let { it.volume == 70 && it.vibrate && it.snoozeMin == 5 && it.enabled } }
        T.test("decode.alarm.bad-hour-dropped") { okDoc(alarmsDoc("{\"hour\":24,\"minute\":0}", good))!!.let { it.doc.alarms.size == 1 && it.warnings.isNotEmpty() } }
        T.test("decode.alarm.missing-hour-dropped") { okDoc(alarmsDoc("{\"minute\":0}"))!!.doc.alarms.isEmpty() }
        T.test("decode.alarm.bad-minute-dropped") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":60}"))!!.doc.alarms.isEmpty() }
        T.test("decode.alarm.bad-days-dropped") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"days\":128}"))!!.doc.alarms.isEmpty() }
        T.test("decode.alarm.string-hour-dropped") { okDoc(alarmsDoc("{\"hour\":\"7\",\"minute\":0}"))!!.doc.alarms.isEmpty() }
        T.test("decode.alarm.bad-date-oneoff-dropped") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"date\":\"2026-13-01\"}"))!!.doc.alarms.isEmpty() }
        T.test("decode.alarm.date-on-repeating-ignored") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"days\":3,\"date\":\"2026-12-01\"}"))!!.let { it.doc.alarms.single().date == null && it.warnings.isNotEmpty() } }
        T.test("decode.alarm.not-object-dropped") { okDoc(alarmsDoc("7", "null", "[]", good))!!.doc.alarms.size == 1 }
        T.test("decode.alarm.bad-volume-default") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"volume\":101}"))!!.let { it.doc.alarms.single().volume == 70 && it.warnings.isNotEmpty() } }
        T.test("decode.alarm.bad-snooze-default") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"snoozeMax\":0}"))!!.doc.alarms.single().snoozeMax == 3 }
        T.test("decode.alarm.label-truncated") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"label\":\"${"x".repeat(60)}\"}"))!!.doc.alarms.single().label.length == 40 }
        T.test("decode.alarm.label-control-repaired") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"label\":\"a\\u0007b\\u202Ec\"}"))!!.doc.alarms.single().label.none { Rules.badChar(it) } }
        T.test("decode.alarm.bad-series-null") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"series\":{\"style\":\"repeat\",\"intervalMin\":0,\"count\":3}}"))!!.doc.alarms.single().series == null }
        T.test("decode.alarm.series-hourly") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"series\":{\"style\":\"hourly\",\"intervalMin\":180,\"count\":3}}"))!!.doc.alarms.single().series == Series(180, 3, Series.HOURLY) }
        T.test("decode.alarm.uuid-missing-derived") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0}"))!!.doc.alarms.single().uuid.let { Rules.uuidOk(it) } }
        T.test("decode.alarm.uuid-upper-normalized") { okDoc(alarmsDoc("{\"uuid\":\"${F.U1.uppercase()}\",\"hour\":1,\"minute\":0}"))!!.doc.alarms.single().uuid == F.U1 }
        T.test("decode.alarm.uuid-dup-reassigned") { okDoc(alarmsDoc(good, good))!!.doc.alarms.map { it.uuid }.toSet().size == 2 }
        T.test("decode.alarm.uuid-derived-stable") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0}"))!!.doc.alarms[0].uuid == okDoc(alarmsDoc("{\"hour\":1,\"minute\":0}"))!!.doc.alarms[0].uuid }
        T.test("decode.alarm.bad-by-user") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"createdBy\":\"root; drop\"}"))!!.doc.alarms.single().createdBy == "user" }
        T.test("decode.alarm.agent-by-kept") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"createdBy\":\"agent:alpha\"}"))!!.doc.alarms.single().createdBy == "agent:alpha" }
        T.test("decode.alarm.runtime-ignored") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"id\":55,\"groupId\":9,\"armedAt\":99,\"isTest\":true}"))!!.doc.alarms.single().let { it.id == 0L && it.groupId == 0L && it.armedAt == 0L && !it.isTest } }
        T.test("decode.group.ref") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"uuid\":\"${F.U1}\",\"groupUuid\":\"${F.G1}\"}", groups = "[{\"uuid\":\"${F.G1}\",\"name\":\"Work\"}]"))!!.doc.groupUuidOf[F.U1] == F.G1 }
        T.test("decode.group.unknown-ref") { okDoc(alarmsDoc("{\"hour\":1,\"minute\":0,\"uuid\":\"${F.U1}\",\"groupUuid\":\"${F.G2}\"}"))!!.let { it.doc.groupUuidOf.isEmpty() && it.warnings.any { w -> "groupUuid" in w } } }
        T.test("decode.cap.alarms") { okDoc(alarmsDoc(*Array(Backup.MAX_ALARMS + 5) { "{\"hour\":1,\"minute\":0}" }))!!.doc.alarms.size == Backup.MAX_ALARMS }

        // --- days off / settings
        val dOff = "$HEAD,\"daysOff\":{\"usHolidays\":true,\"holidays\":[\"us.labor\",\"BAD KEY\"],\"ranges\":[{\"start\":\"2026-12-24\",\"end\":\"2026-12-26\",\"note\":\"Trip\"},{\"start\":\"2026-12-30\",\"end\":\"2026-12-29\"}],\"workdays\":[\"2026-11-27\",\"nope\"]}}"
        T.test("decode.daysoff.parsed") { okDoc(dOff)!!.doc.daysOff!!.let { it.usHolidays && it.holidays == setOf("us.labor") && it.ranges == listOf(DayRange(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26), "Trip")) && it.workdays == setOf(LocalDate.of(2026, 11, 27)) } }
        T.test("decode.daysoff.section") { okDoc(dOff)!!.doc.sections == setOf(Section.DAYS_OFF) }
        T.test("decode.daysoff.missing-holidays-default") { okDoc("$HEAD,\"daysOff\":{}}")!!.doc.daysOff == DaysOffCalendar() }
        T.test("decode.settings.health-ack-ignored") { okDoc("$HEAD,\"settings\":{\"healthAck\":[\"x\"],\"ringMinutes\":20}}")!!.doc.settings!!.let { it.healthAck.isEmpty() && it.ringMinutes == 20 } }
        T.test("decode.settings.bad-range-default") { okDoc("$HEAD,\"settings\":{\"ringMinutes\":0,\"themeMode\":9}}")!!.doc.settings!!.let { it.ringMinutes == 10 && it.themeMode == 0 } }

        // --- fromStore + encode
        val st = F.base().withAlarm(Alarm(id = 9, hour = 3, minute = 0, isTest = true, uuid = F.u(9)))
            .copy(settings = com.lulabs.wakelu.data.AppSettings(healthAck = setOf("xiaomi.autostart")))
        val doc = Backup.fromStore(st, F.NOW, F.ZONE, "0.2.0", 20)
        T.test("fromstore.no-test") { doc.alarms.none { it.uuid == F.u(9) } && doc.alarms.size == 4 }
        T.test("fromstore.ids-zero") { doc.alarms.all { it.id == 0L && it.groupId == 0L && it.armedAt == 0L } && doc.groups.all { it.id == 0L } }
        T.test("fromstore.sections-all") { doc.sections == Backup.ALL }
        T.test("fromstore.health-ack-empty") { doc.settings!!.healthAck.isEmpty() }
        val text = Backup.encode(doc)
        T.test("encode.no-health-ack") { "healthAck" !in text && "xiaomi" !in text }
        T.test("encode.no-runtime") { listOf("watermark", "snoozeUntil", "snoozeCount", "\"active\"", "lastTest", "upcomingHidden", "nextId", "isTest", "\"id\"", "\"groupId\"", "armedAt").none { it in text } }
        T.test("encode.ends-newline") { text.endsWith("}\n") }
        T.test("encode.key-order") { text.indexOf("\"format\"") < text.indexOf("\"version\"") && text.indexOf("\"groups\"") < text.indexOf("\"alarms\"") && text.indexOf("\"alarms\"") < text.indexOf("\"daysOff\"") && text.indexOf("\"daysOff\"") < text.indexOf("\"settings\"") }
        T.test("encode.deterministic") { text == Backup.encode(Backup.fromStore(st, F.NOW, F.ZONE, "0.2.0", 20)) }
        T.test("encode.decode-same-doc") { okDoc(text)!!.let { it.warnings.isEmpty() && it.doc == doc } }
        T.test("encode.compact-decodes") { okDoc(Backup.encode(doc, pretty = false))!!.doc == doc }
        T.test("fromstore.sync-sections") { Backup.encode(Backup.fromStore(st, F.NOW, F.ZONE, "0.2.0", 20, Backup.SYNC)).let { "\"settings\"" !in it && "\"daysOff\"" in it } }
        T.test("fromstore.days-off-only") { Backup.fromStore(st, F.NOW, F.ZONE, "x", 1, setOf(Section.DAYS_OFF)).let { it.alarms.isEmpty() && it.groups.isEmpty() && it.daysOff != null } }
        val dateless = F.store(F.alarm(1, 9, 0).copy(armedAt = F.NOW - 60_000)) // armed 9:59, 9:00 one-off -> tomorrow
        T.test("fromstore.dateless-oneoff-dated") { Backup.fromStore(dateless, F.NOW, F.ZONE, "x", 1).alarms.single().date == F.TODAY.plusDays(1) }
        val passed = F.store(F.alarm(1, 9, 0)).withState(AlarmState(alarmId = 1, watermark = F.NOW + 2 * F.DAY))
        T.test("fromstore.dateless-no-pending-off") { Backup.fromStore(passed, F.NOW, F.ZONE, "x", 1).alarms.single().let { !it.enabled && it.date == null } }
        val pin = ZonedDateTime.of(2026, 11, 8, 9, 50, 0, 0, F.ZONE).toInstant().toEpochMilli()
        val snoozed = F.store(F.alarm(1, 9, 50).copy(armedAt = F.NOW - 2 * F.HOUR))
            .withState(AlarmState(alarmId = 1, watermark = F.NOW - 60_000, snoozeUntil = F.NOW + 300_000, snoozeOccurrence = pin, snoozeCount = 1))
        T.test("fromstore.snoozed-oneoff-dated-today") { Backup.fromStore(snoozed, F.NOW, F.ZONE, "x", 1).alarms.single().date == F.TODAY }
        val pinless = snoozed.withState(snoozed.state(1).copy(snoozeOccurrence = 0))
        T.test("fromstore.snooze-no-pin-not-1970") { Backup.fromStore(pinless, F.NOW, F.ZONE, "x", 1).alarms.single().date == F.TODAY }
        T.test("fromstore.snoozed-oneoff-restores-off") {
            val doc = Backup.fromStore(snoozed, F.NOW, F.ZONE, "x", 1)
            Restore.apply(com.lulabs.wakelu.data.StoreData(), doc, RestoreMode.REPLACE, F.NOW, F.ZONE, F.gen()).second.restoredOff == 1
        }
        T.test("fromstore.group-map") { doc.groupUuidOf.isEmpty() && Backup.fromStore(F.base().withAlarm(F.alarm(5, 5, 0, days = Days.WEEKDAYS, groupId = 101)), F.NOW, F.ZONE, "x", 1).groupUuidOf == mapOf(F.u(5) to F.G1) }
        T.test("fromstore.empty-uuid-derived") { Backup.fromStore(F.store(F.alarm(1, 7, 0, days = 1, uuid = "")), F.NOW, F.ZONE, "x", 1).alarms.single().uuid.let { Rules.uuidOk(it) } }
        T.test("fromstore.bad-range-filtered") { Backup.fromStore(st.withDaysOff(DaysOffCalendar(ranges = listOf(DayRange(F.TODAY, F.TODAY.minusDays(1))))), F.NOW, F.ZONE, "x", 1).daysOff!!.ranges.isEmpty() }
    }
}
