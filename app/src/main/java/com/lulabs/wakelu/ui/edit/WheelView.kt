package com.lulabs.wakelu.ui.edit

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator

/*
 * One wheel of the edit screen's time picker (lane C2): drag, fling with deceleration, snap, a haptic tick per step,
 * tap a neighbour to move to it, tap the selected value to type it ([onTapSelected]), D-pad up/down, and TalkBack as an
 * adjustable control (SeekBar role: ACTION_SCROLL_FORWARD/BACKWARD + SET_PROGRESS, value in stateDescription).
 * Position math lives in WheelMath (pure). Rows: see WheelMath's header.
 */
class WheelView(ctx: Context) : View(ctx) {
    var labelFor: (Int) -> String = { it.toString() }
    var a11yValueFor: (Int) -> String = { labelFor(it) }
    var looping = true
    /** Non-looping: rows 0 until count. Looping: the label period (TalkBack range). */
    var count = 60
    /** Strings used to measure the wheel width. */
    var widthSamples: List<String> = listOf("00")
    /** (old row, new row, fromUser). fromUser = drag, fling, tap, key or TalkBack; false = setRow/animateTo(user=false). */
    var onRowChanged: ((Int, Int, Boolean) -> Unit)? = null
    var onTapSelected: (() -> Unit)? = null
    var onTouchStart: (() -> Unit)? = null
    /** TalkBack label for the click action ("Type the hour"); null = no click action. */
    var typeActionLabel: CharSequence? = null
    var hideSelected = false
        set(v) { field = v; invalidate() }

