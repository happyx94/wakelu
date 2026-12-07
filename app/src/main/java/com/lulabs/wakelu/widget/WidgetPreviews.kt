package com.lulabs.wakelu.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import com.lulabs.wakelu.R

/*
 * Lane D. API 35+ generated picker previews (AppWidgetManager.setWidgetPreview). The preview is the localized SAMPLE
 * layout (same as previewLayout on API 31-34), never the user's real alarms: a published preview is frozen until the
 * next publish, so real data would go stale in the picker (and would show private labels there).
 * Rate limit (~2 calls/hour/app per the docs): publish at most once per (versionCode, locale) per provider, mark it
 * done only when the call returns true; a false (rate-limited) result is retried on a later redraw. Never throws.
 */
internal object WidgetPreviews {
    private fun layout(kind: WidgetKind): Int = when (kind) {
        WidgetKind.ALARMS -> R.layout.widget_alarms_preview
        WidgetKind.NEXT -> R.layout.widget_next_preview
        WidgetKind.CLOCK -> R.layout.widget_clock_preview
        WidgetKind.NEXT_COMPACT -> R.layout.widget_pill_preview
    }

    fun publishIfNeeded(ctx: Context, mgr: AppWidgetManager) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            @Suppress("DEPRECATION")
            val vc = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
            val key = vc.toString() + "|" + ctx.resources.configuration.locales[0].toLanguageTag()
            for (k in WidgetKind.values()) {
                if (WidgetPrefs.previewKey(ctx, k) == key) continue
                val rv = RemoteViews(ctx.packageName, layout(k))
                val ok = try {
                    mgr.setWidgetPreview(WidgetHost.provider(ctx, k), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, rv)
                } catch (t: Throwable) { false }
                if (ok) WidgetPrefs.setPreviewKey(ctx, k, key) else break // rate-limited: stop, retry later
            }
        } catch (t: Throwable) { }
    }
}
