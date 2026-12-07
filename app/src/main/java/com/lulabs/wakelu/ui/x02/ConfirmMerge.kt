package com.lulabs.wakelu.ui.x02

/*
 * 0.2.0 fix lane F8 (open issue from F6): a second confirm request while the confirm screen is already open.
 * DeepLinkConfirmActivity is singleTop and X02Nav starts it with FLAG_ACTIVITY_NEW_TASK, so a second X02Nav.confirm /
 * confirmAll (a second confirm-first link a few seconds later, a SET_ALARM / DISMISS_ALARM from another app) is handed
 * to the open screen's onNewIntent instead of a new screen. Before F8 that request was ignored and waited unseen until it
 * expired. These are the pure rules the screen follows (no Android, no clock; App2Test group "f8-merge"):
 *  - [tokensOf]: the requests an intent carries (the same rule onCreate uses);
 *  - [mergeTokens] / [added]: screen order — the requests already on the card first, as they are, then the new ones;
 *    a request already on the card (or already handed on) is never listed twice;
 *  - [plan]: what the screen does with the new requests (keep / merge into the card / hand them to a fresh screen);
 *  - [merged]: the card's request list after a merge (aligned token + request lists);
 *  - [rearm]: Allow is re-armed after the card changed, so a tap aimed at the old card can't approve the new list.
 * Safety rule: a request that needs the user's OK is never dropped unseen, and an answer is never given to a request the user hasn't
 * seen on the card the user answered.
 * 0.2.0 fix lane F16 (emulator QA vc13 S-2; App2Test group "f16-s2"): the card only ever lists requests Allow can still
 * carry out. A card left in the background past a request's 10 minutes used to keep that dead request — as its headline,
 * with its "Asked at" — when a new request merged in (Allow then said "Done 2 of 3 — … the request expired").
 *  - [afterMerge] / [afterRecheck]: on a merge (onNewIntent) and on every re-check (resume, window focus, the timer) the
 *    requests that are no longer waiting leave the card; some left → the card is rebuilt ([Show.REBUILD]: note + Allow
 *    re-armed like a merge), none left → the expired card ([Show.EXPIRED]), nothing changed → [Show.SAME];
 *  - [note] / [noteText]: what the rebuilt card says (requests added / an earlier one expired / both);
 *  - [recheckIn]: the screen looks again just after the FIRST of its requests runs out (it used to wait for the last).
 * The headline and "Asked at" belong to the first request left on the card; the saved state holds the card's tokens.
 * 0.3.0 fix lane FX1 (emulator QA vc14 F16 item 5; App2Test group "fx1-rid"): a repeat of a request with the same
 * request id ("rid") from the same caller is the SAME request (External's dedupe contract: (by, requestId)), so the card
 * lists it once and Allow counts it once. Before FX1 a confirm-first link repeated with its rid was registered again
 * under a new token (it lives in memory until answered, so External's log-based dedupe can't see it), listed twice
 * ("Also: add 8:25 AM · QA-P4r" under the same headline, Allow re-armed) and deduped only at Allow ("Done 1 of 2 — the
 * rest didn't go through: already done earlier", although everything the user asked for happened).
 *  - [twinOf]: X02Repo.requestFor hands out the waiting request's OWN token for such a repeat, so the open card gets a
 *    request it already lists (onNewIntent → [plan] KEEP: no rebuild, no re-arm, no flicker);
 *  - [ridKey] + the key of [afterMerge] / [afterRecheck] / [dedupeByRid] (also onCreate's list): any two waiting
 *    requests with the same non-empty (by, rid) that still reach the card (one confirm-first link and one logged
 *    NEEDS_APPROVAL request reusing that rid) are listed once, in the first one's place — the logged one when there is
 *    one (only it can still go through: External answers the other DUPLICATE). A request without a rid is never
 *    merged with another (two identical rid-less links are two requests, as designed in F8).
 */
object ConfirmMerge {
    /** The requests an intent into the confirm screen carries: the EXTRA_TOKENS list when there is one, else the single
     *  EXTRA_TOKEN; null / empty tokens dropped, a repeated token kept once (its first place). */
    fun tokensOf(list: List<String?>?, single: String?): List<String> =
        (list ?: listOf(single)).filterNotNull().filter { it.isNotEmpty() }.distinct()

    /** The tokens of [incoming] that are not in [old] yet, in their own order, each once. */
    fun added(old: List<String>, incoming: List<String>): List<String> =
        incoming.filter { it.isNotEmpty() && it !in old }.distinct()

    /** Screen order after a merge: [old] first, unchanged, then [added]. */
    fun mergeTokens(old: List<String>, incoming: List<String>): List<String> = old + added(old, incoming)

