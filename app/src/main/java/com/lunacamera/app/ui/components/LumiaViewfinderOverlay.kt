package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.ui.theme.LumiaColors

@Composable
fun LumiaViewfinderOverlay(
    uiState: CameraUiState,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // 1. Classic Lumia Rule-of-Thirds Grid & Focus Bracket
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (uiState.settings.showGridLines) {
                val stroke = 0.8.dp.toPx()
                val gridColor = Color.White.copy(alpha = 0.22f)
                val x1 = size.width / 3f
                val x2 = size.width * 2f / 3f
                val y1 = size.height / 3f
                val y2 = size.height * 2f / 3f
                drawLine(gridColor, Offset(x1, 0f), Offset(x1, size.height), stroke)
                drawLine(gridColor, Offset(x2, 0f), Offset(x2, size.height), stroke)
                drawLine(gridColor, Offset(0f, y1), Offset(size.width, y1), stroke)
                drawLine(gridColor, Offset(0f, y2), Offset(size.width, y2), stroke)
            }

            // Lumia Camera 8.1 square segmented AF reticle
            if (uiState.focusReticle.visible) {
                val fx = uiState.focusReticle.normalizedX * size.width
                val fy = uiState.focusReticle.normalizedY * size.height
                val half = 34.dp.toPx()
                val corner = 12.dp.toPx()
                val color = if (uiState.focusReticle.locked) LumiaColors.LumiaCyan else Color.White
                val sw = 2.dp.toPx()

                // Top-left
                drawLine(color, Offset(fx - half, fy - half), Offset(fx - half + corner, fy - half), sw)
                drawLine(color, Offset(fx - half, fy - half), Offset(fx - half, fy - half + corner), sw)
                // Top-right
                drawLine(color, Offset(fx + half, fy - half), Offset(fx + half - corner, fy - half), sw)
                drawLine(color, Offset(fx + half, fy - half), Offset(fx + half, fy - half + corner), sw)
                // Bottom-left
                drawLine(color, Offset(fx - half, fy + half), Offset(fx - half + corner, fy + half), sw)
                drawLine(color, Offset(fx - half, fy + half), Offset(fx - half, fy + half - corner), sw)
                // Bottom-right
                drawLine(color, Offset(fx + half, fy + half), Offset(fx + half - corner, fy + half), sw)
                drawLine(color, Offset(fx + half, fy + half), Offset(fx + half, fy + half - corner), sw)
                // Center precision dot
                drawCircle(color, 2.5.dp.toPx(), Offset(fx, fy))
            }
        }

        // 2. Color Science & Hardware Telemetry Badge (top-left under top bar)
        val badgeText = if (uiState.currentMode == CaptureMode.VIDEO) {
            uiState.settings.videoColorStyle.badge
        } else if (uiState.currentMode == CaptureMode.PORTRAIT) {
            "CANON PORTRAIT"
        } else {
            uiState.settings.photoColorStyle.badge
        }
        val badgeAccent = if (uiState.currentMode == CaptureMode.VIDEO) LumiaColors.LumiaCyan else LumiaColors.CanonRed

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 12.dp, top = 88.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                    .border(1.dp, badgeAccent.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(badgeAccent, CircleShape)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
            }

            if (uiState.zoomRatio != 1.0f) {
                Box(
                    modifier = Modifier
                        .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                        .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${"%.1f".format(uiState.zoomRatio)}x",
                        color = LumiaColors.LumiaAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 3. Live Recording Timer + Stereo Audio Level VU Meter
        AnimatedVisibility(
            visible = uiState.isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp, top = 88.dp)
        ) {
            val mins = uiState.recordingDurationSec / 60
            val secs = uiState.recordingDurationSec % 60
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .background(LumiaColors.MetroGlassHeavy, RoundedCornerShape(2.dp))
                    .border(1.dp, LumiaColors.CanonRed, RoundedCornerShape(2.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(LumiaColors.CanonRed, CircleShape)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "%02d:%02d".format(mins, secs),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(8.dp))
                // Stereo Audio VU bar
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(6.dp)
                        .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(1.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .width((34f * uiState.audioLevelNormalized.coerceIn(0.08f, 1f)).dp)
                            .height(6.dp)
                            .background(LumiaColors.LumiaCyan, RoundedCornerShape(1.dp))
                    )
                }
            }
        }

        // 4. Floating Metro Status Toast
        AnimatedVisibility(
            visible = uiState.statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 126.dp)
        ) {
            uiState.statusBanner?.let { banner ->
                Box(
                    modifier = Modifier
                        .background(LumiaColors.MetroGlassHeavy, RoundedCornerShape(2.dp))
                        .border(1.dp, LumiaColors.LumiaCyan.copy(alpha = 0.6f), RoundedCornerShape(2.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = banner,
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Light
                    )
                }
            }
        }
    }
}
