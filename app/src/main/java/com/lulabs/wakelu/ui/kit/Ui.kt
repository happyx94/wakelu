package com.lulabs.wakelu.ui.kit

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R

/*
 * Wakelu shared UI kit (lane C1; lane C2 uses it too). Screens are built in code (no inflation): fast cold opens
 * and one place for One UI styling. Colors always come from the db_* tokens (values/ + values-night/colors.xml),
 * whose text/background pairs are measured in ui.md.
 *
 * One UI vocabulary used here: rounded cards (radius 26dp) on a slightly grey page, generous 20-24dp gutters,
 * 48dp+ touch targets, list rows with a title + a value sub-line, accent-coloured value text, pill buttons.
 */
object Ui {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    /** Card corner radius (One UI lists use big, soft corners). */
    const val CARD_RADIUS = 26f
    /** Page side gutter. */
    const val GUTTER = 16

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
    fun dp(ctx: Context, v: Int): Int = dp(ctx, v.toFloat())
    fun dpF(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density
    fun color(ctx: Context, id: Int): Int = ctx.getColor(id)
    fun isZh(ctx: Context): Boolean = ctx.resources.configuration.locales[0].language == "zh"
    fun isNight(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Same colour with a new alpha (0..255). */
    fun alpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    /** System font at a weight (100..900): 300 = light numerals, 400 regular, 500 medium, 600/700 bold. */
    fun font(weight: Int): Typeface = Typeface.create(Typeface.DEFAULT, weight, false)

    // ------------------------------------------------------------------ drawables

    fun round(ctx: Context, fill: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(ctx, radiusDp)
            setColor(fill)
            if (strokeColor != null) setStroke(dp(ctx, strokeDp), strokeColor)
        }

    fun oval(fill: Int, strokeColor: Int? = null, strokePx: Int = 0): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(fill)
        if (strokeColor != null && strokePx > 0) setStroke(strokePx, strokeColor)
    }

    /** Pressed-state colour: accent at 13% (keeps every text pair on a pressed card >= 4.5:1, see ui.md). */
    fun rippleColor(ctx: Context): Int = alpha(color(ctx, R.color.db_accent), 0x22)

    /** Ripple over [content] (or a bounded mask when null). [radiusDp] < 0 = unbounded circle (icon buttons). */
    fun ripple(ctx: Context, content: Drawable?, radiusDp: Float): RippleDrawable {
        val mask = if (radiusDp < 0) null else round(ctx, 0xFFFFFFFF.toInt(), radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor(ctx)), content, mask)
    }

    /** The standard card background (db_surface, radius 26dp) with ripple. */
    fun cardBg(ctx: Context, fill: Int = color(ctx, R.color.db_surface), radiusDp: Float = CARD_RADIUS): Drawable =
        ripple(ctx, round(ctx, fill, radiusDp), radiusDp)

    /** A drawable [d] drawn inset inside a bigger touch target (e.g. a 32dp pill inside a 48dp tall view). */
    fun inset(ctx: Context, d: Drawable, h: Int, v: Int): Drawable = InsetDrawable(d, dp(ctx, h), dp(ctx, v), dp(ctx, h), dp(ctx, v))

    /** A vector drawable tinted with a colour token. */
    fun icon(ctx: Context, res: Int, colorId: Int): Drawable =
        ctx.getDrawable(res)!!.mutate().apply { setTint(color(ctx, colorId)) }

    // ------------------------------------------------------------------ views

