package com.lulabs.wakelu.ui

import android.content.Intent
import android.view.View
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.DeepLinkActivity
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02HostImpl
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.ui.x02.QuickAddPanel
import java.time.LocalDate

/*
 * 0.2 (lane A): quick add on the Alarm tab (ui.md wiring item 4) + the editor preset for "Edit" from quick add.
 * The panel never writes; Save creates the alarm through the normal path (AlarmRepo.save, by = "user": stamped,
 * logged, re-armed). A draft that would never ring is not saved silently: the editor opens instead.
 */
internal object X02Main {
    private const val X_DAYS = "com.lulabs.wakelu.extra.X02_DAYS"
    private const val X_DATE = "com.lulabs.wakelu.extra.X02_DATE"          // epoch day, Long.MIN_VALUE = none
    private const val X_LABEL = "com.lulabs.wakelu.extra.X02_LABEL"
    private const val X_SER_I = "com.lulabs.wakelu.extra.X02_SERIES_INTERVAL"
    private const val X_SER_N = "com.lulabs.wakelu.extra.X02_SERIES_COUNT"
    private const val X_SER_S = "com.lulabs.wakelu.extra.X02_SERIES_STYLE"
    private const val X_SKIP = "com.lulabs.wakelu.extra.X02_SKIP_DAYS_OFF"  // -1 default, 0 off, 1 on

    /** The alarm a quick-add [d] stands for, with the owner's defaults and the days-off default (SPEC §3). */
    fun alarmOf(d: Draft, st: AppSettings): Alarm = Alarm(id = 0, hour = d.hour, minute = d.minute, days = d.days,
        date = if (d.days == 0) d.date else null, enabled = true, label = d.label.trim().take(40), series = d.series,
        sound = st.defaultSound, volume = st.defaultVolume.coerceIn(0, 100), vibrate = st.defaultVibrate,
        snoozeMin = st.defaultSnoozeMin.coerceAtLeast(0), snoozeMax = st.defaultSnoozeMax,
        gradualSec = st.defaultGradualSec.coerceAtLeast(0),
        skipDaysOff = d.days != 0 && (d.skipDaysOff ?: X02Data.skipDaysOffDefault(d.days, d.series)))

    /** Builds the panel for [act]'s Alarm tab (caller adds it under the header). */
    fun panel(act: MainActivity): QuickAddPanel {
        val p = QuickAddPanel(act)
        p.zone = AlarmScheduler.zone()
        p.ringAt = { d ->
            X02HostImpl.previewRing(act, alarmOf(d, Store.read(act).settings), System.currentTimeMillis())?.at
        }
        p.onSave = { d -> save(act, p, d) }
        p.onTimer = { len, name -> com.lulabs.wakelu.clocks.rt.QuickTimerUi.start(act, p, len, name) }   // 0.4 lane-A2:onTimer
        // Fix lane F2 (BUG E2): the editor opened from quick add reports a saved alarm back (EditAlarmActivity.save sets
        // RESULT_OK) and MainActivity.onActivityResult clears the field + preview, as a direct Save does; Cancel /
        // Discard / Back come back RESULT_CANCELED and the typed text stays so the user can adjust it.
        p.onEdit = { d, _ -> openEditor(act, if (d == null) Nav.edit(act) else editIntent(act, d)) }
        return p
    }

    /** Fix lane F2 (BUG E2): every editor quick add opens (Edit details, Open the editor, a draft that would never ring)
     *  is started for a result, so only a real Save clears the field (X02EditRules.clearQuickAddAfterEditor). */
    private fun openEditor(act: MainActivity, i: Intent) =
        act.startActivityForResult(i, com.lulabs.wakelu.ui.edit.X02EditRules.REQ_QUICK_EDIT)

