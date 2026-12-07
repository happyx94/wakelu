package com.lulabs.wakelu.clocks.ui.world

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * One World clock city as a One UI card: name ... big local time (TextClock in the city's zone while live; a static
 * text of the scrubbed instant while the converter is off "now"), an info line "Japan · Tomorrow · +17 h", and an
 * optional DST note. Edit mode adds a round checkbox (start) and a drag handle (end). Normal mode: swipe sideways to
 * remove (a "Remove" layer shows underneath). TalkBack: one node per row with the full sentence + actions.
 */
@SuppressLint("ViewConstructor")
class CityRowView(ctx: Context, private val cb: Callbacks) : FrameLayout(ctx) {
    interface Callbacks {
        fun onRowClick(row: CityRowView)
        fun onRowLongClick(row: CityRowView)
        fun onRowSelect(row: CityRowView, on: Boolean)
        fun onSwipeRemove(row: CityRowView)
        fun onHandleTouch(row: CityRowView, ev: MotionEvent): Boolean
        fun onA11yMove(row: CityRowView, dir: Int)
        fun onA11yRemove(row: CityRowView)
        fun onA11yEdit(row: CityRowView)
    }

    var key: String = ""
    var cityName: String = ""; private set
    var editMode = false; private set
    var swipeEnabled = true

    private val reveal = LinearLayout(ctx)
    private val revealIcon = ImageView(ctx)
    private val revealText = Ui.text(ctx, ctx.getString(R.string.clocks_w_remove), 15f, R.color.db_danger, 600)
    val card = LinearLayout(ctx)
    val check = OneUiCheck(ctx)
    private val body = Ui.vbox(ctx)
    val nameTime = NameTimeRow(ctx)
    private val info = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    private val note = Ui.text(ctx, null, 13f, R.color.db_accent_text, 500)
    val handle = ImageView(ctx)
    private val fill = GradientDrawable()
    private var spoken: CharSequence = ""

