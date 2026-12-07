package com.lulabs.wakelu.ui.link

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.AgentTable
import com.lulabs.wakelu.link.Link
import com.lulabs.wakelu.link.LinkActions
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkLocalExec
import com.lulabs.wakelu.link.LinkNotifs
import com.lulabs.wakelu.link.LinkUiExec
import com.lulabs.wakelu.link.PushPolicy
import com.lulabs.wakelu.link.PushTrust
import com.lulabs.wakelu.link.LinkDevice   // 1.0 FXC (SHOULD-R1)
import com.lulabs.wakelu.link.LinkHost
import com.lulabs.wakelu.link.LinkHttp
import com.lulabs.wakelu.link.LinkStore
import com.lulabs.wakelu.link.LinkSwitch
import com.lulabs.wakelu.link.LinkSync
import com.lulabs.wakelu.link.LinkText
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.PendingApproval
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp

/*
 * Settings -> "Agent access (Wakelu Link)" / 「代理程式存取（Wakelu Link）」 (PROTOCOL §10).
 *   1. the switch (OFF by default) + status line         2. "Waiting for you": open Allow / Deny requests
 *   3. Connected agents (access level, last seen; Change access / Copy setup key once / Remove access)
 *   4. Agent activity (agent changes + refused attempts, newest first; FX2: an undoable change opens "Undo this change?",
 *      a waiting request opens its Allow / Deny dialog)                    5. What Link shares (the explainer)
 * Network calls (agents list, level, revoke, setup key) run on LinkUiExec and only while Link is on; Allow / Deny and the
 * phone's own agent table run on LinkLocalExec (v1.4 R-M1: neither waits behind a sync's network calls).
 */
class LinkSettingsActivity : Activity() {
    companion object {
        /** v1.5 (F7): the commandId whose Allow / Deny dialog opens on arrival (the request notification's Review / tap). */
        const val EXTRA_REVIEW = "com.lulabs.wakelu.link.REVIEW"
    }

