package com.lulabs.wakelu.clocks.world

import java.util.Locale

/*
 * Wakelu 0.4 "Clocks", lane E2: the curated extra-city table (DECISIONS D-W1). PURE DATA + a converter to CityEntry.
 *
 * Big cities that are NOT tz exemplar cities (ICU only names one city per canonical tz location: "Los Angeles", not
 * "San Diego"), with an English name, a natural Taiwan Traditional Chinese name, the ISO country code, the zone and a
 * prominence rank on the same 0-100 scale as CityExtras.rankForZone. Keys "c:<slug>" are stable forever (backups):
 * never rename or reuse a slug; to retire a city keep its row.
 *
 * Verified by the JVM tests (test/jvm/clocks_world/CuratedCases.kt): every zone id exists in tzdb; slugs unique and
 * [a-z0-9-]+; no English name equals the exemplar name of any tzdb id (last path segment, "_" -> space, folded) except
 * the documented link-only names (Montreal, Tel Aviv, Chongqing, Harbin, Canberra: tzdb backward links to a
 * same-country zone with identical rules, which CLDR treats as aliases, not canonical locations — on an older Android
 * where Montreal is still canonical the index hides the duplicate); zh names contain no simplified-only characters;
 * country codes are ISO 3166 codes and match the zone's country.
 * UTC (slug "utc") is a special non-city row so "UTC" can be added as a clock.
 */

/** One curated city row (see the file header). [aliases] are extra search names (other spellings, mainland names). */
class CuratedCity(
    val slug: String,
    val zoneId: String,
    val countryCode: String,
    val rank: Int,
    val en: String,
    val zh: String,
    val aliases: List<String>,
) {
    val key: String get() = CityEntry.curatedKey(slug)
}

/** The curated extra-city table. */
object CuratedCities {
    private fun c(slug: String, zone: String, cc: String, rank: Int, en: String, zh: String, vararg aliases: String) =
        CuratedCity(slug, zone, cc, rank, en, zh, aliases.toList())

    private const val LA = "America/Los_Angeles"
    private const val CHI = "America/Chicago"
    private const val NYC = "America/New_York"
    private const val TOR = "America/Toronto"
    private const val SHA = "Asia/Shanghai"
    private const val TPE = "Asia/Taipei"
    private const val TYO = "Asia/Tokyo"
    private const val KOL = "Asia/Kolkata"

    /** Slug of the special UTC row. */
    const val UTC_SLUG = "utc"