    var textColor = 0xFF000000.toInt()
        set(v) { field = v; invalidate() }
    var textSizePx = 100f
        set(v) { field = v; requestLayout(); invalidate() }
    var rowHeightPx = 140f
        set(v) { field = v; requestLayout(); invalidate() }
    var visibleRows = 3.0f
    var sidePadPx = 0f
    /** Opacity of the resting neighbour rows (contrast measured in edit.md). */
    var neighborAlpha = NEIGHBOR_ALPHA
    /** Neighbour rows drawn smaller (drum look); off for the AM/PM wheel so its other option stays full size. */
    var shrink = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 400, false)
        fontFeatureSettings = "tnum"
    }
    private val fm = Paint.FontMetrics()

    private var pos = 0f
    private var row = 0
    val currentRow: Int get() = row

    private var anim: ValueAnimator? = null
    private var animFrom = 0f
    private var animTo = 0f
    private var animUser = false

    private var vt: VelocityTracker? = null
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var caught = false
    private val cfg = ViewConfiguration.get(ctx)
    private val slop = cfg.scaledTouchSlop
    private var lastTick = 0L

    init {
        isFocusable = true
        isClickable = true
        updateState()
    }

    companion object {
        /** Hour/minute neighbours: 50sp x 0.78 = 39sp (large text, 3:1 target). */
        const val NEIGHBOR_ALPHA = 0.5f
        /** AM/PM wheel's other option: 22sp, not shrunk (normal text, 4.5:1 target). */
        const val AMPM_NEIGHBOR_ALPHA = 0.62f
    }

    fun setTypeface(tf: Typeface) { paint.typeface = tf; requestLayout(); invalidate() }

    // ------------------------------------------------------------------ public moves

    /** Jump (or glide when [animate]) to [r]. Calls onRowChanged(fromUser = false) for each step crossed. */
    fun setRow(r: Int, animate: Boolean) {
        val t = WheelMath.clampRow(r, looping, count)
        if (animate && isLaidOut && isAttachedToWindow) { glideTo(t, user = false); return }
        stopAnim()
        pos = t.toFloat()
        invalidate()
        checkRow(false)
    }

    /** Glide to [r] (a typed value or an accessibility step). */
    fun glideTo(r: Int, user: Boolean) {
        val t = WheelMath.clampRow(r, looping, count)
        startAnim(t.toFloat(), WheelMath.jumpDurationMs(t - pos), PathInterpolator(0.2f, 0f, 0f, 1f), user)
    }

    /** Move the row numbering by [delta] without any visible change or callback (12-h AM/PM switch, +-12). */
    fun shiftBy(delta: Int) {
        pos += delta; row += delta; animFrom += delta; animTo += delta
        invalidate()
        updateState()
    }

    fun step(dir: Int) = glideTo(WheelMath.clampRow(row + dir, looping, count), user = true)

    // ------------------------------------------------------------------ measure / draw

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.textSize = textSizePx
        var w = 0f
        for (s in widthSamples) w = Math.max(w, paint.measureText(s))
        val wantW = (w + 2 * sidePadPx).toInt() + 1
        val wantH = (rowHeightPx * visibleRows).toInt()
        setMeasuredDimension(resolveSize(wantW, widthMeasureSpec), resolveSize(wantH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val cx = width / 2f
        val base = Math.floor(pos.toDouble()).toInt()
        for (r in base - 2..base + 3) {
            if (!looping && (r < 0 || r >= count)) continue
            val d = r - pos
            val a = WheelMath.rowAlpha(d, neighborAlpha)
            if (a <= 0.01f) continue
            if (hideSelected && r == row && Math.abs(d) < 0.5f) continue
            paint.textSize = textSizePx * (if (shrink) WheelMath.rowScale(d) else 1f)
            paint.color = (textColor and 0x00FFFFFF) or ((a * ((textColor ushr 24) and 0xFF)).toInt() shl 24)
            paint.getFontMetrics(fm)
            val y = cy + d * rowHeightPx - (fm.ascent + fm.descent) / 2f
            canvas.drawText(labelFor(r), cx, y, paint)
        }
    }

    // ------------------------------------------------------------------ touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        val t = vt ?: VelocityTracker.obtain().also { vt = it }
        t.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouchStart?.invoke()
                parent?.requestDisallowInterceptTouchEvent(true)
                caught = anim?.isRunning == true
                stopAnim()
                downY = e.y; lastY = e.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val y = e.y
                if (!dragging && Math.abs(y - downY) > slop) { dragging = true; lastY = y }
                if (dragging) {
                    val dy = y - lastY
                    lastY = y
                    pos = WheelMath.dragClamp(pos, -dy / rowHeightPx, looping, count)
                    invalidate()
                    checkRow(true)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    t.computeCurrentVelocity(1000, cfg.scaledMaximumFlingVelocity.toFloat())
                    val vy = t.yVelocity
                    if (Math.abs(vy) > cfg.scaledMinimumFlingVelocity) fling(-vy / rowHeightPx) else settle()
                } else if (caught) {
                    settle()
                } else {
                    val d = WheelMath.nearestRow((e.y - height / 2f) / rowHeightPx)
                    if (d == 0) { playSoundEffect(SoundEffectConstants.CLICK); performClick() }
                    else startAnim(WheelMath.clampRow(row + d, looping, count).toFloat(), WheelMath.snapDurationMs(d.toFloat()),
                        DecelerateInterpolator(1.5f), user = true)
                }
                endTouch()
            }
            MotionEvent.ACTION_CANCEL -> { settle(); endTouch() }
        }
        return true
    }

    private fun endTouch() {
        vt?.recycle(); vt = null
        dragging = false; caught = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTapSelected?.invoke()
        return true
    }

    private fun fling(vRows: Float) {
        val target = WheelMath.flingTarget(pos, vRows, looping, count)
        startAnim(target.toFloat(), WheelMath.flingDurationMs(target - pos, vRows), DecelerateInterpolator(1.5f), user = true)
    }

    private fun settle() {
        val target = WheelMath.clampRow(WheelMath.nearestRow(pos), looping, count)
        startAnim(target.toFloat(), WheelMath.snapDurationMs(target - pos), DecelerateInterpolator(), user = true)
    }

    // ------------------------------------------------------------------ animation + steps

    private fun startAnim(to: Float, ms: Long, interp: android.animation.TimeInterpolator, user: Boolean) {
        stopAnim()
        if (Math.abs(to - pos) < 1e-4f) { pos = to; invalidate(); checkRow(user); return }
        animFrom = pos; animTo = to; animUser = user
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = ms
        a.interpolator = interp
        a.addUpdateListener {
            pos = animFrom + (animTo - animFrom) * (it.animatedValue as Float)
            invalidate()
            checkRow(animUser)
        }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                pos = animTo
                invalidate()
                checkRow(animUser)
            }
        })
        anim = a
        a.start()
    }

    private fun stopAnim() { anim?.cancel(); anim = null }

    /** 0.2 lane W P1: land a running glide / fling / settle on its target NOW (its row callbacks fire once, as the
     *  animation's end would). Called before Save / close read the picker (TimeWheelPicker.finishInput). */
    fun finishAnim() {
        val a = anim ?: return
        if (!a.isStarted) return        // a finished animator stays in `anim` (only stopAnim() nulls it)
        val to = animTo
        val user = animUser
        stopAnim()
        pos = to
        invalidate()
        checkRow(user)
    }

    private fun checkRow(user: Boolean) {
        val r = WheelMath.clampRow(WheelMath.nearestRow(pos), looping, count)
        if (r == row) return
        val old = row
        row = r
        if (user) {
            val now = SystemClock.uptimeMillis()
            if (now - lastTick >= 16) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); lastTick = now }
        }
        updateState()
        onRowChanged?.invoke(old, r, user)
    }

    private fun updateState() { stateDescription = a11yValueFor(row) }

    override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }

    // ------------------------------------------------------------------ keys + accessibility

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> { step(-1); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> { step(1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.SeekBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val idx = WheelMath.indexOf(row, looping, count)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f,
            (count - 1).toFloat(), idx.toFloat())
        info.isScrollable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        val lbl = typeActionLabel
        if (lbl != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, lbl))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { step(1); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { step(-1); return true }
            android.R.id.accessibilityActionSetProgress -> {
                val v = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                glideTo(WheelMath.nearestRowFor(row, Math.round(v), count, looping), user = true)
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

/** The ":" between hours and minutes, baseline-aligned with the wheels' selected row (same font math). */
class ColonView(ctx: Context) : View(ctx) {
    var textColor = 0xFF000000.toInt()
    var textSizePx = 100f
    var heightPx = 300
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, 400, false) }
    private val fm = Paint.FontMetrics()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.textSize = textSizePx
        setMeasuredDimension((paint.measureText(":") * 1.6f).toInt() + 1, heightPx)
    }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = textSizePx
        paint.color = textColor
        paint.getFontMetrics(fm)
        // Digits' visual centre is about half the cap height above the baseline; centre the colon on the same line.
        canvas.drawText(":", width / 2f, height / 2f - (fm.ascent + fm.descent) / 2f - textSizePx * 0.04f, paint)
    }
}
