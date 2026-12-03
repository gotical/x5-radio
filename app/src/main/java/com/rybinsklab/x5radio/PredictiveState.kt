package com.rybinsklab.x5radio

/**
 * Предиктивный слой состояния приёмника.
 *
 * Статус по BLE приходит ~1 раз в секунду (а после ускорения канала —
 * 10–20 раз в секунду, но всё равно с задержкой). Пользователь жмёт кнопки
 * быстрее, чем приёмник отвечает. Чтобы интерфейс не «откатывался»,
 * приложение ведёт локальную модель: сразу применяет действие к предсказанию,
 * а потом сверяет его с реальным статусом.
 *
 * Модель повторяет логику прошивки (ats-mini/Menu.cpp): границы диапазонов,
 * список шагов, переключение режимов и полос.
 */
class PredictiveState {

    /** Что приложение считает текущим (может опережать приёмник на 1 такт). */
    data class Model(
        val freqHz: Long = 0,
        val band: String = "",
        val mode: String = "",
        val step: String = "",
        val bw: String = "",
        val agc: Int = 0,
        val volume: Int = 0,
        val bfo: Int = 0,
        val rssi: Int = 0,
        val snr: Int = 0,
        val voltage: Double = 0.0,
        val known: Boolean = false,
    )

    var model: Model = Model()
        private set

    /** Метка времени последнего подтверждения статусом. */
    private var confirmedAt: Long = 0L

    /** Последний подтверждённый статус — эталон для сверки. */
    private var confirmed: Protocol.RadioStatus? = null

    /** Превью-изменение, ещё не подтверждённое приёмником. */
    private var pending: Model? = null

    /** Состояние ДО превью — нужно, чтобы отличить «приёмник ещё не применил» от «применил другое». */
    private var pendingBase: Model? = null

    // -------------------------------------------------------------- слияние

    /**
     * Пришёл настоящий статус приёмника: сверяем с превью.
     *
     * Три случая:
     *  1) статус совпал с превью — действие применено, превью подтверждено;
     *  2) статус совпал с состоянием ДО действия — приёмник ещё не успел,
     *     превью остаётся (пользователь жал дальше);
     *  3) не совпал ни с тем — приёмник в другом состоянии, откатываемся.
     */
    fun onStatus(st: Protocol.RadioStatus) {
        confirmed = st
        confirmedAt = System.currentTimeMillis()
        val p = pending
        val base = pendingBase
        if (p != null) {
            val actual = fromStatus(st)
            when {
                matches(p, actual) -> { pending = null; pendingBase = null }
                base != null && matches(base, actual) -> { /* приёмник отстаёт — держим превью */ }
                else -> { pending = null; pendingBase = null }
            }
        }
        model = fromStatus(st)
    }

    /** Сравнение по значимым полям (частота с учётом округления режима). */
    private fun matches(a: Model, b: Model): Boolean {
        if (a.mode != b.mode) return false
        if (a.freqHz != b.freqHz) {
            // в SSB приёмник округляет до сетки 1 Гц, в AM до 1 кГц, FM до 10 кГц
            val r = Bands.resolutionFor(b.mode)
            if (a.freqHz / r != b.freqHz / r) return false
        }
        return true
    }

    private fun fromStatus(st: Protocol.RadioStatus) = Model(
        freqHz = st.freqHz,
        band = st.band,
        mode = st.mode,
        step = st.step,
        bw = st.bw,
        agc = st.agc,
        volume = st.volume,
        bfo = st.bfo,
        rssi = st.rssi,
        snr = st.snr,
        voltage = st.voltage,
        known = true,
    )

    /**
     * Текущее отображаемое состояние: превью, если оно «свежее»,
     * иначе — подтверждённый статус.
     */
    fun current(): Model = pending ?: model

    /**
     * Превью считается актуальным, пока не пришло подтверждение.
     * Через 3 с молчания показываем правду — чтобы приёмник не «потерялся».
     */
    private fun pendingIsFresh(): Boolean =
        pending != null && (System.currentTimeMillis() - confirmedAt) < 3000

    fun display(): Model = if (pendingIsFresh()) pending!! else model

