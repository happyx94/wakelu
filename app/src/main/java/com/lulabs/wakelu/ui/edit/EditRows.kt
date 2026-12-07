package com.lulabs.wakelu.ui.edit

import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.View
import android.widget.SeekBar
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.TonePreview
import com.lulabs.wakelu.alarm.Vibes
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui

/* Edit screen cards of rows (lane C2): sound / volume / vibration, snooze / gradual / ring again, group. */

/** One UI row with a value sub-line (accent) and, after a hairline, a switch. Row tap = details, switch = on/off. */
private fun EditAlarmActivity.switchRow(title: String, onRow: () -> Unit, onToggle: (Boolean) -> Unit): Pair<Ui.Row, OneUiSwitch> {
    val ctx = this
    val row = Ui.row(ctx, title, " ", subAccent = true)
    row.onClick { ui.picker.commitTyping(true); onRow() }
    val sw = OneUiSwitch(ctx)
    sw.contentDescription = title
    sw.onUserToggle = { _, on -> onToggle(on) }
    val box = Ui.hbox(ctx)
    val bar = View(ctx).apply { setBackgroundColor(Ui.color(ctx, R.color.db_divider)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    box.addView(bar, lpm(ctx, Math.max(1, dp(ctx, 1)), dp(ctx, 28), 0, 0, 4, 0))
    box.addView(sw)
    row.setTrailing(box)
    return Pair(row, sw)
}

private fun EditAlarmActivity.plainRow(title: String, onRow: () -> Unit): Ui.Row {
    val row = Ui.row(this, title, " ", subAccent = true)
    row.onClick { ui.picker.commitTyping(true); onRow() }
    return row
}

internal fun EditAlarmActivity.buildSoundCard(): View {
    val ctx = this
    val card = Ui.card(ctx)
    ui.soundRow = plainRow(getString(R.string.edit_sound)) { showSoundSheet(this) }
    card.addView(ui.soundRow, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx))

    val vol = Ui.vbox(ctx)
    vol.setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 16), dp(ctx, 10))
    vol.clipToPadding = false   // HyperOS QA vc3 V3-N1: the slider sits in the padding (−12 dp), so its thumb at 0 % was cut flat
    val head = Ui.hbox(ctx)
    head.addView(Ui.text(ctx, getString(R.string.edit_volume), 17f, R.color.db_text, 400).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
        lpm(ctx, 0, Ui.WRAP, weight = 1f))
    ui.volumeValue = Ui.text(ctx, "", 14f, R.color.db_accent_text, 500).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    head.addView(ui.volumeValue, lpm(ctx, Ui.WRAP, Ui.WRAP, 8, 0, 4, 0))
    vol.addView(head, lpm(ctx, Ui.MATCH, Ui.WRAP))
    val sb = SeekBar(ctx)
    sb.max = 100; sb.min = 0
    val accent = ColorStateList.valueOf(Ui.color(ctx, R.color.db_accent))
    sb.progressTintList = accent; sb.thumbTintList = accent
    sb.progressBackgroundTintList = ColorStateList.valueOf(Ui.color(ctx, R.color.db_switch_off))
    sb.contentDescription = getString(R.string.edit_volume)
    sb.minimumHeight = dp(ctx, 48)
    sb.setOnSeekBarChangeListener(VolumeListener(this))
    ui.volume = sb
    vol.addView(sb, lpm(ctx, Ui.MATCH, dp(ctx, 48), -12, 0, -8, 0))
    ui.silentNote = Ui.text(ctx, getString(R.string.edit_volume_silent), 14f, R.color.db_warn, 500).apply { visibility = View.GONE }
    vol.addView(ui.silentNote, lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 2, 0, 4))
    card.addView(vol, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx))

    val (vr, vs) = switchRow(getString(R.string.edit_vibration), { showVibrationSheet(this) }) { on ->
        draft = draft.copy(vibrate = on); bindRows(); onDraftChanged()
        if (on) safe { TonePreview.vibrate(this, draft.vibrationPattern) }
    }
    ui.vibRow = vr; ui.vibSwitch = vs
    card.addView(vr, lpm(ctx, Ui.MATCH, Ui.WRAP))
    return card
}

internal fun EditAlarmActivity.buildRingCard(): View {
    val ctx = this
    val card = Ui.card(ctx)
    val (sr, ss) = switchRow(getString(R.string.edit_snooze), { showSnoozeSheet(this) }) { on ->
        draft = if (on) draft.copy(snoozeMin = lastSnoozeMin) else { lastSnoozeMin = draft.snoozeMin.takeIf { it > 0 } ?: lastSnoozeMin; draft.copy(snoozeMin = 0) }
        bindRows(); onDraftChanged()
    }
    ui.snoozeRow = sr; ui.snoozeSwitch = ss
    card.addView(sr, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx))
    ui.gradualRow = plainRow(getString(R.string.edit_gradual)) { showGradualSheet(this) }
    card.addView(ui.gradualRow, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx))
    val (rr, rs) = switchRow(getString(R.string.edit_series), { showSeriesSheet(this) }) { on ->
        draft = if (on) draft.copy(series = lastSeries) else { draft.series?.let { lastSeries = it }; draft.copy(series = null) }
        bindRows(); onDraftChanged()
    }
    ui.seriesRow = rr; ui.seriesSwitch = rs
    // 0.2 (lane A): "Repeat within the day" replaces this row (same Alarm.series); rr stays built for bindRows.
    addX02Rows(card)
    return card
}

