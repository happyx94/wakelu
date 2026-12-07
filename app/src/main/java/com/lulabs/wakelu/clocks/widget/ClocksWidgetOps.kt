package com.lulabs.wakelu.clocks.widget

import android.content.Context
import com.lulabs.wakelu.clocks.rt.Clocks

/*
 * Lane W: what each clocks widget button does: exactly one facade call (FACADE.md lists every one used).
 * Timer ids / preset ids come from the PendingIntent (the row it was drawn for); a stale id (the timer was deleted in
 * the app meanwhile) is refused by the facade (NOT_FOUND) and the redraw that follows shows the true state.
 */
internal object ClocksWidgetOps {
    fun perform(ctx: Context, op: String, arg: String) {
        when (op) {
            ClocksWidgetIntents.OP_PAUSE -> Clocks.pause(ctx, arg)
            ClocksWidgetIntents.OP_RESUME -> Clocks.resume(ctx, arg)
            ClocksWidgetIntents.OP_RESET -> Clocks.reset(ctx, arg)
            ClocksWidgetIntents.OP_ADD -> Clocks.addMinute(ctx, arg)
            ClocksWidgetIntents.OP_STOP -> Clocks.stop(ctx, arg)   // A1: dismiss if ringing, else reset (never a no-op)
            ClocksWidgetIntents.OP_PRESET -> {
                val p = Clocks.state(ctx).presets.firstOrNull { it.id == arg } ?: return
                Clocks.startTimer(ctx, p.lengthMs, p.name, 1, p.id, true)
            }
            ClocksWidgetIntents.OP_SW_START -> Clocks.swStart(ctx)
            ClocksWidgetIntents.OP_SW_PAUSE -> Clocks.swPause(ctx)
            ClocksWidgetIntents.OP_SW_RESUME -> Clocks.swResume(ctx)
            ClocksWidgetIntents.OP_SW_LAP -> Clocks.swLap(ctx)
            ClocksWidgetIntents.OP_SW_RESET -> Clocks.swReset(ctx)
        }
    }
}
