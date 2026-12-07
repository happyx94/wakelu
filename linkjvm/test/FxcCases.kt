package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.backup.ApplyStatus
import com.lulabs.wakelu.backup.Change
import com.lulabs.wakelu.backup.ChangeAction
import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkCredsCodec
import com.lulabs.wakelu.link.LinkJson
import com.lulabs.wakelu.link.LinkReliability
import com.lulabs.wakelu.link.LinkState
import com.lulabs.wakelu.link.LinkStateJson
import com.lulabs.wakelu.link.LinkStatusView
import com.lulabs.wakelu.link.PushMode
import com.lulabs.wakelu.link.PushPolicy
import com.lulabs.wakelu.link.PushTrust
import com.lulabs.wakelu.link.ServerStatus
import java.io.File

/*
 * Wakelu 1.0 lane FXC (Link carry-overs, Nov 10 2026). Pure cases + Android-layer text witnesses (res/android-src):
 *   SHOULD-R1  PushTrust: the 6 h periodic only when push works AND the phone can trust it to wake Wakelu (not a
 *              battery-optimized Xiaomi / HyperOS, not background-restricted, not in the RESTRICTED standby bucket, no
 *              missed push in the last 72 h); else 30 min. Missed-push detection from command createdAt vs pings.
 *              Replays QR2's HyperOS measurements (3/3 background pings not delivered; 10m44s / 9m32s / 8m10s).
 *   QE1 NIT-1  the push line says "checking" while the push state is unknown (not "No instant updates…").
 *   QR2 NIT-R1 a rename says the new name     NIT-R2 zh time spacing     NIT-R3 no bare colon without a range
 *   QR2 NIT-R4 Undo failure says why          UX R4-15 bullets          R4-16 EN quotes a label     U1-17 level lines
 *   no-credentials: Link shows "Not available…" and nothing reaches the network.
 */
object FxcCases {
    private const val MIN = 60_000L
    private const val HOUR = 3_600_000L
    private val SAMSUNG = PushTrust.Device(xiaomiFamily = false, batteryUnrestricted = false, backgroundRestricted = false)
    /** A HyperOS phone with battery optimization ON (the QR2 measurements). */
    private val XIAOMI_OPT = PushTrust.Device(xiaomiFamily = true, batteryUnrestricted = false, backgroundRestricted = false)
    private val XIAOMI_FREE = PushTrust.Device(xiaomiFamily = true, batteryUnrestricted = true, backgroundRestricted = false)
    private val LAST_SYNC = F.NOW - 60 * MIN
    /** Link on, push working (token sent, server "ok"), last good sync an hour ago, no ping since. */
    private val ON = LinkState(enabled = true, status = ServerStatus.CONNECTED, push = PushMode.AVAILABLE, pushToken = "tok-1",
        pushTokenSent = true, serverPush = PushPolicy.OK, lastSyncAt = LAST_SYNC, lastContactAt = LAST_SYNC)

    fun run(root: File) {
        T.group = "fxc"
        trust()
        period()
        missed()
        line()
        json()
        copy()
        strings(root)
        noCredentials(root)
        android(root)
    }

    // ------------------------------------------------------------------------------------------ SHOULD-R1: trust
    private fun trust() {
        val w = { d: PushTrust.Device, st: LinkState -> PushTrust.why(d, st, F.NOW) }
        T.eq("fxc.trust.samsung", w(SAMSUNG, ON), PushTrust.Why.NONE)
        T.eq("fxc.trust.hyperos-optimized", w(XIAOMI_OPT, ON), PushTrust.Why.XIAOMI_BATTERY)
        T.eq("fxc.trust.hyperos-unrestricted", w(XIAOMI_FREE, ON), PushTrust.Why.NONE)
        T.eq("fxc.trust.hyperos-battery-unknown", w(PushTrust.Device(true, null, false), ON), PushTrust.Why.XIAOMI_BATTERY)
        T.eq("fxc.trust.other-unknown-signals", w(PushTrust.Device(false, null, null), ON), PushTrust.Why.NONE)
        T.eq("fxc.trust.bg-restricted", w(PushTrust.Device(false, true, true), ON), PushTrust.Why.BACKGROUND_RESTRICTED)
        T.eq("fxc.trust.bg-restricted-first", w(PushTrust.Device(true, true, true), ON), PushTrust.Why.BACKGROUND_RESTRICTED)
        T.eq("fxc.trust.standby-restricted", w(PushTrust.Device(false, true, false, standbyRestricted = true), ON), PushTrust.Why.STANDBY_RESTRICTED)
        T.eq("fxc.trust.missed-1h", w(SAMSUNG, ON.copy(pushMissedAt = F.NOW - HOUR)), PushTrust.Why.MISSED_PUSH)
        T.eq("fxc.trust.missed-hold-ends", w(SAMSUNG, ON.copy(pushMissedAt = F.NOW - PushTrust.MISSED_HOLD_MS)), PushTrust.Why.NONE)
        T.eq("fxc.trust.missed-hold-last-ms", w(SAMSUNG, ON.copy(pushMissedAt = F.NOW - PushTrust.MISSED_HOLD_MS + 1)), PushTrust.Why.MISSED_PUSH)
        T.eq("fxc.trust.missed-clock-set-back", w(SAMSUNG, ON.copy(pushMissedAt = F.NOW + HOUR)), PushTrust.Why.MISSED_PUSH)
        T.eq("fxc.trust.missed-broken-future", w(SAMSUNG, ON.copy(pushMissedAt = F.NOW + PushTrust.MISSED_HOLD_MS + HOUR)), PushTrust.Why.NONE)
        T.eq("fxc.trust.never-missed", ON.pushMissedAt, 0L)
        T.check("fxc.trust.trusted-matches-why", listOf(SAMSUNG, XIAOMI_OPT, XIAOMI_FREE).all { d ->
            PushTrust.trusted(d, ON, F.NOW) == (PushTrust.why(d, ON, F.NOW) == PushTrust.Why.NONE) })
        T.eq("fxc.trust.constants", listOf(PushTrust.PERIOD_NO_PUSH_MS, PushTrust.PERIOD_PUSH_MS, PushTrust.MISSED_AFTER_MS, PushTrust.MISSED_HOLD_MS),
            listOf(30 * MIN, 6 * HOUR, 5 * MIN, 72 * HOUR))
    }

