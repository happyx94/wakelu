package com.lulabs.wakelu.clocks.timer

import com.lulabs.wakelu.quickadd.Norm
import com.lulabs.wakelu.quickadd.QuickAdd

/*
 * Wakelu 0.4 lane E3: quick-add TIMER phrases ("timer 10 min", "10m timer pasta", "set a timer for 2 hours",
 * 「計時 10 分鐘」, 「倒數 1 小時半」, 「煮麵計時 8 分鐘」). PURE KOTLIN (no android.*, no org.json), deterministic, no
 * time-of-day input. The Alarm-tab quick add calls [TimerPhrase.parse] FIRST: null = not a timer phrase, so the 0.2 alarm
 * parser (QuickAdd.parse) handles the text exactly as before. Rule (0.2): ambiguous input ASKS, it never guesses
 * ("timer 1:30" -> Ask(1 min 30 s, 1 h 30 min); "timer 10" -> Ask(10 min, 10 h, 10 s)).
 *
 * A timer phrase = a timer word (timer / countdown / 計時 / 計時器 / 倒數 / 倒數計時 / 定時) AND no alarm cue (a clock time
 * "7am" 「7點」, a date/day word "tomorrow" 「明天」 「週一」 「每」, a relative-alarm form "in 20 min" 「20分鐘後」, or an
 * alarm word "nap" "alarm" 「鬧鐘」 「小睡」). Lengths: unit amounts in EN / 繁中 (simplified accepted for matching),
 * compounds ("1h30", "1 hour and 30 minutes", 「1小時30分」, 「2分30秒」), halves ("an hour and a half", 「1 個半小時」,
 * 「三分半」), decimals ("1.5 hours"), fractions ("1 1/2 hours"), colon forms (h:mm:ss exact; m:ss / h:mm asked unless a
 * unit follows: "1:30 min"), and a lone number (asked: min / h / s; 3+ digits always ask, keypad reading first:
 * "timer 130" -> Ask(1:30, 130 min, 130 s), "timer 6000" -> Ask(60:00, 1:40:00)). Norm.normalize maps 1 char -> 1 char,
 * so the name is cut from the RAW text. Grammar notes + decisions: record.md (## FINAL, ## FIX1).
 */
object TimerPhrase {
    /** 99:59:59, the longest timer (SPEC §3). */
    const val MAX_SEC: Long = 99L * 3600L + 59L * 60L + 59L
    /** Timer names are cut to this many chars (SPEC §3). */
    const val NAME_MAX = 40
    /** More distinct readings than this in one text = Fail(BAD_NUMBER) rather than a wall of buttons. */
    const val MAX_CHOICES = 4

    enum class FailReason {
        /** A timer word but no length: "pasta timer", 「計時」. */
        NO_LENGTH,
        /** The length is 0: "timer 0 min", "timer 0:00". */
        ZERO,
        /** Longer than 99:59:59: "timer 100 hours", 「計時 100 小時」. */
        TOO_LONG,
        /** A number that can't be a timer length: "timer 1:75", "timer 1:5", "timer 1.5 sec" (not whole seconds),
         *  "timer 1.255 h", "timer 1h90", two lone numbers ("timer 5 10"), more than [MAX_CHOICES] readings. */
        BAD_NUMBER,
    }

    sealed class Result {
        /** [lengthMs] = whole seconds, 1 s..99:59:59. [name] = the leftover words (filler removed), ≤ 40 chars, "" = none. */
        data class Ok(val lengthMs: Long, val name: String) : Result()
        /** 2..[MAX_CHOICES] readings, best guess first; the UI shows them as buttons and starts the one the user taps.
         *  ONE choice only for a bare number of 3+ digits with a single reading that fits ("timer 360000" ->
         *  [36:00:00]): such a number is never a silent Ok, the UI still asks (one button). */
        data class Ask(val choices: List<Ok>) : Result()
        data class Fail(val reason: FailReason) : Result()
    }

    /** Cheap check for the UI ("Start timer" button label while typing). Same gate as [parse]: true exactly when [parse]
     *  returns non-null. */
    fun looksLikeTimer(text: String): Boolean = gate(text) != null

    /** null = not a timer phrase (blank, > QuickAdd.MAX_LEN chars, no timer word, or an alarm cue) -> the alarm parser.
     *  Never throws: an internal error becomes Fail(BAD_NUMBER) (tests call [parseStrict], where it is a failure). */
    fun parse(text: String): Result? {
        val s = gate(text) ?: return null
        return try { Parser(text, s).run() } catch (e: RuntimeException) { Result.Fail(FailReason.BAD_NUMBER) }
    }

