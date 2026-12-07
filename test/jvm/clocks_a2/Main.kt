package com.lulabs.wakelu.test.clocks.a2

import com.lulabs.wakelu.backup.Backup
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.JObj
import com.lulabs.wakelu.backup.JStr
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.Section
import com.lulabs.wakelu.clocks.rt.ClocksBackupCore
import com.lulabs.wakelu.clocks.rt.QuickTimerModel
import com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.TimerPhrase
import com.lulabs.wakelu.clocks.timer.TimerPhrase.FailReason
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import java.io.File
import java.time.ZoneId
import kotlin.system.exitProcess

/*
 * Lane A2 tests (tools/clocks_a2_test.sh).
 *   BK  ClocksBackupCore: attach -> version 2 with "clocks" last + decode round trip; the SYNC / partial-section guard
 *       (a Link-shaped doc never gets CLOCKS; its text stays the exact 0.2 v1 text); fallback = byte-identical to the
 *       0.2 X02Data.backupJson recipe; the 1 MiB limit; preview summary counts.
 *   QT  QuickTimerModel over lane E3's TimerPhrase: SPEC §3 phrases (EN + 繁中), alarm phrases -> null, one-choice Ask
 *       never startable until picked, Fail reasons, keepPick.
 * Expected values are written by hand from SPEC §3 / lane E3's case tables / lane B's encode contract, not computed by
 * the code under test.
 */

var group = ""
val lines = ArrayList<String>()
var pass = 0
var fail = 0

fun check(name: String, got: Any?, want: Any?) {
    if (got == want) pass++ else { fail++; lines.add("FAIL [$group] $name\n   got:  $got\n   want: $want") }
}

val ZONE: ZoneId = ZoneId.of("America/Los_Angeles")
const val NOW = 1794160800000L

fun store(): StoreData = StoreData(
    alarms = listOf(
        Alarm(id = 1, hour = 6, minute = 45, days = 31, label = "Gym"),
        Alarm(id = 2, hour = 9, minute = 0, label = "早餐"),
    ),
    nextId = 3,
)

fun fileDoc(): BackupDoc = Backup.fromStore(store(), NOW, ZONE, "0.4.0", 40)
fun syncDoc(): BackupDoc = Backup.fromStore(store(), NOW, ZONE, "0.4.0", 40, Backup.SYNC)

fun obj(text: String): JObj = (MiniJson.parse(text) as JsonParse.Ok).value as JObj

/** A clocks section as lane E1's ClocksCodec.backupOf writes it: stock presets, 2 saved timers, 3 cities. */
val SECTION_TEXT = """
{"version":1,
 "presets":[{"id":"default-1m","name":"","lengthMs":60000},{"id":"default-3m","name":"","lengthMs":180000},
            {"id":"default-5m","name":"","lengthMs":300000},{"id":"default-10m","name":"","lengthMs":600000},
            {"id":"default-15m","name":"","lengthMs":900000},{"id":"default-30m","name":"","lengthMs":1800000}],
 "timers":[{"id":"t-pasta","name":"Pasta","lengthMs":480000,"repeatTotal":1},
           {"id":"t-tea","name":"泡茶","lengthMs":180000,"repeatTotal":3}],
 "cities":["tz:Asia/Taipei","tz:America/New_York","tz:Europe/London"]}
""".trimIndent()

fun topKeys(text: String): List<String> = ((MiniJson.parse(text) as JsonParse.Ok).value as JObj).fields.keys.toList()