    // ------------------------------------------------------------------------------------------ SHOULD-R1: period
    private fun period() {
        T.eq("fxc.period.table", listOf(PushTrust.periodMs(true, true), PushTrust.periodMs(true, false), PushTrust.periodMs(false, true),
            PushTrust.periodMs(false, false)), listOf(6 * HOUR, 30 * MIN, 30 * MIN, 30 * MIN))
        fun p(d: PushTrust.Device, st: LinkState) = PushTrust.periodMs(PushPolicy.working(st), PushTrust.trusted(d, st, F.NOW))
        // QR2 SHOULD-R1: the HyperOS phone with battery optimization ON counted push as working -> 6 h; now 30 min
        T.eq("fxc.period.qr2-hyperos", p(XIAOMI_OPT, ON), 30 * MIN)
        T.eq("fxc.period.hyperos-unrestricted", p(XIAOMI_FREE, ON), 6 * HOUR)
        T.eq("fxc.period.samsung", p(SAMSUNG, ON), 6 * HOUR)
        T.eq("fxc.period.samsung-after-miss", p(SAMSUNG, ON.copy(pushMissedAt = F.NOW - MIN)), 30 * MIN)
        T.eq("fxc.period.samsung-73h-after-miss", p(SAMSUNG, ON.copy(pushMissedAt = F.NOW - 73 * HOUR)), 6 * HOUR)
        T.eq("fxc.period.no-token", p(SAMSUNG, ON.copy(pushToken = "")), 30 * MIN)
        T.eq("fxc.period.server-none", p(SAMSUNG, ON.copy(serverPush = PushPolicy.NONE)), 30 * MIN)
        T.eq("fxc.period.no-play-services", p(SAMSUNG, ON.copy(push = PushMode.UNAVAILABLE)), 30 * MIN)
        // worst case for a missed background push on HyperOS: 6 h -> 30 min (the periodic interval)
        T.check("fxc.period.qr2-worst-case-12x-shorter", 6 * HOUR / p(XIAOMI_OPT, ON) == 12L)
    }

