package com.lulabs.wakelu.test.clocks.a2

import com.lulabs.wakelu.clocks.rt.QuickTimerModel
import com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown
import com.lulabs.wakelu.clocks.timer.TimerPhrase
import java.io.File
import java.nio.charset.Charset
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

/*
 * Review-fix wave 1 (fix lane F4) checks for lane A2:
 *   fx-ends    QuickTimerModel.endsLength: an Ends line exactly for Ready and a tapped Choose (R2-N3).
 *   fx-tick    QuickTimerModel.tickDelay: hand-computed table + a seeded oracle that finds the FIRST instant the
 *              rendered Ends line can change (java.time: the end's local date + HH:mm + offset, and whether it is still
 *              "today" for now's local date) by a 1-second scan + millisecond bisection, over 8 zones incl. +05:45,
 *              +12:45, 30-min DST, and nights around local midnight. Property: every tick lands at most TICK_SLACK_MS
 *              after the first change, never later; 3 chained ticks per case.
 *   fx-strings the tree's strings_clocks_a2.xml (EN = zh names, same placeholders, Big5 family, no em dash, no dangling
 *              例如) and the exact R2-M7 / S2 / S6 / S9 wording, rendered.
 *   fx-snack   R2-M6: the quick-add snackbar's colours read from the tree (U2's clocks_u2_snack_* + base db_*), WCAG 2.x
 *              contrast in light AND dark: text / action / action pressed (kit ripple db_accent @ 0x22) >= 4.5:1, pill
 *              vs page and vs card >= 3:1 (non-text, 1.4.11). The measured values are printed into the summary.
 * The tree root comes from -Dwakelu.root (tools/clocks_a2_test.sh passes it).
 */
object Fix1 {
    // MIN, H and ok(ms, name) are Main.kt's top-level helpers.
    fun run() {
        group = "fx-ends"; ends()
        group = "fx-tick"; tickTable(); tickOracle(4000, 0x0A2F1L)
        group = "fx-strings"; strings()
        group = "fx-snack (R2-M6)"; snack()
    }

    private fun ends() {
        check("Ready -> its length", QuickTimerModel.endsLength(Shown.Ready(ok(10 * MIN))), 10 * MIN)
        val ch = listOf(ok(10 * MIN), ok(10 * H), ok(10_000))
        check("Choose + tapped chip -> that length", QuickTimerModel.endsLength(Shown.Choose(ch, ok(10 * H))), 10 * H)
        check("Choose without a tap -> no Ends line", QuickTimerModel.endsLength(Shown.Choose(ch, null)), null)
        check("Problem -> no Ends line", QuickTimerModel.endsLength(Shown.Problem(TimerPhrase.FailReason.NO_LENGTH)), null)
        check("not a timer -> no Ends line", QuickTimerModel.endsLength(null), null)
        check("timer 10 + chip via shown()", QuickTimerModel.endsLength(QuickTimerModel.shown(QuickTimerModel.parse("timer 10"), ok(10 * H))), 10 * H)
        check("timer 10 min via shown()", QuickTimerModel.endsLength(QuickTimerModel.shown(QuickTimerModel.parse("timer 10 min"), null)), 10 * MIN)
    }

    private val LA: ZoneId = ZoneId.of("America/Los_Angeles")
    private fun at(local: String, z: ZoneId = LA): Long {
        val p = local.split('T'); val t = p[1].split(':')
        val sec = t[2].toDouble()
        return ZonedDateTime.of(LocalDate.parse(p[0]), LocalTime.of(t[0].toInt(), t[1].toInt(), sec.toInt(),
            Math.round((sec - sec.toInt()) * 1000).toInt() * 1_000_000), z).toInstant().toEpochMilli()
    }

