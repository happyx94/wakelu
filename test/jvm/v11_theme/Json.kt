package com.lulabs.wakelu.test.v11theme

/* Wakelu 1.1 lane T: a tiny JSON reader for tokens.json (objects, arrays, strings, numbers, true / false / null).
 * Pure Kotlin, no org.json (the suite runs on a plain JVM). Objects keep key order (LinkedHashMap). */
object Json {
    fun parse(s: String): Any? { val p = P(s); p.ws(); val v = p.value(); p.ws(); require(p.i == s.length) { "trailing data at ${p.i}" }; return v }

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            require(i < s.length) { "unexpected end" }
            return when (s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> str()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> num()
            }
        }
        fun lit(w: String, v: Any?): Any? { require(s.startsWith(w, i)) { "bad literal at $i" }; i += w.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); require(s[i] == ':') { "':' expected at $i" }; i++
                m[k] = value(); ws()
                when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> error("',' or '}' expected at $i") }
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                when (s[i]) { ',' -> i++; ']' -> { i++; return l }; else -> error("',' or ']' expected at $i") }
            }
        }
        fun str(): String {
            require(s[i] == '"') { "string expected at $i" }; i++
            val b = StringBuilder()
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        val e = s[i++]
                        when (e) {
                            'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b')
                            'f' -> b.append('\u000C'); '/' -> b.append('/'); '\\' -> b.append('\\'); '"' -> b.append('"')
                            'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> error("bad escape at $i")
                        }
                    }
                    else -> b.append(c)
                }
            }
        }
        fun num(): Double {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(st, i).toDouble()
        }
    }
}

@Suppress("UNCHECKED_CAST")
fun Any?.o(k: String): Map<String, Any?> = (this as Map<String, Any?>)[k] as Map<String, Any?>
@Suppress("UNCHECKED_CAST")
fun Any?.l(k: String): List<Any?> = (this as Map<String, Any?>)[k] as List<Any?>
@Suppress("UNCHECKED_CAST")
fun Any?.s(k: String): String? = (this as Map<String, Any?>)[k] as? String
@Suppress("UNCHECKED_CAST")
fun Any?.n(k: String): Double? = (this as Map<String, Any?>)[k] as? Double
