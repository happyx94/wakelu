package com.lulabs.wakelu.ui.x02

import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.backup.Changes
import com.lulabs.wakelu.ui.kit.DisplayRules
import java.time.LocalDate
import java.time.ZoneId

/*
 * 0.2.0 fix lane F4 (emulator QA E4 / E5 / N2): pure rules for what the owner is told about an outside request
 * (deep links, other apps). No Android, no clock: callers pass the result / now / zone. App2Test group "f4-links".
 *  - [step]: what a confirm-first deep link does after its dry run (X02Repo.preCheck = External.apply on the current
 *    store + log, nothing stored). Only a request Allow could carry out (APPLIED / NEEDS_APPROVAL) gets the confirm
 *    screen; one that can only be refused (REJECTED) or that already happened (DUPLICATE) gets a toast and no Allow.
 *  - [message]: which toast a non-APPLIED result gets (the common reason codes → a few human reasons, else generic).
 *  - [pick]: the one result a multi-request confirm screen reports after Allow (the first that wasn't APPLIED).
 *  - [addDay]: the day an add link's confirm line names — the requested date itself, never a relative word for a
 *    different day (QA E4: date=2020-01-01 read "Tomorrow").
 * 0.2.0 fix lane F6 (R5-delta2 S1 / N1 / N2; App2Test group "f6-answer"): never a silent no-op after Allow —
 *  - [afterAnswer]: the ONE toast after the user's answer on the confirm screen (D5 kept): Allow on requests that are no
 *    longer waiting (older than X02Repo.APPROVAL_TTL_MS, or lost when the app was closed under the screen) says
 *    "This request expired — nothing changed" (it used to close exactly like a real change); some done and some not
 *    says "Done 1 of 2 — the rest didn't go through: <why>" (it used to tell only the failure);
 *  - [allExpired] / [recheckIn]: the screen re-checks its requests when it comes back to the front (and when the last
 *    one runs out) and swaps to an expired card with only OK, so it never offers a dead Allow;
 *  - [waitingLive]: a repeated request id whose earlier request is still "waiting" is told "waiting" only while that
 *    request can still be answered; once its confirm window passed, "That request expired" (N2).
 */
object LinkFeedback {
    enum class Step { CONFIRM, REFUSE, ALREADY }

    fun step(r: ApplyResult): Step = when (r.status) {
        ApplyStatus.APPLIED, ApplyStatus.NEEDS_APPROVAL -> Step.CONFIRM
        ApplyStatus.REJECTED -> Step.REFUSE
        ApplyStatus.DUPLICATE -> Step.ALREADY
    }

    enum class Msg {
        /** APPLIED: the caller keeps its own behaviour (no toast / its own "Done"). */
        NONE,
        UNKNOWN_ALARM, DELETED, PAST_DATE, BAD_TIME, BAD_DATE, NOT_ALLOWED, NOTHING_TO_SKIP, ALREADY_SKIPPING, TOO_MANY,
        /** Any other refusal: "Wakelu didn't make that change." */
        GENERIC,
        /** DUPLICATE of an applied (or unknown-status) request: "Already done — nothing changed". */
        DUP_DONE,
        /** DUPLICATE of a refused request. */
        DUP_REFUSED,
        /** DUPLICATE of a request still waiting for the user's OK. */
        DUP_WAITING,
        /** NEEDS_APPROVAL that couldn't be put in front of them. */
        WAITING,
        /** F6 (N2): DUPLICATE of a request that was waiting for the user's OK, but whose confirm window has passed (nothing
         *  can give that OK any more): "That request expired — nothing changed." */
        DUP_EXPIRED,
        /** F6 (S1): a request on the confirm screen that was no longer waiting when the user answered (no result came back). */
        EXPIRED,
    }

