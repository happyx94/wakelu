package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.clocks.rt.RtCodes
import com.lulabs.wakelu.clocks.rt.StoreReadPlan
import java.io.File

/**
 * FX4 (vc22 reviews): witnesses for the 0.4.0 vc23 fixes in lane A1.
 *  - F5 / REL-S1: StoreReadPlan (pure, exhaustive over all 4 x 4 x 4 read results) + its wiring in ClocksStore, the
 *    "couldn't read your timers" notice (ClocksNotifs.postReadError) and its EN / zh-TW strings.
 *  - F2 / UX-M1: the pressed primary ring button keeps WCAG AA (computed from the tree's colors_ring.xml).
 *  - F3 / UX-S2: the large-font ring layout (Stop on its own row first; TalkBack order Stop -> +1 min -> Restart).
 *  - F6 / REL-N1, N3, N5: TimerScheduler comment + exact flag in the skip key, ClocksSystemReceiver actions (code +
 *    manifest), the direct-play partial wake lock.
 * Source checks read the tree via -Dwakelu.root (tools/clocks_rt_test.sh passes it), like EdgeCases.
 */
object Fx4Cases {
    private val ALL = StoreReadPlan.Read.values().toList()

    private fun root(): File? = System.getProperty("wakelu.root")?.let { File(it) }?.takeIf { File(it, "app/src/main/java").isDirectory }

    private fun file(rel: String): String? {
        val r = root() ?: run { T.fail("no -Dwakelu.root: can't read $rel"); return null }
        val f = File(r, rel)
        if (!f.isFile) { T.fail("missing $rel"); return null }
        return f.readText()
    }

    private fun rt(name: String): String? = file("app/src/main/java/com/lulabs/wakelu/clocks/rt/$name")

    /** Kotlin source without // and /* */ comments (string literals kept; good enough for these files). */
    private fun code(s: String?): String? = s?.replace(Regex("(?s)/\\*.*?\\*/"), " ")?.lines()?.joinToString("\n") { l ->
        val i = l.indexOf("//"); if (i >= 0 && l.lastIndexOf('"', i) < 0) l.substring(0, i) else l
    }