    // ------------------------------------------------------------------------------------------ SHOULD-R1: missed
    private fun missed() {
        fun m(st: LinkState, created: List<Long>, skew: Long = 0L, now: Long = F.NOW) = PushTrust.missed(st, created, now, skew)
        // QR2 step 5: add4 / add5 / add6 waited 10 min 44 s / 9 min 32 s / 8 min 10 s with no ping, ended by opening the app
        val qr2 = listOf(10 * MIN + 44_000, 9 * MIN + 32_000, 8 * MIN + 10_000)
        T.check("fxc.missed.qr2-each", qr2.all { m(ON, listOf(F.NOW - it)) == F.NOW })
        T.eq("fxc.missed.qr2-together", m(ON, qr2.map { F.NOW - it }), F.NOW)
        T.eq("fxc.missed.4min-no", m(ON, listOf(F.NOW - 4 * MIN)), null)
        T.eq("fxc.missed.5min-yes", m(ON, listOf(F.NOW - 5 * MIN)), F.NOW)
        T.eq("fxc.missed.fresh-and-old", m(ON, listOf(F.NOW - MIN, F.NOW - 11 * MIN)), F.NOW)
        T.eq("fxc.missed.ping-since-sync", m(ON.copy(lastPingAt = LAST_SYNC + 1), listOf(F.NOW - 11 * MIN)), null)
        T.eq("fxc.missed.old-ping", m(ON.copy(lastPingAt = LAST_SYNC - 1), listOf(F.NOW - 11 * MIN)), F.NOW)
        T.eq("fxc.missed.push-woken", m(PushTrust.pinged(ON, F.NOW - 30_000), listOf(F.NOW - 6 * MIN)), null)
        T.eq("fxc.missed.created-before-last-sync", m(ON, listOf(LAST_SYNC - 1)), null)
        T.eq("fxc.missed.never-synced", m(ON.copy(lastSyncAt = 0), listOf(F.NOW - 11 * MIN)), null)
        T.eq("fxc.missed.no-commands", m(ON, emptyList()), null)
        T.eq("fxc.missed.created-zero", m(ON, listOf(0L)), null)
        T.eq("fxc.missed.link-off", m(ON.copy(enabled = false), listOf(F.NOW - 11 * MIN)), null)
        T.eq("fxc.missed.push-not-working", m(ON.copy(serverPush = PushPolicy.NONE), listOf(F.NOW - 11 * MIN)), null)
        T.eq("fxc.missed.no-token", m(ON.copy(pushToken = ""), listOf(F.NOW - 11 * MIN)), null)
        // skew = phone - server (LinkReliability.skew): created at the server's clock, judged at the phone's
        val ahead = LinkReliability.skew(F.NOW, F.NOW - 3 * MIN)   // phone 3 min ahead
        val behind = LinkReliability.skew(F.NOW, F.NOW + 3 * MIN)  // phone 3 min behind
        T.eq("fxc.missed.skew-values", listOf(ahead, behind), listOf(3 * MIN, -3 * MIN))
        T.eq("fxc.missed.skew-ahead", m(ON, listOf(F.NOW - 7 * MIN), ahead), null)        // waited 4 min on the phone's clock
        T.eq("fxc.missed.skew-behind", m(ON, listOf(F.NOW - 3 * MIN), behind), F.NOW)     // waited 6 min
        T.eq("fxc.missed.skew-ahead-long", m(ON, listOf(F.NOW - 9 * MIN), ahead), F.NOW)  // waited 6 min
        // the whole loop: a miss -> pushMissedAt -> 30 min for 72 h on a phone that otherwise trusts push
        val at = m(ON, listOf(F.NOW - 11 * MIN))!!
        val after = ON.copy(pushMissedAt = at, lastSyncAt = F.NOW)
        T.eq("fxc.missed.loop-30min", PushTrust.periodMs(PushPolicy.working(after), PushTrust.trusted(SAMSUNG, after, F.NOW + MIN)), 30 * MIN)
        T.eq("fxc.missed.loop-71h", PushTrust.periodMs(true, PushTrust.trusted(SAMSUNG, after, F.NOW + 71 * HOUR)), 30 * MIN)
        T.eq("fxc.missed.loop-72h", PushTrust.periodMs(true, PushTrust.trusted(SAMSUNG, after, F.NOW + 72 * HOUR)), 6 * HOUR)
        // a later ping does not end the hold early (HyperOS delivers pings in the foreground and drops them in the background)
        T.eq("fxc.missed.ping-keeps-hold", PushTrust.why(SAMSUNG, PushTrust.pinged(after, F.NOW + HOUR), F.NOW + HOUR), PushTrust.Why.MISSED_PUSH)
        T.eq("fxc.missed.pinged-sets-time", PushTrust.pinged(ON, 12345L).lastPingAt, 12345L)
        T.check("fxc.missed.pinged-only-time", PushTrust.pinged(ON, 12345L).copy(lastPingAt = 0) == ON)
    }

