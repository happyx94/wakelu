package com.lulabs.wakelu.clocks.rt

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerPhrase
import com.lulabs.wakelu.clocks.ui.Tabs
import com.lulabs.wakelu.ui.MainActivity
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.ui.x02.QuickAddPanel
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks" (lane A2): quick-add timers — the text QuickAddPanel shows for a [QuickTimerModel.Shown], and
 * what "Start timer" does (X02Main.panel wires QuickAddPanel.onTimer to [start]):
 *   Clocks.startTimer(act, length, name) → clear the field → snackbar "Timer started · 10 min" with "Show" (opens the
 *   Timer tab when lane T's Tabs has it; a plain toast otherwise). Refused / failed → one toast, the text stays.
 *   (fix1 R2-S6: the length is written as words, never as a clock face "10:00" that reads like a time of day.)
 * Facade use (FACADE.md): Clocks.startTimer only.
 */
object QuickTimerUi {
    private const val TAG = "Wakelu"

    /** "1 h 30 min" / "1 小時 30 分鐘"; zero parts left out ("45 s", "2 h"); whole seconds (lengths are). */
    fun duration(ctx: Context, lengthMs: Long): String {
        val p = DurationFormat.parts(lengthMs)
        val out = ArrayList<String>(3)
        if (p.h > 0) out.add(ctx.getString(R.string.clocks_a2_dur_h, p.h))
        if (p.m > 0) out.add(ctx.getString(R.string.clocks_a2_dur_m, p.m))
        if (p.s > 0 || out.isEmpty()) out.add(ctx.getString(R.string.clocks_a2_dur_s, p.s))
        return out.joinToString(" ")
    }

    /** The preview title: "Timer · 10 min · Pasta" / 「計時器 · 10 分鐘 · 煮麵」. */
    fun title(ctx: Context, t: TimerPhrase.Result.Ok): String {
        val sep = ctx.getString(R.string.x02_sep)
        val parts = arrayListOf(ctx.getString(R.string.clocks_a2_qa_timer), duration(ctx, t.lengthMs))
        if (t.name.isNotBlank()) parts.add(t.name)
        return parts.joinToString(sep)
    }

    /** "Ends at 3:25 PM" (today) / "Ends tomorrow 9:00 AM"; 「下午 3:25 結束」. */
    fun ends(ctx: Context, lengthMs: Long, now: Long, zone: ZoneId): String {
        val at = now + lengthMs
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return if (day == LocalDate.now(zone)) ctx.getString(R.string.clocks_a2_qa_ends_at, Fmt.timeFull(ctx, at, zone))
        else ctx.getString(R.string.clocks_a2_qa_ends_day, Fmt.whenShort(ctx, at, zone, mid = true))
    }

    /** Title above the chips: one reading = a confirm question; more = "Timer for how long?". */
    fun askTitle(ctx: Context, choices: Int): String =
        ctx.getString(if (choices == 1) R.string.clocks_a2_qa_ask_one else R.string.clocks_a2_qa_ask)

    fun fail(ctx: Context, r: TimerPhrase.FailReason): String = ctx.getString(when (r) {
        TimerPhrase.FailReason.NO_LENGTH -> R.string.clocks_a2_qa_fail_no_length
        TimerPhrase.FailReason.ZERO -> R.string.clocks_a2_qa_fail_zero
        TimerPhrase.FailReason.TOO_LONG -> R.string.clocks_a2_qa_fail_too_long
        TimerPhrase.FailReason.BAD_NUMBER -> R.string.clocks_a2_qa_fail_bad_number
    })

    /** "Start timer": start through the facade; on success clear the panel and confirm. Never throws. */
    fun start(act: Activity, p: QuickAddPanel, lengthMs: Long, name: String) {
        val r = try { Clocks.startTimer(act, lengthMs, name) } catch (t: Throwable) {
            Log.e(TAG, "quick-add timer failed: ${t.javaClass.simpleName}"); null
        }
        if (r == null || !r.ok) {
            Toast.makeText(act, refusal(act, r?.refusal), Toast.LENGTH_LONG).show()
            return
        }
        p.clear()
        p.closeKeyboard()
        val sep = act.getString(R.string.x02_sep)
        // fix1 R2-S6: "Timer started · 10 min · Pasta" / 「已開始計時：10 分鐘 · 煮麵」 (words, like the preview title)
        val msg = act.getString(R.string.clocks_a2_qa_started, duration(act, lengthMs)) + if (name.isBlank()) "" else sep + name
        val canShow = try { Tabs.Tab.TIMER in Tabs.enabled(act) } catch (t: Throwable) { false }
        if (canShow) Snack.show(act, msg, act.getString(R.string.clocks_a2_qa_show)) { Tabs.go(act, Tabs.Tab.TIMER) }
        else Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
    }

    /** fix1 R2-S9: TOO_MANY = "You can run up to 20 timers. Delete one first." (the cap is passed as %1$d). */
    fun refusal(ctx: Context, r: Refusal?): String = when (r) {
        Refusal.TOO_MANY -> ctx.getString(R.string.clocks_a2_qa_too_many, TimerEngine.MAX_TIMERS)
        Refusal.BAD_LENGTH -> ctx.getString(R.string.clocks_a2_qa_bad_length)
        else -> ctx.getString(R.string.clocks_a2_qa_start_failed)
    }

    /**
     * A small One UI-style snackbar (the app has no AndroidX): pill above the tab bar / navigation bar, message + one
     * text action, auto-hides after Android's recommended timeout (longer with TalkBack).
     * fix1 R2-M6: the SAME look as the World tab's UndoBar (lane U2, clocks/ui/world/WorldViews.kt): One UI inverse
     * colours clocks_u2_snack_bg / _text / _action (light #2B2B30 / #F5F5F7 / #8EB8FF, night #E4E4E9 / #121212 /
     * #1A56BD), radius 16, min height 56 dp, padding 20 / 4 / 8 / 4 dp, 15 sp text (max 3 lines, ellipsized).
     * The old fixed dark pill (x02_still_bg) was 1.10:1 against the black dark-theme page. Measured contrast
     * (snack_contrast.py, see fix1-record.md): every text pair >= 4.5:1 in both themes,
     * pill vs page / card >= 3:1 in both themes. Unlike the docked UndoBar this pill floats over the list, so it keeps
     * a 6 dp elevation and an 8 dp text margin (a wrapped message never touches the edge).
     */
    private object Snack {
        private const val TAG_VIEW = "clocks_a2_snack"
        private const val BASE_MS = 4000

        fun show(act: Activity, text: String, action: String, onAction: () -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val content = act.findViewById<FrameLayout>(android.R.id.content) ?: return
            content.findViewWithTag<View>(TAG_VIEW)?.let { content.removeView(it) }
            val c: Context = act
            val bar = Ui.hbox(c)
            bar.tag = TAG_VIEW
            bar.background = Ui.round(c, Ui.color(c, R.color.clocks_u2_snack_bg), 16f)
            bar.elevation = dp(c, 6).toFloat()
            bar.minimumHeight = dp(c, 56)
            bar.setPadding(dp(c, 20), dp(c, 4), dp(c, 8), dp(c, 4))
            bar.isClickable = true      // taps on the pill don't fall through to the list behind it
            val msg: TextView = Ui.text(c, "", 15f, R.color.clocks_u2_snack_text, 400)
            msg.maxLines = 3
            msg.ellipsize = android.text.TextUtils.TruncateAt.END
            msg.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            bar.addView(msg, lp(0, WRAP, 1f).margins(c, 0, 8, 4, 8))
            var gone = false
            fun hide() {
                if (gone) return
                gone = true
                bar.animate().cancel()
                bar.animate().alpha(0f).setDuration(150).withEndAction { (bar.parent as? FrameLayout)?.removeView(bar) }.start()
            }
            val btn = Ui.textButton(c, action) { hide(); onAction() }
            btn.setTextColor(Ui.color(c, R.color.clocks_u2_snack_action))
            bar.addView(btn, lp(WRAP, WRAP))
            val flp = Ui.flp(MATCH, WRAP, Gravity.BOTTOM)
            val side = dp(c, 12)
            flp.setMargins(side, 0, side, bottomOffset(act, content) + dp(c, 12))
            bar.alpha = 0f
            content.addView(bar, flp)
            bar.animate().alpha(1f).setDuration(180).start()
            msg.post { msg.text = text }    // set after attach so the live region announces it
            val am = c.getSystemService(AccessibilityManager::class.java)
            val ms = am?.getRecommendedTimeoutMillis(BASE_MS,
                AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS) ?: BASE_MS
            bar.postDelayed({ hide() }, ms.toLong())
        }

        /** Space taken at the bottom: the shown tab bar (it already includes the nav-bar inset), else the nav bar. The
         *  keyboard is NOT counted: start() closes it right before showing, so its inset is about to go (counting it
         *  would leave the pill floating mid-screen once the keyboard has slid away). */
        private fun bottomOffset(act: Activity, content: View): Int {
            val nav = content.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0
            val tabs = try {
                val t = (act as? MainActivity)?.screen?.tabs
                if (t != null && t.isShown && t.height > 0) t.height else 0
            } catch (e: Throwable) { 0 }
            return if (tabs > 0) tabs else nav
        }
    }
}
