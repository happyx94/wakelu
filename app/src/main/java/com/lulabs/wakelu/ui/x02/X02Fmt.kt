package com.lulabs.wakelu.ui.x02

import android.content.Context
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.DecodeError
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.backup.RestoreReport
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.daysoff.Holidays
import com.lulabs.wakelu.daysoff.nextObserved
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * Text for the 0.2 screens (lane U). Strings: res/values/strings_02.xml + values-zh-rTW/strings_02.xml (x02_ prefix).
 * Reuses Fmt / EditFormat for times and dates so 0.2 reads exactly like 0.1 ("6:45 AM" / "上午 6:45", "Thu, Nov 26" /
 * "11月26日 週四").
 */
object X02Fmt {

    // ------------------------------------------------------------------ holidays + days off

    /** Display name of a built-in holiday key (Holidays.kt). Unknown keys show as-is (never crash on a newer backup). */
    fun holidayName(ctx: Context, key: String): String = when (key) {
        Holidays.NEW_YEAR -> ctx.getString(R.string.x02_hol_new_year)
        Holidays.MLK -> ctx.getString(R.string.x02_hol_mlk)
        Holidays.PRESIDENTS -> ctx.getString(R.string.x02_hol_presidents)
        Holidays.MEMORIAL -> ctx.getString(R.string.x02_hol_memorial)
        Holidays.JUNETEENTH -> ctx.getString(R.string.x02_hol_juneteenth)
        Holidays.INDEPENDENCE -> ctx.getString(R.string.x02_hol_independence)
        Holidays.LABOR -> ctx.getString(R.string.x02_hol_labor)
        Holidays.COLUMBUS -> ctx.getString(R.string.x02_hol_columbus)
        Holidays.VETERANS -> ctx.getString(R.string.x02_hol_veterans)
        Holidays.THANKSGIVING -> ctx.getString(R.string.x02_hol_thanksgiving)
        Holidays.THANKSGIVING_FRIDAY -> ctx.getString(R.string.x02_hol_thanksgiving_friday)
        Holidays.CHRISTMAS_EVE -> ctx.getString(R.string.x02_hol_christmas_eve)
        Holidays.CHRISTMAS -> ctx.getString(R.string.x02_hol_christmas)
        else -> key
    }

    /** "Thu, Nov 26" / "11月26日 週四" (year added when it isn't this year). */
    fun day(ctx: Context, d: LocalDate, today: LocalDate): String = EditFormat.dateText(ctx, d, today)

    /** "Thu, Nov 26" for one day, "Mon, Dec 22 – Fri, Jan 2" for a range (years per [rangeYears]). */
    fun range(ctx: Context, r: DayRange, today: LocalDate): String = range(ctx, r, today) { it }

    private fun range(ctx: Context, r: DayRange, today: LocalDate, unit: (String) -> String): String {
        if (r.start == r.end) return unit(day(ctx, r.start, today))
        val y = rangeYears(r.start, r.end, today)
        // EditFormat.dateText adds the year exactly when the date's year differs from its "today" argument
        return ctx.getString(R.string.x02_range, unit(day(ctx, r.start, if (y[0]) LocalDate.MIN else r.start)),
            unit(day(ctx, r.end, if (y[1]) LocalDate.MIN else r.end)))
    }

    /** 1.0 QE-V-R R-S1: the days-off row title. Each date is one unbreakable unit, so a long range wraps only at
     *  " 至 " / " – " (it split 「週|三」 and left a lone 「三」 on line 2). Display only: a11y labels keep [range]. */
    fun rangeRow(ctx: Context, r: DayRange, today: LocalDate): String = range(ctx, r, today, ::keepTogether)

    /** [s] as one line-break unit: spaces become no-break spaces and a WORD JOINER (U+2060, zero width, ignored by
     *  TalkBack) sits between characters, since CJK text may otherwise break between any two characters. A unit wider
     *  than the whole line still breaks (the line breaker's last resort), so nothing is ever cut off. */
    fun keepTogether(s: String): String = com.lulabs.wakelu.ui.kit.TextFit.keepTogether(s)   // RC7: shared with the alarms header

