package com.lulabs.wakelu.ui.edit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.util.Fmt
import java.time.DayOfWeek
import java.time.format.TextStyle

/*
 * Repeat-day chips (lane C2): 7 round toggles in locale order (Fmt.weekOrder; US/TW start on Sunday), one-letter
 * labels (Fmt.dayLetter). Each is a CheckBox (TalkBack: "Monday, checkbox, checked"), 48dp tall, sharing the row
 * width. Selected = db_accent circle + db_on_accent letter; unselected = db_surface_2 circle + db_text letter.
 */
class DayChips(ctx: Context) : LinearLayout(ctx) {
    /** Called with the new weekday mask after a user tap. */
    var onChanged: ((Int) -> Unit)? = null
    private val chips = LinkedHashMap<DayOfWeek, CheckBox>()
    private var binding = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val locale = Fmt.locale(ctx)
        val circle = Ui.dp(ctx, 40)
        for (d in Fmt.weekOrder(ctx)) {
            val cb = CheckBox(ctx)
            cb.buttonDrawable = null
            cb.text = Fmt.dayLetter(ctx, d)
            cb.gravity = Gravity.CENTER
            cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            cb.typeface = Ui.font(500)
            cb.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Ui.color(ctx, R.color.db_on_accent), Ui.color(ctx, R.color.db_text))))
            cb.setPadding(0, 0, 0, 0)
            cb.minHeight = Ui.dp(ctx, 48); cb.minimumHeight = Ui.dp(ctx, 48)
            cb.minWidth = 0; cb.minimumWidth = 0
            cb.contentDescription = d.getDisplayName(TextStyle.FULL, locale)
            cb.background = chipBg(ctx, circle)
            cb.setOnCheckedChangeListener { v, on ->
                if (binding) return@setOnCheckedChangeListener
                Haptics.toggle(v, on)
                onChanged?.invoke(mask())
            }
            chips[d] = cb
            addView(cb, LayoutParams(0, Ui.dp(ctx, 48), 1f))
        }
    }

    private fun chipBg(ctx: Context, size: Int): RippleDrawable {
        val on = Ui.oval(Ui.color(ctx, R.color.db_accent))
        val off = Ui.oval(Ui.color(ctx, R.color.db_surface_2))
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), off)
        }
        val layer = LayerDrawable(arrayOf(states)).apply { setLayerGravity(0, Gravity.CENTER); setLayerSize(0, size, size) }
        val maskLayer = LayerDrawable(arrayOf(Ui.oval(0xFFFFFFFF.toInt()))).apply { setLayerGravity(0, Gravity.CENTER); setLayerSize(0, size, size) }
        return RippleDrawable(ColorStateList.valueOf(Ui.rippleColor(ctx)), layer, maskLayer)
    }

    fun mask(): Int {
        var m = 0
        for ((d, cb) in chips) if (cb.isChecked) m = m or Days.bit(d)
        return m
    }

    /** Show [days] without calling [onChanged]. */
    fun setDays(days: Int) {
        binding = true
        for ((d, cb) in chips) cb.isChecked = Days.has(days, d)
        binding = false
    }
}
