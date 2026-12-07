package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.Phrases
import java.util.Locale

/*
 * Fix wave 3, QA04b-1: a missing phrase must never throw on the phone. Phrases(strict = false) (the default, what
 * WorldStrings.phrases builds) falls back and reports; strict (the JVM tests) still throws. Plus the three Activity
 * strings rendered through the phone's own phrase set (only Phrases.KEYS, as WorldStrings.IDS loads), EN + zh.
 */
object PhraseSoftCases {
    private val PH = Regex("%(\\d+)\\$([sd])")

    private fun threw(body: () -> Unit): Throwable? = try { body(); null } catch (t: Throwable) { t }

    fun run() {
        val us = Locale.US
        val base = mapOf("two" to "%1\$s and %2\$s", "num" to "%1\$d min", "plain" to "Now")

        // strict: the tests' mode keeps the throw
        val strict = Phrases(base, us, strict = true)
        val t1 = threw { strict.get("nope") }
        T.check("soft strict get(missing) throws IllegalStateException naming clocks_w_nope",
            t1 is IllegalStateException && t1.message == "missing phrase clocks_w_nope") { "threw $t1" }
        T.check("soft strict f(missing) throws", threw { strict.f("nope", "a") } is IllegalStateException)
        T.check("soft strict f() with too few arguments throws (Formatter)", threw { strict.f("two", "a") } is java.util.IllegalFormatException)
        T.check("soft strict f() with a wrong argument type throws (Formatter)", threw { strict.f("num", "x") } is java.util.IllegalFormatException)
        T.eq("soft strict f() formats", strict.f("two", "a", "b"), "a and b")
        T.check("soft tests' R.EN and R.ZH are strict", R.EN.strict && R.ZH.strict)

        // not strict = the phone (and the default)
        T.check("soft default Phrases is not strict", !Phrases(base, us).strict)
        val reports = ArrayList<String>()
        val asked = ArrayList<String>()
        val phone = Phrases(base, us, fallback = { k -> asked += k; if (k == "byname") "Hi %1\$s" else null },
            report = { k, why -> reports += "$k|$why" })
        T.eq("soft present key formats as usual", phone.f("two", "a", "b"), "a and b")
        T.eq("soft present key: no fallback, no report", Pair(asked.size, reports.size), Pair(0, 0))
        T.eq("soft missing key resolved by fallback (get)", phone.get("byname"), "Hi %1\$s")
        T.eq("soft missing key resolved by fallback (f)", phone.f("byname", "Ana"), "Hi Ana")
        T.check("soft fallback was asked for the key", asked.count { it == "byname" } == 2) { asked.toString() }
        T.check("soft resolved-by-fallback is reported", reports.any { it.startsWith("byname|") }) { reports.toString() }
        reports.clear()
        T.eq("soft missing key, no fallback: get -> \"\"", phone.get("sp_home"), "")
        T.eq("soft missing key, no fallback: f -> arguments joined", phone.f("sp_home", "Portland", "3:12 PM", "Sun, Nov 1"), "Portland, 3:12 PM, Sun, Nov 1")
        T.eq("soft missing key, no fallback, no args: f -> \"\"", phone.f("nope"), "")
        T.check("soft missing key is reported with its key", reports.count { it.startsWith("sp_home|") } == 2) { reports.toString() }
        reports.clear()
        T.eq("soft too few arguments -> arguments joined, no throw", phone.f("two", "a"), "a")
        T.eq("soft wrong argument type -> arguments joined, no throw", phone.f("num", "x"), "x")
        T.check("soft ill-fitting template is reported", reports.size == 2 && reports.all { it.startsWith("two|") || it.startsWith("num|") }) { reports.toString() }
        val badFb = Phrases(emptyMap(), us, fallback = { "%3\$s!" })
        T.eq("soft fallback with wrong placeholders -> arguments joined, no throw", badFb.f("x", "a", "b"), "a, b")
        val throwingFb = Phrases(emptyMap(), us, fallback = { throw IllegalStateException("boom") })
        T.eq("soft fallback that throws counts as missing (get)", throwingFb.get("x"), "")
        T.eq("soft fallback that throws counts as missing (f)", throwingFb.f("x", 1), "1")
        T.check("soft has() only sees the map", phone.has("two") && !phone.has("byname"))
        T.check("soft nothing thrown across 200 random calls (phone mode)", (0 until 200).all { i ->
            val k = listOf("two", "num", "plain", "nope", "byname")[i % 5]
            val args: Array<Any> = when (i % 4) { 0 -> arrayOf<Any>(); 1 -> arrayOf<Any>("a"); 2 -> arrayOf<Any>(1, "b"); else -> arrayOf<Any>("a", 2, 3.5) }
            threw { phone.f(k, *args); phone.get(k) } == null
        })

        // the phone's phrase set (only Phrases.KEYS) renders the three Activity strings that used to crash (QA04b-1)
        T.eq("soft phone EN sp_home (World tab header, every open)", R.EN.f("sp_home", "Portland", "3:12 PM", "Sun, Nov 1"),
            "Your time in Portland: 3:12 PM, Sun, Nov 1")
        T.eq("soft phone ZH sp_home", R.ZH.f("sp_home", "波特蘭", "下午3:12", "11月1日(週日)"), "波特蘭本地時間：11月1日(週日) 下午3:12")
        T.eq("soft phone EN sp_added (picker row already in the list)", R.EN.f("sp_added", "Tokyo, Japan"), "Tokyo, Japan, already in your list")
        T.eq("soft phone ZH sp_added", R.ZH.f("sp_added", "東京，日本"), "東京，日本，已在清單中")
        T.eq("soft phone EN alarm_your_time (Set an alarm sheet)", R.EN.f("alarm_your_time", "Sun, Nov 1", "3:12 PM"), "Sun, Nov 1 · 3:12 PM (your time)")
        T.eq("soft phone ZH alarm_your_time", R.ZH.f("alarm_your_time", "11月1日(週日)", "下午3:12"), "11月1日(週日) · 下午3:12（本地時間）")

        // every KEYS template formats strictly in both languages with arguments of its own placeholder types
        for ((name, p, xml) in listOf(Triple("EN", R.EN, R.en), Triple("ZH", R.ZH, R.zh))) {
            val bad = ArrayList<String>()
            for (k in Phrases.KEYS) {
                val tpl = xml[R.PREFIX + k]
                if (tpl == null) { bad += "$k missing"; continue }
                val ph = PH.findAll(tpl).map { it.groupValues[1].toInt() to it.groupValues[2] }.toMap()
                val n = ph.keys.maxOrNull() ?: 0
                val args: Array<Any> = Array<Any>(n) { i -> if (ph[i + 1] == "d") 7 else "x" }
                val t = threw { p.f(k, *args) }
                if (t != null) bad += "$k: $t"
            }
            T.check("soft every Phrases.KEYS template formats strictly in $name (${Phrases.KEYS.size})", bad.isEmpty()) { bad.toString() }
        }

        // the phone never builds a strict Phrases, and WorldStrings.phrases falls back by name + logs once per key
        val ws = KtScan.stripComments(R.src(PhraseScanCases.WS))
        T.check("soft drift WorldStrings.phrases builds Phrases(strict = false)", Regex("Phrases\\(m, locale\\(ctx\\), strict = false").containsMatchIn(ws))
        T.check("soft drift WorldStrings falls back by resource name", ws.contains("getIdentifier(\"clocks_w_\$k\", \"string\", pkg)"))
        T.check("soft drift WorldStrings logs a missing phrase once per key (Log.e)", ws.contains("if (logged.add(k)) Log.e("))
        val strictInApp = java.io.File(R.root, PhraseScanCases.SCAN_DIR).walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }
            .filter { Regex("strict\\s*=\\s*true").containsMatchIn(KtScan.stripComments(it.readText())) }.map { it.name }.toList()
        T.check("soft drift no app code builds a strict Phrases", strictInApp.isEmpty()) { strictInApp.toString() }

