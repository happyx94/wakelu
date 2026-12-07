package com.lulabs.wakelu.ui.x02

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lulabs.wakelu.R
import com.lulabs.wakelu.quickadd.Draft
import com.lulabs.wakelu.quickadd.Parse
import com.lulabs.wakelu.quickadd.QuickAdd
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.util.Fmt
import java.time.ZoneId

/*
 * Quick add (0.2, lane U draft; SPEC_0.2.md §2). A View for the Alarm tab, under the header (Phase B adds it to
 * MainActivity's list header). Type → live preview, parsed by QuickAdd.parse on every change (pure, < 1 ms; 120 ms
 * debounce so fast typing doesn't flicker):
 *   field     [⌨ Type an alarm…            ×]
 *   Ok        "Weekdays · 6:45 AM · Gym" / "Rings in 20 h 39 min" (+ "Every 3 h until 7:00 AM", "Skips days off")
 *   Ask       "Morning or evening?" + one chip per choice; Save stays disabled until a chip is tapped (never guesses)
 *   Fail      one-line reason + "Open the editor" (keeps the typed text for the editor's label if Phase B wants it)
 *   buttons   [Edit details] [Save]
 * The panel never writes: onSave / onEdit hand the Draft to the host screen, which creates the alarm through the
 * normal tested path (and applies the days-off default when draft.skipDaysOff == null).
 */
class QuickAddPanel(ctx: Context) : LinearLayout(ctx) {
    var zone: ZoneId = ZoneId.systemDefault()
    /** Save the draft (Ok, or the tapped Ask choice). The host clears the panel after a successful save. */
    var onSave: ((Draft) -> Unit)? = null
    /** Open the full editor: with the draft (Edit details), or null + the typed text (Open the editor after a Fail). */
    var onEdit: ((Draft?, String) -> Unit)? = null
    /** Next ring the draft would make, days off applied (X02Host.previewRing on a draft Alarm); null = never rings. */
    var ringAt: ((Draft) -> Long?)? = null
    /** 0.4 lane-A2:timer - start a timer from a timer phrase ("timer 10 min", 「計時 10 分鐘」; lane E3's TimerPhrase).
     *  X02Main.panel wires it to Clocks.startTimer; null = "Start timer" stays disabled. The panel never starts anything
     *  by itself: an Ask (even with one reading) needs a chip tap, like the 0.2 alarm Ask. */
    var onTimer: ((lengthMs: Long, name: String) -> Unit)? = null
    private var timerResult: com.lulabs.wakelu.clocks.timer.TimerPhrase.Result? = null
    private var timerPicked: com.lulabs.wakelu.clocks.timer.TimerPhrase.Result.Ok? = null
    private var timerLabel = false
    // fix1 R2-N3: while the "Ends at …" line shows, it is re-rendered once per minute boundary: ONE postDelayed on this
    // view, removed when the line goes (clear, not a timer, a Problem / an Ask without a tapped chip) and on detach.
    private var timerEndsLen: Long? = null
    private var timerTickHooked = false
    private val timerTick = Runnable { timerTickNow() }

    /** fix1 R2-N3: refresh only the Ends line (not the chips, not the live-region title), then re-arm. */
    private fun timerTickNow() {
        val len = timerEndsLen ?: return
        val t = com.lulabs.wakelu.clocks.rt.QuickTimerUi.ends(context, len, System.currentTimeMillis(), zone)
        if (sub.text?.toString() != t) sub.text = t
        armTimerTick()
    }

