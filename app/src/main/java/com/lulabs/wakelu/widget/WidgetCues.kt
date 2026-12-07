package com.lulabs.wakelu.widget

import com.lulabs.wakelu.data.AlarmView

/*
 * 0.2.0 fix lane F7 (UX review R6 M1 / M2+U2): the PURE parts of two widget rules — no android.* here (callers pass
 * the strings and times), so App2Test (group f7-widget) checks them on the JVM against the compiled app classes.
 * Public on purpose (App2Test is another module), like WidgetRules.
 *  - M1: a skipped Every-N-hours ring ("Skips 10:00 PM") keeps its time in EVERY form a row may draw. Since F5 the row's
 *    big time is the next REAL feed (1:00 AM), so a bare "Skipped" beside it read as if 1:00 AM won't ring. Forms:
 *    full, then a compact clock (12 h whole hour "Skips 10 PM" / 「略過下午10點」; zh 12 h 「略過下午10:30」; 24 h the
 *    full "Skips 22:00" / 「略過 22:00」 is already the shortest), then "" = no state at all (a row draws nothing rather
 *    than a wrong word; TalkBack keeps the full).
 *  - M2 / U2: the Next alarm widget's big time, day line and countdown are always the ring that will really go off; a
 *    skipped ring that would have come first is only a note ("Skipped 10:00 PM", Undo on the 2x2), never the big time.
 *  - S1 / U1: the days-off skip pill names the day only ("Skips tomorrow · day off" / 「略過明天 · 休假日」).
 */
object WidgetCues {
    /** M1: 1..12 for a 0..23 hour (12 h clock). */
    fun hour12(hour: Int): Int = if (hour % 12 == 0) 12 else hour % 12

    /** M1: the shortest clock text a skip cue may use, or null when the full time is already the shortest that still
     *  names the ring unambiguously. [digits] = Fmt.time ("10:00" / "22:00"), [marker] = Fmt.amPm (null in 24 h),
     *  [hourText] = the formatted whole-hour text for this hour ("10 PM" / 「下午10點」, string x02f7_hour_c).
     *  12 h: whole hour -> [hourText]; else zh the marker right before the digits (「下午10:30」, no space, like the
     *  zh XSHORT countdown 「2小時40分後」); else en null (never a marker-less "10:30": AM or PM?). 24 h: [digits]. */
    fun compactClock(minute: Int, digits: String, marker: String?, zh: Boolean, hourText: String): String? = when {
        marker == null -> digits
        minute == 0 -> hourText
        zh -> marker + digits
        else -> null
    }

    /** M1: the forms of a one-ring skip state, the full one first: [full], [compact] (when it differs), then "" (no
     *  state: WidgetRows.fitState picks it only when nothing else fits; the 2x2 cue line hides — [dropsWhenCut]). */
    fun skipRingForms(full: String, compact: String?): List<String> =
        (listOfNotNull(full, compact).filter { it.isNotEmpty() } + "").distinct()

    /** M1: a state whose last form is "" is dropped (no line) when none of its other forms fits whole; every other
     *  state keeps lane W's rule (its last form at the floor size, ellipsized). */
    fun dropsWhenCut(forms: List<String>): Boolean = forms.size > 1 && forms.last().isEmpty()

    /** M2: what the Next alarm widget shows. */
    enum class NextKind {
        /** Nothing will ring and no skip is pending: the empty state. */
        NONE,
        /** [NextPlan.view] rings at [NextPlan.at]; [NextPlan.skip] / [NextPlan.skipAt] = a skipped ring before it. */
        RING,
        /** An alarm switched off from a widget today whose ring would still have come first (R2-M2), dimmed. */
        HELD,
        /** A pending skip but no ring after it (e.g. the last feed of a one-off series skipped): no big time at all. */
        SKIP_ONLY,
    }

    class NextPlan(val kind: NextKind, val view: AlarmView?, val at: Long, val skip: AlarmView?, val skipAt: Long?)

