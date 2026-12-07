package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.widget.RemoteViews
import com.lulabs.wakelu.widget.Ink
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPalette

/*
 * Lane W: colours of one clocks widget draw. Text, the card and see-through text go through the BASE Ink unchanged
 * (same roles, same R2-S4 see-through rule, same _sh layouts). What it adds: the opaque 48 dp button discs and preset
 * chips, whose fills never depend on transparency or the wallpaper (spec WIDGET_DESIGN_1.1 c.4):
 *   primary   = the 1.1 `disc` fill + `on_disc` glyph          (Start / Pause / Resume / Stop)
 *   secondary = the 1.1 `tonal` fill + `on_tonal` glyph        (Lap / Reset / +1 min / "+" chip)
 *   chip      = `tonal` fill; label, named-preset length and "+" all `on_tonal` (tokens.json tonal_rule: only on_tonal
 *               is drawn on a tonal surface; secondary vs primary is shown by weight and size there)
 * 1.1 lane T: the colours come from the base Ink's roles (Ink.fill / Ink.text with Ink.Role.*), so the host-resolved
 * resource path (real widgets) and the forced-night int path (gallery / previews) are Ink's own. ClocksWidgetContrast
 * mirrors the pairs for the JVM test.
 */
internal class ClocksInk(ctx: Context, opts: WidgetOptions, forcedNight: Boolean?,
                         wallOverride: WidgetPalette.Wall? = null, textChoice: Int = 0) {
    val ink = Ink(ctx, opts, forcedNight, wallOverride, textChoice)

    val see: Boolean get() = ink.see
    fun layout(plain: Int, sh: Int): Int = ink.layout(plain, sh)
    fun text(rv: RemoteViews, id: Int, role: Ink.Role = Ink.Role.TEXT) = ink.text(rv, id, role)
    fun icon(rv: RemoteViews, id: Int, role: Ink.Role = Ink.Role.TEXT) = ink.icon(rv, id, role)
    fun background(rv: RemoteViews) = ink.background(rv)

    /** Primary disc: [fillId] ImageView = disc, [iconId] glyph = on_disc. */
    fun primary(rv: RemoteViews, fillId: Int, iconId: Int) {
        ink.fill(rv, fillId, Ink.Role.DISC)
        ink.fill(rv, iconId, Ink.Role.ON_DISC)
    }

    /** Secondary (tonal) disc: tonal fill, on_tonal glyph. */
    fun secondary(rv: RemoteViews, fillId: Int, iconId: Int) {
        ink.fill(rv, fillId, Ink.Role.TONAL)
        ink.fill(rv, iconId, Ink.Role.ON_TONAL)
    }

    /** Preset chip: tonal fill, [labelId] / [subId] (a named preset's length) text and the optional "+" icon all on_tonal. */
    fun chip(rv: RemoteViews, fillId: Int, labelId: Int, subId: Int, iconId: Int) {
        ink.fill(rv, fillId, Ink.Role.TONAL)
        ink.text(rv, labelId, Ink.Role.ON_TONAL)
        ink.text(rv, subId, Ink.Role.ON_TONAL)
        ink.fill(rv, iconId, Ink.Role.ON_TONAL)
    }
}
