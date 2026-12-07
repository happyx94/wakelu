package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random

/* Property-test scenario generator (0.1 lane A + 0.2 lane E additions). */
object Gen {
    val GROUPS = listOf(101L, 102L)
    private val INTERVALS = intArrayOf(1, 5, 10, 15, 30, 60, 120)

    fun other(z: ZoneId): ZoneId = if (z == LA) TPE else LA

    private fun hour(r: Random): Int = when (r.nextInt(10)) {
        0, 1, 2 -> 1 + r.nextInt(3) // 1..3: DST-relevant
        3 -> if (r.nextBoolean()) 0 else 23
        else -> r.nextInt(24)
    }

    private fun minute(r: Random): Int = when (r.nextInt(6)) {
        0 -> 0; 1 -> 30; 2 -> 59; 3 -> 15 * r.nextInt(4); else -> r.nextInt(60)
    }

    private fun mask(r: Random): Int = when (r.nextInt(10)) {
        0, 1, 2 -> Days.EVERY_DAY; 3, 4 -> Days.WEEKDAYS; 5 -> Days.WEEKEND; 6 -> Days.SUN
        else -> 1 + r.nextInt(127)
    }

    /** 0.1 REPEAT series (35%), 0.2: HOURLY (interval 60..720 step 30, count 1..clamp+2) and over-clamp REPEAT. */
    private fun series(r: Random): Series? {
        val p = r.nextInt(100)
        return when {
            p < 22 -> Series(INTERVALS[r.nextInt(INTERVALS.size)], 1 + r.nextInt(10))
            p < 37 -> {
                val iv = 60 + 30 * r.nextInt(23)
                Series(iv, 1 + r.nextInt(Series.MAX_SPAN_MIN / iv + 2), Series.HOURLY)
            }
            p < 40 -> Series(120, 11 + r.nextInt(5)) // REPEAT beyond the UI range: the clamp applies
            else -> null
        }
    }

    /** (days, date): repeating 55%, one-off without date 25%, dated one-off 20% (date near the window). */
    private fun kind(r: Random, startDay: LocalDate): Pair<Int, LocalDate?> = when (r.nextInt(20)) {
        in 0..10 -> mask(r) to null
        in 11..15 -> 0 to null
        else -> 0 to startDay.plusDays(r.nextInt(10).toLong() - 1)
    }

    private fun startOf(r: Random): Long {
        val base = when (r.nextInt(20)) {
            in 0..6 -> z("2026-10-27T00:00Z") + r.nextInt(5) * DAY // covers 2026-11-01 fall-back
            in 7..13 -> z("2027-03-09T00:00Z") + r.nextInt(5) * DAY // covers 2027-03-14 spring-forward
            in 14..16 -> z("2026-12-24T00:00Z") + r.nextInt(6) * DAY // year end
            else -> z("2026-10-20T00:00Z") + r.nextInt(150) * DAY
        }
        return base + r.nextInt(24 * 60) * M + 1000L * (1 + r.nextInt(58)) + r.nextInt(1000)
    }

    /** A random date or range (1..6 days) of epoch days in [d0, d1]. */
    private fun dayRange(r: Random, d0: Long, d1: Long): List<Long> {
        val a = d0 + r.nextInt((d1 - d0 + 1).toInt())
        val len = if (r.nextBoolean()) 1 else 2 + r.nextInt(5)
        return (a until a + len).toList()
    }

