package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.link.Ack
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentTable
import com.lulabs.wakelu.link.ApprovalLine
import com.lulabs.wakelu.link.CommandDecode
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkCopy.Detail
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkHttp.Outcome
import com.lulabs.wakelu.link.LinkIds
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStateJson
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PendingApproval
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.Reassert
import com.lulabs.wakelu.link.Registration
import com.lulabs.wakelu.link.Resume
import com.lulabs.wakelu.link.SyncPlan
import java.io.File
import java.time.ZonedDateTime

/*
 * Lane L7 (Link 0.3.0, PROTOCOL v1.5.1 phone side, Nov 9 2026): the docs-D2 fixes 1-5 and the security re-review v1.5
 * items R2-1 / R2-5 / R2-2(4) / R2-8 / R2-10 / R2-11. Pure cases through the real decode + plan path (FakeEnv), plus
 * structural checks of the Android-layer sources snapshotted as text by jvm/tools/snap_android_src.sh.
 */
object L7Cases {
    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)
    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, F.TODAY).items, st, env)

    private val ON = LinkState(enabled = true, agents = PlanCases.CONFIRMED)

    fun run(root: File) {
        T.group = "l7"
        resume()
        reassert()
        askedLevel()
        oneTapAllow()
        groupMoves()
        takeover()
        approvalCodes()
        eviction()
        strings(root)
        android(root)
    }

    // ---------------------------------------------------------------------------------------------- fix 1: resume
    private fun resume() {
        val offline = LinkHttp.classify(409, "application/json", "{\"error\":\"offline\"}")
        T.check("l7.f1.offline-is-gone", LinkHttp.deviceGone(offline)) { "$offline" }
        T.check("l7.f1.again-first-pass", Resume.again(offline, 0))
        T.check("l7.f1.once-per-run", !Resume.again(offline, Resume.IN_RUN))
        T.check("l7.f1.device-key-401-again", Resume.again(Outcome.Auth(401, "bad-device"), 0))
        T.check("l7.f1.not-other-409", listOf(LinkHttp.classify(409, "application/json", "{\"error\":\"stale-seq\",\"storedSeq\":3}"),
            Outcome.Replaced, Outcome.DeviceExists, Outcome.Server(503), Outcome.Net("timeout"), Outcome.Ok(200, "{}"),
            Outcome.Auth(403, "revoked")).none { Resume.again(it, 0) })
        val st = LinkState(enabled = true, deviceId = "0123456789abcdef", deviceSeq = 41, registered = true, pushTokenSent = true,
            reassert = listOf("qa"))
        val m = Resume.mark(st)
        T.check("l7.f1.mark", !m.registered && !m.pushTokenSent && m.deviceSeq == 41L && m.deviceId == st.deviceId && m.reassert == listOf("qa")) { "$m" }
        // the server resumes an offline device (same id + key, resumed:true): registered again, seq kept, nothing new to
        // re-assert, the push token is sent again, and the next PUT carries the whole state (its full first upload)
        val k = LinkWire.Registered("0123456789abcdef", "A".repeat(43))
        val resumed = LinkWire.decodeRegisterResume("{\"deviceId\":\"0123456789abcdef\",\"resumed\":true}", k)
        T.eq("l7.f1.resume-decodes-same-pair", resumed, k)
        val after = Registration.after(m.copy(reassert = emptyList()), k, resumed!!)
        T.check("l7.f1.resume-state", !after.fresh && after.state.registered && !after.state.pushTokenSent && after.state.deviceSeq == 41L &&
            after.state.reassert.isEmpty()) { "$after" }
        T.check("l7.f1.ui-retry", Resume.uiRetry(offline, enabled = true, retried = false) && !Resume.uiRetry(offline, enabled = true, retried = true) &&
            !Resume.uiRetry(offline, enabled = false, retried = false) && !Resume.uiRetry(Outcome.Server(500), enabled = true, retried = false))
    }

    // ------------------------------------------------------------------------------------------- fix 2: re-assert
    private fun reassert() {
        val agents = listOf(
            LocalAgent("gone", AgentLevel.FULL, revoked = true, confirmedAt = F.NOW - F.DAY),
            LocalAgent("aide", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY),
            LocalAgent("asked", AgentLevel.EDIT_OWN, confirmedAt = 0),
            LocalAgent("qa", AgentLevel.VIEW, confirmedAt = F.NOW - 2 * F.DAY),
        )
        T.eq("l7.f2.names", Reassert.names(agents), listOf("gone", "aide", "qa"))
        val k = LinkWire.Registered("0123456789abcdef", "A".repeat(43))
        val nk = LinkWire.Registered("fedcba9876543210", "B".repeat(43))
        val st = LinkState(enabled = true, deviceId = k.deviceId, deviceSeq = 7, agents = agents)
        T.eq("l7.f2.new-creds-queue", Registration.after(st, k, nk).state.reassert, listOf("gone", "aide", "qa"))
        T.eq("l7.f2.keyless-queue", Registration.after(st.copy(deviceId = ""), null, nk).state.reassert, listOf("gone", "aide", "qa"))
        T.eq("l7.f2.resume-none", Registration.after(st, k, k).state.reassert, emptyList<String>())
        T.eq("l7.f2.resume-keeps-unsent", Registration.after(st.copy(reassert = listOf("qa")), k, k).state.reassert, listOf("qa"))
        T.eq("l7.f2.call-revoke", Reassert.call(agents, "gone")?.let { it.path to it.body }, "/v1/phone/agents/gone/revoke" to "{}")
        T.eq("l7.f2.call-level", Reassert.call(agents, "aide")?.let { it.path to it.body }, "/v1/phone/agents/aide/level" to "{\"level\":\"full\"}")
        T.eq("l7.f2.call-level-view", Reassert.call(agents, "qa")?.body, "{\"level\":\"view\"}")
        T.check("l7.f2.call-unconfirmed-none", Reassert.call(agents, "asked") == null && Reassert.call(agents, "nobody") == null)
        // built from the CURRENT table when sent: a removal made meanwhile wins
        T.eq("l7.f2.call-current", Reassert.call(AgentTable.revoke(agents, "aide", F.NOW), "aide")?.path, "/v1/phone/agents/aide/revoke")
        val steps = listOf(Outcome.Ok(200, "{}"), Outcome.Client(404, "unknown-agent"), Outcome.Client(400, "bad:level"),
            LinkHttp.classify(409, "application/json", "{\"error\":\"offline\"}"), Outcome.Auth(401, "bad-device"), Outcome.Server(503),
            Outcome.Net("timeout"), Outcome.Replaced, Outcome.Rate("rate-limited"), Outcome.Auth(403, "revoked"), Outcome.AccessRefused(403),
            LinkHttp.classify(409, "application/json", "{\"error\":\"stale-seq\"}")).map { Reassert.classify(it) }
        T.eq("l7.f2.classify", steps, listOf(Reassert.Step.DONE, Reassert.Step.DONE, Reassert.Step.DROP, Reassert.Step.GONE, Reassert.Step.GONE,
            Reassert.Step.STOP, Reassert.Step.STOP, Reassert.Step.STOP, Reassert.Step.STOP, Reassert.Step.STOP, Reassert.Step.STOP, Reassert.Step.STOP))
        // persisted (a restart in the middle resumes the list), kept by Link off unless the key is lost
        val withList = LinkState(enabled = true, reassert = listOf("gone", "aide"))
        T.eq("l7.f2.json", LinkStateJson.decode(LinkStateJson.encode(withList)).reassert, listOf("gone", "aide"))
        T.eq("l7.f2.json-bad-names", LinkStateJson.decode(LinkStateJson.encode(withList).replace("\"aide\"", "\"Bad Name\"")).reassert, listOf("gone"))
        T.eq("l7.f2.off-keeps", LinkState.offState(withList, keyLost = false).reassert, listOf("gone", "aide"))
        T.eq("l7.f2.off-keylost-clears", LinkState.offState(withList, keyLost = true).reassert, emptyList<String>())
    }

    // --------------------------------------------------------------------------------- fix 3: asked-for level
    private fun askedLevel() {
        fun info(level: AgentLevel, revoked: Boolean = false) = LinkWire.AgentInfo("qa", "c1", level, F.NOW, revoked, false)
        val none = emptyList<LocalAgent>()
        T.eq("l7.f3.unconfirmed-asked", AgentTable.askedLevel(info(AgentLevel.FULL), none), AgentLevel.FULL)
        T.eq("l7.f3.unconfirmed-precheck-server", AgentTable.dialogLevel(info(AgentLevel.FULL), none), AgentLevel.FULL)
        T.eq("l7.f3.unconfirmed-view", AgentTable.dialogLevel(info(AgentLevel.VIEW), none), AgentLevel.VIEW)
        T.check("l7.f3.unconfirmed-tap-asked-confirms", AgentTable.pickChanges(info(AgentLevel.FULL), none, AgentLevel.FULL))
        val entry0 = listOf(LocalAgent("qa", AgentLevel.EDIT_OWN, confirmedAt = 0))
        T.eq("l7.f3.unconfirmed-entry-asked", AgentTable.askedLevel(info(AgentLevel.FULL), entry0), AgentLevel.FULL)
        val conf = listOf(LocalAgent("qa", AgentLevel.EDIT_OWN, confirmedAt = F.NOW - F.DAY))
        T.eq("l7.f3.confirmed-no-line", AgentTable.askedLevel(info(AgentLevel.FULL), conf), null)
        T.eq("l7.f3.confirmed-precheck-current", AgentTable.dialogLevel(info(AgentLevel.FULL), conf), AgentLevel.EDIT_OWN)
        val confFull = listOf(LocalAgent("qa", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY))
        T.check("l7.f3.confirmed-same-sends-nothing", !AgentTable.pickChanges(info(AgentLevel.FULL), confFull, AgentLevel.FULL))
        val removed = listOf(LocalAgent("qa", AgentLevel.FULL, revoked = true, confirmedAt = F.NOW))
        T.check("l7.f3.removed-no-line", AgentTable.askedLevel(info(AgentLevel.FULL), removed) == null &&
            AgentTable.askedLevel(info(AgentLevel.FULL, revoked = true), none) == null)
    }

    // ------------------------------------------------------------------------------- R2-1 / R2-7: one-tap Allow
    private fun oneTapAllow() {
        fun pend(env: FakeEnv, st: LinkState, agent: String, change: Map<String, Any?>, n: Int): PendingApproval? =
            feed(env, st, F.cmd(F.cid(7000 + n), agent, "full", change)).state.pending.lastOrNull()
        fun plan(p: PendingApproval?) = p?.let { LinkCopy.notifPlan(it, F.NOW) }
        val env = FakeEnv(F.base())
        // turn off: "Alarm: On → Off", shown FIRST, then the owner line
        val off = pend(env, ON, "aide", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 1)
        val offPlan = plan(off)
        T.check("l7.r21.off-allow-value-first", off != null && offPlan!!.allow && offPlan.shown.size == 2 &&
            offPlan.shown[0] == Detail.Field(ApprovalLine(LinkCopy.F_ENABLED, "true", "false")) && offPlan.shown[1] is Detail.Owner) { "$offPlan" }
        // skip: the skipped ring (Mon Nov 9 7:00)
        val mon7 = ZonedDateTime.of(2026, 11, 9, 7, 0, 0, 0, F.ZONE).toInstant().toEpochMilli()
        val skip = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "skip_next", "uuid" to F.U1), 2)
        T.check("l7.r21.skip-line", skip?.lines == listOf(ApprovalLine(LinkCopy.F_SKIP, "", mon7.toString()))) { "${skip?.lines}" }
        T.check("l7.r21.skip-allow-value-first", plan(skip)?.let { it.allow && it.shown.first() is Detail.Field } == true) { "${plan(skip)}" }
        // pause: "Paused until: Not paused → Nov 20" (L6 skipped this line: the sentence named it)
        val pause = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2026-11-20"), 3)
        T.check("l7.r21.pause-line", pause?.lines == listOf(ApprovalLine(LinkCopy.F_PAUSED, "", "2026-11-20"))) { "${pause?.lines}" }
        T.check("l7.r21.pause-allow", plan(pause)?.allow == true)
        // days off: the range + what it silences
        val dEnv = FakeEnv(F.base())
        val daysOff = pend(dEnv, ON, "aide", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27"), 4)
        val parsed = LinkCopy.parseDaysOff(daysOff?.lines?.singleOrNull()?.after)
        T.check("l7.r21.daysoff-line", daysOff != null && daysOff.lines.single().field == LinkCopy.F_DAYSOFF &&
            parsed == Triple("2026-11-26", "2026-11-27", daysOff.silences) && daysOff.silences >= 1) { "${daysOff?.lines} ${daysOff?.silences}" }
        T.check("l7.r21.daysoff-allow", plan(daysOff)?.let { it.allow && it.shown.first() is Detail.Field } == true) { "${plan(daysOff)}" }
        // one-field edits: allowed (time-moving or not); 2+ fields: Review
        val vol = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L)), 5)
        T.check("l7.r21.edit-one-allow", vol?.lines?.size == 1 && plan(vol)?.allow == true) { "${vol?.lines}" }
        val moved = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 6L)), 6)
        T.check("l7.r21.edit-time-allow", LinkCopy.actionKey(moved!!) == "edit" && plan(moved)?.allow == true) { "${moved.lines}" }
        val two = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L, "vibrate" to false)), 7)
        T.check("l7.r21.edit-two-review", two?.lines?.size == 2 && plan(two)?.allow == false) { "${two?.lines}" }
        // deletes: Review
        val del = pend(FakeEnv(F.base()), ON, "aide", ch("type" to "delete", "uuid" to F.U1), 8)
        T.check("l7.r21.delete-review", del != null && plan(del)?.allow == false)
        // details missing (External's prediction absent, or a skip with no known ring): "Details unavailable", Review
        val bare = off!!.copy(lines = emptyList())
        val bd = LinkCopy.details(bare, F.NOW)
        T.check("l7.r27.missing-details-line", bd.contains(Detail.Unavailable) && !LinkCopy.notifPlan(bare, F.NOW).allow &&
            LinkCopy.notifPlan(bare, F.NOW).shown.first() == Detail.Unavailable) { "$bd" }
        val skipUnknown = skip!!.copy(ringAt = 0, lines = emptyList())
        T.check("l7.r27.skip-unknown-review", !LinkCopy.notifPlan(skipUnknown, F.NOW).allow)
        // a label warning blocks Allow
        val warned = off.copy(labelBy = "agent:qa", labelAt = F.NOW - 60_000)
        T.check("l7.r21.warning-review", !LinkCopy.notifPlan(warned, F.NOW).allow)
        // actions outside the allow-list never get one-tap Allow, whatever their lines
        val line = Detail.Field(ApprovalLine(LinkCopy.F_ENABLED, "true", "false"))
        T.check("l7.r21.allow-list", listOf("on", "unskip", "resume", "delete", "add", "daysoff_remove").none { LinkCopy.notifPlan(it, listOf(line)).allow } &&
            LinkCopy.ONE_TAP == setOf("off", "skip", "pause", "daysoff_add", "edit", "edit_plain"))
        // the one line must be that action's own guarded value, with a known value
        T.check("l7.r21.known-value", LinkCopy.knownValue("off", ApprovalLine(LinkCopy.F_ENABLED, "true", "false")) &&
            !LinkCopy.knownValue("off", ApprovalLine(LinkCopy.F_ENABLED, "false", "true")) &&
            !LinkCopy.knownValue("off", ApprovalLine(LinkCopy.F_VOLUME, "70", "20")) &&
            !LinkCopy.knownValue("skip", ApprovalLine(LinkCopy.F_SKIP, "", "0")) &&
            !LinkCopy.knownValue("skip", ApprovalLine(LinkCopy.F_SKIP, "", null)) &&
            !LinkCopy.knownValue("pause", ApprovalLine(LinkCopy.F_PAUSED, "", "")) &&
            !LinkCopy.knownValue("daysoff_add", ApprovalLine(LinkCopy.F_DAYSOFF, "", "garbage")) &&
            !LinkCopy.knownValue("edit_plain", ApprovalLine(LinkCopy.F_GROUP, "", "Work")) &&
            !LinkCopy.knownValue("edit_plain", ApprovalLine(LinkCopy.F_SKIP, "", "5")) &&
            LinkCopy.knownValue("edit_plain", ApprovalLine(LinkCopy.F_LABEL, "", "Gym")))
        // a 40-character label and a 32-character agent name: the collapsed text still starts with the value
        val long = "L".repeat(39) + "!"
        val agent = "a-very-long-agent-name-for-tests"
        T.check("l7.r21.long-names-fit-rules", long.length == 40 && agent.length == 32 && LinkWire.isAgentName(agent))
        val lEnv = FakeEnv(F.base())
        lEnv.d = lEnv.d.withAlarm(lEnv.d.alarm(1)!!.copy(label = long))
        val st = LinkState(enabled = true, agents = PlanCases.CONFIRMED + LocalAgent(agent, AgentLevel.FULL, confirmedAt = F.NOW - F.DAY))
        val lp = pend(lEnv, st, agent, ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 9)
        val lPlan = plan(lp)
        T.check("l7.r21.long-label-value-first", lp != null && lp.agent == agent && lPlan!!.allow &&
            lPlan.shown.first() == Detail.Field(ApprovalLine(LinkCopy.F_ENABLED, "true", "false"))) { "$lp $lPlan" }
        val lDel = pend(lEnv, st, agent, ch("type" to "delete", "uuid" to F.U1), 10)
        T.check("l7.r21.long-label-delete-review", lDel != null && plan(lDel)?.allow == false &&
            plan(lDel)!!.shown.first() is Detail.Field && lDel.lines.any { it.field == LinkCopy.F_LABEL && it.before == long }) { "${lDel?.lines}" }
        // value-only lines name a field key with EN + zh copy (strings cases check the resources)
        T.check("l7.r21.line-field-keys", LinkCopy.allKeys().containsAll(listOf("link_f_skip", "link_f_daysoff", "link_why_group")))
        T.check("l7.r21.fields-still-17", LinkCopy.FIELDS.size == 17 && LinkCopy.F_SKIP !in LinkCopy.FIELDS && LinkCopy.F_DAYSOFF !in LinkCopy.FIELDS)
    }

    // ---------------------------------------------------------------------------------------- R2-5: group moves
    private fun groupMoves() {
        fun bad(change: Map<String, Any?>, n: Int): CommandDecode? =
            LinkWire.decodeCommands(F.body(F.cmd(F.cid(7100 + n), "aide", "full", change)), F.NOW, F.TODAY).items.singleOrNull()
        val add = bad(ch("type" to "add", "hour" to 7L, "minute" to 0L, "groupUuid" to F.G1), 1)
        T.check("l7.r25.add-group-refused", add is CommandDecode.Bad && add.reason == "forbidden:group") { "$add" }
        val edit = bad(ch("type" to "edit", "uuid" to F.U2, "patch" to ch("groupUuid" to F.G2)), 2)
        T.check("l7.r25.edit-group-refused", edit is CommandDecode.Bad && edit.reason == "forbidden:group") { "$edit" }
        val ungroup = bad(ch("type" to "add", "hour" to 7L, "minute" to 0L, "groupUuid" to ""), 3)
        T.check("l7.r25.no-group-ok", ungroup != null && ungroup !is CommandDecode.Bad) { "$ungroup" }
        // fed through the plan: refused with that reason, before any approval prompt, nothing applied
        val env = FakeEnv(F.base())
        val o = feed(env, ON, F.cmd(F.cid(7110), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("groupUuid" to F.G2))),
            F.cmd(F.cid(7111), "aide", "full", ch("type" to "edit", "uuid" to F.U2, "patch" to ch("groupUuid" to F.G2))))
        T.eq("l7.r25.acks", o.acks.map { it.status to it.reason }, listOf(Ack.REJECTED to "forbidden:group", Ack.REJECTED to "forbidden:group"))
        T.check("l7.r25.no-prompt", o.state.pending.isEmpty() && o.notices.none { it is Notice.Approval } && env.applyCalls == 0) { "${o.notices}" }
        T.check("l7.r25.alarms-unchanged", env.d.alarm(1)!!.groupId == 0L && env.d.alarm(2)!!.groupId == 0L)
        T.eq("l7.r25.reason-copy", LinkCopy.reasonKey(ApplyStatus.REJECTED, "forbidden:group"), "link_why_group")
        T.eq("l7.r25.activity-row", LinkCopy.activity(env.log.entries, o.state.pending).firstOrNull()?.reasonKey, "link_why_group")
        T.check("l7.r25.server-reason-re", Regex("^[A-Za-z0-9._:\\- ]{0,80}$").matches(LinkWire.R_GROUP))
    }

    // -------------------------------------------------------------------------------------- R2-2(4): takeover
    private fun takeover() {
        val k = LinkWire.Registered("0123456789abcdef", "A".repeat(43))
        val nk = LinkWire.Registered("fedcba9876543210", "B".repeat(43))
        val body = "{\"deviceId\":\"fedcba9876543210\",\"deviceKey\":\"${"B".repeat(43)}\",\"previous\":\"replaced\",\"futureField\":{\"x\":[1,2]}}"
        T.eq("l7.r224.tolerant-decode", LinkWire.decodeRegister(body), nk)
        T.eq("l7.r224.tolerant-resume-decode", LinkWire.decodeRegisterResume(body, k), nk)
        T.eq("l7.r224.previous", LinkWire.decodeRegisterPrevious(body), "replaced")
        T.eq("l7.r224.previous-absent", LinkWire.decodeRegisterPrevious("{\"deviceId\":\"fedcba9876543210\",\"deviceKey\":\"${"B".repeat(43)}\"}"), null)
        T.eq("l7.r224.previous-not-string", LinkWire.decodeRegisterPrevious("{\"previous\":5}"), null)
        T.eq("l7.r224.previous-garbage", LinkWire.decodeRegisterPrevious("not json"), null)
        T.check("l7.r224.precise", Registration.takeover(k, nk, "replaced"))
        T.check("l7.r224.fallback-fresh", Registration.takeover(k, nk, null))
        T.check("l7.r224.other-previous-none", !Registration.takeover(k, nk, "something-else"))
        T.check("l7.r224.first-registration-none", !Registration.takeover(null, nk, "replaced") && !Registration.takeover(null, nk, null))
        T.check("l7.r224.resume-none", !Registration.takeover(k, k, null) && !Registration.takeover(k, k, "replaced"))
        val st = LinkState(enabled = true, takeoverAt = F.NOW)
        T.eq("l7.r224.json", LinkStateJson.decode(LinkStateJson.encode(st)).takeoverAt, F.NOW)
        T.eq("l7.r224.off-keeps", LinkState.offState(st, keyLost = true).takeoverAt, F.NOW)
    }

    // -------------------------------------------------------------------------------- R2-8: approval codes
    private fun approvalCodes() {
        val (c0, n0) = LinkIds.nextApprovalCode(LinkState())
        T.check("l7.r28.first", c0 == LinkIds.APPROVAL_FIRST && n0 == c0 + 1 && c0 != 7300 && c0 > 7391)
        val env = FakeEnv(F.base())
        val o = feed(env, ON, F.cmd(F.cid(7201), "aide", "full", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false)),
            F.cmd(F.cid(7202), "aide", "full", ch("type" to "delete", "uuid" to F.U1)),
            F.cmd(F.cid(7203), "aide", "full", ch("type" to "skip_next", "uuid" to F.U4)))
        val codes = o.state.pending.map { it.code }
        T.check("l7.r28.distinct-persisted", codes.size >= 2 && codes.all { it >= LinkIds.APPROVAL_FIRST } && codes.distinct().size == codes.size &&
            o.state.approvalCodeNext == codes.max() + 1) { "$codes ${o.state.approvalCodeNext}" }
        val notified = o.notices.filterIsInstance<Notice.Approval>().map { LinkIds.approvalCode(it.pending) }
        T.eq("l7.r28.notice-codes", notified, codes)
        val o2 = feed(env, o.state, F.cmd(F.cid(7204), "aide", "full", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2026-11-30")))
        T.check("l7.r28.counter-continues", o2.state.pending.last().code == o.state.approvalCodeNext) { "${o2.state.pending.map { it.code }}" }
        // round trip; out-of-range values decode as 0 (legacy: the old hash)
        val back = LinkStateJson.decode(LinkStateJson.encode(o2.state))
        T.check("l7.r28.json", back.pending.map { it.code } == o2.state.pending.map { it.code } && back.approvalCodeNext == o2.state.approvalCodeNext)
        val legacy = o.state.pending.first().copy(code = 0)
        T.eq("l7.r28.legacy-hash", LinkIds.approvalCode(legacy), legacy.commandId.hashCode())
        val badJson = LinkStateJson.encode(o.state.copy(approvalCodeNext = 0)).replace("\"approvalCodeNext\":0", "\"approvalCodeNext\":99999999999")
        T.eq("l7.r28.json-out-of-range", LinkStateJson.decode(badJson).approvalCodeNext, 0)
        // a forced hashCode collision ("Aa" / "BB") no longer shares an id: codes come from the counter
        val pa = legacy.copy(commandId = "Aa"); val pb = legacy.copy(commandId = "BB")
        T.check("l7.r28.hash-collision-was-real", LinkIds.approvalCode(pa) == LinkIds.approvalCode(pb))
        val s1 = LinkState(pending = listOf(pa.copy(code = 100_000)))
        val (cb, _) = LinkIds.nextApprovalCode(s1.copy(approvalCodeNext = 100_000))
        T.check("l7.r28.skips-held-code", cb == 100_001)
        val (cw, nw) = LinkIds.nextApprovalCode(LinkState(approvalCodeNext = Int.MAX_VALUE))
        T.check("l7.r28.wraps", cw == Int.MAX_VALUE && nw == LinkIds.APPROVAL_FIRST)
        T.eq("l7.r28.low-counter", LinkIds.nextApprovalCode(LinkState(approvalCodeNext = 5)).first, LinkIds.APPROVAL_FIRST)
    }

    // --------------------------------------------------------------------------------------- R2-10: eviction
    private fun eviction() {
        val max = LinkState.AGENTS_MAX
        val mixed = (0 until max).map { i -> LocalAgent("a$i", AgentLevel.FULL, revoked = i < 10, confirmedAt = F.NOW - i) }
        val m2 = AgentTable.setLevel(mixed, "new", AgentLevel.VIEW, F.NOW)
        T.check("l7.r210.keeps-revoked", m2.size == max && m2.count { it.revoked } == 10 && AgentTable.find(m2, "a10") == null &&
            AgentTable.find(m2, "new") != null && AgentTable.find(m2, "a0")?.revoked == true) { "${m2.map { it.name }.take(12)}" }
        val allRev = (0 until max - 1).map { LocalAgent("r$it", AgentLevel.FULL, revoked = true, confirmedAt = F.NOW) } + LocalAgent("keep", AgentLevel.FULL, confirmedAt = F.NOW)
        val a2 = AgentTable.confirmOnSetupKey(allRev, "fresh", AgentLevel.EDIT_OWN, F.NOW)
        T.check("l7.r210.drops-not-removed-first", a2.size == max && a2.count { it.revoked } == max - 1 && AgentTable.find(a2, "keep") == null &&
            AgentTable.find(a2, "fresh") != null)
        val full = (0 until max).map { LocalAgent("r$it", AgentLevel.FULL, revoked = true, confirmedAt = F.NOW) }
        val f2 = AgentTable.revoke(full, "x", F.NOW)
        T.check("l7.r210.only-revoked-then-oldest", f2.size == max && AgentTable.find(f2, "r0") == null && AgentTable.find(f2, "x")?.revoked == true)
        // only removed rows and the one just written (not removed): that row is the only not-removed one, so it goes —
        // its agent stays at the unconfirmed cap; no removal is forgotten
        val r2 = AgentTable.setLevel(full, "late", AgentLevel.FULL, F.NOW)
        T.check("l7.r210.never-a-removal-first", r2.size == max && r2.all { it.revoked } && AgentTable.find(r2, "late") == null)
        val under = AgentTable.revoke(listOf(LocalAgent("a", AgentLevel.FULL, confirmedAt = 1)), "b", F.NOW)
        T.check("l7.r210.under-cap", under.map { it.name } == listOf("a", "b"))
    }

    // ------------------------------------------------------------------------------ fixes 3 / 4 / 5 + new copy
    private fun strings(root: File) {
        val en = StringsCases.parse(File(root, "res/values/strings_link.xml")).associate { it.name to it.value }
        val zh = StringsCases.parse(File(root, "res/values-zh-rTW/strings_link.xml")).associate { it.name to it.value }
        T.check("l7.f4.off-msg-en", en["link_off_msg"]?.endsWith("If this phone is online, your Link server deletes its copy of your alarms right away; " +
            "if it isn\\'t, the server deletes it after 3 days without hearing from this phone.") == true &&
            en["link_off_msg"]!!.startsWith("Your agents won\\'t be able to see or change your alarms, and requests waiting for your OK are dropped. Wakelu stops using the internet. ")) { "${en["link_off_msg"]}" }
        T.check("l7.f4.off-msg-zh", zh["link_off_msg"] == "代理程式將無法查看或變更你的鬧鐘，等待你確認的要求也會取消。晨曦時鐘會停止使用網路。" +
            "如果這支手機有連上網路，你的 Link 伺服器會立即刪除它保存的鬧鐘副本；如果沒有，伺服器會在 3 天沒收到這支手機的消息後刪除。") { "${zh["link_off_msg"]}" }
        T.eq("l7.f3.asked-en", en["link_level_asked"], "Asked for: %1\$s. Pick a level to confirm it.")
        T.eq("l7.f3.asked-zh", zh["link_level_asked"], "要求的權限：%1\$s。選擇一個等級即可確認。")
        T.eq("l7.f5.status-reason-en", en["link_status_reason"], "%1\$s (%2\$s)")
        T.eq("l7.f5.status-reason-zh", zh["link_status_reason"], "%1\$s（%2\$s）")
        T.eq("l7.f5.refused-zh", zh["link_st_refused"], "未執行")
        // no half-width bracket next to CJK text anywhere in the zh-TW Link strings
        val cjk = "[\\u3000-\\u303f\\u3400-\\u9fff\\uff00-\\uffef]"
        val half = Regex("$cjk\\s*[()]|[()]\\s*$cjk")
        T.eq("l7.f5.no-half-width-brackets", zh.filter { half.containsMatchIn(it.value) }.keys.sorted(), emptyList<String>())
        T.eq("l7.r224.text-en", en["link_takeover_text"], "Wakelu Link started over for this phone: another phone took over Link while it was off here. Check Connected agents.")
        T.eq("l7.r224.text-zh", zh["link_takeover_text"], "這支手機的晨曦 Link 已重新開始：這支手機關閉 Link 期間，另一支手機接手了 Link。請檢查「${zh["link_sec_agents"]}」。")
        T.eq("l7.r224.agents-label-zh", zh["link_sec_agents"], "已連結的代理程式")
        val added = listOf("link_f_skip", "link_f_daysoff", "link_details_unavailable", "link_why_group", "link_status_reason", "link_level_asked",
            "link_takeover_title", "link_takeover_text", "link_takeover_ok")
        T.eq("l7.strings.en-and-zh", added.filter { en[it].isNullOrEmpty() || zh[it].isNullOrEmpty() }, emptyList<String>())
        val ref = File(root, "res/referenced.txt").takeIf { it.isFile }?.readLines()?.toSet() ?: emptySet()
        T.eq("l7.strings.referenced", listOf("link_details_unavailable", "link_status_reason", "link_level_asked", "link_takeover_title",
            "link_takeover_text", "link_takeover_ok", "link_f_skip", "link_f_daysoff", "link_why_group").filter { it !in ref }, emptyList<String>())
    }

    // ------------------------------------------------------------------- Android layer (text snapshots)
    private fun android(root: File) {
        val dir = File(root, "res/android-src")
        fun src(name: String): String = File(dir, "$name.txt").takeIf { it.isFile }?.readText() ?: ""
        val sync = src("LinkSync.kt"); val sw = src("LinkSwitch.kt"); val notifs = src("LinkNotifs.kt"); val ui = src("LinkSettingsActivity.kt")
        T.check("l7.android.snapshot", sync.isNotEmpty() && sw.isNotEmpty() && notifs.isNotEmpty() && ui.isNotEmpty()) { "run jvm/tools/snap_android_src.sh" }
        // fix 1: every device-gone site of a sync run resumes in the same run (acks x2, mailbox, re-assert, PUT)
        T.eq("l7.f1.android-resume-sites", Regex("continue@passes").findAll(sync).count(), 5)
        T.check("l7.f1.android-put-gone", sync.contains("if (LinkHttp.deviceGone(up)) { if (Resume.again(up, pass))"))
        T.check("l7.f1.android-ui-retry", sync.contains("Resume.uiRetry(o, LinkStore.enabled(ctx), retried)") && sync.contains("phoneCall(ctx, method, path, body, retried = true)"))
        // fix 2: the re-assert step runs before the acks / mailbox / PUT, i.e. before Link reports connected
        val ra = sync.indexOf("// 2b. v1.5.1 (L7 fix 2)"); val acks = sync.indexOf("// 3. acks"); val conn = sync.indexOf("status = ServerStatus.CONNECTED, lastSyncAt")
        T.check("l7.f2.android-order", ra in 1 until acks && acks < conn) { "$ra $acks $conn" }
        // R2-2(4): the takeover decision + notice at the register commit
        T.check("l7.r224.android", sync.contains("Registration.takeover(held, r, LinkWire.decodeRegisterPrevious(o.body))") && sync.contains("LinkNotifs.takeover(ctx)") &&
            notifs.contains("CH_CHANGES, ctx.getString(R.string.link_takeover_title)") && ui.contains("R.string.link_takeover_text"))
        // R2-11: cancelAll again inside the Link-thread block of off()
        val off = sw.substring(sw.indexOf("private fun off(").coerceAtLeast(0))
        val block = off.substring(off.indexOf("LinkExec.submit {").coerceAtLeast(0))
        T.check("l7.r211.cancel-in-block", off.indexOf("LinkJobs.cancelAll(ctx)") in 0 until off.indexOf("LinkExec.submit {") &&
            block.indexOf("LinkJobs.cancelAll(ctx)") in 0 until block.indexOf("LinkClient.call(")) { "${block.take(300)}" }
        // R2-8: no commandId hash for ids / request codes any more (only the legacy cancel)
        T.check("l7.r28.android", notifs.contains("val rc = LinkIds.approvalCode(p)") && Regex("commandId\\.hashCode\\(\\)").findAll(notifs).count() == 1 &&
            !notifs.contains("xor 0x"))
        // fix 3 / fix 5 wiring in the settings screen
        T.check("l7.f3.android", ui.contains("AgentTable.askedLevel(ag, agentsNow)") && ui.contains("R.string.link_level_asked") && ui.contains("setCustomTitle(head)"))
        T.check("l7.f5.android", ui.contains("R.string.link_status_reason") && !ui.contains("\" (\" + LinkText.str"))
    }
}