    /** 1.0 FXU N10 (UX_10): which ends of a days-off range show their year: [start, end]. The end shows it when it isn't
     *  this year; the start only when it is neither this year nor the end's year ("Mon, Jan 4 – Fri, Jan 8, 2027", not
     *  the year twice, which wrapped to an orphan "2027" line). */
    fun rangeYears(start: LocalDate, end: LocalDate, today: LocalDate): BooleanArray =
        booleanArrayOf(start.year != today.year && start.year != end.year, end.year != today.year)

    fun dayCount(ctx: Context, r: DayRange): String {
        val n = (ChronoUnit.DAYS.between(r.start, r.end) + 1).coerceIn(1L, 100_000L).toInt()
        return ctx.resources.getQuantityString(R.plurals.x02_days, n, n)
    }

    /** Next observed date of holiday [key] on or after [today] (this year's or next year's), with the actual date when
     *  the observed day moved (weekend rule). null = unknown (stub rules / unknown key). */
    fun nextHoliday(key: String, today: LocalDate): Pair<LocalDate, LocalDate?>? {
        val o = Holidays.nextObserved(key, today) ?: return null
        // The real date is within 3 days of the observed one; New Year's Day can be observed on Dec 31 of the year before.
        val a = listOf(o.year, o.year + 1).mapNotNull { Holidays.actual(key, it) }
            .firstOrNull { Math.abs(ChronoUnit.DAYS.between(o, it)) <= 3 }
        return Pair(o, a)
    }

    /** "Thu, Nov 26" or, when the day off moved, "Fri, Jul 3 (observed for Sat, Jul 4)" / 「7月3日 週五（7月4日 週六的補假）」.
     *  HyperOS N-R1: the holiday's own date is written relative to the observed one, so the year isn't repeated when both
     *  are in the same year (it still shows when they differ: New Year's Day observed on Dec 31). */
    fun holidayWhen(ctx: Context, key: String, today: LocalDate): String? {
        val (o, a) = nextHoliday(key, today) ?: return null
        return if (a != null && a != o) ctx.getString(R.string.x02_do_hol_observed, day(ctx, o, today), day(ctx, a, o))
        else day(ctx, o, today)
    }

    /** Why [d] is a day off, for notes: the holiday's name, the range's note, or "Vacation". [ignoreWorkday] = explain
     *  what a "work this day anyway" date overrides. */
    fun offReason(ctx: Context, cal: DaysOffCalendar, d: LocalDate, ignoreWorkday: Boolean = false): String? =
        reasonOf(ctx, cal, d, ignoreWorkday, generic = true)

    /** 0.2.0 fix lane F7 (R6 N5): why [d] is a day off as a NOTE beside a "day off" line — the holiday's name or the
     *  range's own note; null for a range without a note, where "Vacation" / 「休假」 would only repeat the line's own
     *  "day off" / 休假日 (「下個休假日：11月9日 週一」, 「下次略過：11月9日 週一」). [offReason] keeps the word where
     *  the reason stands alone (a "work this day anyway" row). */
    fun offNote(ctx: Context, cal: DaysOffCalendar, d: LocalDate): String? = reasonOf(ctx, cal, d, false, generic = false)

    private fun reasonOf(ctx: Context, cal: DaysOffCalendar, d: LocalDate, ignoreWorkday: Boolean, generic: Boolean): String? {
        val c = if (ignoreWorkday && d in cal.workdays) cal.copy(workdays = cal.workdays - d) else cal
        val r = c.reason(d) ?: return null
        if (r.startsWith("range:")) {
            val i = r.substring(6).toIntOrNull()
            val note = if (i != null) c.ranges.getOrNull(i)?.note?.trim().orEmpty() else ""
            return if (note.isNotEmpty()) note else if (generic) ctx.getString(R.string.x02_do_vacation) else null
        }
        return holidayName(ctx, r)
    }

    /** The next day off from [today] (looks ahead [days]): date + its note ([offNote]: null for a range without a
     *  note, F7 R6 N5), or null. */
    fun nextOff(ctx: Context, cal: DaysOffCalendar, today: LocalDate, days: Int = 400): Pair<LocalDate, String?>? {
        var d = today
        repeat(days) {
            if (cal.isOff(d)) return Pair(d, offNote(ctx, cal, d))
            d = d.plusDays(1)
        }
        return null
    }

