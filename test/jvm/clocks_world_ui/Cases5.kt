package com.lulabs.wakelu.test.clocks.world_ui

import com.lulabs.wakelu.clocks.ui.world.Phrases
import java.io.File

/*
 * Fix wave 3, QA04b-1: opening the World tab crashed the app with "missing phrase clocks_w_sp_home". The Activities
 * passed phrase keys that weren't in Phrases.KEYS / WorldStrings.IDS (sp_home, sp_added, alarm_your_time), and the
 * tests' Phrases held every XML string, so nothing failed. This is a SOURCE SCAN: every key passed to a Phrases
 * accessor (get / f / has) in every .kt file under app/src/main/java/com/lulabs/wakelu/clocks/ must be in Phrases.KEYS,
 * in WorldStrings.IDS (scanned from its source; the test can't load R) and in both XML files, with EN = zh placeholders,
 * no placeholder in a get() template and enough arguments for every f() template.
 *
 * Receivers = names declared `: Phrases` or assigned from WorldStrings.phrases(...) / Phrases(...) in the same file (plus
 * a direct WorldStrings.phrases(...).f(...) chain). Key expressions are enumerated through if/else, when branches, "+"
 * and "$x" / "${x}" templates; x = the nearest preceding `val x =` in the file, or a parameter of the enclosing function
 * (then every call site of that function in the file). Anything else is UNRESOLVED and fails, so a new pattern can't
 * slip past unseen. The same algorithm in Python: phrase_scan.py (wave-3 record).
 */
object KtScan {
    class Unresolved(msg: String) : Exception(msg)

    fun skipChar(s: String, i: Int): Int {
        var j = i + 1
        if (j < s.length && s[j] == '\\') {
            j += 2
            while (j < s.length && s[j] != '\'') j++
            return j + 1
        }
        return if (i + 2 < s.length && s[i + 2] == '\'') i + 3 else i + 1
    }

    /** [i] at the opening quote of a string literal; the index after its closing quote (${...} and raw strings handled). */
    fun skipString(s: String, i: Int): Int {
        if (s.startsWith("\"\"\"", i)) {
            val k = s.indexOf("\"\"\"", i + 3)
            return if (k < 0) s.length else k + 3
        }
        var j = i + 1
        while (j < s.length) {
            val c = s[j]
            if (c == '\\') { j += 2; continue }
            if (c == '"') return j + 1
            if (c == '$' && j + 1 < s.length && s[j + 1] == '{') { j = skipBlock(s, j + 1); continue }
            j++
        }
        return s.length
    }

