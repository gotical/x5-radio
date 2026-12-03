package com.rybinsklab.x5radio

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Простые HTTP-хелперы на HttpURLConnection (без внешних зависимостей). */
object Net {

    fun httpGet(url: String, timeoutMs: Int = 20000, headers: Map<String, String> = emptyMap()): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        conn.setRequestProperty("User-Agent", "RyblabX5Radio/1.1 (Android)")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val data = stream?.readBytes() ?: ByteArray(0)
            return code to data
        } finally {
            conn.disconnect()
        }
    }

    /**
     * POST multipart/form-data для OTA: поле файла "firmware" + текстовое "size".
     * Пробует новые роуты /update/upload, при 404 — старый /update.
     */
    fun httpPostFirmware(
        baseUrl: String,
        filename: String,
        bytes: ByteArray,
        onProgress: (Int) -> Unit
    ): Pair<Int, ByteArray> {
        val paths = listOf("/update/upload", "/update")
        var lastCode = 0
        var lastResp = ByteArray(0)
        for (p in paths) {
            val (code, resp) = httpPostMultipart(baseUrl + p, filename, bytes, onProgress)
            if (code in 200..299) return code to resp
            lastCode = code
            lastResp = resp
            if (code != 404) return code to resp // не роут-проблема — дальше не пробуем
        }
        return lastCode to lastResp
    }

    private fun httpPostMultipart(
        url: String,
        filename: String,
        bytes: ByteArray,
        onProgress: (Int) -> Unit
    ): Pair<Int, ByteArray> {
        val boundary = "----RyblabX5Radio" + System.currentTimeMillis()
        val body = buildMultipart(boundary, filename, bytes)
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 120000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        conn.setFixedLengthStreamingMode(body.size)
        try {
            val out = conn.outputStream
            var off = 0
            while (off < body.size) {
                val len = minOf(32 * 1024, body.size - off)
                out.write(body, off, len)
                off += len
                onProgress((off * 99L / body.size).toInt())
            }
            out.flush()
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes() ?: ByteArray(0)
            onProgress(100)
            return code to resp
        } finally {
            conn.disconnect()
        }
    }

    private fun buildMultipart(boundary: String, filename: String, bytes: ByteArray): ByteArray {
        val safe = URLEncoder.encode(filename, "UTF-8").replace("+", "%20")
        val head = ("--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"size\"\r\n\r\n" +
                "${bytes.size}\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"firmware\"; filename=\"$safe\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        return head + bytes + tail
    }
}
