package com.lulabs.wakelu.clocks.world

/*
 * Wakelu 0.4 "Clocks", lane E2: small built-in search extras. PURE DATA.
 *  - rankForZone: prominence of ICU exemplar cities (capitals + world cities; same 0-100 scale as CuratedCities.rank);
 *    unlisted zones rank 0 (still searchable, sorted after).
 *  - aliasesFor: extra search names for exemplar cities — mainland / Hong Kong Chinese names that are different words
 *    from the Taiwan name (悉尼 / 雪梨, 迪拜 / 杜拜 …; same-word simplified forms are handled by CityFold), former
 *    names (Bombay is curated; Calcutta, Saigon, Kiev …) and the usual time-zone abbreviations (PST, EST, JST …).
 *  - countryAliases: other names for countries ("USA", "UK", 韓國, 義大利 / 意大利 …).
 * Every zone-keyed table is expanded to BOTH the tzdb id and the CLDR canonical id ICU reports on Android (CLDR keeps
 * old ids stable: Asia/Calcutta, Asia/Saigon, Europe/Kiev …), so lookups work on either.
 */
object CityExtras {
    /** tzdb id -> CLDR canonical id where they differ (ICU on Android reports the CLDR one). */
    val CLDR_TWINS: Map<String, String> = mapOf(
        "Asia/Kolkata" to "Asia/Calcutta",
        "Asia/Ho_Chi_Minh" to "Asia/Saigon",
        "Asia/Kathmandu" to "Asia/Katmandu",
        "Asia/Yangon" to "Asia/Rangoon",
        "Europe/Kyiv" to "Europe/Kiev",
        "America/Nuuk" to "America/Godthab",
        "America/Argentina/Buenos_Aires" to "America/Buenos_Aires",
        "America/Argentina/Cordoba" to "America/Cordoba",
        "America/Argentina/Mendoza" to "America/Mendoza",
        "America/Indiana/Indianapolis" to "America/Indianapolis",
        "America/Kentucky/Louisville" to "America/Louisville",
        "Pacific/Kanton" to "Pacific/Enderbury",
        "Atlantic/Faroe" to "Atlantic/Faeroe",
        "Africa/Asmara" to "Africa/Asmera",
        "Pacific/Chuuk" to "Pacific/Truk",
        "Pacific/Pohnpei" to "Pacific/Ponape",
        "America/Atikokan" to "America/Coral_Harbour",
    )

    private fun <V> expand(m: Map<String, V>): Map<String, V> {
        val out = HashMap<String, V>(m.size * 2)
        out.putAll(m)
        for ((k, v) in m) CLDR_TWINS[k]?.let { if (!out.containsKey(it)) out[it] = v }
        return out
    }

