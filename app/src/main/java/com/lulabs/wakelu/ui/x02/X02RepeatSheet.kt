package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.app.TimePickerDialog
import android.view.Gravity
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.ui.edit.EditLogic
import com.lulabs.wakelu.ui.edit.EditSheet
import com.lulabs.wakelu.ui.edit.RadioRow
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.PickerTheme
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.util.Fmt

/** Pure math of "Every N hours until T" (SPEC_0.2 §5): minutes of day, interval 60..720 in 30-min steps, count 1..23,
 *  span = interval * count < 24 h. */
object RepeatMath {
    const val H_MIN = 60
    const val H_MAX = 720
    const val H_STEP = 30
    const val H_COUNT_MAX = 23
    const val DEFAULT_INTERVAL = 180
    const val DEFAULT_SPAN = 720   // same as Quick add's HOURLY without an end (12 h)

    /** Minutes from [startMin] forward to [untilMin] (0..1439; wraps past midnight). */
    fun span(startMin: Int, untilMin: Int): Int = ((untilMin - startMin) % 1440 + 1440) % 1440

    /** Extra rings after the main one, or 0 when [untilMin] is less than one interval after the start. */
    fun count(startMin: Int, untilMin: Int, interval: Int): Int {
        if (interval < H_MIN || interval > H_MAX) return 0
        return Math.min(span(startMin, untilMin) / interval, H_COUNT_MAX)
    }

    /** The last ring's minute of day. */
    fun lastRing(startMin: Int, interval: Int, count: Int): Int = (startMin + interval * count) % 1440

    fun step(interval: Int, up: Boolean): Int =
        (interval + if (up) H_STEP else -H_STEP).coerceIn(H_MIN, H_MAX)
}

/*
 * "Repeat within the day" sheet (lane U draft): Off / "Then every … min" (Series.REPEAT, the 0.1 ring-again) /
 * "Every … hours" (Series.HOURLY: interval stepper 1–12 h in 30-min steps + an "Until" time that may wrap past
 * midnight; "Good for night feeds."). Done reports null (Off) or the Series; an Until less than one interval after the
 * start keeps the sheet open with the reason.
 */
object X02RepeatSheet {

    /** The sheet's opening state: [mode] (-1 = Off), the "Then every" pick [rep], the "Every N hours" [interval] and
     *  [until] (minute of day). */
    data class Start(val mode: Int, val rep: Series, val interval: Int, val until: Int)

    /** 1.0 lane FXB (remembered series, QA-EMU-vc14 FAIL #20): the mode comes from [current] only (Off stays Off), but
     *  each option's values come from [current], else from [remembered] (the editor's lastSeries: the user's earlier pick of
     *  this screen, kept across a recreate by F13), else the defaults. Before 1.0 the 0.2 row passed only draft.series,
     *  so Off -> "Then every" always reopened on 10 min / 3 more times. Pure (JVM-tested in test/c2). */
    fun startState(start: Int, current: Series?, remembered: Series?): Start {
        val rep = current?.takeIf { it.style == Series.REPEAT } ?: remembered?.takeIf { it.style == Series.REPEAT }
            ?: EditLogic.DEFAULT_SERIES
        val hourly = current?.takeIf { it.style == Series.HOURLY } ?: remembered?.takeIf { it.style == Series.HOURLY }
        val interval = hourly?.intervalMin ?: RepeatMath.DEFAULT_INTERVAL
        val until = hourly?.let { RepeatMath.lastRing(start, it.intervalMin, it.count) } ?: (start + RepeatMath.DEFAULT_SPAN) % 1440
        return Start(current?.style ?: -1, rep, interval, until)
    }

