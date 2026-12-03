package com.rybinsklab.x5radio

/**
 * Зеркало таблиц прошивки ATS Mini / X5Mmini (ats-mini/Menu.cpp).
 *
 * Нужно приложению, чтобы мгновенно предсказывать состояние приёмника:
 * статус по BLE приходит ~1 раз в секунду, а пользователь жмёт кнопки чаще.
 * Зная границы диапазонов, список шагов и режимов, приложение может
 * показать результат действия сразу, не дожидаясь подтверждения от железа.
 */
object Bands {

    // ---- диапазоны (порядок как в прошивке: индекс = «позиция B/b») ----

    data class Band(
        val name: String,
        val minHz: Long,
        val maxHz: Long,
        /** Режим по умолчанию: FM/LSB/USB/AM. */
        val defaultMode: String,
    )

    val bands: List<Band> = listOf(
        Band("VHF", 64_000_000, 108_000_000, "FM"),
        Band("ALL", 150_000, 30_000_000, "AM"),
        Band("11M", 25_600_000, 26_100_000, "AM"),
        Band("13M", 21_500_000, 21_900_000, "AM"),
        Band("15M", 18_900_000, 19_100_000, "AM"),
        Band("16M", 17_400_000, 18_100_000, "AM"),
        Band("19M", 15_100_000, 15_900_000, "AM"),
        Band("22M", 13_500_000, 13_900_000, "AM"),
        Band("25M", 11_000_000, 13_000_000, "AM"),
        Band("31M", 9_000_000, 11_000_000, "AM"),
        Band("41M", 7_000_000, 9_000_000, "AM"),
        Band("49M", 5_000_000, 7_000_000, "AM"),
        Band("60M", 4_000_000, 5_100_000, "AM"),
        Band("75M", 3_500_000, 4_000_000, "AM"),
        Band("90M", 3_000_000, 3_500_000, "AM"),
        Band("MW3", 1_700_000, 3_500_000, "AM"),
        Band("MW2", 495_000, 1_701_000, "AM"),
        Band("MW1", 150_000, 1_800_000, "AM"),
        Band("160M", 1_800_000, 2_000_000, "LSB"),
        Band("80M", 3_500_000, 4_000_000, "LSB"),
        Band("40M", 7_000_000, 7_300_000, "LSB"),
        Band("30M", 10_000_000, 10_200_000, "LSB"),
        Band("20M", 14_000_000, 14_400_000, "USB"),
        Band("17M", 18_000_000, 18_200_000, "USB"),
        Band("15M", 21_000_000, 21_500_000, "USB"),
        Band("12M", 24_800_000, 25_000_000, "USB"),
        Band("10M", 28_000_000, 29_700_000, "USB"),
        Band("CB", 25_000_000, 28_000_000, "AM"),
    )

    // ---- шаги (Hz) по режимам: FM / SSB / AM ----

    val fmSteps = listOf(10_000L, 50_000L, 100_000L, 200_000L, 1_000_000L)
    val ssbSteps = listOf(10L, 25L, 50L, 100L, 500L, 1_000L, 5_000L, 9_000L, 10_000L)
    val amSteps = listOf(1_000L, 5_000L, 9_000L, 10_000L, 50_000L, 100_000L, 1_000_000L)

    /** Шаги для режима; FM отдельно, SSB (LSB/USB) и AM. */
    fun stepsFor(mode: String): List<Long> = when (mode) {
        "FM" -> fmSteps
        "AM" -> amSteps
        else -> ssbSteps
    }

    /** Подпись шага как в прошивке ("10k", "1k", "100", ...). */
    fun stepDesc(stepHz: Long): String = when {
        stepHz >= 1_000_000 -> "${stepHz / 1_000_000}M"
        stepHz >= 1_000 -> "${stepHz / 1_000}k"
        else -> "$stepHz"
    }

    /** Найти шаг по подписи из монитора ("10k", "1k", "100"). */
    fun stepFromDesc(desc: String, mode: String): Long? {
        val d = desc.trim()
        val list = stepsFor(mode)
        list.firstOrNull { stepDesc(it) == d }?.let { return it }
        // запасной путь: голое число
        return d.toLongOrNull()?.takeIf { it in list }
    }