    // ------------------------------------------------------------------------------------------ QE1 NIT-1 + R1 line
    private fun line() {
        fun l(st: LinkState, why: PushTrust.Why = PushTrust.Why.NONE, now: Long = F.NOW) = PushTrust.line(st, why, now)
        val switchOn = LinkState(enabled = true, status = ServerStatus.CONNECTING, push = PushMode.AVAILABLE)
        T.eq("fxc.line.off", l(LinkState()), PushTrust.Line.NONE)
        T.eq("fxc.line.working", l(ON), PushTrust.Line.ON)
        T.eq("fxc.line.working-xiaomi", l(ON, PushTrust.Why.XIAOMI_BATTERY), PushTrust.Line.UNSURE)
        T.eq("fxc.line.working-missed", l(ON, PushTrust.Why.MISSED_PUSH), PushTrust.Line.UNSURE)
        // QE1 NIT-1: "Connecting…" + "No instant updates on this phone" on every switch-on
        T.eq("fxc.line.switch-on-checking", l(switchOn), PushTrust.Line.CHECKING)
        T.eq("fxc.line.token-fetch-running", l(switchOn.copy(status = ServerStatus.CONNECTED, tokenAttemptAt = F.NOW - 10_000)), PushTrust.Line.CHECKING)
        T.eq("fxc.line.token-fetch-stuck", l(switchOn.copy(status = ServerStatus.CONNECTED, tokenAttemptAt = F.NOW - PushPolicy.FETCH_INFLIGHT_MS)), PushTrust.Line.OFF)
        T.eq("fxc.line.connected-no-fetch", l(switchOn.copy(status = ServerStatus.CONNECTED)), PushTrust.Line.OFF)
        T.eq("fxc.line.fetch-failed", l(switchOn.copy(tokenFailures = 1)), PushTrust.Line.OFF)
        T.eq("fxc.line.no-play-services", l(switchOn.copy(push = PushMode.UNAVAILABLE)), PushTrust.Line.OFF)
        T.eq("fxc.line.server-none", l(switchOn.copy(serverPush = PushPolicy.NONE)), PushTrust.Line.OFF)
        T.eq("fxc.line.offline", l(switchOn.copy(status = ServerStatus.OFFLINE)), PushTrust.Line.OFF)
        T.eq("fxc.line.server-none-with-token", l(ON.copy(serverPush = PushPolicy.NONE)), PushTrust.Line.OFF)
        // ON exactly when the 0.4 rule said "on" and the phone trusts push
        val states = listOf(ON, switchOn, ON.copy(pushToken = ""), ON.copy(serverPush = PushPolicy.UNREGISTERED), ON.copy(push = PushMode.UNAVAILABLE))
        T.check("fxc.line.on-iff-working", states.all { (l(it) == PushTrust.Line.ON) == PushPolicy.working(it) })
    }

    // ------------------------------------------------------------------------------------------ state file
    private fun json() {
        val st = ON.copy(lastPingAt = F.NOW - 5 * MIN, pushMissedAt = F.NOW - HOUR)
        val back = LinkStateJson.decode(LinkStateJson.encode(st))
        T.eq("fxc.json.roundtrip", back.lastPingAt to back.pushMissedAt, (F.NOW - 5 * MIN) to (F.NOW - HOUR))
        T.check("fxc.json.roundtrip-all", back == st)
        val o = LinkJson.parseObject(LinkStateJson.encode(st))!!.toMutableMap()
        o.remove("lastPingAt"); o.remove("pushMissedAt")
        val older = LinkStateJson.decode(LinkJson.write(o))
        T.eq("fxc.json.older-file", older.lastPingAt to older.pushMissedAt, 0L to 0L)
        T.check("fxc.json.older-file-rest", older == st.copy(lastPingAt = 0, pushMissedAt = 0))
        o["lastPingAt"] = -5L; o["pushMissedAt"] = -7L
        val neg = LinkStateJson.decode(LinkJson.write(o))
        T.eq("fxc.json.negative", neg.lastPingAt to neg.pushMissedAt, 0L to 0L)
        val off = LinkState.offState(st, keyLost = false)
        T.eq("fxc.json.off-keeps-miss", off.pushMissedAt to off.lastPingAt, (F.NOW - HOUR) to 0L)
        T.eq("fxc.json.off-is-off", off.enabled, false)
    }

