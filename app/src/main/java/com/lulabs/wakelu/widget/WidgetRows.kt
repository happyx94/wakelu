package com.lulabs.wakelu.widget

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmView

/*
 * Lane D / W2 / W3. Row RemoteViews shared by the Alarms and Clock widgets. [inList] = an item of the large list's
 * RemoteCollectionItems: actions are fill-in intents on the list's single template (setOnClickFillInIntent /
 * RemoteResponse.fromFillInIntent). Otherwise (static rows added with addView) actions are direct PendingIntents.
 * QA vc2 Step 7 (a): the row tap is on the INNER w_row_tap, never the item root (a root fill-in relies on the
 * ListView's item click, which AbsListView skips when the item has a focusable child), and the Switch is
 * focusable=false in the layout.
 * Off rows (R2-M2): time in text2, the state "Off" on the row, switch off; they keep their place (WidgetData.shown).
 * W3: a row in a group shows the group as a tag in its second line ("Weekend · Work · S M T W T F S" / "Weekend ·
 * Weekdays"); a row whose group is off shows "Group off" and the dimmed, locked OFF switch (QA N28).
 * W4 (R4-S1 / N1 / N10): the state comes FIRST ("Group off · Weekend · Gym"), the tag is its own view in TEXT colour
 * (on rows), a tag that repeats the days word is dropped, day letters show only when everything fits beside them,
 * and a one-line row with < 60 dp after its time keeps only state + days. Spec.textW carries the row's text room.
 * 0.2 lane W: compact (2x2) rows whose state is their only cue show it under the time (P3, Spec.cue); the words after
 * the state are drawn whole, shorter or not at all (P5, fitTail), never as a lone "‥".
 */
internal object WidgetRows {
    enum class Kind { ONE, TWO, COMPACT }

    /** How rows of one widget are drawn: same kind, height and time size for every row (aligned times).
     *  W4 (R4-S1): [textW] = dp left of the switch for the row's words (widget width - side padding - 48 dp switch
     *  slot - the tap area's end padding), the width the one-line label rule and the day-letter fit check use. */
    class Spec(val kind: Kind, val heightDp: Int, val timeSp: Float, val markSp: Float, val letters: Boolean,
               val textW: Float, val cue: Boolean = false, val switch: Boolean = true) {
        /** W3 (QA N24): the same spec with the AM/PM size tied to the digits ([ratio] x timeSp, WidgetFit.markSp). */
        fun withMark(ratio: Float): Spec = Spec(kind, heightDp, timeSp, WidgetFit.markSp(timeSp, ratio), letters, textW, cue, switch)
        /** 0.2 lane W P3: the same spec for one compact row, with its own height and its state line on ([withCue]) or
         *  off. [cue] = a COMPACT row draws its state under the time (WidgetAlarmsSL.small; only sole cues).
         *  F17: [switch] = false — the 2x2 draws no switch slot (WidgetRules.compactSwitch); the row still opens the
         *  editor. */
        fun compactRow(h: Int, withCue: Boolean): Spec = Spec(kind, h, timeSp, markSp, letters, textW, withCue, switch)
    }

    /** F17: the sizes the row words are measured AND drawn at (WidgetFit.size; the XML styles W.T.Label / W.T.Small /
     *  W.T.Letter are only the inflate-time defaults): line 1 13 sp, line 2 12 sp, day letters 11 sp. */
    const val LINE1_SP = 13f
    const val LINE2_SP = 12f
    const val LETTER_SP = 11f

    /** W4 (R4-S1): a one-line row keeps its tag and label only with at least this much room after its time. */
    const val LABEL_MIN_DP = 60f
    /** dp of end padding of w_row_tap (widget_row.xml): 4 in 1-/2-line rows; W4 (R4-N6) 2 in compact rows, so the
     *  2x2's compact time fits 12 sp at zh 1.3 (w4-budget.md). */
    const val TAP_END = 4
    const val TAP_END_COMPACT = 2
    /** dp between the time and the first word on line 1 (widget_row w_row_lstate / w_row_ltag / w_row_label). */
    private const val LINE1_GAP = 8f
    /** dp before each day letter (widget_row w_row_d0..d6 marginStart). */
    private const val LETTER_GAP = 5f
    /** 0.2 lane W P5: a user label cut after the state only when at least this much room is left for it. */
    private const val TAIL_MIN_DP = 40f

    private val DAY_IDS = intArrayOf(R.id.w_row_d0, R.id.w_row_d1, R.id.w_row_d2, R.id.w_row_d3, R.id.w_row_d4,
        R.id.w_row_d5, R.id.w_row_d6)

