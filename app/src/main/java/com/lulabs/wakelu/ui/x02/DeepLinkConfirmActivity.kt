package com.lulabs.wakelu.ui.x02

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.lulabs.wakelu.R
import com.lulabs.wakelu.alarm.X02Entry
import com.lulabs.wakelu.backup.ApplyResult
import com.lulabs.wakelu.data.X02Repo
import com.lulabs.wakelu.ui.kit.Haptics
import com.lulabs.wakelu.ui.kit.Ui
import com.lulabs.wakelu.ui.kit.Ui.MATCH
import com.lulabs.wakelu.ui.kit.Ui.WRAP
import com.lulabs.wakelu.ui.kit.Ui.dp
import com.lulabs.wakelu.ui.kit.Ui.lp
import com.lulabs.wakelu.ui.kit.Ui.margins
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate

/*
 * Guard-rail confirm (0.2, lane U draft; SPEC_0.2.md §7 + COORD_LOG guard rail). Dialog-style card over a scrim:
 *   "Tasker wants to turn off 6:30 AM · Gym"
 *   "Nothing changes unless you allow it." (+ "Asked 9:03 AM")
 *   [Don't allow]  [Allow]       ← default focus on Don't allow; Allow is red when the change can stop or move a ring
 * Back / tap outside = Don't allow (the safe answer; the token is consumed either way). NOT shown over the lock screen
 * (no showWhenLocked): approving needs the unlocked phone. Allow ignores touches while another window covers it
 * (filterTouchesWhenObscured) so an overlay can't trick the tap, and (R5 N4) ignores taps for ~500 ms after the window
 * gains focus (re-armed on every focus gain) so a confirm popped up under a tap already in progress can't take it.
 * F4 (emulator QA E4 / E5): a deep link only gets here after its dry run said Allow could carry it out (DeepLinkActivity
 * + X02Repo.preCheck); an add's day is the requested date itself (LinkFeedback.addDay); after Allow, a request that
 * still didn't go through (changed meanwhile, already done) is told with a toast (X02Entry.resultText).
 * F6 (R5-delta2 S1 / N1): never a silent close after Allow. Allow on requests that are no longer waiting (older than
 * X02Repo.APPROVAL_TTL_MS = 10 min, or lost when the app was closed under this screen) says "This request expired —
 * nothing changed" (it used to close exactly like a change that went through); a partial answer says "Done 1 of 2 —
 * the rest didn't go through: …" (LinkFeedback.afterAnswer, X02Entry.answerText; still one toast). The screen also
 * re-checks its requests whenever it comes back to the front (resume, window focus) and just after the last one runs
 * out; when none is left it swaps to an expired card with only OK, so it never offers a dead Allow.
 * F8 (F6's open issue): the screen is singleTop and started with FLAG_ACTIVITY_NEW_TASK, so a second confirm request
 * while it is open (another confirm-first link a few seconds later, SET_ALARM / DISMISS_ALARM from another app) comes to
 * onNewIntent — it used to be ignored there and wait unseen until it expired. Now the new requests join the card (old
 * first, ConfirmMerge), with a note "A new request was added — check them all before you allow.", Allow is re-armed
 * (its 500 ms start again from the swap) so a tap aimed at the old card can't approve the new list, and an expired card
 * makes way for the new requests ("An earlier request expired — nothing changed."). A screen that already answered
 * hands the new requests to a fresh confirm screen. The card's list survives a recreated screen (saved state).
 * F16 (emulator QA vc13 S-2): the card only ever lists requests Allow can still carry out. On a merge and on every
 * re-check (resume, window focus, the timer just after the FIRST request runs out) the requests that are no longer
 * waiting leave the card (ConfirmMerge.afterMerge / afterRecheck): some left → the card is rebuilt with a note ("An
 * earlier request expired — nothing changed.", plus "A new request was added — …" when one joined in the same merge) and
 * Allow is re-armed like a merge; none left → the expired card. The headline and "Asked at" are the first request left;
 * the saved state holds exactly the card's tokens. (Before F16 a card left in the background past 10 minutes kept its
 * dead request as the headline when a new one merged in; Allow then said "Done 2 of 3 — … the request expired".)
 * FX1 (0.3.0; emulator QA vc16 FIND-1, vc14 F16 item 5 + OBS-5): (1) the card fits any screen: the request list and the
 * info (note, body, "Asked at") scroll in their own regions and the buttons are pinned below them (ConfirmCardColumn +
 * CardFit.split; ConfirmCardFit.kt), so the note, Allow and Don't allow stay on screen with 17 requests, at font 2.0 and
 * in landscape; (2) a request repeated with its request id is listed once (X02Repo.requestFor hands out the waiting
 * request's own token; the card also folds any two waiting requests with the same (by, rid): ConfirmMerge.dedupeByRid,
 * keyOf); (3) the screen's task is a normal Recents task (manifest: no excludeFromRecents; autoRemoveFromRecents,
 * persistNever) so opening the Sunrise / ring / "Still up?" screen no longer removes a card waiting in the background
 * (Android keeps only the newest of the tasks that are hidden from Recents), and an answered card leaves Recents with
 * its task (finishAndRemoveTask).
 * Manifest theme: @android:style/Theme.Translucent.NoTitleBar (the card draws itself in Wakelu's colours).
 */
