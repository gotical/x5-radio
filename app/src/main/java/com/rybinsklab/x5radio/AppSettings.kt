package com.rybinsklab.x5radio

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Настройки приложения — единая точка, реактивная для Compose.
 *
 * Значения держатся в SharedPreferences, каждое дублируется в
 * mutableStateOf: UI читает поля напрямую и мгновенно перерисовывается
 * при смене (тема, хаптика, «не гасить экран»).
 */
class AppSettings private constructor(private val prefs: SharedPreferences) {

    // ---------- тема ----------
    var theme: String by mutableStateOf(prefs.getString(K_THEME, THEME_DARK)!!)
        private set

    fun updateTheme(v: String) {
        theme = v
        prefs.edit().putString(K_THEME, v).apply()
    }

    // ---------- экран ----------
    /** Не гасить экран, пока открыт пульт. */
    var keepScreenOn: Boolean by mutableStateOf(prefs.getBoolean(K_KEEP_SCREEN, false))
        private set

    fun updateKeepScreenOn(v: Boolean) {
        keepScreenOn = v
        prefs.edit().putBoolean(K_KEEP_SCREEN, v).apply()
    }

    // ---------- отклик ----------
    /** Виброотклик на тюнинг, слоты, действия пульта. */
    var haptics: Boolean by mutableStateOf(prefs.getBoolean(K_HAPTICS, true))
        private set

    fun updateHaptics(v: Boolean) {
        haptics = v
        prefs.edit().putBoolean(K_HAPTICS, v).apply()
    }

    // ---------- сканер ----------
    /** Пауза на каждой частоте скана, мс. Меньше = быстрее, больше = точнее. */
    var scanSettleMs: Int by mutableStateOf(prefs.getInt(K_SCAN_SETTLE, 700))
        private set

    fun updateScanSettleMs(v: Int) {
        scanSettleMs = v.coerceIn(200, 3000)
        prefs.edit().putInt(K_SCAN_SETTLE, scanSettleMs).apply()
    }

    // ---------- синхронизация ----------
    /** Идентификатор устройства для облачного бэкапа (стабильный). */
    val deviceId: String by lazy {
        var v = prefs.getString(K_DEVICE_ID, null)
        if (v.isNullOrBlank()) {
            v = "dev-" + (0..5).joinToString("") { "%04x".format((0..0xFFFF).random()) }
            prefs.edit().putString(K_DEVICE_ID, v).apply()
        }
        v
    }

    /** Понятное имя устройства для списка бэкапов в облаке. */
    var deviceName: String by mutableStateOf(prefs.getString(K_DEVICE_NAME, "")!!)
        private set

    fun updateDeviceName(v: String) {
        deviceName = v
        prefs.edit().putString(K_DEVICE_NAME, v).apply()
    }

    companion object {
        private const val FILE = "app_prefs"
        private const val K_THEME = "theme"
        private const val K_KEEP_SCREEN = "keep_screen_on"
        private const val K_HAPTICS = "haptics"
        private const val K_SCAN_SETTLE = "scan_settle_ms"
        private const val K_DEVICE_ID = "device_id"
        private const val K_DEVICE_NAME = "device_name"

        const val THEME_DARK = "dark"
        const val THEME_AMOLED = "amoled"
        const val THEME_SYSTEM = "system"

        @Volatile
        private var instance: AppSettings? = null

        fun get(ctx: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(
                ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ).also { instance = it }
        }
    }
}
