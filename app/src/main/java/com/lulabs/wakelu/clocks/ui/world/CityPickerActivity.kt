package com.lulabs.wakelu.clocks.ui.world

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.rt.CityCatalog
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityHit
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.MatchKind
import com.lulabs.wakelu.clocks.world.WorldMath
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/*
 * Wakelu 0.4 lane U2: the city picker ("Add city"). Full-screen search over the phone's own city catalogue
 * (E2 CityIndex via CityCatalog: ICU / CLDR names in English and Traditional Chinese, aliases, countries, tz ids,
 * UTC offsets) — on-device only, no network, no permission.
 *  - Empty query: "Recently added" (this screen's own picks, device-protected prefs, newest first, max 8) and
 *    "Popular cities".
 *  - Each result: city, "Country · UTC+9" (the country always shows: 聖地牙哥 = San Diego and Santiago), its time now
 *    and "Tomorrow · +17 h" vs your time; cities already in the list are marked "Added" (picking one again = a reject
 *    buzz + a toast, nothing changes).
 *  - Picking a city = Clocks.addCity(key) with the key exactly as the index returned it, then back to the tab.
 * The index builds on a background thread (progress row); searches run on one background thread, newest query wins.
 * Fix wave 2: a failed index build or a search that throws shows the tab's error state ("Couldn't load cities. Try
 * again." + Retry), never "No results"; ListMath.pickerState decides, Retry = ListMath.pickerRetry (rebuild / re-run).
 */
class CityPickerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "clocks-u2-search").apply { isDaemon = true } }
    @Volatile private var index: CityIndex? = null
    private var indexFailed = false            // main thread: the last build threw (CityCatalog caches only a built index)
    private var building = false               // main thread: a build is queued / running on the worker
    private var shownState: PickerState? = null
    private var seq = 0
    private var listed: Set<String> = emptySet()
    private var home: ZoneId = ZoneId.systemDefault()
    private lateinit var p: Phrases
    private lateinit var lang: String
    private lateinit var timeFmt: (java.time.LocalDateTime) -> String
    private lateinit var field: EditText
    private lateinit var clear: ImageView
    private lateinit var listView: ListView
    private lateinit var failedView: ScrollView
    private val adapter = PickAdapter()
    private val searchRun = Runnable { search() }

    private sealed class Item {
        class Header(val text: String) : Item()
        object Loading : Item()
        class Hit(val hit: CityHit) : Item()
        object NoResults : Item()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        p = WorldStrings.phrases(this)
        lang = WorldStrings.lang(this)
        timeFmt = WorldStrings.timeFmt(this)
        val ctx = this

        val root = Ui.vbox(ctx)
        root.setBackgroundColor(Ui.color(ctx, R.color.db_bg))

        // search bar: back, field, clear
        val bar = Ui.hbox(ctx).apply { setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8)) }
        bar.addView(Ui.iconButton(ctx, R.drawable.ic_ui_back, getString(R.string.ui_back)) { finish() }, lp(dp(ctx, 48), dp(ctx, 48)))
        val pill = Ui.hbox(ctx).apply {
            background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface_2), 24f)
            setPadding(dp(ctx, 14), 0, dp(ctx, 2), 0)
            minimumHeight = dp(ctx, 48)
        }
        pill.addView(ImageView(ctx).apply {
            setImageDrawable(Ui.icon(ctx, R.drawable.ic_clocks_u2_search, R.color.db_text_2))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(ctx, 20), dp(ctx, 20)))
        field = EditText(ctx).apply {
            hint = getString(R.string.clocks_w_search_hint)
            setHintTextColor(Ui.color(ctx, R.color.db_text_2))
            setTextColor(Ui.color(ctx, R.color.db_text))
            textSize = 17f
            background = null
            setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 4), dp(ctx, 10))
            isSingleLine = true
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(android.text.InputFilter.LengthFilter(CityIndex.MAX_QUERY))
            textCursorDrawable = GradientDrawable().apply {
                setColor(Ui.color(ctx, R.color.db_accent)); setSize(dp(ctx, 2), dp(ctx, 20))
            }
            setOnEditorActionListener { v, id, ev ->
                if (id == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER)) { hideKeyboard(v); true } else false
            }
        }
        pill.addView(field, lp(0, WRAP, 1f))
        clear = Ui.iconButton(ctx, R.drawable.ic_ui_close, getString(R.string.clocks_w_clear), R.color.db_text_2) {
            field.setText(""); field.requestFocus(); showKeyboard()
        }
        clear.visibility = View.GONE
        pill.addView(clear, lp(dp(ctx, 48), dp(ctx, 48)))
        bar.addView(pill, lp(0, WRAP, 1f).margins(ctx, 4, 0, 0, 0))
        root.addView(bar, lp(MATCH, WRAP))

        listView = ListView(ctx).apply {
            divider = null
            selector = android.graphics.drawable.ColorDrawable(0)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(dp(ctx, 12), 0, dp(ctx, 12), dp(ctx, 16))
            adapter = this@CityPickerActivity.adapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard(view)
                }
                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {}
            })
        }
        root.addView(listView, lp(MATCH, 0, 1f))
        failedView = buildFailed()
        root.addView(failedView, lp(MATCH, 0, 1f))

        // insets: status bar on top, max(nav bar, keyboard) at the bottom (edge-to-edge: adjustResize alone won't)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, 0)
            listView.setPadding(dp(ctx, 12), 0, dp(ctx, 12), dp(ctx, 16) + Math.max(sys.bottom, ime.bottom))
            failedView.setPadding(0, 0, 0, Math.max(sys.bottom, ime.bottom))
            insets
        }
        setContentView(root)

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                main.removeCallbacks(searchRun)
                main.postDelayed(searchRun, 90)
            }
        })

        loadIndex()
        field.requestFocus()
    }

    /** The tab's error state (WorldClockActivity.buildFailed): warning icon, live-region message, 48 dp tonal Retry. */
    private fun buildFailed(): ScrollView {
        val ctx = this
        val box = Ui.vbox(ctx)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(ctx, 16), dp(ctx, 32), dp(ctx, 16), dp(ctx, 16))
        box.addView(ImageView(ctx).apply {
            setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_status_warn, R.color.db_text_2))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(ctx, 32), dp(ctx, 32)))
        box.addView(Ui.text(ctx, getString(R.string.clocks_w_load_failed), 16f, R.color.db_text, 500).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE   // announced once, when the state appears
        }, lp(MATCH, WRAP).margins(ctx, 8, 12, 8, 0))
        val retry = Ui.tonalButton(ctx, getString(R.string.clocks_w_retry)) { v -> Haptics.confirm(v); retry() }
        // own, lighter ripple (db_accent @ 0x14), as the tab's Retry: the old kit 0x22 was 4.29:1 pressed (light)
        retry.background = RippleDrawable(
            ColorStateList.valueOf(Ui.alpha(Ui.color(ctx, R.color.db_accent), 0x14)),
            Ui.round(ctx, Ui.color(ctx, R.color.db_accent_soft), 24f), Ui.round(ctx, 0xFFFFFFFF.toInt(), 24f))
        retry.maxLines = 2
        retry.contentDescription = getString(R.string.clocks_w_retry_a11y)
        box.addView(retry, lp(WRAP, WRAP).margins(ctx, 0, 16, 0, 0))
        return ScrollView(ctx).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(box, lp(MATCH, WRAP))
            visibility = View.GONE
        }
    }

    /** Builds the city index on the worker (progress row meanwhile), then runs the current query. */
    private fun loadIndex() {
        if (index != null || building) return
        building = true
        indexFailed = false
        show(PickerState.LOADING, emptyList())
        val app = applicationContext
        bg {
            // a throw is not cached by CityCatalog, so Retry really rebuilds; no fake empty index ("No results")
            val idx: CityIndex? = try { CityCatalog.index(app) } catch (t: Throwable) { null }
            main.post {
                if (isDestroyed) return@post
                building = false
                if (idx == null) indexFailed = true else { index = idx; indexFailed = false }
                search()
            }
        }
    }

    /** Retry from the error state: rebuild a missing index, else run the current query again (progress row first). */
    private fun retry() {
        when (ListMath.pickerRetry(index != null)) {
            PickerRetry.REBUILD -> loadIndex()
            PickerRetry.RERUN -> { show(PickerState.LOADING, emptyList()); search() }
        }
    }

    private fun bg(r: () -> Unit) {
        try { worker.execute { r() } } catch (e: RejectedExecutionException) { }   // only after onDestroy
    }

    override fun onResume() {
        super.onResume()
        home = ZoneId.systemDefault()
        listed = try { Clocks.state(this).cities.toSet() } catch (t: Throwable) { emptySet() }
        adapter.notifyDataSetChanged()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacks(searchRun)
        worker.shutdownNow()
    }

    private fun prefs() = createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun recent(): List<String> = ListMath.decode(prefs().getString(KEY_RECENT, null))

    /**
     * Runs the current query (or builds the empty-query page) on the worker; the newest call wins. While the index is
     * building or failed there is no worker trip: the state alone decides (progress row / error state, typing keeps it).
     */
    private fun search() {
        val q = field.text?.toString() ?: ""
        val my = ++seq
        val idx = index
        if (idx == null) {
            if (!indexFailed && !building) { loadIndex(); return }   // never a progress row with nothing building
            show(ListMath.pickerState(false, indexFailed, q, false, 0), emptyList())
            return
        }
        val l = lang
        val rec = recent()
        val headers = Triple(getString(R.string.clocks_w_recent), getString(R.string.clocks_w_popular), getString(R.string.clocks_w_results))
        val now = System.currentTimeMillis()
        bg {
            val out = ArrayList<Item>()
            var hits = 0
            val failed = try {
                if (q.isBlank()) {
                    val recentHits = rec.mapNotNull { k -> idx.resolve(k)?.let { CityHit(it, MatchKind.POPULAR, it.name(l)) } }
                    if (recentHits.isNotEmpty()) { out += Item.Header(headers.first); recentHits.forEach { out += Item.Hit(it) } }
                    out += Item.Header(headers.second)
                    idx.popular(l, POPULAR_LIMIT).forEach { out += Item.Hit(it) }
                } else {
                    val found = idx.search(q, l, RESULT_LIMIT, now)
                    hits = found.size
                    if (found.isNotEmpty()) { out += Item.Header(headers.third); found.forEach { out += Item.Hit(it) } }
                }
                false
            } catch (t: Throwable) { true }   // a throw is the error state with Retry, never "No results"
            val st = ListMath.pickerState(true, false, q, failed, hits)
            main.post {
                if (isDestroyed || my != seq) return@post
                show(st, out)
            }
        }
    }

    /** Puts [st] on screen: the error state replaces the list; [rows] are the Recently added / Popular / result rows. */
    private fun show(st: PickerState, rows: List<Item>) {
        val failed = st == PickerState.FAILED
        // visibility flips only on a state change, so the live-region message is announced once (not per keystroke)
        failedView.visibility = if (failed) View.VISIBLE else View.GONE
        listView.visibility = if (failed) View.GONE else View.VISIBLE
        val same = st == shownState
        shownState = st
        when (st) {
            PickerState.FAILED -> if (adapter.items.isNotEmpty()) adapter.items = emptyList()
            PickerState.LOADING -> if (!same) adapter.items = listOf(Item.Loading)
            PickerState.NO_RESULTS -> if (!same) adapter.items = listOf(Item.NoResults)
            PickerState.BROWSE, PickerState.RESULTS -> { adapter.items = rows; listView.setSelection(0) }
        }
    }

    private fun pick(e: CityEntry, v: View) {
        val name = e.name(lang)
        if (e.key in listed) {
            Haptics.reject(v)
            Toast.makeText(this, getString(R.string.clocks_w_dup, name), Toast.LENGTH_SHORT).show()
            return
        }
        val r = try { Clocks.addCity(this, e.key) } catch (t: Throwable) { null }
        if (r != null && r.ok) {
            Haptics.confirm(v)
            prefs().edit().putString(KEY_RECENT, ListMath.encode(ListMath.pushRecent(recent(), e.key, RECENT_MAX))).apply()
            Toast.makeText(this, getString(R.string.clocks_w_added_toast, name), Toast.LENGTH_SHORT).show()
            hideKeyboard(v)
            finish()
            return
        }
        Haptics.reject(v)
        val msg = when (r?.refusal) {
            Refusal.TOO_MANY -> getString(R.string.clocks_w_too_many, CityKeys.MAX)
            Refusal.DUPLICATE -> getString(R.string.clocks_w_dup, name)
            else -> getString(R.string.clocks_w_failed)
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard(v: View) {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun showKeyboard() {
        getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    // ------------------------------------------------------------------ rows

    private inner class PickAdapter : BaseAdapter() {
        var items: List<Item> = emptyList()
            set(v) { field = v; notifyDataSetChanged() }

        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 4
        override fun getItemViewType(position: Int) = when (items[position]) {
            is Item.Header -> 0
            is Item.Loading -> 1
            is Item.Hit -> 2
            is Item.NoResults -> 3
        }
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false   // rows handle their own clicks (ripple + haptics)

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = parent.context
            return when (val item = items[position]) {
                is Item.Header -> ((convertView as? TextView) ?: Ui.sectionHeader(ctx, "").apply {
                    isAccessibilityHeading = true
                }).apply { text = item.text }
                is Item.Loading -> convertView ?: Ui.hbox(ctx).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(ctx, 16), dp(ctx, 32), dp(ctx, 16), dp(ctx, 32))
                    addView(ProgressBar(ctx).apply {
                        isIndeterminate = true
                        indeterminateTintList = android.content.res.ColorStateList.valueOf(Ui.color(ctx, R.color.db_accent))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, lp(dp(ctx, 24), dp(ctx, 24)))
                    addView(Ui.text(ctx, getString(R.string.clocks_w_loading), 15f, R.color.db_text_2, 400).apply {
                        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }, lp(WRAP, WRAP).margins(ctx, 12, 0, 0, 0))
                }
                is Item.NoResults -> convertView ?: Ui.vbox(ctx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(ctx, 24), dp(ctx, 40), dp(ctx, 24), dp(ctx, 24))
                    addView(Ui.text(ctx, getString(R.string.clocks_w_no_results), 17f, R.color.db_text, 600).apply {
                        gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }, lp(MATCH, WRAP))
                    addView(Ui.text(ctx, getString(R.string.clocks_w_no_results_hint), 14f, R.color.db_text_2, 400).apply {
                        gravity = Gravity.CENTER
                    }, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
                }
                is Item.Hit -> {
                    val row = (convertView as? PickRow) ?: PickRow(ctx)
                    bindHit(row, item.hit, position)
                    row
                }
            }
        }
    }

    private fun bindHit(row: PickRow, hit: CityHit, position: Int) {
        val e = hit.entry
        val name = e.name(lang)
        val country = e.countryName(lang)
        val zone = WorldStrings.zoneOf(e)
        val now = System.currentTimeMillis()
        val offUtc = CityIndex.formatOffset(WorldMath.offsetSec(zone, now))
        // the matched alias / old name when it differs from the shown name ("Saigon" -> Ho Chi Minh City)
        val alias = hit.matched.takeIf {
            it.isNotBlank() && hit.kind in ALIAS_KINDS && !it.equals(name, ignoreCase = true) && !it.equals(country, ignoreCase = true)
        }
        val sub = listOf(country, offUtc, alias ?: "").filter { it.isNotEmpty() }.joinToString(" · ")
        val off = WorldMath.offsetVsHomeMin(zone, home, now)
        val dd = WorldMath.dayDelta(zone, home, now)
        val timeText = timeFmt(WorldMath.localDateTime(zone, now))
        val added = e.key in listed
        row.name.text = name
        row.sub.text = sub
        row.time.text = timeText
        row.vs.text = WorldText.rowInfo(p, "", dd, off)
        row.setAdded(added)
        val spoken = WorldText.spokenRow(p, name, country, timeText, dd, off, null)
        row.contentDescription = if (added) p.f("sp_added", spoken) else spoken
        Ui.a11yActions(row, click = if (added) null else getString(R.string.clocks_w_add_city))
        row.setOnClickListener { v -> pick(e, v) }
        // first row after a header gets a little air
        val prevIsHeader = position > 0 && adapter.items.getOrNull(position - 1) is Item.Header
        row.setPadding(row.paddingLeft, dp(this, if (prevIsHeader) 12 else 10), row.paddingRight, dp(this, 10))
    }

    /** One result row: name / "Country · UTC+9" on the start side; time / "Tomorrow · +17 h" (or Added) on the end. */
    private class PickRow(ctx: Context) : LinearLayout(ctx) {
        val name: TextView = Ui.text(ctx, null, 17f, R.color.db_text, 500)
        val sub: TextView = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
        val time: TextView = Ui.text(ctx, null, 17f, R.color.db_text, 400)
        val vs: TextView = Ui.text(ctx, null, 13f, R.color.db_text_2, 400)
        private val addedBox = Ui.hbox(ctx)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 72)
            setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10))
            background = Ui.ripple(ctx, null, 20f)
            isClickable = true; isFocusable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            val left = Ui.vbox(ctx)
            name.maxLines = 3; name.ellipsize = TextUtils.TruncateAt.END
            sub.maxLines = 3; sub.ellipsize = TextUtils.TruncateAt.END
            left.addView(name, lp(MATCH, WRAP))
            left.addView(sub, lp(MATCH, WRAP).margins(ctx, 0, 2, 0, 0))
            addView(left, lp(0, WRAP, 1f))
            val right = Ui.vbox(ctx)
            right.gravity = Gravity.END
            time.fontFeatureSettings = "tnum"; time.maxLines = 1; time.gravity = Gravity.END
            vs.maxLines = 2; vs.gravity = Gravity.END
            right.addView(time, lp(WRAP, WRAP).apply { gravity = Gravity.END })
            right.addView(vs, lp(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = dp(ctx, 2) })
            addedBox.addView(ImageView(ctx).apply {
                setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_done, R.color.db_ok))
            }, lp(dp(ctx, 18), dp(ctx, 18)))
            addedBox.addView(Ui.text(ctx, ctx.getString(R.string.clocks_w_added), 13f, R.color.db_text_2, 600), lp(WRAP, WRAP).margins(ctx, 4, 0, 0, 0))
            addedBox.visibility = View.GONE
            right.addView(addedBox, lp(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = dp(ctx, 2) })
            addView(right, lp(WRAP, WRAP).margins(ctx, 12, 0, 0, 0))
            for (v in listOf(name, sub, time, vs, addedBox)) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        fun setAdded(on: Boolean) {
            addedBox.visibility = if (on) View.VISIBLE else View.GONE
            vs.visibility = if (on) View.GONE else View.VISIBLE
        }
    }

    companion object {
        const val PREFS = "clocks_u2"
        const val KEY_RECENT = "clocks_u2_recent"
        const val RECENT_MAX = 8
        const val POPULAR_LIMIT = 40
        const val RESULT_LIMIT = 120
        private val ALIAS_KINDS = setOf(MatchKind.EXACT, MatchKind.PREFIX, MatchKind.WORD_PREFIX, MatchKind.SUBSTRING)
    }
}
