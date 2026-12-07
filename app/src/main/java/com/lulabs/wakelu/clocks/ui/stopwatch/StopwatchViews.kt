package com.lulabs.wakelu.clocks.ui.stopwatch

import android.content.Context
import android.graphics.Paint
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.ui.timer.DigitFit
import com.lulabs.wakelu.ui.kit.Ui

/*
 * Lane U1: the stopwatch laps table. Columns: lap number, lap time, total (SPEC §4), newest first with the live lap on
 * top. Best = db_ok and worst = db_danger, each with an arrow icon AND a word ("Fastest" / "Slowest", 「最快」/「最慢」)
 * on a second line, so the marks never rely on colour alone.
 *
 * Font scale 2.0: one text size for the whole table, fitted so the widest row ("999  1:00:00.00  1:00:00.00" shape)
 * fits the card width (DigitFit), so a column never clips or wraps mid-number. Columns are LTR in every locale.
 */
class LapTable(ctx: Context) : LinearLayout(ctx) {
    private val header = Ui.hbox(ctx)
    private val hLap = col(ctx, R.color.db_text_2, Gravity.START)
    private val hTime = col(ctx, R.color.db_text_2, Gravity.END)
    private val hTotal = col(ctx, R.color.db_text_2, Gravity.END)
    private val rowsBox = Ui.vbox(ctx)
    private val rows = ArrayList<LapRowView>()
    private val probe = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum"; typeface = Ui.font(400) }
    private var textPx = 0f
    private var numW = 0
    private var sampleTime = "00:00.00"
    private var fitKey = ""

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        hLap.text = ctx.getString(R.string.clocks_u1_col_lap)
        hTime.text = ctx.getString(R.string.clocks_u1_col_time)
        hTotal.text = ctx.getString(R.string.clocks_u1_col_total)
        for (t in listOf(hLap, hTime, hTotal)) { t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); t.typeface = Ui.font(500) }
        header.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 14), Ui.dp(ctx, 20), Ui.dp(ctx, 10))
        header.addView(hLap, Ui.lp(Ui.WRAP, Ui.WRAP))
        header.addView(hTime, Ui.lp(0, Ui.WRAP, 1f))
        header.addView(hTotal, Ui.lp(0, Ui.WRAP, 1f))
        header.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(header, Ui.lp(Ui.MATCH, Ui.WRAP))
        addView(Ui.divider(ctx, 20, 20))
        addView(rowsBox, Ui.lp(Ui.MATCH, Ui.WRAP))
    }

    /** Show [lines] (already newest first, the live one on top). Reuses row views. */
    fun bind(lines: List<LapLine>) {
        while (rows.size < lines.size) {
            val r = LapRowView(context)
            rows.add(r); rowsBox.addView(r, Ui.lp(Ui.MATCH, Ui.WRAP))
            if (textPx > 0f) r.size(textPx, numW)
        }
        while (rows.size > lines.size) { val r = rows.removeAt(rows.size - 1); rowsBox.removeView(r) }
        for ((i, l) in lines.withIndex()) rows[i].bind(l)
        val widest = lines.maxByOrNull { it.split.length }?.split ?: "00:00.00"
        val s = DigitFit.shape(widest)
        if (s.length > sampleTime.length) { sampleTime = s; requestLayout() }
    }

    /** Update only the live row (every frame while running). */
    fun bindLive(l: LapLine) { if (rows.isNotEmpty() && l.current) rows[0].bindTimes(l) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val avail = MeasureSpec.getSize(widthMeasureSpec) - Ui.dp(context, 40)
            val mx = DigitFit.capped(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics), Ui.dpF(context, 30f))
            val key = "$avail|$mx|$sampleTime"
            if (key != fitKey) {
                fitKey = key
                val gap = Ui.dpF(context, 16f)
                val px = DigitFit.fit(avail.toFloat(), mx, Ui.dpF(context, 11f)) { sz ->
                    probe.textSize = sz
                    probe.measureText("000") + 2 * probe.measureText(sampleTime) + 2 * gap
                }
                probe.textSize = px
                textPx = px
                numW = (probe.measureText("000") + gap).toInt() + 1
                for (r in rows) r.size(px, numW)
                hLap.minWidth = numW
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Column header: up to 2 lines, so 「單圈時間」 / "Lap time" never clips at font scale 2.0. */
    private fun col(ctx: Context, colorId: Int, g: Int): TextView = Ui.text(ctx, null, 14f, colorId, 500).apply {
        gravity = g or Gravity.CENTER_VERTICAL; maxLines = 2
    }
}

