package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.Now

/* Lane E1 test harness (data-suite style): uniquely named cases, failures collected (never stops at the first). */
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

    fun test(name: String, body: () -> Boolean) {
        val r = try { body() } catch (t: Throwable) { check(name, false) { "threw $t" }; return }
        check(name, r)
    }

    fun <A> eq(name: String, actual: A, expected: A) = check(name, actual == expected) { "expected <$expected> got <$actual>" }
}

/** Fixtures. */
object F {
    const val S = 1_000L
    const val MIN = 60_000L
    const val H = 3_600_000L
    const val DAY = 86_400_000L
    /** Mon 2026-11-09 ~14:00 PST in epoch ms (any fixed value works). */
    const val W0 = 1_794_261_600_000L

    /** A reading [e] ms after boot [b], wall clock W0 + [e] + [wallShift]. */
    fun now(e: Long, b: Int = 1, wallShift: Long = 0L) = Now(e, W0 + e + wallShift, b)
    fun anchor(e: Long, b: Int = 1, wallShift: Long = 0L) = Anchor.of(now(e, b, wallShift))

    /** Deterministic id source: "t-0", "t-1", ... */
    class Ids(private val prefix: String = "t-") { var n = 0; fun next(): String = prefix + (n++) }
    fun ids(prefix: String = "t-"): () -> String { val g = Ids(prefix); return { g.next() } }
}
