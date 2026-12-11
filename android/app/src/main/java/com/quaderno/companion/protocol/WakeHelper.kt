package com.quaderno.companion.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Network wake & reachability probes for Quaderno A4 Gen 2 in Sleep / Wi-Fi PSM mode.
 */
object WakeHelper {

    /**
     * Build a standard 102-byte Wake-on-LAN Magic Packet (6x 0xFF + 16x 6-byte MAC).
     * Returns null if macAddress is malformed.
     */
    fun buildMagicPacket(macAddress: String): ByteArray? {
        val hex = macAddress.replace(":", "").replace("-", "").replace(" ", "").trim()
        if (hex.length != 12 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            return null
        }
        val macBytes = ByteArray(6) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (repeat in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + repeat * 6, 6)
        }
        return packet
    }

    /**
     * Send WoL Magic Packets via LAN broadcast, subnet directed broadcast, and direct unicast
     * to coax a low-power Wi-Fi chip out of PSM/sleep.
     */
    suspend fun sendWakeBurst(macAddress: String, targetIp: String) = withContext(Dispatchers.IO) {
        val magic = buildMagicPacket(macAddress) ?: return@withContext
        val targets = buildList {
            add("255.255.255.255")
            val ip = targetIp.substringBefore(":").trim()
            val parts = ip.split('.')
            if (parts.size == 4) {
                add("${parts[0]}.${parts[1]}.${parts[2]}.255")
                add(ip)
            }
        }.distinct()

        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (host in targets) {
                    val inet = runCatching { InetAddress.getByName(host) }.getOrNull() ?: continue
                    for (port in intArrayOf(9, 7)) {
                        runCatching {
                            socket.send(DatagramPacket(magic, magic.size, inet, port))
                        }
                    }
                }
            }
        }
    }

    /** Fast TCP connect probe to check if Quaderno's HTTPS API port (:8443) is awake. */
    suspend fun probeHttpsPort(addr: String, timeoutMs: Int = 2200): Boolean = withContext(Dispatchers.IO) {
        val host = addr.substringBefore(":").trim()
        val port = addr.substringAfter(":", "8443").toIntOrNull() ?: 8443
        if (host.isBlank()) return@withContext false
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        }.getOrDefault(false)
    }
}
