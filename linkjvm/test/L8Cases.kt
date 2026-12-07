package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.link.AgentLevel
import com.lulabs.wakelu.link.ApprovalLine
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkWire
import com.lulabs.wakelu.link.LocalAgent
import com.lulabs.wakelu.link.PendingApproval
import com.lulabs.wakelu.link.PlanOut
import com.lulabs.wakelu.link.SyncPlan
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Lane L8 (Link 0.3.0 preview vc304, Nov 9 2026): emulator QA Q2b findings on vc303 — N1 (heads-up title cut before the
 * alarm), N4 (days-off count cut), N6 (MUST: pause date cut where one-tap Allow shows), N3 (dialog title capped), N8 (a
 * token fetched just to be deleted), N9 (released-phone status text). Pure cases through LinkCopy.headsUp with a measurer
 * calibrated on the Q2b screenshots, string cases from both strings_link.xml files, and structural checks of the
 * Android-layer sources snapshotted as text (jvm/tools/snap_android_src.sh).
 *
 * Measurer: per-character advances (milli-em) = a sans-serif face scaled so that the Q2b strings reproduce at 14 sp on
 * the 360 dp emulator — "QA wants to pause the 8:45…" 181.5 dp (ink 177 dp) and "Paused until: Not paused → Feb 1…"
 * 218.4 dp (ink 217 dp); CJK and full-width forms 1 em. Widths are in dp (density 1), so availPx = huAvailDp.
 */
object L8Cases {
    private val ADV: Map<Char, Int> = mapOf(
        ' ' to 247, '!' to 256, '"' to 388, '#' to 614, '\$' to 543, '%' to 789, '&' to 695, '\'' to 214, '(' to 285, ')' to 285,
        '*' to 523, '+' to 543, ',' to 255, '-' to 306, '.' to 255, '/' to 353, '0' to 543, '1' to 543, '2' to 543, '3' to 543,
        '4' to 543, '5' to 543, '6' to 543, '7' to 543, '8' to 543, '9' to 543, ':' to 255, ';' to 255, '<' to 543, '=' to 543,
        '>' to 543, '?' to 412, '@' to 854, 'A' to 607, 'B' to 618, 'C' to 600, 'D' to 694, 'E' to 528, 'F' to 493, 'G' to 692,
        'H' to 704, 'I' to 322, 'J' to 259, 'K' to 588, 'L' to 498, 'M' to 862, 'N' to 722, 'O' to 742, 'P' to 575, 'Q' to 742,
        'R' to 591, 'S' to 522, 'T' to 528, 'U' to 694, 'V' to 570, 'W' to 884, 'X' to 557, 'Y' to 538, 'Z' to 543, '[' to 313,
        '\\' to 353, ']' to 313, '^' to 543, '_' to 422, '`' to 267, 'a' to 533, 'b' to 584, 'c' to 456, 'd' to 584, 'e' to 536,
        'f' to 327, 'g' to 584, 'h' to 587, 'i' to 245, 'j' to 245, 'k' to 507, 'l' to 245, 'm' to 888, 'n' to 587, 'o' to 575,
        'p' to 584, 'q' to 584, 'r' to 392, 's' to 455, 't' to 343, 'u' to 587, 'v' to 483, 'w' to 747, 'x' to 503, 'y' to 484,
        'z' to 446, '{' to 361, '|' to 523, '}' to 361, '~' to 543, '·' to 255, '…' to 751, '–' to 475, '—' to 950, '×' to 543,
        '←' to 760, '→' to 760
    )

    /** Width in em of [s] in the calibrated face. */
    fun em(s: String): Double = s.sumOf { c -> (ADV[c] ?: if (c.code >= 0x2E80) 1000 else 600) / 1000.0 }

    /** The phone's TextPaint measurer at smallest width [w] dp and font scale [f] (both lines at 14 sp). */
    class Meter(val w: Int, val f: Double) : LinkCopy.Measure {
        override fun title(s: String): Float = (LinkCopy.HU_TITLE_SP * f * em(s)).toFloat()
        override fun text(s: String): Float = (LinkCopy.HU_TEXT_SP * f * em(s)).toFloat()
        override val availPx: Float = LinkCopy.huAvailDp(w)
    }

    /** What the heads-up really shows (truth model): the same glyphs [wider] × as wide (an OEM font), on the width the
     *  Q2b template leaves (W − 140 dp: text from 68 dp, ~72 dp of expand button + margins on the right). */
    private fun realFits(s: String, w: Int, f: Double, wider: Double): Boolean = 14.0 * f * em(s) * wider <= (w - 140).toDouble()

    // -------------------------------------------------------------------------------- strings + formats (test side)
    private lateinit var EN: Map<String, String>
    private lateinit var ZH: Map<String, String>

