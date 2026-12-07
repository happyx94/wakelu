package com.lulabs.wakelu.clocks.bed

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.AlarmScheduler
import com.lulabs.wakelu.alarm.Notifs
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.ZoneId

/*
 * Wakelu 0.4 "Clocks" (lane X): the Bedtime reminder, Android side. Spec: DECISIONS.md D-X1.
 *
 * [arm] is called by AlarmScheduler.rearmLocked right after X02Arm.arm, with the SAME `next` snapshot, so every
 * alarm change, boot, time / zone change and day roll re-plans it. It arms at most ONE inexact, NON-wakeup
 * AlarmManager.RTC setWindow alarm (no exact-alarm permission, never wakes the phone: if the phone is asleep the
 * reminder simply waits until it is next used, and BedtimePlan's remind-now rule posts it then, up to bedtime + 30
 * min). Since API 31 the system clips windows under 10 min to 10 min; GRACE (30 min) covers that.
 * It never rings and never changes an alarm: it posts one notification per ring on its own DEFAULT channel.
 *
 * PendingIntent request codes (audit in record.md): 0x0BED0006 / 0x0BED000E / 0x0BED0016. Low 3 bits = 6
 * (WidgetIntents.rc uses op 1..5, broadcasts 0), below 1 shl 30 (Notifs.alarmPiCode always sets bit 30), far from the
 * fixed codes 1-7, 10-13, 20-25, 7300 and Link's 100000+ counter; and each targets this lane's own component / action.
 */
object Bedtime {
    private const val TAG = "Wakelu"
    const val CHANNEL = "clocks_bedtime"
    const val ACTION_FIRE = "com.lulabs.wakelu.clocks.bed.FIRE"
    const val ACTION_NOT_TONIGHT = "com.lulabs.wakelu.clocks.bed.NOT_TONIGHT"
    const val EXTRA_KEY = "com.lulabs.wakelu.clocks.bed.extra.RING_KEY"
    const val NOTIF_TAG = "clocks_bedtime"
    const val NOTIF_ID = 0x0BED
    const val RC_FIRE = 0x0BED0006
    const val RC_NOT_TONIGHT = 0x0BED000E
    const val RC_OPEN = 0x0BED0016
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private val lock = Any()

    /** Only the MAIN ring of a real (non-test) alarm gets a bedtime. */
    fun eligible(next: Pair<Alarm, Ring>?): Boolean =
        next != null && !next.first.isTest && next.second.kind == RingKind.MAIN

    fun keyOf(next: Pair<Alarm, Ring>?): String? = next?.let { ActiveRing.keyOf(it.second) }

    fun planFor(p: BedtimePrefs.Values, next: Pair<Alarm, Ring>?, now: Long, zone: ZoneId): BedtimePlan.Plan =
        BedtimePlan.plan(next?.second?.at, keyOf(next), eligible(next), now, zone, p.goalMin, p.leadMin, p.dismissedKey, p.enabled)

    /** Re-plan from the store (the single source of truth) through THE re-arm path. */
    fun refresh(ctx: Context, why: String) = AlarmScheduler.rearm(ctx, "bedtime $why")

