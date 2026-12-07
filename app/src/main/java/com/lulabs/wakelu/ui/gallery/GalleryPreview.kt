package com.lulabs.wakelu.ui.gallery

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.widget.InertPreview
import com.lulabs.wakelu.widget.WidgetKind
import com.lulabs.wakelu.widget.WidgetOptions
import com.lulabs.wakelu.widget.WidgetRenderer

/** Grid size of a widget preview (home-screen cells). */
data class CellSize(val cols: Int, val rows: Int)

/**
 * The gallery's live preview: a soft-gradient wallpaper sample with the REAL widget (lane D's RemoteViews) applied on
 * top, at Pixel-class launcher cell sizes (R2-S3: 2x2 = 124x135, 4x2 = 260x135, 4x4 = 260x290 dp on a 360 dp wide
 * screen) scaled by screenWidthDp / 360, so the preview never promises more than a real cell holds. A transparent overlay swallows touches so the preview can't fire
 * widget actions. Renderer failures show a quiet placeholder instead of crashing.
 */
class GalleryPreview(private val ctx: Context) {
    val frame = FrameLayout(ctx)
    private val host: FrameLayout = InertPreview(ctx)   // 1.1 F6: no state restore / touch / TalkBack into the live RemoteViews
    private val overlay = View(ctx)

    companion object {
        fun sizes(kind: WidgetKind): List<CellSize> = when (kind) {
            WidgetKind.ALARMS -> listOf(CellSize(2, 2), CellSize(4, 2), CellSize(4, 4))
            WidgetKind.NEXT -> listOf(CellSize(1, 1), CellSize(2, 1), CellSize(2, 2))
            WidgetKind.CLOCK -> listOf(CellSize(4, 2))
            WidgetKind.NEXT_COMPACT -> listOf(CellSize(2, 1), CellSize(3, 1), CellSize(4, 1))   // 1.1 lane P
        }
    }

    init {
        frame.clipToOutline = true
        frame.addView(host, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        overlay.isClickable = true
        overlay.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        frame.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** screenWidthDp / 360, kept to a sane range (tablets don't get giant cells). */
    private fun scale(): Float = (ctx.resources.configuration.screenWidthDp.coerceIn(320, 480) / 360f)

    /** Widget size in dp: Pixel cells are 68 dp per column (- 12) and 77.5 dp per row (- 20): 2 -> 124 / 135,
     *  4 -> 260 / 290, 1 -> 56 / 58; times [scale]. */
    fun widgetDp(s: CellSize): Pair<Int, Int> {
        val k = scale()
        return Math.round((68f * s.cols - 12f) * k) to Math.round((77.5f * s.rows - 20f) * k)
    }

    fun show(kind: WidgetKind, size: CellSize, opts: WidgetOptions, darkWall: Boolean, kindName: CharSequence) {
        frame.background = Ui.inset(ctx, ctx.getDrawable(if (darkWall) R.drawable.ic_ui_wallpaper_dark else R.drawable.ic_ui_wallpaper_light)!!, 0, 0)
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, Ui.dpF(ctx, Ui.CARD_RADIUS))
            }
        }
        frame.minimumHeight = dp(ctx, widgetDp(CellSize(4, 4)).second + 32)   // same frame for every size
        host.removeAllViews()
        val (w, h) = widgetDp(size)
        val ok = try {
            val rv = WidgetRenderer.render(ctx, kind, w, h, opts, darkWall)
            val v = rv.apply(ctx, host)
            host.addView(v, FrameLayout.LayoutParams(dp(ctx, w), dp(ctx, h)))
            true
        } catch (t: Throwable) {
            host.removeAllViews()
            host.addView(placeholder(darkWall), FrameLayout.LayoutParams(dp(ctx, w), dp(ctx, h)))
            false
        }
        val sizeText = ctx.getString(R.string.gallery_size, size.cols, size.rows)
        frame.contentDescription = if (ok) ctx.getString(R.string.gallery_preview_a11y, kindName, sizeText)
        else ctx.getString(R.string.gallery_preview_error)
    }

    private fun placeholder(darkWall: Boolean): View {
        val fill = if (darkWall) 0x33FFFFFF else 0x66FFFFFF
        val stroke = if (darkWall) 0x66FFFFFF else 0x55000000
        return Ui.text(ctx, ctx.getString(R.string.gallery_preview_error), 13f, if (darkWall) R.color.db_wall_text_dark else R.color.db_wall_text_light, 500).apply {
            gravity = Gravity.CENTER
            background = Ui.round(ctx, fill, 22f, stroke, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
}