    /** M2 / U2. [next] = the alarm that rings next (WidgetData.next: the earliest real ring); [skip] / [skipAt] = the
     *  earliest pending skip of an alarm that is on (WidgetData.head's SKIPPED view and instant, else null); [held] =
     *  alarms switched off from a widget today with the ring each had (WidgetData.heldRings).
     *  A held ring shows when it is ahead and comes before the real next ring (cut = the real ring, no longer the
     *  skipped one, so the widget's own switch never makes it jump past a skip either). Else the real next ring, with
     *  the skip as a note only when the skipped ring comes before it. Else SKIP_ONLY / NONE. */
    fun nextPlan(now: Long, next: AlarmView?, skip: AlarmView?, skipAt: Long?, held: List<Pair<AlarmView, Long>>): NextPlan {
        val nextAt = next?.next?.at
        val cut = nextAt ?: Long.MAX_VALUE
        val h = held.filter { it.second > now && it.second < cut }.minByOrNull { it.second }
        if (h != null) return NextPlan(NextKind.HELD, h.first, h.second, null, null)
        val sk = if (skip != null && skipAt != null && skipAt > now && skipAt < cut) skip else null
        if (next != null && nextAt != null) return NextPlan(NextKind.RING, next, nextAt, sk, if (sk != null) skipAt else null)
        if (sk != null) return NextPlan(NextKind.SKIP_ONLY, null, 0L, sk, skipAt)
        return NextPlan(NextKind.NONE, null, 0L, null, null)
    }

    /** M2: the skip note names the skipped ring by its DAY when it is at the same clock time as the ring the widget
     *  shows (a skipped occurrence of a repeating alarm: "Skipped tomorrow" beside "6:45 AM"), else by its TIME (a
     *  skipped Every-N-hours feed: "Skipped 10:00 PM" beside "1:00 AM"). Times are the shown (DisplayRules) h:mm. */
    fun noteByDay(skipHour: Int, skipMinute: Int, ringHour: Int, ringMinute: Int): Boolean =
        skipHour == ringHour && skipMinute == ringMinute

    /** S1 / U1: which day word a days-off skip pill uses (WidgetText.offDayOf; app card and widget alike). */
    enum class DayWord { TODAY, TOMORROW, WEEKDAY, DATE }

    /** S1 / U1: [day] relative to [today]: today / tomorrow as words, a weekday within the week ("Mon" / 「週一」, up to
     *  today + 6), else the short date ("Nov 26" / 「11月26日」) — never a weekday + date pile-up, never a time. */
    fun dayWord(day: java.time.LocalDate, today: java.time.LocalDate): DayWord = when {
        day == today -> DayWord.TODAY
        day == today.plusDays(1) -> DayWord.TOMORROW
        day.isAfter(today) && day.isBefore(today.plusDays(7)) -> DayWord.WEEKDAY
        else -> DayWord.DATE
    }

    // ---------------------------------------------------------------- 0.2.0 fix lane F11 (QA HyperOS vc13 NIT-1 / NIT-2)
    // The Next alarm widget's cue — a skip note, a snooze / wake-up check cue, or the alarm's own sole-cue state (a
    // day-off skip, a pause) — is drawn FIRST and WHOLE in one of its own forms, at every size: the label never pushes
    // it into an ellipsis ("QA13-A·略過今天 …" on vc13). Callers measure in the launcher's font (WidgetFit.width) and pass
    // that as [w] (text, sp) -> dp, so App2Test (group f11-next-fit) checks the plans on the JVM with lane W2's model.

    /** F11: a picked line: [text] drawn at [sp]; [cue] = the index of the cue form it contains (-1 = no cue); [label]
     *  = the label is part of it; [fits] = [text] fits whole at [sp] (false only for a plain line that ellipsizes). */
    class CuePick(val text: String, val sp: Float, val cue: Int, val label: Boolean, val fits: Boolean)

    /** F11: the Next widget's cue forms, the full one first: a skip [note] ("Skipped 6:00 AM", "Skips 6:00 AM", "Skips
     *  6 AM"), else a [ring] cue ("Snoozed"; "Wake-up check", "Still up?"), else — only when it is the row's sole cue
     *  ([soleCue], WidgetRules.soleCue) — the alarm's [state] forms ("Skips today · day off", "Skips today", "Day off").
     *  Empty and repeated forms are dropped; an empty list = no cue (a series line is extra info, not a cue). */
    fun nextCues(note: List<String>, ring: List<String>, state: List<String>, soleCue: Boolean): List<String> {
        fun clean(l: List<String>) = l.filter { it.isNotEmpty() }.distinct()
        return clean(note).ifEmpty { clean(ring) }.ifEmpty { if (soleCue) clean(state) else emptyList() }
    }

    private fun join(sep: String, vararg parts: String?): String = parts.filter { !it.isNullOrEmpty() }.joinToString(sep)

