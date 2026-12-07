package com.lulabs.wakelu.ui.x02

import java.text.BreakIterator

/*
 * 0.2.0 fix lane F20 (QA-EMU-14b MUST-1: the Sunrise screen's clock drew only 「下午」). Before F20 the clock was ONE 72 sp
 * TextView with Fmt.timeFull and maxLines = 1: 「下午 12:07」 is wider than the column, so it wrapped at the space and only
 * line 1 (the marker) was drawn. Now the Sunrise clock is built like the ring screen's (RingActivity / ring_activity.xml,
 * so the two full-screen surfaces are one family):
 *   - the digits alone on the big line (Fmt.time), never wrapped and never cut: [fitSp] picks the largest size from
 *     [DIGITS_SP] down whose MEASURED width fits the room (the Activity passes the real Paint.measureText);
 *   - the AM/PM marker (Fmt.amPm) on its own [MARKER_SP] line ABOVE the digits when the locale puts it first
 *     (Fmt.amPmFirst: zh 「下午」 over 「12:07」) and BELOW them otherwise (EN "12:07" over "PM"); 24 h: digits only ([parts]).
 * Plus the rules the Sunrise text lines use (audit, same class of bug): [keep] / [keepIfFits] (a time or a countdown never
 * splits across lines: 「下午 12:12」 / "12:55 PM" / "in 4 min" stay whole), [joinCjk] (a Chinese word such as 「響鈴」 never splits),
 * and [clipLabel] (a long alarm label gives way, with "…", so the countdown after it is never cut by maxLines).
 * Pure Kotlin (App2Test group f20-clock reaches it through method handles).
 */
object BigClock {
    /** The digits' size (sp): the Sunrise clock's size before F20. [fitSp] only ever steps DOWN from it. */
    const val DIGITS_SP = 72f
    /** The smallest regular step: a 5-character time is ~2.6 em, so 32 sp is ~82 dp wide at font size 1.0. */
    const val DIGITS_MIN_SP = 32f
    const val STEP_SP = 2f
    /** The marker line (sp): RingActivity's ring_ampm / ring_ampm_top size, and still WCAG "large" text like every
     *  other text on the Sunrise screen (its ink is picked per frame on the gradient, SunriseCurve.inkFor). */
    const val MARKER_SP = 24f
    /** What [clipLabel] puts after a cut label. */
    const val ELLIPSIS = "\u2026"

    private const val NBSP = '\u00A0'
    private const val WJ = '\u2060'

    /** (marker line above, digits, marker line below): the marker goes above when [markerFirst] (zh), below otherwise;
     *  no marker ([marker] null or blank, 24 h) → digits only. */
    fun parts(digits: String, marker: String?, markerFirst: Boolean): Triple<String?, String, String?> {
        val m = marker?.trim()?.takeIf { it.isNotEmpty() }
        return Triple(if (markerFirst) m else null, digits, if (markerFirst) null else m)
    }

    /**
     * The largest size (sp) from [maxSp] down to [minSp] in [stepSp] steps at which [text] fits [room]; [measure] is the
     * drawn width of a text at a size in sp, in the same unit as [room] (the Activity: px through the real Paint, with the
     * phone's own sp → px conversion, so Android 14+'s non-linear font scaling is included). When even [minSp] is too
     * wide (a tiny window), it keeps stepping down by half an sp, to 1 sp at the least: smaller, but whole — never
     * wrapped, never cut. Nothing to fit yet ([room] <= 0: not laid out, or [text] empty) → [maxSp].
     */
    fun fitSp(text: String, room: Float, maxSp: Float, minSp: Float, stepSp: Float, measure: (String, Float) -> Float): Float {
        if (text.isEmpty() || room <= 0f) return maxSp
        val steps = if (stepSp > 0f && maxSp >= minSp) ((maxSp - minSp) / stepSp + 0.001f).toInt() else 0
        for (i in 0..steps) {
            val sp = maxSp - i * stepSp
            if (measure(text, sp) <= room) return sp
        }
        var sp = maxSp - steps * stepSp - 0.5f
        while (sp > 1f && measure(text, sp) > room) sp -= 0.5f
        return maxOf(sp, 1f)
    }

