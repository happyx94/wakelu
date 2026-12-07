package com.lulabs.wakelu.link

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.format.DateFormat
import android.util.TypedValue
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.Tones
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.Series
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/* Wakelu Link 0.3 — LinkCopy's resource names -> text (times with the app's own Fmt, so 12/24 h and zh-TW
 * "上午 6:30" match the rest of the app). The explicit map makes every name a compile-time resource reference. */
object LinkText {
    fun res(key: String): Int = when (key) {
        "link_done_add" -> R.string.link_done_add
        "link_done_edit" -> R.string.link_done_edit
        "link_done_edit_plain" -> R.string.link_done_edit_plain
        "link_done_on" -> R.string.link_done_on
        "link_done_off" -> R.string.link_done_off
        "link_done_skip" -> R.string.link_done_skip
        "link_done_unskip" -> R.string.link_done_unskip
        "link_done_pause" -> R.string.link_done_pause
        "link_done_resume" -> R.string.link_done_resume
        "link_done_delete" -> R.string.link_done_delete
        "link_done_daysoff_add" -> R.string.link_done_daysoff_add
        "link_done_daysoff_remove" -> R.string.link_done_daysoff_remove
        "link_want_add" -> R.string.link_want_add
        "link_want_edit" -> R.string.link_want_edit
        "link_want_edit_plain" -> R.string.link_want_edit_plain
        "link_want_on" -> R.string.link_want_on
        "link_want_off" -> R.string.link_want_off
        "link_want_skip" -> R.string.link_want_skip
        "link_want_unskip" -> R.string.link_want_unskip
        "link_want_pause" -> R.string.link_want_pause
        "link_want_resume" -> R.string.link_want_resume
        "link_want_delete" -> R.string.link_want_delete
        "link_want_daysoff_add" -> R.string.link_want_daysoff_add
        "link_want_daysoff_remove" -> R.string.link_want_daysoff_remove
        "link_want_daysoff_add_one" -> R.string.link_want_daysoff_add_one
        "link_want_skip_at" -> R.string.link_want_skip_at
        "link_silences_one" -> R.string.link_silences_one
        "link_silences_many" -> R.string.link_silences_many
        "link_ask_add" -> R.string.link_ask_add
        "link_ask_edit" -> R.string.link_ask_edit
        "link_ask_edit_plain" -> R.string.link_ask_edit_plain
        "link_ask_on" -> R.string.link_ask_on
        "link_ask_off" -> R.string.link_ask_off
        "link_ask_skip" -> R.string.link_ask_skip
        "link_ask_unskip" -> R.string.link_ask_unskip
        "link_ask_pause" -> R.string.link_ask_pause
        "link_ask_resume" -> R.string.link_ask_resume
        "link_ask_delete" -> R.string.link_ask_delete
        "link_ask_daysoff_add" -> R.string.link_ask_daysoff_add
        "link_ask_daysoff_remove" -> R.string.link_ask_daysoff_remove
        "link_st_applied" -> R.string.link_st_applied
        "link_st_waiting" -> R.string.link_st_waiting
        "link_st_asked" -> R.string.link_st_asked
        "link_st_denied" -> R.string.link_st_denied
        "link_st_expired" -> R.string.link_st_expired
        "link_st_refused" -> R.string.link_st_refused
        "link_st_undone" -> R.string.link_st_undone
        "link_st_allowed" -> R.string.link_st_allowed
        "link_why_level" -> R.string.link_why_level
        "link_why_unknown" -> R.string.link_why_unknown
        "link_why_link_off" -> R.string.link_why_link_off
        "link_why_late" -> R.string.link_why_late
        "link_why_bad" -> R.string.link_why_bad
        "link_why_other" -> R.string.link_why_other
        "link_why_revoked" -> R.string.link_why_revoked
        "link_why_quota" -> R.string.link_why_quota
        "link_why_group" -> R.string.link_why_group
        "link_why_busy" -> R.string.link_why_busy
        "link_owner_you" -> R.string.link_owner_you
        "link_owner_agent" -> R.string.link_owner_agent
        "link_owner_app" -> R.string.link_owner_app
        "link_label_changed" -> R.string.link_label_changed
        "link_ago_now" -> R.string.link_ago_now
        "link_ago_min" -> R.string.link_ago_min
        "link_ago_hours" -> R.string.link_ago_hours
        "link_ago_days" -> R.string.link_ago_days
        "link_line_change" -> R.string.link_line_change
        "link_line_value" -> R.string.link_line_value
        "link_f_time" -> R.string.link_f_time
        "link_f_days" -> R.string.link_f_days
        "link_f_date" -> R.string.link_f_date
        "link_f_enabled" -> R.string.link_f_enabled
        "link_f_paused" -> R.string.link_f_paused
        "link_f_series" -> R.string.link_f_series
        "link_f_sound" -> R.string.link_f_sound
        "link_f_volume" -> R.string.link_f_volume
        "link_f_vibrate" -> R.string.link_f_vibrate
        "link_f_gradual" -> R.string.link_f_gradual
        "link_f_snooze_min" -> R.string.link_f_snooze_min
        "link_f_snooze_max" -> R.string.link_f_snooze_max
        "link_f_wake_check" -> R.string.link_f_wake_check
        "link_f_sunrise" -> R.string.link_f_sunrise
        "link_f_group" -> R.string.link_f_group
        "link_f_skip_daysoff" -> R.string.link_f_skip_daysoff
        "link_f_label" -> R.string.link_f_label
        "link_f_skip" -> R.string.link_f_skip
        "link_f_daysoff" -> R.string.link_f_daysoff
        "link_v_on" -> R.string.link_v_on
        "link_v_off" -> R.string.link_v_off
        "link_v_none" -> R.string.link_v_none
        "link_v_once" -> R.string.link_v_once
        "link_v_sound_default" -> R.string.link_v_sound_default
        "link_v_sound_custom" -> R.string.link_v_sound_custom
        "link_v_unlimited" -> R.string.link_v_unlimited
        "link_v_minutes" -> R.string.link_v_minutes
        "link_v_seconds" -> R.string.link_v_seconds
        "link_v_times" -> R.string.link_v_times
        "link_v_no_group" -> R.string.link_v_no_group
        "link_v_no_label" -> R.string.link_v_no_label
        "link_v_not_paused" -> R.string.link_v_not_paused
        // v1.5.1 (L8): the compact heads-up copy (LinkCopy.huKeys)
        "link_hu_add" -> R.string.link_hu_add
        "link_hu_edit" -> R.string.link_hu_edit
        "link_hu_edit_plain" -> R.string.link_hu_edit_plain
        "link_hu_on" -> R.string.link_hu_on
        "link_hu_off" -> R.string.link_hu_off
        "link_hu_skip" -> R.string.link_hu_skip
        "link_hu_unskip" -> R.string.link_hu_unskip
        "link_hu_pause" -> R.string.link_hu_pause
        "link_hu_resume" -> R.string.link_hu_resume
        "link_hu_delete" -> R.string.link_hu_delete
        "link_hu_daysoff_add" -> R.string.link_hu_daysoff_add
        "link_hu_daysoff_remove" -> R.string.link_hu_daysoff_remove
        "link_hu_daysoff_add_one" -> R.string.link_hu_daysoff_add_one
        "link_hu_alarm_unknown" -> R.string.link_hu_alarm_unknown
        "link_hv_change" -> R.string.link_hv_change
        "link_hv_until" -> R.string.link_hv_until
        "link_hv_skips" -> R.string.link_hv_skips
        "link_hv_silences_one" -> R.string.link_hv_silences_one
        "link_hv_silences_many" -> R.string.link_hv_silences_many
        "link_hv_ring" -> R.string.link_hv_ring
        "link_join" -> R.string.link_join
        "link_range" -> R.string.link_range
        // 1.0 FXC (strings_10fxc.xml, LinkCopy.fxcKeys)
        "fxc_done_label" -> R.string.fxc_done_label
        "fxc_done_daysoff_add" -> R.string.fxc_done_daysoff_add
        "fxc_done_daysoff_remove" -> R.string.fxc_done_daysoff_remove
        "fxc_want_daysoff_add" -> R.string.fxc_want_daysoff_add
        "fxc_want_daysoff_remove" -> R.string.fxc_want_daysoff_remove
        "fxc_ask_daysoff_add" -> R.string.fxc_ask_daysoff_add
        "fxc_ask_daysoff_remove" -> R.string.fxc_ask_daysoff_remove
        "fxc_undo_why_gone" -> R.string.fxc_undo_why_gone
        "fxc_undo_why_range" -> R.string.fxc_undo_why_range
        "fxc_undo_why_done" -> R.string.fxc_undo_why_done
        "fxc_undo_why_old" -> R.string.fxc_undo_why_old
        "fxc_undo_why_cant" -> R.string.fxc_undo_why_cant
        else -> 0
    }

