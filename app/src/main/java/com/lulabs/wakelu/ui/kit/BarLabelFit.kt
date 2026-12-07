package com.lulabs.wakelu.ui.kit

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 1.0 lane FXB (QE2b NIT-2, Link emulator QA 0.3): at system font 2.0 the bottom bar's 12 sp labels broke in the middle
 * of a word — "Pau / se u…", "Delet / e" (emulator 360 dp wide, 5 slots: (360 − 2·8) / 5 − 2·2 = 64.8 dp of text room per
 * label; "Delete" at 12 sp × 2.0 = 24 dp ≈ 2.86 em ≈ 69 dp > 64.8). Android's line breaker splits a word only when the
 * word alone is wider than the line, so [attachBar] picks ONE text size for the whole bar (labels stay uniform): the
 * largest size ≤ the normal size at which, for every label, (a) its widest unbreakable piece fits the room and (b) it
 * still fits its maxLines — never below [MIN_FRACTION] of the normal size (font 2.0: ≥ 14.4 dp, still larger than the
 * labels at font 1.0). Lines then break between words only. CJK text may break between any two characters, so each
 * CJK character is its own piece. At font 1.0 every label already fits → nothing changes.
 * The math ([pieces], [sizePx], [fitSize]) is pure Kotlin (JVM-tested in test/c2); [attachBar] measures with the
 * label's real paint.
 */
object BarLabelFit {
    /** The smallest size a label may shrink to, as a fraction of its normal size. */
    const val MIN_FRACTION = 0.6f

    /** Kana + CJK ideographs: a line may break between any two of them (BigClock.isCjk's ranges). */
    private fun isCjk(c: Char): Boolean = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u9FFF' || c in '\uF900'..'\uFAFF'

    /** The pieces a line may not break inside: words split at spaces (a U+00A0 no-break space stays inside its piece)
     *  and every CJK character on its own. Empty pieces dropped. */
    fun pieces(label: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) } }
        for (c in label) {
            when {
                c == ' ' || c == '\n' || c == '\t' -> flush()
                isCjk(c) -> { flush(); out.add(c.toString()) }
                else -> cur.append(c)
            }
        }
        flush()
        return out
    }

    /** Text size (px) at which a piece measuring [widestPx] at [basePx] fits [roomPx]: [basePx] when it fits (or nothing
     *  is known yet), else scaled down to fit, never below [MIN_FRACTION] × [basePx]. */
    fun sizePx(basePx: Float, widestPx: Float, roomPx: Float): Float {
        if (basePx <= 0f || widestPx <= 0f || roomPx <= 0f || widestPx <= roomPx) return basePx
        // 0.5 % slack so a piece measured at exactly the room isn't broken by rounding
        return maxOf(basePx * MIN_FRACTION, basePx * (roomPx / widestPx) * 0.995f)
    }

    /** [sizePx], then [stepPx] smaller at a time while the label needs more than its maxLines ([fits] false), down to
     *  [MIN_FRACTION] × [basePx] (at the floor the label may still end in "…", as before). */
    fun fitSize(basePx: Float, widestPx: Float, roomPx: Float, stepPx: Float, fits: (Float) -> Boolean): Float {
        var s = sizePx(basePx, widestPx, roomPx)
        val min = basePx * MIN_FRACTION
        while (stepPx > 0f && s - stepPx >= min - 0.001f && !fits(s)) s -= stepPx
        return s
    }

    /** bar -> its listener, held WEAKLY on both sides (1.0 FXR, CODE S1): a strong value would keep the key alive (the
     *  listener holds the labels, children of the bar), so a closed screen's bar could never leave the map. The bar's
     *  own listener list keeps the listener alive exactly as long as the bar. */
    private val installed = WeakHashMap<View, WeakReference<View.OnLayoutChangeListener>>()

    /** Keep [labels] (the bar's slot labels, normally [sp] sp) word-whole and uniform; re-fits on every layout of [bar]
     *  with new widths or texts. A second call for the same bar (new actions) replaces the first. */
    fun attachBar(bar: ViewGroup, labels: List<TextView>, sp: Float) {
        for (tv in labels) { tv.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE; tv.breakStrategy = Layout.BREAK_STRATEGY_SIMPLE }
        installed.remove(bar)?.get()?.let { bar.removeOnLayoutChangeListener(it) }
        val l = object : View.OnLayoutChangeListener {
            var lastKey: String? = null
            override fun onLayoutChange(v: View, left: Int, top: Int, right: Int, bottom: Int, oL: Int, oT: Int, oR: Int, oB: Int) {
                if (labels.isEmpty()) return
                val rooms = labels.map { it.width - it.compoundPaddingLeft - it.compoundPaddingRight }
                if (rooms.any { it <= 0 }) return
                val key = rooms.joinToString(",") + "|" + labels.joinToString("\u0001") { it.text?.toString() ?: "" }
                if (key == lastKey) return
                lastKey = key
                val dm = v.resources.displayMetrics
                val base = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
                val step = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 0.5f, dm)
                val want = labels.indices.minOf { i ->
                    val tv = labels[i]; val text = tv.text?.toString() ?: ""; val room = rooms[i]
                    val probe = TextPaint(tv.paint).apply { textSize = base }
                    val widest = pieces(text).maxOfOrNull { probe.measureText(it) } ?: 0f
                    fitSize(base, widest, room.toFloat(), step) { px ->
                        val p = TextPaint(tv.paint).apply { textSize = px }
                        StaticLayout.Builder.obtain(text, 0, text.length, p, room).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).setIncludePad(tv.includeFontPadding)
                            .build().lineCount <= tv.maxLines
                    }
                }
                if (labels.any { Math.abs(it.textSize - want) > 0.5f }) v.post { for (tv in labels) tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, want) }
            }
        }
        installed[bar] = WeakReference(l)
        bar.addOnLayoutChangeListener(l)
    }
}