    private fun body(text: String?, sig: String): String? {
        if (text == null) return null
        val i = text.indexOf(sig)
        if (i < 0) return null
        val open = text.indexOf('{', i)
        if (open < 0) return null
        var depth = 0
        for (k in open until text.length) {
            when (text[k]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return text.substring(open, k + 1) } }
        }
        return null
    }

    private fun need(text: String?, what: String, vararg parts: String) {
        if (text == null) { T.fail("$what: not found"); return }
        for (p in parts) T.check(text.contains(p)) { "$what: missing `$p`" }
    }

    // WCAG 2.x relative luminance / contrast
    private fun lin(c: Int): Double { val s = c / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
    private fun lum(rgb: Int): Double = 0.2126 * lin(rgb shr 16 and 255) + 0.7152 * lin(rgb shr 8 and 255) + 0.0722 * lin(rgb and 255)
    private fun ratio(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05) }
    /** [over] (ARGB) composited on the opaque [base] (RGB). */
    private fun over(base: Int, over: Int): Int {
        val a = (over ushr 24 and 255) / 255.0
        fun ch(sh: Int) = Math.round((over shr sh and 255) * a + (base shr sh and 255) * (1 - a)).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private fun color(xml: String?, name: String): Int? =
        xml?.let { Regex("<color name=\"$name\">#([0-9A-Fa-f]{8})</color>").find(it)?.groupValues?.get(1)?.toLong(16)?.toInt()?.and(0xFFFFFF) }

    var minPressed = 0.0
        private set

    fun run() {
        T.case("fx4.store_read_plan_exhaustive") {
            var n = 0
            for (m in ALL) for (t in ALL) for (b in ALL) {
                n++
                val p = StoreReadPlan.plan(m, t, b)
                val k = "main=$m tmp=$t bak=$b -> $p"
                T.check((p.from == StoreReadPlan.From.MAIN) == (m == StoreReadPlan.Read.OK)) { "MAIN iff main OK: $k" }
                T.check(p.moveMainToBad == (m == StoreReadPlan.Read.CORRUPT)) { "moved to .bad iff main CORRUPT (never an IO error): $k" }
                T.check((p.from == StoreReadPlan.From.TMP) == (m == StoreReadPlan.Read.MISSING && t == StoreReadPlan.Read.OK)) { "TMP iff main missing + tmp OK: $k" }
                val fallback = m != StoreReadPlan.Read.OK && !(m == StoreReadPlan.Read.MISSING && t == StoreReadPlan.Read.OK)
                T.check((p.from == StoreReadPlan.From.BAK) == (fallback && b == StoreReadPlan.Read.OK)) { "BAK iff fallback + bak OK: $k" }
                T.check((p.from == StoreReadPlan.From.EMPTY) == (fallback && b != StoreReadPlan.Read.OK)) { "EMPTY iff fallback + no bak: $k" }
                if (p.from == StoreReadPlan.From.MAIN || p.from == StoreReadPlan.From.TMP) T.check(!p.notify) { "no notice when the newest copy loaded: $k" }
                if (m == StoreReadPlan.Read.CORRUPT || m == StoreReadPlan.Read.IO_ERROR) T.check(p.notify) { "unreadable main -> notice: $k" }
                if (m == StoreReadPlan.Read.MISSING && (t == StoreReadPlan.Read.CORRUPT || t == StoreReadPlan.Read.IO_ERROR) && b != StoreReadPlan.Read.OK)
                    T.check(p.notify) { "unreadable tmp, nothing else -> notice: $k" }
                if (p.from == StoreReadPlan.From.EMPTY && b != StoreReadPlan.Read.MISSING) T.check(p.notify) { "empty although a .bak exists -> notice: $k" }
            }
            T.eq(n, 64, "combinations")
            T.eq(StoreReadPlan.plan(StoreReadPlan.Read.MISSING, StoreReadPlan.Read.MISSING, StoreReadPlan.Read.MISSING),
                StoreReadPlan.Plan(StoreReadPlan.From.EMPTY, moveMainToBad = false, notify = false), "fresh install is quiet")
            T.eq(StoreReadPlan.plan(StoreReadPlan.Read.IO_ERROR, StoreReadPlan.Read.MISSING, StoreReadPlan.Read.OK),
                StoreReadPlan.Plan(StoreReadPlan.From.BAK, moveMainToBad = false, notify = true), "io error: kept in place, .bak used, notice")
            T.eq(StoreReadPlan.plan(StoreReadPlan.Read.CORRUPT, StoreReadPlan.Read.MISSING, StoreReadPlan.Read.MISSING),
                StoreReadPlan.Plan(StoreReadPlan.From.EMPTY, moveMainToBad = true, notify = true), "corrupt, no bak: .bad + empty + notice")
        }

        T.case("fx4.store_read_wiring") {
            val s = code(rt("ClocksStore.kt"))
            val read = body(s, "private fun readDoc(")
            need(read, "ClocksStore.readDoc", "return NOT_READ", "StoreReadPlan.Read.CORRUPT", "StoreReadPlan.Read.IO_ERROR",
                "RtDoc.decode(text)", "d.corrupt")
            T.check(s != null && s.contains("private val NOT_READ = FileRead(StoreReadPlan.Read.MISSING)")) { "NOT_READ = MISSING" }
            T.check(read != null && Regex("f\\.readText\\(Charsets\\.UTF_8\\)").findAll(read).count() == 2) { "readDoc: one read + exactly one retry" }
            T.check(read != null && !read.contains("renameTo") && !read.contains("delete(")) { "readDoc never moves or deletes a file" }
            val load = body(s, "private fun load(")
            need(load, "ClocksStore.load", "StoreReadPlan.plan(m.read, t.read, b.read)", "if (p.moveMainToBad)", "if (p.notify) surface(ctx)")
            T.check(load != null && load.indexOf("renameTo(bad)") > load.indexOf("if (p.moveMainToBad)")) { "the .bad rename only under moveMainToBad" }
            T.check(load != null && !load.contains("postReadError")) { "load posts nothing itself (surface() posts to the main looper)" }
            val surf = body(s, "private fun surface(")
            need(surf, "ClocksStore.surface", "main.post", "ClocksNotifs.postReadError(app)", "catch (t: Throwable)")
        }

        T.case("fx4.read_error_notice") {
            val n = code(rt("ClocksNotifs.kt"))
            val f = body(n, "fun postReadError(ctx: Context)")
            need(f, "ClocksNotifs.postReadError", "Notification.Builder(ctx, CH_MISSED)", "R.string.clocks_a_read_error_title",
                "R.string.clocks_a_read_error_text", "silence(b)", "nm(ctx).notify(RtCodes.TAG_READ_ERROR, RtCodes.NID_READ_ERROR, b.build())",
                "catch (t: Throwable)")
            T.check(n != null && !Regex("cancel\\(RtCodes\\.TAG_READ_ERROR").containsMatchIn(n)) { "nothing cancels the read notice (a write doesn't undo a lost change)" }
            T.check(RtCodes.NID_READ_ERROR != RtCodes.NID_STORE_ERROR && RtCodes.TAG_READ_ERROR != RtCodes.TAG_STORE_ERROR) { "own id + tag" }
            val en = file("app/src/main/res/values/strings_clocks_a.xml")
            val zh = file("app/src/main/res/values-zh-rTW/strings_clocks_a.xml")
            for (k in listOf("clocks_a_read_error_title", "clocks_a_read_error_text")) {
                T.check(en != null && en.contains("name=\"$k\"")) { "EN $k" }
                T.check(zh != null && zh.contains("name=\"$k\"")) { "zh-TW $k" }
            }
            val zt = zh?.let { Regex("<string name=\"clocks_a_read_error_(title|text)\">([^<]*)</string>").findAll(it).map { m -> m.groupValues[2] }.toList() } ?: emptyList()
            T.eq(zt.size, 2, "zh read strings")
            T.check(zt.any { it.contains("晨曦時鐘") } && zt.none { it.contains("Wakelu") }) { "zh names the app 晨曦時鐘: $zt" }
            T.check(zt.none { Regex("[,.!?:;()]").containsMatchIn(it) }) { "zh uses full-width punctuation: $zt" }
        }

        T.case("fx4.ring_pressed_contrast") {
            val xml = file("app/src/main/res/values/colors_ring.xml")
            val accent = color(xml, "ring_notif_accent"); val text = color(xml, "ring_text"); val bg = color(xml, "ring_bg")
            T.check(accent != null && text != null && bg != null) { "colors_ring.xml: accent=$accent text=$text bg=$bg" }
            if (accent != null && text != null && bg != null) {
                val rest = ratio(text, accent)
                val pressedPrimary = ratio(text, over(accent, 0x33000000))
                val oldPressed = ratio(text, over(accent, 0x33FFFFFF))
                val pressedSecondary = ratio(text, over(bg, 0x33FFFFFF))
                minPressed = Math.min(pressedPrimary, pressedSecondary)
                T.check(rest >= 4.5) { "rest %.2f".format(rest) }
                T.check(pressedPrimary >= 4.5) { "primary pressed %.2f".format(pressedPrimary) }
                T.check(pressedSecondary >= 4.5) { "secondary pressed %.2f".format(pressedSecondary) }
                T.check(oldPressed < 4.5) { "the vc22 white ripple should fail (non-vacuous): %.2f".format(oldPressed) }
            }
            val a = code(rt("TimerRingActivity.kt"))
            val btn = body(a, "private fun button(")
            need(btn, "TimerRingActivity.button", "ColorStateList.valueOf(if (primary) 0x33000000 else 0x33FFFFFF)")
        }

        T.case("fx4.ring_large_font_layout") {
            // 1.0 FXA (P2-S5) superseded FX4's fontScale >= 1.3 switch with the measured RingButtonRow (the matrix and the
            // wiring live in V10FxaCases). What FX4 promised still holds: Stop can sit on its own full-width row above
            // +1 min / Restart (STOP_ABOVE), and the one-row order stays +1 min, Restart, Stop.
            val a = code(rt("TimerRingActivity.kt"))
            T.check(a != null && a.contains("RingButtonRow(this, minute, restart, stop, dp(8))")) { "measured ring button row" }
            val c = com.lulabs.wakelu.clocks.rt.RingButtonPlan.cells(com.lulabs.wakelu.clocks.rt.RingButtonPlan.Mode.STOP_ABOVE, 600, 16)
            T.check(c[2].row == 0 && c[2].width == 600 && c[0].row == 1 && c[1].row == 1 && c[0].x < c[1].x) { "Stop full width above +1 min, Restart: $c" }
            val o = com.lulabs.wakelu.clocks.rt.RingButtonPlan.cells(com.lulabs.wakelu.clocks.rt.RingButtonPlan.Mode.ONE_ROW, 600, 16)
            T.check(o.all { it.row == 0 } && o[0].x < o[1].x && o[1].x < o[2].x) { "one row: +1 min, Restart, Stop: $o" }
        }

        T.case("fx4.scheduler_exact_and_receiver") {
            val raw = rt("TimerScheduler.kt")
            T.check(raw != null && !raw.contains("about 9 min per app")) { "REL-N1: the ~9 min comment is gone" }
            T.check(raw != null && raw.contains("72 allow-while-idle exact alarms per hour")) { "REL-N1: 72/h comment" }
            val s = code(raw)
            val rearm = body(s, "fun rearm(")
            need(rearm, "TimerScheduler.rearm", "if (known && armed == at && armedExact == exact) return", "armedExact = exact")
            T.check(rearm != null && rearm.indexOf("m.canScheduleExactAlarms()") in 0 until rearm.indexOf("if (known && armed == at && armedExact == exact)")) {
                "exact is read before the skip" }
            T.check(rearm != null && !rearm.contains("if (known && armed == at) return")) { "old skip key gone" }
            need(body(s, "fun forget("), "TimerScheduler.forget", "known = false")
            val rcv = code(rt("TimerReceivers.kt"))
            val sys = rcv?.let { val k = it.indexOf("class ClocksSystemReceiver"); if (k >= 0) it.substring(k) else null }
            need(sys, "ClocksSystemReceiver", "\"android.intent.action.QUICKBOOT_POWERON\" -> \"quickboot\"",
                "AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> \"exact-permission\"")
            val man = file("app/src/main/AndroidManifest.xml")
            val blk = man?.let { Regex("(?s)<receiver android:name=\"\\.clocks\\.rt\\.ClocksSystemReceiver\".*?</receiver>").find(it)?.value }
            need(blk, "manifest ClocksSystemReceiver", "android.intent.action.QUICKBOOT_POWERON",
                "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED", "android:exported=\"true\"")
            T.check(man != null && Regex("ClocksSystemReceiver").findAll(man).count() == 1) { "one ClocksSystemReceiver entry" }
        }

        T.case("fx4.direct_play_wake_lock") {
            val s = code(rt("TimerRing.kt"))
            val play = body(s, "private fun playDirect(")
            need(play, "TimerRing.playDirect", "PowerManager.PARTIAL_WAKE_LOCK", "setReferenceCounted(false)", "acquire(ms + 1_000L)")
            val stop = body(s, "private fun stopDirect(")
            need(stop, "TimerRing.stopDirect", "if (it.isHeld) it.release()", "directWake = null")
        }
    }
}
