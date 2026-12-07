package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.util.Fmt
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate

/*
 * Settings › Backup & restore (0.2, lane U draft; SPEC_0.2.md §6). One UI page:
 *   card    "Save backup file" (SAF ACTION_CREATE_DOCUMENT, wakelu-backup-2026-11-08.json)
 *           "Restore from file" (ACTION_OPEN_DOCUMENT)
 *   preview "12 alarms · 2 groups · days off · settings" / "Saved Nov 8 from Wakelu 0.2.0" (+ "2 items skipped")
 *           [Add to my alarms] (primary, the safe one)  [Replace all] (tonal → destructive confirm)
 *   result  one line: "Saved wakelu-backup-….json" / "Restored: 12 alarms added, …" / a decode error in plain words
 *   note    "Android also backs up Wakelu automatically …"
 * File IO and JSON run on a worker thread; the screen never blocks. Reads are capped (READ_CAP) before decode.
 */
class BackupActivity : Activity() {
    private lateinit var screen: CollapsingScreen
    private var host: X02Host? = null
    private var doc: BackupDoc? = null
    private var docWarnings = 0
    private var docUri: Uri? = null
    private var result: CharSequence? = null
    private var resultKind = 0          // 0 none, 1 ok, 2 error
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        screen = CollapsingScreen(this, getString(R.string.x02_bk_title))
        screen.setSub(getString(R.string.x02_bk_sub))
        setContentView(screen.root)
        host = X02Host.of(this)
        if (host == null) { X02Ui.unavailable(screen); return }
        render()
        // Rotation: re-read the picked file (the read grant lives as long as this task) so the preview survives.
        savedInstanceState?.getString(K_URI)?.let { s -> runCatching { Uri.parse(s) }.getOrNull()?.let { readBackup(it) } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        docUri?.let { outState.putString(K_URI, it.toString()) }
    }

