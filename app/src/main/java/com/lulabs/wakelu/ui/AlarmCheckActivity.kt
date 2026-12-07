package com.lulabs.wakelu.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmHealth
import com.lulabs.wakelu.alarm.HealthItem
import com.lulabs.wakelu.alarm.HealthStatus
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.check.CheckViews
import com.lulabs.wakelu.ui.check.TestAlarmCard
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/**
 * Alarm check: everything that could stop an alarm from ringing (AlarmHealth, lane B), each with a one-tap fix,
 * MANUAL items with steps + "Mark as done", and the Test alarm card (incl. Silent test). Re-checks in onResume.
 */
class AlarmCheckActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private lateinit var test: TestAlarmCard
    private val listBox by lazy { Ui.vbox(this) }
    private val repoListener: () -> Unit = { render(); test.resume() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.check_title))
        screen.setSub(getString(R.string.check_checking))
        test = TestAlarmCard(this)
        screen.content.addView(listBox, lp(MATCH, WRAP))
        // R2-N2: no section label above the test card (its own title already says "Test alarm")
        screen.content.addView(test.view, lp(MATCH, WRAP).margins(this, 0, 20, 0, 0))
        setContentView(screen.root)
    }

    override fun onResume() {
        super.onResume()
        AlarmRepo.addListener(repoListener)
        render()
        test.resume()
    }

    override fun onPause() {
        AlarmRepo.removeListener(repoListener)
        test.pause()
        super.onPause()
    }

    private fun render() {
        val items: List<HealthItem> = try { AlarmHealth.check(this) } catch (t: Throwable) { emptyList() }
        val ack = try { AlarmRepo.settings(this).healthAck } catch (t: Throwable) { emptySet() }
        fun acked(i: HealthItem) = i.status == HealthStatus.MANUAL && i.key in ack
        val problems = items.filter { it.status == HealthStatus.FAIL || it.status == HealthStatus.WARN }
        val manual = items.filter { it.status == HealthStatus.MANUAL && !acked(it) }
        val done = items.filter { it.status == HealthStatus.OK || acked(it) }
        // summary under the big title
        val (sub, color) = when {
            problems.isNotEmpty() -> "⚠ " + resources.getQuantityString(R.plurals.check_issues, problems.size, problems.size) to R.color.db_warn
            manual.isNotEmpty() -> resources.getQuantityString(R.plurals.check_manual, manual.size, manual.size) to R.color.db_text_2
            else -> "✓ " + getString(R.string.check_ok_summary) to R.color.db_ok
        }
        screen.setSub(sub)
        screen.bigSub.setTextColor(Ui.color(this, color))
        screen.barTitle.text = getString(R.string.check_title)
        listBox.removeAllViews()
        var first = true
        for (it in problems + manual) {
            listBox.addView(CheckViews.issueCard(this, it, false) { render() }, Ui.cardLp(this, if (first) 4 else 12))
            first = false
        }
        val ackedManual = done.filter { acked(it) }
        for (it in ackedManual) {
            listBox.addView(CheckViews.issueCard(this, it, true) { render() }, Ui.cardLp(this, if (first) 4 else 12))
            first = false
        }
        val ok = done.filter { !acked(it) }
        if (ok.isNotEmpty()) {
            listBox.addView(Ui.sectionHeader(this, getString(R.string.check_section_items)), lp(MATCH, WRAP))
            listBox.addView(CheckViews.okCard(this, ok), lp(MATCH, WRAP))
        }
        listBox.visibility = if (listBox.childCount > 0) View.VISIBLE else View.GONE
    }
}
