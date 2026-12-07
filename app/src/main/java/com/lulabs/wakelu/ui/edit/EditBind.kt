package com.lulabs.wakelu.ui.edit

import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate

/* Edit screen binding (lane C2): live countdown + summaries after every change. */

/** Any draft change: countdown/summary lines, the "This alarm" card's lock state, predictive back. Fix lane F2 (BUG E1):
 *  plus the Skip days off row, so day chips / date / time changes show or hide it live (no bindRows on those paths). */
internal fun EditAlarmActivity.onDraftChanged() {
    bindX02Skip()
    bindLive()
    bindThisAlarm()
    syncBack()
}

/** Everything from the draft (after onCreate, restore, or a refresh from storage). */
internal fun EditAlarmActivity.bindAll() {
    if (ui.picker.hour24 != draft.hour || ui.picker.minute != draft.minute) ui.picker.setTime(draft.hour, draft.minute, animate = false)
    ui.chips.setDays(draft.days)
    bindRows()
    bindLive()
    bindThisAlarm()
    syncBack()
}

/** "Alarm in 6 hours 12 minutes" (engine's next ring for the draft), series/pause/skip line, repeat summary. */
internal fun EditAlarmActivity.bindLive() {
    val now = System.currentTimeMillis()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val p = predict()
    val ring = p.ring
    val warn = Ui.color(this, R.color.db_warn)
    val text = Ui.color(this, R.color.db_text)
    val off = p.groupOff
    when {
        off != null -> { ui.countdown.text = getString(R.string.edit_group_off_line, off.name); ui.countdown.setTextColor(warn) }
        ring != null -> { ui.countdown.text = Fmt.untilLong(this, ring.at - now); ui.countdown.setTextColor(text) }
        p.computed && !p.keepsRing -> { ui.countdown.text = getString(R.string.edit_wont_ring_short); ui.countdown.setTextColor(warn) }
        else -> { ui.countdown.text = ""; ui.countdown.setTextColor(text) }
    }

    val lines = ArrayList<String>()
    val mainOcc = ring?.takeIf { it.kind != RingKind.SNOOZE }?.occurrence
    EditFormat.seriesSummary(this, draft, mainOcc, zone)?.let { lines.add(it) }
    val timingSame = !EditLogic.timingChanged(original, draft)
    draft.pausedUntil?.takeIf { it.isAfter(today) }?.let { lines.add(getString(R.string.edit_paused_title, Fmt.dateLabel(this, it, today))) }
    if (timingSame) draft.skipOccurrence.takeIf { it > now }?.let { lines.add(getString(R.string.edit_skipping_title, X02Fmt.obj(this, Fmt.whenShort(this, it, zone, mid = true)))) }
    // F11 (QA HyperOS vc13 NIT-3): an Every-N-hours alarm's skipped ring, in the list's words (「略過 06:00」)
    X02EditRules.headerSkipRing(timingSame, draft.skipRingAt, now)?.let { lines.add(com.lulabs.wakelu.widget.WidgetText.skipsRing(this, it)) }
    ui.subline.text = lines.joinToString("\n")
    ui.subline.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE

    // vc10 (QA V9-S1): the date row shows what Save will store (EditLogic.dateForTimingEdit, as toSave() applies it), so
    // an earlier h:mm on a kept dated-today one-off reads 「明天」 / "Tomorrow" before Save, not today. Display only: the
    // draft keeps its date, so moving the time back later today shows today again.
    val shown = EditLogic.dateForTimingEdit(original, draft, now, zone)
    ui.repeatSummary.text = EditFormat.repeatLine(this, shown, ring?.occurrence, zone, now)
    ui.clearDate.visibility = if (shown.date != null) View.VISIBLE else View.GONE
}