    private val RANKS: Map<String, Int> = expand(mapOf(
        // East Asia
        "Asia/Tokyo" to 99, "Asia/Taipei" to 96, "Asia/Hong_Kong" to 95, "Asia/Seoul" to 93, "Asia/Shanghai" to 92,
        "Asia/Macau" to 78, "Asia/Ulaanbaatar" to 58, "Asia/Pyongyang" to 50,
        // Southeast / South Asia
        "Asia/Singapore" to 94, "Asia/Bangkok" to 88, "Asia/Kuala_Lumpur" to 82, "Asia/Jakarta" to 80, "Asia/Manila" to 80,
        "Asia/Ho_Chi_Minh" to 80, "Asia/Kolkata" to 80, "Asia/Karachi" to 70, "Asia/Dhaka" to 70, "Asia/Kathmandu" to 64,
        "Asia/Colombo" to 64, "Asia/Yangon" to 62, "Asia/Phnom_Penh" to 60, "Asia/Vientiane" to 52, "Indian/Maldives" to 58,
        // Middle East / Central Asia
        "Asia/Dubai" to 90, "Asia/Riyadh" to 74, "Asia/Jerusalem" to 72, "Asia/Tehran" to 70, "Asia/Qatar" to 64,
        "Asia/Kuwait" to 60, "Asia/Baghdad" to 60, "Asia/Beirut" to 62, "Asia/Amman" to 60, "Asia/Muscat" to 58,
        "Asia/Bahrain" to 56, "Asia/Almaty" to 62, "Asia/Tashkent" to 60, "Asia/Tbilisi" to 56, "Asia/Baku" to 56,
        "Asia/Yerevan" to 54, "Asia/Kabul" to 54,
        // Russia
        "Europe/Moscow" to 86, "Asia/Vladivostok" to 58, "Asia/Novosibirsk" to 54, "Asia/Yekaterinburg" to 54,
        // Europe
        "Europe/London" to 99, "Europe/Paris" to 97, "Europe/Berlin" to 88, "Europe/Madrid" to 85, "Europe/Rome" to 85,
        "Europe/Amsterdam" to 84, "Europe/Istanbul" to 84, "Europe/Zurich" to 80, "Europe/Vienna" to 80,
        "Europe/Prague" to 78, "Europe/Brussels" to 78, "Europe/Dublin" to 78, "Europe/Lisbon" to 78,
        "Europe/Stockholm" to 78, "Europe/Copenhagen" to 76, "Europe/Athens" to 76, "Europe/Oslo" to 74,
        "Europe/Helsinki" to 74, "Europe/Warsaw" to 74, "Europe/Budapest" to 74, "Europe/Kyiv" to 72,
        "Atlantic/Reykjavik" to 66, "Europe/Bucharest" to 64, "Europe/Monaco" to 60, "Europe/Luxembourg" to 60,
        "Europe/Sofia" to 60, "Europe/Belgrade" to 60, "Europe/Zagreb" to 58, "Europe/Minsk" to 58, "Europe/Riga" to 58,
        "Europe/Vilnius" to 58, "Europe/Tallinn" to 58,
        // North America
        "America/New_York" to 99, "America/Los_Angeles" to 96, "America/Chicago" to 88, "America/Toronto" to 88,
        "America/Vancouver" to 85, "America/Mexico_City" to 84, "Pacific/Honolulu" to 80, "America/Denver" to 75,
        "America/Phoenix" to 72, "America/Detroit" to 70, "America/Cancun" to 68, "America/Anchorage" to 65,
        "America/Edmonton" to 66, "America/Winnipeg" to 64, "America/Halifax" to 64, "America/Monterrey" to 64,
        "America/Tijuana" to 62, "America/Puerto_Rico" to 62, "America/St_Johns" to 58, "America/Havana" to 66,
        "America/Panama" to 62, "America/Costa_Rica" to 60, "America/Jamaica" to 56, "America/Nassau" to 56,
        "America/Guatemala" to 56, "America/Regina" to 54, "America/Boise" to 52,
        // South America
        "America/Sao_Paulo" to 84, "America/Argentina/Buenos_Aires" to 80, "America/Santiago" to 74, "America/Lima" to 72,
        "America/Bogota" to 72, "America/Caracas" to 66, "America/Montevideo" to 62, "America/La_Paz" to 56,
        "America/Asuncion" to 54, "America/Guayaquil" to 52,
        // Oceania
        "Australia/Sydney" to 93, "Australia/Melbourne" to 85, "Pacific/Auckland" to 80, "Australia/Brisbane" to 78,
        "Australia/Perth" to 78, "Australia/Adelaide" to 72, "Australia/Darwin" to 62, "Australia/Hobart" to 60,
        "Pacific/Guam" to 60, "Pacific/Fiji" to 58, "Pacific/Tahiti" to 56,
        // Africa
        "Africa/Cairo" to 80, "Africa/Johannesburg" to 75, "Africa/Lagos" to 72, "Africa/Nairobi" to 70,
        "Africa/Casablanca" to 66, "Africa/Addis_Ababa" to 62, "Africa/Accra" to 60, "Africa/Algiers" to 58,
        "Africa/Tunis" to 58, "Africa/Dakar" to 56, "Indian/Mauritius" to 54,
    ))

