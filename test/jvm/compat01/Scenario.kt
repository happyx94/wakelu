package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random

/* Property test: random scenarios (shared, immutable input for both the engine-driven and the oracle-driven sim). */

class SAlarm(
    val id: Long, val hour: Int, val minute: Int, val days: Int, val date: LocalDate?, val enabled: Boolean,
    val groupId: Long, val series: Series?, val snoozeMin: Int, val snoozeMax: Int,
)

enum class ActType { TOGGLE, EDIT_TIME, EDIT_KIND, EDIT_SERIES, EDIT_OTHER, SKIP, CANCEL_SKIP, PAUSE, GROUP, DISMISS_UP, HOP }

class Act(
    val at: Long, val type: ActType, val alarm: Int, val h: Int = 0, val m: Int = 0, val days: Int = 0,
    val date: LocalDate? = null, val series: Series? = null, val snoozeMin: Int = 5, val snoozeMax: Int = 3,
    val groupId: Long = 0, val pause: LocalDate? = null,
)

class Scenario(val seed: Long, val start: Long, val end: Long, val zone0: ZoneId, val alarms: List<SAlarm>, val groupIds: List<Long>, val acts: List<Act>) {
    fun describe(): String = buildString {
        append("seed=$seed start=${iso(start)} end=${iso(end)} zone0=$zone0\n")
        for (a in alarms) append("  alarm ${a.id} ${a.hour}:${a.minute} days=${a.days} date=${a.date} on=${a.enabled} g=${a.groupId} series=${a.series} snooze=${a.snoozeMin}/${a.snoozeMax}\n")
        for (x in acts) append("  act ${iso(x.at)} ${x.type} #${x.alarm} h=${x.h}:${x.m} days=${x.days} date=${x.date} ser=${x.series} sn=${x.snoozeMin}/${x.snoozeMax} g=${x.groupId} pause=${x.pause}\n")
    }
}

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

    private fun series(r: Random): Series? =
        if (r.nextInt(100) < 35) Series(INTERVALS[r.nextInt(INTERVALS.size)], 1 + r.nextInt(10)) else null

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

    fun scenario(seed: Long): Scenario {
        val r = Random(seed)
        // 3%: one long window spanning BOTH transitions (2026-11-01 fall-back and 2027-03-14 spring-forward)
        val long = r.nextInt(100) < 3
        val start = if (long) z("2026-10-28T00:00Z") + r.nextInt(2 * 1440) * M + 1000L * (1 + r.nextInt(58)) else startOf(r)
        val end = if (long) z("2027-03-15T00:00Z") + r.nextInt(2 * 1440) * M + 1000L * (1 + r.nextInt(58)) else start + (5 + r.nextInt(6)) * DAY
        val zone0 = if (r.nextInt(10) < 7) LA else TPE
        val startDay = LocalDate.ofEpochDay(Math.floorDiv(start, DAY))
        val n = 1 + r.nextInt(6)
        val alarms = (1..n).map { i ->
            val (days, date) = kind(r, startDay)
            SAlarm(i.toLong(), hour(r), minute(r), days, date, r.nextInt(100) < 85,
                if (r.nextInt(100) < 30) GROUPS[r.nextInt(2)] else 0L, series(r),
                intArrayOf(0, 5, 5, 10, 15, 30)[r.nextInt(6)], intArrayOf(3, 5, -1)[r.nextInt(3)])
        }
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
            acts += when (r.nextInt(22)) {
                0, 1, 2 -> Act(at, ActType.TOGGLE, ai)
                3, 4 -> Act(at, ActType.EDIT_TIME, ai, h = hour(r), m = minute(r))
                5 -> kind(r, dayAt).let { (d, dt) -> Act(at, ActType.EDIT_KIND, ai, days = d, date = dt) }
                6 -> Act(at, ActType.EDIT_SERIES, ai, series = series(r))
                7, 8 -> Act(at, ActType.EDIT_OTHER, ai, snoozeMin = intArrayOf(0, 5, 10, 30)[r.nextInt(4)],
                    snoozeMax = intArrayOf(3, 5, -1)[r.nextInt(3)], groupId = if (r.nextInt(3) == 0) GROUPS[r.nextInt(2)] else 0L)
                9, 10, 11 -> Act(at, ActType.SKIP, ai)
                12, 13 -> Act(at, ActType.CANCEL_SKIP, ai)
                14, 15 -> Act(at, ActType.PAUSE, ai, pause = if (r.nextInt(4) == 0) null else dayAt.plusDays(r.nextInt(12).toLong()))
                16, 17 -> Act(at, ActType.GROUP, ai, groupId = GROUPS[r.nextInt(2)])
                else -> Act(at, ActType.DISMISS_UP, ai)
            }
        }
        acts.sortBy { it.at }
        return Scenario(seed, start, end, zone0, alarms, GROUPS, acts)
    }

    /** Deterministic user reaction to a ring (identical for both sims): outcome + resolution delay (0..50 s). */
    fun outcome(seed: Long, id: Long, at: Long, index: Int): Pair<RingOutcome, Long> {
        var h = seed * 0x5DEECE66DL + id * -7046029254386353131L + at * 31 + index
        h = (h xor (h ushr 33)) * -49064778989728563L
        h = (h xor (h ushr 33)) * -4265267296055464877L
        h = h xor (h ushr 33)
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
}

fun ringStr(id: Long, at: Long, kind: RingKind, index: Int, occ: Long) = "$id|${iso(at)}|$kind|$index|${iso(occ)}"
