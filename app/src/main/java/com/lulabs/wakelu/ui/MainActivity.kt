package com.lulabs.wakelu.ui

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.ui.kit.BackCompat
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.ui.main.AlarmCard
import com.lulabs.wakelu.ui.main.GroupHeader
import com.lulabs.wakelu.ui.main.ListMode
import com.lulabs.wakelu.ui.main.MainOps
import com.lulabs.wakelu.ui.main.Section

/**
 * The alarm list (Alarm tab only in 0.1). One UI layout: tall header with "Alarm in 6 hours 12 minutes" + the next
 * ring, collapsing on scroll; toolbar row (+, more) at the header's bottom; cards in the lower half.
 * Rendering: MainRender.kt; ListCallbacks: MainCallbacks.kt; menus/dialogs/selection: ui/main/MainOps.kt.
 */
class MainActivity : Activity() {
    internal lateinit var screen: CollapsingScreen
    internal lateinit var listBox: LinearLayout
    internal lateinit var bannerSlot: LinearLayout
    internal lateinit var notifSlot: LinearLayout
    internal lateinit var emptyBox: LinearLayout
    internal lateinit var selectAll: OneUiCheck
    internal lateinit var selectAllBox: LinearLayout
    internal lateinit var bottomBar: LinearLayout
    internal lateinit var ops: MainOps
    internal val callbacks = MainCallbacks(this)

    internal var mode = ListMode.NORMAL
    internal val selected = LinkedHashSet<Long>()
    internal var views: List<AlarmView> = emptyList()
    internal var sections: List<Section> = emptyList()
    internal var settings = AppSettings()
    internal val cards = HashMap<Long, AlarmCard>()
    internal val headers = HashMap<Long, GroupHeader>()
    internal var lastKey = ""
    internal var pendingHighlight = 0L
    /** 0.2: quick-add panel (ui/x02/QuickAddPanel, wired in ui/X02Main). */
    internal var quickAdd: com.lulabs.wakelu.ui.x02.QuickAddPanel? = null
    private var nightMask = 0
    private val handler = Handler(Looper.getMainLooper())
    private val minuteTick = object : Runnable {
        override fun run() { render(); scheduleTick() }
    }
    private val repoListener: () -> Unit = { render() }
    internal val back = BackCompat(this) { ops.exitMode() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 0.4 lane-C2:obs4 (OBS-4): a launcher tap on a task that a widget / notification / link started (its base
        // intent is not the launcher's) makes Android stack a second list on top of what the task shows. Close that
        // copy at once, so the task comes back exactly as it was (an unsaved editor stays). Only in this app's own
        // task, never in another app's. Must run before lane T's launcher redirect (it would clear the editor).
        if (savedInstanceState == null && !isTaskRoot && intent?.action == Intent.ACTION_MAIN &&
            intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true && runCatching {
                getSystemService(android.app.ActivityManager::class.java)?.appTasks.orEmpty().any { it.taskInfo.taskId == taskId }
            }.getOrDefault(false)) {
            if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
            if (android.os.Build.VERSION.SDK_INT < 34) {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
            return
        }
        if (com.lulabs.wakelu.clocks.ui.Tabs.launcherRedirect(this, savedInstanceState)) return   // 0.4 lane-T:launcher
        nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        ops = MainOps(this)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.main_title), showBack = false)
        screen.actions.addView(Ui.iconButton(this, R.drawable.ic_ui_add, getString(R.string.ui_add_alarm)) {
            startActivity(Nav.edit(this))
        }, lp(dp(this, 48), dp(this, 48)))
        screen.actions.addView(Ui.iconButton(this, R.drawable.ic_ui_more, getString(R.string.ui_more)) { ops.showMenu(it) },
            lp(dp(this, 48), dp(this, 48)))
        buildSelectAll()
        bannerSlot = Ui.vbox(this)
        notifSlot = Ui.vbox(this)
        listBox = Ui.vbox(this)
        emptyBox = buildEmpty()
        quickAdd = X02Main.panel(this)   // 0.2 (lane A): quick add under the Alarm-tab header (ui.md wiring 4)
        screen.content.addView(focusSink(), lp(0, 0))   // fix lane F2 (BUG E3): takes default focus before quick add
        screen.content.addView(quickAdd, lp(MATCH, WRAP))
        screen.content.addView(bannerSlot, lp(MATCH, WRAP))
        screen.content.addView(notifSlot, lp(MATCH, WRAP))
        screen.content.addView(listBox, lp(MATCH, WRAP))
        screen.content.addView(emptyBox, lp(MATCH, WRAP))
        bottomBar = Ui.bottomBar(this)
        screen.bottom.addView(bottomBar, Ui.flp(MATCH, WRAP))
        com.lulabs.wakelu.clocks.ui.Tabs.install(this, screen, com.lulabs.wakelu.clocks.ui.Tabs.Tab.ALARM) {
            screen.scroll.smoothScrollTo(0, 0)
        }   // 0.4 lane-T:bar - no-op (0.2 look) until another tab Activity ships
        setContentView(screen.root)
        pendingHighlight = intent?.getLongExtra(Nav.EXTRA_HIGHLIGHT, 0L) ?: 0L
        X02Main.takeText(this, quickAdd, intent)   // wakelu://add?text=…
        ops.maybeAskNotifications()
    }

