package com.lulabs.wakelu.widget

/*
 * Wakelu 1.1 lane P: the Next alarm (compact) pill, the user's Nov 11 ask ("a 2 x 1 widget showing the very next alarm
 * time there just like Samsung's"). The PURE rules: no android.* and no measuring here. WidgetPill passes WidgetFit's
 * real-font measures; tools/v10_pill_test.sh passes lane W2's em-table fit model. So both check the same code.
 * Public on purpose (the JVM suites are other modules).
 *
 * Spec: WIDGET_DESIGN_1.1.md §e.1 (lane D, v2 numbers) + the coordinator amendments C1 (bold digits, label
 * line from 14 sp) and C4 (horizontal|vertical resize, the 80 dp cap centred). All sizes in dp, text in sp.
 *
 * Geometry for a cell of w x h (WidgetHost builds each entry WidgetRules.SLACK under the reported size):
 *  - pill height P = min(h, 80, round(0.48 w)), centred vertically; pill width = w (it touches both side edges);
 *  - corner radius P / 2 (the shape's 999 dp corners clamp to it; WidgetPill also sets the outline radius);
 *  - disc D = clamp(round(0.68 P), 32, 52), concentric with the left end cap (inset (P - D) / 2 on top, bottom, left);
 *    glyph max(18, round(0.5 D));
 *  - gap disc -> text max(8, round(0.12 P)); end padding max(12, round(0.10 P) + 8);
 *  - with no disc the text column starts at P / 2 - 4;
 *  - P < 48 (a short vertical resize): the compact ONE-line form (disc 0.68 P with no 32 floor, drawn only from 26 dp so
 *    the 18 dp glyph keeps a ring; time 0.5 P clamped 18..24; a required weekday moves onto the time line).
 * Content: line 1 = the label line (label / cue / required weekday), line 2 = the time ([zh marker] digits [en marker]),
 * at 3x1 / 4x1 a countdown at the end. Everything is whole or absent (never "…"). Fit order (§e.1):
 *  1. countdown: the first form that fits beside the time at full size, else none (and it yields to the label line);
 *  2. digits from pill_time (0.36 P, 18..30) down to 22 with the full disc;
 *  3. disc 32, digits from pill_time down to 18;
 *  4. no disc, digits from pill_time down to 10;
 *  5. the marker drops (TalkBack still reads it);
 *  6. label line: the first candidate at 14 sp, else the last one shrunk down to 12 sp, else absent;
 *  7. height: label + time over P - 8 -> digits shrink toward 18; then the label drops, unless it holds a required
 *     weekday (ring > 24 h away), in which case the digits keep shrinking (to 10).
 */
object WidgetPillRules {
    /** A ring more than this far ahead needs its day word (spec §e.1 weekday rule: "more than 24 h away"). */
    const val DAY_AFTER_MS = 24L * 3_600_000L

    /** Does a ring [deltaMs] ahead need its day word on the pill? (WidgetPill writes it with WidgetText.dayShortOf:
     *  the weekday within a week, "Thu" / 「週四」, else the short date "Nov 20" / 「11月20日」.) */
    fun needsDay(deltaMs: Long): Boolean = deltaMs > DAY_AFTER_MS

    const val H_CAP = 80
    const val H_MIN = 48
    const val W_RATIO = 0.48f
    const val DISC_RATIO = 0.68f
    const val DISC_MIN = 32
    const val DISC_MAX = 52
    /** compact form: the disc is drawn only when the 18 dp glyph keeps at least a 4 dp ring */
    const val DISC_COMPACT_MIN = 26
    const val ICON_RATIO = 0.5f
    const val ICON_MIN = 18
    const val GAP_RATIO = 0.12f
    const val GAP_MIN = 8
    const val END_RATIO = 0.10f
    const val END_ADD = 8
    const val END_MIN = 12
    /** no disc: the text column starts at P / 2 - this */
    const val BARE_BACK = 4
    /** the text block fits P - this (4 dp top and bottom) */
    const val V_INSET = 8
    /** every line box stays this far inside the pill's outline (the end caps included: lane P, as 1.0 FXW bottomSafe) */
    const val SHAPE_MARGIN = 1f
    /** the text block's inset when only a required day word's line would otherwise be lost (the outline still rules) */
    const val RELAXED_INSET = 2

