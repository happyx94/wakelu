package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.JLong
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonValue
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkMirror
import com.lulabs.wakelu.link.LinkWire
import java.io.File

/* Wakelu 0.4 lane L4 (Phase B, pb-i1, Nov 10 2026) — the Link hooks of the 0.4 "Clocks" tree (D-B1):
 *  (c) LinkWire.filterDoc refuses any doc whose "version" is not exactly 1 -> (null, ["doc:version"])
 *      (Link's server rejects doc.version !== 1; 0.4 writes version 2 only for a doc carrying CLOCKS).
 *  (b) the sync doc (Backup.SYNC) never carries CLOCKS and encodes as version 1; LinkHostImpl.syncDocJson requires it
 *      (text check on the res/android-src snapshot, LinkHostImpl is Android-layer code).
 *  (a) ClocksTabActivity.appOpenHooks() runs Link.onAppOpen(this) first (text check on the snapshot). */
object L4Cases {
    fun run(root: File) {
        T.group = "l4"
        filterVersion()
        syncDoc()
        androidLayer(root)
    }

    private fun doc(version: Any?, withVersion: Boolean = true): String {
        val m = linkedMapOf<String, Any?>("format" to "wakelu.backup")
        if (withVersion) m["version"] = version
        m["alarms"] = emptyList<Any?>()
        return LinkJson.write(m)
    }

    private fun filterVersion() {
        val (f1, s1) = LinkWire.filterDoc(doc(1))
        T.check("l4.filter.v1-passes", f1 != null && "doc:version" !in s1) { "$f1 $s1" }
        T.eq("l4.filter.v1-kept", f1?.get("version"), 1L)
        val (f1d, s1d) = LinkWire.filterDoc(doc(1.0))
        T.check("l4.filter.v1.0-passes", f1d != null && "doc:version" !in s1d) { "$f1d $s1d" }
        for ((name, v) in listOf("v2" to 2, "v3" to 3, "v0" to 0, "v-1" to -1, "v1.5" to 1.5, "v2.0" to 2.0,
                                 "string-1" to "1", "null" to null, "true" to true, "object" to mapOf("v" to 1),
                                 "max-long" to Long.MAX_VALUE)) {
            T.eq("l4.filter.$name-refused", LinkWire.filterDoc(doc(v)), null to listOf("doc:version"))
        }
        T.eq("l4.filter.missing-refused", LinkWire.filterDoc(doc(null, withVersion = false)), null to listOf("doc:version"))
        // the format check still comes first
        T.eq("l4.filter.format-first", LinkWire.filterDoc(LinkJson.write(linkedMapOf("format" to "x", "version" to 2))), null to listOf("doc:format"))
        // encodeUpload: a version-2 doc is never sent and says why
        val u2 = LinkWire.encodeUpload(doc(2), 1, "UTC", emptyMap(), emptyList(), emptyList()) { "" }
        T.check("l4.upload.v2-not-sent", u2.body == null && u2.error == "doc:version") { "${u2.error}" }
        val um = LinkWire.encodeUpload(doc(null, withVersion = false), 1, "UTC", emptyMap(), emptyList(), emptyList()) { "" }
        T.check("l4.upload.missing-not-sent", um.body == null && um.error == "doc:version") { "${um.error}" }
    }

