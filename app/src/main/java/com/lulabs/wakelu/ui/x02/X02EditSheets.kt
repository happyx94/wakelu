package com.lulabs.wakelu.ui.x02

import android.app.Activity
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.ui.edit.EditLogic
import com.lulabs.wakelu.ui.edit.EditSheet
import com.lulabs.wakelu.ui.kit.Haptics

/*
 * Option sheets for the 0.2 editor rows (lane U draft), same EditSheet look as ui/edit/EditChoices.kt. Each sheet only
 * reports the pick; the caller updates its draft and re-binds its row. The repeat-within-the-day sheet lives in
 * X02RepeatSheet.kt.
 */
object X02EditSheets {
    val WAKE_CHECK_MIN = listOf(0, 3, 5, 10)
    val SUNRISE_MIN = listOf(0, 5, 10, 15, 20, 30)

    /** Wake-up check: Off / 3 / 5 / 10 min after dismiss. Picking closes the sheet. */
    fun wakeCheck(act: Activity, current: Int, onPick: (Int) -> Unit) {
        val sheet = EditSheet(act, act.getString(R.string.x02_wc_title))
        sheet.note(act.getString(R.string.x02_wc_note))
        for (v in EditLogic.withCurrent(WAKE_CHECK_MIN, current)) {
            val title = if (v == 0) act.getString(R.string.edit_off) else act.getString(R.string.x02_wc_value, EditFormat.minutes(act, v))
            sheet.radio(title, null, v == current) { r -> Haptics.tick(r); onPick(v); sheet.dismiss() }
        }
        sheet.note(act.getString(R.string.x02_wc_note_test))
        sheet.show()
    }

    /**
     * Sunrise: Off / 5 / 10 / 15 / 20 / 30 min before. [canShow] = full-screen alarms allowed; when false the sheet
     * says why there would be no sunrise and offers [onFix] (opens the system setting) instead of hiding the choice.
     */
    fun sunrise(act: Activity, current: Int, canShow: Boolean, onFix: (() -> Unit)?, onPick: (Int) -> Unit) {
        val sheet = EditSheet(act, act.getString(R.string.x02_srs_title))
        sheet.note(act.getString(R.string.x02_srs_note))
        if (!canShow) {
            sheet.note(act.getString(R.string.x02_srs_perm_note), R.color.db_warn)
            if (onFix != null) sheet.action(act.getString(R.string.x02_srs_fix), null) { sheet.dismiss(); onFix() }
        }
        for (v in EditLogic.withCurrent(SUNRISE_MIN, current)) {
            val title = if (v == 0) act.getString(R.string.edit_off) else act.getString(R.string.x02_srs_value, EditFormat.minutes(act, v))
            sheet.radio(title, null, v == current) { r -> Haptics.tick(r); onPick(v); sheet.dismiss() }
        }
        sheet.show()
    }
}
