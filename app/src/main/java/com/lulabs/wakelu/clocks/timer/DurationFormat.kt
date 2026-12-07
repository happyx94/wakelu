package com.lulabs.wakelu.clocks.timer

/*
 * Wakelu 0.4 "Clocks" (lane E1): duration text + the two timer inputs (keypad, wheels). PURE KOTLIN. Text here is
 * digits and separators only (no words), so it is the same in EN and 繁中; labels belong to the UI's resources.
 */

/** A duration split into hours / minutes / seconds ([h] may exceed 99 for overtime or a long stopwatch). */
data class Hms(val h: Long, val m: Int, val s: Int)

object DurationFormat {
    /**
     * Whole seconds of [ms] split into h / m / s. [roundUp] = countdown rule: a partial second counts as a whole one,
     * so a timer shows 0:00 only when it is done (1 ms left -> 0:01). Otherwise floored. Negative = 0.
     */
    fun parts(ms: Long, roundUp: Boolean = true): Hms {
        val total = seconds(ms, roundUp)
        return Hms(total / 3600, ((total / 60) % 60).toInt(), (total % 60).toInt())
    }

    /** Countdown text: "1:05:09", "5:09", "0:09", "0:00" (rounded up per [parts] unless [roundUp] is false). */
    fun hms(ms: Long, roundUp: Boolean = true): String {
        val p = parts(ms, roundUp)
        val sb = StringBuilder()
        if (p.h > 0) sb.append(p.h).append(':').append(two(p.m)) else sb.append(p.m)
        return sb.append(':').append(two(p.s)).toString()
    }

    /** Time since a timer came due, floored: "-0:12", "-1:00:05" (hyphen-minus; the UI may swap in U+2212). */
    fun overtime(ms: Long): String = "-" + hms(ms, roundUp = false)

    /** Stopwatch text, centiseconds FLOORED (never shows a later time than real): "00:05.12", "59:59.99",
     *  "1:00:00.00", "123:04:05.06". Negative = 0. */
    fun stopwatch(ms: Long): String {
        val v = if (ms < 0) 0L else ms
        val cs = ((v / 10) % 100).toInt()
        val total = v / 1000
        val h = total / 3600
        val m = ((total / 60) % 60).toInt()
        val s = (total % 60).toInt()
        val sb = StringBuilder()
        if (h > 0) sb.append(h).append(':')
        return sb.append(two(m)).append(':').append(two(s)).append('.').append(two(cs)).toString()
    }

    private fun seconds(ms: Long, roundUp: Boolean): Long {
        if (ms <= 0) return 0L
        return ms / 1000 + if (roundUp && ms % 1000 != 0L) 1 else 0
    }

    private fun two(v: Int): String = if (v < 10) "0$v" else v.toString()
}

/**
 * The big timer keypad (Samsung / Google style): digits shift in from the right into hh mm ss, at most 6, no leading
 * zeros (a first 0 is ignored). The fields keep what was typed — "90" shows as 00:00:90 — and [toMs] counts it as
 * 90 s (= 1:30); [normalized] turns it into 00:01:30 when the timer starts. Above 99:59:59 (e.g. 99:99:99) [toMs] is
 * capped at [TimerEngine.MAX_MS] and [overMax] is true. Immutable: every edit returns a new entry.
 */
class KeypadEntry private constructor(
    /** The typed digits, 0..6 of them, no leading zero. */
    val digits: String,
) {
    val isEmpty: Boolean get() = digits.isEmpty()
    private val padded: String get() = digits.padStart(MAX_DIGITS, '0')
    val hours: Int get() = padded.substring(0, 2).toInt()
    val minutes: Int get() = padded.substring(2, 4).toInt()
    val seconds: Int get() = padded.substring(4, 6).toInt()

    /** Append digit [d] (0..9); ignored when full, when [d] is not a digit, or for a leading 0. */
    fun press(d: Int): KeypadEntry {
        if (d !in 0..9 || digits.length >= MAX_DIGITS || (d == 0 && digits.isEmpty())) return this
        return KeypadEntry(digits + ('0' + d))
    }

    /** Remove the last digit typed. */
    fun backspace(): KeypadEntry = if (digits.isEmpty()) this else KeypadEntry(digits.substring(0, digits.length - 1))

    fun clear(): KeypadEntry = EMPTY

    /** Typed seconds before the cap. */
    private fun rawSeconds(): Long = hours * 3600L + minutes * 60L + seconds

    /** The duration, capped at 99:59:59. */
    fun toMs(): Long = minOf(TimerEngine.MAX_MS, rawSeconds() * 1000L)

    val overMax: Boolean get() = rawSeconds() * 1000L > TimerEngine.MAX_MS

    /** The same duration written canonically (minutes / seconds < 60): 00:00:90 -> 00:01:30. */
    fun normalized(): KeypadEntry = fromMs(toMs())

    /** "hh:mm:ss" exactly as typed, e.g. "00:00:90". */
    fun text(): String = padded.substring(0, 2) + ":" + padded.substring(2, 4) + ":" + padded.substring(4, 6)

    override fun equals(other: Any?): Boolean = other is KeypadEntry && other.digits == digits
    override fun hashCode(): Int = digits.hashCode()
    override fun toString(): String = "KeypadEntry(${text()})"

    companion object {
        const val MAX_DIGITS = 6
        val EMPTY = KeypadEntry("")

        /** From any text: keeps the digits, drops leading zeros, keeps the first 6 (as if typed one by one). */
        fun of(text: String): KeypadEntry {
            var e = EMPTY
            for (c in text) if (c in '0'..'9') e = e.press(c - '0')
            return e
        }

        /** Canonical entry for a duration (whole seconds, floored; capped at 99:59:59), e.g. 90 s -> "130". */
        fun fromMs(ms: Long): KeypadEntry {
            val p = DurationFormat.parts(minOf(TimerEngine.MAX_MS, ms), roundUp = false)
            val s = p.h.toString().padStart(2, '0') + p.m.toString().padStart(2, '0') + p.s.toString().padStart(2, '0')
            return of(s)
        }
    }
}

/** The wheel input: hours 0..99, minutes 0..59, seconds 0..59 (values outside are clamped by [normalized] /
 *  [toMs]). 99:59:59 = [TimerEngine.MAX_MS] exactly. */
data class WheelEntry(val h: Int = 0, val m: Int = 0, val s: Int = 0) {
    fun normalized(): WheelEntry = WheelEntry(h.coerceIn(0, H_MAX), m.coerceIn(0, 59), s.coerceIn(0, 59))
    fun toMs(): Long { val n = normalized(); return (n.h * 3600L + n.m * 60L + n.s) * 1000L }
    val isZero: Boolean get() = toMs() == 0L

    companion object {
        const val H_MAX = 99
        /** Wheels for a duration (whole seconds, floored; capped at 99:59:59). */
        fun fromMs(ms: Long): WheelEntry {
            val p = DurationFormat.parts(minOf(TimerEngine.MAX_MS, ms), roundUp = false)
            return WheelEntry(p.h.toInt(), p.m, p.s)
        }
    }
}
