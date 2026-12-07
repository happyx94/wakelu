package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*

/* MiniJson conformance: valid inputs, >= 80 malformed inputs, specific error codes, writer. */
object JsonCases {
    private fun ok(s: String): JsonValue? = (MiniJson.parse(s) as? JsonParse.Ok)?.value
    private fun err(s: String): String? = (MiniJson.parse(s) as? JsonParse.Err)?.msg

    val MALFORMED = listOf(
        "", " ", "\n\t", "{", "}", "[", "]", "{]", "[}", "{\"a\"}", "{\"a\":}", "{\"a\" 1}", "{\"a\":1,}", "[1,]", "[,1]",
        "[1 2]", "{,}", "{\"a\":1 \"b\":2}", "{a:1}", "{'a':1}", "['x']", "\"abc", "\"a\\\"", "\"\\x\"", "\"\\u12\"",
        "\"\\u12G4\"", "\"\\uD800\"", "\"\\uDC00\"", "\"\\uD800\\u0041\"", "\"\\uD83D\"x", "\"tab\tin\"", "\"nl\nin\"",
        "\"\u0001\"", "01", "-01", "00", "1.", ".5", "-", "+1", "1e", "1e+", "1E-", "--1", "1.e3", "0x10", "1_000",
        "NaN", "Infinity", "-Infinity", "nul", "nulll", "tru", "True", "FALSE", "fals", "undefined", "null null", "1 2",
        "{} {}", "[] x", "{\"a\":1}}", "[[1]]]", "{\"a\":1,\"a\":2}", "{\"x\":{\"k\":1,\"k\":1}}", "/*c*/1", "1//c",
        "[1,,2]", "{\"a\"::1}", "{\"a\":1;\"b\":2}", "\u00A01", "[\"\\a\"]", "[\"\\'\"]", "[1e400]", "[-1e400]",
        "{\"\\uD800\":1}", "\"\u2028x\u0000\"", "[\"a\"\"b\"]", "{\"a\":[}", "{\"a\":{]}", "1.5.2", "1e5e5", "[1.0e]",
        "\"\\", "\"\\u\"", "[t]", "[n]", "{\"a\":tru}", "[\"\\uDFFF\\uD800\"]",
    )

