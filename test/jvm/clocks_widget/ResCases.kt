package com.lulabs.wakelu.test.clocks.widget

import java.io.File

/* Resources + manifest of lane W, read from the tree (file checks only; no android.*): EN / zh-TW parity, placeholders,
 * no simplified characters, the resource-name prefix (no clocks_w_ name: lane U2 owns it), provider XML rules
 * (updatePeriodMillis 0, previewLayout + previewImage, configure), 48 dp touch targets, no new permission. */
object ResCases {
    /** Simplified-only characters (each differs from its Traditional form); lane U2's list + the ones a clock app
     *  would use. Checked: none of these is also a Traditional character. */
    private val SIMPLIFIED = ("时钟后调换区择删选项开关闹铃复与为这个们国门间应该输网页设计览华湾欧亚罗马兰尔维纳长东车书话说读写钱" +
        "银买卖单号码边动态众实际电脑发么无现见进还过样让将储载检暂继续计启伦纽约顿汤显隐预标签响钮运颜气级线络图备双击宽岁" +
        "轮触数据内点错误").toSet()
    private val PH = Regex("%(\\d+)\\$[-0-9]*[sdf]")
    private val STR = Regex("<string name=\"([^\"]+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private val PLU = Regex("<plurals name=\"([^\"]+)\"[^>]*>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL)
    var enCount = 0
    var zhCount = 0

    private fun strings(f: File): Map<String, Pair<String, Boolean>> =
        STR.findAll(f.readText()).associate { it.groupValues[1] to (it.groupValues[3] to it.groupValues[2].contains("translatable=\"false\"")) }

    private fun plurals(f: File): Map<String, String> = PLU.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }

