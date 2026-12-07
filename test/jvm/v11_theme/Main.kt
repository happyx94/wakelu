package com.lulabs.wakelu.test.v11theme

import java.io.File
import java.security.MessageDigest

/*
 * Wakelu 1.1 lane T: the widget THEME foundation against the design tokens (tokens.json, copied beside
 * this file with its sha256 pinned below). PURE KOTLIN: reads the tree's res/ XML and sources (-Dwakelu.root).
 *   R  every w_<mode>_<role> resource = tokens.json (fixed hex exact; dynamic = the token's @android:color/system_* res;
 *      auto / wall follow values / values-night), the 1.0 alias names map onto them, the retired switch colours are gone
 *   C  every tokens.json pair measured FROM THE RESOURCES (a drifted XML value fails here): fixed hex WCAG ratio; dynamic
 *      tone pairs nominal AND drifted 5 tones (contrast_11.py's rule); the t10 composites over black / white; the warn
 *      badge on the dynamic card. Counts mirror contrast_11.py (62 opaque + 72 composite pairs).
 *   S  the 1.1 switch drawables (spec b.5 geometry from tokens.switch) + the locked picture + the layouts' aliases
 *   K  source witnesses: Ink roles + helpers + the resource-swap switch, WidgetPalette's generated Roles, ClocksInk's
 *      tonal rule, WidgetFit faces, the W.T.Tk.* type styles (spec b.2 + amendment C1), sans-serif-light retired.
 * Writes <results>/summary.txt + contrast.txt. Exit 1 on any failure.
 */
// 1.1 UX-S3 (tokens amendment C5, Nov 12 2026): accent / disc / on_disc day + accent / disc night changed; db7f585a… was the C1–C4 copy
const val TOKENS_SHA = "1a568faafb6f178e67b70d6dee2b1c12eedce8faf91fd2b1df359970e5a1aa47"  // sha256 of tokens.json after the Wakelu rename (not a secret) gitleaks:allow

val ROLES = listOf("card", "text", "text2", "accent", "disc", "on_disc", "container", "on_container", "container2", "pill_disc",
    "pill_icon", "tonal", "on_tonal", "sw_on_track", "sw_on_thumb", "sw_off_fill", "sw_off_outline", "sw_off_thumb",
    "warn", "warn_bg", "divider")
val MODES = listOf("auto", "day", "night", "wall", "wall_d", "wall_n")
/** Resource suffix -> Material tone (tokens.json meta.tone_note). */
val SUFFIX_TONE = mapOf(0 to 100, 10 to 99, 50 to 95, 100 to 90, 200 to 80, 300 to 70, 400 to 60, 500 to 50, 600 to 40,
    700 to 30, 800 to 20, 900 to 10, 1000 to 0)

var pass = 0; var fail = 0
val failures = ArrayList<String>()
val report = StringBuilder()
fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
    if (ok) pass++ else { fail++; failures.add("$name ${detail()}") ; println("FAIL $name ${detail()}") }
}
fun <T> eq(name: String, got: T, want: T) = check(name, got == want) { "got=$got want=$want" }

lateinit var ROOT: File
lateinit var RES: File

// ---------------------------------------------------------------- resources
fun colorsIn(dir: String): Map<String, String> {
    val m = LinkedHashMap<String, String>()
    val re = Regex("<color name=\"([^\"]+)\">\\s*([^<\\s]+)\\s*</color>")
    (File(RES, dir).listFiles() ?: emptyArray()).filter { it.name.endsWith(".xml") }.sortedBy { it.name }
        .forEach { f -> re.findAll(f.readText()).forEach { m[it.groupValues[1]] = it.groupValues[2] } }
    return m
}
val DAYC by lazy { colorsIn("values") }
val NIGHTC by lazy { DAYC + colorsIn("values-night") }
fun raw(night: Boolean, name: String): String? = (if (night) NIGHTC else DAYC)[name]
/** Follows @color/ refs (night falls back to values), returns the final value (#AARRGGBB or @android:color/...). */
fun resolve(night: Boolean, name: String, depth: Int = 0): String? {
    if (depth > 6) return null
    val v = raw(night, name) ?: return null
    return if (v.startsWith("@color/")) resolve(night, v.removePrefix("@color/"), depth + 1) else v
}
fun hexArgb(h: String): String { val s = h.removePrefix("#").uppercase(); return "#" + (if (s.length == 6) "FF$s" else s) }