    private fun tickTable() {
        val s = QuickTimerModel.TICK_SLACK_MS
        check("slack is 50 ms", s, 50L)
        check("15:14:59.950 + 10 min: both boundaries in 50 ms", QuickTimerModel.tickDelay(at("2026-11-09T15:14:59.950"), 10 * MIN), 50 + s)
        check("15:15:00 + 10 min 30 s: end boundary first (30 s)", QuickTimerModel.tickDelay(at("2026-11-09T15:15:00.000"), 10 * MIN + 30_000), 30_000 + s)
        check("15:15:20 + 10 min: 40 s", QuickTimerModel.tickDelay(at("2026-11-09T15:15:20.000"), 10 * MIN), 40_000 + s)
        check("23:59:30 + 10 min 15 s: end boundary (15 s)", QuickTimerModel.tickDelay(at("2026-11-09T23:59:30.000"), 10 * MIN + 15_000), 15_000 + s)
        check("23:59:45.050 + 10 min 15 s: now's midnight first (14.95 s)", QuickTimerModel.tickDelay(at("2026-11-09T23:59:45.050"), 10 * MIN + 15_000), 14_950 + s)
        check("12:00:59 + 1 s: now's boundary (1 s), end already on a boundary", QuickTimerModel.tickDelay(at("2026-11-09T12:00:59.000"), 1_000), 1_000 + s)
        check("on a boundary + whole minutes: a full minute", QuickTimerModel.tickDelay(at("2026-11-09T12:00:00.000"), 60 * MIN), 60_000 + s)
        val ktm = ZoneId.of("Asia/Kathmandu")
        check("Kathmandu +05:45 local 10:00:00 + 1 h: a full minute", QuickTimerModel.tickDelay(at("2026-11-09T10:00:00.000", ktm), 60 * MIN), 60_000 + s)
        check("Kathmandu local 10:00:20 + 1 h: 40 s", QuickTimerModel.tickDelay(at("2026-11-09T10:00:20.000", ktm), 60 * MIN), 40_000 + s)
        check("99:59:59 timer at 08:00:00.001", QuickTimerModel.tickDelay(at("2026-11-09T08:00:00.001"), 359_999_000L), 999 + s)
    }

    /** What the Ends line depends on at instant [t]: end's local date-time to the minute (+ offset) and "today?". */
    private fun key(t: Long, len: Long, z: ZoneId): String {
        val end = Instant.ofEpochMilli(t + len).atZone(z)
        val today = Instant.ofEpochMilli(t).atZone(z).toLocalDate()
        val endMin = end.toLocalDateTime().withSecond(0).withNano(0)
        return (if (end.toLocalDate() == today) "today " else "day ") + endMin + end.offset
    }

    /** First instant in (t, t + 61 s] whose key differs from key(t): 1 s scan, then bisection (the key never returns). */
    private fun firstChange(t: Long, len: Long, z: ZoneId): Long? {
        val k0 = key(t, len, z)
        var lo = t
        var s = t + 1_000
        while (s <= t + 61_000) {
            if (key(s, len, z) != k0) {
                var a = lo; var b = s   // key(a) == k0, key(b) != k0
                while (b - a > 1) { val m = (a + b) / 2; if (key(m, len, z) == k0) a = m else b = m }
                return b
            }
            lo = s; s += 1_000
        }
        return null
    }

    var ticks = 0; var late = 0; var outOfRange = 0; var noChange = 0; var endFirst = 0; var nowFirst = 0; var midnights = 0
    private var maxStaleMs = 0L

