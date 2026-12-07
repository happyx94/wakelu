// Wakelu 1.0 lane U: VERBATIM copy of old020 app/src/main/java/com/lulabs/wakelu/backup/StoreMigration.kt (sha256 f833be6bda56dbdc), package renamed com.lulabs.wakelu -> com.lulabs.wakelu.v10.old020 (test-only).
package com.lulabs.wakelu.v10.old020.backup

import com.lulabs.wakelu.v10.old020.data.StoreData

/*
 * Wakelu 0.2 (lane D): upgrade a store read from disk to the 0.2 fields. PURE KOTLIN. Idempotent: running it again
 * on its own output changes nothing (returns the same value).
 *  - every alarm and group gets a valid, unique, lower-case uuid (missing / malformed / duplicate -> a new one from
 *    [newUuid]; uuids are one namespace across alarms and groups);
 *  - [from01] (the file was written by 0.1, schema v1): skipDaysOff = Defaults.skipDaysOffFor(days) for every non-Test
 *    alarm (true exactly for Mon–Fri-only repeating alarms). Safe: the days-off calendar is empty until the user turns
 *    something on, so nothing rings differently until then. Run it ONCE per 0.1 file (the Android layer bumps the
 *    schema when it persists the result), never on a 0.2 store — it would overwrite the user's own choices.
 * [now] is reserved (createdBy/updatedBy keep their model defaults "user"; updatedAt stays 0 = unknown since 0.1).
 * installId is NOT assigned here (changed after R5a, M8): the Android layer runs Restore.detect on the store as read
 * (a 0.1 store has none -> UPGRADE) and then writes the marker + StoreData.installId.
 */
object StoreMigration {
    @Suppress("UNUSED_PARAMETER")
    fun upgrade(d: StoreData, now: Long, newUuid: () -> String, from01: Boolean = false): StoreData {
        val used = HashSet<String>()
        var changed = false
        var salt = 0
        fun fresh(): String {
            repeat(16) {
                val u = Rules.normUuid(newUuid())
                if (Rules.uuidOk(u) && used.add(u)) return u
            }
            for (n in 0 until 100_000) {
                val u = Codec.derivedUuid("wakelu.migrate:${used.size}:${salt++}")
                if (used.add(u)) return u
            }
            error("no free uuid")
        }
        fun fix(u: String): String {
            val n = Rules.normUuid(u)
            if (Rules.uuidOk(n) && used.add(n)) return n
            return fresh()
        }
        val groups = d.groups.map { g ->
            val u = fix(g.uuid)
            if (u != g.uuid) { changed = true; g.copy(uuid = u) } else g
        }
        val alarms = d.alarms.map { a0 ->
            var a = a0
            val u = fix(a.uuid)
            if (u != a.uuid) a = a.copy(uuid = u)
            if (from01 && !a.isTest) {
                val s = Defaults.skipDaysOffFor(a.days, a.series)
                if (s != a.skipDaysOff) a = a.copy(skipDaysOff = s)
            }
            if (a != a0) changed = true
            a
        }
        return if (!changed) d else d.copy(alarms = alarms, groups = groups)
    }
}
