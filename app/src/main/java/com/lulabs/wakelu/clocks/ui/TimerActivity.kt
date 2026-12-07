package com.lulabs.wakelu.clocks.ui

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.rt.ClocksResult
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.ui.timer.ActionChip
import com.lulabs.wakelu.clocks.ui.timer.CardAction
import com.lulabs.wakelu.clocks.ui.timer.DurationWords
import com.lulabs.wakelu.clocks.ui.timer.EntryMode
import com.lulabs.wakelu.clocks.ui.timer.FlowRow
import com.lulabs.wakelu.clocks.ui.timer.HeaderKind
import com.lulabs.wakelu.clocks.ui.timer.Key
import com.lulabs.wakelu.clocks.ui.timer.KeypadPanel
import com.lulabs.wakelu.clocks.ui.timer.PresetChips
import com.lulabs.wakelu.clocks.ui.timer.SetupEntry
import com.lulabs.wakelu.clocks.ui.timer.SetupFit
import com.lulabs.wakelu.clocks.ui.timer.SetupFrame
import com.lulabs.wakelu.clocks.ui.timer.TimerCardView
import com.lulabs.wakelu.clocks.ui.timer.TimerCards
import com.lulabs.wakelu.clocks.ui.timer.TimerMode
import com.lulabs.wakelu.clocks.ui.timer.TimerScreen
import com.lulabs.wakelu.clocks.ui.timer.TimerSheets
import com.lulabs.wakelu.clocks.ui.timer.Units
import com.lulabs.wakelu.clocks.ui.timer.WheelPanel
import com.lulabs.wakelu.clocks.ui.timer.markHeading
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.clocks.ui.timer.U1Buttons

/**
 * Wakelu 0.4 "Clocks" lane U1: the Timer tab (SPEC §3, DECISIONS D-UI1 / D-X1).
 *
 * Two modes (TimerScreen.mode): SETUP (no timers yet, or "Add timer") = the wheel / keypad, preset chips, "Repeat last"
 * chip, name / repeat / sound rows and a pinned Start; LIST = one card per timer, newest on top. Back in SETUP with
 * timers returns to the list. The big header is the status line ("Pasta in 4:12", TimerCards.header); the line under
 * it is a polite live region that changes only with the timers' states, so TalkBack never reads a countdown aloud.
 *
 * Ticking: one Handler runnable, only between onStart and onStop, scheduled for the moment the next shown second
 * changes (TimerCards.tickDelayMs); none at all when nothing counts. All state comes from the clocks.rt.Clocks facade
 * (its listener re-binds after any change from a notification, widget or receiver).
 */
class TimerActivity : ClocksTabActivity() {
    override val tab = Tabs.Tab.TIMER

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = Runnable { tickNow() }
    private var visible = false
    private var wantSetup = false
    private var mode = TimerMode.SETUP
    private var setup = SetupEntry()
    private var setupName = ""
    private var setupRepeat = 1
    private var presetKey = ""
    private var presetList: List<Preset> = emptyList()
    private var addChip: TextView? = null
    private var headerShown = ""
    /** Launch / onTabIntent extras from lane A1 (SET_TIMER without a length, notification taps), applied in bindAll. */
    private var pendingKeypad = false
    private var pendingTimerId: String? = null
    private lateinit var permBox: LinearLayout
    private lateinit var permRow: Ui.Row
    private var permKind = PermKind.NONE
    private var subShown = ""

    private lateinit var units: Units           // visible: "1 h 30 min" like the rest of the app (R2-S8)
    private lateinit var spoken: Units          // TalkBack only: "1 hr 30 min" (unchanged reading)
    private lateinit var setupBox: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var wheel: WheelPanel
    private lateinit var keypad: KeypadPanel
    private lateinit var toggle: ImageView
    private lateinit var presetFlow: FlowRow
    private lateinit var presetHeader: TextView
    private lateinit var nameRow: Ui.Row
    private lateinit var repeatRow: Ui.Row
    private lateinit var soundRow: Ui.Row
    private lateinit var startBtn: TextView
    private lateinit var cancelBtn: TextView
    private lateinit var addAction: ImageView
    private lateinit var stopAllAction: TextView
    private val cards = LinkedHashMap<String, TimerCardView>()

    // QA04b-5 (fix wave 3b): the setup's input is fitted above the dock once per open (SetupFitModel.kt)
    private var setupShown = false
    private var fitArmed = false
    private var fitSized = false
    private var fitTouched = false
    private var fitDeadline = 0L
    private val fitDraw = ViewTreeObserver.OnPreDrawListener { fitPreDraw() }

    private val listener: () -> Unit = { if (visible) bindAll() }

