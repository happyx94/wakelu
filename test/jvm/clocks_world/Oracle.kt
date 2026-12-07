package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityFold
import com.lulabs.wakelu.clocks.world.CityIndex
import com.lulabs.wakelu.clocks.world.Converter
import com.lulabs.wakelu.clocks.world.WorldMath
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.zone.ZoneRules
import java.util.Random

/*
 * Property tests against brute-force oracles (fixed seeds, deterministic):
 *  ORACLE  every zone of ZoneId.getAvailableZoneIds() x N random instants (2000-01-01 .. 2041-01-01) x homes
 *          {America/Los_Angeles, Asia/Taipei, UTC}: offsetVsHomeMin, dayDelta, localDateTime vs ZonedDateTime.
 *  SCAN    every 6th instant of each zone (>= 20,000 pairs): nextTransition vs a minute-by-minute getOffset scan of the
 *          whole 60-day window (all tz transitions sit on whole minutes since 1972).
 *  OUTLOOK homeChangesToo vs a minute scan of offsetVsHome over the window, for random DST-zone pairs.
 *  BOUND   min / max UTC offset of all zones 2000-2040 by walking transitions: spread <= 26 h (the dayDelta proof).
 *  CONV    Converter.steps properties over random zones / nows / steps / ranges.
 *  FUZZ    random queries on both catalogues: no throw, <= limit, no duplicate keys or (name, rules), deterministic,
 *          limit-prefix property.
 */
object Oracle {
    class Cfg(val instants: Int, val scanEvery: Int, val outlook: Int, val conv: Int, val fuzz: Int)

    val FULL = Cfg(instants = 200, scanEvery = 6, outlook = 1000, conv = 4000, fuzz = 20000)
    val QUICK = Cfg(instants = 20, scanEvery = 20, outlook = 50, conv = 300, fuzz = 2000)

    private val START = W.u(2000, 1, 1)
    private val END = W.u(2041, 1, 1)
    private val HOMES = listOf("America/Los_Angeles", "Asia/Taipei", "UTC").map { ZoneId.of(it) }

    val lines = ArrayList<String>()
    var failures = 0
    private val samples = ArrayList<String>()
    private fun fail(msg: String) { failures++; if (samples.size < 40) samples += msg }
    fun failureSamples(): List<String> = samples

    private fun zones(): List<ZoneId> = ZoneId.getAvailableZoneIds().sorted().map { ZoneId.of(it) }

    private fun instantsFor(seed: Long, n: Int): LongArray {
        val r = Random(seed)
        return LongArray(n) { START + (r.nextDouble() * (END - START)).toLong() }
    }

    fun run(cfg: Cfg) {
        oracle(cfg)
        scan(cfg)
        outlook(cfg)
        bound()
        converter(cfg)
        fuzz(cfg)
    }

