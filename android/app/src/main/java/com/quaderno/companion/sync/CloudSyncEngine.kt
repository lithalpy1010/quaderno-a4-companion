package com.quaderno.companion.sync

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.quaderno.companion.data.SettingsStore
import com.quaderno.companion.notes.NotesExtractor
import com.quaderno.companion.protocol.QuadernoClient
import com.quaderno.companion.protocol.RemoteEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class SyncReport(
    val uploaded: List<String>,
    val downloaded: List<String>,
    val extractedNotes: List<String>,
    val logs: List<String>,
    val dryRun: Boolean,
    val latestRemoteEntries: List<RemoteEntry> = emptyList()
)

/**
 * Bidirectional PDF synchronization between an Android SAF folder (e.g. OneDrive / Syncthing / Obsidian)
 * and Quaderno Gen 2 over Wi-Fi, with automatic backup before overwrite and optional notes extraction.
 */
object CloudSyncEngine {
    private const val TOLERANCE_MS = 3500L

    suspend fun runSync(
        context: Context,
        settings: SettingsStore,
        dryRun: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): SyncReport = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        fun log(msg: String) {
            logs.add(msg)
            onProgress(msg)
        }

        val addr = settings.deviceAddr
        require(addr.isNotBlank()) { "請先在「連線」分頁設定 Quaderno IP 位址" }
        require(settings.isPaired) { "尚未配對 Quaderno，請先完成 PIN 配對" }
        val syncUriStr = settings.syncFolderUri
        require(syncUriStr.isNotBlank()) { "請先在「同步」分頁選擇手機同步資料夾" }

        val localRoot = DocumentFile.fromTreeUri(context, Uri.parse(syncUriStr))
            ?: throw IllegalStateException("無法存取同步資料夾，請重新授權")

        val remoteRoot = settings.remoteSyncDir.trim('/').ifBlank { "Document" }
        val direction = settings.syncDirection.lowercase()

        log("連線至 Quaderno ($addr)...")
        val client = QuadernoClient(addr)
        client.authenticate(settings.clientId, settings.privateKeyPem)
        client.syncClock()
        if (remoteRoot != "Document") {
            client.ensureFolder(remoteRoot)
        }

        log("掃描 Quaderno 遠端檔案 ($remoteRoot)...")
        val remoteEntries = client.listEntries(remoteRoot)
        val prefix = "$remoteRoot/"
        val remoteMap = LinkedHashMap<String, RemoteEntry>()
        for (entry in remoteEntries) {
            if (entry.isFolder) continue
            if (!entry.entryPath.startsWith(prefix)) continue
            val rel = entry.entryPath.removePrefix(prefix)
            if (!rel.lowercase().endsWith(".pdf")) continue
            remoteMap[rel] = entry
        }

        log("掃描本機資料夾...")
        val localMap = LinkedHashMap<String, DocumentFile>()
        scanLocalPdfs(localRoot, "", localMap)

        val toUpload = mutableListOf<String>()
        val toDownload = mutableListOf<String>()
        val allPaths = (localMap.keys + remoteMap.keys).sorted()

        for (rel in allPaths) {
            val lDoc = localMap[rel]
            val rDoc = remoteMap[rel]
            when {
                lDoc != null && rDoc == null -> {
                    if (direction == "both" || direction == "upload") toUpload.add(rel)
                }
                lDoc == null && rDoc != null -> {
                    if (direction == "both" || direction == "download") toDownload.add(rel)
                }
                lDoc != null && rDoc != null -> {
                    val lTime = lDoc.lastModified()
                    val rTime = rDoc.modifiedEpochMs
                    if (rTime > lTime + TOLERANCE_MS && (direction == "both" || direction == "download")) {
                        toDownload.add(rel)
                    } else if (lTime > rTime + TOLERANCE_MS && (direction == "both" || direction == "upload")) {
                        toUpload.add(rel)
                    }
                }
            }
        }

        log("同步計畫（$direction）：上傳 ${toUpload.size} 份、下載 ${toDownload.size} 份")
        if (dryRun) {
            toUpload.forEach { log("  [預覽 上傳 ↑] $it") }
            toDownload.forEach { log("  [預覽 下載 ↓] $it") }
            return@withContext SyncReport(toUpload, toDownload, emptyList(), logs, dryRun = true)
        }

