package com.lulabs.wakelu.alarm

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import com.lulabs.wakelu.R
import kotlin.math.hypot
import kotlin.math.min

/*
 * Swipe-to-dismiss handle (lane B). Drag the circle outward in any direction past the guide ring and let go to
 * dismiss; anything shorter springs back. A plain tap does nothing (no accidental dismiss). Accessibility: the view
 * is clickable for TalkBack / keyboard (double-tap or Enter = dismiss, announced by its content description) and
 * exposes a custom "Snooze" action.
 */
class DismissHandleView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var onDismiss: (() -> Unit)? = null
    var onSnooze: (() -> Unit)? = null
    var snoozeLabel: String? = null

    private val d = resources.displayMetrics.density
    private val radius = 38f * d
    private val maxThreshold = 104f * d
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND
    }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private var dx = 0f
    private var dy = 0f
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var armed = false
    private var anim: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        guide.color = ctx.getColor(R.color.ring_handle_guide)
    }

    private fun threshold(): Float = min(maxThreshold, min(width, height) / 2f - radius).coerceAtLeast(radius)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val cx = width / 2f
        val cy = height / 2f
        c.drawCircle(cx, cy, threshold() + radius, guide)
        val x = cx + dx
        val y = cy + dy
        val ctx = context
        fill.color = ctx.getColor(if (armed) R.color.ring_handle_armed else R.color.ring_handle_fill)
        stroke.color = ctx.getColor(if (armed) R.color.ring_handle_armed else R.color.ring_handle_stroke)
        glyph.color = ctx.getColor(if (armed) R.color.ring_handle_armed_icon else R.color.ring_handle_icon)
        c.drawCircle(x, y, radius, fill)
        c.drawCircle(x, y, radius, stroke)
        val g = radius * 0.36f
        c.drawLine(x - g, y - g, x + g, y + g, glyph)
        c.drawLine(x - g, y + g, x + g, y - g, glyph)
        if (isFocused) c.drawCircle(x, y, radius + 6f * d, stroke)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(e.x - cx, e.y - cy) > radius * 1.6f) return false
                anim?.cancel()
                downX = e.x - dx; downY = e.y - dy
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                dx = (e.x - downX).coerceIn(-cx + radius, cx - radius)
                dy = (e.y - downY).coerceIn(-cy + radius, cy - radius)
                val nowArmed = hypot(dx, dy) >= threshold()
                if (nowArmed != armed) {
                    armed = nowArmed
                    performHapticFeedback(if (armed && Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
                        else HapticFeedbackConstants.CLOCK_TICK)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                if (armed && e.actionMasked == MotionEvent.ACTION_UP) {
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    onDismiss?.invoke()
                }
                springBack()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    private fun springBack() {
        val sx = dx
        val sy = dy
        armed = false
        anim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { v -> val f = v.animatedValue as Float; dx = sx * f; dy = sy * f; invalidate() }
            start()
        }
    }

    /** TalkBack double-tap / keyboard Enter: dismiss (a deliberate action, unlike a stray finger tap). */
    override fun performClick(): Boolean {
        super.performClick()
        onDismiss?.invoke()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Button::class.java.name
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK,
            context.getString(R.string.ring_dismiss)))
        snoozeLabel?.let { info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.ring_action_snooze, it)) }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        if (action == R.id.ring_action_snooze && snoozeLabel != null) { onSnooze?.invoke(); return true }
        return super.performAccessibilityAction(action, args)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }
}
