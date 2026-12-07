package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.JArr
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Presets

/*
 * Wakelu 0.4 "Clocks" (lane A2): the PURE half of the backup v2 wiring ([ClocksBackup] is the Android half).
 *
 * DECISIONS D-B1 / D-L1: the CLOCKS section (backup format version 2) goes ONLY into the file the owner saves from
 * Settings › Backup & restore. Nothing that feeds Wakelu Link — Backup.SYNC, LinkHostImpl.syncDocJson, LinkWire /
 * LinkMirror, the change-log upload — calls anything here: the Link server accepts version 1 with ALARMS / DAYS_OFF
 * only (server/src/mirror.js). As a second guard, [export] attaches the section only to a FULL file document
 * (sections ⊇ Backup.ALL), never to a sync-shaped one.
 */
object ClocksBackupCore {

    /** Lane B's caller recipe: the doc with the opaque clocks object attached (Backup.encode then writes version 2). */
    fun attach(doc: BackupDoc, section: JObj): BackupDoc = doc.copy(sections = doc.sections + Section.CLOCKS, clocks = section)

    /** The clocks object a decoded or built doc carries; null = a version-1 file, or CLOCKS not in its sections. */
    fun clocksOf(doc: BackupDoc): JObj? = if (Section.CLOCKS in doc.sections) doc.clocks else null

    /** True when [doc] is a whole-store file document (the only kind that may carry CLOCKS). */
    fun isFileDoc(doc: BackupDoc): Boolean = doc.sections.containsAll(Backup.ALL)

    /** The text of a saved file: [json] is what gets written; [withClocks] = the CLOCKS section made it in. */
    class Export(val json: String, val withClocks: Boolean)

    /**
     * The file text for [doc] (Backup.fromStore with the default file sections). [section] non-null and [doc] a file
     * doc → CLOCKS attached (version 2) as long as the whole text still fits Backup.MAX_BYTES (a restore would refuse
     * a bigger file as TOO_BIG). Otherwise the plain 0.2 text (version 1, byte-identical to 0.2's backupJson) with
     * withClocks = false, so the screen can say the timers were left out instead of failing the alarm backup.
     * (A doc that already carries clocks is encoded as it is; withClocks then says so.)
     */
    fun export(doc: BackupDoc, section: JObj?): Export {
        if (section != null && isFileDoc(doc) && clocksOf(doc) == null) {
            val text = try { Backup.encode(attach(doc, section), pretty = true) } catch (t: Throwable) { null }
            if (text != null && fits(text)) return Export(text, true)
        }
        return Export(Backup.encode(doc, pretty = true), clocksOf(doc) != null)
    }

    /** The decoder's size limit, counted exactly the way Backup.decode counts (MiniJson.utf8Length). */
    fun fits(text: String): Boolean = MiniJson.utf8Length(text, Backup.MAX_BYTES.toLong()) <= Backup.MAX_BYTES

    /**
     * What the preview card says about a file's clocks section: the counts a REPLACE restore would end up with (lane
     * E1's codec drops invalid items exactly as the real restore does). [presets] is shown only when [customPresets]
     * (the file's presets differ from the stock 1/3/5/10/15/30 min set). null = no clocks section.
     */
    data class Summary(val timers: Int, val cities: Int, val presets: Int, val customPresets: Boolean)

    fun summary(doc: BackupDoc): Summary? {
        val s = clocksOf(doc) ?: return null
        val st = ClocksCodec.restoreFrom(s, ClocksState(presets = emptyList()), RestoreMode.REPLACE).first
        val presetsInFile = s.fields["presets"] is JArr
        return Summary(st.timers.size, st.cities.size, st.presets.size, presetsInFile && st.presets != Presets.DEFAULTS)
    }
}
