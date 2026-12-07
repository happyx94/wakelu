package com.lulabs.wakelu.test.clocks.rt

import com.lulabs.wakelu.clocks.rt.RtCodes
import com.lulabs.wakelu.clocks.rt.RtDoc
import com.lulabs.wakelu.clocks.rt.RtOps
import com.lulabs.wakelu.clocks.rt.RtSide
import com.lulabs.wakelu.clocks.rt.RtSnap
import com.lulabs.wakelu.clocks.rt.TimerSound
import com.lulabs.wakelu.clocks.timer.ClocksCodec
import com.lulabs.wakelu.clocks.timer.ClocksState
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.clocks.timer.StopwatchPhase
import com.lulabs.wakelu.clocks.timer.TimerPhase

/** Shared helpers: a fixed boot, wall = WALL0 + elapsed. */
object H {
    const val WALL0 = 1_762_700_000_000L
    fun n(e: Long, boot: Int = 1, wallShift: Long = 0L): Now = Now(e, WALL0 + e + wallShift, boot)
    val empty = RtSnap(ClocksState(), RtSide())
    private var k = 0
    fun ids(vararg xs: String): () -> String { val q = ArrayDeque(xs.toList()); return { q.removeFirstOrNull() ?: "auto-${k++}" } }
    /** A snap with timers started at elapsed 0 with the given lengths (ids t1, t2, ...). */
    fun running(vararg lens: Long): RtSnap {
        var s = empty
        lens.forEachIndexed { i, l -> s = RtOps.startTimer(s, n(0), l, "", 1, null, true, ids("t${i + 1}")).snap }
        return s
    }
}

