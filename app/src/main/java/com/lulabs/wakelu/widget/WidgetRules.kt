package com.lulabs.wakelu.widget

import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.engine.RingKind

/*
 * 0.2 lane W (widget leftovers plan P2-P6): the PURE parts of the widget fit rules — no android.* and no measuring
 * here (callers pass the dp widths they measured with WidgetFit, in the launcher's real font), so App2Test checks
 * them on the JVM against the compiled app classes. Public on purpose (App2Test is another module); the widget code
 * that uses them stays internal.
 */
object WidgetRules {
    /** 1.1 code review CR-S1 (WidgetClock): how many alarm lines the Clock + alarms panel shows, and whether it is the
     *  tight panel. The lines win over clock size down to the clock's floor (1.0's order: [room] - panel - [minClock]);
     *  the full [panelV] panel is used unless it shows fewer lines than min(2, alarms) and the [tightV] one shows more.
     *  Defaults = WidgetClock's PANEL_V 24 (8 inset + 8 / 8 padding), PANEL_V_TIGHT 12 (4 + 4 / 4), MAX_ROWS 3. */
    fun clockPanelPlan(room: Int, minClock: Int, miniH: Int, alarms: Int, maxRows: Int = 3, panelV: Int = 24,
                       tightV: Int = 12): Pair<Int, Boolean> {
        val cap = Math.min(alarms, maxRows)
        fun rows(pv: Int) = Math.max(0, Math.min(cap, (room - pv - minClock) / miniH))
        val full = rows(panelV)
        val tight = rows(tightV)
        return if (full < Math.min(2, cap) && tight > full) Pair(tight, true) else Pair(full, false)
    }

    /** 1.1 CR-S1b (emulator QA QE11-R, RC3 on a stock Launcher3 4x2 drawn 260x137 dp: 1 line with 2 alarms on; 1.0: 2):
     *  [clockPanelPlan] at the clock's floor [minClock]; when even that shows fewer lines than min(2, alarms), the plan
     *  again with the lower floor [minClockTight] (WidgetClock MIN_CLOCK_TIGHT_SP), kept only if it shows more lines.
     *  Returns (lines, tight panel, the clock floor the caller must keep). */
    fun clockPanelPlan2(room: Int, minClock: Int, minClockTight: Int, miniH: Int, alarms: Int, maxRows: Int = 3,
                        panelV: Int = 24, tightV: Int = 12): Triple<Int, Boolean, Int> {
        val base = clockPanelPlan(room, minClock, miniH, alarms, maxRows, panelV, tightV)
        val want = Math.min(2, Math.min(alarms, maxRows))
        if (base.first >= want || minClockTight >= minClock) return Triple(base.first, base.second, minClock)
        val low = clockPanelPlan(room, minClockTight, miniH, alarms, maxRows, panelV, tightV)
        return if (low.first > base.first) Triple(low.first, low.second, minClockTight)
        else Triple(base.first, base.second, minClock)
    }

    /** P2/P3: the row's state is its ONLY cue (its switch still reads ON, or it shows the locked group-off picture):
     *  group off, paused, skipping, one-ring skip (HOURLY), day-off skip, snoozed, wake-up check pending. Plain off
     *  rows (a live OFF switch says it) and series lines (extra info) are not. [on] / [groupOff] = WidgetData.isOn /
     *  WidgetData.groupOff of the row (the ONE place those are decided). */
    fun soleCue(v: AlarmView, on: Boolean, groupOff: Boolean): Boolean =
        if (!on) groupOff
        else v.pausedUntil != null || v.skipped != null || v.skipRing != null || v.dayOffSkip != null ||
            v.next?.kind == RingKind.SNOOZE || v.next?.kind == RingKind.WAKE_CHECK

    /** P4: medium()'s row kind. [n1] / [n2] = rows that 1-line / 2-line rows would show (n2 <= n1, 2-line rows are
     *  taller); [stateCut] = a sole-cue state among the first n2 rows doesn't fit a 1-line row in any of its forms.
     *  2-line when that shows as many alarms (E11-N1), or when a cue would be cut and 2-line keeps >= 2 rows or
     *  1-line would show only 1 too (R6-N2 at any room; R6-S1). */
    fun twoLineRows(n1: Int, n2: Int, stateCut: Boolean): Boolean =
        n2 >= 1 && (n2 >= n1 || (stateCut && (n2 >= 2 || n1 == 1)))

