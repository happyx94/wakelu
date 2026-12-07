package com.lulabs.wakelu.test.clocks.world

/*
 * Test-only fixtures (never shipped in the app):
 *  - ZONE_TAB: IANA tzdata 2026e zone.tab (public domain), "CC<TAB>zone" per line, from the VM's
 *    /usr/share/zoneinfo/zone.tab ("# version 2026e" in tzdata.zi) — 418 country/zone rows.
 *  - ICU74: ICU4C 74.2 / CLDR 44.1 exemplar city names for the 418 CANONICAL_LOCATION zones, "cldrId<TAB>en<TAB>zh_Hant_TW"
 *    per line, dumped by lane R (RESEARCH.md Q7, pattern "VVV"). Android 14/15
 *    ship ICU 72/75, so this is a close stand-in for what CityCatalog sees on the phone.
 */
object Fixtures {
    const val ZONE_TAB = """AD	Europe/Andorra
AE	Asia/Dubai
AF	Asia/Kabul
AG	America/Antigua
AI	America/Anguilla
AL	Europe/Tirane
AM	Asia/Yerevan
AO	Africa/Luanda
AQ	Antarctica/McMurdo
AQ	Antarctica/Casey
AQ	Antarctica/Davis
AQ	Antarctica/DumontDUrville
AQ	Antarctica/Mawson
AQ	Antarctica/Palmer
AQ	Antarctica/Rothera
AQ	Antarctica/Syowa
AQ	Antarctica/Troll
AQ	Antarctica/Vostok
AR	America/Argentina/Buenos_Aires
AR	America/Argentina/Cordoba
AR	America/Argentina/Salta
AR	America/Argentina/Jujuy
AR	America/Argentina/Tucuman
AR	America/Argentina/Catamarca
AR	America/Argentina/La_Rioja
AR	America/Argentina/San_Juan
AR	America/Argentina/Mendoza
AR	America/Argentina/San_Luis
AR	America/Argentina/Rio_Gallegos
AR	America/Argentina/Ushuaia
AS	Pacific/Pago_Pago
AT	Europe/Vienna
AU	Australia/Lord_Howe
AU	Antarctica/Macquarie
AU	Australia/Hobart
AU	Australia/Melbourne
AU	Australia/Sydney
AU	Australia/Broken_Hill
AU	Australia/Brisbane
AU	Australia/Lindeman
AU	Australia/Adelaide
AU	Australia/Darwin
AU	Australia/Perth
AU	Australia/Eucla
AW	America/Aruba
AX	Europe/Mariehamn
AZ	Asia/Baku
BA	Europe/Sarajevo
BB	America/Barbados
BD	Asia/Dhaka
BE	Europe/Brussels
BF	Africa/Ouagadougou
BG	Europe/Sofia
BH	Asia/Bahrain
BI	Africa/Bujumbura
BJ	Africa/Porto-Novo
BL	America/St_Barthelemy
BM	Atlantic/Bermuda
BN	Asia/Brunei
BO	America/La_Paz
BQ	America/Kralendijk
BR	America/Noronha
BR	America/Belem
BR	America/Fortaleza
BR	America/Recife
BR	America/Araguaina
BR	America/Maceio
BR	America/Bahia
BR	America/Sao_Paulo
BR	America/Campo_Grande
BR	America/Cuiaba
BR	America/Santarem
BR	America/Porto_Velho
BR	America/Boa_Vista
BR	America/Manaus
BR	America/Eirunepe
BR	America/Rio_Branco
BS	America/Nassau
BT	Asia/Thimphu
BW	Africa/Gaborone
BY	Europe/Minsk
BZ	America/Belize
CA	America/St_Johns
CA	America/Halifax
CA	America/Glace_Bay
CA	America/Moncton
CA	America/Goose_Bay
CA	America/Blanc-Sablon
CA	America/Toronto
CA	America/Iqaluit
CA	America/Atikokan
CA	America/Winnipeg
CA	America/Resolute
CA	America/Rankin_Inlet
CA	America/Regina
CA	America/Swift_Current
CA	America/Edmonton
CA	America/Cambridge_Bay
CA	America/Inuvik
CA	America/Vancouver
CA	America/Creston
CA	America/Dawson_Creek
CA	America/Fort_Nelson
CA	America/Whitehorse
CA	America/Dawson
CC	Indian/Cocos
CD	Africa/Kinshasa
CD	Africa/Lubumbashi
CF	Africa/Bangui
CG	Africa/Brazzaville
CH	Europe/Zurich
CI	Africa/Abidjan
CK	Pacific/Rarotonga
CL	America/Santiago
CL	America/Coyhaique
CL	America/Punta_Arenas
CL	Pacific/Easter
CM	Africa/Douala
CN	Asia/Shanghai
CN	Asia/Urumqi
CO	America/Bogota
CR	America/Costa_Rica
CU	America/Havana
CV	Atlantic/Cape_Verde
CW	America/Curacao
CX	Indian/Christmas
CY	Asia/Nicosia
CY	Asia/Famagusta
CZ	Europe/Prague
DE	Europe/Berlin
DE	Europe/Busingen
DJ	Africa/Djibouti
DK	Europe/Copenhagen
DM	America/Dominica
DO	America/Santo_Domingo
DZ	Africa/Algiers
EC	America/Guayaquil
EC	Pacific/Galapagos
EE	Europe/Tallinn
EG	Africa/Cairo
EH	Africa/El_Aaiun
ER	Africa/Asmara
ES	Europe/Madrid
ES	Africa/Ceuta
ES	Atlantic/Canary
ET	Africa/Addis_Ababa
FI	Europe/Helsinki
FJ	Pacific/Fiji
FK	Atlantic/Stanley
FM	Pacific/Chuuk
FM	Pacific/Pohnpei
FM	Pacific/Kosrae
FO	Atlantic/Faroe
FR	Europe/Paris
GA	Africa/Libreville
GB	Europe/London
GD	America/Grenada
GE	Asia/Tbilisi
GF	America/Cayenne
GG	Europe/Guernsey
GH	Africa/Accra
GI	Europe/Gibraltar
GL	America/Nuuk
GL	America/Danmarkshavn
GL	America/Scoresbysund
GL	America/Thule
GM	Africa/Banjul
GN	Africa/Conakry
GP	America/Guadeloupe
GQ	Africa/Malabo
GR	Europe/Athens
GS	Atlantic/South_Georgia
GT	America/Guatemala
GU	Pacific/Guam
GW	Africa/Bissau
GY	America/Guyana
HK	Asia/Hong_Kong
HN	America/Tegucigalpa
HR	Europe/Zagreb
HT	America/Port-au-Prince
HU	Europe/Budapest
ID	Asia/Jakarta
ID	Asia/Pontianak
ID	Asia/Makassar
ID	Asia/Jayapura
IE	Europe/Dublin
IL	Asia/Jerusalem
IM	Europe/Isle_of_Man
IN	Asia/Kolkata
IO	Indian/Chagos
IQ	Asia/Baghdad
IR	Asia/Tehran
IS	Atlantic/Reykjavik
IT	Europe/Rome
JE	Europe/Jersey
JM	America/Jamaica
JO	Asia/Amman
JP	Asia/Tokyo
KE	Africa/Nairobi
KG	Asia/Bishkek
KH	Asia/Phnom_Penh
KI	Pacific/Tarawa
KI	Pacific/Kanton
KI	Pacific/Kiritimati
KM	Indian/Comoro
KN	America/St_Kitts
KP	Asia/Pyongyang
KR	Asia/Seoul
KW	Asia/Kuwait
KY	America/Cayman
KZ	Asia/Almaty
KZ	Asia/Qyzylorda
KZ	Asia/Qostanay
KZ	Asia/Aqtobe
KZ	Asia/Aqtau
KZ	Asia/Atyrau
KZ	Asia/Oral
LA	Asia/Vientiane
LB	Asia/Beirut
LC	America/St_Lucia
LI	Europe/Vaduz
LK	Asia/Colombo
LR	Africa/Monrovia
LS	Africa/Maseru
LT	Europe/Vilnius
LU	Europe/Luxembourg
LV	Europe/Riga
LY	Africa/Tripoli
MA	Africa/Casablanca
MC	Europe/Monaco
MD	Europe/Chisinau
ME	Europe/Podgorica
MF	America/Marigot
MG	Indian/Antananarivo
MH	Pacific/Majuro
MH	Pacific/Kwajalein
MK	Europe/Skopje
ML	Africa/Bamako
MM	Asia/Yangon
MN	Asia/Ulaanbaatar
MN	Asia/Hovd
MO	Asia/Macau
MP	Pacific/Saipan
MQ	America/Martinique
MR	Africa/Nouakchott
MS	America/Montserrat
MT	Europe/Malta
MU	Indian/Mauritius
MV	Indian/Maldives
MW	Africa/Blantyre
MX	America/Mexico_City
MX	America/Cancun
MX	America/Merida
MX	America/Monterrey
MX	America/Matamoros
MX	America/Chihuahua
MX	America/Ciudad_Juarez
MX	America/Ojinaga
MX	America/Mazatlan
MX	America/Bahia_Banderas
MX	America/Hermosillo
MX	America/Tijuana
MY	Asia/Kuala_Lumpur
MY	Asia/Kuching
MZ	Africa/Maputo
NA	Africa/Windhoek
NC	Pacific/Noumea
NE	Africa/Niamey
NF	Pacific/Norfolk
NG	Africa/Lagos
NI	America/Managua
NL	Europe/Amsterdam
NO	Europe/Oslo
NP	Asia/Kathmandu
NR	Pacific/Nauru
NU	Pacific/Niue
NZ	Pacific/Auckland
NZ	Pacific/Chatham
OM	Asia/Muscat
PA	America/Panama
PE	America/Lima
PF	Pacific/Tahiti
PF	Pacific/Marquesas
PF	Pacific/Gambier
PG	Pacific/Port_Moresby
PG	Pacific/Bougainville
PH	Asia/Manila
PK	Asia/Karachi
PL	Europe/Warsaw
PM	America/Miquelon
PN	Pacific/Pitcairn
PR	America/Puerto_Rico
PS	Asia/Gaza
PS	Asia/Hebron
PT	Europe/Lisbon
PT	Atlantic/Madeira
PT	Atlantic/Azores
PW	Pacific/Palau
PY	America/Asuncion
QA	Asia/Qatar
RE	Indian/Reunion
RO	Europe/Bucharest
RS	Europe/Belgrade
RU	Europe/Kaliningrad
RU	Europe/Moscow
UA	Europe/Simferopol
RU	Europe/Kirov
RU	Europe/Volgograd
RU	Europe/Astrakhan
RU	Europe/Saratov
RU	Europe/Ulyanovsk
RU	Europe/Samara
RU	Asia/Yekaterinburg
RU	Asia/Omsk
RU	Asia/Novosibirsk
RU	Asia/Barnaul
RU	Asia/Tomsk
RU	Asia/Novokuznetsk
RU	Asia/Krasnoyarsk
RU	Asia/Irkutsk
RU	Asia/Chita
RU	Asia/Yakutsk
RU	Asia/Khandyga
RU	Asia/Vladivostok
RU	Asia/Ust-Nera
RU	Asia/Magadan
RU	Asia/Sakhalin
RU	Asia/Srednekolymsk
RU	Asia/Kamchatka
RU	Asia/Anadyr
RW	Africa/Kigali
SA	Asia/Riyadh
SB	Pacific/Guadalcanal
SC	Indian/Mahe
SD	Africa/Khartoum
SE	Europe/Stockholm
SG	Asia/Singapore
SH	Atlantic/St_Helena
SI	Europe/Ljubljana
SJ	Arctic/Longyearbyen
SK	Europe/Bratislava
SL	Africa/Freetown
SM	Europe/San_Marino
SN	Africa/Dakar
SO	Africa/Mogadishu
SR	America/Paramaribo
SS	Africa/Juba
ST	Africa/Sao_Tome
SV	America/El_Salvador
SX	America/Lower_Princes
SY	Asia/Damascus
SZ	Africa/Mbabane
TC	America/Grand_Turk
TD	Africa/Ndjamena
TF	Indian/Kerguelen
TG	Africa/Lome
TH	Asia/Bangkok
TJ	Asia/Dushanbe
TK	Pacific/Fakaofo
TL	Asia/Dili
TM	Asia/Ashgabat
TN	Africa/Tunis
TO	Pacific/Tongatapu
TR	Europe/Istanbul
TT	America/Port_of_Spain
TV	Pacific/Funafuti
TW	Asia/Taipei
TZ	Africa/Dar_es_Salaam
UA	Europe/Kyiv
UG	Africa/Kampala
UM	Pacific/Midway
UM	Pacific/Wake
US	America/New_York
US	America/Detroit
US	America/Kentucky/Louisville
US	America/Kentucky/Monticello
US	America/Indiana/Indianapolis
US	America/Indiana/Vincennes
US	America/Indiana/Winamac
US	America/Indiana/Marengo
US	America/Indiana/Petersburg
US	America/Indiana/Vevay
US	America/Chicago
US	America/Indiana/Tell_City
US	America/Indiana/Knox
US	America/Menominee
US	America/North_Dakota/Center
US	America/North_Dakota/New_Salem
US	America/North_Dakota/Beulah
US	America/Denver
US	America/Boise
US	America/Phoenix
US	America/Los_Angeles
US	America/Anchorage
US	America/Juneau
US	America/Sitka
US	America/Metlakatla
US	America/Yakutat
US	America/Nome
US	America/Adak
US	Pacific/Honolulu
UY	America/Montevideo
UZ	Asia/Samarkand
UZ	Asia/Tashkent
VA	Europe/Vatican
VC	America/St_Vincent
VE	America/Caracas
VG	America/Tortola
VI	America/St_Thomas
VN	Asia/Ho_Chi_Minh
VU	Pacific/Efate
WF	Pacific/Wallis
WS	Pacific/Apia
YE	Asia/Aden
YT	Indian/Mayotte
ZA	Africa/Johannesburg
ZM	Africa/Lusaka
ZW	Africa/Harare"""

