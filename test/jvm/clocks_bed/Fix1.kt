package com.lulabs.wakelu.test.clocks.bed

import com.lulabs.wakelu.clocks.bed.BedtimePlan
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Pending
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Plan
import java.io.File
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

/*
 * Review-fix wave 1 (fix lane F4) cases for lane X:
 *  - R1-N5: keepPosted no longer drops a posted reminder merely because a test / non-MAIN ring is next; it goes only when
 *    the MAIN ring it was posted for is gone or changed (or switch off / Not tonight / rang). Table cases for
 *    keepPosted + postedPendingAt, and a seeded NIGHT SIMULATION that replays Bedtime.armLocked's decision sequence
 *    (plan -> keepPosted(+postedPendingAt) -> postNow) over random evenings with test alarms, other alarms' snoozes,
 *    edits, deletes, skips, switch-off and Not tonight. Properties: P1 never dropped (no A-changing event yet and
 *    before the ring = still shown), P2 never stray (shown = about a pending MAIN ring, switch on, not dismissed).
 *    Probe: the pre-fix rule (no pending lookup) must violate P1 in some scenario, or the simulation proves nothing.
 *  - R2-S4 / R2-N8: the zh strings, read from the tree's resource files (EN = zh names, same placeholders, Big5-clean),
 *    rendered with the base zh fmt_until_* values: 「…會在 7 小時 10 分鐘後響起」, never 後後.
 */
object Fix1 {
    private val LA = F.LA
    private val R = F.at("2026-11-10T06:45")
    private val K = F.key(1, R)
    private val REM = F.at("2026-11-09T22:30")
    private val NOW = REM + F.MIN

    var simScenarios = 0
    var simRearms = 0L
    var simPostedThenNonMain = 0
    var simOldRuleDrops = 0
    var simP1 = 0
    var simP2 = 0
    private val kinds = LinkedHashMap<String, Int>()

    fun stats(): String = "sim scenarios=$simScenarios rearms=$simRearms postedThenTestOrSnooze=$simPostedThenNonMain " +
        "P1violations=$simP1 P2violations=$simP2 oldRuleDrops=$simOldRuleDrops events=$kinds"

    fun run() { keep(); pending(); sim(3000, 0x0BED_F1L); strings() }

    // ------------------------------------------------------------------ keepPosted (R1-N5)
    private fun keep() {
        val t2230 = F.at("2026-11-09T22:40")
        val testKey = F.key(9, t2230)
        fun kp(en: Boolean = true, el: Boolean = false, next: String? = testKey, ring: Long? = t2230, posted: String? = K,
               dis: String? = null, now: Long = NOW, pend: Long? = R) =
            BedtimePlan.keepPosted(en, el, next, ring, posted, dis, now, pend)
        T.eq("fx1.keep.test.next.main.still.pending", kp(), true)
        T.eq("fx1.keep.snooze.of.other.alarm.next", kp(next = F.key(2, F.at("2026-11-09T23:10")), ring = F.at("2026-11-09T23:10")), true)
        T.eq("fx1.keep.test.next.after.bedtime", kp(now = F.at("2026-11-10T00:10")), true)
        T.eq("fx1.keep.test.next.main.gone", kp(pend = null), false)
        T.eq("fx1.keep.test.next.ring.reached", kp(now = R), false)
        T.eq("fx1.keep.test.next.ring.passed", kp(now = R + F.MIN), false)
        T.eq("fx1.keep.test.next.switch.off", kp(en = false), false)
        T.eq("fx1.keep.test.next.not.tonight", kp(dis = K), false)
        T.eq("fx1.keep.test.next.other.dismissed", kp(dis = F.key(1, R - 24 * F.H)), true)
        T.eq("fx1.keep.test.next.nothing.posted", kp(posted = null), false)
        T.eq("fx1.keep.nothing.next", kp(next = null, ring = null, pend = null), false)
        T.eq("fx1.keep.old.call.without.lookup", BedtimePlan.keepPosted(true, false, testKey, t2230, K, null, NOW), false)
        // eligible next ring: the pending lookup is ignored (an earlier MAIN alarm added since takes over the plan)
        T.eq("fx1.keep.eligible.other.main.takes.over", kp(el = true, next = F.key(3, F.at("2026-11-10T05:30")),
            ring = F.at("2026-11-10T05:30")), false)
        T.eq("fx1.keep.eligible.same.ring", kp(el = true, next = K, ring = R), true)
        T.eq("fx1.keep.eligible.same.ring.no.lookup", kp(el = true, next = K, ring = R, pend = null), true)
        T.eq("fx1.keep.eligible.edited", kp(el = true, next = F.key(1, R + 15 * F.MIN), ring = R + 15 * F.MIN), false)
    }

