package com.lulabs.wakelu.ui.kit

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp

/**
 * One UI page scaffold (lane C1 kit): a tall expanded header (~39% of the screen in portrait, like One UI's
 * "extended app bar") with a big centred title + sub-line; the toolbar row (nav, compact title, action icons) sits at
 * the bottom of that header (thumb-reachable) and pins to the top as you scroll; the big title fades out while the
 * compact title fades in, tied to the scroll position; a half-collapsed header snaps open/closed when the scroll
 * settles. Landscape / short screens (< 560dp tall): no expanded header, compact title always shown.
 *
 *   val s = CollapsingScreen(this, getString(R.string.settings_title))   // showBack = true -> back arrow finishes
 *   s.content.addView(Ui.card(this), Ui.cardLp(this))                     // page column (side gutters applied)
 *   s.actions.addView(Ui.iconButton(...))                                 // toolbar icons (right)
 *   s.bottom.addView(bar); s.setBottomVisible(true)                       // pinned bottom bar (nav inset applied)
 *   setContentView(s.root)                                                // call Ui.edgeToEdge(this) first
 */
class CollapsingScreen(val act: Activity, title: CharSequence, showBack: Boolean = true) {
    private val ctx: Context = act
    val root = FrameLayout(ctx)
    val scroll = HeaderScrollView(ctx)
    private val column = Ui.vbox(ctx)
    val header = FrameLayout(ctx)
    val headerText: LinearLayout = Ui.vbox(ctx)
    val bigTitle: TextView = Ui.text(ctx, title, 30f, R.color.db_text, 400)
    val bigSub: TextView = Ui.text(ctx, null, 15f, R.color.db_text_2, 400)
    /** The page column: add cards / sections here. */
    val content: LinearLayout = Ui.vbox(ctx)
    private val statusScrim = View(ctx)
    val bar: LinearLayout = Ui.hbox(ctx)
    /** Left of the compact title: back button by default; selection mode can put a "select all" here. */
    val navSlot: LinearLayout = Ui.hbox(ctx)
    val barTitle: TextView = Ui.text(ctx, title, 20f, R.color.db_text, 600)
    /** Right side of the toolbar: icon buttons. */
    val actions: LinearLayout = Ui.hbox(ctx)
    /** Pinned bottom slot (selection bar, Save/Cancel...). Nav-bar inset padding is applied to it. */
    val bottom = FrameLayout(ctx)
    /** 0.4 lane-T:tabs-slot - bottom tabs (clocks.ui.Tabs.install): pinned lowest, under [bottom] in z-order,
     *  nav-bar inset applied; slides away while [bottom] shows (selection bar). Never attached = never in the
     *  view tree: zero height, insets and scroll padding exactly as before. */
    val tabs = FrameLayout(ctx)
    private var tabsAttached = false
    private var tabsShown = false

