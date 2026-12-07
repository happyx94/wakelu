package com.lulabs.wakelu.alarm

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.X02Repo
import com.lulabs.wakelu.ui.x02.LinkFeedback
import com.lulabs.wakelu.ui.x02.X02Nav

/*
 * 0.2 (lane A): shared helpers for the outside entry points (AlarmClock intents, wakelu:// links). Every outside
 * change goes through X02Repo.applyExternal (External.apply → the same AlarmRepo transaction bodies the UI uses);
 * NEEDS_APPROVAL opens DeepLinkConfirmActivity with the single-use token; REJECTED / DUPLICATE are told with a toast —
 * never a silent no-op (F4: with the reason, [resultText]; also after Allow on the confirm screen).
 */
object X02Entry {
    private const val TAG = "Wakelu"

    /** "app:<package>" only for a VERIFIED caller identity (startActivityForResult's callingPackage, or Android 14+'s
     *  launchedFromPackage when the caller shares it); else "app:unknown". The spoofable referrer is never used: an app
     *  claiming another app's name could otherwise manage that app's alarms without the guard rail. */
    fun callerOf(act: Activity): String {
        val pkg = try { act.callingPackage } catch (t: Throwable) { null }
            ?: if (Build.VERSION.SDK_INT >= 34) try { act.launchedFromPackage } catch (t: Throwable) { null } else null
        val clean = pkg?.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' }?.take(100)
        return if (clean.isNullOrEmpty() || clean == act.packageName) "app:unknown" else "app:$clean"
    }

    /** Label from another app, cut to 40 characters (Rules.LABEL_MAX) on a code-point boundary, control chars dropped. */
    fun label40(s: String?): String {
        val t = s?.filter { !it.isISOControl() }?.trim().orEmpty()
        if (t.codePointCount(0, t.length) <= 40) return t
        return t.substring(0, t.offsetByCodePoints(0, 40)).trim()
    }

    /** Apply [change] from [by]; opens the confirm screen when the owner must approve. Returns the result.
     *  F4 (QA E5): REJECTED / DUPLICATE are told with [resultText] ("Wakelu couldn't do that: alarm not found");
     *  F6 (N2): a repeat of a request whose confirm window passed is told "expired", never "waiting" ([resultFor]). */
    fun run(ctx: Context, change: ExternalChange, by: String, toastDone: String? = null): ApplyResult {
        val r = X02Repo.applyExternal(ctx, change, by)
        when (r.status) {
            ApplyStatus.APPLIED -> toastDone?.let { toast(ctx, it) }
            ApplyStatus.NEEDS_APPROVAL -> confirm(ctx, X02Repo.tokenOf(r))
            ApplyStatus.DUPLICATE, ApplyStatus.REJECTED -> toast(ctx, resultFor(ctx, r, change, by) ?: ctx.getString(R.string.x02a_dl_refused))
        }
        return r
    }

    /** F6 (R5-delta2 N2): [resultText] for the result [r] of [change] from [by]: a DUPLICATE of a request that was
     *  waiting for the user's OK is checked against the log first (X02Repo.waitingLive) — once its confirm window passed it
     *  says "That request expired — nothing changed. Try again with a new request ID." Never throws. */
    fun resultFor(ctx: Context, r: ApplyResult, change: ExternalChange?, by: String?): String? {
        val live = !LinkFeedback.isDupWaiting(r) || (change != null && by != null && X02Repo.waitingLive(ctx, change, by))
        return resultText(ctx, r, live)
    }

    /** F4 (QA E4 / E5): the toast for an outside request that didn't apply (LinkFeedback.message picks the reason);
     *  null for APPLIED (callers keep their own behaviour there). [waitingLive]: see LinkFeedback.message (F6, N2).
     *  Never throws. */
    fun resultText(ctx: Context, r: ApplyResult, waitingLive: Boolean = true): String? = try {
        fun cant(reason: Int) = ctx.getString(R.string.x02f4_cant, ctx.getString(reason))
        when (val m = LinkFeedback.message(r.status, r.reason, waitingLive)) {
            LinkFeedback.Msg.NONE -> null
            LinkFeedback.Msg.ALREADY_SKIPPING -> alreadySkipping(ctx, r) ?: cant(R.string.x02f4_r_skipping)
            LinkFeedback.Msg.GENERIC -> ctx.getString(R.string.x02a_dl_refused)
            LinkFeedback.Msg.DUP_DONE -> ctx.getString(R.string.x02a_dl_repeat)
            LinkFeedback.Msg.DUP_REFUSED -> ctx.getString(R.string.x02f4_dup_refused)
            LinkFeedback.Msg.DUP_WAITING -> ctx.getString(R.string.x02f4_dup_waiting)
            LinkFeedback.Msg.WAITING -> ctx.getString(R.string.x02f4_waiting)
            LinkFeedback.Msg.DUP_EXPIRED -> ctx.getString(R.string.x02f6_dup_expired)
            LinkFeedback.Msg.EXPIRED -> ctx.getString(R.string.x02f6_expired)
            else -> reasonRes(m)?.let { cant(it) } ?: ctx.getString(R.string.x02a_dl_refused)
        }
    } catch (t: Throwable) { null }