    /** Called from AlarmScheduler.rearmLocked (inside its lock, never under Store.lock). Never throws. */
    fun arm(ctx: Context, m: AlarmManager, d: StoreData, next: Pair<Alarm, Ring>?, now: Long, zone: ZoneId) {
        try {
            synchronized(lock) { armLocked(ctx.applicationContext ?: ctx, m, d, next, now, zone) }
        } catch (t: Throwable) {
            Log.e(TAG, "bedtime arm failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun armLocked(app: Context, m: AlarmManager, d: StoreData, next: Pair<Alarm, Ring>?, now: Long, zone: ZoneId) {
        val p = BedtimePrefs.read(app)
        val key = keyOf(next)
        val el = eligible(next)
        val plan = planFor(p, next, now, zone)
        // A posted reminder must never stray: gone as soon as the ring it was posted for is no longer next, gone or
        // changed. fix1 R1-N5: a test / snooze / repeat / wake-up-check ring coming first no longer removes it while its
        // MAIN ring is still pending (looked up only in that case: one engine call per alarm, rare).
        val postedAt = if (!el && p.enabled && p.lastPostedKey != null) postedPendingAt(d, p.lastPostedKey, zone) else null
        if (!BedtimePlan.keepPosted(p.enabled, el, key, next?.second?.at, p.lastPostedKey, p.dismissedKey, now, postedAt)) {
            cancelShown(app)
        }
        val pi = firePi(app)
        if (next != null && plan is BedtimePlan.Plan.At && BedtimePlan.postNow(plan, p.lastPostedKey, now)) {
            m.cancel(pi)
            post(app, plan, next.first, now, zone)
            Log.i(TAG, "bedtime posted ring=${plan.ringKey} catchUp=${plan.catchUp}")
            return
        }
        val at = BedtimePlan.armAt(plan, p.lastPostedKey, now)
        if (at == null) {
            m.cancel(pi)
        } else {
            // Inexact + NON-wakeup: no SCHEDULE_EXACT_ALARM, no wakeups; delivered in [at, at + window].
            m.setWindow(AlarmManager.RTC, at, BedtimePlan.WINDOW_MS, pi)
        }
        Log.i(TAG, "bedtime plan=" + when (plan) {
            is BedtimePlan.Plan.None -> plan.reason.name
            is BedtimePlan.Plan.At -> if (at != null) "armed ${Instant.ofEpochMilli(at)}" else "posted-already"
        })
    }

    /** fix1 R1-N5: [BedtimePlan.postedPendingAt] over every non-test alarm's pending ring (guarded engine calls). */
    private fun postedPendingAt(d: StoreData, postedKey: String, zone: ZoneId): Long? {
        val pending = d.alarms.filter { !it.isTest }.mapNotNull { a ->
            AlarmScheduler.pendingSafe(d, a, zone)?.let { r -> BedtimePlan.Pending(ActiveRing.keyOf(r), r.at, r.kind == RingKind.MAIN, a.isTest) }
        }
        return BedtimePlan.postedPendingAt(postedKey, pending)
    }

    // ---------------------------------------------------------------- notification

    fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    /** Create (or re-localize) the channel. DEFAULT importance, the system's default sound, no full-screen. */
    fun ensureChannel(ctx: Context) {
        try {
            val ch = NotificationChannel(CHANNEL, ctx.getString(R.string.clocks_x_ch_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.clocks_x_ch_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm(ctx).createNotificationChannel(ch)
        } catch (t: Throwable) {
            Log.w(TAG, "bedtime channel failed: ${t.javaClass.simpleName}")
        }
    }

    fun cancelShown(ctx: Context) {
        try { nm(ctx).cancel(NOTIF_TAG, NOTIF_ID) } catch (t: Throwable) { }
    }

    private fun post(app: Context, plan: BedtimePlan.Plan.At, alarm: Alarm, now: Long, zone: ZoneId) {
        // Mark first: whatever happens below, this ring never gets a second reminder (no re-post loop).
        BedtimePrefs.setPosted(app, plan.ringKey)
        try {
            ensureChannel(app)
            val left = BedtimePlan.minutesLeft(plan.bedtimeMs, now)
            val alarmTime = Fmt.timeFull(app, plan.ringAtMs, zone)
            val goal = ((plan.ringAtMs - plan.bedtimeMs) / BedtimePlan.MINUTE).toInt()
            val late = now >= plan.bedtimeMs + BedtimePlan.MINUTE
            val text0 = if (!late) app.getString(R.string.clocks_x_n_text, goalLabel(app, goal), alarmTime)
                else app.getString(R.string.clocks_x_n_text_late, alarmTime, Fmt.until(app, plan.ringAtMs - now))
            val label = alarm.label.trim()
            val text = if (label.isEmpty()) text0 else app.getString(R.string.clocks_x_n_label, text0, label)
            val b = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_clocks_x_moon)
                .setColor(Notifs.accent(app))
                .setContentTitle(title(app, left))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setSubText(app.getString(R.string.clocks_x_n_sub, Fmt.timeFull(app, plan.bedtimeMs, zone)))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setWhen(now)
                .setContentIntent(openPi(app, alarm.id))
                .addAction(Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_clocks_x_moon),
                    app.getString(R.string.clocks_x_n_not_tonight), notTonightPi(app, plan.ringKey)).build())
            val timeout = plan.ringAtMs - now
            if (timeout > 0) b.setTimeoutAfter(timeout)   // never outlives the ring it is about
            nm(app).notify(NOTIF_TAG, NOTIF_ID, b.build())
        } catch (t: Throwable) {
            Log.w(TAG, "bedtime notification failed: ${t.javaClass.simpleName}")
        }
    }

    /** "Bedtime in 15 min" / "Bedtime in 1 h" / "Bedtime in 1 h 5 min"; 0 = "Time for bed". */
    fun title(ctx: Context, minutesLeft: Int): String = when {
        minutesLeft <= 0 -> ctx.getString(R.string.clocks_x_n_now)
        minutesLeft < 60 -> ctx.getString(R.string.clocks_x_n_in_m, minutesLeft)
        minutesLeft % 60 == 0 -> ctx.getString(R.string.clocks_x_n_in_h, minutesLeft / 60)
        else -> ctx.getString(R.string.clocks_x_n_in_hm, minutesLeft / 60, minutesLeft % 60)
    }

    /** "8 hours" / "7 h 30 min" (zh: 「8 小時」/「7 小時 30 分鐘」). */
    fun goalLabel(ctx: Context, goalMin: Int): String {
        val h = goalMin / 60; val m = goalMin % 60
        return if (m == 0) ctx.resources.getQuantityString(R.plurals.clocks_x_hours, h, h)
        else ctx.getString(R.string.clocks_x_hm, h, m)
    }

    /** "At bedtime" / "15 minutes before" / "1 hour before". */
    fun leadLabel(ctx: Context, leadMin: Int): String = when {
        leadMin <= 0 -> ctx.getString(R.string.clocks_x_lead_bedtime)
        leadMin % 60 == 0 -> ctx.getString(R.string.clocks_x_lead_before,
            ctx.resources.getQuantityString(R.plurals.clocks_x_hours, leadMin / 60, leadMin / 60))
        else -> ctx.getString(R.string.clocks_x_lead_before, ctx.resources.getQuantityString(R.plurals.clocks_x_minutes, leadMin, leadMin))
    }

    /** Settings "More" row sub-line: "On · 8 hours" / "Off". */
    fun settingsSub(ctx: Context): String {
        val p = BedtimePrefs.read(ctx)
        return if (p.enabled) ctx.getString(R.string.clocks_x_set_on, goalLabel(ctx, p.goalMin))
        else ctx.getString(R.string.clocks_x_off)
    }

    // ---------------------------------------------------------------- PendingIntents (own component, own actions)

    private fun firePi(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, RC_FIRE, Intent(ctx, BedtimeReceiver::class.java).setAction(ACTION_FIRE), FLAGS)

    private fun notTonightPi(ctx: Context, key: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, RC_NOT_TONIGHT,
            Intent(ctx, BedtimeReceiver::class.java).setAction(ACTION_NOT_TONIGHT).putExtra(EXTRA_KEY, key), FLAGS)

    private fun openPi(ctx: Context, alarmId: Long): PendingIntent =
        PendingIntent.getActivity(ctx, RC_OPEN, Nav.main(ctx, alarmId), FLAGS)
}
