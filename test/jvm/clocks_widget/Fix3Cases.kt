package com.lulabs.wakelu.test.clocks.widget

import java.io.File

/*
 * Lane W fix wave 3 (fix lane F7), Nov 10 2026: QA04b-4 (MUST). On the emulator launcher every redraw of the Timer,
 * Stopwatch and World clock widgets ADDED another copy of the content under the old one ("Add a city" 5x, 7x, 8x; old
 * preset chips + a 13 px running row). Cause: a launcher re-applies a redraw whose root layout is unchanged onto the
 * view tree it already shows (RemoteViews.reapply replays every action; nothing is reset), and the builders addView'd
 * into clocks_wg_box / _hbox / _chips / _t_btns / _sw_btns without clearing them first. The 0.2 base widgets
 * (WidgetAlarms, WidgetAlarmsSL, WidgetClock) call rv.removeAllViews(R.id.w_rows) before their addViews. The pure JVM
 * harness can't run RemoteViews, so this suite checks the SOURCE of clocks/widget/ *.kt in the tree:
 *
 * RULE A (always clear). In every function, each RemoteViews `X.addView(R.id.Y, ...)` must be preceded IN THAT
 *   FUNCTION by `X.removeAllViews(R.id.Y)` (same receiver name, same id) that
 *     - comes after the receiver's last binding in the function (`val/var X =`, `X =`, a lambda / for variable; a
 *       parameter or an outer name = the function start), so it clears the same object;
 *     - is a statement of its own line (nothing but whitespace before `X.` on its line, after any `;`), and the line
 *       before it does not end in a condition (`if (...)`, `else`, `->`, an operator): never conditional;
 *     - sits in the same `{}` block as the addView or an enclosing one (so it runs whenever the addView runs).
 *   An addView on a known RemoteViews receiver whose id is not an `R.id.` literal, an implicit receiver (`apply {
 *   addView(...) }`) or an expression receiver (`f().addView`) is reported as uncheckable. View.addView(child) calls
 *   (gallery / config screens; first argument not an id) are not RemoteViews and are skipped. Order is TEXTUAL, so
 *   the rule is "clear right after the receiver is made": the builders do exactly that.
 * RULE B (no skipped setters on the reapplied root). ClocksWidgetViews.root() sets clocks_wg_box's gravity and padding
 *   as unconditional top-level statements: a setter skipped "because it equals the XML default" keeps the previous
 *   draw's value after a reapply.
 * Plus: every container id that receives addView is an EMPTY element in every layout that defines it (removeAllViews
 * never drops a static child), self-tests of the scanner on inline fixtures, and a pure model of reapply (apply once,
 * reapply N times onto the same tree) showing the pile-up without the clear and stable child counts with it.
 * Comments and string / char literals are masked before scanning.
 */
object Fix3Cases {
    var filesScanned = 0
    var addsChecked = 0
    var treeViolations = 0
    var fixtures = 0
    var reapplyRounds = 0

    class Fn(val name: String, val paramsFrom: Int, val paramsTo: Int, val bodyFrom: Int, val bodyTo: Int, val block: Boolean)
    class Call(val recv: String, val op: String, val arg: String, val at: Int, val recvAt: Int)
    class Violation(val file: String, val fn: String, val line: Int, val recv: String, val id: String, val why: String) {
        override fun toString() = "$file:$line $fn(): $recv.addView($id, ...) $why"
    }
    class Scan(val code: String, val fns: List<Fn>, val adds: List<Call>, val violations: List<Violation>, val viewCalls: Int)

    private val ID = Regex("^(android\\.)?R\\.id\\.[A-Za-z_][A-Za-z0-9_]*$")
    private val CALL = Regex("\\b(addView|removeAllViews)\\s*\\(")
    private val FUN = Regex("\\bfun\\b")
    private val COND_LINE = Regex("^(\\}\\s*)?(else\\s+)?(if|for|while)\\b.*\\)$")
    private val LAMBDA_HEAD = Regex("\\{\\s*[A-Za-z_][A-Za-z0-9_,\\s]*->$")

    // ------------------------------------------------------------------------------------------ masking

