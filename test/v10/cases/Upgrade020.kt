package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.StoreJson
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02Engine
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.engine.Engine
import org.json.JSONObject
import com.lulabs.wakelu.v10.old020.data.StoreData as D20
import com.lulabs.wakelu.v10.old020.engine.Engine as E20

/*
 * Wakelu 1.0 lane U, part 1b: 0.2.0 (vc18) -> current. Same load path as Upgrade011; a 0.2 file is schema 2, so
 * upgrade(from01 = false) must change NOTHING (every uuid already valid) and detect(store id, marker = the id 0.2
 * wrote) = SAME (no new id, no "restored" notice). Every one of the 30 alarm / 6 group / 10 state fields, the
 * days-off calendar, settings and the top-level fields by name; next ring of every alarm, current engine vs the 0.2.0
 * engine, both with the store's own calendar, at the 50 instants in both zones, plus wake-up prompt and sunrise start.
 */
object Upgrade020 {
    fun run() {
        T.group = "u020-load"
        val src = Fix020.store()
        T.check("fixture: 0.2 store has 19 alarms incl. HOURLY + wake check + sunrise", src.alarms.size == 19 &&
            src.alarms.any { it.series?.style == 1 && it.skipRingAt != 0L } && src.states.values.any { it.wakePromptAt > NOW0 } &&
            src.alarms.any { it.sunriseMin == 15 }) { "alarms=${src.alarms.size}" }
        val text = Frozen.text("store-020.json", Fix020.json(src))
        T.check("0.2.0 reads its own fixture back equal (data classes)", Fix020.decode(text) == src)

        val (loaded, schema) = StoreJson.decodeVersioned(JSONObject(text))
        T.check("current decodeVersioned: a 0.2.0 file is schema 2", schema == 2) { "schema=$schema" }
        val from01 = schema in 1 until StoreJson.SCHEMA
        T.check("from01 = false", !from01)
        val up = X02Data.upgrade(loaded, NOW1, from01)
        T.check("upgrade(from01 = false) changes nothing on a 0.2 store", up == loaded)
        T.check("detect(0.2 id, 0.2 marker) = SAME", X02Data.detect(up.installId, src.installId) == X02Data.Install.SAME)
        T.check("ZoneHop in the same zone (America/Los_Angeles) returns the store itself", ZoneHop.apply(up, LA, NOW1) === up)

        fieldChecks(src, up)
        T.group = "u020-persist"
        val (d2, v2) = StoreJson.decodeVersioned(JSONObject(StoreJson.encode(up).toString()))
        T.check("current re-encode -> re-read equal, schema 2", d2 == up && v2 == 2)
        T.check("current writer is byte-identical to the 0.2.0 writer for the same data", StoreJson.encode(up).toString() == text) {
            jdiff(JSONObject(StoreJson.encode(up).toString()), JSONObject(text)).joinToString("; ")
        }
        nextRingChecks(src, up)
    }

    private fun fieldChecks(src: D20, cur: StoreData) {
        T.group = "u020-fields"
        T.check("alarm list order kept", src.alarms.map { it.id } == cur.alarms.map { it.id })
        for (a0 in src.alarms) {
            val a = cur.alarm(a0.id) ?: run { T.check("alarm ${a0.id} present", false); null } ?: continue
            T.fields("alarm ${a0.id} (${a0.label.take(12)}): all 30 fields equal", f(a0).vs(f(a)))
        }
        for (g0 in src.groups) {
            val g = cur.groups.firstOrNull { it.id == g0.id } ?: run { T.check("group ${g0.id} present", false); null } ?: continue
            T.fields("group ${g0.id}: 6 fields equal", f(g0).vs(f(g)))
        }
        for ((id, s0) in src.states) {
            val s = cur.states[id] ?: run { T.check("state $id present", false); null } ?: continue
            T.fields("state $id: 10 fields equal", f(s0).vs(f(s)))
        }
        T.check("states: same ids", src.states.keys == cur.states.keys)
        src.active.forEachIndexed { k, x -> T.fields("active[$k]: 5 fields equal", f(x).vs(f(cur.active[k]))) }
        T.fields("settings: 12 fields equal", f(src.settings).vs(f(cur.settings)))
        T.fields("days off: 4 fields equal", f(src.daysOff).vs(f(cur.daysOff)))
        T.fields("store top-level fields equal (installId, lastZone incl.)", top(src).vs(top(cur)))
        // The calendar answers the same per date over the test window (US holidays incl. observed days, ranges, workdays).
        val bad = ArrayList<String>()
        var day = java.time.LocalDate.of(2026, 3, 1)
        while (!day.isAfter(java.time.LocalDate.of(2027, 3, 31))) {
            if (src.daysOff.isOff(day) != cur.daysOff.isOff(day)) bad += day.toString()
            day = day.plusDays(1)
        }
        T.check("days off: isOff(date) equal on every date 2026-03-01..2027-03-31", bad.isEmpty()) { bad.take(10).joinToString() }
        T.check("days off: tomorrow (Veterans Day) and 2026-12-24 are off, workday 2026-12-28 is not",
            cur.daysOff.isOff(d("2026-11-11")) && cur.daysOff.isOff(d("2026-12-24")) && !cur.daysOff.isOff(d("2026-12-28")))
    }

