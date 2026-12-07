package com.lulabs.wakelu.ui.check

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.HealthItem
import com.lulabs.wakelu.alarm.HealthStatus
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/** Health item cards for the Alarm check screen + the shared "open this fix" helper. */
object CheckViews {
    fun statusIcon(s: HealthStatus): Int = when (s) {
        HealthStatus.OK -> R.drawable.ic_ui_status_ok
        HealthStatus.WARN -> R.drawable.ic_ui_status_warn
        HealthStatus.FAIL -> R.drawable.ic_ui_status_fail
        HealthStatus.MANUAL -> R.drawable.ic_ui_status_manual
    }

    fun statusColor(s: HealthStatus): Int = when (s) {
        HealthStatus.OK -> R.color.db_ok
        HealthStatus.WARN -> R.color.db_warn
        HealthStatus.FAIL -> R.color.db_danger
        HealthStatus.MANUAL -> R.color.db_info
    }

    fun statusLabel(s: HealthStatus): Int = when (s) {
        HealthStatus.OK -> R.string.check_status_ok
        HealthStatus.WARN -> R.string.check_status_warn
        HealthStatus.FAIL -> R.string.check_status_fail
        HealthStatus.MANUAL -> R.string.check_status_manual
    }

    /** Start a fix intent; if nothing handles it, open the app's details page instead. */
    fun openFix(act: Activity, fix: Intent?) {
        try {
            if (fix != null) { act.startActivity(fix); return }
        } catch (e: ActivityNotFoundException) {
        } catch (e: SecurityException) {
        }
        try {
            act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName)))
        } catch (e: Exception) { }
    }

    /** The fix most likely to explain a test that didn't ring: first FAIL, then WARN, then MANUAL with a fix. */
    fun mostLikelyFix(items: List<HealthItem>): HealthItem? =
        items.firstOrNull { it.status == HealthStatus.FAIL && it.fix != null }
            ?: items.firstOrNull { it.status == HealthStatus.WARN && it.fix != null }
            ?: items.firstOrNull { it.status == HealthStatus.MANUAL && it.fix != null }

    /** A card for one item that needs action (FAIL / WARN / MANUAL). [acked] = MANUAL item marked done. */
    fun issueCard(act: Activity, item: HealthItem, acked: Boolean, onChanged: () -> Unit): LinearLayout {
        val c = act
        val card = Ui.card(c)
        card.setPadding(dp(c, 20), dp(c, 18), dp(c, 16), dp(c, 8))
        val top = Ui.hbox(c).apply { gravity = android.view.Gravity.TOP }
        val st = if (acked) HealthStatus.OK else item.status
        top.addView(ImageView(c).apply {
            setImageDrawable(Ui.icon(c, statusIcon(st), statusColor(st)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(dp(c, 24), dp(c, 24)).margins(c, 0, 1, 0, 0))
        val texts = Ui.vbox(c)
        val title = Ui.text(c, item.title, 16f, R.color.db_text, 500)
        texts.addView(title, lp(MATCH, WRAP))
        if (item.detail.isNotBlank()) texts.addView(Ui.text(c, item.detail, 14f, R.color.db_text_2, 400).apply {
            setLineSpacing(0f, 1.15f)
        }, lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        top.addView(texts, lp(0, WRAP, 1f).margins(c, 14, 0, 0, 0))
        card.addView(top, lp(MATCH, WRAP))
        title.contentDescription = c.getString(statusLabel(st)) + c.getString(R.string.ui_a11y_sep) + item.title
        val buttons = Ui.hbox(c).apply { gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL }
        if (item.ackable) {
            if (acked) {
                buttons.addView(Ui.text(c, c.getString(R.string.check_marked), 14f, R.color.db_ok, 500), lp(WRAP, WRAP).margins(c, 0, 0, 4, 0))
                buttons.addView(Ui.textButton(c, c.getString(R.string.ui_undo)) { setAck(act, item.key, false); onChanged() }, lp(WRAP, WRAP))
            } else {
                buttons.addView(Ui.textButton(c, c.getString(R.string.check_mark_done)) { setAck(act, item.key, true); onChanged() }, lp(WRAP, WRAP))
            }
        }
        if (item.fix != null && !acked) {
            buttons.addView(Ui.tonalButton(c, item.fixLabel ?: c.getString(R.string.check_open_settings)) { openFix(act, item.fix) },
                lp(WRAP, WRAP).margins(c, 8, 0, 0, 0))
        }
        if (buttons.childCount > 0) card.addView(buttons, lp(MATCH, WRAP).margins(c, 0, 10, 0, 6))
        else card.setPadding(dp(c, 20), dp(c, 18), dp(c, 16), dp(c, 18))
        return card
    }

    /** OK items as compact rows in one card. */
    fun okCard(act: Activity, items: List<HealthItem>): LinearLayout {
        val card = Ui.card(act)
        items.forEachIndexed { i, it ->
            if (i > 0) card.addView(Ui.divider(act, 58))
            val row = Ui.row(act, it.title, null)
            row.title.textSize = 15f
            row.setLeading(ImageView(act).apply {
                setImageDrawable(Ui.icon(act, R.drawable.ic_ui_status_ok, R.color.db_ok))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            row.minimumHeight = dp(act, 56)
            row.contentDescription = act.getString(R.string.check_status_ok) + act.getString(R.string.ui_a11y_sep) + it.title
            card.addView(row, lp(MATCH, WRAP))
        }
        return card
    }

    fun setAck(act: Activity, key: String, on: Boolean) {
        val s = AlarmRepo.settings(act)
        val n = if (on) s.healthAck + key else s.healthAck - key
        if (n != s.healthAck) AlarmRepo.updateSettings(act, s.copy(healthAck = n))
    }
}