    /** [s] with comments and string / char literal contents blanked (same length, newlines kept; `${...}` template
     *  code stays code). */
    fun mask(s: String): String {
        val out = StringBuilder(s)
        val n = s.length
        var i = 0
        fun blank(k: Int) { if (k in 0 until n && out[k] != '\n') out.setCharAt(k, ' ') }
        fun peek(d: Int): Char = if (i + d < n) s[i + d] else '\u0000'
        lateinit var str: (Boolean) -> Unit
        fun code(stopAtBrace: Boolean) {
            var depth = 0
            while (i < n) {
                val c = s[i]
                if (c == '/' && peek(1) == '/') {
                    while (i < n && s[i] != '\n') { blank(i); i++ }
                } else if (c == '/' && peek(1) == '*') {
                    var d = 0
                    while (i < n) {
                        if (s.startsWith("/*", i)) { d++; blank(i); blank(i + 1); i += 2 }
                        else if (s.startsWith("*/", i)) { d--; blank(i); blank(i + 1); i += 2; if (d == 0) break }
                        else { blank(i); i++ }
                    }
                } else if (s.startsWith("\"\"\"", i)) { i += 3; str(true) }
                else if (c == '"') { i++; str(false) }
                else if (c == '\'') {
                    i++
                    while (i < n && s[i] != '\'' && s[i] != '\n') { if (s[i] == '\\' && i + 1 < n) { blank(i); i++ }; blank(i); i++ }
                    if (i < n && s[i] == '\'') i++
                } else if (c == '{') { depth++; i++ }
                else if (c == '}') { if (stopAtBrace && depth == 0) return; depth--; i++ }
                else i++
            }
        }
        str = { raw ->
            var done = false
            while (i < n && !done) {
                if (raw && s.startsWith("\"\"\"", i)) { i += 3; while (i < n && s[i] == '"') i++; done = true }
                else if (!raw && s[i] == '"') { i++; done = true }
                else if (!raw && s[i] == '\n') done = true
                else if (!raw && s[i] == '\\' && i + 1 < n) { blank(i); blank(i + 1); i += 2 }
                else if (s[i] == '$' && peek(1) == '{') {
                    blank(i); blank(i + 1); i += 2
                    code(true)
                    if (i < n) { blank(i); i++ }
                } else { blank(i); i++ }
            }
        }
        code(false)
        return out.toString()
    }

    // ------------------------------------------------------------------------------------------ structure

    private fun match(code: String, open: Int, o: Char, c: Char): Int {
        var d = 0
        for (k in open until code.length) {
            if (code[k] == o) d++
            else if (code[k] == c) { d--; if (d == 0) return k }
        }
        return -1
    }

    private fun lastNonBlank(code: String, before: Int): Char {
        var k = before - 1
        while (k >= 0 && code[k].isWhitespace()) k--
        return if (k >= 0) code[k] else '\u0000'
    }

    /** End of an expression body that starts at [start]. */
    private fun exprEnd(code: String, start: Int): Int {
        var d = 0
        var seen = false
        var k = start
        val n = code.length
        while (k < n) {
            val c = code[k]
            when (c) {
                '(', '[', '{' -> { d++; seen = true }
                ')', ']', '}' -> { if (d == 0) return k; d-- }
                '\n' -> if (d == 0 && seen) {
                    var q = k + 1
                    while (q < n && code[q].isWhitespace()) q++
                    if (q >= n) return n
                    val rest = code.substring(q, minOf(n, q + 8))
                    val cont = rest.startsWith(".") || rest.startsWith("?") || rest.startsWith("&&") || rest.startsWith("||") ||
                        rest.startsWith("+") || (rest.startsWith("-") && !rest.startsWith("->")) || rest.startsWith("*") ||
                        rest.startsWith("/") || rest.startsWith("else") || rest.startsWith("catch") || rest.startsWith("finally") ||
                        rest.startsWith(":")
                    if (!cont && lastNonBlank(code, k) !in "=,(+-*/&|:.?") return k
                }
                else -> if (!c.isWhitespace()) seen = true
            }
            k++
        }
        return n
    }

