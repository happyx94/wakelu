package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/*
 * Lane W: the widget hook of FACADE.md. Lane A1 calls ClocksWidgetHook.refresh(ctx) by reflection after
 * EVERY change (UI, notification action, widget button, receiver, intent). Contract kept here:
 *  - never throws, never blocks the main thread: from the main thread the redraw goes to ONE background thread, and
 *    bursts coalesce (a refresh asked while one is queued is folded into it; one asked while one RUNS queues one more,
 *    so the last change is always drawn);
 *  - from any other thread (a receiver's goAsync worker, A1's own executor) it redraws synchronously, so a receiver
 *    that returns after calling the facade has already pushed the new Chronometer bases;
 *  - nothing placed = nothing done (ClocksWidgetHost.updateAll returns after 3 cheap id lookups).
 */
object ClocksWidgetHook {
    private val queued = AtomicBoolean(false)
    private val worker: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "clocks-widget").apply { isDaemon = true } }
    }

    @JvmStatic
    fun refresh(ctx: Context) {
        try {
            val app = ctx.applicationContext ?: ctx
            if (Looper.myLooper() != Looper.getMainLooper()) { ClocksWidgetHost.updateAll(app); return }
            if (!queued.compareAndSet(false, true)) return
            worker.execute {
                queued.set(false)
                try { ClocksWidgetHost.updateAll(app) } catch (t: Throwable) { }
            }
        } catch (t: Throwable) {
            queued.set(false)
        }
    }
}
