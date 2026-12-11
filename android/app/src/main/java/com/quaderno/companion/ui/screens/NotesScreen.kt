package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState

@Composable
fun NotesScreen(state: UiState, vm: QuadernoViewModel) {
    val notesDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.setNotesOutputUri(it) }
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.extractSinglePdf(it) }
    }
    var selectedAction by remember { mutableStateOf("single") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("手寫筆記與螢光筆擷取（Obsidian / Markdown）"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    t("自動解析 Quaderno 寫在 PDF 上的手寫筆跡 (Ink)、螢光筆／底線文字與備註，匯出成 Markdown 並附上頁面截圖與手寫區塊自動裁切 PNG。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = SubtleHintColor
                )

                val outLabel = if (state.notesOutputUri.isBlank()) {
                    t("尚未指定（建議選擇手機 Obsidian Vault 資料夾）")
                } else {
                    Uri.decode(state.notesOutputUri).substringAfterLast(':')
                }
                Text(AppI18n.translateDynamic("輸出資料夾：$outLabel"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)

                // #13 (Fig14.png): match font size & color of description text above
                OutlinedButton(
                    onClick = { notesDirPicker.launch(null) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = SubtleHintColor)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        t("選擇 Markdown 筆記輸出資料夾"),
                        style = MaterialTheme.typography.bodySmall,
                        color = SubtleHintColor
                    )
                }

                // #13 (Fig14.png): vertically stacked with green-bg/white-text selected/default button
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    GreenSelectableButton(
                        selected = selectedAction == "single",
                        onClick = {
                            selectedAction = "single"
                            pdfPicker.launch(arrayOf("application/pdf"))
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(t("擷取單一 PDF"))
                    }
                    GreenSelectableButton(
                        selected = selectedAction == "scan",
                        onClick = {
                            selectedAction = "scan"
                            vm.extractAllFromSyncFolder()
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(t("掃描同步資料夾"))
                    }
                }
            }
        }

        if (state.notesLogs.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t("匯出紀錄"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    state.notesLogs.take(12).forEach { line ->
                        Text(AppI18n.translateDynamic(line), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (state.notesPreviewMarkdown.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t("最新匯出 Markdown 預覽"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = state.notesPreviewMarkdown.take(3000),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
