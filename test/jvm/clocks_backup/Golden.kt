package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.test.clocks.backup.v1.Backup as V1
import java.time.ZoneId
import java.util.Random

/* Lane B (a) golden bytes: for random StoreData, the 0.4 encoder's output for every v1-only section set (ALL / SYNC /
 * single sections / none / Section.values() with no clocks object / a stray clocks object without the CLOCKS section)
 * must equal the BASE encoder's (V1 = base Backup.kt re-packaged) byte for byte, pretty and compact, and fromStore must
 * build the same doc. Plus a decode differential on those 0.2 bytes. */
object Golden {
    var n = 0
    var diffs = 0
    var decN = 0
    var decDiffs = 0
    val examples = ArrayList<String>()

    private val ZONES = listOf(ZoneId.of("America/Los_Angeles"), ZoneId.of("Asia/Taipei"), ZoneId.of("UTC"))
    val SETS: List<Set<Section>> = listOf(
        Backup.ALL, Backup.SYNC, setOf(Section.ALARMS), setOf(Section.DAYS_OFF), setOf(Section.SETTINGS), emptySet(),
        setOf(Section.ALARMS, Section.SETTINGS), setOf(Section.DAYS_OFF, Section.SETTINGS),
        Section.values().toSet(), Backup.SYNC + Section.CLOCKS,
    )

    private fun note(s: String) { if (examples.size < 10) examples += s }

    fun run(stores: Int) {
        for (k in 0 until stores) {
            val seed = 7000L + k
            val d = RandStore(seed).store()
            val zone = ZONES[k % ZONES.size]
            val r = Random(seed)
            for (secs in SETS) for (pretty in listOf(true, false)) {
                n++
                val newDoc = Backup.fromStore(d, F.NOW, zone, "0.2.0", 20, secs)
                val oldDoc = V1.fromStore(d, F.NOW, zone, "0.2.0", 20, secs)
                // half of the CLOCKS-less docs carry a stray clocks object, which must NOT be written
                val probe = if (Section.CLOCKS !in secs && r.nextBoolean()) newDoc.copy(clocks = ClocksGen.clocks(r)) else newDoc
                val a = Backup.encode(probe, pretty)
                val b = V1.encode(oldDoc, pretty)
                if (newDoc != oldDoc) { diffs++; note("seed $seed $secs: fromStore docs differ") }
                else if (a != b) {
                    diffs++
                    val i = a.zip(b).indexOfFirst { (x, y) -> x != y }.let { if (it < 0) minOf(a.length, b.length) else it }
                    note("seed $seed $secs pretty=$pretty: bytes differ at $i: …${a.substring(maxOf(0, i - 30), minOf(a.length, i + 30))}… vs …${b.substring(maxOf(0, i - 30), minOf(b.length, i + 30))}…")
                }
                decN++
                if (Backup.decode(b) != V1.decode(b)) { decDiffs++; note("seed $seed $secs pretty=$pretty: decode differs from 0.2") }
            }
        }
    }
}

/* Differential decode fuzz: mutated 0.2 files decode EXACTLY as the 0.2 decoder does them (same doc, same warnings, same
 * error + detail), except the two intended differences — a top-level version 2 (0.2: TOO_NEW) or a top-level "clocks"
 * key — which are skipped and counted. */
object Diff {
    var n = 0
    var mismatches = 0
    var skipped = 0
    val examples = ArrayList<String>()

    private fun intended(text: String): Boolean {
        val p = MiniJson.parse(text) as? JsonParse.Ok ?: return false
        val o = p.value as? JObj ?: return false
        return o.fields["version"] == JLong(2) || o.fields.containsKey("clocks")
    }

    fun run(count: Int) {
        val r = Random(20261110L)
        val docs = (0 until 40).map { k ->
            val d = RandStore(8000L + k).store()
            V1.encode(V1.fromStore(d, F.NOW, F.ZONE, "0.2.0", 20, Golden.SETS[k % 8]), pretty = k % 2 == 0)
        } + Fixtures.ALL_V1.map { it.second }
        for (k in 0 until count) {
            n++
            val src = docs[r.nextInt(docs.size)]
            val m = if (k % 25 == 0) src else Fuzz2.mutate(r, src)
            try {
                if (intended(m)) { skipped++; continue }
                val a = Backup.decode(m)
                val b = V1.decode(m)
                if (a != b) { mismatches++; if (examples.size < 8) examples += "diff on ${m.take(100)}: new=$a old=$b".take(400) }
            } catch (t: Throwable) { mismatches++; if (examples.size < 8) examples += "threw $t" }
        }
    }
}