    /** P3: the 2x2's rows. [n] rows shown, [cue] = which of them draw their state line (time + state), plain rows
     *  [plainH] dp tall, cue rows [cueH]. */
    class CompactPlan(val n: Int, val cue: BooleanArray, val plainH: Int, val cueH: Int)

    /** P3 (QA EMU-vc11 E11-S1): rows in list order while they fit [avail] dp (always >= 1): a plain row needs
     *  [minRow], a sole-cue row ([cues]) [cueRow] (time + an 11 sp state line). A first row that can't fit its cue
     *  line stays a plain compact row. What's left is spread like 0.1.1 did (plain rows up to [maxRow]); cue rows grow
     *  by the same amount. With no cue rows this is exactly 0.1.1's `n = avail / minRow`, `min(maxRow, avail / n)`
     *  (and its tiny-widget `max(28, avail)` fallback). */
    fun compactPlan(avail: Int, minRow: Int, cueRow: Int, maxRow: Int, cues: List<Boolean>): CompactPlan {
        val cue = BooleanArray(cues.size)
        var used = 0
        var n = 0
        for ((i, c) in cues.withIndex()) {
            val rh = if (c) cueRow else minRow
            if (n >= 1 && used + rh > avail) break
            cue[i] = c && rh <= avail
            used += if (cue[i]) cueRow else minRow
            n++
        }
        if (n == 0) return CompactPlan(0, cue, Math.max(28, Math.min(maxRow, avail)), cueRow)
        val grow = if (used >= avail) 0 else Math.min((avail - used) / n, Math.max(0, maxRow - minRow))
        val plainH = if (n == 1 && !cue[0] && avail < minRow) Math.max(28, avail) else minRow + grow
        return CompactPlan(n, cue.copyOf(n), plainH, cueRow + grow)
    }

    /** 0.2.0 fix lane F17 (QA-EMU-vc13 bug 5, "11:30 P"): a clock time with its AM/PM is never cut. The 2x2's compact
     *  rows keep their 48 dp switch slot only while EVERY row the widget may show draws its time whole beside it even
     *  at the time's 10 sp floor: [timeW10] = each row's digits + 3 dp + AM/PM at 10 sp (WidgetFit.fitTime's last
     *  size; the marker's floor is 10 sp too), [textW] = the dp left of the slot (WidgetAlarms.rowTextW). When one
     *  doesn't fit (the Pixel 2x2 from about font 1.5, any narrower cell sooner), no row of that widget draws a switch:
     *  the times get the slot's 48 dp (rows stay aligned), an off row says "Off" under its time, and the row tap
     *  still opens the editor (F19, R-F18 N3: the editor has no on/off switch) — the alarm's on/off switch is on its
     *  card in the app, in the Next alarm widget and in every wider Alarms widget. One switch dropped beats a time
     *  that reads "11:30 P". */
    fun compactSwitch(timeW10: List<Float>, textW: Float): Boolean = timeW10.all { it <= textW }

    /** F17 (lane W P2): the index of the first width in [widths] that fits [room] whole, or null — WidgetRows.fitState's
     *  rule (a state is drawn whole in one of its forms, or not at all; before F17 the narrowest was drawn ellipsized). */
    fun firstWhole(widths: List<Float>, room: Float): Int? = widths.indexOfFirst { it <= room }.takeIf { it >= 0 }

    /** P3: the compact state line is 11 sp (the day letters' floor, W.T.Letter); its last, shortest form may go down
     *  to 10 sp only above font scale 1.0, where 10 sp still draws at least as big as 12 sp does at 1.0. */
    fun cueMinSp(fontScale: Float): Float = if (fontScale > 1.0f) 10f else 11f

    const val TAIL_LABEL_CUT = -1
    const val TAIL_NONE = -2

    /** P5: what follows the state on a tight line. [keepTag] = the group tag is drawn (whole); [form] = the index of
     *  the words form drawn whole, or [TAIL_LABEL_CUT] (the user label, ellipsized), or [TAIL_NONE] (nothing). */
    class Tail(val keepTag: Boolean, val form: Int)

