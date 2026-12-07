package com.lulabs.wakelu.clocks.rt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.ui.timer.DurationWords
import com.lulabs.wakelu.clocks.ui.timer.Units

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): every timer / stopwatch notification.
 * Channels (silent on the channel except clocks_timer_missed; the ring sound is TimerRingService's):
 *  - clocks_timers (LOW) "Running timers": one ongoing card per timer (<= 3 soonest: running by time left, then
 *    paused) + a plain "N more" note. Running = Chronometer count-down to the due wall time (ticks itself, never a
 *    drifting text); paused = static remaining + "Paused" chip. Android 16 Live Updates (D-T2): on API 36+ every post
 *    carries "android.requestPromotedOngoing" (whatever canPostPromotedNotifications says), plain style, a title,
 *    not colorized, no custom views, no group / group summary. A swiped card (delete intent) stays away until the
 *    user's next change to that timer (RtSide.hidden).
 *  - clocks_timer_done (HIGH, bypass DND, public on the lock screen): the one "Time's up" notification (FGS of
 *    TimerRingService), full-screen intent -> TimerRingActivity when allowed (RESEARCH Q4: canUseFullScreenIntent()
 *    false -> a persistent heads-up with Stop / +1 min and an "Allow full screen" action).
 *  - clocks_stopwatch (LOW): the running / paused stopwatch (Chronometer count-up based on the anchor).
 *  - clocks_timer_missed (DEFAULT): "Missed timer" after the ring deadline. D-T3b (fix lane F1) changed it IN PLACE
 *    (it never shipped): default notification sound + one short vibration on the channel, so a timer that ended
 *    missed WITHOUT ever being audible alerts once; every other post on it is silenced ([GROUP_SILENT] child with
 *    GROUP_ALERT_SUMMARY: a timer the user heard and left, the store-error note, anything while an alarm rings). NOTE: a device that ran a 0.4 dev build keeps the
 *    old silent channel settings (Android never lets an app change them) — test on a fresh install.
 *  - Never-silent fallback (R1-S1): the Time's up notification posted without a service goes on base's
 *    Notifs.CH_BACKUP ("ringing_backup", bundled tone, USAGE_ALARM) with FLAG_INSISTENT when no alarm rings.
 *  - While an alarm rings (D-T3b / R1-S2) the Time's up notification is built on clocks_timers (LOW: no heads-up,
 *    no full-screen intent) and re-posted on clocks_timer_done with its full-screen intent when the queue empties.
 *  - Store error (R1-N4): "Couldn't save your timers" (NID_STORE_ERROR 4207, tag clocks_a:store) on
 *    clocks_timer_missed, silent; cancelled by the next good write (F9 / R1b N-6: also after a process death).
 *  - Read error (FX4, REL-S1): "Couldn't read your timers" (NID_READ_ERROR 4208, tag clocks_a:read) on
 *    clocks_timer_missed, silent, auto-cancel; posted by ClocksStore.load when the newest copy couldn't be read (a
 *    write never clears it: the lost change stays lost until the user looks).
 *  - F9 (R1b S-C): the never-heard missed alert is always a NEW post (older card of the timer cancelled first, no
 *    onlyAlertOnce). F9 (QA04b-3): while the ring screen is open the Time's up card is on clocks_timers (LOW).
 * Request codes: RtCodes.rc(op); per-timer PendingIntents differ by their data URI wakelu-timer:<id>.
 */