    fun scenario(seed: Long): Scenario {
        val r = Random(seed)
        // 3%: one long window spanning BOTH transitions (2026-11-01 fall-back and 2027-03-14 spring-forward)
        val long = r.nextInt(100) < 3
        val start = if (long) z("2026-10-28T00:00Z") + r.nextInt(2 * 1440) * M + 1000L * (1 + r.nextInt(58)) else startOf(r)
        val end = if (long) z("2027-03-15T00:00Z") + r.nextInt(2 * 1440) * M + 1000L * (1 + r.nextInt(58)) else start + (5 + r.nextInt(6)) * DAY
        val zone0 = if (r.nextInt(10) < 7) LA else TPE
        val startDay = LocalDate.ofEpochDay(Math.floorDiv(start, DAY))
        val d0 = startDay.toEpochDay() - 1
        val d1 = Math.floorDiv(end, DAY) + 1
        val n = 1 + r.nextInt(6)
        val alarms = (1..n).map { i ->
            val (days, date) = kind(r, startDay)
            SAlarm(i.toLong(), hour(r), minute(r), days, date, r.nextInt(100) < 85,
                if (r.nextInt(100) < 30) GROUPS[r.nextInt(2)] else 0L, series(r),
                intArrayOf(0, 5, 5, 10, 15, 30)[r.nextInt(6)], intArrayOf(3, 5, -1)[r.nextInt(3)],
                skipDaysOff = r.nextInt(100) < 45, wakeMin = if (r.nextInt(100) < 35) intArrayOf(3, 5, 10)[r.nextInt(3)] else 0,
                sunriseMin = if (r.nextInt(100) < 20) intArrayOf(10, 20, 30)[r.nextInt(3)] else 0, isTest = r.nextInt(100) < 4)
        }
        val offInit = HashSet<Long>()
        if (r.nextInt(100) < 80) repeat(1 + r.nextInt(4)) { offInit += dayRange(r, d0, d1) }
        val nActs = r.nextInt(36)
        val hops = if (r.nextInt(10) < 4) 1 + r.nextInt(2) else 0
        val times = HashSet<Long>()
        val acts = ArrayList<Act>()
        fun t(): Long {
            while (true) {
                val x = start + 1 + (r.nextDouble() * (end - start - 2)).toLong()
                val y = Math.floorDiv(x, M) * M + 1000L * (1 + r.nextInt(58)) + r.nextInt(1000) // never a whole minute
                if (y > start && y < end && Math.floorMod(y, M) != 0L && times.add(y)) return y
            }
        }
        repeat(hops) { acts += Act(t(), ActType.HOP, 0) }
        repeat(nActs) {
            val at = t()
            val ai = r.nextInt(n)
            val dayAt = LocalDate.ofEpochDay(Math.floorDiv(at, DAY))
            acts += when (r.nextInt(26)) {
                0, 1, 2 -> Act(at, ActType.TOGGLE, ai)
                3, 4 -> Act(at, ActType.EDIT_TIME, ai, h = hour(r), m = minute(r))
                5 -> kind(r, dayAt).let { (d, dt) -> Act(at, ActType.EDIT_KIND, ai, days = d, date = dt) }
                6 -> Act(at, ActType.EDIT_SERIES, ai, series = series(r))
                7, 8 -> Act(at, ActType.EDIT_OTHER, ai, snoozeMin = intArrayOf(0, 5, 10, 30)[r.nextInt(4)],
                    snoozeMax = intArrayOf(3, 5, -1)[r.nextInt(3)], groupId = if (r.nextInt(3) == 0) GROUPS[r.nextInt(2)] else 0L,
                    wakeMin = intArrayOf(0, 0, 3, 5, 10)[r.nextInt(5)], sunriseMin = intArrayOf(0, 0, 10, 30)[r.nextInt(4)])
                9, 10, 11 -> Act(at, ActType.SKIP, ai)
                12, 13 -> Act(at, ActType.CANCEL_SKIP, ai)
                14, 15 -> Act(at, ActType.PAUSE, ai, pause = if (r.nextInt(4) == 0) null else dayAt.plusDays(r.nextInt(12).toLong()))
                16, 17 -> Act(at, ActType.GROUP, ai, groupId = GROUPS[r.nextInt(2)])
                18, 19, 20, 21 -> Act(at, ActType.DISMISS_UP, ai)
                22, 23 -> Act(at, ActType.DAYSOFF_TOGGLE, ai)
                else -> Act(at, ActType.CALENDAR_CHANGE, ai, offDays = dayRange(r, d0, d1), offAdd = r.nextInt(3) != 0)
            }
        }
        acts.sortBy { it.at }
        val offs = phoneOffs(seed, start, end, zone0, alarms)
        if (offs.isNotEmpty()) {
            // the phone is off: nothing the user does in [T0, T1] can happen
            acts.removeAll { a -> offs.any { a.at >= it.at && a.at <= it.at + it.offMs } }
            acts += offs
            acts.sortBy { it.at }
        }
        return Scenario(seed, start, end, zone0, alarms, GROUPS, acts, offInit)
    }

