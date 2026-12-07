package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.Restore
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.clocks.rt.ClocksBackupCore
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.StoreJson
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02Engine
import org.json.JSONObject
import com.lulabs.wakelu.v10.old020.backup.Backup as Backup20
import com.lulabs.wakelu.v10.old020.backup.Decoded as Decoded20
import com.lulabs.wakelu.v10.old020.backup.DecodeError as DecodeError20
import com.lulabs.wakelu.v10.old020.backup.Restore as Restore20
import com.lulabs.wakelu.v10.old020.backup.RestoreMode as RestoreMode20
import com.lulabs.wakelu.v10.old020.data.StoreData as D20
import com.lulabs.wakelu.v10.old020.data.StoreJson as StoreJson20

/*
 * Wakelu 1.0 lane U, part 1c: Settings › Backup & restore files across versions.
 *  - v1 = the file 0.2.0 saves (Fix020.backupV1: 0.2.0 Backup.encode(Backup.fromStore(...))), frozen as
 *    fixtures/backup-v1-020.json. Current decode == 0.2.0 decode; REPLACE into an empty store and MERGE / REPLACE into
 *    the upgraded 0.1.1 store: current Restore.apply result == the 0.2.0 Restore.apply result on the same input with
 *    the same uuid sequence (both stores compared as their persisted JSON); plus invariants against the source store.
 *  - v2 = the file the base 0.4.0 code saves with timers + world-clock cities (ClocksBackupCore.export), frozen as
 *    fixtures/backup-v2-040.json: decodes Ok with CLOCKS; restores the alarms exactly like the v1 file of the same
 *    store and the timers / presets / cities exactly as saved; 0.2.0 refuses it cleanly (TOO_NEW) instead of
 *    misreading it; the v1 text the current writer makes without clocks is byte-identical to 0.2.0's.
 */
object Backups {
    private val LABEL_W = Regex("""alarms\[\d+]\.label repaired \(too long or bad characters\)""")