    /** First of [cands] that fits [room] at [maxSp], else the LAST one shrunk in 0.5 sp steps down to [minSp]
     *  (WidgetFit.pickSp's rule); null when even that doesn't fit. Returns (index, sp). */
    private fun firstFit(cands: List<String>, room: Float, maxSp: Float, minSp: Float, w: (String, Float) -> Float): Pair<Int, Float>? {
        for ((i, c) in cands.withIndex()) if (w(c, maxSp) <= room) return i to maxSp
        if (cands.isEmpty()) return null
        var s = maxSp - 0.5f
        while (s >= minSp - 0.001f) {
            if (w(cands.last(), s) <= room) return cands.size - 1 to s
            s -= 0.5f
        }
        return null
    }

    /** F11 (NIT-1): the 2x2's label line with a cue: the cue FIRST, then the [label] only when the whole line fits —
     *  "Snoozed · Gym", "略過今天 · 休假日" (+ "·QA13-A" when it fits) — never "label · cue…". For each form, strongest
     *  first: form + [sep] + label, then the form alone; when none fits at [maxSp] the shortest form alone is drawn smaller
     *  (down to [minSp]). null = no form of the cue fits whole here (the caller doesn't draw it on this line). A label
     *  left out goes to the when-line ([fourText]). */
    fun cueLine(cues: List<String>, label: String, sep: String, room: Float, maxSp: Float, minSp: Float,
                w: (String, Float) -> Float): CuePick? {
        val fl = cues.filter { it.isNotEmpty() }.distinct()
        if (fl.isEmpty()) return null
        val cands = ArrayList<String>(); val form = ArrayList<Int>(); val withLabel = ArrayList<Boolean>()
        for ((i, f) in fl.withIndex()) {
            if (label.isNotEmpty()) { cands.add(join(sep, f, label)); form.add(i); withLabel.add(true) }
            cands.add(f); form.add(i); withLabel.add(false)
        }
        for ((i, c) in cands.withIndex()) if (w(c, maxSp) <= room) return CuePick(c, maxSp, form[i], withLabel[i], true)
        val (_, sp) = firstFit(listOf(fl.last()), room, maxSp, minSp, w) ?: return null
        return CuePick(fl.last(), sp, fl.size - 1, false, true)
    }

    /** F11 (NIT-1): the when-line (the 2x1's sub line; the 2x2's when there is no room for the label line) with a cue.
     *  Per cue form, strongest first: [day] · form · [short] countdown, form · [short], form · [xshort], [day] · form, the
     *  form alone (F7 / R6 U2 order: "Tomorrow · Skips 10:00 PM · in 3 h" -> … -> "Skips 10:00 PM", with the day kept
     *  before the bare note). F15 (R6-delta M1): the day of the shown ring comes FIRST, right after the big time it
     *  names — never "Skips 10 PM · Tomorrow", which reads as the skip's day; same pieces, same widths, only the order
     *  changed. [day] null = no day forms (a snooze rings today). When none fits at [maxSp], the shortest
     *  form alone drawn smaller (to [minSp]) still beats the plain forms; only when even that doesn't fit, the plain
     *  forms (label · day · countdown, day · countdown, countdown, short countdown: the big time is the real ring, so
     *  leaving the cue out is never wrong; the 1x1 always does) — the last one shrunk, ellipsized only if even that
     *  can't fit ([CuePick.fits]).
     *  0.2.0 fix lane F18: [dayNamed] = cue forms that already name the ring's day (a pause ending on it, HyperOS NIT-1:
     *  "Paused until tomorrow", 「暫停至明天」) — no day before those; [coarse] = the coarsest countdown, tried only after
     *  every plain form failed at [minSp] (QA-EMU-vc14 14a2-N1); fits = false then means nothing can be drawn whole. */
    fun whenLine(cues: List<String>, day: String?, short: String, xshort: String, label: String, sep: String, room: Float,
                 maxSp: Float, minSp: Float, w: (String, Float) -> Float, dayNamed: List<String> = emptyList(),
                 coarse: String? = null): CuePick =
        whenLineD(cues, day, short, xshort, label, sep, room, maxSp, minSp, w, dayNamed, coarse, null)

