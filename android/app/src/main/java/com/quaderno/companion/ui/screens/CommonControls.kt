package com.quaderno.companion.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** Subtle readable gray for optional helper hints (#13, #14, #25, #31). */
val SubtleHintColor = Color(0xFF9CA3AF)

/** Unified green-background / white-text selection color across the entire app (#4, #6, #7, #9, #13, #14, #15). */
val SelectedGreen = Color(0xFF15803D)

@Composable
fun GreenSelectableChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    enabled: Boolean = true,
    fontSize: TextUnit = TextUnit.Unspecified
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = {
            Text(
                text = label,
                fontSize = fontSize,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = SelectedGreen,
            selectedLabelColor = Color.White,
            selectedLeadingIconColor = Color.White,
            selectedTrailingIconColor = Color.White,
            containerColor = Color.White,
            labelColor = Color(0xFF374151)
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            borderColor = Color(0xFFD1D5DB),
            selectedBorderColor = SelectedGreen
        )
    )
}

@Composable
fun GreenSelectableButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    if (selected) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            colors = ButtonDefaults.buttonColors(
                containerColor = SelectedGreen,
                contentColor = Color.White
            ),
            content = content
        )
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            border = BorderStroke(1.dp, Color(0xFFD1D5DB)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.White,
                contentColor = Color(0xFF1F2937)
            ),
            content = content
        )
    }
}

/** Crisp Folder-with-Plus icon matching Fig6.png red circle for New Folder action (#8). */
@Composable
fun CreateNewFolderIcon(
    tint: Color,
    size: Dp = 24.dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val folderPath = Path().apply {
            moveTo(w * 0.12f, h * 0.22f)
            lineTo(w * 0.40f, h * 0.22f)
            lineTo(w * 0.50f, h * 0.33f)
            lineTo(w * 0.88f, h * 0.33f)
            lineTo(w * 0.88f, h * 0.80f)
            lineTo(w * 0.12f, h * 0.80f)
            close()
        }
        drawPath(folderPath, color = tint, style = stroke)
        // Plus sign centered inside folder body
        val cx = w * 0.56f
        val cy = h * 0.56f
        val arm = w * 0.12f
        drawLine(tint, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
    }
}

/**
 * High-contrast Switch used consistently across the entire app (#22)
 * so ON vs OFF state is immediately unmistakable.
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = Color(0xFF0D9488),
            checkedBorderColor = Color(0xFF0F766E),
            uncheckedThumbColor = Color(0xFF475569),
            uncheckedTrackColor = Color(0xFFD1D5DB),
            uncheckedBorderColor = Color(0xFF64748B)
        )
    )
}

/** Crisp minimalist Folder vector icon for the bottom "檔案" tab (zero icon-pack bloat). */
@Composable
fun FolderTabIcon(
    tint: Color,
    size: Dp = 22.dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.12f, h * 0.22f)
            lineTo(w * 0.42f, h * 0.22f)
            lineTo(w * 0.52f, h * 0.34f)
            lineTo(w * 0.88f, h * 0.34f)
            lineTo(w * 0.88f, h * 0.80f)
            lineTo(w * 0.12f, h * 0.80f)
            close()
        }
        drawPath(path, color = tint, style = stroke)
    }
}

/** Crisp curved Up-One-Level arrow matching Fig3.png right breadcrumb button. */
@Composable
fun UpParentFolderIcon(
    tint: Color,
    size: Dp = 22.dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 2.1.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val stem = Path().apply {
            moveTo(w * 0.28f, h * 0.68f)
            quadraticTo(w * 0.28f, h * 0.84f, w * 0.46f, h * 0.84f)
            quadraticTo(w * 0.62f, h * 0.84f, w * 0.62f, h * 0.66f)
            lineTo(w * 0.62f, h * 0.20f)
        }
        drawPath(stem, color = tint, style = stroke)
        val head = Path().apply {
            moveTo(w * 0.44f, h * 0.36f)
            lineTo(w * 0.62f, h * 0.18f)
            lineTo(w * 0.80f, h * 0.36f)
        }
        drawPath(head, color = tint, style = stroke)
    }
}

/** Crisp miniature Battery icon for top status strip (#3). */
@Composable
fun BatteryMiniIcon(
    percent: Int?,
    tint: Color,
    size: Dp = 18.dp
) {
    Canvas(modifier = Modifier.size(width = size * 1.25f, height = size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.06f, h * 0.22f),
            size = Size(w * 0.78f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = stroke
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.86f, h * 0.38f),
            size = Size(w * 0.10f, h * 0.24f)
        )
        if (percent != null && percent > 0) {
            val fillFrac = (percent.coerceIn(0, 100)) / 100f
            val fillColor = if (percent <= 20) Color(0xFFDC2626) else tint
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(w * 0.14f, h * 0.32f),
                size = Size((w * 0.62f) * fillFrac, h * 0.36f),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            )
        }
    }
}

/** Crisp miniature Storage cylinder/drive icon for top status strip (#3). */
@Composable
fun StorageMiniIcon(
    tint: Color,
    size: Dp = 17.dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.18f),
            size = Size(w * 0.76f, h * 0.64f),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = stroke
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.12f, h * 0.56f),
            end = Offset(w * 0.88f, h * 0.56f),
            strokeWidth = 1.3.dp.toPx()
        )
        drawCircle(
            color = tint,
            radius = 1.3.dp.toPx(),
            center = Offset(w * 0.72f, h * 0.69f)
        )
    }
}

/** Subfolder tree icon matching Fig8.png top-right search scope toggle (all folders vs current folder). */
@Composable
fun SearchScopeTreeIcon(
    tint: Color,
    size: Dp = 22.dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        // Top-left mini folder
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.16f),
            size = Size(w * 0.36f, h * 0.26f),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            style = stroke
        )
        // Tree stem & branches
        drawLine(tint, Offset(w * 0.30f, h * 0.42f), Offset(w * 0.30f, h * 0.78f), strokeWidth = 1.7.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.30f, h * 0.56f), Offset(w * 0.52f, h * 0.56f), strokeWidth = 1.7.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.30f, h * 0.78f), Offset(w * 0.52f, h * 0.78f), strokeWidth = 1.7.dp.toPx(), cap = StrokeCap.Round)
        // Two child mini rectangles
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.52f, h * 0.46f),
            size = Size(w * 0.34f, h * 0.20f),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            style = stroke
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.52f, h * 0.70f),
            size = Size(w * 0.34f, h * 0.20f),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            style = stroke
        )
    }
}
