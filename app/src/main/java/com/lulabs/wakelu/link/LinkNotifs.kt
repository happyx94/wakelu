package com.lulabs.wakelu.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.link.LinkSettingsActivity

/*
 * Wakelu Link 0.3 — notifications (P6 / P7). Two channels, both SILENT by design (no sound, no vibration: they can
 * arrive at night, and must never add a sound while an alarm rings):
 *   link_changes   "Agent changes"   DEFAULT importance  one per applied agent change, with Undo
 *   link_requests  "Agent requests"  HIGH importance     Allow (needs the phone unlocked) / Deny, for the guard rail
 * While an alarm is ringing every Link notification is posted silently (group alert behavior SUMMARY: no heads-up over
 * the ring screen; both channels have no sound or vibration anyway). FX2 (N2): also while the Sunrise screen's or the
 * wake-up check's notification is up (LinkNotifBudget.quiet).
 * FX2 (M1): every link_change / link_request post goes through LinkNotifBudget (at most 8, the oldest change makes room,
 * a summary "More agent activity" when one is left out, nothing new at 40+ app notifications) and link_change times out
 * after 24 h like a request, so Link can never push 0.2's alarm safety nets past Android's 50-per-app limit.
 * FX2 (N1): the channels are created lazily (ensureChannels: the start reconcile on LinkLocalExec, before any post,
 * LinkSwitch.turnOn), never on the main thread at every process start.
 */
object LinkNotifs {
    const val CH_CHANGES = "link_changes"
    const val CH_REQUESTS = "link_requests"
    private const val GROUP = "com.lulabs.wakelu.link"
    private const val TAG_CHANGE = LinkNotifBudget.TAG_CHANGE
    private const val TAG_REQUEST = LinkNotifBudget.TAG_REQUEST
    private const val TAG_NOTICE = LinkNotifBudget.TAG_NOTICE
    private const val ID_REPLACED = 7390
    /** v1.5.1 (security R2-2(4)): "Wakelu Link started over for this phone" (one-time, changes channel). */
    private const val ID_TAKEOVER = 7391
    /** FX2 (M1): "More agent activity" (LinkNotifBudget.ID_SUMMARY). */
    private const val ID_SUMMARY = LinkNotifBudget.ID_SUMMARY

    const val ACTION_UNDO = "com.lulabs.wakelu.link.UNDO"
    const val ACTION_ALLOW = "com.lulabs.wakelu.link.ALLOW"
    const val ACTION_DENY = "com.lulabs.wakelu.link.DENY"
    const val EXTRA_SEQ = "seq"
    const val EXTRA_CMD = "cmd"

    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    @Volatile private var channelsMade = false
    private val shadow = NotifShadow()

    /** FX2 (N1): the two channels, once per process (createNotificationChannels is idempotent; this skips the binder
     *  calls after the first success). Called on LinkLocalExec / the Link threads, never on every main-thread start. */
    fun ensureChannels(ctx: Context) {
        if (channelsMade) return
        if (createChannels(ctx)) channelsMade = true
    }

    private fun createChannels(ctx: Context): Boolean {
        try {
            val changes = NotificationChannel(CH_CHANGES, ctx.getString(R.string.link_ch_changes), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.link_ch_changes_desc)
                setSound(null, null); enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            val requests = NotificationChannel(CH_REQUESTS, ctx.getString(R.string.link_ch_requests), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.link_ch_requests_desc)
                setSound(null, null); enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            nm(ctx).createNotificationChannels(listOf(changes, requests))
            return true
        } catch (t: Throwable) { Log.w("WakeluLink", "channels failed: ${t.javaClass.simpleName}"); return false }
    }

    /** FX2 (M1): the app's active notifications as the budget sees them (+ this process's posts / cancels of the last
     *  few seconds, which getActiveNotifications may not show yet). */
    private fun activeView(ctx: Context): List<LinkNotifBudget.Active> {
        val now = System.currentTimeMillis()
        val act = try { nm(ctx).activeNotifications.map { LinkNotifBudget.Active(it.tag, it.id, it.postTime) } } catch (t: Throwable) { emptyList() }
        return shadow.merge(act, now)
    }

    private fun cancelKey(ctx: Context, k: LinkNotifBudget.Key, now: Long) {
        try { nm(ctx).cancel(k.tag, k.id) } catch (t: Throwable) {}
        shadow.cancelled(k, now)
    }

