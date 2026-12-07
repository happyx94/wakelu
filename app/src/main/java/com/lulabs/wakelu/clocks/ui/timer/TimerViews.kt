package com.lulabs.wakelu.clocks.ui.timer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.WheelEntry
import com.lulabs.wakelu.ui.edit.ColonView
import com.lulabs.wakelu.ui.edit.WheelMath
import com.lulabs.wakelu.ui.edit.WheelView
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui

/*
 * Lane U1 views shared by the Timer and Stopwatch tabs (built in code, no XML layouts, like the rest of the app).
 *  - FitDigitsView: tabular big digits that shrink to the width they get (DigitFit), so "99:59:59" never clips at
 *    font scale 2.0 or in a narrow landscape column. The size follows [sample] (the widest shape), not the live text,
 *    so the digits never "breathe" from second to second.
 *  - RingView / RingButton: the progress ring of a timer card; the ring is also the card's main button (play / pause /
 *    stop glyph in the middle, 72 dp target, labelled for TalkBack).
 *  - FlowRow: buttons that wrap onto a new line instead of clipping at large font sizes (end-aligned, RTL aware).
 *  - KeypadPanel / WheelPanel: the two ways to set a timer.
 */

/** Big tabular digits auto-fitted to their width. [maxSp] is capped at [capDp] (font 2.0 would otherwise double it). */
class FitDigitsView(ctx: Context, private val maxSp: Float, private val capDp: Float, private val minDp: Float = 20f,
                    weight: Int = 300) : TextView(ctx) {
    /** The widest text this view will show in its current mode (see DigitFit.timerSample / stopwatchSample). */
    var sample: String = "00:00"
        set(v) { if (field != v) { field = v; requestLayout() } }
    private val probe = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var fitKey = ""

    init {
        isSingleLine = true
        maxLines = 1
        includeFontPadding = false
        fontFeatureSettings = "tnum"
        typeface = Ui.font(weight)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        textDirection = View.TEXT_DIRECTION_LTR          // "4:12" reads left to right in every locale
        setTextSize(TypedValue.COMPLEX_UNIT_PX, maxPx())
    }

    private fun maxPx(): Float = DigitFit.capped(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, maxSp, resources.displayMetrics), Ui.dpF(context, capDp))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val avail = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val mx = maxPx()
            val key = "$avail|$sample|$mx"
            if (key != fitKey) {
                fitKey = key
                probe.set(paint)
                val s = DigitFit.fit(avail.toFloat(), mx, Ui.dpF(context, minDp)) { px -> probe.textSize = px; probe.measureText(sample) }
                if (s != textSize) setTextSize(TypedValue.COMPLEX_UNIT_PX, s)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** A thin progress ring: [progress] 1 = full, drawn clockwise from 12 o'clock. Decorative (the digits carry the time). */
class RingView(ctx: Context) : View(ctx) {
    var progress = 1f
        set(v) { val c = v.coerceIn(0f, 1f); if (c != field) { field = c; invalidate() } }
    var arcColor = Ui.color(ctx, R.color.db_accent)
        set(v) { if (v != field) { field = v; invalidate() } }
    var trackColor = Ui.color(ctx, R.color.db_surface_2)
        set(v) { if (v != field) { field = v; invalidate() } }
    private val stroke = Ui.dpF(ctx, 5f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val box = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val s = Math.min(width, height).toFloat()
        val l = (width - s) / 2f + stroke / 2f
        val t = (height - s) / 2f + stroke / 2f
        box.set(l, t, l + s - stroke, t + s - stroke)
        p.strokeWidth = stroke
        p.color = trackColor
        canvas.drawOval(box, p)
        if (progress > 0f) {
            p.color = arcColor
            val sweep = 360f * progress
            // mirrored in RTL? No: a clock face turns clockwise in every locale.
            canvas.drawArc(box, -90f, sweep, false, p)
        }
    }
}

/** The ring + the card's main action glyph in its centre: one 72 dp button. */
class RingButton(ctx: Context) : FrameLayout(ctx) {
    val ring = RingView(ctx)
    val glyph = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    init {
        val size = Ui.dp(ctx, 72)
        addView(ring, Ui.flp(size, size, Gravity.CENTER))
        addView(glyph, Ui.flp(Ui.dp(ctx, 30), Ui.dp(ctx, 30), Gravity.CENTER))
        minimumWidth = size; minimumHeight = size
        background = Ui.ripple(ctx, null, -1f)
        isClickable = true; isFocusable = true
    }

    fun setGlyph(res: Int, colorId: Int, label: CharSequence) {
        glyph.setImageDrawable(Ui.icon(context, res, colorId))
        contentDescription = label
        tooltipText = label
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
}

/** Children laid out left to right (start to end), wrapping to a new line when the next one would not fit. */
class FlowRow(ctx: Context, private val gapPx: Int = Ui.dp(ctx, 8), var alignEnd: Boolean = true) : ViewGroup(ctx) {
    private val lines = ArrayList<IntArray>()   // [firstChild, lastChildExclusive, lineWidth, lineHeight]

    override fun generateDefaultLayoutParams(): LayoutParams = LayoutParams(Ui.WRAP, Ui.WRAP)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
        lines.clear()
        var start = 0; var lineW = 0; var lineH = 0; var widest = 0
        val childW = if (unbounded) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                     else MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
        val childH = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            c.measure(childW, childH)
            val w = c.measuredWidth
            val need = if (lineW == 0) w else lineW + gapPx + w
            if (!unbounded && lineW > 0 && need > maxW) {
                lines.add(intArrayOf(start, i, lineW, lineH)); widest = Math.max(widest, lineW)
                start = i; lineW = w; lineH = c.measuredHeight
            } else {
                lineW = need; lineH = Math.max(lineH, c.measuredHeight)
            }
        }
        if (lineW > 0) { lines.add(intArrayOf(start, childCount, lineW, lineH)); widest = Math.max(widest, lineW) }
        var h = 0
        for ((k, l) in lines.withIndex()) h += l[3] + if (k > 0) gapPx else 0
        val w = if (unbounded) widest + paddingLeft + paddingRight else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val inner = r - l - paddingLeft - paddingRight
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        var y = paddingTop
        for (line in lines) {
            var x = if (alignEnd) inner - line[2] else 0
            for (i in line[0] until line[1]) {
                val c = getChildAt(i)
                if (c.visibility == View.GONE) continue
                val cw = c.measuredWidth; val ch = c.measuredHeight
                val top = y + (line[3] - ch) / 2
                val left = if (rtl) paddingLeft + inner - x - cw else paddingLeft + x
                c.layout(left, top, left + cw, top + ch)
                x += cw + gapPx
            }
            y += line[3] + gapPx
        }
    }
}

