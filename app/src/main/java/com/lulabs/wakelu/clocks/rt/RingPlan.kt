package com.lulabs.wakelu.clocks.rt

import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.TimerEngine
import com.lulabs.wakelu.clocks.timer.TimerEvent
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.timer.TimerPhase

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the ringing rules as plain data. PURE (JVM-tested).
 *  - D-T3b (fix lane F1; amends D-T3a): a due timer's ring is never silently lost. Its ring timeout
 *    (TimerEngine.DEFAULT_RING_TIMEOUT_MS = 5 min, SPEC §3) counts from when it could first be HEARD:
 *      audibleFrom = max(due, quietEnd, firstSeen)
 *    quietEnd = when the alarm queue was last seen empty again (RtSide.quiet, with bootCount; [RingPlan.quietEnd]);
 *    firstSeen = the first commit that saw it RINGING in this boot AND this process (RtSide.seen; [RingPlan.validMark]).
 *    While an alarm rings no timer times out. Hard cap (same bound as base alarm/RingService: ringMinutes + 30 min):
 *    a timer never STARTS sounding later than due + cap: once audibleFrom >= the cap, or the cap passes while an
 *    alarm still rings, it is missed at once. A timer that became audible before the cap keeps its full 5 min.
 *  - D-T3, the alarm owns the speaker: sound only while NO alarm rings. D-T3b / R1-S2: while an alarm rings a due timer
 *    never covers it either: no full-screen intent, no in-app ring screen ([RingDecision.fullScreen]).
 *  - The head (whose sound plays and whose name leads the notification) = the ringing timer that came due first
 *    (ties = list order).
 *  - The wake-up the scheduler arms = the earliest of the next round end (TimerEngine.nextDue) and the next ring
 *    deadline (only the cap while an alarm rings: the alarm-queue listener re-ticks when the queue empties), so a
 *    timeout or a cap still happens when the ring service was killed.
 *  - [RingFallback]: what to post when the ring service can't start (R1-S1, never silent).
 *  - [AlarmEdges] (fix lane F9, R1b S-A / S-B): which alarm-queue signals the runtime commits, so the queue's start AND
 *    empty edges are always recorded however the queue changed (service start, resolve, fallback, prune).
 *  - [RingPost] / [MissedPost] (F9: QA04b-3, R1b S-C): how the Time's up and Missed timer notifications are posted.
 */

/** What the ring rules need from outside the snapshot. Clocks reads it BEFORE the store lock (Ringer.isRinging and
 *  the alarm settings live in the base Store); pure value. */
data class RingCtx(
    /** An alarm is ringing (Ringer.isRinging: the base alarm queue is not empty). */
    val alarmRinging: Boolean = false,
    /** AppSettings.ringMinutes (the alarm's ring length; the timer cap is this + 30 min). */
    val ringMinutes: Int = DEFAULT_RING_MINUTES,
    /** elapsedRealtime when THIS process started (android.os.Process.getStartElapsedRealtime): a firstSeen mark from
     *  before it was made by a process that is gone (its sound died with it), so the timer is seen afresh. */
    val procStartElapsed: Long = Long.MIN_VALUE,
) {
    /** The hard cap after the due moment: ringMinutes (AppSettings' range 1..60) + 30 min. */
    val capMs: Long get() = (ringMinutes.coerceIn(1, 60) + 30) * 60_000L

    companion object {
        /** AppSettings().ringMinutes. */
        const val DEFAULT_RING_MINUTES = 10
        val NONE = RingCtx()
    }
}

data class RingDecision(
    /** RINGING timers inside their deadline, head first. */
    val ringing: List<String>,
    val headId: String?,
    /** Play the head's sound now (a head exists and no alarm rings). */
    val sound: Boolean,
    /** RINGING timers at / past their deadline (timeout or cap; list order). */
    val timedOut: List<String>,
    /** Elapsed-clock moment of the earliest deadline among [ringing], or null. */
    val nextTimeoutElapsed: Long?,
    /** An alarm is ringing (D-T3b / R1-S2: the timer must not cover it). */
    val alarmRinging: Boolean = false,
) {
    /** Full-screen intent + in-app ring screen allowed: something rings and no alarm does. */
    val fullScreen: Boolean get() = headId != null && !alarmRinging
}

/** One RINGING timer's D-T3b numbers at a moment (elapsed clock of the current boot). */
data class RingTiming(val id: String, val dueAt: Long, val audibleFrom: Long, val capAt: Long, val deadline: Long, val over: Long)

