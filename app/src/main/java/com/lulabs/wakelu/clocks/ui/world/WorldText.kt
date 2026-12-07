package com.lulabs.wakelu.clocks.ui.world

import com.lulabs.wakelu.clocks.world.DstOutlook
import com.lulabs.wakelu.clocks.world.Steps
import com.lulabs.wakelu.clocks.world.Transition
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/*
 * Wakelu 0.4 lane U2: the World clock's words (offset vs home, day marker, DST notes, converter label, TalkBack row
 * text) in EN + Traditional Chinese (Taiwan). PURE KOTLIN (java.time only; no android.*): the phrase templates come
 * from the string resources (strings_clocks_u2.xml in res/values and res/values-zh-rTW, names "clocks_w_<key>") through
 * [Phrases]: on the phone
 * WorldStrings.phrases(ctx) reads them with getString, the JVM tests parse the same XML files. Dates and times are
 * formatted by the caller (the phone: the locale's best pattern + the system 12/24 h setting) and passed in as lambdas.
 */

/**
 * The phrase templates (key = resource name without "clocks_w_"), formatted with java.util.Formatter in [locale].
 *
 * [strict] = the JVM tests: a key missing from [t] throws IllegalStateException and a template that doesn't fit its
 * arguments throws the Formatter's exception. Not strict = the phone (the default; QA04b-1: a missing key crashed the
 * World tab on open): nothing here throws. A key missing from [t] is asked of [fallback] (the phone resolves the same
 * clocks_w_ resource by name, so the text stays in the UI language with its own placeholders) and [report]ed (the phone
 * logs it once per key); with no template at all, [get] gives "" and [f] its arguments joined with ", " (the values
 * are still shown / spoken). A template whose placeholders don't fit the arguments is reported and gets the same
 * joined-arguments text instead of a crash.
 */
class Phrases(
    private val t: Map<String, String>,
    val locale: Locale,
    val strict: Boolean = false,
    private val fallback: (String) -> String? = { null },
    private val report: (String, String) -> Unit = { _, _ -> },
) {
    fun get(key: String): String = template(key) ?: ""

    fun f(key: String, vararg args: Any): String {
        val tpl = template(key) ?: return args.joinToString(", ")
        if (strict) return String.format(locale, tpl, *args)
        return try {
            String.format(locale, tpl, *args)
        } catch (e: RuntimeException) {   // java.util.IllegalFormatException and friends
            report(key, "template doesn't fit ${args.size} argument(s): ${e.javaClass.simpleName}")
            args.joinToString(", ")
        }
    }

    fun has(key: String): Boolean = t.containsKey(key)

    /** The template for [key]; null only when not strict and nothing could supply one (reported). */
    private fun template(key: String): String? {
        t[key]?.let { return it }
        if (strict) throw IllegalStateException("missing phrase clocks_w_$key")
        val fb = try { fallback(key) } catch (e: RuntimeException) { null }
        report(key, if (fb != null) "not in the phrase map, resolved by name" else "missing (no such string)")
        return fb
    }

    companion object {
        /**
         * Every template the UI uses, pure code and Activities alike (the JVM source scan PhraseScanCases checks every
         * Phrases call's key is here, in WorldStrings.IDS and in both XML files with fitting placeholders).
         */
        val KEYS: List<String> = listOf(
            "off_same", "off_ahead_h", "off_ahead_hm", "off_ahead_m", "off_behind_h", "off_behind_hm", "off_behind_m",
            "sp_same", "sp_hours_one", "sp_hours_other", "sp_minutes_one", "sp_minutes_other", "sp_join_hm",
            "sp_ahead", "sp_behind",
            "day_m2", "day_m1", "day_0", "day_p1", "day_p2", "sday_m2", "sday_m1", "sday_0", "sday_p1", "sday_p2",
            "amt_h", "amt_m", "amt_hm",
            "dst_fwd", "dst_back", "dst_then", "dst_then_same", "dst_same_here", "home_first", "home_first_same",
            "home_fwd", "home_back",
            "sp_place", "sp_time_day", "sp_row", "sp_note",
            "conv_hint", "conv_at", "rel_in", "rel_ago", "rel_soon", "rel_just",
            "alarm_overlap", "alarm_label",
            "hidden_one", "hidden_other",
            // used by the Activities (QA04b-1: they were missing here and from WorldStrings.IDS -> crash on open)
            "sp_home", "sp_added", "alarm_your_time",
        )
    }
}

object WorldText {
    const val SEP = " · "
    private const val DAY_MS = 86_400_000L

