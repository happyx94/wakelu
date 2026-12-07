package com.lulabs.wakelu.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent

/*
 * Lane D. Pin-to-home (requestPinAppWidget, API 26+). Needs a foreground activity/service, else the platform throws
 * IllegalStateException -> false. The gallery's options ride in the success-callback PendingIntent (FLAG_MUTABLE so
 * the launcher can add EXTRA_APPWIDGET_ID); WidgetActionReceiver stores them for the new id and redraws.
 */
internal object WidgetPinImpl {
    const val ACTION_PINNED = "com.lulabs.wakelu.widget.PINNED"
    private const val X_T = "com.lulabs.wakelu.widget.extra.T"
    private const val X_C = "com.lulabs.wakelu.widget.extra.C"
    private const val X_A = "com.lulabs.wakelu.widget.extra.A"

    fun isSupported(ctx: Context): Boolean =
        try { AppWidgetManager.getInstance(ctx)?.isRequestPinAppWidgetSupported == true } catch (t: Throwable) { false }

    fun request(ctx: Context, kind: WidgetKind, opts: WidgetOptions): Boolean {
        if (!isSupported(ctx)) return false
        return try {
            val i = WidgetIntents.receiverIntent(ctx, ACTION_PINNED, kind.ordinal.toLong())
                .putExtra(X_T, opts.transparency).putExtra(X_C, opts.colorMode).putExtra(X_A, opts.showAll)
            val cb = PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            AppWidgetManager.getInstance(ctx).requestPinAppWidget(WidgetHost.provider(ctx, kind), null, cb)
        } catch (t: Throwable) { false }
    }

    fun onPinned(ctx: Context, i: Intent) {
        val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        // 1.1 lane M (§c.5): a missing colour extra = the default for new widgets (3), not 0
        val o = WidgetOptions(i.getIntExtra(X_T, 0).coerceIn(0, 100), i.getIntExtra(X_C, WidgetOptions().colorMode).coerceIn(0, 3),
            i.getBooleanExtra(X_A, WidgetOptions().showAll))
        WidgetPrefs.put(ctx, id, o)   // always stored, so a later default change never flips a placed widget
    }
}