    /** 1.0 FXW NIT 2.7 (QA-HyperOS-vc15): [whenLine] with [shortDay] = a shorter name of the same ring day ("Nov 16" /
     *  「11月16日」 for a ring 7+ days out, whose [day] is the long "Mon, Nov 16" / 「11月16日 週一」), tried right
     *  after each form with [day] — so a pause that pushes the ring a week out keeps the ring day on the Next 2x2 /
     *  2x1 instead of falling back to the bare countdown: the plain forms try [shortDay] · countdown (short, xshort,
     *  [coarse]) and then [shortDay] alone (QA-HyperOS-vc15: 「11月16日·6天後」, 「11月16日」) before the bare countdown —
     *  vc15 drew 「6 天 18 小時後」 with no day. null = exactly [whenLine] (its own signature stays: App2Test f18 reaches
     *  it by a method handle). */
    fun whenLineD(cues: List<String>, day: String?, short: String, xshort: String, label: String, sep: String, room: Float,
                  maxSp: Float, minSp: Float, w: (String, Float) -> Float, dayNamed: List<String>, coarse: String?,
                  shortDay: String?): CuePick {
        val sd = shortDay?.takeIf { it.isNotEmpty() && day != null && it != day }
        val fl = cues.filter { it.isNotEmpty() }.distinct()
        val cands = LinkedHashMap<String, Int>()
        for ((i, f) in fl.withIndex()) {
            val dayFirst = day != null && f !in dayNamed   // F18 (HyperOS NIT-1): no day before a form that names it
            if (dayFirst) cands.putIfAbsent(join(sep, day, f, short), i)   // F15 M1: day first
            if (dayFirst && sd != null) cands.putIfAbsent(join(sep, sd, f, short), i)   // FXW NIT 2.7
            cands.putIfAbsent(join(sep, f, short), i)
            cands.putIfAbsent(join(sep, f, xshort), i)
            if (dayFirst) cands.putIfAbsent(join(sep, day, f), i)          // F15 M1: day first
            if (dayFirst && sd != null) cands.putIfAbsent(join(sep, sd, f), i)          // FXW NIT 2.7
            cands.putIfAbsent(f, i)
        }
        for ((c, i) in cands) if (w(c, maxSp) <= room) return CuePick(c, maxSp, i, false, true)
        if (fl.isNotEmpty()) firstFit(listOf(fl.last()), room, maxSp, minSp, w)?.let { return CuePick(fl.last(), it.second, fl.size - 1, false, true) }
        val plain = LinkedHashMap<String, Boolean>()   // text -> carries the label
        if (day != null) {
            if (label.isNotEmpty()) plain.putIfAbsent(join(sep, label, day, short), true)
            if (label.isNotEmpty() && sd != null) plain.putIfAbsent(join(sep, label, sd, short), true)   // FXW NIT 2.7
            plain.putIfAbsent(join(sep, day, short), false)
            if (sd != null) {   // FXW NIT 2.7: a ring 7+ days out keeps its day — the date says more than "6 d 18 h"
                plain.putIfAbsent(join(sep, sd, short), false)
                plain.putIfAbsent(join(sep, sd, xshort), false)
                if (!coarse.isNullOrEmpty()) plain.putIfAbsent(join(sep, sd, coarse), false)
                plain.putIfAbsent(sd, false)
            }
        }
        plain.putIfAbsent(short, false); plain.putIfAbsent(xshort, false)
        val p = plain.keys.toList()
        val hit = firstFit(p, room, maxSp, minSp, w)
        if (hit == null) {
            // F18 (QA-EMU-vc14 14a2-N1): before giving up, the [coarse] countdown ("in 13h" / 「13小時後」, floored like
            // the others) at maxSp -> minSp — only here, where even [xshort] at [minSp] can't be whole, so every line
            // that fitted before F18 is unchanged. Still nothing: fits = false, and WidgetNext hides the line (whole or
            // absent) instead of drawing "in 13h 1…" (vc14, Next 2x2 at font 2.0).
            if (coarse != null && coarse.isNotEmpty() && coarse !in plain)
                firstFit(listOf(coarse), room, maxSp, minSp, w)?.let { return CuePick(coarse, it.second, -1, false, true) }
            return CuePick(p.last(), minSp, -1, plain[p.last()] == true, false)
        }
        return CuePick(p[hit.first], hit.second, -1, plain[p[hit.first]] == true, true)
    }

    /** F11: the 2x2's two text lines with a cue. [label] line (null = hidden) and [sub] (the when-line). */
    /** [wide]: 1.0 FXW NIT-B — the label line's cue fitted only the wider cue room (WidgetNext: 6 dp end padding). */
    class FourText(val label: CuePick?, val sub: CuePick, val wide: Boolean = false)