// ---------------------------------------------------------------- colour maths (WCAG 2.x, tone <-> Y as contrast_11.py)
fun lin(c: Int): Double { val s = c / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
fun yRgb(r: Int, g: Int, b: Int) = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
fun rgbOf(h: String): IntArray { val s = hexArgb(h).drop(3); return intArrayOf(s.substring(0, 2).toInt(16), s.substring(2, 4).toInt(16), s.substring(4, 6).toInt(16)) }
fun yHex(h: String): Double { val c = rgbOf(h); return yRgb(c[0], c[1], c[2]) }
fun yTone(t0: Double): Double { val t = Math.max(0.0, Math.min(100.0, t0)); return if (t > 8) Math.pow((t + 16) / 116, 3.0) else t / 903.3 }
fun toneY(y: Double): Double = if (y > 0.008856) 116 * Math.cbrt(y) - 16 else 903.3 * y
fun ratioY(a: Double, b: Double): Double = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
fun greyOfTone(t: Double): IntArray {
    val y = yTone(t); val c = if (y <= 0.0031308) 12.92 * y else 1.055 * Math.pow(y, 1 / 2.4) - 0.055
    val v = Math.round(255 * c).toInt(); return intArrayOf(v, v, v)
}
fun blend(top: IntArray, bot: IntArray, a: Double) = IntArray(3) { Math.round(top[it] * a + bot[it] * (1 - a)).toInt() }
/** "@android:color/system_accent1_600" -> 40.0 */
fun toneOfRes(v: String): Double? = Regex("@android:color/system_(?:neutral[12]|accent[123])_(\\d+)").matchEntire(v)
    ?.let { SUFFIX_TONE[it.groupValues[1].toInt()]?.toDouble() }

fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build-jvm/v10-wtheme/results" }); out.mkdirs()
    ROOT = File(System.getProperty("wakelu.root") ?: args.getOrElse(1) { "." }).absoluteFile
    RES = File(ROOT, "app/src/main/res")
    val tf = File(ROOT, "test/jvm/v11_theme/tokens.json")
    eq("tokens.copy-sha256 (= tokens.json incl. amendment C2)", sha256(tf), TOKENS_SHA)
    val tok = Json.parse(tf.readText())
    val t0 = System.currentTimeMillis()
    resourceCases(tok)
    val (opaque, comp) = contrastCases(tok)
    switchCases(tok)
    sourceCases(tok)
    val sum = listOf("V11 THEME pass=$pass fail=$fail", "CONTRAST opaque=$opaque composite=$comp",
        "ms=${System.currentTimeMillis() - t0}") + failures.map { "FAIL $it" }
    File(out, "summary.txt").writeText(sum.joinToString("\n") + "\n")
    File(out, "contrast.txt").writeText(report.toString())
    sum.forEach { println(it) }
    if (fail > 0) System.exit(1)
}