    const val TIME_RATIO = 0.36f
    const val TIME_MIN = 18f
    const val TIME_MAX = 30f
    const val TIME_C_RATIO = 0.5f
    const val TIME_C_MAX = 24f
    const val FULL_FLOOR = 22f
    const val DISC32_FLOOR = 18f
    const val ABS_MIN = 10f
    const val MARK_RATIO = 0.46f
    const val MARK_MIN = 11f
    const val MARK_GAP = 3f
    /** C1: the label line starts at 14 sp (medium), floor 12 */
    const val LABEL_SP = 14f
    const val LABEL_MIN = 12f
    const val LINE_GAP = 1f
    const val COUNT_SP = 13f
    const val COUNT_GAP = 10f
    /** compact form: weekday before the time, at the marker's size */
    const val DAY_GAP = 4f
    /** empty state: head (label style) and sub (body style) */
    const val HEAD_SP = 14f
    const val SUB_SP = 13f
    const val SUB_MIN = 12f

    private fun r(x: Float): Int = Math.round(x)
    private fun clamp(x: Int, lo: Int, hi: Int): Int = Math.max(lo, Math.min(hi, x))

    /** The pill's height for a cell of [w] x [h] dp. */
    fun pillH(w: Int, h: Int): Int = Math.max(1, Math.min(Math.min(h, H_CAP), r(w * W_RATIO)))

    class Geo(val w: Int, val h: Int, val p: Int, val disc: Int, val gap: Int, val end: Int) {
        val compact: Boolean get() = p < H_MIN
        /** corner radius: a true pill */
        val radius: Float get() = p / 2f
        /** the pill's top inside the cell (centred) */
        val top: Float get() = (h - p) / 2f
        /** inset of a disc of [d] dp (concentric with the left cap) */
        fun inset(d: Int): Float = (p - d) / 2f
        /** where the text column starts for a disc of [d] dp (0 = no disc) */
        fun start(d: Int): Float = if (d > 0) inset(d) + d + gap else p / 2f - BARE_BACK
        /** the text column's width for a disc of [d] dp (0 = no disc) */
        fun col(d: Int): Float = w - start(d) - end
        override fun toString(): String = "${w}x$h P=$p r=$radius disc=$disc inset=${inset(disc)} gap=$gap end=$end col=${col(disc)} bare=${col(0)}"
    }

    fun geo(w: Int, h: Int): Geo {
        val p = pillH(w, h)
        val d = if (p < H_MIN) r(p * DISC_RATIO) else clamp(r(p * DISC_RATIO), DISC_MIN, DISC_MAX)
        val gap = Math.max(GAP_MIN, r(p * GAP_RATIO))
        val end = Math.max(END_MIN, r(p * END_RATIO) + END_ADD)
        return Geo(w, h, p, d, gap, end)
    }

    /** The glyph's size in a disc of [disc] dp. */
    fun iconDp(disc: Int): Int = Math.max(ICON_MIN, r(disc * ICON_RATIO))

    /** pill_time for a pill [p] dp tall: 0.36 P, 18..30 sp; the compact form 0.5 P, 18..24. */
    fun timeMax(p: Int): Float =
        if (p < H_MIN) Math.max(TIME_MIN, Math.min(TIME_C_MAX, r(p * TIME_C_RATIO).toFloat()))
        else Math.max(TIME_MIN, Math.min(TIME_MAX, r(p * TIME_RATIO).toFloat()))

    /** pill_mark: 0.46 x the drawn digits, floor 11, 0.5 sp steps (WidgetFit.markSp's rounding); never above the digits
     *  (lane P: at 10 sp digits an 11 sp "AM" would outgrow them). */
    fun markSp(timeSp: Float): Float = Math.min(timeSp, Math.max(MARK_MIN, Math.round(timeSp * MARK_RATIO * 2f) / 2f))

