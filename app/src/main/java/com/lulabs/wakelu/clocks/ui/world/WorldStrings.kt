package com.lulabs.wakelu.clocks.ui.world

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.RelativeSizeSpan
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.world.CityEntry
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/*
 * Wakelu 0.4 lane U2: the phone side of WorldText — the phrase map from string resources, the locale's date / time
 * patterns (12/24 h follows the system, like TextClock) and the big-clock pattern with a small AM/PM.
 */
object WorldStrings {
    /** Every phrase key -> its resource; the same set as Phrases.KEYS (JVM PhraseScanCases scans this source). */
    private val IDS: List<Pair<String, Int>> = listOf(
        "off_same" to R.string.clocks_w_off_same, "off_ahead_h" to R.string.clocks_w_off_ahead_h,
        "off_ahead_hm" to R.string.clocks_w_off_ahead_hm, "off_ahead_m" to R.string.clocks_w_off_ahead_m,
        "off_behind_h" to R.string.clocks_w_off_behind_h, "off_behind_hm" to R.string.clocks_w_off_behind_hm,
        "off_behind_m" to R.string.clocks_w_off_behind_m,
        "sp_same" to R.string.clocks_w_sp_same, "sp_hours_one" to R.string.clocks_w_sp_hours_one,
        "sp_hours_other" to R.string.clocks_w_sp_hours_other, "sp_minutes_one" to R.string.clocks_w_sp_minutes_one,
        "sp_minutes_other" to R.string.clocks_w_sp_minutes_other, "sp_join_hm" to R.string.clocks_w_sp_join_hm,
        "sp_ahead" to R.string.clocks_w_sp_ahead, "sp_behind" to R.string.clocks_w_sp_behind,
        "day_m2" to R.string.clocks_w_day_m2, "day_m1" to R.string.clocks_w_day_m1, "day_0" to R.string.clocks_w_day_0,
        "day_p1" to R.string.clocks_w_day_p1, "day_p2" to R.string.clocks_w_day_p2,
        "sday_m2" to R.string.clocks_w_sday_m2, "sday_m1" to R.string.clocks_w_sday_m1, "sday_0" to R.string.clocks_w_sday_0,
        "sday_p1" to R.string.clocks_w_sday_p1, "sday_p2" to R.string.clocks_w_sday_p2,
        "amt_h" to R.string.clocks_w_amt_h, "amt_m" to R.string.clocks_w_amt_m, "amt_hm" to R.string.clocks_w_amt_hm,
        "dst_fwd" to R.string.clocks_w_dst_fwd, "dst_back" to R.string.clocks_w_dst_back,
        "dst_then" to R.string.clocks_w_dst_then, "dst_then_same" to R.string.clocks_w_dst_then_same,
        "dst_same_here" to R.string.clocks_w_dst_same_here, "home_first" to R.string.clocks_w_home_first,
        "home_first_same" to R.string.clocks_w_home_first_same, "home_fwd" to R.string.clocks_w_home_fwd,
        "home_back" to R.string.clocks_w_home_back,
        "sp_place" to R.string.clocks_w_sp_place, "sp_time_day" to R.string.clocks_w_sp_time_day,
        "sp_row" to R.string.clocks_w_sp_row, "sp_note" to R.string.clocks_w_sp_note,
        "conv_hint" to R.string.clocks_w_conv_hint, "conv_at" to R.string.clocks_w_conv_at,
        "rel_in" to R.string.clocks_w_rel_in, "rel_ago" to R.string.clocks_w_rel_ago,
        "rel_soon" to R.string.clocks_w_rel_soon, "rel_just" to R.string.clocks_w_rel_just,
        "alarm_overlap" to R.string.clocks_w_alarm_overlap, "alarm_label" to R.string.clocks_w_alarm_label,
        "hidden_one" to R.string.clocks_w_hidden_one, "hidden_other" to R.string.clocks_w_hidden_other,
        // QA04b-1: the Activities' own keys (missing before -> IllegalStateException on opening the World tab)
        "sp_home" to R.string.clocks_w_sp_home, "sp_added" to R.string.clocks_w_sp_added,
        "alarm_your_time" to R.string.clocks_w_alarm_your_time,
    )

    private const val TAG = "WakeluWorld"
    /** The resource table's package for getIdentifier. A constant on purpose (FX4, vc22 QA MUST-1): the R classes are
     *  compile-only in this build (R ints are inlined, the R class is not in the dex), so a class literal of R crashed
     *  the World clock tab with NoClassDefFoundError. */
    private const val RES_PKG = "com.lulabs.wakelu"
    /** Phrase keys already logged (process-wide: a missing phrase logs once, not on every minute tick / resume). */
    private val logged: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Resource ids looked up by name for keys missing from [IDS] (0 = no such string). */
    private val byName = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun locale(ctx: Context): Locale = ctx.resources.configuration.locales[0]

