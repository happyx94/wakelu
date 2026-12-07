package com.lulabs.wakelu.test.clocks.widget

import java.io.File
import java.util.Locale

/*
 * 1.0 lane FXA — P2-N11 (also QB-EMU NIT-4): the zh World widget's compact offset said 「+17小時」 while the app and the
 * widget's own long form say 「快 17 小時」, and one-line rows dropped 「今天」 independently (「聖保羅 · +5小時」 next to
 * 「東京 · 今天 · +17小時」). Fix: the compact sign is a localized word (strings_10fxa: "+" / "−", 快 / 慢); a one-line
 * row never shows "Today" (a day word there always means another day). Strings checked as getString returns them; the
 * row candidates are re-derived from ClocksWorldWidget.oneLine's source.
 */
object V10FxaWidgetCases {
    private val STR = Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private fun load(f: File): Map<String, String> = if (!f.isFile) emptyMap() else
        STR.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    private fun fmt(t: String?, vararg a: Any): String = if (t == null) "<missing>" else String.format(Locale.ROOT, t, *a)

    fun run(root: File) {
        val res = File(root, "app/src/main/res")
        val en = load(File(res, "values/strings_clocks_wg.xml")) + load(File(res, "values/strings_10fxa.xml"))
        val zh = load(File(res, "values-zh-rTW/strings_clocks_wg.xml")) + load(File(res, "values-zh-rTW/strings_10fxa.xml"))
        // compact = template(sign word, h[, m]) exactly as ClocksWidgetText.offset(short = true) builds it
        fun compact(t: Map<String, String>, off: Int): String {
            val sign = t[if (off < 0) "clocks_10fxa_sign_behind" else "clocks_10fxa_sign_ahead"] ?: "?"
            val a = Math.abs(off); val h = a / 60; val m = a % 60
            return if (m == 0) fmt(t["clocks_wg_off_hx"], sign, h) else fmt(t["clocks_wg_off_x"], sign, h, m)
        }
        T.eq("v10fxa.n11.en-compact-unchanged", listOf(900, -210, 1020, -480).map { compact(en, it) }, listOf("+15h", "\u22123:30", "+17h", "\u22128h"))
        T.eq("v10fxa.n11.zh-compact-words", listOf(900, -210, 1020, -480).map { compact(zh, it) }, listOf("快15小時", "慢3:30", "快17小時", "慢8小時"))
        T.check("v10fxa.n11.zh-no-plus-sign", listOf(1020, 300, -180).none { compact(zh, it).contains('+') || compact(zh, it).contains('\u2212') })

        // wiring: offset(short) reads the sign words; oneLine never adds the day word for delta == 0
        val j = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/widget")
        val wt = File(j, "ClocksWidgetText.kt").readText()
        T.check("v10fxa.n11.offset-sign-from-strings",
            wt.contains("val s = ctx.getString(if (sign < 0) R.string.clocks_10fxa_sign_behind else R.string.clocks_10fxa_sign_ahead)") &&
                !wt.contains("val s = if (sign < 0) \"\\u2212\" else \"+\""))
        val ww = File(j, "ClocksWorldWidget.kt").readText()
        val i = ww.indexOf("private fun oneLine(")
        val body = if (i < 0) "" else ww.substring(i, ww.indexOf("\n    }", i).let { if (it < 0) ww.length else it })
        T.check("v10fxa.n11.oneLine-today-never-shown", body.contains("if (delta != 0) {") &&
            body.contains("} else if (offShort != null) one.add(ClocksWidgetText.join(ctx, name, offShort))") &&
            body.contains("one.add(ClocksWidgetText.join(ctx, name, ClocksWidgetText.join(ctx, day, offShort)))") &&
            body.contains("one.add(ClocksWidgetText.join(ctx, name, day))") && body.indexOf("if (delta != 0) {") in 0 until body.indexOf("join(ctx, day")) { body }
        // model of the candidate lists (same order as the source): today rows = [name · off, name]; other days keep the day
        fun cands(name: String, day: String, delta: Int, off: String?): List<String> {
            val one = ArrayList<String>()
            if (delta != 0) { if (off != null) one.add("$name · $day · $off"); one.add("$name · $day") }
            else if (off != null) one.add("$name · $off")
            one.add(name); return one
        }
        val rows = listOf(cands("聖保羅", "今天", 0, compact(zh, 300)), cands("東京", "今天", 0, compact(zh, 1020)), cands("雪梨", "明天", 1, compact(zh, 1140)))
        T.check("v10fxa.n11.today-rows-same-shape", rows.take(2).all { r -> r.none { it.contains("今天") } } && rows[2].first().contains("明天")) { rows.toString() }
        T.eq("v10fxa.n11.pin-sao-paulo-tokyo", listOf(rows[0].first(), rows[1].first()), listOf("聖保羅 · 快5小時", "東京 · 快17小時"))
    }
}
