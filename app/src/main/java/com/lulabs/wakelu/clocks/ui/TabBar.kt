package com.lulabs.wakelu.clocks.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.RippleDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * One UI style bottom tab bar (lane T): equal slots, each an icon over a label; the selected tab has its icon tinted
 * with the accent on a soft accent pill and a bold label; a hairline on top like One UI; bounded ripple; haptic tick
 * on a switch. Tap on the current tab = [onReselect] (scroll to top).
 *
 * Sizes: slot >= 64dp tall (like Ui.setBottomBarActions), pill 64x32dp, icon 24dp, label 12sp. Labels never clip: at
 * big font scales the bar picks ONE label size for all slots, the largest of 12 / 11.5 / 11 / 10.5 / 10 sp at which every
 * label fits its slot in <= 2 lines without breaking a word (measured with the BOLD face, so every tab screen picks the
 * same size and the bar never changes height between tabs); if even 10sp can't, it keeps 12sp and lets the too-long
 * word hyphenate ("Stop-watch"). All labels get the same line count (minLines) so the bar height is the same on every
 * tab screen.
 *
 * TalkBack (like Material's bottom navigation): the bar is a 1 x n single-selection collection, each slot a "Tab" with
 * CollectionItemInfo(column = index, selected) -> "Selected, World clock, Tab, 2 of 4"; the selected slot drops its
 * click action. Colours: db_* tokens only; pairs measured in contrast.py (record.md).
 */
class TabBar(
    ctx: Context,
    val tabs: List<Tabs.Tab>,
    val selected: Tabs.Tab,
    private val onSelect: (Tabs.Tab) -> Unit,
    private val onReselect: () -> Unit,
) : LinearLayout(ctx) {

    private val slots = ArrayList<Slot>()
    private val hairPaint = Paint().apply { color = Ui.color(ctx, R.color.db_divider) }
    private val hairPx = Math.max(1, dp(ctx, 0.75f))
    private var fitForW = -1
    /** Result of the last label fit (diagnostics / QA): size in sp, line count of every label, hyphenation fallback. */
    var labelSp = LABEL_SP; private set
    var labelLines = 1; private set
    var labelHyphenated = false; private set

    companion object {
        const val LABEL_SP = 12f
        const val MIN_LABEL_SP = 10f
        const val SLOT_MIN_DP = 64
        private const val ROLE_KEY = "AccessibilityNodeInfo.roleDescription"
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.TOP
        setBackgroundColor(Ui.color(ctx, R.color.db_bar_bg))
        setPadding(dp(ctx, 8), hairPx + dp(ctx, 2), dp(ctx, 8), dp(ctx, 2))
        setWillNotDraw(false)
        for ((i, t) in tabs.withIndex()) {
            val s = Slot(ctx, t, i)
            slots.add(s)
            addView(s, lp(0, MATCH, 1f))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        @Suppress("DEPRECATION")
        info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(1, tabs.size, false,
            AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Tabs.remember(context, selected)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) Tabs.remember(context, selected)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && w > 0 && w != fitForW) {
            fitForW = w
            fitLabels(w)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // One UI hairline on the bar's top edge. drawRect(left, top, right, bottom).
        canvas.drawRect(0f, 0f, width.toFloat(), hairPx.toFloat(), hairPaint)
    }

    // ------------------------------------------------------------------ label fitting

    private fun px(sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    /** Unbreakable pieces of a label: words, except CJK text which may break between any two characters. */
    private fun units(s: String): List<String> {
        val out = ArrayList<String>()
        for (word in s.split(' ', '\u00A0').filter { it.isNotEmpty() }) {
            if (word.codePoints().anyMatch { Character.isIdeographic(it) }) {
                var i = 0
                while (i < word.length) { val n = Character.charCount(word.codePointAt(i)); out.add(word.substring(i, i + n)); i += n }
            } else out.add(word)
        }
        return out
    }

    private fun lines(s: String, p: TextPaint, w: Int, hyphens: Boolean): Int =
        StaticLayout.Builder.obtain(s, 0, s.length, p, w)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .setHyphenationFrequency(if (hyphens) Layout.HYPHENATION_FREQUENCY_NORMAL else Layout.HYPHENATION_FREQUENCY_NONE)
            .setIncludePad(true)
            .build().lineCount

    private fun fitLabels(barW: Int) {
        if (slots.isEmpty()) return
        val inner = (barW - paddingLeft - paddingRight) / slots.size - slots[0].paddingLeft - slots[0].paddingRight
        if (inner <= 0) return
        // measuring face: bold, through a TextView so the system "Bold text" weight adjustment is included
        val probe = TextView(context).apply { typeface = Ui.font(700) }
        val p = TextPaint(probe.paint)
        val texts = slots.map { it.label.text.toString() }
        var chosen = -1f
        var sp = LABEL_SP
        while (sp >= MIN_LABEL_SP - 0.01f) {
            p.textSize = px(sp)
            val ok = texts.all { t -> units(t).all { p.measureText(it) <= inner } && lines(t, p, inner, false) <= 2 }
            if (ok) { chosen = sp; break }
            sp -= 0.5f
        }
        val hyphenate = chosen < 0f
        if (hyphenate) chosen = LABEL_SP
        p.textSize = px(chosen)
        var maxLines = 1
        for (t in texts) maxLines = Math.max(maxLines, Math.min(2, lines(t, p, inner, hyphenate)))
        labelSp = chosen
        labelLines = maxLines
        labelHyphenated = hyphenate
        for (s in slots) {
            s.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, chosen)
            s.label.hyphenationFrequency = if (hyphenate) Layout.HYPHENATION_FREQUENCY_NORMAL else Layout.HYPHENATION_FREQUENCY_NONE
            s.label.minLines = maxLines
        }
    }

    // ------------------------------------------------------------------ one slot

    inner class Slot(ctx: Context, val tab: Tabs.Tab, val index: Int) : LinearLayout(ctx) {
        val isSel = tab == selected
        val pill = FrameLayout(ctx)
        val icon = ImageView(ctx)
        val label: TextView = Ui.text(ctx, ctx.getString(Tabs.labelRes(tab)), LABEL_SP,
            if (isSel) R.color.db_text else R.color.db_text_2, if (isSel) 700 else 400)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            minimumHeight = dp(ctx, SLOT_MIN_DP)
            setPadding(dp(ctx, 2), dp(ctx, 6), dp(ctx, 2), dp(ctx, 6))
            // bounded, rounded ripple (inset 2dp so neighbours' highlights never touch)
            background = RippleDrawable(ColorStateList.valueOf(Ui.rippleColor(ctx)), null,
                Ui.inset(ctx, Ui.round(ctx, 0xFFFFFFFF.toInt(), 16f), 2, 2))
            isClickable = true; isFocusable = true
            isSelected = isSel
            contentDescription = label.text
            if (isSel) pill.background = Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 16f)
            icon.setImageDrawable(Ui.icon(ctx, Tabs.iconRes(tab), if (isSel) R.color.db_accent_text else R.color.db_text_2))
            icon.scaleType = ImageView.ScaleType.CENTER
            pill.addView(icon, Ui.flp(dp(ctx, 24), dp(ctx, 24), Gravity.CENTER))
            addView(pill, lp(dp(ctx, 64), dp(ctx, 32)))
            label.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            label.maxLines = 2
            label.ellipsize = TextUtils.TruncateAt.END
            label.breakStrategy = Layout.BREAK_STRATEGY_BALANCED
            label.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
            label.includeFontPadding = true
            Ui.quiet(label, pill, icon)
            addView(label, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
            setOnClickListener { v ->
                if (isSel) onReselect()
                else { Haptics.tick(v); onSelect(tab) }
            }
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            @Suppress("DEPRECATION")
            info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(0, 1, index, 1, false, isSel)
            info.isSelected = isSel
            info.extras.putCharSequence(ROLE_KEY, context.getString(R.string.clocks_tab_role))
            if (isSel) {
                info.isClickable = false
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            }
        }
    }
}