    /** "+15 h", "−8 h", "+5 h 30 min", "+15 min", "Same time" / 「快 15 小時」「慢 8 小時」「快 5 小時 30 分」「時間相同」. */
    fun offsetShort(p: Phrases, offsetMin: Int): String {
        if (offsetMin == 0) return p.get("off_same")
        val dir = if (offsetMin > 0) "ahead" else "behind"
        val abs = Math.abs(offsetMin)
        val h = abs / 60
        val m = abs % 60
        return when {
            m == 0 -> p.f("off_${dir}_h", h)
            h == 0 -> p.f("off_${dir}_m", m)
            else -> p.f("off_${dir}_hm", h, m)
        }
    }

    /** "17 hours ahead", "1 hour behind", "5 hours 30 minutes ahead", "same time as here" / 「快 5 小時 30 分鐘」. */
    fun offsetSpoken(p: Phrases, offsetMin: Int): String {
        if (offsetMin == 0) return p.get("sp_same")
        val abs = Math.abs(offsetMin)
        val h = abs / 60
        val m = abs % 60
        val hp = if (h > 0) plural(p, "sp_hours", h) else null
        val mp = if (m > 0) plural(p, "sp_minutes", m) else null
        val amount = if (hp != null && mp != null) p.f("sp_join_hm", hp, mp) else (hp ?: mp!!)
        return p.f(if (offsetMin > 0) "sp_ahead" else "sp_behind", amount)
    }

    private fun plural(p: Phrases, base: String, n: Int): String = p.f(if (n == 1) "${base}_one" else "${base}_other", n)

    /** Day vs home: "Yesterday"/"Today"/"Tomorrow"/"In 2 days"/"2 days ago" (spoken = the lower-case sentence forms). */
    fun dayWord(p: Phrases, dayDelta: Int, spoken: Boolean = false): String {
        val d = dayDelta.coerceIn(-2, 2)
        val k = when (d) { -2 -> "m2"; -1 -> "m1"; 0 -> "0"; 1 -> "p1"; else -> "p2" }
        return p.get((if (spoken) "sday_" else "day_") + k)
    }

    /** A clock change / duration: "1 h", "30 min", "1 h 30 min" / 「1 小時」「30 分鐘」. Sign ignored. */
    fun amountSec(p: Phrases, sec: Int): String = amountMin(p, (Math.abs(sec) / 60).toLong())

    fun amountMin(p: Phrases, minutes: Long): String {
        val abs = Math.abs(minutes)
        val h = abs / 60
        val m = abs % 60
        return when {
            h == 0L -> p.f("amt_m", m)
            m == 0L -> p.f("amt_h", h)
            else -> p.f("amt_hm", h, m)
        }
    }

    /** Info line under a city: "Japan · Tomorrow · +17 h" (empty parts skipped). */
    fun rowInfo(p: Phrases, country: String, dayDelta: Int, offsetMin: Int): String =
        listOf(country, dayWord(p, dayDelta), offsetShort(p, offsetMin)).filter { it.isNotEmpty() }.joinToString(SEP)

    /**
     * The DST note of one city row (null = nothing within the window), from E2's [o] (WorldMath.row(...).outlook) and
     * the home zone's own next change [homeNext] (WorldMath.nextTransition(home, now)):
     *  - the city and home both shift by the same amount within 24 h of each other (LA vs New York, Nov 1):
     *    "Clocks go back 1 h on Sun, Nov 1 · same as here";
     *  - the city changes first: "Clocks go forward 1 h on Sun, Oct 4 · then +18 h" (the offset vs home after it);
     *  - home changes first: "From Sun, Nov 1: +17 h" (date = home's date of the change).
     * The verb comes from the sign of the change (a permanent offset change reads the same way). [dateFmt] formats a
     * local date ("Sun, Nov 1" / 「11月1日(週日)」).
     */
    fun cityNote(p: Phrases, o: DstOutlook, homeNext: Transition?, dateFmt: (LocalDate) -> String): String? {
        val c = o.city
        if (c != null && homeNext != null && homeNext.deltaSec == c.deltaSec &&
            Math.abs(homeNext.atEpochMs - c.atEpochMs) <= DAY_MS) {
            return p.f("dst_same_here", shiftPhrase(p, c, dateFmt))
        }
        val h = o.home
        if (h != null && (c == null || h.atEpochMs < c.atEpochMs)) {
            val after = o.offsetVsHomeAfterMin
            if (o.changeAtEpochMs != h.atEpochMs || after == null) return null
            val d = dateFmt(h.localDateAfter)
            return if (after == 0) p.f("home_first_same", d) else p.f("home_first", d, offsetShort(p, after))
        }
        if (c == null) return null
        val base = shiftPhrase(p, c, dateFmt)
        val after = o.offsetVsHomeAfterMin
        if (o.changeAtEpochMs != c.atEpochMs || after == null) return if (h != null && h.atEpochMs == c.atEpochMs) p.f("dst_same_here", base) else base
        return if (after == 0) p.f("dst_then_same", base) else p.f("dst_then", base, offsetShort(p, after))
    }

