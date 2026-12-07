package com.lulabs.wakelu.clocks.world

import java.text.Normalizer
import java.util.Locale

/*
 * Wakelu 0.4 "Clocks", lane E2: text folding + offset parsing for the on-device city search. PURE KOTLIN.
 *
 * fold(s) produces the canonical search form used for BOTH the query and every catalogue name, so matching is
 * symmetric:
 *  1. NFKC (full-width ＡＢＣ１２３／＋ -> ABC123/+, ideographic space -> space, compatibility forms);
 *  2. lower case (Locale.ROOT), then NFD with combining marks dropped (é -> e, ü -> u, ç -> c, İ -> i);
 *  3. letters with no decomposition: ß->ss æ->ae œ->oe ø->o đ/ð->d ł->l ı->i þ->th;
 *  4. apostrophes vanish ("St. John's" -> "st johns", "Xi'an" -> "xian"); every other non-letter/digit (spaces,
 *     punctuation, hyphens, slashes, ·) becomes a single space;
 *  5. Han characters: 臺 -> 台 and a small simplified -> traditional table for characters that occur in city and
 *     country names (东京 -> 東京, 广州 -> 廣州, 纽约 -> 紐約, 伦敦 -> 倫敦 …) plus a few Japanese shinjitai (広 -> 廣,
 *     浜 -> 濱). The canonical form is traditional with 台. Name aliases that are different words (悉尼 / 雪梨) live in
 *     CityExtras, not here.
 * compact(s) = fold(s) without spaces (the form used for exact / prefix / substring matching).
 */
object CityFold {
    /** Pairs "simplified traditional" (one char each). Applied to query and names alike. */
    private const val PAIRS =
        "东東 纽紐 约約 伦倫 广廣 汉漢 门門 厦廈 庆慶 阳陽 连連 尔爾 滨濱 苏蘇 宁寧 乌烏 鲁魯 齐齊 兰蘭 银銀 " +
        "萨薩 罗羅 马馬 亚亞 达達 圣聖 华華 顿頓 费費 迈邁 矶磯 旧舊 维維 温溫 莱萊 彻徹 内內 纳納 热熱 卢盧 " +
        "买買 冈岡 济濟 园園 义義 莲蓮 国國 韩韓 麦麥 岛島 腊臘 宾賓 来來 缅緬 挝撾 兹茲 别別 刚剛 赞贊 韦韋 " +
        "边邊 万萬 开開 陆陸 凤鳳 盐鹽 黄黃 灵靈 关關 湾灣 龙龍 图圖 叶葉 库庫 辅輔 满滿 长長 郑鄭 贵貴 无無 " +
        "锡錫 庄莊 横橫 户戶 冲沖 绳繩 汤湯 镇鎮 县縣 区區 时時 间間 际際 协協 调調 纪紀 辽遼 贝貝 凯凱 务務 " +
        "槟檳 岘峴 赛賽 历歷 毕畢 诺諾 联聯 鲜鮮 剑劍 桥橋 乔喬 叙敘 沈瀋 爱愛 奥奧 岭嶺 荣榮 卫衛 浒滸 涛濤 " +
        "汇匯 车車 铁鐵 楼樓 场場 机機 线線 広廣 浜濱 沢澤 県縣 満滿 徳德 栄榮 亜亞 黒黑 恵惠 衞衛 峯峰 " +
        "丽麗 劳勞 勋勳 怀懷 扬揚 晋晉 泽澤 玛瑪 绍紹 让讓 诞誕 贾賈 逊遜"

    private val CJK: Map<Char, Char> = HashMap<Char, Char>().also { m ->
        for (tok in PAIRS.split(' ')) {
            if (tok.length != 2) continue
            val a = tok[0]; val b = tok[1]
            if (a != b) m[a] = b
        }
        m['臺'] = '台'
    }

    /** The simplified (or variant) characters folded to traditional, for tests and diagnostics. */
    val foldedHanSources: Set<Char> get() = CJK.keys

    /** The canonical traditional character for [c] (identity for anything not in the table). */
    fun hanCanonical(c: Char): Char = CJK[c] ?: c

    /** Canonical search form with single spaces between words (see the file header). */
    fun fold(s: String): String {
        if (s.isEmpty()) return ""
        val nfkc = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val nfd = Normalizer.normalize(nfkc, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var pendingSpace = false
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
                type == Character.FORMAT.toInt()) continue
            if (isApostrophe(cp)) continue
            val special = when (cp) {
                'ß'.code -> "ss"; 'æ'.code -> "ae"; 'œ'.code -> "oe"; 'ø'.code -> "o"; 'đ'.code, 'ð'.code -> "d"
                'ł'.code -> "l"; 'ı'.code -> "i"; 'þ'.code -> "th"
                else -> null
            }
            if (special != null || Character.isLetterOrDigit(cp)) {
                if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                pendingSpace = false
                when {
                    special != null -> sb.append(special)
                    cp < 0x10000 -> sb.append(hanCanonical(cp.toChar()))
                    else -> sb.appendCodePoint(cp)
                }
            } else {
                pendingSpace = true
            }
        }
        return sb.toString()
    }

    /** [fold] without spaces. */
    fun compact(s: String): String {
        val f = fold(s)
        if (f.indexOf(' ') < 0) return f
        val sb = StringBuilder(f.length)
        for (c in f) if (c != ' ') sb.append(c)
        return sb.toString()
    }

    private fun isApostrophe(cp: Int): Boolean =
        cp == '\''.code || cp == 0x2019 || cp == 0x2018 || cp == 0x02BC || cp == 0x02BB || cp == '`'.code || cp == 0x00B4

    private val OFFSET_RE = Regex("^(utc|gmt)?(?:([+-])(\\d{1,2})(?:[:.h]?(\\d{2}))?)?$")

    /** Largest / smallest UTC offsets accepted by [parseOffsetSec] (tzdb range). */
    const val MAX_OFFSET_SEC = 14 * 3600
    const val MIN_OFFSET_SEC = -12 * 3600

    /**
     * Parses an offset query: "UTC+9", "utc+5:30", "GMT-3:30", "+0530", "+5h30",
     * full-width "ＵＴＣ＋９", "UTC" / "GMT" alone (= 0). A bare number without sign or prefix is NOT an offset ("9").
     * Returns the offset in seconds, or null (also null outside [-12:00, +14:00] or minutes >= 60).
     */
    fun parseOffsetSec(query: String): Int? {
        if (query.isEmpty() || query.length > 40) return null
        val n = Normalizer.normalize(query, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(n.length)
        for (c in n) {
            when {
                c.isWhitespace() -> {}
                c == '\u2212' || c == '\u2013' || c == '\u2014' || c == '\u2010' || c == '\u2011' -> sb.append('-')
                else -> sb.append(c)
            }
        }
        val s = sb.toString()
        if (s.isEmpty()) return null
        val m = OFFSET_RE.matchEntire(s) ?: return null
        val prefix = m.groupValues[1]
        val sign = m.groupValues[2]
        if (prefix.isEmpty() && sign.isEmpty()) return null
        if (sign.isEmpty()) return 0
        val h = m.groupValues[3].toIntOrNull() ?: return null
        val min = if (m.groupValues[4].isEmpty()) 0 else (m.groupValues[4].toIntOrNull() ?: return null)
        if (min >= 60) return null
        val total = (h * 3600 + min * 60) * (if (sign == "-") -1 else 1)
        if (total > MAX_OFFSET_SEC || total < MIN_OFFSET_SEC) return null
        return total
    }
}
