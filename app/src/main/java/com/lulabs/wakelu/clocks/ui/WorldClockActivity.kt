package com.lulabs.wakelu.clocks.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.rt.CityCatalog
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.rt.ClocksResult
import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.ui.world.CityListView
import com.lulabs.wakelu.clocks.ui.world.CityPickerActivity
import com.lulabs.wakelu.clocks.ui.world.CityRowView
import com.lulabs.wakelu.clocks.ui.world.ConverterPanel
import com.lulabs.wakelu.clocks.ui.world.EmptyFit
import com.lulabs.wakelu.clocks.ui.world.HomeClockView
import com.lulabs.wakelu.clocks.ui.world.ListMath
import com.lulabs.wakelu.clocks.ui.world.Phrases
import com.lulabs.wakelu.clocks.ui.world.StripModel
import com.lulabs.wakelu.clocks.ui.world.UndoBar
import com.lulabs.wakelu.clocks.ui.world.WorldNav
import com.lulabs.wakelu.clocks.ui.world.WorldSheet
import com.lulabs.wakelu.clocks.ui.world.WorldStrings
import com.lulabs.wakelu.clocks.ui.world.WorldListState
import com.lulabs.wakelu.clocks.ui.world.WorldText
import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.Converter
import com.lulabs.wakelu.clocks.world.Steps
import com.lulabs.wakelu.clocks.world.Transition
import com.lulabs.wakelu.clocks.world.WorldMath
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks", lane U2: the World clock tab (SPEC §5, D-W1).
 *
 *  - Header (portrait): your own time, big, live (TextClock in the system zone), "Los Angeles · Mon, Nov 9" and the
 *    home zone's next clock change. Landscape / short windows (CollapsingScreen.expandable = false): the same as a
 *    card at the top of the list.
 *  - One card per city (Clocks.state(ctx).cities, in order): name, live local time, "Japan · Tomorrow · +17 h", and a
 *    DST note when a change is near ("Clocks go back 1 h on Sun, Nov 1 · then +16 h"). Country always shown (E2 note:
 *    聖地牙哥 = San Diego and Santiago). TalkBack reads one sentence per row and offers Remove / Move up / Move down.
 *  - Swipe a card sideways = remove, with Undo in a snackbar (polite live region, system-recommended timeout).
 *    Long-press or ⋮ > Edit = select mode: checkboxes, All, drag handles (drag to reorder), Remove in the bottom bar.
 *  - Converter strip pinned above the tab bar (inline under the home card in landscape): drag through ±24 h in
 *    15-minute steps; every time on the page follows; "Now" (or a double tap) goes back. For a future moment,
 *    "Set an alarm at this time" -> a confirm sheet (your time, every city's time, the fall-back overlap warning when
 *    it applies) -> Continue opens the 0.2 alarm editor prefilled as a one-off on that date + time (WorldNav).
 *  - Empty state: art, "Add city", and quick-add chips of popular cities (not your own zone).
 *  - Saved keys this phone can't resolve stay stored (in their slots) but get a quiet footer under the list,
 *    "2 cities can't be shown on this phone" + Remove (with Undo). A city index that fails to build shows its own
 *    "Couldn't load cities" state with Retry, never the empty state (R2-S11, fix wave 1; ListMath.state).
 * City list writes go through the Clocks facade only (setCities / addCity / removeCity / moveCity); its listener
 * refreshes the page. Nothing here needs a permission; city data is the phone's own ICU data (CityCatalog).
 */
class WorldClockActivity : ClocksTabActivity(), CityRowView.Callbacks {
    override val tab: Tabs.Tab = Tabs.Tab.WORLD

    private val main = Handler(Looper.getMainLooper())
    private var home: ZoneId = ZoneId.systemDefault()
    private var index: CityIndex? = null
    private var homeEntry: CityEntry? = null
    private var loadingIndex = false
    private var indexFailed = false
    private var keys: List<String> = emptyList()
    private var shown: List<String> = emptyList()
    private var hidden: List<String> = emptyList()
    private val rows = HashMap<String, CityRowView>()
    private val cache = HashMap<String, RowInfo>()
    private var editMode = false
    private val selected = LinkedHashSet<String>()
    private var steps: Steps? = null
    private var k = 0
    private var inline: Boolean? = null
    private var resumed = false

    private lateinit var p: Phrases
    private lateinit var lang: String
    private lateinit var pat12: CharSequence
    private lateinit var pat24: CharSequence
    private lateinit var dateFmt: (LocalDate) -> String
    private lateinit var timeFmt: (LocalDateTime) -> String

