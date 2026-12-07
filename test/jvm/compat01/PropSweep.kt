package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.Engine
import java.time.LocalDate
import java.time.ZoneId

/* Exhaustive cross-check of the time primitive: Engine.instantFor(date, h, m, zone) vs the oracle's first-reach
 * minute table, for EVERY local minute of every date covered by the table (LA, Taipei, London, Lord Howe: the last
 * one has a 30-minute DST shift). */
class SweepResult(val compared: Long, val mismatches: Long, val gapMinutes: Long, val overlapMinutes: Long, val sample: List<String>)

fun instantSweep(): SweepResult {
    val zones = listOf(
        LA to ("2026-10-10" to "2027-05-05"), TPE to ("2026-10-10" to "2027-05-05"),
        LON to ("2026-10-10" to "2027-05-05"), LHI to ("2026-09-20" to "2027-05-05"),
    )
    var compared = 0L
    var bad = 0L
    var gaps = 0L
    var overlaps = 0L
    val sample = ArrayList<String>()
    for ((zone, range) in zones) {
        val from = z(range.first + "T00:00Z") / M
        val to = z(range.second + "T00:00Z") / M
        val tab = ZoneTable(zone, from, to)
        // local dates whose whole day lies safely inside the table (+-2 days margin for offsets up to +-14 h)
        val d0 = LocalDate.parse(range.first).toEpochDay() + 2
        val d1 = LocalDate.parse(range.second).toEpochDay() - 2
        for (d in d0..d1) {
            val date = LocalDate.ofEpochDay(d)
            for (m in 0 until 1440) {
                val x = d * 1440 + m
                val oracle = tab.firstReach(x)
                val eng = Engine.instantFor(date, m / 60, m % 60, zone)
                compared++
                val offsets = zone.rules.getValidOffsets(java.time.LocalDateTime.of(date, java.time.LocalTime.of(m / 60, m % 60))).size
                if (offsets == 0) gaps++ else if (offsets == 2) overlaps++
                if (oracle != eng) {
                    bad++
                    if (sample.size < 10) sample += "$zone $date ${m / 60}:${m % 60} engine=${iso(eng)} oracle=${iso(oracle)}"
                }
            }
        }
    }
    return SweepResult(compared, bad, gaps, overlaps, sample)
}

/** Zones referenced by the sweep must exist (guards a typo in T.kt). */
fun sweepZones(): List<ZoneId> = listOf(LA, TPE, LON, LHI)
