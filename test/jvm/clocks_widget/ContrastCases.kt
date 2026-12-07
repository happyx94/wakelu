package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.widget.ClocksWidgetContrast as C
import java.io.File

/* WCAG 2.x contrast of every rendered text / icon pair in every palette (>= 4.5:1), the colour constants vs the base +
 * lane-W colour resources, and the table written to <results>/contrast.txt. */
object ContrastCases {
    val table = StringBuilder()
    var minRatio = 99.0
    var pairsChecked = 0

    private fun colors(f: File): Map<String, String> {
        if (!f.isFile) return emptyMap()
        val re = Regex("<color name=\"([^\"]+)\">([^<]+)</color>")
        return re.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2].trim().uppercase() }
    }

    fun run(root: File) {
        T.check("contrast.white-black-21", Math.abs(C.ratio(0xFFFFFFFF.toInt(), 0xFF000000.toInt()) - 21.0) < 1e-9)
        T.check("contrast.same-1", Math.abs(C.ratio(0xFF777777.toInt(), 0xFF777777.toInt()) - 1.0) < 1e-9)
        T.check("contrast.symmetric", C.ratio(C.LIGHT_TEXT2, C.LIGHT_BG) == C.ratio(C.LIGHT_BG, C.LIGHT_TEXT2))
        val pals = C.palettes()
        T.eq("contrast.palette-count", pals.size, 8)
        table.append("| Palette | ").append(C.pairs(pals[0]).joinToString(" | ") { it.what }).append(" |\n")
        table.append("|---|").append(C.pairs(pals[0]).joinToString("") { "---|" }).append('\n')
        for (p in pals) {
            val pairs = C.pairs(p)
            val low = pairs.filter { it.ratio < C.MIN_TEXT }
            pairsChecked += pairs.size
            for (q in pairs) minRatio = Math.min(minRatio, q.ratio)
            T.check("contrast.${p.name.replace(' ', '-')}.all-ge-4.5", low.isEmpty()) {
                low.joinToString { "${it.what} ${C.hex(it.fg)} on ${C.hex(it.bg)} = ${"%.2f".format(it.ratio)}" }
            }
            table.append("| ${p.name} (bg ${C.hex(p.bg)}) | ").append(pairs.joinToString(" | ") { "%.2f".format(it.ratio) }).append(" |\n")
        }
        // the constants are the resources the widget really draws (1.1: values/colors_widget_11.xml w_day_* / w_night_*,
        // the 1.0 w_light_* / w_dark_* and clocks_wg_*_tonal names now alias them)
        val res = File(root, "app/src/main/res")
        val base = colors(File(res, "values/colors_widget.xml"))
        val r11 = colors(File(res, "values/colors_widget_11.xml"))
        val n11 = colors(File(res, "values-night/colors_widget_11.xml"))
        val mine = colors(File(res, "values/colors_clocks_wg.xml"))
        fun hx(c: Int) = "#FF" + C.hex(c).drop(1)
        val roles = listOf("card", "text", "text2", "accent", "disc", "on_disc", "tonal", "on_tonal")
        T.eq("contrast.res.day", roles.map { r11["w_day_$it"] },
            listOf(C.LIGHT_BG, C.LIGHT_TEXT, C.LIGHT_TEXT2, C.LIGHT_ACCENT, C.LIGHT_DISC, C.LIGHT_ON_DISC, C.LIGHT_TONAL, C.LIGHT_ON_TONAL).map { hx(it) })
        T.eq("contrast.res.night", roles.map { r11["w_night_$it"] },
            listOf(C.DARK_BG, C.DARK_TEXT, C.DARK_TEXT2, C.DARK_ACCENT, C.DARK_DISC, C.DARK_ON_DISC, C.DARK_TONAL, C.DARK_ON_TONAL).map { hx(it) })
        T.eq("contrast.res.light-alias", listOf("w_light_bg", "w_light_text", "w_light_text2", "w_light_accent").map { base[it] },
            listOf("card", "text", "text2", "accent").map { "@COLOR/W_DAY_" + it.uppercase() })
        T.eq("contrast.res.dark-alias", listOf("w_dark_bg", "w_dark_text", "w_dark_text2", "w_dark_accent").map { base[it] },
            listOf("card", "text", "text2", "accent").map { "@COLOR/W_NIGHT_" + it.uppercase() })
        T.eq("contrast.res.tonal-alias", listOf("clocks_wg_light_tonal", "clocks_wg_dark_tonal", "clocks_wg_auto_tonal", "clocks_wg_wall_tonal").map { mine[it] },
            listOf("@COLOR/W_DAY_TONAL", "@COLOR/W_NIGHT_TONAL", "@COLOR/W_AUTO_TONAL", "@COLOR/W_WALL_TONAL"))
        T.eq("contrast.res.auto-tonal-day-night", r11["w_auto_tonal"] to n11["w_auto_tonal"],
            "@COLOR/W_DAY_TONAL" to "@COLOR/W_NIGHT_TONAL")
        T.eq("contrast.res.wall-tonal-day-night", r11["w_wall_tonal"] to n11["w_wall_tonal"],
            "@COLOR/W_WALL_D_TONAL" to "@COLOR/W_WALL_N_TONAL")
        T.eq("contrast.res.wall-tonal-tones", r11["w_wall_d_tonal"] to r11["w_wall_n_tonal"],
            "@ANDROID:COLOR/SYSTEM_ACCENT2_100" to "@ANDROID:COLOR/SYSTEM_ACCENT2_700")
        T.eq("contrast.res.wall-disc-tones", listOf("w_wall_d_disc", "w_wall_d_on_disc", "w_wall_n_disc", "w_wall_n_on_disc").map { r11[it] },
            listOf("@ANDROID:COLOR/SYSTEM_ACCENT1_600", "@ANDROID:COLOR/SYSTEM_ACCENT1_0", "@ANDROID:COLOR/SYSTEM_ACCENT1_200", "@ANDROID:COLOR/SYSTEM_ACCENT1_800"))
        T.check("contrast.res.no-night-clocks-file", !File(res, "values-night/colors_clocks_wg.xml").exists())
    }
}
