package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.X02Notifs
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.Op
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.RestoreReport
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.daysoff.normalized
import com.lulabs.wakelu.daysoff.prunedBefore
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/*
 * 0.2 (lane A): the 0.2 mutations behind AlarmRepo — outside changes (SET_ALARM, wakelu://, later Link), days off,
 * restore, guard-rail approvals, "I'm up". Each runs INSIDE one RepoOps.mutate lambda on the fresh store (coordinator
 * rule (d)), executes the Op through AlarmRepo's own transaction bodies (saveTx / setEnabledTx / skipNextTx /
 * cancelSkipTx / pauseTx — the same code the UI uses), then re-arms + widgets via RepoOps.after. Lock order:
 * applyLock → Store.lock → ChangeStore lock (nothing that holds Store.lock ever takes applyLock).
 */
object X02Repo {
    private const val TAG = "Wakelu"
    const val APPROVAL_TTL_MS = 10 * 60_000L
    private val applyLock = Any()
    private val pending = ConcurrentHashMap<String, X02Request>()

    /** Run an outside change from [by] ("app:<pkg>", "deeplink", later "agent:<name>"). NEEDS_APPROVAL results get a
     *  single-use token in [X02Request] (see [requestFor]). Never throws. */
    fun applyExternal(ctx: Context, change: ExternalChange, by: String): ApplyResult {
        val app = ctx.applicationContext ?: ctx
        synchronized(applyLock) {
            var r = ApplyResult(ApplyStatus.REJECTED, "internal:not-run")
            var logged: Change? = null
            try {
                RepoOps.mutate(app, "external", by = by, log = false, inLock = { d1 -> logged = logResult(app, r, d1) }) { d0, now ->
                    r = X02Data.apply(d0, ChangeStore.read(app), change, by, now, AlarmScheduler.zone())
                    val op = r.op
                    if (r.status == ApplyStatus.APPLIED && op != null) execOp(d0, op, now) else d0
                }
            } catch (t: Throwable) {
                Log.e(TAG, "applyExternal failed: ${t.javaClass.simpleName}")
                return ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
            }
            // NEEDS_APPROVAL: the log entry itself is the pending request (Phase B #9) — token "seq:<n>", see tokenOf.
            (r.op as? Op.Delete)?.let { op ->
                try { app.getSystemService(android.app.NotificationManager::class.java)
                    .cancel(com.lulabs.wakelu.alarm.Notifs.TAG_MISSED, op.alarmId.toInt()) } catch (t: Throwable) { }
            }
            Log.i(TAG, "external by=$by ${change.javaClass.simpleName} -> ${r.status} ${r.reason}")
            return r.copy(change = logged ?: r.change)
        }
    }

    /** The approval token for a NEEDS_APPROVAL result of [applyExternal] (null = none): "seq:<log seq>". The pending
     *  log entry is the source of truth (R5a S1 / Phase B #9), so the token survives process death; single use is
     *  enforced by the log (External.approve / deny answer DUPLICATE once decided). */
    fun tokenOf(r: ApplyResult): String? {
        if (r.status != ApplyStatus.NEEDS_APPROVAL) return null
        val seq = r.change?.seq ?: return null
        return if (seq > 0L) SEQ + seq else null
    }

    private const val SEQ = "seq:"

    /** F4 (emulator QA E4): the dry run a confirm-first outside change gets BEFORE its confirm screen opens. External.apply
     *  is pure (nothing is stored; the same dedupe → validate → guard order [applyExternal] runs), here on the current
     *  store + log. REJECTED: its refusal entry is appended exactly as [applyExternal] logs a REJECTED result (the Change
     *  as built, nothing else) and nothing changes; DUPLICATE: nothing logged (as always); APPLIED / NEEDS_APPROVAL:
     *  nothing logged — the caller opens the confirm screen and Allow runs [resolve] → [applyExternal] as before.
     *  null = the dry run itself failed (the caller then opens the confirm screen as before). Never throws. */
    fun preCheck(ctx: Context, change: ExternalChange, by: String): ApplyResult? {
        val app = ctx.applicationContext ?: ctx
        synchronized(applyLock) {
            return try {
                val now = System.currentTimeMillis()
                val zone = AlarmScheduler.zone()
                // F9 NIT-1: judge the dry run on the store as the real apply will see it (RepoOps.mutate settles a
                // pending zone hop first): settle the in-memory read copy only; it is never written here.
                val d = ZoneHop.settle(Store.read(app), zone, now) { Log.e(TAG, it) }
                val r = X02Data.apply(d, ChangeStore.read(app), change, by, now, zone)
                val logged = if (r.status == ApplyStatus.REJECTED) r.change?.let { ChangeStore.append(app, it) } else null
                Log.i(TAG, "external by=$by ${change.javaClass.simpleName} -> ${r.status} ${r.reason} (pre-check)")
                r.copy(change = logged ?: r.change)
            } catch (t: Throwable) {
                Log.e(TAG, "preCheck failed: ${t.javaClass.simpleName}")
                null
            }
        }
    }

