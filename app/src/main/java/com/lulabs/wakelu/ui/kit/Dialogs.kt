package com.lulabs.wakelu.ui.kit

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.Configuration
import android.text.InputFilter
import android.util.TypedValue
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import com.lulabs.wakelu.R

/*
 * Framework AlertDialogs in the app theme (DeviceDefault = One UI dialogs on Samsung, HyperOS dialogs on HyperOS).
 * Buttons use android:colorAccent; destructive positive buttons are recoloured db_danger after show().
 * Labels are the caller's resources (both languages).
 */
object Dialogs {
    /** Single-choice list; tapping an item picks it and closes the dialog. */
    fun single(ctx: Context, title: CharSequence, items: List<CharSequence>, checked: Int, onPick: (Int) -> Unit): AlertDialog =
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), checked) { d, which -> d.dismiss(); onPick(which) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()

    /** Plain list (no radio buttons). */
    fun list(ctx: Context, title: CharSequence?, items: List<CharSequence>, onPick: (Int) -> Unit): AlertDialog =
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setItems(items.toTypedArray()) { d, which -> d.dismiss(); onPick(which) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()

    /** Confirm dialog. [destructive] colours the positive button db_danger — 0.2.0 fix lane F7 (R6 M3): the db_danger
     *  of the DIALOG's own theme ([dangerColor]), not of the app's day/night setting: a dialog over the always-dark
     *  Sunrise / ring screens (Theme.Wakelu.Ring) is dark even when the phone is in light mode, and light db_danger
     *  #C62828 on its #1A1B21 was 3.06:1; night db_danger #FF8A80 there is 7.52:1 (light dialog #F1F0F7: #C62828 4.97:1). */
    fun confirm(ctx: Context, title: CharSequence, message: CharSequence?, positive: CharSequence,
                destructive: Boolean = false, onYes: () -> Unit): AlertDialog {
        val d = AlertDialog.Builder(ctx)
            .setTitle(title)
            .apply { if (message != null) setMessage(message) }
            .setPositiveButton(positive) { _, _ -> onYes() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        if (destructive) d.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(dangerColor(ctx, d))
        return d
    }

    /** F7 (R6 M3): db_danger for [d]'s theme. android:isLightTheme of the dialog's themed context (API 29+; minSdk 31)
     *  decides light vs night; a theme that does not say falls back to its android:colorBackground (whichever db_danger
     *  has more contrast on it), then to the app's configuration (the 0.2.0 behaviour) — [dangerNight]. */
    fun dangerColor(ctx: Context, d: AlertDialog): Int {
        val th = d.context.theme
        val tv = TypedValue()
        val light: Boolean? = if (th.resolveAttribute(android.R.attr.isLightTheme, tv, true) &&
            tv.type == TypedValue.TYPE_INT_BOOLEAN) tv.data != 0 else null
        val bg: Int? = if (light == null && th.resolveAttribute(android.R.attr.colorBackground, tv, true) &&
            tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) tv.data else null
        val configNight = Ui.isNight(ctx)
        val night = if (bg == null) dangerNight(light, null, 0, 0, configNight)
            else dangerNight(null, bg, dangerFor(ctx, false), dangerFor(ctx, true), configNight)
        return dangerFor(ctx, night)
    }

    /** db_danger of the day ([night] false: #C62828) or night ([night] true: #FF8A80) resources. */
    private fun dangerFor(ctx: Context, night: Boolean): Int {
        if (night == Ui.isNight(ctx)) return Ui.color(ctx, R.color.db_danger)
        val cfg = Configuration(ctx.resources.configuration)
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        return ctx.createConfigurationContext(cfg).getColor(R.color.db_danger)
    }

    /** F7 (R6 M3), pure (App2Test group f7-strings): true = use the NIGHT db_danger. A dark dialog theme ([themeLight]
     *  false) -> night, a light one -> day; unknown -> by an opaque [bg] colour, whichever of [day] / [night] has the
     *  higher WCAG contrast on it; else the app configuration [configNight]. */
    fun dangerNight(themeLight: Boolean?, bg: Int?, day: Int, night: Int, configNight: Boolean): Boolean = when {
        themeLight != null -> !themeLight
        bg != null && (bg ushr 24) == 0xFF -> contrast(night, bg) > contrast(day, bg)
        else -> configNight
    }

    /** WCAG 2 contrast ratio of two opaque ARGB colours (1.0 .. 21.0). */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05)
    }

    /** WCAG 2 relative luminance of an ARGB colour (alpha ignored). */
    fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    /** One-line text input ("New group"). OK is disabled while the trimmed text is empty. */
    fun input(ctx: Context, title: CharSequence, initial: String, hint: CharSequence, maxLen: Int,
              positive: CharSequence, onOk: (String) -> Unit): AlertDialog {
        val et = EditText(ctx).apply {
            setText(initial); setSelection(initial.length)
            this.hint = hint
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(maxLen))
            minHeight = Ui.dp(ctx, 48)
        }
        val box = FrameLayout(ctx).apply {
            setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 8), Ui.dp(ctx, 24), 0)
            addView(et)
        }
        val d = AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(positive) { _, _ -> val s = et.text.toString().trim(); if (s.isNotEmpty()) onOk(s) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.setOnShowListener {
            val ok = d.getButton(DialogInterface.BUTTON_POSITIVE)
            ok.isEnabled = initial.trim().isNotEmpty()
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { ok.isEnabled = !s.isNullOrBlank() }
            })
            et.requestFocus()
        }
        d.show()
        return d
    }
}
