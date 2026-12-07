package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.ListMath
import com.lulabs.wakelu.clocks.ui.world.PickerRetry
import com.lulabs.wakelu.clocks.ui.world.PickerState

/*
 * Fix wave 2 (lane F5): the city picker shows the tab's error state + Retry when the city index fails to build or a
 * search throws, never "No results" (which would tell the user the city doesn't exist). ListMath.pickerState decides
 * what the list area shows; ListMath.pickerRetry what Retry does. Plus drift checks on CityPickerActivity.kt.
 */
object PickerCases {
    private const val PICKER = "app/src/main/java/com/lulabs/wakelu/clocks/ui/world/CityPickerActivity.kt"

    fun run() {
        fun st(ready: Boolean, failed: Boolean, q: String, threw: Boolean, hits: Int) = ListMath.pickerState(ready, failed, q, threw, hits)

        // failed build
        T.eq("picker failed build, typed query", st(false, true, "tokyo", false, 0), PickerState.FAILED)
        T.eq("picker failed build, empty query (no stale Recently added)", st(false, true, "", false, 0), PickerState.FAILED)
        T.eq("picker failed build retry = rebuild", ListMath.pickerRetry(indexReady = false), PickerRetry.REBUILD)
        // failed search (index fine)
        T.eq("picker failed search, typed query", st(true, false, "tokyo", true, 0), PickerState.FAILED)
        T.eq("picker failed popular/recents, empty query", st(true, false, "", true, 0), PickerState.FAILED)
        T.eq("picker failed search retry = re-run", ListMath.pickerRetry(indexReady = true), PickerRetry.RERUN)
        // success with zero hits = the only "No results"
        T.eq("picker empty success = no results", st(true, false, "zzqx", false, 0), PickerState.NO_RESULTS)
        T.eq("picker empty success zh query = no results", st(true, false, "火星", false, 0), PickerState.NO_RESULTS)
        // hits
        T.eq("picker hits = results", st(true, false, "tok", false, 3), PickerState.RESULTS)
        T.eq("picker one hit = results", st(true, false, "東京", false, 1), PickerState.RESULTS)
        T.eq("picker capped hits = results", st(true, false, "a", false, 120), PickerState.RESULTS)
        // empty query on a good index = Recently added + Popular
        T.eq("picker empty query = browse", st(true, false, "", false, 0), PickerState.BROWSE)
        T.eq("picker blank query = browse", st(true, false, "   ", false, 0), PickerState.BROWSE)
        // building (first open or after Retry) = progress row, whatever is typed
        T.eq("picker building = loading", st(false, false, "", false, 0), PickerState.LOADING)
        T.eq("picker building typed = loading", st(false, false, "tok", false, 0), PickerState.LOADING)

        // retry, then success: failed build -> Retry rebuilds -> progress row -> the typed query's results
        run {
            val q = "tok"
            val s1 = st(false, true, q, false, 0)
            val r = ListMath.pickerRetry(false)
            val s2 = st(false, false, q, false, 0)           // rebuilding: progress row
            val s3 = st(true, false, q, false, 4)            // built, query re-run
            T.eq("picker retry build then success: sequence", listOf(s1, r.name, s2, s3).map { it.toString() },
                listOf("FAILED", "REBUILD", "LOADING", "RESULTS"))
        }
        // retry after a build failure that fails again stays the error state, then a second retry succeeds
        T.eq("picker retry build fails twice then succeeds",
            listOf(st(false, true, "", false, 0), st(false, false, "", false, 0), st(false, true, "", false, 0),
                st(false, false, "", false, 0), st(true, false, "", false, 0)),
            listOf(PickerState.FAILED, PickerState.LOADING, PickerState.FAILED, PickerState.LOADING, PickerState.BROWSE))
        // failed search -> Retry re-runs on the same index -> results (or an honest "No results")
        T.eq("picker retry search then success",
            listOf(st(true, false, "osaka", true, 0), st(true, false, "osaka", false, 2)),
            listOf(PickerState.FAILED, PickerState.RESULTS))
        T.eq("picker retry search then honest no results",
            listOf(st(true, false, "qqzz", true, 0), st(true, false, "qqzz", false, 0)),
            listOf(PickerState.FAILED, PickerState.NO_RESULTS))
        // after a successful rebuild, Retry would re-run (the index is there)
        T.eq("picker retry after rebuild = re-run", ListMath.pickerRetry(true), PickerRetry.RERUN)

        // the review's bug, as a loop: NO_RESULTS never shows when the index failed or a search threw
        val queries = listOf("", " ", "tok", "zzqx", "東京", "Asia/Tokyo", "UTC+9", "x".repeat(64))
        val hitCounts = listOf(0, 1, 120)
        for (ready in listOf(false, true)) for (q in queries) for (h in hitCounts) {
            val tag = "ready=$ready q='${q.take(12)}'(${q.length}) hits=$h"
            T.eq("picker index failed is FAILED $tag", st(ready, true, q, false, h), PickerState.FAILED)
            T.check("picker search threw never NO_RESULTS $tag", st(ready, false, q, true, h) != PickerState.NO_RESULTS)
        }
        // and NO_RESULTS needs exactly: index ready, not failed, search ran, non-blank query, zero hits
        var noResults = 0
        var combos = 0
        for (ready in listOf(false, true)) for (failed in listOf(false, true)) for (threw in listOf(false, true))
            for (q in queries) for (h in hitCounts) {
                combos++
                if (st(ready, failed, q, threw, h) == PickerState.NO_RESULTS) {
                    noResults++
                    if (!(ready && !failed && !threw && q.isNotBlank() && h == 0)) T.check("picker NO_RESULTS only on an empty success ($ready $failed $threw '$q' $h)", false)
                }
            }
        T.eq("picker NO_RESULTS count over $combos combos", noResults, queries.count { it.isNotBlank() })

        // strings: the picker reuses the tab's error strings + a TalkBack name for Retry that starts with the visible word
        for (k in listOf("load_failed", "retry", "retry_a11y")) {
            T.check("res picker string $k EN + ZH", R.en.containsKey(R.PREFIX + k) && R.zh.containsKey(R.PREFIX + k))
        }
        T.eq("res EN retry_a11y", R.en[R.PREFIX + "retry_a11y"], "Retry loading cities")
        T.eq("res ZH retry_a11y", R.zh[R.PREFIX + "retry_a11y"], "重試載入城市")
        T.check("res retry_a11y keeps the visible label (EN)", R.en[R.PREFIX + "retry_a11y"]!!.startsWith(R.en[R.PREFIX + "retry"]!!))
        T.check("res retry_a11y keeps the visible label (ZH)", R.zh[R.PREFIX + "retry_a11y"]!!.startsWith(R.zh[R.PREFIX + "retry"]!!))

        // drift: the picker no longer fakes an empty index or turns a throw into "No results"
        val src = R.src(PICKER)
        T.check("drift picker has no fake empty index", !src.contains("CityIndex(emptyList())"))
        T.check("drift picker search throw is not emptyList()", !src.contains("catch (t: Throwable) { emptyList() }"))
        T.check("drift picker decides via ListMath.pickerState", src.contains("ListMath.pickerState("))
        T.check("drift picker Retry via ListMath.pickerRetry", src.contains("ListMath.pickerRetry("))
        T.check("drift picker shows load_failed + retry + retry_a11y",
            listOf("R.string.clocks_w_load_failed", "R.string.clocks_w_retry)", "R.string.clocks_w_retry_a11y").all { src.contains(it) })
        T.check("drift picker error message is a polite live region",
            Regex("clocks_w_load_failed[^\n]*\n[^\n]*\n\\s*accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE").containsMatchIn(src))
        T.check("drift picker NoResults only from PickerState.NO_RESULTS", Regex("Item\\.NoResults\\)").findAll(src).count() == 1 &&
            src.contains("PickerState.NO_RESULTS -> if (!same) adapter.items = listOf(Item.NoResults)"))
    }
}
