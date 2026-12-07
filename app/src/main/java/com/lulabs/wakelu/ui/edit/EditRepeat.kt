package com.lulabs.wakelu.ui.edit

import android.app.DatePickerDialog
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.PickerTheme
import com.lulabs.wakelu.ui.kit.Ui
import java.time.Instant
import java.time.LocalDate

/* Edit screen: repeat card (summary line, calendar, day chips) + the alarm name field (lane C2). */
internal fun EditAlarmActivity.buildRepeatCard(): View {
    val ctx = this
    val card = Ui.card(ctx)
    val head = Ui.hbox(ctx)
    head.setPadding(dp(ctx, 20), dp(ctx, 6), dp(ctx, 8), 0)
    head.minimumHeight = dp(ctx, 56)
    ui.repeatSummary = Ui.text(ctx, "", 15f, R.color.db_text, 500)
    ui.clearDate = Ui.iconButton(ctx, R.drawable.ic_ui_close, getString(R.string.edit_clear_date), R.color.db_text_2) { setDate(null) }
    val cal = Ui.iconButton(ctx, R.drawable.ic_edit_calendar, getString(R.string.edit_pick_date), R.color.db_accent_text) { pickDate() }
    head.addView(ui.repeatSummary, lpm(ctx, 0, Ui.WRAP, weight = 1f))
    head.addView(ui.clearDate, lpm(ctx, dp(ctx, 48), dp(ctx, 48)))
    head.addView(cal, lpm(ctx, dp(ctx, 48), dp(ctx, 48)))
    card.addView(head, lpm(ctx, Ui.MATCH, Ui.WRAP))

    ui.chips = DayChips(ctx)
    ui.chips.setPadding(dp(ctx, 10), 0, dp(ctx, 10), dp(ctx, 8))
    ui.chips.onChanged = { mask ->
        draft = EditLogic.withDays(draft, mask)
        onDraftChanged()
    }
    card.addView(ui.chips, lpm(ctx, Ui.MATCH, Ui.WRAP))
    card.addView(Ui.divider(ctx))

    val e = EditText(ctx)
    e.hint = getString(R.string.edit_label_hint)
    e.setHintTextColor(Ui.color(ctx, R.color.db_text_2))
    e.setTextColor(Ui.color(ctx, R.color.db_text))
    e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
    e.isSingleLine = true
    e.filters = arrayOf(InputFilter.LengthFilter(EditLogic.LABEL_MAX))
    e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    e.imeOptions = EditorInfo.IME_ACTION_DONE
    e.background = null
    e.minHeight = dp(ctx, 56)
    e.setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 20), dp(ctx, 14))
    e.setOnEditorActionListener { v, id, _ ->
        if (id == EditorInfo.IME_ACTION_DONE) {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus(); true
        } else false
    }
    e.setOnFocusChangeListener { _, has -> if (has) ui.picker.commitTyping(false) }
    e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { syncBack() }
    })
    ui.label = e
    card.addView(e, lpm(ctx, Ui.MATCH, Ui.WRAP))
    return card
}

internal fun EditAlarmActivity.setDate(d: LocalDate?) {
    draft = EditLogic.withDate(draft, d)
    ui.chips.setDays(draft.days)
    onDraftChanged()
}

/** Framework DatePickerDialog, today or later; preselects the date, else the next ring's date. */
internal fun EditAlarmActivity.pickDate() {
    ui.picker.commitTyping(true)
    val today = LocalDate.now(zone)
    val next = predict().ring?.occurrence?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    val init = draft.date ?: next ?: today
    val dlg = DatePickerDialog(PickerTheme.wrap(this), { _, y, m, d -> setDate(LocalDate.of(y, m + 1, d)) }, init.year, init.monthValue - 1, init.dayOfMonth)
    dlg.datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
    dlg.show()
}
