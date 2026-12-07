package com.lulabs.wakelu.widget

import android.content.Context
import com.lulabs.wakelu.alarm.AlarmHealth
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.ListOrder
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.kit.DisplayRules
import java.time.LocalDate
import java.time.ZoneId

/*
 * Lane D / W2 / W3. One snapshot of everything the widgets show, read once per redraw. Every repo call is wrapped: a
 * failure (e.g. storage not ready) gives an empty snapshot with [ok] = false, drawn as a neutral "open the app" state,
 * never a misleading "No alarms on".
 * Order (W3, the promise "sorted by which rings next"): ONE flat list in engine/ListOrder.flat order, whatever sort
 * the app's Alarm tab uses: rows with a ring first, earliest first (so the first ON row is the alarm the header names
 * when the header is NEXT), then rows without a ring by time of day. Groups never split the list: a row shows its
 * group as a tag, and the tall size lists the groups (with their switches) after the rows ([groups]).
 * R2-M2: an alarm switched off FROM A WIDGET today ([recentlyOff], WidgetPrefs "ro"), or a member of a group switched
 * off from a widget today ("rg" + the member's old ring in "gr"), sorts by the ring it had (ListOrder.Item.at) and is
 * shown even when the widget hides off alarms, so a widget switch never moves or removes its own row; the slot is
 * released at the first redraw after local midnight (or when the app clears it on open).
 */