    private fun syncDoc() {
        T.check("l4.sync.set-has-no-clocks", Section.CLOCKS !in Backup.SYNC && Section.CLOCKS !in Backup.ALL)
        val d = F.base()
        val sync = Backup.fromStore(d, F.NOW, F.ZONE, "0.4.0-vc22", 22, Backup.SYNC)
        T.check("l4.sync.doc-no-clocks", Section.CLOCKS !in sync.sections && sync.clocks == null) { "${sync.sections}" }
        val json = Backup.encode(sync, pretty = false)
        T.eq("l4.sync.doc-version-1", LinkJson.parseObject(json, 1 shl 20)?.get("version"), 1L)
        val (f, s) = LinkWire.filterDoc(json)
        T.check("l4.sync.doc-filters", f != null && "doc:version" !in s) { "$s" }
        val u = LinkWire.encodeUpload(json, 3, "America/Los_Angeles", emptyMap(), emptyList(), emptyList()) { id -> d.group(id)?.uuid ?: "" }
        T.check("l4.sync.upload-ok", u.error == null && u.body != null) { "${u.error}" }
        T.eq("l4.sync.upload-valid", u.body?.let { LinkJson.parseObject(it, 1 shl 20) }?.let { LinkMirror.validate(it) }, null)
        // a file-backup doc carrying CLOCKS is version 2: if it ever reached Link it is refused, never uploaded
        val clocks = JObj(linkedMapOf<String, JsonValue>("format" to JStr("wakelu.clocks"), "version" to JLong(1)))
        val withClocks = sync.copy(sections = sync.sections + Section.CLOCKS, clocks = clocks)
        val cj = Backup.encode(withClocks, pretty = false)
        T.eq("l4.clocks-doc.version-2", LinkJson.parseObject(cj, 1 shl 20)?.get("version"), 2L)
        T.eq("l4.clocks-doc.filter-refused", LinkWire.filterDoc(cj), null to listOf("doc:version"))
        val uc = LinkWire.encodeUpload(cj, 3, "UTC", emptyMap(), emptyList(), emptyList()) { id -> d.group(id)?.uuid ?: "" }
        T.check("l4.clocks-doc.not-sent", uc.body == null && uc.error == "doc:version") { "${uc.error}" }
        // CLOCKS listed but no clocks object: still version 1 (Backup.encode writes "clocks" + v2 only with the object)
        val listedOnly = Backup.encode(sync.copy(sections = sync.sections + Section.CLOCKS), pretty = false)
        T.eq("l4.clocks-listed-no-object.version-1", LinkJson.parseObject(listedOnly, 1 shl 20)?.get("version"), 1L)
    }

    private fun androidLayer(root: File) {
        val dir = File(root, "res/android-src")
        fun src(name: String): String = File(dir, "$name.txt").takeIf { it.isFile }?.readText() ?: ""
        val host = src("LinkHostImpl.kt")
        val fn = host.substringAfter("override fun syncDocJson(", "").substringBefore("override fun isRinging(", "")
        val req = fn.indexOf("require(com.lulabs.wakelu.backup.Section.CLOCKS !in doc.sections)")
        T.check("l4.host.sync-requires-no-clocks", req > 0 && fn.indexOf("Backup.encode(doc, pretty = false)") > req) { fn.take(600) }
        T.check("l4.host.sync-built-from-SYNC", fn.contains("Backup.SYNC)") && !fn.contains("Section.CLOCKS)") && !fn.contains("+ Section.CLOCKS"))
        T.check("l4.host.sync-failure-null", fn.contains("catch (t: Throwable) { Log.e(TAG, \"sync doc failed: \${t.javaClass.simpleName}\"); null }"))
        val tab = src("ClocksTabActivity.kt")
        val hooks = tab.substringAfter("private fun appOpenHooks() {", "").substringBefore("\n    }\n", "")
        val firstCall = hooks.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        T.eq("l4.tab.link-on-open-first", firstCall, "try { com.lulabs.wakelu.link.Link.onAppOpen(this) } catch (t: Throwable) { }")
        T.check("l4.tab.other-hooks-kept", hooks.contains("WidgetHost.onAppOpened(this)") && hooks.contains("Ringer.openRingScreenIfRinging(this)")) { hooks }
        T.check("l4.tab.hooks-on-resume", tab.substringAfter("override fun onResume() {", "").substringBefore("\n    }\n", "").contains("appOpenHooks()"))
        T.check("l4.tab.phase-b-todo-gone", !tab.contains("Phase B (Link 0.3): add"))
    }
}
