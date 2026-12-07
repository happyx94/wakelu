package com.lulabs.wakelu.ui.kit

import android.content.Context
import android.view.ContextThemeWrapper
import com.lulabs.wakelu.R

/**
 * 1.0 FXU M2 (UX_10 L50-74): the framework date and time picker dialogs read the theme's accent, "activated" and
 * floating-background colours, which left their buttons, "today", the selected day and the header year under 4.5:1.
 * Every picker dialog is built on [wrap] (res/values + values-night themes.xml ThemeOverlay.Wakelu.Picker), so only
 * the dialog sees these colours, and the framework still picks its own dialog theme (no title row above the header).
 */
object PickerTheme {
    fun wrap(ctx: Context): Context = ContextThemeWrapper(ctx, R.style.ThemeOverlay_Wakelu_Picker)
}
