package com.lulabs.wakelu.ui

import android.app.NotificationManager
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmHealth
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.ui.main.AlarmCard
import com.lulabs.wakelu.ui.main.GroupHeader
import com.lulabs.wakelu.ui.main.ListMode
import com.lulabs.wakelu.ui.main.ListModel
import com.lulabs.wakelu.ui.main.MainOps
import com.lulabs.wakelu.ui.main.bind
import com.lulabs.wakelu.util.Fmt

/** Re-read the data and update the list: in place when only states changed, rebuilt when the structure changed. */
internal fun MainActivity.render() {
    val now = System.currentTimeMillis()
    val snap = AlarmRepo.snapshot(this)
    settings = snap.settings
    views = AlarmRepo.views(this, now)
    sections = ListModel.sections(views, snap.groups, settings.sortMode)
    selected.retainAll(views.map { it.alarm.id }.toSet())
    val key = ListModel.structureKey(sections, mode)
    val rebuild = key != lastKey
    if (rebuild) listBox.removeAllViews()
    val liveCards = HashSet<Long>(); val liveHeaders = HashSet<Long>()
    var first = true
    val groupSections = sections.filter { it.group != null }
    // sort "next ring" (lane A3, R4-S4): the group headers come after the cards as a "Groups" block — a section title
    // and one card holding a row per group (built fresh on each rebuild; header views are reused and re-parented).
    var groupsCard: android.widget.LinearLayout? = null
    for (s in sections) {
        val g = s.group
        if (g != null) {
            val h = headers.getOrPut(g.id) { GroupHeader(this, callbacks) }
            liveHeaders.add(g.id)
            val gi = groupSections.indexOf(s)
            h.bind(g, s.items.size, mode, s.items.isNotEmpty() && s.items.all { it.alarm.id in selected },
                canUp = gi > 0, canDown = gi < groupSections.size - 1, inBlock = s.headerOnly)
            if (rebuild) {
                (h.parent as? android.view.ViewGroup)?.removeView(h)
                if (s.headerOnly) {
                    val box = groupsCard ?: Ui.card(this).also { card ->
                        listBox.addView(Ui.sectionHeader(this, getString(R.string.main_groups_title)), lp(MATCH, WRAP))
                        listBox.addView(card, lp(MATCH, WRAP))
                        groupsCard = card
                    }
                    if (box.childCount > 0) box.addView(Ui.divider(this))
                    box.addView(h, lp(MATCH, WRAP))
                } else listBox.addView(h, lp(MATCH, WRAP).margins(this, 0, if (first) 0 else 8, 0, 0))
            }
            first = false
            if (s.headerOnly || g.collapsed) continue
        }
        s.items.forEachIndexed { i, v ->
            val c = cards.getOrPut(v.alarm.id) { AlarmCard(this, callbacks) }
            liveCards.add(v.alarm.id)
            c.bind(v, now, mode, v.alarm.id in selected, canUp = i > 0, canDown = i < s.items.size - 1, tagged = s.tagged)
            if (rebuild) listBox.addView(c, lp(MATCH, WRAP).margins(this, 0, if (first) 4 else 10, 0, 0))
            first = false
        }
    }
    cards.keys.retainAll(liveCards); headers.keys.retainAll(liveHeaders)
    lastKey = key
    emptyBox.visibility = if (views.isEmpty() && sections.isEmpty()) View.VISIBLE else View.GONE
    updateHeader(now)
    ops.updateBottomBar()
    val h = pendingHighlight
    if (h != 0L) {
        val v = views.firstOrNull { it.alarm.id == h }
        if (v == null) { pendingHighlight = 0L; return }
        val gr = v.group
        // expand a collapsed group only when that hides the card (sorts 1 / 2); "next ring" always shows every card
        if (gr != null && gr.collapsed && cards[h] == null) { AlarmRepo.setGroupCollapsed(this, gr.id, false); return }   // listener re-renders
        pendingHighlight = 0L
        cards[h]?.let { card -> card.post { screen.scrollToView(card); card.postDelayed({ card.flash() }, 250) } }
    }
}

/** Header texts for the current mode. */
internal fun MainActivity.updateHeader(now: Long) {
    when (mode) {
        ListMode.SELECT -> {
            val t = if (selected.isEmpty()) getString(R.string.main_select_items) else getString(R.string.main_selected, selected.size)
            screen.setTitle(t); screen.setSub(null)
        }
        ListMode.REORDER -> { screen.setTitle(getString(R.string.main_reorder_title)); screen.setSub(null) }
        ListMode.NORMAL -> {
            val next = views.mapNotNull { it.next }.minByOrNull { it.at }
            when {
                next != null -> {
                    screen.bigTitle.text = Fmt.untilLong(this, next.at - now)
                    screen.barTitle.text = getString(R.string.main_bar_in, Fmt.until(this, next.at - now))
                    screen.setSub(Fmt.nextRingLine(this, next.at, unit = com.lulabs.wakelu.ui.kit.TextFit::keepTogether))   // RC7 F-S5b-3
                }
                views.isEmpty() -> { screen.setTitle(getString(R.string.main_title)); screen.setSub(null) }
                else -> { screen.setTitle(getString(R.string.main_all_off)); screen.setSub(null) }
            }
        }
    }
    selectAllBox.visibility = if (mode == ListMode.SELECT) View.VISIBLE else View.GONE
    selectAll.isChecked = mode == ListMode.SELECT && views.isNotEmpty() && selected.size == views.size
    screen.actions.visibility = if (mode == ListMode.NORMAL) View.VISIBLE else View.GONE
    // HyperOS N-R3: the quick-add panel goes with ＋/⋮ while selecting (or reordering) and comes back with them when the
    // mode ends (Done, Back, select-mode exit after an action). Its typed text is kept; the keyboard is closed.
    quickAdd?.let { p ->
        val show = mode == ListMode.NORMAL
        if (!show && p.visibility == View.VISIBLE) p.closeKeyboard()
        p.visibility = if (show) View.VISIBLE else View.GONE
    }
    screen.barTitle.setPadding(Ui.dp(this, if (mode == ListMode.SELECT) 4 else 24), 0, Ui.dp(this, 8), 0)
}

/** Health banner + "notifications are off" note. Re-checked in onResume and after the permission dialog. */
internal fun MainActivity.refreshBanners() {
    bannerSlot.removeAllViews()
    val attention = try { AlarmHealth.needsAttention(this) } catch (t: Throwable) { false }
    if (attention) bannerSlot.addView(ops.healthBanner(), Ui.cardLp(this, 4))
    notifSlot.removeAllViews()
    val nm = getSystemService(NotificationManager::class.java)
    val asked = getSharedPreferences(MainOps.PREFS, android.content.Context.MODE_PRIVATE).getBoolean(MainOps.KEY_ASKED_NOTIF, false)
    if (!attention && nm != null && !nm.areNotificationsEnabled() && asked) {
        notifSlot.addView(ops.notifNote(), Ui.cardLp(this, 4))
    }
}
