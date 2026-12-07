package com.lulabs.wakelu.widget

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList

/*
 * 1.0 lane FXW, FIND-2 (QA-EMU-vc16, 3 of 3): with a per-app language set in Android's settings (Wakelu ->
 * Language, API 33+) that differs from the system one, a font change while no Wakelu screen was alive redrew every
 * widget in the SYSTEM language ("widgets redrawn for en-US|1.5|0|320|vc16 (config)") until the next app open: the
 * process configuration then carries the system locales only (with a screen alive it is "zh-Hant-TW,en-US"). Every
 * widget text is resolved from the context it is drawn with (ctx.getString, Fmt / WidgetFit read
 * ctx.resources.configuration.locales), so the redraw paths draw with [wrap]: the same context with the app's own
 * languages first (WidgetFx.mergeLocales, pure + App2Test fxw-locale). [tags] is the same list for the redraw key in
 * WakeluApp.refreshWidgetsIfConfigChanged, so a screen opening later doesn't redraw again for the same languages.
 * Reads only this app's own setting (LocaleManager.getApplicationLocales: no permission, no network). Never throws.
 */
internal object WidgetLocale {
    /** The app's own per-app languages, comma-separated; "" when none is set, before API 33, or on any failure. */
    fun appTags(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 33) return ""
        return try {
            ctx.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales?.toLanguageTags() ?: ""
        } catch (t: Throwable) { "" }
    }

    /** The locale list the widgets are drawn in (app languages first, then the configuration's), as tags. */
    fun tags(ctx: Context): String = try {
        WidgetFx.mergeLocales(appTags(ctx), ctx.resources.configuration.locales.toLanguageTags())
    } catch (t: Throwable) { "" }

    /** [ctx] itself when its configuration already has that list (no per-app language, or a screen is alive), else a
     *  configuration context with it (the app's resources in the app's language; same package, same services). */
    fun wrap(ctx: Context): Context = try {
        val cur = ctx.resources.configuration.locales.toLanguageTags()
        val want = WidgetFx.mergeLocales(appTags(ctx), cur)
        if (want == cur || want.isEmpty()) ctx else {
            val c = Configuration(ctx.resources.configuration)
            c.setLocales(LocaleList.forLanguageTags(want))
            ctx.createConfigurationContext(c)
        }
    } catch (t: Throwable) { ctx }
}
