package com.lulabs.wakelu.widget

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.ZoneId

/*
 * Lane D / W2. Next alarm widget: follows whichever alarm rings next (F7: a skipped ring before it is a note with
 * Undo, never the big time; or an alarm switched off from a widget today whose ring would still have come first, shown
 * dimmed with its switch off, so the widget's own switch never makes it jump to another alarm: R2-M2).
 * Size -> layout: w < 100 -> 1x1 (widget_next_1); h below the 2x2 budget (fourMinH: about 122dp at font scale 1.0,
 * 127dp at 1.3) -> 2x1 (widget_next_2); else 2x2 (widget_next_4). So a wide-but-short cell (e.g. a ~115dp-tall 2x1 on
 * a big phone) gets the 2x1 layout instead of a clipped 2x2 (W2 budget table).
 * The big time is digits only; AM/PM is its own view (before the digits in zh, after in en; QA B11). Every height and
 * the time size are budgeted from the reported size with WidgetFit (R2-M3; QA N12), so nothing clips.
 * 0.2.0 fix lane F7 (UX review R6 M2 / U2): the big time, day line and countdown are ALWAYS the ring that will really
 * go off (WidgetData.nextPlan; SPEC_0.2 "the widget header never names a skipped ring as next"). A skipped ring that
 * would have come first is only a note: 1x1 none (no room); 2x1 sub line "Tomorrow · Skips 10:00 PM · in 3 h" ->
 * ... -> "in 3 h" (F15: day first, M1; the list's words "Skips", N5); 2x2 label line "Skips 10:00 PM" (+ the label when
 * it is the same alarm) with the Undo it already
 * had from 150dp (WidgetAlarms.skipAction on WidgetData.head). A skipped ring of the SAME clock time (a repeating
 * alarm's skipped day) is named by its day: "Skipping tomorrow" / 「略過明天」. TalkBack says both. R6 N1: a snooze /
 * wake-up check ring says "Snoozed" / "Wake-up check" once (the big time is already that ring).
 * 0.2.0 fix lane F11 (QA HyperOS vc13 NIT-1 / NIT-2): the cue — that skip note, the snooze / wake-up check cue, or the
 * alarm's own sole-cue state (a day-off skip "Skips today · day off" / 「略過今天 · 休假日」, a pause) — comes FIRST and
 * whole, in one of its own forms (WidgetCues.cueLine / whenLine / fourText); the label follows only when it fits (vc13
 * drew "QA13-A·略過今天 …"). With no room for the 2x2's label line the when-line carries the cue, and the 2x1 shows a
 * day-off skip like a skip note. TalkBack is ONE rule at every size: "Next alarm: <day> <time>, <label>. <cue>. Edit"
 * (WidgetCues.nextDesc; vc13 said "21:30 鬧鐘，QA13-A。編輯" for the day-off case).
 */
internal object WidgetNext {
    private const val TITLE_MIN_H = 165   // R2-M3: the "Next alarm" title line only from 165dp tall
    private const val SKIP_MIN_H = 150    // R2-M3: Skip / Undo only from 150dp tall
    private const val TIME_ROW = 48
    private const val ACTIONS = 40
    private const val PAD4_V = 16         // widget_next_4: 10 + 6
    private const val PAD4_H = 16         // 14 + 2

