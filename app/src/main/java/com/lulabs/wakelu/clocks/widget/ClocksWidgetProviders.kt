package com.lulabs.wakelu.clocks.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle

/*
 * Lane W: the three clocks widget providers (manifest: exported, APPWIDGET_UPDATE only; res/xml/clocks_wg_*_info.xml,
 * updatePeriodMillis 0). Like the base providers every callback redraws all clocks widgets (one snapshot); unlike them
 * the redraw runs on a goAsync worker thread, because the World clock's first CityCatalog build is slow.
 */
abstract class ClocksWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = redraw(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) = redraw(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) = ClocksWidgetPrefs.remove(ctx, ids)

    override fun onDisabled(ctx: Context) = redraw(ctx)

    override fun onRestored(ctx: Context, oldIds: IntArray, newIds: IntArray) {
        try {
            for (i in oldIds.indices) {
                if (i >= newIds.size) break
                ClocksWidgetPrefs.copy(ctx, oldIds[i], newIds[i])
            }
            ClocksWidgetPrefs.remove(ctx, oldIds)
        } catch (t: Throwable) { }
        redraw(ctx)
    }

    private fun redraw(ctx: Context) = ClocksWidgetAsync.run(this, ctx) { ClocksWidgetHost.updateAll(it) }
}

class TimerWidgetProvider : ClocksWidgetProvider()

class StopwatchWidgetProvider : ClocksWidgetProvider()

class WorldClockWidgetProvider : ClocksWidgetProvider()

/** goAsync + one short-lived worker thread (a receiver must finish within ~10 s; a redraw takes milliseconds). */
internal object ClocksWidgetAsync {
    fun run(r: BroadcastReceiver, ctx: Context, work: (Context) -> Unit) {
        val app = ctx.applicationContext ?: ctx
        val pending = try { r.goAsync() } catch (t: Throwable) { null }
        Thread {
            try { work(app) } catch (t: Throwable) {
                android.util.Log.w(ClocksWidgetHost.TAG, "clocks widget work failed: ${t.javaClass.simpleName}")
            } finally {
                try { pending?.finish() } catch (t: Throwable) { }
            }
        }.apply { name = "clocks-widget-rx" }.start()
    }
}

/*
 * Lane W: the clocks widgets' buttons (explicit, exported=false, IMMUTABLE PendingIntents from ClocksWidgetIntents).
 * Each calls ONE facade member (FACADE.md), whose change A1 reports back through ClocksWidgetHook; the
 * receiver also redraws itself, so a widget never waits on that hook. A refusal (e.g. "+1 min" at the 99 h cap) just
 * redraws the true state. Also: the pin-success callback (ClocksWidgetPin) and (fix1 R1-N6) the World clock boundary
 * alarm (ClocksWidgetIntents.boundary), which used to go to the exported system receiver.
 */
class ClocksWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action
        if (action == ClocksWidgetIntents.ACTION_BOUNDARY) {
            ClocksWidgetAsync.run(this, ctx) { ClocksWidgetHost.updateAll(it) }
            return
        }
        if (action == ClocksWidgetPin.ACTION_PINNED) {
            ClocksWidgetAsync.run(this, ctx) { app -> ClocksWidgetPin.onPinned(app, intent); ClocksWidgetHost.updateAll(app) }
            return
        }
        if (action != ClocksWidgetIntents.ACTION) return
        val op = intent.getStringExtra(ClocksWidgetIntents.EXTRA_OP) ?: return
        val arg = intent.getStringExtra(ClocksWidgetIntents.EXTRA_ARG) ?: ""
        ClocksWidgetAsync.run(this, ctx) { app ->
            try { ClocksWidgetOps.perform(app, op, arg) } catch (t: Throwable) {
                android.util.Log.w(ClocksWidgetHost.TAG, "clocks widget op $op failed: ${t.javaClass.simpleName}")
            }
            ClocksWidgetHost.updateAll(app)
        }
    }
}

/*
 * Lane W: boot / clock / zone / language changes (protected system broadcasts only; fix1 R1-N6: the World clock
 * boundary alarm now goes to the non-exported ClocksWidgetActionReceiver). directBootAware: after a reboot
 * every placed Chronometer still carries the OLD boot's elapsedRealtime base (it would read e.g. "−2:13:07"), so the
 * bases are pushed again from a fresh Now as early as LOCKED_BOOT_COMPLETED (if the store is readable then) and at
 * BOOT_COMPLETED. TIME_SET / TIMEZONE_CHANGED: the day words, offsets and home zone; LOCALE_CHANGED: every string.
 */
class ClocksWidgetSystemReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED ->
                ClocksWidgetAsync.run(this, ctx) { ClocksWidgetHost.updateAll(it) }
        }
    }
}
