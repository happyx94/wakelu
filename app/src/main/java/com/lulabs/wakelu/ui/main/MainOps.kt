package com.lulabs.wakelu.ui.main

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.MainActivity
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.ui.render

/** Main-screen modes, menus, banners and the selection bottom bar. Actions: MainOpsActions.kt. */
class MainOps(internal val act: MainActivity) {
    companion object {
        const val PREFS = "ui"
        const val KEY_ASKED_NOTIF = "asked_notif"
        private const val REQ_NOTIF = 41
    }

    /** First run: ask for POST_NOTIFICATIONS once (system dialog). Nothing else is ever requested automatically. */
    fun maybeAskNotifications() {
        val p = act.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        if (p.getBoolean(KEY_ASKED_NOTIF, false)) return
        p.edit().putBoolean(KEY_ASKED_NOTIF, true).apply()
        if (Build.VERSION.SDK_INT >= 33 &&
            act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    fun showMenu(anchor: View) {
        val pm = PopupMenu(act, anchor, Gravity.END)
        val m = pm.menu
        val has = act.views.isNotEmpty()
        if (has) m.add(Menu.NONE, 1, 1, R.string.main_menu_edit)
        m.add(Menu.NONE, 2, 2, R.string.main_menu_sort)
        if (has && act.settings.sortMode == 2) m.add(Menu.NONE, 3, 3, R.string.main_menu_reorder)
        m.add(Menu.NONE, 4, 4, R.string.main_menu_new_group)
        m.add(Menu.NONE, 5, 5, R.string.main_menu_check)
        m.add(Menu.NONE, 6, 6, R.string.main_menu_widgets)
        m.add(Menu.NONE, 7, 7, R.string.main_menu_settings)
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> enterSelect(0L)
                2 -> showSort()
                3 -> enterReorder()
                4 -> newGroup(null)
                5 -> act.startActivity(Nav.alarmCheck(act))
                6 -> act.startActivity(Nav.widgetGallery(act))
                7 -> act.startActivity(Nav.settings(act))
            }
            true
        }
        pm.show()
    }

    fun showSort() {
        val items = listOf<CharSequence>(act.getString(R.string.main_sort_next), act.getString(R.string.main_sort_time),
            act.getString(R.string.main_sort_custom))
        Dialogs.single(act, act.getString(R.string.main_sort_title), items, act.settings.sortMode.coerceIn(0, 2)) { i ->
            val s = AlarmRepo.settings(act)
            if (s.sortMode != i) AlarmRepo.updateSettings(act, s.copy(sortMode = i))
            if (i == 2 && act.views.size > 1) enterReorder() else act.render()
        }
    }

    fun enterSelect(firstId: Long) {
        act.mode = ListMode.SELECT
        act.selected.clear()
        if (firstId != 0L) act.selected.add(firstId)
        act.back.enabled = true
        act.render()
        act.screen.setBottomVisible(true)
    }

    fun enterReorder() {
        if (act.settings.sortMode != 2) AlarmRepo.updateSettings(act, AlarmRepo.settings(act).copy(sortMode = 2))
        act.mode = ListMode.REORDER
        act.selected.clear()
        act.back.enabled = true
        act.render()
        act.screen.setBottomVisible(true)
    }

    fun exitMode() {
        act.mode = ListMode.NORMAL
        act.selected.clear()
        act.back.enabled = false
        act.screen.setBottomVisible(false)
        act.render()
    }

    fun selectAll(on: Boolean) {
        act.selected.clear()
        if (on) act.selected.addAll(act.views.map { it.alarm.id })
        act.render()
    }