/** Sizes for the setting area, from the window: smaller digits in a short landscape window. */
object SetupSizes {
    /** Wheel / keypad display digit size in px: min(50 sp, 68 dp), and at most 11 % of the window height. */
    fun numPx(ctx: Context): Float {
        val dm = ctx.resources.displayMetrics
        val base = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 50f, dm), Ui.dpF(ctx, 68f))
        return Math.max(Ui.dpF(ctx, 30f), Math.min(base, dm.heightPixels * 0.11f))
    }
    fun short(ctx: Context): Boolean = ctx.resources.configuration.screenHeightDp < 480
}

/** Hours : minutes : seconds wheels with unit labels; reports every settled change through [onChange]. */
class WheelPanel(ctx: Context) : LinearLayout(ctx) {
    val hours = WheelView(ctx)
    val minutes = WheelView(ctx)
    val seconds = WheelView(ctx)
    private val colon1 = ColonView(ctx)
    private val colon2 = ColonView(ctx)
    private val units = ArrayList<TextView>()
    private val row = Ui.hbox(ctx)
    var onChange: ((WheelEntry) -> Unit)? = null
    private var quiet = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR        // h : m : s order is the same in every locale
        hours.looping = false; hours.count = WheelEntry.H_MAX + 1
        hours.labelFor = { WheelMath.two(it.coerceIn(0, WheelEntry.H_MAX)) }
        hours.a11yValueFor = { ctx.getString(R.string.clocks_u1_value_h, it.coerceIn(0, WheelEntry.H_MAX)) }
        hours.contentDescription = ctx.getString(R.string.clocks_u1_hours)
        for ((w, labelRes, valueRes) in listOf(Triple(minutes, R.string.clocks_u1_minutes, R.string.clocks_u1_value_m),
                                               Triple(seconds, R.string.clocks_u1_seconds, R.string.clocks_u1_value_s))) {
            w.looping = true; w.count = 60
            w.labelFor = { WheelMath.minuteLabel(it) }
            w.a11yValueFor = { ctx.getString(valueRes, WheelMath.minute(it)) }
            w.contentDescription = ctx.getString(labelRes)
        }
        for (w in listOf(hours, minutes, seconds)) {
            w.onRowChanged = { _, _, _ -> if (!quiet) onChange?.invoke(value()) }
        }
        row.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        row.addView(column(hours, R.string.clocks_u1_unit_h))
        row.addView(colon1)
        row.addView(column(minutes, R.string.clocks_u1_unit_m))
        row.addView(colon2)
        row.addView(column(seconds, R.string.clocks_u1_unit_s))
        addView(row, Ui.lp(Ui.WRAP, Ui.WRAP))
        applySize()
    }

    private fun column(w: WheelView, unitRes: Int): LinearLayout {
        val col = Ui.vbox(context).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(w, Ui.lp(Ui.WRAP, Ui.WRAP))
        val u = Ui.text(context, context.getString(unitRes), 14f, R.color.db_text_2, 500).apply {
            gravity = Gravity.CENTER; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        units.add(u)
        col.addView(u, Ui.lp(Ui.WRAP, Ui.WRAP))
        return col
    }

    /** (Re)size for the current window (called again after a rotation); onMeasure then shrinks it to the width. */
    fun applySize() { setNum(SetupSizes.numPx(context)) }

    /**
     * Font 2.0 / narrow windows: the three wheels + two colons are linear in the digit size (the 12 dp side pads are
     * fixed), so measure the row unconstrained and shrink with DigitFit.shrinkLinear until it fits (393 dp HyperOS at
     * font 2.0: 68 dp digits would need ~350 dp of the ~329 dp inside the card).
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val avail = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val un = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            row.measure(un, un)
            val cur = hours.textSizePx
            val fit = DigitFit.shrinkLinear(row.measuredWidth.toFloat(), 6 * hours.sidePadPx, avail.toFloat(), cur, Ui.dpF(context, 24f))
            if (fit < cur) setNum(fit)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun setNum(num: Float) {
        val ctx = context
        val rowPx = num * 1.32f
        val rows = 3.0f                                  // UX-N8: was `if (SetupSizes.short(ctx)) 3.0f else 3.0f`
        val text = Ui.color(ctx, R.color.db_text)
        for (w in listOf(hours, minutes, seconds)) {
            w.textColor = text; w.textSizePx = num; w.rowHeightPx = rowPx; w.visibleRows = rows
            w.sidePadPx = Ui.dpF(ctx, 12f)
            w.requestLayout(); w.invalidate()
        }
        for (c in listOf(colon1, colon2)) {
            c.textColor = text; c.textSizePx = num; c.heightPx = (rowPx * rows).toInt(); c.requestLayout(); c.invalidate()
        }
    }

    fun value(): WheelEntry = WheelEntry(hours.currentRow.coerceIn(0, WheelEntry.H_MAX), WheelMath.minute(minutes.currentRow),
        WheelMath.minute(seconds.currentRow))

    /** Show [e] without reporting it back. */
    fun set(e: WheelEntry, animate: Boolean) {
        quiet = true
        try {
            hours.setRow(e.h.coerceIn(0, WheelEntry.H_MAX), animate)
            minutes.setRow(WheelMath.nearestRowFor(minutes.currentRow, e.m.coerceIn(0, 59), 60, true), animate)
            seconds.setRow(WheelMath.nearestRowFor(seconds.currentRow, e.s.coerceIn(0, 59), 60, true), animate)
        } finally { quiet = false }
    }

    fun finish() { hours.finishAnim(); minutes.finishAnim(); seconds.finishAnim() }
}