    fun str(ctx: Context, key: String): String = res(key).let { if (it == 0) key else ctx.getString(it) }

    /** FX2 (UX R4-7): Fmt.timeFull / whenShort(mid) with the AM/PM marker held to its time (U+00A0, LinkCopy.keepTime),
     *  so "10:38 / PM" never wraps on the status line, an agent row or an activity row. Every Link time goes through here. */
    fun timeFull(ctx: Context, hour: Int, minute: Int): String = keep(ctx, Fmt.timeFull(ctx, hour, minute))

    fun whenShort(ctx: Context, epochMs: Long): String = keep(ctx, Fmt.whenShort(ctx, epochMs, mid = true))

    private fun keep(ctx: Context, s: String): String = try {
        LinkCopy.keepTime(s, ctx.getString(R.string.fmt_am), ctx.getString(R.string.fmt_pm))
    } catch (t: Throwable) { s }

    fun alarm(ctx: Context, a: Alarm?): String {
        if (a == null) return ctx.getString(R.string.link_alarm_unknown)
        val t = LinkText.timeFull(ctx, a.hour, a.minute)
        // 1.0 FXC (UX R4-16): EN “6:30 AM “Gym””, zh 「6:30 · Gym」 (LinkCopy.ALARM_NAMED)
        return if (a.label.isBlank()) t else ctx.getString(R.string.fxc_alarm_named, t, a.label)
    }

