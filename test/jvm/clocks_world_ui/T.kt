package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.Phrases
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/* Lane U2 test harness: uniquely named cases, failures collected (never stops at the first). */
object T {
    var cases = 0
    var passed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        cases++
        if (!names.add(name)) { failures += "DUPLICATE CASE NAME $name"; return }
        if (ok) passed++ else failures += "$name: ${detail()}"
    }

    fun <A> eq(name: String, actual: A, expected: A) = check(name, actual == expected) { "expected <$expected> got <$actual>" }

    fun guard(name: String, body: () -> Unit) {
        try { body() } catch (t: Throwable) { check(name, false) { "threw $t" } }
    }
}

/** The tree root (second program argument) + the two string files, parsed the way aapt2 unescapes them. */
object R {
    lateinit var root: File
    const val PREFIX = "clocks_w_"

    val enFile: File get() = File(root, "app/src/main/res/values/strings_clocks_u2.xml")
    val zhFile: File get() = File(root, "app/src/main/res/values-zh-rTW/strings_clocks_u2.xml")

    val en: Map<String, String> by lazy { parse(enFile) }
    val zh: Map<String, String> by lazy { parse(zhFile) }

    fun parse(f: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val list = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until list.length) {
            val e = list.item(i) as org.w3c.dom.Element
            out[e.getAttribute("name")] = unescape(e.textContent)
        }
        return out
    }

    /** aapt2's string rules for what these files use: \' \" \\ \n \t, outer whitespace collapsed. */
    fun unescape(s: String): String {
        val b = StringBuilder()
        var i = 0
        val t = s.trim()
        while (i < t.length) {
            val c = t[i]
            if (c == '\\' && i + 1 < t.length) {
                when (val n = t[i + 1]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); else -> b.append(n) }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    private fun strip(m: Map<String, String>): Map<String, String> =
        m.filterKeys { it.startsWith(PREFIX) }.mapKeys { it.key.removePrefix(PREFIX) }

    /**
     * The phrases exactly as the phone holds them: only Phrases.KEYS (WorldStrings.phrases loads WorldStrings.IDS, which
     * PhraseScanCases proves is the same set), strict so a missing key or an ill-fitting template throws (QA04b-1: these
     * used to hold every XML string, which hid the Activities' missing keys).
     */
    val EN: Phrases by lazy { Phrases(strip(en).filterKeys { it in Phrases.KEYS }, Locale.US, strict = true) }
    val ZH: Phrases by lazy { Phrases(strip(zh).filterKeys { it in Phrases.KEYS }, Locale.TAIWAN, strict = true) }

    fun src(rel: String): String = File(root, rel).readText()
}

/** Zones, instants and the formatters the phone would use (EN: "Sun, Nov 1"; zh-TW: 「11月1日(週日)」). */
object W {
    val LA: ZoneId = ZoneId.of("America/Los_Angeles")
    val TOKYO: ZoneId = ZoneId.of("Asia/Tokyo")
    val KTM: ZoneId = ZoneId.of("Asia/Kathmandu")
    val LHI: ZoneId = ZoneId.of("Australia/Lord_Howe")
    val KIR: ZoneId = ZoneId.of("Pacific/Kiritimati")
    val PPG: ZoneId = ZoneId.of("Pacific/Pago_Pago")
    val HNL: ZoneId = ZoneId.of("Pacific/Honolulu")
    val PHX: ZoneId = ZoneId.of("America/Phoenix")
    val LON: ZoneId = ZoneId.of("Europe/London")
    val NYC: ZoneId = ZoneId.of("America/New_York")
    val SYD: ZoneId = ZoneId.of("Australia/Sydney")
    val CCU: ZoneId = ZoneId.of("Asia/Kolkata")
    const val MIN = 60_000L
    const val HOUR = 3_600_000L

    fun u(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, s, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    private val enDate = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
    private val zhDate = DateTimeFormatter.ofPattern("M月d日(EEE)", Locale.TAIWAN)
    val dateEn: (LocalDate) -> String = { enDate.format(it) }
    val dateZh: (LocalDate) -> String = { zhDate.format(it) }

    /** 12 h time without locale data: "3:12 PM" / 「下午3:12」. */
    fun timeEn(h: Int, m: Int): String = String.format(Locale.US, "%d:%02d %s", if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "AM" else "PM")
    fun timeZh(h: Int, m: Int): String = String.format(Locale.US, "%s%d:%02d", if (h < 12) "上午" else "下午", if (h % 12 == 0) 12 else h % 12, m)

    val dateTimeEn: (LocalDateTime) -> String = { dateEn(it.toLocalDate()) + ", " + timeEn(it.hour, it.minute) }
    val dateTimeZh: (LocalDateTime) -> String = { dateZh(it.toLocalDate()) + " " + timeZh(it.hour, it.minute) }
}
