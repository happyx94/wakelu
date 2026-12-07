package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.backup.*
import java.util.Random

/* Lane B: opaque "clocks" objects for the backup v2 tests. SAMPLE is shaped like lane E1's ClocksCodec.backupOf
 * (presets, timers as set, cities) but backup/ treats it as opaque JSON. Random trees use only values that survive a
 * MiniJson write -> parse round trip exactly: no lone surrogates (written as U+FFFD), finite doubles only (NaN /
 * Infinity are written as null). */
object ClocksGen {
    val SAMPLE: JObj = MiniJson.obj(
        "version" to JLong(1),
        "presets" to JArr(listOf(
            MiniJson.obj("id" to JStr("p1"), "name" to JStr("Tea"), "lengthMs" to JLong(180_000)),
            MiniJson.obj("id" to JStr("p2"), "name" to JStr("煮蛋"), "lengthMs" to JLong(420_000)),
        )),
        "timers" to JArr(listOf(
            MiniJson.obj("id" to JLong(7), "name" to JStr("Laundry 🧺"), "lengthMs" to JLong(2_700_000), "repeatTotal" to JLong(1)),
        )),
        "cities" to JArr(listOf(JStr("Asia/Taipei"), JStr("Europe/London"), JStr("America/New_York"))),
    )

    private val KEYS = arrayOf("version", "presets", "timers", "cities", "id", "name", "lengthMs", "repeatTotal", "", "x",
        "時區", "a\"b", "k\\", "__proto__", "clocks", "alarms", "format", "\u2028", "🧺")
    private val STRS = arrayOf("", "Tea", "煮蛋", "🧺🍵", "Asia/Taipei", "q\"uote", "back\\slash", "tab\tnl\n", "\u0001\u001f",
        "\u2028\u2029", "x".repeat(64), "Ünïcødé", "</script>", "{\"version\":3}", "\\u0000")

    fun randStr(r: Random): String {
        val sb = StringBuilder()
        repeat(r.nextInt(12)) {
            when (r.nextInt(6)) {
                0 -> sb.append((0x20 + r.nextInt(0x5F)).toChar())
                1 -> sb.append(r.nextInt(0x20).toChar())
                2 -> sb.append((0x4E00 + r.nextInt(0x5000)).toChar())
                3 -> sb.appendCodePoint(0x1F300 + r.nextInt(0x300))
                4 -> sb.append(arrayOf('"', '\\', '/', '\u2028', '\u2029', '\u007f', '\u00e9', '\uFEFF')[r.nextInt(8)])
                else -> sb.append((0xA0 + r.nextInt(0x700)).toChar())
            }
        }
        return sb.toString()
    }

    fun value(r: Random, depth: Int): JsonValue = when (if (depth <= 0) r.nextInt(5) else r.nextInt(8)) {
        0 -> JLong(when (r.nextInt(4)) { 0 -> r.nextInt(1000).toLong(); 1 -> r.nextLong(); 2 -> Long.MIN_VALUE; else -> Long.MAX_VALUE })
        1 -> JDouble(when (r.nextInt(6)) { 0 -> r.nextDouble(); 1 -> -r.nextDouble() * 1e9; 2 -> 1.5; 3 -> 1e-7; 4 -> 2.5e300; else -> -0.0 })
        2 -> JStr(if (r.nextBoolean()) STRS[r.nextInt(STRS.size)] else randStr(r))
        3 -> JBool(r.nextBoolean())
        4 -> JNull
        5, 6 -> obj(r, depth - 1)
        else -> JArr((0 until r.nextInt(4)).map { value(r, depth - 1) })
    }

    fun obj(r: Random, depth: Int): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        repeat(r.nextInt(6)) {
            val k = if (r.nextInt(3) == 0) randStr(r) else KEYS[r.nextInt(KEYS.size)]
            m[k] = value(r, depth)
        }
        return JObj(m)
    }

    /** A random clocks object (a quarter of them = [SAMPLE]). */
    fun clocks(r: Random): JObj = if (r.nextInt(4) == 0) SAMPLE else obj(r, 1 + r.nextInt(4))

    /** [levels] nested objects, the outermost being the clocks object itself: {"a":{"a":…{}}}. */
    fun nest(levels: Int): JObj {
        var o = JObj(emptyMap())
        repeat(levels - 1) { o = JObj(mapOf("a" to o)) }
        return o
    }
}
