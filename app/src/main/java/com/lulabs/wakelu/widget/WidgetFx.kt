package com.lulabs.wakelu.widget

/*
 * 1.0 lane FXW: the PURE parts of the 1.0 widget fixes — no android.* and no measuring here (callers pass the dp they
 * measured with WidgetFit, in the launcher's real font), so App2Test (group fxw-pure) checks them on the JVM against
 * the compiled app classes. Public on purpose (App2Test is another module), like WidgetRules.
 */
object WidgetFx {
    // ---- FIND-2 (QA-EMU-vc16): the per-app language on a widget redraw ----------------------------------------------

    /** FIND-2: the locale list a widget is drawn in = the app's own per-app languages ([appTags], LocaleManager on
     *  API 33+, comma-separated BCP 47; "" = none set, "follow the system") FIRST, then the process configuration's
     *  list ([configTags]) without repeats — the list Android itself gives an activity of the app (vc16 logged
     *  "zh-Hant-TW,en-US" with a screen alive), so the result is the same whether or not a Wakelu screen is alive.
     *  vc16 FIND-2: with no screen alive the process configuration was the system list alone ("en-US") and a font
     *  change redrew the widgets in English. No app languages -> [configTags] unchanged. */
    fun mergeLocales(appTags: String, configTags: String): String {
        val app = split(appTags)
        if (app.isEmpty()) return configTags
        val out = LinkedHashMap<String, String>()   // lower-case tag -> tag as given (first spelling wins)
        for (t in app + split(configTags)) out.putIfAbsent(t.lowercase(), t)
        return out.values.joinToString(",")
    }

    private fun split(tags: String): List<String> = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    // ---- FIND-3 + NIT-C (QA-EMU-vc16): the Next 2x1's bottom line inside the rounded card ---------------------------

    /** FIND-3 / NIT-C: how far (dp) from the top or bottom edge a card corner of radius [r] still cuts at [x] dp in
     *  from the side edge (a quarter circle: r - sqrt(r^2 - (r - x)^2)); 0 from x >= r on, or with no radius. */
    fun cornerH(r: Float, x: Float): Float {
        if (r <= 0f || x >= r) return 0f
        val dx = (r - Math.max(0f, x)).toDouble()
        return (r - Math.sqrt(Math.max(0.0, r.toDouble() * r - dx * dx))).toFloat()
    }

    /** FIND-3 / NIT-C: the ink of a vertically centred two-line block in a card [h] dp tall with corners of radius [r]
     *  (capped at h / 2, as the card's rounded outline caps it): a top row [topH] dp tall, [gap] dp, then a line
     *  [lineH] dp tall — all three measured, so air = (h - topH - gap - lineH) / 2 above and below. [ink] = the gaps
     *  (dp) between that line's box bottom and the lowest ink of its FIRST glyph, of the whole line and of its LAST
     *  glyph, plus [topInk] between the top row's box top and the highest ink of ITS first glyph. True when no air
     *  is negative and every one of those inks stays inside the card: the first glyphs at [startX] dp from the left
     *  edge (top and bottom corner there), the line's body from [midX] on (and at least [edgeMin] off the flat bottom
     *  edge), its last glyph ending [endX] dp from the right edge.
     *  vc16 FIND-3 (zh 2.0, 124 x 63 dp, the internal notes): time row 66 px + 2 + 「3小時後」 58 px = the
     *  card's 126 px -> no air; the "3" (bottom ~4.8 dp above its box bottom) sat in the corner's 7.1 dp at x = 10 dp
     *  and was cut. NIT-C (en 2.0): "in 3h 29m" ended 9 dp from the right edge, where the corner is 8 dp tall; its
     *  "m" sat ~5.9 dp up and touched the curve. zh 1.3 / 1.5 and en 1.3 / 1.5 (5.5 / 4 / 6.25 dp of air, measured)
     *  pass as drawn. */
    fun subLineClear(h: Float, topH: Float, gap: Float, lineH: Float, topInk: Float, inkFirst: Float, inkAll: Float,
                     inkLast: Float, startX: Float, midX: Float, endX: Float, r: Float, edgeMin: Float): Boolean {
        val air = (h - topH - gap - lineH) / 2f
        if (air < 0f) return false
        val rr = Math.min(r, h / 2f)
        val corner = cornerH(rr, startX)
        return air + topInk >= corner && air + inkFirst >= corner &&
            air + inkAll >= Math.max(edgeMin, cornerH(rr, midX)) && air + inkLast >= cornerH(rr, endX)
    }

    /** The largest size in [minSp, maxSp] (0.5 sp steps, from [maxSp] down) at which [fits] holds, else null. */
    fun largestSp(maxSp: Float, minSp: Float, fits: (Float) -> Boolean): Float? {
        var s = maxSp
        while (s >= minSp - 0.001f) {
            if (fits(s)) return s
            s -= 0.5f
        }
        return null
    }

    // ---- NIT-D (QA-EMU-vc16) + 0.2 OBS-3 (QA-EMU-14b): never a bare "Paused" -------------------------------------

    /** NIT-D: a paused alarm's state forms, longest first, every one saying until when: [full] "Paused until
     *  tomorrow" / 「暫停至明天」 ("Paused until Sun, Nov 22"), [date] "Paused until Nov 22" / 「暫停至11月22日」,
     *  [weekday] "Paused until Tue" / 「暫停至週二」 (within a week), [resumes] "Resumes Tue" / 「週二恢復」 — then
     *  "" (WidgetCues.dropsWhenCut): where none of them fits whole a row shows no state rather than a bare
     *  "Paused" / 「已暫停」, which reads like an alarm that won't ring at all (0.2 OBS-3). Repeats dropped. */
    fun pauseForms(full: String, date: String, weekday: String, resumes: String): List<String> =
        listOf(full, date, weekday, resumes).filter { it.isNotEmpty() }.distinct() + ""

    /** R-F18 N5 (behavioural): the [forms] of a paused alarm that already name the day of its ring on [ring] — all
     *  of its non-empty forms once NIT-D left no bare one — when the pause ends ON that day
     *  (WidgetRules.pauseNamesRingDay) and the alarm is [on]; else none (the widgets then put the ring's day first). */
    fun dayNamed(forms: List<String>, pausedUntil: java.time.LocalDate?, ring: java.time.LocalDate?, on: Boolean): List<String> =
        if (on && WidgetRules.pauseNamesRingDay(pausedUntil, ring)) forms.filter { it.isNotEmpty() } else emptyList()
}
