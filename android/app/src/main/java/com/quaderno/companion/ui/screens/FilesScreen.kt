package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quaderno.companion.protocol.MultilingualSearch
import com.quaderno.companion.protocol.RemoteEntry
import com.quaderno.companion.ui.FileFormatters
import com.quaderno.companion.ui.PdfThumbnailCache
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState

private enum class FileTransferAction { COPY, MOVE }

private data class PendingConflictConfirm(
    val action: FileTransferAction,
    val targetFolder: String,
    val conflictingNames: List<String>
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(state: UiState, vm: QuadernoViewModel) {
    val context = LocalContext.current

    var pendingUploadFileUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var transferAction by remember { mutableStateOf<FileTransferAction?>(null) }
    var pendingConflict by remember { mutableStateOf<PendingConflictConfirm?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showMultiFolderUploadDialog by remember { mutableStateOf(false) }
    var showPropertiesDialog by remember { mutableStateOf(false) }
    var quickActionEntry by remember { mutableStateOf<RemoteEntry?>(null) }
    var searchBarExpanded by remember { mutableStateOf(state.fileSearchQuery.isNotBlank()) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    // Multi-file picker -> opens target folder chooser dialog (#10)
    val multiFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            pendingUploadFileUris = uris
        }
    }
    // Single template PDF upload picker
    val templatePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.uploadLocalPdf(it, asTemplate = true) }
    }
    // Batch download destination SAF folder picker
    val batchDownloadDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.batchDownloadSelectedToSaf(it) }
    }

    val existingFolders = remember(state.remoteEntries) {
        (listOf("Document") + state.remoteEntries.filter { it.isFolder }.map { it.entryPath })
            .distinct()
            .sorted()
    }

    // 0. Incoming Share from external File Manager app
    state.pendingIncomingShare?.let { incoming ->
        var targetFolder by remember(incoming) { mutableStateOf(state.currentRemoteFolder) }
        var autoConvert by remember(incoming) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { vm.dismissPendingIncomingShare() },
            title = { Text(AppI18n.translateDynamic("上傳 ${incoming.uris.size} 個項目")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = targetFolder,
                        onValueChange = { targetFolder = it },
                        label = { Text(t("目標資料夾路徑")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingFolders.take(12).forEach { folder ->
                            GreenSelectableChip(
                                selected = targetFolder == folder,
                                onClick = { targetFolder = folder },
                                label = if (folder == "Document") t("根目錄") else folder.removePrefix("Document/")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(t("EPUB / TXT 自動轉成 A4 PDF"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        AppSwitch(checked = autoConvert, onCheckedChange = { autoConvert = it })
                    }
                    HorizontalDivider()
                    incoming.displayNames.take(5).forEach { name ->
                        Text("• $name", style = MaterialTheme.typography.bodySmall)
                    }
                    if (incoming.displayNames.size > 5) {
                        Text(AppI18n.translateDynamic("... 共 ${incoming.displayNames.size} 個項目"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.confirmUploadIncomingShare(targetFolder, autoConvert) },
                    enabled = state.isPaired && !state.busy
                ) { Text(t("開始上傳")) }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissPendingIncomingShare() }) { Text(t("取消")) }
            }
        )
    }

    // 1. Upload Files Target Folder Chooser (#10, identical style to Copy/Move)
    if (pendingUploadFileUris.isNotEmpty()) {
        var targetFolder by remember(pendingUploadFileUris) { mutableStateOf(state.currentRemoteFolder) }
        AlertDialog(
            onDismissRequest = { pendingUploadFileUris = emptyList() },
            title = { Text(AppI18n.translateDynamic("上傳 ${pendingUploadFileUris.size} 個檔案")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = targetFolder,
                        onValueChange = { targetFolder = it },
                        label = { Text(t("目標資料夾路徑")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingFolders.take(12).forEach { folder ->
                            GreenSelectableChip(
                                selected = targetFolder == folder,
                                onClick = { targetFolder = folder },
                                label = if (folder == "Document") t("根目錄") else folder.removePrefix("Document/")
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val uris = pendingUploadFileUris
                        val dest = targetFolder
                        pendingUploadFileUris = emptyList()
                        vm.uploadMultipleLocalFiles(uris, targetFolder = dest, autoConvertNonPdf = true)
                    },
                    enabled = targetFolder.isNotBlank() && !state.busy
                ) { Text(t("開始上傳")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingUploadFileUris = emptyList() }) { Text(t("取消")) }
            }
        )
    }

    // 2. Quick Action Dialog when tapping a PDF row in normal browsing mode (#1 Fig1.jpg: green-bg/white-text selected/default)
    quickActionEntry?.let { entry ->
        var selectedQuickAction by remember(entry.entryId) { mutableStateOf("open") }
        AlertDialog(
            onDismissRequest = { quickActionEntry = null },
            title = { Text(entry.entryName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${FileFormatters.formatSize(entry.fileSize)} · ${FileFormatters.formatDate(entry.modifiedDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    GreenSelectableButton(
                        selected = selectedQuickAction == "open",
                        onClick = {
                            selectedQuickAction = "open"
                            quickActionEntry = null
                            vm.openRemoteDocument(entry)
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(t("在 Quaderno 遠端開啟"))
                    }
                    GreenSelectableButton(
                        selected = selectedQuickAction == "share",
                        onClick = {
                            selectedQuickAction = "share"
                            quickActionEntry = null
                            vm.downloadAndShareRemoteEntry(entry) { file ->
                                context.startActivity(Intent.createChooser(vm.buildShareIntent(file), t("開啟或分享 PDF")))
                            }
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(t("下載並分享／檢視"))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { quickActionEntry = null }) { Text(t("關閉")) }
            }
        )
    }

    // 3. Copy / Move Target Folder Dialog (#6 Fig3.jpg: green-bg/white-text selected/default directory)
    transferAction?.let { action ->
        var targetFolder by remember(action) { mutableStateOf(state.currentRemoteFolder) }
        val actionLabel = if (action == FileTransferAction.COPY) t("複製") else t("移動")
        AlertDialog(
            onDismissRequest = { transferAction = null },
            title = { Text(AppI18n.translateDynamic("$actionLabel ${state.selectedEntryPaths.size} 個項目")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = targetFolder,
                        onValueChange = { targetFolder = it },
                        label = { Text(t("目標資料夾路徑")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingFolders.take(12).forEach { folder ->
                            GreenSelectableChip(
                                selected = targetFolder == folder,
                                onClick = { targetFolder = folder },
                                label = if (folder == "Document") t("根目錄") else folder.removePrefix("Document/")
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val dest = targetFolder
                        transferAction = null
                        val conflicts = vm.findTransferConflicts(dest, isCopy = (action == FileTransferAction.COPY))
                        if (conflicts.isNotEmpty()) {
                            pendingConflict = PendingConflictConfirm(action, dest, conflicts)
                        } else {
                            if (action == FileTransferAction.COPY) {
                                vm.batchCopySelected(dest, overwriteExisting = false)
                            } else {
                                vm.batchMoveSelected(dest, overwriteExisting = false)
                            }
                        }
                    },
                    enabled = targetFolder.isNotBlank() && !state.busy
                ) { Text(AppI18n.translateDynamic("開始$actionLabel")) }
            },
            dismissButton = {
                TextButton(onClick = { transferAction = null }) { Text(t("取消")) }
            }
        )
    }

    // 3b. Overwrite Warning Dialog before executing Copy/Move when filename collisions exist (#7)
    pendingConflict?.let { conflict ->
        val actionLabel = if (conflict.action == FileTransferAction.COPY) t("複製") else t("移動")
        AlertDialog(
            onDismissRequest = { pendingConflict = null },
            title = { Text(t("檔案覆寫提醒")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t("目標資料夾已存在以下同名檔案："), style = MaterialTheme.typography.bodyMedium)
                    conflict.conflictingNames.take(6).forEach { name ->
                        Text("• $name", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    }
                    if (conflict.conflictingNames.size > 6) {
                        Text(AppI18n.translateDynamic("... 共 ${conflict.conflictingNames.size} 個同名檔案"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { pendingConflict = null }) { Text(t("取消")) }
                    OutlinedButton(
                        onClick = {
                            val c = conflict
                            pendingConflict = null
                            if (c.action == FileTransferAction.COPY) {
                                vm.batchCopySelected(c.targetFolder, overwriteExisting = false)
                            } else {
                                vm.batchMoveSelected(c.targetFolder, overwriteExisting = false)
                            }
                        }
                    ) { Text(t("保留雙方")) }
                    Button(
                        onClick = {
                            val c = conflict
                            pendingConflict = null
                            if (c.action == FileTransferAction.COPY) {
                                vm.batchCopySelected(c.targetFolder, overwriteExisting = true)
                            } else {
                                vm.batchMoveSelected(c.targetFolder, overwriteExisting = true)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) { Text(AppI18n.translateDynamic("覆寫$actionLabel")) }
                }
            },
            dismissButton = {}
        )
    }

    // 4. Delete Confirmation Dialog
    if (showDeleteConfirm) {
        val selectedItems = state.remoteEntries.filter { it.entryPath in state.selectedEntryPaths }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(AppI18n.translateDynamic("確認刪除 ${selectedItems.size} 個項目？")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    selectedItems.take(8).forEach { item ->
                        Text(
                            text = AppI18n.translateDynamic("• ${if (item.isFolder) "[資料夾] " else ""}${item.entryName}"),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (selectedItems.size > 8) {
                        Text(AppI18n.translateDynamic("... 共 ${selectedItems.size} 個項目"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        vm.batchDeleteSelected()
                        vm.setMultiSelectMode(false)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text(t("確認刪除")) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(t("取消")) }
            }
        )
    }

    // 5. Create New Folder Dialog
    if (showNewFolderDialog) {
        var newFolderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(t("新增資料夾")) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text(t("資料夾名稱")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = newFolderName
                        showNewFolderDialog = false
                        vm.createRemoteFolder(name)
                    },
                    enabled = newFolderName.isNotBlank() && !state.busy
                ) { Text(t("建立")) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text(t("取消")) }
            }
        )
    }

    // 6. Rename Single Selected File or Folder Dialog
    if (showRenameDialog) {
        val singleEntry = state.remoteEntries.firstOrNull { it.entryPath in state.selectedEntryPaths }
        var renameInput by remember(singleEntry) { mutableStateOf(singleEntry?.entryName ?: "") }
        val isFolder = singleEntry?.isFolder == true
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(if (isFolder) t("重新命名資料夾") else t("重新命名檔案")) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text(if (isFolder) t("新資料夾名稱") else t("新檔名 (.pdf)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val n = renameInput
                        showRenameDialog = false
                        vm.renameSelectedEntry(n)
                    },
                    enabled = renameInput.isNotBlank() && !state.busy
                ) { Text(t("確定")) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text(t("取消")) }
            }
        )
    }

    // 7. Multi-Select Folder Upload Dialog (#11)
    if (showMultiFolderUploadDialog) {
        MultiFolderPickerDialog(
            savedRootTreeUri = state.lastUploadRootTreeUri,
            targetRemoteFolder = state.currentRemoteFolder,
            busy = state.busy,
            onRootTreeSelected = { uri -> vm.setLastUploadRootTreeUri(uri) },
            onDismiss = { showMultiFolderUploadDialog = false },
            onConfirmUpload = { folders, autoConvert ->
                showMultiFolderUploadDialog = false
                vm.uploadMultipleLocalFolders(folders, autoConvertNonPdf = autoConvert)
            }
        )
    }

    // 8. Properties Dialog
    if (showPropertiesDialog) {
        val selectedItems = state.remoteEntries.filter { it.entryPath in state.selectedEntryPaths }
        val totalSize = selectedItems.sumOf { item ->
            if (!item.isFolder) item.fileSize
            else state.remoteEntries.filter { !it.isFolder && it.entryPath.startsWith("${item.entryPath}/") }.sumOf { it.fileSize }
        }
        AlertDialog(
            onDismissRequest = { showPropertiesDialog = false },
            title = { Text(t("屬性資訊")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selectedItems.size == 1) {
                        val item = selectedItems.first()
                        Text(AppI18n.translateDynamic("名稱：${item.entryName}"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text(AppI18n.translateDynamic("類型：${if (item.isFolder) "資料夾" else "PDF 文件"}"), style = MaterialTheme.typography.bodySmall)
                        Text(AppI18n.translateDynamic("路徑：${item.entryPath}"), style = MaterialTheme.typography.bodySmall)
                        if (item.isFolder) {
                            val count = state.remoteEntries.count { !it.isFolder && it.entryPath.startsWith("${item.entryPath}/") }
                            Text(AppI18n.translateDynamic("包含文件：$count 份（合計 ${FileFormatters.formatSize(totalSize)}）"), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(AppI18n.translateDynamic("檔案大小：${FileFormatters.formatSize(item.fileSize)}"), style = MaterialTheme.typography.bodySmall)
                        }
                        val d = FileFormatters.formatDate(item.modifiedDate)
                        if (d.isNotEmpty()) Text(AppI18n.translateDynamic("修改日期：$d"), style = MaterialTheme.typography.bodySmall)
                    } else {
                        val folderCnt = selectedItems.count { it.isFolder }
                        val fileCnt = selectedItems.count { !it.isFolder }
                        Text(AppI18n.translateDynamic("已選取：共 ${selectedItems.size} 項（$folderCnt 資料夾、$fileCnt 檔案）"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text(AppI18n.translateDynamic("總計大小：${FileFormatters.formatSize(totalSize)}"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPropertiesDialog = false }) { Text(t("確定")) }
            }
        )
    }

    val prefix = "${state.currentRemoteFolder}/"
    val directChildren = state.remoteEntries.filter { entry ->
        entry.entryPath.startsWith(prefix) && !entry.entryPath.removePrefix(prefix).contains('/')
    }
    val isSearching = state.fileSearchQuery.isNotBlank()
    val displayedEntries = remember(
        state.remoteEntries,
        state.fileSearchQuery,
        state.searchCurrentFolderOnly,
        state.currentRemoteFolder
    ) {
        if (state.fileSearchQuery.isNotBlank()) {
            MultilingualSearch.searchEntries(
                entries = state.remoteEntries,
                rawQuery = state.fileSearchQuery,
                currentFolderOnly = state.searchCurrentFolderOnly,
                currentFolder = state.currentRemoteFolder
            )
        } else {
            directChildren
        }
    }
    val displayedPathSet = remember(displayedEntries) { displayedEntries.map { it.entryPath }.toSet() }
    val selectedCount = state.selectedEntryPaths.size
    val inSelectionMode = state.multiSelectMode || selectedCount > 0
    val allSelected = displayedEntries.isNotEmpty() && displayedEntries.all { it.entryPath in state.selectedEntryPaths }
    val singleSelectedEntry = if (selectedCount == 1) {
        state.remoteEntries.firstOrNull { it.entryPath in state.selectedEntryPaths }
    } else null
    val singleSelectedDoc = singleSelectedEntry?.takeIf { !it.isFolder }

    BackHandler(enabled = inSelectionMode || searchBarExpanded || state.currentRemoteFolder != "Document") {
        when {
            inSelectionMode -> vm.setMultiSelectMode(false)
            searchBarExpanded -> {
                vm.updateFileSearchQuery("")
                searchBarExpanded = false
            }
            state.currentRemoteFolder != "Document" -> {
                vm.setCurrentRemoteFolder(state.currentRemoteFolder.substringBeforeLast('/', "Document"))
            }
        }
    }

    val tabSurfaceColor = CardDefaults.cardColors().containerColor

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tabSurfaceColor)
    ) {
        // 1. Fig3.png-style Dark Top Header Bar (switches cleanly between Normal / Inline Search / Selection)
        Surface(color = Color(0xFF1A1C1E), shadowElevation = 3.dp) {
            when {
                inSelectionMode -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = AppI18n.translateDynamic("已選取 $selectedCount 個項目"),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.toggleSelectAllDisplayed(displayedPathSet) }) {
                                Text(
                                    text = if (allSelected) t("取消全選") else t("全選"),
                                    color = Color(0xFF4DD0E1),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(onClick = { vm.setMultiSelectMode(false) }) {
                                Icon(Icons.Default.Close, contentDescription = t("結束多選"), tint = Color.White)
                            }
                        }
                    }
                }

                searchBarExpanded -> {
                    // Exact Fig8.png inline search bar: ← | Search (with teal underline) | ✕ | Subfolder scope icon
                    val focusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        runCatching { focusRequester.requestFocus() }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            vm.updateFileSearchQuery("")
                            searchBarExpanded = false
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"), tint = Color.White)
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (state.fileSearchQuery.isEmpty()) {
                                    Text(
                                        text = t("搜尋"),
                                        color = Color(0xFF9CA3AF),
                                        fontSize = 18.sp
                                    )
                                }
                                BasicTextField(
                                    value = state.fileSearchQuery,
                                    onValueChange = { vm.updateFileSearchQuery(it) },
                                    singleLine = true,
                                    textStyle = TextStyle(color = Color.White, fontSize = 18.sp),
                                    cursorBrush = SolidColor(Color(0xFF00BFA5)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.8.dp)
                                    .background(Color(0xFF009688))
                            )
                        }
                        if (state.fileSearchQuery.isNotEmpty()) {
                            IconButton(onClick = { vm.updateFileSearchQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = t("清除"), tint = Color.White)
                            }
                        }
                        IconButton(
                            onClick = { vm.setSearchCurrentFolderOnly(!state.searchCurrentFolderOnly) }
                        ) {
                            SearchScopeTreeIcon(
                                tint = if (!state.searchCurrentFolderOnly) Color(0xFF00BFA5) else Color.White
                            )
                        }
                    }
                }

                else -> {
                    // Top bar (#8, Fig5/Fig6/Fig7): Folder title | Search (🔍) | New Folder (📁+) | Refresh (↻) | Overflow (⋮)
                    val currentTitle = state.currentRemoteFolder.substringAfterLast('/')
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = currentTitle,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { searchBarExpanded = true }) {
                            Icon(Icons.Default.Search, contentDescription = t("搜尋"), tint = Color.White)
                        }
                        IconButton(
                            onClick = { showNewFolderDialog = true },
                            enabled = state.isPaired && !state.busy
                        ) {
                            CreateNewFolderIcon(tint = Color.White)
                        }
                        IconButton(
                            onClick = { vm.refreshDeviceAndFiles() },
                            enabled = state.isPaired && !state.busy
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = t("重新整理"), tint = Color.White)
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = t("更多"), tint = Color.White)
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(t("上傳檔案")) },
                                    enabled = state.isPaired && !state.busy,
                                    onClick = {
                                        showOverflowMenu = false
                                        multiFilePicker.launch(arrayOf("*/*"))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(t("上傳資料夾")) },
                                    enabled = state.isPaired && !state.busy,
                                    onClick = {
                                        showOverflowMenu = false
                                        showMultiFolderUploadDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(t("上傳為範本")) },
                                    enabled = state.isPaired && !state.busy,
                                    onClick = {
                                        showOverflowMenu = false
                                        templatePicker.launch(arrayOf("application/pdf"))
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Compact search result bar when query is active; otherwise keep Fig3/Fig8 Breadcrumb Row
        if (isSearching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF3F4F6))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (!state.searchCurrentFolderOnly) t("範圍：全機") else t("範圍：此資料夾"),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF4B5563)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = AppI18n.translateDynamic("找到 ${displayedEntries.size} 筆"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            HorizontalDivider(thickness = 0.8.dp, color = Color(0xFFDADADA))
        } else {
            // Fig3.png Breadcrumb Bar: Home > Subfolder > Current + right Up-one-level arrow
            val pathParts = state.currentRemoteFolder.split('/').filter { it.isNotBlank() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tabSurfaceColor)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { vm.setCurrentRemoteFolder("Document") },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Home,
                            contentDescription = t("根目錄"),
                            tint = Color(0xFFD32F2F),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    pathParts.drop(1).forEachIndexed { idx, segment ->
                        val fullTarget = pathParts.take(idx + 2).joinToString("/")
                        Text("›", color = Color(0xFF9CA3AF), fontSize = 18.sp)
                        Text(
                            text = segment,
                            color = Color(0xFF111111),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { vm.setCurrentRemoteFolder(fullTarget) }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }

                if (state.currentRemoteFolder != "Document") {
                    IconButton(
                        onClick = {
                            val parent = state.currentRemoteFolder.substringBeforeLast('/', "Document")
                            vm.setCurrentRemoteFolder(parent)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        UpParentFolderIcon(tint = Color(0xFF1F2937))
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Color(0xFFDADADA))
        }

        // 3. Pending Deep-Sleep Wake Banner (if waiting to auto-open a file)
        state.pendingWakeOpenEntry?.let { pending ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            AppI18n.translateDynamic("等待 Quaderno 喚醒（${state.pendingWakeRemainingSec}s）"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(pending.entryName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { vm.cancelPendingWakeOpen() }) { Text(t("取消")) }
                }
            }
        }

        // 4. Flat Clean File & Folder List (Fig3.png / Fig4.jpg)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.White),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            if (displayedEntries.isEmpty()) {
                item {
                    Text(
                        text = when {
                            !state.isPaired -> t("請先至「連線」分頁完成配對。")
                            isSearching -> AppI18n.translateDynamic("找不到符合「${state.fileSearchQuery}」的項目。")
                            else -> t("此資料夾目前無檔案。")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }

            items(displayedEntries, key = { it.entryId.ifBlank { it.entryPath } }) { entry ->
                val checked = entry.entryPath in state.selectedEntryPaths
                val parentFolder = entry.entryPath.substringBeforeLast('/', "Document")
                val folderChildCount = remember(entry.entryPath, state.remoteEntries) {
                    if (entry.isFolder) {
                        val p = "${entry.entryPath}/"
                        state.remoteEntries.count { !it.isFolder && it.entryPath.startsWith(p) }
                    } else 0
                }
                val cachedThumb = remember(entry.entryPath, state.thumbnailVersion) {
                    if (!entry.isFolder) PdfThumbnailCache.getCachedThumbnail(context, entry.entryPath) else null
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (checked) Color(0xFF1BBCA8) else tabSurfaceColor)
                        .combinedClickable(
                            onClick = {
                                when {
                                    inSelectionMode -> vm.toggleSelectEntry(entry.entryPath)
                                    entry.isFolder -> {
                                        vm.updateFileSearchQuery("")
                                        searchBarExpanded = false
                                        vm.setCurrentRemoteFolder(entry.entryPath)
                                    }
                                    else -> quickActionEntry = entry
                                }
                            },
                            onLongClick = {
                                vm.setMultiSelectMode(true)
                                vm.toggleSelectEntry(entry.entryPath)
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (inSelectionMode) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { vm.toggleSelectEntry(entry.entryPath) }
                            )
                            Spacer(Modifier.width(4.dp))
                        }

                        FileEntryThumbnail(
                            entry = entry,
                            coverBitmap = cachedThumb,
                            folderChildCount = folderChildCount
                        )

                        Spacer(Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = entry.entryName,
                                color = Color(0xFF111111),
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val metaColor = if (checked) Color(0xFF163D38) else Color(0xFF707070)
                                Text(
                                    text = if (entry.isFolder) {
                                        AppI18n.translateDynamic("資料夾 · $folderChildCount 份文件")
                                    } else {
                                        FileFormatters.formatSize(entry.fileSize)
                                    },
                                    color = metaColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                val dateStr = FileFormatters.formatDate(entry.modifiedDate)
                                if (dateStr.isNotEmpty()) {
                                    Text(
                                        text = dateStr,
                                        color = metaColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            if (isSearching) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "📁 $parentFolder",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (checked) Color(0xFF0B2E29) else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!entry.isFolder && !inSelectionMode) {
                                        FilledTonalButton(
                                            onClick = { vm.openRemoteDocument(entry) },
                                            enabled = !state.busy,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            modifier = Modifier.height(30.dp)
                                        ) {
                                            Text(t("遠端開啟"), fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.8.dp,
                        color = if (checked) Color(0xFF129A8A) else Color(0xFFE0E0E0)
                    )
                }
            }
        }

        // 5. Fixed Dark Bottom File/Folder Action Bar (only shown after selection, zero extra black strip below)
        if (inSelectionMode) {
            FileActionBottomBar(
                selectedCount = selectedCount,
                canRename = singleSelectedEntry != null,
                canShareSinglePdf = singleSelectedDoc != null,
                canOpenSinglePdf = singleSelectedDoc != null,
                allSelected = allSelected,
                busy = state.busy,
                onCopy = { transferAction = FileTransferAction.COPY },
                onMove = { transferAction = FileTransferAction.MOVE },
                onRename = { showRenameDialog = true },
                onDelete = { showDeleteConfirm = true },
                onShareSingle = {
                    singleSelectedDoc?.let { doc ->
                        vm.setMultiSelectMode(false)
                        vm.downloadAndShareRemoteEntry(doc) { file ->
                            context.startActivity(Intent.createChooser(vm.buildShareIntent(file), t("開啟或分享 PDF")))
                        }
                    }
                },
                onBatchDownload = { batchDownloadDirPicker.launch(null) },
                onRemoteOpen = {
                    singleSelectedDoc?.let { doc ->
                        vm.setMultiSelectMode(false)
                        vm.openRemoteDocument(doc)
                    }
                },
                onProperties = { showPropertiesDialog = true },
                onToggleSelectAll = { vm.toggleSelectAllDisplayed(displayedPathSet) },
                onExitSelection = { vm.setMultiSelectMode(false) }
            )
        }
    }
}

@Composable
private fun FileEntryThumbnail(
    entry: RemoteEntry,
    coverBitmap: android.graphics.Bitmap?,
    folderChildCount: Int
) {
    val ext = entry.entryName.substringAfterLast('.', "").lowercase()
    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    entry.isFolder -> Color(0xFFFFF4D6)
                    coverBitmap != null -> Color.White
                    ext == "epub" -> Color(0xFFE8F5E9)
                    else -> Color(0xFFFDFDFD)
                }
            )
            .border(
                width = 0.8.dp,
                color = if (entry.isFolder) Color(0xFFE6C265) else Color(0xFFDDDDDD),
                shape = RoundedCornerShape(6.dp)
            )
    ) {
        when {
            entry.isFolder -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 6.dp, top = 8.dp)
                        .size(width = 20.dp, height = 6.dp)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(Color(0xFFE0A82E))
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 6.dp)
                        .size(width = 42.dp, height = 28.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFF4C553)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$folderChildCount",
                        color = Color(0xFF5D4007),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            coverBitmap != null -> {
                Image(
                    bitmap = coverBitmap.asImageBitmap(),
                    contentDescription = entry.entryName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(Modifier.fillMaxWidth(0.75f).height(4.dp).background(Color(0xFF9E9E9E), RoundedCornerShape(2.dp)))
                    Box(Modifier.fillMaxWidth(0.95f).height(3.dp).background(Color(0xFFD0D0D0), RoundedCornerShape(2.dp)))
                    Box(Modifier.fillMaxWidth(0.85f).height(3.dp).background(Color(0xFFD0D0D0), RoundedCornerShape(2.dp)))
                    Box(Modifier.fillMaxWidth(0.65f).height(3.dp).background(Color(0xFFD0D0D0), RoundedCornerShape(2.dp)))
                }
            }
        }

        if (!entry.isFolder) {
            val (badgeBg, badgeLabel) = when (ext) {
                "pdf" -> Color(0xFFD32F2F) to "PDF"
                "epub" -> Color(0xFF558B2F) to "e"
                else -> Color(0xFF4A78A8) to ext.take(3).uppercase().ifBlank { "DOC" }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(badgeBg)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeLabel,
                    color = Color.White,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}
