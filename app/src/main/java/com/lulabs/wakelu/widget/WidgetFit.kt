package com.lulabs.wakelu.widget

import com.lulabs.wakelu.ui.kit.DisplayRules
import android.content.Context
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import com.lulabs.wakelu.R

/*
 * Lane W2 / W3 (R2-M1/M3/M4/S1/S2; W3: fitTime/markSp, pickSp, floored countdowns). Text measurement for widget budgets, in dp, in THIS process with the same system fonts
 * the launcher will use. Font scale is included the way TextView applies it (TypedValue.applyDimension, so the
 * Android 14+ non-linear scaling of large text is honoured). Line heights come from a one-line StaticLayout with
 * includeFontPadding=false and fallback line spacing (CJK lines are taller: Noto Sans CJK 1.448 em vs Roboto ~1.17 em).
 * Every function is failure-tolerant: a measurement problem returns a conservative estimate, never throws.
 */
internal object WidgetFit {
    /** A measuring face: font family + tabular numerals + Typeface style (1.1: BOLD for the pill digits, C1). Must match
     *  the TextView's style (W.T.* / W.T.Tk.* in styles_widget.xml) or the fit maths are wrong. */
    class Face(val family: String, val tnum: Boolean, val style: Int = Typeface.NORMAL)

    val REGULAR = Face("sans-serif", false)
    val MEDIUM = Face("sans-serif-medium", false)
    /** 1.1 (spec b.2): regular 400 tabular digits (display_clock / display_time / row_time). */
    val REGULAR_NUM = Face("sans-serif", true)
    /** 1.0 name kept for the callers: sans-serif-light is retired from widgets (spec b.2), so this IS [REGULAR_NUM]. */
    val LIGHT_NUM = REGULAR_NUM
    val MEDIUM_NUM = Face("sans-serif-medium", true)
    /** 1.1 amendment C1: sans-serif bold 700 tabular digits (pill_time, the 1x1 Next digits; W.T.Tk.PillTime / OneDigits). */
    val BOLD_NUM = Face("sans-serif", true, Typeface.BOLD)

    private const val SAMPLE = "Ag8"

    private fun density(ctx: Context): Float = ctx.resources.displayMetrics.density

    /** Effective size in px of [sp] scaled sp (font scale + non-linear scaling). */
    fun px(ctx: Context, sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, ctx.resources.displayMetrics)

    /** 0.2.0 fix lane F17 (QA-EMU-vc13 font 1.3): [sp] at THIS process's font scale, in dp — the size every width and
     *  height here is measured at (= px / density). */
    fun dp(ctx: Context, sp: Float): Float = px(ctx, sp) / density(ctx)