    override fun buildContent(screen: CollapsingScreen) {
        val ctx = this
        units = Units(getString(R.string.clocks_u1_word_h), getString(R.string.clocks_u1_unit_m), getString(R.string.clocks_u1_unit_s))
        spoken = Units(getString(R.string.clocks_u1_unit_h), getString(R.string.clocks_u1_unit_m), getString(R.string.clocks_u1_unit_s))
        screen.bigSub.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        // The big title counts every second ("Pasta in 4:12"): a fixed label keeps TalkBack from re-reading it; the
        // live sub-line under it ("1 running") carries the state, and each card reads its own time when focused.
        // tabular digits: "4:12" -> "4:11" must not re-centre (jiggle) the header every second
        screen.bigTitle.fontFeatureSettings = "tnum"
        screen.barTitle.fontFeatureSettings = "tnum"
        screen.bigTitle.contentDescription = getString(Tabs.labelRes(tab))
        screen.barTitle.contentDescription = getString(Tabs.labelRes(tab))

        // toolbar: Stop all (2+ ringing) + Add timer (list mode)
        stopAllAction = Ui.textButton(ctx, getString(R.string.clocks_u1_stop_all)) { v ->
            Haptics.confirm(v); handle(call { Clocks.dismissAllRinging(ctx) })
        }
        addAction = Ui.iconButton(ctx, R.drawable.ic_ui_add, getString(R.string.clocks_u1_add_timer)) { openSetup() }
        screen.actions.addView(stopAllAction, Ui.lp(Ui.WRAP, Ui.dp(ctx, 48)))
        screen.actions.addView(addAction, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))

