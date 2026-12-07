package com.lulabs.wakelu.ui

import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.ui.main.ListCallbacks
import com.lulabs.wakelu.ui.main.ListMode
import com.lulabs.wakelu.ui.main.groupMenu
import com.lulabs.wakelu.ui.main.moveAlarm
import com.lulabs.wakelu.ui.main.moveGroup
import com.lulabs.wakelu.util.Fmt

/** Card / group-header callbacks for the main list. All data changes go through AlarmRepo (lane B). */
class MainCallbacks(private val act: MainActivity) : ListCallbacks {
    override fun onCardClick(id: Long) { act.startActivity(Nav.edit(act, id)) }

    override fun onCardLongClick(id: Long) { act.ops.enterSelect(id) }

    override fun onToggle(id: Long, on: Boolean) {
        AlarmRepo.setEnabled(act, id, on)
        if (on) {
            // One UI habit: say when it will ring after switching an alarm on.
            val now = System.currentTimeMillis()
            val next = AlarmRepo.views(act, now).firstOrNull { it.alarm.id == id }?.next
            if (next != null) Toast.makeText(act, Fmt.untilLong(act, next.at - now), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSelect(id: Long, checked: Boolean) {
        if (checked) act.selected.add(id) else act.selected.remove(id)
        act.render()
    }

    override fun onUndoSkip(id: Long) { AlarmRepo.cancelSkip(act, id) }

    override fun onResume(id: Long) { AlarmRepo.pauseUntil(act, listOf(id), null) }

    override fun onMoveAlarm(id: Long, dir: Int) { act.ops.moveAlarm(id, dir) }

    override fun onGroupToggle(groupId: Long, on: Boolean) { AlarmRepo.setGroupEnabled(act, groupId, on) }

    override fun onGroupCollapse(groupId: Long, collapsed: Boolean) { AlarmRepo.setGroupCollapsed(act, groupId, collapsed) }

    override fun onGroupLongClick(groupId: Long) { act.ops.groupMenu(groupId) }

    override fun onMoveGroup(groupId: Long, dir: Int) { act.ops.moveGroup(groupId, dir) }

    override fun onGroupSelect(groupId: Long, checked: Boolean) {
        if (act.mode != ListMode.SELECT) return
        val ids = act.views.filter { it.alarm.groupId == groupId }.map { it.alarm.id }
        if (checked) act.selected.addAll(ids) else act.selected.removeAll(ids.toSet())
        act.render()
    }
}
