package com.lulabs.wakelu.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.util.SizeF
import android.widget.RemoteViews

/*
 * Lane D. Draws placed widgets. One WidgetData snapshot per redraw; per instance its WidgetOptions (device-protected
 * prefs) and every size the launcher reports (OPTION_APPWIDGET_SIZES, API 31) -> RemoteViews(Map<SizeF, RemoteViews>),
 * so each size gets a layout built for exactly that size (the host inflates the closest one).
 */
internal object WidgetHost {
    fun provider(ctx: Context, kind: WidgetKind): ComponentName = when (kind) {
        WidgetKind.ALARMS -> ComponentName(ctx, AlarmsWidgetProvider::class.java)
        WidgetKind.NEXT -> ComponentName(ctx, NextAlarmWidgetProvider::class.java)
        WidgetKind.CLOCK -> ComponentName(ctx, ClockWidgetProvider::class.java)
        WidgetKind.NEXT_COMPACT -> ComponentName(ctx, NextCompactWidgetProvider::class.java)
    }

    /** Default size (dp) when the launcher reports none, = the provider's target cells on a Pixel 5-column grid
     *  (R2-S3: 4x2 = 260x135, 2x2 = 124x135), the smallest common case, so nothing is drawn for room it doesn't get. */
    fun defaultSize(kind: WidgetKind): Pair<Int, Int> = when (kind) {
        WidgetKind.ALARMS -> 260 to 135
        WidgetKind.NEXT -> 124 to 135
        WidgetKind.CLOCK -> 260 to 135
        // 1.1 lane P: the pill's 2x1 on a Pixel 5-column grid (ONEUI_WIDGET_FIT: 130 x 102 -> P 62, disc 42)
        WidgetKind.NEXT_COMPACT -> 130 to 102
    }

    /** Safety entry (dp) a little under the provider's minResize size: the host always finds a RemoteViews that fits
     *  (QA vc2 Step 8: "Could not find a RemoteViews fitting the current size: 260.0x135.0"). */
    private fun floorSize(kind: WidgetKind): Pair<Int, Int> = when (kind) {
        WidgetKind.ALARMS -> 106 to 96
        WidgetKind.NEXT -> 36 to 36
        WidgetKind.CLOCK -> 176 to 96
        // 1.1 lane P: under widget_next_compact_info's minResize 110 x 40 (the compact one-line pill)
        WidgetKind.NEXT_COMPACT -> 106 to 38
    }

    // Each reported size is built WidgetRules.SLACK (2 dp) under it: the host picks the largest entry that fits the
    // CURRENT size, and the float sizes it compares can differ from the reported ones by rounding (QA vc2 Step 8).
    // F18: the constant moved to WidgetRules with the pure size plan (WidgetRules.sizePlan).

    /** [items] = the Alarms list's item cap (F19: lowered only by the parcel guard in [views]). */
    fun build(ctx: Context, kind: WidgetKind, d: WidgetData, opts: WidgetOptions, ink: Ink, w: Int, h: Int, static: Boolean,
              items: Int = WidgetRules.LIST_MAX_ITEMS): RemoteViews =
        when (kind) {
            WidgetKind.ALARMS -> WidgetAlarms.build(ctx, d, opts, ink, w, h, static, items)
            WidgetKind.NEXT -> WidgetNext.build(ctx, d, ink, w, h)
            WidgetKind.CLOCK -> WidgetClock.build(ctx, d, ink, w, h)
            WidgetKind.NEXT_COMPACT -> WidgetPill.build(ctx, d, ink, w, h)
        }

    /** 1.1 lane P (spec c.4 item 2): the pill's own fill (the container) is its see-through surface; every other kind
     *  sees through its card. */
    fun surface(kind: WidgetKind): Ink.Surface = if (kind == WidgetKind.NEXT_COMPACT) Ink.Surface.CONTAINER else Ink.Surface.CARD

    fun ids(ctx: Context, mgr: AppWidgetManager, kind: WidgetKind): IntArray =
        try { mgr.getAppWidgetIds(provider(ctx, kind)) ?: IntArray(0) } catch (t: Throwable) { IntArray(0) }