    // ------------------------------------------------------------------ alarms

    /** "6:45 AM · Gym" / "上午 6:45 · 健身" (no label: just the time). */
    fun alarm(ctx: Context, a: Alarm?): String {
        if (a == null) return ctx.getString(R.string.x02_an_alarm)
        return alarm(ctx, a.hour, a.minute, a.label)
    }

    fun alarm(ctx: Context, hour: Int, minute: Int, label: String): String {
        val t = Fmt.timeFull(ctx, hour, minute)
        val l = label.trim()
        return if (l.isEmpty()) t else ctx.getString(R.string.x02_dot, t, l)
    }

    /** 0.2.0 fix lane F7 (R6 S2 / F5 open point c): an object right after a verb. The zh templates have no word space
     *  there (「關閉%1$s」: 「關閉一個鬧鐘」, 「關閉上午 6:45 · 健身」); an object that starts with Latin text (a 24 h time
     *  「07:00」, a label "Gym") keeps the one space Taiwan usage puts between Chinese and Latin text (「關閉 07:00」),
     *  mirroring F5's LinkFeedback.titleWho. F15 (emulator QA Z-1, R6-delta S1): a zh date or count whose digits run
     *  straight into Chinese sits tight like any Chinese word (「休假日：新增11月16日 週一」, not 「…新增 11月16日 週一」).
     *  The rule is [objText]. Not zh: unchanged (the EN templates have their spaces). */
    fun obj(ctx: Context, s: String): String = objText(s, ctx.resources.configuration.locales[0].language == "zh")

    /** Pure core of [obj] (App2Test groups f7-zh-space, f15-zh-obj). Not [zh]: [s] unchanged. In [zh], " " + [s] only
     *  when [s] starts with Latin text, i.e. when its first character is
     *  - an ASCII letter ("Gym", "Wi-Fi", "QA13-A" → 「關閉 Gym」), or
     *  - an ASCII digit whose leading digit run is NOT followed directly by a CJK character (U+2E80 and up: Han, kana,
     *    full-width forms): a clock time "22:00" / "6:45" (digits then ':'), a number then a space "3 小時", a decimal
     *    "1.5", a bare number "22" → 「略過 22:00」.
     *  No space when the leading digits run straight into CJK, a zh date or count (「11月16日 週一」, 「2027年1月1日」,
     *  「3天」): dates and day words sit tight (F15 Z-1). Anything else is [s] as is: Chinese first (「上午 6:45」,
     *  「一個鬧鐘」, 「下午10點」), a leading space (never doubled), "". Compared with F7's rule only the digits-into-CJK
     *  case changed. */
    fun objText(s: String, zh: Boolean): String {
        val first = s.firstOrNull() ?: return s
        if (!zh || first.code >= 0x80 || !first.isLetterOrDigit()) return s
        if (first.isLetter()) return " $s"
        // F15 Z-1: the character the leading digit run runs into (RC8: TextFit.keepTogether's zero-width joiners skipped,
        // so a joined zh date (digits with U+2060 between them, then 月) still sits tight)
        val afterDigits = s.firstOrNull { it !in '0'..'9' && it != '\u2060' }
        return if (afterDigits != null && afterDigits.code >= 0x2E80) s else " $s"
    }

    /** 0.2.0 fix lane F17 (x02_req_pause_until 「暫停%1$s至%2$s」): the mirror of [obj] for a phrase that a Chinese word
     *  FOLLOWS. In zh, [s] + " " only when [s] ends in Latin text — an ASCII letter or digit ("07:00 · Gym" →
     *  「暫停 07:00 · Gym 至11月20日 週五」, "上午 6:45" → 「暫停上午 6:45 至…」); a phrase that ends in Chinese sits tight
     *  (「暫停上午 6:45 · 健身至11月20日 週五」, 「暫停一個鬧鐘至11月20日 週五」). Pure core: [objEndText]. Not zh: unchanged. */
    fun objEnd(ctx: Context, s: String): String = objEndText(s, ctx.resources.configuration.locales[0].language == "zh")

    /** Pure core of [objEnd] (App2Test group f17-zh). */
    fun objEndText(s: String, zh: Boolean): String {
        val last = s.lastOrNull() ?: return s
        return if (zh && last.code < 0x80 && last.isLetterOrDigit()) "$s " else s
    }

