// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/DeepLinks.kt (sha256 fb1087ecfdab5c6c), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.engine.Days
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.LocalDate

/*
 * Wakelu 0.2 (lane D): `wakelu://` links (catalog + confirm flags: agent-ready.md §8). PURE KOTLIN, strict:
 * scheme exactly "wakelu", known hosts only (lower case), optional single trailing "/", no other path, no fragment,
 * no raw spaces / control characters, <= 2048 chars, query percent-decoded as UTF-8 ("+" = space; a malformed escape
 * or invalid UTF-8 -> Bad), a duplicate parameter -> Bad, a bad value -> Bad(reason), unknown parameters ignored.
 * Values are validated here as far as possible without the clock; past dates are External's job.
 * The Android layer applies a parsed change with by = "deeplink" (confirm = true -> the confirm screen first; on
 * "Allow" it applies the change, and if that returns NEEDS_APPROVAL, approves that very entry with External.approve(seq)
 * — changed after R5a: there is no approved flag any more). A "rid" starting with "undo:" -> Bad("bad:rid") (R5a M1).
 * Changed after R5c (SHOULD-3): `add?time=…` is confirm = true too (only on / cancel-skip / resume run at once, and those
 * need the alarm's unguessable uuid); the manifest filter has no BROWSABLE (web pages can't fire these links).
 */
object DeepLinks {
    const val MAX_LEN = 2048
    private const val PREFIX = "wakelu://"
    private val TIME = Regex("^([01]?[0-9]|2[0-3]):([0-5][0-9])$")
    private val DAY_NAMES = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    fun parse(uri: String): DeepLink = try { inner(uri) } catch (t: Throwable) { DeepLink.Bad("internal") }

    private class BadLink(val reason: String) : Exception(reason) { override fun fillInStackTrace(): Throwable = this }

    private fun bad(reason: String): Nothing = throw BadLink(reason)

    private fun inner(uri: String): DeepLink = try { body(uri) } catch (b: BadLink) { DeepLink.Bad(b.reason) }

    private fun body(uri: String): DeepLink {
        if (uri.length > MAX_LEN) bad("too-long")
        if (!uri.startsWith(PREFIX)) bad("bad:scheme")
        for (c in uri) if (c.code <= 0x20 || c.code == 0x7F) bad("bad:char")
        val rest = uri.substring(PREFIX.length)
        if ('#' in rest) bad("bad:fragment")
        val q = rest.indexOf('?')
        var host = if (q < 0) rest else rest.substring(0, q)
        if (host.endsWith("/")) host = host.dropLast(1)
        if ('/' in host) bad("bad:path")
        val p = query(if (q < 0) "" else rest.substring(q + 1))
        fun rid(): String = p["rid"]?.let { if (Rules.requestIdOk(it)) it else bad("bad:rid") } ?: ""
        fun id(): String {
            val v = p["id"] ?: bad("missing:id")
            if (!Rules.uuidOk(v)) bad("bad:id")
            return Rules.normUuid(v)
        }
        return when (host) {
            "add" -> add(p, rid())
            "on" -> DeepLink.Change(ExternalChange.SetEnabled(id(), true, rid()), confirm = false)
            "off" -> DeepLink.Change(ExternalChange.SetEnabled(id(), false, rid()), confirm = true)
            "delete" -> DeepLink.Change(ExternalChange.Delete(id(), rid()), confirm = true)
            "skip-next" -> DeepLink.Change(ExternalChange.SkipNext(id(), rid()), confirm = true)
            "cancel-skip" -> DeepLink.Change(ExternalChange.CancelSkip(id(), rid()), confirm = false)
            "pause" -> {
                val u = p["until"] ?: bad("missing:until")
                DeepLink.Change(ExternalChange.PauseUntil(id(), Codec.parseDate(u) ?: bad("bad:until"), rid()), confirm = true)
            }
            "resume" -> DeepLink.Change(ExternalChange.PauseUntil(id(), null, rid()), confirm = false)
            "open" -> DeepLink.Open(id())
            "alarms" -> DeepLink.Open("")
            "" -> bad("missing:host")
            else -> bad("bad:host")
        }
    }