    private fun date(ctx: Context, iso: String): String = try { Fmt.dateShort(ctx, LocalDate.parse(iso)) } catch (t: Throwable) { iso }

    fun extra(ctx: Context, e: LinkCopy.Extra): String = when (e) {
        LinkCopy.Extra.None -> ""
        is LinkCopy.Extra.Time -> LinkText.timeFull(ctx, e.hour, e.minute)
        is LinkCopy.Extra.Date -> date(ctx, e.iso)
        is LinkCopy.Extra.When -> LinkText.whenShort(ctx, e.epochMs)
        is LinkCopy.Extra.Range -> if (e.fromIso == e.toIso) date(ctx, e.fromIso) else ctx.getString(R.string.link_range, date(ctx, e.fromIso), date(ctx, e.toIso))
        is LinkCopy.Extra.Label -> e.text   // 1.0 FXC (NIT-R1)
    }

    fun msg(ctx: Context, m: LinkCopy.Msg): String {
        val id = res(m.key)
        if (id == 0) return m.key
        val ex = extra(ctx, m.extra).let { if (m.extra is LinkCopy.Extra.Time && zh(ctx)) LinkCopy.zhTimeGap(it) else it }   // 1.0 FXC (NIT-R2)
        val base = ctx.getString(id, m.agent, alarm(ctx, m.alarm), ex)
        val sk = LinkCopy.silencesKey(m.count) ?: return base
        val suffix = if (m.count == 1) ctx.getString(res(sk)) else ctx.getString(res(sk), m.count)
        return base + (if (zh(ctx)) "" else " ") + suffix
    }

    fun level(ctx: Context, l: AgentLevel): String = ctx.getString(when (l) {
        AgentLevel.VIEW -> R.string.link_level_view
        AgentLevel.EDIT_OWN -> R.string.link_level_edit_own
        AgentLevel.FULL -> R.string.link_level_full
    })

    /** The status line under the switch. */
    /** v1.4 (R-N8): OFFLINE / RATE_LIMITED also say when the last sync was; CONNECTED says when push isn't working
     *  (StatusExtras.of). */
    fun status(ctx: Context, s: LinkState): String {
        val base = statusBase(ctx, s)
        val x = StatusExtras.of(s)
        return if (x.lastSyncAt > 0) ctx.getString(R.string.link_status_join, base,
            ctx.getString(R.string.link_status_last_sync, LinkText.whenShort(ctx, x.lastSyncAt))) else base
    }