        val uploaded = mutableListOf<String>()
        val downloaded = mutableListOf<String>()
        val extracted = mutableListOf<String>()
        val notesUri = settings.notesOutputUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

        // Download newer files from Quaderno (streaming directly to SAF without heap ByteArray OOM)
        for (rel in toDownload) {
            val rEntry = remoteMap[rel] ?: continue
            log("下載 ↓ $rel")
            val existing = localMap[rel]
            if (existing != null && settings.backupBeforeOverwrite) {
                backupLocalFile(context, localRoot, existing, rel)
                log("  已自動備份舊檔至 .quaderno_backup")
            }
            val savedDoc = createLocalPdfTarget(localRoot, rel)
            context.contentResolver.openOutputStream(savedDoc.uri)?.buffered(64 * 1024)?.use { out ->
                client.downloadPdfToStream(rEntry.entryId, out)
            } ?: throw IllegalStateException("無法寫入檔案：$rel")
            downloaded.add(rel)

            if (settings.autoExtractOnSync && notesUri != null) {
                val res = runCatching {
                    context.contentResolver.openInputStream(savedDoc.uri)?.use { stream ->
                        NotesExtractor.extractFromStream(stream, rel.substringAfterLast('/'))
                    }
                }.getOrNull()
                if (res != null) {
                    val mdName = NotesExtractor.saveResultToSafTree(context, notesUri, res)
                    extracted.add(mdName)
                    log("  自動擷取筆記：$mdName（${res.annotatedPages} 頁）")
                }
            }
        }

        // Upload newer files to Quaderno (streaming directly from SAF URI without heap ByteArray OOM)
        for (rel in toUpload) {
            val lDoc = localMap[rel] ?: continue
            log("上傳 ↑ $rel")
            val subDir = rel.substringBeforeLast('/', "")
            val remoteDir = if (subDir.isBlank()) remoteRoot else "$remoteRoot/$subDir"
            val fileName = rel.substringAfterLast('/')
            client.uploadPdfFromUri(context.contentResolver, lDoc.uri, remoteDir, fileName, context.cacheDir)
            uploaded.add(rel)
        }

        val latestEntries = runCatching { client.listEntries("Document") }.getOrDefault(emptyList())
        log("同步完成！（上傳 ${uploaded.size}、下載 ${downloaded.size}、擷取筆記 ${extracted.size}）")
        SyncReport(uploaded, downloaded, extracted, logs, dryRun = false, latestRemoteEntries = latestEntries)
    }

    private fun scanLocalPdfs(dir: DocumentFile, prefix: String, out: MutableMap<String, DocumentFile>) {
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue // Skip .quaderno_backup, .obsidian, etc.
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                scanLocalPdfs(child, rel, out)
            } else if (child.isFile && name.lowercase().endsWith(".pdf")) {
                out[rel] = child
            }
        }
    }

    private fun createLocalPdfTarget(root: DocumentFile, relPath: String): DocumentFile {
        val parts = relPath.split('/')
        var dir = root
        for (i in 0 until parts.size - 1) {
            dir = dir.findFile(parts[i]) ?: dir.createDirectory(parts[i])
                ?: throw IllegalStateException("無法建立資料夾：${parts[i]}")
        }
        val fileName = parts.last()
        dir.findFile(fileName)?.delete()
        return dir.createFile("application/pdf", fileName)
            ?: throw IllegalStateException("無法寫入檔案：$relPath")
    }

    private fun backupLocalFile(context: Context, root: DocumentFile, existing: DocumentFile, relPath: String) {
        runCatching {
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
            val bkpRoot = root.findFile(".quaderno_backup") ?: root.createDirectory(".quaderno_backup") ?: return
            val safeName = "${stamp}_${relPath.replace('/', '_')}"
            val dst = bkpRoot.createFile("application/pdf", safeName) ?: return
            context.contentResolver.openInputStream(existing.uri)?.use { input ->
                context.contentResolver.openOutputStream(dst.uri)?.use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
        }
    }
}
