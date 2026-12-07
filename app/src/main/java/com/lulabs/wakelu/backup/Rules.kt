package com.lulabs.wakelu.backup

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/*
 * Wakelu 0.2 (lane D): the ONE set of value rules shared by External.apply (agents, deep links, other apps, undo),
 * the backup / sync decoder and DeepLinks. PURE KOTLIN. Every limit is documented in agent-ready.md §5.
 */

/** Defaults shared by the editor, Quick add, SET_ALARM, External and the 0.1 -> 0.2 migration. */
object Defaults {
    /** "Skip days off" default for a NEW alarm: true exactly for a repeating alarm whose days are all within Mon–Fri.
     *  (changed after R5a, coordinator R5b ruling) an HOURLY ("Every N hours") alarm defaults to OFF, and a one-off is
     *  always OFF (one-offs never skip days off). */
    fun skipDaysOffFor(days: Int, series: Series? = null): Boolean =
        days != 0 && (days and Days.WEEKEND) == 0 && series?.style != Series.HOURLY
}

object Rules {
    const val LABEL_MAX = 40
    const val GROUP_NAME_MAX = 30
    const val NOTE_MAX = 40
    const val REQUEST_ID_MAX = 64
    /** Backup only: an alarm's own sound URI (content:// / file / builtin:) from this phone. */
    const val SOUND_MAX = 2048
    const val BY_MAX = 64
    /** Dates outside this year range are refused everywhere (typos like 20260-01-01, epoch garbage). */
    const val MIN_YEAR = 2000
    const val MAX_YEAR = 2100
    /** Longest days-off range an outside source may add in one change. */
    const val RANGE_MAX_DAYS = 366

    val WAKE_CHECK_MIN: Set<Int> = setOf(0, 3, 5, 10)
    val SUNRISE_MIN: Set<Int> = setOf(0, 5, 10, 15, 20, 30)

    fun hourOk(h: Int) = h in 0..23
    fun minuteOk(m: Int) = m in 0..59
    fun daysOk(d: Int) = d in 0..127
    fun volumeOk(v: Int) = v in 0..100
    fun snoozeMinOk(v: Int) = v in 0..60
    fun snoozeMaxOk(v: Int) = v == -1 || v in 1..10
    fun gradualOk(v: Int) = v in 0..600
    fun wakeOk(v: Int) = v in WAKE_CHECK_MIN
    fun sunriseOk(v: Int) = v in SUNRISE_MIN
    fun vibPatternOk(v: Int) = v in 0..3
    fun yearOk(d: LocalDate) = d.year in MIN_YEAR..MAX_YEAR

    /** null = valid; else the reason ("bad:series-style" | "bad:series-interval" | "bad:series-count" | "bad:series-span"). */
    fun seriesProblem(s: Series): String? = when (s.style) {
        Series.REPEAT -> when {
            s.intervalMin !in 1..120 -> "bad:series-interval"
            s.count !in 1..10 -> "bad:series-count"
            else -> null
        }
        Series.HOURLY -> when {
            s.intervalMin !in 60..720 || s.intervalMin % 30 != 0 -> "bad:series-interval"
            s.count !in 1..23 -> "bad:series-count"
            s.intervalMin.toLong() * s.count > Series.MAX_SPAN_MIN -> "bad:series-span"
            else -> null
        }
        else -> "bad:series-style"
    }

    /** Characters never allowed in labels / notes / names: C0 + DEL + C1 controls, line/paragraph separators, bidi
     *  embeddings/overrides/isolates (they could make "Agent wants to turn off 6:30" display as something else). */
    fun badChar(c: Char): Boolean {
        val x = c.code
        return x < 0x20 || x in 0x7F..0x9F || x == 0x2028 || x == 0x2029 || x in 0x202A..0x202E || x in 0x2066..0x2069
    }

