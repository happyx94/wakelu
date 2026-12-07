package com.lulabs.wakelu.clocks.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.rt.ClocksResult
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.LapLang
import com.lulabs.wakelu.clocks.timer.LapText
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.StopwatchEngine
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.ui.stopwatch.CopyConfirm
import com.lulabs.wakelu.clocks.ui.stopwatch.LapTable
import com.lulabs.wakelu.clocks.ui.stopwatch.StopwatchModel
import com.lulabs.wakelu.clocks.ui.stopwatch.SwButton
import com.lulabs.wakelu.clocks.ui.timer.DigitFit
import com.lulabs.wakelu.clocks.ui.timer.FitDigitsView
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.clocks.ui.timer.U1Buttons

/**
 * Wakelu 0.4 "Clocks" lane U1: the Stopwatch tab (SPEC §4, DECISIONS D-UI2).
 *
 * Samsung's layout, which the user's thumb already knows: the big time on top ("00:05.12", centiseconds a little smaller and
 * lighter), the laps table under it (newest first, live lap on top, fastest / slowest marked with an arrow AND a word
 * once 3+ laps exist), and the pinned dock with Lap / Reset on the left and Start / Pause / Resume on the right.
 *
 * Frames: postOnAnimation only while RUNNING and the screen is visible; paused / idle = one static draw. The time is
 * always derived from the saved anchor (StopwatchEngine.elapsed), never counted, so it cannot drift. TalkBack: the
 * state line ("Running" / "Paused") is a polite live region; a Lap press announces "Lap 03: 00:41.27" once.
 */
class StopwatchActivity : ClocksTabActivity() {
    override val tab = Tabs.Tab.STOPWATCH

    private var visible = false
    private var sw = StopwatchState()
    private var base: Now? = null
    private var baseElapsed = 0L
    private var shownBig = ""
    private var shownLines = -1
    private var shownPhase: StopwatchPhase? = null
    private var shownLaps = -1
    private var pages = StopwatchModel.PAGE

    private lateinit var big: FitDigitsView
    private lateinit var state: TextView
    private lateinit var hint: TextView
    private lateinit var lapsCard: LinearLayout
    private lateinit var table: LapTable
    private lateinit var more: TextView
    private lateinit var leftBtn: TextView
    private lateinit var rightBtn: TextView
    private lateinit var copyAction: ImageView
    private lateinit var shareAction: ImageView

    private val frame = object : Runnable {
        override fun run() {
            if (!visible || sw.phase != StopwatchPhase.RUNNING) return
            drawTime(frameNow())
            big.postOnAnimation(this)
        }
    }
    private val listener: () -> Unit = { if (visible) bindAll() }

