package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.quickadd.QuickAddParser

/* Not pass/fail: the documented known gaps are parsed and their ACTUAL results written to probes.txt (now = N0, LA). */
object Probes {
    val inputs = listOf(
        "nov 7 pm", "nov 20 7 pm", "2026", "room 101 7am", "room 101", "may 5 7am", "國定假日 早上7點", "國定假日不響 早上7點",
        "tomorrow midnight", "every 2 days 7am", "7:30:15", "every 3 hours", "gym 7", "tomorrow 7",
    )
    fun lines(): List<String> = inputs.flatMap { s ->
        listOf(true, false).map { h24 ->
            val r = try { QuickAddParser.parseStrict(s, N0, LA, h24).toString() } catch (e: Throwable) { "EXCEPTION $e" }
            "${if (h24) "24h" else "12h"}\t$s\t$r"
        }
    }
}