    fun build(ctx: Context, d: WidgetData, cardInk: Ink, w: Int, h: Int): RemoteViews {
        val size = when { w < 100 -> 1; h < fourMinH(ctx) -> 2; else -> 4 }
        // 1.1 CR-M1 (spec c.4 item 3): the 1x1's text sits on its container circle (the card is clear there), so its
        // see-through ink and *_sh layout are picked against the container, like the pill's; 2x1 / 2x2 stay on the card.
        val ink = if (size == 1) cardInk.on(Ink.Surface.CONTAINER) else cardInk
        val layout = when (size) {
            1 -> ink.layout(R.layout.widget_next_1, R.layout.widget_next_1_sh)
            2 -> ink.layout(R.layout.widget_next_2, R.layout.widget_next_2_sh)
            else -> ink.layout(R.layout.widget_next_4, R.layout.widget_next_4_sh)
        }
        val rv = RemoteViews(ctx.packageName, layout)
        ink.background(rv)
        // F7 (R6 M2 / U2): the real next ring (RING), a held one before it (HELD, dimmed: R2-M2), or nothing (NONE /
        // SKIP_ONLY: the empty state) — never a skipped ring as the big time.
        val plan = d.nextPlan
        val v = plan.view
        if (size == 4) WidgetRows.badge(ctx, ink, rv, d.attention)
        if (v == null || !d.ok) return empty(ctx, d, ink, rv, size, plan, w, h)
        val at = plan.at
        val id = v.alarm.id
        val on = plan.kind == WidgetCues.NextKind.RING
        val role = if (on) Ink.Role.TEXT else Ink.Role.TEXT2
        rv.setOnClickPendingIntent(R.id.w_n_main, WidgetIntents.edit(ctx, id))
        // 0.2.0 F5 (emulator QA BUG E6): the big time is the time of `at`, the very instant the day line and countdown
        // name (the next ring or the held ring): a snoozed alarm shows its snooze time, an Every-N-hours alarm its next
        // feed ("1:00 AM · Tomorrow"), a plain ring its set time (DisplayRules.shownAt).
        val shown = if (at > 0L) DisplayRules.shownAt(v.alarm, at, ZoneId.systemDefault())
            else DisplayRules.Shown(null, v.alarm.hour, v.alarm.minute)
        // F11: the cue forms, full first (WidgetCues.nextCues): a skip note, else a snooze / wake-up check cue, else the
        // alarm's own sole-cue state (day-off skip, pause); [dayless] = a snooze / wake-up check (it rings today).
        val noteForms = if (on) skipNoteForms(ctx, d, plan, shown) else emptyList()
        val ringForms = if (on && noteForms.isEmpty()) ringCueForms(ctx, v, at) else emptyList()
        val stateForms = if (on && noteForms.isEmpty() && ringForms.isEmpty()) WidgetText.stateForms(ctx, d, v) else emptyList()
        val cues = WidgetCues.nextCues(noteForms, ringForms, stateForms, on && WidgetRules.soleCue(v, true, d.groupOff(v)))
        val dayless = noteForms.isEmpty() && ringForms.isNotEmpty()
        // F18 (HyperOS NIT-1): the cue forms that name the ring's day themselves (a pause ending on it): no day before them
        val named = if (cues.isNotEmpty()) WidgetText.dayNamedForms(ctx, d, v, at) else emptyList()
        // F11 (NIT-2): one TalkBack rule for every size; a held ring (switched off from a widget) says "Off"
        rv.setContentDescription(R.id.w_n_main,
            nextDesc(ctx, d, v, shown, at, if (on) cues.firstOrNull() else WidgetText.state(ctx, d, v)))
        val hm = WidgetText.hm(ctx, shown)
        ink.text(rv, R.id.w_n_sub, Ink.Role.TEXT2)
        when (size) {
            1 -> one(ctx, d, ink, rv, v, hm, at, on, w, h)   // R6 U2: the real ring only (no room for a note)
            2 -> {
                rv.setViewVisibility(R.id.w_emptybox, View.GONE)
                rv.setViewVisibility(R.id.w_n_main, View.VISIBLE)
                var inner = w - 14f - 48f
                val subH = WidgetFit.line(ctx, 12f, WidgetFit.REGULAR, "Ag上")
                val maxH = h - 8f - subH - 1f
                // W3 (QA N24): digits and AM/PM sized together (marker = 12/28 of the digits, floor 10sp)
                // 1.1 QR11 S-QR1 (HyperOS gallery 2x1: the time's last digit 2 px from the switch): the time is fitted
                // TIME_GAP2 dp short of the switch slot, so a narrow cell keeps air between them (the sub line keeps inner)
                var ts = WidgetRows.fitTimeMed(ctx, hm.digits, hm.marker, 28f, 16f, MARK2, 3f, inner - TIME_GAP2, maxH)
                // A narrow 2x1 at a large font scale: when the time had to shrink below its 16sp floor to sit beside
                // the switch, and dropping the switch makes it bigger, the time wins (the switch stays in the editor
                // and the other widgets). W2 budget table: 124x58 at 1.3x -> 13sp with the switch, 17sp without.
                var noSwitch = false
                if (ts < 16f) {
                    val wide = WidgetRows.fitTimeMed(ctx, hm.digits, hm.marker, 28f, 16f, MARK2, 3f, w - 14f, maxH)
                    if (wide > ts) { noSwitch = true; inner = w - 14f; ts = wide }
                }
                WidgetRows.putTime(ctx, ink, rv, hm, R.id.w_n_pre, R.id.w_n_time, R.id.w_n_post, role, ts,
                    WidgetFit.markSp(ts, MARK2))
                val label = WidgetText.label(ctx, v)
                // 1.0 FXW FIND-3 / NIT-C: the sub line only where its ink stays inside the rounded card (bottomSafe)
                putSub(ctx, rv, bottomSafe(ctx, sub(ctx, d, at, on, inner, label, cues, dayless, named, shortDay(ctx, d, at)),
                    hm, ts, w, h))   // F11: a day-off skip too
                rv.setViewVisibility(R.id.w_n_swbox, if (noSwitch) View.GONE else View.VISIBLE)
                if (!noSwitch) switch(ctx, d, ink, rv, v, shown)
            }
            else -> four(ctx, d, ink, rv, v, hm, at, on, role, w, h, shown, plan, cues, dayless, noteForms.isNotEmpty(), named)
        }
        return rv
    }

    /** Smallest height (dp) the 2x2 layout fits at the current font scale: padding + time row + when-line + actions. */
    private fun fourMinH(ctx: Context): Int =
        Math.ceil((PAD4_V + TIME_ROW + ACTIONS + WidgetFit.line(ctx, 12f, WidgetFit.REGULAR, "Ag上")).toDouble()).toInt()

    /** W3 (QA N24): AM/PM : digits size ratios, the layouts' own pairs (2x1 12/28; 2x2 1.1 WA e.2: 16/40, was 14/40). */
    private const val MARK2 = 12f / 28f
    private const val MARK4 = 16f / 40f
    /** W3 (QA N24): the 2x2 time row keeps this much end room, so "AM" never runs to the card edge at 1.3x. */
    private const val TIME_END4 = 12f

