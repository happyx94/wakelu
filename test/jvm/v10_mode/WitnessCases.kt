package com.lulabs.wakelu.test.v10mode

/*
 * Wakelu 1.1 lane M, spec §c.5 (source + resource witnesses; -Dwakelu.root). The behaviour is in ModeCases; these
 * pin the wiring a later merge could drop: both widget-settings screens and the in-app gallery go through the ONE
 * index <-> mode map (widget/WidgetColorModes), the pin fallbacks, the strings in both languages, and the backup rules
 * that make "no key" the real restore path.
 */
object WitnessCases {
    private const val DESC = "m11_color_wakelu_desc"

    fun run() {
        T.case("W1 Widgets.kt: only the colorMode default changed (WidgetOptions(transparency = 0, colorMode = 3, showAll = true))") {
            val s = T.src("widget/Widgets.kt")
            T.need(s, "Widgets.kt", "val colorMode: Int = 3,")
            val sig = Regex("""data class WidgetOptions\(\s*(?:/\*\*.*?\*/\s*)?val transparency: Int = 0,\s*(?:/\*\*.*?\*/\s*)?val colorMode: Int = 3,\s*(?:/\*\*.*?\*/\s*)?val showAll: Boolean = true,\s*\)""",
                RegexOption.DOT_MATCHES_ALL)
            T.check(s != null && sig.containsMatchIn(s)) { "WidgetOptions is not (transparency: Int = 0, colorMode: Int = 3, showAll: Boolean = true)" }
        }
        T.case("W2 read fallbacks: c_<id> and clocks_w_c_<id> default to WidgetOptions().colorMode (no literal 0 left)") {
            val p = T.src("widget/WidgetPrefs.kt"); val k = T.src("clocks/widget/ClocksWidgetKind.kt")
            T.need(p, "WidgetPrefs.kt", "getInt(\"c_\$widgetId\", WidgetOptions().colorMode)")
            T.never(p, "WidgetPrefs.kt", "getInt(\"c_\$widgetId\", 0)")
            T.need(k, "ClocksWidgetKind.kt", "getInt(\"clocks_w_c_\$id\", WidgetOptions().colorMode)")
            T.never(k, "ClocksWidgetKind.kt", "getInt(\"clocks_w_c_\$id\", 0)")
        }
        T.case("W3 pin: the mode rides in the pin intent and is stored on pin; a missing extra = the default (not 0)") {
            val a = T.src("widget/WidgetPinImpl.kt"); val b = T.src("clocks/widget/ClocksWidgetPin.kt")
            T.need(a, "WidgetPinImpl.kt", "putExtra(X_C, opts.colorMode)", "getIntExtra(X_C, WidgetOptions().colorMode)", "WidgetPrefs.put(ctx, id, o)")
            T.need(b, "ClocksWidgetPin.kt", "putExtra(X_C, opts.colorMode)", "getIntExtra(X_C, WidgetOptions().colorMode)", "ClocksWidgetPrefs.putOpts(ctx, id,")
            T.never(a, "WidgetPinImpl.kt", "getIntExtra(X_C, 0)"); T.never(b, "ClocksWidgetPin.kt", "getIntExtra(X_C, 0)")
        }
        T.case("W4 WidgetConfigUi.colorGroup: radios in WidgetColorModes order, Wakelu with its sub-line, pick = stored mode") {
            val s = T.src("widget/WidgetConfigUi.kt")
            val g = T.body(s, "fun colorGroup(")
            T.need(g, "colorGroup", "WidgetColorModes.ORDER", "WidgetColorModes.indexOf(mode)", "WidgetColorModes.modeAt(",
                "WidgetColorModes.WAKELU) R.string.w_cfg_auto_sub", "group.check(", "setOnCheckedChangeListener")
            // check before the listener, so building the screen never fires a pick
            if (g != null) T.check(g.indexOf("group.check(") in 0 until g.indexOf("setOnCheckedChangeListener")) { "group.check after the listener" }
            val t = T.body(s, "fun colorTitle(")
            T.need(t, "colorTitle", "WidgetColorModes.WALLPAPER -> R.string.w_cfg_wall", "WidgetColorModes.WAKELU -> R.string.w_cfg_auto",
                "WidgetColorModes.LIGHT -> R.string.w_cfg_light", "R.string.w_cfg_dark")
        }
        T.case("W5 both widget-settings screens use colorGroup with the stored mode; no index-as-mode left") {
            for (rel in listOf("widget/WidgetConfigActivity.kt", "clocks/widget/ClocksWidgetConfigActivity.kt")) {
                val s = T.src(rel)
                val c = T.body(s, "private fun colorCard()")
                T.need(c, "$rel colorCard", "WidgetConfigUi.colorGroup(this, opts.colorMode)", "opts.copy(colorMode = m)")
                T.never(c, "$rel colorCard", "ids.indexOf", "ids[opts.colorMode", "R.string.w_cfg_auto,")
                T.need(s, rel, "getInt(\"c\", WidgetOptions().colorMode)")
                T.never(s, rel, "getInt(\"c\", 0)")
            }
        }
        T.case("W6 gallery chips: WidgetColorModes order + labels per mode, preselect = indexOf(stored), pick = modeAt(i), Wakelu description") {
            val s = T.src("ui/WidgetGalleryActivity.kt")
            val r = T.body(s, "private fun refresh()")
            T.need(r, "gallery refresh", "WidgetColorModes.ORDER", "WidgetColorModes.indexOf(opts.colorMode)",
                "opts.copy(colorMode = WidgetColorModes.modeAt(i))", "R.string.$DESC")
            T.never(r, "gallery refresh", "opts.copy(colorMode = i)", "opts.colorMode.coerceIn(0, 3)")
            val l = T.body(s, "private fun colorLabel(")
            T.need(l, "gallery colorLabel", "WidgetColorModes.WALLPAPER -> R.string.w_cfg_wall", "WidgetColorModes.WAKELU -> R.string.gallery_color_auto",
                "WidgetColorModes.LIGHT -> R.string.gallery_color_light", "R.string.gallery_color_dark")
        }
        T.case("W7 onRestored (base + clocks) copies old -> new, then drops the old ids") {
            val a = T.body(T.src("widget/WidgetProviders.kt"), "override fun onRestored(")
            val b = T.body(T.src("clocks/widget/ClocksWidgetProviders.kt"), "override fun onRestored(")
            T.need(a, "WidgetProviders.onRestored", "WidgetPrefs.copy(ctx, oldIds[i], newIds[i])", "WidgetPrefs.remove(ctx, oldIds)")
            T.need(b, "ClocksWidgetProviders.onRestored", "ClocksWidgetPrefs.copy(ctx, oldIds[i], newIds[i])", "ClocksWidgetPrefs.remove(ctx, oldIds)")
        }
        T.case("W8 backup rules include only wakelu-store.json, so a restored widget id arrives with no keys (reads 3)") {
            for (f in listOf("xml/data_extraction_rules.xml", "xml/backup_rules.xml")) {
                val x = T.res(f)
                if (x == null) { T.fail("$f missing"); continue }
                val inc = Regex("<include [^>]*path=\"([^\"]+)\"").findAll(x).map { it.groupValues[1] }.toSet()
                T.eq(inc, setOf("wakelu-store.json"), "$f include paths")
                T.check(!x.contains("sharedpref")) { "$f mentions a sharedpref domain" }
            }
        }
        T.case("W9 strings: \"Wakelu\" / 「晨曦」 for mode 0 (config + gallery), sub-line kept, Light / Dark unchanged") {
            T.eq(listOf(T.str("values", "strings_widget.xml", "w_cfg_auto"), T.str("values", "strings.xml", "gallery_color_auto")),
                listOf<String?>("Wakelu", "Wakelu"), "EN w_cfg_auto / gallery_color_auto")
            T.eq(listOf(T.str("values-zh-rTW", "strings_widget.xml", "w_cfg_auto"), T.str("values-zh-rTW", "strings.xml", "gallery_color_auto")),
                listOf<String?>("晨曦", "晨曦"), "zh w_cfg_auto / gallery_color_auto")
            T.eq(listOf(T.str("values", "strings_widget.xml", "w_cfg_auto_sub"), T.str("values-zh-rTW", "strings_widget.xml", "w_cfg_auto_sub")),
                listOf<String?>("Follows dark mode", "跟隨深色模式"), "w_cfg_auto_sub EN / zh")
            T.eq(listOf("w_cfg_light", "w_cfg_dark").map { T.str("values", "strings_widget.xml", it) } +
                listOf("w_cfg_light", "w_cfg_dark").map { T.str("values-zh-rTW", "strings_widget.xml", it) },
                listOf<String?>("Light", "Dark", "淺色", "深色"), "config Light / Dark")
            T.eq(listOf("gallery_color_light", "gallery_color_dark").map { T.str("values", "strings.xml", it) } +
                listOf("gallery_color_light", "gallery_color_dark").map { T.str("values-zh-rTW", "strings.xml", it) },
                listOf<String?>("Light", "Dark", "淺色", "深色"), "gallery Light / Dark")
            T.eq(listOf(T.str("values", "strings_widget.xml", "w_cfg_text_auto"), T.str("values-zh-rTW", "strings_widget.xml", "w_cfg_text_auto")),
                listOf<String?>("Auto", "自動"), "see-through Text color Auto (a different choice) unchanged")
        }
        T.case("W10 strings: one wallpaper wording, 「桌布顏色」 (EN \"Wallpaper colors\"); no 「桌布色彩」 anywhere in zh-TW") {
            T.eq(listOf(T.str("values", "strings_widget.xml", "w_cfg_wall"), T.str("values", "strings.xml", "gallery_color_wallpaper")),
                listOf<String?>("Wallpaper colors", "Wallpaper colors"), "EN wallpaper strings")
            T.eq(listOf(T.str("values-zh-rTW", "strings_widget.xml", "w_cfg_wall"), T.str("values-zh-rTW", "strings.xml", "gallery_color_wallpaper")),
                listOf<String?>("桌布顏色", "桌布顏色"), "zh wallpaper strings")
            val zh = java.io.File(T.root, "app/src/main/res/values-zh-rTW").listFiles() ?: emptyArray()
            T.eq(zh.filter { it.readText().contains("桌布色彩") }.map { it.name }, emptyList<String>(), "zh files with 「桌布色彩」")
        }
        T.case("W11 strings_11mode.xml (EN + zh-TW): the Wakelu chip's TalkBack text, same names in both") {
            fun names(dir: String) = T.res("$dir/strings_11mode.xml")?.let { x ->
                Regex("<(?:string|plurals|string-array) name=\"([^\"]+)\"").findAll(x).map { it.groupValues[1] }.toList() }
            T.eq(names("values"), listOf(DESC), "EN names")
            T.eq(names("values-zh-rTW"), listOf(DESC), "zh names")
            T.eq(T.str("values", "strings_11mode.xml", DESC), "Wakelu, follows dark mode", "EN $DESC")
            T.eq(T.str("values-zh-rTW", "strings_11mode.xml", DESC), "晨曦，跟隨深色模式", "zh $DESC")
        }
    }
}
