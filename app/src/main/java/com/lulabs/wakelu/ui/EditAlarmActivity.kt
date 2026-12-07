package com.lulabs.wakelu.ui

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.TonePreview
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.ui.edit.EditLogic
import com.lulabs.wakelu.ui.edit.EditState
import com.lulabs.wakelu.ui.edit.EditViews
import com.lulabs.wakelu.ui.edit.WheelMath
import com.lulabs.wakelu.ui.edit.bindAll
import com.lulabs.wakelu.ui.edit.x02Final
import com.lulabs.wakelu.ui.edit.bindLive
import com.lulabs.wakelu.ui.edit.buildScreen
import com.lulabs.wakelu.ui.edit.onSoundResult
import com.lulabs.wakelu.ui.kit.Ui
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/*
 * Edit / add alarm (lane C2). Samsung One UI 8 Clock's edit screen, plus series, skip next, pause until, per-alarm
 * volume with preview, typed time entry. The screen is built in code (ui/edit/EditScreen.kt + EditRows.kt +
 * EditSheets.kt + EditThisAlarm.kt use this class's internal state); the wheel picker is ui/edit/WheelView.kt.
 * Record: edit.md.
 */
class EditAlarmActivity : Activity() {
    internal var alarmId = 0L
    internal val isNew: Boolean get() = alarmId == 0L
    internal var settings = AppSettings()
    /** What the screen opened with (dirty check). */
    internal lateinit var original: Alarm
    /** The edited alarm (label lives in the text field until Save). */
    internal lateinit var draft: Alarm
    /** The stored alarm (existing alarms only; refreshed on resume and after skip/pause). */
    internal var stored: Alarm? = null
    internal var state = AlarmState(0)
    internal var groups: List<AlarmGroup> = emptyList()
    /** A group typed in "New group…": created on Save, so Cancel leaves nothing behind. */
    internal var pendingGroup: String? = null
    internal var lastSnoozeMin = 5
    internal var lastSeries = EditLogic.DEFAULT_SERIES
    internal val ui = EditViews()
    /** 0.2 (lane A): the Ring card's 0.2 rows (ui/edit/X02EditWire.kt). */
    internal var x02: com.lulabs.wakelu.ui.edit.X02EditState? = null
    internal val zone: ZoneId get() = ZoneId.systemDefault()
    internal val handler = Handler(Looper.getMainLooper())
    private var backCallback: Any? = null
    private var restoredLabel: String? = null
    /** F13: a new alarm's Skip days off switch was set by hand before a recreate (x02Final keeps the user's choice). */
    private var restoredSkipTouched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        alarmId = intent.getLongExtra(Nav.EXTRA_ALARM_ID, 0L).coerceAtLeast(0L)
        settings = safe { AlarmRepo.settings(this) } ?: AppSettings()
        val snap = safe { AlarmRepo.snapshot(this) }
        groups = snap?.groups ?: emptyList()
        if (alarmId > 0) {
            val s = safe { AlarmRepo.alarm(this, alarmId) }
            if (s == null) { toast(getString(R.string.edit_missing)); finish(); return }
            stored = s
            state = snap?.states?.get(alarmId) ?: AlarmState(alarmId)
            // lane A3 (R3-N4): a stale set date opens as the next occurrence. vc8 (lane A4, R5-S1): not while the alarm
            // is busy (ringing, snoozed, mid-series, due) — clearing its date made any Save a timing change that dropped
            // that ring. Busy unknown (data layer failed) = keep the date: at worst a visible "won't ring" on Save.
            val now = System.currentTimeMillis()
            original = EditLogic.normalizeLoaded(s, now, zone, busy = storedBusy(now) ?: true)
        } else {
            original = newAlarm()
        }
        draft = original
        // F15 (R6-delta N1): all or nothing — both alarms are read first, and the extras (a new group, the label text,
        // the Skip days off switch set by hand, the remembered series) come back only with both. A state that can't be
        // read (another build wrote it) restores nothing: the screen reopens from the stored alarm.
        val r = savedInstanceState?.let { EditState.restore(it) }
        if (r != null) {
            original = r.original
            draft = r.draft
            pendingGroup = r.pendingGroup
            restoredLabel = r.label
            restoredSkipTouched = r.skipTouched
            stored?.let { s ->
                // F11: skip / pause as stored now (Skip next and Pause act on the stored alarm while the screen is open;
                // the header names them and Save stores the draft's). F13: EditState keeps every other field.
                draft = draft.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
                original = original.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
            }
        }
        lastSnoozeMin = listOf(draft.snoozeMin, settings.defaultSnoozeMin, 5).first { it > 0 }
        lastSeries = draft.series ?: r?.lastSeries ?: EditLogic.DEFAULT_SERIES
        title = getString(if (isNew) R.string.edit_title_new else R.string.edit_title_edit)
        setContentView(buildScreen())
        ui.label.setText(restoredLabel ?: draft.label)
        x02?.let { it.skipTouched = it.skipTouched || restoredSkipTouched }   // F13: buildScreen made a fresh X02EditState
        bindAll()
    }

    private fun newAlarm(): Alarm {
        val now = LocalTime.now(zone)
        val ph = intent.getIntExtra(Nav.EXTRA_HOUR, -1)
        val pm = intent.getIntExtra(Nav.EXTRA_MINUTE, -1)
        val hm = if (ph in 0..23) Pair(ph, if (pm in 0..59) pm else 0) else WheelMath.nextFive(now.hour, now.minute)
        val gid = intent.getLongExtra(Nav.EXTRA_GROUP_ID, 0L).let { id -> if (id > 0 && groups.any { it.id == id }) id else 0L }
        return Alarm(id = 0, hour = hm.first, minute = hm.second, groupId = gid, sound = settings.defaultSound,
            volume = settings.defaultVolume.coerceIn(0, 100), vibrate = settings.defaultVibrate,
            snoozeMin = settings.defaultSnoozeMin.coerceAtLeast(0), snoozeMax = settings.defaultSnoozeMax,
            gradualSec = settings.defaultGradualSec.coerceAtLeast(0)).let { X02Main.preset(intent, it, LocalDate.now(zone)) }   // 0.2
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::draft.isInitialized) return
        outState.putBoolean(EditState.K_HAS, true)   // F15: the keys live in EditState (its restore reads them back)
        EditState.write(outState, "o_", original)
        EditState.write(outState, "d_", draft)
        outState.putString(EditState.K_PENDING_GROUP, pendingGroup)
        outState.putString(EditState.K_LABEL, ui.label.text?.toString() ?: "")
        outState.putBoolean(EditState.K_SKIP_TOUCHED, x02?.skipTouched == true)   // F13
        EditState.writeSeries(outState, EditState.K_LAST_SERIES, lastSeries)        // F13
    }

    private val minuteTick = object : Runnable {
        override fun run() {
            bindLive()
            val now = System.currentTimeMillis()
            handler.postDelayed(this, 60_000L - now % 60_000L + 50L)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::draft.isInitialized) return
        if (!refreshFromStore()) return
        handler.removeCallbacks(minuteTick)
        minuteTick.run()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(minuteTick)
        stopPreview()
    }

    /** Re-read the stored alarm (skip/pause may have changed from a widget or notification). false = it's gone. */
    internal fun refreshFromStore(): Boolean {
        val snap = safe { AlarmRepo.snapshot(this) }
        if (snap != null) {
            groups = snap.groups
            // The chosen group was deleted elsewhere (main list) while editing: fall back to "None".
            if (draft.groupId != 0L && groups.none { it.id == draft.groupId }) draft = draft.copy(groupId = 0L)
        }
        if (isNew) { bindAll(); return true }
        val s = safe { AlarmRepo.alarm(this, alarmId) }
        if (s == null) {
            if (snap == null) return true   // data layer unavailable: keep editing what we have
            toast(getString(R.string.edit_missing)); finish(); return false
        }
        stored = s
        state = snap?.states?.get(alarmId) ?: state
        // F11: skipRingAt too — a skip cancelled (or set) elsewhere while the editor was open shows (and saves) as stored
        draft = draft.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
        original = original.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
        renormalize()
        bindAll()
        return true
    }

    /** vc8 (lane A4, R5-S1): is the stored alarm busy (AlarmRepo.setAlarmBusy = SetAlarmRules.busyOneOff: ringing, a
     *  pending snooze / series ring, or a due main ring)? null = unknown (the data layer failed). */
    internal fun storedBusy(now: Long): Boolean? =
        if (isNew) false else safe { AlarmRepo.setAlarmBusy(this, now) }?.contains(alarmId)

    /** vc8 (lane A4, R5-S1): a date kept because the alarm was busy is cleared once it isn't busy any more
     *  (EditLogic.renormalized); unknown busy = leave it. Called on resume / refresh and at Save. true = changed. */
    internal fun renormalize(): Boolean {
        if (isNew) return false
        val now = System.currentTimeMillis()
        val busy = storedBusy(now) ?: return false
        val (o, d) = EditLogic.renormalized(original, draft, now, zone, busy)
        if (o == original && d == draft) return false
        Log.i(TAG, "editor: alarm=$alarmId no longer busy -> stale date cleared (draft too: ${d.date != draft.date})")
        original = o
        draft = d
        return true
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (::draft.isInitialized) onSoundResult(requestCode, resultCode, data)
    }

    // ------------------------------------------------------------------ prediction (what the engine will do on Save)

    /** [computed] = false when the engine/data layer failed (never block Save on that). [keepsRing] (vc8, lane A4,
     *  R5-S1): no ring after now, but the stored alarm is a busy one-off (ringing / due now) and this edit changes no
     *  timing field, so Save keeps that ring as it is (EditLogic.keepsBusyRing): no "won't ring" warning or refusal. */
    internal class Prediction(val computed: Boolean, val ring: Ring?, val groupOff: AlarmGroup?, val keepsRing: Boolean = false)

    /** The alarm Save would store: label from the field, switched on (saving an alarm turns it on, like One UI).
     *  F15 (R6-delta N2): an existing alarm keeps the stored uuid and createdBy (EditLogic.keepIdentity). */
    internal fun toSave(): Alarm =
        // Phase B (lane I): live vc9 R6-N1 (stale kept date cleared on a timing edit) + 0.2 x02Final (days-off default)
        EditLogic.keepIdentity(stored,   // F15 N2
            x02Final(EditLogic.dateForTimingEdit(original, draft, System.currentTimeMillis(), zone)   // vc9, R6-N1
                .copy(label = (ui.label.text?.toString() ?: "").trim().take(EditLogic.LABEL_MAX), enabled = true)))

    internal fun predict(a: Alarm = toSave()): Prediction {
        val g = if (pendingGroup != null) null else groups.firstOrNull { it.id == a.groupId }
        val off = g?.takeIf { !it.enabled }
        val now = System.currentTimeMillis()
        val res = runCatching {
            val s0 = stored
            val sd = com.lulabs.wakelu.data.Store.read(this)
            val (na, ns) = if (s0 == null) Engine.onCreated(a, now) else com.lulabs.wakelu.data.X02Engine.edited(sd, s0, a.copy(id = s0.id), state, now, zone)
            // 1.0 FXF F1 (UI audit): the ring the scheduler will ARM (Engine.pendingRing = next after the watermark), not
            // "next after now": the same when the watermark <= now (every fresh arming since F1), and a stale future
            // watermark (a label-only edit of an alarm stranded by an older build) now shows the truth.
            com.lulabs.wakelu.data.X02Engine.nextWith(sd, na, g, ns, maxOf(now, ns.watermark), zone)   // 0.2: off = d.daysOff
        }
        res.exceptionOrNull()?.let { Log.w(TAG, "engine prediction failed", it) }
        val ring = res.getOrNull()
        val keeps = res.isSuccess && ring == null && off == null && EditLogic.keepsBusyRing(stored, a) { storedBusy(now) == true }
        return Prediction(res.isSuccess, ring, off, keeps)
    }

    internal fun isDirty(): Boolean =
        EditLogic.dirty(original, draft, original.label, ui.label.text?.toString() ?: "", pendingGroup)

    /** Skip / pause act on the stored alarm right away, so they wait while time changes are unsaved or it's off. */
    internal fun thisAlarmLocked(): Boolean {
        val s = stored ?: return true
        return !s.enabled || EditLogic.timingChanged(original, draft)
    }

    // ------------------------------------------------------------------ back / close

    /** Predictive back (API 33+): intercept only while there are unsaved changes. */
    internal fun syncBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val want = isDirty()
        val cb = backCallback
        if (want && cb == null) {
            val c = android.window.OnBackInvokedCallback { attemptClose() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, c)
            backCallback = c
        } else if (!want && cb != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb as android.window.OnBackInvokedCallback)
            backCallback = null
        }
    }

    /** API 31-32 (on 33+ the manifest's enableOnBackInvokedCallback routes back to [syncBack]'s callback). */
    @Deprecated("framework back for API < 33")
    override fun onBackPressed() { attemptClose() }

    internal fun attemptClose() {
        ui.picker.finishInput(true)   // 0.2 lane W P1: typed value + any glide/fling landed first (honest isDirty)
        if (!isDirty()) { stopPreview(); finish(); return }
        com.lulabs.wakelu.ui.edit.showDiscard(this)
    }

    /** Leave without saving (after "Discard"). */
    internal fun discardAndClose() { original = draft; pendingGroup = null; stopPreview(); finish() }

    // ------------------------------------------------------------------ save / delete

    internal fun save() {
        ui.picker.finishInput(true)   // 0.2 lane W P1: before renormalize()/toSave() read the draft
        if (renormalize()) bindAll()   // vc8 (lane A4, R5-S1): its ring / snooze may have ended while the editor stayed open
        var a = toSave()
        val p = predict(a)
        if (p.computed && p.ring == null && p.groupOff == null && !p.keepsRing) {
            com.lulabs.wakelu.ui.kit.Haptics.reject(ui.saveBtn)
            toast(getString(R.string.edit_wont_ring)); return
        }
        val pg = pendingGroup?.trim()
        if (!pg.isNullOrEmpty()) {
            val g = groups.firstOrNull { it.name.trim().equals(pg, ignoreCase = true) }
                ?: safe { AlarmRepo.saveGroup(this, AlarmGroup(id = 0, name = pg)) }
            if (g == null) { toast(getString(R.string.edit_save_failed)); return }
            a = a.copy(groupId = g.id)
        }
        a = if (isNew) a.copy(id = 0, createdAt = System.currentTimeMillis()) else a.copy(id = alarmId)
        val saved = safe { AlarmRepo.save(this, a) }
        if (saved == null) {
            com.lulabs.wakelu.ui.kit.Haptics.reject(ui.saveBtn)
            toast(getString(R.string.edit_save_failed)); return
        }
        val now = System.currentTimeMillis()
        val next = safe { AlarmRepo.views(this, now).firstOrNull { it.alarm.id == saved.id }?.next }
        val group = (safe { AlarmRepo.snapshot(this).groups } ?: groups).firstOrNull { it.id == saved.groupId }
        val msg = when {
            next != null -> getString(R.string.edit_toast_set, com.lulabs.wakelu.ui.edit.EditFormat.duration(this, next.at - now))
            group != null && !group.enabled -> getString(R.string.edit_toast_group_off, group.name)
            else -> getString(R.string.edit_toast_saved)
        }
        com.lulabs.wakelu.ui.kit.Haptics.confirm(ui.saveBtn)
        stopPreview()
        original = draft; pendingGroup = null
        toast(msg, long = next == null)
        // Fix lane F2 (BUG E2): tell an opener that asked for a result (quick add's Edit details) that an alarm was saved,
        // so it clears its typed text. Openers that used startActivity ignore it; Cancel / Discard / Back stay CANCELED.
        setResult(RESULT_OK, Intent().putExtra(Nav.EXTRA_ALARM_ID, saved.id))
        finish()
    }

    internal fun deleteNow() {
        if (isNew) return
        val ok = safe { AlarmRepo.delete(this, listOf(alarmId)); true } ?: false
        if (!ok) { toast(getString(R.string.edit_save_failed)); return }
        stopPreview()
        original = draft; pendingGroup = null
        toast(getString(R.string.edit_deleted))
        finish()
    }

    // ------------------------------------------------------------------ helpers

    internal fun <T> safe(f: () -> T): T? = try { f() } catch (t: Throwable) { Log.w(TAG, "data call failed", t); null }

    internal fun stopPreview() { try { TonePreview.stop() } catch (t: Throwable) { Log.w(TAG, "preview stop failed", t) } }

    internal fun toast(s: CharSequence, long: Boolean = false) {
        Toast.makeText(applicationContext, s, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        internal const val TAG = "WakeluEdit"
        internal const val REQ_RINGTONE = 4101
        internal const val REQ_FILE = 4102
        // F15: the saved-state keys moved to EditState (K_HAS … K_LAST_SERIES, same strings) for its all-or-nothing restore
    }
}