    /** P5 (QA EMU-vc11 E11-N2 / E11-N1): [room] dp for state + tag + words; the state takes [stateW] ([hasState]),
     *  each separator [sepW], the tag [tagW] (null = none). The tag stays only when it fits WHOLE (a cut group name
     *  says nothing). Then the first of [formWs] (widths of "label · days", "label · Daily", the label, the short days,
     *  in that order) that fits whole; else the label cut, if it has one ([labelPresent]) and >= [tailMin] dp are left
     *  for it; else nothing — so a row never ends in a lone "‥" or "Ever…". */
    fun tail(room: Float, hasState: Boolean, stateW: Float, sepW: Float, tagW: Float?, formWs: List<Float>,
             labelPresent: Boolean, tailMin: Float): Tail {
        var left = room - (if (hasState) stateW else 0f)
        var keepTag = false
        if (tagW != null) {
            val tw = (if (hasState) sepW else 0f) + tagW
            if (tw <= left) { left -= tw; keepTag = true }
        }
        val lead = if (hasState || keepTag) sepW else 0f
        for ((i, fw) in formWs.withIndex()) if (lead + fw <= left) return Tail(keepTag, i)
        if (labelPresent && left - lead >= tailMin) return Tail(keepTag, TAIL_LABEL_CUT)
        return Tail(keepTag, TAIL_NONE)
    }

    /** P6: everything WidgetFit measures with, as one key: language list | font scale | bold text
     *  (fontWeightAdjustment) | display size (densityDpi). The widgets are redrawn when it differs from the last
     *  drawn one (WakeluApp). */
    fun configKey(localeTags: String, fontScale: Float, fontWeightAdjustment: Int, densityDpi: Int): String =
        "$localeTags|$fontScale|$fontWeightAdjustment|$densityDpi"

    // ---------------------------------------------------------------- 0.2.0 fix lane F18 (QA-EMU-vc14 14a-T1, 14a2-N1)

    /** F18 (14a-T1): the key WakeluApp stores after a widget redraw: [configKey] + this APK's versionCode, so the first
     *  process start of every new version redraws every widget once and logs it (vc14 found vc13's "en-US|1.0|0|320"
     *  stored and drew nothing). 0.1.x stored no key at all (null), so it redraws too. */
    fun redrawKey(configKey: String, versionCode: Long): String = "$configKey|vc$versionCode"

    /** F18: redraw when the stored key differs from [key], or when none is stored. */
    fun needsRedraw(stored: String?, key: String): Boolean = stored != key

    /** F18 (HyperOS NIT-1): a pause names the ring's day when it ends ON that day (Model: pausedUntil = the date it resumes
     *  on), so "Paused until tomorrow" beside a ring tomorrow needs no "Tomorrow ·" before it. */
    fun pauseNamesRingDay(pausedUntil: java.time.LocalDate?, ringDate: java.time.LocalDate?): Boolean =
        pausedUntil != null && pausedUntil == ringDate

    /** WidgetHost: each reported size is built this much smaller (QA vc2 Step 8: the host compares float sizes that
     *  can differ from the reported ones by rounding). Moved here from WidgetHost by F18, same value. */
    const val SLACK = 2
    /** F18: a near entry is this much narrower than its reported width (2 dp more than [SLACK]: a 260 dp Alarms
     *  widget keeps its day letters, LETTERS_MIN_W 250) ... */
    const val NEAR_W = 4
    /** ... and [nearH] shorter: 4 % of the reported height, at least 4 dp. */
    const val NEAR_H_MIN = 4
    const val NEAR_H_PCT = 4

    /** F18: the near entry's height for a reported height [h]: h - max(4, ceil(4 % of h)) (366 -> 351, 137 -> 131). */
    fun nearH(h: Int): Int = h - Math.max(NEAR_H_MIN, (h * NEAR_H_PCT + 99) / 100)

    /** F18 (14a-T1): the pure part of WidgetHost.sizes, the sizes (dp) built for one widget instance:
     *  1. each [reported] size less [SLACK] (distinct, at most 4). The host draws the LARGEST entry that fits its
     *     current size, so wherever the host is the reported size these are what it draws, exactly as before F18;
     *  2. then a NEAR entry per primary, (w - [NEAR_W], [nearH]), while the non-floor entries stay at most 4. On vc14
     *     the emulator's launcher laid the tall 4x5 out at 361.5 dp tall while it still reported 366.5 (every cell on
     *     the grid was ~1.4 % short): the 364 dp entry didn't fit, so the host fell back to its smallest entry, the
     *     106x96 floor, and drew the 2x2 look on every redraw until the launcher re-reported. A host a few dp short
     *     now gets the near entry: the same layout family, at most ~4 % shorter, never the floor;
     *  3. the floor [floorW] x [floorH] last (the host's fallback when nothing fits: a small layout that fits any cell).
     *  No options at all ([hadOptions] false) and one size: that single entry, no floor (one plain RemoteViews).
     *  Every entry is clamped up to the floor; entries are distinct; at most 5 (the parcel budget). */
    fun sizePlan(reported: List<Pair<Int, Int>>, floorW: Int, floorH: Int, hadOptions: Boolean): List<Pair<Int, Int>> =
        entryPlan(reported, floorW, floorH, hadOptions, NO_FAMILY).map { it.keyW to it.keyH }   // F19: F18's rules, kept

