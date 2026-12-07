package com.lulabs.wakelu.ui.main

import com.lulabs.wakelu.engine.Alarm

/*
 * 0.2.0 fix lane F3 (R5-delta N1): which toast the list's "Skip next" shows. PURE (engine model only, no android.*),
 * JVM-tested in test/app2/App2Test.kt (group f3-rules). MainOpsActions.skipSelected calls it.
 *
 * A skip that switches the alarm off — a one-off HOURLY series whose last remaining feed was skipped (AlarmRepo.skipNextTx
 * `finished` branch, R5-final M1), or a plain one-off whose one ring was skipped (dismissUpcoming switches it off, 0.1
 * behaviour) — said "Next ring skipped" while its card flipped to OFF. It now says "Last ring skipped · alarm off".
 * Detected by comparing `enabled` before / after the skip; what skipNextTx stores is unchanged. No Undo (R5-delta S1 is
 * accepted as by-design for 0.2).
 */
object SkipToastRule {
    enum class Kind {
        /** "Next ring skipped" (main_skipped_toast). */
        SKIPPED,
        /** "Last ring skipped · alarm off" (main_skipped_off_toast). */
        LAST_RING_OFF,
        /** Nothing was skipped (main_skip_none, or "Already skipping …" when a pending skip refused it). */
        NONE,
    }

    /** True when the skip switched the alarm off: it was on [before] the skip and is off [after] it (null = not found). */
    fun switchedOff(before: Alarm?, after: Alarm?): Boolean = before?.enabled == true && after?.enabled == false

    /** [switchedOff] = one entry per alarm the skip was applied to (skipNext returned true), in any order. Multi-select
     *  with mixed results keeps it simple: the distinct text only when EVERY applied skip switched its alarm off,
     *  otherwise the normal one (the cards show which ones went off). */
    fun kind(switchedOff: List<Boolean>): Kind = when {
        switchedOff.isEmpty() -> Kind.NONE
        switchedOff.all { it } -> Kind.LAST_RING_OFF
        else -> Kind.SKIPPED
    }
}
