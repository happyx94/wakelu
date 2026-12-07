package com.lulabs.wakelu.ui.kit

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/*
 * Haptics (lane C1 kit). All calls respect the system "Touch feedback" setting (performHapticFeedback default flags).
 *  - toggle(view, on): every switch flip. API 34+: TOGGLE_ON / TOGGLE_OFF; below: CLOCK_TICK / KEYBOARD_TAP.
 *  - tick(view): wheel/picker steps, slider detents (CLOCK_TICK; API 34+ SEGMENT_FREQUENT_TICK is too faint on Samsung).
 *  - confirm(view) / reject(view): save done / blocked action (CONFIRM / REJECT, API 30+).
 *  - longPress(view): entering selection mode.
 */
object Haptics {
    fun toggle(v: View, on: Boolean) {
        val c = if (Build.VERSION.SDK_INT >= 34) {
            if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
        } else {
            if (on) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.KEYBOARD_TAP
        }
        v.performHapticFeedback(c)
    }

    fun tick(v: View) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    fun confirm(v: View) { v.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    fun reject(v: View) { v.performHapticFeedback(HapticFeedbackConstants.REJECT) }
    fun longPress(v: View) { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
}
