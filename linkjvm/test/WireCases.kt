package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.AlarmPatch
import com.lulabs.wakelu.backup.AlarmSpec
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Opt
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.link.CommandDecode
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.Ack

/* Inbound command decoding (PROTOCOL §4) + the outbound bodies. */
object WireCases {
    private fun dec(c: Map<String, Any?>, now: Long = F.NOW): CommandDecode {
        val r = LinkWire.decodeCommands(F.body(c), now, F.TODAY)
        return r.items.single()
    }

    private fun reason(c: Map<String, Any?>): String = (dec(c) as? CommandDecode.Bad)?.reason ?: "OK"

    private fun okChange(c: Map<String, Any?>): ExternalChange? = ((dec(c) as? CommandDecode.Ok)?.cmd?.change)

    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)

    fun run() {
        T.group = "wire"
        val good = F.cmd(F.cid(1), "aide", "full", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false))
        T.test("wire.ok.basic") {
            val c = (dec(good) as CommandDecode.Ok).cmd
            c.agent == "aide" && c.level == AgentLevel.FULL && c.requestId == "aide:r-${F.cid(1)}" && c.by == "agent:aide" &&
                c.change == ExternalChange.SetEnabled(F.U1, false, "aide:r-${F.cid(1)}")
        }
        T.test("wire.ok.uuid-lowercased") {
            okChange(F.cmd(F.cid(2), "aide", "full", ch("type" to "delete", "uuid" to F.U1.uppercase()))) == ExternalChange.Delete(F.U1, "aide:r-${F.cid(2)}")
        }
        // envelope refusals
        T.eq("wire.bad.id", reason(good + ("id" to "c_123")), "bad:id")
        T.test("wire.bad.id.no-ack-id") { (dec(good + ("id" to "x")) as CommandDecode.Bad).id == null }
        T.eq("wire.bad.by.missing-prefix", reason(good + ("by" to "aide")), "bad:by")
        T.eq("wire.bad.by.uppercase", reason(good + ("by" to "agent:Aide")), "bad:by")
        T.eq("wire.bad.requestId.other-agent", reason(good + ("requestId" to "opencode:x1")), "bad:requestId")
        T.eq("wire.bad.requestId.bare-prefix", reason(good + ("requestId" to "aide:")), "bad:requestId")
        T.eq("wire.bad.requestId.too-long", reason(good + ("requestId" to "aide:" + "a".repeat(60))), "bad:requestId")
        T.eq("wire.bad.requestId.space", reason(good + ("requestId" to "aide:a b")), "bad:requestId")
        T.eq("wire.bad.level", reason(good + ("level" to "admin")), "bad:level")
        T.eq("wire.bad.createdAt", reason(good + ("createdAt" to "yesterday")), "bad:createdAt")
        T.eq("wire.bad.expiresAt.before", reason(good + ("expiresAt" to F.NOW - 120_000)), "bad:expiresAt")
        T.eq("wire.expired", reason(good + ("createdAt" to F.NOW - 13 * F.HOUR) + ("expiresAt" to F.NOW - F.HOUR)), "expired")
        T.eq("wire.bad.change.missing", reason(good - "change"), "bad:change")
        T.eq("wire.bad.type", reason(good + ("change" to ch("type" to "format_phone"))), "bad:type")
        T.test("wire.bad.keeps-agent-and-action") {
            val b = dec(good + ("level" to "admin")) as CommandDecode.Bad
            b.agent == "aide" && b.requestId == "aide:r-${F.cid(1)}" && b.alarmUuid == F.U1 && b.action == com.lulabs.wakelu.backup.ChangeAction.DISABLE
        }
        // change refusals
        fun cr(change: Map<String, Any?>) = reason(F.cmd(F.cid(9), "aide", "full", change))
        T.eq("wire.change.unknown-field", cr(ch("type" to "delete", "uuid" to F.U1, "force" to true)), "bad:field:force")
        T.eq("wire.change.add.uuid-field", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "uuid" to F.U1)), "bad:field:uuid")
        T.eq("wire.change.bad-uuid", cr(ch("type" to "delete", "uuid" to "1234")), "bad:uuid")
        T.eq("wire.change.uuid-no-dashes", cr(ch("type" to "delete", "uuid" to F.U1.replace("-", ""))), "bad:uuid")
        T.eq("wire.change.hour", cr(ch("type" to "add", "hour" to 24L, "minute" to 0L)), "bad:hour")
        T.eq("wire.change.hour-float", cr(ch("type" to "add", "hour" to 7.5, "minute" to 0L)), "bad:hour")
        T.eq("wire.change.hour-missing", cr(ch("type" to "add", "minute" to 0L)), "bad:hour")
        T.eq("wire.change.minute", cr(ch("type" to "add", "hour" to 7L, "minute" to 60L)), "bad:minute")
        T.eq("wire.change.days-name", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "days" to listOf("monday"))), "bad:days")
        T.eq("wire.change.days-dup", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "days" to listOf("mon", "mon"))), "bad:days")
        T.eq("wire.change.days-int", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "days" to 31L)), "bad:days")
        T.eq("wire.change.date+days", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "days" to listOf("mon"), "date" to "2026-11-10")), "bad:date")
        T.eq("wire.change.date-past", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "date" to "2026-11-01")), "bad:date")
        T.eq("wire.change.date-far", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "date" to "2028-01-01")), "bad:date")
        T.eq("wire.change.date-format", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "date" to "11/10/2026")), "bad:date")
        T.eq("wire.change.date-invalid", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "date" to "2026-02-30")), "bad:date")
        T.eq("wire.change.label-long", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "label" to "x".repeat(41))), "bad:label")
        T.eq("wire.change.label-bidi", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "label" to "Gym\u202Eevil")), "bad:label")
        T.eq("wire.change.label-newline", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "label" to "a\nb")), "bad:label")
        T.eq("wire.change.sound-uri", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "sound" to "content://evil/1")), "bad:sound")
        T.eq("wire.change.sound-path", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "sound" to "/sdcard/x.mp3")), "bad:sound")
        T.eq("wire.change.volume", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "volume" to 101L)), "bad:volume")
        T.eq("wire.change.series-shape", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "series" to ch("intervalMin" to 5L))), "bad:series")
        T.eq("wire.change.series-extra", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "series" to ch("intervalMin" to 5L, "count" to 3L, "x" to 1L))), "bad:series")
        T.eq("wire.change.wake", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "wakeCheckMin" to 4L)), "bad:wakeCheckMin")
        T.eq("wire.change.group", cr(ch("type" to "add", "hour" to 7L, "minute" to 0L, "groupUuid" to "work")), "forbidden:group")   // L7 (R2-5)
        T.eq("wire.change.edit.no-patch", cr(ch("type" to "edit", "uuid" to F.U1)), "bad:patch")
        T.eq("wire.change.edit.empty-patch", cr(ch("type" to "edit", "uuid" to F.U1, "patch" to ch())), "bad:patch-empty")
        T.eq("wire.change.edit.enabled-in-patch", cr(ch("type" to "edit", "uuid" to F.U1, "patch" to ch("enabled" to false))), "bad:field:enabled")
        T.eq("wire.change.edit.null-hour", cr(ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to null))), "bad:hour")
        T.eq("wire.change.edit.null-label", cr(ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to null))), "bad:label")
        T.eq("wire.change.set_enabled.missing", cr(ch("type" to "set_enabled", "uuid" to F.U1)), "bad:enabled")
        T.eq("wire.change.set_enabled.string", cr(ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to "false")), "bad:enabled")
        T.eq("wire.change.pause.missing-until", cr(ch("type" to "pause_until", "uuid" to F.U1)), "bad:until")
        T.eq("wire.change.range.reversed", cr(ch("type" to "days_off_add", "from" to "2026-11-20", "to" to "2026-11-19")), "bad:range")
        T.eq("wire.change.range.too-long", cr(ch("type" to "days_off_add", "from" to "2026-11-20", "to" to "2027-11-30")), "bad:range")
        T.eq("wire.change.range.missing-to", cr(ch("type" to "days_off_remove", "from" to "2026-11-20")), "bad:to")
        // accepted shapes
        T.test("wire.ok.add-full") {
            val c = okChange(F.cmd(F.cid(10), "claude-code", "edit_own", ch("type" to "add", "hour" to 6L, "minute" to 45L,
                "days" to listOf("mon", "wed", "fri"), "label" to "  Gym  ", "series" to ch("intervalMin" to 5L, "count" to 3L),
                "sound" to "", "volume" to 40L, "groupUuid" to ""))) as ExternalChange.Add   // L7 (R2-5): only "" (no group) decodes
            val s = c.spec
            s.hour == 6 && s.minute == 45 && s.days == (Days.MON or Days.WED or Days.FRI) && s.label == "Gym" &&
                s.series == Series(5, 3, Series.REPEAT) && s.volume == 40 && s.groupUuid == "" && s.uuid == ""
        }
        T.test("wire.ok.pause-null") { okChange(F.cmd(F.cid(11), "aide", "full", ch("type" to "pause_until", "uuid" to F.U1, "until" to null))) == ExternalChange.PauseUntil(F.U1, null, "aide:r-${F.cid(11)}") }
        T.test("wire.ok.edit-null-date-series") {
            val e = okChange(F.cmd(F.cid(12), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("date" to null, "series" to null)))) as ExternalChange.Edit
            e.patch.date == Opt<java.time.LocalDate>(null) && e.patch.series == Opt<Series>(null) && e.patch.hour == null
        }
        T.test("wire.ok.date-yesterday-allowed") { okChange(F.cmd(F.cid(13), "aide", "full", ch("type" to "add", "hour" to 7L, "minute" to 0L, "date" to "2026-11-07"))) != null }
        // batch shape
        T.test("wire.batch.bare-array") { LinkWire.decodeCommands(LinkJson.write(listOf(good)), F.NOW, F.TODAY).items.size == 1 }
        T.test("wire.batch.not-json") { LinkWire.decodeCommands("<html>", F.NOW, F.TODAY).error?.startsWith("json:") == true }
        T.test("wire.batch.shape") { LinkWire.decodeCommands("{\"x\":1}", F.NOW, F.TODAY).error == "shape" }
        T.test("wire.batch.non-object-item") { (LinkWire.decodeCommands("{\"commands\":[1]}", F.NOW, F.TODAY).items.single() as CommandDecode.Bad).reason == "bad:shape" }
        T.test("wire.batch.truncated-at-100") {
            val r = LinkWire.decodeCommands(LinkJson.write(linkedMapOf("commands" to (1..101).map { F.cmd(F.cid(it), "aide", "full", ch("type" to "skip_next", "uuid" to F.U1)) })), F.NOW, F.TODAY)
            r.items.size == 100 && r.truncated
        }
        T.test("wire.batch.dup-key-rejected") { LinkWire.decodeCommands("{\"commands\":[],\"commands\":[]}", F.NOW, F.TODAY).error != null }
        // round trip encodeChange -> decodeChange
        val samples = listOf<ExternalChange>(
            ExternalChange.Add(AlarmSpec(7, 5, Days.WEEKDAYS, null, "Work", Series(10, 3, Series.REPEAT), true, true, "builtin:bright", 55, false, 5, 3, 30, 5, 10, ""), "aide:a"),   // L7 (R2-5): a group on a Link add is refused
        // (wire.change.group), so the full-fields sample carries no group
            ExternalChange.Add(AlarmSpec(23, 59, 0, F.TODAY.plusDays(3)), "aide:b"),
            ExternalChange.Edit(F.U1, AlarmPatch(hour = 6, minute = 15, label = "Early"), "aide:c"),
            ExternalChange.Edit(F.U1, AlarmPatch(date = Opt(null), series = Opt(Series(60, 4, Series.HOURLY)), groupUuid = ""), "aide:d"),
            ExternalChange.SetEnabled(F.U1, true, "aide:e"), ExternalChange.SkipNext(F.U1, "aide:f"), ExternalChange.CancelSkip(F.U1, "aide:g"),
            ExternalChange.PauseUntil(F.U1, F.TODAY.plusDays(7), "aide:h"), ExternalChange.PauseUntil(F.U1, null, "aide:i"),
            ExternalChange.Delete(F.U1, "aide:j"), ExternalChange.DaysOffAdd(DayRange(F.TODAY.plusDays(10), F.TODAY.plusDays(12)), "aide:k"),
            ExternalChange.DaysOffRemove(DayRange(F.TODAY.plusDays(10), F.TODAY.plusDays(10)), "aide:l"),
        )
        for ((i, c) in samples.withIndex()) T.test("wire.roundtrip.$i") {
            val json = LinkJson.write(LinkWire.encodeChange(c))
            (LinkWire.decodeChangeJson(json, c.requestId, F.TODAY) as? LinkWire.Dec.Ok)?.change == c
        }
        // outbound bodies
        T.eq("wire.ack.body", LinkWire.encodeAck(Ack(F.cid(1), Ack.REJECTED, "forbidden:level", F.U1)),
            "{\"status\":\"rejected\",\"reason\":\"forbidden:level\",\"alarmUuid\":\"${F.U1}\",\"after\":null}")
        T.eq("wire.register.body", LinkWire.encodeRegister(), "{\"linkVersion\":1}")
        T.eq("wire.pushtoken.null", LinkWire.encodePushToken(null), "{\"token\":null}")
        T.eq("wire.level.body", LinkWire.encodeLevel(AgentLevel.EDIT_OWN), "{\"level\":\"edit_own\"}")
        val key43 = "A".repeat(40) + "_-9"
        T.test("wire.register.ok") { LinkWire.decodeRegister("{\"deviceId\":\"0123456789abcdef\",\"deviceKey\":\"$key43\"}") == LinkWire.Registered("0123456789abcdef", key43) }
        T.test("wire.register.bad-id") { LinkWire.decodeRegister("{\"deviceId\":\"0123\",\"deviceKey\":\"$key43\"}") == null }
        T.test("wire.register.bad-key") { LinkWire.decodeRegister("{\"deviceId\":\"0123456789abcdef\",\"deviceKey\":\"short\"}") == null }
        T.test("wire.agents.array") {
            val l = LinkWire.decodeAgents("[{\"name\":\"aide\",\"clientId\":\"abc12345.access\",\"level\":\"full\",\"lastSeenAt\":5,\"revoked\":false,\"setupKeyAvailable\":true}," +
                "{\"name\":\"main-server\",\"level\":\"edit_own\"},{\"name\":\"BAD\",\"level\":\"full\"},{\"name\":\"x\",\"level\":\"root\"}]")!!
            l.size == 2 && l[0].setupKeyAvailable && l[0].lastSeenAt == 5L && l[1].level == AgentLevel.EDIT_OWN && l[1].clientId == ""
        }
        T.test("wire.agents.object") { LinkWire.decodeAgents("{\"agents\":[{\"name\":\"qa\",\"level\":\"full\"}]}")?.single()?.name == "qa" }
        T.test("wire.agents.garbage") { LinkWire.decodeAgents("<html>") == null }
        T.test("wire.setupkey.ok") { LinkWire.decodeSetupKey("{\"clientId\":\"abcdefgh.access\",\"clientSecret\":\"0123456789abcdef0123\"}") != null }
        T.test("wire.setupkey.short") { LinkWire.decodeSetupKey("{\"clientId\":\"abcdefgh.access\",\"clientSecret\":\"short\"}") == null }
        T.eq("wire.error.error", LinkWire.decodeErrorCode("{\"error\":\"revoked\"}"), "revoked")
        T.eq("wire.error.code", LinkWire.decodeErrorCode("{\"code\":\"replaced\"}"), "replaced")
        T.eq("wire.error.unsafe", LinkWire.decodeErrorCode("{\"error\":\"<script>\"}"), null)
        T.eq("wire.sanitizeBy.app", LinkWire.sanitizeBy("app:com.secret.pkg"), "app")
        T.eq("wire.sanitizeBy.agent", LinkWire.sanitizeBy("agent:aide"), "agent:aide")
        T.eq("wire.sanitizeBy.weird", LinkWire.sanitizeBy("agent:Bad Name"), "other")
        T.eq("wire.sanitizeSound.uri", LinkWire.sanitizeSound("content://media/x"), "custom")
        T.eq("wire.sanitizeSound.builtin", LinkWire.sanitizeSound("builtin:bright"), "builtin:bright")
        T.eq("wire.ackStatusOfDup", LinkWire.ackStatusOfDup("dup:NEEDS_APPROVAL"), Ack.NEEDS_APPROVAL)
        server()
        ackSafety()
    }

    /** The live server's exact command shapes (server/src/tools.js alarm_add / alarm_edit / days_off_*, read Nov 8). */
    private fun server() {
        fun rid(n: Int) = "aide:r-${F.cid(n)}"
        fun ok(n: Int, change: Map<String, Any?>) = okChange(F.cmd(F.cid(n), "aide", "full", change))
        val add = ch("type" to "add", "hour" to 6L, "minute" to 30L, "days" to emptyList<Any?>(), "date" to null, "label" to "",
            "enabled" to true, "series" to null, "skipDaysOff" to null, "sound" to null, "volume" to null, "vibrate" to null,
            "snoozeMin" to null, "snoozeMax" to null, "gradualSec" to null, "wakeCheckMin" to 0L, "sunriseMin" to 0L, "groupUuid" to "")
        T.eq("wire.server.add-minimal", ok(70, add), ExternalChange.Add(AlarmSpec(6, 30), rid(70)))
        val full = add + ("days" to listOf("mon", "tue", "wed", "thu", "fri")) + ("label" to "Work") +
            ("series" to ch("style" to "repeat", "intervalMin" to 10L, "count" to 3L)) + ("skipDaysOff" to true) + ("sound" to "builtin:bright") +
            ("volume" to 55L) + ("vibrate" to false) + ("snoozeMin" to 5L) + ("snoozeMax" to -1L) + ("gradualSec" to 30L) +
            ("wakeCheckMin" to 5L) + ("sunriseMin" to 10L)
        T.eq("wire.server.add-full", ok(71, full), ExternalChange.Add(AlarmSpec(6, 30, Days.WEEKDAYS, null, "Work", Series(10, 3, Series.REPEAT), true, true,
            "builtin:bright", 55, false, 5, -1, 30, 5, 10, ""), rid(71)))
        T.eq("wire.server.add-hourly", (ok(72, add + ("series" to ch("style" to "hourly", "intervalMin" to 60L, "count" to 4L))) as? ExternalChange.Add)?.spec?.series,
            Series(60, 4, Series.HOURLY))
        T.eq("wire.server.add-one-off", (ok(73, add + ("date" to "2026-11-20")) as? ExternalChange.Add)?.spec?.date, F.TODAY.plusDays(12))
        T.eq("wire.server.add-disabled", (ok(74, add + ("enabled" to false)) as? ExternalChange.Add)?.spec?.enabled, false)
        T.eq("wire.server.add-uri-sound", reason(F.cmd(F.cid(75), "aide", "full", add + ("sound" to "content://media/1"))), "bad:sound")
        T.eq("wire.server.add-long-label", reason(F.cmd(F.cid(76), "aide", "full", add + ("label" to "x".repeat(41)))), "bad:label")
        T.eq("wire.server.add-label-40", (ok(77, add + ("label" to "y".repeat(40))) as? ExternalChange.Add)?.spec?.label, "y".repeat(40))
        fun edit(n: Int, patch: Map<String, Any?>) = ok(n, ch("type" to "edit", "uuid" to F.U1, "patch" to patch))
        T.eq("wire.server.edit-time-days", edit(78, ch("hour" to 7L, "minute" to 15L, "days" to listOf("sat", "sun"))),
            ExternalChange.Edit(F.U1, AlarmPatch(hour = 7, minute = 15, days = Days.WEEKEND), rid(78)))
        T.eq("wire.server.edit-clear-date", edit(79, ch("date" to null)), ExternalChange.Edit(F.U1, AlarmPatch(date = Opt(null)), rid(79)))
        T.eq("wire.server.edit-clear-series", edit(80, ch("series" to null)), ExternalChange.Edit(F.U1, AlarmPatch(series = Opt(null)), rid(80)))
        T.eq("wire.server.edit-settings", edit(81, ch("label" to "Gym", "volume" to 40L, "snoozeMax" to -1L, "sunriseMin" to 30L)),
            ExternalChange.Edit(F.U1, AlarmPatch(label = "Gym", volume = 40, snoozeMax = -1, sunriseMin = 30), rid(81)))
        // server schema allows snoozeMax 0; the 0.2 data layer (Rules.snoozeMaxOk) allows -1 or 1..10 -> a precise refusal
        T.eq("wire.server.snoozeMax-0", reason(F.cmd(F.cid(86), "aide", "full", add + ("snoozeMax" to 0L))), "bad:snoozeMax")
        T.eq("wire.server.edit-null-hour", reason(F.cmd(F.cid(82), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to null)))), "bad:hour")
        T.eq("wire.server.cancel-skip", ok(83, ch("type" to "cancel_skip", "uuid" to F.U1)), ExternalChange.CancelSkip(F.U1, rid(83)))
        T.eq("wire.server.resume", ok(84, ch("type" to "pause_until", "uuid" to F.U1, "until" to null)), ExternalChange.PauseUntil(F.U1, null, rid(84)))
        T.eq("wire.server.days-off", ok(85, ch("type" to "days_off_add", "from" to "2026-11-27", "to" to "2026-11-27")),
            ExternalChange.DaysOffAdd(DayRange(F.TODAY.plusDays(19), F.TODAY.plusDays(19)), rid(85)))
    }

    /** Every ack must pass server/src/commands.js's checks, or the server answers 400 and the ack is re-sent forever. */
    private fun ackSafety() {
        val rx = Regex("[A-Za-z0-9._:\\- ]{0,80}")
        val reasons = listOf(com.lulabs.wakelu.link.AgentPolicy.R_LEVEL, com.lulabs.wakelu.link.AgentPolicy.R_GUARD, com.lulabs.wakelu.link.AgentPolicy.R_NOT_OWN,
            com.lulabs.wakelu.link.AgentPolicy.R_DAYS_OFF, com.lulabs.wakelu.link.AgentPolicy.R_UNKNOWN, com.lulabs.wakelu.link.SyncPlan.R_DENIED,
            com.lulabs.wakelu.link.SyncPlan.R_APPROVAL_EXPIRED, com.lulabs.wakelu.link.SyncPlan.R_LINK_OFF, com.lulabs.wakelu.link.SyncPlan.R_BUSY,
            com.lulabs.wakelu.link.SyncPlan.R_GUARD_EXTERNAL, "expired", "bad:field:patch.x", "dup:APPLIED", "internal:IllegalStateException")
        T.check("wire.ack.reasons-server-safe", reasons.all { rx.matches(it) }) { reasons.filter { !rx.matches(it) }.toString() }
        fun body(a: Ack) = LinkJson.parseObject(LinkWire.encodeAck(a))!!
        T.eq("wire.ack.keys", body(Ack(F.cid(1), Ack.APPLIED, "", F.U1, linkedMapOf("hour" to 7L))).keys, setOf("status", "reason", "alarmUuid", "after"))
        T.eq("wire.ack.reason-sanitized", body(Ack(F.cid(1), Ack.REJECTED, "bad:field:é<x>\n", F.U1))["reason"], "bad:field:__x__")
        T.eq("wire.ack.reason-capped", (body(Ack(F.cid(1), Ack.REJECTED, "r".repeat(200), F.U1))["reason"] as String).length, 80)
        T.eq("wire.ack.bad-uuid-blanked", body(Ack(F.cid(1), Ack.REJECTED, "x", "not a uuid!"))["alarmUuid"], "")
        val huge = linkedMapOf<String, Any?>("label" to "z".repeat(9000))
        T.eq("wire.ack.after-too-big-dropped", body(Ack(F.cid(1), Ack.APPLIED, "", F.U1, huge))["after"], null)
        T.check("wire.ack.status-values", listOf(Ack.APPLIED, Ack.REJECTED, Ack.NEEDS_APPROVAL).all { it in setOf("applied", "rejected", "needs_approval") })
    }
}