    /** Bottom bar for the current mode (selection actions, or Done while reordering). */
    fun updateBottomBar() {
        when (act.mode) {
            ListMode.NORMAL -> return
            ListMode.REORDER -> Ui.setBottomBarActions(act.bottomBar, listOf(
                Ui.BarAction(R.drawable.ic_ui_done, act.getString(R.string.ui_done)) { Haptics.confirm(it); exitMode() }))
            ListMode.SELECT -> {
                val sel = act.views.filter { it.alarm.id in act.selected }
                val any = sel.isNotEmpty()
                val acts = ArrayList<Ui.BarAction>()
                val anyOff = sel.any { !it.alarm.enabled }
                val anyOn = sel.any { it.alarm.enabled }
                if (!any || anyOff) acts.add(Ui.BarAction(R.drawable.ic_ui_alarm_on, act.getString(R.string.main_act_on), any) { setEnabledSelected(true) })
                if (anyOn) acts.add(Ui.BarAction(R.drawable.ic_ui_alarm_off, act.getString(R.string.main_act_off), true) { setEnabledSelected(false) })
                // 0.2 ruling (5): while every selected alarm already has a pending skip, offer "Cancel skip", never a 2nd skip.
                if (any && sel.all { it.skipPending })
                    acts.add(Ui.BarAction(R.drawable.ic_ui_skip, act.getString(R.string.x02a_cancel_skip), true) { cancelSkipSelected() })
                else acts.add(Ui.BarAction(R.drawable.ic_ui_skip, act.getString(R.string.main_act_skip),
                    sel.any { it.alarm.enabled && it.next != null && !it.skipPending }) { skipSelected() })
                acts.add(Ui.BarAction(R.drawable.ic_ui_pause, act.getString(R.string.main_act_pause), any) { pauseSelected() })
                acts.add(Ui.BarAction(R.drawable.ic_ui_folder, act.getString(R.string.main_act_move), any) { moveSelected() })
                acts.add(Ui.BarAction(R.drawable.ic_ui_delete, act.getString(R.string.main_act_delete), any) { deleteSelected() })
                Ui.setBottomBarActions(act.bottomBar, acts)
            }
        }
    }

    /** Amber card: "Something could stop your alarms from ringing" + Check. */
    fun healthBanner(): View {
        val c = act
        val card = Ui.hbox(c)
        card.background = Ui.cardBg(c, Ui.color(c, R.color.db_warn_bg))
        card.setPadding(dp(c, 18), dp(c, 12), dp(c, 8), dp(c, 12))
        card.minimumHeight = dp(c, 72)
        card.isClickable = true; card.isFocusable = true
        card.setOnClickListener { c.startActivity(Nav.alarmCheck(c)) }
        card.addView(ImageView(c).apply {
            setImageDrawable(Ui.icon(c, R.drawable.ic_ui_status_warn, R.color.db_warn))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(c, 24), dp(c, 24)))
        val title = Ui.text(c, c.getString(R.string.main_banner_title), 15f, R.color.db_text, 500)
        card.addView(title, lp(0, WRAP, 1f).margins(c, 14, 0, 4, 0))
        val btn = Ui.textButton(c, c.getString(R.string.main_banner_check)) { c.startActivity(Nav.alarmCheck(c)) }
        btn.setTextColor(Ui.color(c, R.color.db_warn))
        card.addView(btn, lp(WRAP, WRAP))
        card.contentDescription = title.text
        Ui.quiet(title)
        Ui.a11yActions(card, click = c.getString(R.string.main_banner_check))
        return card
    }

    /** One line above the list when notifications were denied, with a button to Alarm check. */
    fun notifNote(): View {
        val c = act
        val box = Ui.vbox(c)
        box.background = Ui.round(c, Ui.color(c, R.color.db_surface), Ui.CARD_RADIUS)
        box.setPadding(dp(c, 20), dp(c, 12), dp(c, 8), dp(c, 4))
        box.addView(Ui.text(c, c.getString(R.string.main_notif_denied), 14f, R.color.db_text_2, 400), lp(MATCH, WRAP).margins(c, 0, 0, 12, 0))
        box.addView(Ui.textButton(c, c.getString(R.string.main_menu_check)) { c.startActivity(Nav.alarmCheck(c)) },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        return box
    }
}