internal fun EditAlarmActivity.buildGroupCard(): View {
    val card = Ui.card(this)
    ui.groupRow = plainRow(getString(R.string.edit_group)) { showGroupSheet(this) }
    card.addView(ui.groupRow, lpm(this, Ui.MATCH, Ui.WRAP))
    return card
}

/** Value lines + switch states for every row (programmatic: never calls onUserToggle). */
internal fun EditAlarmActivity.bindRows() {
    val a = draft
    ui.soundRow.setSub(EditFormat.soundName(this, a.sound), accent = true)
    bindVolume()
    ui.vibSwitch.isChecked = a.vibrate
    ui.vibRow.setSub(if (a.vibrate) getString(Vibes.nameRes.getOrElse(a.vibrationPattern) { Vibes.nameRes[0] }) else getString(R.string.edit_off), accent = a.vibrate)
    ui.snoozeSwitch.isChecked = a.snoozeMin > 0
    ui.snoozeRow.setSub(EditFormat.snoozeLine(this, a), accent = a.snoozeMin > 0)
    ui.gradualRow.setSub(EditFormat.gradualLine(this, a.gradualSec), accent = a.gradualSec > 0)
    ui.seriesSwitch.isChecked = a.series != null
    ui.seriesRow.setSub(EditFormat.seriesValue(this, a.series), accent = a.series != null)
    val pg = pendingGroup
    val g = groups.firstOrNull { it.id == a.groupId }
    ui.groupRow.setSub(when {
        pg != null -> getString(R.string.edit_group_new_sub, pg)
        g == null -> getString(R.string.edit_group_none)
        !g.enabled -> getString(R.string.edit_group_off_sub, g.name)
        else -> g.name
    }, accent = pg != null || (g != null && g.enabled))
    bindX02Rows()   // 0.2
}

internal fun EditAlarmActivity.bindVolume() {
    val v = draft.volume.coerceIn(0, 100)
    if (ui.volume.progress != v) ui.volume.progress = v
    ui.volumeValue.text = getString(R.string.edit_volume_value, v)
    ui.volume.stateDescription = getString(R.string.edit_volume_value, v)
    ui.silentNote.visibility = if (v == 0) View.VISIBLE else View.GONE
}

/** Volume slider: one preview starts when the value first changes (> 0), its gain follows the thumb live
 *  (TonePreview.setVolume), stops 1.5 s after release. Volume 0 stops the preview; moving back up restarts it.
 *  1.0 FXB (OBS-18-1): a drag that starts DOWNWARD plays nothing while moving (VolumePreviewRule); on release at > 0
 *  one short preview plays at the final level. */
private class VolumeListener(private val act: EditAlarmActivity) : SeekBar.OnSeekBarChangeListener {
    private var dragging = false
    private var playing = false
    private var startP = -1
    private var deferred = false
    private val stopper = Runnable { playing = false; act.stopPreview() }

    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
        if (!fromUser) return
        act.draft = act.draft.copy(volume = p)
        act.bindVolume(); act.onDraftChanged()
        preview(p)
    }

    // HyperOS QA R-S1: no preview on touch-down (it played the OLD value, e.g. 70 %, before the thumb moved, so the
    // slider couldn't be taken to 0 silently). The preview starts only once the value actually changes, and only > 0.
    override fun onStartTrackingTouch(sb: SeekBar) {
        dragging = true; startP = sb.progress; deferred = false; act.handler.removeCallbacks(stopper)
    }
    override fun onStopTrackingTouch(sb: SeekBar) {
        dragging = false
        val p = sb.progress
        if (VolumePreviewRule.startOnRelease(deferred, p, playing)) { act.safe { TonePreview.start(act, act.draft.sound, p) }; playing = true }
        startP = -1; deferred = false
        act.handler.removeCallbacks(stopper); act.handler.postDelayed(stopper, 1500)
    }

    private fun preview(p: Int) {
        if (p <= 0) { playing = false; act.stopPreview(); return }
        if (playing) act.safe { TonePreview.setVolume(p) }
        else if (VolumePreviewRule.startNow(dragging, startP, p, playing)) { act.safe { TonePreview.start(act, act.draft.sound, p) }; playing = true }
        else deferred = true   // heading down: wait for the release
        if (!dragging) { act.handler.removeCallbacks(stopper); act.handler.postDelayed(stopper, 1500) }
    }
}
