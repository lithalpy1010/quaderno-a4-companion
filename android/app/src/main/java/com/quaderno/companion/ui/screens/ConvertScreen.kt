package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.app.Activity
import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertScreen(state: UiState, vm: QuadernoViewModel) {
    val context = LocalContext.current
    val activity = context as? Activity
    val focusManager = LocalFocusManager.current
    var showTargetFolderPicker by remember { mutableStateOf(false) }

    val existingFolders = remember(state.remoteEntries) {
        buildList {
            add("Document")
            addAll(state.remoteEntries.filter { it.isFolder }.map { it.entryPath }.sorted())
        }.distinct()
    }

    fun openShareImmediately(file: File) {
        context.startActivity(Intent.createChooser(vm.buildShareIntent(file), t("開啟或分享 PDF")))
    }

    fun ensureTargetFolderSpecified(): Boolean {
        if (state.converterAutoUpload && state.converterRemoteDir.isBlank()) {
            showTargetFolderPicker = true
            vm.showSnackbar(t("開啟自動推送到 Quaderno 時，請先點選放大鏡指定目標資料夾"))
            return false
        }
        return true
    }

    val epubPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.convertEpub(it) { file -> openShareImmediately(file) } }
    }

    // Quaderno Target Folder Picker Dialog (#2 Fig2-2.png, matches Copy/Move & SyncScreen picker)
    if (showTargetFolderPicker) {
        var pickedFolder by remember(showTargetFolderPicker) {
            mutableStateOf(state.converterRemoteDir.ifBlank { "Document" })
        }
        AlertDialog(
            onDismissRequest = { showTargetFolderPicker = false },
            title = { Text(t("選擇 Quaderno 目標資料夾")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pickedFolder,
                        onValueChange = { pickedFolder = it },
                        label = { Text(t("目標資料夾路徑")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingFolders.take(16).forEach { folder ->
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
                        vm.updateConverterRemoteDir(pickedFolder.trim())
                        showTargetFolderPicker = false
                    },
                    enabled = pickedFolder.isNotBlank()
                ) { Text(t("確定")) }
            },
            dismissButton = {
                TextButton(onClick = { showTargetFolderPicker = false }) { Text(t("取消")) }
            }
        )
    }

    var fontInputText by remember { mutableStateOf("%.1f".format(state.converterFontSizePt)) }
    LaunchedEffect(state.converterFontSizePt) {
        val formatted = "%.1f".format(state.converterFontSizePt)
        if (fontInputText.toFloatOrNull()?.let { kotlin.math.abs(it - state.converterFontSizePt) > 0.05f } != false) {
            fontInputText = formatted
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Typography & Push settings (#2 Fig2-1.png / Fig2-2.png)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("排版與推播設定"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        t("內文字體大小 (pt)"),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = fontInputText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() || it == '.' }
                            fontInputText = filtered
                            filtered.toFloatOrNull()?.let { v ->
                                if (v in 8f..48f) vm.updateConverterFontSize(v)
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        suffix = { Text("pt") },
                        modifier = Modifier.width(104.dp)
                    )
                }

                Slider(
                    value = state.converterFontSizePt.coerceIn(10f, 36f),
                    onValueChange = { raw ->
                        val snapped = (raw * 2f).roundToInt() / 2f
                        vm.updateConverterFontSize(snapped)
                        fontInputText = "%.1f".format(snapped)
                    },
                    valueRange = 10f..36f,
                    steps = 51
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(t("轉檔完成自動透過 Wi-Fi 推送到 Quaderno"), modifier = Modifier.weight(1f))
                    AppSwitch(
                        checked = state.converterAutoUpload,
                        onCheckedChange = { enabled ->
                            vm.updateConverterAutoUpload(enabled)
                        }
                    )
                }

                if (!state.converterAutoUpload) {
                    // Switch OFF (#2 Fig2-1.png): empty target folder with lighter label color
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        enabled = false,
                        readOnly = true,
                        placeholder = { Text(t("目標資料夾"), color = SubtleHintColor) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            disabledBorderColor = Color(0xFFD1D5DB),
                            disabledPlaceholderColor = SubtleHintColor,
                            disabledTextColor = SubtleHintColor
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    // Switch ON (#2 Fig2-2.png): magnifying glass search picker, cannot be unspecified
                    val hasDir = state.converterRemoteDir.isNotBlank()
                    OutlinedButton(
                        onClick = { showTargetFolderPicker = true },
                        border = BorderStroke(
                            1.dp,
                            if (hasDir) SelectedGreen else MaterialTheme.colorScheme.error
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (hasDir) MaterialTheme.colorScheme.onSurface else SubtleHintColor
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = t("搜尋目標資料夾"),
                            tint = if (hasDir) SelectedGreen else MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (hasDir) state.converterRemoteDir else t("指定目標資料夾"),
                            color = if (hasDir) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            fontWeight = if (hasDir) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }

                // PDF Image Compression toggle + Grayscale (default) / Color mode chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(t("壓縮 PDF 圖片"), modifier = Modifier.weight(1f))
                    AppSwitch(
                        checked = state.pdfCompressEnabled,
                        onCheckedChange = { vm.updatePdfCompressEnabled(it) }
                    )
                }

                if (state.pdfCompressEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GreenSelectableChip(
                            selected = state.pdfCompressMode != "color",
                            onClick = { vm.updatePdfCompressMode("grayscale") },
                            label = t("灰階壓縮")
                        )
                        GreenSelectableChip(
                            selected = state.pdfCompressMode == "color",
                            onClick = { vm.updatePdfCompressMode("color") },
                            label = t("彩色壓縮")
                        )
                    }
                }
            }
        }

        // 2. Web article -> A4 PDF (#3 ANR-proof visual WebView PDF + green-bg/white-text button)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("網頁文章 → A4 PDF"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    t("秘訣：在瀏覽器上看到好文章時，可直接按「分享 → Quaderno 助手」自動帶入網址！"),
                    style = MaterialTheme.typography.bodySmall,
                    color = SubtleHintColor
                )
                OutlinedTextField(
                    value = state.webUrlInput,
                    onValueChange = { vm.updateWebUrl(it) },
                    label = { Text(t("網址")) },
                    prefix = { Text("https://", fontWeight = FontWeight.Medium) },
                    trailingIcon = {
                        if (state.webUrlInput.isNotEmpty()) {
                            IconButton(onClick = { vm.updateWebUrl("") }) {
                                Icon(Icons.Default.Close, contentDescription = t("清除網址"))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (ensureTargetFolderSpecified()) {
                            vm.convertWebUrl(activity = activity) { file -> openShareImmediately(file) }
                        }
                    },
                    enabled = state.webUrlInput.isNotBlank() && !state.busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SelectedGreen,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("轉成 A4 PDF"))
                }
            }
        }

        // 3. EPUB -> A4 PDF
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("EPUB 電子書 → A4 PDF"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    t("自動解析章節與內嵌插圖，使用系統繁體中文字體排版為 13.3 吋 A4 最適格式。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = SubtleHintColor
                )
                Button(
                    onClick = {
                        if (ensureTargetFolderSpecified()) {
                            epubPicker.launch(arrayOf("application/epub+zip", "application/octet-stream", "*/*"))
                        }
                    },
                    enabled = !state.busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SelectedGreen,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("選擇 EPUB 檔案並轉換"))
                }
            }
        }
    }
}