object RingPlan {
    /** [m] if it is a usable firstSeen mark at [now]: same boot, not in the future, made by this process. */
    fun validMark(m: RtMark?, now: Now, procStartElapsed: Long): RtMark? =
        if (m != null && m.bootId == now.bootId && m.elapsedMs <= now.elapsedMs && m.elapsedMs >= procStartElapsed) m else null

    /** quietEnd at [now]: the queue-empty edge not committed yet (alarmOn but no alarm now) = now; else the stored
     *  mark if it is from this boot and not in the future; else null (D-T3b test (e): a bootCount change voids it). */
    fun quietEnd(side: RtSide, now: Now, rc: RingCtx): Long? {
        if (side.alarmOn && !rc.alarmRinging) return now.elapsedMs
        val q = side.quiet ?: return null
        return if (q.bootId == now.bootId && q.elapsedMs <= now.elapsedMs) q.elapsedMs else null
    }

    /** D-T3b for one timer [t] that is RINGING at [now] (an unseen / stale firstSeen counts as seen now). */
    fun timing(t: TimerItem, side: RtSide, now: Now, rc: RingCtx, timeoutMs: Long = TimerEngine.DEFAULT_RING_TIMEOUT_MS): RingTiming {
        val over = TimerEngine.overtime(t, now)
        val dueAt = Clocksafe.sub(now.elapsedMs, over)
        val capAt = Clocksafe.add(dueAt, rc.capMs)
        val seen = validMark(side.seen[t.id], now, rc.procStartElapsed)?.elapsedMs ?: now.elapsedMs
        val quiet = quietEnd(side, now, rc) ?: Long.MIN_VALUE
        val from = maxOf(dueAt, maxOf(seen, quiet))
        val deadline = when {
            from >= capAt -> now.elapsedMs              // can't start sounding before the cap any more: missed now
            rc.alarmRinging -> capAt                    // no timeout while an alarm rings; the cap still holds
            else -> Clocksafe.add(from, timeoutMs)
        }
        return RingTiming(t.id, dueAt, from, capAt, deadline, over)
    }

    fun decide(snap: RtSnap, now: Now, rc: RingCtx, timeoutMs: Long = TimerEngine.DEFAULT_RING_TIMEOUT_MS): RingDecision {
        val inside = ArrayList<Pair<Int, RingTiming>>()
        val out = ArrayList<String>()
        snap.state.timers.forEachIndexed { i, raw ->
            val t = TimerEngine.current(raw, now)
            if (t.phase != TimerPhase.RINGING) return@forEachIndexed
            val g = timing(t, snap.side, now, rc, timeoutMs)
            if (now.elapsedMs >= g.deadline) out += t.id else inside += i to g
        }
        // came due first = the most overtime
        val sorted = inside.sortedWith(compareBy<Pair<Int, RingTiming>>({ -it.second.over }, { it.first })).map { it.second }
        val head = sorted.firstOrNull()
        val nextTo = sorted.minOfOrNull { it.deadline }
        return RingDecision(sorted.map { it.id }, head?.id, head != null && !rc.alarmRinging, out, nextTo, rc.alarmRinging)
    }

    /** The elapsed-clock moment the scheduler must wake at, or null = cancel (nothing runs or rings). */
    fun wakeAt(snap: RtSnap, now: Now, rc: RingCtx, timeoutMs: Long = TimerEngine.DEFAULT_RING_TIMEOUT_MS): Long? {
        val due = TimerEngine.nextDue(snap.state, now)?.atElapsedMs
        val to = decide(snap, now, rc, timeoutMs).let { d -> if (d.timedOut.isNotEmpty()) now.elapsedMs else d.nextTimeoutElapsed }
        return when {
            due == null -> to
            to == null -> due
            else -> minOf(due, to)
        }
    }

    /** What the events of one step ask for: [ring] = some timer went RINGING (final round); [beep] = only auto-repeat
     *  round ends (each beeps <= 5 s, SPEC §3) and no alarm rings and no timer is already sounding. */
    data class EventPlan(val ring: Boolean, val beep: Boolean, val beepId: String?)

    fun events(events: List<TimerEvent>, alarmRinging: Boolean, timerSounding: Boolean): EventPlan {
        val done = events.filterIsInstance<TimerEvent.Done>()
        val ring = done.any { it.final }
        val rounds = done.filter { !it.final }
        val beep = !ring && rounds.isNotEmpty() && !alarmRinging && !timerSounding
        return EventPlan(ring, beep, if (beep) rounds.first().id else null)
    }

    /** "+N more" count for the Time's up notification. */
    fun moreCount(d: RingDecision): Int = (d.ringing.size - 1).coerceAtLeast(0)

