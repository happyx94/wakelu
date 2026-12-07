package com.lulabs.wakelu.test.v10fxr

import com.lulabs.wakelu.alarm.EventGuards
import com.lulabs.wakelu.clocks.rt.OvertimeFit

/** SEC10-S2 snooze cap + SEC10-N1 quickboot window (pure rules in alarm/EventGuards.kt). */
object GuardCases {
    fun run() {
        T.case("fxr.snooze.cap_60") {
            val cases = listOf(60 to 60, 61 to 60, 90 to 60, 1440 to 60, 100_000 to 60, Int.MAX_VALUE to 60, 1 to 1, 5 to 5,
                59 to 59, 0 to 0, -1 to 0, -5 to 0, Int.MIN_VALUE to 0)
            for ((x, want) in cases) T.eq(EventGuards.snoozeOverrideMin(x), want, "snoozeOverrideMin($x)")
            T.eq(EventGuards.SNOOZE_MAX_MIN, 60, "max = the app's own snooze maximum")
        }
        T.case("fxr.snooze.toast_minutes") {
            T.eq(EventGuards.snoozeShownMin(-1, 10), 10, "no extra: the alarm's own")
            T.eq(EventGuards.snoozeShownMin(0, 9), 9, "0: the alarm's own")
            T.eq(EventGuards.snoozeShownMin(1440, 10), 60, "a day asked: 60 shown (the minutes really used)")
            T.eq(EventGuards.snoozeShownMin(5, 10), 5, "5 asked: 5")
        }
        T.case("fxr.snooze.failing_first") {
            // the pre-1.0 rule (coerceAtMost(24 * 60)) let another app push a ringing alarm a day away
            val old = { x: Int -> if (x > 0) x.coerceAtMost(24 * 60) else 0 }
            T.check(old(1440) == 1440 && EventGuards.snoozeOverrideMin(1440) == 60) { "old 1440 / new 60" }
            T.check(old(61) == 61 && EventGuards.snoozeOverrideMin(61) == 60) { "old 61 / new 60" }
        }
        T.case("fxr.missed_reason.only_rings_the_change_skipped") {
            val H = 3_600_000L; val M = 60_000L
            val now = 1_762_790_400_000L            // 2026-11-10 16:00Z (any instant works: the rule is relative)
            // phone off overnight, booted 1 min ago, network time set the clock: the 6:30 ring was missed while OFF
            T.check(!EventGuards.missedByClockChange(now - 2 * H, now, 1 * M)) { "ring before boot: no suffix" }
            T.check(!EventGuards.missedByClockChange(now - M - 1, now, 1 * M)) { "1 ms before boot: no suffix" }
            T.check(EventGuards.missedByClockChange(now - M, now, 1 * M)) { "at the boot instant: the phone was up" }
            // phone up 5 h, clock jumped forward 2 h past a ring 1 h ago (by the corrected clock): the change skipped it
            T.check(EventGuards.missedByClockChange(now - 1 * H, now, 5 * H)) { "forward jump while up: suffix" }
            T.check(EventGuards.missedByClockChange(now - 30 * M, now, 30 * M + 1)) { "ring right after boot: suffix" }
            // failing-first: before FXR every ring of the pass got the suffix (no rule): the phone-off ring was mislabelled
            val old = { _: Long -> true }
            T.check(old(now - 2 * H) && !EventGuards.missedByClockChange(now - 2 * H, now, 1 * M)) { "old mislabels the phone-off ring" }
        }
        T.case("fxr.quickboot.window") {
            T.eq(EventGuards.ACTION_QUICKBOOT_POWERON, "android.intent.action.QUICKBOOT_POWERON", "action")
            T.eq(EventGuards.QUICKBOOT_WINDOW_MS, 600_000L, "10 min")
            for ((e, want) in listOf(0L to true, 30_000L to true, 599_999L to true, 600_000L to false, 600_001L to false,
                    3_600_000L to false, 86_400_000L * 30 to false, Long.MAX_VALUE to false))
                T.eq(EventGuards.quickbootActs(e), want, "quickbootActs($e)")
        }
    }
}

