package com.quaderno.companion

import com.quaderno.companion.ui.FileFormatters
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class FileFormattersTest {

    @Test
    fun formatsBytesKbAndMbCleanly() {
        assertEquals("512 B", FileFormatters.formatSize(512L))
        assertEquals("33.86 kB", FileFormatters.formatSize(34673L))
        assertEquals("27.87 MB", FileFormatters.formatSize(29223813L))
        assertEquals("42.82 MB", FileFormatters.formatSize(44900024L))
    }

    @Test
    fun formatsIsoDateAsMonthDayYear() {
        assertEquals(
            "Oct 8, 2026",
            FileFormatters.formatDate("2026-10-08T12:30:00Z", ZoneOffset.UTC)
        )
        assertEquals(
            "Oct 1, 2026",
            FileFormatters.formatDate("2026-10-01T08:00:00Z", ZoneOffset.UTC)
        )
    }
}