    /** E3 phone-off periods, drawn from their OWN Random (the rest of the scenario is unchanged): 65% of scenarios get
     *  1..2 non-overlapping periods. T0: 40% shortly after an alarm's hh:mm (0..25 min, inside its snooze / wake-check
     *  windows), 15% so that T1 lands 1..40 min before an alarm's hh:mm (sunrise), else uniform. Duration: 40% 1..30 min
     *  (the LATE window), 30% 30 min..6 h, 30% 6..30 h; T0 / T1 never on a whole minute. 20% = TIME_SET at power-on. */
    private fun phoneOffs(seed: Long, start: Long, end: Long, zone0: ZoneId, alarms: List<SAlarm>): List<Act> {
        val r = Random(seed * -7046029254386353131L + 0x0FF0FFL)
        if (alarms.isEmpty() || r.nextInt(100) >= 65) return emptyList()
        val out = ArrayList<Act>()
        val days = Math.floorDiv(end - start, DAY).toInt() + 1
        val day0 = LocalDate.ofEpochDay(Math.floorDiv(start, DAY))
        val dst = listOf(LocalDate.of(2026, 11, 1), LocalDate.of(2027, 3, 14), LocalDate.of(2026, 10, 31), LocalDate.of(2027, 3, 13))
            .filter { !it.isBefore(day0) && !it.isAfter(day0.plusDays(days.toLong())) }
        fun near(): Long {
            val a = alarms[r.nextInt(alarms.size)]
            // long (DST-crossing) windows: 30% of placements on an LA DST night (or the evening before)
            val d = if (dst.isNotEmpty() && r.nextInt(10) < 3) dst[r.nextInt(dst.size)] else day0.plusDays(r.nextInt(days + 1).toLong())
            return java.time.LocalDateTime.of(d, java.time.LocalTime.of(a.hour, a.minute))
                .atZone(zone0).toInstant().toEpochMilli()
        }
        val wakers = alarms.filter { it.wakeMin > 0 && !it.isTest }
        repeat(1 + r.nextInt(2)) {
            for (attempt in 0 until 12) {
                val p = r.nextInt(100)
                var dur = when (r.nextInt(10)) {
                    0, 1, 2, 3 -> M + (r.nextDouble() * 29 * M).toLong()
                    4, 5, 6 -> 30 * M + (r.nextDouble() * 330 * M).toLong()
                    else -> 360 * M + (r.nextDouble() * 1440 * M).toLong()
                }
                val jitter = 1000L * (1 + r.nextInt(58)) + r.nextInt(1000)
                var t0: Long
                if (p < 30) { // across an alarm's hh:mm: its MAIN / series rings are due at power-on (late, on time, missed)
                    val h = near()
                    t0 = h - r.nextInt(21) * M - jitter
                    dur = if (r.nextInt(3) == 0) h + 1000L + r.nextInt(150_000) - t0 else 30_000L + (r.nextDouble() * 40 * M).toLong()
                } else if (p < 50 && wakers.isNotEmpty()) { // around a wake-up check started by dismissing the MAIN ring
                    val a = wakers[r.nextInt(wakers.size)]
                    var prompt = 0L
                    val firstDay = java.time.Instant.ofEpochMilli(start).atZone(zone0).toLocalDate()
                    for (k in 0 until 10) { // a day the alarm rings on, whose MAIN ring the user dismisses (a check starts)
                        val d = when {
                            a.date != null -> a.date
                            a.days == 0 -> firstDay.plusDays(r.nextInt(2).toLong())
                            else -> firstDay.plusDays(r.nextInt(days + 1).toLong())
                        }
                        if (a.days != 0 && !Days.has(a.days, d.dayOfWeek)) continue
                        val hh = java.time.LocalDateTime.of(d, java.time.LocalTime.of(a.hour, a.minute)).atZone(zone0).toInstant().toEpochMilli()
                        val (o, delay) = outcome(seed, a.id, hh, 0)
                        prompt = hh + delay + a.wakeMin * M
                        if (o == RingOutcome.DISMISS || o == RingOutcome.DISMISS_STOP_SERIES) break
                    }
                    t0 = prompt - 1000L - (r.nextDouble() * (a.wakeMin * M - 2000L)).toLong()
                    val t1 = when (r.nextInt(3)) {
                        0 -> prompt + r.nextInt(119_000) + 1 // inside the 2-min window: prompt shown at once
                        1 -> prompt + 2 * M + 1 + r.nextInt(30 * 60_000) // re-ring due, rings late
                        else -> prompt + 32 * M + r.nextInt(90 * 60_000) // re-ring > 30 min late: Missed
                    }
                    dur = t1 - t0
                } else if (p < 65) t0 = near() + r.nextInt(26) * M + jitter // inside the snooze / check windows after a ring
                else if (p < 75) t0 = near() - (1 + r.nextInt(40)) * M + jitter - dur // T1 shortly before hh:mm (sunrise)
                else t0 = start + 1 + (r.nextDouble() * (end - start - 2)).toLong()
                if (dur < 1000L) dur = 1000L + r.nextInt(1000)
                if (Math.floorMod(t0, M) == 0L) t0 += 1
                var d = dur
                if (Math.floorMod(t0 + d, M) == 0L) d += 1
                val t1 = t0 + d
                if (t0 <= start || t1 >= end || out.any { t0 <= it.at + it.offMs && t1 >= it.at }) continue
                out += Act(t0, ActType.PHONE_OFF, 0, offMs = d, clock = r.nextInt(100) < 20)
                break
            }
        }
        return out
    }

    private fun mix(seed: Long, id: Long, at: Long, index: Int, salt: Long): Long {
        var h = seed * 0x5DEECE66DL + id * -7046029254386353131L + at * 31 + index + salt
        h = (h xor (h ushr 33)) * -49064778989728563L
        h = (h xor (h ushr 33)) * -4265267296055464877L
        return h xor (h ushr 33)
    }

