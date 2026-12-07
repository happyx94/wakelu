// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/ExternalCheck.kt (sha256 37e814681ac3a793), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData
import com.lulabs.wakelu.v10.old020.engine.Alarm
import com.lulabs.wakelu.v10.old020.engine.Engine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu 0.2 (lane D): validation + guard-rail predicates behind External.apply. PURE KOTLIN. Reasons are the exact
 * strings listed in agent-ready.md §5 (stable API for 0.3 Link: never rename one).
 */
internal object Check {
    fun today(now: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    fun taken(d: StoreData, u: String): Boolean =
        d.alarms.any { it.uuid.equals(u, ignoreCase = true) } || d.groups.any { it.uuid.equals(u, ignoreCase = true) }

    /** The guard rail applies (R5a S4, changed after R5a): an outside source acting on an alarm it didn't create, or
     *  on one the user has edited since (updatedBy == "user"). Changed after R5c (SHOULD-2): an UNVERIFIED source
     *  ([unverified]: "app:unknown" = any app whose identity Android didn't confirm, "deeplink" = any app or link)
     *  never owns an alarm — every guarded change it asks for needs the user's tap, whoever created the alarm. A verified
     *  "app:<pkg>" / "agent:<name>" keeps the own-alarm rule. */
    fun guarded(a: Alarm, by: String): Boolean =
        by != "user" && (unverified(by) || a.createdBy != by || a.updatedBy == "user")

    /** R5c SHOULD-2: identities that many unrelated callers share, so "created by the same source" proves nothing. */
    fun unverified(by: String): Boolean = by == "app:unknown" || by == "deeplink"

    /** updatedBy / updatedAt after a change by [by]. updatedBy == "user" is sticky against EVERY outside source (the
     *  ownership mark of R5a S4: a harmless label edit can't launder it away). Changed after R5c (SHOULD-1): sticky
     *  against any by != "user", not only the creator — otherwise source B's harmless change (e.g. switching it on)
     *  would hand the alarm the user took over back to its creator A, unguarded. Only the user's own change ("user") sets it. (the user's
     *  file restore stamps "restore" on what it adds: new ids, createdBy "user", R5a S9 — never an outside owner.) */
    fun stamp(a: Alarm, by: String, now: Long): Alarm =
        a.copy(updatedBy = if (by != "user" && a.updatedBy == "user") "user" else by, updatedAt = now)

    /** R5c SHOULD-1: the phone-side stamp (data/X02Stamp via X02Data) of a change [old] → [x] made by [by]: the same
     *  rule as [stamp], decided on the STORED alarm [old] (x may carry a stamp computed elsewhere, which never counts).
     *  createdBy of [x] is kept. */
    fun restamp(old: Alarm, x: Alarm, by: String, now: Long): Alarm =
        x.copy(updatedBy = stamp(old, by, now).updatedBy, updatedAt = now)

    /** R5a S10 tombstones: [uuid] was deleted by an APPLIED DELETE entry still in the log. */
    fun deletedRecently(log: ChangeLog, uuid: String): Boolean =
        log.entries.any { it.status == ApplyStatus.APPLIED && it.action == ChangeAction.DELETE && it.alarmUuid.equals(uuid, ignoreCase = true) }

    /** A valid, untaken uuid: from [newUuid] (the app passes UUID.randomUUID), else derived deterministically from
     *  [seed] (the library never needs a random source). Bounded (R5a N6). */
    fun freshUuid(d: StoreData, newUuid: (() -> String)?, seed: String): String {
        if (newUuid != null) repeat(16) {
            val u = Rules.normUuid(newUuid())
            if (Rules.uuidOk(u) && !taken(d, u)) return u
        }
        for (n in 0 until 100_000) {
            val u = Codec.derivedUuid("$seed:${d.alarms.size}:$n")
            if (!taken(d, u)) return u
        }
        error("no free uuid")
    }

    /** Validation of a full description (Add). null = valid. */
    fun spec(s: AlarmSpec, d: StoreData, now: Long, zone: ZoneId): String? {
        if (!Rules.hourOk(s.hour)) return "bad:hour"
        if (!Rules.minuteOk(s.minute)) return "bad:minute"
        if (!Rules.daysOk(s.days)) return "bad:days"
        val date = s.date
        if (date != null) {
            if (s.days != 0 || !Rules.yearOk(date)) return "bad:date"
            if (Engine.instantFor(date, s.hour, s.minute, zone) <= now) return "bad:past-date"
        }
        if (Rules.cleanText(s.label, Rules.LABEL_MAX) == null) return "bad:label"
        s.series?.let { ser -> Rules.seriesProblem(ser)?.let { return it } }
        s.sound?.let { if (!Rules.soundOkExternal(it)) return "bad:sound" }
        s.volume?.let { if (!Rules.volumeOk(it)) return "bad:volume" }
        s.snoozeMin?.let { if (!Rules.snoozeMinOk(it)) return "bad:snoozeMin" }
        s.snoozeMax?.let { if (!Rules.snoozeMaxOk(it)) return "bad:snoozeMax" }
        s.gradualSec?.let { if (!Rules.gradualOk(it)) return "bad:gradualSec" }
        if (!Rules.wakeOk(s.wakeCheckMin)) return "bad:wakeCheckMin"
        if (!Rules.sunriseOk(s.sunriseMin)) return "bad:sunriseMin"
        if (s.groupUuid.isNotEmpty()) {
            if (!Rules.uuidOk(s.groupUuid)) return "bad:groupUuid"
            if (d.groupByUuid(s.groupUuid) == null) return "unknown-group"
        }
        if (s.uuid.isNotEmpty()) {
            if (!Rules.uuidOk(s.uuid)) return "bad:uuid"
            if (taken(d, s.uuid)) return "bad:uuid-taken"
        }
        return null
    }

    /** Validation of each value a patch sets (consistency of the merged alarm is checked by [merged]). */
    fun patch(p: AlarmPatch, d: StoreData): String? {
        p.hour?.let { if (!Rules.hourOk(it)) return "bad:hour" }
        p.minute?.let { if (!Rules.minuteOk(it)) return "bad:minute" }
        p.days?.let { if (!Rules.daysOk(it)) return "bad:days" }
        p.date?.value?.let { if (!Rules.yearOk(it)) return "bad:date" }
        p.label?.let { if (Rules.cleanText(it, Rules.LABEL_MAX) == null) return "bad:label" }
        p.series?.value?.let { ser -> Rules.seriesProblem(ser)?.let { return it } }
        p.sound?.let { if (!Rules.soundOkExternal(it)) return "bad:sound" }
        p.volume?.let { if (!Rules.volumeOk(it)) return "bad:volume" }
        p.snoozeMin?.let { if (!Rules.snoozeMinOk(it)) return "bad:snoozeMin" }
        p.snoozeMax?.let { if (!Rules.snoozeMaxOk(it)) return "bad:snoozeMax" }
        p.gradualSec?.let { if (!Rules.gradualOk(it)) return "bad:gradualSec" }
        p.wakeCheckMin?.let { if (!Rules.wakeOk(it)) return "bad:wakeCheckMin" }
        p.sunriseMin?.let { if (!Rules.sunriseOk(it)) return "bad:sunriseMin" }
        p.groupUuid?.let { gu ->
            if (gu.isNotEmpty()) {
                if (!Rules.uuidOk(gu)) return "bad:groupUuid"
                if (d.groupByUuid(gu) == null) return "unknown-group"
            }
        }
        return null
    }

    /** [a] with [p] applied (values already validated). [raw] = the values came from this phone (Undo / rebase of an
     *  Undo): the label is taken as is, never re-checked against the outside rules (R5a M3). */
    fun merged(a: Alarm, p: AlarmPatch, d: StoreData, raw: Boolean = false): Alarm = a.copy(
        hour = p.hour ?: a.hour,
        minute = p.minute ?: a.minute,
        days = p.days ?: a.days,
        date = if (p.date != null) p.date.value else a.date,
        label = p.label?.let { if (raw) it else Rules.cleanText(it, Rules.LABEL_MAX) } ?: a.label,
        series = if (p.series != null) p.series.value else a.series,
        skipDaysOff = p.skipDaysOff ?: a.skipDaysOff,
        sound = p.sound ?: a.sound,
        volume = p.volume ?: a.volume,
        vibrate = p.vibrate ?: a.vibrate,
        snoozeMin = p.snoozeMin ?: a.snoozeMin,
        snoozeMax = p.snoozeMax ?: a.snoozeMax,
        gradualSec = p.gradualSec ?: a.gradualSec,
        wakeCheckMin = p.wakeCheckMin ?: a.wakeCheckMin,
        sunriseMin = p.sunriseMin ?: a.sunriseMin,
        groupId = p.groupUuid?.let { gu -> if (gu.isEmpty()) 0L else d.groupByUuid(gu)?.id ?: a.groupId } ?: a.groupId,
    )

    fun timingChanged(b: Alarm, a: Alarm): Boolean =
        b.hour != a.hour || b.minute != a.minute || b.days != a.days || b.date != a.date || b.series != a.series

    /** Consistency of an edited alarm: a date only on a one-off; a changed one-off time can't be in the past. */
    fun mergedProblem(before: Alarm, after: Alarm, now: Long, zone: ZoneId): String? {
        val date = after.date
        if (date != null && after.days != 0) return "bad:date"
        if (date != null && timingChanged(before, after) && Engine.instantFor(date, after.hour, after.minute, zone) <= now) return "bad:past-date"
        return null
    }

    /**
     * Guard rail for an Edit: true when it can make the alarm NOT ring (or ring less / later / quieter) when it
     * otherwise would — hour/minute/days/date/series/skipDaysOff changed, volume lowered, vibration turned off, a
     * longer gradual ramp, the wake-up check turned off or lengthened; (changed after R5a, S2) a longer snooze, snooze
     * turned off (snoozeMin 0), fewer snoozes (snoozeMax lower, or from unlimited -1 to a number), ANY sound change;
     * (S3) ANY group change (into a group the user may switch off later, or out of one). Label, sunrise, a shorter snooze,
     * more snoozes, louder / vibrate on and a shorter wake check are not guarded.
     */
    fun riskyEdit(b: Alarm, a: Alarm, @Suppress("UNUSED_PARAMETER") d: StoreData): Boolean =
        timingChanged(b, a) || b.skipDaysOff != a.skipDaysOff ||
            a.volume < b.volume || (b.vibrate && !a.vibrate) || a.gradualSec > b.gradualSec ||
            (b.wakeCheckMin > 0 && (a.wakeCheckMin == 0 || a.wakeCheckMin > b.wakeCheckMin)) ||
            (a.snoozeMin != b.snoozeMin && (a.snoozeMin == 0 || a.snoozeMin > b.snoozeMin)) ||
            fewerSnoozes(b.snoozeMax, a.snoozeMax) || a.sound != b.sound || a.groupId != b.groupId

    /** -1 = unlimited. */
    private fun fewerSnoozes(before: Int, after: Int): Boolean = when {
        before == after -> false
        after == -1 -> false
        before == -1 -> true
        else -> after < before
    }
}