    /** Redraw every instance of every kind, then re-plan the countdown refresh and the generated previews. */
    fun updateAll(ctx: Context) {
        val base = ctx.applicationContext ?: ctx
        val mgr = try { AppWidgetManager.getInstance(base) } catch (t: Throwable) { null } ?: return
        // 1.0 FXW FIND-2: drawn in the app's own per-app language even when no Wakelu screen is alive (WidgetLocale)
        val app = WidgetLocale.wrap(base)
        val d = WidgetData.load(app)
        var placed = 0
        for (k in WidgetKind.values()) {
            val ids = ids(app, mgr, k)
            placed += ids.size
            update(app, mgr, k, ids, d)
        }
        WidgetTick.plan(app, d, placed > 0)
        WidgetPreviews.publishIfNeeded(app, mgr)
    }

    fun update(ctx: Context, mgr: AppWidgetManager, kind: WidgetKind, ids: IntArray, d: WidgetData) {
        for (id in ids) {
            try { mgr.updateAppWidget(id, views(ctx, mgr, kind, id, d)) } catch (t: Throwable) {
                android.util.Log.w("WakeluWidget", "update $kind #$id failed: ${t.javaClass.simpleName}")
            }
        }
    }

    fun views(ctx: Context, mgr: AppWidgetManager, kind: WidgetKind, id: Int, d: WidgetData): RemoteViews {
        val opts = WidgetPrefs.get(ctx, id)
        val ink = Ink(ctx, opts, null, textChoice = WidgetPrefs.textColor(ctx, id), surface = surface(kind))   // R2-S4 text color setting
        val plan = entries(kind, try { mgr.getAppWidgetOptions(id) } catch (t: Throwable) { null })
        // F19: only an update carrying a list (the Alarms list's inline items) is measured; the rest is a few KB
        if (kind != WidgetKind.ALARMS || plan.none { it.list }) return assemble(ctx, kind, d, opts, ink, plan, WidgetRules.LIST_MAX_ITEMS)
        return try { guarded(ctx, kind, id, d, opts, ink, plan) } catch (t: Throwable) {
            assemble(ctx, kind, d, opts, ink, plan, WidgetRules.LIST_MAX_ITEMS)   // the guard never blocks an update
        }
    }

    /** One RemoteViews for [plan]: a single entry as a plain RemoteViews, else the size map (each entry's key, its
     *  layout built at its build size; F19: a merged list entry is keyed at its near size, built at its primary). */
    private fun assemble(ctx: Context, kind: WidgetKind, d: WidgetData, opts: WidgetOptions, ink: Ink,
                         plan: List<WidgetRules.SizeEntry>, items: Int): RemoteViews {
        if (plan.size == 1) return build(ctx, kind, d, opts, ink, plan[0].buildW, plan[0].buildH, false, items)
        val map = LinkedHashMap<SizeF, RemoteViews>()
        for (e in plan) map[SizeF(e.keyW.toFloat(), e.keyH.toFloat())] = build(ctx, kind, d, opts, ink, e.buildW, e.buildH, false, items)
        return RemoteViews(map)
    }

    /** F19 (R-F18 M1): the update's views measured once (Parcel.dataSize, the bytes updateAppWidget sends) and,
     *  only while over WidgetRules.PARCEL_BUDGET, rebuilt smaller step by step (WidgetRules.guardStep: drop the separate
     *  near entries, then cap the list at 30, then 15 items; the header's "+N" counts what a cap leaves out). One log
     *  line per measured update, for device QA: "parcel ALARMS #id bytes= entries= items= step=" (bytes -1 = the
     *  measure failed; the views are sent anyway). A step whose build fails sends the last one built. */
    private fun guarded(ctx: Context, kind: WidgetKind, id: Int, d: WidgetData, opts: WidgetOptions, ink: Ink,
                        plan: List<WidgetRules.SizeEntry>): RemoteViews {
        val alarms = d.shown(opts.showAll).size
        val groups = d.groups.size
        var sent: RemoteViews? = null
        var step = 0
        var bytes = -1
        var count = 0
        var sentPlan = plan   // 1.0 FXW OBS-3: logged, so a reboot's extra reported size can be named on the device
        WidgetRules.guardStep(WidgetRules.PARCEL_BUDGET, plan.any { it.near }, alarms, groups) { s ->
            val p = if (WidgetRules.guardNear(s)) plan else plan.filter { !it.near }
            val v = try { assemble(ctx, kind, d, opts, ink, p, WidgetRules.guardCap(s)) } catch (t: Throwable) { null }
            if (v == null) -1 else {
                sent = v; step = s; count = p.size; sentPlan = p
                bytes = parcelBytes(v)
                bytes
            }
        }
        val out = sent ?: return assemble(ctx, kind, d, opts, ink, plan, WidgetRules.LIST_MAX_ITEMS)
        try {
            android.util.Log.i("WakeluWidget", "parcel ALARMS #$id bytes=$bytes entries=$count " +
                "items=${WidgetRules.listItems(alarms, groups, WidgetRules.guardCap(step))} step=$step" +
                " sizes=${sentPlan.joinToString(";")}")   // OBS-3 (QA-EMU-16): the entries, e.g. "256x351@258x364 L;176x96"
        } catch (t: Throwable) { }
        return out
    }