    // ---- полосы по режимам ----

    val fmBandwidths = listOf("Auto", "110k", "84k", "60k", "40k")
    val ssbBandwidths = listOf("0.5k", "1.0k", "1.2k", "2.2k", "3.0k", "4.0k")
    val amBandwidths = listOf("1.0k", "1.8k", "2.0k", "2.5k", "3.0k", "4.0k", "6.0k")

    fun bandwidthsFor(mode: String): List<String> = when (mode) {
        "FM" -> fmBandwidths
        "AM" -> amBandwidths
        else -> ssbBandwidths
    }

    // ---- режимы ----

    /** Все режимы в порядке прошивки: FM, LSB, USB, AM. */
    val modes = listOf("FM", "LSB", "USB", "AM")

    /**
     * FM не переключается на SSB/AM и обратно напрямую: setMode() в прошивке
     * запрещает смену типа (FM <-> не-FM). Переключение идёт через ALL.
     */
    fun canSwitchModeDirectly(from: String, to: String): Boolean =
        (from == "FM") == (to == "FM")

    // ---- помощники по частоте ----

    /** Диапазон, содержащий частоту (для прогноза band при F<Hz>). */
    fun bandFor(freqHz: Long, mode: String? = null): Band? {
        // приёмник ищет самый узкий подходящий диапазон, ALL — запасной
        val candidates = bands.filter { freqHz >= it.minHz && freqHz <= it.maxHz }
        if (candidates.isEmpty()) return null
        val typed = candidates.filter { mode == null || it.defaultMode == mode }
        val pool = typed.ifEmpty { candidates }
        // при равенстве ширины приоритет — режиму по умолчанию
        return pool.minByOrNull { it.maxHz - it.minHz }
    }

    /**
     * Найти диапазон по имени.
     *
     * Внимание: имя "15M" встречается в прошивке ДВАЖДЫ — 18.9–19.1 МГц (AM)
     * и 21.0–21.5 МГц (USB). Поэтому при поиске по имени можно получить не тот
     * диапазон; use preferHz, чтобы выбрать нужный.
     */
    fun bandByName(name: String, preferHz: Long = 0): Band? {
        val matches = bands.filter { it.name.equals(name, true) }
        if (matches.isEmpty()) return null
        if (matches.size == 1) return matches[0]
        // несколько диапазонов с одним именем — выбираем по частоте
        if (preferHz > 0) {
            matches.firstOrNull { inBand(preferHz, it) }?.let { return it }
        }
        return matches[0]
    }

    /** Все диапазоны с указанным именем (для одинаковых имён вроде 15M). */
    fun bandsByName(name: String): List<Band> = bands.filter { it.name.equals(name, true) }

    /** Частота внутри диапазона? */
    fun inBand(freqHz: Long, band: Band): Boolean = freqHz >= band.minHz && freqHz <= band.maxHz

    /**
     * Шаг округления частоты в зависимости от режима:
     * FM кратен 10 кГц, AM — 1 кГц, SSB — 1 Гц.
     */
    fun resolutionFor(mode: String): Long = when (mode) {
        "FM" -> 10_000L
        "AM" -> 1_000L
        else -> 1L
    }

    /** Округлить частоту под разрешение режима. */
    fun quantize(freqHz: Long, mode: String): Long {
        val r = resolutionFor(mode)
        return freqHz / r * r
    }

    /** Человекочитаемая полоса (Гц) по подписи из монитора. */
    fun bandwidthHz(desc: String): Long = when (desc.trim()) {
        "Auto" -> 0
        "110k" -> 110_000
        "84k" -> 84_000
        "60k" -> 60_000
        "40k" -> 40_000
        "0.5k" -> 500
        "1.0k" -> 1_000
        "1.2k" -> 1_200
        "2.2k" -> 2_200
        "3.0k" -> 3_000
        "4.0k" -> 4_000
        "1.8k" -> 1_800
        "2.0k" -> 2_000
        "2.5k" -> 2_500
        "6.0k" -> 6_000
        else -> 0
    }
}
