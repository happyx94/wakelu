package com.lulabs.wakelu.clocks.ui.timer

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.TonePreview
import com.lulabs.wakelu.alarm.Tones
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.rt.TimerSound
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.WheelEntry
import com.lulabs.wakelu.ui.edit.EditFormat
import com.lulabs.wakelu.ui.edit.EditSheet
import com.lulabs.wakelu.ui.edit.RadioRow
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui

/*
 * Lane U1 sheets for the Timer tab: per-timer / default sound + volume + vibrate (D-X1, the Samsung parity gap in
 * RESEARCH Q8), auto-repeat, editing a stopped timer, and the preset long-press sheet. Every change goes through the
 * clocks.rt.Clocks facade; the screen re-binds from the facade listener.
 */
object TimerSheets {
    const val REQ_RINGTONE = 4401
    const val REQ_FILE = 4402

    /** Which timer (id) or the defaults (null) a system / file pick that is in flight belongs to. */
    var pendingSoundFor: String? = null
        private set
    /** The values the sheet had when it opened a picker (the pick replaces only the sound). */
    private var pendingBase: TimerSound? = null

    fun toast(act: Activity, res: Int) { Toast.makeText(act, act.getString(res), Toast.LENGTH_SHORT).show() }

    /** Repeat choice labels: Off, 2 times .. 20 times, Until I stop it. */
    fun repeatLabel(act: Activity, n: Int): String = when (n) {
        1 -> act.getString(R.string.clocks_u1_repeat_off)
        TimerEngine.UNTIL_STOPPED -> act.getString(R.string.clocks_u1_repeat_forever)
        else -> act.getString(R.string.clocks_u1_repeat_n, n)
    }

    fun pickRepeat(act: Activity, current: Int, onPick: (Int) -> Unit) {
        val items: List<CharSequence> = RepeatChoice.OPTIONS.map { repeatLabel(act, it) }
        Dialogs.single(act, act.getString(R.string.clocks_u1_repeat), items, RepeatChoice.indexOf(current)) { i ->
            onPick(RepeatChoice.OPTIONS[i])
        }
    }

    // ------------------------------------------------------------------ sound

    /** "" (app default) resolves to the default bundled tone's name (Tones.builtinFor). */
    fun soundName(act: Activity, sound: String): String = EditFormat.soundName(act, sound)

    /** Row label for [sound]: the app default reads like the sheet, "Wakelu (default)" / 「晨曦（預設）」 (R2-M3). */
    fun soundLabel(act: Activity, sound: String): String {
        val t = Tones.builtinFor(sound)
        return if (t != null && t.key == Tones.DEFAULT_KEY) act.getString(R.string.edit_sound_default, act.getString(t.nameRes))
               else soundName(act, sound)
    }