    private fun tickOracle(n: Int, seed: Long) {
        val zones = listOf("America/Los_Angeles", "Asia/Taipei", "Asia/Kathmandu", "Asia/Kolkata", "Pacific/Chatham",
            "Australia/Lord_Howe", "America/St_Johns", "Europe/London").map { ZoneId.of(it) }
        val rnd = Random(seed)
        repeat(n) {
            val z = zones[rnd.nextInt(zones.size)]
            val len = when (rnd.nextInt(4)) {
                0 -> (1 + rnd.nextInt(120)) * 1_000L                              // seconds
                1 -> (1 + rnd.nextInt(90)) * MIN + rnd.nextInt(60) * 1_000L       // minutes + seconds
                2 -> (1 + rnd.nextInt(99)) * 3_600_000L + rnd.nextInt(3600) * 1_000L
                else -> (1 + rnd.nextInt(359_999)) * 1_000L                       // anything up to 99:59:59
            }
            val day = LocalDate.of(2026, 1, 1).plusDays(rnd.nextInt(730).toLong())
            var now = when (rnd.nextInt(4)) {
                0 -> ZonedDateTime.of(day.plusDays(1), LocalTime.MIDNIGHT, z).toInstant().toEpochMilli() - rnd.nextInt(120_000)
                else -> ZonedDateTime.of(day, LocalTime.of(rnd.nextInt(24), rnd.nextInt(60)), z).toInstant().toEpochMilli() + rnd.nextInt(60_000)
            }
            repeat(3) {
                val d = QuickTimerModel.tickDelay(now, len)
                ticks++
                if (d <= QuickTimerModel.TICK_SLACK_MS || d > 60_000 + QuickTimerModel.TICK_SLACK_MS) outOfRange++
                val f = firstChange(now, len, z)
                if (f == null) noChange++
                else {
                    if (now + d > f + QuickTimerModel.TICK_SLACK_MS) late++
                    if (now + d >= f) maxStaleMs = maxOf(maxStaleMs, now + d - f)
                    val toEnd = 60_000 - Math.floorMod(now + len, 60_000L)
                    if (toEnd <= 60_000 - Math.floorMod(now, 60_000L)) endFirst++ else nowFirst++
                    if (key(f, len, z).startsWith("today") != key(now, len, z).startsWith("today")) midnights++
                }
                now += d
            }
        }
        check("ticks run (4000 cases x 3)", ticks, 12_000)
        check("tick delay always in (slack, 60 s + slack]", outOfRange, 0)
        check("a change within 61 s always exists (the end's minute)", noChange, 0)
        check("no tick lands more than the slack after the first change", late, 0)
        check("stale time <= slack", maxStaleMs <= QuickTimerModel.TICK_SLACK_MS, true)
        check("coverage: today/tomorrow flips seen >= 50", midnights >= 50, true)
        check("coverage: now-boundary-first ticks >= 500", nowFirst >= 500, true)
        lines.add("fx-tick oracle: ticks=$ticks endFirst=$endFirst nowFirst=$nowFirst midnightFlips=$midnights maxStaleMs=$maxStaleMs late=$late")
    }

    // ------------------------------------------------------------------ resources
    private fun root(): File? = System.getProperty("wakelu.root")?.let { File(it) }?.takeIf { File(it, "app/src/main/res").isDirectory }

    private fun unesc(v: String): String {
        var s = v.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        return s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("\\@", "@")
            .replace("\\u00A0", "\u00A0")   // 1.0 FXU N11: aapt's NBSP escape (backup counts)
    }