    private fun unesc(v: String): String = v.replace("\\'", "'").replace("\\\"", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** strings_link.xml + java.time with the app's patterns (Fmt): EN "MMM d, y" / "EEE, MMM d", zh-TW "y年M月d日" /
     *  "M月d日 EEE"; times "6:30 AM" / "上午 6:30". */
    class TR(private val map: Map<String, String>, val zh: Boolean) : LinkCopy.Res {
        private val loc: Locale = if (zh) Locale.TRADITIONAL_CHINESE else Locale.US
        override fun str(key: String, vararg args: Any): String {
            val v = map[key] ?: throw IllegalStateException("no string $key")
            return String.format(loc, v, *args)
        }
        override fun time(hour: Int, minute: Int): String {
            val h = if (hour % 12 == 0) 12 else hour % 12
            val t = String.format(Locale.US, "%d:%02d", h, minute)
            return if (zh) (if (hour < 12) "上午 " else "下午 ") + t else t + (if (hour < 12) " AM" else " PM")
        }
        override fun date(iso: String, year: Boolean): String {
            val p = if (zh) (if (year) "y年M月d日" else "M月d日") else (if (year) "MMM d, y" else "MMM d")
            return LocalDate.parse(iso).format(DateTimeFormatter.ofPattern(p, loc))
        }
        override val yearFirst: Boolean get() = zh
        override fun ring(epochMs: Long): String {
            val z = Instant.ofEpochMilli(epochMs).atZone(F.ZONE)
            val y = z.year != F.TODAY.year
            val p = if (zh) (if (y) "y年M月d日 EEE" else "M月d日 EEE") else (if (y) "EEE, MMM d, y" else "EEE, MMM d")
            return str("link_hv_ring", z.toLocalDate().format(DateTimeFormatter.ofPattern(p, loc)), time(z.hour, z.minute))
        }
        override fun value(field: String, v: String): String = when (field) {
            LinkCopy.F_ENABLED -> str(if (v == "true") "link_v_on" else "link_v_off")
            LinkCopy.F_TIME -> v.split(':').let { time(it[0].toInt(), it[1].toInt()) }
            LinkCopy.F_VOLUME -> "$v%"
            LinkCopy.F_LABEL -> v.ifEmpty { str("link_v_no_label") }
            LinkCopy.F_PAUSED -> if (v.isEmpty()) str("link_v_not_paused") else date(v, true)
            else -> v
        }
    }

    private fun en() = TR(EN, false)
    private fun zh() = TR(ZH, true)

    private fun ch(vararg p: Pair<String, Any?>): Map<String, Any?> = linkedMapOf(*p)
    private fun feed(env: FakeEnv, st: LinkState, vararg cmds: Map<String, Any?>): PlanOut =
        SyncPlan.processCommands(LinkWire.decodeCommands(F.body(*cmds), env.now, F.TODAY).items, st, env)

    private val AGENTS = PlanCases.CONFIRMED + LocalAgent("main-server", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY) +
        LocalAgent("claude-code", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY) +
        LocalAgent("a-very-long-agent-name-for-tests", AgentLevel.FULL, confirmedAt = F.NOW - F.DAY)
    private val ON = LinkState(enabled = true, agents = AGENTS)
    private var n = 0

    /** A request through the real decode + plan path on U1 set to [hour]:[minute] (label [label]). */
    private fun pend(agent: String, change: Map<String, Any?>, hour: Int = 7, minute: Int = 0, label: String = ""): Pair<PendingApproval?, com.lulabs.wakelu.engine.Alarm?> {
        val env = FakeEnv(F.base())
        env.d = env.d.withAlarm(env.d.alarm(1)!!.copy(hour = hour, minute = minute, label = label))
        val p = feed(env, ON, F.cmd(F.cid(8000 + n++), agent, "full", change)).state.pending.lastOrNull()
        return p to env.d.alarm(1)
    }

    /** A request built directly (for value forms the plan path can't reach from F.NOW, e.g. 12 silenced alarms). */
    private fun direct(agent: String, action: ChangeAction, change: Map<String, Any?>, lines: List<ApprovalLine>, owner: String = "user") =
        PendingApproval("c_l8_${n++}", "r_l8_$n", agent, AgentLevel.FULL, action, F.U1, F.NOW, F.NOW + F.DAY, LinkJson.write(change),
            "guard:user-alarm", lines = lines, owner = owner)

    private fun hu(p: PendingApproval, a: com.lulabs.wakelu.engine.Alarm?, r: LinkCopy.Res = en(), w: Int = 360, f: Double = 1.0) =
        LinkCopy.headsUp(p, a, F.NOW, r, Meter(w, f))

    fun run(root: File) {
        T.group = "l8"
        EN = StringsCases.parse(File(root, "res/values/strings_link.xml")).associate { it.name to unesc(it.value) }
        ZH = StringsCases.parse(File(root, "res/values-zh-rTW/strings_link.xml")).associate { it.name to unesc(it.value) }
        calibration()
        compactTitles()
        compactValues()
        fitGuard()
        zhCopy()
        property()
        strings(root)
        android(root)
    }

    // ------------------------------------------------------------------------------------------------- calibration
    private fun calibration() {
        val title = 14.0 * em("QA wants to pause the 8:45…"); val text = 14.0 * em("Paused until: Not paused → Feb 1…")
        T.check("l8.cal.q2b-title", kotlin.math.abs(title - 177.0) <= 177.0 * 0.05) { "%.1f".format(title) }
        T.check("l8.cal.q2b-text", kotlin.math.abs(text - 217.0) <= 217.0 * 0.03) { "%.1f".format(text) }
        // the Q2b text line was cut at "Feb 1…": the next character no longer fit the real width (W − 140 at 360 dp)
        T.check("l8.cal.q2b-cut", !realFits("Paused until: Not paused → Feb 1, 2…", 360, 1.0, 1.0)) { "%.1f".format(14.0 * em("Paused until: Not paused → Feb 1, 2…")) }
        T.check("l8.cal.avail", kotlin.math.abs(LinkCopy.huAvailDp(360) - 205.2f) < 0.01f && LinkCopy.huAvailDp(412) == LinkCopy.huAvailDp(900) &&
            kotlin.math.abs(LinkCopy.huAvailDp(412) - 252f) < 0.01f && LinkCopy.huAvailDp(0) == 0f && LinkCopy.huAvailDp(100) == 0f) { "${LinkCopy.huAvailDp(360)}" }
        T.check("l8.cal.constants", LinkCopy.HU_CAP_DP == 412 && LinkCopy.HU_CHROME_DP == 132 && LinkCopy.HU_MARGIN == 0.90f &&
            LinkCopy.HU_TITLE_SP == 14f && LinkCopy.HU_TEXT_SP == 14f)
        T.check("l8.cal.unknown-width-no-allow", !LinkCopy.huFits(object : LinkCopy.Measure {
            override fun title(s: String) = 1f; override fun text(s: String) = 1f; override val availPx = 0f }, "QA: pause 8:45 AM?", "Until Feb 1, 2027"))
    }

    // ---------------------------------------------------------------------------------------------- N1: titles
    private fun compactTitles() {
        val r = en()
        val (off, offA) = pend("qa", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 0)
        T.eq("l8.n1.6a-title", off?.let { LinkCopy.huTitle(it, offA, r) }, "QA: turn off 10:00 PM?")
        val (pause, pauseA) = pend("qa", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), 8, 45)
        T.eq("l8.n1.6f-title", pause?.let { LinkCopy.huTitle(it, pauseA, r) }, "QA: pause 8:45 AM?")
        val (skip, skipA) = pend("qa", ch("type" to "skip_next", "uuid" to F.U1))
        T.eq("l8.n1.skip-title", skip?.let { LinkCopy.huTitle(it, skipA, r) }, "QA: skip 7:00 AM?")
        val (vol, volA) = pend("qa", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L)))
        T.eq("l8.n1.edit-title", vol?.let { LinkCopy.huTitle(it, volA, r) }, "QA: change 7:00 AM?")
        val (moved, movedA) = pend("qa", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 6L)))
        T.check("l8.n1.edit-time-title", moved != null && LinkCopy.actionKey(moved) == "edit" && LinkCopy.huTitle(moved, movedA, r) == "QA: change 7:00 AM?") { "${moved?.let { LinkCopy.huTitle(it, movedA, r) }}" }
        val (del, delA) = pend("qa", ch("type" to "delete", "uuid" to F.U1))
        T.eq("l8.n1.delete-title", del?.let { LinkCopy.huTitle(it, delA, r) }, "QA: delete 7:00 AM?")
        val (dOff, _) = pend("qa", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27"))
        T.eq("l8.n1.daysoff-title", dOff?.let { LinkCopy.huTitle(it, null, r) }, "QA: add days off?")
        val (dOne, _) = pend("qa", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-26"))
        T.eq("l8.n1.daysoff-one-title", dOne?.let { LinkCopy.huTitle(it, null, r) }, "QA: add a day off?")
        val dRem = direct("qa", ChangeAction.DAYS_OFF, ch("type" to "days_off_remove", "from" to "2026-11-26", "to" to "2026-11-27"), emptyList(), owner = "")
        T.eq("l8.n1.daysoff-remove-title", LinkCopy.huTitle(dRem, null, r), "QA: remove days off?")
        val on = direct("qa", ChangeAction.ENABLE, ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to true), emptyList())
        T.eq("l8.n1.on-title", LinkCopy.huTitle(on, offA, r), "QA: turn on 10:00 PM?")
        val add = direct("qa", ChangeAction.ADD, ch("type" to "add", "hour" to 6L, "minute" to 15L), emptyList())
        T.eq("l8.n1.add-title", LinkCopy.huTitle(add, null, r), "QA: add 6:15 AM?")
        T.eq("l8.n1.unknown-alarm-title", off?.let { LinkCopy.huTitle(it, null, r) }, "QA: turn off an alarm?")
        T.eq("l8.n1.every-action-key", LinkCopy.ACTIONS.map { LinkCopy.HU_PREFIX + it }.filter { EN[it].isNullOrEmpty() || ZH[it].isNullOrEmpty() }, emptyList<String>())
        // a 40-character label never reaches the compact title; the full sentence (expanded title) still carries it
        val long = "L".repeat(39) + "!"
        val (lp, la) = pend("qa", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 0, label = long)
        T.check("l8.n1.long-label-title", lp != null && la?.label == long && LinkCopy.huTitle(lp, la, r) == "QA: turn off 10:00 PM?") { "${lp?.let { LinkCopy.huTitle(it, la, r) }}" }
        T.check("l8.n1.long-label-full-sentence", lp != null && LinkCopy.want(lp, la).let { it.key == "link_want_off" && it.alarm?.label == long })
        T.check("l8.n1.long-label-same-fit", lp != null && off != null && hu(lp, la) == hu(off, offA)) { "${lp?.let { hu(it, la) }}" }
        val (ls, lsA) = pend("main-server", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 45)
        T.eq("l8.n1.agent-name", ls?.let { LinkCopy.huTitle(it, lsA, r) }, "Main Server: turn off 10:45 PM?")
    }

    // ------------------------------------------------------------------------------------- N6 / N4: value lines
    private fun compactValues() {
        val r = en()
        val (off, offA) = pend("qa", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 0)
        T.check("l8.n6.off-value", off != null && hu(off, offA).let { it.value == "On → Off" && it.content == "On → Off · Your alarm" }) { "${off?.let { hu(it, offA) }}" }
        val (pause, pauseA) = pend("qa", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), 8, 45)
        T.check("l8.n6.pause-value", pause != null && hu(pause, pauseA).let { it.value == "Until Feb 1, 2027" && it.content == "Until Feb 1, 2027 · Your alarm" }) { "${pause?.let { hu(it, pauseA) }}" }
        // the year is always there, also for a date this year
        val pSoon = direct("qa", ChangeAction.PAUSE, ch("type" to "pause_until", "uuid" to F.U1, "until" to "2026-11-20"), listOf(ApprovalLine(LinkCopy.F_PAUSED, "", "2026-11-20")))
        T.eq("l8.n6.pause-this-year", hu(pSoon, offA).value, "Until Nov 20, 2026")
        val rePause = direct("qa", ChangeAction.PAUSE, ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), listOf(ApprovalLine(LinkCopy.F_PAUSED, "2027-01-05", "2027-02-01")))
        T.eq("l8.n6.re-pause-value", hu(rePause, offA).value, "Jan 5, 2027 → Feb 1, 2027")
        val (skip, skipA) = pend("qa", ch("type" to "skip_next", "uuid" to F.U1))
        T.check("l8.n6.skip-value", skip != null && hu(skip, skipA).let { it.value == "Skips Mon, Nov 9, 7:00 AM" && it.content == "Skips Mon, Nov 9, 7:00 AM · Your alarm" && it.allow }) { "${skip?.let { hu(it, skipA) }}" }
        val jan4 = ZonedDateTime.of(2027, 1, 4, 7, 0, 0, 0, F.ZONE).toInstant().toEpochMilli()
        val skipNext = direct("qa", ChangeAction.SKIP_NEXT, ch("type" to "skip_next", "uuid" to F.U1), listOf(ApprovalLine(LinkCopy.F_SKIP, "", jan4.toString())))
        T.eq("l8.n6.skip-next-year", hu(skipNext, skipA).value, "Skips Mon, Jan 4, 2027, 7:00 AM")
        val (vol, volA) = pend("qa", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L)))
        T.check("l8.n6.edit-value", vol != null && hu(vol, volA).let { it.value == "Volume: 70% → 20%" && it.content == "Volume: 70% → 20% · Your alarm" && it.allow }) { "${vol?.let { hu(it, volA) }}" }
        val dateEdit = direct("qa", ChangeAction.EDIT, ch("type" to "edit", "uuid" to F.U1, "patch" to ch("date" to "2027-01-03")), listOf(ApprovalLine(LinkCopy.F_DATE, "2027-01-02", "2027-01-03")))
        T.eq("l8.n6.edit-date-year", hu(dateEdit, offA).value, "Date: Jan 2, 2027 → Jan 3, 2027")
        // owner line: whose alarm (an agent's alarm turned off by another agent)
        val o3 = direct("qa", ChangeAction.DISABLE, ch("type" to "set_enabled", "uuid" to F.U3, "enabled" to false),
            listOf(ApprovalLine(LinkCopy.F_ENABLED, "true", "false")), owner = "agent:claude-code")
        T.check("l8.n6.owner-agent", hu(o3, offA).content == "On → Off · Created by Claude Code") { "${hu(o3, offA)}" }
        // days off (N4): the range with its year once, then the count; no owner line
        val (dOff, _) = pend("qa", ch("type" to "days_off_add", "from" to "2026-11-26", "to" to "2026-11-27"))
        val dv = dOff?.let { hu(it, null).value } ?: ""
        T.check("l8.n4.daysoff-plan-path", dOff != null && dOff.silences >= 1 && dv.startsWith("Nov 26 – Nov 27, 2026 · silences ") && hu(dOff, null).content == dv) { "$dv ${dOff?.silences}" }
        fun dLine(f: String, t: String, k: Int) = direct("qa", ChangeAction.DAYS_OFF, ch("type" to "days_off_add", "from" to f, "to" to t),
            listOf(ApprovalLine(LinkCopy.F_DAYSOFF, "", LinkCopy.daysOffValue(f, t, k))), owner = "")
        T.eq("l8.n4.daysoff-one-count", hu(dLine("2027-03-01", "2027-03-02", 1), null).value, "Mar 1 – Mar 2, 2027 · silences 1 alarm")
        T.eq("l8.n4.daysoff-12", hu(dLine("2027-03-01", "2027-03-02", 12), null).value, "Mar 1 – Mar 2, 2027 · silences 12 alarms")
        T.eq("l8.n4.daysoff-one-day", hu(dLine("2027-01-15", "2027-01-15", 1), null).value, "Jan 15, 2027 · silences 1 alarm")
        T.eq("l8.n4.daysoff-one-day-title", LinkCopy.huTitle(dLine("2027-01-15", "2027-01-15", 1), null, r), "QA: add a day off?")
        T.eq("l8.n4.daysoff-across-years", hu(dLine("2026-12-31", "2027-01-01", 2), null).value, "Dec 31, 2026 – Jan 1, 2027 · silences 2 alarms")
        T.eq("l8.n4.daysoff-no-count", hu(dLine("2027-03-01", "2027-03-02", 0), null).value, "Mar 1 – Mar 2, 2027")
        T.eq("l8.n4.daysoff-not-counted", hu(dLine("2027-03-01", "2027-03-02", -1), null).value, "Mar 1 – Mar 2, 2027")
        // not one-tap: no compact value (LinkText keeps the R2-1 Review text), but the compact title
        val (del, delA) = pend("qa", ch("type" to "delete", "uuid" to F.U1))
        T.check("l8.n6.delete-review", del != null && hu(del, delA).let { !it.allow && it.fit && it.value == null && it.content == null && it.title == "QA: delete 7:00 AM?" }) { "${del?.let { hu(it, delA) }}" }
        // R2-1's other conditions are unchanged: a label warning still takes Allow away
        val warned = off!!.copy(labelBy = "agent:qa", labelAt = F.NOW - 60_000)
        T.check("l8.n6.warning-still-review", !hu(warned, offA).allow && !LinkCopy.notifPlan(warned, F.NOW).allow)
    }

    // ----------------------------------------------------------------------------------------- N6: the fit guard
    private fun fitGuard() {
        val (pause, pauseA) = pend("qa", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), 8, 45)
        val h = hu(pause!!, pauseA)
        T.check("l8.fit.6f-allow-full-date", h.allow && h.fit && h.content!!.startsWith("Until Feb 1, 2027") &&
            realFits(h.value!! + "…", 360, 1.0, 1.0) && realFits(h.title, 360, 1.0, 1.0)) { "$h" }
        val (off, offA) = pend("qa", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 0)
        T.check("l8.fit.6a-allow", hu(off!!, offA).allow)
        // "Main Server" + "10:45 PM" still fits at 360 dp / font 1.0 for turn off, pause, skip and change
        val ls = listOf(
            pend("main-server", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 45),
            pend("main-server", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), 22, 45),
            pend("main-server", ch("type" to "skip_next", "uuid" to F.U1), 22, 45),
            pend("main-server", ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L)), 22, 45))
        T.check("l8.fit.main-server-360", ls.all { (p, a) -> p != null && hu(p, a).allow }) { ls.joinToString(" | ") { (p, a) -> "${p?.let { hu(it, a) }}" } }
        T.eq("l8.fit.main-server-title", ls[0].first?.let { hu(it, ls[0].second).title }, "Main Server: turn off 10:45 PM?")
        // font 1.3 at 360 dp: where the title no longer fits, Review + Deny with the same value-first line
        val (lp, la) = ls[0]
        val big = hu(lp!!, la, f = 1.3)
        T.check("l8.fit.font13-review", !big.allow && !big.fit && big.content == "On → Off · Your alarm" && LinkCopy.notifPlan(lp, F.NOW).allow &&
            !realFits(big.title, 360, 1.3, 1.0)) { "$big" }
        T.check("l8.fit.font13-short-stays", hu(pause, pauseA, f = 1.3).allow)
        T.check("l8.fit.font13-wider-phone", hu(lp, la, w = 412, f = 1.3).let { !it.allow } && hu(lp, la, w = 412, f = 1.1).allow)
        // days off with 12 silenced alarms: too long for 360 dp (Review); a 412 dp phone shows it all (Allow)
        val d12 = direct("qa", ChangeAction.DAYS_OFF, ch("type" to "days_off_add", "from" to "2027-03-01", "to" to "2027-03-02"),
            listOf(ApprovalLine(LinkCopy.F_DAYSOFF, "", LinkCopy.daysOffValue("2027-03-01", "2027-03-02", 12))), owner = "")
        val d360 = hu(d12, null); val d412 = hu(d12, null, w = 412)
        T.check("l8.fit.daysoff12", !d360.allow && !d360.fit && d360.content == "Mar 1 – Mar 2, 2027 · silences 12 alarms" &&
            d412.allow && realFits(d412.content!!, 412, 1.0, 1.0)) { "$d360 / $d412" }
        // the measured value includes "…" when an owner follows; a value that is the whole line is measured as it is
        val m = Meter(360, 1.0)
        T.check("l8.fit.ellipsis-rule", LinkCopy.huFits(m, "QA: x?", "Until Feb 1, 2027") &&
            m.text("Until Feb 1, 2027" + LinkCopy.HU_ELLIPSIS) > m.text("Until Feb 1, 2027"))
        // the same request on a narrow 300 dp phone at font 2.0: Review
        T.check("l8.fit.narrow-big-font", !hu(pause, pauseA, w = 300, f = 2.0).allow)
    }

    // ------------------------------------------------------------------------------------------------------ zh-TW
    private fun zhCopy() {
        val z = zh()
        val (pause, pauseA) = pend("qa", ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"), 8, 45)
        val h = hu(pause!!, pauseA, z)
        T.check("l8.zh.6f", h.title == "QA：暫停 上午 8:45？" && h.value == "暫停至 2027年2月1日" && h.content == "暫停至 2027年2月1日 · 你的鬧鐘" && h.allow) { "$h" }
        val (off, offA) = pend("qa", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 0)
        val o = hu(off!!, offA, z)
        T.check("l8.zh.6a", o.title == "QA：關閉 下午 10:00？" && o.value == "開啟 → 關閉" && o.content == "開啟 → 關閉 · 你的鬧鐘" && o.allow) { "$o" }
        val (skip, skipA) = pend("qa", ch("type" to "skip_next", "uuid" to F.U1))
        T.eq("l8.zh.skip", hu(skip!!, skipA, z).value, "略過 11月9日 週一 上午 7:00")
        fun dLine(f: String, t: String, k: Int) = direct("qa", ChangeAction.DAYS_OFF, ch("type" to "days_off_add", "from" to f, "to" to t),
            listOf(ApprovalLine(LinkCopy.F_DAYSOFF, "", LinkCopy.daysOffValue(f, t, k))), owner = "")
        T.eq("l8.zh.daysoff", hu(dLine("2027-03-01", "2027-03-02", 1), null, z).value, "2027年3月1日 至 3月2日 · 1 個鬧鐘不會響")
        T.eq("l8.zh.daysoff-12", hu(dLine("2027-03-01", "2027-03-02", 12), null, z).value, "2027年3月1日 至 3月2日 · 12 個鬧鐘不會響")
        T.eq("l8.zh.daysoff-across-years", hu(dLine("2026-12-31", "2027-01-01", 2), null, z).value, "2026年12月31日 至 2027年1月1日 · 2 個鬧鐘不會響")
        T.eq("l8.zh.daysoff-title", LinkCopy.huTitle(dLine("2027-03-01", "2027-03-02", 1), null, z), "QA：新增休假日？")
        T.eq("l8.zh.daysoff-one-title", LinkCopy.huTitle(dLine("2027-01-15", "2027-01-15", 1), null, z), "QA：新增一天休假日？")
        val (ls, lsA) = pend("main-server", ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false), 22, 45)
        val lz = hu(ls!!, lsA, z)
        T.check("l8.zh.main-server-360", lz.title == "Main Server：關閉 下午 10:45？" && lz.allow) { "$lz" }
        T.eq("l8.zh.unknown-alarm", LinkCopy.huTitle(off, null, z), "QA：關閉 某個鬧鐘？")
    }

    // ------------------------------------------------------- property: Allow never shows with the value cut
    private fun property() {
        val agents = listOf("qa", "main-server", "claude-code", "a-very-long-agent-name-for-tests")
        val reqs = ArrayList<Pair<PendingApproval, com.lulabs.wakelu.engine.Alarm?>>()
        for (ag in agents) for ((hh, mm) in listOf(22 to 45, 7 to 0)) {
            listOf(ch("type" to "set_enabled", "uuid" to F.U1, "enabled" to false),
                ch("type" to "pause_until", "uuid" to F.U1, "until" to "2027-02-01"),
                ch("type" to "skip_next", "uuid" to F.U1),
                ch("type" to "edit", "uuid" to F.U1, "patch" to ch("volume" to 20L)),
                ch("type" to "edit", "uuid" to F.U1, "patch" to ch("hour" to 6L))).forEach { c ->
                val (p, a) = pend(ag, c, hh, mm, label = "Gym bag + shoes")
                if (p != null) reqs += p to a
            }
            for ((f, t, k) in listOf(Triple("2027-03-01", "2027-03-02", 1), Triple("2027-03-01", "2027-03-02", 12), Triple("2027-01-15", "2027-01-15", 1))) {
                reqs += direct(ag, ChangeAction.DAYS_OFF, ch("type" to "days_off_add", "from" to f, "to" to t),
                    listOf(ApprovalLine(LinkCopy.F_DAYSOFF, "", LinkCopy.daysOffValue(f, t, k))), owner = "") to null
            }
        }
        T.check("l8.prop.requests", reqs.size == agents.size * 2 * (5 + 3)) { "${reqs.size}" }
        val fonts = listOf(0.85, 0.9, 1.0, 1.1, 1.15, 1.3, 1.5, 1.75, 2.0)
        var evals = 0; var allows = 0; var reviews = 0; var extraAllow = 0
        val bad = ArrayList<String>()
        for (res in listOf(en(), zh())) for (w in 300..412 step 4) for (f in fonts) for ((p, a) in reqs) {
            val h = LinkCopy.headsUp(p, a, F.NOW, res, Meter(w, f))
            evals++
            if (h.allow && !LinkCopy.notifPlan(p, F.NOW).allow) extraAllow++
            if (!h.allow) { reviews++; continue }
            allows++
            val v = h.value ?: ""
            val visible = if (h.content == v) v else v + "…"
            for (wider in listOf(1.0, 1.05)) {
                if (!realFits(h.title, w, f, wider) || !realFits(visible, w, f, wider)) bad += "w=$w f=$f x$wider ${h.title} | $visible"
            }
        }
        T.check("l8.prop.never-cut", bad.isEmpty()) { "${bad.size}: " + bad.take(5).joinToString(" ; ") }
        T.check("l8.prop.never-adds-allow", extraAllow == 0) { "$extraAllow" }
        println("L8 PROPERTY evals=$evals allow=$allows review=$reviews")
        T.check("l8.prop.allows-and-reviews", allows >= evals / 10 && reviews >= evals / 10) { "evals=$evals allow=$allows review=$reviews" }
        // typical phones at font 1.0 (HyperOS 393 dp, Samsung 384 dp): every one-tap request from "qa" / "main-server" except days off
        val mine = reqs.filter { (p, _) -> p.agent in setOf("qa", "main-server") && p.action != ChangeAction.DAYS_OFF }
        T.check("l8.prop.the user's-phones", listOf(384, 393).all { w -> mine.all { (p, a) -> LinkCopy.headsUp(p, a, F.NOW, en(), Meter(w, 1.0)).allow } }) {
            mine.filter { (p, a) -> !LinkCopy.headsUp(p, a, F.NOW, en(), Meter(384, 1.0)).allow }.joinToString { (p, a) -> LinkCopy.huTitle(p, a, en()) }
        }
        T.check("l8.prop.evals", evals == 2 * 29 * fonts.size * reqs.size) { "$evals" }
    }

    // ---------------------------------------------------------------------------------------------- strings
    private fun strings(root: File) {
        val keys = LinkCopy.huKeys()
        T.eq("l8.str.en-and-zh", keys.filter { EN[it].isNullOrEmpty() || ZH[it].isNullOrEmpty() }, emptyList<String>())
        T.check("l8.str.in-all-keys", LinkCopy.allKeys().containsAll(keys))
        val titles = LinkCopy.ACTIONS.map { LinkCopy.HU_PREFIX + it } + LinkCopy.HU_DAYSOFF_ONE
        T.eq("l8.str.en-question", titles.filter { EN.getValue(it).let { v -> !v.startsWith("%1\$s: ") || !v.endsWith("?") } }, emptyList<String>())
        T.eq("l8.str.zh-full-width", titles.filter { ZH.getValue(it).let { v -> !v.startsWith("%1\$s：") || !v.endsWith("？") || v.contains(':') || v.contains('?') } }, emptyList<String>())
        T.eq("l8.str.time-placeholder", titles.filter { !it.contains("daysoff") && (!EN.getValue(it).contains("%2\$s") || !ZH.getValue(it).contains("%2\$s")) }, emptyList<String>())
        T.eq("l8.str.daysoff-no-time", titles.filter { it.contains("daysoff") && (EN.getValue(it).contains("%2\$s") || ZH.getValue(it).contains("%2\$s")) }, emptyList<String>())
        T.check("l8.str.zh-daysoff-term", titles.filter { it.contains("daysoff") }.all { ZH.getValue(it).contains("休假日") })
        T.check("l8.str.no-label-placeholder", titles.none { EN.getValue(it).contains("%3\$s") || ZH.getValue(it).contains("%3\$s") })
        // N9: the released / replaced copy says what happened without blaming another phone
        T.eq("l8.n9.status-en", EN["link_status_replaced"], "Turned off because your Link server let go of this phone (for example, another phone connected).")
        T.eq("l8.n9.status-zh", ZH["link_status_replaced"], "已關閉：你的 Link 伺服器已釋出這支手機（例如有另一支手機連上）。")
        T.eq("l8.n9.notice-en", EN["link_replaced_text"], "Your Link server let go of this phone (for example, another phone connected), so Link was turned off here.")
        T.eq("l8.n9.notice-zh", ZH["link_replaced_text"], "你的 Link 伺服器已釋出這支手機（例如有另一支手機連上），因此這支手機上的 Link 已關閉。")
        T.check("l8.n9.old-copy-gone", (EN.values + ZH.values).none { it.contains("another phone connected to Wakelu Link") || it.contains("另一支手機已連上 Wakelu Link") })
        T.check("l8.n9.takeover-unchanged", EN["link_takeover_text"]?.startsWith("Wakelu Link started over for this phone") == true)
        val ref = File(root, "res/referenced.txt").takeIf { it.isFile }?.readLines()?.toSet() ?: emptySet()
        T.eq("l8.str.referenced", keys.filter { it.startsWith("link_hu_") || it.startsWith("link_hv_") }.filter { it !in ref }, emptyList<String>())
    }

    // ------------------------------------------------------------------------------------- Android layer (text)
    private fun android(root: File) {
        val dir = File(root, "res/android-src")
        fun src(name: String): String = File(dir, "$name.txt").takeIf { it.isFile }?.readText() ?: ""
        val notifs = src("LinkNotifs.kt"); val text = src("LinkText.kt"); val ui = src("LinkSettingsActivity.kt")
        val sync = src("LinkSync.kt"); val sw = src("LinkSwitch.kt"); val fcm = src("FcmClient.kt")
        T.check("l8.android.snapshot", notifs.isNotEmpty() && text.isNotEmpty() && ui.isNotEmpty() && sync.isNotEmpty() && sw.isNotEmpty() && fcm.isNotEmpty()) { "run jvm/tools/snap_android_src.sh" }
        val appr = notifs.substring(notifs.indexOf("is Notice.Approval ->").coerceAtLeast(0), notifs.indexOf("is Notice.ApprovalGone").coerceAtLeast(0))
        T.check("l8.n1.android-title", appr.contains("base(ctx, CH_REQUESTS, t.title, silent)") && appr.contains("setBigContentTitle(full)") &&
            appr.contains("val full = LinkText.msg(ctx, LinkCopy.want(p, n.alarm))") && appr.contains("LinkText.approvalNotif(ctx, p, n.alarm)")) { appr.take(400) }
        T.check("l8.n1.android-show-when", appr.contains(".setShowWhen(false)"))
        val applied = notifs.substring(notifs.indexOf("is Notice.Applied ->").coerceAtLeast(0), notifs.indexOf("is Notice.Approval ->").coerceAtLeast(0))
        T.check("l8.n1.android-undo-unchanged", applied.contains("LinkText.msg(ctx, LinkCopy.done(n.change))") && !applied.contains("setShowWhen(false)") && !applied.contains("huTitle"))
        T.check("l8.n6.android-allow-from-headsup", appr.contains("if (t.allow) b.addAction") && text.contains("LinkCopy.headsUp(p, alarm, now, copyRes(ctx), measure(ctx))") &&
            text.contains("NotifText(hu.allow, hu.content ?: summary ?: tail, big, hu.title, hu.fit)"))
        T.check("l8.n6.android-measure", text.contains("TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)") && text.contains("smallestScreenWidthDp") &&
            text.contains("\"sans-serif-medium\"") && text.contains("TypedValue.COMPLEX_UNIT_DIP, LinkCopy.huAvailDp("))
        val res = text.substring(text.indexOf("fun res(key: String)").coerceAtLeast(0), text.indexOf("fun str(ctx: Context").coerceAtLeast(0))
        T.eq("l8.android.res-map", LinkCopy.huKeys().filter { !res.contains("\"$it\" -> R.string.$it") }, emptyList<String>())
        val ans = ui.substring(ui.indexOf("private fun answer(").coerceAtLeast(0))
        val ansEnd = ans.indexOf(".show()")
        val dlg = if (ansEnd > 0) ans.substring(0, ansEnd) else ans
        T.check("l8.n3.android-dialog", dlg.contains("LinkText.compactTitle(this, p, a)") && dlg.contains(".setCustomTitle(head)") && !dlg.contains(".setTitle(") &&
            dlg.contains(".setMessage(title + \"\\n\\n\" + LinkText.approvalBody(this, p))") && !dlg.contains("maxLines") && !dlg.contains("setLines")) { dlg.take(500) }
        // N8: the token is asked for only after register (resume) succeeded; never at switch-on; and not after Link went off
        val run = sync.substring(sync.indexOf("fun run(").coerceAtLeast(0))
        T.check("l8.n8.android-token-after-register", Regex("LinkPushEntry\\.tokenIfDue\\(ctx\\)").findAll(run).count() == 1 &&
            run.indexOf("LinkPushEntry.tokenIfDue(ctx)") > run.indexOf("LinkSwitch.registerRefused(") && run.indexOf("LinkPushEntry.tokenIfDue(ctx)") > run.indexOf("val dev = device ?: return stop()")) { "${run.indexOf("LinkPushEntry.tokenIfDue(ctx)")}" }
        val turnOn = sw.substring(sw.indexOf("fun turnOn(").coerceAtLeast(0), sw.indexOf("fun turnOff(").coerceAtLeast(0))
        T.check("l8.n8.android-no-switch-on-fetch", turnOn.isNotEmpty() && !turnOn.contains("LinkPushEntry.tokenIfDue(ctx)") && turnOn.contains("LinkJobs.syncNow(ctx, \"switch-on\")"))
        T.check("l8.n8.android-fcm-off-check", Regex("if \\(!LinkStore\\.enabled\\(ctx\\)\\) return TokenResult\\(null, \"link-off\", \"\"\\)").findAll(fcm).count() == 2)
        T.check("l8.n8.android-reconcile-kept", sw.contains("if (st.push == PushMode.AVAILABLE && st.pushToken.isEmpty()) LinkPushEntry.tokenIfDue(ctx)"))
    }
}