    /** Every curated row, including the special UTC row ([UTC_SLUG]). */
    val ALL: List<CuratedCity> = listOf(
        // United States
        c("seattle", LA, "US", 88, "Seattle", "西雅圖"),
        c("san-francisco", LA, "US", 90, "San Francisco", "舊金山", "SF", "San Fran", "三藩市"),
        c("san-diego", LA, "US", 78, "San Diego", "聖地牙哥"),
        c("san-jose", LA, "US", 76, "San Jose", "聖荷西", "Silicon Valley", "矽谷", "聖何塞"),
        c("portland", LA, "US", 72, "Portland", "波特蘭"),
        c("sacramento", LA, "US", 62, "Sacramento", "沙加緬度", "薩克拉門托"),
        c("las-vegas", LA, "US", 82, "Las Vegas", "拉斯維加斯", "Vegas"),
        c("albuquerque", "America/Denver", "US", 58, "Albuquerque", "阿布奎基"),
        c("salt-lake-city", "America/Denver", "US", 68, "Salt Lake City", "鹽湖城"),
        c("dallas", CHI, "US", 78, "Dallas", "達拉斯"),
        c("houston", CHI, "US", 80, "Houston", "休士頓", "休斯敦"),
        c("austin", CHI, "US", 74, "Austin", "奧斯汀"),
        c("san-antonio", CHI, "US", 64, "San Antonio", "聖安東尼奧"),
        c("minneapolis", CHI, "US", 66, "Minneapolis", "明尼亞波利斯", "明尼阿波利斯"),
        c("new-orleans", CHI, "US", 70, "New Orleans", "紐奧良", "新奧爾良"),
        c("nashville", CHI, "US", 66, "Nashville", "納許維爾", "納什維爾"),
        c("st-louis", CHI, "US", 62, "St. Louis", "聖路易斯", "Saint Louis", "聖路易"),
        c("washington-dc", NYC, "US", 88, "Washington, D.C.", "華盛頓特區", "Washington", "Washington DC", "DC", "華盛頓"),
        c("boston", NYC, "US", 84, "Boston", "波士頓"),
        c("philadelphia", NYC, "US", 76, "Philadelphia", "費城", "Philly"),
        c("pittsburgh", NYC, "US", 64, "Pittsburgh", "匹茲堡"),
        c("baltimore", NYC, "US", 62, "Baltimore", "巴爾的摩"),
        c("atlanta", NYC, "US", 78, "Atlanta", "亞特蘭大"),
        c("miami", NYC, "US", 82, "Miami", "邁阿密"),
        c("orlando", NYC, "US", 74, "Orlando", "奧蘭多"),
        // Canada, Mexico
        c("ottawa", TOR, "CA", 74, "Ottawa", "渥太華"),
        c("montreal", TOR, "CA", 80, "Montreal", "蒙特婁", "Montréal", "蒙特利爾"),
        c("quebec-city", TOR, "CA", 64, "Quebec City", "魁北克市", "Québec", "Quebec"),
        c("calgary", "America/Edmonton", "CA", 70, "Calgary", "卡加利", "卡爾加里"),
        c("guadalajara", "America/Mexico_City", "MX", 64, "Guadalajara", "瓜達拉哈拉"),
        // South America
        c("rio-de-janeiro", "America/Sao_Paulo", "BR", 82, "Rio de Janeiro", "里約熱內盧", "Rio", "里約"),
        c("brasilia", "America/Sao_Paulo", "BR", 66, "Brasília", "巴西利亞"),
        c("medellin", "America/Bogota", "CO", 62, "Medellín", "麥德林"),
        c("quito", "America/Guayaquil", "EC", 60, "Quito", "基多"),
        // Europe
        c("barcelona", "Europe/Madrid", "ES", 86, "Barcelona", "巴塞隆納", "巴塞羅那"),
        c("munich", "Europe/Berlin", "DE", 82, "Munich", "慕尼黑", "München"),
        c("frankfurt", "Europe/Berlin", "DE", 80, "Frankfurt", "法蘭克福"),
        c("hamburg", "Europe/Berlin", "DE", 72, "Hamburg", "漢堡"),
        c("milan", "Europe/Rome", "IT", 84, "Milan", "米蘭", "Milano"),
        c("venice", "Europe/Rome", "IT", 80, "Venice", "威尼斯", "Venezia"),
        c("florence", "Europe/Rome", "IT", 78, "Florence", "佛羅倫斯", "Firenze", "佛羅倫薩"),
        c("naples", "Europe/Rome", "IT", 68, "Naples", "拿坡里", "Napoli", "那不勒斯"),
        c("edinburgh", "Europe/London", "GB", 76, "Edinburgh", "愛丁堡"),
        c("manchester", "Europe/London", "GB", 74, "Manchester", "曼徹斯特"),
        c("geneva", "Europe/Zurich", "CH", 74, "Geneva", "日內瓦", "Genève", "Genf"),
        c("lyon", "Europe/Paris", "FR", 70, "Lyon", "里昂"),
        c("marseille", "Europe/Paris", "FR", 68, "Marseille", "馬賽"),
        c("nice", "Europe/Paris", "FR", 68, "Nice", "尼斯"),
        c("porto", "Europe/Lisbon", "PT", 70, "Porto", "波多", "波爾圖"),
        c("rotterdam", "Europe/Amsterdam", "NL", 64, "Rotterdam", "鹿特丹"),
        c("st-petersburg", "Europe/Moscow", "RU", 74, "St. Petersburg", "聖彼得堡", "Saint Petersburg"),
        c("krakow", "Europe/Warsaw", "PL", 64, "Kraków", "克拉科夫", "Cracow"),
        c("ankara", "Europe/Istanbul", "TR", 66, "Ankara", "安卡拉"),
        // Middle East
        c("abu-dhabi", "Asia/Dubai", "AE", 78, "Abu Dhabi", "阿布達比", "阿布扎比"),
        c("doha", "Asia/Qatar", "QA", 76, "Doha", "杜哈", "多哈"),
        c("tel-aviv", "Asia/Jerusalem", "IL", 74, "Tel Aviv", "特拉維夫", "Tel Aviv-Yafo"),
        c("mecca", "Asia/Riyadh", "SA", 66, "Mecca", "麥加", "Makkah"),
        c("jeddah", "Asia/Riyadh", "SA", 64, "Jeddah", "吉達", "Jidda"),
        // South Asia
        c("mumbai", KOL, "IN", 88, "Mumbai", "孟買", "Bombay"),
        c("new-delhi", KOL, "IN", 86, "New Delhi", "新德里", "Delhi", "德里"),
        c("bangalore", KOL, "IN", 80, "Bangalore", "班加羅爾", "Bengaluru"),
        c("chennai", KOL, "IN", 72, "Chennai", "清奈", "Madras", "金奈"),
        c("hyderabad", KOL, "IN", 72, "Hyderabad", "海得拉巴", "海德拉巴"),
        c("lahore", "Asia/Karachi", "PK", 66, "Lahore", "拉合爾"),
        c("islamabad", "Asia/Karachi", "PK", 64, "Islamabad", "伊斯蘭瑪巴德", "伊斯蘭堡"),
        // China
        c("beijing", SHA, "CN", 97, "Beijing", "北京", "Peking"),
        c("guangzhou", SHA, "CN", 86, "Guangzhou", "廣州", "Canton"),
        c("shenzhen", SHA, "CN", 86, "Shenzhen", "深圳"),
        c("chengdu", SHA, "CN", 80, "Chengdu", "成都"),
        c("chongqing", SHA, "CN", 78, "Chongqing", "重慶", "Chungking"),
        c("hangzhou", SHA, "CN", 78, "Hangzhou", "杭州"),
        c("wuhan", SHA, "CN", 74, "Wuhan", "武漢"),
        c("xian", SHA, "CN", 74, "Xi'an", "西安"),
        c("nanjing", SHA, "CN", 74, "Nanjing", "南京", "Nanking"),
        c("tianjin", SHA, "CN", 72, "Tianjin", "天津"),
        c("suzhou", SHA, "CN", 70, "Suzhou", "蘇州"),
        c("xiamen", SHA, "CN", 72, "Xiamen", "廈門", "Amoy"),
        c("qingdao", SHA, "CN", 70, "Qingdao", "青島", "Tsingtao"),
        c("harbin", SHA, "CN", 66, "Harbin", "哈爾濱"),
        c("kunming", SHA, "CN", 66, "Kunming", "昆明"),
        c("dalian", SHA, "CN", 64, "Dalian", "大連"),
        c("shenyang", SHA, "CN", 64, "Shenyang", "瀋陽"),
        // Taiwan
        c("kaohsiung", TPE, "TW", 88, "Kaohsiung", "高雄", "高雄市"),
        c("taichung", TPE, "TW", 86, "Taichung", "台中", "台中市"),
        c("tainan", TPE, "TW", 84, "Tainan", "台南", "台南市"),
        c("hsinchu", TPE, "TW", 82, "Hsinchu", "新竹"),
        c("new-taipei", TPE, "TW", 84, "New Taipei", "新北", "New Taipei City", "新北市"),
        c("taoyuan", TPE, "TW", 80, "Taoyuan", "桃園"),
        c("keelung", TPE, "TW", 72, "Keelung", "基隆", "Jilong"),
        c("chiayi", TPE, "TW", 70, "Chiayi", "嘉義"),
        c("hualien", TPE, "TW", 70, "Hualien", "花蓮"),
        c("yilan", TPE, "TW", 68, "Yilan", "宜蘭", "Ilan"),
        c("taitung", TPE, "TW", 66, "Taitung", "台東"),
        c("pingtung", TPE, "TW", 64, "Pingtung", "屏東"),
        // Japan
        c("osaka", TYO, "JP", 92, "Osaka", "大阪"),
        c("kyoto", TYO, "JP", 88, "Kyoto", "京都"),
        c("yokohama", TYO, "JP", 80, "Yokohama", "橫濱"),
        c("nagoya", TYO, "JP", 80, "Nagoya", "名古屋"),
        c("sapporo", TYO, "JP", 82, "Sapporo", "札幌"),
        c("fukuoka", TYO, "JP", 82, "Fukuoka", "福岡"),
        c("kobe", TYO, "JP", 76, "Kobe", "神戶"),
        c("hiroshima", TYO, "JP", 74, "Hiroshima", "廣島"),
        c("okinawa", TYO, "JP", 76, "Okinawa", "沖繩", "Naha", "那霸", "沖繩那霸"),
        // South Korea
        c("busan", "Asia/Seoul", "KR", 84, "Busan", "釜山", "Pusan"),
        c("incheon", "Asia/Seoul", "KR", 74, "Incheon", "仁川"),
        c("jeju", "Asia/Seoul", "KR", 74, "Jeju", "濟州", "Jeju Island", "濟州島", "Cheju"),
        // Southeast Asia
        c("phuket", "Asia/Bangkok", "TH", 76, "Phuket", "普吉島", "普吉"),
        c("chiang-mai", "Asia/Bangkok", "TH", 74, "Chiang Mai", "清邁"),
        c("hanoi", "Asia/Ho_Chi_Minh", "VN", 82, "Hanoi", "河內"),
        c("da-nang", "Asia/Ho_Chi_Minh", "VN", 72, "Da Nang", "峴港", "Danang"),
        c("bali", "Asia/Makassar", "ID", 82, "Bali", "峇里島", "Denpasar", "巴厘島", "登巴薩"),
        c("cebu", "Asia/Manila", "PH", 70, "Cebu", "宿霧"),
        c("penang", "Asia/Kuala_Lumpur", "MY", 68, "Penang", "檳城"),
        // Oceania
        c("canberra", "Australia/Sydney", "AU", 72, "Canberra", "坎培拉", "堪培拉"),
        c("gold-coast", "Australia/Brisbane", "AU", 70, "Gold Coast", "黃金海岸"),
        c("cairns", "Australia/Brisbane", "AU", 64, "Cairns", "凱恩斯"),
        c("wellington", "Pacific/Auckland", "NZ", 72, "Wellington", "威靈頓", "惠靈頓"),
        c("christchurch", "Pacific/Auckland", "NZ", 66, "Christchurch", "基督城"),
        c("queenstown", "Pacific/Auckland", "NZ", 66, "Queenstown", "皇后鎮"),
        // Africa
        c("cape-town", "Africa/Johannesburg", "ZA", 78, "Cape Town", "開普敦"),
        c("marrakesh", "Africa/Casablanca", "MA", 70, "Marrakesh", "馬拉喀什", "Marrakech"),
        c("abuja", "Africa/Lagos", "NG", 60, "Abuja", "阿布加"),
        c("alexandria", "Africa/Cairo", "EG", 64, "Alexandria", "亞歷山卓", "亞歷山大港"),
        // Special: not a city
        c(UTC_SLUG, "UTC", "", 40, "UTC", "世界協調時間", "Coordinated Universal Time", "協調世界時", "Universal Time"),
    )

