package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.gallery.CellSize
import com.lulabs.wakelu.ui.gallery.GalleryPreview
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.widget.WidgetOptions

/*
 * Lane W: the Timer / Stopwatch / World clock entries of the in-app widget gallery (WidgetGalleryActivity lists them
 * after the three 0.1 widgets through lane W's 3 anchored edits, edits.py). The preview is the REAL widget
 * (ClocksWidgetHost.renderOne; Chronometers and TextClocks tick in the preview), drawn into GalleryPreview's own frame
 * exactly like GalleryPreview.show (same wallpaper sample, outline, cell sizes, touch-swallowing overlay above it).
 * The World clock's first render waits for CityCatalog off the main thread (the picker sample shows meanwhile).
 */
internal object ClocksGallery {
    private var token = 0

    fun kinds(): List<ClocksWidgetKind> = ClocksWidgetKind.values().toList()

    fun name(ctx: Context, k: ClocksWidgetKind): String = ctx.getString(ClocksWidgetKinds.nameRes(k))

    /** fix3 QA04b-6: the gallery subtitle while this kind is picked (the 0.1 kinds keep "All your alarms on the home
     *  screen", gallery_sub; set by lane W's gallery-show edit in WidgetGalleryActivity.refresh). */
    fun sub(ctx: Context, k: ClocksWidgetKind): String = ctx.getString(when (k) {
        ClocksWidgetKind.TIMER -> R.string.clocks_wg_gal_sub_timer
        ClocksWidgetKind.STOPWATCH -> R.string.clocks_wg_gal_sub_sw
        ClocksWidgetKind.WORLD -> R.string.clocks_wg_gal_sub_world
    })

    /** Sizes offered (home-screen cells), within each provider's minResize .. max (res/xml/clocks_wg_*_info.xml). */
    fun sizes(k: ClocksWidgetKind): List<CellSize> = when (k) {
        ClocksWidgetKind.TIMER -> listOf(CellSize(2, 2), CellSize(4, 2))
        ClocksWidgetKind.STOPWATCH -> listOf(CellSize(2, 1), CellSize(2, 2), CellSize(4, 1), CellSize(4, 2))
        ClocksWidgetKind.WORLD -> listOf(CellSize(2, 1), CellSize(2, 2), CellSize(4, 1), CellSize(4, 2))
    }

    /** What a pin places: the provider's target cells (Timer 4x2, Stopwatch 2x2, World clock 4x2). */
    fun defaultSize(k: ClocksWidgetKind): CellSize = when (k) {
        ClocksWidgetKind.TIMER -> CellSize(4, 2)
        ClocksWidgetKind.STOPWATCH -> CellSize(2, 2)
        ClocksWidgetKind.WORLD -> CellSize(4, 2)
    }

    fun pin(ctx: Context, k: ClocksWidgetKind, opts: WidgetOptions): Boolean = ClocksWidgetPin.request(ctx, k, opts)

    fun show(preview: GalleryPreview, k: ClocksWidgetKind, size: CellSize, opts: WidgetOptions, darkWall: Boolean) {
        val frame = preview.frame
        val ctx = frame.context
        frame.background = Ui.inset(ctx, ctx.getDrawable(if (darkWall) R.drawable.ic_ui_wallpaper_dark else R.drawable.ic_ui_wallpaper_light)!!, 0, 0)
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, Ui.dpF(ctx, Ui.CARD_RADIUS))
            }
        }
        frame.minimumHeight = Ui.dp(ctx, preview.widgetDp(CellSize(4, 4)).second + 32)
        val host = frame.getChildAt(0) as? FrameLayout ?: return
        val t = ++token
        val waiting = k == ClocksWidgetKind.WORLD && !ClocksWidgetHost.indexReady
        if (waiting) ClocksWidgetHost.warm(ctx) { if (t == token) show(preview, k, size, opts, darkWall) }
        host.removeAllViews()
        val (w, h) = preview.widgetDp(size)
        val ok = try {
            val rv = if (waiting) RemoteViews(ctx.packageName, ClocksWidgetPreviews.layout(k))
            else ClocksWidgetHost.renderOne(ctx, k, w, h, opts, darkWall)
            host.addView(rv.apply(ctx, host), FrameLayout.LayoutParams(Ui.dp(ctx, w), Ui.dp(ctx, h)))
            true
        } catch (e: Throwable) {
            host.removeAllViews()
            host.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.gallery_preview_error)
                gravity = Gravity.CENTER
                setTextColor(ctx.getColor(if (darkWall) R.color.db_wall_text_dark else R.color.db_wall_text_light))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(Ui.dp(ctx, w), Ui.dp(ctx, h)))
            false
        }
        val sizeText = ctx.getString(R.string.gallery_size, size.cols, size.rows)
        frame.contentDescription = if (ok) ctx.getString(R.string.gallery_preview_a11y, name(ctx, k), sizeText)
        else ctx.getString(R.string.gallery_preview_error)
    }
}
