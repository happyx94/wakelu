// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/MiniJson.kt (sha256 b85dec38b1f0c5ef), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

/*
 * Wakelu 0.2 (lane D): a tiny, strict RFC 8259 JSON parser + deterministic writer. PURE KOTLIN (no org.json, no
 * android.*), so the backup / change-log / future sync formats are JVM-tested and behave the same on every phone.
 *
 * Parser rules: objects (insertion-ordered; a DUPLICATE key is an error, so a file can't say two things at once),
 * arrays, strings (every RFC escape, \uXXXX incl. surrogate pairs; lone surrogates and raw control characters are
 * errors), numbers (RFC grammar: no leading zeros, no "+", no ".5", no NaN/Infinity; an integer literal that fits a
 * Long -> [JLong], anything else -> [JDouble], a non-finite value -> error), true / false / null. Whitespace = space,
 * tab, LF, CR only. Limits: nesting depth [MAX_DEPTH] (32), input <= maxBytes UTF-8 bytes (default Backup.MAX_BYTES).
 * Errors are VALUES ([JsonParse.Err]); nothing throws out of [MiniJson.parse] / [MiniJson.write].
 *
 * Writer: deterministic (object keys in insertion order), compact or pretty (2-space indent, "key": value). Non-ASCII is
 * written as UTF-8 text; only what JSON requires is escaped (", \, U+0000..U+001F) plus U+2028 / U+2029 (so the text is
 * also safe inside JavaScript). A lone surrogate in a string is written as U+FFFD (the output always re-parses).
 * A non-finite double is written as null.
 */

sealed class JsonValue
object JNull : JsonValue() { override fun toString(): String = "null" }
data class JBool(val v: Boolean) : JsonValue()
data class JLong(val v: Long) : JsonValue()
data class JDouble(val v: Double) : JsonValue()
data class JStr(val v: String) : JsonValue()
data class JArr(val items: List<JsonValue>) : JsonValue()
/** Fields in insertion order (the parser builds a LinkedHashMap; build yours with [MiniJson.obj] or linkedMapOf). */
data class JObj(val fields: Map<String, JsonValue>) : JsonValue()

sealed class JsonParse {
    data class Ok(val value: JsonValue) : JsonParse()
    /** [pos] = char index of the problem (-1 = not positional), [msg] = short machine-readable reason. */
    data class Err(val pos: Int, val msg: String) : JsonParse()
}

object MiniJson {
    const val MAX_DEPTH = 32

    fun parse(text: String, maxBytes: Int = Backup.MAX_BYTES, maxDepth: Int = MAX_DEPTH): JsonParse {
        return try {
            if (utf8Length(text, maxBytes.toLong()) > maxBytes) return JsonParse.Err(-1, "too-big")
            Parser(text, maxDepth).run()
        } catch (f: ParseFail) {
            JsonParse.Err(f.pos, f.msg)
        } catch (t: StackOverflowError) {
            JsonParse.Err(-1, "too-deep")
        } catch (t: Exception) {
            JsonParse.Err(-1, "internal:" + t.javaClass.simpleName)
        }
    }

    fun write(v: JsonValue, pretty: Boolean = false): String {
        val sb = StringBuilder()
        w(sb, v, pretty, 0)
        return sb.toString()
    }

    /** Build an insertion-ordered object. */
    fun obj(vararg pairs: Pair<String, JsonValue>): JObj {
        val m = LinkedHashMap<String, JsonValue>()
        for ((k, v) in pairs) m[k] = v
        return JObj(m)
    }

