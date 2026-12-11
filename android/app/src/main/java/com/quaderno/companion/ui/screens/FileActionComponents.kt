package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile

/**
 * Dark file-manager style bottom action bar modeled after the reference screenshot:
 *   Copy | Move | Rename | Delete | More (with dark vertical popup menu).
 */
@Composable
fun FileActionBottomBar(
    selectedCount: Int,
    canRename: Boolean,
    canShareSinglePdf: Boolean,
    canOpenSinglePdf: Boolean,
    allSelected: Boolean,
    busy: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onShareSingle: () -> Unit,
    onBatchDownload: () -> Unit,
    onRemoteOpen: () -> Unit,
    onProperties: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onExitSelection: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showMoreMenu by remember { mutableStateOf(false) }
    val hasSelection = selectedCount > 0 && !busy
    val barBg = Color(0xFF072536)
    val menuBg = Color(0xFF262626)

    Surface(
        color = barBg,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomActionSlot(
                label = t("複製"),
                enabled = hasSelection,
                onClick = onCopy,
                modifier = Modifier.weight(1f)
            ) { tint -> CopyActionIcon(tint) }

            BottomActionSlot(
                label = t("移動"),
                enabled = hasSelection,
                onClick = onMove,
                modifier = Modifier.weight(1f)
            ) { tint -> MoveFolderActionIcon(tint) }

            BottomActionSlot(
                label = t("重新命名"),
                enabled = canRename && !busy,
                onClick = onRename,
                modifier = Modifier.weight(1f)
            ) { tint -> RenameBeamActionIcon(tint) }

            BottomActionSlot(
                label = t("刪除"),
                enabled = hasSelection,
                onClick = onDelete,
                modifier = Modifier.weight(1f)
            ) { tint ->
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = t("刪除"),
                    tint = tint,
                    modifier = Modifier.size(24.dp)
                )
            }

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                BottomActionSlot(
                    label = t("更多"),
                    enabled = !busy,
                    onClick = { showMoreMenu = true },
                    modifier = Modifier.fillMaxWidth()
                ) { tint ->
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = t("更多"),
                        tint = tint,
                        modifier = Modifier.size(24.dp)
                    )
                }

                DropdownMenu(
                    expanded = showMoreMenu,
                    onDismissRequest = { showMoreMenu = false },
                    modifier = Modifier
                        .background(menuBg)
                        .width(196.dp)
                ) {
                    if (canShareSinglePdf) {
                        DarkMenuItem(
                            label = t("下載並分享"),
                            icon = { Icon(Icons.Default.Share, null, tint = Color.White, modifier = Modifier.size(20.dp)) },
                            onClick = {
                                showMoreMenu = false
                                onShareSingle()
                            }
                        )
                    }
                    if (hasSelection) {
                        DarkMenuItem(
                            label = t("批次下載"),
                            icon = { DownloadActionIcon(Color.White) },
                            onClick = {
                                showMoreMenu = false
                                onBatchDownload()
                            }
                        )
                    }
                    if (canOpenSinglePdf) {
                        DarkMenuItem(
                            label = t("遠端開啟"),
                            icon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onRemoteOpen()
                            }
                        )
                    }
                    if (hasSelection) {
                        DarkMenuItem(
                            label = t("屬性資訊"),
                            icon = { Icon(Icons.Default.Info, null, tint = Color.White, modifier = Modifier.size(20.dp)) },
                            onClick = {
                                showMoreMenu = false
                                onProperties()
                            }
                        )
                    }
                    DarkMenuItem(
                        label = if (allSelected) t("取消全選") else t("全選"),
                        icon = { Icon(Icons.Default.CheckCircle, null, tint = Color.White, modifier = Modifier.size(20.dp)) },
                        onClick = {
                            showMoreMenu = false
                            onToggleSelectAll()
                        }
                    )
                    DarkMenuItem(
                        label = t("結束多選"),
                        icon = { Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(20.dp)) },
                        onClick = {
                            showMoreMenu = false
                            onExitSelection()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomActionSlot(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit
) {
    val tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        icon(tint)
        Text(
            text = label,
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DarkMenuItem(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        leadingIcon = icon,
        onClick = onClick
    )
}

/** Double-page Copy icon matching the reference screenshot. */
@Composable
private fun CopyActionIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        // Back page (top-left L-shape)
        val backPath = Path().apply {
            moveTo(w * 0.16f, h * 0.68f)
            lineTo(w * 0.16f, h * 0.14f)
            lineTo(w * 0.64f, h * 0.14f)
        }
        drawPath(backPath, color = tint, style = stroke)
        // Front page (bottom-right rounded rect)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.32f, h * 0.28f),
            size = Size(w * 0.52f, h * 0.60f),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = stroke
        )
    }
}

