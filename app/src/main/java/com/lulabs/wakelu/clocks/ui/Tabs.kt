package com.lulabs.wakelu.clocks.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import java.lang.ref.WeakReference

/*
 * Wakelu 0.4 "Clocks" bottom tabs (lane T; DECISIONS D-UI1): one Activity per tab, exactly one alive.
 *  - ALARM = the 0.1/0.2 alarm list (ui.MainActivity), WORLD / STOPWATCH / TIMER = clocks.ui.{WorldClock,Stopwatch,
 *    Timer}Activity (lanes U1/U2; class names fixed). A tab is enabled once its Activity is compiled in AND declared in
 *    the manifest, so a lane turns its tab on just by shipping its screen. Only ALARM -> no bar at all (0.2 look).
 *  - Switching = start the target with no animation, then finish the current tab screen (Back always leaves the app).
 *  - The last tab is remembered (device-protected prefs "clocks_tabs"); a launcher start opens it (MainActivity calls
 *    [launcherRedirect] first thing in onCreate). A running timer does not change that choice.
 *
 * Wiring: MainActivity (anchored edit) calls install(this, screen, Tab.ALARM) { scroll to top }; tab screens extend
 * ClocksTabActivity, which does the same for its own tab. Notifications / widgets that open a tab use [intentFor]
 * (+ FLAG_ACTIVITY_NEW_TASK); if that lands on top of another tab screen, the new one finishes the old (registry below).
 */
object Tabs {
    enum class Tab { ALARM, WORLD, STOPWATCH, TIMER }

    /** Device-protected SharedPreferences file (readable in direct boot; not in the backup rules = stays on the phone). */
    const val PREFS = "clocks_tabs"
    private const val KEY_LAST = "last_tab"

    /** Fixed Activity class names (D-UI1). */
    fun className(tab: Tab): String = when (tab) {
        Tab.ALARM -> "com.lulabs.wakelu.ui.MainActivity"
        Tab.WORLD -> "com.lulabs.wakelu.clocks.ui.WorldClockActivity"
        Tab.STOPWATCH -> "com.lulabs.wakelu.clocks.ui.StopwatchActivity"
        Tab.TIMER -> "com.lulabs.wakelu.clocks.ui.TimerActivity"
    }

    /** Tab label (EN + 繁中); also the tab screen's big header title. */
    fun labelRes(tab: Tab): Int = when (tab) {
        Tab.ALARM -> R.string.clocks_tab_alarm
        Tab.WORLD -> R.string.clocks_tab_world
        Tab.STOPWATCH -> R.string.clocks_tab_stopwatch
        Tab.TIMER -> R.string.clocks_tab_timer
    }

    fun iconRes(tab: Tab): Int = when (tab) {
        Tab.ALARM -> R.drawable.ic_clocks_tab_alarm
        Tab.WORLD -> R.drawable.ic_clocks_tab_world
        Tab.STOPWATCH -> R.drawable.ic_clocks_tab_stopwatch
        Tab.TIMER -> R.drawable.ic_clocks_tab_timer
    }

    @Volatile private var cached: List<Tab>? = null

    /** The tabs this build really has, in bar order (ALARM always first). Decided once per process. */
    fun enabled(ctx: Context): List<Tab> {
        cached?.let { return it }
        val out = Tab.values().filter { it == Tab.ALARM || available(ctx, it) }
        cached = out
        return out
    }

