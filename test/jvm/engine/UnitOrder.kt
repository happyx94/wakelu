package com.lulabs.wakelu.test.engine

import com.lulabs.wakelu.engine.ListOrder
import com.lulabs.wakelu.engine.ListOrder.Item
import java.util.Random

/* Unit tests, 0.1.1: ListOrder — "sorted by which rings next" for every alarm list (widgets + Alarm tab). */

fun orderCases(t: Suite) {
    val base = z("2026-11-08T15:36:00Z") // Sun Nov 8, 2026 07:36 PST (the 0.1.0 screenshot's time)
    fun at(min: Long) = base + min * M

    // The 0.1.0 bug: header "8:00 AM · in 24 m" but the 8:00 Weekend-group row sat last.
    val late = Item(1, at(14 * 60 + 39), null, 22 * 60 + 15)   // 10:15 PM today, ungrouped
    val six30 = Item(2, at(22 * 60 + 54), null, 6 * 60 + 30)   // 6:30 AM tomorrow, ungrouped
    val nine30 = Item(3, at(25 * 60 + 54), null, 9 * 60 + 30)  // 9:30 AM tomorrow, ungrouped
    val weekend = Item(4, at(24), 7L, 8 * 60)                   // 8:00 AM today, group 7 "Weekend"
    val shot = listOf(late, six30, nine30, weekend)

    t.case("order: flat puts the group alarm that rings next first (0.1.0 widget bug)") {
        eq(listOf(4L, 1L, 2L, 3L), ListOrder.flatIds(shot))
    }
    t.case("order: sections put the section holding the next ring first") {
        val s = ListOrder.sections(shot, listOf(7L))
        eq(listOf<Long?>(7L, null), s.map { it.first })
        eq(4L, s[0].second.first().id)
        eq(listOf(1L, 2L, 3L), s[1].second.map { it.id })
    }
    t.case("order: rows without a ring go after, by time of day then id") {
        val off1 = Item(10, null, null, 9 * 60)
        val off2 = Item(9, null, null, 6 * 60)
        val off3 = Item(8, null, null, 6 * 60)
        eq(listOf(4L, 1L, 8L, 9L, 10L), ListOrder.flatIds(listOf(off1, late, off2, weekend, off3)))
    }
    t.case("order: equal ring instants tie-break by time of day, then id") {
        val a = Item(5, at(60), null, 8 * 60)
        val b = Item(3, at(60), null, 8 * 60)
        val c = Item(1, at(60), null, 9 * 60)
        eq(listOf(3L, 5L, 1L), ListOrder.flatIds(listOf(c, a, b)))
    }
    t.case("order: held row (switched off from a widget, keeps the ring it had) slots by that ring") {
        val held = Item(6, at(10), null, 7 * 60 + 46)
        eq(listOf(6L, 4L, 1L), ListOrder.flatIds(listOf(late, weekend, held)))
    }
    t.case("order: empty groups keep a section after ringing ones, ungrouped no-ring first, then group order") {
        val offLoose = Item(11, null, null, 5 * 60)
        val s = ListOrder.sections(listOf(offLoose, weekend), listOf(9L, 7L, 8L))
        eq(listOf<Long?>(7L, null, 9L, 8L), s.map { it.first })
        eq(0, s[2].second.size); eq(0, s[3].second.size)
    }
    t.case("order: no ungrouped alarms -> no ungrouped section") {
        val s = ListOrder.sections(listOf(weekend), listOf(7L))
        eq(listOf<Long?>(7L), s.map { it.first })
    }
    t.case("order: an item in an unknown group counts as ungrouped") {
        val stray = Item(12, at(5), 99L, 7 * 60 + 41)
        val s = ListOrder.sections(listOf(stray, weekend), listOf(7L))
        eq(listOf<Long?>(null, 7L), s.map { it.first })
        eq(12L, s[0].second.first().id)
    }
    t.case("order: random lists — flat sorted, sections partition, first row = next ring (3000 cases)") {
        val r = Random(20261108L)
        repeat(3000) { n ->
            val groups = (1..r.nextInt(4)).map { it.toLong() * 10 }
            val items = (1..(1 + r.nextInt(12))).map { i ->
                val g = if (groups.isEmpty() || r.nextInt(3) == 0) null else groups[r.nextInt(groups.size)]
                val hasRing = r.nextInt(5) != 0
                Item(i.toLong(), if (hasRing) at(r.nextInt(3 * 24 * 60).toLong()) else null, g, r.nextInt(24 * 60))
            }
            val flat = ListOrder.flat(items)
            for (k in 1 until flat.size) {
                val p = flat[k - 1]; val q = flat[k]
                if (p.at == null) yes(q.at == null, "case $n: ring row after a no-ring row")
                if (p.at != null && q.at != null) yes(p.at <= q.at, "case $n: flat not in ring order")
            }
            val secs = ListOrder.sections(items, groups)
            val all = secs.flatMap { it.second }.map { it.id }.sorted()
            eq(items.map { it.id }.sorted(), all, "case $n: sections must hold every item once")
            eq(groups.size + (if (items.any { it.groupId == null }) 1 else 0), secs.size, "case $n: section count")
            secs.forEach { (_, v) -> eq(ListOrder.flat(v).map { it.id }, v.map { it.id }, "case $n: section not flat-sorted") }
            val firstShown = secs.firstOrNull { it.second.isNotEmpty() }?.second?.first()
            if (flat.first().at != null) {
                eq(flat.first().at, firstShown?.at, "case $n: first row must be the next ring")
                eq(flat.first().tod, firstShown?.tod, "case $n: first row tie-break")
            }
        }
    }
}