internal class WidgetData private constructor(
    val now: Long,
    val today: LocalDate,
    val views: List<AlarmView>,
    val attention: Boolean,
    val ok: Boolean,
    val recentlyOff: Map<Long, WidgetPrefs.Off>,
    val recentlyOffGroups: Set<Long>,
    private val groupHeldRings: Map<Long, Long> = emptyMap(),
) {
    /** "Active" = switched on and not in a group that is off. */
    val active: List<AlarmView> = views.filter { isOn(it) }

    fun isOn(v: AlarmView): Boolean = v.alarm.enabled && v.group?.enabled != false

    /** The alarm is switched on but its group is off (QA N28): its row never shows a switch ON; it shows a dimmed,
     *  unchecked, non-tappable switch picture (Ink.switchSlot locked) and a "Group off" state. The app's card dims the
     *  row and disables its switch (AlarmCardBind); the widget differs on purpose: a checked picture read as "on". */
    fun groupOff(v: AlarmView): Boolean = v.alarm.enabled && v.group?.enabled == false

    /** Off, but switched off from a widget today: keeps its place (dimmed). */
    fun isHeld(v: AlarmView): Boolean = !isOn(v) &&
        (recentlyOff.containsKey(v.alarm.id) || (v.alarm.enabled && v.group != null && v.group.id in recentlyOffGroups))

    /** The instant a row sorts by (ListOrder.Item.at): its next ring when on; for a held row the ring it had while that
     *  ring is still ahead (R3 N1: once it has passed, the row joins the no-ring tail, so it never sits above the
     *  header's alarm); else null. */
    private fun sortAt(v: AlarmView): Long? = when {
        isOn(v) -> v.next?.at
        isHeld(v) -> recentlyOff[v.alarm.id]?.ringAt?.takeIf { it > now } ?: groupHeldRings[v.alarm.id]?.takeIf { it > now }
        else -> null
    }

    /** The ListOrder row of a view. W5 (QA V7-N1): tod exactly as the app's list (ui/main/ListModel.item): the set time
     *  of day for a row with a sort instant, else DisplayRules.offRank (minutes from today's midnight to the ring it
     *  would have if switched on, R4-N4), so off rows read in the same day order in the widget and the app. */
    private fun item(v: AlarmView): ListOrder.Item {
        val a = v.alarm
        val at = sortAt(v)
        val tod = if (at != null) a.hour * 60 + a.minute
        else DisplayRules.offRank(a.hour, a.minute, a.days, a.date, a.pausedUntil, now, ZoneId.systemDefault())
        return ListOrder.Item(a.id, at, v.group?.id, tod)
    }

    /** [list] in ListOrder.flat order (the one ordering rule, engine/ListOrder.kt). */
    fun ordered(list: List<AlarmView>): List<AlarmView> {
        val byId = list.associateBy { it.alarm.id }
        return ListOrder.flat(list.map { item(it) }).mapNotNull { byId[it.id] }
    }

    /** What a widget lists, in ring order: on + held alarms, plus, with [showAll], the other off alarms. */
    fun shown(showAll: Boolean): List<AlarmView> = ordered(views.filter { showAll || isOn(it) || isHeld(it) })

    /** The alarm that rings next (snoozes and series rings included), or null. */
    val next: AlarmView? = views.filter { it.next != null }.minByOrNull { it.next!!.at }

    enum class HeadKind { NONE, NEXT, SKIPPED }

    /** What the header / next block says: the next ring, or a skipped ring that would have come before it. */
    class Head(val kind: HeadKind, val view: AlarmView?, val at: Long, val canSkip: Boolean)

    val head: Head = run {
        // 0.2: an HOURLY one-ring skip (skipRing) counts as a skip too; ruling (5): a pending skip offers Undo
        // (cancel skip), never a second Skip.
        val sk = views.filter { (it.skipRing ?: it.skipped) != null && isOn(it) }.minByOrNull { (it.skipRing ?: it.skipped)!! }   // R3 N2: not group-off members
        val n = next
        when {
            sk != null && (n == null || (sk.skipRing ?: sk.skipped)!! < n.next!!.at) -> Head(HeadKind.SKIPPED, sk, (sk.skipRing ?: sk.skipped)!!, false)
            n != null -> Head(HeadKind.NEXT, n, n.next!!.at,
                n.alarm.repeating && n.next.kind == RingKind.MAIN && !n.skipPending)
            else -> Head(HeadKind.NONE, null, 0L, false)
        }
    }

    /** Next-alarm widget (0.2.0 fix lane F7, R6 M2 / U2; replaces 0.1's heldNext, cut at the skipped ring): what it
     *  shows — the ring that will really go off (never a skipped one as its big time), or an alarm switched off from a
     *  widget today whose ring would still have come before it (so the widget keeps showing it, switch off, instead
     *  of jumping to another alarm; R2-M2 for its switch — now also past a skip), or nothing; a skipped ring before
     *  the real one is only a note. Pure rule: WidgetCues.nextPlan (App2Test group f7-widget). */
    val nextPlan: WidgetCues.NextPlan = run {
        val held = views.filter { isHeld(it) && recentlyOff.containsKey(it.alarm.id) }
            .mapNotNull { v -> recentlyOff[v.alarm.id]?.ringAt?.let { v to it } }
        val sk = head.takeIf { it.kind == HeadKind.SKIPPED }
        WidgetCues.nextPlan(now, next, sk?.view, sk?.at, held)
    }

    /** One group for the tall widget's Groups block (W3): the group, how many alarms it has, how many are switched on. */
    class GroupInfo(val group: AlarmGroup, val count: Int, val onCount: Int)

    /** Every group that has at least one alarm, in the app's group order (order, then id); the block lists them after
     *  the alarm rows, so groups stay visible (with their switch) without breaking the ring order. */
    val groups: List<GroupInfo> = views.mapNotNull { it.group }.distinctBy { it.id }
        .sortedWith(compareBy({ it.order }, { it.id }))
        .map { g -> val m = views.filter { it.group?.id == g.id }; GroupInfo(g, m.size, m.count { it.alarm.enabled }) }

    companion object {
        /** R5c N-12: one widget tap redraws twice from the same store (RepoOps.after → updateAll, then the receiver's
         *  final redraw), each a full AlarmRepo.views (days-off scan per alarm). The rows are reused when the store
         *  snapshot is the same object (every write makes a new one), the zone is the same and it is the same second;
         *  anything else recomputes. Display only — ringing never reads this. */
        private class Memo(val store: Any, val zone: ZoneId, val sec: Long, val views: List<AlarmView>)
        @Volatile private var memo: Memo? = null

        private fun viewsOnce(ctx: Context, now: Long): List<AlarmView> {
            val st = com.lulabs.wakelu.data.Store.read(ctx)
            val zone = ZoneId.systemDefault()
            val sec = Math.floorDiv(now, 1000L)
            memo?.let { m -> if (m.store === st && m.zone == zone && m.sec == sec) return m.views }
            val v = AlarmRepo.views(ctx, now)
            if (com.lulabs.wakelu.data.Store.read(ctx) === st) memo = Memo(st, zone, sec, v)
            return v
        }
        fun midnight(now: Long): Long {
            val z = ZoneId.systemDefault()
            return java.time.Instant.ofEpochMilli(now).atZone(z).toLocalDate().atStartOfDay(z).toInstant().toEpochMilli()
        }

        fun load(ctx: Context, now: Long = System.currentTimeMillis()): WidgetData {
            val today = LocalDate.now()
            var ok = true
            val views = try { viewsOnce(ctx, now) } catch (t: Throwable) { ok = false; emptyList() }
            val attention = try { AlarmHealth.needsAttention(ctx) } catch (t: Throwable) { false }
            val since = midnight(now)
            return WidgetData(now, today, views, attention, ok,
                WidgetPrefs.recentlyOff(ctx, since), WidgetPrefs.recentlyOffGroups(ctx, since),
                WidgetPrefs.groupHeldRings(ctx, since))
        }
    }
}