    enum class Act {
        /** Nothing new (empty, or every request is already on the card / already handed on): the screen stays as it is. */
        KEEP,
        /** The new requests join this card (it is rebuilt, and Allow is re-armed). */
        MERGE,
        /** This screen already answered (it is closing): a fresh confirm screen for the new requests only. */
        RELAUNCH,
    }

    /** [added] = the new requests (see [added]); [keepOld] (MERGE only) = the requests already on the card stay listed. */
    data class Plan(val act: Act, val added: List<String>, val keepOld: Boolean)

    /** What the open screen does with [incoming] requests. [old] = every token the screen already holds (the card's
     *  requests, plus any it already handed on to a fresh screen, so the same intent delivered twice can't loop).
     *  - nothing new → KEEP;
     *  - [decided] (answered, closing — or closing for any other reason) → RELAUNCH with the new ones only: the answer
     *    given on this screen covered exactly the requests it showed, never one that arrived after;
     *  - [expired] (the card says "This request expired", only OK) → MERGE without the old requests (none of them can
     *    be answered any more, and the card already told them so): the new requests get a normal card;
     *  - else → MERGE keeping every old request where it is ([merged]); F16: [afterMerge] then drops each old one that
     *    ran out meanwhile (it no longer stays listed — the card only lists what Allow can still carry out). */
    fun plan(decided: Boolean, expired: Boolean, old: List<String>, incoming: List<String>): Plan {
        val add = added(old, incoming)
        return when {
            add.isEmpty() -> Plan(Act.KEEP, emptyList(), true)
            decided -> Plan(Act.RELAUNCH, add, true)
            expired -> Plan(Act.MERGE, add, false)
            else -> Plan(Act.MERGE, add, true)
        }
    }

    /** The card after a merge. [tokens] / [items] are aligned (one request per token, screen order); [changed] = the
     *  card must be rebuilt; [earlierExpired] = the dead requests of an expired card were replaced (the new card says
     *  "An earlier request expired — nothing changed."). */
    data class Merged<T>(val tokens: List<String>, val items: List<T>, val changed: Boolean, val earlierExpired: Boolean)

    /** Apply a MERGE [plan] to the card's [oldTokens] / [oldItems] (aligned when the card is a normal one; an expired
     *  card may hold tokens without items). [fresh] = each added token with its request, null = it is not waiting
     *  (expired / unknown) — such a token is not listed, the same as onCreate does with a dead token next to a live
     *  one. No live new request (or not a MERGE plan) → the card unchanged. */
    fun <T> merged(plan: Plan, oldTokens: List<String>, oldItems: List<T>, fresh: List<Pair<String, T?>>): Merged<T> {
        val live = ArrayList<Pair<String, T>>()
        for ((t, item) in fresh) if (item != null && t.isNotEmpty() && t !in oldTokens && live.none { it.first == t }) live.add(t to item)
        if (plan.act != Act.MERGE || live.isEmpty()) return Merged(oldTokens, oldItems, false, false)
        return if (plan.keepOld) Merged(oldTokens + live.map { it.first }, oldItems + live.map { it.second }, true, false)
        else Merged(live.map { it.first }, live.map { it.second }, true, oldTokens.isNotEmpty())
    }

    /** F9 NIT-4 (review R5-delta3): the arming delay of Allow after a MERGE (instead of ConfirmGate.DELAY_MS = 500 ms on
     *  a first show): after a merge the finger is usually already on its way to Allow, and the added request can be an
     *  off / silence. The screen keeps this delay for the rest of its life (also after a later focus gain: stricter);
     *  a recreated screen (rotation) starts again at DELAY_MS, like any first show of the whole card. */
    const val MERGE_DELAY_MS = 1000L

    /** ConfirmGate's focus mark after the card was rebuilt with new requests: if the window has focus, the arming delay
     *  ([MERGE_DELAY_MS] after a merge, F9) starts again NOW, so an Allow tap aimed at the old card — pressed or clicked
     *  just before or within the delay after the swap — can't approve the new list; without focus 0 = not armed until
     *  the next focus gain (onWindowFocusChanged sets the mark then, as before). */
    fun rearm(hasFocus: Boolean, nowUptime: Long): Long = if (hasFocus && nowUptime > 0L) nowUptime else 0L

    // ---------------------------------------------------------------- F16 (emulator QA vc13 S-2)

    /** F16: what the screen does with its card once it knows which of its requests are still waiting. */
    enum class Show {
        /** The list is the same (or nothing is listed: the expired card stays): no rebuild, Allow is not re-armed. */
        SAME,
        /** The list changed: the card is rebuilt with [Card.tokens] / [Card.items] and [Card.note], and Allow is re-armed
         *  exactly like a merge ([rearm] + [MERGE_DELAY_MS], the gesture under way blocked). */
        REBUILD,
        /** Nothing on the card is still waiting: the expired card ("This request expired", only OK), as F6. */
        EXPIRED,
    }