    private fun available(ctx: Context, tab: Tab): Boolean {
        val name = className(tab)
        val cls = try { Class.forName(name, false, Tabs::class.java.classLoader) } catch (t: Throwable) { return false }
        if (!Activity::class.java.isAssignableFrom(cls)) return false
        // a class without its manifest entry would crash on start: require both
        return try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getActivityInfo(ComponentName(ctx.packageName, name), 0)
            true
        } catch (e: PackageManager.NameNotFoundException) { false }
    }

    /** The tab [act] shows, or null when it is not a tab screen. */
    fun tabOf(act: Activity): Tab? =
        (act as? ClocksTabActivity)?.tab ?: Tab.values().firstOrNull { className(it) == act.javaClass.name }

    // ------------------------------------------------------------------ last tab

    private fun prefs(ctx: Context) =
        ctx.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The remembered tab; ALARM when none, unknown, or not in this build. */
    fun lastTab(ctx: Context): Tab {
        val n = try { prefs(ctx).getString(KEY_LAST, null) } catch (t: Throwable) { null }
        val t = Tab.values().firstOrNull { it.name == n } ?: return Tab.ALARM
        return if (t in enabled(ctx)) t else Tab.ALARM
    }

    fun remember(ctx: Context, tab: Tab) {
        try {
            val p = prefs(ctx)
            if (p.getString(KEY_LAST, null) != tab.name) p.edit().putString(KEY_LAST, tab.name).apply()
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------------ switching

    /** Intent that opens [tab], reusing its screen when it is already open (CLEAR_TOP|SINGLE_TOP -> onNewIntent /
     *  ClocksTabActivity.onTabIntent). From outside an Activity (notification, widget PendingIntent) add
     *  FLAG_ACTIVITY_NEW_TASK. */
    fun intentFor(ctx: Context, tab: Tab): Intent = Intent().setClassName(ctx.packageName, className(tab))
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /**
     * Switch from the tab screen [from] to [tab]: start it without animation, remember it, finish [from] (unless it is
     * the target, or not a tab screen). CLEAR_TOP|SINGLE_TOP on every tab: if the target is already alive lower in the
     * task (a launcher start after a switch puts a new MainActivity on top of it), it is reused, never doubled.
     */
    fun go(from: Activity, tab: Tab) {
        if (from.isFinishing || tab !in enabled(from)) return
        val cur = tabOf(from)
        if (cur == tab) { remember(from, tab); return }
        val i = intentFor(from, tab).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { from.startActivity(i) } catch (e: ActivityNotFoundException) { return } catch (e: SecurityException) { return }
        remember(from, tab)
        if (cur == null) return
        if (Build.VERSION.SDK_INT >= 34) from.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        from.finish()
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            from.overridePendingTransition(0, 0)
        }
    }

    /**
     * MainActivity.onCreate, before anything else (lane T anchor): a fresh launcher start (MAIN + LAUNCHER, no saved
     * state) opens the remembered tab instead of the alarm list. true = [act] is finishing: return from onCreate at
     * once (Android then runs only onDestroy). Any other entry (ring, widget, Nav.main, deep link, DISMISS_ALARM,
     * quick-add text) has no MAIN/LAUNCHER pair and keeps opening the Alarm tab.
     */
    fun launcherRedirect(act: Activity, savedInstanceState: Bundle?): Boolean {
        if (savedInstanceState != null) return false
        val i = act.intent ?: return false
        if (i.action != Intent.ACTION_MAIN || !i.hasCategory(Intent.CATEGORY_LAUNCHER)) return false
        if (enabled(act).size < 2) return false   // only the Alarm tab in this build: no prefs read, no disk I/O
        val last = lastTab(act)
        if (last == Tab.ALARM || last == tabOf(act)) return false
        go(act, last)
        return act.isFinishing
    }

    // ------------------------------------------------------------------ bar install + one-tab-alive registry

    private val live = ArrayList<WeakReference<Activity>>()

    /** [act] is a tab screen that just built its bar: finish any OTHER tab screen still alive (a notification or widget
     *  opened a tab on top of another one). Finishing activities never come back here; destroyed ones are dropped. */
    private fun register(act: Activity) {
        val it = live.iterator()
        while (it.hasNext()) {
            val a = it.next().get()
            if (a == null || a.isDestroyed) { it.remove(); continue }
            if (a !== act && !a.isFinishing) a.finish()
        }
        if (live.none { it.get() === act }) live.add(WeakReference(act))
    }

    /**
     * Build the bar for the tab screen [act] (selected = [tab]) and pin it to the bottom of [screen], with [dock] (an
     * optional pinned row of actions) right above it. Returns the bar, or null and changes NOTHING when [tab] is ALARM
     * and no other tab exists (the 0.2 alarm list stays exactly as it was). [onReselect] = tap on the current tab
     * (scroll its content to the top).
     */
    // 1.0 FXR (CODE N8): the always-true touch "shield" below is deliberate (FXA P2-S3: a tap in a bar gap must not fall
    // through and start a timer); it adds no click action, so there is no performClick for TalkBack to miss.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun install(act: Activity, screen: CollapsingScreen, tab: Tab, dock: View? = null, onReselect: () -> Unit): TabBar? {
        val tabs = enabled(act)
        if (tabs.size < 2 && dock == null) return null
        register(act)
        val box = Ui.vbox(act)
        if (dock != null) box.addView(dock, Ui.lp(MATCH, WRAP))
        var bar: TabBar? = null
        if (tabs.size >= 2) {
            bar = TabBar(act, tabs, tab, { t -> go(act, t) }, onReselect)
            box.addView(bar, Ui.lp(MATCH, WRAP))
        }
        screen.attachTabs(box)
        // 1.0 FXA (P2-S3): the bottom bars swallow every touch none of their buttons takes (dock padding, the gap
        // between Cancel and Start, around the tabs, the gesture-bar inset under them), so a tap there can't fall
        // through to a preset chip or row scrolled underneath and start a timer by mistake. Children still get
        // their touches first; nothing changes for TalkBack (no click action is added).
        val shield = View.OnTouchListener { _, _ -> true }
        box.setOnTouchListener(shield)
        (box.parent as? View)?.setOnTouchListener(shield)
        return bar
    }
}