    /** F11 (NIT-1): the 2x2 with a cue ([cues] non-empty; null otherwise: the caller keeps the plain label line).
     *  [lineRoom] = the height has room for the label line (WidgetNext's budget). With room: the label line is
     *  [cueLine] (+ the label when [labelWithCue]: the cue is this alarm's own; a note about ANOTHER alarm's skipped ring
     *  never takes this alarm's label) and the when-line takes the label it left out; if no cue form fits the line, the
     *  label line shows the label and the when-line tries the cue. Without room: the when-line carries the cue. */
    fun fourText(cues: List<String>, label: String, labelWithCue: Boolean, day: String?, short: String, xshort: String,
                 sep: String, room: Float, lineRoom: Boolean, maxSp: Float, minSp: Float, w: (String, Float) -> Float): FourText? =
        fourLines(cues, label, labelWithCue, day, short, xshort, sep, room, lineRoom, maxSp, minSp, w, emptyList(), null)

    /** F18: [fourText] with the two F18 inputs WidgetNext passes, each forwarded to [whenLine]: [dayNamed] (HyperOS
     *  NIT-1: the cue forms that already name the ring's day get no day before them) and [coarse] (14a2-N1: the
     *  countdown tried only where nothing else can be whole). fourText keeps its own signature (f11-present reaches it
     *  by reflection) and is this with neither. */
    fun fourLines(cues: List<String>, label: String, labelWithCue: Boolean, day: String?, short: String, xshort: String,
                  sep: String, room: Float, lineRoom: Boolean, maxSp: Float, minSp: Float, w: (String, Float) -> Float,
                  dayNamed: List<String>, coarse: String?): FourText? =
        fourLinesD(cues, label, labelWithCue, day, short, xshort, sep, room, lineRoom, maxSp, minSp, w, dayNamed, coarse,
            null, null)

    /** 1.0 FXW: [fourLines] with [shortDay] (NIT 2.7, forwarded to [whenLineD]) and [cueRoom] (NIT-B, QA-EMU-vc16:
     *  the room the label line's cue may use when no form fits [room]: EN 1.5 Next 2x3 Undo state, "Skips 6:18 PM"
     *  ~1 dp too wide for 96 dp, so the note and with it Undo were dropped; WidgetNext then gives that line its
     *  wider room, 6 dp end padding instead of 12 — the line sits mid-card, clear of the rounded corners).
     *  null / null = exactly [fourLines]. */
    fun fourLinesD(cues: List<String>, label: String, labelWithCue: Boolean, day: String?, short: String, xshort: String,
                   sep: String, room: Float, lineRoom: Boolean, maxSp: Float, minSp: Float, w: (String, Float) -> Float,
                   dayNamed: List<String>, coarse: String?, shortDay: String?, cueRoom: Float?): FourText? {
        if (cues.none { it.isNotEmpty() }) return null
        if (lineRoom) {
            var lp = cueLine(cues, if (labelWithCue) label else "", sep, room, maxSp, minSp, w)
            var wide = false
            if (lp == null && cueRoom != null && cueRoom > room) {
                lp = cueLine(cues, if (labelWithCue) label else "", sep, cueRoom, maxSp, minSp, w)
                wide = lp != null
            }
            if (lp != null) return FourText(lp, whenLineD(emptyList(), day, short, xshort, if (lp.label) "" else label, sep,
                room, maxSp, minSp, w, dayNamed, coarse, shortDay), wide)
            val lab = if (label.isEmpty()) null else CuePick(label, maxSp, -1, true, w(label, maxSp) <= room)
            return FourText(lab, whenLineD(cues, day, short, xshort, "", sep, room, maxSp, minSp, w, dayNamed, coarse, shortDay))
        }
        return FourText(null, whenLineD(cues, day, short, xshort, "", sep, room, maxSp, minSp, w, dayNamed, coarse, shortDay))
    }

    /** F11 (NIT-2): the Next widget's ONE TalkBack rule, at every size and in every case: "Next alarm: <day> <time>,
     *  <label>. <cue>. Edit" / 「下一個鬧鐘：<day> <time>，<label>。<cue>。編輯」 — [t] / [tl] / [tc] / [tlc] = the
     *  templates without / with the label / the cue / both (%1$s time, %2$s day, then label, then cue). [cue] = the full
     *  first form (skip note, snooze / wake-up check, sole-cue state such as the day-off skip, or "Off" for a held ring);
     *  null / empty = none. */
    fun nextDesc(t: String, tl: String, tc: String, tlc: String, time: String, day: String, label: String, cue: String?): String {
        val c = cue.orEmpty()
        val s = when {
            label.isEmpty() && c.isEmpty() -> String.format(java.util.Locale.ROOT, t, time, day)
            c.isEmpty() -> String.format(java.util.Locale.ROOT, tl, time, day, label)
            label.isEmpty() -> String.format(java.util.Locale.ROOT, tc, time, day, c)
            else -> String.format(java.util.Locale.ROOT, tlc, time, day, label, c)
        }
        // no day (a ring time not known): "Next alarm: 9:30 PM", 「下一個鬧鐘：21:30」 — no doubled / stray space
        return if (day.isNotEmpty()) s else s.replace(":  ", ": ").replace("： ", "：")
    }