    private val TZ_ALIASES: Map<String, List<String>> = expand(mapOf(
        "America/Los_Angeles" to listOf("LA", "L.A.", "PST", "PDT", "Pacific Time", "洛杉磯"),
        "America/New_York" to listOf("NYC", "New York City", "EST", "EDT", "Eastern Time", "紐約市"),
        "America/Chicago" to listOf("CST", "CDT", "Central Time"),
        "America/Denver" to listOf("MST", "MDT", "Mountain Time"),
        "America/Anchorage" to listOf("AKST", "安克雷奇", "安克拉治"),
        "Pacific/Honolulu" to listOf("Hawaii", "HST", "夏威夷"),
        "Europe/London" to listOf("BST", "GMT", "倫敦"),
        "Europe/Paris" to listOf("CET", "CEST"),
        "Europe/Berlin" to listOf("CET", "CEST"),
        "Europe/Moscow" to listOf("MSK"),
        "Asia/Tokyo" to listOf("JST", "東京"),
        "Asia/Seoul" to listOf("KST", "漢城", "首爾"),
        "Asia/Hong_Kong" to listOf("HK", "HKT", "香港"),
        "Asia/Singapore" to listOf("SGT", "新加坡"),
        "Asia/Taipei" to listOf("Taipei City", "台北", "台北市"),
        "Asia/Shanghai" to listOf("上海"),
        "Asia/Macau" to listOf("Macao", "澳門"),
        "Asia/Kolkata" to listOf("IST", "Calcutta", "加爾各答"),
        "Asia/Ho_Chi_Minh" to listOf("Saigon", "Ho Chi Minh City", "西貢", "胡志明市"),
        "Asia/Yangon" to listOf("Rangoon", "仰光"),
        "Asia/Kathmandu" to listOf("Katmandu", "加德滿都"),
        "Europe/Kyiv" to listOf("Kiev", "基輔"),
        "America/Nuuk" to listOf("Godthab"),
        "Asia/Kuala_Lumpur" to listOf("KL", "吉隆坡"),
        "Asia/Bangkok" to listOf("ICT", "曼谷"),
        "Asia/Jakarta" to listOf("WIB", "雅加達"),
        "Asia/Manila" to listOf("PHT", "馬尼拉"),
        "Australia/Sydney" to listOf("AEST", "AEDT", "悉尼", "雪梨"),
        "Australia/Perth" to listOf("珀斯", "伯斯"),
        "Australia/Brisbane" to listOf("布里斯班", "布里斯本", "布利斯班"),
        "Australia/Adelaide" to listOf("阿德萊德", "阿得雷德"),
        "Pacific/Auckland" to listOf("NZST", "NZDT", "奧克蘭"),
        "Asia/Dubai" to listOf("迪拜", "杜拜"),
        "Europe/Istanbul" to listOf("伊斯坦布爾", "伊斯坦堡"),
        "Africa/Nairobi" to listOf("內羅畢", "奈洛比"),
        "Asia/Colombo" to listOf("科倫坡", "可倫坡"),
        "Asia/Karachi" to listOf("卡拉奇", "喀拉蚩"),
        "America/Santiago" to listOf("聖地亞哥", "聖地牙哥"),
        "America/Mexico_City" to listOf("墨西哥城", "墨西哥市"),
        "Asia/Vladivostok" to listOf("符拉迪沃斯托克", "海參崴"),
        "Africa/Johannesburg" to listOf("Joburg", "約翰內斯堡", "約翰尼斯堡"),
        "Atlantic/Reykjavik" to listOf("雷克雅未克", "雷克雅維克"),
        "Asia/Riyadh" to listOf("利雅得", "利雅德"),
        "Asia/Almaty" to listOf("Alma-Ata", "阿拉木圖"),
        "America/Sao_Paulo" to listOf("São Paulo", "聖保羅"),
        "America/Argentina/Buenos_Aires" to listOf("布宜諾斯艾利斯"),
        "Europe/Prague" to listOf("Praha", "布拉格"),
        "Europe/Rome" to listOf("Roma", "羅馬"),
        "Europe/Vienna" to listOf("Wien", "維也納"),
        "Europe/Zurich" to listOf("Zürich", "蘇黎世"),
        "Europe/Lisbon" to listOf("Lisboa", "里斯本"),
        "Europe/Warsaw" to listOf("Warszawa", "華沙"),
        "Europe/Brussels" to listOf("Bruxelles", "Brussel", "布魯塞爾"),
        "Europe/Copenhagen" to listOf("København", "哥本哈根"),
        "Europe/Athens" to listOf("Athina", "雅典"),
        "America/Vancouver" to listOf("溫哥華"),
        "America/Toronto" to listOf("多倫多"),
    ))