    /** Puts a split time into [pre] / [time] / [post] TextViews (QA B11: digits never share a view with AM/PM). */
    fun putTime(ctx: Context, ink: Ink, rv: RemoteViews, hm: WidgetText.Hm, pre: Int, time: Int, post: Int, role: Ink.Role,
                timeSp: Float?, markSp: Float?) {
        rv.setTextViewText(time, hm.digits)
        // F17: at the measured size in DIP (WidgetFit.size), so a late font-scale change can't redraw it bigger, cut
        if (timeSp != null) WidgetFit.size(ctx, rv, time, timeSp)
        ink.text(rv, time, role)
        val m = hm.marker
        val (on, off) = if (hm.before) pre to post else post to pre
        rv.setViewVisibility(off, View.GONE)
        if (m == null) { rv.setViewVisibility(on, View.GONE); return }
        rv.setViewVisibility(on, View.VISIBLE)
        rv.setTextViewText(on, m)
        if (markSp != null) WidgetFit.size(ctx, rv, on, markSp)
        ink.text(rv, on, role)
    }

    /** One alarm row. [slot] = the row's position among the widget's static alarm rows (0 = first; its switch id,
     *  WidgetSwitchIds.row), ignored for a list item ([inList]: every item's switch has the one list id). */
    fun row(ctx: Context, ink: Ink, d: WidgetData, v: AlarmView, spec: Spec, inList: Boolean, slot: Int): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_row, R.layout.widget_row_sh))
        val on = d.isOn(v)
        val locked = d.groupOff(v)
        val timeRole = if (on) Ink.Role.TEXT else Ink.Role.TEXT2
        rv.setViewLayoutHeight(R.id.w_row, spec.heightDp.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        // 0.2.0 F5 (emulator QA E6): the time of the instant the row's day names (WidgetText.shown, labelled: the
        // state line names a pending snooze / wake-up check / series ring); an Every-N-hours feed at its own time.
        val shown = WidgetText.shown(v)
        val hm = WidgetText.hm(ctx, shown)
        putTime(ctx, ink, rv, hm, R.id.w_row_pre, R.id.w_row_time, R.id.w_row_post, timeRole, spec.timeSp, spec.markSp)
        when (spec.kind) {
            Kind.COMPACT -> {
                for (id in LINE1_IDS) rv.setViewVisibility(id, View.GONE)
                // 0.2 lane W P3 (E11-S1): a row whose state is its only cue shows it under the time
                if (spec.cue) cueLine(ctx, ink, d, v, spec, rv) else rv.setViewVisibility(R.id.w_row_line2, View.GONE)
                // W4 (R4-N6): 2 dp to the switch instead of 4 (WidgetAlarmsSL.small gives the time the same room).
                rv.setViewPadding(R.id.w_row_tap, 0, 0, px(ctx, TAP_END_COMPACT), 0)
            }
            Kind.ONE -> {
                // state + tag + "label · days" inline after the time, one line (R2-M1 3). W4 (R4-S1): state first;
                // with < 60 dp after the time the tag and label give way and state + days stay. W5 (R5-N4): the state
                // in the first of its forms that fits that room (13 sp), so "Skipping tomorrow" becomes "Skipping Mon".
                // 0.2 lane W P5 (E11-N2): the words after the state whole, shorter, or not at all (never a lone "‥").
                val room = lineRoom(ctx, v, spec)
                for (i in LINE1_IDS) WidgetFit.size(ctx, rv, i, LINE1_SP)   // F17: drawn at the 13 sp measured here
                val withLabel = room >= LABEL_MIN_DP
                val p = WidgetText.parts(ctx, d, v, withDays = true, withLabel = withLabel)
                putParts(ctx, ink, rv, fitTail(ctx, v, shortState(ctx, d, v, p, LINE1_SP, room), withLabel, LINE1_SP, room), on,
                    R.id.w_row_lstate, R.id.w_row_ltag, R.id.w_row_label, LINE1_GAP)
                rv.setViewVisibility(R.id.w_row_line2, View.GONE)
            }
            Kind.TWO -> {
                for (id in LINE1_IDS) rv.setViewVisibility(id, View.GONE)
                rv.setViewVisibility(R.id.w_row_line2, View.VISIBLE)
                for (i in LINE2_IDS) WidgetFit.size(ctx, rv, i, LINE2_SP)   // F17: drawn at the 12 sp measured in line2
                line2(ctx, ink, d, v, spec, rv, on)
            }
        }
        // QA N28: the switch shows the alarm's own on/off only while its group is on; in a group that is off it is
        // the dimmed OFF picture (never ON; tapping does nothing, like the app's disabled card switch).
        // F17 (QA-EMU-vc13 bug 5): a 2x2 whose times don't fit beside the slot draws none (WidgetRules.compactSwitch,
        // WidgetAlarmsSL.small); the row tap still opens the editor (which has no on/off switch): the toggle stays on
        // the alarm's card in the app and on the wider widgets.
        rv.setViewVisibility(R.id.w_row_swbox, if (spec.switch) View.VISIBLE else View.GONE)
        // 1.1.1 (per-row switch ids): the row's switch is its own RemoteViews with its own id (WidgetSwitchIds), so a
        // host's view-state restore can never write one row's checked state into another row; widget_sw never saves it.
        val swId = WidgetSwitchIds.row(if (inList) -1 else slot)
        val sw = if (spec.switch) WidgetSwitchIds.view(ctx, swId) else null
        if (sw != null) ink.switchSlot(rv, swId, R.id.w_row_ring, R.id.w_row_locked, checked = on, locked = locked,
            desc = WidgetText.switchDesc(ctx, v, shown), swRv = sw)
        // W5 (R5-N4): TalkBack reads the row's FULL state, whatever shorter form the row draws.
        rv.setContentDescription(R.id.w_row_tap, WidgetText.rowDesc(ctx, v, WidgetText.state(ctx, d, v), shown))
        val id = v.alarm.id
        // W4 (R3-N6): no checked-change response on a locked row (its Switch is GONE; nothing to toggle).
        if (inList) {
            rv.setOnClickFillInIntent(R.id.w_row_tap, WidgetIntents.fill(WidgetIntents.OP_OPEN, id))
        } else {
            rv.setOnClickPendingIntent(R.id.w_row_tap, WidgetIntents.edit(ctx, id))
            if (!locked && sw != null) sw.setOnCheckedChangeResponse(swId,
                RemoteViews.RemoteResponse.fromPendingIntent(WidgetIntents.toggle(ctx, id)))
        }
        // 1.1.1: added last (fully set up first); the slot emptied first so a reapply can never hold two switches
        rv.removeAllViews(R.id.w_row_swslot)
        if (sw != null) rv.addView(R.id.w_row_swslot, sw)
        // 1.1.1 R-M1: a list item's fill-in response goes on the ITEM (rv), after the add, aimed at the switch's id.
        // The collection adapter flags only the item (FLAG_WIDGET_IS_COLLECTION_CHILD); on API 31/32 the flag never
        // reaches a nested RemoteViews, whose fill-in response then logs an error and attaches no listener (the tap
        // would flip the switch on screen and change nothing). Actions apply in order and addView inflates the
        // switch synchronously, so this action finds it. Static rows keep their pending-intent response on sw (above).
        if (inList && !locked && sw != null) rv.setOnCheckedChangeResponse(swId,
            RemoteViews.RemoteResponse.fromFillInIntent(WidgetIntents.fill(WidgetIntents.OP_TOGGLE, id)))
        return rv
    }

    private val LINE1_IDS = intArrayOf(R.id.w_row_lstate, R.id.w_row_ltag, R.id.w_row_label)
    private val LINE2_IDS = intArrayOf(R.id.w_row_state, R.id.w_row_tag, R.id.w_row_sub)

    private fun px(ctx: Context, dp: Int): Int = Math.round(dp * ctx.resources.displayMetrics.density)

    /** 1.1 WA: WidgetFit.fitTime, then 1 sp steps down (never below 10) while the digits (REGULAR_NUM, the 400 face) +
     *  [gapDp] + the AM/PM in the 500 face the 1.1 layouts draw it in (W.T.Tk.RowMark / Title, W11A.Panel.Mark) overflow
     *  [wDp]: fitTime measures the marker in the regular face, ~3 % narrower, so its pick can overflow by a dp. */
    fun fitTimeMed(ctx: Context, digits: CharSequence, marker: CharSequence?, maxSp: Float, minSp: Float, ratio: Float,
                   gapDp: Float, wDp: Float, hDp: Float): Float {
        var sp = WidgetFit.fitTime(ctx, digits, marker, maxSp, minSp, ratio, gapDp, wDp, hDp)
        if (marker == null) return sp
        while (sp > 10f && WidgetFit.width(ctx, digits, sp, WidgetFit.REGULAR_NUM) + gapDp +
            WidgetFit.width(ctx, marker, WidgetFit.markSp(sp, ratio), WidgetFit.MEDIUM) > wDp) sp -= 1f
        return sp
    }

    /** Drawn width of a row's time (digits + 3 dp + AM/PM), as WidgetFit.fitTime measures it. 1.1 WA: the digits in
     *  the face they are drawn in (W.T.Tk.RowTime, 400 tnum = REGULAR_NUM), the AM/PM in its 500 face (W.T.Tk.RowMark;
     *  medium is ~3 % wider than the regular face fitTime assumes, so the words beside it never get that 1 dp). */
    private fun timeW(ctx: Context, hm: WidgetText.Hm, spec: Spec): Float {
        val m = hm.marker
        return WidgetFit.width(ctx, hm.digits, spec.timeSp, WidgetFit.REGULAR_NUM) +
            (if (m == null) 0f else 3f + WidgetFit.width(ctx, m, spec.markSp, WidgetFit.MEDIUM))
    }

    /** F17: a compact row's time (digits + 3 dp + AM/PM, the time the row shows) at the 10 sp floor of
     *  WidgetFit.fitTime, the marker at its own 10 sp floor ([ratio] = WidgetAlarms.MARK_S) — WidgetRules.compactSwitch. */
    fun timeW10(ctx: Context, v: AlarmView, ratio: Float): Float {
        val hm = WidgetText.hm(ctx, WidgetText.shown(v))
        return timeW(ctx, hm, Spec(Kind.COMPACT, 0, 10f, WidgetFit.markSp(10f, ratio), false, 0f))
    }

    /** W4 / W5 (R5-S2): dp a ONE-line row of [spec] leaves for its words after [v]'s time (text room - time - 8 dp).
     *  WidgetAlarms.medium uses it to pick 1-line vs 2-line rows; [row] uses it for the 60 dp rule and the state form.
     *  0.2.0 F5: measured with the time the row shows (WidgetText.shown). */
    fun lineRoom(ctx: Context, v: AlarmView, spec: Spec): Float =
        spec.textW - timeW(ctx, WidgetText.hm(ctx, WidgetText.shown(v)), spec) - LINE1_GAP

    /** W5 (R5-N4): the first of [forms] (WidgetText.stateForms, full first) whose width at [sp] fits [roomDp].
     *  null = no state: no forms, or (0.2.0 F17, lane W P2 / QA-EMU-vc13 bug 1) none of them fits whole — a row state
     *  is drawn whole in one of its forms or not at all, never ellipsized ("Skips 5:00 A…"); TalkBack keeps the full
     *  state (rowDesc), and the 1-line / 2-line choice (WidgetAlarms.medium stateCut) is unchanged. */
    fun fitState(ctx: Context, forms: List<String>, sp: Float, roomDp: Float): String? =
        WidgetRules.firstWhole(forms.map { WidgetFit.width(ctx, it, sp) }, roomDp)?.let { forms[it] }

    /** W5 (R5-N4): [p] with its state in the form [fitState] picks for [roomDp] at [sp]. The state view is the row's
     *  first view (it gets the room first); when a tag follows, the view also ends with the separator, so that is
     *  measured too. Tag and rest unchanged (they ellipsize after the state, R4-S1) — except when the state fits only
     *  WITHOUT that separator: then nothing after it would get any room anyway, so the row shows the state alone,
     *  whole, instead of the state cut by its own separator. */
    private fun shortState(ctx: Context, d: WidgetData, v: AlarmView, p: WidgetText.Parts, sp: Float,
                           roomDp: Float): WidgetText.Parts {
        if (p.state.isNullOrEmpty()) return p
        val forms = WidgetText.stateForms(ctx, d, v)
        if (p.tag.isNullOrEmpty()) return WidgetText.Parts(fitState(ctx, forms, sp, roomDp), p.tag, p.rest)
        val sepW = WidgetFit.width(ctx, ctx.getString(R.string.w_sep), sp)
        val st = fitState(ctx, forms, sp, roomDp - sepW)
        // F17: no form fits beside the tag's separator (fitState null) -> a form that fits alone, without the tag
        if (st == null) {
            val alone = fitState(ctx, forms, sp, roomDp)
            if (alone != null) return WidgetText.Parts(alone, null, "")
        }
        return WidgetText.Parts(st, p.tag, p.rest)
    }

    /** 0.2 lane W P5 (QA EMU-vc11 E11-N2 / E11-N1): what follows the state, in the first form that fits WHOLE in
     *  [room] at [sp]: "label · days", "label · Daily", the label, the short days. Else the label cut, if >=
     *  TAIL_MIN_DP is left for it. Else nothing, so a row never ends in a lone "‥" or "Ever…". A tag that doesn't fit
     *  whole is dropped (a cut group name says nothing). [withLabel] = the row shows labels (the one-line 60 dp rule).
     *  The choice itself is pure (WidgetRules.tail, App2Test); TalkBack still reads the full row (rowDesc). */
    private fun fitTail(ctx: Context, v: AlarmView, p: WidgetText.Parts, withLabel: Boolean, sp: Float,
                        room: Float): WidgetText.Parts {
        if (p.rest.isEmpty() && p.tag.isNullOrEmpty()) return p
        val sepW = WidgetFit.width(ctx, ctx.getString(R.string.w_sep), sp)
        val st = p.state?.takeIf { it.isNotEmpty() }
        val tag = p.tag?.takeIf { it.isNotEmpty() }
        val label = if (withLabel) WidgetText.label(ctx, v) else ""
        val short = WidgetText.daysShort(ctx, v)
        // F7 (R6 N9): a one-off keeps its day word ("Tomorrow") over its label when only one of them fits whole — the
        // day is what says when it rings; a repeating row keeps W's order (its label, then "Daily" / "Weekdays").
        val forms = (if (v.alarm.repeating) listOf<CharSequence>(p.rest, WidgetText.join(ctx, label, short), label, short)
            else listOf<CharSequence>(p.rest, WidgetText.join(ctx, label, short), short, label))
            .filter { it.isNotEmpty() }.distinctBy { it.toString() }
        val t = WidgetRules.tail(room, st != null, if (st != null) WidgetFit.width(ctx, st, sp) else 0f, sepW,
            tag?.let { WidgetFit.width(ctx, it, sp, WidgetFit.MEDIUM) }, forms.map { WidgetFit.width(ctx, it, sp) },
            label.isNotEmpty(), TAIL_MIN_DP)
        val rest: CharSequence = when {
            t.form >= 0 -> forms[t.form]
            t.form == WidgetRules.TAIL_LABEL_CUT -> label
            else -> ""
        }
        return WidgetText.Parts(st, if (t.keepTag) tag else null, rest)
    }

    /** 0.2.0 fix lane F7 (R6 M1): the compact (2x2) state line of a sole-cue row — lane W P3's pick (first form
     *  that fits [textW] at 11 sp, the last one down to WidgetRules.cueMinSp) — or null = no state line: a state that
     *  may not be shortened to a wrong word (a one-ring skip, whose every form keeps its time; WidgetCues.dropsWhenCut)
     *  and fits in none of its forms. WidgetAlarmsSL.small then sizes that row as a plain one. */
    fun cueFit(ctx: Context, d: WidgetData, v: AlarmView, textW: Float): WidgetFit.Fit? {
        val all = WidgetText.stateForms(ctx, d, v)
        val forms = all.filter { it.isNotEmpty() }
        if (forms.isEmpty()) return null
        val minSp = WidgetRules.cueMinSp(ctx.resources.configuration.fontScale)
        val f = WidgetFit.pickSp(ctx, forms, 11f, minSp, WidgetFit.REGULAR, textW)
        return if (!f.fits && WidgetCues.dropsWhenCut(all)) null else f
    }

    /** 0.2 lane W P3 (QA EMU-vc11 E11-S1): a compact row whose state is its only cue shows that state under the
     *  time: the first form that fits the row's text room at 11 sp. Above font scale 1.0 the last (shortest) form may
     *  go down to 10 sp (it still draws >= 12 sp at 1.0; WidgetRules.cueMinSp). State only, TEXT2 (the existing state
     *  role: 6.66:1 light / 7.99:1 dark), no top margin (WidgetAlarmsSL.small sized the row for exactly time + this
     *  line). TalkBack keeps the full state (the row's content description). F7: the text is [cueFit]'s; no line when
     *  it is null. */
    private fun cueLine(ctx: Context, ink: Ink, d: WidgetData, v: AlarmView, spec: Spec, rv: RemoteViews) {
        val f = cueFit(ctx, d, v, spec.textW)
        if (f == null) { rv.setViewVisibility(R.id.w_row_line2, View.GONE); return }
        rv.setViewVisibility(R.id.w_row_line2, View.VISIBLE)
        rv.setViewLayoutMargin(R.id.w_row_line2, RemoteViews.MARGIN_TOP, 0f, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewVisibility(R.id.w_row_state, View.VISIBLE)
        rv.setTextViewText(R.id.w_row_state, f.text)
        WidgetFit.size(ctx, rv, R.id.w_row_state, f.sp)   // F17: DIP, the measured size
        ink.text(rv, R.id.w_row_state, Ink.Role.TEXT2)
        rv.setViewVisibility(R.id.w_row_tag, View.GONE)
        rv.setViewVisibility(R.id.w_row_sub, View.GONE)
        for (i in DAY_IDS) rv.setViewVisibility(i, View.GONE)
    }

    /** W4 (R4-S1 / N10): [p] into [stateId] / [tagId] / [restId] in that order, each GONE when empty. Separators
     *  live in the texts; the one before the tag ends the state view, so the tag view holds only the group name and
     *  every separator stays text2. State and rest text2; the tag TEXT on an on row (R4-N10: in zh the medium face
     *  shows no weight, QA hyperos6 z-4x4-grouptag), text2 on an off row (it dims with the row's time). The first shown
     *  view gets [firstMarginDp] start margin, the others 0. */
    private fun putParts(ctx: Context, ink: Ink, rv: RemoteViews, p: WidgetText.Parts, on: Boolean, stateId: Int,
                         tagId: Int, restId: Int, firstMarginDp: Float) {
        val sep = ctx.getString(R.string.w_sep)
        val state = p.state?.takeIf { it.isNotEmpty() }
        val tag = p.tag?.takeIf { it.isNotEmpty() }
        val rest = p.rest.takeIf { it.isNotEmpty() }
        val texts = arrayOf<CharSequence?>(
            state?.let { if (tag != null) it + sep else it },
            tag,
            rest?.let { if (state != null || tag != null) TextUtils.concat(sep, it) else it })
        val ids = intArrayOf(stateId, tagId, restId)
        var first = true
        for (i in 0..2) {
            val t = texts[i]
            if (t == null) { rv.setViewVisibility(ids[i], View.GONE); continue }
            rv.setViewVisibility(ids[i], View.VISIBLE)
            rv.setTextViewText(ids[i], t)
            rv.setViewLayoutMargin(ids[i], RemoteViews.MARGIN_START, if (first) firstMarginDp else 0f, TypedValue.COMPLEX_UNIT_DIP)
            ink.text(rv, ids[i], if (i == 1 && on) Ink.Role.TEXT else Ink.Role.TEXT2)
            first = false
        }
    }

    /** Sub-line of a 2-line row (R2-S11): W4 (R4-S1) "state · tag · label" + day letters (repeating alarm, opaque
     *  card, >= 250 dp, AND everything fits beside the letters), else "state · tag · label · Weekdays" in words.
     *  Active letters accent, today underlined. 1.0 QX3-R S2: letters only while the alarm is on — an off alarm's
     *  letters were all text2, so 平日 and 週末 rows looked the same; an off row shows its days in words instead. */
    private fun line2(ctx: Context, ink: Ink, d: WidgetData, v: AlarmView, spec: Spec, rv: RemoteViews, on: Boolean) {
        // see-through text can't show accent vs text2, and neither can an off alarm (all text2): both use the words line
        var letters = spec.letters && WidgetText.letters(v) && !ink.see && on
        val days = if (letters) WidgetText.dayLetters(ctx, v, d.today) else emptyList()
        if (letters) {
            // R4-S1: letters only when "state · tag · label" (12 sp; the tag in its medium face) + 7 x (5 dp + letter)
            // fit the row's text room; otherwise the days word, so the state is never what gets cut.
            val p = WidgetText.parts(ctx, d, v, withDays = false)
            val head = WidgetText.join(ctx, p.state, p.tag, p.rest)
            val tag = p.tag
            var need = WidgetFit.width(ctx, head, LINE2_SP) +
                (if (tag != null) WidgetFit.width(ctx, tag, LINE2_SP, WidgetFit.MEDIUM) - WidgetFit.width(ctx, tag, LINE2_SP) else 0f)
            if (head.isEmpty()) need -= LETTER_GAP
            // 1.1 WA: the letters are W.T.Tk.Letter (11 sp medium), measured in that face
            for ((l, _, _) in days) need += LETTER_GAP + WidgetFit.width(ctx, l, LETTER_SP, WidgetFit.MEDIUM)
            letters = need <= spec.textW
            if (letters) {
                putParts(ctx, ink, rv, p, on, R.id.w_row_state, R.id.w_row_tag, R.id.w_row_sub, 0f)
                for ((i, id) in DAY_IDS.withIndex()) {
                    val (letter, active, today) = days[i]
                    val s = SpannableString(letter)
                    if (today) s.setSpan(UnderlineSpan(), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    rv.setViewVisibility(id, View.VISIBLE)
                    rv.setTextViewText(id, s)
                    WidgetFit.size(ctx, rv, id, LETTER_SP)   // F17: the 11 sp the fit check above measured
                    ink.text(rv, id, if (active && on) Ink.Role.ACCENT else Ink.Role.TEXT2)
                }
                rv.setViewLayoutMargin(DAY_IDS[0], RemoteViews.MARGIN_START, if (head.isEmpty()) 0f else LETTER_GAP,
                    TypedValue.COMPLEX_UNIT_DIP)
                rv.setContentDescription(R.id.w_row_line2, WidgetText.days(ctx, v))
                return
            }
        }
        // W5 (R5-N4): the words line draws the state in the first form that fits the text room (12 sp); the day
        // letters above were checked with the FULL state, so letters give way before the state is shortened.
        // 0.2 lane W P5: then the rest whole, shorter ("Daily"), the label alone, or nothing (never "Mon, W…").
        putParts(ctx, ink, rv, fitTail(ctx, v, shortState(ctx, d, v, WidgetText.parts(ctx, d, v, withDays = true), LINE2_SP,
            spec.textW), true, LINE2_SP, spec.textW), on, R.id.w_row_state, R.id.w_row_tag, R.id.w_row_sub, 0f)
        for (i in DAY_IDS) rv.setViewVisibility(i, View.GONE)
        rv.setContentDescription(R.id.w_row_line2, null)
    }

    /** W3: one row of the Groups block that follows the alarm rows (tall size + the gallery's static tall look):
     *  [first] = the block's first row: 8dp space (only when alarm rows are above, [afterRows]) + the "Groups" title.
     *  Name (text) .. "3 alarms" / "3 alarms · Off" (text2) [group switch]; [lineH] from groupH.
     *  1.1 WA (WIDGET_DESIGN_1.1 e.3): no dividers (w_grp_div always GONE; W3 had 12dp + a 1dp hairline).
     *  1.1.1: [slot] = the row's position in a static Groups block (its switch id, WidgetSwitchIds.group), ignored for a
     *  list item. */
    fun groupRow(ctx: Context, ink: Ink, gi: WidgetData.GroupInfo, inList: Boolean, first: Boolean, afterRows: Boolean,
                 lineH: Int, slot: Int): RemoteViews {
        val g = gi.group
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_group_row, R.layout.widget_group_row_sh))
        rv.setViewLayoutHeight(R.id.w_grp_line, lineH.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        // F17: the XML sizes (1.1 WA: W.T.Tk.Label 13 / W.T.Tk.Label 13 / W.T.Tk.Small 12; groupH measures 13 sp
        // medium), drawn in DIP
        WidgetFit.size(ctx, rv, R.id.w_grp_title, 13f)
        WidgetFit.size(ctx, rv, R.id.w_grp_name, 13f)
        WidgetFit.size(ctx, rv, R.id.w_grp_sum, 12f)
        if (first) {
            rv.setViewVisibility(R.id.w_grp_title, View.VISIBLE)
            rv.setTextViewText(R.id.w_grp_title, ctx.getString(R.string.w_groups))
            ink.text(rv, R.id.w_grp_title, Ink.Role.TEXT2)
            rv.setViewVisibility(R.id.w_grp_div, View.GONE)
            rv.setViewPadding(R.id.w_grp, 0, if (afterRows) Math.round(WidgetAlarms.GROUP_GAP * ctx.resources.displayMetrics.density) else 0, 0, 0)
        } else {
            rv.setViewVisibility(R.id.w_grp_title, View.GONE)
            rv.setViewVisibility(R.id.w_grp_div, View.GONE)
            rv.setViewPadding(R.id.w_grp, 0, 0, 0, 0)
        }
        rv.setTextViewText(R.id.w_grp_name, g.name)
        ink.text(rv, R.id.w_grp_name, if (g.enabled) Ink.Role.TEXT else Ink.Role.TEXT2)
        val count = ctx.resources.getQuantityString(R.plurals.w_grp_count, gi.count, gi.count)
        rv.setTextViewText(R.id.w_grp_sum, if (g.enabled) count else WidgetText.join(ctx, count, ctx.getString(R.string.w_off)))
        ink.text(rv, R.id.w_grp_sum, Ink.Role.TEXT2)
        // 1.1.1 (per-row switch ids): the group's own switch RemoteViews, its own id (see row())
        val swId = WidgetSwitchIds.group(if (inList) -1 else slot)
        val sw = WidgetSwitchIds.view(ctx, swId)
        ink.switchSlot(rv, swId, R.id.w_grp_ring, R.id.w_grp_locked, checked = g.enabled, locked = false,
            desc = ctx.getString(R.string.w_grp_desc, g.name,
                ctx.getString(if (g.enabled) R.string.w_state_on else R.string.w_state_off)), swRv = sw)
        if (!inList) sw.setOnCheckedChangeResponse(swId,
            RemoteViews.RemoteResponse.fromPendingIntent(WidgetIntents.groupToggle(ctx, g.id)))
        rv.removeAllViews(R.id.w_grp_swslot)
        rv.addView(R.id.w_grp_swslot, sw)
        // 1.1.1 R-M1: as in row(): a list item's fill-in response on the item, after the add (API 31/32)
        if (inList) rv.setOnCheckedChangeResponse(swId,
            RemoteViews.RemoteResponse.fromFillInIntent(WidgetIntents.fill(WidgetIntents.OP_GROUP, g.id)))
        return rv
    }

    /** Clock widget alarm line (R2-M4): time 15sp medium + "Mon · Work" 13sp text2; [heightDp] 24-28; tap = edit.
     *  0.2.0 F5 (emulator QA BUG E6): time AND day of the instant that will ring (WidgetText.shown, not labelled: the
     *  line has no state), so an Every-N-hours alarm whose next ring is Mon's 1:00 AM feed reads "1:00 AM  Tomorrow",
     *  never "10:00 PM  Tomorrow", and a snoozed alarm reads its snooze time.
     *  0.2.0 F13: the line's cue whole — F15 (M1) after the ring's day: "21:30  明天·略過今天 · 休假日·QA13-A",
     *  "6:53 AM  Snoozed · Gym" (a snooze has no day) —
     *  in the first form that fits [rowW] dp beside the time (WidgetCues.miniCues / miniLine), else the plain "day ·
     *  label"; TalkBack names the day, time, label and the full cue (WidgetCues.nextDesc, x02f13_row_desc*). */
    fun mini(ctx: Context, ink: Ink, d: WidgetData, v: AlarmView, heightDp: Int, timeSp: Float?, rowW: Float,
             first: Boolean = false): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_mini_row, R.layout.widget_mini_row_sh))
        rv.setViewLayoutHeight(R.id.w_mini, heightDp.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        val shown = WidgetText.shown(v, labelled = false)
        val hm = WidgetText.hm(ctx, shown)
        // 1.1 WA (e.4): the line sits on the Clock's opaque tonal panel: every text on_tonal (the tonal rule); the 6 dp
        // "next" dot (disc) before row 1's time, INVISIBLE (space kept) on the others so the times line up.
        ink.fill(rv, R.id.w_mini_dot, Ink.Role.DISC)
        rv.setViewVisibility(R.id.w_mini_dot, if (first) View.VISIBLE else View.INVISIBLE)
        // F17: every size explicit (WidgetFit.size, DIP) — the time, its AM/PM and the line, as measured below
        putTime(ctx, ink, rv, hm, R.id.w_mini_pre, R.id.w_mini_time,
            R.id.w_mini_post, Ink.Role.ON_TONAL, timeSp ?: MINI_TIME_SP, MINI_MARK_SP)
        WidgetFit.size(ctx, rv, R.id.w_mini_sub, MINI_SUB_SP)
        val at = shown.at
        val day = if (at != null) WidgetText.dayOf(ctx, at, d.today) else ctx.getString(R.string.w_off)
        val label = WidgetText.label(ctx, v)
        val on = d.isOn(v)
        val ring = if (on && at != null) miniRingCues(ctx, v, at) else emptyList()
        val cues = if (on && at != null) WidgetCues.miniCues(ring, WidgetText.stateForms(ctx, d, v),
            WidgetRules.soleCue(v, true, d.groupOff(v)),
            listOf(ctx.getString(R.string.w_skipped), ctx.getString(R.string.w_day_off))) else emptyList()
        val room = rowW - MINI_DOT - miniTimeW(ctx, hm, timeSp ?: MINI_TIME_SP) - MINI_SUB_GAP - FIT_SLACK
        // F18 (HyperOS NIT-1): a pause that ends on the ring's day names that day itself — no day before it
        val named = if (cues.isNotEmpty()) WidgetText.dayNamedForms(ctx, d, v, at) else emptyList()
        val line = WidgetCues.miniLine(cues, ring.isNotEmpty(), day, at?.let { WidgetText.dayShortOf(ctx, it, d.today) },
            label, ctx.getString(R.string.w_sep), room, MINI_SUB_SP, { t, sp -> WidgetFit.width(ctx, t, sp) }, named)
        rv.setTextViewText(R.id.w_mini_sub, line.text)
        ink.text(rv, R.id.w_mini_sub, Ink.Role.ON_TONAL)
        rv.setContentDescription(R.id.w_mini, WidgetCues.nextDesc(ctx.getString(R.string.x02f13_row_desc),
            ctx.getString(R.string.x02f13_row_desc_l), ctx.getString(R.string.x02f13_row_desc_c),
            ctx.getString(R.string.x02f13_row_desc_lc), com.lulabs.wakelu.ui.x02.X02Fmt.obj(ctx, WidgetText.timeFull(ctx, shown)),
            if (at != null) WidgetText.dayOf(ctx, at, d.today, mid = true) else "", label, cues.firstOrNull()))
        rv.setOnClickPendingIntent(R.id.w_mini, WidgetIntents.edit(ctx, v.alarm.id))
        return rv
    }

    /** F13: the mini row's sizes (widget_mini_row.xml / styles_11wa.xml): time 15 sp (W11A.Panel.Time), AM/PM 11 sp
     *  (W11A.Panel.Mark) 3 dp from it, the line 13 sp (W11A.Panel.Line) 8 dp after; 1 dp slack for px rounding.
     *  1.1 WA: every line starts after the dot slot (6 dp dot + 6 dp, INVISIBLE but kept on rows 2-3). */
    private const val MINI_DOT = 12f
    private const val MINI_TIME_SP = 15f
    private const val MINI_MARK_SP = 11f   // 1.1 WA (e.4): 11 sp medium (1.0: 12 regular)
    private const val MINI_MARK_GAP = 3f
    private const val MINI_SUB_SP = 13f
    private const val MINI_SUB_GAP = 8f
    private const val FIT_SLACK = 1f

    /** F13: the dp width of a mini row's time (digits + AM/PM, as putTime draws them). */
    private fun miniTimeW(ctx: Context, hm: WidgetText.Hm, sp: Float): Float =
        WidgetFit.width(ctx, hm.digits, sp, WidgetFit.MEDIUM_NUM) +
            (hm.marker?.let { MINI_MARK_GAP + WidgetFit.width(ctx, it, MINI_MARK_SP, WidgetFit.MEDIUM) } ?: 0f)

    /** F13: "Snoozed" / 「貪睡中」, "Wake-up check" -> "Still up?" when the ring the row shows ([at]) is a snooze / a
     *  wake-up check re-ring (WidgetNext.ringCueForms' rule); the time beside it already says when. Else none. */
    private fun miniRingCues(ctx: Context, v: AlarmView, at: Long): List<String> {
        val n = v.next ?: return emptyList()
        if (n.at != at) return emptyList()
        return when (n.kind) {
            com.lulabs.wakelu.engine.RingKind.SNOOZE -> listOf(ctx.getString(R.string.w_snoozed_x))
            com.lulabs.wakelu.engine.RingKind.WAKE_CHECK ->
                listOf(ctx.getString(R.string.x02a_ch_wake), ctx.getString(R.string.x02_su_title)).distinct()
            else -> emptyList()
        }
    }

    /** The amber "!" badge (R2-M1), shown only when AlarmHealth says some alarm may not ring; tap = Alarm check. */
    fun badge(ctx: Context, ink: Ink, rv: RemoteViews, show: Boolean) {
        rv.setViewVisibility(R.id.w_badge, if (show) View.VISIBLE else View.GONE)
        if (!show) return
        ink.badge(rv)
        rv.setContentDescription(R.id.w_badge, ctx.getString(R.string.w_check_desc))   // app language (B2)
        rv.setOnClickPendingIntent(R.id.w_badge, WidgetIntents.alarmCheck(ctx))
    }

    /** "+": new alarm editor. 1.1 WA (e.3): an on_tonal glyph in its tonal disc (the view's w11a_disc_add
     *  background; only on_tonal on tonal, so not the spec's accent glyph — accent on tonal isn't a measured pair). */
    fun add(ctx: Context, ink: Ink, rv: RemoteViews, id: Int) {
        ink.icon(rv, id, Ink.Role.ON_TONAL)
        ink.backgroundTint(rv, id, Ink.Role.TONAL)
        rv.setContentDescription(id, ctx.getString(R.string.w_add_desc))   // app language (B2)
        rv.setOnClickPendingIntent(id, WidgetIntents.add(ctx))
    }
}
