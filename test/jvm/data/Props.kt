package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import java.time.Instant

/* Property: random store -> fromStore -> encode -> decode -> Restore(REPLACE onto empty) == same definitions. */
object Props {
    var n = 0
    var failures = 0
    val examples = ArrayList<String>()

    private fun fail(seed: Long, why: String) {
        failures++
        if (examples.size < 8) examples += "seed $seed: $why"
    }

    /** What the backup promises for [a] (restored at [now]): dateless enabled one-offs dated by their pending ring
     *  (off when none), passed dated one-offs off. Ids / order / armedAt / updated* blanked. */
    private fun expected(d: StoreData, a: Alarm, now: Long): Alarm {
        var e = a
        if (e.oneOff && e.enabled && e.date == null) {
            val ring = Engine.pendingRing(e, null, d.state(e.id), F.ZONE, d.daysOff)
            e = if (ring == null) e.copy(enabled = false) else {
                val occ = if (ring.occurrence > 0) ring.occurrence else Engine.nextOccurrence(e, Long.MIN_VALUE, F.ZONE)!!
                val date = Instant.ofEpochMilli(occ).atZone(F.ZONE).toLocalDate()
                if (date.year in 2000..2100) e.copy(date = date) else e.copy(enabled = false)
            }
        }
        if (e.oneOff && e.date != null && Engine.instantFor(e.date!!, e.hour, e.minute, F.ZONE) <= now) e = e.copy(enabled = false)
        return blank(e.copy(createdBy = "user"))  // R5a S9: a file restore makes every alarm the user's
    }

    private fun blank(a: Alarm) = a.copy(id = 0, groupId = 0, armedAt = 0, order = 0, updatedBy = "", updatedAt = 0)

    fun roundTrip(count: Int) {
        for (k in 0 until count) {
            val seed = 1000L + k
            n++
            try { one(seed) } catch (t: Throwable) { fail(seed, "threw $t") }
        }
    }

    private fun one(seed: Long) {
        val src = RandStore(seed).store()
        val now = F.NOW
        val doc = Backup.fromStore(src, now, F.ZONE, "0.2.0", 20)
        val text = Backup.encode(doc, pretty = seed % 2 == 0L)
        val dec = Backup.decode(text)
        if (dec !is Decoded.Ok) return fail(seed, "decode $dec")
        if (dec.warnings.isNotEmpty()) return fail(seed, "warnings ${dec.warnings.take(3)}")
        if (dec.doc != doc) return fail(seed, "decoded doc differs")
        val gen = F.Gen(900_000)
        val (out, rep) = Restore.apply(StoreData(), dec.doc, RestoreMode.REPLACE, now, F.ZONE) { gen.next() }
        val visible = src.alarms.filter { !it.isTest }
        if (rep.added != visible.size) return fail(seed, "added ${rep.added} != ${visible.size}")
        val want = visible.associate { it.uuid to expected(src, it, now) }
        val got = out.alarms.associate { it.uuid to blank(it) }
        if (want != got) {
            val k = want.keys.firstOrNull { want[it] != got[it] }
            return fail(seed, "defs differ at $k: want ${k?.let { want[it] }} got ${k?.let { got[it] }}")
        }
        for (a in visible) {
            val g1 = src.groupOf(a)?.uuid ?: ""
            val b = out.alarmByUuid(a.uuid)!!
            val g2 = out.groupOf(b)?.uuid ?: ""
            if (g1 != g2) return fail(seed, "group of ${a.uuid}: $g1 vs $g2")
        }
        val gs = { d: StoreData -> d.groups.map { it.copy(id = 0) }.toSet() }
        if (gs(src) != gs(out)) return fail(seed, "groups differ")
        if (out.daysOff != src.daysOff) return fail(seed, "daysOff differ")
        if (out.settings != src.settings.copy(healthAck = emptySet())) return fail(seed, "settings differ")
        for (b in out.alarms) {
            val ring = Engine.pendingRing(b, out.groupOf(b), out.state(b.id), F.ZONE, out.daysOff)
            if (ring != null && ring.at <= now) return fail(seed, "restored ${b.uuid} rings at ${ring.at} <= now")
        }
        for (a in visible) {
            if (!a.oneOff || !a.enabled || a.date != null) continue
            val r1 = Engine.pendingRing(a, null, src.state(a.id), F.ZONE, src.daysOff) ?: continue
            if (r1.occurrence <= now) continue
            val b = out.alarmByUuid(a.uuid)!!
            val r2 = Engine.pendingRing(b, null, out.state(b.id), F.ZONE, out.daysOff)
            if (r2?.occurrence != r1.occurrence) return fail(seed, "dateless one-off ${a.uuid} moved: ${r1.occurrence} -> ${r2?.occurrence}")
        }
        val (again, rep2) = Restore.apply(out, dec.doc, RestoreMode.MERGE, now, F.ZONE) { gen.next() }
        if (rep2.added != 0 || again.alarms.size != out.alarms.size || again.groups.size != out.groups.size) return fail(seed, "merge after replace added ${rep2.added}")
        val re = Backup.encode(Backup.fromStore(out, now, F.ZONE, "0.2.0", 20), pretty = seed % 2 == 0L)
        if (Backup.decode(re).let { it !is Decoded.Ok || it.doc.alarms.size != doc.alarms.size }) return fail(seed, "re-export differs")
    }
}