    // ------------------------------------------------------------------------------------------ copy
    private fun copy() {
        val before = F.alarm(2, 5, 1, date = F.TODAY.plusDays(3), by = "agent:qa").copy(label = "QR2 代理 1")
        val after = before.copy(label = "QR2 代理 1 改名", updatedBy = "agent:qa", updatedAt = F.NOW)
        val rename = Change(seq = 74, at = F.NOW, by = "agent:qa", action = ChangeAction.EDIT, alarmUuid = before.uuid, before = before, after = after)
        // NIT-R1 (QR2 step 6): 「QA 變更了「05:01 · QR2 代理 1」鬧鐘」 -> names the new label
        val d = LinkCopy.done(rename)
        T.eq("fxc.copy.rename-key", d.key, LinkCopy.DONE_LABEL)
        T.eq("fxc.copy.rename-extra", d.extra, LinkCopy.Extra.Label("QR2 代理 1 改名"))
        T.eq("fxc.copy.rename-alarm-is-old", d.alarm?.label, "QR2 代理 1")
        T.eq("fxc.copy.rename-agent", d.agent, "QA")
        T.eq("fxc.copy.rename-activity", LinkCopy.activity(listOf(rename), emptyList()).single().msg.key, LinkCopy.DONE_LABEL)
        T.eq("fxc.copy.rename-and-time", LinkCopy.done(rename.copy(after = after.copy(hour = 6))).key, "link_done_edit")
        T.eq("fxc.copy.rename-and-volume", LinkCopy.done(rename.copy(after = after.copy(volume = 40))).key, "link_done_edit_plain")
        T.eq("fxc.copy.label-cleared", LinkCopy.done(rename.copy(after = after.copy(label = ""))).key, "link_done_edit_plain")
        T.eq("fxc.copy.volume-only", LinkCopy.done(rename.copy(after = before.copy(volume = 40))).key, "link_done_edit_plain")
        T.eq("fxc.copy.rename-refused-activity", LinkCopy.activity(listOf(rename.copy(status = ApplyStatus.REJECTED, note = "forbidden:level")), emptyList())
            .single().msg.key, "link_ask_edit_plain")
        T.check("fxc.copy.label-only-fn", LinkCopy.labelOnly(before, after) && !LinkCopy.labelOnly(null, after) && !LinkCopy.labelOnly(before, before) &&
            !LinkCopy.labelOnly(before, after.copy(days = Days.WEEKDAYS)))
        // NIT-R3 (QR2 step 10): 「QA 要求新增休假日：」 with nothing after the colon (bad:range-exists, logged without dates)
        val dayOff = Change(seq = 90, at = F.NOW, by = "agent:qa", action = ChangeAction.DAYS_OFF, requestId = "qa:new-id",
            status = ApplyStatus.REJECTED, note = "bad:range-exists")
        val row = LinkCopy.activity(listOf(dayOff), emptyList()).single()
        T.eq("fxc.copy.daysoff-no-range-row", row.msg.key to row.msg.extra, "fxc_ask_daysoff_add" to LinkCopy.Extra.None)
        T.eq("fxc.copy.daysoff-no-range-why", row.reasonKey, "link_why_bad")
        T.eq("fxc.copy.no-range-keys", listOf("link_done_daysoff_add", "link_want_daysoff_remove", "link_ask_daysoff_add", "link_done_off").map {
            LinkCopy.noRangeKey(it, LinkCopy.Extra.None) }, listOf("fxc_done_daysoff_add", "fxc_want_daysoff_remove", "fxc_ask_daysoff_add", "link_done_off"))
        T.eq("fxc.copy.range-kept", LinkCopy.noRangeKey("link_ask_daysoff_add", LinkCopy.Extra.Range("2027-06-01", "2027-06-01")), "link_ask_daysoff_add")
        // NIT-R4 (QR2 step 13): Undo of a change whose alarm was deleted -> 「無法復原這項變更」 with no reason
        T.eq("fxc.copy.undo-why", listOf("unknown-alarm", "unknown-range", "already-undone", "dup:APPLIED", "gone", "unknown-change", "not-undoable",
            "not-agent-change", "internal:IllegalStateException", "", null).map { LinkCopy.undoFailKey(it) },
            listOf("fxc_undo_why_gone", "fxc_undo_why_range", "fxc_undo_why_done", "fxc_undo_why_done", "fxc_undo_why_old", "fxc_undo_why_old",
                "fxc_undo_why_cant", "fxc_undo_why_cant", null, null, null))
        // NIT-R2 / R4-17: no space before 上午 / 下午, one before digits
        T.eq("fxc.copy.zh-gap", listOf("07:20", "上午\u00A07:20", "下午 7:20", "").map { LinkCopy.zhTimeGap(it) }, listOf(" 07:20", "上午\u00A07:20", "下午 7:20", ""))
        T.check("fxc.copy.fxc-keys-unique", LinkCopy.fxcKeys().size == LinkCopy.fxcKeys().toSet().size && LinkCopy.fxcKeys().all { it.startsWith("fxc_") })
        T.check("fxc.copy.fxc-keys-not-link", LinkCopy.allKeys().none { it.startsWith("fxc_") })
    }

    // ------------------------------------------------------------------------------------------ strings
    private const val SIMPLIFIED = "设钟闹关开删时络连应请过这个为们网动发现复选择显确认许绝销间点变权码复态无访启钥务们给让还"
    private val PH = Regex("%(\\d+)\\$[sd]")