    fun functions(code: String): List<Fn> {
        val out = ArrayList<Fn>()
        for (m in FUN.findAll(code)) {
            val k = m.range.last + 1
            val open = code.indexOf('(', k)
            if (open < 0) continue
            val head = code.substring(k, open)
            if (head.any { it == '{' || it == '}' || it == '=' || it == ';' || it == '\n' }) continue
            val name = Regex("([A-Za-z_][A-Za-z0-9_]*)\\s*$").find(head)?.groupValues?.get(1) ?: continue
            val close = match(code, open, '(', ')')
            if (close < 0) continue
            var j = close + 1
            var pd = 0
            var from = -1
            var block = false
            while (j < code.length) {
                val c = code[j]
                if (c == '(') pd++
                else if (c == ')') pd--
                else if (pd == 0 && c == '{') { from = j; block = true; break }
                else if (pd == 0 && c == '=' && code.getOrNull(j + 1) != '=' && (code.getOrNull(j - 1) ?: ' ') !in "=!<>") { from = j; break }
                else if (pd == 0 && (c == '}' || c == ';')) break
                else if (pd == 0 && c == '\n') {
                    var q = j + 1
                    while (q < code.length && (code[q] == ' ' || code[q] == '\t' || code[q] == '\r')) q++
                    val nx = code.getOrNull(q) ?: '\u0000'
                    if (nx !in ":{=.?->,w") break
                }
                j++
            }
            if (from < 0) continue
            val to = if (block) match(code, from, '{', '}') else exprEnd(code, from + 1)
            if (to < 0) continue
            out += Fn(name, open, close, from, to, block)
        }
        return out
    }

    private fun innermost(fns: List<Fn>, at: Int): Fn? = fns.filter { at > it.bodyFrom && at < it.bodyTo }.maxByOrNull { it.bodyFrom }

    private fun firstArg(code: String, open: Int): String {
        var d = 0
        var k = open + 1
        val sb = StringBuilder()
        while (k < code.length) {
            val c = code[k]
            if (c == '(' || c == '[' || c == '{') d++
            if (c == ')' || c == ']' || c == '}') { if (d == 0) break; d-- }
            if (c == ',' && d == 0) break
            sb.append(c)
            k++
        }
        return sb.toString().replace(Regex("\\s+"), "")
    }

    fun calls(code: String): List<Call> {
        val out = ArrayList<Call>()
        for (m in CALL.findAll(code)) {
            val at = m.range.first
            var b = at - 1
            while (b >= 0 && code[b].isWhitespace()) b--
            var recv = "this"
            var recvAt = at
            if (b >= 0 && code[b] == '.') {
                var e = b
                if (e > 0 && code[e - 1] == '?') e--
                var s = e - 1
                while (s >= 0 && code[s].isWhitespace()) s--
                val end = s + 1
                while (s >= 0 && (code[s].isLetterOrDigit() || code[s] == '_' || code[s] == '.')) s--
                recv = code.substring(s + 1, end).trim('.')
                recvAt = s + 1
                if (recv.isEmpty()) recv = "<expr>"
            }
            out += Call(recv, m.groupValues[1], firstArg(code, m.range.last), at, recvAt)
        }
        return out
    }

    private fun lineOf(code: String, at: Int): Int {
        var l = 1
        for (k in 0 until minOf(at, code.length)) if (code[k] == '\n') l++
        return l
    }

    /** Offset of the innermost unmatched '{' before [at] (-1 = none). */
    private fun enclosingOpen(code: String, at: Int): Int {
        var d = 0
        var k = at - 1
        while (k >= 0) {
            val c = code[k]
            if (c == '}') d++
            else if (c == '{') { if (d == 0) return k; d-- }
            k--
        }
        return -1
    }

    /** The statement starting at [stmtAt] is on its own line (after any ';') and the line before is not a condition. */
    fun ownUnconditionalLine(code: String, stmtAt: Int): Boolean {
        val nl = code.lastIndexOf('\n', stmtAt - 1)
        val semi = code.lastIndexOf(';', stmtAt - 1)
        val start = maxOf(nl, semi) + 1
        if (code.substring(start, stmtAt).isNotBlank()) return false
        if (semi > nl) return true
        // the previous non-blank line
        var e = nl
        while (e > 0) {
            val ps = code.lastIndexOf('\n', e - 1) + 1
            val line = code.substring(ps, e).trim()
            if (line.isNotEmpty()) {
                if (line.endsWith("else") || COND_LINE.matches(line)) return false
                if (line.endsWith("->") && !LAMBDA_HEAD.containsMatchIn(line)) return false   // a when branch
                if (line.last() in "=,(+-*/&|:.?") return false
                return true
            }
            e = ps - 1
        }
        return true
    }

