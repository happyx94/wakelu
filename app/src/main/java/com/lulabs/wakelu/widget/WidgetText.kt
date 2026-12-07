package com.lulabs.wakelu.widget

import android.content.Context
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.TypefaceSpan
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.util.Fmt
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* Lane D / W2 / W3. Widget strings (all from resources / Fmt, set from the app's own context: app language, QA B2). */
internal object WidgetText {
    /** A time split for display (QA B11): [digits] "6:45" / "06:45" in the big TextView, the AM/PM [marker] in its
     *  own small TextView, [before] = the marker goes before the digits (zh 上午 6:45), else after (en 6:45 AM). */
    class Hm(val digits: String, val marker: String?, val before: Boolean)

    fun hm(ctx: Context, hour: Int, minute: Int): Hm =
        Hm(Fmt.time(ctx, hour, minute), Fmt.amPm(ctx, hour), Fmt.amPmFirst(ctx))

    fun hmOf(ctx: Context, epochMs: Long): Hm {
        val z = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        return hm(ctx, z.hour, z.minute)
    }

    /** 0.2.0 fix lane F5 (emulator QA BUG E6): the time this row shows and the instant its day names
     *  (DisplayRules.shown, THE row time rule; App2Test group f5-shown). [labelled] = the row draws its state line
     *  (the Alarms widget rows: a snooze / wake-up check / "then N more" ring stays at the ring it belongs to, the
     *  state names the pending one); false = the ring itself (the Next alarm widget, the Clock widget's lines). A row
     *  that is off (alarm or group off = WidgetData.isOn false) shows the set time. */
    fun shown(v: AlarmView, labelled: Boolean = true, now: Long = System.currentTimeMillis()): DisplayRules.Shown =
        DisplayRules.shown(v.alarm, if (v.alarm.enabled && v.group?.enabled != false) v.next else null, now,
            ZoneId.systemDefault(), labelled)

    /** F5: [hm] of a [shown] time. */
    fun hm(ctx: Context, s: DisplayRules.Shown): Hm = hm(ctx, s.hour, s.minute)

    /** F5: "6:45 AM" / 「上午 6:45」 of a [shown] time (TalkBack, the "⏰" line). */
    fun timeFull(ctx: Context, s: DisplayRules.Shown): String = Fmt.timeFull(ctx, s.hour, s.minute)

    @Suppress("UNUSED_PARAMETER") fun label(ctx: Context, v: AlarmView): String = v.alarm.label.trim()

    /** True when the row can show the days as letters (repeating, at a width of 250 dp or more; R2-S11 a). */
    fun letters(v: AlarmView): Boolean = v.alarm.repeating

    /** The 7 day letters in locale order with their mask bit state: (letter, active, isToday). */
    fun dayLetters(ctx: Context, v: AlarmView, today: LocalDate): List<Triple<String, Boolean, Boolean>> =
        Fmt.weekOrder(ctx).map { d: DayOfWeek -> Triple(Fmt.dayLetter(ctx, d), Days.has(v.alarm.days, d), d == today.dayOfWeek) }

    /** Repeat words: "Weekdays", "Mon, Wed", or a one-off's day ("Today" / "Tomorrow" / "Sat, Nov 14"; W3, QA V3-N2:
     *  never "Once", the same day on and off; see [oneOffDate]). Same call as the app's card (AlarmCardBind passes
     *  the ring's occurrence, not its snoozed/series instant). 0.2.0 F5 (QA E6): a one-off with a ring names the day
     *  of the instant its row shows ([s] = [shown], Fmt.rowDays), so the time and the day are one instant. */
    fun days(ctx: Context, v: AlarmView, s: DisplayRules.Shown = shown(v)): String =
        Fmt.rowDays(ctx, v.alarm, v.next?.occurrence, s)

    /** 0.2 lane W P5: the repeat words in their shortest form, for a tight one-line tail: every day -> "Daily" /
     *  「每天」; anything else as [days] ("Weekdays", "Mon, Wed", a one-off's day). */
    fun daysShort(ctx: Context, v: AlarmView): String =
        if (v.alarm.repeating && (v.alarm.days and Days.EVERY_DAY) == Days.EVERY_DAY) ctx.getString(R.string.w_days_daily)
        else days(ctx, v)

    /**
     * W3 (QA V3-N2): the day a one-off's label names on a widget = lane A2's ONE rule, DisplayRules.oneOffDate (via
     * Fmt.oneOffDate; app2.md): its set date while that date's ring is ahead; else the date of its next
     * ring's occurrence; else the day it would ring if switched on now (today if h:mm is still ahead, else tomorrow).
     * Never "Once". Kept as a named widget entry point so the widget never grows its own copy of the rule.
     * 0.2.0 F5 (QA E6): a one-off with a ring names the day of the instant its row shows (DisplayRules.shownDate).
     */
    fun oneOffDate(v: AlarmView, now: Long = System.currentTimeMillis()): LocalDate =
        DisplayRules.shownDate(shown(v, now = now), now, ZoneId.systemDefault()) ?: Fmt.oneOffDate(v.alarm, v.next?.occurrence, now)

    /** The row's group as a small tag (W3): the group name in medium weight, or null (no group, or the label already
     *  says it). Rows keep ring order; the tag is how a row shows its group. W4 (R4-N10): rows put the tag in its own
     *  TextView (WidgetRows.putParts) coloured Role.TEXT on an on row, so it stands out by colour in zh too, where
     *  the medium weight shows no difference on HyperOS (QA hyperos6 z-4x4-grouptag). W4 (R4-N1): also null when the
     *  name says the same as the days word the row shows ([daysShown]): "Weekend" + "Weekends" / 「週末」 + 「週末」;
     *  case-insensitive, English with a trailing "s" stripped from both. With day letters (no days word) it stays. */
    fun groupTag(ctx: Context, v: AlarmView, daysShown: Boolean): CharSequence? {
        val g = v.group ?: return null
        val name = g.name.trim()
        if (name.isEmpty() || name.equals(v.alarm.label.trim(), ignoreCase = true)) return null
        if (daysShown && sameWord(ctx, name, days(ctx, v))) return null
        val s = SpannableString(name)
        s.setSpan(TypefaceSpan("sans-serif-medium"), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    /** W4 (R4-N1): [a] and [b] name the same thing: equal ignoring case, or (English) equal once a trailing "s" is
     *  stripped from both ("Weekend" / "Weekends"). */
    fun sameWord(ctx: Context, a: String, b: String): Boolean {
        val x = a.trim(); val y = b.trim()
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.equals(y, ignoreCase = true)) return true
        if (ctx.resources.configuration.locales[0].language != "en") return false
        return x.lowercase().removeSuffix("s") == y.lowercase().removeSuffix("s")
    }

    /** Extra state for a row: off / group off / paused / skipping / snoozed / series; null when nothing special.
     *  The full wording (TalkBack always gets this one); rows may draw a shorter form of it ([stateForms]). */
    fun state(ctx: Context, d: WidgetData, v: AlarmView): String? = stateForms(ctx, d, v).firstOrNull()

    /** 0.2.0 fix lane F18 (HyperOS NIT-1, 「06:45 明天·暫停至明天·QA14-A」): the [stateForms] that already name the day of
     *  the ring at [at] — a pause that ends ON that day ("Paused until tomorrow" / "Paused until Nov 22" / 「暫停至明天」;
     *  the alarm resumes on pausedUntil and rings then) — so the widgets don't put that day before them again
     *  (WidgetCues.miniLine / whenLine). The bare "Paused" / 「已暫停」 names no day: it keeps the day first. Anything
     *  else (a later ring, other states): none. */
    fun dayNamedForms(ctx: Context, d: WidgetData, v: AlarmView, at: Long?): List<String> {
        if (at == null || !d.isOn(v)) return emptyList()
        val ring = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        // 1.0 FXW (NIT-D, R-F18 N5): every pause form names the pause's end day now (no bare one left) — WidgetFx.dayNamed
        return WidgetFx.dayNamed(stateForms(ctx, d, v), v.pausedUntil, ring, true)
    }

    /**
     * W5 (R5-N4 / R5-S2): the row's state in every form it may be drawn in, the full one FIRST, then shorter ones
     * (empty = no state). A row draws the first form that fits its state room, else the narrowest one, ellipsized
     * (WidgetRows.fitState), so a short form is used ONLY when the full one doesn't fit. TalkBack keeps the full one.
     *  - "Skipping tomorrow" -> "Skipping Mon" -> "Skips Mon" (the weekday says the same day in fewer letters;
     *    "today" stays a word: "Skipping today" -> "Skips today", since "Sun" on a Sunday could mean next week);
     *    a later date "Skipping Sun, Nov 22" -> "Skipping Nov 22" -> "Skips Nov 22"; last "Skipped" (the header's own
     *    bare word), so a cut never leaves a wrong-looking date ("Nov 2…"). zh 「略過明天」 is already short; a date
     *    form 「略過11月22日 週日」 -> 「略過11月22日」 -> 「已略過」.
     *  - "Paused until Sun, Nov 22" -> "Paused until Nov 22" (the app card's own wording) -> "Resumes Nov 22" -> "";
     *    within a week "Paused until tomorrow" -> "Paused until Nov 11" -> "Paused until Wed" -> "Resumes Wed" -> ""
     *    (1.0 FXW NIT-D: never the bare "Paused" / 「已暫停」, which reads like an alarm that won't ring).
     *  - "Snoozed until 6:55 AM" -> "Snoozed · 6:55 AM" -> "Snoozed"; zh 「貪睡至 上午 6:55」 -> 「貪睡中」.
     *  - series "then 2 more, every 5 min" -> "then 2 more" -> "2 more"; zh 「之後每 5 分鐘再響 2 次」 -> 「之後再響 2 次」 ->
     *    「再響 2 次」.
     *  - "Off" / "Group off" have no shorter natural form (the dimmed time + switch say "off" too); 0.2 lane W P2: zh
     *    「群組已關閉」 -> 「群組關閉」.
     *  - 0.2 lane W P2 (the 0.2 states at every size):
     *    one-ring skip (HOURLY) "Skips 1:00 AM" -> "Skips 1 AM" -> "" (F7, R6 M1: never the bare "Skipped" — since F5
     *    the row's time is the next real feed, so every form keeps the skipped ring's time, or the row shows no state;
     *    WidgetCues.skipRingForms);
     *    wake-up check pending "Wake-up check · 6:47 AM" (the re-ring time) -> "Wake-up check" -> "Still up?";
     *    day-off skip "Skips tomorrow · day off" -> "Skips Mon · day off" -> "Skips Mon" -> "Day off";
     *    Every-N-hours series "Every 3 h until 7:00 AM" -> "Every 3 h" -> "2 more" (REPEAT keeps "then 2 more").
     * Forms equal to an earlier one are dropped (zh often has no shorter wording). An empty LAST form (F7) = the row
     * may show no state at all rather than a shorter wrong one (fitState picks it only when nothing else fits).
     */
    fun stateForms(ctx: Context, d: WidgetData, v: AlarmView): List<String> {
        if (!d.isOn(v)) return if (d.groupOff(v))   // 0.2 lane W P2: zh 「群組已關閉」 -> 「群組關閉」 (EN has no shorter form)
            listOf(ctx.getString(R.string.w_grp_off), ctx.getString(R.string.w_grp_off_s)).distinct()
            else listOf(ctx.getString(R.string.w_off))
        v.pausedUntil?.let {
            // W5: mid-sentence "today" / "tomorrow" ("Paused until tomorrow", not "…Tomorrow"), like the Skipping form
            val day = when (it) {
                d.today -> ctx.getString(R.string.fmt_today_mid)
                d.today.plusDays(1) -> ctx.getString(R.string.fmt_tomorrow_mid)
                else -> Fmt.dateLabel(ctx, it, d.today)
            }
            // 1.0 FXW NIT-D (QA-EMU-vc16: 「已暫停」 / "Paused" for a ring a day or more away) + 0.2 OBS-3: never a bare
            // "Paused" — every form says until when (WidgetFx.pauseForms): the weekday within a week ("Paused until
            // Wed" / 「暫停至週三」, not for today: "Wed" on a Wednesday could mean next week), then "Resumes Wed" /
            // 「週三恢復」 ("today" / a short date otherwise), then "" = no state where none fits whole
            val wk = if (it != d.today && it.isBefore(d.today.plusDays(7))) ctx.getString(R.string.w_paused, Fmt.dayShort(ctx, it.dayOfWeek)) else ""
            val shortDay = when {
                it == d.today -> ctx.getString(R.string.fmt_today_mid)
                it.isBefore(d.today.plusDays(7)) -> Fmt.dayShort(ctx, it.dayOfWeek)
                else -> Fmt.dateShort(ctx, it, d.today)
            }
            return WidgetFx.pauseForms(ctx.getString(R.string.w_paused, day), ctx.getString(R.string.w_paused, Fmt.dateShort(ctx, it, d.today)),
                wk, ctx.getString(R.string.w10_resumes, shortDay))
        }
        v.skipped?.let {
            val short = dayShortOf(ctx, it, d.today)
            return listOf(ctx.getString(R.string.w_skipping, dayOf(ctx, it, d.today, mid = true)),
                ctx.getString(R.string.w_skipping, short), ctx.getString(R.string.w_skipping_x, short),
                ctx.getString(R.string.w_skipped)).distinct()
        }
        v.skipRing?.let {   // 0.2 HOURLY one ring. F7 (R6 M1): every form keeps the skipped time, else no state at all
            return WidgetCues.skipRingForms(skipsRing(ctx, it), skipsRingCompact(ctx, it))
        }
        val n = v.next
        if (n != null && n.kind == RingKind.SNOOZE) {
            // F15 (R6-delta S1): 「貪睡至上午 6:53」 / 「貪睡至 06:53」 — the zh template has no word space; X02Fmt.obj keeps
            // the one space before a 24 h time's digits (like 「略過 22:00」, 「明天下午 9:30」). EN unchanged.
            val t = X02Fmt.obj(ctx, Fmt.timeFull(ctx, n.at))
            return listOf(ctx.getString(R.string.w_snoozed, t), ctx.getString(R.string.w_snoozed_s, t),
                ctx.getString(R.string.w_snoozed_x)).distinct()
        }
        if (n != null && n.kind == RingKind.WAKE_CHECK) {   // 0.2 lane W P2: wake-up check pending (re-rings at n.at)
            return listOf(ctx.getString(R.string.w_wake_check, Fmt.timeFull(ctx, n.at)),   // "Wake-up check · 6:47 AM"
                ctx.getString(R.string.x02a_ch_wake),                                    // "Wake-up check"
                ctx.getString(R.string.x02_su_title)).distinct()                         // "Still up?" (2x2 compact)
        }
        v.dayOffSkip?.let {   // 0.2. Lane W P2: "Skips tomorrow · day off" -> "Skips Mon · day off" -> "Skips Mon" -> "Day off"
            val short = dayShortOf(ctx, it, d.today)
            // F7 (R6 S1 / U1): the full form uses the app card's day word (offDayOf: "Skips Nov 26 · day off")
            return listOf(ctx.getString(R.string.x02a_skips_day_off, offDayOf(ctx, it, d.today)),
                ctx.getString(R.string.x02a_skips_day_off, short), ctx.getString(R.string.w_skipping_x, short),
                ctx.getString(R.string.w_day_off)).distinct()
        }
        val s = v.alarm.series
        if (s != null && s.count > 0) {
            val full = com.lulabs.wakelu.ui.X02Rows.seriesLine(ctx, v)   // 0.2: HOURLY real last ring
            // lane W P2: an Every-N-hours series keeps its interval when short ("Every 3 h"), not REPEAT's "then 2 more"
            val mid = if (s.style == Series.HOURLY) ctx.getString(R.string.w_hourly_s, X02Fmt.hours(ctx, s.intervalMin))
                else ctx.getString(R.string.w_series_s, s.count)
            return listOf(full, mid, ctx.getString(R.string.w_series_x, s.count)).filter { it.isNotEmpty() }.distinct()
        }
        return emptyList()
    }

    /** 0.2.0 fix lane F7 (R6 M1): "Skips 10:00 PM" / 「略過下午 10:00」 / 「略過 22:00」 — the state of a skipped
     *  Every-N-hours ring (zh: no space after the verb, one before digits: X02Fmt.obj, R6 S2). The app card's pill uses
     *  the same text (AlarmCardBind). */
    fun skipsRing(ctx: Context, epochMs: Long): String =
        ctx.getString(R.string.x02a_skips_ring, X02Fmt.obj(ctx, Fmt.timeFull(ctx, epochMs)))

    /** F7 (R6 M1): the compact form of [skipsRing] ("Skips 10 PM" / 「略過下午10點」 / 「略過下午10:30」), or null when
     *  the full form is already the shortest that keeps the time (en 12 h "10:30 PM"); 24 h returns the full form
     *  ("Skips 22:00" / 「略過 22:00」), which skipRingForms drops as a duplicate. The rule is WidgetCues.compactClock
     *  (pure, App2Test group f7-widget). */
    fun skipsRingCompact(ctx: Context, epochMs: Long): String? {
        val z = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        val t = hm(ctx, z.hour, z.minute)
        val m = t.marker
        val hourText = if (m != null) ctx.getString(R.string.x02f7_hour_c, WidgetCues.hour12(z.hour), m) else ""
        val zh = ctx.resources.configuration.locales[0].language == "zh"
        val c = WidgetCues.compactClock(z.minute, t.digits, m, zh, hourText) ?: return null
        return ctx.getString(R.string.x02a_skips_ring, X02Fmt.obj(ctx, c))   // 24 h zh 「略過 22:00」 = the full form
    }

    /** 0.2.0 fix lane F7 (R6 S1 / U1): the day word of the days-off skip pill, on the app card (AlarmCardBind) and the
     *  widget's full state alike — "today" / "tomorrow" (mid-sentence), "Mon" within the week, else "Nov 26" /
     *  「11月26日」 (Fmt.dateShort): "Skips tomorrow · day off" / 「略過明天 · 休假日」, "Skips Nov 26 · day off" /
     *  「略過11月26日 · 休假日」. No time: only repeating alarms skip days off, so it would repeat the big time. The rule
     *  is WidgetCues.dayWord (pure, App2Test group f7-widget). */
    fun offDayOf(ctx: Context, epochMs: Long, today: LocalDate): String {
        val d = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
        return when (WidgetCues.dayWord(d, today)) {
            WidgetCues.DayWord.TODAY -> ctx.getString(R.string.fmt_today_mid)
            WidgetCues.DayWord.TOMORROW -> ctx.getString(R.string.fmt_tomorrow_mid)
            WidgetCues.DayWord.WEEKDAY -> Fmt.dayShort(ctx, d.dayOfWeek)
            WidgetCues.DayWord.DATE -> Fmt.dateShort(ctx, d, today)
        }
    }

    /** W5: the shortest day word for a short state: "today" (a word, mid-sentence), else "Mon" within a week (tomorrow
     *  included), else the short date "Nov 22" / 「11月22日」 (Fmt.dateShort, the app card's pause wording). */
    fun dayShortOf(ctx: Context, epochMs: Long, today: LocalDate): String {
        val d = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
        return when {
            d == today -> ctx.getString(R.string.fmt_today_mid)
            d.isBefore(today.plusDays(7)) -> Fmt.dayShort(ctx, d.dayOfWeek)   // as [dayOf]
            else -> Fmt.dateShort(ctx, d, today)
        }
    }

    /** "Mon" within a week, else the date label ("Sun, Nov 9"); today/tomorrow as words, lower-case when [mid]
     *  (inside a sentence, R2-N10). */
    fun dayOf(ctx: Context, epochMs: Long, today: LocalDate, mid: Boolean = false): String {
        val d = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
        return when {
            d == today -> ctx.getString(if (mid) R.string.fmt_today_mid else R.string.fmt_today)
            d == today.plusDays(1) -> ctx.getString(if (mid) R.string.fmt_tomorrow_mid else R.string.fmt_tomorrow)
            d.isBefore(today.plusDays(7)) -> Fmt.dayShort(ctx, d.dayOfWeek)
            else -> Fmt.dateLabel(ctx, d, today)
        }
    }

    /** Joined with the locale separator, skipping empty parts. */
    fun join(ctx: Context, vararg parts: CharSequence?): CharSequence {
        val b = SpannableStringBuilder()
        for (p in parts) {
            if (p.isNullOrEmpty()) continue
            if (b.isNotEmpty()) b.append(ctx.getString(R.string.w_sep))
            b.append(p)
        }
        return b
    }

    /** W4 (R4-S1): a row's words in display order: [state] FIRST ("Group off", "Off", "Paused until …", "Skipping …",
     *  "Snoozed until …", series), then the group [tag] (TEXT colour on an on row, R4-N10), then the [rest] ("Work ·
     *  Weekdays"). The state comes first so it is never the part that gets cut. */
    class Parts(val state: String?, val tag: CharSequence?, val rest: CharSequence)

    /** [Parts] of a row: [withDays] = the days word is part of the text (no day letters); [withLabel] = false keeps only
     *  state + days (one-line rows with < 60 dp of room, R4-S1: tag and label give way first). */
    fun parts(ctx: Context, d: WidgetData, v: AlarmView, withDays: Boolean, withLabel: Boolean = true): Parts {
        val days = if (withDays) days(ctx, v) else null
        if (!withLabel) return Parts(state(ctx, d, v), null, days ?: "")
        return Parts(state(ctx, d, v), groupTag(ctx, v, daysShown = withDays), join(ctx, label(ctx, v), days))
    }

    /** Sub-line words of a row as one string, state first (W4, R4-S1): "Skipping tomorrow · Weekend · Work · Weekdays"
     *  (label always here in 2-line rows, R2-S11 c). The rows themselves use [parts] (tag in its own view). */
    fun sub(ctx: Context, d: WidgetData, v: AlarmView, withDays: Boolean): CharSequence {
        val p = parts(ctx, d, v, withDays)
        return join(ctx, p.state, p.tag, p.rest)
    }

    /** Spoken description of a switch: "6:45 AM alarm, Weekdays, on" / "…, off, Weekend group is off" (QA N28).
     *  0.2.0 F5 (QA E6): the time + day the row shows ([s]). */
    fun switchDesc(ctx: Context, v: AlarmView, s: DisplayRules.Shown = shown(v)): String = ctx.getString(R.string.w_sw_desc,
        timeFull(ctx, s), days(ctx, v, s),
        when {
            v.alarm.enabled && v.group?.enabled == false -> ctx.getString(R.string.w_state_grp_off, v.group.name)
            v.alarm.enabled -> ctx.getString(R.string.w_state_on)
            else -> ctx.getString(R.string.w_state_off)
        })

    /** F5 (QA E6): the time + day the row shows ([s]). */
    fun rowDesc(ctx: Context, v: AlarmView, s: DisplayRules.Shown = shown(v)): String = ctx.getString(R.string.w_row_desc,
        timeFull(ctx, s), label(ctx, v).ifEmpty { days(ctx, v, s) })

    /** W5 (R5-N4): an alarm row's TalkBack text with its FULL [state] ("6:45 AM alarm, Gym, Skipping tomorrow. Edit"),
     *  whatever shorter form the row draws; without a state, the plain [rowDesc]. F5: the time + day of [s]. */
    fun rowDesc(ctx: Context, v: AlarmView, state: String?, s: DisplayRules.Shown = shown(v)): String =
        if (state.isNullOrEmpty()) rowDesc(ctx, v, s)
        else ctx.getString(R.string.w_row_desc_state, timeFull(ctx, s),
            label(ctx, v).ifEmpty { days(ctx, v, s) }, state)

    fun appName(ctx: Context): String = ctx.getString(R.string.app_name)

    /** "Open Wakelu" / 「開啟晨曦時鐘」 (R2-M5). */
    fun openApp(ctx: Context): String = ctx.getString(R.string.w_open_desc, appName(ctx))
}
