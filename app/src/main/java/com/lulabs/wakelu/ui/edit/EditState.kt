package com.lulabs.wakelu.ui.edit

import android.os.Bundle
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Series
import java.time.LocalDate

/* Saves the edit screen's draft across rotation, dark-mode switch and process death (lane C2).
 * 0.2.0 fix lane F13: EVERY Alarm field, the Series style included. Before, the 0.2 fields were not saved, so after a
 * recreate (rotation, dark mode, font size) the screen rebuilt the draft without them and Save stored an Every-N-hours
 * alarm as a "then every N min" one with its wake-up check, sunrise and Skip days off switched off, a new uuid and "user"
 * as its maker. [put] / [get] are pure (a typed key-value store, [Kv]): App2Test (group f13-edit-state) round-trips a
 * fully non-default alarm built by reflection over Alarm's constructor, so a field added to Alarm and not saved here
 * fails the test. Nothing here changes the stored alarm format or the backup JSON.
 * A bundle without this [VERSION] (another build wrote it) restores nothing: the screen reopens from the stored alarm
 * rather than from a draft that may lack fields. */
object EditState {
    /** Written with every alarm; bump it when a field is added here. */
    const val VERSION = 2

    /** The typed store the draft goes to: the activity's Bundle (via [write] / [read]); a map in App2Test. */
    interface Kv {
        fun has(k: String): Boolean
        fun putLong(k: String, v: Long)
        fun putInt(k: String, v: Int)
        fun putBoolean(k: String, v: Boolean)
        fun putString(k: String, v: String)
        fun getLong(k: String): Long
        fun getInt(k: String): Int
        fun getBoolean(k: String): Boolean
        fun getString(k: String): String?
    }

    fun write(b: Bundle, p: String, a: Alarm) = put(BundleKv(b), p, a)

    fun read(b: Bundle, p: String): Alarm? = get(BundleKv(b), p)

    /** F13: the editor's remembered series (Ring again switched off and on again brings it back). */
    fun writeSeries(b: Bundle, p: String, s: Series) = putSeries(BundleKv(b), p, s)

    fun readSeries(b: Bundle, p: String): Series? = getSeries(BundleKv(b), p)

    // ------------------------------------------------------------------ 0.2.0 fix lane F15 (R6-delta N1)
    /** The edit screen's saved-state keys (EditAlarmActivity.onSaveInstanceState writes them; the alarms go under the
     *  prefixes "o_" (as opened) and "d_" (the draft), the remembered series under [K_LAST_SERIES]). */
    const val K_HAS = "edit_has"
    const val K_PENDING_GROUP = "edit_pending_group"
    const val K_LABEL = "edit_label"
    const val K_SKIP_TOUCHED = "edit_skip_touched"   // F13
    const val K_LAST_SERIES = "edit_last_series_"    // F13 (writeSeries prefix)

    /** F15: what a recreate brings back — both alarms and the screen's extras (the group typed in "New group…", the
     *  label field's text, a new alarm's Skip days off set by hand, the remembered series). */
    class Restored(val original: Alarm, val draft: Alarm, val pendingGroup: String?, val label: String?,
                   val skipTouched: Boolean, val lastSeries: Series?)

    /** F15 (N1): all or nothing. Both alarms are read first; only when BOTH come back are the extras restored with them.
     *  null = restore nothing (no saved state, another build's [VERSION], a missing key): the screen reopens from the
     *  stored alarm (or a fresh new one) with none of a half-read state's extras — no group, label or switch from a draft
     *  that was not restored. Pure ([Kv]; App2Test group f15-n1). */
    fun restore(kv: Kv): Restored? {
        if (!kv.has(K_HAS) || !kv.getBoolean(K_HAS)) return null
        val original = get(kv, "o_") ?: return null
        val draft = get(kv, "d_") ?: return null
        return Restored(original, draft, kv.getString(K_PENDING_GROUP), kv.getString(K_LABEL), kv.getBoolean(K_SKIP_TOUCHED),
            getSeries(kv, K_LAST_SERIES))
    }

    fun restore(b: Bundle): Restored? = restore(BundleKv(b))

    private const val NO_DATE = Long.MIN_VALUE   // a LocalDate's epoch day is never Long.MIN_VALUE

    /** The keys [put] writes under its prefix ([get] restores nothing when one is missing). */
    val KEYS: List<String> = listOf("id", "h", "m", "days", "date", "en", "label", "g", "armed", "skip", "pause", "s",
        "snd", "vol", "vib", "vp", "sm", "sx", "gr", "ord", "cr", "test", "sdo", "sra", "wc", "sr", "uuid", "cb", "ub", "ua", "v")

