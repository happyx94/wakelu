// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/engine/ListOrder.kt (sha256 ffb24cfd27b4a125), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.engine

/*
 * Wakelu 0.1.1 (coordinator-owned contract, pure Kotlin, JVM-tested in test/jvm/engine/UnitOrder.kt).
 * The ONE ordering rule for alarm lists, shared by the widgets and the app's Alarm tab. The promise made to the user is
 * "sorted by which rings next": the first row is always the alarm that rings next (the one a header names), and every
 * row that has a ring time follows in ring order.
 *
 * 0.1.0 bug this replaces: the tall Alarms widget listed ungrouped alarms first and groups after, so a group alarm that
 * rang next (8:00 AM, "in 24 m" in the header) sat LAST under its group header.
 */
object ListOrder {
    /**
     * One row to order.
     * @param id    alarm id (last tie-break, keeps the order stable)
     * @param at    the instant the row sorts by: its next ring (snooze / series rings included), or, for a row held in
     *              place after a widget switch-off, the ring it had. null = no ring ahead (off, paused, …).
     * @param groupId the alarm's group (null = ungrouped). Only [sections] uses it.
     * @param tod   minutes since local midnight of the alarm's set time (tie-break for equal [at], and the order of
     *              rows without a ring).
     */
    data class Item(val id: Long, val at: Long?, val groupId: Long? = null, val tod: Int = 0)

    private val cmp: Comparator<Item> = compareBy<Item>({ if (it.at == null) 1 else 0 }, { it.at ?: 0L }, { it.tod }, { it.id })

    /** Flat order: rows with a ring time first, earliest first; then rows without one by time of day, then id. */
    fun flat(items: List<Item>): List<Item> = items.sortedWith(cmp)

    /** Ids in [flat] order (convenience for callers holding their own row objects). */
    fun flatIds(items: List<Item>): List<Long> = flat(items).map { it.id }

    /**
     * Grouped order (a list with group sections, e.g. the app's Alarm tab when sorted by next ring). Sections are keyed
     * by group id, null = the ungrouped alarms, and the ungrouped section takes part in the ordering like any group.
     * Sections with a ring are ordered by their earliest [Item.at]; sections with no ring follow: the ungrouped one
     * first, then groups in [groupIds] order. Every id in [groupIds] gets a section (possibly empty, so empty groups stay
     * visible); items whose group isn't in [groupIds] count as ungrouped. Within a section: [flat].
     * Guarantee (tested): when anything rings, the first item of the first non-empty section rings at [flat]'s first
     * item's instant (the same row unless two rows tie on instant and time of day).
     */
    fun sections(items: List<Item>, groupIds: List<Long>): List<Pair<Long?, List<Item>>> {
        val known = groupIds.toSet()
        val byKey = LinkedHashMap<Long?, MutableList<Item>>()
        byKey[null] = ArrayList()
        for (g in groupIds) byKey.getOrPut(g) { ArrayList() }
        for (x in items) {
            val key: Long? = if (x.groupId != null && x.groupId in known) x.groupId else null
            byKey.getValue(key).add(x)
        }
        val keyIndex = HashMap<Long?, Int>()
        var i = 0
        for (k in byKey.keys) keyIndex[k] = i++
        val secs = byKey.entries.map { e -> Pair(e.key, flat(e.value)) }
            .filter { p -> p.first != null || p.second.isNotEmpty() }
        fun earliest(v: List<Item>): Long? = v.firstOrNull()?.at
        return secs.sortedWith(compareBy<Pair<Long?, List<Item>>>(
            { p -> if (earliest(p.second) == null) 1 else 0 },
            { p -> earliest(p.second) ?: 0L },
            { p -> if (earliest(p.second) == null) 0 else p.second.first().tod },
            { p -> keyIndex.getValue(p.first) },
        ))
    }
}
