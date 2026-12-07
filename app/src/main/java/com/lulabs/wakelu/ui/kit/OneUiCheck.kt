package com.lulabs.wakelu.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.widget.CompoundButton
import com.lulabs.wakelu.R

/*
 * One UI round checkbox (lane C1 kit) for selection mode. 24dp circle in a 48dp target; checked = db_accent disc
 * with a db_on_accent tick, unchecked = 2dp db_check_off ring (>= 3:1 on db_surface). TalkBack: "checkbox".
 * [onUserToggle] fires only for user taps; [setChecked] is silent.
 */
class OneUiCheck(ctx: Context) : CompoundButton(ctx) {
    var onUserToggle: ((OneUiCheck, Boolean) -> Unit)? = null

    private var ready = false
    private var progress = 0f
    private var anim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Path()
    private val r = Ui.dpF(ctx, 11f)
    private val ringW = Ui.dpF(ctx, 2f)

    init {
        buttonDrawable = null
        background = Ui.ripple(ctx, null, -1f)
        minWidth = Ui.dp(ctx, 48); minHeight = Ui.dp(ctx, 48)
        isClickable = true; isFocusable = true
        ready = true
        progress = if (isChecked) 1f else 0f
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.CheckBox::class.java.name

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        if (!ready) return
        if (changed) { anim?.cancel(); progress = if (checked) 1f else 0f; invalidate() }
    }

    override fun toggle() {
        val on = !isChecked
        super.setChecked(on)
        anim?.cancel()
        anim = ValueAnimator.ofFloat(progress, if (on) 1f else 0f).apply {
            duration = 150
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
        Haptics.tick(this)
        onUserToggle?.invoke(this, on)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(minWidth, widthMeasureSpec), resolveSize(minHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val ctx = context
        val p = progress
        if (p < 1f) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = ringW
            paint.color = Ui.color(ctx, R.color.db_check_off)
            canvas.drawCircle(cx, cy, r - ringW / 2, paint)
        }
        if (p > 0f) {
            paint.style = Paint.Style.FILL
            paint.color = Ui.color(ctx, R.color.db_accent)
            canvas.drawCircle(cx, cy, r * (0.6f + 0.4f * p), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = Ui.dpF(ctx, 2.2f)
            paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
            paint.color = Ui.alpha(Ui.color(ctx, R.color.db_on_accent), (p * 255).toInt())
            val u = r / 11f
            tick.reset()
            tick.moveTo(cx - 5f * u, cy + 0.2f * u)
            tick.lineTo(cx - 1.4f * u, cy + 3.6f * u)
            tick.lineTo(cx + 5.4f * u, cy - 3.6f * u)
            canvas.drawPath(tick, paint)
        }
    }
}
