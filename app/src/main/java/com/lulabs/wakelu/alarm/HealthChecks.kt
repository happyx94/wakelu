package com.lulabs.wakelu.alarm

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.Store

/*
 * Alarm check detection + one-tap fixes (lane B). Everything here is a cheap system-service query.
 * Model/signatures (top of file) are the frozen contract.
 */
internal object HealthChecks {
    private fun pkgUri(ctx: Context) = Uri.parse("package:${ctx.packageName}")

    fun appDetails(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri(ctx))

    private fun appNotifSettings(ctx: Context) =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)

    private fun item(ctx: Context, key: String, st: HealthStatus, title: Int, detail: String, fix: Intent? = null, fixLabel: Int = 0, ackable: Boolean = false) =
        HealthItem(key, st, ctx.getString(title), detail, fix?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), if (fixLabel != 0) ctx.getString(fixLabel) else null, ackable)

    fun notifications(ctx: Context, nm: NotificationManager): HealthItem =
        if (nm.areNotificationsEnabled()) item(ctx, "notifications", HealthStatus.OK, R.string.h_notif_ok_t, ctx.getString(R.string.h_notif_d))
        else item(ctx, "notifications", HealthStatus.FAIL, R.string.h_notif_fail_t, ctx.getString(R.string.h_notif_d), appNotifSettings(ctx), R.string.h_fix_turn_on)

    /** Only reported when failing: the ringing channel (full-screen alarm screen) was blocked or lowered. */
    fun channel(ctx: Context, nm: NotificationManager): HealthItem? {
        if (!nm.areNotificationsEnabled()) return null
        val ch = try { nm.getNotificationChannel(Notifs.CH_RINGING) } catch (e: Exception) { null } ?: return null
        if (ch.importance >= NotificationManager.IMPORTANCE_HIGH) return null
        val fix = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Notifs.CH_RINGING)
        return item(ctx, "channel", HealthStatus.FAIL, R.string.h_channel_t, ctx.getString(R.string.h_channel_d), fix, R.string.h_fix_open)
    }

    fun exact(ctx: Context): HealthItem =
        if (AlarmScheduler.canExact(ctx)) item(ctx, "exact_alarms", HealthStatus.OK, R.string.h_exact_ok_t, ctx.getString(R.string.h_exact_d))
        else item(ctx, "exact_alarms", HealthStatus.FAIL, R.string.h_exact_fail_t, ctx.getString(R.string.h_exact_d),
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri(ctx)), R.string.h_fix_allow)

    fun fullScreen(ctx: Context, nm: NotificationManager): HealthItem? {
        if (Build.VERSION.SDK_INT < 34) return null
        val ok = try { nm.canUseFullScreenIntent() } catch (t: Throwable) { true }
        return if (ok) item(ctx, "full_screen", HealthStatus.OK, R.string.h_fsi_ok_t, ctx.getString(R.string.h_fsi_d))
        else item(ctx, "full_screen", HealthStatus.WARN, R.string.h_fsi_warn_t, ctx.getString(R.string.h_fsi_d),
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri(ctx)), R.string.h_fix_allow)
    }

    fun battery(ctx: Context): HealthItem {
        val ok = try { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) } catch (e: Exception) { true }
        return if (ok) item(ctx, "battery", HealthStatus.OK, R.string.h_batt_ok_t, ctx.getString(R.string.h_batt_d))
        else if (com.lulabs.wakelu.BuildFlavor.batteryRequest()) item(ctx, "battery", HealthStatus.WARN, R.string.h_batt_warn_t, ctx.getString(R.string.h_batt_d),
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri(ctx)), R.string.h_fix_allow)
        // 1.1 lane PL: the Play build has no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (Play restricts it), so no one-tap
        // request: the permission-free battery-optimization list, labelled "Open settings" (not "Allow": the user picks
        // Wakelu there). CheckViews.openFix falls back to the app's details page if a phone has no such screen.
        else item(ctx, "battery", HealthStatus.WARN, R.string.h_batt_warn_t, ctx.getString(R.string.h_batt_d),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), R.string.h_fix_open)
    }

    fun background(ctx: Context): HealthItem {
        val restricted = try { ctx.getSystemService(ActivityManager::class.java).isBackgroundRestricted } catch (e: Exception) { false }
        return if (!restricted) item(ctx, "background_restricted", HealthStatus.OK, R.string.h_bg_ok_t, ctx.getString(R.string.h_bg_d))
        else item(ctx, "background_restricted", HealthStatus.FAIL, R.string.h_bg_fail_t, ctx.getString(R.string.h_bg_d), appDetails(ctx), R.string.h_fix_open)
    }

    fun volume(ctx: Context): HealthItem {
        val am = ctx.getSystemService(AudioManager::class.java)
        val v = try { am.getStreamVolume(AudioManager.STREAM_ALARM) } catch (e: Exception) { 1 }
        val max = try { am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1) } catch (e: Exception) { 1 }
        val pct = v * 100 / max
        val d = ctx.getString(R.string.h_vol_d, pct)
        val fix = Intent(Settings.ACTION_SOUND_SETTINGS)
        return when {
            v <= 0 -> item(ctx, "alarm_volume", HealthStatus.FAIL, R.string.h_vol_zero_t, d, fix, R.string.h_fix_open)
            pct <= 15 -> item(ctx, "alarm_volume", HealthStatus.WARN, R.string.h_vol_low_t, d, fix, R.string.h_fix_open)
            else -> item(ctx, "alarm_volume", HealthStatus.OK, R.string.h_vol_ok_t, d)
        }
    }

    fun dnd(ctx: Context, nm: NotificationManager): HealthItem {
        val filter = try { nm.currentInterruptionFilter } catch (e: Exception) { NotificationManager.INTERRUPTION_FILTER_ALL }
        val blocks = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_NONE -> true
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> {
                val policy = try {
                    if (Build.VERSION.SDK_INT >= 35) nm.consolidatedNotificationPolicy else nm.notificationPolicy
                } catch (t: Throwable) { try { nm.notificationPolicy } catch (t2: Throwable) { null } }
                policy != null && (policy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) == 0
            }
            else -> false
        }
        // 0.1.1 (lane A2, R2-N12): Samsung's zh-TW name is 「請勿打擾」 (verified, see app2.md); elsewhere the
        // wording names no setting (HyperOS / Pixel names differ and aren't verified) — the Open settings button navigates.
        val samsung = isSamsung()
        val okT = if (samsung) R.string.h_dnd_ok_t_samsung else R.string.h_dnd_ok_t
        val failT = if (samsung) R.string.h_dnd_fail_t_samsung else R.string.h_dnd_fail_t
        val d = ctx.getString(if (samsung) R.string.h_dnd_d_samsung else R.string.h_dnd_d)
        return if (!blocks) item(ctx, "dnd", HealthStatus.OK, okT, d)
        else item(ctx, "dnd", HealthStatus.FAIL, failT, d,
            Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS), R.string.h_fix_open)
    }

    // ---------------------------------------------------------------- OEM manual steps (can't be detected)

    private val samsungBattery = listOf(
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        ComponentName("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        ComponentName("com.samsung.android.sm_cn", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
    )
    private val miAutostart = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    )
    private val miBattery = listOf(
        ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
    )

    /** 0.2 lane W P9: Samsung's documented deep link straight to the "Never sleeping apps" list (Samsung Developers,
     *  "Samsung Application Management", https://developer.samsung.com/mobile/app-management.html, section 4 API:
     *  action ACTION_OPEN_CHECKABLE_LISTACTIVITY, package com.samsung.android.lool, int extra activity_type 2 = never
     *  sleeping apps), so the screen's localized name matters less. Used only when it resolves to an EXPORTED activity
     *  (else CheckViews.openFix would fall to app details); otherwise null and the battery screens as before.
     *  0.2.0 fix lane F3 (R5-delta N2): resolved with MATCH_DEFAULT_ONLY, the way startActivity resolves an implicit
     *  intent (CATEGORY_DEFAULT), so a match startActivity can't open is never offered; any error → null as before.
     *  com.samsung.android.lool is in the manifest's <queries>. */
    private fun samsungNeverSleeping(ctx: Context): Intent? = try {
        val i = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
            .setPackage("com.samsung.android.lool").putExtra("activity_type", 2)
        if (ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.exported == true) i else null
    } catch (e: Exception) { null }

    /** First component that resolves (needs the manifest <queries> request), else the app's details page. */
    private fun firstResolvable(ctx: Context, cs: List<ComponentName>, fallback: Intent? = null, extras: (Intent) -> Unit = {}): Intent {
        for (c in cs) {
            val i = Intent().setComponent(c)
            extras(i)
            val ok = try { i.resolveActivity(ctx.packageManager) != null } catch (e: Exception) { false }
            if (ok) return i
        }
        if (fallback != null && (try { fallback.resolveActivity(ctx.packageManager) != null } catch (e: Exception) { false })) return fallback
        return appDetails(ctx)
    }

    fun isSamsung() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    fun isXiaomi(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        return m == "xiaomi" || b == "xiaomi" || b == "redmi" || b == "poco"
    }

    private fun label(ctx: Context): String = try { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }
    catch (e: Exception) { ctx.getString(R.string.app_name) }

    private fun manual(ctx: Context, key: String, title: Int, steps: Int, fix: Intent, acks: Set<String>): HealthItem {
        val done = key in acks
        val detail = ctx.getString(steps, label(ctx))
        return if (done) item(ctx, key, HealthStatus.OK, title, ctx.getString(R.string.h_manual_done_d, detail), fix, R.string.h_fix_open, ackable = true)
        else item(ctx, key, HealthStatus.MANUAL, title, detail, fix, R.string.h_fix_open, ackable = true)
    }

    fun oem(ctx: Context): List<HealthItem> {
        val acks = try { Store.read(ctx).settings.healthAck } catch (t: Throwable) { emptySet() }
        val out = ArrayList<HealthItem>()
        if (isSamsung()) out.add(manual(ctx, "samsung_never_sleeping", R.string.h_sam_t, R.string.h_sam_d,
            samsungNeverSleeping(ctx) ?: firstResolvable(ctx, samsungBattery), acks))
        if (isXiaomi()) {
            out.add(manual(ctx, "hyperos_autostart", R.string.h_mi_auto_t, R.string.h_mi_auto_d, firstResolvable(ctx, miAutostart), acks))
            out.add(manual(ctx, "hyperos_battery", R.string.h_mi_batt_t, R.string.h_mi_batt_d,
                // HyperOS QA R-S3: powerkeeper's page is gone on HyperOS 3; the battery-optimization request is
                // redirected by HyperOS to this app's 省電策略 page (seen on HyperOS 3), so use it before app details.
                // 1.1 lane PL: not in the Play build (no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS there): app details, whose
                // 省電策略 row is the step h_mi_batt_d describes.
                firstResolvable(ctx, miBattery, if (com.lulabs.wakelu.BuildFlavor.batteryRequest()) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri(ctx)) else null) {
                    it.putExtra("package_name", ctx.packageName).putExtra("package_label", label(ctx))
                }, acks))
        }
        return out
    }
}

