package com.lulabs.wakelu.clocks.ui

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import com.lulabs.wakelu.ui.kit.BackCompat
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Ui

/**
 * Base for the 0.4 tab screens (lane T; lanes U1/U2 subclass it): World clock, Stopwatch, Timer.
 *
 *   class TimerActivity : ClocksTabActivity() {
 *       override val tab = Tabs.Tab.TIMER
 *       override fun buildContent(screen: CollapsingScreen) {
 *           screen.content.addView(Ui.card(this), Ui.cardLp(this))     // page column (gutters + insets applied)
 *           screen.actions.addView(Ui.iconButton(...))                  // toolbar icons (right of the compact title)
 *           dock.addView(startButtons); showDock(true)                  // optional: pinned right above the tab bar
 *       }
 *       override fun onReselect() { ... }                               // default: scroll to the top
 *   }
 *
 * It builds the same One UI CollapsingScreen as the Alarm tab (big title = the tab's label, no back arrow), pins the
 * TabBar (+ [dock]) to the bottom with the nav-bar inset, goes edge-to-edge, remembers this tab as the last one in
 * onResume and runs the app-open hooks MainActivity runs (a launcher start can land here instead of the alarm list).
 * Back: by default not intercepted = the system finishes this task-root screen (leaves the app; one tab alive) with the
 * predictive back-to-home animation. A mode that wants Back (edit / select): set back.enabled = true, override
 * [onTabBack]; for a selection bar use screen.bottom + screen.setBottomVisible(true) - the tabs slide away meanwhile.
 * Manifest (owning lane): <activity android:name=".clocks.ui.XxxActivity" android:exported="false" />, standard
 * launchMode, no taskAffinity. With android:configChanges="...|uiMode" the night-mode flip recreates (handled here).
 */
abstract class ClocksTabActivity : Activity() {
    /** Which tab this screen is (fixed per subclass). */
    abstract val tab: Tabs.Tab

    lateinit var screen: CollapsingScreen
        private set
    /** Pinned row right above the tab bar (Start / Lap ...). GONE until you add views and call [showDock]. */
    lateinit var dock: LinearLayout
        private set
    /** The tab bar (null only in a build where this tab were the only one - never for a shipped tab). */
    var tabBar: TabBar? = null
        private set

    /** Back interception for a subclass' modes; disabled by default (see the class comment). */
    protected val back = BackCompat(this) { onTabBack() }
    private var nightMask = 0

    /** Fill [screen] (content, toolbar actions, dock). Called once from onCreate, before setContentView. */
    abstract fun buildContent(screen: CollapsingScreen)

    /** The current tab was tapped again: scroll to the top (One UI). */
    open fun onReselect() { screen.scroll.smoothScrollTo(0, 0) }

    /** Back while [back] is enabled. */
    open fun onTabBack() { back.enabled = false }

    /** A new intent for an already-open tab (another entry point re-opened it). */
    open fun onTabIntent(intent: Intent) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(Tabs.labelRes(tab)), showBack = false)
        dock = Ui.vbox(this).apply { visibility = View.GONE }
        // 1.0 FXA (P2-S3): a hairline on the dock's top edge (like the tab bar's), so the page reads as sliding under
        // the floating Cancel / Start bar instead of ending at it.
        dock.addView(View(this).apply {
            setBackgroundColor(getColor(com.lulabs.wakelu.R.color.db_divider))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, Ui.lp(Ui.MATCH, Math.max(1, Ui.dp(this, 0.75f))))
        buildContent(screen)
        tabBar = Tabs.install(this, screen, tab, dock) { onReselect() }
        setContentView(screen.root)
    }

    override fun onResume() {
        super.onResume()
        Tabs.remember(this, tab)
        appOpenHooks()
    }

    /** What MainActivity.onResume does for "the app was opened" (a launcher start may open this tab instead, D-UI2):
     *  Wakelu Link 0.3's sync on open (Link.onAppOpen: <= 1/min, no-op while Link is off; added in 0.4 Phase B),
     *  release widget-held off alarms (W2 / R2-M2) and bring a hidden ring screen back. */
    private fun appOpenHooks() {
        try { com.lulabs.wakelu.link.Link.onAppOpen(this) } catch (t: Throwable) { }
        try { com.lulabs.wakelu.widget.WidgetHost.onAppOpened(this) } catch (t: Throwable) { }
        try { com.lulabs.wakelu.alarm.Ringer.openRingScreenIfRinging(this) } catch (t: Throwable) { }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        onTabIntent(intent)
    }

    /** Show / hide the [dock] (the scroll padding follows its height). */
    fun showDock(show: Boolean) { dock.visibility = if (show) View.VISIBLE else View.GONE }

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
}
