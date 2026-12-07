package com.lulabs.wakelu.ui.link

import android.content.Context
import com.lulabs.wakelu.R
import com.lulabs.wakelu.backup.ChangeLog
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* Wakelu Link 0.3 — the "Changed by <agent> · 10:42" line for alarm rows and the editor (PROTOCOL §10). Decided from
 * the change log by the pure LinkCopy.changedBy (JVM-tested): the alarm's newest applied change is an agent's, not
 * undone, and the alarm still looks the way that change left it. The owner's next edit removes it (logged or not).
 * [log] = the phone's change log (phase B passes ChangeStore.read(ctx), which is cached after the first read). */
object LinkUi {
    fun changedByLine(ctx: Context, a: Alarm, log: ChangeLog, zone: ZoneId = ZoneId.systemDefault()): String? {
        val (agent, at) = LinkCopy.changedBy(log.entries, a) ?: return null
        if (at <= 0) return null
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val whenText = if (day == LocalDate.now(zone)) Fmt.timeFull(ctx, at, zone) else Fmt.whenShort(ctx, at, zone, mid = true)
        return ctx.getString(R.string.link_changed_by, LinkCopy.agentName(agent), whenText)
    }
}
