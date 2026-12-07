package com.lulabs.wakelu.clocks.rt

import android.app.Activity
import android.os.Bundle
import android.provider.AlarmClock
import android.util.Log
import android.widget.Toast
import com.lulabs.wakelu.R

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): AlarmClock timer intents from other apps (assistants, launchers, Tasker).
 *  - ClocksIntentActivity (manifest: android:permission="com.android.alarm.permission.SET_ALARM", like the reference
 *    clock): SET_TIMER, DISMISS_TIMER and SHOW_TIMERS. Plans come from TimerIntentRules (pure, JVM-tested).
 *  - ".clocks.rt.ShowTimersAlias" (activity-alias, no permission: SHOW_TIMERS needs none per the AlarmClock reference)
 *    only ever opens the Timer tab: an explicit SET_TIMER / DISMISS_TIMER sent to the alias is refused, so a caller
 *    without SET_ALARM can't start or stop timers through it.
 * Translucent, no history, finishes at once. SKIP_UI starts silently with a toast; otherwise the Timer tab opens.
 */
class ClocksIntentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { handle() } catch (t: Throwable) { Log.e(TAG, "timer intent failed: ${t.javaClass.simpleName}: ${t.message}") }
        finish()
    }

    private fun handle() {
        val i = intent ?: return
        val action = i.action
        val viaAlias = i.component?.className?.endsWith(ALIAS_SUFFIX) == true
        if (viaAlias && action != TimerIntentRules.ACTION_SHOW_TIMERS) {
            Log.w(TAG, "timer intent $action via the no-permission alias refused")
            return
        }
        val extras = i.extras
        val hasLength = extras?.containsKey(AlarmClock.EXTRA_LENGTH) == true
        @Suppress("DEPRECATION") val length: Any? = if (hasLength) extras?.get(AlarmClock.EXTRA_LENGTH) else null
        val message = try { i.getStringExtra(AlarmClock.EXTRA_MESSAGE) } catch (t: Throwable) { null }
        val skipUi = try { i.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false) } catch (t: Throwable) { false }
        val plan = TimerIntentRules.plan(action, hasLength, length, message, skipUi, i.dataString, Clocks.state(this))
        Log.i(TAG, "timer intent ${action?.substringAfterLast('.')} from ${callingPackage ?: referrer?.host ?: "?"} -> ${plan.javaClass.simpleName}")
        when (plan) {
            is TimerIntentPlan.OpenTimers ->
                startActivity(Clocks.timersIntent(this, keypad = action == TimerIntentRules.ACTION_SET_TIMER))
            is TimerIntentPlan.Start -> {
                val r = when {
                    plan.skipUi -> Clocks.startSkipUi(this, plan.lengthMs, plan.name)
                    plan.reuseId != null -> Clocks.start(this, plan.reuseId)
                    else -> Clocks.startTimer(this, plan.lengthMs, plan.name)
                }
                if (!r.ok) { toast(getString(R.string.clocks_a_toast_not_started)); return }
                if (plan.skipUi) {
                    toast(getString(R.string.clocks_a_toast_started, ClocksNotifs.nameOf(this, plan.name, plan.lengthMs)))
                } else {
                    startActivity(Clocks.timersIntent(this, timerId = r.timerId ?: plan.reuseId))
                }
            }
            is TimerIntentPlan.DismissAll -> Clocks.dismissAllRinging(this)
            is TimerIntentPlan.DismissOne -> Clocks.dismiss(this, plan.id)
            is TimerIntentPlan.Refuse -> {
                if (plan.why == "length") toast(getString(R.string.clocks_a_toast_bad_length))
            }
        }
    }

    private fun toast(s: String) { Toast.makeText(applicationContext, s, Toast.LENGTH_LONG).show() }

    companion object {
        private const val TAG = "Wakelu"
        /** Class-name suffix of the manifest's no-permission SHOW_TIMERS alias. */
        const val ALIAS_SUFFIX = ".ShowTimersAlias"
    }
}