    /** "Every 10 min × 3" / "Every 3 h until 7:00 AM" / "Off" — the editor row value and the quick-add preview.
     *  [a11y] (F4, QA N1): spoken form — a non-whole interval reads "3 h 30 min" ([interval]) instead of "3.5 h". */
    fun repeatWithin(ctx: Context, hour: Int, minute: Int, s: Series?, a11y: Boolean = false): String {
        if (s == null) return ctx.getString(R.string.edit_off)
        if (s.style != Series.HOURLY) return ctx.getString(R.string.edit_series_value, s.intervalMin, s.count)
        val end = (hour * 60 + minute + s.intervalMin * s.count) % 1440
        // 0.4 lane-C2:zh1 (NIT-zh-1): zh 「每%1$s至%2$s」 is tight; obj / objEnd keep the one space before digits or a
        // 24 h time (「每 3 小時至上午 10:00」, 「每 3 小時至 18:50」). Outside zh both are no-ops (EN unchanged).
        return ctx.getString(R.string.x02_hourly_value,
            obj(ctx, objEnd(ctx, if (a11y) interval(ctx, s.intervalMin) else hours(ctx, s.intervalMin))),
            obj(ctx, Fmt.timeFull(ctx, end / 60, end % 60)))
    }

    /** "3 h" / "1.5 h" ("3 小時" / "1.5 小時"). */
    fun hours(ctx: Context, minutes: Int): String {
        val h = minutes / 60; val half = minutes % 60 >= 30
        val num = if (half) "$h.5" else "$h"
        return ctx.getString(R.string.x02_hours_short, num)
    }

    /** F4 (emulator QA N1): (hours, minutes) of an every-N-hours interval — 180 → (3, 0), 210 → (3, 30). Pure. */
    fun hoursParts(minutes: Int): Pair<Int, Int> = Pair(minutes / 60, minutes % 60)

    /** F4 (QA N1): "3 h" / "3 h 30 min" ("3 小時" / "3 小時 30 分鐘") — an HOURLY interval in the editor header and in
     *  accessibility text (never "every 180 min"). */
    fun interval(ctx: Context, minutes: Int): String {
        val (h, m) = hoursParts(minutes)
        return if (m == 0) ctx.getString(R.string.x02_hours_short, "$h") else ctx.getString(R.string.x02f4_hours_min, h, m)
    }

    /** F4 (QA N1): an Every-N-hours (HOURLY) series is described in hours; a "then every N min" (REPEAT) one in minutes. */
    fun speaksHours(s: Series?): Boolean = s?.style == Series.HOURLY

    // ------------------------------------------------------------------ who / what (change log, confirm screen)

    /** "You", "Restore", "A link", another app's label, or an agent's name. */
    fun who(ctx: Context, by: String): String = when {
        by == "user" || by.isBlank() -> ctx.getString(R.string.x02_who_you)
        by == "restore" -> ctx.getString(R.string.x02_who_restore)
        by == "deeplink" -> ctx.getString(R.string.x02_who_link)
        by.startsWith("app:") -> appLabel(ctx, by.substring(4))
        by.startsWith("agent:") -> by.substring(6).trim().take(40).ifEmpty { ctx.getString(R.string.x02_who_agent) }
        else -> by.take(40)
    }

    /** Another app's label (an app that sent us an intent is visible to us on API 30+); falls back to its package. */
    @Suppress("DEPRECATION")   // the flags-object overload is API 33+; minSdk is 31
    fun appLabel(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    } catch (e: Exception) { pkg }

