package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.backup.MiniJson
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.JsonParse
import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.LastTimer
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.StopwatchState
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase
import com.lulabs.wakelu.test.clocks.timer.F.W0

/* clocks04.json + backup section (table cases). JSON written with ' for " (see j()). */
object CodecCases {
    private fun j(s: String) = s.replace('\'', '"')
    private fun dec(s: String) = ClocksCodec.decode(j(s))
    private fun doc(timers: String = "[]", extra: String = "") = "{'format':'wakelu.clocks','version':1,'timers':$timers$extra}"
    private fun one(timer: String) = dec(doc("[$timer]"))
    private val A = "{'elapsedMs':5000,'wallMs':$W0,'bootId':3}"

    fun run() {
        document()
        timers()
        presetsCities()
        lastAndStopwatch()
        backup()
        restore()
    }

    private fun document() {
        val e = ClocksCodec.decode("")
        T.test("c.empty-text") { e.first == ClocksState() && e.second.size == 1 && e.second[0].startsWith("clocks: not JSON") }
        T.eq("c.not-object", ClocksCodec.decode("[1]"), ClocksState() to listOf("clocks: not an object: defaults used"))
        T.eq("c.empty-object", ClocksCodec.decode("{}"), ClocksState() to listOf("clocks.version missing or invalid: read as 1"))
        T.eq("c.default-roundtrip", ClocksCodec.decode(ClocksCodec.encodeText(ClocksState())), ClocksState() to emptyList<String>())
        T.eq("c.encode.golden-empty", ClocksCodec.encodeText(ClocksState(presets = emptyList())), j(
            "{'format':'wakelu.clocks','version':1,'timers':[],'presets':[],'lastFinished':null," +
            "'stopwatch':{'phase':'idle','accumulatedMs':0,'anchor':null,'laps':[]},'cities':[],'lastTab':0}"))
        val t = TimerItem("a", "Tea", 60_000, TimerPhase.RUNNING, 59_000, 60_000, Anchor(5, W0, 3), 0, 1, 1, W0, "default-1m")
        T.test("c.encode.golden-timer") { ClocksCodec.encodeText(ClocksState(timers = listOf(t))).contains(j(
            "{'id':'a','name':'Tea','lengthMs':60000,'phase':'running','remainingMs':59000,'roundMs':60000," +
            "'anchor':{'elapsedMs':5,'wallMs':$W0,'bootId':3},'ringingSinceWall':0,'repeatTotal':1,'round':1," +
            "'createdWall':$W0,'presetId':'default-1m'}")) }
        T.test("c.encode.pretty-parses") { MiniJson.parse(ClocksCodec.encodeText(ClocksState(timers = listOf(t)), true)) is JsonParse.Ok }
        val fut = dec("{'format':'wakelu.clocks','version':2,'lastTab':2,'newThing':{'a':1}}")
        T.eq("c.future-version", fut, ClocksState(lastTab = 2) to listOf("clocks.version 2 is newer: known fields kept"))
        T.eq("c.version-0", dec("{'version':0}").second, listOf("clocks.version 0 invalid: read as 1"))
        T.eq("c.version-double-ok", dec("{'version':1.0}").second, emptyList<String>())
        T.eq("c.format-wrong", dec("{'format':'other','version':1}").second, listOf("clocks.format unexpected: read anyway"))
        T.eq("c.decode-value", ClocksCodec.decode(ClocksCodec.encode(ClocksState(timers = listOf(t)))), ClocksState(timers = listOf(t)) to emptyList<String>())
        val rich = ClocksState(
            timers = listOf(
                t,
                TimerItem("b", "", 5_000, TimerPhase.PAUSED, 1, 65_000, null, 0, 0, 7, -5, null),
                TimerItem("c", "麵 \uD83C\uDF5C", 359_999_000, TimerPhase.RINGING, 0, 60_000, Anchor(-86_400_000, W0 - 1, Int.MIN_VALUE), W0 + 9, 20, 20, 0, null),
                TimerItem("d", "x".repeat(40), 1_000),
            ),
            presets = listOf(Preset("p1", "Tea", 180_000), Preset("p2", "tea time", 180_000)),
            lastFinished = LastTimer(1_000, "x", 0, null),
            stopwatch = StopwatchState(StopwatchPhase.RUNNING, 12_345, Anchor(Anchor.LIMIT, -Anchor.LIMIT, Int.MAX_VALUE), listOf(0, 0, 10_000)),
            cities = listOf("tz:Asia/Taipei", "城市:台北"), lastTab = 3)
        T.eq("c.rich-roundtrip", ClocksCodec.decode(ClocksCodec.encodeText(rich, true)), rich to emptyList<String>())
    }

