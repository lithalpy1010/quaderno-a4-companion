package com.quaderno.companion.ui.screens

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon as AndroidIcon
import android.nfc.NfcAdapter
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quaderno.companion.MainActivity
import com.quaderno.companion.R
import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.AppLanguage
import com.quaderno.companion.i18n.t
import com.quaderno.companion.i18n.tf
import com.quaderno.companion.protocol.QuadernoBluetoothHelper
import com.quaderno.companion.protocol.QuadernoNfcHelper
import com.quaderno.companion.ui.FileFormatters
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectScreen(state: UiState, vm: QuadernoViewModel) {
    val context = LocalContext.current
    val activity = context as? Activity

    var showSleepSettingsDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    var showBluetoothDialog by remember { mutableStateOf(false) }
    var showNfcDialog by remember { mutableStateOf(false) }
    var selectedConnectAction by remember(state.isPaired) { mutableStateOf(if (state.isPaired) "wake" else "pair") }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            showBluetoothDialog = true
            vm.scanBluetoothDevices()
        }
    }

    // Activate Android NFC Reader Mode while the NFC connection dialog is open
    DisposableEffect(showNfcDialog, activity) {
        val adapter = if (showNfcDialog && activity != null) NfcAdapter.getDefaultAdapter(activity) else null
        if (adapter != null && adapter.isEnabled && activity != null) {
            val flags = NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_V
            runCatching {
                adapter.enableReaderMode(activity, { tag ->
                    val parsed = QuadernoNfcHelper.parseTag(tag)
                    activity.runOnUiThread {
                        showNfcDialog = false
                        vm.onNfcTagDetected(parsed)
                    }
                }, flags, null)
            }
        }
        onDispose {
            if (adapter != null && activity != null) {
                runCatching { adapter.disableReaderMode(activity) }
            }
        }
    }

    // 1. PIN entry dialog during 2-step pairing
    if (state.activePairingSession != null) {
        var pinInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.cancelPairingDialog() },
            title = { Text(t("輸入 Quaderno 配對 PIN 碼")) },
            text = {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text(t("PIN 碼")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.submitPairingPin(pinInput) },
                    enabled = pinInput.isNotBlank() && !state.busy
                ) { Text(t("完成配對")) }
            },
            dismissButton = {
                TextButton(onClick = { vm.cancelPairingDialog() }) { Text(t("取消")) }
            }
        )
    }

    // 2. Screenshot preview dialog (#1, Fig1.png: 3 actions — 開啟, 下載, 關閉)
    state.screenshotBitmap?.let { bmp ->
        AlertDialog(
            onDismissRequest = { vm.dismissScreenshot() },
            title = { Text(t("Quaderno 螢幕截圖")) },
            text = {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Quaderno Screenshot",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            vm.exportScreenshotForShare { file ->
                                context.startActivity(
                                    Intent.createChooser(vm.buildViewIntent(file, "image/png"), t("選擇 App 開啟截圖"))
                                )
                            }
                        },
                        enabled = !state.busy
                    ) { Text(t("開啟")) }
                    TextButton(
                        onClick = { vm.downloadScreenshotToGallery() },
                        enabled = !state.busy
                    ) { Text(t("下載")) }
                    TextButton(onClick = { vm.dismissScreenshot() }) { Text(t("關閉")) }
                }
            },
            dismissButton = {}
        )
    }

    // 3. Sleep Mode & Wake Settings Dialog
    if (showSleepSettingsDialog) {
        var macInput by remember(state.deviceMac) { mutableStateOf(state.deviceMac) }
        AlertDialog(
            onDismissRequest = { showSleepSettingsDialog = false },
            title = { Text(t("休眠／喚醒設定")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        AppI18n.translateDynamic("自動休眠時間（目前：${state.standbyTimeout.ifBlank { "未讀取" }}）："),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "5" to t("5 分"),
                            "10" to t("10 分"),
                            "30" to t("30 分"),
                            "60" to t("60 分"),
                            "off" to t("不休眠")
                        ).forEach { (value, label) ->
                            GreenSelectableChip(
                                selected = state.standbyTimeout.equals(value, ignoreCase = true),
                                onClick = { vm.updateStandbyTimeout(value) },
                                enabled = state.isPaired && !state.busy,
                                label = label
                            )
                        }
                    }
                    OutlinedTextField(
                        value = macInput,
                        onValueChange = {
                            macInput = it
                            vm.updateDeviceMac(it)
                        },
                        label = { Text(t("MAC 位址")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepSettingsDialog = false }) { Text(t("完成")) }
            }
        )
    }

    // 4. Clear Cache Dialog
    if (showClearCacheDialog) {
        val cs = state.cacheStats
        AlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            title = { Text(t("清除暫存")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        AppI18n.translateDynamic("合計佔用：${FileFormatters.formatSize(cs.totalBytes)}"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        AppI18n.translateDynamic("• 暫存檔案：${FileFormatters.formatSize(cs.tempFilesBytes)}\n") +
                            AppI18n.translateDynamic("• 封面縮圖：${FileFormatters.formatSize(cs.thumbsBytes)}\n") +
                            AppI18n.translateDynamic("• 檔名索引（${state.remoteEntries.size} 筆）：${FileFormatters.formatSize(cs.indexBytes)}"),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showClearCacheDialog = false
                            vm.clearCache(includeFileIndex = false)
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(t("僅清暫存與縮圖")) }
                    OutlinedButton(
                        onClick = {
                            showClearCacheDialog = false
                            vm.clearCache(includeFileIndex = true)
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(t("全部清除（含離線索引）")) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showClearCacheDialog = false }) { Text(t("關閉")) }
            }
        )
    }

    // 5. NFC Connection Dialog (#2)
    if (showNfcDialog) {
        val nfcAdapter = remember(context) { NfcAdapter.getDefaultAdapter(context) }
        AlertDialog(
            onDismissRequest = { showNfcDialog = false },
            title = { Text(t("NFC 感應連線")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        nfcAdapter == null -> {
                            Text(t("此手機不支援 NFC 硬體。"), style = MaterialTheme.typography.bodyMedium)
                        }
                        !nfcAdapter.isEnabled -> {
                            Text(t("手機 NFC 尚未開啟，請先開啟 NFC。"), style = MaterialTheme.typography.bodyMedium)
                            Button(
                                onClick = {
                                    context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(t("前往開啟 NFC 設定")) }
                        }
                        else -> {
                            Text(
                                t("請將手機背面輕靠 Quaderno 機身 NFC 感應標誌，感應成功後將自動喚醒並嘗試連線。"),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (state.nfcStatusMessage.isNotBlank()) {
                                Text(
                                    state.nfcStatusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNfcDialog = false }) { Text(t("關閉")) }
            }
        )
    }

    // 6. Bluetooth Connection Dialog (#2)
    if (showBluetoothDialog) {
        val btEnabled = QuadernoBluetoothHelper.isBluetoothEnabled(context)
        AlertDialog(
            onDismissRequest = { showBluetoothDialog = false },
            title = { Text(t("藍牙連線")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!btEnabled) {
                        Text(t("手機藍牙尚未開啟。"), style = MaterialTheme.typography.bodyMedium)
                        Button(
                            onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(t("開啟藍牙設定")) }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { vm.scanBluetoothDevices() },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f)
                            ) { Text(t("重新掃描")) }
                            OutlinedButton(
                                onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                                modifier = Modifier.weight(1f)
                            ) { Text(t("系統藍牙")) }
                        }
                        if (state.bluetoothDevices.isEmpty()) {
                            Text(t("尚未掃描到裝置，請點「重新掃描」。"), style = MaterialTheme.typography.bodySmall)
                        } else {
                            state.bluetoothDevices.take(10).forEach { dev ->
                                OutlinedButton(
                                    onClick = { vm.pairBluetoothDevice(dev) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "${if (dev.isLikelyQuaderno) "★ " else ""}${dev.name}\n${dev.address}" +
                                            if (dev.isBonded) t("（已配對）") else "",
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBluetoothDialog = false }) { Text(t("關閉")) }
            }
        )
    }

    val status = state.deviceStatus
    val isConnected = status != null
    val batteryInt = status?.batteryLevel?.toIntOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Status Strip: right-aligned Storage %, Connection status, Battery %
        Surface(
            color = Color(0xFF1F2024),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StorageMiniIcon(tint = Color.White)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (status != null) "${status.storageFreePercent}%" else "--%",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.width(14.dp))

                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (isConnected) Color(0xFF22C55E) else Color(0xFF9CA3AF))
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (isConnected) t("已連線") else t("未連線"),
                    color = if (isConnected) Color(0xFF86EFAC) else Color(0xFFD1D5DB),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.width(14.dp))

                BatteryMiniIcon(percent = batteryInt, tint = Color.White)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (status != null) "${status.batteryLevel}%" else "--%",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Upper Half (#3, #4, Fig1.jpg): Connection Controls & IP with green-bg/white-text active button
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(t("連線與配對"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = state.deviceAddr,
                                onValueChange = { vm.updateDeviceAddr(it) },
                                label = { Text("Quaderno IP") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = { vm.scanForDevices() },
                                enabled = !state.busy
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(t("掃描"))
                            }
                        }

                        if (state.discoveredDevices.isNotEmpty()) {
                            state.discoveredDevices.forEach { dev ->
                                OutlinedButton(
                                    onClick = { vm.updateDeviceAddr(dev.hostIp) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("${dev.name} · ${dev.hostIp}")
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            GreenSelectableButton(
                                selected = selectedConnectAction == "pair",
                                onClick = {
                                    selectedConnectAction = "pair"
                                    vm.startPairing()
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (state.isPaired) t("重新配對") else t("開始配對"))
                            }
                            GreenSelectableButton(
                                selected = selectedConnectAction == "wake",
                                onClick = {
                                    selectedConnectAction = "wake"
                                    vm.refreshDeviceAndFiles()
                                },
                                enabled = state.isPaired && !state.busy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(t("喚醒"))
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            GreenSelectableButton(
                                selected = selectedConnectAction == "nfc",
                                onClick = {
                                    selectedConnectAction = "nfc"
                                    showNfcDialog = true
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f)
                            ) { Text(t("NFC 連線")) }
                            GreenSelectableButton(
                                selected = selectedConnectAction == "bt",
                                onClick = {
                                    selectedConnectAction = "bt"
                                    if (QuadernoBluetoothHelper.hasPermissions(context)) {
                                        showBluetoothDialog = true
                                        if (QuadernoBluetoothHelper.isBluetoothEnabled(context)) {
                                            vm.scanBluetoothDevices()
                                        }
                                    } else {
                                        btPermissionLauncher.launch(QuadernoBluetoothHelper.requiredPermissions())
                                    }
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f)
                            ) { Text(t("藍牙連線")) }
                        }

                        if (state.isPaired) {
                            GreenSelectableButton(
                                selected = selectedConnectAction == "sleep",
                                onClick = {
                                    selectedConnectAction = "sleep"
                                    showSleepSettingsDialog = true
                                },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(t("休眠／喚醒設定")) }
                        }
                    }
                }
            }

            // Lower Half (#1, #2, Fig1.jpg): Quaderno System Info (2-line storage + left-aligned values)
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(t("Quaderno 裝置資訊"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                        val freeLine = if (status != null && status.storageTotalBytes > 0L) {
                            "${"%.2f".format(status.storageFreeGb)} GB /"
                        } else "--"
                        val totalLine = if (status != null && status.storageTotalBytes > 0L) {
                            "${"%.2f".format(status.storageTotalGb)} GB"
                        } else "--"
                        val batteryText = if (status != null) "${status.batteryLevel}%" else "--"
                        val macText = state.deviceMac.ifBlank { status?.macAddress.orEmpty() }.ifBlank { "--" }
                        val btText = state.deviceBtAddress.ifBlank { status?.btAddress.orEmpty() }.ifBlank { "--" }

                        // Two-line aligned storage display (#1, Fig1.jpg)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column {
                                Text(t("剩餘 /"), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF4B5563))
                                Text(t("全部空間："), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF4B5563))
                            }
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(freeLine, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                                Text(totalLine, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                            }
                        }

                        InfoRow(t("目前電池容量"), batteryText)
                        InfoRow(t("MAC 位址"), macText)
                        InfoRow(t("藍牙位址"), btText)

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.isPaired) {
                                OutlinedButton(
                                    onClick = { vm.captureScreenshot() },
                                    enabled = !state.busy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(t("遠端截圖")) }
                            }
                            OutlinedButton(
                                onClick = {
                                    vm.refreshCacheStats()
                                    showClearCacheDialog = true
                                },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(AppI18n.translateDynamic("清除暫存 (${FileFormatters.formatSize(state.cacheStats.totalBytes)})")) }

                            if (state.isPaired) {
                                OutlinedButton(
                                    onClick = { vm.clearPairing() },
                                    enabled = !state.busy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(t("清除憑證")) }
                            }

                            val shortcutManager = remember(context) { context.getSystemService(ShortcutManager::class.java) }
                            if (shortcutManager?.isRequestPinShortcutSupported == true) {
                                TextButton(
                                    onClick = {
                                        val pinIntent = Intent(context, MainActivity::class.java).apply {
                                            action = Intent.ACTION_MAIN
                                        }
                                        val shortcut = ShortcutInfo.Builder(context, "quaderno_home_pin")
                                            .setShortLabel(t("Quaderno 助手"))
                                            .setLongLabel(t("Quaderno A4 助手"))
                                            .setIcon(AndroidIcon.createWithResource(context, R.mipmap.ic_launcher))
                                            .setIntent(pinIntent)
                                            .build()
                                        val callback = PendingIntent.getBroadcast(
                                            context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE
                                        )
                                        shortcutManager.requestPinShortcut(shortcut, callback.intentSender)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(t("釘選圖示到手機桌面")) }
                            }
                        }
                    }
                }
            }

            // Language Switcher Card (Auto / 繁體中文 / 简体中文 / English)
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            t("語言 / Language"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            GreenSelectableChip(
                                selected = state.appLanguage == AppLanguage.SYSTEM,
                                onClick = { vm.updateAppLanguage(AppLanguage.SYSTEM) },
                                label = t("自動")
                            )
                            GreenSelectableChip(
                                selected = state.appLanguage == AppLanguage.ZH_HANT,
                                onClick = { vm.updateAppLanguage(AppLanguage.ZH_HANT) },
                                label = "繁體中文"
                            )
                            GreenSelectableChip(
                                selected = state.appLanguage == AppLanguage.ZH_HANS,
                                onClick = { vm.updateAppLanguage(AppLanguage.ZH_HANS) },
                                label = "简体中文"
                            )
                            GreenSelectableChip(
                                selected = state.appLanguage == AppLanguage.EN,
                                onClick = { vm.updateAppLanguage(AppLanguage.EN) },
                                label = "English"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label：",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF4B5563)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF111827)
        )
    }
}
