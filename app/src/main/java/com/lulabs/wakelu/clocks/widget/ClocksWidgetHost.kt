package com.lulabs.wakelu.clocks.widget

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.SizeF
import android.widget.RemoteViews
import com.lulabs.wakelu.clocks.rt.CityCatalog
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.util.Fmt
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPalette
import com.lulabs.wakelu.widget.WidgetRules
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks", lane W: draws the placed Timer / Stopwatch / World clock widgets. Same model as the base
 * WidgetHost: one data snapshot per redraw (facade Clocks.now + Clocks.state), per instance its options (own prefs file,
 * ClocksWidgetPrefs) and every size the launcher reports -> RemoteViews(Map<SizeF, RemoteViews>) through the base
 * WidgetRules.entryPlan (same SLACK, near entries and safety floor as the 0.1 widgets).
 *
 * Nothing here ticks: timers and the stopwatch are RemoteViews Chronometers (bases in elapsedRealtime of THIS boot),
 * city times are TextClocks (ticked by the launcher). Redraws happen only on a state change (A1 -> ClocksWidgetHook),
 * a widget callback, boot / time / zone / locale change (ClocksWidgetSystemReceiver) and, for World clock widgets only,
 * one inexact non-wakeup alarm at the next text boundary (local midnight / noon / UTC-offset change, [planBoundary]).
 *
 * Threading: CityCatalog's first build is slow (~420 ICU lookups), so [updateAll] runs off the main thread (the hook's
 * executor, receivers' goAsync threads); one redraw at a time ([lock]).
 */
internal object ClocksWidgetHost {
    const val TAG = "WakeluWidget"
    private val lock = Any()
    @Volatile var indexReady = false
        private set

    /** One redraw's data. [live] = the facade answered (false: stub / store unreadable before first unlock). */
    class Snap(val now: Now, val state: ClocksState, val live: Boolean)

    /** One World clock city as drawn. [label] = its visible name: [name], or 「name（country）」 when another city of
     *  the same widget shares the name (fix1 R2-S10, ClocksWidgetText.cityLabels). TalkBack names the country as before. */
    class City(val key: String, val zone: ZoneId, val name: String, val country: String, val label: String = name)

    /** Gallery / config sample when the World clock list is empty (so the preview shows the real widget, not "Add"). */
    private val SAMPLE_ZONES = listOf("Asia/Taipei", "Asia/Tokyo", "Europe/London", "America/New_York")

    fun ids(ctx: Context, mgr: AppWidgetManager, k: ClocksWidgetKind): IntArray =
        try { mgr.getAppWidgetIds(ClocksWidgetKinds.provider(ctx, k)) ?: IntArray(0) } catch (t: Throwable) { IntArray(0) }

    fun anyPlaced(ctx: Context): Boolean {
        val mgr = try { AppWidgetManager.getInstance(ctx) } catch (t: Throwable) { null } ?: return false
        return ClocksWidgetKind.values().any { ids(ctx, mgr, it).isNotEmpty() }
    }