    /** D-T3b: which missed notification alerts (default sound / one vibration): the first of [missed] (list order) that
     *  was never audible ([unheard]); none while an alarm is ringing (it never competes with the alarm); at most one
     *  per commit. */
    fun missedAlert(missed: List<String>, unheard: Set<String>, alarmRinging: Boolean): String? =
        if (alarmRinging) null else missed.firstOrNull { it in unheard }

    /** What the ring service's posted notification shows; a different key = re-post. R1-S2: includes the alarm state
     *  (the quiet card while an alarm rings vs the full-screen card after). */
    fun ringKey(d: RingDecision, onScreen: Boolean, fullScreenAllowed: Boolean): String =
        d.ringing.joinToString(",") + "|" + onScreen + "|" + fullScreenAllowed + "|" + d.alarmRinging
}

/** R1-N4: the "Couldn't save your timers" notice: posted once per failure streak, cleared by the next good write. */
object StoreErrorPlan {
    enum class Act { POST, CLEAR, NONE }

    /** [shown] = the notice is up; [persistFailed] / [changed] = this commit's write failed / the state changed. */
    fun next(shown: Boolean, persistFailed: Boolean, changed: Boolean): Act = when {
        persistFailed -> if (shown) Act.NONE else Act.POST
        changed && shown -> Act.CLEAR
        else -> Act.NONE
    }

    /** F9 (R1b N-6): [shown] null = UNKNOWN, the state of every new process (a notice posted by a process that died may
     *  still be up). A failure posts (re-posting an existing notice is a silent update of the same tag / id); the first
     *  good write that changed something clears it (the cancel is idempotent), so a stale notice never outlives the next
     *  good write. A known [shown] = [next]. */
    fun nextOrUnknown(shown: Boolean?, persistFailed: Boolean, changed: Boolean): Act = when {
        shown != null -> next(shown, persistFailed, changed)
        persistFailed -> Act.POST
        changed -> Act.CLEAR
        else -> Act.NONE
    }
}

/**
 * FX4 (REL-S1): what ClocksStore.load does with what it could read of clocks04.json, its .tmp and its .bak.
 *  - Only a parse / decode failure (or a file too large to be ours) is CORRUPT: that main file is moved to .bad.
 *    A read error (IO_ERROR, after one retry) leaves the file where it is: it may be fine next time.
 *  - .tmp is used only when main is MISSING (a crash between the two renames; tmp is fsynced first and newest).
 *  - [Plan.notify]: the newest copy (main, or tmp when main is missing) could not be read and the store falls back to
 *    .bak or to an empty state, or it starts empty although a .bak exists -> the "couldn't read your timers" notice
 *    (base precedent: data/Store.load -> surface -> Notifs.postStoreError). A fresh install (nothing there) is quiet.
 */
object StoreReadPlan {
    enum class Read { MISSING, OK, CORRUPT, IO_ERROR }
    enum class From { MAIN, TMP, BAK, EMPTY }
    data class Plan(val from: From, val moveMainToBad: Boolean, val notify: Boolean)

    fun plan(main: Read, tmp: Read, bak: Read): Plan {
        if (main == Read.OK) return Plan(From.MAIN, moveMainToBad = false, notify = false)
        val move = main == Read.CORRUPT
        if (main == Read.MISSING && tmp == Read.OK) return Plan(From.TMP, moveMainToBad = false, notify = false)
        val newestLost = main == Read.CORRUPT || main == Read.IO_ERROR ||
            (main == Read.MISSING && (tmp == Read.CORRUPT || tmp == Read.IO_ERROR))
        if (bak == Read.OK) return Plan(From.BAK, move, notify = newestLost)
        return Plan(From.EMPTY, move, notify = newestLost || bak != Read.MISSING)
    }
}

/**
 * R1-S1 / D-T3b: the never-silent fallback when TimerRingService can't start or can't enter the foreground (e.g.
 * ForegroundServiceStartNotAllowedException), mirroring base's alarm fallback (alarm/Ringer.fallback):
 *  - no alarm ringing, volume > 0, the base backup channel can sound -> post on Notifs.CH_BACKUP ("ringing_backup",
 *    bundled tone, USAGE_ALARM) with FLAG_INSISTENT: the SYSTEM loops the tone until the user acts;
 *  - no alarm ringing, volume > 0, that channel can't sound -> the silent Time's up heads-up + the timer's own tone
 *    played directly for [RingFallback.DIRECT_MS] (as base's private Ringer.playDirect: 8 s);
 *  - volume 0 -> the silent Time's up heads-up (the user's choice), no tone;
 *  - an alarm is ringing -> a quiet card that never covers the alarm (no full-screen intent, no tone, no retry: the
 *    alarm-queue listener re-syncs when the queue empties).
 *  - Retry: while no alarm rings, the exact wake-up is also armed [RingFallback.RETRY_MS] later, so the start is
 *    retried from the exact-alarm broadcast (an FGS-start-exempt context), at most [RingFallback.MAX_RETRIES] times
 *    per ringing episode (the count resets when the service starts or nothing rings): never a tight loop.
 */