fun backupTests() {
    group = "bk-attach"
    val sec = obj(SECTION_TEXT)
    val d = fileDoc()
    check("fromStore default sections = Backup.ALL (file doc)", d.sections, Backup.ALL)
    check("isFileDoc(file doc)", ClocksBackupCore.isFileDoc(d), true)
    check("isFileDoc(SYNC doc)", ClocksBackupCore.isFileDoc(syncDoc()), false)
    val a = ClocksBackupCore.attach(d, sec)
    check("attach: sections += CLOCKS", a.sections, Backup.ALL + Section.CLOCKS)
    check("attach: clocks set", a.clocks, sec)
    check("attach: alarms untouched", a.alarms, d.alarms)
    val text = Backup.encode(a, pretty = true)
    check("attached text: top-level keys, clocks LAST",
        topKeys(text), listOf("format", "version", "exportedAt", "zone", "appVersionName", "appVersionCode", "groups", "alarms", "daysOff", "settings", "clocks"))
    check("attached text: version 2", text.contains("\n  \"version\": 2,\n"), true)
    val dec = Backup.decode(text)
    check("attached text decodes Ok", dec is Decoded.Ok, true)
    val dd = (dec as? Decoded.Ok)?.doc
    check("decode: CLOCKS in sections", dd?.sections?.contains(Section.CLOCKS), true)
    check("decode: clocks object round-trips", dd?.clocks, sec)
    check("decode: clocksOf", dd?.let { ClocksBackupCore.clocksOf(it) }, sec)
    check("decode: alarms equal the v1 decode's", dd?.alarms, (Backup.decode(Backup.encode(d, pretty = true)) as? Decoded.Ok)?.doc?.alarms)
    check("decode: no warnings", (dec as? Decoded.Ok)?.warnings, emptyList<String>())

    group = "bk-export"
    val v1 = Backup.encode(d, pretty = true)
    val e = ClocksBackupCore.export(d, sec)
    check("export(file doc, section): withClocks", e.withClocks, true)
    check("export(file doc, section): text = encode(attach)", e.json, text)
    val f = ClocksBackupCore.export(d, null)
    check("export(file doc, null): withClocks false", f.withClocks, false)
    check("export(file doc, null): byte-identical to the 0.2 recipe (X02Data.backupJson)", f.json, v1)
    check("export(file doc, null): version 1", f.json.contains("\n  \"version\": 1,\n"), true)
    check("export(file doc, null): no clocks key", f.json.contains("\"clocks\""), false)
    check("0.2 recipe top-level keys", topKeys(v1), listOf("format", "version", "exportedAt", "zone", "appVersionName", "appVersionCode", "groups", "alarms", "daysOff", "settings"))

    group = "bk-guard (D-B1 / D-L1)"
    val s = syncDoc()
    val sv1 = Backup.encode(s, pretty = true)
    val g = ClocksBackupCore.export(s, sec)
    check("SYNC doc + section: NOT attached", g.withClocks, false)
    check("SYNC doc + section: text identical to the plain SYNC encode", g.json, sv1)
    check("SYNC doc text: version 1", g.json.contains("\n  \"version\": 1,\n"), true)
    check("SYNC doc text: no clocks, no settings", listOf(g.json.contains("clocks"), g.json.contains("\"settings\"")), listOf(false, false))
    check("SYNC compact encode (Link's body shape): version 1, no clocks",
        Backup.encode(s, pretty = false).let { it.contains("\"version\":1,") && !it.contains("clocks") }, true)
    for (secs in listOf(setOf(Section.ALARMS), setOf(Section.DAYS_OFF), setOf(Section.SETTINGS), setOf(Section.ALARMS, Section.SETTINGS))) {
        val p = Backup.fromStore(store(), NOW, ZONE, "0.4.0", 40, secs)
        val x = ClocksBackupCore.export(p, sec)
        check("partial $secs: not attached, text = plain encode", x.withClocks to x.json, false to Backup.encode(p, pretty = true))
    }
    // a v1 doc that lists CLOCKS but carries no object (lane B: stays version 1)
    val listed = d.copy(sections = Backup.ALL + Section.CLOCKS)
    check("CLOCKS listed, clocks null: export(…, null) stays v1", ClocksBackupCore.export(listed, null).json.contains("\n  \"version\": 1,\n"), true)
    check("CLOCKS listed, clocks null: clocksOf null", ClocksBackupCore.clocksOf(listed), null)
    // a doc that already carries clocks is encoded as it is (never attached twice)
    val again = ClocksBackupCore.export(a, obj("""{"version":1,"timers":[],"cities":[]}"""))
    check("doc already with clocks: kept, withClocks true", again.withClocks to again.json, true to text)

    group = "bk-size"
    val big = MiniJson.obj("version" to com.lulabs.wakelu.backup.JLong(1), "pad" to JStr("x".repeat(Backup.MAX_BYTES)))
    val b = ClocksBackupCore.export(d, big)
    check("over 1 MiB with clocks: falls back to the v1 text", b.withClocks to b.json, false to v1)
    check("fits(v1)", ClocksBackupCore.fits(v1), true)
    check("fits(MAX_BYTES ascii)", ClocksBackupCore.fits("a".repeat(Backup.MAX_BYTES)), true)
    check("fits(MAX_BYTES + 1)", ClocksBackupCore.fits("a".repeat(Backup.MAX_BYTES + 1)), false)
    check("fits counts UTF-8 (3 bytes per 鐘)", ClocksBackupCore.fits("鐘".repeat(Backup.MAX_BYTES / 3 + 1)), false)
    // just under the limit with clocks: still attached (pad sized so the whole text is <= MAX_BYTES)
    val base = Backup.encode(ClocksBackupCore.attach(d, MiniJson.obj("version" to com.lulabs.wakelu.backup.JLong(1), "pad" to JStr(""))), pretty = true)
    val room = Backup.MAX_BYTES - MiniJson.utf8Length(base).toInt()
    val edge = MiniJson.obj("version" to com.lulabs.wakelu.backup.JLong(1), "pad" to JStr("y".repeat(room)))
    val ee = ClocksBackupCore.export(d, edge)
    check("exactly MAX_BYTES with clocks: attached", ee.withClocks to MiniJson.utf8Length(ee.json), true to Backup.MAX_BYTES.toLong())
    check("exactly MAX_BYTES: decodes Ok", Backup.decode(ee.json) is Decoded.Ok, true)
    val over = MiniJson.obj("version" to com.lulabs.wakelu.backup.JLong(1), "pad" to JStr("y".repeat(room + 1)))
    check("MAX_BYTES + 1 with clocks: falls back", ClocksBackupCore.export(d, over).withClocks, false)
    check("MAX_BYTES + 1 text really is TOO_BIG for decode",
        (Backup.decode(Backup.encode(ClocksBackupCore.attach(d, over), pretty = true)) as? Decoded.Err)?.code?.name, "TOO_BIG")

    group = "bk-summary"
    check("v1 doc: no summary", ClocksBackupCore.summary(d), null)
    check("stock presets: 2 timers, 3 cities, 6 presets, not custom", ClocksBackupCore.summary(a), ClocksBackupCore.Summary(2, 3, 6, false))
    check("decoded doc: same summary", dd?.let { ClocksBackupCore.summary(it) }, ClocksBackupCore.Summary(2, 3, 6, false))
    val custom = obj("""{"version":1,"presets":[{"id":"p-egg","name":"Egg","lengthMs":420000},{"id":"default-1m","name":"","lengthMs":60000}],"timers":[],"cities":[]}""")
    check("custom presets (2): custom, 0 timers, 0 cities", ClocksBackupCore.summary(ClocksBackupCore.attach(d, custom)), ClocksBackupCore.Summary(0, 0, 2, true))
    val noPresets = obj("""{"version":1,"timers":[{"id":"t1","name":"","lengthMs":60000,"repeatTotal":1}],"cities":["tz:Asia/Taipei"]}""")
    check("presets key missing: presets not shown", ClocksBackupCore.summary(ClocksBackupCore.attach(d, noPresets)), ClocksBackupCore.Summary(1, 1, 0, false))
    val bad = obj("""{"version":1,"timers":[{"id":"t1","name":"","lengthMs":0,"repeatTotal":1},{"id":"t2","name":"","lengthMs":60000},{"id":"t2","name":"","lengthMs":60000}],"cities":["tz:Asia/Taipei","tz:Asia/Taipei",7]}""")
    check("invalid items dropped like the real restore (0 ms, duplicate id, duplicate / non-string city)",
        ClocksBackupCore.summary(ClocksBackupCore.attach(d, bad)), ClocksBackupCore.Summary(1, 1, 0, false))
    // the codec's own backupOf output (what Clocks.backupSection returns) summarises to its own counts
    val st = ClocksCodec.restoreFrom(sec, ClocksState(presets = emptyList()), com.lulabs.wakelu.backup.RestoreMode.REPLACE).first
    val round = ClocksCodec.backupOf(st)
    check("backupOf(restoreFrom(section)) summary", ClocksBackupCore.summary(ClocksBackupCore.attach(d, round)), ClocksBackupCore.Summary(2, 3, 6, false))
    check("stock presets are lane E1's DEFAULTS", st.presets, Presets.DEFAULTS)
}

