package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.backup.Defaults
import com.lulabs.wakelu.backup.Rules
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.StoreJson
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02Engine
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Series
import org.json.JSONObject
import com.lulabs.wakelu.v10.old011.data.StoreData as D11
import com.lulabs.wakelu.v10.old011.engine.Engine as E11

/*
 * Wakelu 1.0 lane U, part 1a: 0.1.1 (vc11) -> current. The current code's own load path, step by step as
 * Store.read runs it (data/Store.kt:36,88 + data/Store02.kt:66-97): StoreJson.decodeVersioned(JSONObject(file)) ->
 * X02Data.upgrade(d, now, from01 = schema in 1 until 2) -> X02Data.detect(store installId, marker) (0.1.1 never wrote
 * a marker) -> UPGRADE -> new installId. Then: every 0.1.1 field by name, the documented 0.2 migration values for the
 * fields 0.1.1 didn't have, persist + reload (schema 2, idempotent, a later user choice is never re-defaulted), and
 * the next ring of every alarm, current engine (X02Engine facade, off = the store's calendar) vs the 0.1.1 engine, at
 * the 50 fixed instants in America/Los_Angeles and Asia/Taipei.
 */
object Upgrade011 {
    fun run() {
        T.group = "u011-load"
        val src = Fix011.store()
        T.check("fixture: 0.1.1 store has 16 alarms, 2 groups, 2 active rings, a pending test", src.alarms.size == 16 &&
            src.groups.size == 2 && src.active.size == 2 && src.test != null) { "alarms=${src.alarms.size}" }
        val text = Frozen.text("store-011.json", Fix011.json(src))
        T.check("0.1.1 reads its own fixture back equal (data classes)", Fix011.decode(text) == src)

        val (loaded, schema) = StoreJson.decodeVersioned(JSONObject(text))
        T.check("current decodeVersioned: a 0.1.1 file is schema 1", schema == 1) { "schema=$schema" }
        val from01 = schema in 1 until StoreJson.SCHEMA
        T.check("Store02 rule: from01 = schema in 1 until ${StoreJson.SCHEMA}", from01)
        val up = X02Data.upgrade(loaded, NOW1, from01)
        T.check("migration ran (store changed: uuids + skipDaysOff)", up != loaded)
        T.check("detect(0.1.1 store \"\", no marker) = UPGRADE", X02Data.detect(up.installId, null) == X02Data.Install.UPGRADE)
        val cur = up.copy(installId = X02Data.newInstallId(NOW1))        // Store02.assignId (marker first, then the store)
        T.check("new installId is a valid uuid", Rules.uuidOk(cur.installId)) { cur.installId }

        fieldChecks(src, cur)
        persistChecks(cur)
        nextRingChecks(src, cur)
    }

    private fun fieldChecks(src: D11, cur: StoreData) {
        T.group = "u011-fields"
        T.check("alarm list order kept", src.alarms.map { it.id } == cur.alarms.map { it.id }) { "${cur.alarms.map { it.id }}" }
        val v01 = f(src.alarms.first()).names()
        val uuids = HashSet<String>()
        for (a0 in src.alarms) {
            val a = cur.alarm(a0.id)
            if (a == null) { T.check("alarm ${a0.id} present", false); continue }
            val curShared = f(a).only(v01).map { if (it.first == "series") "series" to a.series?.let { s -> "${s.intervalMin}/${s.count}" } else it }
            T.fields("alarm ${a0.id} (${a0.label.take(12)}): all 22 0.1.1 fields equal", f(a0).vs(curShared))
            val wantSkip = !a0.isTest && Defaults.skipDaysOffFor(a0.days, a.series)
            T.fields("alarm ${a0.id}: 0.2 fields = migration values", listOf(
                Triple("skipDaysOff", wantSkip, a.skipDaysOff), Triple("skipRingAt", 0L, a.skipRingAt),
                Triple("wakeCheckMin", 0, a.wakeCheckMin), Triple("sunriseMin", 0, a.sunriseMin),
                Triple("createdBy", "user", a.createdBy), Triple("updatedBy", "user", a.updatedBy), Triple("updatedAt", 0L, a.updatedAt),
                Triple("series.style", if (a0.series == null) null else Series.REPEAT, a.series?.style),
                Triple("uuid valid", true, Rules.uuidOk(a.uuid)), Triple("uuid unique", true, uuids.add(a.uuid))))
        }
        T.check("no extra alarms", cur.alarms.size == src.alarms.size)
        for (g0 in src.groups) {
            val g = cur.groups.firstOrNull { it.id == g0.id }
            if (g == null) { T.check("group ${g0.id} present", false); continue }
            T.fields("group ${g0.id}: 5 fields equal", f(g0).vs(f(g).only(f(g0).names())))
            T.check("group ${g0.id}: uuid valid + unique (alarms and groups)", Rules.uuidOk(g.uuid) && uuids.add(g.uuid)) { g.uuid }
        }
        for ((id, s0) in src.states) {
            val s = cur.states[id]
            if (s == null) { T.check("state $id present", false); continue }
            T.fields("state $id: 6 fields equal, wake fields 0", f(s0).vs(f(s).only(f(s0).names())) + listOf(
                Triple("wakePromptAt", 0L, s.wakePromptAt), Triple("wakeRingAt", 0L, s.wakeRingAt),
                Triple("wakeOccurrence", 0L, s.wakeOccurrence), Triple("wakeCount", 0, s.wakeCount)))
        }
        T.check("states: same ids", src.states.keys == cur.states.keys)
        src.active.forEachIndexed { k, x -> T.fields("active[$k]: 5 fields equal", f(x).vs(f(cur.active[k]))) }
        T.fields("settings: 12 fields equal", f(src.settings).vs(f(cur.settings)))
        T.fields("store top-level fields equal", top(src).vs(top(cur).only(top(src).names())))
        T.fields("days off = empty calendar (nothing is off)", f(DaysOffCalendar()).vs(f(cur.daysOff)))
        T.check("lastZone = \"\" (unknown: ZoneHop only records the zone)", cur.lastZone == "")
        for (z in ZONES) {
            val hop = ZoneHop.apply(cur, z, NOW1)
            T.check("ZoneHop.apply in ${z.id}: alarms + states untouched, lastZone recorded",
                hop.alarms == cur.alarms && hop.states == cur.states && hop.lastZone == z.id)
        }
    }

