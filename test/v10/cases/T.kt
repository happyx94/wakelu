package com.lulabs.wakelu.test.v10

import java.io.File

/* Wakelu 1.0 lane U: tiny harness for the upgrade-path suite (tools/v10_upgrade_test.sh). Every check is one case;
 * a failure keeps its first lines in results/failures.txt. Expected-fail cases (known bugs, id in the record) are
 * counted apart and do not fail the run — but an expected-fail that starts passing is reported (XPASS). */
object T {
    var cases = 0
    var passed = 0
    var failed = 0
    var xfail = 0
    var xpass = 0
    val failures = ArrayList<String>()
    val notes = ArrayList<String>()
    private val groups = LinkedHashMap<String, IntArray>()   // group -> [cases, passed]
    var group = "misc"

    private fun count(ok: Boolean) {
        val g = groups.getOrPut(group) { IntArray(2) }
        g[0]++; if (ok) g[1]++
        cases++; if (ok) passed++ else failed++
    }

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        count(ok)
        if (!ok && failures.size < 400) failures += "[$group] $name: ${detail()}"
    }

    fun test(name: String, f: () -> Boolean) {
        val ok = try { f() } catch (t: Throwable) { check(name, false) { "threw ${t.javaClass.name}: ${t.message}" }; return }
        check(name, ok)
    }

    /** Field-by-field equality: [fields] = (field name, expected, actual). One case per call; the detail lists every
     *  differing field. */
    fun fields(name: String, fields: List<Triple<String, Any?, Any?>>) {
        val bad = fields.filter { it.second != it.third }
        check(name, bad.isEmpty()) { bad.joinToString("; ") { "${it.first}: expected=${it.second} actual=${it.third}" } }
    }

    /** A known bug: [f] is expected to be false. Not counted as passed or failed. */
    fun expectFail(name: String, bug: String, f: () -> Boolean) {
        val ok = try { f() } catch (t: Throwable) { false }
        if (ok) { xpass++; notes += "XPASS $bug $name (bug fixed? update the test)" } else { xfail++; notes += "XFAIL $bug $name" }
    }

    fun note(s: String) { notes += s }

    fun report(dir: File): Boolean {
        dir.mkdirs()
        val sb = StringBuilder()
        for ((g, c) in groups) sb.append("group $g cases=${c[0]} passed=${c[1]}\n")
        sb.append("UPGRADE cases=$cases passed=$passed failed=$failed\n")
        sb.append("UPGRADE expected-fail=$xfail unexpected-pass=$xpass\n")
        File(dir, "summary.txt").writeText(sb.toString())
        File(dir, "failures.txt").writeText(failures.joinToString("\n") + "\n")
        File(dir, "notes.txt").writeText(notes.joinToString("\n") + "\n")
        print(sb)
        failures.take(40).forEach { println("FAIL $it") }
        notes.filter { it.startsWith("XFAIL") || it.startsWith("XPASS") }.forEach { println(it) }
        val ok = failed == 0 && xpass == 0
        println(if (ok) "RESULT OK" else "RESULT FAILED")
        return ok
    }
}
