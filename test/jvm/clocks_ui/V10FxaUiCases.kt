package com.lulabs.wakelu.test.clocks.ui

import com.lulabs.wakelu.clocks.ui.timer.FitWhy
import com.lulabs.wakelu.clocks.ui.timer.SetupFit
import com.lulabs.wakelu.clocks.ui.timer.SetupFrame
import com.lulabs.wakelu.clocks.ui.timer.SetupPlan
import java.io.File

/*
 * Wakelu 1.0 lane FXA — P2-S3 (RV-UX2; also QB-HyperOS NIT-7, QB-EMU NIT-1): the Timer setup's preset chips (one tap =
 * a running timer) and Name row sat under / peeked out right above the floating Cancel / Start dock, and both device
 * lanes started timers by mistake there. Fix: SetupFit.reveal (after SetupFit.plan placed the input) brings the Name
 * row, else the last chip row, else the first chip row fully above the dock when one resting scroll also keeps the
 * whole input (+ the toggle when it was shown); and Tabs.install makes the bottom bars swallow taps none of their
 * buttons takes (no fall-through to a chip underneath).
 *
 * Geometry = SetupFitCases.Lay (the real layout constants) plus what follows the entry card, from the sources:
 *   entry card bottom = input panel + 20 dp (frame margin)                         clocks/ui/TimerActivity.kt (entryFrame)
 *   "Presets" header  = Ui.sectionHeader: 22 dp + 14 sp line + 8 dp                ui/kit/Ui.kt:122-125
 *   chip rows         = ActionChip: max(48 dp, 14 sp line); FlowRow gap 8 dp         clocks/ui/timer/TimerViews.kt (ActionChip, FlowRow)
 *   options card      = cardLp(16); Name row = Ui.Row: max(64 dp, 12+17 sp+2+14 sp+12 dp)   ui/kit/Ui.kt:119,139-150
 * Chip rows: 1 at font 1.0 (3 presets + "Save" fit a 393/360 dp row: est.), 2 above (upper bound, harder fit).
 */
object V10FxaUiCases {
    class Geo(val l: SetupFitCases.Lay, val wheel: Boolean) {
        val fit = SetupFitCases.fitNow(l, wheel)
        private val panelH = if (wheel) l.wheelH else (fit.bottom - fit.top) + (fit.size?.marginPx ?: 0)
        val cardBottom = l.inputTop + panelH + l.dp(20)
        val headerTop = cardBottom
        val flowTop = headerTop + l.dp(22) + l.lineP(l.sp(14f)) + l.dp(8)
        val chipH = Math.max(l.dp(48), l.lineP(l.sp(14f)))
        val rows = if (l.scale <= 1f) 1 else 2
        val firstRowBottom = flowTop + chipH
        val flowBottom = flowTop + rows * chipH + (rows - 1) * l.dp(8)
        val nameTop = flowBottom + l.dp(16)
        val nameBottom = nameTop + Math.max(l.dp(64), l.dp(12) + l.lineP(l.sp(17f)) + l.dp(2) + l.lineP(l.sp(14f)) + l.dp(12))
        // repeat + sound rows, dividers, the 12 dp spacer: the real column is at least this tall
        val columnContentBottom = nameBottom + 2 * (l.dp(64) + 1) + l.dp(12)
        val frame: SetupFrame = run {
            val f0 = fit.frame
            val content = columnContentBottom - l.expandedH
            val contentMin = Math.max(0, l.h - l.insetTop - l.barH - (f0.dockH + f0.tabBarH + l.insetBottom) - l.dp(24))
            f0.copy(columnH = l.expandedH + Math.max(content, contentMin))
        }
        val plan: SetupPlan = SetupFit.plan(frame, fit.top, fit.bottom, l.toggleTop, 0)
        val targets = intArrayOf(nameBottom, flowBottom, firstRowBottom)
        val out: SetupPlan = SetupFit.reveal(frame, plan, fit.top, fit.bottom, l.toggleTop, headerTop, targets, flowTop)
        fun straddles(top: Int, bottom: Int, y: Int) = SetupFit.peeks(frame, top, bottom, y)
        fun tag() = "${l.name} ${if (wheel) "wheel" else "keypad"}"
        fun desc(p: SetupPlan = out): String = "${tag()}: plan y=${plan.scrollY} (${plan.why}) -> y=${p.scrollY} (${p.why}) " +
            "range=${frame.collapseRange} max=${frame.maxScroll} floatTop=${frame.floatTop} input ${fit.top}..${fit.bottom} " +
            "presets ${headerTop}..${firstRowBottom}..${flowBottom} name ..${nameBottom}"
    }

