package com.lulabs.wakelu.test.v10fxr

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.Codec
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.Rules
import com.lulabs.wakelu.clocks.rt.RtDoc
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.RtSide
import com.lulabs.wakelu.clocks.rt.RtSnap
import com.lulabs.wakelu.clocks.rt.TimerSound
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Now

/**
 * SEC10-S1 (raised to MUST): a restored backup / store must never hand the ring player a network (or other non-local)
 * sound. Every refused value becomes "" (the app default tone) with the existing warning, at every pure entry point;
 * every value the app itself writes (pickers, fixtures, 0.1-1.0 stores) is kept unchanged.
 */
object SoundCases {
    private const val APPF = "file:///data/data/com.lulabs.wakelu/files"
    val REFUSED: List<String> = listOf(
        "https://evil.example/a.mp3", "http://10.0.0.1/x.mp3", "http://localhost:8080/x", "ftp://h/x.mp3", "rtsp://h/live",
        "rtmp://h/x", "HTTPS://h/x.mp3", "Http://h/x", "Content://media/1", " content://media/1", "\tcontent://media/1",
        "content:///x", "content://", "android.resource://com.other.app/raw/x", "android.resource://com.lulabs.wakelu.evil/raw/x",
        "android.resource://com.lulabs.wakelu", "android.resource://com.lulabs.wakelu/", "file:///sdcard/x.mp3",
        "file:///storage/emulated/0/Music/x.mp3", "file://h/data/data/com.lulabs.wakelu/files/x",
        "$APPF/../shared_prefs/x.xml", "$APPF/%2e%2e/x", "$APPF/%2E%2E/x", "$APPF/a%2F..%2F..%2Fx", "$APPF/", "$APPF//x",
        "$APPF/./x", "$APPF/x?y", "$APPF/x#y", "$APPF/a\\..\\x", "$APPF/%zz", "$APPF/%2", "$APPF/a%00.ogg",
        "file:///data/data/com.lulabs.wakelu.evil/files/x", "file:///data/data/com.lulabs.wakelu/databases/x",
        "file:///system/media/audio/../../sdcard/x", "file:///system/media/audio/", "file:///system/media/audiox/x",
        "file:///System/media/audio/x.ogg", "custom", "data:audio/mp3;base64,AAAA", "javascript:alert(1)", "intent://x",
        "/data/data/com.lulabs.wakelu/files/x.ogg", "builtin:Chime", "builtin:", "content://media/" + "1".repeat(2100),
        "content://media/\u0001x", "content://media/x\u007f",
    )
    val KEPT: List<String> = listOf(
        "", "builtin:chime", "builtin:pulse", "builtin:dawn", "content://media/internal/audio/media/42",
        "content://media/external/audio/media/17", "content://settings/system/alarm_alert",
        "content://com.android.externalstorage.documents/document/primary%3AMusic%2Fa.mp3",
        "content://com.android.providers.media.documents/document/audio%3A1000",
        "android.resource://com.lulabs.wakelu/raw/wakelu", "android.resource://com.lulabs.wakelu/2131755009",
        "$APPF/tones/a.ogg", "$APPF/a%20b.ogg", "file:///data/user/0/com.lulabs.wakelu/files/x.ogg",
        "file:///data/user_de/10/com.lulabs.wakelu/files/x.ogg", "file:///system/media/audio/alarms/Alarm_Classic.ogg",
        "file:///product/media/audio/ringtones/x.ogg", "file:///vendor/media/audio/alarms/x.ogg",
    )
    var refusedN = 0; var keptN = 0; var oldAccepted = 0; var entryPoints = 0

    /** The pre-1.0 rule (Codec / TimerSound before FXR): length + control characters (+ lone surrogates) only. */
    private fun oldRule(s: String) = s.length <= Rules.SOUND_MAX && s.none { it.code < 0x20 } && !Rules.hasLoneSurrogate(s)

    private fun js(s: String) = MiniJson.write(JStr(s))