    // ---------------------------------------------------------------- 0.2.0 fix lane F19 (R-F18 M1: the list payload)

    /** F19: one RemoteViews(Map) entry. The host compares the KEY [keyW] x [keyH] (dp) with its current size; the
     *  layout is BUILT at [buildW] x [buildH]. [near] = an F18 near entry of its own (the parcel guard drops these
     *  first); [list] = a height-free layout (the Alarms list, whose inline RemoteCollectionItems is the payload). */
    class SizeEntry(val keyW: Int, val keyH: Int, val buildW: Int, val buildH: Int, val near: Boolean, val list: Boolean) {
        /** "256x351@258x364 L": key, then @ the build size when it differs; "~" = near entry, " L" = list. */
        override fun toString(): String = (if (near) "~" else "") + "${keyW}x$keyH" +
            (if (buildW != keyW || buildH != keyH) "@${buildW}x$buildH" else "") + (if (list) " L" else "")
    }

    /** F19: no height-free layout (Next, Clock: their layouts and rows come from the height); [entryPlan] = F18's plan. */
    val NO_FAMILY: (Int, Int) -> Int = { _, _ -> -1 }

    /** F19: the Alarms widget's height-free layout at a built size (WidgetAlarms.build, not static): the list
     *  (WidgetAlarmsSL.large) whenever w >= S_MAX_W and h >= L_MIN_H, 2 with day letters (w >= LETTERS_MIN_W), 1
     *  without; else -1 (small / medium fill their rows from the height). large() never reads h: its rows, header,
     *  letters and text room come from w and the data, and its ListView takes whatever height the host gives it. */
    fun alarmsList(w: Int, h: Int): Int =
        if (w < WidgetAlarms.S_MAX_W || h < WidgetAlarms.L_MIN_H) -1 else if (w >= WidgetAlarms.LETTERS_MIN_W) 2 else 1

