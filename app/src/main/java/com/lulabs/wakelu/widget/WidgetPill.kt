package com.lulabs.wakelu.widget

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.util.Fmt
import java.time.ZoneId

/*
 * Wakelu 1.1 lane P: "Next alarm (compact)" / 「下一個鬧鐘（精簡）」, the 2x1 pill. The user (Nov 11): "I want a 2 x 1
 * widget showing the very next alarm time there just like Samsung's" — Wakelu's own pill, not Samsung's assets.
 * Spec: WIDGET_DESIGN_1.1.md §e.1 (geometry, fit order, states), §f (names), §g (previews) + the coordinator
 * amendments C1 (bold tabular digits, BOLD_NUM; label line from 14 sp), C2 (Wallpaper colors night), C3 (WidgetKind.
 * NEXT_COMPACT appended), C4 (resize both ways, the 80 dp cap centred).
 *
 * What it shows is the Next alarm widget's own answer, never a fork of it: the ring that will really go off
 * (WidgetData.nextPlan: a skipped ring before it is only a cue), its cue forms (WidgetNext.skipNoteForms / ringCueForms,
 * WidgetText.stateForms through WidgetCues.nextCues), the day-named forms (WidgetText.dayNamedForms), the TalkBack
 * sentence (WidgetNext.nextDesc) and the time (WidgetText.hm: the locale's marker order and the 24-hour setting).
 * WidgetPillRules (pure; tools/v10_pill_test.sh) turns that into a plan for the reported cell, measured here with
 * WidgetFit's real fonts at the current font scale; every text is drawn whole at its measured size (DIP) or not at all.
 *
 * Colours: lane T's roles through Ink (spec c.1-c.4; colors_widget_11.xml w_<mode>_container / on_container /
 * container2 / pill_disc / pill_icon for the widget's colorMode), with the host's Ink built on Surface.CONTAINER
 * (WidgetHost.surface): the pill's own fill IS its see-through surface. Real widgets send colour RESOURCES (the launcher
 * resolves them, so dark mode and the wallpaper palette follow live); the gallery's forced day / night resolves them in
 * Ink. See-through (transparency > 10, c.4): the fill's alpha follows the transparency (Ink.background), the texts on it
 * (ON_CONTAINER / CONTAINER2) become Ink's black / white see-through ink, picked against the container (white + the _sh
 * shadow layout where needed); the disc (PILL_DISC) and its glyph (PILL_ICON) stay opaque.
 * Every visibility, size and colour is set on every build: the launcher re-applies a RemoteViews onto the views it
 * already shows (1.0 FXW OBS-2), so a state never inherits another state's hidden or shown views.
 */
internal object WidgetPill {
    /** A held ring (switched off from a widget today, WidgetData.isHeld) keeps its place with the disc at 60 %. */
    private const val HELD_DISC_ALPHA = 153