    /** [parse] without the crash guard (tests). */
    internal fun parseStrict(text: String): Result? {
        val s = gate(text) ?: return null
        return Parser(text, s).run()
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Gate: a timer word, and no alarm cue. Runs on Norm.normalize(text) (lowercase ASCII, half-width, a few S2T).

    private const val NUMC = "[0-9零〇一二兩三四五六七八九十]"
    private const val HOURW = "(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"
    private const val UNIT_AHEAD = "(?!\\s*(?:h|hrs?|hours?|m|mins?|minutes?|s|secs?|seconds?|:|分|秒|小時|個|鐘)(?![a-z]))"

    private val KEYWORD = Regex(
        "(?<![a-z])(?:timers?|count\\s*-?\\s*downs?)(?![a-z])|倒[數数][計计]時器?|倒[計计]時器?|倒[數数]|[計计]時器?|定時器?",
    )

    private val NOT_TIMER: List<Regex> = listOf(
        // A clock time: "7am", "6:45 p.m.", "7.30pm", "730pm", "seven am" (0.2 T_COLON / T_DIG / T_AMPM).
        Regex("(?:(?<![0-9])[0-9]{1,4}(?:[:.][0-9]{2})?|(?<![a-z])$HOURW)\\s*(?:a\\.?m|p\\.?m)(?![a-z])"),
        // "half past six", "quarter to 7", "10 past 7", "twenty to seven" (0.2 T_PAST).
        Regex(
            "(?<![a-z0-9])(?:half|quarter|[0-9]{1,2}|five|ten|twenty|twenty\\s*-?\\s*five)\\s+(?:minutes?\\s+)?" +
                "(?:past|after|to|before)\\s+(?:[0-9]{1,2}|$HOURW|noon|midnight)(?![a-z0-9])",
        ),
        // "countdown to 7", "timer until 7:30", "till seven" (0.2 T_FROM); "up to 10 min" stays a length.
        Regex("(?<![a-z])(?:to|until|till|til)\\s+(?:[0-9]{1,2}(?:[:.][0-9]{2})?(?![0-9])|$HOURW(?![a-z]))$UNIT_AHEAD"),
        // EN period words next to a time: "7 in the morning", "8 at night", "this evening", "morning 7" (0.2 P_ONLY).
        Regex("(?<![a-z])(?:in\\s+the|this|at|tomorrow|tonight)\\s+(?:morning|afternoon|evening|night)(?![a-z])"),
        Regex("(?<![0-9.])[0-9]{1,2}(?:[:.][0-9]{2})?\\s+(?:morning|afternoon|evening|night)(?![a-z])"),
        Regex("(?<![a-z])(?:morning|afternoon|evening|night)\\s+(?:at\\s+)?(?:[0-9]{1,2}(?:[:.][0-9]{2})?(?![0-9])|$HOURW(?![a-z]))$UNIT_AHEAD"),
        // Clock / day / repeat / alarm words.
        Regex(
            "(?<![a-z])(?:noon|midnight|o'?clock|tomorrow|tmrw?|today|tonight|yesterday|" +
                "(?:mon|tues|wednes|thurs|fri|satur|sun)days?|weekdays?|weekends?|daily|every|everyday|" +
                "hourly|weekly|monthly|yearly|annually|biweekly|fortnightly|alarms?|naps?|napping|snooze|wake)(?![a-z])",
        ),
        Regex("(?<![a-z])at\\s+[0-9]|@\\s*[0-9]"),
        // Relative alarm: "in 20 min", "in an hour", "in half an hour".
        Regex(
            "(?<![a-z])in\\s+(?:about\\s+|around\\s+|like\\s+|just\\s+)?(?:[0-9]|half(?![a-z])|" +
                "(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty|fifty|sixty|ninety)(?![a-z])|" +
                "an?\\s+(?:half|quarter|hour|hr|minute|min|sec|second|few|couple)(?![a-z]))",
        ),
        Regex("(?<![a-z])(?:from\\s+now|later|ago)(?![a-z])"),
        // Dates: "11/26" (but "1/2 hour" is a length), "nov 26".
        Regex("(?<![0-9])[0-9]{1,2}/[0-9]{1,2}(?![0-9])$UNIT_AHEAD"),
        Regex(
            "(?<![a-z])(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|" +
                "oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?\\s*[0-9]{1,2}(?![0-9])$UNIT_AHEAD",
        ),
        // 繁中 clock time: 「7點」「七點半」「7時30分」 (小時 / 計時 have no numeral right before 時).
        Regex("$NUMC\\s*點|$NUMC\\s*時(?!間)"),
        // 繁中 days / dates / repeat.
        Regex("明天|今天|後天|昨天|今晚|明早|明晚|今早|週[一二三四五六日天末]|星期|禮拜|每|平日|工作日|假日|國定|$NUMC\\s*月\\s*$NUMC|$NUMC\\s*[號日](?![本文])"),
        // 繁中 period + a number: 「早上7」「下午 3」.
        Regex("(?:早上|早晨|上午|中午|下午|午後|傍晚|黃昏|晚上|晚間|夜晚|夜裡|凌晨|半夜|深夜|清晨|午夜)\\s*$NUMC"),
        // 繁中 relative alarm: 「20分鐘後」「1小時半之後」.
        Regex("(?:分鐘|分|秒鐘|秒|小時|鐘頭|半|$NUMC)\\s*(?:之後|以後|後)"),
        // 繁中 alarm words.
        Regex("鬧|小睡|午睡|打盹|叫醒|起床"),
    )

    private fun gate(text: String): String? {
        if (text.isBlank() || text.length > QuickAdd.MAX_LEN) return null
        val s = Norm.normalize(text)
        if (!KEYWORD.containsMatchIn(s)) return null
        for (re in NOT_TIMER) if (re.containsMatchIn(s)) return null
        return s
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Lexicon.

    private const val HOUR = 3
    private const val MINUTE = 2
    private const val SECOND = 1
    /** Stand-in for a number too long to matter (> 9 digits): always TOO_LONG, never overflows. */
    private const val HUGE_V100 = 100_000_000_000L

    private val EN_UNITS: Map<String, Int> = mapOf(
        "h" to HOUR, "hr" to HOUR, "hrs" to HOUR, "hour" to HOUR, "hours" to HOUR,
        "m" to MINUTE, "min" to MINUTE, "mins" to MINUTE, "minute" to MINUTE, "minutes" to MINUTE,
        "s" to SECOND, "sec" to SECOND, "secs" to SECOND, "second" to SECOND, "seconds" to SECOND,
    )

    /** 繁中 units, longest first (刻鐘 = 15 min). */
    private val ZH_UNITS: List<Pair<String, Int>> = listOf(
        "個小時" to HOUR, "個鐘頭" to HOUR, "小時" to HOUR, "鐘頭" to HOUR, "刻鐘" to MINUTE,
        "分鐘" to MINUTE, "秒鐘" to SECOND, "分" to MINUTE, "秒" to SECOND,
    )

    private val EN_ONES: Map<String, Int> = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
    )
    private val EN_TENS: Map<String, Int> = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80,
        "ninety" to 90,
    )

