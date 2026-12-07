package com.lulabs.wakelu.ui.edit

/*
 * 0.2.0 fix lane F2: pure display rules (no Android, App2Test group "f2-edit-rules").
 *  - BUG E1 (SPEC §1, R5b M3): one-offs never skip days off, so the editor's "Skip days off" row (switch + "Next skip"
 *    hint) shows only while the draft repeats on weekdays, and follows the draft LIVE as days are ticked / unticked or a
 *    date is picked. Shown = what will happen: Engine.dayOffSkip is null for a one-off (it rings on a day off).
 *  - Quick add's preview never claims "Skips days off" for a one-off either.
 *  - BUG E2: the editor opened from quick add (Edit details / Open the editor / a draft that would never ring) clears the
 *    quick-add field only when it comes back with a saved alarm; Cancel / Discard / Back keep the text.
 */
object X02EditRules {
    /** Request code MainActivity uses for an editor opened from quick add (the editor's own pickers use 4101 / 4102). */
    const val REQ_QUICK_EDIT = 4201
    /** = android.app.Activity.RESULT_OK: what EditAlarmActivity.save() sets after a successful save. */
    const val RESULT_SAVED = -1

    /** The editor's Skip days off row: null = hidden (a one-off, days == 0, dated or dateless); otherwise the switch
     *  state to show, i.e. the draft's own value (kept while the row is hidden, so re-ticking a day shows it again). */
    fun skipSwitch(days: Int, skipDaysOff: Boolean): Boolean? = if (days == 0) null else skipDaysOff

    /** Quick add's days-off line under the preview title: null = no line; true = "Skips days off"; false = "Rings on
     *  days off". A one-off never gets the "Skips days off" line (it rings on a day off regardless). */
    fun quickAddDaysOffLine(days: Int, skipDaysOff: Boolean?): Boolean? = when (skipDaysOff) {
        null -> null
        true -> if (days == 0) null else true
        false -> false
    }

    /** MainActivity.onActivityResult: clear quick add only for its own editor request that came back saved. */
    fun clearQuickAddAfterEditor(requestCode: Int, resultCode: Int): Boolean =
        requestCode == REQ_QUICK_EDIT && resultCode == RESULT_SAVED

    /** 0.2.0 fix lane F11 (QA HyperOS vc13 NIT-3): the one Every-N-hours ring the editor header names as skipped, in the
     *  list's own words ("Skips 6:00 AM" / 「略過 06:00」, WidgetText.skipsRing) under the series line, so the header
     *  never reads "06:00, then …" beside a countdown to 09:00 without saying why: the alarm's [skipRingAt] while it is
     *  still ahead of [now] and the edit keeps the timing ([timingSame]; a timing edit clears it on Save, Engine.onEdited
     *  — the same rule as the header's "Skipping …" line for a skipped occurrence). Else null. */
    fun headerSkipRing(timingSame: Boolean, skipRingAt: Long, now: Long): Long? =
        if (timingSame && skipRingAt > now) skipRingAt else null
}
