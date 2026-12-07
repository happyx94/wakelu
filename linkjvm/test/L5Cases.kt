package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkMirror
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.Notice
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.SyncPlan
import java.time.Instant

/* L5 (Nov 9, 2026) regressions for lane P's findings:
 *  fix 1 — the owner's Undo of an agent change (0.2 External.undo: action UNDO, by "user", requestId "", undoes = seq)
 *          is uploaded, goes up as requestId "undo:<seq>" (no new wire key), and counts as "already undone" for the
 *          lost-notice check; the pre-R5a form (requestId "undo:<seq>", undoes 0) still works.
 *  fix 2 — the "Changed by <agent>" line is decided from the change log (LinkCopy.changedBy), not from updatedBy
 *          (0.2's sticky stamp keeps updatedBy = "user" on the user's alarms). */
object L5Cases {
    private val ON = LinkState(enabled = true, agents = listOf(
        LocalAgent("aide", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY), LocalAgent("qa", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY)))
    private val SERVER_CHANGE_KEYS = setOf("seq", "at", "by", "action", "alarmUuid", "before", "after", "requestId", "status", "note")
    private val SERVER_REQUEST_RE = Regex("^[A-Za-z0-9._:-]{0,64}$")

    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, Instant.ofEpochMilli(env.now).atZone(env.zone).toLocalDate()).items, st, env)

    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)

    private fun entry(seq: Long, by: String, action: ChangeAction, uuid: String = F.U1, after: Alarm? = null, rid: String = "",
                      status: ApplyStatus = ApplyStatus.APPLIED, undoes: Long = 0, at: Long = F.NOW) =
        Change(seq = seq, at = at, by = by, action = action, alarmUuid = uuid, after = after, requestId = rid, status = status, undoes = undoes)

    fun run() {
        T.group = "l5"
        undoUpload()
        undoLostNotice()
        changedBy()
    }

    // ------------------------------------------------------------------------------------------------ fix 1: upload
    private fun undoUpload() {
        val a1 = F.base().alarm(1)!!
        val agentEdit = entry(1, "agent:aide", ChangeAction.EDIT, after = a1, rid = "aide:r-1")
        val newUndo = entry(2, "user", ChangeAction.UNDO, after = a1, undoes = 1)
        val oldUndo = entry(2, "user", ChangeAction.UNDO, after = a1, rid = "undo:1")
        val ownEdit = entry(3, "user", ChangeAction.EDIT, after = a1)
        val ownUndo = entry(4, "user", ChangeAction.UNDO, after = a1, undoes = 3)
        val appEdit = entry(5, "app:com.example.other", ChangeAction.EDIT, after = a1)

        val up = LinkWire.uploadable(listOf(agentEdit, newUndo, ownEdit, ownUndo, appEdit)).map { it.seq }
        T.eq("l5.undo.uploadable-new-form", up, listOf(1L, 2L))
        T.eq("l5.undo.uploadable-old-form", LinkWire.uploadable(listOf(agentEdit, oldUndo, ownEdit)).map { it.seq }, listOf(1L, 2L))
        T.eq("l5.undo.undo-of-unknown-seq-stays", LinkWire.uploadable(listOf(entry(9, "user", ChangeAction.UNDO, undoes = 77))), emptyList<Change>())
        T.eq("l5.undo.app-undo-of-agent-stays", LinkWire.uploadable(listOf(agentEdit, entry(6, "app:x", ChangeAction.UNDO, undoes = 1))).map { it.seq }, listOf(1L))

        val w = LinkWire.changeJson(newUndo) { "" }
        T.eq("l5.undo.wire-rid", w["requestId"], "undo:1")
        T.check("l5.undo.wire-no-undoes-key", !w.containsKey("undoes") && SERVER_CHANGE_KEYS.containsAll(w.keys)) { "${w.keys}" }
        T.eq("l5.undo.wire-old-form-kept", LinkWire.changeJson(oldUndo) { "" }["requestId"], "undo:1")
        T.eq("l5.undo.wire-agent-rid-kept", LinkWire.changeJson(agentEdit) { "" }["requestId"], "aide:r-1")
        T.eq("l5.undo.wire-plain-empty", LinkWire.changeJson(ownEdit) { "" }["requestId"], "")
        val big = LinkWire.wireRequestId(entry(10, "user", ChangeAction.UNDO, undoes = 9_007_199_254_740_991L))
        T.check("l5.undo.wire-rid-server-regex", SERVER_REQUEST_RE.matches(big) && SERVER_REQUEST_RE.matches(w["requestId"] as String)) { big }
        T.eq("l5.undo.mirror-keeps-rid", LinkMirror.change(w)?.get("requestId"), "undo:1")
        T.check("l5.undo.undone-seq-both-forms", LinkWire.undoneSeqOf(newUndo) == 1L && LinkWire.undoneSeqOf(oldUndo) == 1L &&
            LinkWire.undoneSeqOf(ownEdit) == 0L && LinkWire.undoneSeqOf(entry(11, "user", ChangeAction.UNDO, rid = "undo:x")) == 0L)
        T.check("l5.undo.is-undone", LinkWire.isUndone(listOf(agentEdit, newUndo), 1) && LinkWire.isUndone(listOf(agentEdit, oldUndo), 1) &&
            !LinkWire.isUndone(listOf(agentEdit), 1) && !LinkWire.isUndone(listOf(agentEdit, newUndo), 0))
        T.check("l5.undo.refused-undo-not-undone", !LinkWire.isUndone(listOf(agentEdit, newUndo.copy(status = ApplyStatus.REJECTED)), 1))

        // the whole PUT body: the real 0.2 encoder doc + a log with the agent change and the user's Undo
        val d = F.base()
        val doc = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.3.0", 31, Backup.SYNC), false)
        val u = LinkWire.encodeUpload(doc, 4, "America/Los_Angeles", emptyMap(), listOf(agentEdit, newUndo, ownEdit), emptyList()) { id -> d.group(id)?.uuid ?: "" }
        val body = LinkJson.parseObject(u.body ?: "{}", 1 shl 20) ?: emptyMap()
        val sent = (body["changes"] as? List<*>)?.map { it as Map<*, *> } ?: emptyList()
        T.check("l5.undo.in-put-body", sent.size == 2 && sent.any { it["action"] == "UNDO" && it["by"] == "user" && it["requestId"] == "undo:1" }) { "$sent" }
        T.check("l5.undo.put-body-no-own-edit", sent.none { (it["seq"] as? Number)?.toLong() == 3L })
    }

    // ------------------------------------------------------------------------------------------------ fix 1: lostNotice
    private fun undoLostNotice() {
        // the real flow (FakeEnv = LinkHostCore over 0.2 External): agent edit applied, the user's Undo, the ledger lost
        val env = FakeEnv(F.base())
        val c1 = F.cmd(F.cid(501), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Gym")))
        val o = feed(env, ON, c1)
        val n = o.notices.single() as Notice.Applied
        val (_, r) = SyncPlan.undo(n.change.seq, o.state, env)
        T.check("l5.lost.undo-done", r is SyncPlan.UndoResult.Done)
        val u = env.log.entries.last()
        T.check("l5.lost.undo-entry-is-02-form", u.action == ChangeAction.UNDO && u.by == "user" && u.requestId.isEmpty() && u.undoes == n.change.seq) { "$u" }
        T.check("l5.lost.new-form-silent", feed(env, ON, c1 + ("id" to F.cid(502))).notices.isEmpty())
        T.check("l5.lost.undo-uploaded", LinkWire.uploadable(env.log.entries).any { it.seq == u.seq })

        // the pre-R5a log form ("undo:<seq>" requestId, undoes 0) also counts as undone
        val env2 = FakeEnv(F.base())
        val c2 = F.cmd(F.cid(503), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Swim")))
        val o2 = feed(env2, ON, c2)
        val n2 = o2.notices.single() as Notice.Applied
        T.check("l5.lost.control-posts", feed(env2, ON, c2 + ("id" to F.cid(504))).notices.singleOrNull() is Notice.Applied)
        env2.record(Change(seq = 0, at = F.NOW, by = "user", action = ChangeAction.UNDO, alarmUuid = F.U1, requestId = "undo:${n2.change.seq}"))
        T.check("l5.lost.old-form-silent", feed(env2, ON, c2 + ("id" to F.cid(505))).notices.isEmpty())
    }

    // ------------------------------------------------------------------------------------------------ fix 2: Changed by
    private fun changedBy() {
        val env = FakeEnv(F.base())
        val o = feed(env, ON, F.cmd(F.cid(601), "aide", "full", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("label" to "Gym"))))
        val n = o.notices.single() as Notice.Applied
        val a = env.d.alarmByUuid(F.U1)!!
        T.eq("l5.changedby.sticky-stamp-precondition", a.updatedBy, "user")
        T.eq("l5.changedby.agent-edit-shows", LinkCopy.changedBy(env.log.entries, a), "aide" to n.change.at)
        T.eq("l5.changedby.uuid-case", LinkCopy.changedBy(env.log.entries, a.copy(uuid = a.uuid.uppercase())), "aide" to n.change.at)  // uuids compare ignoring case
        T.check("l5.changedby.runtime-ignored", LinkCopy.changedBy(env.log.entries, a.copy(armedAt = 1, order = 99, createdAt = 5)) != null)
        T.eq("l5.changedby.drift-hides", LinkCopy.changedBy(env.log.entries, a.copy(label = "Gym!")), null)
        T.eq("l5.changedby.drift-time-hides", LinkCopy.changedBy(env.log.entries, a.copy(minute = 5)), null)
        T.eq("l5.changedby.drift-sound-hides", LinkCopy.changedBy(env.log.entries, a.copy(volume = 20)), null)
        // a later owner entry (logged) hides it even if the alarm ended up the same
        val owner = Changes.append(env.log, entry(0, "user", ChangeAction.EDIT, after = a))
        T.eq("l5.changedby.owner-later-edit-hides", LinkCopy.changedBy(owner.entries, a), null)
        val app = Changes.append(env.log, entry(0, "app:com.example.other", ChangeAction.EDIT, after = a))
        T.eq("l5.changedby.app-later-edit-hides", LinkCopy.changedBy(app.entries, a), null)
        // a newer refused / asked agent entry does not change what is shown
        val asked = Changes.append(env.log, entry(0, "agent:qa", ChangeAction.DELETE, after = null, status = ApplyStatus.NEEDS_APPROVAL, rid = "qa:r-9"))
        T.eq("l5.changedby.asked-ignored", LinkCopy.changedBy(asked.entries, a), "aide" to n.change.at)
        // Undo hides it
        SyncPlan.undo(n.change.seq, o.state, env)
        T.eq("l5.changedby.undo-hides", LinkCopy.changedBy(env.log.entries, env.d.alarmByUuid(F.U1)!!), null)
        T.eq("l5.changedby.undo-hides-even-if-same", LinkCopy.changedBy(env.log.entries, a), null)
        // an Undo entry that names no alarm still hides it (isUndone; both forms)
        val oldForm = ChangeLog(listOf(entry(1, "agent:aide", ChangeAction.EDIT, after = a), entry(2, "user", ChangeAction.UNDO, uuid = "", rid = "undo:1")))
        T.eq("l5.changedby.old-undo-hides", LinkCopy.changedBy(oldForm.entries, a), null)
        val newForm = listOf(entry(1, "agent:aide", ChangeAction.EDIT, after = a), entry(2, "user", ChangeAction.UNDO, uuid = "", undoes = 1))
        T.eq("l5.changedby.new-undo-hides", LinkCopy.changedBy(newForm, a), null)
        T.check("l5.changedby.refused-undo-keeps", LinkCopy.changedBy(listOf(newForm[0], newForm[1].copy(status = ApplyStatus.REJECTED)), a) != null)
        // non-agent / no entry / test alarm / empty uuid
        T.eq("l5.changedby.no-entry", LinkCopy.changedBy(emptyList(), a), null)
        T.eq("l5.changedby.user-null", LinkCopy.changedBy(listOf(entry(1, "user", ChangeAction.EDIT, after = a)), a), null)
        T.eq("l5.changedby.app-null", LinkCopy.changedBy(listOf(entry(1, "app:com.example.other", ChangeAction.EDIT, after = a)), a), null)
        T.eq("l5.changedby.bare-agent-null", LinkCopy.changedBy(listOf(entry(1, "agent:", ChangeAction.EDIT, after = a)), a), null)
        T.eq("l5.changedby.test-alarm-null", LinkCopy.changedBy(listOf(entry(1, "agent:aide", ChangeAction.EDIT, after = a.copy(isTest = true))), a.copy(isTest = true)), null)
        T.eq("l5.changedby.no-uuid-null", LinkCopy.changedBy(listOf(entry(1, "agent:aide", ChangeAction.EDIT, uuid = "", after = a.copy(uuid = ""))), a.copy(uuid = "")), null)
        T.eq("l5.changedby.no-after-null", LinkCopy.changedBy(listOf(entry(1, "agent:aide", ChangeAction.EDIT, after = null)), a), null)
        T.eq("l5.changedby.other-alarm-null", LinkCopy.changedBy(listOf(entry(1, "agent:aide", ChangeAction.EDIT, uuid = F.U4, after = a.copy(uuid = F.U4))), a), null)
        T.eq("l5.changedby.entry-uuid-case", LinkCopy.changedBy(listOf(entry(1, "agent:aide", ChangeAction.EDIT, uuid = F.U1.uppercase(), after = a, at = 77)), a), "aide" to 77L)
        // an agent's own alarm: updatedAt counts only next to an agent:* updatedBy (as uploaded)
        val own = F.base().alarm(2)!!.copy(updatedAt = F.NOW)
        val ownLog = listOf(entry(1, "agent:aide", ChangeAction.ADD, uuid = F.U2, after = own, at = F.NOW))
        T.eq("l5.changedby.agent-add-shows", LinkCopy.changedBy(ownLog, own), "aide" to F.NOW)
        T.eq("l5.changedby.agent-updatedAt-counts", LinkCopy.changedBy(ownLog, own.copy(updatedAt = F.NOW + 1)), null)
        T.check("l5.changedby.user-updatedAt-ignored", LinkCopy.sameDefinition(a, a.copy(updatedAt = a.updatedAt + 5)))
        // newest applied entry wins: aide, then qa
        val two = listOf(entry(1, "agent:aide", ChangeAction.EDIT, after = a, at = 10), entry(2, "agent:qa", ChangeAction.EDIT, after = a, at = 20))
        T.eq("l5.changedby.newest-agent", LinkCopy.changedBy(two, a), "qa" to 20L)
        T.eq("l5.changedby.newest-by-seq", LinkCopy.changedBy(two.reversed(), a), "qa" to 20L)
    }
}
