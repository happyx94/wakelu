package com.lulabs.wakelu.clocks.ui.world

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/* Wakelu 0.4 lane U2: the small views of the World clock screen (home clock, converter panel, undo bar, sheet,
 * drag-to-reorder list). */

/**
 * Home time: a big TextClock (system zone, 12/24 h like the system) or, while the converter is off "now", the static
 * scrubbed time in the accent colour; + "Los Angeles · Mon, Nov 9" and the home DST note. One TalkBack node.
 */
class HomeClockView(ctx: Context, bigSp: Float, centred: Boolean) : LinearLayout(ctx) {
    val clock = TextClock(ctx)
    val fixed: TextView = TextView(ctx)
    val place: TextView = Ui.text(ctx, null, 15f, R.color.db_text_2, 400)
    val note: TextView = Ui.text(ctx, null, 13f, R.color.db_accent_text, 500)

    init {
        orientation = VERTICAL
        gravity = if (centred) Gravity.CENTER_HORIZONTAL else Gravity.START
        // big digits: grow with the font scale up to 1.3x (a 2.0 scale would not fit the header)
        val px = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, bigSp, resources.displayMetrics), Ui.dpF(ctx, bigSp) * 1.3f)
        for (t in listOf(clock, fixed)) {
            t.setTextColor(Ui.color(ctx, R.color.db_text))
            t.typeface = Ui.font(300)
            t.fontFeatureSettings = "tnum"
            t.includeFontPadding = false
            t.maxLines = 1
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            t.letterSpacing = -0.02f
        }
        fixed.setTextColor(Ui.color(ctx, R.color.db_accent_text))
        fixed.visibility = View.GONE
        val g = if (centred) Gravity.CENTER_HORIZONTAL else Gravity.START
        place.gravity = g; note.gravity = g
        place.maxLines = 2; place.ellipsize = TextUtils.TruncateAt.END
        note.maxLines = 2; note.ellipsize = TextUtils.TruncateAt.END
        note.visibility = View.GONE
        addView(clock, lp(WRAP, WRAP))
        addView(fixed, lp(WRAP, WRAP))
        addView(place, lp(if (centred) MATCH else WRAP, WRAP).margins(ctx, 0, 6, 0, 0))
        addView(note, lp(if (centred) MATCH else WRAP, WRAP).margins(ctx, 0, 6, 0, 0))
        Ui.quiet(clock, fixed, place, note)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
    }

    fun setPatterns(p12: CharSequence, p24: CharSequence) {
        if (clock.format12Hour?.toString() != p12.toString()) clock.format12Hour = p12
        if (clock.format24Hour?.toString() != p24.toString()) clock.format24Hour = p24
    }

    /** null = live TextClock; else the static (scrubbed) time. */
    fun setStatic(t: CharSequence?) {
        if (t == null) { clock.visibility = View.VISIBLE; fixed.visibility = View.GONE }
        else { fixed.text = t; fixed.visibility = View.VISIBLE; clock.visibility = View.GONE }
    }

    fun setNote(s: String?) {
        if (s.isNullOrEmpty()) note.visibility = View.GONE else { note.text = s; note.visibility = View.VISIBLE }
    }
}

/** The converter: label + "Now", the strip, and "Set an alarm at this time" (only for a moment in the future). */
class ConverterPanel(ctx: Context) : LinearLayout(ctx) {
    val label: TextView = Ui.text(ctx, null, 14f, R.color.db_text_2, 500)
    val strip = ConverterStrip(ctx)
    var onNow: (() -> Unit)? = null
    var onAlarm: (() -> Unit)? = null
    val nowBtn: TextView = Ui.textButton(ctx, ctx.getString(R.string.clocks_w_now)) { Haptics.tick(it); onNow?.invoke() }
    val alarmBtn: TextView = Ui.tonalButton(ctx, ctx.getString(R.string.clocks_w_alarm_set)) { Haptics.tick(it); onAlarm?.invoke() }

