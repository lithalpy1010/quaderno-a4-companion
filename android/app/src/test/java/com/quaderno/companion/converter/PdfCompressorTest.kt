package com.quaderno.companion.converter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PdfCompressorTest {
    @Test
    fun modeDefaultsToGrayscale() {
        assertEquals(PdfCompressionMode.GRAYSCALE, PdfCompressionMode.fromKey(null))
        assertEquals(PdfCompressionMode.GRAYSCALE, PdfCompressionMode.fromKey(""))
        assertEquals(PdfCompressionMode.GRAYSCALE, PdfCompressionMode.fromKey("grayscale"))
        assertEquals(PdfCompressionMode.COLOR, PdfCompressionMode.fromKey("color"))
        assertEquals(PdfCompressionMode.COLOR, PdfCompressionMode.fromKey("COLOR"))
    }

    @Test
    fun emptyOrInvalidBytesFallBackSafelyWithoutThrowing() {
        val empty = PdfCompressor.compress(ByteArray(0), PdfCompressionMode.GRAYSCALE)
        assertEquals(0, empty.originalSize)
        assertEquals(0, empty.compressedSize)
        assertFalse(empty.wasReduced)

        val invalid = "not-a-pdf".toByteArray()
        val res = PdfCompressor.compress(invalid, PdfCompressionMode.COLOR)
        assertArrayEquals(invalid, res.pdfBytes)
        assertEquals(invalid.size, res.compressedSize)
        assertEquals(0, res.imagesRecompressed)
        assertFalse(res.wasReduced)
    }
}