    /** 1.0 FXW FIND-3 (QA-EMU-vc16, zh 2.0: 「3小時後」 cut by the card's bottom-left corner) + NIT-C (en 2.0: the "m"
     *  of "in 3h 29m" touched the bottom-right corner): the 2x1's sub line [f] at the largest size from its own down to
     *  10 sp at which every ink stays inside the rounded card (WidgetFx.subLineClear, measured here: the time row as
     *  drawn — WidgetFit.rowH, which can exceed the 2x1's budget once the time sits at its floor — 1 dp, the line,
     *  centred in [h]; the card radius WidgetFit.cornerRadius; the text starts START2 dp in). No such size: fits =
     *  false, so putSub hides the line (whole or absent) and the time row, centred alone, stays. */
    private fun bottomSafe(ctx: Context, f: WidgetFit.Fit, hm: WidgetText.Hm, ts: Float, w: Int, h: Int): WidgetFit.Fit {
        if (!f.fits || f.text.isEmpty()) return f
        val m = hm.marker ?: ""
        val ms = WidgetFit.markSp(ts, MARK2)
        // 1.1 WA: the faces the 2x1 draws (W.T.Tk.RowTime digits 400 tnum, W.T.Tk.RowMark AM/PM 500)
        val digits = Triple<CharSequence, Float, WidgetFit.Face>(hm.digits, ts, WidgetFit.REGULAR_NUM)
        val mark = Triple<CharSequence, Float, WidgetFit.Face>(m, ms, WidgetFit.MEDIUM)
        val row = if (hm.before) listOf(mark, digits) else listOf(digits, mark)   // putTime: pre or post mark
        val topH = WidgetFit.rowH(ctx, row)
        val topInk = WidgetFit.rowTopInk(ctx, row)
        val r = WidgetFit.cornerRadius(ctx)
        val t = f.text
        val g0 = WidgetFit.firstGlyph(t); val g1 = WidgetFit.lastGlyph(t)
        val sp = WidgetFx.largestSp(f.sp, 10f) { s ->
            WidgetFx.subLineClear(h.toFloat(), topH, SUB_GAP2, WidgetFit.line(ctx, s, WidgetFit.REGULAR, t), topInk,
                WidgetFit.inkGap(ctx, g0, s), WidgetFit.inkGap(ctx, t, s), WidgetFit.inkGap(ctx, g1, s), START2,
                START2 + WidgetFit.width(ctx, g0, s), w - START2 - WidgetFit.width(ctx, t, s), r, EDGE_MIN2)
        }
        return if (sp == null) WidgetFit.Fit(t, f.sp, false) else WidgetFit.Fit(t, sp, true)
    }

    /** FXW FIND-3: widget_next_2.xml — w_n_main paddingStart 10 dp (where the sub line starts), w_n_sub marginTop 1 dp. */
    private const val START2 = 10f
    private const val SUB_GAP2 = 1f
    /** 1.1 S-QR1: the least air (dp) between the 2x1's time (digits + AM/PM) and its 48 dp switch slot. */
    private const val TIME_GAP2 = 6f
    /** FXW FIND-3: the least gap (dp) between the sub line's ink and the card's flat bottom edge. */
    private const val EDGE_MIN2 = 0.5f

    /** 1.0 FXW NIT 2.7 (QA-HyperOS-vc15): the short day of a ring 7+ days out ("Nov 16" / 「11月16日」, Fmt.dateShort) for
     *  the when-line, tried when the long date label ("Mon, Nov 16" / 「11月16日 週一」) doesn't fit; null for a ring
     *  within the week (its day word is already short: "Mon", "Tomorrow"). */
    private fun shortDay(ctx: Context, d: WidgetData, at: Long): String? {
        if (at <= 0L) return null
        val ring = java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        if (ring.isBefore(d.today.plusDays(7))) return null
        return Fmt.dateShort(ctx, ring, d.today).takeIf { it != WidgetText.dayOf(ctx, at, d.today) }
    }

    /** F18 (QA-EMU-vc14 14a2-N1): the when-line whole or absent — [f] that can't be drawn whole even at its floor size
     *  (fits = false: no listed form, the coarse countdown included, fits) is hidden, never drawn "in 13h 1…". */
    private fun putSub(ctx: Context, rv: RemoteViews, f: WidgetFit.Fit) {
        rv.setViewVisibility(R.id.w_n_sub, if (f.fits) View.VISIBLE else View.GONE)
        if (!f.fits) return
        rv.setTextViewText(R.id.w_n_sub, f.text)
        WidgetFit.size(ctx, rv, R.id.w_n_sub, f.sp)   // F17: DIP, the measured size
    }