    private fun strings(root: File) {
        val enF = File(root, "res/values/strings_10fxc.xml"); val zhF = File(root, "res/values-zh-rTW/strings_10fxc.xml")
        T.check("fxc.str.staged", enF.isFile && zhF.isFile) { "stage_linkjvm.sh copies strings_10fxc.xml" }
        if (!enF.isFile || !zhF.isFile) return
        val en = StringsCases.parse(enF); val zh = StringsCases.parse(zhF)
        val e = en.associate { it.name to it.value }; val z = zh.associate { it.name to it.value }
        T.eq("fxc.str.same-names", e.keys.sorted(), z.keys.sorted())
        T.eq("fxc.str.unique", listOf(en.size, zh.size), listOf(e.size, z.size))
        T.eq("fxc.str.keys-exist", LinkCopy.fxcKeys().filter { it !in e || it !in z }, emptyList<String>())
        T.eq("fxc.str.all-used", e.keys.filter { it !in LinkCopy.fxcKeys() }, emptyList<String>())
        T.eq("fxc.str.all-fxc", e.keys.filter { !it.startsWith("fxc_") }, emptyList<String>())
        T.eq("fxc.str.placeholders", e.keys.filter { n -> PH.findAll(e.getValue(n)).map { it.value }.toSet() != PH.findAll(z[n] ?: "").map { it.value }.toSet() },
            emptyList<String>())
        T.eq("fxc.str.apostrophes", (en + zh).filter { Regex("(?<!\\\\)'").containsMatchIn(it.value) }.map { it.name }, emptyList<String>())
        T.eq("fxc.str.percent", (en + zh).filter { it.value.replace(PH, "").contains('%') }.map { it.name }, emptyList<String>())
        T.eq("fxc.str.zh-traditional", zh.filter { s -> s.value.any { it in SIMPLIFIED } }.map { it.name }, emptyList<String>())
        T.check("fxc.str.no-names", (en + zh).none { it.value.contains("@") || it.value.contains("example.com") })
        T.eq("fxc.str.zh-app-name", zh.filter { it.value.replace("Wakelu Link", "").contains("Wakelu") }.map { it.name }, emptyList<String>())
        T.check("fxc.str.zh-no-step-pattern", zh.none { it.value.contains("至 %") || it.value.contains("每 %") })
        T.check("fxc.str.unsure-30min", e["fxc_link_push_unsure"]!!.contains("every 30 minutes") && z["fxc_link_push_unsure"]!!.contains("每 30 分鐘") &&
            z["fxc_link_push_unsure"]!!.contains("晨曦時鐘") && PushTrust.PERIOD_NO_PUSH_MS == 30 * MIN)
        T.eq("fxc.str.rename", e["fxc_done_label"] to z["fxc_done_label"], "%1\$s renamed the %2\$s alarm to “%3\$s”" to "%1\$s 將「%2\$s」鬧鐘改名為「%3\$s」")
        T.check("fxc.str.zh-daysoff-term", zh.filter { it.name.contains("daysoff") }.all { it.value.contains("休假日") })
        // R4-16: EN "10:00 PM “Q3 owner B: a forty-character label test”" inside "the %2$s alarm"; zh keeps the dot inside 「」
        val link = StringsCases.parse(File(root, "res/values/strings_link.xml")).associate { it.name to it.value }
        val linkZh = StringsCases.parse(File(root, "res/values-zh-rTW/strings_link.xml")).associate { it.name to it.value }
        val named = String.format(e.getValue("fxc_alarm_named"), "10:00 PM", "Q3 owner B: a forty-character label test")
        T.eq("fxc.str.r416-en", String.format(link.getValue("link_ask_delete"), "QA", named, ""),
            "QA asked to delete the 10:00 PM “Q3 owner B: a forty-character label test” alarm")
        T.eq("fxc.str.r416-zh", String.format(z.getValue("fxc_alarm_named"), "22:00", "Q3"), "22:00 · Q3")
        // NIT-R2: the three edit templates end in 「改為 / 改到%3$s」 (no space); the time brings its own when it starts with a digit
        T.eq("fxc.str.r2-templates", listOf("link_done_edit" to "鬧鐘改為%3\$s", "link_want_edit" to "將它改到%3\$s", "link_ask_edit" to "鬧鐘改為%3\$s")
            .filter { (k, end) -> !linkZh.getValue(k).endsWith(end) }.map { it.first }, emptyList<String>())
        T.eq("fxc.str.r2-24h", String.format(linkZh.getValue("link_done_edit"), "QA", "07:00 · QR2 主人 A", LinkCopy.zhTimeGap("07:20")),
            "QA 將「07:00 · QR2 主人 A」鬧鐘改為 07:20")
        T.eq("fxc.str.r2-12h", String.format(linkZh.getValue("link_ask_edit"), "QA", "上午 7:00", LinkCopy.zhTimeGap("上午 7:15")),
            "QA 要求將「上午 7:00」鬧鐘改為上午 7:15")
        // R4-15: "What Link shares" as 5 bullets + 2 sentences (same terms: StringsCases.shares-body-*)
        T.eq("fxc.str.r415-bullets", listOf(link, linkZh).map { m -> m.getValue("link_shares_body").split("\\n").count { it.startsWith("• ") } }, listOf(5, 5))
        T.check("fxc.str.r415-paragraphs", listOf(link, linkZh).all { it.getValue("link_shares_body").contains("\\n\\n") })
    }