/** One laps-table row: number, lap time, total; a mark line (icon + word) under it for the fastest / slowest lap. */
class LapRowView(ctx: Context) : LinearLayout(ctx) {
    private val line = Ui.hbox(ctx)
    private val num = cell(ctx, Gravity.START)
    private val lap = cell(ctx, Gravity.END)
    private val total = cell(ctx, Gravity.END)
    private val markRow = Ui.hbox(ctx)
    private val markIcon = ImageView(ctx)
    private val markText = Ui.text(ctx, null, 13f, R.color.db_ok, 600)
    private var shownMark: LapMark? = null
    private var describedSec = ""

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 20), Ui.dp(ctx, 10))
        minimumHeight = Ui.dp(ctx, 48)
        line.addView(num, Ui.lp(Ui.WRAP, Ui.WRAP))
        line.addView(lap, Ui.lp(0, Ui.WRAP, 1f))
        line.addView(total, Ui.lp(0, Ui.WRAP, 1f))
        addView(line, Ui.lp(Ui.MATCH, Ui.WRAP))
        markRow.addView(markIcon, Ui.lp(Ui.dp(ctx, 18), Ui.dp(ctx, 18)))
        markRow.addView(markText, Ui.lp(Ui.WRAP, Ui.WRAP).apply { marginStart = Ui.dp(ctx, 4) })
        markRow.visibility = View.GONE
        addView(markRow, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 2) })
        for (v in listOf(line, markRow)) v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isFocusable = true
    }

    fun size(px: Float, numW: Int) {
        for (t in listOf(num, lap, total)) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        num.minWidth = numW
        markRow.setPadding(numW, 0, 0, 0)
    }

    fun bind(l: LapLine) {
        val ctx = context
        num.text = l.number
        bindTimes(l)
        val base = if (l.current) R.color.db_accent_text else R.color.db_text
        num.setTextColor(Ui.color(ctx, if (l.current) R.color.db_accent_text else R.color.db_text_2))
        lap.setTextColor(Ui.color(ctx, when (l.mark) { LapMark.BEST -> R.color.db_ok; LapMark.WORST -> R.color.db_danger; LapMark.NONE -> base }))
        total.setTextColor(Ui.color(ctx, if (l.current) R.color.db_accent_text else R.color.db_text_2))
        if (l.mark != shownMark) {
            shownMark = l.mark
            when (l.mark) {
                LapMark.NONE -> markRow.visibility = View.GONE
                LapMark.BEST -> {
                    markRow.visibility = View.VISIBLE
                    markIcon.setImageDrawable(Ui.icon(ctx, R.drawable.ic_clocks_u1_fastest, R.color.db_ok))
                    markText.text = ctx.getString(R.string.clocks_u1_fastest); markText.setTextColor(Ui.color(ctx, R.color.db_ok))
                }
                LapMark.WORST -> {
                    markRow.visibility = View.VISIBLE
                    markIcon.setImageDrawable(Ui.icon(ctx, R.drawable.ic_clocks_u1_slowest, R.color.db_danger))
                    markText.text = ctx.getString(R.string.clocks_u1_slowest); markText.setTextColor(Ui.color(ctx, R.color.db_danger))
                }
            }
        }
        describe(l)
    }

    /** Times only (the live row, every frame); the TalkBack text follows once per shown second. */
    fun bindTimes(l: LapLine) {
        if (lap.text.toString() != l.lap) lap.text = l.lap
        if (total.text.toString() != l.split) total.text = l.split
        val sec = l.lap.substringBefore('.')
        if (l.current && sec != describedSec) describe(l)
    }

    private fun describe(l: LapLine) {
        val ctx = context
        describedSec = l.lap.substringBefore('.')
        var d = ctx.getString(R.string.clocks_u1_lap_row_a11y, l.number, l.lap, l.split)
        if (l.current) d = ctx.getString(R.string.clocks_u1_current_lap) + ctx.getString(R.string.clocks_u1_sub_sep) + d
        when (l.mark) {
            LapMark.BEST -> d += ctx.getString(R.string.clocks_u1_sub_sep) + ctx.getString(R.string.clocks_u1_fastest)
            LapMark.WORST -> d += ctx.getString(R.string.clocks_u1_sub_sep) + ctx.getString(R.string.clocks_u1_slowest)
            LapMark.NONE -> {}
        }
        contentDescription = d
    }

    private fun cell(ctx: Context, g: Int): TextView = Ui.text(ctx, null, 16f, R.color.db_text, 400).apply {
        gravity = g or Gravity.CENTER_VERTICAL
        fontFeatureSettings = "tnum"
        maxLines = 1
        includeFontPadding = false
    }
}