    /** The sound sheet for timer [id] (null = the defaults new timers get). [onChanged] runs after a saved Done. */
    fun showSound(act: Activity, id: String?, title: CharSequence, onChanged: (() -> Unit)? = null) {
        val cur = try { Clocks.timerSound(act, id) } catch (t: Throwable) { TimerSound() }
        val sheet = EditSheet(act, title)
        var chosen = cur.sound
        var volume = cur.volume.coerceIn(0, 100)
        var vibrate = cur.vibrate
        val rows = ArrayList<RadioRow>()
        val isUri = chosen.isNotEmpty() && !chosen.startsWith("builtin:")
        if (isUri) {
            val uri = chosen
            rows.add(sheet.radio(soundName(act, uri), act.getString(R.string.edit_sound_custom_sub), true) { r ->
                sheet.select(rows, r); chosen = uri
                preview(act, uri, volume)
            })
        }
        sheet.caption(act.getString(R.string.edit_sound_bundled))
        val curKey = if (isUri) null else (Tones.builtinFor(chosen)?.key ?: Tones.DEFAULT_KEY)
        for (t in Tones.builtin) {
            val name = act.getString(t.nameRes)
            val label = if (t.key == Tones.DEFAULT_KEY) act.getString(R.string.edit_sound_default, name) else name
            val value = "builtin:" + t.key
            rows.add(sheet.radio(label, null, t.key == curKey) { r ->
                sheet.select(rows, r); chosen = value
                Haptics.tick(r)
                preview(act, value, volume)
            })
        }
        sheet.divider()
        sheet.action(act.getString(R.string.edit_sound_system), act.getString(R.string.edit_sound_system_sub)) {
            pendingSoundFor = id; pendingBase = TimerSound(chosen, volume, vibrate)
            sheet.dismiss(); launchRingtonePicker(act, chosen)
        }
        sheet.action(act.getString(R.string.edit_sound_file), act.getString(R.string.edit_sound_file_sub)) {
            pendingSoundFor = id; pendingBase = TimerSound(chosen, volume, vibrate)
            sheet.dismiss(); launchFilePicker(act)
        }
        sheet.divider()
        // volume
        val volLabel = Ui.text(act, act.getString(R.string.edit_volume_value, volume), 14f, R.color.db_text_2, 500)
        val volHead = Ui.hbox(act).apply {
            setPadding(Ui.dp(act, 24), Ui.dp(act, 12), Ui.dp(act, 24), 0)
            addView(Ui.text(act, act.getString(R.string.edit_volume), 17f, R.color.db_text, 400), Ui.lp(0, Ui.WRAP, 1f))
            addView(volLabel, Ui.lp(Ui.WRAP, Ui.WRAP))
        }
        sheet.body.addView(volHead, Ui.lp(Ui.MATCH, Ui.WRAP))
        val sb = SeekBar(act).apply {
            max = 100; min = 0; progress = volume
            val accent = ColorStateList.valueOf(Ui.color(act, R.color.db_accent))
            progressTintList = accent; thumbTintList = accent
            progressBackgroundTintList = ColorStateList.valueOf(Ui.color(act, R.color.db_switch_off))
            contentDescription = act.getString(R.string.edit_volume)
            minimumHeight = Ui.dp(act, 48)
            setPadding(Ui.dp(act, 24), 0, Ui.dp(act, 24), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    volume = p
                    volLabel.text = act.getString(R.string.edit_volume_value, p)
                    if (fromUser) try { TonePreview.setVolume(p) } catch (t: Throwable) { }
                }
                override fun onStartTrackingTouch(s: SeekBar) { preview(act, chosen, volume) }
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        sheet.body.addView(sb, Ui.lp(Ui.MATCH, Ui.dp(act, 48)))
        // vibrate
        val sw = OneUiSwitch(act).apply { isChecked = vibrate; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val vibRow = Ui.row(act, act.getString(R.string.edit_vibration), act.getString(R.string.clocks_u1_vibrate_sub))
        vibRow.setTrailing(sw)
        vibRow.onClick { sw.toggle() }      // OneUiSwitch.toggle = haptic + onUserToggle
        sw.onUserToggle = { _, on -> vibrate = on; bindVib(act, vibRow, on) }
        bindVib(act, vibRow, vibrate)
        sheet.body.addView(vibRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
        sheet.button(act.getString(R.string.edit_done)) {
            val r = try { Clocks.setTimerSound(act, id, TimerSound(chosen, volume, vibrate)) } catch (t: Throwable) { null }
            if (r == null || !r.ok) toast(act, R.string.clocks_u1_err_generic) else onChanged?.invoke()
            true
        }
        sheet.onDismiss = { try { TonePreview.stop() } catch (t: Throwable) { } }
        sheet.show()
    }

    private fun bindVib(act: Activity, row: Ui.Row, on: Boolean) {
        row.stateDescription = act.getString(if (on) R.string.clocks_u1_vib_on else R.string.clocks_u1_vib_off)
    }

    private fun preview(act: Activity, sound: String, volume: Int) {
        val s = if (sound.isEmpty()) "builtin:" + Tones.DEFAULT_KEY else sound
        try { TonePreview.start(act, s, if (volume > 0) volume else 50) } catch (t: Throwable) { }
    }

    private fun launchRingtonePicker(act: Activity, current: String) {
        val cur = current.takeIf { it.isNotEmpty() && !it.startsWith("builtin:") && com.lulabs.wakelu.backup.Rules.soundUriOk(it) }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, act.getString(R.string.edit_sound_system))
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, cur)
        try { act.startActivityForResult(i, REQ_RINGTONE) } catch (e: ActivityNotFoundException) { toast(act, R.string.edit_no_picker) }
    }

    private fun launchFilePicker(act: Activity) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try { act.startActivityForResult(i, REQ_FILE) } catch (e: ActivityNotFoundException) { toast(act, R.string.edit_no_picker) }
    }

