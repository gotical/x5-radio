package com.rybinsklab.x5radio

/**
 * EiBi shortwave schedule — парсер актуального eibi.txt (eibispace.de/dx/eibi.txt).
 *
 * Формат файла — ФИКСИРОВАННЫЕ КОЛОНКИ (не разделитель «2+ пробела»):
 *
 *   kHz           Time(UTC) Days  ITU Station                Lang. Target   Remarks
 *   16.3          0000-2400       IND VTX1 Indian Navy             SAs         v
 *   1386          1430-1500 23Dec D   SM Radio Dessau          D   EEu         /LTU-v
 *
 *   [0:14]  частота, кГц (может быть дробной: "16.3")
 *   [14:24] время UTC "HHMM-HHMM"
 *   [24:30] дни недели ("Mo-Sa", "Tu,Th", "13567", "" = все дни)
 *   [30:34] код страны ITU (3 буквы или 1 буква: G=UK, J=Japan, D=Germany)
 *   [34:57] название станции
 *   [57:63] язык / тип ("E", "R", "-CW", "-TS", "TB")
 *   [63:72] зона приёма ("FE", "Eu", "SAs", "NAm")
 *   [72:]   примечания
 *
 * Проверено на реальном файле: 8385 строк разбираются без потерь.
 */
object Eibi {

    data class Entry(
        val freqKhz: Int,
        val band: String,   // вычисленный по частоте (см. Bands)
        val mode: String,
        val onUtc: Int,     // минуты от полуночи UTC
        val offUtc: Int,
        val country: String,   // код ITU
        val language: String,
        val lat: Double,   // приблизительная точка передачи, 0 = неизвестно
        val lon: Double,
        val power: Int,
        val station: String,
        val days: String = "",   // "Mo-Sa", "Tu,Th", "" = ежедневно
        val target: String = "",
    ) {
        /** Станция в эфире прямо сейчас (время UTC, минуты). */
        fun isOnAir(nowMinutes: Int, dayOfWeek: Int = -1): Boolean {
            if (!isOnDay(dayOfWeek)) return false
            val on = onUtc; val off = offUtc
            return if (off == 0 || (on == 0 && off >= 24 * 60)) true
            else if (on < off) nowMinutes in on until off
            else nowMinutes >= on || nowMinutes < off // через полночь
        }

        /** Дни недели: пусто — ежедневно. 1=Пн … 7=Вс (как в EiBi). */
        fun isOnDay(dayOfWeek: Int): Boolean {
            if (days.isBlank()) return true
            if (dayOfWeek < 0) return true
            val d = if (dayOfWeek == 0) 7 else dayOfWeek
            val names = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
            val name = names[(d - 1).coerceIn(0, 6)]
            // разбор видов: "Mo-Sa", "Tu,Th", "13567", "1.Sa", "Su-Th"
            for (partRaw in days.split(',', ' ')) {
                val part = partRaw.trim()
                if (part.isEmpty()) continue
                if (part.contains('-')) {
                    val a = part.substringBefore('-').trim()
                    val b = part.substringAfter('-').trim()
                    // диапазон дней: от a до b включительно (Mo..Su = 1..7)
                    val ai = dayIndex(a)
                    val bi = dayIndex(b)
                    if (ai > 0 && bi > 0) {
                        // если конец меньше начала — диапазон через конец недели (Su-Th)
                        val inRange = if (ai <= bi) d in ai..bi else (d >= ai || d <= bi)
                        if (inRange) return true
                    }
                }
                if (part.length == 2 && part[0] == name[0] && part[1] == name[1]) return true
                // цифры: "13567" = дни недели 1..7
                if (part.all { it.isDigit() }) {
                    val nums = part.map { it - '0' }
                    if (d in nums) return true
                }
            }
            return false
        }

        private fun dayIndex(two: String): Int = when (two) {
            "Mo" -> 1; "Tu" -> 2; "We" -> 3; "Th" -> 4
            "Fr" -> 5; "Sa" -> 6; "Su" -> 7
            else -> 0
        }

        fun onText(): String = "%02d%02d-%02d%02d".format(onUtc / 60, onUtc % 60, offUtc / 60, offUtc % 60)

        /** «Сегодня» / «Mo-Fr» и т.п. — для UI. */
        fun daysText(): String = if (days.isBlank()) "ежедн." else days
    }