    private fun timers() {
        T.eq("c.t.bad-id", one("{'id':'','lengthMs':60000}"), ClocksState() to listOf("clocks.timers[0] dropped: bad:id"))
        T.eq("c.t.bidi-id", one("{'id':'a\\u202e','lengthMs':60000}").first.timers.size, 0)
        T.eq("c.t.len-1500", one("{'id':'a','lengthMs':1500}"), ClocksState() to listOf("clocks.timers[0] dropped: bad:lengthMs"))
        T.eq("c.t.len-string", one("{'id':'a','lengthMs':'60000'}").first.timers.size, 0)
        T.eq("c.t.len-over-max", one("{'id':'a','lengthMs':360000000}").first.timers.size, 0)
        T.eq("c.t.len-whole-double", one("{'id':'a','lengthMs':60000.0}"), ClocksState(timers = listOf(TimerItem("a", lengthMs = 60_000))) to emptyList<String>())
        T.eq("c.t.len-fraction", one("{'id':'a','lengthMs':60000.5}").first.timers.size, 0)
        val p = one("{'id':'a','lengthMs':60000,'phase':'running','remainingMs':30000,'roundMs':60000}")
        T.test("c.t.running-no-anchor-paused") { p.first.timers[0].phase == TimerPhase.PAUSED && p.first.timers[0].remainingMs == 30_000L &&
            p.second == listOf("clocks.timers[0] running without a valid anchor: paused") }
        val r0 = one("{'id':'a','lengthMs':60000,'phase':'running','remainingMs':0}")
        T.test("c.t.running-no-anchor-bad-remaining") { r0.first.timers[0] == TimerItem("a", lengthMs = 60_000) && r0.second == listOf("clocks.timers[0] running without a valid anchor: reset") }
        val big = one("{'id':'a','lengthMs':60000,'phase':'running','remainingMs':30000,'roundMs':60000,'anchor':{'elapsedMs':10000000000000000,'wallMs':1,'bootId':1}}")
        T.test("c.t.anchor-out-of-range") { big.first.timers[0].phase == TimerPhase.PAUSED && big.second.size == 2 && big.second[0] == "clocks.timers[0].anchor invalid: none" }
        T.eq("c.t.anchor-bootId-not-int", one("{'id':'a','lengthMs':60000,'phase':'running','remainingMs':30000,'roundMs':60000,'anchor':{'elapsedMs':1,'wallMs':1,'bootId':4294967296}}").first.timers[0].phase, TimerPhase.PAUSED)
        val ok = one("{'id':'a','lengthMs':60000,'phase':'running','remainingMs':30000,'roundMs':60000,'anchor':$A,'round':1}")
        T.eq("c.t.running-ok", ok, ClocksState(timers = listOf(TimerItem("a", "", 60_000, TimerPhase.RUNNING, 30_000, 60_000, Anchor(5_000, W0, 3)))) to emptyList<String>())
        val ring = one("{'id':'a','lengthMs':60000,'phase':'ringing','remainingMs':5,'roundMs':60000,'anchor':$A,'ringingSinceWall':$W0}")
        T.eq("c.t.ringing-ok", ring, ClocksState(timers = listOf(TimerItem("a", "", 60_000, TimerPhase.RINGING, 0, 60_000, Anchor(5_000, W0, 3), W0))) to emptyList<String>())
        T.eq("c.t.ringing-no-anchor", one("{'id':'a','lengthMs':60000,'phase':'ringing','roundMs':60000}"),
            ClocksState(timers = listOf(TimerItem("a", lengthMs = 60_000))) to listOf("clocks.timers[0] ringing without a valid anchor: dismissed"))
        T.eq("c.t.paused-remaining-0", one("{'id':'a','lengthMs':60000,'phase':'paused','remainingMs':0,'roundMs':60000}"),
            ClocksState(timers = listOf(TimerItem("a", lengthMs = 60_000))) to listOf("clocks.timers[0].remainingMs invalid: reset"))
        val rf = one("{'id':'a','lengthMs':60000,'phase':'paused','remainingMs':90000,'roundMs':5}")
        T.test("c.t.roundMs-fixed") { rf.first.timers[0].roundMs == 90_000L && rf.second == listOf("clocks.timers[0].roundMs invalid: fixed") }
        val rf2 = one("{'id':'a','lengthMs':60000,'phase':'paused','remainingMs':1000}")
        T.test("c.t.roundMs-missing") { rf2.first.timers[0].roundMs == 60_000L && rf2.second.size == 1 }
        T.eq("c.t.idle-junk-silent", one("{'id':'a','lengthMs':60000,'phase':'idle','remainingMs':5,'roundMs':7,'anchor':$A,'ringingSinceWall':9,'round':1}"),
            ClocksState(timers = listOf(TimerItem("a", lengthMs = 60_000))) to emptyList<String>())
        T.eq("c.t.phase-unknown", one("{'id':'a','lengthMs':60000,'phase':'boiling'}").second, listOf("clocks.timers[0].phase invalid: idle"))
        T.eq("c.t.phase-missing", one("{'id':'a','lengthMs':60000}").second, emptyList<String>())
        T.eq("c.t.duplicate-id", dec(doc("[{'id':'a','lengthMs':60000},{'id':'a','lengthMs':5000}]")),
            ClocksState(timers = listOf(TimerItem("a", lengthMs = 60_000))) to listOf("clocks.timers[1] dropped: duplicate id"))
        val many = dec(doc("[" + (0..20).joinToString(",") { "{'id':'t$it','lengthMs':1000}" } + "]"))
        T.test("c.t.21-timers") { many.first.timers.size == 20 && many.second == listOf("clocks.timers[20] dropped: more than 20 timers") }
        val nm = one("{'id':'a','lengthMs':60000,'name':'Tea\\u202e '}")
        T.test("c.t.name-repaired") { nm.first.timers[0].name == "Tea" && nm.second == listOf("clocks.timers[0].name repaired (too long or bad characters)") }
        T.eq("c.t.name-number", one("{'id':'a','lengthMs':60000,'name':5}").second, listOf("clocks.timers[0].name invalid: none"))
        val rp = one("{'id':'a','lengthMs':60000,'repeatTotal':21}")
        T.test("c.t.repeat-21") { rp.first.timers[0].repeatTotal == 1 && rp.second == listOf("clocks.timers[0].repeatTotal invalid: default used") }
        val rd = one("{'id':'a','lengthMs':60000,'phase':'paused','remainingMs':1000,'roundMs':60000,'repeatTotal':3,'round':4}")
        T.test("c.t.round-over-total") { rd.first.timers[0].round == 1 && rd.second == listOf("clocks.timers[0].round invalid: default used") }
        val us = one("{'id':'a','lengthMs':60000,'phase':'paused','remainingMs':1000,'roundMs':60000,'repeatTotal':0,'round':2147483647}")
        T.test("c.t.until-stopped-big-round") { us.first.timers[0].round == Int.MAX_VALUE && us.second.isEmpty() }
        T.eq("c.t.presetId-bad", one("{'id':'a','lengthMs':60000,'presetId':' x'}").second, listOf("clocks.timers[0].presetId invalid: none"))
        T.eq("c.t.timers-not-array", dec(doc("{}")), ClocksState() to listOf("clocks.timers invalid: none"))
        T.eq("c.t.timer-not-object", dec(doc("[5]")).second, listOf("clocks.timers[0] dropped: not an object"))
        T.eq("c.t.createdWall-out-of-range", one("{'id':'a','lengthMs':60000,'createdWall':1000000000000000001}").second, listOf("clocks.timers[0].createdWall invalid: default used"))
    }