    /** Name filler, stripped only at the EDGES of a leftover segment ("set a", "for", 「幫我」「一個」「的」). */
    private val FILLER_EN: Set<String> = setOf(
        "please", "pls", "plz", "can", "could", "would", "you", "u", "set", "start", "make", "create", "begin", "run",
        "put", "add", "new", "me", "i", "a", "an", "the", "for", "of", "on", "to", "and", "with", "my", "called",
        "named", "labeled", "labelled", "label", "quick", "ok", "okay", "hey", "go", "from", "up",
    )
    private val FILLER_ZH_LEFT: List<String> = listOf(
        "請幫我", "幫我設一個", "幫我設個", "幫我設定", "幫我開", "幫我", "幫忙", "麻煩", "給我", "替我", "我要", "我想", "設定一個",
        "設定", "設置", "設一個", "設個", "開始", "開啟", "開一個", "開個", "啟動", "來一個", "來個", "一個", "叫做", "名稱", "名字",
        "標籤", "請", "为", "為",
    ).sortedByDescending { it.length }
    private val FILLER_ZH_RIGHT: List<String> = listOf(
        "謝謝", "一下", "好了", "好嗎", "的", "吧", "喔", "哦", "囉", "啦", "呀", "了", "嗎", "用",
    ).sortedByDescending { it.length }
    /** A whole leftover segment that is only one of these is dropped. */
    private val FILLER_ZH_WHOLE: Set<String> = setOf("設", "開", "來", "要", "給", "個", "用", "共", "在", "幫", "做", "定", "一")

    /** Trimmed from the edges of a name segment (emoji and other symbols are kept). */
    private const val TRIM_PUNCT = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~，。、！？：；（）「」『』【】《》〈〉…‧·～－"

    // ---------------------------------------------------------------------------------------------------------------
    // Parser.

    private class Num(val end: Int, val v100: Long, val bad: Boolean, val article: Boolean = false)
    private class UnitTok(val end: Int, val sec: Long, val rank: Int)
    /** One amount + unit; c100 = seconds × 100 (exact for halves / quarters / two decimals). */
    private class Comp(val end: Int, val c100: Long, val rank: Int, val bad: Boolean)
    /** One length found in the text: its distinct valid readings (seconds) or why it failed. */
    private class Dur(val start: Int, val secs: List<Long>, val err: FailReason?)