    /** "Today · in 2 h 40 m" / "Off · Today", the longest form that fits [wDp] at 12sp; when even the shortest ("in
     *  2h 40m") doesn't, it is drawn smaller (down to 10sp) rather than cut (W3, QA N27).
     *  F7 (R6 U2): with a skip note "Tomorrow · Skips 10:00 PM · in 3 h" -> "Skips 10:00 PM · in 3 h" -> … ->
     *  "Skips 10:00 PM" -> then the plain forms (F15: day first, M1; "Skips", N5) (the big time is the real ring, so
     *  dropping the note never makes it wrong). F7 (R6 N1): a snooze / wake-up check cue "Snoozed · in 8 min" ->
     *  "Snoozed · in 8m" -> "Snoozed" -> the plain countdown. F11: any cue ([cues], full form first; a day-off skip too)
     *  through WidgetCues.whenLine — each form with day + countdown, countdown, short countdown, day, alone (F15 M1: the
     *  day before the form); its shortest form drawn smaller (to 10sp) before the plain forms; [dayless] = no day forms
     *  (a snooze / wake-up check rings today). */
    private fun sub(ctx: Context, d: WidgetData, at: Long, on: Boolean, wDp: Float, label: String = "",
                    cues: List<String> = emptyList(), dayless: Boolean = false, named: List<String> = emptyList(),
                    shortDay: String? = null): WidgetFit.Fit {
        val day = WidgetText.dayOf(ctx, at, d.today)
        if (!on) {
            val c = listOf<CharSequence>(WidgetText.join(ctx, ctx.getString(R.string.w_off), day), ctx.getString(R.string.w_off))
            return WidgetFit.pickSp(ctx, c, 12f, 10f, WidgetFit.REGULAR, wDp)
        }
        // F18: [named] (no day before a pause that names it, HyperOS NIT-1) and the coarse countdown (14a2-N1)
        // 1.0 FXW NIT 2.7: [shortDay] = the short ring day for a ring 7+ days out (whenLineD)
        val p = WidgetCues.whenLineD(cues, if (dayless) null else day, WidgetFit.until(ctx, at - d.now, WidgetFit.Len.SHORT),
            WidgetFit.until(ctx, at - d.now, WidgetFit.Len.XSHORT), label, ctx.getString(R.string.w_sep), wDp, 12f, 10f, measure(ctx),
            named, WidgetFit.untilCoarse(ctx, at - d.now), if (dayless) null else shortDay)
        return WidgetFit.Fit(p.text, p.sp, p.fits)
    }

    /** F11: WidgetCues' measuring function — WidgetFit.width in the launcher's font (REGULAR, the when / label lines). */
    private fun measure(ctx: Context): (String, Float) -> Float = { t, sp -> WidgetFit.width(ctx, t, sp) }

    /** F7 (R6 M2 / U2) + F11: the note forms for a skipped ring before the real one ([WidgetData.nextPlan]'s skip), full
     *  first, or none. Named by its time in the list's own words "Skips 10:00 PM" / 「略過下午 10:00」 / 「略過 22:00」 (a
     *  skipped Every-N-hours feed; WidgetText.skipsRing — F15 (R6-delta N5): one tense with rows, lists and the editor
     *  header, no "Skipped 10:00 PM" / 「已略過 22:00」 form any more; x02f7_skipped_t is kept, unused), then its
     *  compact clock "Skips 10 PM" / 「略過下午10點」 (WidgetCues.compactClock; never a bare "Skipped", R6 M1) — or by its
     *  day when it is at the clock time the widget shows: "Skipping tomorrow" -> "Skipping Tue" -> "Skips Tue" /
     *  「略過明天」 -> 「略過週二」 (a repeating alarm's skipped day; the row's own wording) — WidgetCues.noteByDay. Times are
     *  the shown ones (DisplayRules.shownAt). */
    fun skipNoteForms(ctx: Context, d: WidgetData, plan: WidgetCues.NextPlan, shown: DisplayRules.Shown): List<String> {
        val sAt = plan.skipAt ?: return emptyList()
        val sv = plan.skip ?: return emptyList()
        val ss = DisplayRules.shownAt(sv.alarm, sAt, ZoneId.systemDefault())
        if (WidgetCues.noteByDay(ss.hour, ss.minute, shown.hour, shown.minute)) {
            val short = WidgetText.dayShortOf(ctx, sAt, d.today)
            return listOf(ctx.getString(R.string.w_skipping, WidgetText.dayOf(ctx, sAt, d.today, mid = true)),
                ctx.getString(R.string.w_skipping, short), ctx.getString(R.string.w_skipping_x, short)).distinct()
        }
        val t = X02Fmt.obj(ctx, Fmt.timeFull(ctx, ss.hour, ss.minute))
        val hm = WidgetText.hm(ctx, ss.hour, ss.minute)
        val m = hm.marker
        val hourText = if (m != null) ctx.getString(R.string.x02f7_hour_c, WidgetCues.hour12(ss.hour), m) else ""
        val zh = ctx.resources.configuration.locales[0].language == "zh"
        val compact = WidgetCues.compactClock(ss.minute, hm.digits, m, zh, hourText)
            ?.let { ctx.getString(R.string.x02a_skips_ring, X02Fmt.obj(ctx, it)) }
        return listOfNotNull(ctx.getString(R.string.x02a_skips_ring, t), compact).distinct()   // F15 N5
    }

    /** F7 (R6 N1) + F11: "Snoozed" / 「貪睡中」 (or "Wake-up check" -> "Still up?" / 「起床確認」) when the ring shown at [at]
     *  is a snooze (a wake-up check re-ring); the big time already says when, so no time is repeated. Else none. */
    fun ringCueForms(ctx: Context, v: AlarmView, at: Long): List<String> {
        val n = v.next ?: return emptyList()
        if (n.at != at) return emptyList()
        return when (n.kind) {
            RingKind.SNOOZE -> listOf(ctx.getString(R.string.w_snoozed_x))
            RingKind.WAKE_CHECK -> listOf(ctx.getString(R.string.x02a_ch_wake), ctx.getString(R.string.x02_su_title)).distinct()
            else -> emptyList()
        }
    }

