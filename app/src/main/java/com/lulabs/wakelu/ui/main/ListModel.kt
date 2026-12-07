package com.lulabs.wakelu.ui.main

import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.ListOrder
import com.lulabs.wakelu.ui.kit.DisplayRules
import java.time.ZoneId
import java.util.Locale

/**
 * One list section.
 *  - Sort modes 1 / 2: the ungrouped alarms (group == null) or one group with its alarms (possibly empty); a group's
 *    header is followed by its cards (hidden while the group is collapsed).
 *  - Sort mode 0 (0.1.1, lane A3, R4-S4): ONE card section ([tagged], group == null) holding EVERY alarm in ring order,
 *    each grouped card carrying its group tag; then the Groups block = one [headerOnly] section per group, whose
 *    [items] are its members (for the count and select-all) and are never drawn under its header.
 */
data class Section(val group: AlarmGroup?, val items: List<AlarmView>, val headerOnly: Boolean = false, val tagged: Boolean = false)

/** What the cards / headers call back into (MainActivity implements). */
interface ListCallbacks {
    fun onCardClick(id: Long)
    fun onCardLongClick(id: Long)
    fun onToggle(id: Long, on: Boolean)
    fun onSelect(id: Long, checked: Boolean)
    fun onUndoSkip(id: Long)
    fun onResume(id: Long)
    fun onMoveAlarm(id: Long, dir: Int)
    fun onGroupToggle(groupId: Long, on: Boolean)
    fun onGroupCollapse(groupId: Long, collapsed: Boolean)
    fun onGroupLongClick(groupId: Long)
    fun onMoveGroup(groupId: Long, dir: Int)
    fun onGroupSelect(groupId: Long, checked: Boolean)
}

enum class ListMode { NORMAL, SELECT, REORDER }

/**
 * Builds the sections the main list shows. Empty groups are always listed so they can be renamed / deleted / filled.
 *  - sortMode 0 "next ring" (the default) — 0.1.1, lane A3 (R4-S4; replaces lane A2's ListOrder.sections): the cards
 *    are ONE flat list in the shared rule engine/ListOrder.flat, exactly like the widget, so they read in strict ring
 *    order (10:45 today, 12:50 today, 07:00 tomorrow) and the FIRST card is the alarm the big header names. A grouped
 *    card shows its group as a tag on its sub-line; the groups follow as a Groups block (their headers: switch,
 *    rename / delete, select-all), in the app's group order (order, then id) like the widget's Groups block.
 *    Collapsing doesn't apply in this mode (no card is ever hidden); the stored collapsed flag is kept for modes 1 / 2.
 *    Rows without a ring (off, group off) follow the ringing ones, ordered by the ring they WOULD have if switched on
 *    (R4-N4, DisplayRules.offRank as ListOrder's `tod` input), then id.
 *  - sortMode 1 (time of day) and 2 (custom) are the user's explicit choice and stay as in 0.1.0: ungrouped alarms
 *    first (in AlarmRepo.views' order), then groups by their earliest time of day (1) or group.order (2).
 */
object ListModel {
    fun sections(views: List<AlarmView>, groups: List<AlarmGroup>, sortMode: Int,
                 nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<Section> {
        if (sortMode != 1 && sortMode != 2) return byNextRing(views, groups, nowMs, zone)
        val byGroup = views.groupBy { v -> if (v.group != null && groups.any { it.id == v.alarm.groupId }) v.alarm.groupId else 0L }
        val out = ArrayList<Section>()
        byGroup[0L]?.let { if (it.isNotEmpty()) out.add(Section(null, it)) }
        val gs = when (sortMode) {
            1 -> groups.sortedWith(compareBy<AlarmGroup>({ g -> byGroup[g.id].orEmpty().minOfOrNull { it.alarm.hour * 60 + it.alarm.minute } ?: Int.MAX_VALUE }, { it.order }, { it.id }))
            else -> groups.sortedWith(compareBy<AlarmGroup>({ it.order }, { it.id }))
        }
        for (g in gs) out.add(Section(g, byGroup[g.id].orEmpty()))
        return out
    }

    /** sortMode 0: every card in ListOrder.flat order (one tagged section), then one header-only section per group. */
    private fun byNextRing(views: List<AlarmView>, groups: List<AlarmGroup>, nowMs: Long, zone: ZoneId): List<Section> {
        val gById = groups.associateBy { it.id }
        val vById = views.associateBy { it.alarm.id }
        val cards = ListOrder.flat(views.map { item(it, gById, nowMs, zone) }).mapNotNull { vById[it.id] }
        val out = ArrayList<Section>()
        if (cards.isNotEmpty()) out.add(Section(null, cards, tagged = true))
        for (g in groups.sortedWith(compareBy<AlarmGroup>({ it.order }, { it.id }))) {
            out.add(Section(g, cards.filter { groupIdOf(it, gById) == g.id }, headerOnly = true))
        }
        return out
    }

    /** The view's group id when that group is listed (null = ungrouped; an unknown group counts as ungrouped). */
    private fun groupIdOf(v: AlarmView, gById: Map<Long, AlarmGroup>): Long? =
        v.alarm.groupId.takeIf { it != 0L && v.group != null && gById.containsKey(it) }

    /**
     * The ListOrder row of a view. at = AlarmView.next (snooze / series rings included; null = off, finished, or its
     * group is off). tod = the set time of day for a ringing row (tie-break, as before); for a row WITHOUT a ring,
     * DisplayRules.offRank = minutes from today's midnight to the ring it would have if switched on (R4-N4), so those
     * rows read in day order too (10:45 today before 07:00 tomorrow) — ListOrder itself is unchanged.
     */
    private fun item(v: AlarmView, gById: Map<Long, AlarmGroup>, nowMs: Long, zone: ZoneId): ListOrder.Item {
        val a = v.alarm
        val at = v.next?.at
        val tod = if (at != null) a.hour * 60 + a.minute
        else DisplayRules.offRank(a.hour, a.minute, a.days, a.date, a.pausedUntil, nowMs, zone)
        return ListOrder.Item(a.id, at, groupIdOf(v, gById), tod)
    }

    /**
     * The group tag a card shows in sort mode 0 (R4-S4), or null: the group's trimmed name, unless it is empty or only
     * repeats what the card already says — its label, or the days word shown on the same line (R4-N1, the widget's
     * rule: case-insensitive, a trailing "s" ignored, so group "Weekend" on a one-off line "Weekends" shows no tag).
     * [daysWord] = "" when the card shows no days word (repeating cards show the weekday strip instead).
     */
    fun tagFor(groupName: String?, label: String, daysWord: String): String? {
        val n = groupName?.trim().orEmpty()
        if (n.isEmpty() || n.equals(label.trim(), ignoreCase = true)) return null
        fun norm(s: String) = s.trim().lowercase(Locale.ROOT).removeSuffix("s")
        return if (daysWord.isNotBlank() && norm(n) == norm(daysWord)) null else n
    }

    /** A key that changes whenever the list STRUCTURE changes (rows added/removed/reordered, collapse, mode, layout). */
    fun structureKey(sections: List<Section>, mode: ListMode): String = buildString {
        append(mode.name)
        for (s in sections) {
            append('|'); append(s.group?.id ?: 0L)
            append(if (!s.headerOnly && s.group?.collapsed == true) 'c' else 'o')
            if (s.headerOnly) append('h')
            if (s.tagged) append('t')
            for (v in s.items) { append(','); append(v.alarm.id) }
        }
    }
}