    // ------------------------------------------------------------------ postedPendingAt (R1-N5)
    private fun pending() {
        val a = Pending(K, R, main = true, test = false)
        val b = Pending(F.key(2, F.at("2026-11-09T23:10")), F.at("2026-11-09T23:10"), main = false, test = false)
        val t = Pending(F.key(9, F.at("2026-11-09T22:40")), F.at("2026-11-09T22:40"), main = true, test = true)
        T.eq("fx1.pend.null.key", BedtimePlan.postedPendingAt(null, listOf(a)), null)
        T.eq("fx1.pend.empty", BedtimePlan.postedPendingAt(K, emptyList()), null)
        T.eq("fx1.pend.match", BedtimePlan.postedPendingAt(K, listOf(t, b, a)), R)
        T.eq("fx1.pend.deleted", BedtimePlan.postedPendingAt(K, listOf(t, b)), null)
        T.eq("fx1.pend.edited", BedtimePlan.postedPendingAt(K, listOf(a.copy(key = F.key(1, R + 15 * F.MIN), atMs = R + 15 * F.MIN))), null)
        T.eq("fx1.pend.skipped.to.tomorrow", BedtimePlan.postedPendingAt(K, listOf(a.copy(key = F.key(1, R + 24 * F.H), atMs = R + 24 * F.H))), null)
        T.eq("fx1.pend.no.longer.main", BedtimePlan.postedPendingAt(K, listOf(a.copy(main = false))), null)
        T.eq("fx1.pend.test.alarm.never", BedtimePlan.postedPendingAt(t.key, listOf(t)), null)
        T.eq("fx1.pend.other.alarm.same.instant", BedtimePlan.postedPendingAt(K, listOf(a.copy(key = F.key(5, R)))), null)
        T.eq("fx1.pend.scans.all", BedtimePlan.postedPendingAt(K, listOf(a.copy(main = false), a)), R)
    }

    // ------------------------------------------------------------------ night simulation (R1-N5 oracle)
    private enum class Ev { TEST, SNOOZE, EDIT, DELETE, SKIP, OFF, NOT_TONIGHT }
    private class E(val kind: Ev, val at: Long, val until: Long = 0)   // TEST/SNOOZE: pending from [at] until it rings at [until]

    private val ZONES = listOf("America/Los_Angeles", "Asia/Taipei", "Europe/London", "Australia/Lord_Howe", "Asia/Kathmandu")
        .map { ZoneId.of(it) }

    private class Ring(val key: String, val at: Long, val main: Boolean, val test: Boolean)

