package com.lulabs.wakelu.ui.main

import android.app.DatePickerDialog
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.ui.kit.Dialogs
import com.lulabs.wakelu.ui.kit.PickerTheme
import com.lulabs.wakelu.ui.render
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.ZoneId

/* Selection-mode actions, group dialogs and custom-order moves for the main list. */

internal fun MainOps.selectedIds(): List<Long> = act.views.map { it.alarm.id }.filter { it in act.selected }

internal fun MainOps.setEnabledSelected(on: Boolean) {
    val ids = selectedIds(); if (ids.isEmpty()) return
    AlarmRepo.setEnabled(act, ids, on)
    exitMode()
}

internal fun MainOps.skipSelected() {
    val ids = selectedIds(); if (ids.isEmpty()) return
    var blocked: Long? = null
    val now = System.currentTimeMillis()
    // 0.2.0 fix lane F3 (R5-delta N1): per applied skip, whether it switched the alarm off (read before / after).
    val off = ArrayList<Boolean>()
    for (id in ids) {
        val before = AlarmRepo.alarm(act, id)
        if (AlarmRepo.skipNext(act, id)) off.add(SkipToastRule.switchedOff(before, AlarmRepo.alarm(act, id)))
        else if (blocked == null) blocked = act.views.firstOrNull { it.alarm.id == id }?.alarm?.let { AlarmRepo.skipBlockedAt(it, now) }
    }
    // SPEC §8 second amendment: skipNext refuses an active skip → say so instead of "nothing to skip".
    val b = blocked
    if (off.isEmpty() && b != null) Toast.makeText(act, act.getString(R.string.x02a_already_skipping, com.lulabs.wakelu.ui.x02.X02Fmt.obj(act,
        com.lulabs.wakelu.util.Fmt.whenShort(act, b, com.lulabs.wakelu.alarm.AlarmScheduler.zone(), mid = true))), Toast.LENGTH_SHORT).show()
    else Toast.makeText(act, when (SkipToastRule.kind(off)) {
        SkipToastRule.Kind.LAST_RING_OFF -> R.string.main_skipped_off_toast
        SkipToastRule.Kind.SKIPPED -> R.string.main_skipped_toast
        SkipToastRule.Kind.NONE -> R.string.main_skip_none
    }, Toast.LENGTH_SHORT).show()
    exitMode()
}

/** 0.2 ruling (5): undo the pending skips of the selection (skipOccurrence and an HOURLY one-ring skipRingAt). */
internal fun MainOps.cancelSkipSelected() {
    val ids = act.views.filter { it.alarm.id in act.selected && it.skipPending }.map { it.alarm.id }
    for (id in ids) AlarmRepo.cancelSkip(act, id)
    exitMode()
}

internal fun MainOps.pauseSelected() {
    val ids = selectedIds(); if (ids.isEmpty()) return
    val tomorrow = LocalDate.now().plusDays(1)
    val start = tomorrow.plusDays(6)
    val d = DatePickerDialog(PickerTheme.wrap(act), { _, y, m, day ->
        val until = LocalDate.of(y, m + 1, day)
        AlarmRepo.pauseUntil(act, ids, until)
        Toast.makeText(act, act.getString(R.string.main_paused_toast, Fmt.dateShort(act, until)), Toast.LENGTH_SHORT).show()
        exitMode()
    }, start.year, start.monthValue - 1, start.dayOfMonth)
    d.datePicker.minDate = tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    d.setTitle(act.getString(R.string.main_act_pause))
    d.show()
}

internal fun MainOps.moveSelected() {
    val ids = selectedIds(); if (ids.isEmpty()) return
    val groups = AlarmRepo.snapshot(act).groups.sortedWith(compareBy<AlarmGroup>({ it.order }, { it.id }))
    val items = ArrayList<CharSequence>()
    items.add(act.getString(R.string.main_move_none))
    groups.forEach { items.add(it.name) }
    items.add(act.getString(R.string.main_move_new))
    Dialogs.list(act, act.getString(R.string.main_move_title), items) { i ->
        when {
            i == 0 -> moveTo(ids, 0L)
            i <= groups.size -> moveTo(ids, groups[i - 1].id)
            else -> newGroup { gid -> moveTo(ids, gid) }
        }
    }
}