    private fun shiftPhrase(p: Phrases, t: Transition, dateFmt: (LocalDate) -> String): String =
        p.f(if (t.deltaSec > 0) "dst_fwd" else "dst_back", amountSec(p, t.deltaSec), dateFmt(t.localDateAfter))

    /** Home's own next change (header note): "Clocks here go back 1 h on Sun, Nov 1" / 「本地時間 11月1日(週日) 調回 1 小時」. */
    fun homeNote(p: Phrases, t: Transition?, dateFmt: (LocalDate) -> String): String? {
        if (t == null || t.deltaSec == 0) return null
        return p.f(if (t.deltaSec > 0) "home_fwd" else "home_back", amountSec(p, t.deltaSec), dateFmt(t.localDateAfter))
    }

    /** TalkBack row: "Tokyo, Japan, 3:12 PM tomorrow, 17 hours ahead[. <note>]" / 「東京,日本,明天 下午3:12,快 17 小時」. */
    fun spokenRow(p: Phrases, name: String, country: String, timeText: String, dayDelta: Int, offsetMin: Int, note: String?): String {
        val place = if (country.isEmpty() || country == name) name else p.f("sp_place", name, country)
        val timeDay = p.f("sp_time_day", timeText, dayWord(p, dayDelta, spoken = true))
        val s = p.f("sp_row", place, timeDay, offsetSpoken(p, offsetMin))
        return if (note.isNullOrEmpty()) s else p.f("sp_note", s, note)
    }

    /** "in 15 h 53 min" / "2 h ago" / "in under a minute" (floored to whole minutes) / 「15 小時 53 分鐘後」. */
    fun relative(p: Phrases, deltaMs: Long): String {
        val mins = Math.abs(deltaMs) / 60_000L
        if (mins == 0L) return p.get(if (deltaMs >= 0) "rel_soon" else "rel_just")
        return p.f(if (deltaMs > 0) "rel_in" else "rel_ago", amountMin(p, mins))
    }

    /** Converter label: "Now · drag to compare times" at k = 0, else "<home date, time> · in 15 h 53 min". */
    fun converterLabel(p: Phrases, s: Steps, k: Int, dateTimeFmt: (LocalDateTime) -> String): String {
        val kk = s.clamp(k)
        if (s.isNow(kk)) return p.get("conv_hint")
        return p.f("conv_at", dateTimeFmt(s.homeTimeAt(kk)), relative(p, s.instantAt(kk) - s.nowEpochMs))
    }

    /** Size of the fall-back overlap at home wall time [ldt] in seconds (3600 for most zones, 1800 at Lord Howe); 0 = none. */
    fun overlapSec(zone: ZoneId, ldt: LocalDateTime): Int {
        val tr = zone.rules.getTransition(ldt) ?: return 0
        return if (tr.isOverlap) Math.abs(tr.duration.seconds).toInt() else 0
    }

    /** The confirm sheet's warning for an alarm in the 2nd copy of a fall-back hour (null when not in an overlap). */
    fun overlapWarning(p: Phrases, zone: ZoneId, ldt: LocalDateTime, laterOfOverlap: Boolean, timeText: String): String? {
        if (!laterOfOverlap) return null
        val sec = overlapSec(zone, ldt)
        if (sec == 0) return null
        return p.f("alarm_overlap", timeText, amountSec(p, sec))
    }

    /** Alarm label for an alarm made from a city's row: "Tokyo 9:00 AM" (the editor trims to 40 chars; so do we). */
    fun alarmLabel(p: Phrases, cityName: String, cityTime: String): String = p.f("alarm_label", cityName, cityTime).trim().take(40)

    /**
     * The World list's quiet footer for saved cities this phone's catalogue can't resolve (R2-S11): "1 city can't be
     * shown on this phone" / "3 cities can't be ..." / 「有 3 個城市無法在這支手機上顯示」. Null when nothing is hidden.
     */
    fun hiddenFooter(p: Phrases, hidden: Int): String? = if (hidden <= 0) null else plural(p, "hidden", hidden)
}
