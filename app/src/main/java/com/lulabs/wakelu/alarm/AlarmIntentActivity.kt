package com.lulabs.wakelu.alarm

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import android.util.Log
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.AlarmPatch
import com.lulabs.wakelu.backup.AlarmSpec
import com.lulabs.wakelu.backup.Opt
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.X02Repo
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.util.Fmt
import java.util.Calendar

/*
 * android.provider.AlarmClock intents (lane B): SET_ALARM, SHOW_ALARMS, DISMISS_ALARM, SNOOZE_ALARM (exported,
 * guarded by com.android.alarm.permission.SET_ALARM). No UI of its own: acts, toasts or opens the right screen.
 * DISMISS_ALARM follows the AlarmClock javadoc: a ringing alarm is dismissed first; otherwise no search mode = the
 * single upcoming alarm (several → the alarm list to choose), NEXT, ALL, TIME, LABEL. Dismissing an upcoming one-off
 * switches it off; a repeating alarm skips that occurrence (0.2: ExternalChange.SkipNext → skipNextWithState, which
 * refuses an already-active skip; SPEC §8 second amendment).
 */
class AlarmIntentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Log.i(TAG, "AlarmClock intent ${intent?.action}")
            when (intent?.action) {
                AlarmClock.ACTION_SET_ALARM -> setAlarm(intent)
                AlarmClock.ACTION_SHOW_ALARMS -> startActivity(Nav.main(this))
                AlarmClock.ACTION_DISMISS_ALARM -> dismiss(intent)
                AlarmClock.ACTION_SNOOZE_ALARM -> snooze(intent)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AlarmClock intent failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        finish()
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()

    /** Hour from EXTRA_HOUR (+ EXTRA_IS_PM for 12-hour input), or -1. */
    private fun hourOf(i: Intent): Int {
        var h = i.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
        if (h !in 0..23) return -1
        if (i.hasExtra(AlarmClock.EXTRA_IS_PM) && h in 0..12) {
            val pm = i.getBooleanExtra(AlarmClock.EXTRA_IS_PM, false)
            if (pm && h < 12) h += 12 else if (!pm && h == 12) h = 0
        }
        return h
    }

    private fun daysOf(i: Intent): Int {
        val list = try { i.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS) } catch (e: Exception) { null } ?: return 0
        var mask = 0
        for (c in list) mask = mask or when (c) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 4
            Calendar.THURSDAY -> 8
            Calendar.FRIDAY -> 16
            Calendar.SATURDAY -> 32
            Calendar.SUNDAY -> 64
            else -> 0
        }
        return mask
    }

    private fun setAlarm(i: Intent) {
        val h = hourOf(i)
        if (h < 0) { startActivity(Nav.edit(this)); return }
        val m = i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0).coerceIn(0, 59)
        val skipUi = i.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)
        val detailed = i.hasExtra(AlarmClock.EXTRA_DAYS) || i.hasExtra(AlarmClock.EXTRA_MESSAGE) ||
            i.hasExtra(AlarmClock.EXTRA_RINGTONE) || i.hasExtra(AlarmClock.EXTRA_VIBRATE)
        if (!skipUi && !detailed) { startActivity(Nav.edit(this, hour = h, minute = m)); return }
        val st = AlarmRepo.settings(this)
        val days = daysOf(i)
        val label = X02Entry.label40(i.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        val by = X02Entry.callerOf(this)   // 0.2: every change from another app goes through External.apply as "app:<pkg>"
        val tone = i.getStringExtra(AlarmClock.EXTRA_RINGTONE)
        val silent = tone == AlarmClock.VALUE_RINGTONE_SILENT
        val sound = if (tone == null || silent) st.defaultSound else tone
        val vibrate = i.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, st.defaultVibrate)
        // 0.1.1 (lane A2, R1 N4): an identical existing alarm is made to really ring (on + un-paused + un-skipped);
        // one in a switched-off group, or a one-off set for a later date, isn't a match (a new alarm is made instead).
        val now = System.currentTimeMillis()
        val snap = AlarmRepo.snapshot(this)
        val same = SetAlarmRules.match(snap.alarms, snap.groups, h, m, days, label, now, AlarmScheduler.zone(),
            busy = AlarmRepo.setAlarmBusy(this, now))
        // vc8 (lane A4, R5-N2), ported to 0.2: re-check "busy" right before acting; a match that started ringing (or was
        // snoozed) since the check above -> a new alarm, as for any busy one. 0.2 does not call makeRing (the change goes
        // through External, logged as app:<pkg>); the External ops below can only make the match ring, never silence it.
        val existing = same != null && same.id !in AlarmRepo.setAlarmBusy(this, System.currentTimeMillis())
        var id = 0L
        var next: Ring? = null
        var gone = false
        if (same != null && existing) {
            // Make "set" true with unguarded outside changes only (they can only make it ring): on, resumed, un-skipped.
            id = same.id
            val u = same.uuid
            val stale = SetAlarmRules.staleDate(same, now, AlarmScheduler.zone())
            val rs = ArrayList<com.lulabs.wakelu.backup.ApplyResult>()
            if (!same.enabled) rs += X02Repo.applyExternal(this, ExternalChange.SetEnabled(u, true), by)   // also clears a stale date
            else if (stale) rs += X02Repo.applyExternal(this, ExternalChange.Edit(u, AlarmPatch(date = Opt(null))), by)
            if (same.pausedUntil != null) rs += X02Repo.applyExternal(this, ExternalChange.PauseUntil(u, null), by)
            if (same.skipOccurrence != 0L || same.skipRingAt != 0L) rs += X02Repo.applyExternal(this, ExternalChange.CancelSkip(u), by)
            next = AlarmRepo.nextOf(this, id)
            // Never a silent "set" that won't ring: a change the guard rail holds opens the confirm screen.
            rs.firstOrNull { it.status == ApplyStatus.NEEDS_APPROVAL }?.let { r -> X02Entry.confirm(this, X02Repo.tokenOf(r)); if (next == null) return }
            // 0.2 (lane L0-E, R3-N3): the match was deleted between the snapshot above and these ops (a narrow race) —
            // nothing was set, so make a new alarm instead of answering "can't ring yet" with no alarm at all.
            gone = AlarmRepo.alarm(this, id) == null
        }
        if (same == null || !existing || gone) {
            val r = X02Repo.applyExternal(this, ExternalChange.Add(AlarmSpec(hour = h, minute = m, days = days, label = label,
                sound = if (tone == null || silent) null else sound, volume = if (silent) 0 else null, vibrate = vibrate)), by)
            val made = if (r.status == ApplyStatus.APPLIED) Store.read(this).alarmByUuid(r.alarmUuid) else null
            if (made == null) {
                Log.w(TAG, "SET_ALARM by=$by not applied: ${r.status} ${r.reason}")
                if (r.status == ApplyStatus.NEEDS_APPROVAL) { X02Entry.confirm(this, X02Repo.tokenOf(r)); return }
                // Refused (bad value, limit…): a visible notice (Phase B #5) + the editor with that time instead of nothing.
                toast(getString(R.string.x02a_ext_refused))
                startActivity(Nav.edit(this, hour = h, minute = m)); return
            }
            id = made.id
            next = AlarmRepo.nextOf(this, id)
        }
        Log.i(TAG, "SET_ALARM -> alarm=$id ${if (existing && !gone) "(existing)" else if (gone) "(new: match was deleted)" else if (same != null) "(new: match became busy)" else "(new)"} skipUi=$skipUi rings=${next != null}")
        // The reply matches what happened: when it rings (countdown to its real next ring), or that it can't ring yet.
        // Without EXTRA_SKIP_UI the editor opens on that alarm, which shows its real (now un-paused / un-skipped) state.
        if (skipUi) {
            val t = Fmt.timeFull(this, h, m)
            toast(if (next != null) getString(R.string.intent_alarm_set_in, t, Fmt.until(this, next.at - System.currentTimeMillis()))
                else getString(R.string.intent_alarm_cant_ring, t, getString(R.string.app_name)))
        } else startActivity(Nav.edit(this, alarmId = id))
    }

    private fun dismiss(i: Intent) {
        val mode = i.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE)
        val head = Ringer.head(this)
        if (head != null) {
            val a = head.alarm
            val matches = when (mode) {
                AlarmClock.ALARM_SEARCH_MODE_TIME -> a != null && a.hour == hourOf(i) && a.minute == i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0)
                AlarmClock.ALARM_SEARCH_MODE_LABEL -> a != null && a.label.equals(i.getStringExtra(AlarmClock.EXTRA_MESSAGE)?.trim(), ignoreCase = true)
                else -> true
            }
            if (matches) {
                if (mode == AlarmClock.ALARM_SEARCH_MODE_ALL) {
                    while (Ringer.head(this) != null && Ringer.resolve(this, null, RingOutcome.DISMISS, why = "intent")) { }
                } else Ringer.resolve(this, head.ar.key, RingOutcome.DISMISS, why = "intent")
                toast(getString(R.string.intent_dismissed))
                return
            }
        }
        val views = AlarmRepo.views(this).filter { it.next != null && !it.alarm.isTest }
        val picked = when (mode) {
            AlarmClock.ALARM_SEARCH_MODE_NEXT -> views.minByOrNull { it.next!!.at }?.let { listOf(it) } ?: emptyList()
            AlarmClock.ALARM_SEARCH_MODE_ALL -> views
            AlarmClock.ALARM_SEARCH_MODE_TIME -> {
                val h = hourOf(i)
                val m = i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0)
                views.filter { it.alarm.hour == h && it.alarm.minute == m }
            }
            AlarmClock.ALARM_SEARCH_MODE_LABEL -> {
                val l = i.getStringExtra(AlarmClock.EXTRA_MESSAGE)?.trim().orEmpty()
                views.filter { l.isNotEmpty() && it.alarm.label.equals(l, ignoreCase = true) }
            }
            else -> views
        }
        when {
            picked.isEmpty() -> toast(getString(R.string.intent_no_match))
            picked.size == 1 || mode == AlarmClock.ALARM_SEARCH_MODE_ALL -> {
                // 0.2: through External.apply as "app:<pkg>" (guard rail: the user's own alarms need the user's tap on the confirm
                // screen). A pending snooze / wake-up re-ring has no outside op: the list opens so the user decides.
                val by = X02Entry.callerOf(this)
                var n = 0
                val asked = ArrayList<String?>()
                var other = false
                var already: String? = null
                for (v in picked) {
                    val k = v.next!!.kind
                    if (k == RingKind.SNOOZE || k == RingKind.WAKE_CHECK) { other = true; continue }
                    // SPEC §8 second amendment: never dismissUpcoming here; SkipNext refuses an active skip.
                    val r = X02Repo.applyExternal(this, ExternalChange.SkipNext(v.alarm.uuid), by)
                    when (r.status) {
                        ApplyStatus.APPLIED -> n++
                        ApplyStatus.NEEDS_APPROVAL -> asked += X02Repo.tokenOf(r)   // R5c N-3: all on ONE confirm screen
                        else -> if (already == null) already = X02Entry.alreadySkipping(this, r)
                    }
                }
                if (other) startActivity(Nav.main(this))
                if (asked.isNotEmpty()) X02Entry.confirmAll(this, asked)
                else toast(if (n == 0 && already != null) already!!
                    else getString(if (n > 0) R.string.intent_dismissed else R.string.intent_no_match))
            }
            else -> startActivity(Nav.main(this))
        }
    }

    private fun snooze(i: Intent) {
        val head = Ringer.head(this)
        if (head == null) { toast(getString(R.string.intent_no_ringing)); return }
        if (!head.canSnooze) { toast(getString(R.string.intent_cannot_snooze)); return }
        val dur = i.getIntExtra(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION, -1)
        // 1.0 FXR (SEC10-S2): another app's duration is capped to the app's own snooze range (1..60 min, was 24 h)
        val over = EventGuards.snoozeOverrideMin(dur)
        val min = EventGuards.snoozeShownMin(dur, head.alarm?.snoozeMin ?: 0)
        if (Ringer.resolve(this, head.ar.key, RingOutcome.SNOOZE, snoozeOverrideMin = over, why = "intent")) {
            toast(getString(R.string.intent_snoozed, min))
        }
    }

    companion object { private const val TAG = "Wakelu" }
}