    /** The real cities (every row except the special UTC row). */
    val CITIES: List<CuratedCity> get() = ALL.filter { it.slug != UTC_SLUG }

    private val BY_KEY: Map<String, CuratedCity> = ALL.associateBy { it.key }

    /** The curated row for a "c:" key, or null. */
    fun byKey(key: String): CuratedCity? = BY_KEY[key]

    /** Extra search names of a curated key (empty for unknown keys). */
    fun aliases(key: String): List<String> = BY_KEY[key]?.aliases ?: emptyList()

    /** java.util.Locale country display names: English and Traditional Chinese (Taiwan). */
    fun defaultCountryName(code: String, lang: String): String {
        if (code.isEmpty()) return ""
        val loc = if (lang == CityEntry.ZH) Locale.forLanguageTag("zh-Hant-TW") else Locale.ENGLISH
        // "und-XX" = region-only locale (avoids the deprecated Locale(String, String)); ill-formed codes give "".
        val n = Locale.forLanguageTag("und-$code").getDisplayCountry(loc)
        return if (n.isNullOrBlank() || n == code) "" else n
    }

    /**
     * The curated rows as catalogue entries. [countryName] (code, lang) supplies localized country names (Android:
     * ICU; default: java.util.Locale).
     */
    fun entries(countryName: (String, String) -> String = ::defaultCountryName): List<CityEntry> = ALL.map { r ->
        val country = HashMap<String, String>(2)
        if (r.countryCode.isNotEmpty()) {
            countryName(r.countryCode, CityEntry.EN).takeIf { it.isNotBlank() }?.let { country[CityEntry.EN] = it }
            countryName(r.countryCode, CityEntry.ZH).takeIf { it.isNotBlank() }?.let { country[CityEntry.ZH] = it }
        }
        CityEntry(
            key = r.key,
            zoneId = r.zoneId,
            names = mapOf(CityEntry.EN to listOf(r.en), CityEntry.ZH to listOf(r.zh)),
            country = country,
            countryCode = r.countryCode,
            rank = r.rank,
        )
    }
}