    init {
        clipChildren = false
        // swipe layer (under the card)
        reveal.orientation = LinearLayout.HORIZONTAL
        reveal.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        reveal.background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface_2), Ui.CARD_RADIUS)
        reveal.setPadding(dp(ctx, 24), 0, dp(ctx, 24), 0)
        revealIcon.setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_delete, R.color.db_danger))
        reveal.addView(revealIcon, lp(dp(ctx, 24), dp(ctx, 24)))
        reveal.addView(revealText, lp(WRAP, WRAP).margins(ctx, 8, 0, 8, 0))
        reveal.visibility = View.INVISIBLE
        Ui.quiet(reveal)
        addView(reveal, Ui.flp(MATCH, MATCH))

        // the card
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        fill.cornerRadius = Ui.dpF(ctx, Ui.CARD_RADIUS)
        fill.setColor(Ui.color(ctx, R.color.db_surface))
        card.background = Ui.ripple(ctx, fill, Ui.CARD_RADIUS)
        card.setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        card.minimumHeight = dp(ctx, 88)
        card.isClickable = true; card.isFocusable = true

        check.visibility = View.GONE
        check.onUserToggle = { _, on -> cb.onRowSelect(this, on) }
        card.addView(check, lp(dp(ctx, 48), dp(ctx, 48)).margins(ctx, -12, 0, 4, 0))

        body.addView(nameTime, lp(MATCH, WRAP))
        info.maxLines = 3; info.ellipsize = TextUtils.TruncateAt.END
        body.addView(info, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
        note.maxLines = 3; note.ellipsize = TextUtils.TruncateAt.END
        note.visibility = View.GONE
        body.addView(note, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
        card.addView(body, lp(0, WRAP, 1f))

        handle.setImageDrawable(Ui.icon(ctx, R.drawable.ic_clocks_u2_drag, R.color.db_text_2))
        handle.scaleType = ImageView.ScaleType.CENTER
        handle.visibility = View.GONE
        handle.setOnTouchListener { _, ev -> cb.onHandleTouch(this, ev) }
        card.addView(handle, lp(dp(ctx, 48), dp(ctx, 48)).margins(ctx, 4, 0, -8, 0))

        Ui.quiet(body, nameTime, info, note)
        handle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        check.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        card.setOnClickListener { if (editMode) check.toggle() else cb.onRowClick(this) }
        card.setOnLongClickListener {
            if (editMode) { check.toggle(); true } else { Haptics.longPress(this); cb.onRowLongClick(this); true }
        }
        card.accessibilityDelegate = RowA11y()
        card.isClickable = false
        addView(card, Ui.flp(MATCH, WRAP))
    }

    /** Fill the texts. [live] = TextClock in [zoneId]; else [staticTime] (the scrubbed instant). */
    fun bind(name: String, zoneId: String, pattern12: CharSequence, pattern24: CharSequence, live: Boolean,
             staticTime: CharSequence?, infoText: String, noteText: String?, spokenText: String) {
        cityName = name
        nameTime.name.text = name
        nameTime.setClock(zoneId, pattern12, pattern24, live, staticTime)
        info.text = infoText
        if (noteText.isNullOrEmpty()) note.visibility = View.GONE else { note.text = noteText; note.visibility = View.VISIBLE }
        spoken = spokenText
        card.contentDescription = spokenText
        handle.contentDescription = context.getString(R.string.clocks_w_reorder, name)
    }

    fun setEditMode(on: Boolean, selected: Boolean) {
        editMode = on
        check.visibility = if (on) View.VISIBLE else View.GONE
        handle.visibility = if (on) View.VISIBLE else View.GONE
        check.isChecked = selected
        // normal mode: no tap action (long-press = edit, swipe = remove); edit mode: a tap toggles the checkbox
        card.isClickable = on
        card.isLongClickable = true
        if (on) resetSwipe()
    }

    fun setChecked(on: Boolean) { if (check.isChecked != on) check.isChecked = on }

    // ------------------------------------------------------------------ swipe to remove (normal mode)

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val minFling = ViewConfiguration.get(ctx).scaledMinimumFlingVelocity
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var tracker: VelocityTracker? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (editMode || !swipeEnabled) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY; swiping = false
                tracker?.recycle(); tracker = VelocityTracker.obtain(); tracker?.addMovement(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(ev)
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    swiping = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    card.cancelLongPress(); card.isPressed = false
                    reveal.visibility = View.VISIBLE
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { tracker?.recycle(); tracker = null }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!swiping) return super.onTouchEvent(ev)
        tracker?.addMovement(ev)
        val w = width.coerceAtLeast(1).toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                card.translationX = dx
                card.alpha = 1f - 0.35f * (Math.abs(dx) / w).coerceIn(0f, 1f)
                reveal.gravity = Gravity.CENTER_VERTICAL or (if (dx > 0) Gravity.START else Gravity.END)
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.rawX - downX
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                val fling = Math.abs(vx) > minFling * 6 && Math.signum(vx) == Math.signum(dx) && Math.abs(dx) > w * 0.15f
                if (Math.abs(dx) > w * 0.4f || fling) {
                    val to = if (dx > 0) w else -w
                    card.animate().translationX(to).alpha(0f).setDuration(180).setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            card.animate().setListener(null)
                            Haptics.confirm(this@CityRowView)
                            cb.onSwipeRemove(this@CityRowView)
                        }
                    }).start()
                } else settleBack()
                swiping = false
                tracker?.recycle(); tracker = null
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                settleBack(); swiping = false
                tracker?.recycle(); tracker = null
            }
        }
        return true
    }

    private fun settleBack() {
        card.animate().translationX(0f).alpha(1f).setDuration(160).setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) { card.animate().setListener(null); reveal.visibility = View.INVISIBLE }
        }).start()
    }

    /** Back to rest (after an undo re-adds the same view, or entering edit mode). */
    fun resetSwipe() {
        card.animate().cancel()
        card.translationX = 0f; card.alpha = 1f
        reveal.visibility = View.INVISIBLE
        swiping = false
    }

    // ------------------------------------------------------------------ TalkBack

    private inner class RowA11y : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.contentDescription = spoken
            if (editMode) {
                info.isCheckable = true; info.isChecked = check.isChecked
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.clocks_u2_a11y_up, context.getString(R.string.clocks_w_move_up)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.clocks_u2_a11y_down, context.getString(R.string.clocks_w_move_down)))
            } else {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.clocks_w_edit_list)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.clocks_u2_a11y_remove, context.getString(R.string.clocks_w_remove)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.clocks_u2_a11y_up, context.getString(R.string.clocks_w_move_up)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.clocks_u2_a11y_down, context.getString(R.string.clocks_w_move_down)))
            }
        }

        override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
            when (action) {
                R.id.clocks_u2_a11y_up -> { cb.onA11yMove(this@CityRowView, -1); return true }
                R.id.clocks_u2_a11y_down -> { cb.onA11yMove(this@CityRowView, 1); return true }
                R.id.clocks_u2_a11y_remove -> { cb.onA11yRemove(this@CityRowView); return true }
                AccessibilityNodeInfo.ACTION_LONG_CLICK -> if (!editMode) { cb.onA11yEdit(this@CityRowView); return true }
            }
            return super.performAccessibilityAction(host, action, args)
        }
    }
}

