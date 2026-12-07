package com.lulabs.wakelu.widget

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.util.Fmt

/*
 * Lane D / W2 / W3. Alarms widget (the hero). Size -> layout (dp, as reported by the launcher; R2-M1/S1/S11):
 *   w <  S_MAX_W                      -> S: 1-line 12sp header + compact rows (time 20sp + switch), rows from height
 *   h >= L_MIN_H (and not static)     -> L: 1-line header + scrolling RemoteCollectionItems list (2-line rows, then
 *                                        the Groups block, W3)
 *   h >= L_MIN_H, static (gallery)    -> the L look drawn with static rows (rows first, then the Groups block if it fits)
 *   otherwise                         -> M: 1-line header with "+N" + 1-line 44dp rows (2-line 56dp when they show as
 *                                        many alarms, or a row's only cue would be cut: 0.2 lane W P4)
 * Every row count comes from the reported size and the measured text (WidgetFit, font scale included), never a fixed
 * number; at least one row is always shown (R2-M1 5). Budgets are in widgets2.md (W3 deltas:
 * widgets3.md). W3: every size lists ONE flat list in ring order (WidgetData.shown = ListOrder.flat), so the
 * first row is the alarm the header names; groups show as a row tag + the Groups block (tall size only).
 */
internal object WidgetAlarms {
    const val S_MAX_W = 170
    const val L_MIN_H = 250
    const val LETTERS_MIN_W = 250

    // dp, mirrored by budget.py
    const val M_PAD_V = 12        // widget_alarms_m: 6 top + 6 bottom (1.1 WA: was 4 + 6)
    const val M_PAD_H = 26        // 16 start + 10 end (1.1 WA, WIDGET_DESIGN_1.1 e.0: end 10 by the switch column; was 6)
    const val S_PAD_V = 12        // widget_alarms_s: 6 + 6
    const val S_PAD_H = 14        // 10 start + 4 end (W4, R4-M1: was 12 + 2; the full 48dp track ends 4dp from the edge)
    const val L_PAD_V = 10        // widget_alarms_l: 6 top + 4 bottom (1.1 WA: was 4 + 4)
    const val HEAD = 32
    const val HEAD_S = 22
    const val ROW1 = 44           // 1-line row floor (a Pixel 4x2, 92 dp under the header, keeps 2 rows)
    /** 1.1 WA (e.3): 1-line rows grow to this when the height has room for every row shown at it. */
    const val ROW1_PREF = 48
    const val ROW2 = 56
    const val ROW_S_MIN = 30
    const val ROW_S_MAX = 40
    const val GROUP = 40
    const val GROUP_GAP = 8       // 1.1 WA (e.3): 8dp space above the Groups block, no divider (W3: 12 + 1dp divider)
    const val TOUCH = 48
    /** W3 (QA N25/N27): the header countdown may be drawn down to this size before Skip or "+" gives way / it cuts. */
    const val HEAD_MIN_SP = 11f
    const val HEAD_MIN_SP_S = 10f
    /** W4 (R4-S3): Skip / Undo stays beside the countdown only while the countdown is at least this size; below it
     *  Skip goes and the countdown keeps 14 sp (Skip is still in the app and the Next widget). */
    const val HEAD_MIN_SP_SKIP = 13f
    /** W4 (R4-N6): the 2x2 header hides "+N" rather than draw its countdown below this size. */
    const val HEAD_KEEP_MORE_SP = 11f
    /** W3 (QA N24): AM/PM : digits, the rows' own pairs (1.1 WA, e.3: 12/24 one- and two-line rows — row_time 24 +
     *  row_mark 12; 11/20 compact rows). */
    const val MARK_ROW = 12f / 24f
    /** 1.1 WA (e.3): the rows' time size (row_time 24 regular, was 22 light) and the header's "+N" chip text. */
    const val ROW_TIME_SP = 24f
    const val MORE_SP = 12f
    const val MARK_S = 11f / 20f
    /** F17: Skip / Undo (1.1: W.T.Tk.Label / W11A.Chip, 13 sp medium), measured and drawn at this size (WidgetFit.size). */
    const val ACTION_SP = 13f
    /** W3: the Groups block's 28dp title line (widget_group_row w_grp_title). */
    const val GROUPS_TITLE = 28