    /** F19 (R-F18 M1): the size map of one widget instance: [sizePlan]'s rules plus one merge. F18 added a near entry
     *  per primary, and the stock Pixel launcher reports TWO tall sizes for the 4x5 Alarms (260x366.5 portrait,
     *  350x297.5 landscape; r5-launcher-W2.log:89), so vc15 built 258x364, 348x295, 256x351 and 346x285: four
     *  lists, each parcelling its own inline RemoteCollectionItems (vc14: two). Now, when a primary and its near entry
     *  draw the same height-free layout ([family] >= 0 and equal at both sizes), ONE entry stays: KEYED at the near
     *  size, so a host a few dp short still finds it (14a-T1 stays fixed), and BUILT at the primary size, so wherever
     *  the host is its reported size it draws exactly what vc15 drew there (the layout ignores the height; the 2 dp of
     *  width the near build would lose it keeps). Pixel 4x5: 256x351@258x364, 346x285@348x295, the floor: two lists.
     *  Not merged when another size's entry would then win a host at this size's reported size (overlap, below).
     *  Slots the merge frees go to near entries of the other primaries (R-F18 S1: 3-4 reported sizes). With no family
     *  (or no pair matching) this is exactly F18's plan. Keys are distinct; at most 4 entries + the floor. */
    fun entryPlan(reported: List<Pair<Int, Int>>, floorW: Int, floorH: Int, hadOptions: Boolean,
                  family: (Int, Int) -> Int): List<SizeEntry> {
        val keys = LinkedHashSet<Pair<Int, Int>>()        // the primaries (F18 step 1, unchanged)
        val prim = ArrayList<Pair<Int, Int>>()            // their reported sizes
        for ((w, h) in reported) {
            if (keys.size >= 4) break
            if (keys.add(Math.max(floorW, w - SLACK) to Math.max(floorH, h - SLACK))) prim.add(w to h)
        }
        fun entry(k: Pair<Int, Int>, b: Pair<Int, Int>, near: Boolean) =
            SizeEntry(k.first, k.second, b.first, b.second, near, family(b.first, b.second) >= 0)
        val primK = keys.toList()
        if (primK.size == 1 && !hadOptions) return listOf(entry(primK[0], primK[0], false))
        val fl = floorW to floorH
        fun nearOf(s: Pair<Int, Int>) = Math.max(floorW, s.first - NEAR_W) to Math.max(floorH, nearH(s.second))
        fun area(k: Pair<Int, Int>): Long = k.first.toLong() * k.second
        // Another size's primary or near key that fits a host at reported size [s] (+1: the host rounds up) and has
        // more area than the merged key [n] but not more than this size's primary [p]: vc15's host there drew [p]; a
        // merged [n] would lose to it. Then this size keeps its primary (two reported sizes a few dp apart: no
        // launcher seen reports that; App2 f19-payload).
        fun overlap(i: Int, s: Pair<Int, Int>, p: Pair<Int, Int>, n: Pair<Int, Int>): Boolean {
            for ((j, t) in prim.withIndex()) {
                if (j == i) continue
                for (q in listOf(primK[j], nearOf(t)))
                    if (q.first <= s.first + 1 && q.second <= s.second + 1 && area(n) < area(q) && area(q) <= area(p)) return true
            }
            return false
        }
        val out = ArrayList<SizeEntry>()
        val used = LinkedHashSet<Pair<Int, Int>>()
        val merged = BooleanArray(prim.size)
        for ((i, s) in prim.withIndex()) {
            val p = primK[i]
            val n = nearOf(s)
            val f = family(p.first, p.second)
            // the near key may not be another primary's key (that size keeps its own entry and build)
            if (f >= 0 && n != fl && family(n.first, n.second) == f && n !in keys && n !in used && !overlap(i, s, p, n)) {
                merged[i] = true; used.add(n); out.add(entry(n, p, false))
            } else { used.add(p); out.add(entry(p, p, false)) }
        }
        for ((i, s) in prim.withIndex()) {                // F18 step 2: near entries while the non-floor entries <= 4
            if (out.size >= 4) break
            if (merged[i]) continue
            val n = nearOf(s)
            if (n != fl && used.add(n)) out.add(entry(n, n, true))
        }
        if (used.add(fl)) out.add(entry(fl, fl, false))   // F18 step 3: the floor last
        return out
    }

    /** F19: the Alarms list's caps (moved here from WidgetAlarmsSL, same values): at most this many items per list
     *  copy, of which at most [LIST_MAX_GROUPS] Groups-block rows. */
    const val LIST_MAX_ITEMS = 60
    const val LIST_MAX_GROUPS = 12

    /** F19: the alarm rows one list copy holds for [alarms] shown alarms, [groups] groups and an item cap [cap]
     *  (WidgetAlarmsSL.large, as before F19 at cap 60): the Groups block always fits the cap, the rows get the rest;
     *  the header's "+N" (tap: open the app) counts the alarms left out. */
    fun listRows(alarms: Int, groups: Int, cap: Int): Int =
        Math.max(0, Math.min(alarms, cap - Math.min(groups, LIST_MAX_GROUPS)))

    /** F19: the items of one list copy: its rows + the Groups block. */
    fun listItems(alarms: Int, groups: Int, cap: Int): Int = listRows(alarms, groups, cap) + Math.min(groups, LIST_MAX_GROUPS)

    /** F19: the most one widget update may parcel (bytes, Parcel.dataSize of the final RemoteViews, WidgetHost.views).
     *  updateAppWidget is a synchronous call into system_server, whose 1 MB binder buffer is shared by every caller;
     *  system_server then sends the same views to the launcher on a oneway call (IAppWidgetHost), and oneway calls
     *  only get about half of the launcher's 1 MB buffer (~0.5 MB), shared by everything queued to it. Every update is
     *  followed at once by a second full redraw (R-F18 N4) and a tick can redraw every widget, so one update keeps to
     *  half of that oneway half: two back-to-back updates of one widget still fit together, with room for the rest. */
    const val PARCEL_BUDGET = 256 * 1024

    /** F19: the parcel guard's steps, each tried only while the last one measured over [PARCEL_BUDGET]: 0 = the
     *  plan as built (list cap [LIST_MAX_ITEMS]); 1 = without the separate near entries; 2 = list cap 30; 3 = list
     *  cap 15. Never fewer alarms without saying so: a capped list's header shows "+N" for the rest. */
    const val GUARD_LAST = 3
    fun guardNear(step: Int): Boolean = step == 0
    fun guardCap(step: Int): Int = when { step <= 1 -> LIST_MAX_ITEMS; step == 2 -> 30; else -> 15 }

