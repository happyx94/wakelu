package com.lulabs.wakelu.test.link

import com.lulabs.wakelu.link.LinkCopy
import com.lulabs.wakelu.link.LinkStatusView
import java.io.File

/* EN / zh-TW string parity: same names, same placeholders, every name the code uses exists, aapt2-safe escaping,
 * Taiwan vocabulary (no Simplified forms). */
object StringsCases {
    data class S(val name: String, val translatable: Boolean, val value: String)

    private val RX = Regex("<string name=\"([a-z0-9_]+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private val PH = Regex("%(\\d+)\\$[sd]")

    fun parse(f: File): List<S> = RX.findAll(f.readText()).map { S(it.groupValues[1], !it.groupValues[2].contains("translatable=\"false\""), it.groupValues[3]) }.toList()

    /** Simplified-only characters that must never appear in zh-TW copy (their Traditional forms in brackets). */
    private const val SIMPLIFIED = "设钟闹关开删时络连应请过这个为们网动发现复选择显确认许绝销间点变权码复态无访启钥务们给让还" // 設鐘鬧關開刪時絡連應請過這個為們網動發現復選擇顯確認許絕銷間點變權碼復態無訪啟鑰務們給讓還

    fun run(root: File) {
        T.group = "strings"
        val en = parse(File(root, "res/values/strings_link.xml"))
        val zh = parse(File(root, "res/values-zh-rTW/strings_link.xml"))
        T.check("strings.en-parsed", en.size >= 100) { "${en.size}" }
        val enMap = en.associateBy { it.name }; val zhMap = zh.associateBy { it.name }
        T.check("strings.en-unique", enMap.size == en.size)
        T.check("strings.zh-unique", zhMap.size == zh.size)
        val needZh = en.filter { it.translatable }.map { it.name }.toSet()
        T.eq("strings.zh-missing", (needZh - zhMap.keys).sorted(), emptyList<String>())
        T.eq("strings.zh-extra", (zhMap.keys - enMap.keys).sorted(), emptyList<String>())
        val phBad = needZh.filter { n -> zhMap[n]?.let { z -> PH.findAll(z.value).map { it.value }.toSet() != PH.findAll(enMap.getValue(n).value).map { it.value }.toSet() } ?: false }
        T.eq("strings.placeholders-match", phBad, emptyList<String>())
        T.eq("strings.copy-keys-exist", LinkCopy.allKeys().filter { it !in enMap }, emptyList<String>())
        val ref = File(root, "res/referenced.txt").takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
        T.check("strings.referenced-list", ref.size >= 60) { "${ref.size}" }
        T.eq("strings.referenced-exist", ref.filter { it !in enMap }, emptyList<String>())
        // aapt2: an apostrophe must be escaped; a bare % must be part of a placeholder
        val badApos = (en + zh).filter { s -> Regex("(?<!\\\\)'").containsMatchIn(s.value) }.map { it.name }
        T.eq("strings.apostrophes-escaped", badApos, emptyList<String>())
        val badPct = (en + zh).filter { s -> s.value.replace(PH, "").contains('%') }.map { it.name }
        T.eq("strings.percent-only-placeholders", badPct, emptyList<String>())
        val multiPh = (en + zh).filter { s -> Regex("%[sd]").containsMatchIn(s.value) }.map { it.name }
        T.eq("strings.positional-placeholders", multiPh, emptyList<String>())
        val simp = zh.filter { s -> s.value.any { it in SIMPLIFIED } }.map { "${it.name}:${it.value.filter { c -> c in SIMPLIFIED }}" }
        T.eq("strings.zh-traditional-only", simp, emptyList<String>())
        T.check("strings.zh-days-off-term", zh.filter { it.name.contains("daysoff") }.all { it.value.contains("休假日") })
        T.check("strings.access-status-copy", enMap["link_status_access"]?.value == "Can\\'t reach Wakelu Link — check for an app update")
        T.check("strings.no-owner-name", (en + zh).none { it.value.contains("@") || it.value.contains("made by", true) })
        T.check("strings.no-host-name", (en + zh).none { it.value.contains("main-server") || it.value.contains("example.com") })
        T.check("strings.undo-allow-deny-zh", zhMap["link_undo"]?.value == "復原" && zhMap["link_allow"]?.value == "允許" && zhMap["link_deny"]?.value == "拒絕")
        T.check("strings.settings-row-zh", zhMap["link_settings_row"]?.value == "代理程式存取（晨曦 Link）")
        // ---- L5 (Nov 9, 2026)
        T.eq("strings.no-aide", (en + zh).filter { it.value.contains("aide", true) }.map { it.name }, emptyList<String>())
        // zh-TW: the app is 晨曦時鐘 (= app_name) and, since 1.0 FXU S2 (UX_10), the feature is 「晨曦 Link」: no "Wakelu" at all
        T.eq("strings.zh-app-name", zh.filter { s -> s.value.contains("Wakelu") }.map { it.name }, emptyList<String>())
        val appNameKeys = listOf("link_status_off", "link_status_offline", "link_status_unavailable", "link_status_rate", "link_status_error",
            "link_status_connected_push_off", "link_push_off", "link_internet_body", "link_off_msg", "link_on_msg", "link_google_body",
            "link_clip_label", "link_key_done_msg")
        T.eq("strings.zh-app-name-used", appNameKeys.filter { zhMap[it]?.value?.contains("晨曦時鐘") != true }, emptyList<String>())
        // L6 (v1.5 F12): offline holders yield, so the copy says what still blocks (a phone with Link ON) and the way out
        T.check("strings.device-exists", enMap["link_status_device_exists"]?.value == "Wakelu Link is still on for another phone. Turn Link off on that phone, then try again. If you no longer have that phone, ask whoever runs your Link server to free it." &&
            zhMap["link_status_device_exists"]?.value == "另一支手機的晨曦 Link 仍在使用中。請先在那支手機關閉 Link，再試一次。如果那支手機已不在你手上，請管理 Link 伺服器的人先將它釋放。")
        T.check("strings.guard-body", enMap["link_guard_body"]?.value == "An agent can\\'t turn off, skip, pause or delete an alarm you made, change its time, days or sound, make it ring less, or add days off unless you tap Allow. Every change an agent makes shows a notification (when many pile up, one “More agent activity” notification stands in for the older ones); you can undo most of them there or in Agent activity." &&
            zhMap["link_guard_body"]?.value == "除非你點選「允許」，代理程式無法關閉、略過、暫停、刪除你建立的鬧鐘、變更它的時間、星期或鈴聲、讓它少響，或新增休假日。代理程式做的每項變更都會顯示通知（通知太多時，會由一則「更多代理程式動態」通知代替較舊的通知）；大多數變更都可以在通知或「代理程式活動」中「復原」。")   // FX2 (UX R4-3); 1.0 FXC: the FX2 notification budget is named (DX1 docs item)
        val reqEn = enMap["link_ch_requests_desc"]?.value ?: ""; val reqZh = zhMap["link_ch_requests_desc"]?.value ?: ""
        T.check("strings.requests-desc-guards", listOf("turn", "skip", "pause", "delete", "time, days or sound", "ring less", "days off").all { reqEn.contains(it) } &&
            listOf("關閉", "略過", "暫停", "刪除", "時間、星期或鈴聲", "少響", "休假日").all { reqZh.contains(it) }) { "$reqEn / $reqZh" }
        // PROTOCOL v1.4.1 §7: everything that leaves the phone, and what never does
        val shEn = enMap["link_shares_body"]?.value ?: ""; val shZh = zhMap["link_shares_body"]?.value ?: ""
        val enTerms = listOf("time", "label", "days", "own settings", "days off", "note", "group", "no names", "next ring times", "time zone",
            "changes", "Undo", "Allow", "Deny", "requests waiting", "app version", "push token", "Google", "never", "settings", "contacts", "location",
            // L6 (UX U1-6): who made / last changed, the custom-sound rule, no model or hardware IDs
            "who made each alarm", "changed it last", "\\\"custom\\\"", "model", "hardware IDs")
        val zhTerms = listOf("時間", "標籤", "星期", "自己的設定", "休假日", "備註", "群組", "不含名稱", "下次響鈴時間", "時區",
            "變更", "復原", "允許", "拒絕", "等待你確認的要求", "應用程式版本", "推播權杖", "Google", "絕不", "設定", "聯絡人", "位置",
            "誰建立", "誰最後修改", "「custom」", "型號", "硬體識別碼")   // FX2 (UX R4-18): the wire value, as in EN
        T.eq("strings.shares-body-en", enTerms.filter { !shEn.contains(it) }, emptyList<String>())
        T.eq("strings.shares-body-zh", zhTerms.filter { !shZh.contains(it) }, emptyList<String>())
        val onEn = enMap["link_on_msg"]?.value ?: ""; val onZh = zhMap["link_on_msg"]?.value ?: ""
        T.eq("strings.on-msg-lists-data", listOf("next ring times", "days off", "group", "time zone", "app version", "push token").filter { !onEn.contains(it) } +
            listOf("下次響鈴時間", "休假日", "群組", "時區", "應用程式版本", "推播權杖").filter { !onZh.contains(it) }, emptyList<String>())
        // L6 (Nov 9, 2026): status-line names (F11 / U1-3 off twins), activity + notification + section copy
        T.eq("strings.l6-status-view-keys", LinkStatusView.KEYS.filter { it !in enMap || it !in zhMap }, emptyList<String>())
        T.check("strings.l6-st-zh", zhMap["link_st_undone"]?.value == "你已復原" && zhMap["link_st_allowed"]?.value == "你已允許" &&
            enMap["link_st_undone"]?.value == "You undid it" && enMap["link_st_allowed"]?.value == "You allowed it")
        T.check("strings.l6-review", enMap["link_review"]?.value == "Review" && zhMap["link_review"]?.value == "查看" &&
            enMap["link_more_review"]?.value == "+%1\$d more — open to review" && zhMap["link_more_review"]?.value == "還有 %1\$d 項，請開啟查看")
        T.check("strings.l6-rules", enMap["link_sec_rules"]?.value == "Rules for agents" && zhMap["link_sec_rules"]?.value == "代理程式的規則")
        T.check("strings.l6-off-twins", enMap["link_status_error_off"]?.value?.contains("Link is off") == true && enMap["link_status_auth_off"]?.value?.contains("Link is off") == true &&
            zhMap["link_status_error_off"]?.value?.contains("已關閉 Link") == true && zhMap["link_status_auth_off"]?.value?.contains("已關閉 Link") == true)
        // L6 (UX U1-1): the turn-on dialog also names who made / changed each alarm, the guard and the notifications
        T.eq("strings.on-msg-l6", listOf("who made it", "who changed it last", "unless you tap Allow", "shows a notification", "only while Link is on").filter { !onEn.contains(it) } +
            listOf("誰建立", "誰最後修改", "除非你點選「允許」", "顯示通知", "只有在 Link 開啟時").filter { !onZh.contains(it) }, emptyList<String>())
    }
}
