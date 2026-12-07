package com.lulabs.wakelu.test.clocks.bed

import com.lulabs.wakelu.clocks.bed.BedtimePlan
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Plan
import com.lulabs.wakelu.clocks.bed.BedtimePlan.Reason
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

/*
 * Lane X oracle: N random (ring, now, zone, goal, lead, switches) vs a BRUTE-FORCE re-implementation that shares no
 * code with BedtimePlan:
 *  - goal / lead snapping: scan every allowed value, keep the nearest (a tie goes to the larger);
 *  - bedtime / remind: walk back from the ring ONE MINUTE AT A TIME (goal, then lead, steps);
 *  - daytime: second-of-day from zone.rules.getOffset + floorMod (not ZonedDateTime.hour);
 *  - the reminder instant: a minute scan from now (now itself, then every whole minute after it) for the first
 *    candidate >= remind that is still < bedtime + 30 min; none = PAST; found == now = the remind-now catch-up.
 * Every plan is also checked against invariants (arm/post exclusivity, DST-safe real goal, remind window).
 */
object Oracle {
    var n = 0
    var failures = 0
    val details = ArrayList<String>()
    private val reasonCount = LinkedHashMap<String, Int>()
    var dstCrossings = 0
    var dstNearDays = 0
    var catchUps = 0
    var futureAt = 0
    var minuteSteps = 0L
    private val zonesUsed = HashSet<String>()

    val ZONES = listOf("America/Los_Angeles", "Asia/Taipei", "America/New_York", "Europe/London", "Europe/Berlin",
        "Australia/Sydney", "Australia/Lord_Howe", "Asia/Kolkata", "Asia/Kathmandu", "America/St_Johns",
        "Pacific/Chatham", "America/Sao_Paulo", "Africa/Casablanca", "UTC", "Pacific/Kiritimati", "Pacific/Pago_Pago",
        "America/Santiago", "Asia/Tehran", "Europe/Dublin", "Antarctica/Troll").map { ZoneId.of(it) }

    // ---------------------------------------------------------------- the brute-force reference
    private fun nearest(v: Int, allowed: List<Int>, tieUp: Boolean = true): Int {
        var best = allowed[0]
        for (a in allowed) {
            val da = Math.abs(v.toLong() - a); val db = Math.abs(v.toLong() - best)
            if (da < db || (da == db && (if (tieUp) a > best else a < best))) best = a
        }
        return best
    }

    /** Mutation probe: each wrong reference must disagree with BedtimePlan on >= 1 generated input. */
    val mutants = listOf(Mut("grace29", graceMin = 29), Mut("grace31", graceMin = 31), Mut("dayFrom4", dayFrom = 4),
        Mut("dayFrom6", dayFrom = 6), Mut("dayUntil17", dayUntil = 17), Mut("dayUntil19", dayUntil = 19),
        Mut("tieDown", tieUp = false), Mut("wallClock", wallClock = true), Mut("strictRemind(task literal)", strictRemind = true),
        Mut("dismissBeforePast", dismissFirst = true))
    val killed = LinkedHashMap<String, Int>()

    fun mutationProbe() {
        for (mu in mutants) {
            var k = 0
            for (i in inputs) {
                val got = BedtimePlan.plan(i.ring, i.key, i.eligible, i.now, i.z, i.goal, i.lead, i.dismissed, i.enabled)
                if (got != reference(i.ring, i.key, i.eligible, i.now, i.z, i.goal, i.lead, i.dismissed, i.enabled, mu)) k++
            }
            killed[mu.name] = k
        }
    }

    fun survivors(): List<String> = killed.filter { it.value == 0 }.keys.toList()

    private val GOALS = (360..600 step 30).toList()
    private val LEADS = listOf(0, 15, 30, 60)

    /** A deliberately wrong reference (mutation probe): proves the oracle's inputs can tell these bugs apart. */
    class Mut(val name: String, val graceMin: Int = 30, val dayFrom: Int = 5, val dayUntil: Int = 18, val tieUp: Boolean = true,
              val wallClock: Boolean = false, val strictRemind: Boolean = false, val dismissFirst: Boolean = false)
    private val TRUE = Mut("reference")

    fun reference(ring: Long?, key: String?, eligible: Boolean, now: Long, z: ZoneId, goal: Int, lead: Int,
                  dismissed: String?, enabled: Boolean): Plan = reference(ring, key, eligible, now, z, goal, lead, dismissed, enabled, TRUE)