class DeepLinkConfirmActivity : Activity() {
    private var host: X02Host? = null
    private var token: String? = null
    private var tokens: List<String> = emptyList()
    /** F6: the requests on this screen, in the order of [tokens]. */
    private var pendings: List<X02Pending> = emptyList()
    private var decided = false
    /** F6 (S1): the card says "This request expired" (only OK); answering it closes the screen and answers nothing. */
    private var expired = false
    private val recheckR = Runnable { recheck() }
    private var backCb: Any? = null
    /** R5 N4: uptime (SystemClock.uptimeMillis, the MotionEvent clock) of the last window-focus gain; 0 = no focus. */
    private var focusAt = 0L
    /** F9 NIT-4: how long after [focusAt] Allow is armed: ConfirmGate.DELAY_MS (500 ms) on a first show,
     *  ConfirmMerge.MERGE_DELAY_MS (1000 ms) once a merge rebuilt the card (kept for this screen: stricter). */
    private var armDelay = ConfirmGate.DELAY_MS
    /** R5 N4: the current Allow gesture started before Allow was armed (or while obscured): ignore it to its end. */
    private var allowBlocked = false
    /** F8: between onResume and onPause (F6's re-check timer runs only then). */
    private var resumed = false
    /** F8: requests that arrived after this screen answered, already handed on to a fresh confirm screen. */
    private val relaunched = ArrayList<String>()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // R5 N4: re-arm on EVERY focus gain (first show, back from the shade / another window); lost focus = not armed.
        focusAt = if (hasFocus) android.os.SystemClock.uptimeMillis() else 0L
        // F6 (S1): back in front (unlocked, shade closed, another app left): is anything on this screen still waiting?
        if (hasFocus) recheck()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = X02Host.of(this)
        token = intent?.getStringExtra(X02Nav.EXTRA_TOKEN)
        val h = host
        // R5c N-3: one screen for several requests (a DISMISS_ALARM matching several of the user's alarms) — EXTRA_TOKENS;
        // Allow / Don't allow answers all of them. A single EXTRA_TOKEN works as before.
        // F8: a recreated screen (rotation, dark mode, the app closed in the background) lists the card it had, including
        // requests merged in by onNewIntent (saved state; the intent only holds the first request).
        val fromIntent = ConfirmMerge.tokensOf(intent?.getStringArrayListExtra(X02Nav.EXTRA_TOKENS), token)
        val saved = savedInstanceState?.getStringArrayList(STATE_TOKENS)
        val all = if (saved == null) fromIntent else ConfirmMerge.mergeTokens(ConfirmMerge.tokensOf(saved, null), fromIntent)
        // FX1: each request once (a waiting request reached under two tokens with the same (by, rid) is the same one)
        val ps = if (h == null) emptyList() else ConfirmMerge.dedupeByRid(all.mapNotNull { tk ->
            (try { h.pendingApproval(this, tk) } catch (e: Throwable) { null })?.let { tk to it }
        }) { keyOf(it.second) }
        // F6 (S1): requests were passed but none is still waiting — expired, or lost when the app was closed under this
        // screen (a link's request lives in memory only, so the recreated screen finds nothing). Say so on the expired
        // card instead of closing silently. Nothing asked / no host: nothing to tell, close as before.
        if (ps.isEmpty() && (h == null || all.isEmpty())) { finishAndRemoveTask(); return }   // FX1: its own task leaves too
        window.setDecorFitsSystemWindows(false)
        if (ps.isEmpty()) {
            tokens = all
            showExpired()
            registerBack()
            return
        }
        tokens = ps.map { it.first }
        pendings = ps.map { it.second }
        setContentView(build(pendings))
        registerBack()
        // 1.0 FXB (QE2b NIT-3): the card's own Recents task (taskAffinity "") says what it is — "Wakelu · Waiting for
        // your OK" / 「晨曦時鐘 · 等你確認」 — instead of a second plain "Wakelu" next to the app's own task.
        try { setTaskDescription(waitingTask()) } catch (t: Throwable) { }
    }

    @Suppress("DEPRECATION")   // the label-only constructor, for API 31-32 (Builder is API 33+)
    private fun waitingTask(): android.app.ActivityManager.TaskDescription {
        val label = getString(R.string.x02_dot, getString(R.string.app_name), getString(R.string.x10b_task_waiting))
        return if (Build.VERSION.SDK_INT >= 33) android.app.ActivityManager.TaskDescription.Builder().setLabel(label).build()
        else android.app.ActivityManager.TaskDescription(label)
    }

    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = android.window.OnBackInvokedCallback { decide(false) }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCb = cb
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        recheck()   // F6 (S1): e.g. unlocked after the 10 minutes ran out (window focus re-checks again right after)
    }

    override fun onPause() {
        resumed = false
        window.decorView.removeCallbacks(recheckR)
        super.onPause()
    }

    /** F8: the card's requests (with any merged in) survive a recreated screen; onCreate reads them back. F16: [tokens]
     *  is exactly the card's list (requests that ran out have left it; the expired card keeps F6's tokens). */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_TOKENS, ArrayList(tokens))
    }

    /** F8: another confirm request while this screen is open (singleTop + FLAG_ACTIVITY_NEW_TASK deliver it here, not to
     *  a new screen; it used to be ignored and wait unseen until it expired). ConfirmMerge.plan decides:
     *   - nothing new (a repeat of a request already on the card): the card stays;
     *   - this screen already answered (closing): a fresh confirm screen for the new requests only — the answer given
     *     here covered exactly the requests the card showed;
     *   - else the new requests still waiting join the card after the old ones (on the expired card they replace the dead
     *     ones), the card is rebuilt with a note, and Allow is re-armed: its delay starts again from the swap, 1000 ms
     *     after a merge (F9 NIT-4: ConfirmMerge.MERGE_DELAY_MS; a first show keeps ConfirmGate.DELAY_MS = 500 ms)
     *     (no focus: not armed until the next focus gain), so a tap aimed at the old card can't approve the new list.
     *     Don't allow keeps the keyboard focus. F6's re-check runs again for the merged list.
     *  F16 (QA vc13 S-2): every old request that ran out meanwhile (the card may have sat in the background past its
     *  10 minutes) leaves the card in the same step (ConfirmMerge.afterMerge): the note then says both "An earlier
     *  request expired — nothing changed." and "A new request was added — …"; nothing left waiting → the expired card. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val incoming = ConfirmMerge.tokensOf(intent?.getStringArrayListExtra(X02Nav.EXTRA_TOKENS), intent?.getStringExtra(X02Nav.EXTRA_TOKEN))
        val plan = ConfirmMerge.plan(decided || isFinishing, expired, tokens + relaunched, incoming)
        when (plan.act) {
            ConfirmMerge.Act.KEEP -> return
            ConfirmMerge.Act.RELAUNCH -> {
                relaunched.addAll(plan.added)
                X02Entry.confirmAll(applicationContext ?: this, plan.added)
                return
            }
            ConfirmMerge.Act.MERGE -> Unit
        }
        val h = host ?: return
        val fresh = plan.added.map { tk -> tk to (try { h.pendingApproval(this, tk) } catch (e: Throwable) { null }) }
        val m = ConfirmMerge.merged(plan, tokens, pendings, fresh)
        // F16: the old requests re-read now, the new ones as just read; the card keeps only what is still waiting.
        // FX1: a new request that only repeats one already on the card (same (by, rid)) is not listed again.
        val c = ConfirmMerge.afterMerge(m, tokens, waitingOf(tokens) + fresh.filter { it.second != null }.map { it.first }) { keyOf(it) }
        when (c.show) {
            ConfirmMerge.Show.SAME -> return   // nothing new is waiting and nothing ran out: the card stays as it is
            ConfirmMerge.Show.EXPIRED -> { showExpired(); return }
            ConfirmMerge.Show.REBUILD -> Unit
        }
        swap(c)
        if (resumed) recheck()   // else onResume re-checks (a new intent is followed by onResume)
    }

    /** F8 + F16: put [c]'s list on the card (a merge, or a re-check that dropped requests that ran out) with its note,
     *  and re-arm Allow before the new card can take a tap: a press already under way belongs to the old card. Its
     *  delay starts again from the swap, 1000 ms (F9 NIT-4: the finger may be on its way to Allow); no focus = not armed
     *  until the next focus gain. Don't allow keeps the keyboard focus. */
    private fun swap(c: ConfirmMerge.Card<X02Pending>) {
        window.decorView.removeCallbacks(recheckR)
        tokens = c.tokens
        pendings = c.items
        expired = false
        focusAt = ConfirmMerge.rearm(hasWindowFocus(), android.os.SystemClock.uptimeMillis())
        armDelay = ConfirmMerge.MERGE_DELAY_MS   // F9 NIT-4: 1000 ms after a merge (the finger may be on its way to Allow)
        allowBlocked = true
        val note = ConfirmMerge.noteText(c.note, getString(R.string.x02f8_added), getString(R.string.x02f8_earlier_expired))
        setContentView(build(pendings, note))
    }

    /** F16: which of [ts] are still waiting right now (X02Host.pendingApproval; a failed read = not waiting). */
    private fun waitingOf(ts: List<String>): Set<String> {
        val h = host ?: return emptySet()
        return ts.filter { tk -> (try { h.pendingApproval(this, tk) } catch (e: Throwable) { null }) != null }.toSet()
    }

    /** FX1: the request's identity for the card (External's dedupe key (by, requestId); "" = no request id). */
    private fun keyOf(p: X02Pending): String = ConfirmMerge.ridKey(p.by, p.change.requestId)

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) (backCb as? android.window.OnBackInvokedCallback)?.let {
            try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } catch (e: Exception) { }
        }
        super.onDestroy()
    }

    @Deprecated("API 31/32 path; API 33+ uses the OnBackInvokedCallback")
    override fun onBackPressed() { decide(false) }

    /** [note] (F8): after a merge, one line under the requests ("A new request was added — check them all before you
     *  allow." / "An earlier request expired — nothing changed."; F16: both, one per line, when a merge also dropped a
     *  request that ran out; that line alone after a re-check dropped one), also announced by TalkBack as the card's pane
     *  title. F16: [list] holds only requests still waiting, so the headline and "Asked at" are the first of those. */
    private fun build(list: List<X02Pending>, note: String? = null): View {
        val c = this
        val p = list.first()
        val zone = host?.zone() ?: java.time.ZoneId.systemDefault()
        // F4: the same case-insensitive, non-Test lookup External uses (StoreData.alarmByUuid), so the line names the
        // alarm the request will act on.
        fun targetOf(q: X02Pending): com.lulabs.wakelu.engine.Alarm? = X02Fmt.targetUuid(q.change).takeIf { it.isNotEmpty() }?.let { u ->
            try { host?.store(c)?.alarmByUuid(u) } catch (e: Throwable) { null }
        }
        val target = targetOf(p)
        val root = FrameLayout(c)
        root.setBackgroundColor(Ui.color(c, R.color.x02_scrim))
        root.setOnClickListener { decide(false) }
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        Ui.padForInsets(root)

        // FX1 (QA vc16 FIND-1): the card = [requests] / [info] (each scrolls when it has to) / [buttons] (pinned).
        val card = cardColumn()
        val requests = Ui.vbox(c)
        val info = Ui.vbox(c)
        // F5 (emulator QA N5): zh「連結想要…」 with no word space; a Latin-ending name keeps its space (LinkFeedback.titleWho)
        val zh = resources.configuration.locales[0].language == "zh"
        val who = LinkFeedback.titleWho(X02Fmt.who(c, p.by), zh)
        val what = X02Fmt.request(c, p.change, target, LocalDate.now(zone), zone)
        val title = Ui.text(c, getString(R.string.x02_dl_title, who, what), 20f, R.color.db_text, 600).apply {
            isAccessibilityHeading = true
        }
        requests.addView(title, lp(MATCH, WRAP))
        // R5c N-3: the other requests of the same screen, one line each ("Also: skip 8:00 AM · Gym").
        for (q in list.drop(1)) {
            val w = X02Fmt.request(c, q.change, targetOf(q), LocalDate.now(zone), zone)
            val line = if (q.by == p.by) getString(R.string.x02a_dl_also, w)
                else getString(R.string.x02_dl_title, LinkFeedback.titleWho(X02Fmt.who(c, q.by), zh), w)
            requests.addView(Ui.text(c, line, 16f, R.color.db_text, 500), lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))
        }
        // F8: the card changed under them (a request joined it, or replaced an expired one): say so before the body.
        // FX1: the note opens the pinned info part (always on screen under the list; the list scrolls instead).
        if (note != null) {
            info.addView(Ui.text(c, note, 15f, R.color.db_text, 600).apply { setLineSpacing(0f, 1.1f) }, lp(MATCH, WRAP))
            card.accessibilityPaneTitle = note
        }
        val silence = list.any { X02Fmt.canSilence(it.change) }
        val body = getString(if (silence) R.string.x02_dl_body_silence else R.string.x02_dl_body)
        info.addView(Ui.text(c, body, 15f, R.color.db_text_2, 400).apply { setLineSpacing(0f, 1.1f) },
            lp(MATCH, WRAP).margins(c, 0, if (note != null) 10 else 0, 0, 0))
        if (p.createdAt > 0) info.addView(Ui.text(c, getString(R.string.x02_dl_asked, Fmt.timeFull(c, p.createdAt, zone)),
            14f, R.color.db_text_2, 400), lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))

        val buttons = Ui.hbox(c)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val allow = Ui.textButton(c, getString(R.string.x02_dl_allow)) {
            // R5 N4: a click that isn't a touch (keyboard / switch access) is held to the same arming delay.
            if (ConfirmGate.armed(focusAt, android.os.SystemClock.uptimeMillis(), armDelay)) decide(true)
        }
        if (silence) allow.setTextColor(Ui.color(c, R.color.db_danger))
        allow.filterTouchesWhenObscured = true
        // R5c N-8: also drop touches that arrive while another window covers part of the screen (partially obscured).
        // R5 N4: and every gesture that starts before Allow is armed (~500 ms after the window gained focus; F9: 1000 ms
        // after a merge), so a confirm popped up under a tap the user is already making can't take that tap. "Don't allow"
        // stays live.
        allow.setOnTouchListener { _, ev ->
            val obscured = (ev.flags and (android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) allowBlocked = !ConfirmGate.armed(focusAt, ev.eventTime, armDelay)
            obscured || allowBlocked
        }
        val deny = Ui.tonalButton(c, getString(R.string.x02_dl_deny)) { decide(false) }
        deny.isFocusedByDefault = true
        buttons.addView(allow, lp(WRAP, WRAP).margins(c, 0, 0, 8, 0))
        buttons.addView(deny, lp(WRAP, WRAP))
        fillCard(card, requests, title, info, buttons)
        root.addView(card, cardLp())
        // TalkBack reads the window title (the request) when the card appears; keyboard focus starts on Don't allow.
        setTitle(title.text)
        deny.post { deny.requestFocus() }
        return root
    }

    private fun decide(allow: Boolean) {
        if (decided) return
        decided = true
        window.decorView.removeCallbacks(recheckR)
        // F6 (S1): the expired card answers nothing (no request on it is still waiting); OK / Back / outside just close.
        if (expired) { finishAndRemoveTask(); return }
        // R5c N-3: every request on this screen gets the same answer (each token is single use in X02Repo).
        // F6: one slot per request, in screen order; null = it was no longer waiting (expired / lost / already used).
        val results = ArrayList<ApplyResult?>()
        for (t in tokens) results.add(try { host?.resolveApproval(this, t, allow) } catch (e: Throwable) { null })
        val a = LinkFeedback.afterAnswer(allow, results)
        window.decorView.let { if (allow && a.done > 0) Haptics.confirm(it) else Haptics.reject(it) }
        // F4 (emulator QA E5) + F6 (R5-delta2 S1 / N1): after Allow ONE toast says what didn't go through — a refused or
        // repeated request its reason ("Wakelu couldn't do that: alarm not found"), requests no longer waiting "This
        // request expired — nothing changed. Try again.", a partial answer "Done 1 of 2 — the rest didn't go through:
        // …". Everything applied keeps today's quiet close. Don't allow = the user's own answer: no toast.
        if (allow) {
            val p = pendings.getOrNull(a.index)
            X02Entry.answerText(this, a, p?.change, p?.by)?.let { X02Entry.toast(this, it) }
        }
        finishAndRemoveTask()   // FX1: the card is a Recents task now — an answered one leaves Recents with it
    }

    /** F6 (R5-delta2 S1): are the requests on this screen still waiting? None → the expired card (only OK: Allow can't be
     *  tapped on a dead request). F16 (QA vc13 S-2): some → the ones that ran out leave the card (ConfirmMerge.afterRecheck:
     *  rebuilt with "An earlier request expired — nothing changed." and Allow re-armed like a merge; the headline and
     *  "Asked at" are then the first request left), all → the card stays. The screen looks again just after the FIRST
     *  request left runs out (ConfirmMerge.recheckIn) while it is in front. Allow still answers only what is on the card;
     *  a request that runs out between this look and the user's tap is told by the post-Allow toast, as before. */
    private fun recheck() {
        if (decided || expired || isFinishing || pendings.isEmpty()) return
        if (host == null) return
        val c = ConfirmMerge.afterRecheck(tokens, pendings, waitingOf(tokens)) { keyOf(it) }
        when (c.show) {
            ConfirmMerge.Show.EXPIRED -> { showExpired(); return }
            ConfirmMerge.Show.REBUILD -> swap(c)
            ConfirmMerge.Show.SAME -> Unit
        }
        val v = window.decorView
        v.removeCallbacks(recheckR)
        v.postDelayed(recheckR, ConfirmMerge.recheckIn(pendings.map { it.createdAt }, System.currentTimeMillis(), X02Repo.APPROVAL_TTL_MS))
    }

    private fun showExpired() {
        expired = true
        window.decorView.removeCallbacks(recheckR)
        setContentView(buildExpired())
    }

    /** F6 (S1): "This request expired / Requests wait 10 minutes for your OK. Nothing changed — try again." with only
     *  OK (focused). Back and a tap outside close it too; nothing is answered (no request is left to answer). */
    private fun buildExpired(): View {
        val c = this
        val root = FrameLayout(c)
        root.setBackgroundColor(Ui.color(c, R.color.x02_scrim))
        root.setOnClickListener { decide(false) }
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        Ui.padForInsets(root)
        val card = cardColumn()   // FX1: the same three parts as the request card (title / body scroll, OK pinned)
        val t = getString(R.string.x02f6_expired_title)
        val title = Ui.text(c, t, 20f, R.color.db_text, 600).apply { isAccessibilityHeading = true }
        val head = Ui.vbox(c)
        head.addView(title, lp(MATCH, WRAP))
        val mins = (X02Repo.APPROVAL_TTL_MS / 60_000L).toInt()
        val info = Ui.vbox(c)
        info.addView(Ui.text(c, getString(R.string.x02f6_expired_body, mins), 15f, R.color.db_text_2, 400).apply { setLineSpacing(0f, 1.1f) },
            lp(MATCH, WRAP))
        val buttons = Ui.hbox(c)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val ok = Ui.tonalButton(c, getString(R.string.ui_ok)) { decide(false) }
        ok.isFocusedByDefault = true
        buttons.addView(ok, lp(WRAP, WRAP))
        fillCard(card, head, title, info, buttons)
        root.addView(card, cardLp())
        // TalkBack: the swapped card is announced as a new pane; the window title follows it.
        card.accessibilityPaneTitle = t
        setTitle(t)
        ok.post { ok.requestFocus() }
        return root
    }

    /** FX1: the card itself — Ui.card's look (rounded surface, clipped) on a [ConfirmCardColumn], same padding as before. */
    private fun cardColumn(): ConfirmCardColumn {
        val c = this
        return ConfirmCardColumn(c).apply {
            background = Ui.round(c, Ui.color(c, R.color.db_surface), Ui.CARD_RADIUS)
            clipToOutline = true
            setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 16))
            isClickable = true   // taps on the card don't reach the scrim
        }
    }

    /** FX1: one part of the card that scrolls when [CardFit.split] cuts it: a fading edge at the cut (F7's sheet pattern)
     *  and a scrollbar (kept on screen while cut, ConfirmCardColumn). Natural height = its content: nothing changes when
     *  the card fits. */
    private fun part(content: View): android.widget.ScrollView = android.widget.ScrollView(this).apply {
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(this@DeepLinkConfirmActivity, 24))
        isVerticalScrollBarEnabled = true
        // 1.0 FXB (QE2b NIT-1: no scrollbar was seen on a cut list at font 1.0 / 1.5 / 2.0): an explicit thumb — 4 dp,
        // rounded, the app's secondary ink (db_text_off: 4.8:1 on the light card, night #84848D) — instead of the legacy
        // translucent theme's default; ConfirmCardColumn still keeps it on screen (no fading) while the part is cut.
        scrollBarSize = dp(this@DeepLinkConfirmActivity, 4)
        verticalScrollbarThumbDrawable = Ui.round(this@DeepLinkConfirmActivity, Ui.color(this@DeepLinkConfirmActivity, R.color.db_text_off), 2f)
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    /** FX1: [card] = [list] (scrolls; [head] = its headline, the least it keeps), 10 dp, [info] (scrolls, pinned under the
     *  list), 20 dp, [buttons] (pinned, never cut) — the gaps the card always had. */
    private fun fillCard(card: ConfirmCardColumn, list: View, head: View, info: View, buttons: View) {
        val c = this
        val ls = part(list); val inf = part(info)
        card.addView(ls, lp(MATCH, WRAP))
        card.addView(inf, lp(MATCH, WRAP).margins(c, 0, 10, 0, 0))
        card.addView(buttons, lp(MATCH, WRAP).margins(c, 0, 20, 0, 0))
        card.listScroll = ls; card.infoScroll = inf; card.buttons = buttons; card.head = head
    }

    /** FX1: the card's place: centred, as wide as before (screen - 32 dp, at most 400 dp), at most the window's height
     *  minus the system bars (root padding) and 12 dp above and below — the cap ConfirmCardColumn fits into. */
    private fun cardLp(): FrameLayout.LayoutParams {
        val c = this
        val w = Math.min(resources.displayMetrics.widthPixels - dp(c, 32), dp(c, 400))
        return FrameLayout.LayoutParams(w, WRAP, Gravity.CENTER).apply { topMargin = dp(c, 12); bottomMargin = dp(c, 12) }
    }

    private companion object {
        /** F8: saved-state key of the card's request tokens (screen order). */
        const val STATE_TOKENS = "com.lulabs.wakelu.state.CONFIRM_TOKENS"
    }
}

/** R5 N4 (pure, App2Test "confirm-gate"): Allow on the confirm screen is armed only [DELAY_MS] after the window gained
 *  focus. [focusAt] = uptime of the last focus gain (0 = the window has no focus → never armed); [at] = the event's
 *  uptime (MotionEvent.eventTime, or SystemClock.uptimeMillis for a non-touch click). An event before the focus gain
 *  (clock skew / a stale event) is not armed either. */
object ConfirmGate {
    const val DELAY_MS = 500L

    fun armed(focusAt: Long, at: Long, delayMs: Long = DELAY_MS): Boolean = focusAt > 0L && at - focusAt >= delayMs
}