    /** v1.5 (F11): which line is decided by the pure LinkStatusView (JVM-tested); this only renders it. */
    private fun statusBase(ctx: Context, s: LinkState): String {
        val err = s.lastError.take(24).ifEmpty { "?" }
        return when (LinkStatusView.of(s).key) {
            "link_status_replaced" -> ctx.getString(R.string.link_status_replaced)
            "link_status_device_exists" -> ctx.getString(R.string.link_status_device_exists)
            "link_status_auth_off" -> ctx.getString(R.string.link_status_auth_off)
            "link_status_error_off" -> ctx.getString(R.string.link_status_error_off, err)
            "link_status_connecting" -> ctx.getString(R.string.link_status_connecting)
            "link_status_connected" -> ctx.getString(R.string.link_status_connected, if (s.lastSyncAt > 0) LinkText.whenShort(ctx, s.lastSyncAt) else "—")
            "link_status_connected_push_off" -> ctx.getString(R.string.link_status_connected_push_off, if (s.lastSyncAt > 0) LinkText.whenShort(ctx, s.lastSyncAt) else "—")
            "link_status_offline" -> ctx.getString(R.string.link_status_offline)
            "link_status_access" -> ctx.getString(R.string.link_status_access)
            "link_status_access_off" -> ctx.getString(R.string.link_status_access_off)   // FX2 (UX R4-8)
            "link_status_auth" -> ctx.getString(R.string.link_status_auth)
            "link_status_unavailable" -> ctx.getString(R.string.link_status_unavailable)
            "link_status_rate" -> ctx.getString(R.string.link_status_rate)
            "link_status_error" -> ctx.getString(R.string.link_status_error, err)
            else -> ctx.getString(R.string.link_status_off)
        }
    }

    // ------------------------------------------------------------------------------- approval details (v1.3 M1)

    private fun onOff(ctx: Context, v: String) = ctx.getString(if (v == "true") R.string.link_v_on else R.string.link_v_off)
    private fun num(v: String): Int = v.toIntOrNull() ?: 0
    private fun minutesOrOff(ctx: Context, v: String) = num(v).let { if (it <= 0) ctx.getString(R.string.link_v_off) else ctx.getString(R.string.link_v_minutes, it) }

    /** One canonical value (LinkCopy.fieldValues) as the owner reads it, in the app's own formats. */
    fun value(ctx: Context, field: String, v: String): String = try {
        when (field) {
            LinkCopy.F_TIME -> v.split(':').let { LinkText.timeFull(ctx, it[0].toInt(), it[1].toInt()) }
            LinkCopy.F_DAYS -> num(v).let { mask ->
                if (mask == 0) ctx.getString(R.string.link_v_once)
                else Fmt.repeatSummary(ctx, Alarm(id = 0, hour = 0, minute = 0, days = mask), null)   // repeating: day names only
            }
            LinkCopy.F_DATE -> if (v.isEmpty()) ctx.getString(R.string.link_v_none) else Fmt.dateShort(ctx, LocalDate.parse(v))
            LinkCopy.F_PAUSED -> if (v.isEmpty()) ctx.getString(R.string.link_v_not_paused) else Fmt.dateShort(ctx, LocalDate.parse(v))
            LinkCopy.F_SERIES -> if (v.isEmpty()) ctx.getString(R.string.link_v_off) else v.split(':').let {
                Fmt.seriesLine(ctx, Series(intervalMin = it[1].toInt(), count = it[2].toInt(), style = it[0].toInt()))
            }
            LinkCopy.F_SOUND -> when {
                v.isEmpty() -> ctx.getString(R.string.link_v_sound_default)
                v == "custom" -> ctx.getString(R.string.link_v_sound_custom)
                else -> Tones.displayName(ctx, v)   // "builtin:<key>" -> the tone's own name
            }
            LinkCopy.F_VOLUME -> "${num(v)}%"
            LinkCopy.F_GRADUAL -> num(v).let { if (it <= 0) ctx.getString(R.string.link_v_off) else ctx.getString(R.string.link_v_seconds, it) }
            LinkCopy.F_SNOOZE_MIN, LinkCopy.F_WAKE, LinkCopy.F_SUNRISE -> minutesOrOff(ctx, v)
            LinkCopy.F_SNOOZE_MAX -> num(v).let { if (it < 0) ctx.getString(R.string.link_v_unlimited) else ctx.getString(R.string.link_v_times, it) }
            LinkCopy.F_ENABLED, LinkCopy.F_VIBRATE, LinkCopy.F_SKIP_DAYSOFF -> onOff(ctx, v)
            LinkCopy.F_GROUP -> v.ifEmpty { ctx.getString(R.string.link_v_no_group) }
            LinkCopy.F_LABEL -> v.ifEmpty { ctx.getString(R.string.link_v_no_label) }
            // v1.5.1 (security R2-1): the skipped ring ("Mon 6:30 AM") and a days-off range with what it silences
            LinkCopy.F_SKIP -> LinkText.whenShort(ctx, v.toLong())
            LinkCopy.F_DAYSOFF -> LinkCopy.parseDaysOff(v)?.let { (f, t, n) ->
                val range = extra(ctx, LinkCopy.Extra.Range(f, t))
                val sk = LinkCopy.silencesKey(n)
                if (sk == null) range else {
                    val suffix = if (n == 1) ctx.getString(res(sk)) else ctx.getString(res(sk), n)
                    range + (if (zh(ctx)) "" else " ") + suffix
                }
            } ?: v
            else -> v
        }
    } catch (t: Throwable) { v }