    /** F19: [rv]'s parcelled size in bytes (what updateAppWidget writes into its binder call), or -1. */
    private fun parcelBytes(rv: RemoteViews): Int {
        var p: Parcel? = null
        return try {
            p = Parcel.obtain()
            rv.writeToParcel(p, 0)
            p.dataSize()
        } catch (t: Throwable) { -1 } finally {
            try { p?.recycle() } catch (t: Throwable) { }
        }
    }

    /** The sizes built (dp), in map order (the widget config screen previews the first: the first primary). */
    fun sizes(kind: WidgetKind, o: Bundle?): List<Pair<Int, Int>> = entries(kind, o).map { it.buildW to it.buildH }

    /** The size map's entries: each reported size less WidgetRules.SLACK (distinct, at most 4), else portrait/landscape
     *  from the min/max options, else the default; F18: plus a near entry per size, a few % smaller, so a host laid
     *  out a little under its reported size still draws that size's layout, not the floor (QA-EMU-vc14 14a-T1); plus
     *  the [floorSize] safety entry (at most 5 RemoteViews are parcelled; the safety entry is always a small layout,
     *  never a list). F19: an Alarms list size keeps ONE entry, keyed at its near size and built at its own (the list
     *  ignores the height), so the map carries one list copy per list size. The plan itself is WidgetRules.entryPlan
     *  (pure, App2Test groups f18-upd / f19-payload). */
    @Suppress("DEPRECATION")
    fun entries(kind: WidgetKind, o: Bundle?): List<WidgetRules.SizeEntry> {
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
        if (out.isEmpty()) out.add(defaultSize(kind))
        val fl = floorSize(kind)
        val family: (Int, Int) -> Int = if (kind == WidgetKind.ALARMS) WidgetRules::alarmsList else WidgetRules.NO_FAMILY
        return WidgetRules.entryPlan(out.toList(), fl.first, fl.second, o != null, family)
    }

    /** The app was opened (coordinator hook: widgets2-requests.md). Alarms switched off from a widget
     *  today stop holding their slot (R2-M2); redraws once, off the main thread, only if anything was held. */
    fun onAppOpened(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        if (!WidgetPrefs.clearRecentlyOff(app)) return
        Thread { try { updateAll(app) } catch (t: Throwable) { } }.start()
    }

    /** Gallery / generated-preview render: one size, no collection (static rows), optional forced night. */
    fun renderOne(ctx0: Context, kind: WidgetKind, w: Int, h: Int, opts: WidgetOptions, night: Boolean?,
                  textChoice: Int = 0): RemoteViews {
        val ctx = WidgetLocale.wrap(ctx0)   // 1.0 FXW FIND-2: the app's language, as on the home screen (a no-op in a screen)
        val d = WidgetData.load(ctx)
        // The gallery draws its own sample wallpaper; a forced night state stands for its dark sample, so see-through
        // text is chosen against that sample instead of the phone's real wallpaper.
        val wall = when (night) { null -> null; true -> WidgetPalette.Wall.DARK; false -> WidgetPalette.Wall.LIGHT }
        return build(ctx, kind, d, opts, Ink(ctx, opts, night, wall, textChoice, surface(kind)), w.coerceAtLeast(40), h.coerceAtLeast(40), true)
    }
}
