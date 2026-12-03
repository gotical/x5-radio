package com.rybinsklab.x5radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Nordic UART Service — тот же, что использует прошивка ATS Mini / X5Mmini
 * (esp32-si4732/ats-mini, BleUartPeripheral.cpp).
 */
object Nus {
    val SERVICE = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val RX = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // пишем сюда
    val TX = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // уведомления отсюда
    val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

data class FoundDevice(val name: String, val address: String, val rssi: Int)

enum class LinkState { IDLE, SCANNING, CONNECTING, CONNECTED, DISCONNECTED }

/** Управление BLE-соединением с приёмником (Nordic UART). */
@SuppressLint("MissingPermission")
class BleLink(context: Context) {

    /** Словарь лога событий для диагностики. */
    var logger: ((String) -> Unit)? = null
    private fun log(msg: String) { logger?.invoke("BLE: $msg") }

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter?
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter

    private var gatt: BluetoothGatt? = null
    private var pendingDevice: BluetoothDevice? = null
    private var charsReady = false
    private val handler = Handler(Looper.getMainLooper())

    val state = MutableStateFlow(LinkState.IDLE)
    val connectedName = MutableStateFlow<String?>(null)
    val devices = MutableStateFlow<List<FoundDevice>>(emptyList())

    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    /** Поток входящих байтов от приёмника (уведомления TX). */
    val rx: Flow<ByteArray> = incoming.receiveAsFlow()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            devices.update { list ->
                val fresh = FoundDevice(name, result.device.address, result.rssi)
                (list.filter { it.address != fresh.address } + fresh).sortedByDescending { it.rssi }
            }
        }
    }

    fun startScan() {
        val a = adapter ?: return
        if (!a.isEnabled) return
        devices.value = emptyList()
        state.value = LinkState.SCANNING
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(Nus.SERVICE)).build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        a.bluetoothLeScanner.startScan(listOf(filter), settings, scanCallback)
    }

    fun stopScan() {
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return
        runCatching { scanner.stopScan(scanCallback) }
        if (state.value == LinkState.SCANNING) state.value = LinkState.IDLE
    }

    fun connect(device: BluetoothDevice) {
        stopScan()
        connectedName.value = device.name
        state.value = LinkState.CONNECTING
        charsReady = false
        lastAddress = device.address
        runCatching { gatt?.close() }
        gatt = null
        pendingDevice = device
        attempt(1)
    }

    /** MAC последнего успешно подключённого приёмника — для авто-реконнекта. */
    var lastAddress: String? = null
        private set

    /** Две попытки connectGatt с таймаутом — первый connect ESP32 часто падает со статусом 133. */
    private fun attempt(n: Int) {
        if (n > 2) {
            handler.removeCallbacksAndMessages(null)
            state.value = LinkState.DISCONNECTED
            return
        }
        val d = pendingDevice ?: return
        log("попытка $n connect…")
        val g = d.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
        if (g == null) {
            log("connectGatt вернул null")
            state.value = LinkState.DISCONNECTED
            return
        }
        gatt = g
        handler.postDelayed({
            if (state.value == LinkState.CONNECTING && gatt === g) {
                runCatching { g.close() }
                if (gatt === g) gatt = null
                attempt(n + 1)
            }
        }, 9000L)
    }

    fun disconnect() {
        handler.removeCallbacksAndMessages(null)
        runCatching { gatt?.disconnect() }
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        stopScan()
        runCatching { gatt?.close() }
        gatt = null
        state.value = LinkState.IDLE
        connectedName.value = null
    }

    /** Найти NUS-характеристики и включить уведомления. */
    private fun setupChars(g: BluetoothGatt) {
        if (charsReady) { markConnected(); return }
        val svc = g.getService(Nus.SERVICE)
        val tx = svc?.getCharacteristic(Nus.TX)
        val rxCh = svc?.getCharacteristic(Nus.RX)
        if (tx == null || rxCh == null) {
            log("NUS-сервис не найден — это не ATS Mini протокол")
            // сервис не найден — не наш протокол
            runCatching { g.disconnect() }
            handler.removeCallbacksAndMessages(null)
            if (this@BleLink.gatt === g) this@BleLink.gatt = null
            state.value = LinkState.DISCONNECTED
            return
        }
        gattRx = rxCh
        negotiatedMtu = negotiatedMtu.coerceAtLeast(23)
        g.setCharacteristicNotification(tx, true)
        val cccd = tx.getDescriptor(Nus.CCCD)
        val ok = if (cccd != null) {
            @Suppress("DEPRECATION")
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        } else false
        log(if (ok) "CCCD записан, жду подтверждения" else "CCCD не записался — подписка не удалась")
        if (!ok) markConnected() // подпишемся как получится; монитор может не пойти
    }

    private fun markConnected() {
        charsReady = true
        handler.removeCallbacksAndMessages(null)
        state.value = LinkState.CONNECTED
        tuneLinkPerformance()
    }

    /**
     * Ускорение BLE-канала: высокий приоритет соединения + физика 2M.
     *
     * Без этого ESP32 обслуживает уведомления раз в ~1 с, и весь UI
     * (слайдер громкости, S-метр, отклик кнопок) отстаёт от железа.
     * requestConnectionPriority(HIGH) + requestPhy(LE_2M) поднимают
     * частоту обмена в разы — статус начинает идти ~10–20 раз в секунду.
     */
    private fun tuneLinkPerformance() {
        val g = gatt ?: return
        // 1) высокий приоритет соединения
        runCatching {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            }
        }.onFailure { log("requestConnectionPriority не удался: ${it.message}") }
        // 2) физика 2M — вдвое выше пропускная способность
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // coding: PHY_LE_2M означает «без Coded PHY» (S=2), т.е. быстрый 2M без FEC
                g.setPreferredPhy(
                    BluetoothDevice.PHY_LE_2M,
                    BluetoothDevice.PHY_LE_2M,
                    BluetoothDevice.PHY_LE_2M
                )
            }
        }.onFailure { log("setPreferredPhy не удался: ${it.message}") }
        log("BLE: запрошены высокий приоритет и 2M PHY")
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when {
                newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS -> {
                    // ESP32/NimBLE: слишком быстрый discoverServices иногда теряется — даём паузу
                    handler.postDelayed({ runCatching { g.discoverServices() } }, 350)
                }
                newState == BluetoothProfile.STATE_CONNECTED -> {
                    // подключено, но с ошибкой статуса — рвём
                    runCatching { g.disconnect() }
                }
                else -> {
                    runCatching { g.close() }
                    if (this@BleLink.gatt === g) {
                        this@BleLink.gatt = null
                        handler.removeCallbacksAndMessages(null)
                        state.value = LinkState.DISCONNECTED
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                // MTU желателен (скриншоты), но не обязателен
                val req = runCatching { g.requestMtu(517) }.getOrDefault(false)
                if (!req) setupChars(g)
            } else {
                setupChars(g) // всё равно попробуем найти сервис
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) negotiatedMtu = mtu
            setupChars(g)
        }

        @Deprecated("Deprecated in Java")
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (d.uuid == Nus.CCCD) markConnected()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            // дренаж очереди записи
            val next = synchronized(pending) { pending.removeFirstOrNull() }
            if (next != null) {
                c.value = next
                g.writeCharacteristic(c)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            onNotify(c.value ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onNotify(value)
        }

        private fun onNotify(value: ByteArray) {
            rxBytes += value.size
            incoming.trySend(value.copyOf())
        }
    }

    private var gattRx: BluetoothGattCharacteristic? = null
    private val pending = ArrayDeque<ByteArray>()
    private var negotiatedMtu: Int = 23
    var rxBytes: Long = 0
        private set

    /** Отправка строки-команды (с "\n"). */
    @Synchronized
    fun sendLine(line: String) {
        sendRaw((line + "\n").toByteArray(Charsets.US_ASCII))
    }

    /** Отправка сырых байтов; порядок гарантируется очередью onCharacteristicWrite. */
    @Synchronized
    fun sendRaw(bytes: ByteArray) {
        val g = gatt ?: return
        val rx = gattRx ?: return
        val chunkMax = (negotiatedMtu - 3).coerceAtLeast(20)
        var off = 0
        while (off < bytes.size) {
            val len = minOf(chunkMax, bytes.size - off)
            val chunk = bytes.copyOfRange(off, off + len)
            if (synchronized(pending) { pending.isNotEmpty() }) {
                synchronized(pending) { pending.addLast(chunk) }
            } else {
                val written = writeChunk(g, rx, chunk)
                if (!written) synchronized(pending) { pending.addLast(chunk) }
            }
            off += len
        }
    }

    /** Попытка дренажа очереди (вызывается периодически из ViewModel). */
    @Synchronized
    fun flushPending(): Int {
        val g = gatt ?: return 0
        val rx = gattRx ?: return 0
        var sent = 0
        while (true) {
            val next = synchronized(pending) { pending.firstOrNull() } ?: break
            if (writeChunk(g, rx, next)) {
                synchronized(pending) { pending.removeFirst() }
                sent++
            } else break
        }
        return sent
    }

    private fun writeChunk(g: BluetoothGatt, rx: BluetoothGattCharacteristic, chunk: ByteArray): Boolean {
        rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        @Suppress("DEPRECATION")
        rx.value = chunk
        return runCatching {
            @Suppress("DEPRECATION")
            g.writeCharacteristic(rx)
        }.getOrDefault(false)
    }

    /** Есть ли активный GATT. */
    fun isOpen(): Boolean = gatt != null && state.value == LinkState.CONNECTED
}