        // ---- SETUP
        setupBox = Ui.vbox(ctx)
        val entry = Ui.card(ctx, 0)
        val entryTop = Ui.hbox(ctx).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(ctx, 4), Ui.dp(ctx, 4), 0) }
        toggle = Ui.iconButton(ctx, R.drawable.ic_clocks_u1_keypad, getString(R.string.clocks_u1_to_keypad), R.color.db_accent_text) { v ->
            Haptics.tick(v); setEntry(setup.toggled(), animate = false)
        }
        entryTop.addView(toggle, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))
        entry.addView(entryTop, Ui.lp(Ui.MATCH, Ui.WRAP))
        val entryFrame = FrameLayout(ctx)
        wheel = WheelPanel(ctx)
        wheel.onChange = { e -> setup = setup.withWheel(e.h, e.m, e.s); bindStart() }
        keypad = KeypadPanel(ctx)
        keypad.onKey = { k -> setEntry(setup.press(k), animate = false) }
        keypad.onClear = { setEntry(setup.clearedKeypad(), animate = false) }
        entryFrame.addView(wheel, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER_HORIZONTAL))
        entryFrame.addView(keypad, Ui.flp(Ui.MATCH, Ui.WRAP))
        entry.addView(entryFrame, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16), Ui.dp(ctx, 20)) })
        setupBox.addView(entry, Ui.cardLp(ctx, 4))

        presetHeader = Ui.sectionHeader(ctx, getString(R.string.clocks_u1_presets))
        markHeading(presetHeader)
        setupBox.addView(presetHeader, Ui.lp(Ui.MATCH, Ui.WRAP))
        presetFlow = FlowRow(ctx, Ui.dp(ctx, 8), alignEnd = false)
        setupBox.addView(presetFlow, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4), 0) })

        val options = Ui.card(ctx, 0)
        nameRow = Ui.row(ctx, getString(R.string.clocks_u1_name), getString(R.string.clocks_u1_name_none)).onClick { askSetupName() }
        repeatRow = Ui.row(ctx, getString(R.string.clocks_u1_repeat), TimerSheets.repeatLabel(ctx, 1)).onClick {
            TimerSheets.pickRepeat(ctx, setupRepeat) { n -> setupRepeat = n; bindOptions() }
        }
        // "Timer sound", and the sub-line names the sound new timers get (R2-M3 / Q6)
        soundRow = Ui.row(ctx, getString(R.string.clocks_u1_timer_sound), defaultSoundSub()).onClick {
            TimerSheets.showSound(ctx, null, getString(R.string.clocks_u1_timer_sound)) { bindSound() }
        }
        options.addView(nameRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        options.addView(Ui.divider(ctx))
        options.addView(repeatRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        options.addView(Ui.divider(ctx))
        options.addView(soundRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        setupBox.addView(options, Ui.cardLp(ctx, 16))
        setupBox.addView(View(ctx), Ui.lp(Ui.MATCH, Ui.dp(ctx, 12)))
        screen.content.addView(setupBox, Ui.lp(Ui.MATCH, Ui.WRAP))

        // ---- LIST (a calm permission hint card on top when Live Updates / full-screen alerts are off)
        permBox = Ui.card(ctx, 0)
        permRow = Ui.row(ctx, "", null).onClick { openPermSettings() }
        permRow.setLeading(ImageView(ctx).apply {
            setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_status_warn, R.color.db_warn))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        permRow.setTrailing(Ui.iconButton(ctx, R.drawable.ic_ui_close, getString(R.string.clocks_u1_perm_hide), R.color.db_text_2) { v ->
            Haptics.tick(v); hidePerm()
        }, Ui.lp(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))
        permBox.addView(permRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        permBox.visibility = View.GONE
        screen.content.addView(permBox, Ui.cardLp(ctx, 4))
        listBox = Ui.vbox(ctx).apply { setPadding(0, 0, 0, Ui.dp(ctx, 16)) }
        screen.content.addView(listBox, Ui.lp(Ui.MATCH, Ui.WRAP))

        // ---- dock: [Cancel] [Start]
        val dockRow = Ui.hbox(ctx).apply { setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8)) }
        cancelBtn = U1Buttons.tonal(ctx, getString(R.string.edit_cancel)) { showList() }
        cancelBtn.contentDescription = getString(R.string.clocks_u1_back_to_list)
        startBtn = Ui.primaryButton(ctx, getString(R.string.clocks_u1_start)) { v -> startFromSetup(v) }
        dockRow.addView(cancelBtn, Ui.lp(Ui.WRAP, Ui.WRAP).apply { marginEnd = Ui.dp(ctx, 12) })
        dockRow.addView(startBtn, Ui.lp(0, Ui.WRAP, 1f))
        dock.addView(dockRow, Ui.lp(Ui.MATCH, Ui.WRAP))

        // a drag on the page = the user's own scroll: a fit still pending leaves the page alone (taps on keys or the
        // toggle go to those views, not here)
        screen.scroll.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE) fitTouched = true
            false
        }

        setEntry(SetupEntry().withLength(5 * 60_000L), animate = false)
        bindOptions()
        takeExtras(intent)
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onStart() {
        super.onStart()
        visible = true
        try { Clocks.addListener(listener) } catch (t: Throwable) { }
        permKind = permNeeded()          // re-read on every return (the user may come back from Settings)
        bindAll()
        bindSound()                      // the default sound may have changed elsewhere (or in the system picker)
    }

    override fun onStop() {
        visible = false
        disarmFit()
        handler.removeCallbacks(ticker)
        try { Clocks.removeListener(listener) } catch (t: Throwable) { }
        try { com.lulabs.wakelu.alarm.TonePreview.stop() } catch (t: Throwable) { }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isFinishing || isDestroyed) return
        // rotation / window resize without a recreate: re-size the setting area; the digits refit on measure
        wheel.applySize(); keypad.applySize()
        armFit()
    }

    override fun onTabBack() { showList() }

    override fun onTabIntent(intent: Intent) { takeExtras(intent); if (visible) bindAll() }

    /** Read (and consume, so a recreate does not repeat them) A1's EXTRA_OPEN_KEYPAD / EXTRA_TIMER_ID. */
    private fun takeExtras(i: Intent?) {
        if (i == null) return
        try {
            if (i.getBooleanExtra(Clocks.EXTRA_OPEN_KEYPAD, false)) pendingKeypad = true
            i.getStringExtra(Clocks.EXTRA_TIMER_ID)?.let { if (it.isNotEmpty()) pendingTimerId = it }
            i.removeExtra(Clocks.EXTRA_OPEN_KEYPAD); i.removeExtra(Clocks.EXTRA_TIMER_ID)
        } catch (t: Throwable) { }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (TimerSheets.onActivityResult(this, requestCode, resultCode, data)) bindSound()
    }

    // ------------------------------------------------------------------ binding

    private fun bindAll() {
        val st = try { Clocks.state(this) } catch (t: Throwable) { return }
        val now = try { Clocks.now(this) } catch (t: Throwable) { return }
        val count = st.timers.size
        if (count == 0) wantSetup = false
        val reveal = pendingTimerId?.takeIf { id -> st.timers.any { it.id == id } }
        if (pendingTimerId != null) { pendingTimerId = null; if (reveal != null) wantSetup = false }
        if (pendingKeypad) {
            pendingKeypad = false
            if (TimerScreen.canAdd(count)) {
                wantSetup = count > 0; setupName = ""; setupRepeat = 1; bindOptions(); presetKey = ""
                setEntry(SetupEntry(mode = EntryMode.KEYPAD), animate = false)
                screen.scroll.scrollTo(0, 0)
                armFit()
            } else toast(R.string.clocks_u1_err_too_many)
        }
        mode = TimerScreen.mode(count, wantSetup)
        setupBox.visibility = if (mode == TimerMode.SETUP) View.VISIBLE else View.GONE
        listBox.visibility = if (mode == TimerMode.LIST) View.VISIBLE else View.GONE
        showDock(mode == TimerMode.SETUP)
        val backToList = TimerScreen.backToList(mode, count)
        back.enabled = backToList
        cancelBtn.visibility = if (backToList) View.VISIBLE else View.GONE
        addAction.visibility = if (mode == TimerMode.LIST && TimerScreen.canAdd(count)) View.VISIBLE else View.GONE
        stopAllAction.visibility = if (TimerCards.ringingCount(st, now) >= 2) View.VISIBLE else View.GONE
        if (mode == TimerMode.SETUP) bindPresets(st)
        bindPerm(mode == TimerMode.LIST)
        bindCards(st, now)
        if (reveal != null) revealTimer(reveal)
        bindHeader(st, now)
        bindStart()
        schedule(st, now)
        val wasSetup = setupShown
        setupShown = mode == TimerMode.SETUP
        if (setupShown && !wasSetup) armFit()      // setup just opened (first screen, "+", recreate after a font change)
        if (!setupShown) disarmFit()
    }

    private fun tickNow() {
        if (!visible) return
        val st = try { Clocks.state(this) } catch (t: Throwable) { return }
        val now = try { Clocks.now(this) } catch (t: Throwable) { return }
        val ringingBefore = cards.values.count { it.card?.tone == com.lulabs.wakelu.clocks.ui.timer.CardTone.RINGING }
        bindCards(st, now)
        bindHeader(st, now)
        val ringingNow = TimerCards.ringingCount(st, now)
        if (ringingNow != ringingBefore) stopAllAction.visibility = if (ringingNow >= 2) View.VISIBLE else View.GONE
        schedule(st, now)
    }

    private fun schedule(st: ClocksState, now: Now) {
        handler.removeCallbacks(ticker)
        if (!visible) return
        val d = TimerCards.tickDelayMs(st, now) ?: return
        handler.postDelayed(ticker, d.coerceIn(16L, 1_100L))
    }

    private fun bindHeader(st: ClocksState, now: Now) {
        val h0 = TimerCards.header(st, now)
        // the big title is maxLines 3 + ellipsize END (CollapsingScreen): clip a long name so the time always shows
        val h = h0.copy(name = PresetChips.clip(h0.name, PresetChips.NAME_CHARS))
        val title = when (h.kind) {
            HeaderKind.IDLE -> getString(Tabs.labelRes(tab))
            HeaderKind.RUNNING -> if (h.name.isEmpty()) getString(R.string.clocks_u1_header_running_unnamed, h.time)
                                  else getString(R.string.clocks_u1_header_running, h.name, h.time)
            HeaderKind.PAUSED -> if (h.name.isEmpty()) getString(R.string.clocks_u1_header_paused_unnamed)
                                 else getString(R.string.clocks_u1_header_paused, h.name)
            HeaderKind.RINGING -> if (h.name.isEmpty()) getString(R.string.clocks_10fxa_header_ringing_unnamed, h.time)
                                  else getString(R.string.clocks_u1_header_ringing, h.name)
        }.let { t ->
            // P2-N3: the "+" setup screen over existing timers is titled for what it does, not another timer's status
            // (the sub-line still counts ringing / running / paused). The first-timer screen keeps the tab name.
            if (mode == TimerMode.SETUP && st.timers.isNotEmpty() && h.kind != HeaderKind.RINGING) getString(R.string.clocks_10fxa_new_timer) else t
        }
        if (title != headerShown) {
            headerShown = title
            screen.setTitle(title)
        }
        val sub = subLine(st, now)
        if (sub != subShown) { subShown = sub; screen.setSub(sub.ifEmpty { null }) }
    }

    /** "2 running · 1 ringing": changes only when a timer changes state (the polite live region). */
    private fun subLine(st: ClocksState, now: Now): String {
        var run = 0; var pau = 0; var rng = 0; var idl = 0
        for (t in st.timers) {
            when (TimerEngine.current(t, now).phase) {
                com.lulabs.wakelu.clocks.timer.TimerPhase.RUNNING -> run++
                com.lulabs.wakelu.clocks.timer.TimerPhase.PAUSED -> pau++
                com.lulabs.wakelu.clocks.timer.TimerPhase.RINGING -> rng++
                else -> idl++
            }
        }
        val parts = ArrayList<String>(4)
        if (rng > 0) parts.add(getString(R.string.clocks_u1_sub_ringing, rng))
        if (run > 0) parts.add(getString(R.string.clocks_u1_sub_running, run))
        if (pau > 0) parts.add(getString(R.string.clocks_u1_sub_paused, pau))
        if (idl > 0) parts.add(getString(R.string.clocks_u1_sub_idle, idl))
        // 1.0 QE6-N1 (RC8): each count is one line-break unit, so a big font wraps only at " · " (it split 「1 個已 / 暫停」),
        // like the alarms header (F-S5b-3); CollapsingScreen.setSub gives TalkBack the text without the joiners
        return parts.joinToString(getString(R.string.clocks_u1_sub_sep)) { com.lulabs.wakelu.ui.kit.TextFit.keepTogether(it) }
    }

    private fun bindCards(st: ClocksState, now: Now) {
        val ordered: List<TimerItem> = TimerCards.order(st.timers)
        val ids = ordered.map { it.id }
        val gone = cards.keys.filter { it !in ids }
        for (id in gone) { cards.remove(id)?.let { listBox.removeView(it) } }
        var reorder = listBox.childCount != ids.size
        for ((i, t) in ordered.withIndex()) {
            val v = cards.getOrPut(t.id) {
                reorder = true
                TimerCardView(this, t.id, { id, a, view -> onCardAction(id, a, view) }, { id, view -> showMenu(id, view) })
            }
            if (!reorder && listBox.getChildAt(i) !== v) reorder = true
            v.bind(TimerCards.card(t, now), units, spoken)
        }
        if (reorder) {
            listBox.removeAllViews()
            for (id in ids) cards[id]?.let { listBox.addView(it, Ui.cardLp(this, 12)) }
        }
    }

    private fun bindPresets(st: ClocksState) {
        val last = st.lastFinished
        val key = st.presets.joinToString("|") { it.id + "/" + it.name + "/" + it.lengthMs } +
            "#" + (last?.let { it.lengthMs.toString() + "/" + it.name } ?: "")
        presetList = st.presets
        if (key == presetKey) { bindAddChip(); return }
        presetKey = key
        presetFlow.removeAllViews()
        if (last != null) {
            fun lastLabel(u: Units) = PresetChips.clip(last.name, PresetChips.NAME_CHARS).let { n ->
                val d = DurationWords.short(last.lengthMs, u)
                if (n.isBlank()) d else "$n · $d"
            }
            val label = lastLabel(units)
            val chip = ActionChip.make(this, getString(R.string.clocks_u1_repeat_last, label), R.drawable.ic_clocks_u1_restart) { v ->
                Haptics.confirm(v); afterStart(call { Clocks.repeatLast(this) })
            }
            chip.contentDescription = getString(R.string.clocks_u1_repeat_last_a11y, lastLabel(spoken))
            presetFlow.addView(chip)
        }
        for ((i, p) in st.presets.withIndex()) {
            val label = PresetChips.label(p, units)
            val chip = ActionChip.make(this, label) { v ->
                Haptics.confirm(v); afterStart(call { Clocks.startTimer(this, p.lengthMs, p.name, 1, p.id, true) })
            }
            chip.contentDescription = getString(R.string.clocks_u1_preset_start_a11y, PresetChips.label(p, spoken))
            chip.setOnLongClickListener { v -> Haptics.longPress(v); presetSheet(p, i, st.presets, label); true }
            Ui.a11yActions(chip, null, getString(R.string.clocks_u1_preset_edit_a11y))
            presetFlow.addView(chip)
        }
        val add = ActionChip.make(this, getString(R.string.clocks_u1_preset_add), R.drawable.ic_ui_add) { v ->
            if (setup.mode == EntryMode.WHEEL) { wheel.finish(); val w = wheel.value(); setup = setup.withWheel(w.h, w.m, w.s) }
            Haptics.tick(v)
            val r = call { Clocks.addPreset(this, setup.lengthMs, setupName) }
            if (r != null && r.ok) toast(R.string.clocks_u1_preset_saved) else refusal(r?.refusal, preset = true)
            bindAll()
        }
        addChip = add
        presetFlow.addView(add)
        bindAddChip()
    }

    /** "Save as preset" follows the time being set (cheap: called on every wheel step). */
    private fun bindAddChip() {
        val add = addChip ?: return
        val canSave = PresetChips.canSave(setup.lengthMs, presetList)
        if (add.isEnabled != canSave || add.alpha != (if (canSave) 1f else 0.38f)) {
            add.isEnabled = canSave
            add.alpha = if (canSave) 1f else 0.38f
        }
    }

    private fun presetSheet(p: Preset, index: Int, all: List<Preset>, label: String) {
        TimerSheets.showPreset(this, p, index, all, label,
            start = { afterStart(call { Clocks.startTimer(this, p.lengthMs, p.name, 1, p.id, true) }) },
            onError = { r -> refusal(r, preset = true); bindAll() })
    }

    private fun bindOptions() {
        nameRow.setSub(setupName.ifEmpty { getString(R.string.clocks_u1_name_none) })
        repeatRow.setSub(TimerSheets.repeatLabel(this, setupRepeat))
        bindSound()
    }

    /** "Wakelu (default) · Used for new timers" / 「晨曦（預設） · 套用到新的計時器」 (R2-M3; clocks_u1_sub_sep). */
    private fun defaultSoundSub(): String {
        val sound = try { Clocks.timerSound(this, null).sound } catch (t: Throwable) { "" }
        return TimerSheets.soundLabel(this, sound) + getString(R.string.clocks_u1_sub_sep) + getString(R.string.clocks_u1_sound_default_sub)
    }

    private fun bindSound() {
        if (::soundRow.isInitialized) soundRow.setSub(defaultSoundSub())
    }

    private fun bindStart() {
        val ok = setup.canStart
        startBtn.isEnabled = ok
        startBtn.alpha = if (ok) 1f else 0.38f
        startBtn.contentDescription = getString(R.string.clocks_u1_action_for, getString(R.string.clocks_u1_start), DurationWords.short(setup.lengthMs, spoken))
        bindAddChip()
    }

    /** Switch / update the entry (wheel or keypad) and show it; a switch re-fits it above the dock. */
    private fun setEntry(e: SetupEntry, animate: Boolean) {
        val modeChanged = e.mode != setup.mode
        setup = e
        if (e.mode == EntryMode.WHEEL) {
            wheel.visibility = View.VISIBLE; keypad.visibility = View.GONE
            if (modeChanged || !animate) wheel.set(e.wheel, animate)
            toggle.setImageDrawable(Ui.icon(this, R.drawable.ic_clocks_u1_keypad, R.color.db_accent_text))
            toggle.contentDescription = getString(R.string.clocks_u1_to_keypad)
        } else {
            wheel.visibility = View.GONE; keypad.visibility = View.VISIBLE
            keypad.bind(e, DurationWords.short(e.lengthMs, spoken))
            toggle.setImageDrawable(Ui.icon(this, R.drawable.ic_clocks_u1_wheel, R.color.db_accent_text))
            toggle.contentDescription = getString(R.string.clocks_u1_to_wheel)
        }
        toggle.tooltipText = toggle.contentDescription
        bindStart()
        if (modeChanged && setupShown) armFit()
    }

    // ------------------------------------------------------------------ QA04b-5: fit the input above the dock

    /**
     * Setup opened / its input switched / the window changed: on the coming frame(s), once CollapsingScreen has
     * settled, measure the screen, let SetupFit size the keypad (one extra layout when that changes anything) and pick
     * the scroll (collapse the header, then the least scroll), apply it once and stop. A drag by the user in between,
     * leaving setup, onStop or [FIT_WINDOW_MS] without a settled frame ends it without touching the page.
     */
    private fun armFit() {
        if (!::wheel.isInitialized || mode != TimerMode.SETUP) return
        fitTouched = false; fitSized = false
        fitDeadline = SystemClock.uptimeMillis() + FIT_WINDOW_MS
        if (setup.mode == EntryMode.KEYPAD) keypad.resetFit()      // measure the natural size first
        if (!fitArmed) { fitArmed = true; screen.root.viewTreeObserver.addOnPreDrawListener(fitDraw) }
        screen.root.invalidate()
    }

    private fun disarmFit() {
        if (!fitArmed) return
        fitArmed = false
        val vto = screen.root.viewTreeObserver
        if (vto.isAlive) vto.removeOnPreDrawListener(fitDraw)
    }

    /** OnPreDraw (after layout, before drawing): false = skip this frame (the keypad was resized; a layout follows). */
    private fun fitPreDraw(): Boolean {
        if (!fitArmed) return true
        if (mode != TimerMode.SETUP || fitTouched || SystemClock.uptimeMillis() > fitDeadline) { disarmFit(); return true }
        val f = fitFrame() ?: return true                      // still settling: draw, try again on the next frame
        val col = screen.scroll.getChildAt(0) ?: return true
        val keypadMode = setup.mode == EntryMode.KEYPAD
        val input: View = if (keypadMode) keypad else wheel
        val top = columnTop(input, col)
        val toggleTop = columnTop(toggle, col)
        if (top < 0 || toggleTop < 0 || input.height <= 0) return true
        if (keypadMode && !fitSized) {
            fitSized = true
            val size = SetupFit.keypadSize(keypad.metrics(), keypad.limits(), f.room, f.room - (top - toggleTop))
            if (keypad.applyFit(size)) return false
        }
        val bottom = top + input.height - (if (keypadMode) keypad.bottomSlack else 0)
        // fits = false (TOO_TALL): the input's top (the length display / first wheel row) goes right under the toolbar
        val p0 = SetupFit.plan(f, top, bottom, toggleTop, screen.scroll.scrollY)
        // 1.0 FXA (P2-S3): then the Name row / the preset chips above the dock too, when the same resting scroll still
        // shows the whole input (+ the toggle): a chip starts a timer on one tap, so none may peek out under Start
        val p = SetupFit.reveal(f, p0, top, bottom, toggleTop, columnTop(presetHeader, col), revealTargets(col),
            columnTop(presetFlow, col).let { if (it < 0) Int.MAX_VALUE else it })
        if (p.scrollY != screen.scroll.scrollY) screen.scroll.scrollTo(0, p.scrollY)
        disarmFit()
        return true
    }

    /** The laid-out screen for SetupFit; null while CollapsingScreen is still settling (insets, header, scroll padding). */
    private fun fitFrame(): SetupFrame? {
        val s = screen
        val col = s.scroll.getChildAt(0) ?: return null
        val h = s.root.height
        if (h <= 0 || s.expandedH <= 0 || s.header.height != s.expandedH || s.root.isLayoutRequested) return null
        val tabsShown = s.tabs.visibility == View.VISIBLE && s.tabs.height > 0
        // the tab bar box is padded by the nav-bar inset (lane T); without it, the same insets CollapsingScreen reads
        val insetBottom = if (tabsShown) s.tabs.paddingBottom
            else s.root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())?.bottom ?: 0
        val dockH = if (tabsShown && dock.visibility == View.VISIBLE) dock.height else 0
        val tabBarH = if (tabsShown) (s.tabs.height - insetBottom - dockH).coerceAtLeast(0) else 0
        if (tabsShown && s.scroll.paddingBottom != s.tabs.height + Ui.dp(this, 24)) return null   // padding not caught up yet
        // CollapsingScreen: collapseRange = expandedH - insetTop - barH, so this is its own status-bar inset
        val insetTop = s.expandedH - s.barH - s.collapseRange()
        return SetupFrame(h, insetTop, insetBottom, s.barH, s.expandedH, dockH, tabBarH, s.scroll.paddingBottom, col.height, Ui.dp(this, 8))
    }

    /** P2-S3: column bottoms SetupFit.reveal tries, most wanted first: the Name row, the last chip row, the first. */
    private fun revealTargets(col: View): IntArray {
        val out = ArrayList<Int>()
        val nameTop = columnTop(nameRow, col)
        if (nameTop >= 0 && nameRow.height > 0) out.add(nameTop + nameRow.height)
        val flowTop = columnTop(presetFlow, col)
        val n = presetFlow.childCount
        if (flowTop >= 0 && n > 0 && presetFlow.visibility == View.VISIBLE) {
            out.add(flowTop + presetFlow.getChildAt(n - 1).bottom)
            out.add(flowTop + presetFlow.getChildAt(0).bottom)
        }
        return out.toIntArray()
    }

    /** [v]'s top in the scroll column's coordinates (-1 = not inside it). */
    private fun columnTop(v: View, col: View): Int {
        var y = 0
        var cur: View? = v
        while (cur != null && cur !== col) { y += cur.top; cur = cur.parent as? View }
        return if (cur === col) y else -1
    }

    // ------------------------------------------------------------------ actions

    private fun openSetup() {
        val st = try { Clocks.state(this) } catch (t: Throwable) { return }
        if (!TimerScreen.canAdd(st.timers.size)) { toast(R.string.clocks_u1_err_too_many); return }
        wantSetup = true; setupName = ""; setupRepeat = 1; bindOptions()
        presetKey = ""
        bindAll()
        screen.scroll.scrollTo(0, 0)
        armFit()                                                // then fit the input above the dock (QA04b-5)
    }

    private fun showList() {
        wantSetup = false
        if (setup.mode == EntryMode.WHEEL) wheel.finish()
        bindAll()
        screen.scroll.scrollTo(0, 0)
    }

    private fun startFromSetup(v: View) {
        if (setup.mode == EntryMode.WHEEL) { wheel.finish(); val w = wheel.value(); setup = setup.withWheel(w.h, w.m, w.s) }
        if (!setup.canStart) { Haptics.reject(v); return }
        Haptics.confirm(v)
        afterStart(call { Clocks.startTimer(this, setup.lengthMs, setupName, setupRepeat, null, true) })
    }

    /** After any start: on success go to the list (the new card is on top), else say why. */
    private fun afterStart(r: ClocksResult?) {
        if (r != null && r.ok) {
            wantSetup = false; setupName = ""; setupRepeat = 1; bindOptions()
            bindAll()
            screen.scroll.smoothScrollTo(0, 0)
        } else { refusal(r?.refusal, preset = false); bindAll() }
    }

    private fun onCardAction(id: String, a: CardAction, @Suppress("UNUSED_PARAMETER") v: View) {
        val ctx = this
        when (a) {
            CardAction.START -> handle(call { Clocks.start(ctx, id) })
            CardAction.RESTART -> handle(call { Clocks.restart(ctx, id) })
            CardAction.PAUSE -> handle(call { Clocks.pause(ctx, id) })
            CardAction.RESUME -> handle(call { Clocks.resume(ctx, id) })
            CardAction.STOP -> handle(call { Clocks.stop(ctx, id) })     // A1: dismiss if ringing, else reset (no race)
            CardAction.ADD_MINUTE -> handle(call { Clocks.addMinute(ctx, id) })
            CardAction.RESET -> handle(call { Clocks.reset(ctx, id) })
            CardAction.EDIT -> timer(id)?.let { t ->
                TimerSheets.showEdit(ctx, id, t.lengthMs, t.name, t.repeatTotal) { r -> refusal(r, false); bindAll() }
            }
            CardAction.RENAME -> timer(id)?.let { t ->
                TimerSheets.askName(ctx, getString(R.string.clocks_u1_rename), t.name) { s -> handle(call { Clocks.rename(ctx, id, s) }) }
            }
            CardAction.SOUND -> timer(id)?.let { t ->
                val name = t.name.ifEmpty { DurationWords.short(t.lengthMs, units) }
                TimerSheets.showSound(ctx, id, getString(R.string.clocks_u1_sound_timer_title, name))
            }
            CardAction.DELETE -> {
                val t = timer(id) ?: return
                val name = t.name.ifEmpty { DurationWords.short(t.lengthMs, units) }
                Dialogs.confirm(ctx, getString(R.string.clocks_u1_delete_q), name, getString(R.string.clocks_u1_delete), true) {
                    handle(call { Clocks.delete(ctx, id) })
                }
            }
        }
    }

    private fun showMenu(id: String, anchor: View) {
        val c = cards[id]?.card ?: return
        val items: List<CharSequence> = c.menu.map { TimerCardView.label(this, it) }
        Dialogs.list(this, c.name.ifEmpty { DurationWords.short(c.lengthMs, units) }, items) { i ->
            onCardAction(id, c.menu[i], anchor)
        }
    }

    private fun askSetupName() {
        TimerSheets.askName(this, getString(R.string.clocks_u1_name), setupName) { s -> setupName = s; bindOptions() }
    }

    private fun timer(id: String): TimerItem? = try { Clocks.state(this).timers.firstOrNull { it.id == id } } catch (t: Throwable) { null }

    private inline fun call(f: () -> ClocksResult): ClocksResult? = try { f() } catch (t: Throwable) { null }

    private fun handle(r: ClocksResult?) {
        if (r == null || !r.ok) refusal(r?.refusal, preset = false)
        bindAll()
    }

    private fun refusal(r: Refusal?, preset: Boolean) {
        toast(when (r) {
            Refusal.TOO_MANY -> if (preset) R.string.clocks_u1_err_presets_full else R.string.clocks_u1_err_too_many
            Refusal.DUPLICATE -> R.string.clocks_u1_err_duplicate
            Refusal.AT_MAX -> R.string.clocks_u1_err_at_max
            Refusal.NOTHING_TO_REPEAT -> R.string.clocks_u1_err_nothing
            Refusal.LAP_LIMIT -> R.string.clocks_u1_err_lap_limit
            else -> R.string.clocks_u1_err_generic
        })
    }

    // ------------------------------------------------------------------ extras + permission hint

    /** Scroll the card for [id] into view, outline it briefly and give it TalkBack focus. */
    private fun revealTimer(id: String) {
        val v = cards[id] ?: return
        v.post {
            var y = 0
            var p: View = v
            while (p !== screen.scroll) { y += p.top; p = (p.parent as? View) ?: break }
            screen.scroll.smoothScrollTo(0, (y - Ui.dp(this, 96)).coerceAtLeast(0))
            v.flash()
            v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    private enum class PermKind { NONE, FULL_SCREEN, LIVE }

    /** Full-screen alerts matter most (Time's up over the lock screen), then Live Updates; each hint can be hidden for good. */
    private fun permNeeded(): PermKind {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        return try {
            when {
                !Clocks.fullScreenAllowed(this) && !prefs.getBoolean(KEY_HIDE_FS, false) -> PermKind.FULL_SCREEN
                !Clocks.promotionAllowed(this) && !prefs.getBoolean(KEY_HIDE_LIVE, false) -> PermKind.LIVE
                else -> PermKind.NONE
            }
        } catch (t: Throwable) { PermKind.NONE }
    }

    private fun bindPerm(listMode: Boolean) {
        val show = listMode && permKind != PermKind.NONE
        permBox.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val fs = permKind == PermKind.FULL_SCREEN
        val t = getString(if (fs) R.string.clocks_u1_perm_fs_title else R.string.clocks_u1_perm_live_title)
        if (permRow.title.text.toString() != t) {
            permRow.title.text = t
            permRow.setSub(getString(if (fs) R.string.clocks_u1_perm_fs_sub else R.string.clocks_u1_perm_live_sub))
        }
    }

    private fun openPermSettings() {
        val i = try {
            if (permKind == PermKind.FULL_SCREEN) Clocks.fullScreenSettingsIntent(this) else Clocks.promotionSettingsIntent(this)
        } catch (t: Throwable) { null } ?: return
        try { startActivity(i) } catch (t: Throwable) { toast(R.string.clocks_u1_err_generic) }
    }

    private fun hidePerm() {
        val key = if (permKind == PermKind.FULL_SCREEN) KEY_HIDE_FS else KEY_HIDE_LIVE
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(key, true).apply()
        permKind = permNeeded()
        bindPerm(mode == TimerMode.LIST)
    }

    private fun toast(res: Int) { Toast.makeText(this, getString(res), Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    private companion object {
        /** App-private prefs for the two "Don't show again" choices (UI only; nothing else is stored here). */
        const val PREFS = "clocks_u1_ui"
        const val KEY_HIDE_FS = "hide_full_screen_hint"
        const val KEY_HIDE_LIVE = "hide_live_updates_hint"
        /** QA04b-5: how long after an open a fit may still apply (cold start: insets + header settle first). */
        const val FIT_WINDOW_MS = 2_500L
    }
}