// ---------------------------------------------------------------- R: resources = tokens
fun resourceCases(tok: Any?) {
    val th = tok.o("themes"); val db = th.o("wakelu"); val wp = th.o("wallpaper")
    for ((state, night) in listOf("day" to false, "night" to true)) {
        val pal = db.o(state)
        eq("R.wakelu-$state.role-set", pal.keys.toList(), ROLES)
        for (r in ROLES) eq("R.w_${state}_$r = tokens wakelu.$state.$r", resolve(false, "w_${state}_$r")?.let { hexArgb(it) },
            hexArgb(pal.o(r).s("hex")!!))
        val wpal = wp.o(state); val m = if (night) "wall_n" else "wall_d"
        for (r in ROLES) {
            val want = if (r in wpal) wpal.o(r).s("res")!! else hexArgb(pal.o(r).s("hex")!!)   // warn / warn_bg / divider: warn_from wakelu
            val got = resolve(false, "w_${m}_$r")?.let { if (it.startsWith("#")) hexArgb(it) else it }
            eq("R.w_${m}_$r = tokens wallpaper.$state.$r", got, want)
        }
        // live modes: values = day, values-night = night
        for (r in ROLES) {
            eq("R.w_auto_$r ($state)", resolve(night, "w_auto_$r"), resolve(night, "w_${state}_$r"))
            eq("R.w_wall_$r ($state)", resolve(night, "w_wall_$r"), resolve(night, "w_${m}_$r"))
        }
    }
    eq("R.wallpaper roles = wakelu roles minus warn / warn_bg / divider (warn_from wakelu)", wp.o("day").keys.toList(),
        ROLES.filter { it !in listOf("warn", "warn_bg", "divider") })
    eq("R.C2 wallpaper night pill_disc / pill_icon / container", listOf("pill_disc", "pill_icon", "container").map { resolve(true, "w_wall_n_$it") },
        listOf("@android:color/system_accent1_800", "@android:color/system_accent1_0", "@android:color/system_accent1_700"))
    // only the fixed day / night names hold hex: every other mode is a reference (no stray hex drift)
    for (m in listOf("auto", "wall")) for (r in ROLES) for (n in listOf(false, true))
        check("R.w_${m}_$r is a reference (${if (n) "night" else "day"})", raw(n, "w_${m}_$r")?.startsWith("@color/") == true) { "${raw(n, "w_${m}_$r")}" }
    // the 1.0 names the current layouts / code read
    val alias = mapOf("bg" to "card", "text" to "text", "text2" to "text2", "accent" to "accent", "warn" to "warn", "warn_bg" to "warn_bg", "divider" to "divider")
    for ((old, new) in alias) for (n in listOf(false, true)) {
        eq("R.alias w_light_$old (${n})", resolve(n, "w_light_$old"), resolve(n, "w_day_$new"))
        eq("R.alias w_dark_$old (${n})", resolve(n, "w_dark_$old"), resolve(n, "w_night_$new"))
        eq("R.alias w_auto_$old (${n})", resolve(n, "w_auto_$old"), resolve(n, "w_auto_$new"))
        eq("R.alias w_wall_$old (${n})", resolve(n, "w_wall_$old"), resolve(n, "w_wall_$new"))
    }
    for ((cm, m) in listOf("light" to "day", "dark" to "night", "auto" to "auto", "wall" to "wall")) for (n in listOf(false, true))
        eq("R.alias clocks_wg_${cm}_tonal ($n)", resolve(n, "clocks_wg_${cm}_tonal"), resolve(n, "w_${m}_tonal"))
    // retired: the 1.0 stock-blue switch colours (nothing may reference them)
    val retired = Regex("\\bw_switch_(on|off|thumb|locked_track|locked_thumb)\\b")
    val hits = (File(RES.parentFile, "res").walk() + File(ROOT, "app/src/main/java").walk())
        .filter { it.isFile && (it.name.endsWith(".xml") || it.name.endsWith(".kt")) && retired.containsMatchIn(it.readText()) }
        .map { it.relativeTo(ROOT).path }.toList()
    eq("R.retired w_switch_on / off / thumb / locked_track / locked_thumb: no definition or reference", hits, emptyList<String>())
    eq("R.w_switch_locked = sw_off_outline day hex at 38 % alpha", raw(false, "w_switch_locked")?.uppercase(), "#616C7286")
    check("R.values-night/colors_widget.xml + colors_clocks_wg.xml removed (night lives in colors_widget_11)",
        !File(RES, "values-night/colors_widget.xml").exists() && !File(RES, "values-night/colors_clocks_wg.xml").exists())
}