    private fun sim(count: Int, seed: Long) {
        val rnd = Random(seed)
        repeat(count) {
            val z = ZONES[rnd.nextInt(ZONES.size)]
            val date = LocalDate.of(2026, 1, 1).plusDays(rnd.nextInt(730).toLong())
            val ring = ZonedDateTime.of(date, LocalTime.of(5 + rnd.nextInt(4), rnd.nextInt(60)), z).toInstant().toEpochMilli()
            val ringA = Math.floorDiv(ring, F.MIN) * F.MIN
            val goal = 360 + 30 * rnd.nextInt(9)
            val lead = listOf(0, 15, 30, 60)[rnd.nextInt(4)]
            val bed = ringA - goal * F.MIN
            val rem = bed - lead * F.MIN
            if (BedtimePlan.isDaytime(bed, z)) return@repeat
            val events = ArrayList<E>()
            val nEv = 1 + rnd.nextInt(3)
            var left = nEv
            while (left-- > 0) {
                val kind = Ev.values()[if (rnd.nextInt(100) < 55) rnd.nextInt(2) else rnd.nextInt(Ev.values().size)]
                val at = rem - 30 * F.MIN + (rnd.nextDouble() * (ringA - rem + 30 * F.MIN)).toLong()
                val until = if (kind == Ev.TEST || kind == Ev.SNOOZE) minOf(at + (1 + rnd.nextInt(90)) * F.MIN, ringA - F.MIN) else 0
                if ((kind == Ev.TEST || kind == Ev.SNOOZE) && until <= at) continue
                events += E(kind, at, until)
                kinds[kind.name] = (kinds[kind.name] ?: 0) + 1
            }
            simScenarios++
            val delivered = rem + rnd.nextInt(11) * F.MIN + rnd.nextInt(60_000)   // inexact window, up to ~10 min late
            val times = sortedSetOf(delivered, ringA - F.MIN, ringA)
            for (e in events) { times += e.at; if (e.until > 0) { times += e.until; times += e.until + 1 } }
            repeat(4) { times += rem + (rnd.nextDouble() * (ringA - rem)).toLong() }
            val newRule = replay(times.toList(), events, ringA, z, goal, lead, true)
            val oldRule = replay(times.toList(), events, ringA, z, goal, lead, false)
            if (newRule.postedThenNonMain) simPostedThenNonMain++
            simP1 += newRule.p1; simP2 += newRule.p2
            if (oldRule.p1 > 0) simOldRuleDrops++
        }
        T.eq("fx1.sim.P1.never.dropped", simP1, 0)
        T.eq("fx1.sim.P2.never.stray", simP2, 0)
        T.check("fx1.sim.scenarios>=2500", simScenarios >= 2500) { "scenarios=$simScenarios" }
        T.check("fx1.sim.coverage.posted.then.test.or.snooze>=300", simPostedThenNonMain >= 300) { "n=$simPostedThenNonMain" }
        T.check("fx1.sim.probe.pre.fix1.rule.caught", simOldRuleDrops > 0) { "the pre-fix1 rule never dropped a reminder" }
        for (k in Ev.values()) T.check("fx1.sim.coverage.event.${k.name}", (kinds[k.name] ?: 0) >= 100) { "n=${kinds[k.name]}" }
    }

    private class Out(val p1: Int, val p2: Int, val postedThenNonMain: Boolean)