    private fun render() {
        val c = this
        screen.content.removeAllViews()
        val card = X02Ui.section(screen, getString(R.string.x02_bk_sec_file))
        val save = Ui.row(c, getString(R.string.x02_bk_save), getString(R.string.clocks_a2_bk_save_sub))   // 0.4 lane-A2:save-sub
        com.lulabs.wakelu.ui.kit.TextFit.cap(save.sub, 3)   // RC7 F-S5b-1 class
        save.setLeading(icon(R.drawable.x02_ic_save))
        save.onClick { if (!busy) createFile() }
        X02Ui.add(card, save, insetStartDp = 60)
        val open = Ui.row(c, getString(R.string.x02_bk_restore), getString(R.string.x02_bk_restore_sub))
        com.lulabs.wakelu.ui.kit.TextFit.cap(open.sub, 3)
        open.setLeading(icon(R.drawable.x02_ic_restore))
        open.onClick { if (!busy) openFile() }
        X02Ui.add(card, open, insetStartDp = 60)

        doc?.let { screen.content.addView(previewCard(it), Ui.cardLp(c, 12)) }

        result?.let { r ->
            val line = Ui.text(c, r, 15f, if (resultKind == 2) R.color.db_danger else R.color.db_ok, 500)
            line.setPadding(dp(c, 20), dp(c, 14), dp(c, 20), dp(c, 4))
            line.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            screen.content.addView(line, lp(MATCH, WRAP))
        }
        screen.content.addView(X02Ui.footnote(c, getString(R.string.x02_bk_auto_note)), lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        screen.content.addView(X02Ui.footnote(c, getString(R.string.x02_bk_privacy_note)), lp(MATCH, WRAP))
    }

    private fun icon(res: Int): ImageView = ImageView(this).apply {
        setImageDrawable(Ui.icon(this@BackupActivity, res, R.color.db_text_2)); Ui.quiet(this)
    }

    /** "12 alarms · 2 groups · days off · settings" + "Saved Nov 8 from Wakelu 0.2.0" + the two restore buttons. */
    private fun previewCard(d: BackupDoc): LinearLayout {
        val c = this
        val card = Ui.card(c, 0)
        card.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16))
        card.addView(Ui.text(c, getString(R.string.x02_bk_preview_title), 14f, R.color.db_text_2, 500).apply {
            isAccessibilityHeading = true
        }, lp(MATCH, WRAP))
        val parts = ArrayList<String>()
        parts.add(resources.getQuantityString(R.plurals.x02_bk_alarms, d.alarms.size, d.alarms.size))
        if (d.groups.isNotEmpty()) parts.add(resources.getQuantityString(R.plurals.x02_bk_groups, d.groups.size, d.groups.size))
        if (Section.DAYS_OFF in d.sections && d.daysOff != null) parts.add(getString(R.string.x02_bk_days_off))
        if (Section.SETTINGS in d.sections && d.settings != null) parts.add(getString(R.string.x02_bk_settings))
        parts.addAll(com.lulabs.wakelu.clocks.rt.ClocksBackup.previewParts(c, d))   // 0.4 lane-A2:preview - Section.CLOCKS: "3 timers · 2 cities"
        card.addView(Ui.text(c, parts.joinToString(getString(R.string.x02_sep)), 19f, R.color.db_text, 500),
            lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))
        val saved = if (d.exportedAt > 0) Fmt.dateShort(c, Instant.ofEpochMilli(d.exportedAt).atZone(zone()).toLocalDate(), today()) else null
        val from = d.appVersionName.ifBlank { "?" }
        val sub = if (saved != null) getString(R.string.x02_bk_saved_from, saved, from) else getString(R.string.x02_bk_from, from)
        card.addView(Ui.text(c, sub, 14f, R.color.db_text_2, 400), lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        if (docWarnings > 0) card.addView(Ui.text(c, resources.getQuantityString(R.plurals.x02_bk_warnings, docWarnings, docWarnings),
            14f, R.color.db_warn, 500), lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        if (d.truncated) card.addView(Ui.text(c, getString(R.string.x02a_backup_truncated),   // lane A: R5a S6 / Phase B #11
            14f, R.color.db_warn, 500), lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
        val buttons = Ui.hbox(c)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val replace = Ui.tonalButton(c, getString(R.string.x02_bk_replace)) { confirmReplace() }
        val add = Ui.primaryButton(c, getString(R.string.x02_bk_add)) { restore(RestoreMode.MERGE) }
        buttons.addView(replace, lp(0, WRAP, 1f).margins(c, 0, 0, 8, 0))
        buttons.addView(add, lp(0, WRAP, 1f))
        card.addView(buttons, lp(MATCH, WRAP).margins(c, 0, 16, 0, 0))
        card.addView(Ui.text(c, com.lulabs.wakelu.clocks.rt.ClocksBackup.modesNote(c, d, getString(R.string.x02_bk_modes_note)), 13f, R.color.db_text_2, 400).apply {   // 0.4 lane-A2:modes
            setLineSpacing(0f, 1.1f)
        }, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        return card
    }

    private fun confirmReplace() {
        val d = doc ?: return
        val n = try { host?.store(this)?.alarms?.count { !it.isTest } ?: 0 } catch (t: Throwable) { 0 }
        Dialogs.confirm(this, getString(R.string.x02_bk_replace_title),
            resources.getQuantityString(R.plurals.x02_bk_replace_body, n, n, d.alarms.size),
            getString(R.string.x02_bk_replace), destructive = true) { restore(RestoreMode.REPLACE) }
    }

    // ------------------------------------------------------------------ SAF

    private fun createFile() {
        val name = getString(R.string.x02_bk_file_name, today().toString())
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, name)
        try { startActivityForResult(i, REQ_CREATE) } catch (e: ActivityNotFoundException) { show(getString(R.string.x02_bk_no_picker), 2) }
    }

    private fun openFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        try { startActivityForResult(i, REQ_OPEN) } catch (e: ActivityNotFoundException) { show(getString(R.string.x02_bk_no_picker), 2) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_CREATE -> writeBackup(uri)
            REQ_OPEN -> readBackup(uri)
        }
    }

    private fun writeBackup(uri: Uri) {
        val h = host ?: return
        busy = true
        Thread {
            // 0.4 lane-A2:export - the file the owner saves also carries timers + world clock (Section.CLOCKS,
            // backup version 2; D-B1 / D-L1: only here, never on Link's sync path). exp == null = even the 0.2 file failed.
            val exp = try { com.lulabs.wakelu.clocks.rt.ClocksBackup.export(this, h, System.currentTimeMillis()) } catch (t: Throwable) { null }
            val json = exp?.json
            val ok = try {
                if (json == null) false else {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) } != null
                }
            } catch (t: Throwable) { false }
            // lane A (R5a S6 / Phase B #11): read our own file back; "truncated" = some alarms didn't fit.
            val trunc = ok && json != null && try { (h.decodeBackup(json) as? Decoded.Ok)?.doc?.truncated == true } catch (t: Throwable) { false }
            val name = displayName(uri)
            runOnUiThread {
                busy = false
                // 0.4 lane-A2:export-note - timers + world clock couldn't be added: one warning line (the alarms file is saved)
                val miss = if (ok && exp?.withClocks == false) "\n" + getString(R.string.clocks_a2_bk_clocks_missed) else ""
                if (ok && trunc) show(getString(R.string.x02_bk_saved, name) + "\n" + getString(R.string.x02a_backup_truncated) + miss, 2)
                else if (ok && miss.isNotEmpty()) show(getString(R.string.x02_bk_saved, name) + miss, 2)
                else if (ok) show(getString(R.string.x02_bk_saved, name), 1) else show(getString(R.string.x02_bk_save_failed), 2)
            }
        }.start()
    }

    private fun readBackup(uri: Uri) {
        val h = host ?: return
        busy = true
        Thread {
            val decoded: Decoded? = try {
                val text = contentResolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n
                        if (total > READ_CAP) return@use null   // too big: decode never sees it
                        out.write(buf, 0, n)
                    }
                    out.toString("UTF-8")
                }
                if (text == null) Decoded.Err(com.lulabs.wakelu.backup.DecodeError.TOO_BIG) else h.decodeBackup(text)
            } catch (t: Throwable) { null }
            runOnUiThread {
                busy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (decoded) {
                    is Decoded.Ok -> { doc = decoded.doc; docWarnings = decoded.warnings.size; docUri = uri; result = null; resultKind = 0; render() }
                    is Decoded.Err -> { doc = null; docUri = null; show(X02Fmt.decodeError(this, decoded.code), 2) }
                    null -> { doc = null; docUri = null; show(getString(R.string.x02_bk_read_failed), 2) }
                }
            }
        }.start()
    }

    private fun restore(mode: RestoreMode) {
        val h = host ?: return
        val d = doc ?: return
        if (busy) return
        busy = true
        // F15 (R6-delta N8): forget the picked file BEFORE the restore runs, so a recreate (rotation, dark mode, font
        // size) during or after it doesn't re-read the file and bring its preview card back. Only a failed restore puts
        // it back (as before: its preview stays and can be restored again, also after a rotation).
        val uri = docUri
        docUri = null
        Thread {
            val rep = try { h.restore(this, d, mode) } catch (t: Throwable) { null }
            // 0.4 lane-A2:restore - then the file's timers + world clock (REPLACE keeps running timers; a version-1 file has
            // none -> null, nothing touched). Only after the alarm restore succeeded; a failure here never undoes it.
            val clocks = if (rep == null) null else com.lulabs.wakelu.clocks.rt.ClocksBackup.restore(this, d, mode)
            runOnUiThread {
                busy = false
                if (rep == null) { docUri = uri; show(getString(R.string.x02_bk_restore_failed), 2); return@runOnUiThread }
                Haptics.confirm(screen.content)
                doc = null; docUri = null
                show(com.lulabs.wakelu.clocks.rt.ClocksBackup.restoreResult(this, X02Fmt.restoreResult(this, rep), clocks), if (clocks?.ok == false) 2 else 1)   // 0.4 lane-A2:restore-line
            }
        }.start()
    }

    private fun show(s: CharSequence, kind: Int) {
        if (isFinishing || isDestroyed) return
        result = s; resultKind = kind; render()
    }

    private fun displayName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: getString(R.string.x02_bk_the_file)
    } catch (e: Exception) { getString(R.string.x02_bk_the_file) }

    private fun zone() = host?.zone() ?: java.time.ZoneId.systemDefault()
    private fun today(): LocalDate = LocalDate.now(zone())

    private companion object {
        const val REQ_CREATE = 5201
        const val REQ_OPEN = 5202
        /** 1 MiB (Backup.MAX_BYTES in the data lane's contract text) + slack for a BOM / trailing newline. */
        const val READ_CAP = 1024 * 1024 + 64
        const val K_URI = "x02_bk_uri"
    }
}
