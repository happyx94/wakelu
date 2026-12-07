package com.lulabs.wakelu.ui.edit

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Ui

/*
 * One UI style bottom sheet for the edit screen's choosers (lane C2): a rounded db_surface card anchored at the
 * bottom (reachable), title, scrollable body, Cancel / Done buttons. Our own colours (measured in edit.md) so it
 * looks the same on One UI, HyperOS and the emulator.
 */
class EditSheet(private val act: Activity, title: CharSequence?) {
    val dialog = Dialog(act)
    val body: LinearLayout = Ui.vbox(act)
    private val card: LinearLayout = Ui.vbox(act)
    private val buttons: LinearLayout = Ui.hbox(act)
    var onDismiss: (() -> Unit)? = null

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        card.background = Ui.round(act, Ui.color(act, R.color.db_surface), 26f)
        card.clipToOutline = true
        card.setPadding(0, Ui.dp(act, if (title != null) 22 else 12), 0, Ui.dp(act, 8))
        if (title != null) {
            val t = Ui.text(act, title, 19f, R.color.db_text, 600)
            t.setPadding(Ui.dp(act, 24), 0, Ui.dp(act, 24), Ui.dp(act, 10))
            t.isAccessibilityHeading = true
            card.addView(t, Ui.lp(Ui.MATCH, Ui.WRAP))
        }
        val scroll = MaxHeightScrollView(act)
        scroll.maxHeightPx = (act.resources.displayMetrics.heightPixels * 0.62f).toInt()
        // 0.2.0 fix lane F7 (R6 N2): a body taller than the cap fades out at the fold (and at the top once scrolled), so
        // a line cut there (the repeat sheet's summary on a 360x640 dp screen) reads as "scroll for more", not as a
        // half-hidden line. ScrollView draws an edge only while it can scroll that way: a body that fits is unchanged.
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(Ui.dp(act, 28))
        scroll.addView(body, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        card.addView(scroll, Ui.lp(Ui.MATCH, Ui.WRAP))
        buttons.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        buttons.setPadding(Ui.dp(act, 12), Ui.dp(act, 4), Ui.dp(act, 12), 0)
        buttons.visibility = View.GONE
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP))
        val frame = FrameLayout(act)
        val maxW = Ui.dp(act, 560)
        val w = Math.min(act.resources.displayMetrics.widthPixels - Ui.dp(act, 24), maxW)
        frame.addView(card, FrameLayout.LayoutParams(w, Ui.WRAP, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        frame.setPadding(0, 0, 0, Ui.dp(act, 12))
        dialog.setContentView(frame)
        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            win.setGravity(Gravity.BOTTOM)
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.setDimAmount(0.32f)
            win.setWindowAnimations(android.R.style.Animation_InputMethod)
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener { onDismiss?.invoke() }
    }

    /** Add a text button on the right ("Cancel", "Done", "Delete"). [onClick] returns false to keep the sheet open. */
    fun button(label: CharSequence, colorId: Int = R.color.db_accent_text, onClick: () -> Boolean = { true }): TextView {
        buttons.visibility = View.VISIBLE
        val b = Ui.textButton(act, label) { if (onClick()) dialog.dismiss() }
        b.setTextColor(Ui.color(act, colorId))
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
        b.minWidth = Ui.dp(act, 72)
        buttons.addView(b, Ui.lp(Ui.WRAP, Ui.WRAP))
        return b
    }

    fun show() { if (!act.isFinishing && !act.isDestroyed) dialog.show() }
    fun dismiss() { if (dialog.isShowing) dialog.dismiss() }

    // ------------------------------------------------------------------ rows

    /** Section caption inside the sheet ("Interval", "Repeat"). */
    fun caption(s: CharSequence): TextView {
        val t = Ui.text(act, s, 14f, R.color.db_text_2, 500)
        t.setPadding(Ui.dp(act, 24), Ui.dp(act, 12), Ui.dp(act, 24), Ui.dp(act, 4))
        t.isAccessibilityHeading = true
        body.addView(t, Ui.lp(Ui.MATCH, Ui.WRAP))
        return t
    }

    /** Explanation line under the title. */
    fun note(s: CharSequence, colorId: Int = R.color.db_text_2): TextView {
        val t = Ui.text(act, s, 14f, colorId, 400)
        t.setPadding(Ui.dp(act, 24), 0, Ui.dp(act, 24), Ui.dp(act, 8))
        body.addView(t, Ui.lp(Ui.MATCH, Ui.WRAP))
        return t
    }

    /** A radio row (title + optional sub-line); [onClick] gets the row. */
    fun radio(title: CharSequence, sub: CharSequence?, checked: Boolean, onClick: (RadioRow) -> Unit): RadioRow {
        val r = RadioRow(act)
        r.title.text = title
        r.setSub(sub)
        r.checked = checked
        r.setOnClickListener { onClick(r) }
        body.addView(r, Ui.lp(Ui.MATCH, Ui.WRAP))
        return r
    }

    /** A plain action row (title + sub-line), e.g. "System alarm sounds". */
    fun action(title: CharSequence, sub: CharSequence?, onClick: () -> Unit): Ui.Row {
        val r = Ui.row(act, title, sub)
        r.setPadding(Ui.dp(act, 24), Ui.dp(act, 12), Ui.dp(act, 24), Ui.dp(act, 12))
        r.onClick { onClick() }
        body.addView(r, Ui.lp(Ui.MATCH, Ui.WRAP))
        return r
    }

    fun divider() { body.addView(Ui.divider(act, 24, 24)) }

    /** Keep a group of radio rows exclusive: checks [pick], unchecks the rest. */
    fun select(group: List<RadioRow>, pick: RadioRow) { for (r in group) r.checked = r === pick }
}

