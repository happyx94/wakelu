package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.CityKeys
import com.lulabs.wakelu.clocks.timer.ClocksEngine
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Preset
import com.lulabs.wakelu.clocks.timer.Presets
import com.lulabs.wakelu.clocks.timer.Refusal
import com.lulabs.wakelu.test.clocks.timer.F.MIN

/* Presets (one-tap chips) + the world-clock city key list + lastTab. */
object PresetCases {
    fun run() {
        presets()
        cities()
        tabs()
    }

    private fun presets() {
        val d = Presets.DEFAULTS
        T.eq("p.defaults.lengths", d.map { it.lengthMs / MIN }, listOf(1L, 3L, 5L, 10L, 15L, 30L))
        T.eq("p.defaults.names-empty", d.all { it.name.isEmpty() }, true)
        T.eq("p.defaults.ids", d.map { it.id }, listOf("default-1m", "default-3m", "default-5m", "default-10m", "default-15m", "default-30m"))
        T.eq("p.state-default", ClocksState().presets, d)
        val id = F.ids("p-")
        val a = Presets.add(d, 2 * MIN, "", id)
        T.test("p.add") { a.ok && a.id == "p-0" && a.items.size == 7 && a.items.last() == Preset("p-0", "", 120_000) }
        val dup = Presets.add(d, 5 * MIN, "", id)
        T.test("p.add.duplicate") { dup.refusal == Refusal.DUPLICATE && dup.id == "default-5m" && dup.items === d }
        val eggs = Presets.add(d, 5 * MIN, " Eggs ", id)
        T.test("p.add.same-length-other-name") { eggs.ok && eggs.items.last().name == "Eggs" }
        T.eq("p.add.duplicate-case-insensitive", Presets.add(eggs.items, 5 * MIN, "eggs", id).refusal, Refusal.DUPLICATE)
        T.eq("p.add.bad-length", Presets.add(d, 0, "", id).refusal, Refusal.BAD_LENGTH)
        T.eq("p.add.not-whole", Presets.add(d, 61_500, "", id).refusal, Refusal.BAD_LENGTH)
        T.eq("p.add.over-max", Presets.add(d, 360_000_000, "", id).refusal, Refusal.BAD_LENGTH)
        var full = d
        for (k in 1..18) full = Presets.add(full, (40 + k) * MIN, "", id).items
        T.eq("p.full.size", full.size, 24)
        T.eq("p.add.too-many", Presets.add(full, 99 * MIN, "", id).refusal, Refusal.TOO_MANY)
        T.eq("p.add.full-duplicate-reports-dup", Presets.add(full, MIN, "", id).refusal, Refusal.DUPLICATE)
        T.eq("p.add.bad-id-source", Presets.add(d, 2 * MIN, "", { "" }).refusal, Refusal.BAD_ID)
        T.eq("p.add.colliding-id-source", Presets.add(d, 2 * MIN, "", { "default-1m" }).refusal, Refusal.BAD_ID)
        T.eq("p.add.name-cleaned", Presets.add(d, 2 * MIN, "Tea\u0000\ttime", id).items.last().name, "Tea time")
        val r = Presets.rename(eggs.items, "default-1m", "Quick")
        T.test("p.rename") { r.ok && r.items[0].name == "Quick" }
        T.eq("p.rename.collision", Presets.rename(eggs.items, "default-5m", "EGGS").refusal, Refusal.DUPLICATE)
        T.eq("p.rename.self-ok", Presets.rename(eggs.items, eggs.id!!, "eggs").ok, true)
        T.eq("p.rename.unknown", Presets.rename(d, "x", "y").refusal, Refusal.NOT_FOUND)
        val del = Presets.delete(d, "default-3m")
        T.test("p.delete") { del.ok && del.items.size == 5 && Presets.find(del.items, "default-3m") == null }
        T.eq("p.delete.unknown", Presets.delete(d, "x").refusal, Refusal.NOT_FOUND)
        T.eq("p.move.to-front", Presets.move(d, "default-30m", 0).items.map { it.lengthMs / MIN }, listOf(30L, 1L, 3L, 5L, 10L, 15L))
        T.eq("p.move.to-end", Presets.move(d, "default-1m", 5).items.map { it.lengthMs / MIN }, listOf(3L, 5L, 10L, 15L, 30L, 1L))
        T.eq("p.move.middle", Presets.move(d, "default-1m", 2).items.map { it.lengthMs / MIN }, listOf(3L, 5L, 1L, 10L, 15L, 30L))
        T.eq("p.move.bad-index", Presets.move(d, "default-1m", 6).refusal, Refusal.BAD_INDEX)
        T.eq("p.move.negative", Presets.move(d, "default-1m", -1).refusal, Refusal.BAD_INDEX)
        T.eq("p.move.unknown", Presets.move(d, "q", 0).refusal, Refusal.NOT_FOUND)
        T.eq("p.find", Presets.find(d, "default-15m")?.lengthMs, 15 * MIN)
    }

    private fun cities() {
        val e = emptyList<String>()
        val a = CityKeys.add(e, "tz:America/Los_Angeles")
        T.test("c.add") { a.ok && a.items == listOf("tz:America/Los_Angeles") }
        T.eq("c.add.duplicate", CityKeys.add(a.items, "tz:America/Los_Angeles").refusal, Refusal.DUPLICATE)
        T.eq("c.add.empty", CityKeys.add(e, "").refusal, Refusal.BAD_ID)
        T.eq("c.add.spaces", CityKeys.add(e, " x").refusal, Refusal.BAD_ID)
        T.eq("c.add.control", CityKeys.add(e, "a\u0000").refusal, Refusal.BAD_ID)
        T.eq("c.add.65-chars", CityKeys.add(e, "k".repeat(65)).refusal, Refusal.BAD_ID)
        T.eq("c.add.64-chars", CityKeys.add(e, "k".repeat(64)).ok, true)
        T.eq("c.add.cjk", CityKeys.add(e, "city:台北").ok, true)
        var full = e
        for (k in 0 until 30) full = CityKeys.add(full, "c$k").items
        T.eq("c.add.too-many", CityKeys.add(full, "c99").refusal, Refusal.TOO_MANY)
        val three = listOf("a", "b", "c")
        T.eq("c.remove", CityKeys.remove(three, "b").items, listOf("a", "c"))
        T.eq("c.remove.unknown", CityKeys.remove(three, "z").refusal, Refusal.NOT_FOUND)
        T.eq("c.removeAll", CityKeys.removeAll(three, listOf("a", "c", "zz")).items, listOf("b"))
        T.eq("c.move", CityKeys.move(three, "c", 0).items, listOf("c", "a", "b"))
        T.eq("c.move.bad", CityKeys.move(three, "c", 3).refusal, Refusal.BAD_INDEX)
        T.eq("c.sanitize", CityKeys.sanitize(listOf("a", "", "a", "b", " c", "d")), listOf("a", "b", "d"))
        T.eq("c.sanitize.cap", CityKeys.sanitize((0 until 40).map { "k$it" }).size, 30)
    }

    private fun tabs() {
        val s = ClocksState()
        T.eq("tab.default", s.lastTab, ClocksState.TAB_ALARM)
        T.eq("tab.set", ClocksEngine.setLastTab(s, ClocksState.TAB_TIMER).lastTab, 3)
        T.eq("tab.set.out-of-range", ClocksEngine.setLastTab(s, 4) === s, true)
        T.eq("tab.set.same-instance", ClocksEngine.setLastTab(s, 0) === s, true)
    }
}
