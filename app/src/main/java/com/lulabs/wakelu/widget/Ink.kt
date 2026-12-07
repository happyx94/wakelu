package com.lulabs.wakelu.widget

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R

/*
 * Lane D / W2 / W3; 1.1 lane T (theme foundation). Applies one widget's colours to RemoteViews.
 *
 * HOW TO USE (layout lanes, 1.1):
 *   val ink = Ink(ctx, opts, forcedNight, wallOverride, textChoice)          // one per widget draw (host passes these)
 *   // the pill / container-tinted 1x1 whose own fill is the see-through surface: Ink(..., surface = Ink.Surface.CONTAINER)
 *   rv = RemoteViews(pkg, ink.layout(R.layout.x, R.layout.x_sh))             // *_sh = white see-through text + shadow
 *   ink.background(rv)                       // card ImageView R.id.w_bg: surface colour + alpha from transparency
 *   ink.text(rv, R.id.time)                  // TextView / TextClock text colour, role TEXT (default)
 *   ink.text(rv, R.id.sub, Ink.Role.TEXT2)   // any Role; TEXT/TEXT2/ACCENT go black/white above 10 % (see-through)
 *   ink.icon(rv, R.id.glyph, Ink.Role.ON_DISC)          // white-glyph ImageView, setColorFilter
 *   ink.fill(rv, R.id.disc_fill, Ink.Role.DISC)         // a shape ImageView used as a fill: always the opaque theme colour
 *   ink.imageTint(rv, R.id.img, Ink.Role.ACCENT)        // ImageView.setImageTintList
 *   ink.backgroundTint(rv, R.id.chip, Ink.Role.TONAL)   // View.setBackgroundTintList (the view needs a background)
 *   ink.badge(rv); ink.divider(rv, id)
 *   ink.switchSlot(rv, sw, ringId, lockedId, checked, locked, desc)   // the 1.1 switch: drawables + outline + group-off
 *   ink.color(Ink.Role.TEXT, night = false)             // resolved ARGB (fit maths, bitmaps); ink.colorRes(role) = R.color id
 * Rules (spec WIDGET_DESIGN_1.1 c.1-c.4, tokens.json pairs): only ON_TONAL on TONAL; ON_DISC on DISC; PILL_ICON on
 * PILL_DISC; ON_CONTAINER / CONTAINER2 on CONTAINER; WARN_BG mark on a WARN disc; TEXT / TEXT2 / ACCENT on the card.
 * Discs (DISC, TONAL, PILL_DISC, WARN) and the glyphs on them stay OPAQUE theme colours in see-through mode (c.4).
 *
 * forcedNight == null (real widgets): colours go out as colour RESOURCES (RemoteViews.setColor / setColorStateList),
 * resolved by the host at apply time, so Auto follows dark mode and Wallpaper colors follow the current wallpaper live.
 * forcedNight != null (gallery "dark"/"light" sample): ints resolved here under that night state (setColorInt); the
 * switch uses the fixed day / night / wall_d / wall_n drawables (WidgetPalette.forcedRoles).
 * See-through text (transparency > T_SEE) is always black/white ints, a day/night pair for Auto + Wallpaper modes,
 * picked by WidgetPalette.seeTextFor (R2-S4: white + shadow on unknown / mixed wallpapers; [textChoice] = the
 * widget's "Text color" setting, 0 auto / 1 white / 2 black). White see-through text always uses the *_sh layouts.
 */