/** Samsung-style keypad: digits shift in from the right; 00 and backspace (long-press = clear). */
class KeypadPanel(ctx: Context) : LinearLayout(ctx) {
    var onKey: ((Key) -> Unit)? = null
    var onClear: (() -> Unit)? = null
    private val fieldViews = ArrayList<TextView>()
    private val unitViews = ArrayList<TextView>()
    private val colons = ArrayList<TextView>()
    private val keyViews = LinkedHashMap<Key, View>()
    private val display = Ui.hbox(ctx)
    // QA04b-5 (fix wave 3b): the sizes SetupFit may tighten (declared before init: Kotlin runs property initialisers
    // and init blocks in source order, so a field declared under init would be reset after applySize() ran)
    private val grid = Ui.vbox(ctx)
    private val gridLp = Ui.lp(Ui.MATCH, Ui.WRAP)
    private val keyLps = ArrayList<LinearLayout.LayoutParams>()
    private var numPx = 0f
    private var baseNum = 0f
    private var numCap = Float.MAX_VALUE
    private var keyPx = 0
    private var marginPx = 0
    private var gridTopPx = 0
    val note: TextView = Ui.text(ctx, ctx.getString(R.string.clocks_u1_max_note), 14f, R.color.db_warn, 500).apply {
        gravity = Gravity.CENTER; visibility = View.GONE
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        display.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        display.layoutDirection = View.LAYOUT_DIRECTION_LTR
        display.isFocusable = true
        display.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        for ((k, unitRes) in listOf(R.string.clocks_u1_unit_h, R.string.clocks_u1_unit_m, R.string.clocks_u1_unit_s).withIndex()) {
            if (k > 0) {
                val c = Ui.text(ctx, ":", 40f, R.color.db_text_2, 300).apply {
                    includeFontPadding = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                colons.add(c); display.addView(c)
            }
            val col = Ui.vbox(ctx).apply { gravity = Gravity.CENTER_HORIZONTAL }
            val f = Ui.text(ctx, "00", 40f, R.color.db_text, 300).apply {
                includeFontPadding = false; fontFeatureSettings = "tnum"; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val u = Ui.text(ctx, ctx.getString(unitRes), 14f, R.color.db_text_2, 500).apply {
                gravity = Gravity.CENTER; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            col.addView(f, Ui.lp(Ui.WRAP, Ui.WRAP)); col.addView(u, Ui.lp(Ui.WRAP, Ui.WRAP))
            fieldViews.add(f); unitViews.add(u)
            display.addView(col, Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6), 0) })
        }
        addView(display, Ui.lp(Ui.WRAP, Ui.WRAP))
        addView(note, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 4) })
        grid.layoutDirection = View.LAYOUT_DIRECTION_LTR      // a phone keypad keeps 1 2 3 left to right
        for (r in Keypad.ROWS) {
            val line = Ui.hbox(ctx)
            for (key in r) {
                val v = keyView(key)
                keyViews[key] = v
                val klp = Ui.lp(0, Ui.WRAP, 1f).apply { setMargins(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4)) }
                keyLps.add(klp)
                line.addView(v, klp)
            }
            grid.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP))
        }
        gridLp.topMargin = Ui.dp(ctx, 12)
        addView(grid, gridLp)
        applySize()
    }

    private fun keyView(key: Key): View {
        val ctx = context
        val bg = Ui.ripple(ctx, Ui.round(ctx, Ui.color(ctx, R.color.db_surface_2), 28f), 28f)
        val v: View = if (key == Key.BACK) {
            ImageView(ctx).apply {
                setImageDrawable(Ui.icon(ctx, R.drawable.ic_clocks_u1_backspace, R.color.db_text))
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = ctx.getString(R.string.clocks_u1_key_back)
                tooltipText = contentDescription
                setOnLongClickListener { Haptics.longPress(it); onClear?.invoke(); true }
                Ui.a11yActions(this, null, ctx.getString(R.string.clocks_u1_key_clear))
            }
        } else {
            Ui.text(ctx, if (key == Key.D00) "00" else key.digit.toString(), 26f, R.color.db_text, 400).apply {
                gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false
            }
        }
        v.background = bg
        v.isClickable = true; v.isFocusable = true
        v.minimumHeight = Ui.dp(ctx, 56)
        v.setOnClickListener { Haptics.tick(it); onKey?.invoke(key) }
        return v
    }

    /** (Re)size for the current window at the natural size (60 dp keys, 4 dp key gaps, 12 dp above the grid). */
    fun applySize() {
        val ctx = context
        baseNum = SetupSizes.numPx(ctx)
        numCap = Float.MAX_VALUE
        setNum(baseNum)
        setKeys(naturalKeyPx(), Ui.dp(ctx, 4), Ui.dp(ctx, 12))
    }

    private fun naturalKeyPx(): Int = Ui.dp(context, if (SetupSizes.short(context)) 48 else 60)

    private fun setKeys(k: Int, m: Int, g: Int) {
        keyPx = k; marginPx = m; gridTopPx = g
        for (v in keyViews.values) { v.minimumHeight = k; v.requestLayout() }
        for (lp in keyLps) { lp.topMargin = m; lp.bottomMargin = m }     // the side gaps stay 4 dp
        gridLp.topMargin = g
        grid.requestLayout(); requestLayout()
    }

    // ---- QA04b-5: SetupFit's view side (TimerActivity measures, the model decides, this applies)

    /** Back to the natural size before a fit measures it; true = something changed (wait for the next layout). */
    fun resetFit(): Boolean {
        val ctx = context
        val changed = numCap != Float.MAX_VALUE || keyPx != naturalKeyPx() || marginPx != Ui.dp(ctx, 4) || gridTopPx != Ui.dp(ctx, 12)
        if (changed) applySize()
        return changed
    }

    /** The parts as laid out now (call after a layout). */
    fun metrics(): KeypadMetrics {
        val noteLp = note.layoutParams as? LinearLayout.LayoutParams
        val noteH = if (note.visibility == View.VISIBLE) note.height + (noteLp?.topMargin ?: 0) else 0
        val keyNow = keyViews.values.firstOrNull()?.height?.takeIf { it > 0 } ?: keyPx
        return KeypadMetrics(display.height, fieldViews.firstOrNull()?.height ?: 0, numPx, noteH, gridTopPx, keyNow, marginPx, Keypad.ROWS.size)
    }

    /** The range SetupFit may use: keys 60 -> 48 dp (the touch-target floor), gaps 4 -> 2 dp, 12 -> 4 dp, digits >= 30 dp. */
    fun limits(): KeypadLimits {
        val ctx = context
        val kMax = naturalKeyPx()
        return KeypadLimits(kMax, Math.min(kMax, Ui.dp(ctx, 48)), Ui.dp(ctx, 4), Ui.dp(ctx, 2), Ui.dp(ctx, 12), Ui.dp(ctx, 4), Ui.dpF(ctx, 30f))
    }

    /** Apply a SetupFit size; true = something changed (a layout pass follows). */
    fun applyFit(s: KeypadSize): Boolean {
        var changed = false
        if (s.numPx < numPx - 0.5f) { numCap = s.numPx; setNum(Math.min(baseNum, numCap)); changed = true }
        if (s.keyPx != keyPx || s.marginPx != marginPx || s.gridTopPx != gridTopPx) { setKeys(s.keyPx, s.marginPx, s.gridTopPx); changed = true }
        return changed
    }

    /** The empty space under the last key row (its bottom gap): not part of the visible input. */
    val bottomSlack: Int get() = marginPx

    private fun setNum(num: Float) {
        numPx = num
        for (f in fieldViews) f.setTextSize(TypedValue.COMPLEX_UNIT_PX, num)
        for (c in colons) c.setTextSize(TypedValue.COMPLEX_UNIT_PX, num)
    }

    /** Same width fit as WheelPanel for the "00 : 00 : 00" display (fixed = the 6 x 6 dp field margins). */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && numPx > 0f) {
            val avail = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val un = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            display.measure(un, un)
            val fit = DigitFit.shrinkLinear(display.measuredWidth.toFloat(), Ui.dpF(context, 36f), avail.toFloat(), numPx, Ui.dpF(context, 24f))
            if (fit < numPx) setNum(fit)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Show [s]'s keypad: typed fields in db_text, the zeros still to fill in db_text_off; keys enabled per
     *  SetupEntry.keyEnabled. A provisional (carried, QA04b-2) value is all db_text_off, TalkBack hears that typing
     *  replaces it, and backspace is labelled "Clear" (it clears the carried value). */
    fun bind(s: SetupEntry, words: String) {
        val ctx = context
        val e = s.keypad
        val prov = s.provisional
        val on = Ui.color(ctx, R.color.db_text)
        val off = Ui.color(ctx, R.color.db_text_off)
        for ((i, f) in s.keyFields.withIndex()) {
            fieldViews[i].text = f.value
            fieldViews[i].setTextColor(if (f.typed) on else off)
        }
        display.contentDescription = ctx.getString(if (prov) R.string.clocks_u1_length_carried_a11y else R.string.clocks_u1_length_a11y, words)
        note.visibility = if (e.overMax) View.VISIBLE else View.GONE
        keyViews[Key.BACK]?.let { b ->
            b.contentDescription = ctx.getString(if (prov) R.string.clocks_u1_key_clear else R.string.clocks_u1_key_back)
            b.tooltipText = b.contentDescription
        }
        for ((k, v) in keyViews) {
            val en = s.keyEnabled(k)
            v.isEnabled = en
            v.alpha = if (en) 1f else 0.38f
        }
    }
}

