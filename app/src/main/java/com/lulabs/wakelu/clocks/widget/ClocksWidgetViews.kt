package com.lulabs.wakelu.clocks.widget

import android.app.PendingIntent
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.widget.WidgetFit

/* Lane W: RemoteViews parts shared by the three clocks widgets (card root, 48 dp disc buttons, label fitting). */
internal object ClocksWidgetViews {
    /**
     * The card (clocks_wg_root: background ImageView + the content box), the base Ink background applied.
     * fix3 QA04b-4: a launcher REAPPLIES a redraw with the same root layout onto the view tree it already shows
     * (RemoteViews.reapply: every action replayed, nothing reset). So (1) every caller clears clocks_wg_box
     * (`rv.removeAllViews(R.id.clocks_wg_box)`) before its first addView, like the base widgets clear w_rows, and
     * (2) the box's gravity and padding are set on EVERY build, never only when they differ from the XML defaults:
     * a skipped setter would leave the previous draw's value (a centred box after laps appear, a 1-row padding after
     * a resize). Both rules are checked by the source scan in test/jvm/clocks_widget/Fix3Cases.kt.
     */
    fun root(ctx: Context, ink: ClocksInk, open: PendingIntent, gravity: Int = Gravity.TOP, h: Int = 0,
             world: Boolean = false, side: Int = if (world) ClocksWidgetRules.PAD_TEXT else ClocksWidgetRules.PAD): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.clocks_wg_root)
        ink.background(rv)
        rv.setOnClickPendingIntent(android.R.id.background, open)
        rv.setInt(R.id.clocks_wg_box, "setGravity", gravity)
        // 1.1 lane WC (§e.0): content on the 16 / 14 / 12 dp lines. Disc widgets: box 12 / 14 / 12 / 8 (a 40 dp disc
        // sits 4 dp inside its 48 dp box); World clock: 16 / 14 / 16 / 12. On a 1-row cell (Pixel 2x1 = 58 dp) the
        // 48 dp buttons / the two-line cell keep their size and the top / bottom padding gives way; on a narrow card
        // [side] gives way (ClocksWidgetRules.rowPad / worldPadH).
        val d = ctx.resources.displayMetrics.density
        val ph = Math.round(side * d)
        val pt = Math.round((if (world) ClocksWidgetRules.worldPadTop(h) else ClocksWidgetRules.padTop(h)) * d)
        val pb = Math.round((if (world) ClocksWidgetRules.worldPadBottom(h) else ClocksWidgetRules.padBottom(h)) * d)
        rv.setViewPadding(R.id.clocks_wg_box, ph, pt, ph, pb)
        return rv
    }

    /** A text-bearing part: the _sh copy when see-through text gets the soft shadow (base Ink.layout rule). */
    fun part(ctx: Context, ink: ClocksInk, plain: Int, sh: Int): RemoteViews = RemoteViews(ctx.packageName, ink.layout(plain, sh))

    /** One 48 dp touch box with a 40 dp disc (1.1 lane WC, §b.3): [primary] = disc / on_disc, else tonal / on_tonal
     *  (ClocksInk). Boxes abut: two discs are 8 dp apart. */
    fun disc(ctx: Context, ink: ClocksInk, primary: Boolean, icon: Int, desc: CharSequence, pi: PendingIntent): RemoteViews {
        val d = RemoteViews(ctx.packageName, R.layout.clocks_wg_disc)
        d.setImageViewResource(R.id.clocks_wg_disc_icon, icon)
        if (primary) ink.primary(d, R.id.clocks_wg_disc_fill, R.id.clocks_wg_disc_icon)
        else ink.secondary(d, R.id.clocks_wg_disc_fill, R.id.clocks_wg_disc_icon)
        d.setOnClickPendingIntent(R.id.clocks_wg_disc_box, pi)
        d.setContentDescription(R.id.clocks_wg_disc_box, desc)
        return d
    }

    /** [sp] lowered (1 sp steps, never below 10) until one line of [text] is at most [maxH] dp tall at this font scale. */
    fun lineSp(ctx: Context, sp: Float, maxH: Float, face: WidgetFit.Face = WidgetFit.REGULAR, text: CharSequence = "Ag8"): Float {
        var s = sp
        while (s > 10f && WidgetFit.line(ctx, s, face, text) > maxH) s -= 1f
        return s
    }

    /** 1.1 lane WC "whole or absent" (§e.0): the first of [candidates] that fits [wDp] on one line at [sp], or null
     *  when none does (the caller hides the view: Wakelu's own words are never cut to "…"). */
    fun whole(ctx: Context, candidates: List<CharSequence>, sp: Float, face: WidgetFit.Face, wDp: Float): CharSequence? {
        for (c in candidates) if (WidgetFit.width(ctx, c, sp, face) <= wDp) return c
        return null
    }

    /** Sets a child's start margin in dp (API 31 RemoteViews.setViewLayoutMargin): tiles / cells after the first. */
    fun marginStart(rv: RemoteViews, id: Int, dp: Int) =
        rv.setViewLayoutMargin(id, RemoteViews.MARGIN_START, dp.toFloat(), android.util.TypedValue.COMPLEX_UNIT_DIP)

    fun show(rv: RemoteViews, id: Int, on: Boolean) = rv.setViewVisibility(id, if (on) View.VISIBLE else View.GONE)
}
