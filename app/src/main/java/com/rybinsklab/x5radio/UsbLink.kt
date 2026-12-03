package com.rybinsklab.x5radio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * USB-Serial доступ к ESP32-S3 по type-C кабелю (USB Host API).
 * Приёмник ATS Mini использует USB-Serial-JTAG периферию (VID 0x303A),
 * в режиме загрузчика она же обслуживает протокол esptool.
 */
@Suppress("MissingPermission")
class UsbLink(private val context: Context) {

    companion object {
        const val ACTION_USB_PERM = "com.rybinsklab.x5radio.USB_PERMISSION"
        const val ESPRESSIF_VID = 0x303A

        /** Известные VID:PID серийных чипов (ESP32 USJ/TinyUSB + внешние UART). */
        fun isSupportedSerial(d: UsbDevice): Boolean {
            return d.vendorId == ESPRESSIF_VID ||
                    (d.vendorId == 0x1A86) ||  // CH340/CH9102
                    (d.vendorId == 0x10C4) ||  // CP210x
                    (d.vendorId == 0x0403)     // FT232
        }
    }

    private val usbManager get() = context.getSystemService(Context.USB_SERVICE) as UsbManager

    var device: UsbDevice? = null
    var connection: UsbDeviceConnection? = null
    private var controlIfc: UsbInterface? = null
    private var dataIfc: UsbInterface? = null
    private var epOut: UsbEndpoint? = null
    private var epIn: UsbEndpoint? = null

    var logger: ((String) -> Unit)? = null
    private fun log(m: String) { logger?.invoke("USB: $m") }

    /** Первое найденное ESP32/UART-устройство или null. */
    fun findDevice(): UsbDevice? =
        usbManager.deviceList.values.firstOrNull { isSupportedSerial(it) }

    suspend fun ensurePermission(d: UsbDevice): Boolean = withContext(Dispatchers.IO) {
        if (usbManager.hasPermission(d)) return@withContext true
        var granted = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == ACTION_USB_PERM) {
                    granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(ACTION_USB_PERM),
            Context.RECEIVER_NOT_EXPORTED)
        try {
            val pi = PendingIntent.getBroadcast(
                context, 0,
                Intent(ACTION_USB_PERM).setPackage(context.packageName),
                PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(d, pi)
            var waited = 0
            while (!granted && waited < 15000) {
                delay(300); waited += 300
            }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
        granted
    }

    /** Открыть CDC-устройство: control-интерфейс + data-интерфейс с bulk-эндпоинтами. */
    fun open(d: UsbDevice): Boolean {
        close()
        val conn = usbManager.openDevice(d) ?: run { log("openDevice вернул null"); return false }
        var ctrl: UsbInterface? = null
        var data: UsbInterface? = null
        // диагностика: дампим фактическую структуру дескрипторов
        for (i in 0 until d.interfaceCount) {
            val f = d.getInterface(i)
            val eps = (0 until f.endpointCount).joinToString(",") { e ->
                val ep = f.getEndpoint(e)
                "EP${ep.endpointNumber}/${if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT"}/" +
                        when (ep.type) {
                            UsbConstants.USB_ENDPOINT_XFER_BULK -> "bulk"
                            UsbConstants.USB_ENDPOINT_XFER_INT -> "int"
                            else -> "t${ep.type}"
                        }
            }
            log("ifc#$i class=0x${Integer.toHexString(f.interfaceClass)} eps[$eps]")
            if (f.interfaceClass == UsbConstants.USB_CLASS_COMM && ctrl == null) ctrl = f
            if (f.endpointCount >= 2 &&
                f.getEndpoint(0).type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                f.getEndpoint(1).type == UsbConstants.USB_ENDPOINT_XFER_BULK && data == null
            ) data = f
        }
        // USJ иногда отдаёт один интерфейс с двумя bulk
        if (data == null) {
            for (i in 0 until d.interfaceCount) {
                val f = d.getInterface(i)
                if (f.endpointCount >= 2 &&
                    f.getEndpoint(0).type == UsbConstants.USB_ENDPOINT_XFER_BULK
                ) { data = f; break }
            }
        }
        if (data == null) { log("bulk-эндпоинты не найдены"); return false }
        if (ctrl != null) conn.claimInterface(ctrl, true)
        conn.claimInterface(data, true)
        epOut = data.getEndpoint(0).takeIf { it.direction == UsbConstants.USB_DIR_OUT }
            ?: data.getEndpoint(1)
        epIn = data.getEndpoint(0).takeIf { it.direction == UsbConstants.USB_DIR_IN }
            ?: data.getEndpoint(1)
        device = d
        connection = conn
        controlIfc = ctrl
        dataIfc = data
        log("открыто ${d.vendorId.toString(16)}:${d.productId.toString(16)}")
        return true
    }

    fun isOpen(): Boolean = connection != null

    /** CDC SET_CONTROL_LINE_STATE: DTR/RTS. */
    fun setLineState(dtr: Boolean, rts: Boolean) {
        val c = connection ?: return
        val ifc = controlIfc?.id ?: dataIfc?.id ?: 0
        val value = (if (dtr) 1 else 0) or (if (rts) 2 else 0)
        runCatching {
            c.controlTransfer(0x21, 0x22, value, ifc, null, 0, 500)
        }
    }

    /** CDC SET_LINE_CODING: скорость линии. */
    fun setBaud(baud: Int) {
        val c = connection ?: return
        val ifc = controlIfc?.id ?: dataIfc?.id ?: 0
        val data = byteArrayOf(
            (baud and 0xFF).toByte(), ((baud shr 8) and 0xFF).toByte(),
            ((baud shr 16) and 0xFF).toByte(), ((baud shr 24) and 0xFF).toByte(),
            0, 0, 8
        )
        runCatching {
            c.controlTransfer(0x21, 0x20, 0, ifc, data, data.size, 500)
        }
    }

    fun write(bytes: ByteArray, timeoutMs: Int = 2000): Int {
        val c = connection ?: return -1
        val ep = epOut ?: return -1
        var off = 0
        var total = 0
        while (off < bytes.size) {
            val len = minOf(4096, bytes.size - off)
            val n = c.bulkTransfer(ep, bytes, off, len, timeoutMs)
            if (n < 0) { log("write fail @${off}"); return if (total == 0) -1 else total }
            total += n
            off += n
        }
        return total
    }

    /** Чтение с таймаутом; вернёт null по таймауту. */
    fun read(timeoutMs: Int): ByteArray? {
        val c = connection ?: return null
        val ep = epIn ?: return null
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val remain = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(50)
            val n = c.bulkTransfer(ep, buf, buf.size, remain)
            if (n > 0) return buf.copyOf(n)
            if (n < 0) delayQuiet()
        }
        return null
    }

    private fun delayQuiet() {
        try { Thread.sleep(10) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    fun close() {
        runCatching {
            dataIfc?.let { connection?.releaseInterface(it) }
            controlIfc?.let { connection?.releaseInterface(it) }
            connection?.close()
        }
        connection = null
        device = null
        controlIfc = null
        dataIfc = null
        epOut = null
        epIn = null
    }
}
