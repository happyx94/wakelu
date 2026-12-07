package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/*
 * "Still up?" (0.2 wake-up check, lane U draft; SPEC_0.2.md §3). Full-screen intent target of the wake_check
 * notification: shown over the lock screen (never dismisses the keyguard), screen on, back blocked — same window rules as
 * RingActivity. Calm, always-dark look (x02_still_* colours): a soft blue ring counts down the 2-minute window
 * ("1:42" + "until it rings again"), the alarm's time + label, and one big "I'm up" button. No sound or vibration here
 * (the notification made the one gentle sound).
 *   I'm up        → host.confirmAwake(forRingAt = the re-ring this screen shows, R5 N2) → close.
 *   window ends   → close (the WAKE_CHECK re-ring takes over in RingActivity).
 *   confirmed elsewhere (notification action) / alarm deleted → host.stillUp == null → close.
 */
class StillUpActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var host: X02Host? = null
    private var alarmId = 0L
    private var backCb: Any? = null
    private var promptAt = 0L
    private var ringAgainAt = 0L
    private lateinit var ring: CountdownRingView
    private lateinit var left: TextView
    private lateinit var title: TextView
    private lateinit var what: TextView
    private lateinit var check: TextView
    private lateinit var upButton: TextView
    private val listener: () -> Unit = { refresh() }
    private val tick = object : Runnable {
        override fun run() { showLeft(); handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 10) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // F21 (QA-EMU-17b F-17b-1): touching decorView installs the decor first — Window.getInsetsController() dereferences
        // it, and before setContentView that was a NullPointerException on API 35 (the screen never opened). Ui.edgeToEdge's pattern.
        window.decorView
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.setSystemBarsAppearance(0,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        host = X02Host.of(this)
        alarmId = intent?.getLongExtra(X02Nav.EXTRA_ALARM_ID, 0L) ?: 0L
        setContentView(build())
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = android.window.OnBackInvokedCallback { /* blocked: answer with "I'm up" */ }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            backCb = cb
        }
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        alarmId = intent?.getLongExtra(X02Nav.EXTRA_ALARM_ID, alarmId) ?: alarmId
        refresh()
    }

    override fun onStart() {
        super.onStart()
        host?.addListener(listener)
        refresh()
        handler.post(tick)
    }

    override fun onStop() {
        host?.removeListener(listener)
        handler.removeCallbacks(tick)
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) (backCb as? android.window.OnBackInvokedCallback)?.let {
            try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } catch (e: Exception) { }
        }
        super.onDestroy()
    }

    @Deprecated("Back is blocked during a wake-up check")
    override fun onBackPressed() { /* blocked: answer with "I'm up" */ }

    private fun build(): View {
        val c = this
        val root = FrameLayout(c)
        root.setBackgroundColor(Ui.color(c, R.color.x02_still_bg))
        val col = Ui.vbox(c)
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(c, 28), dp(c, 24), dp(c, 28), dp(c, 28))
        Ui.padForInsets(col)

        check = Ui.text(c, getString(R.string.x02_su_kicker), 15f, R.color.x02_still_text_2, 500).apply { gravity = Gravity.CENTER }
        title = Ui.text(c, getString(R.string.x02_su_title), 40f, R.color.x02_still_text, 400).apply {
            gravity = Gravity.CENTER; isAccessibilityHeading = true
        }
        // F20 audit: "6:45 AM · <label>" with maxLines 2 cut a long label (up to 40 characters) silently; the time comes
        // first and stays whole, so an "…" at the end now shows where a label was cut
        what = Ui.text(c, null, 18f, R.color.x02_still_text_2, 400).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        col.addView(View(c), lp(MATCH, 0, 0.6f))
        col.addView(check, lp(MATCH, WRAP))
        col.addView(title, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        col.addView(what, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        col.addView(View(c), lp(MATCH, 0, 0.5f))

        val ringBox = FrameLayout(c)
        ring = CountdownRingView(c)
        ringBox.addView(ring, FrameLayout.LayoutParams(MATCH, MATCH))
        val center = Ui.vbox(c)
        center.gravity = Gravity.CENTER
        left = Ui.text(c, null, 44f, R.color.x02_still_text, 300).apply {
            gravity = Gravity.CENTER; fontFeatureSettings = "tnum"
        }
        val until = Ui.text(c, getString(R.string.x02_su_until), 15f, R.color.x02_still_text_2, 400).apply { gravity = Gravity.CENTER }
        center.addView(left, lp(WRAP, WRAP))
        center.addView(until, lp(WRAP, WRAP).margins(c, 0, 2, 0, 0))
        ringBox.addView(center, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        Ui.quiet(center, until)
        ringBox.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        ringBox.isFocusable = true
        ring.tag = ringBox
        col.addView(ringBox, lp(dp(c, 232), dp(c, 232)))
        col.addView(View(c), lp(MATCH, 0, 1f))

        upButton = Ui.text(c, getString(R.string.x02_su_up), 22f, R.color.x02_still_on_accent, 600).apply {
            gravity = Gravity.CENTER
            minHeight = dp(c, 72)
            background = Ui.ripple(c, Ui.round(c, Ui.color(c, R.color.x02_still_accent), 36f), 36f)
            isClickable = true; isFocusable = true
            setOnClickListener { confirm() }
        }
        col.addView(upButton, lp(MATCH, WRAP))
        val note = Ui.text(c, getString(R.string.x02_su_note), 14f, R.color.x02_still_text_2, 400).apply { gravity = Gravity.CENTER }
        col.addView(note, lp(MATCH, WRAP).margins(c, 0, 14, 0, 0))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun refresh() {
        if (isFinishing) return
        val h = host
        val s = if (h == null || alarmId == 0L) null else try { h.stillUp(this, alarmId, System.currentTimeMillis()) } catch (t: Throwable) { null }
        if (s == null) { finishAndRemoveTask(); return }
        promptAt = s.promptAt; ringAgainAt = s.ringAgainAt
        what.text = X02Fmt.alarm(this, s.alarm)
        check.text = if (s.checkNo > 1) getString(R.string.x02_su_kicker_n, s.checkNo, MAX_CHECKS) else getString(R.string.x02_su_kicker)
        showLeft()
    }

    private fun showLeft() {
        if (ringAgainAt == 0L || isFinishing) return
        val now = System.currentTimeMillis()
        val rem = (ringAgainAt - now).coerceAtLeast(0L)
        val total = (ringAgainAt - promptAt).coerceAtLeast(1L)
        val secs = ((rem + 999) / 1000).toInt()
        left.text = getString(R.string.x02_su_left, secs / 60, secs % 60)
        ring.fraction = rem.toFloat() / total
        // TalkBack: whole-ring label, refreshed every 15 s (no live region: it would talk over the user)
        if (secs % 15 == 0 || (ring.tag as View).contentDescription == null) {
            (ring.tag as View).contentDescription = if (secs >= 60)
                resources.getQuantityString(R.plurals.x02_su_left_a11y_min, (secs + 59) / 60, (secs + 59) / 60)
            else resources.getQuantityString(R.plurals.x02_su_left_a11y_sec, secs, secs)
        }
        if (rem == 0L) handler.postDelayed({ refresh() }, 1500)   // the re-ring takes over; close once the host agrees
    }

    private fun confirm() {
        // R5 N2: name the check this screen shows (its re-ring time), like the notification's "I'm up" (EXTRA_RING_AT),
        // so the repo's stale-confirm guard covers the screen too. 0 = not loaded yet -> null (whatever check is pending).
        val forRing = ringAgainAt.takeIf { it > 0L }
        val ok = try { host?.confirmAwake(this, alarmId, forRing) == true } catch (t: Throwable) { false }
        Haptics.confirm(upButton)
        if (!ok) { refresh(); return }
        // A stale tap (the check moved on since the last refresh) is ignored by the repo and still returns true: if a
        // newer check is pending, stay and show it instead of closing over it.
        val cur = try { host?.stillUp(this, alarmId, System.currentTimeMillis()) } catch (t: Throwable) { null }
        if (cur != null && forRing != null && cur.ringAgainAt != forRing) { refresh(); return }
        upButton.isEnabled = false; finishAndRemoveTask()
    }

    private companion object { const val MAX_CHECKS = 3 }   // Engine.WAKE_MAX_CHECKS (SPEC §3)
}

/** The 2-minute countdown: a soft track circle and an accent arc for the time left, starting at 12 o'clock. */
class CountdownRingView(ctx: Context) : View(ctx) {
    var fraction = 1f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val stroke = Ui.dpF(ctx, 10f)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = stroke; color = Ui.color(ctx, R.color.x02_still_track)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; color = Ui.color(ctx, R.color.x02_still_accent)
    }
    private val box = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val pad = stroke / 2f + 1f
        box.set(pad, pad, width - pad, height - pad)
        canvas.drawOval(box, track)
        if (fraction > 0f) canvas.drawArc(box, -90f, 360f * fraction, false, arc)
    }
}
