package com.lulabs.wakelu.ui.edit

import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Ui

/*
 * The edit screen's time picker (lane C2): hour : minute wheels (+ an AM/PM wheel in 12-h mode, before the time when
 * [amPmFirst], i.e. zh "上午 6:45"). Looping hour/minute, the 11 <-> 12 AM/PM flip comes from WheelMath's 24-h rows.
 * Tap the selected hour or minute to type it (number keyboard; the hour moves on to the minutes by itself).
 */
class TimeWheelPicker(ctx: Context, private val is24: Boolean, private val amPmFirst: Boolean) : LinearLayout(ctx) {
    /** (hour24, minute) after every step, from any source. */
    var onTimeChanged: ((Int, Int) -> Unit)? = null

    val hourWheel = WheelView(ctx)
    val minuteWheel = WheelView(ctx)
    val amPmWheel: WheelView? = if (is24) null else WheelView(ctx)
    private val colon = ColonView(ctx)
    private val hourEdit = EditText(ctx)
    private val minuteEdit = EditText(ctx)
    private var typing: WheelView? = null
    private val imm = ctx.getSystemService(InputMethodManager::class.java)

    val hour24: Int get() = WheelMath.hour24(hourWheel.currentRow)
    val minute: Int get() = WheelMath.minute(minuteWheel.currentRow)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        val res = ctx.resources
        val text = Ui.color(ctx, R.color.db_text)
        // Selected numerals 50sp (capped at 68dp so big font scales still fit 3 wheels on a 360dp phone).
        val numPx = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 50f, res.displayMetrics), Ui.dpF(ctx, 68f))
        val rowPx = numPx * 1.32f
        val amPx = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, res.displayMetrics), Ui.dpF(ctx, 30f))

        fun style(w: WheelView, size: Float) {
            w.textColor = text; w.textSizePx = size; w.rowHeightPx = rowPx; w.visibleRows = 3.0f
            w.sidePadPx = Ui.dpF(ctx, 14f)
            w.onTouchStart = { commitTyping(true) }
        }
        style(hourWheel, numPx); style(minuteWheel, numPx)
        hourWheel.looping = true; hourWheel.count = if (is24) 24 else 12
        hourWheel.labelFor = { WheelMath.hourLabel(it, is24) }
        hourWheel.widthSamples = listOf("00", "88")
        hourWheel.contentDescription = ctx.getString(R.string.edit_a11y_hour)
        hourWheel.a11yValueFor = {
            val h = if (is24) WheelMath.hour24(it) else WheelMath.hour12(WheelMath.hour24(it))
            res.getQuantityString(R.plurals.edit_a11y_hour_value, h, h)
        }
        hourWheel.typeActionLabel = ctx.getString(R.string.edit_a11y_type_hour)
        hourWheel.onTapSelected = { startTyping(hourWheel) }
        hourWheel.onRowChanged = { _, new, _ ->
            amPmWheel?.let { if (it.currentRow != WheelMath.amPmRow(new)) it.setRow(WheelMath.amPmRow(new), animate = true) }
            notifyTime()
        }

        minuteWheel.looping = true; minuteWheel.count = 60
        minuteWheel.labelFor = { WheelMath.minuteLabel(it) }
        minuteWheel.widthSamples = listOf("00", "88")
        minuteWheel.contentDescription = ctx.getString(R.string.edit_a11y_minute)
        minuteWheel.a11yValueFor = { val m = WheelMath.minute(it); res.getQuantityString(R.plurals.edit_a11y_minute_value, m, m) }
        minuteWheel.typeActionLabel = ctx.getString(R.string.edit_a11y_type_minute)
        minuteWheel.onTapSelected = { startTyping(minuteWheel) }
        minuteWheel.onRowChanged = { _, _, _ -> notifyTime() }

        val am = ctx.getString(R.string.fmt_am)
        val pm = ctx.getString(R.string.fmt_pm)
        amPmWheel?.let { w ->
            style(w, amPx)
            w.looping = false; w.count = 2
            w.shrink = false; w.neighborAlpha = WheelView.AMPM_NEIGHBOR_ALPHA
            w.labelFor = { if (it <= 0) am else pm }
            w.a11yValueFor = { if (it <= 0) am else pm }
            w.widthSamples = listOf(am, pm)
            w.sidePadPx = Ui.dpF(ctx, 10f)
            w.contentDescription = ctx.getString(R.string.edit_a11y_ampm)
            w.onTapSelected = { w.step(if (w.currentRow == 0) 1 else -1) }
            w.onRowChanged = { _, new, user ->
                if (user) {
                    val shift = WheelMath.amPmShift(hourWheel.currentRow, new == 1)
                    if (shift != 0) hourWheel.shiftBy(shift)
                }
                notifyTime()
            }
        }

        colon.textColor = text; colon.textSizePx = numPx; colon.heightPx = (rowPx * 3.0f).toInt()

        val hourBox = boxFor(hourWheel, hourEdit, numPx, rowPx, EditorInfo.IME_ACTION_NEXT)
        val minuteBox = boxFor(minuteWheel, minuteEdit, numPx, rowPx, EditorInfo.IME_ACTION_DONE)
        val gap = Ui.dp(ctx, 6)
        if (amPmWheel != null && amPmFirst) addView(amPmWheel, LayoutParams(Ui.WRAP, Ui.WRAP).apply { marginEnd = gap })
        addView(hourBox, LayoutParams(Ui.WRAP, Ui.WRAP))
        addView(colon, LayoutParams(Ui.WRAP, Ui.WRAP))
        addView(minuteBox, LayoutParams(Ui.WRAP, Ui.WRAP))
        if (amPmWheel != null && !amPmFirst) addView(amPmWheel, LayoutParams(Ui.WRAP, Ui.WRAP).apply { marginStart = gap })
        wireEdits()
    }

    private fun boxFor(w: WheelView, e: EditText, numPx: Float, rowPx: Float, action: Int): FrameLayout {
        val ctx = context
        val box = FrameLayout(ctx)
        box.addView(w, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        e.visibility = View.GONE
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, numPx * 0.86f)
        e.setTextColor(Ui.color(ctx, R.color.db_text))
        e.gravity = Gravity.CENTER
        e.inputType = InputType.TYPE_CLASS_NUMBER
        e.filters = arrayOf(InputFilter.LengthFilter(2))
        e.imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        e.setSelectAllOnFocus(true)
        e.isSingleLine = true
        e.setPadding(0, 0, 0, 0)
        e.background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface_2), 16f, Ui.color(ctx, R.color.db_accent), 2f)
        e.contentDescription = w.contentDescription
        box.addView(e, FrameLayout.LayoutParams(Ui.MATCH, rowPx.toInt(), Gravity.CENTER).apply {
            leftMargin = Ui.dp(ctx, 4); rightMargin = Ui.dp(ctx, 4)
        })
        return box
    }

    private fun wireEdits() {
        hourEdit.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_NEXT || id == EditorInfo.IME_ACTION_DONE) { commitTyping(false); startTyping(minuteWheel); true } else false
        }
        minuteEdit.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_NEXT) { commitTyping(true); true } else false
        }
        hourEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (typing !== hourWheel || !hourEdit.hasFocus()) return
                val txt = s?.toString() ?: ""
                // 0.2 lane W P1: the countdown follows a valid partial entry at once (the wheel row moves on commit)
                WheelMath.typedHour(txt, is24, WheelMath.isPm(hour24))?.let { h -> onTimeChanged?.invoke(h, minute) }
                if (WheelMath.hourEntryComplete(txt, is24)) {
                    hourEdit.post { if (typing === hourWheel) { commitTyping(false); startTyping(minuteWheel) } }
                }
            }
        })
        minuteEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (typing !== minuteWheel || !minuteEdit.hasFocus()) return
                val txt = s?.toString() ?: ""
                WheelMath.typedMinute(txt)?.let { m -> onTimeChanged?.invoke(hour24, m) }   // P1: live countdown
                // P1: "6".."9" can't take a 2nd digit, so they commit at once (WheelMath.minuteEntryComplete)
                if (WheelMath.minuteEntryComplete(txt)) minuteEdit.post { if (typing === minuteWheel) commitTyping(true) }
            }
        })
        val lose = View.OnFocusChangeListener { v, has ->
            if (!has && typing != null && editFor(typing!!) === v) commitTyping(false)
        }
        hourEdit.onFocusChangeListener = lose
        minuteEdit.onFocusChangeListener = lose
    }

    private fun editFor(w: WheelView): EditText = if (w === hourWheel) hourEdit else minuteEdit

    /** Replace the selected value of [w] with a number field and open the keyboard. */
    fun startTyping(w: WheelView) {
        if (typing === w) return
        commitTyping(false)
        val e = editFor(w)
        typing = w
        e.setText(if (w === hourWheel) WheelMath.hourLabel(hourWheel.currentRow, is24) else WheelMath.minuteLabel(minuteWheel.currentRow))
        e.visibility = View.VISIBLE
        w.hideSelected = true
        e.requestFocus()
        e.selectAll()
        e.post { imm?.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT) }
    }

    val isTyping: Boolean get() = typing != null

    /** Apply what was typed (invalid input is dropped) and close the field; [hideIme] also closes the keyboard. */
    fun commitTyping(hideIme: Boolean) {
        val w = typing ?: return
        typing = null
        val e = editFor(w)
        val txt = e.text?.toString() ?: ""
        // 0.2 lane W P1 (QA EMU-vc6 NIT 4, EMU-vc11): a typed value lands AT ONCE. No 200-560 ms glide, so the draft,
        // the countdown and Save read it in the same frame, and a touch that follows can't stop a glide half-way.
        if (w === hourWheel) {
            val pm = WheelMath.isPm(hour24)
            WheelMath.typedHour(txt, is24, pm)?.let { h ->
                if (h != hour24) hourWheel.setRow(WheelMath.nearestRowFor(hourWheel.currentRow, h, 24, true), animate = false)
            }
        } else {
            WheelMath.typedMinute(txt)?.let { m ->
                if (m != minute) minuteWheel.setRow(WheelMath.nearestRowFor(minuteWheel.currentRow, m, 60, true), animate = false)
            }
        }
        w.hideSelected = false
        if (hideIme) imm?.hideSoftInputFromWindow(e.windowToken, 0)
        e.clearFocus()
        e.visibility = View.GONE
        notifyTime()   // P1: the draft always equals the wheels after a commit (drops any typing preview, see wireEdits)
    }

    /** 0.2 lane W P1: commit a typed value and land every wheel's motion, so hour24 / minute (and the draft) are
     *  final before anyone reads them (Save, close / Discard check). Order: hour, minute, then AM/PM (an hour landing
     *  across 11/12 starts an AM/PM glide; a user AM/PM tap's +-12 shift happens in its own onRowChanged, once,
     *  because WheelView.checkRow returns early when the row is unchanged). */
    fun finishInput(hideIme: Boolean) {
        commitTyping(hideIme)
        hourWheel.finishAnim()
        minuteWheel.finishAnim()
        amPmWheel?.finishAnim()
    }

    /** Set the time (no callback storm: one notify at the end). */
    fun setTime(h24: Int, minute: Int, animate: Boolean) {
        val cb = onTimeChanged
        onTimeChanged = null
        hourWheel.setRow(if (animate) WheelMath.nearestRowFor(hourWheel.currentRow, h24, 24, true) else h24, animate)
        minuteWheel.setRow(if (animate) WheelMath.nearestRowFor(minuteWheel.currentRow, minute, 60, true) else minute, animate)
        amPmWheel?.setRow(WheelMath.amPmRow(hourWheel.currentRow), false)
        onTimeChanged = cb
        if (!animate) cb?.invoke(this.hour24, this.minute)
    }

    private fun notifyTime() { onTimeChanged?.invoke(hour24, minute) }
}