    private val FONTS = listOf(1.0f to false, 1.3f to false, 2.0f to true)

    fun run(root: File) {
        var n = 0; var togglesDropped = 0; var revealed = 0; var chipsShown = 0; var nameShown = 0; var straddleBefore = 0; var straddleAfter = 0
        for (scr in SetupFitCases.SCREENS) for ((s, a) in FONTS) for (wheel in listOf(true, false)) {
            val g = Geo(scr(s, a), wheel)
            val f = g.frame; val p = g.out; val y = p.scrollY
            n++
            R.check("v10fxa.s3 ${g.tag()}: the whole input still shows", p.fits && f.visible(g.fit.top, g.fit.bottom, y)) { g.desc() }
            // the toggle is only ever given up to clear a chip row that peeked out over the dock, and then that row shows
            if (g.plan.toggleShown && !p.toggleShown) R.check("v10fxa.s3 ${g.tag()}: toggle dropped only for a peeking chip row",
                g.straddles(g.flowTop, g.firstRowBottom, g.plan.scrollY) && f.visible(g.headerTop, g.firstRowBottom, y)) { g.desc() }
            if (g.plan.toggleShown && !p.toggleShown) togglesDropped++
            // no chip row peeks out over Start whenever some resting scroll keeping the input could avoid it
            val canClear = (0..f.maxScroll).any { yy -> (yy == 0 || yy >= f.collapseRange) &&
                f.visible(g.fit.top, g.fit.bottom, yy) && f.visible(g.headerTop, g.firstRowBottom, yy) }
            if (canClear && g.straddles(g.flowTop, g.firstRowBottom, g.plan.scrollY))
                R.check("v10fxa.s3 ${g.tag()}: a peeking chip row is cleared", !g.straddles(g.flowTop, g.firstRowBottom, y)) { g.desc() }
            R.check("v10fxa.s3 ${g.tag()}: resting scroll in [0, max]", (y == 0 || y >= f.collapseRange) && y in 0..f.maxScroll) { g.desc() }
            R.check("v10fxa.s3 ${g.tag()}: never scrolls back", y >= g.plan.scrollY) { g.desc() }
            // optimality: when ANY resting scroll would show the first chip row with the input (+ toggle), it shows
            val keepTop = if (g.plan.toggleShown) Math.min(g.l.toggleTop, g.fit.top) else g.fit.top
            val possible = (0..f.maxScroll).any { yy -> (yy == 0 || yy >= f.collapseRange) &&
                f.visible(keepTop, g.fit.bottom, yy) && f.visible(g.headerTop, g.firstRowBottom, yy) }
            val firstShown = f.visible(g.headerTop, g.firstRowBottom, y)
            if (possible) R.check("v10fxa.s3 ${g.tag()}: first chip row shown whenever possible", firstShown) { g.desc() }
            if (p.why == FitWhy.REVEALED) {
                revealed++
                // least scroll: one px less (or, inside the snap range, 0) loses what it revealed or the input
                val lessY = if (y - 1 in 1 until f.collapseRange) 0 else y - 1
                val tgt = g.targets.first { f.visible(g.headerTop, it, y) }
                val keep2 = if (p.toggleShown) keepTop else g.fit.top
                R.check("v10fxa.s3 ${g.tag()}: least scroll for its target", lessY < g.plan.scrollY ||
                    !f.visible(g.headerTop, tgt, lessY) || !f.visible(keep2, g.fit.bottom, lessY)) { g.desc() }
            }
            if (firstShown) chipsShown++
            if (f.visible(g.headerTop, g.nameBottom, y)) nameShown++
            if (g.straddles(g.flowTop, g.firstRowBottom, g.plan.scrollY)) straddleBefore++
            if (g.straddles(g.flowTop, g.firstRowBottom, y)) straddleAfter++
        }
        R.eq("v10fxa.s3 matrix size (6 screens x 3 fonts x 2 modes)", n, 36)
        // pinned: the two device screens of the report (HyperOS 393x870 fs1.0 wheel: 預設計時 chips under 開始; the 360x640
        // emulator: presets "only peek out" under Cancel / Start)
        val hyperos = Geo(SetupFitCases.SCREENS[3](1f, false), true)
        R.check("v10fxa.s3 pin HyperOS fs1.0 wheel: before the fix the first chip row is NOT fully above the dock",
            !hyperos.frame.visible(hyperos.headerTop, hyperos.firstRowBottom, hyperos.plan.scrollY)) { hyperos.desc() }
        R.check("v10fxa.s3 pin HyperOS fs1.0 wheel: now presets + Name row show (header collapsed)",
            hyperos.out.why == FitWhy.REVEALED && hyperos.out.collapsed &&
                hyperos.frame.visible(hyperos.headerTop, hyperos.nameBottom, hyperos.out.scrollY)) { hyperos.desc() }
        val emu = Geo(SetupFitCases.SCREENS[0](1f, false), true)
        R.check("v10fxa.s3 pin 360x640 fs1.0 wheel: before the fix no chip row fully above the dock",
            !emu.frame.visible(emu.headerTop, emu.firstRowBottom, emu.plan.scrollY)) { emu.desc() }
        R.check("v10fxa.s3 pin 360x640 fs1.0 wheel: the peeking chip row (before) is cleared: shown whole, input kept",
            emu.straddles(emu.flowTop, emu.firstRowBottom, emu.plan.scrollY) && emu.out.fits &&
                emu.frame.visible(emu.headerTop, emu.firstRowBottom, emu.out.scrollY) &&
                !emu.straddles(emu.nameTop, emu.nameBottom, emu.out.scrollY)) { emu.desc() }
        println("V10FXA_S3 combos=$n revealed=$revealed togglesDropped=$togglesDropped firstChipRowShown=$chipsShown nameRowShown=$nameShown " +
            "chipStraddlesDock before=$straddleBefore after=$straddleAfter hyperos=[${hyperos.desc()}] emu=[${emu.desc()}]")

        // edges of reveal itself
        val f = SetupFrame(2000, 100, 50, 150, 900, 200, 200, 474, 4000, 20)       // floatTop 1550, range 650
        val p0 = SetupFit.plan(f, 1000, 1400, 950, 0)
        R.eq("v10fxa.s3 edge: plan fits open", p0.why, FitWhy.FITS_OPEN)
        val already = SetupFit.reveal(f, p0, 1000, 1400, 950, 1420, intArrayOf(1500))
        R.check("v10fxa.s3 edge: target already above the dock -> unchanged", already == p0) { "$already" }
        val coll = SetupFit.reveal(f, p0, 1000, 1400, 950, 1420, intArrayOf(1600))
        R.check("v10fxa.s3 edge: needs 70 px -> snaps to the collapse range (650)", coll.scrollY == 650 && coll.why == FitWhy.REVEALED) { "$coll" }
        val never = SetupFit.reveal(f, p0, 1000, 1400, 950, 1420, intArrayOf(3000))
        R.check("v10fxa.s3 edge: a target that would push the input off -> unchanged", never == p0) { "$never" }
        val second = SetupFit.reveal(f, p0, 1000, 1400, 950, 1420, intArrayOf(3000, 1600))
        R.check("v10fxa.s3 edge: falls back to the next target", second.scrollY == 650) { "$second" }
        val tooTall = SetupPlan(0, false, false, false, FitWhy.TOO_TALL)
        R.check("v10fxa.s3 edge: an input that doesn't fit is never moved for presets",
            SetupFit.reveal(f, tooTall, 1000, 1400, 950, 1420, intArrayOf(1600)) == tooTall)
        R.check("v10fxa.s3 edge: no targets -> unchanged", SetupFit.reveal(f, p0, 1000, 1400, 950, 1420, IntArray(0)) == p0)
        // peek retry: range 150, header bottom 400 at rest; input 750..1400 + toggle at 600 fit open; the first chip row
        // [1500, 2000) peeks over floatTop 1550; showing it needs y 470, where the toggle (130 < 250) can't stay
        val fT = f.copy(expandedH = 400)
        val pT = SetupFit.plan(fT, 750, 1400, 600, 0)
        val noPeek = SetupFit.reveal(fT, pT, 750, 1400, 600, 1420, intArrayOf(2300, 2000))
        val withPeek = SetupFit.reveal(fT, pT, 750, 1400, 600, 1420, intArrayOf(2300, 2000), 1500)
        R.check("v10fxa.s3 edge: peek retry gives up the toggle only when the row peeks", pT.toggleShown &&
            noPeek == pT && withPeek.why == FitWhy.REVEALED && withPeek.scrollY == 470 && !withPeek.toggleShown) { "$pT / $noPeek / $withPeek" }
        val capped = SetupFit.reveal(f.copy(columnH = 2100), p0, 1000, 1400, 950, 1420, intArrayOf(1600))
        R.check("v10fxa.s3 edge: beyond maxScroll -> unchanged", capped == p0) { "$capped max=${f.copy(columnH = 2100).maxScroll}" }

        wiring(root)
        nits(root)
    }

