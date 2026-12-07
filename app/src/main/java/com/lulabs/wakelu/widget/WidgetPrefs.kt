package com.lulabs.wakelu.widget

import android.content.Context
import android.content.SharedPreferences

/*
 * Lane D / W2. Per-widget options + bookkeeping in DEVICE-PROTECTED storage, so widgets can be drawn at
 * LOCKED_BOOT_COMPLETED (before the first unlock). Never touches credential-encrypted storage. All calls are
 * failure-tolerant: a storage problem falls back to defaults rather than breaking a widget update.
 * Keys: t_/c_/a_<id> = WidgetOptions; x_<id> = see-through text color (0 auto, 1 white, 2 black; R2-S4, kept out of
 * the frozen WidgetOptions); ro = alarms switched off FROM A WIDGET today ("id:offAt:ringAt,..."; R2-M2: the row stays
 * where it was, dimmed, until the first redraw after local midnight or until the app is opened); rg = the same for
 * groups ("id:offAt,..."); gr = (W3) the ring each member of such a group had ("alarmId:offAt:ringAt,...").
 * A missing a_<id> means "show all" (R2-M2 default since W2); a stored false (chosen in widget settings) is kept.
 */
internal object WidgetPrefs {
    private const val FILE = "widgets"

    private fun sp(ctx: Context): SharedPreferences? = try {
        ctx.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)
    } catch (t: Throwable) { null }

    fun get(ctx: Context, widgetId: Int): WidgetOptions {
        val p = sp(ctx) ?: return WidgetOptions()
        return try {
            WidgetOptions(
                transparency = p.getInt("t_$widgetId", 0).coerceIn(0, 100),
                // 1.1 lane M (§c.5): a missing c_<id> = the default for new widgets (3, Wallpaper colors; was 0). A stored
                // value is never rewritten: a 1.0 "Auto" 0 stays 0 (now the Wakelu palette, still following dark mode).
                colorMode = p.getInt("c_$widgetId", WidgetOptions().colorMode).coerceIn(0, 3),
                showAll = p.getBoolean("a_$widgetId", WidgetOptions().showAll),
            )
        } catch (t: Throwable) { WidgetOptions() }
    }

    fun put(ctx: Context, widgetId: Int, o: WidgetOptions) {
        try {
            sp(ctx)?.edit()?.putInt("t_$widgetId", o.transparency.coerceIn(0, 100))
                ?.putInt("c_$widgetId", o.colorMode.coerceIn(0, 3))?.putBoolean("a_$widgetId", o.showAll)?.apply()
        } catch (t: Throwable) { }
    }

    /** See-through text color choice of a widget: 0 auto (default), 1 white, 2 black. */
    fun textColor(ctx: Context, widgetId: Int): Int =
        try { (sp(ctx)?.getInt("x_$widgetId", 0) ?: 0).coerceIn(0, 2) } catch (t: Throwable) { 0 }

    fun putTextColor(ctx: Context, widgetId: Int, v: Int) {
        try { sp(ctx)?.edit()?.putInt("x_$widgetId", v.coerceIn(0, 2))?.apply() } catch (t: Throwable) { }
    }

    /** Copy every per-widget key of [from] to [to] (backup restore). 1.1 lane M (§c.5): only the keys [from] HAS are
     *  written (values read through get / textColor, so they're sanitized as before); a key [from] lacks is removed
     *  from [to], never written as today's default, so a restored widget that never chose keeps reading "no key"
     *  (colour 3 since 1.1). The widgets file isn't in the backup rules, so on a new phone every restored id is "no key". */
    fun copy(ctx: Context, from: Int, to: Int) {
        try {
            val p = sp(ctx) ?: return
            val o = get(ctx, from)
            val x = textColor(ctx, from)
            val e = p.edit()
            if (p.contains("t_$from")) e.putInt("t_$to", o.transparency) else e.remove("t_$to")
            if (p.contains("c_$from")) e.putInt("c_$to", o.colorMode) else e.remove("c_$to")
            if (p.contains("a_$from")) e.putBoolean("a_$to", o.showAll) else e.remove("a_$to")
            if (p.contains("x_$from")) e.putInt("x_$to", x) else e.remove("x_$to")
            e.apply()
        } catch (t: Throwable) { }
    }

    fun remove(ctx: Context, widgetIds: IntArray) {
        try {
            val e = sp(ctx)?.edit() ?: return
            for (id in widgetIds) e.remove("t_$id").remove("c_$id").remove("a_$id").remove("x_$id")
            e.apply()
        } catch (t: Throwable) { }
    }

    // ---- R2-M2: switched off from a widget, kept in place until midnight / app open ----

    /** An alarm switched off from a widget at [offAt]; [ringAt] = the ring it had then (0 = none), its sort key. */
    class Off(val offAt: Long, val ringAt: Long)

    private fun parse(s: String?): Map<Long, Off> {
        if (s.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<Long, Off>()
        for (e in s.split(',')) {
            val p = e.split(':')
            val id = p.getOrNull(0)?.toLongOrNull() ?: continue
            out[id] = Off(p.getOrNull(1)?.toLongOrNull() ?: 0L, p.getOrNull(2)?.toLongOrNull() ?: 0L)
        }
        return out
    }

    private fun write(ctx: Context, key: String, m: Map<Long, Off>) {
        try {
            sp(ctx)?.edit()?.putString(key, m.entries.take(64).joinToString(",") { "${it.key}:${it.value.offAt}:${it.value.ringAt}" })?.apply()
        } catch (t: Throwable) { }
    }

    /** Entries switched off since [since] (local midnight); older entries are dropped on the next write. */
    fun recentlyOff(ctx: Context, since: Long): Map<Long, Off> =
        try { parse(sp(ctx)?.getString("ro", "")).filterValues { it.offAt >= since } } catch (t: Throwable) { emptyMap() }

    fun recentlyOffGroups(ctx: Context, since: Long): Set<Long> =
        try { parse(sp(ctx)?.getString("rg", "")).filterValues { it.offAt >= since }.keys } catch (t: Throwable) { emptySet() }

    /** Record a widget toggle: off -> remember it (with its ring time), on -> forget it. */
    fun markOff(ctx: Context, alarmId: Long, off: Boolean, ringAt: Long, now: Long, since: Long) {
        val m = LinkedHashMap(recentlyOff(ctx, since))
        if (off) m[alarmId] = Off(now, ringAt) else m.remove(alarmId)
        write(ctx, "ro", m)
    }

    fun markGroupOff(ctx: Context, groupId: Long, off: Boolean, now: Long, since: Long) {
        val m = LinkedHashMap(parse(try { sp(ctx)?.getString("rg", "") } catch (t: Throwable) { "" }).filterValues { it.offAt >= since })
        if (off) m[groupId] = Off(now, 0L) else m.remove(groupId)
        write(ctx, "rg", m)
    }

    /** W3: the ring each member had when its GROUP was switched off from a widget today (key "gr", same format as
     *  "ro"), so the member rows keep their ring-order slot (ListOrder.Item.at) until midnight, like a row switch. */
    fun groupHeldRings(ctx: Context, since: Long): Map<Long, Long> =
        try { parse(sp(ctx)?.getString("gr", "")).filterValues { it.offAt >= since }.mapValues { it.value.ringAt } }
        catch (t: Throwable) { emptyMap() }

    /** Group switched off from a widget: remember each member's ring ([rings] alarmId -> ringAt, 0 = none); switched
     *  back on: forget [memberIds]. */
    fun markGroupMembers(ctx: Context, off: Boolean, rings: Map<Long, Long>, memberIds: Collection<Long>, now: Long, since: Long) {
        val m = LinkedHashMap(parse(try { sp(ctx)?.getString("gr", "") } catch (t: Throwable) { "" }).filterValues { it.offAt >= since })
        if (off) for ((id, at) in rings) m[id] = Off(now, at) else for (id in memberIds) m.remove(id)
        write(ctx, "gr", m)
    }

    /** The app was opened: from now on off alarms sort below the on ones again (R2-M2). Coordinator hook, see
     *  widgets2-requests.md; without it the entries expire at local midnight. */
    fun clearRecentlyOff(ctx: Context): Boolean = try {
        val p = sp(ctx)
        val had = !p?.getString("ro", "").isNullOrEmpty() || !p?.getString("rg", "").isNullOrEmpty() ||
            !p?.getString("gr", "").isNullOrEmpty()
        if (had) p?.edit()?.remove("ro")?.remove("rg")?.remove("gr")?.apply()
        had
    } catch (t: Throwable) { false }

    /** "<versionCode>|<locale>" for which the API 35+ generated preview of [kind] was last published ("" = never). */
    fun previewKey(ctx: Context, kind: WidgetKind): String =
        try { sp(ctx)?.getString("pv_${kind.name}", "") ?: "" } catch (t: Throwable) { "" }

    fun setPreviewKey(ctx: Context, kind: WidgetKind, v: String) {
        try { sp(ctx)?.edit()?.putString("pv_${kind.name}", v)?.apply() } catch (t: Throwable) { }
    }
}
