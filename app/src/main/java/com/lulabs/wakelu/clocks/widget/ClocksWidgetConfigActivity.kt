package com.lulabs.wakelu.clocks.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.rt.CityCatalog
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.widget.InertPreview
import com.lulabs.wakelu.widget.WidgetConfigUi
import com.lulabs.wakelu.widget.WidgetConfigUi.dp
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPalette

/*
 * Lane W: settings of a Timer / Stopwatch / World clock widget (APPWIDGET_CONFIGURE; reconfigurable +
 * configuration_optional, so it opens only from the launcher's widget settings). Same screen as the 0.1 widget settings
 * (WidgetConfigActivity: live preview at this widget's own size on the wallpaper-class sample, Transparency, Colors,
 * see-through Text color, Cancel / Save; RESULT_CANCELED until Save), plus for the World clock a Cities card: follow
 * the World clock list (default) or choose up to 4 of its cities, in the order tapped.
 */
class ClocksWidgetConfigActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var kind = ClocksWidgetKind.TIMER
    private var opts = WidgetOptions()
    private var textChoice = 0
    private var cityMode = 0
    private val chosen = ArrayList<String>()
    private lateinit var previewHost: FrameLayout
    private lateinit var pct: TextView
    private lateinit var note: TextView
    private lateinit var textSection: View
    private lateinit var textCard: View
    private var citiesCard: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val cls = try { AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className } catch (t: Throwable) { null }
        kind = ClocksWidgetKinds.ofClass(cls) ?: run { finish(); return }
        if (savedInstanceState != null) {
            opts = WidgetOptions(savedInstanceState.getInt("t", 0), savedInstanceState.getInt("c", WidgetOptions().colorMode))
            textChoice = savedInstanceState.getInt("x", 0)
            cityMode = savedInstanceState.getInt("m", 0)
            savedInstanceState.getStringArrayList("k")?.let { chosen.addAll(it) }
        } else {
            opts = ClocksWidgetPrefs.opts(this, widgetId)
            textChoice = ClocksWidgetPrefs.textColor(this, widgetId)
            cityMode = ClocksWidgetPrefs.cityMode(this, widgetId)
            chosen.addAll(ClocksWidgetPrefs.cityKeys(this, widgetId))
        }
        setContentView(build())
        if (kind == ClocksWidgetKind.WORLD && !ClocksWidgetHost.indexReady) {
            ClocksWidgetHost.warm(this) { if (!isFinishing && !isDestroyed) { fillCities(); refresh() } }
        } else { fillCities(); refresh() }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("t", opts.transparency); out.putInt("c", opts.colorMode); out.putInt("x", textChoice)
        out.putInt("m", cityMode); out.putStringArrayList("k", ArrayList(chosen))
    }

    private fun build(): View {
        val p = dp(this, 20)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, 0, p, dp(context, 16)) }
        col.addView(WidgetConfigUi.text(this, R.string.w_cfg_title, 24f, R.color.db_text, bold = true).apply {
            setPadding(0, dp(context, 20), 0, dp(context, 4)); isAccessibilityHeading = true })
        col.addView(TextView(this).apply {
            text = getString(ClocksWidgetKinds.nameRes(kind)); textSize = 15f; setTextColor(getColor(R.color.db_text_2)) })
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_preview))
        val wallDark = WidgetPalette.wall(this) == WidgetPalette.Wall.DARK
        previewHost = InertPreview(this).apply {   // 1.1 F6: the preview can never start/stop a real timer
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
        if (kind == ClocksWidgetKind.WORLD) {
            col.addView(WidgetConfigUi.section(this, R.string.clocks_wg_cfg_cities))
            citiesCard = WidgetConfigUi.card(this).also { col.addView(it) }
        }
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_transparency))
        col.addView(transparencyCard())
        col.addView(WidgetConfigUi.section(this, R.string.w_cfg_color))
        col.addView(colorCard())
        textSection = WidgetConfigUi.section(this, R.string.w_cfg_text)
        col.addView(textSection)
        textCard = textCard()
        col.addView(textCard)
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
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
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

    private fun textCard(): View {
        val card = WidgetConfigUi.card(this)
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val ids = IntArray(3) { View.generateViewId() }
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

    /** World clock: Follow the list / Choose (CheckBox per list city, up to 4, numbered in tap order). */
    private fun fillCities() {
        val card = citiesCard ?: return
        card.removeAllViews()
        val idx = try { CityCatalog.index(this) } catch (t: Throwable) { null }
        val listKeys = try { Clocks.state(this).cities } catch (t: Throwable) { emptyList() }
        val lang = ClocksWidgetText.lang(this)
        val found = listKeys.distinct().mapNotNull { k -> idx?.resolve(k)?.let { Triple(k, it.name(lang), it.countryName(lang)) } }
        // fix1 R2-S10: two list cities with the same display name (聖地牙哥 x2) are told apart by their country
        val labels = ClocksWidgetText.cityLabels(this, found.map { it.second }, found.map { it.third })
        val cities = found.mapIndexed { i, f -> f.first to labels[i] }
        chosen.retainAll(cities.map { it.first }.toSet())
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val follow = View.generateViewId()
        val choose = View.generateViewId()
        group.addView(WidgetConfigUi.radio(this, follow, R.string.clocks_wg_cfg_follow, R.string.clocks_wg_cfg_follow_sub))
        group.addView(WidgetConfigUi.radio(this, choose, R.string.clocks_wg_cfg_choose, R.string.clocks_wg_cfg_choose_sub).apply {
            isEnabled = cities.isNotEmpty() })
        if (cities.isEmpty()) cityMode = 0
        group.check(if (cityMode == 1) choose else follow)
        card.addView(group)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(context, 24), 0, 0, 0) }
        card.addView(list)
        val limit = WidgetConfigUi.text(this, R.string.clocks_wg_cfg_limit, 13f, R.color.db_text_2).apply {
            setPadding(0, dp(context, 2), 0, dp(context, 6)) }
        card.addView(limit)
        if (cities.isEmpty()) card.addView(WidgetConfigUi.text(this, R.string.clocks_wg_cfg_none, 13f, R.color.db_text_2).apply {
            setPadding(0, dp(context, 2), 0, dp(context, 6)) })
        val boxes = ArrayList<Pair<CheckBox, TextView>>()
        fun sync() {
            val on = cityMode == 1
            list.visibility = if (on) View.VISIBLE else View.GONE
            limit.visibility = if (on) View.VISIBLE else View.GONE
            boxes.forEachIndexed { i, (cb, num) ->
                val k = cities[i].first
                val n = chosen.indexOf(k)
                cb.setOnCheckedChangeListener(null)
                cb.isChecked = n >= 0
                cb.isEnabled = n >= 0 || chosen.size < ClocksWidgetRules.MAX_CITIES
                num.text = if (n >= 0) getString(R.string.clocks_wg_cfg_order, n + 1) else ""
                cb.setOnCheckedChangeListener { _, c ->
                    if (c && k !in chosen && chosen.size < ClocksWidgetRules.MAX_CITIES) chosen.add(k)
                    if (!c) chosen.remove(k)
                    sync(); refresh()
                }
            }
        }
        for ((k, name) in cities) {
            val row = WidgetConfigUi.row(this)
            val cb = CheckBox(this).apply {
                text = name; textSize = 16f; setTextColor(getColor(R.color.db_text)); minHeight = dp(context, 48)
                buttonTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(getColor(R.color.db_accent), getColor(R.color.db_text_2)))
                tag = k
            }
            val num = TextView(this).apply {
                textSize = 15f; setTextColor(getColor(R.color.db_accent_text)); minWidth = dp(context, 32)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(cb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(num)
            list.addView(row)
            boxes.add(cb to num)
        }
        group.setOnCheckedChangeListener { _, checked ->
            cityMode = if (checked == choose) 1 else 0
            if (cityMode == 1 && chosen.isEmpty()) chosen.addAll(cities.take(ClocksWidgetRules.MAX_CITIES).map { it.first })
            sync(); refresh()
        }
        sync()
    }

    private fun buttons(): View {
        val r = WidgetConfigUi.row(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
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
        if (kind == ClocksWidgetKind.WORLD && !ClocksWidgetHost.indexReady) return   // warm() redraws
        val (w, h) = previewSize()
        try {
            // the preview shows the pending (unsaved) city choice
            val pick = if (kind == ClocksWidgetKind.WORLD) cityMode to chosen.toList() else null
            val rv = ClocksWidgetHost.renderOne(this, kind, w, h, opts, null, textChoice, widgetId, pick)
            val v = rv.apply(this, previewHost)
            previewHost.addView(v, FrameLayout.LayoutParams(dp(this, w), dp(this, h)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        } catch (t: Throwable) {
            android.util.Log.w(ClocksWidgetHost.TAG, "clocks config preview failed: ${t.javaClass.simpleName}")
        }
    }

    private fun previewSize(): Pair<Int, Int> {
        val o = try { AppWidgetManager.getInstance(this).getAppWidgetOptions(widgetId) } catch (t: Throwable) { null }
        val (w, h) = ClocksWidgetHost.sizes(kind, o).firstOrNull() ?: ClocksWidgetKinds.defaultSize(kind)
        val maxW = resources.configuration.screenWidthDp - 40 - 32
        return if (w <= maxW || maxW <= 0) w to h else maxW to h
    }

    private fun save() {
        ClocksWidgetPrefs.putOpts(this, widgetId, opts)
        ClocksWidgetPrefs.putTextColor(this, widgetId, textChoice)
        if (kind == ClocksWidgetKind.WORLD) ClocksWidgetPrefs.putCities(this, widgetId,
            if (cityMode == 1 && chosen.isNotEmpty()) 1 else 0, chosen)
        val app = applicationContext
        Thread { try { ClocksWidgetHost.updateAll(app) } catch (t: Throwable) { } }.start()
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