    /** F16: the note under the requests of a rebuilt card. */
    enum class Note {
        /** No note. */
        NONE,
        /** Requests joined and none left: "A new request was added — check them all before you allow." (F8) */
        ADDED,
        /** Requests that ran out left and none joined: "An earlier request expired — nothing changed." (F8's line) */
        EXPIRED,
        /** Both in the same merge: the two lines, the expired one first. */
        EXPIRED_ADDED,
    }

    /** F16: [dropped] = a request left the card because it ran out (or the expired card's dead ones made way);
     *  [added] = a new request joined it. */
    fun note(dropped: Boolean, added: Boolean): Note = when {
        dropped && added -> Note.EXPIRED_ADDED
        dropped -> Note.EXPIRED
        added -> Note.ADDED
        else -> Note.NONE
    }

    /** F16: the text of [n] from the two F8 lines ([added] = x02f8_added, [earlierExpired] = x02f8_earlier_expired); both
     *  → one line each, the expired one first (what happened, then what to do). null = no note. */
    fun noteText(n: Note, added: String, earlierExpired: String): String? = when (n) {
        Note.NONE -> null
        Note.ADDED -> added
        Note.EXPIRED -> earlierExpired
        Note.EXPIRED_ADDED -> earlierExpired + "\n" + added
    }

    /** F16: the card to show. [tokens] / [items] aligned, screen order (only the requests still waiting when [show] is
     *  [Show.REBUILD]; for [Show.SAME] / [Show.EXPIRED] the input card as it was — the screen keeps its own). The headline
     *  and "Asked at" belong to [items]' first; the saved state (STATE_TOKENS) is [tokens]. */
    data class Card<T>(val show: Show, val tokens: List<String>, val items: List<T>, val note: Note)

    /** F16: re-check (resume, window focus, the timer just after a request runs out). [tokens] / [items] = the card now
     *  (aligned; empty [items] = the expired card or nothing listed → [Show.SAME]); [waiting] = the tokens still waiting
     *  right now (X02Host.pendingApproval != null). None waiting → [Show.EXPIRED] (LinkFeedback.allExpired); all
     *  waiting → [Show.SAME]; else [Show.REBUILD] with only the waiting ones, in their order, and [Note.EXPIRED]. */
    fun <T> afterRecheck(tokens: List<String>, items: List<T>, waiting: Set<String>): Card<T> =
        card(tokens, tokens, items, waiting) { "" }

    /** FX1: [afterRecheck] with the card's [key] ([ridKey] of each request): of the requests still waiting, a later one
     *  with the same non-empty key as an earlier one is not listed ([dedupeByRid]) — it is the same request, so it
     *  neither counts as expired nor as new. (JVM name afterRecheckKeyed: the F16 tests find the 3-argument rule by
     *  its name.) */
    @JvmName("afterRecheckKeyed")
    fun <T> afterRecheck(tokens: List<String>, items: List<T>, waiting: Set<String>, key: (T) -> String): Card<T> =
        card(tokens, tokens, items, waiting, key)

    /** F16: after a MERGE [plan]'s [merged] card [m] (the old requests kept where they were, the new waiting ones
     *  appended; or, after the expired card, only the new ones). [oldTokens] = the card's tokens before the merge;
     *  [waiting] = the tokens still waiting right now (the old ones re-read, the new ones as just read). Every request
     *  that is no longer waiting leaves the card: some left → [Show.REBUILD] with [note] (dropped, added) — a merge that
     *  also dropped requests says both; none left → [Show.EXPIRED]; the same list as before → [Show.SAME] (also when no
     *  new request was waiting and nothing ran out, or the expired card got nothing new). */
    fun <T> afterMerge(m: Merged<T>, oldTokens: List<String>, waiting: Set<String>): Card<T> =
        card(oldTokens, m.tokens, m.items, waiting) { "" }

    /** FX1: [afterMerge] with the card's [key] ([ridKey] of each request): of the requests still waiting, a later one
     *  with the same non-empty key as an earlier one is not listed (it is the same request); a new request that only
     *  repeats one already on the card therefore leaves the card [Show.SAME] (no rebuild, no re-arm, no "added" note).
     *  (JVM name afterMergeKeyed, as [afterRecheck].) */
    @JvmName("afterMergeKeyed")
    fun <T> afterMerge(m: Merged<T>, oldTokens: List<String>, waiting: Set<String>, key: (T) -> String): Card<T> =
        card(oldTokens, m.tokens, m.items, waiting, key)

