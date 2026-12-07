package com.lulabs.wakelu.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.engine.Alarm

/*
 * Wakelu Link 0.3 — which sentence to show (PURE, JVM-tested). Returns string-resource NAMES + arguments; the Android
 * side (LinkText) maps a name to R.string and formats times with the app's Fmt. Every name used here exists in
 * res/values/strings_link.xml AND res/values-zh-rTW/strings_link.xml (the JVM test parses both files and checks).
 *
 * Sentences: %1$s = agent display name, %2$s = the alarm ("6:30 AM" / "6:30 AM · Gym"), %3$s = extra (new time, date,
 * days-off range).  Tenses: DONE  "Aide turned off the 6:30 AM alarm"  (Undo notification, activity: applied)
 *                           WANT  "Aide wants to turn off the 6:30 AM alarm" (Allow / Deny notification, activity: waiting)
 *                           ASK   "Aide asked to turn off the 6:30 AM alarm" (activity: refused / denied / expired)
 */
object LinkCopy {
    enum class Tense(val prefix: String) { DONE("link_done_"), WANT("link_want_"), ASK("link_ask_") }

    val ACTIONS = listOf("add", "edit", "edit_plain", "on", "off", "skip", "unskip", "pause", "resume", "delete", "daysoff_add", "daysoff_remove")

    /** [count] >= 0: days_off_add's "(silences N alarms)" suffix (link_silences_one / link_silences_many). */
    data class Msg(val key: String, val agent: String, val alarm: Alarm?, val extra: Extra = Extra.None, val count: Int = -1)

    sealed class Extra {
        object None : Extra()
        data class Time(val hour: Int, val minute: Int) : Extra()
        data class Date(val iso: String) : Extra()
        data class Range(val fromIso: String, val toIso: String) : Extra()
        /** A ring instant, shown as "Mon 6:30 AM" / "週一 上午 6:30". */
        data class When(val epochMs: Long) : Extra()
        /** 1.0 FXC (QR2 NIT-R1): a new label, shown as is (DONE_LABEL). */
        data class Label(val text: String) : Extra()
    }

