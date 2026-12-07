package com.lulabs.wakelu.ui.edit

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.util.Fmt

/* Edit screen layout (lane C2): page skeleton, header with the live countdown + wheel picker, bottom bar, insets. */
internal class EditViews {
    lateinit var root: LinearLayout
    lateinit var scroll: ScrollView
    lateinit var countdown: TextView
    lateinit var subline: TextView
    lateinit var picker: TimeWheelPicker
    lateinit var repeatSummary: TextView
    lateinit var clearDate: View
    lateinit var chips: DayChips
    lateinit var label: EditText
    lateinit var soundRow: Ui.Row
    lateinit var volumeValue: TextView
    lateinit var volume: SeekBar
    lateinit var silentNote: TextView
    lateinit var vibRow: Ui.Row
    lateinit var vibSwitch: OneUiSwitch
    lateinit var snoozeRow: Ui.Row
    lateinit var snoozeSwitch: OneUiSwitch
    lateinit var gradualRow: Ui.Row
    lateinit var seriesRow: Ui.Row
    lateinit var seriesSwitch: OneUiSwitch
    lateinit var groupRow: Ui.Row
    var thisHeader: View? = null
    var thisCard: LinearLayout? = null
    var thisNote: TextView? = null
    var skipRow: Ui.Row? = null
    var skipBtn: TextView? = null
    var pauseRow: Ui.Row? = null
    var pauseBtn: TextView? = null
    lateinit var saveBtn: TextView
}

internal fun dp(ctx: Context, v: Int): Int = Ui.dp(ctx, v)

/** LinearLayout params with dp margins. */
internal fun lpm(ctx: Context, w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(ctx, l), dp(ctx, t), dp(ctx, r), dp(ctx, b)) }

internal fun EditAlarmActivity.buildScreen(): View {
    val ctx = this
    val root = Ui.vbox(ctx)
    root.setBackgroundColor(Ui.color(ctx, R.color.db_bg))
    val scroll = ScrollView(ctx)
    scroll.isFillViewport = true
    scroll.isVerticalScrollBarEnabled = false
    val col = Ui.vbox(ctx)
    col.setPadding(dp(ctx, 12), 0, dp(ctx, 12), dp(ctx, 28))
    scroll.addView(col, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    root.addView(scroll, lpm(ctx, Ui.MATCH, 0, weight = 1f))
    ui.root = root; ui.scroll = scroll

    // Top row: only the ⋮ menu (existing alarms). The window title ("Edit alarm") is what TalkBack announces.
    val top = Ui.hbox(ctx)
    top.gravity = Gravity.CENTER_VERTICAL or Gravity.END
    if (!isNew) top.addView(Ui.iconButton(ctx, R.drawable.ic_ui_more, getString(R.string.edit_more), R.color.db_text) { v -> showMoreMenu(v) },
        lpm(ctx, dp(ctx, 48), dp(ctx, 48)))
    col.addView(top, lpm(ctx, Ui.MATCH, dp(ctx, 52)))

    // Header (~40% of the screen): live countdown, series/skip/pause line, the wheels.
    val header = Ui.vbox(ctx)
    header.gravity = Gravity.CENTER
    header.minimumHeight = Math.max(0, (resources.displayMetrics.heightPixels * 0.40f).toInt() - dp(ctx, 52))
    ui.countdown = Ui.text(ctx, "", 18f, R.color.db_text, 500).apply { gravity = Gravity.CENTER }
    ui.subline = Ui.text(ctx, "", 14f, R.color.db_text_2, 400).apply { gravity = Gravity.CENTER; visibility = View.GONE }
    ui.picker = TimeWheelPicker(ctx, Fmt.is24(ctx), Fmt.amPmFirst(ctx))
    header.addView(ui.countdown, lpm(ctx, Ui.MATCH, Ui.WRAP, 8, 0, 8, 0))
    header.addView(ui.subline, lpm(ctx, Ui.MATCH, Ui.WRAP, 8, 4, 8, 0))
    // Wakelu Link 0.3 (phase B): "Changed by <agent> · 9:12 AM" while this alarm's newest applied change is an
    // agent's, not undone, and still in place (decided from the change log; gone after the owner's next edit).
    stored?.let { s -> com.lulabs.wakelu.ui.link.LinkUi.changedByLine(ctx, s, com.lulabs.wakelu.data.ChangeStore.read(ctx))?.let { line ->
        header.addView(Ui.text(ctx, line, 13f, R.color.db_text_2).apply { gravity = Gravity.CENTER },
            lpm(ctx, Ui.MATCH, Ui.WRAP, 8, 4, 8, 0)) } }
    header.addView(ui.picker, lpm(ctx, Ui.WRAP, Ui.WRAP, 0, 10, 0, 6).apply { gravity = Gravity.CENTER_HORIZONTAL })
    col.addView(header, lpm(ctx, Ui.MATCH, Ui.WRAP))

    col.addView(buildRepeatCard(), lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 8))
    col.addView(buildSoundCard(), lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 12))
    col.addView(buildRingCard(), lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 12))
    col.addView(buildGroupCard(), lpm(ctx, Ui.MATCH, Ui.WRAP, 0, 12))
    if (!isNew) buildThisAlarmSection(col)

    root.addView(Ui.divider(ctx, 0, 0))
    root.addView(buildBottomBar(), lpm(ctx, Ui.MATCH, Ui.WRAP))
    applyInsets(root)

    ui.picker.setTime(draft.hour, draft.minute, animate = false)
    ui.picker.onTimeChanged = { h, m ->
        if (h != draft.hour || m != draft.minute) { draft = draft.copy(hour = h, minute = m); onDraftChanged() }
    }
    return root
}

/** Status bar + cutout on top, max(navigation bar, keyboard) at the bottom: the bar and the label stay above the IME. */
private fun applyInsets(root: View) {
    root.setOnApplyWindowInsetsListener { v, insets ->
        val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime())
        v.setPadding(sys.left, sys.top, sys.right, Math.max(sys.bottom, ime.bottom))
        WindowInsets.CONSUMED
    }
    root.requestApplyInsets()
}

private fun EditAlarmActivity.buildBottomBar(): View {
    val ctx = this
    val bar = Ui.hbox(ctx)
    bar.setBackgroundColor(Ui.color(ctx, R.color.db_bg))
    bar.setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 4))
    val cancel = Ui.textButton(ctx, getString(R.string.edit_cancel)) { attemptClose() }
    cancel.setTextColor(Ui.color(ctx, R.color.db_text))
    cancel.textSize = 17f
    val sep = View(ctx).apply { setBackgroundColor(Ui.color(ctx, R.color.db_divider)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    val save = Ui.textButton(ctx, getString(R.string.edit_save)) { save() }
    save.setTextColor(Ui.color(ctx, R.color.db_accent_text))
    save.textSize = 17f
    ui.saveBtn = save
    bar.addView(cancel, lpm(ctx, 0, dp(ctx, 56), weight = 1f))
    bar.addView(sep, lpm(ctx, Math.max(1, dp(ctx, 1)), dp(ctx, 20)))
    bar.addView(save, lpm(ctx, 0, dp(ctx, 56), weight = 1f))
    return bar
}

private fun EditAlarmActivity.showMoreMenu(anchor: View) {
    val pm = PopupMenu(this, anchor, Gravity.END)
    pm.menu.add(0, 1, 0, getString(R.string.edit_delete))
    pm.setOnMenuItemClickListener { if (it.itemId == 1) { confirmDelete(this); true } else false }
    pm.show()
}
