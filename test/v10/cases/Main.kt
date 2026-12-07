package com.lulabs.wakelu.test.v10

import java.io.File
import java.util.TimeZone

/* Wakelu 1.0 lane U: entry point of tools/v10_upgrade_test.sh. args: <results dir> <fixtures dir>. Every part runs
 * even if an earlier one throws (a throw is one failed case). The default zone is pinned to UTC so nothing depends on
 * the box's zone: every engine call names its zone. */
fun main(args: Array<String>) {
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    val results = File(args.getOrElse(0) { "build-jvm/v10-upgrade/results" })
    Frozen.results = results
    Frozen.fixtures = File(args.getOrElse(1) { "test/v10/fixtures" })
    results.mkdirs()
    val parts = listOf<Pair<String, () -> Unit>>(
        "upgrade-0.1.1" to { Upgrade011.run() },
        "upgrade-0.2.0" to { Upgrade020.run() },
        "backups" to { Backups.run() },
        "widgets" to { Widgets.run() },
        "shim" to { ShimChecks.run() },
    )
    for ((name, f) in parts) {
        try { f() } catch (t: Throwable) {
            T.group = name
            T.check("$name ran to the end", false) { "threw ${t.javaClass.name}: ${t.message} at ${t.stackTrace.take(4).joinToString(" < ")}" }
        }
    }
    val ok = T.report(results)
    if (!ok) System.exit(1)
}