    /** [i] at an opening bracket; the index after its matching close (strings and chars skipped). */
    fun skipBlock(s: String, i: Int): Int {
        var depth = 0
        var j = i
        while (j < s.length) {
            val c = s[j]
            if (c == '"') { j = skipString(s, j); continue }
            if (c == '\'') { j = skipChar(s, j); continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') { depth--; if (depth == 0) return j + 1 }
            j++
        }
        return s.length
    }

    /** Comments blanked (same length and line breaks, so offsets and line numbers stay), strings left alone. */
    fun stripComments(s: String): String {
        val out = s.toCharArray()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> i = skipString(s, i)
                c == '\'' -> i = skipChar(s, i)
                s.startsWith("//", i) -> {
                    val j = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    for (k in i until j) out[k] = ' '
                    i = j
                }
                s.startsWith("/*", i) -> {
                    val j = s.indexOf("*/", i + 2).let { if (it < 0) s.length else it + 2 }
                    for (k in i until j) if (out[k] != '\n') out[k] = ' '
                    i = j
                }
                else -> i++
            }
        }
        return String(out)
    }

    /** [s] split at top-level separator characters (outside brackets, strings and chars). */
    fun splitTop(s: String, seps: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var j = 0
        var start = 0
        while (j < s.length) {
            val c = s[j]
            if (c == '"') { j = skipString(s, j); continue }
            if (c == '\'') { j = skipChar(s, j); continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') depth--
            else if (depth == 0 && seps.indexOf(c) >= 0) { out += s.substring(start, j); start = j + 1 }
            j++
        }
        out += s.substring(start)
        return out
    }

    /** The top-level arguments of the call whose '(' is at [open] (a trailing comma dropped). */
    fun callArgs(s: String, open: Int): List<String> {
        val end = skipBlock(s, open)
        val inner = s.substring(open + 1, Math.max(open + 1, end - 1))
        if (inner.isBlank()) return emptyList()
        val args = splitTop(inner, ",").map { it.trim() }.toMutableList()
        if (args.isNotEmpty() && args.last().isEmpty()) args.removeAt(args.size - 1)
        return args
    }

    private fun wrapped(e: String) = e.startsWith("(") && skipBlock(e, 0) == e.length

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'

    /** Index of a top-level keyword [word] in [e] at or after [start], or -1. */
    private fun findTopWord(e: String, word: String, start: Int): Int {
        var j = start
        var depth = 0
        while (j < e.length) {
            val c = e[j]
            if (c == '"') { j = skipString(e, j); continue }
            if (c == '\'') { j = skipChar(e, j); continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') depth--
            else if (depth == 0 && e.startsWith(word, j) && (j == 0 || !isWordChar(e[j - 1])) &&
                (j + word.length == e.length || !isWordChar(e[j + word.length]))) return j
            j++
        }
        return -1
    }

    private val IF = Regex("^if\\s*\\(")
    private val WHEN = Regex("^when\\b")
    private val IDENT = Regex("[A-Za-z_]\\w*")
    private val TPL = Regex("\\$\\{\\s*(\\w+)\\s*\\}|\\$(\\w+)")
    private val FUN = Regex("\\bfun\\s+(\\w+)\\s*\\(")
    private val PARAM = Regex("^(?:vararg\\s+)?(\\w+)\\s*:")
    private val FUN_BEFORE = Regex("\\bfun\\s+$")

    /** Every string the key expression [e0] (at offset [pos] of [src]) can evaluate to; throws [Unresolved]. */
    fun eval(e0: String, src: String, pos: Int, depth: Int = 0): Set<String> {
        if (depth > 8) throw Unresolved("too deep: $e0")
        var e = e0.trim()
        while (wrapped(e)) e = e.substring(1, e.length - 1).trim()
        if (IF.containsMatchIn(e)) {
            val after = skipBlock(e, e.indexOf('('))
            val k = findTopWord(e, "else", after)
            if (k < 0) throw Unresolved("if without else: $e")
            return eval(e.substring(after, k), src, pos, depth + 1) + eval(e.substring(k + 4), src, pos, depth + 1)
        }
        if (WHEN.containsMatchIn(e)) {
            val b = e.indexOf('{')
            if (b < 0 || skipBlock(e, b) != e.length) throw Unresolved("when: $e")
            val res = HashSet<String>()
            for (br in splitTop(e.substring(b + 1, e.length - 1), ";\n")) {
                if (br.isBlank()) continue
                val a = br.indexOf("->")
                if (a < 0) throw Unresolved("when branch: $br")
                res += eval(br.substring(a + 2), src, pos, depth + 1)
            }
            return res
        }
        val parts = splitTop(e, "+")
        if (parts.size > 1) {
            var res: Set<String> = setOf("")
            for (part in parts) {
                val vals = eval(part, src, pos, depth + 1)
                res = res.flatMap { a -> vals.map { a + it } }.toSet()
            }
            return res
        }
        if (e.startsWith("\"") && skipString(e, 0) == e.length) return template(e, src, pos, depth)
        if (IDENT.matches(e)) return resolveVar(e, src, pos, depth + 1)
        throw Unresolved("expression: $e")
    }

    private fun template(e: String, src: String, pos: Int, depth: Int): Set<String> {
        if (e.startsWith("\"\"\"")) throw Unresolved("raw string: $e")
        val body = e.substring(1, e.length - 1)
        var res: Set<String> = setOf("")
        val lit = StringBuilder()
        var j = 0
        while (j < body.length) {
            val c = body[j]
            if (c == '\\' && j + 1 < body.length) { lit.append(body[j + 1]); j += 2; continue }
            if (c == '$') {
                val m = TPL.find(body, j)?.takeIf { it.range.first == j } ?: throw Unresolved("template: $e")
                val name = m.groupValues[1].ifEmpty { m.groupValues[2] }
                val vals = resolveVar(name, src, pos, depth + 1)
                val pre = lit.toString()
                lit.setLength(0)
                res = res.flatMap { a -> vals.map { a + pre + it } }.toSet()
                j = m.range.last + 1
                continue
            }
            lit.append(c)
            j++
        }
        val pre = lit.toString()
        return res.map { it + pre }.toSet()
    }

    private fun statementEnd(s: String, i: Int): Int {
        var j = i
        var depth = 0
        while (j < s.length) {
            val c = s[j]
            if (c == '"') { j = skipString(s, j); continue }
            if (c == '\'') { j = skipChar(s, j); continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') { if (depth == 0) return j; depth-- }
            else if (depth == 0 && (c == ';' || c == '\n')) return j
            j++
        }
        return s.length
    }

    private fun resolveVar(name: String, src: String, pos: Int, depth: Int): Set<String> {
        if (depth > 8) throw Unresolved("too deep: $name")
        val declRe = Regex("\\b(?:val|var)\\s+" + Regex.escape(name) + "\\b\\s*(?::\\s*[\\w.<>?]+)?\\s*=(?!=)")
        val decl = declRe.findAll(src).lastOrNull { it.range.first < pos }
        if (decl != null) {
            val st = decl.range.last + 1
            return eval(src.substring(st, statementEnd(src, st)), src, st, depth + 1)
        }
        // a parameter of the enclosing function -> what every call site of that function in this file passes
        var fname: String? = null
        var idx = -1
        for (m in FUN.findAll(src)) {
            if (m.range.first >= pos) break
            val names = callArgs(src, m.range.last).map { PARAM.find(it)?.groupValues?.get(1) ?: "" }
            val i = names.indexOf(name)
            if (i >= 0) { fname = m.groupValues[1]; idx = i }
        }
        if (fname == null) throw Unresolved("variable $name")
        val res = HashSet<String>()
        var sites = 0
        for (m in Regex("\\b" + Regex.escape(fname) + "\\s*\\(").findAll(src)) {
            if (FUN_BEFORE.containsMatchIn(src.substring(Math.max(0, m.range.first - 8), m.range.first))) continue
            val args = callArgs(src, m.range.last)
            if (idx >= args.size) throw Unresolved("call of $fname with ${args.size} args")
            res += eval(args[idx], src, m.range.first, depth + 1)
            sites++
        }
        if (sites == 0) throw Unresolved("no call site of $fname")
        return res
    }

    fun line(src: String, at: Int): Int {
        var n = 1
        for (i in 0 until Math.min(at, src.length)) if (src[i] == '\n') n++
        return n
    }

    /** One Phrases accessor call: file (tree-relative), line, get/f/has, key expression, its keys, argument count. */
    class Call(val file: String, val line: Int, val method: String, val expr: String, val keys: Set<String>,
               val argc: Int, val spread: Boolean) {
        val site: String get() = "${file.substringAfterLast('/')}:$line"
    }

    private val RECV_DECL = Regex("\\b(\\w+)\\s*:\\s*Phrases\\b")
    private val RECV_ASSIGN = Regex("\\b(?:val|var)\\s+(\\w+)\\s*(?::\\s*\\w+)?\\s*=\\s*(?:WorldStrings\\.phrases|Phrases)\\s*\\(")
    private val SCOPED = Regex("\\b(?:with|run)\\s*\\(\\s*(\\w+)\\s*\\)|\\b(\\w+)\\s*\\.\\s*(?:run|apply|let|also)\\s*\\{")
    private val CALL = Regex("\\b(\\w+)\\s*\\.\\s*(get|f|has)\\s*\\(")
    private val CHAIN = Regex("(?:WorldStrings\\.phrases|\\bPhrases)\\s*\\([^()]*\\)\\s*\\.\\s*(get|f|has)\\s*\\(")

    /** Every Phrases call in the .kt files under [dir] (paths relative to [root]) + what couldn't be scanned. */
    fun scan(root: File, dir: File): Pair<List<Call>, List<String>> {
        val calls = ArrayList<Call>()
        val findings = ArrayList<String>()
        val files = dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.sortedBy { it.path }.toList()
        for (f in files) {
            val rel = f.relativeTo(root).path
            val src = stripComments(f.readText())
            val recv = HashSet<String>()
            RECV_DECL.findAll(src).forEach { recv += it.groupValues[1] }
            RECV_ASSIGN.findAll(src).forEach { recv += it.groupValues[1] }
            for (m in SCOPED.findAll(src)) {
                val n = m.groupValues[1].ifEmpty { m.groupValues[2] }
                if (n in recv) findings += "$rel:${line(src, m.range.first)} scoped Phrases receiver (unscannable): ${m.value}"
            }
            val hits = ArrayList<Pair<String, MatchResult>>()
            for (m in CALL.findAll(src)) if (m.groupValues[1] in recv) hits += m.groupValues[2] to m
            for (m in CHAIN.findAll(src)) hits += m.groupValues[1] to m
            for ((meth, m) in hits) {
                val ln = line(src, m.range.first)
                val args = callArgs(src, m.range.last)
                if (args.isEmpty()) { findings += "$rel:$ln $meth() without a key"; continue }
                var keys: Set<String>? = null
                try { keys = eval(args[0], src, m.range.first) } catch (u: Unresolved) {
                    findings += "$rel:$ln UNRESOLVED key ${args[0]} (${u.message})"
                }
                if (keys == null) continue
                calls += Call(rel, ln, meth, args[0], keys, args.size - 1, args.drop(1).any { it.startsWith("*") })
            }
        }
        return calls to findings
    }
}

object PhraseScanCases {
    private val PH = Regex("%(\\d+)\\$([sd])")
    const val SCAN_DIR = "app/src/main/java/com/lulabs/wakelu/clocks"
    const val WS = "app/src/main/java/com/lulabs/wakelu/clocks/ui/world/WorldStrings.kt"

    /** The keys of WorldStrings.IDS, from its source: (key, resource name) in listing order. */
    fun idsFromSource(): List<Pair<String, String>> {
        val src = KtScan.stripComments(R.src(WS))
        val at = Regex("\\bval\\s+IDS\\b[^=]*=\\s*listOf\\s*\\(").find(src) ?: return emptyList()
        val block = src.substring(at.range.last, KtScan.skipBlock(src, at.range.last))
        return Regex("\"(\\w+)\"\\s+to\\s+R\\.string\\.(\\w+)").findAll(block).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }

    fun run() {
        val (calls, findings) = KtScan.scan(R.root, File(R.root, SCAN_DIR))
        val used = LinkedHashMap<String, MutableList<KtScan.Call>>()
        for (c in calls.sortedBy { it.file + "#" + it.line.toString().padStart(5, '0') }) for (k in c.keys.sorted()) used.getOrPut(k) { ArrayList() } += c
        T.check("scan found the Phrases calls (${calls.size} calls, ${used.size} keys)", calls.size >= 30 && used.size >= 50) {
            "calls=${calls.size} keys=${used.size}"
        }
        T.check("scan resolved every receiver and key expression", findings.isEmpty()) { findings.joinToString("; ") }
        // anchors: the three QA04b-1 keys (Activity code) and every dynamic expansion must be seen, else the scan is broken
        for (k in listOf("sp_home", "sp_added", "alarm_your_time")) T.check("scan sees the Activity key $k", k in used) { used.keys.toString() }
        val dyn = listOf("ahead", "behind").flatMap { d -> listOf("h", "m", "hm").map { "off_${d}_$it" } } +
            listOf("day_", "sday_").flatMap { p -> listOf("m2", "m1", "0", "p1", "p2").map { p + it } } +
            listOf("sp_hours", "sp_minutes", "hidden").flatMap { listOf("${it}_one", "${it}_other") } +
            listOf("sp_ahead", "sp_behind", "dst_fwd", "dst_back", "home_fwd", "home_back", "rel_soon", "rel_just", "rel_in", "rel_ago")
        T.check("scan expands the dynamic keys (${dyn.size}: off_\${dir}_*, (s)day_+k, plural \${base}_one/other, if/else)", dyn.all { it in used }) {
            dyn.filter { it !in used }.toString()
        }

        // WorldStrings.IDS (source) vs Phrases.KEYS (compiled): the same set, each key -> its own clocks_w_ string
        val ids = idsFromSource()
        val idKeys = ids.map { it.first }
        T.check("IDS maps each key to its own clocks_w_ string (${ids.size} pairs)", ids.isNotEmpty() && ids.all { (k, r) -> r == R.PREFIX + k }) {
            ids.filter { (k, r) -> r != R.PREFIX + k }.toString()
        }
        T.check("IDS has no duplicate key", idKeys.toSet().size == idKeys.size) { idKeys.groupBy { it }.filter { it.value.size > 1 }.keys.toString() }
        T.check("Phrases.KEYS has no duplicate key", Phrases.KEYS.toSet().size == Phrases.KEYS.size) {
            Phrases.KEYS.groupBy { it }.filter { it.value.size > 1 }.keys.toString()
        }
        T.check("IDS and Phrases.KEYS are the same set (${idKeys.size} / ${Phrases.KEYS.size})", idKeys.toSet() == Phrases.KEYS.toSet()) {
            "KEYS-only ${Phrases.KEYS - idKeys.toSet()} IDS-only ${idKeys - Phrases.KEYS.toSet()}"
        }

        // every used key: in KEYS + IDS + EN + ZH, EN = ZH placeholders, get() has none, f() passes enough arguments
        val en = R.en
        val zh = R.zh
        for ((k, cs) in used) {
            val probs = ArrayList<String>()
            if (k !in Phrases.KEYS) probs += "missing from Phrases.KEYS"
            if (k !in idKeys) probs += "missing from WorldStrings.IDS"
            val te = en[R.PREFIX + k]
            val tz = zh[R.PREFIX + k]
            if (te == null) probs += "missing from EN"
            if (tz == null) probs += "missing from zh-rTW"
            if (te != null && tz != null) {
                val pe = PH.findAll(te).map { it.value }.toSet()
                val pz = PH.findAll(tz).map { it.value }.toSet()
                if (pe != pz) probs += "EN placeholders $pe != zh $pz"
                val maxIdx = (pe + pz).map { PH.find(it)!!.groupValues[1].toInt() }.maxOrNull() ?: 0
                for (c in cs) {
                    if (c.method == "get" && maxIdx > 0) probs += "get() at ${c.site} but the template has placeholders"
                    if (c.method == "f" && !c.spread && maxIdx > c.argc) probs += "f() at ${c.site} passes ${c.argc} argument(s), template needs $maxIdx"
                }
            }
            T.check("phrase $k (${cs.joinToString(",") { it.site }})", probs.isEmpty()) { probs.joinToString("; ") }
        }

        // nothing outside clocks/ uses Phrases (else the scan above would have to cover it too)
        val all = File(R.root, "app/src/main/java")
        val outside = all.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") && !it.path.startsWith(File(R.root, SCAN_DIR).path + File.separator) }
            .filter { f -> KtScan.stripComments(f.readText()).let { it.contains("Phrases") || it.contains("WorldStrings.phrases") } }
            .map { it.relativeTo(R.root).path }.toList()
        T.check("no Phrases use outside clocks/ (scan scope is complete)", outside.isEmpty()) { outside.toString() }
    }
}
