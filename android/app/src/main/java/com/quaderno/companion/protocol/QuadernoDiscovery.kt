package com.quaderno.companion.protocol

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

data class DiscoveredQuaderno(
    val name: String,
    val hostIp: String,
    val port: Int,
    val serviceType: String
)

data class LocalSubnet(
    val interfaceName: String,
    val localIp: String,
    val prefix24: String, // e.g. "192.168.43."
    val isLikelyHotspot: Boolean
)

/**
 * Discovers Fujitsu Quaderno (Gen 1/2/3) & Sony Digital Paper devices across BOTH:
 *  1. Standard Wi-Fi via mDNS / NSD (_dp_fujitsu._tcp., _digitalpaper._tcp.)
 *  2. Android Personal Hotspot / Tethering / LAN subnets via high-speed parallel port+API probing
 *     (solves the Android hotspot limitation where NsdManager doesn't bridge AP interfaces).
 */
class QuadernoDiscovery(private val context: Context) {

    suspend fun scan(timeoutMs: Long = 4000L): List<DiscoveredQuaderno> = withContext(Dispatchers.IO) {
        val found = CopyOnWriteArrayList<DiscoveredQuaderno>()
        val seenIps = HashSet<String>()

        fun addUnique(item: DiscoveredQuaderno) {
            synchronized(seenIps) {
                if (seenIps.add(item.hostIp)) {
                    found.add(item)
                }
            }
        }

        coroutineScope {
            val mdnsJob = launch { scanMdns(timeoutMs, ::addUnique) }
            val subnetJob = launch { scanActiveSubnets(::addUnique) }
            mdnsJob.join()
            subnetJob.join()
        }

        found.sortedBy { it.hostIp }
    }

    @Suppress("DEPRECATION")
    private suspend fun scanMdns(timeoutMs: Long, onFound: (DiscoveredQuaderno) -> Unit) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val serviceTypes = listOf("_dp_fujitsu._tcp.", "_digitalpaper._tcp.")
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()

