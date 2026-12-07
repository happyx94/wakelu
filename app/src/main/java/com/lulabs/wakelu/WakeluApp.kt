package com.lulabs.wakelu

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.app.UiModeManager
import android.content.res.Configuration
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.Notifs
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.widget.WidgetUpdater

/*
 * Process start (lane B): notification channels, the saved theme mode, and one re-arm from the store so a process
 * that died (crash, low memory, a system "app sleeping" feature) re-arms on its next start and a ring that was
 * interrupted mid-way comes back. Works in direct boot (device-protected storage).
 */
class WakeluApp : Application(), com.lulabs.wakelu.ui.x02.X02Host.Provider, com.lulabs.wakelu.link.LinkHost.Provider {
    /** Wakelu Link 0.3 (phase B): Link reaches the data layer through this host. */
    override fun linkHost(): com.lulabs.wakelu.link.LinkHost = com.lulabs.wakelu.data.LinkHostImpl

    /** Wakelu Link 0.3 (phase B): ACTION_USER_UNLOCKED reaches only receivers registered at runtime, never manifest
     *  receivers (Intent javadoc), so a process that starts in direct boot (before the first unlock) registers one
     *  here and reconciles Link at the unlock - the first moment Link's credential-encrypted state is readable.
     *  Exported per the platform guidance for system broadcasts; USER_UNLOCKED is protected (only the system sends
     *  it) and Link.onUnlocked re-checks the unlock itself. Unregisters after the first delivery. */
    private fun registerLinkUnlockReceiver() {
        try {
            val um = getSystemService(android.os.UserManager::class.java) ?: return
            if (um.isUserUnlocked) return
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    if (i.action != android.content.Intent.ACTION_USER_UNLOCKED) return
                    try { unregisterReceiver(this) } catch (t: Throwable) { }
                    com.lulabs.wakelu.link.Link.onUnlocked(c)
                }
            }
            registerReceiver(r, android.content.IntentFilter(android.content.Intent.ACTION_USER_UNLOCKED),
                android.content.Context.RECEIVER_EXPORTED)
        } catch (t: Throwable) {
            Log.w("Wakelu", "link unlock receiver failed: ${t.javaClass.simpleName}")
        }
    }

    /** 0.2 (lane A): lane U's x02 screens reach the data layer through this host. */
    override fun x02Host(): com.lulabs.wakelu.ui.x02.X02Host = com.lulabs.wakelu.data.X02HostImpl

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(Foreground)
        Notifs.createChannels(this)
        try {
            val mode = when (Store.read(this).settings.themeMode) {
                1 -> UiModeManager.MODE_NIGHT_NO
                2 -> UiModeManager.MODE_NIGHT_YES
                else -> UiModeManager.MODE_NIGHT_AUTO
            }
            getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
        } catch (t: Throwable) {
            Log.w("Wakelu", "theme mode apply failed: ${t.javaClass.simpleName}")
        }
        try { AlarmScheduler.rearm(this, "process-start") } catch (t: Throwable) { Log.e("Wakelu", "rearm at start failed: $t") }
        try { com.lulabs.wakelu.clocks.rt.Clocks.onProcessStart(this) } catch (t: Throwable) { Log.e("Wakelu", "clocks rearm at start failed: $t") }   // 0.4 lane-A1:process-start
        refreshWidgetsIfConfigChanged("process-start")
        // Wakelu Link 0.3 (phase B): Link's channels + reconcile (background; nothing while off or locked)
        com.lulabs.wakelu.link.Link.onProcessStart(this)
        registerLinkUnlockReceiver()
    }

    /** QA EMU N5: a per-app language change sends no LOCALE_CHANGED broadcast, so widgets kept the old language until
     *  the next redraw. 0.2 lane W P6 (QA EMU-vc7): the same for a font-size / bold-text / display-size change. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshWidgetsIfConfigChanged("config")
    }

    /** QA EMU N5 + 0.2 lane W P6 (EMU-vc7 font refit): redraw the widgets whenever anything WidgetFit measures with
     *  differs from the last drawn (WidgetRules.configKey): the language list (a per-app language change sends no
     *  LOCALE_CHANGED), the font scale, bold text (fontWeightAdjustment, API 31) and display size (densityDpi). Runs
     *  only on a configuration change while the process is alive, and once at process start: no polling, no wake-ups.
     *  (The 0.1.x "widget_locales" value is left unused: the first start after the update redraws once.)
     *  0.2.0 fix lane F18 (QA-EMU-vc14 14a-T1): the stored key also carries this APK's versionCode
     *  (WidgetRules.redrawKey), so the first process start of EVERY new version redraws every widget once with the new
     *  layouts and logs it — vc14 found vc13's identical "en-US|1.0|0|320" and redrew nothing here. An update from
     *  0.1.x (no "widget_cfg" stored) redraws the same way. The process starts for MY_PACKAGE_REPLACED anyway, whose
     *  receiver also redraws (SystemEventReceiver -> AlarmRepo.notifyChanged); device-protected prefs: direct boot. */
    private fun refreshWidgetsIfConfigChanged(reason: String) {
        try {
            val c = resources.configuration
            // 1.0 FXW FIND-2 (QA-EMU-vc16): the languages the widgets are drawn in — the per-app language first
            // (WidgetLocale.tags), not the bare configuration, which has only the system list while no screen is alive
            val key = com.lulabs.wakelu.widget.WidgetRules.redrawKey(com.lulabs.wakelu.widget.WidgetRules.configKey(
                com.lulabs.wakelu.widget.WidgetLocale.tags(this).ifEmpty { c.locales.toLanguageTags() }, c.fontScale,
                c.fontWeightAdjustment, c.densityDpi), versionCode())
            val prefs = createDeviceProtectedStorageContext().getSharedPreferences("wakelu_ui", MODE_PRIVATE)   // works in direct boot
            if (!com.lulabs.wakelu.widget.WidgetRules.needsRedraw(prefs.getString("widget_cfg", null), key)) return
            prefs.edit().putString("widget_cfg", key).apply()
            WidgetUpdater.updateAll(this)
            Log.i("Wakelu", "widgets redrawn for $key ($reason)")
        } catch (t: Throwable) {
            Log.w("Wakelu", "widget config refresh failed: ${t.javaClass.simpleName}")
        }
    }

    /** F18: this APK's versionCode (own package: readable in direct boot too); -1 if the lookup fails, which still
     *  gives a stable key (no redraw loop). */
    private fun versionCode(): Long = try {
        packageManager.getPackageInfo(packageName, 0).longVersionCode
    } catch (t: Throwable) { -1L }

    /** HyperOS QA R-S4: which of our screens is in front, so a ring that starts while the user is IN the app (e.g. the
     *  Alarm check test) opens the full ring screen itself; the system shows a full-screen intent only as a heads-up
     *  while the phone is in use. Main thread only. */
    object Foreground : ActivityLifecycleCallbacks {
        @Volatile var resumed: Activity? = null
            private set
        override fun onActivityResumed(a: Activity) { resumed = a }
        override fun onActivityPaused(a: Activity) { if (resumed === a) resumed = null }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityStarted(a: Activity) {}
        override fun onActivityStopped(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) { if (resumed === a) resumed = null }
    }
}