    /** Replays Bedtime.armLocked's decisions at each rearm instant; [fix1] = keepPosted gets postedPendingAt. */
    private fun replay(times: List<Long>, events: List<E>, ringA0: Long, z: ZoneId, goal: Int, lead: Int, fix1: Boolean): Out {
        var shown = false; var shownKey: String? = null; var shownAt = 0L
        var lastPosted: String? = null
        var p1 = 0; var p2 = 0; var postedThenNonMain = false
        for (now in times) {
            simRearms++
            // the world at `now`
            var aAt: Long? = ringA0
            var enabled = true; var dismissed: String? = null; var changed = false
            for (e in events) if (e.at <= now) when (e.kind) {
                Ev.EDIT -> { aAt = aAt?.plus(15 * F.MIN); changed = true }
                Ev.DELETE -> { aAt = null; changed = true }
                Ev.SKIP -> { aAt = aAt?.plus(24 * F.H); changed = true }
                Ev.OFF -> { enabled = false; changed = true }
                Ev.NOT_TONIGHT -> { dismissed = F.key(1, ringA0); changed = true }
                else -> {}
            }
            val rings = ArrayList<Ring>()
            aAt?.let { if (it > now) rings += Ring(F.key(1, it), it, main = true, test = false) }
            var b: Ring = Ring(F.key(2, ringA0 + 2 * F.H), ringA0 + 2 * F.H, main = true, test = false)
            for (e in events) {
                if (e.kind == Ev.TEST && now >= e.at && now < e.until) rings += Ring(F.key(9, e.until), e.until, main = true, test = true)
                if (e.kind == Ev.SNOOZE && now >= e.at && now < e.until) b = Ring(F.key(2, e.until), e.until, main = false, test = false)
            }
            rings += b
            val next = rings.minByOrNull { it.at }
            val eligible = next != null && next.main && !next.test
            // the notification's own timeout (setTimeoutAfter(ring - now))
            if (shown && now >= shownAt) shown = false
            val plan = BedtimePlan.plan(next?.at, next?.key, eligible, now, z, goal, lead, dismissed, enabled)
            val pend = rings.map { Pending(it.key, it.at, it.main, it.test) }
            val postedAt = if (fix1 && !eligible && enabled && lastPosted != null) BedtimePlan.postedPendingAt(lastPosted, pend) else null
            if (!BedtimePlan.keepPosted(enabled, eligible, next?.key, next?.at, lastPosted, dismissed, now, postedAt)) shown = false
            if (next != null && plan is Plan.At && BedtimePlan.postNow(plan, lastPosted, now)) {
                lastPosted = plan.ringKey; shown = true; shownKey = plan.ringKey; shownAt = plan.ringAtMs
            }
            if (shown && shownKey == F.key(1, ringA0) && !eligible) postedThenNonMain = true
            // P1: posted for A's original ring, nothing changed A, A not reached -> still shown
            if (lastPosted == F.key(1, ringA0) && !changed && now < ringA0 && !shown) p1++
            // P2: shown -> about a pending non-test MAIN ring, switch on, not dismissed
            if (shown && !(enabled && dismissed != shownKey && rings.any { it.key == shownKey && it.main && !it.test })) p2++
        }
        return Out(p1, p2, postedThenNonMain)
    }

    // ------------------------------------------------------------------ zh strings (R2-S4, R2-N8)
    private fun root(): File? {
        System.getProperty("wakelu.root")?.let { File(it) }?.takeIf { File(it, "app/src/main/res").isDirectory }?.let { return it }
        return null
    }

    private fun unesc(v: String): String {
        var s = v.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        return s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("\\@", "@")
    }

