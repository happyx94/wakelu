package com.lulabs.wakelu.clocks.widget

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import com.lulabs.wakelu.R
import com.lulabs.wakelu.widget.WidgetOptions

/*
 * Wakelu 0.4 "Clocks", lane W. The three clocks widgets. The 0.1/0.2 WidgetKind enum is frozen (WidgetHost, the
 * gallery and WidgetConfigActivity iterate it), so these live in a parallel set that reuses the base rules unchanged:
 * WidgetOptions (transparency 0..100, colour mode), Ink / WidgetPalette (colours, see-through text, _sh layouts),
 * WidgetFit (font-scale fit, DIP sizes), WidgetRules.entryPlan (the size map).
 */
enum class ClocksWidgetKind { TIMER, STOPWATCH, WORLD }

internal object ClocksWidgetKinds {
    fun provider(ctx: Context, k: ClocksWidgetKind): ComponentName = when (k) {
        ClocksWidgetKind.TIMER -> ComponentName(ctx, TimerWidgetProvider::class.java)
        ClocksWidgetKind.STOPWATCH -> ComponentName(ctx, StopwatchWidgetProvider::class.java)
        ClocksWidgetKind.WORLD -> ComponentName(ctx, WorldClockWidgetProvider::class.java)
    }

    fun ofClass(name: String?): ClocksWidgetKind? = when (name) {
        TimerWidgetProvider::class.java.name -> ClocksWidgetKind.TIMER
        StopwatchWidgetProvider::class.java.name -> ClocksWidgetKind.STOPWATCH
        WorldClockWidgetProvider::class.java.name -> ClocksWidgetKind.WORLD
        else -> null
    }

    fun nameRes(k: ClocksWidgetKind): Int = when (k) {
        ClocksWidgetKind.TIMER -> R.string.clocks_wg_timer_name
        ClocksWidgetKind.STOPWATCH -> R.string.clocks_wg_sw_name
        ClocksWidgetKind.WORLD -> R.string.clocks_wg_world_name
    }

    /** Size (dp) when the launcher reports none = the provider's target cells on a Pixel 5-column grid (base rule:
     *  4x2 = 260x135, 2x2 = 124x135). */
    fun defaultSize(k: ClocksWidgetKind): Pair<Int, Int> = when (k) {
        ClocksWidgetKind.TIMER -> 260 to 135
        ClocksWidgetKind.STOPWATCH -> 124 to 135
        ClocksWidgetKind.WORLD -> 260 to 135
    }

    /** Safety entry a little under minResize, so the host always finds a RemoteViews that fits (base QA vc2 Step 8). */
    fun floorSize(k: ClocksWidgetKind): Pair<Int, Int> = when (k) {
        ClocksWidgetKind.TIMER -> 100 to 90
        ClocksWidgetKind.STOPWATCH -> 100 to 50
        ClocksWidgetKind.WORLD -> 100 to 50
    }
}

/*
 * Per-widget settings of the clocks widgets in DEVICE-PROTECTED storage, own file "clocks_widgets" (keys namespaced
 * clocks_wg_, never mixed with the base "widgets" file): clocks_w_t_/c_<id> = WidgetOptions transparency / colour mode,
 * clocks_w_x_<id> = see-through text colour (0 auto, 1 white, 2 black: the base R2-S4 choice), clocks_w_m_<id> = World
 * clock cities mode (0 follow the World clock list, 1 the widget's own keys), clocks_w_k_<id> = those keys (one per
 * line), clocks_w_pv_<KIND> = the API 35+ generated preview's "<versionCode>|<locale>". Failure-tolerant like the base.
 */
internal object ClocksWidgetPrefs {
    private const val FILE = "clocks_widgets"

