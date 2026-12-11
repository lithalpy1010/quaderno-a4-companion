package com.quaderno.companion.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EpubToPdfConverterTest {
    @Test
    fun parsesRealEpubWithCoverSvgAndDlTocAndPreservesMainFilename() {
        val sample = File("/home/antigravity/13.67_(陈浩基).epub")
        if (!sample.exists()) return

        val parsed = sample.inputStream().use { stream ->
            EpubToPdfConverter.parseEpub(stream, fallbackName = sample.name)
        }

        // 1. Main filename stem preserved exactly
        assertEquals("13.67_(陈浩基).pdf", parsed.suggestedFileName)

        // 2. Cover SVG <image xlink:href="cover.jpeg"/> preserved
        val coverImages = parsed.blocks.filterIsInstance<ParsedEpubBlock.ImageRef>().filter { it.isCover }
        assertTrue("Expected cover.jpeg image ref", coverImages.any { it.zipPath == "cover.jpeg" })

        // 3. All 9 TOC entries from <dl><dt><a>...</a></dt></dl> extracted (no blank TOC!)
        val tocTexts = parsed.blocks.filterIsInstance<ParsedEpubBlock.TocItem>().map { it.text }
        assertTrue("Expected 简介 in TOC, got $tocTexts", tocTexts.contains("简介"))
        assertTrue("Expected 作者简介 in TOC, got $tocTexts", tocTexts.contains("作者简介"))
        assertTrue("Expected 黑与白之间的真实 in TOC, got $tocTexts", tocTexts.contains("黑与白之间的真实"))
        assertTrue("Expected 囚徒道义 in TOC, got $tocTexts", tocTexts.contains("囚徒道义"))
        assertTrue("Expected 最长的一日 in TOC, got $tocTexts", tocTexts.contains("最长的一日"))
        assertTrue("Expected 泰美斯的天秤 in TOC, got $tocTexts", tocTexts.contains("泰美斯的天秤"))
        assertTrue("Expected Borrowed Place in TOC, got $tocTexts", tocTexts.contains("Borrowed Place"))
        assertTrue("Expected Borrowed Time in TOC, got $tocTexts", tocTexts.contains("Borrowed Time"))
        assertTrue("Expected 作者后记 in TOC, got $tocTexts", tocTexts.contains("作者后记"))
        assertEquals(9, tocTexts.size)

        // 4. Story paragraphs extracted cleanly
        val paragraphs = parsed.blocks.filterIsInstance<ParsedEpubBlock.Paragraph>()
        assertTrue("Expected substantial body paragraphs, got ${paragraphs.size}", paragraphs.size > 500)
    }
}
