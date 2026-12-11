package com.quaderno.companion

import com.quaderno.companion.protocol.MultilingualSearch
import com.quaderno.companion.protocol.RemoteEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualSearchTest {

    private val sampleEntries = listOf(
        RemoteEntry("1", "Document/Reading/Quaderno_A4_2027_數位筆記本.pdf", "Quaderno_A4_2027_數位筆記本.pdf", "document", "2026-12-01T10:00:00Z", 204800),
        RemoteEntry("2", "Document/Papers/数字阅读与机器学习.pdf", "数字阅读与机器学习.pdf", "document", "2026-12-02T10:00:00Z", 512000),
        RemoteEntry("3", "Document/JP/デジタル読書ノート.pdf", "デジタル読書ノート.pdf", "document", "2026-12-03T10:00:00Z", 300000),
        RemoteEntry("4", "Document/Work/Q4_Design_Report_Final.pdf", "Q4_Design_Report_Final.pdf", "document", "2026-12-04T10:00:00Z", 120000),
        RemoteEntry("5", "Document/JP/会議議事録_2026.pdf", "会議議事録_2026.pdf", "document", "2026-12-05T10:00:00Z", 90000),
    )

    @Test
    fun englishCaseInsensitiveAndFullwidthSearch() {
        val res1 = MultilingualSearch.searchEntries(sampleEntries, "design report")
        assertEquals(listOf("4"), res1.map { it.entryId })

        // Fullwidth English characters (NFKC)
        val res2 = MultilingualSearch.searchEntries(sampleEntries, "ＱＵＡＤＥＲＮＯ　Ａ４")
        assertEquals(listOf("1"), res2.map { it.entryId })
    }

    @Test
    fun traditionalAndSimplifiedChineseCrossMatch() {
        // Search in Simplified -> finds Traditional file
        val res1 = MultilingualSearch.searchEntries(sampleEntries, "数位笔记")
        assertEquals(listOf("1"), res1.map { it.entryId })

        // Search in Traditional -> finds Simplified file
        val res2 = MultilingualSearch.searchEntries(sampleEntries, "閱讀 機器學習")
        assertEquals(listOf("2"), res2.map { it.entryId })
    }

    @Test
    fun japaneseHiraganaKatakanaHalfwidthAndShinjitaiSearch() {
        // Hiragana search finds Katakana filename
        val res1 = MultilingualSearch.searchEntries(sampleEntries, "でじたる のーと")
        assertEquals(listOf("3"), res1.map { it.entryId })

        // Halfwidth katakana search finds Fullwidth katakana filename
        val res2 = MultilingualSearch.searchEntries(sampleEntries, "ﾃﾞｼﾞﾀﾙ")
        assertEquals(listOf("3"), res2.map { it.entryId })

        // Traditional Chinese search "讀書" finds Japanese Shinjitai "読書"
        val res3 = MultilingualSearch.searchEntries(sampleEntries, "讀書")
        assertEquals(listOf("3"), res3.map { it.entryId })

        // Simplified Chinese search "会议" finds Japanese "会議"
        val res4 = MultilingualSearch.searchEntries(sampleEntries, "会议")
        assertEquals(listOf("5"), res4.map { it.entryId })
    }

    @Test
    fun scopeFilterCurrentFolderOnly() {
        val res = MultilingualSearch.searchEntries(
            sampleEntries,
            "2026",
            currentFolderOnly = true,
            currentFolder = "Document/JP"
        )
        assertEquals(1, res.size)
        assertTrue(res.first().entryName.contains("会議"))
    }
}