    /** F17: sets [id]'s text size to exactly the size it was measured at ([dp] of [sp], unit DIP), never SP. An SP size
     *  is resolved again by the LAUNCHER at its own, newer font scale whenever it re-applies the views — after a font
     *  size change it does that at once, while this app's process (cached / frozen) may get the change a minute or more
     *  later (QA vc13: 110 s) — so for that while a plan fitted at 1.15 was drawn at 1.3 and cut ("Skips 5:00 A…",
     *  "11:30 P"). In DIP the drawn text is the measured text at any font scale: until the app redraws (its next
     *  onConfigurationChanged / start / tick, which refit at the new scale) the widget keeps the old size, whole. Same
     *  size as SP at steady state (applyDimension = what TextView does with SP, non-linear curve included). Every text
     *  of a widget's RemoteViews goes through here (App2Test f17-w checks no COMPLEX_UNIT_SP text size is left). */
    fun size(ctx: Context, rv: android.widget.RemoteViews, id: Int, sp: Float) =
        rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp(ctx, sp))

    private fun paint(ctx: Context, sp: Float, face: Face): TextPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = px(ctx, sp)
        typeface = Typeface.create(face.family, face.style)
        if (face.tnum) fontFeatureSettings = "tnum"
        textLocale = ctx.resources.configuration.locales[0]
    }

    /** Width in dp of [text] on one line. */
    fun width(ctx: Context, text: CharSequence, sp: Float, face: Face = REGULAR): Float = try {
        val p = paint(ctx, sp, face)
        Layout.getDesiredWidth(text, p) / density(ctx)
    } catch (t: Throwable) { text.length * px(ctx, sp) * 0.62f / density(ctx) }

    /** Height in dp of one line of [text] (default: a Latin sample; pass the real text for CJK). */
    fun line(ctx: Context, sp: Float, face: Face = REGULAR, text: CharSequence = SAMPLE): Float = try {
        val p = paint(ctx, sp, face)
        val t = if (text.isEmpty()) SAMPLE else text
        val l = StaticLayout.Builder.obtain(t, 0, t.length, p, 100_000)
            .setIncludePad(false).setUseLineSpacingFromFallbacks(true).setMaxLines(1).build()
        l.height / density(ctx)
    } catch (t: Throwable) { px(ctx, sp) * 1.45f / density(ctx) }

    /** 1.0 FXW (FIND-3): one measured line of [text] at [sp]: (ascent part, descent part) of its box in px, the box as
     *  [line] measures it (no font padding, fallback line spacing: a CJK line uses the CJK font's taller metrics). */
    private fun box(ctx: Context, text: CharSequence, sp: Float, face: Face): Pair<Float, Float> {
        val p = paint(ctx, sp, face)
        val t = if (text.isEmpty()) SAMPLE else text
        val l = StaticLayout.Builder.obtain(t, 0, t.length, p, 100_000)
            .setIncludePad(false).setUseLineSpacingFromFallbacks(true).setMaxLines(1).build()
        val base = l.getLineBaseline(0).toFloat()
        return base to (l.height - base)
    }

    /** 1.0 FXW (FIND-3): height in dp of a baseline-aligned row of texts (the Next 2x1's [AM/PM] time [AM/PM]):
     *  the largest ascent part + the largest descent part, as a baselineAligned LinearLayout of wrap_content
     *  TextViews (includeFontPadding=false) measures it — vc16 zh 2.0: 「下午」 10 sp + 「6:18」 16 sp = 66 px = 33 dp.
     *  Empty texts are skipped. On a measuring failure: the tallest [line]. */
    fun rowH(ctx: Context, parts: List<Triple<CharSequence, Float, Face>>): Float = try {
        var asc = 0f; var desc = 0f
        for ((t, sp, f) in parts) {
            if (t.isEmpty()) continue
            val (a, d) = box(ctx, t, sp, f)
            asc = Math.max(asc, a); desc = Math.max(desc, d)
        }
        (asc + desc) / density(ctx)
    } catch (t: Throwable) { parts.filter { it.first.isNotEmpty() }.maxOfOrNull { line(ctx, it.second, it.third, it.first) } ?: 0f }

    /** 1.0 FXW (FIND-3): dp between the lowest ink of [text] at [sp] and the bottom of its line box (the empty part
     *  of the descent: ~0.2 em under Latin letters and digits, almost none under 「後」). 0 on a measuring failure (the
     *  most careful answer: the ink may reach the box bottom). Pass firstGlyph / lastGlyph for one glyph. */
    fun inkGap(ctx: Context, text: CharSequence, sp: Float, face: Face = REGULAR): Float = try {
        if (text.isEmpty()) 0f else {
            val (_, d) = box(ctx, text, sp, face)
            val r = android.graphics.Rect()
            val t = text.toString()
            paint(ctx, sp, face).getTextBounds(t, 0, t.length, r)   // ink box, px from the baseline (fallbacks too)
            Math.max(0f, (d - r.bottom) / density(ctx))
        }
    } catch (t: Throwable) { 0f }

    /** 1.0 FXW (FIND-3): [text]'s first / last glyph (one code point; a "\u2060" word joiner or a space is skipped). */
    fun firstGlyph(text: CharSequence): String = glyph(text.toString(), true)
    fun lastGlyph(text: CharSequence): String = glyph(text.toString(), false)
    private fun glyph(t: String, first: Boolean): String {
        val cps = t.codePoints().toArray().filter { !Character.isWhitespace(it) && it != 0x2060 && it != 0xA0 && it != 0x202F }
        val c = (if (first) cps.firstOrNull() else cps.lastOrNull()) ?: return ""
        return String(Character.toChars(c))
    }

    /** 1.0 FXW (FIND-3): dp between the top of a baseline-aligned row's box (as [rowH] measures it) and the highest
     *  ink of its FIRST non-empty part (the one at the card's left edge: 「下午」 before the digits, or the digits).
     *  0 on a measuring failure. */
    fun rowTopInk(ctx: Context, parts: List<Triple<CharSequence, Float, Face>>): Float = try {
        val ps = parts.filter { it.first.isNotEmpty() }
        if (ps.isEmpty()) 0f else {
            val asc = ps.maxOf { box(ctx, it.first, it.second, it.third).first }
            val (t, sp, f) = ps.first()
            val r = android.graphics.Rect()
            val s = t.toString()
            paint(ctx, sp, f).getTextBounds(s, 0, s.length, r)       // r.top < 0: ink above the baseline
            Math.max(0f, (asc + r.top) / density(ctx))
        }
    } catch (t: Throwable) { 0f }

    /** 1.0 FXW (FIND-3 / NIT-C): the card's corner radius in dp — w_bg's own corners are
     *  @android:dimen/system_app_widget_background_radius (the launcher's widget radius; ~29 dp = 58 px at density
     *  2.0, fitted to the card edge in zh200-skip-p4.png, Pixel emulator); 28 dp when it can't be read.
     *  Callers cap it at half the card's height. */
    fun cornerRadius(ctx: Context): Float = try {
        ctx.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / density(ctx)
    } catch (t: Throwable) { 28f }

    /** Largest size in [minSp, maxSp] (step 1 sp) at which [text] fits [wDp] x [hDp]; below [minSp] only when even
     *  [minSp] is too wide (a smaller time beats a clipped one). Never below 10 sp. */
    fun fitSp(ctx: Context, text: CharSequence, face: Face, maxSp: Float, minSp: Float, wDp: Float, hDp: Float): Float {
        var sp = maxSp
        while (sp > minSp && (width(ctx, text, sp, face) > wDp || line(ctx, sp, face, text) > hDp)) sp -= 1f
        while (sp > 10f && width(ctx, text, sp, face) > wDp) sp -= 1f
        return sp
    }

    /** W3 (QA N24): the AM/PM marker size that goes with digits of [digitsSp]: always [ratio] x the digits (the
     *  layout's own pair, e.g. 12/22 rows, 11/20 compact, 12/28 Next 2x1, 14/40 Next 2x2), floor [markMin], in 0.5 sp
     *  steps. So when a time is shrunk to fit, its marker shrinks with it, at every size and font scale. */
    fun markSp(digitsSp: Float, ratio: Float, markMin: Float = 10f): Float =
        Math.max(markMin, Math.round(digitsSp * ratio * 2f) / 2f)

    /** W3 (QA N24): largest digits size in [minSp, maxSp] (1 sp steps; below [minSp], never below 10, only when even
     *  [minSp] is too wide) at which digits + [gapDp] + the marker at [markSp] fit [wDp] and the digits fit [hDp]. */
    fun fitTime(ctx: Context, digits: CharSequence, marker: CharSequence?, maxSp: Float, minSp: Float, ratio: Float,
                gapDp: Float, wDp: Float, hDp: Float, face: Face = REGULAR_NUM): Float {
        fun w(sp: Float): Float = width(ctx, digits, sp, face) +
            (if (marker == null) 0f else gapDp + width(ctx, marker, markSp(sp, ratio)))
        var sp = maxSp
        while (sp > minSp && (w(sp) > wDp || line(ctx, sp, face, digits) > hDp)) sp -= 1f
        while (sp > 10f && w(sp) > wDp) sp -= 1f
        return sp
    }

    /** A picked text and the size it is drawn at; [fits] = false when even [Fit.sp] = the floor ellipsizes. */
    class Fit(val text: CharSequence, val sp: Float, val fits: Boolean)

    /** W3 (QA N25/N27): first of [candidates] that fits [wDp] at [sp]; when none does, the LAST (shortest) one at the
     *  largest size down to [minSp] (0.5 sp steps) that fits, so a countdown gets smaller before anything is cut and
     *  never loses its "in". */
    fun pickSp(ctx: Context, candidates: List<CharSequence>, sp: Float, minSp: Float, face: Face, wDp: Float): Fit {
        for (c in candidates) if (width(ctx, c, sp, face) <= wDp) return Fit(c, sp, true)
        val last = candidates.last()
        var s = sp - 0.5f
        while (s >= minSp - 0.001f) {
            if (width(ctx, last, s, face) <= wDp) return Fit(last, s, true)
            s -= 0.5f
        }
        return Fit(last, minSp, false)
    }

    /** First candidate that fits [wDp] on one line, else the last one (it ellipsizes). */
    fun pick(ctx: Context, candidates: List<CharSequence>, sp: Float, face: Face, wDp: Float): CharSequence {
        for (c in candidates) if (width(ctx, c, sp, face) <= wDp) return c
        return candidates.last()
    }

    // ---- countdowns (widget-only strings, no-break joins: R2-S2) ----

    enum class Len { LONG, SHORT, XSHORT }

    /** "in 2 h 40 min" (LONG) / "in 2 h 40 m" (SHORT) / "in 2h 40m" (XSHORT, W3 QA N27: English never drops "in");
     *  zh 「2 小時 40 分鐘後」 / 「2 小時 40 分後」 / 「2小時40分後」. W3: floored like the app (DisplayRules.countdown);
     *  under a minute = "in under a minute" / "in <1 m" / "in <1m", never "in 0 min". */
    fun until(ctx: Context, deltaMs: Long, len: Len): String {
        val ids = when (len) {
            Len.LONG -> intArrayOf(R.string.w_until_now, R.string.w_until_m, R.string.w_until_h, R.string.w_until_hm, R.string.w_until_d, R.string.w_until_dh)
            Len.SHORT -> intArrayOf(R.string.w_until_now_s, R.string.w_until_m_s, R.string.w_until_h_s, R.string.w_until_hm_s, R.string.w_until_d_s, R.string.w_until_dh_s)
            Len.XSHORT -> intArrayOf(R.string.w_until_now_x, R.string.w_until_m_x, R.string.w_until_h_x, R.string.w_until_hm_x, R.string.w_until_d_x, R.string.w_until_dh_x)
        }
        // W3: the app's ONE countdown rule (lane A2, ui/kit/DisplayRules.countdown): FLOORED, so the widget and the
        // app never disagree and 23 h 59 min is never "in 1 d" (QA V4-N1).
        val c = DisplayRules.countdown(deltaMs)
        if (c.underMinute) return ctx.getString(ids[0])
        if (c.days > 0) {
            return if (c.hours == 0L) ctx.getString(ids[4], c.days.toInt()) else ctx.getString(ids[5], c.days.toInt(), c.hours.toInt())
        }
        return when {
            c.hours == 0L -> ctx.getString(ids[1], c.minutes.toInt())
            c.minutes == 0L -> ctx.getString(ids[2], c.hours.toInt())
            else -> ctx.getString(ids[3], c.hours.toInt(), c.minutes.toInt())
        }
    }

    /** 0.2.0 fix lane F18 (QA-EMU-vc14 14a2-N1): the coarsest countdown, from the XSHORT strings already listed — the
     *  largest unit only: "in 13h" / 「13小時後」 for 13 h 19 min, "in 1d" / 「1天後」 for 1 d 19 h, "in 8m" / 「8分後」.
     *  FLOORED like [until] (never more than the time left). WidgetCues.whenLine tries it only where even the XSHORT
     *  form at the floor size can't be whole (Next 2x2 at font 2.0 drew "in 13h 1…"). */
    fun untilCoarse(ctx: Context, deltaMs: Long): String {
        val c = DisplayRules.countdown(deltaMs)
        return when {
            c.underMinute -> ctx.getString(R.string.w_until_now_x)
            c.days > 0 -> ctx.getString(R.string.w_until_d_x, c.days.toInt())
            c.hours > 0 -> ctx.getString(R.string.w_until_h_x, c.hours.toInt())
            else -> ctx.getString(R.string.w_until_m_x, c.minutes.toInt())
        }
    }
}