    /**
     * One pill's text: [digits] / [marker] (AM/PM, before the digits when [markerBefore]: zh) as WidgetText.hm gives
     * them; [day] = the required day word (ring > 24 h away: "Thu" / 「週四」 / "Nov 20"), else null; [label] = the
     * alarm's label or the stand-in "Alarm" / 「鬧鐘」 (never empty); [cues] = the cue forms, full first (WidgetCues.
     * nextCues; a held ring's "Off"); [named] = cue forms that already name the ring's day (a pause "Resumes Thu": no
     * day before them); [relDay] = "Today" / "Tomorrow" for a ring within 24 h (the last label-line candidate);
     * [fallback] = false: only the cue forms (a held ring is never shown without its "Off"); [countdown] = countdown
     * forms, long first (empty = none); [sep] = " · " / 「·」 (w_sep).
     */
    class Input(val digits: String, val marker: String?, val markerBefore: Boolean, val day: String?, val label: String,
                val cues: List<String> = emptyList(), val named: Set<String> = emptySet(), val relDay: String? = null,
                val fallback: Boolean = true, val countdown: List<String> = emptyList(), val sep: String = " · ")

    /** Measures in dp at the CURRENT font scale: [text] = a medium line (label line, marker, day), [body] = regular
     *  (countdown, empty-state sub line), [digits] = the bold tabular digits (C1), [lineH] = one medium line of that
     *  text, [timeH] = the time row (digits sp, marker sp; marker sp 0 = no marker). */
    class Measure(val text: (String, Float) -> Float, val body: (String, Float) -> Float, val digits: (String, Float) -> Float,
                  val lineH: (String, Float) -> Float, val timeH: (Float, Float) -> Float)