    init {
        orientation = VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 6), dp(ctx, 16), dp(ctx, 6))
        val top = Ui.hbox(ctx)
        label.maxLines = 2; label.ellipsize = TextUtils.TruncateAt.END
        top.addView(label, lp(0, WRAP, 1f).margins(ctx, 4, 0, 8, 0))
        nowBtn.contentDescription = ctx.getString(R.string.clocks_w_now_desc)
        nowBtn.visibility = View.INVISIBLE
        top.addView(nowBtn, lp(WRAP, WRAP))
        addView(top, lp(MATCH, WRAP))
        addView(strip, lp(MATCH, WRAP))
        alarmBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(ctx, R.drawable.ic_ui_alarm, R.color.db_accent_text), null, null, null)
        alarmBtn.compoundDrawablePadding = dp(ctx, 8)
        alarmBtn.maxLines = 2
        alarmBtn.visibility = View.GONE
        // own, lighter ripple (db_accent @ 0x14): the kit's 0x22 over accent_soft drops the label to 4.29:1 (light)
        val pl = alarmBtn.paddingLeft; val pt = alarmBtn.paddingTop; val pr = alarmBtn.paddingRight; val pb = alarmBtn.paddingBottom
        alarmBtn.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Ui.alpha(Ui.color(ctx, R.color.db_accent), 0x14)),
            Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 24f), Ui.round(ctx, 0xFFFFFFFF.toInt(), 24f))
        alarmBtn.setPadding(pl, pt, pr, pb)
        addView(alarmBtn, lp(MATCH, WRAP).margins(ctx, 0, 6, 0, 2))
        Ui.quiet(label)
    }

    fun show(text: String, scrubbed: Boolean, canAlarm: Boolean) {
        label.text = text
        label.setTextColor(Ui.color(context, if (scrubbed) R.color.db_text else R.color.db_text_2))
        nowBtn.visibility = if (scrubbed) View.VISIBLE else View.INVISIBLE
        val v = if (canAlarm) View.VISIBLE else View.GONE
        if (alarmBtn.visibility != v) alarmBtn.visibility = v
        strip.stateText = text
    }
}

/** One UI snackbar: "Removed Tokyo   Undo", inverse colours, auto-hides after the system's recommended time. */
class UndoBar(ctx: Context) : LinearLayout(ctx) {
    private val msg: TextView = Ui.text(ctx, null, 15f, R.color.clocks_u2_snack_text, 400)
    private val action: TextView = Ui.textButton(ctx, ctx.getString(R.string.clocks_w_undo)) { Haptics.confirm(it); fire() }
    private val handler = Handler(Looper.getMainLooper())
    private var onUndo: (() -> Unit)? = null
    private val hideRun = Runnable { hide() }
    var onVisibility: ((Boolean) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.round(ctx, Ui.color(ctx, R.color.clocks_u2_snack_bg), 16f)
        setPadding(dp(ctx, 20), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
        minimumHeight = dp(ctx, 56)
        msg.maxLines = 3; msg.ellipsize = TextUtils.TruncateAt.END
        msg.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(msg, lp(0, WRAP, 1f))
        action.setTextColor(Ui.color(ctx, R.color.clocks_u2_snack_action))
        addView(action, lp(WRAP, WRAP))
        visibility = View.GONE
    }

    fun show(text: String, undo: () -> Unit) {
        handler.removeCallbacks(hideRun)
        msg.text = text
        onUndo = undo
        if (visibility != View.VISIBLE) {
            visibility = View.VISIBLE
            alpha = 0f; translationY = Ui.dpF(context, 16f)
            animate().alpha(1f).translationY(0f).setDuration(180).setListener(null).start()
            onVisibility?.invoke(true)
        }
        val am = context.getSystemService(AccessibilityManager::class.java)
        val ms = am?.getRecommendedTimeoutMillis(5000,
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS) ?: 5000
        handler.postDelayed(hideRun, ms.toLong())
    }

    private fun fire() { val u = onUndo; hide(); u?.invoke() }

    fun hide() {
        handler.removeCallbacks(hideRun)
        onUndo = null
        if (visibility != View.VISIBLE) return
        animate().alpha(0f).setDuration(150).setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                animate().setListener(null)
                visibility = View.GONE
                onVisibility?.invoke(false)
            }
        }).start()
    }

    val showing: Boolean get() = visibility == View.VISIBLE
}

/**
 * A One UI bottom sheet drawn by us (own colours, so every pair is the app's checked palette): scrim + rounded card,
 * scrolls when tall (font 2.0 / landscape), Back and a scrim tap close it. Content views are supplied by the caller.
 */
class WorldSheet(private val act: Activity, private val host: FrameLayout, private val hideForA11y: List<View>) {
    private var scrim: View? = null
    private var card: FrameLayout? = null
    var onDismiss: (() -> Unit)? = null
    val isShowing: Boolean get() = card != null