    /** The cheap NITs FXA fixed in the Timer tab + names (source witnesses; DurationWords is pure). */
    private fun nits(root: File) {
        val ui = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val a = File(ui, "TimerActivity.kt").readText()
        // UX-N7: one template, no concatenation
        R.check("v10fxa.ux-n7: ringing header for an unnamed timer is one template",
            a.contains("getString(R.string.clocks_10fxa_header_ringing_unnamed, h.time)") && !a.contains("getString(R.string.clocks_u1_times_up) + \" \" + h.time"))
        // P2-N3: the "+" setup screen is titled "New timer" (not another timer's status); first-timer screen keeps the tab name
        R.check("v10fxa.p2-n3: SETUP over existing timers is titled New timer",
            a.contains("if (mode == TimerMode.SETUP && st.timers.isNotEmpty() && h.kind != HeaderKind.RINGING) getString(R.string.clocks_10fxa_new_timer) else t"))
        // UX-N8: no dead branch
        val v = File(ui, "timer/TimerViews.kt").readText()
        // code only: the fix's own `// UX-N8: was …` comment quotes the old branch (FXA2, c-ui run 20261110T171715Z-…-38e9)
        val vCode = v.lines().joinToString("\n") { it.substringBefore("//") }
        R.check("v10fxa.ux-n8: dead `3.0f else 3.0f` branch gone", !vCode.contains("3.0f else 3.0f") && vCode.contains("val rows = 3.0f"))
        // P2-N2: notifications / ring / toast name an unnamed timer like the list (DurationWords.short + the list's units)
        val n = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/rt/ClocksNotifs.kt").readText()
        R.check("v10fxa.p2-n2: ClocksNotifs.nameOf = DurationWords.short with the list's units",
            n.contains("if (name.isNotBlank()) name else DurationWords.short(lengthMs, listUnits(ctx))") &&
                n.contains("Units(ctx.getString(R.string.clocks_u1_word_h), ctx.getString(R.string.clocks_u1_unit_m),") &&
                a.contains("units = Units(getString(R.string.clocks_u1_word_h), getString(R.string.clocks_u1_unit_m), getString(R.string.clocks_u1_unit_s))"))
        val en = com.lulabs.wakelu.clocks.ui.timer.Units("h", "min", "sec"); val zh = com.lulabs.wakelu.clocks.ui.timer.Units("小時", "分鐘", "秒")
        R.eq("v10fxa.p2-n2: auto-names", listOf(10_000L, 300_000L, 5_400_000L).map { com.lulabs.wakelu.clocks.ui.timer.DurationWords.short(it, en) } +
            com.lulabs.wakelu.clocks.ui.timer.DurationWords.short(10_000L, zh), listOf("10 sec", "5 min", "1 h 30 min", "10 秒"))
        // new strings: both languages, the agreed text
        fun str(dir: String, name: String): String? = Regex("<string name=\"$name\">([^<]*)</string>")
            .find(File(root, "app/src/main/res/$dir/strings_10fxa.xml").readText())?.groupValues?.get(1)
        R.eq("v10fxa.strings", listOf(str("values", "clocks_10fxa_header_ringing_unnamed"), str("values-zh-rTW", "clocks_10fxa_header_ringing_unnamed"),
            str("values", "clocks_10fxa_new_timer"), str("values-zh-rTW", "clocks_10fxa_new_timer")),
            listOf("Time\\'s up · %1\$s", "時間到 · %1\$s", "New timer", "新增計時器"))
        // copy-laps confirmation (QB-HyperOS): HyperOS shows no system chip
        val cc = com.lulabs.wakelu.clocks.ui.stopwatch.CopyConfirm
        R.eq("v10fxa.copy-confirm", listOf(cc.ownToast(32, "Google"), cc.ownToast(33, "Google"), cc.ownToast(34, "samsung"), cc.ownToast(35, "Xiaomi"),
            cc.ownToast(34, "Redmi"), cc.ownToast(34, " POCO "), cc.ownToast(34, null)), listOf(true, false, false, true, true, true, false))
        val sw = File(ui, "StopwatchActivity.kt").readText()
        R.check("v10fxa.copy-confirm wiring", sw.contains("if (CopyConfirm.ownToast(android.os.Build.VERSION.SDK_INT, android.os.Build.MANUFACTURER)) toast(R.string.clocks_u1_sw_copied)"))
        // P2-N10: the Bedtime preview card text breaks balanced (no one-word last line)
        val bed = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/bed/BedtimeActivity.kt").readText()
        R.check("v10fxa.p2-n10: Bedtime preview line + sub use BREAK_STRATEGY_BALANCED",
            bed.contains("line.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED") && bed.contains("sub.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED"))
        // UX-N2 / UX-N4 text fixes in place
        fun strIn(dir: String, file: String, name: String): String? = Regex("<string name=\"$name\">([^<]*)</string>")
            .find(File(root, "app/src/main/res/$dir/$file").readText())?.groupValues?.get(1)
        R.eq("v10fxa.ux-n2/n4", listOf(strIn("values-zh-rTW", "strings_clocks_a.xml", "clocks_a_more_text"), strIn("values", "strings_clocks_a.xml", "clocks_a_toast_started")),
            listOf("開啟晨曦時鐘查看所有計時器", "Timer started · %1\$s"))
    }

