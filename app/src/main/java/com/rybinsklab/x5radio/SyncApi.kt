package com.rybinsklab.x5radio

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Облачный бэкап пресетов и слотов (rybinsklab.ru/radionotes/api/sync.php).
 *
 * Снапшот = {presets: <json>, slots: <json>} — тот же формат, что и
 * локальные бэкапы через SAF. Один снапшот на устройство (push
 * перезаписывает), чужой снапшот можно скачать и импортировать —
 * так пресеты переносятся между телефонами.
 */
object SyncApi {

    private const val BASE_URL = "https://rybinsklab.ru/radionotes/api/sync.php"
    private const val API_KEY = FindingsApi.API_KEY

    data class SnapshotInfo(
        val deviceId: String,
        val deviceName: String,
        val count: Int,
        val updatedAt: Long,
    )

    /** Отправить снапшот (пресеты + слоты) этого устройства. */
    fun push(deviceId: String, deviceName: String, payload: String, count: Int) {
        val body = JSONObject().apply {
            put("device_id", deviceId)
            put("device_name", deviceName.ifBlank { deviceId })
            put("payload", payload)
            put("count", count)
        }
        val conn = (URL(BASE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("X-Api-Key", API_KEY)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()
            if (code !in 200..299) {
                error("сервер: HTTP $code ${resp?.toString(Charsets.UTF_8)?.take(120)}")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Список снапшотов всех устройств. */
    fun list(): List<SnapshotInfo> {
        val (code, body) = Net.httpGet("$BASE_URL?action=list", 15000, mapOf("X-Api-Key" to API_KEY))
        if (code !in 200..299) error("сервер: HTTP $code")
        val arr = JSONObject(String(body, Charsets.UTF_8)).optJSONArray("snapshots") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SnapshotInfo(
                deviceId = o.optString("device_id"),
                deviceName = o.optString("device_name"),
                count = o.optInt("count"),
                updatedAt = o.optLong("updated_at") * 1000,
            )
        }
    }

    /** Скачать снапшот устройства; возвращает payload-строку. */
    fun pull(deviceId: String): String {
        val u = "$BASE_URL?action=pull&device_id=" + URLEncoder.encode(deviceId, "UTF-8")
        val (code, body) = Net.httpGet(u, 15000, mapOf("X-Api-Key" to API_KEY))
        if (code !in 200..299) error("сервер: HTTP $code")
        return JSONObject(String(body, Charsets.UTF_8)).optString("payload")
    }
}