    private fun armTimerTick() {
        removeCallbacks(timerTick)
        val len = timerEndsLen ?: return
        if (!timerTickHooked) {
            timerTickHooked = true
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { timerTickNow() }
                override fun onViewDetachedFromWindow(v: View) { this@QuickAddPanel.removeCallbacks(timerTick) }
            })
        }
        if (isAttachedToWindow) postDelayed(timerTick, com.lulabs.wakelu.clocks.rt.QuickTimerModel.tickDelay(System.currentTimeMillis(), len))
    }

    /** Timer mode of [render]: true = drawn here (the 0.2 alarm branches are skipped); false = not a timer phrase
     *  (the Save label is put back if timer mode had changed it). */
    private fun renderTimer(empty: Boolean): Boolean {
        val c = context
        val s = if (empty) null else com.lulabs.wakelu.clocks.rt.QuickTimerModel.shown(timerResult, timerPicked)
        if (s == null) {
            if (timerLabel) { saveBtn.text = c.getString(R.string.x02_qa_save); timerLabel = false }
            timerEndsLen = null
            removeCallbacks(timerTick)
            return false
        }
        val ui = com.lulabs.wakelu.clocks.rt.QuickTimerUi
        val now = System.currentTimeMillis()
        preview.visibility = View.VISIBLE
        chips.removeAllViews()
        chips.visibility = View.GONE
        extra.visibility = View.GONE
        failOpen.visibility = View.GONE
        sub.setTextColor(Ui.color(c, R.color.db_accent_text))
        when (s) {
            is com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown.Ready -> {
                title.text = ui.title(c, s.timer)
                sub.text = ui.ends(c, s.timer.lengthMs, now, zone)
                sub.visibility = View.VISIBLE
            }
            is com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown.Choose -> {
                val p = s.picked
                if (p != null) {
                    title.text = ui.title(c, p)
                    sub.text = ui.ends(c, p.lengthMs, now, zone)
                    sub.visibility = View.VISIBLE
                } else {
                    title.text = ui.askTitle(c, s.choices.size)
                    sub.visibility = View.GONE
                }
                val labels = s.choices.map { ui.duration(c, it.lengthMs) }
                chips.visibility = View.VISIBLE
                // short readings ("10 min · 10 h · 10 s") side by side; longer ones ("1 min 30 s") or large fonts stack
                chips.orientation = if (labels.all { it.length <= 6 } && resources.configuration.fontScale <= 1.15f) HORIZONTAL else VERTICAL
                chips.gravity = Gravity.START
                for ((k, ch) in s.choices.withIndex()) {
                    val chip = Ui.chip(c, labels[k], ch == p) { timerPicked = ch; render() }
                    chips.addView(chip, lp(WRAP, WRAP).margins(c, 0, 0, 8, 0))
                }
            }
            is com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown.Problem -> {
                title.text = ui.fail(c, s.reason)
                sub.visibility = View.GONE
            }
        }
        val ready = com.lulabs.wakelu.clocks.rt.QuickTimerModel.startable(s) != null && onTimer != null
        saveBtn.text = c.getString(R.string.clocks_a2_qa_start)
        timerLabel = true
        saveBtn.isEnabled = ready
        saveBtn.alpha = if (ready) 1f else DISABLED_ALPHA
        saveBtn.visibility = if (s is com.lulabs.wakelu.clocks.rt.QuickTimerModel.Shown.Problem) View.GONE else View.VISIBLE
        editBtn.visibility = View.GONE
        timerEndsLen = com.lulabs.wakelu.clocks.rt.QuickTimerModel.endsLength(s)   // fix1 R2-N3: non-null exactly when sub shows an Ends line
        armTimerTick()
        return true
    }

    val field: EditText
    private val clearBtn: ImageView
    private val preview: LinearLayout = Ui.vbox(ctx)
    private val title: TextView = Ui.text(ctx, null, 17f, R.color.db_text, 500)
    private val sub: TextView = Ui.text(ctx, null, 14f, R.color.db_accent_text, 400)
    private val extra: TextView = Ui.text(ctx, null, 14f, R.color.db_text_2, 400)
    private val chips: LinearLayout = Ui.hbox(ctx)
    private val failOpen: TextView
    private val editBtn: TextView
    private val saveBtn: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var result: Parse = Parse.Fail(com.lulabs.wakelu.quickadd.FailReason.EMPTY)
    private var picked: Draft? = null
    private val reparse = Runnable { parseNow() }

    init {
        orientation = VERTICAL
        val box = Ui.hbox(ctx)
        box.background = Ui.round(ctx, Ui.color(ctx, R.color.db_surface), 26f)
        box.minimumHeight = dp(ctx, 52)
        box.setPadding(dp(ctx, 16), 0, dp(ctx, 4), 0)
        val kb = ImageView(ctx).apply { setImageDrawable(Ui.icon(ctx, R.drawable.x02_ic_keyboard, R.color.db_text_2)); Ui.quiet(this) }
        box.addView(kb, lp(dp(ctx, 24), dp(ctx, 24)).margins(ctx, 0, 0, 12, 0))
        field = X02Ui.field(ctx, ctx.getString(R.string.x02_qa_hint), "", QuickAdd.MAX_LEN).apply {
            background = null
            setPadding(0, dp(ctx, 12), 0, dp(ctx, 12))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { trySave(); true } else false }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { handler.removeCallbacks(reparse); handler.postDelayed(reparse, 120) }
            })
        }
        box.addView(field, lp(0, WRAP, 1f))
        clearBtn = Ui.iconButton(ctx, R.drawable.ic_ui_close, ctx.getString(R.string.x02_qa_clear), R.color.db_text_2) { clear() }
        box.addView(clearBtn, lp(dp(ctx, 48), dp(ctx, 48)))
        addView(box, lp(MATCH, WRAP))

        preview.background = Ui.cardBg(ctx)
        preview.setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 16), dp(ctx, 12))
        title.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        preview.addView(title, lp(MATCH, WRAP))
        preview.addView(sub, lp(MATCH, WRAP).margins(ctx, 0, 2, 0, 0))
        preview.addView(extra, lp(MATCH, WRAP).margins(ctx, 0, 2, 0, 0))
        chips.setPadding(0, dp(ctx, 4), 0, 0)
        preview.addView(chips, lp(MATCH, WRAP))
        failOpen = Ui.textButton(ctx, ctx.getString(R.string.x02_qa_open_editor)) { onEdit?.invoke(null, field.text.toString()) }
        preview.addView(failOpen, lp(WRAP, WRAP).margins(ctx, -12, 0, 0, 0))
        val buttons = Ui.hbox(ctx)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        editBtn = Ui.tonalButton(ctx, ctx.getString(R.string.x02_qa_edit)) { current()?.let { d -> onEdit?.invoke(d, field.text.toString()) } }
        saveBtn = Ui.primaryButton(ctx, ctx.getString(R.string.x02_qa_save)) { trySave() }
        buttons.addView(editBtn, lp(WRAP, WRAP).margins(ctx, 0, 0, 8, 0))
        buttons.addView(saveBtn, lp(WRAP, WRAP))
        preview.addView(buttons, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
        addView(preview, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
        render()
    }

    fun clear() { field.setText(""); picked = null; parseNow() }
    /** HyperOS N-R3: the host hides the panel (selection mode): drop focus and close the keyboard; the text stays. */
    fun closeKeyboard() {
        if (!field.hasFocus()) return
        field.clearFocus()
        try {
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(field.windowToken, 0)
        } catch (t: Throwable) { }
    }
    /** Lane A (0.2 wiring): prefill from a wakelu://add?text=… link (the owner still reviews and taps Save). */
    fun setText(text: String) { field.setText(text); field.setSelection(field.text.length); picked = null; parseNow() }

    /** The draft Save would save: the Ok draft, or the tapped Ask choice; null otherwise. */
    fun current(): Draft? = when (val r = result) {
        is Parse.Ok -> r.draft
        is Parse.Ask -> picked
        else -> null
    }

    private fun parseNow() {
        val text = field.text?.toString().orEmpty()
        // 0.4 lane-A2:parse - timer phrases first (lane E3); null = not a timer: the 0.2 alarm parse below runs unchanged.
        val tr = com.lulabs.wakelu.clocks.rt.QuickTimerModel.parse(text)
        timerPicked = com.lulabs.wakelu.clocks.rt.QuickTimerModel.keepPick(timerResult, tr, timerPicked)
        timerResult = tr
        if (tr != null) { result = Parse.Fail(com.lulabs.wakelu.quickadd.FailReason.EMPTY); picked = null; render(); return }
        val r = try { QuickAdd.parse(text, System.currentTimeMillis(), zone, Fmt.is24(context)) }
        catch (t: Throwable) { Parse.Fail(com.lulabs.wakelu.quickadd.FailReason.NO_TIME) }
        if (r != result) picked = null
        result = r
        render()
    }

    private fun trySave() {
        // 0.4 lane-A2:start - a parse still pending (Done within the 120 ms debounce) runs now, so the text on screen
        // decides, never the previous text. Timer mode: "Start timer" (Ok, or the tapped chip), never the alarm path.
        if (handler.hasCallbacks(reparse)) { handler.removeCallbacks(reparse); parseNow() }
        if (timerResult != null) {
            val tm = com.lulabs.wakelu.clocks.rt.QuickTimerModel.startable(com.lulabs.wakelu.clocks.rt.QuickTimerModel.shown(timerResult, timerPicked)) ?: return
            val go = onTimer ?: return
            Haptics.confirm(saveBtn)
            go(tm.lengthMs, tm.name)
            return
        }
        val d = current() ?: return
        Haptics.confirm(saveBtn)
        onSave?.invoke(d)
    }

    private fun render() {
        val c = context
        val empty = field.text.isNullOrEmpty()
        clearBtn.visibility = if (empty) View.GONE else View.VISIBLE
        if (renderTimer(empty)) return   // 0.4 lane-A2:render - a timer phrase is drawn by renderTimer
        val r = result
        val failText = (r as? Parse.Fail)?.let { QuickAddText.fail(c, it.reason) }
        preview.visibility = if (empty || (r is Parse.Fail && failText == null)) View.GONE else View.VISIBLE
        chips.removeAllViews()
        chips.visibility = View.GONE
        extra.visibility = View.GONE
        failOpen.visibility = View.GONE
        sub.visibility = View.VISIBLE
        sub.setTextColor(Ui.color(c, R.color.db_accent_text))
        when (r) {
            is Parse.Ok -> showDraft(r.draft)
            is Parse.Ask -> {
                val p = picked
                if (p != null) showDraft(p) else {
                    title.text = QuickAddText.ask(c, r.kind)
                    sub.visibility = View.GONE
                }
                chips.visibility = View.VISIBLE
                // Day + time choices (PAST) can be long: stack them; AM / PM and noon / midnight sit side by side.
                chips.orientation = if (r.kind == com.lulabs.wakelu.quickadd.AskKind.PAST) VERTICAL else HORIZONTAL
                chips.gravity = Gravity.START
                for (d in r.choices) {
                    val chip = Ui.chip(c, QuickAddText.choice(c, d, r.kind, zone), d == p) { picked = d; render() }
                    chips.addView(chip, lp(WRAP, WRAP).margins(c, 0, 0, 8, 0))
                }
            }
            is Parse.Fail -> {
                title.text = failText ?: ""
                sub.visibility = View.GONE
                failOpen.visibility = View.VISIBLE
            }
        }
        val d = current()
        saveBtn.isEnabled = d != null
        saveBtn.alpha = if (d != null) 1f else DISABLED_ALPHA
        editBtn.visibility = if (r is Parse.Fail) View.GONE else View.VISIBLE
        editBtn.isEnabled = d != null
        editBtn.alpha = if (d != null) 1f else DISABLED_ALPHA
        saveBtn.visibility = if (r is Parse.Fail) View.GONE else View.VISIBLE
    }

    private fun showDraft(d: Draft) {
        val c = context
        val at = try { ringAt?.invoke(d) } catch (t: Throwable) { null }
        title.text = QuickAddText.title(c, d, at, zone)
        sub.text = if (ringAt == null) null else QuickAddText.ringsIn(c, at, System.currentTimeMillis())
        sub.visibility = if (ringAt == null) View.GONE else View.VISIBLE
        val ex = QuickAddText.extras(c, d)
        extra.text = ex.joinToString("\n")
        extra.visibility = if (ex.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onDetachedFromWindow() { handler.removeCallbacks(reparse); super.onDetachedFromWindow() }

    private companion object {
        /** Disabled buttons: the 0.1 kit has no disabled style; 0.38 matches Android's disabled emphasis. The text
         *  contrast of a disabled control is exempt from WCAG 1.4.3 (it is "part of an inactive UI component"). */
        const val DISABLED_ALPHA = 0.38f
    }
}
