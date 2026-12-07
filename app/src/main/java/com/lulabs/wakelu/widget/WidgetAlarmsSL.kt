package com.lulabs.wakelu.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.lulabs.wakelu.R

/* Lane D / W2 / W3. Alarms widget: the small (2x2-class) and large (list) layouts. See WidgetAlarms for the size map. */
internal object WidgetAlarmsSL {
    // F19: the list caps (60 items, 12 Groups-block rows) moved to WidgetRules.LIST_MAX_ITEMS / LIST_MAX_GROUPS.

    /** S (R2-S1): 12sp one-line header ("in 2 h 40 m", +N, "+") and compact rows, as many as the height holds (>= 1;
     *  3 at a Pixel 2x2 of 124x135dp: 12 + 22 + 3 x 33 = 133). 0.2 lane W P3 (QA EMU-vc11 E11-S1): a row whose state
     *  is its only cue (WidgetAlarms.soleCue) is time + a state line (40 dp at font 1.0, ~52 at 1.3), so one such row
     *  in the first three leaves room for 2 at 124x135, still 3 at 124x137; "+N" counts the rest. */
    fun small(ctx: Context, d: WidgetData, opts: WidgetOptions, ink: Ink, w: Int, h: Int): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_alarms_s, R.layout.widget_alarms_s_sh))
        ink.background(rv)
        rv.removeAllViews(R.id.w_rows)
        val list = d.shown(opts.showAll)
        if (list.isEmpty()) {
            WidgetAlarms.header(ctx, d, ink, rv, w, 0, small = true)
            WidgetAlarms.empty(ctx, d, ink, rv, w, small = true)   // 1.1 WA: the Add alarm chip is the s add path
            return rv
        }
        rv.setViewVisibility(R.id.w_empty_hint, View.GONE)
        val avail = h - WidgetAlarms.S_PAD_V - WidgetAlarms.headH(ctx, true)
        val line20 = WidgetFit.line(ctx, 20f, WidgetFit.REGULAR_NUM)   // 1.1 WA: the 400 face the compact time is drawn in
        val minRow = Math.max(WidgetAlarms.ROW_S_MIN, Math.ceil(line20 + 6.0).toInt())
        // 0.2 lane W P3: a sole-cue row = the time + an 11 sp state line (WidgetRows.cueLine), no margin between them
        val cueRow = Math.max(minRow, Math.ceil(line20 + WidgetFit.line(ctx, 11f, text = "Ag上").toDouble()).toInt())
        // W4 (R4-N6): compact rows keep 2dp (not 4) between the time and the switch: 12 sp instead of 11 at zh 1.3.
        // F17 (QA-EMU-vc13 bug 5): the switch slot only while every row that may show draws its time whole beside it
        // at the 10 sp floor (pure: WidgetRules.compactSwitch); else no switch, the times get its 48 dp.
        val upTo = list.take(Math.max(1, avail / minRow))
        val sw = WidgetRules.compactSwitch(upTo.map { WidgetRows.timeW10(ctx, it, WidgetAlarms.MARK_S) },
            WidgetAlarms.rowTextW(w, small = true))
        val tw = WidgetAlarms.rowTextW(w, small = true, switch = sw)
        // rows in order while they fit; leftover height spread as before (pure: WidgetRules.compactPlan, App2Test).
        // F7 (R6 M1): a sole-cue row whose state fits in none of the forms it may use (WidgetRows.cueFit null: a one-ring
        // skip never shortens to a bare "Skipped") is planned as a plain row — no empty state line under its time.
        // F17: with no switch an off row says "Off" under its time (its state; nothing else would say it).
        val plan = WidgetRules.compactPlan(avail, minRow, cueRow, WidgetAlarms.ROW_S_MAX,
            list.map { (WidgetAlarms.soleCue(d, it) || (!sw && !d.isOn(it))) && WidgetRows.cueFit(ctx, d, it, tw) != null })
        val n = plan.n
        val ts = WidgetAlarms.timeSp(ctx, list.take(n), 20f, (plan.plainH - 4).toFloat(), tw, markRatio = WidgetAlarms.MARK_S)
        val spec = WidgetRows.Spec(WidgetRows.Kind.COMPACT, plan.plainH, ts, 0f, false, tw, switch = sw).withMark(WidgetAlarms.MARK_S)
        for ((i, v) in list.take(n).withIndex()) rv.addView(R.id.w_rows, WidgetRows.row(ctx, ink, d, v,
            spec.compactRow(if (plan.cue[i]) plan.cueH else plan.plainH, plan.cue[i]), inList = false, slot = i))
        WidgetAlarms.header(ctx, d, ink, rv, w, list.size - n, small = true)
        return rv
    }

    /** L: header + scrolling list: the alarm rows in ring order (W3: one flat list, ListOrder.flat; a row's group is
     *  its tag), then the Groups block (title + one row per group with its switch). Reads only [w], never [h] (F19:
     *  WidgetRules.alarmsList / entryPlan rely on it): the ListView takes whatever height the host gives it.
     *  [items] = the item cap (F19: WidgetRules.LIST_MAX_ITEMS, lowered only by WidgetHost's parcel guard). */
    fun large(ctx: Context, d: WidgetData, opts: WidgetOptions, ink: Ink, w: Int, h: Int,
              items: Int = WidgetRules.LIST_MAX_ITEMS): RemoteViews {
        val rv = RemoteViews(ctx.packageName, ink.layout(R.layout.widget_alarms_l, R.layout.widget_alarms_l_sh))
        ink.background(rv)
        val list = d.shown(opts.showAll)
        val h2 = WidgetAlarms.row2H(ctx)
        val tw = WidgetAlarms.rowTextW(w, small = false)
        val ts = WidgetAlarms.timeSp(ctx, list, 22f, 1000f, tw)
        val spec = WidgetRows.Spec(WidgetRows.Kind.TWO, h2, ts, 0f, w >= WidgetAlarms.LETTERS_MIN_W, tw).withMark(WidgetAlarms.MARK_ROW)
        val b = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(4)
        // cap: every list entry in the size map parcels its own copy of these items (binder limit ~1 MB; F19: one
        // entry per list size, WidgetRules.entryPlan). The Groups block always fits the cap; the rows get the rest.
        val rowCap = WidgetRules.listRows(list.size, d.groups.size, items)
        var rows = 0
        for (v in list) {
            if (rows >= rowCap) break
            b.addItem(v.alarm.id, WidgetRows.row(ctx, ink, d, v, spec, inList = true, slot = -1)); rows++
        }
        val gh = WidgetAlarms.groupH(ctx)
        for ((i, gi) in d.groups.take(WidgetRules.LIST_MAX_GROUPS).withIndex()) {
            b.addItem(-1L - gi.group.id, WidgetRows.groupRow(ctx, ink, gi, inList = true, first = i == 0,
                afterRows = rows > 0, lineH = gh, slot = -1))
        }
        WidgetAlarms.header(ctx, d, ink, rv, w, list.size - rows, small = false)
        rv.setRemoteAdapter(R.id.w_list, b.build())
        rv.setPendingIntentTemplate(R.id.w_list, WidgetIntents.listTemplate(ctx))
        rv.setEmptyView(R.id.w_list, R.id.w_list_empty)
        // QA N19: the header already says "No alarms" / "No alarms on"; the empty view never repeats it.
        when {
            !d.ok -> rv.setTextViewText(R.id.w_list_empty, "")
            d.views.isEmpty() -> {
                rv.setTextViewText(R.id.w_list_empty, ctx.getString(R.string.w_empty_hint))
                rv.setOnClickPendingIntent(R.id.w_list_empty, WidgetIntents.add(ctx))
            }
            else -> {
                rv.setTextViewText(R.id.w_list_empty, WidgetText.openApp(ctx))
                rv.setOnClickPendingIntent(R.id.w_list_empty, WidgetIntents.openApp(ctx))
            }
        }
        ink.text(rv, R.id.w_list_empty, Ink.Role.TEXT2)
        WidgetFit.size(ctx, rv, R.id.w_list_empty, 13f)   // F17 (W.T.Label), DIP
        return rv
    }
}