    private fun zh(ctx: Context): Boolean = ctx.resources.configuration.locales[0].language == "zh"

    fun detail(ctx: Context, d: LinkCopy.Detail): String = when (d) {
        is LinkCopy.Detail.Owner -> if (d.key == "link_owner_you" || d.key == "link_owner_app") ctx.getString(res(d.key)) else ctx.getString(res(d.key), d.who)
        is LinkCopy.Detail.Field -> {
            val name = str(ctx, LinkCopy.fieldKey(d.line.field))
            val after = d.line.after
            when {
                after == null -> ctx.getString(R.string.link_line_value, name, value(ctx, d.line.field, d.line.before))
                d.line.field in LinkCopy.VALUE_ONLY -> ctx.getString(R.string.link_line_value, name, value(ctx, d.line.field, after))
                else -> ctx.getString(R.string.link_line_change, name, value(ctx, d.line.field, d.line.before), value(ctx, d.line.field, after))
            }
        }
        is LinkCopy.Detail.Unavailable -> ctx.getString(R.string.link_details_unavailable)
        is LinkCopy.Detail.Label -> {
            val ago = if (d.agoKey == "link_ago_now") ctx.getString(R.string.link_ago_now) else ctx.getString(res(d.agoKey), d.agoN.toInt())
            ctx.getString(R.string.link_label_changed, d.who, ago)
        }
    }

    /** The approval's details, one per line (owner, every changed field, who last changed the label). */
    fun details(ctx: Context, p: PendingApproval, now: Long = System.currentTimeMillis()): String =
        LinkCopy.details(p, now).joinToString("\n") { detail(ctx, it) }

    /** v1.5 (F7): the Allow / Deny notification's text, decided by LinkCopy.notifPlan. [allow] = offer one-tap Allow;
     *  [content] = the collapsed line; [big] = the expanded text. v1.5.1 (security R2-1): with Allow the collapsed line
     *  starts with the guarded value line (then the owner line), so it is what a heads-up / collapsed view shows first.
     *  v1.5.1 (L8, Q2b N1 / N4 / N6): [title] = the compact title (agent + action + time) for every request; a one-tap
     *  request's collapsed line is the COMPACT value (+ " · owner") and Allow stays only when it and the title fit the
     *  heads-up (LinkCopy.headsUp; [fit] false = the fit guard took Allow away: Review + Deny, same text). [big] keeps the
     *  full lines + "Allow only if…"; the full sentence is the expanded title (LinkNotifs). */
    data class NotifText(val allow: Boolean, val content: String, val big: String, val title: String = "", val fit: Boolean = true)