    /** F11 (QA HyperOS vc13 NIT-2): the ONE TalkBack rule, every size and case (WidgetCues.nextDesc): "Next alarm: tomorrow
     *  9:30 PM, QA13-A. Skips today · day off. Edit" / 「下一個鬧鐘：明天 21:30，QA13-A。略過今天 · 休假日。編輯」;
     *  "Next alarm: Thu 9:00 AM, Feed. Skipped 6:00 AM. Edit"; "… Snoozed. Edit"; a held ring "… Off. Edit". The time
     *  and day are the ones the widget shows ([shown], [at]); [cue] = the full first form, null = none. */
    fun nextDesc(ctx: Context, d: WidgetData, v: AlarmView, shown: DisplayRules.Shown, at: Long, cue: String?): String =
        WidgetCues.nextDesc(ctx.getString(R.string.x02f11_next_desc), ctx.getString(R.string.x02f11_next_desc_l),
            ctx.getString(R.string.x02f11_next_desc_c), ctx.getString(R.string.x02f11_next_desc_lc),
            X02Fmt.obj(ctx, WidgetText.timeFull(ctx, shown)), if (at > 0L) WidgetText.dayOf(ctx, at, d.today, mid = true) else "",
            WidgetText.label(ctx, v), cue)

    /** 1x1 (QA N12): AM/PM line, time, "● Today"; the day line goes first when the height is short.
     *  1.1 WA (WIDGET_DESIGN_1.1 e.2 + amendment C1): inside the container circle (disc1): the marker (11 sp medium,
     *  container2), the BOLD digits (20 sp, floor 15, on_container; measured BOLD_NUM, the face they are drawn in) and,
     *  below, the weekday (11 sp medium, container2) for a ring more than 24 h away, "Off" for a held ring, else the 16 dp
     *  alarm glyph. Font 2.0: the glyph drops first, then the digits shrink to 15 (the marker with them, floor 10); the
     *  weekday stays unless even 15 sp digits can't fit beside it (then 1.0's rule: the line is dropped whole). */
    private fun one(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, v: AlarmView, hm: WidgetText.Hm, at: Long,
                    on: Boolean, w: Int, h: Int) {
        rv.setViewVisibility(R.id.w_n_add, View.GONE)
        // 1.0 FXW OBS-2 (QA-EMU-vc14: a blank 1x1 circle): the host REAPPLIES a RemoteViews of the same layout onto the
        // views it already shows, so the empty state's w_n_main GONE (empty(), size 1) stayed in force when an alarm
        // came back — both w_n_main and w_n_add hidden. Every visibility the empty state flips is set here explicitly.
        rv.setViewVisibility(R.id.w_n_main, View.VISIBLE)
        rv.setTextViewText(R.id.w_n_none, "")   // 1.1 WA: always VISIBLE (OBS-2 set), empty while an alarm shows
        val dia = disc1(ink, rv, w, h)
        // 1.1 CR-M1: build() hands the 1x1 an Ink on Ink.Surface.CONTAINER, so above T_SEE (the circle faded with the
        // transparency) ON_CONTAINER / CONTAINER2 become the black / white ink picked against the CONTAINER colour (1.1
        // RC review: the card-picked ink fell to 3.69:1 on the circle); else the container pair (contrast_11:
        // on_container / container 13.27 day, 9.12 night; container2 / container 7.24 day and night, Wallpaper nominal)
        val r1 = Ink.Role.ON_CONTAINER
        val r2 = Ink.Role.CONTAINER2
        val inner = dia - 10f            // the digits' line: the circle's middle chord less 5 dp a side
        val edge = dia * 0.72f           // the marker / weekday lines sit off-centre, where the chord is ~0.72 x the diameter
        var avail = dia - 8f
        val m = hm.marker
        rv.setViewVisibility(R.id.w_n_ampm, if (m == null) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.w_n_ampm, m ?: "")
        ink.text(rv, R.id.w_n_ampm, r2)
        if (m != null) avail -= WidgetFit.line(ctx, ONE_MARK_SP, WidgetFit.MEDIUM, m)
        val far = !on || at - d.now > DAY_MS
        val day = if (!on) ctx.getString(R.string.w_off) else if (far) WidgetText.dayShortOf(ctx, at, d.today) else ""
        val dayH = if (far) WidgetFit.line(ctx, ONE_MARK_SP, WidgetFit.MEDIUM, day) else ONE_GLYPH
        val dayW = if (far) WidgetFit.width(ctx, day, ONE_MARK_SP, WidgetFit.MEDIUM) else ONE_GLYPH
        // the glyph while the digits keep ONE_GLYPH_SP (1.1 UX-S2: at the full 20 sp a 57 dp HyperOS circle dropped it, so
        // a lone 「11:45」 read as a clock); the weekday down to their 15 sp floor
        val needDigits = WidgetFit.line(ctx, if (far) ONE_MIN_SP else ONE_GLYPH_SP, WidgetFit.BOLD_NUM, hm.digits)
        val showDay = avail - dayH >= needDigits && dayW <= edge &&
            (far || WidgetFit.width(ctx, hm.digits, ONE_GLYPH_SP, WidgetFit.BOLD_NUM) <= inner)
        rv.setViewVisibility(R.id.w_n_dayline, if (showDay) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.w_n_dot, View.GONE)
        if (showDay) {
            avail -= dayH
            rv.setViewVisibility(R.id.w_n_sub, if (far) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.w_n_glyph, if (far) View.GONE else View.VISIBLE)
            if (far) {
                rv.setTextViewText(R.id.w_n_sub, day)
                WidgetFit.size(ctx, rv, R.id.w_n_sub, ONE_MARK_SP)   // F17: the 11 sp dayW / dayH measured
                ink.text(rv, R.id.w_n_sub, r2)
            } else ink.icon(rv, R.id.w_n_glyph, r2)
        }
        val ts = WidgetFit.fitSp(ctx, hm.digits, WidgetFit.BOLD_NUM, ONE_SP, ONE_MIN_SP, inner, avail)
        rv.setTextViewText(R.id.w_n_time, hm.digits)
        WidgetFit.size(ctx, rv, R.id.w_n_time, ts)
        // W3 (QA N24): the marker keeps its ratio to the digits (11 at 20 sp, floor 10; budgeted above at 11 sp)
        if (m != null) WidgetFit.size(ctx, rv, R.id.w_n_ampm, WidgetFit.markSp(ts, ONE_MARK_SP / ONE_SP))
        ink.text(rv, R.id.w_n_time, if (on) r1 else r2)
    }

