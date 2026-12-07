package com.lulabs.wakelu.widget

import android.content.Context
import android.widget.RemoteViews
import com.lulabs.wakelu.R

/**
 * Wakelu 1.1.1 (per-row switch ids). The view id of every switch a widget row draws.
 *
 * Why: through 1.1.0 every alarm row's switch was the same view id (w_row_sw; Groups-block rows w_grp_sw). A host that
 * saves and restores widget view state on an activity re-creation (the in-app gallery did: QE11-R F6, fixed in 1.1.0 by
 * InertPreview; a launcher's AppWidgetHostView keeps each widget's view state the same way) stores view state in ONE
 * SparseArray keyed by view id, so the last row's checked state overwrote the others, was written back into EVERY row
 * on restore, and CompoundButton.setChecked fired those rows' checked-change responses: real alarms switched with no
 * touch. Now each static row's switch is its own RemoteViews (layout widget_sw) whose root id is set per position
 * (RemoteViews(pkg, R.layout.widget_sw, id), API 31): no two switches in one widget share an id. widget_sw also has
 * android:saveEnabled="false", so a switch never saves a checked state at all (belt and braces: View.setSaveEnabled is
 * not a RemoteViews method, the XML attribute is the only way).
 *
 * Alarm rows and Groups-block rows use separate pools, so a row and a group row never share an id either. ListView items
 * (the tall Alarms list) use one id each kind: AdapterView saves only itself, never its items. A row past the pool (48
 * rows: 48 x the 30 dp compact-row floor = 1440 dp, taller than any phone widget) gets the overflow id; still save-off.
 */
object WidgetSwitchIds {
    val ROW: IntArray = intArrayOf(
        R.id.w_row_sw_0, R.id.w_row_sw_1, R.id.w_row_sw_2, R.id.w_row_sw_3, R.id.w_row_sw_4, R.id.w_row_sw_5,
        R.id.w_row_sw_6, R.id.w_row_sw_7, R.id.w_row_sw_8, R.id.w_row_sw_9, R.id.w_row_sw_10, R.id.w_row_sw_11,
        R.id.w_row_sw_12, R.id.w_row_sw_13, R.id.w_row_sw_14, R.id.w_row_sw_15, R.id.w_row_sw_16, R.id.w_row_sw_17,
        R.id.w_row_sw_18, R.id.w_row_sw_19, R.id.w_row_sw_20, R.id.w_row_sw_21, R.id.w_row_sw_22, R.id.w_row_sw_23,
        R.id.w_row_sw_24, R.id.w_row_sw_25, R.id.w_row_sw_26, R.id.w_row_sw_27, R.id.w_row_sw_28, R.id.w_row_sw_29,
        R.id.w_row_sw_30, R.id.w_row_sw_31, R.id.w_row_sw_32, R.id.w_row_sw_33, R.id.w_row_sw_34, R.id.w_row_sw_35,
        R.id.w_row_sw_36, R.id.w_row_sw_37, R.id.w_row_sw_38, R.id.w_row_sw_39, R.id.w_row_sw_40, R.id.w_row_sw_41,
        R.id.w_row_sw_42, R.id.w_row_sw_43, R.id.w_row_sw_44, R.id.w_row_sw_45, R.id.w_row_sw_46, R.id.w_row_sw_47)

    val GROUP: IntArray = intArrayOf(
        R.id.w_grp_sw_0, R.id.w_grp_sw_1, R.id.w_grp_sw_2, R.id.w_grp_sw_3, R.id.w_grp_sw_4, R.id.w_grp_sw_5,
        R.id.w_grp_sw_6, R.id.w_grp_sw_7, R.id.w_grp_sw_8, R.id.w_grp_sw_9, R.id.w_grp_sw_10, R.id.w_grp_sw_11,
        R.id.w_grp_sw_12, R.id.w_grp_sw_13, R.id.w_grp_sw_14, R.id.w_grp_sw_15)

    val ROW_LIST: Int = R.id.w_row_sw_l
    val ROW_OVERFLOW: Int = R.id.w_row_sw_x
    val GROUP_LIST: Int = R.id.w_grp_sw_l
    val GROUP_OVERFLOW: Int = R.id.w_grp_sw_x

    /** The switch id of static alarm row [slot] (0 = the first row of the widget), or of a list item ([slot] < 0). */
    fun row(slot: Int): Int = if (slot < 0) ROW_LIST else ROW.getOrElse(slot) { ROW_OVERFLOW }

    /** A fresh switch (layout widget_sw) whose root view id is [id] (API 31 RemoteViews(pkg, layout, viewId)). */
    fun view(ctx: Context, id: Int): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_sw, id)

    /** The switch id of static Groups-block row [slot] (0 = the block's first group), or of a list item ([slot] < 0). */
    fun group(slot: Int): Int = if (slot < 0) GROUP_LIST else GROUP.getOrElse(slot) { GROUP_OVERFLOW }
}
