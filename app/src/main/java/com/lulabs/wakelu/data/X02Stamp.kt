package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.engine.Alarm

/*
 * 0.2 (lane A): provenance for the phone's own changes. RepoOps.mutate runs [stamp] on (before, after) of every
 * mutation, inside the store lock: new alarms / groups get a uuid (and createdBy), every alarm whose user-visible
 * fields changed gets updatedBy / updatedAt, and (when [log] is on) one Change per changed alarm is returned for the
 * change log (ADD, DELETE, ENABLE, DISABLE, SKIP_NEXT, CANCEL_SKIP, PAUSE, RESUME, EDIT). Bookkeeping fields
 * (armedAt, order, uuid/created/updated stamps) never count as a change. Test alarms are never logged or stamped.
 * Outside changes (X02Repo.applyExternal) run with log = false and append External's own Change instead.
 * Never throws: on any error the data passes through unchanged and nothing is logged.
 */
internal object X02Stamp {
    private const val TAG = "Wakelu"

    private fun core(a: Alarm): Alarm = a.copy(armedAt = 0, order = 0, uuid = "", createdBy = "", updatedBy = "", updatedAt = 0)

    fun stamp(before: StoreData, after: StoreData, now: Long, by: String, log: Boolean): Pair<StoreData, List<Change>> = try {
        inner(before, after, now, by, log)
    } catch (t: Throwable) {
        Log.e(TAG, "stamp failed: ${t.javaClass.simpleName}")
        after to emptyList()
    }

    private fun inner(before: StoreData, after: StoreData, now: Long, by: String, log: Boolean): Pair<StoreData, List<Change>> {
        val out = ArrayList<Change>()
        val usedA = after.alarms.mapNotNullTo(HashSet()) { it.uuid.takeIf { u -> u.isNotEmpty() } }
        val alarms = after.alarms.map { a ->
            if (a.isTest) return@map a
            val old = before.alarm(a.id)
            var x = a
            if (x.uuid.isEmpty() || (old == null && before.alarms.any { it.uuid == x.uuid && it.id != x.id })) {
                var u = X02Data.newUuid(); while (u in usedA) u = X02Data.newUuid()
                usedA.add(u); x = x.copy(uuid = u)
            }
            if (old == null) {
                x = x.copy(createdBy = x.createdBy.ifEmpty { by }, updatedBy = by, updatedAt = now)
                if (log) out.add(entry(now, by, ChangeAction.ADD, x.uuid, null, x))
            } else if (core(old) != core(x)) {
                // R5c SHOULD-1: the library's stamp rule, decided on the stored alarm — updatedBy == "user" stays
                // "user" against every outside source (an outside change re-saved here can't launder the user's ownership).
                x = X02Data.restamp(old, x, by, now)
                if (log) out.add(entry(now, by, actionOf(old, x, now), x.uuid, old, x))
            }
            x
        }
        if (log) for (old in before.alarms) if (!old.isTest && after.alarm(old.id) == null)
            out.add(entry(now, by, ChangeAction.DELETE, old.uuid, old, null))
        val usedG = after.groups.mapNotNullTo(HashSet()) { it.uuid.takeIf { u -> u.isNotEmpty() } }
        val groups = after.groups.map { g ->
            if (g.uuid.isNotEmpty()) g else {
                var u = X02Data.newUuid(); while (u in usedG) u = X02Data.newUuid()
                usedG.add(u); g.copy(uuid = u)
            }
        }
        val d = if (alarms == after.alarms && groups == after.groups) after else after.copy(alarms = alarms, groups = groups)
        return d to out
    }

    private fun actionOf(old: Alarm, x: Alarm, now: Long): ChangeAction {
        val o = core(old); val n = core(x)
        // When it rings / what it says unchanged: the switch, the skip or the pause is the change (side effects of
        // those transitions, e.g. a stale one-off date cleared on switch-on, don't turn it into an EDIT).
        val sameWhen = o.hour == n.hour && o.minute == n.minute && o.days == n.days && o.label == n.label &&
            o.series == n.series && o.groupId == n.groupId
        val edited = o.copy(enabled = n.enabled, skipOccurrence = n.skipOccurrence, skipRingAt = n.skipRingAt,
            pausedUntil = n.pausedUntil, date = n.date) != n
        return when {
            !sameWhen || edited -> ChangeAction.EDIT
            o.enabled != n.enabled -> if (n.enabled) ChangeAction.ENABLE else ChangeAction.DISABLE
            o.pausedUntil != n.pausedUntil -> if (n.pausedUntil != null) ChangeAction.PAUSE else ChangeAction.RESUME
            o.skipOccurrence != n.skipOccurrence || o.skipRingAt != n.skipRingAt ->
                if (n.skipOccurrence > now || n.skipRingAt > now) ChangeAction.SKIP_NEXT else ChangeAction.CANCEL_SKIP
            else -> ChangeAction.EDIT
        }
    }

    private fun entry(now: Long, by: String, action: ChangeAction, uuid: String, before: Alarm?, after: Alarm?) =
        Change(seq = 0, at = now, by = by, action = action, alarmUuid = uuid, before = before, after = after,
            status = ApplyStatus.APPLIED)

    /** Append outside the store lock's critical work; never on the ring path. */
    fun append(ctx: Context, changes: List<Change>) {
        for (c in changes) try { ChangeStore.append(ctx, c) } catch (t: Throwable) { Log.e(TAG, "change log append failed: $t") }
    }
}