    private fun bindingAt(code: String, fn: Fn, recv: String, before: Int): Int {
        if (recv == "this" || recv == "<expr>" || recv.contains('.')) return fn.bodyFrom
        val r = Regex.escape(recv)
        var best = fn.bodyFrom
        val body = code.substring(fn.bodyFrom, before)
        for (p in listOf("\\b(val|var)\\s+$r\\b", "(?<![\\w.])$r\\s*=(?!=)", "\\{\\s*$r\\s*->", "\\(\\s*$r\\s+in\\b",
            "\\{\\s*$r\\s*,", ",\\s*$r\\s*->")) {
            Regex(p).findAll(body).forEach { best = maxOf(best, fn.bodyFrom + it.range.first) }
        }
        return best
    }

    private fun knownRemoteViews(code: String, fn: Fn, recv: String, before: Int): Boolean {
        if (recv == "this" || recv == "<expr>" || recv.contains('.')) return false
        val r = Regex.escape(recv)
        val params = code.substring(fn.paramsFrom, fn.paramsTo)
        if (Regex("\\b$r\\s*:\\s*RemoteViews\\b").containsMatchIn(params)) return true
        val body = code.substring(fn.bodyFrom, before)
        // a binding whose line builds a RemoteViews (RemoteViews(...), ClocksWidgetViews.root / part / disc, or an
        // if / else of them), or a declared RemoteViews type
        return Regex("\\b(val|var)\\s+$r\\s*(:\\s*RemoteViews\\s*)?=[^\\n]*(\\bRemoteViews\\s*\\(|\\b(root|part|disc)\\s*\\()")
            .containsMatchIn(body) || Regex("\\b(val|var)\\s+$r\\s*:\\s*RemoteViews\\b").containsMatchIn(body)
    }

    /** RULE A over one source text. */
    fun scan(file: String, src: String): Scan {
        val code = mask(src)
        val fns = functions(code)
        val all = calls(code)
        val clears = all.filter { it.op == "removeAllViews" && ID.matches(it.arg) }
        val adds = ArrayList<Call>()
        val bad = ArrayList<Violation>()
        var viewCalls = 0
        for (a in all.filter { it.op == "addView" }) {
            val fn = innermost(fns, a.at)
            val fnName = fn?.name ?: "<top level>"
            val line = lineOf(code, a.at)
            val isId = ID.matches(a.arg)
            if (!isId) {
                if (fn != null && knownRemoteViews(code, fn, a.recv, a.at)) {
                    adds += a
                    bad += Violation(file, fnName, line, a.recv, a.arg, "id is not an R.id literal (uncheckable)")
                } else viewCalls++
                continue
            }
            adds += a
            if (fn == null) { bad += Violation(file, fnName, line, a.recv, a.arg, "outside any function"); continue }
            if (a.recv == "this") { bad += Violation(file, fnName, line, a.recv, a.arg, "implicit receiver (uncheckable)"); continue }
            if (a.recv == "<expr>") { bad += Violation(file, fnName, line, a.recv, a.arg, "expression receiver (uncheckable)"); continue }
            val bind = bindingAt(code, fn, a.recv, a.at)
            val ok = clears.any { c ->
                c.recv == a.recv && c.arg == a.arg && c.at > bind && c.at < a.at && innermost(fns, c.at) === fn &&
                    ownUnconditionalLine(code, c.recvAt) && enclosingOpen(code, c.at).let { ob ->
                        ob >= 0 && match(code, ob, '{', '}') > a.at
                    }
            }
            if (!ok) {
                val near = clears.any { it.recv == a.recv && it.arg == a.arg && innermost(fns, it.at) === fn }
                bad += Violation(file, fnName, line, a.recv, a.arg,
                    if (near) "has a removeAllViews(${a.arg}) that does not reach it (conditional, in a closed block, before the receiver is bound, or after)"
                    else "with no removeAllViews(${a.arg}) on ${a.recv} before it in this function")
            }
        }
        return Scan(code, fns, adds, bad, viewCalls)
    }

    /** RULE B: the statement starting with [stmt] (raw text) in function [fnName] of [src] is a top-level, unconditional
     *  statement of that function's block body. */
    fun topLevelStatement(src: String, fnName: String, stmt: String): Boolean {
        val code = mask(src)
        val fn = functions(code).firstOrNull { it.name == fnName && it.block } ?: return false
        val at = src.indexOf(stmt, fn.bodyFrom)
        if (at < 0 || at >= fn.bodyTo) return false
        return enclosingOpen(code, at) == fn.bodyFrom && ownUnconditionalLine(code, at)
    }

    // ------------------------------------------------------------------------------------------ cases

    fun run(root: File) {
        selfTests()
        tree(root)
        reapplyModel()
    }

