package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.backup.*
import java.util.Random

/* Lane B (h): 20,000 random v2 documents (random store x random section set + CLOCKS x random clocks object, pretty or
 * compact). Every 4th is decoded as written: Ok, no warnings, same doc with version 2 (ROUNDTRIP2). The rest are mutated
 * (the 0.2 data fuzzer's mutations + clocks / version tokens) and must never throw or hit an internal catch-all; a mutated
 * file that still decodes is restored onto a random store, re-encoded and must decode again with the same clocks. */
object Fuzz2 {
    var n = 0
    var exceptions = 0
    var rtN = 0
    var rtFailures = 0
    var mutatedOk = 0
    var reencodeFailures = 0
    val examples = ArrayList<String>()

    private fun bad(what: String) { exceptions++; if (examples.size < 10) examples += what.take(400) }

    private val TOKENS = arrayOf("{", "}", "[", "]", ",", ":", "\"", "\\", "null", "true", "-", "0", "1e999", "9223372036854775808",
        "\\u", "\\uD800", "\u0000", "\uD800", "é", "\"hour\":", "\"alarms\":", "\"daysOff\":{}", "\"version\":2", "  ", "\n", "NaN",
        "\"clocks\":", "\"clocks\":{}", "\"clocks\":[]", "\"clocks\":null", "\"version\":1", "\"version\":3", "{\"a\":", "[[[[", "]]]]",
        "\"timers\":[{\"id\":1}]", "\"cities\":")

    /** The 0.2 data fuzzer's mutation operators (test/jvm/data/Fuzz.kt) with this module's token list. */
    fun mutate(r: Random, s: String): String {
        val sb = StringBuilder(s)
        repeat(1 + r.nextInt(4)) {
            if (sb.isEmpty()) { sb.append(TOKENS[r.nextInt(TOKENS.size)]); return@repeat }
            val i = r.nextInt(sb.length)
            when (r.nextInt(7)) {
                0 -> sb.deleteCharAt(i)
                1 -> sb.insert(i, TOKENS[r.nextInt(TOKENS.size)])
                2 -> sb.setCharAt(i, (32 + r.nextInt(95)).toChar())
                3 -> { val j = minOf(sb.length, i + r.nextInt(40)); sb.delete(i, j) }
                4 -> { val j = minOf(sb.length, i + r.nextInt(60)); sb.insert(r.nextInt(sb.length), sb.substring(i, j)) }
                5 -> if (sb[i].isDigit()) sb.setCharAt(i, ('0' + r.nextInt(10))) else sb.insert(i, r.nextInt(100000).toString())
                else -> sb.setLength(i)
            }
        }
        return sb.toString()
    }

    fun run(count: Int) {
        val r = Random(20261109L)
        val pool = (0 until 60).map { RandStore(9000L + it).store() }
        val sets = listOf(Backup.ALL, Backup.SYNC, setOf(Section.ALARMS), setOf(Section.DAYS_OFF), setOf(Section.SETTINGS), emptySet<Section>())
        for (k in 0 until count) {
            n++
            try {
                val d = pool[r.nextInt(pool.size)]
                val secs = sets[r.nextInt(sets.size)] + Section.CLOCKS
                val doc = Backup.fromStore(d, F.NOW, F.ZONE, "0.4.0", 40, secs).copy(clocks = ClocksGen.clocks(r))
                val text = Backup.encode(doc, pretty = r.nextBoolean())
                if (k % 4 == 0) {
                    rtN++
                    val dec = Backup.decode(text)
                    val good = dec is Decoded.Ok && dec.warnings.isEmpty() && dec.doc == doc.copy(version = 2) &&
                        (MiniJson.parse(text) as JsonParse.Ok).value.let { (it as JObj).fields["version"] == JLong(2) }
                    if (!good) { rtFailures++; if (examples.size < 10) examples += "roundtrip k=$k: ${dec.toString().take(300)}" }
                    continue
                }
                val m = mutate(r, text)
                when (val dd = Backup.decode(m)) {
                    is Decoded.Err -> if (dd.detail.startsWith("internal")) bad("decode ${dd.detail} on ${m.take(120)}")
                    is Decoded.Ok -> {
                        mutatedOk++
                        val mode = if (r.nextBoolean()) RestoreMode.MERGE else RestoreMode.REPLACE
                        val g = F.Gen(700_000)
                        Restore.apply(pool[r.nextInt(pool.size)], dd.doc, mode, F.NOW, F.ZONE) { g.next() }
                        if ((Section.CLOCKS in dd.doc.sections) != (dd.doc.clocks != null)) bad("CLOCKS section/clocks mismatch on ${m.take(120)}")
                        val back = Backup.decode(Backup.encode(dd.doc, pretty = false))
                        if (back !is Decoded.Ok || back.doc.clocks != dd.doc.clocks || back.doc.sections != dd.doc.sections) {
                            reencodeFailures++
                            if (examples.size < 10) examples += "re-encode k=$k: ${back.toString().take(200)} from ${m.take(120)}"
                        }
                    }
                }
            } catch (t: Throwable) { bad("threw $t at k=$k") }
        }
    }
}
