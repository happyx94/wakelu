package com.lulabs.wakelu.test.v10wc

import java.io.File

/**
 * Lane WC source / resource witnesses (see Main.kt). Each case reads the tree's files; the numbers are the spec's
 * (WIDGET_DESIGN_1.1.md §b.3 shape, §b.4 spacing, §e.0 card, §e.5-§e.7, §g) and lane WC's record
 * (record.md) for the dp math behind them.
 */
object WcCases {
    var layoutsRead = 0; var textViews = 0; var shPairs = 0

    private const val W = "clocks/widget/"
    private val TEXT_TAG = Regex("""<(TextView|Chronometer|TextClock)\b([^>]*)>""")
    private fun attr(tag: String, name: String): String? =
        Regex("""android:""" + Regex.escape(name) + """="([^"]*)"""").find(tag)?.groupValues?.get(1)
    private fun styleOf(tag: String): String? = Regex("""style="([^"]*)"""").find(tag)?.groupValues?.get(1)
    private fun intConst(src: String?, name: String): Int? =
        src?.let { Regex("""const val """ + Regex.escape(name) + """ = (-?\d+)\b""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
    private fun floatConst(src: String?, name: String): Float? =
        src?.let { Regex("""const val """ + Regex.escape(name) + """ = (-?\d+(?:\.\d+)?)f\b""").find(it)?.groupValues?.get(1)?.toFloatOrNull() }

    /** Every clocks_wg_*.xml layout (name -> text). */
    private fun layouts(): Map<String, String> =
        T.resDir("layout").filter { it.name.startsWith("clocks_wg_") && it.name.endsWith(".xml") }.associate { it.name to it.readText() }

    private val PREVIEWS = listOf("clocks_wg_timer_preview.xml", "clocks_wg_sw_preview.xml", "clocks_wg_world_preview.xml")
    private val PREVIEW_IMAGES = listOf("clocks_wg_preview_timer.xml", "clocks_wg_preview_sw.xml", "clocks_wg_preview_world.xml")

    fun run() {
        val rules = T.src(W + "ClocksWidgetRules.kt")
        val views = T.src(W + "ClocksWidgetViews.kt")
        val timer = T.src(W + "ClocksTimerWidget.kt")
        val sw = T.src(W + "ClocksStopwatchWidget.kt")
        val world = T.src(W + "ClocksWorldWidget.kt")
        val lays = layouts()
        layoutsRead = lays.size

        // ---------------------------------------------------------------- W1 card padding 16 / 14 / 12
        T.case("W1a rules: content lines 16 start/end, 14 top, 12 bottom; disc widgets' box 12 / 8 (a 40 dp disc sits 4 dp inside its 48 dp box)") {
            T.eq(intConst(rules, "PAD_TEXT"), 16, "PAD_TEXT")
            T.eq(intConst(rules, "PAD_TOP"), 14, "PAD_TOP")
            T.eq(intConst(rules, "PAD_BOTTOM"), 12, "PAD_BOTTOM")
            T.need(rules, "rules", "const val HIT_INSET = (BTN - DISC) / 2", "const val PAD = PAD_TEXT - HIT_INSET",
                "const val PAD_BOTTOM_DISC = PAD_BOTTOM - HIT_INSET", "const val TEXT_INSET = HIT_INSET",
                "fun padTop(", "fun padBottom(", "fun worldPadTop(", "fun worldPadBottom(", "fun worldInnerW(w: Int): Int = w - 2 * worldPadH(w)",
                "fun worldPadH(w: Int): Int = if (w <= 0 || w >= CELL_MIN_W + 2 * PAD_TEXT) PAD_TEXT else Math.max(8, (w - CELL_MIN_W) / 2)")
            // a narrow card's ROW layout gives way at the sides (box 6, gap 4) so the time keeps >= 55 dp beside one disc
            T.eq(intConst(rules, "PAD_TIGHT"), 6, "PAD_TIGHT")
            T.eq(intConst(rules, "TEXT_GAP_TIGHT"), 4, "TEXT_GAP_TIGHT")
            T.need(rules, "rules", "fun tight(w: Int): Boolean = w > 0 && rowTextW(innerW(w), 1) < TEXT_MIN_W",
                "fun rowInnerW(w: Int): Int = w - 2 * rowPad(w)", "rowButtons(w) >= 1", "TimerPlan(TimerMode.ROWS, kRows, rowButtons(w))",
                "val secondary = rowTextW(rowInnerW(w), 2, rowGap(w)) >= SW_TIME_MIN_W")
            T.never(rules, "rules", "fun padV(", "WORLD_PAD_H", "WORLD_PAD_V")
        }
        T.case("W1b clocks_wg_root: @android:id/background + clipToOutline, box padding 12 / 14 / 12 / 8 (the disc widgets' box)") {
            val r = lays["clocks_wg_root.xml"]
            T.need(r, "root", "android:id=\"@android:id/background\"", "android:clipToOutline=\"true\"", "android:src=\"@drawable/w_bg\"",
                "android:paddingStart=\"12dp\"", "android:paddingEnd=\"12dp\"", "android:paddingTop=\"14dp\"", "android:paddingBottom=\"8dp\"")
        }
        T.case("W1c ClocksWidgetViews.root sets the 1.1 padding on every build (disc widgets padTop / padBottom, World 16 / worldPad*)") {
            val b = T.body(views, "fun root(")
            T.need(b, "root()", "ClocksWidgetRules.padTop(", "ClocksWidgetRules.padBottom(", "ClocksWidgetRules.worldPadTop(",
                "ClocksWidgetRules.worldPadBottom(", "side: Int = if (world) ClocksWidgetRules.PAD_TEXT else ClocksWidgetRules.PAD",
                "val ph = Math.round(side * d)", "rv.setViewPadding(R.id.clocks_wg_box, ph, pt, ph, pb)")
            // every caller passes the side padding of its form: rows rowPad, tiles / column PAD, the World clock worldPadH
            T.need(timer, "timer", "side = if (asRows) ClocksWidgetRules.rowPad(w) else ClocksWidgetRules.PAD", "ClocksWidgetRules.rowInnerW(w)",
                "ClocksWidgetRules.rowTextW(iw, plan.buttons, gap)", "ClocksWidgetViews.marginStart(row, R.id.clocks_wg_t_btns, gap)")
            T.need(sw, "stopwatch", "side = if (column) ClocksWidgetRules.PAD else ClocksWidgetRules.rowPad(w)",
                "ClocksWidgetViews.marginStart(main, R.id.clocks_wg_sw_btns, ClocksWidgetRules.rowGap(w))")
            T.check(Regex("side = ClocksWidgetRules\\.worldPadH\\(w\\)").findAll(world ?: "").count() == 2) { "world: both root() calls pass worldPadH(w)" }
            T.never(b, "root()", "padV(", "if (v != ")
        }
        T.case("W1d widget builders use the 1.1 inner sizes (no 2 x PAD box)") {
            for ((n, s) in listOf("timer" to timer, "stopwatch" to sw, "world" to world)) {
                T.never(s, n, "2 * ClocksWidgetRules.PAD", "ClocksWidgetRules.WORLD_PAD")
                T.need(s, n, if (n == "world") "ClocksWidgetRules.worldInnerH(" else "ClocksWidgetRules.innerW(")
            }
            T.need(world, "world", "ClocksWidgetRules.worldInnerW(", "world = true")
            T.need(timer, "timer", "ClocksWidgetRules.innerH(", "ClocksWidgetRules.rowTextW(", "ClocksWidgetRules.chipW(")
        }

        // ---------------------------------------------------------------- W2 type tokens, no light face
        T.case("W2a every text view in a clocks_wg_* layout uses a 1.1 type token (W.T.Tk.* plain, W.TS.Tk.* in _sh)") {
            val bad = ArrayList<String>()
            for ((n, s) in lays) for (m in TEXT_TAG.findAll(s)) {
                textViews++
                val st = styleOf(m.value) ?: ""
                val sh = n.endsWith("_sh.xml")
                val ok = if (sh) st.startsWith("@style/W.TS.Tk.") else st.startsWith("@style/W.T.Tk.")
                if (!ok) bad += "$n ${attr(m.value, "id") ?: "?"} style=$st"
            }
            T.check(bad.isEmpty()) { "not a token: $bad" }
            T.check(textViews >= 40) { "only $textViews text views read" }
        }
        T.case("W2b no light face anywhere in the clocks widgets (sources + layouts)") {
            val all = T.resDir("../java/com/lulabs/wakelu/clocks/widget").filter { it.name.endsWith(".kt") }
            T.check(all.size >= 17) { "clocks/widget has ${all.size} .kt" }
            for (f in all) T.never(f.readText(), f.name, "LIGHT_NUM", "sans-serif-light")
            for ((n, s) in lays) T.never(s, n, "sans-serif-light", "@style/W.T.Big", "@style/W.TS.Big")
        }
        T.case("W2c times are measured with the regular tabular face; names with medium") {
            T.need(timer, "timer", "WidgetFit.REGULAR_NUM", "WidgetFit.MEDIUM")
            T.need(sw, "stopwatch", "WidgetFit.REGULAR_NUM")
            T.need(world, "world", "WidgetFit.REGULAR_NUM", "WidgetFit.MEDIUM")
        }
        T.case("W2d sizes per spec: timer 28-40 floor 22; stopwatch hero 40 / 28 (2x2) / 24 (1-row) floor 22; world row 24 floor 18, cells 22 at 1-row") {
            T.eq(floatConst(timer, "TIME_MAX_SP"), 40f, "timer TIME_MAX_SP")
            T.eq(floatConst(timer, "TIME_ROWS_SP"), 28f, "timer TIME_ROWS_SP")
            T.eq(floatConst(timer, "TIME_MIN_SP"), 22f, "timer TIME_MIN_SP")
            T.eq(floatConst(timer, "NAME_SP"), 14f, "timer NAME_SP")
            T.eq(floatConst(sw, "HERO_SP"), 40f, "sw HERO_SP")
            T.eq(floatConst(sw, "HERO_COLUMN_SP"), 28f, "sw HERO_COLUMN_SP")
            T.eq(floatConst(sw, "HERO_ONE_ROW_SP"), 24f, "sw HERO_ONE_ROW_SP")
            T.eq(floatConst(sw, "HERO_MIN_SP"), 22f, "sw HERO_MIN_SP")
            T.eq(floatConst(sw, "LINE_SP"), 13f, "sw LINE_SP")
            T.eq(floatConst(sw, "LAP_SP"), 12f, "sw LAP_SP")
            T.eq(floatConst(world, "ROW_TIME_SP"), 24f, "world ROW_TIME_SP")
            T.eq(floatConst(world, "CELL_TIME_ONE_ROW_SP"), 22f, "world CELL_TIME_ONE_ROW_SP")
            T.eq(floatConst(world, "TIME_MIN_SP"), 18f, "world TIME_MIN_SP")
            T.eq(floatConst(world, "CITY_SP"), 14f, "world CITY_SP")
            T.eq(floatConst(world, "CITY_ONE_ROW_SP"), 12f, "world CITY_ONE_ROW_SP")
            T.eq(floatConst(world, "DAY_SP"), 12f, "world DAY_SP")
        }

        // ---------------------------------------------------------------- W3 tabular numerals
        T.case("W3 every time / lap / chip-label view has tabular numerals (DisplayTime / RowTime tokens, or fontFeatureSettings tnum)") {
            val ids = Regex("""_(time|chrono|static|cs|lapchrono|lap_time|chip_label|chip_sub|line)"$""")
            val bad = ArrayList<String>()
            for ((n, s) in lays) for (m in TEXT_TAG.findAll(s)) {
                val id = attr(m.value, "id") ?: continue
                if (!ids.containsMatchIn("$id\"") && m.groupValues[1] == "TextView") continue
                val st = styleOf(m.value) ?: ""
                val tnum = st.contains("Tk.DisplayTime") || st.contains("Tk.RowTime") || attr(m.value, "fontFeatureSettings") == "tnum"
                if (!tnum) bad += "$n $id"
            }
            T.check(bad.isEmpty()) { "no tnum: $bad" }
        }

        // ---------------------------------------------------------------- W4 discs
        T.case("W4a disc: 48 dp hit box (no margin: boxes abut = 8 dp between 40 dp discs), 40 dp fill, 20 dp glyph") {
            val d = lays["clocks_wg_disc.xml"]
            T.need(d, "disc", "android:id=\"@+id/clocks_wg_disc_box\" android:layout_width=\"48dp\" android:layout_height=\"48dp\"",
                "android:id=\"@+id/clocks_wg_disc_fill\" android:layout_width=\"40dp\" android:layout_height=\"40dp\"",
                "android:id=\"@+id/clocks_wg_disc_icon\" android:layout_width=\"20dp\" android:layout_height=\"20dp\"")
            T.never(d, "disc", "layout_marginStart", "layout_marginEnd")
            T.eq(intConst(rules, "DISC"), 40, "DISC")
            T.eq(intConst(rules, "BTN"), 48, "BTN")
            T.eq(intConst(rules, "TEXT_GAP"), 8, "TEXT_GAP")
        }
        T.case("W4b the button strips start 8 dp after the text (row forms) and sit 8 dp under the time (column forms)") {
            for (n in listOf("clocks_wg_timer_row.xml", "clocks_wg_sw_row.xml"))
                T.need(lays[n], n, "android:id=\"@+id/${if (n.contains("timer")) "clocks_wg_t_btns" else "clocks_wg_sw_btns"}\"", "android:layout_marginStart=\"8dp\"")
            for (n in listOf("clocks_wg_timer_tile.xml", "clocks_wg_sw_col.xml")) T.need(lays[n], n, "android:layout_marginTop=\"8dp\"")
        }
        T.case("W4c no fixed colours on discs / chips: drawables are white shapes tinted by ClocksInk; no hex or w_auto_* in any clocks_wg layout") {
            for ((n, s) in lays) {
                T.never(s, n, "w_auto_", "clocks_wg_auto_tonal")
                T.check(!Regex("""(android:tint|android:textColor|android:background)="#""").containsMatchIn(s)) { "$n has a hex colour" }
            }
            val disc = T.res("drawable/clocks_wg_disc.xml"); val chip = T.res("drawable/clocks_wg_chip.xml")
            T.need(disc, "disc drawable", "android:shape=\"oval\"", "#FFFFFFFF")
            T.need(chip, "chip drawable", "android:radius=\"999dp\"", "#FFFFFFFF")
            T.need(views, "views", "ink.primary(d, R.id.clocks_wg_disc_fill, R.id.clocks_wg_disc_icon)", "ink.secondary(d, R.id.clocks_wg_disc_fill, R.id.clocks_wg_disc_icon)")
        }

        // ---------------------------------------------------------------- W5 roles
        T.case("W5a timer: paused time in text2 (ringing keeps accent, running text)") {
            T.need(timer, "timer", "t.phase == TimerPhase.PAUSED -> Ink.Role.TEXT2", "ink.text(rv, timeId, timeRole)")
        }
        T.case("W5b stopwatch: no accent anywhere (laps + split text2; the fastest lap in text, said by TalkBack)") {
            T.never(sw, "stopwatch", "Ink.Role.ACCENT")
            T.need(sw, "stopwatch", "if (best) Ink.Role.TEXT else Ink.Role.TEXT2", "R.string.clocks_wg_a_lap_best")
        }
        T.case("W5c world: the day line is text2 on every day (was accent when not today); city text") {
            T.need(world, "world", "ink.text(rv, R.id.clocks_wg_city_day, Ink.Role.TEXT2)")
            T.never(world, "world", "if (delta != 0) Ink.Role.ACCENT")
            T.need(T.body(world, "private fun oneLine("), "oneLine", "if (delta != 0) {")
        }

        // ---------------------------------------------------------------- W6 preset chips
        T.case("W6a chip: 48 dp hit cell, 32 dp tonal pill, 12 dp side padding, 13 medium label, sub line gone by default") {
            val c = lays["clocks_wg_chip.xml"]
            T.need(c, "chip", "android:id=\"@+id/clocks_wg_chip\"", "android:layout_height=\"48dp\"",
                "android:id=\"@+id/clocks_wg_chip_fill\" android:layout_width=\"match_parent\" android:layout_height=\"32dp\"",
                "android:paddingStart=\"12dp\"", "android:paddingEnd=\"12dp\"", "style=\"@style/W.T.Tk.Label\"")
            T.check(c != null && Regex("""android:id="@\+id/clocks_wg_chip_sub"[^>]*android:visibility="gone"""").containsMatchIn(c)) { "chip_sub not gone" }
            T.never(c, "chip", "android:layout_marginStart=\"6dp\"")
            T.need(lays["clocks_wg_chips_row.xml"], "chips_row", "android:layout_height=\"48dp\"")
            T.never(lays["clocks_wg_chips_row.xml"], "chips_row", "android:layout_marginTop=\"6dp\"")
        }
        T.case("W6b chip maths: label 13 sp, 24 dp padding, 6 dp between chips, pill 32 dp (44 dp only when a named preset's length line shows)") {
            T.eq(floatConst(timer, "CHIP_SP"), 13f, "CHIP_SP")
            T.eq(intConst(timer, "CHIP_PAD"), 24, "CHIP_PAD")
            // 6 dp between chips (each chip's 3 + 3 margins) is kept: 8 would change the fix1 m4 column counts (record)
            T.eq(intConst(rules, "CHIP_GAP"), 6, "CHIP_GAP")
            T.eq(intConst(rules, "CHIP_FILL_H"), 32, "CHIP_FILL_H")
            T.eq(intConst(rules, "CHIP_FILL_TALL_H"), 44, "CHIP_FILL_TALL_H")
            T.need(timer, "timer", "setViewLayoutHeight(R.id.clocks_wg_chip_fill,")
        }

        // ---------------------------------------------------------------- W7 previews
        T.case("W7a previewLayouts: card root, 1.1 padding, Wallpaper-colors resources only, 40 dp discs, samples from @string/wc11_pv_*") {
            for (n in PREVIEWS) {
                val s = lays[n]
                T.need(s, n, "android:id=\"@android:id/background\"", "android:clipToOutline=\"true\"", "@color/w_wall_card",
                    "android:paddingStart=\"16dp\"", "android:paddingEnd=\"16dp\"", "android:paddingTop=\"14dp\"",
                    "android:paddingBottom=\"12dp\"", "@string/wc11_pv_")
                if (!n.contains("world")) T.need(s, n, "android:layout_width=\"40dp\" android:layout_height=\"40dp\"",
                    "@color/w_wall_disc", "@color/w_wall_tonal", "android:layout_marginStart=\"8dp\"")
                // RemoteViews inflates only @RemoteView classes: no Space / View spacers in a preview
                T.never(s, n, "<Space", "<View ", "TextClock")
                T.never(s, n, "w_auto_", "_sh", "@string/clocks_wg_pv_", "44dp")
                if (s != null) {
                    val colours = Regex("""@color/([a-z0-9_]+)""").findAll(s).map { it.groupValues[1] }.toSet()
                    T.check(colours.all { it.startsWith("w_wall_") }) { "$n colours $colours" }
                    T.check(!Regex("""android:text="[^@]""").containsMatchIn(s)) { "$n has literal text" }
                }
            }
        }
        T.case("W7b previewImages: Wallpaper-colors resources, no hex") {
            for (n in PREVIEW_IMAGES) {
                val s = T.res("drawable/$n")
                T.need(s, n, "@color/w_wall_card")
                T.check(s != null && !Regex("""fillColor="#""").containsMatchIn(s)) { "$n has a hex fill" }
            }
        }
        T.case("W7c sample strings (EN + zh-TW): Pasta 8:14 / Tea 2:50 paused; Lap 4 · 2:32, 43:18; London 4:12 PM, Taipei 12:12 AM · Tomorrow") {
            val f = "strings_11wc.xml"
            val en = listOf("wc11_pv_t1" to "Pasta", "wc11_pv_t1_time" to "8:14", "wc11_pv_t2_line" to "Paused · Tea",
                "wc11_pv_t2_time" to "2:50", "wc11_pv_sw_line" to "Lap 4 · 2:32", "wc11_pv_sw_time" to "43:18",
                "wc11_pv_c1" to "London", "wc11_pv_c1_time" to "4:12", "wc11_pv_c1_day" to "Today · +8 h", "wc11_pv_c2" to "Taipei",
                "wc11_pv_c2_time" to "12:12", "wc11_pv_c2_day" to "Tomorrow · +16 h")
            for ((k, v) in en) T.eq(T.str("values", f, k), v, "en $k")
            // zh-TW: the app's own words (CityExtras 「台北」, U2 「快 N 小時」, clocks_wg_paused 「已暫停」, lap_fmt 「第 N 圈」)
            val zh = listOf("wc11_pv_t1" to "義大利麵", "wc11_pv_t2_line" to "已暫停 · 茶", "wc11_pv_sw_line" to "第 4 圈 · 2:32",
                "wc11_pv_c1" to "倫敦", "wc11_pv_c1_day" to "今天 · 快 8 小時", "wc11_pv_c2" to "台北", "wc11_pv_c2_day" to "明天 · 快 16 小時")
            for ((k, v) in zh) T.eq(T.str("values-zh-rTW", f, k), v, "zh $k")
            T.check(T.res("values-zh-rTW/$f")?.contains("臺北") == false) { "zh says 臺北 (the app says 台北)" }
            for (dir in listOf("values", "values-zh-rTW")) {
                val s = T.res("$dir/$f") ?: ""
                T.check(!Regex("""\bQ[A-Z]?\d""").containsMatchIn(s)) { "$dir/$f has a QA label" }
            }
        }
        T.case("W7d zh previews put 上午 / 下午 before the digits, en AM / PM after (pre / post strings, the 0.4 preview rule)") {
            val f = "strings_11wc.xml"
            T.eq(listOf("c1_mark_pre", "c1_mark_post", "c2_mark_pre", "c2_mark_post").map { T.str("values", f, "wc11_pv_$it") },
                listOf("\"\"", "\" PM\"", "\"\"", "\" AM\""), "en markers")
            T.eq(listOf("c1_mark_pre", "c1_mark_post", "c2_mark_pre", "c2_mark_post").map { T.str("values-zh-rTW", f, "wc11_pv_$it") },
                listOf("\"下午 \"", "\"\"", "\"上午 \"", "\"\""), "zh markers")
            val wl = lays["clocks_wg_world_preview.xml"]
            T.need(wl, "world preview", "@string/wc11_pv_c1_mark_pre", "@string/wc11_pv_c1_mark_post", "@string/wc11_pv_c2_mark_pre", "@string/wc11_pv_c2_mark_post")
        }

        // ---------------------------------------------------------------- W8 _sh parity
        T.case("W8 every _sh layout = its source with @style/W.T. -> @style/W.TS. (generated header aside)") {
            val bad = ArrayList<String>()
            for ((n, s) in lays) {
                if (!n.endsWith("_sh.xml")) continue
                val src = lays[n.removeSuffix("_sh.xml") + ".xml"]
                if (src == null) { bad += "$n: no source"; continue }
                shPairs++
                val want = src.replace("@style/W.T.", "@style/W.TS.")
                val got = s.lines().filterNot { it.startsWith("<!-- GENERATED by ") }.joinToString("\n")
                if (want != got) bad += n
                T.check(s.lines().getOrNull(1)?.contains("GENERATED by gen_shadow_wc.py") == true) { "$n header" }
            }
            T.check(bad.isEmpty()) { "drift: $bad" }
            T.check(shPairs >= 9) { "only $shPairs _sh pairs" }
            // every text-bearing part has its copy (previews, the root, disc, chip, rows of tinted fills excepted)
            val noSh = setOf("clocks_wg_root.xml", "clocks_wg_disc.xml", "clocks_wg_chip.xml", "clocks_wg_chips_row.xml", "clocks_wg_hbox.xml") + PREVIEWS
            for ((n, s) in lays) if (!n.endsWith("_sh.xml") && n !in noSh && TEXT_TAG.containsMatchIn(s))
                T.check(lays.containsKey(n.removeSuffix(".xml") + "_sh.xml")) { "$n has text but no _sh" }
        }

        // ---------------------------------------------------------------- W9 whole or absent
        T.case("W9a timer: state text first (\"Paused · Tea\", \"Time's up · Tea\"), whole or absent; only the user label may be cut") {
            T.need(timer, "timer", "private fun stateFirst(", "TimerPhase.PAUSED -> stateFirst(", "TimerPhase.RINGING -> stateFirst(",
                "ClocksWidgetViews.whole(ctx, tags, nameSp, WidgetFit.MEDIUM, textW - moreW)")
            T.need(T.body(views, "fun whole("), "whole()", "return null")
        }
        T.case("W9b stopwatch: the lap line is measured whole (\"Lap 4 · 8:88:88\") and dropped whole, never ellipsized") {
            T.need(sw, "stopwatch", "val lapFits =", "plan.smallLine && lineFits")
            for (n in listOf("clocks_wg_sw_row.xml", "clocks_wg_sw_col.xml")) {
                val m = lays[n]?.let { Regex("""<Chronometer android:id="@\+id/clocks_wg_sw_lapchrono"[^>]*>""").find(it)?.value }
                T.check(m != null && m.contains("android:ellipsize=\"none\"")) { "$n lapchrono: $m" }
            }
        }
        T.case("W9d world: a one-row widget (h < 120: Samsung 1-row 90-105) gets the 1x1 / 1-row form (two-line cells, city 12 text2, time 22) and 4x1 cells side by side") {
            T.eq(intConst(rules, "ONE_ROW_MAX_H"), 120, "ONE_ROW_MAX_H")
            T.need(rules, "rules", "fun oneRow(h: Int): Boolean = h in 1 until ONE_ROW_MAX_H", "val three = !oneRow && r3 >= 1",
                "(rows.count == cells.count && !(one && cells.count >= 2))")
            T.need(world, "world", "val small = ClocksWidgetRules.oneRow(h) || cellH <= ONE_ROW_CELL_H", "if (small) cityRole = Ink.Role.TEXT2",
                "small -> CELL_TIME_ONE_ROW_SP")
        }
        T.case("W9c world: the day line picked whole (long -> short) or hidden, never cut; only the city may be cut") {
            T.need(world, "world", "ClocksWidgetViews.whole(ctx, dayLines, daySp, WidgetFit.REGULAR, textW)",
                "ClocksWidgetViews.whole(ctx, dayLines, daySp, WidgetFit.REGULAR, wDp)", "ClocksWidgetViews.show(rv, R.id.clocks_wg_city_day, dayText != null)")
            T.never(world, "world", "WidgetFit.pick(ctx, dayLines")
        }

        // ---------------------------------------------------------------- W10 strings_11wc
        T.case("W10 strings_11wc.xml: EN = zh names, all wc11_*, none translatable=false, none empty") {
            val names = { dir: String -> Regex("""<(?:string|plurals) name="([^"]+)"([^>]*)>([^<]*)<""").findAll(T.res("$dir/strings_11wc.xml") ?: "").toList() }
            val en = names("values"); val zh = names("values-zh-rTW")
            T.check(en.size >= 15) { "en has ${en.size}" }
            T.eq(en.map { it.groupValues[1] }.toSet(), zh.map { it.groupValues[1] }.toSet(), "en = zh names")
            for (m in en + zh) {
                T.check(m.groupValues[1].startsWith("wc11_")) { "name ${m.groupValues[1]}" }
                T.check(!m.groupValues[2].contains("translatable")) { "${m.groupValues[1]} translatable attr" }
            }
        }

        // ---------------------------------------------------------------- W11 icons
        T.case("W11 lane A icons used by WC (ic_w11_timer, ic_w11_world): one white evenOdd path, not mirrored; used in the widgets") {
            for (n in listOf("ic_w11_timer", "ic_w11_world")) {
                val s = T.res("drawable/$n.xml")
                T.need(s, n, "android:fillColor=\"#FFFFFFFF\"", "android:fillType=\"evenOdd\"", "android:autoMirrored=\"false\"")
                T.check(s != null && Regex("<path").findAll(s).count() == 1) { "$n paths" }
            }
            T.need(lays["clocks_wg_header.xml"], "header", "@drawable/ic_w11_timer")
            T.need(lays["clocks_wg_empty.xml"], "empty", "@drawable/ic_w11_world")
        }
    }
}