    fun show(title: String, content: View, primary: String, onPrimary: () -> Unit) {
        dismiss(false)
        val ctx = act
        val s = View(ctx).apply {
            setBackgroundColor(0x66000000)
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { dismiss() }
            alpha = 0f
        }
        val bg = GradientDrawable().apply {
            setColor(Ui.color(ctx, R.color.db_surface))
            val r = Ui.dpF(ctx, 28f)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        val box = Ui.vbox(ctx)
        val insets = host.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        box.setPadding(dp(ctx, 24) + (insets?.left ?: 0), dp(ctx, 12), dp(ctx, 24) + (insets?.right ?: 0), dp(ctx, 16) + (insets?.bottom ?: 0))
        // grab handle (decorative)
        box.addView(View(ctx).apply {
            background = Ui.round(ctx, Ui.color(ctx, R.color.db_check_off), 2f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(ctx, 32), dp(ctx, 4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(ctx, 14) })
        val t = Ui.text(ctx, title, 20f, R.color.db_text, 600)
        t.isAccessibilityHeading = true
        box.addView(t, lp(MATCH, WRAP))
        box.addView(content, lp(MATCH, WRAP).margins(ctx, 0, 12, 0, 0))
        val buttons = Ui.hbox(ctx)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        buttons.addView(Ui.textButton(ctx, ctx.getString(android.R.string.cancel)) { dismiss() }, lp(WRAP, WRAP).margins(ctx, 0, 0, 8, 0))
        buttons.addView(Ui.primaryButton(ctx, primary) { Haptics.confirm(it); dismiss(); onPrimary() }, lp(WRAP, WRAP))
        box.addView(buttons, lp(MATCH, WRAP).margins(ctx, 0, 20, 0, 0))
        val sc = ScrollView(ctx).apply { isFillViewport = false; addView(box, FrameLayout.LayoutParams(MATCH, WRAP)) }
        val c = FrameLayout(ctx).apply {
            background = bg
            isClickable = true
            accessibilityPaneTitle = title
            addView(sc, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        host.addView(s, Ui.flp(MATCH, MATCH))
        host.addView(c, Ui.flp(MATCH, WRAP, Gravity.BOTTOM).apply { topMargin = (insets?.top ?: 0) + dp(ctx, 48) })
        for (v in hideForA11y) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        scrim = s; card = c
        s.animate().alpha(1f).setDuration(200).start()
        c.translationY = Ui.dpF(ctx, 400f)
        c.animate().translationY(0f).setDuration(240).withEndAction { t.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }.start()
    }

    fun dismiss(notify: Boolean = true) {
        val s = scrim; val c = card
        if (s == null || c == null) return
        scrim = null; card = null
        for (v in hideForA11y) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        s.animate().alpha(0f).setDuration(160).withEndAction { host.removeView(s) }.start()
        c.animate().translationY(c.height.toFloat().coerceAtLeast(1f)).setDuration(180).withEndAction { host.removeView(c) }.start()
        if (notify) onDismiss?.invoke()
    }
}

/**
 * The city cards in a column with drag-to-reorder from the handle (edit mode): the dragged card lifts and follows the
 * finger, the others slide to open the gap, the page auto-scrolls near the top / bottom edge, and the drop calls
 * [onMoved] (key, new index) once. Haptic tick each time the target slot changes.
 */
class CityListView(ctx: Context, private val scroll: ScrollView) : LinearLayout(ctx) {
    var onMoved: ((key: String, to: Int) -> Unit)? = null
    var dragging = false; private set
    private var row: CityRowView? = null
    private var from = 0
    private var target = 0
    private var startRawY = 0f
    private var lastRawY = 0f
    private var startScroll = 0
    private var span = 0
    private var centres = IntArray(0)
    private var tops = IntArray(0)
    private var bottoms = IntArray(0)
    private val shifts = HashMap<View, Float>()
    private var autoSpeed = 0
    private val edge = dp(ctx, 96)
    private val autoRun = object : Runnable {
        override fun run() {
            if (!dragging || autoSpeed == 0) return
            val before = scroll.scrollY
            scroll.scrollBy(0, autoSpeed)
            if (scroll.scrollY != before) update()
            postOnAnimation(this)
        }
    }

    init { orientation = VERTICAL }

    fun handleTouch(r: CityRowView, ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { start(r, ev.rawY); return true }
            MotionEvent.ACTION_MOVE -> { if (dragging && row === r) { lastRawY = ev.rawY; update(); autoScroll() }; return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (dragging && row === r) end(); return true }
        }
        return false
    }

    private fun start(r: CityRowView, rawY: Float) {
        if (dragging) return
        val n = childCount
        from = indexOfChild(r); if (from < 0) return
        dragging = true; row = r; target = from
        startRawY = rawY; lastRawY = rawY; startScroll = scroll.scrollY
        centres = IntArray(n) { (getChildAt(it).top + getChildAt(it).bottom) / 2 }
        tops = IntArray(n) { getChildAt(it).top }
        bottoms = IntArray(n) { getChildAt(it).bottom }
        val lpm = r.layoutParams as ViewGroup.MarginLayoutParams
        span = r.height + lpm.topMargin + lpm.bottomMargin
        shifts.clear()
        r.parent?.requestDisallowInterceptTouchEvent(true)
        r.elevation = Ui.dpF(context, 8f)
        r.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120).start()
        Haptics.longPress(r)
    }

    private fun update() {
        val r = row ?: return
        var dy = lastRawY - startRawY + (scroll.scrollY - startScroll)
        val minDy = (tops.firstOrNull() ?: 0) - tops[from]
        val maxDy = (bottoms.lastOrNull() ?: 0) - bottoms[from]
        dy = dy.coerceIn(minDy.toFloat(), maxDy.toFloat())
        r.translationY = dy
        val t = ListMath.dropIndex(centres.toList(), from, centres[from] + dy.toInt())
        if (t != target) { target = t; Haptics.tick(r) }
        for (i in 0 until childCount) {
            if (i == from) continue
            val v = getChildAt(i)
            val s = when {
                from < target && i in (from + 1)..target -> -span.toFloat()
                from > target && i in target until from -> span.toFloat()
                else -> 0f
            }
            if (shifts[v] != s) { shifts[v] = s; v.animate().translationY(s).setDuration(150).start() }
        }
    }

    private fun autoScroll() {
        val loc = IntArray(2); scroll.getLocationOnScreen(loc)
        val topEdge = loc[1] + edge
        val bottomEdge = loc[1] + scroll.height - scroll.paddingBottom - edge
        val sp = when {
            lastRawY < topEdge -> -((topEdge - lastRawY) / 6f).toInt().coerceIn(2, 28)
            lastRawY > bottomEdge -> ((lastRawY - bottomEdge) / 6f).toInt().coerceIn(2, 28)
            else -> 0
        }
        val was = autoSpeed
        autoSpeed = sp
        if (sp != 0 && was == 0) postOnAnimation(autoRun)
    }

    private fun end() {
        val r = row ?: return
        autoSpeed = 0
        val to = target
        val finalDy = when {
            to > from -> (bottoms[to] - bottoms[from]).toFloat()
            to < from -> (tops[to] - tops[from]).toFloat()
            else -> 0f
        }
        r.animate().translationY(finalDy).scaleX(1f).scaleY(1f).setDuration(140).withEndAction {
            for (i in 0 until childCount) { val v = getChildAt(i); v.animate().cancel(); v.translationY = 0f }
            r.elevation = 0f
            if (to != from) { removeView(r); addView(r, to) }
            dragging = false; row = null; shifts.clear()
            if (to != from) onMoved?.invoke(r.key, to)
        }.start()
    }

    /** Reorder the children to [order] (views already created), adding / removing as needed; no-op while dragging. */
    fun setRows(order: List<CityRowView>, gapDp: Int) {
        if (dragging) return
        for (i in childCount - 1 downTo 0) { val v = getChildAt(i); if (v !in order) removeViewAt(i) }
        for ((i, v) in order.withIndex()) {
            if (i < childCount && getChildAt(i) === v) continue
            (v.parent as? ViewGroup)?.removeView(v)
            addView(v, i, lp(MATCH, WRAP).margins(context, 0, if (i == 0) 4 else gapDp, 0, 0))
        }
        for ((i, v) in order.withIndex()) {
            val l = v.layoutParams as LinearLayout.LayoutParams
            val want = dp(context, if (i == 0) 4 else gapDp)
            if (l.topMargin != want) { l.topMargin = want; v.layoutParams = l }
        }
    }
}
