package com.lulabs.wakelu.ui.x02

import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView

/*
 * 0.3.0 fix lane FX1 (emulator QA vc16 FIND-1; App2Test group "fx1-fit"): the deep-link confirm card fits the screen.
 * Before FX1 the card was one plain column (headline, one "Also:" line per merged request, note, body, "Asked at",
 * buttons) with no scrolling: with about 7 or more requests (17 tested) the note, Allow and Don't allow were below the
 * screen edge (only Back = Don't allow was left). Now the card has three parts:
 *  - the request list (the headline + the "Also:" lines) in its own ScrollView,
 *  - the info (the note "A new request was added — …" / "An earlier request expired — …", the body "Nothing changes
 *    unless you allow it." / the red silence warning, "Asked at") in a second ScrollView, pinned under the list,
 *  - the buttons, pinned at the bottom: always measured whole, never inside a ScrollView.
 * [CardFit.split] (pure) shares the height left after the buttons: everything fits → both parts at their natural
 * height (the card looks exactly as before: ≤ 6 requests at font 1.0 on the QA phone); else the info keeps its whole
 * height when it can (the note and the warning are what the user must read before Allow) while the list keeps at least its
 * headline (or half the room, whichever is less), and each part that is cut scrolls, with a fading edge and a scrollbar
 * that stays visible. [ConfirmCardColumn] applies it in onMeasure from the height the window really has (the root pads
 * for the system bars), so font scale, a 360 dp phone and landscape are all the same rule.
 */
object CardFit {
    /** [list] / [info] = the heights the two scrolling parts get (px); [listScrolls] / [infoScrolls] = that part is cut
     *  (shorter than its content) and scrolls. */
    data class Split(val list: Int, val info: Int, val listScrolls: Boolean, val infoScrolls: Boolean)

    /** [avail] = the height the two parts may use together (the card's height cap minus its padding, the buttons and
     *  the gaps), [list] / [info] = their natural (whole) heights, [minList] = what the list keeps when both can't fit
     *  (the headline's height), all px; negatives count as 0.
     *  - list + info ≤ avail → both whole, nothing scrolls;
     *  - else the list keeps min(list, minList, avail / 2), the info gets the rest up to its whole height, and the list
     *    takes whatever the info leaves. list + info never exceeds avail (so the buttons always fit under them). */
    fun split(avail: Int, list: Int, info: Int, minList: Int): Split {
        val a = Math.max(0, avail)
        val l = Math.max(0, list)
        val i = Math.max(0, info)
        if (l + i <= a) return Split(l, i, false, false)
        val keep = minOf(l, Math.max(0, minList), a / 2)
        val infoH = minOf(i, a - keep)
        val listH = minOf(l, a - infoH)
        return Split(listH, infoH, listH < l, infoH < i)
    }
}

/** FX1: the confirm card's column (vertical): [listScroll], [infoScroll] and [buttons] — its three children, in that
 *  order — sized by [CardFit.split] on every measure. [head] = the headline view inside [listScroll] (its height is the
 *  list's minimum). The card's height cap is the measure spec it gets (the root FrameLayout: the window minus the
 *  system-bar padding and the card's margins); UNSPECIFIED = no cap (nothing scrolls). */
class ConfirmCardColumn(ctx: Context) : LinearLayout(ctx) {
    var listScroll: ScrollView? = null
    var infoScroll: ScrollView? = null
    var buttons: android.view.View? = null
    var head: android.view.View? = null

    init { orientation = VERTICAL }

    private fun vMargins(v: android.view.View): Int =
        (v.layoutParams as? MarginLayoutParams)?.let { it.topMargin + it.bottomMargin } ?: 0

    private fun widthFor(v: android.view.View, innerW: Int): Int {
        val m = (v.layoutParams as? MarginLayoutParams)?.let { it.leftMargin + it.rightMargin } ?: 0
        return MeasureSpec.makeMeasureSpec(Math.max(0, innerW - m), MeasureSpec.EXACTLY)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val ls = listScroll; val inf = infoScroll; val b = buttons
        if (ls == null || inf == null || b == null) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        val unspecified = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
        val cap = if (unspecified) Int.MAX_VALUE / 4 else MeasureSpec.getSize(heightMeasureSpec)
        val innerW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        // natural heights: a ScrollView measured with no height limit is as tall as its content (+ its padding)
        b.measure(widthFor(b, innerW), free)
        ls.measure(widthFor(ls, innerW), free)
        inf.measure(widthFor(inf, innerW), free)
        val fixed = paddingTop + paddingBottom + b.measuredHeight + vMargins(b) + vMargins(ls) + vMargins(inf)
        val headH = head?.measuredHeight ?: 0
        val s = CardFit.split(cap - fixed, ls.measuredHeight, inf.measuredHeight, headH + ls.paddingTop + ls.paddingBottom)
        (ls.layoutParams as LayoutParams).height = s.list
        (inf.layoutParams as LayoutParams).height = s.info
        // a part that is cut keeps its scrollbar on screen (a cue that there is more), like the fading edge
        if (ls.isScrollbarFadingEnabled == s.listScrolls) ls.isScrollbarFadingEnabled = !s.listScrolls
        if (inf.isScrollbarFadingEnabled == s.infoScrolls) inf.isScrollbarFadingEnabled = !s.infoScrolls
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
