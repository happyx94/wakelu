package com.lulabs.wakelu.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.widget.WidgetConfigUi.dp

/*
 * Lane D / W2. Widget settings (APPWIDGET_CONFIGURE; reconfigurable + configuration_optional, so it opens only from the
 * launcher's widget settings). Result is RESULT_CANCELED until Save. Live preview = the real render at this widget's
 * reported size (fitted to the screen) on a sample wallpaper matching the phone's wallpaper brightness class.
 * W2: show-all defaults on (R2-M2); "Text color" (Auto / White / Black, R2-S4) appears once the card is see-through.
 */
class WidgetConfigActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var kind = WidgetKind.ALARMS
    private var opts = WidgetOptions()
    private lateinit var previewHost: FrameLayout
    private lateinit var pct: TextView
    private lateinit var note: TextView
    private var textChoice = 0
    private lateinit var textSection: View
    private lateinit var textCard: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val cls = try { AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className } catch (t: Throwable) { null }
        kind = when (cls) {
            NextAlarmWidgetProvider::class.java.name -> WidgetKind.NEXT
            ClockWidgetProvider::class.java.name -> WidgetKind.CLOCK
            NextCompactWidgetProvider::class.java.name -> WidgetKind.NEXT_COMPACT   // 1.1 lane P: the pill
            else -> WidgetKind.ALARMS
        }
        opts = savedInstanceState?.let {
            WidgetOptions(it.getInt("t", 0), it.getInt("c", WidgetOptions().colorMode), it.getBoolean("a", WidgetOptions().showAll))
        } ?: WidgetPrefs.get(this, widgetId)
        textChoice = savedInstanceState?.getInt("x", 0) ?: WidgetPrefs.textColor(this, widgetId)
        setContentView(build())
        refresh()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("t", opts.transparency); out.putInt("c", opts.colorMode); out.putBoolean("a", opts.showAll)
        out.putInt("x", textChoice)
    }

    private fun build(): View {
        val p = dp(this, 20)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, 0, p, dp(context, 16)) }
        col.addView(WidgetConfigUi.text(this, R.string.w_cfg_title, 24f, R.color.db_text, bold = true).apply {
            setPadding(0, dp(context, 20), 0, dp(context, 4)); isAccessibilityHeading = true })
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_preview))
        val wallDark = WidgetPalette.wall(this) == WidgetPalette.Wall.DARK
        previewHost = InertPreview(this).apply {   // 1.1 F6: the preview can never toggle a real alarm
            background = getDrawable(if (wallDark) R.drawable.ic_ui_wallpaper_dark else R.drawable.ic_ui_wallpaper_light)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) =
                    o.setRoundRect(0, 0, v.width, v.height, dp(context, 20).toFloat())
            }
            setPadding(dp(context, 16), dp(context, 20), dp(context, 16), dp(context, 20))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        col.addView(previewHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_transparency))
        col.addView(transparencyCard())
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_color))
        col.addView(colorCard())
        textSection = WidgetConfigUi.section(this, R.string.w_cfg_text)
        col.addView(textSection)
        textCard = textCard()
        col.addView(textCard)
        if (kind == WidgetKind.ALARMS) { col.addView(WidgetConfigUi.gap(this, 12)); col.addView(showAllCard()) }
        col.addView(buttons())
        val scroll = ScrollView(this).apply { addView(col); setBackgroundColor(getColor(R.color.db_bg)) }
        scroll.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
        }
        return scroll
    }

    private fun transparencyCard(): View {
        val card = WidgetConfigUi.card(this)
        val r = WidgetConfigUi.row(this)
        val bar = SeekBar(this).apply {
            max = 100; progress = opts.transparency
            contentDescription = getString(R.string.w_cfg_transparency)
            minimumHeight = dp(context, 48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    val v = (p + 2) / 5 * 5
                    if (v != opts.transparency) { opts = opts.copy(transparency = v); refresh() }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        r.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pct = TextView(this).apply {
            textSize = 16f; setTextColor(getColor(R.color.db_text)); minWidth = dp(context, 52)
            gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
        }
        r.addView(pct)
        card.addView(r)
        note = WidgetConfigUi.text(this, R.string.w_cfg_see_through_note, 13f, R.color.db_text_2).apply {
            setPadding(0, dp(context, 2), 0, dp(context, 6)) }
        card.addView(note)
        return card
    }

    private fun colorCard(): View {
        val card = WidgetConfigUi.card(this)
        // 1.1 lane M (§c.5): shared radios in WidgetColorModes order; the listener gets the stored mode, not the index
        card.addView(WidgetConfigUi.colorGroup(this, opts.colorMode) { m ->
            if (m != opts.colorMode) { opts = opts.copy(colorMode = m); refresh() }
        })
        return card
    }

    /** R2-S4: see-through text color. Auto = WidgetPalette.seeTextFor (white + shadow on mixed / unknown wallpapers). */
    private fun textCard(): View {
        val card = WidgetConfigUi.card(this)
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val ids = intArrayOf(View.generateViewId(), View.generateViewId(), View.generateViewId())
        group.addView(WidgetConfigUi.radio(this, ids[0], R.string.w_cfg_text_auto, R.string.w_cfg_text_auto_sub))
        group.addView(WidgetConfigUi.radio(this, ids[1], R.string.w_cfg_text_white, null))
        group.addView(WidgetConfigUi.radio(this, ids[2], R.string.w_cfg_text_black, null))
        group.check(ids[textChoice.coerceIn(0, 2)])
        group.setOnCheckedChangeListener { _, checked ->
            val m = ids.indexOf(checked)
            if (m >= 0 && m != textChoice) { textChoice = m; refresh() }
        }
        card.addView(group)
        card.addView(WidgetConfigUi.text(this, R.string.w_cfg_text_note, 13f, R.color.db_text_2).apply {
            setPadding(0, dp(context, 2), 0, dp(context, 6)) })
        return card
    }

    private fun showAllCard(): View {
        val card = WidgetConfigUi.card(this)
        val sw = Switch(this).apply {
            text = getString(R.string.w_cfg_show_all) + "\n" + getString(R.string.w_cfg_show_all_sub)
            textSize = 16f
            setTextColor(getColor(R.color.db_text))
            minHeight = dp(context, 56)
            isChecked = opts.showAll
            setOnCheckedChangeListener { _, on -> opts = opts.copy(showAll = on); refresh() }
        }
        card.addView(sw)
        return card
    }

    private fun buttons(): View {
        val r = WidgetConfigUi.row(this).apply {
            gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 24), 0, 0)
        }
        r.addView(WidgetConfigUi.button(this, R.string.w_cfg_cancel, filled = false).apply { setOnClickListener { finish() } })
        r.addView(WidgetConfigUi.gap(this, 0), LinearLayout.LayoutParams(dp(this, 8), 1))
        r.addView(WidgetConfigUi.button(this, R.string.w_cfg_save, filled = true).apply { setOnClickListener { save() } })
        return r
    }

    private fun refresh() {
        pct.text = getString(R.string.w_cfg_pct, opts.transparency)
        val see = opts.transparency > WidgetPalette.T_SEE
        note.visibility = if (see) View.VISIBLE else View.GONE
        textSection.visibility = if (see) View.VISIBLE else View.GONE
        textCard.visibility = if (see) View.VISIBLE else View.GONE
        previewHost.removeAllViews()
        val (w, h) = previewSize()
        try {
            val rv = WidgetHost.renderOne(this, kind, w, h, opts, null, textChoice)
            val v = rv.apply(this, previewHost)
            previewHost.addView(v, FrameLayout.LayoutParams(dp(this, w), dp(this, h)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL })
        } catch (t: Throwable) {
            android.util.Log.w("WakeluWidget", "config preview failed: ${t.javaClass.simpleName}")
        }
    }

    /** This widget's own size (first reported size), shrunk to fit the screen if needed, else the default. */
    private fun previewSize(): Pair<Int, Int> {
        val o = try { AppWidgetManager.getInstance(this).getAppWidgetOptions(widgetId) } catch (t: Throwable) { null }
        val (w, h) = WidgetHost.sizes(kind, o).firstOrNull() ?: WidgetHost.defaultSize(kind)
        val maxW = resources.configuration.screenWidthDp - 40 - 32   // column + preview padding
        return if (w <= maxW || maxW <= 0) w to h else maxW to h
    }

    private fun save() {
        WidgetPrefs.put(this, widgetId, opts)
        WidgetPrefs.putTextColor(this, widgetId, textChoice)
        try { WidgetHost.updateAll(this) } catch (t: Throwable) { }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
