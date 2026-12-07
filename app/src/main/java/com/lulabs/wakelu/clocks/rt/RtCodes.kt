package com.lulabs.wakelu.clocks.rt

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): every PendingIntent request code, notification id / tag and intent action
 * the timer + stopwatch runtime uses. PURE (JVM-tested in test/jvm/clocks_rt).
 *
 * Request codes (audit 2026-11-09, coordinator collision note): rc(op) = 0x2000_0000 | (op shl 3) | 7, op 0..0xFF, so
 * every code is in 0x2000_0007..0x2000_07FF, has bit 30 CLEAR and its low 3 bits = 7. Disjoint from:
 *  - alarm/AlarmScheduler 1..4, alarm/X02Arm 5..7, alarm/Notifs fixed codes 10..13 + 20..25, MainOps 41 (all < 2^29);
 *  - alarm/Notifs.alarmPiCode = (1 shl 30) | ...: bit 30 always set (>= 2^30);
 *  - widget/WidgetIntents rc = ((id % 0x0FFFFFFF) shl 3) | op with op 0..5: low 3 bits are 0..5 for EVERY id (even
 *    huge or negative ones), ours are 7;
 *  - lane X (Bedtime) 0x0BED0000..0x0BED00FF; Link 0.3: 7300, approval codes counting up from 100_000 and
 *    LinkIds.code(seq) (= seq for any seq < 2^32; it would need ~5.4e8 Link changes / approvals to reach our band).
 * PendingIntent identity also includes the Intent (component, action, data), and ours target only A1's own receivers /
 * activities, so even an equal number could not alias another lane's PendingIntent; the band is disjoint anyway.
 * Timer ids are uuids (not numbers), so a per-timer PendingIntent is told apart by its data URI
 * ([timerUri]: "wakelu-timer:<id>") and the request code only names the operation.
 *
 * Notification ids: the ring service's foreground notification is untagged (startForeground takes no tag), so its id
 * must differ from every untagged base id (1001, 1002, 2001..2004, 2009, 2010): [NID_RING] = 4201. Every other
 * clocks notification is TAGGED with a "clocks_a:" prefix, so (tag, id) can't meet a base ("missed", "x02_*"), Link
 * ("link_*") or Bedtime ("clocks_bedtime", 3053) notification. Channels: [CH_TIMERS] etc. ("clocks_timer*",
 * "clocks_stopwatch"), none equal to a base, Link or Bedtime channel ([TAKEN_CHANNELS]).
 */
object RtCodes {
    const val SPACE_BASE = 0x2000_0000
    /** Highest code rc() can return: SPACE_BASE | (0xFF shl 3) | 7. */
    const val SPACE_END = 0x2000_07FF
    private const val LOW = 7

    // ---- operations (low byte of the request code)
    const val OP_WAKE = 0x01            // AlarmManager wake-up -> TimerReceiver
    const val OP_PAUSE = 0x10
    const val OP_RESUME = 0x11
    const val OP_ADD_MINUTE = 0x12
    const val OP_STOP = 0x13            // running/paused: reset; ringing: dismiss
    const val OP_RESTART = 0x14
    const val OP_HIDE = 0x15            // delete intent of a running-timer notification (user swiped it)
    const val OP_OPEN_TIMERS = 0x16     // content intent -> Timer tab
    const val OP_RING_SCREEN = 0x17     // full-screen / content intent of the "Time's up" notification
    const val OP_DISMISS_ALL = 0x18     // "Stop" on the Time's up notification
    const val OP_ADD_MINUTE_HEAD = 0x19 // "+1 min" on the Time's up notification (the head timer)
    const val OP_FSI_SETTINGS = 0x1A    // "Allow full screen" settings link
    const val OP_PROMO_SETTINGS = 0x1B  // Live Updates settings link
    const val OP_SW_LAP = 0x20
    const val OP_SW_PAUSE = 0x21
    const val OP_SW_RESUME = 0x22
    const val OP_SW_RESET = 0x23
    const val OP_SW_HIDE = 0x24
    const val OP_OPEN_STOPWATCH = 0x25
    const val OP_MISSED_OPEN = 0x30
    const val OP_MORE_OPEN = 0x31

    val ALL_OPS: IntArray = intArrayOf(
        OP_WAKE, OP_PAUSE, OP_RESUME, OP_ADD_MINUTE, OP_STOP, OP_RESTART, OP_HIDE, OP_OPEN_TIMERS, OP_RING_SCREEN,
        OP_DISMISS_ALL, OP_ADD_MINUTE_HEAD, OP_FSI_SETTINGS, OP_PROMO_SETTINGS, OP_SW_LAP, OP_SW_PAUSE, OP_SW_RESUME,
        OP_SW_RESET, OP_SW_HIDE, OP_OPEN_STOPWATCH, OP_MISSED_OPEN, OP_MORE_OPEN,
    )

    /** The request code for [op] (0..0xFF): SPACE_BASE | (op shl 3) | 7. */
    fun rc(op: Int): Int {
        require(op in 0..0xFF) { "op $op" }
        return SPACE_BASE or (op shl 3) or LOW
    }

