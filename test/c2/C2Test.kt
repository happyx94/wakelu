// Wakelu 0.4 lane C2 test (test/c2/C2Test.kt). Run by tools/c2_test.sh <tag>, against the REAL
// compiled app classes (build-manual/check-<tag>/classes.jar) and the tree's real resource XML:
//   zh1    NIT-zh-1: the 4 shipped zh templates, formatted with String.format and the REAL X02Fmt.objText / objEndText /
//          hoursParts exactly as the 5 call sites compose them (obj(objEnd(interval)) after 每, obj(time) after 至):
//          4 templates x (12 h, 24 h) x (plain, a11y / second interval form) x (CJK label, Latin label "Gym") = 32 rows,
//          each: zh == target, EN (tree template + shipped composition) == EN base (base template, no wrapping), and the
//          alarm card's TalkBack join (time, label, line; AlarmCardBind.kt:162-171) keeps the line untouched.
//   target the task's 4 examples: 「每 3 小時至上午 10:00」 「（至上午 10:00）」 「每 3 小時至 18:50」 「（至 18:50）」.
//   tpl    tree templates: zh = the new values, EN byte-identical to base, each name exactly once per language.
//   sites  the 5 call sites carry the wrapping; no other getString of the 4 names exists.
//   family the other zh 「至 %」 / 「每 %…s」 templates in the 0.2 files are exactly the audited, deliberately-left list.
//   obs4   manifest: MainActivity singleTop, no singleTask left, MAIN/LAUNCHER kept; MainActivity.onCreate guard sits
//          after super.onCreate and BEFORE lane-T:launcher, with the audited conditions.
//   fxb-*  Wakelu 1.0 lane FXB (end of file): OBS-3, remembered series, OBS-6, NIT-a11y-1, NIT-zh-2, OBS-1 copy, NIT-1,
//          QE2b NIT-1/2/3, QE1 NIT-4, Samsung copy. Pure rules by reflection (failing-first on the 0.4 base jar).
import com.lulabs.wakelu.daysoff.nextObserved
import com.lulabs.wakelu.ui.x02.X02Fmt
import java.io.File
import java.util.Locale

var passes = 0
var fails = 0
var group = "misc"
val counts = LinkedHashMap<String, Int>()
fun check(name: String, got: Any?, want: Any?) {
    counts[group] = (counts[group] ?: 0) + 1
    if (got == want) passes++ else { fails++; println("FAIL [$group] $name: got=$got want=$want") }
}

// 1.0 FXB: a missing file reads as "" (its checks FAIL instead of the whole run crashing — needed for the failing-first
// run on the 0.4 base tree, which has no strings_10fxb.xml / BarLabelFit.kt / VolumePreviewRule.kt)
fun resText(dir: String, file: String): String = File("app/src/main/res/$dir/$file").let { if (it.exists()) it.readText() else "" }
fun xmlStr(dir: String, file: String, name: String): String? =
    Regex("<string name=\"" + Regex.escape(name) + "\">([^<]*)</string>").find(resText(dir, file))?.groupValues?.get(1)
        ?.replace("\\'", "'")
        ?.let { if (it.length >= 2 && it.startsWith("\"") && it.endsWith("\"")) it.substring(1, it.length - 1) else it }
