package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.quickadd.AskKind
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.quickadd.FailReason
import com.lulabs.wakelu.quickadd.Parse
import com.lulabs.wakelu.quickadd.QuickAddParser
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.system.exitProcess

/* Lane Q tests: table cases (Cases*.kt), round trip (RoundTrip.kt), fuzz (Fuzz.kt). */

val LA: ZoneId = ZoneId.of("America/Los_Angeles")
val TPE: ZoneId = ZoneId.of("Asia/Taipei")

fun at(iso: String, zone: ZoneId = LA): Long = LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
fun d(iso: String): LocalDate = LocalDate.parse(iso)

/** Sun 2026-11-08 10:56 PST: the default "now". */
val N0 = at("2026-11-08T10:56:00")

class Case(val name: String, val input: String, val now: Long, val zone: ZoneId, val h24: Boolean, val expect: Parse)

/** Any `at` accepted when an expected Fail has at = ANY. */
const val ANY = -2

fun ok(h: Int, m: Int, days: Int = 0, date: LocalDate? = null, label: String = "", series: Series? = null, rel: Int = 0, skip: Boolean? = null) =
    Parse.Ok(Draft(h, m, days, date, label, series, rel, skip))
fun dr(h: Int, m: Int, days: Int = 0, date: LocalDate? = null, label: String = "", series: Series? = null, rel: Int = 0, skip: Boolean? = null) =
    Draft(h, m, days, date, label, series, rel, skip)
fun ask(kind: AskKind, vararg c: Draft) = Parse.Ask(kind, c.toList())
fun fail(r: FailReason, at: Int = ANY) = Parse.Fail(r, at)
fun rep(iv: Int, n: Int) = Series(iv, n, Series.REPEAT)
fun hourly(iv: Int, n: Int) = Series(iv, n, Series.HOURLY)

/** Table builder: c(input, expect) with defaults (now N0, LA, 24-hour phone); name defaults to the input + flags. */
class T(val out: MutableList<Case>, val prefix: String) {
    fun c(input: String, expect: Parse, h24: Boolean = true, now: Long = N0, zone: ZoneId = LA, name: String? = null) {
        out.add(Case("$prefix/${name ?: input}${if (h24) "" else " [12h]"}${if (zone == TPE) " [TPE]" else ""}", input, now, zone, h24, expect))
    }
    /** Same expectation on both phone settings. */
    fun b(input: String, expect: Parse, now: Long = N0, zone: ZoneId = LA, name: String? = null) {
        c(input, expect, true, now, zone, name); c(input, expect, false, now, zone, name)
    }
}

fun matches(exp: Parse, act: Parse): Boolean =
    if (exp is Parse.Fail && act is Parse.Fail) exp.reason == act.reason && (exp.at == ANY || exp.at == act.at) else exp == act

fun main(args: Array<String>) {
    val dir = File(if (args.isNotEmpty()) args[0] else "build-jvm/quickadd/results").apply { mkdirs() }
    val cases = ArrayList<Case>()
    allCases(cases)
    var passed = 0
    val fails = ArrayList<String>()
    val names = HashSet<String>()
    var dup = 0
    val actuals = ArrayList<String>(cases.size)
    for (c in cases) {
        if (!names.add(c.name)) dup++
        val act = try { QuickAddParser.parseStrict(c.input, c.now, c.zone, c.h24) } catch (e: Throwable) { Parse.Fail(FailReason.EMPTY, -999).also { fails.add("EXCEPTION ${c.name}: $e") } }
        actuals.add("${c.name}\t${c.input}\t$act")
        if (matches(c.expect, act)) passed++ else fails.add("FAIL ${c.name}\n   input=\"${c.input}\"\n   want=${c.expect}\n   got =$act")
    }
    // Negative control: a deliberately wrong expectation must be detected as a mismatch.
    val control = !matches(ok(7, 1), QuickAddParser.parseStrict("7am", N0, LA, true)) &&
        !matches(fail(FailReason.BAD_TIME), QuickAddParser.parseStrict("7am", N0, LA, true)) &&
        matches(ok(7, 0), QuickAddParser.parseStrict("7am", N0, LA, true))
    val rt = RoundTrip.run(2400)
    val fz = Fuzz.run(24000)
    val lines = listOf(
        "QUICKADD cases=${cases.size} passed=$passed failed=${cases.size - passed} duplicate_names=$dup",
        "ROUNDTRIP n=${rt.n} failures=${rt.failures}",
        "FUZZ n=${fz.n} exceptions=${fz.exceptions} invalid=${fz.invalid}",
        "CONTROL wrong_expectation_detected=$control",
    )
    val okAll = control && cases.size - passed == 0 && dup == 0 && rt.failures == 0 && fz.exceptions == 0 && fz.invalid == 0 && cases.size >= 450
    val summary = lines + (if (okAll) "RESULT OK" else "RESULT FAIL")
    val detail = StringBuilder()
    fails.take(150).forEach { detail.append(it).append('\n') }
    rt.examples.forEach { detail.append("ROUNDTRIP ").append(it).append('\n') }
    fz.examples.forEach { detail.append("FUZZ ").append(it).append('\n') }
    print(detail)
    summary.forEach { println(it) }
    File(dir, "summary.txt").writeText(summary.joinToString("\n") + "\n")
    File(dir, "failures.txt").writeText(detail.toString())
    File(dir, "cases.txt").writeText(actuals.joinToString("\n") + "\n")
    File(dir, "probes.txt").writeText(Probes.lines().joinToString("\n") + "\n")
    if (!okAll) exitProcess(1)
}

fun allCases(out: MutableList<Case>) {
    casesEn1(T(out, "en1"))
    casesZh1(T(out, "zh1"))
    casesEn2(T(out, "en2"))
    casesEdge(T(out, "edge"))
    casesGen(T(out, "gen"))
    casesZh2(T(out, "zh2"))
    casesMore(T(out, "more"))
}