    private fun readRes(f: File): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val text = f.readText(Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .forEach { out[it.groupValues[1]] = unesc(it.groupValues[2]) }
        Regex("<plurals name=\"([^\"]+)\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { p ->
            Regex("<item quantity=\"([a-z]+)\">(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(p.groupValues[2])
                .forEach { out[p.groupValues[1] + "#" + it.groupValues[1]] = unesc(it.groupValues[2]) }
        }
        return out
    }

    private fun base(k: String) = k.substringBefore('#')
    private fun ph(v: String): List<String> = Regex("%(\\d+\\$)?[sd]").findAll(v).map { it.value }.toList().sorted()

    private fun strings() {
        val r = root()
        check("tree root found (-Dwakelu.root)", r != null, true)
        if (r == null) return
        val res = File(r, "app/src/main/res")
        val en = readRes(File(res, "values/strings_clocks_a2.xml"))
        val zh = readRes(File(res, "values-zh-rTW/strings_clocks_a2.xml"))
        val sepEn = readRes(File(res, "values/strings_02.xml"))["x02_sep"]
        val sepZh = readRes(File(res, "values-zh-rTW/strings_02.xml"))["x02_sep"]
        check("EN names == zh names", en.keys.map { base(it) }.toSortedSet(), zh.keys.map { base(it) }.toSortedSet())
        check("27 names (unchanged: nothing renamed or deleted)", zh.keys.map { base(it) }.toSet().size, 27)
        val phBad = zh.keys.filter { k -> ph(zh[k]!!) != ph(en[k] ?: en[base(k) + "#other"] ?: "") }
        check("same placeholders per name", phBad, emptyList<String>())
        val encs = listOf("Big5", "x-windows-950").mapNotNull { n -> try { Charset.forName(n) } catch (t: Throwable) { null } }
        check("a Big5 charset exists in this JVM", encs.isNotEmpty(), true)
        // 1.0 FXU N11: U+00A0 (no-break space, layout only) isn't in Big5; the check is about Traditional characters
        check("zh Big5 family clean", zh.filter { e -> !e.value.all { c -> c == '\u00A0' || encs.any { it.newEncoder().canEncode(c) } } }.keys.toList(), emptyList<String>())
        check("no em dash left (EN + zh)", (en + zh.mapKeys { "zh:" + it.key }).filter { it.value.contains('\u2014') }.keys.toList(), emptyList<String>())
        check("no 例如 left in zh", zh.filter { it.value.contains("例如") }.keys.toList(), emptyList<String>())
        // R2-M7
        check("zh bad_number (R2-M7)", zh["clocks_a2_qa_fail_bad_number"], "看不懂這個時間長度，可以試試「計時 10 分鐘」。")
        check("zh no_length aligned (R2-M7)", zh["clocks_a2_qa_fail_no_length"], "要計時多久？可以試試「計時 10 分鐘」。")
        check("EN no_length ends like bad_number", en["clocks_a2_qa_fail_no_length"], "How long? Try \"timer 10 min\".")
        check("EN bad_number unchanged", en["clocks_a2_qa_fail_bad_number"], "Couldn't read that length. Try \"timer 10 min\".")
        // R2-S2
        // 1.0 FXU N11: a no-break space keeps the count with its noun ("4 timers" never wraps as "4 / timers")
        check("zh presets plural (R2-S2)", zh["clocks_a2_bk_presets#other"], "%d\u00A0個預設計時")
        check("zh presets renders", String.format(zh["clocks_a2_bk_presets#other"]!!, 7), "7\u00A0個預設計時")
        check("EN presets plural unchanged", listOf(en["clocks_a2_bk_presets#one"], en["clocks_a2_bk_presets#other"]), listOf("%d\u00A0preset", "%d\u00A0presets"))
        // R2-S6
        check("EN started (R2-S6)", en["clocks_a2_qa_started"], "Timer started · %1\$s")
        check("zh started (R2-S6)", zh["clocks_a2_qa_started"], "已開始計時：%1\$s")
        check("x02_sep is \" · \" (EN + zh)", listOf(sepEn, sepZh), listOf(" · ", " · "))
        check("EN started renders with words + name",
            String.format(en["clocks_a2_qa_started"]!!, String.format(en["clocks_a2_dur_m"]!!, 10)) + sepEn + "Pasta", "Timer started · 10 min · Pasta")
        check("zh started renders with words + name",
            String.format(zh["clocks_a2_qa_started"]!!, String.format(zh["clocks_a2_dur_m"]!!, 10)) + sepZh + "煮麵", "已開始計時：10 分鐘 · 煮麵")
        check("EN started 1 h 30 min",
            String.format(en["clocks_a2_qa_started"]!!, String.format(en["clocks_a2_dur_h"]!!, 1) + " " + String.format(en["clocks_a2_dur_m"]!!, 30)),
            "Timer started · 1 h 30 min")
        // R2-S9 (QuickTimerUi.refusal passes TimerEngine.MAX_TIMERS = 20 as %1$d)
        check("EN too_many renders (R2-S9)", String.format(en["clocks_a2_qa_too_many"]!!, 20), "You can run up to 20 timers. Delete one first.")
        check("zh too_many renders (R2-S9)", String.format(zh["clocks_a2_qa_too_many"]!!, 20), "最多同時使用 20 個計時器，請先刪除一個。")
        val u1en = File(res, "values/strings_clocks_u1.xml").takeIf { it.isFile }?.let { readRes(it)["clocks_u1_err_too_many"] }
        val u1zh = File(res, "values-zh-rTW/strings_clocks_u1.xml").takeIf { it.isFile }?.let { readRes(it)["clocks_u1_err_too_many"] }
        lines.add("fx-strings info (not a check; lane U1 edits it in parallel): clocks_u1_err_too_many EN=<$u1en> zh=<$u1zh>")
    }

    // ------------------------------------------------------------------ R2-M6 contrast
    private fun colors(dir: File): Map<String, String> {
        val out = HashMap<String, String>()
        dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { f ->
            Regex("<color name=\"([^\"]+)\">\\s*(#[0-9A-Fa-f]{6,8})\\s*</color>").findAll(f.readText()).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        }
        return out
    }

    private fun argb(h: String): IntArray {
        val s = h.removePrefix("#").let { if (it.length == 6) "FF$it" else it }
        return IntArray(4) { Integer.parseInt(s.substring(it * 2, it * 2 + 2), 16) }
    }

    private fun over(fg: IntArray, bg: IntArray): IntArray {
        val a = fg[0] / 255.0
        return intArrayOf(255, Math.round(fg[1] * a + bg[1] * (1 - a)).toInt(), Math.round(fg[2] * a + bg[2] * (1 - a)).toInt(),
            Math.round(fg[3] * a + bg[3] * (1 - a)).toInt())
    }

    private fun lum(c: IntArray): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(c[1]) + 0.7152 * ch(c[2]) + 0.0722 * ch(c[3])
    }