    fun text(ctx: Context, s: CharSequence?, sp: Float, colorId: Int = R.color.db_text, weight: Int = 400): TextView =
        TextView(ctx).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color(ctx, colorId))
            typeface = font(weight)
        }

    fun vbox(ctx: Context): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun hbox(ctx: Context): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight)
    fun flp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY): FrameLayout.LayoutParams = FrameLayout.LayoutParams(w, h, gravity)

    fun LinearLayout.LayoutParams.margins(ctx: Context, l: Int, t: Int, r: Int, b: Int): LinearLayout.LayoutParams {
        setMargins(dp(ctx, l), dp(ctx, t), dp(ctx, r), dp(ctx, b)); return this
    }

    /** A rounded One UI card (vertical). Add rows to it. [padDp] inner padding (rows usually bring their own). */
    fun card(ctx: Context, padDp: Int = 0, fill: Int = color(ctx, R.color.db_surface)): LinearLayout = vbox(ctx).apply {
        background = round(ctx, fill, CARD_RADIUS)
        setPadding(dp(ctx, padDp), dp(ctx, padDp), dp(ctx, padDp), dp(ctx, padDp))
        clipToOutline = true
    }

    /** Layout params for a card in a page column: full width, [topDp] gap above. */
    fun cardLp(ctx: Context, topDp: Int = 12): LinearLayout.LayoutParams = lp(MATCH, WRAP).margins(ctx, 0, topDp, 0, 0)

    /** Section header above a card ("Groups", "Defaults for new alarms"): 14sp medium, db_text_2, a11y heading. */
    fun sectionHeader(ctx: Context, s: CharSequence): TextView = text(ctx, s, 14f, R.color.db_text_2, 500).apply {
        setPadding(dp(ctx, 20), dp(ctx, 22), dp(ctx, 20), dp(ctx, 8))
        isAccessibilityHeading = true
    }

    /** Hairline divider inside a card, inset like One UI (starts under the text). */
    fun divider(ctx: Context, insetStartDp: Int = 20, insetEndDp: Int = 20): View = View(ctx).apply {
        setBackgroundColor(color(ctx, R.color.db_divider))
        layoutParams = lp(MATCH, Math.max(1, dp(ctx, 0.75f))).margins(ctx, insetStartDp, 0, insetEndDp, 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * One UI list row: title (17sp) + optional sub-line (14sp; [subAccent] = accent text like One UI's value line),
     * optional leading icon and trailing view (switch, chevron, value). Min height 64dp with a sub-line, 56dp without.
     * Click = the whole row. Returns the row; [Row.title]/[Row.sub] let you update text later.
     */
    class Row(ctx: Context) : LinearLayout(ctx) {
        val title: TextView = text(ctx, null, 17f, R.color.db_text, 400)
        val sub: TextView = text(ctx, null, 14f, R.color.db_text_2, 400)
        val texts: LinearLayout = vbox(ctx)
        var trailing: View? = null; private set
        var leading: View? = null; private set

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
            minimumHeight = dp(ctx, 64)
            texts.addView(title, lp(MATCH, WRAP))
            sub.visibility = View.GONE
            texts.addView(sub, lp(MATCH, WRAP).margins(ctx, 0, 2, 0, 0))
            addView(texts, lp(0, WRAP, 1f))
        }

        fun setSub(s: CharSequence?, accent: Boolean = false) {
            sub.text = s
            sub.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            sub.setTextColor(color(context, if (accent) R.color.db_accent_text else R.color.db_text_2))
        }

        fun setLeading(v: View, sizeDp: Int = 24) {
            leading?.let { removeView(it) }
            leading = v
            addView(v, 0, lp(dp(context, sizeDp), dp(context, sizeDp)).margins(context, 0, 0, 16, 0))
        }

        fun setTrailing(v: View?, lpw: LayoutParams = lp(WRAP, WRAP).margins(context, 12, 0, 0, 0)) {
            trailing?.let { removeView(it) }
            trailing = v
            if (v != null) addView(v, lpw)
        }

        /** Whole-row click with ripple (inside a card the ripple is clipped by the card outline). */
        fun onClick(f: (Row) -> Unit): Row {
            background = ripple(context, null, 0f)
            isClickable = true; isFocusable = true
            setOnClickListener { f(this) }
            return this
        }
    }

    fun row(ctx: Context, title: CharSequence, sub: CharSequence? = null, subAccent: Boolean = false): Row =
        Row(ctx).apply { this.title.text = title; setSub(sub, subAccent) }

    /** Filled accent pill button (>= 48dp tall). */
    fun primaryButton(ctx: Context, s: CharSequence, onClick: (View) -> Unit): TextView =
        text(ctx, s, 16f, R.color.db_on_accent, 600).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 52); minWidth = dp(ctx, 96)
            setPadding(dp(ctx, 24), dp(ctx, 12), dp(ctx, 24), dp(ctx, 12))
            background = ripple(ctx, round(ctx, color(ctx, R.color.db_accent), 26f), 26f)
            isClickable = true; isFocusable = true
            setOnClickListener(onClick)
        }

    /** Tonal pill button (accent text on db_accent_soft), >= 48dp tall. */
    fun tonalButton(ctx: Context, s: CharSequence, onClick: (View) -> Unit): TextView =
        text(ctx, s, 15f, R.color.db_accent_text, 600).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48); minWidth = dp(ctx, 88)
            setPadding(dp(ctx, 20), dp(ctx, 10), dp(ctx, 20), dp(ctx, 10))
            // 0.4 lane-C3:tonal (R2-M8): a lighter press than rippleColor's 0x22 keeps accent_text >= 4.5:1
            // pressed (4.60 light / 6.10 dark at 0x14; 0x22 was 4.29 light). Cards / rows keep 0x22.
            background = RippleDrawable(ColorStateList.valueOf(alpha(color(ctx, R.color.db_accent), 0x14)),
                round(ctx, color(ctx, R.color.db_accent_soft), 24f), round(ctx, 0xFFFFFFFF.toInt(), 24f))
            isClickable = true; isFocusable = true
            setOnClickListener(onClick)
        }

    /** Borderless text button (accent text), >= 48dp tall: "Undo", "Resume", dialog-like actions. */
    fun textButton(ctx: Context, s: CharSequence, onClick: (View) -> Unit): TextView =
        text(ctx, s, 15f, R.color.db_accent_text, 600).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48); minWidth = dp(ctx, 48)
            setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0)
            background = ripple(ctx, null, 24f)
            isClickable = true; isFocusable = true
            setOnClickListener(onClick)
        }

    /** 48dp icon button (unbounded ripple), tinted [colorId], with a TalkBack label. */
    fun iconButton(ctx: Context, res: Int, label: CharSequence, colorId: Int = R.color.db_text, onClick: (View) -> Unit): ImageView =
        ImageView(ctx).apply {
            setImageDrawable(icon(ctx, res, colorId))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = label
            background = ripple(ctx, null, -1f)
            isClickable = true; isFocusable = true
            minimumWidth = dp(ctx, 48); minimumHeight = dp(ctx, 48)
            tooltipText = label
            setOnClickListener(onClick)
        }

    /** Selectable chip (One UI style pill): selected = accent fill, else outlined. >= 48dp tall touch target. */
    fun chip(ctx: Context, s: CharSequence, selected: Boolean, onClick: (View) -> Unit): TextView =
        text(ctx, s, 14f, R.color.db_text, 500).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48)
            setPadding(dp(ctx, 16), 0, dp(ctx, 16), 0)
            isClickable = true; isFocusable = true
            setOnClickListener(onClick)
            setChipSelected(this, selected)
        }

    fun setChipSelected(chip: TextView, selected: Boolean) {
        val ctx = chip.context
        val pill = if (selected) round(ctx, color(ctx, R.color.db_accent), 18f)
        else round(ctx, color(ctx, R.color.db_surface), 18f, color(ctx, R.color.db_check_off), 1f)
        // HyperOS QA R-S2: setBackground adopts the InsetDrawable's padding (0 h), which wiped the chip's 16dp sides.
        val pl = chip.paddingLeft; val pt = chip.paddingTop; val pr = chip.paddingRight; val pb = chip.paddingBottom
        chip.background = ripple(ctx, inset(ctx, pill, 0, 6), 18f)
        chip.setPadding(pl, pt, pr, pb)
        chip.setTextColor(color(ctx, if (selected) R.color.db_on_accent else R.color.db_text))
        chip.isSelected = selected
        chip.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.isCheckable = true; info.isChecked = host.isSelected
            }
        }
    }

    /**
     * One UI bottom action bar (selection mode etc.): equal slots, icon above a 12sp label, 64dp tall + nav inset.
     * Each action: (icon, label, onClick). Returns the bar; call [setBottomBarActions] to change actions.
     */
    data class BarAction(val icon: Int, val label: CharSequence, val enabled: Boolean = true, val onClick: (View) -> Unit)

    fun bottomBar(ctx: Context): LinearLayout = hbox(ctx).apply {
        setBackgroundColor(color(ctx, R.color.db_bar_bg))
        setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
        gravity = Gravity.CENTER
        elevation = dpF(ctx, 0f)
    }

    fun setBottomBarActions(bar: LinearLayout, actions: List<BarAction>) {
        val ctx = bar.context
        bar.removeAllViews()
        val labels = ArrayList<TextView>()
        for (a in actions) {
            val slot = vbox(ctx).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 64)
                setPadding(dp(ctx, 2), dp(ctx, 6), dp(ctx, 2), dp(ctx, 6))
                background = ripple(ctx, null, 16f)
                isClickable = a.enabled; isFocusable = a.enabled; isEnabled = a.enabled
                alpha = if (a.enabled) 1f else 0.38f
                contentDescription = a.label
                setOnClickListener(a.onClick)
            }
            slot.addView(ImageView(ctx).apply {
                setImageDrawable(icon(ctx, a.icon, R.color.db_text))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, lp(dp(ctx, 24), dp(ctx, 24)))
            slot.addView(text(ctx, a.label, 12f, R.color.db_text, 500).apply {
                gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                labels.add(this)
            }, lp(MATCH, WRAP).margins(ctx, 0, 4, 0, 0))
            bar.addView(slot, lp(0, WRAP, 1f))
        }
        BarLabelFit.attachBar(bar, labels, 12f)   // 1.0 FXB (QE2b NIT-2): no mid-word breaks at font 2.0, one size per bar
    }

    // ------------------------------------------------------------------ window / a11y

    /** Draw behind the status + navigation bars (targetSdk 36 does this anyway on API 35+). Call before setContentView. */
    fun edgeToEdge(act: Activity) {
        // R1 M1: Window.getInsetsController() dereferences the decor view, which doesn't exist before setContentView;
        // touching decorView installs it, so this is safe to call first thing in onCreate.
        act.window.decorView
        act.window.setDecorFitsSystemWindows(false)
        val night = isNight(act)
        val c = act.window.insetsController
        if (c != null) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            c.setSystemBarsAppearance(if (night) 0 else mask, mask)
        }
    }

    /** Pads [v] by the system bars (+ cutout) on the chosen edges, keeping its own base padding. */
    fun padForInsets(v: View, top: Boolean = true, bottom: Boolean = true, sides: Boolean = true) {
        val l = v.paddingLeft; val t = v.paddingTop; val r = v.paddingRight; val b = v.paddingBottom
        v.setOnApplyWindowInsetsListener { view, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(l + if (sides) i.left else 0, t + if (top) i.top else 0, r + if (sides) i.right else 0, b + if (bottom) i.bottom else 0)
            insets
        }
        v.requestApplyInsets()
    }

    /** Custom TalkBack labels for click / long-click ("Edit alarm", "Select"). */
    fun a11yActions(v: View, click: CharSequence? = null, longClick: CharSequence? = null) {
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (click != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, click))
                if (longClick != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, longClick))
            }
        }
    }

    /** Hide decorative children from TalkBack (the parent carries the description). */
    fun quiet(vararg vs: View) { for (v in vs) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
}
