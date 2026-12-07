package com.lulabs.wakelu.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.net.Uri
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.util.Fmt

/*
 * Notification channels + every notification Wakelu posts (lane B).
 *  - "ringing": IMPORTANCE_HIGH, NO sound on the channel (RingService plays audio), full-screen intent, bypass DND.
 *  - "ringing_backup": IMPORTANCE_HIGH with the bundled tone as the channel sound (USAGE_ALARM) — only used when the
 *    ring service cannot start; posted with FLAG_INSISTENT so the SYSTEM loops the tone until the user acts.
 *  - "upcoming": LOW. "missed": DEFAULT.
 */
object Notifs {
    private const val TAG = "Wakelu"
    const val CH_RINGING = "ringing"
    const val CH_BACKUP = "ringing_backup"
    /** QA EMU vc3 B14: the ringing notification while the ring screen is open (LOW: no heads-up over the screen). */
    const val CH_ON_SCREEN = "ringing_on_screen"
    const val CH_UPCOMING = "upcoming"
    const val CH_MISSED = "missed"

    const val ID_RING_A = 1001
    const val ID_RING_B = 1002
    const val ID_UPCOMING = 2001
    const val ID_FALLBACK = 2002
    const val ID_SCHED_ERROR = 2003
    const val ID_STORE_ERROR = 2009
    const val ID_RESTORED_SYSTEM = 2010   // 0.2 (lane A)
    const val ID_EMERGENCY = 2004
    const val TAG_MISSED = "missed"

    private const val RC_FULLSCREEN = 10
    private const val RC_SNOOZE = 11
    private const val RC_DISMISS = 12
    private const val RC_REST = 13
    private const val RC_SKIP = 20
    private const val RC_DISMISS_NOW = 21
    private const val RC_UPCOMING_DELETE = 22
    private const val RC_UPCOMING_OPEN = 23
    private const val RC_MAIN = 24
    private const val RC_CANCEL_SKIP = 25

    /** R5c N-9: request code of a per-alarm PendingIntent — unique per (alarm id, [kind]) for every id < 2^26 (ids are
     *  allocated 1, 2, 3…; no `% n` folding, so two alarms never share a PendingIntent); bit 30 keeps these codes clear
     *  of the fixed codes above and of AlarmScheduler / X02Arm (1–7). Kinds: the PI_* constants (0..15). */
    fun alarmPiCode(kind: Int, alarmId: Long): Int = (1 shl 30) or ((alarmId and 0x3FFFFFFL).toInt() shl 4) or (kind and 0xF)
    const val PI_MISSED = 1
    const val PI_SCHED_ERROR = 2
    const val PI_STILL_UP_SCREEN = 3
    const val PI_STILL_UP_IM_UP = 4
    const val PI_SUNRISE_SCREEN = 5
    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun backupToneUri(ctx: Context): Uri =
        Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${ctx.packageName}/${R.raw.tone_wakelu}")

