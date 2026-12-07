package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.widget.WidgetKind
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPrefs
import com.lulabs.wakelu.v10.old011.widget.WidgetKind as WidgetKind11

/*
 * Wakelu 1.0 lane U, part 1d: widget configurations across the update. 0.1.1's WidgetPrefs (verbatim copy) writes
 * the device-protected "widgets" shared_prefs file (Fix011.widgets), frozen as fixtures/widgets-011.xml; the current
 * WidgetPrefs reads that file: per-widget options, see-through text color, never-configured widget = defaults
 * (show all), the "switched off from a widget today" bookkeeping (until local midnight) and the API 35 preview keys.
 * Fidelity gap (named): XmlPrefs is a stand-in for Android's SharedPreferencesImpl (same file layout, sorted keys,
 * typed values); the device chain (0.1.1 -> 0.2 -> 0.3 -> 0.4 installs over real widgets) covers the real one.
 */
object Widgets {
    fun run() {
        T.group = "widgets"
        val xml = Frozen.text("widgets-011.xml", Fix011.widgets())
        T.check("stand-in parser round-trips the frozen XML byte-for-byte", XmlPrefs.fromXml(xml).toXml() == xml)
        val ctx = FakeCtx(linkedMapOf("widgets" to XmlPrefs.fromXml(xml)))
        T.check("widget 41: options kept (35 %, wallpaper colors, only switched-on alarms)",
            WidgetPrefs.get(ctx, 41) == WidgetOptions(transparency = 35, colorMode = 3, showAll = false)) { "${WidgetPrefs.get(ctx, 41)}" }
        T.check("widget 41: see-through text color white kept", WidgetPrefs.textColor(ctx, 41) == 1)
        T.check("widget 42: options kept (light)", WidgetPrefs.get(ctx, 42) == WidgetOptions(transparency = 0, colorMode = 1, showAll = true))
        T.check("widget 42: text color black kept", WidgetPrefs.textColor(ctx, 42) == 2)
        T.check("widget 43 (never configured): defaults, show all", WidgetPrefs.get(ctx, 43) == WidgetOptions() && WidgetOptions().showAll &&
            WidgetPrefs.textColor(ctx, 43) == 0)
        val since = la(2026, 11, 10, 0, 0)
        val off = WidgetPrefs.recentlyOff(ctx, since)
        T.check("switched off from a widget today: alarms 8 and 1 with their ring slots",
            off.keys == setOf(8L, 1L) && off[1]!!.ringAt == la(2026, 11, 11, 6, 45) && off[8]!!.ringAt == 0L &&
                off[1]!!.offAt == NOW0 - 1_800_000L) { "${off.mapValues { "${it.value.offAt}:${it.value.ringAt}" }}" }
        T.check("group 10 switched off from a widget today", WidgetPrefs.recentlyOffGroups(ctx, since) == setOf(10L))
        T.check("group members keep their ring slots", WidgetPrefs.groupHeldRings(ctx, since) ==
            mapOf(1L to la(2026, 11, 11, 6, 45), 6L to la(2026, 11, 13, 5, 50)))
        val tomorrow = la(2026, 11, 11, 0, 0)
        T.check("after local midnight the bookkeeping expires", WidgetPrefs.recentlyOff(ctx, tomorrow).isEmpty() &&
            WidgetPrefs.recentlyOffGroups(ctx, tomorrow).isEmpty() && WidgetPrefs.groupHeldRings(ctx, tomorrow).isEmpty())
        T.check("every 0.1.1 widget kind still exists by name (pv_<KIND> keys)", WidgetKind11.values().all { k ->
            try { WidgetKind.valueOf(k.name); true } catch (e: IllegalArgumentException) { false }
        })
        T.check("preview keys kept: ALARMS 11|en-US, NEXT 11|zh-TW, CLOCK none (so 1.0 republishes every preview once)",
            WidgetPrefs.previewKey(ctx, WidgetKind.ALARMS) == "11|en-US" && WidgetPrefs.previewKey(ctx, WidgetKind.NEXT) == "11|zh-TW" &&
                WidgetPrefs.previewKey(ctx, WidgetKind.CLOCK) == "")
        T.check("current WidgetPrefs reads only device-protected storage (works before first unlock)", ctx.ceReads == 0)
        // The opening of the app after the update clears the bookkeeping (R2-M2 hook) and keeps the options.
        T.check("clearRecentlyOff after the update: had entries, clears them, options untouched",
            WidgetPrefs.clearRecentlyOff(ctx) && WidgetPrefs.recentlyOff(ctx, since).isEmpty() &&
                WidgetPrefs.get(ctx, 41) == WidgetOptions(transparency = 35, colorMode = 3, showAll = false))
    }
}
