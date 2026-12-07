package com.lulabs.wakelu.link

/*
 * Wakelu Link (0.3) — a tiny strict JSON reader/writer for the Link wire format and Link's own state file.
 * PURE KOTLIN (no android.*, no org.json) so the wire codec is JVM-tested.
 *
 * Why not the 0.2 MiniJson: Link is built in parallel with it and must not depend on an API that isn't frozen; this
 * file is ~200 lines and keeps the Link codec self-contained. Values:
 *   object -> LinkedHashMap<String, Any?> (insertion order; duplicate keys are an error), array -> List<Any?>,
 *   string -> String, number -> Long when integral and in range, else Double, true/false -> Boolean, null -> null.
 * Errors are values (never exceptions out of parse()). Limits: depth 32, input bytes <= maxBytes.
 */
object LinkJson {
    const val MAX_DEPTH = 32
    const val DEFAULT_MAX_BYTES = 1 shl 20

    sealed class Parsed {
        data class Ok(val value: Any?) : Parsed()
        data class Err(val message: String, val at: Int) : Parsed()
    }

    /** UTF-8 byte length without allocating. Lone surrogates count 3 (they are rejected by the parser anyway). */
    fun utf8Len(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            n += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> { i++; 4 }
                else -> 3
            }
            i++
        }
        return n
    }

    fun parse(text: String, maxBytes: Int = DEFAULT_MAX_BYTES): Parsed {
        if (text.length > maxBytes || utf8Len(text) > maxBytes) return Parsed.Err("too-big", 0)
        val p = P(text)
        return try {
            p.ws()
            if (p.i >= text.length) return Parsed.Err("empty", 0)
            val v = p.value(0)
            p.ws()
            if (p.i != text.length) Parsed.Err("trailing", p.i) else Parsed.Ok(v)
        } catch (e: Bad) {
            Parsed.Err(e.message ?: "bad", p.i)
        } catch (e: StackOverflowError) {
            Parsed.Err("depth", p.i)
        } catch (e: RuntimeException) {
            Parsed.Err("bad", p.i)
        }
    }

    /** Parse and require an object at the top. */
    fun parseObject(text: String, maxBytes: Int = DEFAULT_MAX_BYTES): Map<String, Any?>? {
        val r = parse(text, maxBytes)
        @Suppress("UNCHECKED_CAST")
        return if (r is Parsed.Ok && r.value is Map<*, *>) r.value as Map<String, Any?> else null
    }

    private class Bad(msg: String) : RuntimeException(msg)

    private class P(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
            }
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw Bad("depth")
            if (i >= s.length) throw Bad("eof")
            return when (val c = s[i]) {
                '{' -> obj(depth + 1)
                '[' -> arr(depth + 1)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw Bad("unexpected")
            }
        }

        fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw Bad("literal")
            i += word.length
            return v
        }

        fun obj(depth: Int): Map<String, Any?> {
            i++ // {
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') throw Bad("key")
                val k = str()
                ws()
                if (i >= s.length || s[i] != ':') throw Bad("colon")
                i++
                ws()
                val v = value(depth)
                if (m.containsKey(k)) throw Bad("dup-key")
                m[k] = v
                ws()
                if (i >= s.length) throw Bad("eof")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> throw Bad("obj")
                }
            }
        }

        fun arr(depth: Int): List<Any?> {
            i++ // [
            val l = ArrayList<Any?>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                ws()
                l.add(value(depth))
                ws()
                if (i >= s.length) throw Bad("eof")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> throw Bad("arr")
                }
            }
        }

        fun str(): String {
            i++ // opening quote
            val b = StringBuilder()
            while (true) {
                if (i >= s.length) throw Bad("eof-string")
                val c = s[i]
                when {
                    c == '"' -> { i++; return b.toString() }
                    c == '\\' -> {
                        if (i + 1 >= s.length) throw Bad("escape")
                        val e = s[i + 1]
                        i += 2
                        when (e) {
                            '"' -> b.append('"')
                            '\\' -> b.append('\\')
                            '/' -> b.append('/')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                val cp = hex4()
                                val ch = cp.toChar()
                                if (Character.isHighSurrogate(ch)) {
                                    if (i + 6 <= s.length && s[i] == '\\' && s[i + 1] == 'u') {
                                        i += 2
                                        val lo = hex4().toChar()
                                        if (!Character.isLowSurrogate(lo)) throw Bad("surrogate")
                                        b.append(ch).append(lo)
                                    } else throw Bad("surrogate")
                                } else if (Character.isLowSurrogate(ch)) throw Bad("surrogate")
                                else b.append(ch)
                            }
                            else -> throw Bad("escape")
                        }
                    }
                    c.code < 0x20 -> throw Bad("control-char")
                    Character.isHighSurrogate(c) -> {
                        if (i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) { b.append(c).append(s[i + 1]); i += 2 }
                        else throw Bad("surrogate")
                    }
                    Character.isLowSurrogate(c) -> throw Bad("surrogate")
                    else -> { b.append(c); i++ }
                }
            }
        }

        fun hex4(): Int {
            if (i + 4 > s.length) throw Bad("hex")
            var v = 0
            for (k in 0 until 4) {
                val d = Character.digit(s[i + k], 16)
                if (d < 0) throw Bad("hex")
                v = v * 16 + d
            }
            i += 4
            return v
        }

        fun num(): Any {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) throw Bad("number")
            if (s[i] == '0') {
                i++
                if (i < s.length && s[i] in '0'..'9') throw Bad("leading-zero")
            } else if (s[i] in '1'..'9') {
                while (i < s.length && s[i] in '0'..'9') i++
            } else throw Bad("number")
            var integral = true
            if (i < s.length && s[i] == '.') {
                integral = false
                i++
                if (i >= s.length || s[i] !in '0'..'9') throw Bad("number")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                integral = false
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') throw Bad("number")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val t = s.substring(start, i)
            if (integral) {
                val l = t.toLongOrNull()
                if (l != null) return l
            }
            val d = t.toDoubleOrNull() ?: throw Bad("number")
            if (d.isNaN() || d.isInfinite()) throw Bad("number")
            return d
        }
    }

    // ------------------------------------------------------------------------------------------------ writer

    /** Compact deterministic writer. Maps keep their iteration order. Non-finite doubles are written as null. */
    fun write(v: Any?): String = StringBuilder().also { w(it, v) }.toString()

    private fun w(b: StringBuilder, v: Any?) {
        when (v) {
            null -> b.append("null")
            is String -> q(b, v)
            is Boolean -> b.append(if (v) "true" else "false")
            is Int, is Long, is Short, is Byte -> b.append(v.toString())
            is Double -> if (v.isNaN() || v.isInfinite()) b.append("null") else b.append(fmtDouble(v))
            is Float -> w(b, v.toDouble())
            is Map<*, *> -> {
                b.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) b.append(',')
                    first = false
                    q(b, k.toString()); b.append(':'); w(b, x)
                }
                b.append('}')
            }
            is Iterable<*> -> {
                b.append('[')
                var first = true
                for (x in v) { if (!first) b.append(','); first = false; w(b, x) }
                b.append(']')
            }
            is Array<*> -> w(b, v.asList())
            else -> q(b, v.toString())
        }
    }

    private fun fmtDouble(d: Double): String {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return d.toLong().toString() + ".0"
        return d.toString()
    }

    fun quote(s: String): String = StringBuilder().also { q(it, s) }.toString()

    private fun q(b: StringBuilder, s: String) {
        b.append('"')
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c == '\r' -> b.append("\\r")
                c == '\t' -> b.append("\\t")
                c == '\b' -> b.append("\\b")
                c == '\u000C' -> b.append("\\f")
                c.code < 0x20 || c == '\u2028' || c == '\u2029' -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
        }
        b.append('"')
    }
}