        // FX4 (vc22 QA MUST-1): the R classes are compile-only (R ints inlined, the R class not in the dex), so a class
        // literal / styleable array / reflection on R crashes at runtime (NoClassDefFoundError: the World clock tab).
        T.check("fx4 drift WorldStrings resource package is the constant com.lulabs.wakelu",
            ws.contains("private const val RES_PKG = \"com.lulabs.wakelu\"") && ws.contains("val pkg = RES_PKG")) { "RES_PKG / pkg not found" }
        val rRef = Regex("\\bR\\s*::\\s*(class|javaClass)\\b|\\bR\\.(styleable|javaClass)\\b|Class\\.forName\\(\\s*\"com\\.lulabs\\.wakelu\\.R[.\"$]")
        T.check("fx4 R-reference scan catches the vc22 line (non-vacuous)",
            rRef.containsMatchIn("        val pkg = R::class.java.name.substringBeforeLast('.')") &&
                rRef.containsMatchIn("obtainStyledAttributes(a, R.styleable.Foo)") && !rRef.containsMatchIn("getString(R.string.clocks_w_sp_home)"))
        val appKt = java.io.File(R.root, "app/src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        val rHits = appKt.flatMap { f ->
            val s = KtScan.stripComments(f.readText())
            rRef.findAll(s).map { m -> "${f.name}:${s.substring(0, m.range.first).count { it == '\n' } + 1}: ${m.value}" }.toList()
        }
        T.check("fx4 no app code references the compile-only R class at runtime",
            appKt.size >= 200 && rHits.isEmpty()) { "files=${appKt.size} hits=$rHits" }
    }
}