/**
 * Name on the left, big time on the right; when both don't fit on one line (long names, font scale 2.0, narrow
 * screens) the time drops under the name instead of squeezing it. Baselines line up in the one-line layout.
 * The time is a TextClock (live, in the city's zone) or a static TextView (scrub mode), in one slot.
 */
class NameTimeRow(ctx: Context) : ViewGroup(ctx) {
    val name: TextView = Ui.text(ctx, null, 19f, R.color.db_text, 500)
    val clock = TextClock(ctx)
    val fixed: TextView = Ui.text(ctx, null, 34f, R.color.db_text, 300)
    private val gap = dp(ctx, 12)
    private var stacked = false

    init {
        name.maxLines = 3; name.ellipsize = TextUtils.TruncateAt.END
        name.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        for (t in listOf(clock, fixed)) {
            t.setTextColor(Ui.color(ctx, R.color.db_text))
            t.typeface = Ui.font(300)
            t.fontFeatureSettings = "tnum"
            t.includeFontPadding = false
            t.maxLines = 1
            // the big digits grow with the font scale up to 1.5x (2.0 would push a 34sp clock to 68sp)
            val px = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 34f, resources.displayMetrics),
                Ui.dpF(ctx, 34f) * 1.5f)
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        }
        fixed.visibility = View.GONE
        addView(name); addView(clock); addView(fixed)
    }

    fun setClock(zoneId: String, p12: CharSequence, p24: CharSequence, live: Boolean, staticTime: CharSequence?) {
        if (live) {
            if (clock.timeZone != zoneId) clock.timeZone = zoneId
            if (clock.format12Hour?.toString() != p12.toString()) clock.format12Hour = p12
            if (clock.format24Hour?.toString() != p24.toString()) clock.format24Hour = p24
            clock.visibility = View.VISIBLE; fixed.visibility = View.GONE
        } else {
            fixed.text = staticTime
            fixed.visibility = View.VISIBLE; clock.visibility = View.GONE
        }
    }

    private fun timeView(): TextView = if (fixed.visibility == View.VISIBLE) fixed else clock

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val t = timeView()
        val other = if (t === fixed) clock else fixed
        other.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
        t.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val tw = t.measuredWidth
        val need = name.paint.measureText(name.text?.toString() ?: "") + name.paddingLeft + name.paddingRight
        stacked = need > (w - tw - gap)
        val h: Int
        if (!stacked) {
            name.measure(MeasureSpec.makeMeasureSpec((w - tw - gap).coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val nb = name.baseline.coerceAtLeast(0); val tb = t.baseline.coerceAtLeast(0)
            val top = Math.max(nb, tb)
            h = Math.max(top - nb + name.measuredHeight, top - tb + t.measuredHeight)
        } else {
            name.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            h = name.measuredHeight + dp(context, 2) + t.measuredHeight
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t0: Int, r: Int, b: Int) {
        val w = r - l
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val t = timeView()
        if (!stacked) {
            val nb = name.baseline.coerceAtLeast(0); val tb = t.baseline.coerceAtLeast(0)
            val top = Math.max(nb, tb)
            val ny = top - nb; val ty = top - tb
            if (!rtl) {
                name.layout(0, ny, name.measuredWidth, ny + name.measuredHeight)
                t.layout(w - t.measuredWidth, ty, w, ty + t.measuredHeight)
            } else {
                name.layout(w - name.measuredWidth, ny, w, ny + name.measuredHeight)
                t.layout(0, ty, t.measuredWidth, ty + t.measuredHeight)
            }
        } else {
            name.layout(0, 0, w, name.measuredHeight)
            val ty = name.measuredHeight + dp(context, 2)
            if (!rtl) t.layout(0, ty, t.measuredWidth, ty + t.measuredHeight)
            else t.layout(w - t.measuredWidth, ty, w, ty + t.measuredHeight)
        }
        val other = if (t === fixed) clock else fixed
        other.layout(0, 0, 0, 0)
    }
}