    fun run() {
        T.group = "backup-v1"
        val src = Fix020.store()
        val text = Frozen.text("backup-v1-020.json", Fix020.backupV1(src))
        val old = Backup20.decode(text)
        val now = X02Data.decodeBackup(text)
        // Alarm 13's label carries a line break on purpose (a 0.1.1-era / hand-edited store): the backup decoder repairs
        // it (Rules.repairText drops line breaks, Codec.kt:130-131) with exactly one warning, in 0.2.0 and now alike.
        T.check("0.2.0 decodes its own v1 file Ok", old is Decoded20.Ok) { "$old".take(200) }
        T.check("current decodes the 0.2.0 v1 file Ok", now is Decoded.Ok) { "$now".take(200) }
        if (old !is Decoded20.Ok || now !is Decoded.Ok) return
        T.check("v1 decode warnings: only alarm 13's label repair, identical in 0.2.0 and current",
            old.warnings == now.warnings && now.warnings.size == 1 && LABEL_W.matches(now.warnings[0])) { "0.2.0=${old.warnings} now=${now.warnings}" }
        val docOld = old.doc
        val docNow = now.doc
        T.check("v1 doc: version 1, sections ALARMS+DAYS_OFF+SETTINGS, no clocks", docNow.version == 1 &&
            docNow.sections == setOf(Section.ALARMS, Section.DAYS_OFF, Section.SETTINGS) && ClocksBackupCore.clocksOf(docNow) == null) {
            "v=${docNow.version} ${docNow.sections}"
        }
        T.check("v1 doc: no clocks summary", ClocksBackupCore.summary(docNow) == null)
        T.check("v1 doc: 18 alarm definitions (Test alarm never exported), 2 groups", docNow.alarms.size == 18 && docNow.groups.size == 2) {
            "alarms=${docNow.alarms.size} groups=${docNow.groups.size}"
        }
        T.fields("v1 doc: alarm definitions equal to the 0.2.0 decode (30 fields each)",
            docOld.alarms.flatMapIndexed { k, a -> f(a).map { "[$k].${it.first}" to it.second } }
                .vs(docNow.alarms.flatMapIndexed { k, a -> f(a).map { "[$k].${it.first}" to it.second } }))
        T.check("v1 doc: groups / membership / days off / settings equal to the 0.2.0 decode",
            docOld.groups.map { f(it) } == docNow.groups.map { f(it) } && docOld.groupUuidOf == docNow.groupUuidOf &&
                f(docOld.daysOff!!) == f(docNow.daysOff!!) && f(docOld.settings!!) == f(docNow.settings!!))

        // Differential restores (same input, same uuid sequence).
        val upgraded011 = upgraded011()
        val start = StoreJson.encode(upgraded011).toString()
        val cases = listOf(
            Triple("REPLACE into an empty store", "{\"v\":2}", RestoreMode.REPLACE),
            Triple("REPLACE into the upgraded 0.1.1 store", start, RestoreMode.REPLACE),
            Triple("MERGE into the upgraded 0.1.1 store", start, RestoreMode.MERGE),
        )
        var replaced: StoreData? = null
        for ((name, base, mode) in cases) {
            val g1 = SeqUuid(0x77); val g2 = SeqUuid(0x77)
            val (r20, rep20) = Restore20.apply(StoreJson20.decode(JSONObject(base)), docOld,
                if (mode == RestoreMode.REPLACE) RestoreMode20.REPLACE else RestoreMode20.MERGE, NOW1, LA, g1::next)
            val (rNow, repNow) = Restore.apply(StoreJson.decode(JSONObject(base)), docNow, mode, NOW1, LA, g2::next)
            val jo = JSONObject(StoreJson20.encode(r20).toString())
            val jn = JSONObject(StoreJson.encode(rNow).toString())
            val diff = jdiff(jo, jn)
            T.check("v1 $name: current result == 0.2.0 result (persisted JSON)", diff.isEmpty()) { diff.joinToString("; ") }
            T.check("v1 $name: report equal", rep20.toString() == repNow.toString()) { "$rep20 vs $repNow" }
            if (name.startsWith("REPLACE into an empty")) replaced = rNow
            val late = rNow.alarms.filter { !it.isTest && it.updatedBy == "restore" }.filter { a -> X02Engine.pending(rNow, a, LA).let { it != null && it.at <= NOW1 } }
            T.check("v1 $name: no restored alarm is due late after the restore (pending ring > now)", late.isEmpty()) {
                late.joinToString { "${it.id}/${it.label}@${X02Engine.pending(rNow, it, LA)?.at}" }
            }
        }
        replaced?.let { invariants(src, it) }

        T.group = "backup-v2"
        val clocks = clocksFixture()
        val docV2src = Backup.fromStore(storeNowFrom020(src), NOW1, LA, "0.4.0", 23)
        val exp = ClocksBackupCore.export(docV2src, ClocksCodec.backupOf(clocks))
        T.check("0.4 export attaches CLOCKS", exp.withClocks)
        val v2 = Frozen.text("backup-v2-040.json", exp.json)
        val v1same = ClocksBackupCore.export(docV2src, null).json
        val v1by020 = Backup20.encode(Backup20.fromStore(StoreJson20.decode(JSONObject(StoreJson.encode(storeNowFrom020(src)).toString())),
            NOW1, LA, "0.4.0", 23), pretty = true)
        T.check("v1 text written by the current code without clocks == 0.2.0 Backup.encode of the same store (bytes)", v1same == v1by020) {
            jdiff(JSONObject(v1same), JSONObject(v1by020)).joinToString("; ")
        }
        T.check("v2 file says version 2 and carries clocks", JSONObject(v2).optInt("version") == 2 && JSONObject(v2).has("clocks"))
        val d2 = X02Data.decodeBackup(v2)
        T.check("current decodes the v2 file Ok", d2 is Decoded.Ok) { "$d2".take(200) }
        if (d2 !is Decoded.Ok) return
        T.check("v2 decode warnings: only alarm 13's label repair", d2.warnings.size == 1 && LABEL_W.matches(d2.warnings[0])) { "${d2.warnings}" }
        T.check("v2 doc: sections ALARMS+DAYS_OFF+SETTINGS+CLOCKS", d2.doc.sections == setOf(Section.ALARMS, Section.DAYS_OFF,
            Section.SETTINGS, Section.CLOCKS)) { "${d2.doc.sections}" }
        val sect = ClocksBackupCore.clocksOf(d2.doc)
        T.check("v2 doc: clocks object present", sect != null)
        if (sect == null) return
        val (st, w) = ClocksCodec.restoreFrom(sect, ClocksState(), RestoreMode.REPLACE, NOW1)
        T.check("v2 clocks REPLACE restore: no warnings", w.isEmpty()) { w.joinToString() }
        T.fields("v2 clocks: timers (id, name, length, repeat) restored as saved, IDLE", listOf(
            Triple("timers", clocks.timers.map { "${it.id}|${it.name}|${it.lengthMs}|${it.repeatTotal}" },
                st.timers.map { "${it.id}|${it.name}|${it.lengthMs}|${it.repeatTotal}" }),
            Triple("phases", clocks.timers.map { TimerPhase.IDLE }, st.timers.map { it.phase })))
        T.check("v2 clocks: presets restored as saved", st.presets == clocks.presets) { "${st.presets}" }
        T.check("v2 clocks: world-clock cities restored in order", st.cities == clocks.cities) { "${st.cities}" }
        T.check("v2 clocks: summary counts", ClocksBackupCore.summary(d2.doc) == ClocksBackupCore.Summary(3, 3, clocks.presets.size, true)) {
            "${ClocksBackupCore.summary(d2.doc)}"
        }
        // Alarms of a v2 file restore exactly like the v1 file of the same store.
        val d1 = X02Data.decodeBackup(v1same) as Decoded.Ok
        val (ra, _) = Restore.apply(StoreData(), d1.doc, RestoreMode.REPLACE, NOW1, LA, SeqUuid(0x5)::next)
        val (rb, _) = Restore.apply(StoreData(), d2.doc, RestoreMode.REPLACE, NOW1, LA, SeqUuid(0x5)::next)
        val diff = jdiff(JSONObject(StoreJson.encode(ra).toString()), JSONObject(StoreJson.encode(rb).toString()))
        T.check("v2 alarms / days off / settings restore == the v1 file of the same store", diff.isEmpty()) { diff.joinToString("; ") }
        val back = Backup20.decode(v2)
        T.check("0.2.0 refuses a v2 file cleanly (TOO_NEW), never half-reads it",
            back is Decoded20.Err && back.code == DecodeError20.TOO_NEW) { "$back".take(160) }
    }