    fun reference(ring: Long?, key: String?, eligible: Boolean, now: Long, z: ZoneId, goal: Int, lead: Int,
                  dismissed: String?, enabled: Boolean, mu: Mut): Plan {
        if (!enabled) return Plan.None(Reason.OFF)
        if (ring == null || key == null) return Plan.None(Reason.NO_ALARM)
        if (!eligible) return Plan.None(Reason.NOT_ELIGIBLE, 0, ring)
        val g = nearest(goal, GOALS, mu.tieUp); val l = nearest(lead, LEADS, mu.tieUp)
        var bed = ring
        if (mu.wallClock) {   // mutant: wall-clock subtraction (wrong across DST)
            bed = Instant.ofEpochMilli(ring).atZone(z).toLocalDateTime().minusMinutes(g.toLong()).atZone(z).toInstant().toEpochMilli()
        } else repeat(g) { bed -= 60_000L }
        var rem = bed
        repeat(l) { rem -= 60_000L }
        val off = z.rules.getOffset(Instant.ofEpochMilli(bed)).totalSeconds
        val sod = Math.floorMod(Math.floorDiv(bed, 1000L) + off, 86_400L)
        if (sod >= mu.dayFrom * 3600 && sod < mu.dayUntil * 3600) return Plan.None(Reason.DAYTIME, bed, ring)
        if (mu.dismissFirst && dismissed != null && dismissed == key) return Plan.None(Reason.DISMISSED, bed, ring)
        val limit = if (mu.strictRemind) bed else bed + mu.graceMin * 60_000L
        var c = now
        var found: Long? = null
        while (c < limit) {
            if (mu === TRUE) minuteSteps++
            if (c >= rem) { found = c; break }
            c = (Math.floorDiv(c, 60_000L) + 1) * 60_000L
        }
        if (found == null) return Plan.None(Reason.PAST, bed, ring)
        if (dismissed != null && dismissed == key) return Plan.None(Reason.DISMISSED, bed, ring)
        return Plan.At(found, bed, ring, key, catchUp = found == now)
    }

    // ---------------------------------------------------------------- generator
    private fun transitionsNear(z: ZoneId, year: Int): List<Instant> {
        val out = ArrayList<Instant>()
        var t = z.rules.nextTransition(ZonedDateTime.of(year, 1, 1, 0, 0, 0, 0, z).toInstant())
        while (t != null && t.instant.atZone(z).year <= year) { out += t.instant; t = z.rules.nextTransition(t.instant) }
        return out
    }

    fun run(count: Int, seed: Long = 0x0BED_2026L) {
        val rnd = Random(seed)
        val tr = ZONES.associateWith { z -> transitionsNear(z, 2026) + transitionsNear(z, 2027) }
        while (n < count) {
            val z = ZONES[rnd.nextInt(ZONES.size)]
            val trs = tr[z]!!
            // ring: a local alarm time on a random date (40% within 2 days of a DST change of that zone), whole minute
            val date = if (trs.isNotEmpty() && rnd.nextInt(100) < 40) {
                dstNearDays++
                trs[rnd.nextInt(trs.size)].atZone(z).toLocalDate().plusDays((rnd.nextInt(5) - 2).toLong())
            } else LocalDate.of(2026, 1, 1).plusDays(rnd.nextInt(730).toLong())
            val time = when (rnd.nextInt(10)) {
                0 -> LocalTime.of(rnd.nextInt(24), 0)                       // on the hour (boundary-rich)
                1 -> LocalTime.of(listOf(0, 1, 2, 3, 4, 10, 11, 12, 13, 14)[rnd.nextInt(10)], listOf(0, 29, 30, 59)[rnd.nextInt(4)])
                2, 3, 4, 5, 6 -> LocalTime.of(4 + rnd.nextInt(7), rnd.nextInt(60))   // typical wake-up alarms 04:00-10:59
                else -> LocalTime.of(rnd.nextInt(24), rnd.nextInt(60))
            }
            val ring0 = ZonedDateTime.of(date, time, z).toInstant().toEpochMilli()
            val ring = Math.floorDiv(ring0, 60_000L) * 60_000L
            val hasRing = rnd.nextInt(100) >= 2
            val key = if (hasRing && rnd.nextInt(100) >= 2) "${1 + rnd.nextInt(9)}@$ring" else null
            val goal = when (rnd.nextInt(10)) {
                0 -> 300 + rnd.nextInt(400)                                // off-grid (snapping)
                1 -> if (rnd.nextBoolean()) Int.MIN_VALUE + rnd.nextInt(3) else Int.MAX_VALUE - rnd.nextInt(3)
                else -> GOALS[rnd.nextInt(GOALS.size)]
            }
            val lead = when (rnd.nextInt(10)) {
                0 -> rnd.nextInt(100) - 10
                else -> LEADS[rnd.nextInt(LEADS.size)]
            }
            // now: mostly in the 20 h before the ring (any millisecond), sometimes after it
            val g0 = goal.coerceIn(360, 600); val l0 = lead.coerceIn(0, 60)
            val now = when (rnd.nextInt(10)) {
                0 -> ring + rnd.nextInt(3 * 3600_000)
                1, 2, 3 -> ring - (g0 + l0) * 60_000L + rnd.nextInt(100 * 60_000) - 40 * 60_000L   // around remind..grace
                4 -> ring - (g0 + l0) * 60_000L + (rnd.nextInt(5) - 2) * 60_000L + rnd.nextInt(3) - 1  // +-1 ms at minutes
                else -> ring - rnd.nextInt(20 * 3600_000).toLong()
            }
            val enabled = rnd.nextInt(100) >= 4
            val eligible = rnd.nextInt(100) >= 5
            val dismissed = when (rnd.nextInt(10)) { 0 -> key; 1 -> "${1 + rnd.nextInt(9)}@${ring - 86_400_000L}"; 2 -> ""; else -> null }
            one(if (hasRing) ring else null, key, eligible, now, z, goal, lead, dismissed, enabled)
        }
    }