    private class Parser(val raw: String, val s: String) {
        val n = s.length
        val used = BooleanArray(n)
        val durs = ArrayList<Dur>()
        /** Set by [scanBare] for a lone number of 3+ digits: Ask even when only one reading fits (never a silent Ok). */
        var askAlways = false

        fun run(): Result {
            KEYWORD.findAll(s).forEach { mark(it.range.first, it.range.last + 1) }
            scanColon()
            scanUnits()
            if (durs.isEmpty() && !scanBare()) return Result.Fail(FailReason.BAD_NUMBER)
            if (durs.isEmpty()) return Result.Fail(FailReason.NO_LENGTH)
            durs.sortBy { it.start }
            durs.firstOrNull { it.err != null }?.let { return Result.Fail(it.err!!) }
            val all = LinkedHashSet<Long>()
            for (d in durs) all.addAll(d.secs)
            if (all.size > MAX_CHOICES) return Result.Fail(FailReason.BAD_NUMBER)
            val name = name()
            val oks = all.map { Result.Ok(it * 1000L, name) }
            return if (oks.size == 1 && !askAlways) oks[0] else Result.Ask(oks)
        }

        // ---- char helpers
        fun digit(i: Int) = i in 0 until n && s[i] in '0'..'9'
        fun letter(i: Int) = i in 0 until n && s[i] in 'a'..'z'
        fun cn(i: Int) = i in 0 until n && Norm.isCnNumChar(s[i])
        fun free(a: Int, b: Int): Boolean {
            for (i in a until b) if (used[i]) return false
            return true
        }
        fun mark(a: Int, b: Int) {
            for (i in maxOf(0, a) until minOf(b, n)) used[i] = true
        }
        fun sp(i0: Int): Int {
            var i = i0
            while (i < n && s[i] == ' ') i++
            return i
        }
        /** End of the letters run at [i] (i itself when none). */
        fun wordEnd(i: Int): Int {
            var j = i
            while (letter(j)) j++
            return j
        }
        /** The whole word starting at [i] (letters, not preceded by a letter), or null. */
        fun wordAt(i: Int): String? = if (letter(i) && !letter(i - 1)) s.substring(i, wordEnd(i)) else null
        /** Matches the words [ws] from [i0] with spaces between; returns the end or -1. */
        fun words(i0: Int, vararg ws: String): Int {
            var i = i0
            for ((k, w) in ws.withIndex()) {
                if (k > 0) i = sp(i)
                if (wordAt(i) != w) return -1
                i += w.length
            }
            return i
        }
        /** Right edge of a lone number: end, used (a timer word), or anything that isn't a letter/digit (space,
         *  punctuation, emoji). CJK characters are letters, so 「一個」 「10個」 are not lone numbers. */
        fun boundaryAt(i: Int): Boolean = i >= n || used[i] || !s[i].isLetterOrDigit()
        /** Left edge for a digit run: not glued to ASCII letters/digits or to "." ":" "/". */
        fun digitLeftOk(i: Int): Boolean {
            if (i == 0 || used[i - 1]) return true
            val p = s[i - 1]
            return !(p in 'a'..'z' || p in '0'..'9' || p == '.' || p == ':' || p == '/')
        }

        // ---- numbers
        /** Digits at [i]: "10", "1.5", "1/2", "1 1/2", "1½". */
        fun digits(i: Int): Num {
            var j = i
            while (digit(j)) j++
            val intStr = s.substring(i, j)
            var v100 = if (intStr.length > 9) HUGE_V100 else intStr.toLong() * 100L
            var bad = false
            if (j < n && s[j] == '.' && digit(j + 1)) {
                var k = j + 1
                while (digit(k)) k++
                val frac = s.substring(j + 1, k)
                if (frac.length > 2) bad = true else v100 += frac.padEnd(2, '0').toLong()
                j = k
                while (j < n && s[j] == '.' && digit(j + 1)) {
                    bad = true
                    j++
                    while (digit(j)) j++
                }
            } else if (j < n && s[j] == '/' && digit(j + 1)) {
                var k = j + 1
                while (digit(k)) k++
                val f = frac100(intStr, s.substring(j + 1, k))
                if (f == null) bad = true else v100 = f
                j = k
            } else if (j < n && s[j] in "½¼¾") {
                v100 += when (s[j]) { '½' -> 50L; '¼' -> 25L; else -> 75L }
                j++
            } else if (j < n && s[j] == ' ' && digit(j + 1)) {
                // "1 1/2": a whole number, one space, a proper fraction.
                var k = j + 1
                while (digit(k)) k++
                if (k < n && s[k] == '/' && digit(k + 1)) {
                    var q = k + 1
                    while (digit(q)) q++
                    val f = frac100(s.substring(j + 1, k), s.substring(k + 1, q))
                    if (f != null && f < 100L && v100 < HUGE_V100) {
                        v100 += f
                        j = q
                    }
                }
            }
            return Num(j, v100, bad)
        }

