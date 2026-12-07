package com.lulabs.wakelu.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/*
 * Lane D. The three widget providers (manifest: exported, APPWIDGET_UPDATE only; info in res/xml/widget_*_info.xml).
 * Redraws are cheap and idempotent: every callback redraws all instances (one data snapshot) so the shared countdown
 * refresh and previews are planned in one place.
 */
abstract class WakeluWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = redraw(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) = redraw(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) {
        WidgetPrefs.remove(ctx, ids)
    }

    override fun onDisabled(ctx: Context) = redraw(ctx)

    override fun onRestored(ctx: Context, oldIds: IntArray, newIds: IntArray) {
        try {
            for (i in oldIds.indices) {
                if (i >= newIds.size) break
                WidgetPrefs.copy(ctx, oldIds[i], newIds[i])   // options + text color (R2-S4)
            }
            WidgetPrefs.remove(ctx, oldIds)
        } catch (t: Throwable) { }
        redraw(ctx)
    }

    private fun redraw(ctx: Context) {
        try { WidgetHost.updateAll(ctx) } catch (t: Throwable) { }
    }
}

class AlarmsWidgetProvider : WakeluWidgetProvider()

class NextAlarmWidgetProvider : WakeluWidgetProvider()

class ClockWidgetProvider : WakeluWidgetProvider()

/** 1.1 lane P: "Next alarm (compact)", the 2x1 pill (WidgetPill; spec WIDGET_DESIGN_1.1.md §e.1). */
class NextCompactWidgetProvider : WakeluWidgetProvider()