// ---------------------------------------------------------------- C: contrast from the resources
fun contrastCases(tok: Any?): Pair<Int, Int> {
    val th = tok.o("themes"); val drift = tok.o("meta").n("drift_tones")!!
    report.append("theme state pair kind fg bg nominal drifted need ok\n")
    var opaque = 0; var composite = 0
    val mins = LinkedHashMap<String, Double>()
    fun need(kind: String) = if (kind == "text") 4.5 else if (kind == "decorative") 0.0 else 3.0
    fun mode(theme: String, state: String) = if (theme == "wakelu") state else if (state == "day") "wall_d" else "wall_n"
    for (p in tok.l("pairs")) {
        val fg = p.s("fg")!!; val bg = p.s("bg")!!; val kind = p.s("kind")!!
        for (theme in listOf("wakelu", "wallpaper")) for (state in listOf("day", "night")) {
            val pal = th.o(theme).o(state)
            if (fg !in pal || bg !in pal) continue
            val m = mode(theme, state)
            val f = resolve(false, "w_${m}_$fg")!!; val b = resolve(false, "w_${m}_$bg")!!
            val nd = need(kind); opaque++
            if (theme == "wallpaper") {
                val tf = toneOfRes(f); val tb = toneOfRes(b)
                check("C.$theme.$state $fg/$bg dynamic tones", tf != null && tb != null) { "$f $b" }
                if (tf == null || tb == null) continue
                val nom = ratioY(yTone(tf), yTone(tb))
                val (df, dbb) = if (tf > tb) (tf - drift) to (tb + drift) else (tf + drift) to (tb - drift)
                val dr = ratioY(yTone(df), yTone(dbb))
                check("C.$theme.$state $fg on $bg ($kind) nominal %.2f drifted %.2f >= $nd".format(nom, dr), nom >= nd && dr >= nd)
                report.append("$theme $state $fg $bg $kind $f(T$tf) $b(T$tb) %.2f %.2f $nd ${nom >= nd && dr >= nd}\n".format(nom, dr))
                val k = "$theme $kind"; mins[k] = Math.min(mins[k] ?: 99.0, Math.min(nom, dr))
            } else {
                val r = ratioY(yHex(f), yHex(b))
                check("C.$theme.$state $fg on $bg ($kind) %.2f >= $nd".format(r), r >= nd)
                report.append("$theme $state $fg $bg $kind $f $b %.2f - $nd ${r >= nd}\n".format(r))
                val k = "$theme $kind"; mins[k] = Math.min(mins[k] ?: 99.0, r)
            }
        }
    }
    // t10 composites (the last step before see-through) over pure black / white, as contrast_11.py composite_checks
    val sets = listOf("card" to listOf("text" to "text", "text2" to "text", "accent" to "text", "disc" to "non-text",
        "sw_on_track" to "non-text", "sw_off_outline" to "non-text"),
        "container" to listOf("on_container" to "text", "container2" to "text", "pill_disc" to "decorative"))
    for (theme in listOf("wallpaper", "wakelu")) for (state in listOf("day", "night")) {
        val m = mode(theme, state)
        fun rgb(role: String): IntArray { val v = resolve(false, "w_${m}_$role")!!; return toneOfRes(v)?.let { greyOfTone(it) } ?: rgbOf(v) }
        fun yv(role: String): Double { val v = resolve(false, "w_${m}_$role")!!; return toneOfRes(v)?.let { yTone(it) } ?: yHex(v) }
        for ((wn, wall) in listOf("black" to intArrayOf(0, 0, 0), "white" to intArrayOf(255, 255, 255))) for ((base, fgs) in sets) {
            val c = blend(rgb(base), wall, 0.90); val yc = yRgb(c[0], c[1], c[2])
            for ((fg, kind) in fgs) {
                val r = ratioY(yv(fg), yc); composite++
                check("C.$theme.$state t10/$wn $fg on $base ($kind) %.2f".format(r), r >= need(kind))
                report.append("$theme $state t10/$wn $fg/$base $kind %.2f ${need(kind)} ${r >= need(kind)}\n".format(r))
            }
        }
    }
    // warn badge (fixed hex) on the dynamic wallpaper card, drifted toward the badge (contrast_11.py)
    for ((state, m) in listOf("day" to "wall_d", "night" to "wall_n")) {
        val ct = toneOfRes(resolve(false, "w_${m}_card")!!)!!
        val yw = yHex(resolve(false, "w_${m}_warn")!!); val tw = toneY(yw)
        val drifted = if (ct > tw) ct - drift else ct + drift
        val nom = ratioY(yw, yTone(ct)); val dr = ratioY(yw, yTone(drifted)); opaque++
        check("C.wallpaper.$state warn on card (fixed hex on dynamic) %.2f / drifted %.2f >= 3".format(nom, dr), nom >= 3 && dr >= 3)
        report.append("wallpaper $state warn card non-text %.2f %.2f 3.0 ${nom >= 3 && dr >= 3}\n".format(nom, dr))
        mins["wallpaper non-text"] = Math.min(mins["wallpaper non-text"] ?: 99.0, Math.min(nom, dr))
    }
    eq("C.pair counts = contrast_11.py (62 opaque + 72 composite)", opaque to composite, 62 to 72)
    report.append("\nMINIMA (dynamic = drifted worst case): " + mins.entries.joinToString("; ") { "${it.key} %.2f".format(it.value) } + "\n")
    println("V11 THEME minima: " + mins.entries.joinToString("; ") { "${it.key} %.2f".format(it.value) })
    return opaque to composite
}