/** Folder-with-arrow Move icon matching the reference screenshot. */
@Composable
private fun MoveFolderActionIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        // Folder outline
        val folderPath = Path().apply {
            moveTo(w * 0.12f, h * 0.22f)
            lineTo(w * 0.40f, h * 0.22f)
            lineTo(w * 0.49f, h * 0.32f)
            lineTo(w * 0.88f, h * 0.32f)
            lineTo(w * 0.88f, h * 0.80f)
            lineTo(w * 0.12f, h * 0.80f)
            close()
        }
        drawPath(folderPath, color = tint, style = stroke)
        // Right arrow inside folder
        drawLine(
            color = tint,
            start = Offset(w * 0.34f, h * 0.57f),
            end = Offset(w * 0.68f, h * 0.57f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
        val arrowHead = Path().apply {
            moveTo(w * 0.56f, h * 0.45f)
            lineTo(w * 0.69f, h * 0.57f)
            lineTo(w * 0.56f, h * 0.69f)
        }
        drawPath(arrowHead, color = tint, style = stroke)
    }
}

/** Crisp I-beam Rename icon matching the reference screenshot. */
@Composable
private fun RenameBeamActionIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val sw = 2.2.dp.toPx()
        val w = size.width
        val h = size.height
        // Vertical stem
        drawLine(tint, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
        // Top bar
        drawLine(tint, Offset(w * 0.30f, h * 0.18f), Offset(w * 0.70f, h * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
        // Bottom bar
        drawLine(tint, Offset(w * 0.30f, h * 0.82f), Offset(w * 0.70f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

/** Clean Download tray icon for Dark Menu. */
@Composable
private fun DownloadActionIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawLine(tint, Offset(w * 0.5f, h * 0.15f), Offset(w * 0.5f, h * 0.65f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        val head = Path().apply {
            moveTo(w * 0.30f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.68f)
            lineTo(w * 0.70f, h * 0.48f)
        }
        drawPath(head, color = tint, style = stroke)
        val tray = Path().apply {
            moveTo(w * 0.16f, h * 0.68f)
            lineTo(w * 0.16f, h * 0.85f)
            lineTo(w * 0.84f, h * 0.85f)
            lineTo(w * 0.84f, h * 0.68f)
        }
        drawPath(tray, color = tint, style = stroke)
    }
}

/**
 * Built-in Multi-Select Folder Upload Dialog.
 * Works around Android SAF's single-folder picker limitation by letting users:
 *  1) Browse an authorized phone directory and check multiple subfolders at once (even across nested levels), AND/OR
 *  2) Tap "＋ 加入資料夾" repeatedly to queue multiple folders from anywhere on the phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiFolderPickerDialog(
    savedRootTreeUri: String,
    targetRemoteFolder: String,
    busy: Boolean,
    onRootTreeSelected: (Uri) -> Unit,
    onDismiss: () -> Unit,
    onConfirmUpload: (folders: List<DocumentFile>, autoConvertNonPdf: Boolean) -> Unit
) {
    val context = LocalContext.current
    val selectedFolders = remember { mutableStateMapOf<String, DocumentFile>() } // uriString -> DocumentFile
    var autoConvert by remember { mutableStateOf(true) }

    val addSingleFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            onRootTreeSelected(uri)
            val doc = DocumentFile.fromTreeUri(context, uri)
            if (doc != null) {
                selectedFolders[doc.uri.toString()] = doc
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            selectedFolders.clear()
            onDismiss()
        },
        title = { Text(AppI18n.translateDynamic("上傳資料夾至 $targetRemoteFolder")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { addSingleFolderPicker.launch(null) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(t("＋ 加入資料夾"), color = SubtleHintColor)
                }

                if (selectedFolders.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        AppI18n.translateDynamic("已選取 ${selectedFolders.size} 個資料夾："),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        selectedFolders.entries.toList().forEach { (key, doc) ->
                            GreenSelectableChip(
                                selected = true,
                                onClick = { selectedFolders.remove(key) },
                                label = AppI18n.translateDynamic("${doc.name ?: "資料夾"} ✕"),
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        t("EPUB / TXT 自動轉成 A4 PDF"),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    AppSwitch(checked = autoConvert, onCheckedChange = { autoConvert = it })
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        selectedFolders.clear()
                        onDismiss()
                    }
                ) { Text(t("取消")) }
                TextButton(
                    onClick = { selectedFolders.clear() },
                    enabled = selectedFolders.isNotEmpty() && !busy
                ) { Text(t("清除")) }
                Button(
                    onClick = { onConfirmUpload(selectedFolders.values.toList(), autoConvert) },
                    enabled = selectedFolders.isNotEmpty() && !busy
                ) {
                    Text(AppI18n.translateDynamic("開始 (${selectedFolders.size})"))
                }
            }
        },
        dismissButton = {}
    )
}
