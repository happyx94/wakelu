package com.lulabs.wakelu.ui.check

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmHealth
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * "Test alarm" card: Ring in 10 seconds / Silent test (volume 0 + no vibration: the full ring screen with no sound,
 * for checking at night). State survives the ring screen covering this activity (prefs): countdown chip → "Ringing
 * now" → when the test alarm has deleted itself (rang + resolved) "Test passed?" Yes / It didn't ring (opens the most
 * likely fix). If it still exists 2 minutes after its time, it didn't ring: say so and offer the fix.
 * 1.0 FXU S1 (UX_10 L78-90): the views are built once per state (TestAlarmFlow); the 500 ms tick only rewrites the
 * countdown chip's text when the second changes, so TalkBack focus stays put. No live region: one announcement when the
 * test starts and one when it rings.
 */
class TestAlarmCard(private val act: Activity) {
    private val prefs = act.getSharedPreferences("ui_test", Context.MODE_PRIVATE)
    val view: LinearLayout = Ui.card(act)
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { render(false); if (isCounting()) handler.postDelayed(this, 500) } }
    private var thanks = false
    /** FXU S1: the state the views were last built / updated for, and the countdown chip while counting. */
    private var prev: TestAlarmFlow.State? = null
    private var chip: TextView? = null

    private fun testId() = prefs.getLong("id", 0L)
    private fun testAt() = prefs.getLong("at", 0L)
    private fun isCounting() = testId() != 0L && ((try { AlarmRepo.testRinging(act) } catch (t: Throwable) { false }) ||
        (AlarmRepo.alarm(act, testId()) != null && System.currentTimeMillis() < testAt() + 120_000L))

    fun start(silent: Boolean) {
        AlarmRepo.deleteTestAlarms(act)
        val s = AlarmRepo.settings(act)
        val vol = if (silent) 0 else (if (s.defaultVolume > 0) s.defaultVolume else 70)
        val id = AlarmRepo.createTestAlarm(act, 10, vol, !silent)
        prefs.edit().putLong("id", id).putLong("at", System.currentTimeMillis() + 10_000L).putBoolean("silent", silent).apply()
        thanks = false
        resume()
        @Suppress("DEPRECATION")
        view.announceForAccessibility(act.getString(R.string.fxu_test_announce_start, 10))
    }

    fun resume() { handler.removeCallbacks(tick); render(false); if (isCounting()) handler.postDelayed(tick, 500) }
    fun pause() { handler.removeCallbacks(tick) }

    private fun clear() { prefs.edit().clear().apply() }

    /** [force] = rebuild even when the state kind is the same (a button changed what the card says). */
    fun render(force: Boolean = true) {
        val c = act
        val id = testId()
        val now = System.currentTimeMillis()
        val exists = id != 0L && AlarmRepo.alarm(c, id) != null
        val ringing = id != 0L && try { AlarmRepo.testRinging(c) } catch (t: Throwable) { false }
        // gone = rang and resolved (lane B deletes it); MISSED = it couldn't ring on time
        val missed = id != 0L && !exists && (try { AlarmRepo.lastTestResult(c) } catch (t: Throwable) { null })?.outcome == "MISSED"
        val next = TestAlarmFlow.state(id, exists, ringing, now, testAt(), missed)
        val prev = this.prev
        this.prev = next
        if (TestAlarmFlow.announceRing(prev, next)) {
            @Suppress("DEPRECATION")
            view.announceForAccessibility(c.getString(R.string.check_test_ringing))
        }
        if (!force && !TestAlarmFlow.rebuild(prev, next)) {
            if (next != prev) chip?.text = chipText(next)
            return
        }
        chip = null
        view.removeAllViews()
        view.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 18))
        val head = Ui.hbox(c)
        head.addView(ImageView(c).apply {
            setImageDrawable(Ui.icon(c, R.drawable.ic_ui_alarm, R.color.db_accent_text)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(c, 24), dp(c, 24)))
        head.addView(Ui.text(c, c.getString(R.string.check_test_title), 17f, R.color.db_text, 600).apply { isAccessibilityHeading = true },
            lp(0, WRAP, 1f).margins(c, 14, 0, 0, 0))
        view.addView(head, lp(MATCH, WRAP))
        when (next.kind) {
            TestAlarmFlow.Kind.IDLE -> idle()
            TestAlarmFlow.Kind.COUNTING, TestAlarmFlow.Kind.RINGING -> counting(next)   // still ringing: never "missed"
            TestAlarmFlow.Kind.MISSED -> missed()
            TestAlarmFlow.Kind.ASK -> askPassed()
        }
    }

    /** "Rings in 7 s" while counting, "Ringing now" once it rings. */
    private fun chipText(st: TestAlarmFlow.State): String =
        if (st.kind == TestAlarmFlow.Kind.COUNTING) act.getString(R.string.check_test_countdown, st.secs) else act.getString(R.string.check_test_ringing)

    private fun body(s: CharSequence, colorId: Int = R.color.db_text_2) =
        view.addView(Ui.text(act, s, 14f, colorId, 400).apply { setLineSpacing(0f, 1.15f) }, lp(MATCH, WRAP).margins(act, 0, 10, 0, 0))

    private fun idle() {
        val c = act
        body(c.getString(if (thanks) R.string.check_test_thanks else R.string.check_test_body), if (thanks) R.color.db_ok else R.color.db_text_2)
        val row = Ui.hbox(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val sep = c.getString(R.string.ui_a11y_sep)
        val loudCap = c.getString(R.string.check_test_loud_cap)
        val silentCap = c.getString(R.string.check_test_silent_cap)
        // R2-N1: both buttons share one height (the row's tallest), at least 52 dp
        row.addView(Ui.primaryButton(c, c.getString(R.string.check_test_ring)) { Haptics.confirm(it); start(false) }
            .apply { minHeight = dp(c, 52); contentDescription = text.toString() + sep + loudCap }, lp(0, MATCH, 1f))
        row.addView(Ui.tonalButton(c, c.getString(R.string.check_test_silent)) { Haptics.confirm(it); start(true) }
            .apply { minHeight = dp(c, 52); contentDescription = text.toString() + sep + silentCap }, lp(0, MATCH, 1f).margins(c, 10, 0, 0, 0))
        view.addView(row, lp(MATCH, WRAP).margins(c, 0, 16, 0, 0))
        // 0.1.1 (lane A2, R-N5): the audible test stays primary (it proves sound works); what each button does sits right
        // under it — speaker + "Rings out loud" (accent) / struck speaker + "No sound or vibration".
        val caps = Ui.hbox(c).apply { gravity = Gravity.TOP }
        caps.addView(caption(R.drawable.ic_ui_sound, loudCap, R.color.db_accent_text), lp(0, WRAP, 1f))
        caps.addView(caption(R.drawable.ic_ui_silent, silentCap, R.color.db_text_2), lp(0, WRAP, 1f).margins(c, 10, 0, 0, 0))
        view.addView(caps, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        body(c.getString(R.string.check_test_silent_body))
    }

    /** Icon + short text under a test button (decorative for TalkBack: the button's description carries the text). */
    private fun caption(icon: Int, s: String, colorId: Int): LinearLayout {
        val c = act
        val box = Ui.hbox(c).apply { gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        box.addView(ImageView(c).apply { setImageDrawable(Ui.icon(c, icon, colorId)) }, lp(dp(c, 18), dp(c, 18)).margins(c, 0, 1, 0, 0))
        // R4-N3: a caption that wraps at 360 dp ("No sound or / vibration") stays centred under its button, at most 2
        // lines; the icon keeps its 1 dp top margin and the box's TOP gravity, so it sits on the first line.
        // EMU-vc7 a3 item 7 (SHOULD): a wrapped TextView keeps its full available width, so the icon floated ~33 dp
        // left of a 2-line English caption. TightText shrinks to its widest line, so icon + text stay centred together.
        box.addView(TightText(c).apply {
            text = s
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Ui.color(c, colorId))
            typeface = Ui.font(500)
            gravity = Gravity.CENTER_HORIZONTAL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, lp(WRAP, WRAP).margins(c, 6, 0, 0, 0))
        return box
    }

    private fun counting(st: TestAlarmFlow.State) {
        val c = act
        val chip = Ui.text(c, chipText(st), 15f, R.color.db_accent_text, 600).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(c, 40)
            setPadding(dp(c, 16), 0, dp(c, 16), 0)
            background = Ui.round(c, Ui.color(c, R.color.db_accent_soft), 20f)
        }
        this.chip = chip
        view.addView(chip, lp(WRAP, WRAP).margins(c, 0, 14, 0, 0))
        val lock = Ui.hbox(c)
        lock.addView(ImageView(c).apply {
            setImageDrawable(Ui.icon(c, R.drawable.ic_ui_lock, R.color.db_text_2)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(c, 20), dp(c, 20)))
        lock.addView(Ui.text(c, c.getString(R.string.check_test_lock), 14f, R.color.db_text_2, 400), lp(0, WRAP, 1f).margins(c, 10, 0, 0, 0))
        view.addView(lock, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        view.addView(Ui.textButton(c, c.getString(R.string.check_test_cancel)) {
            AlarmRepo.deleteTestAlarms(c); clear()
            Toast.makeText(c, R.string.check_test_cleared, Toast.LENGTH_SHORT).show(); render()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = dp(c, 4) })
    }

    private fun askPassed() {
        val c = act
        view.addView(Ui.text(c, c.getString(R.string.check_test_passed_q), 16f, R.color.db_text, 500), lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        val row = Ui.hbox(c)
        row.addView(Ui.primaryButton(c, c.getString(R.string.check_test_yes)) { clear(); thanks = true; render() }, lp(0, WRAP, 1f))
        row.addView(Ui.tonalButton(c, c.getString(R.string.check_test_no)) { clear(); openLikelyFix() },
            lp(0, dp(c, 52), 1f).margins(c, 10, 0, 0, 0))
        view.addView(row, lp(MATCH, WRAP).margins(c, 0, 14, 0, 0))
    }

    private fun missed() {
        val c = act
        body(c.getString(R.string.check_test_missed), R.color.db_danger)
        val items = try { AlarmHealth.check(c) } catch (t: Throwable) { emptyList() }
        val fix = CheckViews.mostLikelyFix(items)
        if (fix != null) body(c.getString(R.string.check_test_fix_first) + (if (Ui.isZh(c)) "" else " ") + fix.title, R.color.db_text)
        val row = Ui.hbox(c).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        row.addView(Ui.textButton(c, c.getString(R.string.ui_ok)) { AlarmRepo.deleteTestAlarms(c); clear(); render() }, lp(WRAP, WRAP))
        row.addView(Ui.tonalButton(c, fix?.fixLabel ?: c.getString(R.string.check_open_settings)) {
            AlarmRepo.deleteTestAlarms(c); clear(); CheckViews.openFix(c, fix?.fix)
        }, lp(WRAP, WRAP).margins(c, 8, 0, 0, 0))
        view.addView(row, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
    }

    private fun openLikelyFix() {
        val items = try { AlarmHealth.check(act) } catch (t: Throwable) { emptyList() }
        CheckViews.openFix(act, CheckViews.mostLikelyFix(items)?.fix)
    }
}

/** A TextView whose width is its widest laid-out line (a multi-line WRAP_CONTENT TextView otherwise takes the whole
 *  available width). Same line breaks: it re-measures at exactly that width only when it wrapped. */
private class TightText(c: Context) : android.widget.TextView(c) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val l = layout ?: return
        if (l.lineCount <= 1) return
        var widest = 0f
        for (i in 0 until l.lineCount) widest = maxOf(widest, l.getLineWidth(i))
        val want = kotlin.math.ceil(widest.toDouble()).toInt() + compoundPaddingLeft + compoundPaddingRight
        if (want in 1 until measuredWidth) {
            super.onMeasure(View.MeasureSpec.makeMeasureSpec(want, View.MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }
}