    class Plan(val geo: Geo, val disc: Int, val timeSp: Float, val mark: Boolean, val dayInTime: Boolean, val line: String?,
               val lineSp: Float, val count: String?) {
        val markSp: Float get() = markSp(timeSp)
        val compact: Boolean get() = geo.compact
        val room: Float get() = geo.col(disc)
        val icon: Int get() = if (disc > 0) iconDp(disc) else 0
        override fun toString(): String = "P=${geo.p} disc=$disc time=$timeSp mark=${if (mark) markSp.toString() else "-"}" +
            (if (dayInTime) " dayIn" else "") + " line=${line?.let { "\"$it\"@$lineSp" } ?: "-"} count=${count ?: "-"} room=$room"
    }

    private fun join(sep: String, vararg p: String?): String = p.filter { !it.isNullOrEmpty() }.joinToString(sep)

    /** The label-line candidates, best first (§e.1 step 6): with a required weekday W "W · cue · label", "W · cue",
     *  "W · label", "W"; without "cue · label", "cue", "label", the relative day. A cue that names the day itself gets no
     *  W before it; [Input.fallback] = false stops after the cue forms. */
    fun forms(i: Input): List<String> {
        val w = i.day
        fun dayFor(c: String): String? = if (c in i.named) null else w
        val out = ArrayList<String>()
        for (c in i.cues) out.add(join(i.sep, dayFor(c), c, i.label))
        for (c in i.cues) out.add(join(i.sep, dayFor(c), c))
        if (i.fallback || i.cues.isEmpty()) {
            out.add(join(i.sep, w, i.label))
            if (w != null) out.add(w) else i.relDay?.let { if (it.isNotEmpty()) out.add(it) }
        }
        val seen = HashSet<String>()
        return out.filter { it.isNotEmpty() && seen.add(it) }
    }

    /** The time row in display order (the views WidgetPill fills): en "9:45" "AM", zh 「上午」「9:45」, 24 h digits
     *  only; the compact form puts the day first ([dayIn]); [mark] = false: the marker dropped. */
    fun rowParts(i: Input, mark: Boolean = true, dayIn: Boolean = false): List<String> {
        val out = ArrayList<String>()
        if (dayIn && i.day != null) out.add(i.day)
        if (mark && i.marker != null && i.markerBefore) out.add(i.marker)
        out.add(i.digits)
        if (mark && i.marker != null && !i.markerBefore) out.add(i.marker)
        return out
    }

    /** dp width of the time row at [sp]. */
    fun timeW(i: Input, m: Measure, sp: Float, mark: Boolean = true, dayIn: Boolean = false): Float {
        val ms = markSp(sp)
        var w = m.digits(i.digits, sp)
        if (mark && i.marker != null) w += MARK_GAP + m.text(i.marker, ms)
        if (dayIn && i.day != null) w += DAY_GAP + m.text(i.day, ms)
        return w
    }

    /** dp height of the time row at [sp] (digits and marker baseline-aligned: the taller line). */
    fun timeH(i: Input, m: Measure, sp: Float, mark: Boolean): Float =
        m.timeH(sp, if (mark && i.marker != null) markSp(sp) else 0f)

    /** §e.1 step 6: the first candidate at [top] (LABEL_SP) that fits [room], else the last one shrunk (0.5 sp steps)
     *  down to LABEL_MIN, else null. Returns (index, text, sp); index = forms.size for the shrunk last one. */
    private fun pick(forms: List<String>, m: Measure, room: Float, top: Float = LABEL_SP): Triple<Int, String, Float>? {
        if (forms.isEmpty() || top < LABEL_MIN - 0.001f) return null
        for ((k, f) in forms.withIndex()) if (m.text(f, top) <= room) return Triple(k, f, top)
        val last = forms.last()
        var s = top - 0.5f
        while (s >= LABEL_MIN - 0.001f) {
            if (m.text(last, s) <= room) return Triple(forms.size, last, s)
            s -= 0.5f
        }
        return null
    }

    /** Is the box [x0, x1] x [y0, y1] (dp, the pill's own coordinates: y 0 = the pill's top) inside the pill's
     *  outline, SHAPE_MARGIN in? The pill is convex, so its four corners decide (end caps = circles of radius P / 2). */
    fun inside(g: Geo, x0: Float, x1: Float, y0: Float, y1: Float): Boolean {
        val r = g.p / 2f
        val rr = (r - SHAPE_MARGIN) * (r - SHAPE_MARGIN)
        val right = g.w - r
        for (x in floatArrayOf(x0, x1)) for (y in floatArrayOf(y0, y1)) {
            val cx = if (x < r) r else if (x > right) right else x
            val dx = x - cx
            val dy = y - r
            if (dx * dx + dy * dy > rr) return false
        }
        return true
    }

    /** Lines of (width, height) dp, stacked LINE_GAP apart, centred in the pill, all starting at [start]: within
     *  P - [inset] (V_INSET; a required day word may use the pill down to its outline margin, RELAXED_INSET) and every
     *  line box inside the outline. */
    fun fitsV(g: Geo, start: Float, lines: List<Pair<Float, Float>>, inset: Int = V_INSET): Boolean {
        if (lines.isEmpty()) return true
        var total = 0f
        for ((k, l) in lines.withIndex()) total += if (k == 0) l.second else LINE_GAP + l.second
        if (total > g.p - inset) return false
        var y = (g.p - total) / 2f
        for (l in lines) {
            if (!inside(g, start, start + l.first, y, y + l.second)) return false
            y += l.second + LINE_GAP
        }
        return true
    }

    /** The pill's plan at a cell of [w] x [h] dp (the fit order in the file comment). */
    fun plan(w: Int, h: Int, i: Input, m: Measure): Plan {
        val g = geo(w, h)
        if (g.compact) return compactPlan(g, i, m)
        val t0 = timeMax(g.p)
        // 1. the countdown: the first form that fits beside the time at full size with the full disc
        var count: String? = null
        for (c in i.countdown) {
            if (timeW(i, m, t0) + COUNT_GAP + m.body(c, COUNT_SP) <= g.col(g.disc)) { count = c; break }
        }
        fun countW(): Float = count?.let { COUNT_GAP + m.body(it, COUNT_SP) } ?: 0f
        // 2-5. the time: full disc to 22, disc 32 to 18, no disc to 10, then without the marker
        fun fitIn(d: Int, floor: Float, mark: Boolean): Float? {
            var sp = t0
            while (sp >= floor - 0.001f) {
                if (timeW(i, m, sp, mark) <= g.col(d) - countW()) return sp
                sp -= 1f
            }
            return null
        }
        var disc = g.disc
        var mark = true
        fun fitTime(): Float {
            disc = g.disc; mark = true
            fitIn(g.disc, Math.min(t0, FULL_FLOOR), true)?.let { return it }
            disc = DISC_MIN
            fitIn(DISC_MIN, Math.min(t0, DISC32_FLOOR), true)?.let { return it }
            disc = 0
            fitIn(0, ABS_MIN, true)?.let { return it }
            mark = false
            return fitIn(0, ABS_MIN, false) ?: ABS_MIN
        }
        var sp = fitTime()
        // 6. the label line; the countdown yields when it would cost the label line a better candidate. Lane P's
        // hierarchy guard: the label line is never larger than the digits (a label under 12 sp is absent), except a
        // required day word, which keeps 12 sp.
        val forms = forms(i)
        fun top(): Float = Math.min(LABEL_SP, if (i.day != null) Math.max(sp, LABEL_MIN) else sp)
        var line = pick(forms, m, g.col(disc) - countW(), top())
        val withCount = line
        if (count != null) {
            val without = pick(forms, m, g.col(disc), top())
            if (without != null && (withCount == null || without.first < withCount.first)) { count = null; line = without }
        }
        // a required day word is never lost while the digits show: give the label line the bare column
        if (line == null && i.day != null && disc != 0) {
            count = null
            disc = 0; mark = true
            sp = fitIn(0, ABS_MIN, true) ?: run { mark = false; fitIn(0, ABS_MIN, false) ?: ABS_MIN }
            line = pick(forms, m, g.col(0), top())
        }
        val sp0 = sp
        val mark0 = mark
        // 7. height and outline: label + 1 + time within P - 8, every line inside the end caps
        var lineSp = line?.third ?: 0f
        var dayIn = false
        var relaxed = false
        fun ok(s: Float): Boolean {
            val rows = ArrayList<Pair<Float, Float>>()
            line?.let { rows.add(m.text(it.second, lineSp) to m.lineH(it.second, lineSp)) }
            rows.add(timeW(i, m, s, mark, dayIn) + countW() to timeH(i, m, s, mark))
            return rows.all { it.first <= g.col(disc) } && fitsV(g, g.start(disc), rows, if (relaxed) RELAXED_INSET else V_INSET)
        }
        fun down(floor: Float): Boolean {
            while (!ok(sp) && sp > floor + 0.001f) sp -= 1f
            return ok(sp)
        }
        if (!ok(sp) && count != null) count = null
        if (!down(Math.min(sp, DISC32_FLOOR))) {
            var keep = false
            if (line != null && i.day != null) {
                // the label line holds the required day: it shrinks to 12, the digits to 10, then the marker drops
                relaxed = true
                while (!ok(sp) && lineSp > LABEL_MIN + 0.001f) lineSp -= 0.5f
                if (!down(ABS_MIN) && mark) { mark = false; down(ABS_MIN) }
                keep = ok(sp)
            }
            if (!keep) {
                // the label line drops; the time alone starts again from its width fit. A required day word moves onto
                // the time line ("Thu 10:45 AM", as the compact form), and is lost only when even that cannot fit.
                line = null; lineSp = 0f
                if (i.day != null) {
                    dayIn = true; sp = sp0; mark = mark0
                    if (!down(ABS_MIN) && mark) { mark = false; sp = sp0; down(ABS_MIN) }
                    if (!ok(sp)) dayIn = false
                }
                relaxed = dayIn
                if (!dayIn) {
                    sp = sp0; mark = mark0
                    if (!down(ABS_MIN) && mark) { mark = false; sp = sp0; down(ABS_MIN) }
                }
            }
        }
        return Plan(g, disc, sp, mark, dayIn, line?.second, lineSp, count)
    }

    /** P < 48: one line, [disc] [day] time, no label line, no countdown; the same order (disc to 18, no disc to 10,
     *  marker drops; the required day stays until nothing else is left). */
    private fun compactPlan(g: Geo, i: Input, m: Measure): Plan {
        val t0 = timeMax(g.p)
        val dc = if (g.disc >= DISC_COMPACT_MIN) g.disc else 0
        fun fits(d: Int, sp: Float, mark: Boolean, dayIn: Boolean): Boolean {
            val tw = timeW(i, m, sp, mark, dayIn)
            return tw <= g.col(d) && fitsV(g, g.start(d), listOf(tw to timeH(i, m, sp, mark)))
        }
        fun down(d: Int, floor: Float, mark: Boolean, dayIn: Boolean): Float? {
            var sp = t0
            while (sp >= floor - 0.001f) { if (fits(d, sp, mark, dayIn)) return sp; sp -= 1f }
            return null
        }
        val dayIn = i.day != null
        if (dc > 0) down(dc, Math.min(t0, DISC32_FLOOR), true, dayIn)?.let { return Plan(g, dc, it, true, dayIn, null, 0f, null) }
        down(0, ABS_MIN, true, dayIn)?.let { return Plan(g, 0, it, true, dayIn, null, 0f, null) }
        down(0, ABS_MIN, false, dayIn)?.let { return Plan(g, 0, it, false, dayIn, null, 0f, null) }
        val t = down(0, ABS_MIN, false, false) ?: ABS_MIN
        return Plan(g, 0, t, false, false, null, 0f, null)
    }

    /** The empty state: [head] ("No alarms on" / "Group off" / "Open Wakelu"; null = it fits nowhere: the disc alone,
     *  TalkBack still reads it) + [sub] ("Tap to add" / "Tap to open"). */
    class EmptyPlan(val geo: Geo, val disc: Int, val head: String?, val headSp: Float, val sub: Boolean, val subSp: Float) {
        val room: Float get() = geo.col(disc)
        val icon: Int get() = if (disc > 0) iconDp(disc) else 0
        override fun toString(): String = "P=${geo.p} disc=$disc head=${head?.let { "\"$it\"@$headSp" } ?: "-"} " +
            "sub=${if (sub) "@$subSp" else "-"} room=$room"
    }

    /** [head] at HEAD_SP down to LABEL_MIN beside the full disc, then the 32 dp disc, then no disc (down to ABS_MIN),
     *  else absent (the full disc alone); [sub] under it at SUB_SP..SUB_MIN (never above the head's size) only when it
     *  fits whole in the same column and both lines fit (fitsV). The compact form: the head alone. */
    fun emptyPlan(w: Int, h: Int, head: String, sub: String?, m: Measure): EmptyPlan {
        val g = geo(w, h)
        fun headIn(d: Int, floor: Float): Float? {
            var s = HEAD_SP
            while (s >= floor - 0.001f) {
                val hw = m.text(head, s)
                if (hw <= g.col(d) && fitsV(g, g.start(d), listOf(hw to m.lineH(head, s)))) return s
                s -= 0.5f
            }
            return null
        }
        val full = if (g.compact) (if (g.disc >= DISC_COMPACT_MIN) g.disc else 0) else g.disc
        val order = if (g.compact) listOf(full, 0) else listOf(g.disc, DISC_MIN, 0)
        for (d in order.distinct()) {
            val hs = headIn(d, if (d == 0) ABS_MIN else LABEL_MIN) ?: continue
            if (g.compact || sub == null) return EmptyPlan(g, d, head, hs, false, 0f)
            val headRow = m.text(head, hs) to m.lineH(head, hs)
            var s = Math.min(SUB_SP, hs)   // never larger than the head
            while (s >= SUB_MIN - 0.001f) {
                val sw = m.body(sub, s)
                if (sw <= g.col(d) && fitsV(g, g.start(d), listOf(headRow, sw to m.lineH(sub, s)))) return EmptyPlan(g, d, head, hs, true, s)
                s -= 0.5f
            }
            return EmptyPlan(g, d, head, hs, false, 0f)
        }
        return EmptyPlan(g, full, null, 0f, false, 0f)
    }
}
