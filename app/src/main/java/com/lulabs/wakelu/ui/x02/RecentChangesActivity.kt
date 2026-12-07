package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Settings › Recent changes (0.2, lane U draft; SPEC_0.2.md §7). The append-only change log, newest first, grouped by day
 * ("Today", "Yesterday", "Sun, Nov 8") in One UI cards. One row per entry:
 *   leading icon by action (refused / rejected = amber warning icon)
 *   title  what: "Added 6:45 AM", "Turned off 7:00 AM · Gym", "Refused: turn off 6:30 AM — needs your OK"
 *   sub    who · when: "You · 10:42 AM", "Restore · 10:42 AM", "A link · 9:03 AM", "Tasker · 7:15 AM"
 * Tap a row whose alarm still exists → its editor. Empty state when the log is empty. Read-only: no undo here in 0.2
 * (Changes.undoOf exists for 0.3 Link's notification Undo).
 */
class RecentChangesActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private var host: X02Host? = null
    private val listener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.x02_rc_title))
        setContentView(screen.root)
        host = X02Host.of(this)
    }

    override fun onResume() { super.onResume(); host?.addListener(listener); render() }
    override fun onPause() { host?.removeListener(listener); super.onPause() }

    private fun render() {
        val h = host
        if (h == null) { X02Ui.unavailable(screen); return }
        val y = screen.scroll.scrollY
        screen.content.removeAllViews()
        val zone = h.zone()
        val entries = try { h.changeLog(this).entries.asReversed() } catch (t: Throwable) { emptyList() }
        val store = try { h.store(this) } catch (t: Throwable) { null }
        val byUuid = store?.alarms?.filter { it.uuid.isNotEmpty() && !it.isTest }?.associateBy { it.uuid } ?: emptyMap()
        if (entries.isEmpty()) {
            screen.setSub(null)
            screen.content.addView(X02Ui.empty(this, getString(R.string.x02_rc_empty_title), getString(R.string.x02_rc_empty_body)),
                lp(MATCH, WRAP))
            return
        }
        screen.setSub(resources.getQuantityString(R.plurals.x02_rc_count, entries.size, entries.size))
        val today = LocalDate.now(zone)
        var day: LocalDate? = null
        var card: android.widget.LinearLayout? = null
        for (c in entries) {
            val d = Instant.ofEpochMilli(c.at).atZone(zone).toLocalDate()
            if (d != day || card == null) {
                day = d
                card = X02Ui.section(screen, dayTitle(d, today))
            }
            X02Ui.add(card, row(c, zone, byUuid[c.alarmUuid]?.id ?: 0L, today), insetStartDp = 60)
        }
        screen.content.addView(X02Ui.footnote(this, getString(R.string.x02_rc_note)), lp(MATCH, WRAP))
        screen.scroll.post { screen.scroll.scrollTo(0, y) }
    }

    private fun dayTitle(d: LocalDate, today: LocalDate): String = when (d) {
        today -> getString(R.string.fmt_today)
        today.minusDays(1) -> getString(R.string.x02_yesterday)
        else -> Fmt.dateLabel(this, d, today)
    }

    private fun row(c: Change, zone: ZoneId, alarmId: Long, today: LocalDate): Ui.Row {
        // HyperOS N-R2: days-off rows name what changed. RC8 QE6-S1: each date is one line-break unit (TextFit.keepTogether),
        // so a big font wraps 「休假日：新增11月23日 週一 至 11月25日 週三」 between the dates, never inside one
        val title = X02Fmt.what(this, c, today, com.lulabs.wakelu.ui.kit.TextFit::keepTogether)
        val sub = getString(R.string.x02_dot, X02Fmt.who(this, c.by), Fmt.timeFull(this, c.at, zone))
        val r = Ui.row(this, title, sub)
        com.lulabs.wakelu.ui.kit.TextFit.cap(r.title, 3)   // RC7 F-S5b-1 class
        if (title.indexOf('\u2060') >= 0) r.title.contentDescription = com.lulabs.wakelu.ui.kit.TextFit.plain(title)   // RC8: TalkBack text without the joiners
        val refused = c.status != ApplyStatus.APPLIED
        r.setLeading(ImageView(this).apply {
            setImageDrawable(Ui.icon(this@RecentChangesActivity, iconFor(c), if (refused) R.color.db_warn else R.color.db_text_2))
            Ui.quiet(this)
        })
        if (alarmId != 0L && c.action != ChangeAction.DELETE) {
            r.onClick { startActivity(Nav.edit(this, alarmId)) }
            Ui.a11yActions(r, click = getString(R.string.x02_rc_open_alarm))
        } else {
            r.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            r.isFocusable = true   // TalkBack reads the row as one item even when it isn't tappable
        }
        return r
    }

    private fun iconFor(c: Change): Int = if (c.status != ApplyStatus.APPLIED) R.drawable.ic_ui_status_warn else when (c.action) {
        ChangeAction.ADD -> R.drawable.ic_ui_add
        ChangeAction.ENABLE, ChangeAction.RESUME, ChangeAction.CANCEL_SKIP -> R.drawable.ic_ui_alarm_on
        ChangeAction.DISABLE -> R.drawable.ic_ui_alarm_off
        ChangeAction.SKIP_NEXT -> R.drawable.ic_ui_skip
        ChangeAction.PAUSE -> R.drawable.ic_ui_pause
        ChangeAction.DELETE -> R.drawable.ic_ui_delete
        ChangeAction.RESTORE -> R.drawable.x02_ic_restore
        ChangeAction.DAYS_OFF -> R.drawable.ic_edit_calendar
        ChangeAction.EDIT, ChangeAction.UNDO -> R.drawable.ic_ui_alarm
    }
}
