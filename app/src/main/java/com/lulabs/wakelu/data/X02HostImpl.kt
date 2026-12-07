package com.lulabs.wakelu.data

import android.content.Context
import android.util.Log
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.X02Notifs
import com.lulabs.wakelu.alarm.X02State
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.BackupDoc
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Decoded
import com.lulabs.wakelu.backup.RestoreMode
import com.lulabs.wakelu.backup.RestoreReport
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.x02.X02Host
import com.lulabs.wakelu.ui.x02.X02Pending
import com.lulabs.wakelu.ui.x02.X02StillUp
import com.lulabs.wakelu.ui.x02.X02Sunrise
import java.time.ZoneId

/** 0.2 (lane A): the Android implementation of lane U's X02Host (WakeluApp is the X02Host.Provider). Never throws. */
object X02HostImpl : X02Host {
    private const val TAG = "Wakelu"

    override fun store(ctx: Context): StoreData = Store.read(ctx)
    override fun zone(): ZoneId = AlarmScheduler.zone()
    override fun daysOff(ctx: Context): DaysOffCalendar = Store.read(ctx).daysOff
    override fun changeLog(ctx: Context): ChangeLog = ChangeStore.read(ctx)

    /** The (possibly unsaved) alarm as if saved now: Engine.onCreated / onEdited, then its pending ring with the
     *  days-off calendar (the same Engine.pendingRing the list and the scheduler use). */
    private fun asSaved(d: StoreData, alarm: Alarm, now: Long): Pair<Alarm, AlarmState> {
        val stored = if (alarm.id != 0L) d.alarm(alarm.id) else null
        return if (stored == null) Engine.onCreated(alarm, now) else X02Engine.edited(d, stored, alarm, d.state(alarm.id), now, zone())
    }

    override fun previewRing(ctx: Context, alarm: Alarm, now: Long): Ring? = try {
        val d = Store.read(ctx)
        if (!alarm.enabled) null else {
            val (a, s) = asSaved(d, alarm, now)
            X02Engine.pendingDraft(d, a, s, zone())
        }
    } catch (t: Throwable) { null }

    override fun nextDayOffSkip(ctx: Context, alarm: Alarm, now: Long): Long? = try {
        val d = Store.read(ctx)
        val (a, s) = asSaved(d, alarm, now)
        X02Engine.dayOffSkip(d, a, s, now, zone())
    } catch (t: Throwable) { null }

    override fun addListener(l: () -> Unit) = AlarmRepo.addListener(l)
    override fun removeListener(l: () -> Unit) = AlarmRepo.removeListener(l)

    override fun setDaysOff(ctx: Context, cal: DaysOffCalendar): Boolean = X02Repo.setDaysOff(ctx, cal)

    override fun backupJson(ctx: Context, now: Long): String? = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        X02Data.backupJson(Store.read(ctx), now, zone(), pi.versionName ?: "", pi.longVersionCode.toInt())
    } catch (t: Throwable) { Log.e(TAG, "backup failed: ${t.javaClass.simpleName}"); null }

    override fun decodeBackup(text: String): Decoded = X02Data.decodeBackup(text)

    override fun restore(ctx: Context, doc: BackupDoc, mode: RestoreMode): RestoreReport? = X02Repo.restore(ctx, doc, mode)

    override fun pendingApproval(ctx: Context, token: String): X02Pending? =
        X02Repo.pendingRequest(ctx, token, System.currentTimeMillis())?.let { X02Pending(it.token, it.change, it.by, it.createdAt) }

    override fun resolveApproval(ctx: Context, token: String, allow: Boolean): ApplyResult? = X02Repo.resolve(ctx, token, allow)

    override fun stillUp(ctx: Context, alarmId: Long, now: Long): X02StillUp? = try {
        val d = Store.read(ctx)
        val a = d.alarm(alarmId)
        val s = d.state(alarmId)
        val p = a?.let { Engine.wakePrompt(it, d.groupOf(it), s) }
        if (a == null || p == null || d.active.any { it.ring.alarmId == alarmId }) null
        else X02StillUp(a, p, s.wakeRingAt, maxOf(1, s.wakeCount))
    } catch (t: Throwable) { null }

    override fun confirmAwake(ctx: Context, alarmId: Long, forRingAt: Long?): Boolean = try {
        X02Repo.confirmAwake(ctx, alarmId, forRingAt)   // R5 N2: the screen's check, same stale guard as the notification
    } catch (t: Throwable) {
        Log.e(TAG, "confirmAwake failed: ${t.javaClass.simpleName}"); false
    }

    override fun sunrise(ctx: Context, alarmId: Long, ringAt: Long, now: Long): X02Sunrise? = try {
        val d = Store.read(ctx)
        val a = d.alarm(alarmId)
        val ring = a?.let { AlarmScheduler.pendingSafe(d, it, zone()) }
        val start = if (a != null && ring != null) Engine.sunriseStart(a, ring) else null
        if (a == null || ring == null || start == null || a.isTest || ring.kind != RingKind.MAIN || ring.at != ringAt ||
            ring.at <= now || d.active.isNotEmpty() || X02State.has(ctx, X02State.SR_STOPPED, X02State.key(alarmId, ringAt))) null
        else X02Sunrise(a, ring, start, d.settings.ringMinutes)
    } catch (t: Throwable) { null }

    override fun skipUpcoming(ctx: Context, alarmId: Long, ringAt: Long): Boolean =
        try { AlarmRepo.skipUpcomingRing(ctx, alarmId, ringAt) } catch (t: Throwable) { false }   // never dismissUpcoming (SPEC §8)

    override fun sunriseStopped(ctx: Context, alarmId: Long, ringAt: Long) {
        X02State.add(ctx, X02State.SR_STOPPED, X02State.key(alarmId, ringAt), System.currentTimeMillis())
        X02Notifs.cancelSunrise(ctx, alarmId)
    }
}