    fun cr(a: IntArray, b: IntArray): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    private fun snack() {
        val r = root() ?: run { check("tree root found (-Dwakelu.root)", false, true); return }
        val res = File(r, "app/src/main/res")
        val light = colors(File(res, "values")); val night = light + colors(File(res, "values-night"))
        val names = listOf("clocks_u2_snack_bg", "clocks_u2_snack_text", "clocks_u2_snack_action", "db_accent", "db_bg", "db_surface")
        check("snack + base colours exist (light)", names.filter { it !in light }, emptyList<String>())
        check("U2 snack colours have night variants", names.take(3).filter { it !in colors(File(res, "values-night")) }, emptyList<String>())
        val src = File(r, "app/src/main/java/com/lulabs/wakelu/clocks/rt/QuickTimerUi.kt").readText()
        check("QuickTimerUi uses U2's snack tokens, no x02_still_*", listOf("R.color.clocks_u2_snack_bg", "R.color.clocks_u2_snack_text",
            "R.color.clocks_u2_snack_action").all { src.contains(it) } && !src.contains("R.color.x02_still"), true)
        check("QuickTimerUi snack: 56 dp + padding 20/4/8/4", src.contains("bar.minimumHeight = dp(c, 56)") &&
            src.contains("bar.setPadding(dp(c, 20), dp(c, 4), dp(c, 8), dp(c, 4))"), true)
        for ((theme, m) in listOf("light" to light, "dark" to night)) {
            val bg = argb(m["clocks_u2_snack_bg"]!!); val tx = argb(m["clocks_u2_snack_text"]!!); val ac = argb(m["clocks_u2_snack_action"]!!)
            val accent = argb(m["db_accent"]!!)
            val pressedBg = over(intArrayOf(0x22, accent[1], accent[2], accent[3]), bg)
            val page = argb(m["db_bg"]!!); val card = argb(m["db_surface"]!!)
            val v = linkedMapOf("text" to cr(tx, bg), "action" to cr(ac, bg), "action pressed" to cr(ac, pressedBg),
"pill vs page" to cr(bg, page), "pill vs card" to cr(bg, card))
            lines.add("fx-snack $theme: bg=${m["clocks_u2_snack_bg"]} text=${m["clocks_u2_snack_text"]} action=${m["clocks_u2_snack_action"]} " +
                "page=${m["db_bg"]} card=${m["db_surface"]} -> " + v.entries.joinToString(", ") { "%s %.2f:1".format(it.key, it.value) })
            for ((k, x) in v) {
                val min = if (k.startsWith("pill")) 3.0 else 4.5
                check("$theme $k >= $min:1", x >= min, true)
            }
        }
    }
}