object ClocksNotifs {
    private const val TAG = "Wakelu"
    const val CH_TIMERS = RtCodes.CH_TIMERS
    const val CH_DONE = RtCodes.CH_DONE
    const val CH_STOPWATCH = RtCodes.CH_STOPWATCH
    const val CH_MISSED = RtCodes.CH_MISSED
    /** Tag of the heads-up posted when the ring service could not start (same id as the FGS notification, tagged). */
    const val TAG_RING_FALLBACK = RtCodes.TAG_RING_FALLBACK
    private const val EXTRA_PROMOTED = "android.requestPromotedOngoing"
    private const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun createChannels(ctx: Context) {
        try {
            val timers = NotificationChannel(CH_TIMERS, ctx.getString(R.string.clocks_a_ch_timers), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.clocks_a_ch_timers_desc)
                setSound(null, null); enableVibration(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val done = NotificationChannel(CH_DONE, ctx.getString(R.string.clocks_a_ch_done), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.clocks_a_ch_done_desc)
                setSound(null, null); enableVibration(false); setBypassDnd(true); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val sw = NotificationChannel(CH_STOPWATCH, ctx.getString(R.string.clocks_a_ch_stopwatch), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.clocks_a_ch_stopwatch_desc)
                setSound(null, null); enableVibration(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val missed = NotificationChannel(CH_MISSED, ctx.getString(R.string.clocks_a_ch_missed), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.clocks_a_ch_missed_desc)
                // D-T3b: the channel's default notification sound (not set = Settings.System.DEFAULT_NOTIFICATION_URI)
                // + ONE short vibration; only a never-heard missed timer posts without silence() (GROUP_SILENT).
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 400L)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm(ctx).createNotificationChannels(listOf(timers, done, sw, missed))
        } catch (e: Exception) {
            Log.e(TAG, "clocks createChannels failed: ${e.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------------------------------------------ text helpers

    /**
     * The timer's display name: its own name, else its length the way the Timer tab's list names it ("10 sec",
     * "1 h 30 min" / 「10 秒」) — P2-N2: one auto-name in the list, notifications, the ring screen and toasts
     * (was "0:10 timer" here).
     */
    fun nameOf(ctx: Context, name: String, lengthMs: Long): String =
        if (name.isNotBlank()) name else DurationWords.short(lengthMs, listUnits(ctx))

    /** The units the Timer tab's list uses for an unnamed timer (TimerActivity.units). */
    private fun listUnits(ctx: Context) = Units(ctx.getString(R.string.clocks_u1_word_h), ctx.getString(R.string.clocks_u1_unit_m),
        ctx.getString(R.string.clocks_u1_unit_s))

    /** A duration for TalkBack ("1 hour 5 minutes" / 「1 小時 5 分鐘」), whole seconds rounded up. */
    fun spoken(ctx: Context, ms: Long, roundUp: Boolean = true): String {
        val p = DurationFormat.parts(ms, roundUp)
        val r = ctx.resources
        val out = ArrayList<String>()
        if (p.h > 0) out += r.getQuantityString(R.plurals.clocks_a_hours, p.h.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), p.h)
        if (p.m > 0) out += r.getQuantityString(R.plurals.clocks_a_minutes, p.m, p.m)
        if (p.s > 0 || out.isEmpty()) out += r.getQuantityString(R.plurals.clocks_a_seconds, p.s, p.s)
        return out.joinToString(" ")
    }

    /** The name TalkBack reads for a timer (spoken length instead of "5:00" for an untitled one). */
    fun spokenName(ctx: Context, name: String, lengthMs: Long): String =
        if (name.isNotBlank()) name else ctx.getString(R.string.clocks_a_timer_untitled, spoken(ctx, lengthMs))

    private fun icon(ctx: Context) = Icon.createWithResource(ctx, R.drawable.ic_clocks_a_stat_timer)

    // ------------------------------------------------------------------------------------------------ intents

    private fun opPi(ctx: Context, op: Int, timerId: String?): PendingIntent {
        val i = Intent(ctx, TimerActionReceiver::class.java).setAction(RtCodes.ACTION_OP).putExtra(RtCodes.EXTRA_OP, op)
        if (timerId != null) i.data = Uri.parse(RtCodes.timerUri(timerId))
        return PendingIntent.getBroadcast(ctx, RtCodes.rc(op), i, PI_FLAGS)
    }

    private fun activityPi(ctx: Context, op: Int, i: Intent): PendingIntent =
        PendingIntent.getActivity(ctx, RtCodes.rc(op), i, PI_FLAGS)

    fun openTimersPi(ctx: Context): PendingIntent = activityPi(ctx, RtCodes.OP_OPEN_TIMERS, Clocks.timersIntent(ctx))

    fun ringScreenPi(ctx: Context): PendingIntent {
        val i = Intent(ctx, TimerRingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        return activityPi(ctx, RtCodes.OP_RING_SCREEN, i)
    }

    private fun action(ctx: Context, textRes: Int, pi: PendingIntent): Notification.Action =
        Notification.Action.Builder(icon(ctx), ctx.getString(textRes), pi).build()

    private fun promote(b: Notification.Builder, chip: String?) {
        if (Build.VERSION.SDK_INT >= 36) {
            b.extras.putBoolean(EXTRA_PROMOTED, true)       // always on 36+ (D-T2), not gated on canPost...
            if (chip != null) b.setShortCriticalText(chip)
        }
    }

    // ------------------------------------------------------------------------------------------------ running timers

    /** Post / update / cancel the running-timer cards, the "N more" note and the stopwatch card for [snap] at [now]. */
    fun refresh(ctx: Context, snap: RtSnap, now: Now) {
        try {
            val m = nm(ctx)
            val plan = TimerNotifPlanner.plan(snap.state, now, snap.side.hidden)
            val keep = HashSet<String>()
            for ((i, c) in plan.cards.withIndex()) {
                val tag = RtCodes.timerTag(c.id)
                keep += tag
                m.notify(tag, RtCodes.NID_TIMER, timerCard(ctx, c, TimerNotifPlanner.cardSortKey(i)))
            }
            if (plan.moreCount > 0) m.notify(RtCodes.TAG_MORE, RtCodes.NID_MORE, moreNote(ctx, plan.moreCount))
            else m.cancel(RtCodes.TAG_MORE, RtCodes.NID_MORE)
            // cancel cards for timers that stopped / were deleted / were swiped (found even after a process restart)
            for (sbn in m.activeNotifications) {
                val tag = sbn.tag ?: continue
                if (sbn.id == RtCodes.NID_TIMER && tag.startsWith(RtCodes.TAG_TIMER) && tag !in keep) m.cancel(tag, RtCodes.NID_TIMER)
            }
            val sw = TimerNotifPlanner.stopwatch(snap.state.stopwatch, now, snap.side.swHidden)
            if (sw != null) m.notify(RtCodes.TAG_STOPWATCH, RtCodes.NID_STOPWATCH, stopwatchCard(ctx, sw))
            else m.cancel(RtCodes.TAG_STOPWATCH, RtCodes.NID_STOPWATCH)
        } catch (t: Throwable) {
            Log.e(TAG, "clocks notifications refresh failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun timerCard(ctx: Context, c: TimerCard, sortKey: String): Notification {
        val b = Notification.Builder(ctx, CH_TIMERS)
            .setSortKey(sortKey)                                   // P2-N1: soonest first, above the "N more" note
            .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
            .setColor(ctx.getColor(R.color.ring_notif_accent))
            .setContentTitle(nameOf(ctx, c.name, c.lengthMs))
            .setCategory(Notification.CATEGORY_STOPWATCH)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setContentIntent(openTimersPi(ctx))
            .setDeleteIntent(opPi(ctx, RtCodes.OP_HIDE, c.id))
        val round = when {
            c.repeatTotal == 1 -> null
            c.repeatTotal == 0 -> ctx.getString(R.string.clocks_a_notif_round_endless, c.round)
            else -> ctx.getString(R.string.clocks_a_notif_round, c.round, c.repeatTotal)
        }
        if (c.chronometer) {
            b.setWhen(c.whenWall).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            if (round != null) b.setContentText(round)
            promote(b, null)
        } else {
            val text = ctx.getString(R.string.clocks_a_notif_paused, c.staticText)
            b.setShowWhen(false).setUsesChronometer(false).setContentText(if (round != null) "$text · $round" else text)
            promote(b, ctx.getString(R.string.clocks_a_paused_chip))
        }
        for (a in c.actions) when (a) {
            NAct.PAUSE -> b.addAction(action(ctx, R.string.clocks_a_action_pause, opPi(ctx, RtCodes.OP_PAUSE, c.id)))
            NAct.RESUME -> b.addAction(action(ctx, R.string.clocks_a_action_resume, opPi(ctx, RtCodes.OP_RESUME, c.id)))
            NAct.ADD_MINUTE -> b.addAction(action(ctx, R.string.clocks_a_action_add_minute, opPi(ctx, RtCodes.OP_ADD_MINUTE, c.id)))
            NAct.STOP -> b.addAction(action(ctx, R.string.clocks_a_action_stop, opPi(ctx, RtCodes.OP_STOP, c.id)))
            else -> {}
        }
        return b.build()
    }

    private fun moreNote(ctx: Context, n: Int): Notification =
        Notification.Builder(ctx, CH_TIMERS)
            .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
            .setColor(ctx.getColor(R.color.ring_notif_accent))
            .setSortKey(TimerNotifPlanner.MORE_SORT_KEY)          // P2-N1: after every card
            .setContentTitle(ctx.resources.getQuantityString(R.plurals.clocks_a_more_timers, n, n))
            .setContentText(ctx.getString(R.string.clocks_a_more_text))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setContentIntent(activityPi(ctx, RtCodes.OP_MORE_OPEN, Clocks.timersIntent(ctx)))
            .build()

    private fun stopwatchCard(ctx: Context, c: SwCard): Notification {
        val b = Notification.Builder(ctx, CH_STOPWATCH)
            .setSmallIcon(R.drawable.ic_clocks_a_stat_stopwatch)
            .setColor(ctx.getColor(R.color.ring_notif_accent))
            .setContentTitle(ctx.getString(R.string.clocks_a_stopwatch))
            .setCategory(Notification.CATEGORY_STOPWATCH)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setContentIntent(activityPi(ctx, RtCodes.OP_OPEN_STOPWATCH, Clocks.stopwatchIntent(ctx)))
            .setDeleteIntent(opPi(ctx, RtCodes.OP_SW_HIDE, null))
        val laps = if (c.laps > 0) ctx.resources.getQuantityString(R.plurals.clocks_a_laps, c.laps, c.laps) else null
        if (c.chronometer) {
            b.setWhen(c.whenWall).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(false)
            if (laps != null) b.setContentText(laps)
            promote(b, null)
        } else {
            val text = ctx.getString(R.string.clocks_a_sw_paused, c.staticText)
            b.setShowWhen(false).setUsesChronometer(false).setContentText(if (laps != null) "$text · $laps" else text)
            promote(b, ctx.getString(R.string.clocks_a_paused_chip))
        }
        for (a in c.actions) when (a) {
            NAct.SW_LAP -> b.addAction(action(ctx, R.string.clocks_a_action_lap, opPi(ctx, RtCodes.OP_SW_LAP, null)))
            NAct.SW_PAUSE -> b.addAction(action(ctx, R.string.clocks_a_action_pause, opPi(ctx, RtCodes.OP_SW_PAUSE, null)))
            NAct.SW_RESUME -> b.addAction(action(ctx, R.string.clocks_a_action_resume, opPi(ctx, RtCodes.OP_SW_RESUME, null)))
            NAct.SW_RESET -> b.addAction(action(ctx, R.string.clocks_a_action_reset, opPi(ctx, RtCodes.OP_SW_RESET, null)))
            else -> {}
        }
        return b.build()
    }

    // ------------------------------------------------------------------------------------------------ ringing

    /** The one "Time's up" notification for every ringing timer (head's name, "+N more"); how it is posted =
     *  [RingPosts.ring] (pure, JVM-tested). [onScreen] = the ring screen is open: F9 / QA04b-3: built on the LOW
     *  clocks_timers channel, no full-screen intent, alert once, so the update takes down the heads-up the first post
     *  showed over the screen. [RingDecision.alarmRinging] (D-T3b / R1-S2): the timer must not cover the alarm: LOW
     *  channel (no heads-up), no full-screen intent, alert once. [backup] (R1-S1 fallback): on base's
     *  Notifs.CH_BACKUP with FLAG_INSISTENT (ignored while an alarm rings). */
    fun ringing(ctx: Context, snap: RtSnap, now: Now, d: RingDecision, onScreen: Boolean, backup: Boolean = false): Notification {
        val head = d.headId?.let { snap.state.timer(it) }
        val title = if (head != null) nameOf(ctx, head.name, head.lengthMs) else ctx.getString(R.string.clocks_a_timer)
        val more = RingPlan.moreCount(d)
        val text = if (more > 0) ctx.getString(R.string.clocks_a_times_up_more, more) else ctx.getString(R.string.clocks_a_times_up)
        val full = ringScreenPi(ctx)
        val fsiOk = Clocks.fullScreenAllowed(ctx)
        val plan = RingPosts.ring(d.alarmRinging, onScreen, backup, fsiOk)
        val channel = when (plan.channel) {
            RingChannel.TIMERS_LOW -> CH_TIMERS
            RingChannel.BACKUP -> com.lulabs.wakelu.alarm.Notifs.CH_BACKUP
            RingChannel.DONE -> CH_DONE
        }
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
            .setColor(ctx.getColor(R.color.ring_notif_accent))
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setLocalOnly(true)
            .setContentIntent(full)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        // overtime counts by itself from the due moment (no drifting text). 1.0 P2-N4: a count-DOWN chronometer past its
        // base shows the overtime with a minus ("−00:04", the platform's negative_duration), like the ring screen's "−0:04"
        // (it used to count up as a bare "00:04")
        val due = head?.let { dueWallOf(it, now) }
        if (due != null) b.setWhen(due).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        else b.setShowWhen(false)
        if (plan.onlyAlertOnce) b.setOnlyAlertOnce(true)
        if (plan.fullScreen) b.setFullScreenIntent(full, true)
        if (head != null) {
            b.addAction(action(ctx, R.string.clocks_a_action_stop, opPi(ctx, RtCodes.OP_STOP, head.id)))
            b.addAction(action(ctx, R.string.clocks_a_action_add_minute, opPi(ctx, RtCodes.OP_ADD_MINUTE_HEAD, head.id)))
        }
        if (more > 0) b.addAction(action(ctx, R.string.clocks_a_action_stop_all, opPi(ctx, RtCodes.OP_DISMISS_ALL, null)))
        else if (plan.fsiSettingsAction) b.addAction(action(ctx, R.string.clocks_a_action_allow_full_screen,
            activityPi(ctx, RtCodes.OP_FSI_SETTINGS, Clocks.fullScreenSettingsIntent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))))
        val n = b.build()
        if (plan.insistent) n.flags = n.flags or Notification.FLAG_INSISTENT     // the system loops the backup tone
        return n
    }

    /** Wall time the ringing timer came due: now - overtime. */
    private fun dueWallOf(t: TimerItem, now: Now): Long? {
        val c = TimerEngine.current(t, now)
        if (c.phase != com.lulabs.wakelu.clocks.timer.TimerPhase.RINGING) return null
        return Clocksafe.sub(now.wallMs, TimerEngine.overtime(c, now))
    }

    fun ringingPlaceholder(ctx: Context): Notification =
        Notification.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
            .setColor(ctx.getColor(R.color.ring_notif_accent))
            .setContentTitle(ctx.getString(R.string.clocks_a_times_up))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setContentIntent(ringScreenPi(ctx))
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** The ring service could not start (R1-S1): post the Time's up notification without a service. [insistent] =
     *  RingFallback's plan: on base's backup channel with FLAG_INSISTENT (the channel is created first: base
     *  Notifs.createChannels is idempotent). Returns false when the post failed. */
    fun postRingFallback(ctx: Context, snap: RtSnap, now: Now, d: RingDecision, insistent: Boolean): Boolean {
        return try {
            if (insistent) com.lulabs.wakelu.alarm.Notifs.createChannels(ctx)
            nm(ctx).notify(TAG_RING_FALLBACK, RtCodes.NID_RING, ringing(ctx, snap, now, d, onScreen = false, backup = insistent))
            Log.w(TAG, "timer ring FALLBACK posted insistent=$insistent alarm=${d.alarmRinging} ringing=${d.ringing.size}")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "timer ring fallback notification failed: ${t.javaClass.simpleName}")
            false
        }
    }

    fun cancelRingFallback(ctx: Context) {
        try { nm(ctx).cancel(TAG_RING_FALLBACK, RtCodes.NID_RING) } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------------------------------------------ missed

    /** "Missed timer" for each timer whose ring deadline passed (its due time shown as a fixed timestamp). D-T3b:
     *  [unheard] = never audible ("couldn't ring" text); [alertId] = the one post that alerts (RingPlan.missedAlert:
     *  channel sound / one vibration; null while an alarm rings); every other post is silent. */
    fun postMissed(ctx: Context, items: List<TimerItem>, now: Now, alertId: String? = null, unheard: Set<String> = emptySet()) {
        for (t in items) {
            try {
                val due = dueWallOf(t, now)
                val name = nameOf(ctx, t.name, t.lengthMs)
                val text = if (t.id in unheard) ctx.getString(R.string.clocks_a_missed_text_unheard, name)
                           else ctx.getString(R.string.clocks_a_missed_text, name)
                // F9 (R1b S-C): RingPosts.missed — the never-heard alert cancels an older card of this timer first and
                // doesn't set onlyAlertOnce, so it is a NEW post that alerts; silent posts keep both
                val plan = RingPosts.missed(t.id, alertId)
                val loud = plan.loud
                if (plan.cancelFirst) try { nm(ctx).cancel(RtCodes.missedTag(t.id), RtCodes.NID_MISSED) } catch (e: Throwable) { }
                val b = Notification.Builder(ctx, CH_MISSED)
                    .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
                    .setColor(ctx.getColor(R.color.ring_notif_accent))
                    .setContentTitle(ctx.getString(R.string.clocks_a_missed_title))
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setCategory(Notification.CATEGORY_REMINDER)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setLocalOnly(true)
                    .setContentIntent(activityPi(ctx, RtCodes.OP_MISSED_OPEN, Clocks.timersIntent(ctx)))
                if (plan.onlyAlertOnce) b.setOnlyAlertOnce(true)
                if (plan.silent) silence(b)
                if (due != null) b.setWhen(due).setShowWhen(true) else b.setShowWhen(false)
                nm(ctx).notify(RtCodes.missedTag(t.id), RtCodes.NID_MISSED, b.build())
                if (loud) Log.w(TAG, "missed timer notification ALERTS (never heard) id=${t.id.take(8)}")
            } catch (e: Throwable) {
                Log.e(TAG, "missed timer notification failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Group of the posts on clocks_timer_missed that must not alert. The framework Notification.Builder has no
     *  setSilent (that is AndroidX's NotificationCompat, which does exactly this): a group child with
     *  GROUP_ALERT_SUMMARY never plays the channel's sound or vibration. No summary is posted; the cards still show. */
    const val GROUP_SILENT = "clocks_a:silent"

    private fun silence(b: Notification.Builder) {
        b.setGroup(GROUP_SILENT).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
    }

    // ------------------------------------------------------------------------------------------------ store error

    /** The store-error notice is up (StoreErrorPlan input). F9 (R1b N-6): null = unknown, the state of every new
     *  process — a notice posted by a process that died may still be in the shade, so the first good write that
     *  changed something cancels it (StoreErrorPlan.nextOrUnknown; the cancel is idempotent). */
    @Volatile var storeErrorShown: Boolean? = null
        private set

    /** R1-N4: the clocks file could not be written. Modeled on base Notifs.postStoreError (BigText, auto-cancel, opens
     *  the app), with timer wording and A1's own id: base's text ("Couldn't read your alarms") would be wrong here.
     *  Posted once per failure streak (in a new process: at its first failure; the same tag / id, so a re-post only
     *  updates a notice that is still up), silent. */
    fun postStoreError(ctx: Context) {
        try {
            createChannels(ctx)
            val text = ctx.getString(R.string.clocks_a_store_error_text)
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
                .setColor(ctx.getColor(R.color.ring_notif_accent))
                .setContentTitle(ctx.getString(R.string.clocks_a_store_error_title))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ERROR)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setContentIntent(activityPi(ctx, RtCodes.OP_MISSED_OPEN, Clocks.timersIntent(ctx)))
            silence(b)
            nm(ctx).notify(RtCodes.TAG_STORE_ERROR, RtCodes.NID_STORE_ERROR, b.build())
            storeErrorShown = true
            Log.e(TAG, "clocks store-error notification posted")
        } catch (t: Throwable) {
            Log.w(TAG, "clocks store-error notification failed: ${t.javaClass.simpleName}")
        }
    }

    /** A later write succeeded: the change is safe again (also the first changed good write of every process). */
    fun clearStoreError(ctx: Context) {
        storeErrorShown = false
        try { nm(ctx).cancel(RtCodes.TAG_STORE_ERROR, RtCodes.NID_STORE_ERROR) } catch (t: Throwable) { }
    }

    /** FX4 (REL-S1): clocks04.json couldn't be read at load (corrupt, or a read error twice) and the store fell back
     *  to the last good copy or to an empty state: a running timer may be gone. Like base Notifs.postStoreError
     *  ("Couldn't read your alarms") with timer wording; silent like every non-missed post on this channel. Never throws. */
    fun postReadError(ctx: Context) {
        try {
            createChannels(ctx)
            val text = ctx.getString(R.string.clocks_a_read_error_text)
            val b = Notification.Builder(ctx, CH_MISSED)
                .setSmallIcon(R.drawable.ic_clocks_a_stat_timer)
                .setColor(ctx.getColor(R.color.ring_notif_accent))
                .setContentTitle(ctx.getString(R.string.clocks_a_read_error_title))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ERROR)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setContentIntent(activityPi(ctx, RtCodes.OP_MISSED_OPEN, Clocks.timersIntent(ctx)))
            silence(b)
            nm(ctx).notify(RtCodes.TAG_READ_ERROR, RtCodes.NID_READ_ERROR, b.build())
            Log.e(TAG, "clocks read-error notification posted")
        } catch (t: Throwable) {
            Log.w(TAG, "clocks read-error notification failed: ${t.javaClass.simpleName}")
        }
    }
}
