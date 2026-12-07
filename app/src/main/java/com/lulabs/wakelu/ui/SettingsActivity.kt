package com.lulabs.wakelu.ui

import android.app.Activity
import android.app.UiModeManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.lp

/** Settings: theme, ringing behaviour, defaults for new alarms, Alarm check, Widgets, About. All via AlarmRepo.settings. */
class SettingsActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private val repoListener: () -> Unit = { render() }

    private val upcoming = listOf(0, 10, 15, 30, 60)
    private val ringFor = listOf(1, 5, 10, 15, 20, 30)
    private val snoozeMins = listOf(5, 10, 15, 30)
    private val snoozeMax = listOf(3, 5, -1)
    private val gradual = listOf(0, 30, 60, 120, 300)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.settings_title))
        setContentView(screen.root)
    }

    override fun onResume() {
        super.onResume(); AlarmRepo.addListener(repoListener); render()
        if (themeRetries in 1..3) scheduleThemeCheck(400L)   // after a fix-up recreate: verify once more
    }
    override fun onPause() { AlarmRepo.removeListener(repoListener); super.onPause() }

    private fun mins(n: Int) = resources.getQuantityString(R.plurals.ui_minutes, n, n)
    private fun upcomingLabel(n: Int) = if (n == 0) getString(R.string.settings_off) else getString(R.string.settings_minutes_before, mins(n))
    private fun snoozeMaxLabel(n: Int) = if (n < 0) getString(R.string.settings_unlimited) else resources.getQuantityString(R.plurals.ui_times, n, n)
    private fun gradualLabel(sec: Int) = when {
        sec == 0 -> getString(R.string.settings_off)
        sec < 60 -> resources.getQuantityString(R.plurals.ui_seconds, sec, sec)
        else -> mins(sec / 60)
    }
    private fun themeLabels() = listOf<CharSequence>(getString(R.string.settings_theme_system), getString(R.string.settings_theme_light), getString(R.string.settings_theme_dark))
    private fun vkLabels() = listOf<CharSequence>(getString(R.string.settings_vk_snooze), getString(R.string.settings_vk_dismiss), getString(R.string.settings_vk_nothing))

    private fun update(f: (AppSettings) -> AppSettings) {
        val s = AlarmRepo.settings(this); val n = f(s)
        if (n != s) AlarmRepo.updateSettings(this, n)
    }

    /** A row whose value opens a single-choice dialog. */
    private fun choiceRow(card: LinearLayout, title: String, labels: List<CharSequence>, current: Int, onPick: (Int) -> Unit) {
        if (card.childCount > 0) card.addView(Ui.divider(this))
        val idx = current.coerceIn(0, labels.size - 1)
        card.addView(Ui.row(this, title, labels[idx], subAccent = true).onClick {
            Dialogs.single(this, title, labels, idx) { i -> onPick(i) }
        }, lp(MATCH, WRAP))
    }

    private fun linkRow(card: LinearLayout, title: String, sub: String, go: () -> Unit) {
        if (card.childCount > 0) card.addView(Ui.divider(this))
        card.addView(Ui.row(this, title, sub).onClick { go() }, lp(MATCH, WRAP))
    }

    // 1.0 (0.3 UX U1-18): the Settings row said only On / Off. When Link is on but not connected or connecting (offline,
    // refused, replaced, revoked, …) it now says "On · needs attention"; the Link screen itself explains what to do.
    private fun linkRowSub(): Int {
        if (!com.lulabs.wakelu.link.LinkStore.enabled(this)) return R.string.link_settings_row_off
        val st = com.lulabs.wakelu.link.LinkStore.read(this).status
        return if (st == com.lulabs.wakelu.link.ServerStatus.CONNECTED || st == com.lulabs.wakelu.link.ServerStatus.CONNECTING)
            R.string.link_settings_row_on else R.string.int10_link_row_attention
    }

    private fun section(title: Int): LinearLayout {
        screen.content.addView(Ui.sectionHeader(this, getString(title)), lp(MATCH, WRAP))
        val card = Ui.card(this)
        screen.content.addView(card, lp(MATCH, WRAP))
        return card
    }

    private fun render() {
        val s = AlarmRepo.settings(this)
        val y = screen.scroll.scrollY
        screen.content.removeAllViews()

        val look = section(R.string.settings_sec_appearance)
        choiceRow(look, getString(R.string.settings_theme), themeLabels(), s.themeMode) { i -> applyTheme(i) }

        val ring = section(R.string.settings_sec_ringing)
        choiceRow(ring, getString(R.string.settings_upcoming), upcoming.map { upcomingLabel(it) }, upcoming.indexOf(s.upcomingLeadMin).coerceAtLeast(0)) { i ->
            update { it.copy(upcomingLeadMin = upcoming[i]) } }
        choiceRow(ring, getString(R.string.settings_ring_for), ringFor.map { mins(it) }, ringFor.indexOf(s.ringMinutes).coerceAtLeast(0)) { i ->
            update { it.copy(ringMinutes = ringFor[i]) } }
        choiceRow(ring, getString(R.string.settings_volume_keys), vkLabels(), s.volumeKeys) { i -> update { it.copy(volumeKeys = i) } }

        val def = section(R.string.settings_sec_defaults)
        choiceRow(def, getString(R.string.settings_snooze_interval), snoozeMins.map { mins(it) }, snoozeMins.indexOf(s.defaultSnoozeMin).coerceAtLeast(0)) { i ->
            update { it.copy(defaultSnoozeMin = snoozeMins[i]) } }
        choiceRow(def, getString(R.string.settings_snooze_repeat), snoozeMax.map { snoozeMaxLabel(it) }, snoozeMax.indexOf(s.defaultSnoozeMax).coerceAtLeast(0)) { i ->
            update { it.copy(defaultSnoozeMax = snoozeMax[i]) } }
        choiceRow(def, getString(R.string.settings_gradual), gradual.map { gradualLabel(it) }, gradual.indexOf(s.defaultGradualSec).coerceAtLeast(0)) { i ->
            update { it.copy(defaultGradualSec = gradual[i]) } }
        def.addView(Ui.divider(this))
        val sw = OneUiSwitch(this).apply {
            isChecked = s.defaultVibrate
            contentDescription = getString(R.string.settings_vibration)
            onUserToggle = { _, on -> update { it.copy(defaultVibrate = on) } }
        }
        val vib = Ui.row(this, getString(R.string.settings_vibration))
        vib.setTrailing(sw)
        vib.onClick { sw.toggle() }
        vib.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        def.addView(vib, lp(MATCH, WRAP))

        val more = section(R.string.settings_sec_more)
        linkRow(more, getString(R.string.check_title), getString(R.string.settings_check_sub)) { startActivity(Nav.alarmCheck(this)) }
        linkRow(more, getString(R.string.gallery_title), getString(R.string.settings_widgets_sub)) { startActivity(Nav.widgetGallery(this)) }
        // 0.2 (lane A): Days off, Backup & restore, Recent changes (lane U screens).
        linkRow(more, getString(R.string.x02_do_title), getString(R.string.x02a_set_daysoff_sub)) { startActivity(com.lulabs.wakelu.ui.x02.X02Nav.daysOff(this)) }
        linkRow(more, getString(R.string.x02_bk_title), getString(R.string.x02_bk_sub)) { startActivity(com.lulabs.wakelu.ui.x02.X02Nav.backup(this)) }
        linkRow(more, getString(R.string.x02_rc_title), getString(R.string.x02a_set_recent_sub)) { startActivity(com.lulabs.wakelu.ui.x02.X02Nav.recentChanges(this)) }
        linkRow(more, getString(R.string.clocks_x_title), com.lulabs.wakelu.clocks.bed.Bedtime.settingsSub(this)) { startActivity(android.content.Intent(this, com.lulabs.wakelu.clocks.bed.BedtimeActivity::class.java)) }   // 0.4 lane X: Bedtime reminder

        // Wakelu Link 0.3 (phase B): Agent access, styled like the Alarm check row. render() runs in onResume, so
        // the On / Off subtitle is fresh whenever this screen comes back.
        if (com.lulabs.wakelu.BuildFlavor.link(this)) linkRow(more, getString(R.string.link_settings_row), getString(linkRowSub())) { startActivity(android.content.Intent(this, com.lulabs.wakelu.ui.link.LinkSettingsActivity::class.java)) }

        val about = section(R.string.settings_sec_about)
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        about.addView(Ui.row(this, getString(R.string.app_name), getString(R.string.settings_version, ver)), lp(MATCH, WRAP))
        about.addView(Ui.divider(this))
        about.addView(Ui.row(this, getString(R.string.credits), getString(R.string.settings_privacy)).apply {
            com.lulabs.wakelu.ui.kit.TextFit.cap(sub, 4)   // RC7 F-S5b-1 class
            sub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // 1.0 (QR2 orphan 「機。」): no 2-glyph last line
        }, lp(MATCH, WRAP))
        screen.scroll.post { screen.scroll.scrollTo(0, y) }
    }

    private fun applyTheme(mode: Int) {
        update { it.copy(themeMode = mode) }
        val um = getSystemService(UiModeManager::class.java)
        val night = when (mode) { 1 -> UiModeManager.MODE_NIGHT_NO; 2 -> UiModeManager.MODE_NIGHT_YES; else -> UiModeManager.MODE_NIGHT_AUTO }
        try { um?.setApplicationNightMode(night) } catch (e: Exception) { }
        // HyperOS QA R-S7: an immediate recreate() raced HyperOS's async uiMode change and kept the old theme. Give the
        // system's own config-change recreate a moment, then fix up only if this screen is still in the wrong mode.
        themeRetries = 0
        scheduleThemeCheck(350L)
    }

    /** Night state this screen SHOULD show for the saved theme (system mode = the system's own config). */
    private fun expectedNight(): Boolean = when (Store.read(this).settings.themeMode) {
        1 -> false
        2 -> true
        else -> (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun shownNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun scheduleThemeCheck(delayMs: Long) {
        window.decorView.postDelayed({
            if (isFinishing || isDestroyed || isChangingConfigurations) return@postDelayed
            if (shownNight() != expectedNight()) {
                if (themeRetries++ < 3) recreate()
            }
        }, delayMs)
    }

    private companion object { var themeRetries = 0 }
}