    /** Register an outside change that must be confirmed before it runs at all (deep link with confirm = true).
     *  FX1 (emulator QA vc14 F16 item 5): a repeat of a request that is still waiting here — the same caller and the
     *  same non-empty request id (External's dedupe key) — IS that request: it gets the waiting request's own token
     *  (ConfirmMerge.twinOf), so the open confirm card already lists it (no second line, no re-arm, the count right)
     *  and a closed one opens again for it. Its 10 minutes still run from the first request. Before FX1 every repeat
     *  got a new token and was deduped only at Allow ("Done 1 of 2 — … already done earlier"). */
    fun requestFor(change: ExternalChange, by: String): String {
        val now = System.currentTimeMillis()
        purge(now)
        val key = com.lulabs.wakelu.ui.x02.ConfirmMerge.ridKey(by, change.requestId)
        com.lulabs.wakelu.ui.x02.ConfirmMerge.twinOf(pending.values.filter { it.seq == 0L }.map {
            com.lulabs.wakelu.ui.x02.ConfirmMerge.Waiting(it.token, com.lulabs.wakelu.ui.x02.ConfirmMerge.ridKey(it.by, it.change.requestId), it.createdAt)
        }, key)?.let { return it }
        val tok = UUID.randomUUID().toString()
        pending[tok] = X02Request(tok, 0L, change, by, now)
        return tok
    }

    /** The confirm-first requests past [APPROVAL_TTL_MS] (or more than a minute in the future: a clock change) leave. */
    private fun purge(now: Long) {
        pending.entries.removeIf { now - it.value.createdAt > APPROVAL_TTL_MS || now < it.value.createdAt - 60_000L }
    }

    /** F6 (R5-delta2 N2): for a DUPLICATE "dup:NEEDS_APPROVAL" answer to [change] from [by] — can that earlier request
     *  still be answered (LinkFeedback.waitingLive on the current log, the same [APPROVAL_TTL_MS] window as
     *  [pendingRequest])? false = its confirm window passed: the toast says "expired", never "waiting". Reads only;
     *  never throws (a failed read = false: nothing changed either way, and "try again" is the safe advice). */
    fun waitingLive(ctx: Context, change: ExternalChange, by: String): Boolean = try {
        com.lulabs.wakelu.ui.x02.LinkFeedback.waitingLive(ChangeStore.read(ctx.applicationContext ?: ctx), by,
            change.requestId, System.currentTimeMillis(), APPROVAL_TTL_MS)
    } catch (t: Throwable) { false }

    /** The request behind [token] if it is still waiting and younger than [APPROVAL_TTL_MS], else null. */
    fun pendingRequest(ctx: Context, token: String, now: Long): X02Request? {
        purge(now)
        if (!token.startsWith(SEQ)) return pending[token]
        val seq = token.removePrefix(SEQ).toLongOrNull() ?: return null
        val c = X02Data.pendingEntry(ChangeStore.read(ctx.applicationContext ?: ctx), seq) ?: return null
        // FX2 N5 (defence in depth): an agent's waiting change is the user's to Allow/Deny in Link's own dialog and
        // notification (LinkActions), never through an X02 confirm-card token; resolve() gets null for it too.
        if (c.by.startsWith("agent:")) return null
        val req = c.request ?: return null
        if (now - c.at > APPROVAL_TTL_MS || now < c.at - 60_000L) return null
        return X02Request(token, seq, req, c.by, c.at)
    }