    private fun save(act: MainActivity, p: QuickAddPanel, d: Draft) {
        val st = Store.read(act).settings
        val a = alarmOf(d, st)
        val now = System.currentTimeMillis()
        val at = X02HostImpl.previewRing(act, a, now)?.at   // facade: off = d.daysOff
        if (at == null) {   // would never ring (past date, all days off…): let the owner fix it in the editor
            Toast.makeText(act, act.getString(R.string.edit_wont_ring), Toast.LENGTH_LONG).show()
            openEditor(act, editIntent(act, d)); return
        }
        val saved = runCatching { AlarmRepo.save(act, a) }.getOrNull()
        if (saved == null) { Toast.makeText(act, act.getString(R.string.edit_save_failed), Toast.LENGTH_LONG).show(); return }
        p.clear()
        val next = runCatching { AlarmRepo.views(act, now).firstOrNull { it.alarm.id == saved.id }?.next }.getOrNull()
        val msg = if (next != null) act.getString(R.string.edit_toast_set, EditFormat.duration(act, next.at - now))
        else act.getString(R.string.edit_toast_saved)
        Toast.makeText(act, msg, if (next == null) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        act.pendingHighlight = saved.id
    }

    /** "Edit" from quick add: a NEW alarm in the editor, preset from the draft (nothing saved yet). */
    fun editIntent(act: MainActivity, d: Draft): Intent = Nav.edit(act, hour = d.hour, minute = d.minute)
        .putExtra(X_DAYS, d.days).putExtra(X_DATE, d.date?.toEpochDay() ?: Long.MIN_VALUE).putExtra(X_LABEL, d.label)
        .putExtra(X_SER_I, d.series?.intervalMin ?: 0).putExtra(X_SER_N, d.series?.count ?: 0)
        .putExtra(X_SER_S, d.series?.style ?: Series.REPEAT)
        .putExtra(X_SKIP, when (d.skipDaysOff) { null -> -1; true -> 1; false -> 0 })

    /** EditAlarmActivity.newAlarm: applies a quick-add preset (if any) and the days-off default to a new alarm. */
    fun preset(i: Intent?, a: Alarm, today: LocalDate): Alarm {
        if (i == null || !i.hasExtra(X_DAYS)) return a.copy(skipDaysOff = a.days != 0 && X02Data.skipDaysOffDefault(a.days, a.series))
        val days = i.getIntExtra(X_DAYS, 0) and 0x7F
        val ep = i.getLongExtra(X_DATE, Long.MIN_VALUE)
        val date = if (days == 0 && ep != Long.MIN_VALUE) LocalDate.ofEpochDay(ep).takeIf { !it.isBefore(today) } else null
        val si = i.getIntExtra(X_SER_I, 0); val sn = i.getIntExtra(X_SER_N, 0)
        val ser = if (si > 0 && sn > 0) Series(si, sn, i.getIntExtra(X_SER_S, Series.REPEAT)) else null
        val sk = i.getIntExtra(X_SKIP, -1)
        return a.copy(days = days, date = date, label = i.getStringExtra(X_LABEL).orEmpty().trim().take(40), series = ser,
            skipDaysOff = days != 0 && (if (sk < 0) X02Data.skipDaysOffDefault(days, ser) else sk == 1))
    }

    /** wakelu://add?text=… → prefill (the owner still reviews + taps Save). HyperOS N-R3: the panel is hidden while
     *  selecting / reordering, so a link that arrives then ends that mode first (nothing selected is changed). */
    fun takeText(act: MainActivity, p: QuickAddPanel?, i: Intent?) {
        val t = i?.getStringExtra(DeepLinkActivity.EXTRA_QUICK_TEXT) ?: return
        i.removeExtra(DeepLinkActivity.EXTRA_QUICK_TEXT)
        if (act.mode != com.lulabs.wakelu.ui.main.ListMode.NORMAL) runCatching { act.ops.exitMode() }
        p?.setText(t.take(com.lulabs.wakelu.quickadd.QuickAdd.MAX_LEN))
        p?.visibility = View.VISIBLE
    }
}