        /** a/b × 100 when exact (a ≤ 9 digits, b ≤ 3 digits, b > 0), else null. */
        fun frac100(a: String, b: String): Long? {
            if (a.length > 9 || b.length > 3) return null
            val den = b.toLong()
            if (den == 0L) return null
            val num = a.toLong() * 100L
            return if (num % den == 0L) num / den else null
        }

        /** A number at [i] (digits, a Chinese numeral run ≤ 999, an EN number word 0..99, or the article a/an = 1). */
        fun num(i: Int): Num? {
            if (digit(i)) return digits(i)
            if (cn(i)) {
                var j = i
                while (cn(j)) j++
                val v = Norm.num(s.substring(i, j)) ?: return null
                return Num(j, v * 100L, false)
            }
            val w = wordAt(i) ?: return null
            if (w == "a" || w == "an") return Num(i + w.length, 100L, false, article = true)
            val tens = EN_TENS[w]
            if (tens != null) {
                val j = i + w.length
                if (j < n && (s[j] == '-' || s[j] == ' ')) {
                    val w2 = wordAt(j + 1)
                    val o = if (w2 == null) null else EN_ONES[w2]
                    if (w2 != null && o != null && o in 1..9) return Num(j + 1 + w2.length, (tens + o) * 100L, false)
                }
                return Num(j, tens * 100L, false)
            }
            val ones = EN_ONES[w] ?: return null
            return Num(i + w.length, ones * 100L, false)
        }

        // ---- units
        /** A unit at [i]: an EN word (h / min / sec …, whole word) or 繁中 (小時 個小時 鐘頭 分鐘 分 秒鐘 秒 刻鐘).
         *  [longOnly] = no one-letter EN units (after "a" / "an" / "half"). */
        fun unitAt(i: Int, longOnly: Boolean = false): UnitTok? {
            if (i >= n) return null
            if (letter(i)) {
                if (letter(i - 1)) return null
                val e = wordEnd(i)
                val w = s.substring(i, e)
                val r = EN_UNITS[w] ?: return null
                if (longOnly && w.length < 2) return null
                return UnitTok(e, secOf(r), r)
            }
            for ((t, r) in ZH_UNITS) if (s.startsWith(t, i)) return UnitTok(i + t.length, if (t == "刻鐘") 900L else secOf(r), r)
            return null
        }

        fun secOf(rank: Int): Long = when (rank) {
            HOUR -> 3600L
            MINUTE -> 60L
            else -> 1L
        }

        // ---- components
        /** One "amount + unit" at [i]: "10 min", "1.5 hours", "an hour and a half", "half an hour", "a quarter hour",
         *  「10分鐘」「1個半小時」「1小時半」「三分半」「半小時」「一刻鐘」. */
        fun comp(i: Int): Comp? {
            if (i >= n || used[i]) return null
            if (s[i] == '半') {
                var j = i + 1
                if (j < n && s[j] == '個') j++
                val u = unitAt(j) ?: return null
                if (u.sec == 900L) return null
                return Comp(u.end, 50L * u.sec, u.rank, false)
            }
            val w = wordAt(i)
            if (w == "half") return half(i + 4)
            if (w == "quarter") return quarter(i)
            if (w == "a" || w == "an") {
                val j = sp(i + w.length)
                if (j == i + w.length) return null
                val w2 = wordAt(j)
                if (w2 == "half") return half(j + 4)
                if (w2 == "quarter") return quarter(j)
            }
            val nm = num(i) ?: return null
            return afterNum(nm)
        }

        /** After the word "half" (ending at [i0]): "half an hour", "half a minute", "half hour", "half-hour". */
        fun half(i0: Int): Comp? {
            var j = sp(i0)
            if (j < n && s[j] == '-') j = sp(j + 1)
            val art = maxOf(words(j, "an"), words(j, "a"))
            if (art > 0) j = sp(art)
            val u = unitAt(j, longOnly = true) ?: return null
            if (u.rank == SECOND) return null
            return Comp(u.end, 50L * u.sec, u.rank, false)
        }

        /** "quarter hour", "quarter-hour", "quarter of an hour" at [i] = 15 min. */
        fun quarter(i: Int): Comp? {
            var j = sp(i + 7)
            if (j < n && s[j] == '-') j = sp(j + 1)
            val of = words(j, "of", "an")
            if (of > 0) j = sp(of)
            val u = unitAt(j, longOnly = true) ?: return null
            if (u.rank != HOUR) return null
            return Comp(u.end, 25L * 3600L, HOUR, false)
        }

