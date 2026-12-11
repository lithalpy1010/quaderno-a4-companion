package com.quaderno.companion.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class NotebookSectionConfig(
    val name: String,
    val template: String, // cornell, grid, ruled, dot, meeting
    val pages: Int
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("quaderno_companion_prefs", Context.MODE_PRIVATE)

    init {
        if (!prefs.getBoolean("converter_defaults_migrated_v230", false)) {
            prefs.edit()
                .putBoolean("converter_auto_upload", false)
                .putString("converter_remote_dir", "")
                .putBoolean("converter_defaults_migrated_v230", true)
                .apply()
        }
    }

    var deviceAddr: String
        get() = prefs.getString("device_addr", "") ?: ""
        set(value) = prefs.edit().putString("device_addr", value.trim()).apply()

    var clientId: String
        get() = prefs.getString("client_id", "") ?: ""
        set(value) = prefs.edit().putString("client_id", value.trim()).apply()

    var privateKeyPem: String
        get() = prefs.getString("private_key_pem", "") ?: ""
        set(value) = prefs.edit().putString("private_key_pem", value).apply()

    val isPaired: Boolean
        get() = clientId.isNotBlank() && privateKeyPem.isNotBlank()

    var syncFolderUri: String
        get() = prefs.getString("sync_folder_uri", "") ?: ""
        set(value) = prefs.edit().putString("sync_folder_uri", value).apply()

    var lastUploadRootTreeUri: String
        get() = prefs.getString("last_upload_root_tree_uri", "") ?: ""
        set(value) = prefs.edit().putString("last_upload_root_tree_uri", value).apply()

    var remoteSyncDir: String
        get() = prefs.getString("remote_sync_dir", "Document") ?: "Document"
        set(value) = prefs.edit().putString("remote_sync_dir", value.trim().ifBlank { "Document" }).apply()

    var syncDirection: String
        get() = prefs.getString("sync_direction", "both") ?: "both"
        set(value) = prefs.edit().putString("sync_direction", value).apply()

    var backupBeforeOverwrite: Boolean
        get() = prefs.getBoolean("backup_before_overwrite", true)
        set(value) = prefs.edit().putBoolean("backup_before_overwrite", value).apply()

    var autoExtractOnSync: Boolean
        get() = prefs.getBoolean("auto_extract_on_sync", true)
        set(value) = prefs.edit().putBoolean("auto_extract_on_sync", value).apply()

    var autoSyncEnabled: Boolean
        get() = prefs.getBoolean("auto_sync_enabled", false)
        set(value) = prefs.edit().putBoolean("auto_sync_enabled", value).apply()

    // 0L = 永不 (default), 30L = 30 分鐘, 60L = 60 分鐘
    var autoSyncIntervalMinutes: Long
        get() = prefs.getLong("auto_sync_interval_min", 0L)
        set(value) = prefs.edit().putLong("auto_sync_interval_min", if (value <= 0L) 0L else value.coerceAtLeast(30L)).apply()

    var notesOutputUri: String
        get() = prefs.getString("notes_output_uri", "") ?: ""
        set(value) = prefs.edit().putString("notes_output_uri", value).apply()

    var converterFontSizePt: Float
        get() = prefs.getFloat("converter_font_size_pt", 13.5f)
        set(value) = prefs.edit().putFloat("converter_font_size_pt", value.coerceIn(8f, 48f)).apply()

    var converterAutoUpload: Boolean
        get() = prefs.getBoolean("converter_auto_upload", false)
        set(value) = prefs.edit().putBoolean("converter_auto_upload", value).apply()

    var converterRemoteDir: String
        get() = prefs.getString("converter_remote_dir", "") ?: ""
        set(value) = prefs.edit().putString("converter_remote_dir", value.trim()).apply()

    var pdfCompressEnabled: Boolean
        get() = prefs.getBoolean("pdf_compress_enabled", true)
        set(value) = prefs.edit().putBoolean("pdf_compress_enabled", value).apply()

    // "grayscale" (default) or "color"
    var pdfCompressMode: String
        get() = prefs.getString("pdf_compress_mode", "grayscale") ?: "grayscale"
        set(value) = prefs.edit().putString("pdf_compress_mode", if (value == "color") "color" else "grayscale").apply()

    // Live Color Monitor refresh interval: 500L (0.5s), 1000L (1.0s default), 2000L (2.0s)
    var monitorIntervalMs: Long
        get() = prefs.getLong("monitor_interval_ms", 1000L).let { if (it in listOf(500L, 1000L, 2000L)) it else 1000L }
        set(value) = prefs.edit().putLong("monitor_interval_ms", value.coerceIn(500L, 2000L)).apply()

    var monitorSaveFolderUri: String
        get() = prefs.getString("monitor_save_folder_uri", "") ?: ""
        set(value) = prefs.edit().putString("monitor_save_folder_uri", value).apply()

    var notebookYear: Int
        get() = prefs.getInt("notebook_year", java.time.LocalDate.now().year)
        set(value) = prefs.edit().putInt("notebook_year", value).apply()

    var notebookTitle: String
        get() = prefs.getString("notebook_title", "QUADERNO A4 數位筆記本") ?: "QUADERNO A4 數位筆記本"
        set(value) = prefs.edit().putString("notebook_title", value).apply()

    fun getNotebookSections(): List<NotebookSectionConfig> {
        val raw = prefs.getString("notebook_sections_json", null)
        if (raw.isNullOrBlank()) return defaultSections()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                NotebookSectionConfig(
                    name = obj.optString("name", "主題${i + 1}"),
                    template = obj.optString("template", "ruled"),
                    pages = obj.optInt("pages", 8).coerceIn(1, 30)
                )
            }
        }.getOrElse { defaultSections() }
    }

    fun saveNotebookSections(sections: List<NotebookSectionConfig>) {
        val arr = JSONArray()
        sections.forEach { sec ->
            arr.put(JSONObject().apply {
                put("name", sec.name)
                put("template", sec.template)
                put("pages", sec.pages)
            })
        }
        prefs.edit().putString("notebook_sections_json", arr.toString()).apply()
    }

    var deviceMac: String
        get() = prefs.getString("device_mac", "") ?: ""
        set(value) = prefs.edit().putString("device_mac", value.trim()).apply()

    var deviceBtAddress: String
        get() = prefs.getString("device_bt_address", "") ?: ""
        set(value) = prefs.edit().putString("device_bt_address", value.trim()).apply()

    var cachedEntriesUpdatedAt: String
        get() = prefs.getString("cached_entries_updated_at", "") ?: ""
        set(value) = prefs.edit().putString("cached_entries_updated_at", value).apply()

    var appLanguage: String
        get() = prefs.getString("app_language", "system") ?: "system"
        set(value) = prefs.edit().putString("app_language", value).apply()

    fun saveCachedEntriesJson(json: String, updatedAt: String) {
        prefs.edit()
            .putString("cached_entries_json", json)
            .putString("cached_entries_updated_at", updatedAt)
            .apply()
    }

    fun getCachedEntriesJson(): String = prefs.getString("cached_entries_json", "") ?: ""

    fun clearCachedEntries() {
        prefs.edit()
            .remove("cached_entries_json")
            .remove("cached_entries_updated_at")
            .apply()
    }

    fun clearPairing() {
        prefs.edit()
            .remove("client_id")
            .remove("private_key_pem")
            .apply()
    }

    companion object {
        fun defaultSections(): List<NotebookSectionConfig> = listOf(
            NotebookSectionConfig("專案A", "cornell", 10),
            NotebookSectionConfig("專案B", "grid", 10),
            NotebookSectionConfig("會議紀錄", "meeting", 12),
            NotebookSectionConfig("閱讀筆記", "cornell", 10),
            NotebookSectionConfig("靈感草稿", "dot", 8),
            NotebookSectionConfig("待辦清單", "ruled", 8),
        )
    }
}