private fun MainOps.moveTo(ids: List<Long>, groupId: Long) {
    for (id in ids) {
        val a = AlarmRepo.alarm(act, id) ?: continue
        if (a.groupId != groupId) AlarmRepo.save(act, a.copy(groupId = groupId))
    }
    exitMode()
}

internal fun MainOps.deleteSelected() {
    val ids = selectedIds(); if (ids.isEmpty()) return
    val title = act.resources.getQuantityString(R.plurals.main_delete_title, ids.size, ids.size)
    Dialogs.confirm(act, title, null, act.getString(R.string.ui_delete), destructive = true) {
        AlarmRepo.delete(act, ids)
        exitMode()
    }
}

/** "New group" name dialog; [then] gets the new group's id (null = just create it). */
fun MainOps.newGroup(then: ((Long) -> Unit)?) {
    Dialogs.input(act, act.getString(R.string.main_group_new_title), "", act.getString(R.string.main_group_hint), 30,
        act.getString(R.string.main_group_create)) { name ->
        val maxOrder = AlarmRepo.snapshot(act).groups.maxOfOrNull { it.order } ?: -1
        val g = AlarmRepo.saveGroup(act, AlarmGroup(id = 0, name = name, order = maxOrder + 1))
        if (then != null) then(g.id) else act.render()
    }
}

/** Long-press on a group header: Rename / Delete group (keep alarms or delete them too). */
fun MainOps.groupMenu(groupId: Long) {
    val g = AlarmRepo.group(act, groupId) ?: return
    Dialogs.list(act, g.name, listOf(act.getString(R.string.main_group_rename), act.getString(R.string.main_group_delete))) { i ->
        if (i == 0) {
            Dialogs.input(act, act.getString(R.string.main_group_rename_title), g.name, act.getString(R.string.main_group_hint), 30,
                act.getString(R.string.ui_save)) { name -> AlarmRepo.saveGroup(act, g.copy(name = name)) }
        } else {
            val hasAlarms = act.views.any { it.alarm.groupId == groupId }
            if (!hasAlarms) { AlarmRepo.deleteGroup(act, groupId, false); return@list }
            Dialogs.list(act, act.getString(R.string.main_delete_group_title, g.name),
                listOf(act.getString(R.string.main_delete_group_keep), act.getString(R.string.main_delete_group_all))) { j ->
                AlarmRepo.deleteGroup(act, groupId, withAlarms = j == 1)
            }
        }
    }
}

/** Reorder mode: move an alarm up/down inside its section; persists the full custom order. */
fun MainOps.moveAlarm(id: Long, dir: Int) {
    val flat = ArrayList<Long>()
    for (s in act.sections) {
        if (s.headerOnly) continue   // sort "next ring" Groups block: its members are already listed in the card section
        val ids = s.items.map { it.alarm.id }.toMutableList()
        val i = ids.indexOf(id)
        if (i >= 0) {
            val j = i + dir
            if (j in ids.indices) { ids[i] = ids[j]; ids[j] = id }
        }
        flat.addAll(ids)
    }
    AlarmRepo.reorder(act, flat)
}

/** Reorder mode: move a whole group up/down (groups get order 0..n-1). */
fun MainOps.moveGroup(groupId: Long, dir: Int) {
    val gs = act.sections.mapNotNull { it.group }.toMutableList()
    val i = gs.indexOfFirst { it.id == groupId }
    val j = i + dir
    if (i < 0 || j !in gs.indices) return
    val t = gs[i]; gs[i] = gs[j]; gs[j] = t
    gs.forEachIndexed { idx, g -> if (g.order != idx) AlarmRepo.saveGroup(act, g.copy(order = idx)) }
}