        fun afterNum(nm: Num): Comp? {
            var j = sp(nm.end)
            if (!nm.article) {
                // "one and a half hours", "1 and a half minutes"
                val ah = words(j, "and", "a", "half")
                if (ah > 0) {
                    var k = sp(ah)
                    if (k < n && s[k] == '-') k = sp(k + 1)
                    val u = unitAt(k, longOnly = true)
                    if (u != null && u.sec != 900L) return Comp(u.end, (nm.v100 + 50L) * u.sec, u.rank, nm.bad)
                }
                // "10-minute timer"
                if (j < n && s[j] == '-') j = sp(j + 1)
                // 「1 個半小時」「兩個半鐘頭」
                var k = j
                if (k < n && s[k] == '個') k = sp(k + 1)
                if (k < n && s[k] == '半') {
                    val u = unitAt(sp(k + 1))
                    if (u != null && u.rank == HOUR) return Comp(u.end, (nm.v100 + 50L) * u.sec, HOUR, nm.bad)
                }
            }
            val u = unitAt(j, longOnly = nm.article) ?: return null
            if (nm.article && (u.rank == SECOND || u.sec == 900L)) return null
            var v = nm.v100
            var end = u.end
            val ah2 = words(sp(end), "and", "a", "half")
            if (ah2 > 0 && u.sec != 900L) {
                // "an hour and a half", "2 minutes and a half"
                v += 50L
                end = ah2
            } else if (u.sec != 900L && u.rank >= MINUTE) {
                // 「1小時半」「三分半」「一分半鐘」
                val q = sp(end)
                if (q < n && s[q] == '半') {
                    v += 50L
                    end = q + 1
                    if (end < n && s[end] == '鐘') end++
                }
            }
            return Comp(end, v * u.sec, u.rank, nm.bad)
        }

        /** Between compound parts: spaces , ， 、 & + "and" 又 和 加, and 零 before a numeral (「1小時零5分」). */
        fun sep(i0: Int): Int {
            var i = i0
            while (i < n) {
                val c = s[i]
                if (c == ' ' || c == ',' || c == '，' || c == '、' || c == '&' || c == '+' || c == '又' || c == '和' || c == '加') {
                    i++
                    continue
                }
                if (c == '零' && (digit(i + 1) || cn(i + 1))) {
                    i++
                    continue
                }
                val a = words(i, "and")
                if (a > 0) {
                    i = a
                    continue
                }
                break
            }
            return i
        }

        /** A compound length at [i]: components with strictly falling units ("1h 30m 15s", "1 hour and 30 minutes",
         *  「1小時30分鐘」), then optionally a trailing number for the next unit down: glued ("1h30", "2m30", 「1小時30」)
         *  or, after a space, only at the end of the text / before punctuation or a timer word ("1 hour 30"). */
        fun durAt(i: Int): Pair<Dur, Int>? {
            val c1 = comp(i) ?: return null
            var total = c1.c100
            var rank = c1.rank
            var end = c1.end
            var bad = c1.bad
            while (true) {
                val j = sep(end)
                val c2 = if (j < n && !used[j]) comp(j) else null
                if (c2 != null && c2.rank < rank) {
                    total += c2.c100
                    rank = c2.rank
                    end = c2.end
                    bad = bad || c2.bad
                    continue
                }
                if (c2 == null && rank >= MINUTE) {
                    val glued = end < n && !used[end] && (digit(end) || cn(end))
                    val q = if (glued) end else sp(end).let { if (it > end && digit(it) && !used[it]) it else -1 }
                    if (q >= 0) {
                        val nm = if (digit(q)) digits(q) else num(q)
                        if (nm != null && nm.end > q) {
                            val after = nm.end
                            val okRight = if (glued) {
                                boundaryAt(after)
                            } else {
                                val a2 = sp(after)
                                a2 >= n || used[a2] || TRIM_PUNCT.indexOf(s[a2]) >= 0
                            }
                            if (okRight && unitAt(sp(after)) == null && free(q, after)) {
                                if (nm.bad || nm.v100 % 100L != 0L || nm.v100 > 5900L) bad = true
                                else total += nm.v100 * (if (rank == HOUR) 60L else 1L)
                                end = after
                            }
                        }
                    }
                }
                break
            }
            return (if (bad) Dur(i, emptyList(), FailReason.BAD_NUMBER) else durOf(i, listOf(total))) to end
        }