internal class Ink(private val ctx: Context, private val opts: WidgetOptions, private val forcedNight: Boolean?,
                   private val wallOverride: WidgetPalette.Wall? = null, private val textChoice: Int = 0,
                   private val surface: Surface = Surface.CARD) {
    /** Colour roles (spec c.1). CARD and DIVIDER are the card itself and its hairline. */
    enum class Role {
        TEXT, TEXT2, ACCENT,
        CONTAINER, ON_CONTAINER, CONTAINER2, DISC, ON_DISC, TONAL, ON_TONAL, PILL_DISC, PILL_ICON, WARN, WARN_BG,
        CARD, DIVIDER
    }

    /** What the widget's see-through background IS: the card (every 1.0 widget) or the container (the 1.1 pill and the
     *  container-tinted Next 1x1, spec c.4 items 2-3: its fill follows transparency like the card, and the text on it,
     *  ON_CONTAINER / CONTAINER2, then follows the see-through rule). */
    enum class Surface { CARD, CONTAINER }

    /** W4 (R4-S2): how the switch outline is drawn: none, the 2-tone pair (w_sw_ring: 1 dp black outside, 1 dp white
     *  inside) or ONE 1.5 dp stroke tinted black or white for the composite (w_sw_ring_solid). */
    enum class RingStyle { NONE, PAIR, SOLID }

    companion object {
        /** W3: switch outline only above this transparency (see [ringStyle]). */
        const val RING_MIN_T = 5
        /** W4 (R4-S2): on a known, uniform wallpaper the outline is drawn only when the bare track (on or off colour)
         *  would fall below this ratio against the estimated composite (WCAG 1.4.11 non-text, 3:1). */
        const val RING_MIN_BARE = 3.0
    }

    val transparency = opts.transparency.coerceIn(0, 100)
    private val roles = WidgetPalette.roles(opts.colorMode)
    private val colorMode = opts.colorMode
    private val dayCtx = WidgetPalette.nightContext(ctx, false)
    private val nightCtx = WidgetPalette.nightContext(ctx, true)
    val see = transparency > WidgetPalette.T_SEE
    private val seeDay: Int
    private val seeNight: Int
    /** W4 (R4-S2): the single outline's colour (black/white for the estimated composite, never the user's text
     *  choice: a white outline the user picked for text would vanish on a light composite), day and night card. */
    private val ringDay: Int
    private val ringNight: Int
    /** W4 (R4-S2): the single outline is needed on the day / night card (Auto and Wallpaper modes differ by night
     *  state: a Light card over a light wallpaper never needs it, the Dark card over the same wallpaper does). */
    private val ringNeedDay: Boolean
    private val ringNeedNight: Boolean
    /** W4 (R4-S2): outline style for this widget (same for every switch in it). */
    val ringStyle: RingStyle
    /** Use the *_sh layouts (white see-through text with a soft shadow). */
    val shadow: Boolean

    init {
        val info = if (wallOverride != null) WidgetPalette.WallInfo(wallOverride, false, WidgetPalette.gallerySample(wallOverride)) else WidgetPalette.wallInfo(ctx)
        val surfaceRes = if (surface == Surface.CONTAINER) roles.container else roles.bg
        val dayCard = dayCtx.getColor(surfaceRes)
        val nightCard = nightCtx.getColor(surfaceRes)
        seeDay = WidgetPalette.seeTextFor(dayCard, info, transparency, textChoice)
        seeNight = WidgetPalette.seeTextFor(nightCard, info, transparency, textChoice)
        ringDay = WidgetPalette.seeText(dayCard, info, transparency)
        ringNight = WidgetPalette.seeText(nightCard, info, transparency)
        // W4 (R4-S2): a wallpaper we can't estimate (unknown / MID / mixed) keeps the 2-tone pair above 5 %, because
        // one of black or white always clears 4.5:1 there. On a known uniform wallpaper the single outline appears only
        // in the night state whose card lets the bare track drop below 3:1 (switchSlot: alpha 0 in the other state).
        // 1.1: the bare switch edge = the mode's ON track / OFF outline in that state. Mirrored by contrast11.py ring_style.
        val dayOn = dayCtx.getColor(roles.swOnTrack); val dayOff = dayCtx.getColor(roles.swOffOutline)
        val nightOn = nightCtx.getColor(roles.swOnTrack); val nightOff = nightCtx.getColor(roles.swOffOutline)
        ringNeedDay = WidgetPalette.bareTrackMin(dayOn, dayOff, dayCard, info, transparency) < RING_MIN_BARE
        ringNeedNight = WidgetPalette.bareTrackMin(nightOn, nightOff, nightCard, info, transparency) < RING_MIN_BARE
        ringStyle = when {
            transparency <= RING_MIN_T -> RingStyle.NONE
            info.wall == WidgetPalette.Wall.MID || info.mixed -> RingStyle.PAIR
            // 1.0 FXU M1: two close wallpaper colours can leave the single black/white stroke under 3:1 over one of
            // them; the 2-tone pair (>= 4.58:1 on any colour) takes over there.
            (ringNeedDay && WidgetPalette.worstRatio(ringDay, dayCard, info, transparency) < 3.0) ||
                (ringNeedNight && WidgetPalette.worstRatio(ringNight, nightCard, info, transparency) < 3.0) -> RingStyle.PAIR
            ringNeedDay || ringNeedNight -> RingStyle.SOLID
            else -> RingStyle.NONE
        }
        val nowNight = forcedNight ?: WidgetPalette.systemNight()
        val seeNow = if (nowNight) seeNight else seeDay
        shadow = see && seeNow == WidgetPalette.WHITE
    }

    fun layout(plain: Int, sh: Int): Int = if (shadow) sh else plain

    /** 1.1 code review CR-M1: the same widget's ink on another see-through surface. The host builds one Ink per kind
     *  (WidgetHost.surface); a kind that draws one of its sizes on the container (the Next 1x1's circle, spec c.4
     *  item 3) takes `ink.on(Surface.CONTAINER)` for that size, so the black / white see-through ink (and the *_sh
     *  choice) is picked against the colour the text really sits on. */
    fun on(s: Surface): Ink = if (s == surface) this else Ink(ctx, opts, forcedNight, wallOverride, textChoice, s)

    /** W3 / W4 (switch contrast, WCAG 1.4.11): an outline is drawn over every switch when [ringStyle] != NONE.
     *  W3 measured: the bare track keeps >= 3.25:1 up to 5 % on any wallpaper; the pair is >= 4.58:1 on ANY colour.
     *  W4 (R4-S2): on a known uniform wallpaper only where the bare track would drop below 3:1, as one tinted stroke.
     *  1.1: re-measured with the 1.1 switch colours, record.md (contrast11.py W4 matrix). */
    val ring: Boolean get() = ringStyle != RingStyle.NONE

    /** The switch drawables for this draw (spec b.5): the mode's own w_sw_track_<m> / w_sw_thumb_<m> (host-resolved, so
     *  auto / wall follow dark mode), or in a forced gallery preview the fixed day / night / wall_d / wall_n variant. */
    private val swRoles: WidgetPalette.Roles =
        if (forcedNight == null) roles else WidgetPalette.forcedRoles(colorMode, forcedNight)

    /** One switch slot ([sw] Switch + [ringId] outline + [offId] dimmed "group off" image; QA N28):
     *  [locked] = the alarm's group is off: no live switch (never shown ON, tap does nothing, like the app's disabled
     *  card switch), the dimmed off image with [desc] instead, tinted with the mode's sw_off_outline (the drawable holds
     *  the 38 % alpha). Every visibility is set every time (list items and reapply reuse views).
     *  1.1 (spec b.5): the 1.1 switch look by RESOURCE swap, Switch.setTrackResource / setThumbResource (API 31 remotable,
     *  = androidx RemoteViewsCompat.setSwitchTrackResource / setSwitchThumbResource), set on every bind.
     *  1.1.1 (per-row switch ids): [swRv] = the RemoteViews that holds the Switch [sw]: an alarm row's / group row's own
     *  widget_sw (its root id per row, WidgetSwitchIds), or [rv] itself where the Switch is in [rv]'s layout (Next). Every
     *  switch action goes on [swRv]; the outline and the locked picture stay on [rv]. */
    fun switchSlot(rv: RemoteViews, sw: Int, ringId: Int, offId: Int, checked: Boolean, locked: Boolean, desc: String,
                   swRv: RemoteViews = rv) {
        if (locked) {
            swRv.setViewVisibility(sw, View.GONE)
            rv.setViewVisibility(ringId, View.GONE)
            apply(rv, offId, "setColorFilter", roles.swOffOutline)
            rv.setViewVisibility(offId, View.VISIBLE)
            rv.setContentDescription(offId, desc)
            return
        }
        rv.setViewVisibility(offId, View.GONE)
        swRv.setInt(sw, "setTrackResource", swRoles.track)
        swRv.setInt(sw, "setThumbResource", swRoles.thumb)
        swRv.setViewVisibility(sw, View.VISIBLE)
        // 1.1 QE11 Q1 (emulator, first render after the 1.0 -> 1.1 upgrade: an ON switch drawn with the hollow "off" track
        // and the grey thumb at the on end): Switch.setTrackDrawable / setThumbDrawable do not give the new selector the
        // view's current state, and on a REAPPLY to a reused view whose checked state is unchanged setChecked is a no-op,
        // so nothing refreshes it. Flip and restore the checked state AFTER the swap: each change runs
        // refreshDrawableState, on a fresh inflate and on a reapply alike. RemoteViews' checked action detaches the
        // checked-change response while it sets the state (the 1.0 toggle-in-app path relies on the same), and the thumb
        // animator restarts from where it is, so nothing is sent and nothing moves.
        swRv.setCompoundButtonChecked(sw, !checked)
        swRv.setCompoundButtonChecked(sw, checked)
        swRv.setContentDescription(sw, desc)
        // W4 (R4-S2): drawable, tint and alpha set every time (a reapply can change the style on a reused view); a
        // colour filter of 0 (transparent, SRC_ATOP) leaves the 2-tone pair's own black and white as drawn.
        when (ringStyle) {
            RingStyle.NONE -> rv.setViewVisibility(ringId, View.GONE)
            RingStyle.PAIR -> {
                rv.setImageViewResource(ringId, R.drawable.w_sw_ring)
                rv.setInt(ringId, "setColorFilter", 0)
                rv.setInt(ringId, "setImageAlpha", 255)
                rv.setViewVisibility(ringId, View.VISIBLE)
            }
            RingStyle.SOLID -> {
                rv.setImageViewResource(ringId, R.drawable.w_sw_ring_solid)
                if (forcedNight == null) {
                    rv.setColorInt(ringId, "setColorFilter", ringDay, ringNight)
                    // Host-resolved per night state like every colour here: setColorInt calls the one-int method
                    // ImageView.setImageAlpha (remotable; Ink.background uses it through setInt) with the day or the
                    // night value, so the stroke is drawn only in the state that needs it.
                    rv.setColorInt(ringId, "setImageAlpha", if (ringNeedDay) 255 else 0, if (ringNeedNight) 255 else 0)
                    rv.setViewVisibility(ringId, View.VISIBLE)
                } else {
                    val need = if (forcedNight) ringNeedNight else ringNeedDay
                    val c = if (forcedNight) ringNight else ringDay
                    rv.setColorInt(ringId, "setColorFilter", c, c)
                    rv.setInt(ringId, "setImageAlpha", 255)
                    rv.setViewVisibility(ringId, if (need) View.VISIBLE else View.GONE)
                }
            }
        }
    }

    /** The colour resource (R.color.w_<mode>_<role>) of [role] in this widget's mode. */
    fun colorRes(role: Role): Int = when (role) {
        Role.TEXT -> roles.text; Role.TEXT2 -> roles.text2; Role.ACCENT -> roles.accent
        Role.CONTAINER -> roles.container; Role.ON_CONTAINER -> roles.onContainer; Role.CONTAINER2 -> roles.container2
        Role.DISC -> roles.disc; Role.ON_DISC -> roles.onDisc; Role.TONAL -> roles.tonal; Role.ON_TONAL -> roles.onTonal
        Role.PILL_DISC -> roles.pillDisc; Role.PILL_ICON -> roles.pillIcon
        Role.WARN -> roles.warn; Role.WARN_BG -> roles.warnBg
        Role.CARD -> roles.bg; Role.DIVIDER -> roles.divider
    }

    /** [role]'s theme colour as ARGB in the day ([night] false) or night state (fit maths, bitmaps, tests). Not the
     *  see-through ink: [seeInk] gives that. */
    fun color(role: Role, night: Boolean): Int = (if (night) nightCtx else dayCtx).getColor(colorRes(role))

    /** The see-through ink (black or white ARGB) in the day / night state; meaningful only when [see]. */
    fun seeInk(night: Boolean): Int = if (night) seeNight else seeDay

    /** True when [role] is drawn straight on the see-through surface, so above T_SEE it becomes the black / white ink:
     *  TEXT / TEXT2 / ACCENT always; ON_CONTAINER / CONTAINER2 when the container IS the surface. Everything else sits on
     *  an opaque disc / chip / badge (spec c.4) and keeps its theme colour. */
    fun seeThrough(role: Role): Boolean = see && when (role) {
        Role.TEXT, Role.TEXT2, Role.ACCENT -> true
        Role.ON_CONTAINER, Role.CONTAINER2 -> surface == Surface.CONTAINER
        else -> false
    }

    private fun apply(rv: RemoteViews, id: Int, method: String, colorRes: Int) {
        if (forcedNight == null) rv.setColor(id, method, colorRes)
        else { val c = (if (forcedNight) nightCtx else dayCtx).getColor(colorRes); rv.setColorInt(id, method, c, c) }
    }

    private fun applySee(rv: RemoteViews, id: Int, method: String) {
        if (forcedNight == null) rv.setColorInt(id, method, seeDay, seeNight)
        else { val c = if (forcedNight) seeNight else seeDay; rv.setColorInt(id, method, c, c) }
    }

    /** A ColorStateList method (setBackgroundTintList / setImageTintList), resources or forced / see-through ints. */
    private fun applyList(rv: RemoteViews, id: Int, method: String, role: Role) {
        when {
            seeThrough(role) -> if (forcedNight == null)
                rv.setColorStateList(id, method, ColorStateList.valueOf(seeDay), ColorStateList.valueOf(seeNight))
                else rv.setColorStateList(id, method, ColorStateList.valueOf(if (forcedNight) seeNight else seeDay))
            forcedNight == null -> rv.setColorStateList(id, method, colorRes(role))
            else -> rv.setColorStateList(id, method, ColorStateList.valueOf(color(role, forcedNight)))
        }
    }

    /** Text color of a TextView / TextClock. */
    fun text(rv: RemoteViews, id: Int, role: Role = Role.TEXT) {
        if (seeThrough(role)) applySee(rv, id, "setTextColor") else apply(rv, id, "setTextColor", colorRes(role))
    }

    /** Tint of a white icon ImageView ("+", dot, a disc glyph): ImageView.setColorFilter (SRC_ATOP). */
    fun icon(rv: RemoteViews, id: Int, role: Role = Role.TEXT) {
        if (seeThrough(role)) applySee(rv, id, "setColorFilter") else apply(rv, id, "setColorFilter", colorRes(role))
    }

    /** A shape ImageView used as a fill (disc, chip, pill disc): always the opaque theme colour of [role], also in
     *  see-through mode (spec c.4). Alpha untouched. */
    fun fill(rv: RemoteViews, id: Int, role: Role) = apply(rv, id, "setColorFilter", colorRes(role))

    /** ImageView.setImageTintList by role (see-through roles become the black / white ink). */
    fun imageTint(rv: RemoteViews, id: Int, role: Role) = applyList(rv, id, "setImageTintList", role)

    /** View.setBackgroundTintList by role: the view's own background drawable (a white shape) takes the colour
     *  (default tint mode SRC_IN). See-through roles become the black / white ink. */
    fun backgroundTint(rv: RemoteViews, id: Int, role: Role) = applyList(rv, id, "setBackgroundTintList", role)

    /** Card background ImageView: the surface colour (card, or container for Surface.CONTAINER) + alpha from the
     *  transparency. */
    fun background(rv: RemoteViews, id: Int = R.id.w_bg) {
        apply(rv, id, "setColorFilter", if (surface == Surface.CONTAINER) roles.container else roles.bg)
        rv.setInt(id, "setImageAlpha", Math.round(255 * (100 - transparency) / 100f))
    }

    /** The Alarm-check "!" badge (R2-M1): always opaque, a warn disc with a warn_bg mark (1.1: the new warn roles, the
     *  tokens.json pair warn_bg / warn). */
    fun badge(rv: RemoteViews) {
        apply(rv, R.id.w_badge_bg, "setColorFilter", roles.warn)
        apply(rv, R.id.w_badge_mark, "setColorFilter", roles.warnBg)
    }

    /** 1 dp hairline (group headers, R2-S11 b): the mode's divider; on see-through text a faint white/black line. */
    fun divider(rv: RemoteViews, id: Int) {
        if (!see) { apply(rv, id, "setBackgroundColor", roles.divider); return }
        val day = ctx.getColor(if (seeDay == WidgetPalette.WHITE) R.color.w_see_divider_on_dark else R.color.w_see_divider_on_light)
        val night = ctx.getColor(if (seeNight == WidgetPalette.WHITE) R.color.w_see_divider_on_dark else R.color.w_see_divider_on_light)
        if (forcedNight == null) rv.setColorInt(id, "setBackgroundColor", day, night)
        else { val c = if (forcedNight) night else day; rv.setColorInt(id, "setBackgroundColor", c, c) }
    }
}