    private class In(val ring: Long?, val key: String?, val eligible: Boolean, val now: Long, val z: ZoneId, val goal: Int,
                     val lead: Int, val dismissed: String?, val enabled: Boolean)
    private val inputs = ArrayList<In>()

    private fun one(ring: Long?, key: String?, eligible: Boolean, now: Long, z: ZoneId, goal: Int, lead: Int,
                    dismissed: String?, enabled: Boolean) {
        n++
        inputs += In(ring, key, eligible, now, z, goal, lead, dismissed, enabled)
        zonesUsed += z.id
        val got = try { BedtimePlan.plan(ring, key, eligible, now, z, goal, lead, dismissed, enabled) } catch (t: Throwable) {
            fail("threw $t", ring, key, eligible, now, z, goal, lead, dismissed, enabled, null, null); return
        }
        val exp = reference(ring, key, eligible, now, z, goal, lead, dismissed, enabled)
        val name = when (exp) { is Plan.None -> exp.reason.name; is Plan.At -> if (exp.catchUp) "AT_CATCHUP" else "AT" }
        reasonCount[name] = (reasonCount[name] ?: 0) + 1
        if (got != exp) { fail("mismatch", ring, key, eligible, now, z, goal, lead, dismissed, enabled, got, exp); return }
        // invariants
        val bad = ArrayList<String>()
        val post = BedtimePlan.postNow(got, null, now)
        val arm = BedtimePlan.armAt(got, null, now)
        if (got is Plan.At) {
            if (got.catchUp) catchUps++ else futureAt++
            if (post == (arm != null)) bad += "post/arm not exclusive post=$post arm=$arm"
            if (got.ringAtMs - got.bedtimeMs != BedtimePlan.snapGoal(goal) * 60_000L) bad += "bedtime not ring-goal"
            if (got.catchUp && got.remindAtMs != now) bad += "catchUp remindAt != now"
            if (!got.catchUp && got.remindAtMs != got.bedtimeMs - BedtimePlan.snapLead(lead) * 60_000L) bad += "remindAt != bed-lead"
            if (got.remindAtMs >= got.bedtimeMs + BedtimePlan.GRACE_MS) bad += "remind after grace"
            if (got.remindAtMs < now) bad += "remindAt in the past"
            if (BedtimePlan.isDaytime(got.bedtimeMs, z)) bad += "daytime bedtime planned"
            if (BedtimePlan.postNow(got, got.ringKey, now) || BedtimePlan.armAt(got, got.ringKey, now) != null) bad += "posted key not respected"
            val o1 = z.rules.getOffset(Instant.ofEpochMilli(got.bedtimeMs)); val o2 = z.rules.getOffset(Instant.ofEpochMilli(got.ringAtMs))
            if (o1 != o2) dstCrossings++
        } else {
            if (post || arm != null) bad += "None plan would post/arm"
        }
        if (bad.isNotEmpty()) fail("invariant: ${bad.joinToString("; ")}", ring, key, eligible, now, z, goal, lead, dismissed, enabled, got, exp)
    }

    private fun fail(why: String, ring: Long?, key: String?, eligible: Boolean, now: Long, z: ZoneId, goal: Int, lead: Int,
                     dismissed: String?, enabled: Boolean, got: Plan?, exp: Plan?) {
        failures++
        if (details.size < 25) details += "$why ring=${ring?.let { Instant.ofEpochMilli(it).atZone(z) }} key=$key eligible=$eligible " +
            "now=${Instant.ofEpochMilli(now).atZone(z)} zone=$z goal=$goal lead=$lead dismissed=$dismissed enabled=$enabled got=$got exp=$exp"
    }

    fun probeStats(): String = "mutants=${killed.size} killed=${killed.count { it.value > 0 }} " +
        killed.entries.joinToString(" ") { "${it.key}:${it.value}" }

    fun stats(): String = "reasons=$reasonCount zones=${zonesUsed.size} dstNearDays=$dstNearDays bedRingOffsetDiffers=$dstCrossings " +
        "futureAt=$futureAt catchUp=$catchUps minuteSteps=$minuteSteps"
}
