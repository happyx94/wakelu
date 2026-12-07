package com.lulabs.wakelu.clocks.widget

/*
 * Wakelu 0.4 "Clocks", lane W; 1.1 lane T: the colour pairs the clocks widgets draw, as plain data for the JVM
 * contrast test (test/jvm/clocks_widget, which also checks these constants against the XML). PURE KOTLIN.
 *  - Text outside a button (names, times, day lines, "Time's up") uses the base roles through Ink: text / text2 /
 *    accent on the card, and above 10 % transparency the base see-through rule (black or white + the _sh shadow
 *    layouts), measured by the base contrast tool (the internal notes) and unchanged here.
 *  - Buttons are OPAQUE 48 dp discs / chips whose colours never depend on transparency or the wallpaper:
 *      primary disc (Start / Pause / Resume / Stop) = the 1.1 `disc` fill + `on_disc` glyph;
 *      secondary disc + preset chips (Lap / Reset / +1 min / "+") = `tonal` fill + `on_tonal` glyph / label / length
 *      (tokens.json tonal_rule: only on_tonal on tonal).
 *  - 1.1 palettes = tokens.json: Wakelu day / night hexes (w_day_* / w_night_*, colors_widget_11.xml)
 *    and the Wallpaper tones (w_wall_d_* / w_wall_n_*: system_* resources). Like the base tool, two synthesized
 *    Material You palettes (Lab hue 255 blue, 70 amber; Material tone = L*) stand in for the dynamic one.
 */
object ClocksWidgetContrast {
    const val MIN_TEXT = 4.5

    // 1.1 Wakelu palette (tokens.json themes.wakelu; values/colors_widget_11.xml w_day_* / w_night_*)
    const val LIGHT_BG = 0xFFFBF8F3.toInt()
    const val LIGHT_TEXT = 0xFF1B1D26.toInt()
    const val LIGHT_TEXT2 = 0xFF50566A.toInt()
    const val LIGHT_ACCENT = 0xFF6A4413.toInt()
    const val LIGHT_DISC = 0xFF1E2A4D.toInt()
    const val LIGHT_ON_DISC = 0xFFFFB04A.toInt()
    const val LIGHT_TONAL = 0xFFE8EAF2.toInt()
    const val LIGHT_ON_TONAL = 0xFF1B1D26.toInt()
    const val DARK_BG = 0xFF1A2136.toInt()
    const val DARK_TEXT = 0xFFF4F1EA.toInt()
    const val DARK_TEXT2 = 0xFFB7BDCF.toInt()
    const val DARK_ACCENT = 0xFFF5C98B.toInt()
    const val DARK_DISC = 0xFFFFB04A.toInt()
    const val DARK_ON_DISC = 0xFF1A2136.toInt()
    const val DARK_TONAL = 0xFF2B3450.toInt()
    const val DARK_ON_TONAL = 0xFFE4E7F1.toInt()
    /** Wallpaper tonal fill = system_accent2_100 (day, tone 90) / system_accent2_700 (night, tone 30). */
    const val WALL_TONAL_DAY_TONE = 90.0
    const val WALL_TONAL_NIGHT_TONE = 30.0

    class Palette(val name: String, val bg: Int, val text: Int, val text2: Int, val accent: Int,
                  val disc: Int, val onDisc: Int, val tonal: Int, val onTonal: Int)

    class Pair(val what: String, val fg: Int, val bg: Int) {
        val ratio: Double get() = ratio(fg, bg)
    }

    val LIGHT = Palette("Light", LIGHT_BG, LIGHT_TEXT, LIGHT_TEXT2, LIGHT_ACCENT, LIGHT_DISC, LIGHT_ON_DISC, LIGHT_TONAL, LIGHT_ON_TONAL)
    val DARK = Palette("Dark", DARK_BG, DARK_TEXT, DARK_TEXT2, DARK_ACCENT, DARK_DISC, DARK_ON_DISC, DARK_TONAL, DARK_ON_TONAL)

