package com.lulabs.wakelu.ui.main

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * One alarm as a One UI card: label, big light time with a small AM/PM (before the time in zh), weekday strip (or
 * the date for a one-off), series line, a state pill ("Skipping Mon 6:45 · Undo" / "Paused until Nov 20 · Resume"),
 * and a switch. Selection mode swaps the switch for a round checkbox (left); reorder mode shows up/down buttons.
 * Text binding lives in AlarmCardBind.kt.
 */
class AlarmCard(ctx: Context, internal val cb: ListCallbacks) : LinearLayout(ctx) {
    var alarmId = 0L; internal set
    internal var mode = ListMode.NORMAL
    internal var dim = false
    val check = OneUiCheck(ctx)
    internal val body = Ui.vbox(ctx)
    internal val label = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    internal val timeRow = LinearLayout(ctx)
    internal val ampmBefore = Ui.text(ctx, null, 17f, R.color.db_text, 400)
    internal val time = Ui.text(ctx, null, 42f, R.color.db_text, 300)
    internal val ampmAfter = Ui.text(ctx, null, 17f, R.color.db_text, 400)
    internal val strip = WeekStrip(ctx)
    internal val repeat = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    internal val series = Ui.text(ctx, null, 13f, R.color.db_text_2, 400)
    internal val badge = Ui.text(ctx, null, 13f, R.color.db_accent_text, 500)
    val sw = OneUiSwitch(ctx)
    internal val reorder = Ui.vbox(ctx)
    internal val up = Ui.iconButton(ctx, R.drawable.ic_ui_up, ctx.getString(R.string.main_move_up)) { cb.onMoveAlarm(alarmId, -1) }
    internal val down = Ui.iconButton(ctx, R.drawable.ic_ui_down, ctx.getString(R.string.main_move_down)) { cb.onMoveAlarm(alarmId, 1) }
    private val fill = GradientDrawable()
    private var flashAnim: ValueAnimator? = null
    internal var badgeAction: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        fill.cornerRadius = Ui.dpF(ctx, Ui.CARD_RADIUS)
        fill.setColor(Ui.color(ctx, R.color.db_surface))
        background = Ui.ripple(ctx, fill, Ui.CARD_RADIUS)
        setPadding(dp(ctx, 8), dp(ctx, 12), dp(ctx, 6), dp(ctx, 12))
        minimumHeight = dp(ctx, 96)
        isClickable = true; isFocusable = true

        check.visibility = View.GONE
        check.onUserToggle = { _, on -> cb.onSelect(alarmId, on) }
        addView(check, lp(dp(ctx, 48), dp(ctx, 48)))

        label.maxLines = 1; label.ellipsize = TextUtils.TruncateAt.END
        body.addView(label, lp(MATCH, WRAP))
        timeRow.orientation = HORIZONTAL   // default TOP gravity -> baseline alignment works
        time.includeFontPadding = false
        time.letterSpacing = -0.01f
        timeRow.addView(ampmBefore, lp(WRAP, WRAP).margins(ctx, 0, 0, 6, 0))
        timeRow.addView(time, lp(WRAP, WRAP))
        timeRow.addView(ampmAfter, lp(WRAP, WRAP).margins(ctx, 6, 0, 0, 0))
        body.addView(timeRow, lp(WRAP, WRAP).margins(ctx, 0, 2, 0, 0))
        body.addView(strip, lp(WRAP, WRAP).margins(ctx, 0, 6, 0, 0))
        repeat.maxLines = 2; repeat.ellipsize = TextUtils.TruncateAt.END
        body.addView(repeat, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
        series.maxLines = 2; series.ellipsize = TextUtils.TruncateAt.END
        body.addView(series, lp(MATCH, WRAP).margins(ctx, 0, 2, 0, 0))
        badge.gravity = Gravity.CENTER_VERTICAL
        badge.minHeight = dp(ctx, 48)
        badge.maxLines = 2; badge.ellipsize = TextUtils.TruncateAt.END
        // HyperOS QA R-S2: background first (its InsetDrawable padding would wipe the sides), then the 14dp padding.
        badge.background = Ui.ripple(ctx, Ui.inset(ctx, Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 16f), 0, 8), 16f)
        badge.setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
        badge.isClickable = true; badge.isFocusable = true
        badge.setOnClickListener { Haptics.tick(it); badgeAction?.invoke() }
        body.addView(badge, lp(WRAP, WRAP).margins(ctx, -2, 2, 0, 0))
        addView(body, lp(0, WRAP, 1f).margins(ctx, 12, 0, 4, 0))

        sw.onUserToggle = { _, on -> cb.onToggle(alarmId, on) }
        addView(sw, lp(dp(ctx, 60), dp(ctx, 56)))
        reorder.addView(up, lp(dp(ctx, 48), dp(ctx, 48)))
        reorder.addView(down, lp(dp(ctx, 48), dp(ctx, 48)))
        reorder.visibility = View.GONE
        addView(reorder, lp(WRAP, WRAP))

        Ui.quiet(label, timeRow, strip, repeat, series)
        setOnClickListener {
            when (mode) {
                ListMode.NORMAL -> cb.onCardClick(alarmId)
                ListMode.SELECT -> check.toggle()
                ListMode.REORDER -> {}
            }
        }
        setOnLongClickListener {
            when (mode) {
                ListMode.NORMAL -> { Haptics.longPress(this); cb.onCardLongClick(alarmId); true }
                ListMode.SELECT -> { check.toggle(); true }
                ListMode.REORDER -> false
            }
        }
    }

    fun setSelectedLook(selected: Boolean) {
        flashAnim?.cancel()
        fill.setColor(Ui.color(context, if (selected) R.color.db_selected else R.color.db_surface))
    }

    /** Briefly pulse the card (Nav.EXTRA_HIGHLIGHT). */
    fun flash() {
        val a = Ui.color(context, R.color.db_surface); val b = Ui.color(context, R.color.db_selected)
        val ev = ArgbEvaluator()
        flashAnim?.cancel()
        flashAnim = ValueAnimator.ofFloat(0f, 1f, 0f, 1f, 0f).apply {
            duration = 1600
            addUpdateListener { fill.setColor(ev.evaluate(it.animatedValue as Float, a, b) as Int) }
            start()
        }
    }

    internal fun boldTail(head: String, tail: String): CharSequence {
        // QA EMU vc3 N26: the action never splits across lines ("Dismiss" / "now"); the dot stays with the head.
        val sb = SpannableStringBuilder(head).append("\u00A0\u00A0·  ")
        val st = sb.length
        // QA HyperOS vc4 V4-N4: CJK may break between any two characters, so join them with U+2060 (word joiner).
        val t = tail.replace(' ', '\u00A0')
        val joined = StringBuilder()
        for ((i, c) in t.withIndex()) {
            if (i > 0 && isCjk(t[i - 1]) && isCjk(c)) joined.append('\u2060')
            joined.append(c)
        }
        sb.append(joined)
        sb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun isCjk(c: Char): Boolean = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u9FFF' || c in '\uF900'..'\uFAFF'
}