    private fun sp(ctx: Context): SharedPreferences? = try {
        ctx.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)
    } catch (t: Throwable) { null }

    fun opts(ctx: Context, id: Int): WidgetOptions {
        val p = sp(ctx) ?: return WidgetOptions()
        return try {
            WidgetOptions(transparency = p.getInt("clocks_w_t_$id", 0).coerceIn(0, 100),
                // 1.1 lane M (§c.5): a missing clocks_w_c_<id> = the default for new widgets (3, Wallpaper colors; was 0);
                // a stored value (a 1.0 "Auto" 0 included) is kept as it is
                colorMode = p.getInt("clocks_w_c_$id", WidgetOptions().colorMode).coerceIn(0, 3))
        } catch (t: Throwable) { WidgetOptions() }
    }

    fun putOpts(ctx: Context, id: Int, o: WidgetOptions) {
        try {
            sp(ctx)?.edit()?.putInt("clocks_w_t_$id", o.transparency.coerceIn(0, 100))
                ?.putInt("clocks_w_c_$id", o.colorMode.coerceIn(0, 3))?.apply()
        } catch (t: Throwable) { }
    }

    fun textColor(ctx: Context, id: Int): Int =
        try { (sp(ctx)?.getInt("clocks_w_x_$id", 0) ?: 0).coerceIn(0, 2) } catch (t: Throwable) { 0 }

    fun putTextColor(ctx: Context, id: Int, v: Int) {
        try { sp(ctx)?.edit()?.putInt("clocks_w_x_$id", v.coerceIn(0, 2))?.apply() } catch (t: Throwable) { }
    }

    fun cityMode(ctx: Context, id: Int): Int =
        try { (sp(ctx)?.getInt("clocks_w_m_$id", 0) ?: 0).coerceIn(0, 1) } catch (t: Throwable) { 0 }

    fun cityKeys(ctx: Context, id: Int): List<String> =
        try { ClocksWidgetRules.decodeKeys(sp(ctx)?.getString("clocks_w_k_$id", "")) } catch (t: Throwable) { emptyList() }

    fun putCities(ctx: Context, id: Int, mode: Int, keys: List<String>) {
        try {
            sp(ctx)?.edit()?.putInt("clocks_w_m_$id", mode.coerceIn(0, 1))
                ?.putString("clocks_w_k_$id", ClocksWidgetRules.encodeKeys(keys))?.apply()
        } catch (t: Throwable) { }
    }

    /** Backup restore: copy [from]'s keys to [to]. 1.1 lane M (§c.5): only the keys [from] HAS are written (sanitized
     *  through the readers, as before); a key [from] lacks is removed from [to], so "no key" stays "no key" (colour 3). */
    fun copy(ctx: Context, from: Int, to: Int) {
        try {
            val p = sp(ctx) ?: return
            val o = opts(ctx, from)
            val x = textColor(ctx, from); val m = cityMode(ctx, from); val k = ClocksWidgetRules.encodeKeys(cityKeys(ctx, from))
            val e = p.edit()
            if (p.contains("clocks_w_t_$from")) e.putInt("clocks_w_t_$to", o.transparency) else e.remove("clocks_w_t_$to")
            if (p.contains("clocks_w_c_$from")) e.putInt("clocks_w_c_$to", o.colorMode) else e.remove("clocks_w_c_$to")
            if (p.contains("clocks_w_x_$from")) e.putInt("clocks_w_x_$to", x) else e.remove("clocks_w_x_$to")
            if (p.contains("clocks_w_m_$from")) e.putInt("clocks_w_m_$to", m) else e.remove("clocks_w_m_$to")
            if (p.contains("clocks_w_k_$from")) e.putString("clocks_w_k_$to", k) else e.remove("clocks_w_k_$to")
            e.apply()
        } catch (t: Throwable) { }
    }

    fun remove(ctx: Context, ids: IntArray) {
        try {
            val e = sp(ctx)?.edit() ?: return
            for (id in ids) e.remove("clocks_w_t_$id").remove("clocks_w_c_$id").remove("clocks_w_x_$id")
                .remove("clocks_w_m_$id").remove("clocks_w_k_$id")
            e.apply()
        } catch (t: Throwable) { }
    }

    fun previewKey(ctx: Context, k: ClocksWidgetKind): String =
        try { sp(ctx)?.getString("clocks_w_pv_${k.name}", "") ?: "" } catch (t: Throwable) { "" }

    fun setPreviewKey(ctx: Context, k: ClocksWidgetKind, v: String) {
        try { sp(ctx)?.edit()?.putString("clocks_w_pv_${k.name}", v)?.apply() } catch (t: Throwable) { }
    }
}