    /** Create (or re-localize: name/description updates are allowed) every channel. Safe to call often. */
    fun createChannels(ctx: Context) {
        try {
            val alarmAttrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val ringing = NotificationChannel(CH_RINGING, ctx.getString(R.string.notif_ch_ringing), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.notif_ch_ringing_desc)
                setSound(null, null)
                enableVibration(false)
                setBypassDnd(true)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val backup = NotificationChannel(CH_BACKUP, ctx.getString(R.string.notif_ch_backup), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.notif_ch_backup_desc)
                setSound(backupToneUri(ctx), alarmAttrs)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 400, 600, 400)
                setBypassDnd(true)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val onScreen = NotificationChannel(CH_ON_SCREEN, ctx.getString(R.string.notif_ch_on_screen), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.notif_ch_on_screen_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val upcoming = NotificationChannel(CH_UPCOMING, ctx.getString(R.string.notif_ch_upcoming), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.notif_ch_upcoming_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val missed = NotificationChannel(CH_MISSED, ctx.getString(R.string.notif_ch_missed), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.notif_ch_missed_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                // Coordinator: a missed-alarm notice is shown, never heard (it can post at night, e.g. after a reboot).
                setSound(null, null)
                enableVibration(false)
            }
            nm(ctx).createNotificationChannels(listOf(ringing, backup, onScreen, upcoming, missed))
            X02Notifs.createChannels(ctx)   // 0.2: wake_check + sunrise
        } catch (e: Exception) {
            Log.e(TAG, "createChannels failed: ${e.javaClass.simpleName}")
        }
    }

    /** True when the backup channel can actually make sound (user hasn't lowered/silenced it, notifications on). */
    fun backupChannelCanSound(ctx: Context): Boolean = try {
        val m = nm(ctx)
        val ch = m.getNotificationChannel(CH_BACKUP)
        m.areNotificationsEnabled() && ch != null && ch.importance >= NotificationManager.IMPORTANCE_DEFAULT && ch.sound != null
    } catch (e: Exception) { false }

    private fun icon(ctx: Context) = Icon.createWithResource(ctx, R.drawable.ic_stat_alarm)

    fun accent(ctx: Context): Int = ctx.getColor(R.color.ring_notif_accent)

    fun ringScreenPi(ctx: Context): PendingIntent {
        val i = Intent(ctx, RingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        return PendingIntent.getActivity(ctx, RC_FULLSCREEN, i, PI_FLAGS)
    }

    private fun actionPi(ctx: Context, rc: Int, action: String, key: String): PendingIntent {
        val i = Intent(ctx, NotificationActionReceiver::class.java).setAction(action)
            .putExtra(NotificationActionReceiver.EXTRA_KEY, key)
        return PendingIntent.getBroadcast(ctx, rc, i, PI_FLAGS)
    }

    fun mainPi(ctx: Context, alarmId: Long, rc: Int = RC_MAIN): PendingIntent? = try {
        PendingIntent.getActivity(ctx, rc, Nav.main(ctx, alarmId), PI_FLAGS)
    } catch (t: Throwable) { null }

    private fun labelOf(ctx: Context, a: Alarm?): String = when {
        a == null -> ctx.getString(R.string.ring_default_label)
        a.isTest -> ctx.getString(R.string.ring_test_label)
        a.label.isNotBlank() -> a.label
        else -> ctx.getString(R.string.ring_default_label)
    }

    fun time(ctx: Context, at: Long): String = try { Fmt.timeFull(ctx, at) } catch (t: Throwable) {
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
    }

    // ---------------------------------------------------------------- ringing

    /** The ringing notification (FGS notification of RingService, or the backup when [backup]). */
    /** [onScreen] (QA EMU vc3 B14): the ring screen is open, so post on the LOW channel without the full-screen intent;
     *  the heads-up would otherwise sit on top of the screen's big time. Sound is RingService's, never the channel's. */
    fun ringing(ctx: Context, info: RingInfo, backup: Boolean = false, withSound: Boolean = false,
                onScreen: Boolean = false): Notification {
        val ar = info.ar
        val title = if (info.alarm?.isTest == true) ctx.getString(R.string.notif_ring_test_title) else labelOf(ctx, info.alarm)
        val t = time(ctx, ar.ring.at)
        val text = if (info.lateMin > 0) ctx.getString(R.string.notif_ring_late, t, info.lateMin)
        else if (ar.ring.kind == RingKind.WAKE_CHECK) ctx.getString(R.string.x02a_ring_wake_title, t)   // 0.2: "Still up? · 6:45 AM"
        else ctx.getString(R.string.notif_ring_text, t, ctx.getString(R.string.notif_ring_title))
        val quiet = onScreen && !backup
        val channel = if (backup && withSound) CH_BACKUP else if (quiet) CH_ON_SCREEN else CH_RINGING
        val full = ringScreenPi(ctx)
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(accent(ctx))
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setContentIntent(full)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (quiet) b.setOnlyAlertOnce(true) else b.setFullScreenIntent(full, true)
        if (info.canSnooze) b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.notif_action_snooze),
            actionPi(ctx, RC_SNOOZE, NotificationActionReceiver.ACTION_SNOOZE, ar.key)).build())
        b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.notif_action_dismiss),
            actionPi(ctx, RC_DISMISS, NotificationActionReceiver.ACTION_DISMISS, ar.key)).build())
        if (info.restLeft > 0) b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.notif_action_rest),
            actionPi(ctx, RC_REST, NotificationActionReceiver.ACTION_DISMISS_REST, ar.key)).build())
        val n = b.build()
        if (backup && withSound) n.flags = n.flags or Notification.FLAG_INSISTENT
        return n
    }

    /** Minimal FGS notification for the instant before the ring data is read (or when the queue is already empty). */
    fun ringingPlaceholder(ctx: Context): Notification =
        Notification.Builder(ctx, CH_RINGING)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(accent(ctx))
            .setContentTitle(ctx.getString(R.string.notif_ring_placeholder))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setContentIntent(ringScreenPi(ctx))
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** Never-silent path when RingService can't start: full-screen notification on the backup channel; with
     *  [withSound] it is FLAG_INSISTENT so the system loops the bundled tone until the user acts. */
    fun postFallback(ctx: Context, info: RingInfo, withSound: Boolean) {
        try {
            nm(ctx).notify(ID_FALLBACK, ringing(ctx, info, backup = true, withSound = withSound))
            Log.w(TAG, "fallback notification posted key=${info.ar.key} sound=$withSound")
        } catch (e: Exception) {
            Log.e(TAG, "fallback notification failed: ${e.javaClass.simpleName}")
        }
    }

    fun cancelFallback(ctx: Context) {
        try { nm(ctx).cancel(ID_FALLBACK) } catch (e: Exception) { }
    }

    /** Last resort when even the ring data couldn't be read: a generic insistent alarm notification. */
    fun postEmergency(ctx: Context) {
        try {
            val n = Notification.Builder(ctx, CH_BACKUP)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(ctx.getString(R.string.notif_ring_title))
                .setContentText(ctx.getString(R.string.notif_emergency_text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(ringScreenPi(ctx))
                .setFullScreenIntent(ringScreenPi(ctx), true)
                .build()
            n.flags = n.flags or Notification.FLAG_INSISTENT
            nm(ctx).notify(ID_EMERGENCY, n)
            Log.e(TAG, "EMERGENCY alarm notification posted")
        } catch (e: Exception) {
            Log.e(TAG, "emergency notification failed: ${e.javaClass.simpleName}")
        }
    }

    // ---------------------------------------------------------------- upcoming / missed / errors

    /** Post, update or cancel the upcoming-alarm notification for [next] (the earliest ring) per settings. */
    fun refreshUpcoming(ctx: Context, d: StoreData, next: Pair<Alarm, Ring>?, now: Long) {
        try {
            val lead = d.settings.upcomingLeadMin
            if (lead <= 0 || next == null || next.first.isTest) { nm(ctx).cancel(ID_UPCOMING); return }
            val (a, ring) = next
            val key = ActiveRing.keyOf(ring)
            val tooFar = ring.at - now > lead * Engine.MINUTE
            if (ring.at <= now || tooFar || key == d.upcomingHidden || d.active.any { it.ring.alarmId == a.id } ||
                ring.kind == RingKind.WAKE_CHECK) {   // 0.2: a wake-up check re-ring has the "Still up?" prompt instead
                nm(ctx).cancel(ID_UPCOMING); return
            }
            val snooze = ring.kind == RingKind.SNOOZE
            val title = ctx.getString(if (snooze) R.string.notif_snoozed_title else R.string.notif_upcoming_title)
            val text = ctx.getString(R.string.notif_upcoming_text, time(ctx, ring.at), labelOf(ctx, a))
            val b = Notification.Builder(ctx, CH_UPCOMING)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setLocalOnly(true)
                .setDeleteIntent(upcomingPi(ctx, RC_UPCOMING_DELETE, NotificationActionReceiver.ACTION_UPCOMING_DELETED, a.id, ring.at))
            mainPi(ctx, a.id, RC_UPCOMING_OPEN)?.let { b.setContentIntent(it) }
            // 0.2 ruling (5): while a skip is pending (future skipRingAt / skipOccurrence) offer Cancel skip, never a 2nd skip.
            val skipping = !snooze && (a.skipRingAt > now || a.skipOccurrence > now)
            val skip = a.repeating && !snooze
            if (skipping) b.addAction(Notification.Action.Builder(icon(ctx), ctx.getString(R.string.x02a_cancel_skip),
                upcomingPi(ctx, RC_CANCEL_SKIP, NotificationActionReceiver.ACTION_CANCEL_SKIP, a.id, ring.at)).build())
            else {
                val label = ctx.getString(if (skip) R.string.notif_action_skip else R.string.notif_action_dismiss_now)
                val action = if (skip) NotificationActionReceiver.ACTION_SKIP else NotificationActionReceiver.ACTION_DISMISS_NOW
                b.addAction(Notification.Action.Builder(icon(ctx), label,
                    upcomingPi(ctx, if (skip) RC_SKIP else RC_DISMISS_NOW, action, a.id, ring.at)).build())
            }
            nm(ctx).notify(ID_UPCOMING, b.build())
        } catch (e: Exception) {
            Log.w(TAG, "upcoming notification failed: ${e.javaClass.simpleName}")
        }
    }

    private fun upcomingPi(ctx: Context, rc: Int, action: String, alarmId: Long, at: Long): PendingIntent {
        val i = Intent(ctx, NotificationActionReceiver::class.java).setAction(action)
            .putExtra(NotificationActionReceiver.EXTRA_ALARM_ID, alarmId)
            .putExtra(NotificationActionReceiver.EXTRA_AT, at)
        return PendingIntent.getBroadcast(ctx, rc, i, PI_FLAGS)
    }

    fun cancelUpcoming(ctx: Context) {
        try { nm(ctx).cancel(ID_UPCOMING) } catch (e: Exception) { }
    }

    /** "Missed alarm · 6:45 AM · label" ([noAnswer] = it rang until auto-silence with no snoozes left). */
    /** R5c E3-2: the Missed notices of one due-ring pass (boot, a clock change, a late RING), ONE per alarm: several
     *  missed rings of the same alarm (phone off for days, a big clock jump) → its newest ring + "missed N times".
     *  Test alarms never get one. */
    fun postMissedAll(ctx: Context, missed: List<Pair<Alarm, Ring>>, why: String? = null, whyIf: ((Ring) -> Boolean)? = null) {
        for ((_, g) in missed.filter { !it.first.isTest }.groupBy { it.first.id }) {
            val (a, ring) = g.maxByOrNull { it.second.at } ?: continue
            // 1.0 FXR (REL N2): [whyIf] (the shown ring) decides whether [why] applies; null = always, as before
            postMissed(ctx, a, ring, count = g.size, why = if (whyIf == null || whyIf(ring)) why else null)
        }
    }

    /** 1.0 lane FXB (OBS-1, QA-EMU-17): [why] = what made this pass post the notice ("time zone changed" / "clock
     *  changed", AlarmRepo.onClockChanged), added at the end so a Missed notice after a manual zone / clock change says
     *  why; null (boot, a late RING) = as before. */
    fun postMissed(ctx: Context, a: Alarm, ring: Ring, noAnswer: Boolean = false, count: Int = 1, why: String? = null) {
        try {
            val t = time(ctx, ring.at)
            val text0 = if (noAnswer) ctx.getString(R.string.notif_missed_noanswer, t)
            else ctx.getString(R.string.notif_missed_text, t, labelOf(ctx, a))
            val text1 = if (count > 1) text0 + " · " + ctx.resources.getQuantityString(R.plurals.x02a_missed_times, count, count) else text0
            val text = if (why.isNullOrEmpty() || noAnswer) text1 else text1 + " · " + why
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(ctx.getString(R.string.notif_missed_title))
                .setContentText(if (noAnswer) "$text · ${labelOf(ctx, a)}" else text)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setWhen(ring.at)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setLocalOnly(true)
            mainPi(ctx, a.id, alarmPiCode(PI_MISSED, a.id))?.let { b.setContentIntent(it) }   // R5c N-9
            nm(ctx).notify(TAG_MISSED, a.id.toInt(), b.build())
            Log.i(TAG, "missed notification alarm=${a.id} at=${ring.at} noAnswer=$noAnswer count=$count")
        } catch (e: Exception) {
            Log.w(TAG, "missed notification failed: ${e.javaClass.simpleName}")
        }
    }

    /** The Engine threw for an alarm: tell the user instead of silently not scheduling it. */
    fun postScheduleError(ctx: Context, a: Alarm) {
        try {
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(ctx.getString(R.string.notif_sched_error_title))
                .setContentText(ctx.getString(R.string.notif_sched_error_text, Fmt.timeFull(ctx, a.hour, a.minute)))
                .setAutoCancel(true)
                .setLocalOnly(true)
            mainPi(ctx, a.id, alarmPiCode(PI_SCHED_ERROR, a.id))?.let { b.setContentIntent(it) }   // R5c N-9 (was RC_MAIN, shared)
            nm(ctx).notify(ID_SCHED_ERROR, b.build())
        } catch (t: Throwable) {
            Log.w(TAG, "schedule-error notification failed: ${t.javaClass.simpleName}")
        }
    }

    /** R1 S3: the saved alarm list was unreadable (restored from the last good copy, or started empty). */
    fun postStoreError(ctx: Context) {
        try {
            createChannels(ctx)
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(ctx.getString(R.string.notif_store_error_title))
                .setContentText(ctx.getString(R.string.notif_store_error_text))
                .setStyle(Notification.BigTextStyle().bigText(ctx.getString(R.string.notif_store_error_text)))
                .setAutoCancel(true)
                .setLocalOnly(true)
            mainPi(ctx, 0L)?.let { b.setContentIntent(it) }
            nm(ctx).notify(ID_STORE_ERROR, b.build())
        } catch (t: Throwable) {
            Log.w(TAG, "store-error notification failed: ${t.javaClass.simpleName}")
        }
    }

    /** 0.2 (lane A, R5a M8): Android Auto Backup restored the store onto this install (Restore.detect == RESTORED). */
    fun postRestoredSystem(ctx: Context) {
        try {
            createChannels(ctx)
            val text = ctx.getString(R.string.x02a_restored_system)
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(accent(ctx))
                .setContentTitle(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setLocalOnly(true)
            mainPi(ctx, 0L)?.let { b.setContentIntent(it) }
            nm(ctx).notify(ID_RESTORED_SYSTEM, b.build())
        } catch (t: Throwable) {
            Log.w(TAG, "restored notification failed: ${t.javaClass.simpleName}")
        }
    }

    fun cancelScheduleError(ctx: Context) {
        try { nm(ctx).cancel(ID_SCHED_ERROR) } catch (e: Exception) { }
    }
}
