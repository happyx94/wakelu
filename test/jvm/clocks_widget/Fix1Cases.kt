package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules as R
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules.OffKey
import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CuratedCities
import java.io.File
import java.util.Locale

/*
 * Lane W review-fix wave 1 (fix lane F2), Nov 10 2026: R2-M2 (one zh Lap word), R2-M4 (compact zh hours), R2-M5 (the
 * widget writes offsets with lane U2's own World-tab strings), R2-S1 / S2 / S8 (string consistency), R2-S10 (country
 * when two chosen cities share a name) and R1-N6 (the boundary alarm goes to the non-exported receiver).
 *
 * The pure harness can't load Android resources, so the string checks parse the tree's XML files (lane W's AND lane
 * U2's / U1's, the real templates the phone formats) and format them with java.util.Formatter the way getString does.
 */
object Fix1Cases {
    var offsetsChecked = 0
    var countrySets = 0

    private val STR = Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private val PH = Regex("%(\\d+)\\$[-0-9]*[sdf]")

    /** name -> text as getString returns it (outer quotes, \' \" and the XML entities resolved). */
    private fun load(f: File): Map<String, String> {
        if (!f.isFile) return emptyMap()
        return STR.findAll(f.readText()).associate { m ->
            var v = m.groupValues[2]
            if (v.length >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length - 1)
            v = v.replace("\\'", "'").replace("\\\"", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            m.groupValues[1] to v
        }
    }

    private fun fmt(t: String?, vararg a: Any): String = if (t == null) "<missing>" else String.format(Locale.ROOT, t, *a)

    fun run(root: File) {
        val res = File(root, "app/src/main/res")
        val en = load(File(res, "values/strings_clocks_wg.xml"))
        val zh = load(File(res, "values-zh-rTW/strings_clocks_wg.xml"))
        val u2en = load(File(res, "values/strings_clocks_u2.xml"))
        val u2zh = load(File(res, "values-zh-rTW/strings_clocks_u2.xml"))
        val u1zh = load(File(res, "values-zh-rTW/strings_clocks_u1.xml"))
        T.check("fix1.files", en.isNotEmpty() && zh.isNotEmpty() && u2en.isNotEmpty() && u2zh.isNotEmpty()) {
            "en=${en.size} zh=${zh.size} u2en=${u2en.size} u2zh=${u2zh.size}"
        }
        lap(en, zh, u1zh)
        compactHours(en, zh)
        offsets(en, zh, u2en, u2zh)
        consistency(en, zh, u2zh)
        country(en, zh)
        boundary(root)
    }

    // ------------------------------------------------------------------------------------------ R2-M2
    private fun lap(en: Map<String, String>, zh: Map<String, String>, u1zh: Map<String, String>) {
        T.eq("fix1.m2.lap-button", zh["clocks_wg_a_sw_lap"], "分圈")
        T.eq("fix1.m2.sw-desc", zh["clocks_wg_sw_desc"], "碼錶，可開始、暫停及分圈。")
        T.check("fix1.m2.no-計圈-anywhere-in-W", zh.values.none { it.contains("計圈") }) { zh.filterValues { it.contains("計圈") }.keys.toString() }
        // the in-app Lap button (lane U1, 分圈 per R2-M2) and the widget's say the same word
        T.eq("fix1.m2.same-as-u1-lap", zh["clocks_wg_a_sw_lap"], u1zh["clocks_u1_lap"])
        T.eq("fix1.m2.en-unchanged", en["clocks_wg_a_sw_lap"], "Lap")
    }

    // ------------------------------------------------------------------------------------------ R2-M4
    private fun compactHours(en: Map<String, String>, zh: Map<String, String>) {
        T.eq("fix1.m4.hm-x", zh["clocks_wg_len_hm_x"], "%1\$d小時%2\$d分")
        T.eq("fix1.m4.hm-x-renders", fmt(zh["clocks_wg_len_hm_x"], 1, 30), "1小時30分")
        // no zh length template says a bare 時 (= o'clock): every hour unit is 小時
        val lens = zh.filterKeys { it.startsWith("clocks_wg_len_") }
        T.check("fix1.m4.no-bare-時", lens.isNotEmpty() && lens.values.none { Regex("(?<!小)時").containsMatchIn(it) }) { lens.toString() }
        // the default presets (1/3/5/10/15/30 min, unnamed) never use an hours template: their chips are unchanged
        T.check("fix1.m4.defaults-no-hours", Presets.DEFAULTS.all { R.parts(it.lengthMs).h == 0L && it.name.isBlank() })
        // fit maths re-check. The widget measures the real label (WidgetFit.width) and sizes the columns from the widest
        // COMPACT label (ClocksTimerWidget.presets minW = width + CHIP_PAD). Model at the chip's size, font scale 1.0:
        // CJK 1.0 em (Noto Sans CJK), Roboto tabular digit 0.5615 em, space 0.2476 em, other 0.6 em.
        // 1.1 lane WC (§e.5 chips: `label` 13 sp medium, 12 dp side padding -> CHIP_PAD 24; 1.0: 15 sp + 16): the
        // widths move [72, 87, 63] -> [72, 85, 65] and every plan below is unchanged (chips share R.chipsW = w - 32).
        fun est(t: String, sp: Float): Double = t.sumOf { c ->
            when {
                Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN -> 1.0
                c.isDigit() -> 0.5615
                c == ' ' -> 0.2476
                else -> 0.6
            }
        } * sp
        fun minW(label: String): Int = Math.max(R.BTN, Math.ceil(est(label, 13f)).toInt() + 24)
        val oldZh = minW("1時30分")
        val newZh = minW(fmt(zh["clocks_wg_len_hm_x"], 1, 30))
        val enW = minW(fmt(en["clocks_wg_len_hm_x"], 1, 30))
        T.eq("fix1.m4.model-widths", listOf(oldZh, newZh, enW), listOf(72, 85, 65))
        // the price, stated: a zh 4x2 (260 x 135) whose presets include an UNNAMED 1 h 30 min one shows 2 chip columns
        // (3 presets + "+") instead of 3 (5 + "+"); EN keeps 3; default presets keep 4 (all six + "+").
        T.eq("fix1.m4.4x2-zh-1h30", R.presetPlan(260, 135, 6, newZh).toString(), "2x2 chips=3 +")
        T.eq("fix1.m4.4x2-zh-1h30-before", R.presetPlan(260, 135, 6, oldZh).toString(), "2x3 chips=5 +")
        T.eq("fix1.m4.4x2-en-1h30", R.presetPlan(260, 135, 6, enW).toString(), "2x3 chips=5 +")
        val defW = Presets.DEFAULTS.maxOf { minW(fmt(zh["clocks_wg_len_m_x"], R.parts(it.lengthMs).m)) }
        T.eq("fix1.m4.4x2-zh-defaults", R.presetPlan(260, 135, 6, defW).toString(), "2x4 chips=6 +")
        // and every plan still fits whole at the new widths (all sizes 40..420 dp, 4 dp steps)
        var bad = 0
        for (cmw in intArrayOf(newZh, minW(fmt(zh["clocks_wg_len_hm_x"], 99, 59)), enW)) {
            var w = 40
            while (w <= 420) {
                var h = 40
                while (h <= 420) {
                    val p = R.presetPlan(w, h, 6, cmw)
                    val chipW = R.chipW(w, p.cols)
                    if (p.cols > 1 && chipW < cmw) bad++
                    h += 4
                }
                w += 4
            }
        }
        T.eq("fix1.m4.grid-chips-fit-new-widths", bad, 0)
    }

    // ------------------------------------------------------------------------------------------ R2-M5
    private fun offsets(en: Map<String, String>, zh: Map<String, String>, u2en: Map<String, String>, u2zh: Map<String, String>) {
        T.eq("fix1.m5.form.examples", listOf(1020, -210, 30, -45, 0, 345, -600, 60, -1).map { R.offsetText(it)?.toString() },
            listOf("AHEAD_H[17]", "BEHIND_HM[3, 30]", "AHEAD_M[30]", "BEHIND_M[45]", null, "AHEAD_HM[5, 45]", "BEHIND_H[10]",
                "AHEAD_H[1]", "BEHIND_M[1]"))
        T.test("fix1.m5.form.int-min-safe") { R.offsetText(Int.MIN_VALUE)?.key == OffKey.BEHIND_HM }
        // oracle: lane U2's WorldText.offsetShort choice (abs / 60, abs % 60; m == 0 -> _h, h == 0 -> _m, else _hm)
        var diff = 0
        for (off in -26 * 60..26 * 60) {
            offsetsChecked++
            val got = R.offsetText(off)
            if (off == 0) { if (got != null) diff++; continue }
            val abs = Math.abs(off); val h = abs / 60; val m = abs % 60
            val dir = if (off > 0) "AHEAD" else "BEHIND"
            val want = when { m == 0 -> "${dir}_H[$h]"; h == 0 -> "${dir}_M[$m]"; else -> "${dir}_HM[$h, $m]" }
            if (got?.toString() != want) diff++
        }
        T.eq("fix1.m5.form.oracle-u2-rule", diff, 0)
        // every key is a real U2 string in both languages, with exactly the placeholders its arguments fill
        for (k in OffKey.values()) {
            val n = if (k.name.endsWith("_HM")) 2 else 1
            val want = (1..n).map { "%$it\$d" }
            T.check("fix1.m5.u2-res.${k.name}", u2en.containsKey(k.res) && u2zh.containsKey(k.res) &&
                PH.findAll(u2en[k.res]!!).map { it.value }.toList() == want && PH.findAll(u2zh[k.res]!!).map { it.value }.toList() == want) {
                "${k.res}: en=${u2en[k.res]} zh=${u2zh[k.res]}"
            }
        }
        fun long(t: Map<String, String>, off: Int): String {
            val o = R.offsetText(off) ?: return "<none>"
            return fmt(t[o.key.res], *o.args.toTypedArray())
        }
        T.eq("fix1.m5.en", listOf(1020, -210, 30, -480).map { long(u2en, it) }, listOf("+17 h", "\u22123 h 30 min", "+30 min", "\u22128 h"))
        T.eq("fix1.m5.zh", listOf(1020, -210, 30, -480).map { long(u2zh, it) }, listOf("快 17 小時", "慢 3 小時 30 分", "快 30 分", "慢 8 小時"))
        // the old W-only long templates (kept: names are never removed) now read like the tab too
        T.eq("fix1.m5.en-off_h", fmt(en["clocks_wg_off_h"], "+", 17), long(u2en, 1020))
        T.eq("fix1.m5.en-off_hm", fmt(en["clocks_wg_off_hm"], "\u2212", 3, 30), long(u2en, -210))
        // the compact one-line form is unchanged
        T.eq("fix1.m5.compact", listOf(fmt(en["clocks_wg_off_hx"], "+", 15), fmt(zh["clocks_wg_off_hx"], "+", 15),
            fmt(en["clocks_wg_off_x"], "\u2212", 3, 30)), listOf("+15h", "+15小時", "\u22123:30"))
        // gallery previews = exactly what the widget draws: day word + join + the tab's offset
        val pv = listOf(Triple("c1", "clocks_wg_day_p1", 17 * 60), Triple("c2", "clocks_wg_day_0", 8 * 60), Triple("c3", "clocks_wg_day_0", 3 * 60))
        for ((t, name) in listOf(en to "en", zh to "zh")) {
            val u2 = if (name == "en") u2en else u2zh
            T.eq("fix1.m5.previews.$name", pv.map { (c, _, _) -> t["clocks_wg_pv_${c}_day"] },
                pv.map { (_, day, off) -> fmt(t["clocks_wg_join"], t[day] ?: "?", long(u2, off)) })
        }
        T.eq("fix1.m5.previews.literal", listOf("c1", "c2", "c3").flatMap { listOf(en["clocks_wg_pv_${it}_day"], zh["clocks_wg_pv_${it}_day"]) },
            listOf("Tomorrow · +17 h", "明天 · 快 17 小時", "Today · +8 h", "今天 · 快 8 小時", "Today · +3 h", "今天 · 快 3 小時"))
    }

    // ------------------------------------------------------------------------------------------ R2-S1 / S2 / S8
    private fun consistency(en: Map<String, String>, zh: Map<String, String>, u2zh: Map<String, String>) {
        T.eq("fix1.s1.left", zh["clocks_wg_a_left"], "還剩 %1\$s")
        T.eq("fix1.s1.same", zh["clocks_wg_a_same"], "與本地時間相同")
        T.eq("fix1.s1.same-as-u2", zh["clocks_wg_a_same"], u2zh["clocks_w_sp_same"])
        T.eq("fix1.s2.timer-desc", zh["clocks_wg_timer_desc"], "顯示進行中的計時器，可暫停或停止；點一下預設計時即可開始。")   // 1.0 FXU N5: 點一下 for taps
        T.check("fix1.s2.timer-desc-start-kept", zh["clocks_wg_timer_desc"]?.startsWith("顯示進行中的計時器，可暫停或停止；") == true)
        T.eq("fix1.s8.len", listOf(en["clocks_wg_len_h"], en["clocks_wg_len_hm"]), listOf("%1\$d h", "%1\$d h %2\$d min"))
        T.check("fix1.s8.no-hr", en.values.none { Regex("\\bhr\\b").containsMatchIn(it) }) { en.filterValues { Regex("\\bhr\\b").containsMatchIn(it) }.keys.toString() }
        // compact forms stay the h / m / s family of the long ones ("1h 30m", "1m 30s")
        T.eq("fix1.s8.compact", listOf("s", "m", "ms", "h", "hm").map { en["clocks_wg_len_${it}_x"] },
            listOf("%1\$ds", "%1\$dm", "%1\$dm %2\$ds", "%1\$dh", "%1\$dh %2\$dm"))
    }

    // ------------------------------------------------------------------------------------------ R2-S10
    private fun country(en: Map<String, String>, zh: Map<String, String>) {
        T.eq("fix1.s10.zh-pair", R.showCountry(listOf("聖地牙哥", "東京", "聖地牙哥"), listOf("美國", "日本", "智利")), listOf(true, false, true))
        T.eq("fix1.s10.en-distinct", R.showCountry(listOf("San Diego", "Santiago"), listOf("United States", "Chile")), listOf(false, false))
        T.eq("fix1.s10.trim-case", R.showCountry(listOf("Paris ", "paris", "Rome"), listOf("France", "United States", "Italy")), listOf(true, true, false))
        T.eq("fix1.s10.blank-or-self-country", R.showCountry(listOf("A", "A", "Singapore", "Singapore"), listOf("", "X", "Singapore", "Y")),
            listOf(false, true, false, true))
        T.eq("fix1.s10.short-country-list", R.showCountry(listOf("A", "A"), listOf("X")), listOf(true, false))
        T.eq("fix1.s10.single-and-empty", R.showCountry(listOf("東京"), listOf("日本")) to R.showCountry(emptyList(), emptyList()),
            listOf(false) to emptyList<Boolean>())
        // the real collision: E2's curated San Diego and the tz exemplar Santiago are both 聖地牙哥 in zh (R2 Q1)
        val sd = CuratedCities.CITIES.firstOrNull { it.slug == "san-diego" }
        T.eq("fix1.s10.e2-san-diego-zh", sd?.zh, "聖地牙哥")
        val sdE = CityEntry("c:san-diego", "America/Los_Angeles", mapOf(CityEntry.EN to listOf("San Diego"), CityEntry.ZH to listOf(sd?.zh ?: "")),
            mapOf(CityEntry.EN to "United States", CityEntry.ZH to "美國"), "US", 78)
        val stE = CityEntry("tz:America/Santiago", "America/Santiago", mapOf(CityEntry.EN to listOf("Santiago"), CityEntry.ZH to listOf("聖地牙哥")),
            mapOf(CityEntry.EN to "Chile", CityEntry.ZH to "智利"), "CL", 80)
        val set = listOf(sdE, stE)
        val zhNames = set.map { it.name(CityEntry.ZH) }
        val zhCountries = set.map { it.countryName(CityEntry.ZH) }
        val zhLabels = R.showCountry(zhNames, zhCountries).mapIndexed { i, s -> if (s) fmt(zh["clocks_wg_city_country"], zhNames[i], zhCountries[i]) else zhNames[i] }
        T.eq("fix1.s10.zh-labels", zhLabels, listOf("聖地牙哥（美國）", "聖地牙哥（智利）"))
        val enNames = set.map { it.name(CityEntry.EN) }
        T.eq("fix1.s10.en-labels-unchanged", R.showCountry(enNames, set.map { it.countryName(CityEntry.EN) }), listOf(false, false))
        T.eq("fix1.s10.templates", listOf(en["clocks_wg_city_country"], zh["clocks_wg_city_country"]), listOf("%1\$s (%2\$s)", "%1\$s（%2\$s）"))
        T.eq("fix1.s10.en-render", fmt(en["clocks_wg_city_country"], "Portland", "United States"), "Portland (United States)")
        // TalkBack keeps its pre-fix1 words ("Tokyo, Japan" / 「東京（日本）」) under the new name clocks_wg_a_where
        T.eq("fix1.s10.spoken-where", listOf(en["clocks_wg_a_where"], zh["clocks_wg_a_where"]), listOf("%1\$s, %2\$s", "%1\$s（%2\$s）"))
        // property vs a brute-force oracle: 3000 random sets of 0..6 cities over a small name pool (seeded)
        val pool = listOf("聖地牙哥", "Santiago", "santiago ", "東京", "", "Paris", "PARIS", "A")
        val cpool = listOf("", "智利", "美國", "Paris", "A", "France")
        val rnd = java.util.Random(0xF2)
        var bad = 0
        for (i in 0 until 3000) {
            val n = rnd.nextInt(7)
            val names = (0 until n).map { pool[rnd.nextInt(pool.size)] }
            val cs = (0 until n - (if (n > 0 && rnd.nextInt(5) == 0) 1 else 0)).map { cpool[rnd.nextInt(cpool.size)] }
            val got = R.showCountry(names, cs)
            val want = names.indices.map { a ->
                val key = names[a].trim().lowercase(Locale.ROOT)
                val c = cs.getOrNull(a)?.trim().orEmpty()
                key.isNotEmpty() && names.indices.any { b -> b != a && names[b].trim().lowercase(Locale.ROOT) == key } &&
                    c.isNotEmpty() && c.lowercase(Locale.ROOT) != key
            }
            countrySets++
            if (got != want) bad++
        }
        T.eq("fix1.s10.property-3000", bad, 0)
    }

    // ------------------------------------------------------------------------------------------ R1-N6
    private fun boundary(root: File) {
        val j = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/widget")
        val intents = File(j, "ClocksWidgetIntents.kt").let { if (it.isFile) it.readText() else "" }
        val bFun = intents.substringAfter("fun boundary(", "").substringBefore("\n    fun ")
        T.check("fix1.n6.pi-to-action-receiver", bFun.contains("ComponentName(ctx, ClocksWidgetActionReceiver::class.java)") &&
            !bFun.contains("ClocksWidgetSystemReceiver") && bFun.contains("rc(ClocksWidgetRules.RC_BOUNDARY)")) { bFun.take(400) }
        val prov = File(j, "ClocksWidgetProviders.kt").let { if (it.isFile) it.readText() else "" }
        val sys = prov.substringAfter("class ClocksWidgetSystemReceiver", "")
        val act = prov.substringAfter("class ClocksWidgetActionReceiver", "").substringBefore("class ClocksWidgetSystemReceiver")
        T.check("fix1.n6.system-receiver-no-boundary", sys.isNotEmpty() && !sys.contains("ACTION_BOUNDARY")) { sys.take(400) }
        T.check("fix1.n6.action-receiver-handles-boundary", act.contains("action == ClocksWidgetIntents.ACTION_BOUNDARY")) { act.take(400) }
        val m = File(root, "app/src/main/AndroidManifest.xml").let { if (it.isFile) it.readText() else "" }
        val actTag = Regex("<receiver android:name=\"\\.clocks\\.widget\\.ClocksWidgetActionReceiver\"[^>]*>").find(m)?.value ?: ""
        T.check("fix1.n6.action-receiver-not-exported", actTag.contains("android:exported=\"false\"")) { actTag }
        val sysBlock = m.substringAfter("android:name=\".clocks.widget.ClocksWidgetSystemReceiver\"", "").substringBefore("</receiver>")
        val actions = Regex("<action android:name=\"([^\"]+)\"").findAll(sysBlock).map { it.groupValues[1] }.toSet()
        T.eq("fix1.n6.system-receiver-protected-only", actions, setOf("android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.BOOT_COMPLETED", "android.intent.action.MY_PACKAGE_REPLACED", "android.intent.action.TIME_SET",
            "android.intent.action.TIMEZONE_CHANGED", "android.intent.action.LOCALE_CHANGED"))
        T.eq("fix1.n6.rc-boundary-unchanged", R.rc(R.RC_BOUNDARY), 0x3000_0106)
    }
}
