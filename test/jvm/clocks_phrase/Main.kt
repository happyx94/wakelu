package com.lulabs.wakelu.test.clocks.phrase

import com.lulabs.wakelu.clocks.timer.TimerPhrase
import com.lulabs.wakelu.clocks.timer.TimerPhrase.FailReason
import com.lulabs.wakelu.clocks.timer.TimerPhrase.Result
import java.io.File
import kotlin.system.exitProcess

/*
 * Lane E3 tests for TimerPhrase (quick-add timer phrases). Run: tools/clocks_phrase_test.sh.
 *   table cases (CasesEn.kt, CasesZh.kt, CasesNull.kt) — each also checks looksLikeTimer == (expect != null) and
 *     parse == parseStrict;
 *   ALARMNULL (AlarmNull.kt) — every 0.2 quickadd table input (allCases) + the 2400 0.2 round-trip texts -> null;
 *   ROUNDTRIP (RoundTrip.kt) — random lengths rendered in EN / 繁中 styles, expectation computed from h/m/s;
 *   FUZZ (Fuzz.kt) — 20,000 random strings: no exception, valid output, gate consistency, determinism.
 */

class PCase(val group: String, val input: String, val expect: Result?, val name: String)

class Tb(val out: MutableList<PCase>, val group: String) {
    fun c(input: String, expect: Result?, name: String? = null) {
        out.add(PCase(group, input, expect, "$group/${name ?: input}"))
    }
    fun nul(vararg inputs: String) {
        for (s in inputs) c(s, null)
    }
}

fun tm(h: Int, m: Int, s: Int, name: String = ""): Result.Ok = Result.Ok((h * 3600L + m * 60L + s) * 1000L, name)
fun hrs(h: Int, name: String = ""): Result.Ok = tm(h, 0, 0, name)
fun mins(m: Int, name: String = ""): Result.Ok = tm(0, m, 0, name)
fun secs(s: Int, name: String = ""): Result.Ok = tm(0, 0, s, name)
fun ask(vararg c: Result.Ok): Result = Result.Ask(c.toList())
fun fail(r: FailReason): Result = Result.Fail(r)

fun show(r: Result?): String = when (r) {
    null -> "null"
    is Result.Ok -> "Ok(${fmt(r.lengthMs)}, \"${r.name}\")"
    is Result.Ask -> "Ask(" + r.choices.joinToString(", ") { show(it) } + ")"
    is Result.Fail -> "Fail(${r.reason})"
}

fun fmt(ms: Long): String {
    val t = ms / 1000L
    return "%d:%02d:%02d".format(t / 3600L, t / 60L % 60L, t % 60L) + if (ms % 1000L != 0L) "+${ms % 1000L}ms" else ""
}

fun main(args: Array<String>) {
    val dir = File(if (args.isNotEmpty()) args[0] else "build-jvm/clocks-phrase/results").apply { mkdirs() }
    val cases = ArrayList<PCase>()
    casesEn(Tb(cases, "en"))
    casesZh(Tb(cases, "zh"))
    casesNull(Tb(cases, "null"))
    var passed = 0
    val fails = ArrayList<String>()
    val names = HashSet<String>()
    var dup = 0
    val actuals = ArrayList<String>(cases.size)
    for (c in cases) {
        if (!names.add(c.name)) dup++
        var act: Result? = null
        var why = ""
        try {
            act = TimerPhrase.parseStrict(c.input)
            if (act != c.expect) why = "result"
            else if (TimerPhrase.looksLikeTimer(c.input) != (c.expect != null)) why = "looksLikeTimer=${TimerPhrase.looksLikeTimer(c.input)}"
            else if (TimerPhrase.parse(c.input) != act) why = "parse != parseStrict"
        } catch (e: Throwable) {
            why = "EXCEPTION $e"
        }
        actuals.add("${c.name}\t${show(act)}")
        if (why.isEmpty()) passed++
        else fails.add("FAIL ${c.name} [$why]\n   input=\"${c.input}\"\n   want=${show(c.expect)}\n   got =${show(act)}")
    }
    val byGroup = cases.groupingBy { it.group }.eachCount()
    val en = byGroup["en"] ?: 0
    val zh = byGroup["zh"] ?: 0
    val nl = byGroup["null"] ?: 0
    // Negative control: a deliberately wrong expectation must be detected.
    val control = TimerPhrase.parseStrict("timer 10 min") == mins(10) && TimerPhrase.parseStrict("timer 10 min") != mins(11) &&
        TimerPhrase.parseStrict("7am timer?") == null && TimerPhrase.parseStrict("計時 10 分鐘") != mins(10, "x")
    val an = AlarmNull.run()
    val rt = RoundTrip.run(3000)
    val fz = Fuzz.run(20000)
    val lines = listOf(
        "PHRASE cases=${cases.size} passed=$passed failed=${cases.size - passed} en=$en zh=$zh null=$nl duplicate_names=$dup",
        "ALARMNULL n=${an.n} wrong=${an.wrong} table_inputs=${an.table} roundtrip_texts=${an.roundtrip}",
        "ROUNDTRIP n=${rt.n} failures=${rt.failures} en=${rt.en} zh=${rt.zh} colon=${rt.colon}",
        "FUZZ n=${fz.n} exceptions=${fz.exceptions} invalid=${fz.invalid} gated=${fz.gated} ok=${fz.ok} ask=${fz.ask} fail=${fz.fail}",
        "CONTROL wrong_expectation_detected=$control",
    )
    val okAll = control && cases.size - passed == 0 && dup == 0 && cases.size >= 150 && en >= 60 && zh >= 60 && nl >= 30 &&
        an.wrong == 0 && an.n >= 400 && rt.failures == 0 && fz.n >= 20000 && fz.exceptions == 0 && fz.invalid == 0
    val summary = lines + (if (okAll) "RESULT OK" else "RESULT FAIL")
    val detail = StringBuilder()
    fails.take(200).forEach { detail.append(it).append('\n') }
    an.examples.forEach { detail.append("ALARMNULL ").append(it).append('\n') }
    rt.examples.forEach { detail.append("ROUNDTRIP ").append(it).append('\n') }
    fz.examples.forEach { detail.append("FUZZ ").append(it).append('\n') }
    print(detail)
    summary.forEach { println(it) }
    File(dir, "summary.txt").writeText(summary.joinToString("\n") + "\n")
    File(dir, "failures.txt").writeText(detail.toString())
    File(dir, "cases.txt").writeText(actuals.joinToString("\n") + "\n")
    File(dir, "fuzz_samples.txt").writeText(fz.samples.joinToString("\n") + "\n")
    if (!okAll) exitProcess(1)
}
