package com.lulabs.wakelu.ui.edit

import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02HostImpl
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.x02.X02EditRows
import com.lulabs.wakelu.ui.x02.X02EditSheets
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.ui.x02.X02Nav
import com.lulabs.wakelu.ui.x02.X02RepeatSheet
import java.time.Instant

/*
 * 0.2 (lane A): lane U's editor rows wired into the Ring card (ui.md wiring item 3).
 *  - "Repeat within the day" (X02RepeatSheet: REPEAT "then every N min" or HOURLY) replaces the 0.1 "Ring again" row
 *    (same Alarm.series field; the 0.1 row is built but no longer added, so bindRows still works).
 *  - Wake-up check, Sunrise (needs the full-screen permission: the row says so and the sheet offers the fix).
 *  - Skip days off: hidden while the alarm is a one-off (R5b M3: one-offs never skip days off) — live, as the days / date
 *    change (fix lane F2, BUG E1: bindX02Skip runs from onDraftChanged too). For a NEW alarm the
 *    switch follows the SPEC default (ON for Mon–Fri-only repeating alarms) until the owner touches it.
 * Preview/skip hints go through the engine facade (X02HostImpl → X02Engine, off = d.daysOff).
 */
internal class X02EditState(val rows: X02EditRows) {
    lateinit var repeat: Ui.Row
    lateinit var wake: Ui.Row
    lateinit var sunrise: Ui.Row
    lateinit var skip: Ui.Row
    lateinit var skipSw: OneUiSwitch
    lateinit var skipBox: LinearLayout
    var skipTouched = false
}

internal fun EditAlarmActivity.canFullScreen(): Boolean =
    Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

/** Adds the 0.2 rows to the Ring card (called from buildRingCard instead of adding the 0.1 series row). */
internal fun EditAlarmActivity.addX02Rows(card: LinearLayout) {
    val st = X02EditState(X02EditRows(this))
    x02 = st
    val lp = { LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP) }
    st.repeat = st.rows.plain(getString(R.string.x02_rp_title)) {
        X02RepeatSheet.show(this, draft.hour, draft.minute, draft.series, lastSeries) { s ->   // 1.0 FXB: remembered series
            draft = draft.copy(series = s); if (s != null) lastSeries = s
            bindRows(); onDraftChanged()
        }
    }
    card.addView(st.repeat, lp())
    card.addView(Ui.divider(this))
    st.wake = st.rows.plain(getString(R.string.x02_wc_title)) {
        X02EditSheets.wakeCheck(this, draft.wakeCheckMin) { m -> draft = draft.copy(wakeCheckMin = m.coerceAtLeast(0)); bindRows(); onDraftChanged() }
    }
    card.addView(st.wake, lp())
    card.addView(Ui.divider(this))
    st.sunrise = st.rows.plain(getString(R.string.x02_srs_title)) {
        X02EditSheets.sunrise(this, draft.sunriseMin, canFullScreen(), onFix = {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))) }
        }) { m -> draft = draft.copy(sunriseMin = m.coerceAtLeast(0)); bindRows(); onDraftChanged() }
    }
    card.addView(st.sunrise, lp())
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    box.addView(Ui.divider(this))
    val (r, sw) = st.rows.skipDaysOff({ startActivity(X02Nav.daysOff(this)) }) { on ->
        st.skipTouched = true
        draft = draft.copy(skipDaysOff = on); bindRows(); onDraftChanged()
    }
    st.skip = r; st.skipSw = sw
    box.addView(r, lp())
    st.skipBox = box
    card.addView(box, lp())
}

/** The alarm Save stores, with the days-off default applied to a new alarm whose switch wasn't touched. R5 N3: a one-off
 *  (days == 0) is stored with skipDaysOff = false — one-offs never skip days off (R5b M3; the engine ignores the flag), so
 *  a repeating alarm turned into a one-off no longer keeps "skip days off" (Days off › "N alarms skip days off"). */
internal fun EditAlarmActivity.x02Final(a: Alarm): Alarm {
    if (a.days == 0) return if (a.skipDaysOff) a.copy(skipDaysOff = false) else a
    val st = x02 ?: return a
    return if (stored == null && !st.skipTouched) a.copy(skipDaysOff = X02Data.skipDaysOffDefault(a.days, a.series)) else a
}

/** Value lines for the 0.2 rows (from bindRows). Never throws: a failed hint shows the plain state. */
internal fun EditAlarmActivity.bindX02Rows() {
    val st = x02 ?: return
    st.rows.bindRepeat(st.repeat, draft.hour, draft.minute, draft.series)
    st.rows.bindWakeCheck(st.wake, draft.wakeCheckMin)
    st.rows.bindSunrise(st.sunrise, draft.sunriseMin, canFullScreen())
    bindX02Skip()
}

/** The Skip days off row (switch + "Next skip" hint), from the draft. Fix lane F2 (BUG E1): also called from
 *  onDraftChanged, so it follows the day chips, a picked / cleared date and the time wheels LIVE — unticking every day
 *  hides the whole row at once (a one-off rings on days off, R5b M3), ticking a day brings it back with the draft's own
 *  value (the draft keeps it; only Save stores false for a one-off, see x02Final). Never throws past a failed hint. */
internal fun EditAlarmActivity.bindX02Skip() {
    val st = x02 ?: return
    val a = x02Final(draft)
    val on = X02EditRules.skipSwitch(draft.days, a.skipDaysOff)
    st.skipBox.visibility = if (on != null) View.VISIBLE else View.GONE   // R5b M3
    if (on == null) return
    val now = System.currentTimeMillis()
    val at = if (on) X02HostImpl.nextDayOffSkip(this, a.copy(label = a.label.take(40)), now) else null
    val why = at?.let {
        // F7 (R6 N5): the note only — 「下次略過：11月9日 週一」, not 「…週一 · 休假」 (the row is the days-off row)
        runCatching { X02Fmt.offNote(this, Store.read(this).daysOff, Instant.ofEpochMilli(it).atZone(zone).toLocalDate()) }.getOrNull()
    }
    st.rows.bindSkipDaysOff(st.skip, st.skipSw, on, at, why, zone)
}
