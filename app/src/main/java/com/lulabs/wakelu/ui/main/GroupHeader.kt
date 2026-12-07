package com.lulabs.wakelu.ui.main

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * Group section header (sits on the page background, above its cards): collapse chevron, name + "3 alarms", and the
 * group's own switch (AlarmRepo.setGroupEnabled). Tap = collapse/expand; long-press = rename/delete menu.
 * Selection mode: a checkbox selects every alarm in the group. Reorder mode: up/down move the whole group.
 * Sort "next ring" (0.1.1, lane A3): the same view is a row of the Groups block after the cards ([bind] inBlock).
 */
class GroupHeader(ctx: Context, private val cb: ListCallbacks) : LinearLayout(ctx) {
    var groupId = 0L; private set
    private var collapsed = false
    private var mode = ListMode.NORMAL
    /** Sort "next ring" (lane A3, R4-S4): a row of the Groups block after the cards (inside its card), not a section
     *  header — no chevron (nothing is collapsed in that sort), tap opens the rename / delete menu. */
    private var inBlock = false
    private val chevron = android.widget.ImageView(ctx)
    private val name = Ui.text(ctx, null, 16f, R.color.db_text, 600)
    private val count = Ui.text(ctx, null, 13f, R.color.db_text_2, 400)
    val check = OneUiCheck(ctx)
    val sw = OneUiSwitch(ctx)
    private val up = Ui.iconButton(ctx, R.drawable.ic_ui_up, ctx.getString(R.string.main_move_up)) { cb.onMoveGroup(groupId, -1) }
    private val down = Ui.iconButton(ctx, R.drawable.ic_ui_down, ctx.getString(R.string.main_move_down)) { cb.onMoveGroup(groupId, 1) }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 56)
        setPadding(dp(ctx, 4), dp(ctx, 14), dp(ctx, 6), dp(ctx, 2))
        background = Ui.ripple(ctx, null, 20f)
        isClickable = true; isFocusable = true
        check.visibility = View.GONE
        check.onUserToggle = { _, on -> cb.onGroupSelect(groupId, on) }
        addView(check, lp(dp(ctx, 48), dp(ctx, 48)))
        chevron.scaleType = android.widget.ImageView.ScaleType.CENTER
        chevron.setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_chevron_down, R.color.db_text_2))
        chevron.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(chevron, lp(dp(ctx, 40), dp(ctx, 40)))
        val texts = Ui.vbox(ctx)
        name.maxLines = 1; name.ellipsize = TextUtils.TruncateAt.END
        texts.addView(name, lp(MATCH, WRAP))
        texts.addView(count, lp(MATCH, WRAP))
        Ui.quiet(name, count)
        addView(texts, lp(0, WRAP, 1f).margins(ctx, 4, 0, 4, 0))
        sw.onUserToggle = { _, on -> cb.onGroupToggle(groupId, on) }
        addView(sw, lp(dp(ctx, 60), dp(ctx, 56)))
        addView(up, lp(dp(ctx, 48), dp(ctx, 48)))
        addView(down, lp(dp(ctx, 48), dp(ctx, 48)))
        setOnClickListener {
            when (mode) {
                ListMode.NORMAL -> {
                    Haptics.tick(this)
                    // in the Groups block a tap must not flip the hidden collapsed flag (it only matters in sort modes 1 / 2)
                    if (inBlock) cb.onGroupLongClick(groupId) else cb.onGroupCollapse(groupId, !collapsed)
                }
                ListMode.SELECT -> check.toggle()
                ListMode.REORDER -> {}
            }
        }
        setOnLongClickListener { if (mode == ListMode.NORMAL) { Haptics.longPress(this); cb.onGroupLongClick(groupId); true } else false }
    }

    fun bind(g: AlarmGroup, n: Int, newMode: ListMode, allSelected: Boolean, canUp: Boolean, canDown: Boolean, inBlock: Boolean = false) {
        val ctx = context
        groupId = g.id; collapsed = g.collapsed; mode = newMode
        this.inBlock = inBlock
        // block row: name lines up with the "Groups" title and the card's 20 dp inset; content centred in the row
        setPadding(dp(ctx, if (inBlock) 16 else 4), dp(ctx, if (inBlock) 8 else 14), dp(ctx, 6), dp(ctx, if (inBlock) 8 else 2))
        minimumHeight = dp(ctx, if (inBlock) 64 else 56)
        name.text = g.name
        name.setTextColor(Ui.color(ctx, if (g.enabled) R.color.db_text else R.color.db_text_2))
        count.text = ctx.resources.getQuantityString(R.plurals.main_group_count, n, n)
        chevron.rotation = if (g.collapsed) -90f else 0f
        if (layoutDirection == LAYOUT_DIRECTION_RTL && g.collapsed) chevron.rotation = 90f
        chevron.visibility = if (newMode == ListMode.SELECT || inBlock) View.GONE else View.VISIBLE
        check.visibility = if (newMode == ListMode.SELECT && n > 0) View.VISIBLE else View.GONE
        check.isChecked = allSelected && n > 0
        check.contentDescription = g.name
        sw.visibility = if (newMode == ListMode.NORMAL) View.VISIBLE else View.GONE
        if (sw.isChecked != g.enabled) { if (isAttachedToWindow) sw.setCheckedAnimated(g.enabled) else sw.isChecked = g.enabled }
        sw.contentDescription = ctx.getString(R.string.main_group_switch_a11y, g.name)
        val showMove = newMode == ListMode.REORDER
        up.visibility = if (showMove) View.VISIBLE else View.GONE
        down.visibility = if (showMove) View.VISIBLE else View.GONE
        up.isEnabled = canUp; up.alpha = if (canUp) 1f else 0.3f
        down.isEnabled = canDown; down.alpha = if (canDown) 1f else 0.3f
        val sep = ctx.getString(R.string.ui_a11y_sep)
        contentDescription = g.name + sep + count.text
        isAccessibilityHeading = !inBlock
        val menu = ctx.getString(R.string.main_group_rename) + " / " + ctx.getString(R.string.main_group_delete)
        if (newMode == ListMode.NORMAL) {
            if (inBlock) Ui.a11yActions(this, click = menu, longClick = menu)
            else Ui.a11yActions(this,
                click = ctx.getString(if (g.collapsed) R.string.main_group_expand else R.string.main_group_collapse, g.name),
                longClick = menu)
        } else Ui.a11yActions(this)
    }
}