    private fun oracle(cfg: Cfg) {
        val t0 = System.currentTimeMillis()
        var n = 0; var bad = 0; var minDay = 0; var maxDay = 0
        for ((zi, zone) in zones().withIndex()) {
            val inst = instantsFor(1000L + zi, cfg.instants)
            for (t in inst) {
                val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(t), zone)
                for (home in HOMES) {
                    n++
                    val hdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(t), home)
                    val expOff = ChronoUnit.MINUTES.between(hdt.toLocalDateTime(), zdt.toLocalDateTime()).toInt()
                    val expDay = ChronoUnit.DAYS.between(hdt.toLocalDate(), zdt.toLocalDate()).toInt()
                    val off = WorldMath.offsetVsHomeMin(zone, home, t)
                    val day = WorldMath.dayDelta(zone, home, t)
                    val ldt = WorldMath.localDateTime(zone, t)
                    if (off != expOff || day != expDay || ldt != zdt.toLocalDateTime()) {
                        bad++; fail("ORACLE $zone/$home@$t off=$off/$expOff day=$day/$expDay ldt=$ldt/${zdt.toLocalDateTime()}")
                    }
                    if (day < minDay) minDay = day
                    if (day > maxDay) maxDay = day
                }
            }
        }
        lines += "ORACLE n=$n failures=$bad zones=${zones().size} instants/zone=${cfg.instants} homes=3 dayDeltaRange=[$minDay,$maxDay] ms=${System.currentTimeMillis() - t0}"
    }

    /** First instant (ms) in (from, from + days] where the offset differs from the offset at [from], minute resolution. */
    private fun scanFirst(rules: ZoneRules, from: Long, days: Int): Long? {
        val startOff = rules.getOffset(Instant.ofEpochMilli(from)).totalSeconds
        val endSec = Math.floorDiv(from, 1000L) + days * 86_400L
        var s = Math.floorDiv(from, 60_000L) * 60L + 60L // first whole minute strictly after `from`
        while (s <= endSec) {
            if (rules.getOffset(Instant.ofEpochSecond(s)).totalSeconds != startOff) return s * 1000L
            s += 60L
        }
        return null
    }

    private fun scan(cfg: Cfg) {
        val t0 = System.currentTimeMillis()
        var n = 0; var bad = 0; var found = 0
        for ((zi, zone) in zones().withIndex()) {
            val rules = zone.rules
            val inst = instantsFor(1000L + zi, cfg.instants)
            var i = 0
            while (i < inst.size) {
                val t = inst[i]; i += cfg.scanEvery
                n++
                val exp = scanFirst(rules, t, WorldMath.DEFAULT_WINDOW_DAYS)
                val tr = WorldMath.nextTransition(zone, t)
                var ok = (exp == null && tr == null) || (exp != null && tr != null && tr.atEpochMs == exp)
                if (ok && tr != null) {
                    found++
                    val before = rules.getOffset(Instant.ofEpochMilli(tr.atEpochMs - 1000)).totalSeconds
                    val after = rules.getOffset(Instant.ofEpochMilli(tr.atEpochMs)).totalSeconds
                    val date = LocalDateTime.ofInstant(Instant.ofEpochMilli(tr.atEpochMs), zone).toLocalDate()
                    ok = tr.offsetBeforeSec == before && tr.offsetAfterSec == after && tr.localDateAfter == date &&
                        tr.localDateTimeAfter == LocalDateTime.ofInstant(Instant.ofEpochMilli(tr.atEpochMs), zone)
                }
                if (!ok) { bad++; fail("SCAN $zone@$t exp=$exp got=$tr") }
            }
        }
        lines += "SCAN n=$n failures=$bad withTransition=$found windowDays=${WorldMath.DEFAULT_WINDOW_DAYS} step=1min ms=${System.currentTimeMillis() - t0}"
    }

    private fun outlook(cfg: Cfg) {
        val t0 = System.currentTimeMillis()
        val r = Random(4242)
        val dstZones = zones().filter { z -> WorldMath.transitionsWithin(z, W.u(2026, 1, 1), 365).isNotEmpty() }
        val homes = listOf("America/Los_Angeles", "Asia/Taipei", "UTC", "Europe/London", "Australia/Sydney", "America/Santiago",
            "Australia/Lord_Howe", "America/New_York", "Pacific/Chatham", "Africa/Casablanca").map { ZoneId.of(it) }
        var n = 0; var bad = 0; var changed = 0
        repeat(cfg.outlook) { k ->
            val city = dstZones[r.nextInt(dstZones.size)]
            val home = homes[r.nextInt(homes.size)]
            // Half of the instants just before a city/home transition (exercise the interesting cases).
            var t = START + (r.nextDouble() * (END - START)).toLong()
            if (k % 2 == 0) {
                val tr = WorldMath.nextTransition(if (r.nextBoolean()) city else home, t, 400)
                if (tr != null) t = tr.atEpochMs - (r.nextDouble() * 50 * W.DAY).toLong() - 1
            }
            n++
            val o = WorldMath.homeChangesToo(city, home, t)
            // Brute force: minute scan of offsetVsHome.
            val cr = city.rules; val hr = home.rules
            fun vs(sec: Long) = (cr.getOffset(Instant.ofEpochSecond(sec)).totalSeconds - hr.getOffset(Instant.ofEpochSecond(sec)).totalSeconds) / 60
            val start = WorldMath.offsetVsHomeMin(city, home, t)
            val endSec = Math.floorDiv(t, 1000L) + WorldMath.DEFAULT_WINDOW_DAYS * 86_400L
            var s = Math.floorDiv(t, 60_000L) * 60L + 60L
            var exp: Long? = null; var expVal: Int? = null
            while (s <= endSec) { val v = vs(s); if (v != start) { exp = s * 1000L; expVal = v; break }; s += 60L }
            val cityTr = WorldMath.nextTransition(city, t)
            val homeTr = WorldMath.nextTransition(home, t)
            val expHome = if (homeTr != null && (cityTr == null || homeTr.atEpochMs <= cityTr.atEpochMs)) homeTr else null
            var ok = o.changeAtEpochMs == exp && o.offsetVsHomeAfterMin == expVal && o.city == cityTr && o.home == expHome &&
                ((exp == null) == (o.changedBy == null))
            if (ok && exp != null) {
                changed++
                val byCity = cityTr != null && WorldMath.transitionsWithin(city, t).any { it.atEpochMs == exp }
                val byHome = WorldMath.transitionsWithin(home, t).any { it.atEpochMs == exp }
                val src = when { byCity && byHome -> "BOTH"; byCity -> "CITY"; else -> "HOME" }
                ok = o.changedBy?.name == src
            }
            if (!ok) { bad++; fail("OUTLOOK $city/$home@$t got=$o exp=$exp/$expVal") }
        }
        lines += "OUTLOOK n=$n failures=$bad changed=$changed dstZones=${dstZones.size} ms=${System.currentTimeMillis() - t0}"
    }

    private fun bound() {
        val t0 = System.currentTimeMillis()
        var minOff = Int.MAX_VALUE; var maxOff = Int.MIN_VALUE; var minZ = ""; var maxZ = ""
        for (zone in zones()) {
            val rules = zone.rules
            var t = START
            fun see(off: Int) {
                if (off < minOff) { minOff = off; minZ = zone.id }
                if (off > maxOff) { maxOff = off; maxZ = zone.id }
            }
            see(rules.getOffset(Instant.ofEpochMilli(t)).totalSeconds)
            var guard = 0
            while (guard++ < 1000) {
                val tr = rules.nextTransition(Instant.ofEpochMilli(t)) ?: break
                val at = tr.instant.toEpochMilli()
                if (at >= END) break
                see(tr.offsetAfter.totalSeconds)
                t = at
            }
        }
        val spreadH = (maxOff - minOff) / 3600.0
        val ok = maxOff - minOff <= 26 * 3600
        if (!ok) fail("BOUND spread $spreadH h")
        val dayOk = maxOff <= 14 * 3600 && minOff >= -12 * 3600
        if (!dayOk) fail("BOUND offsets outside [-12h, +14h]: $minOff $maxOff")
        // ±2 day markers happen only when |offset difference| > 24 h: check one known pair both ways.
        val plus2 = WorldMath.dayDelta(ZoneId.of("Pacific/Kiritimati"), ZoneId.of("Pacific/Pago_Pago"), W.u(2026, 1, 10, 10, 30))
        if (plus2 != 2) fail("BOUND kiritimati/pago_pago dayDelta $plus2")
        lines += "BOUND minOffset=${minOff}s($minZ) maxOffset=${maxOff}s($maxZ) spreadH=$spreadH maxAbsDayDelta=${if (maxOff - minOff > 24 * 3600) 2 else 1} ok=${ok && dayOk} ms=${System.currentTimeMillis() - t0}"
    }

    private fun converter(cfg: Cfg) {
        val t0 = System.currentTimeMillis()
        val r = Random(777)
        val zs = zones()
        val stepsList = intArrayOf(1, 5, 10, 15, 15, 15, 30, 60)
        val ranges = intArrayOf(1, 6, 24, 24, 48)
        var n = 0; var bad = 0
        repeat(cfg.conv) {
            val zone = zs[r.nextInt(zs.size)]
            val step = stepsList[r.nextInt(stepsList.size)]
            val range = ranges[r.nextInt(ranges.size)]
            var now = START + (r.nextDouble() * (END - START)).toLong()
            if (r.nextInt(4) == 0) now = Math.floorDiv(now, 60_000L) * 60_000L
            if (r.nextInt(8) == 0) { // right around a transition
                val tr = WorldMath.nextTransition(zone, now, 400)
                if (tr != null) now = tr.atEpochMs + (r.nextInt(240) - 120) * 60_000L
            }
            val s = Converter.steps(now, zone, step, range)
            val S = step * 60_000L; val R = range * 3_600_000L
            var ok = s.instantAt(0) == now && s.minSteps <= 0 && s.maxSteps >= 0
            ok = ok && s.instantAt(s.maxSteps) <= now + R && s.instantAt(s.maxSteps) + S > now + R
            ok = ok && s.instantAt(s.minSteps) >= now - R && s.instantAt(s.minSteps) - S < now - R
            val nowOff = zone.rules.getOffset(Instant.ofEpochMilli(now)).totalSeconds
            var prev = Long.MIN_VALUE
            for (k in s.minSteps..s.maxSteps) {
                n++
                val t = s.instantAt(k)
                if (t <= prev) { ok = false; break }
                if (k != 0) {
                    if ((t - s.gridBaseEpochMs) % S != 0L) { ok = false; break }
                    val off = zone.rules.getOffset(Instant.ofEpochMilli(t)).totalSeconds
                    if (off == nowOff) {
                        val ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), zone)
                        if ((ldt.toLocalTime().toSecondOfDay() % (step * 60)) != 0 || ldt.nano != 0) { ok = false; break }
                    }
                }
                if (s.homeTimeAt(k) != LocalDateTime.ofInstant(Instant.ofEpochMilli(t), zone)) { ok = false; break }
                if (s.nearestStep(t) != k) { ok = false; break }
                if (k % 7 == 0 || k == 0) {
                    val a = Converter.alarmFor(t, zone)
                    val ceil = -Math.floorDiv(-t, 60_000L) * 60_000L
                    val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ceil), zone)
                    val earlier = zdt.withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
                    val later = zdt.withLaterOffsetAtOverlap().toInstant().toEpochMilli()
                    val expLater = earlier != later && ceil == later
                    if (a.epochMs != ceil || a.date != zdt.toLocalDate() || a.hour != zdt.hour || a.minute != zdt.minute || a.laterOfOverlap != expLater) {
                        ok = false; break
                    }
                }
                prev = t
            }
            if (!s.onGrid) ok = ok && s.instantAt(1) - s.instantAt(-1) == S
            else ok = ok && (s.minSteps until s.maxSteps).all { s.instantAt(it + 1) - s.instantAt(it) == S }
            if (!ok) { bad++; fail("CONV $zone now=$now step=$step range=$range min=${s.minSteps} max=${s.maxSteps}") }
        }
        lines += "CONVERTER n=$n failures=$bad strips=${cfg.conv} ms=${System.currentTimeMillis() - t0}"
    }

    private fun fuzz(cfg: Cfg) {
        val t0 = System.currentTimeMillis()
        val r = Random(9001)
        val idxs = listOf(W.indexA, W.indexB)
        val pieces = listOf("a", "e", "san", "new", "york", "tok", "西", "波", "台", "臺", "北", "京", "东", "東", "香港", "UTC", "GMT", "+",
            "-", ":", "/", "_", " ", "  ", "'", "’", ".", ",", "ＴＯＫＹＯ", "Ｕ", "９", "5:30", "9", "14", "-12", "Asia/", "america/", "America/Los_",
            "é", "ü", "ß", "İ", "ı", "\u0000", "\uFFFF", "\uD83D\uDE00", "\uD83D", "Ω", "й", "ا", "x", "q", "z", "zz", "jp", "us", "uk", "Japan",
            "日本", "korea", "台灣", "a".repeat(70), "\t", "\n", "%", "\\", "\"", "Ｐｏｒ", "por", "la", "LA", "城", "市")
        var n = 0; var ex = 0; var viol = 0
        repeat(cfg.fuzz) { k ->
            val sb = StringBuilder()
            val parts = r.nextInt(5)
            repeat(parts) {
                if (r.nextInt(5) == 0) {
                    val len = 1 + r.nextInt(4)
                    repeat(len) { sb.append((if (r.nextBoolean()) 0x20 + r.nextInt(0x60) else 0x4E00 + r.nextInt(0x5000)).toChar()) }
                } else sb.append(pieces[r.nextInt(pieces.size)])
            }
            val q = sb.toString()
            val lang = if (r.nextBoolean()) CityEntry.EN else CityEntry.ZH
            val limit = when (r.nextInt(6)) { 0 -> 0; 1 -> -3; 2 -> 1; 3 -> 5; 4 -> 50; else -> 1 + r.nextInt(600) }
            val idx = idxs[k % 2]
            val now = START + (r.nextDouble() * (END - START)).toLong()
            n++
            try {
                val h = idx.search(q, lang, limit, now)
                var ok = h.size <= Math.max(0, limit)
                ok = ok && h.map { it.entry.key }.toSet().size == h.size
                val seen = HashSet<Pair<String, ZoneRules>>()
                for (hit in h) if (!seen.add(CityFold.compact(hit.entry.name(lang)) to ZoneId.of(hit.entry.zoneId).rules)) ok = false
                if (k % 10 == 0) {
                    ok = ok && idx.search(q, lang, limit, now).map { it.entry.key } == h.map { it.entry.key }
                    if (limit > 0) ok = ok && idx.search(q, lang, limit + 25, now).take(h.size).map { it.entry.key } == h.map { it.entry.key }
                }
                if (!ok) { viol++; fail("FUZZ violation q='${q.take(40)}' limit=$limit size=${h.size}") }
            } catch (t: Throwable) {
                ex++; fail("FUZZ exception q='${q.take(40)}' $t")
            }
        }
        lines += "FUZZ n=$n exceptions=$ex violations=$viol ms=${System.currentTimeMillis() - t0}"
    }
}
