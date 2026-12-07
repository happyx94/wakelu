package com.lulabs.wakelu.clocks.bed

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

/*
 * Wakelu 0.4 (lane X): Settings > More > Bedtime reminder. Same look as Settings (CollapsingScreen + One UI cards,
 * rows and OneUiSwitch). Views are built ONCE; render() only updates text / state, so the switch keeps its slide and
 * the preview's live region announces changes to TalkBack.
 *   [ On / Off  (switch) ]                  master switch, off by default
 *   [ amber note ]                          only when it is on but notifications are blocked (app or channel)
 *   [ moon  Tonight: reminder at 10:30 PM for your 6:45 AM alarm / Bedtime 10:45 PM · 8 hours of sleep ]
 *   [ Sleep goal 8 hours | Remind me 15 minutes before | Notification sound and style ]
 *   note: it never rings, the formula, the 5:00 AM - 6:00 PM skip
 */
class BedtimeActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private lateinit var sw: OneUiSwitch
    private lateinit var masterRow: Ui.Row
    private lateinit var warnCard: LinearLayout
    private lateinit var warnText: TextView
    private lateinit var warnFix: TextView
    private lateinit var previewBox: LinearLayout
    private lateinit var moon: ImageView
    private lateinit var line: TextView
    private lateinit var sub: TextView
    private lateinit var undo: TextView
    private lateinit var goalRow: Ui.Row
    private lateinit var leadRow: Ui.Row
    private lateinit var note: TextView
    private var warnIntent: Intent? = null
    private val repoListener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.clocks_x_title))
        screen.setSub(getString(R.string.clocks_x_intro))
        setContentView(screen.root)
        Bedtime.ensureChannel(this)
        build()
    }

    override fun onResume() {
        super.onResume()
        Bedtime.ensureChannel(this)   // re-localize the channel name after a language change
        AlarmRepo.addListener(repoListener)
        // Re-plan first, so the preview never shows a stale state (e.g. a due reminder the sleeping phone never got:
        // the remind-now rule posts it here, and the preview then says "reminder sent").
        try { Bedtime.refresh(this, "screen") } catch (t: Throwable) { }
        render()
    }

    override fun onPause() { AlarmRepo.removeListener(repoListener); super.onPause() }

    // ---------------------------------------------------------------- build once

    private fun build() {
        val c = this
        // master switch
        val master = Ui.card(c)
        sw = OneUiSwitch(c).apply {
            contentDescription = getString(R.string.clocks_x_title)
            onUserToggle = { _, on -> change { BedtimePrefs.setEnabled(c, on) } }
        }
        masterRow = Ui.row(c, getString(R.string.clocks_x_off))
        masterRow.title.textSize = 18f
        masterRow.title.typeface = Ui.font(500)
        masterRow.setTrailing(sw)
        masterRow.onClick { sw.toggle() }
        masterRow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        master.addView(masterRow, lp(MATCH, WRAP))
        screen.content.addView(master, Ui.cardLp(c, 8))

        // blocked-notifications note (amber, like the main screen's health banner)
        warnCard = Ui.hbox(c).apply {
            background = Ui.cardBg(c, Ui.color(c, R.color.db_warn_bg))
            setPadding(dp(c, 18), dp(c, 12), dp(c, 8), dp(c, 12))
            minimumHeight = dp(c, 72)
            visibility = View.GONE
        }
        warnCard.addView(ImageView(c).apply {
            setImageDrawable(Ui.icon(c, R.drawable.ic_ui_status_warn, R.color.db_warn))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(c, 24), dp(c, 24)))
        warnText = Ui.text(c, null, 15f, R.color.db_text, 500)
        warnCard.addView(warnText, lp(0, WRAP, 1f).margins(c, 14, 0, 4, 0))
        warnFix = Ui.textButton(c, getString(R.string.clocks_x_warn_fix)) { openSafe(warnIntent) }
        warnFix.setTextColor(Ui.color(c, R.color.db_warn))
        warnCard.addView(warnFix, lp(WRAP, WRAP))
        screen.content.addView(warnCard, Ui.cardLp(c, 12))

        // preview
        val pv = Ui.card(c)
        previewBox = Ui.hbox(c).apply {
            gravity = Gravity.TOP
            setPadding(dp(c, 20), dp(c, 16), dp(c, 20), dp(c, 16))
            minimumHeight = dp(c, 64)
            isFocusable = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        moon = ImageView(c).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        previewBox.addView(moon, lp(dp(c, 24), dp(c, 24)).margins(c, 0, 0, 16, 0))
        val texts = Ui.vbox(c)
        line = Ui.text(c, null, 16f, R.color.db_text, 500)
        sub = Ui.text(c, null, 14f, R.color.db_text_2, 400)
        // P2-N10: no widow ("…nudge before / bed." / 「你。」) — balanced breaks, as CollapsingScreen's bigTitle (R2-S7)
        line.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        sub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        texts.addView(line, lp(MATCH, WRAP))
        texts.addView(sub, lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        previewBox.addView(texts, lp(0, WRAP, 1f))
        Ui.quiet(line, sub)
        pv.addView(previewBox, lp(MATCH, WRAP))
        undo = Ui.textButton(c, getString(R.string.clocks_x_pv_undo)) { undoNotTonight() }
        pv.addView(undo, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            gravity = Gravity.END; marginEnd = dp(c, 8); bottomMargin = dp(c, 4)
        })
        screen.content.addView(pv, Ui.cardLp(c, 12))

        // options
        val opts = Ui.card(c)
        goalRow = Ui.row(c, getString(R.string.clocks_x_goal), null, subAccent = true).onClick { pickGoal() }
        opts.addView(goalRow, lp(MATCH, WRAP))
        opts.addView(Ui.divider(c))
        leadRow = Ui.row(c, getString(R.string.clocks_x_lead), null, subAccent = true).onClick { pickLead() }
        opts.addView(leadRow, lp(MATCH, WRAP))
        opts.addView(Ui.divider(c))
        opts.addView(Ui.row(c, getString(R.string.clocks_x_notif_settings), getString(R.string.clocks_x_notif_settings_sub)).onClick {
            Bedtime.ensureChannel(c)
            openSafe(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Bedtime.CHANNEL))
        }, lp(MATCH, WRAP))
        screen.content.addView(opts, Ui.cardLp(c, 12))

        note = Ui.text(c, null, 14f, R.color.db_text_2, 400).apply {
            setPadding(dp(c, 20), dp(c, 16), dp(c, 20), dp(c, 24))
            setLineSpacing(0f, 1.15f)
        }
        screen.content.addView(note, lp(MATCH, WRAP))
    }

    // ---------------------------------------------------------------- state -> views

    private class Preview(val line: String, val sub: String?, val active: Boolean, val undo: Boolean)

    private fun render() {
        if (isFinishing || isDestroyed) return
        val p = BedtimePrefs.read(this)
        val zone = AlarmScheduler.zone()
        val now = System.currentTimeMillis()
        val next: Pair<Alarm, Ring>? = try { AlarmScheduler.nextRing(Store.read(this), zone) } catch (t: Throwable) { null }
        val plan = Bedtime.planFor(p, next, now, zone)

        if (sw.isChecked != p.enabled) sw.isChecked = p.enabled
        masterRow.title.text = getString(if (p.enabled) R.string.clocks_x_on else R.string.clocks_x_off)

        val pv = preview(p, plan, now, zone)
        line.text = pv.line
        sub.text = pv.sub
        sub.visibility = if (pv.sub.isNullOrEmpty()) View.GONE else View.VISIBLE
        moon.setImageDrawable(Ui.icon(this, R.drawable.ic_clocks_x_moon, if (pv.active) R.color.db_accent_text else R.color.db_text_2))
        previewBox.contentDescription = listOfNotNull(pv.line, pv.sub).joinToString("\n")
        undo.visibility = if (pv.undo) View.VISIBLE else View.GONE

        goalRow.setSub(Bedtime.goalLabel(this, p.goalMin), accent = true)
        leadRow.setSub(Bedtime.leadLabel(this, p.leadMin), accent = true)
        note.text = getString(R.string.clocks_x_note, Fmt.timeFull(this, BedtimePlan.DAY_FROM_HOUR, 0),
            Fmt.timeFull(this, BedtimePlan.DAY_UNTIL_HOUR, 0))

        renderWarning(p.enabled)
    }

    private fun renderWarning(enabled: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        val appOff = try { !nm.areNotificationsEnabled() } catch (t: Throwable) { false }
        val chOff = try { nm.getNotificationChannel(Bedtime.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE } catch (t: Throwable) { false }
        warnIntent = when {
            appOff -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            chOff -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Bedtime.CHANNEL)
            else -> null
        }
        val show = enabled && warnIntent != null
        warnCard.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            warnText.text = getString(if (appOff) R.string.clocks_x_warn_app else R.string.clocks_x_warn_channel)
        }
    }

    private fun preview(p: BedtimePrefs.Values, plan: BedtimePlan.Plan, now: Long, zone: ZoneId): Preview {
        fun t(ms: Long) = Fmt.timeFull(this, ms, zone)
        return when (plan) {
            is BedtimePlan.Plan.At -> {
                val night = nightLabel(plan.bedtimeMs, now, zone)
                val subLine = getString(R.string.clocks_x_pv_at_sub, t(plan.bedtimeMs),
                    Bedtime.goalLabel(this, ((plan.ringAtMs - plan.bedtimeMs) / BedtimePlan.MINUTE).toInt()))
                if (p.lastPostedKey == plan.ringKey || plan.catchUp)
                    Preview(getString(R.string.clocks_x_pv_sent, night, t(plan.ringAtMs)), subLine, true, false)
                else Preview(getString(R.string.clocks_x_pv_at, night, t(plan.remindAtMs), t(plan.ringAtMs)), subLine, true, false)
            }
            is BedtimePlan.Plan.None -> when (plan.reason) {
                BedtimePlan.Reason.OFF -> Preview(getString(R.string.clocks_x_pv_off), null, false, false)
                BedtimePlan.Reason.NO_ALARM -> Preview(getString(R.string.clocks_x_pv_no_alarm), null, false, false)
                BedtimePlan.Reason.NOT_ELIGIBLE -> Preview(getString(R.string.clocks_x_pv_not_eligible), null, false, false)
                BedtimePlan.Reason.DAYTIME -> Preview(getString(R.string.clocks_x_pv_daytime, t(plan.ringAtMs), t(plan.bedtimeMs)), null, false, false)
                BedtimePlan.Reason.PAST -> Preview(getString(R.string.clocks_x_pv_past, t(plan.ringAtMs)), null, false, false)
                BedtimePlan.Reason.DISMISSED -> Preview(getString(R.string.clocks_x_pv_dismissed, t(plan.ringAtMs)), null, false, true)
            }
        }
    }

    /** "Tonight" / "Tomorrow night" / "Sunday night" / "Night of Nov 17" (zh 今晚 / 明晚 / 星期日晚上 / 11月17日晚上). */
    private fun nightLabel(bedMs: Long, now: Long, zone: ZoneId): String {
        val off = BedtimePlan.nightOffset(bedMs, now, zone)
        return when {
            off <= 0L -> getString(R.string.clocks_x_tonight)
            off == 1L -> getString(R.string.clocks_x_tomorrow_night)
            off < 7L -> getString(R.string.clocks_x_weekday_night,
                BedtimePlan.nightWeekday(bedMs, zone).getDisplayName(TextStyle.FULL, Fmt.locale(this)))
            else -> getString(R.string.clocks_x_date_night, Fmt.dateShort(this, BedtimePlan.nightOf(bedMs, zone), LocalDate.now(zone)))
        }
    }

    // ---------------------------------------------------------------- actions

    /** Save -> re-plan through THE re-arm path -> show. A switch flip re-renders after its 200 ms slide. */
    private fun change(save: () -> Unit) {
        save()
        try { Bedtime.refresh(this, "settings") } catch (t: Throwable) { }
        screen.content.postDelayed({ render() }, 220L)
    }

    private fun pickGoal() {
        val goals = BedtimePlan.goals()
        val cur = goals.indexOf(BedtimePrefs.read(this).goalMin).coerceAtLeast(0)
        Dialogs.single(this, getString(R.string.clocks_x_goal), goals.map { Bedtime.goalLabel(this, it) }, cur) { i ->
            change { BedtimePrefs.setGoal(this, goals[i]) }
        }
    }

    private fun pickLead() {
        val leads = BedtimePlan.LEADS
        val cur = leads.indexOf(BedtimePrefs.read(this).leadMin).coerceAtLeast(0)
        Dialogs.single(this, getString(R.string.clocks_x_lead), leads.map { Bedtime.leadLabel(this, it) }, cur) { i ->
            change { BedtimePrefs.setLead(this, leads[i]) }
        }
    }

    /** "Remind me after all": forget Not tonight for this ring; if it was already posted, it may post again now. */
    private fun undoNotTonight() {
        change {
            val p = BedtimePrefs.read(this)
            if (p.dismissedKey != null && p.lastPostedKey == p.dismissedKey) BedtimePrefs.setPosted(this, null)
            BedtimePrefs.setDismissed(this, null)
        }
    }

    private fun openSafe(i: Intent?) {
        if (i == null) return
        try { startActivity(i) } catch (t: Throwable) {
            try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (t2: Throwable) { }
        }
    }
}