    /** Deterministic user reaction to a ring (identical for both sims): outcome + resolution delay (0..50 s). */
    fun outcome(seed: Long, id: Long, at: Long, index: Int): Pair<RingOutcome, Long> {
        val h = mix(seed, id, at, index, 0L)
        val p = Math.floorMod(h, 100L)
        val o = when {
            p < 40 -> RingOutcome.DISMISS
            p < 72 -> RingOutcome.SNOOZE
            p < 82 -> RingOutcome.DISMISS_STOP_SERIES
            else -> RingOutcome.MISSED
        }
        // 10% resolve instantly (delay 0) so snoozes land on whole minutes and can tie with series/main rings
        val delay = if (Math.floorMod(h ushr 40, 10L) == 0L) 0L else Math.floorMod(h ushr 8, 50_001L)
        return o to delay
    }

    /** 0.2: when the user taps "I'm up" for a wake-up check started at [startedAt] with prompt [prompt] and re-ring
     *  [ring] (both sims): 0 = never; else an instant: 10% before the prompt, 45% inside the 2-min window, 20% after
     *  the re-ring (stale by then), 25% never. Never exactly at the prompt or the re-ring. */
    fun confirm(seed: Long, id: Long, startedAt: Long, prompt: Long, ring: Long, count: Int): Long {
        val h = mix(seed, id, ring, count, 0x2545F4914F6CDD1DL)
        val p = Math.floorMod(h, 100L)
        val u = Math.floorMod(h ushr 12, 1_000_000_007L)
        return when {
            p < 10 -> startedAt + 1 + Math.floorMod(u, maxOf(1L, prompt - startedAt - 1))
            p < 55 -> prompt + 1 + Math.floorMod(u, ring - prompt - 1)
            p < 75 -> ring + 1 + Math.floorMod(u, 15 * M)
            else -> 0L
        }
    }

    /** E3: "I'm up" on a Still-up prompt shown at once at power-on [t1] (its re-ring [ring] is still ahead): 55% at an
     *  instant inside (t1, ring), else never. Identical for both sims. */
    fun confirmLate(seed: Long, id: Long, t1: Long, ring: Long): Long {
        if (ring - t1 < 2) return 0L
        val h = mix(seed, id, ring, 7, 0x1F0FFL)
        if (Math.floorMod(h, 100L) >= 55) return 0L
        return t1 + 1 + Math.floorMod(h ushr 12, ring - t1 - 1)
    }

    /** L0-E: the in-ring edit hook is on unless WAKELU_EDIT_IN_RING=0 (that run must reproduce the pre-L0-E
     *  ring counts exactly: proof that the engine change touches nothing else). */
    val EDIT_IN_RING: Boolean = System.getenv("WAKELU_EDIT_IN_RING") != "0"
    /** L0-E debug: WAKELU_L0E_TRACE=1 prints every stale resolve (run one scenario: jvm_test.sh 1 <seed> prop). */
    val L0E_TRACE: Boolean = System.getenv("WAKELU_L0E_TRACE") == "1"
    /** 0.2.0 lane EZ: a zone hop translates skips / armedAt by wall clock (Engine.onZoneChanged; the oracle's own
     *  Oracle.hopTranslate) unless WAKELU_ZONE_HOP=0 (that run must reproduce the pre-EZ ring counts exactly). */
    val ZONE_HOP: Boolean = System.getenv("WAKELU_ZONE_HOP") != "0"
    /** Lane EZ debug: WAKELU_EZ_TRACE=1 prints every hop translation in both sims (one scenario: jvm_test.sh 1 <seed> prop). */
    val EZ_TRACE: Boolean = System.getenv("WAKELU_EZ_TRACE") == "1"

    /** L0-E: a timing edit the user saves while ring (id, at, index) is ringing (identical for both sims), drawn from
     *  its OWN hash salt + Random so every other draw of the scenario is unchanged: null for 93% of rings; else a new
     *  time (50%), kind (25%: repeating / one-off / dated one-off, date near [ringDay]) or series (25%). The sims
     *  apply it only when it really changes a timing field (an alarm re-arm), never to a Test alarm. */
    fun ringEdit(seed: Long, id: Long, at: Long, index: Int, ringDay: LocalDate): Act? {
        if (!EDIT_IN_RING) return null
        val h = mix(seed, id, at, index, 0x3C6EF372FE94F82BL)
        if (Math.floorMod(h, 100L) >= 7) return null
        val r = Random(h)
        return when (r.nextInt(4)) {
            0, 1 -> Act(at, ActType.EDIT_TIME, 0, h = hour(r), m = minute(r))
            2 -> kind(r, ringDay).let { (d, dt) -> Act(at, ActType.EDIT_KIND, 0, days = d, date = dt) }
            else -> Act(at, ActType.EDIT_SERIES, 0, series = series(r))
        }
    }
}
