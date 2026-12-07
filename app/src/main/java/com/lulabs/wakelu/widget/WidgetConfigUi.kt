package com.lulabs.wakelu.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.lulabs.wakelu.R

/* Lane D. Small view builders for WidgetConfigActivity (framework views, app palette db_* from lane C's colors.xml). */
internal object WidgetConfigUi {
    fun dp(ctx: Context, v: Int): Int = Math.round(v * ctx.resources.displayMetrics.density)

    fun text(ctx: Context, res: Int, sp: Float, color: Int, bold: Boolean = false): TextView = TextView(ctx).apply {
        setText(res)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(ctx.getColor(color))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun section(ctx: Context, res: Int): TextView = text(ctx, res, 15f, R.color.db_text, bold = true).apply {
        setPadding(0, dp(ctx, 20), 0, dp(ctx, 6))
        isFocusable = false
        isAccessibilityHeading = true
    }

    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
        background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 20).toFloat()
            setColor(ctx.getColor(R.color.db_surface))
        }
    }

    fun radio(ctx: Context, id: Int, title: Int, sub: Int?): RadioButton = RadioButton(ctx).apply {
        this.id = id
        val t = ctx.getString(title)
        text = if (sub == null) t else t + "\n" + ctx.getString(sub)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ctx.getColor(R.color.db_text))
        buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(ctx.getColor(R.color.db_accent), ctx.getColor(R.color.db_text_2)))
        minHeight = dp(ctx, 52)
        setPadding(dp(ctx, 8), dp(ctx, 6), 0, dp(ctx, 6))
    }

    /** 1.1 lane M (spec §c.5): the Colors radios of BOTH widget-settings screens (WidgetConfigActivity,
     *  ClocksWidgetConfigActivity), in WidgetColorModes order: Wallpaper colors · Wakelu (sub-line "Follows dark
     *  mode") · Light · Dark. Checks the radio of the stored [mode] (before the listener, so building never picks);
     *  [pick] gets the STORED mode of the radio tapped, never its index. */
    fun colorGroup(ctx: Context, mode: Int, pick: (Int) -> Unit): RadioGroup {
        val group = RadioGroup(ctx).apply { orientation = RadioGroup.VERTICAL }
        val order = WidgetColorModes.ORDER
        val ids = IntArray(order.size) { View.generateViewId() }
        order.forEachIndexed { i, m ->
            group.addView(radio(ctx, ids[i], colorTitle(m), if (m == WidgetColorModes.WAKELU) R.string.w_cfg_auto_sub else null))
        }
        group.check(ids[WidgetColorModes.indexOf(mode)])
        group.setOnCheckedChangeListener { _, checked ->
            val i = ids.indexOf(checked)
            if (i >= 0) pick(WidgetColorModes.modeAt(i))
        }
        return group
    }

    /** The radio title of a colour mode (w_cfg_auto keeps its 1.0 name; its text is "Wakelu" / 「晨曦」 since 1.1). */
    fun colorTitle(mode: Int): Int = when (mode) {
        WidgetColorModes.WALLPAPER -> R.string.w_cfg_wall
        WidgetColorModes.WAKELU -> R.string.w_cfg_auto
        WidgetColorModes.LIGHT -> R.string.w_cfg_light
        else -> R.string.w_cfg_dark
    }

    fun button(ctx: Context, res: Int, filled: Boolean): Button = Button(ctx, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless).apply {
        setText(res)
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        minHeight = dp(ctx, 52)
        minWidth = dp(ctx, 112)
        setPadding(dp(ctx, 20), 0, dp(ctx, 20), 0)
        if (filled) {
            setTextColor(ctx.getColor(R.color.db_on_accent))
            background = GradientDrawable().apply { cornerRadius = dp(ctx, 26).toFloat(); setColor(ctx.getColor(R.color.db_accent)) }
        } else {
            setTextColor(ctx.getColor(R.color.db_accent_text))
        }
    }

    fun row(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun gap(ctx: Context, h: Int): View = View(ctx).apply { minimumHeight = dp(ctx, h) }
}