    private fun fx(name: String, src: String, violations: Int, adds: Int = -1) {
        fixtures++
        val s = scan("fixture", src)
        T.check("fix3.fixture.$name", s.violations.size == violations && (adds < 0 || s.adds.size == adds)) {
            "violations=${s.violations.size} (want $violations) adds=${s.adds.size} (want $adds): ${s.violations}"
        }
    }

    private fun selfTests() {
        // masking keeps offsets and drops comment / string content
        val m = mask("a // rv.addView(R.id.x, y)\nb \"rv.removeAllViews(R.id.x)\" c /* { */ d '}' e \"\${f(\"}\")}\"")
        T.check("fix3.mask.no-calls-left", !m.contains("addView") && !m.contains("removeAllViews") && m.count { it == '{' } == m.count { it == '}' }) { m }
        T.check("fix3.mask.same-length", mask("x \"abc\" // q\n'z'").length == "x \"abc\" // q\n'z'".length)

        fx("plain-miss", "fun a(rv: RemoteViews) {\n    rv.addView(R.id.box, x)\n}\n", 1, 1)
        fx("cleared", "fun a() {\n    val rv = RemoteViews(p, l)\n    rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, x)\n}\n", 0, 1)
        fx("other-receiver", "fun a() {\n    val rv = RemoteViews(p, l)\n    val strip = RemoteViews(p, h)\n    rv.removeAllViews(R.id.box)\n    strip.addView(R.id.box, x)\n}\n", 1)
        fx("other-id", "fun a() {\n    val rv = RemoteViews(p, l)\n    rv.removeAllViews(R.id.box)\n    rv.addView(R.id.hbox, x)\n}\n", 1)
        fx("clear-before-rebind", "fun a() {\n    var rv = RemoteViews(p, l)\n    rv.removeAllViews(R.id.box)\n    rv = RemoteViews(p, l)\n    rv.addView(R.id.box, x)\n}\n", 1)
        fx("loop-local", "fun a() {\n    for (r in rows) {\n        val row = RemoteViews(p, c)\n        row.removeAllViews(R.id.chips)\n        for (c in cols) row.addView(R.id.chips, chip(c))\n    }\n}\n", 0, 1)
        fx("loop-clear-outside-binding", "fun a() {\n    var row = RemoteViews(p, c)\n    row.removeAllViews(R.id.chips)\n    for (r in rows) {\n        row = RemoteViews(p, c)\n        row.addView(R.id.chips, x)\n    }\n}\n", 1)
        fx("if-same-line", "fun a(rv: RemoteViews) {\n    if (x) rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, y)\n}\n", 1)
        fx("if-line-before", "fun a(rv: RemoteViews) {\n    if (x)\n        rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, y)\n}\n", 1)
        fx("if-block", "fun a(rv: RemoteViews) {\n    if (x) {\n        rv.removeAllViews(R.id.box)\n    }\n    rv.addView(R.id.box, y)\n}\n", 1)
        fx("enclosing-block-ok", "fun a(rv: RemoteViews) {\n    rv.removeAllViews(R.id.box)\n    if (x) {\n        rv.addView(R.id.box, y)\n    }\n}\n", 0, 1)
        fx("other-function", "fun a(rv: RemoteViews) {\n    rv.removeAllViews(R.id.box)\n}\nfun b(rv: RemoteViews) {\n    rv.addView(R.id.box, x)\n}\n", 1)
        fx("comment-and-string", "fun a(rv: RemoteViews) {\n    // rv.removeAllViews(R.id.box)\n    val s = \"rv.removeAllViews(R.id.box)\"\n    /* rv.removeAllViews(R.id.box) */\n    rv.addView(R.id.box, x)\n}\n", 1)
        fx("clear-after-add", "fun a(rv: RemoteViews) {\n    rv.addView(R.id.box, x)\n    rv.removeAllViews(R.id.box)\n}\n", 1)
        fx("view-addview-skipped", "fun a(col: LinearLayout) {\n    col.addView(TextView(this))\n    col.addView(row, LinearLayout.LayoutParams(1, 2))\n}\n", 0, 0)
        fx("non-literal-id", "fun a() {\n    val rv = RemoteViews(p, l)\n    val id = R.id.box\n    rv.removeAllViews(id)\n    rv.addView(id, x)\n}\n", 1, 1)
        fx("expression-body", "fun a(rv: RemoteViews) = rv.addView(R.id.box, x)\nfun b() = 1\n", 1, 1)
        fx("nested-local-fun", "fun a(rv: RemoteViews) {\n    rv.removeAllViews(R.id.box)\n    fun inner() {\n        rv.addView(R.id.box, x)\n    }\n}\n", 1)
        fx("android-r-id", "fun a(rv: RemoteViews) {\n    rv.removeAllViews(android.R.id.list)\n    rv.addView(android.R.id.list, x)\n}\n", 0, 1)
        fx("implicit-receiver", "fun a(rv: RemoteViews) {\n    rv.apply {\n        addView(R.id.box, x)\n    }\n}\n", 1, 1)
        fx("expression-receiver", "fun a() {\n    make().addView(R.id.box, x)\n}\n", 1, 1)
        fx("multi-line-args", "fun a() {\n    val rv = RemoteViews(p, l)\n    rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, item(ctx, \"a,b\", f(1, 2),\n        g { 3 }))\n}\n", 0, 1)
        fx("semicolon-statement", "fun a() {\n    val rv = RemoteViews(p, l); rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, x)\n}\n", 0, 1)
        fx("template-braces", "fun a(rv: RemoteViews) {\n    val s = \"\${if (x) \"}\" else \"{\"}\"\n    rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, x)\n}\n", 0, 1)
        fx("lambda-head-ok", "fun a(rv: RemoteViews) {\n    list.forEach { t ->\n        rv.removeAllViews(R.id.box)\n        rv.addView(R.id.box, x)\n    }\n}\n", 0, 1)
        fx("when-branch", "fun a(rv: RemoteViews) {\n    when (k) {\n        1 ->\n            rv.removeAllViews(R.id.box)\n    }\n    rv.addView(R.id.box, y)\n}\n", 1)
        fx("else-branch", "fun a(rv: RemoteViews) {\n    if (x) foo() else\n        rv.removeAllViews(R.id.box)\n    rv.addView(R.id.box, y)\n}\n", 1)

        // RULE B fixtures
        val pre = "fun root(g: Int, h: Int): RemoteViews {\n    val rv = RemoteViews(p, l)\n    if (g != TOP) rv.setInt(R.id.clocks_wg_box, \"setGravity\", g)\n" +
            "    if (v != PAD) {\n        rv.setViewPadding(R.id.clocks_wg_box, 1, 2, 1, 2)\n    }\n    return rv\n}\n"
        val post = "fun root(g: Int, h: Int): RemoteViews {\n    val rv = RemoteViews(p, l)\n    rv.setInt(R.id.clocks_wg_box, \"setGravity\", g)\n" +
            "    rv.setViewPadding(R.id.clocks_wg_box, 1, 2, 1, 2)\n    return rv\n}\n"
        fixtures += 4
        T.check("fix3.fixture.ruleB.gravity-conditional", !topLevelStatement(pre, "root", "rv.setInt(R.id.clocks_wg_box, \"setGravity\""))
        T.check("fix3.fixture.ruleB.padding-in-if-block", !topLevelStatement(pre, "root", "rv.setViewPadding(R.id.clocks_wg_box,"))
        T.check("fix3.fixture.ruleB.gravity-unconditional", topLevelStatement(post, "root", "rv.setInt(R.id.clocks_wg_box, \"setGravity\""))
        T.check("fix3.fixture.ruleB.padding-unconditional", topLevelStatement(post, "root", "rv.setViewPadding(R.id.clocks_wg_box,"))
    }