/** Radio row: ring indicator + title (17sp) + optional sub-line; TalkBack role RadioButton with checked state. */
class RadioRow(ctx: Context) : LinearLayout(ctx) {
    val title: TextView = Ui.text(ctx, null, 17f, R.color.db_text, 400)
    val sub: TextView = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    private val dot = RadioDot(ctx)
    var checked: Boolean = false
        set(v) { field = v; dot.checked = v; refreshDrawableState() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(ctx, 56)
        setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 24), Ui.dp(ctx, 10))
        background = Ui.ripple(ctx, null, 0f)
        isClickable = true; isFocusable = true
        addView(dot, Ui.lp(Ui.dp(ctx, 24), Ui.dp(ctx, 24)).also { it.marginEnd = Ui.dp(ctx, 16) })
        val texts = Ui.vbox(ctx)
        title.ellipsize = TextUtils.TruncateAt.END
        title.maxLines = 2
        texts.addView(title, Ui.lp(Ui.MATCH, Ui.WRAP))
        sub.visibility = View.GONE
        texts.addView(sub, Ui.lp(Ui.MATCH, Ui.WRAP))
        addView(texts, Ui.lp(0, Ui.WRAP, 1f))
        Ui.quiet(dot)
    }

    fun setSub(s: CharSequence?) { sub.text = s; sub.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE }

    override fun getAccessibilityClassName(): CharSequence = android.widget.RadioButton::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = checked
    }

    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.5f }
}

/** The radio ring: db_text_2 ring when off; db_accent ring + dot when on (both >= 3:1 on db_surface, see edit.md). */
class RadioDot(ctx: Context) : View(ctx) {
    var checked = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Ui.dpF(ctx, 2f)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = Math.min(width, height) / 2f - Ui.dpF(context, 2f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = stroke
        p.color = Ui.color(context, if (checked) R.color.db_accent else R.color.db_text_2)
        canvas.drawCircle(cx, cy, r - stroke / 2, p)
        if (checked) {
            p.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy, r * 0.5f, p)
        }
    }
}

/** ScrollView that never grows past [maxHeightPx] (sheet bodies). */
class MaxHeightScrollView(ctx: Context) : ScrollView(ctx) {
    var maxHeightPx = Int.MAX_VALUE
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val cap = if (mode == MeasureSpec.UNSPECIFIED) maxHeightPx else Math.min(size, maxHeightPx)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}