    /** True when [s] has an unpaired surrogate. */
    fun hasLoneSurrogate(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) { i += 2; continue }
                return true
            }
            if (Character.isLowSurrogate(c)) return true
            i++
        }
        return false
    }

    /** The trimmed text when it is a valid label/note of at most [max] chars (UTF-16 units, like the editor's
     *  LengthFilter), else null. */
    fun cleanText(raw: String, max: Int): String? {
        val t = raw.trim()
        if (t.length > max) return null
        if (hasLoneSurrogate(t)) return null
        for (c in t) if (badChar(c)) return null
        return t
    }

    /** Lenient variant for the backup decoder: drops bad characters and truncates (never splitting a surrogate pair).
     *  Returns the cleaned text and whether anything was changed. */
    fun repairText(raw: String, max: Int): Pair<String, Boolean> {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (Character.isHighSurrogate(c) && i + 1 < raw.length && Character.isLowSurrogate(raw[i + 1])) {
                sb.append(c).append(raw[i + 1]); i += 2; continue
            }
            if (!Character.isSurrogate(c) && !badChar(c)) sb.append(c)
            i++
        }
        var t = sb.toString().trim()
        if (t.length > max) {
            var cut = max
            if (cut > 0 && Character.isHighSurrogate(t[cut - 1])) cut--
            t = t.substring(0, cut).trim()
        }
        return t to (t != raw)
    }

    /** Lenient label repair for fire-and-forget sources (other apps' SET_ALARM, deep links — R5a M9): line breaks and
     *  tabs become spaces, other control / bidi characters and lone surrogates are dropped, then cut to [max] at a
     *  code-point boundary. Never null: such a source never learns of a rejection, so the alarm must still be made. */
    fun repairLabel(raw: String, max: Int = LABEL_MAX): String {
        val spaced = buildString(raw.length) {
            for (c in raw) append(if (c == '\n' || c == '\r' || c == '\t' || c == '\u2028' || c == '\u2029') ' ' else c)
        }
        return repairText(spaced, max).first
    }

    /** Canonical uuid text: 8-4-4-4-12 hex digits (any version/variant nibble), case-insensitive. */
    fun uuidOk(u: String): Boolean {
        if (u.length != 36) return false
        for (k in u.indices) {
            val c = u[k]
            if (k == 8 || k == 13 || k == 18 || k == 23) { if (c != '-') return false }
            else if (!(c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F')) return false
        }
        return true
    }

    fun normUuid(u: String): String = u.lowercase()

    /** External idempotency id: 1..64 chars of [A-Za-z0-9._:-]. (changed after R5a, M1) an id starting with "undo:"
     *  (any case) is refused: Undo never uses request ids (its dedupe key is [Change.undoes]). */
    fun requestIdOk(r: String): Boolean =
        r.length in 1..REQUEST_ID_MAX && !r.startsWith("undo:", ignoreCase = true) &&
            r.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == ':' || it == '-' }

    /** The kept-in-log form of a request id (also accepts ids written before R5a, e.g. "undo:3", so old logs decode). */
    fun storedRequestIdOk(r: String): Boolean =
        r.length in 1..REQUEST_ID_MAX && r.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == ':' || it == '-' }

    /**
     * Who: "user" (this phone's UI / widgets / notifications), "restore", "deeplink", "app:<package>" (another app's
     * SET_ALARM; package = [A-Za-z0-9._]{1,100}), "agent:<name>" (0.3 Link; name = [A-Za-z0-9._-]{1,40}).
     */
    fun byOk(by: String): Boolean = when {
        by == "user" || by == "restore" || by == "deeplink" -> true
        by.startsWith("app:") -> by.length in 5..104 && by.substring(4).all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' }
        by.startsWith("agent:") -> by.length in 7..46 && by.substring(6).all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
        else -> false
    }

    /** A `by` safe to write into the log even when it was refused (bad characters dropped, <= 64 chars). */
    fun sanitizeBy(by: String): String {
        val t = by.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == ':' || it == '-' }.take(BY_MAX)
        return if (t.isEmpty()) "invalid" else t
    }

    /** Sounds an OUTSIDE source may set: "" (the app default) or "builtin:<key>" (key [a-z0-9_]{1,32}). A builtin key
     *  the app doesn't have plays the default tone, so every accepted value is audible. URIs are refused (an agent
     *  must not point an alarm at a file that may be silent or unreadable). */
    fun soundOkExternal(s: String): Boolean =
        s.isEmpty() || (s.startsWith("builtin:") && s.length in 9..40 && s.substring(8).all { it in 'a'..'z' || it in '0'..'9' || it == '_' })

    /** 1.0 lane FXR (SEC10-S1, raised to MUST): the ONE allow-list of sound values this phone keeps or plays (alarm
     *  sound, settings.defaultSound, timer sounds; backup restore, the change log, the clocks store, the ring player).
     *  Accepted: "" (the app default tone), "builtin:<key>" ([soundOkExternal]'s shape), or a sound URI
     *  [soundUriOk] accepts. Anything else (http:, https:, rtsp:, ftp:, upper-case or whitespace-prefixed schemes,
     *  file: outside the app's own files dir) is refused: callers keep "" (the default tone, with their existing
     *  "sound invalid: default tone" warning) and AlarmPlayer plays the bundled fallback tone instead — a ring never
     *  opens a network stream, never goes silent. Case-sensitive prefixes on purpose (the platform's pickers write
     *  lower-case schemes). */
    fun soundOkLocal(s: String): Boolean = soundOkExternal(s) || soundUriOk(s)

    /** The sound URIs the ring player may open (all local to the phone; MediaPlayer never gets a network URL):
     *  - content://<authority>/… — the ringtone picker (content://media/…, content://settings/system/alarm_alert) and
     *    the document picker (SAF, persisted read grant); 0.1–1.0 stores and backups only ever hold these or "";
     *  - android.resource://com.lulabs.wakelu/… — this app's own packaged sounds only;
     *  - file:// — an absolute path in this app's own files dir (/data/data|user/N|user_de/N/com.lulabs.wakelu/files/),
     *    plus (FXR extension, documented in the lane register) the phone's read-only built-in tone dirs
     *    ([SYS_TONE_DIRS]) in case an OEM ringtone picker hands back a file path to a system tone; percent-escapes are
     *    decoded first, and a "." / ".." / empty segment, a backslash or a NUL is refused (no way out of the dir). */
    fun soundUriOk(s: String): Boolean {
        if (s.length > SOUND_MAX || s.any { it.code < 0x20 || it.code == 0x7F }) return false
        return when {
            s.startsWith("content://") -> s.length > 10 && s[10] != '/'
            s.startsWith("android.resource://") -> s.startsWith("android.resource://$APP_ID/") && s.length > 20 + APP_ID.length
            s.startsWith("file://") -> fileSoundOk(s.substring(7))
            else -> false
        }
    }

    const val APP_ID = "com.lulabs.wakelu"
    private val APP_FILES = Regex("^/data/(?:data|user/[0-9]{1,4}|user_de/[0-9]{1,4})/" + Regex.escape(APP_ID) + "/files/.+")
    /** Read-only OS partitions' built-in tone dirs (FXR extension, see [soundUriOk]). */
    val SYS_TONE_DIRS: List<String> = listOf("/system/media/audio/", "/product/media/audio/", "/system_ext/media/audio/",
        "/vendor/media/audio/", "/odm/media/audio/")

    private fun fileSoundOk(raw: String): Boolean {
        if (!raw.startsWith("/") || raw.contains('?') || raw.contains('#')) return false
        val p = percentDecode(raw) ?: return false
        if (p.contains('\\') || p.any { it.code < 0x20 || it.code == 0x7F }) return false
        val segs = p.substring(1).split('/')
        if (segs.any { it.isEmpty() || it == "." || it == ".." }) return false
        return APP_FILES.matches(p) || SYS_TONE_DIRS.any { p.startsWith(it) && p.length > it.length }
    }

    /** "%2e%2E" -> "..": null for a malformed escape (refused). Literal runs keep their own UTF-8 bytes. */
    private fun percentDecode(s: String): String? {
        if (!s.contains('%')) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        var run = 0
        while (i < s.length) {
            if (s[i] != '%') { i++; continue }
            if (i > run) { val b = s.substring(run, i).toByteArray(Charsets.UTF_8); out.write(b, 0, b.size) }
            if (i + 3 > s.length) return null
            val hi = Character.digit(s[i + 1], 16); val lo = Character.digit(s[i + 2], 16)
            if (hi < 0 || lo < 0) return null
            out.write(hi * 16 + lo); i += 3; run = i
        }
        if (s.length > run) { val b = s.substring(run).toByteArray(Charsets.UTF_8); out.write(b, 0, b.size) }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** (changed after R5a, S8) What Link's sync body shows for an alarm sound: "" / builtin:* as is, anything else
     *  (a content:// or file URI local to this phone) as the constant "custom" (read-only: an Edit setting "custom"
     *  is REJECTED bad:sound). */
    const val SOUND_CUSTOM = "custom"
    fun soundForSync(s: String): String = if (soundOkExternal(s)) s else SOUND_CUSTOM

    /** Live alarms one outside source (createdBy == by) may have at once (R5a S6): more -> REJECTED "limit:alarms". */
    const val MAX_ALARMS_PER_SOURCE = 50
}