    private val COUNTRY_ALIASES: Map<String, List<String>> = mapOf(
        "US" to listOf("USA", "U.S.", "U.S.A.", "America", "United States of America", "美國"),
        "GB" to listOf("UK", "U.K.", "Britain", "Great Britain", "England", "Scotland", "Wales", "Northern Ireland", "英國"),
        "KR" to listOf("Korea", "South Korea", "韓國", "南韓"),
        "KP" to listOf("North Korea", "北韓", "朝鮮"),
        "AE" to listOf("UAE", "Emirates", "阿聯", "阿聯酋", "阿拉伯聯合大公國"),
        "NL" to listOf("Holland", "Netherlands", "荷蘭"),
        "CZ" to listOf("Czech Republic", "Czechia", "捷克"),
        "RU" to listOf("Russia", "俄羅斯", "俄國"),
        "TW" to listOf("Taiwan", "ROC", "台灣", "中華民國"),
        "CN" to listOf("China", "PRC", "Mainland China", "中國", "中國大陸", "大陸"),
        "HK" to listOf("Hong Kong", "香港"),
        "MO" to listOf("Macau", "Macao", "澳門"),
        "VN" to listOf("Vietnam", "Viet Nam", "越南"),
        "DE" to listOf("Germany", "Deutschland", "德國"),
        "CH" to listOf("Switzerland", "Schweiz", "Suisse", "瑞士"),
        "ES" to listOf("Spain", "España", "西班牙"),
        "IT" to listOf("Italy", "Italia", "義大利", "意大利"),
        "FR" to listOf("France", "法國"),
        "JP" to listOf("Japan", "Nippon", "日本"),
        "IN" to listOf("India", "印度"),
        "AU" to listOf("Australia", "澳洲", "澳大利亞"),
        "NZ" to listOf("New Zealand", "紐西蘭", "新西蘭"),
        "SA" to listOf("Saudi Arabia", "Saudi", "沙烏地阿拉伯", "沙特", "沙特阿拉伯"),
        "QA" to listOf("Qatar", "卡達", "卡塔爾"),
        "ID" to listOf("Indonesia", "印尼", "印度尼西亞"),
        "MY" to listOf("Malaysia", "馬來西亞"),
        "PH" to listOf("Philippines", "菲律賓"),
        "TH" to listOf("Thailand", "泰國"),
        "SG" to listOf("Singapore", "新加坡"),
        "KE" to listOf("Kenya", "肯亞", "肯尼亞"),
        "NG" to listOf("Nigeria", "奈及利亞", "尼日利亞"),
        "LA" to listOf("Laos", "寮國", "老撾"),
        "CY" to listOf("Cyprus", "賽普勒斯", "塞浦路斯"),
        "TR" to listOf("Turkey", "Türkiye", "土耳其"),
        "MX" to listOf("Mexico", "México", "墨西哥"),
        "BR" to listOf("Brazil", "Brasil", "巴西"),
        "CA" to listOf("Canada", "加拿大"),
    )

    /**
     * P2-N5: English labels ICU spells without the city's own accents (ICU 74 / CLDR 44 gives "Sao Paulo"). Only used
     * when ICU's name folds to the same words, so a localized or renamed exemplar is never replaced.
     */
    private val EN_NAMES: Map<String, String> = mapOf("America/Sao_Paulo" to "São Paulo")

    /** The English label for the exemplar of [zoneId], given ICU's [icu] name (P2-N5). */
    fun enName(zoneId: String, icu: String): String =
        EN_NAMES[zoneId]?.takeIf { it != icu && CityFold.fold(it) == CityFold.fold(icu) } ?: icu

    /** Prominence of the exemplar city of [zoneId] (tzdb or CLDR id), 0 when not listed. */
    fun rankForZone(zoneId: String): Int = RANKS[zoneId] ?: 0

    /** Extra search names for [e]: exemplar aliases by zone (tz entries) or the curated row's aliases. */
    fun aliasesFor(e: CityEntry): List<String> = when {
        e.isTz -> TZ_ALIASES[e.zoneId] ?: emptyList()
        e.isCurated -> CuratedCities.aliases(e.key)
        else -> emptyList()
    }

    /** Other names for the country [countryCode] (ISO alpha-2), searched like country names. */
    fun countryAliases(countryCode: String): List<String> = COUNTRY_ALIASES[countryCode] ?: emptyList()

    /** The zone ids that have a rank (tzdb + CLDR forms), for tests. */
    val rankedZoneIds: Set<String> get() = RANKS.keys

    /** The zone ids that have exemplar aliases (tzdb + CLDR forms), for tests. */
    val aliasedZoneIds: Set<String> get() = TZ_ALIASES.keys
}