data class FallbackPlan(
    /** Post on the base backup channel with FLAG_INSISTENT (else on clocks_timer_done, or quiet while an alarm rings). */
    val insistent: Boolean,
    /** Play the timer's tone directly for this long (0 = no). */
    val directMs: Long,
    /** May carry the full-screen intent. */
    val fullScreen: Boolean,
    /** Also arm the exact wake-up at now + this (null = no retry). */
    val retryInMs: Long?,
)

object RingFallback {
    const val DIRECT_MS = 8_000L
    const val RETRY_MS = 1_000L
    const val MAX_RETRIES = 3

    /** [failures] = failed starts in this ringing episode, INCLUDING the one being handled (>= 1). */
    fun plan(alarmRinging: Boolean, volume: Int, backupCanSound: Boolean, failures: Int): FallbackPlan {
        if (alarmRinging) return FallbackPlan(insistent = false, directMs = 0L, fullScreen = false, retryInMs = null)
        val sound = volume > 0
        return FallbackPlan(
            insistent = sound && backupCanSound,
            directMs = if (sound && !backupCanSound) DIRECT_MS else 0L,
            fullScreen = true,
            retryInMs = if (failures in 1..MAX_RETRIES) RETRY_MS else null,
        )
    }

    /** The wake-up to arm: [base] (RingPlan.wakeAt) or a pending retry moment, whichever is first; a retry moment
     *  that is not in the future is dropped. */
    fun wakeWithRetry(base: Long?, retryAt: Long?, nowElapsed: Long): Long? {
        val r = if (retryAt != null && retryAt > nowElapsed) retryAt else null
        return when {
            r == null -> base
            base == null -> r
            else -> minOf(base, r)
        }
    }
}

/**
 * Fix lane F9 (R1b S-A / S-B): the alarm-queue signals Clocks receives and which of them commit (RtOps.refresh with the
 * current ring context, then TimerRing.sync). The commit records the edge in RtSide.alarmOn / quiet (D-T3b quietEnd)
 * and puts the timer's sound / card / screen back in step with the queue.
 *  - [Signal.STARTED]: base RingService.startHead -> TimerRing.onAlarmStarted (the anchored hook) -> POSTED to the main
 *    thread, so the commit's file write never delays the alarm's own sound start. Always commits (S-A: before F9 the
 *    start edge was never committed, so a heard timer whose alarm ended before its old deadline lost the 5 min D-T3b
 *    gives it from the quiet end).
 *  - [Signal.RINGER]: base Ringer listeners (Ringer.resolve and Ringer.fallback only). Always commits (as before F9).
 *  - [Signal.REPO]: AlarmRepo listeners = RepoOps.notifyChanged, posted on main after EVERY alarm mutation (incl. the
 *    queue prune in RepoOps.mutate: switching off / deleting / group-off of the ringing alarm, the Alarms widget switch,
 *    a Link change, a restore), after AlarmReceiver.onRing, SystemEventReceiver, resolve and fallback. S-B: the queue
 *    can empty there without any Ringer listener. Gated by [stale] so ordinary alarm edits stay cheap: it commits only
 *    when a timer is RINGING and the persisted alarm mark (RtSide.alarmOn, written by every commit that sees a RINGING
 *    timer) disagrees with the queue, i.e. "an alarm is ringing" REALLY changed since the runtime last looked. A commit
 *    makes the mark match, so a clocks commit can never re-trigger itself (no loop).
 *  - [Signal.RECHECK]: Clocks' own after-steps found the queue changed between the commit's ring-context read (outside
 *    the clocks lock) and the commit, so the marks it just wrote may be behind: posted re-check, gated like [REPO].
 */
object AlarmEdges {
    enum class Signal { STARTED, RINGER, REPO, RECHECK }

    /** The persisted alarm state is behind the queue: some timer is RINGING at [now] and RtSide.alarmOn != [alarmRinging].
     *  No ringing timer = nothing to record (marks are kept only while a timer rings). */
    fun stale(snap: RtSnap, now: Now, alarmRinging: Boolean): Boolean =
        snap.side.alarmOn != alarmRinging &&
            snap.state.timers.any { TimerEngine.current(it, now).phase == TimerPhase.RINGING }