    /** [items] = the list's item cap (F19: WidgetHost's parcel guard may lower it; the header's "+N" counts the rest). */
    fun build(ctx: Context, d: WidgetData, opts: WidgetOptions, ink: Ink, w: Int, h: Int, static: Boolean,
              items: Int = WidgetRules.LIST_MAX_ITEMS): RemoteViews =
        when {
            w < S_MAX_W -> WidgetAlarmsSL.small(ctx, d, opts, ink, w, h)
            h >= L_MIN_H && !static -> WidgetAlarmsSL.large(ctx, d, opts, ink, w, h, items)
            else -> medium(ctx, d, opts, ink, w, h, grouped = h >= L_MIN_H)
        }

    /** W4 (R4-S1): dp a row has for its words, left of the 48dp switch slot ([small] = the 2x2's compact rows, whose
     *  tap area keeps 2dp to the switch instead of 4, R4-N6). Also the time's width cap for 2-line and compact rows. */
    fun rowTextW(w: Int, small: Boolean, switch: Boolean = true): Float =
        if (small) (w - S_PAD_H - (if (switch) TOUCH else 0) - WidgetRows.TAP_END_COMPACT).toFloat()
        else (w - M_PAD_H - TOUCH - WidgetRows.TAP_END).toFloat()

    /** Height of the header row at the current font scale. */
    fun headH(ctx: Context, small: Boolean): Int =
        if (small) Math.max(HEAD_S, Math.ceil(WidgetFit.line(ctx, 12f, WidgetFit.MEDIUM, "Ag上") + 6.0).toInt())
        else Math.max(HEAD, Math.ceil(WidgetFit.line(ctx, 14f, WidgetFit.MEDIUM, "Ag上") + 8.0).toInt())

