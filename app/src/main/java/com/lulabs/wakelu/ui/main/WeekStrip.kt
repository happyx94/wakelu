package com.lulabs.wakelu.ui.main

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.ui.kit.TextFit
import com.lulabs.wakelu.ui.kit.Ui
import java.time.DayOfWeek

/**
 * Weekday strip for an alarm card: "S M T W T F S" (日 一 二 … in zh) in locale order. Active days are bold
 * (db_accent_text when the alarm is on, db_text_2 when off); inactive days regular db_text_off; today gets a 3dp dot
 * under its letter when today is one of the alarm's days. Decorative for TalkBack (the card's description carries the repeat summary).
 */
class WeekStrip(ctx: Context) : View(ctx) {
    private var days = 0
    private var today: DayOfWeek = DayOfWeek.MONDAY
    private var order: List<DayOfWeek> = DayOfWeek.values().toList()
    private var letters: List<String> = List(7) { "" }
    private var on = true
    /** Card is selected (select mode, db_selected fill): greys become db_text_2 — db_text_off on db_selected is only
     *  4.00:1 light / 4.11:1 dark (< 4.5, lane A3 measurement); db_text_2 there is 5.46:1 / 6.53:1. */
    private var selected = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, ctx.resources.displayMetrics)
    }
    /** RC7 F-S5b-2: 19 dp is the cell at normal sizes; a bigger font widens it to the widest bold letter + 3 dp
     *  (13 sp CJK glyphs overran fixed 19 dp cells from font ≈1.46 and ran into each other), and if 7 cells no longer
     *  fit the card the letters shrink to the cells (TextFit.stripFit). */
    private val baseCell = Ui.dpF(ctx, 19f)
    private val gap = Ui.dpF(ctx, 3f)
    private val baseSize = paint.textSize
    private var cell = baseCell
    private val dotR = Ui.dpF(ctx, 1.6f)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** [letters] is indexed by DayOfWeek.value - 1 (Fmt.dayLetter order); [order] = Fmt.weekOrder. */
    fun set(days: Int, today: DayOfWeek, order: List<DayOfWeek>, letters: List<String>, on: Boolean, selected: Boolean = false) {
        val relayout = letters != this.letters
        this.days = days; this.today = today; this.order = order; this.letters = letters; this.on = on; this.selected = selected
        if (relayout) requestLayout()
        invalidate()
    }

    private fun widestLetter(): Float {
        paint.textSize = baseSize
        paint.typeface = Ui.font(700)   // active days are bold: the widest case
        var w = 0f
        for (l in letters) w = Math.max(w, paint.measureText(l))
        return w
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val avail = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) 0f
            else (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).toFloat()
        val fit = TextFit.stripFit(widestLetter(), baseCell, gap, avail)
        cell = fit[0]
        paint.textSize = baseSize * fit[1]
        val fm = paint.fontMetrics
        val h = (fm.descent - fm.ascent + Ui.dpF(context, 7f)).toInt()
        setMeasuredDimension(resolveSize((cell * 7).toInt() + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(h + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val ctx = context
        val fm = paint.fontMetrics
        val baseline = paddingTop - fm.ascent
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val grey = if (selected) R.color.db_text_2 else R.color.db_text_off
        val activeColor = Ui.color(ctx, if (on) R.color.db_accent_text else grey)   // R2-S9: off = all greyed
        val idleColor = Ui.color(ctx, grey)
        for (i in 0 until 7) {
            val d = order[i]
            val slot = if (rtl) 6 - i else i
            val cx = paddingLeft + cell * slot + cell / 2
            val active = Days.has(days, d)
            paint.color = if (active) activeColor else idleColor
            paint.typeface = Ui.font(if (active) 700 else 400)
            canvas.drawText(letters[d.value - 1], cx, baseline, paint)
            if (d == today && active) {   // R2-N11: no stray dot under an unselected letter
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, baseline + fm.descent + Ui.dpF(ctx, 3.5f), dotR, paint)
            }
        }
    }
}