    /** From the Activity's onActivityResult. True when it was one of ours. */
    fun onActivityResult(act: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_RINGTONE && requestCode != REQ_FILE) return false
        val id = pendingSoundFor
        val base = pendingBase ?: TimerSound()
        pendingSoundFor = null; pendingBase = null
        if (resultCode != Activity.RESULT_OK || data == null) return true
        val uri: Uri? = if (requestCode == REQ_RINGTONE) pickedUri(data) else data.data
        if (uri == null) return true
        if (requestCode == REQ_FILE) {
            val ok = try { act.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); true }
                     catch (e: SecurityException) { false }
            if (!ok) { toast(act, R.string.edit_sound_failed); return true }
        }
        // 1.0 FXR (SEC10-S1): TimerSound.clean would turn a non-local sound URI into the default tone without a word
        if (!com.lulabs.wakelu.backup.Rules.soundUriOk(uri.toString())) { toast(act, R.string.edit_sound_failed); return true }
        val r = try { Clocks.setTimerSound(act, id, base.copy(sound = uri.toString())) } catch (t: Throwable) { null }
        if (r == null || !r.ok) toast(act, R.string.clocks_u1_err_generic)
        return true
    }

    @Suppress("DEPRECATION")
    private fun pickedUri(data: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        else data.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)

    // ------------------------------------------------------------------ names

    /**
     * Name input that may be left empty (= no name; the card then shows its length). Dialogs.input disables OK on
     * empty text, which would make a name impossible to remove, so this one keeps OK on and adds "Clear name".
     */
    fun askName(act: Activity, title: CharSequence, initial: String, onOk: (String) -> Unit) {
        val et = android.widget.EditText(act).apply {
            setText(initial); setSelection(initial.length)
            hint = act.getString(R.string.clocks_u1_name_hint)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(TimerEngine.NAME_MAX))
            minHeight = Ui.dp(act, 48)
        }
        val box = android.widget.FrameLayout(act).apply {
            setPadding(Ui.dp(act, 24), Ui.dp(act, 8), Ui.dp(act, 24), 0)
            addView(et)
        }
        val b = android.app.AlertDialog.Builder(act)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(act.getString(R.string.edit_done)) { _, _ -> onOk(TimerEngine.cleanName(et.text.toString())) }
            .setNegativeButton(android.R.string.cancel, null)
        if (initial.isNotEmpty()) b.setNeutralButton(act.getString(R.string.clocks_u1_name_clear)) { _, _ -> onOk("") }
        val d = b.create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.setOnShowListener { et.requestFocus() }
        d.show()
    }

    // ------------------------------------------------------------------ edit a stopped timer

    /** Length (wheel), name and repeat of an IDLE timer; Save = Clocks.edit. */
    fun showEdit(act: Activity, id: String, lengthMs: Long, name: String, repeatTotal: Int, onError: (com.lulabs.wakelu.clocks.timer.Refusal?) -> Unit) {
        val sheet = EditSheet(act, act.getString(R.string.clocks_u1_edit_title))
        val wheel = WheelPanel(act)
        wheel.set(WheelEntry.fromMs(lengthMs), false)
        sheet.body.addView(wheel, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(act, 4) })
        var newName = name
        var newRepeat = repeatTotal
        val nameRow = Ui.row(act, act.getString(R.string.clocks_u1_name), name.ifEmpty { act.getString(R.string.clocks_u1_name_none) })
        nameRow.onClick {
            askName(act, act.getString(R.string.clocks_u1_name), newName) { s ->
                newName = s; nameRow.setSub(s.ifEmpty { act.getString(R.string.clocks_u1_name_none) })
            }
        }
        sheet.body.addView(nameRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        val repRow = Ui.row(act, act.getString(R.string.clocks_u1_repeat), repeatLabel(act, repeatTotal))
        repRow.onClick { pickRepeat(act, newRepeat) { n -> newRepeat = n; repRow.setSub(repeatLabel(act, n)) } }
        sheet.body.addView(repRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
        sheet.button(act.getString(R.string.edit_done)) {
            wheel.finish()
            val len = wheel.value().toMs()
            if (!TimerEngine.lengthOk(len)) { Haptics.reject(wheel); false }
            else {
                val r = try { Clocks.edit(act, id, len, newName, newRepeat) } catch (t: Throwable) { null }
                if (r == null || !r.ok) onError(r?.refusal)
                true
            }
        }
        sheet.show()
    }

    // ------------------------------------------------------------------ preset long-press

    fun showPreset(act: Activity, p: Preset, index: Int, all: List<Preset>, label: CharSequence, start: () -> Unit,
                   onError: (com.lulabs.wakelu.clocks.timer.Refusal?) -> Unit) {
        val sheet = EditSheet(act, label)
        sheet.action(act.getString(R.string.clocks_u1_preset_start), null) { sheet.dismiss(); start() }
        sheet.action(act.getString(R.string.clocks_u1_rename), p.name.ifEmpty { null }) {
            sheet.dismiss()
            askName(act, act.getString(R.string.clocks_u1_rename), p.name) { s ->
                val r = try { Clocks.renamePreset(act, p.id, s) } catch (t: Throwable) { null }
                if (r == null || !r.ok) onError(r?.refusal)
            }
        }
        PresetChips.moveTarget(all, p.id, -1)?.let { to ->
            sheet.action(act.getString(R.string.clocks_u1_preset_earlier), null) {
                sheet.dismiss()
                val r = try { Clocks.movePreset(act, p.id, to) } catch (t: Throwable) { null }
                if (r == null || !r.ok) onError(r?.refusal)
            }
        }
        PresetChips.moveTarget(all, p.id, 1)?.let { to ->
            sheet.action(act.getString(R.string.clocks_u1_preset_later), null) {
                sheet.dismiss()
                val r = try { Clocks.movePreset(act, p.id, to) } catch (t: Throwable) { null }
                if (r == null || !r.ok) onError(r?.refusal)
            }
        }
        val del = sheet.action(act.getString(R.string.clocks_u1_delete), null) {
            sheet.dismiss()
            Dialogs.confirm(act, act.getString(R.string.clocks_u1_preset_delete_q), label, act.getString(R.string.clocks_u1_delete), true) {
                val r = try { Clocks.deletePreset(act, p.id) } catch (t: Throwable) { null }
                if (r == null || !r.ok) onError(r?.refusal)
            }
        }
        del.title.setTextColor(Ui.color(act, R.color.db_danger))
        if (index < 0) del.visibility = View.GONE
        sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
        sheet.show()
    }
}
