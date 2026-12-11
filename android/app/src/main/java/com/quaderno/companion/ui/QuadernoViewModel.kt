package com.quaderno.companion.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quaderno.companion.converter.A4PdfRenderer
import com.quaderno.companion.converter.DocBlock
import com.quaderno.companion.converter.EpubToPdfConverter
import com.quaderno.companion.converter.PdfCompressionMode
import com.quaderno.companion.converter.PdfCompressor
import com.quaderno.companion.converter.UrlNotFoundException
import com.quaderno.companion.converter.WebToPdfConverter
import com.quaderno.companion.data.NotebookSectionConfig
import com.quaderno.companion.data.SettingsStore
import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.AppLanguage
import com.quaderno.companion.notebook.HyperlinkedNotebookGenerator
import com.quaderno.companion.notes.NotesExtractor
import com.quaderno.companion.protocol.BluetoothQuadernoDevice
import com.quaderno.companion.protocol.DeviceStatus
import com.quaderno.companion.protocol.DiscoveredQuaderno
import com.quaderno.companion.protocol.NfcScanResult
import com.quaderno.companion.protocol.PairingSession
import com.quaderno.companion.protocol.QuadernoBluetoothHelper
import com.quaderno.companion.protocol.QuadernoClient
import com.quaderno.companion.protocol.QuadernoDiscovery
import com.quaderno.companion.protocol.RemoteEntry
import com.quaderno.companion.protocol.WakeHelper
import com.quaderno.companion.sync.AutoSyncWorker
import com.quaderno.companion.sync.CloudSyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

data class PendingIncomingShare(
    val uris: List<Uri>,
    val displayNames: List<String>
)

data class CacheStats(
    val tempFilesBytes: Long = 0L,
    val thumbsBytes: Long = 0L,
    val indexBytes: Long = 0L
) {
    val totalBytes: Long get() = tempFilesBytes + thumbsBytes + indexBytes
}

data class UiState(
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val selectedTab: Int = 0,
    val busy: Boolean = false,
    val busyMessage: String = "",
    val snackbarMessage: String? = null,

    // Device & Pairing (Tab 0: 連線)
    val deviceAddr: String = "",
    val deviceMac: String = "",
    val deviceBtAddress: String = "",
    val isPaired: Boolean = false,
    val discoveredDevices: List<DiscoveredQuaderno> = emptyList(),
    val bluetoothDevices: List<BluetoothQuadernoDevice> = emptyList(),
    val nfcStatusMessage: String = "",
    val activePairingSession: PairingSession? = null,
    val deviceStatus: DeviceStatus? = null,
    val standbyTimeout: String = "",

    // Files (Tab 1: 檔案)
    val remoteEntries: List<RemoteEntry> = emptyList(),
    val cachedEntriesUpdatedAt: String = "",
    val cacheStats: CacheStats = CacheStats(),
    val currentRemoteFolder: String = "Document",
    val selectedEntryPaths: Set<String> = emptySet(),
    val multiSelectMode: Boolean = false,
    val fileSearchQuery: String = "",
    val searchCurrentFolderOnly: Boolean = false,
    val pendingWakeOpenEntry: RemoteEntry? = null,
    val pendingWakeRemainingSec: Int = 0,
    val pendingIncomingShare: PendingIncomingShare? = null,
    val lastUploadRootTreeUri: String = "",
    val thumbnailVersion: Int = 0,
    val screenshotBitmap: Bitmap? = null,

    // Sync (Tab 2: 同步)
    val syncFolderUri: String = "",
    val remoteSyncDir: String = "Document",
    val syncDirection: String = "both",
    val backupBeforeOverwrite: Boolean = true,
    val autoExtractOnSync: Boolean = true,
    val autoSyncEnabled: Boolean = false,
    val autoSyncIntervalMin: Long = 0L, // 0L = 永不 (default), 30L, 60L
    val syncLogs: List<String> = emptyList(),

    // Live Color Monitor (Bottom of Tab 2: 同步)
    val monitorIntervalMs: Long = 1000L, // 500L, 1000L (default), 2000L
    val monitorSaveFolderUri: String = "",
    val liveMonitorActive: Boolean = false,
    val liveMonitorPausedByUser: Boolean = false,
    val liveMonitorInForeground: Boolean = true,
    val liveMonitorBitmap: Bitmap? = null,
    val liveMonitorStatusText: String = "",

    // Converter (Tab 3: 轉檔)
    val webUrlInput: String = "",
    val converterFontSizePt: Float = 13.5f,
    val converterAutoUpload: Boolean = false,
    val converterRemoteDir: String = "",
    val pdfCompressEnabled: Boolean = true,
    val pdfCompressMode: String = "grayscale",
    val lastGeneratedFile: File? = null,

    // Notes Extraction (Tab 4: 筆記)
    val notesOutputUri: String = "",
    val notesPreviewMarkdown: String = "",
    val notesLogs: List<String> = emptyList(),

    // Hyperlinked Notebook (Tab 5: 範本)
    val notebookYear: Int = LocalDate.now().year,
    val notebookTitle: String = "QUADERNO A4 數位筆記本",
    val notebookSections: List<NotebookSectionConfig> = SettingsStore.defaultSections(),
    val lastNotebookFile: File? = null
)

class QuadernoViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsStore(app)
    private val discovery = QuadernoDiscovery(app)
    private var pendingWakeJob: Job? = null
    private var liveMonitorJob: Job? = null

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun updateAppLanguage(lang: AppLanguage) {
        settings.appLanguage = lang.code
        AppI18n.currentLanguage = lang
        _state.update { it.copy(appLanguage = lang) }
    }

    private fun loadInitialState(): UiState {
        val savedLang = AppLanguage.fromCode(settings.appLanguage)
        AppI18n.currentLanguage = savedLang
        return UiState(
            appLanguage = savedLang,
            deviceAddr = settings.deviceAddr,
        deviceMac = settings.deviceMac,
        deviceBtAddress = settings.deviceBtAddress,
        isPaired = settings.isPaired,
        remoteEntries = loadCachedEntries(),
        cachedEntriesUpdatedAt = settings.cachedEntriesUpdatedAt,
        cacheStats = computeCacheStats(),
        lastUploadRootTreeUri = settings.lastUploadRootTreeUri,
        syncFolderUri = settings.syncFolderUri,
        remoteSyncDir = settings.remoteSyncDir,
        syncDirection = settings.syncDirection,
        backupBeforeOverwrite = settings.backupBeforeOverwrite,
        autoExtractOnSync = settings.autoExtractOnSync,
        autoSyncEnabled = settings.autoSyncEnabled && settings.autoSyncIntervalMinutes > 0L,
        autoSyncIntervalMin = if (settings.autoSyncEnabled) settings.autoSyncIntervalMinutes else 0L,
        monitorIntervalMs = settings.monitorIntervalMs,
        monitorSaveFolderUri = settings.monitorSaveFolderUri,
        converterFontSizePt = settings.converterFontSizePt,
        converterAutoUpload = settings.converterAutoUpload,
        converterRemoteDir = settings.converterRemoteDir,
        pdfCompressEnabled = settings.pdfCompressEnabled,
        pdfCompressMode = settings.pdfCompressMode,
        notesOutputUri = settings.notesOutputUri,
        notebookYear = settings.notebookYear,
        notebookTitle = settings.notebookTitle,
        notebookSections = settings.getNotebookSections()
    )
    }

    fun setLastUploadRootTreeUri(uri: Uri) {
        persistTreePermission(uri)
        val str = uri.toString()
        settings.lastUploadRootTreeUri = str
        _state.update { it.copy(lastUploadRootTreeUri = str) }
    }

    fun refreshCacheStats() {
        _state.update { it.copy(cacheStats = computeCacheStats()) }
    }

    /**
     * Clear temporary downloaded/generated PDFs and thumbnails to free phone storage.
     * Optionally also clears the lightweight offline filename index (keeps pairing credentials).
     */
    fun clearCache(includeFileIndex: Boolean) {
        val before = computeCacheStats()
        val app = getApplication<Application>()
        runCatching {
            app.cacheDir.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
        if (includeFileIndex) {
            settings.clearCachedEntries()
        }
        val after = computeCacheStats()
        val freed = (before.totalBytes - after.totalBytes).coerceAtLeast(0L)
        _state.update {
            it.copy(
                remoteEntries = if (includeFileIndex) emptyList() else it.remoteEntries,
                cachedEntriesUpdatedAt = if (includeFileIndex) "" else it.cachedEntriesUpdatedAt,
                selectedEntryPaths = if (includeFileIndex) emptySet() else it.selectedEntryPaths,
                multiSelectMode = if (includeFileIndex) false else it.multiSelectMode,
                lastGeneratedFile = null,
                lastNotebookFile = null,
                cacheStats = after,
                thumbnailVersion = it.thumbnailVersion + 1,
                snackbarMessage = if (includeFileIndex) {
                    "已全部清除暫存與離線清單（釋放 ${FileFormatters.formatSize(freed)}）"
                } else {
                    "已清除暫存檔與縮圖（釋放 ${FileFormatters.formatSize(freed)}，保留離線搜尋索引）"
                }
            )
        }
    }

    private fun computeCacheStats(): CacheStats {
        val app = getApplication<Application>()
        val thumbDir = File(app.cacheDir, "pdf_thumbs")
        var tempBytes = 0L
        var thumbBytes = 0L
        app.cacheDir.walkTopDown().forEach { f ->
            if (f.isFile) {
                if (f.absolutePath.startsWith(thumbDir.absolutePath)) {
                    thumbBytes += f.length()
                } else {
                    tempBytes += f.length()
                }
            }
        }
        val indexBytes = settings.getCachedEntriesJson().toByteArray(Charsets.UTF_8).size.toLong()
        return CacheStats(tempFilesBytes = tempBytes, thumbsBytes = thumbBytes, indexBytes = indexBytes)
    }

    fun selectTab(index: Int) = _state.update { it.copy(selectedTab = index) }
    fun showSnackbar(message: String) = _state.update { it.copy(snackbarMessage = message) }
    fun clearSnackbar() = _state.update { it.copy(snackbarMessage = null) }
    fun dismissScreenshot() = _state.update { it.copy(screenshotBitmap = null) }
    fun cancelPairingDialog() = _state.update { it.copy(activePairingSession = null) }

    fun updateDeviceAddr(addr: String) {
        settings.deviceAddr = addr
        _state.update { it.copy(deviceAddr = addr) }
    }

    fun updateDeviceMac(mac: String) {
        settings.deviceMac = mac
        _state.update { it.copy(deviceMac = mac) }
    }

    fun updateWebUrl(url: String) {
        val cleaned = url.trimStart().removePrefix("https://").removePrefix("HTTPS://")
        _state.update { it.copy(webUrlInput = cleaned) }
    }

    fun updateConverterFontSize(pt: Float) {
        val clamped = pt.coerceIn(8f, 48f)
        settings.converterFontSizePt = clamped
        _state.update { it.copy(converterFontSizePt = clamped) }
    }

    fun updateConverterAutoUpload(enabled: Boolean) {
        settings.converterAutoUpload = enabled
        if (!enabled) {
            settings.converterRemoteDir = ""
            _state.update { it.copy(converterAutoUpload = false, converterRemoteDir = "") }
        } else {
            _state.update { it.copy(converterAutoUpload = true) }
        }
    }

    fun updateConverterRemoteDir(dir: String) {
        val cleaned = dir.trim()
        settings.converterRemoteDir = cleaned
        _state.update { it.copy(converterRemoteDir = cleaned) }
    }

    fun updatePdfCompressEnabled(enabled: Boolean) {
        settings.pdfCompressEnabled = enabled
        _state.update { it.copy(pdfCompressEnabled = enabled) }
    }

    fun updatePdfCompressMode(mode: String) {
        val normalized = if (mode == "color") "color" else "grayscale"
        settings.pdfCompressMode = normalized
        _state.update { it.copy(pdfCompressMode = normalized) }
    }

    fun updateRemoteSyncDir(dir: String) {
        settings.remoteSyncDir = dir
        _state.update { it.copy(remoteSyncDir = dir) }
    }

    fun updateSyncDirection(dir: String) {
        settings.syncDirection = dir
        _state.update { it.copy(syncDirection = dir) }
    }

    fun updateBackupBeforeOverwrite(enabled: Boolean) {
        settings.backupBeforeOverwrite = enabled
        _state.update { it.copy(backupBeforeOverwrite = enabled) }
    }

    fun updateAutoExtractOnSync(enabled: Boolean) {
        settings.autoExtractOnSync = enabled
        _state.update { it.copy(autoExtractOnSync = enabled) }
    }

    fun setSyncFolderUri(uri: Uri) {
        persistTreePermission(uri)
        settings.syncFolderUri = uri.toString()
        _state.update { it.copy(syncFolderUri = uri.toString(), snackbarMessage = "已設定同步資料夾") }
    }

    fun setNotesOutputUri(uri: Uri) {
        persistTreePermission(uri)
        settings.notesOutputUri = uri.toString()
        _state.update { it.copy(notesOutputUri = uri.toString(), snackbarMessage = "已設定筆記輸出資料夾") }
    }

    fun toggleAutoSync(enabled: Boolean, intervalMin: Long = _state.value.autoSyncIntervalMin) {
        val effectiveInterval = when {
            !enabled || intervalMin <= 0L -> 0L
            else -> intervalMin.coerceAtLeast(30L)
        }
        val effectiveEnabled = enabled && effectiveInterval > 0L
        settings.autoSyncEnabled = effectiveEnabled
        settings.autoSyncIntervalMinutes = effectiveInterval
        if (effectiveEnabled) {
            AutoSyncWorker.schedule(getApplication(), effectiveInterval)
        } else {
            AutoSyncWorker.cancel(getApplication())
        }
        _state.update {
            it.copy(
                autoSyncEnabled = effectiveEnabled,
                autoSyncIntervalMin = effectiveInterval,
                snackbarMessage = if (effectiveEnabled) "已啟用背景 Wi-Fi 自動同步（每 $effectiveInterval 分鐘）" else "背景自動同步：永不"
            )
        }
    }

    fun updateNotebookYear(year: Int) {
        settings.notebookYear = year
        _state.update { it.copy(notebookYear = year) }
    }

    fun updateNotebookTitle(title: String) {
        settings.notebookTitle = title
        _state.update { it.copy(notebookTitle = title) }
    }

    fun updateNotebookSections(sections: List<NotebookSectionConfig>) {
        settings.saveNotebookSections(sections)
        _state.update { it.copy(notebookSections = sections) }
    }

    /** Handle Android Share Sheet intents (URL from Chrome or any browser). */
    fun handleSharedText(sharedText: String) {
        val rawUrl = WebToPdfConverter.extractFirstUrl(sharedText).trim()
        val displayUrl = rawUrl.removePrefix("https://").removePrefix("HTTPS://")
        _state.update {
            it.copy(
                selectedTab = 3, // Tab 3: 轉檔
                webUrlInput = displayUrl,
                snackbarMessage = "已帶入分享網址，點擊按鈕即可轉成 A4 PDF"
            )
        }
    }

    fun dismissPendingIncomingShare() = _state.update { it.copy(pendingIncomingShare = null) }

    fun setMultiSelectMode(enabled: Boolean) {
        _state.update {
            it.copy(
                multiSelectMode = enabled,
                selectedEntryPaths = if (enabled) it.selectedEntryPaths else emptySet()
            )
        }
    }

    /** Handle one or multiple files/folders shared from external Android file manager apps. */
    fun handleSharedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val names = uris.map { queryFileName(it) }
        _state.update {
            it.copy(
                selectedTab = 1, // Tab 1: 檔案
                pendingIncomingShare = PendingIncomingShare(uris = uris, displayNames = names),
                snackbarMessage = "已接收 ${uris.size} 個分享項目，請選擇目標資料夾"
            )
        }
    }

    /**
     * Upload all files/folders received from an external file manager into targetRemoteFolder.
     * Supports: PDFs, recursive directories (content:// or file://), ZIP archives, and optional
     * automatic conversion of EPUB / TXT / MD files into A4 e-ink PDFs.
     */
    fun confirmUploadIncomingShare(rawTargetFolder: String, autoConvertNonPdf: Boolean = true) =
        runTask("正在整理並上傳分享的檔案至 Quaderno...") {
            val pending = _state.value.pendingIncomingShare ?: return@runTask
            val targetBase = normalizeRemoteFolder(rawTargetFolder)
            _state.update { it.copy(pendingIncomingShare = null) }

            val client = wakeAndAuthenticateClient()
            client.ensureFolder(targetBase)

            val uploaded = uploadUriListRecursive(
                client = client,
                uris = pending.uris,
                targetBase = targetBase,
                autoConvertNonPdf = autoConvertNonPdf
            )

            val entries = client.listEntries("Document")
            val stamp = saveCachedEntries(entries)
            _state.update {
                it.copy(
                    remoteEntries = entries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    thumbnailVersion = it.thumbnailVersion + 1,
                    snackbarMessage = "分享上傳完成：共上傳 $uploaded 份檔案至 $targetBase"
                )
            }
        }

    /** Upload an entire phone folder (chosen via SAF OpenDocumentTree) preserving subfolder hierarchy. */
    fun uploadLocalFolder(treeUri: Uri, autoConvertNonPdf: Boolean = true) =
        runTask("正在掃描並上傳整個資料夾至 Quaderno...") {
            val app = getApplication<Application>()
            val cr = app.contentResolver
            val rootDoc = DocumentFile.fromTreeUri(app, treeUri)
                ?: error("無法讀取所選資料夾")
            val folderName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "UploadedFolder"
            val targetBase = normalizeRemoteFolder("${_state.value.currentRemoteFolder}/$folderName")

            val client = wakeAndAuthenticateClient()
            client.ensureFolder(targetBase)

            val files = mutableListOf<Pair<DocumentFile, String>>() // doc, relativeSubDir
            fun walk(dir: DocumentFile, relDir: String) {
                for (child in dir.listFiles()) {
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue
                    if (child.isDirectory) {
                        val nextRel = if (relDir.isBlank()) name else "$relDir/$name"
                        walk(child, nextRel)
                    } else if (child.isFile) {
                        files.add(child to relDir)
                    }
                }
            }
            walk(rootDoc, "")
            require(files.isNotEmpty()) { "所選資料夾內沒有可上傳的檔案" }

            var uploaded = 0
            var skipped = 0
            files.forEachIndexed { idx, (doc, relDir) ->
                val name = doc.name ?: return@forEachIndexed
                _state.update { it.copy(busyMessage = "資料夾上傳 (${idx + 1}/${files.size})：$name") }
                val destDir = if (relDir.isBlank()) targetBase else "$targetBase/$relDir"
                if (name.lowercase().endsWith(".pdf")) {
                    val remotePath = client.uploadPdfFromUri(cr, doc.uri, destDir, name, app.cacheDir)
                    PdfThumbnailCache.cacheThumbnailFromUri(app, remotePath, doc.uri)
                    uploaded++
                } else {
                    val rawBytes = cr.openInputStream(doc.uri)?.use { it.readBytes() }
                    if (rawBytes != null && uploadSingleBytesWithOptionalConvert(client, rawBytes, name, destDir, autoConvertNonPdf)) {
                        uploaded++
                    } else {
                        skipped++
                    }
                }
            }

            val entries = client.listEntries("Document")
            val stamp = saveCachedEntries(entries)
            _state.update {
                it.copy(
                    remoteEntries = entries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    thumbnailVersion = it.thumbnailVersion + 1,
                    snackbarMessage = "資料夾上傳完成：成功 $uploaded 份" +
                        (if (skipped > 0) "（略過 $skipped 份非支援格式）" else "") +
                        " → $targetBase"
                )
            }
        }

    /** Upload multiple selected phone folders preserving each folder's name and nested subfolders. */
    fun uploadMultipleLocalFolders(folders: List<DocumentFile>, autoConvertNonPdf: Boolean = true) =
        runTask("正在掃描並上傳 ${folders.size} 個資料夾至 Quaderno...") {
            require(folders.isNotEmpty()) { "請至少選擇一個資料夾" }
            val app = getApplication<Application>()
            val cr = app.contentResolver
            val baseRemote = _state.value.currentRemoteFolder
            val client = wakeAndAuthenticateClient()

            // Collect (DocumentFile, fullTargetRemoteDir) across all selected folders
            val fileTasks = mutableListOf<Pair<DocumentFile, String>>()
            val foldersToEnsure = LinkedHashSet<String>()

            fun walk(dir: DocumentFile, remoteDir: String) {
                foldersToEnsure.add(remoteDir)
                for (child in dir.listFiles()) {
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue
                    if (child.isDirectory) {
                        walk(child, "$remoteDir/$name")
                    } else if (child.isFile) {
                        fileTasks.add(child to remoteDir)
                    }
                }
            }

            folders.forEachIndexed { fIdx, folder ->
                val folderName = folder.name?.takeIf { it.isNotBlank() } ?: "Folder_${fIdx + 1}"
                val targetBase = normalizeRemoteFolder("$baseRemote/$folderName")
                walk(folder, targetBase)
            }

            // Ensure all selected folder trees exist even if some folders are empty
            foldersToEnsure.forEach { remoteDir -> client.ensureFolder(remoteDir) }

            var uploaded = 0
            var skipped = 0
            fileTasks.forEachIndexed { idx, (doc, destDir) ->
                val name = doc.name ?: return@forEachIndexed
                _state.update { it.copy(busyMessage = "批次資料夾上傳 (${idx + 1}/${fileTasks.size})：$name") }
                if (name.lowercase().endsWith(".pdf")) {
                    val remotePath = client.uploadPdfFromUri(cr, doc.uri, destDir, name, app.cacheDir)
                    PdfThumbnailCache.cacheThumbnailFromUri(app, remotePath, doc.uri)
                    uploaded++
                } else {
                    val rawBytes = cr.openInputStream(doc.uri)?.use { it.readBytes() }
                    if (rawBytes != null && uploadSingleBytesWithOptionalConvert(client, rawBytes, name, destDir, autoConvertNonPdf)) {
                        uploaded++
                    } else {
                        skipped++
                    }
                }
            }

            val entries = client.listEntries("Document")
            val stamp = saveCachedEntries(entries)
            _state.update {
                it.copy(
                    remoteEntries = entries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    thumbnailVersion = it.thumbnailVersion + 1,
                    snackbarMessage = "已上傳 ${folders.size} 個資料夾（共 $uploaded 份檔案" +
                        (if (skipped > 0) "，略過 $skipped 份非支援格式" else "") +
                        "）→ $baseRemote"
                )
            }
        }

    private suspend fun uploadUriListRecursive(
        client: QuadernoClient,
        uris: List<Uri>,
        targetBase: String,
        autoConvertNonPdf: Boolean
    ): Int {
        var uploaded = 0
        val app = getApplication<Application>()
        val cr = app.contentResolver

        for ((uIdx, uri) in uris.withIndex()) {
            // 1. Check file:// directory or file shared by third-party file managers
            if (uri.scheme == "file" && uri.path != null) {
                val f = File(uri.path!!)
                if (f.isDirectory) {
                    val subRoot = "$targetBase/${f.name}"
                    client.ensureFolder(subRoot)
                    val nested = f.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
                    nested.forEachIndexed { idx, child ->
                        _state.update { it.copy(busyMessage = "上傳資料夾 ${f.name} (${idx + 1}/${nested.size})：${child.name}") }
                        val relParent = child.parentFile?.relativeTo(f)?.path?.replace('\\', '/')?.takeIf { it.isNotBlank() && it != "." }
                        val destDir = if (relParent == null) subRoot else "$subRoot/$relParent"
                        if (child.name.lowercase().endsWith(".pdf")) {
                            val remotePath = client.uploadPdfFromFile(child, destDir, child.name)
                            PdfThumbnailCache.cacheThumbnailFromFile(app, remotePath, child)
                            uploaded++
                        } else if (uploadSingleBytesWithOptionalConvert(client, child.readBytes(), child.name, destDir, autoConvertNonPdf)) {
                            uploaded++
                        }
                    }
                    continue
                } else if (f.isFile && f.name.lowercase().endsWith(".pdf")) {
                    _state.update { it.copy(busyMessage = "正在串流上傳 (${uIdx + 1}/${uris.size})：${f.name}") }
                    val remotePath = client.uploadPdfFromFile(f, targetBase, f.name)
                    PdfThumbnailCache.cacheThumbnailFromFile(app, remotePath, f)
                    uploaded++
                    continue
                }
            }

            // 2. Check content:// DocumentFile directory (e.g. MiXplorer / Solid Explorer / SAF tree)
            val docTree = runCatching { DocumentFile.fromTreeUri(app, uri) }.getOrNull()
            val docSingle = runCatching { DocumentFile.fromSingleUri(app, uri) }.getOrNull()
            val dirDoc = when {
                docTree != null && docTree.isDirectory -> docTree
                docSingle != null && docSingle.isDirectory -> docSingle
                else -> null
            }
            if (dirDoc != null) {
                val dirName = dirDoc.name?.takeIf { it.isNotBlank() } ?: "SharedFolder"
                val subRoot = "$targetBase/$dirName"
                client.ensureFolder(subRoot)
                val nested = mutableListOf<Pair<DocumentFile, String>>()
                fun walk(d: DocumentFile, rel: String) {
                    for (c in d.listFiles()) {
                        val n = c.name ?: continue
                        if (n.startsWith(".")) continue
                        if (c.isDirectory) walk(c, if (rel.isBlank()) n else "$rel/$n")
                        else if (c.isFile) nested.add(c to rel)
                    }
                }
                walk(dirDoc, "")
                nested.forEachIndexed { idx, (cDoc, rel) ->
                    val n = cDoc.name ?: return@forEachIndexed
                    _state.update { it.copy(busyMessage = "上傳資料夾 $dirName (${idx + 1}/${nested.size})：$n") }
                    val destDir = if (rel.isBlank()) subRoot else "$subRoot/$rel"
                    if (n.lowercase().endsWith(".pdf")) {
                        val remotePath = client.uploadPdfFromUri(cr, cDoc.uri, destDir, n, app.cacheDir)
                        PdfThumbnailCache.cacheThumbnailFromUri(app, remotePath, cDoc.uri)
                        uploaded++
                    } else {
                        val bytes = cr.openInputStream(cDoc.uri)?.use { it.readBytes() }
                        if (bytes != null && uploadSingleBytesWithOptionalConvert(client, bytes, n, destDir, autoConvertNonPdf)) {
                            uploaded++
                        }
                    }
                }
                continue
            }

            // 3. Regular file URI (PDF streams directly; ZIP unpacks via stream; EPUB/TXT convert)
            val name = queryFileName(uri)
            val lower = name.lowercase()
            _state.update { it.copy(busyMessage = "正在上傳 (${uIdx + 1}/${uris.size})：$name") }

            if (lower.endsWith(".pdf")) {
                val remotePath = client.uploadPdfFromUri(cr, uri, targetBase, name, app.cacheDir)
                PdfThumbnailCache.cacheThumbnailFromUri(app, remotePath, uri)
                uploaded++
                continue
            }

            if (lower.endsWith(".zip")) {
                // Stream-unpack ZIP shared as a folder by file managers without holding the archive in heap
                val zipBase = "$targetBase/${name.removeSuffix(".zip").removeSuffix(".ZIP")}"
                var zipCount = 0
                runCatching {
                    cr.openInputStream(uri)?.use { rawIn ->
                        ZipInputStream(rawIn.buffered(64 * 1024)).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory) {
                                    val ePath = entry.name.replace('\\', '/').trimStart('/')
                                    val eName = ePath.substringAfterLast('/')
                                    if (!eName.startsWith(".") && !ePath.startsWith("__MACOSX")) {
                                        val relDir = ePath.substringBeforeLast('/', "")
                                        val destDir = if (relDir.isBlank()) zipBase else "$zipBase/$relDir"
                                        if (eName.lowercase().endsWith(".pdf")) {
                                            val tmpPdf = File.createTempFile("zip_pdf_", ".pdf", app.cacheDir)
                                            try {
                                                tmpPdf.outputStream().buffered(64 * 1024).use { out ->
                                                    zis.copyTo(out, bufferSize = 64 * 1024)
                                                }
                                                val remotePath = client.uploadPdfFromFile(tmpPdf, destDir, eName)
                                                PdfThumbnailCache.cacheThumbnailFromFile(app, remotePath, tmpPdf)
                                                uploaded++
                                                zipCount++
                                            } finally {
                                                tmpPdf.delete()
                                            }
                                        } else {
                                            val eBytes = zis.readBytes()
                                            if (uploadSingleBytesWithOptionalConvert(client, eBytes, eName, destDir, autoConvertNonPdf)) {
                                                uploaded++
                                                zipCount++
                                            }
                                        }
                                    }
                                }
                                entry = zis.nextEntry
                            }
                        }
                    }
                }
                if (zipCount > 0) continue
            }

            val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: continue
            if (uploadSingleBytesWithOptionalConvert(client, bytes, name, targetBase, autoConvertNonPdf)) {
                uploaded++
            }
        }
        return uploaded
    }

    private suspend fun uploadSingleBytesWithOptionalConvert(
        client: QuadernoClient,
        rawBytes: ByteArray,
        fileName: String,
        destRemoteDir: String,
        autoConvertNonPdf: Boolean
    ): Boolean {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".pdf") -> {
                val remotePath = client.uploadPdf(rawBytes, destRemoteDir, fileName)
                PdfThumbnailCache.cacheThumbnailFromPdfBytes(getApplication(), remotePath, rawBytes)
                true
            }
            autoConvertNonPdf && lower.endsWith(".epub") -> {
                val converted = EpubToPdfConverter.convert(
                    ByteArrayInputStream(rawBytes),
                    fallbackName = fileName,
                    fontSizePt = _state.value.converterFontSizePt
                )
                val remotePath = client.uploadPdf(converted.pdfBytes, destRemoteDir, converted.suggestedFileName)
                PdfThumbnailCache.cacheThumbnailFromPdfBytes(getApplication(), remotePath, converted.pdfBytes)
                true
            }
            autoConvertNonPdf && (lower.endsWith(".txt") || lower.endsWith(".md")) -> {
                val title = fileName.substringBeforeLast('.')
                val text = String(rawBytes, Charsets.UTF_8)
                val blocks = buildList {
                    add(DocBlock.Heading(1, title))
                    text.split(Regex("\\r?\\n\\s*\\r?\\n")).forEach { para ->
                        val clean = para.trim()
                        if (clean.isNotEmpty()) add(DocBlock.Paragraph(clean))
                    }
                }
                val pdfBytes = A4PdfRenderer.render(title, blocks, bodyFontSizePt = _state.value.converterFontSizePt)
                val outName = "${WebToPdfConverter.sanitizeFileName(title)}.pdf"
                val remotePath = client.uploadPdf(pdfBytes, destRemoteDir, outName)
                PdfThumbnailCache.cacheThumbnailFromPdfBytes(getApplication(), remotePath, pdfBytes)
                true
            }
            else -> false
        }
    }

    // ==================== Tab 1: Device & Pairing ====================

    fun scanForDevices() = runTask("正在掃描 Wi-Fi 與手機熱點網段上的 Quaderno...") {
        val list = discovery.scan(4000L)
        val autoAppliedIp = if (list.size == 1) {
            settings.deviceAddr = list.first().hostIp
            list.first().hostIp
        } else if (_state.value.deviceAddr.isBlank() && list.isNotEmpty()) {
            settings.deviceAddr = list.first().hostIp
            list.first().hostIp
        } else {
            _state.value.deviceAddr
        }
        _state.update {
            it.copy(
                discoveredDevices = list,
                deviceAddr = autoAppliedIp,
                snackbarMessage = if (list.isEmpty()) {
                    "未自動找到裝置，請確認 Quaderno 已連上 Wi-Fi 或手機熱點並喚醒螢幕，再重試或手動輸入 IP"
                } else if (list.size == 1) {
                    val d = list.first()
                    "已找到並套用：${d.name} (${d.hostIp} · ${d.serviceType})"
                } else {
                    "找到 ${list.size} 台裝置，請點選要連線的 IP"
                }
            )
        }
    }

    fun startPairing() = runTask("正在請求 Quaderno 顯示配對 PIN 碼...") {
        val addr = _state.value.deviceAddr.trim()
        require(addr.isNotBlank()) { "請先輸入 Quaderno 的 Wi-Fi IP 位址" }
        val client = QuadernoClient(addr)
        val session = client.beginPairing()
        _state.update { it.copy(activePairingSession = session) }
    }

    fun submitPairingPin(pin: String) = runTask("正在驗證 PIN 碼並產生 RSA 憑證...") {
        val session = _state.value.activePairingSession ?: error("配對工作階段已過期，請重試")
        val client = QuadernoClient(session.addr)
        val creds = client.finishPairing(session, pin)
        settings.clientId = creds.clientId
        settings.privateKeyPem = creds.privateKeyPem
        _state.update {
            it.copy(
                activePairingSession = null,
                isPaired = true,
                snackbarMessage = "配對成功！已儲存本機憑證，不需原廠 App"
            )
        }
        refreshDeviceAndFilesInternal()
    }

    fun clearPairing() {
        settings.clearPairing()
        _state.update {
            it.copy(
                isPaired = false,
                deviceStatus = null,
                remoteEntries = emptyList(),
                snackbarMessage = "已清除配對憑證"
            )
        }
    }

    fun refreshDeviceAndFiles() = runTask("正在喚醒並連線 Quaderno 取得狀態與檔案列表...") {
        refreshDeviceAndFilesInternal()
    }

    private suspend fun refreshDeviceAndFilesInternal() {
        try {
            val client = wakeAndAuthenticateClient()
            val status = client.getStatus()
            val entries = client.listEntries("Document")
            val timeout = runCatching { client.getStandbyTimeout() }.getOrDefault("")
            if (status.macAddress.isNotBlank()) {
                settings.deviceMac = status.macAddress
            }
            val detectedBt = status.btAddress.ifBlank {
                QuadernoBluetoothHelper.getPairedDevices(getApplication())
                    .firstOrNull { it.isLikelyQuaderno }?.address.orEmpty()
            }
            if (detectedBt.isNotBlank()) {
                settings.deviceBtAddress = detectedBt
            }
            val stamp = saveCachedEntries(entries)
            _state.update {
                it.copy(
                    deviceStatus = status,
                    deviceMac = status.macAddress.ifBlank { it.deviceMac },
                    deviceBtAddress = detectedBt.ifBlank { it.deviceBtAddress },
                    standbyTimeout = timeout.ifBlank { it.standbyTimeout },
                    remoteEntries = entries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    snackbarMessage = "連線成功｜電量 ${status.batteryLevel}%｜剩餘 ${"%.2f".format(status.storageFreeGb)} GB"
                )
            }
        } catch (t: Throwable) {
            _state.update { it.copy(deviceStatus = null) }
            throw t
        }
    }

    fun scanBluetoothDevices() = runTask("正在掃描附近藍牙裝置...") {
        val app = getApplication<Application>()
        require(QuadernoBluetoothHelper.isBluetoothEnabled(app)) { "請先開啟手機藍牙功能" }
        require(QuadernoBluetoothHelper.hasPermissions(app)) { "尚未授予藍牙權限" }
        val list = QuadernoBluetoothHelper.scanDevices(app, 4500L)
        val autoBt = list.firstOrNull { it.isLikelyQuaderno }?.address.orEmpty()
        if (autoBt.isNotBlank()) {
            settings.deviceBtAddress = autoBt
        }
        _state.update {
            it.copy(
                bluetoothDevices = list,
                deviceBtAddress = autoBt.ifBlank { it.deviceBtAddress },
                snackbarMessage = if (list.isEmpty()) {
                    "未掃描到藍牙裝置，請確認 Quaderno 已開啟藍牙"
                } else {
                    "找到 ${list.size} 個藍牙裝置"
                }
            )
        }
    }

    fun pairBluetoothDevice(device: BluetoothQuadernoDevice) {
        val app = getApplication<Application>()
        val ok = QuadernoBluetoothHelper.pairDevice(app, device.address)
        if (device.address.isNotBlank()) {
            settings.deviceBtAddress = device.address
        }
        _state.update {
            it.copy(
                deviceBtAddress = device.address.ifBlank { it.deviceBtAddress },
                snackbarMessage = if (ok) {
                    if (device.isBonded) "已選取已配對藍牙裝置：${device.name} (${device.address})"
                    else "已送出藍牙配對請求：${device.name}，請在 Quaderno 螢幕確認"
                } else {
                    "無法啟動藍牙配對，請確認權限與藍牙已開啟"
                }
            )
        }
    }

    fun onNfcTagDetected(result: NfcScanResult) {
        result.extractedBtMac?.takeIf { it.isNotBlank() }?.let { bt ->
            settings.deviceBtAddress = bt
        }
        result.extractedIp?.takeIf { it.isNotBlank() }?.let { ip ->
            settings.deviceAddr = ip
        }
        val info = buildString {
            append("NFC 感應成功")
            if (result.tagIdHex.isNotBlank()) append(" (ID: ${result.tagIdHex})")
            result.extractedBtMac?.let { append(" · BT: $it") }
            result.extractedIp?.let { append(" · IP: $it") }
        }
        _state.update {
            it.copy(
                deviceAddr = result.extractedIp ?: it.deviceAddr,
                deviceBtAddress = result.extractedBtMac ?: it.deviceBtAddress,
                nfcStatusMessage = info,
                snackbarMessage = info
            )
        }
        // NFC touch wakes Quaderno; automatically attempt Wi-Fi reconnect if paired
        if (settings.isPaired && (result.extractedIp ?: _state.value.deviceAddr).isNotBlank()) {
            refreshDeviceAndFiles()
        }
    }

    fun updateStandbyTimeout(value: String) = runTask("正在更新 Quaderno 自動休眠時間...") {
        val client = wakeAndAuthenticateClient()
        client.setStandbyTimeout(value)
        val confirmed = runCatching { client.getStandbyTimeout() }.getOrDefault(value)
        _state.update {
            it.copy(
                standbyTimeout = confirmed,
                snackbarMessage = "已更新 Quaderno 自動休眠時間為：$confirmed"
            )
        }
    }

    private fun loadCachedEntries(): List<RemoteEntry> {
        val raw = settings.getCachedEntriesJson()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RemoteEntry(
                    entryId = o.optString("id", ""),
                    entryPath = o.optString("path", ""),
                    entryName = o.optString("name", ""),
                    entryType = o.optString("type", "document"),
                    modifiedDate = o.optString("mod", ""),
                    fileSize = o.optLong("size", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveCachedEntries(entries: List<RemoteEntry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.entryId)
                put("path", e.entryPath)
                put("name", e.entryName)
                put("type", e.entryType)
                put("mod", e.modifiedDate)
                put("size", e.fileSize)
            })
        }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        settings.saveCachedEntriesJson(arr.toString(), stamp)
        return stamp
    }

    fun setCurrentRemoteFolder(folder: String) =
        _state.update { it.copy(currentRemoteFolder = folder, selectedEntryPaths = emptySet()) }

    fun updateFileSearchQuery(query: String) =
        _state.update { it.copy(fileSearchQuery = query) }

    fun setSearchCurrentFolderOnly(currentOnly: Boolean) =
        _state.update { it.copy(searchCurrentFolderOnly = currentOnly) }

    fun toggleSelectEntry(entryPath: String) {
        _state.update { st ->
            val next = st.selectedEntryPaths.toMutableSet()
            if (!next.add(entryPath)) next.remove(entryPath)
            st.copy(selectedEntryPaths = next)
        }
    }

    fun selectAllInCurrentFolder() {
        _state.update { st ->
            val prefix = "${st.currentRemoteFolder}/"
            val directPaths = st.remoteEntries
                .filter { it.entryPath.startsWith(prefix) && !it.entryPath.removePrefix(prefix).contains('/') }
                .map { it.entryPath }
                .toSet()
            val next = if (st.selectedEntryPaths.containsAll(directPaths) && directPaths.isNotEmpty()) {
                emptySet()
            } else {
                directPaths
            }
            st.copy(selectedEntryPaths = next)
        }
    }

    fun toggleSelectAllDisplayed(displayedPaths: Set<String>) {
        _state.update { st ->
            val next = if (displayedPaths.isNotEmpty() && st.selectedEntryPaths.containsAll(displayedPaths)) {
                emptySet()
            } else {
                displayedPaths
            }
            st.copy(selectedEntryPaths = next)
        }
    }

    fun clearSelection() = _state.update { it.copy(selectedEntryPaths = emptySet()) }

    fun createRemoteFolder(folderName: String) = runTask("正在建立資料夾 $folderName ...") {
        val clean = folderName.trim().replace('/', '_').replace('\\', '_')
        require(clean.isNotBlank()) { "資料夾名稱不可為空" }
        val targetPath = "${_state.value.currentRemoteFolder}/$clean"
        val client = authenticatedClient()
        client.ensureFolder(targetPath)
        val entries = client.listEntries("Document")
        _state.update { it.copy(remoteEntries = entries, snackbarMessage = "已建立資料夾：$targetPath") }
    }

    fun uploadMultipleLocalFiles(
        uris: List<Uri>,
        targetFolder: String = _state.value.currentRemoteFolder,
        autoConvertNonPdf: Boolean = true
    ) = runTask("正在上傳 ${uris.size} 個檔案...") {
        if (uris.isEmpty()) return@runTask
        val client = wakeAndAuthenticateClient()
        val targetDir = normalizeRemoteFolder(targetFolder)
        client.ensureFolder(targetDir)
        val uploaded = uploadUriListRecursive(
            client = client,
            uris = uris,
            targetBase = targetDir,
            autoConvertNonPdf = autoConvertNonPdf
        )
        val entries = client.listEntries("Document")
        val stamp = saveCachedEntries(entries)
        _state.update {
            it.copy(
                remoteEntries = entries,
                cachedEntriesUpdatedAt = stamp,
                cacheStats = computeCacheStats(),
                thumbnailVersion = it.thumbnailVersion + 1,
                snackbarMessage = if (uploaded > 0) {
                    "上傳完成：共 $uploaded 份檔案至 $targetDir"
                } else {
                    "所選檔案皆為不支援格式（支援 PDF / EPUB / TXT / MD / ZIP）"
                }
            )
        }
    }

    fun uploadMultipleLocalPdfs(uris: List<Uri>) = uploadMultipleLocalFiles(uris, _state.value.currentRemoteFolder, autoConvertNonPdf = true)

    /**
     * Checks if copying or moving selected items to rawTargetFolder would collide with existing files.
     * Returns the list of colliding filenames so the UI can show an overwrite warning dialog before executing.
     */
    fun findTransferConflicts(rawTargetFolder: String, isCopy: Boolean): List<String> {
        val targetFolder = normalizeRemoteFolder(rawTargetFolder)
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        val existingDocPaths = st.remoteEntries.filter { !it.isFolder }.map { it.entryPath }.toSet()
        val conflicts = LinkedHashSet<String>()

        for (entry in selected) {
            if (!entry.isFolder) {
                val destPath = "$targetFolder/${entry.entryName}"
                if (destPath in existingDocPaths) {
                    // For move into the exact same folder, it's a no-op rather than an overwrite
                    if (isCopy || destPath != entry.entryPath) {
                        conflicts.add(entry.entryName)
                    }
                }
            } else {
                val destSubRoot = "$targetFolder/${entry.entryName}"
                val prefix = "${entry.entryPath}/"
                st.remoteEntries.filter { !it.isFolder && it.entryPath.startsWith(prefix) }.forEach { child ->
                    val rel = child.entryPath.removePrefix(prefix)
                    val destPath = "$destSubRoot/$rel"
                    if (destPath in existingDocPaths && (isCopy || destPath != child.entryPath)) {
                        conflicts.add("${entry.entryName}/$rel")
                    }
                }
            }
        }
        return conflicts.toList()
    }

    fun batchCopySelected(rawTargetFolder: String, overwriteExisting: Boolean = false) = runTask("正在複製選取項目...") {
        val targetFolder = normalizeRemoteFolder(rawTargetFolder)
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        require(selected.isNotEmpty()) { "尚未選取任何項目" }

        val client = wakeAndAuthenticateClient()
        client.ensureFolder(targetFolder)
        val existingByPath = st.remoteEntries.filter { !it.isFolder }.associateBy { it.entryPath }

        // Expand selected folders into their contained documents (preserving relative subfolder paths)
        val tasks = mutableListOf<Triple<RemoteEntry, String, String?>>() // doc, destFolder, optionalNewName
        for (entry in selected) {
            if (!entry.isFolder) {
                val destPath = "$targetFolder/${entry.entryName}"
                val hasCollision = destPath in existingByPath
                val newName = if (hasCollision && !overwriteExisting) appendCopySuffix(entry.entryName) else null
                tasks.add(Triple(entry, targetFolder, newName))
            } else {
                val destSubRoot = "$targetFolder/${entry.entryName}"
                client.ensureFolder(destSubRoot)
                val prefix = "${entry.entryPath}/"
                st.remoteEntries.filter { !it.isFolder && it.entryPath.startsWith(prefix) }.forEach { child ->
                    val relDir = child.entryPath.removePrefix(prefix).substringBeforeLast('/', "")
                    val destDir = if (relDir.isBlank()) destSubRoot else "$destSubRoot/$relDir"
                    val destPath = "$destDir/${child.entryName}"
                    val newName = if (destPath in existingByPath && !overwriteExisting) appendCopySuffix(child.entryName) else null
                    tasks.add(Triple(child, destDir, newName))
                }
            }
        }

        tasks.forEachIndexed { idx, (doc, destDir, newName) ->
            _state.update { it.copy(busyMessage = "正在複製 (${idx + 1}/${tasks.size})：${doc.entryName}") }
            val destPath = "$destDir/${newName ?: doc.entryName}"
            if (overwriteExisting && destPath != doc.entryPath) {
                existingByPath[destPath]?.let { conflict ->
                    runCatching { client.deleteDocumentById(conflict.entryId) }
                }
            }
            val effectiveName = if (destPath == doc.entryPath) appendCopySuffix(doc.entryName) else newName
            client.copyDocument(doc.entryId, destDir, effectiveName)
        }

        val entries = client.listEntries("Document")
        val stamp = saveCachedEntries(entries)
        _state.update {
            it.copy(
                remoteEntries = entries,
                cachedEntriesUpdatedAt = stamp,
                selectedEntryPaths = emptySet(),
                multiSelectMode = false,
                snackbarMessage = "複製完成：已複製 ${tasks.size} 份檔案至 $targetFolder"
            )
        }
    }

    fun batchMoveSelected(rawTargetFolder: String, overwriteExisting: Boolean = false) = runTask("正在移動選取項目...") {
        val targetFolder = normalizeRemoteFolder(rawTargetFolder)
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        require(selected.isNotEmpty()) { "尚未選取任何項目" }

        val client = wakeAndAuthenticateClient()
        client.ensureFolder(targetFolder)
        val existingByPath = st.remoteEntries.filter { !it.isFolder }.associateBy { it.entryPath }

        var movedDocs = 0
        val foldersToCleanup = mutableListOf<RemoteEntry>()

        for (entry in selected) {
            if (!entry.isFolder) {
                val srcFolder = entry.entryPath.substringBeforeLast('/', "Document")
                if (srcFolder == targetFolder) continue
                val destPath = "$targetFolder/${entry.entryName}"
                if (destPath in existingByPath && overwriteExisting) {
                    runCatching { client.deleteDocumentById(existingByPath[destPath]!!.entryId) }
                }
                val newName = if (destPath in existingByPath && !overwriteExisting) appendCopySuffix(entry.entryName) else null
                _state.update { it.copy(busyMessage = "正在移動：${entry.entryName}") }
                client.moveDocument(entry.entryId, targetFolder, newName)
                movedDocs++
            } else {
                if (targetFolder == entry.entryPath || targetFolder.startsWith("${entry.entryPath}/")) {
                    throw IllegalArgumentException("不能將資料夾「${entry.entryName}」移動到自己內部")
                }
                val destSubRoot = "$targetFolder/${entry.entryName}"
                client.ensureFolder(destSubRoot)
                val prefix = "${entry.entryPath}/"
                st.remoteEntries.filter { !it.isFolder && it.entryPath.startsWith(prefix) }.forEach { child ->
                    val relDir = child.entryPath.removePrefix(prefix).substringBeforeLast('/', "")
                    val destDir = if (relDir.isBlank()) destSubRoot else "$destSubRoot/$relDir"
                    val destPath = "$destDir/${child.entryName}"
                    if (destPath in existingByPath && destPath != child.entryPath && overwriteExisting) {
                        runCatching { client.deleteDocumentById(existingByPath[destPath]!!.entryId) }
                    }
                    val newName = if (destPath in existingByPath && destPath != child.entryPath && !overwriteExisting) {
                        appendCopySuffix(child.entryName)
                    } else null
                    _state.update { it.copy(busyMessage = "正在移動：${child.entryName}") }
                    client.moveDocument(child.entryId, destDir, newName)
                    movedDocs++
                }
                foldersToCleanup.add(entry)
            }
        }

        // Clean up emptied source folders after moving their documents
        for (folder in foldersToCleanup) {
            val prefix = "${folder.entryPath}/"
            st.remoteEntries
                .filter { it.isFolder && it.entryPath.startsWith(prefix) }
                .sortedByDescending { it.entryPath.count { ch -> ch == '/' } }
                .forEach { sub -> runCatching { client.deleteFolderById(sub.entryId) } }
            runCatching { client.deleteFolderById(folder.entryId) }
        }

        val entries = client.listEntries("Document")
        val stamp = saveCachedEntries(entries)
        _state.update {
            it.copy(
                remoteEntries = entries,
                cachedEntriesUpdatedAt = stamp,
                selectedEntryPaths = emptySet(),
                multiSelectMode = false,
                snackbarMessage = "移動完成：已移動 $movedDocs 份檔案至 $targetFolder"
            )
        }
    }

    fun batchDeleteSelected() = runTask("正在批次刪除選取項目...") {
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        require(selected.isNotEmpty()) { "尚未選取任何項目" }

        val client = authenticatedClient()
        selected.forEachIndexed { idx, entry ->
            _state.update { it.copy(busyMessage = "正在刪除 (${idx + 1}/${selected.size})：${entry.entryName}") }
            client.deleteEntryRecursive(entry, st.remoteEntries)
        }

        val entries = client.listEntries("Document")
        _state.update {
            it.copy(
                remoteEntries = entries,
                selectedEntryPaths = emptySet(),
                snackbarMessage = "已成功刪除 ${selected.size} 個項目"
            )
        }
    }

    fun renameSelectedEntry(newName: String) = runTask("正在重新命名...") {
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        require(selected.size == 1) { "請先選取單一檔案或資料夾進行重新命名" }
        val target = selected.first()
        val client = wakeAndAuthenticateClient()

        val displayNewName = if (target.isFolder) {
            val cleanFolder = newName.trim().replace('/', '_').replace('\\', '_')
            require(cleanFolder.isNotBlank()) { "資料夾名稱不可為空" }
            client.renameFolder(target, cleanFolder, st.remoteEntries)
            cleanFolder
        } else {
            val cleanName = newName.trim().let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }
            require(cleanName.length > 4) { "檔名不可為空" }
            val parentFolder = target.entryPath.substringBeforeLast('/', "Document")
            client.moveDocument(target.entryId, parentFolder, cleanName)
            cleanName
        }

        val entries = client.listEntries("Document")
        val stamp = saveCachedEntries(entries)
        _state.update {
            it.copy(
                remoteEntries = entries,
                cachedEntriesUpdatedAt = stamp,
                selectedEntryPaths = emptySet(),
                multiSelectMode = false,
                cacheStats = computeCacheStats(),
                snackbarMessage = "已重新命名為：$displayNewName"
            )
        }
    }

    fun renameSelectedDocument(newFileName: String) = renameSelectedEntry(newFileName)

    fun batchDownloadSelectedToSaf(treeUri: Uri) = runTask("正在批次下載選取的 PDF 到手機資料夾...") {
        val st = _state.value
        val selected = st.remoteEntries.filter { it.entryPath in st.selectedEntryPaths }
        val docs = buildList {
            for (entry in selected) {
                if (!entry.isFolder) add(entry)
                else addAll(st.remoteEntries.filter { !it.isFolder && it.entryPath.startsWith("${entry.entryPath}/") })
            }
        }.distinctBy { it.entryId }
        require(docs.isNotEmpty()) { "選取項目中沒有可下載的 PDF 檔案" }

        val root = DocumentFile.fromTreeUri(getApplication(), treeUri)
            ?: error("無法存取目標資料夾")
        val client = wakeAndAuthenticateClient()
        var saved = 0
        docs.forEachIndexed { idx, doc ->
            var lastUiMs = 0L
            _state.update { it.copy(busyMessage = "正在下載 (${idx + 1}/${docs.size})：${doc.entryName}") }
            root.findFile(doc.entryName)?.delete()
            val outDoc = root.createFile("application/pdf", doc.entryName)
            if (outDoc != null) {
                getApplication<Application>().contentResolver.openOutputStream(outDoc.uri)?.buffered(64 * 1024)?.use { out ->
                    client.downloadPdfToStream(doc.entryId, out) { copied ->
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs > 350L) {
                            lastUiMs = now
                            val prog = FileFormatters.formatSize(copied)
                            val totalStr = if (doc.fileSize > 0) " / ${FileFormatters.formatSize(doc.fileSize)}" else ""
                            _state.update { it.copy(busyMessage = "下載 (${idx + 1}/${docs.size})：${doc.entryName} ($prog$totalStr)") }
                        }
                    }
                }
                PdfThumbnailCache.cacheThumbnailFromUri(getApplication(), doc.entryPath, outDoc.uri)
                saved++
            }
        }
        _state.update {
            it.copy(
                selectedEntryPaths = emptySet(),
                multiSelectMode = false,
                cacheStats = computeCacheStats(),
                thumbnailVersion = it.thumbnailVersion + 1,
                snackbarMessage = "批次下載完成：已儲存 $saved 份 PDF 到指定資料夾"
            )
        }
    }

    private fun normalizeRemoteFolder(raw: String): String {
        val clean = raw.trim().trim('/').replace('\\', '/')
        return when {
            clean.isBlank() || clean == "Document" -> "Document"
            clean.startsWith("Document/") -> clean
            else -> "Document/$clean"
        }
    }

    private fun appendCopySuffix(fileName: String): String {
        return if (fileName.lowercase().endsWith(".pdf")) {
            fileName.dropLast(4) + "_copy.pdf"
        } else {
            "${fileName}_copy.pdf"
        }
    }

    fun uploadLocalPdf(uri: Uri, asTemplate: Boolean) = runTask(if (asTemplate) "正在上傳為原生筆記範本..." else "正在上傳 PDF 至 Quaderno...") {
        val name = queryFileName(uri)
        val cr = getApplication<Application>().contentResolver
        val client = wakeAndAuthenticateClient()
        if (asTemplate) {
            val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: error("無法讀取檔案")
            val saved = client.uploadTemplate(bytes, name)
            _state.update { it.copy(snackbarMessage = "已上傳為 Quaderno 原生範本：$saved") }
        } else {
            val targetDir = _state.value.currentRemoteFolder
            val remote = client.uploadPdfFromUri(cr, uri, targetDir, name, getApplication<Application>().cacheDir)
            PdfThumbnailCache.cacheThumbnailFromUri(getApplication(), remote, uri)
            val entries = client.listEntries("Document")
            val stamp = saveCachedEntries(entries)
            _state.update {
                it.copy(
                    remoteEntries = entries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    thumbnailVersion = it.thumbnailVersion + 1,
                    snackbarMessage = "上傳成功：$remote"
                )
            }
        }
    }

    fun cancelPendingWakeOpen() {
        pendingWakeJob?.cancel()
        pendingWakeJob = null
        _state.update {
            it.copy(
                pendingWakeOpenEntry = null,
                pendingWakeRemainingSec = 0,
                snackbarMessage = "已取消待喚醒自動開啟"
            )
        }
    }

    /**
     * Wake Quaderno from Sleep mode (WoL Magic Packet + HTTPS wake probes) and open the file.
     * If Quaderno is in deep sleep (Wi-Fi powered off), automatically enters a 90s watch queue
     * so pressing Quaderno's power button (or NFC card) immediately opens this document.
     */
    fun openRemoteDocument(entry: RemoteEntry, page: Int = 1) {
        pendingWakeJob?.cancel()
        pendingWakeJob = null
        _state.update { it.copy(pendingWakeOpenEntry = null, pendingWakeRemainingSec = 0) }

        val addr = settings.deviceAddr.trim()
        if (addr.isBlank() || !settings.isPaired) {
            _state.update { it.copy(snackbarMessage = "請先設定 Quaderno IP 並完成配對") }
            return
        }
        val targetPage = page.coerceAtLeast(1)

        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyMessage = "正在喚醒 Quaderno 並開啟：${entry.entryName}...") }
            var opened = false
            var wokeFromSleep = false
            val mac = settings.deviceMac

            // Phase 1: Active wake burst (handles Sleep mode with "Maintain Wi-Fi during sleep")
            for (attempt in 1..4) {
                if (attempt > 1) wokeFromSleep = true
                if (mac.isNotBlank()) {
                    WakeHelper.sendWakeBurst(mac, addr)
                }
                val reachable = WakeHelper.probeHttpsPort(addr, timeoutMs = 2000)
                if (reachable) {
                    val result = runCatching {
                        val client = QuadernoClient(addr)
                        client.authenticate(settings.clientId, settings.privateKeyPem)
                        // Nudge device status to ensure system exits low-power standby before opening
                        runCatching { client.getStatus() }
                        client.openDocument(entry.entryId, targetPage)
                        if (wokeFromSleep) {
                            delay(900)
                            runCatching { client.openDocument(entry.entryId, targetPage) }
                        }
                    }
                    if (result.isSuccess) {
                        opened = true
                        break
                    }
                }
                if (attempt < 4) {
                    _state.update {
                        it.copy(busyMessage = "Quaderno 休眠中，正在嘗試喚醒 ($attempt/4)...")
                    }
                    delay(1200)
                }
            }

            if (opened) {
                _state.update {
                    it.copy(
                        busy = false,
                        busyMessage = "",
                        snackbarMessage = if (wokeFromSleep) {
                            "已喚醒 Quaderno 並開啟：${entry.entryName}（第 $targetPage 頁）"
                        } else {
                            "已在 Quaderno 螢幕開啟：${entry.entryName}（第 $targetPage 頁）"
                        }
                    )
                }
                return@launch
            }

            // Phase 2: Deep sleep (Wi-Fi radio turned off by hardware) -> 90s Pending Auto-Open Queue
            _state.update {
                it.copy(
                    busy = false,
                    busyMessage = "",
                    deviceStatus = null,
                    pendingWakeOpenEntry = entry,
                    pendingWakeRemainingSec = 90,
                    snackbarMessage = "Quaderno 深度休眠已斷網：請輕按電源鍵，連上 Wi-Fi 後會自動開啟「${entry.entryName}」"
                )
            }

            pendingWakeJob = viewModelScope.launch {
                var remaining = 90
                while (isActive && remaining > 0) {
                    if (mac.isNotBlank()) {
                        WakeHelper.sendWakeBurst(mac, addr)
                    }
                    if (WakeHelper.probeHttpsPort(addr, timeoutMs = 1500)) {
                        val ok = runCatching {
                            val client = QuadernoClient(addr)
                            client.authenticate(settings.clientId, settings.privateKeyPem)
                            client.openDocument(entry.entryId, targetPage)
                            delay(800)
                            runCatching { client.openDocument(entry.entryId, targetPage) }
                        }.isSuccess
                        if (ok) {
                            _state.update {
                                it.copy(
                                    pendingWakeOpenEntry = null,
                                    pendingWakeRemainingSec = 0,
                                    snackbarMessage = "偵測到 Quaderno 已喚醒！已自動開啟：${entry.entryName}"
                                )
                            }
                            return@launch
                        }
                    }
                    delay(2000)
                    remaining = (remaining - 2).coerceAtLeast(0)
                    _state.update { it.copy(pendingWakeRemainingSec = remaining) }
                }
                _state.update {
                    it.copy(
                        pendingWakeOpenEntry = null,
                        pendingWakeRemainingSec = 0,
                        snackbarMessage = "等待喚醒逾時（90 秒）。建議在 Quaderno 開啟「休眠時維持 Wi-Fi 連線」"
                    )
                }
            }
        }
    }

    /** Send WoL burst + probe before authenticating so sleeping Quaderno wakes smoothly. */
    private suspend fun wakeAndAuthenticateClient(): QuadernoClient {
        val addr = settings.deviceAddr.trim()
        require(addr.isNotBlank()) { "請先輸入 Quaderno 的 Wi-Fi IP 位址" }
        require(settings.isPaired) { "尚未配對 Quaderno，請先執行 PIN 配對" }
        val mac = settings.deviceMac
        for (attempt in 1..3) {
            if (mac.isNotBlank()) {
                WakeHelper.sendWakeBurst(mac, addr)
            }
            if (WakeHelper.probeHttpsPort(addr, timeoutMs = 2000)) {
                break
            }
            if (attempt < 3) delay(1000)
        }
        return try {
            val client = QuadernoClient(addr)
            client.authenticate(settings.clientId, settings.privateKeyPem)
            client
        } catch (t: Throwable) {
            _state.update { it.copy(deviceStatus = null) }
            throw t
        }
    }

    fun deleteRemoteEntry(entry: RemoteEntry) = runTask("正在刪除 ${entry.entryName}...") {
        val client = authenticatedClient()
        client.deleteEntryRecursive(entry, _state.value.remoteEntries)
        val entries = client.listEntries("Document")
        _state.update {
            it.copy(
                remoteEntries = entries,
                selectedEntryPaths = it.selectedEntryPaths - entry.entryPath,
                snackbarMessage = "已刪除：${entry.entryName}"
            )
        }
    }

    fun downloadAndShareRemoteEntry(entry: RemoteEntry, onFileReady: (File) -> Unit) = runTask("正在串流下載 ${entry.entryName}...") {
        val client = wakeAndAuthenticateClient()
        val outDir = File(getApplication<Application>().cacheDir, "downloads").apply { mkdirs() }
        val outFile = File(outDir, entry.entryName)
        var lastUiMs = 0L
        client.downloadPdfToFile(entry.entryId, outFile) { copied ->
            val now = System.currentTimeMillis()
            if (now - lastUiMs > 300L) {
                lastUiMs = now
                val prog = FileFormatters.formatSize(copied)
                val totalStr = if (entry.fileSize > 0) " / ${FileFormatters.formatSize(entry.fileSize)}" else ""
                _state.update { it.copy(busyMessage = "正在下載 ${entry.entryName} ($prog$totalStr)...") }
            }
        }
        PdfThumbnailCache.cacheThumbnailFromFile(getApplication(), entry.entryPath, outFile)
        withContext(Dispatchers.Main) { onFileReady(outFile) }
        _state.update {
            it.copy(
                cacheStats = computeCacheStats(),
                thumbnailVersion = it.thumbnailVersion + 1,
                snackbarMessage = "下載完成：${entry.entryName}（${FileFormatters.formatSize(outFile.length())}）"
            )
        }
    }

    fun captureScreenshot() = runTask("正在截取 Quaderno 螢幕畫面...") {
        val client = wakeAndAuthenticateClient()
        val bytes = client.takeScreenshot()
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("無法解碼截圖")
        _state.update { it.copy(screenshotBitmap = bmp, snackbarMessage = "螢幕截圖完成") }
    }

    /** Export current Quaderno screenshot bitmap as PNG to a transient file for opening with external apps (#1). */
    fun exportScreenshotForShare(onFileReady: (File) -> Unit) = runTask("正在準備開啟截圖...") {
        val bmp = _state.value.screenshotBitmap ?: error("尚無可開啟的截圖")
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val dir = File(getApplication<Application>().cacheDir, "converted_share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "Quaderno_Screenshot_$stamp.png")
        withContext(Dispatchers.IO) {
            file.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        withContext(Dispatchers.Main) { onFileReady(file) }
    }

    /** Save current Quaderno screenshot PNG directly into phone Pictures/Quaderno (#1, Fig1.png). */
    fun downloadScreenshotToGallery() = runTask("正在下載截圖至手機相簿...") {
        val bmp = _state.value.screenshotBitmap ?: error("尚無可下載的截圖")
        val app = getApplication<Application>()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val fileName = "Quaderno_Screenshot_$stamp.png"
        val savedLocation = withContext(Dispatchers.IO) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                        "${android.os.Environment.DIRECTORY_PICTURES}/Quaderno"
                    )
                }
                val uri = app.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("無法建立相簿檔案")
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: error("無法寫入相簿檔案")
                "Pictures/Quaderno/$fileName"
            } else {
                val dir = File(
                    app.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES) ?: app.filesDir,
                    "Quaderno"
                ).apply { mkdirs() }
                val outFile = File(dir, fileName)
                outFile.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                outFile.absolutePath
            }
        }
        _state.update { it.copy(snackbarMessage = "截圖已下載至：$savedLocation") }
    }

    // ==================== Tab 2: Cloud Folder Sync ====================

    fun runCloudSync(dryRun: Boolean) = runTask(if (dryRun) "正在預覽同步計畫..." else "正在同步資料夾...") {
        _state.update { it.copy(syncLogs = emptyList()) }
        val report = CloudSyncEngine.runSync(
            context = getApplication(),
            settings = settings,
            dryRun = dryRun
        ) { msg ->
            _state.update { st -> st.copy(syncLogs = st.syncLogs + msg) }
        }
        val summary = if (dryRun) {
            "預覽完成：待上傳 ${report.uploaded.size}、待下載 ${report.downloaded.size}"
        } else {
            "同步完成：上傳 ${report.uploaded.size}、下載 ${report.downloaded.size}、擷取筆記 ${report.extractedNotes.size}"
        }
        // #7: Immediately update Files tab entries after sync so no manual Refresh tap is needed
        if (!dryRun && report.latestRemoteEntries.isNotEmpty()) {
            val stamp = saveCachedEntries(report.latestRemoteEntries)
            _state.update {
                it.copy(
                    remoteEntries = report.latestRemoteEntries,
                    cachedEntriesUpdatedAt = stamp,
                    cacheStats = computeCacheStats(),
                    snackbarMessage = summary
                )
            }
        } else {
            _state.update { it.copy(snackbarMessage = summary) }
        }
    }

    // ==================== Tab 2 Bottom: Live Color Monitor ====================

    fun updateMonitorInterval(intervalMs: Long) {
        val valid = when {
            intervalMs <= 500L -> 500L
            intervalMs >= 2000L -> 2000L
            else -> 1000L
        }
        settings.monitorIntervalMs = valid
        _state.update { it.copy(monitorIntervalMs = valid) }
    }

    fun setMonitorSaveFolderUri(uri: Uri) {
        persistTreePermission(uri)
        val uriStr = uri.toString()
        settings.monitorSaveFolderUri = uriStr
        _state.update {
            it.copy(
                monitorSaveFolderUri = uriStr,
                snackbarMessage = "已設定彩色圖檔儲存資料夾"
            )
        }
    }

    fun startLiveColorMonitor() {
        val addr = settings.deviceAddr.trim()
        if (addr.isBlank() || !settings.isPaired) {
            _state.update { it.copy(snackbarMessage = "請先於「連線」分頁設定 Quaderno IP 並完成配對") }
            return
        }
        _state.update {
            it.copy(
                liveMonitorActive = true,
                liveMonitorPausedByUser = false,
                liveMonitorInForeground = true,
                liveMonitorStatusText = "正在連線 Quaderno 取得彩色實況..."
            )
        }
        syncLiveMonitorPollingState()
    }

    fun stopLiveColorMonitor() {
        liveMonitorJob?.cancel()
        liveMonitorJob = null
        _state.update {
            it.copy(
                liveMonitorActive = false,
                liveMonitorPausedByUser = false,
                liveMonitorStatusText = ""
            )
        }
    }

    fun toggleLiveMonitorPause() {
        val nextPaused = !_state.value.liveMonitorPausedByUser
        _state.update {
            it.copy(
                liveMonitorPausedByUser = nextPaused,
                liveMonitorStatusText = if (nextPaused) "已暫停抓圖（不消耗 Quaderno 電量）" else "正在恢復實況更新..."
            )
        }
        syncLiveMonitorPollingState()
    }

    /** (7) Auto power-saving: pauses all network polling while app is backgrounded or screen is locked. */
    fun setLiveMonitorForeground(inForeground: Boolean) {
        if (_state.value.liveMonitorInForeground == inForeground) return
        _state.update {
            it.copy(
                liveMonitorInForeground = inForeground,
                liveMonitorStatusText = if (!inForeground) "背景省電暫停中" else it.liveMonitorStatusText
            )
        }
        syncLiveMonitorPollingState()
    }

    private fun syncLiveMonitorPollingState() {
        val st = _state.value
        val shouldPoll = st.liveMonitorActive && !st.liveMonitorPausedByUser && st.liveMonitorInForeground
        if (!shouldPoll) {
            liveMonitorJob?.cancel()
            liveMonitorJob = null
            return
        }
        if (liveMonitorJob?.isActive == true) return

        liveMonitorJob = viewModelScope.launch(Dispatchers.IO) {
            var client: QuadernoClient? = null
            val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
            while (isActive) {
                val frameStart = System.currentTimeMillis()
                try {
                    if (client == null) {
                        val addr = settings.deviceAddr.trim()
                        val c = QuadernoClient(addr)
                        c.authenticate(settings.clientId, settings.privateKeyPem)
                        client = c
                    }
                    val rawBytes = client.takeScreenshot()
                    val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                    if (bmp != null) {
                        val nowStr = LocalDateTime.now().format(timeFmt)
                        _state.update {
                            it.copy(
                                liveMonitorBitmap = bmp,
                                liveMonitorStatusText = "最後更新 $nowStr"
                            )
                        }
                    }
                } catch (t: Throwable) {
                    // Force fresh re-authentication on next retry after connection drop / sleep
                    client = null
                    _state.update {
                        it.copy(liveMonitorStatusText = "連線中斷，等待重新連線...")
                    }
                    delay(1800L)
                    continue
                }
                val intervalMs = _state.value.monitorIntervalMs.coerceIn(500L, 2000L)
                val elapsed = System.currentTimeMillis() - frameStart
                val waitMs = (intervalMs - elapsed).coerceAtLeast(150L)
                delay(waitMs)
            }
        }
    }

    /** (6) Save current color live-monitor frame (rotated to match user's view) into user's chosen SAF folder. */
    fun saveLiveMonitorFrame(
        rotationDegrees: Int,
        folderUriOverride: Uri? = null,
        onResult: (String) -> Unit
    ) {
        val bmp = _state.value.liveMonitorBitmap
        if (bmp == null) {
            onResult("尚未取得畫面，無法儲存")
            return
        }
        val targetTreeUri = folderUriOverride ?: _state.value.monitorSaveFolderUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (targetTreeUri == null) {
            onResult("請先選擇儲存資料夾")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val resultMsg = runCatching {
                val app = getApplication<Application>()
                val rootDir = DocumentFile.fromTreeUri(app, targetTreeUri)
                    ?: error("無法存取指定的資料夾，請重新選擇")
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                val fileName = "Quaderno_Color_$stamp.png"
                val outDoc = rootDir.createFile("image/png", fileName)
                    ?: error("無法在該資料夾建立圖檔")

                val normalizedRot = ((rotationDegrees % 360) + 360) % 360
                val toSave: Bitmap = if (normalizedRot != 0) {
                    val m = Matrix().apply { postRotate(normalizedRot.toFloat()) }
                    Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                } else {
                    bmp
                }
                try {
                    app.contentResolver.openOutputStream(outDoc.uri)?.use { out ->
                        toSave.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: error("無法寫入圖檔串流")
                } finally {
                    if (toSave !== bmp) runCatching { toSave.recycle() }
                }
                val folderName = rootDir.name ?: Uri.decode(targetTreeUri.toString()).substringAfterLast(':')
                "已儲存彩色圖檔：$folderName/$fileName"
            }.getOrElse { err ->
                "儲存失敗：${err.message ?: err.javaClass.simpleName}"
            }
            withContext(Dispatchers.Main) {
                onResult(resultMsg)
            }
        }
    }

    override fun onCleared() {
        liveMonitorJob?.cancel()
        pendingWakeJob?.cancel()
        super.onCleared()
    }

    // ==================== Tab 3: Web & EPUB Converter ====================

    fun convertWebUrl(
        activity: android.app.Activity? = null,
        onFileReady: (File) -> Unit = {}
    ) = runTask("正在載入網頁並轉換為 A4 PDF...") {
        val raw = _state.value.webUrlInput.trim()
        require(raw.isNotBlank()) { "請輸入網址" }
        if (_state.value.converterAutoUpload) {
            require(_state.value.converterRemoteDir.isNotBlank()) { "開啟推送到 Quaderno 時，請先指定目標資料夾" }
        }
        val url = if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            raw
        } else {
            "https://$raw"
        }
        val converted = WebToPdfConverter.convert(
            url = url,
            fontSizePt = _state.value.converterFontSizePt,
            activity = activity,
            context = getApplication()
        )
        val (finalBytes, compressNote) = maybeCompressPdf(converted.pdfBytes)
        val file = saveTransientShareFile(converted.suggestedFileName, finalBytes)
        var msg = "網頁轉檔完成：${converted.suggestedFileName}$compressNote"
        var updatedEntries: List<RemoteEntry>? = null
        var updatedStamp: String? = null
        if (_state.value.converterAutoUpload && settings.isPaired && settings.deviceAddr.isNotBlank()) {
            _state.update { it.copy(busyMessage = "正在透過 Wi-Fi 推送到 Quaderno...") }
            val client = wakeAndAuthenticateClient()
            val remote = client.uploadPdf(finalBytes, _state.value.converterRemoteDir, converted.suggestedFileName)
            PdfThumbnailCache.cacheThumbnailFromFile(getApplication(), remote, file)
            val entries = runCatching { client.listEntries("Document") }.getOrNull()
            if (entries != null) {
                updatedEntries = entries
                updatedStamp = saveCachedEntries(entries)
            }
            msg = "轉檔並推送成功：$remote$compressNote"
        }
        withContext(Dispatchers.Main) { onFileReady(file) }
        _state.update {
            it.copy(
                remoteEntries = updatedEntries ?: it.remoteEntries,
                cachedEntriesUpdatedAt = updatedStamp ?: it.cachedEntriesUpdatedAt,
                thumbnailVersion = if (updatedEntries != null) it.thumbnailVersion + 1 else it.thumbnailVersion,
                lastGeneratedFile = null,
                cacheStats = computeCacheStats(),
                snackbarMessage = msg
            )
        }
    }

    fun convertEpub(uri: Uri, onFileReady: (File) -> Unit = {}) = runTask("正在解析 EPUB 並排版為 A4 PDF...") {
        if (_state.value.converterAutoUpload) {
            require(_state.value.converterRemoteDir.isNotBlank()) { "開啟推送到 Quaderno 時，請先指定目標資料夾" }
        }
        val name = queryFileName(uri)
        val converted = getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
            EpubToPdfConverter.convert(stream, fallbackName = name, fontSizePt = _state.value.converterFontSizePt)
        } ?: error("無法讀取 EPUB 檔案")
        val (finalBytes, compressNote) = maybeCompressPdf(converted.pdfBytes)
        val file = saveTransientShareFile(converted.suggestedFileName, finalBytes)
        var msg = "EPUB 轉檔完成：${converted.suggestedFileName}$compressNote"
        var updatedEntries: List<RemoteEntry>? = null
        var updatedStamp: String? = null
        if (_state.value.converterAutoUpload && settings.isPaired && settings.deviceAddr.isNotBlank()) {
            _state.update { it.copy(busyMessage = "正在透過 Wi-Fi 推送到 Quaderno...") }
            val client = wakeAndAuthenticateClient()
            val remote = client.uploadPdf(finalBytes, _state.value.converterRemoteDir, converted.suggestedFileName)
            PdfThumbnailCache.cacheThumbnailFromFile(getApplication(), remote, file)
            val entries = runCatching { client.listEntries("Document") }.getOrNull()
            if (entries != null) {
                updatedEntries = entries
                updatedStamp = saveCachedEntries(entries)
            }
            msg = "EPUB 轉檔並推送成功：$remote$compressNote"
        }
        withContext(Dispatchers.Main) { onFileReady(file) }
        _state.update {
            it.copy(
                remoteEntries = updatedEntries ?: it.remoteEntries,
                cachedEntriesUpdatedAt = updatedStamp ?: it.cachedEntriesUpdatedAt,
                thumbnailVersion = if (updatedEntries != null) it.thumbnailVersion + 1 else it.thumbnailVersion,
                lastGeneratedFile = null,
                cacheStats = computeCacheStats(),
                snackbarMessage = msg
            )
        }
    }

    private suspend fun maybeCompressPdf(rawBytes: ByteArray): Pair<ByteArray, String> {
        if (!_state.value.pdfCompressEnabled) return rawBytes to ""
        val mode = PdfCompressionMode.fromKey(_state.value.pdfCompressMode)
        val modeLabel = if (mode == PdfCompressionMode.GRAYSCALE) "灰階" else "彩色"
        _state.update { it.copy(busyMessage = "正在進行 PDF 圖片${modeLabel}壓縮...") }
        val result = withContext(Dispatchers.IO) {
            PdfCompressor.compress(rawBytes, mode)
        }
        val note = if (result.wasReduced) {
            "（${modeLabel}壓縮：${FileFormatters.formatSize(result.originalSize.toLong())} → ${FileFormatters.formatSize(result.compressedSize.toLong())}）"
        } else {
            ""
        }
        return result.pdfBytes to note
    }

    /** Writes a single transient share file, clearing previous converted files so cache does not accumulate. */
    private fun saveTransientShareFile(fileName: String, bytes: ByteArray): File {
        val dir = File(getApplication<Application>().cacheDir, "converted_share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, fileName)
        out.writeBytes(bytes)
        return out
    }

    // ==================== Tab 4: Handwritten Notes Extractor ====================

    fun extractSinglePdf(uri: Uri) = runTask("正在解析 PDF 手寫筆跡與螢光筆標註...") {
        val name = queryFileName(uri)
        val res = getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
            NotesExtractor.extractFromStream(stream, name)
        }
        if (res == null) {
            _state.update {
                it.copy(
                    notesPreviewMarkdown = "",
                    notesLogs = it.notesLogs + "[$name] 未偵測到手寫筆跡或螢光筆標註",
                    snackbarMessage = "此 PDF 中沒有手寫筆跡或螢光筆標註"
                )
            }
            return@runTask
        }
        var extraMsg = ""
        val outUriStr = _state.value.notesOutputUri
        if (outUriStr.isNotBlank()) {
            val mdName = NotesExtractor.saveResultToSafTree(getApplication(), Uri.parse(outUriStr), res)
            extraMsg = "，已儲存至 $mdName（附 ${res.assets.size} 張 PNG）"
        } else {
            saveToCache("${name.removeSuffix(".pdf")}_notes.md", res.markdownContent.toByteArray())
            extraMsg = "（未設定輸出資料夾，已暫存並顯示預覽）"
        }
        _state.update {
            it.copy(
                notesPreviewMarkdown = res.markdownContent,
                notesLogs = it.notesLogs + "[$name] 擷取 ${res.annotatedPages} 頁（重點 ${res.highlightCount}、筆跡 ${res.inkCount}）$extraMsg",
                cacheStats = computeCacheStats(),
                snackbarMessage = "筆記擷取成功（${res.annotatedPages} 頁）$extraMsg"
            )
        }
    }

    fun extractAllFromSyncFolder() = runTask("正在批次掃描同步資料夾中的所有 PDF...") {
        val syncStr = _state.value.syncFolderUri
        val notesStr = _state.value.notesOutputUri
        require(syncStr.isNotBlank()) { "請先在「同步」分頁選擇同步資料夾" }
        require(notesStr.isNotBlank()) { "請先選擇「筆記輸出資料夾」（如 Obsidian 資料夾）" }

        val root = DocumentFile.fromTreeUri(getApplication(), Uri.parse(syncStr))
            ?: error("無法讀取同步資料夾")
        val notesUri = Uri.parse(notesStr)
        val pdfs = mutableListOf<DocumentFile>()
        fun collect(dir: DocumentFile) {
            for (c in dir.listFiles()) {
                val n = c.name ?: continue
                if (n.startsWith(".")) continue
                if (c.isDirectory) collect(c) else if (n.lowercase().endsWith(".pdf")) pdfs.add(c)
            }
        }
        collect(root)

        var exportedCount = 0
        val newLogs = mutableListOf<String>()
        var lastMd = _state.value.notesPreviewMarkdown
        for (doc in pdfs) {
            val name = doc.name ?: continue
            _state.update { it.copy(busyMessage = "正在分析 $name ...") }
            val res = getApplication<Application>().contentResolver.openInputStream(doc.uri)?.use { stream ->
                NotesExtractor.extractFromStream(stream, name)
            }
            if (res != null) {
                val mdName = NotesExtractor.saveResultToSafTree(getApplication(), notesUri, res)
                exportedCount++
                lastMd = res.markdownContent
                newLogs.add("✓ $name -> $mdName（${res.annotatedPages} 頁）")
            }
        }
        _state.update {
            it.copy(
                notesPreviewMarkdown = lastMd,
                notesLogs = newLogs + it.notesLogs,
                snackbarMessage = "批次掃描 ${pdfs.size} 份 PDF，共匯出 $exportedCount 份手寫筆記"
            )
        }
    }

    // ==================== Tab 5: Hyperlinked Notebook Generator ====================

    fun generateHyperlinkedNotebook(
        uploadAfter: Boolean,
        onFileReady: (File) -> Unit = {}
    ) = runTask("正在產生超連結 A4 數位筆記本（含月/週曆與分頁超連結）...") {
        val st = _state.value
        val nb = HyperlinkedNotebookGenerator.generate(
            year = st.notebookYear,
            title = st.notebookTitle.ifBlank { "QUADERNO A4 數位筆記本" },
            sections = st.notebookSections
        )
        var msg = "產生完成！共 ${nb.pageCount} 頁、${nb.linkCount} 個超連結"
        var updatedEntries: List<RemoteEntry>? = null
        var updatedStamp: String? = null
        if (uploadAfter) {
            _state.update { it.copy(busyMessage = "正在上傳筆記本至 Quaderno...") }
            val client = wakeAndAuthenticateClient()
            val remote = client.uploadPdf(nb.pdfBytes, "Document/Templates", nb.fileName)
            val entries = runCatching { client.listEntries("Document") }.getOrNull()
            if (entries != null) {
                updatedEntries = entries
                updatedStamp = saveCachedEntries(entries)
            }
            msg = "產生並上傳成功（${nb.pageCount} 頁、${nb.linkCount} 連結）→ $remote"
        } else {
            val file = saveTransientShareFile(nb.fileName, nb.pdfBytes)
            withContext(Dispatchers.Main) { onFileReady(file) }
        }
        _state.update {
            it.copy(
                remoteEntries = updatedEntries ?: it.remoteEntries,
                cachedEntriesUpdatedAt = updatedStamp ?: it.cachedEntriesUpdatedAt,
                thumbnailVersion = if (updatedEntries != null) it.thumbnailVersion + 1 else it.thumbnailVersion,
                lastNotebookFile = null,
                cacheStats = computeCacheStats(),
                snackbarMessage = msg
            )
        }
    }

    // ==================== Utilities ====================

    fun buildShareIntent(file: File, mime: String = "application/pdf"): Intent {
        val ctx = getApplication<Application>()
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildViewIntent(file: File, mime: String = "image/png"): Intent {
        val ctx = getApplication<Application>()
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private suspend fun authenticatedClient(): QuadernoClient {
        val addr = settings.deviceAddr.trim()
        require(addr.isNotBlank()) { "請先輸入 Quaderno 的 Wi-Fi IP 位址" }
        require(settings.isPaired) { "尚未配對 Quaderno，請先執行 PIN 配對" }
        return try {
            val client = QuadernoClient(addr)
            client.authenticate(settings.clientId, settings.privateKeyPem)
            client
        } catch (t: Throwable) {
            _state.update { it.copy(deviceStatus = null) }
            throw t
        }
    }

    private fun saveToCache(fileName: String, bytes: ByteArray): File {
        val out = File(getApplication<Application>().cacheDir, fileName)
        out.writeBytes(bytes)
        return out
    }

    private fun persistTreePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags)
        }
    }

    private fun queryFileName(uri: Uri): String {
        val cr = getApplication<Application>().contentResolver
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
    }

    private fun runTask(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyMessage = message) }
            try {
                block()
            } catch (notFound: UrlNotFoundException) {
                _state.update {
                    it.copy(snackbarMessage = notFound.message ?: "找不到此網址，已取消轉檔")
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(snackbarMessage = "發生錯誤：${t.message ?: t.javaClass.simpleName}")
                }
            } finally {
                _state.update { it.copy(busy = false, busyMessage = "") }
            }
        }
    }
}