    // views
    private lateinit var headerHome: HomeClockView
    private lateinit var inlineHome: HomeClockView
    private lateinit var inlineHomeCard: LinearLayout
    private lateinit var panel: ConverterPanel
    private lateinit var convCard: LinearLayout
    private lateinit var dockHolder: FrameLayout
    private lateinit var undo: UndoBar
    private lateinit var loadingRow: LinearLayout
    private lateinit var emptyView: LinearLayout
    private lateinit var chipsBox: LinearLayout
    // 1.0 FXA (P2-S2): the empty state's globe + "+ Add city", fitted above the tab bar once per show (EmptyFit)
    private lateinit var emptyArt: ImageView
    private lateinit var emptyCta: TextView
    private lateinit var emptyTitle: TextView
    private var emptyFitArmed = false
    private val emptyFitDraw = ViewTreeObserver.OnPreDrawListener { emptyFitPreDraw() }
    private lateinit var chipsHeader: TextView
    private lateinit var list: CityListView
    private lateinit var hint: TextView
    private lateinit var hiddenFooter: LinearLayout
    private lateinit var hiddenText: TextView
    private lateinit var failedView: LinearLayout
    private lateinit var addBtn: ImageView
    private lateinit var moreBtn: ImageView
    private lateinit var allBox: LinearLayout
    private lateinit var allCheck: OneUiCheck
    private lateinit var editBar: LinearLayout
    private lateinit var sheet: WorldSheet

    /** Per-city texts that only change with the minute (the DST note is the costly part). */
    private class RowInfo(val entry: CityEntry, val zone: ZoneId, val name: String, val country: String, val note: String?)

    private val stateListener: () -> Unit = { main.post { if (!isDestroyed) reload() } }

