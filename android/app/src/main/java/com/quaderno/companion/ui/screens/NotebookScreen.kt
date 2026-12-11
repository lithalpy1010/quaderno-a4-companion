package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.content.Intent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quaderno.companion.data.NotebookSectionConfig
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState
import java.time.LocalDate

private val TEMPLATE_OPTIONS = listOf(
    "cornell" to t("康乃爾"),
    "grid" to t("5mm方格"),
    "ruled" to t("橫線"),
    "dot" to t("點陣"),
    "meeting" to t("會議紀錄")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotebookScreen(state: UiState, vm: QuadernoViewModel) {
    val context = LocalContext.current
    var selectedGenAction by remember(state.isPaired) {
        mutableStateOf(if (state.isPaired) "upload" else "pdf")
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(t("自訂超連結 A4 數位筆記本生成器"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        t("一鍵產出含「右側全頁觸控分頁標籤＋12 個月月曆＋53 頁週計畫＋自訂主題模板」的向量超連結 PDF。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = SubtleHintColor
                    )

                    val currentYear = LocalDate.now().year
                    val yearOptions = listOf(currentYear, currentYear + 1, currentYear + 2)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            t("年份："),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            yearOptions.forEach { y ->
                                GreenSelectableChip(
                                    selected = state.notebookYear == y,
                                    onClick = { vm.updateNotebookYear(y) },
                                    label = AppI18n.translateDynamic("$y 年")
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.notebookTitle,
                        onValueChange = { vm.updateNotebookTitle(it) },
                        label = { Text(t("封面標題")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // #6 (Fig6.png): selected/default button rendered in green-bg/white-text
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        GreenSelectableButton(
                            selected = selectedGenAction == "pdf",
                            onClick = {
                                selectedGenAction = "pdf"
                                vm.generateHyperlinkedNotebook(uploadAfter = false) { file ->
                                    context.startActivity(
                                        Intent.createChooser(vm.buildShareIntent(file), t("分享或下載筆記本 PDF"))
                                    )
                                }
                            },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Create, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(t("產生 PDF"))
                        }
                        GreenSelectableButton(
                            selected = selectedGenAction == "upload",
                            onClick = {
                                selectedGenAction = "upload"
                                vm.generateHyperlinkedNotebook(uploadAfter = true)
                            },
                            enabled = state.isPaired && !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(t("產生並上傳"))
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(AppI18n.translateDynamic("右側自訂主題分頁 (${state.notebookSections.size})"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                TextButton(
                    onClick = {
                        if (state.notebookSections.size < 8) {
                            vm.updateNotebookSections(
                                state.notebookSections + NotebookSectionConfig(AppI18n.translateDynamic("新主題${state.notebookSections.size + 1}"), "ruled", 8)
                            )
                        }
                    },
                    enabled = state.notebookSections.size < 8
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text(t("新增分頁"))
                }
            }
        }

        itemsIndexed(state.notebookSections) { idx, sec ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = sec.name,
                            onValueChange = { newName ->
                                val list = state.notebookSections.toMutableList()
                                list[idx] = sec.copy(name = newName.take(10))
                                vm.updateNotebookSections(list)
                            },
                            label = { Text(AppI18n.translateDynamic("分頁 ${idx + 1} 名稱")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = sec.pages.toString(),
                            onValueChange = { txt ->
                                val n = txt.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, 30) ?: 1
                                val list = state.notebookSections.toMutableList()
                                list[idx] = sec.copy(pages = n)
                                vm.updateNotebookSections(list)
                            },
                            label = { Text(t("頁數")) },
                            singleLine = true,
                            modifier = Modifier.width(72.dp)
                        )
                        if (state.notebookSections.size > 1) {
                            IconButton(onClick = {
                                val list = state.notebookSections.toMutableList()
                                list.removeAt(idx)
                                vm.updateNotebookSections(list)
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = t("刪除分頁"))
                            }
                        }
                    }

                    // #15 (Fig13.png): all selected/default template chips in green-bg/white-text
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TEMPLATE_OPTIONS.forEach { (key, label) ->
                            GreenSelectableChip(
                                selected = sec.template == key,
                                onClick = {
                                    val list = state.notebookSections.toMutableList()
                                    list[idx] = sec.copy(template = key)
                                    vm.updateNotebookSections(list)
                                },
                                label = label
                            )
                        }
                    }
                }
            }
        }
    }
}
