package com.lulabs.wakelu.clocks.ui.timer

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.util.Fmt

/*
 * Lane U1: one running / paused / ringing / stopped timer on the Timer tab (bound from a TimerCard).
 *
 *   [name (tap = rename) ................................ (more)]
 *   (ring + play/pause/stop)   4:12            <- big tabular digits, auto-fitted, ceil seconds
 *                              Ends 4:32 PM · Round 2 of 3
 *                          [+1 min] [Reset]    <- wrap onto a second line at large font sizes
 *
 * On a 393 dp HyperOS: card 361 dp - 2 x 20 dp padding - 72 dp ring - 16 dp gap = 233 dp for the digits (FitCases).
 * The digits are redrawn only when the shown second changes (TimerCard.key); the status line only when the state does.
 */
class TimerCardView(ctx: Context, val timerId: String, private val onAction: (String, CardAction, View) -> Unit,
                    private val onMenu: (String, View) -> Unit) : LinearLayout(ctx) {
    private val nameView: TextView = Ui.text(ctx, null, 17f, R.color.db_text, 500)
    private val more: ImageView = Ui.iconButton(ctx, R.drawable.ic_ui_more, ctx.getString(R.string.clocks_u1_more), R.color.db_text_2) {
        onMenu(timerId, it)
    }
    val ring = RingButton(ctx)
    val digits = FitDigitsView(ctx, maxSp = 56f, capDp = 96f, minDp = 24f)
    private val status: TextView = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    private val buttons = FlowRow(ctx)
    private var shownKey = Long.MIN_VALUE
    private var shownTone: CardTone? = null
    private var shownButtons: List<CardAction> = emptyList()
    private var shownStatus = ""
    private var shownName: String? = null
    private var shownAddMinute: Boolean? = null
    var card: TimerCard? = null; private set

    init {
        orientation = VERTICAL
        background = Ui.cardBg(ctx)
        setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 16))
        val top = Ui.hbox(ctx)
        nameView.minHeight = Ui.dp(ctx, 48)
        nameView.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        nameView.background = Ui.ripple(ctx, null, 12f)
        nameView.isClickable = true; nameView.isFocusable = true
        nameView.setOnClickListener { onAction(timerId, CardAction.RENAME, it) }
        top.addView(nameView, Ui.lp(0, Ui.WRAP, 1f))
        top.addView(more, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))
        addView(top, Ui.lp(Ui.MATCH, Ui.WRAP))

        val mid = Ui.hbox(ctx)
        mid.setPadding(0, Ui.dp(ctx, 4), Ui.dp(ctx, 12), 0)
        ring.setOnClickListener { v -> card?.let { Haptics.confirm(v); onAction(timerId, it.primary, v) } }
        mid.addView(ring, Ui.lp(Ui.dp(ctx, 72), Ui.dp(ctx, 72)))
        val texts = Ui.vbox(ctx)
        digits.setTextColor(Ui.color(ctx, R.color.db_text))
        texts.addView(digits, Ui.lp(Ui.MATCH, Ui.WRAP))
        texts.addView(status, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 2) })
        mid.addView(texts, Ui.lp(0, Ui.WRAP, 1f).apply { marginStart = Ui.dp(ctx, 16) })
        addView(mid, Ui.lp(Ui.MATCH, Ui.WRAP))

        buttons.setPadding(0, 0, Ui.dp(ctx, 12), 0)
        addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 12) })
    }

    /** Briefly outline this card in db_accent (4.70:1 light / 6.47:1 dark on db_surface) after a notification tap
     *  opened the tab for it (Clocks.EXTRA_TIMER_ID). */
    fun flash() {
        val ctx = context
        background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface), Ui.CARD_RADIUS, Ui.color(ctx, R.color.db_accent), 2f)
        removeCallbacks(unflash)
        postDelayed(unflash, 1600L)
    }
    private val unflash = Runnable { background = Ui.cardBg(context) }

    /** Bind [c]; cheap when nothing visible changed (called on every tick). */
    fun bind(c: TimerCard, units: Units, spoken: Units = units) {
        card = c
        val ctx = context
        if (c.key != shownKey || c.tone != shownTone) {
            shownKey = c.key
            digits.sample = c.sample
            digits.text = c.big
            digits.contentDescription = if (c.tone == CardTone.RINGING)
                ctx.getString(R.string.clocks_u1_over_a11y, DurationWords.short(c.overtimeMs, spoken))
            else ctx.getString(R.string.clocks_u1_left_a11y, DurationWords.short(TimerCards.ceilSeconds(c.remainingMs) * 1000L, spoken))
        }
        ring.ring.progress = c.progress
        val display = c.name.ifEmpty { DurationWords.short(c.lengthMs, units) }
        if (display != shownName) {
            shownName = display
            nameView.text = display
            nameView.setTextColor(Ui.color(ctx, if (c.name.isEmpty()) R.color.db_text_2 else R.color.db_text))
            nameView.contentDescription = ctx.getString(R.string.clocks_u1_action_for, ctx.getString(R.string.clocks_u1_rename), display)
            more.contentDescription = ctx.getString(R.string.clocks_u1_action_for, ctx.getString(R.string.clocks_u1_more), display)
        }
        if (c.tone != shownTone) {
            shownTone = c.tone
            val (arc, glyphRes, glyphColor, digitColor) = when (c.tone) {
                CardTone.RUNNING -> Quad(R.color.db_accent, R.drawable.ic_clocks_u1_pause, R.color.db_accent_text, R.color.db_text)
                CardTone.PAUSED -> Quad(R.color.db_text_off, R.drawable.ic_clocks_u1_play, R.color.db_accent_text, R.color.db_text_2)
                CardTone.RINGING -> Quad(R.color.db_danger, R.drawable.ic_clocks_u1_stop, R.color.db_danger, R.color.db_danger)
                CardTone.IDLE -> Quad(R.color.db_text_off, R.drawable.ic_clocks_u1_play, R.color.db_accent_text, R.color.db_text_2)
            }
            ring.ring.arcColor = Ui.color(ctx, arc)
            ring.setGlyph(glyphRes, glyphColor, ctx.getString(R.string.clocks_u1_action_for, label(ctx, c.primary), display))
            digits.setTextColor(Ui.color(ctx, digitColor))
            status.setTextColor(Ui.color(ctx, if (c.tone == CardTone.RINGING) R.color.db_danger else R.color.db_text_2))
            status.typeface = Ui.font(if (c.tone == CardTone.RINGING) 600 else 400)
        } else {
            ring.contentDescription = ctx.getString(R.string.clocks_u1_action_for, label(ctx, c.primary), display)
        }
        val st = statusText(ctx, c)
        if (st != shownStatus) { shownStatus = st; status.text = st }
        if (c.buttons != shownButtons || c.addMinuteEnabled != shownAddMinute) {
            shownButtons = c.buttons; shownAddMinute = c.addMinuteEnabled
            buttons.removeAllViews()
            for (a in c.buttons) buttons.addView(button(ctx, a, c.addMinuteEnabled))
        }
    }

    private fun statusText(ctx: Context, c: TimerCard): String {
        val base = when (c.tone) {
            CardTone.RUNNING -> c.endsAtWall?.let { ctx.getString(R.string.clocks_u1_ends, Fmt.timeFull(ctx, it)) } ?: ""
            CardTone.PAUSED -> ctx.getString(R.string.clocks_u1_paused)
            CardTone.RINGING -> ctx.getString(R.string.clocks_u1_times_up)
            CardTone.IDLE -> ctx.getString(R.string.clocks_u1_not_started)
        }
        if (!c.showsRound) return base
        val round = if (c.repeatTotal == 0) ctx.getString(R.string.clocks_u1_round_forever, c.round)
                    else ctx.getString(R.string.clocks_u1_round, c.round, c.repeatTotal)
        return if (base.isEmpty()) round else base + ctx.getString(R.string.clocks_u1_sub_sep) + round
    }

    private fun button(ctx: Context, a: CardAction, addMinuteEnabled: Boolean): View {
        val b = if (a == CardAction.DELETE) U1Buttons.danger(ctx, label(ctx, a)) { v -> Haptics.tick(v); onAction(timerId, a, v) }
                else U1Buttons.tonal(ctx, label(ctx, a)) { v -> Haptics.tick(v); onAction(timerId, a, v) }
        if (a == CardAction.ADD_MINUTE) {
            b.contentDescription = ctx.getString(R.string.clocks_u1_add_minute_a11y)
            b.isEnabled = addMinuteEnabled
            b.alpha = if (addMinuteEnabled) 1f else 0.38f
        }
        return b
    }

    companion object {
        fun label(ctx: Context, a: CardAction): String = ctx.getString(when (a) {
            CardAction.START -> R.string.clocks_u1_start
            CardAction.PAUSE -> R.string.clocks_u1_pause
            CardAction.RESUME -> R.string.clocks_u1_resume
            CardAction.STOP -> R.string.clocks_u1_stop
            CardAction.ADD_MINUTE -> R.string.clocks_u1_add_minute
            CardAction.RESET -> R.string.clocks_u1_reset
            CardAction.RESTART -> R.string.clocks_u1_restart
            CardAction.EDIT -> R.string.clocks_u1_edit
            CardAction.RENAME -> R.string.clocks_u1_rename
            CardAction.SOUND -> R.string.clocks_u1_timer_sound
            CardAction.DELETE -> R.string.clocks_u1_delete
        })
    }
}

private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)