    /** Material You sample palette (wallpaper colours mode, tokens.json themes.wallpaper): card A2 95 / 20, text N1
     *  10 / 95, text2 N2 30 / 80, accent A1 30 / 80, disc A1 40 / 80, on_disc A1 100 / 20, tonal A2 90 / 30, on_tonal
     *  A2 10 / 90. Chroma: N1 4, N2 8, A1 36 (the 1.0 sample chromas), A2 16 (1.1, new). */
    fun wall(sample: String, hue: Double, night: Boolean): Palette {
        fun n1(t: Double) = lab(t, 4.0, hue)
        fun n2(t: Double) = lab(t, 8.0, hue)
        fun a2(t: Double) = lab(t, 16.0, hue)
        fun a1(t: Double) = lab(t, 36.0, hue)
        return if (!night) Palette("Wallpaper $sample day", a2(95.0), n1(10.0), n2(30.0), a1(30.0), a1(40.0), a1(100.0),
            a2(WALL_TONAL_DAY_TONE), a2(10.0))
        else Palette("Wallpaper $sample night", a2(20.0), n1(95.0), n2(80.0), a1(80.0), a1(80.0), a1(20.0),
            a2(WALL_TONAL_NIGHT_TONE), a2(90.0))
    }

    /** Every palette a clocks widget can draw: Light, Dark, Auto (= Light by day, Dark at night), Wallpaper x 2
     *  samples x day/night. */
    fun palettes(): List<Palette> = listOf(
        LIGHT, DARK,
        Palette("Auto day", LIGHT_BG, LIGHT_TEXT, LIGHT_TEXT2, LIGHT_ACCENT, LIGHT_DISC, LIGHT_ON_DISC, LIGHT_TONAL, LIGHT_ON_TONAL),
        Palette("Auto night", DARK_BG, DARK_TEXT, DARK_TEXT2, DARK_ACCENT, DARK_DISC, DARK_ON_DISC, DARK_TONAL, DARK_ON_TONAL),
        wall("blue", 255.0, false), wall("blue", 255.0, true), wall("amber", 70.0, false), wall("amber", 70.0, true),
    )

    /** The rendered text / icon pairs of one palette (opaque card; >= 4.5:1 required for every one). */
    fun pairs(p: Palette): List<Pair> = listOf(
        Pair("text on card (names, times)", p.text, p.bg),
        Pair("text2 on card (day line, Paused, laps)", p.text2, p.bg),
        Pair("accent on card (Time's up)", p.accent, p.bg),
        Pair("glyph on primary disc (on_disc on disc)", p.onDisc, p.disc),
        Pair("glyph / label / length on tonal disc + chip (on_tonal on tonal)", p.onTonal, p.tonal),
    )

    fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    fun ratio(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05)
    }

    /** CIELAB (L* = Material tone, chroma [c], hue [hDeg]) -> opaque sRGB; same maths as the base contrast.py. */
    fun lab(l: Double, c: Double, hDeg: Double): Int {
        val a = c * Math.cos(Math.toRadians(hDeg)); val b = c * Math.sin(Math.toRadians(hDeg))
        val fy = (l + 16) / 116; val fx = fy + a / 500; val fz = fy - b / 200
        fun finv(t: Double): Double = if (t * t * t > 0.008856) t * t * t else (t - 16.0 / 116) / 7.787
        val x = 0.95047 * finv(fx); val y = finv(fy); val z = 1.08883 * finv(fz)
        val r = 3.2406 * x - 1.5372 * y - 0.4986 * z
        val g = -0.9689 * x + 1.8758 * y + 0.0415 * z
        val bb = 0.0557 * x - 0.2040 * y + 1.0570 * z
        fun enc(v: Double): Int {
            val cl = Math.min(1.0, Math.max(0.0, v))
            return Math.round(255 * (if (cl <= 0.0031308) 12.92 * cl else 1.055 * Math.pow(cl, 1 / 2.4) - 0.055)).toInt()
        }
        return (0xFF shl 24) or (enc(r) shl 16) or (enc(g) shl 8) or enc(bb)
    }

    fun hex(c: Int): String = String.format(java.util.Locale.ROOT, "#%06X", c and 0xFFFFFF)
}
