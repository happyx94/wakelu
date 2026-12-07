package com.lulabs.wakelu.test.clocks.widget

import java.io.File

/**
 * FX4 (vc22 review UX-S3): the empty Timer widget's named-preset chip is a fixed 48 dp pill; at large font the label +
 * length lines must not both be drawn when they don't fit (font 2.0: ~31.6 + ~23.4 dp > 48 dp). The product already
 * gates the length line on height (ClocksTimerWidget `twoLines`, <= 44 dp, stricter than the review's 46); these
 * source checks keep that gate from drifting. The pure suite can't run RemoteViews / StaticLayout, so it reads the
 * tree's sources (args[1] = tree root).
 */
object Fx4Cases {
    var checks = 0
        private set

    private fun c(name: String, ok: Boolean, detail: () -> String = { "" }) { checks++; T.check(name, ok, detail) }

    fun run(root: File) {
        val f = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/widget/ClocksTimerWidget.kt")
        val src = if (f.isFile) f.readText() else ""
        c("fx4.widget.timer_source_found", src.isNotEmpty()) { "missing $f" }

        val gate = Regex("""val twoLines = WidgetFit\.line\(ctx, labelSp, WidgetFit\.MEDIUM\) \+ WidgetFit\.line\(ctx, subSp\) <= (\d+(?:\.\d+)?)f""")
            .find(src)
        val limit = gate?.groupValues?.get(1)?.toFloatOrNull()
        c("fx4.widget.two_line_gate_fits_48dp_chip", limit != null && limit <= 46f && limit >= 40f) { "gate=${gate?.value} limit=$limit" }

        val subLine = Regex("""val sub = if \(p\.name\.isNotBlank\(\) && twoLines\) ClocksWidgetText\.length\(""").containsMatchIn(src)
        c("fx4.widget.length_line_only_when_two_lines_fit", subLine) { "the named chip's length line is not gated on twoLines" }

        val shownAt = src.indexOf("chip.setViewVisibility(R.id.clocks_wg_chip_sub, View.VISIBLE)")
        val guard = src.lastIndexOf("if (sub != null && WidgetFit.width(ctx, sub, subSp) <= chipW - CHIP_PAD)", shownAt)
        c("fx4.widget.length_line_shown_only_under_sub_guard", shownAt > 0 && guard in 0 until shownAt &&
            src.substring(guard, shownAt).count { it == '}' } == 0) { "VISIBLE at $shownAt, guard at $guard" }

        // the spoken label does not depend on whether the length line is drawn
        val cd = Regex("""chip\.setContentDescription\(R\.id\.clocks_wg_chip, ctx\.getString\(R\.string\.clocks_wg_a_start_preset, said\)\)""")
        val saidDecl = Regex("""val said = ([^\n]+)""").find(src)?.groupValues?.get(1) ?: ""
        c("fx4.widget.chip_label_independent_of_length_line", cd.containsMatchIn(src) && saidDecl.isNotEmpty() &&
            !Regex("""\bsub\b|twoLines""").containsMatchIn(saidDecl)) { "said = $saidDecl" }

        val layout = File(root, "app/src/main/res/layout/clocks_wg_chip.xml").let { if (it.isFile) it.readText() else "" }
        c("fx4.widget.chip_is_48dp_with_length_line_gone_by_default",
            layout.contains("android:id=\"@+id/clocks_wg_chip\"") && layout.contains("android:layout_height=\"48dp\"") &&
                Regex("""android:id="@\+id/clocks_wg_chip_sub"[^>]*android:visibility="gone"""").containsMatchIn(layout)) { "clocks_wg_chip.xml" }
    }
}
