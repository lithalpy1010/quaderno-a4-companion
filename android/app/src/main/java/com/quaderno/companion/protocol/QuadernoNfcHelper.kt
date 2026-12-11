package com.quaderno.companion.protocol

import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.Ndef
import java.nio.charset.Charset

data class NfcScanResult(
    val tagIdHex: String,
    val extractedIp: String? = null,
    val extractedBtMac: String? = null,
    val rawText: String = ""
)

/**
 * Parses Quaderno NFC / FeliCa tag reads to extract optional IP, Bluetooth MAC, or tag UID.
 */
object QuadernoNfcHelper {
    private val IP_REGEX = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val MAC_REGEX = Regex("\\b([0-9A-Fa-f]{2}[:\\-]){5}[0-9A-Fa-f]{2}\\b")

    fun parseTag(tag: Tag): NfcScanResult {
        val tagIdHex = tag.id?.joinToString(":") { "%02X".format(it) }.orEmpty()
        val payloadText = StringBuilder()

        runCatching {
            val ndef = Ndef.get(tag) ?: return@runCatching
            val msg: NdefMessage? = ndef.cachedNdefMessage ?: run {
                ndef.connect()
                try {
                    ndef.ndefMessage
                } finally {
                    runCatching { ndef.close() }
                }
            }
            msg?.records?.forEach { rec ->
                val raw = rec.payload ?: return@forEach
                val str = String(raw, Charset.forName("UTF-8"))
                payloadText.append(str).append('\n')
                // Check standard Bluetooth OOB handover MIME record (application/vnd.bluetooth.ep.oob)
                val typeStr = String(rec.type ?: ByteArray(0), Charsets.US_ASCII)
                if (typeStr.contains("bluetooth", ignoreCase = true) && raw.size >= 8) {
                    // Bluetooth OOB format: bytes [2..7] are 6-byte BT MAC in little-endian
                    val btMac = (7 downTo 2).joinToString(":") { "%02X".format(raw[it]) }
                    payloadText.append("BT_OOB=").append(btMac).append('\n')
                }
            }
        }

        val combined = payloadText.toString()
        val ip = IP_REGEX.find(combined)?.value
        val btMac = MAC_REGEX.find(combined)?.value?.replace('-', ':')?.uppercase()

        return NfcScanResult(
            tagIdHex = tagIdHex,
            extractedIp = ip,
            extractedBtMac = btMac,
            rawText = combined.trim()
        )
    }
}
