package com.lulabs.wakelu.test.v10mode

import com.lulabs.wakelu.clocks.widget.ClocksWidgetPrefs
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetPrefs

/*
 * Wakelu 1.1 lane M, spec §c.5 (behaviour). Stored integers keep their 1.0 meaning: 3 = Wallpaper colors,
 * 0 = Wakelu palette following dark mode (1.0 "Auto"), 1 = Light, 2 = Dark. New: the default for new widgets and the
 * fallback for a missing key = 3; a stored value is never rewritten.
 * widget/WidgetColorModes is reached through reflection ([Modes]) so this file compiles on the 1.0 tree too (the
 * failing-first run shows each missing piece as a failed check, not as one compile error).
 */
object ModeCases {
    var orderSeen = "?"
    var roundTrips = 0

    /** Reflection handle on com.lulabs.wakelu.widget.WidgetColorModes (null pieces = not in this tree). */
    object Modes {
        private val cls: Class<*>? = runCatching { Class.forName("com.lulabs.wakelu.widget.WidgetColorModes") }.getOrNull()
        private val inst: Any? = cls?.let { c -> runCatching { c.getField("INSTANCE").get(null) }.getOrNull() }
        val present get() = cls != null && inst != null
        fun order(): List<Int>? = runCatching { (cls!!.getMethod("getORDER").invoke(inst) as IntArray).toList() }.getOrNull()
        fun modeAt(i: Int): Int? = runCatching { cls!!.getMethod("modeAt", Int::class.javaPrimitiveType).invoke(inst, i) as Int }.getOrNull()
        fun indexOf(m: Int): Int? = runCatching { cls!!.getMethod("indexOf", Int::class.javaPrimitiveType).invoke(inst, m) as Int }.getOrNull()
        fun const(name: String): Int? = runCatching { cls!!.getField(name).getInt(null) }.getOrNull()
    }

    private val ALL = listOf(0, 1, 2, 3)

