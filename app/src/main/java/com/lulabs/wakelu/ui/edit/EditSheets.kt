package com.lulabs.wakelu.ui.edit

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.TonePreview
import com.lulabs.wakelu.alarm.Tones
import com.lulabs.wakelu.alarm.Vibes
import com.lulabs.wakelu.ui.EditAlarmActivity
import com.lulabs.wakelu.ui.kit.Haptics

/*
 * Sound + vibration choosers (lane C2). Sound: bundled tones (tap = preview via TonePreview), "System alarm sounds"
 * (RingtoneManager picker, TYPE_ALARM, current value preselected) and "From my files" (ACTION_OPEN_DOCUMENT, any audio type,
 * persistable READ grant). Alarm.sound: "" default, "builtin:<key>", or a URI string. Preview stops on dismiss/pause.
 */
internal fun showSoundSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_sound))
    var chosen = act.draft.sound
    val rows = ArrayList<RadioRow>()
    val previewVol = if (act.draft.volume > 0) act.draft.volume else 50
    val isUri = chosen.isNotEmpty() && !chosen.startsWith("builtin:")
    if (isUri) {
        val cur = chosen
        rows.add(sheet.radio(EditFormat.soundName(act, cur), act.getString(R.string.edit_sound_custom_sub), true) { r ->
            sheet.select(rows, r); chosen = cur
            act.safe { TonePreview.start(act, cur, previewVol) }
        })
    }
    sheet.caption(act.getString(R.string.edit_sound_bundled))
    val curBuiltin = if (isUri) null else Tones.builtinFor(chosen)?.key
    for (t in Tones.builtin) {
        val name = act.getString(t.nameRes)
        val title = if (t.key == Tones.DEFAULT_KEY) act.getString(R.string.edit_sound_default, name) else name
        val value = "builtin:" + t.key
        rows.add(sheet.radio(title, null, t.key == curBuiltin) { r ->
            sheet.select(rows, r); chosen = value
            Haptics.tick(r)
            act.safe { TonePreview.start(act, value, previewVol) }
        })
    }
    sheet.divider()
    sheet.action(act.getString(R.string.edit_sound_system), act.getString(R.string.edit_sound_system_sub)) {
        sheet.dismiss(); launchRingtonePicker(act)
    }
    sheet.action(act.getString(R.string.edit_sound_file), act.getString(R.string.edit_sound_file_sub)) {
        sheet.dismiss(); launchFilePicker(act)
    }
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_done)) {
        val same = chosen == act.draft.sound ||
            (Tones.builtinFor(chosen) != null && Tones.builtinFor(chosen) == Tones.builtinFor(act.draft.sound))
        if (!same) { act.draft = act.draft.copy(sound = chosen); act.bindRows(); act.onDraftChanged() }
        true
    }
    sheet.onDismiss = { act.stopPreview() }
    sheet.show()
}

private fun launchRingtonePicker(act: EditAlarmActivity) {
    val cur = act.draft.sound.takeIf { it.isNotEmpty() && !it.startsWith("builtin:") && com.lulabs.wakelu.backup.Rules.soundUriOk(it) }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, act.getString(R.string.edit_sound_system))
        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, cur)
    try { act.startActivityForResult(i, EditAlarmActivity.REQ_RINGTONE) }
    catch (e: ActivityNotFoundException) { act.toast(act.getString(R.string.edit_no_picker)) }
}

private fun launchFilePicker(act: EditAlarmActivity) {
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    try { act.startActivityForResult(i, EditAlarmActivity.REQ_FILE) }
    catch (e: ActivityNotFoundException) { act.toast(act.getString(R.string.edit_no_picker)) }
}

/** Results from the two pickers (called from EditAlarmActivity.onActivityResult). */
internal fun EditAlarmActivity.onSoundResult(requestCode: Int, resultCode: Int, data: Intent?) {
    if (resultCode != Activity.RESULT_OK || data == null) return
    when (requestCode) {
        EditAlarmActivity.REQ_RINGTONE -> {
            val uri = pickedUri(data)
            if (uri == null) return   // "Silent" isn't offered; null = nothing picked
            // 1.0 FXR (SEC10-S1): a picked value the ring player would refuse (not a local sound URI) is not kept
            if (!com.lulabs.wakelu.backup.Rules.soundUriOk(uri.toString())) { toast(getString(R.string.edit_sound_failed)); return }
            setSound(uri.toString())
        }
        EditAlarmActivity.REQ_FILE -> {
            val uri = data.data ?: return
            val ok = try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); true
            } catch (e: SecurityException) { false }
            if (!ok || !com.lulabs.wakelu.backup.Rules.soundUriOk(uri.toString())) { toast(getString(R.string.edit_sound_failed)); return }
            setSound(uri.toString())
        }
    }
}

@Suppress("DEPRECATION")
private fun pickedUri(data: Intent): Uri? =
    if (Build.VERSION.SDK_INT >= 33) data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
    else data.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)

private fun EditAlarmActivity.setSound(s: String) {
    draft = draft.copy(sound = s)
    bindRows(); onDraftChanged()
}

internal fun showVibrationSheet(act: EditAlarmActivity) {
    val sheet = EditSheet(act, act.getString(R.string.edit_vibration_pattern))
    var chosen = act.draft.vibrationPattern.coerceIn(0, Vibes.nameRes.size - 1)
    val rows = ArrayList<RadioRow>()
    Vibes.nameRes.forEachIndexed { i, res ->
        rows.add(sheet.radio(act.getString(res), null, i == chosen) { r ->
            sheet.select(rows, r); chosen = i
            act.safe { TonePreview.vibrate(act, i) }
        })
    }
    sheet.button(act.getString(R.string.edit_cancel), R.color.db_text) { true }
    sheet.button(act.getString(R.string.edit_done)) {
        act.draft = act.draft.copy(vibrationPattern = chosen, vibrate = true)
        act.bindRows(); act.onDraftChanged()
        true
    }
    sheet.show()
}