    /** The lower-case reason phrase of [m] ("alarm not found"), for "Wakelu couldn't do that: …" and for F6's
     *  "Done 1 of 2 — the rest didn't go through: …"; null = no phrase (NONE, GENERIC: the plain forms are used). */
    private fun reasonRes(m: LinkFeedback.Msg): Int? = when (m) {
        LinkFeedback.Msg.UNKNOWN_ALARM -> R.string.x02f4_r_unknown
        LinkFeedback.Msg.DELETED -> R.string.x02f4_r_deleted
        LinkFeedback.Msg.PAST_DATE -> R.string.x02f4_r_past
        LinkFeedback.Msg.BAD_TIME -> R.string.x02f4_r_time
        LinkFeedback.Msg.BAD_DATE -> R.string.x02f4_r_date
        LinkFeedback.Msg.NOT_ALLOWED -> R.string.x02f4_r_not_allowed
        LinkFeedback.Msg.NOTHING_TO_SKIP -> R.string.x02f4_r_nothing_to_skip
        LinkFeedback.Msg.ALREADY_SKIPPING -> R.string.x02f4_r_skipping
        LinkFeedback.Msg.TOO_MANY -> R.string.x02f4_r_too_many
        LinkFeedback.Msg.DUP_DONE -> R.string.x02f6_r_dup_done
        LinkFeedback.Msg.DUP_REFUSED -> R.string.x02f6_r_dup_refused
        LinkFeedback.Msg.DUP_WAITING, LinkFeedback.Msg.WAITING -> R.string.x02f6_r_waiting
        LinkFeedback.Msg.DUP_EXPIRED, LinkFeedback.Msg.EXPIRED -> R.string.x02f6_r_expired
        LinkFeedback.Msg.NONE, LinkFeedback.Msg.GENERIC -> null
    }

    /** F6 (R5-delta2 S1 / N1): the one toast after the user's answer on the confirm screen ([a] = LinkFeedback.afterAnswer);
     *  null = the quiet close (Don't allow, or everything went through). [change] / [by] = the request [a] tells about
     *  (its N2 "waiting" check). Never null for EXPIRED / RESULT / MIXED: Allow that changed nothing is never silent. */
    fun answerText(ctx: Context, a: LinkFeedback.After, change: ExternalChange?, by: String?): String? {
        if (a.told == LinkFeedback.Told.QUIET) return null
        return try {
            val r = a.first
            val live = r == null || !LinkFeedback.isDupWaiting(r) || (change != null && by != null && X02Repo.waitingLive(ctx, change, by))
            when (a.told) {
                LinkFeedback.Told.QUIET -> null
                LinkFeedback.Told.EXPIRED -> ctx.getString(R.string.x02f6_expired)
                LinkFeedback.Told.RESULT -> r?.let { resultText(ctx, it, live) } ?: ctx.getString(R.string.x02a_dl_refused)
                LinkFeedback.Told.MIXED -> reasonRes(LinkFeedback.mixedWhy(a, live))
                    ?.let { ctx.getString(R.string.x02f6_mixed, a.done, a.asked, ctx.getString(it)) }
                    ?: ctx.getString(R.string.x02f6_mixed_plain, a.done, a.asked)
            }
        } catch (t: Throwable) {
            try { ctx.getString(if (a.done > 0) R.string.x02f6_mixed_plain else R.string.x02a_dl_refused, a.done, a.asked) } catch (t2: Throwable) { null }
        }
    }

    /** "Already skipping 1:00 AM — cancel that skip first" for a SkipNext refused with "already-skipping" (SPEC §8
     *  second amendment), else null. */
    fun alreadySkipping(ctx: Context, r: ApplyResult): String? {
        if (r.status != ApplyStatus.REJECTED || r.reason != "already-skipping") return null
        return try {
            val now = System.currentTimeMillis()
            val a = com.lulabs.wakelu.data.Store.read(ctx).alarmByUuid(r.alarmUuid)
            val at = a?.let { com.lulabs.wakelu.data.AlarmRepo.skipBlockedAt(it, now) }
            if (at == null) null
            else ctx.getString(R.string.x02a_already_skipping, com.lulabs.wakelu.ui.x02.X02Fmt.obj(ctx,
                com.lulabs.wakelu.util.Fmt.whenShort(ctx, at, AlarmScheduler.zone(), mid = true)))
        } catch (t: Throwable) { null }
    }

    fun confirm(ctx: Context, token: String?) {
        if (token == null) { toast(ctx, ctx.getString(R.string.x02a_dl_refused)); return }
        try { ctx.startActivity(X02Nav.confirm(ctx, token)) } catch (t: Throwable) {
            Log.e(TAG, "confirm screen failed: ${t.javaClass.simpleName}")
            toast(ctx, ctx.getString(R.string.x02a_dl_refused))
        }
    }

    /** R5c N-3: one confirm screen listing every request in [tokens] (null tokens dropped; one → [confirm]). */
    fun confirmAll(ctx: Context, tokens: List<String?>) {
        val ts = tokens.filterNotNull()
        if (ts.size <= 1) { confirm(ctx, ts.firstOrNull()); return }
        try { ctx.startActivity(X02Nav.confirmAll(ctx, ts)) } catch (t: Throwable) {
            Log.e(TAG, "confirm screen failed: ${t.javaClass.simpleName}")
            toast(ctx, ctx.getString(R.string.x02a_dl_refused))
        }
    }

    fun toast(ctx: Context, s: String) {
        try { Toast.makeText(ctx.applicationContext ?: ctx, s, Toast.LENGTH_SHORT).show() } catch (t: Throwable) { }
    }
}
