package com.rybinsklab.x5radio

import android.hardware.usb.UsbDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Минимальный esptool-клиент для прошивки ESP32-S3 по USB-кабелю.
 * Протокол и reset-последовательности соответствуют esptool v4.7
 * (loader.py / reset.py): SLIP-кадр <0x00, cmd, len:u16, chk:u32> + data,
 * ответ содержит status-байты 0x00 0x00 в конце.
 */
class EsptoolFlasher(
    private val usb: UsbLink,
    private val onLog: (String) -> Unit,
    private val onProgress: (Int) -> Unit,
) {

    companion object {
        const val SLIP_END = 0xC0
        const val SLIP_ESC = 0xDB
        const val SLIP_ESC_END = 0xDC
        const val SLIP_ESC_ESC = 0xDD

        const val ESP_FLASH_BEGIN = 0x02
        const val ESP_FLASH_DATA = 0x03
        const val ESP_FLASH_END = 0x04
        const val ESP_SYNC = 0x08
        const val ESP_SPI_ATTACH = 0x0D
        const val ESP_CHANGE_BAUDRATE = 0x0F

        const val BLOCK_SIZE = 0x400      // FLASH_WRITE_SIZE ROM ESP32
        const val FLASH_OFFSET = 0x10000  // app-раздел ATS Mini (-ota.bin)
    }

    private val inBuf = java.io.ByteArrayOutputStream()

    /**
     * Вход в download mode через USB-Serial-JTAG.
     * Точная последовательность esptool USBJTAGSerialReset (v4.7 reset.py):
     * (0,0) → (1,0) IO0 → (1,1) reset → (0,1) → (0,0). Состояние (1,1) обязательно:
     * одновременная смена DTR+RTS без него USJ-периферия может пропустить.
     */
    private suspend fun usjResetToBootloader(delayMs: Long = 100) = withContext(Dispatchers.IO) {
        suspend fun step(dtr: Boolean, rts: Boolean, ms: Long) {
            usb.setLineState(dtr, rts)
            delay(ms)
        }
        step(false, false, 100) // idle
        step(true, false, delayMs)   // IO0 (BOOT) низко
        step(true, true, 30)         // EN низко при IO0 низко — вход в bootloader
        step(false, true, delayMs)   // EN высоко (выход из reset), IO0 отпускаем
        step(false, false, 20)
        onLog("USJ reset в download mode выполнен")
    }

    /** Переоткрыть USB после reset (устройство пере-энумеруется). */
    private suspend fun reopenDevice(): Boolean {
        usb.close()
        delay(400)
        val d = usb.findDevice() ?: return false
        return usb.open(d)
    }

    private suspend fun usjHardReset() = withContext(Dispatchers.IO) {
        usb.setLineState(false, true) // EN низко
        delay(120)
        usb.setLineState(false, false)
    }

    private fun checksum(data: ByteArray): Int {
        var c = 0xEF.toByte()
        for (b in data) c = (c.toInt() xor b.toInt()).toByte()
        return c.toInt() and 0xFF
    }

    private fun slipEncode(frame: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(frame.size + 8)
        out.write(SLIP_END)
        for (b in frame) {
            when (b.toInt() and 0xFF) {
                SLIP_END -> { out.write(SLIP_ESC); out.write(SLIP_ESC_END) }
                SLIP_ESC -> { out.write(SLIP_ESC); out.write(SLIP_ESC_ESC) }
                else -> out.write(b.toInt() and 0xFF)
            }
        }
        out.write(SLIP_END)
        return out.toByteArray()
    }

    /** Собирает один SLIP-кадр из потока чтения; null по таймауту. */
    private suspend fun readSlipFrame(timeoutMs: Int): ByteArray? = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            while (inBuf.size() > 0) {
                val bytes = inBuf.toByteArray()
                val end = bytes.indexOf(SLIP_END.toByte())
                if (end >= 0) {
                    val head = bytes.copyOfRange(0, end)
                    val rest = bytes.copyOfRange(end + 1, bytes.size)
                    inBuf.reset()
                    inBuf.write(rest, 0, rest.size)
                    // разворачиваем escape
                    val out = java.io.ByteArrayOutputStream(head.size)
                    var i = 0
                    while (i < head.size) {
                        val b = head[i].toInt() and 0xFF
                        if (b == SLIP_ESC && i + 1 < head.size) {
                            i++
                            when (head[i].toInt() and 0xFF) {
                                SLIP_ESC_END -> out.write(SLIP_END)
                                SLIP_ESC_ESC -> out.write(SLIP_ESC)
                            }
                        } else out.write(b)
                        i++
                    }
                    return@withContext out.toByteArray()
                }
            }
            if (System.currentTimeMillis() > deadline) return@withContext null
            val chunk = usb.read(100) ?: continue
            inBuf.write(chunk, 0, chunk.size)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    private fun ByteArray.indexOf(b: Byte): Int {
        for (i in indices) if (this[i] == b) return i
        return -1
    }

    /** Отправить команду и дождаться ответа. Возвращает data ответа или null. */
    private suspend fun command(cmd: Int, data: ByteArray, needChk: Boolean, timeoutMs: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            val chk = if (needChk) checksum(data) else 0
            val header = byteArrayOf(
                0x00, cmd.toByte(),
                (data.size and 0xFF).toByte(), ((data.size shr 8) and 0xFF).toByte(),
                (chk and 0xFF).toByte(), 0, 0, 0
            )
            usb.write(slipEncode(header + data))
            // ответ может прийти не первым кадром (хвосты SYNC-ответов) — фильтруем по cmd
            var attempts = 0
            while (attempts++ < 8) {
                val frame = readSlipFrame(timeoutMs) ?: run {
                    onLog("таймаут ответа на команду 0x${cmd.toString(16)}")
                    return@withContext null
                }
                if (frame.size < 10) continue
                if ((frame[1].toInt() and 0xFF) != cmd) continue
                // статус — последние 2 байта
                val st0 = frame[frame.size - 2].toInt() and 0xFF
                val st1 = frame[frame.size - 1].toInt() and 0xFF
                if (st0 != 0) {
                    onLog("ошибка команды 0x${cmd.toString(16)}: статус $st0 ($st1)")
                    return@withContext null
                }
                return@withContext frame
            }
            null
        }

    private suspend fun syncOnce(): Boolean {
        inBuf.reset() // чистый буфер перед каждой попыткой
        val payload = byteArrayOf(0x07, 0x07, 0x12, 0x20) + ByteArray(32) { 0x55 }
        var sentBytes = 0
        repeat(6) {
            val header = byteArrayOf(
                0x00, ESP_SYNC.toByte(),
                (payload.size and 0xFF).toByte(), ((payload.size shr 8) and 0xFF).toByte(),
                0, 0, 0, 0
            )
            val pkt = slipEncode(header + payload)
            sentBytes += usb.write(pkt)
            delay(20)
        }
        onLog("sync: отправлено $sentBytes байт, читаю ответ…")
        // ждём ответ
        var ok = false
        var attempts = 0
        var firstFrame: ByteArray? = null
        while (attempts++ < 12) {
            val frame = readSlipFrame(300) ?: break
            if (firstFrame == null) {
                firstFrame = frame
                val hex = frame.take(24).joinToString(" ") { "%02X".format(it) }
                onLog("sync: ответ ${frame.size} байт: $hex${if (frame.size > 24) "…" else ""}")
            }
            if (frame.size >= 10 && (frame[1].toInt() and 0xFF) == ESP_SYNC) {
                ok = true
                break
            }
        }
        if (!ok) {
            if (firstFrame == null) onLog("sync: ответа нет вообще — загрузчик не проснулся")
            return false
        }
        // 7 пустых SYNC, поглощая ответы
        repeat(7) {
            val header = byteArrayOf(
                0x00, ESP_SYNC.toByte(), 0, 0, 0, 0, 0, 0
            )
            usb.write(slipEncode(header))
            delay(10)
        }
        repeat(14) {
            readSlipFrame(60) ?: return@repeat
        }
        return true
    }

    /**
     * Прошить firmwareBytes на FLASH_OFFSET по USB. Ожидает открытый и
     * разрешённый UsbLink. Выбрасывает IllegalStateException с сообщением.
     */
    suspend fun flash(firmwareBytes: ByteArray, targetBaud: Int = 460800) = withContext(Dispatchers.IO) {
        val dev: UsbDevice = usb.device ?: usb.findDevice()
        ?: throw IllegalStateException("Приёмник не найден по USB. Подключите кабель type-C↔type-C и повторите")

        if (!usb.isOpen()) {
            if (!usb.open(dev)) throw IllegalStateException("Не удалось открыть USB-устройство (кабель/разъём)")
        }

        // --- вход в download mode ---
        usb.close() // чистый старт: никакого параллельного чтения
        delay(200)
        if (dev.vendorId == UsbLink.ESPRESSIF_VID) {
            // Стратегия 1 (надёжная для ESP32-S3 USJ): «1200 baud touch» —
            // SET_LINE_CODING со скоростью 1200 аппаратно сбрасывает чип в download mode.
            if (!usb.isOpen()) usb.open(dev)
            usb.setLineState(true, true)
            usb.setBaud(1200)
            delay(700)
            usb.close()
            delay(300)
            if (!reopenDevice()) {
                throw IllegalStateException(
                    "Загрузчик не появился на USB. Зажмите кнопку BOOT на плате при включении приёмника и повторите"
                )
            }
            usb.setBaud(115200)
            usb.setLineState(true, true) // DTR активен для data-path
        } else {
            // внешние UART: classic reset (DTR/RTS)
            if (!usb.isOpen()) usb.open(dev)
            usb.setLineState(false, false); delay(50)
            usb.setLineState(true, true)
            usb.setLineState(false, true); delay(100)
            usb.setLineState(true, false); delay(50)
            usb.setLineState(false, false)
        }
        delay(80)

        // --- синхронизация ---
        onLog("Синхронизация с загрузчиком…")
        var synced = false
        for (attempt in 1..10) {
            if (syncOnce()) { synced = true; break }
            onLog("sync попытка $attempt не прошла, повтор…")
            if (dev.vendorId == UsbLink.ESPRESSIF_VID) {
                if (attempt == 5) {
                    // вторая стратегия: USJ DTR/RTS-последовательность
                    onLog("пробую USJ DTR/RTS reset…")
                    usjResetToBootloader(delayMs = 50)
                    delay(400)
                    reopenDevice()
                    usb.setBaud(115200)
                } else {
                    delay(400)
                    reopenDevice()
                    usb.setBaud(115200)
                }
            }
            delay(150)
        }
        if (!synced) {
            throw IllegalStateException(
                "Загрузчик не отвечает. Подсказка: удерживайте кнопку BOOT на плате при включении приёмника и повторите"
            )
        }
        onLog("Загрузчик ответил — в режиме прошивки")

        // --- скорость ---
        // Специально НЕ меняю скорость: USJ CDC виртуален, а CHANGE_BAUDRATE
        // на части ROM рассинхронизирует поток. 115200 стабильно (1.8 МБ ≈ 3 мин).
        usb.setBaud(115200)

        // --- SPI flash attach ---
        if (command(ESP_SPI_ATTACH, byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0), false, 3000) == null) {
            throw IllegalStateException("SPI_ATTACH отклонён загрузчиком")
        }

        // --- flash_begin ---
        val size = firmwareBytes.size
        val numBlocks = (size + BLOCK_SIZE - 1) / BLOCK_SIZE
        onLog("Стираю и готовлю ${size / 1024} КБ по 0x${Integer.toHexString(FLASH_OFFSET)} ($numBlocks блоков)…")
        val begin = le32quad(size, numBlocks, BLOCK_SIZE, FLASH_OFFSET)
        val beginOk = command(ESP_FLASH_BEGIN, begin, true, 240_000) != null
        if (!beginOk) throw IllegalStateException("FLASH_BEGIN не принят (таймаут стирания)")
        onLog("Стирание завершено, пишу…")

        // --- flash_data ---
        var seq = 0
        var off = 0
        while (off < size) {
            val len = minOf(BLOCK_SIZE, size - off)
            val block = firmwareBytes.copyOfRange(off, off + len)
            val padded = if (len < BLOCK_SIZE) block + ByteArray(BLOCK_SIZE - len) else block
            val hdr = le32quad(padded.size, seq, 0, 0)
            var written = false
            var retries = 0
            while (!written && retries < 3) {
                val res = command(ESP_FLASH_DATA, hdr + padded, true, 10_000)
                if (res != null) written = true
                else {
                    retries++
                    onLog("блок $seq не принят (попытка $retries), повтор…")
                    if (retries >= 3) throw IllegalStateException("Ошибка записи блока $seq после $retries попыток")
                }
            }
            off += len
            seq++
            onProgress((seq * 100L / numBlocks).toInt().coerceIn(0, 100))
        }

        // --- flash_end: перезапуск приложения ---
        command(ESP_FLASH_END, le32quad(0, 0, 0, 0).copyOfRange(0, 4), false, 5000)
        onProgress(100)
        onLog("Готово! Прошивка записана, приёмник перезагружается")
        delay(600)
        usb.close()
    }

    /** Быстрый пересинк после смены скорости (меньше попыток). */
    private suspend fun syncOnceQuick(): Boolean {
        val payload = byteArrayOf(0x07, 0x07, 0x12, 0x20) + ByteArray(32) { 0x55 }
        val header = byteArrayOf(
            0x00, ESP_SYNC.toByte(),
            (payload.size and 0xFF).toByte(), ((payload.size shr 8) and 0xFF).toByte(),
            0, 0, 0, 0
        )
        repeat(3) { usb.write(slipEncode(header + payload)); delay(10) }
        var attempts = 0
        while (attempts++ < 6) {
            val frame = readSlipFrame(150) ?: return false
            if (frame.size >= 10 && (frame[1].toInt() and 0xFF) == ESP_SYNC) return true
        }
        return false
    }

    private fun le32pair(a: Int, b: Int): ByteArray = byteArrayOf(
        (a and 0xFF).toByte(), ((a shr 8) and 0xFF).toByte(),
        ((a shr 16) and 0xFF).toByte(), ((a shr 24) and 0xFF).toByte(),
        (b and 0xFF).toByte(), ((b shr 8) and 0xFF).toByte(),
        ((b shr 16) and 0xFF).toByte(), ((b shr 24) and 0xFF).toByte(),
    )

    private fun le32quad(a: Int, b: Int, c: Int, d: Int): ByteArray = le32pair(a, b) + le32pair(c, d)
}
