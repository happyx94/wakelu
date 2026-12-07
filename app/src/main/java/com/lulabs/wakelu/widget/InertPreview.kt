package com.lulabs.wakelu.widget

import android.content.Context
import android.os.Parcelable
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * 1.1 F6 (QE11-R, MUST; present since 1.0): the host every IN-APP widget preview (the gallery, the alarm and clocks
 * widget config screens) applies a real widget's RemoteViews into. Those RemoteViews carry LIVE responses
 * (checked-change on the alarm/group switches, clicks on rows, timer and stopwatch buttons). Without this host:
 *  - on activity re-creation (font scale, dark mode, locale, rotation...) Activity.onRestoreInstanceState restored the
 *    saved CompoundButton state into the preview's switches (rows share the id w_row_sw, so the last saved row's OFF
 *    landed on an ON row), CompoundButton.setChecked fired the RemoteViews response and a REAL alarm was turned off
 *    with no touch (QE11-R 15:10:22Z: Work 9:45 AM disabled; logcat stack ... onRestoreInstanceState -> setChecked ->
 *    SetOnCheckedChangeResponse -> RemoteResponse.handleViewInteraction);
 *  - on the config screens a tap on the preview's switch toggled a real alarm (no touch overlay there).
 * So the preview is a picture: nothing inside it saves or restores view state, no touch or key focus reaches it and
 * TalkBack (whose click action bypasses touch interception) doesn't see its children; the screens describe it.
 */
class InertPreview(ctx: Context) : FrameLayout(ctx) {
    init {
        isSaveFromParentEnabled = false
        isSaveEnabled = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    // No view state in or out of the preview, whatever the parent's flags say.
    override fun dispatchSaveInstanceState(container: SparseArray<Parcelable>) {}
    override fun dispatchRestoreInstanceState(container: SparseArray<Parcelable>) {}

    // No touch reaches the applied widget.
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true
    override fun onTouchEvent(ev: MotionEvent): Boolean = true
}
