package com.lulabs.wakelu.quickadd

import com.lulabs.wakelu.engine.Series
import java.time.LocalDate
import java.time.ZoneId

/*
 * Wakelu 0.2 Quick add by typing. CONTRACT (0.2 coordinator): types and the parse() signature are frozen; lane Q
 * implements the parser (more files in this package are fine) and its tests. PURE KOTLIN, on-device, no AI, no network.
 * Spec: SPEC_0.2.md §3 + quickadd-task.md. Rule: ambiguous input ASKS (Ask), it never guesses.
 */

/** What the text describes. Mirrors the Alarm fields the editor would set. */
data class Draft(
    val hour: Int,
    val minute: Int,
    /** Days bitmask (engine Days.*); 0 = one-off. */
    val days: Int = 0,
    /** One-off on this local date; null with days == 0 = the next hh:mm (the engine's dateless one-off). */
    val date: LocalDate? = null,
    /** As typed (trimmed, filler words removed); "" = none. */
    val label: String = "",
    /** REPEAT ("then every 10 min 3 times") or HOURLY ("every 3 hours from 10pm to 7am"). */
    val series: Series? = null,
    /** > 0 for relative input ("nap 20", "in 20 min", "20分鐘後"): minutes from now as typed; hour/minute/date are already
     *  resolved to now + that, rounded UP to the next whole minute. */
    val relativeMin: Int = 0,
    /** The text said something about days off ("except holidays", "假日不響"): true/false; null = use the default rule. */
    val skipDaysOff: Boolean? = null,
)

enum class AskKind {
    /** "6:45" on a 12-hour phone, "7點" without 上午/下午 …: choices = AM then PM. */
    AM_PM,
    /** "12" / "12點" without a cue: choices = noon then midnight. */
    NOON_MIDNIGHT,
    /** An explicit date/time already passed ("today 6am" at 10am): choices = the next sensible one(s), e.g. tomorrow
     *  6:00 AM. (A month/day without a year that already passed this year is NOT asked: it means next year, Ok.) */
    PAST,
}

enum class FailReason {
    EMPTY,
    /** No time found ("gym", "weekdays"). */
    NO_TIME,
    /** "25:00", "13pm", "7:61". */
    BAD_TIME,
    /** "Feb 30", "13/40". */
    BAD_DATE,
    /** Contradictions: "6am pm", "tomorrow weekdays", "7am 8am". */
    CONFLICT,
    /** Every-N-hours / series that can't be made valid (interval 0, span >= 24 h, "every 5 min" without a count …). */
    BAD_REPEAT,
    /** > 120 chars. */
    TOO_LONG,
}

sealed class Parse {
    data class Ok(val draft: Draft) : Parse()
    /** A question with fully resolved answers (2+ for AM_PM / NOON_MIDNIGHT; 1+ for PAST); the UI shows them as buttons
     *  and saves the one the user taps. Order = the parser's best guess first. */
    data class Ask(val kind: AskKind, val choices: List<Draft>) : Parse()
    /** [at] = char index of the offending token, or -1. */
    data class Fail(val reason: FailReason, val at: Int = -1) : Parse()
}

object QuickAdd {
    const val MAX_LEN = 120

    /**
     * Parse [text] (English, Traditional Chinese, Simplified Chinese, or a mix) at [now] (epoch ms) in [zone].
     * [use24h] = the phone's 24-hour setting (a bare "6:45" is 06:45 on a 24-hour phone, a question on a 12-hour one).
     * Pure and deterministic; never throws (any internal error -> Fail(BAD_TIME, -1) is NOT acceptable as a cover: tests
     * fuzz it, and an exception is a test failure).
     */
    fun parse(text: String, now: Long, zone: ZoneId, use24h: Boolean): Parse = QuickAddParser.parse(text, now, zone, use24h)
}
