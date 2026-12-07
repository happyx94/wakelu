package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.backup.JArr
import com.lulabs.wakelu.backup.JBool
import com.lulabs.wakelu.backup.JDouble
import com.lulabs.wakelu.backup.JLong
import com.lulabs.wakelu.backup.JNull
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.MiniJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * Wakelu 1.0 lane U: bounds the org.json stand-in's fidelity gap. (1) The AOSP behaviours the stores depend on
 * (number printing, '/' escaping, coercions, null handling, ordering). (2) Every frozen store fixture, written through
 * the stand-in, is parsed by Wakelu's own strict, independent parser (backup/MiniJson) and must give the same value
 * at every path — so the bytes are valid strict JSON and the stand-in reads them the way a strict reader does.
 */
object ShimChecks {
    fun run() {
        T.group = "shim"
        T.check("long prints as an integer", JSONObject().put("a", 1762790400000L).toString() == "{\"a\":1762790400000}")
        T.check("whole double prints as an integer (AOSP numberToString)", JSONObject().put("a", 3.0).toString() == "{\"a\":3}")
        T.check("fraction prints as Double.toString", JSONObject().put("a", 0.5).toString() == "{\"a\":0.5}")
        T.check("'/' escaped as \\/, quote / backslash / newline escaped",
            JSONObject().put("s", "a/b\"c\\d\ne").toString() == "{\"s\":\"a\\/b\\\"c\\\\d\\ne\"}")
        T.check("control char -> \\u0001, CJK + emoji raw", JSONObject().put("s", "\u0001週🥞").toString() == "{\"s\":\"\\u0001週🥞\"}")
        T.check("insertion order kept", JSONObject().put("z", 1).put("a", 2).put("m", 3).toString() == "{\"z\":1,\"a\":2,\"m\":3}")
        T.check("put(name, null) removes", JSONObject().put("a", 1).put("a", null as Any?).toString() == "{}")
        val o = JSONObject("{\"i\":\"12\",\"d\":1.9,\"n\":null,\"b\":\"true\",\"big\":1762790400000,\"neg\":-5}")
        T.check("optInt(\"12\") = 12, optInt(1.9) = 1", o.optInt("i") == 12 && o.optInt("d") == 1)
        T.check("optLong of a big number", o.optLong("big") == 1762790400000L && o.opt("big") is Long && o.opt("neg") is Int)
        T.check("optString(null value) = \"null\" (AOSP quirk), optString(missing, fb) = fb", o.optString("n", "x") == "null" &&
            o.optString("zz", "fb") == "fb")
        T.check("optBoolean(\"true\") = true", o.optBoolean("b"))
        T.check("getLong(missing) throws JSONException(No value for)", try { o.getLong("zz"); false } catch (e: org.json.JSONException) {
            e.message == "No value for zz" })
        T.check("optJSONArray(not an array) = null", o.optJSONArray("i") == null)
        val arr = JSONArray("[1,\"x\",null]")
        T.check("JSONArray opt / optString", arr.length() == 3 && arr.optString(1, null) == "x" && arr.opt(5) == null && arr.isNull(2))

        for (name in listOf("store-011.json", "store-020.json")) {
            val f = File(Frozen.fixtures, name)
            if (!f.exists()) { T.check("$name present for the strict-parser cross-check", false); continue }
            val text = f.readText(Charsets.UTF_8)
            val strict = MiniJson.parse(text, 1 shl 22)
            T.check("$name parses with Wakelu's strict MiniJson", strict is JsonParse.Ok) { "$strict".take(120) }
            if (strict !is JsonParse.Ok) continue
            val a = canon(JSONObject(text))
            val b = canon(strict.value)
            T.check("$name: org.json stand-in and MiniJson read the same value at every path (${a.length} chars canon)", a == b) {
                val i = a.zip(b).indexOfFirst { it.first != it.second }; "first diff at $i: ${a.drop(maxOf(0, i - 30)).take(60)} | ${b.drop(maxOf(0, i - 30)).take(60)}"
            }
        }
    }

    private fun canon(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "${it}=${canon(v.opt(it))}" }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.opt(it)) }
        is String -> "s:" + v
        is Boolean -> "b:$v"
        is Int, is Long -> "n:$v"
        is Double -> if (v == Math.floor(v) && !v.isInfinite()) "n:${v.toLong()}" else "n:$v"
        null -> "null"
        else -> if (v == JSONObject.NULL) "null" else "?${v.javaClass}"
    }

    private fun canon(v: JsonValue): String = when (v) {
        is JObj -> v.fields.keys.sorted().joinToString(",", "{", "}") { "${it}=${canon(v.fields[it]!!)}" }
        is JArr -> v.items.joinToString(",", "[", "]") { canon(it) }
        is JStr -> "s:" + v.v
        is JBool -> "b:${v.v}"
        is JLong -> "n:${v.v}"
        is JDouble -> if (v.v == Math.floor(v.v) && !v.v.isInfinite()) "n:${v.v.toLong()}" else "n:${v.v}"
        JNull -> "null"
    }
}