    /** FX2 (M1): post [n] as [kind] / [id] within the budget; returns the view after it. */
    private fun post(ctx: Context, view: List<LinkNotifBudget.Active>, kind: LinkNotifBudget.Kind, id: Int, n: Notification): List<LinkNotifBudget.Active> {
        val p = LinkNotifBudget.plan(view, view.size, kind, id)
        val now = System.currentTimeMillis()
        for (k in p.cancel) cancelKey(ctx, k, now)
        if (p.post) {
            nm(ctx).notify(kind.tag, id, n)
            shadow.posted(LinkNotifBudget.Key(kind.tag, id), now)
        } else Log.i("WakeluLink", "notification budget: ${kind.tag} not shown (Agent access has it)")
        if (p.summary != LinkNotifBudget.Summary.NONE) summary(ctx, now)
        return LinkNotifBudget.after(view, p, kind, id, now)
    }

    /** FX2 (M1): "More agent activity" — silent, changes channel, opens Agent access; posted / refreshed only as the
     *  budget's plan says (no count in it, nothing persisted). */
    private fun summary(ctx: Context, now: Long) {
        try {
            val text = ctx.getString(R.string.link_more_text)
            nm(ctx).notify(TAG_NOTICE, ID_SUMMARY, base(ctx, CH_CHANGES, ctx.getString(R.string.link_more_title), silent = true)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setTimeoutAfter(LinkNotifBudget.CHANGE_TIMEOUT_MS)
                .build())
            shadow.posted(LinkNotifBudget.Key(TAG_NOTICE, ID_SUMMARY), now)
        } catch (t: Throwable) {}
    }

    /** FX2 (M1): Agent access was opened — the summary has done its job. */
    fun clearSummary(ctx: Context) {
        cancelKey(ctx, LinkNotifBudget.Key(TAG_NOTICE, ID_SUMMARY), System.currentTimeMillis())
    }

