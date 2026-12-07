package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.ui.edit.dp
import com.lulabs.wakelu.ui.edit.lpm
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Editor rows for the 0.2 alarm fields (lane U draft), built exactly like ui/edit/EditRows.kt (title + accent value
 * sub-line; switch rows put a 28dp hairline before the OneUiSwitch). Standalone: they take an Activity + callbacks and
 * never touch EditAlarmActivity internals, so Phase B adds them to the edit screen's cards with a few lines:
 *
 *   val rows = X02EditRows(this)
 *   val (r, sw) = rows.skipDaysOff({ startActivity(X02Nav.daysOff(this)) }) { on -> draft = draft.copy(skipDaysOff = on); bind() }
 *   rows.bindSkipDaysOff(r, sw, draft.skipDaysOff, nextSkipMs, reason, zone)        // from X02Host.nextDayOffSkip
 *   val wake = rows.plain(getString(R.string.x02_wc_title)) { X02EditSheets.wakeCheck(this, draft.wakeCheckMin) { … } }
 *   rows.bindWakeCheck(wake, draft.wakeCheckMin)   … same for sunrise / repeat within the day
 */
class X02EditRows(private val act: Activity) {

    /** One UI switch row: row tap = [onRow] (details), switch = [onToggle]. Same build as EditRows.switchRow. */
    fun switchRow(title: String, onRow: () -> Unit, onToggle: (Boolean) -> Unit): Pair<Ui.Row, OneUiSwitch> {
        val ctx = act
        val row = Ui.row(ctx, title, " ", subAccent = true)
        row.onClick { onRow() }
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

    /** Plain value row (title + accent value), like EditRows.plainRow. */
    fun plain(title: String, onRow: () -> Unit): Ui.Row {
        val row = Ui.row(act, title, " ", subAccent = true)
        row.onClick { onRow() }
        return row
    }

    // ------------------------------------------------------------------ Skip days off

    fun skipDaysOff(onRow: () -> Unit, onToggle: (Boolean) -> Unit): Pair<Ui.Row, OneUiSwitch> =
        switchRow(act.getString(R.string.x02_ed_skip_title), onRow, onToggle)

    /** Sub-line: "Next skip: Thu, Nov 26 · Thanksgiving" / "No days off before the next ring" / "Rings on days off". */
    fun bindSkipDaysOff(row: Ui.Row, sw: OneUiSwitch, on: Boolean, nextSkipMs: Long?, reason: String?, zone: ZoneId) {
        if (sw.isChecked != on) sw.setCheckedAnimated(on)
        val text = when {
            !on -> act.getString(R.string.x02_ed_skip_off)
            nextSkipMs == null -> act.getString(R.string.x02_ed_skip_none)
            else -> {
                val today = LocalDate.now(zone)
                val d = X02Fmt.day(act, Instant.ofEpochMilli(nextSkipMs).atZone(zone).toLocalDate(), today)
                act.getString(R.string.x02_next_skip, if (reason.isNullOrBlank()) d else act.getString(R.string.x02_dot, d, reason))
            }
        }
        row.setSub(text, accent = on)
    }

    // ------------------------------------------------------------------ Wake-up check / Sunrise / Repeat within the day

    /** "Off" / "3 minutes after you dismiss". */
    fun bindWakeCheck(row: Ui.Row, min: Int) {
        row.setSub(if (min <= 0) act.getString(R.string.edit_off)
        else act.getString(R.string.x02_wc_value, EditFormat.minutes(act, min)), accent = min > 0)
    }

    /** "Off" / "15 minutes before" / "Needs full-screen permission" (warn colour) when [canShow] is false. */
    fun bindSunrise(row: Ui.Row, min: Int, canShow: Boolean) {
        when {
            min <= 0 -> row.setSub(act.getString(R.string.edit_off), accent = false)
            !canShow -> { row.setSub(act.getString(R.string.x02_srs_needs_perm)); row.sub.setTextColor(Ui.color(act, R.color.db_warn)) }
            else -> row.setSub(act.getString(R.string.x02_srs_value, EditFormat.minutes(act, min)), accent = true)
        }
    }

    /** "Off" / "3 more, every 10 min" / "Every 3 h until 7:00 AM". F4 (QA N1): TalkBack hears an Every-N-hours line in
     *  whole units ("Every 3 h 30 min until 8:30 AM", X02Fmt.repeatWithin a11y) where the row shows "3.5 h". */
    fun bindRepeat(row: Ui.Row, hour: Int, minute: Int, s: Series?) {
        row.setSub(X02Fmt.repeatWithin(act, hour, minute, s), accent = s != null)
        row.sub.contentDescription = if (X02Fmt.speaksHours(s)) X02Fmt.repeatWithin(act, hour, minute, s, a11y = true) else null
    }
}
