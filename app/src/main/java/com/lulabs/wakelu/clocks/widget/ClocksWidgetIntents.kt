package com.lulabs.wakelu.clocks.widget

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.lulabs.wakelu.clocks.rt.Clocks
import com.lulabs.wakelu.clocks.ui.Tabs
import com.lulabs.wakelu.widget.WidgetIntents

/*
 * Lane W: every PendingIntent of the clocks widgets. Buttons = explicit IMMUTABLE broadcasts to
 * ClocksWidgetActionReceiver (exported=false), each with its own data URI (wakelu-clocks-widget://<op>/<arg>) so no
 * two buttons share a PendingIntent. Taps on a row / the time = an ACTIVITY PendingIntent straight to the tab screen
 * (Tabs.intentFor + NEW_TASK; no trampoline); when this build has no such tab screen (Tabs.enabled), the app's main
 * screen (WidgetIntents.openApp), so a tap always lands somewhere.
 */
internal object ClocksWidgetIntents {
    const val ACTION = "com.lulabs.wakelu.clocks.widget.ACT"
    const val ACTION_BOUNDARY = "com.lulabs.wakelu.clocks.widget.BOUNDARY"
    const val EXTRA_OP = "com.lulabs.wakelu.clocks.widget.extra.OP"
    const val EXTRA_ARG = "com.lulabs.wakelu.clocks.widget.extra.ARG"

    const val OP_PAUSE = "t_pause"
    const val OP_RESUME = "t_resume"
    const val OP_RESET = "t_reset"
    const val OP_ADD = "t_add"
    const val OP_STOP = "t_stop"
    const val OP_PRESET = "t_preset"
    const val OP_SW_START = "sw_start"
    const val OP_SW_PAUSE = "sw_pause"
    const val OP_SW_RESUME = "sw_resume"
    const val OP_SW_LAP = "sw_lap"
    const val OP_SW_RESET = "sw_reset"
    private val OPS = listOf(OP_PAUSE, OP_RESUME, OP_RESET, OP_ADD, OP_STOP, OP_PRESET,
        OP_SW_START, OP_SW_PAUSE, OP_SW_RESUME, OP_SW_LAP, OP_SW_RESET)
    private fun rc(slot: Int): Int = ClocksWidgetRules.rc(slot)

    private const val IMM = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun action(ctx: Context, op: String, arg: String = ""): PendingIntent {
        val i = Intent(ACTION).setComponent(ComponentName(ctx, ClocksWidgetActionReceiver::class.java))
            .setData(Uri.parse("wakelu-clocks-widget://$op/" + Uri.encode(arg)))
            .putExtra(EXTRA_OP, op).putExtra(EXTRA_ARG, arg)
        return PendingIntent.getBroadcast(ctx, rc(ClocksWidgetRules.RC_OP + Math.max(0, OPS.indexOf(op))), i, IMM)
    }

    /** The day-marker / AM-PM refresh of the World clock widgets (ClocksWidgetHost.planBoundary). Fix1 R1-N6: sent to
     *  the NON-exported ClocksWidgetActionReceiver (no other app can fire this redraw); same request code as before. */
    fun boundary(ctx: Context): PendingIntent {
        val i = Intent(ACTION_BOUNDARY).setComponent(ComponentName(ctx, ClocksWidgetActionReceiver::class.java))
            .setData(Uri.parse("wakelu-clocks-widget://boundary/0"))
        return PendingIntent.getBroadcast(ctx, rc(ClocksWidgetRules.RC_BOUNDARY), i, IMM)
    }

    fun openTab(ctx: Context, tab: Tabs.Tab): PendingIntent {
        val has = try { tab in Tabs.enabled(ctx) } catch (t: Throwable) { false }
        if (!has) return WidgetIntents.openApp(ctx)
        // each tab is its own component, so the PendingIntents never collide (request code by tab for clarity)
        val i = Tabs.intentFor(ctx, tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(ctx, rc(ClocksWidgetRules.RC_TAB + tab.ordinal), i, IMM)
    }

    /** "+" / "New timer": the Timer tab with its keypad open (A1 Clocks.timersIntent(keypad = true), NEW_TASK set
     *  there); its own request code, so it never replaces the plain Timer-tab PendingIntent's extras. */
    fun newTimer(ctx: Context): PendingIntent {
        val i = try { Clocks.timersIntent(ctx, true, null) } catch (t: Throwable) { null } ?: return openTab(ctx, Tabs.Tab.TIMER)
        return PendingIntent.getActivity(ctx, rc(ClocksWidgetRules.RC_NEW_TIMER), i, IMM)
    }
}
