package com.rybinsklab.x5radio

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class ScanPeak(val freqKhz: Int, val rssi: Int, val snr: Int)

class RadioViewModel(context: Context) : ViewModel() {

    private val appContext = context.applicationContext
    val link = BleLink(appContext)

    /** Локальная БД: пресеты пользователя и эфир-лог. */
    private val db = RadioDb(appContext)

    /** Предиктивная модель состояния — убирает задержку в секунду. */
    private val predictor = PredictiveState()

    private val _status = MutableStateFlow<Protocol.RadioStatus?>(null)
    val status: StateFlow<Protocol.RadioStatus?> = _status

    /** Отображаемое состояние: превью + подтверждённый статус. */
    private val _display = MutableStateFlow(PredictiveState.Model())
    val display: StateFlow<PredictiveState.Model> = _display

    private val _slots = MutableStateFlow<List<Protocol.MemorySlot>>(emptyList())
    val slots: StateFlow<List<Protocol.MemorySlot>> = _slots

    private val _screenshot = MutableStateFlow<Bitmap?>(null)
    val screenshot: StateFlow<Bitmap?> = _screenshot

    private val _shotProgress = MutableStateFlow(0)
    val shotProgress: StateFlow<Int> = _shotProgress

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast

    private val _monitorOn = MutableStateFlow(false)
    val monitorOn: StateFlow<Boolean> = _monitorOn

