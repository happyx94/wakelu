package com.lulabs.wakelu.test.clocks.bed

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/* Lane X test harness (E1/E2 style): uniquely named cases, every failure collected (never stops at the first). */
object T {
    var cases = 0
    var passed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()

    fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        cases++
        if (!names.add(name)) { failures += "DUPLICATE CASE NAME $name"; return }
        if (ok) passed++ else failures += "$name: ${detail()}"
    }

    fun <A> eq(name: String, actual: A, expected: A) = check(name, actual == expected) { "expected <$expected> got <$actual>" }
}

/** Fixtures: instants from explicit LOCAL wall-clock text (an independent path from the planner's instant math). */
object F {
    const val MIN = 60_000L
    const val H = 3_600_000L
    val LA: ZoneId = ZoneId.of("America/Los_Angeles")
    val TPE: ZoneId = ZoneId.of("Asia/Taipei")
    val KOL: ZoneId = ZoneId.of("Asia/Kolkata")

    /** "2026-11-09T22:30" in [z]; in a DST overlap the EARLIER offset (first pass) unless [later]. */
    fun at(local: String, z: ZoneId = LA, later: Boolean = false): Long {
        val ldt = LocalDateTime.parse(local)
        val zdt = ZonedDateTime.ofLocal(ldt, z, null).let { if (later) it.withLaterOffsetAtOverlap() else it.withEarlierOffsetAtOverlap() }
        return zdt.toInstant().toEpochMilli()
    }

    /** A local time with an explicit offset ("2026-11-01T01:45", -7): unambiguous for overlap cases. */
    fun atOffset(local: String, offsetH: Int): Long =
        LocalDateTime.parse(local).toInstant(ZoneOffset.ofHours(offsetH)).toEpochMilli()

    fun key(id: Long, at: Long) = "$id@$at"
}