    private class Seen(val alarm: String?, val alarmWarned: Boolean, val setting: String?, val settingWarned: Boolean,
                       val logAlarm: String?, val logWarned: Boolean, val timerDoc: String, val timerWarned: Boolean,
                       val timerClean: String, val timerOp: String)

    private fun through(s: String): Seen {
        // backup restore (Backup.decode -> Codec.alarmOf local=false + Codec.settingsOf)
        val text = """{"format":"wakelu.backup","version":1,"alarms":[{"hour":7,"minute":0,"sound":${js(s)}}],"settings":{"defaultSound":${js(s)}}}"""
        val d = Backup.decode(text) as? Decoded.Ok
        val a = d?.doc?.alarms?.singleOrNull()?.sound
        val st = d?.doc?.settings?.defaultSound
        // change log (ChangeLogJson -> Codec.alarmOf local=true)
        val w = ArrayList<String>()
        val av = (MiniJson.parse("""{"hour":7,"minute":0,"sound":${js(s)}}""") as JsonParse.Ok).value
        val la = Codec.alarmOf(av, "e.after", w, local = true)?.alarm?.sound
        // clocks store (RtDoc.decode -> TimerSound.clean) and the timer sound op (RtOps.setTimerSound)
        val doc = RtDoc.encodeText(ClocksState(), RtSide(defaults = TimerSound(s, 50, false), sounds = emptyMap()))
        val rd = RtDoc.decode(doc)
        val op = RtOps.setTimerSound(RtSnap(ClocksState(), RtSide()), Now(1_000L, 1_762_700_000_000L, 1), null, TimerSound(s, 50, true))
        return Seen(a, d?.warnings?.any { it == "alarms[0].sound invalid: default tone" } == true,
            st, d?.warnings?.any { it == "settings.defaultSound invalid: default tone" } == true,
            la, w.any { it == "e.after.sound invalid: default tone" },
            rd.side.defaults.sound, rd.warnings.any { it == "a1rt.defaults.sound unusable: app default tone" },
            TimerSound.clean(TimerSound(s)).sound, op.snap.side.defaults.sound)
    }