    // ------------------------------------------------------------------------------------------ no credentials
    private fun noCredentials(root: File) {
        T.check("fxc.nocreds.decode-empty", LinkCredsCodec.decodeFull(ByteArray(0)) == null)
        T.check("fxc.nocreds.decode-garbage", LinkCredsCodec.decodeFull(ByteArray(80) { it.toByte() }) == null)
        T.eq("fxc.nocreds.status-key", LinkStatusView.of(LinkState(enabled = true, status = ServerStatus.NO_CREDENTIALS)).key, "link_status_unavailable")
        val en = StringsCases.parse(File(root, "res/values/strings_link.xml")).associate { it.name to it.value }
        val zh = StringsCases.parse(File(root, "res/values-zh-rTW/strings_link.xml")).associate { it.name to it.value }
        T.eq("fxc.nocreds.text", en["link_status_unavailable"] to zh["link_status_unavailable"],
            "Not available in this version of Wakelu" to "這個版本的晨曦時鐘無法使用此功能")
        val dir = File(root, "res/android-src")
        fun src(n: String) = File(dir, "$n.txt").takeIf { it.isFile }?.readText() ?: ""
        val ui = src("LinkSettingsActivity.kt"); val sw = src("LinkSwitch.kt"); val sync = src("LinkSync.kt"); val store = src("LinkStore.kt")
        // the screen: Link off + blocked (no credentials asset) -> "Not available…", the switch can't be turned on
        T.check("fxc.nocreds.ui-text", ui.contains("val status = if (!st.enabled && blocked != LinkSwitch.Blocked.NONE) getString(R.string.link_status_unavailable)"))
        T.check("fxc.nocreds.ui-switch", ui.contains("sw.isEnabled = st.enabled || blocked == LinkSwitch.Blocked.NONE"))
        T.check("fxc.nocreds.can-turn-on", sw.contains("LinkCreds.get(ctx) == null -> Blocked.NO_CREDENTIALS"))
        val o0 = sw.indexOf("fun turnOn(")
        val on = if (o0 < 0) "" else sw.substring(o0, sw.indexOf("fun turnOff(", o0).takeIf { it > o0 } ?: sw.length)
        val gate = on.indexOf("if (canTurnOn(ctx) != Blocked.NONE) return false")
        T.check("fxc.nocreds.turn-on-refused-first", gate >= 0 && gate < on.indexOf("LinkStore.setEnabled(ctx, true)") && gate < on.indexOf("LinkJobs.syncNow(ctx")) { "$gate" }
        // a sync (Link on from an earlier build, asset gone): NO_CREDENTIALS before the first request
        val run = sync.substring(sync.indexOf("fun run(ctx0: Context").coerceAtLeast(0))
        val c = run.indexOf("val creds = LinkCreds.get(ctx) ?: run {")
        val nc = run.indexOf("status = ServerStatus.NO_CREDENTIALS")
        val first = run.indexOf("LinkClient.call(")
        val stop = if (nc < 0) -1 else run.indexOf("return stop()", nc)
        T.check("fxc.nocreds.sync-stops-first", c in 0 until nc && nc < stop && stop < first) { "$c $nc $stop $first" }
        // Link off: the offline POST only with credentials (none here: nothing is sent)
        T.check("fxc.nocreds.off-no-post", sw.contains("if (tellServer && device != null && creds != null && !LinkStore.enabled(ctx)) LinkClient.call("))
        T.check("fxc.nocreds.phone-call", sync.contains("val creds = LinkCreds.get(ctx) ?: return LinkHttp.Outcome.Net(\"no-credentials\")"))
        T.check("fxc.nocreds.asset-missing-null", store.contains("val c = try { ctx.applicationContext.assets.open(\"dbl/c.bin\").use { LinkCredsCodec.decodeFull(it.readBytes()) } } catch (t: Throwable) { null }"))
        T.check("fxc.nocreds.default-off", !LinkState().enabled)
    }

