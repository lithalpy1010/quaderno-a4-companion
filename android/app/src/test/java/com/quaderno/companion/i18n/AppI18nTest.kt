package com.quaderno.companion.i18n

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppI18nTest {
    @After
    fun resetLanguage() {
        AppI18n.currentLanguage = AppLanguage.SYSTEM
    }

    @Test
    fun switchesCleanlyBetweenTraditionalSimplifiedAndEnglish() {
        AppI18n.currentLanguage = AppLanguage.ZH_HANT
        assertEquals("連線", t("連線"))
        assertEquals("檔案", t("檔案"))
        assertEquals("Quaderno 彩色監控", t("Quaderno 彩色監控"))

        AppI18n.currentLanguage = AppLanguage.ZH_HANS
        assertEquals("连接", t("連線"))
        assertEquals("文件", t("檔案"))
        assertEquals("转换", t("轉檔"))
        assertEquals("Quaderno 彩色监控", t("Quaderno 彩色監控"))
        assertEquals("灰度压缩", t("灰階壓縮"))

        AppI18n.currentLanguage = AppLanguage.EN
        assertEquals("Connect", t("連線"))
        assertEquals("Files", t("檔案"))
        assertEquals("Sync", t("同步"))
        assertEquals("Convert", t("轉檔"))
        assertEquals("Notes", t("筆記"))
        assertEquals("Templates", t("範本"))
        assertEquals("Quaderno Live Color Monitor", t("Quaderno 彩色監控"))
        assertEquals("Grayscale", t("灰階壓縮"))
    }

    @Test
    fun translatesDynamicInterpolatedMessagesAndErrors() {
        AppI18n.currentLanguage = AppLanguage.EN
        assertEquals(
            "Connected | Battery 63% | Free 12.82 GB",
            AppI18n.translateDynamic("連線成功｜電量 63%｜剩餘 12.82 GB")
        )
        assertEquals(
            "Clear Cache (2.41 MB)",
            AppI18n.translateDynamic("清除暫存 (2.41 MB)")
        )
        assertEquals(
            "Error: Invalid Quaderno IP address",
            AppI18n.translateDynamic("發生錯誤：Quaderno IP 位址無效")
        )

        AppI18n.currentLanguage = AppLanguage.ZH_HANS
        val hans = AppI18n.translateDynamic("連線成功｜電量 63%｜剩餘 12.82 GB")
        assertTrue(hans.contains("连接成功"))
        assertTrue(hans.contains("电量 63%"))
        assertTrue(hans.contains("剩余 12.82 GB"))
    }

    @Test
    fun formatsParameterizedTemplates() {
        AppI18n.currentLanguage = AppLanguage.EN
        assertEquals("3 selected", tf("已選取 {0} 個項目", 3))
        assertEquals("Clear Cache (1.5 MB)", tf("清除暫存 ({0})", "1.5 MB"))

        AppI18n.currentLanguage = AppLanguage.ZH_HANS
        assertEquals("已选择 3 个项目", tf("已選取 {0} 個項目", 3))
    }
}