    private fun persistChecks(cur: StoreData) {
        T.group = "u011-persist"
        val text2 = StoreJson.encode(cur).toString()
        val (d2, v2) = StoreJson.decodeVersioned(JSONObject(text2))
        T.check("persisted as schema 2", v2 == 2) { "v=$v2" }
        T.check("re-read equals what was written (data classes)", d2 == cur)
        val again = X02Data.upgrade(d2, NOW1 + 60_000L, from01 = false)
        T.check("second start: upgrade(from01 = false) changes nothing", again == d2)
        T.check("second start: detect(id, marker) = SAME", X02Data.detect(d2.installId, cur.installId) == X02Data.Install.SAME)
        // Their choice after the update survives restarts: weekday alarm 1 (default skipDaysOff = true) switched to false.
        val mine = d2.withAlarm(d2.alarm(1)!!.copy(skipDaysOff = false))
        val (d3, _) = StoreJson.decodeVersioned(JSONObject(StoreJson.encode(mine).toString()))
        T.check("a skipDaysOff the user changed after the update is never re-defaulted",
            X02Data.upgrade(d3, NOW1 + 120_000L, from01 = false).alarm(1)!!.skipDaysOff == false)
    }

    private fun nextRingChecks(src: D11, cur: StoreData) {
        T.group = "u011-nextring"
        val real = src.alarms.filter { !it.isTest }
        var compared = 0
        for (z in ZONES) {
            for (t in INSTANTS) {
                val bad = ArrayList<String>()
                for (a0 in real) {
                    val old = f(E11.nextRing(a0, src.groupOf(a0), src.state(a0.id), t, z))
                    val a = cur.alarm(a0.id)!!
                    val now = f(X02Engine.nextAfter(cur, a, cur.state(a.id), t, z))
                    compared++
                    if (old != now) bad += "alarm ${a0.id}: 0.1.1=$old current=$now"
                }
                T.check("${z.id} t=${java.time.Instant.ofEpochMilli(t)}: next ring of all ${real.size} alarms equal", bad.isEmpty()) { bad.joinToString("; ") }
            }
            val badP = real.filter { a0 ->
                f(E11.pendingRing(a0, src.groupOf(a0), src.state(a0.id), z)) != f(X02Engine.pending(cur, cur.alarm(a0.id)!!, z))
            }.map { it.id }
            T.check("${z.id}: pending ring (after each watermark) of every alarm equal", badP.isEmpty()) { "alarms $badP" }
            T.check("${z.id}: earliest ring over the store equal", f(E11.earliest(real, src.groups, src.states, z)) ==
                f(X02Engine.earliest(cur, cur.alarms.filter { !it.isTest }, z)))
            val badB = real.filter { a0 ->
                val o = E11.ringsBetween(a0, src.groupOf(a0), src.state(a0.id), NOW1, NOW1 + 21 * 86_400_000L, z, 80).map { f(it) }
                val n = X02Engine.between(cur, cur.alarm(a0.id)!!, NOW1, NOW1 + 21 * 86_400_000L, z, 80).map { f(it) }
                o != n
            }.map { it.id }
            T.check("${z.id}: every ring of the next 21 days (ringsBetween) equal", badB.isEmpty()) { "alarms $badB" }
        }
        T.note("u011-nextring: $compared (alarm, instant, zone) next-ring pairs compared")
    }
}
