package com.lulabs.wakelu.ui.edit

import android.app.DatePickerDialog
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.PickerTheme
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate

/*
 * "This alarm" card (existing repeating alarms; lane C2): Skip next ring (Skip / Undo) and Pause until… (date, Resume).
 * They act at once on the STORED alarm through AlarmRepo, so they are locked (buttons hidden, a note says why) while
 * the alarm is off or the draft has unsaved timing changes (Save would re-arm and clear a skip anyway).
 */
internal fun EditAlarmActivity.buildThisAlarmSection(col: LinearLayout) {
    val ctx = this
    val header = Ui.sectionHeader(ctx, getString(R.string.edit_this_alarm))
    val card = Ui.card(ctx)
    val note = Ui.text(ctx, "", 14f, R.color.db_text_2, 400)
    note.setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 20), 0)
    note.visibility = View.GONE
    card.addView(note, lpm(ctx, Ui.MATCH, Ui.WRAP))

    val skip = Ui.row(ctx, " ", " ")
    val skipBtn = Ui.textButton(ctx, getString(R.string.edit_skip_btn)) { onSkipButton() }
    skip.setTrailing(skipBtn)
    card.addView(skip, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx).also { it.tag = "skipDivider" })

    val pause = Ui.row(ctx, getString(R.string.edit_pause_title), getString(R.string.edit_pause_sub))
    pause.onClick { if (!thisAlarmLocked()) pickPause() }
    val pauseBtn = Ui.textButton(ctx, getString(R.string.edit_resume)) { resumeNow() }
    pause.setTrailing(pauseBtn)
    card.addView(pause, lpm(ctx, Ui.MATCH, Ui.WRAP))

    ui.thisHeader = header; ui.thisCard = card; ui.thisNote = note
    ui.skipRow = skip; ui.skipBtn = skipBtn; ui.pauseRow = pause; ui.pauseBtn = pauseBtn
    col.addView(header, lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 4))
    col.addView(card, lpm(ctx, Ui.MATCH, Ui.WRAP))
}

internal fun EditAlarmActivity.bindThisAlarm() {
    val s = stored ?: return
    val card = ui.thisCard ?: return
    val skip = ui.skipRow ?: return
    val pause = ui.pauseRow ?: return
    val now = System.currentTimeMillis()
    val today = LocalDate.now(zone)
    val group = groups.firstOrNull { it.id == s.groupId }
    val groupOff = group != null && !group.enabled
    val locked = thisAlarmLocked()
    val paused = s.pausedUntil?.takeIf { it.isAfter(today) }
    val showSkip = s.repeating
    val showPause = s.repeating || paused != null
    val vis = if (showSkip || showPause) View.VISIBLE else View.GONE
    card.visibility = vis; ui.thisHeader?.visibility = vis
    if (vis == View.GONE) return

    val note = ui.thisNote!!
    val why = when {
        !s.enabled -> getString(R.string.edit_this_alarm_off)
        locked -> getString(R.string.edit_this_alarm_locked)
        groupOff -> getString(R.string.edit_this_alarm_group_off, group!!.name)
        else -> null
    }
    note.text = why ?: ""
    note.visibility = if (why == null) View.GONE else View.VISIBLE

    skip.visibility = if (showSkip) View.VISIBLE else View.GONE
    card.findViewWithTag<View>("skipDivider")?.visibility = if (showSkip && showPause) View.VISIBLE else View.GONE
    if (showSkip) {
        val skipping = AlarmRepo.skipBlockedAt(s, now)   // 0.2: skipOccurrence or an HOURLY one-ring skipRingAt
        val dd = com.lulabs.wakelu.data.Store.read(this)
        val btn = ui.skipBtn!!
        if (skipping != null) {
            skip.title.text = getString(R.string.edit_skipping_title, X02Fmt.obj(this, Fmt.whenShort(this, skipping, zone, mid = true)))
            val next = safe { com.lulabs.wakelu.data.X02Engine.nextWith(dd, s, group, state, now, zone) }
            skip.setSub(next?.let { getString(R.string.edit_skipping_sub, Fmt.whenShort(this, it.at, zone)) })
            btn.text = getString(R.string.edit_undo)
            btn.visibility = if (locked) View.GONE else View.VISIBLE
        } else {
            val target = if (locked || groupOff) null else safe {
                com.lulabs.wakelu.data.X02Engine.skipPreviewWith(dd, s, group, state, now, zone)?.let { p -> p.skipOccurrence.takeIf { it > 0 } ?: p.skipRingAt }
            }
            skip.title.text = if (target != null && target > 0) getString(R.string.edit_skip_title, X02Fmt.obj(this, Fmt.whenShort(this, target, zone, mid = true)))
            else getString(R.string.edit_skip_title_plain)
            skip.setSub(getString(R.string.edit_skip_sub))
            btn.text = getString(R.string.edit_skip_btn)
            btn.visibility = if (target != null && target > 0) View.VISIBLE else View.GONE
        }
    }

    pause.visibility = if (showPause) View.VISIBLE else View.GONE
    if (paused != null) {
        pause.title.text = getString(R.string.edit_paused_title, Fmt.dateLabel(this, paused, today))
        pause.setSub(getString(R.string.edit_paused_sub))
    } else {
        pause.title.text = getString(R.string.edit_pause_title)
        pause.setSub(getString(R.string.edit_pause_sub))
    }
    ui.pauseBtn?.visibility = if (paused != null && !locked) View.VISIBLE else View.GONE
    pause.isClickable = !locked
    pause.isFocusable = !locked
}