    /** name -> value (plurals: name#quantity -> value). */
    fun readRes(f: File): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val text = f.readText(Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .forEach { out[it.groupValues[1]] = unesc(it.groupValues[2]) }
        Regex("<plurals name=\"([^\"]+)\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { p ->
            Regex("<item quantity=\"([a-z]+)\">(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(p.groupValues[2])
                .forEach { out[p.groupValues[1] + "#" + it.groupValues[1]] = unesc(it.groupValues[2]) }
        }
        return out
    }

    private fun base(k: String) = k.substringBefore('#')
    private fun ph(v: String): List<String> = Regex("%(\\d+\\$)?[sd]").findAll(v).map { it.value }.toList().sorted()

    private fun strings() {
        val r = root()
        T.check("fx1.str.tree.found", r != null) { "-Dwakelu.root not set to a tree (tools/clocks_bed_test.sh passes it)" }
        if (r == null) return
        val res = File(r, "app/src/main/res")
        val en = readRes(File(res, "values/strings_clocks_x.xml"))
        val zh = readRes(File(res, "values-zh-rTW/strings_clocks_x.xml"))
        val fmt = readRes(File(res, "values-zh-rTW/strings_fmt.xml"))
        T.eq("fx1.str.names.en.eq.zh", en.keys.map(::base).toSortedSet(), zh.keys.map(::base).toSortedSet())
        T.eq("fx1.str.names.count", zh.keys.map(::base).toSet().size, 43)
        val phBad = zh.keys.filter { k -> en.containsKey(k) && ph(en[k]!!) != ph(zh[k]!!) } +
            zh.keys.filter { it.contains('#') }.filter { k -> ph(zh[k]!!) != ph(en[base(k) + "#other"] ?: "") }
        T.eq("fx1.str.placeholders.same", phBad, emptyList<String>())
        // Big5 family (Java's Big5 and its CP950 superset differ on a few symbols such as U+00B7; both reject every
        // simplified-only character). The authoritative check is Python's s.encode('big5'), recorded in fix1-record.md.
        val encs = listOf("Big5", "x-windows-950").mapNotNull { n -> try { Charset.forName(n) } catch (t: Throwable) { null } }
        T.check("fx1.str.big5.charset.available", encs.isNotEmpty()) { "no Big5 charset in this JVM" }
        fun big5ok(v: String) = v.all { c -> encs.any { it.newEncoder().canEncode(c) } }
        T.eq("fx1.str.zh.big5.clean", zh.filter { !big5ok(it.value) }.keys.toList(), emptyList<String>())
        T.eq("fx1.str.zh.no.U30FB", zh.filter { it.value.contains('\u30FB') }.keys.toList(), emptyList<String>())
        // R2-S4
        T.eq("fx1.str.n_text.zh", zh["clocks_x_n_text"], "%2\$s 的鬧鐘響起前，睡滿 %1\$s")
        T.eq("fx1.str.n_text.zh.render", String.format(zh["clocks_x_n_text"]!!, "8 小時", "上午 6:45"), "上午 6:45 的鬧鐘響起前，睡滿 8 小時")
        T.eq("fx1.str.n_text.zh.render.24h", String.format(zh["clocks_x_n_text"]!!, "7 小時 30 分鐘", "06:45"), "06:45 的鬧鐘響起前，睡滿 7 小時 30 分鐘")
        T.eq("fx1.str.n_text.en.unchanged", en["clocks_x_n_text"], "Get %1\$s of sleep before your %2\$s alarm")
        // R2-N8: %2$s = Fmt.until (zh fmt_until_*), which already ends in 後 / 內
        val late = zh["clocks_x_n_text_late"]!!
        T.eq("fx1.str.late.zh", late, "%1\$s 的鬧鐘會在 %2\$s響起")
        T.eq("fx1.str.late.zh.render.hm", String.format(late, "上午 6:45", String.format(fmt["fmt_until_hm"]!!, 7, 10)),
            "上午 6:45 的鬧鐘會在 7 小時 10 分鐘後響起")
        val untils = listOf(String.format(fmt["fmt_until_now"]!!), String.format(fmt["fmt_until_m"]!!, 40),
            String.format(fmt["fmt_until_h"]!!, 7), String.format(fmt["fmt_until_hm"]!!, 7, 10),
            String.format(fmt["fmt_until_d"]!!, 1), String.format(fmt["fmt_until_dh"]!!, 1, 2))
        for ((i, u) in untils.withIndex()) {
            val s = String.format(late, "06:45", u)
            T.check("fx1.str.late.zh.until$i.one.suffix", !s.contains("後後") && (s.endsWith("後響起") || s.endsWith("內響起")) &&
                s.startsWith("06:45 的鬧鐘會在 ") && !s.contains("  ")) { s }
        }
        T.eq("fx1.str.not_tonight.zh", zh["clocks_x_n_not_tonight"], "今晚不提醒")
        T.check("fx1.str.not_tonight.matches.preview", zh["clocks_x_pv_dismissed"]!!.startsWith(zh["clocks_x_n_not_tonight"]!!)) { zh["clocks_x_pv_dismissed"]!! }
    }
}