        /** Readings in seconds × 100 -> a Dur with the valid distinct ones, or the reason none is valid. */
        fun durOf(start: Int, c100: List<Long>): Dur {
            val whole = c100.filter { it % 100L == 0L }.map { it / 100L }
            val valid = whole.filter { it in 1L..MAX_SEC }.distinct()
            return when {
                valid.isNotEmpty() -> Dur(start, valid, null)
                whole.isEmpty() -> Dur(start, emptyList(), FailReason.BAD_NUMBER)
                whole.any { it > MAX_SEC } -> Dur(start, emptyList(), FailReason.TOO_LONG)
                else -> Dur(start, emptyList(), FailReason.ZERO)
            }
        }

        // ---- scans
        /** Colon forms: "1:30:00" = h:mm:ss; "1:30" = Ask(m:ss, h:mm) unless a unit follows ("1:30 min", "1:30 hours").
         *  Parts after the first must be exactly 2 digits ≤ 59 ("1:5", "1:75" -> BAD_NUMBER). */
        fun scanColon() {
            var i = 0
            while (i < n) {
                if (!used[i] && digit(i) && digitLeftOk(i)) {
                    var j = i
                    while (digit(j)) j++
                    if (j < n && s[j] == ':' && digit(j + 1)) {
                        val parts = arrayListOf(s.substring(i, j))
                        while (j < n && s[j] == ':' && digit(j + 1)) {
                            var k = j + 1
                            while (digit(k)) k++
                            parts.add(s.substring(j + 1, k))
                            j = k
                        }
                        var end = j
                        val badShape = parts.size > 3 || parts.drop(1).any { it.length != 2 || it.toInt() > 59 }
                        val d: Dur = when {
                            badShape -> Dur(i, emptyList(), FailReason.BAD_NUMBER)
                            parts[0].length > 9 -> Dur(i, emptyList(), FailReason.TOO_LONG)
                            parts.size == 3 -> durOf(i, listOf((parts[0].toLong() * 3600L + parts[1].toLong() * 60L + parts[2].toLong()) * 100L))
                            else -> {
                                val a = parts[0].toLong()
                                val b = parts[1].toLong()
                                val u = unitAt(sp(end))
                                if (u != null && u.rank == HOUR) {
                                    end = u.end
                                    durOf(i, listOf((a * 3600L + b * 60L) * 100L))
                                } else if (u != null && u.rank == MINUTE && u.sec == 60L) {
                                    end = u.end
                                    durOf(i, listOf((a * 60L + b) * 100L))
                                } else {
                                    durOf(i, listOf((a * 60L + b) * 100L, (a * 3600L + b * 60L) * 100L))
                                }
                            }
                        }
                        durs.add(d)
                        mark(i, end)
                        i = end
                        continue
                    }
                    i = j
                    continue
                }
                i++
            }
        }

        fun canStart(i: Int): Boolean {
            val c = s[i]
            val p = if (i > 0) s[i - 1] else ' '
            return when {
                c in '0'..'9' -> digitLeftOk(i)
                c in 'a'..'z' -> p !in 'a'..'z'
                Norm.isCnNumChar(c) -> !Norm.isCnNumChar(p) && p !in '0'..'9'
                c == '半' -> true
                else -> false
            }
        }

        fun scanUnits() {
            var i = 0
            while (i < n) {
                if (!used[i] && canStart(i)) {
                    val r = durAt(i)
                    if (r != null && r.second > i && free(i, r.second)) {
                        durs.add(r.first)
                        mark(i, r.second)
                        i = r.second
                        continue
                    }
                }
                i++
            }
        }