    // ------------------------------------------------------------------------------------------ Android layer
    private fun android(root: File) {
        val dir = File(root, "res/android-src")
        fun src(n: String) = File(dir, "$n.txt").takeIf { it.isFile }?.readText() ?: ""
        val jobs = src("LinkJobs.kt"); val push = src("PushClient.kt"); val sync = src("LinkSync.kt"); val ui = src("LinkSettingsActivity.kt")
        val notifs = src("LinkNotifs.kt"); val text = src("LinkText.kt"); val sw = src("LinkSwitch.kt")
        T.check("fxc.android.snapshot", jobs.isNotEmpty() && push.isNotEmpty()) { "stage_linkjvm.sh snapshots LinkJobs / PushClient" }
        // SHOULD-R1 wiring: every ensurePeriodic asks PushTrust; the constants are PushTrust's
        val ens = jobs.substring(jobs.indexOf("fun ensurePeriodic(").coerceAtLeast(0))
        T.check("fxc.android.r1-ensure", ens.contains("val why = if (withPush) LinkDevice.why(ctx, LinkStore.read(ctx)) else PushTrust.Why.NONE") &&
            ens.contains("val period = PushTrust.periodMs(withPush, why == PushTrust.Why.NONE)") &&
            ens.indexOf("PushTrust.periodMs") in 0 until ens.indexOf("s.schedule(JobInfo.Builder(ID_PERIODIC"))
        T.check("fxc.android.r1-constants", jobs.contains("const val PERIOD_NO_PUSH_MS = PushTrust.PERIOD_NO_PUSH_MS") && jobs.contains("const val PERIOD_PUSH_MS = PushTrust.PERIOD_PUSH_MS"))
        val d0 = jobs.indexOf("object LinkDevice")
        val dev = if (d0 < 0) "" else jobs.substring(d0, jobs.indexOf("class LinkJobService", d0).takeIf { it > d0 } ?: jobs.length)
        T.check("fxc.android.r1-signals", listOf("isIgnoringBatteryOptimizations(ctx.packageName)", "isBackgroundRestricted", "appStandbyBucket",
            "UsageStatsManager.STANDBY_BUCKET_RESTRICTED", "HealthChecks.isXiaomi()").all { dev.contains(it) }) { dev.take(300) }
        T.check("fxc.android.r1-signals-local", dev.isNotEmpty() && listOf("LinkClient", "LinkHttp", "URL(", "openConnection", "Socket", "LinkNet").none { dev.contains(it) })
        T.check("fxc.android.r1-ping", push.contains("LinkStore.commitSync(app) { PushTrust.pinged(PushPolicy.onPing(it), System.currentTimeMillis()) }"))
        val run = sync.substring(sync.indexOf("fun run(ctx0: Context").coerceAtLeast(0))
        val mp = run.indexOf("missedPush(ctx, cmds, phoneNow)"); val sp = run.indexOf("serverPush(ctx, cmds.push, phoneNow)")
        val ep = run.indexOf("LinkJobs.ensurePeriodic(ctx, withPush = PushPolicy.working(LinkStore.read(ctx)))")
        T.check("fxc.android.r1-sync-order", mp > 0 && mp < sp && sp < ep) { "$mp $sp $ep" }
        T.check("fxc.android.r1-missed-local", sync.contains("val at = PushTrust.missed(LinkStore.read(ctx), created, phoneNow, LinkReliability.skew(phoneNow, cmds.serverNow)) ?: return") &&
            sync.contains("LinkStore.commitSync(ctx) { it.copy(pushMissedAt = at) }"))
        T.check("fxc.android.r1-switch-on", sw.contains("tokenRefreshes = 0, lastPingAt = 0)"))
        // NIT-1 + R1 line
        T.check("fxc.android.line", ui.contains("PushTrust.line(st, why, System.currentTimeMillis())") && ui.contains("R.string.fxc_link_push_unsure") &&
            ui.contains("R.string.fxc_link_push_checking") && ui.contains("PushTrust.Line.ON -> R.string.link_push_on"))
        // NIT-R4: the reason reaches the failure notification
        T.check("fxc.android.r4-undo-why", notifs.contains("LinkCopy.undoFailKey(reason)") && notifs.contains("if (why != null) b.setContentText(why)") &&
            notifs.contains("reason = (r as? SyncPlan.UndoResult.NotPossible)?.reason"))
        // R4-16 + NIT-R2 + NIT-R1 rendering
        T.check("fxc.android.r416", text.contains("ctx.getString(R.string.fxc_alarm_named, t, a.label)") && !text.contains("ctx.getString(R.string.link_join, t, a.label)"))
        T.check("fxc.android.r2-gap", text.contains("if (m.extra is LinkCopy.Extra.Time && zh(ctx)) LinkCopy.zhTimeGap(it) else it"))
        T.check("fxc.android.r1-label-extra", text.contains("is LinkCopy.Extra.Label -> e.text"))
        T.eq("fxc.android.fxc-keys-mapped", LinkCopy.fxcKeys().filter { k -> k != LinkCopy.ALARM_NAMED && !k.startsWith("fxc_link_push") && !k.startsWith("fxc_level") &&
            !text.contains("\"$k\" -> R.string.$k") }, emptyList<String>())
        // U1-17: the Change access dialog lists each level with what it allows
        T.check("fxc.android.u117", ui.contains("val labels = levels.map { levelItem(it) }") && listOf("R.string.fxc_level_view_sub", "R.string.fxc_level_edit_own_sub",
            "R.string.fxc_level_full_sub").all { ui.contains(it) })
    }
}
