package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.daysoff.Holidays
import com.lulabs.wakelu.daysoff.byNextObserved
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.ui.edit.EditSheet
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.PickerTheme
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import java.time.LocalDate
import java.time.ZoneId

/*
 * Settings › Days off (0.2, lane U draft; SPEC_0.2.md §1). One UI page (CollapsingScreen) with:
 *   header  "Days off" + "Next day off: Thanksgiving · Thu, Nov 26" / "No days off set"
 *   card 1  US holidays switch (+ explanation); when on, a checklist of the 13 built-in holidays, each with its next
 *           observed date ("Fri, Jul 3 · for Sat, Jul 4" when the weekend rule moved it)
 *   card 2  Vacation & other days: one row per date / range (note, "3 days", delete), "Add days off" (sheet: Starts /
 *           Ends via the framework DatePickerDialog + optional note). Ended entries stay listed (dimmed note) for
 *           30 days, then hide (the calendar keeps them until Phase B prunes them; backup keeps them until then).
 *   card 3  Work this day anyway: dates that are never days off ("Thanksgiving · would be a day off"), add / delete
 *   card 4  "Alarms set to skip days off: 4" → list of those alarms with each one's next skip
 * Every change saves at once through X02Host.setDaysOff (no Save button, like One UI settings). Safety direction: removing
 * a day off only makes alarms ring, so deletes need no confirm.
 */
class DaysOffActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private var host: X02Host? = null
    private var cal = DaysOffCalendar()
    private val listener: () -> Unit = { reload() }

    private val zone: ZoneId get() = host?.zone() ?: ZoneId.systemDefault()
    private val today: LocalDate get() = LocalDate.now(zone)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.x02_do_title))
        setContentView(screen.root)
        host = X02Host.of(this)
    }

    override fun onResume() {
        super.onResume()
        host?.addListener(listener)
        reload()
    }

    override fun onPause() { host?.removeListener(listener); super.onPause() }

    private fun reload() {
        val h = host
        if (h == null) { X02Ui.unavailable(screen); return }
        cal = try { h.daysOff(this) } catch (t: Throwable) { DaysOffCalendar() }
        render()
    }

    /** Save [n] (optimistic: the screen shows it at once; a failed save puts the old one back and says so). */
    private fun save(n: DaysOffCalendar) {
        val old = cal
        if (n == old) return
        cal = n
        render()
        val ok = try { host?.setDaysOff(this, n) == true } catch (t: Throwable) { false }
        if (!ok) {
            cal = old; render()
            Toast.makeText(applicationContext, getString(R.string.x02_save_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun render() {
        val y = screen.scroll.scrollY
        val t = today
        screen.content.removeAllViews()
        val next = X02Fmt.nextOff(this, cal, t)
        // F7 (R6 N5): a range without a note has no reason word — 「下個休假日：11月9日 週一」, not 「…：休假 · 11月9日 週一」.
        val nextNote = next?.second
        screen.setSub(when {
            next == null -> getString(R.string.x02_do_none_set)
            nextNote == null -> getString(R.string.x02f7_do_next_day, X02Fmt.day(this, next.first, t))
            else -> getString(R.string.x02_do_next, nextNote, X02Fmt.day(this, next.first, t))
        })

        renderHolidays(t)
        renderRanges(t)
        renderWorkdays(t)
        renderAlarms(t)
        screen.scroll.post { screen.scroll.scrollTo(0, y) }
    }

    // ------------------------------------------------------------------ US holidays

    private fun renderHolidays(t: LocalDate) {
        val card = X02Ui.section(screen, getString(R.string.x02_do_sec_holidays))
        val (row, _) = X02Ui.switchRow(this, getString(R.string.x02_do_us), getString(R.string.x02_do_us_sub), cal.usHolidays) { on ->
            save(cal.copy(usHolidays = on))
        }
        card.addView(row, lp(MATCH, WRAP))
        if (!cal.usHolidays) return
        for (key in Holidays.byNextObserved(t)) {   // 1.0 FXB OBS-6: soonest first (was Holidays.ALL = calendar order)
            val name = X02Fmt.holidayName(this, key)
            val whenText = X02Fmt.holidayWhen(this, key, t)
            val (r, _) = X02Ui.checkRow(this, name, whenText, key in cal.holidays) { on ->
                save(cal.copy(holidays = if (on) cal.holidays + key else cal.holidays - key))
            }
            X02Ui.add(card, r, insetStartDp = 60)
        }
        screen.content.addView(X02Ui.footnote(this, getString(R.string.x02_do_us_note)), lp(MATCH, WRAP))
    }

    // ------------------------------------------------------------------ vacation & other days

    private fun renderRanges(t: LocalDate) {
        val card = X02Ui.section(screen, getString(R.string.x02_do_sec_ranges))
        val hideBefore = t.minusDays(HIDE_AFTER_DAYS)
        val shown = cal.ranges.withIndex().filter { !it.value.end.isBefore(hideBefore) }
            .sortedWith(compareBy({ it.value.start }, { it.value.end }))
        for ((idx, r) in shown) {
            val title = X02Fmt.range(this, r, t)
            val ended = r.end.isBefore(t)
            val parts = ArrayList<String>()
            if (r.note.isNotBlank()) parts.add(r.note.trim())
            parts.add(X02Fmt.dayCount(this, r))
            if (ended) parts.add(getString(R.string.x02_do_ended))
            val row = Ui.row(this, X02Fmt.rangeRow(this, r, t), parts.joinToString(getString(R.string.x02_sep)))   // R-S1
            com.lulabs.wakelu.ui.kit.TextFit.cap(row.sub, 2)   // RC7 F-S5b-1 class
            row.title.contentDescription = title   // RC7: TalkBack gets the date without rangeRow's joiners
            if (ended) row.title.setTextColor(Ui.color(this, R.color.db_text_off))
            row.setTrailing(X02Ui.deleteButton(this, getString(R.string.x10b_do_delete_off_a11y, title)) {
                save(cal.copy(ranges = cal.ranges.filterIndexed { i, _ -> i != idx }))
            })
            row.onClick { showRangeSheet(idx, r) }
            Ui.a11yActions(row, click = getString(R.string.x02_edit))
            X02Ui.add(card, row)
        }
        X02Ui.add(card, X02Ui.addRow(this, getString(R.string.x02_do_add_range)) { showRangeSheet(-1, null) })
        if (shown.isEmpty()) screen.content.addView(X02Ui.footnote(this, getString(R.string.x02_do_ranges_note)), lp(MATCH, WRAP))
    }

    /** Add (index -1) or edit a date / range: Starts, Ends (>= Starts), note. */
    private fun showRangeSheet(index: Int, cur: DayRange?) {
        val t = today
        var start = cur?.start ?: t
        var end = cur?.end ?: start
        val sheet = EditSheet(this, getString(if (cur == null) R.string.x02_do_add_range_title else R.string.x02_do_edit_range_title))
        val startRow = X02Ui.valueRow(this, getString(R.string.x02_do_starts), X02Fmt.day(this, start, t)) {}
        val endRow = X02Ui.valueRow(this, getString(R.string.x02_do_ends), X02Fmt.day(this, end, t)) {}
        startRow.setOnClickListener {
            pickDate(start, null) { d ->
                start = d
                if (end.isBefore(start)) end = start
                X02Ui.setValue(startRow, X02Fmt.day(this, start, t)); X02Ui.setValue(endRow, X02Fmt.day(this, end, t))
            }
        }
        endRow.setOnClickListener {
            pickDate(end, start) { d -> end = d; X02Ui.setValue(endRow, X02Fmt.day(this, end, t)) }
        }
        sheet.body.addView(startRow, lp(MATCH, WRAP))
        sheet.divider()
        sheet.body.addView(endRow, lp(MATCH, WRAP))
        sheet.caption(getString(R.string.x02_do_note))
        val note = X02Ui.field(this, getString(R.string.x02_do_note_hint), cur?.note ?: "", NOTE_MAX)
        sheet.body.addView(note, lp(MATCH, WRAP).margins(this, 24, 4, 24, 8))
        sheet.note(getString(R.string.x02_do_range_hint))
        sheet.button(getString(R.string.edit_cancel), R.color.db_text) { true }
        sheet.button(getString(if (cur == null) R.string.x02_add else R.string.edit_done)) {
            val r = DayRange(start, if (end.isBefore(start)) start else end, note.text?.toString()?.trim()?.take(NOTE_MAX).orEmpty())
            val list = if (index < 0) cal.ranges + r else cal.ranges.mapIndexed { i, x -> if (i == index) r else x }
            Haptics.confirm(sheet.body)
            save(cal.copy(ranges = list)); true
        }
        sheet.show()
    }

    // ------------------------------------------------------------------ work this day anyway

    private fun renderWorkdays(t: LocalDate) {
        val card = X02Ui.section(screen, getString(R.string.x02_do_sec_work))
        val shown = cal.workdays.filter { !it.isBefore(t.minusDays(HIDE_AFTER_DAYS)) }.sorted()
        for (d in shown) {
            val title = X02Fmt.day(this, d, t)
            val would = X02Fmt.offReason(this, cal, d, ignoreWorkday = true)
            val sub = if (would != null) getString(R.string.x02_do_work_overrides, would) else getString(R.string.x02_do_work_not_off)
            val row = Ui.row(this, X02Fmt.keepTogether(title), sub)   // R-S1: one date = one line-break unit
            com.lulabs.wakelu.ui.kit.TextFit.cap(row.sub, 2)
            row.title.contentDescription = title   // RC7: plain date for TalkBack (the shown title carries joiners)
            if (d.isBefore(t)) row.title.setTextColor(Ui.color(this, R.color.db_text_off))
            row.setTrailing(X02Ui.deleteButton(this, getString(R.string.x10b_do_delete_work_a11y, title)) {
                save(cal.copy(workdays = cal.workdays - d))
            })
            X02Ui.add(card, row)
        }
        X02Ui.add(card, X02Ui.addRow(this, getString(R.string.x02_do_add_work)) {
            pickDate(nextOffOrToday(t), t) { d -> save(cal.copy(workdays = cal.workdays + d)) }
        })
        screen.content.addView(X02Ui.footnote(this, getString(R.string.x02_do_work_note)), lp(MATCH, WRAP))
    }

    private fun nextOffOrToday(t: LocalDate): LocalDate = X02Fmt.nextOff(this, cal, t)?.first ?: t

    // ------------------------------------------------------------------ alarms that skip days off

    private fun renderAlarms(t: LocalDate) {
        val h = host ?: return
        // R5 N3: a one-off never skips days off (the engine ignores its flag), so a repeating alarm turned into a one-off
        // with skipDaysOff still true isn't counted or listed here.
        val alarms = try { h.store(this).alarms.filter { it.skipDaysOff && !it.oneOff && !it.isTest } } catch (e: Throwable) { emptyList() }
        val card = Ui.card(this)
        screen.content.addView(card, Ui.cardLp(this, 20))
        val row = Ui.row(this, getString(R.string.x02_do_alarms_count, alarms.size),
            getString(if (alarms.isEmpty()) R.string.x02_do_alarms_none else R.string.x02_do_alarms_sub))
        com.lulabs.wakelu.ui.kit.TextFit.cap(row.sub, 3)
        if (alarms.isNotEmpty()) {
            row.setTrailing(android.widget.ImageView(this).apply {
                setImageDrawable(Ui.icon(this@DaysOffActivity, R.drawable.ic_ui_chevron_right, R.color.db_text_2))
                Ui.quiet(this)
            })
            row.onClick { showAlarmList(alarms.sortedBy { it.hour * 60 + it.minute }, t) }
        }
        card.addView(row, lp(MATCH, WRAP))
    }

    private fun showAlarmList(list: List<com.lulabs.wakelu.engine.Alarm>, t: LocalDate) {
        val h = host ?: return
        val now = System.currentTimeMillis()
        val sheet = EditSheet(this, getString(R.string.x02_do_alarms_title))
        for (a in list) {
            val skip = try { h.nextDayOffSkip(this, a, now) } catch (e: Throwable) { null }
            val sub = if (skip == null) getString(R.string.x02_do_alarm_no_skip) else {
                val d = java.time.Instant.ofEpochMilli(skip).atZone(zone).toLocalDate()
                val why = X02Fmt.offNote(this, cal, d)   // F7 (R6 N5): no 「休假」 for a range without a note
                getString(R.string.x02_next_skip, if (why != null) getString(R.string.x02_dot, X02Fmt.day(this, d, t), why) else X02Fmt.day(this, d, t))
            }
            sheet.action(X02Fmt.alarm(this, a), if (a.enabled) sub else getString(R.string.x02_dot, sub, getString(R.string.x02_alarm_is_off))) {
                sheet.dismiss(); startActivity(Nav.edit(this, a.id))
            }
        }
        sheet.button(getString(R.string.x02_close)) { true }
        sheet.show()
    }

    // ------------------------------------------------------------------ date picker

    /** Framework DatePickerDialog in the app theme (One UI's on Samsung) + the picker colours (FXU M2, PickerTheme); [min] = earliest pickable date. */
    private fun pickDate(initial: LocalDate, min: LocalDate?, onPick: (LocalDate) -> Unit) {
        val d = DatePickerDialog(PickerTheme.wrap(this), { _, y, m, day -> onPick(LocalDate.of(y, m + 1, day)) },
            initial.year, initial.monthValue - 1, initial.dayOfMonth)
        if (min != null) d.datePicker.minDate = min.atStartOfDay(zone).toInstant().toEpochMilli()
        d.show()
    }

    private companion object {
        const val NOTE_MAX = 40
        /** Ended entries stay visible this many days (SPEC §1: "Past entries auto-hide after 30 days"). */
        const val HIDE_AFTER_DAYS = 30L
    }
}