    private val timeRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_TIMEZONE_CHANGED) {
                home = ZoneId.systemDefault()
                homeEntry = null
                loadHome()
            }
            refreshNow()
        }
    }

    // ------------------------------------------------------------------ build

    override fun buildContent(screen: CollapsingScreen) {
        readLocale()
        val ctx = this

        // header (portrait): big home clock instead of the big title (the title comes back in select mode)
        screen.bigTitle.visibility = View.GONE
        headerHome = HomeClockView(ctx, 56f, centred = true)
        screen.headerText.addView(headerHome, 0, lp(MATCH, WRAP))

        // toolbar: + and ⋮
        addBtn = Ui.iconButton(ctx, R.drawable.ic_ui_add, getString(R.string.clocks_w_add_city)) { openPicker(it) }
        moreBtn = Ui.iconButton(ctx, R.drawable.ic_ui_more, getString(R.string.clocks_w_more)) { showMenu(it) }
        screen.actions.addView(addBtn, lp(dp(ctx, 48), dp(ctx, 48)))
        screen.actions.addView(moreBtn, lp(dp(ctx, 48), dp(ctx, 48)))

        // select mode: "All" in the nav slot, Remove in the bottom bar
        allCheck = OneUiCheck(ctx)
        allCheck.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        allCheck.isClickable = false
        allBox = Ui.hbox(ctx).apply {
            setPadding(dp(ctx, 8), 0, dp(ctx, 4), 0)
            minimumHeight = dp(ctx, 48)
            background = Ui.ripple(ctx, null, 24f)
            isClickable = true; isFocusable = true
            visibility = View.GONE
            addView(allCheck, lp(dp(ctx, 48), dp(ctx, 48)))
            addView(Ui.text(ctx, getString(R.string.clocks_w_all), 15f, R.color.db_text, 500).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, lp(WRAP, WRAP))
            contentDescription = getString(R.string.clocks_w_all)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.CheckBox::class.java.name
                    info.isCheckable = true; info.isChecked = allCheck.isChecked
                }
            }
            setOnClickListener { toggleAll() }
        }
        screen.navSlot.addView(allBox, lp(WRAP, MATCH))
        editBar = Ui.bottomBar(ctx)
        screen.bottom.addView(editBar, Ui.flp(MATCH, WRAP))

        // landscape: home card + converter card at the top of the list
        inlineHomeCard = Ui.card(ctx, 0).apply { setPadding(dp(ctx, 20), dp(ctx, 16), dp(ctx, 20), dp(ctx, 16)) }
        inlineHome = HomeClockView(ctx, 44f, centred = false)
        inlineHomeCard.addView(inlineHome, lp(MATCH, WRAP))
        screen.content.addView(inlineHomeCard, Ui.cardLp(ctx, 4))
        convCard = Ui.card(ctx, 0).apply { setPadding(0, dp(ctx, 6), 0, dp(ctx, 6)) }
        screen.content.addView(convCard, Ui.cardLp(ctx, 12))

        // loading row (the first catalogue build takes tens of ms; E2: off the main thread)
        loadingRow = Ui.hbox(ctx).apply {
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 16), dp(ctx, 24), dp(ctx, 16), dp(ctx, 24))
            addView(ProgressBar(ctx).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(Ui.color(ctx, R.color.db_accent))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, lp(dp(ctx, 24), dp(ctx, 24)))
            addView(Ui.text(ctx, getString(R.string.clocks_w_loading), 15f, R.color.db_text_2, 400).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }, lp(WRAP, WRAP).margins(ctx, 12, 0, 0, 0))
        }
        screen.content.addView(loadingRow, lp(MATCH, WRAP))

        // the city index failed to build: its own state + Retry (not "No cities yet" over a saved list)
        failedView = buildFailed()
        screen.content.addView(failedView, lp(MATCH, WRAP))

        emptyView = buildEmpty()
        screen.content.addView(emptyView, lp(MATCH, WRAP))

        list = CityListView(ctx, screen.scroll)
        list.onMoved = { key, to -> if (moveShown(key, to)) Haptics.confirm(list); reload() }
        screen.content.addView(list, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))

        hint = Ui.text(ctx, getString(R.string.clocks_w_swipe_hint), 13f, R.color.db_text_2, 400).apply {
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 16), dp(ctx, 16), dp(ctx, 16), dp(ctx, 8))
        }
        screen.content.addView(hint, lp(MATCH, WRAP))

        // saved cities this phone can't show: quiet footer, message + a 48 dp Remove (R2-S11)
        hiddenText = Ui.text(ctx, null, 13f, R.color.db_text_2, 400)
        hiddenFooter = Ui.hbox(ctx).apply {
            setPadding(dp(ctx, 20), dp(ctx, 4), dp(ctx, 8), dp(ctx, 8))
            addView(hiddenText, lp(0, WRAP, 1f))
            addView(Ui.textButton(ctx, getString(R.string.clocks_w_remove)) { v -> Haptics.confirm(v); removeHidden() }.apply {
                textSize = 14f
                contentDescription = getString(R.string.clocks_w_hidden_remove_a11y)
            }, lp(WRAP, WRAP).margins(ctx, 8, 0, 0, 0))
            visibility = View.GONE
        }
        screen.content.addView(hiddenFooter, lp(MATCH, WRAP))

        // dock: undo snackbar + the converter (portrait)
        undo = UndoBar(ctx)
        undo.onVisibility = { updateVisibility() }
        dock.addView(undo, lp(MATCH, WRAP).margins(ctx, 12, 6, 12, 6))
        panel = ConverterPanel(ctx)
        panel.onNow = { Haptics.confirm(panel); panel.strip.animateTo(0, true) }
        panel.onAlarm = { openAlarmSheet() }
        panel.strip.hourFmt = WorldStrings.hourFmt(ctx)
        panel.strip.dateFmt = dateFmt
        panel.strip.onChange = { nk, _ -> k = nk; refreshScrub() }
        dockHolder = FrameLayout(ctx)
        dock.addView(dockHolder, lp(MATCH, WRAP))
        placePanel(inline = false)

        sheet = WorldSheet(this, screen.root, listOf(screen.scroll, screen.bar, screen.tabs, screen.bottom))
        sheet.onDismiss = { updateBack() }

        screen.onCollapse = { applyMode() }
        updateVisibility()
    }

    private fun readLocale() {
        p = WorldStrings.phrases(this)
        lang = WorldStrings.lang(this)
        pat12 = WorldStrings.clockPattern(this, false)
        pat24 = WorldStrings.clockPattern(this, true)
        dateFmt = WorldStrings.dateFmt(this)
        timeFmt = WorldStrings.timeFmt(this)
    }

    private fun buildEmpty(): LinearLayout {
        val ctx = this
        val box = Ui.vbox(ctx)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(ctx, 16), dp(ctx, 24), dp(ctx, 16), dp(ctx, 8))
        emptyArt = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_clocks_u2_globe)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        box.addView(emptyArt, lp(dp(ctx, 120), dp(ctx, 120)))
        emptyTitle = Ui.text(ctx, getString(R.string.clocks_w_empty_title), 20f, R.color.db_text, 600).apply {
            gravity = Gravity.CENTER; isAccessibilityHeading = true
        }
        box.addView(emptyTitle, lp(MATCH, WRAP).margins(ctx, 0, 16, 0, 0))
        box.addView(Ui.text(ctx, getString(R.string.clocks_w_empty_body), 15f, R.color.db_text_2, 400).apply {
            gravity = Gravity.CENTER
        }, lp(MATCH, WRAP).margins(ctx, 8, 8, 8, 0))
        emptyCta = Ui.primaryButton(ctx, getString(R.string.clocks_w_add_city)) { openPicker(it) }.apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(ctx, R.drawable.ic_ui_add, R.color.db_on_accent), null, null, null)
            compoundDrawablePadding = dp(ctx, 8)
            maxLines = 2
        }
        box.addView(emptyCta, lp(WRAP, WRAP).margins(ctx, 0, 20, 0, 0))
        chipsHeader = Ui.sectionHeader(ctx, getString(R.string.clocks_w_quick_add))
        box.addView(chipsHeader, lp(MATCH, WRAP).margins(ctx, 0, 28, 0, 0))
        chipsBox = Ui.vbox(ctx)
        box.addView(chipsBox, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
        return box
    }

    private fun buildFailed(): LinearLayout {
        val ctx = this
        val box = Ui.vbox(ctx)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(ctx, 16), dp(ctx, 32), dp(ctx, 16), dp(ctx, 8))
        box.addView(ImageView(ctx).apply {
            setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_status_warn, R.color.db_text_2))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(ctx, 32), dp(ctx, 32)))
        box.addView(Ui.text(ctx, getString(R.string.clocks_w_load_failed), 16f, R.color.db_text, 500).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, lp(MATCH, WRAP).margins(ctx, 8, 12, 8, 0))
        val retry = Ui.tonalButton(ctx, getString(R.string.clocks_w_retry)) { v -> Haptics.confirm(v); retryIndex() }
        // own, lighter ripple (db_accent @ 0x14), as the converter's alarm button: the kit's 0x22 is 4.29:1 pressed (light)
        retry.background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(Ui.alpha(Ui.color(ctx, R.color.db_accent), 0x14)),
            Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 24f), Ui.round(ctx, 0xFFFFFFFF.toInt(), 24f))
        retry.maxLines = 2
        retry.contentDescription = getString(R.string.clocks_w_retry_a11y)   // UX-N6 (as CityPickerActivity)
        box.addView(retry, lp(WRAP, WRAP).margins(ctx, 0, 16, 0, 0))
        box.visibility = View.GONE
        return box
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onResume() {
        super.onResume()
        resumed = true
        val newHome = ZoneId.systemDefault()
        if (newHome != home) { home = newHome; homeEntry = null }
        readLocale()
        panel.strip.hourFmt = WorldStrings.hourFmt(this)   // 12/24 h may have changed while away
        panel.strip.dateFmt = dateFmt
        try { Clocks.addListener(stateListener) } catch (t: Throwable) { }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeRx, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(timeRx, f)
        reload()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        main.removeCallbacks(retryRefresh)
        try { Clocks.removeListener(stateListener) } catch (t: Throwable) { }
        try { unregisterReceiver(timeRx) } catch (t: Throwable) { }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // orientation: CollapsingScreen relayouts, then onCollapse -> applyMode() moves the converter
        main.post { if (!isDestroyed) applyMode() }
        armEmptyFit()                                   // P2-S2: a new size / font re-fits the empty state
    }

    override fun onReselect() {
        if (editMode) return
        super.onReselect()
        if (k != 0) panel.strip.animateTo(0, true)
    }

    override fun onTabBack() {
        when {
            sheet.isShowing -> sheet.dismiss()
            editMode -> exitEdit()
        }
        updateBack()
    }

    private fun updateBack() { back.enabled = editMode || sheet.isShowing }

    // ------------------------------------------------------------------ data

    private fun reload() {
        val st = try { Clocks.state(this).cities } catch (t: Throwable) { null }
        if (st != null) keys = st
        render()
    }

    private fun loadIndex() {
        if (index != null || loadingIndex) return
        loadingIndex = true
        val app = applicationContext
        val zone = home
        Thread({
            // a throw is not cached by CityCatalog, so Retry really rebuilds
            val idx: CityIndex? = try { CityCatalog.index(app) } catch (t: Throwable) { null }
            val he = if (idx == null) null else try { idx.homeEntry(CityCatalog.canonicalId(zone.id)) } catch (t: Throwable) { null }
            main.post {
                if (isDestroyed) return@post
                loadingIndex = false
                if (idx == null) { indexFailed = true; render(); return@post }
                indexFailed = false
                index = idx
                if (zone == home) homeEntry = he
                render()
            }
        }, "clocks-u2-index").start()
    }

    /** Retry after a failed index build (R2-S11). */
    private fun retryIndex() {
        if (index != null || loadingIndex) return
        indexFailed = false
        updateVisibility()          // back to the loading row while it rebuilds
        loadIndex()
    }

    private fun loadHome() {
        val idx = index ?: return
        val zone = home
        Thread({
            val he = try { idx.homeEntry(CityCatalog.canonicalId(zone.id)) } catch (t: Throwable) { null }
            main.post { if (!isDestroyed && zone == home) { homeEntry = he; refreshNow() } }
        }, "clocks-u2-home").start()
    }

    private fun render() {
        val idx = index
        if (idx == null) { if (!indexFailed) loadIndex(); updateVisibility(); refreshHeader(System.currentTimeMillis()); return }
        // unknown keys stay stored in their slots but are not shown; the footer counts them (R2-S11)
        val (vis, hid) = ListMath.split(keys) { k -> try { idx.resolve(k) != null } catch (t: Throwable) { false } }
        val out = ArrayList<String>(vis.size)
        for (key in vis) {
            val e = try { idx.resolve(key) } catch (t: Throwable) { null } ?: continue
            if (!cache.containsKey(key) || cache[key]?.entry != e) cache[key] = RowInfo(e, WorldStrings.zoneOf(e), e.name(lang), e.countryName(lang), null)
            out += key
        }
        shown = out
        hidden = hid + vis.filter { it !in out }
        val ht = WorldText.hiddenFooter(p, hidden.size)
        if (ht != null && hiddenText.text?.toString() != ht) hiddenText.text = ht
        selected.retainAll(out.toSet())
        val views = out.map { key -> rows.getOrPut(key) { CityRowView(this, this).also { it.key = key } } }
        for (v in views) { v.resetSwipe(); v.setEditMode(editMode, v.key in selected) }
        list.setRows(views, 12)
        if (editMode && out.isEmpty()) exitEdit()
        refreshNow()
    }

    /** Per-minute refresh: notes, the converter grid (keeping the picked moment), header, rows. */
    private fun refreshNow() {
        val now = System.currentTimeMillis()
        val homeNext = try { WorldMath.nextTransition(home, now) } catch (t: Throwable) { null }
        for (key in shown) {
            val c = cache[key] ?: continue
            val note = try { WorldText.cityNote(p, WorldMath.homeChangesToo(c.zone, home, now), homeNext, dateFmt) } catch (t: Throwable) { null }
            cache[key] = RowInfo(c.entry, c.zone, c.entry.name(lang), c.entry.countryName(lang), note)
        }
        val old = steps
        if (old != null && panel.strip.isTouching) {
            // mid-drag: keep the strip's grid; try again in a moment
            main.removeCallbacks(retryRefresh); main.postDelayed(retryRefresh, 1500)
        } else {
            val picked = if (old != null && k != 0) old.instantAt(k) else null
            val s = Converter.steps(now, home)
            steps = s
            k = if (picked != null) s.clamp(s.nearestStep(picked)) else 0
            panel.strip.setModel(StripModel(s), k)
        }
        homeNoteCache = WorldText.homeNote(p, homeNext, dateFmt)
        refreshScrub()
        if (listState() == WorldListState.EMPTY) fillChips()
        updateVisibility()
    }

    private var homeNoteCache: String? = null
    private val retryRefresh = Runnable { if (!isDestroyed && resumed) refreshNow() }
    private var chipsSig = ""

    /** Everything that follows the converter position (cheap: no transition scans). */
    private fun refreshScrub() {
        val s = steps ?: return
        val now = s.nowEpochMs
        val live = k == 0
        val at = if (live) now else s.instantAt(k)
        refreshHeader(at, live)
        val is24 = WorldStrings.is24(this)
        for (key in shown) {
            val c = cache[key] ?: continue
            val v = rows[key] ?: continue
            val off = WorldMath.offsetVsHomeMin(c.zone, home, at)
            val dd = WorldMath.dayDelta(c.zone, home, at)
            val timeText = timeFmt(WorldMath.localDateTime(c.zone, at))
            val info = WorldText.rowInfo(p, c.country, dd, off)
            val spoken = WorldText.spokenRow(p, c.name, c.country, timeText, dd, off, c.note)
            val fixed = if (live) null else WorldStrings.formatClock(if (is24) pat24 else pat12, at, c.zone)
            v.bind(c.name, c.entry.zoneId, pat12, pat24, live, fixed, info, c.note, spoken)
        }
        panel.show(WorldText.converterLabel(p, s, k, WorldStrings.dateTimeFmt(this)), !live, k > 0)
    }

    private fun refreshHeader(at: Long, live: Boolean = true) {
        val name = homeEntry?.name(lang) ?: CityEntry.zoneCityPart(home.id)
        val ldt = WorldMath.localDateTime(home, at)
        val dateText = dateFmt(ldt.toLocalDate())
        val place = "$name · $dateText"
        val spoken = p.f("sp_home", name, timeFmt(ldt), dateText)
        val fixed = if (live) null else WorldStrings.formatClock(if (WorldStrings.is24(this)) pat24 else pat12, at, home)
        for (h in listOf(headerHome, inlineHome)) {
            h.setPatterns(pat12, pat24)
            h.setStatic(fixed)
            h.place.text = place
            h.setNote(homeNoteCache)
            h.contentDescription = if (homeNoteCache.isNullOrEmpty()) spoken else p.f("sp_note", spoken, homeNoteCache!!)
        }
    }

    private fun fillChips() {
        val idx = index ?: return
        val homeIds = setOf(home.id, CityCatalog.canonicalId(home.id))
        val picks = idx.popular(lang, 24).map { it.entry }
            .filter { it.zoneId !in homeIds && it.key != homeEntry?.key && it.key !in keys }
            .take(6)
        val sig = picks.joinToString("\n") { it.key } + "|" + lang
        if (sig == chipsSig) return
        chipsSig = sig
        chipsBox.removeAllViews()
        chipsHeader.visibility = if (picks.isEmpty()) View.GONE else View.VISIBLE
        // two chips per line (names can be long in either language; font scale 2.0 wraps inside a chip)
        var line: LinearLayout? = null
        for ((i, e) in picks.withIndex()) {
            if (i % 2 == 0) { line = Ui.hbox(this); chipsBox.addView(line, lp(MATCH, WRAP)) }
            val label = e.name(lang)
            val country = e.countryName(lang)
            val chip = Ui.chip(this, label, false) { v -> Haptics.confirm(v); addCity(e) }
            chip.maxLines = 2; chip.ellipsize = TextUtils.TruncateAt.END
            chip.contentDescription = if (country.isEmpty() || country == label) label else p.f("sp_place", label, country)
            Ui.a11yActions(chip, click = getString(R.string.clocks_w_add_city))
            line?.addView(chip, lp(0, WRAP, 1f).margins(this, if (i % 2 == 0) 0 else 8, 0, 0, 0))
        }
        if (picks.size % 2 == 1) line?.addView(View(this), lp(0, 1, 1f).margins(this, 8, 0, 0, 0))
        armEmptyFit()                                   // P2-S2: the chips are the fit's target
    }

    // ------------------------------------------------------------------ 1.0 FXA (P2-S2): empty state above the tab bar

    private fun armEmptyFit() {
        if (emptyFitArmed || !::emptyView.isInitialized || emptyView.visibility != View.VISIBLE) return
        emptyFitArmed = true
        screen.root.viewTreeObserver.addOnPreDrawListener(emptyFitDraw)
    }

    private fun disarmEmptyFit() {
        if (!emptyFitArmed) return
        emptyFitArmed = false
        screen.root.viewTreeObserver.removeOnPreDrawListener(emptyFitDraw)
    }

    /** Once per arm, after layout: globe 120 / 72 / none, else collapse the header, so the first quick-add chip row
     *  (else "+ Add city") clears the tab bar by 8 dp (EmptyFit.plan). */
    private fun emptyFitPreDraw(): Boolean {
        if (emptyView.visibility != View.VISIBLE) { disarmEmptyFit(); return true }
        val s = screen
        val col = s.scroll.getChildAt(0) ?: return true
        if (s.root.height <= 0 || s.root.isLayoutRequested || emptyView.height <= 0 || emptyCta.height <= 0) return true
        var boxTop = 0
        var cur: View? = emptyView
        while (cur != null && cur !== col) { boxTop += cur.top; cur = cur.parent as? View }
        if (cur !== col) return true
        val row = if (chipsHeader.visibility == View.VISIBLE && chipsBox.childCount > 0) chipsBox.getChildAt(0) else null
        val targetBottom = if (row != null) chipsBox.top + row.bottom else emptyCta.bottom      // emptyView coordinates
        val artNow = if (emptyArt.visibility == View.GONE) 0 else emptyArt.height
        val bars = if (s.tabs.visibility == View.VISIBLE && s.tabs.height > 0) s.tabs.height else s.scroll.paddingBottom - dp(this, 24)
        val roomOpen = s.root.height - bars - dp(this, 8) - boxTop
        val range = if (s.expandable) s.collapseRange() else 0
        // the state as laid out now may already be tight: measure back to normal spacing first
        val tightNow = if (emptyTight) dp(this, EmptyFit.TIGHT_SAVES_DP) else 0
        val plan = EmptyFit.plan(roomOpen, range, targetBottom - artNow + tightNow, dp(this, EmptyFit.TIGHT_SAVES_DP)) { a ->
            if (a > 0) dp(this, a) else 0
        }
        disarmEmptyFit()
        val changed0 = plan.tight != emptyTight
        if (changed0) setEmptyTight(plan.tight)
        val lpA = emptyArt.layoutParams
        val wantH = if (plan.artDp > 0) dp(this, plan.artDp) else 0
        val changed = (plan.artDp == 0) != (emptyArt.visibility == View.GONE) || (plan.artDp > 0 && lpA.height != wantH)
        if (plan.artDp > 0) { lpA.width = wantH; lpA.height = wantH; emptyArt.layoutParams = lpA; emptyArt.visibility = View.VISIBLE }
        else emptyArt.visibility = View.GONE
        if (plan.collapse && s.scroll.scrollY == 0) s.scroll.post { if (!isDestroyed && emptyView.visibility == View.VISIBLE) s.scroll.scrollTo(0, s.collapseRange()) }
        return !(changed || changed0)                    // a new globe size / spacing: skip this frame, draw the new one
    }

    private var emptyTight = false

    /** P2-S2 tight spacing (EmptyFit.TIGHT_SAVES_DP): box top 24 -> 8, title top 16 -> 0, button top 20 -> 12, chips header 28 -> 12. */
    private fun setEmptyTight(tight: Boolean) {
        emptyTight = tight
        emptyView.setPadding(dp(this, 16), dp(this, if (tight) 8 else 24), dp(this, 16), dp(this, 8))
        fun top(v: View, d: Int) { (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.topMargin = dp(this, d); v.layoutParams = it } }
        top(emptyTitle, if (tight) 0 else 16)
        top(emptyCta, if (tight) 12 else 20)
        top(chipsHeader, if (tight) 12 else 28)
    }

    // ------------------------------------------------------------------ layout modes

    private fun applyMode() {
        val inl = !screen.expandable
        if (inl == inline) return
        placePanel(inl)
    }

    private fun placePanel(inline: Boolean) {
        this.inline = inline
        (panel.parent as? ViewGroup)?.removeView(panel)
        if (inline) convCard.addView(panel, lp(MATCH, WRAP)) else dockHolder.addView(panel, Ui.flp(MATCH, WRAP))
        updateVisibility()
    }

    private fun updateVisibility() {
        if (!::list.isInitialized) return
        val state = listState()
        val has = shown.isNotEmpty()
        val inl = inline == true
        loadingRow.visibility = if (state == WorldListState.LOADING) View.VISIBLE else View.GONE
        failedView.visibility = if (state == WorldListState.FAILED) View.VISIBLE else View.GONE
        val emptyWas = emptyView.visibility
        emptyView.visibility = if (state == WorldListState.EMPTY && !editMode) View.VISIBLE else View.GONE
        if (emptyView.visibility == View.VISIBLE && emptyWas != View.VISIBLE) armEmptyFit()
        hiddenFooter.visibility = if (ListMath.showHiddenFooter(state, hidden.size, editMode)) View.VISIBLE else View.GONE
        list.visibility = if (has) View.VISIBLE else View.GONE
        hint.visibility = if (has && !editMode) View.VISIBLE else View.GONE
        headerHome.visibility = if (editMode) View.GONE else View.VISIBLE
        screen.bigTitle.visibility = if (editMode) View.VISIBLE else View.GONE
        inlineHomeCard.visibility = if (inl && !editMode) View.VISIBLE else View.GONE
        convCard.visibility = if (inl && has && !editMode) View.VISIBLE else View.GONE
        val dockConv = !inl && has && !editMode
        dockHolder.visibility = if (dockConv) View.VISIBLE else View.GONE
        showDock(dockConv || undo.showing)
        addBtn.visibility = if (editMode) View.GONE else View.VISIBLE
        moreBtn.visibility = if (editMode) View.GONE else View.VISIBLE
        allBox.visibility = if (editMode) View.VISIBLE else View.GONE
    }

    private fun listState(): WorldListState =
        ListMath.state(index != null, indexFailed && index == null, shown.size, hidden.size)

    // ------------------------------------------------------------------ actions

    /** A facade write; false (and a toast) when refused or the runtime is missing. */
    private fun facade(name: String? = null, f: () -> ClocksResult): Boolean {
        val r = try { f() } catch (t: Throwable) { null }
        if (r != null && r.ok) return true
        val msg = when (r?.refusal) {
            Refusal.TOO_MANY -> getString(R.string.clocks_w_too_many, CityKeys.MAX)
            Refusal.DUPLICATE -> getString(R.string.clocks_w_dup, name ?: "")
            else -> getString(R.string.clocks_w_failed)
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun openPicker(v: View) {
        if (keys.size >= CityKeys.MAX) {
            Haptics.reject(v)
            Toast.makeText(this, getString(R.string.clocks_w_too_many, CityKeys.MAX), Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, CityPickerActivity::class.java))
    }

    private fun addCity(e: CityEntry) {
        if (facade(e.name(lang)) { Clocks.addCity(this, e.key) }) {
            Toast.makeText(this, getString(R.string.clocks_w_added_toast, e.name(lang)), Toast.LENGTH_SHORT).show()
        }
        reload()
    }

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor, Gravity.END)
        if (shown.isNotEmpty()) pm.menu.add(Menu.NONE, 1, 1, R.string.clocks_w_edit)
        pm.menu.add(Menu.NONE, 2, 2, R.string.main_menu_settings)
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> enterEdit(null)
                2 -> startActivity(Nav.settings(this))
            }
            true
        }
        pm.show()
    }

    private fun removeWithUndo(removeKeys: Collection<String>) {
        val before = keys
        val removal = ListMath.removal(before, removeKeys)
        if (removal.isEmpty()) return
        val ok = if (removal.size == 1) facade { Clocks.removeCity(this, removal[0].first) }
            else facade { Clocks.setCities(this, before.filter { it !in removeKeys }) }
        if (!ok) { reload(); return }
        val oneName = if (removal.size == 1) cache[removal[0].first]?.name?.takeIf { removal[0].first in shown } else null
        val text = when {
            oneName != null -> getString(R.string.clocks_w_removed_one, oneName)
            removal.size == 1 -> getString(R.string.clocks_w_removed_hidden_one, 1)   // a hidden key has no name to show
            else -> getString(R.string.clocks_w_removed_n, removal.size)
        }
        reload()
        undo.show(text) {
            val cur = try { Clocks.state(this).cities } catch (t: Throwable) { keys }
            facade { Clocks.setCities(this, ListMath.reinsert(cur, removal, CityKeys.MAX)) }
            reload()
        }
        updateVisibility()
    }

    /** The footer's Remove: drops only the keys this phone can't show, with the usual Undo (R2-S11). */
    private fun removeHidden() {
        val drop = hidden.toList()
        if (drop.isEmpty()) return
        removeWithUndo(drop)
    }

    // select mode

    private fun enterEdit(first: String?) {
        if (shown.isEmpty()) return
        if (sheet.isShowing) sheet.dismiss(false)
        if (k != 0) { k = 0; refreshNow() }
        undo.hide()
        editMode = true
        selected.clear()
        if (first != null) selected += first
        for (key in shown) rows[key]?.setEditMode(true, key in selected)
        screen.setBottomVisible(true)
        updateEditUi()
        updateVisibility()
        updateBack()
    }

    private fun exitEdit() {
        editMode = false
        selected.clear()
        for (key in shown) rows[key]?.setEditMode(false, false)
        screen.setBottomVisible(false)
        screen.setTitle(getString(Tabs.labelRes(tab)))
        updateVisibility()
        updateBack()
    }

    private fun updateEditUi() {
        val n = selected.size
        screen.setTitle(if (n == 0) getString(R.string.clocks_w_select_title) else getString(R.string.clocks_w_selected_n, n))
        allCheck.isChecked = n > 0 && n == shown.size
        Ui.setBottomBarActions(editBar, listOf(
            Ui.BarAction(R.drawable.ic_ui_delete, getString(R.string.clocks_w_remove), n > 0) {
                val drop = selected.toList()
                Haptics.confirm(it)
                exitEdit()
                removeWithUndo(drop)
            },
        ))
    }

    private fun toggleAll() {
        val all = selected.size != shown.size
        selected.clear()
        if (all) selected.addAll(shown)
        Haptics.tick(allBox)
        for (key in shown) rows[key]?.setChecked(key in selected)
        updateEditUi()
    }

    // ------------------------------------------------------------------ CityRowView.Callbacks

    override fun onRowClick(row: CityRowView) {}

    override fun onRowLongClick(row: CityRowView) { if (!editMode) enterEdit(row.key) }

    override fun onRowSelect(row: CityRowView, on: Boolean) {
        if (on) selected += row.key else selected -= row.key
        updateEditUi()
    }

    override fun onSwipeRemove(row: CityRowView) { removeWithUndo(listOf(row.key)) }

    override fun onHandleTouch(row: CityRowView, ev: MotionEvent): Boolean = list.handleTouch(row, ev)

    override fun onA11yMove(row: CityRowView, dir: Int) {
        val from = shown.indexOf(row.key)
        val to = from + dir
        if (from < 0 || to < 0 || to >= shown.size) return
        if (moveShown(row.key, to)) {
            reload()
            row.announceForAccessibility(getString(R.string.clocks_w_moved_to, row.cityName, to + 1))
        }
    }

    /**
     * Move [key] to position [toShown] of the SHOWN rows. Normally shown == keys and this is Clocks.moveCity; if some
     * stored keys can't be resolved on this phone (hidden rows), they keep their slots and the whole order is written
     * with setCities.
     */
    private fun moveShown(key: String, toShown: Int): Boolean {
        val from = shown.indexOf(key)
        if (from < 0 || toShown == from) return false
        if (shown.size == keys.size) return facade { Clocks.moveCity(this, key, toShown) }
        val hidden = keys.withIndex().filter { it.value !in shown }.map { it.value to it.index }
        val order = ListMath.reinsert(ListMath.move(shown, from, toShown), hidden, CityKeys.MAX)
        return facade { Clocks.setCities(this, order) }
    }

    override fun onA11yRemove(row: CityRowView) { removeWithUndo(listOf(row.key)) }

    override fun onA11yEdit(row: CityRowView) { enterEdit(row.key) }

    // ------------------------------------------------------------------ "Set an alarm at this time"

    private fun openAlarmSheet() {
        val s = steps ?: return
        if (k <= 0) return
        val at = s.instantAt(k)
        if (at <= System.currentTimeMillis()) { panel.strip.animateTo(0, true); return }
        val a = Converter.alarmFor(at, home)
        val ldt = LocalDateTime.of(a.date, LocalTime.of(a.hour, a.minute))
        val homeTime = timeFmt(ldt)
        val ctx = this
        val box = Ui.vbox(ctx)
        box.addView(Ui.text(ctx, p.f("alarm_your_time", dateFmt(a.date), homeTime), 17f, R.color.db_text, 500), lp(MATCH, WRAP))
        val warn = WorldText.overlapWarning(p, home, ldt, a.laterOfOverlap, homeTime)
        if (warn != null) {
            val w = Ui.hbox(ctx).apply {
                gravity = Gravity.TOP
                background = Ui.round(ctx, Ui.color(ctx, R.color.db_warn_bg), 16f)
                setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
                addView(ImageView(ctx).apply {
                    setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_status_warn, R.color.db_warn))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, lp(dp(ctx, 20), dp(ctx, 20)).margins(ctx, 0, 1, 10, 0))
                addView(Ui.text(ctx, warn, 14f, R.color.db_warn, 500), lp(0, WRAP, 1f))
            }
            box.addView(w, lp(MATCH, WRAP).margins(ctx, 0, 12, 0, 0))
        }
        for (key in shown) {
            val c = cache[key] ?: continue
            val dd = WorldMath.dayDelta(c.zone, home, at)
            val t = timeFmt(WorldMath.localDateTime(c.zone, at))
            val line = Ui.hbox(ctx).apply { minimumHeight = dp(ctx, 36) }
            line.addView(Ui.text(ctx, c.name, 15f, R.color.db_text, 400).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                lp(0, WRAP, 1f))
            line.addView(Ui.text(ctx, listOf(t, WorldText.dayWord(p, dd)).joinToString(" · "), 15f, R.color.db_text_2, 400).apply {
                gravity = Gravity.END; maxLines = 2
            }, lp(WRAP, WRAP).margins(ctx, 12, 0, 0, 0))
            line.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            line.contentDescription = WorldText.spokenRow(p, c.name, c.country, t, dd, WorldMath.offsetVsHomeMin(c.zone, home, at), null)
            box.addView(line, lp(MATCH, WRAP).margins(ctx, 0, if (key == shown.first()) 12 else 0, 0, 0))
        }
        box.addView(Ui.text(ctx, getString(R.string.clocks_w_alarm_hint), 13f, R.color.db_text_2, 400), lp(MATCH, WRAP).margins(ctx, 0, 12, 0, 0))
        val first = shown.firstOrNull()?.let { cache[it] }
        val label = if (first == null) "" else WorldText.alarmLabel(p, first.name, timeFmt(WorldMath.localDateTime(first.zone, at)))
        sheet.show(getString(R.string.clocks_w_alarm_title), box, getString(R.string.clocks_w_alarm_continue)) {
            try { startActivity(WorldNav.alarmEditor(this, a, label)) } catch (t: Throwable) {
                Toast.makeText(this, getString(R.string.clocks_w_failed), Toast.LENGTH_SHORT).show()
            }
        }
        updateBack()
    }
}
