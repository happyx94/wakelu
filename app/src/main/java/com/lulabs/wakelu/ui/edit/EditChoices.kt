package com.lulabs.wakelu.ui.edit

import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui

/* Option sheets (lane C2): snooze, gradual volume, ring again (series), group, discard, delete. */

internal fun showSnoozeSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_snooze))
    var min = if (act.draft.snoozeMin > 0) act.draft.snoozeMin else act.lastSnoozeMin
    var max = act.draft.snoozeMax
    sheet.caption(act.getString(R.string.edit_interval))
    val a = ArrayList<RadioRow>()
    for (v in EditLogic.withCurrent(EditLogic.SNOOZE_INTERVALS, min)) a.add(sheet.radio(EditFormat.minutes(act, v), null, v == min) { r -> sheet.select(a, r); min = v; Haptics.tick(r) })
    sheet.caption(act.getString(R.string.edit_repeat))
    val b = ArrayList<RadioRow>()
    for (v in EditLogic.withCurrent(EditLogic.SNOOZE_REPEATS, max)) b.add(sheet.radio(EditFormat.times(act, v), null, v == max) { r -> sheet.select(b, r); max = v; Haptics.tick(r) })
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_done)) {
        act.lastSnoozeMin = min
        act.draft = act.draft.copy(snoozeMin = min, snoozeMax = max)
        act.bindRows(); act.onDraftChanged(); true
    }
    sheet.show()
}

/** Single choice: tapping an option applies it and closes the sheet. */
internal fun showGradualSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_gradual))
    sheet.note(act.getString(R.string.edit_gradual_note))
    for (v in EditLogic.withCurrent(EditLogic.GRADUAL_SECS, act.draft.gradualSec)) {
        sheet.radio(EditFormat.gradualLine(act, v), null, v == act.draft.gradualSec) {
            act.draft = act.draft.copy(gradualSec = v)
            act.bindRows(); act.onDraftChanged(); sheet.dismiss()
        }
    }
    sheet.show()
}

internal fun showSeriesSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_series))
    sheet.note(act.getString(R.string.edit_series_note))
    val cur = act.draft.series ?: act.lastSeries
    var interval = cur.intervalMin
    var count = cur.count
    sheet.caption(act.getString(R.string.edit_interval))
    val a = ArrayList<RadioRow>()
    for (v in EditLogic.withCurrent(EditLogic.SERIES_INTERVALS, interval)) a.add(sheet.radio(EditFormat.minutes(act, v), null, v == interval) { r -> sheet.select(a, r); interval = v; Haptics.tick(r) })
    sheet.caption(act.getString(R.string.edit_series_times))
    val b = ArrayList<RadioRow>()
    for (v in EditLogic.withCurrent(EditLogic.SERIES_COUNTS, count)) b.add(sheet.radio(act.resources.getQuantityString(R.plurals.edit_more_rings, v, v), null, v == count) { r -> sheet.select(b, r); count = v; Haptics.tick(r) })
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_done)) {
        val s = Series(interval.coerceIn(1, 120), count.coerceIn(1, 10))
        act.lastSeries = s
        act.draft = act.draft.copy(series = s)
        act.bindRows(); act.onDraftChanged(); true
    }
    sheet.show()
}

internal fun showGroupSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_group))
    val pick: (Long) -> Unit = { id ->
        act.pendingGroup = null
        act.draft = act.draft.copy(groupId = id)
        act.bindRows(); act.onDraftChanged(); sheet.dismiss()
    }
    val none = act.pendingGroup == null && act.groups.none { it.id == act.draft.groupId }
    sheet.radio(act.getString(R.string.edit_group_none), null, none) { pick(0L) }
    for (g in act.groups.sortedBy { it.order }) {
        val sub = if (!g.enabled) act.getString(R.string.edit_group_is_off) else null
        sheet.radio(g.name, sub, act.pendingGroup == null && g.id == act.draft.groupId) { pick(g.id) }
    }
    act.pendingGroup?.let { pg -> sheet.radio(pg, act.getString(R.string.edit_group_new_pending), true) { sheet.dismiss() } }
    sheet.divider()
    sheet.action(act.getString(R.string.edit_group_new), null) { sheet.dismiss(); showNewGroupSheet(act) }
    sheet.show()
}

private fun showNewGroupSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_group_new_title))
    val e = EditText(act)
    e.hint = act.getString(R.string.edit_group_name_hint)
    e.setHintTextColor(Ui.color(act, R.color.db_text_2))
    e.setTextColor(Ui.color(act, R.color.db_text))
    e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
    e.isSingleLine = true
    e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    e.imeOptions = EditorInfo.IME_ACTION_DONE
    e.filters = arrayOf(InputFilter.LengthFilter(EditLogic.GROUP_NAME_MAX))
    e.minHeight = dp(act, 56)
    e.background = Ui.round(act, Ui.color(act, R.color.db_surface_2), 16f)
    e.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12))
    act.pendingGroup?.let { e.setText(it) }
    sheet.body.addView(e, lpm(act, Ui.MATCH, Ui.WRAP, 24, 4, 24, 8))
    val apply: () -> Boolean = apply@{
        val name = e.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) { Haptics.reject(e); return@apply false }
        val existing = act.groups.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
        if (existing != null) { act.pendingGroup = null; act.draft = act.draft.copy(groupId = existing.id) }
        else { act.pendingGroup = name; act.draft = act.draft.copy(groupId = 0L) }
        act.bindRows(); act.onDraftChanged(); true
    }
    e.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { if (apply()) sheet.dismiss(); true } else false }
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_group_create)) { apply() }
    sheet.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    sheet.show()
    e.requestFocus()
}

internal fun showDiscard(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_discard_title))
    sheet.note(act.getString(R.string.edit_discard_body))
    sheet.button(act.getString(R.string.edit_keep_editing), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_discard), R.color.db_danger) { act.discardAndClose(); true }
    sheet.show()
}

internal fun confirmDelete(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_delete_title))
    sheet.note(act.getString(R.string.edit_delete_body))
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_delete), R.color.db_danger) { act.deleteNow(); true }
    sheet.show()
}
