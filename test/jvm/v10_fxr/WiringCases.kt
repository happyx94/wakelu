package com.lulabs.wakelu.test.v10fxr

/** Source witnesses for the Android-side wiring this pure suite can't compile (read from -Dwakelu.root). */
object WiringCases {
    private fun need(s: String?, what: String, vararg parts: String) {
        if (s == null) { T.fail("$what: source missing"); return }
        for (p in parts) T.check(s.contains(p)) { "$what lacks <$p>" }
    }

    fun run() {
        T.case("fxr.wire.player_refuses_before_any_player") {
            val p = T.src("alarm/AlarmPlayer.kt")
            val b = T.body(p, "private fun playUri(")
            need(b, "AlarmPlayer.playUri", "com.lulabs.wakelu.backup.Rules.soundUriOk(sound)", "return false", "val p = newPlayer()")
            T.check(b != null && b.indexOf("Rules.soundUriOk(sound)") in 0 until b.indexOf("newPlayer()")) { "refusal before newPlayer()" }
            T.check(b != null && b.indexOf("Rules.soundUriOk(sound)") < b.indexOf("setDataSource(")) { "refusal before setDataSource" }
            // the refusal falls back to the bundled tone: start() plays the fallback whenever playUri returns false
            need(T.body(p, "fun start("), "AlarmPlayer.start", "if (!ok) playFallback()")
            // the only places that hand a sound string to the platform
            val all = java.io.File(T.root, "app/src/main/java").walk().filter { it.isFile && it.name.endsWith(".kt") }.toList()
            val ds = all.filter { it.readText().contains("setDataSource(") }.map { it.name }.sorted()
            T.eq(ds, listOf("AlarmPlayer.kt"), "files calling setDataSource")
            val rt = all.filter { it.readText().contains("RingtoneManager.getRingtone(") }.map { it.name }.sorted()
            T.eq(rt, listOf("Tones.kt"), "files calling RingtoneManager.getRingtone")
        }
        T.case("fxr.wire.display_name_and_picker_existing_uri") {
            val t = T.src("alarm/Tones.kt")
            val d = T.body(t, "fun displayName(")
            need(d, "Tones.displayName", "if (!com.lulabs.wakelu.backup.Rules.soundUriOk(sound)) return ctx.getString(R.string.tone_custom)")
            T.check(d != null && d.indexOf("Rules.soundUriOk(sound)") < d.indexOf("RingtoneManager.getRingtone(")) { "guard before getRingtone" }
            need(T.src("ui/edit/EditSheets.kt"), "EditSheets existing uri", "!it.startsWith(\"builtin:\") && com.lulabs.wakelu.backup.Rules.soundUriOk(it) }")
            need(T.src("clocks/ui/timer/TimerSheets.kt"), "TimerSheets existing uri", "!it.startsWith(\"builtin:\") && com.lulabs.wakelu.backup.Rules.soundUriOk(it) }")
        }
        T.case("fxr.wire.pickers_guarded") {
            val e = T.src("ui/edit/EditSheets.kt")
            val r = T.body(e, "fun EditAlarmActivity.onSoundResult(")
            T.check(r != null && Regex("Rules\\.sound(UriOk|OkLocal)\\(").findAll(r).count() >= 2) { "EditSheets.onSoundResult guards both picker results" }
            need(r, "EditSheets.onSoundResult", "R.string.edit_sound_failed")
            val ts = T.src("clocks/ui/timer/TimerSheets.kt")
            val pick = ts?.indexOf("Clocks.setTimerSound(act, id, base.copy(sound = uri.toString()))") ?: -1
            T.check(ts != null && pick > 0 && ts.lastIndexOf("Rules.soundUriOk(uri.toString())", pick) in 0 until pick) { "TimerSheets checks the picked URI before setTimerSound" }
        }
        T.case("fxr.wire.decoders_use_local_rule") {
            val c = T.src("backup/Codec.kt")
            T.eq(c?.let { Regex("!Rules\\.soundOkLocal\\(sound\\)").findAll(it).count() }, 2, "Codec alarm + defaultSound")
            need(T.src("clocks/rt/ClocksTypes.kt"), "TimerSound.clean", "!com.lulabs.wakelu.backup.Rules.soundOkLocal(s.sound)")
        }
        T.case("fxr.wire.snooze_and_quickboot") {
            val a = T.src("alarm/AlarmIntentActivity.kt")
            need(a, "AlarmIntentActivity", "EventGuards.snoozeOverrideMin(dur)", "EventGuards.snoozeShownMin(dur,")
            T.check(a != null && !a.contains("coerceAtMost(24 * 60)") && !a.contains("coerceAtMost(1440)")) { "old 24 h cap gone" }
            val s = T.src("alarm/SystemEventReceiver.kt")
            need(s, "SystemEventReceiver", "if (action == EventGuards.ACTION_QUICKBOOT_POWERON)", "SystemClock.elapsedRealtime()",
                "if (!EventGuards.quickbootActs(up))")
            val k = s?.indexOf("EventGuards.quickbootActs(") ?: -1
            T.check(s != null && k in 0 until s.indexOf("when (action)")) { "SystemEventReceiver: guard before the action switch" }
            T.check(s != null && s.contains("Intent.ACTION_BOOT_COMPLETED") && s.contains("Intent.ACTION_LOCKED_BOOT_COMPLETED")) { "boot paths kept" }
            val r = T.src("clocks/rt/TimerReceivers.kt")
            val sys = r?.let { val i = it.indexOf("class ClocksSystemReceiver"); if (i >= 0) it.substring(i) else null }
            need(sys, "ClocksSystemReceiver", "if (a == EventGuards.ACTION_QUICKBOOT_POWERON)", "if (!EventGuards.quickbootActs(up))",
                "\"android.intent.action.QUICKBOOT_POWERON\" -> \"quickboot\"")
            T.check(sys != null && sys.indexOf("EventGuards.quickbootActs(") in 0 until sys.indexOf("goAsync()")) { "ClocksSystemReceiver: guard before goAsync" }
        }
        T.case("fxr.wire.link_traffic_tag_and_redaction") {
            val c = T.src("link/LinkClient.kt")
            val call = T.body(c, "fun call(")
            need(call, "LinkClient.call", "val prevTag = android.net.TrafficStats.getThreadStatsTag()",
                "android.net.TrafficStats.setThreadStatsTag(com.lulabs.wakelu.link.push.Fis.TRAFFIC_TAG)",
                "android.net.TrafficStats.setThreadStatsTag(prevTag)")
            val set = call?.indexOf("setThreadStatsTag(com.lulabs.wakelu.link.push.Fis.TRAFFIC_TAG)") ?: -1
            T.check(call != null && set in 0 until call.indexOf("url.openConnection()")) { "tag set before the socket opens" }
            val fin = call?.lastIndexOf("} finally {") ?: -1
            T.check(call != null && fin > 0 && call.indexOf("setThreadStatsTag(prevTag)") > fin) { "tag restored in finally" }
            // the Play stub replaces object LinkClient whole: no import of link/push/ may sit in the file head
            val head = c?.substringBefore("object LinkClient {") ?: ""
            T.check(c != null && !head.contains("link.push") && !head.contains("TrafficStats")) { "LinkClient head unchanged (Play stub keeps the head verbatim)" }
            need(T.src("link/push/Fis.kt"), "Fis", "const val TRAFFIC_TAG = 0x4C4E4B31")
            val f = T.src("link/push/FcmLog.kt")
            val r = T.body(f, "fun redact(")
            need(r, "FcmLog.redact", "MessageDigest.getInstance(\"SHA-256\")", "\"<len \" + s.length + \" sha256:\"")
            T.check(r != null && !r.contains("s.take(") && !r.contains("substring(")) { "no prefix of the value" }
            need(T.src("link/LinkWire.kt"), "LinkWire.Registered", "override fun toString() = \"Registered(<redacted>)\"")
        }
        T.case("fxr.wire.missed_reason") {
            val n = T.body(T.src("alarm/Notifs.kt"), "fun postMissedAll(")
            need(n, "Notifs.postMissedAll", "whyIf: ((Ring) -> Boolean)? = null", "why = if (whyIf == null || whyIf(ring)) why else null")
            val o = T.body(T.src("data/AlarmRepo.kt"), "fun onClockChanged(")
            need(o, "AlarmRepo.onClockChanged", "com.lulabs.wakelu.alarm.EventGuards.missedByClockChange(it.at, wallNow, up)",
                "val wallNow = System.currentTimeMillis(); val up = android.os.SystemClock.elapsedRealtime()")
            T.check(o != null && o.indexOf("AlarmScheduler.fireDue(ctx)") < o.indexOf("val wallNow")) { "clock read after the due pass" }
            need(T.src("alarm/AlarmReceiver.kt"), "AlarmReceiver", "Notifs.postMissedAll(ctx, r.missed)   //")
        }
        T.case("fxr.wire.overtime_floor") {
            val a = T.src("clocks/rt/TimerRingActivity.kt")
            val b = T.body(a, "private fun block(")
            need(b, "TimerRingActivity.block", "val lo = OvertimeFit.floorPx(minPx, maxPx, boxH)", "if (lo in 1 until maxPx)")
            T.check(b != null && b.indexOf("val boxH =") in 0 until b.indexOf("val over =")) { "boxH computed before the overtime view" }
            T.check(b != null && Regex("val boxH =").findAll(b).count() == 1) { "one boxH" }
        }
    }
}