    override fun buildContent(screen: CollapsingScreen) {
        val ctx = this
        copyAction = Ui.iconButton(ctx, R.drawable.ic_clocks_u1_copy, getString(R.string.clocks_u1_sw_copy)) { v -> Haptics.tick(v); copyLaps() }
        shareAction = Ui.iconButton(ctx, R.drawable.ic_clocks_u1_share, getString(R.string.clocks_u1_sw_share)) { v -> Haptics.tick(v); shareLaps() }
        screen.actions.addView(copyAction, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))
        screen.actions.addView(shareAction, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))

        val top = Ui.vbox(ctx).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), Ui.dp(ctx, 12)) }
        big = FitDigitsView(ctx, maxSp = 72f, capDp = 112f, minDp = 28f, weight = 300)
        big.gravity = Gravity.CENTER
        big.setTextColor(Ui.color(ctx, R.color.db_text))
        big.sample = DigitFit.stopwatchSample("00:00.00")
        top.addView(big, Ui.lp(Ui.MATCH, Ui.WRAP))
        state = Ui.text(ctx, null, 15f, R.color.db_text_2, 500).apply { gravity = Gravity.CENTER }
        state.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        state.minHeight = Ui.dp(ctx, 24)
        top.addView(state, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 4) })
        hint = Ui.text(ctx, getString(R.string.clocks_u1_sw_hint), 15f, R.color.db_text_2, 400).apply { gravity = Gravity.CENTER }
        top.addView(hint, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 12) })
        screen.content.addView(top, Ui.lp(Ui.MATCH, Ui.WRAP))

        lapsCard = Ui.card(ctx, 0)
        table = LapTable(ctx)
        lapsCard.addView(table, Ui.lp(Ui.MATCH, Ui.WRAP))
        more = Ui.textButton(ctx, getString(R.string.clocks_u1_sw_more)) { pages += StopwatchModel.PAGE; shownLines = -1; bindAll() }
        lapsCard.addView(more, Ui.lp(Ui.MATCH, Ui.dp(ctx, 48)))
        screen.content.addView(lapsCard, Ui.cardLp(ctx, 16))

        // dock: [Lap | Reset]  [Start | Pause | Resume]
        val row = Ui.hbox(ctx).apply { setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8)) }
        leftBtn = U1Buttons.tonal(ctx, getString(R.string.clocks_u1_lap)) { v -> onButton(leftOf(), v) }
        rightBtn = Ui.primaryButton(ctx, getString(R.string.clocks_u1_start)) { v -> onButton(StopwatchModel.controls(sw).right, v) }
        row.addView(leftBtn, Ui.lp(0, Ui.WRAP, 1f).apply { marginEnd = Ui.dp(ctx, 12) })
        row.addView(rightBtn, Ui.lp(0, Ui.WRAP, 1f))
        dock.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP))
        showDock(true)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        try { Clocks.addListener(listener) } catch (t: Throwable) { }
        bindAll()
    }

    override fun onStop() {
        visible = false
        big.removeCallbacks(frame)
        try { Clocks.removeListener(listener) } catch (t: Throwable) { }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isFinishing || isDestroyed) return
        big.requestLayout(); table.requestLayout()
    }

    override fun onTabIntent(intent: Intent) { if (visible) bindAll() }

    // ------------------------------------------------------------------ binding

    private fun frameNow(): Now {
        val b = base ?: return Now(SystemClock.elapsedRealtime(), System.currentTimeMillis(), 0)
        return StopwatchModel.frameNow(b, SystemClock.elapsedRealtime(), System.currentTimeMillis())
    }

    private fun bindAll() {
        val st: ClocksState = try { Clocks.state(this) } catch (t: Throwable) { return }
        val now = try { Clocks.now(this) } catch (t: Throwable) { return }
        base = now; baseElapsed = SystemClock.elapsedRealtime()
        sw = st.stopwatch
        val phase = sw.phase
        if (phase != shownPhase) {
            shownPhase = phase
            state.text = when (phase) {
                StopwatchPhase.RUNNING -> getString(R.string.clocks_u1_sw_running)
                StopwatchPhase.PAUSED -> getString(R.string.clocks_u1_sw_paused)
                StopwatchPhase.IDLE -> ""
            }
            hint.visibility = if (phase == StopwatchPhase.IDLE) View.VISIBLE else View.GONE
            val share = StopwatchModel.canShare(sw)
            copyAction.visibility = if (share) View.VISIBLE else View.GONE
            shareAction.visibility = if (share) View.VISIBLE else View.GONE
            if (phase == StopwatchPhase.IDLE) pages = StopwatchModel.PAGE
        }
        bindButtons()
        shownLines = -1
        drawTime(now)
        big.removeCallbacks(frame)
        if (visible && StopwatchModel.needsFrames(sw)) big.postOnAnimation(frame)
    }

    private fun bindButtons() {
        val c = StopwatchModel.controls(sw)
        val l = c.left
        if (l == null) {
            leftBtn.visibility = View.GONE
        } else {
            leftBtn.visibility = View.VISIBLE
            leftBtn.text = label(l)
            leftBtn.isEnabled = c.leftEnabled
            leftBtn.alpha = if (c.leftEnabled) 1f else 0.38f
        }
        rightBtn.text = label(c.right)
    }

    private fun leftOf(): SwButton? = StopwatchModel.controls(sw).left

    private fun label(b: SwButton): String = getString(when (b) {
        SwButton.START -> R.string.clocks_u1_start
        SwButton.PAUSE -> R.string.clocks_u1_pause
        SwButton.RESUME -> R.string.clocks_u1_resume
        SwButton.LAP -> R.string.clocks_u1_lap
        SwButton.RESET -> R.string.clocks_u1_reset
    })

    /** Big time + the live lap row; the table is rebuilt only when the lap count changes. */
    private fun drawTime(now: Now) {
        val text = StopwatchModel.big(sw, now)
        if (text != shownBig) {
            shownBig = text
            val sample = DigitFit.stopwatchSample(text)
            if (sample != big.sample) big.sample = sample
            big.text = styled(text)
            big.contentDescription = text
        }
        val laps = sw.laps.size
        if (laps != shownLaps || shownLines < 0) {
            shownLaps = laps
            val all = StopwatchModel.lines(sw, now)
            val live = if (all.isNotEmpty() && all[0].current) 1 else 0
            val visibleDone = StopwatchModel.visibleCount(all.size - live, pages)
            val shown = all.subList(0, live + visibleDone)
            table.bind(shown)
            shownLines = shown.size
            lapsCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
            more.visibility = if (all.size - live > visibleDone) View.VISIBLE else View.GONE
        } else {
            StopwatchModel.current(sw, now)?.let { table.bindLive(it) }
        }
    }

    /** "00:05.12": the centiseconds at 70 % size in text_2 (still >= 4.5:1, see the record). */
    private fun styled(text: String): CharSequence {
        val i = StopwatchModel.centisStart(text)
        if (i < 0) return text
        val s = SpannableString(text)
        s.setSpan(RelativeSizeSpan(0.7f), i, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.setSpan(ForegroundColorSpan(Ui.color(this, R.color.db_text_2)), i, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    // ------------------------------------------------------------------ actions

    private fun onButton(b: SwButton?, v: View) {
        val ctx = this
        val r: ClocksResult? = try {
            when (b) {
                SwButton.START -> Clocks.swStart(ctx)
                SwButton.PAUSE -> Clocks.swPause(ctx)
                SwButton.RESUME -> Clocks.swResume(ctx)
                SwButton.LAP -> Clocks.swLap(ctx)
                SwButton.RESET -> Clocks.swReset(ctx)
                null -> return
            }
        } catch (t: Throwable) { null }
        if (r != null && r.ok) {
            if (b == SwButton.LAP) Haptics.tick(v) else Haptics.confirm(v)
        } else {
            Haptics.reject(v)
            toast(if (r?.refusal == Refusal.LAP_LIMIT) R.string.clocks_u1_err_lap_limit else R.string.clocks_u1_err_generic)
        }
        bindAll()
        if (b == SwButton.LAP && r != null && r.ok) {
            StopwatchModel.lastLap(sw)?.let { l -> v.announceForAccessibilityCompat(getString(R.string.clocks_u1_sw_lap_done, l.number, l.lap)) }
        }
        if (b == SwButton.RESET) screen.scroll.scrollTo(0, 0)
    }

    private fun lapText(): String? {
        val now = try { Clocks.now(this) } catch (t: Throwable) { return null }
        return LapText.format(StopwatchEngine.laps(sw), StopwatchEngine.elapsed(sw, now), if (Ui.isZh(this)) LapLang.ZH else LapLang.EN)
    }

    private fun copyLaps() {
        val t = lapText() ?: return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.clocks_u1_sw_copy), t))
        // Android 13+ shows its own "Copied" chip (a toast on top would be noise) — except HyperOS / MIUI (QB-HyperOS)
        if (CopyConfirm.ownToast(android.os.Build.VERSION.SDK_INT, android.os.Build.MANUFACTURER)) toast(R.string.clocks_u1_sw_copied)
    }

    private fun shareLaps() {
        val t = lapText() ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t)
        try { startActivity(Intent.createChooser(send, getString(R.string.clocks_u1_sw_share))) } catch (e: Throwable) { toast(R.string.clocks_u1_err_generic) }
    }

    private fun toast(res: Int) { Toast.makeText(this, getString(res), Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        big.removeCallbacks(frame)
        super.onDestroy()
    }
}

/** A one-off polite announcement (the lap just recorded); the state line covers everything else. */
private fun View.announceForAccessibilityCompat(text: String) {
    @Suppress("DEPRECATION")
    announceForAccessibility(text)
}
