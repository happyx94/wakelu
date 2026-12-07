package com.lulabs.wakelu.link

/*
 * Wakelu Link 0.3 — notification ids and PendingIntent request codes from a change-log seq (security review N10).
 * PURE, JVM-tested. A 64-bit seq folded to 32 bits with BOTH halves (seq xor seq ushr 32), so ids differ for every seq
 * below 2^32 and stay deterministic (the same seq always gives the same id — cancel finds what notify posted). The
 * old `seq % 1_000_000` request code aliased seq n and n + 1 000 000.
 *
 * v1.5.1 (security R2-8): approval requests no longer use `commandId.hashCode()` (a collision — 2^-32, or forced by a
 * hostile server choosing command ids — made two requests share PendingIntents). Each PendingApproval gets its own code
 * from a persisted counter, used as its notification id (tag "request") and as the request code of its Allow / Deny
 * broadcasts (told apart by their actions) and its Review activity intent.
 */
object LinkIds {
    fun code(seq: Long): Int = (seq xor (seq ushr 32)).toInt()

    /** First approval code. Keeps clear of the fixed request codes the Link notifications already use (7300 = the
     *  "open Agent access" content intent, which shares the Review intent's component and has no action) and of small
     *  numbers. */
    const val APPROVAL_FIRST = 100_000

    /** The code for the next approval and the counter value after it: [st].approvalCodeNext (or [APPROVAL_FIRST]),
     *  skipping any code an open approval still holds; wraps from Int.MAX_VALUE back to [APPROVAL_FIRST]. */
    fun nextApprovalCode(st: LinkState): Pair<Int, Int> {
        val used = st.pending.map { approvalCode(it) }.toHashSet()
        var c = if (st.approvalCodeNext >= APPROVAL_FIRST) st.approvalCodeNext else APPROVAL_FIRST
        while (c in used) c = after(c)
        return c to after(c)
    }

    private fun after(c: Int): Int = if (c >= Int.MAX_VALUE || c < APPROVAL_FIRST) APPROVAL_FIRST else c + 1

    /** The notification id / request code of [p]: its own code, or (an approval stored before L7) the old hash. */
    fun approvalCode(p: PendingApproval): Int = if (p.code != 0) p.code else p.commandId.hashCode()
}
