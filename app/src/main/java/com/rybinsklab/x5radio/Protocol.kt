package com.rybinsklab.x5radio

/**
 * Ad hoc-протокол приёмника ATS Mini / X5Mmini (esp32-si4732/ats-mini, docs/source/remote.md).
 *
 * Команды — ASCII, завершение LF:
 *  R/r  энкодер вверх/вниз      e/E  клик/короткое нажатие
 *  V/v  громкость ±             B/b  диапазон ±
 *  M/m  модуляция ±             S/s  шаг ±
 *  W/w  полоса ±                A/a  AGC/Атт ±
 *  L/l  подсветка ±             I/i  калибровка ±
 *  O/o  сон вкл/выкл            t    монитор (лог) вкл/выкл
 *  C/c  скриншот hex/bin        $    слоты памяти
 *  #NN,BAND,FREQ,MODE[,NAME]    записать слот памяти
 *  F<Hz>                        установить частоту в границах текущего диапазона
 *
 * Монитор (включается 't' после подключения) шлёт строки CSV из 15 полей:
 *  VER,freq,bfo,cal,band,mode,step,bw,agc,volume,rssi,snr,cap,voltage,seq
 *  freq: FM = единицы 10 кГц, AM/SSB = кГц; в SSB частота экрана = freq*1000 + bfo.
 */
object Protocol {

    data class RadioStatus(
        val fw: Int = 0,
        val freqUnits: Int = 0,
        val bfo: Int = 0,
        val cal: Int = 0,
        val band: String = "",
        val mode: String = "",
        val step: String = "",
        val bw: String = "",
        val agc: Int = 0,
        val volume: Int = 0,
        val rssi: Int = 0,
        val snr: Int = 0,
        val cap: Int = 0,
        val voltage: Double = 0.0,
        val seq: Int = 0,
    ) {
        /** Частота в герцах для отображения. */
        val freqHz: Long
            get() = if (mode == "FM") freqUnits * 10_000L else freqUnits * 1_000L + bfo

        val isSsb: Boolean get() = mode == "LSB" || mode == "USB"
    }

    data class MemorySlot(val index: Int, val band: String, val freqHz: Long, val mode: String, val name: String)

    /** Разбор строки монитора; null, если строка не статус. */
    fun parseStatus(line: String): RadioStatus? {
        val f = line.split(',')
        if (f.size != 15) return null
        val nums = IntArray(15)
        for (i in listOf(0, 1, 2, 3, 8, 9, 10, 11, 12, 14)) {
            nums[i] = f[i].trim().toIntOrNull() ?: return null
        }
        return RadioStatus(
            fw = nums[0], freqUnits = nums[1], bfo = nums[2], cal = nums[3],
            band = f[4].trim(), mode = f[5].trim(), step = f[6].trim(), bw = f[7].trim(),
            agc = nums[8], volume = nums[9], rssi = nums[10], snr = nums[11], cap = nums[12],
            voltage = f[13].trim().toDoubleOrNull() ?: 0.0, seq = nums[14],
        )
    }

    /** Разбор строки слота памяти: "#NN,BAND,FREQ,MODE[,NAME]". */
    fun parseMemory(line: String): MemorySlot? {
        if (!line.startsWith("#")) return null
        val f = line.split(',')
        if (f.size < 4) return null
        val idx = f[0].drop(1).trim().toIntOrNull() ?: return null
        val freq = f[2].trim().toLongOrNull() ?: return null
        val name = if (f.size >= 5) f.subList(4, f.size).joinToString(",").trim() else ""
        return MemorySlot(idx, f[1].trim(), freq, f[3].trim(), name)
    }

    /** Является ли строка сообщением об ошибке приёмника ("Error: ..."). */
    fun isError(line: String): Boolean = line.startsWith("Error:")

    /**
     * Декодирование бинарного BMP-скриншота ('c'): RGB565 bitfields, 54-байтный заголовок,
     * строки снизу вверх, пиксели little-endian u16. Возвращает ARGB-интенты сверху вниз.
     */
    fun decodeScreenshotBmp(data: ByteArray): IntArray? {
        if (data.size < 54 || data[0] != 'B'.code.toByte() || data[1] != 'M'.code.toByte()) return null
        val w = u16le(data, 18)
        val h = u16le(data, 22)
        val offset = u32le(data, 10)
        val need = offset.toLong() + w.toLong() * h.toLong() * 2L
        if (w <= 0 || h <= 0 || data.size < need) return null
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val srcRow = offset + (h - 1 - y) * w * 2 // BMP: нижняя строка первая
            for (x in 0 until w) {
                val v = (data[srcRow + x * 2].toInt() and 0xFF) or
                        ((data[srcRow + x * 2 + 1].toInt() and 0xFF) shl 8)
                val r = ((v shr 11) and 0x1F) * 255 / 31
                val g = ((v shr 5) and 0x3F) * 255 / 63
                val b = (v and 0x1F) * 255 / 31
                px[y * w + x] = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
            }
        }
        return px
    }

    /** Ожидаемый размер BMP-скриншота по его заголовку (или null, если заголовок ещё не пришёл). */
    fun screenshotExpectedSize(data: ByteArray): Int? {
        if (data.size < 6 || data[0] != 'B'.code.toByte() || data[1] != 'M'.code.toByte()) return null
        return u32le(data, 2)
    }

    fun screenshotWidth(data: ByteArray): Int =
        if (data.size >= 26) u16le(data, 18) else 0

    fun screenshotHeight(data: ByteArray): Int =
        if (data.size >= 26) u16le(data, 22) else 0

    private fun u16le(d: ByteArray, off: Int): Int =
        (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)

    private fun u32le(d: ByteArray, off: Int): Int =
        (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8) or
                ((d[off + 2].toInt() and 0xFF) shl 16) or ((d[off + 3].toInt() and 0xFF) shl 24)
}