    /**
     * The phrases for the current UI language (read fresh: cheap, and follows a per-app language change). Never strict:
     * a key missing from [IDS] is looked up by its resource name (same language, same placeholders), logged once with
     * Log.e, and never throws (see [Phrases]).
     */
    fun phrases(ctx: Context): Phrases {
        val m = HashMap<String, String>(IDS.size * 2)
        for ((k, id) in IDS) m[k] = ctx.getString(id)
        val res = ctx.resources
        val pkg = RES_PKG
        return Phrases(m, locale(ctx), strict = false,
            fallback = { k ->
                val id = byName.getOrPut(k) { res.getIdentifier("clocks_w_$k", "string", pkg) }
                if (id == 0) null else res.getString(id)
            },
            report = { k, why -> if (logged.add(k)) Log.e(TAG, "phrase clocks_w_$k: $why") })
    }

    /** E2's language code for city / country names: zh for any Chinese UI, else en. */
    fun lang(ctx: Context): String = if (locale(ctx).language == "zh") CityEntry.ZH else CityEntry.EN

    fun is24(ctx: Context): Boolean = DateFormat.is24HourFormat(ctx)

    private fun best(ctx: Context, skeleton: String): String = DateFormat.getBestDateTimePattern(locale(ctx), skeleton)

    /**
     * An ICU formatter for [skeleton] in the UI locale, used on WALL times: a LocalDate/LocalDateTime is formatted as
     * that wall time in GMT (so no zone math happens here). ICU (android.icu) understands every pattern letter the
     * locale data may return (B, b, ccc, ...), unlike java.time on older Android releases.
     */
    private fun icu(ctx: Context, skeleton: String): android.icu.text.DateFormat =
        android.icu.text.DateFormat.getInstanceForSkeleton(skeleton, locale(ctx)).apply {
            timeZone = android.icu.util.TimeZone.GMT_ZONE
        }

    private fun wallMs(t: LocalDateTime): Long = t.toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

    /** "Sun, Nov 1" / 「11月1日 週日」 (the locale's own pattern). */
    fun dateFmt(ctx: Context): (LocalDate) -> String {
        val f = icu(ctx, "MMMEd")
        return { d -> f.format(java.util.Date(wallMs(d.atStartOfDay()))) }
    }

    /** "3:12 PM" / 「下午3:12」 / "15:12" (12/24 h = the system setting). */
    fun timeFmt(ctx: Context): (LocalDateTime) -> String {
        val f = icu(ctx, if (is24(ctx)) "Hm" else "hm")
        return { t -> f.format(java.util.Date(wallMs(t))) }
    }

    /** "Tue, Nov 10, 6:00 AM" / 「11月10日 週二 上午6:00」. */
    fun dateTimeFmt(ctx: Context): (LocalDateTime) -> String {
        val f = icu(ctx, if (is24(ctx)) "MMMEdHm" else "MMMEdhm")
        return { t -> f.format(java.util.Date(wallMs(t))) }
    }

    /** Hour label on the strip: "6 AM" / 「上午6時」 / "06". */
    fun hourFmt(ctx: Context): (LocalDateTime) -> String {
        val f = icu(ctx, if (is24(ctx)) "HH" else "h")
        return { t -> f.format(java.util.Date(wallMs(t))) }
    }

    /**
     * Big-clock pattern (CharSequence for TextClock / DateFormat.format): the locale's h:mm a with the AM/PM marker at
     * [ampmRatio] size (0.42 like One UI), or HH:mm. The marker stays where the locale puts it (before the time in zh).
     */
    fun clockPattern(ctx: Context, twentyFour: Boolean, ampmRatio: Float = 0.42f): CharSequence {
        if (twentyFour) return best(ctx, "Hm")
        val p = best(ctx, "hma")
        val sb = SpannableStringBuilder(p)
        var inQuote = false
        var i = 0
        while (i < p.length) {
            val c = p[i]
            if (c == '\'') inQuote = !inQuote
            else if (!inQuote && c == 'a') {
                var j = i
                while (j < p.length && p[j] == 'a') j++
                sb.setSpan(RelativeSizeSpan(ampmRatio), i, j, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i = j; continue
            }
            i++
        }
        return sb
    }

    /** The static (scrub-mode) rendering of [clockPattern] for [epochMs] in [zone]. */
    fun formatClock(pattern: CharSequence, epochMs: Long, zone: ZoneId): CharSequence {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(zone.id))
        cal.timeInMillis = epochMs
        return DateFormat.format(pattern, cal)
    }

    /** Plain (spoken / label) time of [epochMs] in [zone]. */
    fun timeAt(ctx: Context, epochMs: Long, zone: ZoneId): String =
        timeFmt(ctx)(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMs), zone).toLocalDateTime())

    fun zoneOf(entry: CityEntry): ZoneId = try { ZoneId.of(entry.zoneId) } catch (t: Exception) { ZoneId.of("UTC") }
}