    /** v1.5 (F7): opens Agent access straight into the Allow / Deny dialog of request [commandId]
     *  (LinkSettingsActivity.EXTRA_REVIEW); a request answered or expired meanwhile just shows the screen. */
    private fun reviewPi(ctx: Context, commandId: String, rc: Int): PendingIntent =
        PendingIntent.getActivity(ctx, rc, Intent(ctx, LinkSettingsActivity::class.java).putExtra(LinkSettingsActivity.EXTRA_REVIEW, commandId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PI_FLAGS)

    private fun openPi(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 7300, Intent(ctx, LinkSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PI_FLAGS)

    /** v1.4 (R-M1): FLAG_RECEIVER_FOREGROUND — the tap is delivered on the foreground broadcast queue (no wait behind
     *  background broadcasts) with the foreground receiver timeout. */
    private fun actionPi(ctx: Context, action: String, rc: Int, fill: (Intent) -> Unit): PendingIntent =
        PendingIntent.getBroadcast(ctx, rc, Intent(ctx, LinkActionReceiver::class.java).setAction(action)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND).also(fill), PI_FLAGS)

    private fun icon(ctx: Context) = Icon.createWithResource(ctx, R.drawable.ic_stat_link)

    private fun base(ctx: Context, ch: String, title: String, silent: Boolean): Notification.Builder =
        Notification.Builder(ctx, ch)
            .setSmallIcon(R.drawable.ic_stat_link)   // v1.5 (UX U1-11): agent changes are not alarms
            .setColor(ctx.getColor(R.color.db_accent))
            .setContentTitle(title)
            .setContentIntent(openPi(ctx))
            .setGroup(GROUP)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            // Framework has no setSilent (that's AndroidX NotificationCompat). Same mechanism: a group child with
            // GROUP_ALERT_SUMMARY never alerts (no sound / vibration / heads-up), and no GROUP summary is ever posted
            // (FX2's "More agent activity" notice is a plain member of the group, not setGroupSummary).
            .setGroupAlertBehavior(if (silent) Notification.GROUP_ALERT_SUMMARY else Notification.GROUP_ALERT_ALL)
            .setCategory(Notification.CATEGORY_STATUS)

    fun show(ctx: Context, host: LinkHost, notices: List<Notice>) {
        if (notices.isEmpty()) return
        ensureChannels(ctx)
        var view = activeView(ctx)
        val ringing = try { host.isRinging(ctx) } catch (t: Throwable) { true }
        val silent = LinkNotifBudget.quiet(ringing, view.map { it.tag })   // FX2 (N2): + Sunrise / wake-up check up
        for (n in notices) try {
            when (n) {
                is Notice.Applied -> {
                    val seq = n.change.seq
                    val title = LinkText.msg(ctx, LinkCopy.done(n.change))
                    val b = base(ctx, CH_CHANGES, title, silent).setAutoCancel(true)
                        .setTimeoutAfter(LinkNotifBudget.CHANGE_TIMEOUT_MS)   // FX2 (M1): like a request; Undo stays in Agent access
                    if (LinkCopy.actionKey(n.change) != "unskip") {   // CANCEL_SKIP is not undoable (Changes.undoOf)
                        b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.link_undo),
                            actionPi(ctx, ACTION_UNDO, LinkIds.code(seq)) { it.putExtra(EXTRA_SEQ, seq) })
                            .setAuthenticationRequired(true)   // v1.3 N1: Undo (it runs as the owner) only from an unlocked phone
                            .build())
                    }
                    view = post(ctx, view, LinkNotifBudget.Kind.CHANGE, LinkIds.code(seq), b.build())
                }
                is Notice.Approval -> {
                    val p = n.pending
                    // v1.5.1 (L8, Q2b N1): the whole sentence (with the label) is the EXPANDED title; the collapsed / heads-up
                    // title is the compact one (agent + action + time), so the alarm is named before the line is cut
                    val full = LinkText.msg(ctx, LinkCopy.want(p, n.alarm))
                    // v1.5.1 (security R2-8): the request's own persisted code — notification id and the request code of its
                    // Allow / Deny broadcasts (told apart by their actions) and its Review intent — never a commandId hash
                    val rc = LinkIds.approvalCode(p)
                    val deny = Notification.Action.Builder(icon(ctx), ctx.getString(R.string.link_deny),
                        actionPi(ctx, ACTION_DENY, rc) { it.putExtra(EXTRA_CMD, p.commandId) }).build()
                    // v1.3 (M1) + v1.5 (F7) + v1.5.1 (R2-1 / R2-7): one-tap Allow only for a turn off / skip / pause /
                    // days-off add / one-field edit whose ONE value line is known and shown first; otherwise up to 3 field
                    // lines, "+N more — open to review" and Review, which opens this request's own dialog. The body tap
                    // opens that dialog too. v1.5.1 (L8, Q2b N6): and only when the compact title + value fit the heads-up
                    // (measured; else Review + Deny with the same value-first line).
                    val t = LinkText.approvalNotif(ctx, p, n.alarm)
                    val review = reviewPi(ctx, p.commandId, rc)
                    val b = base(ctx, CH_REQUESTS, t.title, silent)
                        .setShowWhen(false)   // L8: the title gets the room "• now" took; the 24 h expiry is in the expanded text
                        .setContentText(t.content)
                        .setStyle(Notification.BigTextStyle().setBigContentTitle(full).bigText(t.big))
                        .setContentIntent(review)
                        .setAutoCancel(false)
                        .setTimeoutAfter(maxOf(60_000L, p.expiresAt - System.currentTimeMillis()))
                        .addExtras(android.os.Bundle().apply { putString(EXTRA_CMD, p.commandId) })   // ApprovalGone finds it by this
                    if (t.allow) b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.link_allow),
                        actionPi(ctx, ACTION_ALLOW, rc) { it.putExtra(EXTRA_CMD, p.commandId) })
                        .setAuthenticationRequired(true)   // Allow only from an unlocked phone
                        .build())
                    else b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.link_review), review).build())
                    b.addAction(deny)
                    view = post(ctx, view, LinkNotifBudget.Kind.REQUEST, rc, b.build())
                }
                is Notice.ApprovalGone -> { cancelRequest(ctx, n.commandId); view = activeView(ctx) }
                is Notice.Undone -> {
                    val k = LinkNotifBudget.Key(TAG_CHANGE, LinkIds.code(n.seq))
                    cancelKey(ctx, k, System.currentTimeMillis())
                    view = view.filter { it.tag != k.tag || it.id != k.id }
                }
            }
        } catch (t: Throwable) { Log.w("WakeluLink", "notify failed: ${t.javaClass.simpleName}") }
    }

    /** [replaceOnly] (FX2: an Undo tapped in Agent access) = only in place of that change's notification, if it is up;
     *  the screen shows its own toast. */
    fun undoFailed(ctx: Context, seq: Long, replaceOnly: Boolean = false, reason: String? = null) {
        try {
            ensureChannels(ctx)
            val view = activeView(ctx)
            val id = LinkIds.code(seq)
            if (replaceOnly && view.none { it.tag == TAG_CHANGE && it.id == id }) return
            // 1.0 FXC (QR2 NIT-R4): say why when the reason is known ("The alarm no longer exists.")
            val why = LinkCopy.undoFailKey(reason)?.let { LinkText.res(it) }?.takeIf { it != 0 }?.let { ctx.getString(it) }
            val b = base(ctx, CH_CHANGES, ctx.getString(R.string.link_undo_failed), silent = true).setAutoCancel(true)
                .setTimeoutAfter(LinkNotifBudget.CHANGE_TIMEOUT_MS)
            if (why != null) b.setContentText(why)
            post(ctx, view, LinkNotifBudget.Kind.CHANGE, id, b.build())
        } catch (t: Throwable) {}
    }

    /** FX2 (M1): a one-off notice (tag link_notice) — never a NEW one at the package guard. */
    private fun notice(ctx: Context, id: Int, n: () -> Notification) {
        ensureChannels(ctx)
        val view = activeView(ctx)
        if (!LinkNotifBudget.mayAdd(view, view.size, TAG_NOTICE, id)) { Log.i("WakeluLink", "notice $id not shown: 40+ notifications up"); return }
        nm(ctx).notify(TAG_NOTICE, id, n())
        shadow.posted(LinkNotifBudget.Key(TAG_NOTICE, id), System.currentTimeMillis())
    }

    fun replaced(ctx: Context) {
        try {
            notice(ctx, ID_REPLACED) { base(ctx, CH_CHANGES, ctx.getString(R.string.link_replaced_title), silent = true)
                .setContentText(ctx.getString(R.string.link_replaced_text))
                .setStyle(Notification.BigTextStyle().bigText(ctx.getString(R.string.link_replaced_text)))
                .setAutoCancel(true).build() }
        } catch (t: Throwable) {}
    }

    /** v1.5.1 (R2-8): the Allow / Deny notification of [commandId] — found by the command id it carries in its extras
     *  (its id is the approval's own code); one posted by an earlier build (id = the commandId hash) is cancelled too. */
    private fun cancelRequest(ctx: Context, commandId: String) {
        val now = System.currentTimeMillis()
        try {
            for (sb in nm(ctx).activeNotifications) {
                if (sb.tag == TAG_REQUEST && sb.notification.extras?.getString(EXTRA_CMD) == commandId) cancelKey(ctx, LinkNotifBudget.Key(sb.tag, sb.id), now)
            }
        } catch (t: Throwable) {}
        try { nm(ctx).cancel(TAG_REQUEST, commandId.hashCode()) } catch (t: Throwable) {}
    }

    /** v1.5.1 (security R2-2(4)): a register gave this phone NEW credentials although it held a device key — another
     *  phone took over Link while it was off here. Posted once, when that register happened (LinkSync); the Link screen
     *  keeps the same sentence as a line until the owner dismisses it (LinkState.takeoverAt). */
    fun takeover(ctx: Context) {
        try {
            val text = ctx.getString(R.string.link_takeover_text)
            notice(ctx, ID_TAKEOVER) { base(ctx, CH_CHANGES, ctx.getString(R.string.link_takeover_title), silent = true)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true).build() }
        } catch (t: Throwable) {}
    }

    /** Every open Allow / Deny notification (Link went off: they can't be answered any more). */
    fun cancelRequests(ctx: Context) {
        val now = System.currentTimeMillis()
        try { for (sb in nm(ctx).activeNotifications) if (sb.tag == TAG_REQUEST) cancelKey(ctx, LinkNotifBudget.Key(sb.tag, sb.id), now) } catch (t: Throwable) {}
    }
}

