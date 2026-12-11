package com.quaderno.companion.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Formats file sizes ("27.87 MB", "33.86 kB") and dates ("Oct 8, 2026")
 * matching the clean e-reader file list style.
 */
object FileFormatters {
    private val DATE_FMT = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        if (kb < 1.0) return "$bytes B"
        val mb = kb / 1024.0
        if (mb < 1.0) return String.format(Locale.US, "%.2f kB", kb)
        val gb = mb / 1024.0
        if (gb < 1.0) return String.format(Locale.US, "%.2f MB", mb)
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatDate(isoString: String, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val raw = isoString.trim()
        if (raw.isEmpty()) return ""
        return runCatching {
            val norm = if (raw.endsWith("Z") || raw.contains("+")) raw else "${raw}Z"
            val instant = Instant.parse(norm)
            DATE_FMT.format(instant.atZone(zoneId))
        }.getOrElse {
            raw.take(10)
        }
    }
}