    /** True for exactly the codes rc() can return. */
    fun inSpace(code: Int): Boolean = code in SPACE_BASE..SPACE_END && (code and 7) == LOW

    /** Request codes / bands other lanes own (audit list, JVM-checked against rc()). */
    val TAKEN_FIXED_CODES: IntArray = intArrayOf(1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 20, 21, 22, 23, 24, 25, 41, 7300)
    val TAKEN_BEDTIME_CODES: IntRange = 0x0BED0000..0x0BED00FF
    const val LINK_APPROVAL_FIRST = 100_000

    // ---- notification channels (ids are permanent once a user has them)
    const val CH_TIMERS = "clocks_timers"
    const val CH_DONE = "clocks_timer_done"
    const val CH_STOPWATCH = "clocks_stopwatch"
    const val CH_MISSED = "clocks_timer_missed"
    val CHANNELS: List<String> = listOf(CH_TIMERS, CH_DONE, CH_STOPWATCH, CH_MISSED)
    /** Channel ids other code owns: base alarm + X02, Link 0.3, lane X Bedtime. */
    val TAKEN_CHANNELS: List<String> = listOf("ringing", "ringing_backup", "ringing_on_screen", "upcoming", "missed",
        "wake_check", "sunrise", "link_changes", "link_requests", "clocks_bedtime")

    // ---- notification ids / tags
    const val NID_RING = 4201          // untagged: TimerRingService foreground notification ("Time's up")
    const val NID_TIMER = 4202         // tag = TAG_TIMER + timer id
    const val NID_MORE = 4203          // tag = TAG_MORE
    const val NID_STOPWATCH = 4204     // tag = TAG_STOPWATCH
    const val NID_MISSED = 4205        // tag = TAG_MISSED + timer id
    const val NID_PERM = 4206          // tag = TAG_PERM (the "allow full screen" hint)
    const val NID_STORE_ERROR = 4207   // tag = TAG_STORE_ERROR (fix lane F1, R1-N4: the clocks file write failed)
    const val NID_READ_ERROR = 4208    // tag = TAG_READ_ERROR (FX4, REL-S1: the clocks file couldn't be read at load)
    val BASE_UNTAGGED_IDS: IntArray = intArrayOf(1001, 1002, 2001, 2002, 2003, 2004, 2009, 2010)
    /** Notification tags other code owns (base, X02, Link, Bedtime); none starts with [TAG_PREFIX]. */
    val TAKEN_TAGS: List<String> = listOf("missed", "x02_still_up", "x02_sunrise", "link_change", "link_request",
        "link_notice", "clocks_bedtime")
    const val TAG_RING_FALLBACK = "clocks_a:ring"   // the heads-up when the ring service can't start (id NID_RING)

    const val TAG_PREFIX = "clocks_a:"
    const val TAG_TIMER = "clocks_a:timer:"
    const val TAG_MORE = "clocks_a:more"
    const val TAG_STOPWATCH = "clocks_a:sw"
    const val TAG_MISSED = "clocks_a:missed:"
    const val TAG_PERM = "clocks_a:perm"
    const val TAG_STORE_ERROR = "clocks_a:store"
    const val TAG_READ_ERROR = "clocks_a:read"

    fun timerTag(id: String): String = TAG_TIMER + id
    fun missedTag(id: String): String = TAG_MISSED + id
    /** The timer id behind a running-timer tag, or null for any other tag. */
    fun timerIdOfTag(tag: String?): String? =
        if (tag != null && tag.startsWith(TAG_TIMER) && tag.length > TAG_TIMER.length) tag.substring(TAG_TIMER.length) else null

    // ---- data URIs (PendingIntent identity per timer)
    const val SCHEME = "wakelu-timer"

    /** "wakelu-timer:<id>"; the id is percent-encoded for anything outside [A-Za-z0-9-_.~]. */
    fun timerUri(id: String): String = "$SCHEME:" + pct(id)

    /** The id inside a [timerUri] string, or null when it isn't one. */
    fun idOfUri(uri: String?): String? {
        if (uri == null || !uri.startsWith("$SCHEME:")) return null
        val raw = uri.substring(SCHEME.length + 1)
        if (raw.isEmpty()) return null
        return unpct(raw)
    }

    private const val HEX = "0123456789ABCDEF"

    private fun pct(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '~')) sb.append(ch)
            else sb.append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
        return sb.toString()
    }

    private fun unpct(s: String): String? {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '%') {
                if (i + 2 >= s.length) return null
                val h = HEX.indexOf(s[i + 1].uppercaseChar()); val l = HEX.indexOf(s[i + 2].uppercaseChar())
                if (h < 0 || l < 0) return null
                out.write((h shl 4) or l); i += 3
            } else {
                if (ch.code >= 0x80) return null
                out.write(ch.code); i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    // ---- intent actions (explicit intents to our own non-exported receivers)
    const val ACTION_WAKE = "com.lulabs.wakelu.clocks.TIMER_WAKE"
    const val ACTION_OP = "com.lulabs.wakelu.clocks.TIMER_OP"
    const val EXTRA_OP = "op"
    const val EXTRA_ID = "id"
    const val EXTRA_WHY = "why"
}
