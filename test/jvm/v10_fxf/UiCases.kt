package com.lulabs.wakelu.test.v10fxf

import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.engine.Engine
import java.time.ZoneId
import kotlin.random.Random

/** Source witnesses (read from -Dwakelu.root): F1 wiring + UI audit, F5 bottom slot. */
object UiCases {
    fun run() {
        T.case("fxf.f1.wire_engine_and_fallbacks_fresh_arming") {
            val e = T.src("engine/Engine.kt")
            val re = T.decl(e, "private fun rearmed(")
            T.need(re, "Engine.rearmed", "watermark = now, snoozeUntil = 0L")
            T.check(re != null && !re.contains("maxOf(")) { "Engine.rearmed still keeps max(watermark, now)" }
            T.need(e, "Engine KDoc", "FRESH ARMING")
            // data-layer fallbacks (used only if the engine throws) arm the same way
            val ro = T.src("data/RepoOps.kt")
            val en = T.decl(ro, "fun enabled(")
            T.need(en, "RepoOps.enabled fallback", "s.copy(watermark = now, snoozeUntil = 0")
            T.check(en != null && !en.contains("maxOf(s.watermark, now)")) { "RepoOps.enabled fallback keeps max()" }
            val ed = T.decl(ro, "fun edited(")
            T.need(ed, "RepoOps.edited fallback", "s.copy(watermark = now, snoozeUntil = 0")
            T.check(ed != null && !ed.contains("maxOf(s.watermark, now)")) { "RepoOps.edited fallback keeps max()" }
            val sa = T.body(T.src("alarm/SetAlarmRules.kt"), "fun madeToRing(")
            T.need(sa, "SetAlarmRules.madeToRing onEnabled fallback", "s.copy(watermark = nowMs, snoozeUntil = 0L")
            // the clock-change pass documents the exception
            val occ = T.body(T.src("data/AlarmRepo.kt"), "fun onClockChanged(")
            T.need(T.src("data/AlarmRepo.kt"), "AlarmRepo onClockChanged KDoc", "EXCEPT a fresh arming")
            T.check(occ != null) { "AlarmRepo.onClockChanged missing" }
        }
        T.case("fxf.ui.editor_prediction_is_the_armed_ring") {
            // EditAlarmActivity.predict (editor "Alarm in ..." line + the Save "won't ring" gate): the ring the scheduler
            // arms is the next ring after the watermark (Engine.pendingRing); after max(now, watermark) it equals that
            // ring whenever the watermark is ahead, and is the old "after now" prediction otherwise.
            val p = T.body(T.src("ui/EditAlarmActivity.kt"), "internal fun predict(")
            T.need(p, "EditAlarmActivity.predict", "com.lulabs.wakelu.data.X02Engine.nextWith(sd, na, g, ns, maxOf(now, ns.watermark), zone)")
            val z = ZoneId.of("America/Los_Angeles")
            val rnd = Random(5)
            var bad = 0
            val now = F1Cases.at(z, 2026, 11, 10, 18, 37)
            repeat(2000) {
                val a = Alarm(id = 1, hour = rnd.nextInt(24), minute = rnd.nextInt(60), days = if (rnd.nextBoolean()) 0 else Days.WEEKDAYS,
                    armedAt = now - rnd.nextLong(0, 2 * F1Cases.DAY))
                val s = AlarmState(1, watermark = now + rnd.nextLong(-F1Cases.DAY, F1Cases.DAY))
                val shown = Engine.nextRing(a, null, s, maxOf(now, s.watermark), z)
                val armed = Engine.pendingRing(a, null, s, z)
                if (s.watermark >= now && shown != armed) bad++
                if (s.watermark < now && shown != Engine.nextRing(a, null, s, now, z)) bad++
            }
            T.eq(bad, 0, "prediction vs armed ring mismatches")
        }
        T.case("fxf.f5.select_reorder_world_bars_share_the_painted_slot") {
            val cs = T.src("ui/kit/CollapsingScreen.kt")
            T.need(cs, "CollapsingScreen bottom slot", "bottom.setBackgroundColor(Ui.color(ctx, R.color.db_bar_bg))",
                "root.addView(bottom, Ui.flp(MATCH, WRAP, Gravity.BOTTOM))", "bottom.setPadding(insetL, 0, insetR, insetBottom)")
            val c = cs ?: ""
            T.check(c.indexOf("bottom.setBackgroundColor(") in 0 until c.indexOf("root.addView(bottom,")) { "slot painted where it is created" }
            // Alarm list: Select mode and Reorder mode use MainActivity's one bottomBar inside screen.bottom
            T.need(T.src("ui/MainActivity.kt"), "MainActivity", "screen = CollapsingScreen(", "bottomBar = Ui.bottomBar(this)",
                "screen.bottom.addView(bottomBar, Ui.flp(MATCH, WRAP))")
            val ops = T.src("ui/main/MainOps.kt")
            T.need(T.body(ops, "fun enterSelect("), "MainOps.enterSelect", "act.screen.setBottomVisible(true)")
            T.need(T.body(ops, "fun enterReorder("), "MainOps.enterReorder", "act.screen.setBottomVisible(true)")
            T.need(T.body(ops, "fun updateBottomBar("), "MainOps.updateBottomBar (Reorder Done bar)",
                "ListMode.REORDER -> Ui.setBottomBarActions(act.bottomBar, listOf(")
            // World clock "Select cities": its edit bar is in the same CollapsingScreen slot
            val w = T.src("clocks/ui/WorldClockActivity.kt")
            T.need(w, "WorldClockActivity", "class WorldClockActivity : ClocksTabActivity()", "editBar = Ui.bottomBar(ctx)",
                "screen.bottom.addView(editBar, Ui.flp(MATCH, WRAP))")
            T.need(T.body(w, "private fun enterEdit("), "WorldClockActivity.enterEdit", "screen.setBottomVisible(true)")
            T.need(T.src("clocks/ui/ClocksTabActivity.kt"), "ClocksTabActivity", "lateinit var screen: CollapsingScreen",
                "screen = CollapsingScreen(")
            // no other floating bottom bar exists outside that slot
            val all = java.io.File(T.root, "app/src/main/java").walk().filter { it.isFile && it.name.endsWith(".kt") }.toList()
            T.eq(all.filter { it.readText().contains("Ui.bottomBar(") }.map { it.name }.sorted(),
                listOf("MainActivity.kt", "WorldClockActivity.kt"), "files creating a bottom bar")
            fun code(f: java.io.File, part: String) = f.readLines().any { l -> l.contains(part) && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") }
            T.eq(all.filter { it.name != "CollapsingScreen.kt" && code(it, "setBottomVisible(true)") }.map { it.name }.sorted(),
                listOf("MainOps.kt", "WorldClockActivity.kt"), "files showing the bottom slot")
        }
    }
}
