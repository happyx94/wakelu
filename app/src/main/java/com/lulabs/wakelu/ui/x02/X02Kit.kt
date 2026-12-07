package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.ui.kit.CollapsingScreen
import com.lulabs.wakelu.ui.kit.OneUiCheck
import com.lulabs.wakelu.ui.kit.OneUiSwitch
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins

/*
 * Small view helpers shared by the 0.2 screens (lane U). They only COMPOSE the 0.1 kit (ui/kit/Ui.kt, OneUiSwitch,
 * OneUiCheck, CollapsingScreen) — no new styling vocabulary — so every 0.2 page reads like the 0.1 Settings page.
 * Colours: db_* tokens only (measured pairs in ui.md).
 */
internal object X02Ui {

    /** Section header + card in a CollapsingScreen column (like SettingsActivity.section). */
    fun section(screen: CollapsingScreen, title: CharSequence): LinearLayout {
        val ctx = screen.act
        screen.content.addView(Ui.sectionHeader(ctx, title), lp(MATCH, WRAP))
        val card = Ui.card(ctx)
        screen.content.addView(card, lp(MATCH, WRAP))
        return card
    }

    /** Adds [v] to [card], with a One UI hairline first when the card already has rows. */
    fun add(card: LinearLayout, v: View, insetStartDp: Int = 20) {
        if (card.childCount > 0) card.addView(Ui.divider(card.context, insetStartDp))
        card.addView(v, lp(MATCH, WRAP))
    }

    /** Settings-style switch row: the whole row toggles the switch (haptic + animation from OneUiSwitch). */
    fun switchRow(ctx: Context, title: CharSequence, sub: CharSequence?, checked: Boolean,
                  onToggle: (Boolean) -> Unit): Pair<Ui.Row, OneUiSwitch> {
        val sw = OneUiSwitch(ctx)
        sw.isChecked = checked
        sw.contentDescription = title
        sw.onUserToggle = { _, on -> onToggle(on) }
        val row = Ui.row(ctx, title, sub)
        com.lulabs.wakelu.ui.kit.TextFit.cap(row.sub, 3)   // RC7 F-S5b-1: was a hard 3 with no "…" (美國國定假日 lost 「響。」 at font 2.0)
        row.setTrailing(sw)
        row.onClick { sw.toggle() }
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO   // the switch carries the a11y node
        return Pair(row, sw)
    }

    /** Checklist row: round One UI check on the left, title + sub-line; the whole row toggles it. */
    fun checkRow(ctx: Context, title: CharSequence, sub: CharSequence?, checked: Boolean,
                 onToggle: (Boolean) -> Unit): Pair<Ui.Row, OneUiCheck> {
        val ck = OneUiCheck(ctx)
        ck.isChecked = checked
        ck.contentDescription = if (sub.isNullOrEmpty()) title else ctx.getString(R.string.x02_dot, title, sub)
        ck.onUserToggle = { _, on -> onToggle(on) }
        val row = Ui.row(ctx, title, sub)
        row.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
        row.minimumHeight = dp(ctx, 60)
        row.setLeading(ck, 48)
        (ck.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 4)
        row.onClick { ck.toggle() }
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        return Pair(row, ck)
    }

    /** "Add days off" style row: accent + icon and accent title, 56dp. */
    fun addRow(ctx: Context, title: CharSequence, onClick: () -> Unit): Ui.Row {
        val row = Ui.row(ctx, title)
        row.title.setTextColor(Ui.color(ctx, R.color.db_accent_text))
        row.title.typeface = Ui.font(500)
        row.minimumHeight = dp(ctx, 56)
        val ic = ImageView(ctx).apply { setImageDrawable(Ui.icon(ctx, R.drawable.ic_ui_add, R.color.db_accent_text)) }
        Ui.quiet(ic)
        row.setLeading(ic)
        row.onClick { onClick() }
        return row
    }

    /** Trailing 48dp delete icon (db_text_2 >= 3:1 on db_surface) with a TalkBack label naming the item. */
    fun deleteButton(ctx: Context, label: CharSequence, onClick: () -> Unit): ImageView =
        Ui.iconButton(ctx, R.drawable.ic_ui_delete, label, R.color.db_text_2) { onClick() }

    /** Explanation paragraph under a card (14sp db_text_2 on db_bg). */
    fun footnote(ctx: Context, s: CharSequence): TextView = Ui.text(ctx, s, 14f, R.color.db_text_2, 400).apply {
        setPadding(dp(ctx, 20), dp(ctx, 10), dp(ctx, 20), dp(ctx, 4))
        setLineSpacing(0f, 1.15f)
    }

    /** Centered empty state (title 22sp + body 15sp, like the 0.1 alarm list's). */
    fun empty(ctx: Context, title: CharSequence, body: CharSequence): LinearLayout {
        val box = Ui.vbox(ctx)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(ctx, 24), dp(ctx, 32), dp(ctx, 24), dp(ctx, 24))
        box.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_ui_empty_art); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(WRAP, WRAP))
        box.addView(Ui.text(ctx, title, 22f, R.color.db_text, 400).apply {
            gravity = Gravity.CENTER; isAccessibilityHeading = true
        }, lp(MATCH, WRAP).margins(ctx, 0, 20, 0, 0))
        box.addView(Ui.text(ctx, body, 15f, R.color.db_text_2, 400).apply {
            gravity = Gravity.CENTER
            breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
            maxWidth = dp(ctx, 320)
        }, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
        return box
    }

    /** Before Phase B wires [X02Host]: a calm empty state instead of a crash. */
    fun unavailable(screen: CollapsingScreen) {
        val ctx = screen.act
        screen.content.removeAllViews()
        screen.content.addView(empty(ctx, ctx.getString(R.string.x02_unavailable_title), ctx.getString(R.string.x02_unavailable_body)),
            lp(MATCH, WRAP))
    }

    /** One-line text field in the sheet style of the 0.1 "New group" sheet (db_surface_2 pill, 56dp). */
    fun field(ctx: Context, hint: CharSequence, initial: String, maxLen: Int): EditText = EditText(ctx).apply {
        this.hint = hint
        setHintTextColor(Ui.color(ctx, R.color.db_text_2))
        setTextColor(Ui.color(ctx, R.color.db_text))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(maxLen))
        minHeight = dp(ctx, 56)
        background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface_2), 16f)
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        setText(initial)
        setSelection(text?.length ?: 0)
        com.lulabs.wakelu.ui.kit.TextFit.fitHint(this)   // RC7 F-S5b-4: the hint shrinks to fit at big fonts (was cut mid-word)
    }

    /** A value row for sheets: title on the left, accent value on the right ("Starts   Thu, Nov 26"), 56dp, tappable. */
    fun valueRow(ctx: Context, title: CharSequence, value: CharSequence, onClick: () -> Unit): Ui.Row {
        val row = Ui.row(ctx, title)
        row.setPadding(dp(ctx, 24), dp(ctx, 10), dp(ctx, 24), dp(ctx, 10))
        row.minimumHeight = dp(ctx, 56)
        val v = Ui.text(ctx, value, 16f, R.color.db_accent_text, 500).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        Ui.quiet(v)
        row.setTrailing(v)
        row.contentDescription = ctx.getString(R.string.x02_dot, title, value)
        row.onClick { onClick() }
        return row
    }

    fun setValue(row: Ui.Row, value: CharSequence) {
        (row.trailing as? TextView)?.text = value
        row.contentDescription = row.context.getString(R.string.x02_dot, row.title.text, value)
    }
}