    /** Does [signal] commit? [stale] = [AlarmEdges.stale] at the moment the signal is handled. */
    fun commits(signal: Signal, stale: Boolean): Boolean = when (signal) {
        Signal.STARTED, Signal.RINGER -> true
        Signal.REPO, Signal.RECHECK -> stale
    }
}

/** F9 (R1b N-5): the timer ring screen steps aside while an alarm rings (it must never cover the alarm's ring screen;
 *  the timer re-alerts on the queue-empty edge). [visible] = started (onStart..onStop): bring the alarm's ring screen
 *  to the front, then close; not visible (behind the alarm's screen) = just close. */
object RingScreen {
    enum class Act { STAY, FINISH, FINISH_OPEN_ALARM }

    fun stepAside(alarmRinging: Boolean, visible: Boolean): Act = when {
        !alarmRinging -> Act.STAY
        visible -> Act.FINISH_OPEN_ALARM
        else -> Act.FINISH
    }
}

/** The Time's up notification's channel: LOW clocks_timers (no heads-up), base backup (insistent), or clocks_timer_done. */
enum class RingChannel { TIMERS_LOW, BACKUP, DONE }

/** How the Time's up notification is posted (ClocksNotifs.ringing). */
data class RingPost(
    val channel: RingChannel,
    /** Carries the full-screen intent (TimerRingActivity). */
    val fullScreen: Boolean,
    /** setOnlyAlertOnce: an update doesn't alert again. */
    val onlyAlertOnce: Boolean,
    /** FLAG_INSISTENT (the system loops the backup channel's tone). */
    val insistent: Boolean,
    /** The "Allow full screen" action (API 34+, permission revoked, no other action in its place). */
    val fsiSettingsAction: Boolean,
)

/** One "Missed timer" card: [loud] = the never-heard alert (RingPlan.missedAlert). */
data class MissedPost(
    val loud: Boolean,
    /** Cancel an older card of the same timer (same tag / id) before posting, so the post is NEW and alerts. */
    val cancelFirst: Boolean,
    /** setOnlyAlertOnce on the post. */
    val onlyAlertOnce: Boolean,
    /** Silenced (GROUP_SILENT child with GROUP_ALERT_SUMMARY). */
    val silent: Boolean,
)

object RingPosts {
    /**
     * The Time's up post. [alarmRinging] (D-T3b / R1-S2): LOW channel, no full-screen intent, alert once — never covers
     * the alarm. [backup] (R1-S1, no alarm): base backup channel + FLAG_INSISTENT + full-screen intent. [onScreen] (the
     * ring screen is visible): F9 / QA04b-3: also the LOW channel, no full-screen intent, alert once. Before F9 it
     * stayed on the HIGH channel with onlyAlertOnce, and SystemUI keeps a heads-up showing as long as an update is still
     * heads-up-eligible (HIGH): the heads-up sat over the ring screen's title. An update to a LOW post is no longer
     * eligible, so SystemUI takes the showing heads-up down. Otherwise: clocks_timer_done (HIGH) + full-screen intent
     * when allowed, else the "Allow full screen" action. (The backup post is never made on screen: postRingFallback
     * passes onScreen = false.)
     */
    fun ring(alarmRinging: Boolean, onScreen: Boolean, backup: Boolean, fsiAllowed: Boolean): RingPost {
        val insistent = backup && !alarmRinging
        val channel = when {
            alarmRinging -> RingChannel.TIMERS_LOW
            insistent -> RingChannel.BACKUP
            onScreen -> RingChannel.TIMERS_LOW
            else -> RingChannel.DONE
        }
        val quiet = alarmRinging || onScreen
        return RingPost(
            channel = channel,
            fullScreen = !quiet && fsiAllowed,
            onlyAlertOnce = quiet,
            insistent = insistent,
            fsiSettingsAction = !quiet && !fsiAllowed,
        )
    }

    /** F9 (R1b S-C): the one never-heard alert can't be swallowed. The loud post cancels any older card of the same timer
     *  first (saved timers keep their ids, and an earlier silent card may still be in the shade) and doesn't set
     *  onlyAlertOnce, so it is always a NEW, alerting notification. Silent posts keep onlyAlertOnce and GROUP_SILENT. */
    fun missed(id: String, alertId: String?): MissedPost {
        val loud = id == alertId
        return MissedPost(loud = loud, cancelFirst = loud, onlyAlertOnce = !loud, silent = !loud)
    }
}