    /** UTF-8 byte length of [s], counting stops early once it exceeds [cap] (a lone surrogate counts 3 = U+FFFD). */
    fun utf8Length(s: String, cap: Long = Long.MAX_VALUE): Long {
        var n = 0L
        var i = 0
        val len = s.length
        while (i < len) {
            val c = s[i]
            if (c.code < 0x80) n += 1
            else if (c.code < 0x800) n += 2
            else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(s[i + 1])) { n += 4; i++ }
            else n += 3
            if (n > cap) return n
            i++
        }
        return n
    }

    // ------------------------------------------------------------------------------------------------ writer

    private fun indent(sb: StringBuilder, n: Int) { for (k in 0 until n) sb.append("  ") }

    private fun w(sb: StringBuilder, v: JsonValue, pretty: Boolean, ind: Int) {
        when (v) {
            JNull -> sb.append("null")
            is JBool -> sb.append(if (v.v) "true" else "false")
            is JLong -> sb.append(v.v.toString())
            is JDouble -> if (v.v.isNaN() || v.v.isInfinite()) sb.append("null") else sb.append(v.v.toString())
            is JStr -> quote(sb, v.v)
            is JArr -> {
                if (v.items.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                var first = true
                for (item in v.items) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) { sb.append('\n'); indent(sb, ind + 1) }
                    w(sb, item, pretty, ind + 1)
                }
                if (pretty) { sb.append('\n'); indent(sb, ind) }
                sb.append(']')
            }
            is JObj -> {
                if (v.fields.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, item) in v.fields) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) { sb.append('\n'); indent(sb, ind + 1) }
                    quote(sb, k)
                    sb.append(if (pretty) ": " else ":")
                    w(sb, item, pretty, ind + 1)
                }
                if (pretty) { sb.append('\n'); indent(sb, ind) }
                sb.append('}')
            }
        }
    }

    private const val HEX = "0123456789abcdef"

    fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        var i = 0
        val len = s.length
        while (i < len) {
            val c = s[i]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c.code < 0x20 -> sb.append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
                c == '\u2028' -> sb.append("\\u2028")
                c == '\u2029' -> sb.append("\\u2029")
                Character.isHighSurrogate(c) -> {
                    if (i + 1 < len && Character.isLowSurrogate(s[i + 1])) { sb.append(c).append(s[i + 1]); i++ }
                    else sb.append('\uFFFD')
                }
                Character.isLowSurrogate(c) -> sb.append('\uFFFD')
                else -> sb.append(c)
            }
            i++
        }
        sb.append('"')
    }

    fun quote(s: String): String { val sb = StringBuilder(s.length + 2); quote(sb, s); return sb.toString() }

    // ------------------------------------------------------------------------------------------------ parser

    private class ParseFail(val pos: Int, val msg: String) : Exception(msg) {
        override fun fillInStackTrace(): Throwable = this
    }

    private class Parser(val s: String, val maxDepth: Int) {
        var i = 0

        fun fail(msg: String): Nothing = throw ParseFail(i, msg)

        fun run(): JsonParse {
            ws()
            if (i >= s.length) fail("empty")
            val v = value(0)
            ws()
            if (i != s.length) fail("trailing-data")
            return JsonParse.Ok(v)
        }

        fun ws() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
            }
        }

        fun peek(): Int = if (i < s.length) s[i].code else -1

        fun value(depth: Int): JsonValue {
            if (i >= s.length) fail("unexpected-end")
            val c = s[i]
            return when {
                c == '{' -> obj(depth + 1)
                c == '[' -> arr(depth + 1)
                c == '"' -> JStr(str())
                c == 't' -> lit("true", JBool(true))
                c == 'f' -> lit("false", JBool(false))
                c == 'n' -> lit("null", JNull)
                c == '-' || (c in '0'..'9') -> num()
                else -> fail("unexpected-char")
            }
        }

        fun lit(word: String, v: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) fail("bad-literal")
            i += word.length
            return v
        }

        fun obj(depth: Int): JsonValue {
            if (depth > maxDepth) fail("too-deep")
            i++ // '{'
            val m = LinkedHashMap<String, JsonValue>()
            ws()
            if (peek() == '}'.code) { i++; return JObj(m) }
            while (true) {
                ws()
                if (peek() != '"'.code) fail("expected-key")
                val keyPos = i
                val k = str()
                ws()
                if (peek() != ':'.code) fail("expected-colon")
                i++
                ws()
                val v = value(depth)
                if (m.containsKey(k)) throw ParseFail(keyPos, "duplicate-key")
                m[k] = v
                ws()
                when (peek()) {
                    ','.code -> i++
                    '}'.code -> { i++; return JObj(m) }
                    else -> fail("expected-comma-or-brace")
                }
            }
        }

        fun arr(depth: Int): JsonValue {
            if (depth > maxDepth) fail("too-deep")
            i++ // '['
            val out = ArrayList<JsonValue>()
            ws()
            if (peek() == ']'.code) { i++; return JArr(out) }
            while (true) {
                ws()
                out.add(value(depth))
                ws()
                when (peek()) {
                    ','.code -> i++
                    ']'.code -> { i++; return JArr(out) }
                    else -> fail("expected-comma-or-bracket")
                }
            }
        }

        fun hex4(): Int {
            if (i + 4 > s.length) fail("bad-unicode-escape")
            var v = 0
            for (k in 0 until 4) {
                val c = s[i + k]
                val d = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    in 'A'..'F' -> c - 'A' + 10
                    else -> fail("bad-unicode-escape")
                }
                v = v * 16 + d
            }
            i += 4
            return v
        }

        fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("unterminated-string")
                val c = s[i]
                when {
                    c == '"' -> { i++; return sb.toString() }
                    c == '\\' -> {
                        if (i + 1 >= s.length) fail("bad-escape")
                        val e = s[i + 1]
                        i += 2
                        when (e) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val cp = hex4()
                                if (cp in 0xD800..0xDBFF) {
                                    if (i + 1 < s.length && s[i] == '\\' && s[i + 1] == 'u') {
                                        i += 2
                                        val lo = hex4()
                                        if (lo !in 0xDC00..0xDFFF) fail("lone-surrogate")
                                        sb.append(cp.toChar()).append(lo.toChar())
                                    } else fail("lone-surrogate")
                                } else if (cp in 0xDC00..0xDFFF) {
                                    fail("lone-surrogate")
                                } else sb.append(cp.toChar())
                            }
                            else -> { i -= 1; fail("bad-escape") }
                        }
                    }
                    c.code < 0x20 -> fail("control-char")
                    Character.isHighSurrogate(c) -> {
                        if (i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) { sb.append(c).append(s[i + 1]); i += 2 }
                        else fail("lone-surrogate")
                    }
                    Character.isLowSurrogate(c) -> fail("lone-surrogate")
                    else -> { sb.append(c); i++ }
                }
            }
        }

        fun digits(): Int {
            val st = i
            while (i < s.length && s[i] in '0'..'9') i++
            return i - st
        }

        fun num(): JsonValue {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) fail("bad-number")
            if (s[i] == '0') {
                i++
                if (i < s.length && s[i] in '0'..'9') fail("leading-zero")
            } else if (s[i] in '1'..'9') {
                digits()
            } else fail("bad-number")
            var integral = true
            if (i < s.length && s[i] == '.') {
                integral = false
                i++
                if (digits() == 0) fail("bad-fraction")
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                integral = false
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (digits() == 0) fail("bad-exponent")
            }
            val t = s.substring(start, i)
            if (integral) {
                val l = t.toLongOrNull()
                if (l != null) return JLong(l)
            }
            val d = t.toDoubleOrNull() ?: throw ParseFail(start, "bad-number")
            if (d.isNaN() || d.isInfinite()) throw ParseFail(start, "number-out-of-range")
            return JDouble(d)
        }
    }
}
