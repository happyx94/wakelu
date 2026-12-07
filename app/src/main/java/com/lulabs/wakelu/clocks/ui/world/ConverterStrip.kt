package com.lulabs.wakelu.clocks.ui.world

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.TypedValue
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.OverScroller
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.world.Steps
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The inline time converter strip: a horizontal ruler of 15-minute marks in HOME time (±24 h, E2 Converter.steps)
 * under a fixed centre needle. Drag or fling it; it snaps to a mark; a double tap (or "Now") returns to the exact now.
 * A haptic tick per whole hour crossed. Hour labels above the marks (every 1/2/3… h so they never overlap, also at
 * font scale 2.0), the date under each home midnight, a dot where "now" is. TalkBack: a SeekBar-like node (scroll =
 * ±1 h, set-progress = any mark) whose state is the home date + time. Always left-to-right (time runs that way).
 */
class ConverterStrip(ctx: Context) : View(ctx) {
    var model: StripModel? = null
        private set
    /** Selected position (0 = now). */
    var k = 0
        private set
    var onChange: ((k: Int, fromUser: Boolean) -> Unit)? = null
    var hourFmt: (LocalDateTime) -> String = { "${it.hour}" }
    var dateFmt: (LocalDate) -> String = { it.toString() }
    var stateText: CharSequence = ""
        set(v) { field = v; stateDescription = v }

    /** A finger is on the strip (the minute refresh waits, so a drag never jumps). */
    var isTouching = false
        private set
    private val stepPx = Ui.dpF(ctx, 12f)
    private var offset = 0f
    private val scroller = OverScroller(ctx)
    private var settling = false
    private val density = resources.displayMetrics.density

