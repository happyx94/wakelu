package com.lulabs.wakelu.ui.kit

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.animation.PathInterpolator
import android.widget.CompoundButton
import com.lulabs.wakelu.R

/*
 * One UI style switch (lane C1 kit). A CompoundButton, so TalkBack announces "switch, on/off" and it works with
 * keyboard / switch access. Visual: 40x22dp track centred in a 56x48dp touch target.
 *   on : db_switch_on track, db_switch_thumb thumb (right)
 *   off: db_switch_track_off track, thumb with a 2dp db_switch_off ring (left) - the ring is the >= 3:1 boundary.
 * Use [onUserToggle] for user flips (it fires after the haptic + animation start); programmatic [setChecked] never
 * fires it, so rebinding a list never loops back into the data layer. [setChecked] animates only when [animate]
 * is passed through [setCheckedAnimated].
 */
class OneUiSwitch(ctx: Context) : CompoundButton(ctx) {
    /** Called only for user-initiated flips (tap, TalkBack double-tap, keyboard). */
    var onUserToggle: ((OneUiSwitch, Boolean) -> Unit)? = null

    private var ready = false
    private var progress = 0f          // 0 = off, 1 = on
    private var anim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val argb = ArgbEvaluator()

    private val trackW = Ui.dpF(ctx, 40f)
    private val trackH = Ui.dpF(ctx, 22f)
    private val thumbR = Ui.dpF(ctx, 8.5f)
    private val ring = Ui.dpF(ctx, 2f)

    init {
        buttonDrawable = null
        background = Ui.ripple(ctx, null, -1f)
        minWidth = Ui.dp(ctx, 56); minHeight = Ui.dp(ctx, 48)
        isClickable = true; isFocusable = true
        ready = true
        progress = if (isChecked) 1f else 0f
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Switch::class.java.name

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        if (!ready) return
        if (changed || anim == null) { anim?.cancel(); anim = null; progress = if (checked) 1f else 0f; invalidate() }
    }

    /** Set the state with the slide animation (no-op when unchanged). Never calls [onUserToggle]. */
    fun setCheckedAnimated(checked: Boolean) {
        if (checked == isChecked) return
        val from = progress
        super.setChecked(checked)
        anim?.cancel()
        anim = ValueAnimator.ofFloat(from, if (checked) 1f else 0f).apply {
            duration = 200
            interpolator = PathInterpolator(0.22f, 0.25f, 0f, 1f)   // One UI "sine-in-out-80"-like ease
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun toggle() {
        val on = !isChecked
        setCheckedAnimated(on)
        Haptics.toggle(this, on)
        onUserToggle?.invoke(this, on)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(minWidth, widthMeasureSpec), resolveSize(minHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val ctx = context
        val on = Ui.color(ctx, R.color.db_switch_on)
        val offTrack = Ui.color(ctx, R.color.db_switch_track_off)
        val offRing = Ui.color(ctx, R.color.db_switch_off)
        val thumb = Ui.color(ctx, R.color.db_switch_thumb)
        val p = progress
        rect.set(cx - trackW / 2, cy - trackH / 2, cx + trackW / 2, cy + trackH / 2)
        paint.style = Paint.Style.FILL
        paint.color = argb.evaluate(p, offTrack, on) as Int
        canvas.drawRoundRect(rect, trackH / 2, trackH / 2, paint)
        val pad = (trackH / 2) - thumbR
        val x0 = rect.left + pad + thumbR; val x1 = rect.right - pad - thumbR
        val tx = x0 + (x1 - x0) * p
        paint.color = thumb
        canvas.drawCircle(tx, cy, thumbR, paint)
        if (p < 1f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ring
            paint.color = Ui.alpha(offRing, ((1f - p) * 255).toInt())
            canvas.drawCircle(tx, cy, thumbR - ring / 2, paint)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
    }
}