    fun approvalNotif(ctx: Context, p: PendingApproval, alarm: Alarm?, now: Long = System.currentTimeMillis()): NotifText {
        val plan = LinkCopy.notifPlan(p, now)
        val hu = LinkCopy.headsUp(p, alarm, now, copyRes(ctx), measure(ctx))
        val lines = plan.shown.map { detail(ctx, it) }
        if (plan.allow) {
            val tail = ctx.getString(R.string.link_request_text)
            val summary = lines.reduceOrNull { a, b -> ctx.getString(R.string.link_join, a, b) }
            val big = if (summary == null) tail else summary + "\n\n" + tail
            return NotifText(hu.allow, hu.content ?: summary ?: tail, big, hu.title, hu.fit)
        }
        val last = if (plan.more > 0) ctx.getString(R.string.link_more_review, plan.more) else ctx.getString(R.string.link_open_review)
        return NotifText(false, lines.firstOrNull() ?: last, (lines + last).joinToString("\n"), hu.title)
    }

    /** v1.5.1 (L8): the compact request ("QA: pause 8:45 AM?") — notification title and the review dialog's title. */
    fun compactTitle(ctx: Context, p: PendingApproval, alarm: Alarm?): String = LinkCopy.huTitle(p, alarm, copyRes(ctx))

    /** v1.5.1 (L8): LinkCopy's compact copy in the app's own resources and formats. */
    fun copyRes(ctx: Context): LinkCopy.Res = object : LinkCopy.Res {
        override fun str(key: String, vararg args: Any): String = res(key).let { if (it == 0) key else ctx.getString(it, *args) }
        override fun time(hour: Int, minute: Int): String = LinkText.timeFull(ctx, hour, minute)
        override fun date(iso: String, year: Boolean): String = try {
            val loc = Fmt.locale(ctx)
            LocalDate.parse(iso).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(loc, if (year) "MMMdy" else "MMMd"), loc))
        } catch (t: Throwable) { iso }
        override val yearFirst: Boolean get() = zh(ctx)
        override fun ring(epochMs: Long): String = try {
            val zone = ZoneId.systemDefault()
            val z = Instant.ofEpochMilli(epochMs).atZone(zone)
            val loc = Fmt.locale(ctx)
            val skeleton = if (z.year == LocalDate.now(zone).year) "EEEMMMd" else "EEEMMMdy"
            val day = z.toLocalDate().format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(loc, skeleton), loc))
            ctx.getString(R.string.link_hv_ring, day, LinkText.timeFull(ctx, z.hour, z.minute))
        } catch (t: Throwable) { LinkText.whenShort(ctx, epochMs) }
        override fun value(field: String, v: String): String = LinkText.value(ctx, field, v)
    }

    /** v1.5.1 (L8) fit guard: widths as the heads-up draws them — title 14 sp sans-serif-medium, text 14 sp default
     *  typeface, sizes through TypedValue (API 34+ nonlinear font scaling included) — against
     *  LinkCopy.huAvailDp(smallestScreenWidthDp). */
    fun measure(ctx: Context): LinkCopy.Measure {
        val dm = ctx.resources.displayMetrics
        fun paint(sp: Float, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
        }
        val medium = try { Typeface.create("sans-serif-medium", Typeface.NORMAL) } catch (t: Throwable) { Typeface.DEFAULT }
        val titlePaint = paint(LinkCopy.HU_TITLE_SP, medium ?: Typeface.DEFAULT)
        val textPaint = paint(LinkCopy.HU_TEXT_SP, Typeface.DEFAULT)
        val avail = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, LinkCopy.huAvailDp(ctx.resources.configuration.smallestScreenWidthDp), dm)
        return object : LinkCopy.Measure {
            override fun title(s: String): Float = titlePaint.measureText(s)
            override fun text(s: String): Float = textPaint.measureText(s)
            override val availPx: Float = avail
        }
    }

    /** Notification big text / dialog message: the details, then "Allow only if you asked for this…". */
    fun approvalBody(ctx: Context, p: PendingApproval, now: Long = System.currentTimeMillis()): String {
        val d = details(ctx, p, now)
        val tail = ctx.getString(R.string.link_request_text)
        return if (d.isEmpty()) tail else d + "\n\n" + tail
    }
}
