package com.lulabs.wakelu.clocks.rt

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the "Time's up" screen for timers. Opened by the ring notification's
 * full-screen intent (locked / screen off), or by TimerRingService over the app when the app is in front.
 * Always dark (the alarm ring screen's colours, ring_*), over the lock screen without dismissing the keyguard.
 * One block per ringing timer (most overtime first): name, "Time's up", overtime counting up (-0:42), and
 * Stop / +1 min / Restart (>= 56 dp tall). "Stop all" when more than one rings. Scrolls, so font scale 2.0 never clips.
 * Follows the store: a timer that stops ringing (dismissed elsewhere, timed out) leaves; none left -> the screen closes.
 * Back is blocked while something rings (like the alarm ring screen); Home leaves it ringing in the notification.
 * F9 (R1b N-5): while an alarm rings it steps aside (RingScreen.stepAside, checked in onResume and on every store
 * change, so also on the committed alarm-start edge): visible -> the alarm's ring screen to the front, then close;
 * behind it -> close. The timer re-alerts on the queue-empty edge (the ring service opens it in-app again).
 */
class TimerRingActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }
    private var backCb: Any? = null
    private lateinit var list: LinearLayout
    private lateinit var stopAll: TextView
    private var shownIds: List<String> = emptyList()
    private val overtimeViews = HashMap<String, TextView>()
    /** onStart..onStop (F9 N-5: a visible screen hands the front to the alarm's ring screen before it closes). */
    private var started = false
    private val tick = object : Runnable {
        override fun run() {
            updateOvertime()
            handler.postDelayed(this, 1_000L - System.currentTimeMillis() % 1_000L + 20)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView
        window.setDecorFitsSystemWindows(false)
        // dark screen: light status / navigation bar icons
        window.insetsController?.setSystemBarsAppearance(0,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        title = getString(R.string.clocks_a_times_up)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.ring_bg))
            val p = dp(20)
            setPadding(p, dp(12), p, dp(16))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(dp(20) + i.left, dp(12) + i.top, dp(20) + i.right, dp(16) + i.bottom)
            insets
        }
        val header = text(getString(R.string.clocks_a_times_up), 20f, R.color.ring_text_2, Typeface.BOLD).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            isAccessibilityHeading = true
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        // 1.0 FXA (P2-S4): the cards sit in the middle of the screen like the alarm ring screen (fillViewport stretches
        // the list to the viewport while it's shorter, the gravity centres the cards in it); taller lists scroll.
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        stopAll = button(getString(R.string.clocks_a_action_stop_all), primary = true) {
            Clocks.dismissAllRinging(this)
        }
        root.addView(stopAll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = android.window.OnBackInvokedCallback { /* blocked while ringing */ }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            backCb = cb
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        started = true
        showing = true
        Clocks.addListener(listener)
        refresh()
        handler.post(tick)
        // visible now: a foreground-service start is allowed (recovers a heads-up-only fallback ring) and the service
        // swaps the heads-up / full-screen notification for the quiet one
        TimerRing.sync(this, "ring-screen")
    }

    override fun onResume() {
        super.onResume()
        stepAside(Clocks.ringCtx(this).alarmRinging)     // F9 (N-5): e.g. brought back while an alarm rings
    }

    override fun onStop() {
        started = false
        Clocks.removeListener(listener)
        handler.removeCallbacks(tick)
        showing = false
        // left while it still rings (Home, another app): the service brings the heads-up / full-screen intent back
        val interactive = try { getSystemService(android.os.PowerManager::class.java)?.isInteractive != false } catch (e: Exception) { true }
        if (!isFinishing && interactive) TimerRing.sync(this, "ring-screen-left")
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) (backCb as? android.window.OnBackInvokedCallback)?.let {
            try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } catch (e: Exception) { }
        }
        super.onDestroy()
    }

    @Deprecated("Back is blocked while ringing (API < 33 path)")
    override fun onBackPressed() { /* blocked while ringing */ }

    /** Rebuild the blocks when the set of ringing timers changed; close when none rings. */
    private fun refresh() {
        val snap = Clocks.snapshot(this)
        val n = Clocks.now(this)
        val d = RingPlan.decide(snap, n, Clocks.ringCtx(this))   // D-T3b deadlines (side marks + alarm state)
        if (d.ringing.isEmpty()) { finish(); return }
        if (stepAside(d.alarmRinging)) return                     // F9 (N-5): never over the alarm's ring screen
        if (d.ringing != shownIds) {
            shownIds = d.ringing
            list.removeAllViews()
            overtimeViews.clear()
            val compact = d.ringing.size > 1                       // P2-S4: two cards still fit a 640 dp screen
            for (id in d.ringing) snap.state.timer(id)?.let { list.addView(block(it, compact)) }
        }
        stopAll.visibility = if (d.ringing.size > 1) View.VISIBLE else View.GONE
        updateOvertime()
    }

    /** F9 (R1b N-5): RingScreen.stepAside; true = closing. */
    private fun stepAside(alarmRinging: Boolean): Boolean {
        if (isFinishing) return true
        when (RingScreen.stepAside(alarmRinging, started)) {
            RingScreen.Act.STAY -> return false
            RingScreen.Act.FINISH_OPEN_ALARM -> com.lulabs.wakelu.alarm.Ringer.openRingScreenIfRinging(this)
            RingScreen.Act.FINISH -> {}
        }
        android.util.Log.i("Wakelu", "timer ring screen steps aside: an alarm is ringing (visible=$started)")
        finish()
        return true
    }

    private fun updateOvertime() {
        if (overtimeViews.isEmpty()) return
        val snap = ClocksStore.snap(this)
        val n = Clocks.now(this)
        for ((id, v) in overtimeViews) {
            val t = snap.state.timer(id) ?: continue
            val c = TimerEngine.current(t, n)
            if (c.phase != TimerPhase.RINGING) continue
            v.text = overtimeText(TimerEngine.overtime(c, n))
        }
        // a timer may have timed out / been dismissed since the last change: let the store say so
        val d = RingPlan.decide(snap, n, Clocks.ringCtx(this))   // D-T3b deadlines (side marks + alarm state)
        if (d.ringing != shownIds) handler.post { if (!isFinishing && !isDestroyed) refresh() }   // posted: never recursive
    }

    private fun block(t: TimerItem, compact: Boolean): View {
        val name = ClocksNotifs.nameOf(this, t.name, t.lengthMs)
        val spokenName = ClocksNotifs.spokenName(this, t.name, t.lengthMs)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(getColor(R.color.ring_snooze_bg))
            }
        }
        val title = text(name, 26f, R.color.ring_text, Typeface.BOLD).apply {
            contentDescription = getString(R.string.clocks_a_ring_cd, spokenName)
        }
        box.addView(title)
        // 1.0 FXA (P2-S4): the overtime is sized like the alarm ring's time (dimens_ring: a ring_time_h tall box,
        // autosized up to ring_time_max = 88 sp, 112 sp on screens >= 720 dp tall) instead of a fixed 52 sp; one line,
        // shrinks to fit the card width ("−1:02:03") and never below 40 sp (FXR: or 80 % of its box). U+2212 minus (P2-N4), tabular digits.
        // Several ringing at once: 2/3 of that (box 64 / 80 dp), so two cards + Stop all fit without scrolling.
        val boxH = resources.getDimensionPixelSize(R.dimen.ring_time_h).let { if (compact) it * 2 / 3 else it }
        val over = text("", 52f, R.color.ring_late, Typeface.BOLD).apply {     // text: updateOvertime (refresh)
            fontFeatureSettings = "tnum"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO    // ticks every second: not read aloud
            maxLines = 1
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            val maxPx = resources.getDimensionPixelSize(R.dimen.ring_time_max).let { if (compact) it * 2 / 3 else it }
            val minPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, OVERTIME_MIN_SP, resources.displayMetrics).toInt()
            // 1.0 FXR (REL N3): the floor is also capped at 80 % of the box (OvertimeFit), so 40 sp under LINEAR font
            // scaling (API 31-33: 69 dp at 1.73, 80 dp at 2.0) can't overflow the 64 dp compact box and cut the digits.
            val lo = OvertimeFit.floorPx(minPx, maxPx, boxH)   // the platform throws unless 0 < min < max: never on this screen
            try {
                if (lo in 1 until maxPx) setAutoSizeTextTypeUniformWithConfiguration(lo, maxPx, maxOf(1, dp(2)), TypedValue.COMPLEX_UNIT_PX)
                else setTextSize(TypedValue.COMPLEX_UNIT_PX, maxOf(1, maxPx).toFloat())
            } catch (e: IllegalArgumentException) { setTextSize(TypedValue.COMPLEX_UNIT_SP, 52f) }
        }
        overtimeViews[t.id] = over
        box.addView(over, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, boxH)
            .apply { topMargin = dp(4); bottomMargin = dp(8) })
        val minute = button(getString(R.string.clocks_a_action_add_minute), primary = false) { Clocks.addMinute(this, t.id) }
            .apply { contentDescription = getString(R.string.clocks_a_cd_add_minute, spokenName) }
        val restart = button(getString(R.string.clocks_a_action_restart), primary = false) { Clocks.restart(this, t.id) }
            .apply { contentDescription = getString(R.string.clocks_a_cd_restart, spokenName) }
        val stop = button(getString(R.string.clocks_a_action_stop), primary = true) { Clocks.dismiss(this, t.id) }
            .apply { contentDescription = getString(R.string.clocks_a_cd_stop, spokenName) }
        // 1.0 FXA (P2-S5, replaces FX4's fontScale >= 1.3 switch): RingButtonRow measures each label with its real
        // paint against the width it would get and picks one row / Stop above +1 min + Restart / one per row, so no
        // label breaks mid-word at any font scale, screen width or system font, and no pill is clipped (no baseline
        // alignment; equal heights per row). TalkBack reads Stop first whenever Stop sits above the others.
        box.addView(RingButtonRow(this, minute, restart, stop, dp(8)),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(box)
        }
    }

    // ------------------------------------------------------------------------------------------------ view helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun text(s: CharSequence, sp: Float, colorRes: Int, style: Int): TextView = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(getColor(colorRes))
        setTypeface(Typeface.DEFAULT, style)
    }

    /** >= 56 dp tall, >= 48 dp wide, multi-line (font scale 2.0 wraps instead of clipping). Primary = white on
     *  ring_notif_accent (#2F6FE0, 4.7:1); secondary = white on ring_bg with the ring_snooze_stroke outline.
     *  FX4 (UX-M1): pressed, the primary darkens (20 % black ripple: white on #2659B3 = 6.64:1; the white ripple gave
     *  3.32:1); the secondary keeps the white ripple (10.86:1 over ring_bg). */
    private fun button(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(getColor(R.color.ring_text))
        minHeight = dp(56)
        minimumHeight = dp(56)
        minWidth = dp(48)
        minimumWidth = dp(48)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        isClickable = true
        isFocusable = true
        val shape = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            if (primary) setColor(getColor(R.color.ring_notif_accent))
            else { setColor(getColor(R.color.ring_bg)); setStroke(dp(1), getColor(R.color.ring_snooze_stroke)) }
        }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(if (primary) 0x33000000 else 0x33FFFFFF), shape, null)
        setOnClickListener { onClick() }
    }

    /** "−0:42": the overtime with a real minus sign (U+2212; DurationFormat.overtime uses a hyphen-minus). P2-N4. */
    private fun overtimeText(ms: Long): String = DurationFormat.overtime(ms).replaceFirst("-", "\u2212")

    companion object {
        /** The screen is in front (the ring notification then stays quiet: no heads-up, no full-screen intent). */
        @Volatile var showing = false
        /** Floor of the autosized overtime (P2-S4). */
        const val OVERTIME_MIN_SP = 40f
    }
}