    const val ICU74 = """Africa/Abidjan	Abidjan	阿比讓
Africa/Accra	Accra	阿克拉
Africa/Addis_Ababa	Addis Ababa	阿迪斯阿貝巴
Africa/Algiers	Algiers	阿爾及爾
Africa/Asmera	Asmara	阿斯瑪拉
Africa/Bamako	Bamako	巴馬科
Africa/Bangui	Bangui	班吉
Africa/Banjul	Banjul	班竹
Africa/Bissau	Bissau	比紹
Africa/Blantyre	Blantyre	布蘭太爾
Africa/Brazzaville	Brazzaville	布拉柴維爾
Africa/Bujumbura	Bujumbura	布松布拉
Africa/Cairo	Cairo	開羅
Africa/Casablanca	Casablanca	卡薩布蘭卡
Africa/Ceuta	Ceuta	休達
Africa/Conakry	Conakry	柯那克里
Africa/Dakar	Dakar	達喀爾
Africa/Dar_es_Salaam	Dar es Salaam	沙蘭港
Africa/Djibouti	Djibouti	吉布地
Africa/Douala	Douala	杜阿拉
Africa/El_Aaiun	El Aaiun	阿尤恩
Africa/Freetown	Freetown	自由城
Africa/Gaborone	Gaborone	嘉柏隆里
Africa/Harare	Harare	哈拉雷
Africa/Johannesburg	Johannesburg	約翰尼斯堡
Africa/Juba	Juba	朱巴
Africa/Kampala	Kampala	坎帕拉
Africa/Khartoum	Khartoum	喀土穆
Africa/Kigali	Kigali	基加利
Africa/Kinshasa	Kinshasa	金夏沙
Africa/Lagos	Lagos	拉哥斯
Africa/Libreville	Libreville	自由市
Africa/Lome	Lome	洛美
Africa/Luanda	Luanda	羅安達
Africa/Lubumbashi	Lubumbashi	盧本巴希
Africa/Lusaka	Lusaka	路沙卡
Africa/Malabo	Malabo	馬拉博
Africa/Maputo	Maputo	馬普托
Africa/Maseru	Maseru	馬賽魯
Africa/Mbabane	Mbabane	墨巴本
Africa/Mogadishu	Mogadishu	摩加迪休
Africa/Monrovia	Monrovia	蒙羅維亞
Africa/Nairobi	Nairobi	奈洛比
Africa/Ndjamena	Ndjamena	恩賈梅納
Africa/Niamey	Niamey	尼亞美
Africa/Nouakchott	Nouakchott	諾克少
Africa/Ouagadougou	Ouagadougou	瓦加杜古
Africa/Porto-Novo	Porto-Novo	波多諾佛
Africa/Sao_Tome	São Tomé	聖多美
Africa/Tripoli	Tripoli	的黎波里
Africa/Tunis	Tunis	突尼斯
Africa/Windhoek	Windhoek	溫得和克
America/Adak	Adak	艾達克
America/Anchorage	Anchorage	安克拉治
America/Anguilla	Anguilla	安奎拉
America/Antigua	Antigua	安地卡
America/Araguaina	Araguaina	阿拉圭那
America/Argentina/La_Rioja	La Rioja	拉略哈
America/Argentina/Rio_Gallegos	Rio Gallegos	里奧加耶戈斯
America/Argentina/Salta	Salta	薩爾塔
America/Argentina/San_Juan	San Juan	聖胡安
America/Argentina/San_Luis	San Luis	聖路易
America/Argentina/Tucuman	Tucuman	吐庫曼
America/Argentina/Ushuaia	Ushuaia	烏斯懷亞
America/Aruba	Aruba	荷屬阿魯巴
America/Asuncion	Asunción	亞松森
America/Bahia	Bahia	巴伊阿
America/Bahia_Banderas	Bahía de Banderas	巴伊亞班德拉斯
America/Barbados	Barbados	巴貝多
America/Belem	Belem	貝倫
America/Belize	Belize	貝里斯
America/Blanc-Sablon	Blanc-Sablon	白朗薩布隆
America/Boa_Vista	Boa Vista	保維斯塔
America/Bogota	Bogota	波哥大
America/Boise	Boise	波夕
America/Buenos_Aires	Buenos Aires	布宜諾斯艾利斯
America/Cambridge_Bay	Cambridge Bay	劍橋灣
America/Campo_Grande	Campo Grande	格蘭場
America/Cancun	Cancún	坎昆
America/Caracas	Caracas	卡拉卡斯
America/Catamarca	Catamarca	卡塔馬卡
America/Cayenne	Cayenne	開雲
America/Cayman	Cayman	開曼群島
America/Chicago	Chicago	芝加哥
America/Chihuahua	Chihuahua	奇華華
America/Ciudad_Juarez	Ciudad Juárez	華雷斯
America/Coral_Harbour	Atikokan	阿蒂科肯
America/Cordoba	Cordoba	哥多華
America/Costa_Rica	Costa Rica	哥斯大黎加
America/Creston	Creston	克雷斯頓
America/Cuiaba	Cuiaba	古雅巴
America/Curacao	Curaçao	庫拉索
America/Danmarkshavn	Danmarkshavn	丹馬沙文
America/Dawson	Dawson	道森
America/Dawson_Creek	Dawson Creek	道森克里克
America/Denver	Denver	丹佛
America/Detroit	Detroit	底特律
America/Dominica	Dominica	多米尼克
America/Edmonton	Edmonton	艾德蒙吞
America/Eirunepe	Eirunepe	艾魯內佩
America/El_Salvador	El Salvador	薩爾瓦多
America/Fort_Nelson	Fort Nelson	納爾遜堡
America/Fortaleza	Fortaleza	福塔力莎
America/Glace_Bay	Glace Bay	格雷斯貝
America/Godthab	Nuuk	努克
America/Goose_Bay	Goose Bay	鵝灣
America/Grand_Turk	Grand Turk	大特克島
America/Grenada	Grenada	格瑞納達
America/Guadeloupe	Guadeloupe	瓜地洛普
America/Guatemala	Guatemala	瓜地馬拉
America/Guayaquil	Guayaquil	瓜亞基爾
America/Guyana	Guyana	蓋亞那
America/Halifax	Halifax	哈里法克斯
America/Havana	Havana	哈瓦那
America/Hermosillo	Hermosillo	埃莫西約
America/Indiana/Knox	Knox, Indiana	印第安那州諾克斯
America/Indiana/Marengo	Marengo, Indiana	印第安那州馬倫哥
America/Indiana/Petersburg	Petersburg, Indiana	印第安那州彼得堡
America/Indiana/Tell_City	Tell City, Indiana	印第安那州泰爾城
America/Indiana/Vevay	Vevay, Indiana	印第安那州維威
America/Indiana/Vincennes	Vincennes, Indiana	印第安那州溫森斯
America/Indiana/Winamac	Winamac, Indiana	印第安那州威納馬克
America/Indianapolis	Indianapolis	印第安那波里斯
America/Inuvik	Inuvik	伊奴維克
America/Iqaluit	Iqaluit	伊魁特
America/Jamaica	Jamaica	牙買加
America/Jujuy	Jujuy	胡胡伊
America/Juneau	Juneau	朱諾
America/Kentucky/Monticello	Monticello, Kentucky	肯塔基州蒙地卻羅
America/Kralendijk	Kralendijk	克拉倫代克
America/La_Paz	La Paz	拉巴斯
America/Lima	Lima	利馬
America/Los_Angeles	Los Angeles	洛杉磯
America/Louisville	Louisville	路易斯維爾
America/Lower_Princes	Lower Prince’s Quarter	下太子區
America/Maceio	Maceio	馬瑟歐
America/Managua	Managua	馬拿瓜
America/Manaus	Manaus	瑪瑙斯
America/Marigot	Marigot	馬里戈特
America/Martinique	Martinique	馬丁尼克
America/Matamoros	Matamoros	馬塔莫羅斯
America/Mazatlan	Mazatlan	馬薩特蘭
America/Mendoza	Mendoza	門多薩
America/Menominee	Menominee	美諾米尼
America/Merida	Mérida	梅里達
America/Metlakatla	Metlakatla	梅特拉卡特拉
America/Mexico_City	Mexico City	墨西哥市
America/Miquelon	Miquelon	密啟崙
America/Moncton	Moncton	蒙克頓
America/Monterrey	Monterrey	蒙特瑞
America/Montevideo	Montevideo	蒙特維多
America/Montserrat	Montserrat	蒙哲臘
America/Nassau	Nassau	拿索
America/New_York	New York	紐約
America/Nome	Nome	諾姆
America/Noronha	Noronha	諾倫哈
America/North_Dakota/Beulah	Beulah, North Dakota	北達科他州布由拉
America/North_Dakota/Center	Center, North Dakota	北達科他州中心
America/North_Dakota/New_Salem	New Salem, North Dakota	北達科他州紐沙倫
America/Ojinaga	Ojinaga	奧希納加
America/Panama	Panama	巴拿馬
America/Paramaribo	Paramaribo	巴拉馬利波
America/Phoenix	Phoenix	鳳凰城
America/Port-au-Prince	Port-au-Prince	太子港
America/Port_of_Spain	Port of Spain	西班牙港
America/Porto_Velho	Porto Velho	維留港
America/Puerto_Rico	Puerto Rico	波多黎各
America/Punta_Arenas	Punta Arenas	蓬塔阿雷納斯
America/Rankin_Inlet	Rankin Inlet	蘭今灣
America/Recife	Recife	雷西非
America/Regina	Regina	里賈納
America/Resolute	Resolute	羅斯魯特
America/Rio_Branco	Rio Branco	里約布蘭
America/Santarem	Santarem	聖塔倫
America/Santiago	Santiago	聖地牙哥
America/Santo_Domingo	Santo Domingo	聖多明哥
America/Sao_Paulo	Sao Paulo	聖保羅
America/Scoresbysund	Ittoqqortoormiit	伊托科爾托米特
America/Sitka	Sitka	錫特卡
America/St_Barthelemy	St. Barthélemy	聖巴托洛繆島
America/St_Johns	St. John’s	聖約翰
America/St_Kitts	St. Kitts	聖基茨
America/St_Lucia	St. Lucia	聖露西亞
America/St_Thomas	St. Thomas	聖托馬斯
America/St_Vincent	St. Vincent	聖文森
America/Swift_Current	Swift Current	斯威夫特卡倫特
America/Tegucigalpa	Tegucigalpa	德古斯加巴
America/Thule	Thule	杜里
America/Tijuana	Tijuana	提華納
America/Toronto	Toronto	多倫多
America/Tortola	Tortola	托爾托拉
America/Vancouver	Vancouver	溫哥華
America/Whitehorse	Whitehorse	懷特霍斯
America/Winnipeg	Winnipeg	溫尼伯
America/Yakutat	Yakutat	雅庫塔
Antarctica/Casey	Casey	凱西
Antarctica/Davis	Davis	戴維斯
Antarctica/DumontDUrville	Dumont d’Urville	杜蒙杜比爾
Antarctica/Macquarie	Macquarie	麥覺理
Antarctica/Mawson	Mawson	莫森
Antarctica/McMurdo	McMurdo	麥克默多
Antarctica/Palmer	Palmer	帕麥
Antarctica/Rothera	Rothera	羅瑟拉
Antarctica/Syowa	Syowa	昭和基地
Antarctica/Troll	Troll	綽爾
Antarctica/Vostok	Vostok	沃斯托克
Arctic/Longyearbyen	Longyearbyen	隆意耳拜恩
Asia/Aden	Aden	亞丁
Asia/Almaty	Almaty	阿拉木圖
Asia/Amman	Amman	安曼
Asia/Anadyr	Anadyr	阿那底
Asia/Aqtau	Aqtau	阿克套
Asia/Aqtobe	Aqtobe	阿克托比
Asia/Ashgabat	Ashgabat	阿什哈巴特
Asia/Atyrau	Atyrau	阿特勞
Asia/Baghdad	Baghdad	巴格達
Asia/Bahrain	Bahrain	巴林
Asia/Baku	Baku	巴庫
Asia/Bangkok	Bangkok	曼谷
Asia/Barnaul	Barnaul	巴爾瑙爾
Asia/Beirut	Beirut	貝魯特
Asia/Bishkek	Bishkek	比什凱克
Asia/Brunei	Brunei	汶萊
Asia/Calcutta	Kolkata	加爾各答
Asia/Chita	Chita	赤塔
Asia/Choibalsan	Choibalsan	喬巴山
Asia/Colombo	Colombo	可倫坡
Asia/Damascus	Damascus	大馬士革
Asia/Dhaka	Dhaka	達卡
Asia/Dili	Dili	帝力
Asia/Dubai	Dubai	杜拜
Asia/Dushanbe	Dushanbe	杜桑貝
Asia/Famagusta	Famagusta	法馬古斯塔
Asia/Gaza	Gaza	加薩
Asia/Hebron	Hebron	赫布隆
Asia/Hong_Kong	Hong Kong	香港
Asia/Hovd	Hovd	科布多
Asia/Irkutsk	Irkutsk	伊爾庫次克
Asia/Jakarta	Jakarta	雅加達
Asia/Jayapura	Jayapura	加亞布拉
Asia/Jerusalem	Jerusalem	耶路撒冷
Asia/Kabul	Kabul	喀布爾
Asia/Kamchatka	Kamchatka	堪察加
Asia/Karachi	Karachi	喀拉蚩
Asia/Katmandu	Kathmandu	加德滿都
Asia/Khandyga	Khandyga	堪地加
Asia/Krasnoyarsk	Krasnoyarsk	克拉斯諾亞爾斯克
Asia/Kuala_Lumpur	Kuala Lumpur	吉隆坡
Asia/Kuching	Kuching	古晉
Asia/Kuwait	Kuwait	科威特
Asia/Macau	Macao	澳門
Asia/Magadan	Magadan	馬加丹
Asia/Makassar	Makassar	馬卡沙爾
Asia/Manila	Manila	馬尼拉
Asia/Muscat	Muscat	馬斯開特
Asia/Nicosia	Nicosia	尼古西亞
Asia/Novokuznetsk	Novokuznetsk	新庫茲涅茨克
Asia/Novosibirsk	Novosibirsk	新西伯利亞
Asia/Omsk	Omsk	鄂木斯克
Asia/Oral	Oral	烏拉爾
Asia/Phnom_Penh	Phnom Penh	金邊
Asia/Pontianak	Pontianak	坤甸
Asia/Pyongyang	Pyongyang	平壤
Asia/Qatar	Qatar	卡達
Asia/Qostanay	Kostanay	庫斯塔奈
Asia/Qyzylorda	Qyzylorda	克孜勒奧爾達
Asia/Rangoon	Yangon	仰光
Asia/Riyadh	Riyadh	利雅德
Asia/Saigon	Ho Chi Minh City	胡志明市
Asia/Sakhalin	Sakhalin	庫頁島
Asia/Samarkand	Samarkand	撒馬爾罕
Asia/Seoul	Seoul	首爾
Asia/Shanghai	Shanghai	上海
Asia/Singapore	Singapore	新加坡
Asia/Srednekolymsk	Srednekolymsk	中科雷姆斯克
Asia/Taipei	Taipei	台北
Asia/Tashkent	Tashkent	塔什干
Asia/Tbilisi	Tbilisi	第比利斯
Asia/Tehran	Tehran	德黑蘭
Asia/Thimphu	Thimphu	廷布
Asia/Tokyo	Tokyo	東京
Asia/Tomsk	Tomsk	托木斯克
Asia/Ulaanbaatar	Ulaanbaatar	烏蘭巴托
Asia/Urumqi	Urumqi	烏魯木齊
Asia/Ust-Nera	Ust-Nera	烏斯內拉
Asia/Vientiane	Vientiane	永珍
Asia/Vladivostok	Vladivostok	海參崴
Asia/Yakutsk	Yakutsk	雅庫次克
Asia/Yekaterinburg	Yekaterinburg	葉卡捷林堡
Asia/Yerevan	Yerevan	葉里溫
Atlantic/Azores	Azores	亞速爾群島
Atlantic/Bermuda	Bermuda	百慕達
Atlantic/Canary	Canary	加納利
Atlantic/Cape_Verde	Cape Verde	維德角
Atlantic/Faeroe	Faroe	法羅群島
Atlantic/Madeira	Madeira	馬得拉群島
Atlantic/Reykjavik	Reykjavik	雷克雅維克
Atlantic/South_Georgia	South Georgia	南喬治亞
Atlantic/St_Helena	St. Helena	聖赫勒拿島
Atlantic/Stanley	Stanley	史坦利
Australia/Adelaide	Adelaide	阿得雷德
Australia/Brisbane	Brisbane	布利斯班
Australia/Broken_Hill	Broken Hill	布羅肯希爾
Australia/Darwin	Darwin	達爾文
Australia/Eucla	Eucla	尤克拉
Australia/Hobart	Hobart	荷巴特
Australia/Lindeman	Lindeman	林德曼
Australia/Lord_Howe	Lord Howe	豪勳爵島
Australia/Melbourne	Melbourne	墨爾本
Australia/Perth	Perth	伯斯
Australia/Sydney	Sydney	雪梨
Europe/Amsterdam	Amsterdam	阿姆斯特丹
Europe/Andorra	Andorra	安道爾
Europe/Astrakhan	Astrakhan	阿斯特拉罕
Europe/Athens	Athens	雅典
Europe/Belgrade	Belgrade	貝爾格勒
Europe/Berlin	Berlin	柏林
Europe/Bratislava	Bratislava	布拉提斯拉瓦
Europe/Brussels	Brussels	布魯塞爾
Europe/Bucharest	Bucharest	布加勒斯特
Europe/Budapest	Budapest	布達佩斯
Europe/Busingen	Busingen	布辛根
Europe/Chisinau	Chisinau	基西紐
Europe/Copenhagen	Copenhagen	哥本哈根
Europe/Dublin	Dublin	都柏林
Europe/Gibraltar	Gibraltar	直布羅陀
Europe/Guernsey	Guernsey	根息島
Europe/Helsinki	Helsinki	赫爾辛基
Europe/Isle_of_Man	Isle of Man	曼島
Europe/Istanbul	Istanbul	伊斯坦堡
Europe/Jersey	Jersey	澤西島
Europe/Kaliningrad	Kaliningrad	加里寧格勒
Europe/Kiev	Kyiv	基輔
Europe/Kirov	Kirov	基洛夫
Europe/Lisbon	Lisbon	里斯本
Europe/Ljubljana	Ljubljana	盧比安納
Europe/London	London	倫敦
Europe/Luxembourg	Luxembourg	盧森堡
Europe/Madrid	Madrid	馬德里
Europe/Malta	Malta	馬爾他
Europe/Mariehamn	Mariehamn	瑪麗港
Europe/Minsk	Minsk	明斯克
Europe/Monaco	Monaco	摩納哥
Europe/Moscow	Moscow	莫斯科
Europe/Oslo	Oslo	奧斯陸
Europe/Paris	Paris	巴黎
Europe/Podgorica	Podgorica	波多里察
Europe/Prague	Prague	布拉格
Europe/Riga	Riga	里加
Europe/Rome	Rome	羅馬
Europe/Samara	Samara	沙馬拉
Europe/San_Marino	San Marino	聖馬利諾
Europe/Sarajevo	Sarajevo	塞拉耶佛
Europe/Saratov	Saratov	薩拉托夫
Europe/Simferopol	Simferopol	辛非洛浦
Europe/Skopje	Skopje	史高比耶
Europe/Sofia	Sofia	索菲亞
Europe/Stockholm	Stockholm	斯德哥爾摩
Europe/Tallinn	Tallinn	塔林
Europe/Tirane	Tirane	地拉那
Europe/Ulyanovsk	Ulyanovsk	烏里揚諾夫斯克
Europe/Vaduz	Vaduz	瓦都茲
Europe/Vatican	Vatican	梵蒂岡
Europe/Vienna	Vienna	維也納
Europe/Vilnius	Vilnius	維爾紐斯
Europe/Volgograd	Volgograd	伏爾加格勒
Europe/Warsaw	Warsaw	華沙
Europe/Zagreb	Zagreb	札格瑞布
Europe/Zurich	Zurich	蘇黎世
Indian/Antananarivo	Antananarivo	安塔那那利弗
Indian/Chagos	Chagos	查戈斯
Indian/Christmas	Christmas	聖誕島
Indian/Cocos	Cocos	科科斯群島
Indian/Comoro	Comoro	科摩羅群島
Indian/Kerguelen	Kerguelen	凱爾蓋朗島
Indian/Mahe	Mahe	馬埃島
Indian/Maldives	Maldives	馬爾地夫
Indian/Mauritius	Mauritius	模里西斯
Indian/Mayotte	Mayotte	馬約特島
Indian/Reunion	Réunion	留尼旺島
Pacific/Apia	Apia	阿皮亞
Pacific/Auckland	Auckland	奧克蘭
Pacific/Bougainville	Bougainville	布干維爾
Pacific/Chatham	Chatham	查坦
Pacific/Easter	Easter	復活島
Pacific/Efate	Efate	埃法特
Pacific/Enderbury	Enderbury	恩得伯理島
Pacific/Fakaofo	Fakaofo	法考福
Pacific/Fiji	Fiji	斐濟
Pacific/Funafuti	Funafuti	富那富提
Pacific/Galapagos	Galapagos	加拉巴哥群島
Pacific/Gambier	Gambier	甘比爾群島
Pacific/Guadalcanal	Guadalcanal	瓜達康納爾島
Pacific/Guam	Guam	關島
Pacific/Honolulu	Honolulu	檀香山
Pacific/Kiritimati	Kiritimati	基里地馬地島
Pacific/Kosrae	Kosrae	科斯瑞
Pacific/Kwajalein	Kwajalein	瓜加林島
Pacific/Majuro	Majuro	馬朱諾
Pacific/Marquesas	Marquesas	馬可薩斯島
Pacific/Midway	Midway	中途島
Pacific/Nauru	Nauru	諾魯
Pacific/Niue	Niue	紐埃島
Pacific/Norfolk	Norfolk	諾福克
Pacific/Noumea	Noumea	諾美亞
Pacific/Pago_Pago	Pago Pago	巴哥巴哥
Pacific/Palau	Palau	帛琉
Pacific/Pitcairn	Pitcairn	皮特肯群島
Pacific/Ponape	Pohnpei	波納佩
Pacific/Port_Moresby	Port Moresby	莫士比港
Pacific/Rarotonga	Rarotonga	拉羅湯加
Pacific/Saipan	Saipan	塞班
Pacific/Tahiti	Tahiti	大溪地
Pacific/Tarawa	Tarawa	塔拉瓦
Pacific/Tongatapu	Tongatapu	東加塔布島
Pacific/Truk	Chuuk	楚克
Pacific/Wake	Wake	威克
Pacific/Wallis	Wallis	瓦利斯"""
}
