package com.lulabs.wakelu.test.clocks.phrase

import com.lulabs.wakelu.clocks.timer.TimerPhrase
import kotlin.random.Random
import com.lulabs.wakelu.test.quickadd.Case as QaCase
import com.lulabs.wakelu.test.quickadd.allCases as qaAllCases
import com.lulabs.wakelu.test.quickadd.gen as qaGen

/* Every 0.2 quick-add input must stay an alarm: TimerPhrase returns null for each one, unless it really is a timer
 * phrase (none of the 0.2 inputs has a timer word; any non-null result is counted as wrong and listed).
 * Inputs are taken from the 0.2 test sources themselves (compiled into this run): the table cases of
 * test/jvm/quickadd/Cases*.kt via allCases() (incl. the generated families of CasesGen.kt) and the 2400 texts of the
 * 0.2 round trip (same generator, same seed 20261108). */
class AnResult(val n: Int, val wrong: Int, val table: Int, val roundtrip: Int, val examples: List<String>)

object AlarmNull {
    fun run(): AnResult {
        val qa = ArrayList<QaCase>()
        qaAllCases(qa)
        val table = LinkedHashSet<String>()
        for (c in qa) table.add(c.input)
        val rnd = Random(20261108)
        val rt = LinkedHashSet<String>()
        repeat(2400) { rt.add(qaGen(rnd).text) }
        rt.removeAll(table)
        var wrong = 0
        val ex = ArrayList<String>()
        for (s in table + rt) {
            val r = try { TimerPhrase.parseStrict(s) } catch (e: Throwable) { TimerPhrase.Result.Fail(TimerPhrase.FailReason.BAD_NUMBER).also { ex.add("EXCEPTION \"$s\": $e") } }
            if (r != null || TimerPhrase.looksLikeTimer(s)) {
                wrong++
                if (ex.size < 40) ex.add("not null: \"$s\" -> ${show(r)}")
            }
        }
        return AnResult(table.size + rt.size, wrong, table.size, rt.size, ex)
    }
}