/* Undo / Allow / Deny taps (exported = false: only this app's own PendingIntents reach it). Does no network: the action
 * runs on LinkLocalExec against the local store (v1.4 R-M1: never queued behind a sync's network calls; it waits at most
 * for one LinkLocal section), then one expedited sync acks and uploads. finish() runs exactly once: when the action is
 * done, or after 8 s at the latest (the broadcast never runs into the receiver timeout; the action still completes). */
class LinkActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        if (!LinkStore.unlocked(ctx)) return
        val pr = goAsync()
        val once = FinishOnce { pr.finish() }
        val timer = Handler(Looper.getMainLooper())
        val timeout = Runnable { if (!once.finished) Log.w("WakeluLink", "action still running after 8 s: broadcast finished"); once.run() }
        timer.postDelayed(timeout, LinkReliability.ACTION_FINISH_MS)
        val queued = LinkLocalExec.submit {
            try {
                when (intent.action) {
                    LinkNotifs.ACTION_UNDO -> LinkActions.undo(ctx, intent.getLongExtra(LinkNotifs.EXTRA_SEQ, -1L))
                    LinkNotifs.ACTION_ALLOW -> intent.getStringExtra(LinkNotifs.EXTRA_CMD)?.let { LinkActions.decide(ctx, it, allow = true) }
                    LinkNotifs.ACTION_DENY -> intent.getStringExtra(LinkNotifs.EXTRA_CMD)?.let { LinkActions.decide(ctx, it, allow = false) }
                }
            } finally { timer.removeCallbacks(timeout); once.run() }
        }
        if (!queued) { timer.removeCallbacks(timeout); once.run() }
    }
}