    private fun bootCount(ctx: Context): Int =
        try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT) } catch (t: Throwable) { 0 }

    fun snapshot(ctx: Context): Snap {
        val now = try { Clocks.now(ctx) } catch (t: Throwable) {
            Now(SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount(ctx))
        }
        val st = try { Clocks.state(ctx) } catch (t: Throwable) { null }
        return Snap(now, st ?: ClocksState(), st != null)
    }

    /** Base WidgetHost.entries, for the clocks kinds (no list family). */
    @Suppress("DEPRECATION")
    fun entries(k: ClocksWidgetKind, o: Bundle?): List<WidgetRules.SizeEntry> {
        val out = LinkedHashSet<Pair<Int, Int>>()
        try {
            o?.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.forEach {
                if (it.width > 0 && it.height > 0) out.add(it.width.toInt() to it.height.toInt())
            }
        } catch (t: Throwable) { }
        if (out.isEmpty() && o != null) {
            val minW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val maxW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
            val minH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            val maxH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            if (minW > 0 && maxH > 0) out.add(minW to maxH)
            if (maxW > 0 && minH > 0) out.add(maxW to minH)
        }
        if (out.isEmpty()) out.add(ClocksWidgetKinds.defaultSize(k))
        val fl = ClocksWidgetKinds.floorSize(k)
        return WidgetRules.entryPlan(out.toList(), fl.first, fl.second, o != null, WidgetRules.NO_FAMILY)
    }

    /** The sizes built (dp), map order (the config screen previews the first). */
    fun sizes(k: ClocksWidgetKind, o: Bundle?): List<Pair<Int, Int>> = entries(k, o).map { it.buildW to it.buildH }

    /** The cities a World clock widget [id] shows (INVALID id = the list default; [sample] = sample cities when the
     *  list is empty, for the gallery / config preview). Builds CityCatalog on first use: never on the main thread
     *  unless [indexReady]. [pick] = (mode, keys) not yet saved (the config screen's preview). */
    fun worldCities(ctx: Context, snap: Snap, id: Int, sample: Boolean = false,
                    pick: Pair<Int, List<String>>? = null): List<City> {
        val idx = try { CityCatalog.index(ctx) } catch (t: Throwable) { null } ?: return emptyList()
        indexReady = true
        val valid = id != AppWidgetManager.INVALID_APPWIDGET_ID
        val mode = pick?.first ?: if (valid) ClocksWidgetPrefs.cityMode(ctx, id) else 0
        val chosen = pick?.second ?: if (valid) ClocksWidgetPrefs.cityKeys(ctx, id) else emptyList()
        var keys = ClocksWidgetRules.worldKeys(snap.state.cities, mode, chosen) { idx.resolve(it) != null }
        if (keys.isEmpty() && sample) keys = SAMPLE_ZONES.mapNotNull { z ->
            try { CityCatalog.tzKeyFor(ZoneId.of(z)) } catch (t: Throwable) { null }
        }.filter { idx.resolve(it) != null }
        val lang = ClocksWidgetText.lang(ctx)
        val out = ArrayList<City>(keys.size)
        for (k in keys) {
            val e = idx.resolve(k) ?: continue
            val z = try { ZoneId.of(e.zoneId) } catch (t: Throwable) { null } ?: continue
            out.add(City(k, z, e.name(lang), e.countryName(lang)))
        }
        // fix1 R2-S10: same display name twice in this widget's set -> both show their country
        val labels = ClocksWidgetText.cityLabels(ctx, out.map { it.name }, out.map { it.country })
        return out.mapIndexed { i, c -> if (labels[i] == c.name) c else City(c.key, c.zone, c.name, c.country, labels[i]) }
    }

    /** Builds CityCatalog off the main thread, then [then] on the main thread (gallery / config previews). */
    fun warm(ctx: Context, then: () -> Unit) {
        if (indexReady) { then(); return }
        val app = ctx.applicationContext ?: ctx
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            try { CityCatalog.index(app); indexReady = true } catch (t: Throwable) { }
            main.post { try { then() } catch (t: Throwable) { } }
        }.apply { name = "clocks-w-warm" }.start()
    }

    fun build(ctx: Context, k: ClocksWidgetKind, snap: Snap, cities: List<City>, ink: ClocksInk, w: Int, h: Int): RemoteViews =
        when (k) {
            ClocksWidgetKind.TIMER -> ClocksTimerWidget.build(ctx, snap, ink, w, h)
            ClocksWidgetKind.STOPWATCH -> ClocksStopwatchWidget.build(ctx, snap, ink, w, h)
            ClocksWidgetKind.WORLD -> ClocksWorldWidget.build(ctx, snap, cities, ink, w, h)
        }

    fun views(ctx: Context, mgr: AppWidgetManager, k: ClocksWidgetKind, id: Int, snap: Snap, cities: List<City>): RemoteViews {
        val opts = ClocksWidgetPrefs.opts(ctx, id)
        val ink = ClocksInk(ctx, opts, null, textChoice = ClocksWidgetPrefs.textColor(ctx, id))
        val plan = entries(k, try { mgr.getAppWidgetOptions(id) } catch (t: Throwable) { null })
        if (plan.size == 1) return build(ctx, k, snap, cities, ink, plan[0].buildW, plan[0].buildH)
        val map = LinkedHashMap<SizeF, RemoteViews>()
        for (e in plan) map[SizeF(e.keyW.toFloat(), e.keyH.toFloat())] = build(ctx, k, snap, cities, ink, e.buildW, e.buildH)
        return RemoteViews(map)
    }

    /**
     * Redraw every placed clocks widget, then re-plan the World clock boundary alarm and the API 35 previews. Timer /
     * Stopwatch widgets (and World clock widgets that follow the list) are left as they are when the facade can't
     * answer ([Snap.live] false), so a widget never shows "no timers" / "Add a city" for a store it couldn't read.
     * Call off the main thread.
     */
    fun updateAll(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        val mgr = try { AppWidgetManager.getInstance(app) } catch (t: Throwable) { null } ?: return
        synchronized(lock) {
            val byKind = ClocksWidgetKind.values().associateWith { ids(app, mgr, it) }
            val worldIds = byKind[ClocksWidgetKind.WORLD] ?: IntArray(0)
            if (byKind.values.all { it.isEmpty() }) {
                planBoundary(app, emptyList())
                ClocksWidgetPreviews.publishIfNeeded(app, mgr)
                return
            }
            val snap = snapshot(app)
            val zones = LinkedHashSet<ZoneId>()
            for ((k, ids) in byKind) {
                if (k != ClocksWidgetKind.WORLD && !snap.live) continue
                for (id in ids) {
                    // a World clock widget that follows the list needs the list too
                    if (!snap.live && ClocksWidgetPrefs.cityMode(app, id) == 0) continue
                    try {
                        val cities = if (k == ClocksWidgetKind.WORLD) worldCities(app, snap, id) else emptyList()
                        for (c in cities) zones.add(c.zone)
                        mgr.updateAppWidget(id, views(app, mgr, k, id, snap, cities))
                    } catch (t: Throwable) {
                        android.util.Log.w(TAG, "update clocks $k #$id failed: ${t.javaClass.simpleName}")
                    }
                }
            }
            planBoundary(app, if (worldIds.isEmpty()) emptyList() else zones)
            ClocksWidgetPreviews.publishIfNeeded(app, mgr)
        }
    }

    /**
     * Day-marker refresh of the World clock widgets: ONE pending non-wakeup inexact AlarmManager.set(RTC, ...) (no
     * exact-alarm permission; RTC never wakes the phone: asleep, it is delivered at the next wake, which is when a stale
     * day word could first be seen). Target = ClocksWidgetRules.nextBoundary of the shown zones + home (local
     * midnight; noon in 12-hour mode; UTC-offset changes) reached via ClocksWidgetRules.alarmAt (2 hops; see there for
     * the lateness bounds). Re-planned on every redraw (FLAG_UPDATE_CURRENT replaces it); cancelled when no city is shown.
     */
    fun planBoundary(ctx: Context, zones: Collection<ZoneId>) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val pi = ClocksWidgetIntents.boundary(ctx)
            if (zones.isEmpty()) { am.cancel(pi); return }
            val now = System.currentTimeMillis()
            val b = ClocksWidgetRules.nextBoundary(zones, ZoneId.systemDefault(), now, !Fmt.is24(ctx))
            val at = ClocksWidgetRules.alarmAt(now, b)
            if (at == Long.MAX_VALUE) { am.cancel(pi); return }
            am.set(AlarmManager.RTC, at, pi)
        } catch (t: Throwable) { }
    }

    /** Gallery / config / generated-preview render: one size, optional forced night (the gallery's sample wallpaper
     *  stands for the see-through text choice, like the base renderOne). World: [id]'s cities; the gallery (no id) shows sample cities when the
     *  list is empty; call it only once [indexReady] on the main thread (see [warm]). */
    fun renderOne(ctx: Context, k: ClocksWidgetKind, w: Int, h: Int, opts: WidgetOptions, night: Boolean?,
                  textChoice: Int = 0, id: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
                  pick: Pair<Int, List<String>>? = null): RemoteViews {
        val snap = snapshot(ctx)
        val wall = when (night) { null -> null; true -> WidgetPalette.Wall.DARK; false -> WidgetPalette.Wall.LIGHT }
        val cities = if (k == ClocksWidgetKind.WORLD) worldCities(ctx, snap, id, sample = id == AppWidgetManager.INVALID_APPWIDGET_ID, pick = pick) else emptyList()
        return build(ctx, k, snap, cities, ClocksInk(ctx, opts, night, wall, textChoice), w.coerceAtLeast(40), h.coerceAtLeast(40))
    }
}