/** Adds "selected" state semantics to nothing: a plain action chip (not checkable), One UI outline pill, >= 48 dp. */
object ActionChip {
    fun make(ctx: Context, s: CharSequence, iconRes: Int? = null, onClick: (View) -> Unit): TextView =
        Ui.text(ctx, s, 14f, R.color.db_text, 500).apply {
            gravity = Gravity.CENTER
            minHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, if (iconRes != null) 12 else 16), 0, Ui.dp(ctx, 16), 0)
            val pill = Ui.round(ctx, Ui.color(ctx, R.color.db_surface), 18f, Ui.color(ctx, R.color.db_check_off), 1f)
            background = Ui.ripple(ctx, Ui.inset(ctx, pill, 0, 6), 18f)
            setPadding(Ui.dp(ctx, if (iconRes != null) 12 else 16), 0, Ui.dp(ctx, 16), 0)
            if (iconRes != null) {
                val d = Ui.icon(ctx, iconRes, R.color.db_accent_text)
                val sz = Ui.dp(ctx, 18)
                d.setBounds(0, 0, sz, sz)
                setCompoundDrawablesRelative(d, null, null, null)
                compoundDrawablePadding = Ui.dp(ctx, 6)
            }
            isClickable = true; isFocusable = true
            setOnClickListener(onClick)
        }
}

