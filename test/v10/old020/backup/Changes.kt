// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/Changes.kt (sha256 6644eae75250c4d4), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.daysoff.DayRange
import com.lulabs.wakelu.v10.old020.engine.Alarm
import java.net.URLDecoder
import java.net.URLEncoder

/*
 * Wakelu 0.2 (lane D, R5a fixes by lane D2): the append-only change log (newest last) and its helpers. PURE KOTLIN.
 * The log lives in its OWN file (changes.json, ChangeLogJson), never in the alarm store, so the ring path never parses it.
 * Trimming (changed after R5a, M6): three classes are capped separately, so a flood of refused requests can never
 * evict an APPLIED entry (the user's Undo) or a pending approval: (A) APPLIED entries + the owner's decisions (resolves != 0):
 * newest ChangeLog.MAX = 200; (B) pending / old NEEDS_APPROVAL: newest REFUSED_MAX = 50; (C) other REJECTED: newest
 * REFUSED_MAX = 50. [ChangeLog.seen] remembers (by, requestId) of APPLIED / NEEDS_APPROVAL / decided requests beyond
 * that (<= SEEN_PER_SOURCE per source, SEEN_MAX in all) so a request id never replays.
 */
object Changes {
    const val SEEN_PER_SOURCE = 500

    /** Assigns seq (= max(nextSeq, last seq + 1)), trims per class, records the request id in [ChangeLog.seen]. */
    fun append(log: ChangeLog, c: Change): ChangeLog {
        val seq = maxOf(log.nextSeq, (log.entries.maxOfOrNull { it.seq } ?: 0L) + 1, 1L)
        val e = c.copy(seq = seq)
        return ChangeLog(trim(log.entries + e), seq + 1, remember(log.seen, e))
    }

    private fun klass(c: Change): Int = when {
        c.status == ApplyStatus.APPLIED || c.resolves != 0L -> 0
        c.status == ApplyStatus.NEEDS_APPROVAL -> 1
        else -> 2
    }

    /** Per-class caps (see the file comment); order (by seq) kept. */
    fun trim(entries: List<Change>): List<Change> {
        val caps = intArrayOf(ChangeLog.MAX, ChangeLog.REFUSED_MAX, ChangeLog.REFUSED_MAX)
        val left = caps.copyOf()
        val keep = BooleanArray(entries.size)
        for (k in entries.indices.reversed()) {
            val x = klass(entries[k])
            if (left[x] > 0) { left[x]--; keep[k] = true }
        }
        if (keep.all { it }) return entries
        return entries.filterIndexed { k, _ -> keep[k] }
    }

    /** Dedupe memory update: requests with an id, except plain REJECTED ones (those stay deduped while in the log). */
    fun remember(seen: List<SeenRequest>, c: Change): List<SeenRequest> {
        if (c.requestId.isEmpty() || c.undoes != 0L) return seen
        if (c.status == ApplyStatus.REJECTED && c.resolves == 0L) return seen
        val out = ArrayList<SeenRequest>(seen.size + 1)
        for (s in seen) if (!(s.by == c.by && s.requestId == c.requestId)) out += s
        out += SeenRequest(c.by, c.requestId, c.status, c.alarmUuid, c.at)
        // per-source cap, then the total cap (evict the oldest entry of the source with the most entries).
        val mine = out.count { it.by == c.by }
        if (mine > SEEN_PER_SOURCE) out.removeAt(out.indexOfFirst { it.by == c.by })
        while (out.size > ChangeLog.SEEN_MAX) {
            val big = out.groupingBy { it.by }.eachCount().maxByOrNull { it.value }!!.key
            out.removeAt(out.indexOfFirst { it.by == big })
        }
        return out
    }

    fun find(log: ChangeLog, seq: Long): Change? = log.entries.firstOrNull { it.seq == seq }

    /** The owner's decision on NEEDS_APPROVAL entry [seq] (the APPLIED / REJECTED entry with resolves == seq), or null. */
    fun decisionOf(log: ChangeLog, seq: Long): Change? = log.entries.lastOrNull { it.resolves == seq }

    /** NEEDS_APPROVAL entries still waiting for the owner's tap (no decision entry yet), oldest first. */
    fun pending(log: ChangeLog): List<Change> {
        val decided = log.entries.filter { it.resolves != 0L }.map { it.resolves }.toHashSet()
        return log.entries.filter { it.status == ApplyStatus.NEEDS_APPROVAL && it.resolves == 0L && it.seq !in decided }
    }

    fun isPending(log: ChangeLog, seq: Long): Boolean = pending(log).any { it.seq == seq }

    /** Kept for compatibility only. Since R5a Undo never uses a request id (dedupe key = Change.undoes). */
    @Deprecated("Undo has no request id since R5a; an outside id starting with undo: is refused")
    fun undoRequestId(seq: Long): String = "undo:$seq"

    /** Descriptive inverse without the store. External.undo does NOT use it (it rebuilds from `before`, R5a M3). */
    fun undoOf(c: Change): ExternalChange? = undoOf(c, null)