// ---------------------------------------------------------------- S: switch drawables
fun noComments(x: String): String = x.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
fun switchCases(tok: Any?) {
    val sw = tok.o("switch")
    val th = sw.n("track_h")!!.toInt(); val rad = sw.n("track_radius")!!.toInt(); val box = sw.n("thumb_box")!!.toInt()
    val outline = sw.n("outline_off")!!; val onIn = ((box - sw.n("thumb_on_diameter")!!) / 2).toInt(); val offIn = ((box - sw.n("thumb_off_diameter")!!) / 2).toInt()
    eq("S.tokens geometry (48 / 24 / 12 / 1.5 / 24 -> insets 3 / 6)", listOf(sw.n("track_w")!!.toInt(), th, rad, outline, box, onIn, offIn),
        listOf<Any>(48, 24, 12, 1.5, 24, 3, 6))
    val dr = File(RES, "drawable")
    val ol = if (outline == Math.floor(outline)) "${outline.toInt()}dp" else "${outline}dp"
    for (m in MODES) {
        val tr = File(dr, "w_sw_track_$m.xml").takeIf { it.isFile }?.readText() ?: ""
        val trm = Regex("<item android:state_checked=\"true\">(.*?)</item>\\s*<item>(.*?)</item>\\s*</selector>", RegexOption.DOT_MATCHES_ALL).find(tr)
        check("S.w_sw_track_$m: selector checked + default", trm != null)
        if (trm != null) {
            val (on, off) = trm.destructured
            for ((st, part) in listOf("on" to on, "off" to off))
                check("S.w_sw_track_$m $st: h ${th}dp, radius ${rad}dp", part.contains("<size android:height=\"${th}dp\" />") && part.contains("<corners android:radius=\"${rad}dp\" />"))
            check("S.w_sw_track_$m on: filled sw_on_track, no stroke", on.contains("<solid android:color=\"@color/w_${m}_sw_on_track\" />") && !on.contains("<stroke"))
            check("S.w_sw_track_$m off: hollow = sw_off_fill + ${ol} sw_off_outline", off.contains("<solid android:color=\"@color/w_${m}_sw_off_fill\" />") &&
                off.contains("<stroke android:width=\"$ol\" android:color=\"@color/w_${m}_sw_off_outline\" />"))
        }
        val tb = File(dr, "w_sw_thumb_$m.xml").takeIf { it.isFile }?.readText() ?: ""
        val tbm = Regex("<item android:state_checked=\"true\">\\s*<layer-list>(.*?)</layer-list>\\s*</item>\\s*<item>\\s*<layer-list>(.*?)</layer-list>\\s*</item>\\s*</selector>",
            RegexOption.DOT_MATCHES_ALL).find(tb)
        check("S.w_sw_thumb_$m: selector of two layer-lists", tbm != null)
        if (tbm != null) {
            val (on, off) = tbm.destructured
            for ((st, part, inset, role) in listOf(listOf("on", on, onIn, "sw_on_thumb"), listOf("off", off, offIn, "sw_off_thumb"))) {
                check("S.w_sw_thumb_$m $st: ${box}dp transparent sizing oval", (part as String).contains("<item android:width=\"${box}dp\" android:height=\"${box}dp\">") &&
                    part.contains("<solid android:color=\"#00000000\" />"))
                check("S.w_sw_thumb_$m $st: disc inset ${inset}dp in $role", part.contains("<item android:left=\"${inset}dp\" android:top=\"${inset}dp\" android:right=\"${inset}dp\" android:bottom=\"${inset}dp\">") &&
                    part.contains("<solid android:color=\"@color/w_${m}_$role\" />"))
            }
        }
        // element check on the XML minus comments (the drawables' own comments explain why there is no <inset>)
        check("S.w_sw_*_$m: no <inset> element (W4 R4-M1 optical insets)", !noComments(tr).contains("<inset") && !noComments(tb).contains("<inset"))
    }
    val al = File(RES, "values/drawables_widget_11.xml").takeIf { it.isFile }?.readText() ?: ""
    check("S.alias w_sw_track / w_sw_thumb -> the wall variants", al.contains("<item name=\"w_sw_track\" type=\"drawable\">@drawable/w_sw_track_wall</item>") &&
        al.contains("<item name=\"w_sw_thumb\" type=\"drawable\">@drawable/w_sw_thumb_wall</item>"))
    check("S.1.0 drawable files w_sw_track.xml / w_sw_thumb.xml removed (aliased)", !File(dr, "w_sw_track.xml").exists() && !File(dr, "w_sw_thumb.xml").exists())
    val lk = File(dr, "w_sw_locked.xml").readText(); val lt = File(dr, "w_sw_locked_thumb.xml").readText()
    check("S.w_sw_locked: hollow 48x24 r12, 1.5dp w_switch_locked outline + the start thumb cell",
        lk.contains("<size android:width=\"48dp\" android:height=\"24dp\" />") && lk.contains("<corners android:radius=\"12dp\" />") &&
            lk.contains("<stroke android:width=\"1.5dp\" android:color=\"@color/w_switch_locked\" />") &&
            lk.contains("android:gravity=\"start|center_vertical\" android:width=\"24dp\" android:height=\"24dp\"") && lk.contains("@drawable/w_sw_locked_thumb"))
    check("S.w_sw_locked_thumb: = the OFF thumb (24dp sizing + inset ${offIn}dp) in w_switch_locked",
        lt.contains("<item android:left=\"${offIn}dp\" android:top=\"${offIn}dp\" android:right=\"${offIn}dp\" android:bottom=\"${offIn}dp\">") &&
            lt.contains("<solid android:color=\"@color/w_switch_locked\" />"))
    // every widget Switch uses the aliases in the 48dp box (the swap replaces them per mode at bind time)
    val lay = (File(RES, "layout").listFiles() ?: emptyArray()).filter { it.name.endsWith(".xml") }
    val tags = lay.flatMap { f -> Regex("<Switch\\b[^>]*>", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).map { f.name to it.value }.toList() }
    // 1.1.1: the 4 row / group-row layouts' in-row Switches became ONE layout, widget_sw.xml (per-row ids), so 12 -> 9:
    // widget_sw + next_2 / next_4 (+ _sh) + the 4 preview switches
    check("S.layouts: >= 9 widget Switches, incl. widget_sw.xml", tags.size >= 9 && tags.any { it.first == "widget_sw.xml" }) { "${tags.size}" }
    // picker previews (widget_*_preview.xml) are static, never bound, so no per-mode swap reaches them: 1.1 lane WA names
    // the wall variants there directly (= what the aliases resolve to, same pixels; lane WA's own A12 pins that form)
    val bad = tags.filter { (f, t) -> val pv = f.endsWith("_preview.xml")
        val tr = if (pv) "w_sw_track_wall" else "w_sw_track"; val th = if (pv) "w_sw_thumb_wall" else "w_sw_thumb"
        !(t.contains("android:track=\"@drawable/$tr\"") && t.contains("android:thumb=\"@drawable/$th\"") &&
        t.contains("android:switchMinWidth=\"48dp\"")) }.map { it.first }
    eq("S.layouts: every Switch = w_sw_track / w_sw_thumb, switchMinWidth 48dp", bad, emptyList<String>())
}

