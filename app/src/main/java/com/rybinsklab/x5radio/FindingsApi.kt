package com.rybinsklab.x5radio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/**
 * Клиент онлайн-дневника радионаходок (rybinsklab.ru/radionotes/api).
 *
 * Журнал общий для всех пользователей приложения: каждый, кто нажал
 * «сердечко» на найденном сигнале, публикует запись с частотой, модуляцией,
 * координатами и часовым поясом.
 */
object FindingsApi {

    const val BASE_URL = "https://rybinsklab.ru/radionotes/api/index.php"
    const val API_KEY = "ryblab-x5radio-2026-findings-v1"

    /** Запись в онлайн-журнале. */
    @Serializable
    data class Finding(
        val id: Long = 0,
        val freq_khz: Int = 0,
        val mode: String = "",
        val band: String = "",
        val lat: Double = 0.0,
        val lon: Double = 0.0,
        val tz: String = "UTC",
        val rssi: Int = 0,
        val snr: Int = 0,
        val device: String = "",
        val created_at: Long = 0,
        val created_iso: String = "",
    )

    @Serializable
    data class BandStat(val band: String = "", val count: Int = 0)

    @Serializable
    data class ListResponse(
        val ok: Boolean = false,
        val findings: List<Finding> = emptyList(),
        val bands: List<BandStat> = emptyList(),
        val total: Int = 0,
        val error: String = "",
    )

    @Serializable
    data class PostResponse(
        val ok: Boolean = false,
        val finding: Finding? = null,
        val error: String = "",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    /** Загрузить последние находки. */
    fun list(limit: Int = 100): Result<ListResponse> = runCatching {
        val conn = (URL("$BASE_URL?action=list&limit=$limit").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("X-Api-Key", API_KEY)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            if (code !in 200..299) error("HTTP $code: ${text.take(200)}")
            json.decodeFromString(ListResponse.serializer(), text)
        } finally {
            conn.disconnect()
        }
    }

    /** Опубликовать находку. */
    fun publish(
        freqKhz: Int,
        mode: String,
        band: String,
        lat: Double,
        lon: Double,
        tz: String,
        rssi: Int,
        snr: Int,
        device: String = "X5Mmini",
    ): Result<PostResponse> = runCatching {
        val body = buildString {
            append('{')
            append("\"freq_khz\":").append(freqKhz).append(',')
            append("\"mode\":\"").append(mode.replace("\"", "")).append("\",")
            append("\"band\":\"").append(band.replace("\"", "")).append("\",")
            append("\"lat\":").append(lat).append(',')
            append("\"lon\":").append(lon).append(',')
            append("\"tz\":\"").append(tz.replace("\"", "")).append("\",")
            append("\"rssi\":").append(rssi).append(',')
            append("\"snr\":").append(snr).append(',')
            append("\"device\":\"").append(device.replace("\"", "")).append('"')
            append('}')
        }
        val conn = (URL(BASE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 25000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("X-Api-Key", API_KEY)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            if (code !in 200..299) error("HTTP $code: ${text.take(200)}")
            json.decodeFromString(PostResponse.serializer(), text)
        } finally {
            conn.disconnect()
        }
    }
}
