package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncScreen(state: UiState, vm: QuadernoViewModel) {
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.setSyncFolderUri(it) }
    }
    var showQuadernoFolderPicker by remember { mutableStateOf(false) }

    val existingQuadernoFolders = remember(state.remoteEntries) {
        (listOf("Document") + state.remoteEntries.filter { it.isFolder }.map { it.entryPath })
            .distinct()
            .sorted()
    }

    // Quaderno Folder Picker Dialog triggered by magnifying glass button (#9, Fig8.jpg)
    val monitorFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.setMonitorSaveFolderUri(it) }
    }

    if (state.liveMonitorActive) {
        LiveColorMonitorDialog(
            state = state,
            vm = vm,
            onDismiss = { vm.stopLiveColorMonitor() }
        )
    }

    if (showQuadernoFolderPicker) {
        var pickedFolder by remember(state.remoteSyncDir) { mutableStateOf(state.remoteSyncDir.ifBlank { "Document" }) }
        AlertDialog(
            onDismissRequest = { showQuadernoFolderPicker = false },
            title = { Text(t("選擇 Quaderno 資料夾")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pickedFolder,
                        onValueChange = { pickedFolder = it },
                        label = { Text(t("資料夾路徑")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingQuadernoFolders.take(14).forEach { folder ->
                            GreenSelectableChip(
                                selected = pickedFolder == folder,
                                onClick = { pickedFolder = folder },
                                label = if (folder == "Document") t("根目錄") else folder.removePrefix("Document/")
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.updateRemoteSyncDir(pickedFolder)
                        showQuadernoFolderPicker = false
                    },
                    enabled = pickedFolder.isNotBlank()
                ) { Text(t("確定")) }
            },
            dismissButton = {
                TextButton(onClick = { showQuadernoFolderPicker = false }) { Text(t("取消")) }
            }
        )
    }

    val syncBlue = Color(0xFF1D4ED8)
    val softBlue = Color(0xFF60A5FA)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // #9 (Fig8.jpg): Title deleted, blue folder text, softer blue "選擇資料夾" button
                    val readablePath = if (state.syncFolderUri.isBlank()) {
                        t("尚未選擇")
                    } else {
                        Uri.decode(state.syncFolderUri).substringAfterLast(':')
                    }
                    Text(
                        text = AppI18n.translateDynamic("同步資料夾：$readablePath"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = syncBlue
                    )

                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        border = BorderStroke(1.dp, softBlue),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = softBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = softBlue)
                        Spacer(Modifier.width(6.dp))
                        Text(t("選擇資料夾"), color = softBlue)
                    }

                    // #9: "Quaderno 資料夾" with magnifying glass picker filling into the same field
                    Text(
                        text = AppI18n.translateDynamic("Quaderno 資料夾：${state.remoteSyncDir.ifBlank { "Document" }}"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(
                        onClick = { showQuadernoFolderPicker = true },
                        border = BorderStroke(1.dp, Color(0xFFD1D5DB)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SubtleHintColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = SubtleHintColor)
                        Spacer(Modifier.width(6.dp))
                        Text(t("選擇 Quaderno 資料夾"), color = SubtleHintColor)
                    }

                    Text(t("同步方式"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("both" to t("雙向"), "upload" to t("僅上傳"), "download" to t("僅下載")).forEach { (key, label) ->
                            GreenSelectableChip(
                                selected = state.syncDirection == key,
                                onClick = { vm.updateSyncDirection(key) },
                                label = label
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(t("覆蓋舊檔前自動備份至 .quaderno_backup"), modifier = Modifier.weight(1f))
                        AppSwitch(checked = state.backupBeforeOverwrite, onCheckedChange = { vm.updateBackupBeforeOverwrite(it) })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(t("下載新版 PDF 後自動擷取手寫筆記"), modifier = Modifier.weight(1f))
                        AppSwitch(checked = state.autoExtractOnSync, onCheckedChange = { vm.updateAutoExtractOnSync(it) })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { vm.runCloudSync(dryRun = true) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(t("預覽同步計畫"))
                        }
                        Button(
                            onClick = { vm.runCloudSync(dryRun = false) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(t("立即同步"))
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            t("背景 Wi-Fi 自動排程同步"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        AppSwitch(
                            checked = state.autoSyncEnabled && state.autoSyncIntervalMin > 0L,
                            onCheckedChange = { on ->
                                if (on) {
                                    val nextMin = if (state.autoSyncIntervalMin > 0L) state.autoSyncIntervalMin else 30L
                                    vm.toggleAutoSync(true, nextMin)
                                } else {
                                    vm.toggleAutoSync(false, 0L)
                                }
                            }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30L to t("30 分鐘"), 60L to t("60 分鐘"), 0L to t("永不")).forEach { (min, label) ->
                            val selected = if (min == 0L) {
                                !state.autoSyncEnabled || state.autoSyncIntervalMin <= 0L
                            } else {
                                state.autoSyncEnabled && state.autoSyncIntervalMin == min
                            }
                            GreenSelectableChip(
                                selected = selected,
                                onClick = {
                                    if (min == 0L) {
                                        vm.toggleAutoSync(false, 0L)
                                    } else {
                                        vm.toggleAutoSync(true, min)
                                    }
                                },
                                label = label
                            )
                        }
                    }
                }
            }
        }

        if (state.syncLogs.isNotEmpty()) {
            item {
                Text(t("同步紀錄"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(state.syncLogs) { line ->
                Text(AppI18n.translateDynamic(line), style = MaterialTheme.typography.bodySmall)
            }
        }

        // Bottom Section (#3): Quaderno Live Color Monitor
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        t("Quaderno 彩色監控"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        t("即時在手機同步觀看 Quaderno 多色筆記、螢光筆與塗鴉實況（支援螢幕常亮、雙指縮放、旋轉 90°、背景省電）。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = SubtleHintColor
                    )

                    Text(t("更新頻率"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            500L to t("0.5秒（最即時）"),
                            1000L to t("1.0秒（推薦）"),
                            2000L to t("2.0秒（省電）")
                        ).forEach { (ms, label) ->
                            GreenSelectableChip(
                                selected = state.monitorIntervalMs == ms,
                                onClick = { vm.updateMonitorInterval(ms) },
                                label = label
                            )
                        }
                    }

                    val monitorFolderLabel = if (state.monitorSaveFolderUri.isBlank()) {
                        t("尚未指定（儲存時將提示選擇）")
                    } else {
                        Uri.decode(state.monitorSaveFolderUri).substringAfterLast(':')
                    }
                    Text(
                        text = AppI18n.translateDynamic("彩色圖檔儲存資料夾：$monitorFolderLabel"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.monitorSaveFolderUri.isBlank()) SubtleHintColor else syncBlue
                    )

                    OutlinedButton(
                        onClick = { monitorFolderPicker.launch(null) },
                        border = BorderStroke(1.dp, Color(0xFFD1D5DB)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SubtleHintColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = SubtleHintColor)
                        Spacer(Modifier.width(6.dp))
                        Text(t("選擇儲存資料夾"), color = SubtleHintColor)
                    }

                    Button(
                        onClick = { vm.startLiveColorMonitor() },
                        enabled = state.isPaired && !state.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SelectedGreen,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isPaired) t("開啟彩色監控") else t("請先於「連線」完成配對"))
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}