    // -------------------------------------------------------------- действия

    /** Применить действие локально (оптимистично) и вернуть предсказание. */
    private fun preview(block: (Model) -> Model) {
        val base = display()
        pendingBase = base
        pending = block(base)
    }

    /** Тюнинг вверх/вниз на шаг. */
    fun tuneUp(): Long = tune(+1)

    fun tuneDown(): Long = tune(-1)

    private fun tune(dir: Int): Long {
        var result = 0L
        preview { m ->
            val step = Bands.stepFromDesc(m.step, m.mode) ?: defaultStepFor(m.mode)
            val next = m.freqHz + dir * step
            val band = Bands.bandFor(next, m.mode)
            val clamped = band?.let { next.coerceIn(it.minHz, it.maxHz) } ?: next
            result = clamped
            m.copy(freqHz = clamped, band = band?.name ?: m.band)
        }
        return result
    }

    private fun defaultStepFor(mode: String): Long = when (mode) {
        "FM" -> 100_000L
        "AM" -> 5_000L
        else -> 1_000L
    }

    /** Установка частоты: подбор диапазона и режима по прошивке. */
    fun setFrequency(hz: Long): Long {
        var result = hz
        preview { m ->
            val band = Bands.bandFor(hz, m.mode)
            val mode = when {
                band == null -> m.mode
                m.mode == "FM" -> "FM"
                band.defaultMode == "FM" -> "FM"
                else -> band.defaultMode
            }
            val q = Bands.quantize(hz, mode)
            val targetBand = band?.name ?: m.band
            result = q
            m.copy(
                freqHz = q,
                band = targetBand,
                mode = mode,
                // при смене режима прошивка ставит шаг и полосу по умолчанию
                step = if (mode != m.mode) Bands.stepDesc(defaultStepIdxFor(mode)) else m.step,
                bw = if (mode != m.mode) defaultBwFor(mode) else m.bw,
            )
        }
        return result
    }

    /** Смена режима: в прошивке FM <-> не-FM запрещён напрямую. */
    fun modeNext(): String {
        var result = model.mode
        preview { m ->
            val idx = Bands.modes.indexOf(m.mode).takeIf { it >= 0 } ?: 0
            var n = (idx + 1) % Bands.modes.size
            // FM не смежный с SSB/AM: прошивка doMode пропускает FM
            if (m.mode == "FM") {
                // из FM уходим в AM/SSB только если это допустимо для диапазона
                n = nextNonFm(m)
            } else {
                // из AM/SSB можно уйти в FM, если диапазон FM-типа
                n = if (n == 0 && m.band == "VHF") 0 else n
            }
            result = Bands.modes[n]
            m.copy(
                mode = Bands.modes[n],
                step = Bands.stepDesc(defaultStepIdxFor(Bands.modes[n])),
                bw = defaultBwFor(Bands.modes[n]),
            )
        }
        return result
    }

    private fun nextNonFm(m: Model): Int {
        // порядок прошивки: FM, LSB, USB, AM — из FM идём по кругу, пропуская FM
        var n = 1
        while (n < Bands.modes.size && Bands.modes[n] == "FM") n++
        return if (n >= Bands.modes.size) 3 else n
    }

    /** Смена режима в обратную сторону. */
    fun modePrev(): String {
        var result = ""
        preview { m ->
            val idx = Bands.modes.indexOf(m.mode).takeIf { it >= 0 } ?: 0
            var n = (idx - 1 + Bands.modes.size) % Bands.modes.size
            if (m.mode != "FM" && n == 0 && m.band != "VHF") {
                // из AM/SSB в FM уходим только на FM-диапазон (VHF)
                n = if (m.band == "VHF") 0 else 3
            }
            result = Bands.modes[n]
            m.copy(
                mode = Bands.modes[n],
                step = Bands.stepDesc(defaultStepIdxFor(Bands.modes[n])),
                bw = defaultBwFor(Bands.modes[n]),
            )
        }
        return result
    }