    /**
     * One-line header (R2-M1 1/2/4, S1, S2): [!] [text] [+N] [Skip|Undo] [+], text picked by the width that is left
     * (widest form first: "Next · today 6:30 AM · in 2 h 40 min"; no "Next ·" below 300dp; short countdown below
     * 250dp; then "6:30 AM · in 2 h 40 m" without the day word, then just the countdown). When not even the shortest
     * form fits beside "+" (Pixel 2x2 with "+N", or a badge at ~170dp), "+" gives way: adding stays one tap away in the
     * app, which the header and "+N" open (W2 budget table). [more] = alarms that didn't fit. [small] = the 2x2 header
     * (12sp; badge, text and +N form one tap strip: Alarm check when the badge shows, else the app).
     * 1.1 WA (WIDGET_DESIGN_1.1 e.3): "+N" is a 24 dp tonal chip (on_tonal 12 sp medium, 8 dp padding; 6 on the 2x2)
     * in a >= 48 dp tap box (the box is what the budget subtracts); "+" an on_tonal glyph in a 32 dp tonal disc; the
     * 2x2 header has no "+" (e.3 s: short countdown + "+N"; its empty state has the "Add alarm" chip).
     */
    fun header(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, w: Int, more: Int, small: Boolean) {
        val inner = w - (if (small) S_PAD_H else M_PAD_H)
        val sp = if (small) 12f else 14f
        rv.setViewLayoutHeight(R.id.w_head_row, headH(ctx, small).toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        WidgetFit.size(ctx, rv, R.id.w_head, sp)   // F17: drawn at the measured size (WidgetFit.size), never SP
        WidgetRows.badge(ctx, ink, rv, d.attention)
        WidgetRows.add(ctx, ink, rv, R.id.w_add)
        if (small) rv.setViewVisibility(R.id.w_add, View.GONE)
        var left = (inner - (if (small) 0 else TOUCH)).toFloat()               // "+" (none on the 2x2)
        var moreW = 0f
        if (d.attention) {
            val bw = if (small) 28 else TOUCH
            rv.setViewLayoutWidth(R.id.w_badge, bw.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            left -= bw
        }
        if (more > 0) {
            val t = ctx.getString(R.string.w_more_n, more)
            rv.setViewVisibility(R.id.w11a_more_hit, View.VISIBLE)
            rv.setViewVisibility(R.id.w_more_n, View.VISIBLE)
            rv.setTextViewText(R.id.w_more_n, t)
            WidgetFit.size(ctx, rv, R.id.w_more_n, MORE_SP)                   // F17: the 12 sp it is measured at below
            // 1.0 FXW NIT-A (QA-EMU-vc16): a plural — "1 more alarm", not "1 more alarms" (w_more_desc kept, unused)
            val moreDesc = ctx.resources.getQuantityString(R.plurals.w10_more_desc, more, more, WidgetText.appName(ctx))
            rv.setContentDescription(R.id.w_more_n, moreDesc)
            rv.setContentDescription(R.id.w11a_more_hit, moreDesc)
            // 1.1 WA: the tonal chip (only on_tonal on tonal; opaque in see-through mode too, c.4)
            ink.text(rv, R.id.w_more_n, Ink.Role.ON_TONAL)
            ink.backgroundTint(rv, R.id.w_more_n, Ink.Role.TONAL)
            // QA EMU vc3 B13 (a 2x2 "+2" clipped to "+"): the chip = text + its padding per side + 2dp slack, measured
            // here; 1.1 WA: 8dp per side (6 on the 2x2); the tap box around it >= one touch target (the 2x2: the chip).
            val padDp = if (small) 6 else 8
            val padPx = Math.round(padDp * ctx.resources.displayMetrics.density)
            rv.setViewPadding(R.id.w_more_n, padPx, 0, padPx, 0)
            val tw = WidgetFit.width(ctx, t, MORE_SP, WidgetFit.MEDIUM)
            val cw = Math.ceil(tw + 2.0 * padDp + 2.0).toFloat()
            val mw = if (small) cw else Math.max(TOUCH.toFloat(), cw)
            rv.setViewLayoutWidth(R.id.w_more_n, cw, TypedValue.COMPLEX_UNIT_DIP)
            // 1.1 WA: the chip's height follows its text (24 dp at 1.0, the 2x2's 22 dp header: 19), never past the header,
            // so a large font scale never clips the "+N" glyphs inside a fixed 24 dp pill (whole or absent)
            val chipH = Math.min(headH(ctx, small), Math.max(if (small) 18 else 24,
                Math.ceil(WidgetFit.line(ctx, MORE_SP, WidgetFit.MEDIUM, t) + 4.0).toInt()))
            rv.setViewLayoutHeight(R.id.w_more_n, chipH.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutWidth(R.id.w11a_more_hit, mw, TypedValue.COMPLEX_UNIT_DIP)
            left -= mw
            moreW = mw
        } else rv.setViewVisibility(R.id.w11a_more_hit, View.GONE)

        val hd = d.head
        val v = hd.view
        // 0.2.0 F6 (R5-delta2 N4): the header names the head ring with THE row time rule (DisplayRules.shownAt), so it can
        // never disagree with row 1 and the Next widget (the spring-forward day: "3:00 AM" everywhere, the real ring).
        val hz = java.time.ZoneId.systemDefault()
        val hsh = v?.let { com.lulabs.wakelu.ui.kit.DisplayRules.shownAt(it.alarm, hd.at, hz) }
        fun headWhen(mid: Boolean = false): String =
            if (hsh != null) Fmt.whenShort(ctx, hd.at, hsh.hour, hsh.minute, hz, mid) else Fmt.whenShort(ctx, hd.at, hz, mid)
        fun headTime(): String = if (hsh != null) Fmt.timeFull(ctx, hsh.hour, hsh.minute) else Fmt.timeFull(ctx, hd.at, hz)
        val full: List<CharSequence>   // candidates that keep the alarm's day + time
        val bare: List<CharSequence>   // fallbacks
        when {
            !d.ok -> { full = listOf(WidgetText.openApp(ctx)); bare = full }
            hd.kind == WidgetData.HeadKind.NEXT -> {
                val delta = hd.at - d.now
                val long = WidgetFit.until(ctx, delta, WidgetFit.Len.LONG)
                val short = WidgetFit.until(ctx, delta, WidgetFit.Len.SHORT)
                val c = ArrayList<CharSequence>()
                if (w >= 300) c.add(ctx.getString(R.string.w_next_head, headWhen(mid = true), long))
                if (w >= 250) c.add(WidgetText.join(ctx, headWhen(), long))
                c.add(WidgetText.join(ctx, headWhen(), short))
                val time = headTime()                                    // the countdown already implies the day
                c.add(WidgetText.join(ctx, time, short))
                c.add(WidgetText.join(ctx, time, WidgetFit.until(ctx, delta, WidgetFit.Len.XSHORT)))
                full = c
                bare = listOf(short, WidgetFit.until(ctx, delta, WidgetFit.Len.XSHORT))
            }
            hd.kind == WidgetData.HeadKind.SKIPPED -> {
                // QA EMU vc3 N22: a time-only form before the bare "Skipped", so the header still says which alarm
                full = listOf(ctx.getString(R.string.w_skipped_head, headWhen(mid = true)),
                    ctx.getString(R.string.w_skipped_head, headTime()))
                bare = listOf(ctx.getString(R.string.w_skipped))
            }
            d.views.isEmpty() -> { full = listOf(ctx.getString(R.string.w_empty_none)); bare = full }   // QA N19
            else -> { full = listOf(ctx.getString(R.string.w_empty)); bare = full }
        }
        // Skip / Undo (W3, QA N25): kept beside the header whenever ANY form fits next to it: the forms with the time
        // first (0.2 lane W P7: the shortest of them may be drawn down to 13 sp before the time is dropped), then the
        // countdown alone ("in 2 h 40 m" / "in 2h 40m"), then that countdown drawn smaller (W4, R4-S3: down to
        // HEAD_MIN_SP_SKIP = 13 sp, never below the 12 sp sub-lines); when even that can't fit, Skip goes and the
        // countdown keeps 14 sp (Skip stays in the editor and the Next widget).
        // The first row is always the alarm the header names (WidgetData.shown = ListOrder.flat), so the countdown
        // alone still says which alarm.
        val canAct = v != null && !small && (hd.canSkip || hd.kind == WidgetData.HeadKind.SKIPPED)
        val all = full + bare
        val minSp = if (small) HEAD_MIN_SP_S else HEAD_MIN_SP
        var fit: WidgetFit.Fit? = null
        if (canAct) {
            val skipped = hd.kind == WidgetData.HeadKind.SKIPPED
            val label = ctx.getString(if (skipped) R.string.w_undo else R.string.w_skip)
            val aw = Math.max(TOUCH.toFloat(), WidgetFit.width(ctx, label, ACTION_SP, WidgetFit.MEDIUM) + 16f)
            val skipMin = Math.max(minSp, HEAD_MIN_SP_SKIP)
            // 0.2 lane W P7 (QA EMU-vc11 zh tall): the forms that keep the alarm's time first, the last of them down to
            // 13 sp, before the bare countdown (then, as before, the countdown at 14 sp and drawn smaller).
            var f = WidgetFit.pickSp(ctx, full, sp, skipMin, WidgetFit.MEDIUM, left - aw)
            if (!f.fits) f = WidgetFit.pickSp(ctx, all, sp, skipMin, WidgetFit.MEDIUM, left - aw)
            if (f.fits) {
                fit = f
                skipAction(ctx, d, ink, rv, R.id.w_skip, View.GONE)
            }
        }
        if (fit == null) {
            rv.setViewVisibility(R.id.w_skip, View.GONE)
            // As in W2, "+" gives way first when no form fits beside it at full size (adding stays one tap away in the
            // app, which the header and "+N" open); only then is the shortest form drawn smaller (W3: never cut "in").
            fun plusFit(room: Float): WidgetFit.Fit {
                if (small) return WidgetFit.pickSp(ctx, all, sp, minSp, WidgetFit.MEDIUM, room)   // 1.1 WA: no "+" there
                val f = WidgetFit.pickSp(ctx, all, sp, sp, WidgetFit.MEDIUM, room)
                if (f.fits) { rv.setViewVisibility(R.id.w_add, View.VISIBLE); return f }
                rv.setViewVisibility(R.id.w_add, View.GONE)
                return WidgetFit.pickSp(ctx, all, sp, minSp, WidgetFit.MEDIUM, room + TOUCH)
            }
            var f = plusFit(left)
            // W4 (R4-N6): on the 2x2, "+N" gives way before the countdown goes below 11 sp (the rows below already
            // show the soonest alarms; the header still opens the app); then "+" / size are decided again.
            if (small && more > 0 && f.sp < HEAD_KEEP_MORE_SP) {
                rv.setViewVisibility(R.id.w11a_more_hit, View.GONE)
                f = plusFit(left + moreW)
            }
            fit = f
        } else if (!small) rv.setViewVisibility(R.id.w_add, View.VISIBLE)
        WidgetFit.size(ctx, rv, R.id.w_head, fit.sp)
        val text = fit.text
        rv.setTextViewText(R.id.w_head, text)
        ink.text(rv, R.id.w_head)
        val tap = when {
            small && d.attention -> WidgetIntents.alarmCheck(ctx)
            small || v == null -> WidgetIntents.openApp(ctx)
            else -> WidgetIntents.edit(ctx, v.alarm.id)
        }
        rv.setOnClickPendingIntent(R.id.w_head, tap)
        if (more > 0) {
            val moreTap = if (small && d.attention) tap else WidgetIntents.openApp(ctx)
            rv.setOnClickPendingIntent(R.id.w_more_n, moreTap)
            rv.setOnClickPendingIntent(R.id.w11a_more_hit, moreTap)
        }
    }

    /** Skip / Undo text action on [id] (Alarms header, Next 2x2); [hidden] = GONE or INVISIBLE when not offered.
     *  1.1 WA (e.2 / e.3): [chip] = the Next 2x2's tonal chip (on_tonal on tonal; w11a_chip background), else the
     *  header's accent 13 sp text action. */
    fun skipAction(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, id: Int, hidden: Int, chip: Boolean = false) {
        val hd = d.head
        val v = hd.view
        if (v == null || (!hd.canSkip && hd.kind != WidgetData.HeadKind.SKIPPED)) { rv.setViewVisibility(id, hidden); return }
        // 0.2.0 F5 (emulator QA E6): the time of the ring this acts on (the next ring / the skipped ring), so an
        // Every-N-hours feed says "1:00 AM", not the night's 10:00 PM start.
        val sh = com.lulabs.wakelu.ui.kit.DisplayRules.shownAt(v.alarm, hd.at, java.time.ZoneId.systemDefault())
        val t = Fmt.timeFull(ctx, sh.hour, sh.minute)
        val skipped = hd.kind == WidgetData.HeadKind.SKIPPED
        rv.setViewVisibility(id, View.VISIBLE)
        rv.setTextViewText(id, ctx.getString(if (skipped) R.string.w_undo else R.string.w_skip))
        WidgetFit.size(ctx, rv, id, ACTION_SP)   // F17: the size [header] measures Skip / Undo at (aw)
        rv.setContentDescription(id, ctx.getString(if (skipped) R.string.w_undo_desc else R.string.w_skip_desc, t))
        if (chip) {
            ink.text(rv, id, Ink.Role.ON_TONAL)
            ink.backgroundTint(rv, id, Ink.Role.TONAL)
        } else ink.text(rv, id, Ink.Role.ACCENT)
        rv.setOnClickPendingIntent(id, if (skipped) WidgetIntents.undo(ctx, v.alarm.id) else WidgetIntents.skip(ctx, v.alarm.id))
    }

    /** 0.2 lane W P2/P3: the row's state is its ONLY cue (WidgetRules.soleCue: group off, paused, skipping, one-ring
     *  skip, day-off skip, snoozed, wake-up check; not plain off rows or series lines). [medium] gives these 2-line
     *  rows when the state would be cut; WidgetAlarmsSL.small gives them a state line under the time. */
    internal fun soleCue(d: WidgetData, v: com.lulabs.wakelu.data.AlarmView): Boolean =
        WidgetRules.soleCue(v, d.isOn(v), d.groupOff(v))

    /** Row heights at the current font scale: 1-line (>= 44), 2-line (>= 56). 1.1 WA: measured at the 24 sp regular
     *  row time; the 2-line row keeps 8 dp of air (was 10 at 22 sp), so it is still 56 dp at font 1.0. */
    fun row1H(ctx: Context): Int = Math.max(ROW1, Math.ceil(Math.max(WidgetFit.line(ctx, ROW_TIME_SP, WidgetFit.REGULAR_NUM),
        WidgetFit.line(ctx, 13f, WidgetFit.REGULAR, "Ag上")) + 8.0).toInt())

    fun row2H(ctx: Context): Int = Math.max(ROW2, Math.ceil(WidgetFit.line(ctx, ROW_TIME_SP, WidgetFit.REGULAR_NUM) + 2 +
        WidgetFit.line(ctx, 12f, WidgetFit.REGULAR, "Ag上") + 8.0).toInt())

    /** Groups-block line (W3): 13sp medium name (1.1 WA, e.3: label; was 14 regular) / 12sp summary + 48dp-wide
     *  switch; >= 40dp (a 24dp switch + 16dp air). */
    fun groupH(ctx: Context): Int = Math.max(GROUP, Math.ceil(WidgetFit.line(ctx, 13f, WidgetFit.MEDIUM, "Ag上") + 12.0).toInt())

    /** M (and the static L look): header + as many rows as the height holds (>= 1) + "+N" in the header. */
    private fun medium(ctx: Context, d: WidgetData, opts: WidgetOptions, ink: Ink, w: Int, h: Int, grouped: Boolean): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_alarms_m, R.layout.widget_alarms_m_sh))
        ink.background(rv)
        rv.removeAllViews(R.id.w_rows)
        rv.setOnClickPendingIntent(R.id.w_body, WidgetIntents.openApp(ctx))
        val list = d.shown(opts.showAll)
        val avail = h - M_PAD_V - headH(ctx, false)
        if (list.isEmpty()) {
            header(ctx, d, ink, rv, w, 0, small = false)
            empty(ctx, d, ink, rv, w)
            return rv
        }
        rv.setViewVisibility(R.id.w_empty_hint, View.GONE)
        val h1 = row1H(ctx)
        val h2 = row2H(ctx)
        val letters = w >= LETTERS_MIN_W
        if (grouped) {
            // static L look (gallery 4x4; W3, QA N20): the flat ring-ordered rows fill the height FIRST (so the soonest
            // alarm is never behind "+1" while space stays blank), then the Groups block if all of it still fits.
            val spec = WidgetRows.Spec(WidgetRows.Kind.TWO, h2, timeSp(ctx, list, ROW_TIME_SP, 1000f, rowTextW(w, false)),
                0f, letters, rowTextW(w, false)).withMark(MARK_ROW)
            val n = Math.max(1, Math.min(list.size, avail / h2))
            for ((i, v) in list.take(n).withIndex()) rv.addView(R.id.w_rows, WidgetRows.row(ctx, ink, d, v, spec, inList = false, slot = i))
            val gs = d.groups
            val gh = groupH(ctx)
            if (gs.isNotEmpty() && n * h2 + GROUP_GAP + GROUPS_TITLE + gs.size * gh <= avail) {
                for ((i, gi) in gs.withIndex())
                    rv.addView(R.id.w_rows, WidgetRows.groupRow(ctx, ink, gi, inList = false, first = i == 0, afterRows = true, lineH = gh, slot = i))
            }
            header(ctx, d, ink, rv, w, list.size - n, small = false)
            return rv
        }
        val kind: WidgetRows.Kind
        var n: Int
        var rowH: Int
        if (avail / h2 >= list.size) { kind = WidgetRows.Kind.TWO; n = list.size; rowH = h2 }
        else {
            n = Math.max(1, Math.min(list.size, avail / h1)); rowH = h1
            // 1.1 WA (e.3): 48 dp rows where every row shown still fits at 48 (One UI 4x2: 3 rows); the 44 dp floor only
            // where 48 would cost a row (Pixel 4x2: 92 dp -> 2 x 46). Same n, same order, same "+N".
            if (n == 1 && avail < rowH) rowH = Math.max(32, avail)      // very short widget: one row that fits
            else if (avail >= n * h1) rowH = Math.max(h1, Math.min(Math.max(ROW1_PREF, h1), avail / n))
            // 0.2 lane W P4 (QA EMU-vc11 E11-N1, review R6-N2). 2-line rows (time alone on line 1, the words on a
            // full line under it, like Samsung's list widget) whenever they show AS MANY alarms as 1-line rows: the
            // order and "+N" are unchanged and nothing is cut after the time (3x3 192x213 at 1.0: 3 one-line or 3
            // two-line rows -> two-line). Otherwise 1-line rows (the most alarms, so every alarm stays visible), except
            // when a row's state is its only cue (soleCue: group off — the locked switch is low-contrast by design —,
            // paused, skipping, one-ring skip, day-off skip, snoozed, wake-up check) and would be cut even in its
            // shortest form at 13 sp (as WidgetRows.row draws it), at ANY room (vc9's room1 < 60 dp term is gone, R6-N2:
            // states were still cut at 60-84 dp): then 2-line rows for as many as fit + "+N" — when that is >= 2 rows,
            // or 1-line would show only 1 row too (R6-S1: a 2-row widget never drops to 1 row for it). Only rows the
            // 2-line layout would SHOW (first n2) count (R6-S1); a plain off row's live OFF switch already says it and a
            // series line is extra info. Rows stay in ring order.
            val ts1 = timeSp(ctx, list.take(n), ROW_TIME_SP, if (rowH < h1) (rowH - 6).toFloat() else 1000f, (w - M_PAD_H) * 0.55f)
            val spec1 = WidgetRows.Spec(WidgetRows.Kind.ONE, rowH, ts1, 0f, letters, rowTextW(w, false)).withMark(MARK_ROW)
            val n2 = Math.min(list.size, avail / h2)
            var stateCut = false
            for ((i, v) in list.take(n).withIndex()) {
                if (i >= n2) break
                if (!soleCue(d, v)) continue
                val r = WidgetRows.lineRoom(ctx, v, spec1)
                val forms = WidgetText.stateForms(ctx, d, v).filter { it.isNotEmpty() }
                if (forms.isNotEmpty() && forms.minOf { WidgetFit.width(ctx, it, WidgetRows.LINE1_SP) } > r) stateCut = true
            }
            if (WidgetRules.twoLineRows(n, n2, stateCut)) {   // pure rule, App2Test group widget-fit
                kind = WidgetRows.Kind.TWO; n = n2; rowH = h2
            } else kind = WidgetRows.Kind.ONE
        }
        // ONE: the time may take up to ~55 % of the row (the rest is the inline label); TWO: everything left of the switch
        val cap = if (kind == WidgetRows.Kind.ONE) (w - M_PAD_H) * 0.55f else rowTextW(w, false)
        val ts = timeSp(ctx, list.take(n), ROW_TIME_SP, if (rowH < h1) (rowH - 6).toFloat() else 1000f, cap)
        val spec = WidgetRows.Spec(kind, rowH, ts, 0f, letters, rowTextW(w, false)).withMark(MARK_ROW)
        for ((i, v) in list.take(n).withIndex()) rv.addView(R.id.w_rows, WidgetRows.row(ctx, ink, d, v, spec, inList = false, slot = i))
        header(ctx, d, ink, rv, w, list.size - n, small = false)
        return rv
    }

