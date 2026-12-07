package com.lulabs.wakelu.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.ui.x02.X02Nav

/*
 * 0.2 (lane A): the "Still up?" prompt (channel wake_check) and the Sunrise start (channel sunrise) notifications.
 * Both channels are silent at the channel level: the prompt's short chime is played by the app itself on the ALARM
 * stream at the alarm's own volume (3 s max) + one vibration only if the alarm vibrates (SPEC §2); the sunrise never
 * makes a sound or vibrates (SPEC §5). Tags: TAG_STILL_UP / TAG_SUNRISE, notification id = alarm id.
 */
object X02Notifs {
    private const val TAG = "Wakelu"
    const val CH_WAKE = "wake_check"
    const val CH_SUNRISE = "sunrise"
    const val TAG_STILL_UP = "x02_still_up"
    const val TAG_SUNRISE = "x02_sunrise"
    private const val CHIME_MS = 3_000L
    /** R5c N-4: the still-up prompt's fixed soft chime (Tones "chime", res/raw/tone_chime.ogg). */
    private const val CHIME_SOUND = "builtin:chime"
    private const val EXTRA_AT = "com.lulabs.wakelu.x02.AT"
    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private val main = Handler(Looper.getMainLooper())

    /** AlarmReceiver keeps the process (wake lock + goAsync) until this instant while the chime plays. */
    @Volatile var holdUntil = 0L
        private set
    @Volatile private var chime: AlarmPlayer? = null

    fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun createChannels(ctx: Context) {
        try {
            val wake = NotificationChannel(CH_WAKE, ctx.getString(R.string.x02a_ch_wake), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.x02a_ch_wake_desc)
                setSound(null, null); enableVibration(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val sun = NotificationChannel(CH_SUNRISE, ctx.getString(R.string.x02a_ch_sunrise), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.x02a_ch_sunrise_desc)
                setSound(null, null); enableVibration(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm(ctx).createNotificationChannels(listOf(wake, sun))
        } catch (e: Exception) { Log.e(TAG, "x02 channels failed: ${e.javaClass.simpleName}") }
    }

    fun canFullScreen(ctx: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) nm(ctx).canUseFullScreenIntent() else true
    } catch (t: Throwable) { true }

    private fun label(ctx: Context, a: Alarm): String =
        if (a.label.isNotBlank()) a.label else ctx.getString(R.string.ring_default_label)

    private fun rc(kind: Int, alarmId: Long): Int = Notifs.alarmPiCode(kind, alarmId)   // R5c N-9 (was base + id % 100000)

    /** Post the "Still up?" prompt for [a] (re-ring at [ringAt]); [alert] = first time (chime + vibration). */
    fun postStillUp(ctx: Context, a: Alarm, ringAt: Long, alert: Boolean) {
        try {
            createChannels(ctx)
            val full = PendingIntent.getActivity(ctx, rc(Notifs.PI_STILL_UP_SCREEN, a.id), X02Nav.stillUp(ctx, a.id), PI_FLAGS)
            val up = PendingIntent.getBroadcast(ctx, rc(Notifs.PI_STILL_UP_IM_UP, a.id),
                Intent(ctx, X02Receiver::class.java).setAction(X02Receiver.ACTION_IM_UP).putExtra(X02Nav.EXTRA_ALARM_ID, a.id)
                    .putExtra(X02Nav.EXTRA_RING_AT, ringAt), PI_FLAGS)   // R5b N2: the check this prompt is for
            val n = Notification.Builder(ctx, CH_WAKE)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(Notifs.accent(ctx))
                .setContentTitle(ctx.getString(R.string.x02_su_title))
                .setContentText(ctx.getString(R.string.x02a_su_text, label(ctx, a), Notifs.time(ctx, ringAt)))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setLocalOnly(true)
                .setShowWhen(false)
                .setContentIntent(full)
                .setFullScreenIntent(full, true)
                .addExtras(android.os.Bundle().apply { putLong(EXTRA_AT, ringAt) })
                .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat_alarm),
                    ctx.getString(R.string.x02_su_up), up).build())
                .build()
            nm(ctx).notify(TAG_STILL_UP, a.id.toInt(), n)
            Log.i(TAG, "still-up prompt posted alarm=${a.id} reRingAt=$ringAt alert=$alert")
            if (alert) chime(ctx, a)
        } catch (t: Throwable) {
            Log.e(TAG, "still-up prompt failed alarm=${a.id}: ${t.javaClass.simpleName} (the re-ring is armed anyway)")
        }
    }

    fun cancelStillUp(ctx: Context, alarmId: Long) {
        try { nm(ctx).cancel(TAG_STILL_UP, alarmId.toInt()) } catch (t: Throwable) { }
    }

    /** Full-screen notification that opens the Sunrise screen for [a]'s MAIN ring at [ringAt]. Silent. */
    fun postSunrise(ctx: Context, a: Alarm, ringAt: Long) {
        try {
            createChannels(ctx)
            val full = PendingIntent.getActivity(ctx, rc(Notifs.PI_SUNRISE_SCREEN, a.id), X02Nav.sunrise(ctx, a.id, ringAt), PI_FLAGS)
            val n = Notification.Builder(ctx, CH_SUNRISE)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setColor(Notifs.accent(ctx))
                .setContentTitle(ctx.getString(R.string.x02_srs_title))
                .setContentText(ctx.getString(R.string.x02a_sr_text, label(ctx, a), X02Fmt.obj(ctx, Notifs.time(ctx, ringAt))))   // F20: NIT-zh-1 (「鬧鐘下午 12:12」 / 「鬧鐘 12:12」)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                // silent: the sunrise channel has no sound/vibration (framework Builder has no setSilent)
                .setLocalOnly(true)
                .setShowWhen(false)
                .setTimeoutAfter(maxOf(60_000L, ringAt - System.currentTimeMillis() + 60_000L))
                .setContentIntent(full)
                .setFullScreenIntent(full, true)
                .addExtras(android.os.Bundle().apply { putLong(EXTRA_AT, ringAt) })
                .build()
            nm(ctx).notify(TAG_SUNRISE, a.id.toInt(), n)
            Log.i(TAG, "sunrise posted alarm=${a.id} ringAt=$ringAt")
        } catch (t: Throwable) {
            Log.e(TAG, "sunrise post failed alarm=${a.id}: ${t.javaClass.simpleName} (the alarm still rings)")
        }
    }

    fun cancelSunrise(ctx: Context, alarmId: Long) {
        try { nm(ctx).cancel(TAG_SUNRISE, alarmId.toInt()) } catch (t: Throwable) { }
    }

    /** Posted notifications under [tag]: alarm id -> the instant they were posted for (EXTRA_AT; 0 = unknown). */
    fun posted(ctx: Context, tag: String): Map<Long, Long> = try {
        nm(ctx).activeNotifications.filter { it.tag == tag }
            .associate { it.id.toLong() to (it.notification?.extras?.getLong(EXTRA_AT, 0L) ?: 0L) }
    } catch (t: Throwable) { emptyMap() }

    /** 3-s chime on the alarm stream at the alarm's own volume (0 = silent) + one vibration if the alarm vibrates.
     *  Never while an alarm is ringing. R5c N-4: always the same short soft built-in sound ([CHIME_SOUND], cut at
     *  CHIME_MS = 3 s), never the alarm's own ringtone — the prompt must not sound like the alarm itself. */
    private fun chime(ctx: Context, a: Alarm) {
        if (Ringer.isRinging(ctx)) return
        if (a.volume > 0) holdUntil = System.currentTimeMillis() + CHIME_MS + 300   // set now: AlarmReceiver reads it before main.post runs
        main.post {
            try {
                stopChime()
                if (a.volume > 0) {
                    val p = AlarmPlayer(ctx.applicationContext ?: ctx)
                    p.start(CHIME_SOUND, a.volume, 0)
                    chime = p
                    main.postDelayed({ stopChime() }, CHIME_MS)
                }
                if (a.vibrate) AlarmVibe.once(ctx, a.vibrationPattern)
            } catch (t: Throwable) { Log.w(TAG, "still-up chime failed: ${t.javaClass.simpleName}") }
        }
    }

    fun stopChime() {
        chime?.let { try { it.stop() } catch (t: Throwable) { } }
        chime = null
    }
}