fun ok(ms: Long, name: String = "") = TimerPhrase.Result.Ok(ms, name)
const val MIN = 60_000L
const val H = 3_600_000L

fun quickTimerTests() {
    group = "qt-spec"
    val spec = linkedMapOf(
        "timer 10 min" to ok(10 * MIN),
        "10 min timer pasta" to ok(10 * MIN, "pasta"),
        "countdown 1h30" to ok(H + 30 * MIN),
        "計時 10 分鐘" to ok(10 * MIN),
        "倒數 1 小時半" to ok(H + 30 * MIN),
        "煮麵計時 8 分鐘" to ok(8 * MIN, "煮麵"),
    )
    for ((input, want) in spec) {
        val r = QuickTimerModel.parse(input)
        check("$input: parse", r, want)
        val s = QuickTimerModel.shown(r, null)
        check("$input: Ready", s, Shown.Ready(want))
        check("$input: startable", QuickTimerModel.startable(s), want)
    }

    group = "qt-null (alarm path unchanged)"
    for (input in listOf("timer 7am", "7 pm timer", "timer in 20 min", "alarm timer 10 min", "nap 20", "6:45 weekdays",
            "gym 6:30 mon wed fri", "明天7點", "20分鐘後", "早上7點計時", "鬧鐘 計時 5 分鐘", "stopwatch 10 min", "", "   ",
            "timer 10 min " + "x".repeat(120))) {
        val r = QuickTimerModel.parse(input)
        check("'${input.take(40)}': null", r, null)
        check("'${input.take(40)}': nothing shown", QuickTimerModel.shown(r, null), null)
        check("'${input.take(40)}': not startable", QuickTimerModel.startable(QuickTimerModel.shown(r, null)), null)
    }

    group = "qt-ask"
    val one = QuickTimerModel.parse("timer 360000")
    check("timer 360000: a ONE-choice Ask (E3)", one, TimerPhrase.Result.Ask(listOf(ok(36 * H))))
    val s1 = QuickTimerModel.shown(one, null)
    check("one-choice Ask: Choose, nothing picked", s1, Shown.Choose(listOf(ok(36 * H)), null))
    check("one-choice Ask: NOT startable until tapped (never auto-start)", QuickTimerModel.startable(s1), null)
    check("one-choice Ask: startable after the tap", QuickTimerModel.startable(QuickTimerModel.shown(one, ok(36 * H))), ok(36 * H))
    val many = QuickTimerModel.parse("timer 10")
    check("timer 10: Ask(10 min, 10 h, 10 s)", many, TimerPhrase.Result.Ask(listOf(ok(10 * MIN), ok(10 * H), ok(10_000))))
    check("timer 10: not startable", QuickTimerModel.startable(QuickTimerModel.shown(many, null)), null)
    check("timer 10 + chip 10 h: startable 10 h", QuickTimerModel.startable(QuickTimerModel.shown(many, ok(10 * H))), ok(10 * H))
    check("a pick that isn't a choice is ignored", QuickTimerModel.shown(many, ok(7 * MIN)), Shown.Choose((many as TimerPhrase.Result.Ask).choices, null))
    check("zh: 計時 6060 is a one-choice Ask", QuickTimerModel.parse("計時 6060"), TimerPhrase.Result.Ask(listOf(ok(H + 41 * MIN))))
    check("named Ask keeps the name: timer 1:30 pasta",
        QuickTimerModel.parse("timer 1:30 pasta"), TimerPhrase.Result.Ask(listOf(ok(90_000, "pasta"), ok(H + 30 * MIN, "pasta"))))

    group = "qt-keepPick"
    check("same Ask, valid pick: kept", QuickTimerModel.keepPick(many, QuickTimerModel.parse("timer 10"), ok(10 * H)), ok(10 * H))
    check("text changed to another Ask: dropped", QuickTimerModel.keepPick(many, QuickTimerModel.parse("timer 90"), ok(10 * H)), null)
    check("text changed to an Ok: dropped", QuickTimerModel.keepPick(many, QuickTimerModel.parse("timer 10 min"), ok(10 * H)), null)
    check("text changed to null: dropped", QuickTimerModel.keepPick(many, null, ok(10 * H)), null)
    check("no pick: stays null", QuickTimerModel.keepPick(many, many, null), null)

    group = "qt-fail"
    val fails = linkedMapOf(
        "pasta timer" to FailReason.NO_LENGTH, "timer" to FailReason.NO_LENGTH, "煮麵計時" to FailReason.NO_LENGTH,
        "timer 0" to FailReason.ZERO, "timer 0:00" to FailReason.ZERO,
        "timer 100 hours" to FailReason.TOO_LONG, "timer 1000000" to FailReason.TOO_LONG,
        "timer 1:75" to FailReason.BAD_NUMBER, "timer 1.5 sec" to FailReason.BAD_NUMBER,
    )
    for ((input, reason) in fails) {
        val r = QuickTimerModel.parse(input)
        check("$input: Fail($reason)", r, TimerPhrase.Result.Fail(reason))
        check("$input: Problem", QuickTimerModel.shown(r, null), Shown.Problem(reason))
        check("$input: not startable", QuickTimerModel.startable(QuickTimerModel.shown(r, null)), null)
    }
    check("every FailReason covered", fails.values.toSet(), FailReason.values().toSet())
}

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build-jvm/clocks-a2/results" })
    out.mkdirs()
    val t0 = System.nanoTime()
    try { backupTests() } catch (t: Throwable) { fail++; lines.add("CRASH [$group] backupTests: $t") }
    try { quickTimerTests() } catch (t: Throwable) { fail++; lines.add("CRASH [$group] quickTimerTests: $t") }
    try { Fix1.run() } catch (t: Throwable) { fail++; lines.add("CRASH [$group] Fix1: $t") }   // review-fix wave 1 (F4)
    val ms = (System.nanoTime() - t0) / 1_000_000
    val okAll = fail == 0
    val summary = lines + "clocks-a2: ${pass + fail} checks, $pass passed, $fail failed (${ms} ms)" + (if (okAll) "RESULT OK" else "RESULT FAIL")
    File(out, "summary.txt").writeText(summary.joinToString("\n") + "\n")
    println(summary.joinToString("\n"))
    exitProcess(if (okAll) 0 else 1)
}