    /** 1.1 WA (e.2): the 1x1's circle — diameter min(w, h) - 4 dp, centred, so it touches the cell's shorter axis — in
     *  the container colour with the card's transparency alpha (spec c.4: it follows transparency like a card); the
     *  card itself (w_bg) is clear at 1x1. Set for the alarm and the empty state alike; returns the diameter. */
    private fun disc1(ink: Ink, rv: RemoteViews, w: Int, h: Int): Float {
        val dia = Math.max(24, Math.min(w, h) - 4).toFloat()
        rv.setViewLayoutWidth(R.id.w_n_disc, dia, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutHeight(R.id.w_n_disc, dia, TypedValue.COMPLEX_UNIT_DIP)
        rv.setInt(R.id.w_bg, "setImageAlpha", 0)
        ink.fill(rv, R.id.w_n_disc, Ink.Role.CONTAINER)
        rv.setInt(R.id.w_n_disc, "setImageAlpha", Math.round(255 * (100 - ink.transparency) / 100f))
        return dia
    }

    /** 1.1 WA (e.2): the 1x1's sizes — digits 20 sp bold (W.T.Tk.OneDigits), floor 15; marker / weekday / "None"
     *  11 sp medium; the alarm glyph 16 dp; a ring further than this is named by its weekday. */
    private const val ONE_SP = 20f
    private const val ONE_MIN_SP = 15f
    private const val ONE_MARK_SP = 11f
    private const val ONE_GLYPH = 16f
    /** 1.1 UX-S2: the least digit size (sp) the 1x1 keeps beside its alarm glyph (the glyph drops below it). */
    private const val ONE_GLYPH_SP = 17f
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** 2x2 (R2-M3): budget the optional lines in priority order: time row + when-line (always), action row (badge,
     *  Skip from 150dp, switch), label line, title (from 165dp).
     *  F7 (R6 U2 / N1) + F11 (QA HyperOS vc13 NIT-1): with a cue ([cues]: a skip note, a snooze / wake-up check, the alarm's
     *  own day-off skip or pause) the label line is the cue FIRST and whole — "略過今天 · 休假日", "Snoozed · Gym" — the
     *  label after it only when it fits (else it moves to the when-line), never for a note about ANOTHER alarm's skipped
     *  ring ([isNote] and not this alarm); with no room for that line the when-line carries the cue
     *  (WidgetCues.fourText). Without a cue, the label line is the label (+ a series line) as before. */
    private fun four(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, v: AlarmView, hm: WidgetText.Hm, at: Long,
                     on: Boolean, role: Ink.Role, w: Int, h: Int, shown: DisplayRules.Shown, plan: WidgetCues.NextPlan,
                     cues: List<String>, dayless: Boolean, isNote: Boolean, named: List<String>) {
        rv.setViewVisibility(R.id.w_emptybox, View.GONE)
        rv.setViewVisibility(R.id.w_n_main, View.VISIBLE)
        val inner = (w - PAD4_H).toFloat()
        val textW = inner - 12f
        val small = WidgetFit.line(ctx, 12f, WidgetFit.REGULAR, "Ag上")
        var left = h - PAD4_V - TIME_ROW - small - ACTIONS
        val label = WidgetText.label(ctx, v)
        val sameAlarm = plan.skip?.alarm?.id == v.alarm.id
        // F18 (14a2-N1): the coarse countdown, tried only where nothing else can be whole; [named] (HyperOS NIT-1)
        val coarse = WidgetFit.untilCoarse(ctx, at - d.now)
        // 1.0 FXW: NIT 2.7 the short ring day (a ring 7+ days out); NIT-B the label line's cue may use LABEL_END_WIDE
        val ft = if (on) WidgetCues.fourLinesD(cues, label, !isNote || sameAlarm, if (dayless) null else WidgetText.dayOf(ctx, at, d.today),
            WidgetFit.until(ctx, at - d.now, WidgetFit.Len.SHORT), WidgetFit.until(ctx, at - d.now, WidgetFit.Len.XSHORT),
            ctx.getString(R.string.w_sep), textW, left >= small + 2, 12f, 10f, measure(ctx), named, coarse,
            if (dayless) null else shortDay(ctx, d, at), inner - LABEL_END_WIDE) else null
        val plain = if (ft != null) "" else WidgetText.join(ctx, label, if (on) WidgetText.state(ctx, d, v) else null)
        val showLabel = if (ft != null) ft.label != null else plain.isNotEmpty() && left >= small + 2
        if (showLabel) left -= (small + 2).toInt()
        // F18 (QA-EMU-vc14 14a2-N1): the title whole or absent — its one line must fit the text room AND the height it
        // gets (vc14: "Next alar…" at font 1.5, a ~29 dp line in the fixed 22 dp view at 2.0, shown on height alone)
        val title = ctx.getString(R.string.w_next_title)
        val titleH = WidgetRules.nextTitleH(h, TITLE_MIN_H, left, WidgetFit.width(ctx, title, 13f),
            WidgetFit.line(ctx, 13f, WidgetFit.REGULAR, title) * TITLE_PAD, textW)
        rv.setViewVisibility(R.id.w_n_title, if (titleH > 0) View.VISIBLE else View.GONE)
        if (titleH > 0) {
            rv.setTextViewText(R.id.w_n_title, title)
            WidgetFit.size(ctx, rv, R.id.w_n_title, 13f)   // F17 (W.T.Label), DIP
            rv.setViewLayoutHeight(R.id.w_n_title, titleH.toFloat(), TypedValue.COMPLEX_UNIT_DIP)   // F18: 22 dp, or the line
            ink.text(rv, R.id.w_n_title, Ink.Role.TEXT2)
        }
        // W3 (QA N24): digits + AM/PM fitted together (marker = 14/40 of the digits, floor 10sp), with end room
        val ts = WidgetRows.fitTimeMed(ctx, hm.digits, hm.marker, 40f, 28f, MARK4, 4f, inner - TIME_END4, TIME_ROW.toFloat())
        WidgetRows.putTime(ctx, ink, rv, hm, R.id.w_n_pre, R.id.w_n_time, R.id.w_n_post, role, ts, WidgetFit.markSp(ts, MARK4))
        if (ft != null) putSub(ctx, rv, WidgetFit.Fit(ft.sub.text, ft.sub.sp, ft.sub.fits))
        else putSub(ctx, rv, sub(ctx, d, at, on, textW, named = named, shortDay = shortDay(ctx, d, at)))   // F18: hidden when it can't be whole (putSub)
        rv.setViewVisibility(R.id.w_n_label, if (showLabel) View.VISIBLE else View.GONE)
        if (showLabel) {
            val lp = ft?.label
            rv.setTextViewText(R.id.w_n_label, lp?.text ?: plain)
            WidgetFit.size(ctx, rv, R.id.w_n_label, lp?.sp ?: 12f)
            ink.text(rv, R.id.w_n_label, Ink.Role.TEXT2)
            // 1.0 FXW NIT-B (QA-EMU-vc16 EN 1.5 2x3 Undo state): the cue measured for the wider room gets it (6 dp end
            // padding instead of the layout's 12 dp); the line sits mid-card, above the action row, clear of the corners
            val dpx = ctx.resources.displayMetrics.density
            rv.setViewPadding(R.id.w_n_label, 0, 0, Math.round((if (ft?.wide == true) LABEL_END_WIDE else LABEL_END) * dpx), 0)
        }
        // Skip / Undo act on WidgetData.head (WidgetAlarms.skipAction): Undo exactly when the note above names a skip
        // (head SKIPPED <=> nextPlan has a skip: both = a pending skip before the real next ring), Skip otherwise.
        val coherent = (d.head.kind == WidgetData.HeadKind.SKIPPED) == (plan.skip != null)
        // F18 (QA-EMU-vc14 14a2-N1): Undo only with the skip note it undoes drawn (vc14 font 1.5: Undo, note dropped);
        // and the action row (badge, switch slot, Skip / Undo) each whole or absent (vc14 font 2.0: Undo 68.5 dp + the
        // slot > 108 dp, the switch squeezed to 39.5 dp) — WidgetRules.nextActionShown / nextActions.
        val hd = d.head
        val undo = hd.kind == WidgetData.HeadKind.SKIPPED
        val offered = on && h >= SKIP_MIN_H && coherent && hd.view != null && (hd.canSkip || undo)
        val noteDrawn = isNote && ft != null &&
            ((ft.label?.let { it.cue >= 0 && it.fits } == true) || (ft.sub.cue >= 0 && ft.sub.fits))
        val actionW = if (offered && WidgetRules.nextActionShown(undo, noteDrawn))
            Math.max(SKIP_MIN_W, WidgetFit.width(ctx, ctx.getString(if (undo) R.string.w_undo else R.string.w_skip),
                WidgetAlarms.ACTION_SP, WidgetFit.MEDIUM) + SKIP_PAD_END) else null
        val row = WidgetRules.nextActions(inner, d.attention, actionW)
        // 1.1 WA (e.2): Skip / Undo is a 32 dp tonal chip (on_tonal 13 sp medium; drawn width = max(48, text + 5 + 5),
        // the same max(48, text + SKIP_PAD_END) the row budget above measures)
        if (row.action) WidgetAlarms.skipAction(ctx, d, ink, rv, R.id.w_n_skip, View.GONE, chip = true)
        else rv.setViewVisibility(R.id.w_n_skip, View.GONE)
        rv.setViewVisibility(R.id.w_n_swbox, if (row.switch) View.VISIBLE else View.GONE)
        if (row.switch) switch(ctx, d, ink, rv, v, shown)
    }

    /** 1.0 FXW NIT-B: w_n_label's end padding — the layout's 12 dp (widget_next_4.xml), or 6 dp for a cue that fits
     *  only there (WidgetCues.fourLinesD cueRoom = inner - 6). */
    private const val LABEL_END = 12f
    private const val LABEL_END_WIDE = 6f

    /** F18: w_n_skip's minWidth and horizontal padding (widget_next_4.xml; 1.1 WA: the chip's 5 + 5 dp, was 0 + 10):
     *  its drawn width = max(48, text + 10). */
    private const val SKIP_MIN_W = 48f
    private const val SKIP_PAD_END = 10f
    /** F18: the title TextView keeps its font padding (above the ascent: Roboto ~11 % of the unpadded line), so the
     *  height it needs for whole glyphs is budgeted as the unpadded line (WidgetFit.line) x this. */
    private const val TITLE_PAD = 1.12f

    /** W3: the same switch slot as the Alarms rows (QA N28: never ON when the alarm's group is off; outline on
     *  see-through cards). F5: spoken with the time the widget shows ([shown]). */
    private fun switch(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, v: AlarmView, shown: DisplayRules.Shown) {
        val locked = d.groupOff(v)
        ink.switchSlot(rv, R.id.w_n_sw, R.id.w_n_ring, R.id.w_n_locked, checked = d.isOn(v), locked = locked,
            desc = WidgetText.switchDesc(ctx, v, shown))
        // W4 (R3-N6): no checked-change response while locked (the Switch is GONE; nothing to toggle).
        if (!locked) rv.setOnCheckedChangeResponse(R.id.w_n_sw,
            RemoteViews.RemoteResponse.fromPendingIntent(WidgetIntents.toggle(ctx, v.alarm.id)))
    }

    /** F7 (R6 M2): SKIP_ONLY (a pending skip, no ring after it) shows "Skipped · today 10:00 PM" in the empty box —
     *  no big time (it won't ring); the 1x1 has no room for words and shows the add button like any empty state. */
    private fun empty(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, size: Int,
                      plan: WidgetCues.NextPlan, w1: Int = 0, h1: Int = 0): RemoteViews {
        if (size == 1) {
            rv.setViewVisibility(R.id.w_n_main, View.GONE)
            rv.setViewVisibility(R.id.w_n_add, View.VISIBLE)
            // 1.1 WA (e.2): "None" = the slashed alarm glyph + 「無」 / "None" 11 sp in the container circle; still the
            // 1.0 add button (tap = new alarm, TalkBack "Add alarm"). Colours as one() (container pair / see-through ink).
            disc1(ink, rv, w1, h1)
            val r2 = Ink.Role.CONTAINER2   // CR-M1: a container-surface Ink (build), see-through above T_SEE
            WidgetRows.add(ctx, ink, rv, R.id.w_n_add)
            rv.setImageViewResource(R.id.w_n_add, R.drawable.w11a_alarm_off)
            ink.icon(rv, R.id.w_n_add, r2)
            rv.setTextViewText(R.id.w_n_none, ctx.getString(R.string.w11a_none))
            WidgetFit.size(ctx, rv, R.id.w_n_none, ONE_MARK_SP)
            ink.text(rv, R.id.w_n_none, r2)
            if (!d.ok) {
                rv.setOnClickPendingIntent(R.id.w_n_add, WidgetIntents.openApp(ctx))
                rv.setContentDescription(R.id.w_n_add, WidgetText.openApp(ctx))
            }
            return rv
        }
        rv.setViewVisibility(R.id.w_n_main, View.GONE)
        rv.setViewVisibility(R.id.w_emptybox, View.VISIBLE)
        val skipAt = plan.skipAt
        val text = when {
            !d.ok -> WidgetText.openApp(ctx)
            plan.kind == WidgetCues.NextKind.SKIP_ONLY && skipAt != null ->
                ctx.getString(R.string.w_skipped_head, Fmt.whenShort(ctx, skipAt, mid = true))
            d.views.isEmpty() -> ctx.getString(R.string.w_empty_none)   // QA N19
            else -> ctx.getString(R.string.w_empty)
        }
        rv.setTextViewText(R.id.w_empty, text)
        WidgetFit.size(ctx, rv, R.id.w_empty, if (size == 4) 15f else 14f)   // F17: W.T.Title (2x2) / W.T.Body (2x1), DIP
        ink.text(rv, R.id.w_empty)
        WidgetRows.add(ctx, ink, rv, R.id.w_n_add)
        rv.setOnClickPendingIntent(R.id.w_empty, WidgetIntents.openApp(ctx))
        return rv
    }
}