    /** The upgraded 0.1.1 store (current load path), deterministic uuids so both sides start identical. */
    private fun upgraded011(): StoreData {
        val (d, _) = StoreJson.decodeVersioned(JSONObject(Fix011.json(Fix011.store())))
        return com.lulabs.wakelu.backup.StoreMigration.upgrade(d, NOW1, SeqUuid(0x11)::next, from01 = true)
            .copy(installId = "00000011-0000-4000-8000-000000000001")
    }

    /** The 0.2 fixture as the current app holds it after the update (current decode of the frozen 0.2 bytes). */
    private fun storeNowFrom020(src: D20): StoreData = StoreJson.decode(JSONObject(Fix020.json(src)))

    fun clocksFixture(): ClocksState = ClocksState(
        timers = listOf(
            TimerItem(id = "t-tea", name = "Tea 🍵", lengthMs = 180_000L, createdWall = NOW0 - 3_600_000L),
            TimerItem(id = "t-pasta", name = "Pasta \"al dente\"", lengthMs = 540_000L, repeatTotal = 3, createdWall = NOW0 - 1_800_000L),
            TimerItem(id = "t-plank", name = "棒式 plank", lengthMs = 90_000L, repeatTotal = 0, createdWall = NOW0 - 600_000L),
        ),
        presets = Presets.DEFAULTS + Preset("p-eggs", "Soft eggs", 390_000L),
        cities = listOf("new-taipei", "portland", "Europe/London"),
    )

    private fun invariants(src: D20, r: StoreData) {
        T.group = "backup-v1-invariants"
        val docAlarms = src.alarms.filter { !it.isTest }
        T.check("REPLACE: one alarm per exported definition", r.alarms.count { !it.isTest } == docAlarms.size) {
            "${r.alarms.count { !it.isTest }} vs ${docAlarms.size}"
        }
        for (a0 in docAlarms) {
            val a = r.alarms.firstOrNull { it.uuid == a0.uuid }
            if (a == null) { T.check("restored alarm uuid ${a0.uuid} (src ${a0.id})", false); continue }
            val keys = listOf("hour", "minute", "days", "series", "sound", "volume", "vibrate", "vibrationPattern", "snoozeMin",
                "snoozeMax", "gradualSec", "skipDaysOff", "wakeCheckMin", "sunriseMin", "pausedUntil")
            T.fields("restored ${a0.id}: definition fields equal the 0.2 source", f(a0).only(keys).vs(f(a).only(keys)))
            val wantLabel = com.lulabs.wakelu.backup.Rules.repairText(a0.label, com.lulabs.wakelu.backup.Rules.LABEL_MAX).first
            T.check("restored ${a0.id}: label = the source label (line breaks / bad characters dropped)", a.label == wantLabel) { "${a.label} vs $wantLabel" }
            // R5a S9 (Restore.kt:68-70, same in 0.2.0): a file restore makes every alarm the user's, createdBy "user".
            T.check("restored ${a0.id}: createdBy = user (R5a S9)", a.createdBy == "user") { a.createdBy }
            val g0 = src.groupOf(a0)?.name
            T.check("restored ${a0.id}: group membership by name", g0 == r.groupOf(a)?.name) { "$g0 vs ${r.groupOf(a)?.name}" }
            T.check("restored ${a0.id}: updatedBy = restore, armedAt = now", a.updatedBy == "restore" && a.armedAt == NOW1) {
                "${a.updatedBy} ${a.armedAt}"
            }
        }
        val past = r.alarms.first { it.uuid == Fix020.uuid(0xa, 17) }
        T.check("restored dated one-off in the past (2026-11-01) comes back OFF", !past.enabled)
        T.fields("restored days off = the source calendar", f(src.daysOff).vs(f(r.daysOff)))
        T.fields("restored settings = the source (healthAck is never exported)", f(src.settings).filter { it.first != "healthAck" }
            .vs(f(r.settings).filter { it.first != "healthAck" }))
        T.check("restore keeps no snooze / wake / skip state from the backed-up phone", r.states.values.all {
            it.snoozeUntil == 0L && it.wakePromptAt == 0L && it.wakeRingAt == 0L
        })
    }
}
