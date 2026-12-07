package com.lulabs.wakelu.clocks.timer

/*
 * Wakelu 0.4 "Clocks" (lane E1): the time base shared by timers and the stopwatch (SPEC §2). PURE KOTLIN — no
 * android.*, no org.json (tools/clocks_test.sh refuses them).
 *
 * Why two clocks: SystemClock.elapsedRealtime() never jumps (immune to the user / network changing the wall clock or
 * the zone) but restarts at 0 on every boot; System.currentTimeMillis() keeps counting while the phone is off but can
 * jump at any time. So a running timer / stopwatch stores an [Anchor] (both readings + the boot number) and measures:
 *  - same boot      -> elapsed clock (exact, no drift, no wall-clock jumps);
 *  - another boot   -> wall clock since the anchor (the phone was off; time kept passing), never negative.
 * Contract for the Android layer (lane A): build [Now] from elapsedRealtime / currentTimeMillis /
 * Settings.Global.BOOT_COUNT, and call [ClocksEngine.rebase] (cheap, idempotent) on every load of the persisted state,
 * after BOOT_COMPLETED / LOCKED_BOOT_COMPLETED, and on ACTION_TIME_CHANGED / ACTION_TIMEZONE_CHANGED. Rebasing after a
 * wall-clock change keeps the anchor's wall reading in step with the new wall clock, which is what makes the
 * wall-clock measurement across a LATER reboot exact (JVM-tested by the timer oracle).
 */

/** One reading of the phone's clocks: [elapsedMs] = SystemClock.elapsedRealtime(), [wallMs] =
 *  System.currentTimeMillis(), [bootId] = Settings.Global.BOOT_COUNT (any value that changes on every boot). */
data class Now(val elapsedMs: Long, val wallMs: Long, val bootId: Int)

/**
 * The moment a measurement started, in the same three clocks as [Now]. After [Clock.rebase] across a reboot,
 * [elapsedMs] may be negative: it is then a VIRTUAL moment of the current boot's elapsed time base (the phone was off
 * for part of the measured time), which keeps every later computation a plain subtraction.
 */
data class Anchor(val elapsedMs: Long, val wallMs: Long, val bootId: Int) {
    companion object {
        /** The anchor for "right now". */
        fun of(now: Now): Anchor = Anchor(now.elapsedMs, now.wallMs, now.bootId)

        /** Codec sanity bound for both readings (~31,700 years): keeps every difference far from Long overflow. */
        const val LIMIT: Long = 1_000_000_000_000_000L
    }
}

/** The SPEC §2 measuring rule. */
object Clock {
    /**
     * Milliseconds from [anchor] to [now], never negative:
     *  - same boot ([Anchor.bootId] == [Now.bootId] AND the elapsed clock has not gone backwards): `now.elapsedMs -
     *    anchor.elapsedMs`;
     *  - otherwise: `max(0, now.wallMs - anchor.wallMs)` (a wall clock that went backwards counts as 0).
     * The "elapsed went backwards" test is an addition to SPEC §2: the elapsed clock only restarts on a reboot, so a
     * smaller elapsed reading means a reboot even when BOOT_COUNT could not be read (e.g. the same fallback id twice);
     * measuring with the wall clock is then right where the plain SPEC rule would clamp to 0.
     * Saturating arithmetic: never overflows, whatever the inputs.
     */
    fun elapsedSince(anchor: Anchor, now: Now): Long {
        val sameBoot = anchor.bootId == now.bootId && now.elapsedMs >= anchor.elapsedMs
        val d = if (sameBoot) satSub(now.elapsedMs, anchor.elapsedMs) else satSub(now.wallMs, anchor.wallMs)
        return if (d < 0) 0L else d
    }

    /** True when [anchor] is measured with the elapsed clock at [now] (see [elapsedSince]). */
    fun sameBoot(anchor: Anchor, now: Now): Boolean = anchor.bootId == now.bootId && now.elapsedMs >= anchor.elapsedMs

    /**
     * The same measurement re-expressed in the current boot: returns an anchor A' with `A'.bootId == now.bootId`,
     * `elapsedSince(A', now) == elapsedSince(anchor, now)`, `A'.elapsedMs = now.elapsedMs - e` and
     * `A'.wallMs = now.wallMs - e` (e = the elapsed time). Same boot: the elapsed reading is unchanged and only the
     * wall reading is re-synced to the current wall clock. Idempotent at a given [now].
     */
    fun rebase(anchor: Anchor, now: Now): Anchor {
        val e = elapsedSince(anchor, now)
        return Anchor(satSub(now.elapsedMs, e), satSub(now.wallMs, e), now.bootId)
    }

    /** [anchor] moved [deltaMs] later in its own time base (both readings), saturating. */
    fun shift(anchor: Anchor, deltaMs: Long): Anchor =
        Anchor(satAdd(anchor.elapsedMs, deltaMs), satAdd(anchor.wallMs, deltaMs), anchor.bootId)

    /** a - b, clamped to the Long range instead of overflowing. */
    fun satSub(a: Long, b: Long): Long {
        val r = a - b
        return if (((a xor b) and (a xor r)) < 0) (if (a >= 0) Long.MAX_VALUE else Long.MIN_VALUE) else r
    }

    /** a + b, clamped to the Long range instead of overflowing. */
    fun satAdd(a: Long, b: Long): Long {
        val r = a + b
        return if (((a xor r) and (b xor r)) < 0) (if (a >= 0) Long.MAX_VALUE else Long.MIN_VALUE) else r
    }
}