    /** A log row's headline: "Added 6:45 AM", "Turned off 7:00 AM · Gym", "Refused: turn off 6:30 AM — needs your OK".
     *  [today] = for dates in days-off rows (year only when it isn't [today]'s). [unit] wraps each days-off date (1.0
     *  QE6-S1, RC8: Recent changes passes TextFit.keepTogether so a big font breaks 「…新增11月23日 週一 至 11月25日 週三」
     *  only between the dates, never inside one, like the Days off rows (R-S1) and the alarms header (F-S5b-3)). */
    fun what(ctx: Context, c: Change, today: LocalDate = LocalDate.now(), unit: (String) -> String = { it }): String {
        val a = c.after ?: c.before
        if (c.status != ApplyStatus.APPLIED) {
            val req = request(ctx, c, today, unit)
            return when (c.status) {
                ApplyStatus.NEEDS_APPROVAL -> ctx.getString(R.string.x02_log_needs_ok, req)
                ApplyStatus.REJECTED -> ctx.getString(R.string.x02_log_rejected, req)
                else -> ctx.getString(R.string.x02_log_duplicate, req)
            }
        }
        return when (c.action) {
            ChangeAction.ADD -> ctx.getString(R.string.x02_log_add, obj(ctx, alarm(ctx, a)))
            ChangeAction.EDIT -> {
                val b = c.before; val n = c.after
                if (b != null && n != null && (b.hour != n.hour || b.minute != n.minute))
                    ctx.getString(R.string.x02_log_edit_time, obj(ctx, Fmt.timeFull(ctx, b.hour, b.minute)), alarm(ctx, n))
                else ctx.getString(R.string.x02_log_edit, obj(ctx, alarm(ctx, a)))
            }
            ChangeAction.ENABLE -> ctx.getString(R.string.x02_log_enable, obj(ctx, alarm(ctx, a)))
            ChangeAction.DISABLE -> ctx.getString(R.string.x02_log_disable, obj(ctx, alarm(ctx, a)))
            ChangeAction.SKIP_NEXT -> ctx.getString(R.string.x02_log_skip, obj(ctx, alarm(ctx, a)))
            ChangeAction.CANCEL_SKIP -> ctx.getString(R.string.x02_log_cancel_skip, obj(ctx, alarm(ctx, a)))
            ChangeAction.PAUSE -> {
                val until = pauseUntilOf(c)   // 1.0 FXB OBS-3: also the request's date when the entry has no after
                if (until != null) ctx.getString(R.string.x02_log_pause_until, obj(ctx, alarm(ctx, a)), Fmt.dateShort(ctx, until))
                else ctx.getString(R.string.x02_log_pause, obj(ctx, alarm(ctx, a)))
            }
            ChangeAction.RESUME -> ctx.getString(R.string.x02_log_resume, obj(ctx, alarm(ctx, a)))
            ChangeAction.DELETE -> ctx.getString(R.string.x02_log_delete, obj(ctx, alarm(ctx, c.before ?: a)))
            ChangeAction.DAYS_OFF -> daysOffWhat(ctx, c, today, unit)
            ChangeAction.RESTORE -> ctx.getString(R.string.x02_log_restore)
            ChangeAction.UNDO -> if (a != null) ctx.getString(R.string.x02_log_undo_alarm, obj(ctx, alarm(ctx, a))) else ctx.getString(R.string.x02_log_undo)
        }
    }

    /** HyperOS N-R2: a days-off row says what changed — "Days off: added Mon, Nov 9", "Days off: US holidays on",
     *  "Days off: removed Martin Luther King Jr. Day", "Days off: work Mon, Nov 9 anyway". Unknown / old bare entries keep
     *  "Changed days off". */
    private fun daysOffWhat(ctx: Context, c: Change, today: LocalDate, unit: (String) -> String): String =
        when (val d = DaysOffLog.detail(c)) {
            is DaysOffLog.Detail.Range -> {
                val r = range(ctx, d.range, today, unit)
                val note = d.range.note.trim()
                ctx.getString(if (d.add) R.string.x02f_log_do_add else R.string.x02f_log_do_remove,
                    obj(ctx, if (note.isNotEmpty()) ctx.getString(R.string.x02_dot, r, note) else r))
            }
            is DaysOffLog.Detail.UsHolidays -> ctx.getString(if (d.on) R.string.x02f_log_do_us_on else R.string.x02f_log_do_us_off)
            is DaysOffLog.Detail.Holiday ->
                ctx.getString(if (d.on) R.string.x02f_log_do_add else R.string.x02f_log_do_remove, obj(ctx, holidayName(ctx, d.key)))
            is DaysOffLog.Detail.Workday ->
                ctx.getString(if (d.add) R.string.x02f_log_do_work_add else R.string.x02f_log_do_work_remove, obj(ctx, unit(day(ctx, d.date, today))))   // F17
            null -> ctx.getString(R.string.x02_log_days_off)
        }