    private val _diagLog = MutableStateFlow<List<String>>(emptyList())
    val diagLog: StateFlow<List<String>> = _diagLog
    private fun diag(msg: String) {
        _diagLog.update { list ->
            val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date()) + "  " + msg
            (list + line).takeLast(250)
        }
    }

    /** Порог RSSI/SNR для «пиков» сканера. */
    val scanThreshold = MutableStateFlow(30)

    private val lines = StringBuilder()
    private var shotBuf = ByteArray(0)
    private var collectingShot = false
    private var lastStatusAt = 0L
    private var watchdog: Job? = null
    private var autoShot: Job? = null
    private var lastMonitorToggle = 0L

    val foundDevices = link.devices
    val linkState = link.state
    val connectedName = link.connectedName

    // ---------- EiBi ----------

    private val _eibi = MutableStateFlow<List<Eibi.Entry>>(emptyList())
    val eibi: StateFlow<List<Eibi.Entry>> = _eibi

    private val _eibiLoading = MutableStateFlow(false)
    val eibiLoading: StateFlow<Boolean> = _eibiLoading

    // ---------- SDR-каталог ----------

    private val _sdr = MutableStateFlow<List<SdrEntry>>(emptyList())
    val sdr: StateFlow<List<SdrEntry>> = _sdr

    private val _sdrLoading = MutableStateFlow(false)
    val sdrLoading: StateFlow<Boolean> = _sdrLoading

    // ---------- умные рекомендации ----------

    /** Солнечные индексы (SFI/Kp/условия) — кэш hamqsl. */
    private val _solar = MutableStateFlow<SmartEngine.Solar?>(null)
    val solar: StateFlow<SmartEngine.Solar?> = _solar

    /** Топ диапазонов «что слушать сейчас». */
    private val _smartRecs = MutableStateFlow<List<SmartEngine.Rec>>(emptyList())
    val smartRecs: StateFlow<List<SmartEngine.Rec>> = _smartRecs

    /** Сводка «почему сейчас так» одной строкой. */
    private val _smartHeadline = MutableStateFlow("")
    val smartHeadline: StateFlow<String> = _smartHeadline

    /**
     * Пересчитать рекомендации: солнце (кэш 1 ч) + время суток + координаты.
     * Лёгкая операция — можно дёргать хоть каждую минуту.
     */
    fun refreshSmart() {
        viewModelScope.launch(Dispatchers.IO) {
            val s = SmartEngine.obtain(appContext)
            _solar.value = s
            _smartRecs.value = SmartEngine.recommendations(lat, lon, s)
            _smartHeadline.value = SmartEngine.headline(lat, lon, s)
        }
    }

    // ---------- сканер ----------

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private val _scanProgress = MutableStateFlow(0)
    val scanProgress: StateFlow<Int> = _scanProgress

    /** Диапазон сканирования (имя диапазона приёмника) — для UI. */
    private val _scanBand = MutableStateFlow("")
    val scanBand: StateFlow<String> = _scanBand

    /** Режим сканирования — для UI. */
    private val _scanMode = MutableStateFlow("")
    val scanMode: StateFlow<String> = _scanMode

    private val _peaks = MutableStateFlow<List<ScanPeak>>(emptyList())
    val peaks: StateFlow<List<ScanPeak>> = _peaks

    private var scanJob: Job? = null

    // ---------- прошивка ----------

    private val _releases = MutableStateFlow<List<Firmware.Release>>(emptyList())
    val releases: StateFlow<List<Firmware.Release>> = _releases

    private val _fwBusy = MutableStateFlow<String?>(null) // текст текущего действия
    val fwBusy: StateFlow<String?> = _fwBusy

    private val _fwProgress = MutableStateFlow(0)
    val fwProgress: StateFlow<Int> = _fwProgress

    // ---------- ИИ ----------

    private val _aiAnswer = MutableStateFlow<String?>(null)
    val aiAnswer: StateFlow<String?> = _aiAnswer

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy

    // ---------- прошивка по USB-кабелю ----------

    val usbLink = UsbLink(appContext)

    private val _usbBusy = MutableStateFlow<String?>(null)
    val usbBusy: StateFlow<String?> = _usbBusy

    private val _usbProgress = MutableStateFlow(0)
    val usbProgress: StateFlow<Int> = _usbProgress

    private val _usbLog = MutableStateFlow<List<String>>(emptyList())
    val usbLog: StateFlow<List<String>> = _usbLog

    init {
        usbLink.logger = { msg ->
            diag(msg)
            _usbLog.update { (it + msg).takeLast(120) }
        }
    }

    // ---------- управление радио по USB (Ad hoc через CDC-serial) ----------

    private val _usbRadioConnected = MutableStateFlow(false)
    val usbRadioConnected: StateFlow<Boolean> = _usbRadioConnected

    private var usbRxJob: Job? = null

    /** Подключить управление по USB-кабелю (На приёмнике: USB Port → Ad hoc). */
    fun connectUsbRadio() {
        if (_usbRadioConnected.value) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dev = usbLink.findDevice()
                    ?: error("USB-устройство не найдено — подключите приёмник кабелем")
                if (!usbLink.ensurePermission(dev)) error("Разрешение на USB не выдано")
                if (!usbLink.open(dev)) error("Не удалось открыть USB-устройство")
                usbLink.setBaud(115200)
                usbLink.setLineState(true, false) // DTR active — без него некоторые CDC молчат
                _usbRadioConnected.value = true
                diag("USB-радио подключено (${dev.vendorId.toString(16)}:${dev.productId.toString(16)})")
                usbRxJob?.cancel()
                usbRxJob = viewModelScope.launch(Dispatchers.IO) {
                    while (isActive && _usbRadioConnected.value) {
                        val chunk = usbLink.read(120) ?: continue
                        handleChunk(chunk)
                    }
                }
                delay(400)
                send("t") // включить монитор
            }.onFailure { e -> notify("USB: ${e.message}") }
        }
    }

    fun disconnectUsbRadio() {
        _usbRadioConnected.value = false
        usbRxJob?.cancel()
        usbLink.close()
        diag("USB-радио отключено")
    }

    /** Есть ли ESP32/UART-устройство на USB. */
    fun usbDevicePresent(): Boolean = usbLink.findDevice() != null

    /**
     * Автоопределение способа прошивки: по OTG-кабелю → USB,
     * если приёмник подключен по BLE → WiFi; иначе пусть выберет сам.
     */
    fun suggestedFlashMethod(): String = when {
        usbLink.findDevice() != null -> "usb"
        link.state.value == LinkState.CONNECTED -> "wifi"
        else -> "ask"
    }

    /** Прошить выбранный файл (.bin) по USB-кабелю: download mode → запись → перезагрузка. */
    fun flashUsb(uri: android.net.Uri) {
        if (_usbBusy.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Файл не прочитан")
                val name = uri.lastPathSegment ?: "firmware.bin"
                flashUsbBytes(bytes, name)
            }.fold(
                onSuccess = { _usbBusy.value = null; notify("USB-прошивка завершена успешно") },
                onFailure = { e ->
                    _usbBusy.value = null
                    _usbProgress.value = 0
                    notify("USB: ${e.message}")
                    diag("USB ошибка: ${e.message}")
                }
            )
        }
    }

    /** Скачивает прошивку из репозитория и сразу шьёт по USB. */
    fun flashUsbFromUrl(url: String, filename: String) {
        if (_usbBusy.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (_usbRadioConnected.value) disconnectUsbRadio()
                _usbBusy.value = "Скачиваю $filename…"
                _usbProgress.value = 0
                val (code, data) = Net.httpGet(url, timeoutMs = 120000)
                if (code !in 200..299 || data.isEmpty()) error("Скачивание не удалось (HTTP $code)")
                flashUsbBytes(data, filename)
            }.fold(
                onSuccess = { _usbBusy.value = null; notify("USB-прошивка завершена успешно") },
                onFailure = { e ->
                    _usbBusy.value = null
                    _usbProgress.value = 0
                    notify("USB: ${e.message}")
                    diag("USB ошибка: ${e.message}")
                }
            )
        }
    }

    // ---------- поиск приёмника в WiFi-сети ----------

    private val _netScanning = MutableStateFlow(false)
    val netScanning: StateFlow<Boolean> = _netScanning

    private val _netFound = MutableStateFlow<List<NetworkScanner.FoundHost>>(emptyList())
    val netFound: StateFlow<List<NetworkScanner.FoundHost>> = _netFound

    /** mDNS + HTTP-скан подсети: ищем страницу /update приёмника. */
    fun scanNetwork() {
        if (_netScanning.value) return
        _netScanning.value = true
        _netFound.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            val found = runCatching { NetworkScanner.findAll(appContext) }.getOrDefault(emptyList())
            _netFound.value = found
            _netScanning.value = false
            withContextMain(
                if (found.isEmpty()) "Приёмник в сети не найден — включите приёмник в WiFi и повторите"
                else "Найдено: " + found.joinToString(", ") { it.ip }
            )
        }
    }

    private suspend fun flashUsbBytes(bytes: ByteArray, name: String) {
        // обязательно гасим активную USB-радио-сессию: её reader ворует ответы загрузчика
        if (_usbRadioConnected.value) {
            disconnectUsbRadio()
            delay(400)
        }
        _usbBusy.value = "Подготовка: $name (${bytes.size / 1024} КБ)…"
        _usbProgress.value = 0
        val dev = usbLink.findDevice()
            ?: error("Приёмник не найден на USB — подключите кабель type-C↔type-C")
        if (!usbLink.ensurePermission(dev)) error("Разрешение на USB не выдано")
        _usbBusy.value = "Вхожу в режим загрузчика…"
        val flasher = EsptoolFlasher(usbLink, onLog = { msg ->
            _usbLog.update { (it + msg).takeLast(120) }
        }, onProgress = { p -> _usbProgress.value = p })
        flasher.flash(bytes)
    }

    // ---------- библиотека прошивок: скачивание → сохранение → выбор способа ----------

    data class SavedFw(val name: String, val file: java.io.File, val size: Long)

    private val _savedFw = MutableStateFlow<List<SavedFw>>(emptyList())
    val savedFw: StateFlow<List<SavedFw>> = _savedFw

    private val _dlBusy = MutableStateFlow<String?>(null)
    val dlBusy: StateFlow<String?> = _dlBusy

    private val _dlProgress = MutableStateFlow(0)
    val dlProgress: StateFlow<Int> = _dlProgress

    private fun fwDir(): java.io.File = java.io.File(appContext.filesDir, "firmware").apply { mkdirs() }

    fun refreshSavedFw() {
        _savedFw.value = fwDir().listFiles()
            ?.map { SavedFw(it.name, it, it.length()) }
            ?.sortedByDescending { it.file.lastModified() }
            ?: emptyList()
    }

    fun savedFwExists(name: String): Boolean = java.io.File(fwDir(), name).exists()

    /** Скачивает .bin из репозитория и сохраняет в библиотеку (без прошивки). */
    fun downloadFirmware(url: String, name: String) {
        if (_dlBusy.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                _dlBusy.value = "Скачиваю $name…"
                _dlProgress.value = 0
                val out = java.io.File(fwDir(), name)
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 180000
                conn.setRequestProperty("User-Agent", "RyblabX5Radio/1.4 (Android)")
                val code = conn.responseCode
                if (code !in 200..299) { conn.disconnect(); error("HTTP $code") }
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    out.outputStream().use { os ->
                        val buf = ByteArray(32 * 1024)
                        var acc = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            os.write(buf, 0, n)
                            acc += n
                            if (total > 0) _dlProgress.value = ((acc * 100) / total).toInt().coerceIn(0, 100)
                        }
                    }
                }
                conn.disconnect()
                refreshSavedFw()
            }.fold(
                onSuccess = {
                    _dlBusy.value = null
                    _dlProgress.value = 0
                    notify("Прошивка сохранена в библиотеку")
                },
                onFailure = { e ->
                    _dlBusy.value = null
                    _dlProgress.value = 0
                    notify("Скачивание: ${e.message}")
                }
            )
        }
    }

    /** Файл с телефона → в библиотеку прошивок. */
    fun importFwFromUri(uri: android.net.Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val name = (uri.lastPathSegment ?: "firmware.bin").substringAfterLast('/')
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Файл не прочитан")
                java.io.File(fwDir(), name).writeBytes(bytes)
                refreshSavedFw()
            }.fold(
                onSuccess = { notify("Файл добавлен в библиотеку") },
                onFailure = { err -> notify("Импорт: ${err.message}") }
            )
        }
    }

    fun deleteSavedFw(f: SavedFw) {
        f.file.delete()
        refreshSavedFw()
    }

    /** Прошить сохранённый файл: method = "usb" | "wifi". */
    fun flashSaved(f: SavedFw, method: String, ip: String, variant: String) {
        when (method) {
            "usb" -> viewModelScope.launch(Dispatchers.IO) {
                runCatching { flashUsbBytes(f.file.readBytes(), f.name) }
                    .onSuccess { _usbBusy.value = null; notify("USB-прошивка завершена успешно") }
                    .onFailure { e ->
                        _usbBusy.value = null; _usbProgress.value = 0
                        notify("USB: ${e.message}"); diag("USB ошибка: ${e.message}")
                    }
            }
            else -> viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val base = if (ip.startsWith("http")) ip.trimEnd('/') else "http://" + ip.trimEnd('/')
                    val bytes = f.file.readBytes()
                    _fwBusy.value = "Загружаю ${f.name} (${bytes.size / 1024} КБ) на $base…"
                    _fwProgress.value = 0
                    val (code, resp) = Net.httpPostFirmware(base, f.name, bytes) { p -> _fwProgress.value = p }
                    _fwBusy.value = null
                    if (code in 200..299) notify("Прошивка отправлена! Приёмник перезагрузится")
                    else if (code == 404) notify(
                        "HTTP 404: у текущей прошивки приёмника нет OTA-страницы (появилась в новых версиях). " +
                                "Обновите приёмник по USB-кабелю — после этого WiFi-OTA заработает."
                    )
                    else notify("OTA ошибка HTTP $code: " + resp.toString(Charsets.UTF_8).take(200))
                }.onFailure { e ->
                    _fwBusy.value = null
                    notify("WiFi: ${e.message}")
                }
            }
        }
    }

    // координаты (по умолчанию — Рыбинск; перезаписываются GPS пользователя)
    var lat: Double = 58.053199
    var lon: Double = 38.762105
        private set

    /**
     * Определить местоположение пользователя: last known location по всем
     * провайдерам, при пустом результате — активный GPS-запрос до 8 с.
     */
    fun refreshGpsLocation() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val lm = appContext.getSystemService(Context.LOCATION_SERVICE)
                    as android.location.LocationManager
                var best: android.location.Location? = null
                for (p in listOf(
                    android.location.LocationManager.GPS_PROVIDER,
                    android.location.LocationManager.NETWORK_PROVIDER,
                    android.location.LocationManager.PASSIVE_PROVIDER,
                )) {
                    try {
                        val l = lm.getLastKnownLocation(p) ?: continue
                        if (best == null || l.accuracy < (best?.accuracy ?: Float.MAX_VALUE)) best = l
                    } catch (_: SecurityException) { /* нет разрешения */ }
                }
                if (best == null) {
                    val listener = android.location.LocationListener { }
                    try {
                        lm.requestLocationUpdates(
                            android.location.LocationManager.GPS_PROVIDER, 1000L, 0f,
                            listener, android.os.Looper.getMainLooper()
                        )
                        var waited = 0
                        while (best == null && waited < 8000) {
                            delay(500); waited += 500
                            best = try { lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER) } catch (_: Exception) { null }
                        }
                        lm.removeUpdates(listener)
                    } catch (_: Exception) { }
                }
                best?.let {
                    lat = it.latitude
                    lon = it.longitude
                    withContextMain("Местоположение определено: %.4f, %.4f".format(lat, lon))
                    refreshSmart() // координаты изменились — пересчитать рекомендации
                } ?: withContextMain("GPS недоступен — использую координаты по умолчанию")
            }.onFailure { withContextMain("GPS: ${it.message}") }
        }
    }

    private val adapter
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter

    init {
        link.logger = { msg -> diag(msg) }
        viewModelScope.launch(Dispatchers.IO) {
            link.rx.collect { chunk -> handleChunk(chunk) }
        }
        // умные рекомендации: раз в минуту (время суток едет само)
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                refreshSmart()
                delay(60_000)
            }
        }
        // дренаж очереди записи: гарантирует доставку команд
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                if (link.isOpen()) link.flushPending()
                delay(60)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            var prevState = LinkState.IDLE
            link.state.collect { st ->
                if (st == LinkState.CONNECTED) {
                    lines.setLength(0)
                    lastStatusAt = System.currentTimeMillis()
                    predictor.reset()
                    startMonitorWatchdog()
                    diag("подключено, включаю монитор")
                    send("t")
                } else {
                    watchdog?.cancel()
                    autoShot?.cancel()
                    predictor.reset()
                    if (st == LinkState.DISCONNECTED) {
                        _toast.value = if (prevState == LinkState.CONNECTED) "Соединение потеряно"
                        else "Не удалось подключиться. Выключите/включите Bluetooth на приёмнике и повторите"
                        _monitorOn.value = false
                        diag(if (prevState == LinkState.CONNECTED) "обрыв соединения" else "подключение не состоялось")
                    }
                }
                prevState = st
            }
        }
        loadEibiCache()
    }

    // ---------- подключение ----------

    fun scan() {
        val a = adapter ?: run { _toast.value = "Bluetooth недоступен"; return }
        if (!a.isEnabled) { _toast.value = "Включите Bluetooth"; return }
        link.startScan()
    }

    fun stopScan() = link.stopScan()

    fun connect(address: String) {
        val a = adapter ?: return
        if (!a.isEnabled) { _toast.value = "Включите Bluetooth"; return }
        link.connect(a.getRemoteDevice(address))
    }

    fun disconnect() = link.disconnect()

    /** Разорвать оба транспорта (BLE и USB). */
    fun disconnectAll() {
        link.disconnect()
        disconnectUsbRadio()
    }

    // ---------- монитор ----------

    private fun startMonitorWatchdog() {
        watchdog?.cancel()
        watchdog = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(2500)
                val silent = System.currentTimeMillis() - lastStatusAt > 2600
                if (silent && link.isOpen() &&
                    System.currentTimeMillis() - lastMonitorToggle > 3000
                ) {
                    lastMonitorToggle = System.currentTimeMillis()
                    link.sendLine("t")
                    delay(1500)
                    if (System.currentTimeMillis() - lastStatusAt < 1500) _monitorOn.value = true
                } else if (!silent) {
                    _monitorOn.value = true
                }
            }
        }
    }

    // ---------- приём данных ----------

    private fun handleChunk(chunk: ByteArray) {
        if (collectingShot) {
            shotBuf += chunk
            // перед BMP могут остаться хвосты статусных строк — отрезаем всё до сигнатуры "BM"
            if (shotBuf.size > 2 && !(shotBuf[0] == 'B'.code.toByte() && shotBuf[1] == 'M'.code.toByte())) {
                val idx = indexOfBm(shotBuf)
                if (idx > 0) shotBuf = shotBuf.copyOfRange(idx, shotBuf.size)
                else if (shotBuf.size > 4096) shotBuf = shotBuf.copyOfRange(shotBuf.size - 2, shotBuf.size)
            }
            val expected = Protocol.screenshotExpectedSize(shotBuf)
            _shotProgress.value = expected?.let { (shotBuf.size * 100 / it).coerceAtMost(100) } ?: 0
            if (expected != null && shotBuf.size >= expected) {
                collectingShot = false
                val px = Protocol.decodeScreenshotBmp(shotBuf)
                if (px != null) {
                    val w = Protocol.screenshotWidth(shotBuf)
                    val h = Protocol.screenshotHeight(shotBuf)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.setPixels(px, 0, w, 0, 0, w, h)
                    _screenshot.value = bmp
                    diag("скриншот получен: ${shotBuf.size} байт")
                } else {
                    _toast.value = "Скриншот не декодирован"
                    diag("скриншот: декодирование не удалось (${shotBuf.size} байт)")
                }
                shotBuf = ByteArray(0)
                _shotProgress.value = 0
            }
            return
        }

        for (b in chunk) {
            when (b.toInt()) {
                '\n'.code -> { processLine(lines.toString()); lines.setLength(0) }
                '\r'.code -> {}
                else -> lines.append(b.toChar())
            }
        }
    }

    private fun indexOfBm(d: ByteArray): Int {
        for (i in 0 until d.size - 1) {
            if (d[i] == 'B'.code.toByte() && d[i + 1] == 'M'.code.toByte()) return i
        }
        return -1
    }

    private fun processLine(line: String) {
        if (line.isBlank()) return
        Protocol.parseStatus(line)?.let { st ->
            // ВАЖНО: пики скана здесь НЕ собираются. Раньше каждая статусная
            // строка во время скана писалась как пик с текущей частотой
            // приёмника — при ходьбе по диапазонам в результаты попадал мусор
            // с чужих частот (3850 кГц из соседнего диапазона и т.п.).
            // Пики добавляет только цикл startScan, с проверкой частоты.
            _status.value = st
            // предиктивная модель: подтверждаем превью реальным статусом
            val prevFreq = _display.value.freqHz
            predictor.onStatus(st)
            publishDisplay()
            // история частот: запоминаем фактические переходы (для Undo)
            if (st.freqHz != prevFreq && prevFreq > 0) pushUndo(st.freqHz)
            lastStatusAt = System.currentTimeMillis()
            _errorCount.set(0)
            // эфир-лог: пишем только при смене частоты/режима/диапазона
            logCurrentStatus(st)
            // авто-отход при пропадании сигнала
            checkAutoFlee(st)
            // виджет на рабочем столе
            RadioWidgetProvider.update(appContext, (st.freqHz / 1000).toInt(), st.mode, st.band)
            return
        }
        Protocol.parseMemory(line)?.let { slot ->
            _slots.update { list ->
                (list.filter { it.index != slot.index } + slot).sortedBy { it.index }
            }
            return
        }
        if (Protocol.isError(line)) {
            _errorCount.incrementAndGet()
            _toast.value = line.removePrefix("Error:").trim()
            return
        }
    }

    /** Счётчик ошибок приёмника: для быстрого выхода из goToHz при "out of range". */
    private val _errorCount = java.util.concurrent.atomic.AtomicInteger(0)

    // ---------- команды ----------

    /**
     * Маршрутизация команд: USB (Ad hoc по CDC) если подключён, иначе BLE.
     *
     * Флаг usbRadioConnected означает «радио слушает USB», поэтому BLE-команды
     * в этот момент уходят в пустоту. Чтобы два канала не работали одновременно
     * и статусы не смешивались, используется общий мьютекс: пока открыт один
     * транспорт, второй молчит.
     */
    private val transportLock = Any()

    /** Какой транспорт сейчас активен (для UI и диагностики). */
    private val _activeTransport = MutableStateFlow<String>("—")
    val activeTransport: StateFlow<String> = _activeTransport

    private fun send(cmd: String) {
        synchronized(transportLock) {
            if (_usbRadioConnected.value) {
                usbLink.write((cmd + "\n").toByteArray(Charsets.US_ASCII))
                _activeTransport.value = "USB"
            } else {
                link.sendLine(cmd)
                _activeTransport.value = "BLE"
            }
        }
    }

    // ---------- предиктивный UI ----------

    /** Обновить отображаемую модель (вызывается после каждого превью). */
    private fun publishDisplay() {
        _display.value = predictor.display()
    }

    fun tuneUp() {
        predictor.tuneUp(); publishDisplay(); send("R")
    }

    fun tuneDown() {
        predictor.tuneDown(); publishDisplay(); send("r")
    }

    /** Клик энкодера приёмника (короткое нажатие). */
    fun click() = send("e")

    /** Short press энкодера (длинное нажатие). */
    fun shortPress() = send("E")

    fun bandUp() { predictor.bandUp(); publishDisplay(); send("B") }
    fun bandDown() { predictor.bandDown(); publishDisplay(); send("b") }
    fun modeNext() { predictor.modeNext(); publishDisplay(); send("M") }
    fun modePrev() { predictor.modePrev(); publishDisplay(); send("m") }
    fun stepUp() { predictor.stepUp(); publishDisplay(); send("S") }
    fun stepDown() { predictor.stepDown(); publishDisplay(); send("s") }
    fun bwUp() { predictor.bwUp(); publishDisplay(); send("W") }
    fun bwDown() { predictor.bwDown(); publishDisplay(); send("w") }
    fun agcUp() { predictor.agcUp(); publishDisplay(); send("A") }
    fun agcDown() { predictor.agcDown(); publishDisplay(); send("a") }
    fun backlightUp() = send("L")
    fun backlightDown() = send("l")

    /** Калибровка BFO: +10 Гц (в SSB меняет частоту на 10 Гц). */
    fun calUp() = send("I")

    /** Калибровка BFO: −10 Гц. */
    fun calDown() = send("i")

    fun sleep(on: Boolean) = send(if (on) "O" else "o")

    /**
     * Прямой ввод частоты: команда F<Hz>.
     *
     * F работает только внутри текущего диапазона, поэтому сначала
     * подбираем диапазон — иначе приёмник ответит «out of range».
     */
    fun setFrequency(hz: Long) {
        predictor.setFrequency(hz)
        publishDisplay()
        pushUndo(hz)
        viewModelScope.launch(Dispatchers.IO) {
            val ok = goToHzBlocking(hz)
            if (!ok) {
                withContextMain(
                    "Не удалось перейти на ${hz / 1000} кГц — частота вне диапазонов приёмника"
                )
            }
        }
    }

    /** Перейти на частоту с автоподбором диапазона (B/b) при необходимости. */
    fun goToKhz(khz: Int) {
        goToHz(khz * 1000L)
    }

    fun goToHz(hz: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = goToHzBlocking(hz)
            if (!ok) {
                val target = if (hz >= 100_000) "${hz / 1000} кГц" else "$hz кГц"
                withContextMain("Не удалось перейти на $target — приёмник не принимает эту частоту (вне его диапазонов)")
            }
        }
    }

    private suspend fun withContextMain(msg: String) {
        kotlinx.coroutines.withContext(Dispatchers.Main) { _toast.value = msg }
    }

    /**
     * Переход к сохранённой станции: подбор диапазона по имени, затем частота.
     *
     * Имя слота хранит band приёмника, поэтому используем его напрямую —
     * это надёжнее, чем подбирать диапазон по частоте (в слоте может быть
     * частота вне диапазона, если прошивка её так записала).
     */
    fun goToSlot(slot: Protocol.MemorySlot) {
        viewModelScope.launch(Dispatchers.IO) {
            val st = _status.value ?: run { withContextMain("Нет статуса приёмника"); return@launch }
            if (st.band != slot.band) {
                if (!switchToBand(slot.band, slot.freqHz)) {
                    withContextMain("Диапазон ${slot.band} не найден у приёмника")
                    return@launch
                }
            }
            val ok = goToHzBlocking(slot.freqHz)
            if (!ok) {
                withContextMain("Не удалось перейти на ${slot.freqHz / 1000} кГц")
            }
        }
    }

    // ---------- громкость ----------

    /**
     * Слайдер громкости: локально применяем значение (UI откликается мгновенно),
     * а приёмнику докручиваем пошагово (V/v), сверяясь со статусом.
     */
    @Volatile private var volLocal: Int = -1
    @Volatile private var volTarget: Int = -1
    private var volJob: Job? = null

    fun setVolume(target: Int) {
        val t = target.coerceIn(0, 63)
        predictor.volume(t)
        publishDisplay()
        volTarget = t
        if (volJob?.isActive == true) return // активный цикл сам дойдёт до новой цели
        volJob = viewModelScope.launch(Dispatchers.IO) {
            var lastSendAt = 0L
            while (isActive) {
                val tgt = volTarget
                if (tgt < 0) break
                val st = _status.value
                val now = System.currentTimeMillis()
                if (st != null && volLocal >= 0) {
                    val drift = st.volume - volLocal
                    if (Math.abs(drift) >= 6 || now - lastSendAt > 600) {
                        volLocal = st.volume // истина от приёмника
                    }
                }
                if (volLocal < 0) volLocal = st?.volume ?: tgt
                if (volLocal == tgt) {
                    // дожидаюсь подтверждения статусом (или 1.5 с тишины)
                    if (st == null || st.volume == tgt || now - lastSendAt > 1500) break
                } else if (now - lastSendAt >= 60) {
                    send(if (volLocal < tgt) "V" else "v")
                    volLocal += if (volLocal < tgt) 1 else -1
                    lastSendAt = System.currentTimeMillis()
                }
                delay(15)
            }
            volTarget = -1
        }
    }

    // ---------- история частот (undo) ----------

    private val freqHistory = ArrayDeque<Long>()
    private var undoPos = -1

    /** Запомнить частоту для «вернуться назад». */
    private fun pushUndo(hz: Long) {
        if (freqHistory.isEmpty() || freqHistory.last() != hz) {
            freqHistory.addLast(hz)
            if (freqHistory.size > 20) freqHistory.removeFirst()
        }
        undoPos = freqHistory.size - 1
    }

    /** Есть ли куда вернуться. */
    fun canUndo(): Boolean = undoPos > 0

    /** Вернуться на предыдущую частоту. */
    fun undoFrequency() {
        if (!canUndo()) {
            notify("Некуда возвращаться")
            return
        }
        undoPos--
        val hz = freqHistory[undoPos]
        notify("Возврат на ${hz / 1000} кГц")
        setFrequency(hz)
    }

    // ---------- авто-BFO ----------

    private val _bfoBusy = MutableStateFlow(false)
    val bfoBusy: StateFlow<Boolean> = _bfoBusy

    private val _bfoResult = MutableStateFlow<String?>(null)
    val bfoResult: StateFlow<String?> = _bfoResult

    /**
     * Авто-BFO: перебираем калибровку (команда I/i, шаг 10 Гц) в диапазоне
     * ±MAX_CAL (2000 Гц) и выбираем значение с максимальным RSSI/SNR.
     *
     * Приёмник умеет калибровать BFO только в SSB (USB/LSB) — в остальных
     * режимах команда игнорируется, поэтому там сразу отвечаем «не поддерживается».
     */
    fun autoBfo() {
        val st = _status.value
        if (st == null) { notify("Нет статуса приёмника"); return }
        if (!st.isSsb) {
            notify("Авто-BFO работает только в SSB (USB/LSB)")
            return
        }
        if (_bfoBusy.value) return
        _bfoBusy.value = true
        _bfoResult.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val base = st.bfo
                var bestCal = base
                var bestScore = -1.0
                var bestRssi = st.rssi
                var bestSnr = st.snr
                // 21 точка: от -1000 до +1000 Гц шагом 100 Гц (10 нажатий I/i)
                for (i in -10..10) {
                    if (!isActive) return@launch
                    val targetCal = base + i * 100
                    // доводим калибровку до нужного значения относительно базы
                    applyCalDelta(targetCal - base)
                    delay(260)
                    val cur = _status.value ?: continue
                    val score = cur.rssi.toDouble() + cur.snr * 2.0
                    if (score > bestScore) {
                        bestScore = score
                        bestCal = targetCal
                        bestRssi = cur.rssi
                        bestSnr = cur.snr
                    }
                }
                // возвращаем лучшее значение
                applyCalDelta(bestCal - base)
                delay(300)
                _bfoResult.value = "Лучший BFO: $bestCal Гц (S$bestRssi · SNR$bestSnr)"
                withContextMain("Авто-BFO: $bestCal Гц, S$bestRssi")
            } finally {
                _bfoBusy.value = false
            }
        }
    }

    /** Сдвинуть калибровку на d (Гц), шаг прошивки — 10 Гц на нажатие. */
    private suspend fun applyCalDelta(d: Int) {
        val presses = d / 10
        if (presses == 0) return
        val cmd = if (presses > 0) "I" else "i"
        repeat(kotlin.math.abs(presses)) {
            send(cmd)
            delay(45)
        }
    }

    // ---------- батарея в процентах ----------

    /**
     * Напряжение → проценты. Li-ion: 4.2 В = 100 %, 3.0 В = 0 %.
     */
    fun batteryPercent(voltage: Double): Int =
        (((voltage - 3.0) / (4.2 - 3.0)) * 100).toInt().coerceIn(0, 100)

    // ---------- эфир-лог ----------

    private val _logRows = MutableStateFlow<List<LogRow>>(emptyList())
    val logRows: StateFlow<List<LogRow>> = _logRows

    private val _logCount = MutableStateFlow(0L)
    val logCount: StateFlow<Long> = _logCount

    /** Последняя записанная точка — чтобы не писать одно и то же повторно. */
    private var lastLoggedKey: String = ""

    /** Записать точку эфир-лога (вызывается при смене частоты/режима). */
    private fun logCurrentStatus(st: Protocol.RadioStatus) {
        val key = "${st.freqHz}/${st.mode}/${st.band}"
        if (key == lastLoggedKey) return
        lastLoggedKey = key
        runCatching {
            db.log(
                ts = System.currentTimeMillis(),
                freqKhz = (st.freqHz / 1000).toInt(),
                band = st.band,
                mode = st.mode,
                rssi = st.rssi,
                snr = st.snr,
                volt = st.voltage,
                source = if (_usbRadioConnected.value) "usb" else "ble",
            )
        }
        refreshLog()
    }

    fun refreshLog() {
        viewModelScope.launch(Dispatchers.IO) {
            val rows = runCatching { db.recentLog(500) }.getOrDefault(emptyList())
            _logRows.value = rows
            _logCount.value = runCatching { db.logCount() }.getOrDefault(0)
        }
    }

    fun clearLog() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.clearLog() }
            lastLoggedKey = ""
            refreshLog()
            withContextMain("Эфир-лог очищен")
        }
    }

    /** Статистика по диапазонам: сколько времени/записей на каждый диапазон. */
    fun bandStats(): Map<String, Int> = runCatching { db.bandStats() }.getOrDefault(emptyMap())

    // ---------- пресеты пользователя ----------

    private val _presets = MutableStateFlow<List<Preset>>(emptyList())
    val presets: StateFlow<List<Preset>> = _presets

    fun refreshPresets() {
        viewModelScope.launch(Dispatchers.IO) {
            _presets.value = runCatching { db.allPresets() }.getOrDefault(emptyList())
        }
    }

    fun savePreset(
        id: Long?, freqKhz: Int, band: String, mode: String,
        name: String, tags: String, fav: Boolean, notes: String = "",
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                db.savePreset(id, freqKhz, band, mode, name, tags, fav, notes)
            }.onSuccess {
                refreshPresets()
                withContextMain(if (id == null) "Пресет сохранён" else "Пресет обновлён")
            }.onFailure { withContextMain("Ошибка сохранения: ${it.message}") }
        }
    }

    fun deletePreset(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.deletePreset(id) }
            refreshPresets()
        }
    }

    fun togglePresetFav(p: Preset) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.setFav(p.id, !p.fav) }
            refreshPresets()
        }
    }

    // ---------- спектрограмма (waterfall) ----------

    /** Точки измерений: (частота кГц, порядковый номер, RSSI). */
    private val _waterfall = MutableStateFlow<List<Triple<Int, Int, Int>>>(emptyList())
    val waterfall: StateFlow<List<Triple<Int, Int, Int>>> = _waterfall

    private var waterfallSeq = 0

    /** Добавить точку в спектрограмму (вызывается при сканировании). */
    private fun addWaterfall(freqKhz: Int, rssi: Int) {
        val list = _waterfall.value
        if (list.size > 4000) {
            // подрезаем начало, чтобы память не росла
            _waterfall.value = list.drop(list.size - 3000)
        }
        _waterfall.value = _waterfall.value + Triple(freqKhz, waterfallSeq++, rssi)
    }

    fun clearWaterfall() {
        _waterfall.value = emptyList()
        waterfallSeq = 0
    }

    /** Спектрограмма в CSV (для анализа во внешних программах). */
    fun buildWaterfallCsv(): String = buildString {
        appendLine("seq,freq_khz,rssi")
        _waterfall.value.forEach { (f, s, r) ->
            appendLine("$s,$f,$r")
        }
    }

    /** Локальный эфир-лог в CSV. */
    fun buildLogCsv(): String = buildString {
        appendLine("datetime,freq_khz,band,mode,rssi,snr,volt,source")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        _logRows.value.forEach { r ->
            appendLine(
                "${fmt.format(java.util.Date(r.ts))},${r.freqKhz},${r.band},${r.mode}," +
                    "${r.rssi},${r.snr},${r.volt},${r.source}"
            )
        }
    }

    // ---------- будильник по EiBi ----------

    /** Добавить будильник на станцию EiBi и запустить слежение. */
    fun addEibiAlarm(entry: Eibi.Entry) {
        val ctx = appContext
        viewModelScope.launch(Dispatchers.IO) {
            val alarm = MonitorService.Alarm(
                id = System.currentTimeMillis(),
                freqKhz = entry.freqKhz,
                station = entry.station,
                country = entry.country,
                mode = entry.mode,
                onUtc = entry.onUtc,
                offUtc = entry.offUtc,
                days = entry.days,
                enabled = true,
            )
            // сервис держит список будильников в своих prefs
            MonitorService.addAlarmStatic(ctx, alarm)
            runCatching {
                MonitorService.start(ctx)
            }.onFailure {
                withContextMain("Не удалось запустить слежение: ${it.message}")
                return@launch
            }
            withContextMain(
                "Будильник включён: ${entry.station} (${entry.freqKhz} кГц, ${entry.onText()} UTC)"
            )
        }
    }

    // ---------- авто-отход при слабом сигнале ----------

    private val _autoFleeEnabled = MutableStateFlow(false)
    val autoFleeEnabled: StateFlow<Boolean> = _autoFleeEnabled

    /** Минимальный RSSI, ниже которого включается авто-отход. */
    private val _autoFleeThreshold = MutableStateFlow(20)
    val autoFleeThreshold: StateFlow<Int> = _autoFleeThreshold

    private var weakSince = 0L
    private var fleeJob: Job? = null
    private var lastFleeFreq = 0L

    /** Включить/выключить режим «уйти на резервную частоту при пропадании сигнала». */
    fun setAutoFlee(enabled: Boolean) {
        _autoFleeEnabled.value = enabled
        if (!enabled) weakSince = 0L
    }

    /**
     * Контроль слабого сигнала: если RSSI держится ниже порога дольше 8 с,
     * приложение уходит на соседнюю частоту по шагу (ту же сетку) —
     * сигнал часто пропадает на «мёртвых» участках.
     */
    private fun checkAutoFlee(st: Protocol.RadioStatus) {
        if (!_autoFleeEnabled.value) return
        val thr = _autoFleeThreshold.value
        if (st.rssi < thr) {
            if (weakSince == 0L) weakSince = System.currentTimeMillis()
            if (System.currentTimeMillis() - weakSince > 8000) {
                weakSince = 0L
                if (st.freqHz == lastFleeFreq) return
                lastFleeFreq = st.freqHz
                // шаг вверх по сетке режима
                val step = Bands.stepFromDesc(st.step, st.mode) ?: 5_000L
                val target = st.freqHz + step * 10
                fleeJob?.cancel()
                fleeJob = viewModelScope.launch(Dispatchers.IO) {
                    withContextMain("Сигнал пропал — ухожу на ${target / 1000} кГц")
                    goToHzBlocking(target)
                }
            }
        } else {
            weakSince = 0L
        }
    }

    // ---------- онлайн-дневник находок ----------

    private val _onlineFindings = MutableStateFlow<List<FindingsApi.Finding>>(emptyList())
    val onlineFindings: StateFlow<List<FindingsApi.Finding>> = _onlineFindings

    private val _onlineLoading = MutableStateFlow(false)
    val onlineLoading: StateFlow<Boolean> = _onlineLoading

    private val _onlineTotal = MutableStateFlow(0)
    val onlineTotal: StateFlow<Int> = _onlineTotal

    /** Загрузить общий журнал находок с сервера. */
    fun refreshOnlineFindings() {
        if (_onlineLoading.value) return
        _onlineLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            FindingsApi.list(150).fold(
                onSuccess = { r ->
                    if (r.ok) {
                        _onlineFindings.value = r.findings
                        _onlineTotal.value = r.total
                    }
                },
                onFailure = {
                    withContextMain("Журнал недоступен: ${it.message}")
                }
            )
            _onlineLoading.value = false
        }
    }

    /**
     * Записать найденный сигнал: в слот памяти приёмника и/или в общий
     * онлайн-дневник.
     */
    fun recordFinding(
        slotIndex: Int,
        publishOnline: Boolean,
        onResult: (Boolean, String) -> Unit,
    ) {
        val st = _status.value
        val dm = _display.value
        val freqKhz = if (st != null) (st.freqHz / 1000).toInt() else (dm.freqHz / 1000).toInt()
        if (freqKhz <= 0) {
            onResult(false, "Нет данных о частоте")
            return
        }
        val mode = st?.mode ?: dm.mode
        val band = st?.band ?: dm.band
        val tz = java.util.TimeZone.getDefault().id

        viewModelScope.launch(Dispatchers.IO) {
            // 1) запись в слот приёмника
            val slotOk = if (st != null) {
                val safeName = "FIND".take(9)
                val freqUnits = if (st.mode == "FM") st.freqUnits * 10L else st.freqUnits * 1000L
                val freqHz = if (st.isSsb) freqUnits + st.bfo else freqUnits
                send("#$slotIndex,${st.band},$freqHz,${st.mode},$safeName")
                delay(400)
                refreshMemories()
                true
            } else false

            // 2) публикация в общий журнал
            var onlineOk = false
            var onlineMsg = ""
            if (publishOnline) {
                val res = FindingsApi.publish(
                    freqKhz = freqKhz,
                    mode = mode,
                    band = band,
                    lat = lat,
                    lon = lon,
                    tz = tz,
                    rssi = st?.rssi ?: 0,
                    snr = st?.snr ?: 0,
                )
                onlineOk = res.isSuccess && res.getOrNull()?.ok == true
                onlineMsg = if (onlineOk) "" else " (в журнал не вышло: ${res.exceptionOrNull()?.message ?: "ошибка сервера"})"
            }

            val parts = buildList {
                if (slotOk) add("слот $slotIndex записан")
                if (publishOnline) add(if (onlineOk) "опубликовано в журнале" else "публикация не удалась")
            }
            val msg = if (parts.isEmpty()) "Ничего не записано" else parts.joinToString(", ") + onlineMsg

            if (onlineOk) refreshOnlineFindings()
            onResult(slotOk || onlineOk, msg)
        }
    }

    /** Опубликовать запись из общего журнала у себя (копия в свой слот). */
    fun publishFindingFromOnline(f: FindingsApi.Finding) {
        viewModelScope.launch(Dispatchers.IO) {
            val st = _status.value ?: run {
                withContextMain("Нет статуса приёмника")
                return@launch
            }
            val safeName = "ONL".take(9)
            val freqUnits = if (st.mode == "FM") st.freqUnits * 10L else st.freqUnits * 1000L
            val freqHz = if (st.isSsb) freqUnits + st.bfo else freqUnits
            send("#1,${st.band},$freqHz,${st.mode},$safeName")
            delay(400)
            refreshMemories()
            withContextMain("Запись из журнала записана в слот 1")
        }
    }

    /**
     * Открыть координаты в любой установленной карте.
     *
     * Пробуем по очереди: geo: (любая карта), Google Maps, Яндекс.Карты.
     */
    fun openMap(ctx: android.content.Context, lat: Double, lon: Double) {
        val label = Uri.encode("Радионаходка")
        val candidates = listOf(
            "geo:$lat,$lon?q=$lat,$lon($label)",
            "google.navigation:q=$lat,$lon",
            "https://yandex.ru/maps/?ll=$lon,$lat&z=13&text=$label",
            "https://www.google.com/maps/search/?api=1&query=$lat,$lon",
        )
        for (url in candidates) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                return
            } catch (_: Exception) {
                // пробуем следующий вариант
            }
        }
        notify("Не найдено ни одного приложения карт")
    }

    // ---------- экспорт/импорт пресетов ----------

    @Serializable
    data class PresetBackup(
        val freqKhz: Int, val band: String, val mode: String,
        val name: String, val tags: String, val fav: Boolean, val notes: String,
    )

    /** Пресеты в JSON (для бэкапа и QR). */
    fun exportPresetsText(): String {
        val data = _presets.value.map {
            PresetBackup(it.freqKhz, it.band, it.mode, it.name, it.tags, it.fav, it.notes)
        }
        return backupJson.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(PresetBackup.serializer()), data
        )
    }

    /** Импорт пресетов из JSON. */
    fun importPresetsText(text: String) {
        val data = runCatching {
            backupJson.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(PresetBackup.serializer()), text
            )
        }.getOrElse {
            _toast.value = "Файл пресетов не распознан"
            return
        }
        if (data.isEmpty()) { _toast.value = "Файл пуст"; return }
        viewModelScope.launch(Dispatchers.IO) {
            data.forEach { p ->
                runCatching {
                    db.savePreset(
                        null, p.freqKhz, p.band, p.mode,
                        p.name, p.tags, p.fav, p.notes
                    )
                }
            }
            refreshPresets()
            withContextMain("Загружено пресетов: ${data.size}")
        }
    }

    // ---------- память ----------

    fun refreshMemories() {
        _slots.value = emptyList()
        send("$")
    }

    fun saveSlot(index: Int, name: String) {
        val st = _status.value ?: return
        val freqUnits = if (st.mode == "FM") st.freqUnits * 10L else st.freqUnits * 1000L
        val freqHz = if (st.isSsb) freqUnits + st.bfo else freqUnits
        val safeName = name.filter { it.code in 32..126 }.take(9)
        val cmd = if (safeName.isEmpty()) "#$index,${st.band},$freqHz,${st.mode},"
                  else "#$index,${st.band},$freqHz,${st.mode},$safeName"
        send(cmd)
        _toast.value = "Слот $index записан"
        viewModelScope.launch(Dispatchers.IO) {
            delay(500)
            refreshMemories()
        }
    }

    /** Удалить слот (частота 0 очищает). */
    fun deleteSlot(index: Int, band: String, mode: String) {
        send("#$index,$band,0,$mode,")
        _toast.value = "Слот $index очищен"
        viewModelScope.launch(Dispatchers.IO) {
            delay(500)
            refreshMemories()
        }
    }

    fun requestSlotsOnce() = send("$")

    fun notify(msg: String) { _toast.value = msg }

    /** Правка слота напрямую (частота кГц, режим, имя). */
    fun editSlot(slot: Protocol.MemorySlot, freqKhz: Int, mode: String, name: String) {
        val safeName = name.filter { it.code in 32..126 }.take(9)
        val cmd = "#${slot.index},${slot.band},${freqKhz * 1000L},$mode,$safeName"
        send(cmd)
        _toast.value = "Слот ${slot.index} обновлён"
        viewModelScope.launch(Dispatchers.IO) {
            delay(500)
            refreshMemories()
        }
    }

    // ---------- бэкап станций (JSON) ----------

    @Serializable
    data class SlotBackup(
        val slot: Int, val band: String, val freqHz: Long, val mode: String, val name: String
    )

    private val backupJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun exportSlotsText(): String {
        val data = _slots.value.map { SlotBackup(it.index, it.band, it.freqHz, it.mode, it.name) }
        return backupJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(SlotBackup.serializer()), data)
    }

    // ---------- облако (бэкап пресетов + слотов) ----------

    private val _cloudSnaps = MutableStateFlow<List<SyncApi.SnapshotInfo>>(emptyList())
    val cloudSnaps: StateFlow<List<SyncApi.SnapshotInfo>> = _cloudSnaps

    var cloudBusy: Boolean by androidx.compose.runtime.mutableStateOf(false)
        private set

    // делегаты для mutableStateOf (getValue/setValue)

    /** Собрать payload: пресеты + слоты одним JSON. */
    private fun buildSyncPayload(): String {
        val o = org.json.JSONObject()
        o.put("presets", exportPresetsText())
        o.put("slots", exportSlotsText())
        return o.toString()
    }

    /** Отправить снапшот этого устройства в облако. */
    fun cloudPush() {
        if (cloudBusy) return
        cloudBusy = true
        viewModelScope.launch(Dispatchers.IO) {
            val st = AppSettings.get(appContext)
            runCatching {
                val payload = buildSyncPayload()
                SyncApi.push(st.deviceId, st.deviceName, payload, _presets.value.size + _slots.value.size)
            }.onSuccess { withContextMain("Облако: отправлено (${_presets.value.size} пресетов + ${_slots.value.size} слотов)") }
                .onFailure { withContextMain("Облако: ${netErrMsg(it)}") }
            cloudBusy = false
        }
    }

    /** Обновить список снапшотов (всех устройств). */
    fun cloudRefreshList() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { SyncApi.list() }
                .onSuccess { _cloudSnaps.value = it }
                .onFailure { withContextMain("Облако: ${netErrMsg(it)}") }
        }
    }

    /** Скачать чужой (или свой) снапшот и импортировать пресеты + слоты. */
    fun cloudPull(deviceId: String) {
        if (cloudBusy) return
        cloudBusy = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val payload = SyncApi.pull(deviceId)
                val o = org.json.JSONObject(payload)
                val presets = o.optString("presets", "")
                val slots = o.optString("slots", "")
                if (presets.isNotBlank()) importPresetsText(presets)
                if (slots.isNotBlank()) importSlotsText(slots)
                presets.isBlank() && slots.isBlank()
            }.onSuccess { empty ->
                withContextMain(if (empty) "Снапшот пуст" else "Загружено из облака")
            }.onFailure { withContextMain("Облако: ${netErrMsg(it)}") }
            cloudBusy = false
        }
    }

    /** Применить бэкап: записать каждый слот обратно в приёмник. */
    fun importSlotsText(text: String) {
        val data = runCatching {
            backupJson.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(SlotBackup.serializer()), text
            )
        }.getOrElse { _toast.value = "Файл бэкапа не распознан"; return }
        if (data.isEmpty()) { _toast.value = "Бэкап пуст"; return }
        viewModelScope.launch(Dispatchers.IO) {
            for (s in data) {
                val name = if (s.name.isNotBlank()) ",${s.name}" else ","
                send("#${s.slot},${s.band},${s.freqHz},${s.mode}$name")
                delay(350)
            }
            delay(400)
            refreshMemories()
            withContextMain("Загружено слотов: ${data.size}")
        }
    }

    // ---------- EiBi ----------

    private fun eibiCacheFile(): File = File(appContext.filesDir, "eibi.txt")

    private fun loadEibiCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val f = eibiCacheFile()
            if (f.exists()) {
                val text = f.readText(Charsets.UTF_8)
                val parsed = runCatching { Eibi.parseTxt(text) }.getOrDefault(emptyList())
                if (parsed.isNotEmpty()) _eibi.value = parsed
            }
        }
    }

    /** Человекочитаемая причина сетевого сбоя (VPN, DNS, таймаут…). */
    private fun netErrMsg(e: Throwable): String = when {
        e is java.net.UnknownHostException ->
            "хост не найден — нет интернета или DNS режет (попробуй VPN или мобильный интернет)"
        e is java.net.ConnectException ->
            "соединение отклонено — этой сети путь до сервера закрыт (частая причина: VPN даёт зарубежный IP, а российский хостинг их режет — выключи VPN или включи мобильный интернет)"
        e is java.net.SocketTimeoutException -> "таймаут — сеть слишком медленная"
        else -> e.message ?: "ошибка сети"
    }

    fun refreshEibi() {
        _eibiLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { Net.httpGet(EBI_TXT_URL, timeoutMs = 30000) }
            result.fold(
                onSuccess = { (code, data) ->
                    if (code in 200..299 && data.size > 10000) {
                        val text = data.toString(Charsets.UTF_8)
                        val parsed = runCatching { Eibi.parseTxt(text) }.getOrDefault(emptyList())
                        if (parsed.isNotEmpty()) {
                            _eibi.value = parsed
                            runCatching { eibiCacheFile().writeText(text, Charsets.UTF_8) }
                            withContextMain("Расписание EiBi обновлено: ${parsed.size} станций")
                        } else withContextMain("Расписание получено, но не распознано (${data.size} байт)")
                    } else {
                        withContextMain("EiBi недоступен (HTTP $code) — проверьте интернет/VPN")
                    }
                },
                onFailure = { e -> withContextMain("EiBi недоступен: ${netErrMsg(e)}") }
            )
            _eibiLoading.value = false
        }
    }

    /** Ближайшие SDR-приёмники от координат. */
    fun refreshSdr() {
        _sdrLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { Net.httpGet(SdrCatalog.CATALOG_URL, timeoutMs = 30000) }
            result.fold(
                onSuccess = { (code, data) ->
                    val parsed = if (code in 200..299) SdrCatalog.parse(data) else emptyList()
                    if (parsed.isNotEmpty()) {
                        _sdr.value = parsed.sortedBy { it.distanceKm(lat, lon) }
                        withContextMain("Найдено SDR: ${parsed.size}")
                    } else {
                        withContextMain("Каталог WebSDR недоступен (HTTP $code)")
                    }
                },
                onFailure = { e -> withContextMain("Каталог недоступен: ${netErrMsg(e)}") }
            )
            _sdrLoading.value = false
        }
    }

    // ---------- сканер ----------

    private val _scanBuffer = ArrayList<ScanPeak>()

    /**
     * Скан диапазона.
     *
     * v1.7.2: скан живёт в ОДНОМ «транспортном» диапазоне приёмника — FM-скан
     * в VHF (64–108 МГц), всё остальное в ALL (0.15–30 МГц покрывает все КВ
     * полосы: 11M…90M, MW, любительские, CB). Внутри скана диапазоны НЕ
     * переключаются: устаревший статус (~1 с по BLE) превращал проверку
     * «частота вне диапазона» в бесконечную ходьбу по таблице — приёмник
     * скакал по диапазонам и скан сдавался.
     *
     * Порядок работы:
     *  1) один раз войти в транспортный диапазон (B/b с ожиданием смены);
     *  2) один раз выставить режим (M/m; из FM — через ALL);
     *  3) F&lt;Hz&gt; с шагом; если частота не подтвердилась — один раз
     *     вернуть транспортный диапазон и повторить F (без перебора узких
     *     диапазонов);
     *  4) записать RSSI/SNR в буфер и в спектрограмму.
     */
    fun startScan(
        fromKhz: Int,
        toKhz: Int,
        stepKhz: Int,
        settleMs: Long = 700,
        bandName: String = "",
        mode: String = "",
        autoTune: Boolean = false,
    ) {
        if (_scanning.value) return
        _peaks.value = emptyList()
        _scanBuffer.clear()
        _scanning.value = true
        _scanBand.value = bandName
        _scanMode.value = mode
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            val step = stepKhz.coerceAtLeast(1)
            var f = fromKhz.toLong() * 1000
            val end = toKhz.toLong() * 1000
            val span = (end - f).coerceAtLeast(1)
            var guard = 0
            var lastPublish = System.currentTimeMillis()

            suspend fun publishLive() {
                _peaks.value = _scanBuffer
                    .filter { it.rssi >= scanThreshold.value || it.snr >= 10 }
                    .sortedByDescending { it.rssi }
            }

            // транспортный диапазон и режим
            val bandSel = if (bandName.isNotBlank())
                Bands.bandByName(bandName, fromKhz * 1000L)
            else null
            val m = mode.ifBlank { bandSel?.defaultMode ?: "AM" }
            val transport = if (m == "FM" || bandSel?.defaultMode == "FM") "VHF" else "ALL"

            if (transport == "VHF" && (f < 64_000_000L || end > 108_000_000L)) {
                withContextMain("FM-скан возможен только в 64–108 МГц — поправьте границы")
                _scanning.value = false
                return@launch
            }
            if (transport == "ALL" && (f < 150_000L || end > 30_000_000L)) {
                withContextMain("КВ-скан возможен только в 0.15–30 МГц (FM — выберите режим FM)")
                _scanning.value = false
                return@launch
            }

            // 1) транспортный диапазон — один раз
            if (!switchToBand(transport, if (transport == "ALL") 150_000L else f)) {
                withContextMain("Приёмник не смог перейти на диапазон $transport — скан остановлен")
                _scanning.value = false
                return@launch
            }
            // 2) режим — один раз (при входе в диапазон прошивка ставит bandMode)
            if (_status.value?.mode != m) {
                if (!switchToMode(m)) {
                    withContextMain("Приёмник не смог перейти в режим $m — скан остановлен")
                    _scanning.value = false
                    return@launch
                }
            }

            while (f <= end && guard < 6000 && isActive && link.isOpen()) {
                _scanProgress.value = (((f - fromKhz * 1000L) * 100) / span).toInt().coerceIn(0, 100)

                send("F$f")
                delay(settleMs)

                var st = _status.value
                if (st == null || kotlin.math.abs(st.freqHz - f) > Bands.resolutionFor(st.mode)) {
                    // частота не подтвердилась — вернуть транспортный диапазон
                    // и повторить F один раз (статус мог показать чужой диапазон)
                    switchToBand(transport, f.coerceIn(150_000L, 30_000_000L))
                    if (_status.value?.mode != m) switchToMode(m)
                    send("F$f")
                    delay(settleMs)
                    st = _status.value
                }

                if (st != null && kotlin.math.abs(st.freqHz - f) <= Bands.resolutionFor(st.mode)) {
                    // без дублей: статус может прийти дважды на одной частоте
                    val khz = (f / 1000).toInt()
                    if (_scanBuffer.isEmpty() || _scanBuffer.last().freqKhz != khz) {
                        _scanBuffer.add(ScanPeak(khz, st.rssi, st.snr))
                        addWaterfall(khz, st.rssi)
                    }
                }

                // live-публикация результатов каждые ~1.5с
                val now = System.currentTimeMillis()
                if (now - lastPublish > 1500) { publishLive(); lastPublish = now }

                f += step * 1000
                guard++
            }
            publishLive()
            _scanning.value = false
            _scanProgress.value = 100

            // автопоиск: сразу встать на самый громкий найденный сигнал
            if (autoTune && isActive) {
                val best = _scanBuffer.maxByOrNull { it.rssi }
                if (best != null) {
                    goToHzBlocking(best.freqKhz * 1000L)
                    withContextMain("Лучший сигнал: ${best.freqKhz} кГц (S${best.rssi}) — настроился")
                    return@launch
                }
            }
            withContextMain("Скан завершён: сигналов ${_peaks.value.size}")
        }
    }

    /**
     * Переключить приёмник на нужный диапазон.
     *
     * B/b листает по таблице диапазонов (28 позиций). Статус по BLE приходит
     * ~1 раз в секунду, поэтому после каждого шага жду ФАКТИЧЕСКОЙ смены
     * диапазона в статусе (до 2 с): слепые шаги по устаревшей позиции с
     * короткой паузой давали «скачки» — направление пересчитывалось от старой
     * точки, и приёмник метался по таблице.
     *
     * Дубликаты имён (15M = AM 18.9–19.1 и USB 21.0–21.5): при входе в
     * диапазон прошивка ставит bandMode, поэтому «свой» 15M узнаю по режиму
     * статуса, а не по частоте.
     */
    private suspend fun switchToBand(target: String, targetHz: Long = 0): Boolean {
        val wanted = Bands.bandByName(target, targetHz) ?: return false
        val duplicates = Bands.bandsByName(wanted.name).size > 1

        suspend fun arrived(): Boolean {
            val st = _status.value ?: return false
            if (!st.band.equals(wanted.name, true)) return false
            if (!duplicates) return true
            return st.mode == wanted.defaultMode
        }

        // позиция в таблице по имени + режиму (для двух 15M)
        fun currentIdx(): Int {
            val st = _status.value ?: return -1
            val first = Bands.bands.indexOfFirst { it.name.equals(st.band, true) }
            if (first < 0) return -1
            if (Bands.bandsByName(st.band).size == 1) return first
            val byMode = Bands.bands.indexOfFirst {
                it.name.equals(st.band, true) && it.defaultMode == st.mode
            }
            return if (byMode >= 0) byMode else first
        }

        if (arrived()) return true
        var guard = 0
        var timeouts = 0
        while (guard++ < 34 && kotlinx.coroutines.currentCoroutineContext().isActive && link.isOpen()) {
            val curIdx = currentIdx()
            val tgtIdx = Bands.bands.indexOf(wanted)
            if (curIdx < 0 || tgtIdx < 0) return false
            val forward = (tgtIdx - curIdx + Bands.bands.size) % Bands.bands.size
            val back = (curIdx - tgtIdx + Bands.bands.size) % Bands.bands.size
            send(if (forward <= back) "B" else "b")
            // ждём фактической смены диапазона в статусе
            val before = _status.value?.band
            val deadline = System.currentTimeMillis() + 2000
            var changed = false
            while (System.currentTimeMillis() < deadline) {
                delay(120)
                val s = _status.value ?: continue
                if (s.band != before) { changed = true; break }
            }
            if (!changed) {
                // статус замер (плохой линк) — не шлём B вслепую
                if (++timeouts >= 3) return false
                continue
            }
            timeouts = 0
            if (arrived()) return true
        }
        return arrived()
    }

    /**
     * Переключить режим приёмника.
     *
     * Особенности прошивки (ats-mini/Menu.cpp):
     *  - doMode() работает ТОЛЬКО из не-FM режима: из FM выйти нельзя;
     *  - в FM попасть можно только через FM-диапазон (VHF), потому что
     *    setMode() запрещает смену типа (FM <-> не-FM);
     *  - при смене диапазона (B/b) режим берётся из bandMode диапазона.
     */
    private suspend fun switchToMode(target: String): Boolean {
        var guard = 0
        while (guard++ < 24 && kotlinx.coroutines.currentCoroutineContext().isActive) {
            val cur = _status.value?.mode ?: return false
            if (cur == target) return true
            if (cur == "FM") {
                // из FM выйти невозможно — нужен диапазон с нужным режимом
                return false
            }
            // крутим по кругу среди LSB / USB / AM (FM пропускаем)
            val order = listOf("LSB", "USB", "AM")
            val curIdx = order.indexOf(cur)
            val tgtIdx = order.indexOf(target)
            if (curIdx < 0 || tgtIdx < 0) return false
            val forwardSteps = (tgtIdx - curIdx + order.size) % order.size
            val backSteps = (curIdx - tgtIdx + order.size) % order.size
            send(if (forwardSteps <= backSteps) "M" else "m")
            delay(320)
        }
        return _status.value?.mode == target
    }

    /** Остановить скан частот (не путать с BLE-сканом stopScan()). */
    fun stopFrequencyScan() {
        scanJob?.cancel()
        _scanning.value = false
        _peaks.value = _scanBuffer
            .filter { it.rssi >= scanThreshold.value || it.snr >= 10 }
            .sortedByDescending { it.rssi }
    }

    /**
     * Записать частоту в слот приёмника: переходим на неё (подберётся диапазон),
     * затем пишем '#' с текущим band приёмника.
     */
    fun addSlot(freqKhz: Int, mode: String, name: String, slotIndex: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            withContextMain("Перехожу на $freqKhz кГц…")
            val ok = goToHzBlocking(freqKhz * 1000L)
            if (!ok) {
                withContextMain("$freqKhz кГц — приёмник не может сюда настроиться (частота вне его диапазонов)")
                return@launch
            }
            delay(600)
            // режим в слоте должен совпадать с режимом приёмника
            if (mode.isNotBlank() && _status.value?.mode != mode) {
                switchToMode(mode)
                delay(400)
            }
            val st = _status.value
            if (st == null) {
                withContextMain("Нет статуса приёмника — не записал")
                return@launch
            }
            val safeName = name.filter { it.code in 32..126 }.take(9)
            val usedMode = if (mode.isNotBlank()) mode else st.mode
            send("#$slotIndex,${st.band},${freqKhz * 1000L},$usedMode,$safeName")
            delay(500)
            refreshMemories()
            withContextMain("Слот $slotIndex: $freqKhz кГц (${st.band})")
        }
    }

    /**
     * Переход к частоте с ожиданием применения.
     *
     * Важно: команда F работает ТОЛЬКО внутри текущего диапазона приёмника.
     * Если сначала послать F, приёмник ответит «Frequency is out of range for the
     * current band» — и приложение ошибочно решит, что частота не поддерживается.
     * Правильный порядок:
     *   1) переключить приёмник на диапазон, содержащий частоту
     *      (при смене диапазона режим берётся из bandMode диапазона);
     *   2) подправить режим, если он не тот (из FM напрямую не выйти —
     *      обход через AM-диапазон ALL);
     *   3) послать F и дождаться статуса.
     *
     * Быстрый отказ: приёмник раз за разом отклоняет частоту (fallback
     * по диапазонам исчерпан) или вышло 15 с.
     */
    private suspend fun goToHzBlocking(hz: Long): Boolean {
        val deadline = System.currentTimeMillis() + 15_000
        val band = Bands.bandFor(hz, null)

        // 1) сначала диапазон — при смене диапазона приёмник сам ставит
        //    режим диапазона (bandMode)
        var bandOk = true
        if (band != null) bandOk = switchToBand(band.name, hz)

        // 2) затем режим (FM <-> не-FM напрямую запрещён прошивкой, поэтому
        //    если режим не тот и выхода из FM нет — идём через AM-диапазон)
        if (band != null) {
            val st = _status.value
            if (st != null && st.mode != band.defaultMode) {
                if (st.mode == "FM") {
                    // из FM выйти нельзя — уходим в ALL (AM), потом в нужный диапазон
                    switchToBand("ALL", hz)
                    delay(300)
                    switchToBand(band.name, hz)
                }
                switchToMode(band.defaultMode)
            }
        }

        // 3) установка частоты
        var tries = 0
        var errs = 0
        var fallbackMoves = 0
        while (System.currentTimeMillis() < deadline && tries < 8) {
            send("F$hz")
            delay(380)
            tries++

            val cur = _status.value
            if (cur != null && kotlin.math.abs(cur.freqHz - hz) <= Bands.resolutionFor(cur.mode)) {
                return true
            }

            val e = _errorCount.getAndSet(0)
            if (e > 0) {
                errs += e
                // частота не влезла в текущий диапазон — перебираем диапазоны
                // (у клонов набор может отличаться от таблицы прошивки)
                if (errs >= 2 && fallbackMoves < 30) {
                    send("B")
                    delay(280)
                    fallbackMoves++
                    continue
                }
                if (errs >= 2) {
                    // частота вне всех диапазонов приёмника — честно откажемся
                    return false
                }
            }

            // статус не совпал — пробуем другой диапазон
            if (!bandOk && fallbackMoves < 30) {
                send("B")
                delay(280)
                fallbackMoves++
            }
        }
        val cur = _status.value
        return cur != null && kotlin.math.abs(cur.freqHz - hz) <= Bands.resolutionFor(cur.mode)
    }

    // ---------- прошивка (OTA по WiFi) ----------

    fun loadReleases() {
        _fwBusy.value = "Читаю релизы GitHub…"
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { Net.httpGet(Firmware.RELEASES_URL, timeoutMs = 30000) }
            result.fold(
                onSuccess = { (code, data) ->
                    val list = if (code in 200..299) Firmware.parseReleases(data) else emptyList()
                    _releases.value = list
                    if (list.isEmpty()) withContextMain("Релизы недоступны (HTTP $code)")
                },
                onFailure = { e -> withContextMain("GitHub недоступен: ${e.message}") }
            )
            _fwBusy.value = null
        }
    }

    /** Скачивает выбранный .bin и сразу ставит на приёмник через http://ip/update/upload. */
    fun downloadAndFlash(assetUrl: String, filename: String, receiverIp: String, variant: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _fwBusy.value = "Скачиваю $filename…"
            val result = runCatching { Net.httpGet(assetUrl, timeoutMs = 120000) }
            result.fold(
                onSuccess = { (code, data) ->
                    if (code in 200..299 && data.isNotEmpty()) {
                        flashBytes(receiverIp, data, filename, variant)
                    } else {
                        _fwBusy.value = null
                        withContextMain("Скачивание не удалось (HTTP $code)")
                    }
                },
                onFailure = { e ->
                    _fwBusy.value = null
                    withContextMain("Скачивание не удалось: ${e.message}")
                }
            )
        }
    }

    /** Прошить локальный файл (URI content://) на приёмник. */
    fun flashLocalFile(uri: android.net.Uri, receiverIp: String, variant: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) error("Файл пуст")
                val name = uri.lastPathSegment ?: "firmware.bin"
                flashBytes(receiverIp, bytes, name, variant)
            }.onFailure { _fwBusy.value = null; withContextMain("Ошибка: ${it.message}") }
        }
    }

    private suspend fun flashBytes(ip: String, bytes: ByteArray, filename: String, variant: String) {
        val base = if (ip.startsWith("http")) ip.trimEnd('/') else "http://" + ip.trimEnd('/')
        _fwBusy.value = "Загружаю прошивку (${bytes.size / 1024} КБ) на $base…"
        _fwProgress.value = 0
        val (code, resp) = Net.httpPostFirmware(base, filename, bytes) { p -> _fwProgress.value = p }
        _fwBusy.value = null
        if (code in 200..299) {
            withContextMain("Прошивка загружена! Приёмник перезагрузится. BLE-соединение переподключите вручную.")
        } else if (code == 404) {
            withContextMain(
                "HTTP 404: на приёмнике нет страницы OTA-upload — она появилась в новых версиях прошивки. " +
                        "Обновитесь по USB-кабелю (вкладка «По USB»), затем WiFi-OTA будет работать."
            )
        } else {
            withContextMain("OTA ошибка HTTP $code: " + resp.toString(Charsets.UTF_8).take(200) +
                    if (variant.isBlank()) "" else " (вариант $variant)")
        }
    }

    // ---------- ИИ ----------

    fun askAi(cfg: AiAssistant.Config, question: String) {
        _aiBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val st = _status.value
            val nowUtcMin = currentUtcMinutes()
            val ctx = buildString {
                appendLine("Контекст приёмника:")
                appendLine("Координаты: $lat,$lon (Рыбинск, РФ)")
                appendLine("Время UTC: ${nowUtcMin / 60}:${"%02d".format(nowUtcMin % 60)}")
                val (rise, set) = Eibi.sunriseSunsetUtc(lat, lon, dayOfYear())
                appendLine("Восход/закат UTC: ${rise / 60}:${"%02d".format(rise % 60)} / ${set / 60}:${"%02d".format(set % 60)}")
                appendLine("Прогноз: " + Eibi.propagationAdvice(nowUtcMin, rise, set))
                if (st != null) {
                    appendLine(
                        "Приёмник: диапазон ${st.band}, модуляция ${st.mode}, частота ${(st.freqHz / 1000)} кГц, " +
                                "RSSI ${st.rssi}, SNR ${st.snr}, версия прошивки ${st.fw}"
                    )
                }
                val inAir = _eibi.value.filter { it.isOnAir(nowUtcMin) }
                    .sortedBy { Eibi.distanceKm(lat, lon, it.lat, it.lon) }
                    .take(15)
                if (inAir.isNotEmpty()) {
                    appendLine("Сейчас в эфире (ближайшие по удалённости):")
                    inAir.forEach {
                        appendLine("- ${it.freqKhz} кГц ${it.mode} ${it.country} ${it.language} ${it.station.take(40)} (${it.onText()})")
                    }
                }
            }
            val res = AiAssistant.ask(cfg, question, ctx)
            _aiAnswer.value = res.fold(
                onSuccess = { it },
                onFailure = { "Ошибка ИИ: ${it.message}" }
            )
            _aiBusy.value = false
        }
    }

    // ---------- вспомогательное ----------

    fun currentUtcMinutes(): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    private fun dayOfYear(): Int = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.DAY_OF_YEAR)

    /** Скриншот экрана приёмника (бинарный BMP по BLE). */
    fun captureScreenshot() {
        if (collectingShot) return
        shotBuf = ByteArray(0)
        collectingShot = true
        _shotProgress.value = 0
        send("c")
    }

    fun toggleAutoShot(enable: Boolean) {
        autoShot?.cancel()
        if (enable) {
            autoShot = viewModelScope.launch(Dispatchers.IO) {
                while (isActive) {
                    captureScreenshot()
                    delay(3000)
                }
            }
        }
    }

    fun clearToast() { _toast.value = null }

    override fun onCleared() {
        autoShot?.cancel()
        watchdog?.cancel()
        scanJob?.cancel()
        link.close()
        super.onCleared()
    }

    companion object {
        /** Домен eibispace.com умер (DNS пуст); актуальный — eibispace.de, формат eibi.txt. */
        const val EBI_TXT_URL = "http://eibispace.de/dx/eibi.txt"
        const val EBI_URL = "http://eibispace.de/dx/eibi.txt"
    }
}
