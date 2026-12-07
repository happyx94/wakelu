package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules as R

/* Lane W's PendingIntent request codes vs every code already taken (coordinator note, Nov 10 2026). */
object CodeCases {
    var idsChecked = 0

    fun run() {
        val slots = (0..10).map { R.RC_OP + it } + R.RC_BOUNDARY + (0..6).map { R.RC_TAB + it } + R.RC_NEW_TIMER +
            (0..2).map { R.RC_PIN + it }
        val codes = slots.map { R.rc(it) }
        T.eq("codes.distinct", codes.toSet().size, codes.size)
        T.eq("codes.slot-ranges-disjoint", slots.toSet().size, slots.size)
        T.check("codes.low-bits-6", codes.all { (it and 7) == 6 })
        T.check("codes.bit30-clear", codes.all { (it and (1 shl 30)) == 0 })
        T.check("codes.band", codes.all { it in 0x3000_0006..0x3000_07FE })
        T.check("codes.not-a1-band", codes.none { it in 0x2000_0007..0x2000_07FF })
        T.check("codes.not-lane-x", codes.none { it in 0x0BED0000..0x0BED00FF })
        val fixed = (1..4) + (5..7) + (10..13) + (20..25) + 41 + 7300
        T.check("codes.not-base-fixed-or-link-7300", codes.none { it in fixed })
        // base WidgetIntents ((id % 0x0FFFFFFF) shl 3) | op, op 0..5: low 3 bits = op, never 6 -> no id can hit ours
        val rnd = java.util.Random(0x0DB04)
        val edge = listOf(0, 1, -1, 7, 0x0FFFFFFF, 0x0FFFFFFE, 0x10000000, Int.MAX_VALUE, Int.MIN_VALUE, 0x06000000, 0x0600000F)
        var hits = 0
        val set = codes.toHashSet()
        for (i in 0 until 20_000 + edge.size) {
            val id = if (i < edge.size) edge[i] else rnd.nextInt()
            for (op in 0..5) { idsChecked++; if ((((id % 0x0FFFFFFF) shl 3) or op) in set) hits++ }
        }
        T.eq("codes.not-widgetintents-formula", hits, 0)
        // Link approval codes count up from 100000 (LinkIds.APPROVAL_FIRST): > 8e8 approvals before 0x3000_0006
        T.check("codes.link-approval-headroom", 0x3000_0006L - 100_000L > 800_000_000L)
    }
}