object CodesCases {
    fun run() {
        T.case("codes.ops_in_space_and_distinct") {
            val rcs = RtCodes.ALL_OPS.map { RtCodes.rc(it) }
            T.check(rcs.all { RtCodes.inSpace(it) }) { "out of space: $rcs" }
            T.eq(rcs.toSet().size, rcs.size, "distinct")
            T.eq(RtCodes.ALL_OPS.toSet().size, RtCodes.ALL_OPS.size, "ops distinct")
        }
        T.case("codes.no_overlap_with_base_fixed_codes") {
            val base = RtCodes.TAKEN_FIXED_CODES.toList() + (1..7) + (10..25)
            for (op in RtCodes.ALL_OPS) T.check(RtCodes.rc(op) !in base) { "rc(${op}) overlaps base" }
            T.check(!RtCodes.inSpace(0)) { "0 in space" }
        }
        T.case("codes.no_overlap_with_alarmPiCode_formula") {
            // alarm/Notifs.kt: (1 shl 30) or ((alarmId and 0x3FFFFFF) shl 4) or (kind and 0xF)
            val r = java.util.Random(7)
            for (i in 0 until 20_000) {
                val id = if (i < 16) i.toLong() else r.nextLong()
                val kind = r.nextInt(16)
                val c = (1 shl 30) or ((id and 0x3FFFFFFL).toInt() shl 4) or (kind and 0xF)
                if (RtCodes.inSpace(c)) { T.fail("alarmPiCode $c in space (id=$id kind=$kind)"); break }
            }
        }
        T.case("codes.no_overlap_with_widget_rc_formula") {
            // widget/WidgetIntents: ((id % 0x0FFFFFFF) shl 3) | op, op 0..5 (0 = broadcasts / WidgetPinImpl), ANY id:
            // small, huge, negative, and the ids that land exactly on our band (id % 0x0FFFFFFF = 0x0400_0000..0x0400_00FF)
            val r = java.util.Random(11)
            val ids = ArrayList<Long>()
            for (i in 0 until 20_000) ids += if (i % 2 == 0) (r.nextLong() and 0x3FFFFFFL) else r.nextLong()
            for (k in 0L..0x1FFL) { ids += 0x0400_0000L + k; ids += 0x0FFFFFFFL + 0x0400_0000L + k; ids += -k }
            ids += listOf(0L, 1L, Long.MAX_VALUE, Long.MIN_VALUE, 0x0FFFFFFEL)
            var hits = 0
            for (id in ids) for (op in 0..5) {
                val c = (((id % 0x0FFFFFFFL).toInt()) shl 3) or op
                if (RtCodes.inSpace(c)) hits++
            }
            T.eq(hits, 0, "widget codes in our band (${ids.size} ids x 6 ops)")
            // and the band itself: every rc() has low bits 7, which no widget code has
            for (op in RtCodes.ALL_OPS) T.eq(RtCodes.rc(op) and 7, 7, "low bits of rc($op)")
        }
        T.case("codes.no_overlap_with_bedtime_and_link") {
            for (op in 0..0xFF) {
                val c = RtCodes.rc(op)
                T.check(c !in RtCodes.TAKEN_BEDTIME_CODES) { "rc($op) in Bedtime band" }
                T.check(c != 7300 && c != 0x0BED) { "rc($op) = Link 7300 / Bedtime id" }
                T.check((c and (1 shl 30)) == 0) { "rc($op) has bit 30 (alarmPiCode)" }
            }
            // Link approval codes count up from 100_000 and LinkIds.code(seq) = seq below 2^32: how many before our band
            val gap = RtCodes.SPACE_BASE.toLong() - RtCodes.LINK_APPROVAL_FIRST
            T.check(gap > 500_000_000L) { "Link counters reach our band after only $gap" }
            for (c in RtCodes.TAKEN_BEDTIME_CODES) if (RtCodes.inSpace(c)) { T.fail("bedtime $c in space"); break }
        }
        T.case("codes.channels_and_tags_disjoint") {
            T.eq(RtCodes.CHANNELS.toSet().size, RtCodes.CHANNELS.size, "channels distinct")
            for (c in RtCodes.CHANNELS) T.check(c !in RtCodes.TAKEN_CHANNELS) { "channel $c taken" }
            for (t in RtCodes.TAKEN_TAGS) {
                T.check(!t.startsWith(RtCodes.TAG_PREFIX)) { "taken tag $t has our prefix" }
                T.eq(RtCodes.timerIdOfTag(t), null, "timerIdOfTag($t)")
            }
            T.check(RtCodes.TAG_RING_FALLBACK.startsWith(RtCodes.TAG_PREFIX) && RtCodes.TAG_PERM.startsWith(RtCodes.TAG_PREFIX)) { "prefix" }
            T.check(RtCodes.TAG_STORE_ERROR.startsWith(RtCodes.TAG_PREFIX) && RtCodes.timerIdOfTag(RtCodes.TAG_STORE_ERROR) == null) { "store tag" }
            T.check(RtCodes.TAG_READ_ERROR.startsWith(RtCodes.TAG_PREFIX) && RtCodes.timerIdOfTag(RtCodes.TAG_READ_ERROR) == null &&
                RtCodes.TAG_READ_ERROR != RtCodes.TAG_STORE_ERROR) { "read tag (FX4)" }
            T.check(RtCodes.timerIdOfTag(RtCodes.TAG_RING_FALLBACK) == null) { "fallback tag parsed as a timer" }
        }
        T.case("codes.notification_ids_distinct_and_not_base") {
            val ids = listOf(RtCodes.NID_RING, RtCodes.NID_TIMER, RtCodes.NID_MORE, RtCodes.NID_STOPWATCH, RtCodes.NID_MISSED, RtCodes.NID_PERM,
                RtCodes.NID_STORE_ERROR, RtCodes.NID_READ_ERROR)
            T.check(ids.all { it in 4201..4209 }) { "ids outside 4201..4209: $ids" }
            T.eq(ids.toSet().size, ids.size, "distinct")
            for (i in ids) T.check(i !in RtCodes.BASE_UNTAGGED_IDS && i != 0x0BED && i != 7300) { "$i is a taken id" }
            T.check(RtCodes.timerTag("x").startsWith(RtCodes.TAG_PREFIX) && RtCodes.missedTag("x").startsWith(RtCodes.TAG_PREFIX)) { "tag prefix" }
            T.check(RtCodes.TAG_MORE.startsWith(RtCodes.TAG_PREFIX) && RtCodes.TAG_STOPWATCH.startsWith(RtCodes.TAG_PREFIX)) { "tag prefix 2" }
        }
        T.case("codes.timer_uri_round_trip") {
            for (id in listOf("0b8f4c1e-2c5d-4a43-9d34-7f1f0e3b2a11", "計時:1/2", "a b%c", "x", "~._-")) {
                val u = RtCodes.timerUri(id)
                T.check(u.startsWith("wakelu-timer:")) { "scheme $u" }
                T.check(u.all { it.code in 0x21..0x7E }) { "non-ascii or space in $u" }
                T.eq(RtCodes.idOfUri(u), id, "round trip $id")
            }
        }
        T.case("codes.idOfUri_rejects_foreign") {
            T.eq(RtCodes.idOfUri(null), null, "null")
            T.eq(RtCodes.idOfUri("content://x/1"), null, "foreign")
            T.eq(RtCodes.idOfUri("wakelu-timer:"), null, "empty")
            T.eq(RtCodes.idOfUri("wakelu-timer:%G1"), null, "bad hex")
            T.eq(RtCodes.idOfUri("wakelu-timer:%4"), null, "short pct")
        }
        T.case("codes.tag_parse") {
            T.eq(RtCodes.timerIdOfTag(RtCodes.timerTag("abc")), "abc", "tag")
            T.eq(RtCodes.timerIdOfTag(RtCodes.TAG_MORE), null, "more")
            T.eq(RtCodes.timerIdOfTag("missed"), null, "base tag")
            T.eq(RtCodes.timerIdOfTag(null), null, "null")
        }
        T.case("codes.rc_rejects_big_op") {
            var threw = false
            try { RtCodes.rc(0x100) } catch (e: IllegalArgumentException) { threw = true }
            T.check(threw) { "rc(0x100) accepted" }
            T.eq(RtCodes.rc(0), RtCodes.SPACE_BASE or 7, "rc(0)")
            T.eq(RtCodes.rc(0xFF), RtCodes.SPACE_END, "rc(0xFF)")
            T.check(!RtCodes.inSpace(RtCodes.SPACE_BASE) && !RtCodes.inSpace(RtCodes.SPACE_BASE or 0x10)) { "inSpace too wide" }
        }
    }
}