    private fun tree(root: File) {
        val dir = File(root, "app/src/main/java/com/lulabs/wakelu/clocks/widget")
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".kt") }?.sortedBy { it.name } ?: emptyList()
        filesScanned = files.size
        T.check("fix3.tree.files", files.size >= 17) { "${files.size} .kt files in $dir" }
        val perFile = LinkedHashMap<String, Int>()
        val ids = LinkedHashSet<String>()
        val bad = ArrayList<Violation>()
        for (f in files) {
            val s = scan(f.name, f.readText())
            perFile[f.name] = s.adds.size
            addsChecked += s.adds.size
            bad += s.violations
            s.adds.forEach { if (ID.matches(it.arg)) ids += it.arg }
        }
        treeViolations = bad.size
        T.check("fix3.tree.rule-a.violations", bad.isEmpty()) { "${bad.size} violation(s):\n    " + bad.joinToString("\n    ") }
        for (b in listOf("ClocksTimerWidget.kt", "ClocksStopwatchWidget.kt", "ClocksWorldWidget.kt")) {
            T.check("fix3.tree.non-vacuous.$b", (perFile[b] ?: 0) >= 1) { "RemoteViews addView calls found: ${perFile[b]}" }
        }
        // non-vacuity floor: 20 at 1.0; 1.1 lane WC folded the world strip's two addView sites (city cell / filler) into
        // one cellRv add (ClocksWorldWidget 5 -> 4), so the tree has 19 — the rule is unchanged, the floor follows it
        T.check("fix3.tree.adds-found", addsChecked >= 19) { "RemoteViews addView calls found: $addsChecked $perFile" }

        // RULE B on the real root()
        val views = File(dir, "ClocksWidgetViews.kt").let { if (it.isFile) it.readText() else "" }
        T.check("fix3.tree.rule-b.gravity", topLevelStatement(views, "root", "rv.setInt(R.id.clocks_wg_box, \"setGravity\""))
        T.check("fix3.tree.rule-b.padding", topLevelStatement(views, "root", "rv.setViewPadding(R.id.clocks_wg_box,"))

        // every addView container is an empty element in every layout defining it (a clear drops nothing static)
        val layouts = File(root, "app/src/main/res/layout").listFiles()?.filter { it.name.endsWith(".xml") } ?: emptyList()
        var defs = 0
        val nonEmpty = ArrayList<String>()
        for (id in ids.filter { it.startsWith("R.id.") }) {
            val name = id.removePrefix("R.id.")
            for (l in layouts) {
                val x = l.readText()
                val tag = Regex("<[A-Za-z.]+[^<>]*android:id=\"@\\+id/$name\"[^<>]*?(/?)>", RegexOption.DOT_MATCHES_ALL).find(x) ?: continue
                defs++
                if (tag.groupValues[1] != "/") {
                    // <Tag ...></Tag> with only whitespace / comments inside is empty too
                    val rest = x.substring(tag.range.last + 1).replace(Regex("^(\\s|<!--.*?-->)*", RegexOption.DOT_MATCHES_ALL), "")
                    if (!rest.startsWith("</")) nonEmpty += "${l.name}: $name"
                }
            }
        }
        T.check("fix3.tree.containers-empty-in-xml", defs >= ids.size && nonEmpty.isEmpty()) { "defs=$defs ids=$ids nonEmpty=$nonEmpty" }
    }

    // ------------------------------------------------------------------------------------------ reapply model

    private class V(val id: String) { val kids = ArrayList<V>(); val props = HashMap<String, Any>() }
    private sealed class A {
        class Add(val id: String, val nested: RV) : A()
        class Clear(val id: String) : A()
        class Put(val id: String, val key: String, val value: Any) : A()
    }
    private class RV(val layout: String) {
        val acts = ArrayList<A>()
        fun add(id: String, n: RV) = apply { acts += A.Add(id, n) }
        fun clear(id: String) = apply { acts += A.Clear(id) }
        fun put(id: String, k: String, v: Any) = apply { acts += A.Put(id, k, v) }
    }

    /** layout -> its ids: [0] = the root view, the rest = EMPTY containers directly under it (as in the real XML). */
    private val LAYOUTS = mapOf("root" to listOf("bg", "box"), "row" to listOf("row", "btns"), "chips" to listOf("chips"),
        "hbox" to listOf("hbox"), "disc" to listOf("disc"), "empty" to listOf("empty"), "chip" to listOf("chip"))

    private fun find(v: V, id: String): V? {
        if (v.id == id) return v
        for (k in v.kids) find(k, id)?.let { return it }
        return null
    }

    /** RemoteViews.apply: inflate the layout, then run the actions (a nested view is always inflated fresh). */
    private fun applyRv(rv: RV): V {
        val ids = LAYOUTS.getValue(rv.layout)
        val v = V(ids[0])
        for (i in ids.drop(1)) v.kids += V(i)
        replay(rv, v)
        return v
    }

    /** RemoteViews.reapply onto the tree a launcher already shows: same root layout, every action replayed, nothing
     *  reset (developer.android.com RemoteViews.addStableView: "its properties are not reset"). */
    private fun reapply(rv: RV, v: V) {
        check(v.id == LAYOUTS.getValue(rv.layout)[0]) { "different root layout: a host inflates fresh instead" }
        reapplyRounds++
        replay(rv, v)
    }

    private fun replay(rv: RV, v: V) {
        for (a in rv.acts) when (a) {
            is A.Add -> find(v, a.id)?.kids?.add(applyRv(a.nested))
            is A.Clear -> find(v, a.id)?.kids?.clear()
            is A.Put -> find(v, a.id)?.props?.put(a.key, a.value)
        }
    }

    // model builders with the real widgets' shape; [fixed] = the fix3 clears / unconditional root setters
    private fun rootRv(fixed: Boolean, gravity: String) = RV("root").apply {
        if (fixed || gravity != "TOP") put("box", "gravity", gravity)
        if (fixed) clear("box")
    }
    private fun worldEmpty(fixed: Boolean) = rootRv(fixed, "CENTER").add("box", RV("empty"))
    private fun timerPresets(fixed: Boolean, rows: Int) = rootRv(fixed, "TOP").apply {
        repeat(rows) {
            val row = RV("chips")
            if (fixed) row.clear("chips")
            repeat(3) { row.add("chips", RV("chip")) }
            add("box", row)
        }
    }
    private fun timerRow(fixed: Boolean) = RV("row").apply {
        if (fixed) clear("btns")
        add("btns", RV("disc")); add("btns", RV("disc"))
    }
    private fun timerRunning(fixed: Boolean, n: Int) = rootRv(fixed, "TOP").apply { repeat(n) { add("box", timerRow(fixed)) } }
    private fun stopwatch(fixed: Boolean, laps: Int) = rootRv(fixed, if (laps == 0) "CENTER_VERTICAL" else "TOP").apply {
        add("box", timerRow(fixed))
        repeat(laps) { add("box", RV("row")) }
    }

    private fun boxKids(v: V) = find(v, "box")!!.kids.size

    private fun reapplyModel() {
        for (fixed in listOf(false, true)) {
            val tag = if (fixed) "fixed" else "prefix"
            // World clock, empty list: one redraw after another ("Add a city" 5x / 7x / 8x in QA)
            val w = applyRv(worldEmpty(fixed))
            val counts = ArrayList<Int>()
            counts += boxKids(w)
            repeat(7) { reapply(worldEmpty(fixed), w); counts += boxKids(w) }
            T.eq("fix3.model.world-empty.$tag", counts, if (fixed) List(8) { 1 } else (1..8).toList())

            // Timer: presets (2 chip rows) -> a chip tap starts a timer -> it rings -> Stop -> presets again
            val t = applyRv(timerPresets(fixed, 2))
            reapply(timerRunning(fixed, 1), t)
            val running = find(t, "box")!!.kids.map { it.id }
            reapply(timerRunning(fixed, 1), t)
            reapply(timerPresets(fixed, 2), t)
            val afterStop = find(t, "box")!!.kids.map { it.id }
            T.eq("fix3.model.timer-running.$tag", running, if (fixed) listOf("row") else listOf("chips", "chips", "row"))
            T.eq("fix3.model.timer-after-stop.$tag", afterStop, if (fixed) listOf("chips", "chips") else listOf("chips", "chips", "row", "row", "chips", "chips"))
            if (fixed) {
                T.check("fix3.model.timer-chips-per-row.fixed", find(t, "box")!!.kids.all { it.kids.size == 3 })
                // nested parts are re-inflated (their parent box was cleared): the buttons never pile up either
                val r = applyRv(timerRunning(true, 1))
                repeat(5) { reapply(timerRunning(true, 1), r) }
                T.eq("fix3.model.timer-buttons.fixed", listOf(boxKids(r), find(r, "btns")!!.kids.size), listOf(1, 2))
            }

            // Stopwatch: running with no laps (centred), then laps show (top): the root's gravity must follow
            val s = applyRv(stopwatch(fixed, 0))
            reapply(stopwatch(fixed, 2), s)
            T.eq("fix3.model.sw-gravity.$tag", find(s, "box")!!.props["gravity"], if (fixed) "TOP" else "CENTER_VERTICAL")
            T.eq("fix3.model.sw-blocks.$tag", boxKids(s), if (fixed) 3 else 4)

            // a size map: the launcher alternates two size variants with the same root layout
            val a = applyRv(timerRunning(fixed, 1))
            repeat(4) { i -> reapply(timerRunning(fixed, if (i % 2 == 0) 2 else 1), a) }
            T.eq("fix3.model.size-variants.$tag", boxKids(a), if (fixed) 1 else 1 + 2 + 1 + 2 + 1)
        }
    }
}
