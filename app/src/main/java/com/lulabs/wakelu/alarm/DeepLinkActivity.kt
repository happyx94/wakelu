package com.lulabs.wakelu.alarm

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.DeepLink
import com.lulabs.wakelu.backup.ExternalChange
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.data.X02Data
import com.lulabs.wakelu.data.X02Repo
import com.lulabs.wakelu.ui.Nav
import com.lulabs.wakelu.ui.x02.LinkFeedback

/*
 * 0.2 (lane A): the wakelu:// entry point (exported; no UI of its own). DeepLinks.parse (strict, via X02Data) →
 *  - a change with confirm = true (add, off, delete, skip-next, pause — add since R5c SHOULD-3): dry-run first (F4,
 *    QA E4: a request that can only be refused, or a repeat, is told with a toast and never shown with Allow); else
 *    registered under a single-use 10-min token and the confirm screen opens FIRST; nothing runs until the owner taps
 *    Allow (by = "deeplink");
 *  - any other change (on, cancel-skip, resume): External.apply(by = "deeplink") right away; the guard rail can still ask;
 *  - add?text=…: the Alarm tab opens with the quick-add field prefilled (the owner reviews + saves);
 *  - open?id= / alarms: the list (highlighting that alarm);
 *  - anything malformed: a toast, nothing changed.
 * Test alarms are invisible to links (External / DeepLinks never match them).
 */
class DeepLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { handle(intent?.dataString.orEmpty()) } catch (t: Throwable) {
            Log.e(TAG, "deep link failed: ${t.javaClass.simpleName}")
            X02Entry.toast(this, getString(R.string.x02a_dl_bad))
        }
        finish()
    }

    private fun handle(uri: String) {
        when (val l = X02Data.deepLink(uri)) {
            is DeepLink.Bad -> {
                Log.w(TAG, "deep link refused: ${l.reason}")
                X02Entry.toast(this, getString(R.string.x02a_dl_bad))
            }
            is DeepLink.Change -> {
                Log.i(TAG, "deep link ${l.change.javaClass.simpleName} confirm=${l.confirm}")
                if (l.confirm) confirmFirst(l.change)
                else X02Entry.run(this, l.change, BY, toastDone = getString(R.string.x02a_dl_done, getString(R.string.app_name)))
            }
            is DeepLink.AddText -> startActivity(Nav.main(this).putExtra(EXTRA_QUICK_TEXT, l.text))
            is DeepLink.Open -> {
                val id = if (l.uuid.isEmpty()) 0L else Store.read(this).alarmByUuid(l.uuid)?.takeIf { !it.isTest }?.id ?: 0L
                startActivity(Nav.main(this, id))
            }
        }
    }

    /** F4 (emulator QA E4): a confirm-first link is dry-run first (X02Repo.preCheck: External.apply on the current store,
     *  nothing stored). The confirm screen opens only for a request Allow could carry out (APPLIED / NEEDS_APPROVAL), so
     *  the user is never asked to allow something that can only be refused. REJECTED → a refusal toast ("Wakelu couldn't do
     *  that: that date has already passed"), logged like every refusal, nothing changed; DUPLICATE → "Already done —
     *  nothing changed". A failed dry run (null) opens the confirm screen as before (nothing runs without Allow).
     *  F6 (R5-delta2 N2): a DUPLICATE of a request that was waiting for the user's OK says "waiting" only while that request
     *  can still be answered, else "That request expired — nothing changed" (X02Entry.resultFor). */
    private fun confirmFirst(change: ExternalChange) {
        val pre = X02Repo.preCheck(this, change, BY)
        if (pre == null || LinkFeedback.step(pre) == LinkFeedback.Step.CONFIRM) {
            X02Entry.confirm(this, X02Repo.requestFor(change, BY))
            return
        }
        X02Entry.toast(this, X02Entry.resultFor(this, pre, change, BY) ?: getString(R.string.x02a_dl_refused))
    }

    companion object {
        private const val TAG = "Wakelu"
        const val BY = "deeplink"
        /** MainActivity: prefill the quick-add field with this text (from wakelu://add?text=…). */
        const val EXTRA_QUICK_TEXT = "com.lulabs.wakelu.extra.QUICK_TEXT"
    }
}