fun xmlPlural(dir: String, file: String, name: String, q: String): String? {
    val block = Regex("<plurals name=\"" + Regex.escape(name) + "\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL)
        .find(resText(dir, file))?.groupValues?.get(1) ?: return null
    return Regex("<item quantity=\"" + q + "\">([^<]*)</item>").find(block)?.groupValues?.get(1)
}
fun fmt(tpl: String, vararg a: Any): String = String.format(Locale.US, tpl, *a)

/** One language's resources + Context-free mirrors of Fmt.timeFull (Fmt.kt:30-45) and X02Fmt.hours / interval
 *  (X02Fmt.kt:177-190; interval uses the REAL X02Fmt.hoursParts). obj / objEnd = the REAL pure cores. */
class Lang(val zh: Boolean) {
    val dir = if (zh) "values-zh-rTW" else "values"
    fun s(file: String, name: String): String = xmlStr(dir, file, name) ?: error("missing $name in $dir/$file")
    val am = s("strings_fmt.xml", "fmt_am")
    val pm = s("strings_fmt.xml", "fmt_pm")
    val sep = s("strings.xml", "ui_a11y_sep")
    fun time(h24: Boolean, h: Int, m: Int): String {
        if (h24) return fmt("%02d:%02d", h, m)
        val t = fmt("%d:%02d", if (h % 12 == 0) 12 else h % 12, m)
        val mk = if (h < 12) am else pm
        return if (zh) "$mk $t" else "$t $mk"
    }
    fun hours(min: Int): String {
        val h = min / 60
        return fmt(s("strings_02.xml", "x02_hours_short"), if (min % 60 >= 30) "$h.5" else "$h")
    }
    fun interval(min: Int): String {
        val (h, m) = X02Fmt.hoursParts(min)
        return if (m == 0) fmt(s("strings_02.xml", "x02_hours_short"), "$h") else fmt(s("strings_02a.xml", "x02f4_hours_min"), h, m)
    }
    fun rings(n: Int): String =
        fmt(xmlPlural(dir, "strings_02.xml", "x02_rp_rings", if (!zh && n == 1) "one" else "other") ?: "?", n)
    fun obj(x: String): String = X02Fmt.objText(x, zh)
    fun objEnd(x: String): String = X02Fmt.objEndText(x, zh)
}

val NAMES = listOf("x02_hourly_value", "x02_rp_line", "x02f4_hourly_summary", "edit_series_summary")
val FILE = mapOf("x02_hourly_value" to "strings_02.xml", "x02_rp_line" to "strings_02.xml",
    "x02f4_hourly_summary" to "strings_02a.xml", "edit_series_summary" to "strings_edit.xml")
// copied verbatim from the internal notes (= live app/ for these lines, 2026-11-10)
val BASE_ZH = mapOf(
    "x02_hourly_value" to "每 %1\$s 至 %2\$s",
    "x02_rp_line" to "%1\$s · 每 %2\$s 至 %3\$s · %4\$s",
    "x02f4_hourly_summary" to "%1\$s，之後每 %2\$s再響 %3\$d 次（至 %4\$s）",
    "edit_series_summary" to "%1\$s，之後每 %2\$d 分鐘再響 %3\$d 次（至 %4\$s）")
val BASE_EN = mapOf(
    "x02_hourly_value" to "Every %1\$s until %2\$s",
    "x02_rp_line" to "%1\$s · every %2\$s until %3\$s · %4\$s",
    "x02f4_hourly_summary" to "%1\$s, then %3\$d more, every %2\$s (until %4\$s)",
    "edit_series_summary" to "%1\$s, then %3\$d more, every %2\$d min (until %4\$s)")
val NEW_ZH = mapOf(
    "x02_hourly_value" to "每%1\$s至%2\$s",
    "x02_rp_line" to "%1\$s · 每%2\$s至%3\$s · %4\$s",
    "x02f4_hourly_summary" to "%1\$s，之後每%2\$s再響 %3\$d 次（至%4\$s）",
    "edit_series_summary" to "%1\$s，之後每 %2\$d 分鐘再響 %3\$d 次（至%4\$s）")

/** The line as the call site composes it. [wrap] = the shipped 0.4 composition (lane C2); false = base (no wrapping).
 *  form 0 / 1: x02_hourly_value plain hours() / a11y interval() (X02Fmt.repeatWithin a11y, X02Rows.seriesLine a11y);
 *  the other three have ONE form at their call site (visible = spoken), so form 1 is their second real interval shape. */
fun line(name: String, l: Lang, h24: Boolean, form: Int, tpl: String, wrap: Boolean): String {
    fun o(x: String) = if (wrap) l.obj(x) else x
    fun oe(x: String) = if (wrap) l.obj(l.objEnd(x)) else x
    return when (name) {
        // 10:00 PM, every 210 min x 2 -> ends 5:00 AM
        "x02_hourly_value" -> fmt(tpl, oe(if (form == 0) l.hours(210) else l.interval(210)), o(l.time(h24, 5, 0)))
        // X02RepeatSheet: 10:00 PM, every 180 -> 3 more (4 rings) to 7:00 AM / every 210 -> 2 more (3 rings) to 5:00 AM
        "x02_rp_line" -> if (form == 0) fmt(tpl, l.time(h24, 22, 0), oe(l.hours(180)), o(l.time(h24, 7, 0)), l.rings(4))
            else fmt(tpl, l.time(h24, 22, 0), oe(l.hours(210)), o(l.time(h24, 5, 0)), l.rings(3))
        // EditFormat.seriesSummary, HOURLY (interval() always): 180 x 3 -> 7:00 AM / 210 x 2 -> 5:00 AM
        "x02f4_hourly_summary" -> if (form == 0) fmt(tpl, l.time(h24, 22, 0), oe(l.interval(180)), 3, o(l.time(h24, 7, 0)))
            else fmt(tpl, l.time(h24, 22, 0), oe(l.interval(210)), 2, o(l.time(h24, 5, 0)))
        // EditFormat.seriesSummary, minute series: 6:30 AM, 10 min x 3 -> 7:00 AM / 90 min x 2 -> 9:30 AM
        else -> if (form == 0) fmt(tpl, l.time(h24, 6, 30), 10, 3, o(l.time(h24, 7, 0)))
            else fmt(tpl, l.time(h24, 6, 30), 90, 2, o(l.time(h24, 9, 30)))
    }
}

/** Expected zh (the F17 rule: tight between Chinese words, one space before digits / a 24 h time). Key: name|clock|form. */
val WANT_ZH = mapOf(
    "x02_hourly_value|12|0" to "每 3.5 小時至上午 5:00",
    "x02_hourly_value|24|0" to "每 3.5 小時至 05:00",
    "x02_hourly_value|12|1" to "每 3 小時 30 分鐘至上午 5:00",
    "x02_hourly_value|24|1" to "每 3 小時 30 分鐘至 05:00",
    "x02_rp_line|12|0" to "下午 10:00 · 每 3 小時至上午 7:00 · 共響 4 次",
    "x02_rp_line|24|0" to "22:00 · 每 3 小時至 07:00 · 共響 4 次",
    "x02_rp_line|12|1" to "下午 10:00 · 每 3.5 小時至上午 5:00 · 共響 3 次",
    "x02_rp_line|24|1" to "22:00 · 每 3.5 小時至 05:00 · 共響 3 次",
    "x02f4_hourly_summary|12|0" to "下午 10:00，之後每 3 小時再響 3 次（至上午 7:00）",
    "x02f4_hourly_summary|24|0" to "22:00，之後每 3 小時再響 3 次（至 07:00）",
    "x02f4_hourly_summary|12|1" to "下午 10:00，之後每 3 小時 30 分鐘再響 2 次（至上午 5:00）",
    "x02f4_hourly_summary|24|1" to "22:00，之後每 3 小時 30 分鐘再響 2 次（至 05:00）",
    "edit_series_summary|12|0" to "上午 6:30，之後每 10 分鐘再響 3 次（至上午 7:00）",
    "edit_series_summary|24|0" to "06:30，之後每 10 分鐘再響 3 次（至 07:00）",
    "edit_series_summary|12|1" to "上午 6:30，之後每 90 分鐘再響 2 次（至上午 9:30）",
    "edit_series_summary|24|1" to "06:30，之後每 90 分鐘再響 2 次（至 09:30）")

val CJK = "[\\u2E80-\\u9FFF\\uF900-\\uFAFF\\uFF00-\\uFFEF]"

fun zh1Tests() {
    group = "zh1"
    val zh = Lang(true); val en = Lang(false)
    var rows = 0
    for (name in NAMES) for (h24 in listOf(false, true)) for (form in 0..1) for (label in listOf("健身", "Gym")) {
        val key = "$name|${if (h24) 24 else 12}|$form"
        val zhTpl = xmlStr("values-zh-rTW", FILE.getValue(name), name) ?: "?"
        val enTpl = xmlStr("values", FILE.getValue(name), name) ?: "?"
        val after = line(name, zh, h24, form, zhTpl, true)
        val before = line(name, zh, h24, form, BASE_ZH.getValue(name), false)
        val enAfter = line(name, en, h24, form, enTpl, true)
        val enBase = line(name, en, h24, form, BASE_EN.getValue(name), false)
        val tag = "$key|$label"
        check("$tag zh", after, WANT_ZH.getValue(key))
        check("$tag EN byte-identical to base", enAfter, enBase)
        check("$tag zh: no space between two Chinese characters", Regex("$CJK $CJK").containsMatchIn(after), false)
        check("$tag zh: no double space", after.contains("  "), false)
        // the alarm card's TalkBack text joins time, label, ..., line with ui_a11y_sep: the label never touches the line
        val t0 = zh.time(h24, 22, 0)
        check("$tag zh card join", listOf(t0, label, after).joinToString(zh.sep), t0 + "，" + label + "，" + after)
        val te = en.time(h24, 22, 0)
        check("$tag EN card join", listOf(te, label, enAfter).joinToString(en.sep), "$te, $label, $enBase")
        println("ROW\t$name\t${if (h24) "24h" else "12h"}\t${if (form == 0) "plain" else "a11y/2nd"}\t$label\t$before\t$after\t$enAfter")
        rows++
    }
    check("rows >= 32", rows >= 32, true)
    println("ZH1 ROWS: $rows")
    // literal EN spot checks (so a broken mirror cannot pass the EN comparison by being equally wrong twice)
    val e = Lang(false)
    check("EN hourly 12h plain", line("x02_hourly_value", e, false, 0, BASE_EN.getValue("x02_hourly_value"), true), "Every 3.5 h until 5:00 AM")
    check("EN hourly 24h a11y", line("x02_hourly_value", e, true, 1, BASE_EN.getValue("x02_hourly_value"), true), "Every 3 h 30 min until 05:00")
    check("EN rp line 12h", line("x02_rp_line", e, false, 0, BASE_EN.getValue("x02_rp_line"), true), "10:00 PM · every 3 h until 7:00 AM · 4 rings")
    check("EN f4 summary 12h", line("x02f4_hourly_summary", e, false, 0, BASE_EN.getValue("x02f4_hourly_summary"), true),
        "10:00 PM, then 3 more, every 3 h (until 7:00 AM)")
    check("EN minute summary 24h", line("edit_series_summary", e, true, 0, BASE_EN.getValue("edit_series_summary"), true),
        "06:30, then 3 more, every 10 min (until 07:00)")
    // the pure rule pins this lane relies on
    check("objText zh: digits get one space", listOf("3 小時", "3.5 小時", "3 小時 30 分鐘", "18:50", "上午 10:00").map { X02Fmt.objText(it, true) },
        listOf(" 3 小時", " 3.5 小時", " 3 小時 30 分鐘", " 18:50", "上午 10:00"))
    check("objEndText zh: an interval ends in Chinese -> tight", listOf("3 小時", "3 小時 30 分鐘").map { X02Fmt.objEndText(it, true) },
        listOf("3 小時", "3 小時 30 分鐘"))
    check("EN: obj / objEnd are no-ops", listOf("3 h", "6:45 AM", "18:50").map { X02Fmt.objText(X02Fmt.objEndText(it, false), false) },
        listOf("3 h", "6:45 AM", "18:50"))
}

fun targetTests() {
    group = "target"
    val zh = Lang(true)
    val hv = xmlStr("values-zh-rTW", "strings_02.xml", "x02_hourly_value") ?: "?"
    val f4 = xmlStr("values-zh-rTW", "strings_02a.xml", "x02f4_hourly_summary") ?: "?"
    fun every(m: Int) = zh.obj(zh.objEnd(zh.hours(m)))
    val a = fmt(hv, every(180), zh.obj(zh.time(false, 10, 0)))
    val b = fmt(f4, zh.time(false, 7, 0), zh.obj(zh.objEnd(zh.interval(180))), 1, zh.obj(zh.time(false, 10, 0)))
    val c = fmt(hv, every(180), zh.obj(zh.time(true, 18, 50)))
    val d = fmt(f4, zh.time(true, 15, 50), zh.obj(zh.objEnd(zh.interval(180))), 1, zh.obj(zh.time(true, 18, 50)))
    check("12 h 「每 3 小時至上午 10:00」", a, "每 3 小時至上午 10:00")
    check("12 h 「（至上午 10:00）」", b, "上午 7:00，之後每 3 小時再響 1 次（至上午 10:00）")
    check("24 h 「每 3 小時至 18:50」", c, "每 3 小時至 18:50")
    check("24 h 「（至 18:50）」", d, "15:50，之後每 3 小時再響 1 次（至 18:50）")
    println("TARGET\t$a\t$b\t$c\t$d")
}

fun tplTests() {
    group = "tpl"
    for (n in NAMES) {
        val f = FILE.getValue(n)
        check("$n zh = the new tight value", xmlStr("values-zh-rTW", f, n), NEW_ZH.getValue(n))
        check("$n EN byte-identical to base", xmlStr("values", f, n), BASE_EN.getValue(n))
        for (d in listOf("values", "values-zh-rTW"))
            check("$n once in $d/$f", Regex("<string name=\"" + n + "\">").findAll(resText(d, f)).count(), 1)
    }
}

fun src(rel: String): String = File("app/src/main/java/com/lulabs/wakelu/$rel").let { if (it.exists()) it.readText() else "" }

fun sitesTests() {
    group = "sites"
    val fm = src("ui/x02/X02Fmt.kt")
    check("X02Fmt.repeatWithin: interval through obj(objEnd)", fm.contains(
        "obj(ctx, objEnd(ctx, if (a11y) interval(ctx, s.intervalMin) else hours(ctx, s.intervalMin))),"), true)
    check("X02Fmt.repeatWithin: end time through obj", fm.contains("obj(ctx, Fmt.timeFull(ctx, end / 60, end % 60)))"), true)
    val rw = src("ui/X02Rows.kt")
    check("X02Rows.seriesLine: interval through obj(objEnd)", rw.contains("R.string.x02_hourly_value, X02Fmt.obj(ctx, X02Fmt.objEnd(ctx, every)),"), true)
    check("X02Rows.seriesLine: last ring through obj", rw.contains("X02Fmt.obj(ctx, Fmt.timeFull(ctx, last)))"), true)
    val rs = src("ui/x02/X02RepeatSheet.kt")
    check("X02RepeatSheet: hours through obj(objEnd)", rs.contains("X02Fmt.obj(act, X02Fmt.objEnd(act, X02Fmt.hours(act, interval))),"), true)
    check("X02RepeatSheet: last ring through obj", rs.contains("let { X02Fmt.obj(act, Fmt.timeFull(act, it / 60, it % 60)) },"), true)
    val ef = src("ui/edit/EditFormat.kt")
    check("EditFormat: until through obj", ef.contains("val untilText = X02Fmt.obj(ctx, until)"), true)
    check("EditFormat: hourly interval through obj(objEnd) + untilText",
        ef.contains("X02Fmt.obj(ctx, X02Fmt.objEnd(ctx, X02Fmt.interval(ctx, s.intervalMin))), s.count, untilText)"), true)
    check("EditFormat: minute series uses untilText", ef.contains("s.intervalMin, s.count, untilText)"), true)
    // no other caller of the 4 templates anywhere in the app sources
    val all = File("app/src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    for (n in NAMES) {
        val hits = all.flatMap { f -> Regex("R\\.string\\." + n + "\\b").findAll(f.readText()).map { f.name }.toList() }.sorted()
        val want = when (n) { "x02_hourly_value" -> listOf("X02Fmt.kt", "X02Rows.kt"); "x02_rp_line" -> listOf("X02RepeatSheet.kt")
            else -> listOf("EditFormat.kt") }
        check("getString($n) call sites", hits, want)
    }
}

fun familyTests() {
    group = "family"
    val dir = File("app/src/main/res/values-zh-rTW")
    val pat = Regex("至 %|每 %[0-9]\\\$s|%[0-9]\\\$s 至")
    val found = (dir.listFiles() ?: emptyArray()).filter { it.name.startsWith("strings") && !it.name.startsWith("strings_clocks") }
        .sortedBy { it.name }.flatMap { f ->
            Regex("<string name=\"([a-z0-9_]+)\">([^<]*)</string>").findAll(f.readText()).filter { pat.containsMatchIn(it.groupValues[2]) }
                .map { it.groupValues[1] }.toList()
        }.sorted()
    // left on purpose (record.md 00:47Z): x02_range = two day phrases (F15/F17 pins), x02_log_pause_until (F17 pin),
    // x02_rp_every_a11y / w_hourly_s = 「每 %1$s」 with an always-digit-first interval (already the rule's output).
    // Phase B (pb-i1): the 0.3 base adds Link's strings_link.xml. link_range = two DATE phrases (LinkCopy/LinkText
    // date(...), same shape as x02_range) and link_hv_until = 「暫停至 %1$s」 with a DATE (LinkCopy.huValue "pause",
    // pinned by the Link JVM case l8.zh.6f 「暫停至 2027年2月1日」): no AM/PM word follows 至, so both are left as shipped in 0.3.
    check("remaining 「至 %」/「每 %s」 zh templates = the audited list", found,
        listOf("link_hv_until", "link_range", "w_hourly_s", "x02_log_pause_until", "x02_range", "x02_rp_every_a11y"))
}

fun obs4Tests() {
    group = "obs4"
    val m = File("app/src/main/AndroidManifest.xml").readText()
    val block = Regex("<activity\\s+android:name=\"\\.ui\\.MainActivity\"(.*?)</activity>", RegexOption.DOT_MATCHES_ALL).find(m)?.groupValues?.get(1) ?: ""
    check("one MainActivity component", Regex("android:name=\"\\.ui\\.MainActivity\"").findAll(m).count(), 1)
    check("MainActivity singleTop", block.contains("android:launchMode=\"singleTop\""), true)
    check("no singleTask launch mode anywhere", m.contains("android:launchMode=\"singleTask\""), false)
    check("still exported", block.contains("android:exported=\"true\""), true)
    check("MAIN kept", block.contains("<action android:name=\"android.intent.action.MAIN\" />"), true)
    check("LAUNCHER kept", block.contains("<category android:name=\"android.intent.category.LAUNCHER\" />"), true)
    val ma = src("ui/MainActivity.kt")
    val iCreate = ma.indexOf("    override fun onCreate(savedInstanceState: Bundle?) {\n        super.onCreate(savedInstanceState)\n")
    val iGuard = ma.indexOf("lane-C2:obs4")
    val iT = ma.indexOf("lane-T:launcher")
    val iResume = ma.indexOf("    override fun onResume()")
    check("onCreate found", iCreate >= 0, true)
    check("guard right after super.onCreate", iGuard > iCreate && iGuard < ma.indexOf("nightMask = resources", iCreate), true)
    check("guard before lane-T:launcher (when lane T is in the tree)", iT < 0 || iGuard < iT, true)
    check("guard not in onResume", iResume < 0 || iGuard < iResume, true)
    check("one guard", Regex("lane-C2:obs4").findAll(ma).count(), 1)
    val g = if (iGuard >= 0) ma.substring(iGuard, ma.indexOf("            return\n        }\n", iGuard).coerceAtLeast(iGuard)) else ""
    for (need in listOf("savedInstanceState == null", "!isTaskRoot", "Intent.ACTION_MAIN", "Intent.CATEGORY_LAUNCHER",
            "appTasks", "taskInfo.taskId == taskId", "getOrDefault(false)", "finish()"))
        check("guard has $need", g.contains(need), true)
}

fun main() {
    zh1Tests()
    targetTests()
    tplTests()
    sitesTests()
    familyTests()
    obs4Tests()
    fxbObs3Tests(); fxbSeriesTests(); fxbObs6Tests(); fxbA11yTests(); fxbZh2Tests(); fxbObs1Tests(); fxbNit1Tests()
    fxbBarTests(); fxbConfirmTests(); fxbNit4Tests(); fxbSamTests(); fxbVolTests()
    println("C2 TEST groups: " + counts.entries.joinToString(", ") { "${it.key}=${it.value}" })
    println("C2 TEST: $passes passed, $fails failed")
    if (fails > 0) kotlin.system.exitProcess(1)
}

// ============================================================================================ Wakelu 1.0 lane FXB
// fxb-* groups (lane FXB, Nov 10 2026; carry-overs of 0.2 / 0.3). The pure rules are reached
// by REFLECTION, so this file still compiles against a tree without the fixes (the failing-first run on the 0.4 base):
// a missing method is a FAIL line, never a compile error. UI-only fixes: source witnesses (+ the dp math in
// record.md).
fun fxbCls(name: String): Class<*>? = try { Class.forName(name) } catch (t: Throwable) { null }
fun fxbObj(name: String): Any? = try { fxbCls(name)?.getField("INSTANCE")?.get(null) } catch (t: Throwable) { null }
fun fxbMethod(cls: String, name: String, vararg types: Class<*>): java.lang.reflect.Method? =
    try { fxbCls(cls)?.getMethod(name, *types) } catch (t: Throwable) { println("NOTE fxbMethod $cls.$name: $t"); null }
/** One public instance method by its exact JVM type, as a method handle. Class.getMethod() loads the types of EVERY
 *  public method of the class, so on a class that also has android.* signatures (X02Fmt, X02RepeatSheet, BarLabelFit)
 *  it fails in this runner (run 20261110T164943Z-db10-fxb-c2-fxb1-56cf: "exists: got=false" with the method in the jar);
 *  a handle resolves only this method's own types (App2Test's fx1 helpers do the same). */
fun fxbH(cls: String, name: String, ret: Class<*>, vararg types: Class<*>): java.lang.invoke.MethodHandle? {
    val c = fxbCls(cls) ?: return null
    return try { java.lang.invoke.MethodHandles.publicLookup().findVirtual(c, name, java.lang.invoke.MethodType.methodType(ret, types)) }
    catch (t: Throwable) { println("NOTE fxbH $cls.$name: $t"); null }
}
fun fxbCall(h: java.lang.invoke.MethodHandle?, recv: Any?, vararg args: Any?): Any? =
    if (h == null || recv == null) "MISSING" else try { h.invokeWithArguments(listOf(recv) + args.toList()) } catch (t: Throwable) { "THREW $t" }
fun fxbGet(o: Any?, prop: String): Any? = try { o?.javaClass?.getMethod("get" + prop.replaceFirstChar { it.uppercase() })?.invoke(o) } catch (t: Throwable) { null }
fun fxbInvoke(m: java.lang.reflect.Method?, recv: Any?, vararg args: Any?): Any? =
    if (m == null) "MISSING" else try { m.invoke(recv, *args) } catch (t: java.lang.reflect.InvocationTargetException) { "THREW ${t.targetException}" }
    catch (t: Throwable) { "THREW $t" }
/** The body of the first function whose header contains [head] in [s] (up to the next line that starts a sibling
 *  declaration at the same indent), or "" when absent. */
fun fxbBody(s: String, head: String): String {
    val i = s.indexOf(head); if (i < 0) return ""
    val lineStart = s.lastIndexOf('\n', i) + 1
    val indent = s.substring(lineStart, i).takeWhile { it == ' ' }
    val end = Regex("\\n$indent(fun |private fun |override fun |internal fun |/\\*\\*|// ---)").find(s, i + head.length)?.range?.first ?: s.length
    return s.substring(i, end)
}

/** OBS-3 (SHOULD): never a bare "Paused" / "pause" in the app's change lines when the day is known. */
fun fxbObs3Tests() {
    group = "fxb-obs3"
    val m = fxbH("com.lulabs.wakelu.ui.x02.X02Fmt", "pauseUntilOf", java.time.LocalDate::class.java, com.lulabs.wakelu.backup.Change::class.java)
    val fmt = fxbObj("com.lulabs.wakelu.ui.x02.X02Fmt")
    check("X02Fmt.pauseUntilOf exists", m != null, true)
    val d = java.time.LocalDate.of(2026, 11, 17)
    val a = com.lulabs.wakelu.engine.Alarm(id = 1, hour = 7, minute = 0, label = "Gym")
    val pa = com.lulabs.wakelu.backup.ChangeAction.PAUSE
    fun ch(after: com.lulabs.wakelu.engine.Alarm?, req: com.lulabs.wakelu.backup.ExternalChange?, action: com.lulabs.wakelu.backup.ChangeAction = pa) =
        com.lulabs.wakelu.backup.Change(seq = 1, at = 0, by = "agent:qa", action = action, before = a, after = after, request = req)
    check("applied pause: the alarm's pausedUntil", fxbCall(m, fmt, ch(a.copy(pausedUntil = d), null)), d)
    check("refused / waiting pause with no after: the request's date",
        fxbCall(m, fmt, ch(null, com.lulabs.wakelu.backup.ExternalChange.PauseUntil("u", d))), d)
    check("after wins over the request", fxbCall(m, fmt, ch(a.copy(pausedUntil = d), com.lulabs.wakelu.backup.ExternalChange.PauseUntil("u", d.plusDays(1)))), d)
    check("old entry with no date anywhere: null (only then the short form)", fxbCall(m, fmt, ch(null, null)), null)
    check("a resume request (until = null) is not a pause date", fxbCall(m, fmt, ch(null, com.lulabs.wakelu.backup.ExternalChange.PauseUntil("u", null))), null)
    check("not a PAUSE entry: null", fxbCall(m, fmt, ch(a.copy(pausedUntil = d), null, com.lulabs.wakelu.backup.ChangeAction.EDIT)), null)
    val x = src("ui/x02/X02Fmt.kt")
    val logPause = x.substringAfter("ChangeAction.PAUSE -> {", "").substringBefore("ChangeAction.RESUME", "")
    check("log line: the date comes from pauseUntilOf", logPause.contains("val until = pauseUntilOf(c)"), true)
    // RC8 QE6-S1: request() also takes the days-off date unit; locate it by the stable part of its signature
    val req = fxbBody(x, "private fun request(ctx: Context, c: Change, today: LocalDate, unit: (String) -> String)")
    val reqPause = req.substringAfter("ChangeAction.PAUSE ->", "").substringBefore("ChangeAction.RESUME", "")
    check("refused / rejected line: pause_until with objEnd + obj(day) when the date is known",
        listOf("val u = pauseUntilOf(c)", "if (u == null) ctx.getString(R.string.x02_req_pause, a)",
            "ctx.getString(R.string.x02_req_pause_until, objEnd(ctx, a), obj(ctx, day(ctx, u, today)))").filter { !reqPause.contains(it) }, emptyList<String>())
    check("app surfaces with a pause say until when (EN)", listOf("main_paused", "main_paused_toast", "edit_paused_title", "edit_paused_toast")
        .map { (xmlStr("values", if (it.startsWith("edit")) "strings_edit.xml" else "strings.xml", it) ?: "").contains("until %1\$s") }, listOf(true, true, true, true))
    check("zh pause-until templates (F17 forms kept)", listOf(xmlStr("values-zh-rTW", "strings_02.xml", "x02_req_pause_until"),
        xmlStr("values-zh-rTW", "strings_02.xml", "x02_log_pause_until")).map { it?.contains("至") }, listOf(true, true))
}

/** Remembered series (SHOULD, QA-EMU-vc14 FAIL #20). */
fun fxbSeriesTests() {
    group = "fxb-series"
    val S = com.lulabs.wakelu.engine.Series::class.java
    val m = fxbCls("com.lulabs.wakelu.ui.x02.X02RepeatSheet\$Start")?.let { fxbH("com.lulabs.wakelu.ui.x02.X02RepeatSheet", "startState", it, Int::class.javaPrimitiveType!!, S, S) }
    val o = fxbObj("com.lulabs.wakelu.ui.x02.X02RepeatSheet")
    check("X02RepeatSheet.startState exists", m != null, true)
    val HOURLY = com.lulabs.wakelu.engine.Series.HOURLY
    val REPEAT = com.lulabs.wakelu.engine.Series.REPEAT
    val rep55 = com.lulabs.wakelu.engine.Series(5, 5)
    val h2x4 = com.lulabs.wakelu.engine.Series(120, 4, HOURLY)
    fun st(start: Int, cur: com.lulabs.wakelu.engine.Series?, rem: com.lulabs.wakelu.engine.Series?): List<Any?> {
        val r = fxbCall(m, o, start, cur, rem)
        return listOf(fxbGet(r, "mode"), fxbGet(r, "rep"), fxbGet(r, "interval"), fxbGet(r, "until"))
    }
    val start = 22 * 60
    check("Repeat Off + earlier \"Then every 5 min, 5 more\": mode stays Off, the option opens on 5 / 5",
        st(start, null, rep55), listOf(-1, rep55, 180, (start + 720) % 1440))
    check("Repeat Off + earlier Every 2 h x 4: Off, Every-N-hours opens on 2 h until 6:00 AM",
        st(start, null, h2x4), listOf(-1, com.lulabs.wakelu.engine.Series(10, 3), 120, (start + 480) % 1440))
    check("nothing remembered: the defaults (10 min / 3 more; 3 h, 12 h span)",
        st(start, null, null), listOf(-1, com.lulabs.wakelu.engine.Series(10, 3), 180, (start + 720) % 1440))
    check("the alarm's own series wins over the remembered one", st(start, rep55, com.lulabs.wakelu.engine.Series(15, 2)),
        listOf(REPEAT, rep55, 180, (start + 720) % 1440))
    check("own Then-every + remembered Every-N-hours: each option keeps its own values", st(start, rep55, h2x4),
        listOf(REPEAT, rep55, 120, (start + 480) % 1440))
    check("own Every-N-hours: mode / interval / until from it, Then-every opens on the remembered 5 / 5", st(6 * 60, h2x4, rep55),
        listOf(HOURLY, rep55, 120, (6 * 60 + 480) % 1440))
    val wire = src("ui/edit/X02EditWire.kt")
    check("the editor row passes lastSeries as the remembered series",
        wire.contains("X02RepeatSheet.show(this, draft.hour, draft.minute, draft.series, lastSeries) { s ->"), true)
    check("the pick still updates lastSeries", wire.contains("draft = draft.copy(series = s); if (s != null) lastSeries = s"), true)
    val ea = src("ui/EditAlarmActivity.kt")
    check("lastSeries survives a recreate (F13 K_LAST_SERIES)", listOf("lastSeries = draft.series ?: r?.lastSeries ?: EditLogic.DEFAULT_SERIES",
        "EditState.writeSeries(outState, EditState.K_LAST_SERIES, lastSeries)").filter { !ea.contains(it) }, emptyList<String>())
    val sh = src("ui/x02/X02RepeatSheet.kt")
    check("show() opens from startState", listOf("remembered: Series? = null", "val st = startState(start, current, remembered)",
        "var mode = st.mode", "var rep = st.rep", "var interval = st.interval", "var until = st.until").filter { !sh.contains(it) }, emptyList<String>())
}

/** OBS-6: the Days off holiday checklist, soonest first. */
fun fxbObs6Tests() {
    group = "fxb-obs6"
    val H = com.lulabs.wakelu.daysoff.Holidays
    val m = fxbMethod("com.lulabs.wakelu.daysoff.DaysOffExtKt", "byNextObserved", H::class.java, java.time.LocalDate::class.java, List::class.java)
    check("Holidays.byNextObserved exists", m != null, true)
    fun order(d: String, keys: List<String> = H.ALL): Any? = fxbInvoke(m, null, H, java.time.LocalDate.parse(d), keys)
    fun oracle(d: String, keys: List<String> = H.ALL): List<String> {
        val f = java.time.LocalDate.parse(d)
        return keys.withIndex().sortedWith(compareBy<IndexedValue<String>>({ H.nextObserved(it.value, f) == null },
            { H.nextObserved(it.value, f) }, { it.index })).map { it.value }
    }
    val nov10 = order("2026-11-10") as? List<*>
    check("2026-11-10: Veterans Day (Wed Nov 11), Thanksgiving, the Friday after, Christmas Eve, Christmas, New Year's Day first",
        nov10?.take(6), listOf(H.VETERANS, H.THANKSGIVING, H.THANKSGIVING_FRIDAY, H.CHRISTMAS_EVE, H.CHRISTMAS, H.NEW_YEAR))
    check("2026-11-10: Columbus Day (Oct 11, 2027) last", nov10?.lastOrNull(), H.COLUMBUS)
    check("2026-11-12: Veterans Day moves to the end (Nov 11, 2027)", (order("2026-11-12") as? List<*>)?.lastOrNull(), H.VETERANS)
    var bad = 0
    var d = java.time.LocalDate.parse("2026-01-01")
    while (d.year < 2029) { if (order(d.toString()) != oracle(d.toString())) bad++; d = d.plusDays(1) }
    check("every day 2026-2028: == sort by nextObserved (ties / unknown keep ALL order)", bad, 0)
    check("a permutation of ALL, each key once", (nov10 ?: emptyList<Any>()).toSet() == H.ALL.toSet() && nov10?.size == H.ALL.size, true)
    check("unknown key last, others still by date", order("2026-11-10", listOf("us.bogus", H.CHRISTMAS, H.VETERANS)), listOf(H.VETERANS, H.CHRISTMAS, "us.bogus"))
    check("Holidays.ALL (frozen display list) unchanged", H.ALL.first() to H.ALL.size, H.NEW_YEAR to 13)
    val act = src("ui/x02/DaysOffActivity.kt")
    check("the Days off screen lists Holidays.byNextObserved(t)", act.contains("for (key in Holidays.byNextObserved(t))") && !act.contains("for (key in Holidays.ALL)"), true)
}

/** NIT-a11y-1: the two Days off lists' delete buttons say which list. */
fun fxbA11yTests() {
    group = "fxb-a11y"
    val en = listOf("x10b_do_delete_off_a11y", "x10b_do_delete_work_a11y").map { xmlStr("values", "strings_10fxb.xml", it) }
    val zh = listOf("x10b_do_delete_off_a11y", "x10b_do_delete_work_a11y").map { xmlStr("values-zh-rTW", "strings_10fxb.xml", it) }
    check("EN", en, listOf("Delete day off %1\$s", "Delete work day %1\$s"))
    check("zh", zh, listOf("刪除休假日 %1\$s", "刪除照常上班日 %1\$s"))
    val act = src("ui/x02/DaysOffActivity.kt")
    val ranges = fxbBody(act, "private fun renderRanges(")
    val work = fxbBody(act, "private fun renderWorkdays(")
    check("range rows use the day-off description", ranges.contains("R.string.x10b_do_delete_off_a11y, title") && !ranges.contains("x02_do_delete_a11y"), true)
    check("work-day rows use the work-day description", work.contains("R.string.x10b_do_delete_work_a11y, title") && !work.contains("x02_do_delete_a11y"), true)
    check("no screen code uses the shared description any more", act.contains("x02_do_delete_a11y"), false)
}

/** NIT-zh-2: 晨曦時鐘, not 「Wakelu」, in the zh 0.2 strings (backup screen + wiring); EN keeps "Wakelu". */
val FXB_ZH2 = mapOf(
    "strings_02.xml" to listOf("x02_wc_note", "x02_srs_perm_note", "x02_bk_restore_sub", "x02_bk_saved_from", "x02_bk_from",
        "x02_bk_auto_note", "x02_bk_privacy_note", "x02_bk_err_too_big", "x02_bk_err_not_backup", "x02_bk_err_too_new", "x02_rc_note"),
    "strings_02a.xml" to listOf("x02a_dl_bad", "x02a_dl_refused", "x02a_restored_system", "x02a_ext_refused", "x02f4_cant"))
fun fxbZh2Tests() {
    group = "fxb-zh2"
    for ((file, names) in FXB_ZH2) {
        val body = resText("values-zh-rTW", file).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        check("$file: no 「Wakelu」 left in zh values", Regex("Wakelu(?! Link)").containsMatchIn(body), false)
        for (n in names) {
            val zh = xmlStr("values-zh-rTW", file, n) ?: ""
            check("$n zh names 晨曦時鐘", zh.contains("晨曦時鐘"), true)
            check("$n zh: no word space between 晨曦時鐘 and a CJK neighbour", Regex("$CJK 晨曦時鐘|晨曦時鐘 $CJK").containsMatchIn(zh), false)
            check("$n EN still says Wakelu", (xmlStr("values", file, n) ?: "").contains("Wakelu"), true)
        }
    }
    check("version placeholder keeps its space (Latin)", listOf(xmlStr("values-zh-rTW", "strings_02.xml", "x02_bk_saved_from"),
        xmlStr("values-zh-rTW", "strings_02.xml", "x02_bk_from")), listOf("%1\$s 由晨曦時鐘 %2\$s 儲存", "來自晨曦時鐘 %1\$s"))
}

/** OBS-1 (QA-EMU-17): a Missed notice from a zone / clock change says why (the EZ ruling itself stays). */
fun fxbObs1Tests() {
    group = "fxb-obs1"
    check("strings EN", listOf("x10b_missed_zone", "x10b_missed_clock").map { xmlStr("values", "strings_10fxb.xml", it) }, listOf("time zone changed", "clock changed"))
    check("strings zh", listOf("x10b_missed_zone", "x10b_missed_clock").map { xmlStr("values-zh-rTW", "strings_10fxb.xml", it) }, listOf("時區已變更", "時間已變更"))
    val n = src("alarm/Notifs.kt")
    val all = fxbBody(n, "fun postMissedAll(")
    val one = fxbBody(n, "fun postMissed(ctx: Context")
    // 1.0 FXR (REL N2): why applies only when whyIf (the shown ring) says so; null whyIf = always (as before)
    check("postMissedAll passes why through", all.contains("why: String? = null") && all.contains("whyIf: ((Ring) -> Boolean)? = null") &&
        all.contains("postMissed(ctx, a, ring, count = g.size, why = if (whyIf == null || whyIf(ring)) why else null)"), true)
    check("postMissed appends \" · why\" (not on the no-answer form)", listOf("why: String? = null",
        "val text = if (why.isNullOrEmpty() || noAnswer) text1 else text1 + \" · \" + why").filter { !one.contains(it) }, emptyList<String>())
    val repo = src("data/AlarmRepo.kt")
    val occ = fxbBody(repo, "fun onClockChanged(")
    check("onClockChanged: zone change -> \"time zone changed\", TIME_SET -> \"clock changed\"",
        occ.contains("Notifs.postMissedAll(ctx, r.missed, ctx.getString(if (zoneChanged) R.string.x10b_missed_zone else R.string.x10b_missed_clock)) {"), true)
    check("onClockChanged: the suffix only for rings the change skipped (FXR REL N2)",
        occ.contains("com.lulabs.wakelu.alarm.EventGuards.missedByClockChange(it.at, wallNow, up)") &&
        occ.contains("val wallNow = System.currentTimeMillis(); val up = android.os.SystemClock.elapsedRealtime()"), true)
    check("onClockChanged: zone settle still runs before the due pass (EZ unchanged)", occ.indexOf("ZoneHop.settle") in 0 until occ.indexOf("AlarmScheduler.fireDue(ctx)"), true)
    check("boot / late RING pass unchanged (no why)", src("alarm/AlarmReceiver.kt").contains("Notifs.postMissedAll(ctx, r.missed)   //"), true)
}

/** NIT-1 (QA-EMU-17 R2): the Sunrise line2 never starts its second line with 「·」. */
fun fxbNit1Tests() {
    group = "fxb-nit1"
    val m = fxbMethod("com.lulabs.wakelu.ui.x02.BigClock", "glueLastDot", String::class.java)
    val o = fxbObj("com.lulabs.wakelu.ui.x02.BigClock")
    check("BigClock.glueLastDot exists", m != null, true)
    val nb = "\u00A0"
    check("EN", fxbInvoke(m, o, "Gym · in 4 min"), "Gym$nb· in 4 min")
    check("zh, clipped label", fxbInvoke(m, o, "QA17-LONG-LAB\u2026 · 4 分鐘後"), "QA17-LONG-LAB\u2026$nb· 4 分鐘後")
    check("a label with its own \" · \": only the separator (the last one)", fxbInvoke(m, o, "A · B · in 4 min"), "A · B$nb· in 4 min")
    check("no separator: unchanged", fxbInvoke(m, o, "in 4 min"), "in 4 min")
    check("idempotent", listOf(fxbInvoke(m, o, "Gym$nb· in 4 min"), fxbInvoke(m, o, "A · B$nb· in 4 min")), listOf("Gym$nb· in 4 min", "A · B$nb· in 4 min"))
    check("the separator template is still \"%1\$s · %2\$s\" in both languages",
        listOf(xmlStr("values", "strings_02.xml", "x02_dot"), xmlStr("values-zh-rTW", "strings_02.xml", "x02_dot")), listOf("%1\$s · %2\$s", "%1\$s · %2\$s"))
    val sr = src("ui/x02/SunriseActivity.kt")
    check("shown line and fit check both glue", listOf("if (l.isEmpty()) inText else BigClock.glueLastDot(getString(R.string.x02_dot, l, inText))",
        "val text = BigClock.glueLastDot(line)", "StaticLayout.Builder.obtain(text, 0, text.length, v.paint, w)").filter { !sr.contains(it) }, emptyList<String>())
}

/** QE2b NIT-2: the bottom bar's labels break between words only (font 2.0 "Pau / se"). */
fun fxbBarTests() {
    group = "fxb-bar"
    val o = fxbObj("com.lulabs.wakelu.ui.kit.BarLabelFit")
    val pieces = fxbH("com.lulabs.wakelu.ui.kit.BarLabelFit", "pieces", List::class.java, String::class.java)
    val size = fxbH("com.lulabs.wakelu.ui.kit.BarLabelFit", "sizePx", Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!)
    check("BarLabelFit.pieces / sizePx exist", pieces != null && size != null, true)
    check("EN words", fxbCall(pieces, o, "Pause until\u2026"), listOf("Pause", "until\u2026"))
    check("zh: every CJK character its own piece", fxbCall(pieces, o, "暫停至\u2026"), listOf("暫", "停", "至", "\u2026"))
    check("zh move", fxbCall(pieces, o, "移至群組"), listOf("移", "至", "群", "組"))
    check("no-break space stays inside", fxbCall(pieces, o, "a\u00A0b c"), listOf("a\u00A0b", "c"))
    // emulator 360 dp, 5 slots: (360 - 2*8) / 5 - 2*2 = 64.8 dp of text room; font 2.0: 12 sp -> 24 dp text
    check("fits: unchanged", fxbCall(size, o, 24f, 40f, 64.8f), 24f)
    val s = fxbCall(size, o, 24f, 69f, 64.8f) as? Float ?: -1f
    check("\"Delete\" ~69 dp at 24 dp in 64.8 dp: shrunk just enough (22.4 dp)", s > 22.3f && s < 22.6f && 69f * s / 24f <= 64.8f, true)
    check("never below 60 %", fxbCall(size, o, 24f, 300f, 64.8f), 24f * 0.6f)
    check("unknown room / width: unchanged", listOf(fxbCall(size, o, 24f, 69f, 0f), fxbCall(size, o, 24f, 0f, 64.8f)), listOf(24f, 24f))
    val F = Float::class.javaPrimitiveType!!
    val fit = fxbH("com.lulabs.wakelu.ui.kit.BarLabelFit", "fitSize", F, F, F, F, F, Function1::class.java)
    check("BarLabelFit.fitSize exists", fit != null, true)
    // "Move to group": widest piece "group" fits at 24 dp, but "to group" (~89.5 dp at 24) needs <= 64.8 for 2 lines -> <= 17.4 dp
    val two: (Float) -> Boolean = { px -> 89.5f * px / 24f <= 64.8f }
    val mv = fxbCall(fit, o, 24f, 61.7f, 64.8f, 1f, two) as? Float ?: -1f
    check("Move to group: steps down 1 dp at a time until 2 lines fit (17 dp)", mv, 17f)
    check("fits at once: no step", fxbCall(fit, o, 24f, 40f, 64.8f, 1f, { _: Float -> true }), 24f)
    check("never fits: stops at the 60 % floor (ellipsis as before)", fxbCall(fit, o, 24f, 40f, 64.8f, 1f, { _: Float -> false }), 15f)
    val ui = src("ui/kit/Ui.kt")
    val bar = fxbBody(ui, "fun setBottomBarActions(")
    check("Ui.setBottomBarActions: labels still 12 sp / maxLines 2, collected, then BarLabelFit.attachBar(bar, labels, 12f)",
        listOf("text(ctx, a.label, 12f, R.color.db_text, 500)", "maxLines = 2", "labels.add(this)", "BarLabelFit.attachBar(bar, labels, 12f)")
            .filter { !bar.contains(it) }, emptyList<String>())
    val f = src("ui/kit/BarLabelFit.kt")
    check("attachBar: no hyphenation, simple breaks, measured at the label's sp, ONE size for the bar", listOf("Layout.HYPHENATION_FREQUENCY_NONE",
        "Layout.BREAK_STRATEGY_SIMPLE", "TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)", "val want = labels.indices.minOf { i ->",
        "for (tv in labels) tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, want)", "installed.remove(bar)?.get()?.let { bar.removeOnLayoutChangeListener(it) }")
        .filter { !f.contains(it) }, emptyList<String>())
    // 1.0 FXR (CODE S1): the WeakHashMap value is a WeakReference (a strong value keeps its key, the bar, alive), and the
    // listener uses its `v` (never `bar`) for resources + post
    val lb = f.indexOf("override fun onLayoutChange(").let { i -> val e = f.indexOf("installed[bar] =", maxOf(i, 0)); if (i < 0 || e < 0) "" else f.substring(i, e) }
    check("attachBar: map value weak, listener body never names bar", listOf(
        f.contains("WeakHashMap<View, WeakReference<View.OnLayoutChangeListener>>()"), f.contains("installed[bar] = WeakReference(l)"),
        f.contains("import java.lang.ref.WeakReference"), lb.isNotEmpty() && !Regex("\\bbar\\b").containsMatchIn(lb),
        lb.contains("v.resources.displayMetrics"), lb.contains("v.post {")), List(6) { true })
}

/** QE2b NIT-1 (scrollbar on a cut confirm list) + NIT-3 (the waiting card's Recents task). */
fun fxbConfirmTests() {
    group = "fxb-confirm"
    val a = src("ui/x02/DeepLinkConfirmActivity.kt")
    val part = fxbBody(a, "private fun part(content: View)")
    check("part(): an explicit 4 dp thumb in db_text_off, scrollbar on", listOf("isVerticalScrollBarEnabled = true",
        "scrollBarSize = dp(this@DeepLinkConfirmActivity, 4)",
        "verticalScrollbarThumbDrawable = Ui.round(this@DeepLinkConfirmActivity, Ui.color(this@DeepLinkConfirmActivity, R.color.db_text_off), 2f)",
        "isVerticalFadingEdgeEnabled = true").filter { !part.contains(it) }, emptyList<String>())
    check("ConfirmCardColumn still keeps a cut part's scrollbar on screen", src("ui/x02/ConfirmCardFit.kt").contains("if (ls.isScrollbarFadingEnabled == s.listScrolls) ls.isScrollbarFadingEnabled = !s.listScrolls"), true)
    val oc = fxbBody(a, "override fun onCreate(")
    check("a waiting card's task is labelled after its UI is built (not the expired card)",
        oc.indexOf("try { setTaskDescription(waitingTask()) } catch (t: Throwable) { }") > oc.indexOf("setContentView(build(pendings))") &&
            oc.indexOf("setContentView(build(pendings))") > oc.indexOf("showExpired()"), true)
    check("label = app name · waiting", a.contains("getString(R.string.x02_dot, getString(R.string.app_name), getString(R.string.x10b_task_waiting))"), true)
    check("strings", listOf(xmlStr("values", "strings_10fxb.xml", "x10b_task_waiting"), xmlStr("values-zh-rTW", "strings_10fxb.xml", "x10b_task_waiting")),
        listOf("Waiting for your OK", "等你確認"))
}

/** QE1 NIT-4 (out-of-domain one-line edit in link/LinkCopy.kt): a series alarm's delete prompt lists its series. */
fun fxbNit4Tests() {
    group = "fxb-nit4"
    val L = com.lulabs.wakelu.link.LinkCopy
    val del = com.lulabs.wakelu.backup.ChangeAction.DELETE
    val plain = com.lulabs.wakelu.engine.Alarm(id = 1, hour = 9, minute = 30, label = "QE owner C")
    val hourly = plain.copy(hour = 12, minute = 30, series = com.lulabs.wakelu.engine.Series(180, 3, com.lulabs.wakelu.engine.Series.HOURLY))
    val dated = plain.copy(date = java.time.LocalDate.of(2026, 11, 20))
    fun fields(a: com.lulabs.wakelu.engine.Alarm) = L.approvalLines(del, a, null) { "" }.map { it.field }
    check("plain delete unchanged: time, days, label", fields(plain), listOf(L.F_TIME, L.F_DAYS, L.F_LABEL))
    check("dated delete unchanged: time, days, date, label", fields(dated), listOf(L.F_TIME, L.F_DAYS, L.F_DATE, L.F_LABEL))
    check("series delete: + its series, last (notification's first 3 lines unchanged)", fields(hourly), listOf(L.F_TIME, L.F_DAYS, L.F_LABEL, L.F_SERIES))
    check("series line carries the canonical value, before only", L.approvalLines(del, hourly, null) { "" }.last().let { it.before to it.after }, "1:180:3" to null)
    check("deletes still never get one-tap Allow", L.notifPlan("delete", L.approvalLines(del, hourly, null) { "" }.map { com.lulabs.wakelu.link.LinkCopy.Detail.Field(it) }).allow, false)
}

/** Samsung Alarm-check copy (0.1.1 leftover): the path stays, plus a search fallback that works for every label. */
fun fxbSamTests() {
    group = "fxb-sam"
    val en = xmlStr("values", "strings_alarm.xml", "h_sam_d") ?: ""
    val zh = xmlStr("values-zh-rTW", "strings_alarm.xml", "h_sam_d") ?: ""
    check("EN keeps the One UI 7/8 path + adds the search fallback", listOf("Settings › Battery › Background usage limits › Never sleeping apps",
        "search Settings for “sleeping”", "%1\$s").filter { !en.contains(it) }, emptyList<String>())
    check("zh keeps the path + adds the search fallback", listOf("設定 › 電池 › 背景使用限制 › 永不休眠的應用程式", "在「設定」中搜尋「休眠」", "%1\$s")
        .filter { !zh.contains(it) }, emptyList<String>())
    check("one placeholder each", listOf(Regex("%1\\\$s").findAll(en).count(), Regex("%1\\\$s").findAll(zh).count()), listOf(1, 1))
}

/** OBS-18-1 (QA-EMU-18): a drag DOWN toward 0 plays nothing while moving; release at > 0 plays the final level once. */
fun fxbVolTests() {
    group = "fxb-vol"
    val B = Boolean::class.javaPrimitiveType!!; val I = Int::class.javaPrimitiveType!!
    val now = fxbMethod("com.lulabs.wakelu.ui.edit.VolumePreviewRule", "startNow", B, I, I, B)
    val rel = fxbMethod("com.lulabs.wakelu.ui.edit.VolumePreviewRule", "startOnRelease", B, I, B)
    val o = fxbObj("com.lulabs.wakelu.ui.edit.VolumePreviewRule")
    check("VolumePreviewRule exists", now != null && rel != null, true)
    check("drag from 70 down to 66: no preview while moving", fxbInvoke(now, o, true, 70, 66, false), false)
    check("drag from 70 up to 72: live preview (as before)", fxbInvoke(now, o, true, 70, 72, false), true)
    check("drag down then back above the start: plays", fxbInvoke(now, o, true, 70, 71, false), true)
    check("not a drag (tap / keys): plays", fxbInvoke(now, o, false, -1, 40, false), true)
    check("0 never starts one", listOf(fxbInvoke(now, o, false, -1, 0, false), fxbInvoke(now, o, true, 70, 0, false)), listOf(false, false))
    check("already playing: no second start", fxbInvoke(now, o, true, 30, 50, true), false)
    check("release at 30 after a held-back drag: one preview", fxbInvoke(rel, o, true, 30, false), true)
    check("release at 0: silent", fxbInvoke(rel, o, true, 0, false), false)
    check("release after a live (upward) drag: nothing new", fxbInvoke(rel, o, false, 80, true), false)
    val r = src("ui/edit/EditRows.kt")
    check("VolumeListener uses the rule (start, release, deferred)", listOf("startP = sb.progress",
        "if (VolumePreviewRule.startOnRelease(deferred, p, playing))", "else if (VolumePreviewRule.startNow(dragging, startP, p, playing))",
        "else deferred = true", "if (p <= 0) { playing = false; act.stopPreview(); return }").filter { !r.contains(it) }, emptyList<String>())
}