object DocCases {
    fun run() {
        T.case("doc.round_trip_with_side") {
            val s = H.running(60_000, 120_000)
            val side = RtSide(TimerSound("builtin:chime", 40, false), mapOf("t1" to TimerSound("content://media/1", 90, true)),
                setOf("t2"), setOf("t1"), false)
            val txt = RtDoc.encodeText(s.state, side)
            val d = RtDoc.decode(txt)
            T.eq(d.corrupt, false, "corrupt")
            T.eq(d.warnings, emptyList<String>(), "warnings")
            T.eq(d.state, s.state, "state")
            T.eq(d.side, side, "side")
        }
        T.case("doc.e1_ignores_side_key") {
            val s = H.running(60_000)
            val txt = RtDoc.encodeText(s.state, RtSide(sounds = mapOf("t1" to TimerSound())))
            val (st, w) = ClocksCodec.decode(txt)
            T.eq(w, emptyList<String>(), "E1 warnings")
            T.eq(st, s.state, "E1 state")
        }
        T.case("doc.plain_e1_doc_gives_default_side") {
            val s = H.running(60_000)
            val d = RtDoc.decode(ClocksCodec.encodeText(s.state))
            T.eq(d.side, RtSide(), "side")
            T.eq(d.warnings, emptyList<String>(), "warnings")
            T.eq(d.corrupt, false, "corrupt")
        }
        T.case("doc.corrupt_and_blank") {
            T.eq(RtDoc.decode("{\"timers\": [").corrupt, true, "truncated")
            T.eq(RtDoc.decode("[1,2]").corrupt, true, "array")
            T.eq(RtDoc.decode("\"x\"").corrupt, true, "string")
            T.eq(RtDoc.decode("").corrupt, false, "blank")
            T.eq(RtDoc.decode(null).corrupt, false, "null")
            T.eq(RtDoc.decode("{}").state, ClocksState(), "empty object = defaults")
        }
        T.case("doc.bad_side_fields_are_repaired") {
            val txt = "{\"format\":\"wakelu.clocks\",\"version\":1,\"a1rt\":{\"defaults\":{\"sound\":7,\"volume\":150,\"vibrate\":\"y\"}," +
                "\"sounds\":{\"t9\":{\"volume\":-5}},\"skipUiDelete\":[1,\"t9\"],\"hidden\":\"x\",\"swHidden\":3}}"
            val d = RtDoc.decode(txt)
            T.eq(d.corrupt, false, "corrupt")
            T.eq(d.side.defaults, TimerSound("", 100, true), "defaults repaired")
            T.eq(d.side.sounds, emptyMap<String, TimerSound>(), "t9 pruned (no such timer)")
            T.eq(d.side.skipUiDelete, emptySet<String>(), "skip pruned")
            T.eq(d.side.swHidden, false, "swHidden")
            T.check(d.warnings.size >= 5) { "warnings ${d.warnings}" }
        }
        T.case("doc.sound_clean") {
            T.eq(TimerSound.clean(TimerSound("a\u0007b", 50, true)).sound, "", "control char")
            T.eq(TimerSound.clean(TimerSound("x".repeat(3000), 50, true)).sound, "", "too long")
            T.eq(TimerSound.clean(TimerSound("builtin:pulse", 101, false)), TimerSound("builtin:pulse", 100, false), "clamp")
            T.eq(TimerSound.clean(TimerSound("content://a/b", -3, true)).volume, 0, "clamp low")
        }
        T.case("doc.prune") {
            val s = H.running(60_000, 120_000)
            val st = RtOps.reset(s, H.n(1000), "t2").snap.state     // t2 IDLE
            val side = RtSide(sounds = mapOf("t1" to TimerSound(), "gone" to TimerSound()), skipUiDelete = setOf("gone", "t1"),
                hidden = setOf("t1", "t2", "gone"), swHidden = true)
            val p = RtDoc.prune(side, st)
            T.eq(p.sounds.keys, setOf("t1"), "sounds")
            T.eq(p.skipUiDelete, setOf("t1"), "skip")
            T.eq(p.hidden, setOf("t1"), "hidden keeps only running/paused")
            T.eq(p.swHidden, false, "swHidden cleared with an idle stopwatch")
            T.check(RtDoc.prune(p, st) === p) { "prune not idempotent by identity" }
        }
        T.case("doc.soundOf_falls_back_to_defaults") {
            val side = RtSide(TimerSound("builtin:chime", 30, false), mapOf("a" to TimerSound("builtin:pulse", 80, true)))
            T.eq(side.soundOf(null), TimerSound("builtin:chime", 30, false), "defaults")
            T.eq(side.soundOf("a"), TimerSound("builtin:pulse", 80, true), "own")
            T.eq(side.soundOf("b"), TimerSound("builtin:chime", 30, false), "fallback")
        }
        T.case("doc.stopwatch_hidden_kept_while_running") {
            val s0 = RtOps.swStart(H.empty, H.n(0)).snap
            val s1 = RtOps.hideStopwatch(s0, H.n(10)).snap
            T.eq(s1.side.swHidden, true, "hidden")
            val d = RtDoc.decode(RtDoc.encodeText(s1.state, s1.side))
            T.eq(d.side.swHidden, true, "persisted")
            T.eq(d.state.stopwatch.phase, StopwatchPhase.RUNNING, "running")
        }
    }
}