    /** Смена шага: циклический перебор шагов режима. */
    fun stepUp(): String {
        var result = ""
        preview { m ->
            val list = Bands.stepsFor(m.mode)
            val cur = Bands.stepFromDesc(m.step, m.mode)
            val idx = cur?.let { list.indexOf(it) } ?: -1
            val n = (idx + 1) % list.size
            result = Bands.stepDesc(list[n])
            m.copy(step = result)
        }
        return result
    }

    fun stepDown(): String {
        var result = ""
        preview { m ->
            val list = Bands.stepsFor(m.mode)
            val cur = Bands.stepFromDesc(m.step, m.mode)
            val idx = cur?.let { list.indexOf(it) } ?: 0
            val n = (idx - 1 + list.size) % list.size
            result = Bands.stepDesc(list[n])
            m.copy(step = result)
        }
        return result
    }

    /** Смена полосы: циклический перебор полос режима. */
    fun bwUp(): String {
        var result = ""
        preview { m ->
            val list = Bands.bandwidthsFor(m.mode)
            val idx = list.indexOf(m.bw)
            val n = (idx + 1) % list.size
            result = list[n]
            m.copy(bw = result)
        }
        return result
    }

    fun bwDown(): String {
        var result = ""
        preview { m ->
            val list = Bands.bandwidthsFor(m.mode)
            val idx = list.indexOf(m.bw).let { if (it < 0) 0 else it }
            val n = (idx - 1 + list.size) % list.size
            result = list[n]
            m.copy(bw = result)
        }
        return result
    }

    /** AGC/аттенюатор: индекс вверх/вниз (пределы зависят от режима). */
    fun agcUp(): Int {
        var result = 0
        preview { m ->
            val max = agcMaxFor(m.mode)
            result = (m.agc + 1).coerceAtMost(max)
            m.copy(agc = result)
        }
        return result
    }

    fun agcDown(): Int {
        var result = 0
        preview { m ->
            result = (m.agc - 1).coerceAtLeast(0)
            m.copy(agc = result)
        }
        return result
    }

    private fun agcMaxFor(mode: String): Int = when (mode) {
        "FM" -> 27
        "AM" -> 37
        else -> 1
    }

    /** Громкость 0..63. */
    fun volume(target: Int): Int {
        var result = target
        preview { m ->
            result = target.coerceIn(0, 63)
            m.copy(volume = result)
        }
        return result
    }

    /** Диапазон: вверх/вниз по таблице прошивки. */
    fun bandUp(): String {
        var result = ""
        preview { m ->
            val idx = Bands.bands.indexOfFirst { it.name == m.band }
            val n = (idx + 1).mod(Bands.bands.size)
            val b = Bands.bands[n]
            result = b.name
            m.copy(
                band = b.name,
                mode = b.defaultMode,
                freqHz = m.freqHz.coerceIn(b.minHz, b.maxHz),
                step = Bands.stepDesc(defaultStepIdxFor(b.defaultMode)),
                bw = defaultBwFor(b.defaultMode),
            )
        }
        return result
    }

    fun bandDown(): String {
        var result = ""
        preview { m ->
            val idx = Bands.bands.indexOfFirst { it.name == m.band }
            val n = (idx - 1 + Bands.bands.size).mod(Bands.bands.size)
            val b = Bands.bands[n]
            result = b.name
            m.copy(
                band = b.name,
                mode = b.defaultMode,
                freqHz = m.freqHz.coerceIn(b.minHz, b.maxHz),
                step = Bands.stepDesc(defaultStepIdxFor(b.defaultMode)),
                bw = defaultBwFor(b.defaultMode),
            )
        }
        return result
    }

    /** Индекс шага по умолчанию (defaultStepIdx из прошивки): FM=2, SSB=5, AM=1. */
    private fun defaultStepIdxFor(mode: String): Long = when (mode) {
        "FM" -> Bands.fmSteps[2]
        "AM" -> Bands.amSteps[1]
        else -> Bands.ssbSteps[5]
    }

    /** Полоса по умолчанию (defaultBwIdx): всегда первый элемент списка. */
    private fun defaultBwFor(mode: String): String =
        Bands.bandwidthsFor(mode).firstOrNull() ?: "Auto"

    /** Сбросить превью (например, при разрыве связи). */
    fun reset() {
        pending = null
        pendingBase = null
    }
}