private fun EditAlarmActivity.onSkipButton() {
    val s = stored ?: return
    if (thisAlarmLocked()) return
    val btn: TextView = ui.skipBtn ?: return
    if (AlarmRepo.skipBlockedAt(s, System.currentTimeMillis()) != null) {   // 0.2 ruling (5): Cancel skip, never a 2nd skip
        safe { AlarmRepo.cancelSkip(this, alarmId) }
        Haptics.toggle(btn, false)
        refreshFromStore()
        return
    }
    val ok = safe { AlarmRepo.skipNext(this, alarmId) } ?: false
    refreshFromStore()
    val sk = stored?.let { AlarmRepo.skipBlockedAt(it, 0L) } ?: 0L
    if (ok && sk > 0) { Haptics.toggle(btn, true); toast(getString(R.string.edit_skipped_toast, X02Fmt.obj(this, Fmt.whenShort(this, sk, zone, mid = true)))) }
    else {
        Haptics.reject(btn)
        // R5b M2 / ruling (5): refused because a skip is already pending (race with a widget / notification tap).
        val pend = stored?.let { AlarmRepo.skipBlockedAt(it, System.currentTimeMillis()) }
        toast(if (pend != null) getString(R.string.x02a_already_skipping, X02Fmt.obj(this, Fmt.whenShort(this, pend, zone, mid = true))) else getString(R.string.edit_skip_none))
    }
}

private fun EditAlarmActivity.pickPause() {
    val today = LocalDate.now(zone)
    val init = stored?.pausedUntil?.takeIf { it.isAfter(today) } ?: today.plusDays(7)
    val dlg = DatePickerDialog(PickerTheme.wrap(this), { _, y, m, d ->
        val date = LocalDate.of(y, m + 1, d)
        safe { AlarmRepo.pauseUntil(this, listOf(alarmId), date) }
        refreshFromStore()
        if (stored?.pausedUntil == date) toast(getString(R.string.edit_paused_toast, Fmt.dateLabel(this, date, today)))
    }, init.year, init.monthValue - 1, init.dayOfMonth)
    dlg.datePicker.minDate = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    dlg.show()
}

private fun EditAlarmActivity.resumeNow() {
    if (thisAlarmLocked()) return
    safe { AlarmRepo.pauseUntil(this, listOf(alarmId), null) }
    refreshFromStore()
    if (stored?.pausedUntil == null) toast(getString(R.string.edit_resumed_toast))
}
