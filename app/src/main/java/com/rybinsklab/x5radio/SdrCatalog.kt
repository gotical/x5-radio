package com.rybinsklab.x5radio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Каталог WebSDR (websdr.ewi.utwente.nl) — список приёмников с координатами. */
@Serializable
data class SdrBand(val c: String? = null, val l: Double = 0.0, val h: Double = 0.0, val a: String? = null)

@Serializable
data class SdrEntry(
    val url: String,
    val desc: String = "",
    val qth: String = "",
    val lon: Double = 0.0,
    val lat: Double = 0.0,
    val users: String = "",
    val bands: List<SdrBand> = emptyList(),
) {
    fun distanceKm(lat0: Double, lon0: Double): Double =
        Eibi.distanceKm(lat0, lon0, lat, lon)
}

object SdrCatalog {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val CATALOG_URL = "http://websdr.ewi.utwente.nl/~~websdrlistk?v=1&fmt=2&chseq=0"

    fun parse(body: ByteArray): List<SdrEntry> {
        val text = body.toString(Charsets.UTF_8)
        val start = text.indexOf('[')
        if (start < 0) return emptyList()
        return runCatching { json.decodeFromString<List<SdrEntry>>(text.substring(start)) }
            .getOrDefault(emptyList())
    }

    fun bandRangeText(e: SdrEntry): String? {
        if (e.bands.isEmpty()) return null
        val min = e.bands.minOf { it.l }
        val max = e.bands.maxOf { it.h }
        return "%.1f–%.1f МГц".format(min, max)
    }
}

/** Релизы прошивки ATS Mini на GitHub. */
object Firmware {
    @Serializable
    data class Asset(val name: String = "", @kotlinx.serialization.SerialName("browser_download_url") val url: String = "", val size: Long = 0)

    @Serializable
    data class Release(
        @kotlinx.serialization.SerialName("tag_name") val tagName: String = "",
        val name: String? = null,
        val assets: List<Asset> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true }

    const val RELEASES_URL = "https://api.github.com/repos/esp32-si4732/ats-mini/releases?per_page=5"

    fun parseReleases(body: ByteArray): List<Release> =
        runCatching { json.decodeFromString<List<Release>>(body.toString(Charsets.UTF_8)) }
            .getOrDefault(emptyList())

    /** OTA-варианты прошивки (страница обновления приёмника: ospi/qspi/lilygo-t-embed). */
    val variants = listOf("ospi", "qspi", "lilygo-t-embed")
}
