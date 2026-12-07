package com.lulabs.wakelu.clocks.ui.world

/*
 * Wakelu 0.4 lane U2: pure list helpers for the World clock rows (undo re-insert, drag-drop target, recent picks).
 * PURE KOTLIN. Keys are E2's city keys ("tz:Asia/Tokyo", "c:san-diego"), kept exactly as given.
 */
object ListMath {

    /**
     * Undo of a removal: put each removed key back at its old index into the CURRENT list (which may have changed
     * since: another add/remove from a widget or Link). Keys already present are skipped; indices are applied in
     * ascending order and clamped to the list end; the result never exceeds [max] (later re-inserts are dropped).
     */
    fun reinsert(current: List<String>, removed: List<Pair<String, Int>>, max: Int): List<String> {
        val out = ArrayList(current)
        for ((key, idx) in removed.sortedBy { it.second }) {
            if (key in out) continue
            if (out.size >= max) break
            out.add(idx.coerceIn(0, out.size), key)
        }
        return out
    }

    /** Where a dragged row lands: the number of OTHER rows whose resting centre lies above the dragged row's centre. */
    fun dropIndex(restingCentres: List<Int>, from: Int, draggedCentre: Int): Int {
        var n = 0
        for (i in restingCentres.indices) if (i != from && restingCentres[i] < draggedCentre) n++
        return n
    }

    /** [list] with the item at [from] moved to [to] (both clamped). */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (list.isEmpty()) return list
        val f = from.coerceIn(0, list.size - 1)
        val out = ArrayList(list)
        val x = out.removeAt(f)
        out.add(to.coerceIn(0, out.size), x)
        return out
    }

    /** The removed (key, index) pairs for removing [keys] from [list] (indices in the list before the removal). */
    fun removal(list: List<String>, keys: Collection<String>): List<Pair<String, Int>> =
        list.withIndex().filter { it.value in keys }.map { Pair(it.value, it.index) }

    /** Recent picks: [key] first, no duplicates, at most [max]. */
    fun pushRecent(recent: List<String>, key: String, max: Int): List<String> =
        (listOf(key) + recent.filter { it != key && it.isNotEmpty() }).take(max)

    /** Serialised recent list (keys contain no newline). */
    fun encode(keys: List<String>): String = keys.filter { it.isNotEmpty() && '\n' !in it }.joinToString("\n")
    fun decode(s: String?): List<String> = s?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    /**
     * The stored [keys] split into (shown, hidden): hidden = keys this phone's catalogue can't [resolves] (e.g. a city
     * from a newer Wakelu's catalogue in a restored backup). Stored order is kept in both lists; a key stored twice
     * counts once (its first slot), so a row view is never added twice.
     */
    fun split(keys: List<String>, resolves: (String) -> Boolean): Pair<List<String>, List<String>> {
        val seen = HashSet<String>()
        val shown = ArrayList<String>(keys.size)
        val hidden = ArrayList<String>()
        for (k in keys) {
            if (!seen.add(k)) continue
            if (resolves(k)) shown += k else hidden += k
        }
        return Pair(shown, hidden)
    }

    /**
     * What the World tab's list area shows (R2-S11). A failed city index is its own state (never "No cities yet"),
     * and the empty state never covers a non-empty saved list: saved keys that can't be shown leave only the footer.
     */
    fun state(indexReady: Boolean, indexFailed: Boolean, shown: Int, hidden: Int): WorldListState = when {
        indexFailed -> WorldListState.FAILED
        !indexReady -> WorldListState.LOADING
        shown > 0 -> WorldListState.LIST
        hidden > 0 -> WorldListState.HIDDEN_ONLY
        else -> WorldListState.EMPTY
    }

    /** The quiet "N cities can't be shown on this phone · Remove" footer: only over a resolved list, never in select mode. */
    fun showHiddenFooter(state: WorldListState, hidden: Int, editMode: Boolean): Boolean =
        hidden > 0 && !editMode && (state == WorldListState.LIST || state == WorldListState.HIDDEN_ONLY)

    /**
     * What the city picker's list area shows (fix wave 2). A failed index build or a search that threw is the error
     * state with Retry, for every query (typing doesn't leave it, and an empty query shows no stale "Recently added");
     * "No results" is only a search that ran fine and found nothing. [hits] counts the results of a non-blank query.
     */
    fun pickerState(indexReady: Boolean, indexFailed: Boolean, query: String, searchFailed: Boolean, hits: Int): PickerState = when {
        indexFailed -> PickerState.FAILED
        !indexReady -> PickerState.LOADING
        searchFailed -> PickerState.FAILED
        query.isBlank() -> PickerState.BROWSE
        hits > 0 -> PickerState.RESULTS
        else -> PickerState.NO_RESULTS
    }

    /** What the picker's Retry does: rebuild the city index when there is none, else run the current query again. */
    fun pickerRetry(indexReady: Boolean): PickerRetry = if (indexReady) PickerRetry.RERUN else PickerRetry.REBUILD
}