        /** No unit and no colon anywhere: ONE lone number = a question (min first; then h before s when ≤ 12, else s
         *  before h); readings that aren't whole seconds or exceed 99:59:59 are dropped (one left = Ok). Two or more
         *  lone numbers -> false (BAD_NUMBER). A number glued to letters or CJK words ("r2", 「一個」) is not lone.
         *  3+ integer digits (fix1): ALWAYS a question, even with one reading left ([askAlways]); a plain digit run
         *  (no decimal / fraction) gets the KEYPAD reading first, digits right-aligned into h:mm:ss like the
         *  Samsung / Google keypad ("130" -> 1:30, "6000" -> 60:00, "13000" -> 1:30:00), dropped when a pair after the
         *  leading field is ≥ 60, as in the colon forms ("190" -> 1:90, "13075" -> 1:30:75); then min, s, h as above
         *  (h fits only with leading zeros: "059"). Chinese numerals and EN words are spoken numbers: no keypad
         *  reading. */
        fun scanBare(): Boolean {
            var foundAt = -1
            var found: Num? = null
            var count = 0
            var i = 0
            while (i < n) {
                val startOk = !used[i] && when {
                    digit(i) -> digitLeftOk(i)
                    cn(i) -> i == 0 || used[i - 1] || !s[i - 1].isLetterOrDigit()
                    else -> false
                }
                if (startOk) {
                    val nm = if (digit(i)) digits(i) else num(i)
                    if (nm != null && nm.end > i && free(i, nm.end) && boundaryAt(nm.end)) {
                        count++
                        if (found == null) {
                            found = nm
                            foundAt = i
                        }
                        i = nm.end
                        continue
                    }
                    var j = i
                    while (digit(j) || cn(j)) j++
                    i = maxOf(j, i + 1)
                    continue
                }
                i++
            }
            if (count == 0) return true
            if (count > 1) return false
            val nm = found!!
            if (nm.bad) {
                durs.add(Dur(foundAt, emptyList(), FailReason.BAD_NUMBER))
            } else {
                val order = if (nm.v100 <= 1200L) listOf(60L, 3600L, 1L) else listOf(60L, 1L, 3600L)
                var intDigits = 0
                while (digit(foundAt + intDigits)) intDigits++
                val readings = ArrayList<Long>()
                if (intDigits >= 3) {
                    askAlways = true
                    val kp = if (nm.end == foundAt + intDigits) keypadSec(foundAt, intDigits) else null
                    if (kp != null) readings.add(kp * 100L)
                }
                order.mapTo(readings) { nm.v100 * it }
                durs.add(durOf(foundAt, readings))
            }
            mark(foundAt, nm.end)
            return true
        }

        /** The keypad reading of the [len] digits at [i] in seconds (right-aligned: last 2 = ss, next 2 = mm, the rest =
         *  h; the leading field is unbounded like the colon forms: "6000" = 60:00), or null when a pair after the
         *  leading field is ≥ 60 ("190", "6060", "13075", "16000") or the run is longer than 9 digits (too long anyway). */
        fun keypadSec(i: Int, len: Int): Long? {
            if (len < 3 || len > 9) return null
            val d = s.substring(i, i + len)
            val ss = d.substring(len - 2).toLong()
            val mm = d.substring(maxOf(0, len - 4), len - 2).toLong()
            val hh = if (len > 4) d.substring(0, len - 4).toLong() else 0L
            if (ss >= 60L || (len > 4 && mm >= 60L)) return null
            return hh * 3600L + mm * 60L + ss
        }

        // ---- name
        fun name(): String {
            val parts = ArrayList<String>()
            var i = 0
            while (i < n) {
                if (used[i]) {
                    i++
                    continue
                }
                var j = i
                while (j < n && !used[j]) j++
                val seg = clean(i, j)
                if (seg.isNotEmpty()) parts.add(seg)
                i = j
            }
            var name = parts.joinToString(" ")
            if (name.length > NAME_MAX) {
                var cut = NAME_MAX
                if (Character.isHighSurrogate(name[cut - 1])) cut--
                name = name.substring(0, cut)
                var e = name.length
                while (e > 0 && trimmable(name[e - 1])) e--
                name = name.substring(0, e)
            }
            return name
        }

        fun trimmable(c: Char): Boolean = c.isWhitespace() || TRIM_PUNCT.indexOf(c) >= 0

        /** Raw text of [a0, b0) with edge spaces / punctuation / filler words removed ("" when nothing is left). */
        fun clean(a0: Int, b0: Int): String {
            var a = a0
            var b = b0
            var guard = 0
            while (guard++ < 64) {
                while (a < b && trimmable(s[a])) a++
                while (b > a && trimmable(s[b - 1])) b--
                if (a >= b) return ""
                if (s.substring(a, b) in FILLER_ZH_WHOLE) return ""
                var changed = false
                if (s[a] in 'a'..'z' && (a == a0 || s[a - 1] !in 'a'..'z')) {
                    var e = a
                    while (e < b && s[e] in 'a'..'z') e++
                    if ((e == b || s[e] !in 'a'..'z') && s.substring(a, e) in FILLER_EN) {
                        a = e
                        changed = true
                    }
                }
                if (!changed && s[b - 1] in 'a'..'z' && (b == b0 || s[b] !in 'a'..'z')) {
                    var st = b
                    while (st > a && s[st - 1] in 'a'..'z') st--
                    if ((st == a || s[st - 1] !in 'a'..'z') && s.substring(st, b) in FILLER_EN) {
                        b = st
                        changed = true
                    }
                }
                if (!changed) for (f in FILLER_ZH_LEFT) if (a + f.length <= b && s.startsWith(f, a)) {
                    a += f.length
                    changed = true
                    break
                }
                if (!changed) for (f in FILLER_ZH_RIGHT) if (b - a >= f.length && s.startsWith(f, b - f.length)) {
                    b -= f.length
                    changed = true
                    break
                }
                if (!changed) break
            }
            return raw.substring(a, b)
        }
    }
}