/* The owner's answers, on LinkLocalExec (never a network call; jobs do that). Shared by the notification actions and
 * the settings screen. Each holds LinkLocal for its plan / apply / commit / notify section only. */
object LinkActions {
    /** Undo works even if Link was switched off meanwhile (it is a local change by the owner). [fromApp] (FX2: the
     *  Agent activity row) = a failure only replaces that change's notification if it is up (the screen toasts it). */
    fun undo(ctx: Context, seq: Long, fromApp: Boolean = false): Boolean {
        if (seq <= 0) return false
        val host = LinkHost.of(ctx) ?: return false
        val ok = LinkLocal.run {
            val (st, r) = SyncPlan.undo(seq, LinkStore.read(ctx), LinkEnv(ctx, host))
            LinkStore.update(ctx) { it.copy(undone = st.undone) }
            val done = r is SyncPlan.UndoResult.Done
            if (done) LinkNotifs.show(ctx, host, listOf(Notice.Undone(seq)))
            else LinkNotifs.undoFailed(ctx, seq, replaceOnly = fromApp, reason = (r as? SyncPlan.UndoResult.NotPossible)?.reason)
            done
        }
        LinkJobs.uploadSoon(ctx)
        Link.notifyListeners()
        return ok
    }

    /**
     * v1.3 S1/S2: the owner changed an agent on THIS phone (access level, removal, setup key copied). The phone's own
     * agent table is saved even if Link went off meanwhile; while Link is on, open approvals that no longer pass
     * (removed agent, or a level that no longer allows them) are dropped with a rejected ack, as SyncPlan.agentsChanged
     * decides. Runs on LinkExec.
     */
    fun agents(ctx: Context, f: (List<LocalAgent>) -> List<LocalAgent>) {
        val host = LinkHost.of(ctx)
        val acks = LinkLocal.run {
            val cur0 = LinkStore.read(ctx)
            if (host == null || !cur0.enabled) {
                LinkStore.update(ctx) { it.copy(agents = f(it.agents)) }
                return@run emptyList<Ack>()
            }
            val out = SyncPlan.agentsChanged(f(cur0.agents), cur0, LinkEnv(ctx, host))
            LinkStore.update(ctx) { cur ->
                if (!cur.enabled) cur.copy(agents = out.state.agents)
                else cur.copy(agents = out.state.agents, pending = out.state.pending, ledger = out.state.ledger,
                    unsentAcks = (cur.unsentAcks + out.acks).takeLast(LinkState.UNSENT_MAX))
            }
            LinkNotifs.show(ctx, host, out.notices)
            out.acks
        }
        if (acks.isNotEmpty()) LinkJobs.syncNow(ctx, "agents")
        Link.notifyListeners()
    }

    fun decide(ctx: Context, commandId: String, allow: Boolean): Boolean {
        val host = LinkHost.of(ctx) ?: return false
        if (!LinkStore.enabled(ctx)) { LinkNotifs.cancelRequests(ctx); return false }
        val acked = LinkLocal.run {
            val out = SyncPlan.decide(commandId, allow, LinkStore.read(ctx), LinkEnv(ctx, host))
            LinkStore.commitSync(ctx) { cur -> cur.copy(pending = out.state.pending, ledger = out.state.ledger,
                unsentAcks = (cur.unsentAcks + out.acks).takeLast(LinkState.UNSENT_MAX)) }
            LinkNotifs.show(ctx, host, out.notices)
            LinkStore.commitSync(ctx) { cur -> SyncPlan.notifiedAfter(cur, out.notices) }   // R-N6
            out.acks.isNotEmpty()
        }
        LinkJobs.syncNow(ctx, if (allow) "allow" else "deny")   // delivers the queued ack + uploads
        Link.notifyListeners()
        return acked
    }
}
