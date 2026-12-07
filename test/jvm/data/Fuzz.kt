package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.engine.Series
import java.util.Random

/* Fuzzers: mutated backup / change-log JSON, random deep links, random External changes. Counted "exceptions" include
 * any exception that escaped AND any internal catch-all result ("internal:..."), which would mean a hidden bug. */
object Fuzz {
    var n = 0
    var exceptions = 0
    val examples = ArrayList<String>()

    private fun bad(what: String) {
        exceptions++
        if (examples.size < 8) examples += what
    }

    private val TOKENS = arrayOf("{", "}", "[", "]", ",", ":", "\"", "\\", "null", "true", "-", "0", "1e999", "9223372036854775808",
        "\\u", "\\uD800", "\u0000", "\uD800", "é", "\"hour\":", "\"alarms\":", "\"daysOff\":{}", "\"version\":2", "  ", "\n", "NaN")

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

    private fun json(r: Random, text: String) {
        n++
        try {
            val p = MiniJson.parse(text)
            if (p is JsonParse.Err && p.msg.startsWith("internal")) bad("parse ${p.msg}")
            when (val d = Backup.decode(text)) {
                is Decoded.Err -> { if (d.detail.startsWith("internal")) bad("decode ${d.detail}") }
                is Decoded.Ok -> {
                    val mode = if (r.nextBoolean()) RestoreMode.MERGE else RestoreMode.REPLACE
                    val base = RandStore(r.nextLong()).store()
                    val g = F.Gen(700_000)
                    Restore.apply(base, d.doc, mode, F.NOW, F.ZONE) { g.next() }
                    Backup.encode(d.doc)
                }
            }
            val l = ChangeLogJson.decode(text)
            if (l.warnings.any { it.startsWith("internal") }) bad("changelog ${l.warnings}")
        } catch (t: Throwable) { bad("json threw $t on ${text.take(80)}") }
    }

    private fun link(r: Random) {
        n++
        val parts = arrayOf("wakelu://", "add", "on", "off", "pause", "open", "?", "&", "=", "time", "7:00", "days", "mon,tue",
            "date", "2026-12-01", "label", "%", "%E8%B5%B7", "%ZZ", "+", "#", "/", "id", F.U1, "until", "rid", "x:1", "text", "é", "\uD800", " ")
        val sb = StringBuilder()
        repeat(r.nextInt(12)) { sb.append(parts[r.nextInt(parts.size)]) }
        val s = if (r.nextInt(3) == 0) mutate(r, "wakelu://add?time=7:00&days=weekdays&label=Wake+up&rid=a:1") else sb.toString()
        try {
            val p = DeepLinks.parse(s)
            if (p is DeepLink.Bad && p.reason == "internal") bad("link internal on $s")
            if (p is DeepLink.Change) external(p.change, "deeplink", r)
        } catch (t: Throwable) { bad("link threw $t on $s") }
    }

    private fun external(c: ExternalChange, by: String, r: Random, store: com.lulabs.wakelu.data.StoreData? = null) {
        val d = store ?: RandStore(r.nextLong()).store()
        val res = External.apply(d, ChangeLog(), c, by, F.NOW, F.ZONE, r.nextBoolean(), F.gen())
        if (res.reason.startsWith("internal")) bad("external ${res.reason} for $c")
        if ((res.status == ApplyStatus.APPLIED) != (res.op != null)) bad("external op/status mismatch ${res.status} for $c")
        if (res.status != ApplyStatus.DUPLICATE && res.change == null) bad("external no change logged for $c")
        if (res.status == ApplyStatus.APPLIED) Exec.run(d, res.op)
    }

    private fun randomChange(r: Random, d: com.lulabs.wakelu.data.StoreData): ExternalChange {
        val ids = d.alarms.map { it.uuid } + listOf(F.u(999), "nope", "")
        val u = ids[r.nextInt(ids.size)]
        val rid = arrayOf("", "a:1", "bad rid", "undo:3")[r.nextInt(4)]
        val date = F.TODAY.plusDays((r.nextInt(60) - 20).toLong())
        fun ri(lo: Int, hi: Int) = lo + r.nextInt(hi - lo + 1)
        return when (r.nextInt(9)) {
            0 -> ExternalChange.Add(AlarmSpec(hour = ri(-1, 24), minute = ri(-1, 60), days = ri(-1, 128), date = if (r.nextBoolean()) date else null,
                label = arrayOf("", "x", "a\u0000", "y".repeat(41))[r.nextInt(4)], series = if (r.nextBoolean()) Series(ri(0, 800), ri(0, 25), ri(0, 2)) else null,
                volume = if (r.nextBoolean()) ri(-5, 105) else null, wakeCheckMin = ri(0, 11), sunriseMin = ri(0, 31), groupUuid = if (r.nextBoolean()) "" else u), rid)
            1 -> ExternalChange.Edit(u, AlarmPatch(hour = if (r.nextBoolean()) ri(-1, 24) else null, date = if (r.nextBoolean()) Opt(if (r.nextBoolean()) date else null) else null,
                days = if (r.nextBoolean()) ri(-1, 128) else null, volume = if (r.nextBoolean()) ri(-1, 101) else null, gradualSec = if (r.nextBoolean()) ri(-1, 601) else null,
                groupUuid = if (r.nextBoolean()) d.groups.firstOrNull()?.uuid else null, series = if (r.nextBoolean()) Opt(if (r.nextBoolean()) Series(ri(0, 200), ri(0, 12)) else null) else null), rid)
            2 -> ExternalChange.SetEnabled(u, r.nextBoolean(), rid)
            3 -> ExternalChange.SkipNext(u, rid)
            4 -> ExternalChange.CancelSkip(u, rid)
            5 -> ExternalChange.PauseUntil(u, if (r.nextBoolean()) date else null, rid)
            6 -> ExternalChange.Delete(u, rid)
            7 -> ExternalChange.DaysOffAdd(DayRange(date, date.plusDays(ri(-2, 400).toLong()), arrayOf("", "Trip", "z".repeat(41))[r.nextInt(3)]), rid)
            else -> ExternalChange.DaysOffRemove(d.daysOff.ranges.firstOrNull() ?: DayRange(date, date), rid)
        }
    }

    fun run(jsonCount: Int, linkCount: Int, extCount: Int) {
        val r = Random(20261108L)
        val seeds = (0 until 50).map { k -> RandStore(5000L + k).store() }
        val docs = seeds.map { Backup.encode(Backup.fromStore(it, F.NOW, F.ZONE, "0.2.0", 20), pretty = it.alarms.size % 2 == 0) }
        val logs = seeds.take(10).map { s ->
            var log = ChangeLog()
            for (k in 0 until 6) log = Changes.append(log, External.apply(s, log, randomChange(r, s), "agent:fuzz", F.NOW, F.ZONE, true, F.gen()).change ?: continue)
            ChangeLogJson.encode(log, pretty = s.alarms.size % 2 == 0)
        }
        for (k in 0 until jsonCount) {
            val src = if (k % 5 == 4) logs[r.nextInt(logs.size)] else docs[r.nextInt(docs.size)]
            json(r, if (k % 50 == 0) src else mutate(r, src))
        }
        repeat(linkCount) { link(r) }
        repeat(extCount) {
            n++
            val d = RandStore(r.nextLong()).store()
            val by = arrayOf("user", "agent:alpha", "agent:fuzz", "deeplink", "bad by", "app:com.x")[r.nextInt(6)]
            try { external(randomChange(r, d), by, r, d) } catch (t: Throwable) { bad("external threw $t") }
        }
    }
}