    /** F19: the step after [step] that would change the views, or -1: step 1 only with a separate near entry in the
     *  plan ([hasNear]); a cap step only when it leaves out more of the [alarms] rows ([groups] groups). */
    fun guardNext(step: Int, hasNear: Boolean, alarms: Int, groups: Int): Int {
        var s = step + 1
        while (s <= GUARD_LAST) {
            val changes = if (s == 1) hasNear else listRows(alarms, groups, guardCap(s)) < listRows(alarms, groups, guardCap(s - 1))
            if (changes) return s
            s++
        }
        return -1
    }

    /** F19: the parcel guard (pure; WidgetHost.views passes [measure] = build the views for a step, return their
     *  parcelled bytes, < 0 when measuring failed). Steps in order from 0 until one is within [budget]; a failed
     *  measure keeps that step (measuring never blocks or degrades an update); none within: the last one tried. */
    fun guardStep(budget: Int, hasNear: Boolean, alarms: Int, groups: Int, measure: (Int) -> Int): Int {
        var s = 0
        while (true) {
            val b = measure(s)
            if (b < 0 || b <= budget) return s
            val n = guardNext(s, hasNear, alarms, groups)
            if (n < 0) return s
            s = n
        }
    }

    /** F18 (14a2-N1): the Next 2x2's "Next alarm" title, whole or absent: its height in dp, or 0 = no title. Only from
     *  [minH] tall (R2-M3: 165 dp), only when its one line ([titleW] dp) fits the text room [textW], and only when
     *  [left] (the height still free after the time row, when-line, label line and actions) holds the line: the
     *  layout's 22 dp, or the real line height [lineH] when that is taller (WidgetNext sets the view to it). vc14 drew
     *  "Next alar…" at font 1.5 and a ~29 dp line cut in the fixed 22 dp view at 2.0, on height alone. */
    fun nextTitleH(h: Int, minH: Int, left: Float, titleW: Float, lineH: Float, textW: Float): Int {
        val th = Math.max(22, Math.ceil(lineH.toDouble()).toInt())
        return if (h >= minH && titleW <= textW && left >= th) th else 0
    }

    /** F18 (14a2-N1): Skip / Undo shows only with what it acts on in view. Skip acts on the ring the big time shows,
     *  which is always drawn; Undo acts on the skipped ring, so only when the skip note ("Skips 6:18 PM") is drawn
     *  ([noteDrawn]) — vc14 showed Undo at font 1.5 with the note dropped for room. Hidden, not relabelled: "Undo
     *  skip" still wouldn't say which ring, and is wider; Undo stays on the app card and the Alarms widgets. */
    fun nextActionShown(undo: Boolean, noteDrawn: Boolean): Boolean = !undo || noteDrawn

    /** F18: the Next 2x2's action row — [action] = draw Skip / Undo, [switch] = draw the switch slot. */
    class NextActions(val action: Boolean, val switch: Boolean)

    /** F18: the "!" badge's width in the action row (widget_next_4: include, 48 dp). */
    const val NEXT_BADGE_W = 48f
    /** F18: the switch slot's width with its end margin (widget_next_4: w_n_swbox 48 dp + marginEnd 4). */
    const val NEXT_SWITCH_W = 52f

    /** F18 (14a2-N1): what the Next 2x2's action row ([rowW] dp = w - 16) draws, each item whole or not at all: the
     *  "!" badge when [badge] (an alarm may not ring: it always stays), then Skip / Undo ([actionW] = its drawn width,
     *  null = none) when it fits beside it, then the switch slot only when it fits whole after them — else no switch,
     *  like the Alarms 2x2's compactSwitch rule (the toggle is on the alarm's card in the app and on the 2x1 / wider
     *  widgets). vc14 at font 2.0: Undo 68.5 dp + slot 52 > 108, so the LinearLayout squeezed the switch to 39.5 dp. */
    fun nextActions(rowW: Float, badge: Boolean, actionW: Float?): NextActions {
        var used = if (badge) NEXT_BADGE_W else 0f
        val action = actionW != null && used + actionW <= rowW
        if (action && actionW != null) used += actionW
        return NextActions(action, used + NEXT_SWITCH_W <= rowW)
    }
}