    // ---------------------------------------------------------------- 0.2.0 fix lane F13 (Clock 4x2 widget mini rows)
    // The Clock + alarms widget's lines ("21:30  明天·QA13-A" on vc13) showed no cue at all for a skipped / day-off /
    // snoozed alarm. Each line now draws its cue WHOLE in one of its forms, after the day of the ring it shows (F15 M1:
    // the day first; the big time stays the real next ring, U2 / F5), else the plain line — never a cut cue.

    /** F13: a mini row's cue forms, full first: the [ring] cue (a snooze / wake-up check — the row's time IS that ring,
     *  so it needs no time or day: "Snoozed", "Wake-up check" -> "Still up?"), else — only when the row's state is
     *  its sole cue ([soleCue], WidgetRules.soleCue) — the alarm's [state] forms (WidgetText.stateForms) without the
     *  [bare] ones ("Skipped", "Day off"): beside the next REAL ring a word that doesn't name the skipped day / time
     *  would read as if that ring won't go off (R6 M1). Empty and repeated forms dropped; empty = no cue. */
    fun miniCues(ring: List<String>, state: List<String>, soleCue: Boolean, bare: List<String>): List<String> =
        nextCues(emptyList(), ring, state.filter { it !in bare }, soleCue)

    /** F13: the mini row's one line beside its time, all at [sp] (every line of the list at one size). Per cue form,
     *  strongest first: [day] · form · [label], day · form — or, for a [dayless] cue (a snooze / wake-up check rings
     *  today), form · label, form. When none fits [room], each [shortDay] · form ("Tue" for tomorrow, "Nov 27" for a
     *  far date; skipped when it is the day word itself). F15 (R6-delta M1): the day of the ring the row's time shows
     *  comes FIRST — 「01:00  明天·略過 22:00·餵奶」, never 「略過 22:00·明天」 (which reads as the skip's day); same
     *  pieces, same widths, only the order changed. Else the plain line [day] · [label] (what the row showed before
     *  F13; only the label may be cut, [CuePick.fits] false). The day is always kept with a cue: without it the time
     *  beside "Skips today" wouldn't say which day it rings. [w] = (text, sp) -> dp in the launcher's font.
     *  0.2.0 fix lane F18 (HyperOS NIT-1): except before a form in [dayNamed], which names that day itself. */
    fun miniLine(cues: List<String>, dayless: Boolean, day: String, shortDay: String?, label: String, sep: String,
                 room: Float, sp: Float, w: (String, Float) -> Float, dayNamed: List<String> = emptyList()): CuePick {
        val fl = cues.filter { it.isNotEmpty() }.distinct()
        for ((i, f) in fl.withIndex()) {
            // F18 (HyperOS NIT-1): a form in [dayNamed] already names the ring's day (a pause that ends on it: 「暫停至明天」),
            // so no day before it — 「06:45  暫停至明天·QA14-A」, never 「明天·暫停至明天·QA14-A」
            val noDay = dayless || f in dayNamed
            val withLabel = if (noDay) join(sep, f, label) else join(sep, day, f, label)   // F15 M1: day first
            val alone = if (noDay) f else join(sep, day, f)
            if (label.isNotEmpty() && w(withLabel, sp) <= room) return CuePick(withLabel, sp, i, true, true)
            if (w(alone, sp) <= room) return CuePick(alone, sp, i, false, true)
        }
        if (!dayless && shortDay != null && shortDay.isNotEmpty() && !shortDay.equals(day, ignoreCase = true))
            for ((i, f) in fl.withIndex()) {
                if (f in dayNamed) continue   // F18: tried above without a day (the same text)
                val c = join(sep, shortDay, f)   // F15 M1
                if (w(c, sp) <= room) return CuePick(c, sp, i, false, true)
            }
        val plain = join(sep, day, label)
        return CuePick(plain, sp, -1, label.isNotEmpty(), w(plain, sp) <= room)
    }
}