    fun run(root: File) {
        val res = File(root, "app/src/main/res")
        val enF = File(res, "values/strings_clocks_wg.xml")
        val zhF = File(res, "values-zh-rTW/strings_clocks_wg.xml")
        T.check("res.files-exist", enF.isFile && zhF.isFile) { "missing $enF / $zhF" }
        if (!enF.isFile || !zhF.isFile) return
        val en = strings(enF)
        val zh = strings(zhF)
        enCount = en.size; zhCount = zh.size
        // the 0.2 app2 suite's rule "all strings files: EN = zh names": the same names in both files, so no
        // translatable="false" (preview digits are plain strings copied into zh, like the base w_pv_* ones)
        val translatable = en.keys
        T.eq("res.zh-has-every-en-name", (en.keys - zh.keys).sorted(), emptyList<String>())
        T.eq("res.zh-no-extra", (zh.keys - en.keys).sorted(), emptyList<String>())
        T.eq("res.no-untranslatable", (en + zh).filterValues { it.second }.keys.sorted(), emptyList<String>())
        val phBad = translatable.filter { k ->
            val a = PH.findAll(en[k]!!.first).map { it.value }.toSortedSet()
            val b = PH.findAll(zh[k]?.first ?: "").map { it.value }.toSortedSet()
            a != b
        }
        T.eq("res.placeholders-match", phBad, emptyList<String>())
        val pe = plurals(enF); val pz = plurals(File(zhF.path))
        T.eq("res.plurals-same-names", pe.keys.sorted(), pz.keys.sorted())
        T.check("res.plurals-zh-other", pz.values.all { it.contains("quantity=\"other\"") && PH.containsMatchIn(it) })
        val allZh = zh.values.joinToString("\n") { it.first } + pz.values.joinToString("\n")
        val simp = allZh.filter { it in SIMPLIFIED }.toSet()
        T.check("res.zh-no-simplified", simp.isEmpty()) { "simplified: $simp" }
        val han = Regex("\\p{IsHan}")
        val noHan = zh.filter { (_, v) -> !han.containsMatchIn(v.first) }.keys
        T.check("res.zh-all-chinese-or-format", noHan.all { k -> PH.replace(zh[k]!!.first, "").none { it.isLetter() } }) {
            noHan.toString()
        }
        // a zh string equal to its EN one must be pure format ("%1$s · %2$s", "+%1$d")
        T.check("res.zh-copies-are-format-only", zh.filter { (k, v) -> en[k]?.first == v.first }.all { (_, v) -> PH.replace(v.first, "").none { it.isLetter() } }) {
            zh.filter { (k, v) -> en[k]?.first == v.first }.keys.toString()
        }
        T.check("res.en-no-straight-apostrophe-unescaped", en.values.none { Regex("(?<!\\\\)'").containsMatchIn(it.first) })
        T.check("res.no-email", (en.values + zh.values).none { it.first.contains("@") })

        // --- names: every resource lane W defines is clocks_wg_* / ic_clocks_wg_* (U2 owns clocks_w_*)
        val defined = ArrayList<String>()
        for (d in listOf("layout", "drawable", "xml")) File(res, d).listFiles()?.forEach { defined += it.name.removeSuffix(".xml") }
        for (f in listOf(enF, File(res, "values/colors_clocks_wg.xml"))) {
            Regex("<(string|plurals|color|dimen|item)[^>]*name=\"([^\"]+)\"").findAll(f.readText()).forEach { defined += it.groupValues[2] }
        }
        val mine = defined.filter { it.contains("clocks_w") }
        T.check("res.names-prefix", mine.isNotEmpty() && mine.all { it.startsWith("clocks_wg_") || it.startsWith("ic_clocks_wg_") }) {
            mine.filterNot { it.startsWith("clocks_wg_") || it.startsWith("ic_clocks_wg_") }.toString()
        }
        T.check("res.no-clocks_w_-definitions", defined.none { it.startsWith("clocks_w_") || it.startsWith("ic_clocks_w_") })

        // --- provider XML
        for (k in listOf("timer", "sw", "world")) {
            val f = File(res, "xml/clocks_wg_${k}_info.xml")
            val x = if (f.isFile) f.readText() else ""
            T.check("res.info.$k", x.contains("android:updatePeriodMillis=\"0\"") &&
                x.contains("android:previewLayout=\"@layout/clocks_wg_${k}_preview\"") &&
                x.contains("android:previewImage=\"@drawable/clocks_wg_preview_$k\"") &&
                x.contains("android:configure=\"com.lulabs.wakelu.clocks.widget.ClocksWidgetConfigActivity\"") &&
                x.contains("android:initialLayout=\"@layout/clocks_wg_root\"") &&
                x.contains("configuration_optional") && x.contains("android:description=\"@string/")) { "$f" }
            T.check("res.info.$k.preview-files", File(res, "layout/clocks_wg_${k}_preview.xml").isFile &&
                File(res, "drawable/clocks_wg_preview_$k.xml").isFile)
        }

        // --- touch targets: every clickable box is 48 x 48 dp or larger (disc buttons, header "+", chips 48 dp tall)
        fun size(file: String, id: String): Pair<String, String> {
            val x = File(res, "layout/$file.xml").readText()
            val tag = Regex("<[A-Za-z]+[^>]*android:id=\"@\\+id/$id\"[^>]*>", RegexOption.DOT_MATCHES_ALL).find(x)?.value ?: ""
            val w = Regex("android:layout_width=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: "?"
            val h = Regex("android:layout_height=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: "?"
            return w to h
        }
        T.eq("res.touch.disc", size("clocks_wg_disc", "clocks_wg_disc_box"), "48dp" to "48dp")
        T.eq("res.touch.header-plus", size("clocks_wg_header", "clocks_wg_head_plus"), "48dp" to "48dp")
        T.eq("res.touch.chip-height", size("clocks_wg_chip", "clocks_wg_chip").second, "48dp")

        // --- manifest: lane W adds no permission (and never INTERNET). Phase B (pb-i1): the 0.3 base already carries
        // Wakelu Link's INTERNET, so the check reads lane W's own merged block (apply_04's wakelu-0.4:w markers).
        val mf = File(root, "app/src/main/AndroidManifest.xml")
        val m = if (mf.isFile) mf.readText() else ""
        val wBlock = m.substringAfter("<!-- wakelu-0.4:w:app begin -->", "").substringBefore("<!-- wakelu-0.4:w:app end -->", "")
        T.check("manifest.no-internet", m.isNotEmpty() && wBlock.contains("clocks.widget.") && !wBlock.contains("INTERNET") &&
            !wBlock.contains("uses-permission") && !m.contains("wakelu-0.4:w:perms")) { "w block ${wBlock.length} chars" }
        T.check("manifest.providers", listOf("TimerWidgetProvider", "StopwatchWidgetProvider", "WorldClockWidgetProvider",
            "ClocksWidgetActionReceiver", "ClocksWidgetSystemReceiver", "ClocksWidgetConfigActivity").all { m.contains("clocks.widget.$it") })
    }
}