    fun run() {
        // ---- M1 default ----
        T.case("M1 WidgetOptions() default colorMode = 3 (Wallpaper colors); transparency 0 + show all unchanged") {
            val d = WidgetOptions()
            T.eq(d.colorMode, 3, "WidgetOptions().colorMode")
            T.eq(d.transparency, 0, "WidgetOptions().transparency")
            T.eq(d.showAll, true, "WidgetOptions().showAll")
        }

        // ---- M2 fallbacks for a missing key ----
        T.case("M2 WidgetPrefs: no c_<id> (launcher picker, config skipped) reads 3, other defaults unchanged, nothing written") {
            val ctx = Ctx()
            val o = WidgetPrefs.get(ctx, 77)
            T.eq(o, WidgetOptions(transparency = 0, colorMode = 3, showAll = true), "get(77) with no keys")
            T.eq(WidgetPrefs.textColor(ctx, 77), 0, "textColor(77) with no key")
            T.eq(ctx.base().map.keys.toList(), emptyList<String>(), "keys after a read (a read never stores)")
            T.eq(ctx.ceReads, 0, "credential-encrypted reads")
        }
        T.case("M2 WidgetPrefs: c_ missing but t_/a_ stored (1.0 never wrote that, but a partial file) -> colour 3, the rest kept") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("t_5" to 40, "a_5" to false))))
            T.eq(WidgetPrefs.get(ctx, 5), WidgetOptions(transparency = 40, colorMode = 3, showAll = false), "get(5)")
        }
        T.case("M2 ClocksWidgetPrefs: no clocks_w_c_<id> reads 3; the base \"widgets\" file is not touched") {
            val ctx = Ctx()
            val o = ClocksWidgetPrefs.opts(ctx, 31)
            T.eq(o.colorMode, 3, "clocks opts(31).colorMode with no key")
            T.eq(o.transparency, 0, "clocks opts(31).transparency with no key")
            T.eq(ClocksWidgetPrefs.textColor(ctx, 31), 0, "clocks textColor(31)")
            T.eq(ctx.clocks().map.keys.toList(), emptyList<String>(), "clocks keys after a read")
            T.check(!ctx.files.containsKey("widgets")) { "the clocks read opened the base widgets file" }
        }

        // ---- M3 stored values kept (no migration) ----
        T.case("M3 stored 0 stays 0 (1.0 gallery default chip / config saved with Auto / 1.0 restore), raw value untouched") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("t_12" to 0, "c_12" to 0, "a_12" to true))))
            T.eq(WidgetPrefs.get(ctx, 12).colorMode, 0, "get(12).colorMode with stored 0")
            WidgetPrefs.get(ctx, 12); WidgetPrefs.textColor(ctx, 12)
            T.eq(ctx.base().map["c_12"], 0 as Any, "raw c_12 after reads")
        }
        T.case("M3 stored 1 / 2 / 3 kept; out-of-range values coerced as in 1.0 (9 -> 3, -4 -> 0)") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("c_1" to 1, "c_2" to 2, "c_3" to 3, "c_9" to 9, "c_4" to -4))))
            T.eq(listOf(1, 2, 3, 9, 4).map { WidgetPrefs.get(ctx, it).colorMode }, listOf(1, 2, 3, 3, 0), "modes read")
        }
        T.case("M3 clocks: stored 0 stays 0, 1 / 2 / 3 kept") {
            val ctx = Ctx(linkedMapOf("clocks_widgets" to Prefs(mapOf("clocks_w_c_40" to 0, "clocks_w_c_41" to 1,
                "clocks_w_c_42" to 2, "clocks_w_c_43" to 3))))
            T.eq((40..43).map { ClocksWidgetPrefs.opts(ctx, it).colorMode }, listOf(0, 1, 2, 3), "clocks modes read")
            T.eq(ctx.clocks().map["clocks_w_c_40"], 0 as Any, "raw clocks_w_c_40 after reads")
        }
        T.case("M3 pin / Save store the mode explicitly (WidgetPinImpl.onPinned + config Save -> put): 0 stays 0, a pinned default is 3") {
            val ctx = Ctx()
            WidgetPrefs.put(ctx, 50, WidgetOptions(colorMode = 0))           // 1.0-style pin with the old "Auto" chip
            WidgetPrefs.put(ctx, 51, WidgetOptions())                        // 1.1 pin with the default chip
            T.eq(ctx.base().map["c_50"], 0 as Any, "raw c_50")
            T.eq(ctx.base().map["c_51"], 3 as Any, "raw c_51 (stored, so a later default change never flips it)")
            T.eq(WidgetPrefs.get(ctx, 50).colorMode, 0, "get(50)")
            val cc = Ctx()
            ClocksWidgetPrefs.putOpts(cc, 60, WidgetOptions(colorMode = 0)); ClocksWidgetPrefs.putOpts(cc, 61, WidgetOptions())
            T.eq(listOf(cc.clocks().map["clocks_w_c_60"], cc.clocks().map["clocks_w_c_61"]), listOf<Any?>(0, 3), "raw clocks c_60 / c_61")
        }

        // ---- M4 restore (onRestored copies old id -> new id, then removes the old ids) ----
        T.case("M4 restore, no keys on the old id (the real restore path: the widgets file is never backed up) -> no keys on the new id, reads 3") {
            val ctx = Ctx()
            WidgetPrefs.copy(ctx, 7, 107); WidgetPrefs.remove(ctx, intArrayOf(7))
            T.eq(ctx.base().map.keys.filter { it.endsWith("_107") }, emptyList<String>(), "keys written for new id 107")
            T.eq(WidgetPrefs.get(ctx, 107), WidgetOptions(), "get(107)")
            T.eq(WidgetPrefs.get(ctx, 107).colorMode, 3, "get(107).colorMode")
            T.eq(WidgetPrefs.textColor(ctx, 107), 0, "textColor(107)")
        }
        T.case("M4 restore, stored values copied: c_=0 stays 0; 35 % / Wallpaper / only-on / white copied; old ids removed") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("t_8" to 0, "c_8" to 0, "a_8" to true,
                "t_9" to 35, "c_9" to 3, "a_9" to false, "x_9" to 1))))
            WidgetPrefs.copy(ctx, 8, 108); WidgetPrefs.copy(ctx, 9, 109); WidgetPrefs.remove(ctx, intArrayOf(8, 9))
            T.eq(WidgetPrefs.get(ctx, 108), WidgetOptions(transparency = 0, colorMode = 0, showAll = true), "get(108)")
            T.eq(ctx.base().map["c_108"], 0 as Any, "raw c_108")
            T.eq(WidgetPrefs.get(ctx, 109), WidgetOptions(transparency = 35, colorMode = 3, showAll = false), "get(109)")
            T.eq(WidgetPrefs.textColor(ctx, 109), 1, "textColor(109)")
            T.eq(ctx.base().map.keys.filter { it.endsWith("_8") || it.endsWith("_9") }, emptyList<String>(), "old-id keys left")
        }
        T.case("M4 restore, only c_ stored on the old id -> only c_ on the new id (missing t_/a_/x_ stay missing)") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("c_6" to 2))))
            WidgetPrefs.copy(ctx, 6, 106)
            T.eq(ctx.base().map.keys.filter { it.endsWith("_106") }.sorted(), listOf("c_106"), "keys for new id 106")
            T.eq(WidgetPrefs.get(ctx, 106).colorMode, 2, "get(106).colorMode")
        }
        T.case("M4 restore onto an id holding a stale c_ while the old id has none -> the stale key is dropped (reads 3)") {
            val ctx = Ctx(linkedMapOf("widgets" to Prefs(mapOf("c_105" to 1))))
            WidgetPrefs.copy(ctx, 5, 105)
            T.check(!ctx.base().map.containsKey("c_105")) { "c_105 still stored: ${ctx.base().map}" }
            T.eq(WidgetPrefs.get(ctx, 105).colorMode, 3, "get(105).colorMode")
        }
        T.case("M4 clocks restore: no keys -> no keys (reads 3); stored 0 + cities copied") {
            val ctx = Ctx(linkedMapOf("clocks_widgets" to Prefs(mapOf("clocks_w_t_21" to 20, "clocks_w_c_21" to 0,
                "clocks_w_x_21" to 2, "clocks_w_m_21" to 1, "clocks_w_k_21" to "Europe/London\nAsia/Taipei"))))
            ClocksWidgetPrefs.copy(ctx, 20, 120); ClocksWidgetPrefs.copy(ctx, 21, 121); ClocksWidgetPrefs.remove(ctx, intArrayOf(20, 21))
            T.eq(ctx.clocks().map.keys.filter { it.endsWith("_120") }, emptyList<String>(), "clocks keys written for new id 120")
            T.eq(ClocksWidgetPrefs.opts(ctx, 120).colorMode, 3, "clocks opts(120).colorMode")
            T.eq(ClocksWidgetPrefs.opts(ctx, 121), WidgetOptions(transparency = 20, colorMode = 0), "clocks opts(121)")
            T.eq(ClocksWidgetPrefs.textColor(ctx, 121), 2, "clocks textColor(121)")
            T.eq(ClocksWidgetPrefs.cityMode(ctx, 121), 1, "clocks cityMode(121)")
            T.eq(ClocksWidgetPrefs.cityKeys(ctx, 121), listOf("Europe/London", "Asia/Taipei"), "clocks cityKeys(121)")
            T.eq(ctx.clocks().map.keys.filter { it.endsWith("_20") || it.endsWith("_21") }, emptyList<String>(), "old clocks keys left")
        }

        // ---- M5 the UI order and its maps ----
        T.case("M5 widget/WidgetColorModes exists with WAKELU 0, LIGHT 1, DARK 2, WALLPAPER 3") {
            T.check(Modes.present) { "com.lulabs.wakelu.widget.WidgetColorModes not in this tree" }
            T.eq(listOf("WAKELU", "LIGHT", "DARK", "WALLPAPER").map { Modes.const(it) }, listOf<Int?>(0, 1, 2, 3), "constants")
        }
        T.case("M5 index -> mode = [3, 0, 1, 2] (Wallpaper colors · Wakelu · Light · Dark)") {
            val o = Modes.order(); orderSeen = o?.toString()?.replace(" ", "") ?: "absent"
            T.eq(o, listOf(3, 0, 1, 2), "ORDER")
            T.eq((0..3).map { Modes.modeAt(it) }, listOf<Int?>(3, 0, 1, 2), "modeAt(0..3)")
            val again = Modes.order()
            if (o != null && again != null) T.check(o !== again) { "ORDER hands out one shared array" }
        }
        T.case("M5 mode -> index = inverse: 0 -> 1, 1 -> 2, 2 -> 3, 3 -> 0") {
            T.eq(ALL.map { Modes.indexOf(it) }, listOf<Int?>(1, 2, 3, 0), "indexOf(0..3)")
        }
        T.case("M5 round trips for all 4: modeAt(indexOf(m)) == m and indexOf(modeAt(i)) == i") {
            for (m in ALL) { val i = Modes.indexOf(m); val back = i?.let { Modes.modeAt(it) }
                T.eq(back, m, "modeAt(indexOf($m))"); if (back == m) roundTrips++ }
            for (i in 0..3) { val m = Modes.modeAt(i); val back = m?.let { Modes.indexOf(it) }
                T.eq(back, i, "indexOf(modeAt($i))"); if (back == i) roundTrips++ }
        }
        T.case("M5 the default for new widgets is the FIRST chip / radio (preselected); bad input is safe") {
            T.eq(Modes.indexOf(WidgetOptions().colorMode), 0, "indexOf(WidgetOptions().colorMode)")
            T.eq(Modes.modeAt(0), WidgetOptions().colorMode, "modeAt(0)")
            T.eq(listOf(Modes.indexOf(9), Modes.indexOf(-4)), listOf<Int?>(0, 1), "indexOf(9) / indexOf(-4) (coerced like WidgetPrefs: 3 / 0)")
            T.eq(listOf(Modes.modeAt(-1), Modes.modeAt(4)), listOf<Int?>(3, 3), "modeAt out of range = the default")
        }
        T.case("M5 chip / radio pick -> stored mode -> reopened config preselects that chip (every mode, base + clocks)") {
            for (i in 0..3) {
                val m = Modes.modeAt(i) ?: run { T.fail("modeAt($i) absent"); return@case }
                val ctx = Ctx()
                WidgetPrefs.put(ctx, 90, WidgetOptions(colorMode = m)); ClocksWidgetPrefs.putOpts(ctx, 91, WidgetOptions(colorMode = m))
                T.eq(Modes.indexOf(WidgetPrefs.get(ctx, 90).colorMode), i, "base: chip $i -> stored $m -> reopened index")
                T.eq(Modes.indexOf(ClocksWidgetPrefs.opts(ctx, 91).colorMode), i, "clocks: chip $i -> stored $m -> reopened index")
            }
        }
    }
}