    /** True for the characters a line may break between (kana, CJK ideographs) — AlarmCard.boldTail's ranges. */
    fun isCjk(c: Char): Boolean = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u9FFF' || c in '\uF900'..'\uFAFF'

    /** [s] with a U+2060 word joiner between every two CJK characters, so a Chinese word (「響鈴」) never splits across
     *  lines; spaces stay break points. Idempotent. */
    fun joinCjk(s: String): String {
        val out = StringBuilder(s.length + 4)
        for ((i, c) in s.withIndex()) {
            if (i > 0 && isCjk(s[i - 1]) && isCjk(c)) out.append(WJ)
            out.append(c)
        }
        return out.toString()
    }

    /** [s] as one unbreakable unit: spaces → U+00A0, CJK characters joined ([joinCjk]) — AlarmCard.boldTail's rule
     *  (QA EMU vc3 N26, HyperOS vc4 V4-N4). For a time (「下午 12:12」, "12:55 PM") or a countdown ("in 4 min", 「4 分鐘後」).
     *  Idempotent. */
    fun keep(s: String): String = joinCjk(s.replace(' ', NBSP))

    /** [keep] of [s] when that one unbreakable piece [fits] on a line, else [s] as is: a countdown wider than the whole
     *  line (EN "in under a minute" at a large font size) still wraps at its spaces instead of breaking inside a word. */
    fun keepIfFits(s: String, fits: (String) -> Boolean): String {
        val k = keep(s)
        return if (fits(k)) k else s
    }

    /**
     * The alarm label to show before a countdown: [label] itself when [fits] accepts it, else its longest start (whole
     * characters — grapheme clusters, so an emoji is never split — trailing spaces dropped) + [ELLIPSIS] that [fits]
     * accepts, else "" (then the caller shows the countdown alone). [fits] gets the label form and says whether the
     * whole line built from it fits the view (the Activity: a StaticLayout of the real TextView within its maxLines).
     */
    /**
     * 1.0 lane FXB (NIT-1, QA-EMU-17 R2): [s] with the LAST " · " (the separator before the countdown in "label ·
     * countdown") turned into U+00A0 + "· ", so a line break can no longer fall between the label and the dot: at font
     * 2.0 line 2 started with 「· 4 分鐘後」. The dot now stays at the end of line 1 and the break falls after it. The
     * countdown (Fmt.until / x02_sr_now) never contains " · ", so the last one is the separator. No " · " = [s].
     * Idempotent. The Sunrise screen uses it for the shown line AND for its fit check, so both measure the same text.
     */
    fun glueLastDot(s: String): String {
        val i = s.lastIndexOf("\u00B7 ")                       // the last dot that is followed by a space
        if (i < 1 || s[i - 1] != ' ') return s                  // none, or already glued (NBSP before it)
        return s.substring(0, i - 1) + NBSP + s.substring(i)
    }

    fun clipLabel(label: String, fits: (String) -> Boolean): String {
        if (label.isEmpty() || fits(label)) return label
        val it = BreakIterator.getCharacterInstance()
        it.setText(label)
        val ends = ArrayList<Int>()
        var b = it.next()
        while (b != BreakIterator.DONE) { ends.add(b); b = it.next() }
        // ends.last() == label.length (the whole label, already refused): search the shorter starts
        var lo = 0
        var hi = ends.size - 2
        var best = ""
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val head = label.substring(0, ends[mid]).trimEnd()
            val c = if (head.isEmpty()) null else head + ELLIPSIS
            if (c != null && fits(c)) { best = c; lo = mid + 1 } else if (c == null) lo = mid + 1 else hi = mid - 1
        }
        return best
    }
}