    /** 1.0 lane FXB (OBS-3, QA-EMU-vc14): the day a logged PAUSE entry pauses until — the alarm's resulting pausedUntil,
     *  else the request's own date (a refused / rejected / waiting request may carry no [Change.after]). null = not
     *  known (old entries): only then the short "Paused …" / "pause …" forms are used. Pure (JVM-tested in test/c2). */
    fun pauseUntilOf(c: Change): LocalDate? =
        if (c.action != ChangeAction.PAUSE) null
        else c.after?.pausedUntil ?: (c.request as? ExternalChange.PauseUntil)?.until

    /** Verb phrase of a logged request ("turn off 6:30 AM · Gym"), used inside the refused / rejected lines. */
    private fun request(ctx: Context, c: Change, today: LocalDate, unit: (String) -> String): String {
        val a = obj(ctx, alarm(ctx, c.before ?: c.after))   // F7 (R6 S2): the object of 「關閉%1$s」-style templates
        return when (c.action) {
            ChangeAction.ADD -> ctx.getString(R.string.x02_req_add, obj(ctx, alarm(ctx, c.after ?: c.before)))
            ChangeAction.EDIT -> ctx.getString(R.string.x02_req_edit, a)
            ChangeAction.ENABLE -> ctx.getString(R.string.x02_req_enable, a)
            ChangeAction.DISABLE -> ctx.getString(R.string.x02_req_disable, a)
            ChangeAction.SKIP_NEXT -> if ((c.before ?: c.after) == null) ctx.getString(R.string.x02f4_req_skip_any)
                else ctx.getString(R.string.x02_req_skip, a)
            ChangeAction.CANCEL_SKIP -> ctx.getString(R.string.x02_req_cancel_skip, a)
            ChangeAction.PAUSE -> {   // 1.0 FXB OBS-3: never a bare "pause" when the day is known — say until when
                val u = pauseUntilOf(c)
                if (u == null) ctx.getString(R.string.x02_req_pause, a)
                else ctx.getString(R.string.x02_req_pause_until, objEnd(ctx, a), obj(ctx, day(ctx, u, today)))   // as below (F17)
            }
            ChangeAction.RESUME -> ctx.getString(R.string.x02_req_resume, a)
            ChangeAction.DELETE -> ctx.getString(R.string.x02_req_delete, a)
            ChangeAction.DAYS_OFF -> when (val q = c.request) {   // HyperOS N-R2: name the range of a refused request too
                is ExternalChange.DaysOffAdd -> ctx.getString(R.string.x02_req_days_off_add, range(ctx, q.range, today, unit))
                is ExternalChange.DaysOffRemove -> ctx.getString(R.string.x02_req_days_off_remove, range(ctx, q.range, today, unit))
                else -> ctx.getString(R.string.x02_req_days_off)
            }
            ChangeAction.RESTORE -> ctx.getString(R.string.x02_req_restore)
            ChangeAction.UNDO -> ctx.getString(R.string.x02_req_undo)
        }
    }

