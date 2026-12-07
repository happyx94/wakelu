package com.lulabs.wakelu.widget

/*
 * Wakelu 1.1 lane M (WIDGET_DESIGN_1.1.md §c.5): the widget colour modes and the ONE order every colour
 * chooser shows them in: the widget-settings radios (WidgetConfigUi.colorGroup, used by WidgetConfigActivity and
 * clocks/widget/ClocksWidgetConfigActivity) and the in-app gallery's chips (ui/WidgetGalleryActivity). PURE (no
 * android.*), tested on the JVM by tools/v10_mode_test.sh.
 * Stored integers (WidgetOptions.colorMode, c_<id>, clocks_w_c_<id>) keep their 1.0 meaning, so a downgrade stays safe:
 *   3 WALLPAPER  Wallpaper colors (Material You): the default for new widgets since 1.1 (= WidgetOptions().colorMode)
 *   0 WAKELU   the Wakelu palette, day palette by day / night palette in dark mode (1.0's "Auto")
 *   1 LIGHT      the Wakelu day palette always
 *   2 DARK       the Wakelu night palette always
 * The UI order is Wallpaper colors · Wakelu · Light · Dark, so a chip / radio INDEX IS NOT THE MODE: always go through
 * [modeAt] (index -> mode) and [indexOf] (mode -> index). Placed widgets are never migrated: a stored 0 stays 0.
 */
internal object WidgetColorModes {
    const val WAKELU = 0
    const val LIGHT = 1
    const val DARK = 2
    const val WALLPAPER = 3

    /** index -> mode, in UI order: [3, 0, 1, 2]. A fresh array on every read, so no caller can reorder it. */
    val ORDER: IntArray get() = intArrayOf(WALLPAPER, WAKELU, LIGHT, DARK)

    /** The stored mode of the chip / radio at [index]; an index out of range = the default for new widgets. */
    fun modeAt(index: Int): Int = ORDER.getOrElse(index) { WidgetOptions().colorMode }

    /** The chip / radio index that shows [mode]; a stored value outside 0..3 is read as WidgetPrefs reads it (coerced). */
    fun indexOf(mode: Int): Int = ORDER.indexOf(mode.coerceIn(0, 3))
}