    /** [waitingLive] (F6, N2) = for a DUPLICATE "dup:NEEDS_APPROVAL": whether that earlier request can still be
     *  answered ([waitingLive] on the log); false → [Msg.DUP_EXPIRED]. Ignored for every other result. */
    fun message(status: ApplyStatus, reason: String, waitingLive: Boolean = true): Msg = when (status) {
        ApplyStatus.APPLIED -> Msg.NONE
        ApplyStatus.NEEDS_APPROVAL -> Msg.WAITING
        ApplyStatus.DUPLICATE -> when (reason) {
            "dup:REJECTED" -> Msg.DUP_REFUSED
            "dup:NEEDS_APPROVAL" -> if (waitingLive) Msg.DUP_WAITING else Msg.DUP_EXPIRED
            else -> Msg.DUP_DONE
        }
        ApplyStatus.REJECTED -> when {
            reason == "unknown-alarm" || reason == "bad:uuid" -> Msg.UNKNOWN_ALARM
            reason == "bad:uuid-deleted" -> Msg.DELETED
            reason == "bad:past-date" -> Msg.PAST_DATE
            reason == "bad:hour" || reason == "bad:minute" || reason == "bad:time" -> Msg.BAD_TIME
            reason == "bad:date" || reason == "bad:until" -> Msg.BAD_DATE
            reason == "nothing-to-skip" -> Msg.NOTHING_TO_SKIP
            reason == "already-skipping" -> Msg.ALREADY_SKIPPING
            reason == "limit:alarms" -> Msg.TOO_MANY
            reason.startsWith("guard:") || reason == "bad:by" || reason == "bad:sound" -> Msg.NOT_ALLOWED
            else -> Msg.GENERIC
        }
    }

    fun message(r: ApplyResult): Msg = message(r.status, r.reason)

    /** The result a confirm screen answering several requests reports: the first non-APPLIED one, else null (all
     *  applied, or nothing answered). */
    fun pick(results: List<ApplyResult>): ApplyResult? = results.firstOrNull { it.status != ApplyStatus.APPLIED }

    // ---------------------------------------------------------------- F6 (R5-delta2 S1 / N1 / N2)

    /** What the user is told after the user's answer on the confirm screen (one toast at most, F4 D5). */
    enum class Told {
        /** Nothing: Don't allow (the user's own answer), or Allow and every request went through (F4's quiet close). */
        QUIET,
        /** Allow, nothing went through, and a request came back with a reason: that result's own toast (F4). */
        RESULT,
        /** S1: Allow, and none of the requests was still waiting: "This request expired — nothing changed." */
        EXPIRED,
        /** N1: Allow, and some went through but not all: "Done 1 of 2 — the rest didn't go through: <why>". */
        MIXED,
    }

    /** [done] of [asked] requests applied. [first] = the result whose reason is told (RESULT; MIXED: null = the rest
     *  are no longer waiting, i.e. [Msg.EXPIRED]); [index] = its position on the screen (-1 = none). */
    data class After(val told: Told, val done: Int, val asked: Int, val first: ApplyResult?, val index: Int)

    /** The answer rule. [results] = one entry per request on the screen, in screen order; null = no result came back
     *  (the request was no longer waiting: older than X02Repo.APPROVAL_TTL_MS, lost when the app was closed under the
     *  screen, or already answered). A real reason is told before "expired" (nothing done: that result's own toast;
     *  some done: its reason after "the rest didn't go through"). Don't allow is never told (unchanged). Allow with
     *  nothing asked at all is told as expired, never a quiet close. */
    fun afterAnswer(allow: Boolean, results: List<ApplyResult?>): After {
        val asked = results.size
        val done = results.count { it?.status == ApplyStatus.APPLIED }
        val i = results.indexOfFirst { it != null && it.status != ApplyStatus.APPLIED }
        val first = if (i >= 0) results[i] else null
        val told = when {
            !allow -> Told.QUIET
            asked > 0 && done == asked -> Told.QUIET
            done > 0 -> Told.MIXED
            first != null -> Told.RESULT
            else -> Told.EXPIRED
        }
        return After(told, done, asked, first, i)
    }

    /** The reason a MIXED toast names after "the rest didn't go through": [After.first]'s message, or [Msg.EXPIRED]
     *  when the rest simply weren't waiting any more. */
    fun mixedWhy(a: After, waitingLive: Boolean = true): Msg =
        a.first?.let { message(it.status, it.reason, waitingLive) } ?: Msg.EXPIRED

