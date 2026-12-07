package com.lulabs.wakelu.widget

import android.content.Context
import android.widget.RemoteViews

/*
 * Widget API used by the data layer and the in-app widget gallery. CONTRACT FILE: frozen signatures; lane D
 * (widgets) implements the bodies and owns everything else under widget/.
 */
// 1.1 lane P (spec C3): NEXT_COMPACT (the 2x1 pill) is appended LAST, so the existing ordinals (placed widgets, the pin
// callback's ordinal extra) never move; tools/v10_upgrade_test.sh reads this line, keep it on one line.
enum class WidgetKind { ALARMS, NEXT, CLOCK, NEXT_COMPACT }

data class WidgetOptions(
    /** Background transparency 0..100 (0 = opaque card, 100 = no card, text gets a soft shadow). */
    val transparency: Int = 0,
    /** 3 = wallpaper colors (dynamic system_accent*; the default for new widgets since 1.1, spec §c.5), 0 = the Wakelu
     *  palette following dark mode (1.0's "auto"), 1 = light, 2 = dark. UI order + index map: WidgetColorModes. */
    val colorMode: Int = 3,
    /** Alarms widget: list every alarm, off ones dimmed below the ones that are on (true, default since W2 / R2-M2),
     *  or only those that are on (false; an alarm switched off from the widget still keeps its row until midnight). */
    val showAll: Boolean = true,
)

object WidgetUpdater {
    /** Redraw every placed Wakelu widget now (called after every data change, locale/time change, boot). */
    fun updateAll(ctx: Context): Unit = WidgetHost.updateAll(ctx)
}

object WidgetRenderer {
    /** The real RemoteViews a widget of [kind] would show at [widthDp] x [heightDp] with [opts], for the gallery
     *  (RemoteViews.apply) and for generated previews. [night] forces the night variant for colorMode auto. */
    fun render(ctx: Context, kind: WidgetKind, widthDp: Int, heightDp: Int, opts: WidgetOptions, night: Boolean? = null): RemoteViews =
        WidgetHost.renderOne(ctx, kind, widthDp, heightDp, opts, night)
}

object WidgetPin {
    /** requestPinAppWidget for [kind]; false when the launcher doesn't support pinning (caller shows how to add by hand). */
    fun request(ctx: Context, kind: WidgetKind): Boolean = request(ctx, kind, WidgetOptions())
    /** Same, and the new widget starts with [opts] (applied in the pin success callback). Added 2026-11-08 (R1). */
    fun request(ctx: Context, kind: WidgetKind, opts: WidgetOptions): Boolean = WidgetPinImpl.request(ctx, kind, opts)
    fun isSupported(ctx: Context): Boolean = WidgetPinImpl.isSupported(ctx)
}