        for (stype in serviceTypes) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    runCatching {
                        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {}
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                val ip = resolved.host?.hostAddress ?: return
                                onFound(
                                    DiscoveredQuaderno(
                                        name = resolved.serviceName ?: "Quaderno",
                                        hostIp = ip,
                                        port = resolved.port,
                                        serviceType = "Wi-Fi mDNS"
                                    )
                                )
                            }
                        })
                    }
                }
            }
            listeners.add(listener)
            runCatching { nsd.discoverServices(stype, NsdManager.PROTOCOL_DNS_SD, listener) }
        }

        delay(timeoutMs)
        for (l in listeners) {
            runCatching { nsd.stopServiceDiscovery(l) }
        }
    }

    /**
     * Enumerates all active local IPv4 subnets (including Android Wi-Fi Hotspot AP, USB & BT tethering)
     * and probes them concurrently for Quaderno's :8443 / :8080 Digital Paper endpoints.
     */
    private suspend fun scanActiveSubnets(onFound: (DiscoveredQuaderno) -> Unit) = coroutineScope {
        val subnets = getActiveLocalSubnets()
        if (subnets.isEmpty()) return@coroutineScope

        val candidateIps = LinkedHashMap<String, Boolean>() // ip -> isHotspot

        // 1. Prioritize any ARP table neighbors first (instant hit on devices allowing /proc/net/arp)
        for (arpIp in readArpNeighbors()) {
            val match = subnets.firstOrNull { arpIp.startsWith(it.prefix24) && arpIp != it.localIp }
            if (match != null) {
                candidateIps[arpIp] = match.isLikelyHotspot
            }
        }

        // 2. Scan hotspot subnets first, then regular Wi-Fi subnets (.1..254)
        val orderedSubnets = subnets.sortedByDescending { it.isLikelyHotspot }
        for (sub in orderedSubnets) {
            for (host in 1..254) {
                val ip = "${sub.prefix24}$host"
                if (ip != sub.localIp) {
                    candidateIps.putIfAbsent(ip, sub.isLikelyHotspot)
                }
            }
        }

        val sem = Semaphore(48)
        candidateIps.entries.map { (ip, isHotspot) ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    probeQuadernoHost(ip, isHotspot)?.let { onFound(it) }
                }
            }
        }.awaitAll()
    }

    private fun probeQuadernoHost(ip: String, isHotspot: Boolean): DiscoveredQuaderno? {
        // Fast TCP connect check on Quaderno's HTTPS API port 8443 (260ms timeout)
        val open8443 = runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, 8443), 260)
            }
            true
        }.getOrDefault(false)
        if (!open8443) return null

        // Verify device identity via Quaderno's unauthenticated HTTP :8080/register/information endpoint
        val infoLabel = queryRegisterInfo(ip)
        val tag = if (isHotspot) "手機熱點探測" else "區網探測"
        if (infoLabel != null) {
            return DiscoveredQuaderno(
                name = infoLabel,
                hostIp = ip,
                port = 8443,
                serviceType = tag
            )
        }

        // Fallback: check HTTP :8080/api_version (also unauthenticated on Digital Paper / Quaderno)
        val apiVer = queryApiVersion(ip)
        if (apiVer != null) {
            return DiscoveredQuaderno(
                name = "Quaderno (API $apiVer)",
                hostIp = ip,
                port = 8443,
                serviceType = tag
            )
        }
        return null
    }

    private fun queryRegisterInfo(ip: String): String? = runCatching {
        val conn = (URL("http://$ip:8080/register/information").openConnection() as HttpURLConnection).apply {
            connectTimeout = 700
            readTimeout = 700
            requestMethod = "GET"
        }
        try {
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseDeviceLabelFromInfoJson(body)
            } else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun queryApiVersion(ip: String): String? = runCatching {
        val conn = (URL("http://$ip:8080/api_version").openConnection() as HttpURLConnection).apply {
            connectTimeout = 700
            readTimeout = 700
            requestMethod = "GET"
        }
        try {
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(body).optString("value", "").takeIf { it.isNotBlank() }
            } else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        private val HOTSPOT_IFACE_PREFIXES = listOf("ap", "swlan", "softap", "wlan1", "wlan2", "rndis", "bt-pan")

        fun getActiveLocalSubnets(): List<LocalSubnet> {
            val out = mutableListOf<LocalSubnet>()
            val seenPrefixes = HashSet<String>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.orEmpty().lowercase()
                    // Skip cellular mobile data interfaces (rmnet*, ccmni*, pdp*)
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp") || name.startsWith("tun")) {
                        continue
                    }
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                        val ip = addr.hostAddress ?: continue
                        if (!isPrivateIpv4(ip)) continue
                        val prefix = extractPrefix24(ip) ?: continue
                        if (seenPrefixes.add(prefix)) {
                            val isHotspot = HOTSPOT_IFACE_PREFIXES.any { name.startsWith(it) } ||
                                ip.startsWith("192.168.43.") ||
                                ip.startsWith("192.168.137.")
                            out.add(LocalSubnet(iface.name.orEmpty(), ip, prefix, isHotspot))
                        }
                    }
                }
            }
            return out
        }

        fun isPrivateIpv4(ip: String): Boolean {
            val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size != 4) return false
            val (a, b, _, _) = parts
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }

        fun extractPrefix24(ip: String): String? {
            val parts = ip.split('.')
            if (parts.size != 4) return null
            return "${parts[0]}.${parts[1]}.${parts[2]}."
        }

        private fun extractJsonStringField(json: String, key: String): String {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"([^\"]+)\"")
            return regex.find(json)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }

        fun parseDeviceLabelFromInfoJson(jsonStr: String): String? {
            val model = extractJsonStringField(jsonStr, "model_name")
                .ifBlank { extractJsonStringField(jsonStr, "model") }
            val serial = extractJsonStringField(jsonStr, "serial_number")
            return when {
                model.isNotBlank() && serial.isNotBlank() -> "$model ($serial)"
                model.isNotBlank() -> model
                serial.isNotBlank() -> "Quaderno ($serial)"
                else -> null
            }
        }

        private fun readArpNeighbors(): List<String> = runCatching {
            val file = File("/proc/net/arp")
            if (!file.canRead()) return emptyList()
            file.readLines().drop(1).mapNotNull { line ->
                val cols = line.trim().split(Regex("\\s+"))
                val ip = cols.firstOrNull() ?: return@mapNotNull null
                val flags = cols.getOrNull(2) ?: ""
                if (flags != "0x0" && isPrivateIpv4(ip)) ip else null
            }
        }.getOrDefault(emptyList())
    }
}