    fun put(kv: Kv, p: String, a: Alarm) {
        kv.putLong(p + "id", a.id); kv.putInt(p + "h", a.hour); kv.putInt(p + "m", a.minute); kv.putInt(p + "days", a.days)
        kv.putLong(p + "date", a.date?.toEpochDay() ?: NO_DATE)
        kv.putBoolean(p + "en", a.enabled); kv.putString(p + "label", a.label); kv.putLong(p + "g", a.groupId)
        kv.putLong(p + "armed", a.armedAt); kv.putLong(p + "skip", a.skipOccurrence)
        kv.putLong(p + "pause", a.pausedUntil?.toEpochDay() ?: NO_DATE)
        val s = a.series
        kv.putBoolean(p + "s", s != null)
        if (s != null) putSeries(kv, p + "s_", s)
        kv.putString(p + "snd", a.sound); kv.putInt(p + "vol", a.volume); kv.putBoolean(p + "vib", a.vibrate)
        kv.putInt(p + "vp", a.vibrationPattern); kv.putInt(p + "sm", a.snoozeMin); kv.putInt(p + "sx", a.snoozeMax)
        kv.putInt(p + "gr", a.gradualSec); kv.putInt(p + "ord", a.order); kv.putLong(p + "cr", a.createdAt)
        kv.putBoolean(p + "test", a.isTest)
        // 0.2
        kv.putBoolean(p + "sdo", a.skipDaysOff); kv.putLong(p + "sra", a.skipRingAt)
        kv.putInt(p + "wc", a.wakeCheckMin); kv.putInt(p + "sr", a.sunriseMin)
        kv.putString(p + "uuid", a.uuid); kv.putString(p + "cb", a.createdBy); kv.putString(p + "ub", a.updatedBy)
        kv.putLong(p + "ua", a.updatedAt)
        kv.putInt(p + "v", VERSION)
    }

    /** The alarm [put] wrote under [p]; null when there is none, another [VERSION] wrote it or a key is missing. */
    fun get(kv: Kv, p: String): Alarm? {
        if (!kv.has(p + "v") || kv.getInt(p + "v") != VERSION) return null
        if (KEYS.any { !kv.has(p + it) }) return null
        val series = if (kv.getBoolean(p + "s")) getSeries(kv, p + "s_") ?: return null else null
        return Alarm(
            id = kv.getLong(p + "id"), hour = kv.getInt(p + "h"), minute = kv.getInt(p + "m"), days = kv.getInt(p + "days"),
            date = date(kv.getLong(p + "date")), enabled = kv.getBoolean(p + "en"),
            label = kv.getString(p + "label") ?: return null,
            groupId = kv.getLong(p + "g"), armedAt = kv.getLong(p + "armed"), skipOccurrence = kv.getLong(p + "skip"),
            pausedUntil = date(kv.getLong(p + "pause")), series = series,
            sound = kv.getString(p + "snd") ?: return null, volume = kv.getInt(p + "vol"), vibrate = kv.getBoolean(p + "vib"),
            vibrationPattern = kv.getInt(p + "vp"), snoozeMin = kv.getInt(p + "sm"), snoozeMax = kv.getInt(p + "sx"),
            gradualSec = kv.getInt(p + "gr"), order = kv.getInt(p + "ord"), createdAt = kv.getLong(p + "cr"),
            isTest = kv.getBoolean(p + "test"),
            skipDaysOff = kv.getBoolean(p + "sdo"), skipRingAt = kv.getLong(p + "sra"),
            wakeCheckMin = kv.getInt(p + "wc"), sunriseMin = kv.getInt(p + "sr"),
            uuid = kv.getString(p + "uuid") ?: return null, createdBy = kv.getString(p + "cb") ?: return null,
            updatedBy = kv.getString(p + "ub") ?: return null, updatedAt = kv.getLong(p + "ua"),
        )
    }

    fun putSeries(kv: Kv, p: String, s: Series) {
        kv.putInt(p + "i", s.intervalMin); kv.putInt(p + "c", s.count); kv.putInt(p + "st", s.style)
    }

    fun getSeries(kv: Kv, p: String): Series? {
        if (!kv.has(p + "i") || !kv.has(p + "c") || !kv.has(p + "st")) return null
        return Series(kv.getInt(p + "i"), kv.getInt(p + "c"), kv.getInt(p + "st"))
    }

    private fun date(epochDay: Long): LocalDate? = if (epochDay == NO_DATE) null else LocalDate.ofEpochDay(epochDay)
}

/** [EditState.Kv] over the activity's saved-state Bundle. */
private class BundleKv(private val b: Bundle) : EditState.Kv {
    override fun has(k: String): Boolean = b.containsKey(k)
    override fun putLong(k: String, v: Long) = b.putLong(k, v)
    override fun putInt(k: String, v: Int) = b.putInt(k, v)
    override fun putBoolean(k: String, v: Boolean) = b.putBoolean(k, v)
    override fun putString(k: String, v: String) = b.putString(k, v)
    override fun getLong(k: String): Long = b.getLong(k)
    override fun getInt(k: String): Int = b.getInt(k)
    override fun getBoolean(k: String): Boolean = b.getBoolean(k)
    override fun getString(k: String): String? = b.getString(k)
}
