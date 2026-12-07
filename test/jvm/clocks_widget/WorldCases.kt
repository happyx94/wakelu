package com.lulabs.wakelu.test.clocks.widget

import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules as R
import com.lulabs.wakelu.clocks.widget.ClocksWidgetRules.DayWord
import com.lulabs.wakelu.clocks.world.WorldMath
import java.time.Instant
import java.time.ZoneId

/* World clock widget rules: day words (+/-2 included), which cities, the stored keys, the next text boundary and the
 * two-hop boundary alarm. */
object WorldCases {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private val LA = ZoneId.of("America/Los_Angeles")
    private val TOKYO = ZoneId.of("Asia/Tokyo")
    private val LONDON = ZoneId.of("Europe/London")
    var boundarySamples = 0

    fun run() {
        // --- day words
        T.eq("world.dayWord.all", listOf(-5, -2, -1, 0, 1, 2, 3).map { R.dayWord(it) }, listOf(DayWord.TWO_DAYS_AGO,
            DayWord.TWO_DAYS_AGO, DayWord.YESTERDAY, DayWord.TODAY, DayWord.TOMORROW, DayWord.IN_TWO_DAYS, DayWord.IN_TWO_DAYS))
        // a real +/-2 (E2: home Pago Pago -11, city Kiritimati +14, the home's last hour of the day)
        val kir = ZoneId.of("Pacific/Kiritimati")
        val pago = ZoneId.of("Pacific/Pago_Pago")
        val late = ms("2026-11-10T10:30:00Z")   // Pago Pago Mon 23:30, Kiritimati Wed 00:30
        T.eq("world.dayDelta.plus2", R.dayWord(WorldMath.dayDelta(kir, pago, late)), DayWord.IN_TWO_DAYS)
        T.eq("world.dayDelta.minus2", R.dayWord(WorldMath.dayDelta(pago, kir, late)), DayWord.TWO_DAYS_AGO)
        T.eq("world.dayDelta.tokyo-tomorrow", R.dayWord(WorldMath.dayDelta(TOKYO, LA, ms("2026-11-10T06:00:00Z"))), DayWord.TOMORROW)

        // --- which cities
        val known = setOf("c:tokyo", "c:london", "c:new-york", "tz:Europe/Paris", "c:sydney", "c:taipei")
        val list = listOf("c:tokyo", "c:gone", "c:london", "c:tokyo", "c:new-york", "tz:Europe/Paris", "c:sydney")
        T.eq("world.keys.follow-first4-known", R.worldKeys(list, 0, listOf("c:taipei"), { it in known }),
            listOf("c:tokyo", "c:london", "c:new-york", "tz:Europe/Paris"))
        T.eq("world.keys.chosen-order", R.worldKeys(list, 1, listOf("c:taipei", "c:london", "c:gone", " ", "c:taipei"), { it in known }),
            listOf("c:taipei", "c:london"))
        T.eq("world.keys.chosen-empty-follows", R.worldKeys(list, 1, emptyList(), { it in known }).size, 4)
        T.eq("world.keys.empty-list", R.worldKeys(emptyList(), 0, emptyList(), { true }), emptyList<String>())

        // --- stored keys
        val keys = listOf("c:tokyo", "tz:Etc/GMT+5", "c:london")
        T.eq("world.codec.roundtrip", R.decodeKeys(R.encodeKeys(keys)), keys)
        T.eq("world.codec.null-empty", R.decodeKeys(null) to R.decodeKeys(""), emptyList<String>() to emptyList<String>())
        T.eq("world.codec.drops-newline-dup-max4", R.decodeKeys(R.encodeKeys(listOf("a", "b\nc", "a", "d", "e", "f", "g"))),
            listOf("a", "d", "e", "f"))
        T.eq("world.codec.trims-crlf", R.decodeKeys("a\r\n b \n\nc"), listOf("a", "b", "c"))

        // --- next text boundary (midnights, noons in 12-hour mode, UTC-offset changes)
        val n1 = ms("2026-11-10T09:00:00Z")   // London Tue 09:00, LA Tue 01:00
        T.eq("world.boundary.midnight-london", R.nextBoundary(listOf(LONDON), LA, n1, false), ms("2026-11-11T00:00:00Z"))
        T.eq("world.boundary.noon-london-12h", R.nextBoundary(listOf(LONDON), LA, n1, true), ms("2026-11-10T12:00:00Z"))
        val n2 = ms("2026-11-10T06:00:00Z")   // LA Mon 22:00, Tokyo Tue 15:00
        T.eq("world.boundary.home-midnight", R.nextBoundary(listOf(TOKYO), LA, n2, false), ms("2026-11-10T08:00:00Z"))
        val n3 = ms("2026-11-01T08:00:00Z")   // LA Sun 01:00 PDT; DST ends 02:00 PDT = 09:00Z
        T.eq("world.boundary.dst-end", R.nextBoundary(emptyList(), LA, n3, false), ms("2026-11-01T09:00:00Z"))
        T.eq("world.boundary.exactly-midnight-is-next-day", R.nextBoundary(listOf(LONDON), LONDON, ms("2026-11-11T00:00:00Z"), false),
            ms("2026-11-12T00:00:00Z"))
        // property: always strictly later, never more than 25 h away (the home's next midnight, a 25 h DST day)
        val zones = listOf(LA, TOKYO, LONDON, ZoneId.of("Asia/Kolkata"), ZoneId.of("Australia/Lord_Howe"), kir, pago,
            ZoneId.of("America/St_Johns"), ZoneId.of("Asia/Kathmandu"), ZoneId.of("UTC"))
        val rnd = java.util.Random(4004)
        var bad = 0
        for (i in 0 until 5000) {
            val now = ms("2026-01-01T00:00:00Z") + (rnd.nextDouble() * 730 * 86_400_000L).toLong()
            val home = zones[rnd.nextInt(zones.size)]
            val shown = (0 until rnd.nextInt(5)).map { zones[rnd.nextInt(zones.size)] }
            val b = R.nextBoundary(shown, home, now, rnd.nextBoolean())
            boundarySamples++
            if (b <= now || b > now + 25 * 3_600_000L) bad++
        }
        T.check("world.boundary.property-5000", bad == 0) { "$bad bad samples" }

        // --- the boundary alarm (two hops: 2 min before, then 0.5 s after)
        val b = ms("2026-11-11T00:00:00Z")
        T.eq("world.alarm.none", R.alarmAt(0L, Long.MAX_VALUE), Long.MAX_VALUE)
        T.eq("world.alarm.far-first-hop", R.alarmAt(b - 10 * 60_000L, b), b - R.HOP_LEAD_MS)
        T.eq("world.alarm.near-final-hop", R.alarmAt(b - 60_000L, b), b + R.LAND_MS)
        T.eq("world.alarm.edge-equal", R.alarmAt(b - R.HOP_LEAD_MS - R.LAND_MS, b), b + R.LAND_MS)
        T.eq("world.alarm.edge-over", R.alarmAt(b - R.HOP_LEAD_MS - R.LAND_MS - 1, b), b - R.HOP_LEAD_MS)
        // a first hop that lands on time re-plans to the final hop; one that lands late (after b) is past b already
        val hop1 = R.alarmAt(b - 6 * 3_600_000L, b)
        T.eq("world.alarm.two-hops", R.alarmAt(hop1, b), b + R.LAND_MS)
        T.check("world.alarm.final-after-boundary", R.alarmAt(b - 1, b) > b)
    }
}
