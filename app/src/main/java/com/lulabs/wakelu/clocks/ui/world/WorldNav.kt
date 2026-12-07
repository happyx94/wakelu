package com.lulabs.wakelu.clocks.ui.world

import android.content.Context
import android.content.Intent
import com.lulabs.wakelu.clocks.world.AlarmAt
import com.lulabs.wakelu.ui.Nav

/*
 * Wakelu 0.4 lane U2: "Set an alarm at this time" -> the 0.2 alarm editor, prefilled as a ONE-OFF alarm on the
 * home date + time of the scrubbed instant. Nothing is saved here: the editor opens with the date and time filled in
 * and the user reviews it and taps Save (the editor shows its own "rings in ..." toast).
 *
 * How (read-only use of base code):
 *  - Nav.edit(ctx, hour, minute) = EditAlarmActivity for a NEW alarm preset to hour:minute.
 *  - EditAlarmActivity.newAlarm runs X02Main.preset(intent, alarm, today), which applies its private extras whenever
 *    "com.lulabs.wakelu.extra.X02_DAYS" is present: X02_DAYS = repeat-day mask (0 = one-off), X02_DATE = epoch day
 *    (kept only when not before today), X02_LABEL = label (trimmed to 40). These are the same extras the 0.2 editor
 *    puts on its own "duplicate" intent; the literals are private there, so the JVM test greps ui/X02Main.kt for them
 *    (drift check) and fails if they change.
 *  - A one-off in the fall-back overlap rings at the FIRST occurrence (engine); the confirm sheet says so first.
 * Fallback the task named (wakelu://add?text=...) is not needed: the date + time prefill exists.
 */
object WorldNav {
    private const val X_DAYS = "com.lulabs.wakelu.extra.X02_DAYS"
    private const val X_DATE = "com.lulabs.wakelu.extra.X02_DATE"
    private const val X_LABEL = "com.lulabs.wakelu.extra.X02_LABEL"

    fun alarmEditor(ctx: Context, at: AlarmAt, label: String): Intent =
        Nav.edit(ctx, hour = at.hour, minute = at.minute)
            .putExtra(X_DAYS, 0)
            .putExtra(X_DATE, at.date.toEpochDay())
            .putExtra(X_LABEL, label.trim().take(40))
}