object AlarmHealthImpl {
    private fun rank(s: HealthStatus) = when (s) {
        HealthStatus.FAIL -> 0
        HealthStatus.WARN -> 1
        HealthStatus.MANUAL -> 2
        HealthStatus.OK -> 3
    }

    fun check(ctx: Context): List<HealthItem> {
        val app = ctx.applicationContext ?: ctx
        val nm = app.getSystemService(NotificationManager::class.java)
        val items = ArrayList<HealthItem>()
        fun add(f: () -> HealthItem?) { try { f()?.let { items.add(it) } } catch (t: Throwable) { } }
        add { HealthChecks.notifications(app, nm) }
        add { HealthChecks.channel(app, nm) }
        add { HealthChecks.exact(app) }
        add { HealthChecks.fullScreen(app, nm) }
        add { HealthChecks.background(app) }
        add { HealthChecks.volume(app) }
        add { HealthChecks.dnd(app, nm) }
        add { HealthChecks.battery(app) }
        try { items.addAll(HealthChecks.oem(app)) } catch (t: Throwable) { }
        return items.withIndex().sortedWith(compareBy({ rank(it.value.status) }, { it.index })).map { it.value }
    }

    fun needsAttention(ctx: Context): Boolean = check(ctx).any { it.status == HealthStatus.FAIL }
}