    private fun presetsCities() {
        T.eq("c.p.not-array", dec(doc(extra = ",'presets':5")), ClocksState() to listOf("clocks.presets invalid: defaults"))
        T.eq("c.p.empty", dec(doc(extra = ",'presets':[]")), ClocksState(presets = emptyList()) to emptyList<String>())
        T.eq("c.p.missing", dec(doc()).first.presets, Presets.DEFAULTS)
        val dp = dec(doc(extra = ",'presets':[{'id':'a','name':'Tea','lengthMs':60000},{'id':'b','name':'TEA','lengthMs':60000},{'id':'a','name':'x','lengthMs':1000}]"))
        T.test("c.p.duplicates") { dp.first.presets == listOf(Preset("a", "Tea", 60_000)) &&
            dp.second == listOf("clocks.presets[1] dropped: duplicate preset", "clocks.presets[2] dropped: duplicate id") }
        val pm = dec(doc(extra = ",'presets':[" + (1..25).joinToString(",") { "{'id':'p$it','lengthMs':${it * 1000}}" } + "]"))
        T.test("c.p.25") { pm.first.presets.size == 24 && pm.second == listOf("clocks.presets[24] dropped: more than 24 presets") }
        T.eq("c.p.bad-length", dec(doc(extra = ",'presets':[{'id':'a','lengthMs':0}]")).second, listOf("clocks.presets[0] dropped: bad:lengthMs"))
        val cs = dec(doc(extra = ",'cities':['a','', 'a', 7,'b']"))
        T.test("c.city.bad-and-dup") { cs.first.cities == listOf("a", "b") && cs.second == listOf("clocks.cities[1] dropped: bad key", "clocks.cities[2] dropped: duplicate", "clocks.cities[3] dropped: bad key") }
        val c31 = dec(doc(extra = ",'cities':[" + (0..30).joinToString(",") { "'c$it'" } + "]"))
        T.test("c.city.31") { c31.first.cities.size == 30 && c31.second == listOf("clocks.cities[30] dropped: more than 30 cities") }
        T.eq("c.city.not-array", dec(doc(extra = ",'cities':'x'")).second, listOf("clocks.cities invalid: none"))
        T.eq("c.tab.7", dec(doc(extra = ",'lastTab':7")), ClocksState() to listOf("clocks.lastTab invalid: default used"))
        T.eq("c.tab.string", dec(doc(extra = ",'lastTab':'3'")).second, listOf("clocks.lastTab invalid: default used"))
        T.eq("c.tab.ok", dec(doc(extra = ",'lastTab':1")).first.lastTab, 1)
    }