// ---------------------------------------------------------------- K: source witnesses + type styles
fun src(rel: String): String = File(ROOT, "app/src/main/java/com/lulabs/wakelu/$rel").takeIf { it.isFile }?.readText() ?: ""
fun camel(r: String): String = r.split('_').mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar { it.uppercase() } }.joinToString("")

fun sourceCases(tok: Any?) {
    val ink = src("widget/Ink.kt"); val pal = src("widget/WidgetPalette.kt"); val ci = src("clocks/widget/ClocksInk.kt"); val fit = src("widget/WidgetFit.kt")
    val roleEnum = Regex("enum class Role \\{([^}]*)\\}").find(ink)?.groupValues?.get(1)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    val want = listOf("TEXT", "TEXT2", "ACCENT", "CONTAINER", "ON_CONTAINER", "CONTAINER2", "DISC", "ON_DISC", "TONAL", "ON_TONAL",
        "PILL_DISC", "PILL_ICON", "WARN", "WARN_BG")
    eq("K.Ink.Role has the 1.0 + 1.1 roles", want.filter { it !in roleEnum }, emptyList<String>())
    for (r in want) check("K.Ink.colorRes Role.$r -> roles.${camel(r.lowercase())}", ink.contains("Role.$r -> roles.${camel(r.lowercase())}"))
    for (s in listOf("fun text(rv: RemoteViews, id: Int, role: Role = Role.TEXT)", "fun icon(rv: RemoteViews, id: Int, role: Role = Role.TEXT)",
        "fun fill(rv: RemoteViews, id: Int, role: Role)", "fun imageTint(rv: RemoteViews, id: Int, role: Role)",
        "fun backgroundTint(rv: RemoteViews, id: Int, role: Role)", "fun colorRes(role: Role): Int", "fun color(role: Role, night: Boolean): Int",
        "\"setBackgroundTintList\"", "\"setImageTintList\"", "rv.setColorStateList(id, method, colorRes(role))",
        "swRv.setInt(sw, \"setTrackResource\", swRoles.track)", "swRv.setInt(sw, \"setThumbResource\", swRoles.thumb)",
        "swRv.setCompoundButtonChecked(sw, checked)", "swRv.setCompoundButtonChecked(sw, !checked)", "apply(rv, offId, \"setColorFilter\", roles.swOffOutline)",
        "WidgetPalette.forcedRoles(colorMode, forcedNight)", "apply(rv, R.id.w_badge_bg, \"setColorFilter\", roles.warn)",
        "apply(rv, R.id.w_badge_mark, \"setColorFilter\", roles.warnBg)", "HOW TO USE"))
        check("K.Ink contains: $s", ink.contains(s))
    // 1.1 QE11 Q1: the state refresh (flip + restore) comes after both drawable swaps. 1.1.1 (per-row switch ids): the
    // switch actions go on the switch's own RemoteViews (swRv; = rv for the Next widgets), the same calls in the same order.
    check("K.Ink Q1: setTrackResource < setThumbResource < setChecked(!checked) < setChecked(checked)", run {
        val a = ink.indexOf("swRv.setInt(sw, \"setTrackResource\", swRoles.track)"); val b = ink.indexOf("swRv.setInt(sw, \"setThumbResource\", swRoles.thumb)")
        val c = ink.indexOf("swRv.setCompoundButtonChecked(sw, !checked)"); val d = ink.indexOf("swRv.setCompoundButtonChecked(sw, checked)")
        a >= 0 && a < b && b < c && c < d })
    check("K.Ink: resource swap only (no setTrackTintList / setThumbTintList fallback)", !ink.contains("setTrackTintList") && !ink.contains("setThumbTintList"))
    check("K.Ink: see-through roles = TEXT / TEXT2 / ACCENT (+ ON_CONTAINER / CONTAINER2 on a container surface); discs stay theme colours",
        ink.contains("Role.TEXT, Role.TEXT2, Role.ACCENT -> true") && ink.contains("Role.ON_CONTAINER, Role.CONTAINER2 -> surface == Surface.CONTAINER") &&
            ink.contains("fun fill(rv: RemoteViews, id: Int, role: Role) = apply(rv, id, \"setColorFilter\", colorRes(role))"))
    // WidgetPalette: the generated Roles, in constructor order
    val ctor = Regex("class Roles\\(val mode: Mode, ([^)]*)\\)").find(pal)?.groupValues?.get(1)?.split(',')?.map { it.trim().removePrefix("val ").substringBefore(':') } ?: emptyList()
    eq("K.WidgetPalette.Roles constructor order", ctor, ROLES.map { if (it == "card") "bg" else camel(it) } + listOf("track", "thumb"))
    for (m in MODES) {
        val k = m.uppercase()
        val args = Regex("private val $k = Roles\\(Mode\\.$k, ([^)]*)\\)").find(pal)?.groupValues?.get(1)?.split(',')?.map { it.trim() } ?: emptyList()
        eq("K.WidgetPalette.$k = R.color.w_${m}_<role> x 21 + its switch drawables", args,
            ROLES.map { "R.color.w_${m}_$it" } + listOf("R.drawable.w_sw_track_$m", "R.drawable.w_sw_thumb_$m"))
    }
    check("K.WidgetPalette.roles(colorMode): 1 DAY, 2 NIGHT, 3 WALL, else AUTO", pal.contains("fun roles(colorMode: Int): Roles = when (colorMode) { 1 -> DAY; 2 -> NIGHT; 3 -> WALL; else -> AUTO }"))
    check("K.WidgetPalette.forcedRoles: AUTO -> DAY / NIGHT, WALL -> WALL_D / WALL_N", pal.contains("Mode.AUTO -> if (night) NIGHT else DAY") &&
        pal.contains("Mode.WALL -> if (night) WALL_N else WALL_D"))
    check("K.WidgetPalette.bareTrackMin(onTrack, offOutline, card, info, t)", pal.contains("fun bareTrackMin(onTrack: Int, offOutline: Int, cardColor: Int, info: WallInfo, transparency: Int): Double"))
    // ClocksInk: disc / on_disc and the tonal rule
    for (s in listOf("ink.fill(rv, fillId, Ink.Role.DISC)", "ink.fill(rv, iconId, Ink.Role.ON_DISC)", "ink.fill(rv, fillId, Ink.Role.TONAL)",
        "ink.fill(rv, iconId, Ink.Role.ON_TONAL)", "ink.text(rv, labelId, Ink.Role.ON_TONAL)", "ink.text(rv, subId, Ink.Role.ON_TONAL)"))
        check("K.ClocksInk contains: $s", ci.contains(s))
    check("K.ClocksInk: nothing but on_tonal on tonal (no TEXT / TEXT2 / clocks_wg_* colours)", !ci.contains("Role.TEXT2") && !ci.contains("R.color.clocks_wg_") &&
        !Regex("chip\\([^{]*\\{[^}]*Role\\.TEXT\\b").containsMatchIn(ci))
    // WidgetFit faces (spec b.2 + C1)
    for (s in listOf("class Face(val family: String, val tnum: Boolean, val style: Int = Typeface.NORMAL)", "val REGULAR_NUM = Face(\"sans-serif\", true)",
        "val LIGHT_NUM = REGULAR_NUM", "val MEDIUM_NUM = Face(\"sans-serif-medium\", true)", "val BOLD_NUM = Face(\"sans-serif\", true, Typeface.BOLD)",
        "typeface = Typeface.create(face.family, face.style)"))
        check("K.WidgetFit contains: $s", fit.contains(s))
    val lightUse = (File(RES, "layout").walk() + File(RES, "values").walk() + File(ROOT, "app/src/main/java/com/lulabs/wakelu/widget").walk() +
        File(ROOT, "app/src/main/java/com/lulabs/wakelu/clocks/widget").walk())
        .filter { it.isFile && Regex("<item name=\"android:fontFamily\">sans-serif-light<|fontFamily=\"sans-serif-light\"|Face\\(\"sans-serif-light\"").containsMatchIn(it.readText()) }
        .map { it.name }.toList()
    eq("K.sans-serif-light retired from widgets (styles, layouts, faces)", lightUse, emptyList<String>())
    // type styles: W.T.Tk.* = tokens.type.scale_sp (+ C1: pill_time bold sans-serif, pill label 14, 1x1 digits bold)
    val st = File(RES, "values/styles_widget.xml").readText()
    fun style(n: String): String? = Regex("<style name=\"${Regex.escape(n)}\"(?: parent=\"[^\"]*\")?>(.*?)</style>", RegexOption.DOT_MATCHES_ALL).find(st)?.groupValues?.get(1)
    val sc = tok.o("type").o("scale_sp")
    val names = mapOf("display_clock" to "DisplayClock", "display_time" to "DisplayTime", "pill_time" to "PillTime", "pill_mark" to "PillMark",
        "row_time" to "RowTime", "row_mark" to "RowMark", "title" to "Title", "label" to "Label", "body" to "Body", "small" to "Small", "letter" to "Letter")
    eq("K.styles: one W.T.Tk.* per tokens type token", sc.keys.filter { it !in names }, emptyList<String>())
    for ((k, nm) in names) {
        val s = style("W.T.Tk.$nm"); val spec = sc.o(k)
        check("K.style W.T.Tk.$nm exists", s != null)
        if (s == null) continue
        val bold = k == "pill_time"
        val font = if (bold) "sans-serif" else spec.s("font")!!
        check("K.style W.T.Tk.$nm = ${spec.n("size")!!.toInt()}sp $font${if (bold) " bold (C1)" else ""}${if (spec["tnum"] == true) " tnum" else ""}",
            s.contains("<item name=\"android:textSize\">${spec.n("size")!!.toInt()}sp</item>") && s.contains("<item name=\"android:fontFamily\">$font</item>") &&
                s.contains("<item name=\"android:textStyle\">bold</item>") == bold && s.contains("fontFeatureSettings\">tnum<") == (spec["tnum"] == true))
        check("K.style W.TS.Tk.$nm = shadow copy", st.contains("<style name=\"W.TS.Tk.$nm\" parent=\"W.T.Tk.$nm\"><item name=\"android:shadowColor\">@color/w_shadow</item>"))
    }
    check("K.style W.T.Tk.PillLabel = 14sp medium (C1)", style("W.T.Tk.PillLabel")?.let { it.contains(">14sp<") && it.contains(">sans-serif-medium<") } == true)
    check("K.style W.T.Tk.OneDigits = bold tnum (C1)", style("W.T.Tk.OneDigits")?.let { it.contains(">bold<") && it.contains(">tnum<") } == true)
    for (n in listOf("Clock", "Huge", "Big", "Time"))
        check("K.style W.T.$n (1.0 name) = sans-serif tnum (= WidgetFit.LIGHT_NUM now REGULAR_NUM)", style("W.T.$n")?.let { it.contains(">sans-serif<") && it.contains(">tnum<") } == true)
}