/** "Lap 3 · 00:12.00"-style spans: [accentFrom] to the end in [colorId]. */
fun twoTone(ctx: Context, a: String, b: String, colorId: Int): CharSequence {
    val sb = SpannableStringBuilder(a)
    val st = sb.length
    sb.append(b)
    sb.setSpan(ForegroundColorSpan(Ui.color(ctx, colorId)), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return sb
}

/** An accessibility "heading" flag for section titles (API 28+). */
fun markHeading(v: View) {
    v.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.isHeading = true
        }
    }
}

/**
 * Lane U1 buttons. [tonal] = Ui.tonalButton with a lighter press ripple (db_accent at 0x14 instead of the kit's 0x22):
 * with the kit ripple, pressed accent_text on accent_soft is 4.29:1 in light mode; at 0x14 it is 4.60 (dark 6.10).
 * [danger] = a borderless db_danger text button on the card surface (kit ripple: 4.73 light / 6.41 dark pressed);
 * on accent_soft it would be 4.10 pressed. Numbers: contrast.py.
 */
object U1Buttons {
    const val TONAL_RIPPLE_ALPHA = 0x14

    fun tonal(ctx: Context, s: CharSequence, onClick: (View) -> Unit): TextView = Ui.tonalButton(ctx, s, onClick).apply {
        val fill = Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 24f)
        val mask = Ui.round(ctx, 0xFFFFFFFF.toInt(), 24f)
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Ui.alpha(Ui.color(ctx, R.color.db_accent), TONAL_RIPPLE_ALPHA)), fill, mask)
    }

    fun danger(ctx: Context, s: CharSequence, onClick: (View) -> Unit): TextView = Ui.textButton(ctx, s, onClick).apply {
        setTextColor(Ui.color(ctx, R.color.db_danger))
        minWidth = Ui.dp(ctx, 88)
    }
}
