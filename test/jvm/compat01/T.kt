package com.lulabs.wakelu.test.engine

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/* Tiny test harness for the Wakelu engine JVM tests (no JUnit on the remote classpath). */

const val M = 60_000L
val LA: ZoneId = ZoneId.of("America/Los_Angeles")
val TPE: ZoneId = ZoneId.of("Asia/Taipei")
val LON: ZoneId = ZoneId.of("Europe/London")
val LHI: ZoneId = ZoneId.of("Australia/Lord_Howe")

class AssertFail(msg: String) : Exception(msg)

/** Parse "2027-03-14T10:00:00Z" (or without seconds: "2027-03-14T10:00Z"). */
fun z(s: String): Long = Instant.parse(if (s.length == 17) s.dropLast(1) + ":00Z" else s).toEpochMilli()

/** A local wall-clock time that exists exactly once (tests use it only away from DST transitions). */
fun lt(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
    LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

fun day(s: String): LocalDate = LocalDate.parse(s)

fun iso(t: Long?): String = if (t == null) "null" else Instant.ofEpochMilli(t).toString()

fun eq(exp: Any?, act: Any?, what: String = "") {
    if (exp != act) throw AssertFail("$what expected <$exp> got <$act>")
}

/** Instants compared and printed as ISO-8601. */
fun eqT(exp: Long?, act: Long?, what: String = "") {
    if (exp != act) throw AssertFail("$what expected <${iso(exp)}> got <${iso(act)}>")
}

fun yes(c: Boolean, what: String) {
    if (!c) throw AssertFail(what)
}

class Suite(val title: String) {
    var passed = 0
    var failed = 0
    val failures = ArrayList<String>()
    private val names = HashSet<String>()

    fun case(name: String, body: () -> Unit) {
        if (!names.add(name)) throw IllegalStateException("duplicate test name: $name")
        try {
            body()
            passed++
        } catch (e: Throwable) {
            failed++
            failures += "$name: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    val count: Int get() = passed + failed
}