    /** Verb phrase of a pending external change ("turn off 6:30 AM · Gym", "mark Mon, Dec 22 – Fri, Jan 2 as days off").
     *  [target] = the stored alarm the change names (by uuid), null for Add / days-off changes or an unknown uuid
     *  ("an alarm", F4 N2: mid-sentence form). [zone] = the engine zone (an add's dateless one-off day). */
    fun request(ctx: Context, ch: ExternalChange, target: Alarm?, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String {
        val a = obj(ctx, alarm(ctx, target))   // F7 (R6 S2): the object of 「關閉%1$s」-style templates
        return when (ch) {
            // R5c SHOULD-3: a link's Add always comes here first — show its days too ("add 3:00 AM · Every day").
            // F4 (emulator QA E4): a one-off shows the day it asks for — its own date as given (date=2020-01-01 →
            // "Wed, Jan 1, 2020", never "Tomorrow"), else the day of its next h:mm; a repeating one shows its days.
            is ExternalChange.Add -> {
                val s = ch.spec
                val day = LinkFeedback.addDay(s.hour, s.minute, s.days, s.date, System.currentTimeMillis(), zone)
                val whenText = if (day != null) Fmt.dateLabel(ctx, day, today)
                    else Fmt.repeatSummary(ctx, Alarm(id = 0, hour = s.hour, minute = s.minute, days = s.days, date = s.date), null, zone)
                ctx.getString(R.string.x02_req_add, obj(ctx, ctx.getString(R.string.x02_dot, alarm(ctx, s.hour, s.minute, s.label), whenText)))
            }
            is ExternalChange.Edit -> ctx.getString(R.string.x02_req_edit, a)
            is ExternalChange.SetEnabled -> ctx.getString(if (ch.enabled) R.string.x02_req_enable else R.string.x02_req_disable, a)
            is ExternalChange.SkipNext -> if (target == null) ctx.getString(R.string.x02f4_req_skip_any) else ctx.getString(R.string.x02_req_skip, a)
            is ExternalChange.CancelSkip -> ctx.getString(R.string.x02_req_cancel_skip, a)
            is ExternalChange.PauseUntil -> {
                val u = ch.until
                if (u == null) ctx.getString(R.string.x02_req_resume, a)
                else ctx.getString(R.string.x02_req_pause_until, objEnd(ctx, a), obj(ctx, day(ctx, u, today)))   // F17: no space around 至 but at Latin
            }
            is ExternalChange.Delete -> ctx.getString(R.string.x02_req_delete, a)
            is ExternalChange.DaysOffAdd -> ctx.getString(R.string.x02_req_days_off_add, range(ctx, ch.range, today))
            is ExternalChange.DaysOffRemove -> ctx.getString(R.string.x02_req_days_off_remove, range(ctx, ch.range, today))
        }
    }

    /** The uuid an external change targets ("" for Add / days-off changes). */
    fun targetUuid(ch: ExternalChange): String = when (ch) {
        is ExternalChange.Edit -> ch.uuid
        is ExternalChange.SetEnabled -> ch.uuid
        is ExternalChange.SkipNext -> ch.uuid
        is ExternalChange.CancelSkip -> ch.uuid
        is ExternalChange.PauseUntil -> ch.uuid
        is ExternalChange.Delete -> ch.uuid
        else -> ""
    }

    /** True for changes that can stop or move a ring (the confirm screen then says "nothing changes if you don't allow"). */
    fun canSilence(ch: ExternalChange): Boolean = when (ch) {
        is ExternalChange.SetEnabled -> !ch.enabled
        is ExternalChange.SkipNext, is ExternalChange.Delete, is ExternalChange.Edit, is ExternalChange.DaysOffAdd -> true
        is ExternalChange.PauseUntil -> ch.until != null
        else -> false
    }

    // ------------------------------------------------------------------ backup

    fun decodeError(ctx: Context, e: DecodeError): String = ctx.getString(when (e) {
        DecodeError.EMPTY -> R.string.x02_bk_err_empty
        DecodeError.TOO_BIG -> R.string.x02_bk_err_too_big
        DecodeError.NOT_JSON, DecodeError.NOT_WAKELU -> R.string.x02_bk_err_not_backup
        DecodeError.TOO_NEW -> R.string.x02_bk_err_too_new
        DecodeError.BROKEN -> R.string.x02_bk_err_broken
    })

    /** "Restored: 12 alarms added, 5 removed, days off restored." */
    fun restoreResult(ctx: Context, r: RestoreReport): String {
        val res = ctx.resources
        val parts = ArrayList<String>()
        parts.add(res.getQuantityString(R.plurals.x02_bk_res_added, r.added, r.added))
        if (r.removed > 0) parts.add(res.getQuantityString(R.plurals.x02_bk_res_removed, r.removed, r.removed))
        if (r.keptExisting > 0) parts.add(res.getQuantityString(R.plurals.x02_bk_res_kept, r.keptExisting, r.keptExisting))
        if (r.restoredOff > 0) parts.add(res.getQuantityString(R.plurals.x02_bk_res_off, r.restoredOff, r.restoredOff))
        if (r.daysOffRestored) parts.add(ctx.getString(R.string.x02_bk_res_days_off))
        if (r.settingsRestored) parts.add(ctx.getString(R.string.x02_bk_res_settings))
        return ctx.getString(R.string.x02_bk_result, parts.joinToString(ctx.getString(R.string.fmt_list_sep)))
    }
}