    private fun add(p: Map<String, String>, rid: String): DeepLink {
        val text = p["text"]
        if (text != null) {
            if (p.containsKey("time") || p.containsKey("days") || p.containsKey("date") || p.containsKey("label") ||
                p.containsKey("skipDaysOff")) bad("bad:conflict")
            val t = text.trim()
            if (t.isEmpty()) bad("bad:text")
            return DeepLink.AddText(t)
        }
        val time = p["time"] ?: bad("missing:time")
        val m = TIME.matchEntire(time) ?: bad("bad:time")
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        val days = p["days"]?.let { days(it) } ?: 0
        val date: LocalDate? = p["date"]?.let { Codec.parseDate(it) ?: bad("bad:date") }
        if (date != null && days != 0) bad("bad:date")
        // R5a M9 (changed after R5a): a link label is repaired (line breaks -> spaces, control / bidi characters
        // dropped, cut to 40 at a code-point boundary), never refused — the alarm is still made.
        val label = p["label"]?.let { Rules.repairLabel(it) } ?: ""
        val skip = p["skipDaysOff"]?.let { when (it) { "0" -> false; "1" -> true; else -> bad("bad:skipDaysOff") } }
        val spec = AlarmSpec(hour = hour, minute = minute, days = days, date = date, label = label, skipDaysOff = skip)
        // Changed after R5c (SHOULD-3): any app or page can fire a link, so a link's Add always waits for the user's one tap on
        // the confirm screen (which shows the time, label and days), like add?text= waits for them to save.
        return DeepLink.Change(ExternalChange.Add(spec, rid), confirm = true)
    }

    private fun days(v: String): Int {
        when (v.lowercase()) {
            "weekdays" -> return Days.WEEKDAYS
            "weekend" -> return Days.WEEKEND
            "everyday" -> return Days.EVERY_DAY
        }
        if (v.isEmpty()) bad("bad:days")
        var mask = 0
        for (part in v.split(',')) {
            val k = DAY_NAMES.indexOf(part.lowercase())
            if (k < 0) bad("bad:days")
            val bit = 1 shl k
            if (mask and bit != 0) bad("bad:days")
            mask = mask or bit
        }
        return mask
    }

    private fun query(q: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (q.isEmpty()) return out
        for (seg in q.split('&')) {
            if (seg.isEmpty()) continue
            val eq = seg.indexOf('=')
            val k = decode(if (eq < 0) seg else seg.substring(0, eq))
            val v = if (eq < 0) "" else decode(seg.substring(eq + 1))
            if (k.isEmpty()) bad("bad:query")
            if (out.containsKey(k)) bad("dup:$k")
            out[k] = v
        }
        return out
    }

    /** Strict application/x-www-form-urlencoded value decoding (UTF-8). */
    private fun decode(s: String): String {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' -> {
                    if (i + 2 >= s.length) bad("bad:encoding")
                    val h = hex(s[i + 1]) * 16 + hex(s[i + 2])
                    bytes.write(h)
                    i += 3
                }
                c == '+' -> { bytes.write(' '.code); i++ }
                else -> {
                    val j = s.indexOfAny(charArrayOf('%', '+'), i).let { if (it < 0) s.length else it }
                    val run = s.substring(i, j)
                    if (Rules.hasLoneSurrogate(run)) bad("bad:encoding")
                    val b = run.toByteArray(Charsets.UTF_8)
                    bytes.write(b, 0, b.size)
                    i = j
                }
            }
        }
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try { dec.decode(ByteBuffer.wrap(bytes.toByteArray())).toString() } catch (e: Exception) { bad("bad:encoding") }
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> bad("bad:encoding")
    }
}