    private fun <T> card(oldTokens: List<String>, tokens: List<String>, items: List<T>, waiting: Set<String>,
                         key: (T) -> String): Card<T> {
        if (items.isEmpty()) return Card(Show.SAME, tokens, items, Note.NONE)
        val listed = tokens.zip(items)
        // FX1: the waiting ones, each request once ([dedupeByRid]; with the default key nothing is merged: F16 as is)
        val left = dedupeByRid(listed.filter { it.first in waiting }) { key(it.second) }
        if (LinkFeedback.allExpired(listed.size, left.size)) return Card(Show.EXPIRED, tokens, items, Note.NONE)
        val leftTokens = left.map { it.first }
        if (leftTokens == oldTokens) return Card(Show.SAME, tokens, items, Note.NONE)
        // FX1: an old request that is still waiting but not listed any more was folded into its twin (same request) —
        // it didn't run out; and a twin that took its place isn't a new request. Without a key both sets are empty.
        val listedTokens = listed.map { it.first }.toSet()
        val oldKeys = listed.filter { it.first in oldTokens && it.first in waiting }.map { key(it.second) }.filter { it.isNotEmpty() }.toSet()
        val dropped = oldTokens.any { it !in leftTokens && !(it in waiting && it in listedTokens) }
        val added = left.any { (t, item) -> t !in oldTokens && key(item).let { k -> k.isEmpty() || k !in oldKeys } }
        return Card(Show.REBUILD, leftTokens, left.map { it.second }, note(dropped, added))
    }

    // ---------------------------------------------------------------- FX1 (emulator QA vc14 F16 item 5)

    /** FX1: the token prefix of a request held by the change log (X02Repo.tokenOf: "seq:<log seq>", an outside change
     *  that already asked for approval); other tokens are confirm-first links kept in memory (X02Repo.requestFor). */
    const val LOGGED_PREFIX = "seq:"

    fun logged(token: String): Boolean = token.startsWith(LOGGED_PREFIX)

    /** FX1: what makes two requests the same one — External's dedupe key (by, requestId) (ExternalRun.run: a second
     *  request from the same caller with the same non-empty id is DUPLICATE, whatever it asks). "" = no request id:
     *  never the same as another request. (Length-prefixed, so no two (by, rid) pairs share a key.) */
    fun ridKey(by: String, rid: String): String = if (rid.isEmpty()) "" else "${by.length}:$by|$rid"

    /** FX1: [listed] (token, request) in card order with each request once: a later entry whose non-empty [key] an
     *  earlier one already has is the same request and is not listed. When one of the twins is held by the change log
     *  ([logged]) it is the one listed, in the first twin's place: External sends the other one to it as DUPLICATE
     *  anyway, so only the logged one can still be carried out by Allow. Entries with key "" are all kept. Never
     *  empties a non-empty list; order otherwise kept. */
    fun <T> dedupeByRid(listed: List<Pair<String, T>>, key: (Pair<String, T>) -> String): List<Pair<String, T>> {
        val out = ArrayList<Pair<String, T>>()
        val at = HashMap<String, Int>()
        for (e in listed) {
            val k = key(e)
            val i = if (k.isEmpty()) null else at[k]
            when {
                i == null -> { if (k.isNotEmpty()) at[k] = out.size; out.add(e) }
                logged(e.first) && !logged(out[i].first) -> out[i] = e
                else -> Unit
            }
        }
        return out
    }

    /** FX1: one confirm-first request kept in memory (X02Repo's pending map): [key] = [ridKey] of it. */
    data class Waiting(val token: String, val key: String, val createdAt: Long)

    /** FX1: X02Repo.requestFor's rule for a confirm-first link repeated with its request id while the first is still
     *  waiting: the token of that waiting request (the oldest, so its 10 minutes aren't extended), or null (no id, or
     *  none waiting: a new request). The repeat then reaches the open card as a request it already lists ([plan] KEEP:
     *  no rebuild, no re-arm), or opens the card again for it when that screen was closed. */
    fun twinOf(waiting: List<Waiting>, key: String): String? =
        if (key.isEmpty()) null else waiting.filter { it.key == key }.minByOrNull { it.createdAt }?.token

    /** F16: when the screen looks again (ms from [nowMs]): just after the FIRST of its waiting requests runs out
     *  ([createdAts] = theirs), so a dead one never stays listed while another is still waiting (F6 looked only after
     *  the last). Same bounds as LinkFeedback.recheckIn (≥ 0.5 s, ≤ [ttlMs] + 60.5 s; none → 0.5 s). */
    fun recheckIn(createdAts: List<Long>, nowMs: Long, ttlMs: Long): Long =
        LinkFeedback.recheckIn(listOfNotNull(createdAts.minOrNull()), nowMs, ttlMs)
}
