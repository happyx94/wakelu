package com.lulabs.wakelu.clocks.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.widget.WidgetOptions

/*
 * Lane W: pin-to-home for the clocks widgets (base WidgetPinImpl model: requestPinAppWidget needs a foreground activity,
 * else false; the gallery's look options ride in the FLAG_MUTABLE success callback, so the launcher can add
 * EXTRA_APPWIDGET_ID; stored for the new id, then redrawn).
 */
internal object ClocksWidgetPin {
    const val ACTION_PINNED = "com.lulabs.wakelu.clocks.widget.PINNED"
    private const val X_T = "com.lulabs.wakelu.clocks.widget.extra.T"
    private const val X_C = "com.lulabs.wakelu.clocks.widget.extra.C"

    fun isSupported(ctx: Context): Boolean =
        try { AppWidgetManager.getInstance(ctx)?.isRequestPinAppWidgetSupported == true } catch (t: Throwable) { false }

    fun request(ctx: Context, k: ClocksWidgetKind, opts: WidgetOptions): Boolean {
        if (!isSupported(ctx)) return false
        return try {
            val i = Intent(ACTION_PINNED).setComponent(ComponentName(ctx, ClocksWidgetActionReceiver::class.java))
                .setData(Uri.parse("wakelu-clocks-widget://pinned/" + k.name))
                .putExtra(X_T, opts.transparency).putExtra(X_C, opts.colorMode)
            val cb = PendingIntent.getBroadcast(ctx, ClocksWidgetRules.rc(ClocksWidgetRules.RC_PIN + k.ordinal), i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            AppWidgetManager.getInstance(ctx).requestPinAppWidget(ClocksWidgetKinds.provider(ctx, k), null, cb)
        } catch (t: Throwable) { false }
    }

    fun onPinned(ctx: Context, i: Intent) {
        val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        // stored on pin (never migrated later); 1.1 lane M (§c.5): a missing extra = the default for new widgets, not 0
        ClocksWidgetPrefs.putOpts(ctx, id, WidgetOptions(i.getIntExtra(X_T, 0).coerceIn(0, 100),
            i.getIntExtra(X_C, WidgetOptions().colorMode).coerceIn(0, 3)))
    }
}

/*
 * Lane W: API 35+ generated picker previews, base WidgetPreviews rule: the localized SAMPLE layout (= previewLayout),
 * never real timers or cities; at most once per (versionCode, locale) per provider; a false (rate-limited) result is
 * retried on a later redraw. Never throws.
 */
internal object ClocksWidgetPreviews {
    fun layout(k: ClocksWidgetKind): Int = when (k) {
        ClocksWidgetKind.TIMER -> R.layout.clocks_wg_timer_preview
        ClocksWidgetKind.STOPWATCH -> R.layout.clocks_wg_sw_preview
        ClocksWidgetKind.WORLD -> R.layout.clocks_wg_world_preview
    }

    fun publishIfNeeded(ctx: Context, mgr: AppWidgetManager) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            @Suppress("DEPRECATION")
            val vc = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
            val key = vc.toString() + "|" + ctx.resources.configuration.locales[0].toLanguageTag()
            for (k in ClocksWidgetKind.values()) {
                if (ClocksWidgetPrefs.previewKey(ctx, k) == key) continue
                val rv = RemoteViews(ctx.packageName, layout(k))
                val ok = try {
                    mgr.setWidgetPreview(ClocksWidgetKinds.provider(ctx, k), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, rv)
                } catch (t: Throwable) { false }
                if (ok) ClocksWidgetPrefs.setPreviewKey(ctx, k, key) else break
            }
        } catch (t: Throwable) { }
    }
}