    private fun lastAndStopwatch() {
        T.eq("c.last.bad-length", dec(doc(extra = ",'lastFinished':{'lengthMs':0}")), ClocksState() to listOf("clocks.lastFinished invalid: none"))
        T.eq("c.last.bad-timerId", dec(doc(extra = ",'lastFinished':{'lengthMs':60000,'name':'Tea','repeatTotal':2,'timerId':' b'}")),
            ClocksState(lastFinished = LastTimer(60_000, "Tea", 2, null)) to listOf("clocks.lastFinished.timerId invalid: none"))
        T.eq("c.last.ok", dec(doc(extra = ",'lastFinished':{'lengthMs':60000,'timerId':'t1'}")).first.lastFinished, LastTimer(60_000, "", 1, "t1"))
        T.eq("c.last.not-object", dec(doc(extra = ",'lastFinished':[1]")).second, listOf("clocks.lastFinished invalid: none"))
        T.eq("c.sw.bad-phase", dec(doc(extra = ",'stopwatch':{'phase':'x','accumulatedMs':5}")), ClocksState() to listOf("clocks.stopwatch.phase invalid: reset"))
        T.eq("c.sw.not-object", dec(doc(extra = ",'stopwatch':3")).second, listOf("clocks.stopwatch invalid: reset"))
        T.eq("c.sw.running-no-anchor", dec(doc(extra = ",'stopwatch':{'phase':'running','accumulatedMs':5000,'laps':[1000]}")),
            ClocksState(stopwatch = StopwatchState(StopwatchPhase.PAUSED, 5_000, null, listOf(1_000))) to listOf("clocks.stopwatch running without a valid anchor: paused"))
        T.eq("c.sw.laps-decreasing", dec(doc(extra = ",'stopwatch':{'phase':'paused','accumulatedMs':9000,'laps':[5000,3000,8000,-1,'x']}")),
            ClocksState(stopwatch = StopwatchState(StopwatchPhase.PAUSED, 9_000, null, listOf(5_000, 8_000))) to
                listOf("clocks.stopwatch.laps[1] dropped", "clocks.stopwatch.laps[3] dropped", "clocks.stopwatch.laps[4] dropped"))
        T.eq("c.sw.acc-below-lap", dec(doc(extra = ",'stopwatch':{'phase':'paused','accumulatedMs':2000,'laps':[8000]}")),
            ClocksState(stopwatch = StopwatchState(StopwatchPhase.PAUSED, 8_000, null, listOf(8_000))) to listOf("clocks.stopwatch.accumulatedMs below the last lap: raised"))
        T.eq("c.sw.idle-junk-silent", dec(doc(extra = ",'stopwatch':{'phase':'idle','accumulatedMs':5,'laps':[1,2],'anchor':$A}")), ClocksState() to emptyList<String>())
        val k = dec(doc(extra = ",'stopwatch':{'phase':'paused','accumulatedMs':5000,'laps':[" + (1..1001).joinToString(",") { "$it" } + "]}"))
        T.test("c.sw.1001-laps") { k.first.stopwatch.laps.size == 999 && k.second == listOf("clocks.stopwatch.laps: more than 999, rest dropped") }
        T.eq("c.sw.running-ok", dec(doc(extra = ",'stopwatch':{'phase':'running','accumulatedMs':0,'anchor':$A,'laps':[]}")).first.stopwatch,
            StopwatchState(StopwatchPhase.RUNNING, 0, Anchor(5_000, W0, 3), emptyList()))
    }