    /** "claude-code" -> "Claude Code", "opencode" -> "OpenCode", "main-server" -> "Main Server". */
    fun agentName(name: String): String = when (name) {
        "claude-code" -> "Claude Code"
        "opencode" -> "OpenCode"
        "qa" -> "QA"
        else -> name.split('-').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }.ifEmpty { name }
    }

    fun agentOf(by: String): String? = by.takeIf { it.startsWith("agent:") }?.removePrefix("agent:")

    /** The action key for a logged change ([c].before / after / note decide edit vs edit_plain and days-off add/remove). */
    fun actionKey(c: Change): String = when (c.action) {
        ChangeAction.ADD -> "add"
        ChangeAction.EDIT -> {
            val b = c.before; val a = c.after
            if (b != null && a != null && (b.hour != a.hour || b.minute != a.minute)) "edit" else "edit_plain"
        }
        ChangeAction.ENABLE -> "on"
        ChangeAction.DISABLE -> "off"
        ChangeAction.SKIP_NEXT -> "skip"
        ChangeAction.CANCEL_SKIP -> "unskip"
        ChangeAction.PAUSE -> "pause"
        ChangeAction.RESUME -> "resume"
        ChangeAction.DELETE -> "delete"
        ChangeAction.DAYS_OFF -> if (Changes.parseDaysOffNote(c.note)?.first == "remove") "daysoff_remove" else "daysoff_add"
        ChangeAction.RESTORE, ChangeAction.UNDO -> "edit_plain"
    }

    /** The action key for an approval request (from its stored wire change). */
    fun actionKey(p: PendingApproval): String {
        val type = LinkJson.parseObject(p.changeJson, 64 * 1024)?.get("type") as? String
        return when (p.action) {
            ChangeAction.DAYS_OFF -> if (type == "days_off_remove") "daysoff_remove" else "daysoff_add"
            ChangeAction.EDIT -> if (p.toHour >= 0) "edit" else "edit_plain"
            else -> actionKeyOf(p.action)
        }
    }

    private fun actionKeyOf(a: ChangeAction): String = when (a) {
        ChangeAction.ADD -> "add"
        ChangeAction.EDIT -> "edit_plain"
        ChangeAction.ENABLE -> "on"
        ChangeAction.DISABLE -> "off"
        ChangeAction.SKIP_NEXT -> "skip"
        ChangeAction.CANCEL_SKIP -> "unskip"
        ChangeAction.PAUSE -> "pause"
        ChangeAction.RESUME -> "resume"
        ChangeAction.DELETE -> "delete"
        ChangeAction.DAYS_OFF -> "daysoff_add"
        ChangeAction.RESTORE, ChangeAction.UNDO -> "edit_plain"
    }

    private fun extraOf(c: Change, key: String): Extra = when (key) {
        "edit" -> c.after?.let { Extra.Time(it.hour, it.minute) } ?: Extra.None
        "pause" -> (c.after?.pausedUntil)?.let { Extra.Date(it.toString()) } ?: Extra.None
        "daysoff_add", "daysoff_remove" -> Changes.parseDaysOffNote(c.note)?.second?.let { Extra.Range(it.start.toString(), it.end.toString()) } ?: Extra.None
        else -> Extra.None
    }

    /** Undo notification / activity "applied" sentence for an applied agent change. */
    fun done(c: Change): Msg {
        val agent = agentName(agentOf(c.by) ?: "")
        val k = actionKey(c)
        if (k == "edit_plain" && c.action == ChangeAction.EDIT && labelOnly(c.before, c.after))
            return Msg(DONE_LABEL, agent, c.before, Extra.Label(c.after!!.label))
        val extra = extraOf(c, k)
        return Msg(noRangeKey(Tense.DONE.prefix + k, extra), agent, c.before ?: c.after, extra)
    }

    // ------------------------------------------------------------------ 1.0 FXC (Link carry-overs, Nov 10 2026)
    // Resource names below live in res/values*/strings_10fxc.xml (not strings_link.xml): see [fxcKeys].

    /** QR2 NIT-R1: an applied edit that only renamed the alarm says the new name ("Aide renamed the 6:30 AM “Gym” alarm
     *  to “Run”") — before, link_done_edit_plain named the alarm by its OLD label and never said the new one. */
    const val DONE_LABEL = "fxc_done_label"

    /** QR2 NIT-R3: a days-off sentence whose range is unknown (an agent request refused before it was logged with
     *  dates, e.g. bad:range-exists) drops the ": <range>" instead of ending in a bare colon. */
    private val NO_RANGE = listOf("done", "want", "ask").flatMap { t -> listOf("daysoff_add", "daysoff_remove").map { "${t}_$it" } }

    fun noRangeKey(key: String, extra: Extra): String {
        if (extra != Extra.None || !key.startsWith("link_")) return key
        val rest = key.removePrefix("link_")
        return if (rest in NO_RANGE) "fxc_$rest" else key
    }

    /** Only the label changed (to a non-empty one): every uploaded field but label / updatedBy / updatedAt the same. */
    fun labelOnly(b: Alarm?, a: Alarm?): Boolean =
        b != null && a != null && a.label.isNotBlank() && a.label != b.label &&
            sameDefinition(b.copy(label = a.label, updatedBy = a.updatedBy, updatedAt = a.updatedAt), a)

    /** QR2 NIT-R4: why the owner's Undo did not work (SyncPlan.UndoResult.NotPossible / External's reason), as a
     *  resource name for the "Couldn't undo this change" notification's text; null = no reason to add. */
    fun undoFailKey(reason: String?): String? {
        val r = reason?.trim() ?: return null
        return when {
            r == "unknown-alarm" -> "fxc_undo_why_gone"
            r == "unknown-range" -> "fxc_undo_why_range"
            r == "already-undone" || r.startsWith("dup:") -> "fxc_undo_why_done"
            r == "gone" || r == "unknown-change" -> "fxc_undo_why_old"
            r == "not-undoable" || r == "not-agent-change" -> "fxc_undo_why_cant"
            else -> null
        }
    }

    /** QR2 NIT-R2 / UX R4-17: zh puts no space before a time that starts with 上午 / 下午 (「改為上午 7:20」) but one before
     *  digits (24 h: 「改為 07:20」); the three edit templates end in 「…%3$s」 with no space, the time brings its own. */
    fun zhTimeGap(time: String): String = if (time.firstOrNull()?.isDigit() == true) " $time" else time

    /** UX R4-16: EN names a labelled alarm as “6:30 AM “Gym”” so a long label doesn't blend into the sentence; zh keeps
     *  「6:30 · Gym」 inside the template's own 「」 (the value of this resource differs per language). */
    const val ALARM_NAMED = "fxc_alarm_named"

    /** Every strings_10fxc.xml name the Link code uses (the JVM test checks each exists in EN and zh-TW). */
    fun fxcKeys(): List<String> = listOf(DONE_LABEL, ALARM_NAMED) + NO_RANGE.map { "fxc_$it" } +
        listOf("fxc_undo_why_gone", "fxc_undo_why_range", "fxc_undo_why_done", "fxc_undo_why_old", "fxc_undo_why_cant",
            "fxc_link_push_checking", "fxc_link_push_unsure", "fxc_level_view_sub", "fxc_level_edit_own_sub", "fxc_level_full_sub")

    /** Allow / Deny notification sentence. [alarm] = the alarm as it is now. */
    fun want(p: PendingApproval, alarm: Alarm?): Msg {
        val k = actionKey(p)
        val o = LinkJson.parseObject(p.changeJson, 64 * 1024)
        val extra = when (k) {
            "edit" -> if (p.toHour >= 0) Extra.Time(p.toHour, p.toMinute.coerceAtLeast(0)) else Extra.None
            "skip" -> if (p.ringAt > 0) Extra.When(p.ringAt) else Extra.None
            "pause" -> (o?.get("until") as? String)?.let { Extra.Date(it) } ?: Extra.None
            "daysoff_add", "daysoff_remove" -> {
                val f = o?.get("from") as? String; val t = o?.get("to") as? String
                if (f != null && t != null) Extra.Range(f, t) else Extra.None
            }
            else -> Extra.None
        }
        val key = when {
            k == "daysoff_add" && extra is Extra.Range && extra.fromIso == extra.toIso -> WANT_ONE_DAY_OFF
            k == "skip" && extra is Extra.When -> WANT_SKIP_AT
            else -> noRangeKey(Tense.WANT.prefix + k, extra)   // 1.0 FXC (NIT-R3)
        }
        return Msg(key, agentName(p.agent), alarm, extra, if (k == "daysoff_add") p.silences else -1)
    }

    /** "Aide wants to add a day off Nov 27" (a one-day range). */
    const val WANT_ONE_DAY_OFF = "link_want_daysoff_add_one"

    /** "Aide wants to skip Mon 6:30 AM" (the skipped ring is known). */
    const val WANT_SKIP_AT = "link_want_skip_at"

    /** The resource name for the days-off suffix, or null when there is none to show. */
    fun silencesKey(count: Int): String? = when {
        count < 1 -> null
        count == 1 -> "link_silences_one"
        else -> "link_silences_many"
    }

    /** The first reason token of a log note ("guard:denied daysoff:add:…" -> "guard:denied"). */
    fun reasonToken(note: String): String =
        note.split(' ').firstOrNull { it.isNotEmpty() && !it.startsWith("daysoff:") && !it.startsWith("undo:") } ?: ""

    /** A days-off entry whose own note has no dates (External's NEEDS_APPROVAL entry) borrows them from the open
     *  approval or another entry of the same request. */
    private fun rangeFor(c: Change, entries: List<Change>, pending: List<PendingApproval>): Extra {
        if (c.requestId.isNotEmpty()) {
            entries.firstOrNull { it.requestId == c.requestId && Changes.parseDaysOffNote(it.note) != null }?.let { e ->
                Changes.parseDaysOffNote(e.note)?.second?.let { return Extra.Range(it.start.toString(), it.end.toString()) }
            }
            pending.firstOrNull { it.requestId == c.requestId }?.let { p ->
                val o = LinkJson.parseObject(p.changeJson, 64 * 1024)
                val f = o?.get("from") as? String; val t = o?.get("to") as? String
                if (f != null && t != null) return Extra.Range(f, t)
            }
        }
        return Extra.None
    }

    // ---------------------------------------------------------------------------------------------------- activity

    /** FX2 (M1): [undoable] = the row offers "Undo this change?" (the same changes whose notification has Undo);
     *  [waitingCommandId] = the open approval a "Waiting for your OK" row answers (the Allow / Deny dialog). */
    data class Row(val seq: Long, val at: Long, val agent: String, val msg: Msg, val statusKey: String, val reasonKey: String?,
                   val undoable: Boolean = false, val waitingCommandId: String? = null)

    const val ACTIVITY_MAX = 50

    /** FX2 (M1): Undo has to survive the notification (budget eviction, 24 h timeout, a swipe): an APPLIED agent change
     *  that is not undone yet (no Undo entry in the log, no Undo tried — LinkState.undone, which SyncPlan.undo refuses)
     *  and not "stopped skipping" (CANCEL_SKIP has no undo; its notification has no Undo either). */
    fun undoable(c: Change, entries: List<Change>, undone: Collection<Long>): Boolean =
        c.seq > 0 && c.by.startsWith("agent:") && c.status == ApplyStatus.APPLIED && actionKey(c) != "unskip" &&
            c.seq !in undone && !LinkWire.isUndone(entries, c.seq)

    /** Agent activity: agent entries only, newest first, at most 50. [undone] = LinkState.undone (FX2). */
    fun activity(entries: List<Change>, pending: List<PendingApproval>, undone: Collection<Long> = emptyList()): List<Row> =
        entries.filter { it.by.startsWith("agent:") }.sortedByDescending { it.seq }.take(ACTIVITY_MAX).map { c ->
            val agent = agentOf(c.by) ?: ""
            val k = actionKey(c)
            val open = if (c.status == ApplyStatus.NEEDS_APPROVAL && c.requestId.isNotEmpty()) pending.firstOrNull { it.requestId == c.requestId } else null
            val waiting = open != null
            val tense = if (c.status == ApplyStatus.APPLIED) Tense.DONE else Tense.ASK
            var extra = extraOf(c, k)
            if (extra == Extra.None && c.action == ChangeAction.DAYS_OFF) extra = rangeFor(c, entries, pending)
            // v1.5 (UX U1-4 / U1-20): an applied agent change the owner undid, or one that ran after the owner's Allow, says so
            val st = when {
                c.status == ApplyStatus.APPLIED && LinkWire.isUndone(entries, c.seq) -> ST_UNDONE
                c.status == ApplyStatus.APPLIED && NOTE_APPROVED in c.note.split(' ') -> ST_ALLOWED
                else -> statusKey(c.status, c.note, waiting)
            }
            // 1.0 FXC: a rename says the new name (NIT-R1); a days-off row without its range drops the colon (NIT-R3)
            val msg = if (tense == Tense.DONE && k == "edit_plain" && c.action == ChangeAction.EDIT && labelOnly(c.before, c.after))
                Msg(DONE_LABEL, agentName(agent), c.before, Extra.Label(c.after!!.label))
            else Msg(noRangeKey(tense.prefix + k, extra), agentName(agent), c.before ?: c.after, extra)
            Row(c.seq, c.at, agent, msg,
                st, reasonKey(c.status, c.note), undoable = undoable(c, entries, undone), waitingCommandId = open?.commandId)
        }

    const val ST_UNDONE = "link_st_undone"
    const val ST_ALLOWED = "link_st_allowed"
    /** The note token the data layer's External run adds when the owner's Allow let a guarded change through. */
    const val NOTE_APPROVED = "guard:approved"

    fun statusKey(s: ApplyStatus, note: String, waiting: Boolean): String = when (s) {
        ApplyStatus.APPLIED -> "link_st_applied"
        ApplyStatus.NEEDS_APPROVAL -> if (waiting) "link_st_waiting" else "link_st_asked"
        ApplyStatus.DUPLICATE -> "link_st_applied"
        ApplyStatus.REJECTED -> when (reasonToken(note)) {
            SyncPlan.R_DENIED, SyncPlan.NOTE_DENIED -> "link_st_denied"
            SyncPlan.R_APPROVAL_EXPIRED -> "link_st_expired"
            else -> "link_st_refused"
        }
    }

    /** Why it was refused (null = nothing to add). */
    fun reasonKey(s: ApplyStatus, note: String): String? {
        if (s != ApplyStatus.REJECTED) return null
        val t = reasonToken(note)
        return when {
            t == SyncPlan.R_DENIED || t == SyncPlan.NOTE_DENIED || t == SyncPlan.R_APPROVAL_EXPIRED -> null
            t == AgentPolicy.R_LEVEL -> "link_why_level"
            t == AgentPolicy.R_REVOKED -> "link_why_revoked"
            t == AgentPolicy.R_QUOTA -> "link_why_quota"
            t == LinkWire.R_GROUP -> "link_why_group"   // v1.5.1 (R2-5): agents can't move alarms between groups
            t == AgentPolicy.R_UNKNOWN -> "link_why_unknown"
            t == SyncPlan.R_LINK_OFF -> "link_why_link_off"
            t == SyncPlan.R_BUSY -> "link_why_busy"   // FX2 (UX R4-5): PENDING_MAX requests were already waiting
            t == "expired" -> "link_why_late"
            t.startsWith("bad:") -> "link_why_bad"
            else -> "link_why_other"
        }
    }

    // ------------------------------------------------------------------------------------- approval details (v1.3 M1)

    const val F_TIME = "time"; const val F_DAYS = "days"; const val F_DATE = "date"; const val F_ENABLED = "enabled"
    const val F_PAUSED = "paused"; const val F_SERIES = "series"; const val F_SOUND = "sound"; const val F_VOLUME = "volume"
    const val F_VIBRATE = "vibrate"; const val F_GRADUAL = "gradual"; const val F_SNOOZE_MIN = "snooze_min"
    const val F_SNOOZE_MAX = "snooze_max"; const val F_WAKE = "wake_check"; const val F_SUNRISE = "sunrise"
    const val F_GROUP = "group"; const val F_SKIP_DAYSOFF = "skip_daysoff"; const val F_LABEL = "label"
    /** v1.5.1 (security R2-1): value lines that are not alarm fields. [F_SKIP]: the ring a skip_next skips (after =
     *  epoch ms); [F_DAYSOFF]: a days-off range (add: after = [daysOffValue]; remove: before = it, after = null). Both show
     *  only their value ("Skips: Mon 6:30 AM", "Days off: Nov 27 – Nov 29 (silences 2 alarms)"), never "before → after". */
    const val F_SKIP = "skip"; const val F_DAYSOFF = "daysoff"
    val VALUE_ONLY = setOf(F_SKIP, F_DAYSOFF)

    /** F_DAYSOFF's canonical value: "from/to/silences" (ISO dates; silences -1 = not counted). */
    fun daysOffValue(fromIso: String, toIso: String, silences: Int): String = "$fromIso/$toIso/$silences"

    /** (from, to, silences) of a [daysOffValue]; null = not one. */
    fun parseDaysOff(v: String?): Triple<String, String, Int>? {
        val p = v?.split('/') ?: return null
        if (p.size != 3 || p[0].isEmpty() || p[1].isEmpty()) return null
        val n = p[2].toIntOrNull() ?: return null
        return Triple(p[0], p[1], n)
    }

    /** Display order of the approval lines; each field's name is the resource "link_f_<field>". */
    val FIELDS = listOf(F_TIME, F_DAYS, F_DATE, F_ENABLED, F_PAUSED, F_SERIES, F_SOUND, F_VOLUME, F_VIBRATE, F_GRADUAL,
        F_SNOOZE_MIN, F_SNOOZE_MAX, F_WAKE, F_SUNRISE, F_GROUP, F_SKIP_DAYSOFF, F_LABEL)
    const val LINES_MAX = 20

    fun fieldKey(field: String): String = "link_f_$field"

    /** Every field a line can name ([FIELDS] + the R2-1 value lines). */
    val LINE_FIELDS = FIELDS + listOf(F_SKIP, F_DAYSOFF)

    /** "builtin:<id>" / "" stay; any other sound (a content:// or file URI) is "custom" (never shown or kept). */
    fun soundValue(s: String): String = if (s.isEmpty() || s.startsWith("builtin:")) s else "custom"

    /** An alarm's fields in canonical text form (see ApprovalLine). [groupName] = the group's name for its local id. */
    fun fieldValues(a: Alarm, groupName: (Long) -> String): Map<String, String> = linkedMapOf(
        F_TIME to String.format(java.util.Locale.ROOT, "%d:%02d", a.hour, a.minute),
        F_DAYS to a.days.toString(),
        F_DATE to (a.date?.toString() ?: ""),
        F_ENABLED to a.enabled.toString(),
        F_PAUSED to (a.pausedUntil?.toString() ?: ""),
        F_SERIES to (a.series?.let { "${it.style}:${it.intervalMin}:${it.count}" } ?: ""),
        F_SOUND to soundValue(a.sound),
        F_VOLUME to a.volume.toString(),
        F_VIBRATE to a.vibrate.toString(),
        F_GRADUAL to a.gradualSec.toString(),
        F_SNOOZE_MIN to a.snoozeMin.toString(),
        F_SNOOZE_MAX to a.snoozeMax.toString(),
        F_WAKE to a.wakeCheckMin.toString(),
        F_SUNRISE to a.sunriseMin.toString(),
        F_GROUP to (if (a.groupId == 0L) "" else groupName(a.groupId)),
        F_SKIP_DAYSOFF to a.skipDaysOff.toString(),
        F_LABEL to a.label,
    )

    /**
     * PROTOCOL v1.3 (M1): what the approval prompt lists, from External's logged NEEDS_APPROVAL entry. A delete: the
     * alarm's time, days, date (when it has one) and label (after = null). Anything else: EVERY field whose value differs
     * between [before] and [after] (External's prediction), in [FIELDS] order. v1.5.1 (security R2-1): that now includes
     * the field the sentence names — "Alarm: On → Off" for turn off / on, "Paused until: Not paused → Dec 5" for pause /
     * resume — so the guarded value is never only in the (truncatable) title. Skip markers are not fields: the skipped
     * ring and a days-off range are value lines SyncPlan.openApproval adds ([F_SKIP], [F_DAYSOFF]). Nothing to compare
     * (an unknown alarm, External's prediction missing) -> empty.
     */
    fun approvalLines(action: ChangeAction, before: Alarm?, after: Alarm?, groupName: (Long) -> String): List<ApprovalLine> {
        if (before == null) return emptyList()
        val b = fieldValues(before, groupName)
        if (action == ChangeAction.DELETE) {
            // 1.0 lane FXB (QE1 NIT-4; out-of-domain minimal edit): a series alarm's delete also lists its series ("Every 3 h …"),
            // last, so the notification's first 3 lines stay time / days / (date or label) as before
            return listOfNotNull(ApprovalLine(F_TIME, b.getValue(F_TIME), null), ApprovalLine(F_DAYS, b.getValue(F_DAYS), null),
                before.date?.let { ApprovalLine(F_DATE, b.getValue(F_DATE), null) }, ApprovalLine(F_LABEL, b.getValue(F_LABEL), null),
                before.series?.let { ApprovalLine(F_SERIES, b.getValue(F_SERIES), null) })
        }
        if (after == null) return emptyList()
        val a = fieldValues(after, groupName)
        return FIELDS.filter { b[it] != a[it] }.map { ApprovalLine(it, b.getValue(it), a.getValue(it)) }.take(LINES_MAX)
    }

    /** "agent:<name>" or "app:<pkg>" / "app": a change from outside the phone's owner. */
    fun isOutside(by: String): Boolean = by.startsWith("agent:") || by == "app" || by.startsWith("app:")

    /** Who last changed [uuid]'s label, when that was an outside source: (by, at); null = the owner (or unknown). The
     *  newest APPLIED log entry whose label differs from the one before it (an add with a label counts). */
    fun labelSource(entries: List<Change>, uuid: String): Pair<String, Long>? {
        if (uuid.isEmpty()) return null
        val e = entries.asReversed().firstOrNull { c ->
            c.status == ApplyStatus.APPLIED && c.alarmUuid.equals(uuid, ignoreCase = true) && c.after != null &&
                (c.before?.label ?: "") != c.after!!.label
        } ?: return null
        return if (isOutside(e.by)) e.by to e.at else null
    }

    /**
     * The alarm's "Changed by <agent> · <time>" line (PROTOCOL §10 / P6): the agent name (as in `agent:<name>`) + when,
     * or null = no line. Driven by the change log, not by [Alarm.updatedBy] (0.2's sticky stamp keeps updatedBy = "user"
     * on the user's alarms whatever an agent changes). Shown only when ALL hold:
     *  - the newest APPLIED entry touching [a]'s uuid is by `agent:*` (an Allow re-run counts: it is logged under the agent),
     *  - that entry is not undone (an APPLIED Undo of it in the log, [LinkWire.isUndone]),
     *  - [a]'s definition still equals that entry's `after` ([sameDefinition]: the alarm fields the upload sends; runtime
     *    state — AlarmState, armedAt, order, createdAt — ignored).
     * So it clears itself on the owner's next edit whether or not that edit is logged. Test alarms never get a line.
     */
    fun changedBy(entries: List<Change>, a: Alarm): Pair<String, Long>? {
        if (a.isTest || a.uuid.isEmpty()) return null
        val e = entries.filter { it.status == ApplyStatus.APPLIED && it.alarmUuid.equals(a.uuid, ignoreCase = true) }
            .maxByOrNull { it.seq } ?: return null
        val agent = agentOf(e.by)?.takeIf { it.isNotEmpty() } ?: return null
        if (LinkWire.isUndone(entries, e.seq)) return null
        val after = e.after ?: return null
        return if (sameDefinition(a, after)) agent to e.at else null
    }

    /** Same alarm definition as far as the upload is concerned (LinkWire.alarmJson's keys, raw values; the group by its
     *  local id — both alarms come from the same store; updatedAt only next to an `agent:*` updatedBy, as uploaded). */
    fun sameDefinition(a: Alarm, b: Alarm): Boolean = defKey(a) == defKey(b)

    private fun defKey(a: Alarm): List<Any?> = listOf(
        a.uuid.lowercase(), a.hour, a.minute, a.days, a.date, a.enabled, a.label, a.groupId, a.skipOccurrence, a.skipRingAt,
        a.pausedUntil, a.series, a.sound, a.volume, a.vibrate, a.vibrationPattern, a.snoozeMin, a.snoozeMax, a.gradualSec,
        a.wakeCheckMin, a.sunriseMin, a.skipDaysOff, a.createdBy, a.updatedBy, if (a.updatedBy.startsWith("agent:")) a.updatedAt else 0L,
    )

    /** "Your alarm" / "Created by <agent>" / "Created by another app"; null = nothing to say (days off). */
    fun ownerKey(owner: String): String? = when {
        owner.isEmpty() -> null
        owner.startsWith("agent:") -> "link_owner_agent"
        owner == "app" || owner.startsWith("app:") -> "link_owner_app"
        else -> "link_owner_you"   // "user", "restore" (the user's own backup)
    }

    /** The display name of an outside source ("agent:claude-code" -> "Claude Code", "app:com.x.y" -> "com.x.y"). */
    fun sourceName(by: String): String = when {
        by.startsWith("agent:") -> agentName(by.removePrefix("agent:"))
        by.startsWith("app:") -> by.removePrefix("app:").ifEmpty { "app" }
        else -> by
    }

    /** "just now" / "5 min ago" / "3 h ago" / "2 d ago": (resource name, number). */
    fun agoKey(now: Long, at: Long): Pair<String, Long> {
        val d = (now - at).coerceAtLeast(0)
        return when {
            d < 60_000L -> "link_ago_now" to 0L
            d < 3_600_000L -> "link_ago_min" to d / 60_000L
            d < 86_400_000L -> "link_ago_hours" to d / 3_600_000L
            else -> "link_ago_days" to d / 86_400_000L
        }
    }

    /** One detail line under the approval sentence (LinkText turns each into text). */
    sealed class Detail {
        data class Owner(val key: String, val who: String) : Detail()
        data class Field(val line: ApprovalLine) : Detail()
        data class Label(val who: String, val agoKey: String, val agoN: Long) : Detail()
        /** v1.5.1 (security R2-7): the request carries no value line — the phone could not work out what it would change
         *  (External's prediction missing). "Details unavailable": never one-tap Allow. */
        object Unavailable : Detail() { override fun toString() = "Unavailable" }
    }

    /** Owner line, then every field line ("Details unavailable" when there is none), then "label last changed by …"
     *  (PROTOCOL v1.3 M1). This is the in-app dialog's order; the notification's is [notifPlan]'s. */
    fun details(p: PendingApproval, now: Long): List<Detail> {
        val out = ArrayList<Detail>()
        ownerKey(p.owner)?.let { out += Detail.Owner(it, sourceName(p.owner)) }
        p.lines.forEach { out += Detail.Field(it) }
        if (p.lines.isEmpty()) out += Detail.Unavailable
        if (p.labelBy.isNotEmpty()) { val (k, n) = agoKey(now, p.labelAt); out += Detail.Label(sourceName(p.labelBy), k, n) }
        return out
    }

    /**
     * v1.5 (emulator QA F7, security M1) + v1.5.1 (security R2-1 / R2-7): what the Allow / Deny NOTIFICATION may show.
     * The in-app dialog always shows every [details] line. One-tap Allow ONLY when ALL hold:
     *  - the action ([kind] = [actionKey] of the request) is in [ONE_TAP]: turn off, skip, pause, days-off add, or an
     *    edit (time-moving or not);
     *  - there is exactly ONE line and it is that action's guarded value with a KNOWN value ([knownValue]): "Alarm: On →
     *    Off" / the skipped ring / "Paused until: … → <date>" / the days-off range / for an edit one alarm field that is
     *    not the group (a group move always goes to Review, R2-5);
     *  - no warning line ("label last changed by …") and no "Details unavailable".
     * Then [shown] = that value line FIRST, then the owner line — the collapsed / heads-up text starts with the value, so
     * a long label or agent name in the title can never push it out of view.
     * Anything else (deletes, group moves, 2+ fields, unknown or missing details, warnings, any other action): no Allow —
     * [shown] = "Details unavailable" (if so), the first [NOTIF_FIELDS] field lines, every warning line, then the owner
     * line; [more] = guarded field lines left out (context and warning lines never count and are never left out); the
     * notification ends with "+N more — open to review" (or "Open to review") and offers Review (that request's in-app
     * dialog) + Deny.
     */
    data class NotifPlan(val allow: Boolean, val shown: List<Detail>, val more: Int)

    const val NOTIF_FIELDS = 3

    /** The actions that may get one-tap Allow (R2-1 / R2-7 allow-list), as [actionKey] names. */
    val ONE_TAP = setOf("off", "skip", "pause", "daysoff_add", "edit", "edit_plain")

    /** Whether [line] is [kind]'s guarded value with a known value (see [notifPlan]). */
    fun knownValue(kind: String, line: ApprovalLine): Boolean {
        val a = line.after ?: return false
        return when (kind) {
            "off" -> line.field == F_ENABLED && line.before == "true" && a == "false"
            "skip" -> line.field == F_SKIP && (a.toLongOrNull() ?: 0L) > 0L
            "pause" -> line.field == F_PAUSED && a.isNotEmpty()
            "daysoff_add" -> line.field == F_DAYSOFF && parseDaysOff(a) != null
            "edit", "edit_plain" -> line.field in FIELDS && line.field != F_GROUP
            else -> false
        }
    }

    fun notifPlan(kind: String, details: List<Detail>): NotifPlan {
        val owner = details.filterIsInstance<Detail.Owner>()
        val warn = details.filterIsInstance<Detail.Label>()
        val missing = details.filterIsInstance<Detail.Unavailable>()
        val fields = details.filterIsInstance<Detail.Field>()
        if (kind in ONE_TAP && warn.isEmpty() && missing.isEmpty() && fields.size == 1 && knownValue(kind, fields[0].line)) {
            return NotifPlan(true, fields + owner, 0)
        }
        val shownFields = fields.take(NOTIF_FIELDS)
        return NotifPlan(false, missing + shownFields + warn + owner, fields.size - shownFields.size)
    }

    /** The notification plan of [p] (its own action + details). */
    fun notifPlan(p: PendingApproval, now: Long): NotifPlan = notifPlan(actionKey(p), details(p, now))

    // ------------------------------------------------------- v1.5.1 (L8, emulator QA Q2b N1 / N4 / N6): heads-up copy
    /*
     * The heads-up shows ONE title line and ONE text line (Q2b, 360 dp: ~26 title / ~33 text characters). So every
     * approval notification gets a COMPACT title — agent + action + the alarm's time, never the label ("QA: pause 8:45
     * AM?") — and, with one-tap Allow, a text line that starts with the guarded value in its shortest unambiguous form
     * ("Until Feb 1, 2027 · Your alarm"). The full sentence stays as the expanded title (LinkNotifs). One-tap Allow is
     * kept only when the compact title AND the value part of the text line fit the measured width ([huFits]); otherwise
     * the same request gets Review + Deny with the compact value line still first (R2-1: wherever Allow is visible, the
     * guarded value is fully visible).
     */

    /** Text for the compact copy: the app's resources + formats on the phone (LinkText.copyRes), strings_link.xml +
     *  java.time in the JVM tests. */
    interface Res {
        /** String resource [key] formatted with [args]. */
        fun str(key: String, vararg args: Any): String
        /** "6:45 AM" / "上午 6:45" / "06:45" (Fmt.timeFull). */
        fun time(hour: Int, minute: Int): String
        /** An ISO date with its year ("Feb 1, 2027" / "2027年2月1日"), or without it ([year] false: "Mar 1" / "3月1日"). */
        fun date(iso: String, year: Boolean): String
        /** A range carries its year on the FIRST date (zh-TW "2027年3月1日 至 3月2日"); false: on the last (EN). */
        val yearFirst: Boolean
        /** A ring: weekday + date + time, the year only when it isn't this year ("Tue, Nov 10, 6:30 AM"). */
        fun ring(epochMs: Long): String
        /** One canonical field value as the expanded line shows it (LinkText.value). */
        fun value(field: String, v: String): String
    }

    /** Heads-up text widths in px: TextPaint on the phone (LinkText.measure), a calibrated table in the JVM tests. */
    interface Measure {
        fun title(s: String): Float
        fun text(s: String): Float
        /** [huAvailDp] of the phone, in px. */
        val availPx: Float
    }

    /** Q2b (720×1280 xhdpi, 360 dp): title and text start 68 dp in; the text line ends ~72 dp before the edge (expand
     *  button + margins) — 132 dp is the chrome budget with the icon column; 0.90 leaves room for OEM templates (One UI,
     *  HyperOS) and font differences; 412 dp caps tablets / foldables (the shade stays phone-wide). The collapsed /
     *  heads-up title is drawn at 14 sp medium and the text at 14 sp regular (Q2b glyphs: both 10 dp cap height; the
     *  16 sp title is the EXPANDED one), so the title is measured at 14 sp in sans-serif-medium (LinkText.measure). */
    const val HU_CAP_DP = 412
    const val HU_CHROME_DP = 132
    const val HU_MARGIN = 0.90f
    const val HU_TITLE_SP = 14f
    const val HU_TEXT_SP = 14f
    const val HU_ELLIPSIS = "…"

    /** The width the heads-up title / text may use, in dp: (min(sw, 412) − 132) × 0.90; 0 = unknown (never Allow). */
    fun huAvailDp(smallestWidthDp: Int): Float =
        if (smallestWidthDp <= 0) 0f else (minOf(smallestWidthDp, HU_CAP_DP) - HU_CHROME_DP).coerceAtLeast(0) * HU_MARGIN

    /** One-tap Allow may show: the whole compact [title] fits, and so does the [value] part of the text line plus one
     *  "…" (the owner after it may be cut, the value never); [tail] false = the value is the whole line (days off: no
     *  owner), so it must fit as it is. */
    fun huFits(m: Measure, title: String, value: String, tail: Boolean = true): Boolean {
        val w = m.availPx
        return w > 0f && m.title(title) <= w && m.text(if (tail) value + HU_ELLIPSIS else value) <= w
    }

    const val HU_PREFIX = "link_hu_"
    /** "QA: add a day off?" (a one-day range). */
    const val HU_DAYSOFF_ONE = "link_hu_daysoff_add_one"
    /** The alarm is not on the phone (deleted meanwhile): "QA: turn off an alarm?". */
    const val HU_ALARM_UNKNOWN = "link_hu_alarm_unknown"
    /** Compact values: "%1$s → %2$s", "Until %1$s", "Skips %1$s", "silences 1 alarm" / "silences %1$d alarms", and a ring
     *  "%1$s, %2$s" (date, time). */
    const val HV_CHANGE = "link_hv_change"; const val HV_UNTIL = "link_hv_until"; const val HV_SKIPS = "link_hv_skips"
    const val HV_SILENCES_ONE = "link_hv_silences_one"; const val HV_SILENCES_MANY = "link_hv_silences_many"
    const val HV_RING = "link_hv_ring"

    private fun rangeOf(p: PendingApproval): Pair<String, String>? {
        val o = LinkJson.parseObject(p.changeJson, 64 * 1024) ?: return null
        val f = o["from"] as? String; val t = o["to"] as? String
        return if (f != null && t != null) f to t else null
    }

    /** The compact title's resource name for [p] (one per action, + the one-day days-off form). */
    fun huKey(p: PendingApproval): String {
        val k = actionKey(p)
        if (k == "daysoff_add") rangeOf(p)?.let { if (it.first == it.second) return HU_DAYSOFF_ONE }
        return HU_PREFIX + k
    }

    /** The alarm's time for the compact title: the alarm as it is now, else the time an add asks for; null = unknown. */
    fun huTime(p: PendingApproval, alarm: Alarm?): Pair<Int, Int>? {
        if (alarm != null) return alarm.hour to alarm.minute
        if (p.action != ChangeAction.ADD) return null
        val o = LinkJson.parseObject(p.changeJson, 64 * 1024) ?: return null
        val h = (o["hour"] as? Number)?.toInt(); val m = (o["minute"] as? Number)?.toInt()
        return if (h != null && m != null && h in 0..23 && m in 0..59) h to m else null
    }

    /** "QA: turn off 10:00 PM?" / "QA：關閉 下午 10:00？" — agent + action + the alarm's time (never its label). */
    fun huTitle(p: PendingApproval, alarm: Alarm?, r: Res): String {
        val t = huTime(p, alarm)?.let { r.time(it.first, it.second) } ?: r.str(HU_ALARM_UNKNOWN)
        return r.str(huKey(p), agentName(p.agent), t)
    }

    /** A days-off range with its year once (EN on the last date, zh-TW on the first); both dates when the years differ. */
    fun huRange(fromIso: String, toIso: String, r: Res): String {
        if (fromIso == toIso) return r.date(fromIso, true)
        if (fromIso.length < 4 || fromIso.take(4) != toIso.take(4)) return r.str("link_range", r.date(fromIso, true), r.date(toIso, true))
        return if (r.yearFirst) r.str("link_range", r.date(fromIso, true), r.date(toIso, false))
        else r.str("link_range", r.date(fromIso, false), r.date(toIso, true))
    }

    private fun huField(field: String, v: String, r: Res): String =
        if ((field == F_DATE || field == F_PAUSED) && v.isNotEmpty()) r.date(v, true) else r.value(field, v)

    /** The guarded value of a one-tap line in its shortest unambiguous form (dates always with the year); null = not a
     *  one-tap value (see [knownValue]). */
    fun huValue(kind: String, line: ApprovalLine, r: Res): String? {
        if (!knownValue(kind, line)) return null
        val a = line.after ?: return null
        return when (kind) {
            "off" -> r.str(HV_CHANGE, r.value(F_ENABLED, line.before), r.value(F_ENABLED, a))
            "pause" -> if (line.before.isEmpty()) r.str(HV_UNTIL, r.date(a, true)) else r.str(HV_CHANGE, r.date(line.before, true), r.date(a, true))
            "skip" -> r.str(HV_SKIPS, r.ring(a.toLong()))
            "daysoff_add" -> parseDaysOff(a)?.let { (f, t, n) ->
                val range = huRange(f, t, r)
                when {
                    n < 1 -> range
                    n == 1 -> r.str("link_join", range, r.str(HV_SILENCES_ONE))
                    else -> r.str("link_join", range, r.str(HV_SILENCES_MANY, n))
                }
            }
            "edit", "edit_plain" -> r.str("link_line_change", r.str(fieldKey(line.field)), huField(line.field, line.before, r), huField(line.field, a, r))
            else -> null
        }
    }

    /** The owner line ("Your alarm" / "Created by Claude Code" / "Created by another app"). */
    fun ownerText(o: Detail.Owner, r: Res): String =
        if (o.key == "link_owner_you" || o.key == "link_owner_app") r.str(o.key) else r.str(o.key, o.who)

    /**
     * The collapsed / heads-up copy of an approval notification. [title]: the compact title (every approval). [allow]:
     * one-tap Allow — [notifPlan]'s R2-1 / R2-7 decision AND the fit guard; [fit] false = only the fit guard took it away
     * (Review + Deny, same text). [value] / [content]: the compact value and the text line ("value · owner"); null = not a
     * one-tap request (LinkText keeps the R2-1 Review text).
     */
    data class HeadsUp(val title: String, val allow: Boolean, val fit: Boolean, val value: String?, val content: String?)

    fun headsUp(p: PendingApproval, alarm: Alarm?, now: Long, r: Res, m: Measure): HeadsUp {
        val title = huTitle(p, alarm, r)
        val plan = notifPlan(p, now)
        if (!plan.allow) return HeadsUp(title, false, true, null, null)
        val line = (plan.shown.firstOrNull() as? Detail.Field)?.line
        val value = line?.let { huValue(actionKey(p), it, r) } ?: return HeadsUp(title, false, true, null, null)
        val owner = plan.shown.filterIsInstance<Detail.Owner>().firstOrNull()?.let { ownerText(it, r) }
        val content = if (owner == null) value else r.str("link_join", value, owner)
        val fit = huFits(m, title, value, tail = owner != null)
        return HeadsUp(title, fit, fit, value, content)
    }

    /** The compact-copy resource names (EN + zh-TW, referenced by LinkText's map). */
    fun huKeys(): List<String> = ACTIONS.map { HU_PREFIX + it } + listOf(HU_DAYSOFF_ONE, HU_ALARM_UNKNOWN, HV_CHANGE, HV_UNTIL, HV_SKIPS,
        HV_SILENCES_ONE, HV_SILENCES_MANY, HV_RING, "link_join", "link_range")

    /** Value resources LinkText may use for a line (on / off, none, once, default tone, custom tone, unlimited, units). */
    val VALUE_KEYS = listOf("link_v_on", "link_v_off", "link_v_none", "link_v_once", "link_v_sound_default", "link_v_sound_custom",
        "link_v_unlimited", "link_v_minutes", "link_v_seconds", "link_v_times", "link_v_no_group", "link_v_no_label", "link_v_not_paused")

    /** FX2 (UX R4-7): the AM/PM marker never wraps onto a line of its own — the space between [am] / [pm] (the app's
     *  fmt_am / fmt_pm, e.g. "PM" / "下午") and the digit next to it becomes U+00A0. Only that space; nothing else in
     *  [s] changes (24-hour times have no marker and come back as they are). Fmt.timeFull itself is not changed.
     *  [s] is a formatted time / day-and-time (LinkText.time / whenShort), never a whole sentence. */
    fun keepTime(s: String, am: String?, pm: String?): String {
        var out = s
        for (m in listOfNotNull(am, pm).filter { it.isNotBlank() && !it.contains(' ') }.distinct()) {
            val q = Regex.escape(m)
            out = out.replace(Regex("(\\d) ($q)(?![\\p{L}\\p{N}])"), "\$1\u00A0\$2")
                .replace(Regex("($q) (\\d)"), "\$1\u00A0\$2")   // zh: 「下午 10:38」, also glued to a day (「今天下午 10:38」)
        }
        return out
    }

    /** Every resource name this object can return (the string-parity test checks each one exists in EN and zh-TW). */
    fun allKeys(): List<String> =
        Tense.values().flatMap { t -> ACTIONS.map { t.prefix + it } } +
            listOf(WANT_ONE_DAY_OFF, WANT_SKIP_AT, "link_silences_one", "link_silences_many", "link_st_applied", "link_st_waiting", "link_st_asked", "link_st_denied", "link_st_expired", "link_st_refused",
                ST_UNDONE, ST_ALLOWED, "link_why_level", "link_why_unknown", "link_why_link_off", "link_why_late", "link_why_bad", "link_why_other",
                "link_why_revoked", "link_why_quota", "link_owner_you", "link_owner_agent", "link_owner_app", "link_label_changed",
                "link_ago_now", "link_ago_min", "link_ago_hours", "link_ago_days", "link_line_change", "link_line_value",
                "link_why_group", "link_why_busy") +
            LINE_FIELDS.map { fieldKey(it) } + VALUE_KEYS + huKeys()
}
