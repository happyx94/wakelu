package com.lulabs.wakelu.test.data

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.engine.Days
import java.time.LocalDate

/* DeepLinks.parse: >= 80 cases. */
object DeepLinkCases {
    private fun bad(u: String): String? = (DeepLinks.parse(u) as? DeepLink.Bad)?.reason
    private fun ch(u: String): DeepLink.Change? = DeepLinks.parse(u) as? DeepLink.Change
    private fun spec(u: String): AlarmSpec? = (ch(u)?.change as? ExternalChange.Add)?.spec
    private val ID = F.U1

    fun run() {
        val badCases = listOf(
            "" to "bad:scheme", "http://add?time=7:00" to "bad:scheme", "wakelu:add?time=7:00" to "bad:scheme",
            "WAKELU://add?time=7:00" to "bad:scheme", "wakelu:/add" to "bad:scheme", " wakelu://add" to "bad:scheme",
            "wakelu://" to "missing:host", "wakelu://?time=7:00" to "missing:host", "wakelu://nope" to "bad:host",
            "wakelu://ADD?time=7:00" to "bad:host", "wakelu://add/x?time=7:00" to "bad:path", "wakelu://add//?time=7:00" to "bad:path",
            "wakelu://add?time=7:00#frag" to "bad:fragment", "wakelu://add?time=7:00 " to "bad:char", "wakelu://add?time=7:00\n" to "bad:char",
            "wakelu://add?label=a\tb&time=7:00" to "bad:char", "wakelu://add?time=7%3A00&time=8:00" to "dup:time",
            "wakelu://add" to "missing:time", "wakelu://add?time=" to "bad:time", "wakelu://add?time=24:00" to "bad:time",
            "wakelu://add?time=7:60" to "bad:time", "wakelu://add?time=7" to "bad:time", "wakelu://add?time=07:5" to "bad:time",
            "wakelu://add?time=-1:00" to "bad:time", "wakelu://add?time=7:00pm" to "bad:time", "wakelu://add?time=123:00" to "bad:time",
            "wakelu://add?time=7:00&days=" to "bad:days", "wakelu://add?time=7:00&days=mon,mon" to "bad:days",
            "wakelu://add?time=7:00&days=monday" to "bad:days", "wakelu://add?time=7:00&days=mon,,tue" to "bad:days",
            "wakelu://add?time=7:00&days=weekdays,sat" to "bad:days", "wakelu://add?time=7:00&date=2026-02-30" to "bad:date",
            "wakelu://add?time=7:00&date=2026-1-05" to "bad:date", "wakelu://add?time=7:00&date=tomorrow" to "bad:date",
            "wakelu://add?time=7:00&date=2026-12-01&days=mon" to "bad:date", "wakelu://add?time=7:00&date=2200-01-01" to "bad:date",
            // R5a M9 (lane D2): label=41 chars / a%0Ab / %E2%80%AE are now REPAIRED, not refused (see R5aFixCases m9.*).
            "wakelu://add?time=7:00&skipDaysOff=2" to "bad:skipDaysOff", "wakelu://add?time=7:00&rid=undo:1" to "bad:rid",
            "wakelu://add?time=7:00&skipDaysOff=true" to "bad:skipDaysOff", "wakelu://add?time=7:00&rid=has%20space" to "bad:rid",
            "wakelu://add?time=7:00&rid=" to "bad:rid", "wakelu://add?time=7:00&label=%" to "bad:encoding",
            "wakelu://add?time=7:00&label=%4" to "bad:encoding", "wakelu://add?time=7:00&label=%ZZ" to "bad:encoding",
            "wakelu://add?time=7:00&label=%C3" to "bad:encoding", "wakelu://add?time=7:00&label=%FF%FE" to "bad:encoding",
            "wakelu://add?time=7:00&label=%ED%A0%80" to "bad:encoding", "wakelu://add?=x&time=7:00" to "bad:query",
            "wakelu://add?text=" to "bad:text", "wakelu://add?text=%20%20" to "bad:text", "wakelu://add?text=wake&time=7:00" to "bad:conflict",
            "wakelu://add?text=wake&label=x" to "bad:conflict", "wakelu://on" to "missing:id", "wakelu://on?id=" to "bad:id",
            "wakelu://on?id=1234" to "bad:id", "wakelu://off?id=$ID-0" to "bad:id", "wakelu://delete?id=zz" to "bad:id",
            "wakelu://pause?id=$ID" to "missing:until", "wakelu://pause?id=$ID&until=soon" to "bad:until",
            "wakelu://pause?id=$ID&until=" to "bad:until", "wakelu://open" to "missing:id", "wakelu://open?id=$ID&id=$ID" to "dup:id",
            "wakelu://skip-next?id=$ID&rid=x%2Fy" to "bad:rid", "wakelu://add?time=7:00&" + "a=b&".repeat(600) to "too-long",
            "wakelu://cancel-skip" to "missing:id", "wakelu://resume?id=g" to "bad:id", "wakelu://add?time=%" to "bad:encoding",
        )
        for ((k, p) in badCases.withIndex()) T.eq("link.bad.%02d".format(k), bad(p.first), p.second)

        // good adds
        T.test("link.add.basic") { spec("wakelu://add?time=7:05")!!.let { it.hour == 7 && it.minute == 5 && it.days == 0 && it.date == null && it.label == "" && it.skipDaysOff == null } }
        // Changed after R5c (SHOULD-3): a link's Add always opens the confirm screen first.
        T.test("link.add.confirm-true") { ch("wakelu://add?time=7:05")!!.confirm == true }
        T.test("link.add.two-digit") { spec("wakelu://add?time=23:59")!!.hour == 23 }
        T.test("link.add.leading-zero") { spec("wakelu://add?time=06:30")!!.let { it.hour == 6 && it.minute == 30 } }
        T.test("link.add.encoded-colon") { spec("wakelu://add?time=7%3A00")!!.hour == 7 }
        T.eq("link.add.weekdays", spec("wakelu://add?time=7:00&days=weekdays")!!.days, Days.WEEKDAYS)
        T.eq("link.add.weekend", spec("wakelu://add?time=7:00&days=WEEKEND")!!.days, Days.WEEKEND)
        T.eq("link.add.everyday", spec("wakelu://add?time=7:00&days=everyday")!!.days, Days.EVERY_DAY)
        T.eq("link.add.list", spec("wakelu://add?time=7:00&days=mon,Wed,fri")!!.days, Days.MON or Days.WED or Days.FRI)
        T.eq("link.add.list-sun", spec("wakelu://add?time=7:00&days=sun")!!.days, Days.SUN)
        T.eq("link.add.date", spec("wakelu://add?time=7:00&date=2026-12-24")!!.date, LocalDate.of(2026, 12, 24))
        T.eq("link.add.label-plus", spec("wakelu://add?time=7:00&label=Wake+up")!!.label, "Wake up")
        T.eq("link.add.label-utf8", spec("wakelu://add?time=7:00&label=%E8%B5%B7%E5%BA%8A")!!.label, "起床")
        T.eq("link.add.label-raw-utf", spec("wakelu://add?time=7:00&label=起床")!!.label, "起床")
        T.eq("link.add.label-trim", spec("wakelu://add?time=7:00&label=%20hi%20")!!.label, "hi")
        T.eq("link.add.label-40", spec("wakelu://add?time=7:00&label=${"y".repeat(40)}")!!.label.length, 40)
        T.eq("link.add.skip-1", spec("wakelu://add?time=7:00&skipDaysOff=1")!!.skipDaysOff, true)
        T.eq("link.add.skip-0", spec("wakelu://add?time=7:00&skipDaysOff=0")!!.skipDaysOff, false)
        T.eq("link.add.rid", ch("wakelu://add?time=7:00&rid=aide:42")!!.change.requestId, "aide:42")
        T.test("link.add.trailing-slash") { spec("wakelu://add/?time=7:00") != null }
        T.test("link.add.unknown-ignored") { spec("wakelu://add?time=7:00&utm_source=x&flag") != null }
        T.test("link.add.empty-segments") { spec("wakelu://add?&&time=7:00&&") != null }
        T.eq("link.add.text", DeepLinks.parse("wakelu://add?text=wake+me+at+7"), DeepLink.AddText("wake me at 7") as DeepLink)
        T.eq("link.add.text-trim", DeepLinks.parse("wakelu://add?text=%20x%20"), DeepLink.AddText("x") as DeepLink)

        // actions
        T.eq("link.on", ch("wakelu://on?id=$ID"), DeepLink.Change(ExternalChange.SetEnabled(ID, true, ""), false))
        T.eq("link.off", ch("wakelu://off?id=$ID"), DeepLink.Change(ExternalChange.SetEnabled(ID, false, ""), true))
        T.eq("link.delete", ch("wakelu://delete?id=$ID&rid=r1"), DeepLink.Change(ExternalChange.Delete(ID, "r1"), true))
        T.eq("link.skip-next", ch("wakelu://skip-next?id=$ID"), DeepLink.Change(ExternalChange.SkipNext(ID, ""), true))
        T.eq("link.cancel-skip", ch("wakelu://cancel-skip?id=$ID"), DeepLink.Change(ExternalChange.CancelSkip(ID, ""), false))
        T.eq("link.pause", ch("wakelu://pause?id=$ID&until=2026-12-01"), DeepLink.Change(ExternalChange.PauseUntil(ID, LocalDate.of(2026, 12, 1), ""), true))
        T.eq("link.resume", ch("wakelu://resume?id=$ID"), DeepLink.Change(ExternalChange.PauseUntil(ID, null, ""), false))
        T.eq("link.id-upper-normalized", ch("wakelu://on?id=${ID.uppercase()}")!!.change, ExternalChange.SetEnabled(ID, true, "") as ExternalChange)
        T.eq("link.open", DeepLinks.parse("wakelu://open?id=$ID"), DeepLink.Open(ID) as DeepLink)
        T.eq("link.alarms", DeepLinks.parse("wakelu://alarms"), DeepLink.Open("") as DeepLink)
        T.eq("link.alarms-slash", DeepLinks.parse("wakelu://alarms/"), DeepLink.Open("") as DeepLink)
        T.test("link.max-len-ok") { DeepLinks.parse("wakelu://add?time=7:00&x=" + "a".repeat(DeepLinks.MAX_LEN - 27)) is DeepLink.Change }
        T.test("link.past-date-parses") { spec("wakelu://add?time=7:00&date=2001-01-01") != null } // External rejects it (bad:past-date)
        T.test("link.past-date-rejected-by-external") {
            Exec.ap(ch("wakelu://add?time=7:00&date=2001-01-01")!!.change, "deeplink").reason == "bad:past-date"
        }
        T.test("link.off-needs-approval-then-allow") {
            val c = ch("wakelu://off?id=$ID")!!.change
            Exec.ap(c, "deeplink").status == ApplyStatus.NEEDS_APPROVAL && Exec.ap(c, "deeplink", approved = true).status == ApplyStatus.APPLIED
        }
        T.check("link.count>=80", badCases.size + 40 >= 80) { "only ${badCases.size + 40}" }
    }
}
