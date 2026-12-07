package com.lulabs.wakelu.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.gallery.CellSize
import com.lulabs.wakelu.ui.gallery.GalleryPreview
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.widget.WidgetColorModes
import com.lulabs.wakelu.widget.WidgetKind
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPin

/** In-app widget gallery: the real widgets (lane D's renderer) on a wallpaper sample, live look options, Add to home screen.
 *  W2: size chips sit above the preview (R2-N13), Pixel-class cells with a "Size varies by home screen" caption (R2-S3),
 *  the pin note next to Add (QA N13: requestPinAppWidget can't carry the chosen size), labels and chips on one 20 dp
 *  start line (R2-N13), and the widget-settings wording for show-all and Wallpaper colors (R2-N5, QA N15).
 *  W3 (QA V4-N2): when the home screen ignores the pin request, an in-page notice appears right above the manual
 *  steps (and the page scrolls to it) instead of a toast, which HyperOS drew on top of those steps. */
class WidgetGalleryActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private lateinit var preview: GalleryPreview
    private val kindChips by lazy { Ui.hbox(this) }
    private val sizeChips by lazy { Ui.hbox(this) }
    private val wallChips by lazy { Ui.hbox(this) }
    private val colorChips by lazy { Ui.hbox(this) }
    private lateinit var showAllRow: Ui.Row
    private lateinit var showAll: OneUiSwitch
    private lateinit var transValue: TextView
    private lateinit var hint: TextView
    private lateinit var notice: TextView
    private var kind = WidgetKind.ALARMS
    private var size = CellSize(4, 2)
    private var darkWall = false
    private var opts = WidgetOptions()
    private val repoListener: () -> Unit = { refresh() }

    private fun kindName(k: WidgetKind) = getString(when (k) {
        WidgetKind.ALARMS -> R.string.widget_alarms_name
        WidgetKind.NEXT -> R.string.widget_next_name
        WidgetKind.CLOCK -> R.string.widget_clock_name
        WidgetKind.NEXT_COMPACT -> R.string.p11_widget_name
    })

    /** 1.1 lane P (WIDGET_DESIGN_1.1 §f / §g): the kind chips; the pill is the short "Compact" / 「精簡」 entry right
     *  after Next alarm (the preview and its title keep the full [kindName]). */
    private fun chipName(k: WidgetKind): String = if (k == WidgetKind.NEXT_COMPACT) getString(R.string.p11_chip) else kindName(k)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        darkWall = Ui.isNight(this)
        screen = CollapsingScreen(this, getString(R.string.gallery_title))
        screen.setSub(getString(R.string.gallery_sub))
        preview = GalleryPreview(this)
        val c = screen.content
        c.addView(scroller(kindChips), lp(MATCH, WRAP).margins(this, 0, 4, 0, 0))
        c.addView(scroller(sizeChips), lp(MATCH, WRAP).margins(this, 0, 8, 0, 0))
        c.addView(preview.frame, lp(MATCH, WRAP).margins(this, 0, 12, 0, 0))
        c.addView(Ui.text(this, getString(R.string.w_gal_caption), 13f, R.color.db_text_2, 400),
            lp(MATCH, WRAP).margins(this, 20, 8, 20, 0))
        c.addView(Ui.sectionHeader(this, getString(R.string.gallery_wall)), lp(MATCH, WRAP))
        c.addView(scroller(wallChips), lp(MATCH, WRAP))
        c.addView(Ui.sectionHeader(this, getString(R.string.gallery_color)), lp(MATCH, WRAP))
        c.addView(scroller(colorChips), lp(MATCH, WRAP))
        c.addView(optionsCard(), lp(MATCH, WRAP).margins(this, 0, 16, 0, 0))
        c.addView(Ui.primaryButton(this, getString(R.string.gallery_add)) { Haptics.confirm(it); addToHome() },
            lp(MATCH, WRAP).margins(this, 0, 24, 0, 0))
        c.addView(Ui.text(this, getString(R.string.w_gal_pin_note), 13f, R.color.db_text_2, 400).apply {
            setLineSpacing(0f, 1.15f) }, lp(MATCH, WRAP).margins(this, 20, 10, 20, 0))
        // W3 (QA V4-N2/N3): the "nothing happened" feedback is IN the page, right above the steps it points to (a
        // toast is drawn by the launcher/system wherever it likes: HyperOS put it on top of these very steps).
        notice = Ui.text(this, getString(R.string.w_gal_add_none), 14f, R.color.db_text, 500).apply {
            setLineSpacing(0f, 1.15f)
            val p = dp(context, 14)
            setPadding(p, dp(context, 12), p, dp(context, 12))
            background = Ui.round(context, Ui.color(context, R.color.db_accent_soft), 14f, Ui.color(context, R.color.db_accent), 1.5f)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        c.addView(notice, lp(MATCH, WRAP).margins(this, 20, 14, 20, 0))
        hint = Ui.text(this, hintText(), 14f, R.color.db_text_2, 400).apply { setLineSpacing(0f, 1.15f) }
        c.addView(hint, lp(MATCH, WRAP).margins(this, 20, 12, 20, 8))
        setContentView(screen.root)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        // HyperOS QA vc3 V3-S1: HyperOS pauses + resumes us within ~90 ms on a pin request it then ignores. A pause that
        // short is not a pin dialog the user saw, so it must not cancel the "nothing happened" fallback.
        if (pausedSincePin && pauseAt > 0 && SystemClock.uptimeMillis() - pauseAt < 600) pausedSincePin = false
        pauseAt = 0
        AlarmRepo.addListener(repoListener); refresh()
    }
    override fun onPause() {
        pausedSincePin = true; pauseAt = SystemClock.uptimeMillis()
        AlarmRepo.removeListener(repoListener); super.onPause()
    }

    /** HyperOS QA R-S8: true once anything (the launcher's pin dialog) took the screen after "Add to home screen". */
    private var pausedSincePin = true
    private var pauseAt = 0L

    private fun scroller(row: LinearLayout): View = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        row.setPadding(dp(context, 20), 0, dp(context, 20), 0)   // R2-N13: same 20 dp start as the section labels
        addView(row)
    }

    private fun optionsCard(): LinearLayout {
        val card = Ui.card(this)
        val tr = Ui.vbox(this).apply { setPadding(dp(context, 20), dp(context, 14), dp(context, 20), dp(context, 8)) }
        val head = Ui.hbox(this)
        head.addView(Ui.text(this, getString(R.string.gallery_transparency), 17f, R.color.db_text, 400), lp(0, WRAP, 1f))
        transValue = Ui.text(this, "", 14f, R.color.db_accent_text, 500)
        head.addView(transValue, lp(WRAP, WRAP))
        tr.addView(head, lp(MATCH, WRAP))
        val bar = SeekBar(this).apply {
            max = 100
            progress = opts.transparency
            val acc = ColorStateList.valueOf(Ui.color(context, R.color.db_accent))
            progressTintList = acc; thumbTintList = acc
            // 1.0 FXU N3: inactive track db_check_off (4.20 / 5.51:1 vs the card; db_switch_track_off was 1.37 / 1.58).
            // The framework track is white at ?disabledAlpha, tinted SRC_IN, so the tint drew at 26-30 % alpha: SRC
            // paints it opaque.
            progressBackgroundTintList = ColorStateList.valueOf(Ui.color(context, R.color.db_check_off))
            progressBackgroundTintMode = android.graphics.PorterDuff.Mode.SRC
            contentDescription = getString(R.string.gallery_transparency)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    if (p % 10 == 0) Haptics.tick(s)
                    opts = opts.copy(transparency = p); refresh()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        tr.addView(bar, lp(MATCH, dp(this, 40)).margins(this, -8, 4, -8, 0))
        card.addView(tr, lp(MATCH, WRAP))
        card.addView(Ui.divider(this))
        showAll = OneUiSwitch(this).apply {
            isChecked = opts.showAll
            contentDescription = getString(R.string.w_cfg_show_all)
            onUserToggle = { _, on -> opts = opts.copy(showAll = on); refresh() }
        }
        showAllRow = Ui.row(this, getString(R.string.w_cfg_show_all), getString(R.string.w_cfg_show_all_sub))   // R2-N5
        showAllRow.setTrailing(showAll)
        showAllRow.onClick { showAll.toggle() }
        switchRowA11y(showAllRow, showAll,
            getString(R.string.w_cfg_show_all) + getString(R.string.ui_a11y_sep) + getString(R.string.w_cfg_show_all_sub))
        card.addView(showAllRow, lp(MATCH, WRAP))
        return card
    }

    /**
     * 0.2.0 fix lane F5 (emulator QA NIT N3): [row] is the ONE accessibility node of its setting, like the widget
     * settings screen's Switch (WidgetConfigActivity.showAllCard: label + sub-line as its text, Switch role, checked
     * state): it reads [label], the Switch role and [sw]'s checked state, live (read at every node query, so a flip
     * from the row, the switch or TalkBack's double-tap is announced as the new state). [sw] and the row's two texts
     * are hidden from accessibility so the state is never split from its label; [sw] still toggles by touch.
     */
    private fun switchRowA11y(row: Ui.Row, sw: OneUiSwitch, label: CharSequence) {
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        row.contentDescription = label
        Ui.quiet(row.title, row.sub, sw)
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                info.isChecked = sw.isChecked
            }
            // the click event a flip sends carries the NEW state, so TalkBack says "On" / "Off" after a double-tap
            override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = android.widget.Switch::class.java.name
                event.isChecked = sw.isChecked
            }
        }
    }

    /** 1.1 lane M (§c.5): the gallery chip label of a colour mode. R2-N5: the wallpaper chip uses the widget-settings
     *  wording (w_cfg_wall, 「桌布顏色」 everywhere since 1.1); gallery_color_auto says "Wakelu" / 「晨曦」. */
    private fun colorLabel(mode: Int): Int = when (mode) {
        WidgetColorModes.WALLPAPER -> R.string.w_cfg_wall
        WidgetColorModes.WAKELU -> R.string.gallery_color_auto
        WidgetColorModes.LIGHT -> R.string.gallery_color_light
        else -> R.string.gallery_color_dark
    }

    private fun chipRow(row: LinearLayout, labels: List<CharSequence>, sel: Int, pick: (Int) -> Unit) {
        row.removeAllViews()
        labels.forEachIndexed { i, s ->
            row.addView(Ui.chip(this, s, i == sel) { v -> if (i != sel) { Haptics.tick(v); pick(i) } },
                lp(WRAP, WRAP).margins(this, if (i == 0) 0 else 8, 0, 0, 0))
        }
    }

    /** 0.4 lane-W:gallery-kinds - the Timer / Stopwatch / World clock widgets follow the three 0.1 widgets in the
     *  kind chips; non-null = one of them is shown ([kind] then keeps its last 0.1 value, unused). */
    private var clocksKind: com.lulabs.wakelu.clocks.widget.ClocksWidgetKind? = null

    private fun refresh() {
        val kinds = listOf(WidgetKind.ALARMS, WidgetKind.NEXT, WidgetKind.NEXT_COMPACT, WidgetKind.CLOCK)
        val ckinds = com.lulabs.wakelu.clocks.widget.ClocksGallery.kinds()
        val names = kinds.map { chipName(it) } + ckinds.map { com.lulabs.wakelu.clocks.widget.ClocksGallery.name(this, it) }
        val sel = clocksKind?.let { kinds.size + ckinds.indexOf(it) } ?: kinds.indexOf(kind)
        chipRow(kindChips, names, sel) { i ->
            if (i < kinds.size) {
                clocksKind = null
                kind = kinds[i]
                val s = GalleryPreview.sizes(kind)
                size = defaultSize(kind, s)
            } else {
                val ck = ckinds[i - kinds.size]
                clocksKind = ck
                size = com.lulabs.wakelu.clocks.widget.ClocksGallery.defaultSize(ck)
            }
            refresh()
        }
        val sizes = clocksKind?.let { com.lulabs.wakelu.clocks.widget.ClocksGallery.sizes(it) } ?: GalleryPreview.sizes(kind)
        if (size !in sizes) size = clocksKind?.let { com.lulabs.wakelu.clocks.widget.ClocksGallery.defaultSize(it) } ?: defaultSize(kind, sizes)
        chipRow(sizeChips, sizes.map { getString(R.string.gallery_size, it.cols, it.rows) }, sizes.indexOf(size)) { i -> size = sizes[i]; refresh() }
        chipRow(wallChips, listOf(getString(R.string.gallery_wall_light), getString(R.string.gallery_wall_dark)), if (darkWall) 1 else 0) { i ->
            darkWall = i == 1; refresh() }
        // 1.1 lane M (§c.5): chips in WidgetColorModes order (Wallpaper colors · Wakelu · Light · Dark); a chip's index
        // is not its mode, so preselect = indexOf(stored) and a pick stores modeAt(i). Chips have no sub-line, so the
        // Wakelu chip's "follows dark mode" goes in its TalkBack text.
        val colors = WidgetColorModes.ORDER.map { m -> getString(colorLabel(m)) }
        chipRow(colorChips, colors, WidgetColorModes.indexOf(opts.colorMode)) { i ->
            opts = opts.copy(colorMode = WidgetColorModes.modeAt(i)); refresh() }
        colorChips.getChildAt(WidgetColorModes.indexOf(WidgetColorModes.WAKELU))?.contentDescription =
            getString(R.string.m11_color_wakelu_desc)
        transValue.text = getString(R.string.gallery_percent, opts.transparency)
        showAllRow.visibility = if (kind == WidgetKind.ALARMS && clocksKind == null) View.VISIBLE else View.GONE
        (showAllRow.parent as? LinearLayout)?.let { p -> p.getChildAt(1)?.visibility = showAllRow.visibility }
        // 0.4 lane-W:gallery-show - a clocks widget previews through ClocksGallery (same frame, sizes, wallpaper)
        val shownClocks = clocksKind
        if (shownClocks != null) com.lulabs.wakelu.clocks.widget.ClocksGallery.show(preview, shownClocks, size, opts, darkWall)
        else preview.show(kind, size, opts, darkWall, kindName(kind))
        // 0.4 fix3 QA04b-6: the subtitle names what the picked widget shows (the 0.1 kinds keep gallery_sub)
        screen.setSub(if (shownClocks != null) com.lulabs.wakelu.clocks.widget.ClocksGallery.sub(this, shownClocks) else getString(R.string.gallery_sub))
    }

    /** The provider's own target size (4x2 Alarms / Clock, 2x2 Next): what a pin actually places (QA N13). */
    private fun defaultSize(k: WidgetKind, s: List<CellSize>): CellSize = when (k) {
        WidgetKind.ALARMS -> s.getOrElse(1) { s[0] }
        WidgetKind.NEXT -> s.getOrElse(2) { s[0] }
        WidgetKind.CLOCK -> s[0]
        WidgetKind.NEXT_COMPACT -> s[0]   // 1.1 lane P: the pill's own 2x1 target
    }

    private fun isXiaomi(): Boolean {
        val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return "xiaomi" in m || "redmi" in m || "poco" in m
    }

    private fun hintText(): String =
        if (isXiaomi()) getString(R.string.gallery_add_hint) + "\n\n" + getString(R.string.w10_gallery_add_xiaomi)   // 1.0 FXW: HyperOS zh-TW 「桌面捷徑」
        else getString(R.string.gallery_add_hint)

    private fun addToHome() {
        notice.visibility = View.GONE
        val pinClocks = clocksKind   // 0.4 lane-W:gallery-pin
        val ok = try {
            if (pinClocks != null) com.lulabs.wakelu.clocks.widget.ClocksGallery.pin(this, pinClocks, opts)
            else WidgetPin.isSupported(this) && WidgetPin.request(this, kind, opts)
        } catch (t: Throwable) { false }
        hint.setTextColor(Ui.color(this, if (ok) R.color.db_text_2 else R.color.db_text))
        if (!ok) { screen.scroll.post { screen.scrollToView(hint) }; return }
        // Some launchers (HyperOS with Home screen shortcuts denied) accept the request and silently show nothing.
        // If no pin dialog took the screen within ~2.5 s, say so and point at the manual steps.
        pausedSincePin = false
        window.decorView.postDelayed({
            if (isFinishing || isDestroyed || pausedSincePin || !hasWindowFocus()) return@postDelayed
            hint.setTextColor(Ui.color(this, R.color.db_text))
            notice.visibility = View.VISIBLE
            screen.scroll.post { screen.scrollToView(notice) }
        }, 2500L)
    }
}
