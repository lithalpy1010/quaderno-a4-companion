package com.quaderno.companion

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.screens.ConnectScreen
import com.quaderno.companion.ui.screens.ConvertScreen
import com.quaderno.companion.ui.screens.FilesScreen
import com.quaderno.companion.ui.screens.FolderTabIcon
import com.quaderno.companion.ui.screens.NotebookScreen
import com.quaderno.companion.ui.screens.NotesScreen
import com.quaderno.companion.ui.screens.SyncScreen
import com.quaderno.companion.ui.theme.QuadernoTheme

class MainActivity : ComponentActivity() {
    private val vm: QuadernoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        setContent {
            QuadernoTheme {
                val state by vm.state.collectAsState()
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(state.snackbarMessage) {
                    state.snackbarMessage?.let { msg ->
                        snackbarHostState.showSnackbar(AppI18n.translateDynamic(msg))
                        vm.clearSnackbar()
                    }
                }

                Scaffold(
                    topBar = {
                        // NO "Quaderno A4 助手" title bar (#3, #12, #18, #24, #30, #32)
                        // On Connect tab (tab 0), all busy/progress messages are displayed at the bottom (#2)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF1A1C1E))
                                .statusBarsPadding()
                        ) {
                            if (state.busy && state.selectedTab != 0) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                if (state.busyMessage.isNotBlank()) {
                                    Text(
                                        text = AppI18n.translateDynamic(state.busyMessage),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    },
                    snackbarHost = {
                        SnackbarHost(snackbarHostState) { data ->
                            androidx.compose.material3.Snackbar(
                                snackbarData = data,
                                containerColor = Color(0xFF1A1C1E),
                                contentColor = Color.White
                            )
                        }
                    },
                    bottomBar = {
                        val hideTabsForFileActions = state.selectedTab == 1 &&
                            (state.multiSelectMode || state.selectedEntryPaths.isNotEmpty())
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // On Connect tab (tab 0), show operation progress & message at the bottom (#2)
                            if (state.busy && state.selectedTab == 0) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF1A1C1E))
                                ) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    if (state.busyMessage.isNotBlank()) {
                                        Text(
                                            text = AppI18n.translateDynamic(state.busyMessage),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            if (!hideTabsForFileActions) {
                                // 6 Bottom Tabs with unmistakable Black Background + White Text on selected tab (#1, #5, #34)
                                Surface(
                                    color = Color(0xFFF3F4F6),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        HorizontalDivider(thickness = 0.8.dp, color = Color(0xFFD1D5DB))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .navigationBarsPadding()
                                                .padding(horizontal = 4.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                        val tabItems = listOf(
                                            0 to t("連線"),
                                            1 to t("檔案"),
                                            2 to t("同步"),
                                            3 to t("轉檔"),
                                            4 to t("筆記"),
                                            5 to t("範本")
                                        )
                                        tabItems.forEach { (idx, label) ->
                                            val selected = state.selectedTab == idx
                                            val bg = if (selected) Color(0xFF111111) else Color.Transparent
                                            val fg = if (selected) Color.White else Color(0xFF374151)
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(bg)
                                                    .clickable { vm.selectTab(idx) }
                                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                when (idx) {
                                                    0 -> Icon(Icons.Default.Home, label, tint = fg, modifier = Modifier.size(20.dp))
                                                    1 -> FolderTabIcon(tint = fg, size = 20.dp)
                                                    2 -> Icon(Icons.Default.Refresh, label, tint = fg, modifier = Modifier.size(20.dp))
                                                    3 -> Icon(Icons.AutoMirrored.Filled.Send, label, tint = fg, modifier = Modifier.size(20.dp))
                                                    4 -> Icon(Icons.Default.Edit, label, tint = fg, modifier = Modifier.size(20.dp))
                                                    else -> Icon(Icons.Default.DateRange, label, tint = fg, modifier = Modifier.size(20.dp))
                                                }
                                                Text(
                                                    text = label,
                                                    color = fg,
                                                    fontSize = 11.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        when (state.selectedTab) {
                            0 -> ConnectScreen(state = state, vm = vm)
                            1 -> FilesScreen(state = state, vm = vm)
                            2 -> SyncScreen(state = state, vm = vm)
                            3 -> ConvertScreen(state = state, vm = vm)
                            4 -> NotesScreen(state = state, vm = vm)
                            5 -> NotebookScreen(state = state, vm = vm)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        // 1. Check text/URL share FIRST (fixes Chrome Android 12+ attaching a preview image URI in clipData!) (#28)
        val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.clipData?.let { clip ->
                (0 until clip.itemCount).firstNotNullOfOrNull { i ->
                    clip.getItemAt(i)?.text?.toString()?.takeIf { it.isNotBlank() }
                }
            }
        val hasExtraStream = intent.hasExtra(Intent.EXTRA_STREAM)
        val isTextShare = intent.type?.startsWith("text/", ignoreCase = true) == true
        val looksLikeUrl = !extraText.isNullOrBlank() &&
            (extraText.contains("http://", ignoreCase = true) || extraText.contains("https://", ignoreCase = true))

        if (!extraText.isNullOrBlank() && (isTextShare || (!hasExtraStream && looksLikeUrl))) {
            vm.handleSharedText(extraText)
            return
        }

        // 2. Otherwise collect file/folder URIs shared from external file manager apps
        val uris = LinkedHashSet<Uri>()
        if (action == Intent.ACTION_SEND) {
            val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            single?.let { uris.add(it) }
        } else {
            val multi: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            multi?.forEach { uris.add(it) }
        }

        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }

        if (uris.isNotEmpty()) {
            vm.handleSharedUris(uris.toList())
            return
        }

        if (!extraText.isNullOrBlank()) {
            vm.handleSharedText(extraText)
        }
    }
}
