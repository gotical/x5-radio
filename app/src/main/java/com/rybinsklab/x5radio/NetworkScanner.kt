package com.rybinsklab.x5radio

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Поиск приёмника ATS Mini в локальной WiFi-сети:
 * 1) mDNS-обнаружение (NsdManager, сервисы _http._tcp с именем/хостом ats-mini);
 * 2) активный HTTP-скан подсети /24: страницу /update отдаёт только приёмник.
 */
object NetworkScanner {

    data class FoundHost(val ip: String, val source: String)

    /** Быстрая проверка: жив ли HTTP-хост и похож ли на ATS Mini. */
    private fun probeAtsMini(ip: String, timeoutMs: Int): Boolean {
        val conn = try {
            URL("http://$ip/update").openConnection() as HttpURLConnection
        } catch (_: Exception) { return false }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.requestMethod = "GET"
        return try {
            if (conn.responseCode !in 200..299) return false
            val body = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            body.contains("ATS-Mini", ignoreCase = true) ||
                    body.contains("ats-mini", ignoreCase = true) ||
                    body.contains("ATS Mini", ignoreCase = true)
        } catch (_: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    /** mDNS: ищем _http._tcp сервисы до 3 с, отдаём их адреса. */
    suspend fun mdnsDiscover(context: Context): List<FoundHost> = withTimeoutOrNull(3500) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return@withTimeoutOrNull emptyList()
        val results = mutableListOf<FoundHost>()
        val done = AtomicInteger(0)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(s: String) {}
            override fun onDiscoveryStopped(s: String) {}
            override fun onStartDiscoveryFailed(s: String, e: Int) { done.incrementAndGet() }
            override fun onStopDiscoveryFailed(s: String, e: Int) { done.incrementAndGet() }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress ?: return
                        val name = info.serviceName ?: ""
                        if (name.contains("ats", true) || probeAtsMini(host, 600)) {
                            synchronized(results) { results.add(FoundHost(host, "mDNS: $name")) }
                        }
                    }
                })
            }
        }
        try { nsd.discoverServices("_http._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) } catch (_: Exception) {}
        // ждём ~3 с пока resolve'ятся
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
        }
        try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
        results
    } ?: emptyList()

    /** Активный скан /24 вокруг собственного IP телефона. */
    suspend fun subnetScan(context: Context): List<FoundHost> = coroutineScope {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ipInt = wm.connectionInfo?.ipAddress ?: 0
        if (ipInt == 0) return@coroutineScope emptyList()
        val myIp = "%d.%d.%d.%d".format(
            ipInt and 0xFF, (ipInt shr 8) and 0xFF, (ipInt shr 16) and 0xFF, (ipInt shr 24) and 0xFF
        )
        val prefix = myIp.substringBeforeLast('.')
        val jobs = (1..254).map { n ->
            async(Dispatchers.IO) {
                val ip = "$prefix.$n"
                if (probeAtsMini(ip, 400)) FoundHost(ip, "скан сети") else null
            }
        }
        jobs.awaitAll().filterNotNull()
    }

    /** Полный поиск: mDNS + скан подсети, без дублей. */
    suspend fun findAll(context: Context): List<FoundHost> {
        val out = LinkedHashMap<String, FoundHost>()
        mdnsDiscover(context).forEach { out[it.ip] = it }
        subnetScan(context).forEach { out.putIfAbsent(it.ip, it) }
        return out.values.toList()
    }
}