    private fun backup() {
        val s = ClocksState(
            timers = listOf(TimerItem("a", "Tea", 60_000, TimerPhase.RUNNING, 30_000, 60_000, Anchor(1, W0, 1), 0, 3, 2, W0)),
            presets = listOf(Preset("default-1m", "", 60_000)), cities = listOf("tz:Asia/Taipei"),
            stopwatch = StopwatchState(StopwatchPhase.PAUSED, 5, null, emptyList()), lastTab = 2)
        T.eq("c.backup.golden", MiniJson.write(ClocksCodec.backupOf(s)), j(
            "{'version':1,'presets':[{'id':'default-1m','name':'','lengthMs':60000}],'timers':[{'id':'a','name':'Tea','lengthMs':60000,'repeatTotal':3}],'cities':['tz:Asia/Taipei']}"))
        T.eq("c.backup.empty", MiniJson.write(ClocksCodec.backupOf(ClocksState(presets = emptyList()))), j("{'version':1,'presets':[],'timers':[],'cities':[]}"))
    }

    private fun sec(s: String) = (MiniJson.parse(j(s)) as JsonParse.Ok).value

    private fun restore() {
        val run = TimerItem("r", "Run", 10_000, TimerPhase.RUNNING, 5_000, 10_000, Anchor(1, W0, 1))
        val idle = TimerItem("i", "Idle", 20_000)
        val sw = StopwatchState(StopwatchPhase.PAUSED, 77, null, listOf(70))
        val cur = ClocksState(timers = listOf(idle, run), cities = listOf("x"), stopwatch = sw, lastFinished = LastTimer(1_000), lastTab = 2)
        val section = sec("{'version':1,'presets':[{'id':'p','name':'Tea','lengthMs':180000}],'timers':[{'id':'b','name':'B','lengthMs':30000,'repeatTotal':2},{'id':'r','lengthMs':1000}],'cities':['y']}")
        val (rp, wr) = ClocksCodec.restoreFrom(section, cur, RestoreMode.REPLACE, W0 + 5)
        T.eq("c.r.replace.timers", rp.timers, listOf(run, TimerItem("b", "B", 30_000, repeatTotal = 2, createdWall = W0 + 5)))
        T.eq("c.r.replace.presets", rp.presets, listOf(Preset("p", "Tea", 180_000)))
        T.eq("c.r.replace.cities", rp.cities, listOf("y"))
        T.eq("c.r.replace.warnings", wr, listOf("clocks timer r skipped: a running timer has that id"))
        T.test("c.r.replace.untouched") { rp.stopwatch == sw && rp.lastFinished == LastTimer(1_000) && rp.lastTab == 2 }
        val (kp, wk) = ClocksCodec.restoreFrom(sec("{'version':1,'timers':[]}"), cur, RestoreMode.REPLACE)
        T.test("c.r.replace.missing-keys-kept") { kp.presets == cur.presets && kp.cities == cur.cities && kp.timers == listOf(run) &&
            wk == listOf("clocks.presets missing: kept", "clocks.cities missing: kept") }
        val curM = cur.copy(presets = listOf(Preset("q", "tea", 180_000)))
        val (mg, wm) = ClocksCodec.restoreFrom(sec("{'version':1,'presets':[{'id':'p','name':'Tea','lengthMs':180000},{'id':'n','lengthMs':5000}],'timers':[{'id':'i','lengthMs':1000},{'id':'z','lengthMs':2000}],'cities':['y','x']}"),
            curM, RestoreMode.MERGE, 9)
        T.eq("c.r.merge.presets", mg.presets, listOf(Preset("q", "tea", 180_000), Preset("n", "", 5_000)))
        T.eq("c.r.merge.timers", mg.timers, listOf(idle, run, TimerItem("z", "", 2_000, createdWall = 9)))
        T.eq("c.r.merge.cities", mg.cities, listOf("x", "y"))
        T.eq("c.r.merge.warnings", wm, emptyList<String>())
        T.eq("c.r.not-object", ClocksCodec.restoreFrom(sec("[1]"), cur, RestoreMode.MERGE), cur to listOf("clocks: not an object: nothing restored"))
        T.eq("c.r.newer", ClocksCodec.restoreFrom(sec("{'version':5,'timers':[]}"), cur, RestoreMode.MERGE).second, listOf("clocks.version 5 is newer: known fields restored"))
        val full = cur.copy(presets = (1..24).map { Preset("f$it", "", it * 1_000L) })
        val (fm, wf) = ClocksCodec.restoreFrom(sec("{'presets':[{'id':'new','lengthMs':99000}]}"), full, RestoreMode.MERGE)
        T.test("c.r.merge.presets-cap") { fm.presets.size == 24 && wf == listOf("clocks presets: more than 24, rest dropped") }
        val (bt, wb) = ClocksCodec.restoreFrom(sec("{'timers':[{'id':'','lengthMs':1000},{'id':'k','lengthMs':1500}]}"), cur, RestoreMode.MERGE)
        T.test("c.r.bad-defs") { bt.timers == cur.timers && wb == listOf("clocks.timers[0] dropped: bad:id", "clocks.timers[1] dropped: bad:lengthMs") }
    }
}