    /**
     * A description of the change that undoes APPLIED entry [c] (null = not undoable), for display / Link docs only:
     * ADD -> Delete; DELETE -> Add of `before`; EDIT -> Edit back to `before`; ENABLE <-> DISABLE; SKIP_NEXT ->
     * CancelSkip (a one-off the skip switched off -> SetEnabled(true), R5a M2); PAUSE / RESUME ->
     * PauseUntil(before.pausedUntil, or null when that date is not in the future — R5a M4, needs [today]);
     * DAYS_OFF add <-> remove. Not undoable: CANCEL_SKIP, RESTORE, UNDO and every non-APPLIED entry.
     * Request ids are "" (changed after R5a). The real Undo is [External.undo].
     */
    fun undoOf(c: Change, d: StoreData?, today: java.time.LocalDate? = null): ExternalChange? {
        if (c.status != ApplyStatus.APPLIED) return null
        val before = c.before
        val uuid = c.alarmUuid
        val gu: String? = if (d == null || before == null) null else (d.group(before.groupId)?.uuid ?: "")
        return when (c.action) {
            ChangeAction.ADD -> if (uuid.isEmpty()) null else ExternalChange.Delete(uuid)
            ChangeAction.DELETE -> before?.let { ExternalChange.Add(specOf(it, gu ?: "")) }
            ChangeAction.EDIT -> before?.let { ExternalChange.Edit(uuid, patchTo(it, gu)) }
            ChangeAction.ENABLE -> ExternalChange.SetEnabled(uuid, false)
            ChangeAction.DISABLE -> ExternalChange.SetEnabled(uuid, true)
            ChangeAction.SKIP_NEXT ->
                if (before != null && before.enabled && c.after?.enabled == false) ExternalChange.SetEnabled(uuid, true)
                else ExternalChange.CancelSkip(uuid)
            ChangeAction.PAUSE, ChangeAction.RESUME -> {
                val p = before?.pausedUntil
                ExternalChange.PauseUntil(uuid, if (p != null && today != null && !p.isAfter(today)) null else p)
            }
            ChangeAction.DAYS_OFF -> {
                val (kind, range) = daysOffOf(c) ?: return null
                if (kind == "add") ExternalChange.DaysOffRemove(range) else ExternalChange.DaysOffAdd(range)
            }
            ChangeAction.CANCEL_SKIP, ChangeAction.RESTORE, ChangeAction.UNDO -> null
        }
    }

    fun specOf(a: Alarm, groupUuid: String): AlarmSpec = AlarmSpec(
        hour = a.hour, minute = a.minute, days = a.days, date = a.date, label = a.label, series = a.series,
        skipDaysOff = a.skipDaysOff, enabled = a.enabled, sound = a.sound, volume = a.volume, vibrate = a.vibrate,
        snoozeMin = a.snoozeMin, snoozeMax = a.snoozeMax, gradualSec = a.gradualSec, wakeCheckMin = a.wakeCheckMin,
        sunriseMin = a.sunriseMin, groupUuid = groupUuid, uuid = a.uuid,
    )

    /** A patch that sets every definition field to [a]'s value ([groupUuid] null = leave the group). */
    fun patchTo(a: Alarm, groupUuid: String?): AlarmPatch = AlarmPatch(
        hour = a.hour, minute = a.minute, days = a.days, date = Opt(a.date), label = a.label, series = Opt(a.series),
        skipDaysOff = a.skipDaysOff, sound = a.sound, volume = a.volume, vibrate = a.vibrate, snoozeMin = a.snoozeMin,
        snoozeMax = a.snoozeMax, gradualSec = a.gradualSec, wakeCheckMin = a.wakeCheckMin, sunriseMin = a.sunriseMin,
        groupUuid = groupUuid,
    )

    /** Change.note of an APPLIED days-off change: "daysoff:add:<start>:<end>:<url-encoded note>" (or remove). */
    fun daysOffNote(kind: String, r: DayRange): String =
        "daysoff:$kind:${r.start}:${r.end}:" + URLEncoder.encode(r.note, "UTF-8")

    /** "add" / "remove" + the range of a DAYS_OFF entry: the typed [Change.range] (R5a M7) when present, else the note. */
    fun daysOffOf(c: Change): Pair<String, DayRange>? {
        val fromNote = parseDaysOffNote(c.note)
        val r = c.range ?: return fromNote
        val kind = fromNote?.first ?: kindOf(c.note) ?: return null
        return kind to r
    }

    private fun kindOf(note: String): String? {
        val tok = note.split(' ').firstOrNull { it.startsWith("daysoff:") } ?: return null
        val p = tok.split(':')
        return p.getOrNull(1)?.takeIf { it == "add" || it == "remove" }
    }

    fun parseDaysOffNote(note: String): Pair<String, DayRange>? {
        // The encoded note has no spaces (URL-encoded), so other note tokens ("guard:approved") may follow it.
        val tok = note.split(' ').firstOrNull { it.startsWith("daysoff:") } ?: return null
        val p = tok.split(':', limit = 5)
        if (p.size != 5 || p[0] != "daysoff" || (p[1] != "add" && p[1] != "remove")) return null
        val s = Codec.parseDate(p[2]) ?: return null
        val e = Codec.parseDate(p[3]) ?: return null
        val text = try { URLDecoder.decode(p[4], "UTF-8") } catch (x: Exception) { return null }
        return p[1] to DayRange(s, e, text)
    }
}