    fun run() {
        // --- valid
        T.eq("json.ok.null", ok("null"), JNull)
        T.eq("json.ok.true", ok("true"), JBool(true))
        T.eq("json.ok.false", ok(" false "), JBool(false))
        T.eq("json.ok.zero", ok("0"), JLong(0))
        T.eq("json.ok.negzero-int", ok("-0"), JLong(0))
        T.eq("json.ok.int", ok("123"), JLong(123))
        T.eq("json.ok.neg", ok("-42"), JLong(-42))
        T.eq("json.ok.long-max", ok("9223372036854775807"), JLong(Long.MAX_VALUE))
        T.eq("json.ok.long-min", ok("-9223372036854775808"), JLong(Long.MIN_VALUE))
        T.test("json.ok.long-overflow-double") { ok("9223372036854775808") is JDouble }
        T.eq("json.ok.frac", ok("1.5"), JDouble(1.5))
        T.eq("json.ok.exp", ok("1e3"), JDouble(1000.0))
        T.eq("json.ok.exp-neg", ok("25E-1"), JDouble(2.5))
        T.eq("json.ok.exp-plus", ok("2e+2"), JDouble(200.0))
        T.eq("json.ok.str-empty", ok("\"\""), JStr(""))
        T.eq("json.ok.str-escapes", ok("\"\\\"\\\\\\/\\b\\f\\n\\r\\t\""), JStr("\"\\/\b\u000C\n\r\t"))
        T.eq("json.ok.str-unicode", ok("\"\\u00e9\\u4E2D\""), JStr("é中"))
        T.eq("json.ok.str-pair", ok("\"\\uD83D\\uDE00\""), JStr("\uD83D\uDE00"))
        T.eq("json.ok.str-raw-utf", ok("\"日本 ✓ \uD83D\uDE00\""), JStr("日本 ✓ \uD83D\uDE00"))
        T.eq("json.ok.str-u2028-raw", ok("\"a\u2028b\""), JStr("a\u2028b"))
        T.eq("json.ok.arr-empty", ok("[]"), JArr(emptyList()))
        T.eq("json.ok.arr", ok("[1, \"a\", null, true]"), JArr(listOf(JLong(1), JStr("a"), JNull, JBool(true))))
        T.eq("json.ok.obj-empty", ok("{ }"), JObj(emptyMap()))
        T.test("json.ok.obj-order") { (ok("{\"b\":1,\"a\":2}") as JObj).fields.keys.toList() == listOf("b", "a") }
        T.test("json.ok.nested") { ((ok("{\"a\":[{\"b\":[[]]}]}") as JObj).fields["a"] as JArr).items.size == 1 }
        T.test("json.ok.ws-all") { ok(" \t\n\r{ \"a\" \t: \r\n1 }\n") is JObj }
        T.test("json.ok.depth-32") { ok("[".repeat(32) + "]".repeat(32)) is JArr }
        T.eq("json.err.depth-33", err("[".repeat(33) + "]".repeat(33)), "too-deep")
        T.eq("json.err.depth-10000", err("[".repeat(10000)), "too-deep")
        T.test("json.ok.key-empty") { (ok("{\"\":1}") as JObj).fields.containsKey("") }
        T.test("json.ok.key-escaped-same-different") { (ok("{\"a\":1,\"\\u0061b\":2}") as JObj).fields.size == 2 }

        // --- specific error codes
        T.eq("json.err.code.empty", err(""), "empty")
        T.eq("json.err.code.dup", err("{\"a\":1,\"a\":2}"), "duplicate-key")
        T.eq("json.err.code.dup-escaped", err("{\"a\":1,\"\\u0061\":2}"), "duplicate-key")
        T.eq("json.err.code.trailing", err("1 2"), "trailing-data")
        T.eq("json.err.code.leading-zero", err("012"), "leading-zero")
        T.eq("json.err.code.lone-high", err("\"\\uD800\""), "lone-surrogate")
        T.eq("json.err.code.lone-low", err("\"\\uDC00\""), "lone-surrogate")
        T.eq("json.err.code.control", err("\"a\u0001\""), "control-char")
        T.eq("json.err.code.bad-escape", err("\"\\q\""), "bad-escape")
        T.eq("json.err.code.out-of-range", err("1e999"), "number-out-of-range")
        T.eq("json.err.code.too-big", (MiniJson.parse("[" + "1,".repeat(600) + "1]", maxBytes = 1000) as? JsonParse.Err)?.msg, "too-big")
        T.test("json.err.code.raw-lone-surrogate") { MiniJson.parse("\"a\uD800b\"") is JsonParse.Err }
        T.test("json.err.pos-nonneg") { ((MiniJson.parse("[1,]") as JsonParse.Err).pos) >= 0 }

        MALFORMED.forEachIndexed { k, s -> T.test("json.malformed.%03d".format(k)) { MiniJson.parse(s) is JsonParse.Err } }
        T.check("json.malformed.count>=80", MALFORMED.size >= 80) { "only ${MALFORMED.size}" }

        // --- writer
        T.eq("json.write.compact", MiniJson.write(MiniJson.obj("a" to JLong(1), "b" to JArr(listOf(JBool(true), JNull)))), "{\"a\":1,\"b\":[true,null]}")
        T.eq("json.write.pretty", MiniJson.write(MiniJson.obj("a" to JLong(1), "b" to JArr(listOf(JLong(2)))), pretty = true),
            "{\n  \"a\": 1,\n  \"b\": [\n    2\n  ]\n}")
        T.eq("json.write.empty-obj-pretty", MiniJson.write(JObj(emptyMap()), pretty = true), "{}")
        T.eq("json.write.empty-arr-pretty", MiniJson.write(JArr(emptyList()), pretty = true), "[]")
        T.eq("json.write.escape-quote", MiniJson.write(JStr("a\"b\\c")), "\"a\\\"b\\\\c\"")
        T.eq("json.write.escape-ctrl", MiniJson.write(JStr("\n\t\u0001")), "\"\\n\\t\\u0001\"")
        T.eq("json.write.u2028", MiniJson.write(JStr("\u2028\u2029")), "\"\\u2028\\u2029\"")
        T.eq("json.write.lone-surrogate", MiniJson.write(JStr("a\uD800")), "\"a\uFFFD\"")
        T.eq("json.write.utf8-kept", MiniJson.write(JStr("é中\uD83D\uDE00")), "\"é中\uD83D\uDE00\"")
        T.eq("json.write.nan", MiniJson.write(JDouble(Double.NaN)), "null")
        T.eq("json.write.inf", MiniJson.write(JDouble(Double.POSITIVE_INFINITY)), "null")
        T.eq("json.write.long-min", MiniJson.write(JLong(Long.MIN_VALUE)), "-9223372036854775808")
        T.test("json.write.double-roundtrip") { ok(MiniJson.write(JDouble(0.1))) == JDouble(0.1) }
        val sample = "{\"s\":\"x\\u0000y\",\"n\":[1,-2,3.25,1.0E10],\"o\":{\"k\":null,\"t\":true},\"u\":\"\\uD83D\\uDE00\"}"
        T.test("json.write.roundtrip-compact") { ok(sample)!!.let { v -> ok(MiniJson.write(v)) == v } }
        T.test("json.write.roundtrip-pretty") { ok(sample)!!.let { v -> ok(MiniJson.write(v, pretty = true)) == v } }
        T.test("json.write.deterministic") { ok(sample)!!.let { MiniJson.write(it) == MiniJson.write(ok(sample)!!) } }
        T.eq("json.utf8len.ascii", MiniJson.utf8Length("abc"), 3L)
        T.eq("json.utf8len.mixed", MiniJson.utf8Length("é中\uD83D\uDE00"), 9L)
        T.eq("json.utf8len.lone", MiniJson.utf8Length("\uD800"), 3L)
    }
}