    fun show(act: Activity, hour: Int, minute: Int, current: Series?, remembered: Series? = null, onPick: (Series?) -> Unit) {
        val start = hour * 60 + minute
        val st = startState(start, current, remembered)
        var mode = st.mode                                                // -1 = Off
        var rep = st.rep
        var interval = st.interval
        var until = st.until

        val sheet = EditSheet(act, act.getString(R.string.x02_rp_title))
        sheet.note(act.getString(R.string.x02_rp_note))
        val modes = ArrayList<RadioRow>()
        val opts = Ui.vbox(act)
        lateinit var rebuild: () -> Unit
        fun modeRow(m: Int, title: String, sub: String?) {
            modes.add(sheet.radio(title, sub, m == mode) { r -> sheet.select(modes, r); mode = m; Haptics.tick(r); rebuild() })
        }
        modeRow(-1, act.getString(R.string.edit_off), null)
        modeRow(Series.REPEAT, act.getString(R.string.x02_rp_then), act.getString(R.string.x02_rp_then_sub))
        modeRow(Series.HOURLY, act.getString(R.string.x02_rp_hourly), act.getString(R.string.x02_rp_hourly_sub))
        sheet.body.addView(opts, lp(Ui.MATCH, WRAP))

        /** sheet.radio / caption / note append to the body; move them into [opts] so they can be rebuilt. */
        fun <T : android.view.View> take(v: T): T { sheet.body.removeView(v); opts.addView(v); return v }

        rebuild = {
            opts.removeAllViews()
            when (mode) {
                Series.REPEAT -> {
                    take(sheet.caption(act.getString(R.string.edit_interval)))
                    val a = ArrayList<RadioRow>()
                    for (v in EditLogic.withCurrent(EditLogic.SERIES_INTERVALS, rep.intervalMin))
                        a.add(take(sheet.radio(EditFormat.minutes(act, v), null, v == rep.intervalMin) { r -> sheet.select(a, r); rep = rep.copy(intervalMin = v); Haptics.tick(r) }))
                    take(sheet.caption(act.getString(R.string.edit_series_times)))
                    val b = ArrayList<RadioRow>()
                    for (v in EditLogic.withCurrent(EditLogic.SERIES_COUNTS, rep.count))
                        b.add(take(sheet.radio(act.resources.getQuantityString(R.plurals.edit_more_rings, v, v), null, v == rep.count) { r -> sheet.select(b, r); rep = rep.copy(count = v); Haptics.tick(r) }))
                }
                Series.HOURLY -> {
                    take(sheet.caption(act.getString(R.string.x02_rp_every)))
                    val value = Ui.text(act, X02Fmt.hours(act, interval), 20f, R.color.db_text, 500).apply { gravity = Gravity.CENTER }
                    val line = Ui.text(act, null, 15f, R.color.db_accent_text, 500)
                    val err = Ui.text(act, null, 14f, R.color.db_danger, 500)
                    lateinit var untilRow: Ui.Row
                    fun refresh() {
                        value.text = X02Fmt.hours(act, interval)
                        value.contentDescription = act.getString(R.string.x02_rp_every_a11y, X02Fmt.interval(act, interval))   // F4 N1: "3 h 30 min"
                        X02Ui.setValue(untilRow, Fmt.timeFull(act, until / 60, until % 60))
                        val n = RepeatMath.count(start, until, interval)
                        line.text = if (n < 1) null else act.getString(R.string.x02_rp_line, Fmt.timeFull(act, hour, minute),
                            X02Fmt.obj(act, X02Fmt.objEnd(act, X02Fmt.hours(act, interval))),   // 0.4 lane-C2:zh1 (NIT-zh-1)
                            RepeatMath.lastRing(start, interval, n).let { X02Fmt.obj(act, Fmt.timeFull(act, it / 60, it % 60)) },
                            act.resources.getQuantityString(R.plurals.x02_rp_rings, n + 1, n + 1))
                        err.text = if (n < 1) act.getString(R.string.x02_rp_err_short, X02Fmt.hours(act, interval), Fmt.timeFull(act, hour, minute)) else null
                        line.visibility = if (n < 1) android.view.View.GONE else android.view.View.VISIBLE
                        err.visibility = if (n < 1) android.view.View.VISIBLE else android.view.View.GONE
                    }
                    val stepper = Ui.hbox(act)
                    stepper.gravity = Gravity.CENTER
                    val minus = Ui.textButton(act, "−") { interval = RepeatMath.step(interval, false); Haptics.tick(it); refresh() }
                    val plus = Ui.textButton(act, "+") { interval = RepeatMath.step(interval, true); Haptics.tick(it); refresh() }
                    minus.contentDescription = act.getString(R.string.x02_rp_shorter)
                    plus.contentDescription = act.getString(R.string.x02_rp_longer)
                    minus.textSize = 24f; plus.textSize = 24f
                    stepper.addView(minus, lp(dp(act, 64), dp(act, 48)))
                    stepper.addView(value, lp(0, WRAP, 1f))
                    stepper.addView(plus, lp(dp(act, 64), dp(act, 48)))
                    opts.addView(stepper, lp(Ui.MATCH, WRAP).apply { setMargins(dp(act, 16), 0, dp(act, 16), 0) })
                    untilRow = X02Ui.valueRow(act, act.getString(R.string.x02_rp_until), "") {
                        TimePickerDialog(PickerTheme.wrap(act), { _, h, m -> until = h * 60 + m; refresh() }, until / 60, until % 60, Fmt.is24(act)).show()
                    }
                    opts.addView(untilRow, lp(Ui.MATCH, WRAP))
                    for (t in listOf(line, err)) {
                        t.setPadding(dp(act, 24), dp(act, 4), dp(act, 24), dp(act, 4))
                        opts.addView(t, lp(Ui.MATCH, WRAP))
                    }
                    take(sheet.note(act.getString(R.string.x02_rp_night_hint)))
                    refresh()
                }
            }
        }
        rebuild()
        sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
        sheet.button(act.getString(R.string.edit_done)) {
            when (mode) {
                Series.REPEAT -> { onPick(Series(rep.intervalMin.coerceIn(1, 120), rep.count.coerceIn(1, 10), Series.REPEAT)); true }
                Series.HOURLY -> {
                    val n = RepeatMath.count(start, until, interval)
                    if (n < 1) { Haptics.reject(opts); false } else { onPick(Series(interval, n, Series.HOURLY)); true }
                }
                else -> { onPick(null); true }
            }
        }
        sheet.show()
    }
}