    /** The confirm screen swaps to its expired card (only OK, no Allow) when it asked something and none of it is
     *  still waiting ([waiting] of [asked]). Some still waiting: the card stays; Allow answers those, and the post-Allow
     *  toast says what didn't go through. */
    fun allExpired(asked: Int, waiting: Int): Boolean = asked > 0 && waiting <= 0

    /** When the screen should look again (ms from [nowMs]): just after the LAST still-waiting request runs out
     *  (X02Repo.pendingRequest: expired once nowMs - createdAt > [ttlMs]), at least 0.5 s, at most [ttlMs] + 60.5 s
     *  (a request "from the future" after a clock change); window focus / resume re-checks in any case. */
    fun recheckIn(createdAts: List<Long>, nowMs: Long, ttlMs: Long): Long {
        val last = createdAts.maxOrNull() ?: return 500L
        return (last + ttlMs + 500L - nowMs).coerceIn(500L, ttlMs + 60_500L)
    }

    /** N2: a DUPLICATE whose earlier request was waiting for the user's OK. */
    fun isDupWaiting(r: ApplyResult): Boolean = r.status == ApplyStatus.DUPLICATE && r.reason == "dup:NEEDS_APPROVAL"

    /** N2: can the earlier request ExternalRun's dedupe matched for [by] + [rid] still be answered? It matches the
     *  LATEST (by, requestId) log entry that isn't an undo (as ExternalRun.run does); that must be a NEEDS_APPROVAL
     *  entry still pending (Changes.isPending: not decided) and inside the confirm window X02Repo.pendingRequest uses
     *  ([ttlMs], and not more than 1 min "in the future"). Anything else — matched only in the seen list, decided,
     *  older than [ttlMs] — is false: in 0.2 nothing can give that OK any more (Recent changes is read-only), so the user
     *  is told it expired, never "waiting". Pure; the backup format and the dedupe rule itself are unchanged. */
    fun waitingLive(log: ChangeLog, by: String, rid: String, nowMs: Long, ttlMs: Long): Boolean {
        if (rid.isEmpty()) return false
        val prev = log.entries.lastOrNull { it.undoes == 0L && it.by == by && it.requestId == rid } ?: return false
        if (prev.status != ApplyStatus.NEEDS_APPROVAL || prev.resolves != 0L) return false
        if (!Changes.isPending(log, prev.seq)) return false
        return nowMs - prev.at <= ttlMs && nowMs >= prev.at - 60_000L
    }

    /** The day an add link's one-off would ring, for its confirm line: its own [date] when it has one (shown as asked,
     *  even if it already passed — the pre-check refuses those first), else the first [hour]:[minute] after [nowMs]
     *  (today or tomorrow, as External's Add arms it). null for a repeating add ([days] != 0: the days are shown). */
    fun addDay(hour: Int, minute: Int, days: Int, date: LocalDate?, nowMs: Long, zone: ZoneId): LocalDate? = when {
        days != 0 -> null
        date != null -> date
        else -> DisplayRules.dayIfSwitchedOn(hour, minute, nowMs, zone)
    }

    /** 0.2.0 fix lane F5 (emulator QA NIT N5, zh-TW): the requester as the confirm title's subject
     *  (x02_dl_title「%1$s想要%2$s」). Chinese has no word spaces, so the zh template has none: 「連結想要新增…」, 「你想要…」.
     *  A name ending in a Latin letter or digit (another app's label, an agent's name) keeps the space Taiwan usage puts
     *  between Latin and Chinese, as 「Wakelu 無法使用這個連結。」 does: 「Tasker 想要…」. Not [zh]: unchanged (the EN
     *  template has its own spaces). */
    fun titleWho(who: String, zh: Boolean): String {
        val last = who.trimEnd().lastOrNull() ?: return who
        return if (zh && last.code < 0x80 && last.isLetterOrDigit()) who.trimEnd() + " " else who
    }
}