/**
 * REL N3: the compact (2+ timers ringing) overtime box is 64 dp on screens under 720 dp tall; under LINEAR sp scaling
 * (API 31-33) the old floor min(40 sp, 3/4 max) is 69 dp at fs 1.73 and 80 dp at fs 2.0, so the digits (bottom at the
 * baseline, ~0.93 em: Roboto ascent 0.927 em, includeFontPadding = false, no offset when the text is taller than the
 * view) fell below the box. Px arithmetic exactly as the platform does it: getDimensionPixelSize rounds (+0.5),
 * TypedValue.applyDimension(...).toInt() truncates.
 */
object FitCases {
    private const val BASELINE_EM = 0.93f
    var combos = 0; var newClipped = 0; var oldClipped = 0; var unchangedFs1 = true
    val table = ArrayList<String>()

    private fun dimPx(v: Float, dens: Float) = maxOf(1, (v * dens + 0.5f).toInt())

    fun run() {
        T.case("fxr.fit.floor_inside_box") {
            for (dens in floatArrayOf(1f, 2f, 2.625f, 2.75f, 3f, 3.5f, 4f))
                for (fs in floatArrayOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.73f, 2f))
                    for ((h, max) in listOf(96f to 88f, 120f to 112f))
                        for (compact in booleanArrayOf(false, true)) {
                            combos++
                            val maxPx = dimPx(max * fs, dens).let { if (compact) it * 2 / 3 else it }
                            val minPx = (40f * fs * dens).toInt()
                            val boxH = dimPx(h, dens).let { if (compact) it * 2 / 3 else it }
                            val lo = OvertimeFit.floorPx(minPx, maxPx, boxH)
                            val old = minOf(minPx, maxPx * 3 / 4)
                            T.check(lo in 1 until maxPx) { "platform bounds d=$dens fs=$fs h=$h compact=$compact: $lo / $maxPx" }
                            val clip = lo * BASELINE_EM > boxH
                            val oclip = old * BASELINE_EM > boxH
                            if (clip) newClipped++
                            if (oclip) oldClipped++
                            T.check(!clip) { "digits cut d=$dens fs=$fs h=$h compact=$compact: floor $lo px, box $boxH px" }
                            T.check(lo <= old) { "the floor only ever goes down" }
                            T.check(lo * 1.17f <= boxH || lo == old) { "a changed floor fits the whole line (1.17 em) d=$dens fs=$fs" }
                            if (fs == 1f && lo != old) unchangedFs1 = false
                            if (dens == 2.75f && listOf(1f, 1.5f, 1.73f, 2f).any { it == fs }) {   // FloatArray.contains is hidden (NaN semantics)
                                fun dp(px: Int) = "%.1f".format(px / dens)
                                fun dpf(px: Float) = "%.1f".format(px / dens)
                                table += "fs=$fs box=${dp(boxH)}dp (${if (compact) "compact" else "single"} h=${h.toInt()}) max=${dp(maxPx)}" +
                                    " floor old=${dp(old)} new=${dp(lo)} digitsBottom old=${dpf(old * BASELINE_EM)}${if (oclip) " CUT" else ""}" +
                                    " new=${dpf(lo * BASELINE_EM)}${if (clip) " CUT" else ""}"
                            }
                        }
            T.check(unchangedFs1) { "at font scale 1.0 the floor is unchanged (40 sp) everywhere" }
            T.check(oldClipped > 0) { "failing-first: the old floor cut digits in some combo" }
        }
        T.case("fxr.fit.share") {
            T.eq(OvertimeFit.BOX_SHARE, 0.8f, "80 % of the box")
            T.eq(OvertimeFit.floorPx(110, 161, 176), 110, "HyperOS fs 1.0 compact: 40 sp floor kept")
            T.eq(OvertimeFit.floorPx(220, 322, 176), 140, "HyperOS fs 2.0 compact: capped at 0.8 x 176 px")
        }
    }
}
