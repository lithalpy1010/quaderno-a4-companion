package com.quaderno.companion.ui.screens

import com.quaderno.companion.i18n.AppI18n
import com.quaderno.companion.i18n.t

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.quaderno.companion.ui.QuadernoViewModel
import com.quaderno.companion.ui.UiState
import kotlinx.coroutines.delay

/**
 * Full-screen immersive Live Color Monitor for Quaderno A4 Gen 2.
 * Compact single top icon-only toolbar with 7 controls:
 * 1. 局部放大 (Zoom In / cycle 1x -> 2x -> 3.5x -> 1x)
 * 2. 全螢幕 (Immersive fullscreen toggle hiding system bars + toolbar)
 * 3. 旋轉畫面 (Rotate 90°)
 * 4. 暫停／繼續 (Pause / Resume polling)
 * 5. 儲存 (Save color PNG)
 * 6. 資料夾 (Choose save folder)
 * 7. 跳出 (Close monitor)
 */
@Composable
fun LiveColorMonitorDialog(
    state: UiState,
    vm: QuadernoViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current

    var showControls by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var rotationDegrees by remember { mutableIntStateOf(0) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var pendingSaveAfterFolderPick by remember { mutableStateOf(false) }
    var inlineBanner by remember { mutableStateOf<String?>(null) }

    val folderPickerForSave = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            vm.setMonitorSaveFolderUri(uri)
            if (pendingSaveAfterFolderPick) {
                pendingSaveAfterFolderPick = false
                vm.saveLiveMonitorFrame(rotationDegrees = rotationDegrees, folderUriOverride = uri) { msg ->
                    inlineBanner = msg
                }
            } else {
                inlineBanner = AppI18n.translateDynamic("已更新儲存資料夾：${Uri.decode(uri.toString()).substringAfterLast(':')}")
            }
        } else {
            pendingSaveAfterFolderPick = false
        }
    }

    LaunchedEffect(inlineBanner) {
        if (inlineBanner != null) {
            delay(2600L)
            inlineBanner = null
        }
    }

    // Background auto power-saving: pauses all polling when app goes to background or screen locks
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.setLiveMonitorForeground(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> vm.setLiveMonitorForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        vm.setLiveMonitorForeground(true)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window

        // Keep screen awake & enable edge-to-edge display cutout while monitor is open
        DisposableEffect(view, activity, dialogWindow) {
            val prevKeep = view.keepScreenOn
            view.keepScreenOn = true
            dialogWindow?.let { w ->
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.setDecorFitsSystemWindows(w, false)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                view.keepScreenOn = prevKeep
                dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // Always restore system bars on close
                dialogWindow?.let { w ->
                    WindowCompat.getInsetsController(w, view).show(WindowInsetsCompat.Type.systemBars())
                }
                activity?.window?.let { w ->
                    WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        // Toggle immersive fullscreen system bars cleanly
        LaunchedEffect(isFullscreen, dialogWindow, activity) {
            listOfNotNull(
                dialogWindow?.let { it to view },
                activity?.window?.let { it to it.decorView }
            ).forEach { (win, decor) ->
                val ctrl = WindowCompat.getInsetsController(win, decor)
                ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (isFullscreen) {
                    ctrl.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    ctrl.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E1012))
        ) {
            val density = LocalDensity.current
            val containerWpx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val containerHpx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

            // Pinch-to-zoom & pan + double-tap reset + single-tap toggle top icon bar
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { showControls = !showControls },
                            onDoubleTap = {
                                scale = 1f
                                offset = Offset.Zero
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pointerCount = event.changes.count { it.pressed }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (pointerCount >= 2 || scale > 1.01f) {
                                    val newScale = (scale * zoomChange).coerceIn(1f, 6f)
                                    val maxX = ((containerWpx * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                                    val maxY = ((containerHpx * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                                    val nextOffset = if (newScale <= 1.01f) {
                                        Offset.Zero
                                    } else {
                                        Offset(
                                            x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                            y = (offset.y + panChange.y).coerceIn(-maxY, maxY)
                                        )
                                    }
                                    if (zoomChange != 1f || panChange != Offset.Zero) {
                                        scale = newScale
                                        offset = nextOffset
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = state.liveMonitorBitmap
                if (bmp != null) {
                    val imgBitmap = remember(bmp) { bmp.asImageBitmap() }
                    val rotated90 = (rotationDegrees % 180) != 0
                    val baseFitScale = if (rotated90 && bmp.width > 0 && bmp.height > 0) {
                        val imgRatio = bmp.width.toFloat() / bmp.height.toFloat()
                        val boxRatio = containerWpx / containerHpx
                        val drawnW = if (imgRatio > boxRatio) containerWpx else containerHpx * imgRatio
                        val drawnH = if (imgRatio > boxRatio) containerWpx / imgRatio else containerHpx
                        minOf(containerWpx / drawnH, containerHpx / drawnW)
                    } else {
                        1f
                    }

                    Image(
                        bitmap = imgBitmap,
                        contentDescription = t("Quaderno 彩色實況畫面"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val effectiveScale = baseFitScale * scale
                                scaleX = effectiveScale
                                scaleY = effectiveScale
                                rotationZ = rotationDegrees.toFloat()
                                translationX = offset.x
                                translationY = offset.y
                            }
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(color = Color(0xFF22C55E))
                        Text(
                            text = AppI18n.translateDynamic(state.liveMonitorStatusText.ifBlank { t("正在連線 Quaderno...") }),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Compact inline save confirmation toast
            AnimatedVisibility(
                visible = inlineBanner != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 28.dp, start = 16.dp, end = 16.dp)
            ) {
                Surface(
                    color = Color(0xEE15803D),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = inlineBanner.orEmpty(),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            // Single sleek top icon-only bar with all 7 controls (tap canvas to hide/show)
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Surface(
                    color = Color(0xCC111317),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 1. 局部放大 (cycle 1x -> 2x -> 3.5x -> 1x)
                        MonitorIconButton(
                            active = scale > 1.05f,
                            onClick = {
                                when {
                                    scale < 1.5f -> scale = 2.0f
                                    scale < 3.0f -> scale = 3.5f
                                    else -> {
                                        scale = 1.0f
                                        offset = Offset.Zero
                                    }
                                }
                            }
                        ) {
                            ZoomInIcon(tint = Color.White)
                        }

                        // 2. 全螢幕 (resets zoom/pan if zoomed, then switches directly into immersive fullscreen)
                        MonitorIconButton(
                            active = isFullscreen && scale <= 1.05f,
                            onClick = {
                                val isZoomedOrPanned = scale > 1.05f || offset != Offset.Zero
                                if (isZoomedOrPanned) {
                                    scale = 1f
                                    offset = Offset.Zero
                                    isFullscreen = true
                                    showControls = false
                                } else {
                                    val next = !isFullscreen
                                    isFullscreen = next
                                    if (next) showControls = false
                                }
                            }
                        ) {
                            FullscreenIcon(exit = isFullscreen && scale <= 1.05f, tint = Color.White)
                        }

                        // 3. 旋轉畫面 90°
                        MonitorIconButton(
                            active = rotationDegrees != 0,
                            onClick = {
                                rotationDegrees = (rotationDegrees + 90) % 360
                                scale = 1f
                                offset = Offset.Zero
                            }
                        ) {
                            Rotate90Icon(tint = Color.White)
                        }

                        // 4. 暫停／繼續
                        MonitorIconButton(
                            active = state.liveMonitorPausedByUser,
                            onClick = { vm.toggleLiveMonitorPause() }
                        ) {
                            PausePlayIcon(paused = state.liveMonitorPausedByUser, tint = Color.White)
                        }

                        // 5. 儲存彩色圖檔
                        MonitorIconButton(
                            active = false,
                            highlightColor = SelectedGreen,
                            onClick = {
                                if (state.liveMonitorBitmap == null) {
                                    inlineBanner = t("尚未取得畫面，請稍候再儲存")
                                } else if (state.monitorSaveFolderUri.isBlank()) {
                                    pendingSaveAfterFolderPick = true
                                    folderPickerForSave.launch(null)
                                } else {
                                    vm.saveLiveMonitorFrame(rotationDegrees = rotationDegrees) { msg ->
                                        inlineBanner = msg
                                    }
                                }
                            }
                        ) {
                            SaveImageIcon(tint = Color.White)
                        }

                        // 6. 選擇儲存資料夾
                        MonitorIconButton(
                            active = false,
                            onClick = {
                                pendingSaveAfterFolderPick = false
                                folderPickerForSave.launch(null)
                            }
                        ) {
                            FolderTabIcon(tint = Color.White, size = 21.dp)
                        }

                        // 7. 跳出（關閉監控）
                        MonitorIconButton(
                            active = false,
                            onClick = onDismiss
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = t("跳出"),
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitorIconButton(
    active: Boolean,
    highlightColor: Color? = null,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val bg = when {
        active -> SelectedGreen
        highlightColor != null -> highlightColor
        else -> Color(0xFF272A30)
    }
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
private fun ZoomInIcon(tint: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val stroke = size.width * 0.10f
        val r = size.width * 0.31f
        val center = Offset(size.width * 0.43f, size.height * 0.43f)
        drawCircle(color = tint, radius = r, center = center, style = Stroke(width = stroke))
        // Handle
        drawLine(
            color = tint,
            start = Offset(center.x + r * 0.72f, center.y + r * 0.72f),
            end = Offset(size.width * 0.88f, size.height * 0.88f),
            strokeWidth = stroke * 1.15f,
            cap = StrokeCap.Round
        )
        // Plus sign inside lens
        val half = r * 0.48f
        drawLine(tint, Offset(center.x - half, center.y), Offset(center.x + half, center.y), stroke * 0.9f, StrokeCap.Round)
        drawLine(tint, Offset(center.x, center.y - half), Offset(center.x, center.y + half), stroke * 0.9f, StrokeCap.Round)
    }
}

@Composable
private fun FullscreenIcon(exit: Boolean, tint: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val s = size.width * 0.11f
        val pad = size.width * 0.16f
        val len = size.width * 0.24f
        if (!exit) {
            // 4 outward corners
            // Top-left
            drawLine(tint, Offset(pad, pad + len), Offset(pad, pad), s, StrokeCap.Round)
            drawLine(tint, Offset(pad, pad), Offset(pad + len, pad), s, StrokeCap.Round)
            // Top-right
            drawLine(tint, Offset(size.width - pad - len, pad), Offset(size.width - pad, pad), s, StrokeCap.Round)
            drawLine(tint, Offset(size.width - pad, pad), Offset(size.width - pad, pad + len), s, StrokeCap.Round)
            // Bottom-left
            drawLine(tint, Offset(pad, size.height - pad - len), Offset(pad, size.height - pad), s, StrokeCap.Round)
            drawLine(tint, Offset(pad, size.height - pad), Offset(pad + len, size.height - pad), s, StrokeCap.Round)
            // Bottom-right
            drawLine(tint, Offset(size.width - pad - len, size.height - pad), Offset(size.width - pad, size.height - pad), s, StrokeCap.Round)
            drawLine(tint, Offset(size.width - pad, size.height - pad - len), Offset(size.width - pad, size.height - pad), s, StrokeCap.Round)
        } else {
            // 4 inward corners (exit fullscreen)
            val m = size.width * 0.36f
            // Top-left
            drawLine(tint, Offset(pad, m), Offset(m, m), s, StrokeCap.Round)
            drawLine(tint, Offset(m, pad), Offset(m, m), s, StrokeCap.Round)
            // Top-right
            drawLine(tint, Offset(size.width - m, pad), Offset(size.width - m, m), s, StrokeCap.Round)
            drawLine(tint, Offset(size.width - m, m), Offset(size.width - pad, m), s, StrokeCap.Round)
            // Bottom-left
            drawLine(tint, Offset(pad, size.height - m), Offset(m, size.height - m), s, StrokeCap.Round)
            drawLine(tint, Offset(m, size.height - m), Offset(m, size.height - pad), s, StrokeCap.Round)
            // Bottom-right
            drawLine(tint, Offset(size.width - m, size.height - m), Offset(size.width - pad, size.height - m), s, StrokeCap.Round)
            drawLine(tint, Offset(size.width - m, size.height - m), Offset(size.width - m, size.height - pad), s, StrokeCap.Round)
        }
    }
}

@Composable
private fun PausePlayIcon(paused: Boolean, tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        if (paused) {
            // Play triangle (resume)
            val path = Path().apply {
                moveTo(size.width * 0.28f, size.height * 0.16f)
                lineTo(size.width * 0.84f, size.height * 0.50f)
                lineTo(size.width * 0.28f, size.height * 0.84f)
                close()
            }
            drawPath(path, color = tint)
        } else {
            // Pause two vertical bars
            val barW = size.width * 0.20f
            val barH = size.height * 0.64f
            val top = size.height * 0.18f
            drawRect(color = tint, topLeft = Offset(size.width * 0.22f, top), size = Size(barW, barH))
            drawRect(color = tint, topLeft = Offset(size.width * 0.58f, top), size = Size(barW, barH))
        }
    }
}

@Composable
private fun Rotate90Icon(tint: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val stroke = size.width * 0.11f
        val pad = size.width * 0.18f
        drawArc(
            color = tint,
            startAngle = -60f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = Size(size.width - pad * 2, size.height - pad * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val tipX = size.width * 0.78f
        val tipY = size.height * 0.28f
        drawLine(tint, Offset(tipX, tipY), Offset(tipX - size.width * 0.20f, tipY - size.height * 0.04f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(tipX, tipY), Offset(tipX - size.width * 0.04f, tipY - size.height * 0.20f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun SaveImageIcon(tint: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val stroke = size.width * 0.11f
        val cx = size.width * 0.5f
        drawLine(tint, Offset(cx, size.height * 0.15f), Offset(cx, size.height * 0.66f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(cx, size.height * 0.66f), Offset(cx - size.width * 0.22f, size.height * 0.45f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(cx, size.height * 0.66f), Offset(cx + size.width * 0.22f, size.height * 0.45f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.18f, size.height * 0.84f), Offset(size.width * 0.82f, size.height * 0.84f), stroke, StrokeCap.Round)
    }
}