    /** sp, but capped at 1.5x (font scale 2.0 would make the hour labels collide on a 12 dp grid). */
    private fun sp(v: Float) = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics), v * density * 1.5f)

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_text_off); strokeWidth = 1.5f * density; strokeCap = Paint.Cap.ROUND }
    private val hourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_text_2); strokeWidth = 2f * density; strokeCap = Paint.Cap.ROUND }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_text_2); textSize = sp(12f); textAlign = Paint.Align.CENTER; typeface = Ui.font(500); fontFeatureSettings = "tnum" }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_accent_text); textSize = sp(12f); textAlign = Paint.Align.CENTER; typeface = Ui.font(600) }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_accent); strokeWidth = 3f * density; strokeCap = Paint.Cap.ROUND }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_accent); style = Paint.Style.FILL }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.color(ctx, R.color.db_surface_2); style = Paint.Style.FILL }
    private val rect = RectF()

    private val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            isTouching = true
            scroller.forceFinished(true); settling = false
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            moveTo(offset + dx, true); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val m = model ?: return false
            settling = false; userAnim = true
            scroller.fling(Math.round(offset), 0, (-vx).toInt(), 0, Math.round(m.minPx(stepPx)), Math.round(m.maxPx(stepPx)), 0, 0)
            postInvalidateOnAnimation(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { Haptics.confirm(this@ConverterStrip); animateTo(0, true); return true }
    })

    init {
        isFocusable = true
        isClickable = true
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        contentDescription = ctx.getString(R.string.clocks_w_conv_desc)
        minimumHeight = Ui.dp(ctx, 56)
    }

    /** New strip model (now moved or home changed); keeps the selection at [keepK]. */
    fun setModel(m: StripModel, keepK: Int) {
        model = m
        k = m.steps.clamp(keepK)
        if (!scroller.isFinished) scroller.forceFinished(true)
        settling = false
        offset = m.pxOf(k, stepPx)
        invalidate()
    }

    /** Jump (no animation) or glide to position [target]. */
    fun animateTo(target: Int, fromUser: Boolean) {
        val m = model ?: return
        val t = m.steps.clamp(target)
        scroller.forceFinished(true)
        val to = m.pxOf(t, stepPx)
        settling = true
        scroller.startScroll(Math.round(offset), 0, Math.round(to - offset), 0, 260)
        userAnim = fromUser
        postInvalidateOnAnimation()
    }
    private var userAnim = true

    private fun moveTo(px: Float, fromUser: Boolean) {
        val m = model ?: return
        offset = px.coerceIn(m.minPx(stepPx), m.maxPx(stepPx))
        val nk = m.stepAt(offset, stepPx)
        if (nk != k) {
            val crossed = m.hoursCrossed(k, nk)
            k = nk
            if (crossed > 0 && fromUser && !settling) Haptics.tick(this)   // per hour while dragging / flinging, not on a glide
            onChange?.invoke(k, fromUser)
        }
        invalidate()
    }

    override fun computeScroll() {
        val m = model ?: return
        if (scroller.computeScrollOffset()) {
            moveTo(scroller.currX.toFloat(), userAnim)
            if (scroller.isFinished) finishSettle(m) else postInvalidateOnAnimation()
        }
    }

    /** After a drag / fling / glide: snap to the selected mark (once), then sit exactly on it. */
    private fun finishSettle(m: StripModel) {
        val target = m.pxOf(k, stepPx)
        if (!settling && Math.abs(offset - target) > 1.5f) {
            settling = true; userAnim = true
            scroller.startScroll(Math.round(offset), 0, Math.round(target - offset), 0, 160)
            postInvalidateOnAnimation()
        } else {
            offset = target; settling = false
            invalidate()
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val handled = detector.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            isTouching = false
            parent?.requestDisallowInterceptTouchEvent(false)
            val m = model
            if (m != null && scroller.isFinished) { settling = false; finishSettle(m) }
            if (ev.actionMasked == MotionEvent.ACTION_UP) performClick()
        }
        return handled || super.onTouchEvent(ev)
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { animateTo(k - 1, true); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { animateTo(k + 1, true); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = labelPaint.fontMetrics
        val lh = fm.descent - fm.ascent
        val h = paddingTop + paddingBottom + (lh * 2 + Ui.dpF(context, 30f)).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(Math.max(h, minimumHeight), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val m = model ?: return
        val s: Steps = m.steps
        val w = width.toFloat()
        val cx = w / 2f
        val fm = labelPaint.fontMetrics
        val lh = fm.descent - fm.ascent
        val labelBase = paddingTop - fm.ascent
        val tickTop = paddingTop + lh + Ui.dpF(context, 4f)
        val tickArea = Ui.dpF(context, 22f)
        val tickBottom = tickTop + tickArea
        val dateBase = tickBottom + Ui.dpF(context, 4f) - datePaint.fontMetrics.ascent
        // track
        rect.set(0f, tickTop, w, tickBottom)
        canvas.drawRoundRect(rect, tickArea / 2f, tickArea / 2f, trackPaint)
        // which labels fit
        val sample = hourFmt(LocalDateTime.of(2026, 1, 1, 12, 0))
        val labelW = Math.max(labelPaint.measureText(sample), labelPaint.measureText(hourFmt(LocalDateTime.of(2026, 1, 1, 10, 0)))) + Ui.dpF(context, 10f)
        val every = m.labelEvery(labelW, stepPx * 4)
        // 1.0 FXA (P2-S1): marks drawn time-linearly (StripModel.markX), +-2 steps of slack for the off-grid shift
        val first = Math.max(s.minSteps, Math.floor(((offset - cx) / stepPx).toDouble()).toInt() - 2)
        val last = Math.min(s.maxSteps, Math.ceil(((offset + cx) / stepPx).toDouble()).toInt() + 2)
        val midY = (tickTop + tickBottom) / 2f
        for (i in first..last) {
            if (i == 0 && !s.onGrid) continue                  // k = 0 off grid = the exact now: no mark (the dot shows it)
            val x = m.markX(i, offset, stepPx, cx)
            if (m.isHour(i)) {
                val half = tickArea * 0.32f
                canvas.drawLine(x, midY - half, x, midY + half, hourPaint)
                // P2-N7: a label that would be cut by the strip's edge ("1:") is left out; its tick stays
                if (m.labelled(i, every)) {
                    val t = hourFmt(s.homeTimeAt(i))
                    if (m.labelFits(x, labelPaint.measureText(t), w)) canvas.drawText(t, x, labelBase, labelPaint)
                }
                if (m.isMidnight(i)) {
                    val d = dateFmt(s.homeTimeAt(i).toLocalDate())
                    if (m.labelFits(x, datePaint.measureText(d), w)) canvas.drawText(d, x, dateBase, datePaint)
                }
            } else {
                val half = tickArea * 0.14f
                canvas.drawLine(x, midY - half, x, midY + half, tickPaint)
            }
        }
        // where "now" is (time-linear too: at the needle when k = 0)
        val nx = m.xOfInstant(s.nowEpochMs.toDouble(), offset, stepPx, cx)
        if (nx > -10f && nx < w + 10f) canvas.drawCircle(nx, tickBottom + Ui.dpF(context, 1f), Ui.dpF(context, 3f), nowPaint)
        // needle
        canvas.drawLine(cx, tickTop - Ui.dpF(context, 3f), cx, tickBottom + Ui.dpF(context, 3f), needlePaint)
    }

    // ------------------------------------------------------------------ TalkBack (SeekBar-like)

    override fun getAccessibilityClassName(): CharSequence = android.widget.SeekBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val m = model ?: return
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
            m.steps.minSteps.toFloat(), m.steps.maxSteps.toFloat(), k.toFloat())
        if (k < m.steps.maxSteps) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (k > m.steps.minSteps) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val m = model ?: return super.performAccessibilityAction(action, arguments)
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { setByA11y(nextHour(m, 1)); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { setByA11y(nextHour(m, -1)); return true }
            android.R.id.accessibilityActionSetProgress -> {
                val v = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                setByA11y(Math.round(v)); return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    /** One TalkBack swipe = to the next / previous whole hour (or 4 marks when no hour is near). */
    private fun nextHour(m: StripModel, dir: Int): Int {
        var i = k + dir
        while (i in m.steps.minSteps..m.steps.maxSteps && Math.abs(i - k) <= 5) { if (m.isHour(i)) return i; i += dir }
        return k + 4 * dir
    }

    private fun setByA11y(target: Int) {
        val m = model ?: return
        val t = m.steps.clamp(target)
        scroller.forceFinished(true); settling = false
        offset = m.pxOf(t, stepPx)
        if (t != k) { k = t; onChange?.invoke(k, true) }
        invalidate()
    }
}
