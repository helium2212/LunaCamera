package com.lunacamera.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.ui.theme.PixelColors
import kotlin.math.abs

@Composable
fun PixelZoomBar(
    uiState: CameraUiState,
    onSelectZoomPreset: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    if (uiState.isFrontCamera) return

    val hasUltraWide = uiState.topology?.effectiveHasUltraWide == true
    val presets = if (uiState.currentMode == CaptureMode.VIDEO) {
        buildList {
            if (hasUltraWide) add(0.5f to ".5")
            add(1.0f to "1")
            add(2.0f to "2")
            add(3.0f to "3")
            add(6.0f to "6")
        }
    } else {
        buildList {
            if (hasUltraWide) add(0.5f to ".5")
            add(1.0f to "1")
            add(2.0f to "2")
        }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(PixelColors.PillGlass)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        presets.forEach { (zVal, shortLbl) ->
            val isUltraWideActive = (zVal < 0.9f && uiState.currentMode == CaptureMode.ULTRAWIDE)
            val isSelected = isUltraWideActive || (uiState.currentMode != CaptureMode.ULTRAWIDE && abs(uiState.zoomRatio - zVal) < 0.25f)
            val displayText = if (isSelected) {
                if (zVal < 0.9f) "0.5×" else "${"%.0f".format(uiState.zoomRatio.coerceAtLeast(1f))}×"
            } else {
                shortLbl
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(if (isSelected) 34.dp else 28.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) PixelColors.SurfaceContainerHigh else Color.Transparent)
                    .clickable { onSelectZoomPreset(zVal) }
            ) {
                Text(
                    text = displayText,
                    color = if (isSelected) PixelColors.PixelAmber else PixelColors.OnSurface.copy(alpha = 0.85f),
                    fontSize = if (isSelected) 11.sp else 10.5.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}