    private lateinit var screen: CollapsingScreen
    private var review: String? = null
    private val listener: () -> Unit = { render() }
    private var agents: List<LinkWire.AgentInfo>? = null
    private var agentsFailed = false
    private var loading = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!com.lulabs.wakelu.BuildFlavor.link(this)) { finish(); return }   // 1.0 lane P: the Play build has no Link
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.link_title))
        screen.setSub(getString(R.string.link_title_sub))
        setContentView(screen.root)
        // a re-created activity (rotation) does not open the dialog a second time
        if (savedInstanceState == null) review = intent?.getStringExtra(EXTRA_REVIEW)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_REVIEW)?.let { review = it }
    }

    override fun onResume() {
        super.onResume()
        Link.addListener(listener)
        LinkHost.of(this)?.addListener(listener)
        render()
        loadAgents()
        openReview()
        // FX2 (M1): Agent access is open — the "More agent activity" notification has done its job (off the main thread)
        val app = applicationContext
        LinkLocalExec.submit { LinkNotifs.clearSummary(app) }
    }

    /** v1.5 (F7): the request the notification named, if it is still waiting (answered / expired / Link off: no dialog). */
    private fun openReview() {
        val id = review ?: return
        review = null
        val st = LinkStore.read(this)
        val p = if (st.enabled) st.pending.firstOrNull { it.commandId == id } else null
        if (p == null) return
        val a = LinkHost.of(this)?.store(this)?.alarmByUuid(p.alarmUuid)
        answer(p, a, LinkText.msg(this, LinkCopy.want(p, a)))
    }

    override fun onPause() {
        Link.removeListener(listener)
        LinkHost.of(this)?.removeListener(listener)
        super.onPause()
    }

    private fun section(title: Int): LinearLayout {
        screen.content.addView(Ui.sectionHeader(this, getString(title)), lp(MATCH, WRAP))
        val card = Ui.card(this)
        screen.content.addView(card, lp(MATCH, WRAP))
        return card
    }

    private fun addRow(card: LinearLayout, v: android.view.View) {
        if (card.childCount > 0) card.addView(Ui.divider(this))
        card.addView(v, lp(MATCH, WRAP))
    }

    private fun para(card: LinearLayout, res: Int, colorId: Int = R.color.db_text_2) {
        val t = Ui.text(this, getString(res), 15f, colorId, 400)
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 10))
        card.addView(t, lp(MATCH, WRAP))
    }

    private fun toast(res: Int) = Toast.makeText(applicationContext, getString(res), Toast.LENGTH_SHORT).show()

    /** 0.4 lane-R1:batt: the same test as Alarm check's battery row (HealthChecks); unknown = no hint. */
    private fun batteryUnrestricted(): Boolean = try {
        getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    } catch (t: Throwable) { true }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val st = LinkStore.read(this)
        val blocked = LinkSwitch.canTurnOn(this)
        val y = screen.scroll.scrollY
        screen.content.removeAllViews()

        // 1. switch
        val top = Ui.card(this)
        screen.content.addView(top, Ui.cardLp(this, 8))
        val status = if (!st.enabled && blocked != LinkSwitch.Blocked.NONE) getString(R.string.link_status_unavailable) else LinkText.status(this, st)
        val row = Ui.row(this, getString(R.string.link_switch), status)   // v1.5 (UX U1-2): never capped
        val sw = OneUiSwitch(this)
        sw.isChecked = st.enabled
        sw.isEnabled = st.enabled || blocked == LinkSwitch.Blocked.NONE
        sw.contentDescription = getString(R.string.link_switch)
        sw.onUserToggle = { s, on -> s.isChecked = !on; ask(on, s) }
        row.setTrailing(sw)
        if (sw.isEnabled) row.onClick { ask(!st.enabled, sw) }
        top.addView(row, lp(MATCH, WRAP))
        top.addView(Ui.divider(this))
        para(top, R.string.link_intro)   // v1.5 (UX U1-8): what Link is, on and off
        if (st.takeoverAt > 0) {
            // v1.5.1 (security R2-2(4)): this phone got NEW Link credentials although it held a key — another phone took
            // over Link while it was off here. Stays until dismissed (the notification was posted once, at that register).
            top.addView(Ui.divider(this))
            para(top, R.string.link_takeover_text, R.color.db_text)
            val ok = Ui.textButton(this, getString(R.string.link_takeover_ok)) {
                val app = applicationContext
                LinkLocalExec.submit {
                    LinkStore.update(app) { it.copy(takeoverAt = 0) }
                    main.post { render() }
                }
            }
            ok.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 12))
            top.addView(ok, lp(WRAP, WRAP))
        }
        if (st.enabled) {
            top.addView(Ui.divider(this))
            // v1.4: as the server sees it. 1.0 FXC: "checking" until the push state is known (QE1 NIT-1), and push that
            // works but that this phone may hold back says Wakelu also checks every 30 min (SHOULD-R1, PushTrust)
            val why = if (PushPolicy.working(st)) LinkDevice.why(this, st) else PushTrust.Why.NONE
            para(top, when (PushTrust.line(st, why, System.currentTimeMillis())) {
                PushTrust.Line.ON -> R.string.link_push_on
                PushTrust.Line.UNSURE -> R.string.fxc_link_push_unsure
                PushTrust.Line.CHECKING -> R.string.fxc_link_push_checking
                else -> R.string.link_push_off
            })
        }
        // 0.4 lane-R1:hint (0.3 SHOULD-R1, HyperOS QR2): with battery optimization on, HyperOS kept background
        // push pings from waking Wakelu, so agent changes waited for the next app open. Link on or off.
        if (com.lulabs.wakelu.alarm.HealthChecks.isXiaomi() && !batteryUnrestricted()) {
            top.addView(Ui.divider(this))
            para(top, R.string.clocks_link_bg_hint)
            val open = Ui.textButton(this, getString(R.string.clocks_link_bg_open)) {
                startActivity(com.lulabs.wakelu.ui.Nav.alarmCheck(this))
            }
            open.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 12))
            top.addView(open, lp(WRAP, WRAP))
        }

        // 2. waiting for the owner
        if (st.enabled && st.pending.isNotEmpty()) {
            val card = section(R.string.link_sec_waiting)
            val d = LinkHost.of(this)?.store(this)
            for (p in st.pending.sortedBy { it.at }) {
                val a = d?.alarmByUuid(p.alarmUuid)
                val title = LinkText.msg(this, LinkCopy.want(p, a))
                val r = Ui.row(this, title, getString(R.string.link_expires, LinkText.whenShort(this, p.expiresAt)))   // U1-2: wraps
                addRow(card, r.onClick { answer(p, a, title) })
            }
        }

        // 3. connected agents
        if (st.enabled) {
            val card = section(R.string.link_sec_agents)
            val list = agents
            when {
                list == null && agentsFailed -> para(card, R.string.link_agents_failed)
                list == null -> para(card, R.string.link_agents_loading)
                list.isEmpty() -> para(card, R.string.link_agents_none)
                else -> for (ag in list) {
                    val name = LinkCopy.agentName(ag.name)
                    val seen = if (ag.lastSeenAt > 0) getString(R.string.link_agent_seen, LinkText.whenShort(this, ag.lastSeenAt))
                    else getString(R.string.link_agent_never)
                    // v1.3 S1/S2: the level shown is the one commands actually run at on this phone (server level capped by
                    // the phone's own table); an agent never confirmed here is capped to its own alarms.
                    val row = AgentTable.row(ag, st.agents)
                    val lvl = row.level
                    var sub = if (row.removed || lvl == null) getString(R.string.link_agent_revoked) else getString(R.string.link_join, LinkText.level(this, lvl), seen)
                    if (!row.removed && !row.confirmed && ag.level == AgentLevel.FULL) sub += "\n" + getString(R.string.link_agent_unconfirmed)
                    val r = Ui.row(this, name, sub)   // v1.5 (F2): the summary wraps fully
                    // still tappable while only the PHONE has removed it (server call failed): retry Remove, or re-enrol
                    addRow(card, if (ag.revoked) r else r.onClick { agentMenu(ag) })
                }
            }
        }

        // 4. activity (local change log: shown even while Link is off)
        val host = LinkHost.of(this)
        if (host != null) {
            val card = section(R.string.link_sec_activity)
            val rows = try { LinkCopy.activity(host.changeLog(this).entries, st.pending, st.undone) } catch (t: Throwable) { emptyList() }
            if (rows.isEmpty()) para(card, R.string.link_activity_none)
            for (r in rows) {
                // v1.5.1 (L7 fix 5): "Not done (reason)" through a resource — full-width brackets in zh-TW 「未執行（…）」
                val rowStatus = LinkText.str(this, r.statusKey).let { k -> r.reasonKey?.let { getString(R.string.link_status_reason, k, LinkText.str(this, it)) } ?: k }
                val line = LinkText.msg(this, r.msg)
                val v = Ui.row(this, line, getString(R.string.link_join, LinkText.whenShort(this, r.at), rowStatus))   // U1-2: wraps
                // FX2 (M1): Undo / Allow / Deny never depend on the notification still being there (budget, 24 h, a swipe)
                val p = r.waitingCommandId?.let { id -> if (st.enabled) st.pending.firstOrNull { it.commandId == id } else null }
                when {
                    r.undoable -> v.onClick { askUndo(r.seq, line) }
                    p != null -> v.onClick {
                        val a = try { host.store(this).alarmByUuid(p.alarmUuid) } catch (t: Throwable) { null }
                        answer(p, a, LinkText.msg(this, LinkCopy.want(p, a)))
                    }
                }
                addRow(card, v)
            }
        }

        // 5. explainer. v1.5 (UX U1-7): the rules agents work under first, then what is shared
        val rules = section(R.string.link_sec_rules)
        para(rules, R.string.link_guard_body, R.color.db_text)
        para(rules, R.string.link_agent_alarms_body)
        para(rules, R.string.link_boss_body)
        para(rules, R.string.link_internet_body)
        val ex = section(R.string.link_sec_shares)
        para(ex, R.string.link_shares_body, R.color.db_text)
        para(ex, R.string.link_google_body)

        screen.content.addView(TextView(this), lp(MATCH, Ui.dp(this, 24)))
        screen.scroll.post { screen.scroll.scrollTo(0, y) }
    }

    // ------------------------------------------------------------------------------------------------ switch

    private fun ask(on: Boolean, sw: OneUiSwitch) {
        if (on) {
            Dialogs.confirm(this, getString(R.string.link_on_title), getString(R.string.link_on_msg), getString(R.string.link_on_yes)) {
                if (LinkSwitch.turnOn(this)) { sw.setCheckedAnimated(true); Haptics.toggle(sw, true) } else toast(R.string.link_status_unavailable)
                agents = null; agentsFailed = false
                render(); main.postDelayed({ loadAgents() }, 3000)
            }
        } else {
            Dialogs.confirm(this, getString(R.string.link_off_title), getString(R.string.link_off_msg), getString(R.string.link_off_yes), destructive = true) {
                LinkSwitch.turnOff(this)
                sw.setCheckedAnimated(false); Haptics.toggle(sw, false)
                agents = null; agentsFailed = false
                render()
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ approvals

    /** v1.5.1 (L8, Q2b N3): the dialog's title is a custom view (never capped at 2 lines) with the compact request; the
     *  whole sentence [title] opens the (scrolling) message, so nothing of it is cut. */
    private fun answer(p: PendingApproval, a: Alarm?, title: String) {
        val head = Ui.text(this, LinkText.compactTitle(this, p, a), 20f, R.color.db_text, 600)
        head.setPadding(Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 4))
        AlertDialog.Builder(this)
            .setCustomTitle(head)
            .setMessage(title + "\n\n" + LinkText.approvalBody(this, p))   // v1.3 M1: every changed field, owner, label history
            .setPositiveButton(getString(R.string.link_allow)) { _, _ -> LinkLocalExec.submit { LinkActions.decide(applicationContext, p.commandId, allow = true) } }
            .setNegativeButton(getString(R.string.link_deny)) { _, _ -> LinkLocalExec.submit { LinkActions.decide(applicationContext, p.commandId, allow = false) } }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    /** FX2 (M1): "Undo this change?" for an Agent activity row — the same Undo as the notification's (LinkActions.undo
     *  on LinkLocalExec, never the main thread), then a toast and a fresh screen on the UI thread. */
    private fun askUndo(seq: Long, line: CharSequence) {
        Dialogs.confirm(this, getString(R.string.link_undo_confirm), line, getString(R.string.link_undo)) {
            val app = applicationContext
            LinkLocalExec.submit {
                val ok = try { LinkActions.undo(app, seq, fromApp = true) } catch (t: Throwable) { false }
                main.post {
                    toast(if (ok) R.string.link_st_undone else R.string.link_undo_failed)
                    render()
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ agents

    private fun loadAgents() {
        if (loading || !LinkStore.enabled(this) || LinkStore.device(this) == null) return
        loading = true
        val app = applicationContext
        LinkUiExec.submit {
            val o = LinkSync.phoneCall(app, "GET", "/v1/phone/agents", null)
            val list = (o as? LinkHttp.Outcome.Ok)?.let { LinkWire.decodeAgents(it.body) }
            main.post {
                loading = false
                agents = list; agentsFailed = list == null
                render()
            }
        }
    }

    private fun call(method: String, path: String, body: String?, then: (LinkHttp.Outcome) -> Unit) {
        val app = applicationContext
        LinkUiExec.submit {
            val o = LinkSync.phoneCall(app, method, path, body)
            main.post { if (!isFinishing && !isDestroyed) then(o) }
        }
    }

    /** Updates the phone's own agent table on LinkLocalExec (drops approvals that no longer pass), then reloads the list. */
    private fun localAgents(f: (List<com.lulabs.wakelu.link.LocalAgent>) -> List<com.lulabs.wakelu.link.LocalAgent>) {
        val app = applicationContext
        LinkLocalExec.submit {
            LinkActions.agents(app, f)
            main.post { if (!isFinishing && !isDestroyed) loadAgents() }
        }
    }

    private fun agentMenu(ag: LinkWire.AgentInfo) {
        val name = LinkCopy.agentName(ag.name)
        val items = ArrayList<CharSequence>()
        val acts = ArrayList<() -> Unit>()
        items.add(getString(R.string.link_agent_change_level)); acts.add { changeLevel(ag) }
        if (ag.setupKeyAvailable) { items.add(getString(R.string.link_agent_copy_key)); acts.add { copyKey(ag) } }
        items.add(getString(R.string.link_agent_revoke)); acts.add { revoke(ag) }
        Dialogs.list(this, name, items) { i -> acts.getOrNull(i)?.invoke() }
    }

    private fun changeLevel(ag: LinkWire.AgentInfo) {
        val levels = AgentLevel.values().toList()
        val labels = levels.map { levelItem(it) }   // 1.0 FXC (UX U1-17): each level says what it allows
        // v1.5 (F5): a confirmed agent pre-checks the level commands run at on THIS phone. v1.5.1 (L7 fix 3): an agent not
        // confirmed here pre-checks the level the server lists for it (what it asked for), with "Asked for: <level>. Pick
        // a level to confirm it." above the options; any tap, also that one, confirms the tapped level (pickChanges)
        val agentsNow = LinkStore.read(this).agents
        val checked = levels.indexOf(AgentTable.dialogLevel(ag, agentsNow))
        val title = getString(R.string.link_agent_change_level)
        val asked = AgentTable.askedLevel(ag, agentsNow)
        if (asked == null) { Dialogs.single(this, title, labels, checked) { i -> pickLevel(ag, levels[i]) }; return }
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.setPadding(Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 4))
        head.addView(Ui.text(this, title, 20f, R.color.db_text, 600), lp(MATCH, WRAP))
        val line = Ui.text(this, getString(R.string.link_level_asked, LinkText.level(this, asked)), 15f, R.color.db_text_2, 400)
        line.setPadding(0, Ui.dp(this, 8), 0, 0)
        head.addView(line, lp(MATCH, WRAP))
        AlertDialog.Builder(this)
            .setCustomTitle(head)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which -> d.dismiss(); pickLevel(ag, levels[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 1.0 FXC (UX U1-17): "Can view alarms" + a smaller second line on what the level allows (the dialog's own text
     *  colour, so it reads in either dialog theme). */
    private fun levelItem(l: AgentLevel): CharSequence {
        val sub = getString(when (l) {
            AgentLevel.VIEW -> R.string.fxc_level_view_sub
            AgentLevel.EDIT_OWN -> R.string.fxc_level_edit_own_sub
            AgentLevel.FULL -> R.string.fxc_level_full_sub
        })
        val sb = android.text.SpannableStringBuilder(LinkText.level(this, l)).append('\n')
        val start = sb.length
        sb.append(sub)
        sb.setSpan(android.text.style.RelativeSizeSpan(0.85f), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun pickLevel(ag: LinkWire.AgentInfo, lvl: AgentLevel) {
        if (!AgentTable.pickChanges(ag, LinkStore.read(this).agents, lvl)) return
        // v1.3 S2: the phone's table follows the owner's pick when the server took it; a LOWER level is kept on the
        // phone even if the server call failed (fail closed), a higher one only once the server agreed.
        val lower = AgentTable.stricter(lvl, ag.level) == lvl
        call("POST", "/v1/phone/agents/${ag.name}/level", LinkWire.encodeLevel(lvl)) { o ->
            val ok = o is LinkHttp.Outcome.Ok
            if (!ok) toast(R.string.link_failed)
            if (ok || lower) localAgents { AgentTable.setLevel(it, ag.name, lvl, System.currentTimeMillis()) } else loadAgents()
        }
    }

    private fun revoke(ag: LinkWire.AgentInfo) {
        val name = LinkCopy.agentName(ag.name)
        Dialogs.confirm(this, getString(R.string.link_revoke_title, name), getString(R.string.link_revoke_msg, name),
            getString(R.string.link_revoke_yes), destructive = true) {
            call("POST", "/v1/phone/agents/${ag.name}/revoke", "{}") { o ->
                if (o !is LinkHttp.Outcome.Ok) toast(R.string.link_failed)
                // v1.3 S1: removal always takes effect on the phone (fail closed), even when the server call failed
                localAgents { AgentTable.revoke(it, ag.name, System.currentTimeMillis()) }
            }
        }
    }

    private fun copyKey(ag: LinkWire.AgentInfo) {
        val name = LinkCopy.agentName(ag.name)
        Dialogs.confirm(this, getString(R.string.link_key_title, name), getString(R.string.link_key_msg, name), getString(R.string.link_key_copy)) {
            call("GET", "/v1/phone/agents/${ag.name}/setup-key", null) { o ->
                val key = (o as? LinkHttp.Outcome.Ok)?.let { LinkWire.decodeSetupKey(it.body) }
                when {
                    key != null -> {
                        toClipboard(key.clientSecret); keyCopied(key.clientId)
                        // v1.3 S2: copying the setup key here confirms the agent at the server's level of this moment
                        localAgents { AgentTable.confirmOnSetupKey(it, ag.name, ag.level, System.currentTimeMillis()) }
                    }
                    o is LinkHttp.Outcome.Client && (o.code == 404 || o.code == 410) -> toast(R.string.link_key_gone)
                    else -> toast(R.string.link_failed)
                }
                loadAgents()
            }
        }
    }

    private fun keyCopied(clientId: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.link_key_done_title))
            .setMessage(getString(R.string.link_key_done_msg, clientId))
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(getString(R.string.link_key_copy_id)) { _, _ -> toClipboard(clientId, sensitive = false) }
            .show()
    }

    /** The secret goes ONLY to the clipboard (flagged sensitive: no preview, no keyboard suggestion) and is cleared
     *  after 60 s if it is still ours. It is never shown on screen, logged or stored. */
    private fun toClipboard(text: String, sensitive: Boolean = true) {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val label = getString(R.string.link_clip_label)
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        cm.setPrimaryClip(clip)
        if (sensitive) main.postDelayed({
            try { if (cm.primaryClipDescription?.label == label) cm.clearPrimaryClip() } catch (t: Throwable) {}
        }, 60_000)
    }
}