    private fun nextRingChecks(src: D20, cur: StoreData) {
        T.group = "u020-nextring"
        val real = src.alarms.filter { !it.isTest }
        for (z in ZONES) {
            for (t in INSTANTS) {
                val bad = ArrayList<String>()
                for (a0 in real) {
                    val old = f(E20.nextRing(a0, src.groupOf(a0), src.state(a0.id), t, z, src.daysOff))
                    val now = f(X02Engine.nextAfter(cur, cur.alarm(a0.id)!!, cur.state(a0.id), t, z))
                    if (old != now) bad += "alarm ${a0.id}: 0.2.0=$old current=$now"
                }
                T.check("${z.id} t=${java.time.Instant.ofEpochMilli(t)}: next ring of all ${real.size} alarms equal", bad.isEmpty()) { bad.joinToString("; ") }
            }
            val badP = ArrayList<String>()
            for (a0 in real) {
                val a = cur.alarm(a0.id)!!
                val ro = E20.pendingRing(a0, src.groupOf(a0), src.state(a0.id), z, src.daysOff)
                val rn = X02Engine.pending(cur, a, z)
                if (f(ro) != f(rn)) badP += "${a0.id} ring"
                if (E20.wakePrompt(a0, src.groupOf(a0), src.state(a0.id)) != Engine.wakePrompt(a, cur.groupOf(a), cur.state(a.id))) badP += "${a0.id} wake"
                if (ro != null && rn != null && E20.sunriseStart(a0, ro) != Engine.sunriseStart(a, rn)) badP += "${a0.id} sunrise"
            }
            T.check("${z.id}: pending ring, wake-up prompt and sunrise start of every alarm equal", badP.isEmpty()) { badP.joinToString() }
            T.check("${z.id}: earliest ring over the store equal", f(E20.earliest(real, src.groups, src.states, z, src.daysOff)) ==
                f(X02Engine.earliest(cur, cur.alarms.filter { !it.isTest }, z)))
            val badB = real.filter { a0 ->
                val o = E20.ringsBetween(a0, src.groupOf(a0), src.state(a0.id), NOW1, NOW1 + 60 * 86_400_000L, z, 200, src.daysOff).map { f(it) }
                val n = X02Engine.between(cur, cur.alarm(a0.id)!!, NOW1, NOW1 + 60 * 86_400_000L, z, 200).map { f(it) }
                o != n
            }.map { it.id }
            T.check("${z.id}: every ring of the next 60 days (ringsBetween, days off included) equal", badB.isEmpty()) { "alarms $badB" }
        }
        // The pending ring at the moment of the update: the snoozed 08:05, the wake check, HOURLY's skipped 10:00.
        val p3 = X02Engine.pending(cur, cur.alarm(3)!!, LA)
        T.check("alarm 3 pending = the snooze/series ring at 08:05 (not lost by the update)", p3 != null && p3.at == la(2026, 11, 10, 8, 5)) { "${f(p3)}" }
        val p21 = X02Engine.pending(cur, cur.alarm(21)!!, LA)
        T.check("alarm 21 pending = its WAKE_CHECK ring", p21?.kind?.name == "WAKE_CHECK") { "${f(p21)}" }
        val p19 = X02Engine.pending(cur, cur.alarm(19)!!, LA)
        T.check("alarm 19 (HOURLY) skips exactly its 10:00 ring", p19 != null && p19.at != la(2026, 11, 10, 10, 0) && p19.at > NOW0) { "${f(p19)}" }
    }
}