    /** [ink] = the host's Ink on Surface.CONTAINER (WidgetHost.surface(NEXT_COMPACT)). */
    fun build(ctx: Context, d: WidgetData, ink: Ink, w: Int, h: Int): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_pill, R.layout.widget_pill_sh))
        ink.background(rv, R.id.w11p_bg)                      // container + alpha from the transparency (c.4)
        ink.fill(rv, R.id.w11p_disc, Ink.Role.PILL_DISC)      // opaque in every mode (c.4)
        ink.icon(rv, R.id.w11p_icon, Ink.Role.PILL_ICON)
        val plan = d.nextPlan
        val v = plan.view
        if (v == null || !d.ok) return empty(ctx, d, ink, rv, plan, w, h)
        val at = plan.at
        val on = plan.kind == WidgetCues.NextKind.RING
        // the time of the instant shown (a snooze shows its snooze time; DisplayRules.shownAt, as WidgetNext)
        val shown = if (at > 0L) DisplayRules.shownAt(v.alarm, at, ZoneId.systemDefault())
            else DisplayRules.Shown(null, v.alarm.hour, v.alarm.minute)
        val noteForms = if (on) WidgetNext.skipNoteForms(ctx, d, plan, shown) else emptyList()
        val ringForms = if (on && noteForms.isEmpty()) WidgetNext.ringCueForms(ctx, v, at) else emptyList()
        val stateForms = if (on && noteForms.isEmpty() && ringForms.isEmpty()) WidgetText.stateForms(ctx, d, v) else emptyList()
        val cues = if (on) WidgetCues.nextCues(noteForms, ringForms, stateForms, WidgetRules.soleCue(v, true, d.groupOff(v)))
            else listOf(ctx.getString(R.string.w_off))   // held: never shown without its "Off" (fallback = false)
        val named = if (on && cues.isNotEmpty()) WidgetText.dayNamedForms(ctx, d, v, at) else emptyList()
        // the weekday is required when the ring is more than 24 h away ("Thu" / 「週四」, "Nov 20" a week+ out)
        val far = at > 0L && WidgetPillRules.needsDay(at - d.now)
        val day = if (far) WidgetText.dayShortOf(ctx, at, d.today) else null
        val relDay = if (!far && at > 0L) WidgetText.dayOf(ctx, at, d.today) else null
        val hm = WidgetText.hm(ctx, shown)
        val label = WidgetText.label(ctx, v).ifEmpty { ctx.getString(R.string.ring_default_label) }
        val countdown = if (on && at > d.now) listOf(WidgetFit.until(ctx, at - d.now, WidgetFit.Len.SHORT),
            WidgetFit.untilCoarse(ctx, at - d.now)).distinct() else emptyList()
        val input = WidgetPillRules.Input(hm.digits, hm.marker, hm.before, day, label, cues, named.toSet(), relDay,
            fallback = on, countdown = countdown, sep = ctx.getString(R.string.w_sep))
        val p = WidgetPillRules.plan(w, h, input, measure(ctx, input))
        geometry(rv, p.geo, p.disc)
        val snooze = v.next?.let { it.at == at && it.kind == RingKind.SNOOZE } == true
        rv.setImageViewResource(R.id.w11p_icon, if (snooze) R.drawable.ic_w11_snooze else R.drawable.ic_w11_alarm)
        rv.setInt(R.id.w11p_disc, "setImageAlpha", if (on) 255 else HELD_DISC_ALPHA)
        // line 1: the label line (label / cue / required day), whole or absent
        val line = p.line
        rv.setViewVisibility(R.id.w11p_line, if (line != null) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.w11p_line, line ?: "")
        if (line != null) WidgetFit.size(ctx, rv, R.id.w11p_line, p.lineSp)
        ink.text(rv, R.id.w11p_line, Ink.Role.CONTAINER2)
        // line 2: [day] [zh marker] digits [en marker] [countdown]
        rv.setViewVisibility(R.id.w11p_row, View.VISIBLE)
        rv.setViewVisibility(R.id.w11p_sub, View.GONE)
        val dayIn = p.dayInTime && day != null
        rv.setViewVisibility(R.id.w11p_day, if (dayIn) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.w11p_day, if (dayIn) day else "")
        if (dayIn) WidgetFit.size(ctx, rv, R.id.w11p_day, p.markSp)
        ink.text(rv, R.id.w11p_day, Ink.Role.CONTAINER2)
        rv.setTextViewText(R.id.w11p_time, hm.digits)
        WidgetFit.size(ctx, rv, R.id.w11p_time, p.timeSp)
        ink.text(rv, R.id.w11p_time, if (on) Ink.Role.ON_CONTAINER else Ink.Role.CONTAINER2)   // a held time in container2
        val m = if (p.mark) hm.marker else null
        val (mOn, mOff) = if (hm.before) R.id.w11p_pre to R.id.w11p_post else R.id.w11p_post to R.id.w11p_pre
        rv.setViewVisibility(mOff, View.GONE)
        rv.setViewVisibility(mOn, if (m != null) View.VISIBLE else View.GONE)
        rv.setTextViewText(mOn, m ?: "")
        if (m != null) WidgetFit.size(ctx, rv, mOn, p.markSp)
        ink.text(rv, mOn, Ink.Role.CONTAINER2)
        val count = p.count
        rv.setViewVisibility(R.id.w11p_count, if (count != null) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.w11p_count, count ?: "")
        if (count != null) WidgetFit.size(ctx, rv, R.id.w11p_count, WidgetPillRules.COUNT_SP)
        ink.text(rv, R.id.w11p_count, Ink.Role.CONTAINER2)
        // the whole pill opens that alarm; TalkBack reads one sentence (time, day, label, cue) whatever was dropped.
        // 1.1 code review CR-N1: the click + sentence sit on the cell's root (@android:id/background), so the strips
        // above / below the 80 dp-capped pill (One UI 2x1 ~98 dp) open it too; the pill itself is not clickable.
        rv.setOnClickPendingIntent(android.R.id.background, WidgetIntents.edit(ctx, v.alarm.id))
        rv.setContentDescription(android.R.id.background,
            WidgetNext.nextDesc(ctx, d, v, shown, at, if (on) cues.firstOrNull() else WidgetText.state(ctx, d, v)))
        return rv
    }

    /** No ring to show: "No alarms on" + "Tap to add" (a new alarm), "Group off" + "Tap to open" (every switched-on
     *  alarm sits in a group that is off), "No alarms" + "Tap to add" (none at all), a pending skip with nothing after it
     *  "Skipped · today 10:00 PM" + "Tap to open" (it won't ring: no big time), or "Open Wakelu" (data not ready). */
    private fun empty(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, plan: WidgetCues.NextPlan, w: Int, h: Int): RemoteViews {
        val skipAt = plan.skipAt
        val skipOnly = d.ok && plan.kind == WidgetCues.NextKind.SKIP_ONLY && skipAt != null
        val groupOff = d.ok && !skipOnly && d.active.isEmpty() && d.views.any { d.groupOff(it) }
        val head = when {
            !d.ok -> WidgetText.openApp(ctx)
            skipOnly && skipAt != null -> ctx.getString(R.string.w_skipped_head, Fmt.whenShort(ctx, skipAt, mid = true))
            d.views.isEmpty() -> ctx.getString(R.string.w_empty_none)
            groupOff -> ctx.getString(R.string.w_grp_off)
            else -> ctx.getString(R.string.w_empty)
        }
        val add = d.ok && !skipOnly && !groupOff
        val sub = if (!d.ok) null else ctx.getString(if (add) R.string.p11_tap_add else R.string.p11_tap_open)
        val m = measure(ctx, null)
        val e = WidgetPillRules.emptyPlan(w, h, head, sub, m)
        geometry(rv, e.geo, e.disc)
        rv.setImageViewResource(R.id.w11p_icon, if (d.ok) R.drawable.ic_w11_alarm_off else R.drawable.ic_w11_alarm)
        rv.setInt(R.id.w11p_disc, "setImageAlpha", 255)
        val shownHead = e.head
        rv.setViewVisibility(R.id.w11p_line, if (shownHead != null) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.w11p_line, shownHead ?: "")
        if (shownHead != null) WidgetFit.size(ctx, rv, R.id.w11p_line, e.headSp)
        ink.text(rv, R.id.w11p_line, Ink.Role.ON_CONTAINER)
        rv.setViewVisibility(R.id.w11p_row, View.GONE)
        for (id in intArrayOf(R.id.w11p_day, R.id.w11p_pre, R.id.w11p_post, R.id.w11p_count)) rv.setViewVisibility(id, View.GONE)
        rv.setTextViewText(R.id.w11p_time, "")
        val showSub = e.sub && sub != null
        rv.setViewVisibility(R.id.w11p_sub, if (showSub) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.w11p_sub, if (showSub) sub else "")
        if (showSub) WidgetFit.size(ctx, rv, R.id.w11p_sub, e.subSp)
        ink.text(rv, R.id.w11p_sub, Ink.Role.CONTAINER2)
        rv.setOnClickPendingIntent(android.R.id.background, if (add) WidgetIntents.add(ctx) else WidgetIntents.openApp(ctx))   // CR-N1
        rv.setContentDescription(android.R.id.background, if (sub != null) ctx.getString(R.string.p11_empty_desc, head, sub) else head)
        return rv
    }

    /** The pill's height (centred: the root is the whole cell), its outline radius P / 2, the disc (concentric with
     *  the left end cap) and its glyph, and the text column's margins — all in dp from WidgetPillRules. */
    private fun geometry(rv: RemoteViews, g: WidgetPillRules.Geo, disc: Int) {
        rv.setViewLayoutHeight(R.id.w11p_pill, g.p.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewOutlinePreferredRadius(R.id.w11p_pill, g.radius, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewVisibility(R.id.w11p_discbox, if (disc > 0) View.VISIBLE else View.GONE)
        if (disc > 0) {
            rv.setViewLayoutWidth(R.id.w11p_discbox, disc.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.w11p_discbox, disc.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.w11p_discbox, RemoteViews.MARGIN_START, g.inset(disc), TypedValue.COMPLEX_UNIT_DIP)
            val icon = WidgetPillRules.iconDp(disc).toFloat()
            rv.setViewLayoutWidth(R.id.w11p_icon, icon, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.w11p_icon, icon, TypedValue.COMPLEX_UNIT_DIP)
        }
        rv.setViewLayoutMargin(R.id.w11p_col, RemoteViews.MARGIN_START, g.start(disc), TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(R.id.w11p_col, RemoteViews.MARGIN_END, g.end.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
    }

    /** WidgetPillRules' measures in WidgetFit's real fonts at this process's font scale (dp): the label line, marker
     *  and day word in sans-serif-medium, the countdown / empty sub line in sans-serif, the digits in BOLD_NUM (C1);
     *  the time row's height as the baseline-aligned row measures it (digits + marker, plus the day word when there is
     *  one: a CJK day at the marker size can be the taller line at tiny digits — counted even when it sits in line 1,
     *  the careful side). */
    private fun measure(ctx: Context, i: WidgetPillRules.Input?): WidgetPillRules.Measure = WidgetPillRules.Measure(
        text = { t, sp -> WidgetFit.width(ctx, t, sp, WidgetFit.MEDIUM) },
        body = { t, sp -> WidgetFit.width(ctx, t, sp, WidgetFit.REGULAR) },
        digits = { t, sp -> WidgetFit.width(ctx, t, sp, WidgetFit.BOLD_NUM) },
        lineH = { t, sp -> WidgetFit.line(ctx, sp, WidgetFit.MEDIUM, t) },
        timeH = { sp, ms ->
            val parts = ArrayList<Triple<CharSequence, Float, WidgetFit.Face>>()
            parts.add(Triple(i?.digits ?: "8:88", sp, WidgetFit.BOLD_NUM))
            val marker = i?.marker
            if (ms > 0f && marker != null) parts.add(Triple(marker, ms, WidgetFit.MEDIUM))
            i?.day?.let { parts.add(Triple(it, WidgetPillRules.markSp(sp), WidgetFit.MEDIUM)) }
            WidgetFit.rowH(ctx, parts)
        })
}
