package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.text.LineBreakConfig
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.util.Fmt
import java.time.LocalTime

/*
 * Sunrise (0.2, lane U draft; SPEC_0.2.md §4). Full-screen intent target N minutes before a MAIN ring: over the lock
 * screen (never dismisses the keyguard), screen on. The sky goes deep red → amber → soft daylight while ONLY this
 * window's brightness (WindowManager.LayoutParams.screenBrightness) ramps 0.01 → 1.0 on SunriseCurve's ease-in.
 * Never Settings.System, no sound, no vibration. Leaving the screen gives the phone its own brightness back.
 *   shows        the time (big), "Alarm at 6:45 AM", "Gym · in 12 min"
 *                F20 (QA-EMU-14b MUST-1): the big time is built like the ring screen's — digits alone on the big line,
 *                sized down to fit when needed (BigDigitsView / BigClock.fitSp), the AM/PM marker on its own 24 sp line
 *                above (zh) or below (EN) — so 「下午 12:07」 is never cut to 「下午」. The time in "Alarm at …" and the
 *                countdown never split; a long label gives way ("…") so the countdown is never cut (BigClock).
 *   Stop sunrise → host.sunriseStopped + close (the alarm still rings on time)
 *   Skip this alarm → confirm → host.skipUpcoming + close
 * Closes itself when the ring is no longer pending (host listener + a 30 s re-check: skipped / edited / turned off /
 * deleted elsewhere, or the ring started) and at ring.at + ringMinutes at the latest, so the screen is never kept on
 * longer than sunriseMin + ringMinutes. Back is allowed (it's not an alarm; back = "leave it, keep the alarm").
 * Contrast: all text here is WCAG "large" (>= 24sp, or 19sp bold for the Skip button), each element's ink is picked per
 * frame for its own spot on the gradient (SunriseCurve.inkFor); worst case measured in ui.md.
 */
class SunriseActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var host: X02Host? = null
    private var alarmId = 0L
    private var ringAt = 0L
    private var s: X02Sunrise? = null
    private lateinit var sky: SunriseView
    private lateinit var clockBox: LinearLayout
    private lateinit var markTop: TextView
    private lateinit var clock: BigDigitsView
    private lateinit var markBottom: TextView
    private lateinit var line1: TextView
    private lateinit var line2: TextView
    private lateinit var stop: TextView
    private lateinit var skip: TextView
    private var lastCheck = 0L
    private var lastBrightness = -1f
    private var l2Label: String? = null
    private var l2In: String? = null
    private var l2W = -1
    private val listener: () -> Unit = { recheck() }
    private val tick = object : Runnable {
        override fun run() { frame(); handler.postDelayed(this, FRAME_MS) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        host = X02Host.of(this)
        readIntent(intent)
        setContentView(build())
        setBrightness(SunriseCurve.MIN_BRIGHTNESS)
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        recheck()
    }

    private fun readIntent(i: android.content.Intent?) {
        alarmId = i?.getLongExtra(X02Nav.EXTRA_ALARM_ID, 0L) ?: 0L
        ringAt = i?.getLongExtra(X02Nav.EXTRA_RING_AT, 0L) ?: 0L
    }

    override fun onStart() {
        super.onStart()
        host?.addListener(listener)
        recheck()
        handler.post(tick)
    }

    override fun onStop() {
        host?.removeListener(listener)
        handler.removeCallbacks(tick)
        super.onStop()
    }

    private fun build(): View {
        val c = this
        val root = FrameLayout(c)
        sky = SunriseView(c)
        root.addView(sky, FrameLayout.LayoutParams(MATCH, MATCH))
        val col = Ui.vbox(c)
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(c, 28), dp(c, 24), dp(c, 28), dp(c, 24))
        Ui.padForInsets(col)
        // F20 (MUST-1): the big time in RingActivity's structure — marker line above (zh) / below (EN), digits alone and
        // sized to fit (BigDigitsView). TalkBack reads the box once, as the whole time (contentDescription in showClock).
        clockBox = Ui.vbox(c).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
        }
        markTop = Ui.text(c, null, BigClock.MARKER_SP, R.color.x02_still_text, 400).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        markBottom = Ui.text(c, null, BigClock.MARKER_SP, R.color.x02_still_text, 400).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        clock = BigDigitsView(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, BigClock.DIGITS_SP)
            setTextColor(Ui.color(c, R.color.x02_still_text))
            typeface = Ui.font(300)
            gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; maxLines = 1
        }
        clockBox.addView(markTop, lp(MATCH, WRAP))
        clockBox.addView(clock, lp(MATCH, WRAP))
        clockBox.addView(markBottom, lp(MATCH, WRAP))
        Ui.quiet(markTop, clock, markBottom)
        // F20 audit: both lines keep maxLines 2, now with an "…" backstop; their texts are built so it never shows
        // (line1: the time and Chinese words never split; line2: the label gives way before the countdown).
        line1 = Ui.text(c, null, 24f, R.color.x02_still_text, 400).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        line2 = Ui.text(c, null, 24f, R.color.x02_still_text, 400).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        line2.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left != oldRight - oldLeft) v.post { refreshLine2() } }
        col.addView(View(c), lp(MATCH, 0, 0.8f))
        col.addView(clockBox, lp(MATCH, WRAP))
        col.addView(line1, lp(MATCH, WRAP).margins(c, 0, 10, 0, 0))
        col.addView(line2, lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        col.addView(View(c), lp(MATCH, 0, 1.4f))
        stop = Ui.text(c, getString(R.string.x02_sr_stop), 20f, R.color.x02_still_text, 600).apply {
            gravity = Gravity.CENTER
            minHeight = dp(c, 60)
            setTextColor(SunriseCurve.PILL_TEXT)
            isClickable = true; isFocusable = true
            setOnClickListener { stopSunrise() }
        }
        col.addView(stop, lp(MATCH, WRAP))
        skip = Ui.text(c, getString(R.string.x02_sr_skip), 19f, R.color.x02_still_text, 700).apply {
            gravity = Gravity.CENTER
            minHeight = dp(c, 52)
            background = Ui.ripple(c, null, 26f)
            isClickable = true; isFocusable = true
            setOnClickListener { confirmSkip() }
        }
        col.addView(skip, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        // F20 audit: the marker line makes the column ~30-40 dp taller at large font sizes; on a short screen with linear
        // font scaling (Android 12-13) the column could already outgrow the screen at font 2.0 and hide Skip. Like the ring
        // screen (ring_activity.xml: a ScrollView root), the column scrolls when it can't fit and fills the screen when it
        // can (fillViewport keeps the spacers' weights); the sky stays fixed behind it.
        val scroll = ScrollView(c).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    /** Ask the host whether this sunrise is still live (≤ every 30 s from the tick, at once on listener / intent). */
    private fun recheck() {
        if (isFinishing) return
        lastCheck = System.currentTimeMillis()
        val h = host
        val now = lastCheck
        val cur = if (h == null || alarmId == 0L || ringAt == 0L) null else try { h.sunrise(this, alarmId, ringAt, now) } catch (t: Throwable) { null }
        if (cur == null) { close(); return }
        s = cur
        // F20 audit: the time in "Alarm at 12:55 PM" / 「下午 12:12 響鈴」 never splits ("12:55" / "PM"), nor does 「響鈴」
        line1.text = BigClock.joinCjk(getString(R.string.x02_sr_alarm_at, BigClock.keep(Fmt.timeFull(this, cur.alarm.hour, cur.alarm.minute))))
        frame()
    }

    private fun frame() {
        val cur = s ?: return
        val now = System.currentTimeMillis()
        val ringAtMs = cur.ring.at
        // Hard stop: never keep the screen on past sunrise + the ring's own limit, whatever the host says.
        if (now >= ringAtMs + cur.ringMinutes.coerceAtLeast(1) * 60_000L) { close(); return }
        if (now - lastCheck >= RECHECK_MS) { recheck(); if (isFinishing) return }
        val total = (ringAtMs - cur.startAt).coerceAtLeast(1L)
        val elapsed = now - cur.startAt
        val p = SunriseCurve.progress(elapsed, total)
        setBrightness(SunriseCurve.brightnessAt(elapsed, total))
        sky.progress = p
        val t = LocalTime.now(host?.zone() ?: java.time.ZoneId.systemDefault())
        showClock(t.hour, t.minute)
        val label = cur.alarm.label.trim()
        showLine2(label, if (ringAtMs > now) Fmt.until(this, ringAtMs - now) else getString(R.string.x02_sr_now))
        tint(p)
    }

    /** F20 (MUST-1): the big time, RingActivity.showClock's helpers (Fmt.time / amPm / amPmFirst) through BigClock.parts.
     *  Views change only when the minute (or 12 / 24 h) does, so the digits are measured once a minute at most. */
    private fun showClock(hour: Int, minute: Int) {
        val (top, digits, bottom) = BigClock.parts(Fmt.time(this, hour, minute), Fmt.amPm(this, hour), Fmt.amPmFirst(this))
        show(markTop, top); show(clock, digits); show(markBottom, bottom)
        val desc = Fmt.timeFull(this, hour, minute)
        if (clockBox.contentDescription?.toString() != desc) clockBox.contentDescription = desc
    }

    private fun show(v: TextView, s: String?) {
        val vis = if (s == null) View.GONE else View.VISIBLE
        if (v.visibility != vis) v.visibility = vis
        if (s != null && v.text?.toString() != s) v.text = s
    }

    /** F20 audit: "Gym · in 4 min" with maxLines 2 cut a long label's countdown (labels go to 40 characters). The
     *  countdown is kept in one piece when it fits a line (BigClock.keepIfFits) and the label gives way with "…" until
     *  the line fits two lines of this view (BigClock.clipLabel on a StaticLayout of the real TextView). Rebuilt only when
     *  the label, the countdown or the width changes; before the first layout both go in as they are and the layout
     *  listener rebuilds the line. */
    private fun showLine2(label: String, until: String) {
        val w = line2.width - line2.compoundPaddingLeft - line2.compoundPaddingRight
        if (label == l2Label && until == l2In && w == l2W) return
        l2Label = label; l2In = until; l2W = w
        val inText = if (w <= 0) until else BigClock.keepIfFits(until) { line2.paint.measureText(it) <= w }
        line2.text = if (label.isEmpty()) inText else {
            val l = if (w <= 0) label else BigClock.clipLabel(label) { fitsLines(line2, getString(R.string.x02_dot, it, inText), w) }
            if (l.isEmpty()) inText else BigClock.glueLastDot(getString(R.string.x02_dot, l, inText))   // 1.0 FXB NIT-1
        }
    }

    private fun refreshLine2() {
        val a = l2Label ?: return; val b = l2In ?: return
        l2W = -2
        showLine2(a, b)
    }

    /** Whether [text] lays out in [v]'s maxLines at width [w] — the TextView's own paint and line-break settings. */
    private fun fitsLines(v: TextView, line: String, w: Int): Boolean {
        val text = BigClock.glueLastDot(line)   // 1.0 FXB NIT-1: measure what showLine2 shows (the dot glued to the label)
        val b = StaticLayout.Builder.obtain(text, 0, text.length, v.paint, w)
            .setBreakStrategy(v.breakStrategy)
            .setHyphenationFrequency(v.hyphenationFrequency)
            .setIncludePad(v.includeFontPadding)
            .setLineSpacing(v.lineSpacingExtra, v.lineSpacingMultiplier)
        if (Build.VERSION.SDK_INT >= 33) b.setLineBreakConfig(LineBreakConfig.Builder()
            .setLineBreakStyle(v.lineBreakStyle).setLineBreakWordStyle(v.lineBreakWordStyle).build())
        return b.build().lineCount <= v.maxLines
    }

    /** Pick each element's ink for the gradient behind it; the Stop pill is solid (fill + outline in the ink). */
    private fun tint(p: Float) {
        val hgt = sky.height.toFloat()
        if (hgt <= 0f) return
        fun ink(v: View): Int {
            var top = v.top.toFloat(); var p0: View? = v.parent as? View
            while (p0 != null && p0 !== sky.parent) { top += p0.top - p0.scrollY; p0 = p0.parent as? View }   // F20: scrolled column
            return SunriseCurve.inkFor(p, top / hgt, (top + v.height) / hgt)
        }
        clock.setTextColor(ink(clock)); line1.setTextColor(ink(line1)); line2.setTextColor(ink(line2))
        markTop.setTextColor(ink(markTop)); markBottom.setTextColor(ink(markBottom))
        val skipInk = ink(skip)
        skip.setTextColor(skipInk)
        val outline = ink(stop)
        stop.background = Ui.ripple(this, Ui.round(this, SunriseCurve.PILL_FILL, 30f, outline, 2f), 30f)
    }

    private fun setBrightness(b: Float) {
        if (Math.abs(b - lastBrightness) < 0.002f) return
        lastBrightness = b
        val a = window.attributes
        a.screenBrightness = b.coerceIn(SunriseCurve.MIN_BRIGHTNESS, 1f)
        window.attributes = a
    }

    private fun stopSunrise() {
        try { host?.sunriseStopped(this, alarmId, ringAt) } catch (t: Throwable) { }
        close()
    }

    private fun confirmSkip() {
        val cur = s ?: return
        val what = X02Fmt.alarm(this, cur.alarm)
        Dialogs.confirm(this, getString(R.string.x02_sr_skip_title, X02Fmt.objEnd(this, X02Fmt.obj(this, what))), getString(R.string.x02_sr_skip_body),
            getString(R.string.x02_sr_skip_yes), destructive = true) {
            val ok = try { host?.skipUpcoming(this, alarmId, ringAt) == true } catch (t: Throwable) { false }
            if (ok) close() else recheck()
        }
    }

    private fun close() {
        handler.removeCallbacks(tick)
        if (!isFinishing) finishAndRemoveTask()
    }

    private companion object {
        const val FRAME_MS = 1000L
        const val RECHECK_MS = 30_000L
    }
}

/** The sky: a vertical gradient between SunriseCurve.sky(p) (top) and horizon(p) (bottom). */
class SunriseView(ctx: Context) : View(ctx) {
    var progress = 0f
        set(v) { val n = v.coerceIn(0f, 1f); if (n != field || shaderH != height) { field = n; shader = null; invalidate() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shader: Shader? = null
    private var shaderH = -1

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        if (shader == null || shaderH != height) {
            shaderH = height
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), SunriseCurve.sky(progress), SunriseCurve.horizon(progress), Shader.TileMode.CLAMP)
        }
        paint.shader = shader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/**
 * F20 (QA-EMU-14b MUST-1): the Sunrise clock's digits. One line that steps its size down from BigClock.DIGITS_SP
 * (BigClock.fitSp with this view's real Paint — typeface, "tnum" — and the phone's sp → px conversion, Android 14+'s
 * non-linear font scaling included) until it fits its width: never wrapped, never cut. Measured in onMeasure, before the
 * line layout is made; the size only changes with the text or the width (a minute tick, 12 / 24 h, rotation).
 */
class BigDigitsView(ctx: Context) : TextView(ctx) {
    private val probe = TextPaint()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            // 1 px of slack against rounding between Paint.measureText and the line layout
            val room = (MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight - 1).toFloat()
            val dm = resources.displayMetrics
            probe.set(paint)
            val sp = BigClock.fitSp(text?.toString() ?: "", room, BigClock.DIGITS_SP, BigClock.DIGITS_MIN_SP, BigClock.STEP_SP) { t, s ->
                probe.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, s, dm)
                probe.measureText(t)
            }
            val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
            if (Math.abs(px - textSize) > 0.01f) setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