    /** Fix lane F2 (BUG E3): an invisible, zero-size focus holder placed before the quick-add field. When the window has
     *  no focused view and Android assigns a default one (not in touch mode: after a key / D-pad / adb key event), or
     *  refocuses after clearFocus(), it lands here instead of on the field, so the field never takes focus (and the
     *  keyboard never opens) by itself. Hidden from TalkBack; it has no size, so nothing to see or tap. */
    private fun focusSink(): View = View(this).apply {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun buildSelectAll() {
        selectAllBox = Ui.vbox(this).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        selectAll = OneUiCheck(this).apply {
            contentDescription = getString(R.string.main_select_all_a11y)
            onUserToggle = { _, on -> ops.selectAll(on) }
        }
        selectAllBox.addView(selectAll, lp(dp(this, 48), dp(this, 40)))
        selectAllBox.addView(Ui.text(this, getString(R.string.main_select_all), 11f, R.color.db_text_2, 500).apply {
            gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // 1.0 QE-V-R: at font 2.0 the 11 sp caption overflowed the fixed 56 dp toolbar (「全部」 glyph bottoms cut).
            // It is a caption under the labelled check (its a11y name is main_select_all_a11y), so cap it at 1.25x.
            includeFontPadding = false
            val dm = resources.displayMetrics
            val cap = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_DIP, 11f * 1.25f, dm)
            if (textSize > cap) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, cap)
        }, lp(WRAP, WRAP).margins(this, 0, -6, 0, 0))
        // QEV-F6: a tap on the caption toggles too (only the circle did); the check stays the one a11y node
        selectAllBox.setOnClickListener { selectAll.toggle() }
        selectAllBox.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        screen.navSlot.addView(selectAllBox, lp(WRAP, MATCH).margins(this, 8, 0, 0, 0))
    }

    private fun buildEmpty(): LinearLayout {
        val c = this
        val box = Ui.vbox(c)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24))
        box.visibility = View.GONE
        box.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_ui_empty_art); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(WRAP, WRAP))
        box.addView(Ui.text(c, getString(R.string.main_empty_title), 22f, R.color.db_text, 400).apply {
            gravity = Gravity.CENTER; isAccessibilityHeading = true
        }, lp(MATCH, WRAP).margins(c, 0, 20, 0, 0))
        box.addView(Ui.text(c, getString(R.string.main_empty_body), 15f, R.color.db_text_2, 400).apply {
            gravity = Gravity.CENTER
            breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // R2-S8: no orphaned 上。
            maxWidth = dp(c, 320)
        }, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        box.addView(Ui.primaryButton(c, getString(R.string.ui_add_alarm)) { startActivity(Nav.edit(c)) },
            lp(WRAP, WRAP).margins(c, 0, 24, 0, 0))
        return box
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val h = intent.getLongExtra(Nav.EXTRA_HIGHLIGHT, 0L)
        if (h != 0L) { pendingHighlight = h; if (mode != ListMode.NORMAL) ops.exitMode() }
        X02Main.takeText(this, quickAdd, intent)
    }

    override fun onResume() {
        super.onResume()
        com.lulabs.wakelu.link.Link.onAppOpen(this)   // Wakelu Link 0.3 (phase B): sync on open (<= 1/min; no-op while off)
        AlarmRepo.addListener(repoListener)
        com.lulabs.wakelu.widget.WidgetHost.onAppOpened(this)   // W2 / R2-M2: release widget-held off alarms
        lastKey = ""
        render()
        refreshBanners()
        scheduleTick()
        // integration (lane B request): if an alarm is ringing but its screen isn't showing (notifications off /
        // full-screen denied), opening the app brings the ring screen back.
        try { com.lulabs.wakelu.alarm.Ringer.openRingScreenIfRinging(this) } catch (t: Throwable) { }
    }

    override fun onPause() {
        AlarmRepo.removeListener(repoListener)
        handler.removeCallbacks(minuteTick)
        // Fix lane F2 (BUG E3): leaving the list (Edit details, a ring screen, another app, DISMISS_ALARM's chooser…)
        // drops the quick-add focus and closes the keyboard, so coming back never re-opens it; the typed text stays.
        quickAdd?.closeKeyboard()
        super.onPause()
    }

    /** Fix lane F2 (BUG E2): the editor opened from quick add came back. Saved → clear the field + preview (as a direct
     *  quick-add Save does); cancelled / discarded → keep the text so the user can adjust it. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (com.lulabs.wakelu.ui.edit.X02EditRules.clearQuickAddAfterEditor(requestCode, resultCode)) quickAdd?.clear()
    }

    private fun scheduleTick() {
        handler.removeCallbacks(minuteTick)
        val now = System.currentTimeMillis()
        handler.postDelayed(minuteTick, 60_000L - (now % 60_000L) + 50L)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val m = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (m != nightMask) { nightMask = m; recreate() }
    }

    @Deprecated("API 31/32 path; API 33+ uses BackCompat's OnBackInvokedCallback")
    override fun onBackPressed() {
        if (!back.handleLegacy()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshBanners()
    }
}
