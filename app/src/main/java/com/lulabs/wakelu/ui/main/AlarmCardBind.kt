package com.lulabs.wakelu.ui.main

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.ZoneId

/** Binds an AlarmView into an [AlarmCard] (in place: the switch animates when its state changed elsewhere).
 *  [tagged] (sort "next ring", lane A3 / R4-S4): the card isn't under its group header, so a grouped card shows its
 *  group as a tag at the start of its sub-line — 「測試群組·今天」 / "Weekend · Tomorrow" (a repeating card, whose days
 *  are the weekday strip, shows the tag alone). The tag is medium weight in the primary text colour (the widget tag's
 *  rule after R4-N10), the rest of the line stays secondary; an off card dims both. */
fun AlarmCard.bind(v: AlarmView, now: Long, newMode: ListMode, selected: Boolean, canUp: Boolean = false, canDown: Boolean = false,
                   tagged: Boolean = false) {
    val ctx = context
    val a = v.alarm
    alarmId = a.id
    mode = newMode
    val groupOff = v.group?.enabled == false
    dim = !a.enabled || groupOff
    // lane A3: on a SELECTED off card (db_selected fill) the greys use db_text_2 — db_text_off there is only 4.00:1 light
    // / 4.11:1 dark (< 4.5 for the 14-17sp texts); db_text_2 there is 5.46:1 / 6.53:1 and still reads dimmer than db_text.
    val isSel = newMode == ListMode.SELECT && selected
    val greyId = if (isSel) R.color.db_text_2 else R.color.db_text_off
    val mainC = Ui.color(ctx, if (dim) greyId else R.color.db_text)
    val secondC = Ui.color(ctx, if (dim) greyId else R.color.db_text_2)
    val sep = ctx.getString(R.string.ui_a11y_sep)

    // time — 0.2.0 F5 (emulator QA BUG E6): the time of the instant the card's day names (DisplayRules.shown, THE row
    // time rule; labelled: the pill names a pending snooze / wake-up check). An Every-N-hours alarm shows its next
    // feed ("1:00 AM · Tomorrow", read with its "Every 3 h until 7:00 AM" line), never the night's 10:00 PM start
    // with the feed's day; an off card shows the set time.
    val zone = ZoneId.systemDefault()
    val shown = DisplayRules.shown(a, if (a.enabled && !groupOff) v.next else null, now, zone)
    time.text = Fmt.time(ctx, shown.hour, shown.minute)
    val ap = Fmt.amPm(ctx, shown.hour)
    val first = Fmt.amPmFirst(ctx)
    ampmBefore.text = ap; ampmAfter.text = ap
    ampmBefore.visibility = if (ap != null && first) View.VISIBLE else View.GONE
    ampmAfter.visibility = if (ap != null && !first) View.VISIBLE else View.GONE
    time.setTextColor(mainC); ampmBefore.setTextColor(mainC); ampmAfter.setTextColor(mainC)

    // label
    label.text = a.label
    label.visibility = if (a.label.isBlank()) View.GONE else View.VISIBLE
    label.setTextColor(secondC)

    // repeat: weekday strip for repeating alarms, the date line for one-offs (+ the group tag when [tagged])
    // F5: a one-off's date line is the day of the instant the card's time shows (Fmt.rowDays)
    val occ = v.next?.occurrence
    val summary = Fmt.rowDays(ctx, a, occ, shown, zone, now)
    // the days word only counts as "already said" when the card shows it as text (one-offs); a repeating card shows its
    // days as the weekday strip, so its tag stays (the widget's rule: groupTag(.., daysShown))
    val tag = if (tagged) ListModel.tagFor(v.group?.name, a.label, if (a.repeating) "" else summary) else null
    val tagC = Ui.color(ctx, if (dim) greyId else R.color.db_text)
    if (a.repeating) {
        strip.visibility = View.VISIBLE
        strip.set(a.days, LocalDate.now(zone).dayOfWeek, Fmt.weekOrder(ctx), ctx.resources.getStringArray(R.array.fmt_day_letters).toList(), !dim, isSel)
        repeat.visibility = if (tag != null) View.VISIBLE else View.GONE
        if (tag != null) repeat.text = tagLine(tag, tagC, null)
    } else {
        strip.visibility = View.GONE
        repeat.visibility = View.VISIBLE
        repeat.text = if (tag != null) tagLine(tag, tagC, summary) else summary
    }
    repeat.setTextColor(secondC)

    // series
    val s = a.series
    if (s != null) { series.visibility = View.VISIBLE; series.text = com.lulabs.wakelu.ui.X02Rows.seriesLine(ctx, v); series.setTextColor(secondC) }   // 0.2: HOURLY real last ring
    else series.visibility = View.GONE

    // state pill
    val skipped = v.skipped
    val paused = v.pausedUntil
    // Emulator QA B6: a snoozed alarm shows it on its card, with a one-tap "Dismiss now" (same path as the
    // snoozed notification's action).
    val snoozeRing = v.next?.takeIf { it.kind == com.lulabs.wakelu.engine.RingKind.SNOOZE && it.at > now && a.enabled }
    // R5 N5: a pending wake-up check — the card's next ring is the re-ring, so say so (display only, like the widget's
    // w_wake_check state; the Still-up screen / notification is where the user answers).
    val wakeRing = v.next?.takeIf { it.kind == com.lulabs.wakelu.engine.RingKind.WAKE_CHECK && it.at > now && a.enabled }
    var stateText: String? = null
    when {
        snoozeRing != null -> {
            // F15 (R6-delta S1): zh 「貪睡至上午 6:53」 / 「貪睡至 06:53」 (no word space; X02Fmt.obj keeps it before digits)
            stateText = ctx.getString(R.string.main_snoozed, X02Fmt.obj(ctx, Fmt.timeFull(ctx, snoozeRing.at, zone)))
            val act = ctx.getString(R.string.notif_action_dismiss_now)
            badge.text = boldTail(stateText, act)
            val at = snoozeRing.at
            badgeAction = { com.lulabs.wakelu.data.AlarmRepo.dismissUpcoming(ctx, alarmId, at,
                onlyKind = com.lulabs.wakelu.engine.RingKind.SNOOZE) }   // a snooze only (SPEC §8 second amendment)
            Ui.a11yActions(badge, click = act)
        }
        wakeRing != null -> {
            stateText = ctx.getString(R.string.x02f_wake_check, Fmt.timeFull(ctx, wakeRing.at, zone))
            badge.text = stateText
            badgeAction = null
            Ui.a11yActions(badge)   // no tap action (clears a snooze card's "Dismiss now" on rebind)
        }
        v.skipRing != null && a.enabled -> {   // 0.2: HOURLY one-ring skip; ruling (5) Undo = cancel skip
            // F7 (R6 M1 / S2): the widget's own text — zh 「略過下午 10:00」 / 「略過 22:00」 (no space after the verb)
            stateText = com.lulabs.wakelu.widget.WidgetText.skipsRing(ctx, v.skipRing)
            badge.text = boldTail(stateText, ctx.getString(R.string.ui_undo))
            badgeAction = { cb.onUndoSkip(alarmId) }
            Ui.a11yActions(badge, click = ctx.getString(R.string.ui_undo))
        }
        skipped != null && a.enabled -> {
            stateText = ctx.getString(R.string.main_skipping, X02Fmt.obj(ctx, Fmt.whenShort(ctx, skipped, zone, mid = true)))
            badge.text = boldTail(stateText, ctx.getString(R.string.ui_undo))
            badgeAction = { cb.onUndoSkip(alarmId) }
            Ui.a11yActions(badge, click = ctx.getString(R.string.ui_undo))
        }
        paused != null -> {
            stateText = ctx.getString(R.string.main_paused, Fmt.dateShort(ctx, paused))
            badge.text = boldTail(stateText, ctx.getString(R.string.ui_resume))
            badgeAction = { cb.onResume(alarmId) }
            Ui.a11yActions(badge, click = ctx.getString(R.string.ui_resume))
        }
        v.dayOffSkip != null && a.enabled && !groupOff -> {   // 0.2: "Skips Thu · day off" (info only; Days off decides)
            // F7 (R6 S1 / U1): the day only, the widget's day word ("Skips tomorrow · day off" / 「略過明天 · 休假日」,
            // "Skips Nov 26 · day off") — only repeating alarms skip days off, so a time would just repeat the big time.
            stateText = ctx.getString(R.string.x02a_skips_day_off,
                com.lulabs.wakelu.widget.WidgetText.offDayOf(ctx, v.dayOffSkip, LocalDate.now(zone)))
            badge.text = stateText
            badgeAction = null
        }
        else -> badgeAction = null
    }
    badge.visibility = if (stateText != null) View.VISIBLE else View.GONE
    badge.contentDescription = stateText
    badge.isEnabled = newMode == ListMode.NORMAL

    // mode
    check.visibility = if (newMode == ListMode.SELECT) View.VISIBLE else View.GONE
    check.isChecked = selected
    sw.visibility = if (newMode == ListMode.NORMAL) View.VISIBLE else View.GONE
    reorder.visibility = if (newMode == ListMode.REORDER) View.VISIBLE else View.GONE
    up.isEnabled = canUp; up.alpha = if (canUp) 1f else 0.3f
    down.isEnabled = canDown; down.alpha = if (canDown) 1f else 0.3f
    sw.isEnabled = !groupOff
    // 0.1.1 (QA N28, matches the widget row): an alarm in a group that is off never shows its switch ON — shown off +
    // disabled; its own enabled flag is kept and the switch comes back on when the group is switched on again.
    val shownOn = a.enabled && !groupOff
    if (sw.isChecked != shownOn) { if (isAttachedToWindow) sw.setCheckedAnimated(shownOn) else sw.isChecked = shownOn }
    setSelectedLook(newMode == ListMode.SELECT && selected)

    // TalkBack
    val tFull = Fmt.timeFull(ctx, shown.hour, shown.minute)   // F5: the time the card shows
    val swParts = arrayListOf(tFull, summary)
    if (a.label.isNotBlank()) swParts.add(a.label)
    sw.contentDescription = swParts.joinToString(sep)
    check.contentDescription = sw.contentDescription
    val parts = arrayListOf(tFull)
    if (a.label.isNotBlank()) parts.add(a.label)
    // sort "next ring": the card isn't under its group header, so TalkBack names the group (even when the visual tag is
    // left out because it repeats the days word); not when the label already is the group's name.
    val gName = v.group?.name?.trim().orEmpty()
    if (tagged && gName.isNotEmpty() && !gName.equals(a.label.trim(), ignoreCase = true)) parts.add(ctx.getString(R.string.main_card_group_a11y, gName))
    parts.add(summary)
    // F4 (emulator QA N1): an Every-N-hours series is spoken like its visible row line ("Every 3 h until 7:00 AM"),
    // never "then 3 more, every 180 min"; a "then every N min" series keeps Fmt.seriesLine.
    if (s != null) parts.add(if (X02Fmt.speaksHours(s)) com.lulabs.wakelu.ui.X02Rows.seriesLine(ctx, v, a11y = true) else Fmt.seriesLine(ctx, s))
    if (stateText != null) parts.add(stateText)
    val nx = v.next
    if (dim) parts.add(ctx.getString(R.string.main_a11y_off)) else if (nx != null) parts.add(Fmt.until(ctx, nx.at - now))
    contentDescription = parts.joinToString(sep)
    val sel = ctx.getString(R.string.main_card_a11y_long)
    when (newMode) {
        ListMode.NORMAL -> Ui.a11yActions(this, click = ctx.getString(R.string.main_card_a11y_click), longClick = sel)
        ListMode.SELECT -> Ui.a11yActions(this, click = sel)
        ListMode.REORDER -> Ui.a11yActions(this)
    }
}

/** "Weekend · Tomorrow" / 「測試群組·今天」 (or the tag alone when [rest] is null): the tag in medium weight and [tagColor];
 *  the rest keeps the TextView's own (secondary) colour. The separator is main_tag_sep (" · " en, "·" zh). */
private fun AlarmCard.tagLine(tag: String, tagColor: Int, rest: String?): CharSequence {
    val sb = SpannableStringBuilder(tag)
    sb.setSpan(ForegroundColorSpan(tagColor), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    sb.setSpan(TypefaceSpan(Ui.font(500)), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    if (!rest.isNullOrEmpty()) sb.append(context.getString(R.string.main_tag_sep)).append(rest)
    return sb
}
