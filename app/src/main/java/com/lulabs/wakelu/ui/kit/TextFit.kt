package com.lulabs.wakelu.ui.kit

import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.widget.EditText
import android.widget.TextView

/**
 * 1.0 QE-5 S5b (RC7): text that must never be cut silently at the largest system font.
 * - [cap]: a row's line cap grows with the font scale and always ends in "…" (the 美國國定假日 sub lost 「響。」 at font
 *   2.0: a hard maxLines 3 with no ellipsize).
 * - [stripFit]: the alarm card's weekday strip widens its cells for big glyphs (13 sp CJK overran 19 dp cells from ≈1.46).
 * - [keepTogether] / [plain]: a date or time as one line-break unit, and the same text without the joiners for TalkBack.
 * - [fitHint]: a field's hint shrinks to fit instead of being cut mid-word (EditText hints never ellipsize).
 * Pure rules are plain functions (JVM-tested through App2Test fxx); only [cap] and [fitHint] touch a view.
 */
object TextFit {
    /** Line cap for text that held [n] lines at font 1.0: the same text needs about n × scale lines at a bigger font,
     *  plus one for break granularity. Never below [n]. */
    fun lines(n: Int, fontScale: Float): Int =
        if (fontScale <= 1f) n else Math.ceil((n * fontScale).toDouble()).toInt() + 1

    /** [tv]'s line cap scaled for the phone's font ([lines]), ending in "…" if a very long text still overruns. */
    fun cap(tv: TextView, n: Int) {
        tv.maxLines = lines(n, tv.resources.configuration.fontScale)
        tv.ellipsize = TextUtils.TruncateAt.END
    }

    /** Weekday-strip cell for the widest letter [glyph] (px): at least [base], else glyph + [gap]; if 7 cells don't fit
     *  [avail] (px, 0 = unbounded) the cells share it and the letters scale down to fit (never below half size).
     *  Returns [cell, textScale]. */
    fun stripFit(glyph: Float, base: Float, gap: Float, avail: Float): FloatArray {
        var cell = Math.max(base, glyph + gap)
        if (avail > 0f && cell * 7f > avail) cell = Math.max(avail / 7f, 1f)
        val scale = if (glyph <= 0f) 1f else Math.max(0.5f, Math.min(1f, (cell - gap) / glyph))
        return floatArrayOf(cell, scale)
    }

    /** [s] as one line-break unit: spaces become no-break spaces and a WORD JOINER (U+2060, zero width) sits between
     *  characters, since CJK text may otherwise break between any two characters. A unit wider than the whole line still
     *  breaks (the line breaker's last resort), so nothing is ever cut off. */
    fun keepTogether(s: String): String {
        val b = StringBuilder(s.length * 2)
        for ((i, ch) in s.withIndex()) {
            if (i > 0 && !Character.isLowSurrogate(ch)) b.append('\u2060')
            b.append(if (ch == ' ') '\u00A0' else ch)
        }
        return b.toString()
    }

    /** Hint text scale for a field: 1 when the hint fits [avail] px, else just small enough (2 % slack), never below 60 %. */
    fun hintScale(textW: Float, avail: Float): Float =
        if (avail <= 0f || textW <= avail) 1f else Math.max(0.6f, avail * 0.98f / textW)

    /** RC7 F-S5b-4: an EditText never ellipsizes its hint (TextView only ellipsizes without a key listener), so at a big
     *  font 「Type an alarm or timer…」 was cut to 「Type an alarm or time」. The hint shrinks to the field's width instead;
     *  re-fitted when the width changes. Typed text is untouched (it scrolls as before). */
    fun fitHint(et: EditText) {
        val full = et.hint?.toString() ?: return
        var lastAvail = -1
        et.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val f = v as EditText
            val avail = r - l - f.totalPaddingLeft - f.totalPaddingRight
            if (avail == lastAvail) return@addOnLayoutChangeListener
            lastAvail = avail
            val sc = hintScale(f.paint.measureText(full), avail.toFloat())
            val want: CharSequence = if (sc >= 1f) full
                else SpannableString(full).apply { setSpan(RelativeSizeSpan(sc), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            f.post { f.hint = want }
        }
    }

    /** [s] without [keepTogether]'s joiners and no-break spaces: what TalkBack and copy should get. */
    fun plain(s: CharSequence): String = s.toString().replace("\u2060", "").replace('\u00A0', ' ')
}