    /** 0.4 lane T: pin [v] (tab bar + its dock) to the bottom. Once per screen. */
    fun attachTabs(v: View) {
        if (tabsAttached) return
        tabsAttached = true
        tabs.setBackgroundColor(Ui.color(ctx, R.color.db_bar_bg))
        tabs.addView(v, Ui.flp(MATCH, WRAP))
        tabs.setPadding(insetL, 0, insetR, insetBottom)
        tabs.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) updateScrollPadding() }
        root.addView(tabs, root.indexOfChild(bottom), Ui.flp(MATCH, WRAP, Gravity.BOTTOM))
        setTabsShown(!bottomVisible, false)
        updateScrollPadding()
    }

    private fun setTabsShown(show: Boolean, animate: Boolean) {
        tabsShown = show
        tabs.animate().cancel()
        if (show) {
            tabs.visibility = View.VISIBLE
            if (animate) tabs.animate().translationY(0f).setDuration(220).start() else tabs.translationY = 0f
        } else if (animate && tabs.height > 0) {
            tabs.animate().translationY(tabs.height.toFloat()).setDuration(180)
                .withEndAction { if (!tabsShown) tabs.visibility = View.GONE }.start()
        } else {
            tabs.visibility = View.GONE
        }
    }
    var backButton: ImageView? = null; private set

    /** 0 = fully expanded ... 1 = collapsed. */
    var onCollapse: ((Float) -> Unit)? = null
    var expandable = true; private set
    val barH = dp(ctx, 56)
    var expandedH = 0; private set
    private var insetTop = 0
    private var insetBottom = 0
    private var insetL = 0
    private var insetR = 0
    private var lastW = 0
    private var lastH = 0
    private var bottomVisible = false

    init {
        root.setBackgroundColor(Ui.color(ctx, R.color.db_bg))
        // header
        bigTitle.gravity = Gravity.CENTER
        bigTitle.maxLines = 3; bigTitle.ellipsize = TextUtils.TruncateAt.END
        bigTitle.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // R2-S7: no orphaned 響鈴 / "min"
        bigTitle.isAccessibilityHeading = true
        bigSub.gravity = Gravity.CENTER
        bigSub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // 1.0 QE-V-R R-N3 (= 0.4 P2-N10): no lone 「你。」
        bigSub.visibility = View.GONE
        headerText.gravity = Gravity.CENTER
        headerText.addView(bigTitle, lp(MATCH, WRAP))
        headerText.addView(bigSub, lp(MATCH, WRAP).apply { topMargin = dp(ctx, 10) })
        header.addView(headerText, Ui.flp(MATCH, WRAP, Gravity.CENTER).apply {
            leftMargin = dp(ctx, 28); rightMargin = dp(ctx, 28)
        })
        // first-frame estimate; relayout() replaces it once the real size + insets are known
        column.addView(header, lp(MATCH, (ctx.resources.displayMetrics.heightPixels * 0.39f).toInt()))
        content.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0)
        column.addView(content, lp(MATCH, WRAP))
        scroll.isFillViewport = true
        scroll.clipToPadding = false
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.addView(column, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, Ui.flp(MATCH, MATCH))
        // status scrim + toolbar row
        statusScrim.setBackgroundColor(Ui.color(ctx, R.color.db_bg))
        root.addView(statusScrim, Ui.flp(MATCH, 0, Gravity.TOP))
        bar.setBackgroundColor(Ui.color(ctx, R.color.db_bg))
        bar.addView(navSlot, lp(WRAP, MATCH))
        barTitle.maxLines = 1; barTitle.ellipsize = TextUtils.TruncateAt.END
        barTitle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        bar.addView(barTitle, lp(0, WRAP, 1f))
        actions.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        bar.addView(actions, lp(WRAP, MATCH))
        root.addView(bar, Ui.flp(MATCH, barH, Gravity.TOP))
        if (showBack) {
            val b = Ui.iconButton(ctx, R.drawable.ic_ui_back, ctx.getString(R.string.ui_back)) { act.finish() }
            navSlot.addView(b, lp(dp(ctx, 48), dp(ctx, 48)).apply { leftMargin = dp(ctx, 4) })
            backButton = b
            barTitle.setPadding(dp(ctx, 4), 0, dp(ctx, 8), 0)
        } else {
            barTitle.setPadding(dp(ctx, 24), 0, dp(ctx, 8), 0)
        }
        actions.setPadding(0, 0, dp(ctx, 4), 0)
        // bottom slot
        bottom.visibility = View.GONE
        // 1.0 FXU N9: the slot pads the navigation inset under its bar; paint that strip in the bar colour (like [tabs])
        // so list cards don't show through below the selection bar.
        bottom.setBackgroundColor(Ui.color(ctx, R.color.db_bar_bg))
        root.addView(bottom, Ui.flp(MATCH, WRAP, Gravity.BOTTOM))
        bottom.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) updateScrollPadding() }

        root.setOnApplyWindowInsetsListener { _, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            insetTop = i.top; insetBottom = i.bottom; insetL = i.left; insetR = i.right
            relayout()
            insets
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (r - l != lastW || b - t != lastH) { lastW = r - l; lastH = b - t; root.post { relayout() } }
        }
        scroll.onScroll = { y -> applyScroll(y) }
    }

    fun setTitle(t: CharSequence) { bigTitle.text = t; barTitle.text = t; refitHeader() }

    fun setSub(s: CharSequence?) {
        bigSub.text = s
        // RC7 F-S5b-3: the alarms sub keeps its date / time whole with TextFit.keepTogether; TalkBack gets it without the joiners
        bigSub.contentDescription = if (s != null && s.indexOf('\u2060') >= 0) TextFit.plain(s) else null
        bigSub.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
        refitHeader()
    }

    /** 1.0 QE-V-R R-S2: at the largest font sizes the title + sub were taller than the fixed header room, so the toolbar
     *  row covered the sub's second line (「11月11日 週三 · 上午 6:30」 lost 「6:30」). The expanded header now grows to its
     *  measured text, capped at 0.6 × the screen (past that the title's own maxLines + ellipsis apply). At normal sizes
     *  the old height (max(bar + 150 dp, 0.39 × h)) is larger, so nothing moves. */
    private fun headerTextNeed(): Int {
        val avail = root.width - insetL - insetR - dp(ctx, 56)   // headerText has 28 dp side margins
        if (avail <= 0) return 0
        headerText.measure(View.MeasureSpec.makeMeasureSpec(avail, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return headerText.measuredHeight
    }

    private fun expandedFor(h: Int): Int {
        val base = Math.max(insetTop + barH + dp(ctx, 150), (h * 0.39f).toInt())
        val need = insetTop + barH + headerTextNeed() + dp(ctx, 24)
        return Math.max(base, Math.min(need, (h * 0.6f).toInt()))
    }

    /** Title / sub changed: re-fit the header when its height would change (posted, never inside a layout pass). */
    private fun refitHeader() {
        if (!expandable || root.height == 0) return
        root.post { if (expandable && root.height > 0 && expandedFor(root.height) != expandedH) relayout() }
    }

    fun setBottomVisible(v: Boolean) {
        if (v == bottomVisible) return
        bottomVisible = v
        if (tabsAttached) setTabsShown(!v, true)   // 0.4 lane-T:tabs-hide - the selection bar takes the bottom
        if (v) {
            bottom.visibility = View.VISIBLE
            bottom.translationY = dp(ctx, 80).toFloat()
            bottom.animate().translationY(0f).setDuration(220).start()
        } else {
            bottom.animate().translationY(bottom.height.toFloat().coerceAtLeast(1f)).setDuration(180)
                .withEndAction { if (!bottomVisible) bottom.visibility = View.GONE; updateScrollPadding() }.start()
        }
        updateScrollPadding()
    }

    /** Smooth-scroll so [v] (a descendant of [content]) sits just under the pinned toolbar. */
    fun scrollToView(v: View) {
        var y = 0; var cur: View? = v
        while (cur != null && cur !== column) { y += cur.top; cur = cur.parent as? View }
        scroll.smoothScrollTo(0, (y - insetTop - barH - dp(ctx, 12)).coerceAtLeast(0))
    }

    fun collapseRange(): Int = (expandedH - insetTop - barH).coerceAtLeast(0)

    private fun relayout() {
        val h = root.height
        if (h == 0) return
        val land = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val hDp = h / ctx.resources.displayMetrics.density
        expandable = !land && hDp >= 560f
        expandedH = if (expandable) expandedFor(h) else insetTop + barH   // R-S2: grows to fit large-font text
        header.setPadding(insetL, insetTop, insetR, barH)
        headerText.visibility = if (expandable) View.VISIBLE else View.INVISIBLE
        (header.layoutParams as LinearLayout.LayoutParams).height = expandedH
        header.layoutParams = header.layoutParams
        (statusScrim.layoutParams as FrameLayout.LayoutParams).height = insetTop
        statusScrim.layoutParams = statusScrim.layoutParams
        bar.setPadding(insetL, 0, insetR, 0)
        content.setPadding(dp(ctx, 12) + insetL, 0, dp(ctx, 12) + insetR, 0)
        content.minimumHeight = (h - insetTop - barH).coerceAtLeast(0)
        bottom.setPadding(insetL, 0, insetR, insetBottom)
        if (tabsAttached) tabs.setPadding(insetL, 0, insetR, insetBottom)   // 0.4 lane-T:tabs-inset
        scroll.snapRange = collapseRange()
        updateScrollPadding()
        applyScroll(scroll.scrollY)
    }

    private fun updateScrollPadding() {
        val extra = if (bottomVisible && bottom.height > 0) bottom.height
            else if (tabsShown && tabs.height > 0) tabs.height else insetBottom   // 0.4 lane-T:tabs-pad
        scroll.setPadding(0, 0, 0, extra + dp(ctx, 24))
        // keep the "can always collapse" guarantee: content min height excludes the bottom padding
        val h = root.height
        if (h > 0) content.minimumHeight = (h - insetTop - barH - extra - dp(ctx, 24)).coerceAtLeast(0)
    }

    private fun applyScroll(y: Int) {
        val range = collapseRange()
        val f = if (range == 0) 1f else (y / range.toFloat()).coerceIn(0f, 1f)
        bar.translationY = (expandedH - barH - y).coerceAtLeast(insetTop).toFloat()
        if (expandable) {
            headerText.alpha = (1f - f * 1.7f).coerceIn(0f, 1f)
            headerText.translationY = y * 0.3f
            barTitle.alpha = ((f - 0.6f) / 0.4f).coerceIn(0f, 1f)
        } else {
            barTitle.alpha = 1f
        }
        onCollapse?.invoke(f)
    }
}

/** ScrollView that reports its scroll position and snaps a half-collapsed header (0 < y < [snapRange]). */
class HeaderScrollView(ctx: Context) : ScrollView(ctx) {
    var snapRange = 0
    var onScroll: ((Int) -> Unit)? = null
    private var touching = false
    private val snap = Runnable {
        val y = scrollY
        if (!touching && snapRange > 0 && y > 0 && y < snapRange) smoothScrollTo(0, if (y < snapRange / 2) 0 else snapRange)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke(t)
        removeCallbacks(snap)
        if (!touching) postDelayed(snap, 90)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; removeCallbacks(snap) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { touching = false; removeCallbacks(snap); postDelayed(snap, 120) }
        }
        return super.dispatchTouchEvent(ev)
    }
}
