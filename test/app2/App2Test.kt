// Lane A2 (Wakelu 0.1.1) self-test of the app-side rules, run against the REAL compiled app classes
// (build-manual/check-a2/classes.jar from `tools/check.sh a2`) with android.jar stubs on the classpath — only pure code
// paths are called (DisplayRules, EditLogic, ListModel/ListOrder, SetAlarmRules, Engine). Compiled + run by
// tools/app2_test.sh. Prints FAIL lines + one summary line.
// Lane A3 (vc7): list-order rewritten for the flat "next ring" layout (R4-S4) + off-row order (R4-N4) + group tag rule;
// modes 1 / 2 compared with a verbatim copy of the 0.1.0 code; run by a3_test.sh against build-manual/check-a3.
// Lane A4 (vc8): + edit-busy (R5-S1: a busy one-off keeps its date in the editor; predict/save trace), group-off (R5-N1:
// GroupOffRules), busy-ids (R5-N3 / N2: SetAlarmRules.busyIds, MAKE_RING_BUSY); run by a4_test.sh against check-a4.
// 0.2 lane W: + widget-fit (the pure widget rules in widget/WidgetRules.kt: sole-cue states, medium() row kind, the 2x2
// row plan incl. its equality with 0.1.1's sizing when no row has a cue, the words-after-state tail, the redraw key).
// 0.2.0 fix lane F: + confirm-gate (R5 N4: ConfirmGate, Allow armed 500 ms after window focus) and days-off-log (HyperOS
// N-R2: DaysOffLog calendar detail notes + their parse, and that Changes still treats them as non-range / not undoable).
// 0.2.0 fix lane F2: + f2-edit-rules (X02EditRules: emulator QA BUG E1 the editor's Skip days off row follows the draft's
// days live and matches Engine.dayOffSkip; quick add never claims a skip for a one-off; BUG E2 the editor-result rule).
// 0.2.0 fix lane F3: + f3-rules (R5-delta S2: GroupOffRules.rearmPassedOneOff, the R3-S3 re-arm shared by group-on and
// delete-group-while-off; N1: SkipToastRule, "Last ring skipped · alarm off" when the skip switched the alarm off).
// 0.2.0 fix lane F4: + f4-links (emulator QA E4: a confirm-first deep link is dry-run with X02Data.apply first and only a
// request Allow could carry out gets the confirm screen — LinkFeedback.step; E5: the toast per result — message / pick;
// an add's confirm line names its own date — addDay; N1: an Every-N-hours interval in hours — X02Fmt.hoursParts).
// 0.2.0 fix lane F5: + f5-shown (emulator QA E6: a row's time and its day name ONE instant — DisplayRules.shown /
// shownAt / shownDate, the rule every widget row builder and the app's alarm card use) and f5-zh-title (emulator QA N5:
// the zh confirm title 「連結想要…」 has no word space after its subject — LinkFeedback.titleWho).
// 0.2.0 fix lane F6: + f6-answer (R5-delta2 S1 / N1 / N2: the one toast after the user's answer on the confirm screen —
// LinkFeedback.afterAnswer / mixedWhy, the expired-card rule allExpired / recheckIn, the "still waiting" check
// waitingLive on the real dedupe log, and the new strings in both languages) and f6-dst (N4: the DST-gap ring shows
// its real 3:00 AM on every surface — DisplayRules.shownAt is the wall clock of the ring, the Alarms header's rule).
// f5-shown's two DST-gap expectations moved from the set 2:30 to the real 3:00 with N4.
// 0.2.0 fix lane F7: + f7-widget (UX review R6 M1: a skipped Every-N-hours ring keeps its time in every widget form;
// M2/U2: the Next alarm widget's big time is the real next ring — WidgetCues), f7-zh-space (S2: zh verb + object with no
// word space — X02Fmt.objText) and f7-strings (S1/S3/NITs strings, M3 Dialogs.dangerNight + db_danger contrast).
// 0.2.0 lane EZ: + ez-zone-hop (data/ZoneHop.kt, QA-EMU E7/E8: the zone-hop settle before the due pass, lastZone).
// 0.2.0 fix lane F11: + f11-present (QA HyperOS vc13 NIT-1/2/3 through reflection + resources, so it also runs on a tree
// without the fix), f11-next-fit (the Next widget's cue first and whole: WidgetCues.cueLine / whenLine / fourText on lane
// W2's fit model, 2x2 + 2x1, EN + zh, 1.0 / 1.15 / 1.3), f11-desc (WidgetCues.nextDesc, one TalkBack rule) and f11-header
// (X02EditRules.headerSkipRing: the HOURLY editor header names the skipped ring in the list's words).
// 0.2.0 fix lane F13: + f13-edit-state / f13-save-restore (the editor's saved state keeps every Alarm field across a
// recreate, by reflection over Alarm's constructor; Save after a recreate of an Every-N-hours alarm changes only what the user
// changed), f13-dirty (every edited field asks on Back), f13-mini (the Clock 4x2 widget's lines: cue first and whole,
// WidgetCues.miniLine on lane W2's fit model) and f13-desc (their TalkBack text). F8's strings witness 784 -> 788.
// 0.2.0 fix lane F15 (UX review R6-delta): + f15-m1 (M1: the ring's day FIRST, then the cue, in the Clock 4x2 mini lines
// and the Next widget's when-line — WidgetCues.miniLine / whenLine — never a cue directly followed by the day), f15-s1
// (S1: zh 「暫停至明天」 / 「貪睡至上午 6:53」, no word space), f15-n5 (N5: the Next widget's skip note in the list's words
// "Skips 10:00 PM" / 「略過 22:00」), f15-n1 (N1: EditState.restore, the editor's saved state all or nothing), f15-n2 (N2:
// EditLogic.keepIdentity, Save keeps an existing alarm's uuid / createdBy) and f15-n8 (N8: Backup forgets the picked file
// before a restore runs — a source check: the Activity can't run here). f11-next-fit and f13-mini now build each cell
// WidgetHost.SLACK (2 dp) smaller, like the app (R6-delta N6), with M1's order and N5's cues; F15's fit models are in
// the internal notes. New tests reach new code by reflection, so they also run on a tree without F15.
// F15 follow-up Z-1 (emulator QA vc13): + f15-zh-obj (X02Fmt.objText: a zh date or count that runs straight into Chinese
// sits tight — 「休假日：新增11月16日 週一」 — while a clock time / Latin text keeps its one space — 「略過 22:00」, 「關閉 Gym」;
// every other argument the app passes through obj is unchanged, checked against F7's rule).
// 0.2.0 fix lane F17 (QA-EMU-vc13 font 1.3): + f17-w (every widget text size set in DIP through WidgetFit.size, never SP;
// WidgetRules.firstWhole: a state whole in one of its forms or none; WidgetRules.compactSwitch: the 2x2 drops its switch
// slot before a time's AM/PM is cut — on the Pixel-emulator cells measured from the vc13 node dumps + HyperOS / Samsung) and
// f17-zh (the skip / pause / do-work zh templates without word space, through X02Fmt.obj / objEnd at every call site).
// 0.2.0 fix lane F20 (QA-EMU-14b MUST-1): + f20-clock (the Sunrise clock built like the ring screen's — marker line +
// digits fitted to the width, ui/x02/BigClock — whole in EN / zh, 12 / 24 h, font 1.0-2.0 on the Pixel / HyperOS / Samsung /
// 320-dp cells; the Sunrise lines' keep / clipLabel rules; Still-up "time · label" ellipsis; x02a_sr_text zh spacing).
// 0.2.0 fix lane F21 (QA-EMU-17b F-17b-1): + f21-insets (no Window.getInsetsController() before the decor view exists:
// every insetsController use in app/src/main/java comes after setContentView or a bare `window.decorView` touch in the
// same function — StillUpActivity crashed with an NPE in DecorView.getWindowInsetsController on API 35).
import com.lulabs.wakelu.alarm.SetAlarmRules
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.backup.DeepLink
import com.lulabs.wakelu.backup.DeepLinks
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.AlarmView
import com.lulabs.wakelu.data.GroupOffRules
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02Engine
import com.lulabs.wakelu.data.ZoneHop
import com.lulabs.wakelu.daysoff.DayRange
import com.lulabs.wakelu.daysoff.DaysOffCalendar
import com.lulabs.wakelu.daysoff.Holidays
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.ui.edit.EditLogic
import com.lulabs.wakelu.ui.edit.X02EditRules
import com.lulabs.wakelu.ui.kit.DisplayRules
import com.lulabs.wakelu.ui.kit.DisplayRules.Countdown
import com.lulabs.wakelu.ui.main.ListMode
import com.lulabs.wakelu.ui.main.ListModel
import com.lulabs.wakelu.ui.main.Section
import com.lulabs.wakelu.ui.main.SkipToastRule
import com.lulabs.wakelu.ui.x02.ConfirmGate
import com.lulabs.wakelu.ui.x02.DaysOffLog
import com.lulabs.wakelu.ui.x02.LinkFeedback
import com.lulabs.wakelu.ui.x02.X02Fmt
import com.lulabs.wakelu.widget.WidgetCues
import com.lulabs.wakelu.widget.WidgetRules
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

var passes = 0
var fails = 0
val counts = LinkedHashMap<String, Int>()
var group = "misc"
fun check(name: String, got: Any?, want: Any?) {
    counts[group] = (counts[group] ?: 0) + 1
    if (got == want) passes++ else { fails++; println("FAIL [$group] $name: got=$got want=$want") }
}

val Z: ZoneId = ZoneId.of("America/Los_Angeles")
const val MIN = 60_000L
const val H = 60 * MIN
fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long = ZonedDateTime.of(y, mo, d, h, mi, s, 0, Z).toInstant().toEpochMilli()
fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(Z).toLocalDate()
fun d(m: Int, dd: Int): LocalDate = LocalDate.of(2026, m, dd)

fun countdownTests() {
    group = "countdown"
    val C = DisplayRules
    check("23:59", C.countdown(23 * H + 59 * MIN), Countdown(0, 23, 59, false))
    check("23:59:59.999", C.countdown(24 * H - 1), Countdown(0, 23, 59, false))
    check("24:00", C.countdown(24 * H), Countdown(1, 0, 0, false))
    check("0:00:30", C.countdown(30_000L), Countdown(0, 0, 0, true))
    check("0:00:59.999", C.countdown(59_999L), Countdown(0, 0, 0, true))
    check("0:01:00", C.countdown(MIN), Countdown(0, 0, 1, false))
    check("0:01:59.9", C.countdown(2 * MIN - 100), Countdown(0, 0, 1, false))
    check("1:00:00", C.countdown(H), Countdown(0, 1, 0, false))
    check("0:59:59.999", C.countdown(H - 1), Countdown(0, 0, 59, false))
    check("47:59", C.countdown(47 * H + 59 * MIN), Countdown(1, 23, 0, false))
    check("48:00", C.countdown(48 * H), Countdown(2, 0, 0, false))
    check("negative", C.countdown(-5_000L), Countdown(0, 0, 0, true))
    // QA V4-N1 scene: 07:30:15, the alarm is 07:30 tomorrow -> 23 h 59 min (0.1.0 said "1 day")
    check("V4-N1 07:30:15 -> 07:30 tomorrow", C.countdown(at(2026, 11, 9, 7, 30) - at(2026, 11, 8, 7, 30, 15)), Countdown(0, 23, 59, false))
    // editor toast split uses the same rule
    check("split 23:59:59.999", EditLogic.split(24 * H - 1), Triple(0L, 23L, 59L))
    check("split 47:59", EditLogic.split(47 * H + 59 * MIN), Triple(1L, 23L, 0L))
    check("split 6h11m+1ms", EditLogic.split((6 * 60 + 11) * MIN + 1), Triple(0L, 6L, 11L))
    // sweep: what's shown is never more than what's left, and never a whole unit less
    var bad = 0; var n = 0
    var ms = 0L
    while (ms <= 75 * H) {
        val c = C.countdown(ms); n++
        if (ms < MIN) { if (!c.underMinute) bad++ }
        else {
            val shown = (c.days * 24 + c.hours) * H + c.minutes * MIN
            val unit = if (c.days > 0) H else MIN
            if (c.underMinute || shown > ms || ms - shown >= unit || (c.days == 0L && ms >= 24 * H) || (c.days > 0 && c.minutes != 0L)) bad++
        }
        ms += 7_919L
    }
    check("sweep 0..75 h in 7.919 s steps ($n samples): bad", bad, 0)
}

fun oneOffTests() {
    group = "oneoff-label"
    val R = DisplayRules
    val now = at(2026, 11, 8, 9, 0)   // Sun Nov 8 2026 09:00 PT
    check("off, 10:00 still ahead -> today", R.oneOffDate(10, 0, null, null, now, Z), d(11, 8))
    check("off, 08:00 passed -> tomorrow", R.oneOffDate(8, 0, null, null, now, Z), d(11, 9))
    check("off, 09:00 == now -> tomorrow (strictly after)", R.oneOffDate(9, 0, null, null, now, Z), d(11, 9))
    check("on (ring today 10:00) == off", R.oneOffDate(10, 0, null, at(2026, 11, 8, 10, 0), now, Z), R.oneOffDate(10, 0, null, null, now, Z))
    check("on (ring tomorrow 08:00) == off", R.oneOffDate(8, 0, null, at(2026, 11, 9, 8, 0), now, Z), R.oneOffDate(8, 0, null, null, now, Z))
    check("future set date kept (off)", R.oneOffDate(7, 0, d(11, 20), null, now, Z), d(11, 20))
    check("set date today, time ahead", R.oneOffDate(10, 0, d(11, 8), null, now, Z), d(11, 8))
    check("set date today, time passed -> tomorrow", R.oneOffDate(8, 0, d(11, 8), null, now, Z), d(11, 9))
    check("stale set date -> day if switched on", R.oneOffDate(7, 0, d(11, 7), null, now, Z), d(11, 9))
    check("snoozed: occurrence 08:55 today", R.oneOffDate(8, 55, null, at(2026, 11, 8, 8, 55), now, Z), d(11, 8))
    check("staleDate(past)", SetAlarmRules.staleDate(Alarm(1, 7, 0, date = d(11, 7)), now, Z), true)
    check("staleDate(future)", SetAlarmRules.staleDate(Alarm(1, 7, 0, date = d(11, 20)), now, Z), false)
    check("staleDate(repeating)", SetAlarmRules.staleDate(Alarm(1, 7, 0, days = Days.WEEKDAYS, date = d(11, 7)), now, Z), false)
    // Engine consistency: an OFF one-off's label == the day the engine rings it after switching it on now
    // (AlarmRepo.setEnabled: stale date cleared, then Engine.onEnabled). Random times incl. both 2026 DST weekends.
    val rnd = Random(20261108)
    var bad = 0; var n = 0
    val bases = listOf(at(2026, 3, 7, 0, 0), at(2026, 3, 8, 0, 0), at(2026, 10, 31, 0, 0), at(2026, 11, 1, 0, 0), at(2026, 11, 8, 0, 0), at(2026, 6, 15, 0, 0))
    for (base in bases) for (k in 0 until 400) {
        val t = base + rnd.nextLong(0, 48 * H)
        val h = rnd.nextInt(24); val m = rnd.nextInt(60)
        val date: LocalDate? = when (rnd.nextInt(3)) { 0 -> null; 1 -> day(t).minusDays(rnd.nextLong(0, 3)); else -> day(t).plusDays(rnd.nextLong(0, 3)) }
        val a0 = Alarm(id = 1, hour = h, minute = m, date = date, enabled = false, armedAt = base - 10 * H)
        val s0 = AlarmState(alarmId = 1, watermark = base - 10 * H)
        val label = R.oneOffDate(h, m, date, null, t, Z)
        val a1 = if (SetAlarmRules.staleDate(a0, t, Z)) a0.copy(date = null) else a0
        val (a2, s2) = Engine.onEnabled(a1, s0, t)
        val ring = Engine.pendingRing(a2, null, s2, Z)
        n++
        if (ring == null || day(ring.occurrence) != label || ring.at <= t) { bad++; if (bad < 4) println("  mismatch h=$h m=$m date=$date t=${Instant.ofEpochMilli(t)} label=$label ring=${ring?.let { Instant.ofEpochMilli(it.at) }}") }
        // while ON, the label (with the engine's occurrence) is the same day
        if (ring != null && R.oneOffDate(h, m, a2.date, ring.occurrence, t, Z) != label) bad++
    }
    check("engine consistency ($n random cases): bad", bad, 0)
}

// ---------------------------------------------------------------- list order (Alarm tab)
fun v(id: Long, h: Int, m: Int, g: AlarmGroup? = null, next: Long? = null, kind: RingKind = RingKind.MAIN, enabled: Boolean = true,
      days: Int = 0, date: LocalDate? = null, paused: LocalDate? = null, label: String = ""): AlarmView =
    AlarmView(Alarm(id = id, hour = h, minute = m, days = days, date = date, enabled = enabled, label = label, groupId = g?.id ?: 0L,
        pausedUntil = paused), g, AlarmState(id), next?.let { Ring(id, it, it, 0, kind) }, null, null)

fun headerAt(views: List<AlarmView>): Long? = views.mapNotNull { it.next }.minByOrNull { it.at }?.at   // MainRender.updateHeader
fun firstCard(secs: List<Section>): AlarmView? = secs.firstOrNull { !it.headerOnly && it.items.isNotEmpty() }?.items?.first()
/** "-:3,1,2" = a card section; "^Work:4" = a Groups-block header (its members, not drawn as cards); "Work:4" = header + cards. */
fun shape(secs: List<Section>): String = secs.joinToString(" | ") { s ->
    (if (s.headerOnly) "^" else "") + (s.group?.name ?: "-") + ":" + s.items.joinToString(",") { it.alarm.id.toString() } }

/** Verbatim copy of the 0.1.0 / vc6 ListModel.sections for sortMode 1 and 2 (lane A3 must not change these). */
fun legacy12(views: List<AlarmView>, groups: List<AlarmGroup>, sortMode: Int): List<Section> {
    val byGroup = views.groupBy { v -> if (v.group != null && groups.any { it.id == v.alarm.groupId }) v.alarm.groupId else 0L }
    val out = ArrayList<Section>()
    byGroup[0L]?.let { if (it.isNotEmpty()) out.add(Section(null, it)) }
    val gs = when (sortMode) {
        1 -> groups.sortedWith(compareBy<AlarmGroup>({ g -> byGroup[g.id].orEmpty().minOfOrNull { it.alarm.hour * 60 + it.alarm.minute } ?: Int.MAX_VALUE }, { it.order }, { it.id }))
        else -> groups.sortedWith(compareBy<AlarmGroup>({ it.order }, { it.id }))
    }
    for (g in gs) out.add(Section(g, byGroup[g.id].orEmpty()))
    return out
}

fun listTests() {
    group = "list-order"
    val weekend = AlarmGroup(100, "Weekend", order = 0)
    val work = AlarmGroup(101, "Work", order = 1)
    val empty = AlarmGroup(102, "Empty", order = 2)
    val groups = listOf(work, empty, weekend)   // deliberately not in order
    val t0 = at(2026, 11, 8, 7, 36)            // Sun Nov 8 2026 07:36 PT
    fun S(vs: List<AlarmView>, gs: List<AlarmGroup> = groups, mode: Int = 0, now: Long = t0) = ListModel.sections(vs, gs, mode, now, Z)

    // R4-S4 — the vc6 HyperOS scene at 10:30: 10:45 today (group), 12:50 today (ungrouped),
    // 07:00 tomorrow (group). vc6 showed 10:45, 07:00, 12:50; the widget and now the app show 10:45, 12:50, 07:00.
    val tg = AlarmGroup(300, "測試群組")
    val n1030 = at(2026, 11, 8, 10, 30)
    val abc = listOf(v(31, 7, 0, tg, at(2026, 11, 9, 7, 0)), v(32, 12, 50, null, at(2026, 11, 8, 12, 50), label = "測試A"),
        v(33, 10, 45, tg, at(2026, 11, 8, 10, 45)))
    val sAbc = S(abc, listOf(tg), now = n1030)
    check("R4-S4 cards 10:45, 12:50, 07:00 then the Groups block", shape(sAbc), "-:33,32,31 | ^測試群組:33,31")
    check("R4-S4 card section is tagged, ungrouped", Triple(sAbc[0].tagged, sAbc[0].group, sAbc[0].headerOnly), Triple(true, null, false))
    check("R4-S4 first card = header", firstCard(sAbc)?.next?.at, headerAt(abc))

    // the 0.1.0 bug scene: header "8:00 AM in 24 m" but that Weekend alarm sat LAST under the ungrouped ones
    val views = listOf(
        v(1, 9, 0, null, at(2026, 11, 8, 9, 0)),
        v(2, 22, 0, null, at(2026, 11, 8, 22, 0)),
        v(3, 8, 0, weekend, at(2026, 11, 8, 8, 0)),
        v(4, 6, 30, work, at(2026, 11, 9, 6, 30)),
        v(5, 7, 0, null, null, enabled = false),
    )
    val s0 = S(views.shuffled(Random(1)))
    check("bug scene shape", shape(s0), "-:3,1,2,4,5 | ^Weekend:3 | ^Work:4 | ^Empty:")
    check("bug scene first card = header", firstCard(s0)?.next?.at, headerAt(views))
    check("Groups block in group order (order, id), empty group included", s0.filter { it.headerOnly }.map { it.group?.id }, listOf(100L, 101L, 102L))
    // sort modes 1 and 2: exactly the 0.1.0 sections (no tags, no Groups block)
    check("sortMode 1 = 0.1.0", S(views, mode = 1), legacy12(views, groups, 1))
    check("sortMode 2 = 0.1.0", S(views, mode = 2), legacy12(views, groups, 2))
    check("sortMode 1 shape", shape(S(views, mode = 1)), "-:1,2,5 | Work:4 | Weekend:3 | Empty:")
    check("sortMode 2 shape", shape(S(views, mode = 2)), "-:1,2,5 | Weekend:3 | Work:4 | Empty:")
    check("sortMode 1/2 never tagged / header-only", (S(views, mode = 1) + S(views, mode = 2)).any { it.tagged || it.headerOnly }, false)
    check("unknown sortMode -> next ring", shape(S(views, mode = 7)), shape(s0))
    // structure key: layout change is a rebuild; same input in another order is not; collapse doesn't matter in mode 0
    check("structureKey mode 0 vs mode 2", ListModel.structureKey(s0, ListMode.NORMAL) != ListModel.structureKey(S(views, mode = 2), ListMode.NORMAL), true)
    check("structureKey stable for same input", ListModel.structureKey(s0, ListMode.NORMAL), ListModel.structureKey(S(views.reversed()), ListMode.NORMAL))
    val wCol = weekend.copy(collapsed = true)
    val colViews = views.map { if (it.group == weekend) it.copy(group = wCol) else it }
    check("mode 0: collapsed flag ignored (same key)", ListModel.structureKey(S(colViews, listOf(work, empty, wCol)), ListMode.NORMAL), ListModel.structureKey(s0, ListMode.NORMAL))
    check("mode 2: collapsed flag still rebuilds", ListModel.structureKey(S(colViews, listOf(work, empty, wCol), 2), ListMode.NORMAL) != ListModel.structureKey(S(views, mode = 2), ListMode.NORMAL), true)
    // snoozed alarm: its snooze ring (7:40) sorts it first; header says the same instant
    val snz = views + v(6, 6, 0, work, at(2026, 11, 8, 7, 40), RingKind.SNOOZE)
    val s1 = S(snz)
    check("snoozed first", firstCard(s1)?.alarm?.id, 6L)
    check("snoozed = header", firstCard(s1)?.next?.at, headerAt(snz))
    check("snoozed: Work block lists its members in ring order", shape(s1.filter { it.group == work }), "^Work:6,4")
    // series ring (7:50 after the 7:30 main ring) on an ungrouped alarm
    val ser = views + v(7, 7, 30, null, at(2026, 11, 8, 7, 50), RingKind.SERIES)
    check("series first", firstCard(S(ser))?.alarm?.id, 7L)
    // skipped repeating alarm: next = the ring after the skipped one (tomorrow 7:45) -> sorts by that
    val sk = views + v(8, 7, 45, weekend, at(2026, 11, 9, 7, 45))
    check("skipped sorts by its next ring", shape(S(sk)), "-:3,1,2,4,8,5 | ^Weekend:3,8 | ^Work:4 | ^Empty:")

    // R4-N4 — rows without a ring follow the ringing ones by the ring they WOULD have if switched on, not time of day
    val off = listOf(v(1, 9, 0), v(2, 6, 0), v(3, 8, 0, weekend), v(4, 6, 30, work))   // all off one-offs, 07:36 now
    check("all off: 08:00 today, 09:00 today, 06:00 tomorrow, 06:30 tomorrow", shape(S(off)), "-:3,1,2,4 | ^Weekend:3 | ^Work:4 | ^Empty:")
    check("all off header", headerAt(off), null)
    // group switched off (vc6 at 10:30: 07:00 明天 sat above 10:45 今天)
    val gOff = tg.copy(enabled = false)
    val goScene = listOf(v(41, 7, 0, gOff, null), v(42, 10, 45, gOff, null), v(43, 12, 50, null, at(2026, 11, 8, 12, 50)))
    check("R4-N4 group off: 12:50 rings, then 10:45 today, 07:00 tomorrow", shape(S(goScene, listOf(gOff), now = n1030)), "-:43,42,41 | ^測試群組:42,41")
    val wOff = weekend.copy(enabled = false)
    val go = listOf(v(1, 9, 0, null, at(2026, 11, 8, 9, 0)), v(3, 8, 0, wOff, null), v(4, 6, 30, work, at(2026, 11, 9, 6, 30)))
    check("group off after the ringing ones", shape(S(go, listOf(wOff, work, empty))), "-:1,4,3 | ^Weekend:3 | ^Work:4 | ^Empty:")
    // repeating / dated / paused rows without a ring (Sun Nov 8 07:36)
    val R = DisplayRules
    check("dayIfOn weekdays 07:00 -> Mon Nov 9", R.dayIfOn(7, 0, Days.WEEKDAYS, null, null, t0, Z), d(11, 9))
    check("dayIfOn weekend 08:00 -> today", R.dayIfOn(8, 0, Days.WEEKEND, null, null, t0, Z), d(11, 8))
    check("dayIfOn weekend 07:00 (passed) -> Sat Nov 14", R.dayIfOn(7, 0, Days.WEEKEND, null, null, t0, Z), d(11, 14))
    check("dayIfOn paused until Fri Nov 20 -> Nov 20", R.dayIfOn(7, 0, Days.WEEKDAYS, null, d(11, 20), t0, Z), d(11, 20))
    check("dayIfOn pause in the past ignored", R.dayIfOn(7, 0, Days.WEEKDAYS, null, d(11, 1), t0, Z), d(11, 9))
    check("dayIfOn one-off dated Nov 20", R.dayIfOn(7, 0, 0, d(11, 20), null, t0, Z), d(11, 20))
    check("dayIfOn one-off stale date -> next h:mm", R.dayIfOn(7, 0, 0, d(11, 7), null, t0, Z), d(11, 9))
    check("offRank today 08:00 = time of day", R.offRank(8, 0, 0, null, null, t0, Z), 480)
    check("offRank tomorrow 06:00", R.offRank(6, 0, 0, null, null, t0, Z), 1440 + 360)
    val mixed = listOf(v(51, 7, 0, days = Days.WEEKDAYS, enabled = false), v(52, 8, 0, days = Days.WEEKEND, enabled = false),
        v(53, 6, 0, days = Days.EVERY_DAY, enabled = false, paused = d(11, 20)), v(54, 23, 0, date = d(11, 10), enabled = false),
        v(55, 7, 30, days = Days.WEEKEND, enabled = false))
    check("off rows by would-be day: Sun 08:00, Mon 07:00, Tue 23:00, Sat 07:30, Nov 20 06:00", shape(S(mixed, emptyList())), "-:52,51,54,55,53")
    // engine consistency: an off repeating alarm's would-be day == the day the engine rings it after switching it on
    val rnd0 = Random(20261108)
    var badE = 0; var nE = 0
    val bases = listOf(at(2026, 3, 7, 0, 0), at(2026, 3, 8, 0, 0), at(2026, 10, 31, 0, 0), at(2026, 11, 1, 0, 0), at(2026, 11, 8, 0, 0), at(2026, 6, 15, 0, 0))
    for (base in bases) for (k in 0 until 300) {
        val t = base + rnd0.nextLong(0, 48 * H)
        val h = rnd0.nextInt(24); val m = rnd0.nextInt(60)
        val days = rnd0.nextInt(1, 128)
        val paused: LocalDate? = when (rnd0.nextInt(3)) { 0 -> null; 1 -> day(t).minusDays(rnd0.nextLong(0, 3)); else -> day(t).plusDays(rnd0.nextLong(0, 10)) }
        val a0 = Alarm(id = 1, hour = h, minute = m, days = days, pausedUntil = paused, enabled = false, armedAt = base - 10 * H)
        val (a2, s2) = Engine.onEnabled(a0, AlarmState(alarmId = 1, watermark = base - 10 * H), t)
        val ring = Engine.pendingRing(a2, null, s2, Z)
        nE++
        val want = R.dayIfOn(h, m, days, null, paused, t, Z)
        if (ring == null || day(ring.occurrence) != want) { badE++; if (badE < 4) println("  dayIfOn mismatch h=$h m=$m days=$days paused=$paused t=${Instant.ofEpochMilli(t)} want=$want ring=${ring?.let { Instant.ofEpochMilli(it.occurrence) }}") }
    }
    check("dayIfOn = engine's ring day when switched on ($nE random repeating cases): bad", badE, 0)

    // the card's group tag (sort "next ring"): left out when it repeats the label or the days word (R4-N1 rule)
    val L = ListModel
    check("tag shown", L.tagFor("Work", "", "Weekdays"), "Work")
    check("tag trimmed", L.tagFor("  測試群組 ", "", "今天"), "測試群組")
    check("tag = days word (en, trailing s)", L.tagFor("Weekend", "", "Weekends"), null)
    check("tag = days word (en, reversed s)", L.tagFor("Weekends", "", "Weekend"), null)
    check("tag = days word (zh)", L.tagFor("週末", "", "週末"), null)
    check("tag = days word, case", L.tagFor("every day", "", "Every day"), null)
    check("tag = label", L.tagFor("Gym", " gym ", "Today"), null)
    check("no group", L.tagFor(null, "", "Today"), null)
    check("blank group name", L.tagFor("  ", "", "Today"), null)
    check("repeating card (no days word shown, AlarmCardBind passes \"\")", L.tagFor("Weekend", "", ""), "Weekend")
    check("one-letter group 's' with no days word", L.tagFor("s", "", ""), "s")

    // only empty groups / nothing
    check("no alarms", shape(S(emptyList())), "^Weekend: | ^Work: | ^Empty:")
    check("no alarms, no groups", S(emptyList(), emptyList()).size, 0)
    check("unknown group id counts as ungrouped", shape(S(listOf(v(9, 5, 0, AlarmGroup(555, "Gone"), at(2026, 11, 9, 5, 0))))), "-:9 | ^Weekend: | ^Work: | ^Empty:")

    // property: random lists. Mode 0: one tagged card section first (every alarm exactly once, rings ascending, ringing
    // before ringless, ringless by would-be ring), then a header-only section per group in (order, id) whose members are
    // exactly its alarms in card order; first card = header. Modes 1 / 2 = the 0.1.0 code.
    val rnd = Random(81108)
    var bad = 0; var n = 0
    repeat(3000) {
        val gs = (0 until rnd.nextInt(0, 5)).map { AlarmGroup(200L + it, "G$it", enabled = rnd.nextInt(5) != 0, order = rnd.nextInt(4), collapsed = rnd.nextBoolean()) }
        val vs = (0 until rnd.nextInt(0, 12)).map { i ->
            val g = if (gs.isNotEmpty() && rnd.nextBoolean()) gs[rnd.nextInt(gs.size)] else if (rnd.nextInt(8) == 0) AlarmGroup(999, "Gone") else null
            val ringing = rnd.nextInt(4) != 0 && g?.enabled != false
            val nx = if (ringing) t0 + rnd.nextLong(1, 72) * 15 * MIN else null
            val days = if (rnd.nextBoolean()) rnd.nextInt(1, 128) else 0
            val date = if (days == 0 && rnd.nextInt(3) == 0) d(11, rnd.nextInt(5, 15)) else null
            val paused = if (days != 0 && rnd.nextInt(4) == 0) d(11, rnd.nextInt(5, 25)) else null
            v(i + 1L, rnd.nextInt(24), rnd.nextInt(60), g, nx, if (rnd.nextInt(6) == 0) RingKind.SNOOZE else RingKind.MAIN,
                enabled = ringing || rnd.nextBoolean(), days = days, date = date, paused = paused)
        }
        val secs = S(vs.shuffled(rnd), gs)
        n++
        val cardSecs = secs.filter { !it.headerOnly }
        val cards = cardSecs.flatMap { it.items }
        if (vs.isEmpty()) { if (cardSecs.isNotEmpty()) bad++ }
        else if (cardSecs.size != 1 || secs[0] !== cardSecs[0] || !cardSecs[0].tagged || cardSecs[0].group != null) bad++
        if (cards.map { it.alarm.id }.sorted() != vs.map { it.alarm.id }.sorted()) bad++
        val blocks = secs.filter { it.headerOnly }
        if (blocks.map { it.group?.id } != gs.sortedWith(compareBy<AlarmGroup>({ it.order }, { it.id })).map { it.id }) bad++
        if (secs.any { it.headerOnly && it.tagged }) bad++
        if (secs.indexOfFirst { it.headerOnly }.let { it >= 0 && secs.drop(it).any { s -> !s.headerOnly } }) bad++
        for (b in blocks) if (b.items != cards.filter { it.alarm.groupId == b.group?.id && it.group != null }) bad++
        if (headerAt(vs) != null && firstCard(secs)?.next?.at != headerAt(vs)) bad++
        val ats = cards.mapNotNull { it.next?.at }; if (ats != ats.sorted()) bad++
        val ringFlags = cards.map { it.next != null }; if (ringFlags != ringFlags.sortedDescending()) bad++
        val ranks = cards.filter { it.next == null }.map { R.offRank(it.alarm.hour, it.alarm.minute, it.alarm.days, it.alarm.date, it.alarm.pausedUntil, t0, Z) }
        if (ranks != ranks.sorted()) bad++
        for (mode in 1..2) if (S(vs, gs, mode) != legacy12(vs, gs, mode)) bad++
    }
    check("property ($n random lists): bad", bad, 0)
}

// ---------------------------------------------------------------- SET_ALARM from another app (R1 N4)
fun setAlarmTests() {
    group = "set-alarm"
    val now = at(2026, 11, 8, 9, 0)   // Sun Nov 8 09:00
    val gOn = AlarmGroup(50, "On")
    val gOff = AlarmGroup(51, "Off", enabled = false)
    val groups = listOf(gOn, gOff)
    val wk = Alarm(id = 1, hour = 7, minute = 0, days = Days.WEEKDAYS, armedAt = now - 100 * H)
    // match rules
    check("match paused weekday", SetAlarmRules.match(listOf(wk.copy(pausedUntil = d(11, 20))), groups, 7, 0, Days.WEEKDAYS, "", now, Z)?.id, 1L)
    check("no match: other label", SetAlarmRules.match(listOf(wk.copy(label = "Gym")), groups, 7, 0, Days.WEEKDAYS, "", now, Z), null)
    check("no match: days differ", SetAlarmRules.match(listOf(wk), groups, 7, 0, 0, "", now, Z), null)
    check("no match: group off", SetAlarmRules.match(listOf(wk.copy(groupId = 51)), groups, 7, 0, Days.WEEKDAYS, "", now, Z), null)
    check("match: group on", SetAlarmRules.match(listOf(wk.copy(groupId = 50)), groups, 7, 0, Days.WEEKDAYS, "", now, Z)?.id, 1L)
    check("no match: test alarm", SetAlarmRules.match(listOf(wk.copy(isTest = true)), groups, 7, 0, Days.WEEKDAYS, "", now, Z), null)
    val one = Alarm(id = 2, hour = 7, minute = 0, enabled = false, armedAt = now - 30 * H)
    check("no match: one-off for a later date", SetAlarmRules.match(listOf(one.copy(date = d(11, 20))), groups, 7, 0, 0, "", now, Z), null)
    check("match: one-off with a used date", SetAlarmRules.match(listOf(one.copy(date = d(11, 7))), groups, 7, 0, 0, "", now, Z)?.id, 2L)
    check("match: plain one-off", SetAlarmRules.match(listOf(one), groups, 7, 0, 0, "", now, Z)?.id, 2L)
    // 0.1.1 coordinator (R3 S2): a one-off dated exactly the next h:mm matches (0.1.0 did; a duplicate would ring twice)
    check("match: one-off dated tomorrow = the next 07:00", SetAlarmRules.match(listOf(one.copy(date = d(11, 9))), groups, 7, 0, 0, "", now, Z)?.id, 2L)
    val one10 = one.copy(hour = 10, minute = 0)
    check("match: one-off dated today 10:00 (still ahead)", SetAlarmRules.match(listOf(one10.copy(date = d(11, 8))), groups, 10, 0, 0, "", now, Z)?.id, 2L)
    check("no match: one-off dated tomorrow 10:00 (today's 10:00 comes first)", SetAlarmRules.match(listOf(one10.copy(date = d(11, 9))), groups, 10, 0, 0, "", now, Z), null)
    check("no match: one-off dated the day after tomorrow", SetAlarmRules.match(listOf(one.copy(date = d(11, 10))), groups, 7, 0, 0, "", now, Z), null)
    // 0.1.1 coordinator (R3 M1/S1): busy one-offs never match; repeating alarms are never busy
    check("no match: busy (ringing / snoozed) one-off", SetAlarmRules.match(listOf(one), groups, 7, 0, 0, "", now, Z, busy = setOf(2L)), null)
    check("match: busy set names another alarm", SetAlarmRules.match(listOf(one), groups, 7, 0, 0, "", now, Z, busy = setOf(9L))?.id, 2L)
    val rMain = Ring(2, now + 22 * H, now + 22 * H, 0, RingKind.MAIN)
    check("busy: ringing one-off", SetAlarmRules.busyOneOff(one, true, null, now), true)
    check("busy: snoozed one-off", SetAlarmRules.busyOneOff(one, false, Ring(2, now + 5 * MIN, now - 10 * MIN, -1, RingKind.SNOOZE), now), true)
    check("busy: series ring pending", SetAlarmRules.busyOneOff(one, false, Ring(2, now + 5 * MIN, now - 5 * MIN, 1, RingKind.SERIES), now), true)
    check("busy: due main ring not fired yet", SetAlarmRules.busyOneOff(one, false, Ring(2, now, now, 0, RingKind.MAIN), now), true)
    check("not busy: main ring ahead", SetAlarmRules.busyOneOff(one, false, rMain, now), false)
    check("not busy: idle one-off", SetAlarmRules.busyOneOff(one, false, null, now), false)
    check("not busy: ringing repeating alarm", SetAlarmRules.busyOneOff(wk, true, Ring(1, now + 22 * H, now + 22 * H, 0, RingKind.MAIN), now), false)

    fun after(a: Alarm, s: AlarmState): Pair<Alarm, AlarmState> {
        val pending = Engine.pendingRing(a, null, s, Z) != null
        return SetAlarmRules.madeToRing(a, s, pending, now, Z)
    }
    fun ringAt(p: Pair<Alarm, AlarmState>): Long? = Engine.pendingRing(p.first, null, p.second, Z)?.at

    // paused weekday alarm (until Nov 20) -> rings Mon Nov 9 07:00, pause cleared
    val sWk = AlarmState(1, watermark = now - H)
    check("paused: before = Nov 20", ringAt(wk.copy(pausedUntil = d(11, 20)) to sWk), at(2026, 11, 20, 7, 0))
    val p1 = after(wk.copy(pausedUntil = d(11, 20)), sWk)
    check("paused -> rings Mon 07:00", ringAt(p1), at(2026, 11, 9, 7, 0))
    check("paused -> pausedUntil null", p1.first.pausedUntil, null)
    check("paused -> watermark >= now", p1.second.watermark >= now, true)
    // skipped weekday alarm (skip of Mon Nov 9 07:00, made by the engine) -> rings Mon 07:00 again
    val sk = Engine.skipNextWithState(wk, null, sWk, now, Z)!!
    check("skip: before = Tue 07:00", ringAt(sk), at(2026, 11, 10, 7, 0))
    val p2 = after(sk.first, sk.second)
    check("skipped -> rings Mon 07:00", ringAt(p2), at(2026, 11, 9, 7, 0))
    check("skipped -> skip cleared", p2.first.skipOccurrence, 0L)
    // paused AND skipped AND off
    val p3 = after(sk.first.copy(enabled = false, pausedUntil = d(11, 30)), sk.second)
    check("off+paused+skipped -> on, Mon 07:00", Triple(p3.first.enabled, p3.first.pausedUntil, ringAt(p3)), Triple(true, null, at(2026, 11, 9, 7, 0)))
    // off one-off -> rings at the next 07:00 (tomorrow; it's 09:00 now)
    val p4 = after(one, AlarmState(2, watermark = now - 30 * H))
    check("off one-off -> on, tomorrow 07:00", Pair(p4.first.enabled, ringAt(p4)), Pair(true, at(2026, 11, 9, 7, 0)))
    // one-off with a used date (rang Sat Nov 7) -> date cleared, rings tomorrow 07:00
    val p5 = after(one.copy(date = d(11, 7)), AlarmState(2, watermark = at(2026, 11, 7, 7, 0)))
    check("used-date one-off -> date null + tomorrow 07:00", Pair(p5.first.date, ringAt(p5)), Pair(null, at(2026, 11, 9, 7, 0)))
    // enabled one-off that can't ring any more (watermark past its occurrence) -> re-armed to the next 07:00
    val p6 = after(one.copy(enabled = true), AlarmState(2, watermark = now))
    check("finished-but-on one-off -> tomorrow 07:00", ringAt(p6), at(2026, 11, 9, 7, 0))
    // already fine: nothing changes
    val fine = wk to sWk
    check("ringing alarm unchanged", after(fine.first, fine.second), fine)
    // a pending snooze is never dropped (one-off rang at 08:55 on its set date, snoozed to 09:05)
    val snA = Alarm(id = 3, hour = 8, minute = 55, date = d(11, 8), enabled = true, armedAt = now - 2 * H)
    val snS = AlarmState(3, watermark = at(2026, 11, 8, 8, 55), snoozeUntil = at(2026, 11, 8, 9, 5), snoozeCount = 1, snoozeOccurrence = at(2026, 11, 8, 8, 55))
    val p7 = after(snA, snS)
    check("snoozed one-off kept (date, snooze)", Triple(p7.first.date, p7.second.snoozeUntil, ringAt(p7)), Triple(d(11, 8), at(2026, 11, 8, 9, 5), at(2026, 11, 8, 9, 5)))
    // watermark never moves back (random states), EXCEPT a switch-on (off, or an idle one-off): a FRESH ARMING sets it to
    // now (1.0 FXF F1), so a clock change that left the watermark ahead can't strand the alarm
    val rnd = Random(4)
    var bad = 0
    repeat(500) {
        val a = wk.copy(enabled = rnd.nextBoolean(), pausedUntil = if (rnd.nextBoolean()) d(11, 8 + rnd.nextInt(20)) else null,
            skipOccurrence = if (rnd.nextBoolean()) at(2026, 11, 9 + rnd.nextInt(3), 7, 0) else 0L, days = if (rnd.nextBoolean()) Days.WEEKDAYS else 0)
        val s = AlarmState(1, watermark = now - rnd.nextLong(0, 50 * H) + rnd.nextLong(0, 2 * H))
        val p = after(a, s)
        val switchedOn = !a.enabled || (a.days == 0 && Engine.pendingRing(a, null, s, Z) == null)
        val wmOk = p.second.watermark >= s.watermark || (switchedOn && p.second.watermark == now)
        if (!wmOk || p.second.watermark < minOf(s.watermark, now) || !p.first.enabled || p.first.pausedUntil != null || p.first.skipOccurrence != 0L) bad++
        val r = ringAt(p)
        if (r == null || r <= now) bad++
    }
    check("random 500: on, unpaused, unskipped, rings after now, watermark monotonic except a fresh arming (= now): bad", bad, 0)
}

// ---------------------------------------------------------------- vc8 lane A4: editor + busy one-off (R5-S1)
// EditAlarmActivity, step by step: original = EditLogic.normalizeLoaded(stored, now, zone, busy) with busy =
// AlarmRepo.setAlarmBusy(..).contains(id) (= SetAlarmRules.busyIds with the pending ring); draft = original; the label
// field changes; toSave() = draft.copy(label, enabled = true); predict() = Engine.onEdited(stored, toSave, state, now) +
// Engine.nextRing(.., after now); AlarmRepo.save → RepoOps.edited = Engine.onEdited(stored, toSave, state, now).
fun editBusyTests() {
    group = "edit-busy"
    val now = at(2026, 11, 8, 9, 0)   // Sun Nov 8 09:00
    val o = at(2026, 11, 8, 8, 55)
    // R5-S1 scene: a one-off explicitly dated TODAY 08:55 rang and was snoozed to 09:05
    val a = Alarm(id = 3, hour = 8, minute = 55, date = d(11, 8), enabled = true, armedAt = now - 2 * H, label = "Old")
    val snooze = at(2026, 11, 8, 9, 5)
    val sSn = AlarmState(3, watermark = o, snoozeUntil = snooze, snoozeCount = 1, snoozeOccurrence = o)
    fun busyIds(al: Alarm, s: AlarmState, ringing: Boolean, t: Long): Set<Long> =
        SetAlarmRules.busyIds(listOf(al), if (ringing) setOf(al.id) else emptySet(), t) { Engine.pendingRing(it, null, s, Z) }
    fun trace(stored: Alarm, s: AlarmState, busy: Boolean, t: Long): Triple<Boolean, Ring?, AlarmState> {
        val orig = EditLogic.normalizeLoaded(stored, t, Z, busy)
        val toSave = orig.copy(label = "New", enabled = true)
        val (na, ns) = Engine.onEdited(stored, toSave, s, t)
        return Triple(EditLogic.timingChanged(stored, toSave), Engine.nextRing(na, null, ns, t, Z), ns)
    }
    check("snoozed dated-today one-off is busy", busyIds(a, sSn, false, now), setOf(3L))
    check("busy -> normalizeLoaded returns it unchanged", EditLogic.normalizeLoaded(a, now, Z, busy = true), a)
    check("not busy -> date cleared as before", EditLogic.normalizeLoaded(a, now, Z, busy = false), a.copy(date = null))
    check("default (3 args, WheelMathTest's call) = not busy", EditLogic.normalizeLoaded(a, now, Z), a.copy(date = null))
    check("busy, future date: kept either way", EditLogic.normalizeLoaded(a.copy(date = d(11, 20)), now, Z, busy = false).date, d(11, 20))
    // predict + save trace, busy (the fix): no timing change, snooze kept, next ring = the snooze
    val t1 = trace(a, sSn, true, now)
    check("S1 label-only save (busy): no timing change", t1.first, false)
    check("S1 label-only save (busy): snoozeUntil kept", t1.third.snoozeUntil, snooze)
    check("S1 label-only save (busy): state untouched", t1.third, sSn)
    check("S1 label-only save (busy): predict ring = the 09:05 snooze", t1.second?.let { it.kind to it.at }, RingKind.SNOOZE to snooze)
    // the vc7 path (date cleared although busy) = the R5-S1 bug, kept as a witness
    val t0 = trace(a, sSn, false, now)
    check("vc7 path: date change = timing change", t0.first, true)
    check("vc7 path: snooze dropped", t0.third.snoozeUntil, 0L)
    check("vc7 path: next ring tomorrow 08:55", t0.second?.at, at(2026, 11, 9, 8, 55))
    // mid-series: dated today 08:50, then every 5 min x 3 (08:55, 09:00, 09:05); the 09:00 ring was dismissed
    val tS = at(2026, 11, 8, 9, 2)
    val aSe = Alarm(id = 4, hour = 8, minute = 50, date = d(11, 8), enabled = true, armedAt = now - 2 * H, series = Series(5, 3))
    val sSe = AlarmState(4, watermark = at(2026, 11, 8, 9, 0), snoozeOccurrence = at(2026, 11, 8, 8, 50))
    check("mid-series dated-today one-off is busy", busyIds(aSe, sSe, false, tS), setOf(4L))
    check("mid-series busy -> unchanged", EditLogic.normalizeLoaded(aSe, tS, Z, true), aSe)
    val t2 = trace(aSe, sSe, true, tS)
    check("mid-series label save: next = series ring 09:05 (index 3)", t2.second?.let { Triple(it.kind, it.at, it.index) },
        Triple(RingKind.SERIES, at(2026, 11, 8, 9, 5), 3))
    check("mid-series label save: state untouched", t2.third, sSe)
    // ringing (08:55 fired, not answered yet): busy; the engine has no ring after now, so keepsBusyRing lets a
    // label-only Save through (no "won't ring"), a time edit still gets the old refusal
    val sRing = AlarmState(3, watermark = o, snoozeOccurrence = o)
    check("ringing one-off is busy", busyIds(a, sRing, true, now), setOf(3L))
    val t3 = trace(a, sRing, true, now)
    check("ringing label save: no ring after now", t3.second, null)
    check("ringing label save: state untouched", t3.third, sRing)
    check("keepsBusyRing: busy + label edit -> Save allowed", EditLogic.keepsBusyRing(a, a.copy(label = "New", enabled = true)) { true }, true)
    // vc9 coordinator (R6-N1): a timing edit of the busy dated-today one-off clears the kept date when stale for the new h:mm
    check("R6-N1 earlier h:mm (08:30) -> date cleared (tomorrow)", EditLogic.dateForTimingEdit(a, a.copy(hour = 8, minute = 30), now, Z).date, null)
    check("R6-N1 earlier h:mm -> next ring tomorrow 08:30", run {
        val e = EditLogic.dateForTimingEdit(a, a.copy(hour = 8, minute = 30), now, Z).copy(enabled = true)
        val (na, ns) = Engine.onEdited(a, e, sSn, now); Engine.nextRing(na, null, ns, now, Z)?.at }, at(2026, 11, 9, 8, 30))
    check("R6-N1 later h:mm today (10:00) -> date kept", EditLogic.dateForTimingEdit(a, a.copy(hour = 10, minute = 0), now, Z).date, d(11, 8))
    check("R6-N1 label-only -> unchanged (snooze kept)", EditLogic.dateForTimingEdit(a, a.copy(label = "New"), now, Z), a.copy(label = "New"))
    check("R6-N1 user picked another date -> unchanged", EditLogic.dateForTimingEdit(a, a.copy(hour = 8, minute = 30, date = d(11, 9)), now, Z).date, d(11, 9))
    check("R6-N1 series edit -> stale date cleared", EditLogic.dateForTimingEdit(aSe, aSe.copy(series = Series(10, 2)), tS, Z).date, null)
    check("keepsBusyRing: busy + time edit -> refused as before", EditLogic.keepsBusyRing(a, a.copy(hour = 8, minute = 30, enabled = true)) { true }, false)
    check("keepsBusyRing: not busy -> refused as before", EditLogic.keepsBusyRing(a, a.copy(label = "New", enabled = true)) { false }, false)
    check("keepsBusyRing: new alarm -> no", EditLogic.keepsBusyRing(null, a) { true }, false)
    check("keepsBusyRing: stored off -> switching on is a timing change", EditLogic.keepsBusyRing(a.copy(enabled = false), a) { true }, false)
    var asked = 0
    EditLogic.keepsBusyRing(a, a.copy(hour = 7, enabled = true)) { asked++; true }
    check("keepsBusyRing: busy not computed for a timing edit", asked, 0)
    // label saved during the ring, then Dismiss: off, exactly like Dismiss without the edit (vc7 said "rings in 23 h")
    val (ea, es) = Engine.onEdited(a, a.copy(label = "New", enabled = true), sRing, now)
    val dis = Engine.onRingResolved(ea, null, es, Ring(3, o, o, 0, RingKind.MAIN), RingOutcome.DISMISS, now + MIN, Z)
    val disPlain = Engine.onRingResolved(a, null, sRing, Ring(3, o, o, 0, RingKind.MAIN), RingOutcome.DISMISS, now + MIN, Z)
    check("ringing label save + Dismiss == Dismiss alone (enabled, state)", Pair(dis.first.enabled, dis.second), Pair(disPlain.first.enabled, disPlain.second))
    // renormalized: busy at open, idle later (snooze dismissed while the editor stayed open)
    val draft = a.copy(label = "Edited")
    check("renormalized: still busy -> unchanged", EditLogic.renormalized(a, draft, now, Z, true), a to draft)
    check("renormalized: idle -> both dates cleared", EditLogic.renormalized(a, draft, now, Z, false), a.copy(date = null) to draft.copy(date = null))
    val picked = draft.copy(date = d(11, 20))
    check("renormalized: user picked another date -> draft kept", EditLogic.renormalized(a, picked, now, Z, false), a.copy(date = null) to picked)
    val fut = a.copy(date = d(11, 20))
    check("renormalized: future date -> unchanged", EditLogic.renormalized(fut, fut, now, Z, false), fut to fut)
    val wk = Alarm(id = 9, hour = 7, minute = 0, days = Days.WEEKDAYS)
    check("renormalized: repeating -> unchanged", EditLogic.renormalized(wk, wk, now, Z, false), wk to wk)
    // ... and then a label-only Save of the now switched-off one-off rings tomorrow 08:55 (an idle one's vc7 behaviour);
    // without the re-check the kept date would make Save refuse ("won't ring")
    val stOff = a.copy(enabled = false)
    val sOff = AlarmState(3, watermark = snooze, snoozeOccurrence = o)
    val (_, rd) = EditLogic.renormalized(a, draft, now + 10 * MIN, Z, false)
    val (na2, ns2) = Engine.onEdited(stOff, rd.copy(enabled = true), sOff, now + 10 * MIN)
    check("after renormalized: Save -> rings tomorrow 08:55", Engine.nextRing(na2, null, ns2, now + 10 * MIN, Z)?.at, at(2026, 11, 9, 8, 55))
    val (na3, ns3) = Engine.onEdited(stOff, draft.copy(enabled = true), sOff, now + 10 * MIN)
    check("without it: no ring (Save refused)", Engine.nextRing(na3, null, ns3, now + 10 * MIN, Z), null)
    check("without it: not a kept busy ring", EditLogic.keepsBusyRing(stOff, draft.copy(enabled = true)) { false }, false)
}

// ---------------------------------------------------------------- vc8 lane A4: group switched off while a member rings (R5-N1)
fun groupOffTests() {
    group = "group-off"
    val o = at(2026, 11, 8, 9, 0)
    val now = o + MIN
    val g = AlarmGroup(60, "Morning")
    val one = Alarm(id = 1, hour = 9, minute = 0, groupId = 60, enabled = true, armedAt = o - 3 * H)
    val rep = Alarm(id = 2, hour = 9, minute = 0, days = Days.EVERY_DAY, groupId = 60, enabled = true, armedAt = o - 50 * H)
    val other = Alarm(id = 3, hour = 9, minute = 0, enabled = true, armedAt = o - 3 * H)   // ungrouped
    val ser = Alarm(id = 4, hour = 9, minute = 0, groupId = 60, enabled = true, armedAt = o - 3 * H, series = Series(10, 2))
    val idle = Alarm(id = 5, hour = 9, minute = 30, groupId = 60, enabled = true, armedAt = o - 3 * H)  // R3-S3 member: 09:30 passes while off
    fun fired(id: Long) = AlarmState(id, watermark = o, snoozeOccurrence = o)   // Engine.onRingFired of the 09:00 ring
    fun ar(id: Long, fb: Boolean = false) = ActiveRing(Ring(id, o, o, 0, RingKind.MAIN), false, o, startedAt = o + 1000, fallback = fb)
    val res: (Alarm, AlarmGroup?, AlarmState, Ring, RingOutcome) -> Pair<Alarm, AlarmState> =
        { a, gg, s, r, out -> Engine.onRingResolved(a, gg, s, r, out, now, Z) }
    val sIdle = AlarmState(5, watermark = o - 3 * H)
    val d = StoreData(alarms = listOf(one, rep, other, ser, idle), groups = listOf(g),
        states = mapOf(1L to fired(1), 2L to fired(2), 3L to fired(3), 4L to fired(4), 5L to sIdle),
        active = listOf(ar(3), ar(1, fb = true), ar(2), ar(4)))
    val (d1, ended) = GroupOffRules.resolveMemberRings(d, 60, res)
    check("ended = the group's rings, in queue order", ended.map { it.ring.alarmId }, listOf(1L, 2L, 4L))
    check("fallback flag carried for the cleanup", ended.map { it.fallback }, listOf(true, false, false))
    check("other alarm's ring stays queued", d1.active.map { it.key }, listOf(ar(3).key))
    check("ungrouped alarm + state untouched", Pair(d1.alarm(3), d1.state(3)), Pair(other, fired(3)))
    check("ringing one-off switched off (as if dismissed)", d1.alarm(1)?.enabled, false)
    check("ringing one-off state = Engine DISMISS", d1.state(1), Engine.onRingResolved(one, g, fired(1), ar(1).ring, RingOutcome.DISMISS, now, Z).second)
    check("series one-off switched off too", d1.alarm(4)?.enabled, false)
    check("series one-off: rest of the series stopped", d1.state(4).seriesStopOccurrence, o)
    check("repeating member stays on", d1.alarm(2)?.enabled, true)
    check("repeating member: next ring tomorrow 09:00 once the group is on", Engine.pendingRing(d1.alarm(2)!!, g, d1.state(2), Z)?.at, at(2026, 11, 9, 9, 0))
    check("R3-S3 member (no ring) untouched", Pair(d1.alarm(5), d1.state(5)), Pair(idle, sIdle))
    check("outcome: plain one-off", GroupOffRules.outcomeFor(one), RingOutcome.DISMISS)
    check("outcome: series one-off", GroupOffRules.outcomeFor(ser), RingOutcome.DISMISS_STOP_SERIES)
    check("outcome: repeating with series", GroupOffRules.outcomeFor(rep.copy(series = Series(5, 2))), RingOutcome.DISMISS)
    // why STOP_SERIES for a series one-off: a plain DISMISS leaves it on (its 09:10 / 09:20 rings still to come)
    check("witness: plain DISMISS keeps a series one-off on", Engine.onRingResolved(ser, g, fired(4), ar(4).ring, RingOutcome.DISMISS, now, Z).first.enabled, true)
    // group back on at 10:00: resumeGroup re-arms only an enabled one-off with nothing pending (its guard, read here)
    val on = o + H
    fun guard(dd: StoreData, id: Long): Boolean {
        val a = dd.alarm(id)!!
        val s = Engine.onResumed(dd.state(id), on)
        return a.enabled && a.days == 0 && Engine.pendingRing(a, g, s, Z) == null
    }
    check("group on: dismissed one-off not re-armed", guard(d1, 1), false)
    check("group on: series one-off not re-armed", guard(d1, 4), false)
    check("group on: R3-S3 member still re-armed (passed while off, never rang)", guard(d1, 5), true)
    check("witness vc7 (pruned only): the one-off would be re-armed for tomorrow", guard(d, 1), true)
    // edge cases
    check("group 0 (ungrouped) -> nothing", GroupOffRules.resolveMemberRings(d, 0, res).second.size, 0)
    val quiet = d.copy(active = emptyList())
    check("no rings -> same data", GroupOffRules.resolveMemberRings(quiet, 60, res).first === quiet, true)
    val other2 = d.copy(active = listOf(ar(3)))
    check("no member rings -> nothing ended", GroupOffRules.resolveMemberRings(other2, 60, res), other2 to emptyList<ActiveRing>())
}

// ---------------------------------------------------------------- vc8 lane A4: SET_ALARM busy set (R5-N3) + race sentinel (R5-N2)
fun busyIdsTests() {
    group = "busy-ids"
    val now = at(2026, 11, 8, 9, 0)
    val rep1 = Alarm(id = 1, hour = 7, minute = 0, days = Days.WEEKDAYS)
    val rep2 = Alarm(id = 2, hour = 8, minute = 0, days = Days.EVERY_DAY)
    val idle = Alarm(id = 3, hour = 10, minute = 0)
    val snoozed = Alarm(id = 4, hour = 8, minute = 50)
    val ringing = Alarm(id = 5, hour = 8, minute = 59)
    val pend = mapOf(1L to Ring(1, now + H, now + H, 0, RingKind.SNOOZE), 2L to Ring(2, now - MIN, now - MIN, 0, RingKind.MAIN),
        3L to Ring(3, now + H, now + H, 0, RingKind.MAIN), 4L to Ring(4, now + 5 * MIN, now - 10 * MIN, -1, RingKind.SNOOZE))
    val asked = ArrayList<Long>()
    val ids = SetAlarmRules.busyIds(listOf(rep1, rep2, idle, snoozed, ringing), setOf(5L), now) { asked.add(it.id); pend[it.id] }
    check("busy = the snoozed + the ringing one-off", ids, setOf(4L, 5L))
    check("pending asked for idle/snoozed one-offs only (not repeating, not ringing)", asked, listOf(3L, 4L))
    // same answer as vc7's per-alarm rule on random lists
    val rnd = Random(85)
    var bad = 0
    repeat(500) {
        val n = rnd.nextInt(0, 8)
        val list = (1..n).map { i -> Alarm(id = i.toLong(), hour = rnd.nextInt(24), minute = 0, days = if (rnd.nextBoolean()) 0 else Days.WEEKDAYS) }
        val ring = list.filter { rnd.nextInt(4) == 0 }.mapTo(HashSet()) { it.id }
        val kinds = RingKind.values()
        val pm = list.associate { a -> a.id to (if (rnd.nextInt(3) == 0) null else Ring(a.id, now + rnd.nextLong(-2 * H, 2 * H), now, 0, kinds[rnd.nextInt(kinds.size)])) }
        val vc7 = list.filter { SetAlarmRules.busyOneOff(it, it.id in ring, pm[it.id], now) }.mapTo(HashSet()) { it.id }
        if (SetAlarmRules.busyIds(list, ring, now) { pm[it.id] } != vc7) bad++
    }
    check("random 500: busyIds == vc7 per-alarm rule: bad", bad, 0)
    // R5-N2: makeRing's "busy, nothing changed" answer can never be a real ring (ids start at 1)
    check("MAKE_RING_BUSY is not a real alarm's ring", AlarmRepo.MAKE_RING_BUSY.alarmId < 1L, true)
}

// ---------------------------------------------------------------- 0.2 lane W: widget fit rules (pure)
fun widgetFitTests() {
    group = "widget-fit"
    val W = WidgetRules
    val t = at(2026, 11, 10, 7, 0)
    val plain = v(1, 7, 0, next = t, days = 0x7F)
    // P2/P3 sole cue: the state is the row's only cue (switch reads ON / locked group-off picture)
    check("cue plain on", W.soleCue(plain, on = true, groupOff = false), false)
    check("cue skipped", W.soleCue(plain.copy(skipped = t), true, false), true)
    check("cue paused", W.soleCue(plain.copy(pausedUntil = d(11, 20)), true, false), true)
    check("cue day-off skip", W.soleCue(plain.copy(dayOffSkip = t), true, false), true)
    check("cue one-ring skip", W.soleCue(plain.copy(skipRing = t), true, false), true)
    check("cue snoozed", W.soleCue(v(2, 7, 0, next = t, kind = RingKind.SNOOZE), true, false), true)
    check("cue wake check", W.soleCue(v(3, 7, 0, next = t, kind = RingKind.WAKE_CHECK), true, false), true)
    check("cue series line", W.soleCue(v(4, 7, 0, next = t, kind = RingKind.SERIES), true, false), false)
    check("cue plain off", W.soleCue(v(5, 7, 0, enabled = false), false, false), false)
    check("cue off ignores a stale skip", W.soleCue(v(5, 7, 0, enabled = false).copy(skipped = t), false, false), false)
    check("cue group off", W.soleCue(v(6, 7, 0, enabled = true), false, true), true)
    // P4 medium() row kind (n1 / n2 = rows 1-line / 2-line would show)
    check("rows 3x3 3/3 no cut -> 2-line (E11-N1)", W.twoLineRows(3, 3, false), true)
    check("rows 3/2 no cut -> 1-line", W.twoLineRows(3, 2, false), false)
    check("rows 3/2 cue cut -> 2-line (R6-N2)", W.twoLineRows(3, 2, true), true)
    check("rows 2/1 cue cut -> 1-line (R6-S1)", W.twoLineRows(2, 1, true), false)
    check("rows 3/1 cue cut -> 1-line", W.twoLineRows(3, 1, true), false)
    check("rows 1/1 no cut -> 2-line", W.twoLineRows(1, 1, false), true)
    check("rows 1/1 cue cut -> 2-line", W.twoLineRows(1, 1, true), true)
    check("rows 2/0 cue cut -> 1-line", W.twoLineRows(2, 0, true), false)
    check("rows 1/0 -> 1-line", W.twoLineRows(1, 0, false), false)
    // P3 2x2 plan (minRow 30 / cueRow 40 / max 40 = font 1.0; avail 101 = 124x137, 99 = 124x135; plan table E)
    fun plan(avail: Int, vararg c: Boolean, minRow: Int = 30, cueRow: Int = 40) = W.compactPlan(avail, minRow, cueRow, 40, c.toList())
    fun shape(p: WidgetRules.CompactPlan) = "n=${p.n} cue=${p.cue.joinToString("") { if (it) "C" else "-" }} plain=${p.plainH} cueH=${p.cueH}"
    check("2x2 137 no cue", shape(plan(101, false, false, false, false)), "n=3 cue=--- plain=33 cueH=43")
    check("2x2 135 cue 2nd", shape(plan(99, false, true, false, false)), "n=2 cue=-C plain=40 cueH=50")
    check("2x2 137 cue 2nd", shape(plan(101, false, true, false, false)), "n=3 cue=-C- plain=30 cueH=40")
    check("2x2 137 cue 3rd", shape(plan(101, false, false, true)), "n=3 cue=--C plain=30 cueH=40")
    check("2x2 two cues", shape(plan(101, true, true, false)), "n=2 cue=CC plain=40 cueH=50")
    check("2x2 tiny first cue stays plain", shape(plan(35, true, false)), "n=1 cue=- plain=35 cueH=45")
    check("2x2 tiny plain", shape(plan(24, false)), "n=1 cue=- plain=28 cueH=40")
    check("2x2 one cue alarm", shape(plan(101, true)), "n=1 cue=C plain=40 cueH=50")
    check("2x2 font 1.3 cue", shape(plan(101, false, true, false, minRow = 38, cueRow = 52)), "n=2 cue=-C plain=40 cueH=54")
    // no cue rows -> exactly 0.1.1's n = (avail / minRow).coerceIn(1, size), rowH (incl. the tiny fallback)
    var diff = 0
    var cases = 0
    for (minRow in intArrayOf(30, 34, 38)) for (size in 1..6) for (avail in 10..240) {
        val n0 = (avail / minRow).coerceIn(1, size)
        val h0 = if (avail / n0 < minRow) Math.max(28, avail) else Math.min(40, avail / n0)
        val p = W.compactPlan(avail, minRow, minRow + 10, 40, List(size) { false })
        cases++
        if (p.n != n0 || p.plainH != h0) { diff++; if (diff < 4) println("  2x2 differs minRow=$minRow size=$size avail=$avail: ${p.n}/${p.plainH} vs $n0/$h0") }
    }
    check("2x2 no-cue == 0.1.1 sizing ($cases cases): differ", diff, 0)
    check("cue min sp 1.0", W.cueMinSp(1.0f), 11f)
    check("cue min sp 0.85", W.cueMinSp(0.85f), 11f)
    check("cue min sp 1.3", W.cueMinSp(1.3f), 10f)
    // P5 tail (widths in dp; forms = "label · days", "label · Daily", label, short days)
    fun tail(room: Float, st: Float?, tag: Float?, forms: List<Float>, label: Boolean): String {
        val r = W.tail(room, st != null, st ?: 0f, 8f, tag, forms, label, 40f)
        return (if (r.keepTag) "tag+" else "") + when (r.form) { WidgetRules.TAIL_LABEL_CUT -> "cut"; WidgetRules.TAIL_NONE -> "none"; else -> "f${r.form}" }
    }
    check("tail E11-N2 skipping tomorrow . every day", tail(100f, 95f, null, listOf(52f, 30f), false), "none")
    check("tail 3x2 room 45 -> Daily", tail(45f, null, null, listOf(52f, 30f), false), "f1")
    check("tail 3x3 1.3 room 27 -> none", tail(27f, null, null, listOf(52f, 39f), false), "none")
    check("tail whole first form", tail(200f, 60f, null, listOf(120f, 100f, 40f, 50f), true), "f0")
    check("tail exact fit", tail(50f, null, null, listOf(50f), false), "f0")
    check("tail tag kept, rest none", tail(120f, 60f, 40f, listOf(80f, 70f, 30f), true), "tag+none")
    check("tail tag dropped, label whole", tail(100f, 60f, 45f, listOf(30f), true), "f0")
    check("tail label cut >= 40", tail(200f, null, null, listOf(250f, 230f, 210f, 220f), true), "cut")
    check("tail label cut < 40 -> none", tail(100f, 60f, null, listOf(250f, 230f, 210f, 220f), true), "none")
    // P6 redraw key
    check("cfg key", W.configKey("zh-TW,en-US", 1.3f, 300, 420), "zh-TW,en-US|1.3|300|420")
    check("cfg key differs on font", W.configKey("en-US", 1.0f, 0, 420) == W.configKey("en-US", 1.15f, 0, 420), false)
}

// ---------------------------------------------------------------- 0.2.0 fix lane F

fun confirmGateTests() {
    group = "confirm-gate"
    val G = ConfirmGate
    check("delay is 500 ms", G.DELAY_MS, 500L)
    check("window never focused -> not armed", G.armed(0L, 10_000L), false)
    check("tap at the focus instant -> not armed", G.armed(1_000L, 1_000L), false)
    check("tap 1 ms after focus -> not armed", G.armed(1_000L, 1_001L), false)
    check("tap 499 ms after focus -> not armed", G.armed(1_000L, 1_499L), false)
    check("tap 500 ms after focus -> armed", G.armed(1_000L, 1_500L), true)
    check("tap a minute after focus -> armed", G.armed(1_000L, 61_000L), true)
    check("event older than the focus gain -> not armed", G.armed(5_000L, 4_999L), false)
    // re-arm on every focus gain: the same tap time is armed for the old focus, not for a newer one
    check("armed for the first focus", G.armed(1_000L, 9_200L), true)
    check("re-armed by a newer focus gain", G.armed(9_000L, 9_200L), false)
    check("focus lost (0) -> not armed even long after", G.armed(0L, Long.MAX_VALUE / 2), false)
    check("custom delay 100 ms", G.armed(1_000L, 1_100L, delayMs = 100L), true)
    check("custom delay 100 ms, 99 ms", G.armed(1_000L, 1_099L, delayMs = 100L), false)
    // the touch listener decides on ACTION_DOWN for the whole gesture: a press that began 300 ms after focus stays blocked
    // even if its UP comes 900 ms after focus (simulated with the same rule the listener uses)
    var blocked = false
    for ((action, t) in listOf("down" to 1_300L, "up" to 1_900L)) if (action == "down") blocked = !G.armed(1_000L, t)
    check("gesture started early stays blocked", blocked, true)
    for ((action, t) in listOf("down" to 1_600L, "up" to 1_700L)) if (action == "down") blocked = !G.armed(1_000L, t)
    check("gesture started after arming goes through", blocked, false)
}

fun daysOffLogTests() {
    group = "days-off-log"
    val L = DaysOffLog
    val base = DaysOffCalendar()
    val us = base.copy(usHolidays = true)
    fun ch(note: String, range: DayRange? = null, action: ChangeAction = ChangeAction.DAYS_OFF) =
        Change(seq = 1, at = 0, by = "user", action = action, note = note, range = range)
    check("no calendar change -> no notes", L.calendarNotes(base, base), emptyList<String>())
    check("US holidays on", L.calendarNotes(base, us), listOf("daysoff:calendar:us:on"))
    check("US holidays off", L.calendarNotes(us, base), listOf("daysoff:calendar:us:off"))
    check("tick MLK", L.calendarNotes(us, us.copy(holidays = us.holidays + Holidays.MLK)), listOf("daysoff:calendar:hol-on:us.mlk"))
    check("untick Thanksgiving", L.calendarNotes(us, us.copy(holidays = us.holidays - Holidays.THANKSGIVING)),
        listOf("daysoff:calendar:hol-off:us.thanksgiving"))
    check("work day added", L.calendarNotes(base, base.copy(workdays = setOf(d(11, 9)))), listOf("daysoff:calendar:work-add:2026-11-09"))
    check("work day removed", L.calendarNotes(base.copy(workdays = setOf(d(11, 9))), base), listOf("daysoff:calendar:work-remove:2026-11-09"))
    check("ranges only -> no calendar notes", L.calendarNotes(base, base.copy(ranges = listOf(DayRange(d(11, 9), d(11, 9))))), emptyList<String>())
    check("switch + tick in one save -> 2 notes, switch first",
        L.calendarNotes(base, us.copy(holidays = us.holidays + Holidays.MLK)),
        listOf("daysoff:calendar:us:on", "daysoff:calendar:hol-on:us.mlk"))
    check("4 details -> 4 notes", L.calendarNotes(base, us.copy(holidays = us.holidays + Holidays.MLK + Holidays.VETERANS,
        workdays = setOf(d(11, 9)))).size, 4)
    check("more than MAX_DETAILS -> the bare note as before", L.calendarNotes(base, us.copy(holidays = Holidays.ALL.toSet())),
        listOf("daysoff:calendar"))
    check("odd holiday key -> the bare note", L.calendarNotes(us, us.copy(holidays = us.holidays + "bad key")), listOf("daysoff:calendar"))
    check("odd holiday key with ':' -> the bare note", L.calendarNotes(us, us.copy(holidays = us.holidays + "a:b")), listOf("daysoff:calendar"))
    // parse
    check("parse us on", L.detail("daysoff:calendar:us:on"), DaysOffLog.Detail.UsHolidays(true))
    check("parse us off", L.detail("daysoff:calendar:us:off"), DaysOffLog.Detail.UsHolidays(false))
    check("parse hol-on", L.detail("daysoff:calendar:hol-on:us.mlk"), DaysOffLog.Detail.Holiday("us.mlk", true))
    check("parse hol-off", L.detail("daysoff:calendar:hol-off:us.thanksgiving"), DaysOffLog.Detail.Holiday("us.thanksgiving", false))
    check("parse work-add", L.detail("daysoff:calendar:work-add:2026-11-09"), DaysOffLog.Detail.Workday(d(11, 9), true))
    check("parse work-remove", L.detail("daysoff:calendar:work-remove:2026-11-09"), DaysOffLog.Detail.Workday(d(11, 9), false))
    check("parse after another token", L.detail("noop daysoff:calendar:us:off"), DaysOffLog.Detail.UsHolidays(false))
    for (bad in listOf("daysoff:calendar", "daysoff:calendar:", "daysoff:calendar:us:maybe", "daysoff:calendar:us:",
        "daysoff:calendar:hol-on:", "daysoff:calendar:hol-on:a/b", "daysoff:calendar:work-add:2026-13-40",
        "daysoff:calendar:work-add:2026-11-9", "daysoff:calendar:zzz:1", "daysoff:add:2026-11-09:2026-11-09:", "hello", ""))
        check("parse '$bad' -> null", L.detail(bad), null)
    // Change-level: ranges come from Changes (note and/or typed range), calendar notes from DaysOffLog
    val trip = DayRange(d(12, 22), LocalDate.of(2027, 1, 2), "Trip")
    check("range add (note)", L.detail(ch(Changes.daysOffNote("add", trip))), DaysOffLog.Detail.Range(true, trip))
    check("range remove (note)", L.detail(ch(Changes.daysOffNote("remove", trip))), DaysOffLog.Detail.Range(false, trip))
    check("range add (typed + note)", L.detail(ch(Changes.daysOffNote("add", trip), range = trip)), DaysOffLog.Detail.Range(true, trip))
    check("calendar via Change", L.detail(ch("daysoff:calendar:hol-on:us.thanksgiving")), DaysOffLog.Detail.Holiday("us.thanksgiving", true))
    check("bare calendar via Change -> null (generic line)", L.detail(ch("daysoff:calendar")), null)
    check("not a DAYS_OFF entry -> null", L.detail(ch("daysoff:calendar:us:on", action = ChangeAction.EDIT)), null)
    // compatibility: calendar detail notes are NOT ranges for Changes (so Undo / Changes.undoOf behave exactly as before)
    val notes = listOf("daysoff:calendar", "daysoff:calendar:us:on", "daysoff:calendar:us:off", "daysoff:calendar:hol-on:us.mlk",
        "daysoff:calendar:hol-off:us.mlk", "daysoff:calendar:work-add:2026-11-09", "daysoff:calendar:work-remove:2026-11-09")
    for (n in notes) {
        check("Changes.daysOffOf($n) = null", Changes.daysOffOf(ch(n)), null)
        check("Changes.undoOf($n) = null (not undoable)", Changes.undoOf(ch(n)), null)
    }
    // the HyperOS phone QA sequence (QA-HyperOS-vc12 NIT-2): six days-off edits must give six different rows
    val nov9 = DayRange(d(11, 9), d(11, 9))
    val t1 = us.copy(holidays = us.holidays + Holidays.MLK)
    val seq = L.calendarNotes(base, us) + L.calendarNotes(us, t1) + L.calendarNotes(t1, us) +
        listOf(Changes.daysOffNote("add", nov9)) + L.calendarNotes(us, base) + listOf(Changes.daysOffNote("remove", nov9))
    check("QA sequence: 6 entries", seq.size, 6)
    check("QA sequence: 6 different details", seq.map { L.detail(ch(it)) }.toSet().size, 6)
    check("QA sequence: every entry has a detail", seq.all { L.detail(ch(it)) != null }, true)
}

// ---------------------------------------------------------------- 0.2.0 fix lane F2

fun f2EditRulesTests() {
    group = "f2-edit-rules"
    val R = X02EditRules
    // BUG E1: the editor's Skip days off row (null = hidden; else the switch state = the draft's value)
    check("weekdays + on -> shown on", R.skipSwitch(Days.WEEKDAYS, true), true)
    check("weekdays + off -> shown off", R.skipSwitch(Days.WEEKDAYS, false), false)
    check("every day + on -> shown on", R.skipSwitch(Days.EVERY_DAY, true), true)
    check("Saturday only + off -> shown off", R.skipSwitch(Days.bit(java.time.DayOfWeek.SATURDAY), false), false)
    check("one-off + on -> hidden", R.skipSwitch(0, true), null)
    check("one-off + off -> hidden", R.skipSwitch(0, false), null)
    // live sequence in the editor (EditLogic.withDays / withDate are what the day chips and the date picker apply)
    val wk = Alarm(id = 7, hour = 6, minute = 39, days = Days.WEEKDAYS, label = "QA-Weekdays", skipDaysOff = true)
    val none = EditLogic.withDays(wk, 0)
    check("untick every day -> row hidden at once", R.skipSwitch(none.days, none.skipDaysOff), null)
    check("the draft keeps its value while hidden", none.skipDaysOff, true)
    val mon = EditLogic.withDays(none, Days.bit(java.time.DayOfWeek.MONDAY))
    check("tick Monday again -> row back with the draft's value", R.skipSwitch(mon.days, mon.skipDaysOff), true)
    val dated = EditLogic.withDate(wk, LocalDate.of(2026, 11, 12))
    check("pick a date -> one-off -> hidden", R.skipSwitch(dated.days, dated.skipDaysOff), null)
    val cleared = EditLogic.withDate(dated, null)
    check("clear the date -> still a (dateless) one-off -> hidden", R.skipSwitch(cleared.days, cleared.skipDaysOff), null)
    // shown = what will happen (QA-EMU 03:06-03:07Z): vacation Mon Nov 9 - Wed Nov 25 "QA trip", Sun Nov 8 7:07 PM PST;
    // armed as the editor's prediction arms a draft (Engine.onCreated: armedAt = watermark = now)
    val now = at(2026, 11, 8, 19, 7)
    val cal = DaysOffCalendar(ranges = listOf(DayRange(d(11, 9), d(11, 25), "QA trip")))
    val (wkA, wkS) = Engine.onCreated(wk, now)
    val sd = StoreData(alarms = listOf(wkA), daysOff = cal)
    val skipWk = com.lulabs.wakelu.data.X02Engine.dayOffSkip(sd, wkA, wkS, now, Z)
    check("weekday alarm: row shown AND the engine skips Mon Nov 9 6:39",
        R.skipSwitch(wkA.days, wkA.skipDaysOff) == true && skipWk == at(2026, 11, 9, 6, 39), true)
    check("weekday alarm: it rings Thu Nov 26 6:39 (after the trip)",
        com.lulabs.wakelu.data.X02Engine.nextWith(sd, wkA, null, wkS, now, Z)?.at, at(2026, 11, 26, 6, 39))
    val (oneA, oneS) = Engine.onCreated(none, now)
    val sdOne = StoreData(alarms = listOf(oneA), daysOff = cal)
    check("one-off: row hidden AND the engine skips nothing",
        R.skipSwitch(oneA.days, oneA.skipDaysOff) == null && com.lulabs.wakelu.data.X02Engine.dayOffSkip(sdOne, oneA, oneS, now, Z) == null, true)
    check("one-off: it rings Mon Nov 9 6:39 on the vacation day",
        com.lulabs.wakelu.data.X02Engine.nextWith(sdOne, oneA, null, oneS, now, Z)?.at, at(2026, 11, 9, 6, 39))
    // quick add's days-off line (null = no line, true = "Skips days off", false = "Rings on days off")
    check("qa: no choice -> no line", R.quickAddDaysOffLine(Days.WEEKDAYS, null), null)
    check("qa: weekdays + skip -> skips line", R.quickAddDaysOffLine(Days.WEEKDAYS, true), true)
    check("qa: weekdays + ring -> rings line", R.quickAddDaysOffLine(Days.WEEKDAYS, false), false)
    check("qa: one-off + skip -> no skip claim", R.quickAddDaysOffLine(0, true), null)
    check("qa: one-off + ring -> rings line", R.quickAddDaysOffLine(0, false), false)
    check("qa: one-off + no choice -> no line", R.quickAddDaysOffLine(0, null), null)
    // BUG E2: only quick add's own editor request that came back saved clears the field
    check("RESULT_SAVED is Activity.RESULT_OK (-1)", R.RESULT_SAVED, -1)
    check("editor saved -> clear", R.clearQuickAddAfterEditor(R.REQ_QUICK_EDIT, -1), true)
    check("editor cancelled / discarded -> keep", R.clearQuickAddAfterEditor(R.REQ_QUICK_EDIT, 0), false)
    check("another request saved -> keep", R.clearQuickAddAfterEditor(4101, -1), false)
    check("request code differs from the editor's pickers", R.REQ_QUICK_EDIT != 4101 && R.REQ_QUICK_EDIT != 4102, true)
}

// ---------------------------------------------------------------- 0.2.0 fix lane F3: R5-delta S2 (group re-arm) + N1 (skip toast)
fun f3RulesTests() {
    group = "f3-rules"
    val X = X02Engine
    val T = SkipToastRule
    // S2: Sat Nov 7 22:00 one-offs are made in group "Work"; Sun 6:00 "Work" is switched off; 7:00 passes silently; at
    // 9:00 the group is deleted keeping its alarms (AlarmRepo.deleteGroup wasOff) — or switched back on (resumeGroup).
    val armed = at(2026, 11, 7, 22, 0)
    val now = at(2026, 11, 8, 9, 0)
    val gOff = AlarmGroup(70, "Work", enabled = false)
    val one = Alarm(id = 1, hour = 7, minute = 0, groupId = 70, enabled = true, armedAt = armed)
    val all = listOf(
        one,
        one.copy(id = 2, minute = 30, date = d(11, 8)),                 // dated: its date passed while the group was off
        one.copy(id = 3, hour = 10),                                    // its ring is still ahead
        one.copy(id = 4, days = Days.EVERY_DAY),                        // repeating
        one.copy(id = 5, pausedUntil = d(11, 12)),                      // paused
        one.copy(id = 6, skipOccurrence = at(2026, 11, 8, 7, 0)),       // skip set
        one.copy(id = 7, skipRingAt = at(2026, 11, 8, 10, 0)),          // HOURLY one-ring skip still pending (> now)
        one.copy(id = 8, skipRingAt = at(2026, 11, 8, 7, 0)),           // spent one-ring skip (<= now): doesn't count
        one.copy(id = 9, isTest = true),
        one.copy(id = 10, enabled = false),
        one.copy(id = 11),                                              // ringing right now
        one.copy(id = 12),                                              // rang (snoozed) before the group went off
    )
    val st = all.associate { it.id to AlarmState(it.id, watermark = armed) } +
        (12L to AlarmState(12, watermark = at(2026, 11, 8, 7, 0), snoozeOccurrence = at(2026, 11, 8, 7, 0), snoozeCount = 1,
            snoozeUntil = at(2026, 11, 8, 7, 5)))
    val ringing = setOf(11L)
    val base = StoreData(alarms = all, groups = listOf(gOff), states = st)
    // the members' loop up to the helper: ringing -> resumed; else RepoOps.groupEnabled (X02Engine.groupEnabled)
    fun activate(d0: StoreData): StoreData {
        var dd = d0
        for (a in d0.alarms) dd = if (a.id in ringing) dd.withState(Engine.onResumed(dd.state(a.id), now))
            else X.groupEnabled(dd, a, dd.state(a.id), now, Z).let { (x, s) -> dd.withAlarm(x).withState(s) }
        return dd
    }
    val del = activate(base.copy(groups = emptyList(), alarms = base.alarms.map { it.copy(groupId = 0) }))
    val on = activate(base.copy(groups = listOf(gOff.copy(enabled = true))))
    fun rearm(dd: StoreData, id: Long) = GroupOffRules.rearmPassedOneOff(dd, id, ringing, now, Z,
        pending = { x, a -> X.pending(x, a, Z) }, enable = { a, s, t -> Engine.onEnabled(a, s, t) })
    fun nextAt(dd: StoreData, id: Long): Long? = dd.alarm(id)?.let { X.pending(dd, it, Z)?.at }
    check("witness: deleted while off -> ON with no ring (the S2 zombie)", Pair(del.alarm(1)?.enabled, nextAt(del, 1)), Pair(true, null))
    val r1 = rearm(del, 1)
    check("delete: passed one-off re-armed", r1 != null, true)
    check("delete: rings tomorrow 7:00", r1?.let { nextAt(it.first, 1) }, at(2026, 11, 9, 7, 0))
    check("delete: armedAt = now, still on, date kept (none)", r1?.first?.alarm(1)?.let { Triple(it.armedAt, it.enabled, r1?.second) }, Triple(now, true, false))
    val r2 = rearm(del, 2)
    check("delete: dated one-off -> date cleared", Pair(r2?.second, r2?.first?.alarm(2)?.date), Pair(true, null))
    check("delete: dated one-off rings tomorrow 7:30", r2?.let { nextAt(it.first, 2) }, at(2026, 11, 9, 7, 30))
    check("witness: ring still ahead today 10:00", nextAt(del, 3), at(2026, 11, 8, 10, 0))
    check("delete: ring still ahead -> untouched", rearm(del, 3), null)
    check("delete: repeating -> untouched", rearm(del, 4), null)
    check("delete: paused -> untouched", rearm(del, 5), null)
    check("delete: skipOccurrence set -> untouched", rearm(del, 6), null)
    check("delete: pending one-ring skip (> now) -> untouched", rearm(del, 7), null)
    check("delete: spent one-ring skip (<= now) -> re-armed", rearm(del, 8)?.let { nextAt(it.first, 8) }, at(2026, 11, 9, 7, 0))
    check("delete: test alarm -> untouched", rearm(del, 9), null)
    check("delete: switched off -> untouched", rearm(del, 10), null)
    check("delete: ringing now -> untouched", rearm(del, 11), null)
    check("L0-E: rang before group-off, nothing left -> switched off by groupEnabled", del.alarm(12)?.enabled, false)
    check("L0-E: switched-off member -> not re-armed", rearm(del, 12), null)
    check("unknown id -> null", rearm(del, 99), null)
    // both paths now behave identically (resumeGroup = group on, deleteGroup = no group): same decision, same next ring
    fun outcome(dd: StoreData) = all.map { a -> rearm(dd, a.id)?.let { r -> Triple(nextAt(r.first, a.id), r.second, r.first.alarm(a.id)?.armedAt) } }
    check("group-on == delete-group for every member", outcome(on), outcome(del))
    check("group-on: passed one-off rings tomorrow 7:00", rearm(on, 1)?.let { nextAt(it.first, 1) }, at(2026, 11, 9, 7, 0))
    check("group-on: L0-E member switched off too", on.alarm(12)?.enabled, false)
    // N1: "Skip next" from the list. HOURLY one-off "10 PM every 1 h x3" (22:00, 23:00, 00:00, 01:00), armed Sun 21:00.
    val hr = Alarm(id = 20, hour = 22, minute = 0, enabled = true, armedAt = at(2026, 11, 8, 21, 0), series = Series(60, 3, Series.HOURLY))
    // AlarmRepo.skipNextTx's HOURLY / repeating branch incl. the R5-final M1 switch-off (finished -> Engine.onDisabled)
    fun skipM1(a: Alarm, t: Long): Alarm {
        val dd = StoreData(alarms = listOf(a), states = mapOf(a.id to AlarmState(a.id, watermark = t)))
        val (a2, s2) = X.skipNext(dd, a, t, Z)!!
        val fin = a2.oneOff && Engine.isFinished(a2, null, s2, Z, dd.daysOff)
        return if (fin) Engine.onDisabled(a2, s2).first else a2
    }
    val t1 = at(2026, 11, 9, 0, 30)
    check("witness: at 00:30 the next feed is 01:00 (the last)",
        X.pending(StoreData(alarms = listOf(hr), states = mapOf(20L to AlarmState(20, watermark = t1))), hr, Z)?.at, at(2026, 11, 9, 1, 0))
    val last = skipM1(hr, t1)
    check("hourly last feed skipped -> switched off (M1)", last.enabled, false)
    check("hourly last feed -> switchedOff", T.switchedOff(hr, last), true)
    check("hourly last feed -> LAST_RING_OFF toast", T.kind(listOf(T.switchedOff(hr, last))), SkipToastRule.Kind.LAST_RING_OFF)
    val mid = skipM1(hr, at(2026, 11, 8, 23, 30))
    check("hourly 00:00 skipped, 01:00 left -> stays on", Pair(mid.enabled, mid.skipRingAt), Pair(true, at(2026, 11, 9, 0, 0)))
    check("hourly not last -> SKIPPED toast", T.kind(listOf(T.switchedOff(hr, mid))), SkipToastRule.Kind.SKIPPED)
    val wk = Alarm(id = 21, hour = 7, minute = 0, days = Days.WEEKDAYS, enabled = true, armedAt = armed)
    val wk2 = skipM1(wk, now)
    check("repeating skip -> stays on -> SKIPPED", Pair(wk2.enabled, T.kind(listOf(T.switchedOff(wk, wk2)))), Pair(true, SkipToastRule.Kind.SKIPPED))
    // skipNextTx's plain one-off branch (dismissUpcoming): its one ring skipped switches it off (0.1 behaviour)
    val po = Alarm(id = 22, hour = 10, minute = 0, enabled = true, armedAt = armed)
    val pd = StoreData(alarms = listOf(po), states = mapOf(22L to AlarmState(22, watermark = now)))
    val po2 = X.dismissUpcoming(pd, po, X.pending(pd, po, Z)!!, now, Z).first
    check("plain one-off skip -> switched off -> LAST_RING_OFF", Pair(po2.enabled, T.kind(listOf(T.switchedOff(po, po2)))), Pair(false, SkipToastRule.Kind.LAST_RING_OFF))
    // multi-select: the distinct text only when every applied skip switched its alarm off
    check("kind: none applied -> NONE", T.kind(emptyList()), SkipToastRule.Kind.NONE)
    check("kind: all off -> LAST_RING_OFF", T.kind(listOf(true, true)), SkipToastRule.Kind.LAST_RING_OFF)
    check("kind: mixed -> SKIPPED", T.kind(listOf(true, false)), SkipToastRule.Kind.SKIPPED)
    check("kind: none off -> SKIPPED", T.kind(listOf(false, false)), SkipToastRule.Kind.SKIPPED)
    check("switchedOff: was already off -> false", T.switchedOff(po2, po2), false)
    check("switchedOff: gone before/after -> false", Pair(T.switchedOff(null, po2), T.switchedOff(po, null)), Pair(false, false))
}

fun f4LinksTests() {
    group = "f4-links"
    val L = LinkFeedback
    // Emulator QA 04:24Z: Sun Nov 8 2026 8:24 PM, one alarm of the user's (6:30 AM weekdays). The dry run is exactly the call
    // X02Repo.preCheck makes: X02Data.apply (= External.apply, pure) on the store + log, by = "deeplink".
    val now = at(2026, 11, 8, 20, 24)
    val uU = "0b7d2f8e-6c4a-4f3e-8a21-9e5d7c3b1a02"
    val unknown = "00000000-0000-4000-8000-000000000000"
    val mine = Alarm(id = 1, hour = 6, minute = 30, days = Days.WEEKDAYS, enabled = true, armedAt = at(2026, 11, 1, 9, 0), uuid = uU)
    val d0 = StoreData(alarms = listOf(mine), states = mapOf(1L to AlarmState(1, watermark = at(2026, 11, 1, 9, 0))))
    val log0 = ChangeLog()
    fun link(s: String): DeepLink.Change? = DeepLinks.parse(s) as? DeepLink.Change
    fun dry(s: String, log: ChangeLog = log0): ApplyResult? = link(s)?.let { X02Data.apply(d0, log, it.change, "deeplink", now, Z) }
    // contract witness (unchanged by F4): these links still parse and still ask to confirm first; on doesn't
    val past = "wakelu://add?time=7:00&date=2020-01-01&label=QA-Past"
    val offUnknown = "wakelu://off?id=$unknown"
    val rid = "wakelu://add?time=9:41&date=2026-11-20&label=QA-Rid&rid=qa-rid-1"
    check("contract: add?date=2020-01-01 parses, confirm = true", link(past)?.confirm, true)
    check("contract: off?id=<unknown> parses, confirm = true", link(offUnknown)?.confirm, true)
    check("contract: on?id= confirm = false", link("wakelu://on?id=$uU")?.confirm, false)
    // E4: requests that can only be refused never reach the confirm screen
    val rPast = dry(past)
    check("E4 past date: REJECTED bad:past-date", Pair(rPast?.status, rPast?.reason), Pair(ApplyStatus.REJECTED, "bad:past-date"))
    check("E4 past date: no confirm (REFUSE)", rPast?.let { L.step(it) }, LinkFeedback.Step.REFUSE)
    check("E4 past date: toast = date already passed", rPast?.let { L.message(it) }, LinkFeedback.Msg.PAST_DATE)
    check("E4 past date: the refusal entry to log (by, action, status, note, no op)",
        rPast?.let { listOf(it.change?.by, it.change?.action, it.change?.status, it.change?.note, it.op) },
        listOf("deeplink", ChangeAction.ADD, ApplyStatus.REJECTED, "bad:past-date", null))
    check("E4 past date: same entry as the post-Allow path builds (same call, same data)",
        rPast?.change?.copy(at = 0), dry(past)?.change?.copy(at = 0))
    val rOff = dry(offUnknown)
    check("E4 off unknown uuid: REJECTED unknown-alarm -> REFUSE",
        Pair(rOff?.reason, rOff?.let { L.step(it) }), Pair("unknown-alarm", LinkFeedback.Step.REFUSE))
    check("E4 off unknown uuid: toast = alarm not found", rOff?.let { L.message(it) }, LinkFeedback.Msg.UNKNOWN_ALARM)
    check("E4 delete unknown -> REFUSE", dry("wakelu://delete?id=$unknown")?.let { L.step(it) }, LinkFeedback.Step.REFUSE)
    check("E4 skip-next unknown -> REFUSE", dry("wakelu://skip-next?id=$unknown")?.let { L.step(it) }, LinkFeedback.Step.REFUSE)
    val rPause = dry("wakelu://pause?id=$uU&until=2026-11-01")
    check("E4 pause until a past day -> REJECTED bad:past-date, REFUSE",
        Pair(rPause?.reason, rPause?.let { L.step(it) }), Pair("bad:past-date", LinkFeedback.Step.REFUSE))
    // requests Allow can carry out still get the confirm screen (nothing runs before Allow)
    val rAdd = dry(rid)
    check("add a future date -> APPLIED dry run -> CONFIRM", Pair(rAdd?.status, rAdd?.let { L.step(it) }), Pair(ApplyStatus.APPLIED, LinkFeedback.Step.CONFIRM))
    check("add weekends -> CONFIRM", dry("wakelu://add?time=7:15&days=weekend&label=QA-Link")?.let { L.step(it) }, LinkFeedback.Step.CONFIRM)
    val rOffMine = dry("wakelu://off?id=$uU")
    check("off the user's alarm -> NEEDS_APPROVAL guard:user-alarm -> CONFIRM",
        Pair(rOffMine?.reason, rOffMine?.let { L.step(it) }), Pair("guard:user-alarm", LinkFeedback.Step.CONFIRM))
    check("delete the user's alarm -> CONFIRM", dry("wakelu://delete?id=$uU")?.let { L.step(it) }, LinkFeedback.Step.CONFIRM)
    check("off the user's alarm, upper-case uuid -> found (CONFIRM, not unknown)", dry("wakelu://off?id=${uU.uppercase()}")?.let { L.step(it) }, LinkFeedback.Step.CONFIRM)
    // E5 / QA b7: the same rid again after it was applied -> DUPLICATE, no confirm, "Already done — nothing changed"
    val log1 = rAdd?.change?.let { Changes.append(log0, it) } ?: log0
    val rDup = dry(rid, log1)
    check("rid again after APPLIED -> DUPLICATE dup:APPLIED", Pair(rDup?.status, rDup?.reason), Pair(ApplyStatus.DUPLICATE, "dup:APPLIED"))
    check("rid again -> ALREADY (no confirm), DUP_DONE", rDup?.let { Pair(L.step(it), L.message(it)) }, Pair(LinkFeedback.Step.ALREADY, LinkFeedback.Msg.DUP_DONE))
    check("rid again: nothing to log (DUPLICATE carries no Change)", rDup?.change, null)
    // a refused request with a rid, retried: the logged refusal makes it DUPLICATE dup:REJECTED -> "Already refused"
    val pastRid = "$past&rid=qa-past-1"
    val log2 = dry(pastRid)?.change?.let { Changes.append(log0, it) } ?: log0
    val rDupR = dry(pastRid, log2)
    check("refused rid again -> DUPLICATE dup:REJECTED -> DUP_REFUSED",
        rDupR?.let { Triple(it.status, it.reason, L.message(it)) }, Triple(ApplyStatus.DUPLICATE, "dup:REJECTED", LinkFeedback.Msg.DUP_REFUSED))
    // E5: toast choice for every result after Allow (and for the no-confirm links)
    val table = listOf(
        Triple(ApplyStatus.APPLIED, "", LinkFeedback.Msg.NONE),
        Triple(ApplyStatus.REJECTED, "unknown-alarm", LinkFeedback.Msg.UNKNOWN_ALARM), Triple(ApplyStatus.REJECTED, "bad:uuid", LinkFeedback.Msg.UNKNOWN_ALARM),
        Triple(ApplyStatus.REJECTED, "bad:uuid-deleted", LinkFeedback.Msg.DELETED), Triple(ApplyStatus.REJECTED, "bad:past-date", LinkFeedback.Msg.PAST_DATE),
        Triple(ApplyStatus.REJECTED, "bad:hour", LinkFeedback.Msg.BAD_TIME), Triple(ApplyStatus.REJECTED, "bad:minute", LinkFeedback.Msg.BAD_TIME),
        Triple(ApplyStatus.REJECTED, "bad:date", LinkFeedback.Msg.BAD_DATE), Triple(ApplyStatus.REJECTED, "bad:until", LinkFeedback.Msg.BAD_DATE),
        Triple(ApplyStatus.REJECTED, "nothing-to-skip", LinkFeedback.Msg.NOTHING_TO_SKIP), Triple(ApplyStatus.REJECTED, "already-skipping", LinkFeedback.Msg.ALREADY_SKIPPING),
        Triple(ApplyStatus.REJECTED, "limit:alarms", LinkFeedback.Msg.TOO_MANY), Triple(ApplyStatus.REJECTED, "guard:denied", LinkFeedback.Msg.NOT_ALLOWED),
        Triple(ApplyStatus.REJECTED, "guard:no-request", LinkFeedback.Msg.NOT_ALLOWED), Triple(ApplyStatus.REJECTED, "bad:by", LinkFeedback.Msg.NOT_ALLOWED),
        Triple(ApplyStatus.REJECTED, "bad:sound", LinkFeedback.Msg.NOT_ALLOWED), Triple(ApplyStatus.REJECTED, "bad:series-span", LinkFeedback.Msg.GENERIC),
        Triple(ApplyStatus.REJECTED, "internal:IllegalStateException", LinkFeedback.Msg.GENERIC), Triple(ApplyStatus.REJECTED, "unknown-change", LinkFeedback.Msg.GENERIC),
        Triple(ApplyStatus.REJECTED, "", LinkFeedback.Msg.GENERIC),
        Triple(ApplyStatus.DUPLICATE, "dup:APPLIED", LinkFeedback.Msg.DUP_DONE), Triple(ApplyStatus.DUPLICATE, "dup:REJECTED", LinkFeedback.Msg.DUP_REFUSED),
        Triple(ApplyStatus.DUPLICATE, "dup:NEEDS_APPROVAL", LinkFeedback.Msg.DUP_WAITING), Triple(ApplyStatus.DUPLICATE, "", LinkFeedback.Msg.DUP_DONE),
        Triple(ApplyStatus.NEEDS_APPROVAL, "guard:user-alarm", LinkFeedback.Msg.WAITING),
    )
    for ((st, why, want) in table) check("message $st '$why'", L.message(st, why), want)
    // no REJECTED reason of agent-ready §5.2 / §5.1 is ever silent
    val reasons = listOf("bad:requestId", "bad:by", "bad:uuid", "unknown-alarm", "bad:uuid-taken", "bad:uuid-deleted",
        "limit:alarms", "bad:groupUuid", "unknown-group", "bad:hour", "bad:minute", "bad:days", "bad:date", "bad:past-date",
        "bad:until", "bad:series-style", "bad:series-interval", "bad:series-count", "bad:series-span", "bad:label", "bad:sound",
        "bad:volume", "bad:snoozeMin", "bad:snoozeMax", "bad:gradualSec", "bad:wakeCheckMin", "bad:sunriseMin",
        "bad:empty-patch", "nothing-to-skip", "already-skipping", "bad:range", "bad:range-too-long", "bad:note",
        "bad:range-exists", "unknown-range", "limit:ranges", "internal:X", "not-pending", "no-request", "guard:denied")
    check("every REJECTED reason gets a refusal toast",
        reasons.filter { L.message(ApplyStatus.REJECTED, it) in setOf(LinkFeedback.Msg.NONE, LinkFeedback.Msg.DUP_DONE, LinkFeedback.Msg.DUP_REFUSED, LinkFeedback.Msg.DUP_WAITING, LinkFeedback.Msg.WAITING) }, emptyList<String>())
    check("step per status", ApplyStatus.values().map { L.step(ApplyResult(it)) },
        listOf(LinkFeedback.Step.CONFIRM, LinkFeedback.Step.REFUSE, LinkFeedback.Step.CONFIRM, LinkFeedback.Step.ALREADY))
    // multi-request confirm screen: the first result that didn't apply is the one told
    val ok = ApplyResult(ApplyStatus.APPLIED)
    val no = ApplyResult(ApplyStatus.REJECTED, "unknown-alarm")
    val dup = ApplyResult(ApplyStatus.DUPLICATE, "dup:APPLIED")
    check("pick: nothing answered -> null", L.pick(emptyList()), null)
    check("pick: all applied -> null (quiet close)", L.pick(listOf(ok, ok)), null)
    check("pick: applied + refused -> refused", L.pick(listOf(ok, no)), no)
    check("pick: duplicate first -> duplicate", L.pick(listOf(dup, no)), dup)
    // E4: the add's day is the date it asks for — never a relative word for another day
    check("witness: the old rule labels date=2020-01-01 7:00 as tomorrow", DisplayRules.oneOffDate(7, 0, LocalDate.of(2020, 1, 1), null, now, Z), d(11, 9))
    check("addDay: date=2020-01-01 -> 2020-01-01", L.addDay(7, 0, 0, LocalDate.of(2020, 1, 1), now, Z), LocalDate.of(2020, 1, 1))
    check("addDay: date=2026-11-20 -> Nov 20", L.addDay(9, 41, 0, d(11, 20), now, Z), d(11, 20))
    check("addDay: no date, 7:00 after 8:24 PM -> tomorrow", L.addDay(7, 0, 0, null, now, Z), d(11, 9))
    check("addDay: no date, 11:00 PM after 8:24 PM -> today", L.addDay(23, 0, 0, null, now, Z), d(11, 8))
    check("addDay: repeating -> null (the days are shown)", L.addDay(7, 15, Days.WEEKEND, null, now, Z), null)
    check("addDay: date today, time ahead -> today", L.addDay(22, 0, 0, d(11, 8), now, Z), d(11, 8))
    // N1: an Every-N-hours interval is told in hours (+ minutes when not whole), never "every 180 min"
    val hp = listOf(60, 90, 180, 210, 690, 720).map { X02Fmt.hoursParts(it) }
    check("hoursParts 60/90/180/210/690/720", hp, listOf(Pair(1, 0), Pair(1, 30), Pair(3, 0), Pair(3, 30), Pair(11, 30), Pair(12, 0)))
    check("speaksHours: HOURLY yes, REPEAT no, none no",
        listOf(X02Fmt.speaksHours(Series(180, 3, Series.HOURLY)), X02Fmt.speaksHours(Series(10, 3)), X02Fmt.speaksHours(null)),
        listOf(true, false, false))
}

// ---------------------------------------------------------------- 0.2.0 fix lane F5: the row time rule (QA-EMU E6)
// DisplayRules.shown / shownAt / shownDate: a row's time and its day name ONE instant. States are built with the REAL
// engine (Engine.pendingRing), so each scene first checks the ring the engine really returns.
fun f5ShownTests() {
    group = "f5-shown"
    val R = DisplayRules
    fun ring(a: Alarm, s: AlarmState): Ring? = Engine.pendingRing(a, null, s, Z)
    fun shown(a: Alarm, s: AlarmState, now: Long, labelled: Boolean = true) = R.shown(a, ring(a, s), now, Z, labelled)
    fun S(at: Long?, h: Int, m: Int) = DisplayRules.Shown(at, h, m)
    fun kindAt(r: Ring?) = r?.let { Pair(it.kind, it.at) }
    val sun9 = at(2026, 11, 8, 9, 0)
    // QA-Hourly: one-off 10:00 PM Sun Nov 8, every 3 h until 7:00 AM (Series 180 min x 3, HOURLY)
    val hourly = Alarm(id = 1, hour = 22, minute = 0, date = d(11, 8), series = Series(180, 3, Series.HOURLY), armedAt = sun9)
    val s0 = AlarmState(1, watermark = sun9)
    val r22 = at(2026, 11, 8, 22, 0); val r01 = at(2026, 11, 9, 1, 0); val r04 = at(2026, 11, 9, 4, 0); val r07 = at(2026, 11, 9, 7, 0)
    check("witness: the night's planned rings", Engine.seriesRings(hourly, r22), listOf(r22, r01, r04, r07))
    // HOURLY first ring: the night's MAIN ring, at its set time, today
    val now21 = at(2026, 11, 8, 21, 0)
    check("hourly first ring: engine MAIN 10:00 PM", kindAt(ring(hourly, s0)), Pair(RingKind.MAIN, r22))
    check("hourly first ring: shown 10:00 PM", shown(hourly, s0, now21), S(r22, 22, 0))
    check("hourly first ring: not labelled = same", shown(hourly, s0, now21, false), S(r22, 22, 0))
    check("hourly first ring: day = Sun", R.shownDate(shown(hourly, s0, now21), now21, Z), d(11, 8))
    // HOURLY later feed (its 10:00 PM ring done): the 1:00 AM feed, Mon, never "10:00 PM" with Monday's day
    val sAfter22 = AlarmState(1, watermark = r22)
    val now23 = at(2026, 11, 8, 23, 0)
    check("later feed: engine SERIES 1:00 AM Mon", kindAt(ring(hourly, sAfter22)), Pair(RingKind.SERIES, r01))
    check("later feed: witness its occurrence is Sun 10:00 PM", ring(hourly, sAfter22)?.occurrence, r22)
    check("later feed: shown 1:00 AM", shown(hourly, sAfter22, now23), S(r01, 1, 0))
    check("later feed: not labelled = same", shown(hourly, sAfter22, now23, false), S(r01, 1, 0))
    check("later feed: day = Mon (Tomorrow)", R.shownDate(shown(hourly, sAfter22, now23), now23, Z), d(11, 9))
    check("witness: the 0.1.1 day rule names Sun for that ring", R.oneOffDate(22, 0, d(11, 8), r22, now23, Z), d(11, 8))
    // after a skip (the QA scene: its 10:00 PM ring skipped -> the next real ring is Mon 1:00 AM)
    val skipped = hourly.copy(skipRingAt = r22)
    val now2130 = at(2026, 11, 8, 21, 30)
    check("after skip: engine SERIES 1:00 AM Mon", kindAt(ring(skipped, s0)), Pair(RingKind.SERIES, r01))
    check("after skip: row shown 1:00 AM (was 10:00 PM)", shown(skipped, s0, now2130), S(r01, 1, 0))
    check("after skip: mini line (not labelled) 1:00 AM", shown(skipped, s0, now2130, false), S(r01, 1, 0))
    check("after skip: day = Mon (Tomorrow)", R.shownDate(shown(skipped, s0, now2130), now2130, Z), d(11, 9))
    check("after skip: the skipped head's own time = 10:00 PM", R.shownAt(skipped, r22, Z), S(r22, 22, 0))
    check("after skip: Skip/Undo of a later feed = 1:00 AM", R.shownAt(skipped, r01, Z), S(r01, 1, 0))
    // past midnight: next feed 4:00 AM today (Mon); the 0.1.1 card read "10:00 PM · Today"
    val sAfter01 = AlarmState(1, watermark = r01)
    val now0130 = at(2026, 11, 9, 1, 30)
    check("past midnight: shown 4:00 AM", shown(hourly, sAfter01, now0130), S(r04, 4, 0))
    check("past midnight: day = Mon (Today)", R.shownDate(shown(hourly, sAfter01, now0130), now0130, Z), d(11, 9))
    check("witness: the 0.1.1 rule paired 10:00 PM with today", R.oneOffDate(22, 0, d(11, 8), r22, now0130, Z), d(11, 9))
    // HOURLY feed snoozed: labelled rows keep the feed it came from (their state says "Snoozed until 1:05 AM"),
    // the Next / Clock widgets show the snooze itself
    val sSnz = AlarmState(1, watermark = r01, snoozeUntil = r01 + 5 * MIN, snoozeCount = 1, snoozeOccurrence = r22)
    val now0102 = r01 + 2 * MIN
    check("hourly snoozed: engine SNOOZE 1:05 AM", kindAt(ring(hourly, sSnz)), Pair(RingKind.SNOOZE, r01 + 5 * MIN))
    check("hourly snoozed: labelled = its 1:00 AM feed", shown(hourly, sSnz, now0102), S(r01, 1, 0))
    check("hourly snoozed: not labelled = 1:05 AM", shown(hourly, sSnz, now0102, false), S(r01 + 5 * MIN, 1, 5))
    // the night is over: no ring -> the set time, no instant
    val sDone = AlarmState(1, watermark = r07)
    check("hourly done: engine no ring", ring(hourly, sDone), null)
    check("hourly done: shown = set time, no instant", shown(hourly, sDone, r07 + MIN), S(null, 22, 0))
    // plain daily 7:00
    val daily = Alarm(id = 2, hour = 7, minute = 0, days = Days.EVERY_DAY, armedAt = sun9 - 24 * H)
    val sD = AlarmState(2, watermark = at(2026, 11, 8, 5, 0))
    val now6 = at(2026, 11, 8, 6, 0)
    check("daily: engine MAIN 7:00", kindAt(ring(daily, sD)), Pair(RingKind.MAIN, at(2026, 11, 8, 7, 0)))
    check("daily: shown 7:00", shown(daily, sD, now6), S(at(2026, 11, 8, 7, 0), 7, 0))
    check("daily: not labelled = same", shown(daily, sD, now6, false), S(at(2026, 11, 8, 7, 0), 7, 0))
    // one-off dated Mon 8:30
    val one = Alarm(id = 3, hour = 8, minute = 30, date = d(11, 9), armedAt = sun9)
    val sO = AlarmState(3, watermark = sun9)
    check("one-off: shown 8:30 Mon", shown(one, sO, sun9), S(at(2026, 11, 9, 8, 30), 8, 30))
    check("one-off: day = Mon", R.shownDate(shown(one, sO, sun9), sun9, Z), d(11, 9))
    check("one-off: same day as the 0.1.1 rule", R.shownDate(shown(one, sO, sun9), sun9, Z),
        R.oneOffDate(8, 30, d(11, 9), ring(one, sO)?.occurrence, sun9, Z))
    // snoozed (daily 6:00 snoozed to 6:25): labelled rows keep 6:00 today ("Snoozed until 6:25 AM" says the rest)
    val six = Alarm(id = 4, hour = 6, minute = 0, days = Days.EVERY_DAY, armedAt = sun9 - 24 * H)
    val o6 = at(2026, 11, 8, 6, 0)
    val sS = AlarmState(4, watermark = o6, snoozeUntil = o6 + 25 * MIN, snoozeCount = 1, snoozeOccurrence = o6)
    check("snoozed: engine SNOOZE 6:25", kindAt(ring(six, sS)), Pair(RingKind.SNOOZE, o6 + 25 * MIN))
    check("snoozed: labelled = 6:00 today", shown(six, sS, o6 + 10 * MIN), S(o6, 6, 0))
    check("snoozed: not labelled = 6:25", shown(six, sS, o6 + 10 * MIN, false), S(o6 + 25 * MIN, 6, 25))
    // snoozed past midnight (one-off 11:55 PM Sun -> 12:05 AM Mon): last night's 11:55 PM is never "Today"
    val late = Alarm(id = 5, hour = 23, minute = 55, date = d(11, 8), armedAt = sun9)
    val o2355 = at(2026, 11, 8, 23, 55)
    val sL = AlarmState(5, watermark = o2355, snoozeUntil = o2355 + 10 * MIN, snoozeCount = 1, snoozeOccurrence = o2355)
    val now0001 = at(2026, 11, 9, 0, 1)
    check("snoozed past midnight: engine SNOOZE 12:05 AM", kindAt(ring(late, sL)), Pair(RingKind.SNOOZE, o2355 + 10 * MIN))
    check("snoozed past midnight: labelled = 12:05 AM", shown(late, sL, now0001), S(o2355 + 10 * MIN, 0, 5))
    check("snoozed past midnight: day = Mon", R.shownDate(shown(late, sL, now0001), now0001, Z), d(11, 9))
    check("snoozed before midnight: labelled = 11:55 PM Sun", shown(late, sL, o2355 + 2 * MIN), S(o2355, 23, 55))
    // minute series ("then every 5 min x 3"), its main ring done
    val ser = six.copy(id = 6, series = Series(5, 3))
    val sSer = AlarmState(6, watermark = o6)
    check("minute series: engine SERIES 6:05", kindAt(ring(ser, sSer)), Pair(RingKind.SERIES, o6 + 5 * MIN))
    check("minute series: labelled = 6:00 (\"then 2 more\")", shown(ser, sSer, o6 + MIN), S(o6, 6, 0))
    check("minute series: not labelled = 6:05", shown(ser, sSer, o6 + MIN, false), S(o6 + 5 * MIN, 6, 5))
    // wake-up check pending (re-rings 6:12)
    val sW = AlarmState(4, watermark = o6, wakePromptAt = o6 + 2 * MIN, wakeRingAt = o6 + 12 * MIN, wakeOccurrence = o6, wakeCount = 1)
    check("wake check: engine WAKE_CHECK 6:12", kindAt(ring(six, sW)), Pair(RingKind.WAKE_CHECK, o6 + 12 * MIN))
    check("wake check: labelled = 6:00", shown(six, sW, o6 + 3 * MIN), S(o6, 6, 0))
    check("wake check: not labelled = 6:12", shown(six, sW, o6 + 3 * MIN, false), S(o6 + 12 * MIN, 6, 12))
    // off alarm: no ring -> the set time, no instant (its day stays the off-row rule, oneOffDate)
    val off = one.copy(enabled = false)
    check("off: engine no ring", ring(off, sO), null)
    check("off: shown = set time", shown(off, sO, sun9), S(null, 8, 30))
    check("off: no day instant", R.shownDate(shown(off, sO, sun9), sun9, Z), null)
    // DST gap: a 2:30 AM daily on the 2027 spring-forward day rings at the gap's end, 3:00 AM — and since F6 (R5-delta2
    // N4) every surface shows that real ring time (F5 showed the set 2:30 here while the Alarms header said 3:00 AM)
    val z1 = ZonedDateTime.of(2027, 3, 14, 1, 0, 0, 0, Z).toInstant().toEpochMilli()
    val gap = Alarm(id = 7, hour = 2, minute = 30, days = Days.EVERY_DAY, armedAt = z1 - 24 * H)
    val rg = ring(gap, AlarmState(7, watermark = z1))
    check("DST gap: rings at the gap's end", rg?.at, Engine.instantFor(LocalDate.of(2027, 3, 14), 2, 30, Z))
    check("DST gap: shows the real ring 3:00 (F6 N4)", rg?.let { R.shown(gap, it, z1, Z) }, S(rg?.at, 3, 0))
    check("DST gap: not labelled shows 3:00 too (F6 N4)", rg?.let { R.shown(gap, it, z1, Z, false) }, S(rg?.at, 3, 0))
    // DST night: one-off 10:00 PM Oct 31 2026 every 3 h x 3 -> 22:00, 01:00 PDT, 03:00 PST, 06:00 PST (absolute spacing)
    val oct = Alarm(id = 8, hour = 22, minute = 0, date = LocalDate.of(2026, 10, 31), series = Series(180, 3, Series.HOURLY),
        armedAt = at(2026, 10, 31, 9, 0))
    val plan = Engine.seriesRings(oct, at(2026, 10, 31, 22, 0))
    val sOct = AlarmState(8, watermark = plan[1])
    check("DST night: engine SERIES = 3rd planned ring", kindAt(ring(oct, sOct)), Pair(RingKind.SERIES, plan[2]))
    check("DST night: shows its wall clock 3:00 AM", shown(oct, sOct, plan[1] + 30 * MIN), S(plan[2], 3, 0))
    // sweep over the QA night (plain, skipped, snoozed feeds): the row's time on the row's day is ONE instant —
    // not labelled exactly the ring, labelled the ring or a planned ring of its occurrence, never before today, and
    // a feed is never labelled with the night's 10:00 PM start
    var bad = 0; var cnt = 0
    val rnd = Random(20261109)
    for (k in 0 until 600) {
        val now = r22 - 2 * H + rnd.nextLong(0, 11 * H)
        val wm = listOf(sun9, r22, r01, r04).filter { it <= now }.maxOrNull() ?: sun9   // rings that already fired
        val a = if (rnd.nextBoolean()) hourly else skipped
        val st = if (wm > sun9 && now - wm < 5 * MIN && rnd.nextBoolean())
            AlarmState(1, watermark = wm, snoozeUntil = wm + 5 * MIN, snoozeCount = 1, snoozeOccurrence = r22)
            else AlarmState(1, watermark = wm)
        val n = ring(a, st) ?: continue
        cnt++
        for (lab in listOf(true, false)) {
            val sh = R.shown(a, n, now, Z, lab)
            val x = sh.at
            if (x == null) { bad++; continue }
            val wall = Instant.ofEpochMilli(x).atZone(Z)
            if (Pair(wall.hour, wall.minute) != Pair(sh.hour, sh.minute)) bad++   // no DST change on this night
            if (!lab && x != n.at) bad++
            if (lab && x != n.at && x !in Engine.seriesRings(a, n.occurrence)) bad++
            if (day(x).isBefore(day(now))) bad++
            if (n.kind == RingKind.SERIES && sh.hour == 22) bad++
        }
    }
    check("sweep QA night ($cnt rings x 2 modes): bad", bad, 0)
    check("sweep QA night: enough rings", cnt >= 500, true)
}

// 0.2.0 fix lane F5: emulator QA NIT N5 (zh-TW) — the confirm title has no word space after its subject (「連結想要…」);
// a Latin-ending requester keeps the Latin–Chinese space (LinkFeedback.titleWho). Reads the real string resources.
fun f5ZhTitleTests() {
    group = "f5-zh-title"
    val L = LinkFeedback
    fun tpl(dir: String): String? {
        val x = java.io.File("app/src/main/res/$dir/strings_02.xml").readText()
        return Regex("<string name=\"x02_dl_title\">([^<]*)</string>").find(x)?.groupValues?.get(1)
    }
    val zh = tpl("values-zh-rTW"); val en = tpl("values")
    check("zh template has no word space", zh, "%1\$s想要%2\$s")
    check("en template unchanged", en, "%1\$s wants to %2\$s")
    check("zh title: link + add", zh?.let { String.format(it, L.titleWho("連結", true), "新增 上午 9:41 · QA-Rid") },
        "連結想要新增 上午 9:41 · QA-Rid")
    check("zh title: link + turn off", zh?.let { String.format(it, L.titleWho("連結", true), "關閉 一個鬧鐘") }, "連結想要關閉 一個鬧鐘")
    check("zh title: you / restore / agent word", listOf("你", "還原", "助理").map { L.titleWho(it, true) }, listOf("你", "還原", "助理"))
    check("zh title: Latin app label keeps its space", zh?.let { String.format(it, L.titleWho("Tasker", true), "關閉 上午 6:30") },
        "Tasker 想要關閉 上午 6:30")
    check("zh: digit-ending name keeps its space", L.titleWho("Agent 7", true), "Agent 7 ")
    check("zh: trailing space not doubled", L.titleWho("Tasker ", true), "Tasker ")
    check("zh: CJK-ending mixed name, no space", L.titleWho("Wakelu 助理", true), "Wakelu 助理")
    check("zh: empty stays empty", L.titleWho("", true), "")
    check("en: unchanged", listOf("A link", "Tasker", "連結").map { L.titleWho(it, false) }, listOf("A link", "Tasker", "連結"))
    check("en title", en?.let { String.format(it, L.titleWho("A link", false), "add 9:41 AM") }, "A link wants to add 9:41 AM")
}

// ---------------------------------------------------------------- 0.2.0 fix lane F6 (R5-delta2 S1 / N1 / N2)
// The one toast after the user's answer on the confirm screen (LinkFeedback.afterAnswer, what X02Entry.answerText words), the
// expired-card rule (allExpired / recheckIn), and the "still waiting" check on the REAL dedupe (X02Data.apply =
// External.apply on the F4 fixture; LinkFeedback.waitingLive). Allow that changed nothing is never a quiet close.
fun f6AnswerTests() {
    group = "f6-answer"
    val L = LinkFeedback
    val ok = ApplyResult(ApplyStatus.APPLIED)
    val no = ApplyResult(ApplyStatus.REJECTED, "unknown-alarm")
    val dup = ApplyResult(ApplyStatus.DUPLICATE, "dup:APPLIED")
    fun told(allow: Boolean, rs: List<ApplyResult?>) = L.afterAnswer(allow, rs).let { Triple(it.told, it.done, it.asked) }
    // S1: Allow after every request on the screen stopped waiting (the 10 minutes ran out, or the app was closed under
    // the screen): each token resolves to null. 0.2.0-F5 then closed exactly like a change that went through.
    check("S1 one expired -> EXPIRED (was the quiet close)", told(true, listOf(null)), Triple(LinkFeedback.Told.EXPIRED, 0, 1))
    check("S1 all of 3 expired -> EXPIRED", told(true, listOf(null, null, null)), Triple(LinkFeedback.Told.EXPIRED, 0, 3))
    check("S1 nothing asked at all -> EXPIRED, never quiet", told(true, emptyList()), Triple(LinkFeedback.Told.EXPIRED, 0, 0))
    check("S1 expired: no result to tell", L.afterAnswer(true, listOf(null, null)).let { Pair(it.first, it.index) }, Pair(null, -1))
    check("witness: the F4 rule told nothing for it", L.pick(listOf<ApplyResult?>(null, null).filterNotNull()), null)
    // N1: some done, some not -> "Done 1 of 2 — the rest didn't go through: <why>"
    val m1 = L.afterAnswer(true, listOf(ok, null))
    check("N1 done + expired -> MIXED 1 of 2", Triple(m1.told, m1.done, m1.asked), Triple(LinkFeedback.Told.MIXED, 1, 2))
    check("N1 done + expired: why = EXPIRED", L.mixedWhy(m1), LinkFeedback.Msg.EXPIRED)
    val m2 = L.afterAnswer(true, listOf(ok, no))
    check("N1 done + refused -> MIXED, the refusal told (index 1)", listOf(m2.told, m2.done, m2.asked, m2.first, m2.index), listOf(LinkFeedback.Told.MIXED, 1, 2, no, 1))
    check("N1 done + refused: why = alarm not found", L.mixedWhy(m2), LinkFeedback.Msg.UNKNOWN_ALARM)
    val m3 = L.afterAnswer(true, listOf(null, ok, no))
    check("N1 expired + done + refused: the real reason first", listOf(m3.told, m3.done, m3.asked, m3.first, m3.index), listOf(LinkFeedback.Told.MIXED, 1, 3, no, 2))
    val m4 = L.afterAnswer(true, listOf(ok, ApplyResult(ApplyStatus.DUPLICATE, "dup:NEEDS_APPROVAL")))
    check("N1 done + dup waiting, live -> still needs your OK", L.mixedWhy(m4, true), LinkFeedback.Msg.DUP_WAITING)
    check("N1 done + dup waiting, not live -> expired", L.mixedWhy(m4, false), LinkFeedback.Msg.DUP_EXPIRED)
    // F4 kept: nothing done -> that result's own toast; everything done -> quiet; Don't allow -> never told
    val r1 = L.afterAnswer(true, listOf(no))
    check("refused only -> RESULT, its own toast", listOf(r1.told, r1.first, r1.index), listOf(LinkFeedback.Told.RESULT, no, 0))
    val r2 = L.afterAnswer(true, listOf(null, dup))
    check("expired + duplicate, nothing done -> RESULT duplicate (index 1)", listOf(r2.told, r2.first, r2.index), listOf(LinkFeedback.Told.RESULT, dup, 1))
    check("all applied -> QUIET", told(true, listOf(ok, ok)), Triple(LinkFeedback.Told.QUIET, 2, 2))
    check("one applied -> QUIET", told(true, listOf(ok)), Triple(LinkFeedback.Told.QUIET, 1, 1))
    check("Don't allow, expired -> QUIET", told(false, listOf(null)).first, LinkFeedback.Told.QUIET)
    check("Don't allow, answered -> QUIET", told(false, listOf(ApplyResult(ApplyStatus.REJECTED, "guard:denied"))).first, LinkFeedback.Told.QUIET)
    check("Don't allow, nothing asked -> QUIET", told(false, emptyList()).first, LinkFeedback.Told.QUIET)
    // every screen of 1..3 requests: Allow that did less than asked is never quiet (and all done always is); with no
    // expired request it is exactly the F4 toast (pick) and the F4 haptic (confirm iff something applied); the first
    // real reason is the one told; Don't allow is never told
    val opts = listOf<ApplyResult?>(ok, no, dup, null)
    val screens = ArrayList<List<ApplyResult?>>()
    for (a in opts) { screens.add(listOf(a)); for (b in opts) { screens.add(listOf(a, b)); for (c in opts) screens.add(listOf(a, b, c)) } }
    var wrongTold = 0; var f4diff = 0; var hapticDiff = 0; var reasonLost = 0; var noWhy = 0
    for (s in screens) {
        val a = L.afterAnswer(true, s)
        if (a.done < a.asked && a.told == LinkFeedback.Told.QUIET) wrongTold++
        if (a.done == a.asked && a.told != LinkFeedback.Told.QUIET) wrongTold++
        if (L.afterAnswer(false, s).told != LinkFeedback.Told.QUIET) wrongTold++
        val nn = s.filterNotNull()
        if (nn.size == s.size && a.done == 0 && (a.told != LinkFeedback.Told.RESULT || a.first !== L.pick(nn))) f4diff++
        if (nn.size == s.size && a.done == a.asked && L.pick(nn) != null) f4diff++
        if ((a.done > 0) != nn.any { it.status == ApplyStatus.APPLIED }) hapticDiff++
        val firstNot = nn.firstOrNull { it.status != ApplyStatus.APPLIED }
        if (firstNot != null && a.first !== firstNot) reasonLost++
        if (a.told == LinkFeedback.Told.MIXED && L.mixedWhy(a) == LinkFeedback.Msg.NONE) noWhy++
    }
    check("sweep: 84 screens", screens.size, 84)
    check("sweep: Allow short of asked never quiet, all done always quiet, Don't allow never told", wrongTold, 0)
    check("sweep: without expired requests = the F4 toast", f4diff, 0)
    check("sweep: haptic = the F4 rule (confirm iff something applied)", hapticDiff, 0)
    check("sweep: the first real reason is the one told", reasonLost, 0)
    check("sweep: a MIXED toast always names a reason or expired", noWhy, 0)
    // the expired card: swap when nothing on the screen is still waiting; look again just after the last one runs out
    val ttl = 10 * MIN
    check("X02Repo.APPROVAL_TTL_MS = 10 min (the window the card and waitingLive use)", com.lulabs.wakelu.data.X02Repo.APPROVAL_TTL_MS, ttl)
    check("allExpired: 1 asked, 0 waiting -> expired card", L.allExpired(1, 0), true)
    check("allExpired: 3 asked, 0 waiting -> expired card", L.allExpired(3, 0), true)
    check("allExpired: 2 asked, 1 waiting -> the card stays", L.allExpired(2, 1), false)
    check("allExpired: nothing asked -> no swap", L.allExpired(0, 0), false)
    val n0 = at(2026, 11, 8, 20, 24)
    check("recheckIn: asked 5 min ago -> just after it runs out", L.recheckIn(listOf(n0 - 5 * MIN), n0, ttl), 5 * MIN + 500)
    check("recheckIn: the LAST to run out counts", L.recheckIn(listOf(n0 - 9 * MIN, n0 - 2 * MIN), n0, ttl), 8 * MIN + 500)
    check("recheckIn: at the edge -> 0.5 s", L.recheckIn(listOf(n0 - ttl), n0, ttl), 500L)
    check("recheckIn: already past -> 0.5 s", L.recheckIn(listOf(n0 - 11 * MIN), n0, ttl), 500L)
    check("recheckIn: none -> 0.5 s", L.recheckIn(emptyList(), n0, ttl), 500L)
    check("recheckIn: from the future (clock moved back) -> capped", L.recheckIn(listOf(n0 + 5 * MIN), n0, ttl), ttl + 60_500L)
    var early = 0
    for (k in 0..600) {
        val c = n0 - k * 1000L
        if (n0 + L.recheckIn(listOf(c), n0, ttl) - c <= ttl) early++   // X02Repo.pendingRequest: expired once > ttl
    }
    check("recheckIn: the look-again always lands after the request ran out", early, 0)
    // N2 on the real dedupe: a guarded link with a request id (the user's 6:30 AM off) waits for the user's OK; the same id again is
    // DUPLICATE dup:NEEDS_APPROVAL with no age limit (ExternalRun, unchanged) — "waiting" only while it can be answered
    val now = at(2026, 11, 8, 20, 24)
    val uU = "0b7d2f8e-6c4a-4f3e-8a21-9e5d7c3b1a02"
    val mine = Alarm(id = 1, hour = 6, minute = 30, days = Days.WEEKDAYS, enabled = true, armedAt = at(2026, 11, 1, 9, 0), uuid = uU)
    val d0 = StoreData(alarms = listOf(mine), states = mapOf(1L to AlarmState(1, watermark = at(2026, 11, 1, 9, 0))))
    val log0 = ChangeLog()
    val offRid = "wakelu://off?id=$uU&rid=morning"
    fun dry(log: ChangeLog, t: Long = now): ApplyResult? =
        (DeepLinks.parse(offRid) as? DeepLink.Change)?.let { X02Data.apply(d0, log, it.change, "deeplink", t, Z) }
    val r0 = dry(log0)
    check("witness: first time -> NEEDS_APPROVAL guard:user-alarm, id kept",
        r0?.let { Triple(it.status, it.reason, it.change?.requestId) }, Triple(ApplyStatus.NEEDS_APPROVAL, "guard:user-alarm", "morning"))
    val logW = r0?.change?.let { Changes.append(log0, it) } ?: log0
    val seq = logW.entries.lastOrNull()?.seq ?: -1L
    val rD = dry(logW, now + 15 * MIN)
    check("witness: same id 15 min later -> DUPLICATE dup:NEEDS_APPROVAL", rD?.let { Pair(it.status, it.reason) }, Pair(ApplyStatus.DUPLICATE, "dup:NEEDS_APPROVAL"))
    check("isDupWaiting: that one", rD?.let { L.isDupWaiting(it) }, true)
    check("isDupWaiting: dup:APPLIED no", L.isDupWaiting(dup), false)
    check("isDupWaiting: NEEDS_APPROVAL itself no", r0?.let { L.isDupWaiting(it) }, false)
    fun live(log: ChangeLog, t: Long, by: String = "deeplink", rid: String = "morning") = L.waitingLive(log, by, rid, t, ttl)
    check("waitingLive: 5 min later -> still waiting", live(logW, now + 5 * MIN), true)
    check("waitingLive: exactly 10 min -> still waiting (pendingRequest's edge)", live(logW, now + ttl), true)
    check("waitingLive: 10 min + 1 ms -> expired", live(logW, now + ttl + 1), false)
    check("waitingLive: an hour later -> expired", live(logW, now + H), false)
    check("N2 toast an hour later -> DUP_EXPIRED (was \"Already waiting for your OK\" forever)",
        rD?.let { L.message(it.status, it.reason, live(logW, now + H)) }, LinkFeedback.Msg.DUP_EXPIRED)
    check("N2 toast 5 min later -> DUP_WAITING (unchanged)", rD?.let { L.message(it.status, it.reason, live(logW, now + 5 * MIN)) }, LinkFeedback.Msg.DUP_WAITING)
    check("waitingLive: clock moved back 1 min -> still waiting", live(logW, now - MIN), true)
    check("waitingLive: clock moved back 2 min -> not (pendingRequest's rule)", live(logW, now - 2 * MIN), false)
    check("waitingLive: another source, same id -> not", live(logW, now + MIN, by = "app:com.example"), false)
    check("waitingLive: another id -> not", live(logW, now + MIN, rid = "evening"), false)
    check("waitingLive: no id -> not", live(logW, now + MIN, rid = ""), false)
    // decided from the notification (Don't allow / Allow): the dedupe names that decision; never "waiting"
    val dn = X02Data.deny(logW, seq, now + 2 * MIN)
    val logD = dn.change?.let { Changes.append(logW, it) } ?: logW
    check("after Don't allow: dedupe -> dup:REJECTED", dry(logD, now + 3 * MIN)?.reason, "dup:REJECTED")
    check("after Don't allow: not waiting", live(logD, now + 3 * MIN), false)
    val ap = X02Data.approve(d0, logW, seq, now + 2 * MIN, Z)
    val logA = ap.change?.let { Changes.append(logW, it) } ?: logW
    check("witness: approve -> APPLIED", ap.status, ApplyStatus.APPLIED)
    check("after Allow: dedupe -> dup:APPLIED", dry(logA, now + 3 * MIN)?.reason, "dup:APPLIED")
    check("after Allow: not waiting", live(logA, now + 3 * MIN), false)
    // matched only in the seen list (its entry trimmed away): nothing can answer it any more -> expired
    val logS = logW.copy(entries = emptyList())
    check("witness: seen only -> still DUPLICATE dup:NEEDS_APPROVAL", dry(logS, now + MIN)?.reason, "dup:NEEDS_APPROVAL")
    check("seen only -> not waiting", live(logS, now + MIN), false)
    // the 1- and 2-argument message (every other caller) is unchanged; waitingLive only affects dup:NEEDS_APPROVAL
    check("message 2-arg: dup:NEEDS_APPROVAL still DUP_WAITING", L.message(ApplyStatus.DUPLICATE, "dup:NEEDS_APPROVAL"), LinkFeedback.Msg.DUP_WAITING)
    check("message(r) unchanged", rD?.let { L.message(it) }, LinkFeedback.Msg.DUP_WAITING)
    check("waitingLive = false leaves every other result alone",
        listOf(L.message(ApplyStatus.DUPLICATE, "dup:APPLIED", false), L.message(ApplyStatus.DUPLICATE, "dup:REJECTED", false),
            L.message(ApplyStatus.REJECTED, "unknown-alarm", false), L.message(ApplyStatus.NEEDS_APPROVAL, "guard:user-alarm", false),
            L.message(ApplyStatus.APPLIED, "", false)),
        listOf(LinkFeedback.Msg.DUP_DONE, LinkFeedback.Msg.DUP_REFUSED, LinkFeedback.Msg.UNKNOWN_ALARM, LinkFeedback.Msg.WAITING, LinkFeedback.Msg.NONE))
    // the new strings (real resource files): both languages, same placeholders, zh without word spaces, Lu Labs only
    fun f6strings(dir: String): Map<String, String> {
        val x = java.io.File("app/src/main/res/$dir/strings_02a.xml").readText()
        return Regex("<string name=\"(x02f6_[a-z_]+)\">([^<]*)</string>").findAll(x)
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    }
    val en = f6strings("values"); val zh = f6strings("values-zh-rTW")
    check("10 new strings in EN", en.size, 10)
    check("the same names in zh", zh.keys.sorted(), en.keys.sorted())
    fun ph(s: String) = Regex("%[0-9]\\\$[sd]").findAll(s).map { it.value }.sorted().toList()
    check("the same placeholders", en.keys.filter { ph(en[it] ?: "") != ph(zh[it] ?: "") }, emptyList<String>())
    val cjk = "[\\u4e00-\\u9fff\\u3000-\\u303f\\uff00-\\uffef]"
    val spaced = Regex("$cjk $cjk")
    check("zh: no space between Chinese words", zh.filterValues { spaced.containsMatchIn(it) }.keys.toList(), emptyList<String>())
    check("no email address", (en.values + zh.values).filter { it.contains("@") }, emptyList<String>())
    check("EN mixed", en["x02f6_mixed"]?.let { String.format(it, 1, 2, en["x02f6_r_expired"]) },
        "Done 1 of 2 — the rest didn't go through: the request expired")
    check("zh mixed", zh["x02f6_mixed"]?.let { String.format(it, 1, 2, zh["x02f6_r_expired"]) }, "已完成 2 項中的 1 項，其餘沒有完成：要求已過期")
    check("EN expired body", en["x02f6_expired_body"]?.let { String.format(it, 10) }, "Requests wait 10 minutes for your OK. Nothing changed — try again.")
    check("zh expired body", zh["x02f6_expired_body"]?.let { String.format(it, 10) }, "要求只會等你確認 10 分鐘。沒有任何變更，請再試一次。")
}

// ---------------------------------------------------------------- 0.2.0 fix lane F6: one ring time everywhere (N4)
// R5-delta2 N4: on the spring-forward day a 2:30 AM alarm rings at 3:00 AM (the gap's end). The Alarms widget header
// (wall clock) said 3:00 while its rows and the Next widget said 2:30. Since F6 every surface shows the real ring —
// DisplayRules.shownAt is the wall clock of the ring, and the header goes through it.
fun f6DstTests() {
    group = "f6-dst"
    val R = DisplayRules
    fun ring(a: Alarm, s: AlarmState): Ring? = Engine.pendingRing(a, null, s, Z)
    fun S(at: Long?, h: Int, m: Int) = DisplayRules.Shown(at, h, m)
    fun hm(s: DisplayRules.Shown?) = s?.let { Pair(it.hour, it.minute) }
    fun wall(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(Z).let { z -> Pair(z.hour, z.minute) } }
    fun three(a: Alarm, r: Ring?, now: Long) = r?.let { listOf(hm(R.shown(a, it, now, Z)), hm(R.shown(a, it, now, Z, false)), hm(R.shownAt(a, it.at, Z))) }
    val spring = LocalDate.of(2027, 3, 14)
    val z1 = ZonedDateTime.of(2027, 3, 14, 1, 0, 0, 0, Z).toInstant().toEpochMilli()
    val t3 = ZonedDateTime.of(2027, 3, 14, 3, 0, 0, 0, Z).toInstant().toEpochMilli()
    check("witness: 1:00 AM PST -> 3:00 AM PDT is one hour (no 2:00-2:59 that day)", t3 - z1, H)
    // the N4 scene: 2:30 AM daily
    val gap = Alarm(id = 7, hour = 2, minute = 30, days = Days.EVERY_DAY, armedAt = z1 - 24 * H)
    val sG = AlarmState(7, watermark = z1)
    val rg = ring(gap, sG)
    check("engine: MAIN at 3:00 AM PDT", rg?.let { Pair(it.kind, it.at) }, Pair(RingKind.MAIN, t3))
    check("witness: 2:30's own instant that day is the ring (why F5 showed 2:30)", Engine.instantFor(spring, 2, 30, Z), t3)
    val row = rg?.let { R.shown(gap, it, z1, Z) }            // the app's card + the Alarms widget rows (labelled)
    val next = rg?.let { R.shown(gap, it, z1, Z, false) }    // the Next widget / the Clock widget's lines
    val head = rg?.let { R.shownAt(gap, it.at, Z) }          // the Alarms widget header (F6) + Skip / Undo
    check("row = 3:00", row, S(t3, 3, 0))
    check("Next widget = 3:00", next, S(t3, 3, 0))
    check("Alarms header = 3:00 (its F5 wall-clock text, unchanged)", head, S(t3, 3, 0))
    check("header = row = Next: one time", setOf(hm(row), hm(next), hm(head)).size, 1)
    check("day = Sun Mar 14", row?.let { R.shownDate(it, z1, Z) }, spring)
    // the day after, 2:30 AM exists again
    val t230 = ZonedDateTime.of(2027, 3, 15, 2, 30, 0, 0, Z).toInstant().toEpochMilli()
    val r15 = ring(gap, AlarmState(7, watermark = t3))
    check("next day: engine 2:30 AM Mon", r15?.at, t230)
    check("next day: row / Next / header 2:30", three(gap, r15, t3 + MIN), listOf(Pair(2, 30), Pair(2, 30), Pair(2, 30)))
    // a one-off set inside the gap (2:15 AM that Sunday)
    val one = Alarm(id = 8, hour = 2, minute = 15, date = spring, armedAt = z1 - H)
    val ro = ring(one, AlarmState(8, watermark = z1 - H))
    check("one-off 2:15 in the gap: engine 3:00", ro?.at, t3)
    check("one-off: row / Next / header 3:00", three(one, ro, z1), listOf(Pair(3, 0), Pair(3, 0), Pair(3, 0)))
    // snoozed across the gap: 1:55 AM + 10 min rings at 3:05 PDT; labelled rows keep the 1:55 their state line explains
    val early = Alarm(id = 9, hour = 1, minute = 55, days = Days.EVERY_DAY, armedAt = z1 - 24 * H)
    val o155 = ZonedDateTime.of(2027, 3, 14, 1, 55, 0, 0, Z).toInstant().toEpochMilli()
    val sS = AlarmState(9, watermark = o155, snoozeUntil = o155 + 10 * MIN, snoozeCount = 1, snoozeOccurrence = o155)
    val rs = ring(early, sS)
    check("snooze across the gap: engine SNOOZE at 3:05 PDT", rs?.let { Pair(it.kind, wall(it.at)) }, Pair(RingKind.SNOOZE, Pair(3, 5)))
    check("snooze: labelled row 1:55 / Next 3:05 / header 3:05", three(early, rs, o155 + 2 * MIN), listOf(Pair(1, 55), Pair(3, 5), Pair(3, 5)))
    // fall back (2026-11-01: 1:00-1:59 happens twice): a 1:30 AM daily shows 1:30 everywhere
    val fb = Alarm(id = 10, hour = 1, minute = 30, days = Days.EVERY_DAY, armedAt = at(2026, 10, 30, 9, 0))
    val wmFb = at(2026, 11, 1, 0, 0)
    val rf = ring(fb, AlarmState(10, watermark = wmFb))
    check("fall back: engine rings at a 1:30 AM", wall(rf?.at), Pair(1, 30))
    check("fall back: row / Next / header 1:30", three(fb, rf, wmFb), listOf(Pair(1, 30), Pair(1, 30), Pair(1, 30)))
    // every set time inside the gap (2:00-2:59): rings 3:00 and every surface says 3:00, never a time the clock skipped
    var bad = 0
    for (mi in 0 until 60) {
        val a = gap.copy(minute = mi)
        val r = ring(a, sG)
        if (r == null) { bad++; continue }
        if (r.at != t3) bad++
        val sh = listOf(R.shown(a, r, z1, Z), R.shown(a, r, z1, Z, false), R.shownAt(a, r.at, Z))
        if (sh.any { Pair(it.hour, it.minute) != Pair(3, 0) || it.at != t3 }) bad++
    }
    check("gap sweep 2:00-2:59 x 3 surfaces: bad", bad, 0)
    // shownAt = the wall clock of its instant at every instant of 2026-2027 (every 7 min, all four DST changes): the
    // header text is exactly its F5 text for every ring, and everything else meets it
    var diff = 0; var n = 0
    var tt = at(2026, 1, 1, 0, 0)
    val end = at(2028, 1, 1, 0, 0)
    while (tt < end) {
        n++
        val s = R.shownAt(gap, tt, Z)
        if (hm(s) != wall(tt) || s.at != tt) diff++
        tt += 7 * MIN
    }
    check("shownAt = wall clock over $n instants: diff", diff, 0)
}

// 0.2.0 fix lane F7 (UX review R6). Pure rules + the real string / colour resources:
//  f7-widget   M1 a skipped Every-N-hours ring's state keeps its time in EVERY form (or none) — WidgetCues.compactClock /
//              skipRingForms / dropsWhenCut, swept over every hour x 4 minutes x en/zh x 12/24 h with the app's templates;
//              M2/U2 the Next alarm widget's big time is always the real next ring — WidgetCues.nextPlan (+ a random
//              sweep: never a skipped instant as the big time) and noteByDay.
//  f7-zh-space S2 zh verb + object with no word space (「關閉一個鬧鐘」), one space before a Latin / digit object
//              (「關閉 07:00」, 「關閉 Gym」) — X02Fmt.objText + every zh x02_req_* / x02_log_* template.
//  f7-strings  S1 day-off pill, S3 quick-add repeat message, NITs N3/N4/N5/N7/N8 strings, strings_02f7 parity, M3
//              Dialogs.dangerNight + db_danger contrast on the measured dialog backgrounds.
fun f7Res(dir: String, file: String): String = java.io.File("app/src/main/res/$dir/$file").readText()
fun f7Str(dir: String, file: String, name: String): String? =
    Regex("<string name=\"" + Regex.escape(name) + "\">([^<]*)</string>").find(f7Res(dir, file))?.groupValues?.get(1)
        ?.replace("\\'", "'")

fun f7WidgetTests() {
    group = "f7-widget"
    val C = com.lulabs.wakelu.widget.WidgetCues
    check("hour12", listOf(0, 1, 11, 12, 13, 22, 23).map { C.hour12(it) }, listOf(12, 1, 11, 12, 1, 10, 11))
    check("en 12h whole hour -> hour text", C.compactClock(0, "10:00", "PM", false, "10 PM"), "10 PM")
    check("en 12h 10:30 -> none (no marker-less time)", C.compactClock(30, "10:30", "PM", false, "x"), null)
    check("zh 12h whole hour -> 下午10點", C.compactClock(0, "10:00", "下午", true, "下午10點"), "下午10點")
    check("zh 12h 10:30 -> 下午10:30", C.compactClock(30, "10:30", "下午", true, "x"), "下午10:30")
    check("24h -> digits", C.compactClock(0, "22:00", null, true, ""), "22:00")
    check("forms: full, compact, none", C.skipRingForms("Skips 10:00 PM", "Skips 10 PM"), listOf("Skips 10:00 PM", "Skips 10 PM", ""))
    check("forms: no compact", C.skipRingForms("Skips 10:30 PM", null), listOf("Skips 10:30 PM", ""))
    check("forms: compact = full dropped", C.skipRingForms("Skips 22:00", "Skips 22:00"), listOf("Skips 22:00", ""))
    check("dropsWhenCut: skip-ring forms", C.dropsWhenCut(C.skipRingForms("Skips 1:00 AM", "Skips 1 AM")), true)
    check("dropsWhenCut: other states keep W's rule", listOf(listOf("Off"), listOf("Skipping tomorrow", "Skipped"),
        listOf("Snoozed until 6:55 AM", "Snoozed")).map { C.dropsWhenCut(it) }, listOf(false, false, false))
    check("dropsWhenCut: lone empty", C.dropsWhenCut(listOf("")), false)
    // the real templates
    val enRing = f7Str("values", "strings_02a.xml", "x02a_skips_ring"); val zhRing = f7Str("values-zh-rTW", "strings_02a.xml", "x02a_skips_ring")
    val enHour = f7Str("values", "strings_02f7.xml", "x02f7_hour_c"); val zhHour = f7Str("values-zh-rTW", "strings_02f7.xml", "x02f7_hour_c")
    check("templates", listOf(enRing, zhRing, enHour, zhHour), listOf("Skips %1\$s", "略過%1\$s", "%1\$d %2\$s", "%2\$s%1\$d點"))
    val bareEn = f7Str("values", "strings_widget.xml", "w_skipped"); val bareZh = f7Str("values-zh-rTW", "strings_widget.xml", "w_skipped")
    var bad = 0; var cases = 0
    for (zh in listOf(false, true)) for (h24 in listOf(false, true)) for (hour in 0..23) for (minute in listOf(0, 15, 30, 45)) {
        cases++
        val digits = if (h24) String.format("%02d:%02d", hour, minute) else String.format("%d:%02d", C.hour12(hour), minute)
        val marker = if (h24) null else if (zh) (if (hour < 12) "上午" else "下午") else (if (hour < 12) "AM" else "PM")
        val full = if (marker == null) digits else if (zh) "$marker $digits" else "$digits $marker"
        val objFull = X02Fmt.objText(full, zh)
        val ring = if (zh) zhRing!! else enRing!!
        val hourText = if (marker == null) "" else String.format(if (zh) zhHour!! else enHour!!, C.hour12(hour), marker)
        val c = C.compactClock(minute, digits, marker, zh, hourText)
        val forms = C.skipRingForms(String.format(ring, objFull), c?.let { String.format(ring, X02Fmt.objText(it, zh)) })
        for (f in forms) {
            if (f.isEmpty()) continue
            val num = if (h24) String.format("%02d", hour) else C.hour12(hour).toString()
            val keeps = f.contains(num) && (minute == 0 || f.contains(String.format(":%02d", minute))) &&
                (marker == null || f.contains(marker)) && f != bareEn && f != bareZh
            if (!keeps) { bad++; if (bad < 5) println("  f7 M1 form without its time: '$f' ($hour:$minute zh=$zh 24h=$h24)") }
        }
        if (forms.last() != "" || !C.dropsWhenCut(forms)) bad++
    }
    check("M1 sweep ($cases times x en/zh x 12/24 h): a form without the skipped time", bad, 0)
    // M2 / U2
    val now = at(2026, 11, 9, 21, 0)
    val ten = at(2026, 11, 9, 22, 0); val one = at(2026, 11, 10, 1, 0)
    val feed = v(1, 22, 0, next = one, kind = RingKind.SERIES).copy(skipRing = ten)
    val p1 = C.nextPlan(now, feed, feed, ten, emptyList())
    check("skipped feed: RING at the real 1:00 AM", listOf(p1.kind, p1.view?.alarm?.id, p1.at), listOf(WidgetCues.NextKind.RING, 1L, one))
    check("skipped feed: note = the 10:00 PM skip", listOf(p1.skip?.alarm?.id, p1.skipAt), listOf(1L, ten))
    val p2 = C.nextPlan(now, feed, feed, at(2026, 11, 10, 4, 0), emptyList())
    check("skip after the next ring: no note", listOf(p2.kind, p2.at, p2.skip, p2.skipAt), listOf(WidgetCues.NextKind.RING, one, null, null))
    val p3 = C.nextPlan(now, feed, feed, now - MIN, emptyList())
    check("skip already past: no note", p3.skipAt, null)
    val p4 = C.nextPlan(now, null, feed, ten, emptyList())
    check("skip, nothing after: SKIP_ONLY, no big time", listOf(p4.kind, p4.view, p4.skipAt), listOf(WidgetCues.NextKind.SKIP_ONLY, null, ten))
    check("nothing: NONE", C.nextPlan(now, null, null, null, emptyList()).kind, WidgetCues.NextKind.NONE)
    val held = v(2, 23, 0, enabled = false)
    val p5 = C.nextPlan(now, feed, feed, ten, listOf(held to at(2026, 11, 9, 23, 0)))
    check("held ring before the real one (past the skip): HELD", listOf(p5.kind, p5.view?.alarm?.id, p5.skipAt),
        listOf(WidgetCues.NextKind.HELD, 2L, null))
    check("held ring after the real one: RING", C.nextPlan(now, feed, null, null, listOf(held to at(2026, 11, 10, 2, 0))).kind, WidgetCues.NextKind.RING)
    check("held ring at the real one: RING", C.nextPlan(now, feed, null, null, listOf(held to one)).kind, WidgetCues.NextKind.RING)
    check("held ring already past: RING", C.nextPlan(now, feed, null, null, listOf(held to now - MIN)).kind, WidgetCues.NextKind.RING)
    val rnd = Random(7)
    var sweepBad = 0
    repeat(4000) {
        val nAt = if (rnd.nextInt(6) == 0) null else now + rnd.nextLong(1, 48 * H)
        val nv = nAt?.let { v(10, 6, 0, next = it) }
        val sAt = if (rnd.nextBoolean()) now + rnd.nextLong(-2 * H, 48 * H) else null
        val hl = if (rnd.nextInt(4) == 0) listOf(v(11, 7, 0, enabled = false) to now + rnd.nextLong(-2 * H, 48 * H)) else emptyList()
        val p = C.nextPlan(now, nv, sAt?.let { v(12, 5, 0) }, sAt, hl)
        val ok = when (p.kind) {
            WidgetCues.NextKind.RING -> p.at == nAt && p.at != sAt && (p.skipAt == null || (p.skipAt!! > now && p.skipAt!! < p.at))
            WidgetCues.NextKind.HELD -> p.at > now && (nAt == null || p.at < nAt) && p.skipAt == null
            WidgetCues.NextKind.SKIP_ONLY -> nAt == null && p.view == null && sAt != null && sAt > now
            WidgetCues.NextKind.NONE -> nAt == null && p.view == null
        }
        if (!ok) sweepBad++
    }
    check("M2 sweep (4000 random next / skip / held): big time not the real ring", sweepBad, 0)
    check("note by day: same clock time", C.noteByDay(6, 45, 6, 45), true)
    check("note by time: a skipped feed", C.noteByDay(22, 0, 1, 0), false)
    // S1 / U1: the days-off pill's day word (WidgetText.offDayOf on the card and the widget's full state)
    val t0 = LocalDate.of(2026, 11, 9)   // a Monday
    check("S1 day words: today / tomorrow / weekday to +6 / date from +7", (0..8).map { C.dayWord(t0.plusDays(it.toLong()), t0).name },
        listOf("TODAY", "TOMORROW") + List(5) { "WEEKDAY" } + listOf("DATE", "DATE"))
    check("S1 day word: Nov 26 (17 days) = the date", C.dayWord(LocalDate.of(2026, 11, 26), t0), WidgetCues.DayWord.DATE)
    check("S1 day word: a past day = the date", C.dayWord(t0.minusDays(1), t0), WidgetCues.DayWord.DATE)
    check("S1 day word: across the year", C.dayWord(LocalDate.of(2027, 1, 2), LocalDate.of(2026, 12, 30)), WidgetCues.DayWord.WEEKDAY)
    val enT = f7Str("values", "strings_02f7.xml", "x02f7_skipped_t"); val zhT = f7Str("values-zh-rTW", "strings_02f7.xml", "x02f7_skipped_t")
    check("note text en / zh 12 h / zh 24 h", listOf(String.format(enT!!, "10:00 PM"), String.format(zhT!!, X02Fmt.objText("下午 10:00", true)),
        String.format(zhT, X02Fmt.objText("22:00", true))), listOf("Skipped 10:00 PM", "已略過下午 10:00", "已略過 22:00"))
}

fun f7ZhSpaceTests() {
    group = "f7-zh-space"
    val o = X02Fmt
    check("generic alarm: no space", o.objText("一個鬧鐘", true), "一個鬧鐘")
    check("zh 12 h time + Chinese label: no space", o.objText("上午 6:45 · 健身", true), "上午 6:45 · 健身")
    check("24 h time: one space", o.objText("07:00", true), " 07:00")
    check("Latin label first: one space", o.objText("Gym", true), " Gym")
    check("space not doubled", o.objText(" Gym", true), " Gym")
    check("empty", o.objText("", true), "")
    check("en unchanged", listOf("07:00", "an alarm", "6:45 AM · Gym").map { o.objText(it, false) }, listOf("07:00", "an alarm", "6:45 AM · Gym"))
    val zhOff = f7Str("values-zh-rTW", "strings_02.xml", "x02_req_disable")!!
    check("關閉 + generic", String.format(zhOff, o.objText("一個鬧鐘", true)), "關閉一個鬧鐘")
    check("關閉 + Chinese label row", String.format(zhOff, o.objText("上午 6:45 · 健身", true)), "關閉上午 6:45 · 健身")
    check("關閉 + 24 h", String.format(zhOff, o.objText("07:00", true)), "關閉 07:00")
    check("關閉 + Latin label", String.format(zhOff, o.objText("Gym", true)), "關閉 Gym")
    check("log: 關閉了 + generic", String.format(f7Str("values-zh-rTW", "strings_02.xml", "x02_log_disable")!!, o.objText("一個鬧鐘", true)), "關閉了一個鬧鐘")
    check("log edit time", String.format(f7Str("values-zh-rTW", "strings_02.xml", "x02_log_edit_time")!!, o.objText("上午 6:45", true), "上午 7:00"),
        "將上午 6:45 改為 上午 7:00")
    check("link title + request", String.format(f7Str("values-zh-rTW", "strings_02.xml", "x02_dl_title")!!, LinkFeedback.titleWho("連結", true),
        String.format(zhOff, o.objText("一個鬧鐘", true))), "連結想要關閉一個鬧鐘")
    // every zh request / log template: no word space between a Chinese verb and %1$s
    val zx = f7Res("values-zh-rTW", "strings_02.xml") + f7Res("values-zh-rTW", "strings_02a.xml")
    val tpls = Regex("<string name=\"(x02_req_[a-z_]+|x02_log_[a-z_]+|x02f_log_do_(?:add|remove))\">([^<]*)</string>").findAll(zx).toList()
    val spaced = tpls.filter { Regex("[\\u4e00-\\u9fff] %1\\\$s").containsMatchIn(it.groupValues[2]) }.map { it.groupValues[1] }
    check("zh templates checked", tpls.size >= 30, true)
    check("zh verb-space templates (only the days-off date ones keep it)", spaced, listOf("x02_req_days_off_add", "x02_req_days_off_remove"))
    check("en keeps its word space", f7Str("values", "strings_02.xml", "x02_req_disable"), "turn off %1\$s")
}

fun f7StringsTests() {
    group = "f7-strings"
    val en = "values"; val zh = "values-zh-rTW"
    check("S1 zh day-off pill template", f7Str(zh, "strings_02a.xml", "x02a_skips_day_off"), "略過%1\$s · 休假日")
    check("S1 zh tomorrow / Mon", listOf("明天", "週一").map { String.format(f7Str(zh, "strings_02a.xml", "x02a_skips_day_off")!!, it) },
        listOf("略過明天 · 休假日", "略過週一 · 休假日"))
    check("S1 en tomorrow", String.format(f7Str(en, "strings_02a.xml", "x02a_skips_day_off")!!, "tomorrow"), "Skips tomorrow · day off")
    check("S1 en / zh date (U1 table)", listOf(String.format(f7Str(en, "strings_02a.xml", "x02a_skips_day_off")!!, "Nov 26"),
        String.format(f7Str(zh, "strings_02a.xml", "x02a_skips_day_off")!!, "11月26日")), listOf("Skips Nov 26 · day off", "略過11月26日 · 休假日"))
    check("S3 en neutral", f7Str(en, "strings_02.xml", "x02_qa_fail_bad_repeat"), "Can't repeat like that. Pick a repeat in the editor.")
    check("S3 zh neutral", f7Str(zh, "strings_02.xml", "x02_qa_fail_bad_repeat"), "無法這樣重複，請在編輯器裡選擇重複方式。")
    check("N3", f7Str(zh, "strings_02.xml", "x02_rp_note"), "讓同一個鬧鐘響好幾次。")
    check("N4", f7Str(zh, "strings_02.xml", "x02_bk_save_failed"), "無法儲存檔案，沒有任何變更。")
    check("N7", f7Str(zh, "strings_02a.xml", "x02a_ring_wake_title"), "醒了嗎？· %1\$s")
    check("N8 zh / en", listOf(f7Str(zh, "strings_02.xml", "x02_close"), f7Str(en, "strings_02.xml", "x02_close")), listOf("完成", "Close"))
    check("N5", listOf(f7Str(en, "strings_02f7.xml", "x02f7_do_next_day"), f7Str(zh, "strings_02f7.xml", "x02f7_do_next_day")),
        listOf("Next day off: %1\$s", "下個休假日：%1\$s"))
    // strings_02f7: same names, same placeholders, zh has no simplified forms from this lane's words
    fun pairs(dir: String) = Regex("<string name=\"([^\"]+)\">([^<]*)</string>").findAll(f7Res(dir, "strings_02f7.xml"))
        .associate { it.groupValues[1] to Regex("%\\d\\$[sd]").findAll(it.groupValues[2]).map { m -> m.value }.sorted().toList() }
    val pe = pairs(en); val pz = pairs(zh)
    check("02f7 names", pe.keys.sorted(), pz.keys.sorted())
    check("02f7 placeholders", pe.keys.filter { pe[it] != pz[it] }, emptyList<String>())
    check("02f7 count", pe.size, 5)
    // M3: the destructive button colour follows the dialog's theme
    val Dg = com.lulabs.wakelu.ui.kit.Dialogs
    val dC = 0xFFC62828.toInt(); val nC = 0xFFFF8A80.toInt()
    val lightBgA = 0xFFF1F0F7.toInt(); val darkBgA = 0xFF1A1B21.toInt()
    check("dangerNight: dark dialog in light app (Sunrise)", Dg.dangerNight(false, null, dC, nC, false), true)
    check("dangerNight: light dialog in light app", Dg.dangerNight(true, null, dC, nC, false), false)
    check("dangerNight: dark dialog in dark app", Dg.dangerNight(false, null, dC, nC, true), true)
    check("dangerNight: light dialog in dark app", Dg.dangerNight(true, null, dC, nC, true), false)
    check("dangerNight: theme says light, bg ignored", Dg.dangerNight(true, darkBgA, dC, nC, true), false)
    check("dangerNight: theme unknown -> by bg contrast", listOf(Dg.dangerNight(null, darkBgA, dC, nC, false),
        Dg.dangerNight(null, lightBgA, dC, nC, true)), listOf(true, false))
    check("dangerNight: theme + bg unknown -> app config", listOf(Dg.dangerNight(null, null, dC, nC, false),
        Dg.dangerNight(null, null, dC, nC, true)), listOf(false, true))
    check("dangerNight: translucent bg ignored -> app config", Dg.dangerNight(null, 0x801A1B21.toInt(), dC, nC, false), false)
    check("Dialogs.contrast (measured pairs x100)", listOf(Dg.contrast(dC, lightBgA), Dg.contrast(nC, darkBgA), Dg.contrast(dC, darkBgA),
        Dg.contrast(nC, lightBgA)).map { Math.round(it * 100) }, listOf(497L, 752L, 306L, 202L))
    check("Dialogs.contrast black/white", Math.round(Dg.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()) * 10), 210L)
    // the bg-contrast pick over a grey ramp: always the colour with the higher ratio
    var rampBad = 0
    for (g in 0..255) {
        val bg = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        val pickN = Dg.dangerNight(null, bg, dC, nC, false)
        val best = Math.max(Dg.contrast(dC, bg), Dg.contrast(nC, bg))
        if (Dg.contrast(if (pickN) nC else dC, bg) != best) rampBad++
    }
    check("dangerNight bg ramp (256 greys): picked = higher contrast", rampBad, 0)
    fun col(dir: String): Int? = Regex("<color name=\"db_danger\">#([0-9A-Fa-f]{8})</color>").find(f7Res(dir, "colors.xml"))
        ?.groupValues?.get(1)?.substring(2)?.toInt(16)
    fun lum(c: Int): Double {
        fun ch(x: Int): Double { val s = x / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 255) + 0.7152 * ch((c shr 8) and 255) + 0.0722 * ch(c and 255)
    }
    fun ratio(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05) }
    val day = col("values"); val night = col("values-night")
    val lightBg = 0xF1F0F7; val darkBg = 0x1A1B21   // measured on the vc12 shots (a7 restore confirm / 99-s2 Sunrise skip)
    check("db_danger colours", listOf(day, night), listOf(0xC62828, 0xFF8A80))
    check("light dialog: day db_danger >= 4.5 (4.97)", day != null && ratio(day, lightBg) >= 4.5, true)
    check("dark dialog: night db_danger >= 4.5 (7.52)", night != null && ratio(night, darkBg) >= 4.5, true)
    check("the 0.2.0 pairing it replaces fails (3.06)", day != null && ratio(day, darkBg) < 4.5, true)
}

// ---------------------------------------------------------------- 0.2.0 fix lane F8
// f8-merge (F6's open issue): a second confirm request while the confirm screen is open reaches its onNewIntent
// (singleTop + FLAG_ACTIVITY_NEW_TASK) and joins the card instead of waiting unseen — ConfirmMerge.tokensOf / added /
// mergeTokens / plan / merged: old first, new appended, no duplicates, an expired card makes way, a screen that already
// answered hands the new ones to a fresh screen (once, never in a loop); Allow re-armed after the swap
// (ConfirmMerge.rearm + ConfirmGate) so a tap aimed at the old card can't approve the new list; a random sweep (never
// lost, never twice, old order kept, aligned lists); F6's answer / re-check rules on a merged card; the strings_02f8 pair
// and every values / values-zh-rTW strings file in step; source witnesses of the wiring in DeepLinkConfirmActivity.
fun f8MergeTests() {
    group = "f8-merge"
    val M = com.lulabs.wakelu.ui.x02.ConfirmMerge
    // (an enum has no companion, so no `val A = ConfirmMerge.Act`; a local object names the three entries)
    val A = object {
        val KEEP = com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.KEEP
        val MERGE = com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.MERGE
        val RELAUNCH = com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.RELAUNCH
    }
    // tokensOf: the intent rule (onCreate and onNewIntent)
    check("tokensOf: the list wins over the single token", M.tokensOf(listOf("a", "b"), "z"), listOf("a", "b"))
    check("tokensOf: the single token when no list", M.tokensOf(null, "z"), listOf("z"))
    check("tokensOf: nothing", M.tokensOf(null, null), emptyList<String>())
    check("tokensOf: empty + null dropped", M.tokensOf(listOf("", null, "a"), null), listOf("a"))
    check("tokensOf: a repeat kept once, first place", M.tokensOf(listOf("b", "a", "b"), null), listOf("b", "a"))
    check("tokensOf: an empty single token", M.tokensOf(null, ""), emptyList<String>())
    // merge order
    check("merge: old first, new appended", M.mergeTokens(listOf("a", "b"), listOf("c")), listOf("a", "b", "c"))
    check("merge: the new ones in their own order", M.mergeTokens(listOf("a"), listOf("d", "c")), listOf("a", "d", "c"))
    check("merge: repeats of old dropped, old order kept", M.mergeTokens(listOf("a", "b"), listOf("b", "c", "a", "d")), listOf("a", "b", "c", "d"))
    check("merge: a repeated new token once", M.mergeTokens(listOf("a"), listOf("c", "c")), listOf("a", "c"))
    check("merge: nothing new", M.mergeTokens(listOf("a", "b"), emptyList()), listOf("a", "b"))
    check("merge: empty old", M.mergeTokens(emptyList(), listOf("c", "")), listOf("c"))
    check("added", M.added(listOf("a", "b"), listOf("b", "c", "c", "", "d")), listOf("c", "d"))
    // plan
    val ab = listOf("a", "b")
    fun pl(decided: Boolean, expired: Boolean, old: List<String>, inc: List<String>) =
        M.plan(decided, expired, old, inc).let { listOf(it.act, it.added, it.keepOld) }
    check("plan: open card + a new request -> MERGE, old kept", pl(false, false, ab, listOf("c")), listOf(A.MERGE, listOf("c"), true))
    check("plan: the same request again -> KEEP", pl(false, false, ab, listOf("b")), listOf(A.KEEP, emptyList<String>(), true))
    check("plan: an empty intent -> KEEP", pl(false, false, ab, emptyList()), listOf(A.KEEP, emptyList<String>(), true))
    check("plan: a repeat + a new one -> only the new", pl(false, false, ab, listOf("a", "c")), listOf(A.MERGE, listOf("c"), true))
    check("plan: expired card + new -> MERGE without the old", pl(false, true, ab, listOf("c")), listOf(A.MERGE, listOf("c"), false))
    check("plan: answered + new -> RELAUNCH the new only", pl(true, false, ab, listOf("a", "c")), listOf(A.RELAUNCH, listOf("c"), true))
    check("plan: answered expired card + new -> RELAUNCH", pl(true, true, ab, listOf("c")), listOf(A.RELAUNCH, listOf("c"), true))
    check("plan: answered + only repeats -> KEEP", pl(true, false, ab, ab), listOf(A.KEEP, emptyList<String>(), true))
    // decided-then-new, then the same intent once more (old = the card + what it already handed on): no second screen
    val p1 = M.plan(true, false, ab, listOf("c", "d"))
    check("decided-then-new: handed on = the new ones", p1.added, listOf("c", "d"))
    check("decided-then-new: the answer given never covers them", p1.added.filter { it in ab }, emptyList<String>())
    check("decided-then-new: delivered again -> KEEP (no loop)", M.plan(true, false, ab + p1.added, listOf("c", "d")).act, A.KEEP)
    check("decided-then-new: a third one later -> RELAUNCH it alone", M.plan(true, false, ab + p1.added, listOf("e")).added, listOf("e"))
    // merged: the card's aligned token / request lists
    fun mg(plan: com.lulabs.wakelu.ui.x02.ConfirmMerge.Plan, ot: List<String>, oi: List<String>, fr: List<Pair<String, String?>>) =
        M.merged(plan, ot, oi, fr).let { listOf(it.tokens, it.items, it.changed, it.earlierExpired) }
    val pc = M.plan(false, false, ab, listOf("c"))
    check("merged: old + new", mg(pc, ab, listOf("A", "B"), listOf("c" to "C")),
        listOf(listOf("a", "b", "c"), listOf("A", "B", "C"), true, false))
    check("merged: the new one isn't waiting -> card unchanged", mg(pc, ab, listOf("A", "B"), listOf("c" to null)),
        listOf(ab, listOf("A", "B"), false, false))
    val pce = M.plan(false, false, ab, listOf("c", "d", "e"))
    check("merged: only the waiting new ones, in order", mg(pce, ab, listOf("A", "B"), listOf("c" to "C", "d" to null, "e" to "E")),
        listOf(listOf("a", "b", "c", "e"), listOf("A", "B", "C", "E"), true, false))
    val px = M.plan(false, true, ab, listOf("c"))
    check("merge after an expired card: the new replaces the dead", mg(px, ab, listOf("A", "B"), listOf("c" to "C")),
        listOf(listOf("c"), listOf("C"), true, true))
    check("merge after an expired card (onCreate path: tokens, no requests)", mg(px, ab, emptyList(), listOf("c" to "C")),
        listOf(listOf("c"), listOf("C"), true, true))
    check("merge after an expired card, the new one dead too -> stays expired", mg(px, ab, emptyList(), listOf("c" to null)),
        listOf(ab, emptyList<String>(), false, false))
    check("merged: a KEEP plan changes nothing", mg(M.plan(false, false, ab, ab), ab, listOf("A", "B"), listOf("a" to "A")),
        listOf(ab, listOf("A", "B"), false, false))
    check("merged: a RELAUNCH plan changes nothing here", mg(M.plan(true, false, ab, listOf("c")), ab, listOf("A", "B"), listOf("c" to "C")),
        listOf(ab, listOf("A", "B"), false, false))
    // gate re-armed: Allow's arming delay starts again at the swap — F9 NIT-4 (review R5-delta3): 1000 ms after a merge
    // (ConfirmMerge.MERGE_DELAY_MS, the screen's armDelay), a first show keeps ConfirmGate.DELAY_MS = 500 ms
    val G = ConfirmGate
    check("F9: the merge delay is 1000 ms", M.MERGE_DELAY_MS, 1000L)
    check("F9: the first-show delay is still 500 ms", G.DELAY_MS, 500L)
    val md = M.MERGE_DELAY_MS
    val oldFocus = 1_000L; val swap = 20_000L
    check("before the swap the old card was armed", G.armed(oldFocus, swap - 1), true)
    val f = M.rearm(true, swap)
    check("rearm with focus = the swap instant", f, swap)
    var early = 0
    for (k in 0L until md) if (G.armed(f, swap + k, md)) early++
    check("a tap 0..999 ms after the swap (aimed at the old card) is never armed", early, 0)
    var mid = 0
    for (k in G.DELAY_MS until md) if (G.armed(f, swap + k, md)) mid++
    check("F9: taps 500..999 ms after the swap: not armed (witness: armed with the 500 ms first-show delay)",
        listOf(mid, G.armed(f, swap + G.DELAY_MS)), listOf(0, true))
    check("1000 ms after the swap: armed", G.armed(f, swap + md, md), true)
    check("an old-card click queued before the swap, run 3 ms after it: not armed", G.armed(f, swap + 3, md), false)
    check("rearm without focus = 0", M.rearm(false, swap), 0L)
    check("without focus: never armed until the next focus gain", G.armed(M.rearm(false, swap), swap + 60_000L, md), false)
    check("then the focus gain arms it 1000 ms later (the merged screen keeps its delay)",
        listOf(G.armed(swap + 5_000L, swap + 5_999L, md), G.armed(swap + 5_000L, swap + 6_000L, md)), listOf(false, true))
    check("rearm with a 0 clock = 0", M.rearm(true, 0L), 0L)
    var blocked = false
    for ((act, t) in listOf("down" to swap + 200L, "up" to swap + 900L)) if (act == "down") blocked = !G.armed(f, t, md)
    check("a press that began 200 ms after the swap stays blocked to its end", blocked, true)
    for ((act, t) in listOf("down" to swap + 650L, "up" to swap + 1_100L)) if (act == "down") blocked = !G.armed(f, t, md)
    check("F9: a press that began 650 ms after the swap stays blocked to its end", blocked, true)
    for ((act, t) in listOf("down" to swap + 1_050L, "up" to swap + 1_100L)) if (act == "down") blocked = !G.armed(f, t, md)
    check("a press that began after re-arming goes through", blocked, false)
    // random sweep: never lost, never listed twice, old order kept, an answered screen hands on only new ones, aligned
    val rnd = Random(8)
    val pool = listOf("a", "b", "c", "d", "e", "f", "g")
    var lost = 0; var dup = 0; var order = 0; var cover = 0; var align = 0; var n = 0
    repeat(3000) {
        n++
        val old = pool.shuffled(rnd).take(rnd.nextInt(0, 4))
        val inc = List(rnd.nextInt(0, 5)) { pool[rnd.nextInt(pool.size)] }
        val decided = rnd.nextInt(4) == 0
        val exp = rnd.nextInt(4) == 0
        val alive = pool.filter { rnd.nextInt(5) != 0 }.toSet()
        val p = M.plan(decided, exp, old, inc)
        val m = M.merged(p, old, old.map { it.uppercase() }, p.added.map { it to (if (it in alive) it.uppercase() else null) })
        for (t in inc.filter { it !in old && it in alive }) if (!(t in m.tokens || (p.act == A.RELAUNCH && t in p.added))) lost++
        if (m.tokens.toSet().size != m.tokens.size) dup++
        if (p.act == A.MERGE && p.keepOld && m.tokens.take(old.size) != old) order++
        if (p.act == A.RELAUNCH && (p.added.any { it in old } || !decided)) cover++
        if (m.tokens.size != m.items.size || m.tokens.zip(m.items).any { (t, i) -> i != t.uppercase() }) align++
    }
    check("sweep ($n): a new waiting request lost / listed twice / old order / handed-on old / misaligned",
        listOf(lost, dup, order, cover, align), listOf(0, 0, 0, 0, 0))
    // F6's answer + re-check rules on a merged card (one slot per listed request, screen order)
    val L = LinkFeedback
    val ok = ApplyResult(ApplyStatus.APPLIED, "")
    check("merged card, both applied -> quiet close", L.afterAnswer(true, listOf(ok, ok)).told, LinkFeedback.Told.QUIET)
    val mix = L.afterAnswer(true, listOf(null, ok))
    check("merged card, the old one ran out meanwhile -> Done 1 of 2", listOf(mix.told, mix.done, mix.asked),
        listOf(LinkFeedback.Told.MIXED, 1, 2))
    check("merged card, Don't allow -> no toast", L.afterAnswer(false, listOf(ok, null)).told, LinkFeedback.Told.QUIET)
    check("merged card, the new one still waiting -> no expired card", L.allExpired(2, 1), false)
    check("merged card: the re-check lands after the NEW request runs out", L.recheckIn(listOf(0L, 5 * MIN), 6 * MIN, 10 * MIN), 9 * MIN + 500L)
    // strings_02f8 (real resource files)
    fun f8strings(dir: String): Map<String, String> {
        val x = java.io.File("app/src/main/res/$dir/strings_02f8.xml").readText()
        return Regex("<string name=\"(x02f8_[a-z_]+)\">([^<]*)</string>").findAll(x)
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    }
    val en = f8strings("values"); val zh = f8strings("values-zh-rTW")
    check("2 new strings in EN", en.size, 2)
    check("the same names in zh", zh.keys.sorted(), en.keys.sorted())
    fun ph(s: String) = Regex("%[0-9]\\\$[sd]").findAll(s).map { it.value }.sorted().toList()
    check("no placeholders, both languages", (en.values + zh.values).filter { ph(it).isNotEmpty() || it.contains('%') }, emptyList<String>())
    val cjk = "[\\u4e00-\\u9fff\\u3000-\\u303f\\uff00-\\uffef]"
    check("zh: no space between Chinese words", zh.filterValues { Regex("$cjk $cjk").containsMatchIn(it) }.keys.toList(), emptyList<String>())
    check("zh: no space at all", zh.values.filter { it.contains(' ') }, emptyList<String>())
    check("no email address", (en.values + zh.values).filter { it.contains("@") }, emptyList<String>())
    check("EN texts", listOf(en["x02f8_added"], en["x02f8_earlier_expired"]),
        listOf("A new request was added — check them all before you allow.", "An earlier request expired — nothing changed."))
    check("zh texts", listOf(zh["x02f8_added"], zh["x02f8_earlier_expired"]),
        listOf("有新的要求加入，允許前請先確認所有要求。", "先前的要求已過期，沒有任何變更。"))
    check("zh: the same 'nothing changed' wording as F6", zh["x02f8_earlier_expired"]?.endsWith("已過期，沒有任何變更。"), true)
    // every values / values-zh-rTW strings file in step (names incl. arrays / plurals)
    // 0.3.0 Phase B test expectations (FX1, at the Phase B coordinator's ask): a name whose opening tag carries
    // translatable="false" is the same in every language by design (Link's brand name "Wakelu Link") and is skipped;
    // EN vs zh-TW is compared on the translatable names only.
    fun stringTags(dir: String): List<Pair<String, Boolean>> = (java.io.File("app/src/main/res/$dir").listFiles() ?: emptyArray())
        .filter { it.name.startsWith("strings") && it.name.endsWith(".xml") }.sortedBy { it.name }.flatMap { fl ->
            Regex("<(?:string|string-array|plurals) name=\"([^\"]+)\"([^>]*)>").findAll(fl.readText())
                .map { it.groupValues[1] to it.groupValues[2].contains("translatable=\"false\"") }.toList()
        }
    fun allNames(dir: String): Set<String> = stringTags(dir).filter { !it.second }.map { it.first }.toSet()
    val enAll = allNames("values"); val zhAll = allNames("values-zh-rTW")
    check("all strings files: EN = zh names (translatable names)", (enAll - zhAll) + (zhAll - enAll), emptySet<String>())
    // F11: + 4 (strings_02f11.xml, the Next widget's one TalkBack rule). F13: + 4 (strings_02f13.xml, the Clock widget lines')
    // 788 at 0.2.0 + Link's 211 + FX2's 5 (link_more_title, link_more_text, link_undo_confirm, link_why_busy,
    // link_status_access_off); plus your own changes if you add strings (FX1 adds none)
    // 0.4 c1: clocks strings counted apart. The 0.4 "Clocks" files (strings_clocks_*.xml, every name clocks_*) are
    // excluded from the 0.2 witness below so it stays exact; the next two checks cover them (prefix, EN = zh).
    fun clocks04Names(dir: String): Set<String> = (java.io.File("app/src/main/res/$dir").listFiles() ?: emptyArray())
        // 1.0 lane FXA: its strings_10fxa.xml (names clocks_10fxa_*, RULES_10) is counted with the clocks files
        .filter { (it.name.startsWith("strings_clocks_") && it.name.endsWith(".xml")) || it.name == "strings_10fxa.xml" }.flatMap { fl ->
            Regex("<(?:string|string-array|plurals) name=\"([^\"]+)\"").findAll(fl.readText()).map { it.groupValues[1] }.toList()
        }.toSet()
    val enC04 = clocks04Names("values"); val zhC04 = clocks04Names("values-zh-rTW")
    check("0.4 clocks strings: all clocks_*, none outside strings_clocks_*",
        (enC04 + zhC04).filterNot { it.startsWith("clocks_") } + (enAll - enC04).filter { it.startsWith("clocks_") }, emptyList<String>())
    check("0.4 clocks strings: EN = zh, non-empty", listOf(enC04 == zhC04, enC04.isNotEmpty()), listOf(true, true))
    // 1.0 FXC: + 18 (strings_10fxc.xml: push line x2, rename, labelled alarm, 6 no-range days off, 5 Undo reasons, 3 level
    // lines; every name fxc_*, LinkCopy.fxcKeys, checked EN = zh by linkjvm FxcCases).
    // 1.0 FXB: + 5 (strings_10fxb.xml: x10b_do_delete_off_a11y, x10b_do_delete_work_a11y, x10b_missed_zone, x10b_missed_clock,
    // x10b_task_waiting). Merged in int by the coordinator; other 1.0 lanes add theirs on merge.
    // 1.0 FXW: + 3 (strings_10fxw.xml: w10_resumes, plurals w10_more_desc, w10_gallery_add_xiaomi).
    // 1.0 int (coordinator): + 1 (strings_10int.xml: int10_link_row_attention, U1-18).
    // 1.0 FXU: + 1 (strings_10fxu.xml: fxu_test_announce_start, S1) - 1 (N4 removes the dead w_paused_x) + 1 (S2: link_title_sub
    // is translatable now, zh 「晨曦 Link」): 1032.
    // 1.1 lane M: + 1 (strings_11mode.xml: m11_color_wakelu_desc, the gallery Wakelu chip's TalkBack text, spec §c.5;
    // w_cfg_auto / gallery_color_auto / zh w_cfg_wall edited in place): 1033. Other 1.1 lanes add theirs on merge.
    // 1.1 lane P: + 7 (strings_11pill.xml: p11_widget_name, p11_widget_desc, p11_chip, p11_tap_add, p11_tap_open, p11_empty_desc,
    // p11_pv_digits). 1.1 lane WA: + 10 (strings_11wa.xml: w11a_none, the Next 1x1's empty word, + 9 picker-preview samples
    // w11a_pv_*). 1.1 lane WC: + 16 (strings_11wc.xml: the clocks widgets' 1.1 picker-preview samples wc11_pv_*, §g; the 0.4
    // clocks_wg_pv_* strings stay, pinned by fix1 m5). Merged at v11-int (R2): 1033 + 7 + 10 + 16 = 1066 (recounted with
    // this test's own rule: en 1066 / zh 1066).
    check("all strings files: 1066 translatable names (788 at 0.2.0 + Link's 211 + FX2's 5 + 1.0 FXC's 18 + 1.0 FXB's 5 + 1.0 FXW's 3 + int's 1 + 1.0 FXU's 1 - FXU N4's dead w_paused_x + FXU S2's link_title_sub + 1.1 M's 1 + 1.1 lane P's 7 + 1.1 WA's 10 + 1.1 WC's 16; 0.4 clocks files excluded)", listOf((enAll - enC04).size, (zhAll - zhC04).size), listOf(1066, 1066))
    // 1.0 FXU S2: link_title_sub (the Link screen's subtitle) was the one EN-only name; zh-TW now says 「晨曦 Link」 there.
    check("all strings files: no EN-only (translatable=\"false\") name left (FXU S2: link_title_sub translated)",
        stringTags("values").filter { it.second }.map { it.first }.toSet() - zhAll, emptySet<String>())
    check("all strings files: zh-TW has no translatable=\"false\" name", stringTags("values-zh-rTW").filter { it.second }.map { it.first }, emptyList<String>())
    // source witnesses: the wiring in DeepLinkConfirmActivity (a later merge must not drop it)
    val src = java.io.File("app/src/main/java/com/lulabs/wakelu/ui/x02/DeepLinkConfirmActivity.kt").readText()
    val ni = src.indexOf("override fun onNewIntent(")
    val body = if (ni < 0) "" else src.substring(ni, src.indexOf("override fun onDestroy", ni).let { if (it < 0) src.length else it })
    check("onNewIntent exists", ni >= 0, true)
    check("onNewIntent: plan -> merged -> rearm -> rebuild, in that order",
        listOf("ConfirmMerge.plan(", "ConfirmMerge.merged(", "ConfirmMerge.rearm(", "setContentView(build(").map { body.indexOf(it) }.let { ix ->
            ix.all { it >= 0 } && ix.zipWithNext().all { (x, y) -> x < y } }, true)
    check("onNewIntent: an answered screen hands on (confirmAll)", body.contains("X02Entry.confirmAll("), true)
    check("F9: onNewIntent sets the 1000 ms merge delay after the rearm, before the rebuild",
        listOf("ConfirmMerge.rearm(", "armDelay = ConfirmMerge.MERGE_DELAY_MS", "setContentView(build(").map { body.indexOf(it) }.let { ix ->
            ix.all { it >= 0 } && ix.zipWithNext().all { (x, y) -> x < y } }, true)
    val gateCalls = src.lines().filter { it.contains("ConfirmGate.armed(") }
    check("F9: both Allow gate calls (click + ACTION_DOWN) pass armDelay", listOf(gateCalls.size, gateCalls.count { it.contains(", armDelay)") }),
        listOf(2, 2))
    check("F9: a first show starts at ConfirmGate.DELAY_MS", src.contains("private var armDelay = ConfirmGate.DELAY_MS"), true)
    check("saved state keeps the card's requests", src.contains("outState.putStringArrayList(STATE_TOKENS"), true)
}

// 0.2.0 lane EZ: + ez-zone-hop (data/ZoneHop.kt: the store-level settle of a time-zone change, run before the due pass —
// QA-EMU E7/E8; StoreData.lastZone): unknown / invalid previous zone -> only recorded (today's path), same zone -> the
// same instance, a hop translates exactly once, a Test alarm stays absolute, an active ring keeps its instant handled.
fun ezZoneHopTests() {
    group = "ez-zone-hop"
    fun t(s: String) = Instant.parse(s).toEpochMilli()
    val den = ZoneId.of("America/Denver")
    val hop = t("2026-11-09T05:29:45Z") // 9:29:45 PM PST -> 10:29:45 PM MST
    val (a, s) = Engine.onCreated(Alarm(id = 22, hour = 21, minute = 31), t("2026-11-09T05:25:32Z")) // E8 one-off
    val hourly = Alarm(id = 13, hour = 22, minute = 0, date = d(11, 8), series = Series(180, 3, Series.HOURLY),
        armedAt = at(2026, 11, 8, 9, 0), skipRingAt = t("2026-11-09T06:00:00Z")) // E7: its 10 PM ring skipped
    val hs = AlarmState(13, watermark = t("2026-11-09T03:40:00Z"))
    val test = Alarm(id = 30, hour = 21, minute = 31, armedAt = t("2026-11-09T05:25:32Z"), isTest = true)
    val ts = AlarmState(30, watermark = t("2026-11-09T05:25:32Z"))
    val base = StoreData(alarms = listOf(a, hourly, test), states = mapOf(a.id to s, 13L to hs, 30L to ts))
    fun same(x: StoreData, y: StoreData) = x.alarms == y.alarms && x.states == y.states
    val r0 = ZoneHop.apply(base, den, hop)
    check("lastZone \"\" (0.1 store / after a restore) -> only the zone is recorded", r0.lastZone to same(r0, base), "America/Denver" to true)
    val bad = ZoneHop.apply(base.copy(lastZone = "Mars/Olympus"), den, hop)
    check("invalid lastZone -> only the zone is recorded", bad.lastZone to same(bad, base), "America/Denver" to true)
    val la = base.copy(lastZone = "America/Los_Angeles")
    check("same zone -> the same instance", ZoneHop.apply(la, Z, hop) === la, true)
    val alias = ZoneHop.apply(la, ZoneId.of("US/Pacific"), hop)
    check("another id with the same rules -> only the id", alias.lastZone to same(alias, la), "US/Pacific" to true)
    val r1 = ZoneHop.apply(la, den, hop)
    check("E8: armedAt -> the same wall clock in Denver", r1.alarm(22)?.armedAt, t("2026-11-09T04:25:32Z"))
    check("E8: watermark -> the same wall clock (only earlier)", r1.state(22).watermark, t("2026-11-09T04:25:32Z"))
    check("E8: the 9:31 PM MST occurrence is due now (Missed), not tomorrow",
        Engine.pendingRing(r1.alarm(22)!!, null, r1.state(22), den)?.at, t("2026-11-09T04:31:00Z"))
    check("E7: skipRingAt -> Denver's 10 PM ring", r1.alarm(13)?.skipRingAt, t("2026-11-09T05:00:00Z"))
    check("Test alarm + its state stay absolute", r1.alarm(30) == test && r1.state(30) == ts, true)
    check("lastZone = the new zone", r1.lastZone, "America/Denver")
    var logged = 0
    check("settle (the never-throwing wrapper) = apply, nothing logged", ZoneHop.settle(la, den, hop) { logged++ } to logged, r1 to 0)
    check("a second settle in that zone changes nothing (translated once)", ZoneHop.apply(r1, den, hop + 60_000) === r1, true)
    // an active ring: the hourly feed ringing at the hop keeps its instant handled (never rung again)
    val feed = Alarm(id = 8, hour = 22, minute = 0, days = Days.EVERY_DAY, series = Series(60, 5, Series.HOURLY), armedAt = t("2026-11-01T12:00:00Z"))
    val r = Ring(8, t("2026-11-09T07:00:00Z"), t("2026-11-09T06:00:00Z"), 1, RingKind.SERIES)
    val fs = Engine.onRingFired(feed, AlarmState(8, watermark = t("2026-11-09T06:00:30Z")), r)
    val ringing = StoreData(alarms = listOf(feed), states = mapOf(8L to fs), active = listOf(ActiveRing(r, false, r.at)),
        lastZone = "America/Los_Angeles")
    val r2 = ZoneHop.apply(ringing, den, t("2026-11-09T07:10:00Z"))
    check("active ring: watermark stays >= the ringing instant", r2.state(8).watermark >= r.at, true)
    check("active ring: the next ring is Denver's 1 AM feed", Engine.pendingRing(r2.alarm(8)!!, null, r2.state(8), den)?.at, t("2026-11-09T08:00:00Z"))
    check("active ring: the active list is untouched", r2.active, ringing.active)
}


// 0.2.0 fix lane F11 (QA HyperOS vc13 NIT-1 / NIT-2 / NIT-3): f11-present — the same three fixes checked through
// reflection + the resource files only, so this group also compiles against a tree WITHOUT them (the failing-first run).
// The char-advance table (em per char) of lane W2's fit model (budget.py: Noto, conservative vs
// the phone's Roboto; U+2060 = 0, U+00A0 = a space), from f11_fit.py --table:
// width(text, sp) = sum(em) * sp * font scale. Only the characters of the F11 cases are in it.
val F11_EM: Map<Char, Double> = mapOf(
    '\u0020' to 0.26000, '\u002c' to 0.26800, '\u002d' to 0.32200, '\u0030' to 0.57200, '\u0031' to 0.57200,
    '\u0032' to 0.57200, '\u0033' to 0.57200, '\u0035' to 0.57200, '\u0036' to 0.57200, '\u0037' to 0.57200,
    '\u0038' to 0.57200, '\u0039' to 0.57200, '\u003a' to 0.26800, '\u003f' to 0.43400, '\u0041' to 0.63900,
    '\u0044' to 0.73000, '\u0046' to 0.51900, '\u0047' to 0.72800, '\u0048' to 0.74100, '\u004d' to 0.90700,
    '\u004e' to 0.76000, '\u0050' to 0.60500, '\u0051' to 0.78100, '\u0053' to 0.54900, '\u0054' to 0.55600,
    '\u0057' to 0.93000, '\u0061' to 0.56100, '\u0063' to 0.48000, '\u0064' to 0.61500, '\u0065' to 0.56400,
    '\u0066' to 0.34400, '\u0067' to 0.61500, '\u0068' to 0.61800, '\u0069' to 0.25800, '\u006b' to 0.53400,
    '\u006c' to 0.25800, '\u006d' to 0.93500, '\u006e' to 0.61800, '\u006f' to 0.60500, '\u0070' to 0.61500,
    '\u0072' to 0.41300, '\u0073' to 0.47900, '\u0074' to 0.36100, '\u0075' to 0.61800, '\u0076' to 0.50800,
    '\u0077' to 0.78600, '\u0079' to 0.51000, '\u007a' to 0.47000, '\u00a0' to 0.26000, '\u00b7' to 0.26800,
    '\u2060' to 0.00000, '\u4e09' to 1.00000, '\u4e0b' to 1.00000, '\u4e2d' to 1.00000, '\u4e8c' to 1.00000,
    '\u4e94' to 1.00000, '\u4eca' to 1.00000, '\u4f11' to 1.00000, '\u5047' to 1.00000, '\u5065' to 1.00000,
    '\u5206' to 1.00000, '\u52d5' to 1.00000, '\u5348' to 1.00000, '\u56db' to 1.00000, '\u5929' to 1.00000,
    '\u5976' to 1.00000, '\u5c0f' to 1.00000, '\u5df2' to 1.00000, '\u5e8a' to 1.00000, '\u5f8c' to 1.00000,
    '\u65e5' to 1.00000, '\u660e' to 1.00000, '\u6642' to 1.00000, '\u6668' to 1.00000, '\u6708' to 1.00000,
    '\u7565' to 1.00000, '\u7761' to 1.00000, '\u78ba' to 1.00000, '\u8a8d' to 1.00000, '\u8caa' to 1.00000,
    '\u8d77' to 1.00000, '\u8eab' to 1.00000, '\u9031' to 1.00000, '\u904b' to 1.00000, '\u904e' to 1.00000,
    '\u9593' to 1.00000, '\u9935' to 1.00000
)
fun f11W(fs: Float): (String, Float) -> Float = { t, sp -> (t.sumOf { F11_EM[it] ?: 1.0 } * sp * fs).toFloat() }
const val F11_NB = "\u00a0"
const val F11_WJ = "\u2060"

fun f11Present() {
    group = "f11-present"
    fun str(dir: String, name: String): String? = runCatching { f7Str(dir, "strings_02f11.xml", name) }.getOrNull()
    check("NIT-2 en template: label + cue", str("values", "x02f11_next_desc_lc"), "Next alarm: %2\$s %1\$s, %3\$s. %4\$s. Edit")
    check("NIT-2 zh template: label + cue", str("values-zh-rTW", "x02f11_next_desc_lc"), "下一個鬧鐘：%2\$s%1\$s，%3\$s。%4\$s。編輯")
    val cues = Class.forName("com.lulabs.wakelu.widget.WidgetCues")
    val inst = cues.getField("INSTANCE").get(null)
    fun call(name: String, vararg args: Any?): Any? =
        runCatching { cues.methods.firstOrNull { it.name == name }?.invoke(inst, *args) }.getOrNull()
    fun prop(o: Any?, getter: String): Any? = o?.let { runCatching { it.javaClass.getMethod(getter).invoke(it) }.getOrNull() }
    // NIT-2: the vc13 day-off case (QA13-A 21:30 Mon–Fri, today a day off), zh — vc13 said 「21:30 鬧鐘，QA13-A。編輯」
    check("NIT-2 zh day-off desc names the day, time, label and the skip", call("nextDesc", "下一個鬧鐘：%2\$s%1\$s。編輯",
        "下一個鬧鐘：%2\$s%1\$s，%3\$s。編輯", "下一個鬧鐘：%2\$s%1\$s。%3\$s。編輯", "下一個鬧鐘：%2\$s%1\$s，%3\$s。%4\$s。編輯",
        " 21:30", "明天", "QA13-A", "略過今天 · 休假日"), "下一個鬧鐘：明天 21:30，QA13-A。略過今天 · 休假日。編輯")
    // NIT-1: the HyperOS phone gallery 2x2 (135 x 147 dp: text room 107 dp, a label line at 1.0x), zh, the same case — vc13
    // drew 「QA13-A·略過今天 …」 (label first, 休假日 cut). F15: kept at the explicit 107 dp room (the planner rule on
    // its own; built SLACK smaller the cell gives 105 — f11-next-fit covers that)
    val ft = call("fourText", listOf("略過今天 · 休假日", "略過今天", "休假日"), "QA13-A", true, "明天",
        "1${F11_NB}天${F11_NB}19${F11_NB}小${F11_WJ}時${F11_WJ}後", "1${F11_WJ}天${F11_WJ}19${F11_WJ}小${F11_WJ}時${F11_WJ}後",
        "·", 107f, true, 12f, 10f, f11W(1.0f))
    check("NIT-1 zh HyperOS 2x2 @1.0 day-off: label line = the whole cue first", prop(prop(ft, "getLabel"), "getText"), "略過今天 · 休假日")
    check("NIT-1 zh HyperOS 2x2 @1.0 day-off: when-line", prop(prop(ft, "getSub"), "getText"),
        "明天·1${F11_NB}天${F11_NB}19${F11_NB}小${F11_WJ}時${F11_WJ}後")
    // NIT-3: the editor header names an Every-N-hours alarm's skipped ring while it is ahead and the timing is kept
    val rules = Class.forName("com.lulabs.wakelu.ui.edit.X02EditRules")
    val hr = runCatching { rules.methods.firstOrNull { it.name == "headerSkipRing" }?.invoke(rules.getField("INSTANCE").get(null), true, 100L, 50L) }.getOrNull()
    check("NIT-3 header: the skipped ring ahead is named", hr, 100L)
}

// F11: the direct checks (this tree's WidgetCues / X02EditRules). The 2x2 cells are WidgetNext.four's budget: text room
// = w - 16 - 12; a label line iff h - 16 - 48 - line - 40 >= line + 2 (line = 12 sp x scale x 1.448, CJK). The 2x1 sub
// line room = w - 14 - 48 (with the switch: conservative — a 2x1 whose time drops below 16 sp drops the switch too).
class F11Case(val cues: List<String>, val label: String, val lwc: Boolean, val day: String?, val short: String, val xshort: String)

fun f11Cases(zh: Boolean): Map<String, F11Case> {
    val nb = F11_NB; val wj = F11_WJ
    return if (!zh) linkedMapOf(
        "dayoff-today" to F11Case(listOf("Skips today · day off", "Skips today", "Day off"), "QA13-A", true, "Tomorrow", "in 1${nb}d 19${nb}h", "in${nb}1d${nb}19h"),
        "dayoff-wed" to F11Case(listOf("Skips tomorrow · day off", "Skips Tue · day off", "Skips Tue", "Day off"), "Morning workout", true, "Wed", "in 2${nb}d 3${nb}h", "in${nb}2d${nb}3h"),
        "dayoff-date" to F11Case(listOf("Skips Nov 26 · day off", "Skips Nov 26", "Day off"), "QA13-A", true, "Fri, Nov 27", "in 18${nb}d", "in${nb}18d"),
        // F15 (N5): the note forms start at the list's words "Skips …" (no "Skipped 6:00 AM" form any more)
        "skip-6am" to F11Case(listOf("Skips 6:00 AM", "Skips 6 AM"), "QA13-H", true, "Thu", "in 3${nb}d 6${nb}h", "in${nb}3d${nb}6h"),
        "skip-1030pm" to F11Case(listOf("Skips 10:30 PM"), "Feed", true, "Tomorrow", "in 3${nb}h 12${nb}m", "in${nb}3h${nb}12m"),
        "skip-other" to F11Case(listOf("Skips 10:00 PM", "Skips 10 PM"), "Gym", false, "Tomorrow", "in 9${nb}h", "in${nb}9h"),
        "skipping-day" to F11Case(listOf("Skipping tomorrow", "Skipping Tue", "Skips Tue"), "QA13-A", true, "Wed", "in 2${nb}d", "in${nb}2d"),
        "snoozed" to F11Case(listOf("Snoozed"), "QA13-A", true, null, "in 8${nb}m", "in${nb}8m"),
        "wake-check" to F11Case(listOf("Wake-up check", "Still up?"), "QA13-A", true, null, "in 5${nb}m", "in${nb}5m"),
    ) else linkedMapOf(
        "dayoff-today" to F11Case(listOf("略過今天 · 休假日", "略過今天", "休假日"), "QA13-A", true, "明天", "1${nb}天${nb}19${nb}小${wj}時${wj}後", "1${wj}天${wj}19${wj}小${wj}時${wj}後"),
        "dayoff-wed" to F11Case(listOf("略過明天 · 休假日", "略過週二 · 休假日", "略過週二", "休假日"), "晨間運動", true, "週三", "2${nb}天${nb}3${nb}小${wj}時${wj}後", "2${wj}天${wj}3${wj}小${wj}時${wj}後"),
        "dayoff-date" to F11Case(listOf("略過11月26日 · 休假日", "略過11月26日", "休假日"), "QA13-A", true, "11月27日 週五", "18${nb}天${wj}後", "18${wj}天${wj}後"),
        // F15 (N5): 「略過 06:00」 first (no 「已略過 06:00」 form any more)
        "skip-6am" to F11Case(listOf("略過 06:00"), "QA13-H", true, "週四", "3${nb}天${nb}6${nb}小${wj}時${wj}後", "3${wj}天${wj}6${wj}小${wj}時${wj}後"),
        "skip-1030pm" to F11Case(listOf("略過下午 10:30", "略過下午10:30"), "餵奶", true, "明天", "3${nb}小${wj}時${nb}12${nb}分${wj}後", "3${wj}小${wj}時${wj}12${wj}分${wj}後"),
        "skip-other" to F11Case(listOf("略過 22:00"), "健身", false, "明天", "9${nb}小${wj}時${wj}後", "9${wj}小${wj}時${wj}後"),
        "skipping-day" to F11Case(listOf("略過明天", "略過週二"), "QA13-A", true, "週三", "2${nb}天${wj}後", "2${wj}天${wj}後"),
        "snoozed" to F11Case(listOf("貪睡中"), "QA13-A", true, null, "8${nb}分${wj}後", "8${wj}分${wj}後"),
        "wake-check" to F11Case(listOf("起床確認"), "QA13-A", true, null, "5${nb}分${wj}後", "5${wj}分${wj}後"),
    )
}

/** F15 (R6-delta N6): WidgetHost.SLACK — the app builds every reported widget size this many dp smaller (w and h). */
const val F15_SLACK = 2

/** WidgetNext.four's budget for a reported w x h 2x2 at font scale [fs]: (text room, label line), built SLACK smaller. */
fun f11Four(c: F11Case, zh: Boolean, w: Int, h: Int, fs: Float): WidgetCues.FourText? {
    val small = 12f * fs * 1.448f
    val left = (h - F15_SLACK) - 16 - 48 - small - 40
    return WidgetCues.fourText(c.cues, c.label, c.lwc, c.day, c.short, c.xshort, if (zh) "·" else " · ",
        (w - F15_SLACK - 28).toFloat(), left >= small + 2, 12f, 10f, f11W(fs))
}

/** F15 (M1): a cue form of [c] directly followed by the ring's day ([c.day] or [shortDay]) somewhere in [text]. */
fun f15CueThenDay(text: String, cues: List<String>, sep: String, vararg days: String?): Boolean =
    days.any { d -> !d.isNullOrEmpty() && cues.any { f -> f.isNotEmpty() && text.contains(f + sep + d) } }

fun f11NextFitTests() {
    group = "f11-next-fit"
    val C = WidgetCues
    val scales = listOf(1.0f, 1.15f, 1.3f)
    val cells = listOf(Triple("Pixel 2x2", 124, 135), Triple("HyperOS gallery 2x2", 135, 147), Triple("Samsung 2x2 est.", 180, 230))
    var notWhole = 0; var cut = 0; var labelFirst = 0; var bareSkip = 0; var combos = 0
    var narrowDrops = 0; var narrowCueCut = 0
    for (zh in listOf(false, true)) for ((name, c) in f11Cases(zh)) for (fs in scales) {
        for ((cell, w, h) in cells) {
            combos++
            val ft = f11Four(c, zh, w, h, fs)!!
            val lines = listOfNotNull(ft.label, ft.sub)
            val withCue = lines.filter { it.cue >= 0 }
            if (withCue.isEmpty()) { notWhole++; println("  f11 cue not shown: ${if (zh) "zh" else "en"} $name $cell $fs") }
            if (lines.any { !it.fits }) { cut++; println("  f11 cut: ${if (zh) "zh" else "en"} $name $cell $fs") }
            // the cue (F15 M1: after the ring's day when the line names it) comes before the label, in one of its own
            // forms, and drawn whole
            val sep = if (zh) "·" else " · "
            for (l in withCue) if (!(l.text.startsWith(c.cues[l.cue]) || (c.day != null && l.text.startsWith(c.day + sep + c.cues[l.cue]))) || !l.fits) labelFirst++
            // R6 M1 (F7): a skip note never shows without its time (no bare "Skipped" / 「已略過」)
            if (name.startsWith("skip-")) for (l in withCue) if (l.text.none { it.isDigit() }) bareSkip++
        }
        val n = f11Four(c, zh, 100, 122, fs)!!   // the narrowest 2x2: the cue may drop (plain countdown), never cut
        // (F15: built 98 dp wide with SLACK — below 100 WidgetNext.build would pick the 1x1; kept as the planner's stress row)
        if (listOfNotNull(n.label, n.sub).none { it.cue >= 0 }) narrowDrops++
        if (listOfNotNull(n.label, n.sub).any { it.cue >= 0 && !it.fits }) narrowCueCut++
    }
    check("2x2 cases x cells x scales", combos, 162)
    check("2x2 Pixel / HyperOS / Samsung at 1.0 / 1.15 / 1.3, EN + zh: the cue drawn whole in every case", notWhole, 0)
    check("2x2: no line ellipsized", cut, 0)
    check("2x2: the cue first (after the ring's day, F15 M1), in its own form, whole", labelFirst, 0)
    check("2x2: a skip note keeps its time (R6 M1)", bareSkip, 0)
    check("narrowest 2x2 (100 x 122): the cue never ellipsized", narrowCueCut, 0)
    check("narrowest 2x2: the cue drops to the plain countdown in 6 cases (F15 f11_fit.py, SLACK 2; F11: 5)", narrowDrops, 6)

    // the vc13 cases, zh, HyperOS gallery 2x2
    val zh = f11Cases(true); val en = f11Cases(false)
    val nb = F11_NB; val wj = F11_WJ
    fun four(c: F11Case, z: Boolean, w: Int, h: Int, fs: Float) = f11Four(c, z, w, h, fs)!!.let { (it.label?.text) to it.sub.text }
    // F15 (N6): built 2 dp narrower (room 105, not 107) 「明天·1天19小時後」 no longer fits: the plain countdown (the
    // big time and the label line still say which ring; TalkBack reads the day)
    check("NIT-1 zh HyperOS @1.0 day-off (vc13: QA13-A·略過今天 …)", four(zh["dayoff-today"]!!, true, 135, 147, 1.0f),
        "略過今天 · 休假日" to "1${nb}天${nb}19${nb}小${wj}時${wj}後")
    check("NIT-1 zh HyperOS @1.0 manual skip (vc13: 已略過 06:00, no label; F15 N5: 略過 06:00 + its label fits)",
        four(zh["skip-6am"]!!, true, 135, 147, 1.0f), "略過 06:00·QA13-H" to "週四·3${nb}天${nb}6${nb}小${wj}時${wj}後")
    check("zh Samsung @1.0 manual skip: cue, then its label", four(zh["skip-6am"]!!, true, 180, 230, 1.0f),
        "略過 06:00·QA13-H" to "週四·3${nb}天${nb}6${nb}小${wj}時${wj}後")
    check("zh HyperOS @1.15 day-off: built 2 dp shorter (SLACK) there is no label line; the when-line, day first (M1)",
        four(zh["dayoff-today"]!!, true, 135, 147, 1.15f), null to "明天·略過今天")
    check("zh Pixel @1.0 (no label line): the when-line carries the cue", four(zh["dayoff-today"]!!, true, 124, 135, 1.0f),
        null to "略過今天 · 休假日")
    check("zh Pixel @1.3", four(zh["dayoff-today"]!!, true, 124, 135, 1.3f), null to "略過今天")
    check("en HyperOS @1.0 day-off", four(en["dayoff-today"]!!, false, 135, 147, 1.0f), "Skips today" to "in 1${nb}d 19${nb}h")
    check("en Samsung @1.0 day-off: the full cue", four(en["dayoff-today"]!!, false, 180, 230, 1.0f),
        "Skips today · day off" to "Tomorrow · in 1${nb}d 19${nb}h")
    check("en HyperOS @1.0 snoozed: cue, then the label", four(en["snoozed"]!!, false, 135, 147, 1.0f), "Snoozed · QA13-A" to "in 8${nb}m")
    check("en Samsung @1.0 another alarm's skip: never its label beside the note; the label goes to the when-line",
        four(en["skip-other"]!!, false, 180, 230, 1.0f), "Skips 10:00 PM" to "Gym · Tomorrow · in 9${nb}h")
    check("en narrowest @1.3 10:30 PM skip: the plain countdown, the note dropped (not cut)",
        f11Four(en["skip-1030pm"]!!, false, 100, 122, 1.3f)!!.sub.let { Triple(it.text, it.sp, it.cue) }, Triple("in${nb}3h${nb}12m", 11.5f, -1))

    // 2x1: the sub line, now with a day-off skip too (vc13 showed 「1天19小時後」 with no cue)
    var cueCut2 = 0; var drops2 = 0; var narrowDrops2 = 0
    for (z in listOf(false, true)) for ((name, c) in f11Cases(z)) for (fs in scales) for ((cell, w) in listOf("narrowest" to 100, "Pixel" to 124, "HyperOS" to 135, "Samsung" to 180)) {
        val sep = if (z) "·" else " · "
        val p = C.whenLine(c.cues, c.day, c.short, c.xshort, c.label, sep, (w - F15_SLACK - 62).toFloat(), 12f, 10f, f11W(fs))
        if (p.cue >= 0 && (!p.fits || !(p.text.startsWith(c.cues[p.cue]) || (c.day != null && p.text.startsWith(c.day + sep + c.cues[p.cue]))))) cueCut2++
        if (p.cue < 0) { if (cell == "narrowest") narrowDrops2++ else drops2++ }
    }
    check("2x1: a cue drawn is never cut and comes first (after the ring's day, F15 M1)", cueCut2, 0)
    check("2x1: the cue drops to the plain countdown in 16 non-narrowest cases (F15 f11_fit.py, SLACK 2; F11: 15)", drops2, 16)
    check("2x1: and in 43 narrowest (100 dp) cases (F11: 42)", narrowDrops2, 43)
    fun two(c: F11Case, z: Boolean, w: Int, fs: Float) = C.whenLine(c.cues, c.day, c.short, c.xshort, c.label, if (z) "·" else " · ",
        (w - F15_SLACK - 62).toFloat(), 12f, 10f, f11W(fs)).text
    check("2x1 zh 135 @1.0 day-off", two(zh["dayoff-today"]!!, true, 135, 1.0f), "略過今天")
    check("2x1 zh 180 @1.0 day-off", two(zh["dayoff-today"]!!, true, 180, 1.0f), "略過今天 · 休假日")
    check("2x1 zh 180 @1.0 manual skip: the day first (F15 M1), 「略過」 (N5)", two(zh["skip-6am"]!!, true, 180, 1.0f), "週四·略過 06:00")
    check("2x1 en 124 @1.0 day-off", two(en["dayoff-today"]!!, false, 124, 1.0f), "Day off")

    // the pieces
    check("cues: a note wins", C.nextCues(listOf("Skipped 6:00 AM", "", "Skipped 6:00 AM"), listOf("Snoozed"), listOf("Off"), true), listOf("Skipped 6:00 AM"))
    check("cues: then the ring cue", C.nextCues(emptyList(), listOf("Wake-up check", "Still up?"), listOf("x"), true), listOf("Wake-up check", "Still up?"))
    check("cues: then a sole-cue state, empty forms dropped", C.nextCues(emptyList(), emptyList(), listOf("Skips 1:00 AM", "Skips 1 AM", ""), true), listOf("Skips 1:00 AM", "Skips 1 AM"))
    check("cues: a series line is not a cue", C.nextCues(emptyList(), emptyList(), listOf("Every 3 h until 7:00 AM", "Every 3 h"), false), emptyList<String>())
    check("no cue -> no plan (the plain label line)", C.fourText(emptyList(), "Gym", true, "Tomorrow", "in 9 h", "in 9h", " · ", 200f, true, 12f, 10f, f11W(1f)), null)
    check("no cue: the when-line is the 0.2 chain (label · day · countdown first)",
        C.whenLine(emptyList(), "Tomorrow", "in 9${nb}h", "in${nb}9h", "Gym", " · ", 200f, 12f, 10f, f11W(1f)).text, "Gym · Tomorrow · in 9${nb}h")
    check("no cue, no room: the short countdown shrunk",
        C.whenLine(emptyList(), "Tomorrow", "in 9${nb}h", "in${nb}9h", "Gym", " · ", 25f, 12f, 10f, f11W(1f)).let { it.text to it.sp }, "in${nb}9h" to 10.5f)
    check("cueLine: nothing fits -> null", C.cueLine(listOf("Skipped 10:30 PM"), "", " · ", 30f, 12f, 10f, f11W(1f)), null)
    check("cueLine: shortest form drawn smaller before giving up",
        C.cueLine(listOf("Skipped 6:00 AM", "Skips 6 AM"), "", " · ", 55f, 12f, 10f, f11W(1f))?.let { it.text to it.sp }, "Skips 6 AM" to 10.5f)
}

fun f11DescTests() {
    group = "f11-desc"
    val names = listOf("x02f11_next_desc", "x02f11_next_desc_l", "x02f11_next_desc_c", "x02f11_next_desc_lc")
    val en = names.map { f7Str("values", "strings_02f11.xml", it) }
    val zh = names.map { f7Str("values-zh-rTW", "strings_02f11.xml", it) }
    check("EN templates", en, listOf("Next alarm: %2\$s %1\$s. Edit", "Next alarm: %2\$s %1\$s, %3\$s. Edit",
        "Next alarm: %2\$s %1\$s. %3\$s. Edit", "Next alarm: %2\$s %1\$s, %3\$s. %4\$s. Edit"))
    check("zh templates", zh, listOf("下一個鬧鐘：%2\$s%1\$s。編輯", "下一個鬧鐘：%2\$s%1\$s，%3\$s。編輯",
        "下一個鬧鐘：%2\$s%1\$s。%3\$s。編輯", "下一個鬧鐘：%2\$s%1\$s，%3\$s。%4\$s。編輯"))
    val ph = Regex("%\\d\\\$s")
    check("same placeholders EN = zh", en.map { it?.let { s -> ph.findAll(s).map { m -> m.value }.sorted().toList() } },
        zh.map { it?.let { s -> ph.findAll(s).map { m -> m.value }.sorted().toList() } })
    fun e(time: String, day: String, label: String, cue: String?) = WidgetCues.nextDesc(en[0]!!, en[1]!!, en[2]!!, en[3]!!, time, day, label, cue)
    fun z(time: String, day: String, label: String, cue: String?) = WidgetCues.nextDesc(zh[0]!!, zh[1]!!, zh[2]!!, zh[3]!!, X02Fmt.objText(time, true), day, label, cue)
    // day-off, manual skip, snooze; EN + zh — the one rule "Next alarm: <day> <time>, <label>. <cue>. Edit"
    check("en day-off", e("9:30 PM", "tomorrow", "QA13-A", "Skips today · day off"), "Next alarm: tomorrow 9:30 PM, QA13-A. Skips today · day off. Edit")
    check("zh day-off (vc13: 21:30 鬧鐘，QA13-A。編輯)", z("21:30", "明天", "QA13-A", "略過今天 · 休假日"), "下一個鬧鐘：明天 21:30，QA13-A。略過今天 · 休假日。編輯")
    check("en manual skip", e("9:00 AM", "Thu", "QA13-H", "Skipped 6:00 AM"), "Next alarm: Thu 9:00 AM, QA13-H. Skipped 6:00 AM. Edit")
    check("zh manual skip (vc13 word order fixed: day before time)", z("09:00", "週四", "QA13-H", "已略過 06:00"), "下一個鬧鐘：週四 09:00，QA13-H。已略過 06:00。編輯")
    check("en snooze, no label", e("6:55 AM", "today", "", "Snoozed"), "Next alarm: today 6:55 AM. Snoozed. Edit")
    check("zh snooze", z("06:55", "今天", "QA13-A", "貪睡中"), "下一個鬧鐘：今天 06:55，QA13-A。貪睡中。編輯")
    check("zh 12 h: no space between the day and 下午", z("下午 9:30", "明天", "", null), "下一個鬧鐘：明天下午 9:30。編輯")
    check("en plain", e("9:30 PM", "tomorrow", "Gym", null), "Next alarm: tomorrow 9:30 PM, Gym. Edit")
    check("en held", e("9:30 PM", "tomorrow", "Gym", "Off"), "Next alarm: tomorrow 9:30 PM, Gym. Off. Edit")
    check("no day: no stray space (en)", e("9:30 PM", "", "", null), "Next alarm: 9:30 PM. Edit")
    check("no day: no stray space (zh)", z("21:30", "", "", null), "下一個鬧鐘：21:30。編輯")
    check("empty cue = none", e("9:30 PM", "tomorrow", "", ""), "Next alarm: tomorrow 9:30 PM. Edit")
}

fun f11HeaderTests() {
    group = "f11-header"
    val R = X02EditRules
    check("HOURLY skip ahead, timing kept -> named", R.headerSkipRing(true, at(2026, 11, 12, 6, 0), at(2026, 11, 9, 2, 30)), at(2026, 11, 12, 6, 0))
    check("timing edited -> not named (Save clears it)", R.headerSkipRing(false, at(2026, 11, 12, 6, 0), at(2026, 11, 9, 2, 30)), null)
    check("spent skip -> not named", R.headerSkipRing(true, at(2026, 11, 9, 2, 30), at(2026, 11, 9, 2, 30)), null)
    check("no skip -> not named", R.headerSkipRing(true, 0L, at(2026, 11, 9, 2, 30)), null)
    // the list's own words (AlarmCardBind pill 「略過 06:00 · 復原」 = WidgetText.skipsRing): x02a_skips_ring + X02Fmt.obj
    val zhT = f7Str("values-zh-rTW", "strings_02a.xml", "x02a_skips_ring")!!; val enT = f7Str("values", "strings_02a.xml", "x02a_skips_ring")!!
    check("zh header line = the list's words", String.format(zhT, X02Fmt.objText("06:00", true)), "略過 06:00")
    check("en header line", String.format(enT, X02Fmt.objText("6:00 AM", false)), "Skips 6:00 AM")
    // REPEAT: a skipped occurrence already has its header line (edit_skipping_title, F7-era) — no gap
    // F17 (zh word-space sweep): 「將略過 %1$s」 -> 「將略過%1$s」, the argument through X02Fmt.obj (App2Test f17-zh)
    check("REPEAT header line exists in both languages", listOf(f7Str("values", "strings_edit.xml", "edit_skipping_title"),
        f7Str("values-zh-rTW", "strings_edit.xml", "edit_skipping_title")), listOf("Skipping %1\$s", "將略過%1\$s"))
}

// ---------------------------------------------------------------- 0.2.0 fix lane F13
// f13-edit-state: the editor's saved state (EditState.put / get, pure over EditState.Kv) brings back EVERY Alarm field —
// a fully non-default alarm built by reflection over Alarm's primary constructor, so a field added to Alarm and not
// saved fails here by name. f13-save-restore: Save after a recreate (the activity's onCreate restore + toSave + the
// repo's X02Engine.edited + X02Stamp) of an Every-N-hours alarm with wake-up check 5, sunrise 10 and Skip days off
// changes only what the user changed. f13-dirty: every field the screen edits makes Back ask; every Alarm field classified.
// f13-mini: the Clock 4x2 widget's lines (WidgetCues.miniLine) on lane W2's fit model, mirrored by
// f13_fit.py. f13-desc: the lines' TalkBack text (x02f13_row_desc*, WidgetCues.nextDesc).

/** F13: a typed map in place of the activity's Bundle (EditState.Kv); missing = 0 / false / null, as a Bundle. */
class F13Kv : com.lulabs.wakelu.ui.edit.EditState.Kv {
    val m = LinkedHashMap<String, Any>()
    override fun has(k: String): Boolean = m.containsKey(k)
    override fun putLong(k: String, v: Long) { m[k] = v }
    override fun putInt(k: String, v: Int) { m[k] = v }
    override fun putBoolean(k: String, v: Boolean) { m[k] = v }
    override fun putString(k: String, v: String) { m[k] = v }
    override fun getLong(k: String): Long = m[k] as? Long ?: 0L
    override fun getInt(k: String): Int = m[k] as? Int ?: 0
    override fun getBoolean(k: String): Boolean = m[k] as? Boolean ?: false
    override fun getString(k: String): String? = m[k] as? String
}

/** F13: a data class's primary constructor (not the defaults bridge). */
fun f13Ctor(c: Class<*>): java.lang.reflect.Constructor<*> = c.constructors
    .filter { k -> k.parameterTypes.none { it.name == "kotlin.jvm.internal.DefaultConstructorMarker" } }
    .maxByOrNull { it.parameterCount }!!

/** F13: its fields' names in constructor order ("field N" when the backing fields don't line up with it). */
fun f13Names(c: Class<*>): List<String> {
    val k = f13Ctor(c)
    val f = c.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
    return if (f.size == k.parameterCount && f.indices.all { f[it].type == k.parameterTypes[it] }) f.map { it.name }
        else List(k.parameterCount) { "field ${it + 1}" }
}

fun f13Get(o: Any?, i: Int): Any? = o?.let { it.javaClass.getMethod("component${i + 1}").invoke(it) }

/** F13: [base] with constructor field [i] = [v]. */
fun f13With(base: Any, i: Int, v: Any?): Any {
    val k = f13Ctor(base.javaClass)
    val args = Array(k.parameterCount) { f13Get(base, it) }
    args[i] = v
    return k.newInstance(*args)
}

/** F13: a value of type [t] other than [d] (field [i]); null = no rule for the type (a new kind of field). */
fun f13Other(t: Class<*>, d: Any?, i: Int, series: Series): Any? = when (t) {
    java.lang.Long.TYPE -> (1_000_003L * (i + 1)).let { if (it == d) it + 1 else it }
    Integer.TYPE -> (11 + i).let { if (it == d) it + 1 else it }
    java.lang.Boolean.TYPE -> !(d as Boolean)
    String::class.java -> "s$i·字".let { if (it == d) it + "x" else it }
    LocalDate::class.java -> LocalDate.of(2026, 11, 1).plusDays(i.toLong()).let { if (it == d) it.plusDays(1) else it }
    Series::class.java -> if (series == d) series.copy(count = series.count + 1) else series
    else -> null
}

/** F13: every constructor field of [dflt]'s class set to a value [dflt] doesn't have; null (+ a FAIL) for a field
 *  type with no rule in [f13Other]. */
fun f13NonDefault(dflt: Any, series: Series): Any? {
    val k = f13Ctor(dflt.javaClass)
    val names = f13Names(dflt.javaClass)
    val args = arrayOfNulls<Any>(k.parameterCount)
    for ((i, t) in k.parameterTypes.withIndex()) {
        args[i] = f13Other(t, f13Get(dflt, i), i, series)
        if (args[i] == null) { check("a test value for ${names[i]} (${t.name})", "no rule", "a rule"); return null }
    }
    return k.newInstance(*args)
}

fun f13EditStateTests() {
    group = "f13-edit-state"
    val E = com.lulabs.wakelu.ui.edit.EditState
    val names = f13Names(Alarm::class.java)
    val dflt = Alarm(id = 0, hour = 0, minute = 0)
    val x = f13NonDefault(dflt, Series(180, 3, Series.HOURLY)) as Alarm? ?: return
    check("Alarm's field names read by reflection", names.none { it.startsWith("field ") }, true)
    check("the test alarm differs from the default in every field",
        names.indices.filter { f13Get(x, it) == f13Get(dflt, it) }.map { names[it] }, emptyList<String>())
    check("one saved key per Alarm field, + the version", E.KEYS.size, names.size + 1)
    val kv = F13Kv()
    E.put(kv, "d_", x)
    val got = E.get(kv, "d_")
    check("a fully non-default alarm comes back", got != null, true)
    for (i in names.indices) check("a recreate keeps ${names[i]}", f13Get(got, i), f13Get(x, i))
    check("a recreate keeps the whole alarm", got, x)
    // the remembered series (Ring again off and on), every Series field
    val sn = f13Names(Series::class.java)
    val sx = f13NonDefault(Series(1, 1), Series(1, 1)) as Series? ?: return
    val kv2 = F13Kv()
    E.putSeries(kv2, "ls_", sx)
    val sg = E.getSeries(kv2, "ls_")
    for (i in sn.indices) check("the remembered series keeps ${sn[i]}", f13Get(sg, i), f13Get(sx, i))
    check("no remembered series saved -> none", E.getSeries(F13Kv(), "ls_"), null)
    for (st in listOf(Series.REPEAT, Series.HOURLY)) {
        val a = x.copy(series = Series(60, 2, st)); val k = F13Kv(); E.put(k, "o_", a)
        check("series style $st kept", E.get(k, "o_")?.series, a.series)
    }
    // no date / pause / series, and two prefixes (o_ = as opened, d_ = the draft) in one bundle
    val plain = Alarm(id = 7, hour = 6, minute = 30)
    val k3 = F13Kv(); E.put(k3, "o_", plain); E.put(k3, "d_", x)
    check("no date / pause / series come back as none", E.get(k3, "o_"), plain)
    check("o_ and d_ don't mix", E.get(k3, "d_"), x)
    check("put writes KEYS + the series' 3 keys, nothing else", kv.m.keys.toSortedSet(),
        (E.KEYS.map { "d_$it" } + listOf("d_s_i", "d_s_c", "d_s_st")).toSortedSet())
    // a state another build wrote (F11's had no version, no 0.2 keys): nothing restored -> the stored alarm
    check("a missing key restores nothing", (E.KEYS + listOf("s_i", "s_c", "s_st")).filter { key ->
        val c = F13Kv(); c.m.putAll(kv.m); c.m.remove("d_$key"); E.get(c, "d_") != null }, emptyList<String>())
    val ov = F13Kv(); ov.m.putAll(kv.m); ov.m["d_v"] = E.VERSION - 1
    check("another version restores nothing", E.get(ov, "d_"), null)
    check("an empty bundle restores nothing", E.get(F13Kv(), "d_"), null)
}

/** F13: the stored alarm of the trace: Every 3 hours x 2 from 10 PM Mon-Fri (night feeds), wake-up check 5, sunrise
 *  10, Skip days off, the 1:00 AM ring skipped, made by another app (SET_ALARM). */
fun f13Stored(now: Long): Alarm = Alarm(id = 41, hour = 22, minute = 0, days = 31, label = "Feed", armedAt = now - 3 * H,
    series = Series(180, 2, Series.HOURLY), order = 3, createdAt = now - 48 * H, skipDaysOff = true,
    skipRingAt = at(2026, 11, 10, 1, 0), wakeCheckMin = 5, sunriseMin = 10, uuid = "6b0e2c1a-13f1-4c3e-9a7d-0f13f13f1300",
    createdBy = "app:com.example.timer", updatedBy = "app:com.example.timer", updatedAt = now - 24 * H)

/** F13: the editor's path — open [f13Stored], type a new label, recreate (rotation / dark mode / font size), Save —
 *  as EditAlarmActivity.onCreate / toSave and AlarmRepo.saveTx run it. [rt] = onSaveInstanceState + the restore of
 *  (as opened, draft); a null = that one isn't restored (the screen keeps what it loaded). Returns (stored, saved). */
fun f13SaveChain(rt: (Alarm, Alarm) -> Pair<Alarm?, Alarm?>): Pair<Alarm, Alarm>? {
    val now = at(2026, 11, 9, 14, 0)
    val s = f13Stored(now)
    val st = AlarmState(41, watermark = now - H)
    val d0 = StoreData(alarms = listOf(s), states = mapOf(41L to st))
    val orig = EditLogic.normalizeLoaded(s, now, Z, busy = false)
    val (ro, rd) = rt(orig, orig.copy(label = "Night feed"))
    // onCreate: read(...)?.let { … }, then (F11) skip / pause as stored now; the label field comes back on its own
    var o = ro ?: orig
    var dr = rd ?: orig
    dr = dr.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
    o = o.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
    // toSave(): x02Final keeps a stored repeating alarm's Skip days off as it is
    val toSave = EditLogic.dateForTimingEdit(o, dr, now, Z).copy(label = "Night feed", enabled = true)
    val (a, s2) = X02Engine.edited(d0, s, toSave, st, now, Z)
    // RepoOps.mutate's stamp (X02Stamp is internal to the app; reflection over it would load android.content.Context)
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    val r = com.lulabs.wakelu.data.X02Stamp.stamp(d0, d0.withAlarm(a).withState(s2), now, "user", false)
    return s to (r.first.alarm(41) ?: return null)
}

/** F13: the checks on (stored, saved) — shared with the failing-first run (patches/F13/tools). */
fun f13SaveChecks(r: Pair<Alarm, Alarm>?) {
    check("Save after a recreate stores the alarm", r != null, true)
    val (s, saved) = r ?: return
    check("still Every N hours (style HOURLY), 3 h x 2", saved.series, Series(180, 2, Series.HOURLY))
    check("wake-up check 5 min kept", saved.wakeCheckMin, 5)
    check("sunrise 10 min kept", saved.sunriseMin, 10)
    check("Skip days off kept", saved.skipDaysOff, true)
    check("uuid kept", saved.uuid, s.uuid)
    check("createdBy kept (not relabelled as the user's)", saved.createdBy, s.createdBy)
    check("not re-armed (no timing change): armedAt", saved.armedAt, s.armedAt)
    check("the skipped 1:00 AM ring stays skipped", saved.skipRingAt, s.skipRingAt)
    check("the user's label saved", saved.label, "Night feed")
    check("updatedBy = user (the user changed it)", saved.updatedBy, "user")
    val names = f13Names(Alarm::class.java)
    check("only label / updatedBy / updatedAt differ from the stored alarm",
        names.indices.filter { f13Get(saved, it) != f13Get(s, it) }.map { names[it] }, listOf("label", "updatedBy", "updatedAt"))
}

fun f13SaveRestoreTests() {
    group = "f13-save-restore"
    val E = com.lulabs.wakelu.ui.edit.EditState
    f13SaveChecks(f13SaveChain { o, d -> val kv = F13Kv(); E.put(kv, "o_", o); E.put(kv, "d_", d); E.get(kv, "o_") to E.get(kv, "d_") })
    // a state the screen can't read (another build): the stored alarm, unchanged but for the user's label — never downgraded
    f13SaveChecks(f13SaveChain { _, _ -> null to null })
}

fun f13DirtyTests() {
    group = "f13-dirty"
    val names = f13Names(Alarm::class.java)
    val base = f13Stored(at(2026, 11, 9, 14, 0))
    // the fields this screen edits (a change asks before Back discards it) ...
    val edited = setOf("hour", "minute", "days", "date", "series", "groupId", "sound", "volume", "vibrate", "vibrationPattern",
        "snoozeMin", "snoozeMax", "gradualSec", "wakeCheckMin", "sunriseMin", "skipDaysOff")
    // ... and the rest: identity / ring state / stamps, the label (the live text field, its own argument), enabled (Save
    // switches it on), skip / pause (Skip next and Pause act on the stored alarm at once)
    val other = setOf("id", "enabled", "label", "armedAt", "skipOccurrence", "pausedUntil", "order", "createdAt", "isTest",
        "skipRingAt", "uuid", "createdBy", "updatedBy", "updatedAt")
    check("every Alarm field classified (a new one: does this screen edit it?)", names.filter { it !in edited && it !in other }, emptyList<String>())
    val k = f13Ctor(Alarm::class.java)
    for ((i, n) in names.withIndex()) {
        val v = f13Other(k.parameterTypes[i], f13Get(base, i), i, Series(120, 3, Series.HOURLY)) ?: continue
        check("a change to $n ${if (n in edited) "asks" else "doesn't ask"} on Back",
            EditLogic.dirty(base, f13With(base, i, v) as Alarm, "Feed", "Feed", null), n in edited)
    }
    check("series style only (Every N hours -> then every N min) asks", EditLogic.dirty(base, base.copy(series = Series(180, 2, Series.REPEAT)), "Feed", "Feed", null), true)
    check("a label change asks", EditLogic.dirty(base, base, "Feed", "Feed 2", null), true)
    check("a new group asks", EditLogic.dirty(base, base, "Feed", "Feed", "Work"), true)
    check("nothing changed: no question", EditLogic.dirty(base, base, "Feed", "Feed", null), false)
}

/** F13: a mini-row case of f13_fit.py: the cue forms WidgetRows.mini feeds the planner, the day word ([day] null = a
 *  dayless snooze / wake-up check cue), the label and the shown time (digits, AM/PM marker). */
class F13Case(val cues: List<String>, val day: String?, val label: String, val digits: String, val mark: String?)

fun f13Cases(): Map<String, Map<String, F13Case>> = linkedMapOf(
    "en" to linkedMapOf(
        "dayoff-today" to F13Case(listOf("Skips today · day off", "Skips today"), "Tomorrow", "QA13-A", "9:30", "PM"),
        "dayoff-wed" to F13Case(listOf("Skips tomorrow · day off", "Skips Tue · day off", "Skips Tue"), "Wed", "Morning workout", "6:45", "AM"),
        "dayoff-date" to F13Case(listOf("Skips Nov 26 · day off", "Skips Nov 26"), "Fri, Nov 27", "QA13-A", "9:30", "PM"),
        "skipping-day" to F13Case(listOf("Skipping tomorrow", "Skipping Tue", "Skips Tue"), "Wed", "Gym", "6:45", "AM"),
        "skip-ring" to F13Case(listOf("Skips 10:00 PM", "Skips 10 PM"), "Tomorrow", "Feed", "1:00", "AM"),
        "paused" to F13Case(listOf("Paused until tomorrow", "Paused until Nov 10", "Paused"), "Wed", "QA13-A", "9:30", "PM"),
        "snoozed" to F13Case(listOf("Snoozed"), null, "QA13-A", "6:53", "AM"),
        "wake-check" to F13Case(listOf("Wake-up check", "Still up?"), null, "Morning workout", "6:50", "AM")),
    "zh" to linkedMapOf(
        "dayoff-today" to F13Case(listOf("略過今天 · 休假日", "略過今天"), "明天", "QA13-A", "21:30", null),
        "dayoff-wed" to F13Case(listOf("略過明天 · 休假日", "略過週二 · 休假日", "略過週二"), "週三", "晨間運動", "06:45", null),
        "dayoff-date" to F13Case(listOf("略過11月26日 · 休假日", "略過11月26日"), "11月27日 週五", "QA13-A", "21:30", null),
        "skipping-day" to F13Case(listOf("略過明天", "略過週二"), "週三", "健身", "06:45", null),
        "skip-ring" to F13Case(listOf("略過 22:00"), "明天", "餵奶", "01:00", null),
        "paused" to F13Case(listOf("暫停至明天", "暫停至11月10日", "已暫停"), "週三", "QA13-A", "21:30", null),   // F15 S1
        "snoozed" to F13Case(listOf("貪睡中"), null, "QA13-A", "06:53", null),
        "wake-check" to F13Case(listOf("起床確認", "醒了嗎？"), null, "晨間運動", "06:50", null)),
    "zh12" to linkedMapOf(
        "dayoff-today" to F13Case(listOf("略過今天 · 休假日", "略過今天"), "明天", "QA13-A", "9:30", "下午"),
        "dayoff-wed" to F13Case(listOf("略過明天 · 休假日", "略過週二 · 休假日", "略過週二"), "週三", "晨間運動", "6:45", "上午"),
        "skip-ring" to F13Case(listOf("略過下午 10:00", "略過下午10點"), "明天", "餵奶", "1:00", "上午"),
        "snoozed" to F13Case(listOf("貪睡中"), null, "QA13-A", "6:53", "上午")))

/** F13: f13_fit.py's short day for the last resort (today = Mon Nov 9). */
val F13_DS = mapOf("Tomorrow" to "Tue", "明天" to "週二", "Fri, Nov 27" to "Nov 27", "11月27日 週五" to "11月27日")
/** F13: W.T.MiniTime's digits (sans-serif-medium, tnum) on the same model (f13_fit.py --table, MEDIUM). */
val F13_MED: Map<Char, Double> = ('0'..'9').associateWith { 0.572 } + mapOf(':' to 0.273)

/** 1.1 lane WA (WIDGET_DESIGN_1.1 e.4): the panel line's AM/PM is 11 sp medium (1.0: 12 regular), so F11's regular
 *  table x [F13_MARK_MED] (the medium face's ~3 % wider letters). */
const val F13_MARK_MED = 1.03

fun f13TimeW(c: F13Case, fs: Float): Double = c.digits.sumOf { F13_MED[it] ?: 1.0 } * 15 * fs +
    (c.mark?.let { 3 + it.sumOf { ch -> F11_EM[ch] ?: 1.0 } * F13_MARK_MED * 11 * fs } ?: 0.0)

/** 1.1 lane WA (e.4): what WidgetClock + WidgetRows.mini leave a panel line's words on a card [w] dp wide: the panel's
 *  inset 8 + 8 and padding 10 + 10 (1.0: PAD_H 20 + ROWS_END 12), the 12 dp "next" dot slot (6 + 6), the time, the
 *  8 dp gap, FIT_SLACK 1 — and F15's model SLACK. */
fun f13MiniRoom(w: Int, c: F13Case, fs: Float): Float = (w - F15_SLACK - 36 - 12 - f13TimeW(c, fs) - 8 - 1).toFloat()

fun f13MiniTests() {
    group = "f13-mini"
    // the Clock widget's 4x2 cells (f13_fit.py CELLS) and its row count per font scale 1.0 / 1.15 / 1.3 there
    // 1.1 lane WA: the lines now sit in the tonal panel (WidgetClock PANEL_V 24), so the 1.1 budget shows fewer of them
    // on the short cells (est. Pixel 1 / 0-1 / 0, HyperOS 1-2 / 1 / 0-1). The 1.0 counts stay
    // here on purpose: they only pick which cases count as "shown", and more shown cases = a stricter "plain" list.
    val cells = listOf(Triple("Pixel 4x2", 260, listOf(2, 1, 1)), Triple("HyperOS 4x2", 284, listOf(2, 2, 1)),
        Triple("Samsung 4x2 est.", 360, listOf(3, 3, 3)), Triple("narrowest 180x100", 180, listOf(0, 0, 0)))
    val scales = listOf(1.0f, 1.15f, 1.3f)
    var total = 0; var shown = 0; var whole = 0
    val plain = ArrayList<String>(); val cut = ArrayList<String>(); val text = HashMap<String, String>()
    for ((loc, cases) in f13Cases()) {
        val sep = if (loc == "en") " · " else "·"
        for ((name, c) in cases) for ((cell, w, rows) in cells) for ((si, fs) in scales.withIndex()) {
            val room = f13MiniRoom(w, c, fs)   // F15 (N6): built SLACK smaller; 1.1 WA: the panel (f13MiniRoom)
            val p = WidgetCues.miniLine(c.cues, c.day == null, c.day ?: "", c.day?.let { F13_DS[it] }, c.label, sep, room, 13f, f11W(fs))
            val key = "$loc $name $cell $fs"
            total++; if (rows[si] > 0) shown++
            if (p.cue >= 0) { whole++; if (!p.fits || f11W(fs)(p.text, 13f) > room) cut.add(key) }
            else if (rows[si] > 0) plain.add(key)
            text[key] = p.text
        }
    }
    check("cases", total, 240)
    check("cases where the cell shows rows", shown, 180)
    // 1.1 lane WA (WIDGET_DESIGN_1.1 e.4): each line's room is 16 dp less in the panel (f13MiniRoom: inset 2 x 8 + padding
    // 2 x 10 + the 12 dp dot slot, 1.0: 20 + 12), so 12 more cases draw the line without its cue (whole or absent)
    check("cue drawn whole (F15 f13_fit.py, SLACK 2: 200; F13 without SLACK: 206; 1.1 panel: 188)", whole, 188)
    check("a cue is never cut", cut, emptyList<String>())
    // 1.1 code review CR-S1: the tight 12 dp panel gives short cells 1.0's line count back (lane WA's measured fs 1.0
    // budget: dateH 18, miniH 24, minClock 47; rooms Pixel 107 / HyperOS 119 / One UI 178; fs 2.0 miniH 41, minClock 94)
    check("CR-S1 panelPlan Pixel 4x2 fs 1.0, 2+ alarms: 2 lines on the tight panel (full panel: 1)", WidgetRules.clockPanelPlan(107, 47, 24, 3), Pair(2, true))
    check("CR-S1 panelPlan Pixel 4x2 fs 1.0, 1 alarm: the full panel", WidgetRules.clockPanelPlan(107, 47, 24, 1), Pair(1, false))
    check("CR-S1 panelPlan HyperOS 4x2 fs 1.0: 2 lines, full panel", WidgetRules.clockPanelPlan(119, 47, 24, 3), Pair(2, false))
    check("CR-S1 panelPlan One UI 4x2 fs 1.0: 3 lines, full panel", WidgetRules.clockPanelPlan(178, 47, 24, 5), Pair(3, false))
    check("CR-S1 panelPlan One UI 4x2 fs 2.0: 1 line, full panel", WidgetRules.clockPanelPlan(178, 94, 41, 3), Pair(1, false))
    check("CR-S1 panelPlan no alarms: 0 lines", WidgetRules.clockPanelPlan(107, 47, 24, 0), Pair(0, false))
    // CR-S1b (emulator QA QE11-R, RC3 on Launcher3 4x2 drawn 260x137: 1 line with 2 alarms on): the 32 sp floor
    // (minClockTight 38) only when the tight panel alone can't give min(2, alarms) lines back
    check("CR-S1b plan2 emulator 4x2 fs 1.0, 2 alarms: 2 lines, tight panel, 32 sp floor", WidgetRules.clockPanelPlan2(105, 47, 38, 24, 2), Triple(2, true, 38))
    check("CR-S1b plan2 emulator 4x2 fs 1.0, 1 alarm: full panel, 40 sp floor", WidgetRules.clockPanelPlan2(105, 47, 38, 24, 1), Triple(1, false, 47))
    check("CR-S1b plan2 Pixel 4x2 fs 1.0: the tight panel is enough", WidgetRules.clockPanelPlan2(107, 47, 38, 24, 3), Triple(2, true, 47))
    check("CR-S1b plan2 HyperOS 4x2 fs 1.0: unchanged", WidgetRules.clockPanelPlan2(119, 47, 38, 24, 3), Triple(2, false, 47))
    check("CR-S1b plan2 One UI 4x2 fs 1.0: unchanged", WidgetRules.clockPanelPlan2(178, 47, 38, 24, 5), Triple(3, false, 47))
    check("CR-S1b plan2 One UI 4x2 fs 2.0: lines win over the clock", WidgetRules.clockPanelPlan2(178, 94, 76, 41, 3), Triple(2, true, 76))
    check("CR-S1b plan2 very short: no extra line, so the 40 sp floor stays", WidgetRules.clockPanelPlan2(95, 47, 38, 24, 3), Triple(1, false, 47))
    check("CR-S1b plan2 no alarms", WidgetRules.clockPanelPlan2(105, 47, 38, 24, 0), Triple(0, false, 47))
    check("plain rows where rows are shown (no form fits; 1.1 panel: + Pixel 1.15 / HyperOS 1.3 day-off date, Pixel 1.3 skipped ring)", plain,
        listOf("en dayoff-date Pixel 4x2 1.15", "en dayoff-date Pixel 4x2 1.3", "en dayoff-date HyperOS 4x2 1.3", "en skip-ring Pixel 4x2 1.3",
            "zh dayoff-date Pixel 4x2 1.15", "zh dayoff-date Pixel 4x2 1.3", "zh dayoff-date HyperOS 4x2 1.3", "zh12 skip-ring Pixel 4x2 1.3"))
    // vc13 (HyperOS, zh 24 h): 「21:30  明天·QA13-A」 had no cue — now the day of the real ring, then the whole cue (F15 M1)
    check("vc13 zh day-off HyperOS 1.0", text["zh dayoff-today HyperOS 4x2 1.0"], "明天·略過今天 · 休假日·QA13-A")
    check("en day-off Pixel 1.0", text["en dayoff-today Pixel 4x2 1.0"], "Tomorrow · Skips today")
    check("en day-off Pixel 1.15: the short day", text["en dayoff-today Pixel 4x2 1.15"], "Tue · Skips today")
    check("en skipped ring Pixel 1.3 (1.1 panel: no cue form fits -> the plain line, whole)", text["en skip-ring Pixel 4x2 1.3"], "Tomorrow · Feed")
    check("en snooze HyperOS 1.0: no day (it rings today)", text["en snoozed HyperOS 4x2 1.0"], "Snoozed · QA13-A")
    check("zh 12 h day-off Wed HyperOS 1.0", text["zh12 dayoff-wed HyperOS 4x2 1.0"], "週三·略過明天 · 休假日")
    check("zh 12 h skipped ring Pixel 1.3 (1.1 panel: the plain line)", text["zh12 skip-ring Pixel 4x2 1.3"], "明天·餵奶")
    check("en Samsung 1.0: day and cue (1.1 panel: the label no longer fits after them, so it drops whole)", text["en dayoff-today Samsung 4x2 est. 1.0"], "Tomorrow · Skips today · day off")
    check("plain = the row before F13", text["en dayoff-date Pixel 4x2 1.3"], "Fri, Nov 27 · QA13-A")
    // the rules directly
    val C = WidgetCues
    check("miniCues: a ring cue wins (snooze / wake-up check)", C.miniCues(listOf("Snoozed"), listOf("Snoozed until 6:53 AM"), true, listOf("Skipped", "Day off")), listOf("Snoozed"))
    check("miniCues: the bare forms dropped", C.miniCues(emptyList(), listOf("Skips tomorrow · day off", "Skips Tue", "Day off"), true, listOf("Skipped", "Day off")),
        listOf("Skips tomorrow · day off", "Skips Tue"))
    check("miniCues: not the sole cue -> none", C.miniCues(emptyList(), listOf("Skipping tomorrow"), false, listOf("Skipped", "Day off")), emptyList<String>())
    check("miniLine: no cue -> the plain line", C.miniLine(emptyList(), false, "Tomorrow", "Tue", "Gym", " · ", 200f, 13f, f11W(1f)).let { it.text to it.cue }, "Tomorrow · Gym" to -1)
    check("miniLine: no label -> day · form (F15 M1)", C.miniLine(listOf("Skipping tomorrow"), false, "Wed", null, "", " · ", 200f, 13f, f11W(1f)).text, "Wed · Skipping tomorrow")
    check("miniLine: the short day is skipped when it is the day word", C.miniLine(listOf("Skips today"), false, "Today", "today", "", " · ", 40f, 13f, f11W(1f)).cue, -1)
}

fun f13DescTests() {
    group = "f13-desc"
    val names = listOf("x02f13_row_desc", "x02f13_row_desc_l", "x02f13_row_desc_c", "x02f13_row_desc_lc")
    val en = names.map { f7Str("values", "strings_02f13.xml", it) }
    val zh = names.map { f7Str("values-zh-rTW", "strings_02f13.xml", it) }
    check("EN templates", en, listOf("Alarm: %2\$s %1\$s. Edit", "Alarm: %2\$s %1\$s, %3\$s. Edit",
        "Alarm: %2\$s %1\$s. %3\$s. Edit", "Alarm: %2\$s %1\$s, %3\$s. %4\$s. Edit"))
    check("zh templates", zh, listOf("鬧鐘：%2\$s%1\$s。編輯", "鬧鐘：%2\$s%1\$s，%3\$s。編輯", "鬧鐘：%2\$s%1\$s。%3\$s。編輯",
        "鬧鐘：%2\$s%1\$s，%3\$s。%4\$s。編輯"))
    val ph = Regex("%\\d\\\$s")
    check("same placeholders EN = zh", en.map { it?.let { s -> ph.findAll(s).map { m -> m.value }.sorted().toList() } },
        zh.map { it?.let { s -> ph.findAll(s).map { m -> m.value }.sorted().toList() } })
    if (en.any { it == null } || zh.any { it == null }) return
    fun e(time: String, day: String, label: String, cue: String?) = WidgetCues.nextDesc(en[0]!!, en[1]!!, en[2]!!, en[3]!!, time, day, label, cue)
    fun z(time: String, day: String, label: String, cue: String?) = WidgetCues.nextDesc(zh[0]!!, zh[1]!!, zh[2]!!, zh[3]!!, X02Fmt.objText(time, true), day, label, cue)
    check("zh vc13 day-off (was 「21:30 鬧鐘，QA13-A。編輯」)", z("21:30", "明天", "QA13-A", "略過今天 · 休假日"), "鬧鐘：明天 21:30，QA13-A。略過今天 · 休假日。編輯")
    check("en day-off", e("9:30 PM", "tomorrow", "QA13-A", "Skips today · day off"), "Alarm: tomorrow 9:30 PM, QA13-A. Skips today · day off. Edit")
    check("en skipping, no label", e("6:45 AM", "Wed", "", "Skipping tomorrow"), "Alarm: Wed 6:45 AM. Skipping tomorrow. Edit")
    check("en snooze", e("6:53 AM", "today", "Gym", "Snoozed"), "Alarm: today 6:53 AM, Gym. Snoozed. Edit")
    check("zh plain", z("06:45", "週三", "健身", null), "鬧鐘：週三 06:45，健身。編輯")
    check("zh 12 h: no space between the day and 上午", z("上午 6:45", "週三", "", null), "鬧鐘：週三上午 6:45。編輯")
    check("no day: no stray space (zh)", z("21:30", "", "", null), "鬧鐘：21:30。編輯")
}

// ---------------------------------------------------------------- 0.2.0 fix lane F15 (UX review R6-delta)
fun f15Src(rel: String): String = runCatching { java.io.File("app/src/main/java/com/lulabs/wakelu/$rel").readText() }.getOrDefault("")

/** F15 (M1): the zh 12 h when-line cases (f15_m1_counts.py ZH12). */
fun f15Zh12(): Map<String, F11Case> {
    val nb = F11_NB; val wj = F11_WJ
    return linkedMapOf(
        "dayoff-wed" to F11Case(listOf("略過明天 · 休假日", "略過週二 · 休假日", "略過週二", "休假日"), "晨間運動", true, "週三",
            "2${nb}天${nb}3${nb}小${wj}時${wj}後", "2${wj}天${wj}3${wj}小${wj}時${wj}後"),
        "skip-10pm" to F11Case(listOf("略過下午 10:00", "略過下午10點"), "餵奶", true, "明天", "3${nb}小${wj}時${wj}後", "3${wj}小${wj}時${wj}後"),
        "snoozed" to F11Case(listOf("貪睡中"), "QA13-A", true, null, "8${nb}分${wj}後", "8${wj}分${wj}後"))
}

fun f15M1Tests() {
    group = "f15-m1"
    val C = WidgetCues
    val scales = listOf(1.0f, 1.15f, 1.3f)
    // 1. the Clock 4x2 mini lines: f13-mini's cases (EN, zh 24 h, zh 12 h) and cells, built SLACK smaller
    val cells = listOf("Pixel 4x2" to 260, "HyperOS 4x2" to 284, "Samsung 4x2 est." to 360, "narrowest 180x100" to 180)
    var cueLines = 0; var dayFirst = 0; var cueDay = 0
    val notFirst = ArrayList<String>(); val text = HashMap<String, String>()
    for ((loc, cases) in f13Cases()) {
        val sep = if (loc == "en") " · " else "·"
        for ((name, c) in cases) for ((cell, w) in cells) for (fs in scales) {
            val sd = c.day?.let { F13_DS[it] }
            val room = f13MiniRoom(w, c, fs)
            val p = C.miniLine(c.cues, c.day == null, c.day ?: "", sd, c.label, sep, room, 13f, f11W(fs))
            val key = "$loc $name $cell $fs"; text[key] = p.text
            if (f15CueThenDay(p.text, c.cues, sep, c.day, sd)) cueDay++
            if (p.cue < 0) continue
            cueLines++
            val f = c.cues[p.cue]
            if (c.day == null) { if (!p.text.startsWith(f)) notFirst.add(key) }
            else if (p.text.startsWith(c.day + sep + f) || (sd != null && p.text.startsWith(sd + sep + f))) dayFirst++
            else notFirst.add(key)
        }
    }
    // 1.1 lane WA: the panel line room (f13MiniRoom, 16 dp less): 188 cue lines, 131 of them with a day (f13-mini)
    check("mini: cue lines (F15 f13_fit.py: cue drawn whole in 200; 1.1 panel: 188)", cueLines, 188)
    check("mini: cue lines of a ring with a day that start with that day (or its short form), then the cue (1.1: 131)", dayFirst, 131)
    check("mini: cue lines in another order", notFirst, emptyList<String>())
    check("mini: lines with a cue directly followed by the ring's day (EN, zh 24 h, zh 12 h)", cueDay, 0)
    // the reviewer's examples: the row's time is its own view; the line starts with the day
    check("mini zh 24 h skipped feed: 01:00 明天·略過 22:00·餵奶", text["zh skip-ring Pixel 4x2 1.0"], "明天·略過 22:00·餵奶")
    check("mini zh 24 h skipping day: 06:45 週三·略過明天·健身", text["zh skipping-day HyperOS 4x2 1.0"], "週三·略過明天·健身")
    check("mini zh 24 h day off today: 21:30 明天·略過今天 · 休假日·QA13-A", text["zh dayoff-today HyperOS 4x2 1.0"], "明天·略過今天 · 休假日·QA13-A")
    check("mini en skipped feed Pixel 1.3 (1.0: 1:00 AM Tue · Skips 10 PM; 1.1 panel: the plain line)", text["en skip-ring Pixel 4x2 1.3"], "Tomorrow · Feed")
    check("mini zh 12 h skipped feed", text["zh12 skip-ring HyperOS 4x2 1.0"], "明天·略過下午 10:00·餵奶")
    check("mini zh 12 h day off Wed, short form", text["zh12 dayoff-wed Pixel 4x2 1.3"], "週三·略過週二")
    check("mini zh paused (S1 too)", text["zh paused HyperOS 4x2 1.0"], "週三·暫停至明天·QA13-A")
    check("mini dayless snooze / wake-up check unchanged", listOf(text["zh12 snoozed HyperOS 4x2 1.0"], text["en wake-check HyperOS 4x2 1.0"]),
        listOf("貪睡中·QA13-A", "Wake-up check"))
    // 2. the Next widget's when-line: 2x2 (label line + when-line) and 2x1, EN + zh 24 h + zh 12 h, built SLACK smaller
    var wl = 0; var withDay = 0; var wFirst = 0; var wBad = 0; val wText = HashMap<String, String>()
    val sets = listOf(Triple("en", false, f11Cases(false)), Triple("zh", true, f11Cases(true)), Triple("zh12", true, f15Zh12()))
    val cells4 = listOf(Triple("narrowest 2x2", 100, 122), Triple("Pixel 2x2", 124, 135), Triple("HyperOS gallery 2x2", 135, 147),
        Triple("Samsung 2x2 est.", 180, 230))
    val cells2 = listOf("narrowest 2x1" to 100, "Pixel 2x1" to 124, "HyperOS 2x1 est." to 135, "Samsung 2x1 est." to 180)
    for ((loc, zh, cases) in sets) {
        val sep = if (zh) "·" else " · "
        for ((name, c) in cases) for (fs in scales) {
            val drawn = ArrayList<Pair<String, String>>()
            for ((cell, w, h) in cells4) {
                val ft = f11Four(c, zh, w, h, fs)!!
                if (ft.sub.cue >= 0) drawn.add("2x2 $cell" to ft.sub.text)
                ft.label?.let { if (f15CueThenDay(it.text, c.cues, sep, c.day)) drawn.add("2x2 $cell label" to it.text) }
            }
            for ((cell, w) in cells2) {
                val p = C.whenLine(c.cues, c.day, c.short, c.xshort, c.label, sep, (w - F15_SLACK - 62).toFloat(), 12f, 10f, f11W(fs))
                if (p.cue >= 0) drawn.add("2x1 $cell" to p.text)
            }
            for ((where, t) in drawn) {
                wl++; wText["$loc $name $fs $where"] = t
                val d = c.day
                if (d != null && t.contains(d)) { withDay++; if (t.startsWith(d + sep)) wFirst++ }
                if (f15CueThenDay(t, c.cues, sep, c.day)) wBad++
            }
        }
    }
    check("when-line: cue lines, 2x2 + 2x1, EN + zh 24 h + zh 12 h (f15_m1_counts.py: 344)", wl, 344)
    check("when-line: cue lines that name the ring's day (31)", withDay, 31)
    check("when-line: of those, the day first (31)", wFirst, 31)
    check("when-line: lines with a cue directly followed by the day", wBad, 0)
    check("2x1 en Samsung 1.0 skipped 6:00 AM", wText["en skip-6am 1.0 2x1 Samsung 2x1 est."], "Thu · Skips 6:00 AM")
    check("2x1 zh 24 h Samsung 1.0 skipped 06:00", wText["zh skip-6am 1.0 2x1 Samsung 2x1 est."], "週四·略過 06:00")
    check("2x1 zh 12 h Samsung 1.0 skipped 下午 10:00", wText["zh12 skip-10pm 1.0 2x1 Samsung 2x1 est."], "明天·略過下午 10:00")
    check("whenLine, room for all: day · cue · countdown", C.whenLine(listOf("Skips 10:00 PM"), "Tomorrow", "in 3${F11_NB}h", "in${F11_NB}3h",
        "Feed", " · ", 500f, 12f, 10f, f11W(1f)).text, "Tomorrow · Skips 10:00 PM · in 3${F11_NB}h")
    check("whenLine, dayless (snooze): cue · countdown", C.whenLine(listOf("Snoozed"), null, "in 8${F11_NB}m", "in${F11_NB}8m",
        "Feed", " · ", 500f, 12f, 10f, f11W(1f)).text, "Snoozed · in 8${F11_NB}m")
}

fun f15S1Tests() {
    group = "f15-s1"
    val zh = "values-zh-rTW"; val en = "values"
    check("w_paused zh: no word space", f7Str(zh, "strings_widget.xml", "w_paused"), "暫停至%s")
    check("edit_paused_title zh: no word space", f7Str(zh, "strings_edit.xml", "edit_paused_title"), "暫停至%1\$s")
    check("w_snoozed / w_snoozed_s zh", listOf(f7Str(zh, "strings_widget.xml", "w_snoozed"), f7Str(zh, "strings_widget.xml", "w_snoozed_s")),
        listOf("貪睡至%s", "貪睡至%s"))
    check("the same words on the card and in the toasts: main_paused / main_snoozed / main_paused_toast / edit_paused_toast",
        listOf(f7Str(zh, "strings.xml", "main_paused"), f7Str(zh, "strings.xml", "main_snoozed"), f7Str(zh, "strings.xml", "main_paused_toast"),
            f7Str(zh, "strings_edit.xml", "edit_paused_toast")), listOf("暫停至%1\$s", "貪睡至%1\$s", "已暫停至%1\$s", "已暫停至%1\$s"))
    check("EN unchanged", listOf(f7Str(en, "strings_widget.xml", "w_paused"), f7Str(en, "strings_edit.xml", "edit_paused_title"),
        f7Str(en, "strings_widget.xml", "w_snoozed"), f7Str(en, "strings_widget.xml", "w_snoozed_s"), f7Str(en, "strings.xml", "main_paused"),
        f7Str(en, "strings.xml", "main_snoozed")),
        listOf("Paused until %s", "Paused until %1\$s", "Snoozed until %s", "Snoozed · %s", "Paused until %1\$s", "Snoozed until %1\$s"))
    // a pause is a date (pausedUntil is a LocalDate: today / tomorrow / a date label / a short date) — it sits tight
    val wp = f7Str(zh, "strings_widget.xml", "w_paused") ?: "?"
    check("paused zh: 明天 / 今天 / 11月10日 / 11月10日 週二", listOf("明天", "今天", "11月10日", "11月10日 週二").map { String.format(wp, it) },
        listOf("暫停至明天", "暫停至今天", "暫停至11月10日", "暫停至11月10日 週二"))
    val et = f7Str(zh, "strings_edit.xml", "edit_paused_title") ?: "?"
    check("editor header zh: 暫停至11月10日 週二", String.format(et, "11月10日 週二"), "暫停至11月10日 週二")
    // a snooze is a time: through X02Fmt.obj, the one space only before a 24 h time's digits (the app's F7 rule)
    val ws = f7Str(zh, "strings_widget.xml", "w_snoozed") ?: "?"
    check("snoozed zh 12 h / 24 h", listOf(String.format(ws, X02Fmt.objText("上午 6:53", true)), String.format(ws, X02Fmt.objText("06:53", true))),
        listOf("貪睡至上午 6:53", "貪睡至 06:53"))
    check("the convention it follows: 明天下午 9:30 tight, 略過 22:00 spaced",
        listOf("明天" + X02Fmt.objText("下午 9:30", true), "略過" + X02Fmt.objText("22:00", true)), listOf("明天下午 9:30", "略過 22:00"))
    check("EN snoozed unchanged by obj", String.format(f7Str(en, "strings_widget.xml", "w_snoozed") ?: "?", X02Fmt.objText("6:53 AM", false)),
        "Snoozed until 6:53 AM")
    check("WidgetText: the snooze time goes through X02Fmt.obj",
        f15Src("widget/WidgetText.kt").contains("val t = X02Fmt.obj(ctx, Fmt.timeFull(ctx, n.at))"), true)
    check("AlarmCardBind: main_snoozed's time goes through X02Fmt.obj",
        f15Src("ui/main/AlarmCardBind.kt").contains("R.string.main_snoozed, X02Fmt.obj(ctx, Fmt.timeFull(ctx, snoozeRing.at, zone))"), true)
    val fam = listOf("strings.xml", "strings_widget.xml", "strings_edit.xml").flatMap { f ->
        Regex("<string name=\"([^\"]+)\">([^<]*)</string>").findAll(f7Res(zh, f)).map { it.groupValues[1] to it.groupValues[2] }.toList() }
    check("zh: no 「暫停至 %」 / 「貪睡至 %」 left", fam.filter { it.second.contains("暫停至 %") || it.second.contains("貪睡至 %") }.map { it.first },
        emptyList<String>())
}

fun f15N5Tests() {
    group = "f15-n5"
    val src = f15Src("widget/WidgetNext.kt")
    // 1.1 P11-2: skipNoteForms / ringCueForms are no longer private (WidgetPill reuses them), so match "fun …(" alone.
    val body = src.substringAfter("fun skipNoteForms(", "").substringBefore("fun ringCueForms(")
    check("skipNoteForms found", body.isNotEmpty(), true)
    check("skipNoteForms no longer builds 「已略過…」 / \"Skipped …\" (x02f7_skipped_t)", body.contains("x02f7_skipped_t"), false)
    val ret = body.lines().lastOrNull { it.trim().startsWith("return listOfNotNull(") }?.trim()
    check("the by-time forms start at x02a_skips_ring (the list's words)", ret?.startsWith("return listOfNotNull(ctx.getString(R.string.x02a_skips_ring, t)"), true)
    val users = java.io.File("app/src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }
        .filter { it.readText().contains("R.string.x02f7_skipped_t") }.map { it.name }.toList()
    check("no app code uses x02f7_skipped_t any more (kept as an unused string)", users, emptyList<String>())
    check("x02f7_skipped_t kept in EN and zh", listOf(f7Str("values", "strings_02f7.xml", "x02f7_skipped_t"),
        f7Str("values-zh-rTW", "strings_02f7.xml", "x02f7_skipped_t")), listOf("Skipped %1\$s", "已略過%1\$s"))
    // the first form as WidgetNext builds it (X02Fmt.obj on the shown time): the rows' / lists' / header's words
    val enR = f7Str("values", "strings_02a.xml", "x02a_skips_ring") ?: "?"; val zhR = f7Str("values-zh-rTW", "strings_02a.xml", "x02a_skips_ring") ?: "?"
    check("first form en / zh 24 h / zh 12 h", listOf(String.format(enR, X02Fmt.objText("10:00 PM", false)), String.format(zhR, X02Fmt.objText("22:00", true)),
        String.format(zhR, X02Fmt.objText("下午 10:00", true))), listOf("Skips 10:00 PM", "略過 22:00", "略過下午 10:00"))
}

fun f15N1Tests() {
    group = "f15-n1"
    val E = com.lulabs.wakelu.ui.edit.EditState
    val es = E.javaClass
    val kvC = com.lulabs.wakelu.ui.edit.EditState.Kv::class.java
    // a method handle, not Class.getMethods: listing EditState's methods would load android.os.Bundle (not on this
    // classpath); a handle resolves only restore(Kv) — and is null on a tree without F15 (the failing-first run)
    val rc = runCatching { Class.forName("com.lulabs.wakelu.ui.edit.EditState\$Restored") }.getOrNull()
    val m = rc?.let { r -> runCatching { java.lang.invoke.MethodHandles.publicLookup()
        .findVirtual(es, "restore", java.lang.invoke.MethodType.methodType(r, kvC)) }.getOrNull() }
    check("EditState.restore(Kv) exists", m != null, true)
    fun restore(kv: F13Kv): Any? = m?.let { runCatching { it.invokeWithArguments(E, kv) }.getOrNull() }
    fun prop(o: Any?, g: String): Any? = o?.let { runCatching { it.javaClass.getMethod(g).invoke(it) }.getOrNull() }
    fun konst(n: String): Any? = runCatching { es.getField(n).get(null) }.getOrNull()
    check("the saved-state keys (the activity's strings, now EditState's)", listOf("K_HAS", "K_PENDING_GROUP", "K_LABEL", "K_SKIP_TOUCHED",
        "K_LAST_SERIES").map { konst(it) }, listOf("edit_has", "edit_pending_group", "edit_label", "edit_skip_touched", "edit_last_series_"))
    val now = at(2026, 11, 9, 14, 0)
    val o = EditLogic.normalizeLoaded(f13Stored(now), now, Z, busy = false)
    val d = o.copy(label = "Night feed", hour = 23)
    fun bundle(): F13Kv {   // what onSaveInstanceState writes
        val kv = F13Kv(); kv.putBoolean("edit_has", true); E.put(kv, "o_", o); E.put(kv, "d_", d)
        kv.putString("edit_pending_group", "Work"); kv.putString("edit_label", "Night feed 2"); kv.putBoolean("edit_skip_touched", true)
        E.putSeries(kv, "edit_last_series_", Series(20, 3, Series.REPEAT)); return kv
    }
    val r = restore(bundle())
    check("good state: both alarms", listOf(prop(r, "getOriginal"), prop(r, "getDraft")), listOf(o, d))
    check("good state: the extras", listOf(prop(r, "getPendingGroup"), prop(r, "getLabel"), prop(r, "getSkipTouched"), prop(r, "getLastSeries")),
        listOf("Work", "Night feed 2", true, Series(20, 3, Series.REPEAT)))
    val noDraft = bundle().also { it.m.remove("d_uuid") }
    check("the draft can't be read (a key missing): nothing, no extras", restore(noDraft), null)
    val oldDraft = bundle().also { it.putInt("d_v", 1) }
    check("the draft from another build: nothing", restore(oldDraft), null)
    val noOrig = bundle().also { it.m.remove("o_label") }
    check("the as-opened alarm can't be read: nothing", restore(noOrig), null)
    val off = bundle().also { it.putBoolean("edit_has", false) }
    check("no saved state (edit_has false / missing): nothing", listOf(restore(off), restore(bundle().also { it.m.remove("edit_has") })), listOf(null, null))
    val bare = F13Kv().also { it.putBoolean("edit_has", true); E.put(it, "o_", o); E.put(it, "d_", d) }
    val rb = restore(bare)
    check("both alarms, no extras saved: no group, no label text, not touched, no series",
        listOf(prop(rb, "getDraft") == d, prop(rb, "getPendingGroup"), prop(rb, "getLabel"), prop(rb, "getSkipTouched"), prop(rb, "getLastSeries")),
        listOf(true, null, null, false, null))
    val src = f15Src("ui/EditAlarmActivity.kt")
    val oc = src.substringAfter("override fun onCreate(", "").substringBefore("private fun newAlarm(")
    check("onCreate restores through EditState.restore (all or nothing)", oc.contains("EditState.restore(it)"), true)
    check("onCreate no longer reads one alarm at a time", oc.contains("EditState.read(b, \"o_\")?.let") || oc.contains("EditState.read(b, \"d_\")?.let"), false)
    check("the remembered series only with a restored state", oc.contains("lastSeries = draft.series ?: r?.lastSeries ?: EditLogic.DEFAULT_SERIES"), true)
    check("onSaveInstanceState writes EditState's keys", src.contains("outState.putBoolean(EditState.K_HAS, true)") &&
        src.contains("EditState.writeSeries(outState, EditState.K_LAST_SERIES, lastSeries)"), true)
}

fun f15N2Tests() {
    group = "f15-n2"
    val ac = Alarm::class.java   // a method handle (see f15-n1): null on a tree without F15
    val m = runCatching { java.lang.invoke.MethodHandles.publicLookup()
        .findVirtual(EditLogic.javaClass, "keepIdentity", java.lang.invoke.MethodType.methodType(ac, ac, ac)) }.getOrNull()
    check("EditLogic.keepIdentity exists", m != null, true)
    fun keep(stored: Alarm?, a: Alarm): Alarm? = m?.let { runCatching { it.invokeWithArguments(EditLogic, stored, a) as Alarm }.getOrNull() }
    val now = at(2026, 11, 9, 14, 0)
    val s = f13Stored(now)
    val other = "00000000-0000-4000-8000-00000000f15d"
    val draft = s.copy(label = "Night feed", hour = 23, uuid = other, createdBy = "user")
    val k = keep(s, draft)
    check("existing alarm: the stored uuid", k?.uuid, s.uuid)
    check("existing alarm: the stored createdBy", k?.createdBy, s.createdBy)
    val names = f13Names(Alarm::class.java)
    check("existing alarm: every other field is the draft's", k?.let { kk -> names.indices.filter { f13Get(kk, it) != f13Get(draft, it) }.map { names[it] } },
        listOf("uuid", "createdBy"))
    check("existing alarm, identity as stored: the draft as it is", keep(s, s.copy(label = "x")), s.copy(label = "x"))
    val fresh = Alarm(id = 0, hour = 6, minute = 45)
    check("new alarm: unchanged, uuid \"\"", keep(null, fresh)?.let { it to it.uuid }, fresh to "")
    val stray = fresh.copy(uuid = other, createdBy = "app:com.example.timer")
    check("new alarm: unchanged whatever it carries", keep(null, stray), stray)
    // the editor's path: open the stored HOURLY alarm, recreate with a draft that carries another identity, Save
    val E = com.lulabs.wakelu.ui.edit.EditState
    val st = AlarmState(41, watermark = now - H)
    val d0 = StoreData(alarms = listOf(s), states = mapOf(41L to st))
    val orig = EditLogic.normalizeLoaded(s, now, Z, busy = false)
    val kv = F13Kv(); E.put(kv, "o_", orig); E.put(kv, "d_", orig.copy(label = "Night feed", uuid = other, createdBy = "user"))
    val o = E.get(kv, "o_")!!.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
    val dr = E.get(kv, "d_")!!.copy(skipOccurrence = s.skipOccurrence, skipRingAt = s.skipRingAt, pausedUntil = s.pausedUntil)
    val raw = EditLogic.dateForTimingEdit(o, dr, now, Z).copy(label = "Night feed", enabled = true)
    val toSave = keep(s, raw) ?: raw   // toSave(): EditLogic.keepIdentity(stored, x02Final(…)) — the unguarded alarm without F15
    val (a, s2) = X02Engine.edited(d0, s, toSave, st, now, Z)
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    val r = com.lulabs.wakelu.data.X02Stamp.stamp(d0, d0.withAlarm(a).withState(s2), now, "user", false)
    val saved = r.first.alarm(41)
    check("Save: the stored uuid kept", saved?.uuid, s.uuid)
    check("Save: the stored createdBy kept", saved?.createdBy, s.createdBy)
    check("Save: the user's label, updatedBy user", listOf(saved?.label, saved?.updatedBy), listOf("Night feed", "user"))
    // a new alarm: X02Stamp mints exactly one uuid at Save (the editor leaves it "")
    val nd = StoreData(nextId = 8)
    val na = (keep(null, fresh) ?: fresh).copy(id = 7)
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    val nr = com.lulabs.wakelu.data.X02Stamp.stamp(nd, nd.withAlarm(na), now, "user", false)
    check("new alarm: one uuid minted at Save, createdBy user", nr.first.alarm(7)?.let { it.uuid.length to it.createdBy }, 36 to "user")
    val ts = f15Src("ui/EditAlarmActivity.kt").substringAfter("internal fun toSave()", "").substringBefore("internal fun predict(")
    check("EditAlarmActivity.toSave wraps its alarm in EditLogic.keepIdentity(stored, …)", ts.contains("EditLogic.keepIdentity(stored,"), true)
}

fun f15N8Tests() {
    group = "f15-n8"
    // BackupActivity is an Activity (no pure core to call here): these read its code. The device check is in fix-F15.md.
    val src = f15Src("ui/x02/BackupActivity.kt")
    val body = src.substringAfter("private fun restore(mode: RestoreMode)", "").substringBefore("private fun show(")
    check("restore() found", body.isNotEmpty(), true)
    val iClear = body.indexOf("docUri = null"); val iThread = body.indexOf("Thread {")
    check("restore() forgets the picked file before its thread starts (a recreate then has no K_URI to re-read)",
        iClear >= 0 && iThread >= 0 && iClear < iThread, true)
    check("a failed restore puts it back (its preview stays restorable, also after a rotation — as before)",
        body.contains("if (rep == null) { docUri = uri;"), true)
    check("a done restore leaves it cleared", body.contains("doc = null; docUri = null"), true)
    check("K_URI is saved only while a file is picked", src.contains("docUri?.let { outState.putString(K_URI, it.toString()) }"), true)
}

/** F7's objText rule (before Z-1): one space before ANY argument that starts with an ASCII letter or digit. */
fun f15OldObj(s: String, zh: Boolean): String {
    val first = s.firstOrNull() ?: return s
    return if (zh && first.code < 0x80 && first.isLetterOrDigit()) " $s" else s
}

fun f15ZhObjTests() {
    group = "f15-zh-obj"
    val o = X02Fmt
    val zh = "values-zh-rTW"; val en = "values"
    // the QA case (emulator vc13, crops/zh-recent-daysoff-space.png): the date argument runs straight into Chinese
    check("zh date sits tight: 11月16日 週一", o.objText("11月16日 週一", true), "11月16日 週一")
    check("zh dates / counts that run into Chinese sit tight", listOf("11月26日", "11月9日 週一", "2027年1月1日 週五", "3天", "12月").map { o.objText(it, true) },
        listOf("11月26日", "11月9日 週一", "2027年1月1日 週五", "3天", "12月"))
    check("a date range sits tight", o.objText("11月16日 週一 至 11月20日 週五", true), "11月16日 週一 至 11月20日 週五")
    // times and Latin text keep their one space (F7 R6 S2 / S1: 「略過 22:00」, 「關閉 Gym」)
    check("24 h time keeps its space", o.objText("22:00", true), " 22:00")
    check("Latin text keeps its space", o.objText("Wi-Fi", true), " Wi-Fi")
    check("more times / Latin: one space", listOf("07:00", "6:45", "06:45 · 健身", "03:00 · 每天", "Gym", "QA13-A").map { o.objText(it, true) },
        listOf(" 07:00", " 6:45", " 06:45 · 健身", " 03:00 · 每天", " Gym", " QA13-A"))
    check("a number then a space / a decimal / a bare number: one space (unchanged)", listOf("3 小時", "1.5 小時", "22").map { o.objText(it, true) },
        listOf(" 3 小時", " 1.5 小時", " 22"))
    check("Chinese first: unchanged", listOf("上午 6:45 · 健身", "一個鬧鐘", "下午10點", "下午10:30", "感恩節").map { o.objText(it, true) },
        listOf("上午 6:45 · 健身", "一個鬧鐘", "下午10點", "下午10:30", "感恩節"))
    check("space not doubled / empty", listOf(o.objText(" 11月16日", true), o.objText(" 22:00", true), o.objText("", true)), listOf(" 11月16日", " 22:00", ""))
    check("EN (zh=false) unchanged", listOf("11月16日 週一", "22:00", "Wi-Fi", "Mon, Nov 16", "6:45 AM · Gym", "an alarm").map { o.objText(it, false) },
        listOf("11月16日 週一", "22:00", "Wi-Fi", "Mon, Nov 16", "6:45 AM · Gym", "an alarm"))
    // the full Recent changes lines (X02Fmt.daysOffWhat: x02f_log_do_add / _remove with obj(range [· note]) / obj(holiday))
    val add = f7Str(zh, "strings_02a.xml", "x02f_log_do_add")!!; val rem = f7Str(zh, "strings_02a.xml", "x02f_log_do_remove")!!
    val rng = f7Str(zh, "strings_02.xml", "x02_range")!!; val dot = f7Str(zh, "strings_02.xml", "x02_dot")!!
    check("days-off log line: 休假日：新增11月16日 週一", String.format(add, o.objText("11月16日 週一", true)), "休假日：新增11月16日 週一")
    check("days-off log lines: remove / range / note / next year / holiday", listOf(
        String.format(rem, o.objText("11月16日 週一", true)),
        String.format(add, o.objText(String.format(rng, "11月16日 週一", "11月20日 週五"), true)),
        String.format(add, o.objText(String.format(dot, "11月26日 週四", "家庭旅行"), true)),
        String.format(add, o.objText("2027年1月1日 週五", true)),
        String.format(add, o.objText(f7Str(zh, "strings_02.xml", "x02_hol_thanksgiving")!!, true))),
        listOf("休假日：移除11月16日 週一", "休假日：新增11月16日 週一 至 11月20日 週五", "休假日：新增11月26日 週四 · 家庭旅行",
            "休假日：新增2027年1月1日 週五", "休假日：新增感恩節"))
    check("EN days-off log line unchanged", String.format(f7Str(en, "strings_02a.xml", "x02f_log_do_add")!!, o.objText("Mon, Nov 16", false)),
        "Days off: added Mon, Nov 16")
    val fmt = f15Src("ui/x02/X02Fmt.kt")
    check("daysOffWhat still passes the date / holiday through obj (the path above)",
        fmt.contains("obj(ctx, if (note.isNotEmpty()) ctx.getString(R.string.x02_dot, r, note) else r)") &&
            fmt.contains("R.string.x02f_log_do_remove, obj(ctx, holidayName(ctx, d.key))"), true)
    // nothing that is right today changes: every other kind of argument the app passes through obj (X02Fmt.what /
    // request, AlarmCardBind main_snoozed, WidgetText w_snoozed / skipsRing / skipsRingCompact, WidgetNext skip note +
    // TalkBack time, WidgetRows TalkBack time) gives exactly F7's result
    val kept = listOf("06:45 · 健身", "06:45", "6:45", "21:30", "22:00", "上午 6:45 · 健身", "上午 6:45", "下午 9:30", "下午 10:00",
        "下午10點", "下午10:30", "一個鬧鐘", "03:00 · 每天", "上午 3:00 · 每天", "05:00 · QA13-H", "上午 5:00 · QA13-H", "Gym", "QA13-A")
    check("every non-date obj argument: same as F7's rule", kept.filter { o.objText(it, true) != f15OldObj(it, true) }, emptyList<String>())
    val hol = Regex("<string name=\"(x02_hol_[a-z_]+)\">([^<]*)</string>").findAll(f7Res(zh, "strings_02.xml")).map { it.groupValues[2] }.toList()
    check("zh holiday names (obj args): all unchanged", hol.size >= 12 && hol.all { o.objText(it, true) == it && f15OldObj(it, true) == it }, true)
    // the only change vs F7: a leading digit run that runs straight into Chinese
    val changed = (kept + hol + listOf("11月16日 週一", "2027年1月1日 週五", "3天", "3 小時", "1.5 小時", "22", "Wi-Fi"))
        .filter { o.objText(it, true) != f15OldObj(it, true) }
    check("vs F7 only digit-then-Chinese arguments change", changed, listOf("11月16日 週一", "2027年1月1日 週五", "3天"))
}

// ---------------------------------------------------------------- 0.2.0 fix lane F16
// f16-s2 (emulator QA vc13 S-2): the confirm card only ever lists requests Allow can still carry out. A card left in the
// background past a request's 10 minutes kept that dead request — as its headline, with its "Asked at" — when a new
// request merged in, and Allow said "Done 2 of 3 — … the request expired". Now a merge and every re-check drop the
// requests that ran out (ConfirmMerge.afterMerge / afterRecheck), a rebuilt card re-arms Allow like a merge and says why
// (note / noteText: both F8 lines when a merge also dropped one), the headline / "Asked at" = the first request left,
// the saved tokens = the card's, and the screen looks again after the FIRST request runs out (ConfirmMerge.recheckIn).
// The F16 rules are reached by reflection and the screen's steps are replayed (onNewIntent: plan -> merged ->
// afterMerge; re-check: afterRecheck), so this group compiles on a tree without the fix and FAILS there for the reason
// S-2 shows (F8's merge keeps the dead request, F6's re-check keeps a partly expired list). F16 replaces F6/F8's "one that
// ran out meanwhile stays listed"; ConfirmMerge.plan / merged themselves are unchanged (f8-merge as is).
fun f16S2Tests() {
    group = "f16-s2"
    val M = com.lulabs.wakelu.ui.x02.ConfirmMerge
    val L = LinkFeedback
    val G = ConfirmGate
    val TTL = 10 * MIN
    check("requests wait 10 min (X02Repo.APPROVAL_TTL_MS)", com.lulabs.wakelu.data.X02Repo.APPROVAL_TTL_MS, TTL)
    val mc = M.javaClass
    fun fn(name: String): java.lang.reflect.Method? = mc.methods.firstOrNull { it.name == name }
    val afterMergeF = fn("afterMerge"); val afterRecheckF = fn("afterRecheck"); val recheckInF = fn("recheckIn")
    val noteF = fn("note"); val noteTextF = fn("noteText")
    check("F16 rules present (afterMerge, afterRecheck, recheckIn, note, noteText)",
        listOf(afterMergeF, afterRecheckF, recheckInF, noteF, noteTextF).map { it != null }, List(5) { true })
    data class Rq(val token: String, val createdAt: Long)
    data class Scr(val show: String, val tokens: List<String>, val items: List<Any?>, val note: String)
    fun scr(c: Any?): Scr {
        val k = c!!.javaClass
        return Scr(k.getMethod("getShow").invoke(c).toString(), (k.getMethod("getTokens").invoke(c) as List<*>).map { it as String },
            (k.getMethod("getItems").invoke(c) as List<*>).toList(), k.getMethod("getNote").invoke(c).toString())
    }
    fun live(r: Rq, now: Long) = now - r.createdAt <= TTL && now >= r.createdAt - MIN   // X02Repo.pendingRequest
    val KEEP = com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.KEEP
    val MERGE = com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.MERGE
    // the screen's onNewIntent (not answered yet): plan -> merged -> F16 afterMerge; without F16 (F8) the merged card as is
    fun mergeStep(oldT: List<String>, oldI: List<Rq>, expiredCard: Boolean, incoming: List<String>, repo: Map<String, Rq>, now: Long): Scr {
        fun waitingNow(tk: String) = repo[tk]?.let { live(it, now) } == true
        val plan = M.plan(false, expiredCard, oldT, incoming)
        if (plan.act != MERGE) return Scr("SAME", oldT, oldI, "NONE")
        val fresh = plan.added.map { tk -> tk to (if (waitingNow(tk)) repo[tk] else null) }
        val m = M.merged(plan, oldT, oldI, fresh)
        val waiting = oldT.filter { waitingNow(it) }.toSet() + fresh.filter { it.second != null }.map { it.first }
        if (afterMergeF != null) return scr(afterMergeF.invoke(M, m, oldT, waiting))
        return if (!m.changed) Scr("SAME", oldT, oldI, "NONE")
            else Scr("REBUILD", m.tokens, m.items, if (m.earlierExpired) "EXPIRED" else "ADDED")
    }
    // the screen's re-check (resume, window focus, the timer): F16 afterRecheck; without F16 (F6) expired card or as is
    fun recheckStep(ts: List<String>, items: List<Rq>, repo: Map<String, Rq>, now: Long): Scr {
        val waiting = ts.filter { tk -> repo[tk]?.let { live(it, now) } == true }.toSet()
        if (afterRecheckF != null) return scr(afterRecheckF.invoke(M, ts, items, waiting))
        return Scr(if (items.isNotEmpty() && L.allExpired(items.size, waiting.size)) "EXPIRED" else "SAME", ts, items, "NONE")
    }
    fun lookIn(cs: List<Long>, now: Long): Long =
        if (recheckInF != null) recheckInF.invoke(M, cs, now, TTL) as Long else L.recheckIn(cs, now, TTL)
    fun first(s: Scr): Rq? = s.items.firstOrNull() as? Rq
    fun utc(s: String) = Instant.parse(s).toEpochMilli()
    val hm = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)
    fun asked(r: Rq?) = r?.let { Instant.ofEpochMilli(it.createdAt).atZone(Z).format(hm) }

    // ---- the S-2 replay (QA-EMU-vc13, emu13/87, 90, 91): QA-F6b sat in the background, QA-F6c / QA-F6d merged in
    val b6 = Rq("f6b", utc("2026-11-09T11:32:56Z")); val c6 = Rq("f6c", utc("2026-11-09T11:44:53Z")); val d6 = Rq("f6d", utc("2026-11-09T11:45:57Z"))
    val repo6 = listOf(b6, c6, d6).associateBy { it.token }
    check("S-2 11:44:53Z: QA-F6b (asked 11:32:56Z) had run out in the background", live(b6, c6.createdAt), false)
    val s1 = mergeStep(listOf("f6b"), listOf(b6), false, listOf("f6c"), repo6, c6.createdAt)
    check("S-2: the card lists only QA-F6c (was QA-F6b + \"Also: add 7:55 AM · QA-F6c\")", s1.tokens, listOf("f6c"))
    check("S-2: the card is rebuilt (Allow re-armed)", s1.show, "REBUILD")
    check("S-2: the note says both (an earlier request expired + a new one was added)", s1.note, "EXPIRED_ADDED")
    check("S-2: headline = QA-F6c, the first request left", first(s1)?.token, "f6c")
    check("S-2: \"Asked at 3:44 AM\" (was 3:32 AM, the dead request's)", asked(first(s1)), "3:44 AM")
    check("S-2: saved tokens = exactly the card's (no QA-F6b)", listOf(s1.tokens, s1.tokens.contains("f6b")), listOf(s1.items.map { (it as Rq).token }, false))
    val s2 = mergeStep(s1.tokens, s1.items.map { it as Rq }, false, listOf("f6d"), repo6, d6.createdAt)
    check("S-2 third link QA-F6d: card = QA-F6c + Also QA-F6d, F8's added note", listOf(s2.show, s2.tokens, s2.note), listOf("REBUILD", listOf("f6c", "f6d"), "ADDED"))
    check("S-2 third link: still headed by QA-F6c, \"Asked at 3:44 AM\"", listOf(first(s2)?.token, asked(first(s2))), listOf("f6c", "3:44 AM"))
    val allowAt = utc("2026-11-09T11:46:06Z")
    val ok = ApplyResult(ApplyStatus.APPLIED, "")
    val ans = L.afterAnswer(true, s2.tokens.map { tk -> if (repo6[tk]?.let { live(it, allowAt) } == true) ok else null })
    check("S-2 Allow 11:46:06Z answers the card: quiet close, 2 of 2 (was \"Done 2 of 3 — … the request expired\")",
        listOf(ans.told, ans.done, ans.asked), listOf(LinkFeedback.Told.QUIET, 2, 2))
    check("S-2: a recreated screen lists the same card (saved tokens + the intent's dead QA-F6b, which onCreate drops)",
        M.mergeTokens(M.tokensOf(s2.tokens, null), listOf("f6b")).filter { tk -> repo6[tk]?.let { live(it, allowAt) } == true }, listOf("f6c", "f6d"))

    // ---- merges
    val now = utc("2026-11-09T12:00:00Z")
    fun rq(tk: String, minsAgo: Int) = Rq(tk, now - minsAgo * MIN)
    fun repoOf(vararg r: Rq) = r.associateBy { it.token }
    val a5 = rq("a", 5); val b4 = rq("b", 4); val c1 = rq("c", 1); val d0 = rq("d", 0)
    val aDead = rq("a", 11); val bDead = rq("b", 12); val cDead = rq("c", 15)
    val keep = mergeStep(listOf("a", "b"), listOf(a5, b4), false, listOf("c"), repoOf(a5, b4, c1), now)
    check("merge, all old still waiting: F8 unchanged (old first, new appended, added note)",
        listOf(keep.show, keep.tokens, keep.items, keep.note), listOf("REBUILD", listOf("a", "b", "c"), listOf(a5, b4, c1), "ADDED"))
    check("merge, all old still waiting: the headline stays the first old request", first(keep), a5)
    check("merge, all old waiting, the new one not waiting: the card stays (no rebuild)",
        mergeStep(listOf("a", "b"), listOf(a5, b4), false, listOf("c"), repoOf(a5, b4, cDead), now).show, "SAME")
    check("merge, a repeat of a request on the card: the card stays",
        mergeStep(listOf("a", "b"), listOf(a5, b4), false, listOf("b"), repoOf(a5, b4), now).show, "SAME")
    val part = mergeStep(listOf("a", "b"), listOf(aDead, b4), false, listOf("c"), repoOf(aDead, b4, c1), now)
    check("merge, the first old one ran out: it leaves, the rest keep their order, both notes",
        listOf(part.show, part.tokens, part.note), listOf("REBUILD", listOf("b", "c"), "EXPIRED_ADDED"))
    check("merge, the first old one ran out: headline + Asked at = b's (the first left)", listOf(first(part)?.token, first(part)?.createdAt), listOf("b", b4.createdAt))
    val two = mergeStep(listOf("a", "b"), listOf(aDead, bDead), false, listOf("c", "d"), repoOf(aDead, bDead, c1, d0), now)
    check("merge, every old one ran out + two new: only the new two, in their order", listOf(two.tokens, two.note), listOf(listOf("c", "d"), "EXPIRED_ADDED"))
    val none = mergeStep(listOf("a", "b"), listOf(aDead, b4), false, listOf("c"), repoOf(aDead, b4, cDead), now)
    check("merge, the new one not waiting but an old one ran out: that one still leaves (expired note)",
        listOf(none.show, none.tokens, none.note), listOf("REBUILD", listOf("b"), "EXPIRED"))
    check("merge, nothing on the card or in the link still waiting: the expired card",
        mergeStep(listOf("a"), listOf(aDead), false, listOf("c"), repoOf(aDead, cDead), now).show, "EXPIRED")
    val exp = mergeStep(listOf("a", "b"), emptyList(), true, listOf("c"), repoOf(aDead, bDead, c1), now)
    check("expired card + a new request: only the new one; note = both (F8 said only 'expired'; F16: a new one joined too)",
        listOf(exp.show, exp.tokens, exp.note), listOf("REBUILD", listOf("c"), "EXPIRED_ADDED"))
    check("expired card + a dead new request: the expired card stays",
        mergeStep(listOf("a"), emptyList(), true, listOf("c"), repoOf(aDead, cDead), now).show, "SAME")

    // ---- re-checks
    val rc = recheckStep(listOf("a", "b", "c"), listOf(aDead, b4, c1), repoOf(aDead, b4, c1), now)
    check("re-check, partly expired: the dead one leaves, rebuilt with the expired note",
        listOf(rc.show, rc.tokens, rc.note), listOf("REBUILD", listOf("b", "c"), "EXPIRED"))
    check("re-check, partly expired: headline + Asked at = b's", listOf(first(rc)?.token, first(rc)?.createdAt), listOf("b", b4.createdAt))
    check("re-check, partly expired: saved tokens = exactly the card's", rc.tokens, rc.items.map { (it as Rq).token })
    check("re-check, a middle one ran out: a, c in order (headline a stays)",
        recheckStep(listOf("a", "b", "c"), listOf(a5, bDead, c1), repoOf(a5, bDead, c1), now).tokens, listOf("a", "c"))
    check("re-check, the request lost with the app (unknown token): it leaves",
        recheckStep(listOf("x", "b"), listOf(rq("x", 1), b4), repoOf(b4), now).tokens, listOf("b"))
    check("re-check, all still waiting: the card stays (no rebuild, no re-arm)",
        recheckStep(listOf("a", "b"), listOf(a5, b4), repoOf(a5, b4), now).show, "SAME")
    check("re-check, everything expired: the expired card",
        recheckStep(listOf("a", "b"), listOf(aDead, bDead), repoOf(aDead, bDead), now).show, "EXPIRED")
    check("re-check on the expired card (nothing listed): it stays",
        recheckStep(listOf("a"), emptyList(), repoOf(aDead), now).show, "SAME")

    // ---- Allow re-armed on every rebuild exactly like a merge: the screen's swap() = ConfirmMerge.rearm + MERGE_DELAY_MS
    // (wiring witnessed below); the card it replaces had been armed long ago (focus 9 min before the swap)
    val swapAt = 900_000L; val oldFocus = swapAt - 9 * MIN
    fun armedAfter(s: Scr, at: Long): Boolean =
        if (s.show == "REBUILD") G.armed(M.rearm(true, swapAt), at, M.MERGE_DELAY_MS) else G.armed(oldFocus, at, G.DELAY_MS)
    check("re-check rebuild: a tap 3 ms after it (aimed at the old card) is not armed", armedAfter(rc, swapAt + 3), false)
    check("re-check rebuild: 999 ms after: not armed; 1000 ms: armed", listOf(armedAfter(rc, swapAt + 999), armedAfter(rc, swapAt + 1000)), listOf(false, true))
    check("S-2 merge rebuild: a tap 500 ms after it is not armed", armedAfter(s1, swapAt + 500), false)
    check("no change: Allow stays armed (a focus re-check doesn't re-arm an unchanged card)",
        armedAfter(recheckStep(listOf("a"), listOf(a5), repoOf(a5), now), swapAt + 3), true)

    // ---- the note (real strings_02f8 lines, reused: no new string)
    fun str(dir: String, name: String): String? = Regex("<string name=\"$name\">([^<]*)</string>")
        .find(java.io.File("app/src/main/res/$dir/strings_02f8.xml").readText())?.groupValues?.get(1)
    val enA = str("values", "x02f8_added"); val enE = str("values", "x02f8_earlier_expired")
    val zhA = str("values-zh-rTW", "x02f8_added"); val zhE = str("values-zh-rTW", "x02f8_earlier_expired")
    val noteCls = try { Class.forName("com.lulabs.wakelu.ui.x02.ConfirmMerge\$Note") } catch (e: Throwable) { null }
    fun noteText(n: String, a: String?, e: String?): String? {
        val k = noteCls?.enumConstants?.firstOrNull { it.toString() == n } ?: return "(no ConfirmMerge.Note.$n)"
        return noteTextF?.invoke(M, k, a, e) as String?
    }
    check("note text, both: the 'expired' line, then the 'added' line (EN)", noteText("EXPIRED_ADDED", enA, enE),
        "An earlier request expired — nothing changed.\nA new request was added — check them all before you allow.")
    check("note text, both (zh)", noteText("EXPIRED_ADDED", zhA, zhE), "先前的要求已過期，沒有任何變更。\n有新的要求加入，允許前請先確認所有要求。")
    check("note text: added / expired / none", listOf(noteText("ADDED", enA, enE), noteText("EXPIRED", enA, enE), noteText("NONE", enA, enE)),
        listOf(enA, enE, null))
    fun noteOf(dropped: Boolean, added: Boolean) = noteF?.invoke(M, dropped, added)?.toString()
    check("note rule (dropped, added): both / dropped / added / neither",
        listOf(noteOf(true, true), noteOf(true, false), noteOf(false, true), noteOf(false, false)), listOf("EXPIRED_ADDED", "EXPIRED", "ADDED", "NONE"))

    // ---- the look-again timer: just after the FIRST request on the card runs out
    check("look again when the first runs out (9 and 4 min ago -> in 1 min 0.5 s)", lookIn(listOf(now - 9 * MIN, now - 4 * MIN), now), MIN + 500)
    check("the S-2 card after QA-F6d: looks again at QA-F6c's end", lookIn(listOf(c6.createdAt, d6.createdAt), d6.createdAt), c6.createdAt + TTL + 500 - d6.createdAt)
    check("one request: as F6 (just after it runs out)", lookIn(listOf(now - 5 * MIN), now), 5 * MIN + 500)
    check("none / already past / from the future: F6's bounds",
        listOf(lookIn(emptyList(), now), lookIn(listOf(now - 11 * MIN), now), lookIn(listOf(now + 5 * MIN), now)), listOf(500L, 500L, TTL + 60_500L))
    var card = listOf(rq("p", 9), rq("q", 6), rq("r", 2)); var tNow = now; var worst = 0L; var looks = 0
    val repoT = card.associateBy { it.token }
    while (card.isNotEmpty() && looks < 10) {
        val next = tNow + lookIn(card.map { it.createdAt }, tNow)
        worst = maxOf(worst, card.maxOf { next - (it.createdAt + TTL) })
        tNow = next; looks++
        val s = recheckStep(card.map { it.token }, card, repoT, tNow)
        card = if (s.show == "EXPIRED") emptyList() else s.items.map { it as Rq }
    }
    check("card in front, timer only: a listed request is dead at most 0.5 s before it leaves; 3 looks", listOf(worst <= 500L, looks), listOf(true, 3))

    // ---- random sweep: merges (with the re-check every new intent is followed by) and re-checks
    val rnd = Random(16)
    val pool = listOf("a", "b", "c", "d", "e", "f")
    var deadListed = 0; var lostLive = 0; var order = 0; var align = 0; var noteBad = 0; var showBad = 0; var n = 0
    repeat(4000) {
        n++
        val expiredCard = rnd.nextInt(5) == 0
        val oldT = pool.shuffled(rnd).take(rnd.nextInt(1, 4))
        val repoR = pool.associateWith { tk -> Rq(tk, now - (if (expiredCard && tk in oldT) 11 + rnd.nextInt(0, 5) else rnd.nextInt(0, 15)) * MIN) }
        fun w(tk: String) = live(repoR.getValue(tk), now)
        val oldI = if (expiredCard) emptyList() else oldT.map { repoR.getValue(it) }
        val doMerge = rnd.nextBoolean()
        val inc = List(rnd.nextInt(0, 4)) { pool[rnd.nextInt(pool.size)] }
        val keepAct = doMerge && M.plan(false, expiredCard, oldT, inc).act == KEEP
        val s = if (!doMerge || keepAct) recheckStep(oldT, oldI, repoR, now) else mergeStep(oldT, oldI, expiredCard, inc, repoR, now)
        val newLive = if (doMerge) M.added(oldT, inc).filter { w(it) } else emptyList()
        val oldLive = if (expiredCard) emptyList() else oldT.filter { w(it) }
        val expect = oldLive + newLive
        when (s.show) {
            "REBUILD" -> {
                if (s.tokens.any { !w(it) }) deadListed++
                if (s.tokens != expect) { if (expect.any { it !in s.tokens }) lostLive++ else order++ }
                if (s.tokens != s.items.map { (it as Rq).token }) align++
                val dropped = oldT.any { it !in s.tokens }; val added = s.tokens.any { it !in oldT }
                val want = when { dropped && added -> "EXPIRED_ADDED"; dropped -> "EXPIRED"; added -> "ADDED"; else -> "NONE" }
                if (s.note != want) noteBad++
                if (!expiredCard && expect == oldT) showBad++
            }
            "EXPIRED" -> if (expiredCard || expect.isNotEmpty()) showBad++
            else -> if (expiredCard) { if (newLive.isNotEmpty()) showBad++ }
                else if (expect != oldT) { if (oldT.any { !w(it) }) deadListed++ else showBad++ }
        }
    }
    check("sweep ($n): dead listed / live lost / order / misaligned / note / show",
        listOf(deadListed, lostLive, order, align, noteBad, showBad), listOf(0, 0, 0, 0, 0, 0))

    // ---- source witnesses: the wiring in DeepLinkConfirmActivity
    val src = java.io.File("app/src/main/java/com/lulabs/wakelu/ui/x02/DeepLinkConfirmActivity.kt").readText()
    fun part(from: String): String {
        val i = src.indexOf(from); if (i < 0) return ""
        val j = src.indexOf("\n    }\n", i)
        return src.substring(i, if (j < 0) src.length else j)
    }
    fun inOrder(body: String, vararg keys: String) = keys.map { body.indexOf(it) }.let { ix -> ix.all { it >= 0 } && ix.zipWithNext().all { (x, y) -> x < y } }
    val onNew = part("override fun onNewIntent("); val swapB = part("private fun swap("); val recheckB = part("private fun recheck(")
    val buildB = part("private fun build("); val decideB = part("private fun decide(")
    check("onNewIntent: plan -> merged -> afterMerge -> swap (old requests that ran out leave in the same step)",
        inOrder(onNew, "ConfirmMerge.plan(", "ConfirmMerge.merged(", "ConfirmMerge.afterMerge(", "swap(c)"), true)
    check("onNewIntent: nothing left waiting -> the expired card", onNew.contains("ConfirmMerge.Show.EXPIRED -> { showExpired(); return }"), true)
    check("re-check: afterRecheck -> expired card / rebuild (swap), then the timer from ConfirmMerge.recheckIn",
        inOrder(recheckB, "ConfirmMerge.afterRecheck(", "showExpired()", "swap(c)", "ConfirmMerge.recheckIn("), true)
    check("re-check: F6's keep-the-card timer (LinkFeedback.recheckIn of the last) is gone", recheckB.contains("LinkFeedback.recheckIn("), false)
    check("swap: the card's list = the rule's, then Allow re-armed like a merge, then the rebuild",
        inOrder(swapB, "tokens = c.tokens", "pendings = c.items", "ConfirmMerge.rearm(", "armDelay = ConfirmMerge.MERGE_DELAY_MS",
            "allowBlocked = true", "setContentView(build(pendings"), true)
    check("swap: the note from ConfirmMerge.noteText with both F8 lines",
        swapB.contains("ConfirmMerge.noteText(c.note, getString(R.string.x02f8_added), getString(R.string.x02f8_earlier_expired))"), true)
    check("saved state = the card's tokens", src.contains("outState.putStringArrayList(STATE_TOKENS, ArrayList(tokens))"), true)
    check("headline + Asked at = the first request on the card", inOrder(buildB, "val p = list.first()", "x02_dl_asked, Fmt.timeFull(c, p.createdAt"), true)
    check("Allow answers only the card's tokens (unchanged)", decideB.contains("for (t in tokens) results.add("), true)
}

fun main() {
    countdownTests()
    oneOffTests()
    listTests()
    setAlarmTests()
    editBusyTests()
    groupOffTests()
    busyIdsTests()
    widgetFitTests()
    confirmGateTests()
    daysOffLogTests()
    f2EditRulesTests()
    f3RulesTests()
    f4LinksTests()
    f5ShownTests()
    f5ZhTitleTests()
    f6AnswerTests()
    f6DstTests()
    f7WidgetTests()
    f7ZhSpaceTests()
    f7StringsTests()
    f8MergeTests()
    ezZoneHopTests()
    f11Present()
    f11NextFitTests()
    f11DescTests()
    f11HeaderTests()
    f13EditStateTests()
    f13SaveRestoreTests()
    f13DirtyTests()
    f13MiniTests()
    f13DescTests()
    f15M1Tests()
    f15S1Tests()
    f15N5Tests()
    f15N1Tests()
    f15N2Tests()
    f15N8Tests()
    f15ZhObjTests()
    f16S2Tests()
    f17WidgetTests()
    f17ZhTests()
    f18UpdTests()
    f18NextTests()
    f18CueTests()
    f19PayloadTests()
    f20ClockTests()
    f21InsetsTests()
    fx1RidTests()
    fx1FitTests()
    fx1RecentsTests()
    fxcLinkTests()
    fxwTests()
    int10Tests()
    fxuM1Tests()
    fxuM2Tests()
    fxuS1Tests()
    fxuS2Tests()
    fxuNitTests()
    fxxTests()
    fxyTests()
    p11PillTests()
    v111SwitchIdTests()
    println("APP2 TEST groups: " + counts.entries.joinToString(", ") { "${it.key}=${it.value}" })
    println("APP2 TEST: $passes passed, $fails failed")
    if (fails > 0) kotlin.system.exitProcess(1)
}

// ---- 0.2.0 fix lane F17 (QA-EMU-vc13 font 1.3 widget cuts + the zh word-space sweep) ----------------------------------
// New app functions are reached through method handles (never reflection listing: android.os.Bundle overloads), so
// both groups also compile and run on a tree without F17 — the failing-first run.
fun f17Handle(owner: Class<*>, name: String, ret: Class<*>, vararg args: Class<*>): java.lang.invoke.MethodHandle? =
    runCatching { java.lang.invoke.MethodHandles.publicLookup().findVirtual(owner, name, java.lang.invoke.MethodType.methodType(ret, args)) }.getOrNull()

// Every widget source file whose views go into RemoteViews (WidgetConfigUi.kt is an Activity: View.setTextSize).
fun f17WidgetSources(): Map<String, String> =
    (java.io.File("app/src/main/java/com/lulabs/wakelu/widget").listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".kt") && it.name != "WidgetConfigUi.kt" }.sortedBy { it.name }
        .associate { it.name to it.readText() }

// Pixel-emulator cells MEASURED from QA-EMU-vc13's node dumps (px / density 2.0: the 48 dp switch is 96 px, 320 dpi):
// Alarms 2x2 124 x 138 dp, 4x2 260 x 138; HyperOS / Samsung = the F11 / F13 estimates; the narrowest Alarms 2x2 = the
// provider's minResizeWidth (110 dp). The app builds each reported size WidgetHost.SLACK (2 dp) smaller.
val F17_CELLS2 = listOf("Pixel emu 2x2 (meas.)" to 124, "HyperOS 2x2 est." to 135, "Samsung 2x2 est." to 180, "narrowest Alarms 2x2" to 110)
val F17_SCALES = listOf(1.0f, 1.15f, 1.3f, 1.5f, 1.8f, 2.0f)

fun f17WidgetTests() {
    group = "f17-w"
    // (1) the root cause of bugs 1-5: sizes set in SP are re-resolved by the LAUNCHER at its newer font scale while
    // this app's process still has the old one (vc13: redrawn 111 s after the 1.15 -> 1.3 change), so a plan fitted
    // at 1.15 was drawn at 1.3. F17: every widget text size goes through WidgetFit.size (DIP, the measured size).
    val src = f17WidgetSources()
    val spSizes = src.flatMap { (n, s) -> Regex("""setTextViewTextSize\([^)]*COMPLEX_UNIT_SP""").findAll(s).map { n }.toList() }
    check("no widget text size set in SP (RemoteViews files; MRG-F15: 11 calls)", spSizes, emptyList<String>())
    val fit = src["WidgetFit.kt"] ?: ""
    check("WidgetFit.size sets the measured size in DIP", fit.contains("rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp(ctx, sp))"), true)
    check("WidgetFit.size is the only setTextViewTextSize", src.filter { (n, s) -> n != "WidgetFit.kt" && s.contains("setTextViewTextSize") }.keys.toList(), emptyList<String>())
    val sized = src.values.sumOf { Regex("""WidgetFit\.size\(""").findAll(it).count() }
    check("WidgetFit.size used at >= 26 sites (head, +N, Skip/Undo, rows, letters, groups, mini, Next, Clock, empties)", sized >= 26, true)
    // every text view the widget layouts define is sized in code (else its XML sp size would still follow the launcher)
    val rows = src["WidgetRows.kt"] ?: ""
    val ids = listOf("w_head", "w_more_n", "w_empty_hint", "w_list_empty", "w_c_time", "w_c_date", "w_n_sub", "w_n_time", "w_n_ampm",
        "w_n_title", "w_n_label", "w_empty", "w_row_state", "w_grp_title", "w_grp_name", "w_grp_sum", "w_mini_sub")
    check("each of these text views is sized through WidgetFit.size", ids.filter { id -> src.values.none { it.contains("WidgetFit.size(ctx, rv, R.id.$id") } },
        emptyList<String>())
    check("row lines / letters / times / AM-PM sized through WidgetFit.size (LINE1_IDS, LINE2_IDS, DAY_IDS, putTime)",
        listOf("for (i in LINE1_IDS) WidgetFit.size(ctx, rv, i, LINE1_SP)", "for (i in LINE2_IDS) WidgetFit.size(ctx, rv, i, LINE2_SP)",
            "WidgetFit.size(ctx, rv, id, LETTER_SP)", "WidgetFit.size(ctx, rv, time, timeSp)", "WidgetFit.size(ctx, rv, on, markSp)")
            .filter { !rows.contains(it) }, emptyList<String>())
    check("1.0 QX3-R S2: day letters only for an alarm that is on (off rows show the days in words, as see-through cards do)",
        rows.contains("var letters = spec.letters && WidgetText.letters(v) && !ink.see && on"), true)

    // (2) bug 1 / P2: a state is drawn whole in one of its forms or not at all (MRG-F15: the narrowest, ellipsized).
    val ww = WidgetRules::class.java
    val first = f17Handle(ww, "firstWhole", Int::class.javaObjectType, List::class.java, Float::class.javaPrimitiveType!!)
    check("WidgetRules.firstWhole exists", first != null, true)
    fun fw(widths: List<Float>, room: Float): Int? =
        if (first == null) -9 else runCatching { first.invokeWithArguments(WidgetRules, widths, room) as Int? }.getOrElse { -9 }
    // the measured Pixel 4x2 row "8:00 AM · Skips 5:00 AM" (dp = px / 2): text room 184 (258 built - 22 - 48 - 4) - the time
    // (1.15: 44 + 3 + 21; 1.3: 47.5 + 3 + 23.5) - 8; "Skips 5:00 AM" 82.5 dp at 1.0, "Skips 5 AM" 53.5 dp at 11 sp (13 sp: x13/11)
    // 1.1 lane WA (WIDGET_DESIGN_1.1 e.0 / e.3): the card's end padding 6 -> 10 (M_PAD_H 26: room 258 - 26 - 48 - 4 = 180) and
    // the time 22 -> 24 sp with a 500 AM/PM: the measured 22 sp digits scaled x24/22 (1.15: 48; 1.3: 51.8) + 3 + the marker
    // +3 % for the medium face (1.15: 21.6; 1.3: 24.2) — the same two answers: full at 1.15, compact at 1.3
    val full = 82.5f; val compact = 53.5f * 13f / 11f
    check("Pixel 4x2 @1.15: the full form (1.1: room 99.4, needs 94.9)", fw(listOf(full * 1.15f, compact * 1.15f), 180f - 72.6f - 8f), 0)
    check("Pixel 4x2 @1.3: the compact form \"Skips 5 AM\" (1.1: room 93, full 107.3, compact 82.2)", fw(listOf(full * 1.3f, compact * 1.3f), 180f - 79f - 8f), 1)
    check("no form fits: no state (null), never the narrowest ellipsized", fw(listOf(full * 1.3f, compact * 1.3f), 80f), null)
    check("no forms: no state", fw(emptyList(), 100f), null)
    check("fitState uses that rule", rows.contains("WidgetRules.firstWhole(forms.map { WidgetFit.width(ctx, it, sp) }, roomDp)?.let { forms[it] }"), true)

    // (3) bug 5: a clock time with its AM/PM is never cut by the 2x2's switch slot.
    val cs = f17Handle(ww, "compactSwitch", Boolean::class.javaPrimitiveType!!, List::class.java, Float::class.javaPrimitiveType!!)
    check("WidgetRules.compactSwitch exists", cs != null, true)
    fun sw(t: List<Float>, tw: Float): Boolean? = cs?.let { runCatching { it.invokeWithArguments(WidgetRules, t, tw) as Boolean }.getOrNull() }
    // each row's time at the 10 sp floor: digits + 3 dp + AM/PM (lane W2's Noto table, conservative vs Roboto)
    fun t10(zh: Boolean, fs: Float): List<Float> {
        val w = f11W(fs)
        val r = if (zh) listOf("8:00" to "上午", "11:30" to "下午", "6:18" to "上午") else listOf("8:00" to "AM", "11:30" to "PM", "6:18" to "AM")
        return r.map { (d, m) -> w(d, 10f) + 3f + w(m, 10f) }
    }
    val want = mapOf(
        "en Pixel emu 2x2 (meas.)" to listOf(true, true, true, false, false, false),
        "en HyperOS 2x2 est." to listOf(true, true, true, true, false, false),
        "en Samsung 2x2 est." to listOf(true, true, true, true, true, true),
        "en narrowest Alarms 2x2" to listOf(true, false, false, false, false, false),
        "zh Pixel emu 2x2 (meas.)" to listOf(true, true, false, false, false, false),
        "zh HyperOS 2x2 est." to listOf(true, true, true, false, false, false),
        "zh Samsung 2x2 est." to listOf(true, true, true, true, true, true),
        "zh narrowest Alarms 2x2" to listOf(false, false, false, false, false, false))
    var overSlot = 0; var overFull = 0; val overFullAt = ArrayList<String>()
    for (zh in listOf(false, true)) for ((cell, w) in F17_CELLS2) {
        val tw = (w - F15_SLACK - 14 - 48 - 2).toFloat()   // WidgetAlarms.rowTextW(built w, small) with the slot
        val got = F17_SCALES.map { fs -> sw(t10(zh, fs), tw) }
        check("${if (zh) "zh" else "en"} $cell (text ${tw.toInt()} dp): switch at 1.0 / 1.15 / 1.3 / 1.5 / 1.8 / 2.0", got, want["${if (zh) "zh" else "en"} $cell"])
        for ((i, fs) in F17_SCALES.withIndex()) {
            val t = t10(zh, fs)
            if (got[i] == true && t.any { it > tw }) overSlot++
            if (got[i] == false && t.any { it > tw + 48f }) { overFull++; overFullAt.add("${if (zh) "zh" else "en"} $cell @$fs") }
        }
    }
    check("with the switch: every time whole beside it (10 sp floor)", overSlot, 0)
    // without it the times get the slot's 48 dp; one model edge left: the 110 dp minimum 2x2 at zh 2.0 (94.1 > 92 dp
    // here; f17_fit.py's Roboto-calibrated model: 93.6 dp in the 94 dp real room — whole by 0.4 dp)
    check("without the switch: every time whole but the one zh 2.0 edge", overFullAt, listOf("zh narrowest Alarms 2x2 @2.0"))
    val sl = src["WidgetAlarmsSL.kt"] ?: ""
    check("small(): the switch decided by compactSwitch for the rows that may show, rows built with it",
        sl.contains("WidgetRules.compactSwitch(upTo.map { WidgetRows.timeW10(ctx, it, WidgetAlarms.MARK_S) },") &&
            sl.contains("WidgetAlarms.rowTextW(w, small = true, switch = sw)") && sl.contains("switch = sw).withMark(WidgetAlarms.MARK_S)"), true)
    check("no switch: an off row says its state (\"Off\") under its time", sl.contains("(!sw && !d.isOn(it))"), true)
    check("the slot goes GONE with the switch", rows.contains("rv.setViewVisibility(R.id.w_row_swbox, if (spec.switch) View.VISIBLE else View.GONE)"), true)
    check("both row layouts give the slot its id", listOf("widget_row.xml", "widget_row_sh.xml").map {
        runCatching { java.io.File("app/src/main/res/layout/$it").readText().contains("<FrameLayout android:id=\"@+id/w_row_swbox\"") }.getOrDefault(false) },
        listOf(true, true))
}

fun f17ZhTests() {
    group = "f17-zh"
    val zh = "values-zh-rTW"; val en = "values"
    val o = X02Fmt
    // (1) the templates (no word space; the argument goes through X02Fmt.obj at every call site)
    val t = listOf(
        Triple("strings_edit.xml", "edit_skip_title", "略過%1\$s"), Triple("strings_edit.xml", "edit_skipping_title", "將略過%1\$s"),
        Triple("strings_edit.xml", "edit_skipped_toast", "將略過%1\$s"), Triple("strings.xml", "main_skipping", "將略過%1\$s"),
        Triple("strings_02a.xml", "x02a_already_skipping", "已略過%1\$s，請先取消"), Triple("strings_02.xml", "x02_sr_skip_title", "要略過%1\$s嗎？"),
        Triple("strings_02.xml", "x02_req_pause_until", "暫停%1\$s至%2\$s"), Triple("strings_02a.xml", "x02f_log_do_work_add", "休假日：%1\$s照常上班"),
        Triple("strings_02a.xml", "x02f_log_do_work_remove", "休假日：取消%1\$s照常上班"))
    check("zh templates: no word space before / after the argument", t.filter { (f, n, v) -> f7Str(zh, f, n) != v }.map { it.second }, emptyList<String>())
    check("EN templates unchanged", listOf(
        f7Str(en, "strings_edit.xml", "edit_skip_title"), f7Str(en, "strings_edit.xml", "edit_skipping_title"), f7Str(en, "strings_edit.xml", "edit_skipped_toast"),
        f7Str(en, "strings.xml", "main_skipping"), f7Str(en, "strings_02a.xml", "x02a_already_skipping"), f7Str(en, "strings_02.xml", "x02_sr_skip_title"),
        f7Str(en, "strings_02.xml", "x02_req_pause_until"), f7Str(en, "strings_02a.xml", "x02f_log_do_work_add"), f7Str(en, "strings_02a.xml", "x02f_log_do_work_remove")),
        listOf("Skip %1\$s", "Skipping %1\$s", "Skipping %1\$s", "Skipping %1\$s", "Already skipping %1\$s — cancel that skip first", "Skip %1\$s?",
            "pause %1\$s until %2\$s", "Days off: work %1\$s anyway", "Days off: removed work day %1\$s"))
    // (2) the drawn zh text: a CJK-first, a date-first and a 24 h-time argument (HyperOS vc12: 「略過 明天 18:50」)
    val args = listOf("明天 18:50", "11月20日 週五", "18:50")
    fun z(f: String, n: String, a: String): String = String.format(f7Str(zh, f, n) ?: "?", o.objText(a, true))
    check("略過…", args.map { z("strings_edit.xml", "edit_skip_title", it) }, listOf("略過明天 18:50", "略過11月20日 週五", "略過 18:50"))
    for ((f, n) in listOf("strings_edit.xml" to "edit_skipping_title", "strings_edit.xml" to "edit_skipped_toast", "strings.xml" to "main_skipping"))
        check("$n: 將略過…", args.map { z(f, n, it) }, listOf("將略過明天 18:50", "將略過11月20日 週五", "將略過 18:50"))
    check("已略過…，請先取消", args.map { z("strings_02a.xml", "x02a_already_skipping", it) },
        listOf("已略過明天 18:50，請先取消", "已略過11月20日 週五，請先取消", "已略過 18:50，請先取消"))
    // coordinator F17b: the Sunrise Skip title's argument is an alarm phrase (X02Fmt.alarm), like the pause line's %1, so
    // it also goes through objEnd: a space before 嗎 only after Latin text / digits (「要略過上午 6:45 嗎？」), tight after Chinese
    check("要略過…嗎？", listOf("上午 6:45 · 健身", "上午 6:45", "07:00 · Gym", "18:50").map {
        String.format(f7Str(zh, "strings_02.xml", "x02_sr_skip_title") ?: "?", o.objEndText(o.objText(it, true), true)) },
        listOf("要略過上午 6:45 · 健身嗎？", "要略過上午 6:45 嗎？", "要略過 07:00 · Gym 嗎？", "要略過 18:50 嗎？"))
    // the argument is always a day (X02Fmt.day: 今天 / 明天 / a date), never a time
    check("休假日：…照常上班 / 休假日：取消…照常上班 (明天 / a date)",
        listOf("明天", "11月20日 週五").flatMap { listOf(z("strings_02a.xml", "x02f_log_do_work_add", it), z("strings_02a.xml", "x02f_log_do_work_remove", it)) },
        listOf("休假日：明天照常上班", "休假日：取消明天照常上班", "休假日：11月20日 週五照常上班", "休假日：取消11月20日 週五照常上班"))
    // (3) 「暫停%1$s至%2$s」: the alarm through obj + objEnd (a space before 至 only after Latin / digits), the day through obj
    val oe = f17Handle(X02Fmt::class.java, "objEndText", String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!)
    check("X02Fmt.objEndText exists", oe != null, true)
    fun end(s: String, z: Boolean): String = oe?.let { runCatching { it.invokeWithArguments(X02Fmt, s, z) as String }.getOrNull() } ?: "?"
    check("objEndText zh: a space only after an ASCII letter / digit", listOf("上午 6:45 · 健身", "上午 6:45", "07:00 · Gym", "一個鬧鐘", "18:50", "", " 07:00 ").map { end(it, true) },
        listOf("上午 6:45 · 健身", "上午 6:45 ", "07:00 · Gym ", "一個鬧鐘", "18:50 ", "", " 07:00 "))
    check("objEndText EN unchanged", listOf("6:45 AM · Gym", "an alarm").map { end(it, false) }, listOf("6:45 AM · Gym", "an alarm"))
    val pu = f7Str(zh, "strings_02.xml", "x02_req_pause_until") ?: "?"
    fun pause(a: String, d: String): String = String.format(pu, end(o.objText(a, true), true), o.objText(d, true))
    check("暫停…至…", listOf(pause("上午 6:45 · 健身", "11月20日 週五"), pause("一個鬧鐘", "明天"), pause("07:00 · Gym", "11月20日 週五"),
        pause("上午 6:45", "明天"), pause("18:50", "11月20日 週五"), pause("上午 6:45 · 健身", "18:50")),
        listOf("暫停上午 6:45 · 健身至11月20日 週五", "暫停一個鬧鐘至明天", "暫停 07:00 · Gym 至11月20日 週五",
            "暫停上午 6:45 至明天", "暫停 18:50 至11月20日 週五", "暫停上午 6:45 · 健身至 18:50"))
    check("EN pause line unchanged", String.format(f7Str(en, "strings_02.xml", "x02_req_pause_until") ?: "?", end("6:45 AM · Gym", false), o.objText("Fri, Nov 20", false)),
        "pause 6:45 AM · Gym until Fri, Nov 20")
    // (4) every call site passes its argument through obj (grep of all of them)
    val sites = listOf(
        "ui/edit/EditThisAlarm.kt" to "getString(R.string.edit_skipping_title, X02Fmt.obj(this, Fmt.whenShort(this, skipping, zone, mid = true)))",
        "ui/edit/EditThisAlarm.kt" to "getString(R.string.edit_skip_title, X02Fmt.obj(this, Fmt.whenShort(this, target, zone, mid = true)))",
        "ui/edit/EditThisAlarm.kt" to "getString(R.string.edit_skipped_toast, X02Fmt.obj(this, Fmt.whenShort(this, sk, zone, mid = true)))",
        "ui/edit/EditThisAlarm.kt" to "getString(R.string.x02a_already_skipping, X02Fmt.obj(this, Fmt.whenShort(this, pend, zone, mid = true)))",
        "ui/edit/EditBind.kt" to "getString(R.string.edit_skipping_title, X02Fmt.obj(this, Fmt.whenShort(this, it, zone, mid = true)))",
        "ui/main/AlarmCardBind.kt" to "ctx.getString(R.string.main_skipping, X02Fmt.obj(ctx, Fmt.whenShort(ctx, skipped, zone, mid = true)))",
        "alarm/X02Entry.kt" to "ctx.getString(R.string.x02a_already_skipping, com.lulabs.wakelu.ui.x02.X02Fmt.obj(ctx,",
        "ui/main/MainOpsActions.kt" to "act.getString(R.string.x02a_already_skipping, com.lulabs.wakelu.ui.x02.X02Fmt.obj(act,",
        "ui/x02/SunriseActivity.kt" to "getString(R.string.x02_sr_skip_title, X02Fmt.objEnd(this, X02Fmt.obj(this, what)))",
        "ui/x02/X02Fmt.kt" to "ctx.getString(R.string.x02_req_pause_until, objEnd(ctx, a), obj(ctx, day(ctx, u, today)))",
        // RC8 QE6-S1: the date is still wrapped in obj, now through the Recent changes line-break unit as well
        "ui/x02/X02Fmt.kt" to "R.string.x02f_log_do_work_remove, obj(ctx, unit(day(ctx, d.date, today)))")
    check("each call site wraps its argument in obj", sites.filter { (f, s) -> !f15Src(f).contains(s) }.map { it.first }, emptyList<String>())
    val names = listOf("edit_skip_title", "edit_skipping_title", "edit_skipped_toast", "main_skipping", "x02a_already_skipping", "x02_sr_skip_title",
        "x02_req_pause_until", "x02f_log_do_work_add", "x02f_log_do_work_remove")
    val all = java.io.File("app/src/main/java/com/lulabs/wakelu").walkTopDown().filter { it.name.endsWith(".kt") }.toList()
    val uses = names.associateWith { n -> all.sumOf { f -> Regex("""R\.string\.$n\b""").findAll(f.readText()).count() } }
    check("no other call site (uses per string)", uses, mapOf("edit_skip_title" to 1, "edit_skipping_title" to 2, "edit_skipped_toast" to 1,
        // 1.0 FXB OBS-3: x02_req_pause_until 1 -> 2 (the refused / rejected log line's verb phrase now says until when too:
        // X02Fmt.request(ctx, Change, today), the same objEnd + obj(day) call as the card's line, so the sites check covers both)
        "main_skipping" to 1, "x02a_already_skipping" to 3, "x02_sr_skip_title" to 1, "x02_req_pause_until" to 2, "x02f_log_do_work_add" to 1,
        "x02f_log_do_work_remove" to 1))
    // (5) out of scope, unchanged: the days-off link-card requests (F7 pin, N4) and the log line 「暫停%1$s 至 %2$s」
    check("x02_req_days_off_add / x02_log_pause_until unchanged", listOf(f7Str(zh, "strings_02.xml", "x02_req_days_off_add"), f7Str(zh, "strings_02.xml", "x02_log_pause_until")),
        listOf("把 %1\$s 設為休假日", "暫停%1\$s 至 %2\$s"))
}

// ---- 0.2.0 fix lane F18 (QA-EMU-vc14 14a-T1 + 14a2-N1, QA-HyperOS-vc14 NIT-1) -------------------------------------------
// As F17: every new app function is reached through a method handle (f17Handle) with the MRG-F17b behaviour as the
// fallback, so the three groups compile and run on a tree without F18 too (the failing-first run fails them there).
val F18_I: Class<*> = Int::class.javaPrimitiveType!!
val F18_F: Class<*> = Float::class.javaPrimitiveType!!
val F18_Z: Class<*> = Boolean::class.javaPrimitiveType!!
val F18_J: Class<*> = Long::class.javaPrimitiveType!!
val F18_FN: Class<*> = kotlin.jvm.functions.Function2::class.java
/** The F18 cases' characters missing from F11_EM (lane W2's Noto Regular advances, the same source). */
val F18_EM: Map<Char, Double> = mapOf('4' to 0.572, 'U' to 0.731, 'x' to 0.529)
fun f18W(fs: Float): (String, Float) -> Float = { t, sp -> (t.sumOf { F18_EM[it] ?: F11_EM[it] ?: 1.0 } * sp * fs).toFloat() }
/** A 13 sp text's drawn size (dp) at font scale [fs]: Android 14+ scales it non-linearly above 1.3 — measured on the vc14
 *  Pixel dumps: "Undo" (13 sp medium) 47 dp of text at 1.5 and 58.5 at 2.0 = 20 / 25 dp, not 19.5 / 26 (12 sp: linear). */
fun f18Dp13(fs: Float): Float = when (fs) { 1.5f -> 20f; 2.0f -> 25f; else -> 13f * fs }
fun f18WhenLineHandle(): java.lang.invoke.MethodHandle? = f17Handle(WidgetCues::class.java, "whenLine", WidgetCues.CuePick::class.java,
    List::class.java, String::class.java, String::class.java, String::class.java, String::class.java, String::class.java, F18_F, F18_F,
    F18_F, F18_FN, List::class.java, String::class.java)

/** MRG-F17b WidgetHost.sizes after the Bundle parsing (the failing-first fallback for WidgetRules.sizePlan). */
fun f18OldPlan(rep: List<Pair<Int, Int>>, fw: Int, fh: Int, had: Boolean): List<Pair<Int, Int>> {
    val built = LinkedHashSet<Pair<Int, Int>>()
    for ((w, h) in rep) { if (built.size >= 4) break; built.add(Math.max(fw, w - 2) to Math.max(fh, h - 2)) }
    if (built.size == 1 && !had) return built.toList()
    built.add(fw to fh)
    return built.toList()
}

/** The host's pick from a RemoteViews(Map) (RemoteViews docs): the largest-area entry that fits its current size (the
 *  size rounded up: ~1 dp rounding margin), else the smallest-area entry. */
fun f18Pick(plan: List<Pair<Int, Int>>, hostW: Float, hostH: Float): Pair<Int, Int> {
    val cw = Math.ceil(hostW.toDouble()); val ch = Math.ceil(hostH.toDouble())
    return plan.filter { it.first <= cw && it.second <= ch }.maxByOrNull { it.first * it.second }
        ?: plan.minByOrNull { it.first * it.second }!!
}

fun f18UpdTests() {
    group = "f18-upd"
    val R = WidgetRules::class.java
    val sp = f17Handle(R, "sizePlan", List::class.java, List::class.java, F18_I, F18_I, F18_Z)
    check("WidgetRules.sizePlan exists", sp != null, true)
    @Suppress("UNCHECKED_CAST")
    fun plan(rep: List<Pair<Int, Int>>, fw: Int, fh: Int, had: Boolean = true): List<Pair<Int, Int>> =
        sp?.let { h -> runCatching { h.invokeWithArguments(WidgetRules, rep, fw, fh, had) as List<Pair<Int, Int>> }.getOrNull() }
            ?: f18OldPlan(rep, fw, fh, had)
    // (1) the vc14 root cause (fix-F18.md): the launcher laid the tall Alarms 4x5 out at 260 x 361.5 dp while it reported
    // 260 x 366 (every cell of its grid ~1.4 % short, the non-Wakelu widget too). Built 2 dp under the report, 364 > 362:
    // nothing fitted, so the host drew its smallest entry, the 106 x 96 floor = the 2x2 look, on EVERY redraw (alarm
    // saves, ticks, the update's own MY_PACKAGE_REPLACED redraw) until a font change made the launcher re-report.
    val tall = plan(listOf(260 to 366), 106, 96)
    check("vc14 p6: tall Alarms reported 260x366, laid out 260x361.5 -> the near entry 256x351 (vc14: the 106x96 floor)",
        f18Pick(tall, 260f, 361.5f), 256 to 351)
    check("... laid out at its reported size: the primary 258x364, as before", f18Pick(tall, 260f, 366.5f), 258 to 364)
    check("... plan = primary, near, floor", tall, listOf(258 to 364, 256 to 351, 106 to 96))
    // with a landscape size too (illustrative 600 x 150: any landscape wider than the host behaves the same)
    val tall2 = plan(listOf(260 to 366, 600 to 150), 106, 96)
    check("portrait + landscape reported, host 260x361.5: the portrait near entry", f18Pick(tall2, 260f, 361.5f), 256 to 351)
    check("... 5 entries (the existing parcel budget), the floor last", tall2.size to tall2.last(), 5 to (106 to 96))
    // (2) unchanged where vc14 drew right (the host picks the primary whenever it fits: largest area)
    check("3x3 Alarms reported 260x213, laid out 260x210.5: the primary 258x211",
        f18Pick(plan(listOf(260 to 213), 106, 96), 260f, 210.5f), 258 to 211)
    check("Next 2x2 reported 124x137, laid out 124x135: the primary 122x135", f18Pick(plan(listOf(124 to 137), 36, 36), 124f, 135f), 122 to 135)
    check("Next 2x3 reported 124x213, laid out 124x213.5: the primary 122x211", f18Pick(plan(listOf(124 to 213), 36, 36), 124f, 213.5f), 122 to 211)
    check("one size and no options at all: that single entry, no floor (as before)", plan(listOf(260 to 135), 106, 96, false), listOf(258 to 133))
    check("4 sizes reported: the 4 primaries + the floor, no near entry",
        plan(listOf(260 to 366, 600 to 150, 250 to 300, 300 to 250), 106, 96), listOf(258 to 364, 598 to 148, 248 to 298, 298 to 248, 106 to 96))
    check("every entry clamped up to the floor", plan(listOf(100 to 90, 300 to 98), 106, 96).all { it.first >= 106 && it.second >= 96 }, true)
    var bad = 0
    for (w in listOf(110, 124, 135, 180, 260, 284, 360)) for (h in listOf(100, 122, 137, 147, 213, 230, 366, 420)) {
        val p = plan(listOf(w to h), 36, 36)
        if (p.size > 5 || p.last() != (36 to 36) || p.first() != (w - 2 to h - 2)) bad++
        if (sp != null && (p.size != 3 || p[1] != (w - 4 to h - Math.max(4, (h * 4 + 99) / 100)))) bad++
    }
    check("56 single-size plans: the primary first, the near entry (w-4, h-max(4, 4 %)) second, the floor last", bad, 0)

    // (3) the update redraw (14a-T1's ask): the stored redraw key carries the versionCode, so the first process start of
    // every new version redraws every widget once and logs it (vc14 found vc13's "en-US|1.0|0|320" and did nothing).
    val rk = f17Handle(R, "redrawKey", String::class.java, String::class.java, F18_J)
    val nr = f17Handle(R, "needsRedraw", F18_Z, String::class.java, String::class.java)
    check("WidgetRules.redrawKey / needsRedraw exist", (rk != null) to (nr != null), true to true)
    fun key(c: String, vc: Long): String? = rk?.let { runCatching { it.invokeWithArguments(WidgetRules, c, vc) as String }.getOrNull() }
    fun need(s: String?, k: String?): Boolean? =
        if (k == null) null else nr?.let { runCatching { it.invokeWithArguments(WidgetRules, s, k) as Boolean }.getOrNull() }
    val cfg = WidgetRules.configKey("en-US", 1.0f, 0, 320)
    check("vc14 -> vc15, same config: the keys differ", key(cfg, 14) != null && key(cfg, 14) != key(cfg, 15), true)
    check("the key starts with the config key (P6: locale / font / bold / density changes still redraw)", key(cfg, 15)?.startsWith("$cfg|"), true)
    check("vc13 / vc14's stored config-only key vs vc15's key: redraw", need(cfg, key(cfg, 15)), true)
    check("0.1.x (nothing stored): redraw", need(null, key(cfg, 15)), true)
    check("same version, same config: no redraw (no loop)", need(key(cfg, 15), key(cfg, 15)), false)
    check("a font change within vc15: redraw", need(key(cfg, 15), key(WidgetRules.configKey("en-US", 1.3f, 0, 320), 15)), true)
    val app = runCatching { java.io.File("app/src/main/java/com/lulabs/wakelu/WakeluApp.kt").readText() }.getOrDefault("")
    check("WakeluApp: key = WidgetRules.redrawKey(configKey(...), versionCode()), compared with needsRedraw",
        app.contains("WidgetRules.redrawKey(com.lulabs.wakelu.widget.WidgetRules.configKey(") &&
            app.contains("WidgetRules.needsRedraw(prefs.getString(\"widget_cfg\", null), key)"), true)
    check("versionCode() from the own package (readable in direct boot)", app.contains("packageManager.getPackageInfo(packageName, 0).longVersionCode"), true)
    check("still device-protected prefs (direct boot)", app.contains("createDeviceProtectedStorageContext().getSharedPreferences(\"wakelu_ui\", MODE_PRIVATE)"), true)
    check("no polling / wake-up in WakeluApp", listOf("AlarmManager", "postDelayed", "WorkManager", "setRepeating", "Timer(").filter { app.contains(it) },
        emptyList<String>())
    // F19: WidgetHost now plans with WidgetRules.entryPlan (kind-aware: the Alarms list's merge); sizePlan = its
    // family-free keys (f19-payload checks both against MRG-F18's sizePlan). The check follows the call.
    check("WidgetHost.entries = WidgetRules.entryPlan (F19; was WidgetHost.sizes = WidgetRules.sizePlan)",
        f15Src("widget/WidgetHost.kt").contains("return WidgetRules.entryPlan(out.toList(), fl.first, fl.second, o != null, family)"), true)
    check("MY_PACKAGE_REPLACED still redraws every widget (SystemEventReceiver -> AlarmRepo.notifyChanged), unchanged",
        f15Src("alarm/SystemEventReceiver.kt").contains("AlarmRepo.notifyChanged(ctx)"), true)
}

class F18Next(val zh: Boolean, val cues: List<String>, val label: String, val lwc: Boolean, val day: String?, val short: String,
              val xshort: String, val coarse: String, val undo: Boolean)

/** The vc14 14a2 fixture (Next 2x3: ring today 11:30 PM in 13 h 19 m; a pending skip of ANOTHER alarm's 6:18 PM ring =
 *  Undo, so its label never joins the note; the note form "Skips 6:18 PM" as in the dumps), and the same without the
 *  skip (Skip). zh: the F11 forms. */
fun f18NextCases(): Map<String, F18Next> {
    val nb = F11_NB; val wj = F11_WJ
    val en = Triple("in 13${nb}h 19${nb}m", "in${nb}13h${nb}19m", "in${nb}13h")
    val zh = Triple("13${nb}小${wj}時${nb}19${nb}分${wj}後", "13${wj}小${wj}時${wj}19${wj}分${wj}後", "13${wj}小${wj}時${wj}後")
    return linkedMapOf(
        "en Undo" to F18Next(false, listOf("Skips 6:18 PM"), "", false, "Today", en.first, en.second, en.third, true),
        "zh Undo" to F18Next(true, listOf("略過下午 6:18", "略過下午6:18"), "", false, "今天", zh.first, zh.second, zh.third, true),
        "en Skip" to F18Next(false, emptyList(), "", true, "Today", en.first, en.second, en.third, false),
        "zh Skip" to F18Next(true, emptyList(), "", true, "今天", zh.first, zh.second, zh.third, false))
}

fun f18NextTests() {
    group = "f18-next"
    val R = WidgetRules::class.java
    val thH = f17Handle(R, "nextTitleH", F18_I, F18_I, F18_I, F18_F, F18_F, F18_F, F18_F)
    val shH = f17Handle(R, "nextActionShown", F18_Z, F18_Z, F18_Z)
    val naC = runCatching { Class.forName("com.lulabs.wakelu.widget.WidgetRules\$NextActions") }.getOrNull()
    val naH = naC?.let { f17Handle(R, "nextActions", it, F18_F, F18_Z, java.lang.Float::class.java) }
    val flH = f17Handle(WidgetCues::class.java, "fourLines", WidgetCues.FourText::class.java, List::class.java, String::class.java, F18_Z,
        String::class.java, String::class.java, String::class.java, String::class.java, F18_F, F18_Z, F18_F, F18_F, F18_FN,
        List::class.java, String::class.java)
    val wlH = f18WhenLineHandle()
    check("WidgetRules.nextTitleH / nextActionShown / nextActions, WidgetCues.fourLines / whenLine(+dayNamed, coarse) exist",
        listOf(thH, shH, naH, flH, wlH).map { it != null }, listOf(true, true, true, true, true))
    fun titleH(h: Int, left: Float, tw: Float, lh: Float, textW: Float): Int =
        thH?.let { runCatching { it.invokeWithArguments(WidgetRules, h, 165, left, tw, lh, textW) as Int }.getOrNull() }
            ?: (if (h >= 165 && left >= 22) 22 else 0)   // MRG-F17b: on height alone, in the fixed 22 dp view
    fun actShown(undo: Boolean, note: Boolean): Boolean =
        shH?.let { runCatching { it.invokeWithArguments(WidgetRules, undo, note) as Boolean }.getOrNull() } ?: true
    fun row(inner: Float, badge: Boolean, aw: Float?): Pair<Boolean, Boolean> = naH?.let { h ->
        runCatching {
            val r = h.invokeWithArguments(WidgetRules, inner, badge, aw)
            (naC!!.getMethod("getAction").invoke(r) as Boolean) to (naC.getMethod("getSwitch").invoke(r) as Boolean)
        }.getOrNull()
    } ?: ((aw != null) to true)   // MRG-F17b: Skip / Undo whenever offered, the switch always
    fun whenLine(day: String?, c: F18Next, label: String, sep: String, room: Float, fs: Float): WidgetCues.CuePick =
        wlH?.let { runCatching { it.invokeWithArguments(WidgetCues, emptyList<String>(), day, c.short, c.xshort, label, sep, room, 12f, 10f,
            f18W(fs), emptyList<String>(), c.coarse) as WidgetCues.CuePick }.getOrNull() }
            ?: WidgetCues.whenLine(emptyList(), day, c.short, c.xshort, label, sep, room, 12f, 10f, f18W(fs))
    fun fourText(c: F18Next, room: Float, lineRoom: Boolean, fs: Float): WidgetCues.FourText? {
        val sep = if (c.zh) "·" else " · "
        if (flH != null) return runCatching { flH.invokeWithArguments(WidgetCues, c.cues, c.label, c.lwc, c.day, c.short, c.xshort, sep, room,
            lineRoom, 12f, 10f, f18W(fs), emptyList<String>(), c.coarse) as WidgetCues.FourText? }.getOrNull()
        return WidgetCues.fourText(c.cues, c.label, c.lwc, c.day, c.short, c.xshort, sep, room, lineRoom, 12f, 10f, f18W(fs))
    }
    val nx = f15Src("widget/WidgetNext.kt")
    val hides = nx.contains("rv.setViewVisibility(R.id.w_n_sub, if (f.fits) View.VISIBLE else View.GONE)")
    // WidgetNext.four's budget (built SLACK smaller): text room w - 28, label line iff left >= line + 2, Skip / Undo from
    // 150 dp, the title from 165; the row: Skip / Undo (minWidth 48, paddingEnd 10) + the switch slot 48 + marginEnd 4
    val cells = listOf(Triple("Pixel 2x3 (meas. 124x213.5)", 124, 213), Triple("Pixel 2x2", 124, 137),
        Triple("HyperOS 2x2 est.", 135, 147), Triple("Samsung 2x2 est.", 180, 230))
    val scales = listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)
    var combos = 0
    val titleCut = ArrayList<String>(); val undoAlone = ArrayList<String>(); val rowOver = ArrayList<String>(); val subCut = ArrayList<String>()
    val drawn = HashMap<String, String>()
    for ((cell, w, h) in cells) for (fs in scales) for ((name, c) in f18NextCases()) {
        combos++
        val key = "$cell $name $fs"
        val bw = w - F15_SLACK; val bh = h - F15_SLACK
        val inner = (bw - 16).toFloat(); val textW = inner - 12f
        val small = 12f * fs * 1.448f
        var left = bh - 16 - 48 - small - 40
        val ft = if (c.cues.isEmpty()) null else fourText(c, textW, left >= small + 2, fs)
        val sub = ft?.sub ?: whenLine(c.day, c, c.label, if (c.zh) "·" else " · ", textW, fs)
        if (ft?.label != null) left -= (small + 2).toInt()
        // the title, 13 sp ("Next alarm" 5.202 em, 下一個鬧鐘 5.0: lane W2's table); its real text room w - 28
        val t13 = f18Dp13(fs)
        val tw = (if (c.zh) 5.0f else 5.202f) * t13
        val tl = t13 * (if (c.zh) 1.448f else 1.172f)
        val th = titleH(bh, left, tw, tl * 1.12f, textW)
        if (th > 0 && (tw > w - 28 || t13 * 1.172f > th)) titleCut.add(key)
        // Skip / Undo, 13 sp medium (Undo 2.597 em, Skip 2.001, 復原 / 略過 2.0)
        val note = c.undo && ft != null && ((ft.label?.let { it.cue >= 0 && it.fits } == true) || (ft.sub.cue >= 0 && ft.sub.fits))
        val aw = Math.max(48f, (if (c.zh) 2.0f else if (c.undo) 2.597f else 2.001f) * t13 + 10f)
        val (act, sw) = row(inner, false, if (bh >= 150 && actShown(c.undo, note)) aw else null)
        if (act && c.undo && !note) undoAlone.add(key)
        if ((if (act) aw else 0f) + (if (sw) 52f else 0f) > w - 16) rowOver.add(key)
        if (!sub.fits && !hides) subCut.add(key)
        drawn[key] = listOf(if (th > 0) "title" else "-", if (sub.fits || !hides) sub.text else "-", ft?.label?.text ?: "-",
            if (act) (if (c.undo) "Undo" else "Skip") else "-", if (sw) "switch" else "-").joinToString(" / ")
    }
    check("cells x fonts x cases", combos, 80)
    check("the title only whole (vc14: \"Next alar…\" at 1.5; cut and clipped at 2.0)", titleCut, emptyList<String>())
    check("Undo only with the skip note it undoes drawn (vc14 1.5: Undo, the note dropped)", undoAlone, emptyList<String>())
    check("the action row whole: Skip / Undo + the 52 dp switch slot within w - 16 (vc14 2.0: the switch squeezed to 39.5 dp)",
        rowOver, emptyList<String>())
    check("no when-line drawn cut (vc14 2.0: \"in 13h 19…\")", subCut, emptyList<String>())
    val nb = F11_NB
    check("vc14 cell en Undo 1.0: unchanged", drawn["Pixel 2x3 (meas. 124x213.5) en Undo 1.0"], "title / in 13${nb}h 19${nb}m / Skips 6:18 PM / Undo / switch")
    check("vc14 cell en Undo 1.5: no title, no Undo (its note can't be drawn), the switch whole",
        drawn["Pixel 2x3 (meas. 124x213.5) en Undo 1.5"], "- / in${nb}13h${nb}19m / - / - / switch")
    check("vc14 cell en Undo 2.0: the coarse countdown whole", drawn["Pixel 2x3 (meas. 124x213.5) en Undo 2.0"], "- / in${nb}13h / - / - / switch")
    check("vc14 cell en Skip 2.0: Skip whole, no switch (both don't fit 106 dp)", drawn["Pixel 2x3 (meas. 124x213.5) en Skip 2.0"],
        "- / in${nb}13h / - / Skip / -")
    check("Pixel 2x2 en Skip 2.0", drawn["Pixel 2x2 en Skip 2.0"], "- / in${nb}13h / - / - / switch")
    check("Samsung 2x2 en Undo 2.0: everything fits", drawn["Samsung 2x2 est. en Undo 2.0"], "title / in 13${nb}h 19${nb}m / Skips 6:18 PM / Undo / switch")
    // the when-line rule directly
    val en = f18NextCases()["en Skip"]!!
    check("whenLine, Next 2x2 at 2.0 (room 94): the coarse \"in 13h\" at 12 sp, whole (vc14: \"in 13h 19…\" at 10 sp)",
        whenLine("Today", en, "", " · ", 94f, 2.0f).let { Triple(it.text, it.sp, it.fits) }, Triple("in${nb}13h", 12f, true))
    check("whenLine at 1.0 (room 94): a listed form fits, the coarse one unused", whenLine("Today", en, "", " · ", 94f, 1.0f).text, "in 13${nb}h 19${nb}m")
    check("whenLine: nothing whole even coarse -> fits = false", whenLine("Today", en, "", " · ", 30f, 2.0f).fits, false)
    check("putSub hides a when-line that can't be whole", hides, true)
    // every pre-F18 output that was whole is unchanged (the F11 cases, 3 cells, 1.0-2.0; fourLines with a coarse form)
    var diff = 0; var n = 0
    if (flH != null) for (zh in listOf(false, true)) for ((_, c) in f11Cases(zh)) for (fs in scales)
        for ((w, h) in listOf(124 to 135, 135 to 147, 180 to 230)) {
            val old = f11Four(c, zh, w, h, fs) ?: continue
            if (!old.sub.fits) continue
            n++
            val small = 12f * fs * 1.448f; val left = (h - F15_SLACK) - 16 - 48 - small - 40
            val nw = runCatching { flH.invokeWithArguments(WidgetCues, c.cues, c.label, c.lwc, c.day, c.short, c.xshort, if (zh) "·" else " · ",
                (w - F15_SLACK - 28).toFloat(), left >= small + 2, 12f, 10f, f11W(fs), emptyList<String>(), "in 1h") as WidgetCues.FourText? }.getOrNull()
            if (nw == null || nw.sub.text != old.sub.text || nw.sub.sp != old.sub.sp || nw.label?.text != old.label?.text) diff++
        }
    check("fourLines (+ a coarse form) == fourText wherever fourText's when-line was whole", diff, 0)
    check("... over at least 200 such cases", n >= 200 || flH == null, true)
    check("four(): the title via WidgetRules.nextTitleH, its view height set",
        nx.contains("WidgetRules.nextTitleH(h, TITLE_MIN_H, left,") &&
            nx.contains("rv.setViewLayoutHeight(R.id.w_n_title, titleH.toFloat(), TypedValue.COMPLEX_UNIT_DIP)"), true)
    check("four(): Skip / Undo + switch via nextActionShown / nextActions",
        nx.contains("WidgetRules.nextActionShown(undo, noteDrawn)") && nx.contains("val row = WidgetRules.nextActions(inner, d.attention, actionW)") &&
            nx.contains("rv.setViewVisibility(R.id.w_n_swbox, if (row.switch) View.VISIBLE else View.GONE)"), true)
    // 1.0 FXW (NIT 2.7 / NIT-B): WidgetNext calls fourLinesD / whenLineD (fourLines / whenLine + shortDay, cueRoom;
    // the old signatures forward to them with null, null), so this witness accepts either name
    check("four() + sub(): the coarse countdown passed (WidgetCues.fourLines(D), WidgetFit.untilCoarse)",
        Regex("""WidgetCues\.fourLinesD?\(""").containsMatchIn(nx) && nx.contains("WidgetFit.untilCoarse(ctx, at - d.now)"), true)
}

fun f18CueTests() {
    group = "f18-cue"
    val mlH = f17Handle(WidgetCues::class.java, "miniLine", WidgetCues.CuePick::class.java, List::class.java, F18_Z, String::class.java,
        String::class.java, String::class.java, String::class.java, F18_F, F18_F, F18_FN, List::class.java)
    val wlH = f18WhenLineHandle()
    val pnH = f17Handle(WidgetRules::class.java, "pauseNamesRingDay", F18_Z, LocalDate::class.java, LocalDate::class.java)
    check("WidgetCues.miniLine / whenLine (+dayNamed), WidgetRules.pauseNamesRingDay exist", listOf(mlH, wlH, pnH).map { it != null },
        listOf(true, true, true))
    fun mini(zh: Boolean, c: F13Case, short: String?, named: List<String>, w: Int, fs: Float): String {
        val sep = if (zh) "·" else " · "
        val room = f13MiniRoom(w, c, fs)
        return mlH?.let { runCatching { (it.invokeWithArguments(WidgetCues, c.cues, c.day == null, c.day ?: "", short, c.label, sep, room, 13f,
            f18W(fs), named) as WidgetCues.CuePick).text }.getOrNull() }
            ?: WidgetCues.miniLine(c.cues, c.day == null, c.day ?: "", short, c.label, sep, room, 13f, f18W(fs)).text
    }
    // HyperOS NIT-1 (QA-HyperOS-vc14 crop 16hi): ring tomorrow 06:45, paused until tomorrow — 「06:45 明天·暫停至明天·QA14-A」
    val zhP = F13Case(listOf("暫停至明天", "暫停至11月10日", "已暫停"), "明天", "QA14-A", "06:45", null)
    val enP = F13Case(listOf("Paused until tomorrow", "Paused until Nov 10", "Paused"), "Tomorrow", "QA14-A", "6:45", "AM")
    val zhN = zhP.cues.take(2); val enN = enP.cues.take(2)   // WidgetText.dayNamedForms: the dated forms, not the bare one
    check("HyperOS 4x2 zh 1.0: 「暫停至明天·QA14-A」 (vc14: 「明天·暫停至明天·QA14-A」)", mini(true, zhP, "週二", zhN, 284, 1.0f), "暫停至明天·QA14-A")
    check("Pixel 4x2 zh 1.3: the label now fits too (MRG-F17b: 「明天·暫停至明天」)", mini(true, zhP, "週二", zhN, 260, 1.3f), "暫停至明天·QA14-A")
    check("HyperOS 4x2 en 1.0: the full pause form, no day before it (MRG-F17b: \"Tomorrow · Paused · QA14-A\")",
        mini(false, enP, "Tue", enN, 284, 1.0f), "Paused until tomorrow")
    check("Samsung 4x2 en 1.0: + the label", mini(false, enP, "Tue", enN, 360, 1.0f), "Paused until tomorrow · QA14-A")
    check("Pixel 4x2 en 1.3: only the bare \"Paused\" fits — it names no day, so the (short) day stays", mini(false, enP, "Tue", enN, 260, 1.3f), "Tue · Paused")
    var twice = 0; var cases = 0
    for (zh in listOf(false, true)) for (w in listOf(260, 284, 360)) for (fs in listOf(1.0f, 1.15f, 1.3f)) {
        cases++
        val c = if (zh) zhP else enP; val sd = if (zh) "週二" else "Tue"; val nm = if (zh) zhN else enN
        val sep = if (zh) "·" else " · "
        val t = mini(zh, c, sd, nm, w, fs)
        if (nm.any { f -> t.contains("${c.day}$sep$f") || t.contains("$sd$sep$f") }) twice++   // a day word before a form naming it
    }
    check("paused until the ring's day, 18 Clock 4x2 cases (3 cells x 1.0 / 1.15 / 1.3 x en / zh): the day never said twice",
        cases to twice, 18 to 0)
    check("the bare 「已暫停」 keeps the day (names none)",
        mini(true, F13Case(listOf("已暫停"), "明天", "QA14-A", "06:45", null), "週二", zhN, 360, 1.0f), "明天·已暫停·QA14-A")
    check("a skip cue keeps the day first (F15 M1), unchanged",
        mini(false, F13Case(listOf("Skips today · day off", "Skips today"), "Tomorrow", "QA13-A", "9:30", "PM"), "Tue", emptyList(), 284, 1.0f),
        WidgetCues.miniLine(listOf("Skips today · day off", "Skips today"), false, "Tomorrow", "Tue", "QA13-A", " · ",
            f13MiniRoom(284, F13Case(emptyList(), null, "", "9:30", "PM"), 1.0f), 13f, f18W(1.0f)).text)
    // the Next 2x1 / 2x2 when-line (WidgetCues.whenLine): the same rule
    val nb = F11_NB; val wj = F11_WJ
    fun wl(cues: List<String>, day: String, short: String, xshort: String, sep: String, named: List<String>): String =
        wlH?.let { runCatching { (it.invokeWithArguments(WidgetCues, cues, day, short, xshort, "", sep, 300f, 12f, 10f, f18W(1.0f), named, null)
            as WidgetCues.CuePick).text }.getOrNull() } ?: WidgetCues.whenLine(cues, day, short, xshort, "", sep, 300f, 12f, 10f, f18W(1.0f)).text
    check("whenLine en (room 300): \"Paused until tomorrow · in 22 h 9 m\" (MRG-F17b: \"Tomorrow · Paused until tomorrow · …\")",
        wl(enP.cues, "Tomorrow", "in 22${nb}h 9${nb}m", "in${nb}22h${nb}9m", " · ", enN), "Paused until tomorrow · in 22${nb}h 9${nb}m")
    check("whenLine zh (room 300): 「暫停至明天·22 小時 9 分後」",
        wl(zhP.cues, "明天", "22${nb}小${wj}時${nb}9${nb}分${wj}後", "22${wj}小${wj}時${wj}9${wj}分${wj}後", "·", zhN),
        "暫停至明天·22${nb}小${wj}時${nb}9${nb}分${wj}後")
    check("whenLine: not paused until the ring's day (nothing named) -> the day first, unchanged",
        wl(enP.cues, "Tomorrow", "in 22${nb}h 9${nb}m", "in${nb}22h${nb}9m", " · ", emptyList()), "Tomorrow · Paused until tomorrow · in 22${nb}h 9${nb}m")
    fun pn(a: LocalDate?, b: LocalDate?): Boolean? = pnH?.let { runCatching { it.invokeWithArguments(WidgetRules, a, b) as Boolean }.getOrNull() }
    check("pauseNamesRingDay: resumes on the ring's day / a later day / not paused / no ring",
        listOf(pn(d(11, 10), d(11, 10)), pn(d(11, 10), d(11, 11)), pn(null, d(11, 10)), pn(d(11, 10), null)), listOf(true, false, false, false))
    val tx = f15Src("widget/WidgetText.kt"); val rows = f15Src("widget/WidgetRows.kt"); val nx = f15Src("widget/WidgetNext.kt")
    // 1.0 FXW (NIT-D, R-F18 N5): no bare pause form is left, so dayNamedForms = WidgetFx.dayNamed (same rule:
    // pauseNamesRingDay, non-empty forms) — checked behaviourally in group fxw; this witness follows the delegation
    check("WidgetText.dayNamedForms: the pause forms but the bare one, only when the pause ends on the ring's day",
        (tx.contains("if (!WidgetRules.pauseNamesRingDay(v.pausedUntil, ring)) return emptyList()") && tx.contains("return stateForms(ctx, d, v).filter { it != bare }")) ||
            tx.contains("return WidgetFx.dayNamed(stateForms(ctx, d, v), v.pausedUntil, ring, true)"), true)
    check("Clock mini row passes them (WidgetRows.mini)", rows.contains("val named = if (cues.isNotEmpty()) WidgetText.dayNamedForms(ctx, d, v, at) else emptyList()") &&
        rows.contains("{ t, sp -> WidgetFit.width(ctx, t, sp) }, named)"), true)
    check("Next 2x1 + 2x2 pass them (WidgetNext.build -> sub / four)", (nx.contains("sub(ctx, d, at, on, inner, label, cues, dayless, named)") ||
        nx.contains("sub(ctx, d, at, on, inner, label, cues, dayless, named, shortDay(ctx, d, at))")) &&   // 1.0 FXW NIT 2.7: + shortDay
        nx.contains("noteForms.isNotEmpty(), named)"), true)
}

// ---- 0.2.0 fix lane F19 (R-F18 M1: the tall Alarms widget's inline list payload) ---------------------------------------
// As F17 / F18: every new app function is reached through a method handle with the MRG-F18 behaviour as the fallback,
// so the group compiles and runs on a tree without F19 too (the failing-first run fails its plan cases there).
val F19_FN1: Class<*> = kotlin.jvm.functions.Function1::class.java

/** A size-map entry as the test reads it: the key the host compares, the size its layout is built at, near / list. */
data class F19E(val key: Pair<Int, Int>, val build: Pair<Int, Int>, val near: Boolean, val list: Boolean) {
    override fun toString(): String = (if (near) "~" else "") + "${key.first}x${key.second}" +
        (if (build != key) "@${build.first}x${build.second}" else "") + (if (list) " L" else "")
}
val F19_ENTRY = Regex("""^(~?)(\d+)x(\d+)(?:@(\d+)x(\d+))?( L)?$""")
fun f19Parse(s: String): F19E? = F19_ENTRY.matchEntire(s)?.let { m ->
    val k = m.groupValues[2].toInt() to m.groupValues[3].toInt()
    val b = if (m.groupValues[4].isEmpty()) k else m.groupValues[4].toInt() to m.groupValues[5].toInt()
    F19E(k, b, m.groupValues[1] == "~", m.groupValues[6].isNotEmpty())
}

/** The Alarms widget's list rule, modelled independently of WidgetRules.alarmsList (WidgetAlarms.build, not static:
 *  w >= S_MAX_W 170 and h >= L_MIN_H 250 -> WidgetAlarmsSL.large; the source check below pins the constants). */
fun f19IsList(b: Pair<Int, Int>): Boolean = b.first >= 170 && b.second >= 250
/** What a list / layout shows: large() reads only w (F19 finding), so a list is its build width; else its build. */
fun f19Content(e: F19E): Any = if (f19IsList(e.build)) "L${e.build.first}" else e.build

/** MRG-F18 WidgetRules.sizePlan, verbatim (vc15: every entry built at its own key). */
fun f19F18Plan(reported: List<Pair<Int, Int>>, floorW: Int, floorH: Int, hadOptions: Boolean): List<Pair<Int, Int>> {
    val built = LinkedHashSet<Pair<Int, Int>>()
    val prim = ArrayList<Pair<Int, Int>>()
    for ((w, h) in reported) {
        if (built.size >= 4) break
        if (built.add(Math.max(floorW, w - 2) to Math.max(floorH, h - 2))) prim.add(w to h)
    }
    if (built.size == 1 && !hadOptions) return built.toList()
    val fl = floorW to floorH
    for ((w, h) in prim) {
        if (built.size >= 4) break
        val n = Math.max(floorW, w - 4) to Math.max(floorH, h - Math.max(4, (h * 4 + 99) / 100))
        if (n != fl) built.add(n)
    }
    built.add(fl)
    return built.toList()
}

/** vc15 (MRG-F18) as entries: built at the key; near = neither a primary nor the floor; list by [f19IsList]. */
fun f19Vc15(rep: List<Pair<Int, Int>>, fw: Int, fh: Int, had: Boolean, alarms: Boolean): List<F19E> {
    val prims = rep.map { Math.max(fw, it.first - 2) to Math.max(fh, it.second - 2) }.distinct().take(4).toSet()
    return f19F18Plan(rep, fw, fh, had).map { F19E(it, it, it !in prims && it != (fw to fh), alarms && f19IsList(it)) }
}

object F19 {
    val R: Class<*> = WidgetRules::class.java
    val ep = f17Handle(R, "entryPlan", List::class.java, List::class.java, F18_I, F18_I, F18_Z, F18_FN)
    val al = f17Handle(R, "alarmsList", F18_I, F18_I, F18_I)
    val lr = f17Handle(R, "listRows", F18_I, F18_I, F18_I, F18_I)
    val li = f17Handle(R, "listItems", F18_I, F18_I, F18_I, F18_I)
    val gs = f17Handle(R, "guardStep", F18_I, F18_I, F18_Z, F18_I, F18_I, F19_FN1)
    val gn = f17Handle(R, "guardNext", F18_I, F18_I, F18_Z, F18_I, F18_I)
    val gc = f17Handle(R, "guardCap", F18_I, F18_I)
    val gnear = f17Handle(R, "guardNear", F18_Z, F18_I)
    val fam: (Int, Int) -> Int = { w, h -> al?.let { runCatching { it.invokeWithArguments(WidgetRules, w, h) as Int }.getOrNull() } ?: -9 }
    fun const(name: String): Int? = runCatching { R.getField(name).getInt(null) }.getOrNull()
}

/** The size map WidgetHost builds: WidgetRules.entryPlan (Alarms: its family WidgetRules.alarmsList; Next / Clock:
 *  none), else (no F19) vc15's plan. An entry the test can't read makes the whole plan [-1x-1]. */
fun f19Plan(rep: List<Pair<Int, Int>>, fw: Int, fh: Int, alarms: Boolean, had: Boolean = true): List<F19E> {
    val ep = F19.ep ?: return f19Vc15(rep, fw, fh, had, alarms)
    val fam: (Int, Int) -> Int = if (alarms) F19.fam else { _, _ -> -1 }
    val got = runCatching { (ep.invokeWithArguments(WidgetRules, rep, fw, fh, had, fam) as List<*>).map { f19Parse(it.toString()) } }.getOrNull()
    return if (got == null || got.any { it == null }) listOf(F19E(-1 to -1, -1 to -1, false, false)) else got.filterNotNull()
}

/** The host's pick (f18Pick: largest-area key that fits the size rounded up, else the smallest) as the entry. */
fun f19Pick(plan: List<F19E>, w: Float, h: Float): F19E { val k = f18Pick(plan.map { it.key }, w, h); return plan.first { it.key == k } }

fun f19Lists(plan: List<F19E>): Int = plan.count { f19IsList(it.build) }

fun f19PayloadTests() {
    group = "f19-payload"
    check("WidgetRules.entryPlan / alarmsList / listRows / listItems / guardStep / guardNext / guardCap / guardNear exist",
        listOf(F19.ep, F19.al, F19.lr, F19.li, F19.gs, F19.gn, F19.gc, F19.gnear).map { it != null }, List(8) { true })

    // (1) R-F18 M1. The stock Pixel launcher's own report for the tall 4x5 Alarms (r5-launcher-W2.log:89):
    // paddedSizes [260.0x366.5, 260.0x366.5, 350.0x297.5, 350.0x297.5]. vc15 built 4 lists from it (+ the floor).
    val padded = listOf(260.0f to 366.5f, 260.0f to 366.5f, 350.0f to 297.5f, 350.0f to 297.5f)
    val rep = padded.map { it.first.toInt() to it.second.toInt() }.distinct()   // WidgetHost.entries: toInt, distinct
    val px = f19Plan(rep, 106, 96, alarms = true)
    val v15 = f19Vc15(rep, 106, 96, true, true)
    check("vc15 (MRG-F18) on that report: 4 list copies + the floor (the regression, for reference)", f19Lists(v15) to v15.size, 4 to 5)
    check("Pixel 4x5 [260x366.5, 350x297.5]: map = 256x351@258x364 L, 346x285@348x295 L, the floor",
        px.map { it.toString() }, listOf("256x351@258x364 L", "346x285@348x295 L", "106x96"))
    check("... exactly 2 list copies (vc14: 2, vc15: 4) + the floor", f19Lists(px) to px.size, 2 to 3)
    check("... the list entries keyed at the near sizes", px.filter { f19IsList(it.build) }.map { it.key }, listOf(256 to 351, 346 to 285))
    check("... built at the primaries (vc15's content at the reported size)", px.filter { f19IsList(it.build) }.map { it.build }, listOf(258 to 364, 348 to 295))
    for ((hw, hh) in padded.distinct()) {
        val a = f19Pick(px, hw, hh); val b = f19Pick(v15, hw, hh)
        check("host at its reported ${hw}x$hh: draws what vc15 drew there (same list, same build)", a.build to f19IsList(a.build), b.build to f19IsList(b.build))
    }
    for ((hw, hh) in listOf(260f to 361.5f, 260f to 352f, 350f to 292.5f, 350f to 286f, 346.5f to 285.5f)) {
        check("host laid out a few dp short at ${hw}x$hh: still a list (T1 stays fixed), never the floor", f19IsList(f19Pick(px, hw, hh).build), true)
    }
    check("the floor is never a list", f19IsList(px.last().build), false)

    // (2) a host reporting one tall size (vc14's table B)
    val one = f19Plan(listOf(260 to 366), 106, 96, alarms = true)
    check("one tall size [260x366]: 1 list entry + the floor (vc15: 2 lists)", one.map { it.toString() }, listOf("256x351@258x364 L", "106x96"))
    check("... host 260x361.5 (vc14 p6 / F18 T1): the list built 258x364 (vc15: the 256 near build)", f19Pick(one, 260f, 361.5f).build, 258 to 364)
    check("... host at 260x366.5: the list built 258x364 = vc15's primary", f19Pick(one, 260f, 366.5f).build, 258 to 364)
    check("... host 4 % short (260x351.4): still the list (as vc15)", f19IsList(f19Pick(one, 260f, 351.4f).build), true)

    // (3) everything that isn't a list keeps F18's plan: primary, near, floor, each built at its key
    val keep = listOf(
        Triple("Next 2x2 [124x137]", listOf(124 to 137), Triple(36, 36, false)),
        Triple("Next 2x3 [124x213]", listOf(124 to 213), Triple(36, 36, false)),
        Triple("Next 2x2 portrait + landscape [124x137, 213x80]", listOf(124 to 137, 213 to 80), Triple(36, 36, false)),
        Triple("Clock 4x2 [260x138]", listOf(260 to 138), Triple(176, 96, false)),
        Triple("Alarms 2x2 [124x137] (small)", listOf(124 to 137), Triple(106, 96, true)),
        Triple("Alarms 3x3 [260x213] (medium)", listOf(260 to 213), Triple(106, 96, true)),
        Triple("Alarms 4x2 [260x138] (medium)", listOf(260 to 138), Triple(106, 96, true)),
        Triple("Alarms 252-262 dp tall [260x258] (its near entry is medium, R-F18 N1)", listOf(260 to 258), Triple(106, 96, true)))
    for ((name, r, f) in keep) check("$name: F18's plan unchanged", f19Plan(r, f.first, f.second, f.third), f19Vc15(r, f.first, f.second, true, f.third))
    check("Next 2x2: 122x135, ~120x131, 36x36", f19Plan(listOf(124 to 137), 36, 36, false).map { it.toString() }, listOf("122x135", "~120x131", "36x36"))
    check("Clock 4x2: 258x136, ~256x132, 176x96", f19Plan(listOf(260 to 138), 176, 96, false).map { it.toString() }, listOf("258x136", "~256x132", "176x96"))
    check("Alarms 3x3: 258x211, ~256x204, 106x96", f19Plan(listOf(260 to 213), 106, 96, true).map { it.toString() }, listOf("258x211", "~256x204", "106x96"))

    // (4) more sizes: the merge frees slots (R-F18 S1); a short landscape keeps its near entry
    val fold = listOf(260 to 366, 350 to 297, 420 to 400, 520 to 330)   // illustrative foldable: 4 tall sizes
    val fp = f19Plan(fold, 106, 96, alarms = true)
    check("4 tall sizes (foldable-like): 4 list entries, each keyed at its near size, + the floor (vc15: 4 primaries, no near)",
        fp.map { it.toString() }, listOf("256x351@258x364 L", "346x285@348x295 L", "416x384@418x398 L", "516x316@518x328 L", "106x96"))
    for (r in fold) check("... host ${r.first}x${r.second} laid out 1.4 % short: a list (vc15: ${f19Vc15(fold, 106, 96, true, true).let { if (f19IsList(f19Pick(it, r.first.toFloat(), r.second * 0.986f).build)) "a list" else "the floor" }})",
        f19IsList(f19Pick(fp, r.first.toFloat(), r.second * 0.986f).build), true)
    check("f18-upd's 4-size case on an Alarms widget: its 2 list sizes keyed near (T1-safe), the 2 others as before, the floor",
        f19Plan(listOf(260 to 366, 600 to 150, 250 to 300, 300 to 250), 106, 96, true).map { it.toString() },
        listOf("256x351@258x364 L", "598x148", "246x288@248x298 L", "298x248", "106x96"))
    check("tall + a short landscape [260x366, 600x150]: the list (1 copy; vc15: 2) + 598x148 + its near + the floor",
        f19Plan(listOf(260 to 366, 600 to 150), 106, 96, true).map { it.toString() }, listOf("256x351@258x364 L", "598x148", "~596x144", "106x96"))
    check("the letters boundary (reported 252 wide: 250 with day letters, near 248 without): both kept, as vc15",
        f19Plan(listOf(252 to 366), 106, 96, true).map { it.toString() }, listOf("250x364 L", "~248x351 L", "106x96"))

    // (5) properties over a grid (9 widths x 9 heights; every pair, and runs of 3-5): the WidgetHost plan vs vc15
    val ws = listOf(100, 124, 172, 252, 260, 284, 350, 360, 600); val hs = listOf(90, 137, 213, 252, 262, 297, 300, 366, 460)
    val singles = ws.flatMap { w -> hs.map { h -> w to h } }
    val sets = ArrayList<List<Pair<Int, Int>>>()
    singles.forEach { sets.add(listOf(it)) }
    for (i in singles.indices) for (j in i + 1 until singles.size) sets.add(listOf(singles[i], singles[j]))
    for ((len, step) in listOf(3 to 5, 4 to 7, 5 to 11)) { var i = 0; while (i + len <= singles.size) { sets.add(singles.subList(i, i + len)); i += step } }
    var eqN = 0; var eqBad = 0
    for (s in sets) for (had in listOf(true, false)) for (fl in listOf(36 to 36, 106 to 96, 176 to 96)) {
        eqN++
        if (f19Plan(s, fl.first, fl.second, alarms = false, had = had) != f19Vc15(s, fl.first, fl.second, had, false)) eqBad++
    }
    check("no layout family (Next, Clock): the plan = MRG-F18's sizePlan, all built at their keys ($eqN plans: 1-5 sizes, 3 floors, +- options)", eqN to eqBad, 20136 to 0)
    var spBad = 0
    for (s in sets) if (WidgetRules.sizePlan(s, 106, 96, true) != f19F18Plan(s, 106, 96, true)) spBad++
    check("WidgetRules.sizePlan still = MRG-F18's (${sets.size} plans)", spBad, 0)
    var more = 0; var cases = 0; val changed = ArrayList<String>(); var t1N = 0; val t1Bad = ArrayList<String>(); var dupKeys = 0
    for (s in sets) {
        val p = f19Plan(s, 106, 96, alarms = true); val v = f19Vc15(s, 106, 96, true, true)
        if (f19Lists(p) > f19Lists(v)) more++
        if (p.map { it.key }.distinct().size != p.size || p.size > 5) dupKeys++
        for (r in s.take(4)) {
            cases++
            val a = f19Pick(p, r.first + 0.5f, r.second + 0.5f); val b = f19Pick(v, r.first + 0.5f, r.second + 0.5f)
            if (f19Content(a) != f19Content(b)) {
                // allowed only where vc15 itself drew ANOTHER size's near entry (R-F18 N1) and vc16 draws this size's own primary
                val own = F19E(Math.max(106, r.first - 2) to Math.max(96, r.second - 2), Math.max(106, r.first - 2) to Math.max(96, r.second - 2), false, false)
                if (!(b.near && f19Content(a) == f19Content(own))) changed.add("$s @$r: ${a} vs vc15 ${b}")
            }
            val pr = r.first - 2 to r.second - 2; val nr = r.first - 4 to r.second - Math.max(4, (r.second * 4 + 99) / 100)
            if (f19IsList(pr) && f19IsList(nr) && (pr.first >= 250) == (nr.first >= 250)) {
                t1N++
                val e = f19Pick(p, r.first.toFloat(), r.second * 0.986f)
                if (!f19IsList(e.build) && f19IsList(f19Pick(v, r.first.toFloat(), r.second * 0.986f).build)) t1Bad.add("$s @$r")
            }
        }
    }
    check("Alarms (${sets.size} plans): never more list copies than vc15", more, 0)
    check("Alarms: keys distinct, at most 5 entries", dupKeys, 0)
    check("Alarms: a host at each reported size draws vc15's content ($cases cases; list = its build width: large() ignores h)", changed, emptyList<String>())
    check("Alarms: a list size's host 1.4 % short draws a list wherever vc15 did ($t1N cases)", t1Bad, emptyList<String>())

    // (6) the list caps: the Groups block always fits, the rows get the rest, the header's "+N" counts the others
    fun lr(a: Int, g: Int, c: Int): Int? = F19.lr?.let { runCatching { it.invokeWithArguments(WidgetRules, a, g, c) as Int }.getOrNull() }
    fun li(a: Int, g: Int, c: Int): Int? = F19.li?.let { runCatching { it.invokeWithArguments(WidgetRules, a, g, c) as Int }.getOrNull() }
    check("listRows at cap 60 (vc15's large()): 60 alarms -> 60; 12 groups -> 48; 20 groups (12 shown) -> 48; 5 -> 5",
        listOf(lr(60, 0, 60), lr(60, 12, 60), lr(60, 20, 60), lr(5, 3, 60)), listOf(60, 48, 48, 5))
    check("listRows at the guard's caps: 40 alarms + 12 groups -> 18 at 30, 3 at 15; 2 alarms -> 2", listOf(lr(40, 12, 30), lr(40, 12, 15), lr(2, 0, 15)), listOf(18, 3, 2))
    check("listItems = rows + the Groups block (<= 12)", listOf(li(60, 12, 60), li(40, 20, 15), li(7, 2, 30)), listOf(60, 15, 9))
    var capBad = 0
    for (c in listOf(60, 30, 15)) for (g in 0..20) for (a in 0..80) {
        val r = lr(a, g, c) ?: -1
        if (r < Math.min(a, 3) || r > a || r + Math.min(g, 12) > c) capBad++
    }
    check("caps 60 / 30 / 15 x 0-20 groups x 0-80 alarms: >= min(alarms, 3) rows, <= the alarms, rows + Groups block <= the cap", capBad, 0)
    val sl = f15Src("widget/WidgetAlarmsSL.kt")
    check("large(): rows from WidgetRules.listRows, the Groups block whole, \"+N\" = list.size - rows",
        sl.contains("val rowCap = WidgetRules.listRows(list.size, d.groups.size, items)") && sl.contains("d.groups.take(WidgetRules.LIST_MAX_GROUPS)") &&
            sl.contains("WidgetAlarms.header(ctx, d, ink, rv, w, list.size - rows, small = false)"), true)
    val al = f15Src("widget/WidgetAlarms.kt")
    check("the list rule the plan models (S_MAX_W 170, L_MIN_H 250, LETTERS_MIN_W 250; h >= L_MIN_H && !static -> large)",
        listOf("const val S_MAX_W = 170", "const val L_MIN_H = 250", "const val LETTERS_MIN_W = 250",
            "h >= L_MIN_H && !static -> WidgetAlarmsSL.large(ctx, d, opts, ink, w, h, items)").filter { !al.contains(it) }, emptyList<String>())
    fun alist(w: Int, h: Int): Int? = F19.al?.let { runCatching { it.invokeWithArguments(WidgetRules, w, h) as Int }.getOrNull() }
    var famBad = 0
    for (w in 100..400 step 3) for (h in 80..480 step 7) if ((alist(w, h) ?: -9) != (if (!f19IsList(w to h)) -1 else if (w >= 250) 2 else 1)) famBad++
    check("WidgetRules.alarmsList = that rule (list 1 / with letters 2 / -1) on a 101 x 58 grid", famBad, 0)

    // (7) the parcel guard (pure): steps 0 full, 1 no near entries, 2 cap 30, 3 cap 15; first within the budget
    check("PARCEL_BUDGET = 256 KiB; GUARD_LAST = 3", F19.const("PARCEL_BUDGET") to F19.const("GUARD_LAST"), 262144 to 3)
    check("guardCap / guardNear per step", (0..3).map { s -> F19.gc?.let { runCatching { it.invokeWithArguments(WidgetRules, s) as Int }.getOrNull() } } to
        (0..3).map { s -> F19.gnear?.let { runCatching { it.invokeWithArguments(WidgetRules, s) as Boolean }.getOrNull() } },
        listOf(60, 60, 30, 15) to listOf(true, false, false, false))
    fun f19Run(budget: Int, near: Boolean, alarms: Int, groups: Int, bytes: Map<Int, Int>): Pair<Int?, List<Int>> {
        val calls = ArrayList<Int>()
        val f: (Int) -> Int = { s -> calls.add(s); bytes[s] ?: error("step $s measured") }
        val st = F19.gs?.let { runCatching { it.invokeWithArguments(WidgetRules, budget, near, alarms, groups, f) as Int }.getOrNull() }
        return st to calls
    }
    val K = 1024
    check("within budget at step 0: step 0, measured once", f19Run(256 * K, true, 40, 0, mapOf(0 to 200 * K)), 0 to listOf(0))
    check("exactly at the budget: within", f19Run(256 * K, false, 40, 0, mapOf(0 to 256 * K)), 0 to listOf(0))
    check("over, near entries in the plan: step 1 (no near) fits", f19Run(256 * K, true, 40, 0, mapOf(0 to 300 * K, 1 to 200 * K)), 1 to listOf(0, 1))
    check("over, no near entry: step 1 skipped (same views), step 2 (cap 30) fits", f19Run(256 * K, false, 40, 0, mapOf(0 to 300 * K, 2 to 200 * K)), 2 to listOf(0, 2))
    check("over at every step: the last (cap 15) is sent", f19Run(256 * K, true, 40, 0, mapOf(0 to 400 * K, 1 to 390 * K, 2 to 330 * K, 3 to 300 * K)), 3 to listOf(0, 1, 2, 3))
    check("20 alarms: cap 30 changes nothing -> straight to cap 15", f19Run(256 * K, false, 20, 0, mapOf(0 to 300 * K, 3 to 200 * K)), 3 to listOf(0, 3))
    check("10 alarms + 2 groups: no step would change the views -> step 0 sent as is", f19Run(256 * K, false, 10, 2, mapOf(0 to 300 * K)), 0 to listOf(0))
    check("measuring fails at step 0 (-1): step 0 sent, nothing rebuilt", f19Run(256 * K, true, 40, 0, mapOf(0 to -1)), 0 to listOf(0))
    check("measuring fails after a step: that step sent", f19Run(256 * K, true, 40, 0, mapOf(0 to 300 * K, 1 to -1)), 1 to listOf(0, 1))
    fun gn(s: Int, near: Boolean, a: Int, g: Int): Int? = F19.gn?.let { runCatching { it.invokeWithArguments(WidgetRules, s, near, a, g) as Int }.getOrNull() }
    check("guardNext: 0 -> 1 with near / -> 2 without; 2 -> 3; 3 -> none", listOf(gn(0, true, 40, 0), gn(0, false, 40, 0), gn(2, false, 40, 0), gn(3, true, 60, 0)), listOf(1, 2, 3, -1))
    val host = f15Src("widget/WidgetHost.kt")
    check("WidgetHost: measured with Parcel (obtain, writeToParcel, dataSize, recycle), guarded by guardStep, ALARMS lists only",
        listOf("p = Parcel.obtain()", "rv.writeToParcel(p, 0)", "p.dataSize()", "p?.recycle()",
            "WidgetRules.guardStep(WidgetRules.PARCEL_BUDGET, plan.any { it.near }, alarms, groups) { s ->",
            "if (kind != WidgetKind.ALARMS || plan.none { it.list }) return assemble(").filter { !host.contains(it) }, emptyList<String>())
    check("WidgetHost: the QA log line \"parcel ALARMS #<id> bytes= entries= items= step=\"",
        host.contains("\"parcel ALARMS #\$id bytes=\$bytes entries=\$count \"") && host.contains("\"items=\${WidgetRules.listItems(alarms, groups, WidgetRules.guardCap(step))} step=\$step\""), true)
    check("WidgetHost: the guard never blocks an update (try / fallback to the unguarded views), no polling or timers",
        host.contains("return try { guarded(ctx, kind, id, d, opts, ink, plan) } catch (t: Throwable) {") &&
            listOf("postDelayed", "Handler(", "Timer(", "AlarmManager", "Thread.sleep").none { host.contains(it) }, true)
    check("WidgetHost: the map keyed at each entry's key, built at its build size",
        host.contains("map[SizeF(e.keyW.toFloat(), e.keyH.toFloat())] = build(ctx, kind, d, opts, ink, e.buildW, e.buildH, false, items)"), true)
    check("WidgetHost: the config screen's preview size = the first entry's BUILD size (the first primary, as before)",
        host.contains("fun sizes(kind: WidgetKind, o: Bundle?): List<Pair<Int, Int>> = entries(kind, o).map { it.buildW to it.buildH }"), true)
    // R-F18 N3: the stale comment
    check("WidgetRows: no \"editor, where the alarm is switched on / off\" (the editor has no on/off switch)",
        f15Src("widget/WidgetRows.kt").contains("where the alarm is switched on / off"), false)
}

// ---- 0.2.0 fix lane F20 (QA-EMU-14b MUST-1: the Sunrise screen's clock drew only 「下午」) ------------------------------
// MRG-F19 drew the Sunrise clock as ONE 72 sp TextView of Fmt.timeFull with maxLines = 1: 「下午 12:07」 is wider than the
// 608 px column (Pixel emulator, density 2.0), so it wrapped at the space and only line 1 — 「下午」 — was drawn (b/56b).
// F20 builds it like the ring screen: digits alone, fitted to the width (ui/x02/BigClock.fitSp, the real Paint in the
// app), the marker on its own 24 sp line above (zh) / below (EN). BigClock is reached through method handles on its
// INSTANCE (no reflection listing, F15), so this group compiles and runs on a tree without F20: there the clock is the
// MRG-F19 single line (only the first greedy line is drawn) and the "whole" checks fail on the zh 12 h cut.
// It is a MODEL (f20_fit.py prints the same tables): lane W2's Noto advances (F11_EM /
// F18_EM; unknown = 1 em; ~6 % wider than the measured weight-300 clock: EN "1:05 PM" 541 vs 510 px on b/70b), greedy
// breaks after a space and before / after CJK unless U+00A0 / U+2060 is next to it. Font scale: 'lin' = sp x scale
// (Android 12-13, minSdk 31, the worst case) and 'nl' = Android 14+'s non-linear curve (FontScaleConverterFactory table
// as recalled; its 13 sp points = F18's measured 20 / 25 dp). Cells = the Sunrise column (width - 56 dp): Pixel 304
// (measured), HyperOS 337 / Samsung 328 (estimates), a 320-dp phone 264.
object F20H {
    val cls: Class<*>? = runCatching { Class.forName("com.lulabs.wakelu.ui.x02.BigClock") }.getOrNull()
    val inst: Any? = cls?.let { runCatching { it.getField("INSTANCE").get(null) }.getOrNull() }
    val hParts = cls?.let { f17Handle(it, "parts", Triple::class.java, String::class.java, String::class.java, F18_Z) }
    val hFit = cls?.let { f17Handle(it, "fitSp", F18_F, String::class.java, F18_F, F18_F, F18_F, F18_F, F18_FN) }
    val hKeep = cls?.let { f17Handle(it, "keep", String::class.java, String::class.java) }
    val hJoin = cls?.let { f17Handle(it, "joinCjk", String::class.java, String::class.java) }
    val hKif = cls?.let { f17Handle(it, "keepIfFits", String::class.java, String::class.java, kotlin.jvm.functions.Function1::class.java) }
    val hClip = cls?.let { f17Handle(it, "clipLabel", String::class.java, String::class.java, kotlin.jvm.functions.Function1::class.java) }
    fun num(name: String): Float? = cls?.let { runCatching { it.getField(name).getFloat(null) }.getOrNull() }
    @Suppress("UNCHECKED_CAST")
    fun parts(d: String, m: String?, first: Boolean): Triple<String?, String, String?>? =
        hParts?.let { runCatching { it.invokeWithArguments(inst, d, m, first) as Triple<String?, String, String?> }.getOrNull() }
    fun fit(t: String, room: Float, mx: Float, mn: Float, step: Float, measure: (String, Float) -> Float): Float? =
        hFit?.let { runCatching { it.invokeWithArguments(inst, t, room, mx, mn, step, measure) as Float }.getOrNull() }
    fun keep(s: String): String? = hKeep?.let { runCatching { it.invokeWithArguments(inst, s) as String }.getOrNull() }
    fun join(s: String): String? = hJoin?.let { runCatching { it.invokeWithArguments(inst, s) as String }.getOrNull() }
    fun kif(s: String, fits: (String) -> Boolean): String? = hKif?.let { runCatching { it.invokeWithArguments(inst, s, fits) as String }.getOrNull() }
    fun clip(label: String, fits: (String) -> Boolean): String? = hClip?.let { runCatching { it.invokeWithArguments(inst, label, fits) as String }.getOrNull() }
}

val F20_EM: Map<Char, Double> = mapOf('\u2026' to 1.0)
fun f20Em(t: String): Double = t.sumOf { F20_EM[it] ?: F18_EM[it] ?: F11_EM[it] ?: 1.0 }
val F20_FROM = floatArrayOf(8f, 10f, 12f, 14f, 18f, 20f, 24f, 30f, 100f)
val F20_TO: Map<Float, FloatArray> = mapOf(
    1.15f to floatArrayOf(9.2f, 11.5f, 13.8f, 16.4f, 19.8f, 21.8f, 25.2f, 30f, 100f),
    1.3f to floatArrayOf(10.4f, 13f, 15.6f, 18.8f, 21.6f, 23.6f, 26.4f, 30f, 100f),
    1.5f to floatArrayOf(12f, 15f, 18f, 22f, 24f, 26f, 28f, 30f, 100f),
    1.8f to floatArrayOf(14.4f, 18f, 21.6f, 24.4f, 27.6f, 30.8f, 32.8f, 34.8f, 100f),
    2.0f to floatArrayOf(16f, 20f, 24f, 26f, 30f, 34f, 36f, 38f, 100f))
/** A size in sp drawn in dp at font scale [fs]: linear (Android 12-13) or Android 14+'s curve. */
fun f20Dp(sp: Float, fs: Float, lin: Boolean): Float {
    if (lin || fs == 1.0f) return sp * fs
    val to = F20_TO[fs] ?: return sp * fs
    if (sp <= F20_FROM[0]) return sp * to[0] / F20_FROM[0]
    for (i in 1 until F20_FROM.size) if (sp <= F20_FROM[i]) {
        val a = F20_FROM[i - 1]; val b = F20_FROM[i]
        return to[i - 1] + (sp - a) * (to[i] - to[i - 1]) / (b - a)
    }
    return sp
}
fun f20Cjk(c: Char): Boolean = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u9FFF' || c in '\uF900'..'\uFAFF'
fun f20CanBreak(s: String, i: Int): Boolean {
    val a = s[i - 1]; val b = s[i]
    if (b == ' ') return false
    if (a == ' ') return true
    if (a == '\u00A0' || a == '\u2060' || b == '\u00A0' || b == '\u2060') return false
    if (b in "？。，）」、" || a in "（「") return false
    return f20Cjk(a) || f20Cjk(b)
}
/** Greedy lines of [s] in [room] dp at [dpPerEm]; a segment wider than the room breaks by character; trailing spaces
 *  don't count (mirror of f20_fit.py lines()). */
fun f20Lines(s: String, room: Float, dpPerEm: Float): List<String> {
    val segs = ArrayList<String>(); var st = 0
    for (i in 1 until s.length) if (f20CanBreak(s, i)) { segs.add(s.substring(st, i)); st = i }
    segs.add(s.substring(st))
    val out = ArrayList<String>(); var cur = ""
    fun w(t: String) = f20Em(t.trimEnd(' ')) * dpPerEm
    for (g in segs) {
        if (cur.isNotEmpty() && w(cur + g) > room) { out.add(cur); cur = "" }
        if (cur.isEmpty() && w(g) > room) {
            for (ch in g) { if (cur.isNotEmpty() && w(cur + ch) > room) { out.add(cur); cur = "" }; cur += ch }
            continue
        }
        cur += g
    }
    if (cur.isNotEmpty()) out.add(cur)
    return out.map { it.trimEnd(' ') }
}
val F20_CELLS = listOf("Pixel emu 304 (meas.)" to 304f, "HyperOS 337 (est.)" to 337f, "Samsung 328 (est.)" to 328f, "320-dp phone 264" to 264f)
val F20_SCALES = listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)
/** (scale, linear?) pairs: at 1.0 both curves are the same, so once. */
val F20_FONTS: List<Pair<Float, Boolean>> = F20_SCALES.flatMap { fs -> if (fs == 1.0f) listOf(fs to false) else listOf(fs to false, fs to true) }
fun f20FontName(f: Pair<Float, Boolean>) = "${f.first}${if (f.second) " lin" else " nl"}"

/** The Sunrise clock as drawn: (text, sp) per visible line. With BigClock (F20): its parts + fitted digits, markers at
 *  MARKER_SP. Without (MRG-F19): the one 72 sp line of timeFull, maxLines 1 → only the first greedy line. */
fun f20Clock(d: String, m: String?, first: Boolean, room: Float, fs: Float, lin: Boolean): List<Pair<String, Float>> {
    val p = F20H.parts(d, m, first)
    if (p == null) {
        val full = if (m == null) d else if (first) "$m $d" else "$d $m"
        return listOf(f20Lines(full, room, f20Dp(72f, fs, lin)).first() to 72f)
    }
    val mk = F20H.num("MARKER_SP") ?: 24f
    val sp = F20H.fit(p.second, room, F20H.num("DIGITS_SP") ?: 72f, F20H.num("DIGITS_MIN_SP") ?: 32f, F20H.num("STEP_SP") ?: 2f) { t, s ->
        (f20Em(t) * f20Dp(s, fs, lin)).toFloat() } ?: 72f
    return listOfNotNull(p.first?.let { it to mk }, p.second to sp, p.third?.let { it to mk })
}
/** Whole = every line inside the room and the lines together are the whole time (marker + digits). */
fun f20Whole(lines: List<Pair<String, Float>>, d: String, m: String?, room: Float, fs: Float, lin: Boolean): Boolean =
    lines.all { f20Em(it.first) * f20Dp(it.second, fs, lin) <= room } &&
        lines.joinToString("") { it.first.replace(" ", "") }.let { j -> j == d + (m ?: "") || j == (m ?: "") + d }

fun f20ClockTests() {
    group = "f20-clock"
    val en = "values"; val zh = "values-zh-rTW"
    val am = f7Str(en, "strings_fmt.xml", "fmt_am")!!; val pm = f7Str(en, "strings_fmt.xml", "fmt_pm")!!
    val zam = f7Str(zh, "strings_fmt.xml", "fmt_am")!!; val zpm = f7Str(zh, "strings_fmt.xml", "fmt_pm")!!
    check("BigClock constants (DIGITS_SP, DIGITS_MIN_SP, STEP_SP, MARKER_SP = ring_activity.xml's 24 sp marker)",
        listOf("DIGITS_SP", "DIGITS_MIN_SP", "STEP_SP", "MARKER_SP").map { F20H.num(it) }, listOf(72f, 32f, 2f, 24f))
    check("parts zh 12 h: marker ABOVE the digits (Fmt.amPmFirst, RingActivity's ring_ampm_top)", F20H.parts("12:07", zpm, true), Triple(zpm, "12:07", null))
    check("parts EN 12 h: marker BELOW the digits (RingActivity's ring_ampm)", F20H.parts("12:55", pm, false), Triple(null, "12:55", pm))
    check("parts 24 h (no marker): digits only", F20H.parts("12:38", null, false), Triple(null, "12:38", null))
    // the vc14 case (b/56b) and its EN / 24 h siblings, Pixel emulator column, font 1.0
    check("MUST-1 Pixel 1.0 zh 「下午 12:07」: marker line + the whole digits at 72 sp (vc14 drew only 「下午」)",
        f20Clock("12:07", zpm, true, 304f, 1.0f, false), listOf(zpm to 24f, "12:07" to 72f))
    check("Pixel 1.0 EN \"12:55 PM\" (QA: thin margin at \"1:05 PM\"): digits 72 sp + PM below",
        f20Clock("12:55", pm, false, 304f, 1.0f, false), listOf("12:55" to 72f, pm to 24f))
    check("Pixel 1.0 24 h 「12:38」 (fit before too, b/63b): unchanged 72 sp", f20Clock("12:38", null, false, 304f, 1.0f, false), listOf("12:38" to 72f))
    val times = linkedMapOf(
        "zh12" to listOf("12:07" to zpm, "12:55" to zpm, "6:45" to zam, "10:00" to zam, "11:59" to zpm),
        "en12" to listOf("12:07" to pm, "12:55" to pm, "6:45" to am, "10:00" to am, "1:05" to pm),
        "24h" to listOf("12:38" to null, "06:45" to null, "23:59" to null, "00:00" to null))
    for ((cell, room) in F20_CELLS) for ((mode, ts) in times) {
        val cut = ArrayList<String>()
        for ((d, m) in ts) for (f in F20_FONTS) {
            val ls = f20Clock(d, m, mode == "zh12", room, f.first, f.second)
            if (!f20Whole(ls, d, m, room, f.first, f.second)) cut.add("${f20FontName(f)} $d → drawn 「${ls.joinToString(" / ") { it.first }}」")
        }
        check("$cell $mode: the clock is whole at every font 1.0-2.0 (nl + lin)", cut, emptyList<String>())
    }
    // sizes: 72 sp wherever 72 fits (no needless shrink), never below the 32 sp step in these cells
    for ((cell, room) in F20_CELLS) {
        val bad = ArrayList<String>()
        if (F20H.hFit == null) bad.add("no BigClock.fitSp") else for ((_, ts) in times) for ((d, _) in ts) for (f in F20_FONTS) {
            val sp = f20Clock(d, null, false, room, f.first, f.second).first().second
            val fits72 = f20Em(d) * f20Dp(72f, f.first, f.second) <= room
            if ((fits72 && sp != 72f) || sp < 32f || f20Em(d) * f20Dp(sp, f.first, f.second) > room) bad.add("${f20FontName(f)} $d=$sp")
        }
        check("$cell: digits at 72 sp wherever 72 fits, else the largest 2-sp step that fits (>= 32)", bad, emptyList<String>())
    }
    check("Pixel 2.0 lin (Android 12-13): \"12:07\" steps down to 58 sp (2.556 em x 2 x 58 = 296.5 <= 304; 60 = 306.7)",
        f20Clock("12:07", zpm, true, 304f, 2.0f, true), listOf(zpm to 24f, "12:07" to 58f))
    check("Pixel 2.0 nl (Android 14+, the emulator): 72 sp = 75.2 dp, \"12:07\" 192 dp: stays 72 sp",
        f20Clock("12:07", zpm, true, 304f, 2.0f, false), listOf(zpm to 24f, "12:07" to 72f))
    val m2: (String, Float) -> Float = { t, s -> (f20Em(t) * s * 2).toFloat() }
    check("fitSp: 58 / not laid out (room 0) = 72 / empty = 72 / tiny room 60 → ½-sp search 11.5 / room 1 → 1 sp floor",
        listOf(F20H.fit("12:07", 304f, 72f, 32f, 2f, m2), F20H.fit("12:07", 0f, 72f, 32f, 2f, m2), F20H.fit("", 304f, 72f, 32f, 2f, m2),
            F20H.fit("12:07", 60f, 72f, 32f, 2f, m2), F20H.fit("12:07", 1f, 72f, 32f, 2f, m2)), listOf(58f, 72f, 72f, 11.5f, 1f))
    // keep / joinCjk: AlarmCard.boldTail's rule (U+00A0 for spaces, U+2060 between CJK)
    check("keep: 「下午 12:12」 / \"in 4 min\" / 「4 分鐘後」 / \"12:55 PM\" never split",
        listOf("下午 12:12", "in 4 min", "4 分鐘後", "12:55 PM").map { F20H.keep(it) },
        listOf("下\u2060午\u00A012:12", "in\u00A04\u00A0min", "4\u00A0分\u2060鐘\u2060後", "12:55\u00A0PM"))
    check("keep / joinCjk idempotent", listOf("下午 12:12", "4 分鐘後").map { F20H.keep(F20H.keep(it) ?: "") == F20H.keep(it) } +
        listOf(F20H.join(F20H.join("下午 12:55 響鈴") ?: "") == F20H.join("下午 12:55 響鈴")), listOf(true, true, true))
    check("joinCjk: 「下午 12:55 響鈴」 → words joined, spaces stay break points", F20H.join("下午 12:55 響鈴"), "下\u2060午 12:55 響\u2060鈴")
    // line1 (24 sp, maxLines 2): the time and the Chinese word never split, two lines at most — every cell x font
    val l1en = f7Str(en, "strings_02.xml", "x02_sr_alarm_at")!!; val l1zh = f7Str(zh, "strings_02.xml", "x02_sr_alarm_at")!!
    for ((lang, tmpl, time) in listOf(Triple("en", l1en, "12:55 $pm"), Triple("zh", l1zh, "$zpm 12:55"))) {
        val bad = ArrayList<String>()
        for ((cell, room) in F20_CELLS) for (f in F20_FONTS) {
            val k = F20H.keep(time); val text = if (k == null) String.format(tmpl, time) else F20H.join(String.format(tmpl, k)) ?: ""
            val ls = f20Lines(text, room, f20Dp(24f, f.first, f.second)).map { it.replace('\u00A0', ' ').replace("\u2060", "") }
            val timeWhole = ls.any { it.contains(time) }
            val wordWhole = lang != "zh" || ls.any { it.contains("響鈴") }
            if (ls.size > 2 || !timeWhole || !wordWhole) bad.add("$cell ${f20FontName(f)}: ${ls.joinToString(" / ")}")
        }
        check("Sunrise line1 $lang \"${String.format(tmpl, time)}\": <= 2 lines, the time never split${if (lang == "zh") ", 「響鈴」 never split" else ""}", bad, emptyList<String>())
    }
    // line2 (24 sp, maxLines 2): label · countdown — the countdown is never cut; a long label gives way with "…"
    val dot = f7Str(en, "strings_02.xml", "x02_dot")!!
    val labels = listOf("en" to "Gym", "en" to "Morning workouts then the long walk home",
        "zh" to "健身", "zh" to "早上起床運動然後去健身房再回家吃早餐準備上班早上起床運動然後去健身房再回家吃早餐")
    check("line2 test labels: the long ones are LABEL_MAX (40) characters", labels.map { it.second.length }, listOf(3, 40, 2, 40))
    fun line2(label: String, until: String, room: Float, f: Pair<Float, Boolean>): List<String> {
        val ppe = f20Dp(24f, f.first, f.second)
        val k = F20H.kif(until) { f20Em(it) * ppe <= room }   // the Activity: line2.paint.measureText(it) <= w
        val text = if (k == null || F20H.hClip == null) String.format(dot, label, until) else {
            val l = F20H.clip(label) { f20Lines(String.format(dot, it, k), room, ppe).size <= 2 } ?: label
            if (l.isEmpty()) k else String.format(dot, l, k)
        }
        return f20Lines(text, room, ppe)
    }
    for (lang in listOf("en", "zh")) for (key in listOf("fmt_until_m", "fmt_until_now")) {
        val tmpl = f7Str(if (lang == "en") en else zh, "strings_fmt.xml", key)!!
        val until = if (key == "fmt_until_m") String.format(tmpl, 4) else tmpl
        val bad = ArrayList<String>(); val changedShort = ArrayList<String>()
        for ((cell, room) in F20_CELLS) for (f in F20_FONTS) for ((l, label) in labels) if (l == lang) {
            val ls = line2(label, until, room, f)
            val shown = ls.take(2).joinToString(" ") { it.replace('\u00A0', ' ').replace("\u2060", "") }
            if (ls.size > 2 || !shown.endsWith(until)) bad.add("$cell ${f20FontName(f)} ${label.take(8)}…: ${ls.take(2).joinToString(" / ")}${if (ls.size > 2) " [cut: ${ls.drop(2).joinToString(" / ")}]" else ""}")
            if (key == "fmt_until_m" && label.length <= 3 && !shown.startsWith("$label · ")) changedShort.add("$cell ${f20FontName(f)}: $shown")
        }
        check("Sunrise line2 $lang: label · \"$until\" — the countdown whole on the 2 drawn lines (40-character labels too)", bad, emptyList<String>())
        if (key == "fmt_until_m") check("Sunrise line2 $lang: a short label is shown whole (\"${labels.first { it.first == lang }.second} · …\")", changedShort, emptyList<String>())
    }
    val under = f7Str(en, "strings_fmt.xml", "fmt_until_now")!!
    check("keepIfFits: \"$under\" in one piece when it fits a line (Pixel 1.0: 8.4 em x 24 = 202 dp), as is when wider than the whole line (Pixel 2.0 lin: 403 > 304 dp, so it wraps at its spaces, never inside a word)",
        listOf(F20H.kif(under) { f20Em(it) * 24f <= 304f }, F20H.kif(under) { f20Em(it) * 48f <= 304f }), listOf(under.replace(' ', '\u00A0'), under))
    check("line2 Pixel 1.0 EN 40-character label: \"Morning workouts then / the long walk… · in 4 min\" (vc14 rule: \"… · in 4\" + cut \"min\")",
        line2("Morning workouts then the long walk home", "in 4 min", 304f, 1.0f to false).map { it.replace('\u00A0', ' ') },
        listOf("Morning workouts then", "the long walk\u2026 · in 4 min"))
    check("clipLabel: whole characters only (no half emoji), nothing fits → \"\", empty stays empty",
        listOf(F20H.clip("ab\uD83D\uDC4Dcd") { it.length <= 4 }, F20H.clip("ab\uD83D\uDC4Dcd") { it.length <= 6 }, F20H.clip("Gym") { false }, F20H.clip("") { false }),
        listOf("ab\u2026", "ab\uD83D\uDC4Dcd", "", ""))
    // source pins: the same helpers as RingActivity; the a11y text; the real measure; brightness / timing untouched
    val sr = f15Src("ui/x02/SunriseActivity.kt"); val ring = f15Src("alarm/RingActivity.kt")
    check("SunriseActivity: BigClock.parts on RingActivity.showClock's helpers (Fmt.time / amPm / amPmFirst); no timeFull clock line",
        listOf(sr.contains("BigClock.parts(Fmt.time(this, hour, minute), Fmt.amPm(this, hour), Fmt.amPmFirst(this))"),
            ring.contains("time.text = Fmt.time(this, now.hour, now.minute)") && ring.contains("val first = Fmt.amPmFirst(this)"),
            sr.contains("clock.text = Fmt.timeFull")), listOf(true, true, false))
    check("SunriseActivity: TalkBack reads the clock box once as the whole time (timeFull); children quiet",
        listOf(sr.contains("if (clockBox.contentDescription?.toString() != desc) clockBox.contentDescription = desc"),
            sr.contains("Ui.quiet(markTop, clock, markBottom)")), listOf(true, true))
    check("BigDigitsView: fitSp with the view's real Paint and the phone's sp → px (non-linear scaling included), maxLines 1",
        listOf("class BigDigitsView(ctx: Context) : TextView(ctx)", "probe.set(paint)",
            "BigClock.fitSp(text?.toString() ?: \"\", room, BigClock.DIGITS_SP, BigClock.DIGITS_MIN_SP, BigClock.STEP_SP)",
            "probe.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, s, dm)", "probe.measureText(t)",
            "gravity = Gravity.CENTER; fontFeatureSettings = \"tnum\"; maxLines = 1").filter { !sr.contains(it) }, emptyList<String>())
    check("SunriseActivity: line1 keeps the time + Chinese words whole; line2 = clipLabel on a StaticLayout (the view's line-break settings) + kept countdown",
        listOf("BigClock.joinCjk(getString(R.string.x02_sr_alarm_at, BigClock.keep(Fmt.timeFull(this, cur.alarm.hour, cur.alarm.minute))))",
            "BigClock.clipLabel(label) { fitsLines(line2, getString(R.string.x02_dot, it, inText), w) }",
            "val inText = if (w <= 0) until else BigClock.keepIfFits(until) { line2.paint.measureText(it) <= w }",
            "showLine2(label, if (ringAtMs > now) Fmt.until(this, ringAtMs - now) else getString(R.string.x02_sr_now))",
            "StaticLayout.Builder.obtain(text, 0, text.length, v.paint, w)", "return b.build().lineCount <= v.maxLines",
            ".setLineBreakStyle(v.lineBreakStyle).setLineBreakWordStyle(v.lineBreakWordStyle).build())").filter { !sr.contains(it) }, emptyList<String>())
    check("SunriseActivity: brightness / timing logic untouched (text layout only)",
        listOf("setBrightness(SunriseCurve.brightnessAt(elapsed, total))", "if (now >= ringAtMs + cur.ringMinutes.coerceAtLeast(1) * 60_000L) { close(); return }",
            "if (now - lastCheck >= RECHECK_MS) { recheck(); if (isFinishing) return }", "const val FRAME_MS = 1000L", "const val RECHECK_MS = 30_000L").filter { !sr.contains(it) }, emptyList<String>())
    check("SunriseActivity: the column scrolls when it can't fit (ScrollView + fillViewport, ring_activity.xml's pattern); the ink still follows each view's place on screen",
        listOf("val scroll = ScrollView(c).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }",
            "scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))", "root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))",
            "top += p0.top - p0.scrollY").filter { !sr.contains(it) } + listOf("root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))").filter { sr.contains(it) },
        emptyList<String>())
    check("StillUpActivity: \"time · label\" (18 sp, maxLines 2) ends with \"…\" instead of a silent cut",
        f15Src("ui/x02/StillUpActivity.kt").contains("what = Ui.text(c, null, 18f, R.color.x02_still_text_2, 400).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }"), true)
    // NIT-zh-1, the Sunrise heads-up only: 「鬧鐘下午 12:12」 tight, 「鬧鐘 12:12」 keeps its space (F17's X02Fmt.objText rule)
    val srEn = f7Str(en, "strings_02a.xml", "x02a_sr_text"); val srZh = f7Str(zh, "strings_02a.xml", "x02a_sr_text")
    check("x02a_sr_text: EN unchanged, zh tight before the time argument", listOf(srEn, srZh), listOf("%1\$s · alarm at %2\$s", "%1\$s · 鬧鐘%2\$s"))
    check("Sunrise heads-up zh: 12 h 「Gym · 鬧鐘下午 12:12」, 24 h 「Gym · 鬧鐘 12:12」 (X02Fmt.objText)",
        listOf("$zpm 12:12", "12:12").map { String.format(srZh ?: "", "Gym", X02Fmt.objText(it, true)) }, listOf("Gym · 鬧鐘$zpm 12:12", "Gym · 鬧鐘 12:12"))
    check("X02Notifs: the Sunrise heads-up time goes through X02Fmt.obj",
        f15Src("alarm/X02Notifs.kt").contains("ctx.getString(R.string.x02a_sr_text, label(ctx, a), X02Fmt.obj(ctx, Notifs.time(ctx, ringAt)))"), true)
}

/** F21: each `insetsController` use, with the text of its function before it (from the last `fun ` up to the use). */
fun f21Uses(src: String): List<Pair<Int, String>> =
    Regex("""\binsetsController\b|getInsetsController\(""").findAll(src).filter { m ->   // code only, not comments / KDoc
        val pre = src.substring(src.lastIndexOf('\n', m.range.first) + 1, m.range.first)
        !pre.contains("//") && !pre.trimStart().startsWith("*") && !pre.trimStart().startsWith("/*")
    }.map { m ->
        val start = src.lastIndexOf("fun ", m.range.first).coerceAtLeast(0)
        (src.substring(0, m.range.first).count { it == '\n' } + 1) to src.substring(start, m.range.first)
    }.toList()
/** F21: the decor view exists before this point of the function (setContentView, or a bare `window.decorView` statement). */
fun f21DecorReady(before: String): Boolean =
    before.contains("setContentView(") || Regex("""(?m)^\s*(\w+\.)?window\.decorView\s*(//.*)?$""").containsMatchIn(before)

fun f21InsetsTests() {
    group = "f21-insets"
    val files = java.io.File("app/src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    val uses = files.flatMap { f -> f21Uses(f.readText()).map { (ln, before) -> Triple(f.name, ln, f21DecorReady(before)) } }
    check("the scan sees the known insetsController users (Ui.edgeToEdge, StillUpActivity)",
        uses.map { it.first }.toSet().containsAll(setOf("Ui.kt", "StillUpActivity.kt")), true)
    check("QA-EMU-17b F-17b-1: no insetsController before the decor view exists (NPE on API 35 in DecorView.getWindowInsetsController)",
        uses.filter { !it.third }.map { "${it.first}:${it.second}" }, emptyList<String>())
    // the rule itself (so a future edit can't pass by accident)
    check("rule: a use right after setDecorFitsSystemWindows with no decor touch is NOT ready (the vc12-vc17 StillUpActivity order)",
        f21DecorReady("fun onCreate(b: Bundle?) {\n    super.onCreate(b)\n    window.setDecorFitsSystemWindows(false)\n    window."), false)
    check("rule: a bare window.decorView statement, or setContentView, makes it ready (Ui.edgeToEdge's R1 M1 pattern)",
        listOf(f21DecorReady("fun f() {\n        act.window.decorView\n        val c = act.window."),
            f21DecorReady("fun f() {\n    window.decorView   // installs the decor\n    window."),
            f21DecorReady("fun f() {\n    setContentView(build())\n    window."),
            f21DecorReady("fun f() {\n    window.decorView.removeCallbacks(r)\n    window.")), listOf(true, true, true, false))
    // StillUpActivity keeps its look: light (white) system-bar icons on its dark screen, edge to edge, shown over the lock screen
    val su = f15Src("ui/x02/StillUpActivity.kt")
    check("StillUpActivity: still edge to edge with light bar icons cleared (appearance 0 under the LIGHT_STATUS | LIGHT_NAVIGATION mask), over the lock screen",
        listOf("setShowWhenLocked(true)", "setTurnScreenOn(true)", "window.setDecorFitsSystemWindows(false)",
            "window.insetsController?.setSystemBarsAppearance(0,").filter { !su.contains(it) }, emptyList<String>())
}

// ---- 0.3.0 fix lane FX1 (the deep-link confirm card: QA-EMU-14b F16 item 5 + OBS-5, QA-EMU-16 FIND-1) ----------------
// Like F17+, every new app function is reached through a method handle / Class.forName, so the three groups compile and
// run on the unfixed Phase B tree too (the failing-first run: a missing function = a failed check, never a crash).
val FX1_CM: Class<*> = com.lulabs.wakelu.ui.x02.ConfirmMerge::class.java
val FX1_F1: Class<*> = kotlin.jvm.functions.Function1::class.java
fun fx1On(inst: Any?, h: java.lang.invoke.MethodHandle?, vararg a: Any?): Any? =
    if (h == null || inst == null) null else runCatching { h.invokeWithArguments(listOf(inst) + a.toList()) }.getOrNull()
fun fx1Cm(h: java.lang.invoke.MethodHandle?, vararg a: Any?): Any? = fx1On(com.lulabs.wakelu.ui.x02.ConfirmMerge, h, *a)
/** A card request for the pure checks: caller, request id, what it asks. */
data class Fx1Rq(val by: String, val rid: String, val what: String)
fun fx1Src(rel: String): String = runCatching { java.io.File(rel).readText() }.getOrDefault("")
/** The body of `fun <name>(` in [src] up to the first line that is just "    }" (a member function's end). */
fun fx1Fun(src: String, head: String): String {
    val i = src.indexOf(head); if (i < 0) return ""
    val j = src.indexOf("\n    }\n", i)
    return src.substring(i, if (j < 0) src.length else j)
}
fun fx1InOrder(body: String, vararg keys: String) = keys.map { body.indexOf(it) }.let { ix -> ix.all { it >= 0 } && ix.zipWithNext().all { (x, y) -> x < y } }

// fx1-rid (QA-EMU-14b F16 item 5, `b/41c-r2-twice.png`): the identical rid link again was listed twice ("Also: add
// 8:25 AM · QA-P4r · Weekends" under the same headline, Allow re-armed) and deduped only at Allow ("Done 1 of 2 — the
// rest didn't go through: already done earlier", one alarm added). A request repeated with the same (by, requestId) is
// the same request (External's dedupe key): X02Repo.requestFor hands out the waiting request's own token (the open card
// KEEPs: no second line, no re-arm, Allow counts 1 of 1) and the card folds any two waiting twins (the logged one wins).
fun fx1RidTests() {
    group = "fx1-rid"
    val M = com.lulabs.wakelu.ui.x02.ConfirmMerge
    val S = String::class.java
    val hKey = f17Handle(FX1_CM, "ridKey", S, S, S)
    fun key(by: String, rid: String): String? = fx1Cm(hKey, by, rid) as String?
    // ridKey: External's (by, requestId)
    check("ridKey: a request id gives a key", key("deeplink", "qa14b-r2")?.isNotEmpty(), true)
    check("ridKey: the same (by, rid) -> the same key", key("deeplink", "qa14b-r2") != null && key("deeplink", "qa14b-r2") == key("deeplink", "qa14b-r2"), true)
    check("ridKey: no request id -> \"\" (never the same as another request)", key("deeplink", ""), "")
    check("ridKey: another rid -> another key", key("deeplink", "a") != null && key("deeplink", "a") != key("deeplink", "b"), true)
    check("ridKey: another caller, same rid -> another key (ExternalRun: another source's id never blocks this one)",
        key("deeplink", "a") != null && key("deeplink", "a") != key("app:com.x", "a"), true)
    check("ridKey: no two (by, rid) pairs share a key (\"a\",\"b|c\" vs \"a|b\",\"c\")", key("a", "b|c") != null && key("a", "b|c") != key("a|b", "c"), true)
    val lp = runCatching { FX1_CM.getField("LOGGED_PREFIX").get(null) }.getOrNull()
        ?: runCatching { Class.forName("com.lulabs.wakelu.ui.x02.ConfirmMerge").getDeclaredField("LOGGED_PREFIX").get(null) }.getOrNull()
    check("LOGGED_PREFIX = X02Repo's \"seq:\" token prefix", lp to fx1Src("app/src/main/java/com/lulabs/wakelu/data/X02Repo.kt").contains("private const val SEQ = \"seq:\""),
        "seq:" to true)

    // twinOf: X02Repo.requestFor's rule
    val wC = runCatching { Class.forName("com.lulabs.wakelu.ui.x02.ConfirmMerge\$Waiting").getConstructor(S, S, java.lang.Long.TYPE) }.getOrNull()
    fun w(t: String, k: String, at: Long): Any? = wC?.let { runCatching { it.newInstance(t, k, at) }.getOrNull() }
    val hTwin = f17Handle(FX1_CM, "twinOf", S, List::class.java, S)
    fun twin(ws: List<Any?>, k: String): Any? = if (ws.any { it == null }) "no Waiting" else fx1Cm(hTwin, ws, k) ?: "null"
    val k1 = key("deeplink", "r1") ?: "k1"; val k2 = key("deeplink", "r2") ?: "k2"
    check("twinOf: a repeat of a waiting request -> its token", twin(listOf(w("t1", k1, 100L)), k1), "t1")
    check("twinOf: no request id -> a new request", twin(listOf(w("t1", "", 100L)), ""), "null")
    check("twinOf: nothing waiting -> a new request", twin(emptyList(), k1), "null")
    check("twinOf: another rid -> a new request", twin(listOf(w("t1", k1, 100L)), k2), "null")
    check("twinOf: two waiting twins -> the oldest (its 10 minutes aren't extended)", twin(listOf(w("t2", k1, 200L), w("t1", k1, 100L), w("t3", k2, 50L)), k1), "t1")

    // the real X02Repo.requestFor (pure in this path: the in-memory map, ConfirmMerge, UUID)
    val R = com.lulabs.wakelu.data.X02Repo
    fun add(label: String, rid: String, h: Int = 8, m: Int = 25) =
        com.lulabs.wakelu.backup.ExternalChange.Add(com.lulabs.wakelu.backup.AlarmSpec(hour = h, minute = m, label = label), requestId = rid)
    val q1 = runCatching { R.requestFor(add("QA-P4r", "fx1-qa14b-r2"), "deeplink") }.getOrNull()
    val q2 = runCatching { R.requestFor(add("QA-P4r", "fx1-qa14b-r2"), "deeplink") }.getOrNull()
    check("QA-EMU-14b F16 item 5: the identical rid link again -> the waiting request's own token", q1 != null && q2 == q1, true)
    check("... so the open card KEEPs (no second line, no rebuild, no re-arm)",
        if (q1 == null || q2 == null) null else M.plan(false, false, listOf(q1), listOf(q2)).act, com.lulabs.wakelu.ui.x02.ConfirmMerge.Act.KEEP)
    val q3 = runCatching { R.requestFor(add("QA-P4r", "fx1-qa14b-r2", 9, 0), "deeplink") }.getOrNull()
    check("same (by, rid) asking something else -> still that request (External would answer it DUPLICATE)", q1 != null && q3 == q1, true)
    val n1 = runCatching { R.requestFor(add("QA-P3c", ""), "deeplink") }.getOrNull()
    val n2 = runCatching { R.requestFor(add("QA-P3c", ""), "deeplink") }.getOrNull()
    check("no rid: the same link twice is two requests (as designed in F8)", n1 != null && n2 != null && n1 != n2, true)
    val o1 = runCatching { R.requestFor(add("QA-P4r", "fx1-qa14b-r2"), "app:com.example") }.getOrNull()
    check("another caller with the same rid -> its own request", o1 != null && o1 != q1, true)
    val r3 = runCatching { R.requestFor(add("QA-P5", "fx1-other"), "deeplink") }.getOrNull()
    check("another rid -> its own request", r3 != null && r3 != q1, true)

    // dedupeByRid: the card lists each request once
    val hDd = f17Handle(FX1_CM, "dedupeByRid", List::class.java, List::class.java, FX1_F1)
    val pKey: (Any?) -> String = { e -> ((e as Pair<*, *>).second as Fx1Rq).let { key(it.by, it.rid) ?: "" } }
    fun dd(vararg e: Pair<String, Fx1Rq>): List<String>? = (fx1Cm(hDd, e.toList(), pKey) as List<*>?)?.map { (it as Pair<*, *>).first as String }
    val a1 = Fx1Rq("deeplink", "r1", "add 8:25 QA-P4r"); val a2 = Fx1Rq("deeplink", "r2", "add 9:00 QA-P5")
    val nr = Fx1Rq("deeplink", "", "add 8:20 QA-P3c")
    check("dedupe: two waiting twins -> listed once, first place", dd("m1" to a1, "m2" to a1), listOf("m1"))
    check("dedupe: no rid -> both kept", dd("m1" to nr, "m2" to nr), listOf("m1", "m2"))
    check("dedupe: order kept, other requests untouched", dd("m1" to a1, "x" to a2, "m2" to a1, "y" to nr), listOf("m1", "x", "y"))
    check("dedupe: a logged twin (seq:) is the one listed, in the first one's place (only it can still go through)",
        dd("m1" to a1, "x" to a2, "seq:7" to a1), listOf("seq:7", "x"))
    check("dedupe: logged first, a memory twin later -> the logged one", dd("seq:7" to a1, "m1" to a1), listOf("seq:7"))
    check("dedupe: another caller with the same rid -> both", dd("m1" to a1, "m2" to a1.copy(by = "app:com.x")), listOf("m1", "m2"))
    check("dedupe: empty", dd(), emptyList<String>())

    // afterMerge / afterRecheck with the card's key (onNewIntent / recheck pass { keyOf(it) })
    val hAm = f17Handle(FX1_CM, "afterMergeKeyed", com.lulabs.wakelu.ui.x02.ConfirmMerge.Card::class.java, com.lulabs.wakelu.ui.x02.ConfirmMerge.Merged::class.java, List::class.java, Set::class.java, FX1_F1)
    val hAr = f17Handle(FX1_CM, "afterRecheckKeyed", com.lulabs.wakelu.ui.x02.ConfirmMerge.Card::class.java, List::class.java, List::class.java, Set::class.java, FX1_F1)
    val iKey: (Any?) -> String = { r -> (r as Fx1Rq).let { key(it.by, it.rid) ?: "" } }
    fun am(old: List<Pair<String, Fx1Rq>>, inc: List<Pair<String, Fx1Rq?>>, waiting: Set<String>): List<Any?>? {
        val ot = old.map { it.first }
        val plan = M.plan(false, false, ot, inc.map { it.first })
        val m = M.merged(plan, ot, old.map { it.second }, inc)
        val c = fx1Cm(hAm, m, ot, waiting, iKey) as com.lulabs.wakelu.ui.x02.ConfirmMerge.Card<*>? ?: return null
        return listOf(c.show, c.tokens, c.note)
    }
    check("QA 41c (two tokens, same rid): the twin joins nothing -> SAME (no rebuild, no \"added\" note, no re-arm)",
        am(listOf("t1" to a1), listOf("t2" to a1), setOf("t1", "t2")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.SAME, listOf("t1", "t2"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.NONE))
    check("another rid still merges (F8): REBUILD, ADDED",
        am(listOf("t1" to a1), listOf("t3" to a2), setOf("t1", "t3")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("t1", "t3"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.ADDED))
    check("a logged twin replaces the memory one: REBUILD with no note (it neither expired nor is it new)",
        am(listOf("m1" to a1), listOf("seq:7" to a1), setOf("m1", "seq:7")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("seq:7"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.NONE))
    check("F16 with a key: an old one ran out + a new one -> both notes (unchanged)",
        am(listOf("m1" to a1, "m2" to a2), listOf("m3" to nr), setOf("m1", "m3")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("m1", "m3"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.EXPIRED_ADDED))
    check("a twin + a new one in the same merge -> only the new one joins, ADDED",
        am(listOf("m1" to a1), listOf("m2" to a1, "m3" to a2), setOf("m1", "m2", "m3")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("m1", "m3"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.ADDED))
    fun ar(old: List<Pair<String, Fx1Rq>>, waiting: Set<String>): List<Any?>? {
        val c = fx1Cm(hAr, old.map { it.first }, old.map { it.second }, waiting, iKey) as com.lulabs.wakelu.ui.x02.ConfirmMerge.Card<*>? ?: return null
        return listOf(c.show, c.tokens, c.note)
    }
    check("re-check: a card holding twins -> listed once, no \"expired\" note", ar(listOf("a" to a1, "b" to a1), setOf("a", "b")),
        listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("a"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.NONE))
    check("re-check: the kept twin ran out, the other still waits -> it takes over, the note says expired",
        ar(listOf("a" to a1, "b" to a1, "c" to a2), setOf("b", "c")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD, listOf("b", "c"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.EXPIRED))
    check("re-check: all distinct and waiting -> SAME", ar(listOf("a" to a1, "c" to a2), setOf("a", "c")), listOf(com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.SAME, listOf("a", "c"), com.lulabs.wakelu.ui.x02.ConfirmMerge.Note.NONE))
    // random sweep: with the key, each listed request once; never empty while one waits; the kept one is waiting;
    // a logged twin always beats a memory one; with no rid the F16 rule is unchanged
    val rnd = Random(1110)
    var twice = 0; var lost = 0; var deadKept = 0; var memOverLogged = 0; var f16Diff = 0; val n = 3000
    val pool = listOf(a1, a2, Fx1Rq("deeplink", "r3", "x"), nr, Fx1Rq("app:com.x", "r1", "y"))
    for (i in 0 until n) {
        val k = 1 + rnd.nextInt(6)
        val toks = (0 until k).map { if (rnd.nextInt(3) == 0) "seq:$i-$it" else "m$i-$it" }
        val items = toks.map { pool[rnd.nextInt(pool.size)] }
        val waiting = toks.filter { rnd.nextInt(4) != 0 }.toSet()
        val c = fx1Cm(hAr, toks, items, waiting, iKey) as com.lulabs.wakelu.ui.x02.ConfirmMerge.Card<*>?
        if (c == null) { lost++; continue }
        val listed = if (c.show == com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD) c.tokens else toks.filter { it in waiting }
        val listedItems = listed.map { items[toks.indexOf(it)] }
        val keys = listedItems.map { iKey(it) }.filter { it.isNotEmpty() }
        if (c.show == com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD && keys.size != keys.toSet().size) twice++
        if (c.show == com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.EXPIRED && waiting.isNotEmpty()) lost++
        if (c.show == com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD && c.tokens.any { it !in waiting }) deadKept++
        if (c.show == com.lulabs.wakelu.ui.x02.ConfirmMerge.Show.REBUILD) for (t in c.tokens) {
            val kk = iKey(items[toks.indexOf(t)])
            if (kk.isNotEmpty() && !t.startsWith("seq:") && toks.any { o -> o != t && o in waiting && o.startsWith("seq:") && iKey(items[toks.indexOf(o)]) == kk }) memOverLogged++
        }
        val plain = M.afterRecheck(toks, items.map { it.copy(rid = "") }, waiting)
        val plainKeyed = fx1Cm(hAr, toks, items.map { it.copy(rid = "") }, waiting, iKey) as com.lulabs.wakelu.ui.x02.ConfirmMerge.Card<*>?
        if (plainKeyed == null || plain.show != plainKeyed.show || plain.tokens != plainKeyed.tokens || plain.note != plainKeyed.note) f16Diff++
    }
    check("sweep ($n): listed twice / a waiting one lost / a dead one kept / memory over logged / no-rid differs from F16",
        listOf(twice, lost, deadKept, memOverLogged, f16Diff), listOf(0, 0, 0, 0, 0))

    // source witnesses: the wiring
    val repo = fx1Src("app/src/main/java/com/lulabs/wakelu/data/X02Repo.kt")
    check("X02Repo.requestFor: purge, then the waiting twin (ConfirmMerge.twinOf) before a new token",
        fx1InOrder(fx1Fun(repo, "fun requestFor("), "purge(now)", "ConfirmMerge.twinOf(", "UUID.randomUUID()"), true)
    check("X02Repo.requestFor: only confirm-first (seq 0) requests are twins", fx1Fun(repo, "fun requestFor(").contains("pending.values.filter { it.seq == 0L }"), true)
    check("X02Repo.pendingRequest: the same purge rule", fx1Fun(repo, "fun pendingRequest(").contains("purge(now)"), true)
    val jobs = fx1Src("app/src/main/java/com/lulabs/wakelu/link/LinkJobs.kt")
    check("LinkJobs.ended: a 7301 run's own retry skips the pending-7301 check (QE1 SHOULD-1)",
        fx1Fun(jobs, "internal fun ended(").contains("afterRun(ctx, r, ownNowRun = id == ID_NOW)"), true)
    check("LinkJobs.later: the pending-7301 check only when not the run's own retry",
        fx1InOrder(fx1Fun(jobs, "private fun later("), "if (ID_NOW in running)", "if (!ownNowRun) {", "getPendingJob(ID_NOW)", "schedule(ctx, ID_NOW, reason, latencyMs)"), true)
    check("LinkJobs.afterRun: the app-open sync (Link.kt) keeps the pending-7301 check (default false)",
        jobs.contains("fun afterRun(ctx: Context, r: LinkSync.Result, ownNowRun: Boolean = false)"), true)
    check("X02Repo.pendingRequest: never an agent's approval (FX2 N5: those belong to Link's own Allow/Deny)",
        fx1Fun(repo, "fun pendingRequest(").contains("if (c.by.startsWith(\"agent:\")) return null"), true)
    val act = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/x02/DeepLinkConfirmActivity.kt")
    check("onCreate: the card's first list goes through ConfirmMerge.dedupeByRid", fx1Fun(act, "override fun onCreate(").contains("ConfirmMerge.dedupeByRid("), true)
    check("onNewIntent: afterMerge with the card's key", fx1Fun(act, "override fun onNewIntent(").contains("ConfirmMerge.afterMerge(m, tokens, waitingOf(tokens) + fresh.filter { it.second != null }.map { it.first }) { keyOf(it) }"), true)
    check("recheck: afterRecheck with the card's key", fx1Fun(act, "private fun recheck(").contains("ConfirmMerge.afterRecheck(tokens, pendings, waitingOf(tokens)) { keyOf(it) }"), true)
    check("keyOf = ConfirmMerge.ridKey(by, requestId)", act.contains("private fun keyOf(p: X02Pending): String = ConfirmMerge.ridKey(p.by, p.change.requestId)"), true)
}

// fx1-fit (QA-EMU-16 FIND-1, `60-card-bulk1.png`): with 17 requests the note, Allow and Don't allow were
// below the screen edge. CardFit.split shares the card's room: buttons always whole (outside the split), the info (note,
// body, "Asked at") whole when it can, the list keeping at least its headline, each cut part scrolling.
fun fx1FitTests() {
    group = "fx1-fit"
    val I = Int::class.javaPrimitiveType!!
    val cf = runCatching { Class.forName("com.lulabs.wakelu.ui.x02.CardFit") }.getOrNull()
    val inst = runCatching { cf?.getField("INSTANCE")?.get(null) }.getOrNull()
    val splitC = runCatching { Class.forName("com.lulabs.wakelu.ui.x02.CardFit\$Split") }.getOrNull()
    val h = if (cf == null || splitC == null) null else f17Handle(cf, "split", splitC, I, I, I, I)
    fun sp(a: Int, l: Int, i: Int, m: Int): List<Any?>? {
        val r = fx1On(inst, h, a, l, i, m) ?: return null
        return listOf("getList", "getInfo", "getListScrolls", "getInfoScrolls").map { g -> runCatching { r.javaClass.getMethod(g).invoke(r) }.getOrNull() }
    }
    check("fits -> both whole, nothing scrolls (the card looks as before)", sp(500, 200, 150, 60), listOf(200, 150, false, false))
    check("exactly fits -> both whole", sp(350, 200, 150, 60), listOf(200, 150, false, false))
    check("17 requests (list 791, info 110, room 450 dp): info whole, the list scrolls", sp(450, 791, 110, 48), listOf(340, 110, true, false))
    check("tight (room 150): the list keeps its headline (48), the info the rest and scrolls", sp(150, 791, 300, 48), listOf(48, 102, true, true))
    check("very tight (room 60): the headline cap is half the room", sp(60, 791, 300, 48), listOf(30, 30, true, true))
    check("a short list never takes more than it needs", sp(150, 40, 300, 48), listOf(40, 110, false, true))
    check("no room -> 0 / 0 (never negative)", sp(-20, 300, 100, 48), listOf(0, 0, true, true))
    // invariants over a sweep
    var over = 0; var notNatural = 0; var infoLow = 0; var listLow = 0; var flags = 0; var neg = 0; var cnt = 0; var missing = 0
    for (a in listOf(-10, 0, 1, 30, 59, 120, 151, 300, 451, 700, 1200)) for (l in listOf(0, 1, 47, 48, 200, 791, 2000))
        for (i in listOf(0, 1, 38, 110, 300, 800)) for (m in listOf(0, 1, 48, 120)) {
            cnt++
            val r = sp(a, l, i, m); if (r == null) { missing++; continue }
            val ls = r[0] as Int; val ins = r[1] as Int
            val av = Math.max(0, a)
            if (ls < 0 || ins < 0) neg++
            if (l + i <= av) { if (ls != l || ins != i) notNatural++ }
            else {
                if (ls + ins > av) over++
                val keep = minOf(l, m, av / 2)
                if (ins != minOf(i, av - keep)) infoLow++
                if (ls < keep) listLow++
            }
            if ((r[2] as Boolean) != (ls < l) || (r[3] as Boolean) != (ins < i)) flags++
        }
    check("sweep ($cnt): missing / over the room / fitting not natural / info not first / list under its headline / flags / negative",
        listOf(missing, over, notNatural, infoLow, listLow, flags, neg), listOf(0, 0, 0, 0, 0, 0, 0))
    // an ESTIMATE model of the QA shapes (dp; text line = sp x scale x 1.17, x 1.1 spacing for the note/body): a 360 x 640
    // dp phone, portrait and landscape, font 1.0 / 1.5 / 2.0, 17 requests, the longest note (both lines) and the silence
    // body: the buttons are whole and on screen (by construction, card <= cap), and at least the note's first line shows.
    fun line(size: Float, s: Float, k: Float = 1f) = size * s * 1.17f * k
    var bad = 0; var cases = 0
    for ((wDp, hDp) in listOf(360 to 640, 640 to 360)) for (s in listOf(1.0f, 1.5f, 2.0f)) {
        cases++
        val textW = Math.min(wDp - 32, 400) - 48
        fun lines(chars: Int, size: Float) = Math.max(1, Math.ceil(chars * size * s * 0.52 / textW).toInt())
        val list = line(20f, s) * lines(44, 20f) + 16 * (6 + line(16f, s) * lines(40, 16f))
        val info = line(15f, s, 1.1f) * (lines(45, 15f) + lines(60, 15f)) + 10 + line(15f, s, 1.1f) * lines(80, 15f) + 6 + line(14f, s) * lines(24, 14f)
        val btn = Math.max(48f, line(15f, s) + 20f) + 20f
        val cap = hDp - 24 - 48 - 24   // status bar, nav bar (3-button, worst), 12 dp margins x 2
        val a = (cap - 40 - btn - 10).toInt()
        val r = sp(a, list.toInt(), info.toInt(), line(20f, s).toInt() * lines(44, 20f)) ?: run { bad++; null } ?: continue
        val total = 40 + (r[0] as Int) + (r[1] as Int) + btn + 10
        if (total > cap + 0.5f || (r[1] as Int) < Math.min(info.toInt(), line(15f, s, 1.1f).toInt())) bad++
    }
    check("est. model ($cases shapes: 360x640 portrait + landscape, font 1.0-2.0, 17 requests): buttons whole, the note's first line shown", bad, 0)
    // source witnesses: the card is built from the three parts
    val act = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/x02/DeepLinkConfirmActivity.kt")
    val build = fx1Fun(act, "private fun build("); val exp = fx1Fun(act, "private fun buildExpired(")
    check("build: the headline + \"Also:\" lines go to the list part, the note / body / Asked at to the info part",
        listOf("requests.addView(title", "requests.addView(Ui.text(c, line", "info.addView(Ui.text(c, note", "info.addView(Ui.text(c, body", "info.addView(Ui.text(c, getString(R.string.x02_dl_asked")
            .filter { !build.contains(it) }, emptyList<String>())
    check("build + buildExpired: no view added to the card except through fillCard; the card placed by cardLp",
        listOf(build, exp).map { b -> !b.contains("card.addView(") && b.contains("fillCard(card, ") && b.contains("root.addView(card, cardLp())") }, listOf(true, true))
    val fill = fx1Fun(act, "private fun fillCard(")
    check("fillCard: list part, info part, then the buttons OUTSIDE any ScrollView (pinned)",
        fx1InOrder(fill, "card.addView(ls,", "card.addView(inf,", "card.addView(buttons,") && fill.contains("val ls = part(list); val inf = part(info)"), true)
    val col = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/x02/ConfirmCardFit.kt")
    val om = fx1Fun(col, "override fun onMeasure(").let { it.substring(it.indexOf("b.measure(").coerceAtLeast(0)) }
    check("ConfirmCardColumn.onMeasure: buttons measured whole, then CardFit.split sets the two parts' heights, then the column",
        fx1InOrder(om, "b.measure(", "CardFit.split(cap - fixed", "(ls.layoutParams as LayoutParams).height = s.list",
            "(inf.layoutParams as LayoutParams).height = s.info", "super.onMeasure("), true)
    check("parts scroll with a fading edge; Don't allow keeps the default focus", act.contains("isVerticalFadingEdgeEnabled = true") &&
        build.contains("deny.isFocusedByDefault = true"), true)
}

// fx1-recents (QA-EMU-14b OBS-5, `b/logs/l25-zh-expired.txt`: the backgrounded card destroyed 0.35 s after
// SunriseActivity's window started): the confirm screen is a normal Recents task now; the ring / Sunrise / Still-up
// screens are unchanged (singleInstance, own hidden task, over the lock screen, closing themselves).
fun fx1RecentsTests() {
    group = "fx1-recents"
    val man = fx1Src("app/src/main/AndroidManifest.xml")
    fun tag(name: String): String = Regex("<activity\\s[^>]*android:name=\"" + Regex.escape(name) + "\"[^>]*>").find(man)?.value ?: ""
    val card = tag(".ui.x02.DeepLinkConfirmActivity")
    check("the confirm activity is declared", card.isNotEmpty(), true)
    check("OBS-5: the confirm screen is NOT excludeFromRecents (a hidden task is removed once a newer hidden one opens)",
        card.contains("excludeFromRecents"), false)
    check("OBS-5: an answered card leaves Recents with its task (autoRemoveFromRecents)", card.contains("android:autoRemoveFromRecents=\"true\""), true)
    check("OBS-5: a waiting card is never restored after a reboot (persistNever: its request lived in memory)",
        card.contains("android:persistableMode=\"persistNever\""), true)
    check("unchanged: singleTop + taskAffinity \"\" (F8's merge), not exported, not over the lock screen",
        listOf(card.contains("android:launchMode=\"singleTop\""), card.contains("android:taskAffinity=\"\""), card.contains("android:exported=\"false\""),
            card.contains("showWhenLocked"), card.contains("turnScreenOn")), listOf(true, true, true, false, false))
    for (n in listOf(".alarm.RingActivity", ".ui.x02.SunriseActivity", ".ui.x02.StillUpActivity")) {
        val t = tag(n)
        check("unchanged $n: singleInstance, own hidden task (taskAffinity \"\", excludeFromRecents), over the lock screen, screen on",
            listOf("android:launchMode=\"singleInstance\"", "android:taskAffinity=\"\"", "android:excludeFromRecents=\"true\"",
                "android:showWhenLocked=\"true\"", "android:turnScreenOn=\"true\"", "android:exported=\"false\"").filter { !t.contains(it) }, emptyList<String>())
    }
    val act = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/x02/DeepLinkConfirmActivity.kt")
    val code = act.lines().filter { val s = it.trimStart(); !s.startsWith("*") && !s.startsWith("//") && !s.startsWith("/*") }.map { it.substringBefore("//") }
    check("the confirm screen closes with finishAndRemoveTask (answered, expired OK, nothing asked): no bare finish() left",
        listOf(code.count { Regex("""(?<![A-Za-z])finish\(\)""").containsMatchIn(it) }, code.count { it.contains("finishAndRemoveTask()") }), listOf(0, 3))
    val decide = fx1Fun(act, "private fun decide(")
    check("decide: every request answered, then the task removed (its last line)",
        decide.indexOf("for (t in tokens) results.add(").let { it >= 0 && it < decide.lastIndexOf("finishAndRemoveTask()") } &&
            decide.trimEnd().endsWith("finishAndRemoveTask()   // FX1: the card is a Recents task now — an answered one leaves Recents with it"), true)
    // the screens the fix must not disturb still close themselves and keep their Back rule
    val ring = f15Src("alarm/RingActivity.kt"); val sr = f15Src("ui/x02/SunriseActivity.kt"); val su = f15Src("ui/x02/StillUpActivity.kt")
    check("ring / Sunrise / Still-up still close with finishAndRemoveTask", listOf(ring, sr, su).map { it.contains("finishAndRemoveTask()") }, listOf(true, true, true))
    check("ring + Still-up still block Back; Sunrise allows it (no override)",
        listOf(ring.contains("override fun onBackPressed() { /* blocked"), su.contains("override fun onBackPressed() { /* blocked"), sr.contains("override fun onBackPressed")),
        listOf(true, true, false))
    check("ring / Sunrise / Still-up still setShowWhenLocked + setTurnScreenOn", listOf(ring, sr, su).map { it.contains("setShowWhenLocked(true)") && it.contains("setTurnScreenOn(true)") },
        listOf(true, true, true))
}

// ---- 1.0 lane FXC (Link carry-overs, Nov 10 2026) -------------------------------------------------------------------
// SHOULD-R1 (QR2: HyperOS + battery optimization ON: 3/3 background push pings never woke Wakelu; the changes
// waited 10m44s / 9m32s / 8m10s, until the app was opened): the periodic safety sync is 6 h only when push works AND
// the phone can trust it (link/LinkReliability.kt PushTrust, JVM-tested in linkjvm group "fxc"); else 30 min. These
// source witnesses keep the Android wiring (a later merge must not drop it). Text only: compiles on any tree.
fun fxcLinkTests() {
    group = "fxc-link"
    val jobs = fx1Src("app/src/main/java/com/lulabs/wakelu/link/LinkJobs.kt")
    val sync = fx1Src("app/src/main/java/com/lulabs/wakelu/link/LinkSync.kt")
    val push = fx1Src("app/src/main/java/com/lulabs/wakelu/link/PushClient.kt")
    val ui = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/link/LinkSettingsActivity.kt")
    check("LinkJobs.ensurePeriodic: PushTrust's verdict on this phone before the 6 h interval (SHOULD-R1)",
        fx1InOrder(fx1Fun(jobs, "fun ensurePeriodic("), "val why = if (withPush) LinkDevice.why(ctx, LinkStore.read(ctx)) else PushTrust.Why.NONE",
            "val period = PushTrust.periodMs(withPush, why == PushTrust.Why.NONE)", "s.schedule(JobInfo.Builder(ID_PERIODIC"), true)
    val dev = jobs.substringAfter("object LinkDevice", "").substringBefore("class LinkJobService")
    check("LinkDevice.signals: battery exemption, background restriction, RESTRICTED bucket, Xiaomi family (local calls only)",
        listOf("isIgnoringBatteryOptimizations(ctx.packageName)", "isBackgroundRestricted", "UsageStatsManager.STANDBY_BUCKET_RESTRICTED",
            "HealthChecks.isXiaomi()").map { dev.contains(it) } + listOf("LinkClient", "openConnection", "URL(").map { !dev.contains(it) },
        List(7) { true })
    check("LinkSync.run: a missed push is noted before serverPush, the period re-set at the end of the run",
        fx1InOrder(fx1Fun(sync, "fun run(ctx0: Context"), "missedPush(ctx, cmds, phoneNow)", "serverPush(ctx, cmds.push, phoneNow)",
            "LinkJobs.ensurePeriodic(ctx, withPush = PushPolicy.working(LinkStore.read(ctx)))"), true)
    check("LinkPushEntry.onSyncPing: the ping time is kept (PushTrust.pinged)",
        fx1Fun(push, "fun onSyncPing(").contains("PushTrust.pinged(PushPolicy.onPing(it), System.currentTimeMillis())"), true)
    check("Link screen push line: PushTrust.line (checking / on / may not reach this phone / off; QE1 NIT-1 + SHOULD-R1)",
        listOf("PushTrust.line(st, why, System.currentTimeMillis())", "R.string.fxc_link_push_checking", "R.string.fxc_link_push_unsure").map { ui.contains(it) },
        listOf(true, true, true))
}

// ---- 1.0 lane FXW (alarm widgets: FIND-2, FIND-3 + NIT-C, NIT-D / 0.2 OBS-3, NIT 2.7, NIT-B, NIT-A, R-F18 N5) -------
// Every new app function is reached by reflection / method handles (Class.forName, f17Handle), so the group compiles and
// runs on the 0.4.0 vc23 classes too — the failing-first run (record: fxw/record.md). Pure rules only (WidgetFx,
// WidgetCues); the measuring (WidgetFit, real font) and the context wrapping are device paths, covered here by source
// witnesses + the dp math in the record.
fun fxwFx(): Pair<Class<*>?, Any?> {
    val c = runCatching { Class.forName("com.lulabs.wakelu.widget.WidgetFx") }.getOrNull()
    return c to runCatching { c?.getField("INSTANCE")?.get(null) }.getOrNull()
}
fun fxwCall(inst: Any?, h: java.lang.invoke.MethodHandle?, vararg a: Any?): Any? =
    if (inst == null || h == null) "MISSING" else runCatching { h.invokeWithArguments(inst, *a) }.getOrElse { "THREW ${it.javaClass.simpleName}" }

fun fxwTests() {
    group = "fxw"
    val (fx, inst) = fxwFx()
    val S = String::class.java; val F = F18_F; val BZ = F18_Z; val L = List::class.java
    check("WidgetFx exists (1.0 FXW pure rules)", fx != null && inst != null, true)

    // ---- FIND-2 (QA-EMU-vc16 L299-L324, 3 of 3): the per-app language survives a redraw with no screen alive ----------
    val merge = fx?.let { f17Handle(it, "mergeLocales", S, S, S) }
    fun mg(app: String, cfg: String) = fxwCall(inst, merge, app, cfg)
    check("FIND-2 vc16: app zh-TW, process config en-US (no screen alive) -> zh first", mg("zh-TW", "en-US"), "zh-TW,en-US")
    check("FIND-2: app zh-Hant-TW, config with a screen alive -> unchanged (wrap is then a no-op)", mg("zh-Hant-TW", "zh-Hant-TW,en-US"), "zh-Hant-TW,en-US")
    check("FIND-2: no per-app language (follow the system) -> the config list unchanged", mg("", "en-US,zh-TW"), "en-US,zh-TW")
    check("FIND-2: repeats dropped case-insensitively, the app's spelling first", mg("zh-tw,en-US", "en-us,ja-JP"), "zh-tw,en-US,ja-JP")
    check("FIND-2: blanks / stray commas ignored", mg(" zh-TW , ", ""), "zh-TW")
    val app = f15Src("WakeluApp.kt"); val host = f15Src("widget/WidgetHost.kt"); val loc = f15Src("widget/WidgetLocale.kt")
    check("FIND-2: the redraw key uses the per-app languages (WakeluApp.refreshWidgetsIfConfigChanged)",
        app.contains("com.lulabs.wakelu.widget.WidgetLocale.tags(this).ifEmpty { c.locales.toLanguageTags() }"), true)
    val iWrap = host.indexOf("val app = WidgetLocale.wrap(base)"); val iLoad = host.indexOf("val d = WidgetData.load(app)")
    check("FIND-2: WidgetHost.updateAll draws with the wrapped context (before WidgetData.load)", iWrap in 0 until iLoad, true)
    check("FIND-2: the gallery / generated previews too (renderOne)", host.contains("val ctx = WidgetLocale.wrap(ctx0)"), true)
    check("FIND-2: WidgetLocale reads the app's own LocaleManager setting and wraps with createConfigurationContext",
        listOf("applicationLocales", "createConfigurationContext(c)", "WidgetFx.mergeLocales(appTags(ctx), cur)", "catch (t: Throwable) { ctx }")
            .filter { !loc.contains(it) }, emptyList<String>())
    val wsrc = f17WidgetSources()
    check("FIND-2: every widget redraw goes through updateAll (one updateAppWidget call, WidgetHost.update only from updateAll)",
        listOf(wsrc.values.sumOf { Regex("""\.updateAppWidget\(""").findAll(it).count() },
            Regex("""\bupdate\(app, mgr, k, ids, d\)""").findAll(host).count()), listOf(1, 1))

    // ---- FIND-3 (zh 2.0 Next 2x1: 「3小時後」 cut) + NIT-C (en 2.0: the last "m" on the corner) -------------------------
    val corner = fx?.let { f17Handle(it, "cornerH", F, F, F) }
    fun ch(r: Float, x: Float) = (fxwCall(inst, corner, r, x) as? Float)?.let { Math.round(it * 100) / 100f }
    check("cornerH: radius 29 dp at x = 10 dp -> 7.09 dp (vc16 zh200 crop: the \"3\" sat inside it)", ch(29f, 10f), 7.09f)
    check("cornerH: x = 9 dp -> 8.0 dp (NIT-C: \"in 3h 29m\" ended 9 dp from the right edge)", ch(29f, 9f), 8.0f)
    check("cornerH: past the radius / no radius / at the edge", listOf(ch(29f, 29f), ch(29f, 40f), ch(0f, 3f), ch(29f, 0f)), listOf(0f, 0f, 0f, 29f))
    val clear = fx?.let { f17Handle(it, "subLineClear", BZ, F, F, F, F, F, F, F, F, F, F, F, F, F) }
    // (h, topH, gap, lineH, topInk, inkFirst, inkAll, inkLast, startX, midX, endX, r, edgeMin) — vc16 Pixel 2x1 124 x 63 dp
    fun cl(vararg v: Float) = fxwCall(inst, clear, *v.toTypedArray())
    // zh 2.0 as drawn on vc16: time row 66 px = 33 dp, +1, 「3小時後」 58 px = 29 dp -> 63 dp = the card: no air; the "3"'s
    // ink ends ~4.8 dp above its box bottom, the corner there is 7.09 dp tall -> cut (the bug)
    check("FIND-3 vc16 zh 2.0 12 sp: not clear (no air, \"3\" in the corner)", cl(63f, 33f, 1f, 29f, 4f, 4.8f, 0.3f, 0.3f, 10f, 23.7f, 60f, 29f, 0.5f), false)
    // the same at 10 sp (line 24.2 dp, ink 4.0): air 2.4 + 4.0 = 6.4 < 7.09 -> still not clear -> the line is hidden
    check("FIND-3 zh 2.0 10 sp: still not clear -> WidgetNext hides the line (whole or absent)", cl(63f, 33f, 1f, 24.2f, 4f, 4.0f, 0.25f, 0.25f, 10f, 21.4f, 70f, 29f, 0.5f), false)
    // zh 1.0 (time row 33, line 14.5 dp, \"3\" ink 2.4): air 7.25 -> 9.65 >= 7.09 -> drawn as before
    check("FIND-3 zh 1.0: clear (air 7.25 dp) -> unchanged", cl(63f, 33f, 1f, 14.5f, 4f, 2.4f, 0.15f, 0.15f, 10f, 16.9f, 80f, 29f, 0.5f), true)
    // NIT-C en 2.0 no switch: air 0.9 dp, the last "m" ink 5.0 dp above its box bottom, 9 dp from the right edge (8.0)
    check("NIT-C vc16 en 2.0: the last glyph on the bottom-right corner -> not clear", cl(63f, 33f, 1f, 27.2f, 8f, 7.0f, 5.0f, 5.0f, 10f, 22f, 9f, 29f, 0.5f), false)
    check("NIT-C: the same line ending 14 dp in -> clear", cl(63f, 33f, 1f, 27.2f, 8f, 7.0f, 5.0f, 5.0f, 10f, 22f, 14f, 29f, 0.5f), true)
    check("subLineClear: a block taller than the card is never clear", cl(40f, 30f, 1f, 14f, 9f, 9f, 9f, 9f, 30f, 40f, 40f, 0f, 0f), false)
    check("subLineClear: the radius is capped at half the card (r 40 on a 30 dp card)", cl(30f, 10f, 1f, 9f, 0f, 0f, 0f, 0f, 20f, 25f, 20f, 40f, 0.5f), true)
    val lsp = fx?.let { f17Handle(it, "largestSp", Float::class.javaObjectType, F, F, kotlin.jvm.functions.Function1::class.java) }
    check("largestSp: 0.5 sp steps from the top / none -> null", listOf(fxwCall(inst, lsp, 12f, 10f, { s: Float -> s <= 11.2f }),
        fxwCall(inst, lsp, 12f, 10f, { _: Float -> false }), fxwCall(inst, lsp, 12f, 10f, { _: Float -> true })), listOf(11f, null, 12f))
    val nx = f15Src("widget/WidgetNext.kt"); val fit = f15Src("widget/WidgetFit.kt")
    check("FIND-3: the 2x1 sub line goes through bottomSafe (whole inside the card, smaller, or hidden by putSub)",
        listOf("putSub(ctx, rv, bottomSafe(ctx, sub(ctx, d, at, on, inner, label, cues, dayless, named, shortDay(ctx, d, at)),",
            "WidgetFx.subLineClear(h.toFloat(), topH, SUB_GAP2,", "val r = WidgetFit.cornerRadius(ctx)",
            "return if (sp == null) WidgetFit.Fit(t, f.sp, false) else WidgetFit.Fit(t, sp, true)").filter { !nx.contains(it) }, emptyList<String>())
    check("FIND-3: the card radius is the one w_bg is drawn with", fit.contains("android.R.dimen.system_app_widget_background_radius") &&
        f7Res("drawable", "w_bg.xml").contains("@android:dimen/system_app_widget_background_radius"), true)
    check("FIND-3: START2 / SUB_GAP2 = widget_next_2.xml (paddingStart 10dp, w_n_sub marginTop 1dp)",
        f7Res("layout", "widget_next_2.xml").let { it.contains("android:paddingStart=\"10dp\"") && it.contains("android:layout_marginTop=\"1dp\"") } &&
            nx.contains("private const val START2 = 10f") && nx.contains("private const val SUB_GAP2 = 1f"), true)

    // ---- NIT-D (QA-EMU-vc16 L351/L375) + 0.2 OBS-3: never a bare "Paused" -----------------------------------------------
    val pf = fx?.let { f17Handle(it, "pauseForms", L, S, S, S, S) }
    @Suppress("UNCHECKED_CAST") fun forms(a: String, b: String, c: String, e: String) = fxwCall(inst, pf, a, b, c, e) as? List<String>
    val enW = f7Str("values", "strings_widget.xml", "w_paused") ?: "?"; val zhW = f7Str("values-zh-rTW", "strings_widget.xml", "w_paused") ?: "?"
    val enR = f7Str("values", "strings_10fxw.xml", "w10_resumes") ?: "?"; val zhR = f7Str("values-zh-rTW", "strings_10fxw.xml", "w10_resumes") ?: "?"
    val enBare = f7Str("values", "strings_widget.xml", "w_paused_x") ?: "Paused"; val zhBare = f7Str("values-zh-rTW", "strings_widget.xml", "w_paused_x") ?: "已暫停"   // FXU N4 removed the string
    check("w10_resumes: \"Resumes %s\" / 「%s恢復」", listOf(enR, zhR), listOf("Resumes %s", "%s恢復"))
    val enF = forms(String.format(enW, "tomorrow"), String.format(enW, "Nov 11"), String.format(enW, "Wed"), String.format(enR, "Wed"))
    val zhF = forms(String.format(zhW, "明天"), String.format(zhW, "11月11日"), String.format(zhW, "週三"), String.format(zhR, "週三"))
    check("NIT-D EN: pause until tomorrow -> every form says until when, then \"\"", enF,
        listOf("Paused until tomorrow", "Paused until Nov 11", "Paused until Wed", "Resumes Wed", ""))
    check("NIT-D zh: 「暫停至明天」 -> 「暫停至11月11日」 -> 「暫停至週三」 -> 「週三恢復」 -> \"\"", zhF, listOf("暫停至明天", "暫停至11月11日", "暫停至週三", "週三恢復", ""))
    check("NIT-D: no form is the bare \"Paused\" / 「已暫停」", (enF.orEmpty() + zhF.orEmpty()).any { it == enBare || it == zhBare }, false)
    check("NIT-D: a pause 7+ days out (no weekday form) / repeats dropped",
        forms("Paused until Mon, Nov 23", "Paused until Nov 23", "", "Resumes Nov 23"), listOf("Paused until Mon, Nov 23", "Paused until Nov 23", "Resumes Nov 23", ""))
    check("NIT-D: the forms end in \"\" -> WidgetCues.dropsWhenCut (a row shows no state rather than a cut one)",
        WidgetCues.dropsWhenCut(enF ?: listOf("x")), true)
    val tx = f15Src("widget/WidgetText.kt")
    check("NIT-D: no widget source draws w_paused_x any more", wsrc.filter { (_, s) -> s.contains("R.string.w_paused_x") }.keys.toList(), emptyList<String>())
    check("NIT-D: stateForms builds the pause forms with WidgetFx.pauseForms + w10_resumes",
        tx.contains("return WidgetFx.pauseForms(ctx.getString(R.string.w_paused, day)") && tx.contains("ctx.getString(R.string.w10_resumes, shortDay))"), true)
    // the Next 2x1 with a pause (vc16 「已暫停」, ring Wed): with no bare form left, a cue that can't fit gives way to the
    // plain forms (day · countdown) — whenLine on lane W2's model, 2x1 sub room 60 dp (Pixel 124 built 122 - 14 - 48)
    val wl = f18WhenLineHandle()
    fun whenText(cues: List<String>, day: String?, short: String, xs: String, sep: String, room: Float, fs: Float, named: List<String>): String? =
        wl?.let { runCatching { (it.invokeWithArguments(WidgetCues, cues, day, short, xs, "", sep, room, 12f, 10f, f11W(fs), named, null) as WidgetCues.CuePick).text }.getOrNull() }
    // vc16 NIT-D shape: today Mon, paused until Wed = the ring's day (1 d 15 h): 「暫停至11月11日 週三」 … 「週三恢復」
    val zhPause = forms("暫停至11月11日${F11_NB}週三", "暫停至11月11日", "暫停至週三", String.format(zhR, "週三")).orEmpty()
    check("NIT-D 2x1 zh 1.0 (room 60): a pause form that fits is drawn whole, never 「已暫停」",
        whenText(zhPause, "週三", "1${F11_NB}天${F11_WJ}15${F11_NB}小時後", "1天15小時後", "·", 60f, 1.0f, zhPause.filter { it.isNotEmpty() }), "暫停至週三")

    // ---- R-F18 N5: the behavioural dayNamedForms rule (WidgetFx.dayNamed, the pure half of WidgetText.dayNamedForms) ----
    val dn = fx?.let { f17Handle(it, "dayNamed", L, L, LocalDate::class.java, LocalDate::class.java, BZ) }
    fun named(f: List<String>, p: LocalDate?, r: LocalDate?, on: Boolean) = fxwCall(inst, dn, f, p, r, on)
    val pz = listOf("Paused until tomorrow", "Paused until Nov 11", "Paused until Wed", "Resumes Wed", "")
    check("N5: pause ends on the ring's day -> every non-empty form names it", named(pz, d(11, 11), d(11, 11), true), pz.dropLast(1))
    check("N5: pause ends before the ring (a Friday-only alarm) -> none (the ring's day goes first)", named(pz, d(11, 11), d(11, 13), true), emptyList<String>())
    check("N5: off / not paused / no ring -> none", listOf(named(pz, d(11, 11), d(11, 11), false), named(pz, null, d(11, 11), true),
        named(pz, d(11, 11), null, true)), listOf(emptyList<String>(), emptyList<String>(), emptyList<String>()))
    check("N5: WidgetText.dayNamedForms delegates to it", tx.contains("return WidgetFx.dayNamed(stateForms(ctx, d, v), v.pausedUntil, ring, true)"), true)

    // ---- NIT 2.7 (QA-HyperOS-vc15): a ring 7+ days out keeps its day on the Next 2x1 / 2x2 --------------------------------
    val wlD = f17Handle(WidgetCues::class.java, "whenLineD", WidgetCues.CuePick::class.java, L, S, S, S, S, S, F, F, F, F18_FN, L, S, S)
    fun wd(cues: List<String>, day: String?, short: String, xs: String, sep: String, room: Float, fs: Float, named: List<String>, coarse: String?, sd: String?): String? =
        wlD?.let { runCatching { (it.invokeWithArguments(WidgetCues, cues, day, short, xs, "", sep, room, 12f, 10f, f11W(fs), named, coarse, sd) as WidgetCues.CuePick).text }.getOrNull() }
    val zhLong = "11月16日${F11_NB}週一"; val zhCd = "6${F11_NB}天${F11_WJ}18${F11_NB}小時後"; val zhX = "6天18小時後"
    check("NIT 2.7 before (whenLine): zh 2x1 room 60, ring in 6 d 18 h -> the countdown alone, no day (vc15)",
        whenText(emptyList(), zhLong, zhCd, zhX, "·", 60f, 1.0f, emptyList()), zhX)
    check("NIT 2.7 zh 2x1 room 60 (no cue): the short date kept 「11月16日」", wd(emptyList(), zhLong, zhCd, zhX, "·", 60f, 1.0f, emptyList(), "6天後", "11月16日"), "11月16日")
    check("NIT 2.7 zh room 90: 「11月16日·6天後」 (the vc15 HyperOS shape)", wd(emptyList(), zhLong, zhCd, zhX, "·", 90f, 1.0f, emptyList(), "6天後", "11月16日"), "11月16日·6天後")
    val zhPz = listOf("暫停至11月16日${F11_NB}週一", "暫停至11月16日", "11月16日恢復", "")
    check("NIT 2.7 zh: a pause pushing the ring 7+ days out (cue too wide) -> 「11月16日」, not the bare countdown",
        wd(zhPz, zhLong, zhCd, zhX, "·", 60f, 1.0f, zhPz.filter { it.isNotEmpty() }, "6天後", "11月16日"), "11月16日")
    check("NIT 2.7 EN room 60 at 1.3: \"Nov 16\"", wd(emptyList(), "Mon, Nov 16", "in 6${F11_NB}d 18${F11_NB}h", "in${F11_NB}6d${F11_NB}18h", " · ", 60f, 1.3f, emptyList(), "in 6d", "Nov 16"), "Nov 16")
    check("NIT 2.7: shortDay null = exactly whenLine (EN 1.0 room 120, ring tomorrow)",
        wd(emptyList(), "Tomorrow", "in 22${F11_NB}h", "in${F11_NB}22h", " · ", 120f, 1.0f, emptyList(), "in 22h", null),
        whenText(emptyList(), "Tomorrow", "in 22${F11_NB}h", "in${F11_NB}22h", " · ", 120f, 1.0f, emptyList()))
    check("NIT 2.7: WidgetNext passes the short day to both sizes", Regex("""shortDay\(ctx, d, at\)""").findAll(nx).count() >= 3, true)

    // ---- NIT-B (QA-EMU-vc16 L262): EN 1.5 Next 2x3 Undo state — the note "Skips 6:18 PM" gets the label line ------------
    val flD = f17Handle(WidgetCues::class.java, "fourLinesD", WidgetCues.FourText::class.java, L, S, BZ, S, S, S, S, F, BZ, F, F, F18_FN, L, S, S,
        Float::class.javaObjectType)
    val note = listOf("Skips 6:18${F11_NB}PM")
    val wB = f11W(1.5f)
    // 2x3 built 122 dp wide: inner 106, text room 94 (12 dp end padding); the note at the 10 sp floor is 96.8 dp on the model
    check("NIT-B model: the note at 10 sp (96.8 dp) is wider than 94, narrower than 100", listOf(wB(note[0], 10f) > 94f, wB(note[0], 10f) <= 100f), listOf(true, true))
    val old = WidgetCues.fourLines(note, "QA16-A", true, "Tomorrow", "in 15${F11_NB}h 58${F11_NB}m", "in${F11_NB}15h${F11_NB}58m", " · ", 94f, true, 12f, 10f, wB, emptyList(), "in 15h")
    check("NIT-B before (fourLines): the label line shows the label, the note is lost (so is Undo)", old?.label?.text, "QA16-A")
    val nb = flD?.let { runCatching { it.invokeWithArguments(WidgetCues, note, "QA16-A", true, "Tomorrow", "in 15${F11_NB}h 58${F11_NB}m",
        "in${F11_NB}15h${F11_NB}58m", " · ", 94f, true, 12f, 10f, wB, emptyList<String>(), "in 15h", null, 100f) as WidgetCues.FourText }.getOrNull() }
    check("NIT-B: fourLinesD with the wider cue room (inner - 6) -> the note on the label line, flagged wide",
        listOf(nb?.label?.text, nb?.label?.fits, nb?.let { runCatching { it.javaClass.getMethod("getWide").invoke(it) }.getOrNull() }), listOf(note[0], true, true))
    val nb2 = flD?.let { runCatching { it.invokeWithArguments(WidgetCues, note, "QA16-A", true, "Tomorrow", "in 15${F11_NB}h 58${F11_NB}m",
        "in${F11_NB}15h${F11_NB}58m", " · ", 94f, true, 12f, 10f, f11W(1.0f), emptyList<String>(), "in 15h", null, 100f) as WidgetCues.FourText }.getOrNull() }
    check("NIT-B: where the note fits the normal room nothing changes (EN 1.0: not wide)", nb2?.let { runCatching { it.javaClass.getMethod("getWide").invoke(it) }.getOrNull() }, false)
    check("NIT-B: WidgetNext gives that line 6 dp end padding only when wide (12 dp = widget_next_4.xml)",
        nx.contains("if (ft?.wide == true) LABEL_END_WIDE else LABEL_END") && nx.contains("private const val LABEL_END = 12f") &&
            nx.contains("private const val LABEL_END_WIDE = 6f") && nx.contains("inner - LABEL_END_WIDE) else null"), true)

    // ---- NIT-A (QA-EMU-vc16 L107): the "+N" TalkBack text is a plural --------------------------------------------------
    val enP = f7Res("values", "strings_10fxw.xml"); val zhP = f7Res("values-zh-rTW", "strings_10fxw.xml")
    check("NIT-A: EN plural one/other (\"1 more alarm\"), zh other", listOf(enP.contains("<item quantity=\"one\">%1\$d more alarm. Open %2\$s</item>"),
        enP.contains("<item quantity=\"other\">%1\$d more alarms. Open %2\$s</item>"), zhP.contains("<item quantity=\"other\">還有 %1\$d 個鬧鐘，開啟%2\$s</item>")),
        listOf(true, true, true))
    check("NIT-A: WidgetAlarms uses it", f15Src("widget/WidgetAlarms.kt").contains("ctx.resources.getQuantityString(R.plurals.w10_more_desc, more, more, WidgetText.appName(ctx))"), true)
    fun names(dir: String) = Regex("<(?:string|plurals) name=\"([^\"]+)\"").findAll(runCatching { f7Res(dir, "strings_10fxw.xml") }.getOrDefault("")).map { it.groupValues[1] }.toList()
    check("strings_10fxw: EN = zh names, all w10_*", listOf(names("values") == names("values-zh-rTW"), names("values").all { it.startsWith("w10_") },
        names("values").size), listOf(true, true, 3))
    // 0.4 QB-HyperOS: the gallery's Xiaomi pin hint names the permission as HyperOS zh-TW does
    val zhHint = runCatching { f7Str("values-zh-rTW", "strings_10fxw.xml", "w10_gallery_add_xiaomi") }.getOrNull() ?: ""
    check("0.4 QB-HyperOS: zh Xiaomi pin hint says 「桌面捷徑」, not 「主畫面捷徑」; the gallery uses it",
        listOf(zhHint.contains("「桌面捷徑」"), zhHint.contains("主畫面"), f15Src("ui/WidgetGalleryActivity.kt").contains("getString(R.string.w10_gallery_add_xiaomi)")),
        listOf(true, false, true))

    // ---- OBS-2 (QA-EMU-vc14: Next 1x1 drawn as a blank circle): the host reapplies a same-layout RemoteViews onto the
    // views it already shows (AppWidgetHostView recycles the view when the layout id matches), so a visibility the empty
    // state flips stays flipped unless the alarm path sets it back. Guard: every view empty() hides / shows for a size
    // is set again explicitly by that size's alarm path.
    // (nx = WidgetNext.kt source, declared above for FIND-3; FXW-R: a second `val nx` here was a conflicting declaration)
    fun body(name: String): String {
        val i = nx.indexOf("private fun $name("); if (i < 0) return ""
        val j = nx.indexOf("\n    private fun ", i + 10).let { if (it < 0) nx.length else it }
        return nx.substring(i, j)
    }
    fun vis(b: String) = Regex("setViewVisibility\\(R\\.id\\.(\\w+),").findAll(b).map { it.groupValues[1] }.toSet()
    val emp = body("empty"); val one = body("one"); val four = body("four")
    val emp1 = emp.substringBefore("return rv"); val emp24 = emp.substringAfter("return rv")
    check("OBS-2: empty() 1x1 flips w_n_main + w_n_add", vis(emp1), setOf("w_n_main", "w_n_add"))
    check("OBS-2: one() (1x1 alarm) sets every view the 1x1 empty state flips", vis(emp1) - vis(one), emptySet<String>())
    check("OBS-2: one() makes w_n_main VISIBLE", one.contains("rv.setViewVisibility(R.id.w_n_main, View.VISIBLE)"), true)
    val two = nx.substringAfter("2 -> {").substringBefore("else -> four(").let { if (it.length > 6000) it.substring(0, 6000) else it }
    check("OBS-2: 2x1 alarm path + four() set every view the 2x1/2x2 empty state flips",
        listOf(vis(emp24) - vis(two), vis(emp24) - vis(four)), listOf(emptySet<String>(), emptySet<String>()))

    // ---- OBS-3 (QA-EMU-16: entries=4 after a reboot, "the extra size entry is unexplained"): the plan follows the sizes
    // the launcher reports; the QA line now names the entries sent, so the next device run shows which size it was
    val hostX = f15Src("widget/WidgetHost.kt")
    check("OBS-3: the parcel QA line names the entries sent (sizes=key@build;...)",
        listOf(hostX.contains("\" sizes=\${sentPlan.joinToString(\";\")}\")"), hostX.contains("count = p.size; sentPlan = p")), listOf(true, true))
}

// ---- 1.0 coordinator fixes applied in int (Nov 10 2026): source witnesses (text only, compile on any tree) ----------
fun int10Tests() {
    group = "int10"
    val set = fx1Src("app/src/main/java/com/lulabs/wakelu/ui/SettingsActivity.kt")
    check("U1-18: the Agent access row subtitle comes from linkRowSub()", set.contains("getString(linkRowSub())"), true)
    val sub = fx1Fun(set, "private fun linkRowSub(")
    check("U1-18: Off when Link is off; On only while CONNECTED/CONNECTING; else On · needs attention (local reads only)",
        listOf("LinkStore.enabled(this)) return R.string.link_settings_row_off", "ServerStatus.CONNECTED", "ServerStatus.CONNECTING",
            "R.string.link_settings_row_on else R.string.int10_link_row_attention").map { sub.contains(it) } +
            listOf("LinkClient", "openConnection", "URL(").map { !sub.contains(it) }, List(7) { true })
    check("QR2 orphan 「機。」: the About privacy line breaks balanced", set.contains("sub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED"), true)
}

// ---- 1.0 lane FXU (UX review Part 1, for RC3) --------------------------------------------
// Every new app function is reached by reflection / method handles, so the groups compile and run on the RC2 tree
// (int a0fe4cf) too: the failing-first run is in record.md. Colour math = WCAG 2.x relative luminance.
fun fxuLum(c: Int): Double {
    fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
    return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
}
fun fxuCr(a: Int, b: Int): Double { val x = fxuLum(a); val y = fxuLum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
fun fxuOver(top: Int, bottom: Int, alpha: Double): Int {
    fun m(s: Int): Int = Math.round(alpha * ((top shr s) and 0xFF) + (1 - alpha) * ((bottom shr s) and 0xFF)).toInt()
    return (0xFF shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
}
fun fxuHex(h: String): Int { val s = h.trim().removePrefix("#"); return (if (s.length == 6) "FF$s" else s).toLong(16).toInt() }
/** f7Res / f7Str that never throw (a file the fix adds is missing on the RC2 tree: FAIL, not a crash). */
fun fxuRes(dir: String, file: String): String = runCatching { f7Res(dir, file) }.getOrDefault("")
fun fxuStr(dir: String, file: String, name: String): String? = runCatching { f7Str(dir, file, name) }.getOrNull()
fun fxuHx(c: Int): String = "#%06X".format(c and 0xFFFFFF)
fun fxuR(x: Double): String = "%.2f".format(x)
/** A colour resource of res/[dir] (any colors*.xml there, values-night falling back to values; @color/ refs followed). */
fun fxuColor(dir: String, name: String, depth: Int = 0): Int? {
    if (depth > 4) return null
    fun find(d: String): String? = (java.io.File("app/src/main/res/$d").listFiles() ?: emptyArray())
        .filter { it.name.startsWith("colors") && it.name.endsWith(".xml") }.sortedBy { it.name }
        .mapNotNull { Regex("<color name=\"" + Regex.escape(name) + "\">\\s*([^<\\s]+)\\s*</color>").find(it.readText())?.groupValues?.get(1) }
        .firstOrNull()
    val v = find(dir) ?: (if (dir != "values") find("values") else null) ?: return null
    return when { v.startsWith("@color/") -> fxuColor(dir, v.removePrefix("@color/"), depth + 1); v.startsWith("#") -> fxuHex(v); else -> null }
}
fun fxuVal(dir: String, v: String?): Int? = when {
    v == null -> null
    v.startsWith("@color/") -> fxuColor(dir, v.removePrefix("@color/"))
    v.startsWith("#") -> fxuHex(v)
    else -> null
}
/** The <item>s of style [style] in res/[dir]/themes.xml (item name -> value); empty when the style is missing. */
fun fxuStyle(dir: String, style: String): Map<String, String> {
    val t = runCatching { fxuRes(dir, "themes.xml") }.getOrDefault("")
    val body = Regex("<style name=\"" + Regex.escape(style) + "\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL).find(t)?.groupValues?.get(1)
        ?: return emptyMap()
    return Regex("<item name=\"([^\"]+)\">\\s*([^<]*?)\\s*</item>").findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
}
fun fxuObj(cls: String): Pair<Class<*>?, Any?> {
    val c = runCatching { Class.forName(cls) }.getOrNull()
    return c to runCatching { c?.getField("INSTANCE")?.get(null) }.getOrNull()
}

// M1 (UX_10 L19-48): see-through ink is picked from the card over the wallpaper's OWN colours (WallpaperColors primary /
// secondary / tertiary in WallInfo), not one class constant. Solid wallpapers = the review's failing cases + the gallery's
// samples; t 11..100 (see-through starts above T_SEE 10); every card the widgets draw (Light, Dark, Wallpaper day/night).
fun fxuM1Tests() {
    group = "fxu-m1"
    val I = F18_I; val Zb = F18_Z
    val (wp, inst) = fxuObj("com.lulabs.wakelu.widget.WidgetPalette")
    val wallC = Class.forName("com.lulabs.wakelu.widget.WidgetPalette\$Wall")
    val infoC = Class.forName("com.lulabs.wakelu.widget.WidgetPalette\$WallInfo")
    val wall = wallC.enumConstants.associateBy { (it as Enum<*>).name }
    val ctor3 = runCatching { infoC.getConstructor(wallC, Zb, IntArray::class.java) }.getOrNull()
    val ctor2 = if (ctor3 == null) infoC.getConstructor(wallC, Zb) else null   // RC2's (wall, mixed); FXU has only the 3-arg one
    check("M1: WallInfo(wall, mixed, colors) carries the wallpaper's own colours", ctor3 != null, true)
    fun info(w: String, mixed: Boolean, colors: IntArray): Any =
        if (ctor3 != null) ctor3.newInstance(wall[w], mixed, colors) else ctor2!!.newInstance(wall[w], mixed)
    val seeFor = f17Handle(wp!!, "seeTextFor", I, I, infoC, I, I)
    val ringH = f17Handle(wp, "seeText", I, I, infoC, I)
    check("M1: WidgetPalette.seeText(card, WallInfo, t) (the ring colour from the same colours)", ringH != null, true)
    fun pick(card: Int, inf: Any, t: Int): Int = seeFor!!.invokeWithArguments(inst, card, inf, t, 0) as Int
    val BLACK = 0xFF000000.toInt(); val WHITE = 0xFFFFFFFF.toInt()
    val cards = linkedMapOf("Light" to (fxuColor("values", "w_light_bg") ?: 0), "Dark" to (fxuColor("values", "w_dark_bg") ?: 0),
        "Wallpaper day ~tone95" to 0xFFF1F1F1.toInt(), "Wallpaper night ~tone20" to 0xFF303030.toInt())   // 1.1 lane T: A2-95 / A2-20
    check("M1: card colours read (w_light_bg, w_dark_bg; 1.1 = w_day_card / w_night_card)", listOf(fxuHx(cards["Light"]!!), fxuHx(cards["Dark"]!!)), listOf("#FBF8F3", "#1A2136"))
    val solids = linkedMapOf(
        "LIGHT" to listOf(0xFFF3D9C4, 0xFFC9DBF2, 0xFFE9E2F5, 0xFFFFFFFF, 0xFFDADADA).map { it.toInt() },
        "DARK" to listOf(0xFF1B2238, 0xFF3A2B45, 0xFF0E1A2A, 0xFF000000, 0xFF959595).map { it.toInt() })
    var minBlack = 99.0; var minBlackAt = ""; var minWhite = 99.0; var minWhiteAt = ""
    val lowBlack = ArrayList<String>(); val lowAny = ArrayList<String>(); val ringLow = ArrayList<String>()
    for ((cls, ws) in solids) for (w in ws) for ((cn, card) in cards) for (t in 11..100) {
        val comp = fxuOver(card, w, 1 - t / 100.0)
        val inf = info(cls, false, intArrayOf(w))
        val ink = pick(card, inf, t)
        val r = fxuCr(ink, comp)
        val at = "$cn/${fxuHx(w)}/$cls/t$t ${fxuHx(comp)}"
        if (ink == BLACK) { if (r < minBlack) { minBlack = r; minBlackAt = at }; if (r < 4.5) lowBlack.add("$at black ${fxuR(r)}") }
        else { if (r < minWhite) { minWhite = r; minWhiteAt = at } }
        if (r < 4.5) lowAny.add("$at ${if (ink == BLACK) "black" else "white"} ${fxuR(r)}")
        if (ringH != null) { val rc = ringH.invokeWithArguments(inst, card, inf, t) as Int; if (fxuCr(rc, comp) < 3.0) ringLow.add("$at ring ${fxuR(fxuCr(rc, comp))}") }
    }
    println("FXU M1 solid wallpapers: min black ${fxuR(minBlack)} at $minBlackAt; min white ${fxuR(minWhite)} at $minWhiteAt; " +
        "black < 4.5: ${lowBlack.size}; any < 4.5: ${lowAny.size}")
    check("M1: black see-through ink >= 4.5:1 on every solid wallpaper x card x t 11..100 (first 4 below)", lowBlack.take(4), emptyList<String>())
    check("M1: the picked ink (black or white) >= 4.5:1 on a solid wallpaper (best of two >= 4.58)", lowAny.take(4), emptyList<String>())
    check("M1: switch outline colour >= 3:1 on the same composites", ringLow.take(4), emptyList<String>())
    // two main colours within the spread test (<= 0.3): black only when it passes over BOTH composites, else white + shadow
    val pal = (solids["LIGHT"]!! + solids["DARK"]!! + listOf(0xFF7A8A99.toInt(), 0xFFBCBCBC.toInt()))
    val two = ArrayList<String>(); var twoMinBlack = 99.0
    for (a in pal) for (b in pal) if (a != b && Math.abs(fxuLum(a) - fxuLum(b)) <= 0.3) for ((cn, card) in cards) for (t in 11..100) {
        val cls = if ((fxuLum(a) + fxuLum(b)) / 2 > 0.5) "LIGHT" else "DARK"
        val ink = pick(card, info(cls, false, intArrayOf(a, b)), t)
        if (ink == BLACK) {
            val r = minOf(fxuCr(BLACK, fxuOver(card, a, 1 - t / 100.0)), fxuCr(BLACK, fxuOver(card, b, 1 - t / 100.0)))
            twoMinBlack = minOf(twoMinBlack, r); if (r < 4.5) two.add("$cn/${fxuHx(a)}+${fxuHx(b)}/t$t ${fxuR(r)}")
        }
    }
    println("FXU M1 two-colour wallpapers (spread <= 0.3): min black ${fxuR(twoMinBlack)}")
    check("M1: two-colour wallpaper: black only when >= 4.5:1 over both composites", two.take(4), emptyList<String>())
    // unknown / MID / mixed path unchanged: black only when it passes over a pure-black AND a pure-white wallpaper
    val midLow = ArrayList<String>()
    for ((cn, card) in cards) for (t in 11..100) {
        val ink = pick(card, info("MID", true, IntArray(0)), t)
        if (ink == BLACK) { val r = minOf(fxuCr(BLACK, fxuOver(card, BLACK, 1 - t / 100.0)), fxuCr(BLACK, fxuOver(card, WHITE, 1 - t / 100.0))); if (r < 4.5) midLow.add("$cn/t$t ${fxuR(r)}") }
    }
    check("M1: unknown / mixed wallpaper: black ink still passes over both extremes", midLow, emptyList<String>())
    // no colours from the system (WallpaperColors null pieces): the class estimate stays the fallback
    if (ctor3 != null) check("M1: empty colours = the old class-estimate pick (Light card, DARK, t 20 -> black)",
        pick(cards["Light"]!!, info("DARK", false, IntArray(0)), 20), BLACK)
    // the gallery's own sample wallpapers (ic_ui_wallpaper_dark / _light: 3-stop gradient + a radial glow)
    val gs = f17Handle(wp, "gallerySample", IntArray::class.java, wallC)
    check("M1: WidgetPalette.gallerySample(Wall) exists", gs != null, true)
    if (gs != null) {
        val glowD = fxuHex(Regex("startColor=\"(#[0-9A-Fa-f]{8})\"").findAll(fxuRes("drawable", "ic_ui_wallpaper_dark.xml")).last().groupValues[1])
        val glowL = fxuHex(Regex("startColor=\"(#[0-9A-Fa-f]{8})\"").findAll(fxuRes("drawable", "ic_ui_wallpaper_light.xml")).last().groupValues[1])
        fun withGlow(base: List<Int>, g: Int): List<Int> = base + base.map { fxuOver(g, it, ((g ushr 24) and 0xFF) / 255.0) }
        val wantD = withGlow(listOf("db_wall_dark_c", "db_wall_dark_a", "db_wall_dark_b").map { fxuColor("values", it)!! }, glowD)
        val wantL = withGlow(listOf("db_wall_light_b", "db_wall_light_c", "db_wall_light_a").map { fxuColor("values", it)!! }, glowL)
        val gotD = (gs.invokeWithArguments(inst, wall["DARK"]) as IntArray).toList(); val gotL = (gs.invokeWithArguments(inst, wall["LIGHT"]) as IntArray).toList()
        check("M1: gallery dark sample = db_wall_dark_c/a/b + the #40C77D5A glow over each", gotD.map { fxuHx(it) }, wantD.map { fxuHx(it) })
        check("M1: gallery light sample = db_wall_light_b/c/a + the #66FFF4E6 glow over each", gotL.map { fxuHx(it) }, wantL.map { fxuHx(it) })
        val gLow = ArrayList<String>(); var gMin = 99.0
        for ((w, cols) in listOf("DARK" to gotD, "LIGHT" to gotL)) for ((cn, card) in cards) for (t in 11..100) {
            val ink = pick(card, info(w, false, cols.toIntArray()), t)
            if (ink == BLACK) { val r = cols.minOf { fxuCr(BLACK, fxuOver(card, it, 1 - t / 100.0)) }; gMin = minOf(gMin, r); if (r < 4.5) gLow.add("$cn/$w/t$t ${fxuR(r)}") }
        }
        println("FXU M1 gallery samples: min black ${fxuR(gMin)}")
        check("M1: gallery previews: black ink >= 4.5:1 over every colour of the sample", gLow.take(4), emptyList<String>())
    }
    val ink = f15Src("widget/Ink.kt"); val pal2 = f15Src("widget/WidgetPalette.kt")
    check("M1: Ink: gallery override = the sample's colours; ring + bare-track test use the same WallInfo",
        listOf("WidgetPalette.WallInfo(wallOverride, false, WidgetPalette.gallerySample(wallOverride))",
            "WidgetPalette.seeText(dayCard, info, transparency)", "WidgetPalette.seeText(nightCard, info, transparency)",
            "WidgetPalette.bareTrackMin(dayOn, dayOff, dayCard, info, transparency)", "WidgetPalette.bareTrackMin(nightOn, nightOff, nightCard, info, transparency)").map { ink.contains(it) },   // 1.1 lane T: the mode's switch colours
        List(5) { true })
    check("M1: the single outline gives way to the 2-tone pair where it can't clear 3:1 over every wallpaper colour",
        ink.contains("WidgetPalette.worstRatio(ringDay, dayCard, info, transparency) < 3.0") &&
            ink.contains("WidgetPalette.worstRatio(ringNight, nightCard, info, transparency) < 3.0) -> RingStyle.PAIR"), true)
    check("M1: wallInfo fills the colours from WallpaperColors primary / secondary / tertiary",
        pal2.contains("listOfNotNull(c.primaryColor, c.secondaryColor, c.tertiaryColor).map { it.toArgb() }"), true)
}

// M2 (UX_10 L50-74): the framework date / time pickers get their own colours (ThemeOverlay.Wakelu.Picker through
// PickerTheme.wrap): every text role >= 4.5:1 in light and dark, computed from the resources the picker reads.
fun fxuM2Tests() {
    group = "fxu-m2"
    val P = "ThemeOverlay.Wakelu.Picker"
    for ((dir, label) in listOf("values" to "light", "values-night" to "dark")) {
        val o = fxuStyle(dir, P)
        check("M2 $label: style $P exists", o.isNotEmpty(), true)
        fun col(m: Map<String, String>, a: String): Int? = fxuVal(dir, m["android:$a"])
        val dark = label == "dark"
        val bg = col(o, "colorBackgroundFloating"); val acc = col(o, "colorAccent"); val act = col(o, "colorControlActivated")
        val inv = col(o, "textColorPrimaryInverse"); val inv2 = col(o, "textColorSecondaryInverse")
        val txt = fxuColor(dir, "db_text"); val txt2 = fxuColor(dir, "db_text_2")
        val dps = o["android:datePickerStyle"]?.removePrefix("@style/")?.let { fxuStyle(dir, it) } ?: emptyMap()
        val tps = o["android:timePickerStyle"]?.removePrefix("@style/")?.let { fxuStyle(dir, it) } ?: emptyMap()
        // framework defaults when the overlay sets no style: light header ?colorAccent + dial #EEEEEE; dark header + dial #555555
        val g = 0xFF555555.toInt()
        val hdr = col(dps, "headerBackground") ?: if (dark) g else acc
        val thdr = col(tps, "headerBackground") ?: if (dark) g else acc
        val dial = col(tps, "numbersBackgroundColor") ?: if (dark) g else 0xFFEEEEEE.toInt()
        // header text: light Widget.Material.Light.* = the inverse CSL (activated / not); dark = db_text / db_text_2
        val hA = if (dark) txt else inv; val hB = if (dark) txt2 else inv2
        val roles = listOf(
            "OK/Cancel" to (acc to bg), "today" to (act to bg), "selected day" to (inv to act), "other days" to (txt to bg),
            "weekday letters" to (txt2 to bg), "year list selected" to (act to bg), "date header (activated)" to (hA to hdr),
            "header year, tappable (not activated)" to (hB to hdr), "time header (activated)" to (hA to thdr),
            "time header (not activated)" to (hB to thdr), "time dial numbers" to (txt to dial), "time dial inner numbers" to (txt2 to dial),
            "time selected number" to (inv to act))
        fun row(n: String, p: Pair<Int?, Int?>): String = if (p.first == null || p.second == null) "$n ?" else "$n ${fxuHx(p.first!!)} on ${fxuHx(p.second!!)} ${fxuR(fxuCr(p.first!!, p.second!!))}"
        println("FXU M2 $label: " + roles.joinToString("; ") { row(it.first, it.second) })
        check("M2 $label: every picker text role >= 4.5:1", roles.filter { (_, p) -> p.first == null || p.second == null || fxuCr(p.first!!, p.second!!) < 4.5 }.map { row(it.first, it.second) }, emptyList<String>())
        if (dark) check("M2 dark: own date + time picker styles (the framework's #555555 header / dial replaced)",
            listOf(dps["android:headerBackground"] != null, tps["android:headerBackground"] != null, tps["android:numbersBackgroundColor"] != null), listOf(true, true, true))
    }
    val root = java.io.File("app/src/main/java/com/lulabs/wakelu")
    val srcs = root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.map { it.relativeTo(root).path to it.readText() }.toList()
    val sites = srcs.flatMap { (n, s) -> Regex("(?:Date|Time)PickerDialog\\(([^,]+),").findAll(s).map { n to it.groupValues[1].trim() }.toList() }
    check("M2: the 5 framework picker dialogs", sites.map { it.first }.sorted(),
        listOf("ui/edit/EditRepeat.kt", "ui/edit/EditThisAlarm.kt", "ui/main/MainOpsActions.kt", "ui/x02/DaysOffActivity.kt", "ui/x02/X02RepeatSheet.kt"))
    check("M2: every picker dialog is built on PickerTheme.wrap(...)", sites.filterNot { it.second.startsWith("PickerTheme.wrap(") }, emptyList<Pair<String, String>>())
    check("M2: PickerTheme.wrap = ContextThemeWrapper over the overlay", f15Src("ui/kit/PickerTheme.kt").contains("ContextThemeWrapper(ctx, R.style.ThemeOverlay_Wakelu_Picker)"), true)
    check("M2: the framework's own picker dialog theme stays (no title above the header; MainOpsActions sets one)",
        listOf("values", "values-night").map { fxuRes(it, "themes.xml").contains("PickerDialogTheme") }, listOf(false, false))
}

// S1 (UX_10 L78-90): the test-alarm card is built once per state; a tick only rewrites the chip text; no live region on
// the countdown; one announcement at the start and one when it rings.
fun fxuS1Tests() {
    group = "fxu-s1"
    val (fc, fi) = fxuObj("com.lulabs.wakelu.ui.check.TestAlarmFlow")
    check("S1: TestAlarmFlow (the card's pure state rules) exists", fc != null && fi != null, true)
    val J = F18_J; val Zb = F18_Z
    val stC = runCatching { Class.forName("com.lulabs.wakelu.ui.check.TestAlarmFlow\$State") }.getOrNull()
    val stH = if (fc != null && stC != null) f17Handle(fc, "state", stC, J, Zb, Zb, J, J, Zb) else null
    val rbH = if (fc != null && stC != null) f17Handle(fc, "rebuild", Zb, stC, stC) else null
    val anH = if (fc != null && stC != null) f17Handle(fc, "announceRing", Zb, stC, stC) else null
    fun st(id: Long, exists: Boolean, ringing: Boolean, now: Long, at: Long, missed: Boolean): String =
        fxwCall(fi, stH, id, exists, ringing, now, at, missed)?.toString() ?: "null"
    val at = 1_000_000L
    check("S1: states (idle, 10..1 s, ringing, waiting, missed, gone+missed, gone)", listOf(
        st(0, false, false, at, at, false), st(5, true, false, at - 9_500, at, false), st(5, true, false, at - 1, at, false),
        st(5, true, true, at + 1, at, false), st(5, true, false, at + 60_000, at, false), st(5, true, false, at + 120_000, at, false),
        st(5, false, false, at + 5_000, at, true), st(5, false, false, at + 5_000, at, false)), listOf(
        "State(kind=IDLE, secs=0)", "State(kind=COUNTING, secs=10)", "State(kind=COUNTING, secs=1)", "State(kind=RINGING, secs=0)",
        "State(kind=RINGING, secs=0)", "State(kind=MISSED, secs=0)", "State(kind=MISSED, secs=0)", "State(kind=ASK, secs=0)"))
    // a 10 s test ticked every 500 ms from the tap until it rings, then the ring screen's 3 s: 1 build + 1 rebuild, 10 chip texts, 1 ring announcement
    if (stH != null && rbH != null && anH != null) {
        var prev: Any? = null; var builds = 0; var texts = 0; var rings = 0
        var now = at - 10_000
        while (now <= at + 3_000) {
            val ringing = now >= at
            val next = stH.invokeWithArguments(fi, 5L, true, ringing, now, at, false)
            if (prev == null || rbH.invokeWithArguments(fi, prev, next) as Boolean) builds++
            else if (prev != next) texts++
            if (prev != null && anH.invokeWithArguments(fi, prev, next) as Boolean) rings++
            prev = next; now += 500
        }
        check("S1: 10 s test at 500 ms ticks: views built twice (counting, ringing), chip text 9 more times, 1 ring announcement",
            listOf(builds, texts, rings), listOf(2, 9, 1))
    }
    val src = f15Src("ui/check/TestAlarmCard.kt")
    check("S1: no live region on the card any more (announcements instead)", src.contains("ACCESSIBILITY_LIVE_REGION"), false)
    check("S1: two announcements (start + ring)", Regex("announceForAccessibility\\(").findAll(src).count(), 2)
    check("S1: the start announcement says the seconds in words", src.contains("R.string.fxu_test_announce_start"), true)
    check("S1: the tick never rebuilds (render(false)); a rebuild only when TestAlarmFlow.rebuild says so",
        listOf("render(false)", "if (!force && !TestAlarmFlow.rebuild(prev, next))", "chip?.text = chipText(next)").map { src.contains(it) }, List(3) { true })
    val renderBody = src.substringAfter("fun render(force: Boolean", "").substringBefore("\n    }\n")
    check("S1: removeAllViews only after the no-rebuild early return", renderBody.indexOf("return") in 0 until renderBody.indexOf("view.removeAllViews()"), true)
    check("S1 strings: fxu_test_announce_start EN + zh", listOf(fxuStr("values", "strings_10fxu.xml", "fxu_test_announce_start"),
        fxuStr("values-zh-rTW", "strings_10fxu.xml", "fxu_test_announce_start")), listOf("Test alarm rings in %1\$d seconds", "測試鬧鐘將在 %1\$d 秒後響鈴"))
}

// S2 (UX_10 L92-100): the zh feature name is 「晨曦 Link」; no 「Wakelu」 in a zh-TW UI string except the backup file name.
fun fxuS2Tests() {
    group = "fxu-s2"
    fun zhValues(base: String): List<Pair<String, String>> = (java.io.File("$base/values-zh-rTW").listFiles() ?: emptyArray())
        .filter { it.name.startsWith("strings") && it.name.endsWith(".xml") }.sortedBy { it.name }.flatMap { f ->
            val t = f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(t).map { it.groupValues[1] to it.groupValues[2] }.toList() +
                Regex("<plurals name=\"([^\"]+)\"[^>]*>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(t).map { it.groupValues[1] to it.groupValues[2] }.toList()
        }
    val main = zhValues("app/src/main/res"); val play = zhValues("app/src/play/res")
    check("S2: no Wakelu in a zh-TW UI string (main) except x02_bk_file_name",
        main.filter { it.second.contains("wakelu", true) }.map { it.first }, listOf("x02_bk_file_name"))
    check("S2: no Wakelu in a zh-TW UI string (play overlay)", play.filter { it.second.contains("wakelu", true) }.map { it.first }, emptyList<String>())
    val zh = main.toMap()
    check("S2: 晨曦 Link in the switch, the Settings row and the privacy line", listOf(zh["link_switch"], zh["link_settings_row"],
        zh["settings_privacy"]?.startsWith("只有在晨曦 Link 開啟時")), listOf("使用晨曦 Link", "代理程式存取（晨曦 Link）", true))
    check("S2: 19 zh strings name 晨曦 Link (UX_10's 17 + the Link screen subtitle link_title_sub + the play overlay's link_google_body)",
        (main + play).count { it.second.contains("晨曦 Link") }, 19)
    check("S2: the Link screen subtitle is translated (was translatable=false, so zh showed Wakelu Link)", zh["link_title_sub"], "晨曦 Link")
    check("S2: no CJK + space + 晨曦 (zh word-space rule)", (main + play).filter { Regex("[\\u4e00-\\u9fff，。、：；（] 晨曦").containsMatchIn(it.second) }.map { it.first }, emptyList<String>())
    check("S2: EN keeps Wakelu Link", listOf(fxuStr("values", "strings_link.xml", "link_switch"), fxuStr("values", "strings_link.xml", "link_settings_row")),
        listOf("Use Wakelu Link", "Agent access (Wakelu Link)"))
}

// NITs N1-N11 (UX_10 L102-144; N8 type scale deferred post-1.0, register.md).
fun fxuNitTests() {
    group = "fxu-nit"
    // N1 off-alarm grey: pressed / selected / card / bg >= 4.5 in both themes, still lighter (dimmer) than db_text_2
    for ((dir, pressed) in listOf("values" to 0xFFE3ECFB.toInt(), "values-night" to 0xFF202938.toInt())) {
        val off = fxuColor(dir, "db_text_off")!!; val t2 = fxuColor(dir, "db_text_2")!!
        val bgs = listOf("pressed" to pressed, "selected" to fxuColor(dir, "db_selected")!!, "card" to fxuColor(dir, "db_surface")!!, "bg" to fxuColor(dir, "db_bg")!!)
        println("FXU N1 $dir db_text_off ${fxuHx(off)}: " + bgs.joinToString("; ") { "${it.first} ${fxuHx(it.second)} ${fxuR(fxuCr(off, it.second))}" })
        check("N1 $dir: db_text_off >= 4.5:1 pressed / selected / card / bg", bgs.filter { fxuCr(off, it.second) < 4.5 }.map { it.first }, emptyList<String>())
        check("N1 $dir: db_text_off stays dimmer than db_text_2 (less contrast on the card)", fxuCr(off, fxuColor(dir, "db_surface")!!) < fxuCr(t2, fxuColor(dir, "db_surface")!!), true)
    }
    check("N1: db_text_off light #68686E / night #909099", listOf(fxuColor("values", "db_text_off")?.let { fxuHx(it) }, fxuColor("values-night", "db_text_off")?.let { fxuHx(it) }), listOf("#68686E", "#909099"))
    val sun = f15Src("ui/x02/SunriseCurve.kt").substringBefore("object SunriseCurve")
    check("N2: SunriseCurve's comment claims >= 3:1 (large text), not 4.5:1", listOf(sun.contains(">= 3:1"), sun.contains("4.5:1")), listOf(true, false))
    // N3 slider inactive track: db_check_off, drawn opaque (the framework track is white @ disabledAlpha, SRC_IN tinted)
    val gal = f15Src("ui/WidgetGalleryActivity.kt")
    check("N3: gallery slider inactive track = db_check_off, tint mode SRC (opaque)",
        listOf(gal.contains("progressBackgroundTintList = ColorStateList.valueOf(Ui.color(context, R.color.db_check_off))"),
            gal.contains("progressBackgroundTintMode = android.graphics.PorterDuff.Mode.SRC"), gal.contains("R.color.db_switch_track_off")), listOf(true, true, false))
    for (dir in listOf("values", "values-night")) {
        val r = fxuCr(fxuColor(dir, "db_check_off")!!, fxuColor(dir, "db_surface")!!)
        println("FXU N3 $dir db_check_off on db_surface ${fxuR(r)}")
        check("N3 $dir: inactive track >= 3:1 vs the card", r >= 3.0, true)
    }
    check("N4: dead w_paused_x gone (EN + zh)", listOf(fxuStr("values", "strings_widget.xml", "w_paused_x"), fxuStr("values-zh-rTW", "strings_widget.xml", "w_paused_x")), listOf(null, null))
    check("N5: zh timer widget description says 點一下", fxuStr("values-zh-rTW", "strings_clocks_wg.xml", "clocks_wg_timer_desc"), "顯示進行中的計時器，可暫停或停止；點一下預設計時即可開始。")
    check("N5: no 輕觸 left in zh", (java.io.File("app/src/main/res/values-zh-rTW").listFiles() ?: emptyArray()).filter { it.readText().contains("輕觸") }.map { it.name }, emptyList<String>())
    check("N6: Copy client ID", fxuStr("values", "strings_link.xml", "link_key_copy_id"), "Copy client ID")
    check("N7: unavailable screen in plain words", listOf(fxuStr("values", "strings_02.xml", "x02_unavailable_body"), fxuStr("values-zh-rTW", "strings_02.xml", "x02_unavailable_body")),
        listOf("This screen couldn't open. Close it and try again.", "這個畫面無法開啟，請關閉後再試一次。"))
    check("N9: the pinned bottom slot paints the bar colour under the selection bar (nav inset)", f15Src("ui/kit/CollapsingScreen.kt").contains("bottom.setBackgroundColor(Ui.color(ctx, R.color.db_bar_bg))"), true)
    val (xf, xi) = fxuObj("com.lulabs.wakelu.ui.x02.X02Fmt")
    val ry = xf?.let { f17Handle(it, "rangeYears", BooleanArray::class.java, LocalDate::class.java, LocalDate::class.java, LocalDate::class.java) }
    fun yr(a: LocalDate, b: LocalDate, t: LocalDate): Any? = (fxwCall(xi, ry, a, b, t) as? BooleanArray)?.toList() ?: "MISSING"
    val today = LocalDate.of(2026, 11, 10)
    check("N10: days-off range years (same next year; across New Year; this year; last->this; two other years)", listOf(
        yr(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 8), today), yr(LocalDate.of(2026, 12, 22), LocalDate.of(2027, 1, 2), today),
        yr(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5), today), yr(LocalDate.of(2025, 12, 28), LocalDate.of(2026, 1, 3), today),
        yr(LocalDate.of(2027, 12, 30), LocalDate.of(2028, 1, 2), today)),
        listOf(listOf(false, true), listOf(false, true), listOf(false, false), listOf(true, false), listOf(true, true)))
    check("N10: X02Fmt.range uses rangeYears", f15Src("ui/x02/X02Fmt.kt").contains("rangeYears(r.start, r.end, today)"), true)
    // 1.0 QE-V-R (RC6, coordinator FXV): R-S1 days-off titles, R-S2 header fit, R-N3 sub widow, select-all caption (+F6)
    val kt = xf?.let { f17Handle(it, "keepTogether", String::class.java, String::class.java) }
    check("R-S1: keepTogether = WORD JOINER between characters, spaces as NBSP (one line-break unit)",
        listOf(fxwCall(xi, kt, "11月25日 週三"), fxwCall(xi, kt, "Wed, Nov 25"), fxwCall(xi, kt, ""), fxwCall(xi, kt, "a\uD83D\uDE00b")),
        listOf("1\u20601\u2060月\u20602\u20605\u2060日\u2060\u00A0\u2060週\u2060三", "W\u2060e\u2060d\u2060,\u2060\u00A0\u2060N\u2060o\u2060v\u2060\u00A0\u20602\u20605", "",
            "a\u2060\uD83D\uDE00\u2060b"))
    val dsrc = f15Src("ui/x02/DaysOffActivity.kt")
    check("R-S1: days-off range rows + work-day rows use the keep-together title; range() itself is unchanged",
        listOf(dsrc.contains("Ui.row(this, X02Fmt.rangeRow(this, r, t), parts.joinToString("), dsrc.contains("Ui.row(this, X02Fmt.keepTogether(title), sub)"),
            f15Src("ui/x02/X02Fmt.kt").contains("fun range(ctx: Context, r: DayRange, today: LocalDate): String = range(ctx, r, today) { it }")),
        listOf(true, true, true))
    val csrc = f15Src("ui/kit/CollapsingScreen.kt")
    check("R-S2: expanded header = max(old height, measured text + bar, capped 0.6 h); re-fit on title/sub change",
        listOf("expandedH = if (expandable) expandedFor(h) else insetTop + barH", "Math.max(base, Math.min(need, (h * 0.6f).toInt()))",
            "val base = Math.max(insetTop + barH + dp(ctx, 150), (h * 0.39f).toInt())", "View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)",
            "fun setTitle(t: CharSequence) { bigTitle.text = t; barTitle.text = t; refitHeader() }", "        refitHeader()\n    }",
            "root.post { if (expandable && root.height > 0 && expandedFor(root.height) != expandedH) relayout() }").filter { !csrc.contains(it) }, emptyList<String>())
    check("R-N3: header sub uses the balanced break strategy (no lone 「你。」)",
        csrc.contains("bigSub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED"), true)
    val msrc = f15Src("ui/MainActivity.kt")
    check("select-all caption capped at 1.25x (fits the 56 dp bar at font 2.0) and the whole slot toggles (QEV-F6)",
        listOf("COMPLEX_UNIT_DIP, 11f * 1.25f, dm)", "if (textSize > cap) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, cap)",
            "selectAllBox.setOnClickListener { selectAll.toggle() }", "includeFontPadding = false").filter { !msrc.contains(it) }, emptyList<String>())
    val nb = "%d\\u00A0"
    val en = fxuRes("values", "strings_clocks_a2.xml") + fxuRes("values", "strings_02.xml")
    val zhp = fxuRes("values-zh-rTW", "strings_clocks_a2.xml") + fxuRes("values-zh-rTW", "strings_02.xml")
    check("N11: EN backup counts keep the number with its noun (NBSP)", listOf("timer", "timers", "preset", "presets", "city", "cities", "alarm", "alarms", "group", "groups")
        .filter { !en.contains(">$nb$it</item>") }, emptyList<String>())
    check("N11: zh backup counts too", listOf("個計時器", "個預設計時", "個城市", "個鬧鐘", "個群組").filter { !zhp.contains(">$nb$it</item>") }, emptyList<String>())
}

// ---- 1.0 RC7 FXX (QE-5 S5b on RC6, zh, font 2.0): F-S5b-1 silent 3-line cut, F-S5b-2 weekday strip overlap,
// F-S5b-3 header date split inside 「週三」 ------------------------------------------------------------------------------
fun fxxTests() {
    group = "fxx"
    val (tf, ti) = fxuObj("com.lulabs.wakelu.ui.kit.TextFit")
    check("TextFit exists", tf != null && ti != null, true)
    val I = Int::class.javaPrimitiveType!!; val F = Float::class.javaPrimitiveType!!; val S = String::class.java
    val ln = tf?.let { f17Handle(it, "lines", I, I, F) }
    check("F-S5b-1: line caps scale with the font (n at <= 1.0, ceil(n x scale) + 1 above)",
        listOf(fxwCall(ti, ln, 3, 1.0f), fxwCall(ti, ln, 3, 0.85f), fxwCall(ti, ln, 3, 1.15f), fxwCall(ti, ln, 3, 2.0f), fxwCall(ti, ln, 2, 1.3f), fxwCall(ti, ln, 4, 2.0f)),
        listOf(3, 3, 5, 7, 4, 9))
    var lnBad = 0
    for (n in 1..6) for (k in 50..200) { val sc = k / 100f; val got = fxwCall(ti, ln, n, sc) as? Int ?: -1; if (got < n || (sc > 1f && got < n * sc)) lnBad++ }
    check("F-S5b-1: lines(n, s) >= n and >= n x s for n 1..6, s 0.50..2.00 (906 cases)", lnBad, 0)
    val sf = tf?.let { f17Handle(it, "stripFit", FloatArray::class.java, F, F, F, F) }
    fun fit(g: Float, b: Float, gap: Float, a: Float): Any? = (fxwCall(ti, sf, g, b, gap, a) as? FloatArray)?.toList() ?: "MISSING"
    // emulator density 2.0: base cell 19 dp = 38 px, gap 3 dp = 6 px; 13 sp CJK bold ≈ 1 em = 26 px at font 1.0, 52 px at 2.0
    check("F-S5b-2: stripFit (font 1.0 unchanged; 2.0 widens; narrow card shrinks the letters; empty letters)",
        listOf(fit(26f, 38f, 6f, 492f), fit(52f, 38f, 6f, 492f), fit(52f, 38f, 6f, 350f), fit(0f, 38f, 6f, 0f), fit(52f, 38f, 6f, 0f)),
        listOf(listOf(38f, 1f), listOf(58f, 1f), listOf(50f, 44f / 52f), listOf(38f, 1f), listOf(58f, 1f)))
    var sfBad = 0; var sfN = 0
    for (g in 0..200 step 2) for (a in listOf(0) + (140..1000 step 20)) {
        sfN++
        val r = fxwCall(ti, sf, g.toFloat(), 38f, 6f, a.toFloat()) as? FloatArray
        if (r == null) { sfBad++; continue }
        val (cell, sc) = r[0] to r[1]
        val fitsCard = a == 0 || cell * 7f <= a + 0.01f
        val noOverlap = g * sc <= cell - 6f + 0.01f || sc == 0.5f   // letters + gap inside their cell unless the half-size floor
        val notSmaller = cell >= 38f - 0.01f || (a > 0 && cell * 7f >= a - 0.01f)
        if (!fitsCard || !noOverlap || !notSmaller || sc > 1f) sfBad++
    }
    check("F-S5b-2: stripFit property: 7 cells fit the card, glyph x scale + gap fits its cell (or half-size floor), scale <= 1 ($sfN cases)", sfBad, 0)
    val kt = tf?.let { f17Handle(it, "keepTogether", S, S) }
    val pl = tf?.let { f17Handle(it, "plain", S, CharSequence::class.java) }
    check("F-S5b-3: TextFit.keepTogether = the R-S1 rule (WORD JOINER between characters, NBSP spaces)",
        listOf(fxwCall(ti, kt, "11月11日 週三"), fxwCall(ti, kt, "上午 6:30")),
        listOf("1\u20601\u2060月\u20601\u20601\u2060日\u2060\u00A0\u2060週\u2060三", "上\u2060午\u2060\u00A0\u20606\u2060:\u20603\u20600"))
    check("F-S5b-3: plain(keepTogether(x)) == x (TalkBack text has no joiners)",
        listOf("11月11日 週三", "Wed, Nov 11", "上午 6:30", "6:30 AM", "").map { fxwCall(ti, pl, fxwCall(ti, kt, it)) },
        listOf("11月11日 週三", "Wed, Nov 11", "上午 6:30", "6:30 AM", ""))
    val (xf, xi) = fxuObj("com.lulabs.wakelu.ui.x02.X02Fmt")
    val xk = xf?.let { f17Handle(it, "keepTogether", S, S) }
    check("R-S1 kept: X02Fmt.keepTogether == TextFit.keepTogether", listOf("11月25日 週三", "Wed, Nov 25").map { fxwCall(xi, xk, it) == fxwCall(ti, kt, it) }, listOf(true, true))
    // sources: every former hard cap goes through TextFit.cap; no hard sub/title cap without "…" is left in these files
    val sites = mapOf(
        "ui/x02/X02Kit.kt" to listOf("TextFit.cap(row.sub, 3)"),
        "ui/x02/BackupActivity.kt" to listOf("TextFit.cap(save.sub, 3)", "TextFit.cap(open.sub, 3)"),
        "ui/x02/RecentChangesActivity.kt" to listOf("TextFit.cap(r.title, 3)"),
        "ui/x02/DaysOffActivity.kt" to listOf("TextFit.cap(row.sub, 2)", "TextFit.cap(row.sub, 3)", "row.title.contentDescription = title"),
        "ui/SettingsActivity.kt" to listOf("TextFit.cap(sub, 4)"))
    check("F-S5b-1: the 9 former hard caps use TextFit.cap; DaysOff titles carry a plain contentDescription",
        sites.flatMap { (f, ns) -> ns.filter { !f15Src(f).contains(it) }.map { "$f: $it" } }, emptyList<String>())
    val hard = Regex("""\b(sub|title)\.maxLines = \d""")
    check("F-S5b-1: no hard sub/title maxLines left in those files", sites.keys.filter { hard.containsMatchIn(f15Src(it)) }, emptyList<String>())
    check("F-S5b-1: DaysOff has two TextFit.cap(row.sub, 2) (ranges + work days)", Regex("""TextFit\.cap\(row\.sub, 2\)""").findAll(f15Src("ui/x02/DaysOffActivity.kt")).count(), 2)
    val hs = tf?.let { f17Handle(it, "hintScale", F, F, F) }
    check("F-S5b-4: hint scale (fits = 1; too wide = avail x 0.98 / width; floor 0.6; unknown width = 1)",
        listOf(fxwCall(ti, hs, 400f, 496f), fxwCall(ti, hs, 540f, 496f), fxwCall(ti, hs, 2000f, 496f), fxwCall(ti, hs, 540f, 0f)),
        listOf(1f, Math.max(0.6f, 496f * 0.98f / 540f), 0.6f, 1f))
    var hsBad = 0
    for (w in 1..1200 step 7) for (a in 50..900 step 13) { val sc = fxwCall(ti, hs, w.toFloat(), a.toFloat()) as? Float ?: -1f
        if (sc < 0.6f || sc > 1f || (sc > 0.6f && w * sc > a + 0.01f)) hsBad++ }
    check("F-S5b-4: hint scale property: 0.6..1 and the scaled hint fits unless at the floor", hsBad, 0)
    check("F-S5b-4: X02Ui.field fits its hint (quick add + day-off note)", f15Src("ui/x02/X02Kit.kt").contains("com.lulabs.wakelu.ui.kit.TextFit.fitHint(this)"), true)
    val tsrc = f15Src("ui/kit/TextFit.kt")
    check("F-S5b-4: fitHint re-fits only on a width change and sets the hint after layout (post)",
        listOf("if (avail == lastAvail) return@addOnLayoutChangeListener", "f.post { f.hint = want }", "RelativeSizeSpan(sc)").filter { !tsrc.contains(it) }, emptyList<String>())
    val ws = f15Src("ui/main/WeekStrip.kt")
    check("F-S5b-2: WeekStrip measures with TextFit.stripFit on the widest bold letter; no fixed 19 dp cell; relayout on new letters",
        listOf("TextFit.stripFit(widestLetter(), baseCell, gap, avail)", "paint.textSize = baseSize * fit[1]", "paint.typeface = Ui.font(700)",
            "if (relayout) requestLayout()", "resolveSize((cell * 7).toInt() + paddingLeft + paddingRight, widthMeasureSpec)").filter { !ws.contains(it) } +
            listOf("private val cell = Ui.dpF(ctx, 19f)").filter { ws.contains(it) }, emptyList<String>())
    check("F-S5b-3: nextRingLine wraps date and time as units; the main header passes keepTogether; setSub gives TalkBack plain text",
        listOf(f15Src("util/Fmt.kt").contains("ctx.getString(R.string.fmt_date_dot_time, unit(date), unit(timeFull(ctx, z.hour, z.minute)))"),
            f15Src("ui/MainRender.kt").contains("Fmt.nextRingLine(this, next.at, unit = com.lulabs.wakelu.ui.kit.TextFit::keepTogether)"),
            f15Src("ui/kit/CollapsingScreen.kt").contains("bigSub.contentDescription = if (s != null && s.indexOf('\\u2060') >= 0) TextFit.plain(s) else null")),
        listOf(true, true, true))
}

/** 1.0 RC8 (QE-6 on RC7, emulator font 2.0): QE6-S1 — the Recent changes days-off line wrapped inside its dates
 *  (「休假日：新增11 / 月23日 週一 至 11 / 月25日 週三」); QE6-N1 — the Timers header sub split 「1 個已 / 暫停」. Both now use
 *  TextFit.keepTogether units (the R-S1 / F-S5b-3 rule) with plain TalkBack text; obj ignores the joiners. */
fun fxyTests() {
    group = "fxy"
    val S = String::class.java; val B = Boolean::class.javaPrimitiveType!!
    val (tf, ti) = fxuObj("com.lulabs.wakelu.ui.kit.TextFit")
    val kt = tf?.let { f17Handle(it, "keepTogether", S, S) }
    fun k(x: String): String = fxwCall(ti, kt, x) as? String ?: "MISSING"
    val (xf, xi) = fxuObj("com.lulabs.wakelu.ui.x02.X02Fmt")
    val ot = xf?.let { f17Handle(it, "objText", S, S, B) }
    fun o(x: String, zh: Boolean): String = fxwCall(xi, ot, x, zh) as? String ?: "MISSING"
    // obj on a joined date gives the same spacing as on the plain date (F15 Z-1: a zh date sits tight; a clock time gets a space)
    val cases = listOf("11月23日 週一", "11月23日 週一 至 11月25日 週三", "2027年1月1日 週五", "3天", "22:00", "6:45", "1.5", "22", "Gym", "上午 6:45", "")
    check("QE6-S1: objText(keepTogether(x)) spaces exactly like objText(x) (zh + EN)",
        cases.flatMap { c -> listOf(true, false).filter { z -> o(k(c), z).startsWith(" ") != o(c, z).startsWith(" ") }.map { z -> "$c/$z" } }, emptyList<String>())
    check("QE6-S1: zh joined date sits tight, joined clock time keeps its space",
        listOf(o(k("11月23日 週一"), true).first(), o(k("22:00"), true).first()), listOf('1', ' '))
    // the line as Recent changes builds it (x02f_log_do_add + x02_range + x02_dot): breakable only at the template's own
    // spaces around 至 / · and inside the note; each date carries no ordinary space and joiners between its characters
    val zh = "values-zh-rTW"
    val add = f7Str(zh, "strings_02a.xml", "x02f_log_do_add")!!; val rng = f7Str(zh, "strings_02.xml", "x02_range")!!
    val dot = f7Str(zh, "strings_02.xml", "x02_dot")!!
    val d1 = "11月23日 週一"; val d2 = "11月25日 週三"
    val line = String.format(add, o(String.format(dot, String.format(rng, k(d1), k(d2)), "Q10 Range"), true))
    val pl = tf?.let { f17Handle(it, "plain", S, CharSequence::class.java) }
    check("QE6-S1: plain(line) is the RC7 text (TalkBack / no visible change at normal sizes)",
        fxwCall(ti, pl, line), "休假日：新增11月23日 週一 至 11月25日 週三 · Q10 Range")
    check("QE6-S1: each date is one unit (no plain space inside it, joiner between every two characters)",
        listOf(k(d1), k(d2)).map { u -> !u.contains(' ') && u.replace("\u2060", "").length * 2 - 1 == u.length }, listOf(true, true))
    val src = f15Src("ui/x02/X02Fmt.kt")
    check("QE6-S1: X02Fmt threads the unit through days-off log + refused-request lines; objText skips U+2060",
        listOf("fun what(ctx: Context, c: Change, today: LocalDate = LocalDate.now(), unit: (String) -> String = { it }): String",
            "ChangeAction.DAYS_OFF -> daysOffWhat(ctx, c, today, unit)", "val r = range(ctx, d.range, today, unit)",
            "val req = request(ctx, c, today, unit)",
            "R.string.x02_req_days_off_add, range(ctx, q.range, today, unit)", "R.string.x02_req_days_off_remove, range(ctx, q.range, today, unit)",
            "val afterDigits = s.firstOrNull { it !in '0'..'9' && it != '\\u2060' }").filter { !src.contains(it) }, emptyList<String>())
    val rc = f15Src("ui/x02/RecentChangesActivity.kt")
    check("QE6-S1: Recent changes passes keepTogether and gives TalkBack the plain title",
        listOf("X02Fmt.what(this, c, today, com.lulabs.wakelu.ui.kit.TextFit::keepTogether)",
            "if (title.indexOf('\\u2060') >= 0) r.title.contentDescription = com.lulabs.wakelu.ui.kit.TextFit.plain(title)",
            "TextFit.cap(r.title, 3)").filter { !rc.contains(it) }, emptyList<String>())
    val calls = java.io.File("app/src/main/java/com/lulabs/wakelu").walkTopDown().filter { it.name.endsWith(".kt") }
        .sumOf { f -> Regex("""X02Fmt\.what\(""").findAll(f.readText()).count() }
    check("QE6-S1: X02Fmt.what has exactly one caller (Recent changes); every other path keeps the identity unit", calls, 1)
    val tm = f15Src("clocks/ui/TimerActivity.kt")
    check("QE6-N1: Timers sub joins keepTogether segments with the plain \" · \" separator; setSub strips joiners for TalkBack",
        listOf(tm.contains("return parts.joinToString(getString(R.string.clocks_u1_sub_sep)) { com.lulabs.wakelu.ui.kit.TextFit.keepTogether(it) }"),
            f15Src("ui/kit/CollapsingScreen.kt").contains("bigSub.contentDescription = if (s != null && s.indexOf('\\u2060') >= 0) TextFit.plain(s) else null"),
            f7Str(zh, "strings_clocks_u1.xml", "clocks_u1_sub_sep")?.trim('"') == " · "),
        listOf(true, true, true))
}


// ---- Wakelu 1.1 lane P ("Next alarm (compact)", the 2x1 pill: The user's Nov 11 "2 x 1 widget showing the very next
// alarm time"; spec WIDGET_DESIGN_1.1.md §e.1 / §f / §g + coordinator amendments C1-C4) -------------------------
// Resource + source witnesses only (plus WidgetKind through reflection), so the group compiles on a tree without the
// pill (the failing-first run). The pure size / drop / state rules are tools/v10_pill_test.sh (suite v10-pill).
// File names (lane P, kept per the coordinator's "keep them, record the mapping"): layouts widget_pill*.xml (spec
// widget_next_compact_preview), previewImage w11p_preview (spec w_preview_next_compact), strings p11_* (spec
// widget_next_compact_name / _desc); the provider xml is the spec's widget_next_compact_info.xml.
fun p11Res(rel: String): String = runCatching { java.io.File("app/src/main/res/$rel").readText() }.getOrDefault("")
fun p11PillTests() {
    group = "p11-pill"
    // provider: the receiver, its info xml (2x1 target, resize both ways (C4), no periodic update, reconfigurable)
    val man = runCatching { java.io.File("app/src/main/AndroidManifest.xml").readText() }.getOrDefault("")
    val rcv = Regex("<receiver android:name=\"\\.widget\\.NextCompactWidgetProvider\"[^>]*>[\\s\\S]*?</receiver>").find(man)?.value ?: ""
    check("pill receiver: exported, labelled, APPWIDGET_UPDATE, widget_next_compact_info", listOf(rcv.contains("android:exported=\"true\""),
        rcv.contains("@string/p11_widget_name"), rcv.contains("android.appwidget.action.APPWIDGET_UPDATE"), rcv.contains("@xml/widget_next_compact_info")),
        listOf(true, true, true, true))
    val info = p11Res("xml/widget_next_compact_info.xml")
    fun attr(x: String, a: String): String? = Regex("android:$a=\"([^\"]*)\"").find(x)?.groupValues?.get(1)
    check("pill info: target 2x1, resize horizontal|vertical (C4), updatePeriod 0", listOf(attr(info, "targetCellWidth"), attr(info, "targetCellHeight"),
        attr(info, "resizeMode"), attr(info, "updatePeriodMillis")), listOf("2", "1", "horizontal|vertical", "0"))
    check("pill info: min sizes for pre-target launchers (110 x 40, resize from 110 x 40)", listOf(attr(info, "minWidth"),
        attr(info, "minHeight"), attr(info, "minResizeWidth"), attr(info, "minResizeHeight")), listOf("110dp", "40dp", "110dp", "40dp"))
    check("pill info: configure + reconfigurable|configuration_optional + previews + description", listOf(attr(info, "configure"),
        attr(info, "widgetFeatures"), attr(info, "previewLayout"), attr(info, "previewImage"), attr(info, "initialLayout"),
        attr(info, "description"), attr(info, "widgetCategory")), listOf("com.lulabs.wakelu.widget.WidgetConfigActivity",
        "reconfigurable|configuration_optional", "@layout/widget_pill_preview", "@drawable/w11p_preview", "@layout/widget_pill",
        "@string/p11_widget_desc", "home_screen"))
    // shape: a true pill at every height (corner radius far over any height: GradientDrawable clamps it to half the
    // shorter side) + the outline radius set from the measured height (WidgetPill: setViewOutlinePreferredRadius)
    val bg = p11Res("drawable/w11p_bg.xml")
    val rad = Regex("android:radius=\"(\\d+)dp\"").find(bg)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    check("pill shape: rectangle, corner radius >= 999dp", listOf(bg.contains("android:shape=\"rectangle\""), rad >= 999), listOf(true, true))
    check("pill disc: oval", p11Res("drawable/w11p_disc.xml").contains("android:shape=\"oval\""), true)
    val pill = f15Src("widget/WidgetPill.kt")
    check("pill: outline radius = half the pill height (setViewOutlinePreferredRadius, DIP)",
        listOf(pill.contains("setViewOutlinePreferredRadius(R.id.w11p_pill, g.radius, TypedValue.COMPLEX_UNIT_DIP)"),
            pill.contains("setViewLayoutHeight(R.id.w11p_pill, g.p.toFloat(), TypedValue.COMPLEX_UNIT_DIP)")), listOf(true, true))
    // layouts: whole or absent (no ellipsize on any pill TextView), bold tabular time digits (C1), the clip outline
    for (f in listOf("widget_pill.xml", "widget_pill_sh.xml", "widget_pill_preview.xml")) {
        val x = p11Res("layout/$f")
        val tvs = Regex("<TextView[\\s\\S]*?/>").findAll(x).map { it.value }.toList()
        check("$f: present with TextViews", tvs.isNotEmpty(), true)
        check("$f: every TextView ellipsize none + one line", tvs.count { !it.contains("android:ellipsize=\"none\"") || !it.contains("android:maxLines=\"1\"") }, 0)
        val time = tvs.firstOrNull { it.contains("@+id/w11p_time\"") || it.contains("@+id/w11p_pv_time\"") } ?: ""
        check("$f: time view tnum + sans-serif bold (C1)", listOf(time.contains("android:fontFeatureSettings=\"tnum\""),
            time.contains("android:fontFamily=\"sans-serif\""), time.contains("android:textStyle=\"bold\"")), listOf(true, true, true))
        // §e.0: the root is @android:id/background + clipToOutline (the launch hook; Launcher3 leaves a clipToOutline
        // background unclipped); the pill is its centred child, outlined to P / 2 (lane P: root first, xmlns before id)
        val bgView = Regex("<FrameLayout[^>]*android:id=\"@android:id/background\"[^>]*>").find(x)?.value ?: ""
        check("$f: the root is @android:id/background with clipToOutline", listOf(bgView.contains("android:clipToOutline=\"true\""),
            x.indexOf(bgView) == x.indexOf("<FrameLayout")), listOf(true, true))
        check("$f: the pill frame clips to its outline", Regex("<FrameLayout[^>]*>").findAll(x).drop(1).firstOrNull()?.value
            ?.contains("android:clipToOutline=\"true\"") == true, true)
        check("$f: glyph = lane A's ic_w11_alarm", x.contains("@drawable/ic_w11_alarm\""), true)
    }
    val sh = p11Res("layout/widget_pill_sh.xml")
    check("widget_pill_sh: every TextView has the see-through shadow (w_shadow, radius 6)", Regex("<TextView[\\s\\S]*?/>").findAll(sh)
        .count { !it.value.contains("android:shadowColor=\"@color/w_shadow\"") || !it.value.contains("android:shadowRadius=\"6\"") }, 0)
    check("widget_pill_sh = widget_pill + the shadow attributes (same ids)", Regex("@\\+id/(\\w+)").findAll(sh).map { it.groupValues[1] }.toList(),
        Regex("@\\+id/(\\w+)").findAll(p11Res("layout/widget_pill.xml")).map { it.groupValues[1] }.toList())
    // icons (lane A, art/1.1/drawable): 24 x 24 white vectors, tinted from code
    for (n in listOf("ic_w11_alarm", "ic_w11_alarm_off", "ic_w11_snooze")) {
        val v = p11Res("drawable/$n.xml")
        check("$n: 24x24 vector, white fill", listOf(v.contains("<vector"), v.contains("android:viewportWidth=\"24\""),
            v.contains("android:viewportHeight=\"24\""), v.contains("#FFFFFF", ignoreCase = true)), listOf(true, true, true, true))
    }
    // colours (after the v11-int merge): lane T's roles (colors_widget_11.xml), no duplicate pill colours; the values are
    // cross-checked here against the spec's tables (tokens.json + C2) as lane P read them
    val col = p11Res("values/colors_widget_11.xml")
    val colN = p11Res("values-night/colors_widget_11.xml")
    fun c(x: String, n: String): String? = Regex("<color name=\"$n\">([^<]+)</color>").find(x)?.groupValues?.get(1)?.trim()
    val roles = listOf("container", "on_container", "container2", "pill_disc", "pill_icon")
    check("pill roles: Wallpaper day = A1 100 / 900 / 700 / 600 / 0", roles.map { c(col, "w_wall_d_$it") }, listOf("100", "900", "700", "600", "0")
        .map { "@android:color/system_accent1_$it" })
    check("pill roles: Wallpaper night (C2) = A1 700 / 10 / 100 / 800 / 0", roles.map { c(col, "w_wall_n_$it") }, listOf("700", "10", "100", "800", "0")
        .map { "@android:color/system_accent1_$it" })
    check("pill roles: Wakelu day", roles.map { c(col, "w_day_$it") }, listOf("#FFFCE7CC", "#FF1B1D26", "#FF6A4413", "#FF1E2A4D", "#FFFFB04A"))
    check("pill roles: Wakelu night", roles.map { c(col, "w_night_$it") }, listOf("#FF26315A", "#FFF7F3EA", "#FFF5C98B", "#FFFFB04A", "#FF1A2136"))
    check("pill roles: auto + Wallpaper aliases follow dark mode (values day, values-night night)", listOf(
        roles.map { c(col, "w_wall_$it") } == roles.map { "@color/w_wall_d_$it" }, roles.map { c(colN, "w_wall_$it") } == roles.map { "@color/w_wall_n_$it" },
        roles.map { c(col, "w_auto_$it") } == roles.map { "@color/w_day_$it" }, roles.map { c(colN, "w_auto_$it") } == roles.map { "@color/w_night_$it" }),
        listOf(true, true, true, true))
    check("no duplicate pill colours left (colors_11pill.xml gone, no w11p_ colour)", listOf(
        java.io.File("app/src/main/res/values/colors_11pill.xml").exists(), java.io.File("app/src/main/res/values-night/colors_11pill.xml").exists(),
        (java.io.File("app/src/main/res").listFiles() ?: emptyArray()).filter { it.name.startsWith("values") }.flatMap { (it.listFiles() ?: emptyArray()).toList() }
            .any { Regex("<color name=\"w11p_").containsMatchIn(it.readText()) }), listOf(false, false, false))
    check("preview layout + vector: the Wallpaper colors roles (§g)", listOf(p11Res("layout/widget_pill_preview.xml"), p11Res("drawable/w11p_preview.xml")).map { x ->
        listOf("@color/w_wall_container", "@color/w_wall_on_container", "@color/w_wall_container2", "@color/w_wall_pill_disc", "@color/w_wall_pill_icon").all { x.contains(it) } },
        listOf(true, true))
    // WidgetPill colours through lane T's Ink roles on the container surface (c.4: fill alpha follows the transparency,
    // ON_CONTAINER / CONTAINER2 go black / white above 10 %, PILL_DISC / PILL_ICON stay opaque)
    check("WidgetPill: Ink roles (background, PILL_DISC fill, PILL_ICON glyph, ON_CONTAINER time, CONTAINER2 lines)", listOf(
        pill.contains("ink.background(rv, R.id.w11p_bg)"), pill.contains("ink.fill(rv, R.id.w11p_disc, Ink.Role.PILL_DISC)"),
        pill.contains("ink.icon(rv, R.id.w11p_icon, Ink.Role.PILL_ICON)"),
        pill.contains("ink.text(rv, R.id.w11p_time, if (on) Ink.Role.ON_CONTAINER else Ink.Role.CONTAINER2)"),
        Regex("ink\\.text\\(rv, [\\w.]+, Ink\\.Role\\.CONTAINER2\\)").findAll(pill).count(), pill.contains("setColor(") || pill.contains("setColorInt(")),
        listOf(true, true, true, true, 5, false))   // CONTAINER2: label line, day, marker, countdown, empty sub
    val hostSrc = f15Src("widget/WidgetHost.kt")
    check("WidgetHost: the pill's Ink sees through its container (Surface.CONTAINER), both Ink sites", listOf(
        hostSrc.contains("fun surface(kind: WidgetKind): Ink.Surface = if (kind == WidgetKind.NEXT_COMPACT) Ink.Surface.CONTAINER else Ink.Surface.CARD"),
        Regex("Ink\\(ctx, opts, [^\\n]*surface\\(kind\\)\\)").findAll(hostSrc).count()), listOf(true, 2))
    // strings: both languages complete; Taiwan wording (點一下, never 輕觸); the spec's names (§f)
    val enX = p11Res("values/strings_11pill.xml")
    val en = Regex("<string name=\"([^\"]+)\"").findAll(enX).map { it.groupValues[1] }.toList()
    val zhX = p11Res("values-zh-rTW/strings_11pill.xml")
    val zh = Regex("<string name=\"([^\"]+)\"").findAll(zhX).map { it.groupValues[1] }.toList()
    check("strings_11pill: EN = zh names, 7 names, all p11_", listOf(en.sorted() == zh.sorted(), en.size, en.all { it.startsWith("p11_") }),
        listOf(true, 7, true))
    fun sv(x: String, n: String): String? = Regex("<string name=\"$n\">([^<]*)</string>").find(x)?.groupValues?.get(1)
    check("strings_11pill: the preview sample digits (§g 6:30, both languages)", listOf(sv(enX, "p11_pv_digits"), sv(zhX, "p11_pv_digits")),
        listOf("6:30", "6:30"))
    check("strings_11pill: §f name / description / gallery chip", listOf(sv(enX, "p11_widget_name"), sv(zhX, "p11_widget_name"), sv(enX, "p11_widget_desc"),
        sv(zhX, "p11_widget_desc"), sv(enX, "p11_chip"), sv(zhX, "p11_chip")), listOf("Next alarm (compact)", "下一個鬧鐘（精簡）",
        "The time of your very next alarm, at a glance", "一眼看到下一個鬧鐘的時間", "Compact", "精簡"))
    check("strings_11pill: §e.1 empty-state subs", listOf(sv(enX, "p11_tap_add"), sv(zhX, "p11_tap_add"), sv(enX, "p11_tap_open"), sv(zhX, "p11_tap_open")),
        listOf("Tap to add", "點一下新增", "Tap to open", "點一下開啟"))
    check("strings_11pill zh: 點一下, no 輕觸", listOf(zhX.contains("點一下"), zhX.contains("輕觸")), listOf(true, false))
    // upgrade: the existing kinds keep their ordinals (placed widgets, the pin callback's ordinal extra, pv_ keys)
    val kinds = runCatching { Class.forName("com.lulabs.wakelu.widget.WidgetKind").enumConstants.map { (it as Enum<*>).name } }.getOrDefault(emptyList())
    check("WidgetKind: ALARMS=0 NEXT=1 CLOCK=2, NEXT_COMPACT appended (C3)", kinds, listOf("ALARMS", "NEXT", "CLOCK", "NEXT_COMPACT"))
    // wiring: every exhaustive when(kind) site has the pill
    val host = f15Src("widget/WidgetHost.kt")
    check("WidgetHost: provider / build / sizes for NEXT_COMPACT", listOf(host.contains("WidgetKind.NEXT_COMPACT -> ComponentName(ctx, NextCompactWidgetProvider::class.java)"),
        host.contains("WidgetKind.NEXT_COMPACT -> WidgetPill.build("), Regex("WidgetKind.NEXT_COMPACT -> \\d+ to \\d+").findAll(host).count()), listOf(true, true, 2))
    check("providers: NextCompactWidgetProvider extends WakeluWidgetProvider",
        f15Src("widget/WidgetProviders.kt").contains("class NextCompactWidgetProvider : WakeluWidgetProvider()"), true)
    check("previews / config / gallery know the pill", listOf(f15Src("widget/WidgetPreviews.kt").contains("WidgetKind.NEXT_COMPACT -> R.layout.widget_pill_preview"),
        f15Src("widget/WidgetConfigActivity.kt").contains("NextCompactWidgetProvider::class.java.name -> WidgetKind.NEXT_COMPACT"),
        f15Src("ui/WidgetGalleryActivity.kt").contains("WidgetKind.NEXT_COMPACT -> R.string.p11_widget_name"),
        f15Src("ui/gallery/GalleryPreview.kt").contains("WidgetKind.NEXT_COMPACT -> listOf(CellSize(2, 1), CellSize(3, 1), CellSize(4, 1))")),
        listOf(true, true, true, true))
    check("gallery: the Compact chip right after Next alarm (§f / §g)", f15Src("ui/WidgetGalleryActivity.kt")
        .contains("listOf(WidgetKind.ALARMS, WidgetKind.NEXT, WidgetKind.NEXT_COMPACT, WidgetKind.CLOCK)"), true)
    // C1: the digits are measured in the face they are drawn in
    val fit = f15Src("widget/WidgetFit.kt")
    check("WidgetFit: BOLD_NUM = sans-serif bold tnum, painted bold", listOf(fit.contains("val BOLD_NUM = Face(\"sans-serif\", true, Typeface.BOLD)"),
        fit.contains("Typeface.create(face.family, face.style)"),
        fit.contains("class Face(val family: String, val tnum: Boolean, val style: Int = Typeface.NORMAL)")), listOf(true, true, true))   // lane T's Face form
}

// ---- 1.1.1 per-row widget switch ids (BUILD_BRIEF_1.1.1.md; QE11-R F6 follow-up) ----------------------------
// The compiled ids themselves (R.id values from the real classes.jar): every static row / Groups-block row switch id
// distinct, the two pools disjoint, list + overflow ids outside both, the shared 1.1.0 ids gone. Reached by reflection
// so the group also compiles and runs on a tree without WidgetSwitchIds (the failing-first run).
fun v111SwitchIdTests() {
    group = "v111-sw"
    // 1.1.1 (C2, after suites v111b: this group crashed the run). R classes are compile-only (never in classes.jar:
    // tools/build_apk.sh r-gate; their values are inlined), and the boxes' runtime classpath has no android.jar, so
    // Class.getMethod (it resolves EVERY declared signature, incl. view(Context): RemoteViews) threw
    // NoClassDefFoundError android/content/Context. So: fields via getDeclaredField, row() / group() via MethodHandles
    // (resolves one method by name + type). The id NAMES (pools = w_row_sw_0..47 / w_grp_sw_0..15 + _l / _x, declared in
    // ids_111sw.xml, = WidgetSwitchIds.kt) and "the shared 1.1.0 w_row_sw / w_grp_sw are referenced nowhere" are
    // v10-rowsw Part A / B (parsed res + Kotlin); this group checks the COMPILED values.
    val cls = runCatching { Class.forName("com.lulabs.wakelu.widget.WidgetSwitchIds") }.getOrNull()
    check("WidgetSwitchIds exists", cls != null, true)
    if (cls == null) return
    fun fld(n: String): Any? = cls.getDeclaredField(n).apply { isAccessible = true }.get(null)
    val inst = fld("INSTANCE")
    val pi = Int::class.javaPrimitiveType!!
    val mt = java.lang.invoke.MethodType.methodType(pi, pi)
    val lk = java.lang.invoke.MethodHandles.publicLookup()
    val rowH = lk.findVirtual(cls, "row", mt)
    val grpH = lk.findVirtual(cls, "group", mt)
    fun row(i: Int) = rowH.invokeWithArguments(inst, i) as Int
    fun grp(i: Int) = grpH.invokeWithArguments(inst, i) as Int
    val pool = (fld("ROW") as IntArray).toList()
    val gpool = (fld("GROUP") as IntArray).toList()
    check("ROW pool = 48 ids, GROUP pool = 16 ids", listOf(pool.size, gpool.size), listOf(48, 16))
    val rowIds = (0 until 48).map { row(it) }
    val grpIds = (0 until 16).map { grp(it) }
    check("row(0..47) = ROW[0..47]", rowIds, pool)
    check("group(0..15) = GROUP[0..15]", grpIds, gpool)
    check("48 row ids pairwise distinct", rowIds.toSet().size, 48)
    check("16 group ids pairwise distinct", grpIds.toSet().size, 16)
    check("row and group pools disjoint", rowIds.toSet().intersect(grpIds.toSet()).size, 0)
    val extra = listOf(row(-1), row(48), grp(-1), grp(16))
    check("list / overflow ids = ROW_LIST, ROW_OVERFLOW, GROUP_LIST, GROUP_OVERFLOW",
        extra, listOf(fld("ROW_LIST"), fld("ROW_OVERFLOW"), fld("GROUP_LIST"), fld("GROUP_OVERFLOW")))
    check("list / overflow ids distinct and outside both pools",
        extra.toSet().size == 4 && extra.none { it in rowIds || it in grpIds }, true)
    check("row(-5) = the list id, row(1000) = the overflow id", listOf(row(-5), row(1000)), listOf(row(-1), row(48)))
    check("every switch id is a compiled app view id (package 0x7f, one resource type, non-zero)", run {
        val all = rowIds + grpIds + extra
        all.all { it != 0 && (it ushr 24) == 0x7f } && all.map { (it ushr 16) and 0xff }.toSet().size == 1
    }, true)
    // a widget's static rows: the ids its first n rows get are pairwise distinct for every n the pool covers, and
    // one Groups block after them adds no repeat
    check("first n rows + first g groups: no repeated id (n 0..48, g 0..16)",
        (0..48).all { n -> (0..16).all { g -> val ids = (0 until n).map { row(it) } + (0 until g).map { grp(it) }; ids.toSet().size == ids.size } }, true)
}