    private fun wiring(root: File) {
        val ui = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/ui")
        val a = File(ui, "TimerActivity.kt").readText()
        R.check("v10fxa.s3 wiring: TimerActivity applies SetupFit.reveal after SetupFit.plan",
            a.indexOf("SetupFit.plan(") in 0 until a.indexOf("SetupFit.reveal(")) { "plan ${a.indexOf("SetupFit.plan(")} reveal ${a.indexOf("SetupFit.reveal(")}" }
        R.check("v10fxa.s3 wiring: reveal targets = Name row, last chip row, first chip row",
            a.contains("out.add(nameTop + nameRow.height)") && a.contains("presetFlow.getChildAt(n - 1).bottom") &&
                a.contains("presetFlow.getChildAt(0).bottom"))
        R.check("v10fxa.s3 wiring: the plan applied is the revealed one", a.contains("if (p.scrollY != screen.scroll.scrollY) screen.scroll.scrollTo(0, p.scrollY)"))
        val t = File(ui, "Tabs.kt").readText()
        val inst = t.indexOf("fun install(")
        val body = if (inst >= 0) t.substring(inst, t.indexOf("\n    }", inst).let { if (it < 0) t.length else it }) else ""
        R.check("v10fxa.s3 wiring: the bottom bars swallow unclaimed taps (box + its tabs frame)",
            body.contains("View.OnTouchListener { _, _ -> true }") && body.contains("box.setOnTouchListener(shield)") &&
                body.contains("(box.parent as? View)?.setOnTouchListener(shield)") &&
                body.indexOf("screen.attachTabs(box)") in 0 until body.indexOf("box.setOnTouchListener(shield)")) { body.takeLast(400) }
        val c = File(ui, "ClocksTabActivity.kt").readText()
        R.check("v10fxa.s3 wiring: dock gets a top hairline before buildContent fills it",
            c.indexOf("R.color.db_divider") in 0 until c.indexOf("buildContent(screen)"))
    }
}
