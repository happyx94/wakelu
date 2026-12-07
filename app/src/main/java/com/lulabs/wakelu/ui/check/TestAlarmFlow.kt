package com.lulabs.wakelu.ui.check

/**
 * 1.0 FXU S1 (UX_10 L78-90): the "Test alarm" card's state, as pure rules (JVM-tested in app2 fxu-s1). The card
 * builds its views once per [Kind] and on a tick only rewrites the countdown chip's text when [State.secs] changes,
 * so TalkBack focus stays put and nothing is re-announced every half second.
 */
object TestAlarmFlow {
    enum class Kind { IDLE, COUNTING, RINGING, MISSED, ASK }

    /** [secs] = whole seconds left while COUNTING (rounded up, 10..1); 0 for every other kind. */
    data class State(val kind: Kind, val secs: Int)

    /** The card's state from the test alarm [id] (0 = none), whether it still [exists], whether the test is [ringing]
     *  now, the clock [now] and the test's ring time [at] (ms), and whether the last test result was a miss.
     *  Same order as before 1.0: still ringing is never "missed"; 2 minutes past its time and still there = missed. */
    fun state(id: Long, exists: Boolean, ringing: Boolean, now: Long, at: Long, missed: Boolean): State = when {
        id == 0L -> State(Kind.IDLE, 0)
        exists && now < at -> State(Kind.COUNTING, ((at - now + 999) / 1000).toInt())
        ringing -> State(Kind.RINGING, 0)
        exists && now < at + 120_000L -> State(Kind.RINGING, 0)
        exists -> State(Kind.MISSED, 0)
        missed -> State(Kind.MISSED, 0)
        else -> State(Kind.ASK, 0)
    }

    /** The views are rebuilt only when the kind changes (a countdown second only changes the chip's text). */
    fun rebuild(prev: State?, next: State): Boolean = prev == null || prev.kind != next.kind

    /** One "Ringing now" announcement, when the countdown turns into the ring. */
    fun announceRing(prev: State?, next: State): Boolean = prev?.kind == Kind.COUNTING && next.kind == Kind.RINGING
}