    /** Owner's tap. seq > 0: a NEEDS_APPROVAL log entry (External.approve / deny it); seq 0: a confirm-first deep link
     *  (allow = apply normally; deny = nothing ran, log the refusal). Token consumed either way. */
    fun resolve(ctx: Context, token: String, allow: Boolean): ApplyResult? {
        val app = ctx.applicationContext ?: ctx
        val now = System.currentTimeMillis()
        val req = pendingRequest(app, token, now) ?: return null
        if (req.seq == 0L) {
            if (pending.remove(token) == null) return null   // single use, even across a double tap
            // Confirm-first deep link: nothing ran yet. Allow = apply it; if the guard rail then asks for approval of
            // this very request, the owner's Allow already is that approval (resolved at once, same token flow).
            if (!allow) {
                val c = Change(seq = 0, at = now, by = req.by, action = X02Data.actionOf(req.change),
                    status = ApplyStatus.REJECTED, requestId = req.change.requestId, note = "guard:denied")
                val logged = try { ChangeStore.append(app, c) } catch (t: Throwable) { null }
                return ApplyResult(ApplyStatus.REJECTED, "guard:denied", "", null, logged)
            }
            val r = applyExternal(app, req.change, req.by)
            val tok = tokenOf(r) ?: return r
            return resolve(app, tok, true)
        }
        synchronized(applyLock) {
            if (!allow) {
                val d = X02Data.deny(ChangeStore.read(app), req.seq, now)
                val logged = d.change?.let { ChangeStore.append(app, it) }
                Log.i(TAG, "external denied by=${req.by} -> ${d.status} ${d.reason}")
                return d.copy(change = logged ?: d.change)
            }
            var r = ApplyResult(ApplyStatus.REJECTED, "internal:not-run")
            var logged: Change? = null
            try {
                RepoOps.mutate(app, "external-approved", by = req.by, log = false, inLock = { d1 -> logged = logResult(app, r, d1) }) { d0, t ->
                    r = X02Data.approve(d0, ChangeStore.read(app), req.seq, t, AlarmScheduler.zone())
                    val op = r.op
                    if (r.status == ApplyStatus.APPLIED && op != null) execOp(d0, op, t) else d0
                }
            } catch (t: Throwable) {
                return ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName)
            }
            Log.i(TAG, "external approved by=${req.by} -> ${r.status} ${r.reason}")
            return r.copy(change = logged ?: r.change)
        }
    }

    /** Owner's Undo of log entry [seq] (Recent changes / Undo action). */
    fun undo(ctx: Context, seq: Long): ApplyResult {
        val app = ctx.applicationContext ?: ctx
        synchronized(applyLock) {
            var r = ApplyResult(ApplyStatus.REJECTED, "internal:not-run")
            var logged: Change? = null
            try {
                RepoOps.mutate(app, "undo", by = "user", log = false, inLock = { d1 -> logged = logResult(app, r, d1) }) { d0, now ->
                    r = X02Data.undo(d0, ChangeStore.read(app), seq, now, AlarmScheduler.zone())
                    val op = r.op
                    if (r.status == ApplyStatus.APPLIED && op != null) execOp(d0, op, now) else d0
                }
            } catch (t: Throwable) { return ApplyResult(ApplyStatus.REJECTED, "internal:" + t.javaClass.simpleName) }
            return r.copy(change = logged ?: r.change)
        }
    }

    /** Append the result's Change with `after` replaced by the alarm as it will be stored ([d1] = the final data inside
     *  the store critical section, R5c N-2; DUPLICATE: nothing to log). */
    private fun logResult(ctx: Context, r: ApplyResult, d1: StoreData): Change? {
        val c = r.change ?: return null
        if (r.status == ApplyStatus.DUPLICATE) return null
        val stored = if (r.status == ApplyStatus.APPLIED && c.action != ChangeAction.DELETE && r.alarmUuid.isNotEmpty())
            d1.alarmByUuid(r.alarmUuid) else null
        return ChangeStore.append(ctx, if (stored != null) c.copy(after = stored) else c)
    }

    /** One Op on the fresh store through AlarmRepo's own transaction bodies. */
    internal fun execOp(d: StoreData, op: Op, now: Long): StoreData = when (op) {
        is Op.Create -> AlarmRepo.saveTx(d, op.alarm.copy(id = 0L, groupId = op.groupId), now).first
        is Op.Update -> AlarmRepo.saveTx(d, op.alarm.copy(id = op.alarmId), now).first
        is Op.SetEnabled -> AlarmRepo.setEnabledTx(d, listOf(op.alarmId), op.enabled, now)
        is Op.SkipNext -> AlarmRepo.skipNextTx(d, op.alarmId, now).first
        is Op.CancelSkip -> AlarmRepo.cancelSkipTx(d, op.alarmId, now)
        is Op.Pause -> AlarmRepo.pauseTx(d, listOf(op.alarmId), op.until, now)
        is Op.Delete -> d.withoutAlarms(listOf(op.alarmId))
        is Op.SetDaysOff -> daysOffTx(d, op.calendar, now)
    }

    // ---------------------------------------------------------------- days off (owner, Settings › Days off)

    internal fun daysOffTx(d0: StoreData, cal: DaysOffCalendar, now: Long): StoreData {
        val today = LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), AlarmScheduler.zone())
        val c = try { cal.normalized().prunedBefore(today.minusDays(30)) } catch (t: Throwable) { cal }
        if (c == d0.daysOff) return d0
        var d = d0.withDaysOff(c)
        // R5b S2: settle with the calendar as it was BEFORE (d0): a ring already due still rings.
        for (a in d0.alarms) d = d.withState(RepoOps.calendarChanged(d0, a, d.state(a.id), now))
        return d
    }

    fun setDaysOff(ctx: Context, cal: DaysOffCalendar): Boolean {
        val app = ctx.applicationContext ?: ctx
        var old: DaysOffCalendar? = null
        var new: DaysOffCalendar? = null
        var at = 0L
        try {
            RepoOps.mutate(app, "days-off", by = "user", log = false) { d0, now ->
                at = now; old = d0.daysOff
                daysOffTx(d0, cal, now).also { new = it.daysOff }
            }
        } catch (t: Throwable) { Log.e(TAG, "setDaysOff failed: $t"); return false }
        val o = old ?: return false
        val n = new ?: return false
        if (o != n) logDaysOff(app, o, n, at)
        return true
    }

    private fun logDaysOff(ctx: Context, o: DaysOffCalendar, n: DaysOffCalendar, at: Long) {
        val notes = ArrayList<String>()
        for (r in n.ranges) if (r !in o.ranges) notes.add(X02Data.daysOffNote("add", r))
        for (r in o.ranges) if (r !in n.ranges) notes.add(X02Data.daysOffNote("remove", r))
        if (o.usHolidays != n.usHolidays || o.holidays != n.holidays || o.workdays != n.workdays) {
            // HyperOS N-R2: one detail note per calendar edit ("daysoff:calendar:us:on", ":hol-off:us.mlk", …) so Recent
            // changes can say what changed; any failure = the bare "daysoff:calendar" as before (display only).
            val cal = try { com.lulabs.wakelu.ui.x02.DaysOffLog.calendarNotes(o, n) } catch (t: Throwable) { emptyList() }
            notes.addAll(cal.ifEmpty { listOf("daysoff:calendar") })
        }
        for (note in notes) ChangeStore.append(ctx, Change(seq = 0, at = at, by = "user", action = ChangeAction.DAYS_OFF,
            status = ApplyStatus.APPLIED, note = note))
    }

    // ---------------------------------------------------------------- restore (SAF file)

    fun restore(ctx: Context, doc: BackupDoc, mode: RestoreMode): RestoreReport? {
        val app = ctx.applicationContext ?: ctx
        var rep: RestoreReport? = null
        var at = 0L
        try {
            // R5c N-11: stamped "restore" (X02Stamp keeps Restore's own updatedBy = "restore"; createdBy "user", R5a S9).
            RepoOps.mutate(app, "restore", by = "restore", log = false) { d0, now ->
                at = now
                val r = X02Data.restore(d0, doc, mode, now, AlarmScheduler.zone()) ?: return@mutate d0
                rep = r.second
                r.first
            }
        } catch (t: Throwable) { Log.e(TAG, "restore failed: $t"); return null }
        val report = rep ?: return null
        X02Data.restoreChange(report, mode, at)?.let { ChangeStore.append(app, it) }
        Log.i(TAG, "restore mode=$mode added=${report.added} removed=${report.removed}")
        return report
    }

    // ---------------------------------------------------------------- wake-up check

    /** "I'm up": Engine.onWakeConfirmed (check + re-ring cancelled), notification removed. false = no check pending. */
    fun confirmAwake(ctx: Context, alarmId: Long, forRingAt: Long? = null): Boolean {
        val app = ctx.applicationContext ?: ctx
        var had = false
        var stale = false
        RepoOps.mutate(app, "wake-confirmed", by = "user", log = false) { d, now ->
            val a = d.alarm(alarmId) ?: return@mutate d
            val s = d.state(alarmId)
            had = s.wakePromptAt != 0L || s.wakeRingAt != 0L
            if (!had) return@mutate d
            // R5b N2: an "I'm up" for an OLDER check (forRingAt != current wakeRingAt) is ignored: the current
            // check still prompts / re-rings.
            if (forRingAt != null && forRingAt != s.wakeRingAt) { stale = true; return@mutate d }
            val (a2, s2) = RepoOps.wakeConfirmed(d, a, s, now, AlarmScheduler.zone(), forRingAt)
            d.withAlarm(a2).withState(s2)
        }
        if (stale) { Log.i(TAG, "stale I'm up ignored alarm=$alarmId"); return true }
        X02Notifs.cancelStillUp(app, alarmId)
        Log.i(TAG, "wake confirmed alarm=$alarmId pending=$had")
        return had
    }
}