    /** One time size for all rows (aligned): [maxSp] unless a time + AM/PM doesn't fit [maxH] tall / [widthCap] wide.
     *  W3 (QA N24): the AM/PM marker is sized WITH the digits ([markRatio] of them, WidgetFit.markSp), so a time that
     *  has to shrink at 1.3x shrinks its marker too (Spec.withMark gives the rows the same marker size). */
    fun timeSp(ctx: Context, rows: List<com.lulabs.wakelu.data.AlarmView>, maxSp: Float, maxH: Float, widthCap: Float? = null,
               markRatio: Float = MARK_ROW): Float {
        var sp = maxSp
        for (v in rows) {
            val hm = WidgetText.hm(ctx, WidgetText.shown(v))   // 0.2.0 F5: the time the row shows (WidgetRows.row)
            sp = Math.min(sp, WidgetRows.fitTimeMed(ctx, hm.digits, hm.marker, sp, 14f, markRatio, 3f, widthCap ?: 10_000f, maxH))
        }
        return sp
    }

    /** Empty / error body: header already says "No alarms" / "No alarms on" / "Open Wakelu" (said once, QA N19);
     *  the body adds the hint only when there are no alarms at all. 1.1 WA (e.3): the hint is the "Add alarm" tonal
     *  chip (40 dp, on_tonal 13 sp medium; the 2x2 header has no "+", so this is its add button). */
    fun empty(ctx: Context, d: WidgetData, ink: Ink, rv: RemoteViews, w: Int = 0, small: Boolean = false) {
        if (d.ok && d.views.isEmpty()) {
            rv.setViewVisibility(R.id.w_empty_hint, View.VISIBLE)
            val t = ctx.getString(R.string.w_add_desc)
            rv.setTextViewText(R.id.w_empty_hint, t)
            // F17 (W11A.Chip 13 sp medium): whole or absent — the chip's 16 + 16 padding inside the card's text room;
            // at font 2.0 on a narrow s card the words step down (floor 10) rather than clip
            val room = (w - (if (small) S_PAD_H else M_PAD_H) - 32).toFloat()
            val sp = if (w <= 0) 13f else WidgetFit.fitSp(ctx, t, WidgetFit.MEDIUM, 13f, 10f, room, 40f)
            WidgetFit.size(ctx, rv, R.id.w_empty_hint, sp)
            ink.text(rv, R.id.w_empty_hint, Ink.Role.ON_TONAL)
            ink.backgroundTint(rv, R.id.w_empty_hint, Ink.Role.TONAL)
            rv.setContentDescription(R.id.w_empty_hint, ctx.getString(R.string.w_add_desc))
            rv.setOnClickPendingIntent(R.id.w_empty_hint, WidgetIntents.add(ctx))
        } else rv.setViewVisibility(R.id.w_empty_hint, View.GONE)
    }
}