/** The World tab's list area: loading row, index error + Retry, empty state, city rows, or only hidden keys. */
enum class WorldListState { LOADING, FAILED, EMPTY, LIST, HIDDEN_ONLY }

/** The city picker's list area: loading row, error + Retry, Recently added + Popular, results, or "No results". */
enum class PickerState { LOADING, FAILED, BROWSE, RESULTS, NO_RESULTS }

/** The picker's Retry: build the index again (progress row, then the query), or re-run the query on the index. */
enum class PickerRetry { REBUILD, RERUN }

/**
 * 1.0 FXA (P2-S2; also QC-HyperOS's NIT): the World tab's empty state stacked the expanded header (39 % of the screen),
 * a 120 dp globe, title, body, "+ Add city" and the quick-add chips, so the tab bar cut the button (360x640 emulator)
 * or the first chip row (HyperOS). PURE: WorldClockActivity measures the laid-out state once and asks [EmptyFit.plan].
 * Order, first that keeps the target (the first chip row's bottom, else the button's) above the bars:
 *   globe 120 / 72 / none with the header open; no globe + tighter spacing ([EmptyPlan.tight]) with the header open;
 *   no globe + tight + the header collapsed (the home clock shrinks into the toolbar); else that anyway (fits = false).
 */
data class EmptyPlan(val artDp: Int, val tight: Boolean, val collapse: Boolean, val fits: Boolean)

object EmptyFit {
    val ART_DP = intArrayOf(120, 72, 0)

    /** dp the tight spacing saves: box top 24 -> 8, title top 16 -> 0 (no globe), button top 20 -> 12, chips header top 28 -> 12. */
    const val TIGHT_SAVES_DP = 16 + 16 + 8 + 16

    /**
     * px: [roomOpen] = from the empty state's top to the top of the bottom bars at scrollY 0, minus the 8 dp gap;
     * [collapseRange] = how much higher it sits once the header is collapsed (0 = can't collapse); [needNoArt] = from
     * the empty state's top to the target's bottom without the globe, normal spacing; [artPx] = globe dp -> px it
     * takes; [tightSavePx] = [TIGHT_SAVES_DP] in px.
     */
    fun plan(roomOpen: Int, collapseRange: Int, needNoArt: Int, tightSavePx: Int, artPx: (Int) -> Int): EmptyPlan {
        for (a in ART_DP) if (needNoArt + artPx(a) <= roomOpen) return EmptyPlan(a, false, false, true)
        val tight = needNoArt - tightSavePx
        if (tight <= roomOpen) return EmptyPlan(0, true, false, true)
        if (collapseRange > 0) return EmptyPlan(0, true, true, tight <= roomOpen + collapseRange)
        return EmptyPlan(0, true, false, false)
    }
}