    fun run() {
        T.case("fxr.sound.refused_everywhere") {
            for (s in REFUSED) {
                refusedN++
                val tag = s.take(60).replace("\n", "\\n")
                T.check(!Rules.soundOkLocal(s)) { "soundOkLocal accepted <$tag>" }
                T.check(!Rules.soundUriOk(s) || s.startsWith("builtin:")) { "soundUriOk accepted <$tag>" }
                val x = through(s)
                T.check(x.alarm == "" && x.alarmWarned) { "restore alarm <$tag> -> <${x.alarm}> warned=${x.alarmWarned}" }
                T.check(x.setting == "" && x.settingWarned) { "restore defaultSound <$tag> -> <${x.setting}> warned=${x.settingWarned}" }
                T.check(x.logAlarm == "" && x.logWarned) { "change-log alarm <$tag> -> <${x.logAlarm}> warned=${x.logWarned}" }
                T.check(x.timerDoc == "" && x.timerWarned) { "clocks store <$tag> -> <${x.timerDoc}> warned=${x.timerWarned}" }
                T.check(x.timerClean == "" && x.timerOp == "") { "timer clean/op <$tag> -> <${x.timerClean}>/<${x.timerOp}>" }
                if (oldRule(s)) oldAccepted++
            }
            entryPoints = 6   // restore alarm, restore settings, change-log alarm, clocks store, TimerSound.clean, RtOps op
        }
        T.case("fxr.sound.kept_everywhere") {
            for (s in KEPT) {
                keptN++
                T.check(Rules.soundOkLocal(s)) { "soundOkLocal refused <$s>" }
                val x = through(s)
                T.check(x.alarm == s && !x.alarmWarned) { "restore alarm <$s> -> <${x.alarm}>" }
                T.check(x.setting == s && !x.settingWarned) { "restore defaultSound <$s> -> <${x.setting}>" }
                T.check(x.logAlarm == s && !x.logWarned) { "change-log alarm <$s> -> <${x.logAlarm}>" }
                T.check(x.timerDoc == s && !x.timerWarned) { "clocks store <$s> -> <${x.timerDoc}>" }
                T.check(x.timerClean == s && x.timerOp == s) { "timer clean/op <$s>" }
            }
        }
        T.case("fxr.sound.ring_player_rule") {
            // AlarmPlayer.playUri opens only what soundUriOk accepts: every non-empty, non-builtin KEPT value, no REFUSED one
            for (s in KEPT) if (s.isNotEmpty() && !s.startsWith("builtin:")) T.check(Rules.soundUriOk(s)) { "player would refuse kept <$s>" }
            for (s in REFUSED) if (!s.startsWith("builtin:")) T.check(!Rules.soundUriOk(s)) { "player would open <${s.take(60)}>" }
            T.check(!Rules.soundUriOk("") && !Rules.soundUriOk("builtin:chime")) { "builtins never reach playUri's URI rule" }
        }
        T.case("fxr.sound.failing_first") {
            // the old rule let (almost) every refused value through: these are the cases the fix catches
            T.check(oldAccepted >= REFUSED.size - 4) { "old rule accepted only $oldAccepted of ${REFUSED.size}" }
            for (s in listOf("https://evil.example/a.mp3", "http://10.0.0.1/x.mp3", "rtsp://h/live", "file:///sdcard/x.mp3"))
                T.check(oldRule(s) && !Rules.soundOkLocal(s)) { "old accepted / new refuses <$s>" }
        }
        T.case("fxr.sound.fixtures_and_rand_values_kept") {
            // every sound in test/v10/fixtures and the RandStore generators (0.1-1.0 stores and backups) stays accepted
            val root = T.root
            val fx = listOf("store-011.json", "store-020.json", "backup-v1-020.json", "backup-v2-040.json")
            val rx = Regex("\"(?:sound|defaultSound)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            var n = 0
            for (f in fx) {
                val t = java.io.File(root, "test/v10/fixtures/$f").takeIf { it.isFile }?.readText()
                T.check(t != null) { "fixture $f missing" }
                if (t == null) continue
                for (m in rx.findAll(t)) {
                    val v = (MiniJson.parse("\"" + m.groupValues[1] + "\"") as JsonParse.Ok).value as JStr
                    n++
                    T.check(Rules.soundOkLocal(v.v)) { "$f sound <${v.v}> refused" }
                }
            }
            T.check(n >= 10) { "only $n fixture sounds found" }
            for (rs in listOf("test/jvm/data/RandStore.kt", "test/jvm/clocks_backup/DataRandStore.kt")) {
                val line = java.io.File(root, rs).takeIf { it.isFile }?.readLines()?.firstOrNull { it.contains("private val SOUNDS = arrayOf(") }
                T.check(line != null) { "$rs SOUNDS missing" }
                val vals = line?.let { Regex("\"([^\"]*)\"").findAll(it.substringAfter("arrayOf(")).map { m -> m.groupValues[1] }.toList() } ?: emptyList()
                T.check(vals.size >= 5) { "$rs SOUNDS: $vals" }
                for (v in vals) T.check(Rules.soundOkLocal(v)) { "$rs sound <$v> refused" }
            }
        }
        T.case("fxr.sound.sync_and_external_unchanged") {
            // Link's outward value and the outside-source rule are unchanged by the local allow-list
            T.eq(Rules.soundForSync("content://media/internal/audio/media/42"), "custom", "sync tone")
            T.eq(Rules.soundForSync("builtin:chime"), "builtin:chime", "sync builtin")
            T.check(!Rules.soundOkExternal("content://media/1") && !Rules.soundOkExternal("https://x")) { "external rule unchanged" }
            // "custom" (Link 0.3 sync body) is no playable sound: restored as the default tone, with the warning
            val x = through("custom")
            T.check(x.alarm == "" && x.alarmWarned) { "custom -> ${x.alarm}" }
        }
    }
}