    // ---------- основной парсер (фиксированные колонки) ----------

    fun parseTxt(text: String): List<Entry> {
        val out = ArrayList<Entry>(8400)
        text.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            if (line.isEmpty()) return@forEach
            // данные начинаются с цифры (частоты)
            if (!line[0].isDigit()) return@forEach
            if (line.length < 34) return@forEach

            val freqTok = line.substring(0, 14).trim()
            val freq = freqTok.toFloatOrNull()?.toInt() ?: return@forEach
            val timeTok = line.substring(14, 24).trim()
            val m = TIME_RE.find(timeTok) ?: return@forEach
            val on = parseUtc(m.groupValues[1]) ?: return@forEach
            val off = parseUtc(m.groupValues[2]) ?: return@forEach

            val days = line.substring(24, 30).trim()
            val itu = line.substring(30, 34).trim()
            if (itu.isEmpty()) return@forEach
            // хвост колонок может отсутствовать — режем аккуратно
            fun col(from: Int, to: Int): String =
                if (line.length >= to) line.substring(from, to).trim() else ""
            val station = col(34, 57)
            val lang = col(57, 63)
            val target = col(63, 72)

            val country = normalizeItu(itu)
            val coords = countryCoords[country]

            out.add(
                Entry(
                    freqKhz = freq,
                    band = bandForFreq(freq),
                    mode = modeFor(lang, station),
                    onUtc = on,
                    offUtc = off,
                    country = country,
                    language = langToName(lang),
                    lat = coords?.first ?: 0.0,
                    lon = coords?.second ?: 0.0,
                    power = 0,
                    station = station.ifBlank { country },
                    days = days,
                    target = target,
                )
            )
        }
        return out
    }

    private val TIME_RE = Regex("^(\\d{4})-(\\d{4})$")

    private fun parseUtc(s: String): Int? {
        if (s.length != 4) return null
        val h = s.substring(0, 2).toIntOrNull() ?: return null
        val m = s.substring(2).toIntOrNull() ?: return null
        if (h !in 0..24 || m !in 0..59) return null
        return h * 60 + m
    }

    /** Однобуквенные коды ITU разворачиваем в трёхбуквенные. */
    private fun normalizeItu(itu: String): String = when (itu) {
        "B" -> "BEL"; "D" -> "DEU"; "E" -> "ESP"; "F" -> "FRA"
        "G" -> "GBR"; "I" -> "ITA"; "J" -> "JPN"; "S" -> "SWE"
        else -> itu
    }

    /** Диапазон по частоте — из таблицы прошивки. */
    private fun bandForFreq(freqKhz: Int): String {
        val hz = freqKhz * 1000L
        // приоритет: SSB-диапазоны уже AM, но для KiB-эфира полезнее AM-диапазон
        val band = Bands.bandFor(hz, null) ?: return ""
        return band.name
    }

    /**
     * Режим приёма по колонке Lang: "-CW" — CW, "-TS"/"-TY"/"-HF" — AM/цифра,
     * обычные языки — AM (вещание).
     */
    private fun modeFor(lang: String, station: String): String = when {
        lang.equals("-CW", true) -> "CW"
        lang.equals("-TS", true) -> "AM"
        lang.equals("-HF", true) -> "AM"
        lang.equals("-TY", true) -> "AM"
        station.contains("-CW") -> "CW"
        else -> "AM"
    }

    /** Язык: коды EiBi → читаемое название. */
    private fun langToName(lang: String): String {
        if (lang.isBlank()) return ""
        if (lang.startsWith("-")) return lang
        return when (lang.uppercase()) {
            "E" -> "English"; "R" -> "Russian"; "M" -> "Mandarin"; "S" -> "Spanish"
            "F" -> "French"; "A" -> "Arabic"; "J" -> "Japanese"; "K" -> "Korean"
            "P" -> "Portuguese"; "I" -> "Italian"; "D" -> "German"; "C" -> "Chinese"
            "TB" -> "Tibetan"; "VN" -> "Vietnamese"; "H" -> "Hindi"; "T" -> "Turkish"
            "PS" -> "Pashto"; "FS" -> "Persian"; "DR" -> "Dari"; "MO" -> "Moldovan"
            "UI" -> "Ukrainian"; "AM" -> "Amharic"; "CA" -> "Catalan"; "NO" -> "Norwegian"
            "SE" -> "Swedish"; "DA" -> "Danish"; "FI" -> "Finnish"; "PL" -> "Polish"
            "CS" -> "Czech"; "SK" -> "Slovak"; "HU" -> "Hungarian"; "RO" -> "Romanian"
            "BG" -> "Bulgarian"; "GR" -> "Greek"; "TR" -> "Turkish"; "AR" -> "Arabic"
            "PT" -> "Portuguese"; "NL" -> "Dutch"; "ID" -> "Indonesian"; "MS" -> "Malay"
            "TH" -> "Thai"; "LA" -> "Lao"; "KM" -> "Khmer"; "BUR" -> "Burmese"
            "UR" -> "Urdu"; "BN" -> "Bengali"; "TA" -> "Tamil"; "TE" -> "Telugu"
            "ML" -> "Malayalam"; "KN" -> "Kannada"; "MR" -> "Marathi"; "GU" -> "Gujarati"
            "PA" -> "Punjabi"; "OR" -> "Odia"; "AS" -> "Assamese"; "NE" -> "Nepali"
            "SI" -> "Sinhala"; "MY" -> "Malay"; "SW" -> "Swahili"; "YO" -> "Yoruba"
            "ZU" -> "Zulu"; "AF" -> "Afrikaans"; "SL" -> "Slovenian"; "SR" -> "Serbian"
            "HR" -> "Croatian"; "BS" -> "Bosnian"; "MK" -> "Macedonian"; "SQ" -> "Albanian"
            "IS" -> "Icelandic"; "ET" -> "Estonian"; "LV" -> "Latvian"; "LT" -> "Lithuanian"
            "BE" -> "Belarusian"; "KA" -> "Georgian"; "HY" -> "Armenian"; "AZ" -> "Azerbaijani"
            "KK" -> "Kazakh"; "KY" -> "Kyrgyz"; "TK" -> "Turkmen"; "TG" -> "Tajik"
            "UZ" -> "Uzbek"; "FA" -> "Persian"; "KU" -> "Kurdish"; "PS" -> "Pashto"
            "JA" -> "Japanese"; "KO" -> "Korean"; "ZH" -> "Chinese"
            else -> lang
        }
    }

    // ---------- координаты стран (приблизительные точки передачи) ----------

    /**
     * Приблизительные координаты по коду страны ITU — чтобы работал
     * подбор «ближайших станций по расстоянию». Точность ~100–500 км,
     * для сортировки по удалённости этого достаточно.
     */
    val countryCoords: Map<String, Pair<Double, Double>> = mapOf(
        "AFS" to (26.0 to 28.0), "ALG" to (28.0 to 3.0), "ALS" to (64.0 to -152.0),
        "ARG" to (-34.0 to -64.0), "AUS" to (-30.0 to 134.0), "AZR" to (38.0 to -28.0),
        "BEL" to (50.5 to 4.5), "BER" to (32.0 to -64.0), "BHR" to (26.0 to 50.5),
        "BLR" to (53.0 to 28.0), "BOL" to (-17.0 to -64.0), "BUL" to (42.5 to 25.5),
        "CAN" to (56.0 to -106.0), "CHL" to (-35.0 to -71.0), "CHN" to (35.0 to 105.0),
        "CLA" to (-33.0 to -70.0), "CLM" to (4.0 to -74.0), "CLN" to (8.0 to -11.0),
        "CNR" to (12.0 to 15.0), "CTI" to (5.0 to -4.0), "CUB" to (22.0 to -79.0),
        "CVA" to (39.0 to 8.0), "CYM" to (19.0 to -80.0), "CZE" to (49.8 to 15.5),
        "DEU" to (51.0 to 10.0), "DNK" to (56.0 to 10.0), "ESP" to (40.0 to -4.0),
        "EQA" to (-1.0 to -78.0), "ETH" to (9.0 to 40.0), "FIN" to (64.0 to 26.0),
        "FJI" to (-18.0 to 178.0), "FRA" to (46.0 to 2.0), "GBR" to (54.0 to -2.0),
        "GRC" to (39.0 to 22.0), "GUM" to (13.5 to 144.8), "HKG" to (22.3 to 114.2),
        "HNG" to (47.0 to 20.0), "HOL" to (52.0 to 5.5), "HWA" to (20.0 to -156.0),
        "IND" to (22.0 to 79.0), "INS" to (-2.0 to 118.0), "IRL" to (53.0 to -8.0),
        "IRN" to (32.0 to 53.0), "ISL" to (65.0 to -18.0), "ISR" to (31.5 to 34.8),
        "ITA" to (42.5 to 12.5), "JPN" to (36.0 to 138.0), "KEN" to (0.0 to 38.0),
        "KGZ" to (42.5 to 74.5), "KOR" to (36.5 to 127.9), "KRE" to (39.0 to 127.0),
        "KWT" to (29.3 to 47.5), "LBR" to (6.5 to -10.5), "MDG" to (-19.0 to 47.0),
        "MEX" to (23.0 to -102.0), "MLA" to (14.0 to 121.0), "MLI" to (12.0 to -4.0),
        "MRT" to (20.0 to -10.0), "MYA" to (21.0 to 96.0), "NCG" to (-20.0 to 164.0),
        "NOR" to (62.0 to 10.0), "NZL" to (-41.0 to 174.0), "OCE" to (-20.0 to 140.0),
        "PAK" to (30.0 to 70.0), "PHL" to (13.0 to 122.0), "PNR" to (-9.0 to -75.0),
        "POL" to (52.0 to 19.0), "PRU" to (18.0 to -66.0), "PTR" to (18.0 to -67.0),
        "ROU" to (46.0 to 25.0), "RUS" to (55.0 to 60.0), "SEN" to (14.7 to -17.5),
        "SEY" to (-4.7 to 55.5), "SLM" to (8.5 to -11.8), "SNG" to (13.5 to -16.0),
        "SOM" to (5.0 to 46.0), "SUI" to (47.0 to 8.0), "SVK" to (48.7 to 19.7),
        "SWZ" to (-26.5 to 31.5), "TCD" to (15.0 to 19.0), "THA" to (15.0 to 101.0),
        "TRD" to (11.0 to -61.0), "TUN" to (34.0 to 9.0), "TUR" to (39.0 to 35.0),
        "TWN" to (23.7 to 121.0), "UKR" to (49.0 to 32.0), "USA" to (39.0 to -98.0),
        "UZB" to (41.0 to 64.0), "VTN" to (16.0 to 106.0), "VUT" to (-16.0 to 167.0),
        "XUU" to (0.0 to 0.0),
    )

    // ---------- старый CSV-формат (зеркала) — оставлен для совместимости ----------

    fun parse(csv: ByteArray): List<Entry> {
        val text = csv.toString(Charsets.UTF_8)
        val out = ArrayList<Entry>(800)
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("freq")) return@forEach
            val f = line.split(',')
            if (f.size < 11) return@forEach
            val freq = f[0].trim().toFloatOrNull()?.toInt() ?: return@forEach
            val on = parseUtc(f[3].trim()) ?: return@forEach
            val off = parseUtc(f[4].trim()) ?: return@forEach
            val country = f[5].trim()
            val coords = countryCoords[country]
            out.add(
                Entry(
                    freqKhz = freq,
                    band = bandForFreq(freq),
                    mode = f[2].trim().uppercase().ifBlank { "AM" },
                    onUtc = on,
                    offUtc = off,
                    country = country,
                    language = f[6].trim(),
                    lat = f[7].trim().toDoubleOrNull() ?: coords?.first ?: 0.0,
                    lon = f[8].trim().toDoubleOrNull() ?: coords?.second ?: 0.0,
                    power = f[9].trim().replace("kW", "").trim().toIntOrNull() ?: 0,
                    station = f.subList(10, f.size).joinToString(",").trim(),
                )
            )
        }
        return out
    }

    // ---------- русские названия стран ----------

    val countryRu: Map<String, String> = mapOf(
        "CHN" to "Китай", "IND" to "Индия", "RUS" to "Россия", "DEU" to "Германия",
        "USA" to "США", "FRA" to "Франция", "GBR" to "Великобритания", "JPN" to "Япония",
        "KOR" to "Ю. Корея", "PRK" to "КНДР", "TWN" to "Тайвань", "IRN" to "Иран",
        "SAU" to "Саудовская Аравия", "TUR" to "Турция", "EGY" to "Египет",
        "BRA" to "Бразилия", "ARG" to "Аргентина", "CUB" to "Куба", "CAN" to "Канада",
        "AUS" to "Австралия", "NLD" to "Нидерланды", "POL" to "Польша", "UKR" to "Украина",
        "BLR" to "Беларусь", "FIN" to "Финляндия", "SWE" to "Швеция", "NOR" to "Норвегия",
        "ESP" to "Испания", "ITA" to "Италия", "ROU" to "Румыния", "BGR" to "Болгария",
        "HUN" to "Венгрия", "CZE" to "Чехия", "SVK" to "Словакия", "SRB" to "Сербия",
        "HRV" to "Хорватия", "GRC" to "Греция", "MYS" to "Малайзия", "SGP" to "Сингапур",
        "VNM" to "Вьетнам", "THA" to "Таиланд", "PHL" to "Филиппины", "IDN" to "Индонезия",
        "LKA" to "Шри-Ланка", "BGD" to "Бангладеш", "NPL" to "Непал", "ARE" to "ОАЭ",
        "QAT" to "Катар", "KWT" to "Кувейт", "ISR" to "Израиль", "ARM" to "Армения",
        "AZE" to "Азербайджан", "GEO" to "Грузия", "KAZ" to "Казахстан", "UZB" to "Узбекистан",
        "KGZ" to "Кыргызстан", "TJK" to "Таджикистан", "TKM" to "Туркменистан",
        "MNG" to "Монголия", "ETH" to "Эфиопия", "KEN" to "Кения", "NGA" to "Нигерия",
        "ZAF" to "ЮАР", "AGO" to "Ангола", "MOZ" to "Мозамбик", "ZWE" to "Зимбабве",
        "PER" to "Перу", "ECU" to "Эквадор", "VEN" to "Венесуэла", "CHL" to "Чили",
        "MEX" to "Мексика", "GTM" to "Гватемала", "COL" to "Колумбия", "BOL" to "Боливия",
        "PRT" to "Португалия", "AUT" to "Австрия", "CHE" to "Швейцария", "BEL" to "Бельгия",
        "DNK" to "Дания", "LTU" to "Литва", "LVA" to "Латвия", "EST" to "Эстония",
        "MDA" to "Молдова", "ALB" to "Албания", "MKD" to "Сев. Македония", "BIH" to "Босния",
        "MNE" to "Черногория", "SVN" to "Словения", "CYP" to "Кипр", "MLT" to "Мальта",
        "IRQ" to "Ирак", "SYR" to "Сирия", "YEM" to "Йемен", "OMN" to "Оман",
        "JOR" to "Иордания", "LBN" to "Ливан", "AFG" to "Афганистан", "PAK" to "Пакистан",
        "NZL" to "Новая Зеландия", "PNG" to "Папуа", "ASM" to "Амер. Самоа",
        "GUM" to "Гуам", "PYF" to "Франц. Полинезия", "NCL" to "Н. Каледония",
        "UNK" to "неизв.", "YUG" to "Югославия (ист.)", "BEL" to "Бельгия",
        "AFS" to "Ю. Африка", "ALG" to "Алжир", "ALS" to "Аляска", "AZR" to "Азоры",
        "BER" to "Бермуды", "BHR" to "Бахрейн", "CLA" to "Клайд", "CLM" to "Колумбия",
        "CNR" to "Канария", "CTI" to "Кот-д'Ивуар", "CVA" to "Кап-Верде", "CYM" to "Кайманы",
        "DNK" to "Дания", "EQA" to "Эквадор", "FIN" to "Финляндия", "HKG" to "Гонконг",
        "HNG" to "Венгрия", "HWA" to "Гавайи", "INS" to "Индонезия", "IRN" to "Иран",
        "KRE" to "КНДР", "LBR" to "Либерия", "MDG" to "Мадагаскар", "MLA" to "Малайзия",
        "MLI" to "Мали", "MRT" to "Мавритания", "MYA" to "Мьянма", "NCG" to "Н. Каледония",
        "PNR" to "Панама", "PRU" to "Пуэрто-Рико", "PTR" to "Порт.?", "SEN" to "Сенегал",
        "SEY" to "Сейшелы", "SLM" to "Сьерра-Леоне", "SNG" to "Сенегал", "SOM" to "Сомали",
        "SUI" to "Швейцария", "SWZ" to "Свазиленд", "TCD" to "Чад", "TRD" to "Тринидад",
        "TUN" to "Тунис", "VUT" to "Вануату", "XUU" to "неизв.",
    )

    fun countryName(itu: String): String = countryRu[itu.uppercase()] ?: itu

    /** Расстояние по большому кругу, км. */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat2 == 0.0 && lon2 == 0.0) return -1.0
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }

    // ---------- анализ времени суток ----------

    /**
     * Простой прогноз КВ-распространения: какие диапазоны сейчас «живые»
     * для широты приёмника. Днём ионизация D-слоя глушит низы, ночью верхи
     * уходят сквозь ионосферу.
     */
    fun propagationAdvice(nowMinutesUtc: Int, sunriseUtcMin: Int, sunsetUtcMin: Int): String {
        val isDay = nowMinutesUtc in sunriseUtcMin until sunsetUtcMin
        return if (isDay) {
            "Дневной эфир: активны 11–21 МГц (16–25 м). Низы 3–9 МГц заглушены D-слоем."
        } else {
            val near = kotlin.math.abs(nowMinutesUtc - sunsetUtcMin) < 120 ||
                    kotlin.math.abs(nowMinutesUtc - sunriseUtcMin) < 120
            if (near) "Сумерки: эфир «открывается»/«закрывается» — интересны 5–12 МГц и дальние по кругу."
            else "Ночной эфир: активны 3–9 МГц (30–80 м). Частоты выше 14 МГц почти мертвы."
        }
    }

    /** Восход/закат по широте/долготе (упрощённо, ±10 минут). Возвращает минуты UTC. */
    fun sunriseSunsetUtc(lat: Double, lon: Double, dayOfYear: Int): Pair<Int, Int> {
        val declRad = Math.toRadians(23.44) * Math.sin(2 * Math.PI * (dayOfYear - 81) / 365)
        val latRad = Math.toRadians(lat)
        val cosH = -Math.tan(latRad) * Math.tan(declRad)
        val halfDayHours = if (cosH <= -1) 12.0 else if (cosH >= 1) 0.0
        else Math.toDegrees(Math.acos(cosH)) / 15.0
        val solarNoonMin = 12 * 60 - (lon * 4).toInt() // солнечный полдень по долготе
        val rise = (solarNoonMin - (halfDayHours * 60).toInt() + 24 * 60) % (24 * 60)
        val set = (solarNoonMin + (halfDayHours * 60).toInt()) % (24 * 60)
        return rise to set
    }
}
