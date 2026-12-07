package com.lulabs.wakelu.clocks.widget

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import com.lulabs.wakelu.R
import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.TimerItem
import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.WorldMath
import com.lulabs.wakelu.util.Fmt

/*
 * Lane W: the words of the clocks widgets, in the APP language (the app's own resources: per-app language honoured,
 * the base widgets' R2-S6 rule), EN + 繁中 (strings_clocks_wg.xml). Pure choices live in ClocksWidgetRules.
 */
internal object ClocksWidgetText {
    fun zh(ctx: Context): Boolean = Fmt.locale(ctx).language == "zh"

    /** CityEntry name language for the app language. */
    fun lang(ctx: Context): String = if (zh(ctx)) CityEntry.ZH else CityEntry.EN

    fun join(ctx: Context, a: CharSequence, b: CharSequence): String = ctx.getString(R.string.clocks_wg_join, a, b)

    /** "5 min", "1 h 30 min", "45 sec", "1 min 30 sec" / 「5 分鐘」…; [compact] "5m", "1h 30m" / 「5分」「1小時30分」
     *  (fix1 R2-M4: never 「1時30分」, which reads as a time of day); a length with hours AND seconds = "1:05:09". */
    fun length(ctx: Context, lengthMs: Long, compact: Boolean = false): String {
        val p = ClocksWidgetRules.parts(lengthMs)
        val h = p.h.toInt()
        return when {
            h == 0 && p.m == 0 -> ctx.getString(if (compact) R.string.clocks_wg_len_s_x else R.string.clocks_wg_len_s, p.s)
            h == 0 && p.s == 0 -> ctx.getString(if (compact) R.string.clocks_wg_len_m_x else R.string.clocks_wg_len_m, p.m)
            h == 0 -> ctx.getString(if (compact) R.string.clocks_wg_len_ms_x else R.string.clocks_wg_len_ms, p.m, p.s)
            p.m == 0 && p.s == 0 -> ctx.getString(if (compact) R.string.clocks_wg_len_h_x else R.string.clocks_wg_len_h, h)
            p.s == 0 -> ctx.getString(if (compact) R.string.clocks_wg_len_hm_x else R.string.clocks_wg_len_hm, h, p.m)
            else -> DurationFormat.hms(lengthMs)
        }
    }

    /** A timer's top line: its name, else its length ("10 min"). */
    fun timerLabel(ctx: Context, t: TimerItem): String = t.name.trim().ifEmpty { length(ctx, t.lengthMs) }

    /** A timer as TalkBack names it: its name, else "10 min timer" / 「10 分鐘計時器」. */
    fun timerSpoken(ctx: Context, t: TimerItem): String =
        t.name.trim().ifEmpty { ctx.getString(R.string.clocks_wg_timer_of, length(ctx, t.lengthMs)) }

    /** "Round 2 of 5" / 「第 2/5 輪」, "Round 3" (until stopped), null for a one-shot timer. */
    fun round(ctx: Context, t: TimerItem): String? = when {
        !t.repeating -> null
        t.repeatTotal == 0 -> ctx.getString(R.string.clocks_wg_round_open, t.round)
        else -> ctx.getString(R.string.clocks_wg_round, t.round, t.repeatTotal)
    }

    /** A duration as speech: "4 minutes, 59 seconds" / 「4 分鐘 59 秒」 (ICU, app locale); whole seconds of [ms]. */
    fun spoken(ctx: Context, ms: Long, roundUp: Boolean): String {
        val total = if (roundUp) (Math.max(0L, ms) + 999L) / 1000L else Math.max(0L, ms) / 1000L
        val h = total / 3600; val m = (total / 60) % 60; val s = total % 60
        return try {
            val f = MeasureFormat.getInstance(Fmt.locale(ctx), MeasureFormat.FormatWidth.WIDE)
            val parts = ArrayList<Measure>(3)
            if (h > 0) parts.add(Measure(h, MeasureUnit.HOUR))
            if (m > 0) parts.add(Measure(m, MeasureUnit.MINUTE))
            if (s > 0 || parts.isEmpty()) parts.add(Measure(s, MeasureUnit.SECOND))
            f.formatMeasures(*parts.toTypedArray())
        } catch (t: Throwable) { ClocksWidgetRules.chronoText(total) }
    }

    fun day(ctx: Context, w: ClocksWidgetRules.DayWord): String = ctx.getString(when (w) {
        ClocksWidgetRules.DayWord.TODAY -> R.string.clocks_wg_day_0
        ClocksWidgetRules.DayWord.TOMORROW -> R.string.clocks_wg_day_p1
        ClocksWidgetRules.DayWord.YESTERDAY -> R.string.clocks_wg_day_m1
        ClocksWidgetRules.DayWord.IN_TWO_DAYS -> R.string.clocks_wg_day_p2
        ClocksWidgetRules.DayWord.TWO_DAYS_AGO -> R.string.clocks_wg_day_m2
    })

    /** Long form = the World tab's own words (fix1 R2-M5: lane U2's clocks_w_off_* templates, picked by
     *  ClocksWidgetRules.offsetText): "+17 h", "−3 h 30 min", "+30 min" / 「快 17 小時」「慢 3 小時 30 分」「快 30 分」.
     *  [short] = the compact form for the one-line narrow cell: "+15h" / 「快15小時」 / "−3:30" / 「慢3:30」 (1.0 P2-N11).
     *  null when the offset is 0. */
    fun offset(ctx: Context, offsetMin: Int, short: Boolean): String? {
        if (offsetMin == 0) return null
        if (!short) {
            val o = ClocksWidgetRules.offsetText(offsetMin) ?: return null
            val id = when (o.key) {
                ClocksWidgetRules.OffKey.AHEAD_H -> R.string.clocks_w_off_ahead_h
                ClocksWidgetRules.OffKey.AHEAD_HM -> R.string.clocks_w_off_ahead_hm
                ClocksWidgetRules.OffKey.AHEAD_M -> R.string.clocks_w_off_ahead_m
                ClocksWidgetRules.OffKey.BEHIND_H -> R.string.clocks_w_off_behind_h
                ClocksWidgetRules.OffKey.BEHIND_HM -> R.string.clocks_w_off_behind_hm
                ClocksWidgetRules.OffKey.BEHIND_M -> R.string.clocks_w_off_behind_m
            }
            return ctx.getString(id, *o.args.toTypedArray())
        }
        val (sign, h, m) = WorldMath.splitOffset(offsetMin)
        // P2-N11: the sign is a word in zh (「快17小時」 / 「慢3:30」, like the app's 快 / 慢), "+" / "−" in EN
        val s = ctx.getString(if (sign < 0) R.string.clocks_10fxa_sign_behind else R.string.clocks_10fxa_sign_ahead)
        return if (m == 0) ctx.getString(R.string.clocks_wg_off_hx, s, h) else ctx.getString(R.string.clocks_wg_off_x, s, h, m)
    }

    /** Fix1 R2-S10: the visible name of each city of one set: 「聖地牙哥（智利）」 / "Santiago (Chile)" when another city
     *  of the set shares its display name (ClocksWidgetRules.showCountry), else the name. [countries] = the same
     *  country names the TalkBack text uses (CityEntry.countryName in the app language). */
    fun cityLabels(ctx: Context, names: List<String>, countries: List<String>): List<String> {
        val show = ClocksWidgetRules.showCountry(names, countries)
        return names.indices.map { i ->
            if (show[i]) ctx.getString(R.string.clocks_wg_city_country, names[i], countries[i].trim()) else names[i]
        }
    }
}
